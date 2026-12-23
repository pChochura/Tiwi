import React, { useMemo } from 'react';
import { t } from '../i18n/index.js';
import { useFavorites } from '../data/local/favoritesStore.js';
import { useWatchlist } from '../data/local/watchlistStore.js';
import { buildProgressMap, useProgressItems } from '../data/local/progressStore.js';
import { useFollowedPeople } from '../data/local/followedPeopleStore.js';
import { buildPersonMenu } from '../components/personMenu.js';
import { SectionFocusPrefix, pushFocusKey } from '../focus/focusRestoration.js';
import { buildMediaContextMenu } from '../components/contextMenuBuilder.js';
import { useDeviceCasting } from '../hooks/useDeviceCasting.js';
import MoviesGridSection from '../components/sections/MoviesGridSection.jsx';
import { PeopleRow } from '../components/sections/MovieDetailsSection.jsx';
import EmptySection from '../components/sections/EmptySection.jsx';

export default function FavoritesScreen({ onNavigate, onOpenOverlay, onCloseOverlay, onToast }) {
  const favorites = useFavorites();
  const followedPeople = useFollowedPeople();
  const progressItems = useProgressItems();
  useWatchlist();
  const progressMap = useMemo(() => buildProgressMap(progressItems), [progressItems]);
  const { buildContextMenuProps } = useDeviceCasting({ onToast, onCloseOverlay });

  return (
    <div className="screen-content">
      <div className="screen-top-spacer" />

      {followedPeople.length > 0 && (
        <PeopleRow
          title={t('favorites_following')}
          items={followedPeople.map((p) => ({
            person: { url: p.id, name: p.name, avatarUrl: p.photoUrl, role: 'FOLLOWED' },
          }))}
          focusGroup="favorites_following"
          onPersonClick={(id) => {
            pushFocusKey(`${SectionFocusPrefix.CREW}FOLLOWED_${id}`);
            onNavigate?.({ name: 'actor', url: id });
          }}
          onPersonLongClick={(person, focusKey) => {
            pushFocusKey(focusKey);
            onOpenOverlay?.(buildPersonMenu(person, onCloseOverlay));
          }}
        />
      )}

      {favorites.length === 0 ? (
        <EmptySection message={t('favorites_empty')} />
      ) : (
        <MoviesGridSection
          title={t('favorites_title')}
          items={favorites}
          progressMap={progressMap}
          hasMore={false}
          showLoadMoreButton={false}
          focusPrefix="fav_"
          onItemClick={(movie) => {
            pushFocusKey(`fav_${movie.url}`);
            onNavigate?.({
              name: 'details',
              request: movie.detailsRequest || { url: movie.url, isTvShow: movie.isTvShow },
              autoPlay: false,
              episodeUrl: null,
            });
          }}
          onItemLongClick={(movie) => {
            pushFocusKey(`fav_${movie.url}`);
            onOpenOverlay?.(
              buildMediaContextMenu(
                buildContextMenuProps(movie, undefined, { progressMap })
              ),
            );
          }}
        />
      )}
    </div>
  );
}
