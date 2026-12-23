# RSS Reader Android 1.87.51

## Summary
Fix release: two reader regressions introduced by the security fixes of 1.87.50 are resolved.
The security fixes themselves remain fully effective.

## Changes

### Reader
- **Blue article title:** Opens the original article in the browser reliably again. The title link
  now uses the app's own scheme (`rssreader-article://open?url=…`) and is handled by the
  WebViewClient even without JavaScript. Cause: the link pointed at the article URL itself
  (= the WebView base URL); clicking it caused no navigation.
- **YouTube videos:** Embedded videos are displayed and played again. JavaScript is enabled
  specifically for actual media tags (`iframe`/`video`/`embed`/`object`) in the already sanitized
  HTML. Cause: the reduced JavaScript heuristic did not detect media, so the player reported
  "enable JavaScript".

### Security unchanged
- HTML sanitization, blocking of dangerous subresource schemes and navigation control (including
  the subframe block) still apply independently of JavaScript.

## Verification
- 494 unit tests / 0 failures / 1 skipped (52 suites), lint 0 errors / 25 warnings.
- Device test (Redmi Note 9S / vivo): YouTube playback (0:01–0:57, scene changes), title link,
  text link, image tap, full text, swipe navigation.

## Artifact
- `RSS-Reader-v1.87.51-release.apk`, 13,083,541 bytes,
  SHA-256 `7145CE37A4BAAAFB172103C052D014AF88AF3AB0211BC39908FB3A9381585670`,
  signer `2fb2657d…`.
- F-Droid: index 180 (1.87.51/180), released.
