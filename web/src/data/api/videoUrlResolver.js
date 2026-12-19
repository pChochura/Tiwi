import { settingsStore } from '../local/settingsStore.js';
import { parseMediaRef } from '../models/mediaRef.js';
import { computeConfidence, isEpisodeMismatched } from './videoSignatureExtractor.js';
import { telemetry } from '../../telemetry/telemetry.js';
import {
  getCachedLinks,
  linkKey,
  startExtraction,
  subscribeStreamKey,
  wakeUpStreamApi,
} from './streamApiClient.js';

export function parseQualityResolution(quality) {
  const q = String(quality || '').toLowerCase().trim();
  if (q.includes('4k') || q.includes('2160')) return 2160;
  if (q.includes('1440') || q.includes('2k')) return 1440;
  if (q.includes('1080')) return 1080;
  if (q.includes('720')) return 720;
  if (q.includes('480')) return 480;
  if (q.includes('360')) return 360;
  if (q.includes('240')) return 240;
  const match = /\d+/.exec(q);
  return match ? parseInt(match[0], 10) : 0;
}

// Canonical provider name: strips quality/size/bracket noise so e.g. "4KHD 1080p [2.1GB]" and "4KHD - 4K" match.
export function providerKey(video) {
  let name = String(video?.serverName || '').toLowerCase().trim();
  if (/(^|[^a-z0-9])4k\s*hd(hub)?\b/.test(name)) return '4khdhub';
  name = name
    .replace(/[[(][^\])]*[\])]/g, ' ')
    .replace(/\b\d+(\.\d+)?\s?(gb|mb)\b/g, ' ')
    .replace(/\b(\d{3,4}p|[248]k|uhd|fhd|hd|sd|hdr|dv)\b/g, ' ')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();
  return name || String(video?.serverName || '').toLowerCase().trim();
}

export function sourceGroupKey(video) {
  return [
    String(video?.sourceWebsite || '').trim().toLowerCase(),
    providerKey(video),
    String(video?.version || '').trim().toLowerCase(),
  ].join('|||');
}

export function sourceResolution(video) {
  return parseQualityResolution(video?.quality);
}

export function sourceSizeGb(video) {
  const m = /(\d+(?:\.\d+)?)\s?(gb|mb)/i.exec(String(video?.filename || ''));
  if (!m) return null;
  const value = parseFloat(m[1]);
  return m[2].toLowerCase() === 'mb' ? value / 1024 : value;
}

export const HEAVY_FILE_GB = 12;

// In auto mode a 2160p file above HEAVY_FILE_GB is ranked just below every 1080p source: it starts slowly,
// rebuffers on typical connections and often cannot be decoded. Mirrors SourceGrouping.autoResolution.
export function autoResolution(video) {
  const res = sourceResolution(video);
  const gb = sourceSizeGb(video);
  if (res >= 2160 && gb !== null && gb > HEAVY_FILE_GB) return 1079;
  return res;
}

function autoRank(video, preferred) {
  const pref = String(preferred || 'auto').toLowerCase().trim();
  if (pref === 'auto' || !pref) {
    const res = autoResolution(video);
    return res > 0 ? -res : 0;
  }
  return qualityRank(video.quality, video.version, preferred);
}

// Lower is better. Within one provider and resolution, avoid very large files:
// they start slowly and rebuffer on typical connections.
export function mirrorPenalty(video) {
  const text = `${video?.filename || ''} ${video?.serverName || ''}`.toLowerCase();
  let penalty = 0;
  if (text.includes('remux')) penalty += 3;
  const gb = sourceSizeGb(video);
  if (gb !== null) {
    if (gb > 12) penalty += 2;
    else if (gb > 6) penalty += 1;
  }
  return penalty;
}

// Next untried source: same provider and resolution, then same provider, then anything.
// Inside the first two tiers, hosts that already failed go last and smaller files go first.
// With sameGroupOnly, only same-provider sources at or below the current resolution qualify
// (used for silent switches, which must never change language or upgrade resolution).
function hostOf(url) {
  try {
    return new URL(url).hostname.toLowerCase();
  } catch {
    return null;
  }
}

