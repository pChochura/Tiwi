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

let playHandler = null;

export function setPlayDownloadHandler(fn) {
  playHandler = typeof fn === 'function' ? fn : null;
  return () => {
    if (playHandler === fn) playHandler = null;
  };
}

/** Opens the offline player of a download (falls back to the Downloads screen). */
export function playDownload(id) {
  if (playHandler) playHandler(id);
  else openDownloads();
}
