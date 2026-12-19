import test from 'node:test';
import assert from 'node:assert/strict';
import { normalizeSubtitle, pickSourceSubtitles, srtToVtt } from '../src/offline/subtitleDownloader.js';
import { subtitleOptionItems } from '../src/offline/downloadOptions.js';

function makeSrt(n) {
  const lines = [];
  for (let i = 0; i < n; i += 1) {
    const s = i * 2;
    lines.push(String(i + 1), `00:00:${String(s).padStart(2, '0')},000 --> 00:00:${String(s + 1).padStart(2, '0')},500`, `Line ${i}`, '');
  }
  return lines.join('\r\n');
}

test('subtitles are normalized to SRT and junk is rejected', () => {
  const n = normalizeSubtitle(`\uFEFF${makeSrt(25)}`);
  assert.equal(n.cueCount, 25);
  assert.ok(n.srt.startsWith('1\n00:00:00,000 --> 00:00:01,500\nLine 0'));
  assert.equal(n.lastMs, 49_500);
  assert.equal(normalizeSubtitle('<html>404</html>'), null);
  assert.equal(normalizeSubtitle(makeSrt(5)), null);
});

test('WebVTT conversion with a shift', () => {
  const vtt = srtToVtt(normalizeSubtitle(makeSrt(25)).srt, 500);
  assert.ok(vtt.startsWith('WEBVTT\n\n00:00:00.500 --> 00:00:02.000\nLine 0'));
  assert.ok(srtToVtt(makeSrt(2), -5000).includes('00:00:00.000 --> 00:00:00.001'));
});

test('source subtitles are picked per language, forced tracks skipped', () => {
  const picked = pickSourceSubtitles(
    [
      { url: 'f', label: 'Polish forced', language: 'pol' },
      { url: 'p', label: 'Polski', language: 'pl' },
      { url: 'e', label: 'English', language: 'eng' },
      { url: 'd', label: 'Deutsch', language: 'de' },
    ],
    ['pl', 'en'],
  );
  assert.equal(picked.pl.url, 'p');
  assert.equal(picked.en.url, 'e');
  assert.equal(picked.de, undefined);
});

test('subtitle toggle in the chooser', () => {
  let opts = {};
  const [item] = subtitleOptionItems({ options: opts, setOptions: (p) => { opts = { ...opts, ...p }; } });
  assert.equal(item.isSelected, true);
  item.onClick();
  assert.equal(opts.subtitles, false);
});
