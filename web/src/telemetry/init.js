import {
  createTelemetry,
  buildEnvelope,
  buildLogEnvelope,
  envelopeUrl,
  setTelemetryInstance,
  telemetry,
  wrapFetch,
  describeNavigation,
} from './telemetry.js';
import { getInstallId, isDiagnosticsEnabled, setDiagnosticsEnabled } from './diagnostics.js';
import { analytics, createAnalytics, setAnalyticsInstance } from './analytics.js';
import { AnalyticsEvent } from './analyticsEvents.js';

// Public ingest key of the shared Rustrak project (same one the Android app uses); web events are
// told apart by the `platform=web` tag.
const DEFAULT_DSN =
  'https://435ef0ec1e15456fafbc75827cc81c26@pipistrelus-rustrak-586a4e-89-168-108-145.sslip.io/2';
// Umami: the shared `tiwi` website; web sessions are told apart by hostname.
const DEFAULT_UMAMI_URL = 'https://pipistrelus-umami-8dfcbf-89-168-108-145.sslip.io';
const DEFAULT_UMAMI_WEBSITE_ID = 'a3e55689-3868-4a30-97ee-95edbefa486f';

export const APP_VERSION = '2.110';

let started = false;

function sendEvent(dsn, event) {
  const url = envelopeUrl(dsn);
  if (!url || typeof fetch !== 'function') return;
  const body = buildEnvelope(event, dsn);
  try {
    // text/plain keeps this a "simple" CORS request (no preflight). Failures are ignored on purpose.
    originalFetch(url, { method: 'POST', body, keepalive: true, mode: 'cors', headers: { 'Content-Type': 'text/plain;charset=UTF-8' } }).catch(() => {});
  } catch {
    // never let diagnostics break the app
  }
}

function sendLogs(dsn, items) {
  const url = envelopeUrl(dsn);
  if (!url || typeof fetch !== 'function') return;
  try {
    originalFetch(url, { method: 'POST', body: buildLogEnvelope(items, dsn), keepalive: true, mode: 'cors', headers: { 'Content-Type': 'text/plain;charset=UTF-8' } }).catch(() => {});
  } catch {
    // never let diagnostics break the app
  }
}

let originalFetch = (...a) => globalThis.fetch(...a);

async function sendAnalytics(baseUrl, body, cacheToken) {
  if (typeof fetch !== 'function') return null;
  try {
    const headers = { 'Content-Type': 'application/json' };
    if (cacheToken) headers['x-umami-cache'] = cacheToken;
    const res = await originalFetch(`${baseUrl.replace(/\/+$/, '')}/api/send`, {
      method: 'POST',
      body: JSON.stringify(body),
      keepalive: true,
      mode: 'cors',
      headers,
    });
    return res.ok ? await res.json().catch(() => null) : null;
  } catch {
    return null; // never let analytics break the app
  }
}

function initAnalytics(env) {
  const baseUrl = env.VITE_UMAMI_URL || DEFAULT_UMAMI_URL;
  const websiteId = env.VITE_UMAMI_WEBSITE_ID || DEFAULT_UMAMI_WEBSITE_ID;
  const isProduction = env.MODE === 'production';
  setAnalyticsInstance(
    createAnalytics({
      send: (body, cacheToken) => sendAnalytics(baseUrl, body, cacheToken),
      websiteId,
      // Dev builds land on their own hostname, so Umami can filter them out.
      hostname: isProduction ? window.location.hostname : `${window.location.hostname}.debug`,
      installId: getInstallId,
      isEnabled: isDiagnosticsEnabled,
      language: navigator.language || 'en',
      screen: `${window.screen?.width || 0}x${window.screen?.height || 0}`,
    }),
  );
  analytics.track(AnalyticsEvent.APP_OPEN, {
    form_factor: window.matchMedia?.('(pointer: coarse)').matches ? 'touch' : 'desktop',
    app_version: APP_VERSION,
    debug: !isProduction,
  });
}

export function initTelemetry({
  // VITE_GLITCHTIP_DSN is read for one release so old build configs keep reporting.
  dsn = import.meta.env?.VITE_RUSTRAK_DSN || import.meta.env?.VITE_GLITCHTIP_DSN || DEFAULT_DSN,
} = {}) {
  if (started || typeof window === 'undefined') return telemetry;
  started = true;
  originalFetch = window.fetch.bind(window);

  const instance = createTelemetry({
    send: (event) => sendEvent(dsn, event),
    sendLogs: (items) => sendLogs(dsn, items),
    isEnabled: isDiagnosticsEnabled,
    release: `tiwi-web@${APP_VERSION}`,
    environment: import.meta.env?.MODE === 'production' ? 'release' : 'debug',
    userId: getInstallId(),
    baseTags: {
      platform: 'web',
      locale: navigator.language || 'unknown',
      device_type: window.matchMedia?.('(pointer: coarse)').matches ? 'touch' : 'desktop',
    },
  });
  setTelemetryInstance(instance);

  window.fetch = wrapFetch(originalFetch, {
    telemetry,
    monitoredHosts: [window.location.host],
  });

  window.addEventListener('error', (e) => {
    // Resource load failures (images etc.) have no `error` object: ignore, they are noise.
    if (e.error) telemetry.error(e.error, { source: 'window.onerror' });
  });
  window.addEventListener('unhandledrejection', (e) => {
    telemetry.error(e.reason instanceof Error ? e.reason : new Error(String(e.reason)), { source: 'unhandledrejection' });
  });
  setInterval(() => telemetry.flush(), 5000);
  document.addEventListener('visibilitychange', () => {
    const visible = document.visibilityState === 'visible';
    telemetry.breadcrumb('lifecycle', visible ? 'foreground' : 'background');
    analytics.track(visible ? AnalyticsEvent.APP_FOREGROUND : AnalyticsEvent.APP_BACKGROUND);
    if (!visible) telemetry.flush();
  });
  telemetry.breadcrumb('lifecycle', 'app_start', { version: APP_VERSION });
  initAnalytics(import.meta.env || {});
  return telemetry;
}

export { setDiagnosticsEnabled, isDiagnosticsEnabled, describeNavigation, telemetry, analytics };
