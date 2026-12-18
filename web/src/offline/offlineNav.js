// Lets components that have no navigation props (error and empty states) open the Downloads screen.
let handler = null;

export function setOpenDownloadsHandler(fn) {
  handler = typeof fn === 'function' ? fn : null;
  return () => {
    if (handler === fn) handler = null;
  };
}

export function canOpenDownloads() {
  return handler !== null;
}

export function openDownloads() {
  handler?.();
}
