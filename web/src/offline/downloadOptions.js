import { t } from '../i18n/index.js';
import { addDownloadOptionProvider } from './downloadUi.js';
import { DEFAULT_SUBTITLE_LANGS } from './subtitleDownloader.js';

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

let installed = false;
export function installDownloadOptions() {
  if (installed) return;
  installed = true;
  addDownloadOptionProvider(subtitleOptionItems);
}
