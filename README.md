# React Native Companion

IntelliJ/WebStorm/PhpStorm plugin. Run React Native and Expo apps (run on
Android/iOS, dev server, release builds) from a tool window without
freezing the IDE.

![React Native Companion: Run React Native and Expo apps from a tool window, without freezing the IDE](docs/media/hero.gif)

Each feature on its own:
[Check Environment](docs/media/01-check-environment.gif) ·
[Team presets (Pro)](docs/media/02-team-presets.gif) ·
[Log filters (Pro)](docs/media/03-log-filters.gif)

## Why it exists

Born from real evidence in JetBrains Marketplace reviews, not
assumptions: the leading paid alternative in this space (React Native
Console, ~430K downloads, paid) has a recent, severe, reproducible
complaint ("severely impacting IDE performance... frequently becomes
unresponsive... thread dumps are required") plus older reports of buggy
iOS simulator integration and unreliable buttons. The same vendor's own
free tier is rated higher than their paid one, suggesting the problem is
implementation quality in the paid tier's extra features, not something
inherent to the feature set.

## Why built this way

IntelliJ's platform already ships an asynchronous process API that reads
a spawned process's output on background threads by construction. Using
it (instead of e.g. blocking `Runtime.exec().waitFor()` calls on the UI
thread) isn't an optimization here: it's the direct fix for the
incumbent's #1 complaint. Same for the device/simulator picker: it parses
the real, unmodified output of `adb devices -l` and
`xcrun simctl list devices` rather than wrapping some other layer that
could itself introduce bugs.

**Expo, not only the React Native CLI.** React Native's own getting-started
page recommends a framework (Expo) for new apps, and in the npm
registry `expo` is downloaded almost three times as often as
`@react-native-community/cli` (6.86M vs 2.42M a week, 2026-09-14..20). In
an Expo project the commands are `expo run:android` / `run:ios` / `start`,
not `react-native run-*`, so the toolchain is detected from
`package.json` and every button builds the right command
(`CommandPlan`, unit-tested). JetBrains's own React Native run
configuration targets the React Native CLI only.

## Usage

Open the **React Native** tool window (bottom of the IDE). The first line
shows the detected toolchain (**React Native CLI** or **Expo**) and package
manager.

- **Run Android** / **Run iOS** / **Start Dev Server** run the app on the
  device picked in **Device** (Android phones and emulators from
  `adb devices -l`, shown by model; iPhone and iPad simulators from
  `xcrun simctl`). **Refresh** re-reads apps, devices, `.env*` files and
  the presets file.
- **Build Android Release** / **Build iOS Release**: `react-native
  build-android --mode=release` / `build-ios --mode=Release`, or, in an
  Expo project, the local release builds `expo run:android --variant
  release` / `expo run:ios --configuration Release` (no EAS account
  involved).
- **Environment** (React Native CLI projects): picks one of the `.env*`
  files in the app's folder and sets `ENVFILE` for every command, the
  convention `react-native-config` reads. Templates (`.env.example`,
  `.env.sample`, ...) and `.envrc` aren't offered. Expo loads `.env*` files
  itself, so the dropdown is disabled there.
- **Check Environment** lists what a run needs on this machine (Node.js,
  the package manager, installed dependencies, the Android SDK, Java,
  connected devices and their state, iOS on macOS, the dev server port),
  each with the fix when something is missing.

### Every run in its own tab

Each command opens a tab with its own output and **Stop**, **Restart**,
**Clear** and **Close Tab**. Stop ends the whole process tree (npx, node,
Metro or Gradle), not only the wrapper, and closing the tab, the project
or the IDE does the same, so no dev server is left holding port 8081.
`path:line:column` references from Metro, TypeScript, Gradle, Xcode and
stack traces are links to the file. When a long build finishes, or any
run fails, while you're looking at something else, a notification says
so.

### Checks before a run

- A device of the other platform selected for a run (an iPhone for **Run
  Android**): the plugin says so and offers the CLI's default device, instead
  of silently ignoring your choice.
- A device that was disconnected since the last Refresh, or no device of
  that platform at all: the plugin says so before Gradle or Xcode start.
- **Start Dev Server** with port 8081 already taken (often a Metro left
  running in a terminal): use the next free port, start anyway, or cancel.
  While a dev server started from the tool window runs on another port,
  the run buttons use that port too.
- **Clear cache** starts the dev server with `--reset-cache` (React
  Native CLI) or `--clear` (Expo).

### Monorepos and package managers

The plugin finds every app in the project (each folder whose
`package.json` depends on `react-native` or `expo`, up to 4 levels deep,
skipping `node_modules` and native folders) and offers an **App** picker
when there's more than one. Commands run in that folder, with the package
manager the project uses: the `packageManager` field of `package.json`,
or the lockfile, looked up from the app's folder to the project root
(`npx`, `yarn`, `pnpm exec` or `bun x`). The last app, device and
environment are remembered per project.

## Pro

These features are part of React Native Companion Pro. Every control is
visible in the tool window, marked **(Pro)**; using one without a license
opens the IDE's license dialog. Everything listed above stays free.

- **Run on Several Devices:** pick devices in a checklist; the app is
  installed and opened on each one, one after another, against one dev
  server (`--no-bundler` / `--no-packager`), with a summary per device at
  the end.
- **Start Emulator:** lists your Android virtual devices (AVDs), starts
  the one you pick and waits until Android has finished booting, then
  selects it in the device picker. Stop shuts the emulator down.
- **Log filters:** show only warnings and errors, only errors, or lines
  with some text, in any tab, and save named filters per project.
- **Export Log:** save a tab's output as Markdown or JSON, with the
  command, device, duration and result, to attach to a bug report.
  Secrets are always masked: known token formats, `key=value` pairs whose
  key names a secret, and the secret values of the selected environment
  file. The masking is a heuristic, so the file says so and asks you to
  review it before sharing.
- **Team presets:** shared runs, committed with the project in
  `.gaphunter-react-native.json`:

```json
{
  "version": 1,
  "presets": [
    {
      "name": "Staging release on device",
      "action": "release-android",
      "app": "apps/mobile",
      "env": ".env.staging",
      "installRelease": true,
      "args": ["--active-arch-only"]
    },
    { "name": "Dev client", "action": "start", "app": "apps/mobile", "devClient": true, "clearCache": true, "port": 8082 }
  ]
}
```

`action` is one of `run-android`, `run-ios`, `start`, `release-android`,
`release-ios`. `installRelease` (React Native CLI) builds, installs and
opens a release on the selected device instead of only building it;
`devClient` starts Expo with `--dev-client`. The device isn't part of a
preset: it's the one you have selected. The file is validated as a whole
when it's read, and an error names the member at fault
(`presets[2].port`). Unknown keys are errors, `app` must stay inside the
project, `env` must be a `.env` file name, and `args` accepts only flags
(each starts with `-`) without spaces or shell characters.

Exact flags, from each CLI's own docs: React Native CLI `run-android
--deviceId <adb serial>` (documented as deprecated in favour of `--device
<name>`, but it's the flag that takes the serial `adb devices` prints, and
older CLIs understand it too) and `run-ios --udid <udid>`; Expo `--device
<id>`. Arguments are passed as a list, never through a shell, so simulator
names with spaces are safe.

## Support

- **Bugs and feature requests:** [GitHub Issues](https://github.com/GapHunterLabs/react-native-companion/issues)
- **Questions, or custom rules for a team's codebase:** **contact@gaphunterlabs.com**
- **Security vulnerabilities:** report privately as described in [SECURITY.md](SECURITY.md), not in a public issue.
- **Privacy and network behavior:** [PRIVACY.md](PRIVACY.md)

## Development

```
./gradlew test           # unit and platform tests
./gradlew buildPlugin     # generates build/distributions/*.zip
./gradlew verifyPlugin    # checks compatibility against real IDEs
./gradlew runIde -PdevSandbox=true   # a sandbox IDE with the Pro features open, for local testing only
```

End to end on a device (opt-in, takes minutes):

```
RNC_E2E_APP=/path/to/app RNC_E2E_DEVICE=<adb serial or auto> RNC_E2E_PACKAGE=<application id> \
  ./gradlew test --tests '*RealDeviceE2ETest*'
```

## Support this project

If this tool saved you time, a star on GitHub helps other developers find it: https://github.com/GapHunterLabs/react-native-companion

## License

The source code is licensed under the Apache License 2.0. See `LICENSE`.

The plugin published on JetBrains Marketplace is distributed under the [Gap Hunter Labs End User License Agreement](https://gaphunterlabs.com/eula/) ([Spanish](https://gaphunterlabs.com/es/eula/)). The EULA covers the paid license for the Pro features (bought on JetBrains Marketplace), warranty, liability, and support. It does not restrict any right the Apache License gives you over the source code.
