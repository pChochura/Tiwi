import { sendJson } from './env.js';

const INTRO_DB_URL = 'https://api.introdb.app/segments';

function getSearchParams(req) {
  const parsed = new URL(req.url || '/', 'http://localhost');
  if (req.query && typeof req.query === 'object') {
    for (const [k, v] of Object.entries(req.query)) {
      if (v !== undefined && !parsed.searchParams.has(k)) {
        parsed.searchParams.set(k, Array.isArray(v) ? v[0] : String(v));
      }
    }
  }
  return parsed.searchParams;
}

function parseCount(value) {
  return /^\d{1,4}$/.test(value || '') ? Number(value) : null;
}

/**
 * IntroDB only allows cross-origin reads from its own site, so the browser asks this endpoint, which
 * forwards a validated imdb_id/season/episode lookup. Nothing else is passed upstream.
 */
export async function handleIntroDbRequest(req, res) {
  if (req.method === 'OPTIONS') {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Methods', 'GET, OPTIONS');
    res.statusCode = 204;
    res.end();
    return;
  }
  if (req.method !== 'GET') {
    sendJson(res, 405, { error: 'METHOD_NOT_ALLOWED' });
    return;
  }

  const params = getSearchParams(req);
  const imdbId = params.get('imdb_id') || '';
  const season = parseCount(params.get('season'));
  const episode = parseCount(params.get('episode'));
  const isMovie = params.get('is_movie') === 'true';
  if (!/^tt\d{5,10}$/.test(imdbId) || (!isMovie && (season === null || episode === null))) {
    sendJson(res, 400, { error: 'BAD_REQUEST' });
    return;
  }

  try {
    const upstream = await fetch(
      isMovie
        ? `${INTRO_DB_URL}?imdb_id=${imdbId}&is_movie=true`
        : `${INTRO_DB_URL}?imdb_id=${imdbId}&season=${season}&episode=${episode}`,
      { headers: { Accept: 'application/json' }, signal: AbortSignal.timeout(8_000) },
    );
    if (!upstream.ok) {
      sendJson(res, upstream.status === 404 ? 404 : 502, { error: 'UPSTREAM_ERROR' });
      return;
    }
    res.setHeader('Cache-Control', 'public, max-age=300');
    sendJson(res, 200, await upstream.json());
  } catch {
    sendJson(res, 502, { error: 'UPSTREAM_UNAVAILABLE' });
  }
}
