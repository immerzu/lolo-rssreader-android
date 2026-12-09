English | [Deutsch](README_DE.md) | [Русский](README_RU.md)

# RSS Reader for Android

A compact, offline-first RSS and Atom reader for Android. Feeds, articles and favourites are stored
locally; the app works without an account and without a server.

[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Platform: Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-green.svg)
![Language: Kotlin](https://img.shields.io/badge/Kotlin-1.9-purple.svg)

## Screenshots

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-feeds.jpg" width="200" alt="Feed overview">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02-articles.jpg" width="200" alt="Article list">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-reader.jpg" width="200" alt="Reader">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-settings.jpg" width="200" alt="Settings">
</p>

## What the app does

RSS Reader collects RSS and Atom feeds in one list, shows new articles in a compact list and stores
them locally. Articles can be read in the built-in reader, fetched as full text from the original
page, opened in the browser or shared. Background updates are optional and can notify about new
articles.

## Features

**Feeds**
- Subscribe to RSS and Atom feeds, custom title per feed
- Feed overview with unread/total counters, sorting by newest or oldest first, and a reorder mode
- Import and export OPML files; duplicate feeds are recognised by their URL
- Per-feed actions: refresh, mark all read/unread, delete read or non-favourite articles, delete feed

**Reading**
- Article list with paging (loads further articles while scrolling), per-feed unread filter
- Reader with text and images, adjustable article text size (-2 … +2), swipe to the next article
- Full-text mode: fetches the article body from the original page and removes a duplicated title
- Relative timestamps, read state, and restoration of the scroll position when returning

**Search and organisation**
- Full-text search across all stored articles
- Favourites as a separate virtual feed, protected from "delete read articles"
- Share articles and open original links

**Settings**
- Colour scheme: system, light or dark
- Background refresh interval: manual, 15 minutes, hourly, 3/6/12 hours or daily
- Refresh on start, restrict refresh to Wi-Fi, notifications for new articles
- Diagnostics dialog with version, feed/article counts, last refresh, last import and log path

## Installation

- **F-Droid:** <https://f-droid.org/packages/de.lolo.rssreader/> — the F-Droid version can lag
  behind the GitHub releases because the store rebuilds and signs every release itself.
- **GitHub releases:** <https://github.com/immerzu/lolo-rssreader-android/releases> — signed APKs
  (same signing key as the F-Droid builds).
- **From source:** open the repository root in Android Studio and run `gradlew.bat assembleDebug`.

Requirements: Android 8.0 (API 26) or newer.

## Privacy and permissions

- All feeds, articles and favourites stay in the app's local database; there is no account, no
  cloud synchronisation, no analytics and no advertising.
- Permissions declared in the installed APK:
  - `INTERNET` and `ACCESS_NETWORK_STATE` — fetching feeds and article pages.
  - `POST_NOTIFICATIONS` (Android 13+) — optional notifications about new articles.
  - `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` and `FOREGROUND_SERVICE` — added by WorkManager so that
    the optional background refresh can run while the device is idle and resume after a reboot.
  - `de.lolo.rssreader.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` — signature permission from
    AndroidX that keeps dynamically registered broadcast receivers inside the app.
- Cleartext HTTP is disabled; feeds must be served via HTTPS.

## Technical overview

- Kotlin 1.9, Jetpack Compose (Material 3), Navigation Compose
- Room database (schema v11) with KSP, FTS index for search
- WorkManager for optional background refreshes
- Coil for feed icons, OkHttp for network access
- Repository pattern (`FeedRepository`, `SettingsRepository`), DataStore for settings
- Single-module Gradle project, `minSdk 26`, `targetSdk 36`, Java bytecode 17

## Development

```bash
gradlew.bat testDebugUnitTest          # unit tests (JUnit 4 + Robolectric)
gradlew.bat lintDebug                  # Android Lint
gradlew.bat assembleDebug              # debug APK
gradlew.bat exportReleaseApk           # signed release APK (maintainers)
```

- The Kotlin toolchain is pinned to **JDK 21**; verify with `gradlew.bat -q javaToolchains --no-daemon`.
- CI (`.github/workflows/ci.yml`) runs unit tests and Android Lint on every push and pull request
  to `main`; the emulator job for instrumented tests is manual only (`workflow_dispatch`).
- Release signing: `keystore.properties` is local only and never committed. Passwords are read from
  the Windows Credential Manager via `tools/get-signing-secret.ps1`. See
  [RELEASE_CHECKLIST_RSS_READER_DE.md](RELEASE_CHECKLIST_RSS_READER_DE.md).
- Debug builds are signed with the same key as release builds when `keystore.properties` exists, so
  `adb install -r` can switch between them without uninstalling.
- **R8/minification and resource shrinking are permanently disabled** and must not be enabled.
- Retired documents live in `_archiv/` and `docs/archiv/`; they are not maintained.

## Contributing

Bug reports and feature requests are welcome via
[GitHub issues](https://github.com/immerzu/lolo-rssreader-android/issues). Please describe the
Android version, the app version (Settings → Diagnostics) and the steps to reproduce.

## License

Apache License 2.0 — see [LICENSE](LICENSE).
