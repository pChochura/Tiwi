import { createPersistedStore } from './createStore.js';

/** Whether trailers in the feed play muted (the default). Kept on this device only. */
export const discoverMutedStore = createPersistedStore('tiwi_discover_muted', true, (v) => v !== false);
