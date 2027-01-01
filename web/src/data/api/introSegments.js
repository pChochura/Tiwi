import { createTtlCache } from './ttlCache.js';

/**
 * Intro timestamp aggregator. Queries TheIntroDB, IntroDB and SkipDB in parallel and picks one intro
 * segment using the priority and sanity rules below. The Kotlin twin lives in
 * core/data/.../data/intro/IntroSegmentAggregator.kt; keep both in lockstep.
 *
 * Priority (first tier with a valid segment wins):
 *   1. TheIntroDB, confidence unknown or >= 0.5
 *   2. IntroDB
 *   3. SkipDB, confidence >= 0.8 and an exact/shifted duration match
 *   4. TheIntroDB, confidence in (0, 0.5)
 */
export const IntroSource = Object.freeze({
  THE_INTRO_DB: 'theintrodb',
  INTRO_DB: 'introdb',
  SKIP_DB: 'skipdb',
  LEARNED: 'learned',
});

export const MIN_INTRO_MS = 5_000;
export const MAX_INTRO_MS = 300_000;
export const MAX_RELEASE_DURATION_DRIFT_MS = 15_000;
/** An "intro" in the second half is bad data; end credits start there instead. */
const INTRO_MAX_START_FRACTION = 0.5;
const THE_INTRO_DB_MIN_CONFIDENCE = 0.5;
const SKIP_DB_MIN_CONFIDENCE = 0.8;
const PROVIDER_TIMEOUT_MS = 6_000;

const THE_INTRO_DB_URL = 'https://api.theintrodb.org/v2/media';
const SKIP_DB_URL = 'https://api.skipdb.tv/api/segments';
// IntroDB does not allow cross-origin reads, so it goes through the same-origin proxy.
const INTRO_DB_PROXY_URL = '/api/introdb';

function toMs(value) {
  const n = typeof value === 'string' ? Number(value) : value;
  return typeof n === 'number' && Number.isFinite(n) ? Math.round(n) : null;
}

