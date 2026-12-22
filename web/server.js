import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath, pathToFileURL } from 'node:url';
import {
  loadServerConfig,
  sendJson,
  enableServerConfigMemo,
  pickEncoding,
  compressBuffer,
  shouldCompressApiPath,
} from './server/env.js';
import { handleStreamRequest } from './server/streamHandler.js';
import { handleProxyRequest } from './server/proxyHandler.js';
import { handleSyncRequest } from './server/syncHandler.js';
import { handleSubtitlesRequest } from './server/subtitlesHandler.js';
import { handleTtsRequest } from './server/ttsHandler.js';
import { handleDevicesRequest } from './server/devicesHandler.js';
import { handleProvidersRequest } from './server/providersHandler.js';
import { handleIntroDbRequest } from './server/introDbHandler.js';
import { handleTrailerRequest } from './server/trailerHandler.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DIST_DIR = path.resolve(process.env.TIWI_DIST_DIR || path.join(__dirname, 'dist'));

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.gif': 'image/gif',
  '.webp': 'image/webp',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
  '.txt': 'text/plain; charset=utf-8',
};

const authCache = new Map();
const AUTH_CACHE_TTL_MS = 5 * 60 * 1000;
const NEG_AUTH_CACHE_TTL_MS = 3 * 1000;
// Users who logged out: the browser still holds their HTTP Basic credentials and would re-send
// them silently. The next page navigation is answered with 401 once, which makes the browser drop
// the cached credentials and ask again. Admin (router) credentials are never flagged.
const reauthRequired = new Map(); // username -> expiry timestamp
const REAUTH_FLAG_TTL_MS = 24 * 60 * 60 * 1000;
const COOKIE_NAME = 'tiwi_session_auth';
const COOKIE_MAX_AGE_SEC = 30 * 24 * 60 * 60; // 30 days

// Dedicated signing secret. Without SESSION_SECRET a random per-process secret is used,
// so sessions simply end on restart instead of being signed with a guessable key.
const FALLBACK_SESSION_SECRET = crypto.randomBytes(32).toString('hex');

function getCookieSecret(config) {
  return config.sessionSecret || FALLBACK_SESSION_SECRET;
}

function safeEqual(a, b) {
  const ab = crypto.createHash('sha256').update(String(a)).digest();
  const bb = crypto.createHash('sha256').update(String(b)).digest();
  return crypto.timingSafeEqual(ab, bb);
}

function isSecureRequest(req) {
  return Boolean(req.socket?.encrypted) || String(req.headers['x-forwarded-proto'] || '').split(',')[0].trim() === 'https';
}

function createSessionCookie(payload, secret) {
  const data = JSON.stringify({
    ...payload,
    exp: Date.now() + COOKIE_MAX_AGE_SEC * 1000,
  });
  const b64 = Buffer.from(data, 'utf8').toString('base64url');
  const sig = crypto.createHmac('sha256', secret).update(b64).digest('base64url');
  return `${b64}.${sig}`;
}

function verifySessionCookie(cookieValue, secret) {
  if (!cookieValue || typeof cookieValue !== 'string') return null;
  const dotIdx = cookieValue.lastIndexOf('.');
  if (dotIdx <= 0) return null;

  const b64 = cookieValue.slice(0, dotIdx);
  const sig = cookieValue.slice(dotIdx + 1);

  const expectedSig = crypto.createHmac('sha256', secret).update(b64).digest('base64url');
  try {
    const sigBuf = Buffer.from(sig);
    const expectedBuf = Buffer.from(expectedSig);
    if (sigBuf.length !== expectedBuf.length || !crypto.timingSafeEqual(sigBuf, expectedBuf)) {
      return null;
    }
    const dataStr = Buffer.from(b64, 'base64url').toString('utf8');
    const data = JSON.parse(dataStr);
    if (data.exp && Date.now() > data.exp) {
      return null;
    }
    return data;
  } catch {
    return null;
  }
}

