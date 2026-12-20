# Web: one player UI, two view models (online and offline)

Goal: downloaded titles play in the regular player, with the same controls, menus, subtitles, Lektor, skip intro and next episode. Offline-specific behaviour lives in a separate view model. `OfflinePlayerScreen.jsx` is deleted at the end.

## 1. Where things are today

[PlayerScreen.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/screens/PlayerScreen.jsx) is 3,363 lines. Nearly all of it is in one component, `VideoPlayerCore`, which holds about 45 `useState`s and about 40 effects. They fall into three groups:

| Group | Examples (line) | Depends on the network |
|---|---|---|
| **Where the video comes from** | stream extraction and source list (748), source selection and proxy choice (712), failover to the next source (859), broken-stream reports (833), watch mode switching between original and dubbing (2764), TMDB details (600), device casting (349), subtitle search and download (2433, 2460), intro lookups from the intro database (1606), prefetching the next episode | yes |
| **Playing a video element** | attaching native or HLS playback (1017), playback health and stall detection (937), seeking (2056), HUD (2032), fullscreen (2166), "still watching" (2219), keyboard (2277), progress saving (1294), audio tracks (2666), speed and aspect ratio, volume normalization | no |
| **What plays on top** | subtitle cues, offset, frame-rate scaling and auto-align (2479, 2550), Lektor controller (600-660), intro and credits from the saved intro memory, next-episode timer (1334) | only to find new subtitles |

The UI parts are already separate: [PlayerControls.jsx](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/screens/PlayerControls.jsx) (371 lines, props only) and [playerMenuBuilder.js](/Users/pipistrelus/AndroidStudioProjects/filman.cc/web/src/menus/playerMenuBuilder.js) (a pure builder). The menu builder already hides a section when its data is empty, for example sources at line 512 and casting at line 694. This makes the split realistic.

## 2. Target structure

```
PlayerScreen (route)
 ├─ online route  → useOnlinePlayerViewModel(url)   ┐
 └─ offline route → useOfflinePlayerViewModel(id)   ┘→ same contract
                         │
                         ▼
               usePlaybackEngine(videoRef, vm.source)   shared, no network
                         │
                         ▼
                    <PlayerView vm engine />            UI only
                     ├─ <video> + subtitles layer
                     ├─ PlayerControls
                     ├─ TiwiOverlayMenu(buildPlayerMenu(...))
                     └─ credits, still watching, mode switch overlays
```

- **`PlayerView`**: markup and event wiring only. It reads `vm` and `engine` and calls their actions. It holds no fetching or source logic.
- **`usePlaybackEngine`**: everything in the "playing a video element" group, plus subtitle rendering and Lektor. It is given a source and knows nothing about where it came from.
- **View model**: provides the source, metadata, subtitles, next episode and intro data. It declares what is available, which decides what the UI shows. It handles failures in its own way.

The web app has no view model class. "View model" here means a React hook that returns one object with the same shape for both modes. This mirrors Android's `PlayerViewModel` and keeps the two clients alike.

## 3. The view model contract

```js
{
  // What is playing
  mediaItem,            // { url, titlePl, seriesTitle, episodeTitle, season, episode, posterUrl, ... }
  detailedMedia,        // details shape used by the credits screen and subtitle search; null when unknown
  source,               // { url, kind: 'native' | 'hls', headers?, hlsConfig?, revoke? } or null while resolving
  status,               // 'resolving' | 'ready' | 'error'
  error,                // { message, retry?: () => void } | null

  // Subtitles and voice-over
  subtitles,            // [{ id, label, language, load: () => Promise<string srt> }]
  lektorSynthesize,     // injected into the Lektor controller (network or downloaded clips)

  // Navigation
  nextEpisode,          // { url, open(): void } | null
  introSegments,        // { segment, credits } as today, from intro memory or the saved copy

  // Feature switches the UI honours (hide, never show disabled)
  capabilities: {
    sources: bool, watchModes: bool, subtitleSearch: bool, subtitleAutoAlign: bool,
    casting: bool, reportSource: bool, recommendations: bool,
  },

  // Optional sections, present only when the capability is on
  sources?: { list, active, select(src), report(src), retry() },
  watchModes?: { current, hasDubbing, select(mode), isSwitching },
  subtitleSearch?: { search(lang), results, isSearching, download(candidate) },
  casting?: { devices, isLoading, castTo(device) },

  // Hooks from the engine
  onPlaybackFailure(kind),      // online: try the next source; offline: show error
  onProgress(positionMs, durationMs, finished),
}
```

How `source` changes things:
- `kind: 'hls'` with `hlsConfig.loader` lets the engine pass the offline loader into `new Hls({...})`. Line 1088 is the only place that needs this.
- `headers` and the proxy decision move into the online view model. The engine just plays `source.url`.

## 4. The two view models

**`useOnlinePlayerViewModel`**: today's behaviour moved here unchanged. It covers stream extraction, sorting, proxy choice, failover, broken-stream reports, watch modes, TMDB details, casting, subtitle search, the intro lookups and prefetching. This is a move, not a rewrite. Every step keeps its current code and tests.

**`useOfflinePlayerViewModel(id)`**:
- `mediaItem` and `detailedMedia` come from the download record and its saved details (`metadataSnapshot.js`).
- `source` comes from `openOfflineMedia(record)`:
  - MP4: `kind: 'native'` with a blob URL, revoked when the player closes.
  - HLS: `kind: 'hls'` with `hlsConfig.loader` set to the OPFS-backed loader from `hlsOffline.js`.