export function pickNextSource(sources, current, failedUrls, { sameGroupOnly = false } = {}) {
  let untried = (sources || []).filter((s) => !failedUrls.has(s.url) && s.url !== current?.url);
  if (!current) return sameGroupOnly ? null : untried[0] || null;
  const key = sourceGroupKey(current);
  const res = sourceResolution(current);
  if (sameGroupOnly) {
    untried = untried.filter((s) => sourceGroupKey(s) === key && sourceResolution(s) <= res);
  }
  const badHosts = new Set([...failedUrls, current.url].map(hostOf).filter(Boolean));
  const preferFreshHostAndSmaller = (list) => {
    if (list.length === 0) return null;
    // Array.prototype.sort is stable, so equal candidates keep their best-first order.
    return [...list].sort((a, b) => {
      const badA = badHosts.has(hostOf(a.url)) ? 1 : 0;
      const badB = badHosts.has(hostOf(b.url)) ? 1 : 0;
      if (badA !== badB) return badA - badB;
      const sizeA = sourceSizeGb(a) ?? Number.MAX_VALUE;
      const sizeB = sourceSizeGb(b) ?? Number.MAX_VALUE;
      return sizeA === sizeB ? 0 : sizeA < sizeB ? -1 : 1;
    })[0];
  };
  return (
    preferFreshHostAndSmaller(untried.filter((s) => sourceGroupKey(s) === key && sourceResolution(s) === res)) ||
    preferFreshHostAndSmaller(untried.filter((s) => sourceGroupKey(s) === key)) ||
    untried[0] ||
    null
  );
}

export function needsProxyByDefault(src, pageProtocol) {
  if (!src?.url || src.directOnly) return false;
  if (src.proxyOnly) return true;
  return Boolean(
    (src.headers && Object.keys(src.headers).length > 0) ||
    (pageProtocol === 'https:' && String(src.url).startsWith('http:'))
  );
}

export function shouldRetryWithProxy(src, usingProxy) {
  return Boolean(src && !src.directOnly && !usingProxy);
}

export function qualityRank(quality, version, preferred) {
  const pref = String(preferred || 'auto').toLowerCase().trim();
  const qLower = String(quality || '').toLowerCase().trim();
  const vLower = String(version || '').toLowerCase().trim();

  if (pref === 'auto' || !pref) {
    const res = parseQualityResolution(quality);
    return res > 0 ? -res : 0;
  }

  if (qLower.includes(pref) || vLower.includes(pref)) {
    return -10000;
  }

  const res = parseQualityResolution(quality);
  return res > 0 ? 10000 - res : 10000;
}

export function selectVideoMatchingQuality(videos, preferredQuality) {
  if (!Array.isArray(videos) || videos.length === 0) return null;
  if (videos.length === 1) return videos[0];

  const pref = String(preferredQuality || 'auto').toLowerCase().trim();
  if (pref === 'auto' || !pref) {
    return [...videos].sort((a, b) => parseQualityResolution(b.quality) - parseQualityResolution(a.quality))[0] || videos[0];
  }

  const exactMatch = videos.find(
    (v) =>
      String(v.quality || '').toLowerCase().includes(pref) ||
      String(v.version || '').toLowerCase().includes(pref)
  );
  if (exactMatch) return exactMatch;

  const preferredRes = parseQualityResolution(pref);
  if (preferredRes > 0) {
    const belowOrEqual = videos.filter((v) => {
      const res = parseQualityResolution(v.quality);
      return res >= 1 && res <= preferredRes;
    });
    if (belowOrEqual.length > 0) {
      return [...belowOrEqual].sort((a, b) => parseQualityResolution(b.quality) - parseQualityResolution(a.quality))[0];
    }
    const above = videos.filter((v) => parseQualityResolution(v.quality) > preferredRes);
    if (above.length > 0) {
      return [...above].sort((a, b) => parseQualityResolution(a.quality) - parseQualityResolution(b.quality))[0];
    }
  }

  return [...videos].sort((a, b) => parseQualityResolution(b.quality) - parseQualityResolution(a.quality))[0] || videos[0];
}

