// Persistent Bottom Audio Player Bar (Podcasts, Live Radio, Free Audiobooks, Local MP3s).
import { esc, formatClock, toast } from '../config.js';
import {
  cycleSpeed,
  getPlaybackSnapshot,
  seekTo,
  setSleepTimer,
  skipBy,
  stopPlayback,
  subscribePlayer,
  togglePlayPause,
} from '../services/audioPlayer.js?v=3';

export function initPlayerBar() {
  const bar = document.getElementById('player-bar');
  if (!bar) return;

  function render(snap) {
    if (!snap.track) {
      bar.classList.add('hidden');
      bar.innerHTML = '';
      return;
    }
    bar.classList.remove('hidden');
    const live = Boolean(snap.track.isLive);
    const timeLabel = live
      ? 'LIVE'
      : `${formatClock(snap.currentTime)} / ${snap.duration ? formatClock(snap.duration) : '--:--'}`;

    bar.innerHTML = `
      <div class="player-meta">
        <div class="player-title">${esc(snap.track.title)}</div>
        <div class="player-sub">${esc(snap.track.subtitle || '')} · ${timeLabel}${snap.sleepMinutesLeft ? ` · 🌙 ${snap.sleepMinutesLeft}m` : ''}</div>
        ${live ? '' : `<input type="range" class="player-seek" id="pb-seek" min="0" max="${Math.max(1, Math.floor(snap.duration || 100))}" value="${Math.floor(snap.currentTime)}" aria-label="Seek audio" />`}
      </div>
      <div class="player-controls">
        ${live ? '' : `<button type="button" class="btn btn-secondary btn-sm" id="pb-back" title="Back 15s">↺ 15s</button>`}
        <button type="button" class="btn btn-primary btn-sm" id="pb-toggle">${snap.playing ? '❚❚ Pause' : '▶ Play'}</button>
        ${live ? '' : `<button type="button" class="btn btn-secondary btn-sm" id="pb-fwd" title="Forward 30s">30s ↻</button>`}
        ${live ? '' : `<button type="button" class="btn btn-secondary btn-sm" id="pb-speed" title="Playback speed">${snap.rate}×</button>`}
        <button type="button" class="btn btn-secondary btn-sm" id="pb-sleep" title="Sleep timer">🌙</button>
        <button type="button" class="btn btn-ghost btn-sm" id="pb-close" title="Stop player">✕</button>
      </div>
    `;

    bar.querySelector('#pb-toggle')?.addEventListener('click', togglePlayPause);
    bar.querySelector('#pb-back')?.addEventListener('click', () => skipBy(-15));
    bar.querySelector('#pb-fwd')?.addEventListener('click', () => skipBy(30));
    bar.querySelector('#pb-speed')?.addEventListener('click', cycleSpeed);
    bar.querySelector('#pb-sleep')?.addEventListener('click', () => {
      const next = snap.sleepMinutesLeft ? 0 : 15;
      setSleepTimer(next);
      toast(next ? 'Sleep timer set for 15 minutes.' : 'Sleep timer cleared.');
    });
    bar.querySelector('#pb-close')?.addEventListener('click', stopPlayback);
    bar.querySelector('#pb-seek')?.addEventListener('input', (e) => seekTo(e.target.value));
  }

  subscribePlayer(render);
  render(getPlaybackSnapshot());
}
