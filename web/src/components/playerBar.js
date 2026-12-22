// Persistent Bottom Audio Player Bar (Podcasts, Live Radio, Free Audiobooks, Local MP3s).
import { openMusicNowPlaying } from './musicNowPlaying.js';
import { openAudioNowPlaying } from './audioNowPlaying.js';
import { subscribe } from '../state.js?v=3';
import { fetchStationTrackTitle, isStationSaved, stationTrackFeed, toggleSavedStation } from '../services/radioStations.js';
import { esc, formatClock, toast } from '../config.js';
import {
  cycleSpeed,
  getPlaybackSnapshot,
  seekTo,
  setSleepTimer,
  skipBy,
  stopPlayback,
  stepMusicQueue,
  subscribePlayer,
  togglePlayPause,
} from '../services/audioPlayer.js?v=3';

export function initPlayerBar() {
  const bar = document.getElementById('player-bar');
  if (!bar) return;

  let metadata;
  function observeStation(station) {
    if ((station?.streamUrl || null) === (metadata?.stream || null)) return;
    if (metadata) {
      clearTimeout(metadata.timer);
      metadata.controller.abort();
      metadata = null;
    }
    const feed = station && stationTrackFeed(station);
    if (!feed) return;
    const active = { stream: station.streamUrl, controller: new AbortController(), title: '' };
    metadata = active;
    async function refresh() {
      const request = new AbortController();
      const timeout = setTimeout(() => request.abort(), 10000);
      const cancel = () => request.abort();
      active.controller.signal.addEventListener('abort', cancel, { once: true });
      try {
        active.title = await fetchStationTrackTitle(feed, request.signal);
      } catch {
        // A temporary outage leaves the last successfully fetched title in place.
      } finally {
        clearTimeout(timeout);
        active.controller.signal.removeEventListener('abort', cancel);
      }
      if (metadata !== active) return;
      render(getPlaybackSnapshot());
      active.timer = setTimeout(refresh, 30000);
    }
    refresh();
  }

  function render(snap) {
    observeStation(snap.track?.radioStation);
    if (!snap.track) {
      bar.classList.remove('radio-dock');
      bar.classList.add('hidden');
      document.body.classList.remove('has-player-bar');
      bar.innerHTML = '';
      return;
    }
    bar.classList.remove('hidden');
    document.body.classList.add('has-player-bar');
    const live = Boolean(snap.track.isLive);
    const station = snap.track.radioStation;
    bar.classList.toggle('radio-dock', Boolean(station));
    if (station) { renderRadio(snap, station); return; }
    const { back, forward } = snap.track.resume ? snap.audiobookPreferences : { back: 15, forward: 30 };
    const timeLabel = live
      ? 'LIVE'
      : `${formatClock(snap.currentTime)} / ${snap.duration ? formatClock(snap.duration) : '--:--'}`;

    bar.innerHTML = `
      <div class="player-meta">
        <div class="player-title">${(snap.track.resume || snap.track.kind === 'music') ? `<button type="button" id="pb-now">${esc(snap.track.title)}</button>` : esc(snap.track.title)}</div>
        <div class="player-sub">${esc(snap.track.subtitle || '')} · ${timeLabel}${snap.sleepMinutesLeft ? ` · 🌙 ${snap.sleepMinutesLeft}m` : ''}</div>
        ${live ? '' : `<input type="range" class="player-seek" id="pb-seek" min="0" max="${Math.max(1, Math.floor(snap.duration || 100))}" value="${Math.floor(snap.currentTime)}" aria-label="Seek audio" />`}
      </div>
      <div class="player-controls">
        ${snap.track.kind === 'music' ? `<button type="button" class="btn btn-secondary btn-sm" id="pb-next-track" aria-label="Next track">›</button><button type="button" class="btn btn-secondary btn-sm" id="pb-queue">Queue</button>` : ''}
        ${live ? '' : `<button type="button" class="btn btn-secondary btn-sm" id="pb-back" title="Back ${back}s">↺ ${back}s</button>`}
        <button type="button" class="btn btn-primary btn-sm" id="pb-toggle">${snap.playing ? '❚❚ Pause' : '▶ Play'}</button>
        ${live ? '' : `<button type="button" class="btn btn-secondary btn-sm" id="pb-fwd" title="Forward ${forward}s">${forward}s ↻</button>`}
        ${live ? '' : `<button type="button" class="btn btn-secondary btn-sm" id="pb-speed" title="Playback speed">${snap.rate}×</button>`}
        <button type="button" class="btn btn-secondary btn-sm" id="pb-sleep" title="Sleep timer">🌙</button>
        <button type="button" class="btn btn-ghost btn-sm" id="pb-close" title="Stop player">✕</button>
      </div>
    `;

    bar.querySelector('#pb-now')?.addEventListener('click', snap.track.kind === 'music' ? () => openMusicNowPlaying() : openAudioNowPlaying);
    bar.querySelector('#pb-next-track')?.addEventListener('click', () => stepMusicQueue(1));
    bar.querySelector('#pb-queue')?.addEventListener('click', () => openMusicNowPlaying({ queue: true }));
    bar.querySelector('#pb-toggle')?.addEventListener('click', togglePlayPause);
    bar.querySelector('#pb-back')?.addEventListener('click', () => skipBy(-back));
    bar.querySelector('#pb-fwd')?.addEventListener('click', () => skipBy(forward));
    bar.querySelector('#pb-speed')?.addEventListener('click', cycleSpeed);
    bar.querySelector('#pb-sleep')?.addEventListener('click', () => {
      const rem = getPlaybackSnapshot().sleepMinutesLeft;
      const next = !rem ? 15 : rem <= 20 ? 30 : rem <= 35 ? 45 : rem <= 50 ? 60 : 0;
      setSleepTimer(next);
      toast(next ? `Sleep timer set for ${next} minutes.` : 'Sleep timer cleared.');
    });
    bar.querySelector('#pb-close')?.addEventListener('click', stopPlayback);
    bar.querySelector('#pb-seek')?.addEventListener('input', (e) => seekTo(e.target.value));
  }

  function renderRadio(snap, station) {
    if (!bar.querySelector('#radio-dock-toggle')) {
      bar.innerHTML = '<div class="radio-dock-art" aria-hidden="true"></div><div class="player-meta"><div class="player-title"></div><div class="player-sub"></div></div>' +
        '<div class="player-controls"><button class="btn btn-secondary" id="radio-dock-save" type="button"></button><button class="btn btn-secondary" id="radio-dock-sleep" type="button"></button><button class="btn btn-primary" id="radio-dock-toggle" type="button"></button></div>';
      bar.querySelector('#radio-dock-toggle').onclick = togglePlayPause;
      bar.querySelector('#radio-dock-save').onclick = () => {
        const current = getPlaybackSnapshot().track?.radioStation;
        if (!current) return;
        toast(toggleSavedStation(current) ? 'Saved ' + current.name : 'Removed from Saved');
      };
      bar.querySelector('#radio-dock-sleep').onclick = () => {
        const remaining = getPlaybackSnapshot().sleepMinutesLeft;
        const minutes = !remaining ? 15 : remaining <= 20 ? 30 : remaining <= 45 ? 60 : 0;
        setSleepTimer(minutes);
        toast(minutes ? 'Sleep timer set for ' + minutes + 'm' : 'Sleep timer off');
      };
    }

    const art = bar.querySelector('.radio-dock-art');
    if (art.dataset.stream !== station.streamUrl) {
      art.dataset.stream = station.streamUrl;
      art.textContent = station.name.trim().slice(0, 2).toUpperCase();
      if (station.imageUrl) {
        const image = new Image();
        image.alt = '';
        image.onerror = () => image.remove();
        image.src = station.imageUrl;
        art.append(image);
      }
    }
    bar.querySelector('.player-title').textContent = station.name;
    bar.querySelector('.player-sub').textContent = metadata?.title ? '● LIVE · ' + metadata.title : '● LIVE';
    const saved = isStationSaved(station);
    const star = bar.querySelector('#radio-dock-save');
    star.textContent = saved ? '★' : '☆';
    star.setAttribute('aria-pressed', String(saved));
    star.setAttribute('aria-label', saved ? 'Remove station from Saved' : 'Save station');
    const timer = bar.querySelector('#radio-dock-sleep');
    timer.textContent = snap.sleepMinutesLeft ? snap.sleepMinutesLeft + 'm' : '⏱';
    timer.setAttribute('aria-label', snap.sleepMinutesLeft ? 'Sleep timer, ' + snap.sleepMinutesLeft + ' minutes left' : 'Sleep timer');
    const toggle = bar.querySelector('#radio-dock-toggle');
    toggle.textContent = snap.playing ? '❚❚' : '▶';
    toggle.setAttribute('aria-label', snap.playing ? 'Pause radio' : 'Play radio');
  }

  subscribe(() => {
    const snap = getPlaybackSnapshot();
    if (snap.track?.radioStation) render(snap);
  });
  subscribePlayer(render);
  render(getPlaybackSnapshot());
}
