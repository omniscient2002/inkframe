// Global Persistent HTML5 Audio Engine (Live Radio, Podcasts, Free Audiobooks, Local MP3s).
import { formatClock } from '../config.js';
import { getState, recordRecentItem, updateState } from '../state.js?v=26';

import { observePlayback } from './activityClock.js';

const streamAudio = new Audio();
const audiobookAudio = new Audio();
const musicAudio = new Audio();
let audio = streamAudio;
let narratorGraph;
const Context = globalThis.AudioContext || globalThis.webkitAudioContext;
export const musicEqualizerPresets = Object.freeze({
  off: 'Off',
  bass: 'Bass emphasis',
  vocals: 'Vocal clarity',
  treble: 'Treble emphasis',
});
const equalizerFrequencies = [60, 230, 910, 3600, 14000];
let musicGraph;

export function getMusicEqualizer() {
  return getState().musicEqualizer || 'off';
}

function equalizerGain(preset, frequency) {
  switch (preset) {
    case 'bass': return frequency <= 160 ? 0 : frequency <= 480 ? -2 : -4;
    case 'vocals': return frequency >= 400 && frequency <= 4000 ? 0 : frequency >= 200 && frequency <= 8000 ? -2 : -4;
    case 'treble': return frequency >= 4000 ? 0 : frequency >= 1600 ? -2 : -4;
    default: return 0;
  }
}

function applyMusicEqualizer(preset = getMusicEqualizer()) {
  if (audio !== musicAudio || !Context) return false;
  if (!musicGraph && preset !== 'off') {
    let context;
    try {
      context = new Context();
      const filters = equalizerFrequencies.map((frequency, index) => {
        const filter = context.createBiquadFilter();
        filter.type = index === 0 ? 'lowshelf' : index === equalizerFrequencies.length - 1 ? 'highshelf' : 'peaking';
        filter.frequency.value = Math.min(frequency, context.sampleRate * 0.49);
        filter.Q.value = 0.75;
        return filter;
      });
      for (let index = 1; index < filters.length; index++) filters[index - 1].connect(filters[index]);
      filters[filters.length - 1].connect(context.destination);
      context.createMediaElementSource(musicAudio).connect(filters[0]);
      musicGraph = { context, filters };
    } catch {
      context?.close().catch(() => {});
      return false;
    }
  }
  if (musicGraph) {
    const { context, filters } = musicGraph;
    filters.forEach((filter, index) => {
      filter.gain.setTargetAtTime(equalizerGain(preset, equalizerFrequencies[index]), context.currentTime, 0.02);
    });
    if (context.state === 'suspended' || context.state === 'interrupted') context.resume().catch(() => {});
  }
  return true;
}

export function setMusicEqualizer(preset) {
  if (!Object.hasOwn(musicEqualizerPresets, preset) || !applyMusicEqualizer(preset)) return false;
  updateState((state) => { state.musicEqualizer = preset; });
  return true;
}

const BOOST_LEVELS = [0, 4, 8, 12];

function boostLevel() {
  return audio === audiobookAudio ? getState().audiobookBoost?.[currentTrack?.localId] || 0 : 0;
}

function applyBoost(level = boostLevel()) {
  if (audio !== audiobookAudio || !Context) return false;
  if (!narratorGraph && level > 0) {
    let context;
    try {
      context = new Context();
      const gain = context.createGain();
      gain.connect(context.destination);
      context.createMediaElementSource(audiobookAudio).connect(gain);
      narratorGraph = { context, gain };
    } catch {
      context?.close().catch(() => {});
      return false;
    }
  }
  if (narratorGraph) {
    const { context, gain } = narratorGraph;
    gain.gain.setTargetAtTime(10 ** (level / 20), context.currentTime, 0.015);
    if (context.state === 'suspended') context.resume().catch(() => {});
  }
  return true;
}

