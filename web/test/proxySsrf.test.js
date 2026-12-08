import test from 'node:test';
import assert from 'node:assert/strict';
import { handleProxyRequest } from '../server/proxyHandler.js';

function run(url) {
  return new Promise((resolve) => {
    const res = {
      statusCode: 200, headers: {}, body: '',
      setHeader(k, v) { this.headers[k] = v; },
      end(b) { this.body = b || ''; resolve(this); },
    };
    handleProxyRequest({ method: 'GET', url: `/api/proxy?url=${encodeURIComponent(url)}`, headers: {} }, res);
  });
}

test('proxy refuses loopback, private and metadata targets', async () => {
  for (const target of ['http://127.0.0.1:3000/healthz', 'http://10.0.0.5/x', 'http://169.254.169.254/latest', 'http://[::1]/x', 'http://localhost/x']) {
    const res = await run(target);
    assert.equal(res.statusCode, 502, target);
  }
});
