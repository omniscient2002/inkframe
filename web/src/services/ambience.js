let active;

export function activeAmbienceId() { return active?.preset.id || null; }

export function stopAmbience(owner) {
  if (!active || (owner && active.owner !== owner)) return;
  const { source, context } = active;
  active = null;
  source.stop();
  context.close().catch(() => {});
}

export function playAmbience(preset, owner) {
  const Context = window.AudioContext || window.webkitAudioContext;
  if (!Context) return false;
  let context;
  try {
    context = new Context();
    const buffer = context.createBuffer(1, context.sampleRate * 3, context.sampleRate);
    const samples = buffer.getChannelData(0);
    let last = 0;
    for (let i = 0; i < samples.length; i++) {
      const white = Math.random() * 2 - 1;
      if (preset.type === 'brown') { last = (last + 0.02 * white) / 1.02; samples[i] = last * 3; }
      else { last = 0.85 * last + 0.15 * white; samples[i] = last * 1.6; }
    }
    const source = context.createBufferSource();
    source.buffer = buffer;
    source.loop = true;
    const filter = context.createBiquadFilter();
    filter.type = 'lowpass';
    filter.frequency.value = preset.freq;
    const gain = context.createGain();
    gain.gain.value = 0.22;
    source.connect(filter).connect(gain).connect(context.destination);
    stopAmbience();
    source.start();
    active = { source, context, preset, owner };
    context.resume().catch(() => {});
    return true;
  } catch {
    context?.close().catch(() => {});
    return false;
  }
}