export function setAudiobookBoost(level) {
  if (!BOOST_LEVELS.includes(level) || !applyBoost(level)) return false;
  const id = currentTrack.localId;
  updateState((state) => { (state.audiobookBoost ??= {})[id] = level; });
  notify();
  return true;
}


let currentTrack = null; // { title, subtitle, src, isLive, coverUrl, queue, queueIndex }
let sleepTimerId = null;
let sleepEndsAt = 0;
let sleepSetting = 0;
let sleepBoundary = null;
let chapters = [];
let pausedAt = null;
export const audiobookSkipOptions = [5,10,15,20,30,45,60,90,120];

function preferences() {
  return { back: 15, forward: 30, rewind: true, ...getState().audiobookPreferences };
}

export function setAudiobookPreferences(changes) {
  updateState((state) => { state.audiobookPreferences = { ...preferences(), ...changes }; });
  notify();
}

function resumePlayback() {
  if (!currentTrack || !audio.paused) return;
  if (audio.ended) seekTo(0);
  else if (currentTrack.resume && pausedAt !== null && preferences().rewind) {
    const elapsed = Date.now() - pausedAt;
    const rewind = elapsed < 10000 ? 0 : elapsed <= 60000 ? 2 : elapsed <= 600000 ? 5 : elapsed <= 3600000 ? 10 : 15;
    if (rewind) seekTo(audio.currentTime - rewind);
  }
  pausedAt = null;
  applyBoost();
  applyMusicEqualizer();
  audio.play().catch(() => {});
}

function fadeSleepTimer() {
  if (!currentTrack?.resume || audio.paused || (!sleepEndsAt && sleepBoundary === null)) return;
  const remaining = sleepEndsAt ? sleepEndsAt - Date.now() : (sleepBoundary - audio.currentTime) * 1000 / audio.playbackRate;
  audio.volume = Math.min(1, Math.max(0, remaining / 12000)) ** 1.4;
}


function chapterList(duration) {
  const available = chapters.filter((chapter) => chapter.time < duration);
  if (available[0]?.time > 0) return [{ time: 0, title: 'Beginning' }, ...available];
  return available;
}

function setChapterBoundary() {
  if (sleepSetting !== -1) return;
  const duration = audio.duration;
  sleepBoundary = Number.isFinite(duration)
    ? chapterList(duration).find((chapter) => chapter.time > audio.currentTime)?.time ?? duration
    : null;
}

function checkChapterTimer() {
  if (sleepBoundary == null || audio.paused || audio.seeking || audio.currentTime < sleepBoundary) return;
  const stopAt = sleepBoundary;
  audio.pause();
  if (stopAt < audio.duration) audio.currentTime = stopAt;
  setSleepTimer(0);
}

let lastSavedAt = 0;

function savePosition(force = false) {
  const id = currentTrack?.resume ? currentTrack.localId : null;
  if (!id || audio.readyState < 1 || !Number.isFinite(audio.duration)) return;
  const now = Date.now();
  if (!force && now - lastSavedAt < 5000) return;
  const seconds = audio.currentTime;
  const duration = audio.duration;
  const previous = getState().audioProgress?.[id];
  if (previous?.seconds === seconds && previous.duration === duration) return;
  lastSavedAt = now;
  const progress = duration ? Math.min(100, Math.floor(seconds * 100 / duration)) : 0;
  const subtitle = `${formatClock(seconds)} of ${formatClock(duration)} · ${progress}%`;
  updateState((state) => {
    (state.audioProgress ??= {})[id] = { seconds, duration, progress, subtitle };
    if (state.shelfProgress?.[id]) Object.assign(state.shelfProgress[id], { progress, subtitle });
    const recent = state.recentItems.find((item) => item.localId === id);
    if (recent) Object.assign(recent, { progress, subtitle });
    if (state.recentItem?.localId === id) Object.assign(state.recentItem, { progress, subtitle });
  });
}
window.addEventListener('pagehide', () => savePosition(true));
const listeners = new Set();

