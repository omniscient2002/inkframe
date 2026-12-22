import { esc, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { resolveArchiveAudioStream, searchFreeMusicLive } from '../services/api.js?v=3';
import { playTrack, updateMusicQueueDetails } from '../services/audioPlayer.js?v=3';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { getState, localShelfFiles, registerLocalFile, saveMusicStream, updateState } from '../state.js?v=3';
import { fallback, loadMusicDetails, startMusic } from '../services/musicTracks.js';
import { openMusicNowPlaying } from '../components/musicNowPlaying.js';

const TABS = ['Home','Discover','Search','Tracks','Albums','Artists','Folders','Top','Favorites','Recent','Playlists'];
let activeTab = 'Home';
let discoverQuery = '';
let discoverLiveResults = null;
let discoverLoading = false;
const sortTitle = new Intl.Collator(undefined,{ numeric:true,sensitivity:'base' }).compare;

const CURATED_FREE_MUSIC = [
  { id: 'cur-goldberg', identifier: 'OpenGoldbergVariations-BWV988', title: 'Goldberg Variations (CC0 Piano)', artist: 'Kimiko Ishizaka · J.S. Bach', genre: 'CC0 Classical Focus', year: '2012', color: '#0F766E' },
  { id: 'cur-lofi-ambient', identifier: 'ambient-study-music', title: 'Ambient Study & Deep Reading', artist: 'Internet Archive Netlabels', genre: 'Ambient / Focus', year: 'CC', color: '#4F46E5' },
  { id: 'cur-satie', identifier: 'GymnopedieNo1', title: 'Gymnopédie No. 1 (Calm Piano)', artist: 'Erik Satie · Public Domain', genre: 'Public Domain Piano', year: '1888', color: '#B45309' },
  { id: 'cur-debussy', identifier: 'DebussyClairDeLune', title: 'Clair de Lune (Nocturne)', artist: 'Claude Debussy · Public Domain', genre: 'Public Domain Piano', year: '1905', color: '#0369A1' },
  { id: 'cur-chopin', identifier: 'ChopinNocturneOp9No2', title: 'Nocturne in E-flat Major, Op. 9', artist: 'Frédéric Chopin · Public Domain', genre: 'Public Domain Piano', year: '1832', color: '#7C3AED' },
  { id: 'cur-jazz-lounge', identifier: '78rpm_jazz_classics', title: 'Vintage Midnight Jazz Lounge', artist: 'Public Domain Jazz Archive', genre: 'Classic Jazz', year: '1930s', color: '#BE123C' },
];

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

  function paint() {
    const tracks = [...localShelfFiles.music].sort((a,b) => b.importedAt - a.importedAt);
    const state = getState();
    const favorites = new Set(state.musicFavorites || []);
    const plays = state.musicPlays || {};
    const playlists = state.musicPlaylists || [];
    const recent = tracks.filter((track) => plays[track.id]).sort((a,b) => plays[b.id].last - plays[a.id].last);
    const top = [...recent].sort((a,b) => plays[b.id].count - plays[a.id].count);
    const alphabetical = [...tracks].sort((a,b) => sortTitle(info(a).title, info(b).title));
    const trackMap = new Map(tracks.map((track) => [track.id, track]));
    let scope = alphabetical;
    let body = '';

    function row(entry, card = false) {
      const { title, artist } = info(entry);
      return `<article class="music-track ${card ? 'music-card' : ''}">
        <button type="button" class="music-open" data-music-track="${esc(entry.id)}">
          <span class="music-cover">${iconSvg('note',card ? 30 : 22)}</span>
          <span><strong>${esc(title)}</strong><small>${esc(artist)}</small></span>
        </button>
        ${card ? '' : `<button type="button" class="ink-icon-btn" data-music-menu="${esc(entry.id)}" aria-label="Options for ${esc(title)}">${iconSvg('more',17)}</button>`}
      </article>`;
    }

    if (activeTab === 'Home') {
      const shelf = (title, items, tab, label) => `<section class="music-shelf">
        <header><h2>${title}</h2><button class="btn btn-secondary" type="button" data-music-tab="${tab}">${label}</button></header>
        ${items.length ? `<div class="music-card-strip">${items.slice(0,8).map((entry) => row(entry,true)).join('')}</div>` : '<p>No tracks yet.</p>'}
      </section>`;
      scope = tracks;
      body = `<div class="music-shortcuts">
          <button class="btn btn-primary" type="button" data-music-tab="Discover">✨ Discover Free Music</button>
          <button class="btn btn-secondary" type="button" data-music-tab="Playlists">Playlists</button>
          <a class="btn btn-secondary" href="#/radio">Live Radio</a>
        </div>
        ${shelf('Recently played',recent,'Recent','View all')}
        ${shelf('Recently added',tracks,'Tracks','All tracks')}`;
    } else if (activeTab === 'Discover') {
      const discItems = discoverLiveResults || CURATED_FREE_MUSIC;
      const vibes = ['ambient', 'lofi', 'piano', 'jazz', 'synthwave', 'classical'];
      body = `<section class="music-shelf">
        <header><h2>Free &amp; Open-License Music</h2></header>
        <p style="margin:0 0 10px;color:var(--muted);font-size:13px">Stream Creative Commons &amp; Public Domain study tracks from Internet Archive directly in Inkframe’s player, or save streams to your Music shelf.</p>
        <form class="search-row" id="music-disc-form" style="margin-bottom:8px">
          <input class="input" id="music-disc-q" value="${esc(discoverQuery)}" placeholder="Search free ambient, lo-fi, jazz, classical…" />
          <button type="submit" class="btn btn-primary">Search</button>
          ${discoverLiveResults ? '<button type="button" class="btn btn-secondary" id="music-disc-clear">Reset</button>' : ''}
        </form>
        <div class="chips-row" style="margin-bottom:10px">
          ${vibes.map((v) => `<button type="button" class="chip ${discoverQuery.toLowerCase() === v ? 'active' : ''}" data-disc-vibe="${v}">${v.charAt(0).toUpperCase() + v.slice(1)}</button>`).join('')}
        </div>
        <div class="cards-stack">
          ${discoverLoading ? '<div class="loading-shell">Searching Internet Archive Music…</div>' : discItems.map((item, idx) => `
            <article class="media-card">
              <div class="cover-box square" style="background:linear-gradient(135deg,${esc(item.color || 'var(--music)')},#111827)">
                <span>${iconSvg('note', 24)}</span>
                ${item.coverUrl ? `<img src="${esc(item.coverUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
              </div>
              <div class="card-body">
                <h3 class="card-title">${esc(item.title)}</h3>
                <div class="card-author">${esc(item.artist)}</div>
                <div class="card-meta">${esc(item.genre)} · ${esc(item.year || 'Open License')}</div>
                <div class="card-actions">
                  <button type="button" class="btn btn-primary btn-sm" data-disc-play="${idx}">▶ Play</button>
                  <button type="button" class="btn btn-secondary btn-sm" data-disc-save="${idx}">+ Save to Music</button>
                </div>
              </div>
            </article>
          `).join('') || '<div class="loading-shell">No open-license tracks found for that search.</div>'}
        </div>
      </section>`;
    } else if (activeTab === 'Playlists') {
      const playlist = playlists.find((item) => item.id === selection);
      if (playlist) {
        scope = playlist.tracks.map((id) => trackMap.get(id)).filter(Boolean);
        body = `<section class="music-shelf"><header><h2>${esc(playlist.name)}</h2><button class="btn btn-secondary" type="button" data-music-tab="Playlists">All playlists</button></header>
          <button class="btn btn-secondary" type="button" id="music-edit-playlist">Edit tracks</button>${scope.map((entry) => row(entry)).join('') || '<p>No tracks in this playlist.</p>'}</section>`;
      } else {
        body = `<section class="music-shelf"><header><h2>Playlists</h2><button type="button" class="btn btn-primary" id="music-new-playlist">New playlist</button></header>
          ${playlists.map((playlist) => `<button class="settings-row" type="button" data-music-group="${esc(playlist.id)}"><span><strong>${esc(playlist.name)}</strong><small>${playlist.tracks.length} tracks</small></span><span>›</span></button>`).join('') || '<p>No playlists yet.</p>'}</section>`;
      }
    } else if (['Albums','Artists','Folders'].includes(activeTab)) {
      const groups = new Map();
      for (const entry of alphabetical) {
        const track = info(entry);
        const key = activeTab === 'Albums' ? track.album + '\u0001' + (track.albumArtist || track.artist) : activeTab === 'Artists' ? track.artist : track.folder;
        const title = activeTab === 'Albums' ? track.album : key;
        if (!groups.has(key)) groups.set(key,{ key, title, entries:[] });
        groups.get(key).entries.push(entry);
      }
      const group = groups.get(selection);
      if (group) {
        scope = group.entries;
        body = `<section class="music-shelf"><header><h2>${esc(group.title)}</h2><button type="button" class="btn btn-secondary" data-music-tab="${activeTab}">Back</button></header>${scope.map((entry) => row(entry)).join('')}</section>`;
      } else body = `<section class="music-shelf"><header><h2>${activeTab}</h2></header>${[...groups.values()].sort((a,b) => sortTitle(a.title,b.title)).map((item) => `
        <button class="settings-row" type="button" data-music-group="${esc(encodeURIComponent(item.key))}"><span><strong>${esc(item.title)}</strong><small>${item.entries.length} tracks</small></span><span>›</span></button>`).join('') || '<p>No tracks yet.</p>'}</section>`;
    } else {
      if (activeTab === 'Search') {
        const value = query.toLowerCase();
        scope = value ? alphabetical.filter((entry) => [info(entry).title,info(entry).artist,info(entry).album,info(entry).folder].some((field) => field.toLowerCase().includes(value))) : [];
      } else if (activeTab === 'Favorites') scope = alphabetical.filter((entry) => favorites.has(entry.id));
      else if (activeTab === 'Recent') scope = recent;
      else if (activeTab === 'Top') scope = top;
      body = `<section class="music-shelf"><header><h2>${activeTab}</h2>${scope.length ? '<button type="button" class="btn btn-secondary" id="music-play-all">Play all</button>' : ''}</header>
        ${scope.map((entry) => row(entry)).join('') || `<p>${activeTab === 'Search' && query ? 'No matches.' : activeTab === 'Search' ? 'Search tracks, artists, and albums.' : 'No tracks yet.'}</p>`}</section>`;
    }

    root.innerHTML = `<div class="music-library">
      <header class="music-heading"><a href="#/home" class="ink-icon-btn surface" aria-label="Back to library">${iconSvg('back',22)}</a><h1>Music</h1><button class="ink-icon-btn surface" type="button" id="music-add" aria-label="Add music">${iconSvg('plusCircle',22)}</button></header>
      <form class="music-search"><input name="query" type="search" value="${esc(query)}" placeholder="Search music" aria-label="Search music" /></form>
      <div class="music-tabs" role="group" aria-label="Music sections">${TABS.map((tab) => `<button class="btn btn-secondary" type="button" data-music-tab="${tab}" aria-pressed="${tab === activeTab}">${tab}</button>`).join('')}</div>
      ${body}
      <input type="file" id="music-files" accept=".mp3,.flac,.ogg,.m4a,.wav" multiple hidden />
      <input type="file" id="music-folder" webkitdirectory multiple hidden />
    </div>`;
    const screen = root.querySelector('.music-library');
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
        startMusic(queue,id,details);
        openMusicNowPlaying();
      };
    });
    screen.querySelector('#music-play-all')?.addEventListener('click', () => { startMusic(scope,scope[0].id,details); openMusicNowPlaying(); });
    screen.querySelectorAll('[data-music-menu]').forEach((button) => {
      button.onclick = () => trackOptions(trackMap.get(button.dataset.musicMenu), favorites.has(button.dataset.musicMenu), playlists);
    });
    screen.querySelector('#music-new-playlist')?.addEventListener('click', () => playlistEditor(null,tracks));
    screen.querySelector('#music-edit-playlist')?.addEventListener('click', () => playlistEditor(playlists.find((item) => item.id === selection),tracks));

    async function runDiscoverSearch(q) {
      const term = String(q || '').trim();
      discoverQuery = term;
      if (term.length < 2) { discoverLiveResults = null; paint(); return; }
      discoverLoading = true;
      paint();
      try {
        discoverLiveResults = await searchFreeMusicLive(term);
      } catch {
        discoverLiveResults = [];
      } finally {
        discoverLoading = false;
        if (screen.isConnected) paint();
      }
    }

    async function resolvePlayableUrl(item) {
      let url = item.streamUrl || await resolveArchiveAudioStream(item.identifier).catch(() => null);
      if (!url) {
        const hits = await searchFreeMusicLive(item.title.split('(')[0].trim()).catch(() => []);
        for (const h of hits.slice(0, 3)) {
          url = await resolveArchiveAudioStream(h.identifier).catch(() => null);
          if (url) break;
        }
      }
      return url;
    }

    screen.querySelector('#music-disc-form')?.addEventListener('submit', (e) => {
      e.preventDefault();
      runDiscoverSearch(screen.querySelector('#music-disc-q')?.value || '');
    });
    screen.querySelector('#music-disc-clear')?.addEventListener('click', () => {
      discoverQuery = '';
      discoverLiveResults = null;
      paint();
    });
    screen.querySelectorAll('[data-disc-vibe]').forEach((b) => {
      b.onclick = () => runDiscoverSearch(b.getAttribute('data-disc-vibe'));
    });
    const activeDiscList = discoverLiveResults || CURATED_FREE_MUSIC;
    screen.querySelectorAll('[data-disc-play]').forEach((b) => {
      b.onclick = async (e) => {
        const btn = e.currentTarget;
        const item = activeDiscList[Number(btn.getAttribute('data-disc-play'))];
        if (!item) return;
        btn.disabled = true;
        btn.textContent = 'Loading…';
        try {
          const url = await resolvePlayableUrl(item);
          if (!url) {
            toast('No direct MP3 found — try another track.');
            return;
          }
          playTrack({
            title: item.title,
            subtitle: item.artist,
            src: url,
            coverUrl: `https://archive.org/services/img/${encodeURIComponent(item.identifier)}`,
            isLive: false,
            route: '#/music',
          });
          recordRewardEvent('music_discover', { xpOverride: 10, silent: true });
          toast(`Now playing: ${item.title}`);
        } finally {
          if (btn.isConnected) { btn.disabled = false; btn.textContent = '▶ Play'; }
        }
      };
    });
    screen.querySelectorAll('[data-disc-save]').forEach((b) => {
      b.onclick = async (e) => {
        const btn = e.currentTarget;
        const item = activeDiscList[Number(btn.getAttribute('data-disc-save'))];
        if (!item) return;
        btn.disabled = true;
        btn.textContent = 'Saving…';
        try {
          const url = await resolvePlayableUrl(item);
          if (!url) { toast('Could not resolve direct stream link.'); return; }
          const saved = await saveMusicStream(url, `${item.title} — ${item.artist}`);
          await readDetails(saved);
          toast(`Saved “${item.title}” to Music!`);
        } catch (err) {
          toast(err?.message || 'Already in your Music library.');
        } finally {
          if (btn.isConnected) { btn.disabled = false; btn.textContent = '+ Save to Music'; }
        }
      };
    });
    const files = screen.querySelector('#music-files');
    const folder = screen.querySelector('#music-folder');
    screen.querySelector('#music-add').onclick = () => openModal({
      title: 'Add music',
      bodyHtml: '<div class="music-shortcuts"><button type="button" class="btn btn-secondary" data-music-picker="files">Choose tracks</button><button type="button" class="btn btn-secondary" data-music-picker="folder">Choose folder</button><button type="button" class="btn btn-secondary" id="music-add-stream">Add stream link</button></div>',
      onMount(slot,close) {
        slot.querySelector('#music-add-stream').onclick = () => streamEditor();
        slot.querySelectorAll('[data-music-picker]').forEach((button) => {
          button.onclick = () => { close(); (button.dataset.musicPicker === 'files' ? files : folder).click(); };
        });
      },
    });
    async function importTracks(event) {
      const all = [...event.currentTarget.files];
      const supported = all.filter((file) => /\.(mp3|flac|ogg|m4a|wav)$/i.test(file.name));
      const results = await Promise.allSettled(supported.map((file) => registerLocalFile(file,'music')));
      if (results.length !== all.length || results.some(({status}) => status === 'rejected')) toast('Some files could not be imported as music.');
      await Promise.all(results.flatMap((result) => result.status === 'fulfilled' ? [readDetails(result.value)] : []));
      if (screen.isConnected) paint();
    }
    files.onchange = folder.onchange = importTracks;
  }

  async function readDetails(entry) { details.set(entry.id, await loadMusicDetails(entry)); }

  function playlistEditor(playlist, tracks) {
    openModal({
      title:playlist ? 'Edit playlist' : 'New playlist',
      bodyHtml:`<form class="music-playlist-form"><label>Name <input name="name" value="${esc(playlist?.name || '')}" maxlength="80" required /></label>
        ${tracks.map((entry) => `<label class="music-check"><input type="checkbox" value="${esc(entry.id)}" ${playlist?.tracks.includes(entry.id) ? 'checked' : ''} />${esc(info(entry).title)}</label>`).join('')}
        <button class="btn btn-primary" type="submit">Save playlist</button></form>`,
      onMount(slot,close) {
        const form = slot.querySelector('form');
        form.onsubmit = (event) => {
          event.preventDefault();
          const name = form.elements.name.value.trim();
          if (!name) return;
          const selectedTracks = [...form.querySelectorAll('input:checked')].map((input) => input.value);
          const set = new Set(selectedTracks);
          const existing = playlist?.tracks.filter((id) => set.delete(id)) || [];
          const item = { id:playlist?.id || crypto.randomUUID(), name, tracks:[...existing,...set] };
          updateState((state) => { state.musicPlaylists = [item,...(state.musicPlaylists || []).filter((old) => old.id !== item.id)]; });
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
      title:info(entry).title,
      bodyHtml:`<button class="settings-row" type="button" id="music-favorite">${favorite ? 'Remove from favorites' : 'Add to favorites'}</button>
        <button type="button" class="settings-row" id="music-edit-details">Edit track details</button>
        ${entry.streamUrl ? '<button type="button" class="settings-row" id="music-edit-stream">Edit stream link</button>' : ''}
        ${playlists.map((playlist) => `<button type="button" class="settings-row" data-add-playlist="${esc(playlist.id)}">Add to ${esc(playlist.name)}</button>`).join('')}
        <button type="button" class="settings-row" id="music-new-for-track">New playlist</button>`,
      onMount(slot,close) {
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
        slot.querySelector('#music-new-for-track').onclick = () => playlistEditor(null,[entry,...localShelfFiles.music.filter((track) => track !== entry)]);
      },
    });
  }

  paint();
  const initial = root.querySelector('.music-library');
  Promise.all(localShelfFiles.music.map(readDetails)).then(() => {
    if (initial.isConnected && document.activeElement !== initial.querySelector('.music-search input')) paint();
  });
}