export function isPolishSource(video) {
  if (!video) return false;
  const server = String(video.serverName || '').toLowerCase();
  const version = String(video.version || '').toLowerCase();
  const filename = String(video.filename || '').toLowerCase();
  const url = String(video.url || '').toLowerCase();
  return (
    server.includes('polish') ||
    version.includes('dub') ||
    version.includes('lektor') ||
    version.includes('napisy') ||
    version === 'pl' ||
    filename.includes('[pl') ||
    filename.includes('dubbing') ||
    filename.includes('lektor') ||
    url.includes('cda.pl') ||
    url.includes('bajeczki24') ||
    url.includes('obejrzyj') ||
    url.includes('vider')
  );
}

export function sortVideos(
  videos,
  preferredQuality = settingsStore.get().preferredQuality,
  metadata = null,
) {
  if (!Array.isArray(videos)) return [];

  const expectedTitle = metadata?.titleEn || metadata?.titlePl || metadata?.title || null;
  const expectedYear = metadata?.year || null;
  const isTv = Boolean(metadata?.isTvShow || (metadata?.season != null && metadata?.episode != null));
  const season = metadata?.season != null ? Number(metadata.season) : null;
  const episode = metadata?.episode != null ? Number(metadata.episode) : null;

  const compatible = isTv
    ? videos.filter((video) => {
        const text = video.filename || video.serverName || '';
        return !isEpisodeMismatched(text, season, episode);
      })
    : videos;

  return [...compatible].sort((a, b) => {
    const textA = a.filename || a.serverName || '';
    const textB = b.filename || b.serverName || '';
    const confA = computeConfidence(textA, expectedTitle, expectedYear);
    const confB = computeConfidence(textB, expectedTitle, expectedYear);
    if (confA !== confB) {
      return confB - confA;
    }
    const polishA = isPolishSource(a) ? 1 : 0;
    const polishB = isPolishSource(b) ? 1 : 0;
    if (polishA !== polishB) {
      return polishB - polishA;
    }
    const rankDiff = autoRank(a, preferredQuality) - autoRank(b, preferredQuality);
    if (rankDiff !== 0) return rankDiff;
    return mirrorPenalty(a) - mirrorPenalty(b);
  });
}

export function findBestSource(sources, targetSettings = null) {
  if (!Array.isArray(sources) || sources.length === 0) return null;

  if (targetSettings) {
    const targetServer = (targetSettings.serverName || '').toLowerCase();
    const targetSite = (targetSettings.sourceWebsite || '').toLowerCase();
    const targetVersion = (targetSettings.version || '').toLowerCase();

    if (targetVersion) {
      const fullWithVersion = sources.find((video) => {
        const vServer = (video.serverName || '').toLowerCase();
        const vSite = (video.sourceWebsite || '').toLowerCase();
        const vVersion = (video.version || '').toLowerCase();
        const serverMatches =
          !targetServer || vServer.includes(targetServer) || targetServer.includes(vServer);
        const siteMatches = !targetSite || vSite === targetSite;
        const versionMatches = vVersion.includes(targetVersion);
        return serverMatches && siteMatches && versionMatches;
      });
      if (fullWithVersion) return fullWithVersion;

      const versionOnly = sources.find((video) =>
        (video.version || '').toLowerCase().includes(targetVersion),
      );
      if (versionOnly) return versionOnly;
    }

    const fullMatch = sources.find((video) => {
      const vServer = (video.serverName || '').toLowerCase();
      const vSite = (video.sourceWebsite || '').toLowerCase();
      const serverMatches =
        !targetServer || vServer.includes(targetServer) || targetServer.includes(vServer);
      const siteMatches = !targetSite || vSite === targetSite;
      return serverMatches && siteMatches;
    });
    if (fullMatch) return fullMatch;

    if (targetSite) {
      const siteMatch = sources.find(
        (video) => (video.sourceWebsite || '').toLowerCase() === targetSite,
      );
      if (siteMatch) return siteMatch;
    }
  }

  return sources[0] || null;
}

