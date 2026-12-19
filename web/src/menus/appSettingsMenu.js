import { t, tp } from '../i18n/index.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent } from '../telemetry/analyticsEvents.js';
import { isPolish } from '../i18n/locale.js';
import {
  NextEpisodeAppearance,
  QUALITY_OPTIONS,
} from '../data/models/playerConstants.js';
import { updateContentRule, updateSetting } from '../data/local/settingsStore.js';
import {
  AudioPreferenceMode,
  ContentCategory,
  DEFAULT_CONTENT_RULES,
} from '../data/models/contentClassification.js';
import { logoutAccount, triggerSync } from '../data/sync/syncManager.js';
import { buildLektorSettingsMenu } from './lektorSettingsMenu.js';
import { dislikedStore, undoDislike } from '../data/local/dislikedStore.js';
import { showAppToast } from '../data/local/toaster.js';
import { telemetry } from '../telemetry/telemetry.js';
import { setDiagnosticsEnabled } from '../telemetry/diagnostics.js';
import { downloadsStore } from '../offline/downloadsStore.js';
import { summarizeDownloads } from '../offline/downloadModel.js';
import { isDownloadSupported, removeAllDownloads } from '../offline/downloads.js';
import {
  DELETE_WATCHED_OPTIONS,
  DOWNLOAD_CONCURRENCY_OPTIONS,
  downloadSettingsStore,
  updateDownloadSetting,
} from '../offline/downloadSettings.js';
import { formatBytes } from '../offline/format.js';
import { notificationPermission } from '../offline/notificationsClient.js';

const INITIAL_DELAY_SECONDS = [0, 2, 5, 10, 15, 20, 30];
const SECONDARY_DELAY_SECONDS = [0, 2, 5, 10, 15, 20, 30, 45, 60];
const TIMER_AMOUNTS = [5, 10, 15, 20];
const INACTIVITY_MINUTES = [1, 2, 3, 4, 5];
const SLIDE_SECONDS = [5, 10, 15, 20];

function appearanceLabel(type) {
  switch (type) {
    case NextEpisodeAppearance.HIDE:
      return t('common_next_episode_appearance_dont_show');
    case NextEpisodeAppearance.SHOW:
      return t('common_next_episode_appearance_just_show');
    case NextEpisodeAppearance.SHOW_IN_OVERLAY:
      return t('common_next_episode_appearance_show_in_overlay');
    case NextEpisodeAppearance.SHOW_WITH_TIMER:
      return t('common_next_episode_appearance_show_with_timer');
    default:
      return String(type);
  }
}

