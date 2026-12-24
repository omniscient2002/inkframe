// Inkframe Web App Bootstrapper — Floating Liquid Glass Shell + Command Palette + 4 Destinations.
import { getAuthSession, refreshSessionQuietly, renderAuthGate } from './components/authModal.js?v=26';
import { isPlayStoreEdition } from './edition.js?v=27';
import { initPlayerBar } from './components/playerBar.js?v=23';
import { openCommandPalette, isCommandPaletteOpen, closeCommandPalette } from './components/commandPalette.js?v=28';
import { renderQuoteCardView } from './components/quoteCardStudio.js';
import { initStickyNotes } from './components/stickyNotes.js?v=28';
import { esc, openModal, toast, withViewTransition } from './config.js';
import { iconSvg } from './icons.js?v=23';
import { checkBackendHealth, syncRemotePartners } from './services/api.js?v=26';
import { autoSyncImportedFileIfEnabled, initOfflineEreaderAutoSync } from './services/ereaderSync.js?v=26';
import { refreshBillingStatus } from './services/growthEngine.js?v=26';
import { openShelfEntry } from './services/localReader.js?v=3';
import { clearTopbarAddAction, goBack, recordRoute, triggerTopbarAddAction } from './services/navigation.js';
import { applyCurrentAppearance, getState, localShelfFiles, registerLocalFile, restoreLocalShelf, SUPPORTED_LOCAL_EXTENSIONS } from './state.js?v=26';
import { renderActivityView } from './views/activityView.js?v=27';
import { renderProfileView, renderSecurityView, renderSettingsView } from './views/accountViews.js?v=27';
import { renderBookstoreView } from './views/bookstoreView.js?v=26';
import { renderMusicLibrary } from './views/musicLibrary.js';
import { renderCinemaView } from './views/cinemaView.js';
import { renderCommunityView } from './views/communityView.js?v=26';
import { renderFocusView } from './views/focusAndShelfView.js?v=23';
import { renderAudiobookChaptersView, renderFilmDetailView, renderFreeLibraryView } from './views/freeLibraryView.js?v=23';
import { renderHomeView } from './views/homeView.js?v=27';
import { renderSupportView } from './views/supportView.js?v=27';
import {
  renderCreatorStudioView,
  renderIndieOriginalView,
  renderProView,
  renderReferralsView,
} from './views/proAndCreatorView.js?v=26';
import { cleanupFeedsView, getFeedsContextLabel, renderFeedsView } from './views/feedsView.js?v=23';
import { renderPodcastShowView, renderPodcastsView, renderRadioView } from './views/mediaViews.js?v=23';
import {
  renderAudiobooksShelf,
  renderBooksShelf,
  renderCollectionDetailView,
  renderCollectionsView,
  renderComicsShelf,
  renderNotesView,
  renderSharedView,
} from './views/shelvesView.js?v=23';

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
  wallet: { title: 'Membership', topLevel: false, render: renderProView },
  membership: { title: 'Membership', topLevel: false, render: renderProView },
  security: { title: 'Account Security', topLevel: false, render: renderSecurityView },
  referrals: { title: 'Invite Friends', topLevel: false, render: renderReferralsView },
  'quote-card': { title: 'Quote Card Studio', topLevel: false, render: renderQuoteCardView },
  pro: { title: 'Membership', topLevel: false, render: renderProView },
  focus: { title: 'Focus Studio', topLevel: false, render: renderFocusView },
  collections: { title: 'Collections', topLevel: false, hasAdd: true, render: renderCollectionsView },
  collection: { title: 'Collection', topLevel: false, hasAdd: true, render: renderCollectionDetailView },
  notes: { title: 'Saved Notes', topLevel: false, hasAdd: true, render: renderNotesView },
  shared: { title: 'eReader Sync', topLevel: false, hasAdd: true, render: renderSharedView },
  support: { title: 'Maintenance & Support', topLevel: false, render: renderSupportView },
  settings: { title: 'Settings', topLevel: false, render: (r) => renderSettingsView(r, renderChrome) },
};

const PLAYSTORE_BLOCKED_ROUTES = new Set([
  'community', 'bookstore', 'original', 'creator-studio', 'wallet',
  'membership', 'security', 'referrals', 'pro', 'shared',
]);

let activeId = 'home';

