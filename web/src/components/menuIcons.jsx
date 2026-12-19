import React from 'react';
import {
  IconBlock,
  IconBookmark,
  IconBookmarkBorder,
  IconCalendar,
  IconCheck,
  IconDelete,
  IconDownload,
  IconDownloadDone,
  IconFavorite,
  IconFavoriteBorder,
  IconInfo,
  IconLogin,
  IconMoreHoriz,
  IconReplay,
  IconSettings,
  IconSwap,
  IconVisibilityOff,
} from './Icons.jsx';

// Menu builders are plain JS modules, so they name an icon and the overlay renders it.
const MENU_ICONS = {
  block: IconBlock,
  bookmark: IconBookmark,
  bookmark_border: IconBookmarkBorder,
  calendar: IconCalendar,
  check: IconCheck,
  delete: IconDelete,
  download: IconDownload,
  download_done: IconDownloadDone,
  favorite: IconFavorite,
  favorite_border: IconFavoriteBorder,
  info: IconInfo,
  login: IconLogin,
  more: IconMoreHoriz,
  replay: IconReplay,
  settings: IconSettings,
  swap: IconSwap,
  visibility_off: IconVisibilityOff,
};

export function renderMenuIcon(name, size = 20) {
  const Icon = typeof name === 'string' ? MENU_ICONS[name] : name;
  return Icon ? <Icon size={size} /> : null;
}
