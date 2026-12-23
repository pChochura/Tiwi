import { t } from '../i18n/index.js';
import { followPerson, isFollowed, unfollowPerson } from '../data/local/followedPeopleStore.js';
import { showAppToast } from '../data/local/toaster.js';

/** `person` as on the person cards: `url` is the TMDB id. */
export function toggleFollow(person) {
  if (isFollowed(person.url)) {
    unfollowPerson(person.url);
    showAppToast(t('toast_person_unfollowed'));
  } else if (followPerson({ id: person.url, name: person.name, photoUrl: person.avatarUrl || '' })) {
    showAppToast(t('toast_person_followed'));
  } else {
    showAppToast(t('toast_follow_limit'));
  }
}

/** Long press on a person: "Follow" or "Unfollow". */
export function buildPersonMenu(person, onClose) {
  const followed = isFollowed(person.url);
  return {
    title: person.name,
    items: [
      {
        id: 'ctx_follow',
        type: 'button',
        icon: followed ? 'close' : 'person_add',
        label: t(followed ? 'person_unfollow' : 'person_follow'),
        onClick: () => {
          toggleFollow(person);
          onClose?.();
        },
      },
    ],
    quickActions: [],
  };
}
