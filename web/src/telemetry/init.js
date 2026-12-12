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

// Public ingest key of the shared GlitchTip project (same one the Android app uses); web events are
// told apart by the `platform=web` tag.
const DEFAULT_DSN =
  'https://45df68d3b6da409a8383b152bc750de5@pipistrelus-glitchtip-a927ea-89-168-108-145.sslip.io/1';

export const APP_VERSION = '2.109';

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

export function initTelemetry({ dsn = import.meta.env?.VITE_GLITCHTIP_DSN || DEFAULT_DSN } = {}) {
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
    telemetry.breadcrumb('lifecycle', document.visibilityState === 'visible' ? 'foreground' : 'background');
    if (document.visibilityState === 'hidden') telemetry.flush();
  });
  telemetry.breadcrumb('lifecycle', 'app_start', { version: APP_VERSION });
  return telemetry;
}

export { setDiagnosticsEnabled, isDiagnosticsEnabled, describeNavigation, telemetry };
