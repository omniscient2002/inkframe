// Linear / cmdk-inspired Quick Switcher Command Palette (Cmd+K / Ctrl+K / '/' or Search icon).
import { esc, toast } from '../config.js';
import { isPlayStoreEdition } from '../edition.js?v=27';
import { iconSvg } from '../icons.js?v=23';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { localShelfFiles, setAppearance } from '../state.js?v=26';
import { COLOR_PRESETS } from '../theme.js?v=23';
import { openQuickNotesDrawer } from './stickyNotes.js?v=28';
import { openMessagesInbox } from './messagesModal.js?v=23';
import { openAuthModal } from './authModal.js?v=26';

const ROUTE_ITEMS = [
  { label: 'Library', sub: 'Home overview & continue reading', icon: 'library', hash: '#/home' },
  { label: 'Books', sub: 'Your EPUB & PDF books', icon: 'book', hash: '#/books' },
  { label: 'Comics', sub: 'Your CBZ, CBR & graphic novels', icon: 'pages', hash: '#/comics' },
  { label: 'Audiobooks', sub: 'Listen to offline audiobooks', icon: 'headphones', hash: '#/audiobooks' },
  { label: 'Music', sub: 'Local tracks & playlists', icon: 'note', hash: '#/music' },
  { label: 'Videos', sub: 'Classic cinema & local videos', icon: 'video', hash: '#/videos' },
  { label: 'Podcasts', sub: 'Discover shows & episodes', icon: 'podcast', hash: '#/podcasts' },
  { label: 'Live Radio', sub: 'Stations from India & worldwide', icon: 'radio', hash: '#/radio' },
  { label: 'Daily Reading', sub: 'Curated essays & RSS feeds', icon: 'feed', hash: '#/feeds' },
  { label: 'Free Library', sub: 'Public domain books, comics & audio', icon: 'globe', hash: '#/free-library' },
  { label: 'Bookstore', sub: 'New releases & indie originals', icon: 'store', hash: '#/bookstore' },
  { label: 'Community', sub: 'Feed, clubs, people & discover', icon: 'community', hash: '#/community' },
  { label: 'Activity', sub: 'Reading rhythm, quests & badges', icon: 'journal', hash: '#/activity' },
  { label: 'Focus Studio', sub: 'Timer & ambient soundscapes', icon: 'focus', hash: '#/focus' },
  { label: 'Collections', sub: 'Organize shelves & series', icon: 'layers', hash: '#/collections' },
  { label: 'eReader Sync', sub: 'Send books to Kobo & eReaders', icon: 'tablet', hash: '#/shared' },
  { label: 'Saved Notes', sub: 'All sticky notes & excerpts', icon: 'notes', hash: '#/notes' },
  { label: 'Profile', sub: 'Posts, followers & avatar', icon: 'profile', hash: '#/profile' },
  { label: 'Settings', sub: 'Themes, typography & account', icon: 'settings', hash: '#/settings' },
];

let activeBackdrop = null;

export function isCommandPaletteOpen() {
  return Boolean(activeBackdrop);
}

export function closeCommandPalette() {
  if (!activeBackdrop) return;
  activeBackdrop.remove();
  activeBackdrop = null;
}