function parseCookies(req) {
  const list = {};
  const rc = req.headers.cookie;
  if (!rc) return list;

  rc.split(';').forEach((cookie) => {
    const parts = cookie.split('=');
    const name = parts.shift().trim();
    if (name) {
      const raw = parts.join('=');
      try {
        list[name] = decodeURIComponent(raw);
      } catch {
        list[name] = raw;
      }
    }
  });
  return list;
}

function attachAuthCookie(req, res, payload, secret) {
  const cookieVal = createSessionCookie(payload, secret);
  const secure = isSecureRequest(req) ? '; Secure' : '';
  res.setHeader(
    'Set-Cookie',
    `${COOKIE_NAME}=${cookieVal}; Path=/; Max-Age=${COOKIE_MAX_AGE_SEC}; SameSite=Lax; HttpOnly${secure}`
  );
}

function isNavigationRequest(req) {
  const mode = String(req.headers['sec-fetch-mode'] || '');
  if (mode) return mode === 'navigate';
  return String(req.headers['accept'] || '').includes('text/html');
}

function basicUserOf(authHeader) {
  if (!authHeader.startsWith('Basic ')) return '';
  try {
    const decoded = Buffer.from(authHeader.slice(6).trim(), 'base64').toString('utf8');
    const colonIdx = decoded.indexOf(':');
    return colonIdx > 0 ? decoded.slice(0, colonIdx) : '';
  } catch {
    return '';
  }
}

/** Marks [user] as logged out so the browser has to authenticate again. */
export function requireReauthentication(user, now = Date.now()) {
  if (!user) return;
  reauthRequired.set(user, now + REAUTH_FLAG_TTL_MS);
  for (const key of authCache.keys()) {
    if (key.startsWith(`${user}:`)) authCache.delete(key);
  }
}

/** True when the request must be rejected because its user logged out. Navigations consume the flag. */
function isReauthRejected(req, user, now = Date.now()) {
  if (!user) return false;
  const expiresAt = reauthRequired.get(user);
  if (expiresAt === undefined) return false;
  if (now >= expiresAt) {
    reauthRequired.delete(user);
    return false;
  }
  if (isNavigationRequest(req)) reauthRequired.delete(user);
  return true;
}

