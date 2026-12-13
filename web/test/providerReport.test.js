import test from 'node:test';
import assert from 'node:assert/strict';
import {
  canReportSource,
  reportBrokenStream,
  resetReportedForTests,
  subscribeProviderDisabled,
} from '../src/data/api/providerReport.js';
import { toExtractedVideo } from '../src/data/api/streamApiClient.js';
import { handleProvidersRequest } from '../server/providersHandler.js';

const source = { reportProvider: 'vixsrc', reportUrl: 'https://x.test/a%20b?token=%2F&x=1' };
const okResponse = (body = { success: true }) => ({ ok: true, json: async () => body });

function recorder(impl) {
  const calls = [];
  const fn = async (...args) => {
    calls.push(args);
    return impl(...args);
  };
  fn.calls = calls;
  return fn;
}

test('report posts provider, exact url and a current ISO timestamp', async () => {
  resetReportedForTests();
  const fetchImpl = recorder(() => okResponse());
  await reportBrokenStream(source, { fetchImpl });
  const [endpoint, init] = fetchImpl.calls[0];
  const body = JSON.parse(init.body);
  assert.equal(endpoint, '/api/providers/report');
  assert.equal(init.method, 'POST');
  assert.equal(body.provider, 'vixsrc');
  assert.equal(body.url, source.reportUrl);
  assert.ok(Math.abs(Date.now() - Date.parse(body.timestamp)) < 5000);
});

test('each provider and url is reported once', async () => {
  resetReportedForTests();
  const fetchImpl = recorder(() => okResponse());
  await reportBrokenStream(source, { fetchImpl });
  const second = await reportBrokenStream(source, { fetchImpl });
  assert.equal(fetchImpl.calls.length, 1);
  assert.equal(second.sent, false);
});

test('network errors and 400s are ignored without retrying', async () => {
  resetReportedForTests();
  const failing = recorder(() => {
    throw new Error('offline');
  });
  await reportBrokenStream(source, { fetchImpl: failing });
  const bad = recorder(() => ({ ok: false, status: 400, json: async () => ({ error: 'URL_NOT_SERVED' }) }));
  await reportBrokenStream({ ...source, reportUrl: 'https://y.test/' }, { fetchImpl: bad });
  assert.equal(failing.calls.length, 1);
  assert.equal(bad.calls.length, 1);
});

test('listeners hear about a disabled provider', async () => {
  resetReportedForTests();
  const seen = [];
  const off = subscribeProviderDisabled((p) => seen.push(p));
  await reportBrokenStream(source, { fetchImpl: recorder(() => okResponse({ disabled: true })) });
  off();
  assert.deepEqual(seen, ['vixsrc']);
});

test('automatic reports are skipped while offline and the key stays free', async () => {
  resetReportedForTests();
  const original = Object.getOwnPropertyDescriptor(globalThis, 'navigator');
  const setOnline = (onLine) =>
    Object.defineProperty(globalThis, 'navigator', { value: { onLine }, configurable: true });
  const fetchImpl = recorder(() => okResponse());
  try {
    setOnline(false);
    await reportBrokenStream(source, { fetchImpl, skipWhenOffline: true });
    assert.equal(fetchImpl.calls.length, 0);
    setOnline(true);
    await reportBrokenStream(source, { fetchImpl, skipWhenOffline: true });
    assert.equal(fetchImpl.calls.length, 1);
  } finally {
    if (original) Object.defineProperty(globalThis, 'navigator', original);
    else delete globalThis.navigator;
  }
});

test('sources without api identity cannot be reported', () => {
  assert.equal(canReportSource({ url: 'https://x' }), false);
  assert.equal(canReportSource(source), true);
});

test('extracted video keeps the original api url and provider', () => {
  const video = toExtractedVideo({ url: 'https://proxy.test/b?sig=a%2Fb', provider: 'byse' });
  assert.equal(video.reportUrl, 'https://proxy.test/b?sig=a%2Fb');
  assert.equal(video.reportProvider, 'byse');
});

test('providers proxy adds the api key and forwards the body', async () => {
  const realFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (...args) => {
    calls.push(args);
    return new Response('{"success":true}', { status: 200 });
  };
  const res = {
    headers: {},
    setHeader(k, v) {
      this.headers[k] = v;
    },
    end(b) {
      this.body = b;
    },
  };
  const req = { method: 'POST', url: '/api/providers/report', headers: {}, body: '{"provider":"p","url":"u"}' };
  try {
    await handleProvidersRequest(req, res, { STREAM_API_BASE_URL: 'http://api.test', STREAM_API_KEY: 'k' });
  } finally {
    globalThis.fetch = realFetch;
  }
  assert.equal(calls[0][0], 'http://api.test/api/providers/report');
  assert.equal(calls[0][1].headers['X-Api-Key'], 'k');
  assert.equal(calls[0][1].body, '{"provider":"p","url":"u"}');
  assert.equal(res.statusCode, 200);
});
