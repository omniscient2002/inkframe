// Unified Music Library View — Consistent topbar "+ Add", "My Library | Free Library" tabs & full local player.
import { esc, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { updateMusicQueueDetails } from '../services/audioPlayer.js?v=3';
import { setTopbarAddAction } from '../services/navigation.js';
import { getState, localShelfFiles, registerLocalFile, saveMusicStream, updateState } from '../state.js?v=26';
import { fallback, loadMusicDetails, startMusic } from '../services/musicTracks.js';
import { openMusicNowPlaying } from '../components/musicNowPlaying.js';

const TABS = ['Home', 'Search', 'Tracks', 'Albums', 'Artists', 'Folders', 'Top', 'Favorites', 'Recent', 'Playlists'];
let activeTab = 'Home';
const sortTitle = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' }).compare;

export function renderMusicLibrary(root) {
  const details = new Map();
  let query = '';
  let selection = '';
  function info(track) { return details.get(track.id) || fallback(track); }

  function view(tab) {
    activeTab = tab;
    selection = '';
    paint();
  }

  function openAddMusicModal(filesInput, folderInput) {
    openModal({
      title: 'Add Music',
      bodyHtml: `
        <div class="cards-stack">
          <button type="button" class="settings-row" data-music-picker="files">
            <div><div class="settings-row-title">Choose audio tracks</div><div class="settings-row-sub">Import MP3, FLAC, OGG, M4A, or WAV files</div></div>
            <span style="color:var(--accent);font-weight:700">›</span>
          </button>
          <button type="button" class="settings-row" data-music-picker="folder">
            <div><div class="settings-row-title">Choose music folder</div><div class="settings-row-sub">Import an entire album or artist directory</div></div>
            <span style="color:var(--accent);font-weight:700">›</span>
          </button>
          <button type="button" class="settings-row" id="music-add-stream">
            <div><div class="settings-row-title">Add stream link</div><div class="settings-row-sub">Save a direct HTTPS audio URL to your shelf</div></div>
            <span style="color:var(--accent);font-weight:700">›</span>
          </button>
        </div>
      `,
      onMount(slot, close) {
        slot.querySelector('#music-add-stream').onclick = () => streamEditor();
        slot.querySelectorAll('[data-music-picker]').forEach((button) => {
          button.onclick = () => {
            close();
            (button.dataset.musicPicker === 'files' ? filesInput : folderInput)?.click();
          };
        });
      },
    });
  }

  function paint() {
    const tracks = [...localShelfFiles.music].sort((a, b) => b.importedAt - a.importedAt);
    const state = getState();
    const favorites = new Set(state.musicFavorites || []);
    const plays = state.musicPlays || {};
    const playlists = state.musicPlaylists || [];
    const recent = tracks.filter((track) => plays[track.id]).sort((a, b) => plays[b.id].last - plays[a.id].last);
    const top = [...recent].sort((a, b) => plays[b.id].count - plays[a.id].count);
    const alphabetical = [...tracks].sort((a, b) => sortTitle(info(a).title, info(b).title));
    const trackMap = new Map(tracks.map((track) => [track.id, track]));
    let scope = alphabetical;
    let body = '';

    function row(entry, card = false) {
      const { title, artist } = info(entry);
      return `<article class="music-track ${card ? 'music-card' : ''}">
        <button type="button" class="music-open" data-music-track="${esc(entry.id)}">
          <span class="music-cover">${iconSvg('note', card ? 30 : 22)}</span>
          <span><strong>${esc(title)}</strong><small>${esc(artist)}</small></span>
        </button>
        ${card ? '' : `<button type="button" class="ink-icon-btn" data-music-menu="${esc(entry.id)}" aria-label="Options for ${esc(title)}">${iconSvg('more', 17)}</button>`}
      </article>`;
    }

    if (activeTab === 'Home') {
      const shelf = (title, items, tab, label) => `<section class="music-shelf">
        <header><h2>${title}</h2><button class="btn btn-secondary btn-sm" type="button" data-music-tab="${tab}">${label}</button></header>
        ${items.length ? `<div class="music-card-strip">${items.slice(0, 8).map((entry) => row(entry, true)).join('')}</div>` : '<p>No tracks yet.</p>'}
      </section>`;
      scope = tracks;
      body = `
        <div class="music-shortcuts">
          <button class="btn btn-secondary btn-sm" type="button" data-music-tab="Playlists">Playlists</button>
          <a class="btn btn-secondary btn-sm" href="#/radio">Live Radio</a>
        </div>
        ${tracks.length ? `
          ${shelf('Recently played', recent, 'Recent', 'View all')}
          ${shelf('Recently added', tracks, 'Tracks', 'All tracks')}
        ` : `
          <div class="reading-empty drop-zone">
            ${iconSvg('note', 38)}
            <p>No music on this device yet.</p>
            <div class="empty-actions-row">
              <button type="button" class="btn btn-primary" id="music-empty-add">+ Add Music</button>
              <a class="btn btn-secondary" href="#/free-library?tab=music">Free Library</a>
            </div>
          </div>
        `}
      `;
    } else if (activeTab === 'Playlists') {
      const playlist = playlists.find((item) => item.id === selection);
      if (playlist) {
        scope = playlist.tracks.map((id) => trackMap.get(id)).filter(Boolean);
        body = `<section class="music-shelf"><header><h2>${esc(playlist.name)}</h2><button class="btn btn-secondary btn-sm" type="button" data-music-tab="Playlists">All playlists</button></header>
          <button class="btn btn-secondary btn-sm" type="button" id="music-edit-playlist">Edit tracks</button>${scope.map((entry) => row(entry)).join('') || '<p>No tracks in this playlist.</p>'}</section>`;
      } else {
        body = `<section class="music-shelf"><header><h2>Playlists</h2><button type="button" class="btn btn-primary btn-sm" id="music-new-playlist">New playlist</button></header>
          ${playlists.map((playlist) => `<button class="settings-row" type="button" data-music-group="${esc(playlist.id)}"><span><strong>${esc(playlist.name)}</strong><small>${playlist.tracks.length} tracks</small></span><span>›</span></button>`).join('') || '<p>No playlists yet.</p>'}</section>`;
      }
    } else if (['Albums', 'Artists', 'Folders'].includes(activeTab)) {
      const groups = new Map();
      for (const entry of alphabetical) {
        const track = info(entry);
        const key = activeTab === 'Albums' ? track.album + '\u0001' + (track.albumArtist || track.artist) : activeTab === 'Artists' ? track.artist : track.folder;
        const title = activeTab === 'Albums' ? track.album : key;
        if (!groups.has(key)) groups.set(key, { key, title, entries: [] });
        groups.get(key).entries.push(entry);
      }
      const group = groups.get(selection);
      if (group) {
        scope = group.entries;
        body = `<section class="music-shelf"><header><h2>${esc(group.title)}</h2><button type="button" class="btn btn-secondary btn-sm" data-music-tab="${activeTab}">Back</button></header>${scope.map((entry) => row(entry)).join('')}</section>`;
      } else {
        body = `<section class="music-shelf"><header><h2>${activeTab}</h2></header>${[...groups.values()].sort((a, b) => sortTitle(a.title, b.title)).map((item) => `
          <button class="settings-row" type="button" data-music-group="${esc(encodeURIComponent(item.key))}"><span><strong>${esc(item.title)}</strong><small>${item.entries.length} tracks</small></span><span>›</span></button>`).join('') || '<p>No tracks yet.</p>'}</section>`;
      }
    } else {
      if (activeTab === 'Search') {
        const value = query.toLowerCase();
        scope = value ? alphabetical.filter((entry) => [info(entry).title, info(entry).artist, info(entry).album, info(entry).folder].some((field) => field.toLowerCase().includes(value))) : [];
      } else if (activeTab === 'Favorites') scope = alphabetical.filter((entry) => favorites.has(entry.id));
      else if (activeTab === 'Recent') scope = recent;
      else if (activeTab === 'Top') scope = top;
      body = `<section class="music-shelf"><header><h2>${activeTab}</h2>${scope.length ? '<button type="button" class="btn btn-secondary btn-sm" id="music-play-all">Play all</button>' : ''}</header>
        ${scope.map((entry) => row(entry)).join('') || `<p>${activeTab === 'Search' && query ? 'No matches.' : activeTab === 'Search' ? 'Search tracks, artists, and albums.' : 'No tracks yet.'}</p>`}</section>`;
    }

    root.innerHTML = `<div class="music-library">
      <div class="tabs-row shelf-mode-tabs">
        <button type="button" class="tab-btn active" aria-current="page">My Library</button>
        <a class="tab-btn" href="#/free-library?tab=music">Free Library</a>
      </div>
      <form class="music-search"><input name="query" type="search" value="${esc(query)}" placeholder="Search your music" aria-label="Search music" /></form>
      <div class="music-tabs" role="group" aria-label="Music sections">${TABS.map((tab) => `<button class="btn btn-secondary" type="button" data-music-tab="${tab}" aria-pressed="${tab === activeTab}">${tab}</button>`).join('')}</div>
      ${body}
      <input type="file" id="music-files" accept=".mp3,.flac,.ogg,.m4a,.wav" multiple hidden />
      <input type="file" id="music-folder" webkitdirectory multiple hidden />
    </div>`;

    const screen = root.querySelector('.music-library');
    const files = screen.querySelector('#music-files');
    const folder = screen.querySelector('#music-folder');
    setTopbarAddAction(() => openAddMusicModal(files, folder));
    screen.querySelector('#music-empty-add')?.addEventListener('click', () => openAddMusicModal(files, folder));

    const form = screen.querySelector('.music-search');
    form.onsubmit = (event) => { event.preventDefault(); query = form.elements.query.value.trim(); view('Search'); };
    const tabs = screen.querySelector('.music-tabs');
    const active = tabs.querySelector('[aria-pressed=true]');
    if (active) tabs.scrollLeft = active.offsetLeft - tabs.offsetLeft - tabs.clientWidth / 3;
    screen.querySelectorAll('[data-music-tab]').forEach((button) => { button.onclick = () => view(button.dataset.musicTab); });
    screen.querySelectorAll('[data-music-group]').forEach((button) => {
      button.onclick = () => { selection = activeTab === 'Playlists' ? button.dataset.musicGroup : decodeURIComponent(button.dataset.musicGroup); paint(); };
    });
    screen.querySelectorAll('[data-music-track]').forEach((button) => {
      button.onclick = () => {
        const id = button.dataset.musicTrack;
        const queue = scope.some((track) => track.id === id) ? scope : tracks;
        startMusic(queue, id, details);
        openMusicNowPlaying();
      };
    });
    screen.querySelector('#music-play-all')?.addEventListener('click', () => { startMusic(scope, scope[0].id, details); openMusicNowPlaying(); });
    screen.querySelectorAll('[data-music-menu]').forEach((button) => {
      button.onclick = () => trackOptions(trackMap.get(button.dataset.musicMenu), favorites.has(button.dataset.musicMenu), playlists);
    });
    screen.querySelector('#music-new-playlist')?.addEventListener('click', () => playlistEditor(null, tracks));
    screen.querySelector('#music-edit-playlist')?.addEventListener('click', () => playlistEditor(playlists.find((item) => item.id === selection), tracks));

    async function importTracks(event) {
      const all = [...event.currentTarget.files];
      const supported = all.filter((file) => /\.(mp3|flac|ogg|m4a|wav)$/i.test(file.name));
      const results = await Promise.allSettled(supported.map((file) => registerLocalFile(file, 'music')));
      if (results.length !== all.length || results.some(({ status }) => status === 'rejected')) toast('Some files could not be imported as music.');
      await Promise.all(results.flatMap((result) => result.status === 'fulfilled' ? [readDetails(result.value)] : []));
      if (screen.isConnected) paint();
    }
    files.onchange = folder.onchange = importTracks;
  }

  async function readDetails(entry) { details.set(entry.id, await loadMusicDetails(entry)); }

  function playlistEditor(playlist, tracks) {
    openModal({
      title: playlist ? 'Edit playlist' : 'New playlist',
      bodyHtml: `<form class="music-playlist-form"><label>Name <input name="name" value="${esc(playlist?.name || '')}" maxlength="80" required /></label>
        ${tracks.map((entry) => `<label class="music-check"><input type="checkbox" value="${esc(entry.id)}" ${playlist?.tracks.includes(entry.id) ? 'checked' : ''} />${esc(info(entry).title)}</label>`).join('')}
        <button class="btn btn-primary" type="submit">Save playlist</button></form>`,
      onMount(slot, close) {
        const form = slot.querySelector('form');
        form.onsubmit = (event) => {
          event.preventDefault();
          const name = form.elements.name.value.trim();
          if (!name) return;
          const selectedTracks = [...form.querySelectorAll('input:checked')].map((input) => input.value);
          const set = new Set(selectedTracks);
          const existing = playlist?.tracks.filter((id) => set.delete(id)) || [];
          const item = { id: playlist?.id || crypto.randomUUID(), name, tracks: [...existing, ...set] };
          updateState((state) => { state.musicPlaylists = [item, ...(state.musicPlaylists || []).filter((old) => old.id !== item.id)]; });
          close();
          activeTab = 'Playlists';
          selection = item.id;
          paint();
        };
      },
    });
  }

  function streamEditor(entry) {
    openModal({
      title: entry ? 'Edit stream link' : 'Add stream link',
      bodyHtml: '<form class="music-playlist-form" id="music-stream-form"><p>Use a direct HTTPS link to an audio file.</p>' +
        '<label>HTTPS audio link<input class="input" type="url" name="url" required value="' + esc(entry?.streamUrl || '') + '"></label>' +
        (entry ? '' : '<label>Track title<input class="input" name="title" required maxlength="250"></label>') +
        '<p role="status"></p><button class="btn btn-primary">Save</button></form>',
      onMount(slot, close) {
        const form = slot.querySelector('form');
        form.onsubmit = async (event) => {
          event.preventDefault();
          const status = form.querySelector('[role=status]');
          const title = entry?.name || form.elements.title.value.trim();
          if (!title) { status.textContent = 'Enter a track title.'; return; }
          const save = form.querySelector('button');
          save.disabled = true;
          try {
            const updated = await saveMusicStream(form.elements.url.value, title, entry?.id);
            await readDetails(updated);
            updateMusicQueueDetails(updated.id, { ...info(updated), streamUrl: updated.streamUrl });
            if (!form.isConnected) return;
            close();
            if (location.hash.split('?')[0] === '#/music') paint();
            toast('Stream link saved.');
          } catch (error) {
            status.textContent = error.message || 'Couldn’t save the stream link.';
          } finally {
            save.disabled = false;
          }
        };
      },
    });
  }

  function editTrackDetails(entry) {
    const current = info(entry);
    const fields = { title: 'Track title', artist: 'Artist', album: 'Album', albumArtist: 'Album artist' };
    const edited = Boolean(getState().musicTrackDetails?.[entry.id]);
    openModal({
      title: 'Edit track details',
      bodyHtml: '<form class="music-playlist-form">' + Object.entries(fields).map(([key, label]) =>
        '<label>' + label + '<input class="input" name="' + key + '" value="' + esc(
          ['Unknown artist', 'Unknown album'].includes(current[key]) && key !== 'title' ? '' : current[key] || ''
        ) + '" maxlength="250"' + (key === 'title' ? ' required' : '') + '></label>').join('') +
        '<button class="btn btn-primary">Save</button>' +
        (edited ? '<button type="button" class="btn btn-secondary" id="music-details-reset">Reset</button>' : '') + '</form>',
      onMount(slot, close) {
        const form = slot.querySelector('form');
        async function refresh() {
          close();
          await readDetails(entry);
          updateMusicQueueDetails(entry.id, info(entry));
          if (activeTab === 'Artists' || activeTab === 'Albums') selection = '';
          if (location.hash.split('?')[0] === '#/music') paint();
        }
        form.elements.title.oninput = () => form.elements.title.setCustomValidity('');
        form.onsubmit = (event) => {
          event.preventDefault();
          const [title, artist, album, albumArtist] = Object.keys(fields).map((key) => form.elements[key].value.trim());
          if (!title) {
            form.elements.title.setCustomValidity('Enter a track title.');
            form.elements.title.reportValidity();
            return;
          }
          updateState((state) => {
            (state.musicTrackDetails ??= {})[entry.id] = {
              title, artist: artist || 'Unknown artist', album: album || 'Unknown album', albumArtist,
            };
          });
          refresh();
        };
        slot.querySelector('#music-details-reset')?.addEventListener('click', () => {
          updateState((state) => { delete state.musicTrackDetails[entry.id]; });
          refresh();
        });
      },
    });
  }

  function trackOptions(entry, favorite, playlists) {
    openModal({
      title: info(entry).title,
      bodyHtml: `<button class="settings-row" type="button" id="music-favorite">${favorite ? 'Remove from favorites' : 'Add to favorites'}</button>
        <button type="button" class="settings-row" id="music-edit-details">Edit track details</button>
        ${entry.streamUrl ? '<button type="button" class="settings-row" id="music-edit-stream">Edit stream link</button>' : ''}
        ${playlists.map((playlist) => `<button type="button" class="settings-row" data-add-playlist="${esc(playlist.id)}">Add to ${esc(playlist.name)}</button>`).join('')}
        <button type="button" class="settings-row" id="music-new-for-track">New playlist</button>`,
      onMount(slot, close) {
        slot.querySelector('#music-edit-stream')?.addEventListener('click', () => streamEditor(entry));
        slot.querySelector('#music-edit-details').onclick = () => editTrackDetails(entry);
        slot.querySelector('#music-favorite').onclick = () => {
          updateState((state) => {
            const ids = new Set(state.musicFavorites || []);
            if (favorite) ids.delete(entry.id); else ids.add(entry.id);
            state.musicFavorites = [...ids];
          });
          close();
          paint();
        };
        slot.querySelectorAll('[data-add-playlist]').forEach((button) => {
          button.onclick = () => {
            updateState((state) => {
              const playlist = state.musicPlaylists.find((item) => item.id === button.dataset.addPlaylist);
              if (!playlist.tracks.includes(entry.id)) playlist.tracks.push(entry.id);
            });
            close();
            toast('Added to playlist.');
          };
        });
        slot.querySelector('#music-new-for-track').onclick = () => playlistEditor(null, [entry, ...localShelfFiles.music.filter((track) => track !== entry)]);
      },
    });
  }

  paint();
  const initial = root.querySelector('.music-library');
  Promise.all(localShelfFiles.music.map(readDetails)).then(() => {
    if (initial.isConnected && document.activeElement !== initial.querySelector('.music-search input')) paint();
  });
}
