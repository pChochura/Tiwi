/**
 * Lines subtitles up with the speech that is really heard. While the video plays, the audio tap reports the
 * loudness of the speech band for every 50 ms of media time; the subtitle timing is then slid over it to find
 * the shift where lines and speech coincide. Unlike a reference subtitle, this cannot belong to another
 * release. The Kotlin twin lives in core/player/.../lektor/alignment/SpeechSync.kt; keep both in lockstep.
 *
 * The limits below were tuned on full-length films with known subtitle timing.
 */
export const HOP_MS = 50;
/** Only the last minutes before the newest sound count, so drift and cuts are followed. */
const WINDOW_HOPS = (7 * 60_000) / HOP_MS;
const MIN_HEARD_HOPS = 120_000 / HOP_MS;
const MIN_LINES = 8;
/** How far from the timing in use the search goes. */
const MAX_LAG_HOPS = 30_000 / HOP_MS;
const COARSE_STEP = 3;
/** Loudness is judged against its surroundings, which removes music, effects and the recording level. */
const LOCAL_RADIUS_HOPS = 2_000 / HOP_MS;
const NOISE_VARIANCE = 9;
/** Shifts closer than this to the best one belong to the same peak. */
const PEAK_RADIUS_HOPS = 1_000 / HOP_MS;
/** How far the best shift must stand out from every other one, in standard deviations. */
const MIN_MARGIN = 2.5;
/** False peaks are spread over the whole range, so one next to the timing in use needs less evidence. */
const MIN_MARGIN_NEARBY = 1.5;
const NEARBY_MS = 2_500;
/** A timing counts only once two estimates, with this much new sound in between, agree on it. */
const MIN_NEW_HOPS = 15_000 / HOP_MS;
const AGREEMENT_MS = 300;
const MAX_HOPS = (12 * 3_600_000) / HOP_MS;
const FPS_RATIOS = [1, 25 / 23.976, 23.976 / 25];

const sameRatio = (a, b) => Math.abs(a - b) < 0.005;

