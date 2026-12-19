import test from 'node:test';
import assert from 'node:assert/strict';
import {
  clipKey,
  clipUrl,
  hashText,
  isDownloadableVoice,
  lektorCues,
  lektorOptionsFromSettings,
  packFingerprint,
  packPrefix,
  planLektorClips,
} from '../src/offline/lektorPlan.js';
import { clipResponse } from '../src/offline/lektorDownloader.js';
import { clipResultFromResponse, createOfflineSynthesize } from '../src/offline/offlineClipProvider.js';
import { lektorOptionItems } from '../src/offline/downloadOptions.js';

const SRT = [
  '1', '00:00:01,000 --> 00:00:02,500', 'Tak.', '',
  '2', '00:00:10,000 --> 00:00:12,000', 'Gdzie jesteś?', '',
  '3', '00:00:30,000 --> 00:00:31,000', 'Tak.', '',
  '4', '00:00:50,000 --> 00:00:54,000', 'Mam 25 lat i mieszkam w Warszawie.', '',
].join('\n');

const LEKTOR = { voiceId: 'edge_marek', voiceName: 'pl-PL-MarekNeural', rate: '+10%', pitch: '+0Hz', volume: '+0%', calmMode: false };

test('hash is stable and sensitive', () => {
  assert.equal(hashText('abc'), hashText('abc'));
  assert.notEqual(hashText('abc'), hashText('abd'));
});

test('clip keys ignore the rate, which the player varies per cue', () => {
  assert.equal(clipKey('Tak.', { ...LEKTOR, rate: '+10%' }), clipKey('Tak.', { ...LEKTOR, rate: '+35%' }));
  assert.notEqual(clipKey('Tak.', LEKTOR), clipKey('Tak.', { ...LEKTOR, voiceName: 'pl-PL-ZofiaNeural' }));
  assert.notEqual(clipKey('Tak.', LEKTOR), clipKey('Tak.', { ...LEKTOR, pitch: '+3Hz' }));
});

test('plan uses the player cue pipeline and renders repeated lines once', () => {
  const cues = lektorCues(SRT, LEKTOR);
  const clips = planLektorClips(SRT, LEKTOR);
  assert.ok(cues.length >= 3);
  const texts = clips.map((c) => c.text);
  assert.equal(new Set(texts).size, texts.length);
  const tak = clips.find((c) => c.text.startsWith('Tak'));
  assert.equal(tak.cueIndexes.length, 2);
  for (const c of clips) assert.match(c.rate, /^[+-]\d+%$/);
  // The player asks for the same key for the same cue text
  for (const cue of cues) assert.ok(clips.some((c) => c.key === clipKey(cue.text, LEKTOR)));
});

test('pack fingerprint changes with voice settings and subtitles', () => {
  const fp = packFingerprint(SRT, LEKTOR);
  assert.equal(fp, packFingerprint(SRT, { ...LEKTOR, rate: '+35%' }));
  assert.notEqual(fp, packFingerprint(SRT, { ...LEKTOR, calmMode: true }));
  assert.notEqual(fp, packFingerprint(`${SRT}\n`, LEKTOR));
});

test('only Edge voices are downloadable', () => {
  assert.equal(isDownloadableVoice('edge_marek'), true);
  assert.equal(isDownloadableVoice('piper_bass'), false);
  assert.equal(isDownloadableVoice('system'), false);
  const o = lektorOptionsFromSettings({ lektorVoice: 'edge_zofia', lektorEdgeRate: 'bad', lektorEdgePitch: '+3Hz', lektorEdgeVolume: '+0%', lektorEdgeCalmMode: true });
  assert.equal(o.voiceName, 'pl-PL-ZofiaNeural');
  assert.equal(o.rate, '+10%');
  assert.equal(o.pitch, '+3Hz');
  assert.equal(o.calmMode, true);
});

test('clip urls are scoped per download', () => {
  assert.ok(clipUrl('show_1_2_3', 'pl-PL-MarekNeural', 'k').startsWith(packPrefix('show_1_2_3')));
  assert.ok(!clipUrl('show_1_2_30', 'v', 'k').startsWith(packPrefix('show_1_2_3')));
});

test('stored clips round-trip into the shape the player expects', async () => {
  const stored = clipResponse({ audioBytes: new Uint8Array([1, 2, 3]), mimeType: 'audio/mpeg', speechStartMs: 40, speechEndMs: 900 });
  const back = await clipResultFromResponse(stored);
  assert.deepEqual([...back.audioBytes], [1, 2, 3]);
  assert.equal(back.speechStartMs, 40);
  assert.equal(back.speechEndMs, 900);
  const noHeaders = await clipResultFromResponse(clipResponse({ audioBytes: new Uint8Array([1]), speechStartMs: null }));
  assert.equal(noHeaders.speechStartMs, null);
});

test('offline synthesize answers from the pack and falls back only online', async () => {
  const store = new Map();
  const cache = { match: async (url) => store.get(url)?.clone() || undefined };
  const text = 'Gdzie jesteś?';
  store.set(clipUrl('movie_1', LEKTOR.voiceName, clipKey(text, LEKTOR)), clipResponse({ audioBytes: new Uint8Array([9]), speechStartMs: 1, speechEndMs: 2 }));
  let online = false;
  let fallbacks = 0;
  const synth = createOfflineSynthesize({
    downloadId: 'movie_1',
    isOnline: () => online,
    openCache: async () => cache,
    fallback: async () => { fallbacks += 1; return { audioBytes: new Uint8Array([7]) }; },
  });
  const hit = await synth({ text, voiceName: LEKTOR.voiceName, rate: '+25%', pitch: LEKTOR.pitch, volume: LEKTOR.volume });
  assert.deepEqual([...hit.audioBytes], [9]);
  await assert.rejects(synth({ text: 'Nie ma.', voiceName: LEKTOR.voiceName, pitch: LEKTOR.pitch, volume: LEKTOR.volume }));
  online = true;
  await synth({ text: 'Nie ma.', voiceName: LEKTOR.voiceName, pitch: LEKTOR.pitch, volume: LEKTOR.volume });
  assert.equal(fallbacks, 1);
});

test('voice-over toggle in the chooser follows the Lektor settings', async () => {
  let opts = {};
  const setOptions = (p) => { opts = { ...opts, ...p }; };
  const settings = { lektorVoice: 'edge_marek', lektorEnabled: true, lektorEdgeRate: '+10%', lektorEdgePitch: '+0Hz', lektorEdgeVolume: '+0%' };
  const [item] = lektorOptionItems({ options: opts, setOptions }, settings);
  assert.equal(item.isSelected, true);
  await new Promise((r) => queueMicrotask(r));
  assert.equal(opts.lektor.voiceName, 'pl-PL-MarekNeural');
  const [piper] = lektorOptionItems({ options: {}, setOptions }, { ...settings, lektorVoice: 'piper_bass' });
  assert.equal(piper.disabled, true);
  assert.equal(piper.isSelected, false);
});
