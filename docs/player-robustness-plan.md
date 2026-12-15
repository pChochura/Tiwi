# Player robustness plan

Scope: state changes in the player (watch mode, voice-over, source, quality, subtitles) must never break playback,
on Android (`feature/player`, `core/player`) and web (`web/src/screens/PlayerScreen.jsx`, `web/src/player/lektor`).

Status legend: DONE = implemented and covered by a unit test, TODO = found by code reading, not yet changed or
reproduced on a device.

## 1. Rules every state change follows

1. A change that needs loading pauses playback, shows the loader plus a "Switching…" label, and resumes only if the
   user was playing before.
2. The user's play/pause presses during the hold change the resume decision. They never start playback underneath
   the loader. The native player's echo of our own pause is ignored.
3. Every wait has a timeout, a toast on timeout, and resumes playback. Nothing waits forever.
4. A newer change supersedes an older one. The older one must not finish (or resume) on the newer one's behalf.
5. A hold releases itself when its reason disappears (voice-over turned off, error shown, no subtitle text exists).

## 2. Done in this change

| # | Item | Android | Web |
|---|------|---------|-----|
| 1 | Voice-over waits for at least one ready cue before playback resumes (online voice: synthesized audio cached; system voice: TTS initialized; local model: engine loaded and audio cached) | `LektorPlaybackController.isReadyToSpeak`, `EdgeLektorPlayback.hasReadyCue`, `PlayerState.isLektorReady`, `PlayerWatchModeDelegate.awaitReady` | `isReadyToSpeak`/`hasCues` on the controller, `isModeSwitchReady` |
| 2 | Turning the voice-over on from the menu holds playback the same way | `PlayerWatchModeDelegate.holdForLektor` | not applicable, web has no menu toggle |
| 3 | "Switching…" label sits above the spinner, so the "Still waiting? Check other sources" prompt (below the spinner, after 5 s) never covers it | `PlayerWatchModeSwitchOverlay` | `.player-mode-switch-overlay` |
| 4 | Play pressed mid-switch no longer starts playback under the loader | `PlayerViewModel` `IsPlayingChanged` guard, `deferPlayback` | `togglePlayPause` flips `wasPlaying` |
| 5 | Stale "ready" cannot release a switch: the readiness poll restarts (and resets to not ready) when voice-over, subtitle text or voice changes | `PlayerScreen` `LektorReadyChanged` effect | readiness read live from controller |

Tests: `PlayerWatchModeLektorReadyTest` (hold, paused-user, play-during-hold, no subtitle text, timeout,
voice-over turned off), `PlayerViewModelTest` (pause echo ignored), `web/test/lektor.test.js` (controller readiness).

## 2b. Stability work (second pass)

| # | Item | Where |
|---|------|-------|
| 6 | A dropped connection after playback started is retried in place (up to 3 times, 1 s / 2 s / 4 s backoff, same position) instead of failing over to another source and reporting a healthy provider as broken. Initial load failures still fail over immediately. | Android `NativePlayer` + `isTransientNetworkError`; web HLS `NETWORK_ERROR` and native `MEDIA_ERR_NETWORK` handlers |
| 7 | Voice-over model download or extraction restarts the hold's timeout clock, so a slow download is not cut short | `PlayerWatchModeDelegate.awaitReady` |
| 8 | A source switch to a large direct file (slow host, `.mkv`) gets the source's own load timeout plus 5 s, instead of the generic 20 s | `PlayerWatchModeDelegate.select` |
| 9 | Web: picking a source from the menu during a mode switch keeps the user's play intent, so the video no longer stays paused | `onSelectSource` in `PlayerScreen.jsx` |

Tests: `TransientRetryTest`, and a model-download case in `PlayerWatchModeLektorReadyTest`. The in-place retry
paths themselves are not unit tested; they need a device or a throttled-network check.

## 2c. Connection loss and seeking while loading (third pass)

| # | Item | Where |
|---|------|-------|
| 10 | Offline stream failure shows "No internet connection" with Try again, and reloads by itself when the network returns. No source failover, no broken-provider report. | Android `NativePlayer` (`isDeviceOnline`), `PlayerEvent.ConnectionLost` / `RetryAfterConnectionLoss`, `PlayerScreen` network callback; web `handleSourcePlaybackFailure` plus the `online` event |
| 11 | A seek made while the source loads replaces the saved resume position. Web: `commitSeekMs` overwrites the resume refs, so the load handlers no longer jump back. Android: `SeekCommitted` while buffering updates `startPositionMs`, so a fallback or rebuild during the load keeps the user's position. | `PlayerScreen.jsx`, `PlayerViewModel` |

Tests: `PlayerViewModelTest` (lost connection and retry, seek while loading).

## 3. Edge cases to verify on device (checklist)

Voice-over
- Online voice with no network: no cue ever becomes ready. Expect the 20 s timeout toast, then playback resumes.
- Local Piper model not downloaded: the hold waits while the download runs (DONE), then times out normally.
- System TTS without an installed Polish voice: `SystemLektorSpeech` never becomes ready. Same timeout path.
- Switching voice while holding: readiness resets via `setVoice`, hold keeps waiting for the new voice.
- Seek during the hold: Edge cache is cleared on seek, so readiness drops and recovers. Confirm no early resume.
- Start position near the end of the film (no cue left): `hasReadyCue` returns true, no wait.

Mode, source, quality
- Rapid taps Original, Subtitles, Voice-over: only the last one finishes; `resumeAfterSwitch` keeps the first
  pre-switch playing state.
- Source error or `errorMessage` during a switch: hold releases.
- Manual source pick (sources menu) while a mode switch runs: web fixed (DONE), confirm on Android.
- Wi-Fi off for 5 s mid-playback, then on: playback should resume at the same position without a source change.
  Wi-Fi off for 30 s: after 3 retries the old failover path runs (TODO: show a "no connection" message instead of
  switching sources when the device is offline).
- Automatic fallback replaces the target source mid-switch: readiness must be judged on the active source (web does,
  confirm Android).
- Quality switch keeps the position (`startPositionMs` when `currentPosition` is zero is already tested).

Subtitles
- Switching subtitles while voice-over is on: `setSubtitles` clears cues, readiness drops, voice-over restarts from
  the current position. Confirm the first cue after the switch is voiced.
- Subtitle download fails: `rawSubtitleContent` is null, hold does not wait for a voice-over that cannot start.
- Alignment retry or offset change triggers `onSeek`; confirm it does not leave a hold stuck.

Lifecycle
- Leaving the player during a hold: delegate jobs are scoped to the view model, web interval/timeout are cleaned up
  on unmount.
- Process/app backgrounded during a hold, then resumed.
- Still-watching dialog opening during a hold.

## 4. Suggested follow-ups (not started)

- Replace the 100 ms readiness poll on Android with a `StateFlow` from the controller (`isReadyToSpeak` changes on
  cache insert and engine init) once the behaviour is verified on device.
- Add an Android instrumented test that toggles voice-over while playing on a throttled network.
- Make the timeout configurable per cause (network synthesis vs model download).