function toConfidence(value) {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

/** True when the range is a plausible intro for an episode of [durationMs] (0 = unknown). */
export function isValidIntroRange(startMs, endMs, durationMs = 0) {
  if (startMs == null || endMs == null) return false;
  if (startMs < 0 || endMs <= startMs) return false;
  const length = endMs - startMs;
  if (length < MIN_INTRO_MS || length > MAX_INTRO_MS) return false;
  if (durationMs > 0) {
    if (endMs > durationMs + 1_000) return false;
    if (length > durationMs / 2) return false;
    if (startMs > durationMs * INTRO_MAX_START_FRACTION) return false;
  }
  return true;
}

/** `submissions`: how many viewers reported it; only TheIntroDB can return several candidates to choose from. */
function candidate(source, tier, startMs, endMs, confidence, submissions = 0) {
  return { source, tier, startMs, endMs, confidence, submissions };
}

export const SegmentKind = Object.freeze({ INTRO: 'intro', CREDITS: 'credits' });
const CREDITS_MIN_START_FRACTION = 0.5;
const CREDITS_MIN_REMAINING_MS = 5_000;

/**
 * True when the range is plausible end credits: they start in the second half of the episode and leave
 * some runtime. A null end means "until the end of the media".
 */
export function isValidCreditsRange(startMs, endMs, durationMs = 0) {
  if (startMs == null || startMs <= 0) return false;
  if (endMs != null && endMs <= startMs) return false;
  if (durationMs > 0) {
    if (startMs < durationMs * CREDITS_MIN_START_FRACTION) return false;
    if (startMs > durationMs - CREDITS_MIN_REMAINING_MS) return false;
  }
  return true;
}

function isValidRange(kind, startMs, endMs, durationMs) {
  return kind === SegmentKind.CREDITS
    ? isValidCreditsRange(startMs, endMs, durationMs)
    : isValidIntroRange(startMs, endMs, durationMs);
}

/** TheIntroDB v2 `/media?details=true`: `intro`/`credits` are arrays, a null start means "from the beginning". */
export function parseTheIntroDb(json, durationMs = 0, kind = SegmentKind.INTRO) {
  if (!json || !Array.isArray(json[kind])) return [];
  const group = toMs(json.group_duration_ms);
  if (group != null && durationMs > 0 && Math.abs(group - durationMs) > MAX_RELEASE_DURATION_DRIFT_MS) {
    return [];
  }
  // Like SkipDB's "conservative" shift: a shorter stream (missing logo or scene up front) moves the segment earlier.
  const shiftMs = group != null && durationMs > 0 ? Math.min(0, durationMs - group) : 0;
  const out = [];
  for (const item of json[kind]) {
    const rawStart = item?.start_ms == null ? 0 : toMs(item.start_ms);
    const rawEnd = toMs(item?.end_ms);
    const startMs = rawStart == null ? null : Math.max(0, rawStart + shiftMs);
    const endMs = rawEnd == null ? null : rawEnd + shiftMs;
    const confidence = toConfidence(item?.confidence);
    if (confidence === 0) continue;
    if (!isValidRange(kind, startMs, endMs, durationMs)) continue;
    const tier = confidence == null || confidence >= THE_INTRO_DB_MIN_CONFIDENCE ? 1 : 4;
    out.push(candidate(IntroSource.THE_INTRO_DB, tier, startMs, endMs, confidence, toMs(item.submission_count) ?? 0));
  }
  return out;
}

/** IntroDB `/segments`: single `intro` / `outro` objects; `no_intro` means the community confirmed there is none. */
export function parseIntroDb(json, durationMs = 0, kind = SegmentKind.INTRO) {
  const seg = json?.[kind === SegmentKind.CREDITS ? 'outro' : 'intro'];
  if (!seg || typeof seg !== 'object') return [];
  const startMs = toMs(seg.start_ms ?? (seg.start_sec != null ? seg.start_sec * 1000 : null));
  const endMs = toMs(seg.end_ms ?? (seg.end_sec != null ? seg.end_sec * 1000 : null));
  const confidence = toConfidence(seg.confidence);
  if (confidence === 0 || !isValidRange(kind, startMs, endMs, durationMs)) return [];
  return [candidate(IntroSource.INTRO_DB, 2, startMs, endMs, confidence)];
}

/** SkipDB `/api/segments`: only exact or shifted duration matches with confidence >= 0.8 are trusted. */
export function parseSkipDb(json, durationMs = 0, kind = SegmentKind.INTRO) {
  const seg = json?.segments?.[kind === SegmentKind.CREDITS ? 'outro' : 'intro'];
  if (!seg || typeof seg !== 'object') return [];
  if (seg.match !== 'exact' && seg.match !== 'shifted') return [];
  const confidence = toConfidence(seg.confidence);
  if (confidence == null || confidence < SKIP_DB_MIN_CONFIDENCE) return [];
  const startMs = toMs(seg.start_ms);
  const endMs = toMs(seg.end_ms);
  if (!isValidRange(kind, startMs, endMs, durationMs)) return [];
  return [candidate(IntroSource.SKIP_DB, 3, startMs, endMs, confidence)];
}

/** True when the community confirmed that the episode has no intro (IntroDB `no_intro`). */
export function isConfirmedNoIntro(introDbJson) {
  return introDbJson?.no_intro === true;
}

/**
 * The best candidate: lowest tier, then most submissions, then highest confidence, then earliest start.
 * Services are never combined: a single bad source would drag the segment into the scenes around it.
 */
export function selectIntroSegment(candidates) {
  if (!Array.isArray(candidates) || candidates.length === 0) return null;
  const [best] = [...candidates].sort(
    (a, b) =>
      a.tier - b.tier ||
      (b.submissions ?? 0) - (a.submissions ?? 0) ||
      (b.confidence ?? -1) - (a.confidence ?? -1) ||
      a.startMs - b.startMs,
  );
  return { startMs: best.startMs, endMs: best.endMs, source: best.source, confidence: best.confidence };
}

function buildUrl(base, params) {
  const search = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== null && v !== undefined && v !== '') search.set(k, String(v));
  }
  return `${base}?${search.toString()}`;
}

