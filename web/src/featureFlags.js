// Feature flags switched on from the address bar, for trying out unfinished features in production:
//   ?ff=enableOfflineMode            turns a flag on (remembered on this device)
//   ?ff=disableOfflineMode           turns it off again
//   ?ff=enableA,disableB             several at once
// Flags live in localStorage so they survive reloads and the installed app, which opens without
// the query string.

export const FeatureFlag = Object.freeze({
  OFFLINE_MODE: 'offlineMode',
});

const KNOWN_FLAGS = new Set(Object.values(FeatureFlag));
const STORAGE_KEY = 'tiwi_feature_flags';

function lowerFirst(s) {
  return s ? s.charAt(0).toLowerCase() + s.slice(1) : s;
}

/** Applies `ff` query values to the stored flags; unknown names are ignored. */
export function applyFlagParams(current, search) {
  const next = { ...current };
  let params;
  try {
    params = new URLSearchParams(search || '');
  } catch {
    return next;
  }
  for (const raw of params.getAll('ff')) {
    for (const token of raw.split(',').map((s) => s.trim()).filter(Boolean)) {
      const m = /^(enable|disable)(.+)$/i.exec(token);
      if (!m) continue;
      const name = lowerFirst(m[2]);
      if (!KNOWN_FLAGS.has(name)) continue;
      next[name] = m[1].toLowerCase() === 'enable';
    }
  }
  return next;
}

function readStored() {
  try {
    const raw = typeof localStorage !== 'undefined' ? localStorage.getItem(STORAGE_KEY) : null;
    const parsed = raw ? JSON.parse(raw) : {};
    return parsed && typeof parsed === 'object' ? parsed : {};
  } catch {
    return {};
  }
}

function writeStored(flags) {
  try {
    if (typeof localStorage !== 'undefined') localStorage.setItem(STORAGE_KEY, JSON.stringify(flags));
  } catch {
    // flags then last for this page load only
  }
}

let flags = null;

/**
 * The app routes with the hash, so `?ff=` may end up after it (`/#home?ff=enableOfflineMode`);
 * both places count.
 */
export function flagSearchOf(location) {
  const parts = [];
  if (location.search) parts.push(location.search.replace(/^\?/, ''));
  const hash = String(location.hash || '');
  const q = hash.indexOf('?');
  if (q !== -1) parts.push(hash.slice(q + 1));
  return parts.length ? `?${parts.join('&')}` : '';
}

function load() {
  if (flags) return flags;
  const stored = readStored();
  flags = applyFlagParams(stored, typeof window !== 'undefined' && window.location ? flagSearchOf(window.location) : '');
  if (JSON.stringify(flags) !== JSON.stringify(stored)) writeStored(flags);
  return flags;
}

export function isFeatureEnabled(name) {
  return load()[name] === true;
}

export function setFeatureEnabled(name, enabled) {
  flags = { ...load(), [name]: Boolean(enabled) };
  writeStored(flags);
}

/** Offline mode: downloads, the offline shell and cached data for browsing without a connection. */
export function isOfflineModeEnabled() {
  return isFeatureEnabled(FeatureFlag.OFFLINE_MODE);
}
