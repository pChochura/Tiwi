// Page side of download notifications: permission, showing through the service worker, and the
// notification buttons coming back.

export function notificationsSupported() {
  return typeof window !== 'undefined' && 'Notification' in window && 'serviceWorker' in navigator;
}

export function notificationPermission() {
  return notificationsSupported() ? Notification.permission : 'unsupported';
}

let asked = false;
/** Asks once per session, only from a user action (the first download). */
export async function requestNotificationPermission() {
  if (!notificationsSupported() || Notification.permission !== 'default' || asked) return notificationPermission();
  asked = true;
  try {
    return await Notification.requestPermission();
  } catch {
    return notificationPermission();
  }
}

async function registration() {
  if (!notificationsSupported()) return null;
  try {
    return await navigator.serviceWorker.ready;
  } catch {
    return null;
  }
}

export async function showSystemNotification(title, options) {
  if (notificationPermission() !== 'granted') return;
  const reg = await registration();
  try {
    await reg?.showNotification(title, options);
  } catch {
    // notifications are best effort
  }
}

export async function closeSystemNotification(tag) {
  const reg = await registration();
  try {
    const list = (await reg?.getNotifications({ tag })) || [];
    list.forEach((n) => n.close());
  } catch {
    // nothing to close
  }
}

/** Buttons pressed on a notification arrive as messages from the service worker. */
export function onNotificationAction(handler) {
  if (!notificationsSupported()) return () => {};
  const listener = (event) => {
    const msg = event.data || {};
    if (msg.type === 'DOWNLOAD_NOTIFICATION_ACTION') handler(msg);
  };
  navigator.serviceWorker.addEventListener('message', listener);
  return () => navigator.serviceWorker.removeEventListener('message', listener);
}

export function isDocumentHidden() {
  return typeof document !== 'undefined' && document.visibilityState === 'hidden';
}
