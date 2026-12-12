// Per-device diagnostics switch and install id. Kept out of the synced settings store on purpose, like
// Android's DiagnosticsPreferences.
import { useSyncExternalStore } from 'react';

const ENABLED_KEY = 'tiwi_diagnostics_enabled';
const INSTALL_ID_KEY = 'tiwi_install_id';

function storage() {
  try {
    return globalThis.localStorage || null;
  } catch {
    return null;
  }
}

const listeners = new Set();

export function isDiagnosticsEnabled() {
  const raw = storage()?.getItem(ENABLED_KEY);
  return raw !== 'false';
}

export function setDiagnosticsEnabled(enabled) {
  try {
    storage()?.setItem(ENABLED_KEY, enabled ? 'true' : 'false');
  } catch {
    // storage unavailable: switch only lasts until reload
  }
  listeners.forEach((l) => l(Boolean(enabled)));
}

export function subscribeDiagnostics(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** React hook: re-renders when the switch changes. */
export function useDiagnosticsEnabled() {
  return useSyncExternalStore(subscribeDiagnostics, isDiagnosticsEnabled, () => true);
}

/** Random per-install id. Not derived from the account. */
export function getInstallId() {
  const s = storage();
  let id = s?.getItem(INSTALL_ID_KEY);
  if (!id) {
    id = globalThis.crypto?.randomUUID?.() || `${Date.now().toString(16)}-${Math.random().toString(16).slice(2)}`;
    try {
      s?.setItem(INSTALL_ID_KEY, id);
    } catch {
      // ignore
    }
  }
  return id;
}
