import test from 'node:test';
import assert from 'node:assert/strict';
import {
  solveByseProofOfWork,
  decodeBysePlayback,
  extractBysePlayback,
  extractVideoId,
} from '../src/data/api/byseExtractor.js';
import { resolveExtractedVideo } from '../src/data/api/streamApiClient.js';
import { needsProxyByDefault, shouldRetryWithProxy } from '../src/data/api/videoUrlResolver.js';

const fixture = {
  algorithm: 'AES-256-GCM',
  key_parts: [
    'AAECAwQFBgcICQoLDA0ODw', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA',
    'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA',
    'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'AA', 'EBESExQVFhcYGRobHB0eHw',
  ],
  version: '1',
  iv: 'BwcHBwcHBwcHBwcH',
  payload: 'dEjVMxp9tJG1vynb-3OB6c1-t1Hgg_VpjYFx1WGmU3ZXKJRQ4i-ZvW-f0omnZfdLiD2La_mDbGLwjb6WFMjm0n-HkUL5pEOiLa9eL4msZrSgFjNQxsIuGoJKAjkdVWups9LywaR69v0AGc3yED947eDDrA',
};

test('Byse proof of work matches the public player fixture', () => {
  assert.equal(solveByseProofOfWork('validation-fixture', 8, 170), '169');
  assert.equal(solveByseProofOfWork('validation-fixture', 8, 169), null);
  assert.throws(() => solveByseProofOfWork('', 8), /Invalid Byse nonce/);
  assert.throws(() => solveByseProofOfWork('invalid-non-ascii-żółw', 8), /Nonce must be ASCII/);
});

test('Byse playback payload decrypts to the fixture media url', async () => {
  const decoded = await decodeBysePlayback(fixture);
  assert.equal(decoded.sources[0].url, 'https://example.com/master.m3u8');
  await assert.rejects(decodeBysePlayback({ ...fixture, payload: `A${fixture.payload.slice(1)}` }));
});

test('extractVideoId reads embed paths', () => {
  assert.equal(extractVideoId('https://bysekoze.com/e/18zevmdbrhpy/Heads_of_State_2025_MULT'), '18zevmdbrhpy');
  assert.equal(extractVideoId('https://example.com/other/path'), null);
});

test('extractBysePlayback solves the challenge and resolveExtractedVideo replaces the proxy', async () => {
  const fetchImpl = async (url, init) => {
    assert.equal(init.headers.Referer, undefined);
    assert.equal(init.headers.Origin, undefined);
    assert.equal(init.headers['User-Agent'], undefined);
    if (String(url).endsWith('/captcha/verify')) {
      return jsonResponse({ status: 'ok', token: 'captcha-token' });
    }
    if (String(url).endsWith('/captcha')) {
      return jsonResponse({ pow_nonce: 'validation-fixture', pow_difficulty: 8, pow_token: 'pow-token' });
    }
    if (String(url).endsWith('/playback')) {
      assert.equal(init.headers['X-Captcha-Token'], 'captcha-token');
      return jsonResponse({ playback: fixture });
    }
    throw new Error(`Unexpected ${url}`);
  };

  const extracted = await extractBysePlayback('https://byse.test/e/mockvid123', { fetchImpl, timeout: 1000 });
  assert.equal(extracted.url, 'https://example.com/master.m3u8');
  assert.equal(extracted.headers.Referer, 'https://byse.test/');
  assert.equal(extracted.headers.Origin, 'https://byse.test');

  const resolved = await resolveExtractedVideo({
    url: 'https://api.test/m3u8-proxy?url=signed',
    byseEmbed: { url: 'https://byse.test/e/mockvid123', description: 'client-side' },
    headers: { Referer: 'https://proxy.test/' },
  }, async () => extracted);
  assert.equal(resolved.url, 'https://example.com/master.m3u8');
  assert.equal(resolved.headers.Origin, 'https://byse.test');
  assert.equal(resolved.directOnly, true);
  assert.equal(needsProxyByDefault(resolved, 'https:'), false);
  assert.equal(shouldRetryWithProxy(resolved, false), false);

  const fallback = await resolveExtractedVideo({
    url: 'https://api.test/m3u8-proxy?url=signed',
    byseEmbed: { url: 'https://byse.test/e/missing' },
  }, async () => null);
  assert.equal(fallback, null);
  assert.equal(await resolveExtractedVideo({
    url: 'https://api.test/m3u8-proxy?url=signed',
    byseEmbed: { url: 'not-a-url' },
  }), null);
  assert.equal(await resolveExtractedVideo({
    url: 'https://api.test/m3u8-proxy?url=signed',
    byseEmbed: { url: 'https://byse.test/e/video' },
  }, async () => ({ url: 'https://api.test/m3u8-proxy?url=signed' })), null);
  assert.equal(await resolveExtractedVideo({
    url: 'https://api.test/m3u8-proxy?url=signed',
    byseEmbed: { url: 'https://byse.test/e/video' },
  }, async () => ({ url: 'https://byse.test/e/video' })), null);
  assert.equal(needsProxyByDefault({ url: 'https://cdn.test/a', headers: { Referer: 'https://example.test' } }, 'https:'), true);
  assert.equal(shouldRetryWithProxy({ url: 'https://cdn.test/a' }, false), true);
});

function jsonResponse(body) {
  return {
    ok: true,
    json: async () => body,
  };
}

test('Byse media extracted through the server is played and downloaded through the server', async () => {
  const resolved = await resolveExtractedVideo({
    url: 'https://api.test/m3u8-proxy?url=signed',
    byseEmbed: { url: 'https://byse.test/e/mockvid123' },
  }, async () => ({ url: 'https://cdn.test/hls2/master.m3u8?asn=31898', headers: {}, viaServer: true }));
  assert.equal(resolved.directOnly, undefined);
  assert.equal(resolved.proxyOnly, true);
  assert.equal(needsProxyByDefault(resolved, 'https:'), true, 'proxy from the first attempt, even without headers');
  assert.equal(needsProxyByDefault(resolved, 'http:'), true);
});
