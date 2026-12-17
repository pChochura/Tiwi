import { t } from '../i18n/index.js';

/** Maps known server messages to localized strings; unknown messages are shown as sent. */
export function authErrorText(message) {
  const raw = String(message || '').trim();
  const normalized = raw.toLowerCase();
  if (!normalized) return t('login_error_server');
  if (normalized.includes('already taken') || normalized.includes('already exists')) {
    return t('login_error_username_taken');
  }
  if (normalized.includes('invalid credentials') || normalized.includes('invalid username or password')) {
    return t('login_error_invalid_credentials');
  }
  return raw;
}