async function authenticateRequest(req, res, config) {
  const authUser = config.routerAuthUser || process.env.ROUTER_AUTH_USER;
  const authPass = config.routerAuthPass || process.env.ROUTER_AUTH_PASS;
  const authToken = config.routerAuthToken || process.env.ROUTER_AUTH_TOKEN;
  const secret = getCookieSecret(config);

  // 1. Check persistent session cookie (keeps users logged in across reloads & tab restarts)
  const cookies = parseCookies(req);
  const cookieSession = cookies[COOKIE_NAME]
    ? verifySessionCookie(cookies[COOKIE_NAME], secret)
    : null;

  const authHeader = req.headers['authorization'] || '';

  // A user who logged out must enter their credentials again (stale cookies and cached Basic
  // credentials are both refused until the browser re-prompts)
  if (isReauthRejected(req, cookieSession?.user || basicUserOf(authHeader))) {
    return false;
  }

  // If valid cookie exists and no explicit Basic Auth was sent, grant access immediately
  if (cookieSession && !authHeader) {
    req.userSession = cookieSession.session || null;
    req.authSource = 'cookie';
    req.authUser = cookieSession.user || null;
    return true;
  }

  // 2. Check Bearer / Token Auth
  if (authToken) {
    if (authHeader.startsWith('Bearer ')) {
      const token = authHeader.slice(7).trim();
      if (safeEqual(token, authToken)) return true;
    }
  }

  // 3. Extract credentials from Basic Auth or ?auth=user:pass query parameter
  let user = '';
  let pass = '';

  if (authHeader.startsWith('Basic ')) {
    const b64 = authHeader.slice(6).trim();
    try {
      const decoded = Buffer.from(b64, 'base64').toString('utf8');
      const colonIdx = decoded.indexOf(':');
      if (colonIdx > 0) {
        user = decoded.slice(0, colonIdx);
        pass = decoded.slice(colonIdx + 1);
      }
    } catch {
      return false;
    }
  }

  // If cookie was already verified and matches current user, continue
  if (cookieSession && (!user || cookieSession.user === user)) {
    req.userSession = cookieSession.session || null;
    req.authSource = 'cookie';
    req.authUser = cookieSession.user || null;
    return true;
  }

  if (!user || !pass) {
    return false;
  }

  // Check memory cache first
  const cacheKey = `${user}:${pass}`;
  const cached = authCache.get(cacheKey);
  const now = Date.now();
  if (cached) {
    if (now < cached.expiresAt) {
      if (!cached.ok) return false;
      req.userSession = cached.session || null;
      req.authUser = user;
      attachAuthCookie(req, res, { user, session: req.userSession }, secret);
      return true;
    }
    authCache.delete(cacheKey);
  }

  const isAdmin = authUser && authPass && safeEqual(user, authUser) && safeEqual(pass, authPass);

  // Verify against app user accounts via Auth API
  if (config.streamApiBaseUrl) {
    try {
      const loginUrl = `${config.streamApiBaseUrl}/api/auth/login`;
      const headers = {
        'Content-Type': 'application/json',
        'Accept': 'application/json',
      };
      if (config.streamApiKey) {
        headers['X-Api-Key'] = config.streamApiKey;
      }

      const authRes = await fetch(loginUrl, {
        method: 'POST',
        headers,
        body: JSON.stringify({ username: user, password: pass }),
      });

      if (authRes.ok) {
        const data = await authRes.json();
        if (data && data.success !== false && data.token) {
          const session = {
            token: data.token,
            userId: data.user?.id || null,
            username: data.user?.username || user,
          };
          req.userSession = session;
          req.authUser = user;
          authCache.set(cacheKey, {
            ok: true,
            session,
            expiresAt: now + AUTH_CACHE_TTL_MS,
          });
          attachAuthCookie(req, res, { user, session }, secret);
          return true;
        }
      }
    } catch (err) {
      console.error('[Tiwi Router] Auth API check failed:', err.message);
    }
  }

  // Master/admin credentials check
  if (isAdmin) {
    req.userSession = null;
    authCache.set(cacheKey, {
      ok: true,
      session: null,
      expiresAt: now + AUTH_CACHE_TTL_MS,
    });
    attachAuthCookie(req, res, { user: 'admin', session: null }, secret);
    return true;
  }

  // Authentication failed, cache negative result briefly
  authCache.set(cacheKey, {
    ok: false,
    session: null,
    expiresAt: now + NEG_AUTH_CACHE_TTL_MS,
  });
  return false;
}

// pathname -> entry. Built lazily, revalidated against mtime on each hit via one stat.
const staticIndex = new Map();
const COMPRESSIBLE_EXT = new Set(['.html', '.js', '.mjs', '.css', '.svg', '.json', '.txt', '.wasm']);

function resolveInsideDist(pathname) {
  let decoded;
  try {
    decoded = decodeURIComponent(pathname);
  } catch {
    return null;
  }
  if (decoded.includes('\0')) return null;
  const resolved = path.resolve(DIST_DIR, `.${path.posix.normalize(`/${decoded.replace(/\\/g, '/')}`)}`);
  if (resolved !== DIST_DIR && !resolved.startsWith(DIST_DIR + path.sep)) return null;
  return resolved;
}

function statFile(filePath) {
  try {
    const st = fs.statSync(filePath);
    return st.isFile() ? st : null;
  } catch {
    return null;
  }
}

function buildEntry(filePath, st) {
  const ext = path.extname(filePath).toLowerCase();
  const compressible = COMPRESSIBLE_EXT.has(ext);
  const mtimeMs = Math.floor(st.mtimeMs);
  return {
    filePath,
    size: st.size,
    mtimeMs,
    lastModified: new Date(mtimeMs).toUTCString(),
    etag: `W/"${st.size.toString(16)}-${mtimeMs.toString(16)}"`,
    contentType: MIME_TYPES[ext] || 'application/octet-stream',
    hasBr: compressible && Boolean(statFile(`${filePath}.br`)),
    hasGz: compressible && Boolean(statFile(`${filePath}.gz`)),
  };
}

