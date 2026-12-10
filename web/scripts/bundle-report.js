#!/usr/bin/env node
// Prints raw / gzip / brotli size of every asset in dist/ and the initial-load set
// (everything referenced from dist/index.html: scripts, modulepreloads, stylesheets).
// Usage: node scripts/bundle-report.js [distDir]   (run `npx vite build` first)
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const dist = path.resolve(process.argv[2] || path.join(root, 'dist'));
if (!fs.existsSync(path.join(dist, 'index.html'))) {
  console.error(`No index.html in ${dist}. Run "npx vite build" first.`);
  process.exit(1);
}

const walk = (dir) => fs.readdirSync(dir, { withFileTypes: true }).flatMap((e) => {
  const p = path.join(dir, e.name);
  return e.isDirectory() ? walk(p) : [p];
});

const sizes = (file) => {
  const buf = fs.readFileSync(file);
  return {
    raw: buf.length,
    gzip: zlib.gzipSync(buf, { level: 9 }).length,
    br: zlib.brotliCompressSync(buf, {
      params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 11 },
    }).length,
  };
};

const kb = (n) => (n / 1024).toFixed(1).padStart(9);
const row = (name, s) => `${name.padEnd(48)}${kb(s.raw)}${kb(s.gzip)}${kb(s.br)}`;
const header = `${'asset'.padEnd(48)}${'raw KB'.padStart(9)}${'gzip KB'.padStart(9)}${'br KB'.padStart(9)}`;
const sum = (list) => list.reduce((a, s) => ({
  raw: a.raw + s.raw, gzip: a.gzip + s.gzip, br: a.br + s.br,
}), { raw: 0, gzip: 0, br: 0 });

const files = walk(dist).map((f) => ({ rel: path.relative(dist, f).split(path.sep).join('/'), ...sizes(f) }));
files.sort((a, b) => b.raw - a.raw);

console.log('All assets');
console.log(header);
files.forEach((f) => console.log(row(f.rel, f)));
console.log(row('TOTAL', sum(files)));

const html = fs.readFileSync(path.join(dist, 'index.html'), 'utf8');
const refs = new Set();
for (const m of html.matchAll(/<(?:script|link)\b[^>]*?(?:src|href)=["']([^"']+)["'][^>]*>/g)) {
  const url = m[1];
  if (/^(https?:)?\/\//.test(url)) continue;
  if (/rel=["'](?:icon|manifest|apple-touch-icon|canonical)/.test(m[0])) continue;
  refs.add(url.split(/[?#]/)[0].replace(/^\//, ''));
}
const byRel = new Map(files.map((f) => [f.rel, f]));
const initial = [...refs].map((r) => byRel.get(r)).filter(Boolean);
const ext = (f, e) => f.rel.endsWith(e);

console.log('\nInitial load (referenced from index.html)');
console.log(header);
initial.forEach((f) => console.log(row(f.rel, f)));
console.log(row('TOTAL initial', sum(initial)));
console.log(row('  JS', sum(initial.filter((f) => ext(f, '.js')))));
console.log(row('  CSS', sum(initial.filter((f) => ext(f, '.css')))));
const missing = [...refs].filter((r) => !byRel.has(r));
if (missing.length) console.log(`\nReferenced but not in dist: ${missing.join(', ')}`);
