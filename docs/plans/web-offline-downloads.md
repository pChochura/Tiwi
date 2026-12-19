# Web: offline downloads

Scope: `web/` only. Android is untouched. `./scripts/bump_version.sh` still bumps both platforms in lockstep when this ships (see AGENTS.md).

## 1. What the code does today (constraints the plan builds on)

| Area | Current state | Consequence |
|---|---|---|
| Service worker | [sw.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/public/sw.js) caches nothing, `fetch` handler is empty. Registered in prod only ([main.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/main.jsx)). | The app cannot start offline. The SW has to be rewritten and built by Vite so it can import tested modules. |
| Sources | [streamApiClient.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/data/api/streamApiClient.js): `startExtraction` reads an SSE stream and calls `subscribeStreamKey` listeners with `PARTIAL` responses as providers answer. Grouping and ranking live in [videoUrlResolver.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/data/api/videoUrlResolver.js) (`sourceGroupKey`, `sourceSizeGb`, `autoResolution`). | The live source list can reuse this pipeline as is. |
| Media transport | [proxyHandler.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/server/proxyHandler.js) streams any public URL, forwards `Range`, rewrites HLS playlists to `/api/proxy?...`, has an SSRF guard. Per-source `headers` are passed as a query param. | Download requests go through `/api/proxy` with `Range`. Sources flagged `directOnly` (Byse extraction) may not be proxy-able and need a probe. |
| Player | [PlayerScreen.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/screens/PlayerScreen.jsx) uses native `<video>` or lazy `hls.js`. | A local URL served by the SW plugs into the same code paths. |
| Lektor | [edgeLektorPlayback.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/player/lektor/edgeLektorPlayback.js) prefetches 8 cues ahead and calls `POST /api/tts` per cue. The response is MP3 plus `X-Speech-Start-Ms` and `X-Speech-End-Ms` headers. Text goes through cleaner, normalizer, sentence grouper and prosody conditioner first. | Offline voice-over means pre-rendering those exact clips and answering the same call from local storage. |
| Stores | `createPersistedStore` (localStorage) for user data. Home snapshot is in `sessionStorage` ([homeSnapshot.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/data/local/homeSnapshot.js)). TMDB cache is in-memory ([ttlCache.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/data/api/ttlCache.js)). | None of it survives a browser restart. Offline browsing needs a persistent last-known layer. |
| Menus | [contextMenuBuilder.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/components/contextMenuBuilder.js) builds item lists. [TiwiOverlayMenu.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/components/TiwiOverlayMenu.jsx) renders them. Player source menu is in [playerMenuBuilder.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/menus/playerMenuBuilder.js). | The download overlay is a new builder following the same shape. |
| Metadata | `getMediaDetails` and `metaInfo` (countries, runtimeMinutes, ...) in [tmdbClient.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/data/api/tmdbClient.js). | Source of the stored metadata. |

## 2. Key decisions

1. **Video bytes in OPFS (Origin Private File System), one append-only file per download.** The SW serves `Range` requests with `file.slice()`, which is lazy and does not load the file into memory. Cache Storage is not suitable for multi-GB files because `Cache.match` ignores `Range`, so the SW would have to read the whole body.
2. **Writes happen in a dedicated Worker with `createSyncAccessHandle`.** It works in Chromium, Firefox and Safari. `createWritable` on the main thread does not work everywhere.
3. **Metadata in IndexedDB** (`tiwi-offline` database). Small and structured.
4. **Edge TTS clips in Cache Storage**, one entry per clip, keyed by a synthetic URL. The original response headers (`X-Speech-Start-Ms` and `X-Speech-End-Ms`) are stored with the clip. Clips are small, so `Cache.match` fits. No custom pack format is needed, and the offline lookup mirrors the online call.
5. **Downloads run while the app is open (any tab or installed PWA).** A Web Lock ensures only one engine runs. Downloads resume on next open. Truly closed-app downloading needs the Background Fetch API (Chromium Android only). It is listed as an optional later phase, not v1.
6. **No DRM (EME).** Encrypted-with-DRM streams are shown as "not available for download". Plain AES-128 HLS is supported.
7. **Two ids.** Downloads are keyed by the app's `movie.url` (so every card and menu can look them up) and also store `tmdbId` and, for series, season and episode.

## 3. Data model

IndexedDB `tiwi-offline` v1:

