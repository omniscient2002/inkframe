import { subscribe, updateState } from '../state.js?v=3';
// Podcasts (105), Spotify-style Live Radio (81 incl. 24 India), and Essential Daily Reading (68).
import { CATALOGS } from '../../data/catalogs.js';
import { closeModal, esc, initialsOf, openModal, toast } from '../config.js';
import { fetchRssXml, parseRssArticles, parseRssEpisodes } from '../services/api.js?v=3';
import { isStationSaved, savedStations, searchStationDirectory, toggleSavedStation } from '../services/radioStations.js';
import { getPlaybackSnapshot, playTrack, togglePlayPause } from '../services/audioPlayer.js?v=3';

let podCat = 'All';
let podQuery = '';
let podLimit = 30;

export function renderPodcastsView(root) {
  const cats = ['All', ...new Set(CATALOGS.podcasts.map((p) => p.category).filter(Boolean))];

  function filtered() {
    const q = podQuery.trim().toLowerCase();
    return CATALOGS.podcasts.filter((p) => {
      if (podCat !== 'All' && p.category !== podCat) return false;
      if (q && !`${p.title} ${p.author} ${p.description} ${p.category}`.toLowerCase().includes(q)) return false;
      return true;
    });
  }

  function paint() {
    const all = filtered();
    const shown = all.slice(0, podLimit);
    root.innerHTML = `
      <div class="search-row">
        <input class="input" id="pod-q" value="${esc(podQuery)}" placeholder="Search ${CATALOGS.podcasts.length} free podcasts…" />
      </div>
      <div class="chips-row">
        ${cats.map((c) => `<button type="button" class="chip ${podCat === c ? 'active' : ''}" data-pod-cat="${esc(c)}">${esc(c)}</button>`).join('')}
      </div>
      <div class="cards-stack">
        ${shown.map((p, i) => `
          <article class="media-card">
            <div class="cover-box square" style="background:linear-gradient(135deg,var(--audio),#1f2937)">
              <span>${esc(initialsOf(p.title))}</span>
              ${p.imageUrl ? `<img src="${esc(p.imageUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
            </div>
            <div class="card-body">
              <h3 class="card-title">${esc(p.title)}</h3>
              <div class="card-author">${esc(p.author)}</div>
              <div class="card-meta">${esc(p.category)}</div>
              <p class="card-desc">${esc(p.description)}</p>
              <div class="card-actions">
                <button type="button" class="btn btn-primary btn-sm" data-open-pod="${i}">Episodes ›</button>
              </div>
            </div>
          </article>
        `).join('')}
      </div>
      ${all.length > shown.length ? `<div style="text-align:center;margin-top:12px"><button type="button" class="btn btn-secondary" id="pod-more">Show more (${all.length - shown.length})</button></div>` : ''}
    `;

    root.querySelector('#pod-q')?.addEventListener('input', (e) => {
      podQuery = e.target.value; podLimit = 30; paint();
      const el = root.querySelector('#pod-q');
      if (el) { el.focus(); el.selectionStart = el.selectionEnd = el.value.length; }
    });
    root.querySelectorAll('[data-pod-cat]').forEach((b) => { b.onclick = () => { podCat = b.getAttribute('data-pod-cat'); podLimit = 30; paint(); }; });
    root.querySelector('#pod-more')?.addEventListener('click', () => { podLimit += 36; paint(); });
    root.querySelectorAll('[data-open-pod]').forEach((b) => { b.onclick = () => openPodcastEpisodes(shown[Number(b.getAttribute('data-open-pod'))]); });
  }

  async function openPodcastEpisodes(show) {
    openModal({
      title: show.title,
      bodyHtml: `<div class="loading-shell">Loading episodes…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(show.feedUrl);
          const eps = parseRssEpisodes(xml);
          if (!eps.length) throw new Error('No playable episodes found.');
          slot.innerHTML = `
            <p style="margin:0 0 10px;font-size:13px;color:var(--muted)">${esc(show.author)} · ${eps.length} episodes</p>
            <div class="cards-stack">
              ${eps.map((ep, idx) => `
                <div class="settings-row">
                  <div>
                    <div class="settings-row-title">${esc(ep.title)}</div>
                    <div class="settings-row-sub">${esc([ep.pubDate, ep.duration].filter(Boolean).join(' · '))}</div>
                  </div>
                  <button type="button" class="btn btn-primary btn-sm" data-ep-idx="${idx}">▶ Play</button>
                </div>
              `).join('')}
            </div>
          `;
          slot.querySelectorAll('[data-ep-idx]').forEach((btn) => {
            btn.onclick = () => {
              const ep = eps[Number(btn.getAttribute('data-ep-idx'))];
              playTrack({ title: ep.title, subtitle: show.title, src: ep.audioUrl, coverUrl: show.imageUrl, isLive: false, route: '#/podcasts' });
              toast(`Playing ${ep.title}`);
            };
          });
        } catch (err) {
          slot.innerHTML = `<div class="loading-shell">Could not load feed (${esc(err.message)}).</div>`;
        }
      },
    });
  }
  paint();
}

