import { esc, formatClock, openModal, toast } from '../config.js';
import { getState, recordRecentItem, updateState } from '../state.js?v=26';
import { observePlayback } from './activityClock.js';

export const videoTitle = (entry) => entry.name.replace(/\.[^.]+$/, '');
export const videoStatus = (entry) => getState().videoProgress?.[entry.id] || {};
export function videoDescription(entry) {
  const { seconds = 0, duration = 0, watched } = videoStatus(entry);
  if (watched) return 'Watched';
  if (!duration) return seconds ? 'Resume ' + formatClock(seconds) : 'Not started';
  return formatClock(Math.max(0, duration - seconds)) + ' left';
}

const posterCache = new WeakMap();

function capturePoster(file) {
  return new Promise((resolve) => {
    const video = document.createElement('video');
    const url = URL.createObjectURL(file);
    let finished = false;
    function finish(result) {
      if (finished) return;
      finished = true;
      clearTimeout(timeout);
      video.removeAttribute('src');
      video.load();
      URL.revokeObjectURL(url);
      resolve(result);
    }
    const timeout = setTimeout(() => finish(null), 5000);
    video.preload = 'auto';
    video.muted = true;
    video.onerror = () => finish(null);
    video.onloadeddata = () => {
      try {
        const canvas = document.createElement('canvas');
        canvas.width = Math.min(440, video.videoWidth);
        canvas.height = Math.max(1, Math.round(canvas.width * video.videoHeight / video.videoWidth));
        canvas.getContext('2d').drawImage(video, 0, 0, canvas.width, canvas.height);
        canvas.toBlob(finish, 'image/jpeg', .8);
      } catch { finish(null); }
    };
    video.src = url;
  });
}

export async function showVideoPoster(video, target) {
  if (!posterCache.has(video.file)) posterCache.set(video.file, capturePoster(video.file));
  const blob = await posterCache.get(video.file);
  if (!blob || !target.isConnected) return;
  const img = new Image();
  const url = URL.createObjectURL(blob);
  img.alt = '';
  img.onload = () => { if (target.isConnected) target.prepend(img); URL.revokeObjectURL(url); };
  img.onerror = () => URL.revokeObjectURL(url);
  img.src = url;
}

function subtitlesFile(text) {
  const clean = text.replace(/^\uFEFF/,'').replace(/\r\n?/g,'\n');
  if (/^WEBVTT(?:\s|$)/.test(clean)) return clean;
  return 'WEBVTT\n\n' + clean.replace(/^(\d{2}:\d{2}:\d{2}),(\d{3})([ \t]+-->[ \t]+\d{2}:\d{2}:\d{2}),(\d{3})/gm, '$1.$2$3.$4');
}