function buildAutoPlayMenu(settings) {
  const secondaryDelays = SECONDARY_DELAY_SECONDS.filter(
    (s) => s > settings.initialAfterDialogueDelay,
  );

  const initialItems = [
    {
      id: 'initial_phase_desc',
      type: 'header',
      label: t('overlay_menu_next_episode_initial_phase_desc'),
    },
    {
      id: 'initial_appearance_type',
      type: 'nested',
      label: t('overlay_menu_next_episode_initial_type'),
      value: appearanceLabel(settings.initialAppearanceType),
      items: [
        NextEpisodeAppearance.SHOW,
        NextEpisodeAppearance.SHOW_IN_OVERLAY,
        NextEpisodeAppearance.HIDE,
      ].map((type) => ({
        id: `init_type_${type}`,
        type: 'option',
        label:
          type === NextEpisodeAppearance.SHOW
            ? t('common_next_episode_appearance_show')
            : appearanceLabel(type),
        isSelected: settings.initialAppearanceType === type,
        onClick: ({ popBack }) => {
          updateSetting('initialAppearanceType', type);
          popBack();
        },
      })),
    },
  ];

  if (settings.initialAppearanceType !== NextEpisodeAppearance.HIDE) {
    initialItems.push({
      id: 'initial_appearance_offset',
      type: 'nested',
      label: t('overlay_menu_next_episode_initial_offset'),
      value: t('common_next_episode_seconds_format', settings.initialAfterDialogueDelay),
      items: INITIAL_DELAY_SECONDS.map((sec) => ({
        id: `init_off_${sec}`,
        type: 'option',
        label: t('common_next_episode_seconds_format', sec),
        isSelected: settings.initialAfterDialogueDelay === sec,
        onClick: ({ popBack }) => {
          updateSetting('initialAfterDialogueDelay', sec);
          if (settings.secondaryAfterDialogueDelay <= sec) {
            const nextSec = SECONDARY_DELAY_SECONDS.find((s) => s > sec) ?? 60;
            updateSetting('secondaryAfterDialogueDelay', nextSec);
          }
          popBack();
        },
      })),
    });
  }

  const mainItems = [
    {
      id: 'main_phase_desc',
      type: 'header',
      label: t('overlay_menu_next_episode_main_phase_desc'),
    },
    {
      id: 'secondary_appearance_type',
      type: 'nested',
      label: t('overlay_menu_next_episode_secondary_type'),
      value: appearanceLabel(settings.secondaryAppearanceType),
      items: [
        NextEpisodeAppearance.SHOW_WITH_TIMER,
        NextEpisodeAppearance.SHOW,
        NextEpisodeAppearance.SHOW_IN_OVERLAY,
        NextEpisodeAppearance.HIDE,
      ].map((type) => ({
        id: `sec_type_${type}`,
        type: 'option',
        label: appearanceLabel(type),
        isSelected: settings.secondaryAppearanceType === type,
        onClick: ({ popBack }) => {
          updateSetting('secondaryAppearanceType', type);
          popBack();
        },
      })),
    },
  ];

  if (settings.secondaryAppearanceType !== NextEpisodeAppearance.HIDE) {
    if (secondaryDelays.length > 0) {
      mainItems.push({
        id: 'secondary_appearance_offset',
        type: 'nested',
        label: t('overlay_menu_next_episode_secondary_offset'),
        value: t('common_next_episode_seconds_format', settings.secondaryAfterDialogueDelay),
        items: secondaryDelays.map((sec) => ({
          id: `sec_off_${sec}`,
          type: 'option',
          label: t('common_next_episode_seconds_format', sec),
          isSelected: settings.secondaryAfterDialogueDelay === sec,
          onClick: ({ popBack }) => {
            updateSetting('secondaryAfterDialogueDelay', sec);
            popBack();
          },
        })),
      });
    }

    if (settings.secondaryAppearanceType === NextEpisodeAppearance.SHOW_WITH_TIMER) {
      mainItems.push({
        id: 'secondary_timer_amount',
        type: 'nested',
        label: t('overlay_menu_next_episode_secondary_timer'),
        value: t('common_next_episode_seconds_format', settings.secondaryTimerAmount),
        items: TIMER_AMOUNTS.map((sec) => ({
          id: `sec_tmr_${sec}`,
          type: 'option',
          label: t('common_next_episode_seconds_format', sec),
          isSelected: settings.secondaryTimerAmount === sec,
          onClick: ({ popBack }) => {
            updateSetting('secondaryTimerAmount', sec);
            popBack();
          },
        })),
      });
    }
  }

  return {
    id: 'next_episode_settings',
    type: 'nested',
    label: t('overlay_menu_next_episode_settings'),
    items: [
      {
        id: 'autoplay_next_episode',
        type: 'nested',
        label: t('overlay_menu_autoplay_next'),
        value: settings.autoPlayNext
          ? t('overlay_menu_autoplay_enabled')
          : t('overlay_menu_autoplay_disabled'),
        items: [
          {
            id: 'autoplay_on',
            type: 'option',
            label: t('overlay_menu_autoplay_enabled'),
            isSelected: Boolean(settings.autoPlayNext),
            onClick: ({ popBack }) => {
              updateSetting('autoPlayNext', true);
              popBack();
            },
          },
          {
            id: 'autoplay_off',
            type: 'option',
            label: t('overlay_menu_autoplay_disabled'),
            isSelected: !settings.autoPlayNext,
            onClick: ({ popBack }) => {
              updateSetting('autoPlayNext', false);
              popBack();
            },
          },
        ],
      },
      {
        id: 'next_episode_button',
        type: 'nested',
        label: t('overlay_menu_next_episode_button'),
        items: [
          {
            id: 'initial_phase',
            type: 'nested',
            label: t('overlay_menu_next_episode_initial_phase'),
            value: appearanceLabel(settings.initialAppearanceType),
            items: initialItems,
          },
          {
            id: 'main_phase',
            type: 'nested',
            label: t('overlay_menu_next_episode_main_phase'),
            value: appearanceLabel(settings.secondaryAppearanceType),
            items: mainItems,
          },
        ],
      },
    ],
  };
}