export function isEmbedUrl(url) {
  if (!url) return false;
  const lower = String(url).toLowerCase();
  return (
    lower.includes('ebd.cda.pl') ||
    lower.includes('cda.pl/video') ||
    lower.includes('/embed/') ||
    lower.includes('/v/')
  );
}

export function extractYoutubeVideoId(url) {
  if (!url) return null;
  try {
    const u = new URL(url);
    const host = u.hostname.toLowerCase();
    if (host.includes('youtu.be')) {
      return u.pathname.replace(/^\/+/, '').split('/')[0] || null;
    }
    if (host.includes('youtube.com') || host.includes('youtube-nocookie.com')) {
      if (u.searchParams.get('v')) return u.searchParams.get('v');
      const m = /\/(?:embed|shorts|v)\/([^/?]+)/.exec(u.pathname);
      if (m) return m[1];
    }
  } catch {
    // ignore
  }
  return null;
}

export function prefetchStreamsForMediaUrl(mediaUrl) {
  const ref = parseMediaRef(mediaUrl);
  if (!ref) return;
  wakeUpStreamApi();
  startExtraction({
    tmdbId: ref.tmdbId,
    isTvShow: ref.isTvShow,
    season: ref.season,
    episode: ref.episode,
  });
}

export function resolveStreamsWithUpdates({
  mediaUrl,
  onSourcesUpdate,
  onSettled,
}) {
  const ref = parseMediaRef(mediaUrl);
  if (!ref) {
    onSettled?.({ status: 'ERROR', links: [], message: 'Invalid media reference' });
    return () => {};
  }

  const key = linkKey(ref.tmdbId, ref.isTvShow ? ref.season : null, ref.isTvShow ? ref.episode : null);
  let active = true;

  const handleResponse = (resp) => {
    if (!active || !resp) return;
    const sorted = sortVideos(resp.links || [], undefined, {
      isTvShow: ref.isTvShow,
      season: ref.season,
      episode: ref.episode,
    });
    onSourcesUpdate?.(sorted, resp.status, resp.message || null);
    if (resp.status === 'READY' || resp.status === 'ERROR') {
      const providers = new Set(sorted.map((v) => v.serverName)).size;
      telemetry.breadcrumb('sources', 'resolved', { status: resp.status, sources: sorted.length, providers, tmdbId: ref.tmdbId });
      if (sorted.length === 0) {
        telemetry.event('no_playable_sources', 'warning', { status: resp.status }, { tmdbId: ref.tmdbId, isTvShow: ref.isTvShow });
      }
      onSettled?.({ ...resp, links: sorted });
    }
  };

  const unsubscribe = subscribeStreamKey(key, handleResponse);
  const initial = startExtraction({
    tmdbId: ref.tmdbId,
    isTvShow: ref.isTvShow,
    season: ref.season,
    episode: ref.episode,
  });

  if (initial.links?.length > 0 || initial.status === 'READY' || initial.status === 'ERROR') {
    handleResponse(initial);
  }

  return () => {
    active = false;
    unsubscribe();
  };
}

export function getSortedCachedSources(mediaUrl, metadata = null) {
  const ref = parseMediaRef(mediaUrl);
  if (!ref) return [];
  const key = linkKey(ref.tmdbId, ref.isTvShow ? ref.season : null, ref.isTvShow ? ref.episode : null);
  const cached = getCachedLinks(key);
  const meta = metadata || {
    isTvShow: ref.isTvShow,
    season: ref.season,
    episode: ref.episode,
  };
  return sortVideos(cached?.links || [], undefined, meta);
}
