import test from 'node:test';
import assert from 'node:assert/strict';
import { handleIntroDbRequest } from '../server/introDbHandler.js';

function run(url, method = 'GET') {
  return new Promise((resolve) => {
    const res = {
      statusCode: 200, headers: {}, body: '',
      setHeader(k, v) { this.headers[k] = v; },
      end(b) { this.body = b || ''; resolve(this); },
    };
    handleIntroDbRequest({ method, url, headers: {} }, res);
  });
}

test('introdb proxy rejects malformed lookups without calling upstream', async () => {
  const originalFetch = globalThis.fetch;
  let called = 0;
  globalThis.fetch = async () => { called += 1; throw new Error('should not be called'); };
  try {
    for (const url of [
      '/api/introdb',
      '/api/introdb?imdb_id=../../etc&season=1&episode=1',
      '/api/introdb?imdb_id=tt0903747&season=x&episode=1',
      '/api/introdb?imdb_id=tt0903747&season=1',
    ]) {
      assert.equal((await run(url)).statusCode, 400, url);
    }
    assert.equal((await run('/api/introdb?imdb_id=tt0903747&season=1&episode=1', 'POST')).statusCode, 405);
    assert.equal(called, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('introdb proxy forwards only the validated lookup', async () => {
  const originalFetch = globalThis.fetch;
  let upstreamUrl = '';
  globalThis.fetch = async (url) => {
    upstreamUrl = url;
    return { ok: true, status: 200, json: async () => ({ intro: null, no_intro: true }) };
  };
  try {
    const res = await run('/api/introdb?imdb_id=tt0903747&season=1&episode=2&evil=1');
    assert.equal(res.statusCode, 200);
    assert.equal(upstreamUrl, 'https://api.introdb.app/segments?imdb_id=tt0903747&season=1&episode=2');
    assert.equal(JSON.parse(res.body).no_intro, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('introdb proxy accepts a movie lookup without season and episode', async () => {
  const originalFetch = globalThis.fetch;
  let upstreamUrl = '';
  globalThis.fetch = async (url) => {
    upstreamUrl = url;
    return { ok: true, status: 200, json: async () => ({ outro: null }) };
  };
  try {
    const res = await run('/api/introdb?imdb_id=tt0371746&is_movie=true');
    assert.equal(res.statusCode, 200);
    assert.equal(upstreamUrl, 'https://api.introdb.app/segments?imdb_id=tt0371746&is_movie=true');
  } finally {
    globalThis.fetch = originalFetch;
  }
});
