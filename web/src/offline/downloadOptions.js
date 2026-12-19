import { t } from '../i18n/index.js';
import { addDownloadOptionProvider } from './downloadUi.js';
import { DEFAULT_SUBTITLE_LANGS } from './subtitleDownloader.js';
import { settingsStore } from '../data/local/settingsStore.js';
import { getLektorVoiceById } from '../data/models/lektorModels.js';
import { isDownloadableVoice, lektorOptionsFromSettings } from './lektorPlan.js';

// Toggles shown in the download source chooser. Each returns overlay menu items.

/** Subtitles are saved unless the user turns them off. */
export function subtitleOptionItems({ options, setOptions }) {
  const enabled = options.subtitles !== false;
  return [
    {
      id: 'dl_opt_subtitles',
      type: 'option',
      label: t('download_option_subtitles'),
      value: enabled ? DEFAULT_SUBTITLE_LANGS.map((l) => l.toUpperCase()).join(', ') : t('download_option_off'),
      isSelected: enabled,
      onClick: () => setOptions({ subtitles: !enabled, subtitleLangs: DEFAULT_SUBTITLE_LANGS }),
    },
  ];
}

/**
 * Voice-over toggle: renders the Edge voice from the Lektor settings. On by default when the user
 * watches with Lektor. Other voices (Piper, system) are not pre-rendered.
 */
export function lektorOptionItems({ options, setOptions }, settings = settingsStore.get()) {
  const voice = getLektorVoiceById(settings.lektorVoice);
  const downloadable = isDownloadableVoice(settings.lektorVoice);
  const enabled = downloadable && (options.lektor === undefined ? Boolean(settings.lektorEnabled) : Boolean(options.lektor));
  if (options.lektor === undefined && enabled) {
    // Make the default explicit so the download gets the voice settings it was shown with
    queueMicrotask(() => setOptions({ lektor: lektorOptionsFromSettings(settings) }));
  }
  return [
    {
      id: 'dl_opt_lektor',
      type: 'option',
      label: t('download_option_lektor'),
      value: downloadable
        ? enabled
          ? t('download_option_lektor_value', voice.displayName.replace(/\s*\(online\)\s*$/i, ''))
          : t('download_option_off')
        : t('download_option_lektor_unavailable'),
      isSelected: enabled,
      disabled: !downloadable,
      onClick: () => setOptions({ lektor: enabled ? null : lektorOptionsFromSettings(settings) }),
    },
  ];
}

let installed = false;
export function installDownloadOptions() {
  if (installed) return;
  installed = true;
  addDownloadOptionProvider(subtitleOptionItems);
  addDownloadOptionProvider((ctx) => lektorOptionItems(ctx));
}
