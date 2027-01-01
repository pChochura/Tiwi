import test from 'node:test';
import assert from 'node:assert/strict';
import { canNormalizeSource, createLoudnessController } from '../src/player/loudnessAudio.js';

let Worklet;
globalThis.sampleRate = 1000;
globalThis.AudioWorkletProcessor = class {
  constructor() { this.port = { postMessage: (data) => this.posted?.push(data) }; }
};
globalThis.registerProcessor = (_name, processor) => { Worklet = processor; };
await import('../public/loudness-worklet.js');

function second(processor, amplitude) {
  const samples = Float32Array.from({ length: 1000 }, (_, i) =>
    amplitude * Math.sin(2 * Math.PI * i / 20));
  const output = [new Float32Array(1000), new Float32Array(1000)];
  processor.process([[samples, samples]], [output]);
  return {
    rms: Math.sqrt(output[0].reduce((sum, value) => sum + value * value, 0) / 1000),
    peak: Math.max(...output[0].map(Math.abs)),
  };
}

test('worklet gradually matches loudness without boosting silence or clipping peaks', () => {
  const quiet = new Worklet();
  const loud = new Worklet();
  for (let i = 0; i < 20; i++) second(quiet, 0);
  assert.ok(second(quiet, 0.1).rms < 0.075);
  for (let i = 0; i < 30; i++) {
    second(quiet, 0.1);
    second(loud, 0.4);
  }
  const quietRms = second(quiet, 0.1).rms;
  const loudRms = second(loud, 0.4).rms;
  assert.ok(loudRms / quietRms < 1.15);
  assert.ok(second(quiet, 1).peak <= 0.981);
  quiet.port.onmessage({ data: { type: 'reset' } });
  assert.ok(second(quiet, 0.1).rms > 0.069);
  quiet.port.onmessage({ data: { type: 'enabled', enabled: false } });
  assert.ok(second(quiet, 0.4).rms > 0.28);
});

test('worklet reports the loudness of the speech band every 50 ms', () => {
  // 48 kHz needs its own instance: the filters are built from the global sample rate
  globalThis.sampleRate = 48_000;
  const loudness = (hz, channelCount, only = null) => {
    const processor = new Worklet();
    processor.posted = [];
    const tone = Float32Array.from({ length: 48_000 }, (_, i) => 0.305 * Math.sin((2 * Math.PI * hz * i) / 48_000));
    const silence = new Float32Array(48_000);
    const input = Array.from({ length: channelCount }, (_, c) => (only === null || only === c ? tone : silence));
    processor.process([input], [input.map(() => new Float32Array(48_000))]);
    assert.equal(processor.posted.length, 20);
    return processor.posted.at(-1).loudnessDb;
  };
  try {
    const speech = loudness(1_000, 2);
    assert.ok(Math.abs(speech + 13.3) < 0.5, `${speech}`);
    assert.ok(loudness(50, 2) < speech - 25);
    assert.ok(loudness(15_000, 2) < speech - 25);
    assert.ok(loudness(1_000, 6, 2) > loudness(1_000, 6, 0) + 50);
  } finally {
    globalThis.sampleRate = 1000;
  }
});

test('only HLS through hls.js or the app proxy is processed', () => {
  const origin = 'https://app.test';
  assert.equal(canNormalizeSource({ url: 'https://cdn.test/a.m3u8' }, false, true, origin), true);
  assert.equal(canNormalizeSource({ url: 'https://cdn.test/a.m3u8' }, false, false, origin), false);
  assert.equal(canNormalizeSource({ url: 'https://cdn.test/a.mp4' }, false, true, origin), false);
  assert.equal(canNormalizeSource({ url: 'https://cdn.test/a.mp4' }, true, true, origin), true);
  assert.equal(canNormalizeSource({ url: '/video.mp4' }, false, true, origin), false);
  assert.equal(canNormalizeSource({ url: '/api/proxy?url=x' }, false, true, origin), true);
});

test('controller leaves unsupported audio untouched and reports why', async () => {
  const video = { volume: 0.5 };
  const errors = [];
  const controller = createLoudnessController(video, false, (error) => errors.push(error));
  controller.setEnabled(true);
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(video.volume, 0.5);
  assert.match(errors[0].message, /safely/);
  controller.dispose();
});