function notify() {
  listeners.forEach((fn) => fn(getPlaybackSnapshot()));
}

function attachAudioEvents(element) {
  element.preload = 'metadata';
  observePlayback(element, 'listening');
  const listen = (event, callback) => element.addEventListener(event, () => { if (audio === element) callback(); });
  listen('play', notify);
  listen('pause', () => {
    if (currentTrack?.resume && !audio.ended) pausedAt = Date.now();
    savePosition(true);
    notify();
  });
  listen('timeupdate', () => { checkChapterTimer(); fadeSleepTimer(); savePosition(); notify(); });
  listen('seeked', () => { savePosition(true); notify(); });
  listen('loadedmetadata', () => {
    const saved = currentTrack?.resume && getState().audioProgress?.[currentTrack.localId];
    if (saved?.seconds > 0 && saved.seconds < audio.duration) audio.currentTime = saved.seconds;
    else savePosition(true);
    setChapterBoundary();
  });
  listen('loadedmetadata', notify);
  listen('waiting', notify);
  listen('playing', notify);
  listen('ended', () => {
    savePosition(true);
    if (sleepSetting === -1) { setSleepTimer(0); return; }
    if (currentTrack?.kind === 'music') {
      if (currentTrack.repeat === 'one') { seekTo(0); resumePlayback(); }
      else stepMusicQueue(1);
      return;
    }
    if (currentTrack?.queue && currentTrack.queueIndex + 1 < currentTrack.queue.length) {
      playTrack({ ...currentTrack.queue[currentTrack.queueIndex + 1], queue: currentTrack.queue, queueIndex: currentTrack.queueIndex + 1 });
    } else {
      notify();
    }
  });
  listen('error', notify);
}
attachAudioEvents(streamAudio);
attachAudioEvents(audiobookAudio);
attachAudioEvents(musicAudio);

export function getPlaybackSnapshot() {
  const duration = Number.isFinite(audio.duration) ? audio.duration : 0;
  return {
    track: currentTrack,
    chapters: chapterList(duration),

    playing: !audio.paused && !audio.ended,
    currentTime: audio.currentTime || 0,
    duration,
    rate: audio.playbackRate || 1,
    sleepSetting,
    audiobookPreferences: preferences(),
    boostAvailable: Boolean(Context && audio === audiobookAudio),
    boostDb: boostLevel(),
    error: audio.error,
    sleepMinutesLeft: sleepEndsAt > Date.now() ? Math.ceil((sleepEndsAt - Date.now()) / 60000) : 0,
  };
}