export function openCommandPalette({ onImport = null, onThemeChanged = null } = {}) {
  if (activeBackdrop) {
    closeCommandPalette();
    return;
  }

  const allLocal = Object.entries(localShelfFiles).flatMap(([bucket, list]) =>
    (list || []).map((entry) => ({
      group: 'Your Library',
      label: entry.name.replace(/\.[^.]+$/, ''),
      sub: `${bucket.charAt(0).toUpperCase() + bucket.slice(1)} · ${String(entry.ext || '').toUpperCase()}`,
      icon: bucket === 'comics' ? 'pages' : bucket === 'audiobooks' ? 'headphones' : bucket === 'music' ? 'note' : bucket === 'videos' ? 'video' : 'book',
      run: () => openShelfEntry(entry),
    }))
  );

  const playStore = isPlayStoreEdition();
  const blockedRoutes = new Set(['#/bookstore', '#/community', '#/shared']);
  const navItems = ROUTE_ITEMS
    .filter((r) => !playStore || !blockedRoutes.has(r.hash))
    .map((r) => ({
      group: 'Go to',
      label: r.label,
      sub: playStore && r.hash === '#/profile' ? 'Local profile & favorite shelves' : playStore && r.hash === '#/settings' ? 'Themes, typography & backup' : playStore && r.hash === '#/activity' ? 'Reading rhythm & yearly goal' : r.sub,
      icon: r.icon,
      run: () => { window.location.hash = r.hash; },
    }));
  if (playStore) {
    navItems.push({
      group: 'Go to',
      label: 'Maintenance & Support',
      sub: 'Help keep Inkframe offline, updated, and free',
      icon: 'heart',
      run: () => { window.location.hash = '#/support'; },
    });
  }

  const actionItems = [
    { group: 'Quick Actions', label: 'Write a Sticky Note', sub: 'Capture a quick thought', icon: 'notes', run: () => openQuickNotesDrawer('Quick Capture') },
    { group: 'Quick Actions', label: 'Import Files', sub: 'Add books, comics, audio or video', icon: 'plus', run: () => { if (onImport) onImport(); else document.getElementById('global-import-input')?.click(); } },
    ...(playStore ? [] : [
      { group: 'Quick Actions', label: 'Direct Messages', sub: 'Open your Community inbox', icon: 'message', run: () => openMessagesInbox() },
      { group: 'Quick Actions', label: 'Sign In / Account', sub: 'Sync your Inkframe account', icon: 'logIn', run: () => openAuthModal({ mode: 'login' }) },
    ]),
  ];

  const themeItems = COLOR_PRESETS.map((p) => ({
    group: 'Switch Theme',
    label: p.label,
    sub: p.desc,
    icon: p.darkShell ? 'moon' : 'sun',
    run: () => {
      setAppearance({ colorPreset: p.id });
      onThemeChanged?.();
      toast(`Theme switched to ${p.label}`);
    },
  }));

  const allItems = [...allLocal, ...navItems, ...actionItems, ...themeItems];

  const backdrop = document.createElement('div');
  backdrop.className = 'cmdk-backdrop';
  backdrop.setAttribute('role', 'dialog');
  backdrop.setAttribute('aria-modal', 'true');
  backdrop.setAttribute('aria-label', 'Command palette');
  backdrop.innerHTML = `
    <div class="cmdk-panel">
      <div class="cmdk-input-row">
        ${iconSvg('search', 18)}
        <input type="search" class="cmdk-input" id="cmdk-input" placeholder="Search library, shelves, actions &amp; themes…" autocomplete="off" spellcheck="false" />
        <button type="button" class="modal-close-circle" id="cmdk-close" aria-label="Close search">${iconSvg('close', 15)}</button>
      </div>
      <div class="cmdk-list" id="cmdk-list" role="listbox"></div>
      <div class="cmdk-footer">
        <span>Use arrow keys to navigate and Enter to open</span>
        <span>Inkframe Quick Search</span>
      </div>
    </div>
  `;

  document.body.appendChild(backdrop);
  activeBackdrop = backdrop;

  const input = backdrop.querySelector('#cmdk-input');
  const listEl = backdrop.querySelector('#cmdk-list');
  let filtered = [];
  let selectedIdx = 0;

  function renderList(q = '') {
    const query = q.trim().toLowerCase();
    filtered = !query
      ? [...allLocal.slice(0, 6), ...navItems, ...actionItems, ...themeItems]
      : allItems.filter((item) => `${item.label} ${item.sub} ${item.group}`.toLowerCase().includes(query)).slice(0, 32);
    if (selectedIdx >= filtered.length) selectedIdx = 0;

    if (!filtered.length) {
      listEl.innerHTML = `<div class="cmdk-empty">No matches for “${esc(q)}”.</div>`;
      return;
    }

    let html = '';
    let lastGroup = '';
    filtered.forEach((item, idx) => {
      if (item.group !== lastGroup) {
        lastGroup = item.group;
        html += `<div class="cmdk-group-label">${esc(item.group)}</div>`;
      }
      html += `
        <button type="button" class="cmdk-item ${idx === selectedIdx ? 'active' : ''}" role="option" aria-selected="${idx === selectedIdx}" data-cmdk-idx="${idx}">
          <span class="cmdk-item-icon">${iconSvg(item.icon, 16)}</span>
          <span class="cmdk-item-copy">
            <strong>${esc(item.label)}</strong>
            <small>${esc(item.sub)}</small>
          </span>
        </button>
      `;
    });
    listEl.innerHTML = html;

    listEl.querySelectorAll('[data-cmdk-idx]').forEach((btn) => {
      btn.addEventListener('click', () => runItem(Number(btn.dataset.cmdkIdx)));
      btn.addEventListener('pointerenter', () => {
        selectedIdx = Number(btn.dataset.cmdkIdx);
        highlightActive();
      });
    });
  }

  function highlightActive() {
    listEl.querySelectorAll('[data-cmdk-idx]').forEach((btn) => {
      const isAct = Number(btn.dataset.cmdkIdx) === selectedIdx;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-selected', String(isAct));
    });
  }

  function runItem(idx) {
    const item = filtered[idx];
    if (!item) return;
    closeCommandPalette();
    item.run();
  }

  input.addEventListener('input', () => {
    selectedIdx = 0;
    renderList(input.value);
  });

  input.addEventListener('keydown', (e) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      if (filtered.length) selectedIdx = (selectedIdx + 1) % filtered.length;
      highlightActive();
      listEl.querySelector('.cmdk-item.active')?.scrollIntoView({ block: 'nearest' });
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      if (filtered.length) selectedIdx = (selectedIdx - 1 + filtered.length) % filtered.length;
      highlightActive();
      listEl.querySelector('.cmdk-item.active')?.scrollIntoView({ block: 'nearest' });
    } else if (e.key === 'Enter') {
      e.preventDefault();
      runItem(selectedIdx);
    } else if (e.key === 'Escape') {
      e.preventDefault();
      closeCommandPalette();
    }
  });

  backdrop.addEventListener('click', (e) => {
    if (e.target === backdrop) closeCommandPalette();
  });
  backdrop.querySelector('#cmdk-close')?.addEventListener('click', closeCommandPalette);

  renderList('');
  setTimeout(() => input.focus(), 10);
}
