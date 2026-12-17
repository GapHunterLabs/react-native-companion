<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# React Native Companion Changelog

## [Unreleased]

## [2026.1.0]

The version number now follows the year, as JetBrains Marketplace requires
for plugins with a paid tier. Everything the plugin did before stays free.

### Added

- Every command runs in its own tab, with Stop, Restart, Clear and Close
  Tab and its state in the tab title. Stop ends the whole process tree
  (npx, node, Metro or Gradle); closing the tab, the project or the IDE
  does the same, so no dev server is left holding port 8081.
- Check Environment: Node.js, the package manager, installed dependencies,
  the Android SDK, Java, connected devices and their state, iOS on macOS
  and the dev server port, each with the fix when something is missing.
- Checks before a run: a device of the other platform, a device that was
  disconnected, no device at all, and port 8081 already in use (with the
  next free port offered).
- Monorepos: every React Native or Expo app in the project is found, and an
  App picker chooses the folder commands run in.
- The package manager is detected from the `packageManager` field or the
  lockfile: `npx`, `yarn`, `pnpm exec` or `bun x`.
- Clear cache for the dev server (`--reset-cache` / `--clear`).
- `path:line:column` references in the output are links to the file.
- A notification when a long build finishes, or a run fails, while you're
  looking elsewhere.
- The last app, device, environment and Clear cache choice are remembered
  per project.
- Android devices show their model (`SM A325M`), not only the serial.
- Pro: Run on Several Devices, Start Emulator, log filters with saved
  filters, Export Log (Markdown or JSON, secrets masked) and team presets
  in `.gaphunter-react-native.json`.
- Error reports: a failure can be reported to me from the IDE's error
  dialog. Nothing is sent unless you send it.

### Fixed

- Pressing a run button again started another process in the same
  console: the outputs mixed and the earlier process kept running with no
  way to stop it.
- Closing the project left the dev server running.
- When `npx` wasn't on PATH, the button failed with an IDE error instead of
  saying what was missing.
- When `adb` or `xcrun` failed, the device list stayed empty without a
  word.
- An iOS simulator selected with Run Android was ignored silently.
- The environment list offered `.envrc` and template files such as
  `.env.example`.
- The device list offered tvOS and watchOS simulators, which `run-ios`
  can't target.
- `adb` is also found in the Android SDK (`ANDROID_HOME`, the app's
  `local.properties` or the default install folder), not only on PATH.
- An Android build failed with "SDK location not found" when the SDK was
  in its default folder but `ANDROID_HOME` wasn't set. The plugin now
  passes the SDK it found to the commands it runs, without writing
  anything to the project, and Check Environment says so.
- With a dev server from the tool window running, a run command started
  another one and asked "Use port 8082 instead?", a question a tool
  window tab can't answer, so the run waited forever. Runs now use the
  running dev server. When a CLI asks a question anyway, the tab says so.
- On Windows, stopping a run could leave the CLI running under npx's
  `cmd.exe`, holding port 8081. Stop, closing the tab, the project or the
  IDE now end the whole process tree at once.

### Changed

- New plugin icon and a matching tool window icon, each with a light and a dark variant.
- `PRIVACY.md` describes the values the plugin keeps in the IDE's local
  settings, what it runs on your machine, and error reports.

## [0.3.1]

### Fixed

- Review/star CTA now links to this plugin's own Marketplace
  reviews page instead of the vendor's generic plugin list.

## [0.3.0]

### Added

- Expo support. The toolchain is detected from `package.json`: in an Expo
  project the same buttons run `expo run:android` / `expo run:ios` /
  `expo start`, and the release buttons run the local release builds
  `expo run:android --variant release` / `expo run:ios --configuration
  Release` (no EAS account involved). React Native CLI projects behave as
  before. The detected toolchain is shown in the tool window.

### Fixed

