// Unified Free Library View — Consistent single hub for all 5 free public-domain / open-license catalogs:
// Books · Comics · Audiobooks · Music · Videos (Classic Cinema).
import { CATALOGS } from '../../data/catalogs.js';
import { esc, formatBytes, initialsOf, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import {
  fetchRssXml,
  parseRssEpisodes,
  resolveArchiveAudioStream,
  searchFreeAudiobooksLive,
  searchFreeBooksLive,
  searchFreeComicsLive,
  searchFreeMoviesLive,
  searchFreeMusicLive,
} from '../services/api.js?v=26';
import { playTrack } from '../services/audioPlayer.js?v=3';
import { autoSyncRemoteBookIfEnabled, queueRemoteBookToEreaders } from '../services/ereaderSync.js?v=26';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { saveMusicStream } from '../state.js?v=26';

const CURATED_FREE_MUSIC = [
  { id: 'cur-goldberg', identifier: 'OpenGoldbergVariations-BWV988', title: 'Goldberg Variations (CC0 Piano)', artist: 'Kimiko Ishizaka · J.S. Bach', genre: 'Classical', year: '2012', color: '#0F766E' },
  { id: 'cur-lofi-ambient', identifier: 'ambient-study-music', title: 'Ambient Study & Deep Reading', artist: 'Internet Archive Netlabels', genre: 'Ambient', year: 'CC', color: '#4F46E5' },
  { id: 'cur-satie', identifier: 'GymnopedieNo1', title: 'Gymnopédie No. 1 (Calm Piano)', artist: 'Erik Satie · Public Domain', genre: 'Piano', year: '1888', color: '#B45309' },
  { id: 'cur-debussy', identifier: 'DebussyClairDeLune', title: 'Clair de Lune (Nocturne)', artist: 'Claude Debussy · Public Domain', genre: 'Piano', year: '1905', color: '#0369A1' },
  { id: 'cur-chopin', identifier: 'ChopinNocturneOp9No2', title: 'Nocturne in E-flat Major, Op. 9', artist: 'Frédéric Chopin · Public Domain', genre: 'Piano', year: '1832', color: '#7C3AED' },
  { id: 'cur-jazz-lounge', identifier: '78rpm_jazz_classics', title: 'Vintage Midnight Jazz Lounge', artist: 'Public Domain Jazz Archive', genre: 'Jazz', year: '1930s', color: '#BE123C' },
];

const CURATED_CLASSIC_FILMS = [
  { id: 'ia-film-night_of_the_living_dead', identifier: 'night_of_the_living_dead', title: 'Night of the Living Dead', director: 'George A. Romero', year: '1968', genre: 'Horror', description: 'Landmark independent horror masterpiece that redefined modern cinema.', posterUrl: 'https://archive.org/services/img/night_of_the_living_dead', watchUrl: 'https://archive.org/details/night_of_the_living_dead' },
  { id: 'ia-film-Charade_1963', identifier: 'Charade_1963', title: 'Charade', director: 'Stanley Donen', year: '1963', genre: 'Thriller', description: 'Audrey Hepburn and Cary Grant in a sharp Parisian Hitchcockian thriller.', posterUrl: 'https://archive.org/services/img/Charade_1963', watchUrl: 'https://archive.org/details/Charade_1963' },
  { id: 'ia-film-his_girl_friday', identifier: 'his_girl_friday', title: 'His Girl Friday', director: 'Howard Hawks', year: '1940', genre: 'Comedy', description: 'Rapid-fire newsroom comedy starring Cary Grant and Rosalind Russell.', posterUrl: 'https://archive.org/services/img/his_girl_friday', watchUrl: 'https://archive.org/details/his_girl_friday' },
  { id: 'ia-film-TheGeneral_201507', identifier: 'TheGeneral_201507', title: 'The General', director: 'Buster Keaton', year: '1926', genre: 'Silent', description: 'Buster Keaton’s breathtaking locomotive stunt epic.', posterUrl: 'https://archive.org/services/img/TheGeneral_201507', watchUrl: 'https://archive.org/details/TheGeneral_201507' },
  { id: 'ia-film-Nosferatu_1922', identifier: 'Nosferatu_1922', title: 'Nosferatu', director: 'F. W. Murnau', year: '1922', genre: 'Horror', description: 'Iconic atmospheric silent vampire classic.', posterUrl: 'https://archive.org/services/img/Nosferatu_1922', watchUrl: 'https://archive.org/details/Nosferatu_1922' },
  { id: 'ia-film-HouseOnHauntedHill1959', identifier: 'HouseOnHauntedHill1959', title: 'House on Haunted Hill', director: 'William Castle', year: '1959', genre: 'Horror', description: 'Vincent Price invites five strangers to survive one night in a haunted mansion.', posterUrl: 'https://archive.org/services/img/HouseOnHauntedHill1959', watchUrl: 'https://archive.org/details/HouseOnHauntedHill1959' },
  { id: 'ia-film-SherlockJr.1924', identifier: 'SherlockJr.1924', title: 'Sherlock Jr.', director: 'Buster Keaton', year: '1924', genre: 'Silent', description: 'A film projectionist steps straight inside the silver screen to solve a mystery.', posterUrl: 'https://archive.org/services/img/SherlockJr.1924', watchUrl: 'https://archive.org/details/SherlockJr.1924' },
  { id: 'ia-film-CarnivalOfSouls1962', identifier: 'CarnivalOfSouls1962', title: 'Carnival of Souls', director: 'Herk Harvey', year: '1962', genre: 'Thriller', description: 'Haunting indie classic that inspired decades of surreal cinema.', posterUrl: 'https://archive.org/services/img/CarnivalOfSouls1962', watchUrl: 'https://archive.org/details/CarnivalOfSouls1962' },
];

const audiobookDetailCache = new Map();
const filmDetailCache = new Map();

let activeTab = 'books';
let activeGenre = 'All';
let searchQuery = '';
let liveResults = null;
let searching = false;

export function renderFreeLibraryView(root, params) {
  const reqTab = params?.get('tab')?.toLowerCase();
  if (reqTab && ['books', 'comics', 'audiobooks', 'music', 'videos'].includes(reqTab)) {
    activeTab = reqTab;
    activeGenre = 'All';
    searchQuery = '';
    liveResults = null;
  }

  const bookGenres = ['All', ...new Set(CATALOGS.freeBooks.map((b) => b.genre))];
  const comicGenres = ['All', ...new Set(CATALOGS.freeComics.map((c) => c.genre))];
  const audioGenres = ['All', ...new Set(CATALOGS.freeAudiobooks.map((a) => a.genre))];
  const musicGenres = ['All', 'Classical', 'Ambient', 'Piano', 'Jazz', 'Lo-Fi', 'Synthwave'];
  const videoGenres = ['All', ...new Set(CURATED_CLASSIC_FILMS.map((v) => v.genre))];

  function currentGenres() {
    if (activeTab === 'books') return bookGenres;
    if (activeTab === 'comics') return comicGenres;
    if (activeTab === 'audiobooks') return audioGenres;
    if (activeTab === 'music') return musicGenres;
    return videoGenres;
  }

  function filteredItems() {
    if (liveResults) return liveResults;
    const list = activeTab === 'books' ? CATALOGS.freeBooks
      : activeTab === 'comics' ? CATALOGS.freeComics
        : activeTab === 'audiobooks' ? CATALOGS.freeAudiobooks
          : activeTab === 'music' ? CURATED_FREE_MUSIC
            : CURATED_CLASSIC_FILMS;
    return activeGenre === 'All' ? list : list.filter((x) => x.genre === activeGenre);
  }

  async function resolveMusicUrl(item) {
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

  function openClassicFilm(film) {
    if (!film?.id) return;
    filmDetailCache.set(film.id, film);
    window.location.hash = `#/film?id=${encodeURIComponent(film.id)}`;
  }

  async function runSearch(queryText) {
    searchQuery = String(queryText || '').trim();
    if (searchQuery.length < 2) { liveResults = null; paint(); return; }
    const q = searchQuery.toLowerCase();
    searching = true;
    paint();
    try {
      if (activeTab === 'comics') {
        const local = CATALOGS.freeComics.filter((c) => `${c.title} ${c.creator} ${c.genre} ${c.description}`.toLowerCase().includes(q));
        const remote = await searchFreeComicsLive(searchQuery).catch(() => []);
        const seen = new Set(local.map((x) => x.id));
        liveResults = [...local, ...remote.filter((r) => !seen.has(r.id))];
      } else if (activeTab === 'books') {
        const local = CATALOGS.freeBooks.filter((b) => `${b.title} ${b.author} ${b.genre}`.toLowerCase().includes(q));
        const remote = await searchFreeBooksLive(searchQuery).catch(() => []);
        const seen = new Set(local.map((x) => x.id));
        liveResults = [...local, ...remote.filter((r) => !seen.has(r.id))];
      } else if (activeTab === 'audiobooks') {
        const local = CATALOGS.freeAudiobooks.filter((a) => `${a.title} ${a.author} ${a.genre}`.toLowerCase().includes(q));
        const remote = await searchFreeAudiobooksLive(searchQuery).catch(() => []);
        const seen = new Set(local.map((x) => x.id));
        liveResults = [...local, ...remote.filter((r) => !seen.has(r.id))];
      } else if (activeTab === 'music') {
        liveResults = await searchFreeMusicLive(searchQuery).catch(() => []);
      } else {
        const local = CURATED_CLASSIC_FILMS.filter((f) => `${f.title} ${f.director} ${f.genre}`.toLowerCase().includes(q));
        const remote = await searchFreeMoviesLive(searchQuery).catch(() => []);
        const seen = new Set(local.map((x) => x.identifier));
        liveResults = [...local, ...remote.filter((r) => !seen.has(r.identifier))];
      }
    } finally {
      searching = false;
      if (root.isConnected) paint();
    }
  }

  function paint() {
    const items = filteredItems();
    const hint = activeTab === 'books' ? 'Search 70,000+ free books…'
      : activeTab === 'comics' ? 'Search free & classic comics…'
        : activeTab === 'audiobooks' ? 'Search 20,000+ free audiobooks…'
          : activeTab === 'music' ? 'Search free ambient, piano, lo-fi, jazz…'
            : 'Search public-domain classic films…';

    root.innerHTML = `
      <div class="tabs-row">
        <button type="button" class="tab-btn ${activeTab === 'books' ? 'active' : ''}" data-fl-tab="books">Books (${CATALOGS.freeBooks.length})</button>
        <button type="button" class="tab-btn ${activeTab === 'comics' ? 'active' : ''}" data-fl-tab="comics">Comics (${CATALOGS.freeComics.length})</button>
        <button type="button" class="tab-btn ${activeTab === 'audiobooks' ? 'active' : ''}" data-fl-tab="audiobooks">Audiobooks (${CATALOGS.freeAudiobooks.length})</button>
        <button type="button" class="tab-btn ${activeTab === 'music' ? 'active' : ''}" data-fl-tab="music">Music (${CURATED_FREE_MUSIC.length})</button>
        <button type="button" class="tab-btn ${activeTab === 'videos' ? 'active' : ''}" data-fl-tab="videos">Videos (${CURATED_CLASSIC_FILMS.length})</button>
      </div>

      <form class="search-row" id="fl-search-form">
        <input class="input" id="fl-search-input" value="${esc(searchQuery)}" placeholder="${esc(hint)}" />
        <button type="submit" class="btn btn-primary">${searching ? 'Searching…' : 'Search'}</button>
        ${liveResults ? `<button type="button" class="btn btn-secondary" id="fl-clear">Clear</button>` : ''}
      </form>

      <div class="chips-row">
        ${currentGenres().map((g) => `<button type="button" class="chip ${(!liveResults && activeGenre === g) || (activeTab === 'music' && searchQuery.toLowerCase() === g.toLowerCase()) ? 'active' : ''}" data-fl-genre="${esc(g)}">${esc(g)}</button>`).join('')}
      </div>

      <div class="cards-stack">
        ${searching ? `<div class="loading-shell">Searching free ${esc(activeTab)}…</div>`
          : items.map((item, idx) => renderCard(item, idx)).join('') || `<div class="loading-shell">No matches found.</div>`}
      </div>
    `;

    root.querySelectorAll('[data-fl-tab]').forEach((btn) => {
      btn.onclick = () => { activeTab = btn.getAttribute('data-fl-tab'); activeGenre = 'All'; searchQuery = ''; liveResults = null; paint(); };
    });
    root.querySelectorAll('[data-fl-genre]').forEach((btn) => {
      btn.onclick = () => {
        const g = btn.getAttribute('data-fl-genre');
        if (activeTab === 'music' && ['Lo-Fi', 'Synthwave'].includes(g)) {
          activeGenre = g;
          runSearch(g);
          return;
        }
        activeGenre = g;
        liveResults = null;
        searchQuery = '';
        paint();
      };
    });
    root.querySelector('#fl-clear')?.addEventListener('click', () => { searchQuery = ''; liveResults = null; activeGenre = 'All'; paint(); });
    root.querySelector('#fl-search-form')?.addEventListener('submit', (e) => {
      e.preventDefault();
      runSearch(root.querySelector('#fl-search-input')?.value || '');
    });

    root.querySelectorAll('[data-fl-get-book]').forEach((link) => {
      link.addEventListener('click', () => {
        const item = items[Number(link.getAttribute('data-fl-get-book'))];
        if (item) autoSyncRemoteBookIfEnabled(item);
      });
    });
    root.querySelectorAll('[data-fl-send-ereader]').forEach((btn) => {
      btn.onclick = async (e) => {
        const b = e.currentTarget;
        const item = items[Number(b.getAttribute('data-fl-send-ereader'))];
        if (!item) return;
        b.disabled = true;
        const old = b.textContent;
        b.textContent = 'Syncing…';
        try {
          await queueRemoteBookToEreaders(item);
          recordRewardEvent('bookmark', { xpOverride: 10, silent: true });
          toast(`Sent “${item.title}” to Kobo Clara BW, OPDS & eReader Inbox!`);
          if (b.isConnected) b.textContent = '✓ On eReader';
        } catch (err) {
          toast(err?.message || 'Could not queue for eReader.');
          if (b.isConnected) { b.disabled = false; b.textContent = old; }
        }
      };
    });
    root.querySelectorAll('[data-play-ab]').forEach((btn) => {
      btn.onclick = () => openAudiobookChapters(items[Number(btn.getAttribute('data-play-ab'))]);
    });
    root.querySelectorAll('[data-fl-video]').forEach((btn) => {
      btn.onclick = () => openClassicFilm(items[Number(btn.getAttribute('data-fl-video'))]);
    });
    root.querySelectorAll('[data-fl-music-play]').forEach((btn) => {
      btn.onclick = async (e) => {
        const b = e.currentTarget;
        const item = items[Number(b.getAttribute('data-fl-music-play'))];
        if (!item) return;
        b.disabled = true;
        b.textContent = 'Loading…';
        try {
          const url = await resolveMusicUrl(item);
          if (!url) { toast('No direct MP3 found — try another track.'); return; }
          playTrack({
            title: item.title,
            subtitle: item.artist,
            src: url,
            coverUrl: item.coverUrl || '',
            isLive: false,
            route: '#/free-library?tab=music',
          });
          recordRewardEvent('music_discover', { xpOverride: 10, silent: true });
          toast(`Now playing: ${item.title}`);
        } finally {
          if (b.isConnected) { b.disabled = false; b.textContent = '▶ Play'; }
        }
      };
    });
    root.querySelectorAll('[data-fl-music-save]').forEach((btn) => {
      btn.onclick = async (e) => {
        const b = e.currentTarget;
        const item = items[Number(b.getAttribute('data-fl-music-save'))];
        if (!item) return;
        b.disabled = true;
        b.textContent = 'Saving…';
        try {
          const url = await resolveMusicUrl(item);
          if (!url) { toast('Could not resolve direct stream link.'); return; }
          await saveMusicStream(url, `${item.title} — ${item.artist}`);
          toast(`Saved “${item.title}” to My Music!`);
        } catch (err) {
          toast(err?.message || 'Already in your Music library.');
        } finally {
          if (b.isConnected) { b.disabled = false; b.textContent = '+ Save to Music'; }
        }
      };
    });
  }

  function renderCard(item, idx) {
    if (activeTab === 'books') {
      return `
        <article class="media-card">
          <div class="cover-box" style="background:linear-gradient(135deg,var(--books),#1f2937)">
            <span>${esc(initialsOf(item.title))}</span>
            ${item.coverUrl ? `<img src="${esc(item.coverUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
          </div>
          <div class="card-body">
            <h3 class="card-title">${esc(item.title)}</h3>
            <div class="card-author">${esc(item.author)}</div>
            <div class="card-meta">${esc(item.genre)} · ${formatBytes(item.sizeBytes)} · ${esc(item.licenseLabel || 'Public Domain')}</div>
            <p class="card-desc">${esc(item.description)}</p>
            <div class="card-actions">
              <a class="btn btn-primary btn-sm" href="${esc(item.epubUrl)}" target="_blank" rel="noopener" data-fl-get-book="${idx}">Get Book</a>
              <button type="button" class="btn btn-secondary btn-sm" data-fl-send-ereader="${idx}">📲 Send to eReader</button>
              <a class="btn btn-secondary btn-sm" href="https://www.gutenberg.org/ebooks/${esc(String(item.id).replace('pg-', ''))}" target="_blank" rel="noopener">Read Online</a>
            </div>
          </div>
        </article>
      `;
    }
    if (activeTab === 'comics') {
      return `
        <article class="media-card">
          <div class="cover-box" style="background:linear-gradient(135deg,var(--comics),#1f2937)">
            <span>${esc(initialsOf(item.title))}</span>
            ${item.coverUrl ? `<img src="${esc(item.coverUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
          </div>
          <div class="card-body">
            <h3 class="card-title">${esc(item.title)}</h3>
            <div class="card-author">${esc(item.creator)}${item.year ? ` (${esc(item.year)})` : ''}</div>
            <div class="card-meta">${esc(item.genre)} · ${esc(item.format?.toUpperCase())} · ${formatBytes(item.sizeBytes)} · ${esc(item.licenseLabel)}</div>
            <p class="card-desc">${esc(item.description)}</p>
            <div class="card-actions">
              <a class="btn btn-primary btn-sm" href="${esc(item.downloadUrl)}" target="_blank" rel="noopener">Get Comic</a>
            </div>
          </div>
        </article>
      `;
    }
    if (activeTab === 'audiobooks') {
      return `
        <article class="media-card">
          <div class="cover-box" style="background:linear-gradient(135deg,var(--audio),#1f2937)">
            <span>${esc(initialsOf(item.title))}</span>
          </div>
          <div class="card-body">
            <h3 class="card-title">${esc(item.title)}</h3>
            <div class="card-author">${esc(item.author)}</div>
            <div class="card-meta">${esc(item.genre)} · ${esc(item.durationLabel)}${item.sectionsCount ? ` · ${item.sectionsCount} chapters` : ''}</div>
            <p class="card-desc">${esc(item.description)}</p>
            <div class="card-actions">
              <button type="button" class="btn btn-primary btn-sm" data-play-ab="${idx}">▶ Listen</button>
            </div>
          </div>
        </article>
      `;
    }
    if (activeTab === 'music') {
      return `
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
              <button type="button" class="btn btn-primary btn-sm" data-fl-music-play="${idx}">▶ Play</button>
              <button type="button" class="btn btn-secondary btn-sm" data-fl-music-save="${idx}">+ Save to Music</button>
            </div>
          </div>
        </article>
      `;
    }
    return `
      <article class="media-card">
        <div class="cover-box" style="background:linear-gradient(135deg,var(--video),#1f2937)">
          <span>🎬</span>
          ${item.posterUrl ? `<img src="${esc(item.posterUrl)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.remove()" />` : ''}
        </div>
        <div class="card-body">
          <h3 class="card-title">${esc(item.title)}</h3>
          <div class="card-author">${esc(item.director)} (${esc(item.year)})</div>
          <div class="card-meta">${esc(item.genre)} · Public Domain</div>
          <p class="card-desc">${esc(item.description)}</p>
          <div class="card-actions">
            <button type="button" class="btn btn-primary btn-sm" data-fl-video="${idx}">▶ Watch Classic</button>
          </div>
        </div>
      </article>
    `;
  }

  function openAudiobookChapters(book) {
    if (!book?.id) return;
    audiobookDetailCache.set(String(book.id), book);
    window.location.hash = `#/audiobook-chapters?id=${encodeURIComponent(book.id)}`;
  }

  paint();
}

export function renderAudiobookChaptersView(root, params) {
  const id = params?.get('id') || '';
  const book = audiobookDetailCache.get(id) || CATALOGS.freeAudiobooks.find((b) => String(b.id) === id);
  const titleEl = document.getElementById('tb-title');
  if (titleEl) titleEl.textContent = book?.title || 'Audiobook Chapters';

  if (!book) {
    root.innerHTML = '<div class="loading-shell">Audiobook not found. Go back to Free Library to pick a title.</div>';
    return;
  }

  let chapters = null;
  let loadError = '';

  function paint() {
    root.innerHTML = `
      <div class="detail-page">
        <section class="media-card detail-hero-card">
          <div class="cover-box" style="width:76px;height:106px;background:linear-gradient(135deg,var(--audio),#1f2937)">
            <span>${esc(initialsOf(book.title))}</span>
          </div>
          <div class="card-body">
            <h2 class="card-title" style="font-size:19px;-webkit-line-clamp:3">${esc(book.title)}</h2>
            <div class="card-author">${esc(book.author)}</div>
            <div class="card-meta">${esc(book.genre)} · ${esc(book.durationLabel || 'Public Domain')}${chapters ? ` · ${chapters.length} chapters` : ''}</div>
            <p class="card-desc" style="-webkit-line-clamp:4">${esc(book.description)}</p>
          </div>
        </section>

        ${chapters ? `
          <div class="cards-stack" style="margin-top:12px">
            ${chapters.map((ch, i) => `
              <div class="settings-row">
                <div>
                  <div class="settings-row-title">${esc(ch.title)}</div>
                  ${ch.duration ? `<div class="settings-row-sub">${esc(ch.duration)}</div>` : ''}
                </div>
                <button type="button" class="btn btn-primary btn-sm" data-ch-idx="${i}">▶ Play</button>
              </div>
            `).join('')}
          </div>
        ` : loadError ? `
          <div class="loading-shell">Could not load LibriVox chapters (${esc(loadError)}).</div>
        ` : `
          <div class="loading-shell">Loading LibriVox chapters…</div>
        `}
      </div>
    `;

    if (chapters) {
      const queue = chapters.map((c) => ({
        title: `${book.title} — ${c.title}`,
        subtitle: book.author,
        src: c.audioUrl,
        isLive: false,
        route: `#/audiobook-chapters?id=${encodeURIComponent(book.id)}`,
      }));
      root.querySelectorAll('[data-ch-idx]').forEach((b) => {
        b.onclick = () => {
          const i = Number(b.getAttribute('data-ch-idx'));
          playTrack({ ...queue[i], queue, queueIndex: i });
          recordRewardEvent('reading_minute', { amount: 1, silent: true });
          toast(`Playing ${chapters[i].title}`);
        };
      });
    }
  }

  const mountHash = window.location.hash;
  paint();
  fetchRssXml(book.rssUrl)
    .then((xml) => {
      if (!root.isConnected || window.location.hash !== mountHash) return;
      const parsed = parseRssEpisodes(xml);
      if (!parsed.length) throw new Error('No chapters found.');
      chapters = parsed;
      paint();
    })
    .catch((err) => {
      if (!root.isConnected || window.location.hash !== mountHash) return;
      loadError = err.message || 'Feed unavailable';
      paint();
    });
}

export function renderFilmDetailView(root, params) {
  const id = params?.get('id') || '';
  const film = filmDetailCache.get(id) || CURATED_CLASSIC_FILMS.find((f) => f.id === id);
  const titleEl = document.getElementById('tb-title');
  if (titleEl) titleEl.textContent = film?.title || 'Classic Film';

  if (!film) {
    root.innerHTML = '<div class="loading-shell">Film not found. Go back to Free Library to browse classics.</div>';
    return;
  }

  root.innerHTML = `
    <div class="detail-page">
      <section class="media-card detail-hero-card" style="align-items:flex-start">
        <div class="cover-box" style="width:104px;height:146px;flex:0 0 104px;background:linear-gradient(135deg,var(--video),#1f2937)">
          <span>🎬</span>
          ${film.posterUrl ? `<img src="${esc(film.posterUrl)}" alt="" referrerpolicy="no-referrer" onerror="this.remove()" />` : ''}
        </div>
        <div class="card-body">
          <h2 class="card-title" style="font-size:21px;-webkit-line-clamp:3">${esc(film.title)} (${esc(film.year)})</h2>
          <div class="card-author">${esc(film.director)} · ${esc(film.genre)}</div>
          <div class="card-meta">Public Domain · Internet Archive</div>
          <p class="card-desc" style="-webkit-line-clamp:6;margin-top:8px">${esc(film.description)}</p>
          <div class="card-actions" style="margin-top:12px">
            <a class="btn btn-primary btn-sm" href="${esc(film.watchUrl)}" target="_blank" rel="noopener" id="fl-film-watch">▶ Watch Free on Archive.org ›</a>
            <button type="button" class="btn btn-secondary btn-sm" id="fl-film-log">✓ Log Watch (+20 XP)</button>
          </div>
        </div>
      </section>
    </div>
  `;

  root.querySelector('#fl-film-watch')?.addEventListener('click', () => {
    recordRewardEvent('reading_minute', { amount: 2, silent: true });
  });
  root.querySelector('#fl-film-log')?.addEventListener('click', () => {
    recordRewardEvent('journal_rate', { xpOverride: 20 });
    toast(`Logged “${film.title}”!`);
  });
}
