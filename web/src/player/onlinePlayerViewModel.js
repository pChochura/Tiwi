import { getMediaDetails } from '../data/api/tmdbClient.js';
import { reportBrokenStream, subscribeProviderDisabled } from '../data/api/providerReport.js';
import { prefetchStreamsForMediaUrl, resolveStreamsWithUpdates } from '../data/api/videoUrlResolver.js';
import {
  downloadSubtitleCandidate,
  fetchRawSubtitleContent,
  findBestPolishSubtitle,
  findReferenceSubtitleForAlignment,
  searchSubtitleCandidates,
} from '../data/api/subtitleRepository.js';
import { fetchIntroSegment } from '../data/api/introSegments.js';

/**
 * Everything the player gets from outside itself: details, sources, subtitles, intro data and
 * where "next episode" goes. PlayerScreen talks only to a view model, so the same player UI plays
 * a stream (this one) or a download (offlinePlayerViewModel.js).
 *
 * capabilities: what the UI offers. A missing capability hides the control, it is never shown
 * disabled.
 */
export const onlinePlayerViewModel = Object.freeze({
  mode: 'online',
  capabilities: Object.freeze({
    sources: true,
    failover: true,
    reportSource: true,
    subtitleSearch: true,
    casting: true,
    prefetchNext: true,
  }),
  loadDetails: (url) => getMediaDetails(url),
  subscribeSources: (options) => resolveStreamsWithUpdates(options),
  subscribeProviderDisabled: (callback) => subscribeProviderDisabled(callback),
  reportBrokenStream: (source, options) => reportBrokenStream(source, options),
  fetchSubtitleText: (options) => fetchRawSubtitleContent(options),
  findPolishSubtitle: (options) => findBestPolishSubtitle(options),
  searchSubtitleCandidates: (options) => searchSubtitleCandidates(options),
  downloadSubtitleCandidate: (candidate) => downloadSubtitleCandidate(candidate),
  findReferenceSubtitle: (options) => findReferenceSubtitleForAlignment(options),
  fetchIntroSegment: (options) => fetchIntroSegment(options),
  prefetchNext: (url) => prefetchStreamsForMediaUrl(url),
  nextEpisodeRoute: (url) => ({ name: 'player', url, replace: true }),
  lektorSynthesize: null,
  release: () => {},
});
