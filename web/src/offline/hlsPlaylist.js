// HLS playlist parsing and rebuilding for offline copies. Pure functions, no I/O.

/** Parses `KEY=VALUE,KEY="quoted, value"` attribute lists. */
export function parseAttributes(text) {
  const out = {};
  const re = /([A-Z0-9-]+)=("[^"]*"|[^,]*)/g;
  let m;
  while ((m = re.exec(text)) !== null) {
    let value = m[2];
    if (value.startsWith('"') && value.endsWith('"')) value = value.slice(1, -1);
    out[m[1]] = value;
  }
  return out;
}

function resolve(uri, baseUrl) {
  try {
    return new URL(uri, baseUrl).toString();
  } catch {
    return uri;
  }
}

function parseByteRange(value, previousEnd) {
  const m = /^(\d+)(?:@(\d+))?$/.exec(String(value || '').trim());
  if (!m) return null;
  const length = Number(m[1]);
  const start = m[2] !== undefined ? Number(m[2]) : previousEnd;
  return { start, end: start + length - 1 };
}

export function isMasterPlaylist(text) {
  return /#EXT-X-STREAM-INF/i.test(text);
}

export function parseMasterPlaylist(text, baseUrl) {
  const lines = String(text).split(/\r?\n/).map((l) => l.trim());
  const variants = [];
  const media = [];
  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i];
    if (line.startsWith('#EXT-X-STREAM-INF:')) {
      const attrs = parseAttributes(line.slice('#EXT-X-STREAM-INF:'.length));
      let uri = '';
      for (let j = i + 1; j < lines.length; j += 1) {
        if (lines[j] && !lines[j].startsWith('#')) {
          uri = lines[j];
          i = j;
          break;
        }
      }
      if (!uri) continue;
      const height = Number(/x(\d+)/.exec(attrs.RESOLUTION || '')?.[1]) || 0;
      variants.push({
        uri: resolve(uri, baseUrl),
        bandwidth: Number(attrs['AVERAGE-BANDWIDTH'] || attrs.BANDWIDTH) || 0,
        peakBandwidth: Number(attrs.BANDWIDTH) || 0,
        resolution: attrs.RESOLUTION || '',
        height,
        codecs: attrs.CODECS || '',
        audioGroup: attrs.AUDIO || '',
        frameRate: attrs['FRAME-RATE'] || '',
      });
    } else if (line.startsWith('#EXT-X-MEDIA:')) {
      const attrs = parseAttributes(line.slice('#EXT-X-MEDIA:'.length));
      media.push({
        type: attrs.TYPE || '',
        groupId: attrs['GROUP-ID'] || '',
        name: attrs.NAME || '',
        language: attrs.LANGUAGE || '',
        isDefault: attrs.DEFAULT === 'YES',
        uri: attrs.URI ? resolve(attrs.URI, baseUrl) : '',
      });
    }
  }
  return { variants, media };
}

/**
 * @returns { targetDuration, endList, segments: [{ uri, duration, range, keyIndex, mapIndex, discontinuity }],
 *            keys: [{ method, uri, iv, keyFormat }], maps: [{ uri, range }], encryptedWithDrm }
 */
export function parseMediaPlaylist(text, baseUrl) {
  const lines = String(text).split(/\r?\n/).map((l) => l.trim());
  const segments = [];
  const keys = [];
  const maps = [];
  let targetDuration = 0;
  let endList = false;
  let pendingDuration = null;
  let pendingRange = null;
  let pendingDiscontinuity = false;
  let currentKey = -1;
  let currentMap = -1;
  let lastRangeEnd = 0;
  let encryptedWithDrm = false;

  for (const line of lines) {
    if (!line) continue;
    if (line.startsWith('#EXT-X-TARGETDURATION:')) {
      targetDuration = Number(line.split(':')[1]) || 0;
    } else if (line.startsWith('#EXTINF:')) {
      pendingDuration = Number.parseFloat(line.slice(8)) || 0;
    } else if (line.startsWith('#EXT-X-BYTERANGE:')) {
      pendingRange = parseByteRange(line.slice('#EXT-X-BYTERANGE:'.length), lastRangeEnd);
    } else if (line.startsWith('#EXT-X-DISCONTINUITY') && !line.startsWith('#EXT-X-DISCONTINUITY-SEQUENCE')) {
      pendingDiscontinuity = true;
    } else if (line.startsWith('#EXT-X-KEY:')) {
      const attrs = parseAttributes(line.slice('#EXT-X-KEY:'.length));
      const method = (attrs.METHOD || 'NONE').toUpperCase();
      const keyFormat = attrs.KEYFORMAT || 'identity';
      if (method === 'NONE') {
        currentKey = -1;
      } else {
        if (method !== 'AES-128' || keyFormat !== 'identity') encryptedWithDrm = true;
        keys.push({ method, uri: attrs.URI ? resolve(attrs.URI, baseUrl) : '', iv: attrs.IV || '', keyFormat });
        currentKey = keys.length - 1;
      }
    } else if (line.startsWith('#EXT-X-MAP:')) {
      const attrs = parseAttributes(line.slice('#EXT-X-MAP:'.length));
      const range = attrs.BYTERANGE ? parseByteRange(attrs.BYTERANGE, 0) : null;
      maps.push({ uri: resolve(attrs.URI || '', baseUrl), range });
      currentMap = maps.length - 1;
    } else if (line.startsWith('#EXT-X-ENDLIST')) {
      endList = true;
    } else if (!line.startsWith('#')) {
      if (pendingDuration === null) continue;
      segments.push({
        uri: resolve(line, baseUrl),
        duration: pendingDuration,
        range: pendingRange,
        keyIndex: currentKey,
        mapIndex: currentMap,
        discontinuity: pendingDiscontinuity,
      });
      if (pendingRange) lastRangeEnd = pendingRange.end + 1;
      pendingDuration = null;
      pendingRange = null;
      pendingDiscontinuity = false;
    }
  }
  return { targetDuration, endList, segments, keys, maps, encryptedWithDrm };
}

