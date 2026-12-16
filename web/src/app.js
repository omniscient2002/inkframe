// Inkframe Web App Bootstrapper — 1:1 Android Shell (Top Bar + 4 Bottom Destinations + Draggable Note FAB).
import { initPlayerBar } from './components/playerBar.js?v=3';
import { initStickyNotes } from './components/stickyNotes.js?v=3';
import { esc, toast } from './config.js';
import { iconSvg } from './icons.js?v=3';
import { checkBackendHealth, syncRemotePartners } from './services/api.js?v=3';
import { openLocalFile } from './services/localReader.js?v=3';
import { applyCurrentAppearance, getState, registerLocalFile } from './state.js?v=3';
import { renderActivityView, renderProfileView, renderSettingsView } from './views/accountViews.js?v=3';
import { renderBookstoreView } from './views/bookstoreView.js?v=3';
import { renderCommunityView } from './views/communityView.js?v=3';
import { renderFocusView } from './views/focusAndShelfView.js?v=3';
import { renderFreeLibraryView } from './views/freeLibraryView.js?v=3';
import { renderHomeView } from './views/homeView.js?v=3';
import { renderFeedsView, renderPodcastsView, renderRadioView } from './views/mediaViews.js?v=3';
import {
  renderAudiobooksShelf,
  renderBooksShelf,
  renderCollectionsView,
  renderComicsShelf,
  renderGlobalSearchModal,
  renderMusicShelf,
  renderSharedView,
  renderVideosShelf,
} from './views/shelvesView.js?v=3';

const DESTINATIONS = [
  { id: 'home', hash: '#/home', label: 'Library', icon: 'book' },
  { id: 'community', hash: '#/community', label: 'Community', icon: 'community' },
  { id: 'activity', hash: '#/activity', label: 'Activity', icon: 'journal' },
  { id: 'profile', hash: '#/profile', label: 'Profile', icon: 'profile' },
];

const ROUTES = {
  home: { title: 'Library', topLevel: true, render: renderHomeView },
  community: { title: 'Community', topLevel: true, render: renderCommunityView },
  activity: { title: 'Activity', topLevel: true, render: renderActivityView },
  profile: { title: 'Profile', topLevel: true, render: renderProfileView },
  comics: { title: 'Comics', topLevel: false, render: renderComicsShelf },
  books: { title: 'Books', topLevel: false, render: renderBooksShelf },
  audiobooks: { title: 'Audiobooks', topLevel: false, render: renderAudiobooksShelf },
  music: { title: 'Music', topLevel: false, render: renderMusicShelf },
  videos: { title: 'Videos', topLevel: false, render: renderVideosShelf },
  podcasts: { title: 'Podcasts', topLevel: false, render: renderPodcastsView },
  radio: { title: 'Live Radio', topLevel: false, render: renderRadioView },
  feeds: { title: 'Daily Reading', topLevel: false, render: renderFeedsView },
  'free-library': { title: 'Free Library', topLevel: false, render: renderFreeLibraryView },
  bookstore: { title: 'Digital Bookstore', topLevel: false, render: renderBookstoreView },
  focus: { title: 'Focus Studio', topLevel: false, render: renderFocusView },
  collections: { title: 'Collections', topLevel: false, render: renderCollectionsView },
  shared: { title: 'Shared', topLevel: false, render: renderSharedView },
  settings: { title: 'Settings', topLevel: false, render: (r) => renderSettingsView(r, renderChrome) },
};

let activeId = 'home';

