// Mode-to-source rules for the player's quick mode row and startup defaults.
// Mirrors core/data/.../data/model/WatchModeResolver.kt.
import { pickNextSource, providerKey, sourceResolution } from '../api/videoUrlResolver.js';
import { AudioPreferenceMode } from './contentClassification.js';

export const WatchMode = {
  ORIGINAL: 'original',
  SUBTITLES: 'subtitles',
  LEKTOR: 'lektor',
  DUBBING: 'dubbing',
};

export const SourceAudioKind = {
  ORIGINAL: 'original',
  LEKTOR: 'lektor',
  DUBBING: 'dubbing',
  SUBTITLED: 'subtitled',
};

// A bare "pl" version is the original audio on a Polish title and a Polish audio layer on a foreign one.
export function classifySource(video, isPolishProduction = false) {
  const v = String(video?.version || '').toLowerCase().trim();
  const f = String(video?.filename || '').toLowerCase();
  const s = String(video?.serverName || '').toLowerCase();
  if (v.includes('lektor') || v.includes('lek') || f.includes('lektor') || f.includes('pllek') || s.includes('lektor')) {
    return SourceAudioKind.LEKTOR;
  }
  if (v.includes('dub') || f.includes('dubbing') || f.includes('pldub') || s.includes('dubbing')) {
    return SourceAudioKind.DUBBING;
  }
  if (v.includes('napisy') || v.includes('sub') || f.includes('plsub') || f.includes('napisy') || s.includes('napisy')) {
    return SourceAudioKind.SUBTITLED;
  }
  const isBarePolish = v === 'pl' || v === 'pol' || f.includes('.pl.') || f.includes('[pl]');
  if (isBarePolish && !isPolishProduction) return SourceAudioKind.LEKTOR;
  return SourceAudioKind.ORIGINAL;
}

export function preferredKinds(mode) {
  switch (mode) {
    case WatchMode.ORIGINAL:
      return [SourceAudioKind.ORIGINAL, SourceAudioKind.SUBTITLED];
    case WatchMode.SUBTITLES:
      return [SourceAudioKind.SUBTITLED, SourceAudioKind.ORIGINAL];
    case WatchMode.LEKTOR:
      return [SourceAudioKind.LEKTOR, SourceAudioKind.DUBBING];
    case WatchMode.DUBBING:
      return [SourceAudioKind.DUBBING];
    default:
      return [];
  }
}

export function hasPolishAudioKind(kind) {
  return kind === SourceAudioKind.LEKTOR || kind === SourceAudioKind.DUBBING;
}

function closestTo(matches, current) {
  if (!current) return matches[0];
  const provider = providerKey(current);
  const res = sourceResolution(current);
  return (
    matches.find((m) => providerKey(m) === provider && sourceResolution(m) === res) ||
    matches.find((m) => providerKey(m) === provider) ||
    matches.find((m) => sourceResolution(m) === res) ||
    matches[0]
  );
}

// Source to switch to so playback matches `mode`, or null when `current` already fits as well as
// anything available (or nothing fits). `sources` must be sorted best-first.
export function pickSourceForMode(mode, sources, current, failedUrls = new Set(), isPolishProduction = false) {
  const currentKind = current ? classifySource(current, isPolishProduction) : null;
  const candidates = (sources || []).filter((s) => !failedUrls.has(s.url) && s.url !== current?.url);
  for (const kind of preferredKinds(mode)) {
    if (currentKind === kind) return null;
    const matches = candidates.filter((s) => classifySource(s, isPolishProduction) === kind);
    if (matches.length > 0) return closestTo(matches, current);
  }
  return null;
}

// Source to open at startup when `mode` was saved: the previously chosen `saved` source unless another
// source carries a better audio kind for the mode (e.g. dubbing was saved but the saved source is not dubbed).
export function pickSavedModeSource(mode, saved, sources, isPolishProduction = false) {
  const byMode = pickSourceForMode(mode, sources, null, new Set(), isPolishProduction);
  if (!byMode) return saved || null;
  if (!saved) return byMode;
  const kinds = preferredKinds(mode);
  const rank = (v) => {
    const i = kinds.indexOf(classifySource(v, isPolishProduction));
    return i < 0 ? Number.MAX_SAFE_INTEGER : i;
  };
  return rank(byMode) < rank(saved) ? byMode : saved;
}

export function hasPolishAudioSource(sources, failedUrls = new Set(), isPolishProduction = false) {
  return (sources || []).some(
    (s) => !failedUrls.has(s.url) && hasPolishAudioKind(classifySource(s, isPolishProduction)),
  );
}

// Fallback after `current` fails: same audio kind first, then kinds that still satisfy `mode`.
export function pickFallbackForMode(candidates, current, failedUrls, mode, isPolishProduction = false, options = {}) {
  const untried = (candidates || []).filter((s) => !failedUrls.has(s.url) && s.url !== current?.url);
  if (untried.length === 0) return null;
  const kinds = [];
  if (current) kinds.push(classifySource(current, isPolishProduction));
  if (mode) kinds.push(...preferredKinds(mode));
  if (mode === WatchMode.DUBBING) kinds.push(SourceAudioKind.LEKTOR);
  for (const kind of [...new Set(kinds)]) {
    const sameKind = untried.filter((s) => classifySource(s, isPolishProduction) === kind);
    if (sameKind.length > 0) {
      const picked = pickNextSource(sameKind, current, failedUrls, options);
      if (picked) return picked;
    }
  }
  return pickNextSource(untried, current, failedUrls, options);
}

// Mode the player starts in for a content rule; the same rules drive the quick mode buttons.
export function resolveStartupWatchMode({
  audioMode = AudioPreferenceMode.LEKTOR_PREFERRED,
  isPolishProduction = false,
  sources = [],
  isAiLektorAllowed = false,
  subtitlesPreferred = false,
} = {}) {
  if (isPolishProduction) {
    return audioMode === AudioPreferenceMode.ORIGINAL_SUBTITLES ? WatchMode.SUBTITLES : WatchMode.ORIGINAL;
  }
  const hasDub = (sources || []).some((s) => classifySource(s) === SourceAudioKind.DUBBING);
  let voiceOverMode;
  if (audioMode === AudioPreferenceMode.DUBBING_PREFERRED && hasDub) voiceOverMode = WatchMode.DUBBING;
  else if (hasPolishAudioSource(sources) || isAiLektorAllowed) voiceOverMode = WatchMode.LEKTOR;
  else voiceOverMode = subtitlesPreferred ? WatchMode.SUBTITLES : WatchMode.ORIGINAL;

  switch (audioMode) {
    case AudioPreferenceMode.ORIGINAL_SUBTITLES:
      return WatchMode.SUBTITLES;
    case AudioPreferenceMode.ORIGINAL_ONLY:
      return WatchMode.ORIGINAL;
    case AudioPreferenceMode.DUBBING_PREFERRED:
    case AudioPreferenceMode.LEKTOR_PREFERRED:
    default:
      return voiceOverMode;
  }
}

export function needsAiLektor(mode, source, isPolishProduction = false) {
  return mode === WatchMode.LEKTOR && (!source || !hasPolishAudioKind(classifySource(source, isPolishProduction)));
}

export function needsSubtitles(mode, source, isPolishProduction = false) {
  return mode === WatchMode.SUBTITLES || needsAiLektor(mode, source, isPolishProduction);
}
