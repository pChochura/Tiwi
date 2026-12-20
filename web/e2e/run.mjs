#!/usr/bin/env node
// End-to-end playback checks in a real Chrome (playwright-core with the installed Google Chrome).
// The app runs on the Vite dev server; every backend and third-party call is mocked here, and the
// media are small generated fixtures in e2e/fixtures, so no provider or account is involved.
//
//   npm run test:e2e              all scenarios
//   npm run test:e2e -- offline   scenarios whose name contains "offline"
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createServer } from 'vite';
import { chromium } from 'playwright-core';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const FIXTURES = path.join(ROOT, 'e2e', 'fixtures');
const SUBS_PL = fs.readFileSync(path.join(FIXTURES, 'subs.pl.srt'), 'utf8');
const filter = process.argv[2] || '';

const tmdbMovie = (id) => ({
  id,
  title: `E2E Film ${id}`,
  original_title: `E2E Film ${id}`,
  overview: 'Fixture movie used by the playback tests.',
  release_date: '2020-01-01',
  vote_average: 7.1,
  vote_count: 10,
  original_language: 'fr',
  production_countries: [{ name: 'France', iso_3166_1: 'FR' }],
  genres: [{ id: 18, name: 'Drama' }],
  runtime: null,
  poster_path: null,
  backdrop_path: null,
  credits: { cast: [], crew: [] },
  recommendations: { results: [], total_pages: 1 },
  similar: { results: [] },
  videos: { results: [] },
  images: { logos: [] },
  release_dates: { results: [] },
  keywords: { keywords: [] },
  external_ids: {},
});

const FIXTURE_TYPES = { '.mp4': 'video/mp4', '.ts': 'video/mp2t', '.m3u8': 'application/vnd.apple.mpegurl', '.srt': 'text/plain' };

// Fixtures are served here rather than by Vite, which would try to compile `.ts` segments
async function serveFixture(route, url) {
  const file = path.join(FIXTURES, decodeURIComponent(url.pathname.slice('/e2e/fixtures/'.length)));
  if (!file.startsWith(FIXTURES) || !fs.existsSync(file)) return route.fulfill({ status: 404, body: 'missing' });
  const body = fs.readFileSync(file);
  const headers = {
    'Content-Type': FIXTURE_TYPES[path.extname(file)] || 'application/octet-stream',
    'Accept-Ranges': 'bytes',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Expose-Headers': 'Content-Range, Content-Length, Accept-Ranges',
  };
  const range = /^bytes=(\d+)-(\d*)$/.exec(route.request().headers().range || '');
  if (range) {
    const start = Number(range[1]);
    const end = range[2] ? Math.min(Number(range[2]), body.length - 1) : body.length - 1;
    return route.fulfill({
      status: 206,
      headers: { ...headers, 'Content-Range': `bytes ${start}-${end}/${body.length}` },
      body: body.subarray(start, end + 1),
    });
  }
  return route.fulfill({ status: 200, headers, body });
}

async function installMocks(context, base, scenario) {
  await context.route('**/*', async (route) => {
    const url = new URL(route.request().url());
    const json = (body, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });

    if (url.origin !== base) {
      if (url.hostname === 'api.themoviedb.org') {
        const m = /\/3\/movie\/(\d+)$/.exec(url.pathname);
        return m ? json(tmdbMovie(Number(m[1]))) : json({ results: [], genres: [], total_pages: 1 });
      }
      return route.abort();
    }
    if (url.pathname === '/env.js') {
      return route.fulfill({
        status: 200,
        contentType: 'application/javascript',
        body: 'window.__ENV__={"VITE_TMDB_API_KEY":"e2e","VITE_STREAM_API_CONFIGURED":"true"};window.__INITIAL_SESSION__=null;',
      });
    }
    if (url.pathname.startsWith('/api/stream')) {
      if (url.searchParams.get('health')) return json({ ok: true });
      return json({ streams: scenario.streams || [] });
    }
    if (url.pathname.startsWith('/api/subtitles')) {
      if (url.searchParams.get('action') === 'fetch') {
        const target = url.searchParams.get('url') || '';
        return target.includes('subs.pl.srt') ? json({ text: SUBS_PL }) : json({ error: 'not found' }, 404);
      }
      return json({ data: [] }, 404);
    }
    if (url.pathname.startsWith('/api/')) return json({ error: 'mocked' }, 404);
    if (url.pathname.startsWith('/e2e/fixtures/')) return serveFixture(route, url);
    return route.fallback();
  });
}

