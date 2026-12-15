export const QUICK_GAP = 16;
export const QUICK_MARGIN = 8;

/**
 * Places a quick-actions box of `width` x `height` next to the `rect` of the item it belongs to,
 * like Android: to the right of the item, else to the left, else below (or above when there is no
 * room below). It is always kept fully inside the viewport. Returns { left, top }, or null when
 * there is no usable anchor rect.
 */
export function computeQuickPosition(rect, width, height, viewport) {
  if (!rect || (rect.width === 0 && rect.height === 0)) return null;
  const { width: vw, height: vh } = viewport;
  const clamp = (v, size, max) => Math.max(QUICK_MARGIN, Math.min(v, max - size - QUICK_MARGIN));
  let left;
  let top = rect.top;
  if (rect.right + QUICK_GAP + width <= vw - QUICK_MARGIN) {
    left = rect.right + QUICK_GAP;
  } else if (rect.left - QUICK_GAP - width >= QUICK_MARGIN) {
    left = rect.left - QUICK_GAP - width;
  } else {
    left = rect.left + rect.width / 2 - width / 2;
    if (rect.bottom + QUICK_GAP + height <= vh - QUICK_MARGIN) top = rect.bottom + QUICK_GAP;
    else if (rect.top - QUICK_GAP - height >= QUICK_MARGIN) top = rect.top - QUICK_GAP - height;
  }
  return { left: clamp(left, width, vw), top: clamp(top, height, vh) };
}