```
downloads    key: id  ("movie:<tmdbId>" | "show:<tmdbId>:<s>:<e>")
  url, tmdbId, isTvShow, season, episode, showUrl
  status: queued | probing | downloading | paused | processing | completed | failed | needs_source
  source: { serverName, version, quality, filename, sourceGroupKey, reportProvider, reportUrl, resolvedUrl, headers, protocol: 'mp4'|'hls' }
  media:  { opfsName, totalBytes, writtenBytes, mime, durationSec, hlsIndexId? }
  progress: { video: 0..1, subtitles: 0..1, voiceover: 0..1, speedBps, etaSec }
  options: { subtitleLangs[], lektor: { voiceName, rate, pitch, volume, prosodyVersion } | null }
  error: { code, message, retryAt }
  createdAt, completedAt, lastPlayedAt
details      key: id   full metadata snapshot (see section 6)
shows        key: tmdbId  show-level metadata shared by episodes
hlsIndex     key: downloadId  [{ n, offset, length, duration, keyId? }], init segment, rewritten playlist text
subtitles    key: [downloadId, lang]  { label, format, text, origin, sdh, forced }
lektorPacks  key: [downloadId, voiceName]  { fingerprint, total, done, bytes, state }
introSegments key: downloadId  skip-intro/credits ranges (reuse introSegments.js output)
```

Cache Storage:

- `tiwi-offline-tts-v1`: key `/offline/tts/<downloadId>/<voice>/<clipHash>.mp3`.
- `tiwi-offline-images-v1`: poster, backdrop, logo, still and cast photos of downloaded titles. Fetched with `mode: 'cors'` (TMDB serves `Access-Control-Allow-Origin: *`) so quota is not padded as for opaque responses.

In-memory mirror: `downloadsStore` (same `subscribe/get` shape as `createStore.js`) holding slim records, hydrated from IDB at boot and synced across tabs with `BroadcastChannel('tiwi-downloads')`. Hooks: `useDownloads()`, `useDownloadStatus(movie.url)`. Cards and menus read from the mirror only, so rendering stays synchronous.

## 4. Module layout (new)

```
web/src/offline/
  db.js                    IDB open/migrate, typed helpers
  downloadsStore.js        mirror + hooks + BroadcastChannel
  downloadManager.js       queue, concurrency, state machine, Web Lock, retry/backoff
  downloadWorker.js        dedicated Worker: fetch -> OPFS (sync access handle)
  mp4Downloader.js         ranged chunk download, resume
  hlsDownloader.js         playlist parse, variant pick, segment/key/init download
  sourceProbe.js           HEAD/Range probe through /api/proxy
  downloadSources.js       live source list model (merge, rank, support flags)
  metadataSnapshot.js      builds `details` record + pins images
  subtitleDownloader.js    picks and stores subtitle tracks
  lektorPlan.js            cue -> clip plan (reuses lektor modules)
  lektorDownloader.js      synthesizes plan into Cache Storage
  offlineClipProvider.js   Cache lookup used by edgeLektorPlayback
  storageQuota.js          estimate(), persist(), cleanup
  connectivity.js          store + useOnlineStatus()
  swRouting.js             pure routing functions used by the SW (unit-testable)
  notifications.js         page-side permission + SW messaging
web/src/sw.ts-or-js       built by Vite as a separate entry (replaces public/sw.js)
web/src/screens/DownloadsScreen.jsx
web/src/components/DownloadSourcesMenu.js   (overlay builder)
web/src/components/DownloadBadge.jsx, DownloadProgressRing.jsx, OfflineBanner.jsx, OfflineEmptyState.jsx
```

## 5. Download engine

### 5.1 State machine

```
queued -> probing -> downloading -> processing -> completed
              |           |  ^           |
              |           v  |           v
              |        paused        (lektor/subs failures do not fail the video)
              v
        needs_source  (URL expired / 403 / 410: re-resolve, see 5.4)
        failed        (after N retries; manual retry button)
```

- `processing` covers the voice-over and subtitle work that follows the video. The title becomes playable at `completed` of video bytes. Voice-over keeps its own progress and state in `lektorPacks`.
- Concurrency: default 1 video download at a time (setting 1-3). TTS synthesis runs in parallel with video for the same title.
- Single engine per origin: `navigator.locks.request('tiwi-download-engine', ...)`. Other tabs only render state from the BroadcastChannel.
- Persistence is write-ahead: `writtenBytes` is updated in IDB after each chunk is flushed, so a killed tab resumes from the last flushed byte.

### 5.2 Progressive MP4 (and other single files)

1. Probe through `/api/proxy`: `Range: bytes=0-0` gives `Content-Range` (total), `Accept-Ranges`, `Content-Type`, ETag. This is also how the overlay labels a source as supported.
2. Download in 4-8 MB `Range` chunks, 2 in flight, written at the right offset by the worker. Use `If-Range` with the ETag on resume.
3. If the upstream ignores `Range` (returns 200), stream the whole body once. Resume is not possible, so the UI warns "cannot be resumed" and a restart begins from zero.
4. Verify `writtenBytes === totalBytes`, then mark the video complete.

