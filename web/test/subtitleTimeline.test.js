import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  createSubtitleTimeline,
  getLastDialogueEndMs,
  isDialogueCue,
} from '../src/data/api/subtitleTimeline.js';

describe('SubtitleTimeline dialogue end and credits detection', () => {
  it('identifies dialogue cues and filters metadata/credit cues', () => {
    assert.equal(isDialogueCue({ text: 'Hello, how are you?' }), true);
    assert.equal(isDialogueCue({ text: 'Napisy: Grupa Hatak' }), false);
    assert.equal(isDialogueCue({ text: 'Tłumaczenie: Jan Kowalski' }), false);
    assert.equal(isDialogueCue({ text: 'https://opensubtitles.org' }), false);
    assert.equal(isDialogueCue({ text: '♪ (music playing) ♪' }), false);
    assert.equal(isDialogueCue({ text: '' }), false);
  });

  it('getLastDialogueEndMs skips trailing credit cues', () => {
    const cues = [
      { index: 1, startMs: 10000, endMs: 15000, text: 'First line' },
      { index: 2, startMs: 2400000, endMs: 2500000, text: 'Last line spoken by character.' },
      { index: 3, startMs: 2510000, endMs: 2520000, text: 'Tłumaczenie: Jan Kowalski' },
      { index: 4, startMs: 2525000, endMs: 2530000, text: 'Sync: www.opensubtitles.org' },
    ];
    const durationMs = 2700000; // 45 minutes
    const timeline = createSubtitleTimeline(cues);

    assert.equal(getLastDialogueEndMs(timeline, durationMs), 2500000);
  });

  it('getLastDialogueEndMs returns end time even near very end of video', () => {
    const cues = [
      { index: 1, startMs: 2680000, endMs: 2695000, text: 'See you next time!' },
    ];
    const timeline = createSubtitleTimeline(cues);
    assert.equal(getLastDialogueEndMs(timeline, 2700000), 2695000);
  });

  it('getLastDialogueEndMs returns null if cues end outside sane window', () => {
    const cues = [
      { index: 1, startMs: 10000, endMs: 15000, text: 'Opening scene only' },
      { index: 2, startMs: 500000, endMs: 600000, text: 'Subtitle cuts off here' },
    ];
    const durationMs = 2700000;
    const timeline = createSubtitleTimeline(cues);

    assert.equal(getLastDialogueEndMs(timeline, durationMs), null);
  });

  it('getLastDialogueEndMs ignores lyrics and cues after the end of the media', () => {
    const timeline = createSubtitleTimeline([
      { startMs: 2_490_000, endMs: 2_500_000, text: 'See you!' },
      { startMs: 2_600_000, endMs: 2_610_000, text: '♪ La la la ♪' },
      { startMs: 2_710_000, endMs: 2_715_000, text: 'Beyond the end' },
    ]);
    assert.equal(getLastDialogueEndMs(timeline, 2_700_000), 2_500_000);
  });
});