async function getJson(url, fetchImpl, signal) {
  const timeout = AbortSignal.timeout(PROVIDER_TIMEOUT_MS);
  const merged = signal && AbortSignal.any ? AbortSignal.any([signal, timeout]) : timeout;
  const res = await fetchImpl(url, { headers: { Accept: 'application/json' }, signal: merged });
  if (!res.ok) return null;
  return res.json();
}

const resultCache = createTtlCache({ maxEntries: 200, ttlMs: 30 * 60 * 1000 });

/**
 * Looks the episode up on all three services in parallel. [onUpdate] receives the best result so far
 * each time a service answers, so a slow service never delays a usable button.
 *
 * @returns {Promise<{ segment: object|null, credits: object|null, confirmedNone: boolean }>}
 */
export async function fetchIntroSegment({
  tmdbId,
  imdbId,
  season,
  episode,
  isMovie = false,
  durationMs = 0,
  fetchImpl = fetch,
  signal,
  onUpdate,
}) {
  if ((!isMovie && (season == null || episode == null)) || (!tmdbId && !imdbId)) {
    return { segment: null, credits: null, confirmedNone: false };
  }
  const cacheKey = `${isMovie ? 'movie|' : ''}${tmdbId || ''}|${imdbId || ''}|${season}|${episode}|${Math.round(durationMs / 5000)}`;
  const cached = resultCache.get(cacheKey);
  if (cached) {
    onUpdate?.(cached);
    return cached;
  }

  const candidates = [];
  const creditsCandidates = [];
  let confirmedNone = false;
  let failed = false;
  const snapshot = () => ({
    segment: selectIntroSegment(candidates),
    credits: selectIntroSegment(creditsCandidates),
    confirmedNone,
  });
  const publish = () => {
    onUpdate?.(snapshot());
  };
  const collect = (parse, json) => {
    candidates.push(...parse(json, durationMs, SegmentKind.INTRO));
    creditsCandidates.push(...parse(json, durationMs, SegmentKind.CREDITS));
  };

  const tasks = [];
  if (tmdbId) {
    tasks.push(
      getJson(
        buildUrl(THE_INTRO_DB_URL, {
          tmdb_id: tmdbId,
          type: isMovie ? 'movie' : null,
          season: isMovie ? null : season,
          episode: isMovie ? null : episode,
          details: true,
          merge_unknown: false,
        }),
        fetchImpl,
        signal,
      ).then((json) => collect(parseTheIntroDb, json)),
    );
  }
  if (imdbId) {
    tasks.push(
      getJson(
        buildUrl(INTRO_DB_PROXY_URL, {
          imdb_id: imdbId,
          is_movie: isMovie ? 'true' : null,
          season: isMovie ? null : season,
          episode: isMovie ? null : episode,
        }),
        fetchImpl,
        signal,
      ).then((json) => {
        collect(parseIntroDb, json);
        if (isConfirmedNoIntro(json)) confirmedNone = true;
      }),
    );
    if (durationMs > 0) {
      tasks.push(
        getJson(
          buildUrl(SKIP_DB_URL, {
            imdb_id: imdbId,
            season: isMovie ? null : season,
            episode: isMovie ? null : episode,
            duration: (durationMs / 1000).toFixed(1),
          }),
          fetchImpl,
          signal,
        ).then((json) => collect(parseSkipDb, json)),
      );
    }
  }

  await Promise.all(
    tasks.map((task) =>
      task.then(publish).catch(() => {
        // One failing service must never block the others.
        failed = true;
      }),
    ),
  );

  const final = snapshot();
  const result = { ...final, confirmedNone: final.segment ? false : final.confirmedNone };
  if (!failed && !signal?.aborted) resultCache.set(cacheKey, result);
  return result;
}
