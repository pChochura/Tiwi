import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WEB_ROOT = path.resolve(__dirname, '..');
const REPO_ROOT = path.resolve(WEB_ROOT, '..');

function parseKeyValueFile(filePath) {
  const result = {};
  if (!fs.existsSync(filePath)) return result;
  try {
    const content = fs.readFileSync(filePath, 'utf8');
    for (const rawLine of content.split(/\r?\n/)) {
      const line = rawLine.trim();
      if (!line || line.startsWith('#') || line.startsWith('!')) continue;
      const eqIndex = line.indexOf('=');
      if (eqIndex <= 0) continue;
      const key = line.slice(0, eqIndex).trim();
      let value = line.slice(eqIndex + 1).trim();
      if (
        (value.startsWith('"') && value.endsWith('"')) ||
        (value.startsWith("'") && value.endsWith("'"))
      ) {
        value = value.slice(1, -1);
      }
      // Handle Java .properties backslash escapes like http\://
      value = value.replace(/\\:/g, ':').replace(/\\\\/g, '\\');
      result[key] = value;
    }
  } catch {
    // Ignore unreadable property files
  }
  return result;
}

let cachedLocalFiles = null;

function getLocalFileVars(cwd = WEB_ROOT) {
  if (process.env.VERCEL) return {};
  if (cachedLocalFiles) return cachedLocalFiles;
  const localProps = parseKeyValueFile(path.join(REPO_ROOT, 'local.properties'));
  const rootEnv = parseKeyValueFile(path.join(cwd, '.env'));
  const webEnv = parseKeyValueFile(path.join(WEB_ROOT, '.env'));
  const webEnvLocal = parseKeyValueFile(path.join(WEB_ROOT, '.env.local'));
  cachedLocalFiles = { ...localProps, ...rootEnv, ...webEnv, ...webEnvLocal };
  return cachedLocalFiles;
}

let memoizeConfig = false;
const memoizedConfigs = new Map();

// Production server opts in: env and local files do not change while it runs.
export function enableServerConfigMemo() {
  memoizeConfig = true;
}

export function loadServerConfig(cwd = WEB_ROOT, overrides = {}) {
  const memoKey = memoizeConfig && Object.keys(overrides || {}).length === 0 ? cwd : null;
  if (memoKey !== null && memoizedConfigs.has(memoKey)) return memoizedConfigs.get(memoKey);
  const config = computeServerConfig(cwd, overrides);
  if (memoKey !== null) memoizedConfigs.set(memoKey, config);
  return config;
}

function computeServerConfig(cwd, overrides) {
  const local = getLocalFileVars(cwd);
  const pick = (...keys) => {
    for (const key of keys) {
      const val = overrides[key] ?? process.env[key] ?? local[key];
      if (typeof val === 'string' && val.trim().length > 0) {
        return val.trim();
      }
    }
    return '';
  };

  const streamApiBaseUrl = pick('VITE_STREAM_API_BASE_URL', 'STREAM_API_BASE_URL').replace(/\/+$/, '');
  const streamApiKey = pick('STREAM_API_KEY', 'VITE_STREAM_API_KEY');
  const tmdbApiKey = pick('VITE_TMDB_API_KEY', 'TMDB_API_KEY');
  const openSubtitlesApiKey = pick('OPEN_SUBTITLES_API_KEY', 'VITE_OPEN_SUBTITLES_API_KEY');
  const wyzieSubsApiKey = pick('WYZIE_SUBS_API_KEY', 'VITE_WYZIE_SUBS_API_KEY');
  const routerAuthUser = pick('ROUTER_AUTH_USER');
  const routerAuthPass = pick('ROUTER_AUTH_PASS');
  const routerAuthToken = pick('ROUTER_AUTH_TOKEN');
  const sessionSecret = pick('SESSION_SECRET');

  return {
    streamApiBaseUrl,
    streamApiKey,
    tmdbApiKey,
    openSubtitlesApiKey,
    wyzieSubsApiKey,
    routerAuthUser,
    routerAuthPass,
    routerAuthToken,
    sessionSecret,
  };
}

export function readRequestBody(req) {
  if (req.body !== undefined && req.body !== null) {
    if (typeof req.body === 'string') return Promise.resolve(req.body);
    if (Buffer.isBuffer(req.body)) return Promise.resolve(req.body.toString('utf8'));
    return Promise.resolve(JSON.stringify(req.body));
  }
  return new Promise((resolve, reject) => {
    const chunks = [];
    req.on('data', (chunk) => chunks.push(chunk));
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

const JSON_COMPRESS_MIN_BYTES = 1024;

// Streaming/passthrough routes must never be buffered or compressed.
export function shouldCompressApiPath(pathname) {
  const p = String(pathname || '');
  for (const prefix of ['/api/proxy', '/api/tts']) {
    if (p === prefix || p.startsWith(`${prefix}/`)) return false;
  }
  return true;
}

export function pickEncoding(acceptEncoding, { br = true, gzip = true } = {}) {
  const parts = String(acceptEncoding || '')
    .split(',')
    .map((x) => x.trim().toLowerCase());
  const accepts = (name) =>
    parts.some((x) => {
      const [n, ...params] = x.split(';').map((y) => y.trim());
      if (n !== name) return false;
      const q = params.find((y) => y.startsWith('q='));
      return !q || parseFloat(q.slice(2)) > 0;
    });
  if (br && accepts('br')) return 'br';
  if (gzip && accepts('gzip')) return 'gzip';
  return null;
}

export function compressBuffer(buf, encoding) {
  if (encoding === 'br') {
    return zlib.brotliCompressSync(buf, {
      params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 4, [zlib.constants.BROTLI_PARAM_SIZE_HINT]: buf.length },
    });
  }
  return zlib.gzipSync(buf, { level: 6 });
}

export function sendJson(res, statusCode, payload) {
  res.statusCode = statusCode;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Access-Control-Allow-Origin', '*');
  let body = Buffer.from(JSON.stringify(payload), 'utf8');
  const req = res.req;
  if (req && body.length >= JSON_COMPRESS_MIN_BYTES && shouldCompressApiPath((req.url || '').split('?')[0])) {
    res.setHeader('Vary', 'Accept-Encoding');
    const encoding = pickEncoding(req.headers?.['accept-encoding']);
    if (encoding) {
      body = compressBuffer(body, encoding);
      res.setHeader('Content-Encoding', encoding);
    }
  }
  res.setHeader('Content-Length', body.length);
  res.end(body);
}
