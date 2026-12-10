import test, { before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import http from 'node:http';
import zlib from 'node:zlib';

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'tiwi-dist-'));
const JS = 'console.log("hello world");\n'.repeat(200);
const CSS = 'body{color:red}\n'.repeat(200);
fs.mkdirSync(path.join(tmp, 'assets'));
fs.writeFileSync(path.join(tmp, 'index.html'), '<html><head><title>t</title></head><body>app</body></html>'.padEnd(2000, ' '));
fs.writeFileSync(path.join(tmp, 'assets', 'app-abc.js'), JS);
fs.writeFileSync(path.join(tmp, 'assets', 'app-abc.js.br'), zlib.brotliCompressSync(JS));
fs.writeFileSync(path.join(tmp, 'assets', 'app-abc.js.gz'), zlib.gzipSync(JS));
fs.writeFileSync(path.join(tmp, 'site.css'), CSS);
fs.writeFileSync(path.join(tmp, 'site.css.gz'), zlib.gzipSync(CSS));
fs.writeFileSync(path.join(os.tmpdir(), 'tiwi-secret.txt'), 'secret');

process.env.TIWI_DIST_DIR = tmp;
process.env.ROUTER_AUTH_TOKEN = 'test';
const { server } = await import('../server.js');
const { shouldCompressApiPath } = await import('../server/env.js');
let base;

before(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(() => {
  server.close();
  fs.rmSync(tmp, { recursive: true, force: true });
});

function get(urlPath, headers = {}, method = 'GET') {
  return new Promise((resolve, reject) => {
    const req = http.request(
      base + urlPath,
      { method, headers: { Authorization: 'Bearer test', ...headers }, agent: false },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body: Buffer.concat(chunks) }));
      }
    );
    req.on('error', reject);
    req.end();
  });
}

test('serves brotli when accepted', async () => {
  const r = await get('/assets/app-abc.js', { 'Accept-Encoding': 'gzip, br' });
  assert.equal(r.status, 200);
  assert.equal(r.headers['content-encoding'], 'br');
  assert.equal(r.headers.vary, 'Accept-Encoding');
  assert.equal(Number(r.headers['content-length']), r.body.length);
  assert.equal(zlib.brotliDecompressSync(r.body).toString(), JS);
});

test('serves gzip when br not accepted', async () => {
  const r = await get('/assets/app-abc.js', { 'Accept-Encoding': 'gzip' });
  assert.equal(r.headers['content-encoding'], 'gzip');
  assert.equal(zlib.gunzipSync(r.body).toString(), JS);
});

test('falls back to gzip when only gz sibling exists, identity without header', async () => {
  const g = await get('/site.css', { 'Accept-Encoding': 'br, gzip' });
  assert.equal(g.headers['content-encoding'], 'gzip');
  const r = await get('/site.css', { 'Accept-Encoding': 'identity' });
  assert.equal(r.headers['content-encoding'], undefined);
  assert.equal(r.body.toString(), CSS);
  assert.equal(Number(r.headers['content-length']), CSS.length);
});

test('assets are immutable, others no-cache', async () => {
  const a = await get('/assets/app-abc.js');
  assert.equal(a.headers['cache-control'], 'public, max-age=31536000, immutable');
  const c = await get('/site.css');
  assert.equal(c.headers['cache-control'], 'no-cache');
});

test('304 on If-None-Match and If-Modified-Since', async () => {
  const first = await get('/site.css');
  assert.ok(first.headers.etag.startsWith('W/'));
  const r = await get('/site.css', { 'If-None-Match': first.headers.etag });
  assert.equal(r.status, 304);
  assert.equal(r.body.length, 0);
  const r2 = await get('/site.css', { 'If-Modified-Since': first.headers['last-modified'] });
  assert.equal(r2.status, 304);
  const r3 = await get('/site.css', { 'If-None-Match': 'W/"nope"' });
  assert.equal(r3.status, 200);
});

test('SPA fallback returns injected, compressed index.html', async () => {
  const r = await get('/some/client/route', { 'Accept-Encoding': 'br' });
  assert.equal(r.status, 200);
  assert.equal(r.headers['content-encoding'], 'br');
  assert.equal(r.headers['cache-control'], 'no-cache');
  const html = zlib.brotliDecompressSync(r.body).toString();
  assert.ok(html.includes('window.__ENV__'));
  assert.ok(html.includes('app</body>'));
  const plain = await get('/');
  assert.equal(plain.headers['content-encoding'], undefined);
  assert.ok(plain.body.toString().includes('window.__INITIAL_SESSION__'));
});

test('path traversal is blocked', async () => {
  for (const p of ['/..%2ftiwi-secret.txt', '/%2e%2e/tiwi-secret.txt', '/..%5ctiwi-secret.txt', '/%00']) {
    const r = await get(p);
    assert.ok(!r.body.toString().includes('secret'), p);
  }
  const raw = await new Promise((resolve) => {
    const s = http.request({ host: '127.0.0.1', port: server.address().port, path: '/../tiwi-secret.txt', headers: { Authorization: 'Bearer test' } }, (res) => {
      const c = [];
      res.on('data', (d) => c.push(d));
      res.on('end', () => resolve(Buffer.concat(c).toString()));
    });
    s.end();
  });
  assert.ok(!raw.includes('secret'));
});

test('unauthenticated requests still rejected', async () => {
  const r = await get('/site.css', { Authorization: 'Bearer wrong' });
  assert.equal(r.status, 401);
});

test('proxy and tts are never compressed', () => {
  assert.equal(shouldCompressApiPath('/api/proxy'), false);
  assert.equal(shouldCompressApiPath('/api/proxy/hls/x.m3u8'), false);
  assert.equal(shouldCompressApiPath('/api/tts'), false);
  assert.equal(shouldCompressApiPath('/api/tts/speak'), false);
  assert.equal(shouldCompressApiPath('/api/sync/state'), true);
  assert.equal(shouldCompressApiPath('/api/proxyfoo'), true);
});
