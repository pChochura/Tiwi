import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { authErrorText } from '../src/screens/authErrors.js';
import { t } from '../src/i18n/index.js';

describe('authErrorText', () => {
  it('localizes the username-taken message', () => {
    assert.equal(authErrorText('Username is already taken'), t('login_error_username_taken'));
  });
  it('falls back for empty and passes unknown messages through', () => {
    assert.equal(authErrorText(''), t('login_error_server'));
    assert.equal(authErrorText('Something odd'), 'Something odd');
  });
});
