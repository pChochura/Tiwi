import test from 'node:test';
import assert from 'node:assert/strict';

const memoryStorage = new Map();
globalThis.localStorage = {
  getItem: (k) => (memoryStorage.has(k) ? memoryStorage.get(k) : null),
  setItem: (k, v) => memoryStorage.set(k, String(v)),
  removeItem: (k) => memoryStorage.delete(k),
};

const {
  scrubUrls,
  redactUrl,
  describeNavigation,
  createThrottle,
  createTelemetry,
  wrapFetch,
  envelopeUrl,
  buildEnvelope,
} = await import('../src/telemetry/telemetry.js');
const diagnostics = await import('../src/telemetry/diagnostics.js');

test('scrubUrls drops query and fragment but keeps surrounding text', () => {
  assert.equal(
    scrubUrls('Failed http://cdn.test/a/b.mp4?wsSecret=abc&wsTime=1 and https://x.y/z#frag (retry)'),
    'Failed http://cdn.test/a/b.mp4 and https://x.y/z (retry)',
  );
  assert.equal(scrubUrls('timeout after 15s'), 'timeout after 15s');
});

test('redactUrl keeps scheme, host and extension only', () => {
  assert.equal(
    redactUrl('http://79dfa.a0p3.com/vod/1/2024/6a904a554e5b/697392501.mp4?wsSecret=abc&wsTime=1'),
    'http://79dfa.a0p3.com/….mp4',
  );
  assert.equal(redactUrl('https://img1.hscow.com/hls/480/index.m3u8?Expires=1&Signature=abc=='), 'https://img1.hscow.com/….m3u8');
  assert.equal(redactUrl('https://user:pw@host.tld:8443/a/b.mkv#x'), 'https://host.tld/….mkv');
  assert.equal(redactUrl('https://host.tld?token=1'), 'https://host.tld');
  assert.equal(redactUrl(null), null);
  assert.equal(redactUrl('not a url'), 'invalid-url');
  assert.equal(redactUrl('http:///path'), 'invalid-url');
});

test('describeNavigation reports push, pop, replace and no change', () => {
  assert.equal(describeNavigation(['home'], ['home', 'details']), 'push details');
  assert.equal(describeNavigation(['home', 'details'], ['home']), 'pop to home');
  assert.equal(describeNavigation(['home'], ['movies']), 'replace home with movies');
  assert.equal(describeNavigation(['home'], ['home']), null);
});

test('throttle allows the limit per key until the window passes', () => {
  let t = 0;
  const throttle = createThrottle({ max: 2, windowMs: 1000, now: () => t });
  assert.equal(throttle.allow('a'), true);
  assert.equal(throttle.allow('a'), true);
  assert.equal(throttle.allow('a'), false);
  assert.equal(throttle.allow('b'), true);
  t = 1000;
  assert.equal(throttle.allow('a'), true);
});

function setup(overrides = {}) {
  const sent = [];
  const instance = createTelemetry({ send: (e) => sent.push(e), release: 'r', environment: 'debug', userId: 'u1', baseTags: { platform: 'web' }, ...overrides });
  return { sent, instance };
}

test('events carry breadcrumbs, scrubbed tags and the install id; secrets never leave', () => {
  const { sent, instance } = setup();
  instance.breadcrumb('navigation', 'push details', { url: 'http://cdn.test/v.mp4?wsSecret=abc' });
  instance.setContext('screen', 'details');
  instance.event('playback_source_failed', 'warning', { provider: 'VideoGetter', host: 'http://cdn.test/v.mp4?wsSecret=abc' });

  const event = sent.single ?? sent[0];
  assert.equal(event.level, 'warning');
  assert.equal(event.user.id, 'u1');
  assert.equal(event.tags.screen, 'details');
  assert.equal(event.tags.platform, 'web');
  assert.equal(event.tags.host, 'http://cdn.test/v.mp4');
  assert.equal(event.breadcrumbs.values[0].data.url, 'http://cdn.test/v.mp4');
  assert.ok(!JSON.stringify(event).includes('wsSecret'));
});

test('errors become exception events, scrubbed and throttled', () => {
  const { sent, instance } = setup();
  const err = new Error('Failed http://x.test/a?token=1');
  for (let i = 0; i < 10; i += 1) instance.error(err, { source: 'test' });

  assert.equal(sent.length, 5);
  assert.equal(sent[0].exception.values[0].value, 'Failed http://x.test/a');
  assert.ok(!JSON.stringify(sent[0]).includes('token=1'));
});

