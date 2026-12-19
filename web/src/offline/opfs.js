// Origin Private File System access for downloaded media. Works in pages and workers.

export const DOWNLOADS_DIR = 'downloads';

export function hasOpfs() {
  return typeof navigator !== 'undefined' && typeof navigator.storage?.getDirectory === 'function';
}

export async function downloadsDir() {
  const root = await navigator.storage.getDirectory();
  return root.getDirectoryHandle(DOWNLOADS_DIR, { create: true });
}

/** File names are derived from the download id and never come from the network. */
export function opfsNameFor(id, ext) {
  const safeId = String(id).replace(/[^a-zA-Z0-9_-]/g, '_');
  const safeExt = String(ext || 'bin').replace(/[^a-z0-9]/gi, '').slice(0, 5) || 'bin';
  return `${safeId}.${safeExt}`;
}

export async function getDownloadedFile(name) {
  const dir = await downloadsDir();
  const handle = await dir.getFileHandle(name);
  return handle.getFile();
}

export async function deleteDownloadedFile(name) {
  if (!name || !hasOpfs()) return false;
  try {
    const dir = await downloadsDir();
    await dir.removeEntry(name);
    return true;
  } catch {
    return false;
  }
}

/** Every file in the downloads folder with its size; used to clean up files without a record. */
export async function listDownloadedFiles() {
  if (!hasOpfs()) return [];
  const dir = await downloadsDir();
  const out = [];
  for await (const [name, handle] of dir.entries()) {
    if (handle.kind !== 'file') continue;
    try {
      const file = await handle.getFile();
      out.push({ name, size: file.size });
    } catch {
      out.push({ name, size: 0 });
    }
  }
  return out;
}

/**
 * Whether this browser has what the download engine needs. `createSyncAccessHandle` only exists
 * inside dedicated workers, so the page cannot see it; the worker confirms it (see workerRunner).
 */
export function isDownloadSupported() {
  return hasOpfs() && typeof Worker !== 'undefined' && typeof FileSystemFileHandle !== 'undefined';
}
