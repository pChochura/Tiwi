import test, { before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import http from 'node:http';

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'tiwi-reauth-'));
fs.writeFileSync(path.join(tmp, 'index.html'), '<html><head></head><body>app</body></html>');

// Fake sync backend: accepts alice / pw only
const upstream = http.createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    const creds = body ? JSON.parse(body) : {};
    res.setHeader('Content-Type', 'application/json');
    if (req.url === '/api/auth/login' && creds.username === 'alice' && creds.password === 'pw') {
      res.end(JSON.stringify({ success: true, token: 'tok-alice', user: { id: '1', username: 'alice' } }));
    } else {
      res.statusCode = 401;
      res.end(JSON.stringify({ success: false, message: 'Invalid credentials' }));
    }
  });
});
await new Promise((r) => upstream.listen(0, '127.0.0.1', r));

process.env.TIWI_DIST_DIR = tmp;
process.env.STREAM_API_BASE_URL = `http://127.0.0.1:${upstream.address().port}`;
process.env.ROUTER_AUTH_USER = 'admin';
process.env.ROUTER_AUTH_PASS = 'adminpw';
process.env.SESSION_SECRET = 'test-secret-test-secret-test-secret';
delete process.env.ROUTER_AUTH_TOKEN;
const { server } = await import('../server.js');
let base;

before(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(() => {
  server.close();
  upstream.close();
  fs.rmSync(tmp, { recursive: true, force: true });
});

const basic = (user, pass) => `Basic ${Buffer.from(`${user}:${pass}`).toString('base64')}`;

function request(urlPath, { method = 'GET', headers = {} } = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request(base + urlPath, { method, headers, agent: false }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('end', () =>
        resolve({ status: res.statusCode, headers: res.headers, body: Buffer.concat(chunks).toString() }),
      );
    });
    req.on('error', reject);
    req.end();
  });
}

const navigate = (auth) => ({ Authorization: auth, 'Sec-Fetch-Mode': 'navigate', Accept: 'text/html' });
const fetchApi = (auth) => ({ Authorization: auth, 'Sec-Fetch-Mode': 'cors', Accept: 'application/json' });

test('app user must authenticate again after logout, admin does not', async () => {
  const alice = basic('alice', 'pw');

  assert.equal((await request('/', { headers: navigate(alice) })).status, 200);

  const logout = await request('/api/auth/logout', { method: 'POST', headers: fetchApi(alice) });
  assert.equal(logout.status, 200);
  assert.equal(JSON.parse(logout.body).reauthRequired, true);
  assert.match(String(logout.headers['set-cookie']), /Max-Age=0/);

  // Cached credentials are refused; background requests do not use up the re-prompt
  const background = await request('/api/auth/logout', { method: 'POST', headers: fetchApi(alice) });
  assert.equal(background.status, 401);

  // The next page load gets 401 + a challenge, which makes the browser ask again
  const challenge = await request('/', { headers: navigate(alice) });
  assert.equal(challenge.status, 401);
  assert.match(String(challenge.headers['www-authenticate']), /Basic/);

  // Entering credentials again works
  assert.equal((await request('/', { headers: navigate(alice) })).status, 200);

  // Wrong password still fails
  assert.equal((await request('/', { headers: navigate(basic('alice', 'nope')) })).status, 401);

  // Admin credentials are not invalidated
  const admin = basic('admin', 'adminpw');
  assert.equal((await request('/', { headers: navigate(admin) })).status, 200);
  const adminLogout = await request('/api/auth/logout', { method: 'POST', headers: fetchApi(admin) });
  assert.equal(JSON.parse(adminLogout.body).reauthRequired, false);
  assert.equal((await request('/', { headers: navigate(admin) })).status, 200);
});
