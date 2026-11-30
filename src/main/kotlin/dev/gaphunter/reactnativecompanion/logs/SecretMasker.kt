package dev.gaphunter.reactnativecompanion.logs

import dev.gaphunter.reactnativecompanion.runner.EnvProfileDiscovery
import java.io.File

/**
 * Masks secrets in text that leaves the IDE (an exported session log).
 *
 * Two sources:
 * 1. Known token shapes and `key=value` pairs whose key names a secret.
 * 2. The values of the selected `.env` file whose key names a secret
 *    (`API_KEY`, `SENTRY_AUTH_TOKEN`, ...): an app that logs its config
 *    prints them verbatim, in any shape. Those values are read only to be
 *    masked; they're never shown, logged or written anywhere.
 *
 * Fail-safe in one direction: it can mask something harmless, and it says
 * so in the export header. It is a heuristic, so the export also tells the
 * reader to review the file before sharing it.
 */
class SecretMasker(knownSecrets: Collection<String> = emptyList()) {
    // Longest first, so a value that contains another one is masked whole.
    private val known = knownSecrets.filter { it.length >= MIN_KNOWN_LENGTH }.distinct().sortedByDescending { it.length }

    fun mask(text: String): String {
        var out = text
        for (value in known) out = out.replace(value, MASK)
        for (pattern in TOKEN_PATTERNS) out = pattern.replace(out, MASK)
        out = BASIC_AUTH.replace(out) { m -> m.groupValues[1] + MASK }
        // A quoted value is masked up to its closing quote, spaces and separators included.
        out = QUOTED_KEY_VALUE.replace(out) { m -> m.groupValues[1] + m.groupValues[3] + m.groupValues[4] + MASK + m.groupValues[4] }
        // An unquoted value runs to the next space; closing brackets and separators at its end stay readable.
        out = KEY_VALUE.replace(out) { m ->
            val value = m.groupValues[4]
            val tail = value.takeLastWhile { it in TRAILING_PUNCTUATION }
            if (value.length - tail.length < 3) m.value else m.groupValues[1] + m.groupValues[3] + MASK + tail
        }
        out = URL_CREDENTIALS.replace(out) { m -> m.groupValues[1] + MASK + "@" }
        return out
    }

    /**
     * Masks console lines as one text: a private key printed over several lines is one secret, and per line its body
     * matches nothing. Every line from a `BEGIN ... PRIVATE KEY` marker to its `END` marker is masked.
     */
    fun maskLines(lines: List<String>): List<String> {
        var insideKey = false
        return lines.map { line ->
            when {
                insideKey -> {
                    val end = PEM_END.find(line)
                    if (end == null) {
                        MASK
                    } else {
                        insideKey = false
                        MASK + mask(line.substring(end.range.first))
                    }
                }
                else -> {
                    val begin = PEM_BEGIN.find(line)
                    if (begin != null && PEM_END.find(line, begin.range.last + 1) == null) {
                        insideKey = true
                        mask(line.substring(0, begin.range.last + 1)) + (if (begin.range.last + 1 < line.length) MASK else "")
                    } else {
                        mask(line)
                    }
                }
            }
        }
    }

    companion object {
        const val MASK = "[masked]"
        const val MIN_KNOWN_LENGTH = 6

        private val SECRET_KEY = Regex("""(?i)(secret|token|passw(or)?d|pwd|api[_-]?key|private[_-]?key|access[_-]?key|auth|credential|signing|keystore)""")

        private val TOKEN_PATTERNS = listOf(
            Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----"""),
            Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}"""), // JWT
            Regex("""\b(AKIA|ASIA)[0-9A-Z]{16}\b"""), // AWS access key id
            Regex("""\b(ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{30,}\b"""), // GitHub
            Regex("""\bgithub_pat_[A-Za-z0-9_]{40,}\b"""),
            Regex("""\bAIza[0-9A-Za-z_-]{35}\b"""), // Google API key
            Regex("""\bxox[abprs]-[A-Za-z0-9-]{10,}\b"""), // Slack
            Regex("""\b(sk|rk)_(live|test)_[A-Za-z0-9]{16,}\b"""), // Stripe
            Regex("""\bnpm_[A-Za-z0-9]{36}\b"""), // npm
            Regex("""(?i)(?<=\bBearer\s)[A-Za-z0-9._~+/=-]{12,}"""), // the token, not the word "Bearer"
        )

        private val PEM_BEGIN = Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----""")
        private val PEM_END = Regex("""-----END [A-Z ]*PRIVATE KEY-----""")

        /** `Authorization: Basic <base64 of user:password>`; the scheme stays, the credential goes. */
        private val BASIC_AUTH = Regex("""(?i)(\bauthorization["']?\s*[:=]\s*["']?basic\s+)[A-Za-z0-9+/]{4,}={0,2}""")

        /**
         * Key names that name a secret. "authorization" is left out on purpose: its value starts with the scheme
         * ("Bearer", "Basic"), which the token patterns and [BASIC_AUTH] mask on their own.
         */
        private const val SECRET_NAME =
            """secret|token|passw(?:or)?d|pwd|api[_-]?key|private[_-]?key|access[_-]?key|client[_-]?secret|auth[_-]?header|credentials?|signing|keystore"""

        /** `"password": "two words"`, `password='p4ss;w0rd'`: the whole quoted value, escaped quotes included. */
        private val QUOTED_KEY_VALUE = Regex(
            """(?i)\b([A-Za-z0-9_.-]*(?:$SECRET_NAME)[A-Za-z0-9_.-]*["']?)()(\s*[:=]\s*)(["'])(?!\[masked])((?:\\.|(?!\4)[^\\\n])+)\4""",
        )

        /** `API_KEY=abc`, `token: abc` -- the key stays, the value goes. */
        private val KEY_VALUE = Regex(
            """(?i)\b([A-Za-z0-9_.-]*(?:$SECRET_NAME)[A-Za-z0-9_.-]*"?)()(\s*[:=]\s*"?)(?!\[masked])([^\s"']{3,})""",
        )

        private const val TRAILING_PUNCTUATION = "}]),;"

        /** `https://user:pass@host`. */
        private val URL_CREDENTIALS = Regex("""(\b[a-z][a-z0-9+.-]*://[^\s:/@]+:)[^\s@/]+@""")

        /**
         * The secret values of one `.env` file: lines `KEY=value` whose key
         * names a secret. Only a profile file name inside [appDirectory] is
         * read; anything else returns nothing.
         */
        fun secretsFromEnvFile(appDirectory: File, envFileName: String?): List<String> {
            if (envFileName == null || !EnvProfileDiscovery.isProfileName(envFileName)) return emptyList()
            val file = File(appDirectory, envFileName)
            if (!file.isFile || file.length() > 1_000_000) return emptyList()
            return runCatching { file.readLines() }.getOrDefault(emptyList()).mapNotNull { raw ->
                val line = raw.trim().removePrefix("export ").trim()
                if (line.startsWith("#") || !line.contains('=')) return@mapNotNull null
                val key = line.substringBefore('=').trim()
                val value = line.substringAfter('=').trim().removeSurrounding("\"").removeSurrounding("'")
                value.takeIf { SECRET_KEY.containsMatchIn(key) && it.length >= MIN_KNOWN_LENGTH }
            }
        }
    }
}
