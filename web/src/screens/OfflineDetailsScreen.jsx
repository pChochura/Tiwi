import React, { useEffect, useMemo, useState } from 'react';
import { t } from '../i18n/index.js';
import { parseMediaRef } from '../data/models/mediaRef.js';
import { buildProgressMap, useProgressItems } from '../data/local/progressStore.js';
import { useDownloadList } from '../offline/downloadsStore.js';
import { DownloadStatus } from '../offline/downloadModel.js';
import { loadDetailsSnapshot, loadShowSnapshot, toDetailedMedia } from '../offline/metadataSnapshot.js';
import PosterSection from '../components/sections/PosterSection.jsx';
import EpisodesRowSection from '../components/sections/EpisodesRowSection.jsx';
import MovieDetailsSection from '../components/sections/MovieDetailsSection.jsx';
import MoviesRowSection from '../components/sections/MoviesRowSection.jsx';
import TiwiFullscreenLoader from '../components/TiwiFullscreenLoader.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';

/**
 * Details of a downloaded movie or series built only from what was saved with the download.
 * A series lists its downloaded episodes; everything that needs the network is left out.
 */
export default function OfflineDetailsScreen({ url, isTvShow, onNavigate, onOpenOverlay }) {
  const ref = useMemo(() => parseMediaRef(url, isTvShow), [url, isTvShow]);
  const downloads = useDownloadList();
  const progressItems = useProgressItems();
  const progressMap = useMemo(() => buildProgressMap(progressItems), [progressItems]);
  const [snapshot, setSnapshot] = useState(undefined);

  const showUrl = ref?.isTvShow ? ref.parentKey : null;
  const completed = useMemo(() => downloads.filter((r) => r.status === DownloadStatus.COMPLETED), [downloads]);
  const episodeUrls = useMemo(
    () => new Set(completed.filter((r) => showUrl && r.showUrl === showUrl).map((r) => r.url)),
    [completed, showUrl],
  );

  useEffect(() => {
    let cancelled = false;
    const load = showUrl ? loadShowSnapshot(showUrl) : loadDetailsSnapshot(ref?.canonicalKey);
    Promise.resolve(load)
      .then((s) => !cancelled && setSnapshot(s || null))
      .catch(() => !cancelled && setSnapshot(null));
    return () => {
      cancelled = true;
    };
  }, [ref, showUrl]);

  if (snapshot === undefined) return <TiwiFullscreenLoader />;
  if (!snapshot) {
    return (
      <div className="screen-content">
        <div className="screen-top-spacer" />
        <ErrorSection message={t('offline_details_missing')} />
      </div>
    );
  }

  const detailedMedia = toDetailedMedia(snapshot, showUrl ? episodeUrls : null);
  const play = (target) => onNavigate?.({ name: 'offlineplayer', id: target });

  // Series: continue with the first downloaded episode not watched to the end
  const firstEpisode = (detailedMedia.baseItem.seasons || [])
    .flatMap((s) => s.episodes)
    .find((e) => (progressMap[e.url] ?? 0) < 0.95) || detailedMedia.baseItem.seasons?.[0]?.episodes?.[0];
  const playTarget = showUrl ? firstEpisode?.url : ref.canonicalKey;
  const canPlay = Boolean(playTarget && completed.some((r) => r.url === playTarget));
  const watchLabel = showUrl && firstEpisode
    ? t('offline_details_play_episode', firstEpisode.seasonNumber, firstEpisode.episodeNumber)
    : t('downloads_play');

  const collection = (snapshot.collection || []).filter((m) => completed.some((r) => r.url === m.url) && m.url !== snapshot.url);

  return (
    <div className="screen-content">
      <PosterSection
        detailedMedia={detailedMedia}
        watchButtonState={{ label: watchLabel, enabled: canPlay, isLoading: false, url: playTarget }}
        trailerUrl={null}
        onPlayClick={(target) => target && play(target)}
        onWatchTrailerClick={() => {}}
        onMoreOptionsClick={() =>
          onOpenOverlay?.({
            title: snapshot.titlePl,
            items: [{ id: 'offline_note', type: 'header', label: t('offline_details_note') }],
            quickActions: [],
          })
        }
      />

      {showUrl && (
        <EpisodesRowSection
          seasons={detailedMedia.baseItem.seasons}
          showPosterUrl={detailedMedia.baseItem.posterUrl}
          progressMap={progressMap}
          onEpisodeClick={(ep) => play(ep.url)}
        />
      )}

      {collection.length > 0 && (
        <MoviesRowSection
          title={t('offline_details_collection')}
          items={collection}
          progressMap={progressMap}
          onItemClick={(m) => onNavigate?.({ name: 'details', request: { url: m.url, isTvShow: false }, autoPlay: false, episodeUrl: null })}
        />
      )}

      {detailedMedia.actors.length > 0 && <MovieDetailsSection actors={detailedMedia.actors} onActorClick={() => {}} />}
    </div>
  );
}
