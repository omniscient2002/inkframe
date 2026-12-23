import { esc, formatClock, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { getState, localShelfFiles, updateState } from '../state.js?v=26';
import { editReadingLog } from '../views/activityView.js?v=23';
import {
  audiobookSkipOptions, setAudiobookPreferences, setAudiobookBoost, getPlaybackSnapshot, seekTo, setPlaybackSpeed, setSleepTimer,
  skipBy, subscribePlayer, togglePlayPause,
} from '../services/audioPlayer.js?v=3';

export const waveform = `<svg viewBox="0 0 64 64" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" aria-hidden="true"><path d="M9 28v8m8-15v22m7-30v38m8-46v54m8-46v38m7-30v22m8-15v8"/></svg>`;

export function openAudioNowPlaying() {
  const initial = getPlaybackSnapshot();
  if (!initial.track) return;
  const { localId, title } = initial.track;
  let unsubscribe;
  openModal({
    title: 'Now playing',
    bodyHtml: `<div class="audio-now">
      <div class="audio-now-art">${waveform}</div>
      <h2>${esc(title)}</h2>
      <div class="audio-chapters" hidden><button type="button" class="btn btn-secondary" id="an-chapter-back" aria-label="Previous chapter">‹</button><label><span>Chapter</span><select id="an-chapter" aria-label="Chapter"></select></label><button type="button" class="btn btn-secondary" id="an-chapter-next" aria-label="Next chapter">›</button></div>
      <input id="an-seek" type="range" min="0" max="1" step="0.1" aria-label="Seek audiobook" disabled />
      <div id="an-time" class="audio-now-time"></div>
      <p id="an-error" role="status" hidden>Could not play this audio file in your browser.</p>
      <div class="audio-transport">
        <button type="button" class="btn btn-secondary" id="an-back">−15 sec</button>
        <button type="button" id="an-play" class="audio-now-play" aria-label="Play"></button>
        <button type="button" class="btn btn-secondary" id="an-forward">+30 sec</button>
      </div>
      <div class="audio-options">
        <label><span>Speed</span><select id="an-speed" aria-label="Playback speed">${[0.5,0.75,1,1.25,1.5,1.75,2,2.5,3].map((value) => `<option value="${value}">${value}× speed</option>`).join('')}</select></label>
        <label><span>Sleep timer</span><select id="an-sleep" aria-label="Sleep timer"><option value="0">Sleep timer</option><option value="-1" id="an-chapter-timer">End of track</option>${[5,10,15,20,30,45,60,90].map((value) => `<option value="${value}">${value} minutes</option>`).join('')}</select></label>
      </div>
      ${localId ? `<div class="audio-tools"><button type="button" class="btn btn-secondary" id="an-log">Reading log</button><button type="button" class="btn btn-secondary" id="an-rewind">Rewind: On</button></div>
      <details class="audio-tools-panel" id="an-boost-panel" hidden><summary id="an-boost-label">Boost 0 dB</summary>
        <label>Voice volume boost<select id="an-boost"><option value="0">Off (0 dB)</option><option value="4">Light (+4 dB)</option><option value="8">Medium (+8 dB)</option><option value="12">Strong (+12 dB)</option></select></label>
      </details>
      <details class="audio-tools-panel"><summary>Skip times</summary><div class="audio-tools">
        ${['back','forward'].map((direction) => `<label>Skip ${direction}<select id="an-skip-${direction}">${audiobookSkipOptions.map((time) => `<option value="${time}">${time} seconds</option>`).join('')}</select></label>`).join('')}
      </div></details>
      <details class="audio-tools-panel"><summary>Cast notes</summary>
        <form id="an-cast-form"><label>Character name<input name="character" maxlength="80" required /></label>
        <label>Role, house, or relationship<textarea name="role" rows="2" maxlength="240"></textarea></label>
        <button class="btn btn-secondary">Add character</button></form><div id="an-cast-list"></div>
      </details>
      <details class="audio-bookmarks audio-tools-panel"><summary>Bookmarks</summary><form><label>Label <input name="label" maxlength="80" placeholder="Optional" /></label><button type="submit" class="btn btn-secondary">Add bookmark</button></form><div id="an-bookmarks"></div></details>` : ''}
    </div>`,
    onMount(slot) {
      const play = slot.querySelector('#an-play');
      const seek = slot.querySelector('#an-seek');
      const speed = slot.querySelector('#an-speed');
      const sleep = slot.querySelector('#an-sleep');
      const time = slot.querySelector('#an-time');
      const boost = slot.querySelector('#an-boost');
      const boostLabel = slot.querySelector('#an-boost-label');
      const boostPanel = slot.querySelector('#an-boost-panel');
      if (boost) boost.onchange = () => {
        if (!setAudiobookBoost(Number(boost.value))) {
          boost.value = getPlaybackSnapshot().boostDb;
          toast('Voice boost is unavailable in this browser.');
        }
      };
      const chapter = slot.querySelector('#an-chapter');
      const chapterRow = chapter.closest('.audio-chapters');
      const previousChapter = slot.querySelector('#an-chapter-back');
      const nextChapter = slot.querySelector('#an-chapter-next');
      const chapterTimer = slot.querySelector('#an-chapter-timer');
      let chapterTimes = [];
      let chapterSignature = '';
      let chapterIndex = 0;
      chapter.onchange = () => seekTo(chapterTimes[Number(chapter.value)]);
      previousChapter.onclick = () => seekTo(chapterTimes[chapterIndex - 1]);
      nextChapter.onclick = () => seekTo(chapterTimes[chapterIndex + 1]);
      const error = slot.querySelector('#an-error');
      let scrubbing = false;
      let playing;
      seek.onpointerdown = () => { scrubbing = true; };
      seek.onpointercancel = () => { scrubbing = false; };
      seek.onblur = () => { scrubbing = false; };
      seek.onchange = () => { scrubbing = false; seekTo(seek.value); };
      play.onclick = togglePlayPause;
      const back = slot.querySelector('#an-back');
      const forward = slot.querySelector('#an-forward');
      const rewind = slot.querySelector('#an-rewind');
      const backSetting = slot.querySelector('#an-skip-back');
      const forwardSetting = slot.querySelector('#an-skip-forward');
      const steps = () => getPlaybackSnapshot().audiobookPreferences;
      back.onclick = () => skipBy(-steps().back);
      forward.onclick = () => skipBy(steps().forward);
      if (rewind) {
        rewind.onclick = () => setAudiobookPreferences({ rewind: !steps().rewind });
        backSetting.onchange = () => setAudiobookPreferences({ back: Number(backSetting.value) });
        forwardSetting.onchange = () => setAudiobookPreferences({ forward: Number(forwardSetting.value) });
        const entry = localShelfFiles.audiobooks.find((item) => item.id === localId);
        const log = slot.querySelector('#an-log');
        log.disabled = !entry;
        if (entry) log.onclick = () => editReadingLog(entry, openAudioNowPlaying);
      }
      speed.onchange = () => setPlaybackSpeed(Number(speed.value));
      sleep.onchange = () => setSleepTimer(Number(sleep.value));
      const render = (snapshot) => {
        if (snapshot.track !== initial.track) return;
        const signature = JSON.stringify(snapshot.chapters);
        if (signature !== chapterSignature) {
          chapterSignature = signature;
          chapterTimes = snapshot.chapters.map(({ time }) => time);
          chapter.replaceChildren(...snapshot.chapters.map(({ title, time }, index) => new Option(formatClock(time) + ' · ' + title, index)));
          chapterRow.hidden = chapterTimes.length === 0;
          chapterTimer.textContent = chapterTimes.length > 1 ? 'End of chapter' : 'End of track';
        }
        chapterIndex = Math.max(0, chapterTimes.findLastIndex((time) => time <= snapshot.currentTime));
        chapter.value = chapterIndex;
        previousChapter.disabled = chapterIndex <= 0;
        nextChapter.disabled = chapterIndex >= chapterTimes.length - 1;
        seek.disabled = !snapshot.duration;
        seek.max = Math.max(1, snapshot.duration);
        if (!scrubbing) seek.value = snapshot.currentTime;
        time.textContent = `${formatClock(snapshot.currentTime)} / ${snapshot.duration ? formatClock(snapshot.duration) : '–:––'}${snapshot.sleepMinutesLeft ? ` · ${snapshot.sleepMinutesLeft}m left` : ''}`;
        speed.value = snapshot.rate;
        sleep.value = snapshot.sleepSetting;
        if (boost) {
          boostPanel.hidden = !snapshot.boostAvailable;
          boost.value = snapshot.boostDb;
          boostLabel.textContent = 'Boost ' + (snapshot.boostDb ? '+' : '') + snapshot.boostDb + ' dB';
        }
        const settings = snapshot.audiobookPreferences;
        back.textContent = '−' + settings.back + ' sec';
        forward.textContent = '+' + settings.forward + ' sec';
        if (rewind) {
          rewind.textContent = 'Rewind: ' + (settings.rewind ? 'On' : 'Off');
          rewind.setAttribute('aria-pressed', settings.rewind);
          backSetting.value = settings.back;
          forwardSetting.value = settings.forward;
        }
        error.hidden = !snapshot.error;
        if (playing !== snapshot.playing) {
          playing = snapshot.playing;
          play.innerHTML = iconSvg(playing ? 'pause' : 'play', 30);
          play.setAttribute('aria-label', playing ? 'Pause' : 'Play');
        }
      };
      unsubscribe = subscribePlayer(render);
      render(initial);

      if (localId) bindCastNotes(slot, localId);
      const bookmarks = slot.querySelector('#an-bookmarks');
      if (!bookmarks) return;
      function paintBookmarks() {
        const list = getState().audioBookmarks?.[localId] || [];
        bookmarks.innerHTML = list.map((mark) => `<div class="audio-bookmark">
          <button type="button" data-jump="${mark.time}" class="btn btn-secondary">${formatClock(mark.time)}${mark.label ? ' · ' + esc(mark.label) : ''}</button>
          <button type="button" data-delete="${mark.time}" class="text-link-btn" aria-label="Remove bookmark at ${formatClock(mark.time)}">Remove</button>
        </div>`).join('') || '<p>No bookmarks yet.</p>';
        bookmarks.querySelectorAll('[data-jump]').forEach((button) => { button.onclick = () => seekTo(button.dataset.jump); });
        bookmarks.querySelectorAll('[data-delete]').forEach((button) => {
          button.onclick = () => {
            updateState((state) => {
              state.audioBookmarks[localId] = state.audioBookmarks[localId].filter((mark) => mark.time !== Number(button.dataset.delete));
            });
            paintBookmarks();
          };
        });
      }
      const form = slot.querySelector('.audio-bookmarks form');
      form.onsubmit = (event) => {
        event.preventDefault();
        const time = Math.floor(getPlaybackSnapshot().currentTime);
        const label = form.elements.label.value.trim();
        updateState((state) => {
          const byTrack = state.audioBookmarks ??= {};
          const list = (byTrack[localId] || []).filter((mark) => mark.time !== time);
          byTrack[localId] = [{ time, label }, ...list].slice(0, 200).sort((a,b) => a.time - b.time);
        });
        form.reset();
        paintBookmarks();
      };
      paintBookmarks();
    },
    onClose() { unsubscribe?.(); },
  });
}

function bindCastNotes(slot, id) {
  const list = slot.querySelector('#an-cast-list');
  const form = slot.querySelector('#an-cast-form');
  function render() {
    const notes = getState().audiobookCast?.[id] || [];
    list.innerHTML = notes.map((person, index) => `<article class="audio-cast-card">
      <div><strong>${esc(person.name)}</strong><p>${esc(person.role)}</p></div>
      <button type="button" class="text-link-btn" data-remove-cast="${index}">Remove</button>
    </article>`).join('') || '<p>No cast notes yet.</p>';
    list.querySelectorAll('[data-remove-cast]').forEach((button) => {
      button.onclick = () => {
        updateState((state) => { state.audiobookCast[id].splice(Number(button.dataset.removeCast), 1); });
        render();
      };
    });
  }
  form.onsubmit = (event) => {
    event.preventDefault();
    const name = form.elements.character.value.trim();
    if (!name) return;
    const role = form.elements.role.value.trim();
    updateState((state) => { ((state.audiobookCast ??= {})[id] ??= []).push({ name, role }); });
    form.reset();
    render();
  };
  render();
}
