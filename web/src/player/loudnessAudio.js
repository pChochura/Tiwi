import { diag } from '../telemetry/telemetry.js';
import { HOP_MS } from '../data/api/speechSync.js';

export function canNormalizeSource(source, useProxy, hlsSupported, origin) {
  if (!source?.url || !origin) return false;
  const url = String(source.url).toLowerCase();
  if (hlsSupported && (url.includes('.m3u8') || url.includes('m3u8-proxy') || url.includes('/hls/'))) {
    return true;
  }
  if (useProxy) return true;
  try {
    const parsed = new URL(source.url, origin);
    return parsed.origin === origin && parsed.pathname === '/api/proxy';
  } catch {
    return false;
  }
}

class LoudnessBindingError extends Error {
  constructor(cause) {
    super('Audio output must be reinitialized', { cause });
    this.name = 'LoudnessBindingError';
  }
}

async function resumeContext(context) {
  let timeout;
  try {
    await Promise.race([
      context.resume(),
      new Promise((_, reject) => {
        timeout = setTimeout(() => reject(new Error('Audio context did not start')), 5000);
      }),
    ]);
  } finally {
    clearTimeout(timeout);
  }
  if (context.state !== 'running') throw new Error('Audio context did not start');
}

/** `onSpeechLoudness(mediaMs, loudnessDb)` gets the loudness of the speech band for every 50 ms heard. */
export function createLoudnessController(video, supported, onUnavailable, onSpeechLoudness) {
  let graph = null;
  let pending = null;
  let enabled = false;
  let disposed = false;
  let recovering = false;
  let volume = video.volume;

  async function start() {
    if (!supported) throw new Error('Source cannot be processed safely');
    const AudioContextClass = window.AudioContext || window.webkitAudioContext;
    if (!AudioContextClass || typeof AudioWorkletNode === 'undefined') {
      throw new Error('AudioWorklet is unavailable');
    }
    const context = new AudioContextClass();
    let source;
    try {
      await context.audioWorklet.addModule('/loudness-worklet.js');
      await resumeContext(context);
      if (disposed || !enabled) {
        await context.close();
        return false;
      }
      const processor = new AudioWorkletNode(context, 'tiwi-loudness');
      processor.onprocessorerror = () => {
        if (!disposed) onUnavailable(new LoudnessBindingError(new Error('Audio worklet failed')));
      };
      processor.port.onmessage = ({ data }) => {
        if (data.type !== 'speech' || video.paused || video.seeking) return;
        // The measured sound has just ended, so its middle lies half a step back.
        onSpeechLoudness?.(video.currentTime * 1000 - (HOP_MS / 2) * video.playbackRate, data.loudnessDb);
      };
      const duck = context.createGain();
      duck.gain.value = volume;
      processor.connect(duck).connect(context.destination);
      source = context.createMediaElementSource(video);
      source.connect(processor);
      video.volume = 1;
      graph = { context, processor, duck };
      context.onstatechange = () => {
        if (disposed || recovering || (context.state !== 'suspended' && context.state !== 'interrupted')) return;
        recovering = true;
        resumeContext(context).catch((error) => {
          if (!disposed) onUnavailable(new LoudnessBindingError(error));
        }).finally(() => { recovering = false; });
      };
      return true;
    } catch (error) {
      await context.close();
      if (source) throw new LoudnessBindingError(error);
      throw error;
    }
  }

  const controller = {
    isBound() {
      return graph !== null;
    },
    setEnabled(value) {
      enabled = value;
      if (graph?.processor) {
        graph.processor.port.postMessage({ type: 'enabled', enabled });
      } else if (enabled && !pending && !graph) {
        pending = start()
          .then((started) => {
            pending = null;
            if (!started && enabled && !disposed) controller.setEnabled(true);
          })
          .catch((error) => {
            pending = null;
            if (!disposed) onUnavailable(error);
          });
      }
    },
    setDucking(value) {
      volume = value;
      if (graph?.duck) graph.duck.gain.value = value;
      else video.volume = value;
    },
    reset() {
      graph?.processor?.port.postMessage({ type: 'reset' });
    },
    dispose() {
      disposed = true;
      if (graph) {
        graph.context.onstatechange = null;
        graph.context.close().catch((error) => diag.w('[Player] Audio cleanup failed', error));
      }
    },
  };
  return controller;
}
