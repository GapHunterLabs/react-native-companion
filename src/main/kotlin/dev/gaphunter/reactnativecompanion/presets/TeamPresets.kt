package dev.gaphunter.reactnativecompanion.presets

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import dev.gaphunter.reactnativecompanion.runner.Action
import dev.gaphunter.reactnativecompanion.runner.AppDirectoryDiscovery
import dev.gaphunter.reactnativecompanion.runner.EnvProfileDiscovery
import dev.gaphunter.reactnativecompanion.runner.RunOptions
import java.io.File

/**
 * One saved run, shared through version control in
 * `.gaphunter-react-native.json` at the project root. The device isn't part
 * of a preset: it's whatever the person running it has connected.
 */
data class Preset(
    val name: String,
    val action: Action,
    val app: String = ".",
    val env: String? = null,
    val options: RunOptions = RunOptions(),
)

/**
 * Reads and validates the team presets file. Validation is strict and fails
 * fast on the whole file, naming the member at fault (`presets[2].port`), so
 * a typo never silently runs a different command:
 *
 * - unknown keys are errors (a misspelt `"clearCahce"` would otherwise be ignored);
 * - `app` must stay inside the project (no `..`, no absolute path);
 * - `env` must be a `.env` profile file name, never a path;
 * - `args` are flags only (each starts with `-`), at most [MAX_ARGS], without
 *   whitespace, control characters or shell metacharacters. On Windows the
 *   package manager runs through a `.cmd` file, where `&` or `|` in an
 *   argument would be read by `cmd.exe`.
 */
object TeamPresets {
    const val FILE_NAME = ".gaphunter-react-native.json"
    const val MAX_PRESETS = 50
    const val MAX_ARGS = 20
    const val MAX_ARG_LENGTH = 200
    const val MAX_NAME_LENGTH = 60
    const val MAX_FILE_BYTES = 256 * 1024

    private val PRESET_KEYS = setOf("name", "action", "app", "env", "clearCache", "port", "devClient", "installRelease", "args")
    private val SAFE_ARG = Regex("""^-[A-Za-z0-9_\-=.,:/@+]*$""")

    class InvalidPresets(message: String) : Exception(message)

    /** Reads the file at the project root; an absent file is an empty list, not an error. */
    fun load(projectRoot: File): List<Preset> {
        val file = File(projectRoot, FILE_NAME)
        if (!file.isFile) return emptyList()
        if (file.length() > MAX_FILE_BYTES) throw InvalidPresets("$FILE_NAME is larger than ${MAX_FILE_BYTES / 1024} KB")
        return parse(file.readText(), projectRoot)
    }

    fun parse(json: String, projectRoot: File?): List<Preset> {
        val root = try {
            JsonParser.parseString(json)
        } catch (e: JsonParseException) {
            throw InvalidPresets("$FILE_NAME isn't valid JSON: ${e.cause?.message ?: e.message}")
        }
        if (!root.isJsonObject) throw InvalidPresets("$FILE_NAME must be a JSON object with \"version\" and \"presets\"")
        val obj = root.asJsonObject
        obj.keySet().filter { it != "version" && it != "presets" }.firstOrNull()?.let { throw InvalidPresets("unknown key \"$it\" at the top level") }
        val version = obj.get("version")
        if (version == null || !isInt(version) || version.asInt != 1) throw InvalidPresets("\"version\" must be 1")
        val presets = obj.get("presets")
        if (presets == null || !presets.isJsonArray) throw InvalidPresets("\"presets\" must be an array")
        val array: JsonArray = presets.asJsonArray
        if (array.size() > MAX_PRESETS) throw InvalidPresets("\"presets\" has ${array.size()} entries; the maximum is $MAX_PRESETS")
        val result = array.mapIndexed { i, element -> preset("presets[$i]", element, projectRoot) }
        result.groupBy { it.name.lowercase() }.values.firstOrNull { it.size > 1 }?.let {
            throw InvalidPresets("two presets are named \"${it.first().name}\"")
        }
        return result
    }