### 5.3 HLS

1. Fetch the master playlist (proxy already rewrites URIs). Pick the variant matching the chosen source's `quality`, otherwise the highest below the user's preferred quality. Include the matching `#EXT-X-MEDIA` audio group (all audio tracks, since the Lektor setting may want the original audio) and drop other variants.
2. Fetch the media playlist and list init segment (`EXT-X-MAP`), segments and AES-128 keys (`EXT-X-KEY`). Reject `SAMPLE-AES`/DRM key formats with `error.code = 'drm'`.
3. Download segments with 4 parallel requests, appending to one OPFS file. The `hlsIndex` records `{offset, length}` per segment. Total size is estimated from `BANDWIDTH x duration` until finished, then exact.
4. Store a rewritten playlist whose URIs are `/offline/<id>/seg/<n>`, `/offline/<id>/init`, `/offline/<id>/key/<k>`.
5. Progress is segments done / total segments, weighted by duration.

### 5.4 Expired or failing URLs

Sources often return signed, short-lived URLs. On 401/403/410, or when the host starts failing, the manager moves to `needs_source` and re-runs `startExtraction({ force: true })` for the title. It matches the original by `sourceGroupKey` plus `filename` (fallback: same provider and resolution, using `pickNextSource` semantics). If found, it continues from `writtenBytes`. For MP4 it verifies `Content-Length` matches the stored total, otherwise it asks the user to choose again (notification and in-app prompt).

### 5.5 Server impact

Multi-GB transfers pass through the Node proxy. Add to `proxyHandler.js`:

- A `download=1` flag that skips analytics and allows long timeouts.
- A per-user concurrent-stream cap (default 3) returning `429` with `Retry-After`, which the client honors.
- A per-user daily byte cap on `download=1` requests (default 50 GB per rolling 24 h, env `DOWNLOAD_DAILY_BYTES_CAP`, `0` disables). Counted in memory per authenticated user and reset on restart, which is enough for a self-hosted setup. Exceeding it returns `429` with `Retry-After`. The client pauses the item with `error.code = 'server_cap'` and shows a clear message.
- A global switch `DOWNLOADS_ENABLED` (default on) so the operator can turn the feature off.
- No buffering of non-playlist bodies (already streamed).

## 6. Metadata stored with each download

`metadataSnapshot.js` builds the record from `getMediaDetails` (and the existing detail sections), so the offline details screen renders without the network:

- Identity: `url`, `tmdbId`, `isTvShow`, `titlePl`, `titleEn`/original title, `tagline`.
- Descriptive: `description`, `year`, release date, `countries`, `genres`, `runtimeMinutes`, `certification`, `originalLanguage`, spoken languages.
- Ratings: `tiwiRating`, `imdbRating`, `filmanRating`, `voteCount`.
- People: directors, top 15 cast with character names and photos.
- Collection: collection name and its parts (title, year, poster) so the "collection" section can still show titles (marked offline-unavailable unless also downloaded).
- Series: show record plus, per downloaded episode, season/episode number, name, overview, air date, runtime, still image. Also the list of all episodes known for navigation, with a `downloaded` flag per episode.
- Images pinned in `tiwi-offline-images-v1`: poster, backdrop, logo, stills, cast photos.
- Playback helpers: intro/credits segments (via `introSegments.js`), so skip-intro still works offline.
- `schemaVersion` and `savedAt`. The record can be refreshed when the user opens the title online, without touching downloaded bytes.

If `metaInfo` lacks a field above, extend `tmdbClient` parsing (a small change) rather than fetching a second time in the downloader.

## 7. Source selection overlay (live)

Entry points: details screen "Download" button, context menu "Download" (`ContextOption.DOWNLOAD`, shown as a quick action when space allows), and the Downloads screen "Add".

Behavior:

