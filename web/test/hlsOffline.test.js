import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildOfflineMasterPlaylist,
  buildOfflineMediaPlaylist,
  isMasterPlaylist,
  parseAttributes,
  parseMasterPlaylist,
  parseMediaPlaylist,
  pickAudioRendition,
  pickVariant,
  playlistDuration,
} from '../src/offline/hlsPlaylist.js';
import { resumePoint, segmentItems, withDownloadFlag } from '../src/offline/hlsDownloader.js';
import { createOfflineHlsResolver, createOfflineLoaderClass, offlineHlsUrl } from '../src/offline/hlsOffline.js';

const MASTER = `#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",LANGUAGE="en",DEFAULT=YES,URI="/api/proxy?url=a%2Fen.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Polski",LANGUAGE="pl",URI="/api/proxy?url=a%2Fpl.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="aud"
/api/proxy?url=v480.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="aud"
/api/proxy?url=v1080.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,AUDIO="aud"
/api/proxy?url=v720.m3u8
`;

const MEDIA = `#EXTM3U
#EXT-X-TARGETDURATION:6
#EXT-X-MAP:URI="init.mp4"
#EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x01
#EXTINF:6.0,
s0.m4s
#EXTINF:6.0,
s1.m4s
#EXT-X-DISCONTINUITY
#EXT-X-KEY:METHOD=NONE
#EXT-X-BYTERANGE:1000@0
#EXTINF:4.5,
big.ts
#EXT-X-BYTERANGE:500
#EXTINF:3,
big.ts
#EXT-X-ENDLIST
`;

test('attribute lists keep quoted commas', () => {
  assert.deepEqual(parseAttributes('A=1,CODECS="x,y",B=two'), { A: '1', CODECS: 'x,y', B: 'two' });
});

test('master playlist: variants, audio and picking', () => {
  assert.equal(isMasterPlaylist(MASTER), true);
  const m = parseMasterPlaylist(MASTER, 'https://tiwi.example/api/proxy?url=master');
  assert.equal(m.variants.length, 3);
  assert.equal(m.variants[0].uri, 'https://tiwi.example/api/proxy?url=v480.m3u8');
  assert.equal(m.variants[0].codecs, 'avc1.4d401f,mp4a.40.2');
  assert.equal(pickVariant(m.variants, 720).height, 720);
  assert.equal(pickVariant(m.variants, 1080).height, 1080);
  assert.equal(pickVariant(m.variants, 0).height, 1080);
  assert.equal(pickVariant(m.variants, 360).height, 480, 'smallest when nothing fits');
  assert.equal(pickVariant([], 720), null);
  const audio = pickAudioRendition(m.media, 'aud');
  assert.equal(audio.name, 'English');
  assert.equal(pickAudioRendition(m.media, ''), null);
});

test('media playlist: segments, keys, maps and byte ranges', () => {
  const p = parseMediaPlaylist(MEDIA, 'https://cdn.example/path/index.m3u8');
  assert.equal(p.endList, true);
  assert.equal(p.encryptedWithDrm, false);
  assert.equal(p.segments.length, 4);
  assert.equal(p.segments[0].uri, 'https://cdn.example/path/s0.m4s');
  assert.equal(p.segments[0].keyIndex, 0);
  assert.equal(p.segments[0].mapIndex, 0);
  assert.equal(p.segments[2].keyIndex, -1);
  assert.equal(p.segments[2].discontinuity, true);
  assert.deepEqual(p.segments[2].range, { start: 0, end: 999 });
  assert.deepEqual(p.segments[3].range, { start: 1000, end: 1499 });
  assert.equal(p.keys[0].iv, '0x01');
  assert.equal(playlistDuration(p.segments), 19.5);
});

test('DRM and live playlists are detected', () => {
  const drm = parseMediaPlaylist('#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://x",KEYFORMAT="com.apple.streamingkeydelivery"\n#EXTINF:6,\na.ts\n', 'https://x/');
  assert.equal(drm.encryptedWithDrm, true);
  const live = parseMediaPlaylist('#EXTM3U\n#EXTINF:6,\na.ts\n', 'https://x/');
  assert.equal(live.endList, false);
});

test('download items carry the server download flag and ranges', () => {
  const p = parseMediaPlaylist(MEDIA, 'https://tiwi.example/api/proxy?url=x');
  const items = segmentItems('v', p);
  assert.equal(items[0].n, 'v:map:0');
  assert.equal(items[1].n, 'v:0');
  assert.equal(items[3].range, 'bytes=0-999');
  assert.equal(withDownloadFlag('/api/proxy?url=a'), '/api/proxy?url=a&download=1');
  assert.equal(withDownloadFlag('/api/proxy?url=a&download=1'), '/api/proxy?url=a&download=1');
  assert.equal(withDownloadFlag('https://cdn/a.ts'), 'https://cdn/a.ts');
});

test('resume continues after the last stored part', () => {
  const items = [{ n: 'v:0' }, { n: 'v:1' }, { n: 'v:2' }];
  const { offset, remaining } = resumePoint(items, { 'v:0': [0, 100], 'v:1': [100, 50] });
  assert.equal(offset, 150);
  assert.deepEqual(remaining.map((i) => i.n), ['v:2']);
});