export function subscribePlayer(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

function shuffled(queue) {
  const result = [...queue];
  for (let i = result.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [result[i], result[j]] = [result[j], result[i]];
  }
  return result;
}

function playMusicIndex(queue, index, settings) {
  const item = queue[index];
  if (!item) return;
  playTrack({ ...item, ...settings, queue, queueIndex: index, src: item.streamUrl || URL.createObjectURL(item.sourceFile) });
}

export function updateMusicQueueDetails(id, { title, artist, album, streamUrl }) {
  if (currentTrack?.kind !== 'music') return;
  const changes = { title, subtitle: artist, album, ...(streamUrl ? { streamUrl } : {}) };
  for (const track of new Set([...currentTrack.queue, ...currentTrack.originalQueue, currentTrack])) {
    if (track.localId === id) Object.assign(track, changes);
  }
  if (currentTrack.localId === id && navigator.mediaSession?.metadata) {
    navigator.mediaSession.metadata.title = title;
    navigator.mediaSession.metadata.artist = artist;
    navigator.mediaSession.metadata.album = album;
  }
  notify();
}

export function playMusicQueue(queue, index = 0) {
  if (!queue.length) return;
  const preferences = getState().musicMode || {};
  const shuffle = Boolean(preferences.shuffle);
  const repeat = preferences.repeat || 'off';
  const order = shuffle ? [queue[index], ...shuffled(queue.filter((_, at) => at !== index))] : queue;
  playMusicIndex(order, shuffle ? 0 : index, { shuffle, repeat, originalQueue: queue });
}

export function goToMusicTrack(index) {
  if (currentTrack?.kind !== 'music') return;
  const { queue, shuffle, repeat, originalQueue } = currentTrack;
  if (index === currentTrack.queueIndex) { seekTo(0); resumePlayback(); return; }
  playMusicIndex(queue, index, { shuffle, repeat, originalQueue });
}

export function stepMusicQueue(delta) {
  if (currentTrack?.kind !== 'music') return;
  if (delta < 0 && audio.currentTime > 3) { seekTo(0); return; }
  const { queue, queueIndex, repeat } = currentTrack;
  let index = queueIndex + delta;
  if (repeat === 'all') index = (index + queue.length) % queue.length;
  if (index < 0) seekTo(0);
  else if (index < queue.length) goToMusicTrack(index);
  else notify();
}

export function setMusicQueueMode(changes) {
  if (currentTrack?.kind !== 'music') return;
  const track = currentTrack;
  if (changes.shuffle !== undefined && changes.shuffle !== track.shuffle) {
    const throughCurrent = track.queue.slice(0, track.queueIndex + 1);
    const remaining = track.queue.slice(track.queueIndex + 1);
    track.queue = throughCurrent.concat(changes.shuffle ? shuffled(remaining) : track.originalQueue.filter((item) => remaining.includes(item)));
  }
  Object.assign(track, changes);
  updateState((state) => { state.musicMode = { shuffle: track.shuffle, repeat: track.repeat }; });
  notify();
}

export function moveMusicQueueTrack(index, delta) {
  const track = currentTrack;
  const destination = index + delta;
  if (track?.kind !== 'music' || Math.min(index,destination) <= track.queueIndex || !track.queue[index] || !track.queue[destination]) return;
  [track.queue[index], track.queue[destination]] = [track.queue[destination], track.queue[index]];
  track.originalQueue = [...track.queue];
  notify();
}

export function removeMusicQueueTrack(index) {
  const track = currentTrack;
  if (track?.kind !== 'music' || index <= track.queueIndex || !track.queue[index]) return;
  const queue = track.queue.filter((_, at) => at !== index);
  const removed = track.queue[index];
  track.queue = queue;
  track.originalQueue = track.originalQueue.filter((item) => item !== removed);
  notify();
}

export function playTrack(track, { autoplay = true } = {}) {
  if (track.localId && currentTrack?.localId === track.localId && (!track.streamUrl || currentTrack.src === track.src)) {
    if (track.src !== currentTrack.src && track.src.startsWith('blob:')) URL.revokeObjectURL(track.src);
    if (track.kind === 'music' && currentTrack.kind === 'music') {
      Object.assign(currentTrack, { queue: track.queue, queueIndex: track.queueIndex, originalQueue: track.originalQueue, shuffle: track.shuffle, repeat: track.repeat });
      seekTo(0);
    }
    if (autoplay) resumePlayback();
    return;
  }
  savePosition(true);
  const previous = currentTrack;
  let nextAudio = streamAudio;
  if (track.localId && track.src.startsWith('blob:')) {
    if (track.kind === 'music') nextAudio = musicAudio;
    else if (track.resume) nextAudio = audiobookAudio;
  }
  const rate = audio.playbackRate;
  if (audio !== nextAudio) {
    const previousAudio = audio;
    audio = nextAudio;
    previousAudio.pause();
    previousAudio.removeAttribute('src');
    previousAudio.load();
  }
  currentTrack = track;
  pausedAt = null;
  audio.volume = 1;
  chapters = [];
  sleepBoundary = null;
  if (track.chapters) {
    Promise.resolve(track.chapters).then((list) => {
      if (currentTrack !== track) return;
      chapters = list;
      setChapterBoundary();
      notify();
    }).catch(() => {});
  }
  lastSavedAt = 0;
  audio.src = track.src;
  if (previous?.localId && previous.src.startsWith('blob:')) URL.revokeObjectURL(previous.src);
  audio.playbackRate = track.isLive ? 1 : (rate || 1);
  if (narratorGraph && audio === audiobookAudio) {
    narratorGraph.gain.gain.value = 10 ** (boostLevel() / 20);
  }
  if (autoplay) resumePlayback();

  const saved = track.resume && getState().audioProgress?.[track.localId];
  recordRecentItem({
    localId: track.localId,
    type: track.isLive ? 'Live Radio' : 'Audio',
    kind: track.kind,
    title: track.title,
    subtitle: saved?.subtitle || track.subtitle || '',
    progress: saved?.progress,
    route: track.route || (track.isLive ? '#/radio' : '#/podcasts'),
  });

  if (track.kind === 'music') updateState((state) => {
    const plays = state.musicPlays ??= {};
    const before = plays[track.localId];
    plays[track.localId] = { count: (before?.count || 0) + 1, last: Date.now() };
  });

  if ('mediaSession' in navigator) {
    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: track.title,
        artist: track.subtitle || 'Inkframe',
        artwork: track.coverUrl ? [{ src: track.coverUrl, sizes: '300x300', type: 'image/jpeg' }] : [],
      });
      navigator.mediaSession.setActionHandler('play', resumePlayback);
      navigator.mediaSession.setActionHandler('pause', () => audio.pause());
      navigator.mediaSession.setActionHandler('previoustrack', track.kind === 'music' ? () => stepMusicQueue(-1) : null);
      navigator.mediaSession.setActionHandler('nexttrack', track.kind === 'music' ? () => stepMusicQueue(1) : null);
      if (!track.isLive) {
        navigator.mediaSession.setActionHandler('seekbackward', () => skipBy(-(currentTrack?.resume ? preferences().back : 15)));
        navigator.mediaSession.setActionHandler('seekforward', () => skipBy(currentTrack?.resume ? preferences().forward : 30));
      } else {
        navigator.mediaSession.setActionHandler('seekbackward', null);
        navigator.mediaSession.setActionHandler('seekforward', null);
      }
    } catch { /* ignore */ }
  }
  notify();
}