1. Opening the overlay calls `startExtraction({tmdbId, isTvShow, season, episode})` for exactly one movie or one episode. There is no season or batch download in v1: each episode row on the details screen has its own download button and opens its own source overlay.
2. `downloadSources.js` subscribes with `subscribeStreamKey(key, cb)`. Each `PARTIAL` response is merged into the list model, and the overlay re-renders from that model. Unsubscribe on close.
3. Header row: "Searching sources..." with a spinner while status is `PENDING` or `PARTIAL`. It turns into "N sources" at `READY`, and into an error with Retry at `ERROR` with zero links.
4. Each source item: provider name (`serverName`), `value`: quality, size (`sourceSizeGb` or probed size), version (`Lektor`/`Dubbing`/`Napisy`/`PL`). Sections follow `sourceGroupKey` grouping used by the player menu.
5. Ordering: ranked by the same preference logic as the player (`autoResolution`, `mirrorPenalty`, preferred quality from settings). The top item is a pinned "Recommended" with a **Download** action. New sources are inserted by rank, but the focused item is tracked by URL so focus and scroll do not jump. New rows get a short highlight.
6. Support probing: each new source gets a background probe (limit 3 concurrent) through `sourceProbe.js`. States: `checking` (small spinner), `ok` (size shown), `unsupported` (disabled row with reason: "Streaming only", "DRM", "Not reachable"). Sources the player marks `directOnly` stay `checking` until the probe proves they work through the proxy.
7. Options block under the list, only shown when relevant:
   - Subtitles: toggle with language chips (default: the user's subtitle settings).
   - Voice-over (Lektor): toggle, voice (Marek/Zofia, default from Lektor settings), estimated extra size ("~25 MB"). Disabled with a reason if no Polish subtitle exists yet (and re-enabled live when one shows up).
8. Selecting a source enqueues the download, closes the overlay, shows a toast, and the card/button flips to `queued`.

Implementation note: the overlay needs a menu that can update while open. Confirm how `TiwiOverlayMenu` receives props today (the player rebuilds its menu with `isLoadingSources`). If the overlay stores a static menu object, add an `overlayMenuFactory`/`subscribe` prop so App re-renders the open menu when the model changes.

## 8. Subtitles

At enqueue time (and again when the engine is running if the title had none):

1. Collect candidates: the chosen source's own `subtitles` plus the existing repository pipeline (`subtitleRepository.js`, `subtitleRanking.js`, `/api/subtitles`). Use `findMatchingSubtitle(subtitles, settings)` per requested language.
2. Download the text through the same server path used by the player (charset decoding in `subtitleDecoder.js`), normalize to SRT, store in `subtitles`.
3. Always attempt a Polish track when Lektor is on, since Lektor needs Polish cue text. Keep SDH/forced flags.
4. Subtitle alignment (`subtitleTrackAligner`, cross-correlation with `BIN_MS = 100`) needs the media. It runs on first offline playback against the local file and the resulting offset is saved on the `downloads` record. Lektor clips are independent of that offset (it is applied at play time through `adjustedCuePosition`).
5. Track list shown in the offline player menu comes from `subtitles` only (no network search while offline).

## 9. Voice-over (Edge TTS) download

### 9.1 What is stored

One MP3 clip per **planned utterance**, not per raw cue. `lektorPlan.js` runs the exact pipeline that playback runs: `polishSubtitleCleaner` -> `polishTextNormalizer` -> `lektorSentenceGrouper` -> `polishProsodyConditioner`, then computes `rate` with `calculateNeuralRatePercent` from the cue duration, using `DEFAULT_NATURAL_MS_PER_CHAR` as the baseline. Output: an ordered list of `{ cueIndex(es), text, voiceName, rate, pitch, volume }`.

- Clip key: `clipHash = sha1(text | voiceName | rate | pitch | volume | PROSODY_VERSION)`. Identical lines (such as "Yes.") are synthesized once.
- Entry: Cache Storage Response with the MP3 body and headers `Content-Type: audio/mpeg`, `X-Speech-Start-Ms`, `X-Speech-End-Ms`.
- Pack bookkeeping in `lektorPacks`: `fingerprint` (voice, rate, pitch, volume, `PROSODY_VERSION`, subtitle text hash), `total`, `done`, `bytes`, `state`.
- Size: roughly 1,200-1,800 clips for a film at about 12-20 KB each, so about 20-35 MB. Show this estimate in the overlay.

Only voices already in `ALLOWED_EDGE_VOICES` and `lektorModels` are allowed. Piper and system voices are not downloaded.

### 9.2 Synthesis

- Client calls the existing `POST /api/tts` (via the same `synthesizeEdgeTtsOverHttp` helper) with concurrency 3, exponential backoff, and `Retry-After` on 429/502. No server change is needed for v1.
- If load tests show the per-request websocket to Edge is a bottleneck, add `POST /api/tts/batch` (array of texts, streamed NDJSON of base64 clips) as a follow-up.
- Resumable: before synthesizing, a clip whose `clipHash` is already in the cache is skipped, so a restart costs nothing.
- Order: synthesize in playback order so the film is usable with a partial pack (see 9.4).
- Failure handling: a clip that fails 3 times is skipped and counted in `lektorPacks.failed`. The pack state becomes `partial`, shown in the Downloads row as "Voice-over incomplete (3 lines)" with a retry action.

### 9.3 Playback

- `createEdgeLektorPlayback` gets an injectable `synthesize` function (today it is the module-level `synthesizeEdgeTtsOverHttp`). Offline mode passes `offlineClipProvider.synthesize(plan clip)`, which does `caches.match` and returns the same `{ audioBytes, mimeType, speechStartMs, speechEndMs }` shape. Everything after that (trimming, ducking, EMA, residual speed through `calculateResidualEdgeSpeed`) stays untouched.
- Offline player uses the same plan builder with the same inputs, so keys match. If the user changed voice, rate or pitch since downloading, the fingerprint differs: the Lektor menu shows "Voice-over for Marek is downloaded" and offers "Download <voice>" (online) instead of silently producing nothing.
- Online with a missing or partial clip: fall back to the network call and (optional, off by default) write the result to the cache.
- Offline with a missing clip: skip the cue silently and show one subtle toast per session.

### 9.4 Partial availability

The title is playable as soon as the video completes. Voice-over progress shows separately. Playing with a partial pack is allowed while online (missing clips come from the network) and offline (missing clips skipped).

## 10. Offline playback

1. SW routes (pure logic in `swRouting.js`):
   - `/offline/<id>/media.mp4`: reads the OPFS file, answers `Range` with `206`, `Content-Type`, `Accept-Ranges: bytes`.
   - `/offline/<id>/index.m3u8`, `/seg/<n>`, `/init`, `/key/<k>`: from `hlsIndex` plus the same OPFS file.
   - `/offline/tts/...`: Cache Storage lookup.
2. `PlayerScreen` receives `{ offline: true, url: '/offline/<id>/...' }`. In offline mode it skips: stream extraction, `/api/proxy` wrapping (`canNormalizeSource`), source switching and broken-stream reports, remote subtitle search, telemetry that needs the network (queued instead).
3. Progress, watch history and favorites write to the existing stores (already local). Existing sync runs on reconnect; add a `connectivity` listener that triggers one sync flush on `online`.
4. Resolver rule: when a title has a completed download, "Play" prefers offline playback only when offline or when the user selected "Play downloaded" (default: use the download whenever it exists, since it starts instantly; a setting can turn this off).

## 11. UI

### 11.1 Dedicated icon and status

- New glyphs in [Icons.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/components/Icons.jsx) and [menuIcons.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/components/menuIcons.jsx): `download` (arrow into tray), `downloading` (progress ring), `download_done` (filled circle with check and down arrow, visually distinct from favorite heart and watchlist bookmark), `download_off`.
- `DownloadBadge` is placed at the poster's bottom-left on `MediaCard` (and hero/details/search/watch history cards). It shows: nothing (not downloaded), a ring with percent (in progress), the `download_done` glyph (available offline), an alert glyph (failed).
- Series card: badge shows the glyph if at least one episode is downloaded, with a count ("3").
- Details screen: the primary download button has states `Download` / `Queued` / `42%` (tap = pause) / `Downloaded` (tap opens a menu: Play, Remove, Change voice-over). Each episode row has the same states.

### 11.2 Downloads collection

New route `downloads` (hash `#downloads`) in `App.jsx`, a navigation bar entry in [TiwiNavigationBar.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/components/TiwiNavigationBar.jsx), also reachable from the settings menu.

- Sections: **In progress** (rows with poster, title, source label, progress bar, speed, ETA, voice-over sub-status, pause/resume/cancel), **Downloaded** (grid reusing `MoviesGridSection`; series grouped per show with episode count and size, tapping opens the show's downloaded episodes), **Needs attention** (failed or `needs_source`, with Retry/Choose source).
- Storage bar: used by downloads vs `navigator.storage.estimate()` quota; "Free up space" action; sort (recent, title, size), multi-select delete.
- Long-press context menu: Play, Open details, Remove download, Re-download voice-over.
- Empty state: "Nothing downloaded yet" with a short explainer and button "Browse" (disabled offline).
- Keyboard/D-pad focus keys follow the existing `focusPrefix` pattern (e.g. `downloads_item_`).

### 11.3 Progress inside the app

- Badge rings on cards (reads `useDownloadStatus`).
- Nav bar badge: small ring when any download is active, count of failures otherwise.
- Toasts for `queued`, `completed`, `failed` through `showAppToast`.
- Updates are throttled to about 4 per second per item to avoid re-rendering the whole grid.

### 11.4 Progress notification

- Permission requested once, on the first download tap (user gesture), with an explanation sheet. If denied, the in-app progress still works and the settings menu shows how to enable it.
- The SW owns notifications (`registration.showNotification`), driven by messages from the manager.
  - One notification per active download: `tag: 'dl-<id>'`, `renotify: false`, `silent: true`, body "42% - 1.2 of 2.8 GB - 4.1 MB/s" (plus "Voice-over 62%" when relevant), poster as `icon`, `actions: [Pause, Cancel]`.
  - Updates every 10 s or at 5% steps, whichever is later. The web has no native progress bar in plain notifications (only Background Fetch gets one on Chromium Android).
  - Shown only when the document is hidden. A visible app shows the in-app UI only.
  - Completion/failure replace it with a new notification (sound on), clicking opens `#downloads` (or the title for a single completion).
- `notificationclick` focuses an existing client or opens the app. Action buttons post messages back to the manager.
- iOS: works only for the installed PWA. Document this limitation in the settings text.

## 12. Offline use of the app

### 12.1 Shell and data caching

- SW built by Vite. A build step emits a precache manifest of hashed assets (JS chunks including lazy screens in [lazyScreens.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/lazyScreens.js), CSS, icons, manifest, fonts). Cache name includes the package version. The activate step removes old caches. `hls.js` chunk is precached so offline HLS works.
- Navigation requests: network first with 3 s timeout, fallback to cached `index.html`. Only 2xx responses are cached, so a 401 from router auth never poisons the cache.
- `/api/*` is never cached by the SW (auth and freshness). Exceptions are the explicit `/offline/*` routes.
- TMDB images: stale-while-revalidate in a bounded LRU cache (about 300 entries, CORS mode). Pinned images of downloads live in their own cache and are never evicted by the LRU.
- TMDB JSON: add a persistent last-known layer under `tmdbClient` (IndexedDB table `apiCache`, key = request, `savedAt`). TTL logic stays as is when online. When offline or on network error, return the stored value even if expired. Cap at 20 MB with LRU.
- Move the Home snapshot from `sessionStorage` to persistent storage (keep the 200,000 char budget, same language/version checks, add `savedAt` display).

### 12.2 Connectivity

`connectivity.js`: store with `online` / `offline` / `unknown`, fed by `online`/`offline` events, fetch failures on key calls, and a lightweight `GET /api/stream?health=1` ping (3 s timeout, only when the browser claims online but a request failed). `navigator.onLine` alone is not trusted.

### 12.3 Behavior when offline

- Boot: skip any blocking auth or sync call. The session cookie lasts 30 days, and the cached shell starts regardless. Verify the auth gating in `App.jsx` and `sessionStore.js` so no request failure sends the user to the login screen.
- An `OfflineBanner` appears below the nav bar: "You're offline. Showing saved content." with a button to Downloads.
- **Home/Catalog/Search/Details with cached data:** render from the persistent cache. Cards of titles that are not downloaded are dimmed and non-playable (tap shows a toast "Not available offline"); downloaded ones keep a normal look and show the badge. Search runs only over downloaded titles plus watch history.
- **No cached data (fresh install, cleared storage, language change):** `OfflineEmptyState` with an offline illustration, a short explanation, and the downloaded collection shown inline (or a "Nothing downloaded yet" message).
- **Details of a downloaded title:** built entirely from the `details` record. Online-only sections (recommendations, actor filmographies, collection parts not downloaded) are hidden or dimmed.
- Navigation bar offline: Home, Downloads, Settings stay enabled; Catalog and Search are replaced by the offline variants described above.
- Watch progress and favorites keep working and sync after reconnect.

## 13. Settings and housekeeping

New "Downloads" group in [appSettingsMenu.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/menus/appSettingsMenu.js) with keys in `settingsStore.js`:

- Simultaneous downloads (1-3).
- Download on Wi-Fi only (best effort via Network Information API, Chromium only; hidden elsewhere).
- Include subtitles by default, include voice-over by default.
- Delete watched downloads after N days (off by default).
- Storage: show usage, "Remove all downloads" (confirm).
- Notifications status and hint.

Storage safety:

- Call `navigator.storage.persist()` on the first download so the browser does not evict data under pressure.
- Before enqueueing, compare the estimated size with `quota - usage`. If it does not fit, show the overlay row disabled with "Not enough space" (computed live as probe sizes arrive).
- Quota errors in the worker pause the download with `error.code = 'quota'` and a notification.
- Logout: downloads are device-local, not account data. `clearAllLocalData` leaves them alone by default. The logout dialog gets a checkbox "Also remove downloads" (default off), and the removal runs as a separate `removeAllDownloads()` call.

## 14. i18n, analytics, tests

- All strings in `strings.en.js` and `strings.pl.js` (zero hardcoded text rule from the README), including notification texts, which the SW gets from the page in messages (the SW does not load i18n by itself).
- Analytics events (`analyticsEvents.js`): `download_started`, `download_completed`, `download_failed` (code), `download_paused`, `download_deleted`, `offline_play`, with the existing `contentData`.
- Unit tests (`node --test`, pure modules, same style as `test/*.test.js`): state machine transitions, Range chunk planner and resume, HLS parser/rewriter and variant picker (extend the pattern of `rewriteHlsPlaylist`), source list merge and ordering stability, probe result mapping, lektor plan determinism and `clipHash`, offline clip provider shape equals the online result, notification throttle, SW routing (`206` range math), connectivity store, snapshot persistence, storage fit calculation.
- Manual matrix (Chrome desktop, Chrome Android installed PWA, Safari macOS, iOS PWA, Firefox): download MP4 and HLS, pause/resume, kill tab mid-download, offline cold start, airplane mode playback, quota full, notification permission denied, expired URL.

## 15. Delivery phases

Each phase ends with `npm test` green and a working slice.

| # | Phase | Output | Exit check |
|---|---|---|---|
| 0 | Spikes (1-2 days) | OPFS worker write + SW `Range` serve of a 2 GB file; HLS segment download through `/api/proxy`; probe of `directOnly` sources; `TiwiOverlayMenu` live update behavior | Findings recorded here; decisions in section 2 confirmed or changed |
| 1 | Offline shell | Vite-built SW, precache, navigation fallback, persistent Home snapshot and API cache, connectivity store, offline banner and empty state | Cold start in airplane mode shows cached Home or the empty state |
| 2 | Storage and store | `db.js`, `downloadsStore`, quota helpers, badge components and icons | Cards show badges from fixture data |
| 3 | MP4 engine | Manager, worker, probe, resume, in-app progress, Downloads screen (basic) | A real MP4 downloads, survives tab kill, plays offline |
| 4 | Source overlay | Live list, probing, ranking, menu entry points | New providers appear while open without focus jumps |
| 5 | HLS engine | Playlist handling, keys, offline manifest | An HLS title plays offline with seeking |
| 6 | Metadata + offline details | Snapshot builder, pinned images, offline details screen, series support | Details render with the network disabled |
| 7 | Subtitles | Download and offline track menu | Subtitles on offline playback |
| 8 | Voice-over | Plan builder, synthesizer, injectable provider, partial states | Lektor reads a full film offline |
| 9 | Notifications | SW notifications, actions, permission flow | Progress visible with the tab in background |
| 10 | Settings, cleanup, polish | Settings group, auto-delete, logout option, analytics, i18n pass | Full manual matrix |

Per AGENTS.md this is a substantial change (new engine, auth-adjacent boot, SW). Stop after phase 3 and after phase 8 for local testing approval before committing, then bump versions, push and publish as usual.

## 16. Risks

| Risk | Mitigation |
|---|---|
| Browser kills background tabs, so downloads pause | Resumable by design, Web Lock, optional Wake Lock while visible, Background Fetch later |
| iOS Safari storage limits and eviction | `persist()`, honest limit messaging, test on a real device in phase 0 |
| Signed URLs expire mid-download | Re-resolve flow (5.4) |
| Proxy bandwidth and abuse | Per-user cap, `429` handling, optional admin switch (env flag) |
| Edge TTS rate limits during 1,500 requests | Concurrency 3, backoff, resume, optional batch endpoint |
| Lektor plan drifts from playback pipeline | Plan builder imports the same modules, `PROSODY_VERSION` constant, fingerprint check, test comparing plan to live pipeline output |
| Stale shell after deploy | Versioned cache, `skipWaiting` plus a "New version available" reload prompt (not an automatic reload during playback) |
| SW bug breaks the app for everyone | Kill switch: the SW checks `/sw-kill.json`-style flag on boot or a remote-config key, and unregisters |

## 17. Decisions (confirmed)

1. Logout asks whether to also remove downloads (checkbox in the logout dialog, default off).
2. Series: every episode is downloaded individually, each with its own source choice. No season or batch shortcuts in v1.
3. Downloads run only while the app is open. Background Fetch is out of scope for v1.
4. The server enforces a reasonable cap on proxied download traffic (see 5.5).
5. A second Lektor voice is a separate pack and can be added later without redownloading the video.

## 18. Phase 0 findings (static code review)

Browser spikes (OPFS with 2 GB `Range` serving, iOS Safari quota) cannot be run from the implementation environment. They stay on the manual test matrix in section 14. The code review below changed the design in these places:

1. **Server injects the session into the shell.** `server.js` writes `window.__ENV__` and `window.__INITIAL_SESSION__` into `index.html` and `/env.js` per request. A cached copy would hold a stale login token and could silently sign a logged-out user back in. The SW therefore (a) caches `index.html` and `/env.js` with `window.__INITIAL_SESSION__` replaced by `null`, and (b) drops the shell cache on logout. Offline, the session comes from `sessionStore` (localStorage), which already works.
2. **`/env.js` must be cached.** `index.html` loads it as a blocking script. Without it offline, `window.__ENV__` is undefined and the TMDB key is missing. It is network-first with cache fallback.
3. **The overlay menu is static.** `App.jsx` stores `overlayState.menuData` as a plain object. Only the settings overlay rebuilds live (`AppSettingsOverlay` subscribes to stores). The source overlay follows that pattern: a new overlay kind `component` that renders a React element, so it can subscribe to the stream cache while open.
4. **Lektor rate is dynamic.** `launchPrefetchJob` computes the target rate from `naturalMsPerChar` (an EMA that changes while playing) and the next cue. A rate-based clip key would never match. The clip key is therefore `hash(text | voice | pitch | volume | PROSODY_VERSION)`. The rate used at download time is stored as clip metadata. Playback already corrects with `calculateResidualEdgeSpeed` from the clip's real speech start/end headers.
5. **Latent bug:** `estimateTtsDurationMs` in `edgeLektorPlayback.js` calls itself for non-WAV audio (infinite recursion if ever reached). It is only reached when the speech headers are missing. It is fixed in phase 8, where the same file is touched (it should call `estimateMp3DurationMs`).
6. **Static serving:** `sw.js` is served `no-cache` and `/assets/*` is immutable, so a build-generated precache manifest with versioned cache names is safe. `dist/` is precompressed by `compress-dist.js` after `vite build`, so the SW must be emitted before that step (it is, via a Vite `closeBundle` hook).
7. **Auth:** `server.js` answers `401` to unauthenticated requests. The SW only caches `2xx` responses, so a challenge page is never stored as the shell.

## 19. Implementation notes (deviations from the plan)

- **Offline playback uses blob URLs, not service worker routes.** A `File` from OPFS is disk backed, so `URL.createObjectURL(file)` seeks without loading the file into memory and does not depend on OPFS access from the service worker (support for that varies). HLS uses an hls.js loader that reads segments from OPFS. The `/offline/*` service worker routes are not needed.
- **A separate offline player** (`OfflinePlayerScreen`) instead of an offline mode inside `PlayerScreen.jsx` (3,000+ lines). It uses native controls and has no source switching, proxying or network fallback. Progress goes to the same progress store.
- **Server download cap** counts parallel requests (default 6, since each download keeps 2 ranged requests in flight) and bytes per rolling 24 h (default 50 GB). Env: `DOWNLOADS_ENABLED`, `DOWNLOAD_MAX_CONCURRENT`, `DOWNLOAD_DAILY_BYTES_CAP`.
- **Download settings are device-local** (`tiwi_download_settings` in localStorage, not synced): simultaneous downloads (1-3), progress notifications, delete watched downloads after 1/7/30 days. "Wi-Fi only" was left out: the Network Information API exists only in Chromium and cannot tell Wi-Fi from a phone hotspot.
- **Logout** shows "Log out, keep downloads" and "Log out and remove downloads" when anything is downloaded.
- **Subtitle languages**: the web app has no subtitle language setting, so downloads save Polish and English (Polish is always saved when voice-over is on).
- **Voice-over clips** are rendered at the default speaking pace (`DEFAULT_NATURAL_MS_PER_CHAR`); the player corrects the remaining difference with its residual playback speed, as it does online.
- **Not done in v1**: intro/credits skip data offline, offline subtitle auto-alignment, Background Fetch.

## 20. Manual test checklist before release

Automated tests cover the pure logic (398 tests). These need a real browser:

1. Chrome desktop: download an MP4 source, kill the tab at ~30%, reopen, confirm it resumes from the same point, then play it with the network off (DevTools offline).
2. Same with an HLS source, including seeking in the offline player.
3. Voice-over: download with Lektor on (Marek), play offline, confirm speech lines up and ducking works.
4. Background tab: confirm the progress notification updates and Pause/Cancel work.
5. Offline cold start (airplane mode, restart browser): cached Home or the offline empty state, Downloads tab, offline details of a downloaded series.
6. iOS Safari installed PWA: storage persistence and notifications.
7. Logout both ways; confirm downloads stay or go.
