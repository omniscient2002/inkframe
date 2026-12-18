import { esc, formatClock, openModal } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { getPlaybackSnapshot, subscribePlayer, togglePlayPause, seekTo, stepMusicQueue, goToMusicTrack, setMusicQueueMode, moveMusicQueueTrack, removeMusicQueueTrack } from '../services/audioPlayer.js?v=3';

export function openMusicNowPlaying({ queue = false } = {}) {
  if (getPlaybackSnapshot().track?.kind !== 'music') return;
  let unsubscribe;
  openModal({
    title: 'Now playing',
    wide: true,
    bodyHtml: `<div class="music-player">
      <div class="music-art">${iconSvg('note',72)}</div><h2 id="music-player-title"></h2><p id="music-player-artist"></p>
      <input type="range" id="music-seek" min="0" max="1" step="0.25" aria-label="Seek music" /><p id="music-time"></p>
      <div class="music-transport">
        <button class="btn btn-secondary" type="button" id="music-shuffle" aria-pressed="false">Shuffle</button>
        <button class="btn btn-secondary" type="button" id="music-prev" aria-label="Previous track">‹</button>
        <button class="btn btn-primary" type="button" id="music-play" aria-label="Play">▶</button>
        <button class="btn btn-secondary" type="button" id="music-next" aria-label="Next track">›</button>
        <button class="btn btn-secondary" type="button" id="music-repeat">Repeat off</button>
      </div>
      <details id="music-queue" ${queue ? 'open' : ''}><summary>Queue</summary><div id="music-queue-items"></div></details>
    </div>`,
    onMount(slot) {
      const seek = slot.querySelector('#music-seek');
      const play = slot.querySelector('#music-play');
      const shuffle = slot.querySelector('#music-shuffle');
      const repeat = slot.querySelector('#music-repeat');
      const list = slot.querySelector('#music-queue-items');
      let scrubbing = false;
      let signature = '';
      seek.onpointerdown = () => { scrubbing = true; };
      seek.onpointercancel = seek.onblur = () => { scrubbing = false; };
      seek.onchange = () => { scrubbing = false; seekTo(seek.value); };
      play.onclick = togglePlayPause;
      slot.querySelector('#music-prev').onclick = () => stepMusicQueue(-1);
      slot.querySelector('#music-next').onclick = () => stepMusicQueue(1);
      shuffle.onclick = () => setMusicQueueMode({ shuffle: !getPlaybackSnapshot().track.shuffle });
      repeat.onclick = () => {
        const value = getPlaybackSnapshot().track.repeat;
        setMusicQueueMode({ repeat: value === 'off' ? 'all' : value === 'all' ? 'one' : 'off' });
      };
      function paint(snapshot) {
        const track = snapshot.track;
        if (track?.kind !== 'music') return;
        slot.querySelector('#music-player-title').textContent = track.title;
        slot.querySelector('#music-player-artist').textContent = track.subtitle;
        slot.querySelector('#music-time').textContent = formatClock(snapshot.currentTime) + ' / ' + (snapshot.duration ? formatClock(snapshot.duration) : '–:––');
        play.textContent = snapshot.playing ? 'Ⅱ' : '▶';
        play.setAttribute('aria-label',snapshot.playing ? 'Pause' : 'Play');
        seek.max = snapshot.duration || 1;
        seek.disabled = !snapshot.duration;
        if (!scrubbing) seek.value = snapshot.currentTime;
        shuffle.setAttribute('aria-pressed', Boolean(track.shuffle));
        repeat.textContent = 'Repeat ' + track.repeat;
        slot.querySelector('#music-next').disabled = track.repeat !== 'all' && track.queueIndex >= track.queue.length - 1;
        const nextSignature = track.queueIndex + ':' + track.queue.map((item) => item.localId).join(',');
        if (signature === nextSignature) return;
        signature = nextSignature;
        list.innerHTML = track.queue.map((item,index) => `<div class="music-queue-row">
          <button class="music-queue-title" type="button" data-queue-play="${index}" aria-current="${index === track.queueIndex ? 'true' : 'false'}">${esc(item.title)}</button>
          ${index > track.queueIndex ? `<button type="button" class="btn btn-secondary" data-queue-up="${index}" aria-label="Move ${esc(item.title)} earlier" ${index === track.queueIndex + 1 ? 'disabled' : ''}>↑</button>
          <button type="button" class="btn btn-secondary" data-queue-down="${index}" aria-label="Move ${esc(item.title)} later" ${index === track.queue.length - 1 ? 'disabled' : ''}>↓</button>
          <button type="button" class="btn btn-secondary" data-queue-remove="${index}" aria-label="Remove ${esc(item.title)}">×</button>` : ''}
        </div>`).join('');
        list.querySelectorAll('[data-queue-play]').forEach((button) => { button.onclick = () => goToMusicTrack(Number(button.dataset.queuePlay)); });
        list.querySelectorAll('[data-queue-up]').forEach((button) => { button.onclick = () => moveMusicQueueTrack(Number(button.dataset.queueUp), -1); });
        list.querySelectorAll('[data-queue-down]').forEach((button) => { button.onclick = () => moveMusicQueueTrack(Number(button.dataset.queueDown), 1); });
        list.querySelectorAll('[data-queue-remove]').forEach((button) => { button.onclick = () => removeMusicQueueTrack(Number(button.dataset.queueRemove)); });
      }
      paint(getPlaybackSnapshot());
      unsubscribe = subscribePlayer(paint);
    },
    onClose() { unsubscribe?.(); },
  });
}