function audioModeLabel(mode) {
  switch (mode) {
    case AudioPreferenceMode.DUBBING_PREFERRED:
      return t('audio_mode_dubbing');
    case AudioPreferenceMode.LEKTOR_PREFERRED:
      return t('audio_mode_lektor');
    case AudioPreferenceMode.ORIGINAL_SUBTITLES:
      return t('audio_mode_original_subtitles');
    case AudioPreferenceMode.ORIGINAL_ONLY:
      return t('audio_mode_original_only');
    default:
      return String(mode);
  }
}

function categoryLabel(catKey) {
  switch (catKey) {
    case ContentCategory.KIDS_FAMILY:
      return t('content_category_kids');
    case ContentCategory.ANIME:
      return t('content_category_anime');
    case ContentCategory.NATIVE_DOMESTIC:
      return t('content_category_native_pl');
    case ContentCategory.FOREIGN_MAINSTREAM:
      return t('content_category_foreign_en');
    case ContentCategory.FOREIGN_WORLD:
      return t('content_category_foreign_world');
    case ContentCategory.DOCUMENTARY:
      return t('content_category_documentary');
    default:
      return catKey;
  }
}

const FOREIGN_CATEGORIES = [
  ContentCategory.KIDS_FAMILY,
  ContentCategory.ANIME,
  ContentCategory.FOREIGN_MAINSTREAM,
  ContentCategory.FOREIGN_WORLD,
  ContentCategory.DOCUMENTARY,
];

function buildForeignPreferenceMenu(settings) {
  const currentRule =
    settings.contentRules?.[ContentCategory.FOREIGN_MAINSTREAM] ||
    DEFAULT_CONTENT_RULES[ContentCategory.FOREIGN_MAINSTREAM];
  const allowedModes = [
    AudioPreferenceMode.LEKTOR_PREFERRED,
    AudioPreferenceMode.DUBBING_PREFERRED,
    AudioPreferenceMode.ORIGINAL_SUBTITLES,
    AudioPreferenceMode.ORIGINAL_ONLY,
  ];

  return {
    id: 'foreign_preference',
    type: 'nested',
    label: t('overlay_menu_foreign_preference'),
    value: audioModeLabel(currentRule?.audioMode),
    items: allowedModes.map((mode) => ({
      id: `foreign_mode_${mode}`,
      type: 'option',
      label: audioModeLabel(mode),
      isSelected: currentRule?.audioMode === mode,
      onClick: ({ popBack }) => {
        for (const catKey of FOREIGN_CATEGORIES) {
          updateContentRule(catKey, { audioMode: mode });
        }
        popBack();
      },
    })),
  };
}

function buildAutoPlayToggleMenu(settings) {
  return {
    id: 'auto_play_next',
    type: 'nested',
    label: t('overlay_menu_autoplay_next'),
    value: settings.autoPlayNext ? t('overlay_menu_autoplay_enabled') : t('overlay_menu_autoplay_disabled'),
    items: [
      {
        id: 'autoplay_on',
        type: 'option',
        label: t('overlay_menu_autoplay_enabled'),
        isSelected: Boolean(settings.autoPlayNext),
        onClick: ({ popBack }) => {
          updateSetting('autoPlayNext', true);
          popBack();
        },
      },
      {
        id: 'autoplay_off',
        type: 'option',
        label: t('overlay_menu_autoplay_disabled'),
        isSelected: !settings.autoPlayNext,
        onClick: ({ popBack }) => {
          updateSetting('autoPlayNext', false);
          popBack();
        },
      },
    ],
  };
}