test('controller keeps ducking after normalization and bypasses when disabled', async () => {
  const messages = [];
  let context;
  let processor;
  globalThis.window = {
    AudioContext: class {
      constructor() {
        context = this;
        this.state = 'running';
        this.destination = {};
        this.audioWorklet = { addModule: async () => {} };
      }
      async resume() {}
      async close() { this.closed = true; }
      createGain() { this.duck = { gain: { value: 1 }, connect: () => {} }; return this.duck; }
      createMediaElementSource() { return { connect: () => {} }; }
    },
  };
  globalThis.AudioWorkletNode = class {
    constructor() { processor = this; this.port = { postMessage: (message) => messages.push(message) }; }
    connect(duck) { return duck; }
  };
  const video = { volume: 0.4 };
  const errors = [];
  const controller = createLoudnessController(video, true, (error) => errors.push(error));
  controller.setEnabled(true);
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(video.volume, 1);
  assert.equal(controller.isBound(), true);
  assert.equal(context.duck.gain.value, 0.4);
  controller.setDucking(0.7);
  assert.equal(context.duck.gain.value, 0.7);
  controller.setEnabled(false);
  assert.deepEqual(messages.at(-1), { type: 'enabled', enabled: false });
  processor.onprocessorerror();
  assert.equal(errors[0]?.name, 'LoudnessBindingError');
  context.resume = async () => { throw new Error('interrupted'); };
  context.state = 'suspended';
  context.onstatechange();
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(errors[1]?.name, 'LoudnessBindingError');
  controller.dispose();
  assert.equal(context.closed, true);
  delete globalThis.window;
  delete globalThis.AudioWorkletNode;
});

test('worklet setup failure does not capture the media element', async () => {
  let captured = false;
  let closed = false;
  globalThis.window = {
    AudioContext: class {
      constructor() { this.audioWorklet = { addModule: async () => { throw new Error('load failed'); } }; }
      async close() { closed = true; }
      createMediaElementSource() { captured = true; }
    },
  };
  globalThis.AudioWorkletNode = class {};
  const video = { volume: 0.6 };
  const errors = [];
  const controller = createLoudnessController(video, true, (error) => errors.push(error));
  controller.setEnabled(true);
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(captured, false);
  assert.equal(video.volume, 0.6);
  assert.equal(closed, true);
  assert.match(errors[0].message, /load failed/);
  controller.dispose();
  delete globalThis.window;
  delete globalThis.AudioWorkletNode;
});

test('binding failure requests media element replacement', async () => {
  let closed = false;
  globalThis.window = {
    AudioContext: class {
      constructor() {
        this.state = 'running';
        this.destination = {};
        this.audioWorklet = { addModule: async () => {} };
      }
      async resume() {}
      async close() { closed = true; }
      createGain() { return { gain: { value: 1 }, connect: () => {} }; }
      createMediaElementSource() { return { connect: () => { throw new Error('connection failed'); } }; }
    },
  };
  globalThis.AudioWorkletNode = class { port = {}; connect(duck) { return duck; } };
  const errors = [];
  const controller = createLoudnessController({ volume: 1 }, true, (error) => errors.push(error));
  controller.setEnabled(true);
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(closed, true);
  assert.equal(errors[0]?.name, 'LoudnessBindingError');
  controller.dispose();
  delete globalThis.window;
  delete globalThis.AudioWorkletNode;
});

test('controller places the measured speech on the media clock and ignores a paused video', async () => {
  let node;
  const connectable = () => ({ gain: { value: 1 }, connect: (next) => next });
  globalThis.window = {
    AudioContext: class {
      state = 'running';
      destination = {};
      audioWorklet = { addModule: async () => {} };
      async resume() {}
      async close() {}
      createGain() { return connectable(); }
      createMediaElementSource() { return connectable(); }
    },
  };
  globalThis.AudioWorkletNode = class {
    port = { postMessage: () => {} };
    constructor() { node = this; }
    connect(next) { return next; }
  };
  const video = { volume: 1, currentTime: 60, playbackRate: 2, paused: false, seeking: false };
  const heard = [];
  const controller = createLoudnessController(video, true, assert.fail, (...args) => heard.push(args));
  controller.setEnabled(true);
  await new Promise((resolve) => setImmediate(resolve));
  node.port.onmessage({ data: { type: 'speech', loudnessDb: -20 } });
  video.paused = true;
  node.port.onmessage({ data: { type: 'speech', loudnessDb: -70 } });
  assert.deepEqual(heard, [[59_950, -20]]);
  controller.dispose();
  delete globalThis.window;
  delete globalThis.AudioWorkletNode;
});
