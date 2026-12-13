import { loadServerConfig, readRequestBody, sendJson } from './env.js';

const REPORT_PATH = '/api/providers/report';

// Forwards broken-stream reports to the Stream API, adding the server-side API key.
export async function handleProvidersRequest(req, res, configOverrides = {}) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Methods', 'POST, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Authorization, X-Api-Key');

  if (req.method === 'OPTIONS') {
    res.statusCode = 204;
    res.end();
    return;
  }

  const pathname = new URL(req.url || '/', 'http://localhost').pathname;
  if (pathname !== REPORT_PATH || req.method !== 'POST') {
    sendJson(res, 404, { success: false, error: 'NOT_FOUND' });
    return;
  }

  const { streamApiBaseUrl, streamApiKey } = loadServerConfig(process.cwd(), configOverrides);
  if (!streamApiBaseUrl) {
    sendJson(res, 500, { success: false, error: 'STREAM_API_BASE_URL is not configured' });
    return;
  }

  try {
    const headers = {
      Accept: 'application/json',
      'Content-Type': 'application/json; charset=utf-8',
    };
    if (streamApiKey) headers['X-Api-Key'] = streamApiKey;

    const upstream = await fetch(`${streamApiBaseUrl}${REPORT_PATH}`, {
      method: 'POST',
      headers,
      body: await readRequestBody(req),
      signal: AbortSignal.timeout(15_000),
    });
    res.statusCode = upstream.status;
    res.setHeader('Content-Type', upstream.headers.get('content-type') || 'application/json; charset=utf-8');
    res.end(await upstream.text());
  } catch {
    sendJson(res, 502, { success: false, error: 'UPSTREAM_UNAVAILABLE' });
  }
}
