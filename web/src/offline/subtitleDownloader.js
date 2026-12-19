import { hasIndexedDb, idbGetByFirstKey, idbPut } from './db.js';
import { parseSrtOrVtt } from '../player/lektor/srtParser.js';
import { DownloadStatus } from './downloadModel.js';

export const SUBTITLES_STORE = 'subtitles';
export const DEFAULT_SUBTITLE_LANGS = ['pl', 'en'];
const MIN_CUES = 20;

function lang2(value) {
  const v = String(value || '').toLowerCase();
  if (v.startsWith('pol') || v === 'pl') return 'pl';
  if (v.startsWith('eng') || v === 'en') return 'en';
  return v.slice(0, 2);
}

function pad(n, len = 2) {
  return String(n).padStart(len, '0');
}

function srtTime(ms) {
  const h = Math.floor(ms / 3_600_000);
  const m = Math.floor((ms % 3_600_000) / 60_000);
  const s = Math.floor((ms % 60_000) / 1000);
  return `${pad(h)}:${pad(m)}:${pad(s)},${pad(ms % 1000, 3)}`;
}

function vttTime(ms) {
  return srtTime(ms).replace(',', '.');
}

/** Normalizes any SRT/VTT text to SRT; null when it does not look like a real subtitle file. */
export function normalizeSubtitle(text, minCues = MIN_CUES) {
  const cues = parseSrtOrVtt(String(text || ''));
  if (cues.length < minCues) return null;
  const srt = cues.map((c, i) => `${i + 1}\n${srtTime(c.startMs)} --> ${srtTime(c.endMs)}\n${c.text}\n`).join('\n');
  return { srt, cueCount: cues.length, lastMs: cues[cues.length - 1].endMs };
}

/** WebVTT for a `<track>` element, with an optional time shift in milliseconds. */
export function srtToVtt(srt, shiftMs = 0) {
  const cues = parseSrtOrVtt(srt);
  const body = cues
    .map((c) => {
      const start = Math.max(0, c.startMs + shiftMs);
      const end = Math.max(start + 1, c.endMs + shiftMs);
      return `${vttTime(start)} --> ${vttTime(end)}\n${c.text}`;
    })
    .join('\n\n');
  return `WEBVTT\n\n${body}\n`;
}

/**
 * Which subtitle to save per language: tracks that came with the chosen source win (they match the
 * file), then the best match found by the subtitle search.
 */
export function pickSourceSubtitles(subtitles, langs) {
  const out = {};
  for (const sub of subtitles || []) {
    const lang = lang2(sub.language || sub.label);
    if (!langs.includes(lang) || out[lang]) continue;
    const label = String(sub.label || '').toLowerCase();
    if (label.includes('forced')) continue;
    out[lang] = sub;
  }
  return out;
}

async function storedLangs(id) {
  if (!hasIndexedDb()) return new Set();
  try {
    return new Set((await idbGetByFirstKey(SUBTITLES_STORE, id)).map((s) => s.lang));
  } catch {
    return new Set();
  }
}

export async function loadSubtitles(id) {
  if (!hasIndexedDb()) return [];
  try {
    return await idbGetByFirstKey(SUBTITLES_STORE, id);
  } catch {
    return [];
  }
}

/**
 * Extra processor: saves subtitles after the video finished. `deps` keeps the network parts
 * injectable: { fetchText(url, headers) -> string|null, findPolish(record, details) -> {url,label}|null,
 *               loadDetails(record) -> detailedMedia|null }.
 */
export function createSubtitleProcessor(deps) {
  return async function subtitleProcessor(record, { patch }) {
    if (record.status !== DownloadStatus.COMPLETED) return;
    const wanted = record.options?.subtitleLangs?.length ? record.options.subtitleLangs : DEFAULT_SUBTITLE_LANGS;
    if (record.options?.subtitles === false && !record.options?.lektor) return;
    const langs = record.options?.subtitles === false ? ['pl'] : wanted;
    const done = await storedLangs(record.id);
    const missing = langs.filter((l) => !done.has(l));
    if (missing.length === 0) {
      if (record.progress?.subtitles !== 1) await patch({ progress: { subtitles: 1 } });
      return;
    }

    const fromSource = pickSourceSubtitles(record.source?.subtitles, missing);
    let saved = 0;
    for (const lang of missing) {
      let candidate = fromSource[lang] || null;
      let origin = 'source';
      if (!candidate && lang === 'pl' && deps.findPolish) {
        const details = await deps.loadDetails?.(record).catch(() => null);
        candidate = await deps.findPolish(record, details).catch(() => null);
        origin = 'search';
      }
      if (!candidate?.url) continue;
      const text = await deps.fetchText(candidate.url, origin === 'source' ? record.source?.headers : null).catch(() => null);
      const normalized = text ? normalizeSubtitle(text) : null;
      if (!normalized) continue;
      await idbPut(SUBTITLES_STORE, {
        downloadId: record.id,
        lang,
        label: candidate.label || lang.toUpperCase(),
        origin,
        cueCount: normalized.cueCount,
        text: normalized.srt,
        savedAt: Date.now(),
      });
      saved += 1;
    }
    const total = done.size + saved;
    await patch({ progress: { subtitles: langs.length ? Math.min(1, total / langs.length) : 1 }, subtitleLangs: [...done, ...missing.slice(0, saved)] });
  };
}
