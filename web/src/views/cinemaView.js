// Unified Videos Library View — Consistent topbar "+ Add", "My Library | Free Library" tabs & local cinema player.
import { esc, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { setTopbarAddAction } from '../services/navigation.js';
import { localShelfFiles, registerLocalFile } from '../state.js?v=26';
import { openCinemaPlayer, showVideoPoster, videoDescription, videoStatus, videoTitle } from '../services/videoCinema.js';

const FILTERS = ['All', 'Watching', 'Series', 'Watched'];
let selected = 'All';

function episode(title) {
  const match = /^(.+?)[ ._–-]+(?:S(\d{1,2})E(\d{1,3})|(\d{1,2})x(\d{1,3}))(?:\D|$)/i.exec(title);
  if (!match) return null;
  return { series: match[1].replace(/[._]+/g, ' '), season: Number(match[2] || match[4]), episode: Number(match[3] || match[5]) };
}

export function renderCinemaView(root) {
  let query = '';
  const poster = (entry, className = 'cinema-thumb') => `<span class="${className}" data-video-poster="${esc(entry.id)}">${iconSvg('video', 28)}</span>`;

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
    const row = (entry) => `<button class="cinema-row" type="button" data-video-open="${esc(entry.id)}">${poster(entry)}<span><strong>${esc(videoTitle(entry))}</strong><small>${esc(entry.ext.toUpperCase())} · ${esc(videoDescription(entry))}</small></span></button>`;

    root.innerHTML = `<div class="cinema-library">
      <div class="tabs-row shelf-mode-tabs">
        <button type="button" class="tab-btn active" aria-current="page">My Library</button>
        <a class="tab-btn" href="#/free-library?tab=videos">Free Library</a>
      </div>
      <input id="cinema-files" type="file" multiple accept=".mp4,.webm,.mkv,.mov,.avi" hidden />
      ${featured ? `<section class="cinema-hero">${poster(featured, 'cinema-hero-image')}
        <div class="cinema-hero-copy"><small>Continue watching</small><h2>${esc(videoTitle(featured))}</h2><p>${esc(videoDescription(featured))}</p>
        <button class="btn btn-primary" type="button" data-video-open="${esc(featured.id)}">▶ ${videoStatus(featured).seconds > 0 && !videoStatus(featured).watched ? 'Resume' : 'Play Now'}</button></div>
      </section>` : ''}
      <form class="cinema-search">
        <input type="search" name="query" aria-label="Search videos" placeholder="Search your videos &amp; series" value="${esc(query)}"/>
        <button class="btn btn-secondary">Search</button>
      </form>
      <div class="cinema-filters" role="group" aria-label="Filter videos">${FILTERS.map((filter) => `<button type="button" class="btn btn-secondary" data-cinema-filter="${filter}" aria-pressed="${filter === selected}">${filter}</button>`).join('')}</div>
      <h2 class="cinema-list-heading">${selected === 'Series' ? 'Series' : 'My Videos'}</h2>
      ${selected === 'Series'
        ? [...groups.values()].map((group) => `<details class="cinema-group"><summary>${esc(group.name)} · ${group.entries.length} episodes</summary>
            ${group.entries.sort((a, b) => a.season - b.season || a.episode - b.episode).map(({ entry }) => row(entry)).join('')}</details>`).join('')
        : filtered.map(row).join('')}
      ${!filtered.length ? (items.length
        ? '<p class="cinema-empty">No videos match this filter.</p>'
        : `<div class="reading-empty drop-zone">
            ${iconSvg('video', 38)}
            <p>No videos on this device.</p>
            <div class="empty-actions-row">
              <button type="button" class="btn btn-primary" id="cinema-empty-add">+ Add Videos</button>
              <a class="btn btn-secondary" href="#/free-library?tab=videos">Free Library</a>
            </div>
          </div>`) : ''}
    </div>`;

    const screen = root.querySelector('.cinema-library');
    const input = screen.querySelector('#cinema-files');
    setTopbarAddAction(() => input?.click());
    screen.querySelector('#cinema-empty-add')?.addEventListener('click', () => input?.click());
    input.onchange = async () => {
      const results = await Promise.allSettled([...input.files].map((file) => registerLocalFile(file, 'videos')));
      if (results.some(({ status }) => status === 'rejected')) toast('Some videos could not be saved.');
      if (screen.isConnected) paint();
    };
    const search = screen.querySelector('form');
    search.onsubmit = (event) => {
      event.preventDefault();
      query = search.elements.query.value.trim();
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
