# Privacy Policy: React Native Companion

**Effective date:** 2026-11-24

React Native Companion is a Gap Hunter Labs plugin for IntelliJ Platform IDEs.
This policy is short because the plugin's design makes it short: there
is nothing to disclose beyond what's below.

## What this plugin collects

**Nothing.** React Native Companion does not collect, transmit, or sell
any data: no source code, no file contents, no usage analytics, no
telemetry, no personally identifiable information.

## What it runs on your machine

The plugin runs the tools your project already uses, on your computer, in
your project's folder: `npx`, `yarn`, `pnpm` or `bun`, the React Native or
Expo CLI, `adb`, the Android emulator, `xcrun simctl` on macOS, `node
--version` and `java -version`. Whatever those tools do (a Gradle build
downloading dependencies, Expo checking for updates) is their own
behavior, under their own terms.

When you pick an environment file, the plugin passes only its name to the
CLI (`ENVFILE=.env.staging`). It never reads or shows the values, with
one exception: when you export a session log, it reads the values of
that file whose names look like secrets (`API_KEY`, `..._TOKEN`), only to
mask them in the exported file. They're never written, logged or sent
anywhere.

## What it keeps on your machine

In the IDE's own settings on your computer:

- to decide when to show its one-time rating prompt: how many commands you
  have launched from the tool window, and whether you have answered the
  prompt;
- per project: the last app folder, device, environment file and the
  "Clear cache" choice you used, and the log filters you saved.

Exported session logs are saved only where you choose. Team presets live
in `.gaphunter-react-native.json`, a file you create in your project.
None of this is ever sent anywhere by the plugin.

## Error reports

If the plugin fails, the IDE may show an error and offer to send a
report. A report goes to JetBrains Marketplace only if you send it
yourself, and it holds what you see in that dialog: the error, its stack
trace, the IDE and plugin versions, and anything you type into it. I
read those reports to fix the problem. Nothing is sent automatically.

## Network access

**None from the plugin itself.** React Native Companion makes no network
calls of its own. The tools it runs for you (see above) may use the
network as they always do.

This plugin includes an optional paid Pro tier. The IDE's built-in
licensing may validate a purchased license against JetBrains' own
licensing infrastructure, the same mechanism every commercial plugin in
the JetBrains ecosystem uses, separate from everything else the plugin
does.

## Third parties

None. React Native Companion has no third-party SDKs, no analytics
libraries, no ad networks, no external dependencies that phone home.

## Changes to this policy

If this ever changes, this file will be updated and the change will be
noted in the plugin's `CHANGELOG.md`.

## Contact

Questions about this policy: **contact@gaphunterlabs.com**