export function openCinemaPlayer(entry, { onClose } = {}) {
  const url = URL.createObjectURL(entry.file);
  const title = videoTitle(entry);
  const { seconds = 0, duration = 0, playedAt, watched = false, rate = 1 } = videoStatus(entry);
  const localId = entry.id;
  recordRecentItem({ localId, kind:'videos', title, subtitle:videoDescription(entry), route:'#/videos' });
  let cleanup;
  openModal({
    title,
    wide: true,
    bodyHtml: `<div class="cinema-player">
      <video playsinline controls preload="metadata" aria-label="${esc(title)}" src="${url}"></video>
      <p class="cinema-error" role="status" hidden>This browser could not play this video or its codec.</p>
      <div class="cinema-play-actions">
        <button type="button" class="btn btn-secondary" id="cinema-back">−10 sec</button>
        <button type="button" class="btn btn-secondary" id="cinema-forward">+10 sec</button>
        <label>Speed<select id="cinema-speed" aria-label="Playback speed">${[.5,.75,1,1.25,1.5,1.75,2].map((value) => `<option value="${value}">${value}×</option>`).join('')}</select></label>
        <button type="button" class="btn btn-secondary" id="cinema-fullscreen">Fullscreen</button>
        <button type="button" class="btn btn-secondary" id="cinema-pip" hidden>Picture in picture</button>
      </div>
      <div class="cinema-play-actions">
        <button type="button" class="btn btn-secondary" id="cinema-subtitles">Add subtitles</button>
        <input type="file" id="cinema-subtitle-file" accept=".vtt,.srt" hidden />
        <button type="button" class="btn btn-secondary" id="cinema-captions" hidden>Captions on</button>
        <button type="button" class="btn btn-secondary" id="cinema-watched">${watched ? 'Mark unwatched' : 'Mark watched'}</button>
      </div>
      <details class="cinema-bookmarks"><summary>Scene bookmarks</summary><form>
        <label>Label<input name="label" maxlength="80" placeholder="Optional" /></label><button class="btn btn-secondary">Bookmark this moment</button>
      </form><div id="cinema-bookmark-list"></div></details>
    </div>`,
    onMount(slot) {
      const video = slot.querySelector('video');
      const player = slot.querySelector('.cinema-player');
      const markWatched = slot.querySelector('#cinema-watched');
      const captionsButton = slot.querySelector('#cinema-captions');
      const stopTracking = observePlayback(video, 'watching');
      let previousSave = 0;
      let lastPlayedAt = playedAt;
      let subtitleUrl;
      let subtitleTrack;
      let subtitleRequest = 0;
      let isWatched = watched;
      let ready = false;
      const seek = (time) => { if (ready && Number.isFinite(video.duration)) video.currentTime = Math.min(video.duration, Math.max(0, time)); };
      function save(force = false) {
        const now = Date.now();
        if (!ready || (!force && now - previousSave < 3000)) return;
        previousSave = now;
        const seconds = video.currentTime;
        const total = Number.isFinite(video.duration) ? video.duration : duration;
        const progress = total ? Math.min(100, Math.floor(100 * seconds / total)) : 0;
        updateState((state) => {
          const old = state.videoProgress?.[localId];
          (state.videoProgress ??= {})[localId] = { seconds, duration: total, watched: isWatched, rate: video.playbackRate, openedAt: old?.openedAt || now, playedAt: lastPlayedAt };
          const subtitle = isWatched ? 'Watched' : total ? formatClock(Math.max(0, total - seconds)) + ' left' : formatClock(seconds);
          if (state.shelfProgress?.[localId]) Object.assign(state.shelfProgress[localId], { subtitle, progress });
          const item = state.recentItems.find((recent) => recent.localId === localId);
          if (item) Object.assign(item, { subtitle, progress });
          if (state.recentItem?.localId === localId) Object.assign(state.recentItem, { subtitle, progress });
        });
        markWatched.textContent = isWatched ? 'Mark unwatched' : 'Mark watched';
      }
      video.addEventListener('loadedmetadata', () => {
        ready = true;
        video.playbackRate = rate;
        if (seconds > 0 && seconds < video.duration) seek(seconds);
        save(true);
        video.play().catch(() => {});
      }, { once:true });
      video.addEventListener('playing', () => { lastPlayedAt = Date.now(); save(true); });
      video.addEventListener('timeupdate', () => save());
      for (const event of ['pause','seeked','ratechange']) video.addEventListener(event, () => save(true));
      video.addEventListener('ended', () => { isWatched = true; save(true); });
      video.addEventListener('error', () => { player.querySelector('.cinema-error').hidden = false; });
      const speed = slot.querySelector('#cinema-speed');
      speed.value = rate;
      speed.onchange = () => { video.playbackRate = Number(speed.value); };
      slot.querySelector('#cinema-back').onclick = () => seek(video.currentTime - 10);
      slot.querySelector('#cinema-forward').onclick = () => seek(video.currentTime + 10);
      markWatched.onclick = () => { isWatched = !isWatched; save(true); };
      slot.querySelector('#cinema-fullscreen').onclick = async () => {
        try {
          if (document.fullscreenElement) await document.exitFullscreen();
          else if (player.requestFullscreen) await player.requestFullscreen();
          else if (video.webkitEnterFullscreen) video.webkitEnterFullscreen();
          else toast('Fullscreen is unavailable in this browser.');
        } catch { toast('Fullscreen is unavailable in this browser.'); }
      };
      const pip = slot.querySelector('#cinema-pip');
      pip.hidden = !document.pictureInPictureEnabled || !video.requestPictureInPicture;
      pip.onclick = async () => {
        try {
          if (document.pictureInPictureElement) await document.exitPictureInPicture();
          else await video.requestPictureInPicture();
        } catch { toast('Picture in picture is unavailable.'); }
      };
      const picker = slot.querySelector('#cinema-subtitle-file');
      slot.querySelector('#cinema-subtitles').onclick = () => picker.click();
      picker.onchange = async () => {
        const file = picker.files[0];
        if (!file) return;
        const sequence = ++subtitleRequest;
        try {
          if (!/\.(srt|vtt)$/i.test(file.name) || file.size > 5 * 1024 * 1024) throw new Error('Choose a .srt or .vtt subtitle file up to 5 MB.');
          const text = subtitlesFile(await file.text());
          if (!slot.isConnected || sequence !== subtitleRequest) return;
          subtitleTrack?.remove();
          if (subtitleUrl) URL.revokeObjectURL(subtitleUrl);
          subtitleUrl = URL.createObjectURL(new Blob([text], {type:'text/vtt'}));
          subtitleTrack = document.createElement('track');
          subtitleTrack.kind = 'subtitles';
          subtitleTrack.label = file.name;
          subtitleTrack.src = subtitleUrl;
          subtitleTrack.addEventListener('error', () => toast('Could not load this subtitle file.'));
          video.append(subtitleTrack);
          subtitleTrack.track.mode = 'showing';
          captionsButton.hidden = false;
          captionsButton.textContent = 'Captions on';
        } catch (error) { if (sequence === subtitleRequest) toast(error.message); }
        picker.value = '';
      };
      captionsButton.onclick = () => {
        const enabled = subtitleTrack.track.mode !== 'showing';
        subtitleTrack.track.mode = enabled ? 'showing' : 'disabled';
        captionsButton.textContent = enabled ? 'Captions on' : 'Captions off';
      };
      const form = slot.querySelector('.cinema-bookmarks form');
      const marks = slot.querySelector('#cinema-bookmark-list');
      function paintMarks() {
        const saved = getState().videoBookmarks?.[localId] || [];
        marks.innerHTML = saved.map((mark, index) => `<div class="cinema-play-actions"><button type="button" class="btn btn-secondary" data-video-seek="${index}">${formatClock(mark.time)}${mark.label ? ' · ' + esc(mark.label) : ''}</button><button type="button" class="text-link-btn" data-video-remove="${index}">Remove</button></div>`).join('') || '<p>No scene bookmarks yet.</p>';
        marks.querySelectorAll('[data-video-seek]').forEach((button) => { button.onclick = () => seek(saved[Number(button.dataset.videoSeek)].time); });
        marks.querySelectorAll('[data-video-remove]').forEach((button) => {
          button.onclick = () => {
            updateState((state) => { state.videoBookmarks[localId].splice(Number(button.dataset.videoRemove), 1); });
            paintMarks();
          };
        });
      }
      form.onsubmit = (event) => {
        event.preventDefault();
        if (!ready) return;
        const time = video.currentTime;
        const label = form.elements.label.value.trim();
        updateState((state) => {
          const list = (state.videoBookmarks ??= {})[localId] ??= [];
          list.push({ time, label });
          list.sort((a,b) => a.time - b.time);
        });
        form.reset();
        paintMarks();
      };
      paintMarks();
      const saveOnExit = () => save(true);
      window.addEventListener('pagehide', saveOnExit);
      cleanup = () => {
        save(true);
        stopTracking();
        ready = false;
        window.removeEventListener('pagehide', saveOnExit);
        video.pause();
        if (document.pictureInPictureElement === video) document.exitPictureInPicture().catch(() => {});
        video.removeAttribute('src');
        video.load();
        if (subtitleUrl) URL.revokeObjectURL(subtitleUrl);
      };
    },
    onClose() {
      cleanup?.();
      URL.revokeObjectURL(url);
      queueMicrotask(() => onClose?.());
    },
  });
}
