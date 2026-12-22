import test from 'node:test';
import assert from 'node:assert/strict';
import { Writable } from 'node:stream';
import { isTrailerOf } from '../server/youtubeTrailer.js';
import { pickStream } from '../server/youtubeVideo.js';
import { handleTrailerRequest } from '../server/trailerHandler.js';

process.env.STREAM_API_BASE_URL = 'http://api.test';
process.env.STREAM_API_KEY = 'secret';

const dune = { titles: ['Dune', 'Diuna'], year: 2021 };
const duneTwo = { titles: ['Dune: Part Two', 'Diuna: Część druga'], year: 2024 };
const wednesday = { titles: ['Wednesday'], year: 2022, isTvShow: true };

test('trailers of the title are recognised in both languages', () => {
  assert.ok(isTrailerOf('Dune | Official Main Trailer', dune));
  assert.ok(isTrailerOf('DIUNA - oficjalny zwiastun PL', dune));
  assert.ok(isTrailerOf('Dune: Part Two | Official Trailer 3', duneTwo));
  assert.ok(isTrailerOf('Diuna: Czesc druga - zwiastun', duneTwo));
  assert.ok(isTrailerOf('Wednesday official trailer', wednesday));
  assert.ok(isTrailerOf('The Fantastic Four: First Steps | Trailer 2', { titles: ['The Fantastic 4: First Steps'], year: 2025 }));
  assert.ok(isTrailerOf('Blade Runner 2049 Trailer', { titles: ['Blade Runner 2049'], year: 2017 }));
});

test('sequels, other films, later seasons and other kinds of videos are rejected', () => {
  for (const [name, title] of [
    ['Dune: Part Two | Official Trailer', dune],
    ['Dune 2 Trailer', dune],
    ['Dune (1984) trailer', dune],
    ['Everything about Dune trailer', dune],
    ['Dune: Part Three 🔥 FINAL Trailer', duneTwo],
    ['Dune: Part Two trailer REACTION', duneTwo],
    ['Dune: Part Two concept trailer', duneTwo],
    ['Dune: Part Two best scene', duneTwo],
    ['Wednesday Season 2 | Official Teaser Trailer', wednesday],
    ['Wednesday S2 trailer', wednesday],
    ['The Last of Us PS5 trailer', { titles: ['The Last of Us'], year: 2023, isTvShow: true }],
    ['Trailer', { titles: [''], year: 2023 }],
  ]) {
    assert.equal(isTrailerOf(name, title), false, name);
  }
});

test('the stream is the best up to 720p, counted by the short side', () => {
  const portrait = [[1080, 1920], [720, 1280], [360, 640]].map(([width, height]) => ({ width, height }));
  assert.equal(pickStream(portrait, 720).width, 720);
  assert.equal(pickStream([{ width: 2560, height: 1440 }, { width: 1920, height: 1080 }], 720).height, 1080);
  assert.equal(pickStream(portrait, 1080).width, 1080);
  assert.equal(pickStream([{ width: 426, height: 240 }], 720).height, 240);
  assert.equal(pickStream([], 720), null);
});

/**
 * A YouTube search and an extraction server with the given videos:
 * `{ id: { name, short, width, height, seconds, unavailable, refused } }`.
 */
async function withYoutube(videos, run) {
  const original = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (input, init) => {
    const url = new URL(input);
    if (url.pathname.endsWith('/search')) {
      const { params } = JSON.parse(init.body);
      calls.push(`search ${params}`);
      const shorts = params === 'EgIQCQ==';
      return Response.json(
        Object.entries(videos)
          .filter(([, v]) => Boolean(v.short) === shorts)
          .map(([videoId, v]) =>
            shorts
              ? { shortsLockupViewModel: { onTap: { reelWatchEndpoint: { videoId } }, overlayMetadata: { primaryText: { content: v.name } } } }
              : { videoRenderer: { videoId, title: { runs: [{ text: v.name }] } } },
          ),
      );
    }
    assert.equal(url.origin, 'http://api.test');
    assert.equal(init.headers['X-Api-Key'], 'secret');
    if (url.pathname === '/ts-proxy') {
      const link = url.searchParams.get('url');
      calls.push(`stream ${link} ${init.headers.Range}`);
      if (videos.refuseStreams?.shift()) return new Response('', { status: 403 });
      return new Response('data', { status: 206, headers: { 'Content-Type': 'video/mp4', 'Content-Range': 'bytes 0-3/9' } });
    }
    assert.equal(url.pathname, '/api/youtube/extract');
    const id = url.searchParams.get('id');
    calls.push(`extract ${id}`);
    const v = videos[id];
    if (!v || v.unavailable) return Response.json({ success: false, error: 'VIDEO_UNAVAILABLE' }, { status: 404 });
    if (v.refused) return Response.json({ success: false, error: 'STREAMS_REFUSED' }, { status: 502 });
    const link = (name) => `http://internal:8787/ts-proxy?url=${id}-${name}&signature=s`;
    return Response.json({
      success: true,
      durationMs: (v.seconds || 60) * 1000,
      video: [
        { codec: 'vp9', width: v.width, height: v.height, url: link('webm') },
        { codec: 'avc1.64', width: v.width, height: v.height, url: link('video') },
      ],
      audio: [
        { codec: 'opus', bitrate: 200, url: link('opus') },
        { codec: 'mp4a.40', bitrate: 130, trackType: 'DUBBED', url: link('dub') },
        { codec: 'mp4a.40', bitrate: 128, trackType: 'ORIGINAL', url: link('audio') },
      ],
    });
  };
  try {
    return await run(calls);
  } finally {
    globalThis.fetch = original;
  }
}

