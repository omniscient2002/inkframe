// InkFrame Cinema: Local Videos/Series + Curated & Live Public-Domain Classic Cinema (Internet Archive).
import { esc, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { searchFreeMoviesLive } from '../services/api.js?v=3';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { localShelfFiles, registerLocalFile } from '../state.js?v=3';
import { openCinemaPlayer, showVideoPoster, videoDescription, videoStatus, videoTitle } from '../services/videoCinema.js';

const FILTERS = ['All', 'Watching', 'Series', 'Watched', 'Classic Cinema'];
let selected = 'All';
let classicResults = null;
let classicSearching = false;

const CLASSIC_FILMS = [
  { id: 'ia-film-night_of_the_living_dead', identifier: 'night_of_the_living_dead', title: 'Night of the Living Dead', director: 'George A. Romero', year: '1968', genre: 'Horror Classic', description: 'Landmark independent horror masterpiece that redefined modern cinema.', posterUrl: 'https://archive.org/services/img/night_of_the_living_dead', watchUrl: 'https://archive.org/details/night_of_the_living_dead' },
  { id: 'ia-film-Charade_1963', identifier: 'Charade_1963', title: 'Charade', director: 'Stanley Donen', year: '1963', genre: 'Mystery / Thriller', description: 'Audrey Hepburn and Cary Grant in a sharp Parisian Hitchcockian thriller.', posterUrl: 'https://archive.org/services/img/Charade_1963', watchUrl: 'https://archive.org/details/Charade_1963' },
  { id: 'ia-film-his_girl_friday', identifier: 'his_girl_friday', title: 'His Girl Friday', director: 'Howard Hawks', year: '1940', genre: 'Screwball Comedy', description: 'Rapid-fire newsroom comedy starring Cary Grant and Rosalind Russell.', posterUrl: 'https://archive.org/services/img/his_girl_friday', watchUrl: 'https://archive.org/details/his_girl_friday' },
  { id: 'ia-film-TheGeneral_201507', identifier: 'TheGeneral_201507', title: 'The General', director: 'Buster Keaton', year: '1926', genre: 'Silent Adventure', description: 'Buster Keaton’s breathtaking locomotive stunt epic.', posterUrl: 'https://archive.org/services/img/TheGeneral_201507', watchUrl: 'https://archive.org/details/TheGeneral_201507' },
  { id: 'ia-film-Nosferatu_1922', identifier: 'Nosferatu_1922', title: 'Nosferatu', director: 'F. W. Murnau', year: '1922', genre: 'German Expressionism', description: 'Iconic atmospheric silent vampire classic.', posterUrl: 'https://archive.org/services/img/Nosferatu_1922', watchUrl: 'https://archive.org/details/Nosferatu_1922' },
  { id: 'ia-film-HouseOnHauntedHill1959', identifier: 'HouseOnHauntedHill1959', title: 'House on Haunted Hill', director: 'William Castle', year: '1959', genre: 'Classic Horror', description: 'Vincent Price invites five strangers to survive one night in a haunted mansion.', posterUrl: 'https://archive.org/services/img/HouseOnHauntedHill1959', watchUrl: 'https://archive.org/details/HouseOnHauntedHill1959' },
  { id: 'ia-film-SherlockJr.1924', identifier: 'SherlockJr.1924', title: 'Sherlock Jr.', director: 'Buster Keaton', year: '1924', genre: 'Silent Comedy', description: 'A film projectionist steps straight inside the silver screen to solve a mystery.', posterUrl: 'https://archive.org/services/img/SherlockJr.1924', watchUrl: 'https://archive.org/details/SherlockJr.1924' },
  { id: 'ia-film-CarnivalOfSouls1962', identifier: 'CarnivalOfSouls1962', title: 'Carnival of Souls', director: 'Herk Harvey', year: '1962', genre: 'Psychological Classic', description: 'Haunting indie classic that inspired decades of surreal cinema.', posterUrl: 'https://archive.org/services/img/CarnivalOfSouls1962', watchUrl: 'https://archive.org/details/CarnivalOfSouls1962' },
];

function episode(title) {
  const match = /^(.+?)[ ._–-]+(?:S(\d{1,2})E(\d{1,3})|(\d{1,2})x(\d{1,3}))(?:\D|$)/i.exec(title);
  if (!match) return null;
  return { series: match[1].replace(/[._]+/g, ' '), season: Number(match[2] || match[4]), episode: Number(match[3] || match[5]) };
}

export function renderCinemaView(root) {
  let query = '';
  const poster = (entry, className = 'cinema-thumb') => `<span class="${className}" data-video-poster="${esc(entry.id)}">${iconSvg('video', 28)}</span>`;

  function openClassicFilm(film) {
    openModal({
      title: `${film.title} (${film.year})`,
      bodyHtml: `
        <div style="display:grid;gap:12px">
          <div style="display:flex;gap:12px;align-items:flex-start">
            <div class="cover-box" style="width:96px;height:132px;flex:0 0 96px;background:linear-gradient(135deg,var(--videos),#1f2937)">
              <span>🎬</span>
              <img src="${esc(film.posterUrl)}" alt="" referrerpolicy="no-referrer" onerror="this.remove()" />
            </div>
            <div style="min-width:0">
              <div style="font-size:13px;font-weight:700;color:var(--accent)">${esc(film.director)} · ${esc(film.genre)}</div>
              <p style="font-size:13.5px;color:var(--muted);margin:6px 0 0">${esc(film.description)}</p>
              <div style="font-size:12px;color:var(--muted);margin-top:6px">Public Domain · Internet Archive</div>
            </div>
          </div>
          <div style="display:flex;gap:8px;flex-wrap:wrap">
            <a class="btn btn-primary btn-sm" href="${esc(film.watchUrl)}" target="_blank" rel="noopener" id="cm-film-watch">▶ Watch Free on Archive.org ›</a>
            <button type="button" class="btn btn-secondary btn-sm" id="cm-film-log">✓ Log Watch (+20 XP)</button>
          </div>
        </div>
      `,
      onMount(slot, close) {
        slot.querySelector('#cm-film-watch')?.addEventListener('click', () => {
          recordRewardEvent('reading_minute', { amount: 2, silent: true });
        });
        slot.querySelector('#cm-film-log')?.addEventListener('click', () => {
          recordRewardEvent('journal_rate', { xpOverride: 20 });
          toast(`Logged “${film.title}”!`);
          close();
        });
      },
    });
  }

  function paint() {
    const items = [...localShelfFiles.videos].sort((a, b) =>
      (videoStatus(b).openedAt || b.importedAt) - (videoStatus(a).openedAt || a.importedAt));
    const byId = new Map(items.map((entry) => [entry.id, entry]));
    const featured = items.find((item) => !videoStatus(item).watched && videoStatus(item).seconds > 0) || items[0];
    const matches = items.filter((entry) => videoTitle(entry).toLowerCase().includes(query.toLowerCase()));
    const filtered = matches.filter((entry) => {
      const state = videoStatus(entry);
      if (selected === 'Watching') return !state.watched && state.seconds > 0;
      if (selected === 'Watched') return Boolean(state.watched);
      if (selected === 'Series') return Boolean(episode(videoTitle(entry)));
      return true;
    });
    const groups = new Map();
    if (selected === 'Series') {
      for (const entry of filtered) {
        const info = episode(videoTitle(entry));
        const key = info.series.toLowerCase();
        if (!groups.has(key)) groups.set(key, { name: info.series, entries: [] });
        groups.get(key).entries.push({ entry, ...info });
      }
    }
    const shownClassics = classicResults || CLASSIC_FILMS;
    const row = (entry) => `<button class="cinema-row" type="button" data-video-open="${esc(entry.id)}">${poster(entry)}<span><strong>${esc(videoTitle(entry))}</strong><small>${esc(entry.ext.toUpperCase())} · ${esc(videoDescription(entry))}</small></span></button>`;

    const classicsGrid = (list) => `
      <div class="cards-stack">
        ${list.map((film, idx) => `
          <article class="media-card">
            <div class="cover-box" style="background:linear-gradient(135deg,var(--videos),#1f2937)">
              <span>🎬</span>
              ${film.posterUrl ? `<img src="${esc(film.posterUrl)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.remove()" />` : ''}
            </div>
            <div class="card-body">
              <h3 class="card-title">${esc(film.title)}</h3>
              <div class="card-author">${esc(film.director)} (${esc(film.year)})</div>
              <div class="card-meta">${esc(film.genre)} · Public Domain</div>
              <p class="card-desc">${esc(film.description)}</p>
              <div class="card-actions">
                <button type="button" class="btn btn-primary btn-sm" data-classic-idx="${idx}">▶ Watch Classic</button>
              </div>
            </div>
          </article>
        `).join('')}
      </div>
    `;

    root.innerHTML = `<div class="cinema-library">
      <header class="cinema-header"><a href="#/home" class="ink-icon-btn surface" aria-label="Back to library">${iconSvg('back', 22)}</a>
        <h1>InkFrame Cinema</h1><button type="button" class="btn btn-primary" id="cinema-import">+ Add Video</button>
        <input id="cinema-files" type="file" multiple accept=".mp4,.webm,.mkv,.mov,.avi" hidden /></header>
      ${featured && selected !== 'Classic Cinema' ? `<section class="cinema-hero">${poster(featured, 'cinema-hero-image')}
        <div class="cinema-hero-copy"><small>Continue watching</small><h2>${esc(videoTitle(featured))}</h2><p>${esc(videoDescription(featured))}</p>
        <button class="btn btn-primary" type="button" data-video-open="${esc(featured.id)}">▶ ${videoStatus(featured).seconds > 0 && !videoStatus(featured).watched ? 'Resume' : 'Play Now'}</button></div>
      </section>` : ''}
      <form class="cinema-search">
        <input type="search" name="query" aria-label="Search Cinema" placeholder="${selected === 'Classic Cinema' ? 'Search thousands of public-domain films…' : 'Search movies & series'}" value="${esc(query)}"/>
        <button class="btn btn-secondary">${classicSearching ? 'Searching…' : 'Search'}</button>
        ${selected === 'Classic Cinema' && classicResults ? '<button type="button" class="btn btn-secondary" id="cinema-clear-classic">Clear</button>' : ''}
      </form>
      <div class="cinema-filters" role="group" aria-label="Filter videos">${FILTERS.map((filter) => `<button type="button" class="btn btn-secondary" data-cinema-filter="${filter}" aria-pressed="${filter === selected}">${filter}</button>`).join('')}</div>
      ${selected === 'Classic Cinema' ? `
        <h2 class="cinema-list-heading">Public-Domain Classic Cinema (${shownClassics.length})</h2>
        ${shownClassics.length ? classicsGrid(shownClassics) : '<p class="cinema-empty">No matching public-domain films found.</p>'}
      ` : `
        <h2 class="cinema-list-heading">${selected === 'Series' ? 'Series' : 'My Videos'}</h2>
        ${selected === 'Series' ? [...groups.values()].map((group) => `<details class="cinema-group"><summary>${esc(group.name)} · ${group.entries.length} episodes</summary>
          ${group.entries.sort((a, b) => a.season - b.season || a.episode - b.episode).map(({ entry }) => row(entry)).join('')}</details>`).join('') : filtered.map(row).join('')}
        ${!filtered.length ? `
          <p class="cinema-empty">${items.length ? 'No videos match this view.' : 'Your local video shelf is empty — import MP4/MKV files or watch free Classic Cinema below!'}</p>
          ${!items.length ? `<h2 class="cinema-list-heading" style="margin-top:14px">Featured Free Classic Cinema</h2>${classicsGrid(CLASSIC_FILMS.slice(0, 4))}` : ''}
        ` : ''}
      `}
    </div>`;

    const screen = root.querySelector('.cinema-library');
    const input = screen.querySelector('#cinema-files');
    screen.querySelector('#cinema-import').onclick = () => input.click();
    input.onchange = async () => {
      const results = await Promise.allSettled([...input.files].map((file) => registerLocalFile(file, 'videos')));
      if (results.some(({ status }) => status === 'rejected')) toast('Some videos could not be saved.');
      if (screen.isConnected) paint();
    };
    screen.querySelector('#cinema-clear-classic')?.addEventListener('click', () => {
      query = ''; classicResults = null; paint();
    });
    const search = screen.querySelector('form');
    search.onsubmit = async (event) => {
      event.preventDefault();
      query = search.elements.query.value.trim();
      if (selected === 'Classic Cinema') {
        if (query.length < 2) { classicResults = null; paint(); return; }
        classicSearching = true;
        paint();
        try {
          const local = CLASSIC_FILMS.filter((f) => `${f.title} ${f.director} ${f.genre}`.toLowerCase().includes(query.toLowerCase()));
          const remote = await searchFreeMoviesLive(query);
          const seen = new Set(local.map((x) => x.identifier));
          classicResults = [...local, ...remote.filter((r) => !seen.has(r.identifier))];
        } catch {
          toast('Could not reach Internet Archive film catalog.');
        } finally {
          classicSearching = false;
          paint();
        }
        return;
      }
      paint();
    };
    screen.querySelectorAll('[data-cinema-filter]').forEach((button) => {
      button.onclick = () => {
        selected = button.dataset.cinemaFilter;
        paint();
        root.querySelector('[data-cinema-filter="' + selected + '"]')?.focus();
      };
    });
    screen.querySelectorAll('[data-video-open]').forEach((button) => {
      button.onclick = () => openCinemaPlayer(byId.get(button.dataset.videoOpen), { onClose: () => { if (screen.isConnected) paint(); } });
    });
    const activeClassicPool = selected === 'Classic Cinema' ? shownClassics : CLASSIC_FILMS.slice(0, 4);
    screen.querySelectorAll('[data-classic-idx]').forEach((button) => {
      button.onclick = () => openClassicFilm(activeClassicPool[Number(button.dataset.classicIdx)]);
    });
    const observer = new IntersectionObserver((records) => {
      for (const record of records) {
        if (!record.isIntersecting) continue;
        observer.unobserve(record.target);
        const item = byId.get(record.target.dataset.videoPoster);
        if (item) showVideoPoster(item, record.target);
      }
    }, { rootMargin: '120px' });
    screen.querySelectorAll('[data-video-poster]').forEach((element) => observer.observe(element));
  }
  paint();
}
