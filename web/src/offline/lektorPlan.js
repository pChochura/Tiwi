import { LektorEdgeVoiceOptions, getLektorVoiceById } from '../data/models/lektorModels.js';
import { parseSrtOrVtt } from '../player/lektor/srtParser.js';
import { PolishNormalizationMode } from '../player/lektor/polishTextNormalizer.js';
import { groupLektorSentences } from '../player/lektor/lektorSentenceGrouper.js';
import { DEFAULT_NATURAL_MS_PER_CHAR, calculateNeuralRatePercent } from '../player/lektor/lektorSpeedCalculator.js';

// Pre-rendering the voice-over: the same cue pipeline the player runs, so a clip saved now is the
// clip the player asks for later. Bump PROSODY_VERSION whenever the text pipeline changes output.
export const PROSODY_VERSION = 1;
export const LEKTOR_CACHE_NAME = 'tiwi-offline-tts-v1';
export const CLIP_URL_PREFIX = '/offline/tts/';
export const AVG_CLIP_BYTES = 16 * 1024;

/** 53-bit string hash (cyrb53): stable, fast and synchronous. */
export function hashText(text) {
  let h1 = 0xdeadbeef;
  let h2 = 0x41c6ce57;
  for (let i = 0; i < text.length; i += 1) {
    const ch = text.charCodeAt(i);
    h1 = Math.imul(h1 ^ ch, 2654435761);
    h2 = Math.imul(h2 ^ ch, 1597334677);
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  return (4294967296 * (2097151 & h2) + (h1 >>> 0)).toString(36);
}

/** Only Edge neural voices are pre-rendered; Piper and system voices stay live only. */
export function isDownloadableVoice(voiceId) {
  const voice = getLektorVoiceById(voiceId);
  return Boolean(voice?.isOnline && voice.edgeVoiceName);
}

/** Voice settings a pack is made for, from the user's Lektor settings. */
export function lektorOptionsFromSettings(settings) {
  return {
    voiceId: settings.lektorVoice,
    voiceName: getLektorVoiceById(settings.lektorVoice).edgeVoiceName,
    rate: LektorEdgeVoiceOptions.fromStoredRate(settings.lektorEdgeRate),
    pitch: LektorEdgeVoiceOptions.fromStoredPitch(settings.lektorEdgePitch),
    volume: LektorEdgeVoiceOptions.fromStoredVolume(settings.lektorEdgeVolume),
    calmMode: Boolean(settings.lektorEdgeCalmMode),
  };
}

/**
 * Rate is left out on purpose: the player picks it per cue from how fast the voice has been
 * speaking, and corrects the remaining difference with the playback speed.
 */
export function clipKey(text, { voiceName, pitch, volume }) {
  return hashText(`${PROSODY_VERSION}|${voiceName}|${pitch}|${volume}|${text}`);
}

export function clipUrl(downloadId, voiceName, key) {
  return `${CLIP_URL_PREFIX}${encodeURIComponent(downloadId)}/${encodeURIComponent(voiceName)}/${key}.mp3`;
}

export function packPrefix(downloadId) {
  return `${CLIP_URL_PREFIX}${encodeURIComponent(downloadId)}/`;
}

/** Fingerprint of everything that changes the audio; a pack only plays back with its own settings. */
export function packFingerprint(srt, lektor) {
  return hashText(`${PROSODY_VERSION}|${lektor.voiceName}|${lektor.pitch}|${lektor.volume}|${lektor.calmMode ? 1 : 0}|${srt}`);
}

/** Grouped cues exactly as the player builds them for a neural voice. */
export function lektorCues(srt, { calmMode = false } = {}) {
  return groupLektorSentences(parseSrtOrVtt(srt, null), {
    mode: PolishNormalizationMode.NEURAL,
    calmExclamations: Boolean(calmMode),
  });
}

/**
 * Clips to render: one per distinct line, with the rate the player would most likely choose
 * (its default speaking pace). Each clip lists the cue indexes that use it.
 */
export function planLektorClips(srt, lektor) {
  const cues = lektorCues(srt, lektor);
  const baseRatePercent = LektorEdgeVoiceOptions.parseRatePercent(lektor.rate);
  const byKey = new Map();
  cues.forEach((cue, i) => {
    const text = cue.text.trim();
    if (!text) return;
    const key = clipKey(cue.text, lektor);
    const existing = byKey.get(key);
    if (existing) {
      existing.cueIndexes.push(cue.index);
      return;
    }
    const ratePercent = calculateNeuralRatePercent({
      textLength: cue.text.length,
      cue,
      nextCue: cues[i + 1] || null,
      baseRatePercent,
      naturalMsPerChar: DEFAULT_NATURAL_MS_PER_CHAR,
    });
    byKey.set(key, {
      key,
      text: cue.text,
      startMs: cue.startMs,
      rate: LektorEdgeVoiceOptions.formatRatePercent(ratePercent),
      cueIndexes: [cue.index],
    });
  });
  return [...byKey.values()];
}

export function estimatePackBytes(clipCount) {
  return clipCount * AVG_CLIP_BYTES;
}
