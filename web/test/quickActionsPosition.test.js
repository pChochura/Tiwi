import test from 'node:test';
import assert from 'node:assert/strict';

const { computeQuickPosition, QUICK_GAP, QUICK_MARGIN } = await import(
  '../src/components/quickActionsPosition.js'
);

const vp = { width: 1200, height: 800 };
const rect = (left, top, w = 200, h = 300) => ({
  left,
  top,
  width: w,
  height: h,
  right: left + w,
  bottom: top + h,
});

test('opens to the right of the item, top aligned', () => {
  assert.deepEqual(computeQuickPosition(rect(100, 100), 280, 240, vp), {
    left: 300 + QUICK_GAP,
    top: 100,
  });
});

test('flips to the left when there is no room on the right', () => {
  const pos = computeQuickPosition(rect(900, 100), 280, 240, vp);
  assert.equal(pos.left, 900 - QUICK_GAP - 280);
});

test('goes below the item when neither side fits, and stays inside the viewport', () => {
  const narrow = { width: 400, height: 800 };
  const pos = computeQuickPosition(rect(100, 50, 200, 200), 280, 240, narrow);
  assert.equal(pos.top, 250 + QUICK_GAP);
  assert.ok(pos.left >= QUICK_MARGIN && pos.left + 280 <= 400 - QUICK_MARGIN);
});

test('clamps vertically and ignores a missing or empty anchor', () => {
  const pos = computeQuickPosition(rect(100, 700), 280, 240, vp);
  assert.equal(pos.top, 800 - 240 - QUICK_MARGIN);
  assert.equal(computeQuickPosition(null, 280, 240, vp), null);
  assert.equal(computeQuickPosition(rect(0, 0, 0, 0), 280, 240, vp), null);
});
