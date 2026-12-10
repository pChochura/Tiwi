# Performance results (integration of perf/01..08)

Branch `perf/09-integration` merges the eight performance branches in this order:
02-android-http-cache, 01-baseline, 05-compose-recomposition, 03-android-repository-cache,
04-android-startup, 06-web-server, 07-web-code-splitting, 08-web-data-cache.
Baseline numbers are in [PERFORMANCE_BASELINE.md](PERFORMANCE_BASELINE.md).

## Conflicts and resolutions

| Merge | File | Resolution |
| --- | --- | --- |
| 01 into 02 | `app/.../AppModules.kt` networkModule | `createOkHttpClient(androidContext().cacheDir)` (cache from 02), wrapped with the debug-only `RequestCounter` event listener (from 01). |
| 05 | `build.gradle.kts` (composeReports block) | Took 05's version; it is the same feature as 01's (same property, same output dir), so deduplicated. |
| 05 | `app/.../TiwiApplication.kt` newImageLoader | Kept 05's explicit memory/disk cache config plus `respectCacheHeaders(false)`, and 02's cache-less client: `okHttpClient.newBuilder().cache(null).build()`. |
| 04 | `app/.../TiwiApplication.kt` imports and onCreate | `NetworkClient.init(okHttpClient)` right after `startKoin` (02), then `NewPipeInitializer.start(...)` (04). The old direct `NewPipe.init(OkHttpDownloader...)` call is dropped since 04 moves it to the background. |
| 03, 06, 07, 08 | none | Clean merges (`package.json` scripts: `build` = `vite build && node scripts/compress-dist.js` and `check:size` both present). |

Note: `NetworkClient.init(okHttpClient)` forces the shared OkHttpClient to be built on the main thread, which partly offsets 04's goal of keeping that off the first frame. Worth measuring with the cold start benchmark.

## Verification (this branch)

- `./gradlew testDebugUnitTest :app:assembleDebug`: BUILD SUCCESSFUL.
- `cd web && npm ci && npm test`: 137 pass, 0 fail.
- `npm run build`: OK (hls chunk 599 KB is a lazy chunk, loaded only by the player). `npm run check:size`: initial gzip 122.67 KB, budget 220 KB.
- No integration fixes were needed beyond the conflict resolutions above.

## Web numbers (measured)

Initial load (index.html referenced assets):

| | raw KB | gzip KB | br KB |
| --- | --- | --- | --- |
| Baseline JS (1 chunk) | 1138.7 | 353.5 | 290.9 |
| Now JS (index + react) | 372.1 | 113.9 | 98.0 |
| Baseline CSS | 49.2 | 8.7 | 7.7 |
| Now CSS | 49.2 | 8.7 | 7.7 |
| Baseline total | 1187.9 | 362.2 | 298.6 |
| Now total | 421.3 | 122.7 | 105.7 |

First-load transferred bytes, integrated `server.js` with `Accept-Encoding: br` (Content-Length via curl):

| Resource | bytes |
| --- | --- |
| `/` (index.html) | 468 |
| `index-EoIpCRGr.js` | 60270 |
| `react-oS_qnrG8.js` | 40041 |
| `index-CwNycBgs.css` | 7914 |
| Total after | 108693 (about 106 KB) |

Before: the old server had no compression, so the raw size is transferred: about 1187.9 KB + 0.8 KB index.html, roughly 1,217,000 bytes (about 1.16 MB). That is about 11x fewer bytes (-91%) on first load. The "before" value is derived from baseline raw sizes, not re-measured on the old server. Not measured: browser DevTools timings.

## Targets

| Target | Result | Status |
| --- | --- | --- |
| Web initial JS smaller, no chunk over 500 KB in initial load | 1138.7 to 372.1 KB raw, 290.9 to 98.0 KB br. The 599 KB hls chunk is lazy (player only) and exceeds 500 KB. | Met for initial load; hls chunk over 500 KB (lazy) |
| Web first-load transferred bytes below baseline | about 1.217 MB to 108.7 KB | Met |
| Android TMDB requests, repeat visit near 0 | pending (needs device) | Not measured |
| Details warm load | pending (needs device) | Not measured |
| Home skeleton to content | pending (needs device) | Not measured |
| Home scroll frameOverrun P95 at most 5 ms | pending (needs device) | Not measured |
| Cold start no regression | pending (needs device) | Not measured |
| Compose skippable counts | pending (needs `-PcomposeReports=true` build comparison) | Not measured |

No Android device or emulator was listed by `adb devices`, so no Android numbers were invented.

Commands to complete the Android measurements on a device:

```bash
git checkout origin/master && ./scripts/run_macrobenchmark.sh master-final
git checkout perf/09-integration && ./scripts/run_macrobenchmark.sh integration-final
python3 scripts/compare_macrobenchmark.py master-final integration-final
# request counter: debug build, then Home -> Movies -> Home
adb logcat -s TiwiNet
```

## Known gaps

- Details screen still waits for all seasons (Task 3).
- CatalogScreen still has inline callbacks (Task 8).
- `clearFeedCaches` is not wired to language change (Task 8); cache keys include the language, so no stale data is shown.
- Baseline profile not regenerated (Task 4).
- Focus/press rewrite (`selectablePulse` as `Modifier.Node`) needs D-pad testing on a TV (Task 5).
- Old benchmark results are noisy (HomeScroll P95 4.3 to 20.3 ms; Player "after" run has only 120 frames).
