import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { resolveStreamsWithUpdates } from '../data/api/videoUrlResolver.js';
import { parseMediaRef } from '../data/models/mediaRef.js';
import { useOnlineStatus } from '../offline/connectivity.js';
import { ProbeState, probeSource } from '../offline/sourceProbe.js';
import { buildDownloadSourcesMenu, sourceSnapshot, sourcesToProbe } from '../offline/downloadSources.js';
import { estimateStorage } from '../offline/storageQuota.js';
import { startDownload } from '../offline/downloads.js';
import { getDownloadOptionProviders } from '../offline/downloadUi.js';
import { installDownloadOptions } from '../offline/downloadOptions.js';

installDownloadOptions();
import TiwiOverlayMenu from './TiwiOverlayMenu.jsx';

const REFRESH_MS = 1000;

/**
 * Overlay listing every source of one movie or episode as the stream API finds them, each probed
 * in the background so unsupported ones are marked before the user picks.
 */
export default function DownloadSourcesOverlay({ movie, onClose, onResetInactivity, onToast }) {
  const online = useOnlineStatus();
  const ref = useMemo(() => parseMediaRef(movie.url, movie.isTvShow), [movie.url, movie.isTvShow]);
  const [streams, setStreams] = useState({ status: 'PENDING', links: [] });
  const [probes, setProbes] = useState({});
  const [storage, setStorage] = useState(null);
  const [now, setNow] = useState(() => Date.now());
  const [options, setOptions] = useState({});
  const firstSeenRef = useRef({});
  const inFlightRef = useRef(0);
  const controllerRef = useRef(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    controllerRef.current = new AbortController();
    estimateStorage().then(setStorage);
    return () => controllerRef.current?.abort();
  }, []);

  useEffect(() => {
    if (!ref || !online) return undefined;
    return resolveStreamsWithUpdates({
      mediaUrl: ref.canonicalKey,
      onSourcesUpdate: (links, status) => setStreams({ status, links }),
      onSettled: (resp) => setStreams({ status: resp.status, links: resp.links || [] }),
    });
  }, [ref, online, attempt]);

  // Remember when each source showed up, to highlight new rows for a moment
  useEffect(() => {
    const t0 = Date.now();
    // The first batch is what the user sees on open: nothing to highlight there
    const initial = Object.keys(firstSeenRef.current).length === 0;
    for (const s of streams.links) {
      if (!firstSeenRef.current[s.url]) firstSeenRef.current[s.url] = initial ? 1 : t0;
    }
  }, [streams.links]);

  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), REFRESH_MS);
    return () => clearInterval(id);
  }, []);

  // Probe new sources, a few at a time, best ranked first
  useEffect(() => {
    if (!online) return;
    const next = sourcesToProbe(streams.links, probes, inFlightRef.current);
    if (next.length === 0) return;
    setProbes((prev) => {
      const out = { ...prev };
      for (const s of next) out[s.url] = { state: ProbeState.CHECKING };
      return out;
    });
    for (const source of next) {
      inFlightRef.current += 1;
      probeSource(source, { signal: controllerRef.current?.signal })
        .then((result) => {
          setProbes((prev) => ({
            ...prev,
            [source.url]: result.ok
              ? { state: ProbeState.OK, totalBytes: result.totalBytes, protocol: result.protocol }
              : { state: ProbeState.UNSUPPORTED, reason: result.reason },
          }));
        })
        .catch(() => {})
        .finally(() => {
          inFlightRef.current -= 1;
          setNow(Date.now());
        });
    }
  }, [streams.links, probes, online]);

  const pick = useCallback(
    async (source) => {
      onClose?.();
      await startDownload({
        url: ref.canonicalKey,
        isTvShow: ref.isTvShow,
        title: movie.downloadTitle || movie.titlePl || '',
        showTitle: movie.seriesTitle || null,
        episodeTitle: movie.episodeTitle || null,
        posterUrl: movie.posterUrl || '',
        rating: movie.tiwiRating ?? movie.imdbRating ?? null,
        source: sourceSnapshot(source),
        options,
        context: { movie },
      });
      onToast?.(t('download_queued_toast', movie.downloadTitle || movie.titlePl || ''));
    },
    [ref, movie, options, onClose, onToast],
  );

  const optionItems = useMemo(
    () =>
      getDownloadOptionProviders().flatMap((provider) =>
        provider({ movie, ref, streams, options, setOptions: (patch) => setOptions((prev) => ({ ...prev, ...patch })) }) || [],
      ),
    [movie, ref, streams, options],
  );

  const menuData = useMemo(
    () =>
      buildDownloadSourcesMenu({
        title: t('download_sources_title', movie.downloadTitle || movie.titlePl || ''),
        status: streams.status,
        sources: streams.links,
        probes,
        firstSeenAt: firstSeenRef.current,
        storage,
        now,
        online,
        optionItems,
        onPick: pick,
        onRetry: () => setAttempt((a) => a + 1),
      }),
    [movie, streams, probes, storage, now, online, optionItems, pick],
  );

  return <TiwiOverlayMenu menuData={menuData} onClose={onClose} onResetInactivity={onResetInactivity} />;
}
