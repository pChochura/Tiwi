# Compose vs XML: Android TV Home and Details

Date: 2026-12-10/11. Device: `Television_1080p` AVD (Android 16, arm64, 1920x1080, 320 dpi) from the
Android Studio SDK, `-gpu host`. Build: `benchmarkRelease` (R8, baseline profile). Data: real TMDB and
stream API responses (no fakes).

## What was compared

- **Compose**: the current `HomeScreen` / `MovieDetailsScreen`.
- **XML**: `XmlHomeScreen` / `XmlMovieDetailsScreen` in `:feature:xmlui`. They use the same view
  models, states and effects. Only the screen content is a View hierarchy (one `RecyclerView` with a
  5-column `GridLayoutManager`, nested horizontal `RecyclerView`s with a shared view pool,
  `ListAdapter` + `DiffUtil`, Coil). The app shell (navigation bar, overlay menus, toast) stays
  Compose in both variants.
- Switch: intent extra `ui_variant=xml|compose` (`UiVariant`), default Compose. Both variants ship in
  one APK, so every run uses the same binary.

## Method

- 3 rounds, alternating Compose and XML for every benchmark class (`benchmark/run_benchmark.sh`).
- Startup: 8 cold starts per run, `CompilationMode.None` and `Partial` (baseline profile).
  Time to full display (TTFD) comes from `ReportDrawnWhen { !state.isLoading }` (both variants), so it
  includes the real network load of the home feed.
- Scroll: 5 iterations per run, D-pad navigation (`HomeScrollBenchmark`, `DetailsScrollBenchmark` for
  `movie_550` and `show_1396`).
- Scalars: median of the 3 per-run medians. Frame metrics: percentiles over all frames of all runs.
  Jank = share of frames with `frameOverrunMs > 0`.
- Recompositions: `Recomposer:recompose` trace section. Inflation/bind: `Tiwi.Inflate` / `Tiwi.Bind`
  trace sections emitted by the XML adapters (`onCreateViewHolder` / `onBindViewHolder`).
- Raw data: `benchmark/results/{compose,xml}/*.json`, aggregate: `benchmark/results/comparison.json`
  (`benchmark/compare.py`).

## Results

### Cold startup (ms, median of 3 runs)

| Metric | Compose | XML | Diff |
|---|---|---|---|
| TTID, no compilation | 277.0 | 240.7 | -13% |
| TTID, baseline profile | 245.5 | 226.0 | -8% |
| TTFD (content shown), no compilation | 396.4 | 332.4 | -16% |
| TTFD (content shown), baseline profile | 309.9 | 284.3 | -8% |
| Recomposition time during startup, baseline profile | 15.6 | 10.1 | -35% |
| XML inflation + bind during startup, baseline profile | n/a | 10.1 + 1.5 (13 inflations) | |

### Scrolling (D-pad)

| Screen | Metric | Compose | XML |
|---|---|---|---|
| Home | frame CPU P50 / P90 / P95 / P99 (ms) | 3.6 / 5.5 / 18.0 / 19.3 | 3.5 / 4.9 / 6.3 / 19.1 |
| Home | janky frames | 6.1% | 4.5% |
| Home | recompositions per run | 480 | 89 |
| Home | XML inflations / inflate time per run | n/a | 28 / 13.6 ms |
| Details (movie) | frame CPU P50 / P90 / P95 / P99 (ms) | 19.2 / 33.4 / 33.8 / 34.9 | 3.4 / 19.8 / 32.9 / 34.0 |
| Details (movie) | janky frames | 100% | 24.5% |
| Details (series) | frame CPU P50 / P90 / P95 / P99 (ms) | 18.7 / 19.6 / 20.0 / 21.4 | 3.2 / 3.9 / 4.2 / 5.0 |
| Details (series) | janky frames | 100% | 0% |
| Details | recompositions per run | 384 | 43 |

Run-to-run spread was small (TTID within about 10 ms, recomposition counts identical across runs).

## Findings

1. **Details is where the difference is.** Compose Details misses the frame deadline on every frame
   (about 19 ms CPU per frame). It also recomposes once per frame for the whole run (384
   recompositions for about 380 frames) while the user only moves focus. Something on that screen
   animates continuously and makes each frame expensive. The XML version runs the same continuous
   focus pulse at about 3 ms per frame, so the cost is in how the Compose screen invalidates and
   redraws, not in the screen's content. Prime suspects to check in the Perfetto traces: the
   `alpha(0.5f)` + `gradientForeground()` full-screen backdrop in `PosterSectionContent` (an
   offscreen layer redrawn every pulse frame), and the `selectablePulse` animation on the focused
   Watch button driving the frame clock.
2. **Home is about even.** Median and P90 frame times are the same. Compose has a heavier P95 tail
   (18 ms vs 6 ms) and 1.6 points more jank. Compose also recomposes once per frame here, but those
   frames are cheap.
3. **Startup is 8 to 16% faster with XML**, about 20 to 65 ms on the emulator. Part of it is less
   Compose work in the first frames. The XML side pays about 12 ms for inflating 13 views.
4. **APK size does not improve.** Moving Home and Details to XML cannot remove Compose (the
   navigation, the overlay menus, the player and all other screens use it). It adds
   `androidx.recyclerview` (about 60 KB of dex) and the new module. The benchmark APK with both
   variants is 98.9 MB, dominated by native libraries; a Compose-only APK was not built for an exact
   diff.

## Recommendation

Do not migrate to XML. The data shows one Compose screen (Details) with a performance bug that XML
happens to avoid, not a general Compose cost: on Home the two are within noise at the median. Fixing
the per-frame recomposition and redraw on Details should bring it to XML levels while keeping one UI
toolkit. Re-measure with the same benchmarks after the fix. Consider XML only if a fixed Compose
Details still trails by a meaningful margin on a real TV device.

## Caveats

- Emulator results are relative only. The emulator renders through the host GPU, and absolute frame
  and startup times on a TV box will differ (usually slower, which would widen the gaps).
- Real data means network noise. It mainly affects TTFD and the generated rows on Home. Runs were
  alternated so drift affects both variants equally. One XML TTFD run failed (transient) and was
  rerun.
- Visual parity was checked by screenshots side by side. The XML loading skeleton is static (the
  Compose one shimmers), and some motion details differ (featured carousel uses a crossfade on the
  backdrop only).