function getStaticEntry(key, filePath) {
  const st = statFile(filePath);
  if (!st) {
    staticIndex.delete(key);
    return null;
  }
  const cached = staticIndex.get(key);
  if (cached && cached.size === st.size && cached.mtimeMs === Math.floor(st.mtimeMs)) return cached;
  const entry = buildEntry(filePath, st);
  staticIndex.set(key, entry);
  return entry;
}

function warmStaticIndex(dir = DIST_DIR) {
  let entries;
  try {
    entries = fs.readdirSync(dir, { withFileTypes: true });
  } catch {
    return;
  }
  for (const e of entries) {
    const full = path.join(dir, e.name);
    if (e.isDirectory()) warmStaticIndex(full);
    else if (e.isFile() && !full.endsWith('.br') && !full.endsWith('.gz')) {
      const key = `/${path.relative(DIST_DIR, full).split(path.sep).join('/')}`;
      getStaticEntry(key, full);
    }
  }
}

function notModified(req, entry) {
  const inm = req.headers['if-none-match'];
  if (inm) {
    return inm.split(',').some((t) => {
      const tag = t.trim();
      return tag === '*' || tag.replace(/^W\//, '') === entry.etag.replace(/^W\//, '');
    });
  }
  const ims = req.headers['if-modified-since'];
  if (ims) {
    const t = Date.parse(ims);
    return !Number.isNaN(t) && Math.floor(entry.mtimeMs / 1000) * 1000 <= t;
  }
  return false;
}

let indexTemplate = null; // { mtimeMs, size, html }

function readIndexTemplate(entry) {
  if (indexTemplate && indexTemplate.mtimeMs === entry.mtimeMs && indexTemplate.size === entry.size) {
    return indexTemplate.html;
  }
  const html = fs.readFileSync(entry.filePath, 'utf8');
  indexTemplate = { mtimeMs: entry.mtimeMs, size: entry.size, html };
  return html;
}

function serveIndex(req, res, entry) {
  const html = readIndexTemplate(entry);
  const config = loadServerConfig(process.cwd());
  const envPayload = {
    VITE_TMDB_API_KEY: config.tmdbApiKey || '',
    VITE_STREAM_API_CONFIGURED: config.streamApiBaseUrl ? 'true' : '',
  };
  const sessionPayload = req.userSession || null;
  const envScript = `<script>window.__ENV__=${JSON.stringify(envPayload)};window.__INITIAL_SESSION__=${JSON.stringify(sessionPayload)};</script>`;
  const outputHtml = html.includes('</head>')
    ? html.replace('</head>', () => `${envScript}</head>`)
    : `${envScript}${html}`;
  let body = Buffer.from(outputHtml, 'utf8');

  res.statusCode = 200;
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Cache-Control', 'no-cache');
  res.setHeader('Vary', 'Accept-Encoding');
  const encoding = pickEncoding(req.headers['accept-encoding']);
  if (encoding) {
    body = compressBuffer(body, encoding);
    res.setHeader('Content-Encoding', encoding);
  }
  res.setHeader('Content-Length', body.length);
  res.end(req.method === 'HEAD' ? undefined : body);
}

export function handleStatic(req, res, pathname) {
  let key = pathname;
  let filePath = resolveInsideDist(pathname);
  if (!filePath) {
    res.statusCode = 400;
    res.end('Bad Request');
    return;
  }

  let entry = getStaticEntry(key, filePath);
  if (!entry && fs.existsSync(filePath)) {
    // Directory request: serve its index.html
    key = `${key.replace(/\/+$/, '')}/index.html`;
    filePath = path.join(filePath, 'index.html');
    entry = getStaticEntry(key, filePath);
  }

  const isRead = req.method === 'GET' || req.method === 'HEAD';
  if (!entry) {
    if (isRead && !pathname.startsWith('/api/')) {
      key = '/index.html';
      filePath = path.join(DIST_DIR, 'index.html');
      entry = getStaticEntry(key, filePath);
      if (!entry) {
        res.statusCode = 500;
        res.end('Build artifacts not found. Please run "npm run build" first.');
        return;
      }
    } else {
      res.statusCode = 404;
      res.end('Not Found');
      return;
    }
  }

  if (path.basename(entry.filePath) === 'index.html') {
    try {
      serveIndex(req, res, entry);
      return;
    } catch {
      // Fall through to plain file serving
    }
  }

  const immutable = key.startsWith('/assets/');
  res.setHeader('Cache-Control', immutable ? 'public, max-age=31536000, immutable' : 'no-cache');
  res.setHeader('Vary', 'Accept-Encoding');
  res.setHeader('ETag', entry.etag);
  res.setHeader('Last-Modified', entry.lastModified);

  if (notModified(req, entry)) {
    res.statusCode = 304;
    res.end();
    return;
  }

  const encoding = pickEncoding(req.headers['accept-encoding'], { br: entry.hasBr, gzip: entry.hasGz });
  let sendPath = entry.filePath;
  let length = entry.size;
  if (encoding) {
    sendPath = `${entry.filePath}.${encoding === 'br' ? 'br' : 'gz'}`;
    const cst = statFile(sendPath);
    if (cst) {
      length = cst.size;
      res.setHeader('Content-Encoding', encoding);
    } else {
      sendPath = entry.filePath;
    }
  }

  res.statusCode = 200;
  res.setHeader('Content-Type', entry.contentType);
  res.setHeader('Content-Length', length);
  if (req.method === 'HEAD') {
    res.end();
    return;
  }
  const stream = fs.createReadStream(sendPath);
  stream.on('error', () => res.destroy());
  stream.pipe(res);
}

export async function handleRequest(req, res) {
  // Allow OPTIONS preflights immediately
  if (req.method === 'OPTIONS') {
    res.statusCode = 204;
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Methods', 'GET, POST, HEAD, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', '*');
    res.end();
    return;
  }

  const config = loadServerConfig(process.cwd());

  // Enforce HTTP Router Authentication
  const isAuthed = await authenticateRequest(req, res, config);
  if (!isAuthed) {
    res.statusCode = 401;
    res.setHeader('WWW-Authenticate', 'Basic realm="Tiwi Web Authenticated Router"');
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.end('401 Unauthorized: Authentication required');
    return;
  }

  const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
  const pathname = url.pathname;

  // Logout endpoint to clear persistent authentication cookie
  if (pathname === '/api/auth/logout' || pathname === '/logout') {
    // App users (those with a sync session) must authenticate again after logging out; admin and
    // token credentials have no session and stay signed in
    const reauthenticate = Boolean(req.userSession && req.authUser);
    if (reauthenticate) requireReauthentication(req.authUser);
    res.statusCode = 200;
    res.setHeader(
      'Set-Cookie',
      `${COOKIE_NAME}=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0; HttpOnly; SameSite=Lax`
    );
    if (pathname === '/logout') {
      res.setHeader('Content-Type', 'text/html; charset=utf-8');
      res.end('<!DOCTYPE html><html><body style="background:#000;color:#fff;font-family:sans-serif;text-align:center;padding:50px;"><h2>Logged out</h2><p><a href="/" style="color:#3b82f6;">Log in again</a></p></body></html>');
    } else {
      sendJson(res, 200, {
        success: true,
        message: 'Logged out successfully',
        reauthRequired: reauthenticate,
      });
    }
    return;
  }

  // Runtime environment config for frontend SPA
  if (pathname === '/env.js') {
    const envPayload = {
      VITE_TMDB_API_KEY: config.tmdbApiKey || '',
      VITE_STREAM_API_CONFIGURED: config.streamApiBaseUrl ? 'true' : '',
    };
    const sessionPayload = req.userSession || null;
    res.statusCode = 200;
    res.setHeader('Content-Type', 'application/javascript; charset=utf-8');
    res.setHeader('Cache-Control', 'no-cache');
    res.end(
      `window.__ENV__ = ${JSON.stringify(envPayload)};\nwindow.__INITIAL_SESSION__ = ${JSON.stringify(sessionPayload)};`
    );
    return;
  }

  // Health probe endpoint for monitoring
  if (pathname === '/healthz' || pathname === '/health') {
    sendJson(res, 200, { status: 'ok', service: 'tiwi-web-router' });
    return;
  }

  // API routing
  if (pathname === '/api/stream' || pathname.startsWith('/api/stream/')) {
    return handleStreamRequest(req, res);
  }
  if (pathname === '/api/proxy' || pathname.startsWith('/api/proxy/')) {
    return handleProxyRequest(req, res);
  }
  if (pathname === '/api/sync' || pathname.startsWith('/api/sync/')) {
    return handleSyncRequest(req, res);
  }
  if (pathname === '/api/subtitles' || pathname.startsWith('/api/subtitles/')) {
    return handleSubtitlesRequest(req, res);
  }
  if (pathname === '/api/tts' || pathname.startsWith('/api/tts/')) {
    return handleTtsRequest(req, res);
  }
  if (pathname === '/api/devices' || pathname.startsWith('/api/devices/')) {
    return handleDevicesRequest(req, res);
  }
  if (pathname === '/api/providers' || pathname.startsWith('/api/providers/')) {
    return handleProvidersRequest(req, res);
  }
  if (pathname === '/api/introdb') {
    return handleIntroDbRequest(req, res);
  }
  if (pathname === '/api/trailer') {
    return handleTrailerRequest(req, res);
  }

  // Static files & SPA routing
  handleStatic(req, res, pathname);
}

export const server = http.createServer((req, res) => {
  handleRequest(req, res).catch((err) => {
    console.error('[Tiwi Web] Unhandled request error:', err);
    if (!res.headersSent) {
      res.statusCode = 500;
      res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    }
    res.end('500 Internal Server Error');
  });
});

process.on('unhandledRejection', (err) => {
  console.error('[Tiwi Web] Unhandled rejection:', err);
});

function startServer() {
  enableServerConfigMemo();
  const PORT = parseInt(process.env.PORT || '3000', 10);
  const HOST = process.env.HOST || '0.0.0.0';

  {
    const startupConfig = loadServerConfig(process.cwd());
    const hasAuth =
      Boolean(startupConfig.routerAuthToken || process.env.ROUTER_AUTH_TOKEN) ||
      Boolean(
        (startupConfig.routerAuthUser || process.env.ROUTER_AUTH_USER) &&
          (startupConfig.routerAuthPass || process.env.ROUTER_AUTH_PASS)
      ) ||
      Boolean(startupConfig.streamApiBaseUrl);
    if (!hasAuth) {
      console.error(
        '[Tiwi Web] Refusing to start without authentication. Set ROUTER_AUTH_USER and ROUTER_AUTH_PASS, ROUTER_AUTH_TOKEN, or STREAM_API_BASE_URL.'
      );
      process.exit(1);
    }
    if (!startupConfig.sessionSecret) {
      console.warn('[Tiwi Web] SESSION_SECRET is not set: sessions will reset on every restart.');
    }
  }

  server.listen(PORT, HOST, () => {
    const config = loadServerConfig(process.cwd());
    console.log(`[Tiwi Web] Authenticated router running on http://${HOST}:${PORT}`);
    console.log(`[Tiwi Web] Stream API Target: ${config.streamApiBaseUrl || 'NOT CONFIGURED'}`);
    if (process.env.ROUTER_AUTH_USER) {
      console.log(`[Tiwi Web] Basic Auth: ENABLED (User: ${process.env.ROUTER_AUTH_USER})`);
    }
    if (process.env.ROUTER_AUTH_TOKEN) {
      console.log(`[Tiwi Web] Token Auth: ENABLED`);
    }
  });
  warmStaticIndex();
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  startServer();
}
