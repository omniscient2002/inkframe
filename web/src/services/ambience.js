// High-clarity offline-bundled CC0 / Public-Domain Ambient Soundscape Player.
// Uses the exact 12 real field recordings from Android assets/ambience/ (zero synthetic static hiss!).

export const AMBIENT_SOUNDSCAPES = [
  { id: 'gentle_rain', label: 'Gentle Rain', subtitle: 'Steady rain in a quiet forest', file: '/assets/ambience/gentle_rain.ogg' },
  { id: 'rain_thunder', label: 'Rain & Thunder', subtitle: 'Distant thunder & heavy rain', file: '/assets/ambience/rain_thunder.mp3' },
  { id: 'fireplace', label: 'Cozy Fireplace', subtitle: 'Real crackling hearth fire', file: '/assets/ambience/fireplace.ogg' },
  { id: 'ocean_waves', label: 'Ocean Waves', subtitle: 'Surf against coastal rocks', file: '/assets/ambience/ocean_waves.mp3' },
  { id: 'forest_birds', label: 'Forest Birds', subtitle: 'Morning birdsong in the trees', file: '/assets/ambience/forest_birds.ogg' },
  { id: 'stream', label: 'Woodland Stream', subtitle: 'Clear babbling forest brook', file: '/assets/ambience/stream.ogg' },
  { id: 'waterfall', label: 'Waterfall', subtitle: 'Gentle mountain cascade', file: '/assets/ambience/waterfall.mp3' },
  { id: 'wind', label: 'Soft Wind', subtitle: 'Breeze through open air', file: '/assets/ambience/wind.ogg' },
  { id: 'summer_night', label: 'Summer Night', subtitle: 'Peaceful crickets after dark', file: '/assets/ambience/summer_night.ogg' },
  { id: 'coffee_shop', label: 'Coffee Shop', subtitle: 'Warm quiet cafe murmur', file: '/assets/ambience/coffee_shop.ogg' },
  { id: 'quiet_library', label: 'Quiet Library', subtitle: 'Calm study hall room tone', file: '/assets/ambience/quiet_library.ogg' },
  { id: 'train_cabin', label: 'Train Cabin', subtitle: 'Rhythmic rail journey', file: '/assets/ambience/train_cabin.ogg' },
];

let active = null; // { audio, preset, owner, fadeTimer }
let volume = 0.65;

export function activeAmbienceId() { return active?.preset.id || null; }
export function getAmbienceVolume() { return volume; }

export function setAmbienceVolume(next) {
  volume = Math.max(0.05, Math.min(1, Number(next) || 0.65));
  if (active?.audio) active.audio.volume = volume;
}

export function stopAmbience(owner) {
  if (!active || (owner && active.owner !== owner)) return;
  const current = active;
  active = null;
  if (current.fadeTimer) clearInterval(current.fadeTimer);
  try {
    current.audio.pause();
    current.audio.currentTime = 0;
    current.audio.src = '';
  } catch { /* ignore */ }
}

const LEGACY_MAP = {
  rain: 'gentle_rain',
  thunder: 'rain_thunder',
  ocean: 'ocean_waves',
  night: 'summer_night',
  cafe: 'coffee_shop',
  library: 'quiet_library',
  train: 'train_cabin',
  brown: 'quiet_library',
  pink: 'gentle_rain',
};

export function playAmbience(preset, owner) {
  const rawId = typeof preset === 'string' ? preset : preset?.id;
  const mappedId = LEGACY_MAP[rawId] || rawId;
  const target = (preset && typeof preset === 'object' && preset.file)
    ? preset
    : AMBIENT_SOUNDSCAPES.find((p) => p.id === mappedId);
  if (!target?.file) return false;

  stopAmbience();
  try {
    const audio = new Audio(target.file);
    audio.loop = true;
    audio.preload = 'auto';
    audio.volume = 0.04;
    const state = { audio, preset: target, owner, fadeTimer: null };
    active = state;

    const p = audio.play();
    if (p && typeof p.catch === 'function') {
      p.catch(() => {
        if (active === state) active = null;
      });
    }

    // Gentle 400ms fade-in so switching soundscapes feels studio-smooth
    let step = 0;
    state.fadeTimer = setInterval(() => {
      if (active !== state) { clearInterval(state.fadeTimer); return; }
      step++;
      const frac = Math.min(1, step / 8);
      audio.volume = Math.max(0.02, Math.min(1, volume * frac));
      if (frac >= 1) {
        clearInterval(state.fadeTimer);
        state.fadeTimer = null;
      }
    }, 50);
    return true;
  } catch {
    return false;
  }
}