function parseHash() {
  const raw = (window.location.hash || '#/home').replace(/^#\/?/, '');
  const [pathPart, qs] = raw.split('?');
  const candidate = pathPart?.toLowerCase();
  const id = ROUTES[candidate] ? candidate : 'home';
  if (isPlayStoreEdition() && PLAYSTORE_BLOCKED_ROUTES.has(id)) {
    return { id: 'home', params: new URLSearchParams(qs || '') };
  }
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
        <div class="topbar-title-wrap"><span class="inkframe-wordmark"><span class="inkframe-mark">${iconSvg('book', 14)}</span>Inkframe</span></div>
        <button type="button" class="topbar-search-pill" id="tb-search" aria-label="Search library" title="Search">
          ${iconSvg('search', 15)}<span>Search</span>
        </button>
        <button type="button" class="btn btn-primary btn-sm topbar-add-btn" id="tb-import" aria-label="Add files" title="Add files">${iconSvg('plus', 15)}<span>Add</span></button>
      `;
    } else if (route.customHeader) {
      topbar.innerHTML = '';
    } else if (route.topLevel) {
      topbar.innerHTML = `
        <div class="topbar-title-wrap"></div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library" title="Search">${iconSvg('search', 19)}</button>
        <a class="ink-icon-btn" href="#/settings" aria-label="Settings" title="Settings">${iconSvg('settings', 19)}</a>
      `;
    } else {
      topbar.innerHTML = `
        <button type="button" class="ink-icon-btn surface" id="tb-back" aria-label="Go back">${iconSvg('back', 19)}</button>
        <div class="topbar-title-wrap">
          <h1 class="topbar-title" id="tb-title">${esc(route.title)}</h1>
        </div>
        <button type="button" class="ink-icon-btn" id="tb-search" aria-label="Search library" title="Search">${iconSvg('search', 19)}</button>
        ${route.hasAdd ? `<button type="button" class="btn btn-primary btn-sm topbar-add-btn" id="tb-add" aria-label="Add to ${esc(route.title)}">${iconSvg('plus', 15)}<span>Add</span></button>` : ''}
      `;
    }
    topbar.querySelector('#tb-back')?.addEventListener('click', () => { goBack('#/home'); });
    topbar.querySelector('#tb-search')?.addEventListener('click', () => openCommandPalette({ onImport: showImportSheet, onThemeChanged: renderChrome }));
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
    const visibleDestinations = isPlayStoreEdition()
      ? DESTINATIONS.filter((d) => d.id !== 'community')
      : DESTINATIONS;
    bottombar.style.gridTemplateColumns = `repeat(${visibleDestinations.length}, 1fr)`;
    bottombar.innerHTML = visibleDestinations.map((d) => `
      <a class="dest-btn ${d.id === activeId ? `active ${pillClass}` : ''}" href="${d.hash}" style="text-decoration:none">
        ${iconSvg(d.icon, 21)}
        <span>${d.label}</span>
      </a>
    `).join('');
  }
}

function setShellVisible(visible) {
  document.getElementById('ink-topbar')?.classList.toggle('hidden', !visible);
  document.getElementById('ink-bottombar')?.classList.toggle('hidden', !visible);
  document.getElementById('sticky-fab')?.classList.toggle('hidden', !visible);
  if (!visible) document.getElementById('player-bar')?.classList.add('hidden');
}

function showAuthGateScreen() {
  setShellVisible(false);
  const root = document.getElementById('view-root');
  if (!root) return;
  renderAuthGate(root, {
    initialTab: 'login',
    onAuthenticated: () => {
      setShellVisible(true);
      if (!window.location.hash || window.location.hash === '#/login') window.location.hash = '#/home';
      else navigate();
      refreshBillingStatus().catch(() => {});
      initOfflineEreaderAutoSync();
    },
  });
}

function navigate() {
  if (!isPlayStoreEdition() && !getAuthSession().authenticated) {
    showAuthGateScreen();
    return;
  }
  setShellVisible(true);
  const { id, params } = parseHash();
  recordRoute(window.location.hash || '#/home');
  if (activeId === 'feeds' && id !== 'feeds') cleanupFeedsView();
  clearTopbarAddAction();
  activeId = id;
  renderChrome();
  const root = document.getElementById('view-root');
  if (root) {
    withViewTransition(() => {
      ROUTES[activeId].render(root, params);
      root.classList.remove('view-enter');
      void root.offsetWidth;
      root.classList.add('view-enter');
      window.scrollTo({ top: 0, behavior: 'instant' });
    });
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
    if (!isPlayStoreEdition()) {
      imported.forEach((entry) => autoSyncImportedFileIfEnabled(entry));
    }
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

  document.addEventListener('keydown', (e) => {
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
      e.preventDefault();
      openCommandPalette({ onImport: showImportSheet, onThemeChanged: renderChrome });
      return;
    }
    if (e.key === 'Escape' && isCommandPaletteOpen()) {
      closeCommandPalette();
      return;
    }
    if (e.key === '/' && !e.metaKey && !e.ctrlKey && !e.altKey) {
      const tag = document.activeElement?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || document.activeElement?.isContentEditable) return;
      e.preventDefault();
      openCommandPalette({ onImport: showImportSheet, onThemeChanged: renderChrome });
    }
  });

  window.addEventListener('hashchange', navigate);
  if (isPlayStoreEdition()) {
    setShellVisible(true);
    navigate();
  } else {
    window.addEventListener('inkframe-auth-required', showAuthGateScreen);

    const user = await refreshSessionQuietly();
    if (user) {
      setShellVisible(true);
      navigate();
      refreshBillingStatus().catch(() => {});
      checkBackendHealth().then((h) => {
        if (h.ok) {
          syncRemotePartners();
          initOfflineEreaderAutoSync();
        }
      });
    } else {
      showAuthGateScreen();
    }
  }

  if ('serviceWorker' in navigator && (location.protocol === 'https:' || location.hostname === 'localhost' || location.hostname === '127.0.0.1')) {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  }
}

boot();
