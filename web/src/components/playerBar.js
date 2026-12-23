// Floating Liquid Glass Mini-Player Capsule (Apple Music / Spotify-inspired).
import { openMusicNowPlaying } from './musicNowPlaying.js';
import { openAudioNowPlaying } from './audioNowPlaying.js';
import { subscribe } from '../state.js?v=26';
import { fetchStationTrackTitle, isStationSaved, stationTrackFeed, toggleSavedStation } from '../services/radioStations.js';
import { esc, formatClock, initialsOf, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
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
        // Leave last fetched title in place on temporary outage.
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
    const pct = live || !snap.duration ? 0 : Math.max(0, Math.min(100, (snap.currentTime / snap.duration) * 100));
    const timeLabel = live
      ? '<span class="player-live-dot" aria-hidden="true"></span>LIVE'
      : `${formatClock(snap.currentTime)} / ${snap.duration ? formatClock(snap.duration) : '--:--'}`;
    const coverHtml = snap.track.coverUrl
      ? `<img src="${esc(snap.track.coverUrl)}" alt="" onerror="this.remove()" />`
      : '';
    const openable = Boolean(snap.track.resume || snap.track.kind === 'music');

    bar.innerHTML = `
      ${live ? '' : `<div class="player-edge-progress" id="pb-seek-bar" role="slider" aria-label="Seek audio" aria-valuemin="0" aria-valuemax="${Math.max(1, Math.floor(snap.duration || 100))}" aria-valuenow="${Math.floor(snap.currentTime)}"><div class="player-edge-fill" style="width:${pct.toFixed(2)}%"></div></div>`}
      <div class="player-art" aria-hidden="true">${esc(initialsOf(snap.track.title))}${coverHtml}</div>
      <div class="player-meta">
        <div class="player-title">${openable ? `<button type="button" class="player-title-btn" id="pb-now">${esc(snap.track.title)}</button>` : esc(snap.track.title)}</div>
        <div class="player-sub">${snap.track.subtitle ? `${esc(snap.track.subtitle)} · ` : ''}${timeLabel}${snap.sleepMinutesLeft ? ` · ${snap.sleepMinutesLeft}m sleep` : ''}</div>
      </div>
      <div class="player-controls">
        ${live ? '' : `<button type="button" class="player-icon-btn player-hide-xs" id="pb-back" aria-label="Back ${back} seconds" title="Back ${back}s">${iconSvg('skipBack', 17)}</button>`}
        <button type="button" class="player-icon-btn play-primary" id="pb-toggle" aria-label="${snap.playing ? 'Pause' : 'Play'}" title="${snap.playing ? 'Pause' : 'Play'}">${iconSvg(snap.playing ? 'pause' : 'play', 17)}</button>
        ${live ? '' : `<button type="button" class="player-icon-btn player-hide-xs" id="pb-fwd" aria-label="Forward ${forward} seconds" title="Forward ${forward}s">${iconSvg('skipFwd', 17)}</button>`}
        ${snap.track.kind === 'music' ? `<button type="button" class="player-icon-btn" id="pb-next-track" aria-label="Next track" title="Next track">${iconSvg('nextTrack', 16)}</button><button type="button" class="player-icon-btn player-hide-xs" id="pb-queue" aria-label="Queue" title="Queue">${iconSvg('list', 16)}</button>` : ''}
        ${live ? '' : `<button type="button" class="player-speed-pill player-hide-xs" id="pb-speed" aria-label="Playback speed ${snap.rate}x" title="Playback speed">${snap.rate}×</button>`}
        <button type="button" class="player-icon-btn ${snap.sleepMinutesLeft ? 'active' : ''}" id="pb-sleep" aria-label="Sleep timer" title="${snap.sleepMinutesLeft ? `Sleep timer: ${snap.sleepMinutesLeft}m` : 'Sleep timer'}">${iconSvg('moon', 16)}</button>
        <button type="button" class="player-icon-btn" id="pb-close" aria-label="Stop player" title="Close">${iconSvg('close', 16)}</button>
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
    bar.querySelector('#pb-seek-bar')?.addEventListener('click', (e) => {
      if (!snap.duration) return;
      const rect = e.currentTarget.getBoundingClientRect();
      const frac = Math.max(0, Math.min(1, (e.clientX - rect.left) / Math.max(1, rect.width)));
      seekTo(frac * snap.duration);
    });
  }

  function renderRadio(snap, station) {
    if (!bar.querySelector('#radio-dock-toggle')) {
      bar.innerHTML = `
        <div class="player-art radio-dock-art" aria-hidden="true"></div>
        <div class="player-meta">
          <div class="player-title"></div>
          <div class="player-sub"></div>
        </div>
        <div class="player-controls">
          <button class="player-icon-btn" id="radio-dock-save" type="button" aria-label="Save station"></button>
          <button class="player-icon-btn" id="radio-dock-sleep" type="button" aria-label="Sleep timer"></button>
          <button class="player-icon-btn play-primary" id="radio-dock-toggle" type="button" aria-label="Play or pause radio"></button>
          <button class="player-icon-btn" id="radio-dock-close" type="button" aria-label="Stop radio">${iconSvg('close', 16)}</button>
        </div>
      `;
      bar.querySelector('#radio-dock-toggle').onclick = togglePlayPause;
      bar.querySelector('#radio-dock-close').onclick = stopPlayback;
      bar.querySelector('#radio-dock-save').onclick = () => {
        const current = getPlaybackSnapshot().track?.radioStation;
        if (!current) return;
        toast(toggleSavedStation(current) ? `Saved ${current.name}` : 'Removed from Saved');
      };
      bar.querySelector('#radio-dock-sleep').onclick = () => {
        const remaining = getPlaybackSnapshot().sleepMinutesLeft;
        const minutes = !remaining ? 15 : remaining <= 20 ? 30 : remaining <= 45 ? 60 : 0;
        setSleepTimer(minutes);
        toast(minutes ? `Sleep timer set for ${minutes}m` : 'Sleep timer off');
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
    const subEl = bar.querySelector('.player-sub');
    subEl.innerHTML = metadata?.title
      ? `<span class="player-live-dot" aria-hidden="true"></span>LIVE · ${esc(metadata.title)}`
      : `<span class="player-live-dot" aria-hidden="true"></span>LIVE`;

    const saved = isStationSaved(station);
    const star = bar.querySelector('#radio-dock-save');
    star.innerHTML = iconSvg(saved ? 'starFilled' : 'star', 16);
    star.classList.toggle('active', saved);
    star.setAttribute('aria-pressed', String(saved));
    star.setAttribute('aria-label', saved ? 'Remove station from Saved' : 'Save station');

    const timer = bar.querySelector('#radio-dock-sleep');
    timer.innerHTML = snap.sleepMinutesLeft ? `<span style="font-size:11px;font-weight:700">${snap.sleepMinutesLeft}m</span>` : iconSvg('moon', 16);
    timer.classList.toggle('active', Boolean(snap.sleepMinutesLeft));
    timer.setAttribute('aria-label', snap.sleepMinutesLeft ? `Sleep timer, ${snap.sleepMinutesLeft} minutes left` : 'Sleep timer');

    const toggle = bar.querySelector('#radio-dock-toggle');
    toggle.innerHTML = iconSvg(snap.playing ? 'pause' : 'play', 17);
    toggle.setAttribute('aria-label', snap.playing ? 'Pause radio' : 'Play radio');
  }

  subscribe(() => {
    const snap = getPlaybackSnapshot();
    if (snap.track?.radioStation) render(snap);
  });
  subscribePlayer(render);
  render(getPlaybackSnapshot());
}