function buildContentRulesMenu(settings) {
  const categories = [
    ContentCategory.KIDS_FAMILY,
    ContentCategory.ANIME,
    ContentCategory.NATIVE_DOMESTIC,
    ContentCategory.FOREIGN_MAINSTREAM,
    ContentCategory.FOREIGN_WORLD,
    ContentCategory.DOCUMENTARY,
  ];

  const allowedModes = [
    AudioPreferenceMode.DUBBING_PREFERRED,
    AudioPreferenceMode.LEKTOR_PREFERRED,
    AudioPreferenceMode.ORIGINAL_SUBTITLES,
    AudioPreferenceMode.ORIGINAL_ONLY,
  ];

  return {
    id: 'content_rules_menu',
    type: 'nested',
    label: t('overlay_menu_per_category_rules'),
    items: categories.map((catKey) => {
      const rule = settings.contentRules?.[catKey] || DEFAULT_CONTENT_RULES[catKey];
      return {
        id: `content_rule_${catKey}`,
        type: 'nested',
        label: categoryLabel(catKey),
        value: audioModeLabel(rule?.audioMode),
        items: allowedModes.map((mode) => ({
          id: `mode_${catKey}_${mode}`,
          type: 'option',
          label: audioModeLabel(mode),
          isSelected: rule?.audioMode === mode,
          onClick: ({ popBack }) => {
            updateContentRule(catKey, { audioMode: mode });
            popBack();
          },
        })),
      };
    }),
  };
}

function buildVolumeNormalizationMenu(settings) {
  const enabled = settings.volumeNormalizationEnabled !== false;
  const option = (id, value) => ({
    id,
    type: 'option',
    label: t(value ? 'common_enabled_true' : 'common_enabled_false'),
    isSelected: enabled === value,
    onClick: ({ popBack }) => {
      updateSetting('volumeNormalizationEnabled', value);
      popBack();
    },
  });
  return {
    id: 'volume_normalization',
    type: 'nested',
    label: t('player_volume_normalization'),
    value: t(enabled ? 'common_enabled_true' : 'common_enabled_false'),
    items: [
      { id: 'header_volume_normalization', type: 'header', label: t('player_volume_normalization_description') },
      option('volume_normalization_true', true),
      option('volume_normalization_false', false),
    ],
  };
}

function buildDiagnosticsMenu(enabled) {
  const option = (id, value) => ({
    id,
    type: 'option',
    label: t(value ? 'common_enabled_true' : 'common_enabled_false'),
    isSelected: enabled === value,
    onClick: ({ popBack }) => {
      telemetry.breadcrumb('settings', 'diagnostics', { enabled: value });
      setDiagnosticsEnabled(value);
      popBack();
    },
  });
  return {
    id: 'diagnostics',
    type: 'nested',
    label: t('diagnostics'),
    value: t(enabled ? 'common_enabled_true' : 'common_enabled_false'),
    items: [
      { id: 'header_diagnostics', type: 'header', label: t('diagnostics_description') },
      option('diagnostics_true', true),
      option('diagnostics_false', false),
    ],
  };
}

function buildScreensaverMenu(settings) {
  const inactivityMin = Math.max(1, Math.round(settings.screensaverInactivityTime / 60_000));
  const slideSec = Math.max(5, Math.round(settings.screensaverSlideDuration / 1000));

  const items = [
    {
      id: 'screensaver_enabled',
      type: 'nested',
      label: t('common_enabled'),
      value: settings.screensaverEnabled
        ? t('common_enabled_true')
        : t('common_enabled_false'),
      items: [
        {
          id: 'ss_on',
          type: 'option',
          label: t('common_enabled_true'),
          isSelected: Boolean(settings.screensaverEnabled),
          onClick: ({ popBack }) => {
            updateSetting('screensaverEnabled', true);
            popBack();
          },
        },
        {
          id: 'ss_off',
          type: 'option',
          label: t('common_enabled_false'),
          isSelected: !settings.screensaverEnabled,
          onClick: ({ popBack }) => {
            updateSetting('screensaverEnabled', false);
            popBack();
          },
        },
      ],
    },
  ];

  if (settings.screensaverEnabled) {
    items.push({
      id: 'screensaver_inactivity',
      type: 'nested',
      label: t('common_inactivity_time'),
      value: tp('common_time_format_minutes', inactivityMin),
      items: INACTIVITY_MINUTES.map((min) => ({
        id: `ss_inact_${min}`,
        type: 'option',
        label: tp('common_time_format_minutes', min),
        isSelected: inactivityMin === min,
        onClick: ({ popBack }) => {
          updateSetting('screensaverInactivityTime', min * 60_000);
          popBack();
        },
      })),
    });

    items.push({
      id: 'screensaver_slide',
      type: 'nested',
      label: t('common_slide_duration'),
      value: tp('common_time_format_seconds', slideSec),
      items: SLIDE_SECONDS.map((sec) => ({
        id: `ss_slide_${sec}`,
        type: 'option',
        label: tp('common_time_format_seconds', sec),
        isSelected: slideSec === sec,
        onClick: ({ popBack }) => {
          updateSetting('screensaverSlideDuration', sec * 1000);
          popBack();
        },
      })),
    });
  }

  return {
    id: 'screensaver_settings',
    type: 'nested',
    label: t('common_screensaver_settings'),
    items,
  };
}

