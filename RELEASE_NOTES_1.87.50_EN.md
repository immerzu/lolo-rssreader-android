# RSS Reader Android 1.87.50

## Summary
Documentation release: the project description on GitHub is now complete and available in three
languages (German, English, Russian). App behaviour is unchanged — the production code is identical
to 1.87.49.

## Changes

### Documentation
- `README.md` (English), `README_DE.md` (German) and the new `README_RU.md` (Russian) describe the
  app in full: purpose, features, installation, privacy and permissions, technical overview,
  development and licence.
- The previous README was a short developer note with seven keywords, without a product
  description, screenshots or download link.
- Screenshots from the store metadata are embedded (German/English); the Russian version points to
  the English images and states so explicitly.
- The F-Droid page and the GitHub releases are linked, with a note that the F-Droid version can lag
  behind the releases.
- Permissions are named exactly (`INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`); privacy
  statements are limited to what is verifiable (local database, no account, no analytics).

### Unchanged
- No changes to features, user interface, database (v11), dependencies, signing or toolchain. No
  performance claims in this release.

## Technical notes
- Version: 1.87.50
- Version code: 179
- The APK is functionally identical to 1.87.49; only the version identifier is new.

## Validation
- `testDebugUnitTest`: 461 tests, 0 failures, 0 errors, 1 skipped (48 suites).
- `lintDebug`: 0 errors, 24 warnings (unchanged).
- `assembleDebug` and the signed release build succeeded; all image and file paths of the three
  README files verified.