export function createSpeechSync() {
  /** Loudness in dB by hop of media time; NaN where nothing has been heard. */
  let heard = new Float32Array(0);
  let lastHop = -1;
  let addedHops = 0;
  let previous = null;

  /** Heard hops of the window with their loudness relative to the surroundings. */
  function hear() {
    const first = Math.max(0, lastHop + 1 - WINDOW_HOPS);
    const size = lastHop + 1 - first;
    const count = new Float64Array(size + 1);
    const sum = new Float64Array(size + 1);
    const squares = new Float64Array(size + 1);
    for (let i = 0; i < size; i++) {
      const value = heard[first + i];
      const known = !Number.isNaN(value);
      count[i + 1] = count[i] + (known ? 1 : 0);
      sum[i + 1] = sum[i] + (known ? value : 0);
      squares[i + 1] = squares[i] + (known ? value * value : 0);
    }
    const hops = new Int32Array(count[size]);
    const values = new Float32Array(count[size]);
    let energy = 0;
    let n = 0;
    for (let i = 0; i < size; i++) {
      const value = heard[first + i];
      if (Number.isNaN(value)) continue;
      const from = Math.max(0, i - LOCAL_RADIUS_HOPS);
      const to = Math.min(size, i + LOCAL_RADIUS_HOPS);
      const c = count[to] - count[from];
      const mean = (sum[to] - sum[from]) / c;
      const variance = Math.max(0, (squares[to] - squares[from]) / c - mean * mean);
      hops[n] = i;
      values[n] = Math.max(-2, Math.min(2, (value - mean) / Math.sqrt(variance + NOISE_VARIANCE)));
      energy += values[n] * values[n];
      n++;
    }
    return { first, size, hops, values, energy };
  }

  function bestShift({ first, size, hops, values, energy }, lines, offsetMs, ratio) {
    // mask[i + MAX_LAG_HOPS]: whether a line is shown at hop `first + i` with the offset in use.
    const mask = new Uint8Array(size + 2 * MAX_LAG_HOPS);
    let lineCount = 0;
    for (const line of lines) {
      const from = Math.round((line.startMs * ratio + offsetMs) / HOP_MS) - first;
      const to = Math.round((line.endMs * ratio + offsetMs) / HOP_MS) - first;
      if (to > 0 && from < size) lineCount++;
      const end = Math.min(mask.length, to + MAX_LAG_HOPS);
      for (let i = Math.max(0, from + MAX_LAG_HOPS); i < end; i++) mask[i] = 1;
    }
    if (lineCount < MIN_LINES || energy <= 0) return null;

    const minShown = hops.length * 0.02;
    const scoreAt = (lag) => {
      let match = 0;
      let shown = 0;
      const shift = MAX_LAG_HOPS - lag;
      for (let k = 0; k < hops.length; k++) {
        if (mask[hops[k] + shift]) {
          match += values[k];
          shown++;
        }
      }
      return shown < minShown ? 0 : match / Math.sqrt(shown * energy);
    };

    const scores = [];
    let best = -Infinity;
    let bestLag = 0;
    const consider = (lag) => {
      const score = scoreAt(lag);
      if (score > best) {
        best = score;
        bestLag = lag;
      }
      return score;
    };
    for (let lag = -MAX_LAG_HOPS; lag <= MAX_LAG_HOPS; lag += COARSE_STEP) scores.push(consider(lag));
    const coarseLag = bestLag;
    for (let d = 1; d < COARSE_STEP; d++) {
      if (coarseLag - d >= -MAX_LAG_HOPS) consider(coarseLag - d);
      if (coarseLag + d <= MAX_LAG_HOPS) consider(coarseLag + d);
    }

    let n = 0;
    let sum = 0;
    let squares = 0;
    let second = -Infinity;
    scores.forEach((score, i) => {
      if (Math.abs(i * COARSE_STEP - MAX_LAG_HOPS - bestLag) <= PEAK_RADIUS_HOPS) return;
      n++;
      sum += score;
      squares += score * score;
      if (score > second) second = score;
    });
    const mean = sum / n;
    const deviation = Math.sqrt(Math.max(1e-12, squares / n - mean * mean));
    return { offsetMs: offsetMs + bestLag * HOP_MS, fpsScale: ratio, score: best, margin: (best - second) / deviation };
  }

  function estimate(input, lines, offsetMs, fpsScale) {
    let found = null;
    for (const ratio of [fpsScale, ...FPS_RATIOS.filter((r) => !sameRatio(r, fpsScale))]) {
      const shift = bestShift(input, lines, offsetMs, ratio);
      if (!shift) continue;
      const nearby = ratio === fpsScale && Math.abs(shift.offsetMs - offsetMs) <= NEARBY_MS;
      if (shift.margin < (nearby ? MIN_MARGIN_NEARBY : MIN_MARGIN)) continue;
      if (!found || shift.score > found.score) found = shift;
    }
    return found;
  }

  return {
    /** Adds the loudness (dB) of the speech band in the 50 ms around `mediaMs`. */
    add(mediaMs, loudnessDb) {
      const hop = Math.floor(mediaMs / HOP_MS);
      if (!(hop >= 0 && hop < MAX_HOPS) || !Number.isFinite(loudnessDb)) return;
      if (hop >= heard.length) {
        const grown = new Float32Array(Math.max(hop + 1, heard.length * 2, WINDOW_HOPS)).fill(NaN);
        grown.set(heard);
        heard = grown;
      }
      heard[hop] = loudnessDb;
      lastHop = hop;
      addedHops++;
    },
    /**
     * The timing `{ offsetMs, fpsScale }` that fits the sound heard so far, or null while it is not certain.
     * Meant to be called every 20 seconds or so.
     *
     * @param lines spoken cues in the time of the subtitle file; pass the same array for the same subtitle
     */
    align(lines, offsetMs, fpsScale) {
      if (previous && previous.lines !== lines) previous = null;
      if (addedHops < MIN_HEARD_HOPS || (previous && addedHops - previous.addedHops < MIN_NEW_HOPS)) return null;
      const input = hear();
      if (input.hops.length < MIN_HEARD_HOPS) return null;
      const found = estimate(input, lines, offsetMs, fpsScale);
      const agrees =
        found &&
        previous?.found &&
        sameRatio(found.fpsScale, previous.found.fpsScale) &&
        Math.abs(found.offsetMs - previous.found.offsetMs) <= AGREEMENT_MS;
      previous = { lines, addedHops, found };
      return agrees ? { offsetMs: found.offsetMs, fpsScale: found.fpsScale } : null;
    },
  };
}
