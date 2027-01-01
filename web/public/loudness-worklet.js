function biquad(cutoffHz, isHighPass) {
  const w = (2 * Math.PI * cutoffHz) / sampleRate;
  const alpha = Math.sin(w) / Math.SQRT2;
  const a0 = 1 + alpha;
  const b0 = (isHighPass ? 1 + Math.cos(w) : 1 - Math.cos(w)) / 2 / a0;
  const b1 = isHighPass ? -2 * b0 : 2 * b0;
  const a1 = (-2 * Math.cos(w)) / a0;
  const a2 = (1 - alpha) / a0;
  let x1 = 0;
  let x2 = 0;
  let y1 = 0;
  let y2 = 0;
  return (x) => {
    const y = b0 * (x + x2) + b1 * x1 - a1 * y1 - a2 * y2;
    x2 = x1;
    x1 = x;
    y2 = y1;
    y1 = y;
    return y;
  };
}

/**
 * Loudness of the speech band (300-3000 Hz) for every 50 ms of the untouched sound. Surround sound is measured
 * on the centre channel, which carries the dialogue. The Kotlin twin is SpeechBandMeter.kt; keep both in
 * lockstep.
 */
class SpeechBandMeter {
  constructor(onLoudness) {
    this.onLoudness = onLoudness;
    this.hopFrames = Math.floor(sampleRate / 20);
    this.highPass = biquad(300, true);
    this.lowPass = biquad(3000, false);
    this.frames = 0;
    this.energy = 0;
  }

  measure(channels) {
    const centre = channels.length >= 6 ? channels[2] : null;
    for (let frame = 0; frame < channels[0].length; frame++) {
      let value = 0;
      if (centre) value = centre[frame];
      else for (const channel of channels) value += channel[frame] / channels.length;
      const filtered = this.lowPass(this.highPass(value));
      this.energy += filtered * filtered;
      if (++this.frames === this.hopFrames) {
        this.onLoudness(10 * Math.log10(this.energy / this.hopFrames + 1e-7));
        this.frames = 0;
        this.energy = 0;
      }
    }
  }
}

class LoudnessProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.enabled = true;
    this.channels = 0;
    this.gainStep = 1 - Math.exp(-1 / (sampleRate * 5));
    this.peakRelease = 1 - Math.exp(-1 / (sampleRate * 0.2));
    this.windowSize = Math.max(1, Math.floor(sampleRate * 2 / 5));
    this.reset();
    this.speechMeter = new SpeechBandMeter((loudnessDb) => this.port.postMessage({ type: 'speech', loudnessDb }));
    this.port.onmessage = ({ data }) => {
      if (data.type === 'enabled') {
        this.enabled = data.enabled;
        this.reset();
      } else if (data.type === 'reset') {
        this.reset();
      }
    };
  }

  reset() {
    this.windowEnergy = 0;
    this.windowFrames = 0;
    this.measuredWindows = 0;
    this.meanEnergy = 0;
    this.targetGain = 1;
    this.gain = 1;
    this.peakGain = 1;
  }

  process(inputs, outputs) {
    const input = inputs[0];
    const output = outputs[0];
    if (!input.length) return true;
    this.speechMeter.measure(input);
    if (this.channels !== input.length) {
      this.channels = input.length;
      this.reset();
    }

    for (let frame = 0; frame < output[0].length; frame++) {
      let energy = 0;
      let peak = 0;
      for (const channel of input) {
        const value = channel[frame] || 0;
        energy += value * value;
        peak = Math.max(peak, Math.abs(value));
      }
      if (this.enabled) {
        this.windowEnergy += energy / input.length;
        if (++this.windowFrames >= this.windowSize) {
          const windowEnergy = this.windowEnergy / this.windowFrames;
          if (windowEnergy >= 0.00001) {
            this.measuredWindows++;
            const weight = 1 / Math.min(this.measuredWindows, 150);
            this.meanEnergy += (windowEnergy - this.meanEnergy) * weight;
            if (this.measuredWindows >= 8) {
              this.targetGain = Math.max(0.25, Math.min(2, Math.sqrt(0.01 / this.meanEnergy)));
            }
          }
          this.windowEnergy = 0;
          this.windowFrames = 0;
        }
        this.gain += (this.targetGain - this.gain) * this.gainStep;
        const peakLimit = peak > 0 ? Math.min(1, 0.98 / (peak * this.gain)) : 1;
        this.peakGain = peakLimit < this.peakGain
          ? peakLimit
          : Math.min(peakLimit, this.peakGain + (1 - this.peakGain) * this.peakRelease);
      }
      const appliedGain = this.enabled ? this.gain * this.peakGain : 1;
      for (let channel = 0; channel < output.length; channel++) {
        output[channel][frame] = (input[channel]?.[frame] || 0) * appliedGain;
      }
    }
    return true;
  }
}

registerProcessor('tiwi-loudness', LoudnessProcessor);
