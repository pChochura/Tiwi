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

const trailerId = (id) => `trailer${String(id).padStart(4, '0')}`;

// Popular movies with images, each with a trailer
function tmdbWithTrailers(pathname) {
  const m = /^\/movie\/(\d+)$/.exec(pathname);
  if (m) {
    const id = Number(m[1]);
    return {
      ...tmdbMovie(id),
      runtime: 100,
      poster_path: `/p${id}.jpg`,
      backdrop_path: `/b${id}.jpg`,
      videos: { results: [{ site: 'YouTube', type: 'Trailer', iso_639_1: 'en', key: trailerId(id) }] },
    };
  }
  if (pathname !== '/movie/popular' && pathname !== '/trending/all/day') return null;
  const results = Array.from({ length: 20 }, (_, i) => ({
    ...tmdbMovie(100 + i),
    media_type: 'movie',
    genre_ids: [18],
    vote_count: 1000,
    poster_path: `/p${100 + i}.jpg`,
    backdrop_path: `/b${100 + i}.jpg`,
  }));
  return { page: 1, results, total_pages: 1 };
}

async function installMocks(context, base, scenario) {
  await context.route('**/*', async (route) => {
    const url = new URL(route.request().url());
    const json = (body, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });

    if (url.origin !== base) {
      if (url.hostname === 'api.themoviedb.org') {
        const custom = scenario.tmdb?.(url.pathname.replace(/^\/3/, ''));
        if (custom) return json(custom);
        const m = /\/3\/movie\/(\d+)$/.exec(url.pathname);
        return m ? json(tmdbMovie(Number(m[1]))) : json({ results: [], genres: [], total_pages: 1 });
      }
      if (url.href === 'https://www.youtube.com/iframe_api' && scenario.youtubeApi) {
        return route.fulfill({ status: 200, contentType: 'application/javascript', body: scenario.youtubeApi });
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
    if (url.pathname === '/api/trailer' && scenario.trailer) return json(scenario.trailer(url.searchParams.get('video_id')));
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

/** The part of YouTube's IFrame API the feed uses, "playing" every video but `noembed`. */
const YOUTUBE_API = `
  window.YT = { PlayerState: { ENDED: 0, PLAYING: 1, PAUSED: 2 }, Player: class {
    constructor(host, { videoId, events }) {
      this.frame = document.createElement('iframe');
      host.replaceWith(this.frame);
      Object.assign(this.frame.dataset, { video: videoId, muted: 'true' });
      this.events = events;
      setTimeout(() => (videoId === 'noembed' ? events.onError({ target: this, data: 150 }) : events.onReady({ target: this })));
    }
    getIframe() { return this.frame; }
    isMuted() { return this.frame.dataset.muted === 'true'; }
    mute() { this.frame.dataset.muted = 'true'; }
    unMute() { this.frame.dataset.muted = 'false'; }
    playVideo() { this.events.onStateChange({ target: this, data: 1 }); }
    setPlaybackRate(rate) { this.frame.dataset.rate = rate; }
    pauseVideo() { this.events.onStateChange({ target: this, data: 2 }); }
    destroy() { this.frame.remove(); }
  } };
  window.onYouTubeIframeAPIReady();
`;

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
    {
      name: 'fullscreen trailer plays with sound, pauses and seeks',
      trailer: () => ({ videoUrl: fixture('movie.mp4?picture'), audioUrl: fixture('movie.mp4?sound'), portrait: false }),
      async run(page) {
        await page.goto(`${base}/#player/${encodeURIComponent('https://www.youtube.com/watch?v=trailer0001')}`);
        await expectPlays(page, 1);
        const state = () => page.evaluate(() => {
          const [video, audio] = ['video', 'audio'].map((tag) => document.querySelector(tag));
          return { video: !video.paused, audio: !audio.paused, drift: Math.abs(video.currentTime - audio.currentTime) };
        });
        const expectState = async (playing) => {
          await page.waitForTimeout(400);
          const now = await state();
          if (now.video !== playing || now.audio !== playing || now.drift > 0.4) throw new Error(`playing ${playing}: ${JSON.stringify(now)}`);
        };
        await expectState(true);
        await page.locator('video').click();
        await expectState(false);
        await page.locator('video').click();
        await expectState(true);
        await page.mouse.move(5, 5);
        const track = await page.locator('[role="slider"]').boundingBox();
        await page.mouse.click(track.x + track.width * 0.6, track.y + track.height / 2);
        await expectPlays(page, 4);
        await expectState(true);
      },
    },
    {
      name: 'fullscreen trailer falls back to the YouTube player',
      async run(page) {
        await page.goto(`${base}/#player/${encodeURIComponent('https://www.youtube.com/watch?v=trailer0002')}`);
        await page.waitForSelector('iframe[src*="youtube-nocookie.com/embed/trailer0002"]', { state: 'attached' });
      },
    },
    {
      name: 'discover feed uses the YouTube player when the trailer has no streams',
      viewport: { width: 390, height: 844 },
      tmdb: tmdbWithTrailers,
      // The searched video refuses to be embedded, the listed one plays
      trailer: () => ({ youtubeId: 'noembed', videoUrl: null, audioUrl: null, portrait: true }),
      youtubeApi: YOUTUBE_API,
      async run(page) {
        await page.goto(`${base}/#home`);
        await page.locator('[data-prompt-id="discover"] [data-prompt-default]').click();
        const expectPlayer = (muted) =>
          waitFor(page, (m) => {
            const title = document.querySelector('.discover-slide:not([inert]) h2')?.textContent;
            const players = [...document.querySelectorAll('article.discover-slide:not([inert]) .discover-embed--ready iframe')];
            const [player] = players;
            return players.length === 1 && player.dataset.muted === m && player.dataset.rate === '1' && player.dataset.video.endsWith(/\d+$/.exec(title)[0]);
          }, String(muted), { timeout: 8000, message: `no YouTube player, muted ${muted}` });
        await page.waitForSelector('.discover-embed iframe');
        await page.waitForTimeout(2000);
        if (await page.locator('.discover-embed--ready').count()) throw new Error('shown with the YouTube overlay');
        await expectPlayer(true);
        // The next trailer gets ready behind its poster, silent and slow
        await page.waitForSelector('article.discover-slide[inert] .discover-embed--ready iframe[data-muted="true"][data-rate="0.25"]');
        await page.getByRole('button', { name: /^(Unmute|Włącz dźwięk)$/ }).click();
        await expectPlayer(false);
        await page.evaluate(() => {
          const el = document.querySelector('.discover__scroller');
          el.scrollTo({ top: el.clientHeight });
        });
        await waitFor(page, () => document.querySelector('.discover__scroller').children[1].matches('article:not([inert])'));
        await page.waitForTimeout(300);
        if (!(await page.locator('article.discover-slide:not([inert]) .discover-embed--ready').count())) throw new Error('the next trailer was not ready');
        await expectPlayer(false);
        // A pause shows the overlay, so the poster covers it until some time after the resume
        const tap = page.locator('article.discover-slide:not([inert]) .discover-slide__tap');
        await tap.click({ position: { x: 150, y: 250 } });
        await waitFor(page, () => !document.querySelector('article.discover-slide:not([inert]) .discover-embed--ready'));
        await tap.click({ position: { x: 150, y: 250 } });
        await expectPlayer(false);
      },
    },
    {
      name: 'discover feed opens from Home on a phone and plays the trailer of each page',
      viewport: { width: 390, height: 844 },
      tmdb: tmdbWithTrailers,
      trailer: (id) => ({ videoUrl: fixture(`movie.mp4?${id}`), audioUrl: fixture('movie.mp4?sound'), portrait: true }),
      async run(page) {
        const activeTitle = () => page.locator('.discover-slide:not([inert]) h2').first().textContent();
        const swipeTo = (n) =>
          page.evaluate((i) => {
            const el = document.querySelector('.discover__scroller');
            el.scrollTo({ top: i * el.clientHeight });
          }, n);
        // Only the trailer of the page's title plays, and the sound is with it unless muted
        const expectTrailer = async ({ muted }) => {
          const id = /\d+$/.exec(await activeTitle())[0];
          await waitFor(
            page,
            ({ video, muted: silent }) => {
              const active = document.querySelector('.discover-slide:not([inert]) video');
              const playing = [...document.querySelectorAll('.discover video')].filter((v) => !v.paused);
              const audio = document.querySelector('.discover audio');
              return (
                playing.length === 1 && playing[0] === active && active.src.endsWith(video) && active.currentTime > 0.5 &&
                (silent ? audio.paused : !audio.paused && Math.abs(audio.currentTime - active.currentTime) < 0.4)
              );
            },
            { video: trailerId(id), muted },
            { timeout: 8000 },
          ).catch(async () => {
            const state = await page.evaluate(() => [...document.querySelectorAll('.discover video, .discover audio')].map((v) => [v.src.slice(-14), v.paused, v.currentTime, v.readyState]));
            throw new Error(`trailer of ${id} does not play, muted ${muted} (${JSON.stringify(state)})`);
          });
        };
        const check = (ok, message) => { if (!ok) throw new Error(message); };

        await page.goto(`${base}/#home`);
        const card = page.locator('[data-prompt-id="discover"]');
        await card.waitFor();
        await page.setViewportSize({ width: 1280, height: 720 });
        await card.waitFor({ state: 'detached' });
        await page.setViewportSize({ width: 390, height: 844 });
        await card.locator('[data-prompt-default]').click();

        await page.locator('.discover-slide h2').first().waitFor();
        const first = await activeTitle();
        const scrollTop = await page.evaluate(() => document.querySelector('.discover__scroller').scrollTop);
        check(scrollTop === 0, `the feed opened at ${scrollTop} instead of the first title`);
        await expectTrailer({ muted: true });
        await page.getByRole('button', { name: /^(Unmute|Włącz dźwięk)$/ }).click();
        await expectTrailer({ muted: false });

        await swipeTo(1);
        await waitFor(page, (t) => document.querySelector('.discover-slide:not([inert]) h2')?.textContent !== t, first);
        const second = await activeTitle();
        await expectTrailer({ muted: false });

        const tap = page.locator('.discover-slide:not([inert]) .discover-slide__tap');
        await tap.click({ position: { x: 150, y: 250 } });
        await waitFor(page, () => [...document.querySelectorAll('.discover video, .discover audio')].every((v) => v.paused), null, { message: 'tap did not pause picture and sound' });
        await tap.click({ position: { x: 150, y: 250 } });
        await expectTrailer({ muted: false });
        await tap.dblclick({ position: { x: 150, y: 250 } });
        await page.locator('.discover-slide:not([inert]) .discover-action[aria-pressed="true"]').waitFor();
        await page.waitForTimeout(400);
        await expectTrailer({ muted: false });

        // Details and back returns to the same title
        await page.locator('.discover-slide:not([inert]) .discover-action').last().click();
        await waitFor(page, () => location.hash.startsWith('#details/') && !document.querySelector('.discover'));
        await page.goBack();
        await page.locator('.discover-slide h2').first().waitFor();
        await waitFor(page, (t) => document.querySelector('.discover-slide:not([inert]) h2')?.textContent === t, second, {
          message: 'back did not return to the same title',
        });
        await expectTrailer({ muted: false });
        await page.goBack();
        await card.waitFor();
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
      const context = await browser.newContext({ viewport: scenario.viewport || { width: 1280, height: 720 } });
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
