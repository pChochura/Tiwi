import { Readable } from 'node:stream';
import dns from 'node:dns/promises';
import net from 'node:net';
import { createDownloadLimiter, downloadLimitsFromEnv, downloadUserKey } from './downloadLimits.js';

const downloadConfig = downloadLimitsFromEnv();
const downloadLimiter = createDownloadLimiter(downloadConfig);

export const PLAYER_USER_AGENT =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Safari/537.36';

function isPrivateAddress(ip) {
  if (net.isIPv4(ip)) {
    const [a, b] = ip.split('.').map(Number);
    return (
      a === 0 || a === 10 || a === 127 ||
      (a === 169 && b === 254) ||
      (a === 172 && b >= 16 && b <= 31) ||
      (a === 192 && b === 168) ||
      (a === 100 && b >= 64 && b <= 127) ||
      a >= 224
    );
  }
  const lower = ip.toLowerCase();
  if (lower.startsWith('::ffff:')) return isPrivateAddress(lower.slice(7));
  return lower === '::' || lower === '::1' || lower.startsWith('fc') || lower.startsWith('fd') || lower.startsWith('fe80');
}

// Rejects hosts that resolve to loopback, private or link-local addresses (SSRF guard).
async function assertPublicHost(url) {
  const host = url.hostname.replace(/^\[|\]$/g, '');
  const addresses = net.isIP(host) ? [{ address: host }] : await dns.lookup(host, { all: true });
  if (!addresses.length || addresses.some((a) => isPrivateAddress(a.address))) {
    throw new Error('Target host is not allowed');
  }
}

async function fetchFollowingPublicRedirects(startUrl, init) {
  let current = new URL(startUrl);
  for (let hop = 0; hop < 5; hop += 1) {
    await assertPublicHost(current);
    const response = await fetch(current.toString(), { ...init, redirect: 'manual' });
    const location = response.headers.get('location');
    if (response.status >= 300 && response.status < 400 && location) {
      current = new URL(location, current);
      if (current.protocol !== 'http:' && current.protocol !== 'https:') throw new Error('Unsupported redirect');
      continue;
    }
    return { response, finalUrl: current.toString() };
  }
  throw new Error('Too many redirects');
}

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

function buildProxyUrl(resolvedUrl, headersParam) {
  const encodedUrl = encodeURIComponent(resolvedUrl);
  const encodedHeaders = headersParam ? `&headers=${encodeURIComponent(headersParam)}` : '';
  return `/api/proxy?url=${encodedUrl}${encodedHeaders}`;
}

export function rewriteHlsPlaylist(text, baseUrl, headersParam) {
  const lines = text.split(/\r?\n/);
  const rewritten = lines.map((line) => {
    const trimmed = line.trim();
    if (!trimmed) return line;
    if (trimmed.startsWith('#')) {
      return line.replace(/URI="([^"]+)"/gi, (_match, rawUri) => {
        try {
          const abs = new URL(rawUri, baseUrl).toString();
          return `URI="${buildProxyUrl(abs, headersParam)}"`;
        } catch {
          return `URI="${rawUri}"`;
        }
      });
    }
    try {
      const abs = new URL(trimmed, baseUrl).toString();
      return buildProxyUrl(abs, headersParam);
    } catch {
      return line;
    }
  });
  return rewritten.join('\n');
}

function looksLikeHls(targetUrl, contentType) {
  const lowerCt = (contentType || '').toLowerCase();
  if (lowerCt.includes('mpegurl') || lowerCt.includes('x-mpegurl')) return true;
  try {
    const u = new URL(targetUrl);
    if (u.pathname.toLowerCase().endsWith('.m3u8') || u.pathname.includes('/m3u8-proxy')) {
      return true;
    }
  } catch {
    // ignore
  }
  return targetUrl.toLowerCase().includes('.m3u8');
}

// POST is limited to the Byse embed API (captcha, verify, playback) so the proxy is not a general POST relay.
const BYSE_POST_PATH = /^\/api\/videos\/[A-Za-z0-9_-]+\/embed(\/captcha(\/verify)?|\/playback)?$/;
const MAX_POST_BODY = 16 * 1024;

export function isAllowedProxyPost(url) {
  return BYSE_POST_PATH.test(url.pathname);
}

async function readPostBody(req) {
  if (typeof req.body === 'string') return req.body.slice(0, MAX_POST_BODY);
  if (req.body && typeof req.body === 'object' && !Buffer.isBuffer(req.body) && typeof req.on !== 'function') {
    return JSON.stringify(req.body);
  }
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > MAX_POST_BODY) throw new Error('Request body too large');
    chunks.push(chunk);
  }
  return Buffer.concat(chunks).toString('utf8');
}