function parseHash() {
  const raw = (window.location.hash || '#/home').replace(/^#\/?/, '');
  const [pathPart, qs] = raw.split('?');
  const id = ROUTES[pathPart?.toLowerCase()] ? pathPart.toLowerCase() : 'home';
  return { id, params: new URLSearchParams(qs || '') };
}

function renderChrome() {
  const route = ROUTES[activeId];
  const topbar = document.getElementById('ink-topbar');
  const bottombar = document.getElementById('ink-bottombar');
  const playerBar = document.getElementById('player-bar');
  const presetId = getState().colorPreset;

  if (topbar) {
    if (activeId === 'home') {
      // Exact Android Library Home header: left "Inkframe" wordmark + right Search & Import icons
      topbar.innerHTML = `
        <div class="topbar-title-wrap"><span class="inkframe-wordmark">Inkframe</span></div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library" title="Search">${iconSvg('search', 22)}</button>
        <button type="button" class="ink-icon-btn" id="tb-import" aria-label="Import files" title="Import files">${iconSvg('import', 22)}</button>
      `;
    } else if (route.topLevel) {
      topbar.innerHTML = `
        <div class="topbar-title-wrap"></div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library" title="Search">${iconSvg('search', 22)}</button>
        <a class="ink-icon-btn" href="#/settings" aria-label="Settings" title="Settings">${iconSvg('settings', 21)}</a>
      `;
    } else {
      // Exact Android sub-section header: Back button + Title + Search
      topbar.innerHTML = `
        <button type="button" class="ink-icon-btn surface" id="tb-back" aria-label="Back to Library">${iconSvg('back', 22)}</button>
        <div class="topbar-title-wrap">
          <h1 class="topbar-title">${esc(route.title)}</h1>
        </div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library">${iconSvg('search', 21)}</button>
      `;
    }
    topbar.querySelector('#tb-back')?.addEventListener('click', () => { window.location.hash = '#/home'; });
    topbar.querySelector('#tb-search')?.addEventListener('click', renderGlobalSearchModal);
    topbar.querySelector('#tb-import')?.addEventListener('click', () => {
      document.getElementById('global-import-input')?.click();
    });
  }

  if (bottombar) {
    bottombar.classList.toggle('hidden', !route.topLevel);
    playerBar?.classList.toggle('no-bottom-bar', !route.topLevel);
    const pillClass = presetId === 'COLLECTORS' ? 'pill-style' : (presetId === 'MONOCHROME' ? 'underline-style' : '');
    bottombar.innerHTML = DESTINATIONS.map((d) => `
      <a class="dest-btn ${d.id === activeId ? `active ${pillClass}` : ''}" href="${d.hash}" style="text-decoration:none">
        ${iconSvg(d.icon, 21)}
        <span>${d.label}</span>
      </a>
    `).join('');
  }
}

function navigate() {
  const { id, params } = parseHash();
  activeId = id;
  renderChrome();
  const root = document.getElementById('view-root');
  if (root) {
    ROUTES[activeId].render(root, params);
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
}

function boot() {
  applyCurrentAppearance();

  const fabIcon = document.getElementById('sticky-fab-icon');
  if (fabIcon) fabIcon.innerHTML = iconSvg('notes', 16);

  document.getElementById('global-import-input')?.addEventListener('change', (e) => {
    const files = Array.from(e.target.files || []);
    if (!files.length) return;
    let lastEntry = null;
    files.forEach((f) => { lastEntry = registerLocalFile(f); });
    toast(`Imported ${files.length} file${files.length > 1 ? 's' : ''}.`);
    if (lastEntry) {
      window.location.hash = `#/${lastEntry.bucket}`;
      if (files.length === 1 && !['mp4', 'webm', 'mkv'].includes(lastEntry.ext)) {
        openLocalFile(lastEntry.file);
      }
    }
    e.target.value = '';
  });

  initPlayerBar();
  initStickyNotes(() => ROUTES[activeId]?.title || 'Library');

  window.addEventListener('hashchange', navigate);
  navigate();

  checkBackendHealth().then((h) => { if (h.ok) syncRemotePartners(); });

  if ('serviceWorker' in navigator && (location.protocol === 'https:' || location.hostname === 'localhost' || location.hostname === '127.0.0.1')) {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  }
}

boot();