test('nothing is recorded or sent while disabled', () => {
  let enabled = false;
  const { sent, instance } = setup({ isEnabled: () => enabled });
  instance.breadcrumb('x', 'y');
  instance.event('e');
  instance.error(new Error('boom'));
  assert.equal(sent.length, 0);
  assert.equal(instance.getBreadcrumbs().length, 0);

  enabled = true;
  instance.event('e');
  assert.equal(sent.length, 1);
  assert.equal(sent[0].breadcrumbs.values.length, 0);
});

test('breadcrumb buffer is capped', () => {
  const { instance } = setup({ maxBreadcrumbs: 3 });
  for (let i = 0; i < 5; i += 1) instance.breadcrumb('c', `m${i}`);
  assert.deepEqual(instance.getBreadcrumbs().map((b) => b.message), ['m2', 'm3', 'm4']);
});

test('wrapFetch is silent on success and reports server errors and failures on monitored hosts', async () => {
  const { sent, instance } = setup();
  globalThis.location = { href: 'https://app.test/' };
  const responses = [{ status: 200 }, { status: 503 }];
  const ok = wrapFetch(async () => responses.shift(), { telemetry: instance, monitoredHosts: ['app.test'] });

  await ok('https://app.test/api/x?secret=1');
  assert.equal(sent.length, 0);
  await ok('https://app.test/api/x?secret=1');
  assert.equal(sent[0].message.formatted, 'http_server_error');
  assert.equal(sent[0].tags.status, '503');
  assert.ok(!JSON.stringify(sent[0]).includes('secret'));

  const failing = wrapFetch(async () => { throw new TypeError('Failed to fetch'); }, { telemetry: instance, monitoredHosts: ['app.test'] });
  await assert.rejects(() => failing('https://app.test/api/y'), TypeError);
  assert.equal(sent[1].message.formatted, 'network_failure');

  const thirdParty = wrapFetch(async () => ({ status: 500 }), { telemetry: instance, monitoredHosts: ['app.test'] });
  await thirdParty('https://other.test/z');
  assert.equal(sent.length, 2);
});

test('envelope targets the project endpoint', () => {
  const dsn = 'https://key@glitch.test/1';
  assert.equal(envelopeUrl(dsn), 'https://glitch.test/api/1/envelope/?sentry_key=key&sentry_version=7');
  const lines = buildEnvelope({ event_id: 'abc', message: { formatted: 'x' } }, dsn, '2026-01-01T00:00:00.000Z').split('\n');
  assert.equal(lines.length, 3);
  assert.equal(JSON.parse(lines[1]).type, 'event');
  assert.equal(envelopeUrl('garbage'), null);
});

test('diagnostics switch defaults to on, persists and notifies; install id is stable', () => {
  assert.equal(diagnostics.isDiagnosticsEnabled(), true);
  const seen = [];
  const unsubscribe = diagnostics.subscribeDiagnostics((v) => seen.push(v));
  diagnostics.setDiagnosticsEnabled(false);
  assert.equal(diagnostics.isDiagnosticsEnabled(), false);
  diagnostics.setDiagnosticsEnabled(true);
  unsubscribe();
  assert.deepEqual(seen, [false, true]);

  const id = diagnostics.getInstallId();
  assert.ok(id.length > 8);
  assert.equal(diagnostics.getInstallId(), id);
});

test('breadcrumbs, events and errors are batched as scrubbed log items', async () => {
  const { createTelemetry, buildLogEnvelope } = await import('../src/telemetry/telemetry.js');
  const batches = [];
  const t = createTelemetry({ send: () => {}, sendLogs: (items) => batches.push(items), release: 'r', environment: 'e' });
  t.breadcrumb('navigation', 'push Home https://x.com/a.mp4?wsSecret=abc', { tmdbId: 5 });
  t.event('boom', 'warning', { host: 'h' });
  t.error(new Error('bad'));
  assert.equal(batches.length, 0);
  t.flush();
  assert.equal(batches.length, 1);
  const [nav, ev, err] = batches[0];
  assert.equal(nav.level, 'info');
  assert.ok(!nav.body.includes('wsSecret'));
  assert.equal(nav.attributes.tmdbId.type, 'integer');
  assert.equal(ev.level, 'warn');
  assert.equal(err.level, 'error');
  const lines = buildLogEnvelope(batches[0], 'https://k@h/1').split('\n');
  assert.equal(JSON.parse(lines[1]).type, 'log');
  assert.equal(JSON.parse(lines[1]).item_count, 3);
});

test('nothing is logged while disabled', async () => {
  const { createTelemetry } = await import('../src/telemetry/telemetry.js');
  const batches = [];
  const t = createTelemetry({ send: () => {}, sendLogs: (i) => batches.push(i), isEnabled: () => false });
  t.breadcrumb('a', 'b');
  t.flush();
  assert.equal(batches.length, 0);
});