export async function handleProxyRequest(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, POST, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', '*');
  res.setHeader(
    'Access-Control-Expose-Headers',
    'Content-Length, Content-Range, Accept-Ranges, Content-Type, ETag, X-Final-Url, X-Content-Disposition, Retry-After, X-Download-Error',
  );

  if (req.method === 'OPTIONS') {
    res.statusCode = 204;
    res.end();
    return;
  }

  const params = getSearchParams(req);
  const target = params.get('url');
  const headersParam = params.get('headers') || '';

  if (!target) {
    res.statusCode = 400;
    res.end('Missing url parameter');
    return;
  }

  let parsedTarget;
  try {
    parsedTarget = new URL(target);
    if (parsedTarget.protocol !== 'http:' && parsedTarget.protocol !== 'https:') {
      res.statusCode = 400;
      res.end('Unsupported url protocol');
      return;
    }
  } catch {
    res.statusCode = 400;
    res.end('Invalid url parameter');
    return;
  }

  let customHeaders = {};
  if (headersParam) {
    try {
      const parsed = JSON.parse(headersParam);
      if (parsed && typeof parsed === 'object') {
        customHeaders = parsed;
      }
    } catch {
      // ignore invalid JSON headers
    }
  }

  const fetchHeaders = {
    'User-Agent': PLAYER_USER_AGENT,
    ...customHeaders,
  };
  if (req.headers?.range) {
    fetchHeaders['Range'] = req.headers.range;
  }

  let postBody;
  if (req.method === 'POST') {
    if (!isAllowedProxyPost(parsedTarget)) {
      res.statusCode = 403;
      res.end('POST not allowed for this url');
      return;
    }
    try {
      postBody = await readPostBody(req);
    } catch (err) {
      res.statusCode = 413;
      res.end(err?.message || 'Invalid body');
      return;
    }
  }

  // Offline downloads are billed per user: a cap on parallel requests and a rolling daily byte budget
  let downloadTicket = null;
  if (params.get('download') === '1') {
    if (!downloadConfig.enabled) {
      res.statusCode = 403;
      res.setHeader('X-Download-Error', 'disabled');
      res.end('Downloads are disabled on this server');
      return;
    }
    const ticket = downloadLimiter.acquire(downloadUserKey(req));
    if (!ticket.ok) {
      res.statusCode = 429;
      res.setHeader('Retry-After', String(ticket.retryAfterSec));
      res.setHeader('X-Download-Error', ticket.reason);
      res.setHeader('Access-Control-Expose-Headers', 'Retry-After, X-Download-Error');
      res.end('Download limit reached');
      return;
    }
    downloadTicket = ticket;
  }

  const abortController = new AbortController();
  const onClose = () => abortController.abort();
  req.on?.('close', onClose);

  try {
    const { response: upstream, finalUrl } = await fetchFollowingPublicRedirects(parsedTarget.toString(), {
      method: req.method === 'HEAD' ? 'HEAD' : req.method === 'POST' ? 'POST' : 'GET',
      headers: fetchHeaders,
      ...(postBody !== undefined ? { body: postBody } : {}),
      signal: abortController.signal,
    });

    const contentType = upstream.headers.get('content-type') || '';
    const isPlaylist = req.method !== 'HEAD' && looksLikeHls(finalUrl, contentType);

    res.statusCode = upstream.status;
    upstream.headers.forEach((value, key) => {
      const lower = key.toLowerCase();
      if (
        lower === 'content-security-policy' ||
        lower === 'x-frame-options' ||
        lower === 'transfer-encoding' ||
        lower === 'content-encoding'
      ) {
        return;
      }
      if (isPlaylist && lower === 'content-length') {
        return;
      }
      res.setHeader(key, value);
    });

    if (finalUrl) {
      res.setHeader('X-Final-Url', finalUrl);
    }
    const disposition = upstream.headers.get('content-disposition');
    if (disposition) {
      res.setHeader('X-Content-Disposition', disposition);
    }
    res.setHeader('Access-Control-Allow-Origin', '*');

    if (req.method === 'HEAD' || !upstream.body) {
      res.end();
      return;
    }

    if (isPlaylist) {
      const text = await upstream.text();
      if (text.trimStart().startsWith('#EXTM3U')) {
        const rewritten = rewriteHlsPlaylist(text, finalUrl, headersParam);
        res.setHeader('Content-Type', contentType || 'application/vnd.apple.mpegurl');
        res.end(rewritten);
        return;
      }
      res.end(text);
      return;
    }

    const nodeStream = Readable.fromWeb(upstream.body);
    if (downloadTicket) nodeStream.on('data', (chunk) => downloadTicket.addBytes(chunk.length));
    nodeStream.on('error', () => {
      if (!res.writableEnded) res.end();
    });
    nodeStream.pipe(res);
  } catch (err) {
    if (err?.name === 'AbortError') {
      res.end();
      return;
    }
    if (!res.headersSent) {
      res.statusCode = 502;
      res.end(`Proxy error: ${err?.message || 'Unknown error'}`);
    } else if (!res.writableEnded) {
      res.end();
    }
  } finally {
    req.off?.('close', onClose);
    if (downloadTicket) {
      // The body may still be streaming: release once the response is done
      if (res.writableEnded) downloadTicket.release();
      else {
        res.once?.('close', () => downloadTicket.release());
        res.once?.('finish', () => downloadTicket.release());
      }
    }
  }
}
