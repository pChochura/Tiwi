// Seeded randomness shared by the row recipes and the row generator.
// One seed per app launch keeps rows stable while the user moves between tabs,
// and a new launch (or an explicit reset) produces a different set of rows.

export function mulberry32(seed) {
  let a = seed >>> 0;
  return function next() {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export function hashString(value) {
  let h = 2166136261;
  const str = String(value);
  for (let i = 0; i < str.length; i += 1) {
    h ^= str.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return h >>> 0;
}

let sessionSeed = null;

export function getSessionSeed() {
  if (sessionSeed === null) {
    sessionSeed = Math.floor(Math.random() * 4294967296) >>> 0;
  }
  return sessionSeed;
}

export function resetSessionSeed() {
  sessionSeed = null;
  return getSessionSeed();
}

export function setSessionSeedForTesting(seed) {
  sessionSeed = seed === null ? null : seed >>> 0;
}

export function createRng(seed, ...salt) {
  return mulberry32((seed ^ hashString(salt.join('|'))) >>> 0);
}

export function randomInt(rng, min, max) {
  return min + Math.floor(rng() * (max - min + 1));
}

export function randomPage(rng, maxPage) {
  return randomInt(rng, 1, Math.max(1, maxPage));
}

export function pickOne(list, rng) {
  if (!list || list.length === 0) return null;
  return list[Math.floor(rng() * list.length)];
}

export function seededShuffle(list, rng) {
  const out = [...list];
  for (let i = out.length - 1; i > 0; i -= 1) {
    const j = Math.floor(rng() * (i + 1));
    [out[i], out[j]] = [out[j], out[i]];
  }
  return out;
}
