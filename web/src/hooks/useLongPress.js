import { useEffect, useRef } from 'react';

const TOUCH_LONG_PRESS_MS = 520;

/**
 * Click and long press of a card: right click, holding a finger, or holding OK on a remote
 * (`tv-long-press`). Spread `props` on the button and give it `ref`.
 */
export function useLongPress(onClick, onLongClick) {
  const ref = useRef(null);
  const timerRef = useRef(null);
  const firedRef = useRef(false);

  useEffect(() => {
    const el = ref.current;
    if (!el || !onLongClick) return undefined;
    const onTvLongPress = () => onLongClick();
    el.addEventListener('tv-long-press', onTvLongPress);
    return () => el.removeEventListener('tv-long-press', onTvLongPress);
  }, [onLongClick]);

  const cancel = () => clearTimeout(timerRef.current);
  const props = {
    onClick: () => {
      if (firedRef.current) {
        firedRef.current = false;
        return;
      }
      onClick?.();
    },
    onPointerUp: cancel,
    onPointerCancel: cancel,
  };
  if (onLongClick) {
    props['data-has-context-menu'] = 'true';
    props.onContextMenu = (e) => {
      e.preventDefault();
      onLongClick();
    };
    props.onPointerDown = (e) => {
      if (e.pointerType !== 'touch') return;
      firedRef.current = false;
      timerRef.current = setTimeout(() => {
        firedRef.current = true;
        onLongClick();
      }, TOUCH_LONG_PRESS_MS);
    };
  }
  return { ref, props };
}
