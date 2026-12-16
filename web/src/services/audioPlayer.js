// Global Persistent HTML5 Audio Engine (Live Radio, Podcasts, Free Audiobooks, Local MP3s).
import { updateState } from '../state.js?v=2';

const audio = new Audio();
audio.preload = 'metadata';

let currentTrack = null; // { title, subtitle, src, isLive, coverUrl, queue, queueIndex }
let sleepTimerId = null;
let sleepEndsAt = 0;
const listeners = new Set();

function notify() {
  listeners.forEach((fn) => fn(getPlaybackSnapshot()));
}

audio.addEventListener('play', notify);
audio.addEventListener('pause', notify);
audio.addEventListener('timeupdate', notify);
audio.addEventListener('loadedmetadata', notify);
audio.addEventListener('waiting', notify);
audio.addEventListener('playing', notify);
audio.addEventListener('ended', () => {
  if (currentTrack?.queue && currentTrack.queueIndex + 1 < currentTrack.queue.length) {
    playTrack({ ...currentTrack.queue[currentTrack.queueIndex + 1], queue: currentTrack.queue, queueIndex: currentTrack.queueIndex + 1 });
  } else {
    notify();
  }
});
audio.addEventListener('error', notify);

export function getPlaybackSnapshot() {
  return {
    track: currentTrack,
    playing: !audio.paused && !audio.ended,
    currentTime: audio.currentTime || 0,
    duration: Number.isFinite(audio.duration) ? audio.duration : 0,
    rate: audio.playbackRate || 1,
    sleepMinutesLeft: sleepEndsAt > Date.now() ? Math.ceil((sleepEndsAt - Date.now()) / 60000) : 0,
  };
}

export function subscribePlayer(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export function playTrack(track) {
  currentTrack = track;
  audio.src = track.src;
  audio.playbackRate = track.isLive ? 1 : (audio.playbackRate || 1);
  audio.play().catch(() => {});

  updateState((s) => {
    s.recentItem = {
      type: track.isLive ? 'Live Radio' : 'Audio',
      title: track.title,
      subtitle: track.subtitle || '',
      route: track.route || (track.isLive ? '#/radio' : '#/podcasts'),
    };
  });

  if ('mediaSession' in navigator) {
    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: track.title,
        artist: track.subtitle || 'Inkframe',
        artwork: track.coverUrl ? [{ src: track.coverUrl, sizes: '300x300', type: 'image/jpeg' }] : [],
      });
      navigator.mediaSession.setActionHandler('play', () => audio.play());
      navigator.mediaSession.setActionHandler('pause', () => audio.pause());
      if (!track.isLive) {
        navigator.mediaSession.setActionHandler('seekbackward', () => skipBy(-15));
        navigator.mediaSession.setActionHandler('seekforward', () => skipBy(30));
      }
    } catch { /* ignore */ }
  }
  notify();
}

export function togglePlayPause() {
  if (!currentTrack) return;
  if (audio.paused) audio.play().catch(() => {});
  else audio.pause();
}

export function skipBy(seconds) {
  if (!currentTrack || currentTrack.isLive) return;
  audio.currentTime = Math.max(0, Math.min(audio.duration || Infinity, (audio.currentTime || 0) + seconds));
  notify();
}

export function seekTo(seconds) {
  if (!currentTrack || currentTrack.isLive) return;
  audio.currentTime = Math.max(0, Number(seconds) || 0);
  notify();
}

export function cycleSpeed() {
  const speeds = [1, 1.25, 1.5, 1.75, 2, 0.75];
  const idx = speeds.indexOf(audio.playbackRate);
  audio.playbackRate = speeds[(idx + 1) % speeds.length];
  notify();
}

export function setSleepTimer(minutes) {
  if (sleepTimerId) clearTimeout(sleepTimerId);
  sleepTimerId = null;
  sleepEndsAt = 0;
  if (minutes > 0) {
    sleepEndsAt = Date.now() + minutes * 60_000;
    sleepTimerId = setTimeout(() => {
      audio.pause();
      sleepEndsAt = 0;
      notify();
    }, minutes * 60_000);
  }
  notify();
}

export function stopPlayback() {
  audio.pause();
  audio.removeAttribute('src');
  currentTrack = null;
  setSleepTimer(0);
  notify();
}
