class LoudnessProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.enabled = true;
    this.channels = 0;
    this.gainStep = 1 - Math.exp(-1 / (sampleRate * 5));
    this.peakRelease = 1 - Math.exp(-1 / (sampleRate * 0.2));
    this.windowSize = Math.max(1, Math.floor(sampleRate * 2 / 5));
    this.reset();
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
