// Inkframe Web App Bootstrapper — 1:1 Android Shell (Top Bar + 4 Bottom Destinations + Draggable Note FAB).
import { initPlayerBar } from './components/playerBar.js?v=3';
import { renderQuoteCardView } from './components/quoteCardStudio.js';
import { initStickyNotes } from './components/stickyNotes.js?v=12';
import { esc, openModal, toast } from './config.js';
import { iconSvg } from './icons.js?v=3';
import { checkBackendHealth, syncRemotePartners } from './services/api.js?v=3';
import { autoSyncImportedFileIfEnabled, initOfflineEreaderAutoSync } from './services/ereaderSync.js?v=17';
import { openShelfEntry } from './services/localReader.js?v=3';
import { clearTopbarAddAction, goBack, recordRoute, triggerTopbarAddAction } from './services/navigation.js';
import { applyCurrentAppearance, getState, localShelfFiles, registerLocalFile, restoreLocalShelf, SUPPORTED_LOCAL_EXTENSIONS } from './state.js?v=3';
import { renderActivityView } from './views/activityView.js?v=3';
import { renderProfileView, renderSettingsView } from './views/accountViews.js?v=19';
import { renderBookstoreView } from './views/bookstoreView.js?v=19';
import { renderMusicLibrary } from './views/musicLibrary.js';
import { renderCinemaView } from './views/cinemaView.js';
import { renderCommunityView } from './views/communityView.js?v=19';
import { renderFocusView } from './views/focusAndShelfView.js?v=12';
import { renderAudiobookChaptersView, renderFilmDetailView, renderFreeLibraryView } from './views/freeLibraryView.js?v=17';
import { renderHomeView } from './views/homeView.js?v=19';
import {
  renderCoinWalletView,
  renderCreatorStudioView,
  renderIndieOriginalView,
  renderProView,
  renderReferralsView,
} from './views/proAndCreatorView.js?v=19';
import { cleanupFeedsView, getFeedsContextLabel, renderFeedsView } from './views/feedsView.js?v=17';
import { renderPodcastShowView, renderPodcastsView, renderRadioView } from './views/mediaViews.js?v=3';
import {
  renderAudiobooksShelf,
  renderBooksShelf,
  renderCollectionDetailView,
  renderCollectionsView,
  renderComicsShelf,
  renderGlobalSearchModal,
  renderNotesView,
  renderSharedView,
} from './views/shelvesView.js?v=19';

const DESTINATIONS = [
  { id: 'home', hash: '#/home', label: 'Library', icon: 'book' },
  { id: 'community', hash: '#/community', label: 'Community', icon: 'community' },
  { id: 'activity', hash: '#/activity', label: 'Activity', icon: 'journal' },
  { id: 'profile', hash: '#/profile', label: 'Profile', icon: 'profile' },
];

const ROUTES = {
  home: { title: 'Library', topLevel: true, render: renderHomeView },
  community: { title: 'Community', topLevel: true, customHeader: true, render: renderCommunityView },
  activity: { title: 'Activity', topLevel: true, customHeader: true, render: renderActivityView },
  profile: { title: 'Profile', topLevel: true, customHeader: true, render: renderProfileView },
  comics: { title: 'Comics', topLevel: false, hasAdd: true, render: renderComicsShelf },
  books: { title: 'Books', topLevel: false, hasAdd: true, render: renderBooksShelf },
  audiobooks: { title: 'Audiobooks', topLevel: false, hasAdd: true, render: renderAudiobooksShelf },
  music: { title: 'Music', topLevel: false, hasAdd: true, render: renderMusicLibrary },
  videos: { title: 'Videos', topLevel: false, hasAdd: true, render: renderCinemaView },
  podcasts: { title: 'Podcasts', topLevel: false, hasAdd: true, render: renderPodcastsView },
  podcast: { title: 'Episodes', topLevel: false, render: renderPodcastShowView },
  radio: { title: 'Live Radio', topLevel: false, hasAdd: true, render: renderRadioView },
  feeds: { title: 'Daily Reading', topLevel: false, customHeader: true, render: renderFeedsView },
  'free-library': { title: 'Free Library', topLevel: false, render: renderFreeLibraryView },
  'audiobook-chapters': { title: 'Chapters', topLevel: false, render: renderAudiobookChaptersView },
  film: { title: 'Classic Film', topLevel: false, render: renderFilmDetailView },
  bookstore: { title: 'Digital Bookstore', topLevel: false, render: renderBookstoreView },
  original: { title: 'Indie Original', topLevel: false, render: renderIndieOriginalView },
  'creator-studio': { title: 'Creator Studio', topLevel: false, render: renderCreatorStudioView },
  wallet: { title: 'Coin Wallet', topLevel: false, render: renderCoinWalletView },
  referrals: { title: 'Invite Friends', topLevel: false, render: renderReferralsView },
  'quote-card': { title: 'Quote Card Studio', topLevel: false, render: renderQuoteCardView },
  pro: { title: 'Inkframe Pro', topLevel: false, render: renderProView },
  focus: { title: 'Focus Studio', topLevel: false, render: renderFocusView },
  collections: { title: 'Collections', topLevel: false, hasAdd: true, render: renderCollectionsView },
  collection: { title: 'Collection', topLevel: false, hasAdd: true, render: renderCollectionDetailView },
  notes: { title: 'Saved Notes', topLevel: false, hasAdd: true, render: renderNotesView },
  shared: { title: 'eReader Sync', topLevel: false, hasAdd: true, render: renderSharedView },
  settings: { title: 'Settings', topLevel: false, render: (r) => renderSettingsView(r, renderChrome) },
};

