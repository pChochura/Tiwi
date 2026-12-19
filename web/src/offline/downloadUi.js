// Hooks that let menus and screens reach the download UI without threading props through the app.

let sourcesOpener = null;
const optionProviders = [];

/** App registers how the source chooser opens; menus call openDownloadSources(movie). */
export function setDownloadSourcesOpener(fn) {
  sourcesOpener = typeof fn === 'function' ? fn : null;
  return () => {
    if (sourcesOpener === fn) sourcesOpener = null;
  };
}

export function openDownloadSources(movie) {
  sourcesOpener?.(movie);
}

/**
 * Extra rows in the source chooser (subtitles, voice-over). A provider gets
 * { movie, ref, streams, options, setOptions } and returns overlay menu items.
 */
export function addDownloadOptionProvider(provider) {
  optionProviders.push(provider);
}

export function getDownloadOptionProviders() {
  return optionProviders;
}