    private fun preset(where: String, element: JsonElement, projectRoot: File?): Preset {
        if (!element.isJsonObject) throw InvalidPresets("$where must be an object")
        val o: JsonObject = element.asJsonObject
        o.keySet().firstOrNull { it !in PRESET_KEYS }?.let { throw InvalidPresets("$where: unknown key \"$it\"") }

        val name = string(o, "name", where) ?: throw InvalidPresets("$where.name is required")
        if (name.isBlank() || name.length > MAX_NAME_LENGTH || name.any { it.isISOControl() }) {
            throw InvalidPresets("$where.name must be 1 to $MAX_NAME_LENGTH characters, without control characters")
        }
        val actionName = string(o, "action", where) ?: throw InvalidPresets("$where.action is required")
        val action = Action.fromPresetName(actionName)
            ?: throw InvalidPresets("$where.action must be one of ${Action.entries.joinToString { it.presetName }}, was \"$actionName\"")

        val app = string(o, "app", where) ?: "."
        if (app.startsWith("/") || app.startsWith("\\") || Regex("""^[A-Za-z]:""").containsMatchIn(app) ||
            app.split('/', '\\').any { it == ".." }
        ) {
            throw InvalidPresets("$where.app must be a folder inside the project, relative to its root")
        }
        if (projectRoot != null && AppDirectoryDiscovery.resolve(projectRoot, app) == null) {
            throw InvalidPresets("$where.app: folder \"$app\" doesn't exist in the project")
        }

        val env = string(o, "env", where)
        if (env != null && !EnvProfileDiscovery.isProfileName(env)) {
            throw InvalidPresets("$where.env must be a .env file name like \".env.staging\", was \"$env\"")
        }

        val port = o.get("port")?.let {
            if (!isInt(it) || it.asInt !in 1024..65535) throw InvalidPresets("$where.port must be a whole number from 1024 to 65535")
            it.asInt
        }
        val args = o.get("args")?.let { argsOf(where, it) } ?: emptyList()

        return Preset(
            name = name,
            action = action,
            app = app.replace('\\', '/').trimEnd('/').ifEmpty { "." },
            env = env,
            options = RunOptions(
                clearCache = bool(o, "clearCache", where),
                port = port,
                devClient = bool(o, "devClient", where),
                installRelease = bool(o, "installRelease", where),
                extraArgs = args,
            ),
        )
    }

    private fun argsOf(where: String, element: JsonElement): List<String> {
        if (!element.isJsonArray) throw InvalidPresets("$where.args must be an array of strings")
        val array = element.asJsonArray
        if (array.size() > MAX_ARGS) throw InvalidPresets("$where.args has ${array.size()} entries; the maximum is $MAX_ARGS")
        return array.mapIndexed { i, e ->
            if (!e.isJsonPrimitive || !e.asJsonPrimitive.isString) throw InvalidPresets("$where.args[$i] must be a string")
            val arg = e.asString
            if (arg.length > MAX_ARG_LENGTH) throw InvalidPresets("$where.args[$i] is longer than $MAX_ARG_LENGTH characters")
            if (!SAFE_ARG.matches(arg)) {
                throw InvalidPresets(
                    "$where.args[$i] must be a single flag starting with \"-\", with letters, digits and _-=.,:/@+ only",
                )
            }
            arg
        }
    }

    private fun string(o: JsonObject, key: String, where: String): String? {
        val e = o.get(key) ?: return null
        if (e.isJsonNull) return null
        if (!e.isJsonPrimitive || !e.asJsonPrimitive.isString) throw InvalidPresets("$where.$key must be a string")
        return e.asString
    }

    private fun bool(o: JsonObject, key: String, where: String): Boolean {
        val e = o.get(key) ?: return false
        if (!e.isJsonPrimitive || !e.asJsonPrimitive.isBoolean) throw InvalidPresets("$where.$key must be true or false")
        return e.asBoolean
    }

    private fun isInt(e: JsonElement): Boolean {
        if (!e.isJsonPrimitive) return false
        val p: JsonPrimitive = e.asJsonPrimitive
        if (!p.isNumber) return false
        val d = p.asDouble
        return d == Math.floor(d) && !d.isInfinite() && kotlin.math.abs(d) < Int.MAX_VALUE
    }
}
