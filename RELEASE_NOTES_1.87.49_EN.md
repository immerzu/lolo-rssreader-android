# RSS Reader Android 1.87.49

## Summary
Maintenance release with measurable performance improvements: the home screen shows the stored
feed overview sooner and is no longer held up by network fetches and database writes during
start-up; scrolling the article list stutters noticeably less. No new features, no schema or
toolchain changes.

## Changes

### Start-up
- The stored feed overview is drawn before the automatic refresh starts. The refresh now waits
  for the complete list (at most two seconds) instead of a fixed delay, so ten network requests
  no longer compete with the first database query.
- WorkManager is initialised on first use only. Previously the default initialisation opened its
  own database on the main thread during process start.
- The debug log writes its file on a background thread; in the shipped build it stays disabled
  as before.
- The app now reports when the home screen is fully drawn and usable (`reportFullyDrawn`), which
  improves start-up diagnostics and system statistics.

### Scrolling
- Feed rows rebuild their subtitle only when data changes instead of on every redraw; the favicon
  URL is cached per feed.
- Feed icons are drawn without extra subcomposition; the appearance is unchanged (letter
  placeholder while loading and on errors).
- Relative timestamps in the article list are formatted once per timestamp.
- The home screen's database subscriptions stay stable across redraws, removing repeated queries.

## Measured effect
Measured on a Redmi Note 9S (Android 11) with identical data and identical compilation state,
five runs each:

- Article list scrolling: janky frames 4.78 % → 1.10 % (median), 90th percentile 13 → 11 ms.
- Feed overview scrolling: janky frames 2.41 % → 1.02 % (median).
- Start frames in the launch window: 10 → 8.
- Time to first frame (TTID) unchanged at 429 ms (median); time to the complete overview in the
  shipped build is 964 ms (median).

## Technical notes
- Version: 1.87.49
- Version code: 178
- No schema change (database v11), no new dependency, no change to signing or toolchain.
  Existing feeds, articles and favourites are preserved.

## Validation
- `testDebugUnitTest`: 461 tests, 0 failures, 0 errors, 1 skipped (48 suites).
- `lintDebug`: 0 errors, 24 warnings (unchanged).
- `assembleDebug`: successful.
- Device test on alice: start-up, feed overview, article list, favourites, paging, offline start
  and background refresh verified.
