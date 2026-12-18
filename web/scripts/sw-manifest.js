// Lists the built files the service worker precaches and derives a version from their names.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const SKIPPED_EXTENSIONS = new Set(['.br', '.gz', '.map']);
const SKIPPED_FILES = new Set(['/sw.js', '/index.html']);

function* walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) yield* walk(full);
    else if (entry.isFile()) yield full;
  }
}

/** index.html is user specific (the server injects the session), so the worker fetches it itself. */
export function collectPrecacheManifest(distDir) {
  const paths = [];
  for (const file of walk(distDir)) {
    if (SKIPPED_EXTENSIONS.has(path.extname(file).toLowerCase())) continue;
    const urlPath = `/${path.relative(distDir, file).split(path.sep).join('/')}`;
    if (SKIPPED_FILES.has(urlPath)) continue;
    paths.push(urlPath);
  }
  return paths.sort();
}

export function manifestVersion(manifest, extra = '') {
  const hash = crypto.createHash('sha1');
  for (const p of manifest) hash.update(p);
  hash.update(extra);
  return hash.digest('hex').slice(0, 12);
}