- `subtitles` are the saved tracks from `loadSubtitles(id)`.
- `lektorSynthesize` is `createOfflineSynthesize(...)`, so it uses downloaded clips first. If online, it falls back to the network for missing lines.
- `nextEpisode` is the next downloaded episode of the same show, or null.
- `introSegments` comes from intro memory. Online playback already saves it per title, so a title watched before keeps its skip-intro data offline.
- `capabilities`: subtitle auto-align and offset stay on, since they run locally. Everything else is off.
- `onPlaybackFailure` shows "The downloaded file could not be opened" with a "Remove and download again" action. There is no retry loop.
- `onProgress` uses the same progress store, and also sets `lastPlayedAt` on the download.

**Routing:** `offlineplayer` keeps its route and hash. It renders `PlayerScreen` with the offline view model. `preferDownloadedPlayback` in `App.jsx` stays as it is.

## 5. Migration steps

Each step keeps the online player working and is committed separately. Steps 1-3 only move code.

| # | Step | Done when |
|---|---|---|
| 0 | **Safety net.** Turn the throwaway headless Chrome harness used for the 00:00 bug into a committed `npm run test:e2e` (playwright-core with the installed Chrome). It covers: online MP4 plays and seeks; online HLS plays; failover after a forced 404; subtitles show; offline MP4 and HLS play from OPFS. It runs against fixture media served locally (a few seconds of TS and MP4 in `test/fixtures`), not real providers. | All scenarios green on the current code |
| 1 | Extract `PlayerView` as a pure component: JSX from lines ~3070-3340 plus the credits and overlay parts, fed by the existing state. | No behaviour change, e2e green |
| 2 | Extract `usePlaybackEngine`: attach, health, seek, HUD, fullscreen, still watching, keyboard, progress, audio tracks, subtitle rendering, Lektor. Input: `videoRef`, `source`, callbacks. | e2e green, unit tests unchanged |
| 3 | Extract `useOnlinePlayerViewModel` with the remaining source, network and menu logic. `VideoPlayerCore` becomes `vm + engine + PlayerView`. | e2e green; `PlayerScreen.jsx` is down to the route switch |
| 4 | Make `buildPlayerMenu` and `PlayerControls` follow `capabilities`: sources, watch modes, subtitle search, casting, report. Unit tests for an all-off menu. | Online menu unchanged in tests |
| 5 | Add `useOfflinePlayerViewModel`. Route `offlineplayer` to it. | Offline e2e green in the shared player |
| 6 | Delete `OfflinePlayerScreen.jsx` and its CSS. Add offline next episode and the "Remove and download again" error. | No references left; e2e green |
| 7 | Manual check on the live site: online movie, online series with next episode, offline MP4, offline HLS, offline Lektor, D-pad on Android TV browser | Your approval before release (`AGENTS.md`: player engine changes need local testing) |

## 6. Risks

| Risk | Mitigation |
|---|---|
| Moving 3,000 lines breaks subtle timing (resume after source switch, stall recovery, mode switch timeouts) | Steps 1-3 only move code, with no logic edits; e2e plus the existing unit tests after each step; refs stay with the logic that owns them |
| Effects that read each other's state end up split across the engine and the view model | The engine exposes `getPosition()`, `rebuild(preserveTime)` and events; the view model never touches `videoRef` directly |
| hls.js config differs between modes | Only `hlsConfig` is merged into the engine's base config; offline sets `loader` and nothing else |
| Parity with Android | Same split (view model vs player UI) as Android's `PlayerViewModel`; no shared behaviour changes |

## 7. Out of scope

- Changing how online playback picks or switches sources.
- Offline casting to a TV (the TV cannot reach browser storage).
- Android changes.

## 8. What was built (deviation from steps 1-3)

The view model became the **network boundary of the existing player**, not a three-way split of `PlayerScreen.jsx`:

- `src/player/onlinePlayerViewModel.js` passes straight through to today's functions: TMDB details, stream resolution, provider reports, the subtitle repository, intro lookups, prefetching.
- `src/player/offlinePlayerViewModel.js` gives the same contract from local storage:
  - saved details shaped for the player, with the next downloaded episode;
  - one local source (blob URL, or an HLS playlist with the OPFS loader in `source.hlsConfig`);
  - saved subtitles behind `offline-subtitle:` URLs;
  - downloaded Lektor clips, falling back to the pack's own voice settings;
  - intro data and Polish subtitle search from the network only while online.
- `PlayerScreen` calls the view model through a ref at every network point (about 15), and reads `capabilities` to hide sources, casting, reports and subtitle search. The offline route renders `<PlayerScreen offline url={id} />`.
- `OfflinePlayerScreen.jsx` is deleted.

Why: moving 3,000 lines into `PlayerView`, `usePlaybackEngine` and `useOnlinePlayerViewModel` (steps 1-3) gives no extra behaviour for this goal and carries most of the regression risk (resume after source switch, stall recovery, mode switch timing). With the boundary in place, that split can follow later as a pure refactor under `npm run test:e2e`.

Found while testing: routing a downloaded MP4 (blob URL) through the Web Audio volume normalizer leaves the video stuck at 0:00 when the audio context is suspended. Downloaded MP4s skip normalization, as they did in the old offline player; downloaded HLS keeps it.