let activeId = 'home';

function parseHash() {
  const raw = (window.location.hash || '#/home').replace(/^#\/?/, '');
  const [pathPart, qs] = raw.split('?');
  const id = ROUTES[pathPart?.toLowerCase()] ? pathPart.toLowerCase() : 'home';
  return { id, params: new URLSearchParams(qs || '') };
}

function showImportSheet() {
  const recent = Object.values(localShelfFiles).flat()
    .sort((a, b) => b.importedAt - a.importedAt)
    .slice(0, 6);
  const row = (attributes, icon, title, detail) => `
    <button type="button" class="import-row" ${attributes}>
      <span class="import-row-icon">${iconSvg(icon, 24)}</span>
      <span><strong>${esc(title)}</strong><small>${esc(detail)}</small></span>
      <span class="import-chevron" aria-hidden="true">›</span>
    </button>`;
  openModal({
    title: 'Import',
    sheet: true,
    bodyHtml: `
      ${row('data-picker="global-import-input"', 'pages', 'Choose files', 'Add books, comics, audio, or video')}
      ${'webkitdirectory' in document.createElement('input')
        ? row('data-picker="global-folder-input"', 'book', 'Choose folder', 'Import a whole folder') : ''}
      ${recent.length ? '<h4 class="import-recent">Recent imports</h4>' : ''}
      ${recent.map((entry, index) => row(`data-import-index="${index}"`, 'book',
        entry.name.replace(/\.[^.]+$/, ''), entry.ext.toUpperCase())).join('')}
    `,
    onMount(slot, close) {
      slot.querySelectorAll('[data-picker]').forEach((button) => {
        button.addEventListener('click', () => {
          close();
          document.getElementById(button.dataset.picker).click();
        });
      });
      slot.querySelectorAll('[data-import-index]').forEach((button) => {
        button.addEventListener('click', () => {
          close();
          openShelfEntry(recent[Number(button.dataset.importIndex)]);
        });
      });
    },
  });
}

function renderChrome() {
  const route = ROUTES[activeId];
  const topbar = document.getElementById('ink-topbar');
  const bottombar = document.getElementById('ink-bottombar');
  const playerBar = document.getElementById('player-bar');
  const presetId = getState().colorPreset;

  if (topbar) {
    topbar.classList.toggle('library-topbar', activeId === 'home');
    if (activeId === 'home') {
      topbar.innerHTML = `
        <div class="topbar-title-wrap"><span class="inkframe-wordmark">Inkframe</span></div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library" title="Search">${iconSvg('search', 22)}</button>
        <button type="button" class="btn btn-primary btn-sm topbar-add-btn" id="tb-import" aria-label="Add files" title="Add files">+ Add</button>
      `;
    } else if (route.customHeader) {
      topbar.innerHTML = '';
    } else if (route.topLevel) {
      topbar.innerHTML = `
        <div class="topbar-title-wrap"></div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library" title="Search">${iconSvg('search', 22)}</button>
        <a class="ink-icon-btn" href="#/settings" aria-label="Settings" title="Settings">${iconSvg('settings', 21)}</a>
      `;
    } else {
      // Unified sub-screen header: History-aware Back + Category Title + Search + Consistent "+ Add" pill!
      topbar.innerHTML = `
        <button type="button" class="ink-icon-btn surface" id="tb-back" aria-label="Go back">${iconSvg('back', 22)}</button>
        <div class="topbar-title-wrap">
          <h1 class="topbar-title" id="tb-title">${esc(route.title)}</h1>
        </div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library" title="Search">${iconSvg('search', 21)}</button>
        ${route.hasAdd ? `<button type="button" class="btn btn-primary btn-sm topbar-add-btn" id="tb-add" aria-label="Add to ${esc(route.title)}">+ Add</button>` : ''}
      `;
    }
    topbar.querySelector('#tb-back')?.addEventListener('click', () => { goBack('#/home'); });
    topbar.querySelector('#tb-search')?.addEventListener('click', renderGlobalSearchModal);
    topbar.querySelector('#tb-import')?.addEventListener('click', showImportSheet);
    topbar.querySelector('#tb-add')?.addEventListener('click', () => {
      if (!triggerTopbarAddAction()) showImportSheet();
    });
  }

  if (bottombar) {
    bottombar.classList.toggle('hidden', !route.topLevel);
    playerBar?.classList.toggle('no-bottom-bar', !route.topLevel);
    document.getElementById('sticky-fab')?.classList.toggle('no-bottom-bar', !route.topLevel);
    const pillClass = presetId === 'COLLECTORS' ? 'pill-style' : '';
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
  recordRoute(window.location.hash || '#/home');
  if (activeId === 'feeds' && id !== 'feeds') cleanupFeedsView();
  clearTopbarAddAction();
  activeId = id;
  renderChrome();
  const root = document.getElementById('view-root');
  if (root) {
    ROUTES[activeId].render(root, params);
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
}

async function boot() {
  try {
    await restoreLocalShelf();
  } catch {
    toast('Could not load your saved library.');
  }

  applyCurrentAppearance();

  const fabIcon = document.getElementById('sticky-fab-icon');
  if (fabIcon) fabIcon.innerHTML = iconSvg('notes', 16);

  async function importSelection(e) {
    const files = Array.from(e.target.files || []);
    if (!files.length) return;
    e.target.value = '';
    const supported = files.filter((file) => SUPPORTED_LOCAL_EXTENSIONS.includes(file.name.split('.').pop().toLowerCase()));
    if (!supported.length) {
      toast('No supported files found.');
      return;
    }
    const results = await Promise.allSettled(supported.map((file) => registerLocalFile(file, activeId === 'audiobooks' && /\.(mp3|m4a|ogg|wav|flac)$/i.test(file.name) ? 'audiobooks' : undefined)));
    const imported = results.flatMap((result) => result.status === 'fulfilled' ? [result.value] : []);
    imported.forEach((entry) => autoSyncImportedFileIfEnabled(entry));
    const lastEntry = imported.at(-1);
    toast(imported.length === files.length
      ? `Imported ${imported.length} file${imported.length === 1 ? '' : 's'}.`
      : `Imported ${imported.length} of ${files.length} files. Unsupported or unreadable files were skipped.`);
    if (lastEntry) {
      const hash = `#/${lastEntry.bucket}`;
      if (window.location.hash === hash) navigate();
      else window.location.hash = hash;
      if (files.length === 1 && lastEntry.bucket !== 'videos') openShelfEntry(lastEntry);
    }
  }
  document.getElementById('global-import-input').addEventListener('change', importSelection);
  document.getElementById('global-folder-input').addEventListener('change', importSelection);

  initPlayerBar();
  initStickyNotes(() => (activeId === 'feeds' ? getFeedsContextLabel() : (ROUTES[activeId]?.title || 'Library')));

  window.addEventListener('hashchange', navigate);
  navigate();

  checkBackendHealth().then((h) => {
    if (h.ok) {
      syncRemotePartners();
      initOfflineEreaderAutoSync();
    }
  });

  if ('serviceWorker' in navigator && (location.protocol === 'https:' || location.hostname === 'localhost' || location.hostname === '127.0.0.1')) {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  }
}

boot();
