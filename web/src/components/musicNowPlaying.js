import { getState, updateState } from '../state.js?v=26';
import { findMusicLyrics, maxLyricsBytes, parseMusicLyrics } from '../services/musicLyrics.js';
import { esc, formatClock, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { getMusicEqualizer, musicEqualizerPresets, setMusicEqualizer, getPlaybackSnapshot, subscribePlayer, togglePlayPause, seekTo, stepMusicQueue, goToMusicTrack, setMusicQueueMode, moveMusicQueueTrack, removeMusicQueueTrack } from '../services/audioPlayer.js?v=3';

export function openMusicNowPlaying({ queue = false } = {}) {
  if (getPlaybackSnapshot().track?.kind !== 'music') return;
  let unsubscribe;
  let lookup;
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
      <label class="music-equalizer">Equalizer <select id="music-equalizer" class="input"></select></label>
      <details id="music-lyrics"><summary>Lyrics</summary>
        <div class="music-lyrics-lines" aria-label="Lyrics"></div>
        <div class="music-lyrics-actions">
          <input type="file" id="music-lyrics-file" accept=".lrc,.txt,text/plain" hidden />
          <button type="button" id="music-lyrics-choose" class="btn btn-secondary">Choose file</button>
          <button type="button" id="music-lyrics-find" class="btn btn-secondary">Find lyrics</button>
          <button type="button" id="music-lyrics-remove" class="btn btn-secondary" hidden>Remove</button>
        </div>
        <div class="music-lyrics-results" hidden></div>
      </details>
      <details id="music-queue" ${queue ? 'open' : ''}><summary>Queue</summary><div id="music-queue-items"></div></details>
    </div>`,
    onMount(slot) {
      const equalizer = slot.querySelector('#music-equalizer');
      Object.entries(musicEqualizerPresets).forEach(([value, label]) => equalizer.add(new Option(label, value)));
      equalizer.value = getMusicEqualizer();
      equalizer.onchange = () => {
        if (setMusicEqualizer(equalizer.value)) return;
        equalizer.value = getMusicEqualizer();
        toast('Equalizer unavailable on this output.');
      };
      const seek = slot.querySelector('#music-seek');
      const play = slot.querySelector('#music-play');
      const shuffle = slot.querySelector('#music-shuffle');
      const repeat = slot.querySelector('#music-repeat');
      const list = slot.querySelector('#music-queue-items');
      const lyrics = slot.querySelector('#music-lyrics');
      const lyricsLines = lyrics.querySelector('.music-lyrics-lines');
      const file = lyrics.querySelector('#music-lyrics-file');
      const choose = lyrics.querySelector('#music-lyrics-choose');
      const remove = lyrics.querySelector('#music-lyrics-remove');
      const find = lyrics.querySelector('#music-lyrics-find');
      const results = lyrics.querySelector('.music-lyrics-results');
      const action = (label, run) => {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'btn btn-secondary';
        button.textContent = label;
        button.onclick = run;
        return button;
      };
      function clearLookup() {
        lookup?.abort();
        lookup = null;
        results.hidden = true;
        results.replaceChildren();
      }
      function showMatches(matches, trackId) {
        results.replaceChildren();
        if (!matches.length) {
          results.textContent = 'No lyrics match this track.';
          return;
        }
        for (const match of matches) {
          const label = [match.album, match.seconds > 0 ? formatClock(match.seconds) : '',
            match.synced ? 'Synced' : 'Plain text'].filter(Boolean).join(' · ');
          results.append(action(label, () => {
            const preview = document.createElement('p');
            preview.className = 'music-lyrics-lines';
            preview.textContent = match.excerpt;
            const save = action('Save lyrics', () => {
              if (trackId !== lyricsTrackId) return;
              updateState((state) => { (state.musicLyrics ??= {})[trackId] = match.text; });
              clearLookup();
              paintLyrics(getPlaybackSnapshot());
            });
            results.replaceChildren(preview, save, action('Back to matches', () => showMatches(matches, trackId)));
          }));
        }
      }
      find.onclick = async () => {
        const { track, duration } = getPlaybackSnapshot();
        if (!track?.localId || track.kind !== 'music') return;
        clearLookup();
        results.hidden = false;
        if (!track.subtitle || track.subtitle === 'Unknown artist') {
          results.textContent = 'Add the artist in Edit track details to look up lyrics.';
          return;
        }
        const request = new AbortController();
        lookup = request;
        const timeout = setTimeout(() => request.abort(), 8000);
        results.textContent = 'Finding lyrics on LRCLIB…';
        try {
          const matches = await findMusicLyrics(track, duration, request.signal);
          if (lookup === request) showMatches(matches, track.localId);
        } catch {
          if (lookup === request) results.textContent = 'Couldn’t look up lyrics. Try again or choose a file.';
        } finally {
          clearTimeout(timeout);
        }
      };
      let lyricsTrackId;
      let lyricsSource;
      let timedLines = [];
      let activeLine = -1;
      choose.onclick = () => file.click();
      file.onchange = async () => {
        const [selected] = file.files;
        const trackId = lyricsTrackId;
        file.value = '';
        if (!selected || !trackId) return;
        if (selected.size > maxLyricsBytes) { toast('Choose a lyrics file under 32 KB.'); return; }
        try {
          const text = new TextDecoder('utf-8', { fatal: true }).decode(await selected.arrayBuffer());
          if (!text.trim()) { toast('The lyrics file is empty.'); return; }
          if (trackId === lyricsTrackId) clearLookup();
          updateState((state) => { (state.musicLyrics ??= {})[trackId] = text; });
          paintLyrics(getPlaybackSnapshot());
        } catch {
          toast('Choose a UTF-8 lyrics file.');
        }
      };
      remove.onclick = () => {
        if (!lyricsTrackId || !getState().musicLyrics) return;
        updateState((state) => { delete state.musicLyrics[lyricsTrackId]; });
        paintLyrics(getPlaybackSnapshot());
      };
      lyrics.ontoggle = () => paintLyrics(getPlaybackSnapshot());
      function paintLyrics(snapshot) {
        const trackId = snapshot.track?.kind === 'music' ? snapshot.track.localId : null;
        const text = getState().musicLyrics?.[trackId] || '';
        if (lyricsTrackId !== trackId || lyricsSource !== text) {
          if (lyricsTrackId !== trackId) clearLookup();
          lyricsTrackId = trackId;
          lyricsSource = text;
          activeLine = -1;
          const parsed = parseMusicLyrics(text);
          timedLines = parsed.lines;
          lyricsLines.textContent = timedLines.length ? '' : parsed.plainText || 'Choose a UTF-8 .lrc or .txt file.';
          timedLines.forEach(({ startMs, text: lyric }) => {
            const line = document.createElement('button');
            line.type = 'button';
            line.textContent = lyric || '♪';
            line.onclick = () => seekTo(Math.max(0, startMs / 1000));
            lyricsLines.append(line);
          });
          choose.textContent = text ? 'Replace' : 'Choose file';
          choose.disabled = !trackId;
          remove.hidden = !text;
        }
        if (!lyrics.open || !timedLines.length) return;
        let low = 0;
        let high = timedLines.length;
        while (low < high) {
          const middle = Math.floor((low + high) / 2);
          if (timedLines[middle].startMs <= snapshot.currentTime * 1000) low = middle + 1;
          else high = middle;
        }
        const next = low - 1;
        if (next === activeLine) return;
        lyricsLines.children[activeLine]?.removeAttribute('aria-current');
        activeLine = next;
        const line = lyricsLines.children[activeLine];
        line?.setAttribute('aria-current', 'true');
        lyricsLines.scrollTo({ top: line ? line.offsetTop - lyricsLines.clientHeight / 4 : 0 });
      }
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
        paintLyrics(snapshot);
        const nextSignature = JSON.stringify([track.queueIndex, track.queue.map(({ localId, title }) => [localId, title])]);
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
    onClose() { lookup?.abort(); lookup = null; unsubscribe?.(); },
  });
}