// === SPOTIFY-STYLE LIVE RADIO (matches RadioLibraryActivity) ===
let radioGenre = 'All';
let radioTab = 'Discover';
let radioQuery = '';
let directorySearch;
let directoryResults = [];
let directoryStatus = '';
const radioQuickSearches = ['India', 'Bollywood', 'Classical', 'Lo-Fi', 'Jazz', 'News'];
let unsubscribeRadio;

export function renderRadioView(root) {
  unsubscribeRadio?.();
  const curated = CATALOGS.radios;
  const genres = ['All', ...new Set(curated.map((station) => station.genre).filter(Boolean))];


  function play(station) {
    if (getPlaybackSnapshot().track?.radioStation?.streamUrl === station.streamUrl) {
      togglePlayPause();
      return;
    }
    playTrack({ radioStation: station, title: station.name, subtitle: [station.genre, station.country].filter(Boolean).join(' · '),
      src: station.streamUrl, coverUrl: station.imageUrl, isLive: true, route: '#/radio' });
    toast('Tuning into ' + station.name + '…');
  }

  function savedLabel() {
    const count = savedStations().length;
    return count ? 'Saved (' + count + ')' : 'Saved';
  }

  function addStation() {
    openModal({
      title: 'Add station',
      bodyHtml: '<form id="radio-add-form"><label>Station name<input class="input" name="name" required></label><label>Stream URL<input class="input" name="url" type="url" placeholder="https://" required></label><button class="btn btn-primary">Save station</button></form>',
      onMount(slot) {
        const form = slot.querySelector('form');
        form.elements.url.oninput = () => form.elements.url.setCustomValidity('');
        form.onsubmit = (event) => {
          event.preventDefault();
          const name = form.elements.name.value.trim();
          const streamUrl = form.elements.url.value.trim();
          if (!/^https?:\/\//i.test(streamUrl)) {
            form.elements.url.setCustomValidity('Use an HTTP or HTTPS stream URL.');
            form.elements.url.reportValidity();
            return;
          }
          if (!name) return;
          if (!isStationSaved({ streamUrl })) {
            updateState((state) => { state.savedRadioStations = [...savedStations(), { name, streamUrl, genre: 'Custom' }]; });
          }
          closeModal();
          radioTab = 'Saved';
          paint();
        };
      },
    });
  }

  const art = (station) => '<div class="radio-station-art"><span>' + esc(initialsOf(station.name)) + '</span>' +
    (station.imageUrl ? '<img src="' + esc(station.imageUrl) + '" alt="" loading="lazy" onerror="this.remove()">' : '') + '</div>';

  function paintStations() {
    const target = root.querySelector('#radio-stations');
    const saved = savedStations();
    const visible = [];
    const playButton = (station, classes, content) => {
      const index = visible.push(station) - 1;
      return '<button type="button" class="' + classes + '" data-radio-play="' + index + '">' + content + '</button>';
    };
    const carousel = (title, subtitle, stations) => '<section class="radio-carousel"><h2>' + title + '</h2><p>' + subtitle + '</p><div>' +
      stations.map((station) => playButton(station, 'radio-spotlight', art(station) + '<strong>' + esc(station.name) + '</strong><span>' + esc(station.tagline || station.genre) + '</span>')).join('') + '</div></section>';
    const q = radioQuery.trim().toLowerCase();
    const localMatches = [...curated, ...saved.filter((station) => !curated.some((item) => item.streamUrl === station.streamUrl))]
      .filter((station) => q && [station.name, station.genre, station.country, station.tagline].join(' ').toLowerCase().includes(q));
    const searchMatches = [...localMatches, ...directoryResults.filter((station) => !localMatches.some((item) => item.streamUrl === station.streamUrl))];
    const list = radioTab === 'Saved' ? saved : radioTab === 'Search'
      ? searchMatches
      : curated.filter((station) => radioGenre === 'All' || radioGenre === station.genre);
    const title = radioTab === 'Discover' ? (radioGenre === 'All' ? 'All Stations' : radioGenre) : radioTab === 'Saved' ? 'Saved Stations' : 'Results';
    const featured = ['cur-groove','in-malayali','cur-rp-main','cur-swiss-jazz','cur-nightride','cur-swiss-cls','cur-bbc-ws']
      .map((id) => curated.find((station) => station.id === id)).filter(Boolean);

    target.innerHTML = (radioTab === 'Discover' && radioGenre === 'All'
      ? carousel('Stations for your vibe', 'Handpicked ad-free live mixes', featured) +
        carousel('Live from India', 'Hindi classics, Tamil, Malayalam & Desi beats', curated.filter((station) => station.genre === 'India')) : '') +
      (radioTab === 'Search' ? '<p role="status">' + esc(directoryStatus) + '</p>' : '') +
      '<h2>' + esc(title) + ' (' + list.length + ')</h2>' +
      (list.length ? list.map((station) => {
        const row = playButton(station, 'radio-station-play', art(station) + '<span class="radio-station-copy"><strong>' + esc(station.name) +
          '</strong><span>' + esc(station.tagline || station.genre || '') + '</span><small>' + esc([station.genre, station.country, station.signal].filter(Boolean).join(' · ')) + '</small></span>');
        const isSaved = saved.some((item) => item.streamUrl === station.streamUrl);
        return '<div class="radio-station-row">' + row + '<button type="button" class="radio-station-save" aria-label="' + (isSaved ? 'Remove ' : 'Save ') +
          esc(station.name) + '" aria-pressed="' + isSaved + '" data-radio-save="' + (visible.length - 1) + '">' + (isSaved ? '★' : '☆') + '</button></div>';
      }).join('') : '<p>' + (radioTab === 'Saved' ? 'No saved stations yet.' : 'No matching stations.') + '</p>');
    target.querySelectorAll('[data-radio-play]').forEach((button) => { button.onclick = () => play(visible[button.dataset.radioPlay]); });
    target.querySelectorAll('[data-radio-save]').forEach((button) => { button.onclick = () => toggleSavedStation(visible[button.dataset.radioSave]); });
  }

  async function runDirectorySearch(value) {
    const query = value.trim();
    if (!query) return;
    directorySearch?.abort();
    const controller = new AbortController();
    directorySearch = controller;
    const timeout = setTimeout(() => controller.abort(), 12000);
    radioQuery = query;
    directoryResults = [];
    directoryStatus = 'Searching worldwide…';
    const refresh = () => {
      if (radioTab === 'Search' && root.querySelector('#rad-q')) {
        root.querySelector('#rad-q').value = radioQuery;
        paintStations();
      }
    };
    refresh();
    try {
      const results = await searchStationDirectory(query, controller.signal);
      if (directorySearch !== controller) return;
      directoryResults = results;
      directoryStatus = results.length ? '' : 'No worldwide stations found.';
    } catch {
      if (directorySearch !== controller) return;
      directoryStatus = 'The worldwide station directory could not be reached.';
    } finally {
      clearTimeout(timeout);
    }
    refresh();
  }

  function paint() {
    root.innerHTML = '<section class="radio-library"><div class="radio-tabs">' +
      ['Discover', 'Saved', 'Search'].map((tab) => '<button class="btn ' + (tab === radioTab ? 'btn-primary' : 'btn-secondary') +
        '" type="button" data-radio-tab="' + tab + '" aria-pressed="' + (tab === radioTab) + '">' + (tab === 'Saved' ? savedLabel() : tab) + '</button>').join('') +
      '<button class="btn btn-primary" type="button" id="radio-add">+ Add</button></div>' +
      (radioTab === 'Discover' ? '<div class="chips-row">' + genres.map((genre) => '<button class="chip ' + (genre === radioGenre ? 'active' : '') +
        '" type="button" data-radio-genre="' + esc(genre) + '">' + esc(genre) + '</button>').join('') + '</div>' : '') +
      (radioTab === 'Search' ? '<form class="radio-search" id="radio-search"><input class="input" id="rad-q" type="search" aria-label="Search stations worldwide" placeholder="Search stations worldwide" value="' + esc(radioQuery) + '"><button class="btn btn-primary">Search</button></form>' +
        '<div class="chips-row">' + radioQuickSearches.map((term) => '<button class="chip" type="button" data-radio-quick="' + term + '">' + term + '</button>').join('') + '</div>' : '') +
      '<div id="radio-stations"></div></section>';
    root.querySelector('#radio-add').onclick = addStation;
    root.querySelectorAll('[data-radio-tab]').forEach((button) => { button.onclick = () => { radioTab = button.dataset.radioTab; paint(); }; });
    root.querySelectorAll('[data-radio-genre]').forEach((button) => { button.onclick = () => { radioGenre = button.dataset.radioGenre; paint(); }; });
    root.querySelector('#rad-q')?.addEventListener('input', (event) => {
      directorySearch?.abort();
      directorySearch = null;
      directoryResults = [];
      directoryStatus = '';
      radioQuery = event.target.value;
      paintStations();
    });
    root.querySelector('#radio-search')?.addEventListener('submit', (event) => {
      event.preventDefault();
      runDirectorySearch(root.querySelector('#rad-q').value);
    });
    root.querySelectorAll('[data-radio-quick]').forEach((button) => {
      button.onclick = () => runDirectorySearch(button.dataset.radioQuick);
    });
    paintStations();
  }
  paint();
  let saved = savedStations();
  unsubscribeRadio = subscribe((state) => {
    if (!root.querySelector('.radio-library')) {
      unsubscribeRadio();
      unsubscribeRadio = null;
      return;
    }
    if (saved === state.savedRadioStations) return;
    saved = state.savedRadioStations;
    root.querySelector('[data-radio-tab="Saved"]').textContent = savedLabel();
    paintStations();
  });
}