/**
 * The variant to save: the one matching the chosen source's resolution, else the best one not
 * above the preferred height, else the smallest. Equal heights prefer the higher bitrate.
 */
export function pickVariant(variants, targetHeight = 0) {
  if (!variants || variants.length === 0) return null;
  const sorted = [...variants].sort((a, b) => b.height - a.height || b.bandwidth - a.bandwidth);
  if (!(targetHeight > 0)) return sorted[0];
  const fit = sorted.find((v) => v.height > 0 && v.height <= targetHeight);
  if (fit) return fit;
  const unknownHeight = sorted.find((v) => v.height === 0);
  return unknownHeight || sorted[sorted.length - 1];
}

/** Default (else first) audio rendition with its own playlist, for the chosen variant. */
export function pickAudioRendition(media, groupId) {
  if (!groupId) return null;
  const group = media.filter((m) => m.type === 'AUDIO' && m.groupId === groupId && m.uri);
  return group.find((m) => m.isDefault) || group[0] || null;
}

export function playlistDuration(segments) {
  return segments.reduce((sum, s) => sum + (s.duration || 0), 0);
}

/** Rebuilds a media playlist whose URIs point at the offline copy (`uriFor(kind, index)`). */
export function buildOfflineMediaPlaylist(track, uriFor) {
  const lines = ['#EXTM3U', '#EXT-X-VERSION:6', `#EXT-X-TARGETDURATION:${Math.max(1, Math.ceil(track.targetDuration || 0))}`];
  lines.push('#EXT-X-MEDIA-SEQUENCE:0', '#EXT-X-PLAYLIST-TYPE:VOD');
  let lastKey = -1;
  let lastMap = -1;
  track.segments.forEach((seg, i) => {
    if (seg.discontinuity) lines.push('#EXT-X-DISCONTINUITY');
    if (seg.mapIndex !== lastMap && seg.mapIndex >= 0) {
      lines.push(`#EXT-X-MAP:URI="${uriFor('map', seg.mapIndex)}"`);
      lastMap = seg.mapIndex;
    }
    if (seg.keyIndex !== lastKey) {
      if (seg.keyIndex < 0) lines.push('#EXT-X-KEY:METHOD=NONE');
      else {
        const key = track.keys[seg.keyIndex];
        lines.push(`#EXT-X-KEY:METHOD=AES-128,URI="${uriFor('key', seg.keyIndex)}"${key.iv ? `,IV=${key.iv}` : ''}`);
      }
      lastKey = seg.keyIndex;
    }
    lines.push(`#EXTINF:${seg.duration.toFixed(3)},`, uriFor('seg', i));
  });
  lines.push('#EXT-X-ENDLIST', '');
  return lines.join('\n');
}

export function buildOfflineMasterPlaylist({ variant, audioName = null, videoUri, audioUri = null }) {
  const lines = ['#EXTM3U', '#EXT-X-VERSION:6'];
  const attrs = [`BANDWIDTH=${variant?.peakBandwidth || variant?.bandwidth || 1}`];
  if (variant?.resolution) attrs.push(`RESOLUTION=${variant.resolution}`);
  if (variant?.codecs) attrs.push(`CODECS="${variant.codecs}"`);
  if (audioUri) {
    lines.push(`#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="${(audioName || 'audio').replace(/"/g, "'")}",DEFAULT=YES,AUTOSELECT=YES,URI="${audioUri}"`);
    attrs.push('AUDIO="aud"');
  }
  lines.push(`#EXT-X-STREAM-INF:${attrs.join(',')}`, videoUri, '');
  return lines.join('\n');
}