async function waitFor(page, fn, arg, { timeout = 25_000, message } = {}) {
  try {
    await page.waitForFunction(fn, arg, { timeout, polling: 250 });
  } catch {
    throw new Error(message || 'timed out');
  }
}

// The app reads its route from the hash once at start, so a hash-only change needs a real reload
async function openFresh(page, url) {
  await page.goto(url);
  await page.reload();
}

const videoTime = (page) => page.evaluate(() => document.querySelector('video')?.currentTime ?? -1);

async function expectPlays(page, minSeconds = 2) {
  await waitFor(page, (min) => (document.querySelector('video')?.currentTime ?? 0) > min, minSeconds, {
    message: `video did not reach ${minSeconds}s (at ${await videoTime(page)})`,
  });
}

async function expectSubtitle(page) {
  await waitFor(page, () => /Linia testowa/.test(document.querySelector('.player-subtitle-cue')?.textContent || ''), null, {
    message: 'no subtitle cue shown',
  });
}

async function downloadFixture(page, { url, title, source }) {
  await page.evaluate(
    async ({ url, title, source }) => {
      const { startDownload } = await import('/src/offline/downloads.js');
      await startDownload({ url, title, source, options: { subtitles: true } });
    },
    { url, title, source },
  );
  // Polled from here: waitForFunction would treat an async predicate's Promise as truthy
  const deadline = Date.now() + 40_000;
  let last = null;
  while (Date.now() < deadline) {
    last = await page.evaluate(async (id) => {
      const { downloadsStore } = await import('/src/offline/downloadsStore.js');
      const rec = downloadsStore.getRecord(id);
      return rec ? { status: rec.status, subtitles: rec.progress?.subtitles, code: rec.error?.code } : null;
    }, url);
    if (last?.status === 'failed' || last?.status === 'needs_source') throw new Error(`download ${last.status}: ${last.code}`);
    if (last?.status === 'completed' && last.subtitles > 0) return;
    await page.waitForTimeout(250);
  }
  throw new Error(`download of ${url} did not complete (${JSON.stringify(last)})`);
}

const scenarios = (base) => {
  const fixture = (p) => `${base}/e2e/fixtures/${p}`;
  // Raw stream API shape (lang) for online, saved source shape (language) for downloads
  const subtitles = [{ url: fixture('subs.pl.srt'), lang: 'pl', label: 'Polski' }];
  const savedSubtitles = [{ url: fixture('subs.pl.srt'), language: 'pl', label: 'Polski' }];
  return [
    {
      name: 'online HLS fails over from a broken source and shows subtitles',
      streams: [
        { provider: 'Broken', name: 'Broken', title: 'broken', url: fixture('missing.m3u8'), quality: '1080p' },
        { provider: 'Good', name: 'Good', title: 'good', url: fixture('hls/master.m3u8'), quality: '720p', subtitles },
      ],
      async run(page) {
        await page.goto(`${base}/#player/movie_801`);
        await expectPlays(page, 2);
        await expectSubtitle(page);
      },
    },
    {
      name: 'online MP4 plays and seeks',
      streams: [{ provider: 'Mp4', name: 'Mp4', title: 'mp4', url: fixture('movie.mp4'), quality: '720p' }],
      async run(page) {
        await page.goto(`${base}/#player/movie_802`);
        await expectPlays(page, 1);
        await page.evaluate(() => { document.querySelector('video').currentTime = 5; });
        await expectPlays(page, 5.5);
      },
    },
    {
      name: 'offline HLS download plays with saved subtitles',
      async run(page) {
        await page.goto(`${base}/#home`);
        await downloadFixture(page, {
          url: 'movie_901',
          title: 'E2E HLS',
          source: { url: fixture('hls/master.m3u8'), directOnly: true, serverName: 'Fixture', quality: '720p', subtitles: savedSubtitles },
        });
        await openFresh(page, `${base}/#offline/movie_901`);
        await expectPlays(page, 2);
        await expectSubtitle(page);
      },
    },
    {
      name: 'offline MP4 download plays and seeks',
      async run(page) {
        await page.goto(`${base}/#home`);
        await downloadFixture(page, {
          url: 'movie_902',
          title: 'E2E MP4',
          source: { url: fixture('movie.mp4'), directOnly: true, serverName: 'Fixture', quality: '720p', subtitles: savedSubtitles },
        });
        await openFresh(page, `${base}/#offline/movie_902`);
        await expectPlays(page, 1);
        await page.evaluate(() => { document.querySelector('video').currentTime = 5; });
        await expectPlays(page, 5.5);
      },
    },
  ];
};

