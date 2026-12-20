import { mimeForExtension } from './chunkPlanner.js';
import { getDownloadedFile } from './opfs.js';
import { openOfflineHlsSource } from './hlsOffline.js';
import { loadHlsIndex } from './hlsDownloader.js';

const openers = {
  /** Single file: an OPFS File is disk backed, so a blob URL seeks without loading it into memory. */
  async file(record) {
    const file = await getDownloadedFile(record.media.opfsName);
    const typed = file.type ? file : new File([file], file.name, { type: mimeForExtension(record.media.ext) });
    const url = URL.createObjectURL(typed);
    return { kind: 'file', url, mime: typed.type, revoke: () => URL.revokeObjectURL(url) };
  },
  /** HLS needs Media Source Extensions (hls.js); segments are read from the single stored file. */
  hls: (record) => openOfflineHlsSource(record, loadHlsIndex),
};

/** Registers how another protocol is opened for playback (HLS adds one). */
export function registerOfflineOpener(protocol, opener) {
  openers[protocol] = opener;
}

export async function openOfflineMedia(record) {
  const opener = openers[record?.protocol || 'file'];
  if (!opener) throw new Error(`Cannot play ${record?.protocol}`);
  return opener(record);
}

/** The movie object the progress store expects, built from a download record. */
export function progressMovieOf(record, details = null) {
  return {
    url: record.url,
    isTvShow: record.isTvShow,
    titlePl: details?.titlePl || record.title || '',
    posterUrl: details?.posterUrl || record.posterUrl || '',
    seasonNumber: record.season ?? null,
    episodeNumber: record.episode ?? null,
    seriesUrl: record.showUrl,
    seriesTitle: details?.seriesTitle ?? record.showTitle ?? null,
    episodeTitle: details?.episodeTitle ?? record.episodeTitle ?? null,
  };
}