// === ESSENTIAL DAILY READING FEEDS ===
let feedPillar = 'all';

export function renderFeedsView(root) {
  const pillars = ['all', 'science', 'ideas', 'technology', 'world'];

  function paint() {
    const list = feedPillar === 'all' ? CATALOGS.feeds : CATALOGS.feeds.filter((f) => f.pillar === feedPillar);
    root.innerHTML = `
      <div class="chips-row">
        ${pillars.map((p) => `<button type="button" class="chip ${feedPillar === p ? 'active' : ''}" data-fd-p="${p}">${p === 'all' ? `All (${CATALOGS.feeds.length})` : p[0].toUpperCase() + p.slice(1)}</button>`).join('')}
      </div>
      <div class="cards-stack">
        ${list.map((f, idx) => `
          <article class="media-card">
            <div class="cover-box square" style="background:linear-gradient(135deg,var(--feeds),#1f2937)">
              <span>${esc(initialsOf(f.title))}</span>
            </div>
            <div class="card-body">
              <h3 class="card-title">${esc(f.title)}</h3>
              <div class="card-author">${esc(f.pillar.toUpperCase())}</div>
              <p class="card-desc">${esc(f.licenseNote || f.siteUrl)}</p>
              <div class="card-actions">
                <button type="button" class="btn btn-primary btn-sm" data-open-feed="${idx}">Read Latest ›</button>
                <a class="btn btn-secondary btn-sm" href="${esc(f.siteUrl)}" target="_blank" rel="noopener">Site</a>
              </div>
            </div>
          </article>
        `).join('')}
      </div>
    `;
    root.querySelectorAll('[data-fd-p]').forEach((b) => { b.onclick = () => { feedPillar = b.getAttribute('data-fd-p'); paint(); }; });
    root.querySelectorAll('[data-open-feed]').forEach((b) => { b.onclick = () => openFeedArticles(list[Number(b.getAttribute('data-open-feed'))]); });
  }

  async function openFeedArticles(feed) {
    openModal({
      title: feed.title,
      wide: true,
      bodyHtml: `<div class="loading-shell">Fetching latest articles…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(feed.feedUrl);
          const articles = parseRssArticles(xml, feed.title);
          if (!articles.length) throw new Error('No articles parsed.');
          slot.innerHTML = `
            <div class="cards-stack">
              ${articles.map((a) => `
                <article class="post-card" style="margin:0">
                  <div class="card-meta">${esc(a.pubDate || feed.title)}</div>
                  <h4 class="post-title" style="font-size:17px">${esc(a.title)}</h4>
                  ${a.summary ? `<p class="post-text" style="font-size:13px;color:var(--muted)">${esc(a.summary)}</p>` : ''}
                  ${a.link ? `<a class="btn btn-primary btn-sm" href="${esc(a.link)}" target="_blank" rel="noopener">Read Full Article ›</a>` : ''}
                </article>
              `).join('')}
            </div>
          `;
        } catch (err) {
          slot.innerHTML = `<div class="loading-shell"><p>Could not fetch feed (${esc(err.message)}).</p><a class="btn btn-primary btn-sm" href="${esc(feed.siteUrl)}" target="_blank" rel="noopener">Open ${esc(feed.title)} ›</a></div>`;
        }
      },
    });
  }
  paint();
}
