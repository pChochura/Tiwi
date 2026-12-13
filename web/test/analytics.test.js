import test from 'node:test';
import assert from 'node:assert/strict';

const { createAnalytics, routeToUrl } = await import('../src/telemetry/analytics.js');
const { nextPlayMilestone } = await import('../src/telemetry/analyticsEvents.js');
const { createThrottle } = await import('../src/telemetry/telemetry.js');

const tick = () => new Promise((r) => setImmediate(r));

function setup({ enabled = true, response = null, throttle } = {}) {
  const sent = [];
  const analytics = createAnalytics({
    send: async (body, cacheToken) => {
      sent.push({ body, cacheToken });
      return response;
    },
    websiteId: 'site-1',
    hostname: 'tiwi.test',
    installId: () => 'install-1',
    isEnabled: () => enabled,
    language: 'pl-PL',
    screen: '1920x1080',
    ...(throttle ? { throttle } : {}),
  });
  return { analytics, sent };
}

test('screen sends a page view with the route name only', () => {
  const { analytics, sent } = setup();
  analytics.screen('watchHistory');
  assert.equal(sent.length, 1);
  const p = sent[0].body.payload;
  assert.equal(sent[0].body.type, 'event');
  assert.equal(p.url, '/watch-history');
  assert.equal(p.title, 'watchHistory');
  assert.equal(p.name, undefined);
  assert.equal(p.id, 'install-1');
  assert.equal(p.website, 'site-1');
  assert.equal(p.hostname, 'tiwi.test');
});

test('track attributes the event to the last screen and keeps typed data', () => {
  const { analytics, sent } = setup();
  analytics.screen('home');
  analytics.track('row_generated', { scope: 'home', index: 3, mixed: true, skip: null });
  const p = sent[1].body.payload;
  assert.equal(p.name, 'row_generated');
  assert.equal(p.url, '/home');
  assert.deepEqual(p.data, { scope: 'home', index: 3, mixed: true });
});

test('values are url-scrubbed and names cut to the Umami limit', () => {
  const { analytics, sent } = setup();
  analytics.track('x'.repeat(80), { host: 'https://cdn.test/a.m3u8?token=secret' });
  assert.equal(sent[0].body.payload.name.length, 50);
  assert.equal(sent[0].body.payload.data.host, 'https://cdn.test/a.m3u8');
});

test('the session cache token from a response is sent with the next event', async () => {
  const { analytics, sent } = setup({ response: { cache: 'tok-1' } });
  analytics.track('app_open');
  await tick();
  analytics.track('app_foreground');
  assert.equal(sent[0].cacheToken, null);
  assert.equal(sent[1].cacheToken, 'tok-1');
});

test('nothing is sent while diagnostics are off', () => {
  const { analytics, sent } = setup({ enabled: false });
  analytics.screen('home');
  analytics.track('app_open');
  assert.equal(sent.length, 0);
});

test('the throttle caps a runaway loop', () => {
  const { analytics, sent } = setup({ throttle: createThrottle({ max: 2, now: () => 0 }) });
  for (let i = 0; i < 5; i += 1) analytics.track('loop');
  assert.equal(sent.length, 2);
});

test('a failing send never throws', async () => {
  const analytics = createAnalytics({ send: () => Promise.reject(new Error('offline')), installId: 'x' });
  analytics.track('app_open');
  await tick();
});

test('routeToUrl and nextPlayMilestone', () => {
  assert.equal(routeToUrl('details'), '/details');
  assert.equal(routeToUrl('tvShows'), '/tv-shows');
  assert.equal(routeToUrl(''), '/unknown');
  assert.equal(nextPlayMilestone(10, 0), null);
  assert.equal(nextPlayMilestone(30, 0), 25);
  assert.equal(nextPlayMilestone(80, 25), 75);
  assert.equal(nextPlayMilestone(100, 90), null);
});
