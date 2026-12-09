import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  WatchMode,
  SourceAudioKind,
  classifySource,
  pickSourceForMode,
  pickFallbackForMode,
  pickSavedModeSource,
  resolveStartupWatchMode,
  needsAiLektor,
  needsSubtitles,
} from '../src/data/models/watchModeResolver.js';
import {
  AudioPreferenceMode,
  ContentCategory,
  DEFAULT_CONTENT_RULES,
  resolveShouldEnableLektor,
} from '../src/data/models/contentClassification.js';

const video = (url, version, serverName = 'vidoza', quality = '1080p') => ({ url, version, serverName, quality, filename: '' });
const original = video('orig', '');
const napisy = video('napisy', 'Napisy PL');
const lektor = video('lektor', 'Lektor PL');
const dub = video('dub', 'Dubbing');

describe('watch mode resolver', () => {
  it('classifies every audio kind', () => {
    assert.equal(classifySource(original), SourceAudioKind.ORIGINAL);
    assert.equal(classifySource(video('o', 'ENG')), SourceAudioKind.ORIGINAL);
    assert.equal(classifySource(napisy), SourceAudioKind.SUBTITLED);
    assert.equal(classifySource(lektor), SourceAudioKind.LEKTOR);
    assert.equal(classifySource(dub), SourceAudioKind.DUBBING);
    assert.equal(classifySource({ url: 'f', filename: 'Movie.2024.PLLEK.1080p.mkv' }), SourceAudioKind.LEKTOR);
  });

  it('treats a bare pl version by production origin', () => {
    const pl = video('pl', 'PL');
    assert.equal(classifySource(pl, true), SourceAudioKind.ORIGINAL);
    assert.equal(classifySource(pl, false), SourceAudioKind.LEKTOR);
  });

  it('voice-over prefers lektor then dubbing', () => {
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [original, dub, lektor], original), lektor);
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [original, dub], original), dub);
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [original, napisy], original), null);
  });

  it('keeps a current source that already fits', () => {
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [original, lektor], lektor), null);
    assert.equal(pickSourceForMode(WatchMode.ORIGINAL, [original, lektor], original), null);
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [original, dub], dub), null);
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [dub, lektor], dub), lektor);
  });

  it('original and subtitles switch away from Polish audio', () => {
    assert.equal(pickSourceForMode(WatchMode.ORIGINAL, [lektor, original], lektor), original);
    assert.equal(pickSourceForMode(WatchMode.SUBTITLES, [lektor, original, napisy], lektor), napisy);
    assert.equal(pickSourceForMode(WatchMode.SUBTITLES, [lektor, original], lektor), original);
    assert.equal(pickSourceForMode(WatchMode.ORIGINAL, [lektor], lektor), null);
  });

  it('skips failed urls', () => {
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [original, lektor, dub], original, new Set(['lektor'])), dub);
  });

  it('prefers the same provider and resolution', () => {
    const current = video('cur', '', 'upstream', '720p');
    const otherLektor = video('l1', 'Lektor', 'vidoza', '1080p');
    const sameProvider = video('l2', 'Lektor', 'upstream', '720p');
    assert.equal(pickSourceForMode(WatchMode.LEKTOR, [otherLektor, sameProvider], current), sameProvider);
  });

  it('fallback keeps the audio kind of the failed source', () => {
    const lektor2 = video('lektor2', 'Lektor', 'upstream');
    assert.equal(
      pickFallbackForMode([original, lektor, lektor2], lektor, new Set(['lektor']), WatchMode.LEKTOR),
      lektor2,
    );
  });

  it('startup mode matches the default rule of every category', () => {
    const withPolishAudio = [original, lektor, dub];
    const englishOnly = [original];
    const cases = [
      [ContentCategory.KIDS_FAMILY, withPolishAudio, false, WatchMode.DUBBING],
      [ContentCategory.KIDS_FAMILY, englishOnly, false, WatchMode.LEKTOR],
      [ContentCategory.ANIME, withPolishAudio, false, WatchMode.SUBTITLES],
      [ContentCategory.ANIME, englishOnly, false, WatchMode.SUBTITLES],
      [ContentCategory.NATIVE_DOMESTIC, [video('pl', 'PL')], true, WatchMode.ORIGINAL],
      [ContentCategory.NATIVE_DOMESTIC, englishOnly, true, WatchMode.ORIGINAL],
      [ContentCategory.FOREIGN_MAINSTREAM, withPolishAudio, false, WatchMode.LEKTOR],
      [ContentCategory.FOREIGN_MAINSTREAM, englishOnly, false, WatchMode.LEKTOR],
      [ContentCategory.FOREIGN_WORLD, withPolishAudio, false, WatchMode.SUBTITLES],
      [ContentCategory.FOREIGN_WORLD, englishOnly, false, WatchMode.SUBTITLES],
      [ContentCategory.DOCUMENTARY, withPolishAudio, false, WatchMode.LEKTOR],
      [ContentCategory.DOCUMENTARY, englishOnly, false, WatchMode.LEKTOR],
    ];
    for (const [category, sources, isPolishProduction, expected] of cases) {
      const rule = DEFAULT_CONTENT_RULES[category];
      const mode = resolveStartupWatchMode({
        audioMode: rule.audioMode,
        isPolishProduction,
        sources,
        isAiLektorAllowed: true,
        subtitlesPreferred: rule.subtitlesEnabled,
      });
      assert.equal(mode, expected, `${category} with ${sources.map((s) => s.url)}`);
    }
  });

  it('voice-over rule without AI Lektor or Polish audio starts in original', () => {
    assert.equal(
      resolveStartupWatchMode({
        audioMode: AudioPreferenceMode.LEKTOR_PREFERRED,
        sources: [original],
        isAiLektorAllowed: false,
      }),
      WatchMode.ORIGINAL,
    );
  });

  it('AI Lektor runs only for voice-over without Polish audio', () => {
    assert.equal(needsAiLektor(WatchMode.LEKTOR, original), true);
    assert.equal(needsAiLektor(WatchMode.LEKTOR, lektor), false);
    assert.equal(needsAiLektor(WatchMode.SUBTITLES, original), false);
    assert.equal(needsSubtitles(WatchMode.SUBTITLES, lektor), true);
    assert.equal(needsSubtitles(WatchMode.LEKTOR, original), true);
    assert.equal(needsSubtitles(WatchMode.ORIGINAL, original), false);
  });

  it('original rules never start AI Lektor', () => {
    for (const audioMode of [AudioPreferenceMode.ORIGINAL_SUBTITLES, AudioPreferenceMode.ORIGINAL_ONLY]) {
      assert.equal(
        resolveShouldEnableLektor({
          isPolishProduction: false,
          hasPolishSpokenAudio: false,
          contentRule: { audioMode },
          isLektorSettingEnabled: true,
        }),
        false,
      );
    }
  });

  it('dubbing mode never opens a lektor source', () => {
    assert.equal(pickSourceForMode(WatchMode.DUBBING, [lektor, original], original), null);
    assert.equal(pickSourceForMode(WatchMode.DUBBING, [lektor, dub, original], lektor).url, 'dub');
  });

  it('saved dubbing mode replaces a saved source that is not dubbed', () => {
    assert.equal(pickSavedModeSource(WatchMode.DUBBING, lektor, [lektor, dub]).url, 'dub');
    assert.equal(pickSavedModeSource(WatchMode.DUBBING, dub, [lektor, dub]).url, 'dub');
    assert.equal(pickSavedModeSource(WatchMode.DUBBING, lektor, [lektor]).url, 'lektor');
    assert.equal(pickSavedModeSource(WatchMode.LEKTOR, lektor, [lektor, dub]).url, 'lektor');
  });
});
