// Usage analytics for Umami (`/api/send`). Mirrors Android's `Analytics` facade: `screen(route)` and
// `track(name, data)`. Separate from telemetry.js (diagnostics), behind the same "Send diagnostics" switch.
// No Umami tracker script: routes are app state, not URLs, and a few lines of fetch keep the bundle small.
//
// Rules for callers: names come from analyticsEvents.js; data holds enums, counts and opaque ids only, never
// titles, search text, URLs, account names or e-mail addresses.
import { createThrottle, scrubUrls } from './telemetry.js';

const MAX_NAME_LENGTH = 50; // Umami's limit
const MAX_VALUE_LENGTH = 200;

/** `details` -> `/details`, `watchHistory` -> `/watch-history`. Route arguments never reach the URL. */
export function routeToUrl(route) {
  const slug = String(route || '')
    .replace(/([a-z0-9])([A-Z])/g, '$1-$2')
    .toLowerCase()
    .replace(/[^a-z0-9-]+/g, '-')
    .replace(/^-+|-+$/g, '');
  return `/${slug || 'unknown'}`;
}

function cleanData(data) {
  const out = {};
  for (const [k, v] of Object.entries(data || {})) {
    if (v === null || v === undefined) continue;
    if (typeof v === 'number' || typeof v === 'boolean') out[k] = v;
    else out[k] = scrubUrls(String(v)).slice(0, MAX_VALUE_LENGTH);
  }
  return out;
}

/**
 * `send(body, cacheToken)` posts one JSON body and resolves to the response JSON (or null). Nothing is
 * sent while `isEnabled()` is false. The throttle caps a runaway loop, not normal use.
 */
export function createAnalytics({
  send,
  websiteId,
  hostname,
  installId,
  isEnabled = () => true,
  language = 'en',
  screen = '',
  throttle = createThrottle({ max: 60 }),
} = {}) {
  let currentUrl = '/';
  let cacheToken = null;

  function post(payload) {
    const body = {
      type: 'event',
      payload: {
        website: websiteId,
        hostname,
        language,
        screen,
        id: typeof installId === 'function' ? installId() : installId,
        ...payload,
      },
    };
    Promise.resolve(send(body, cacheToken))
      .then((res) => {
        if (res && typeof res.cache === 'string') cacheToken = res.cache;
      })
      .catch(() => {});
  }

  return {
    screen(route) {
      const url = routeToUrl(route);
      currentUrl = url;
      if (!isEnabled() || !throttle.allow(`screen:${url}`)) return;
      post({ url, title: String(route) });
    },

    track(name, data = {}) {
      if (!isEnabled() || !throttle.allow(`event:${name}`)) return;
      const values = cleanData(data);
      post({
        url: currentUrl,
        name: String(name).slice(0, MAX_NAME_LENGTH),
        ...(Object.keys(values).length ? { data: values } : {}),
      });
    },

    get cacheToken() {
      return cacheToken;
    },
  };
}

// ---- singleton wiring -------------------------------------------------------------------------

const NOOP = { screen() {}, track() {} };
let current = NOOP;

/** Stable handle: safe to import anywhere, delegates to the instance created by `initAnalytics`. */
export const analytics = {
  screen: (...a) => current.screen(...a),
  track: (...a) => current.track(...a),
};

export function setAnalyticsInstance(instance) {
  current = instance || NOOP;
}
