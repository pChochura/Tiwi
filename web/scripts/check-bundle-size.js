#!/usr/bin/env node
// Fails when the JS/CSS needed before first paint (entry + modulepreloaded chunks)
// exceeds the gzip budget. Run after `vite build`.
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

// Baseline (before code splitting): index.js 362.87 kB + index.css 9.00 kB gzip = ~372 kB.
// Budget is ~60% of that baseline.
export const BUDGET_GZIP_BYTES = 220 * 1024;

export function extractInitialAssets(html) {
  const assets = new Set();
  const tagRe = /<(script|link)\b[^>]*>/gi;
  for (const [tag] of html.matchAll(tagRe)) {
    const isScript = /^<script/i.test(tag) && /type=["']module["']/i.test(tag);
    const isPreload = /rel=["']modulepreload["']/i.test(tag);
    const isStyle = /rel=["']stylesheet["']/i.test(tag);
    if (!isScript && !isPreload && !isStyle) continue;
    const m = tag.match(/\b(?:src|href)=["']([^"']+)["']/i);
    if (m && /\.(js|css)(\?|$)/i.test(m[1]) && !/^https?:\/\//i.test(m[1])) {
      assets.add(m[1].split('?')[0]);
    }
  }
  return [...assets];
}

export function measureAssets(distDir, assets) {
  return assets.map((asset) => {
    const buf = fs.readFileSync(path.join(distDir, asset.replace(/^\//, '')));
    return { asset, raw: buf.length, gzip: zlib.gzipSync(buf, { level: 9 }).length };
  });
}

export function checkBundleSize(distDir, budget = BUDGET_GZIP_BYTES) {
  const html = fs.readFileSync(path.join(distDir, 'index.html'), 'utf8');
  const files = measureAssets(distDir, extractInitialAssets(html));
  const raw = files.reduce((n, f) => n + f.raw, 0);
  const gzip = files.reduce((n, f) => n + f.gzip, 0);
  return { files, raw, gzip, budget, ok: gzip <= budget };
}

const kb = (n) => `${(n / 1024).toFixed(2)} kB`;

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const distDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../dist');
  if (!fs.existsSync(path.join(distDir, 'index.html'))) {
    console.error('dist/index.html not found. Run `npm run build` first.');
    process.exit(2);
  }
  const result = checkBundleSize(distDir);
  for (const f of result.files) console.log(`${f.asset.padEnd(48)} raw ${kb(f.raw).padStart(10)}  gzip ${kb(f.gzip).padStart(10)}`);
  console.log(`initial total: raw ${kb(result.raw)}, gzip ${kb(result.gzip)} (budget ${kb(result.budget)} gzip)`);
  if (!result.ok) {
    console.error('Bundle size budget exceeded.');
    process.exit(1);
  }
}
