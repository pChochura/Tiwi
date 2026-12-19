import { DEFAULT_CHUNK_BYTES, extensionFor } from './chunkPlanner.js';
import { opfsNameFor } from './opfs.js';

export const FILE_PARALLEL_REQUESTS = 2;

/** Worker job for a single-file source: ranged and resumable when possible, else one stream. */
export function fileJobFor(record) {
  const media = record.media || {};
  const ranged = media.acceptsRanges && media.totalBytes > 0;
  return {
    mode: ranged ? 'ranged' : 'stream',
    url: media.downloadUrl,
    opfsName: media.opfsName,
    total: media.totalBytes || 0,
    from: ranged ? media.writtenBytes || 0 : 0,
    chunkBytes: DEFAULT_CHUNK_BYTES,
    parallel: FILE_PARALLEL_REQUESTS,
  };
}

export const fileEngine = {
  protocol: 'file',
  prepare(record) {
    if (record.media?.opfsName) return null;
    const ext = extensionFor(record.media?.mime, record.source?.url);
    return { media: { opfsName: opfsNameFor(record.id, ext), ext } };
  },
  async download(record, ctx) {
    await ctx.runWorker(fileJobFor(record), (event) => {
      if (event.type === 'progress') {
        ctx.progress({ writtenBytes: event.contiguous, totalBytes: event.total || record.media.totalBytes, bytesDelta: event.bytesDelta || 0 });
      }
    });
  },
};