class FakeResponse extends Writable {
  headers = {};
  chunks = [];
  setHeader(name, value) { this.headers[name.toLowerCase()] = value; }
  get headersSent() { return this.chunks.length > 0; }
  _write(chunk, _encoding, done) { this.chunks.push(chunk); done(); }
  get text() { return Buffer.concat(this.chunks).toString(); }
  get body() { return JSON.parse(this.text); }
}

async function request(query, method = 'GET', headers = {}) {
  const res = new FakeResponse();
  const search = typeof query === 'string' ? query : `/api/trailer?${new URLSearchParams(query)}`;
  await handleTrailerRequest({ method, url: search, headers }, res);
  return res;
}
const portrait = { width: 720, height: 1280 };
const landscape = { width: 1280, height: 720 };

test('a portrait trailer wins over the listed one, and is looked up once', async () => {
  const query = { title_en: 'Film A', year: '2024', video_id: 'listed_____' };
  await withYoutube(
    {
      wide_short__: { name: 'Film A trailer', short: true, ...landscape },
      long_short__: { name: 'Film A trailer', short: true, ...portrait, seconds: 5 },
      portrait___1: { name: 'Film A | Official Trailer', short: true, ...portrait },
      listed_____: { name: 'Film A trailer', ...landscape },
    },
    async (calls) => {
      const [first, second] = await Promise.all([request(query), request(query)]);
      assert.equal(first.statusCode, 200);
      assert.equal(first.body.portrait, true);
      assert.equal(first.body.videoUrl, '/api/trailer?play=video&video_id=portrait___1&height=720');
      assert.equal(first.body.audioUrl, '/api/trailer?play=audio&video_id=portrait___1&height=720');
      assert.deepEqual(second.body, first.body);
      assert.equal(calls.filter((c) => c.startsWith('search')).length, 1);
    },
  );
});

test('without a portrait one the listed trailer plays, then a searched one', async () => {
  const videos = { listed_____: { name: 'x', ...landscape }, gone_______: { name: 'x', unavailable: true }, found______: { name: 'Film B trailer', ...landscape } };
  await withYoutube(videos, async () => {
    const res = await request({ title_en: 'Film B', year: '2024', video_id: 'listed_____' });
    assert.equal(res.body.portrait, false);
    assert.match(res.body.videoUrl, /listed/);
  });
  await withYoutube(videos, async () => {
    const res = await request({ title_en: 'Film B', year: '2023', video_id: 'gone_______' });
    assert.match(res.body.videoUrl, /found/);
  });
});

test('films older than Shorts skip the portrait search', async () => {
  await withYoutube(
    { short______: { name: 'Film C trailer', short: true, ...portrait }, old_listed_: { name: 'x', ...landscape } },
    async (calls) => {
      const res = await request({ title_en: 'Film C', year: '1999', video_id: 'old_listed_' });
      assert.match(res.body.videoUrl, /old_listed_/);
      assert.deepEqual(calls, ['extract old_listed_']);
    },
  );
});

test('missing trailers, failures and bad requests have their own answers', async () => {
  await withYoutube({}, async (calls) => {
    assert.equal((await request({ title_en: 'Film D', year: '2024' })).statusCode, 404);
    calls.length = 0;
    assert.equal((await request({})).statusCode, 400);
    assert.equal((await request({ title_en: 'x', video_id: '../../etc' })).statusCode, 400);
    assert.equal((await request({ title_en: 'x'.repeat(201) })).statusCode, 400);
    assert.equal((await request({ title_en: 'x' }, 'POST')).statusCode, 405);
    assert.deepEqual(calls, []);
  });
});

test('a video that cannot be extracted is left to the YouTube player, portrait first', async () => {
  const videos = {
    blockedshrt: { name: 'Film E trailer', short: true, ...portrait, refused: true },
    blockedlist: { name: 'x', ...landscape, refused: true },
  };
  await withYoutube(videos, async () => {
    const short = await request({ title_en: 'Film E', year: '2024', video_id: 'blockedlist' });
    assert.deepEqual(short.body, { youtubeId: 'blockedshrt', videoUrl: null, audioUrl: null, portrait: true });
    const listed = await request({ title_en: 'Film F', year: '2024', video_id: 'blockedlist' });
    assert.deepEqual(listed.body, { youtubeId: 'blockedlist', videoUrl: null, audioUrl: null, portrait: false });
    assert.equal((await request({ video_id: 'blockedlist' })).statusCode, 502);
  });
});

test('a video alone is not searched for, and its links relay the picture and the original sound', async () => {
  await withYoutube({ full_______: { name: 'x', ...landscape } }, async (calls) => {
    const { body } = await request({ video_id: 'full_______' });
    assert.match(body.videoUrl, /height=1080$/);
    const picture = await request(body.videoUrl, 'GET', { range: 'bytes=0-3' });
    assert.equal(picture.statusCode, 206);
    assert.equal(picture.headers['content-range'], 'bytes 0-3/9');
    assert.equal(picture.text, 'data');
    await request(body.audioUrl);
    assert.deepEqual(calls, ['extract full_______', 'stream full_______-video bytes=0-3', 'stream full_______-audio undefined']);
    assert.equal((await request({ play: 'video', title_en: 'x' })).statusCode, 400);
  });
});

test('a refused link is extracted again, once', async () => {
  const videos = { stale______: { name: 'x', ...landscape }, refuseStreams: [true, false, true, true] };
  await withYoutube(videos, async (calls) => {
    const link = '/api/trailer?play=video&video_id=stale______';
    assert.equal((await request(link)).statusCode, 206);
    assert.equal(calls.filter((c) => c.startsWith('extract')).length, 2);
    assert.equal((await request(link)).statusCode, 502);
  });
});