export function togglePlayPause() {
  if (!currentTrack) return;
  if (audio.paused) resumePlayback();
  else audio.pause();
}

export function skipBy(seconds) {
  if (!currentTrack || currentTrack.isLive) return;
  seekTo((audio.currentTime || 0) + seconds);
}

export function seekTo(seconds) {
  if (!currentTrack || currentTrack.isLive) return;
  audio.currentTime = Math.max(0, Math.min(audio.duration || Infinity, Number(seconds) || 0));
  setChapterBoundary();
  notify();
}

export function setPlaybackSpeed(rate) {
  if (!currentTrack || currentTrack.isLive || !Number.isFinite(rate) || rate < 0.5 || rate > 3) return;
  audio.playbackRate = rate;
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
  sleepSetting = minutes;
  sleepBoundary = null;
  audio.volume = 1;
  setChapterBoundary();
  if (minutes > 0) {
    sleepEndsAt = Date.now() + minutes * 60_000;
    sleepTimerId = setTimeout(() => {
      audio.pause();
      sleepEndsAt = 0;
      sleepSetting = 0;
      audio.volume = 1;
      notify();
    }, minutes * 60_000);
  }
  notify();
}

export function stopPlayback() {
  savePosition(true);
  const previous = currentTrack;
  currentTrack = null;
  audio.pause();
  audio.removeAttribute('src');
  audio.load();
  if (previous?.localId && previous.src.startsWith('blob:')) URL.revokeObjectURL(previous.src);
  setSleepTimer(0);
  notify();
}