function buildLanguageMenu(settings) {
  const currentLang = settings.appLanguage || (isPolish() ? 'pl' : 'en');
  const currentLangLabel =
    currentLang === 'pl'
      ? t('overlay_menu_language_pl')
      : t('overlay_menu_language_en');

  return {
    id: 'app_language',
    type: 'nested',
    label: t('overlay_menu_language'),
    value: currentLangLabel,
    items: [
      {
        id: 'lang_en',
        type: 'option',
        label: t('overlay_menu_language_en'),
        isSelected: currentLang === 'en',
        onClick: ({ popBack }) => {
          updateSetting('appLanguage', 'en');
          popBack();
        },
      },
      {
        id: 'lang_pl',
        type: 'option',
        label: t('overlay_menu_language_pl'),
        isSelected: currentLang === 'pl',
        onClick: ({ popBack }) => {
          updateSetting('appLanguage', 'pl');
          popBack();
        },
      },
    ],
  };
}

export function buildHiddenTitlesMenu() {
  const { items } = dislikedStore.get();
  return {
    id: 'hidden_titles',
    type: 'nested',
    icon: 'block',
    label: t('overlay_menu_hidden_titles'),
    value: items.length > 0 ? String(items.length) : null,
    items:
      items.length === 0
        ? [{ id: 'hidden_titles_empty', type: 'header', label: t('overlay_menu_hidden_titles_empty') }]
        : items.map((item) => ({
            id: `hidden_${item.url}`,
            type: 'button',
            icon: 'replay',
            label: item.titlePl || item.url,
            value: t('overlay_menu_hidden_titles_restore'),
            onClick: () => {
              undoDislike(item.url, item.isTvShow);
              showAppToast(t('toast_recommend_again'));
            },
          })),
  };
}

function deleteWatchedLabel(days) {
  return days > 0 ? tp('overlay_menu_downloads_delete_after', days) : t('overlay_menu_downloads_keep');
}

