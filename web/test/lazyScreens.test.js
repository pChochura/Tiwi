import test from 'node:test';
import assert from 'node:assert/strict';
import { createLoader } from '../src/createLoader.js';
import { extractInitialAssets } from '../scripts/check-bundle-size.js';

test('extractInitialAssets picks entry, modulepreload and css, skips externals', () => {
  const html = `<script src="/env.js"></script>
<link href="https://fonts.googleapis.com/css2?x" rel="stylesheet" />
<script type="module" crossorigin src="/assets/index-a.js"></script>
<link rel="modulepreload" crossorigin href="/assets/react-b.js">
<link rel="stylesheet" crossorigin href="/assets/index-c.css">`;
  assert.deepEqual(extractInitialAssets(html), ['/assets/index-a.js', '/assets/react-b.js', '/assets/index-c.css']);
});

test('createLoader runs the import once and shares the promise', async () => {
  let calls = 0;
  const load = createLoader(async () => { calls += 1; return { ok: true }; });
  const [a, b] = await Promise.all([load(), load()]);
  await load();
  assert.equal(calls, 1);
  assert.equal(a, b);
});

test('createLoader retries after a failed import', async () => {
  let calls = 0;
  const load = createLoader(async () => {
    calls += 1;
    if (calls === 1) throw new Error('network');
    return 'ok';
  });
  await assert.rejects(load(), /network/);
  assert.equal(await load(), 'ok');
  assert.equal(calls, 2);
});