async function main() {
  const server = await createServer({
    root: ROOT,
    logLevel: 'error',
    server: { port: 0, host: '127.0.0.1' },
    plugins: [
      {
        // Requests that bypass the page mocks (for example from workers) still get raw fixtures
        name: 'e2e-fixtures',
        configureServer(dev) {
          dev.middlewares.use('/e2e/fixtures', (req, res) => {
            const rel = decodeURIComponent((req.url || '/').split('?')[0]).replace(/^\/+/, '');
            const file = path.join(FIXTURES, rel);
            if (!file.startsWith(FIXTURES) || !fs.existsSync(file)) {
              res.statusCode = 404;
              res.end('missing');
              return;
            }
            const body = fs.readFileSync(file);
            res.setHeader('Content-Type', FIXTURE_TYPES[path.extname(file)] || 'application/octet-stream');
            res.setHeader('Accept-Ranges', 'bytes');
            const range = /^bytes=(\d+)-(\d*)$/.exec(req.headers.range || '');
            if (range) {
              const start = Number(range[1]);
              const end = range[2] ? Math.min(Number(range[2]), body.length - 1) : body.length - 1;
              res.statusCode = 206;
              res.setHeader('Content-Range', `bytes ${start}-${end}/${body.length}`);
              res.end(body.subarray(start, end + 1));
              return;
            }
            res.end(body);
          });
        },
      },
    ],
  });
  await server.listen();
  const { port } = server.httpServer.address();
  const base = `http://127.0.0.1:${port}`;
  const browser = await chromium.launch({
    channel: 'chrome',
    headless: true,
    args: ['--autoplay-policy=no-user-gesture-required'],
  });
  let failed = 0;
  try {
    for (const scenario of scenarios(base).filter((s) => s.name.includes(filter))) {
      const context = await browser.newContext({ viewport: { width: 1280, height: 720 } });
      await installMocks(context, base, scenario);
      const page = await context.newPage();
      const errors = [];
      page.on('pageerror', (e) => errors.push(e.message));
      if (process.env.E2E_DEBUG) page.on('console', (m) => /error|warn/.test(m.type()) && console.log('  [console]', m.text().slice(0, 200)));
      const started = Date.now();
      try {
        await scenario.run(page);
        console.log(`✔ ${scenario.name} (${Date.now() - started} ms)`);
      } catch (error) {
        failed += 1;
        console.log(`✖ ${scenario.name}: ${error.message}`);
        if (process.env.E2E_DEBUG) {
          console.log(`  page: ${await page.evaluate(() => location.hash).catch(() => '')} ${(await page.evaluate(() => document.body.innerText).catch(() => '')).slice(0, 200)}`);
          await page.screenshot({ path: `/tmp/e2e-${scenario.name.replace(/\W+/g, '_')}.png` }).catch(() => {});
        }
        if (errors.length) console.log(`  page errors: ${errors.slice(0, 3).join(' | ')}`);
      }
      await context.close();
    }
  } finally {
    await browser.close();
    await server.close();
  }
  if (failed) {
    console.log(`${failed} scenario(s) failed`);
    process.exit(1);
  }
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
