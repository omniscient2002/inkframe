import { getState, subscribe, updateState } from '../state.js?v=26';
// Podcasts (105 curated + live worldwide search, Following, Saved Episodes, History, Custom RSS) & Spotify-style Live Radio.
import { CATALOGS } from '../../data/catalogs.js';
import { closeModal, esc, initialsOf, openModal, toast } from '../config.js';
import { fetchRssXml, parseRssEpisodes, searchPodcastsLive } from '../services/api.js?v=26';
import { isStationSaved, savedStations, searchStationDirectory, toggleSavedStation } from '../services/radioStations.js';
import { getPlaybackSnapshot, playTrack, togglePlayPause } from '../services/audioPlayer.js?v=3';
import { setTopbarAddAction } from '../services/navigation.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';

const podcastShowCache = new Map();

function findPodcastByFeed(feedUrl) {
  if (!feedUrl) return null;
  if (podcastShowCache.has(feedUrl)) return podcastShowCache.get(feedUrl);
  const fromFollowed = (getState().followedPodcasts || []).find((p) => p.feedUrl === feedUrl);
  if (fromFollowed) return fromFollowed;
  return CATALOGS.podcasts.find((p) => p.feedUrl === feedUrl) || null;
}

function followToggleHelper(show) {
  const list = getState().followedPodcasts || [];
  const exists = list.some((p) => p.feedUrl === show.feedUrl);
  updateState((s) => {
    const cur = s.followedPodcasts ??= [];
    if (exists) s.followedPodcasts = cur.filter((p) => p.feedUrl !== show.feedUrl);
    else cur.unshift({
      id: show.id || `pod-${Date.now()}`,
      title: show.title,
      author: show.author || 'Podcast',
      category: show.category || 'Podcasts',
      description: show.description || '',
      imageUrl: show.imageUrl || '',
      feedUrl: show.feedUrl,
    });
  });
  if (!exists) recordRewardEvent('bookmark', { xpOverride: 10 });
  toast(exists ? `Unfollowed ${show.title}` : `Following ${show.title}!`);
  return !exists;
}

function saveEpisodeHelper(ep, show) {
  const list = getState().savedEpisodes || [];
  const exists = list.some((e) => e.audioUrl === ep.audioUrl);
  updateState((s) => {
    const cur = s.savedEpisodes ??= [];
    if (exists) s.savedEpisodes = cur.filter((e) => e.audioUrl !== ep.audioUrl);
    else cur.unshift({
      title: ep.title,
      showTitle: show.title,
      audioUrl: ep.audioUrl,
      coverUrl: show.imageUrl || '',
      pubDate: ep.pubDate || '',
      duration: ep.duration || '',
      savedAt: new Date().toLocaleDateString(),
    });
  });
  if (!exists) recordRewardEvent('bookmark', { xpOverride: 10 });
  toast(exists ? 'Removed from Saved Episodes.' : 'Episode saved!');
  return !exists;
}

function logPodcastHistoryHelper(ep, showTitle, coverUrl) {
  updateState((s) => {
    const list = (s.podcastHistory ??= []).filter((h) => h.audioUrl !== ep.audioUrl);
    list.unshift({
      title: ep.title,
      showTitle,
      audioUrl: ep.audioUrl,
      coverUrl: coverUrl || '',
      duration: ep.duration || '',
      playedAt: new Date().toLocaleString(),
    });
    s.podcastHistory = list.slice(0, 60);
  });
  recordRewardEvent('reading_minute', { amount: 1, silent: true });
}

let podTab = 'Discover';
let podCat = 'All';
let podQuery = '';
let podLimit = 30;
let podLiveResults = null;
let podSearching = false;