- The device picker didn't do anything: the device selected in the
  dropdown was never passed to the run command, so the app always started
  on the default device. It now goes to `run-android --deviceId <serial>` /
  `run-ios --udid <udid>` (or `--device <id>` for Expo), and only to the
  command for its own platform.
- The plugin description still said release bundling and environment
  profiles were "coming in a future release"; both shipped in 0.2.0. The
  description now lists what the plugin does.

### Changed

- "Start Metro" is now "Start Dev Server" (it starts `expo start` in an
  Expo project), and the separate "Refresh Devices" / "Refresh
  Environments" buttons are a single "Refresh" that also re-detects the
  toolchain.

## [0.2.3]

### Added

- Review/star CTA: after 5 commands launched from the tool window (Run
  Android/iOS, Start Metro, Build releases), a one-time notification
  asks whether to rate the plugin on Marketplace, with a permanent
  "Don't ask again" option.

## [0.2.2]

### Fixed

- Tool window no longer shows the generic platform icon in the sidebar —
  the real Gap Hunter Labs mark is now declared via `icon=` on
  `<toolWindow>`.

## [0.2.1]

### Fixed

- Tool window content (run/release toolbars, console) was rendering
  flush against the tool window's own border, with no margin — fixed
  with an 8px empty border on the root panel.

## [0.2.0]

### Added

- One-click release bundling: "Build Android Release" runs
  `react-native build-android --mode=release`, "Build iOS Release" runs
  `react-native build-ios --mode=Release` — the real react-native CLI
  bundling commands, same `OSProcessHandler` execution path as
  run-android/run-ios/start.
- Multi-environment variable profiles: an "Environment" dropdown
  auto-discovers `.env*` files at the project root (the real
  `react-native-config` convention) and sets `ENVFILE` for every
  command run from the tool window when a profile other than "(none)"
  is selected.

## [0.1.2]

### Changed

- Added a strict local `verifyPlugin` gate (catches
  `@ApiStatus.OverrideOnly`/`Internal`/`Experimental` API usage and
  compatibility problems before Marketplace's own verifier would) — no
  user-visible change, confirmed passing clean against all 6 target IDEs.

## [0.1.1]

### Added

- Gap Hunter Labs brand icon (`pluginIcon.svg` / `pluginIcon_dark.svg`).

## [0.1.0]

### Added

- Run `react-native run-android` / `run-ios` / `start` from a tool
  window via `OSProcessHandler` (IntelliJ's own async process API) so
  the IDE never freezes while a command runs — the leading paid
  incumbent has recent, repeated reports of exactly that.
- Android/iOS device and simulator picker, parsed directly from real
  `adb devices` / `xcrun simctl list devices` output.

[Unreleased]: https://github.com/GapHunterLabs/react-native-companion/compare/2026.1.0...HEAD
[2026.1.0]: https://github.com/GapHunterLabs/react-native-companion/compare/0.3.1...2026.1.0
[0.3.1]: https://github.com/GapHunterLabs/react-native-companion/compare/0.3.0...0.3.1
[0.3.0]: https://github.com/GapHunterLabs/react-native-companion/compare/0.2.3...0.3.0
[0.2.3]: https://github.com/GapHunterLabs/react-native-companion/compare/0.2.2...0.2.3
[0.2.2]: https://github.com/GapHunterLabs/react-native-companion/compare/0.2.1...0.2.2
[0.2.1]: https://github.com/GapHunterLabs/react-native-companion/compare/0.2.0...0.2.1
[0.2.0]: https://github.com/GapHunterLabs/react-native-companion/compare/0.1.2...0.2.0
[0.1.2]: https://github.com/GapHunterLabs/react-native-companion/compare/0.1.1...0.1.2
[0.1.1]: https://github.com/GapHunterLabs/react-native-companion/compare/0.1.0...0.1.1
[0.1.0]: https://github.com/GapHunterLabs/react-native-companion/commits/0.1.0