/** Downloads group: where they are, how they run, and how much room they take. */
export function buildDownloadsMenu({ onNavigate, onClose, onToast, downloadSettings = downloadSettingsStore.get() }) {
  const summary = summarizeDownloads(downloadsStore.get().byId);
  const permission = notificationPermission();
  const notificationsValue = !downloadSettings.notifications
    ? t('download_option_off')
    : permission === 'denied'
      ? t('overlay_menu_downloads_notifications_blocked')
      : permission === 'unsupported'
        ? t('overlay_menu_downloads_notifications_unsupported')
        : t('overlay_menu_downloads_notifications_on');

  const items = [
    {
      id: 'downloads_open',
      type: 'button',
      icon: 'download',
      label: t('overlay_menu_downloads_open'),
      value: tp('downloads_count', summary.completed),
      onClick: () => {
        onClose?.();
        onNavigate?.({ name: 'downloads' });
      },
    },
    {
      id: 'downloads_concurrency',
      type: 'nested',
      label: t('overlay_menu_downloads_concurrency'),
      value: String(downloadSettings.concurrency),
      items: DOWNLOAD_CONCURRENCY_OPTIONS.map((n) => ({
        id: `downloads_concurrency_${n}`,
        type: 'option',
        label: String(n),
        isSelected: downloadSettings.concurrency === n,
        onClick: ({ popBack }) => {
          updateDownloadSetting('concurrency', n);
          popBack();
        },
      })),
    },
    {
      id: 'downloads_notifications',
      type: 'nested',
      label: t('overlay_menu_downloads_notifications'),
      value: notificationsValue,
      items: [
        ...(permission === 'denied'
          ? [{ id: 'downloads_notifications_hint', type: 'header', label: t('overlay_menu_downloads_notifications_hint') }]
          : []),
        ...[true, false].map((on) => ({
          id: `downloads_notifications_${on ? 'on' : 'off'}`,
          type: 'option',
          label: on ? t('overlay_menu_downloads_notifications_on') : t('download_option_off'),
          isSelected: downloadSettings.notifications === on,
          onClick: ({ popBack }) => {
            updateDownloadSetting('notifications', on);
            popBack();
          },
        })),
      ],
    },
    {
      id: 'downloads_delete_watched',
      type: 'nested',
      label: t('overlay_menu_downloads_delete_watched'),
      value: deleteWatchedLabel(downloadSettings.deleteWatchedAfterDays),
      items: DELETE_WATCHED_OPTIONS.map((days) => ({
        id: `downloads_delete_${days}`,
        type: 'option',
        label: deleteWatchedLabel(days),
        isSelected: downloadSettings.deleteWatchedAfterDays === days,
        onClick: ({ popBack }) => {
          updateDownloadSetting('deleteWatchedAfterDays', days);
          popBack();
        },
      })),
    },
  ];

  if (summary.total > 0) {
    items.push({
      id: 'downloads_remove_all',
      type: 'nested',
      icon: 'delete',
      label: t('overlay_menu_downloads_remove_all'),
      value: formatBytes(summary.bytes),
      items: [
        { id: 'downloads_remove_all_hdr', type: 'header', label: t('overlay_menu_are_you_sure') },
        {
          id: 'downloads_remove_all_yes',
          type: 'button',
          label: t('overlay_menu_yes'),
          onClick: ({ popBack }) => {
            removeAllDownloads().then(() => onToast?.(t('downloads_removed')));
            popBack();
          },
        },
        { id: 'downloads_remove_all_no', type: 'button', label: t('overlay_menu_no'), onClick: ({ popBack }) => popBack() },
      ],
    });
  }
  items.push({ id: 'downloads_footer', type: 'footer', label: t('overlay_menu_downloads_footer') });

  return {
    id: 'downloads_settings',
    type: 'nested',
    icon: 'download',
    label: t('downloads_title'),
    value: summary.total > 0 ? formatBytes(summary.bytes) : null,
    items,
  };
}

/**
 * Logout confirmation. Downloads are files on this device, not account data, so the user decides
 * whether they go too.
 */
export function buildLogoutConfirmItems({ hasDownloads, onLogout }) {
  const items = [{ id: 'logout_confirm_hdr', type: 'header', label: t('overlay_menu_are_you_sure') }];
  if (hasDownloads) {
    items.push(
      { id: 'logout_keep_downloads', type: 'button', label: t('overlay_menu_logout_keep_downloads'), onClick: () => onLogout({ removeDownloads: false }) },
      { id: 'logout_remove_downloads', type: 'button', icon: 'delete', label: t('overlay_menu_logout_remove_downloads'), onClick: () => onLogout({ removeDownloads: true }) },
    );
  } else {
    items.push({ id: 'logout_yes', type: 'button', label: t('overlay_menu_yes'), onClick: () => onLogout({ removeDownloads: false }) });
  }
  items.push({ id: 'logout_no', type: 'button', label: t('overlay_menu_no'), onClick: ({ popBack }) => popBack() });
  return items;
}