export function renderPodcastsView(root) {
  const cats = ['All', ...new Set(CATALOGS.podcasts.map((p) => p.category).filter(Boolean))];

  function followedList() { return getState().followedPodcasts || []; }
  function savedEpList() { return getState().savedEpisodes || []; }
  function historyList() { return getState().podcastHistory || []; }
  function isFollowed(feedUrl) { return followedList().some((p) => p.feedUrl === feedUrl); }
  function isEpSaved(audioUrl) { return savedEpList().some((e) => e.audioUrl === audioUrl); }

  function toggleFollow(show) {
    followToggleHelper(show);
    paint();
  }

  function toggleSaveEpisode(ep, show) {
    saveEpisodeHelper(ep, show);
  }

  function logPodcastHistory(ep, showTitle, coverUrl) {
    logPodcastHistoryHelper(ep, showTitle, coverUrl);
  }

  function openAddPodcastRss() {
    openModal({
      title: 'Add Podcast RSS Feed',
      bodyHtml: `
        <form class="cm-form" id="pod-add-rss-form">
          <label>Podcast name (optional)<input name="title" maxlength="90" placeholder="Auto-detected from RSS if blank" /></label>
          <label>RSS feed URL<input name="feedUrl" type="url" required placeholder="https://feeds.example.com/podcast.xml" /></label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="pod-rss-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="pod-rss-save">Follow Feed</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#pod-rss-cancel').onclick = close;
        slot.querySelector('#pod-add-rss-form').onsubmit = async (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#pod-rss-save');
          const feedUrl = e.target.elements.feedUrl.value.trim();
          let title = e.target.elements.title.value.trim();
          if (!/^https?:\/\//i.test(feedUrl)) { toast('Enter a valid http(s) RSS URL.'); return; }
          btn.disabled = true;
          btn.textContent = 'Checking feed…';
          try {
            const xml = await fetchRssXml(feedUrl);
            const doc = new DOMParser().parseFromString(xml, 'text/xml');
            if (!title) title = doc.querySelector('channel > title, feed > title')?.textContent?.trim() || 'Custom Podcast';
            const author = doc.querySelector('channel > author, author > name')?.textContent?.trim() || 'Custom RSS';
            const img = doc.querySelector('channel > image > url')?.textContent?.trim() || '';
            const show = { id: `pod-custom-${Date.now()}`, title, author, category: 'Custom RSS', description: feedUrl, imageUrl: img, feedUrl };
            if (!isFollowed(feedUrl)) toggleFollow(show);
            close();
            podTab = 'Following';
            paint();
          } catch (err) {
            toast(`Could not load RSS feed (${err.message})`);
            btn.disabled = false;
            btn.textContent = 'Follow Feed';
          }
        };
      },
    });
  }

  function filteredDiscover() {
    if (podLiveResults) return podLiveResults;
    const q = podQuery.trim().toLowerCase();
    return CATALOGS.podcasts.filter((p) => {
      if (podCat !== 'All' && p.category !== podCat) return false;
      if (q && !`${p.title} ${p.author} ${p.description} ${p.category}`.toLowerCase().includes(q)) return false;
      return true;
    });
  }

  function paint() {
    const followed = followedList();
    const savedEps = savedEpList();
    const hist = historyList();
    const allShows = podTab === 'Following' ? followed : filteredDiscover();
    const shown = allShows.slice(0, podLimit);

    root.innerHTML = `
      <div class="tabs-row wrap-tabs">
        <button type="button" class="tab-btn ${podTab === 'Discover' ? 'active' : ''}" data-pod-tab="Discover">Discover</button>
        <button type="button" class="tab-btn ${podTab === 'Following' ? 'active' : ''}" data-pod-tab="Following">Following${followed.length ? ` (${followed.length})` : ''}</button>
        <button type="button" class="tab-btn ${podTab === 'Saved' ? 'active' : ''}" data-pod-tab="Saved">Saved${savedEps.length ? ` (${savedEps.length})` : ''}</button>
        <button type="button" class="tab-btn ${podTab === 'History' ? 'active' : ''}" data-pod-tab="History">History${hist.length ? ` (${hist.length})` : ''}</button>
      </div>

      ${podTab === 'Discover' ? `
        <form class="search-row" id="pod-search-form">
          <input class="input" id="pod-q" value="${esc(podQuery)}" placeholder="Search ${CATALOGS.podcasts.length} curated + worldwide podcasts…" />
          <button type="submit" class="btn btn-primary btn-sm">${podSearching ? 'Searching…' : 'Worldwide'}</button>
          ${podLiveResults ? '<button type="button" class="btn btn-secondary btn-sm" id="pod-clear-live">Clear</button>' : ''}
        </form>
        <div class="chips-row wrap-chips">
          ${cats.map((c) => `<button type="button" class="chip ${!podLiveResults && podCat === c ? 'active' : ''}" data-pod-cat="${esc(c)}">${esc(c)}</button>`).join('')}
        </div>
      ` : ''}

      ${podTab === 'Saved' ? `
        <div class="cards-stack">
          ${savedEps.length ? savedEps.map((ep, idx) => `
            <div class="settings-row">
              <div>
                <div class="settings-row-title">${esc(ep.title)}</div>
                <div class="settings-row-sub">${esc([ep.showTitle, ep.duration, ep.savedAt].filter(Boolean).join(' · '))}</div>
              </div>
              <div style="display:flex;gap:6px;flex-shrink:0">
                <button type="button" class="btn btn-primary btn-sm" data-play-saved="${idx}">▶ Play</button>
                <button type="button" class="btn btn-secondary btn-sm" data-rm-saved="${idx}">Remove</button>
              </div>
            </div>
          `).join('') : '<div class="loading-shell">No saved episodes yet. Open any podcast and tap ☆ Save on an episode.</div>'}
        </div>
      ` : podTab === 'History' ? `
        <div class="cards-stack">
          ${hist.length ? hist.map((ep, idx) => `
            <div class="settings-row">
              <div>
                <div class="settings-row-title">${esc(ep.title)}</div>
                <div class="settings-row-sub">${esc([ep.showTitle, ep.duration, ep.playedAt].filter(Boolean).join(' · '))}</div>
              </div>
              <button type="button" class="btn btn-primary btn-sm" data-play-hist="${idx}">▶ Play</button>
            </div>
          `).join('') : '<div class="loading-shell">No listening history yet. Play any episode to log it here.</div>'}
        </div>
      ` : `
        <div class="cards-stack">
          ${shown.length ? shown.map((p, i) => {
            const fol = isFollowed(p.feedUrl);
            return `
              <article class="media-card">
                <div class="cover-box square" style="background:linear-gradient(135deg,var(--audio),#1f2937)">
                  <span>${esc(initialsOf(p.title))}</span>
                  ${p.imageUrl ? `<img src="${esc(p.imageUrl)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.remove()" />` : ''}
                </div>
                <div class="card-body">
                  <h3 class="card-title">${esc(p.title)}</h3>
                  <div class="card-author">${esc(p.author)}</div>
                  <div class="card-meta">${esc(p.category)}</div>
                  <p class="card-desc">${esc(p.description)}</p>
                  <div class="card-actions">
                    <button type="button" class="btn btn-primary btn-sm" data-open-pod="${i}">Episodes ›</button>
                    <button type="button" class="btn ${fol ? 'btn-secondary' : 'btn-ghost'} btn-sm" data-follow-pod="${i}">${fol ? 'Following ✓' : '+ Follow'}</button>
                  </div>
                </div>
              </article>
            `;
          }).join('') : `<div class="loading-shell">${podTab === 'Following' ? 'You are not following any podcasts yet. Tap + Follow on any show in Discover or + Add RSS.' : 'No matching podcasts.'}</div>`}
        </div>
        ${allShows.length > shown.length ? `<div style="text-align:center;margin-top:12px"><button type="button" class="btn btn-secondary" id="pod-more">Show more (${allShows.length - shown.length})</button></div>` : ''}
      `}
    `;

    setTopbarAddAction(openAddPodcastRss);
    root.querySelectorAll('[data-pod-tab]').forEach((b) => {
      b.onclick = () => { podTab = b.dataset.podTab; podLimit = 30; paint(); };
    });
    root.querySelector('#pod-q')?.addEventListener('input', (e) => {
      podQuery = e.target.value; podLiveResults = null; podLimit = 30; paint();
      const el = root.querySelector('#pod-q');
      if (el) { el.focus(); el.selectionStart = el.selectionEnd = el.value.length; }
    });
    root.querySelector('#pod-clear-live')?.addEventListener('click', () => {
      podQuery = ''; podLiveResults = null; paint();
    });
    root.querySelector('#pod-search-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const q = (root.querySelector('#pod-q')?.value || '').trim();
      podQuery = q;
      if (q.length < 2) { podLiveResults = null; paint(); return; }
      podSearching = true;
      paint();
      try {
        const remote = await searchPodcastsLive(q);
        const local = CATALOGS.podcasts.filter((p) => `${p.title} ${p.author} ${p.description}`.toLowerCase().includes(q.toLowerCase()));
        const seen = new Set(local.map((p) => p.feedUrl));
        podLiveResults = [...local, ...remote.filter((r) => !seen.has(r.feedUrl))];
        toast(`Found ${podLiveResults.length} podcasts for “${q}”.`);
      } catch {
        toast('Could not reach worldwide podcast directory.');
      } finally {
        podSearching = false;
        paint();
      }
    });
    root.querySelectorAll('[data-pod-cat]').forEach((b) => {
      b.onclick = () => { podCat = b.getAttribute('data-pod-cat'); podLiveResults = null; podLimit = 30; paint(); };
    });
    root.querySelector('#pod-more')?.addEventListener('click', () => { podLimit += 36; paint(); });
    root.querySelectorAll('[data-open-pod]').forEach((b) => { b.onclick = () => openPodcastEpisodes(shown[Number(b.getAttribute('data-open-pod'))]); });
    root.querySelectorAll('[data-follow-pod]').forEach((b) => { b.onclick = () => toggleFollow(shown[Number(b.getAttribute('data-follow-pod'))]); });
    root.querySelectorAll('[data-play-saved]').forEach((b) => {
      b.onclick = () => {
        const ep = savedEps[Number(b.dataset.playSaved)];
        playTrack({ title: ep.title, subtitle: ep.showTitle, src: ep.audioUrl, coverUrl: ep.coverUrl, isLive: false, route: '#/podcasts' });
        logPodcastHistory(ep, ep.showTitle, ep.coverUrl);
        toast(`Playing ${ep.title}`);
      };
    });
    root.querySelectorAll('[data-rm-saved]').forEach((b) => {
      b.onclick = () => {
        const ep = savedEps[Number(b.dataset.rmSaved)];
        toggleSaveEpisode(ep, { title: ep.showTitle, imageUrl: ep.coverUrl });
        paint();
      };
    });
    root.querySelectorAll('[data-play-hist]').forEach((b) => {
      b.onclick = () => {
        const ep = hist[Number(b.dataset.playHist)];
        playTrack({ title: ep.title, subtitle: ep.showTitle, src: ep.audioUrl, coverUrl: ep.coverUrl, isLive: false, route: '#/podcasts' });
        toast(`Playing ${ep.title}`);
      };
    });
  }

  function openPodcastEpisodes(show) {
    if (!show?.feedUrl) return;
    podcastShowCache.set(show.feedUrl, show);
    window.location.hash = `#/podcast?feed=${encodeURIComponent(show.feedUrl)}`;
  }
  paint();
}

export function renderPodcastShowView(root, params) {
  const feedUrl = params?.get('feed') || '';
  const show = findPodcastByFeed(feedUrl) || {
    title: 'Podcast Show',
    author: 'Podcast Creator',
    category: 'Podcasts',
    description: '',
    imageUrl: '',
    feedUrl,
  };
  const titleEl = document.getElementById('tb-title');
  if (titleEl) titleEl.textContent = show.title || 'Episodes';

  let episodes = null;
  let loadError = '';
  let epFilter = '';

  function paint() {
    const fol = (getState().followedPodcasts || []).some((p) => p.feedUrl === show.feedUrl);
    const savedSet = new Set((getState().savedEpisodes || []).map((e) => e.audioUrl));
    const q = epFilter.trim().toLowerCase();
    const visible = (episodes || []).filter((ep) => !q || `${ep.title} ${ep.description}`.toLowerCase().includes(q));

    root.innerHTML = `
      <div class="detail-page">
        <section class="media-card detail-hero-card">
          <div class="cover-box square" style="width:84px;height:84px;background:linear-gradient(135deg,var(--audio),#1f2937)">
            <span>${esc(initialsOf(show.title))}</span>
            ${show.imageUrl ? `<img src="${esc(show.imageUrl)}" alt="" referrerpolicy="no-referrer" onerror="this.remove()" />` : ''}
          </div>
          <div class="card-body">
            <h2 class="card-title" style="font-size:19px;-webkit-line-clamp:3">${esc(show.title)}</h2>
            <div class="card-author">${esc(show.author || 'Podcast Creator')}</div>
            <div class="card-meta">${esc(show.category || 'Podcasts')}${episodes ? ` · ${episodes.length} episodes` : ''}</div>
            ${show.description ? `<p class="card-desc" style="-webkit-line-clamp:4">${esc(show.description)}</p>` : ''}
            <div class="card-actions">
              <button type="button" class="btn ${fol ? 'btn-secondary' : 'btn-primary'} btn-sm" id="pod-show-follow">${fol ? 'Following ✓' : '+ Follow Show'}</button>
            </div>
          </div>
        </section>

        ${episodes ? `
          <div class="search-row" style="margin-top:12px">
            <input class="input" id="pod-ep-filter" value="${esc(epFilter)}" placeholder="Filter ${episodes.length} episodes…" aria-label="Filter episodes" />
          </div>
          <div class="cards-stack">
            ${visible.length ? visible.map((ep, idx) => {
              const saved = savedSet.has(ep.audioUrl);
              return `
                <article class="media-card" style="align-items:flex-start">
                  <div class="card-body">
                    <h3 class="card-title">${esc(ep.title)}</h3>
                    <div class="card-meta">${esc([ep.pubDate, ep.duration].filter(Boolean).join(' · '))}</div>
                    ${ep.description ? `<p class="card-desc">${esc(ep.description)}</p>` : ''}
                    <div class="card-actions">
                      <button type="button" class="btn btn-primary btn-sm" data-ep-idx="${idx}">▶ Play</button>
                      <button type="button" class="btn btn-secondary btn-sm" data-ep-save="${idx}">${saved ? '★ Saved' : '☆ Save'}</button>
                    </div>
                  </div>
                </article>
              `;
            }).join('') : '<div class="loading-shell">No episodes match your filter.</div>'}
          </div>
        ` : loadError ? `
          <div class="loading-shell">Could not load podcast feed (${esc(loadError)}).</div>
        ` : `
          <div class="loading-shell">Loading episodes…</div>
        `}
      </div>
    `;

    root.querySelector('#pod-show-follow')?.addEventListener('click', () => {
      followToggleHelper(show);
      paint();
    });
    root.querySelector('#pod-ep-filter')?.addEventListener('input', (e) => {
      epFilter = e.target.value;
      paint();
      const el = root.querySelector('#pod-ep-filter');
      if (el) { el.focus(); el.selectionStart = el.selectionEnd = el.value.length; }
    });
    root.querySelectorAll('[data-ep-save]').forEach((btn) => {
      btn.onclick = () => {
        saveEpisodeHelper(visible[Number(btn.dataset.epSave)], show);
        paint();
      };
    });
    root.querySelectorAll('[data-ep-idx]').forEach((btn) => {
      btn.onclick = () => {
        const ep = visible[Number(btn.getAttribute('data-ep-idx'))];
        playTrack({
          title: ep.title,
          subtitle: show.title,
          src: ep.audioUrl,
          coverUrl: show.imageUrl,
          isLive: false,
          route: `#/podcast?feed=${encodeURIComponent(show.feedUrl)}`,
        });
        logPodcastHistoryHelper(ep, show.title, show.imageUrl);
        toast(`Playing ${ep.title}`);
      };
    });
  }

  const mountHash = window.location.hash;
  paint();
  if (!feedUrl) {
    loadError = 'Missing feed URL';
    paint();
    return;
  }
  fetchRssXml(feedUrl)
    .then((xml) => {
      if (!root.isConnected || window.location.hash !== mountHash) return;
      const eps = parseRssEpisodes(xml);
      if (!eps.length) throw new Error('No playable episodes found.');
      episodes = eps;
      paint();
    })
    .catch((err) => {
      if (!root.isConnected || window.location.hash !== mountHash) return;
      loadError = err.message || 'Feed unavailable';
      paint();
    });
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
    setTopbarAddAction(addStation);
    root.innerHTML = '<section class="radio-library"><div class="radio-tabs">' +
      ['Discover', 'Saved', 'Search'].map((tab) => '<button class="btn ' + (tab === radioTab ? 'btn-primary' : 'btn-secondary') +
        '" type="button" data-radio-tab="' + tab + '" aria-pressed="' + (tab === radioTab) + '">' + (tab === 'Saved' ? savedLabel() : tab) + '</button>').join('') +
      '</div>' +
      (radioTab === 'Discover' ? '<div class="chips-row">' + genres.map((genre) => '<button class="chip ' + (genre === radioGenre ? 'active' : '') +
        '" type="button" data-radio-genre="' + esc(genre) + '">' + esc(genre) + '</button>').join('') + '</div>' : '') +
      (radioTab === 'Search' ? '<form class="radio-search" id="radio-search"><input class="input" id="rad-q" type="search" aria-label="Search stations worldwide" placeholder="Search stations worldwide" value="' + esc(radioQuery) + '"><button class="btn btn-primary">Search</button></form>' +
        '<div class="chips-row">' + radioQuickSearches.map((term) => '<button class="chip" type="button" data-radio-quick="' + term + '">' + term + '</button>').join('') + '</div>' : '') +
      '<div id="radio-stations"></div></section>';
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

export { renderFeedsView } from './feedsView.js';