test('offline playlists point only at the reserved origin', () => {
  const p = parseMediaPlaylist(MEDIA, 'https://cdn.example/');
  const text = buildOfflineMediaPlaylist(
    { ...p, keys: p.keys.map((k) => ({ ...k, data: 'AAEC' })) },
    (part, i) => `off://${part}/${i}`,
  );
  assert.ok(text.includes('#EXT-X-MAP:URI="off://map/0"'));
  assert.ok(text.includes('#EXT-X-KEY:METHOD=AES-128,URI="off://key/0",IV=0x01'));
  assert.ok(text.includes('#EXT-X-KEY:METHOD=NONE'));
  assert.ok(text.includes('#EXT-X-DISCONTINUITY'));
  assert.ok(!text.includes('cdn.example'));
  assert.ok(!text.includes('BYTERANGE'));
  assert.ok(text.trim().endsWith('#EXT-X-ENDLIST'));
  const master = buildOfflineMasterPlaylist({ variant: { bandwidth: 5, resolution: '1x2', codecs: 'c' }, audioName: 'En', videoUri: 'v', audioUri: 'a' });
  assert.ok(master.includes('AUDIO="aud"'));
  assert.ok(master.includes('URI="a"'));
});

function sampleIndex() {
  const p = parseMediaPlaylist(MEDIA, 'https://cdn.example/');
  return {
    variant: { bandwidth: 1, resolution: '', codecs: '' },
    audio: null,
    video: {
      targetDuration: 6,
      maps: [{}],
      keys: [{ method: 'AES-128', iv: '0x01', data: 'AAEC' }],
      segments: p.segments.map((s) => ({ duration: s.duration, keyIndex: s.keyIndex, mapIndex: s.mapIndex, discontinuity: s.discontinuity })),
    },
    entries: { 'v:map:0': [0, 10], 'v:0': [10, 20], 'v:1': [30, 5] },
    complete: true,
  };
}

test('resolver maps offline urls to playlists, keys and byte ranges', () => {
  const resolve = createOfflineHlsResolver('movie_1', sampleIndex());
  assert.equal(resolve(offlineHlsUrl('movie_1', 'master.m3u8')).type, 'text');
  assert.ok(resolve(offlineHlsUrl('movie_1', 'v.m3u8')).text.includes(offlineHlsUrl('movie_1', 'v/seg/0')));
  assert.deepEqual(resolve(offlineHlsUrl('movie_1', 'v/seg/1')), { type: 'range', offset: 30, length: 5 });
  assert.deepEqual(resolve(offlineHlsUrl('movie_1', 'v/map/0')), { type: 'range', offset: 0, length: 10 });
  assert.deepEqual([...resolve(offlineHlsUrl('movie_1', 'v/key/0')).bytes], [0, 1, 2]);
  assert.equal(resolve(offlineHlsUrl('movie_1', 'v/seg/9')), null);
  assert.equal(resolve(offlineHlsUrl('movie_2', 'v/seg/0')), null);
  assert.equal(resolve('https://cdn.example/s0.m4s'), null);
});

test('loader answers hls.js from the stored file', async () => {
  const bytes = new Uint8Array(40).map((_, i) => i);
  const file = new Blob([bytes]);
  const Loader = createOfflineLoaderClass(createOfflineHlsResolver('movie_1', sampleIndex()), file);
  const load = (url, responseType) => new Promise((resolve, reject) => {
    const loader = new Loader();
    // hls.js keeps this reference as frag.stats, so the loader must not replace it
    const statsRef = loader.stats;
    let progressData = null;
    loader.load({ url, responseType }, {}, {
      onProgress: (stats, ctx, data) => { progressData = data; },
      onSuccess: (res, stats) => {
        assert.equal(stats, statsRef);
        assert.equal(statsRef.loaded, statsRef.total);
        resolve({ res, stats, progressData });
      },
      onError: (err) => reject(err),
    });
  });
  const seg = await load(offlineHlsUrl('movie_1', 'v/seg/0'), 'arraybuffer');
  assert.deepEqual([...new Uint8Array(seg.res.data)].slice(0, 3), [10, 11, 12]);
  assert.equal(seg.stats.loaded, 20);
  assert.equal(seg.progressData, seg.res.data, 'fragments reach the transmuxer through onProgress');
  assert.ok(seg.stats.loading.end >= seg.stats.loading.start);
  // rangeStart/rangeEnd are relative to the part and exclusive, like Blob.slice
  const ranged = await new Promise((resolve) => {
    new Loader().load({ url: offlineHlsUrl('movie_1', 'v/seg/0'), responseType: 'arraybuffer', rangeStart: 2, rangeEnd: 5 }, {}, {
      onSuccess: (res) => resolve(res),
      onError: () => resolve(null),
    });
  });
  assert.deepEqual([...new Uint8Array(ranged.data)], [12, 13, 14]);
  const playlist = await load(offlineHlsUrl('movie_1', 'v.m3u8'), 'text');
  assert.ok(playlist.res.data.startsWith('#EXTM3U'));
  await assert.rejects(load(offlineHlsUrl('movie_1', 'v/seg/99'), 'arraybuffer'));
});

test('loader never answers synchronously (hls.js event order depends on it)', async () => {
  const Loader = createOfflineLoaderClass(createOfflineHlsResolver('movie_1', sampleIndex()), new Blob([new Uint8Array(40)]));
  for (const path of ['master.m3u8', 'v.m3u8', 'v/key/0', 'v/seg/99']) {
    let called = false;
    const done = new Promise((resolve) => {
      new Loader().load({ url: offlineHlsUrl('movie_1', path), responseType: path.includes('key') ? 'arraybuffer' : 'text' }, {}, {
        onSuccess: () => { called = true; resolve(); },
        onError: () => { called = true; resolve(); },
      });
    });
    assert.equal(called, false, `${path} answered inside load()`);
    await done;
    assert.equal(called, true);
  }
});