export function buildAppSettingsMenu({
  settings,
  session,
  syncStatus,
  diagnosticsEnabled = true,
  systemVoices,
  onRefreshSystemVoices,
  onNavigate,
  onClose,
  onToast,
}) {
  const qualityLabel =
    settings.preferredQuality === 'auto'
      ? t('overlay_menu_quality_auto')
      : settings.preferredQuality;

  let syncLabel = t('overlay_menu_sync_now');
  if (syncStatus?.state === 'syncing') syncLabel = t('overlay_menu_syncing');
  else if (syncStatus?.state === 'success') syncLabel = t('overlay_menu_synced_just_now');
  else if (syncStatus?.state === 'error') syncLabel = t('overlay_menu_sync_error');

  const advancedItems = [
    {
      id: 'preferred_quality',
      type: 'nested',
      label: t('overlay_menu_preferred_quality'),
      value: qualityLabel,
      items: QUALITY_OPTIONS.map((q) => ({
        id: `quality_${q}`,
        type: 'option',
        label: q === 'auto' ? t('overlay_menu_quality_auto') : q,
        isSelected: settings.preferredQuality === q,
        onClick: ({ popBack }) => {
          updateSetting('preferredQuality', q);
          popBack();
        },
      })),
    },
    buildContentRulesMenu(settings),
    {
      ...buildAutoPlayMenu(settings),
      label: t('overlay_menu_autoplay_timing'),
    },
    buildVolumeNormalizationMenu(settings),
    buildDiagnosticsMenu(diagnosticsEnabled),
    buildScreensaverMenu(settings),
  ];

  const items = [
    {
      id: 'playback_header',
      type: 'header',
      label: t('overlay_menu_header_playback'),
    },
    buildForeignPreferenceMenu(settings),
    buildLektorSettingsMenu({
      settings,
      systemVoices,
      onRefreshSystemVoices,
      onToast,
    }),
    buildAutoPlayToggleMenu(settings),
    {
      id: 'library_header',
      type: 'header',
      label: t('overlay_menu_header_library'),
    },
    {
      id: 'watch_history',
      type: 'button',
      icon: 'calendar',
      label: t('overlay_menu_watch_history'),
      onClick: () => {
        onClose?.();
        onNavigate?.({ name: 'watchhistory' });
      },
    },
    {
      id: 'favorites',
      type: 'button',
      icon: 'favorite',
      label: t('overlay_menu_favorites'),
      onClick: () => {
        onClose?.();
        onNavigate?.({ name: 'favorites' });
      },
    },
    buildHiddenTitlesMenu(),
    ...(isDownloadSupported() ? [buildDownloadsMenu({ onNavigate, onClose, onToast })] : []),
    {
      id: 'other_header',
      type: 'header',
      label: t('overlay_menu_header_other'),
    },
    buildLanguageMenu(settings),
    {
      id: 'advanced_settings',
      type: 'nested',
      icon: 'settings',
      label: t('overlay_menu_advanced'),
      items: advancedItems,
    },
  ];

  if (session?.isLoggedIn) {
    items.push({
      id: 'sync_now',
      type: 'button',
      icon: 'swap',
      label: syncLabel,
      onClick: () => triggerSync(),
    });
    items.push({
      id: 'logout',
      type: 'nested',
      label: t('overlay_menu_logout'),
      value: session.username
        ? t('overlay_menu_logged_in_as', session.username)
        : t('overlay_menu_account'),
      items: buildLogoutConfirmItems({
        hasDownloads: downloadsStore.list().length > 0,
        onLogout: ({ removeDownloads }) => {
          analytics.track(AnalyticsEvent.LOGOUT, { removed_downloads: removeDownloads });
          if (removeDownloads) removeAllDownloads().catch(() => {});
          logoutAccount();
          onClose?.();
        },
      }),
    });

    items.push({
      id: 'pair_tv',
      type: 'button',
      label: t('overlay_menu_pair_device'),
      onClick: () => {
        onClose?.();
        onNavigate?.({ name: 'pair' });
      },
    });
  } else {
    items.push({
      id: 'login',
      type: 'button',
      icon: 'login',
      label: t('overlay_menu_login'),
      onClick: () => {
        onClose?.();
        onNavigate?.({ name: 'login' });
      },
    });

    items.push({
      id: 'pair_tv',
      type: 'button',
      label: t('overlay_menu_pair_device'),
      onClick: () => {
        onClose?.();
        onNavigate?.({ name: 'pair' });
      },
    });
  }

  items.push({
    id: 'footer_tmdb',
    type: 'footer',
    label: t('overlay_menu_tmdb_attribution'),
  });

  items.push({
    id: 'footer_version',
    type: 'footer',
    label: t('overlay_menu_app_version', '2.128 (web)'),
  });

  return {
    title: t('overlay_menu_settings'),
    items,
  };
}
