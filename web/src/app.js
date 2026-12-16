// Inkframe Web App Bootstrapper & Hash Router — zero dependencies, fast startup, PWA-ready.
import { initPlayerBar } from './components/playerBar.js';
import { initStickyNotes } from './components/stickyNotes.js';
import { esc, getApiBaseUrl, openModal, setApiBaseUrl, toast } from './config.js';
import { checkBackendHealth, syncRemotePartners } from './services/api.js';
import { applyTheme, getState } from './state.js';
import { renderBookstoreView } from './views/bookstoreView.js';
import { renderCommunityView } from './views/communityView.js';
import { renderFocusView, renderShelfView } from './views/focusAndShelfView.js';
import { renderFreeLibraryView } from './views/freeLibraryView.js';
import { renderHomeView } from './views/homeView.js';
import { renderFeedsView, renderPodcastsView, renderRadioView } from './views/mediaViews.js';

const ROUTES = [
  { id: 'home', hash: '#/home', icon: '🏠', label: 'Library', mobile: true, render: renderHomeView },
  { id: 'free-library', hash: '#/free-library', icon: '✨', label: 'Free Library', mobile: true, render: renderFreeLibraryView },
  { id: 'bookstore', hash: '#/bookstore', icon: '🛍️', label: 'Bookstore', mobile: true, render: renderBookstoreView },
  { id: 'podcasts', hash: '#/podcasts', icon: '🎙️', label: 'Podcasts', mobile: false, render: renderPodcastsView },
  { id: 'radio', hash: '#/radio', icon: '📻', label: 'Live Radio', mobile: false, render: renderRadioView },
  { id: 'feeds', hash: '#/feeds', icon: '📰', label: 'Daily Reading', mobile: false, render: renderFeedsView },
  { id: 'community', hash: '#/community', icon: '💬', label: 'Community', mobile: true, render: renderCommunityView },
  { id: 'shelf', hash: '#/shelf', icon: '📚', label: 'My Shelf', mobile: true, render: renderShelfView },
  { id: 'focus', hash: '#/focus', icon: '⏱️', label: 'Deep Focus', mobile: false, render: renderFocusView },
];

let currentRoute = ROUTES[0];

function resolveRoute() {
  const clean = (window.location.hash || '#/home').replace(/^#\/?/, '').split('?')[0].toLowerCase();
  return ROUTES.find((r) => r.id === clean) || ROUTES[0];
}

function renderNav() {
  const side = document.getElementById('sidebar-nav');
  if (side) {
    side.innerHTML = ROUTES.map((r) => `
      <a class="nav-item ${r.id === currentRoute.id ? 'active' : ''}" href="${r.hash}">
        <span class="nav-icon">${r.icon}</span>
        <span>${r.label}</span>
      </a>
    `).join('');
  }
  const mob = document.getElementById('mobile-nav');
  if (mob) {
    mob.innerHTML = ROUTES.filter((r) => r.mobile).map((r) => `
      <a class="mnav-btn ${r.id === currentRoute.id ? 'active' : ''}" href="${r.hash}" style="text-decoration:none">
        <span>${r.icon}</span>
        <span>${r.label.split(' ')[0]}</span>
      </a>
    `).join('');
  }
  const activeTheme = getState().theme;
  document.querySelectorAll('[data-set-theme]').forEach((btn) => {
    btn.classList.toggle('active', btn.getAttribute('data-set-theme') === activeTheme);
  });
}

function navigate() {
  currentRoute = resolveRoute();
  renderNav();
  const root = document.getElementById('view-root');
  if (root) {
    currentRoute.render(root);
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
}

async function refreshServerBadge() {
  const dot = document.getElementById('server-dot');
  const label = document.getElementById('server-status-label');
  const health = await checkBackendHealth();
  if (dot) {
    dot.classList.toggle('ok', health.ok);
    dot.classList.toggle('warn', !health.ok);
  }
  if (label) {
    label.textContent = health.ok ? 'Server online' : 'Offline · Configure';
  }
  if (health.ok) syncRemotePartners();
}

function openServerSettingsModal() {
  const cur = getApiBaseUrl();
  openModal({
    title: 'Backend Server Settings',
    bodyHtml: `
      <p style="margin:0 0 12px;font-size:13.5px;color:var(--muted)">
        Point Inkframe Web &amp; Android to the same Render or local server URL to share Community posts, RSS/Podcast streaming, and digital partner commission tags.
      </p>
      <form id="srv-form" style="display:flex;flex-direction:column;gap:10px">
        <label style="font-size:12px;font-weight:700">Server URL
          <input class="input" name="url" value="${esc(cur)}" placeholder="https://inkframe-api.onrender.com" />
        </label>
        <div style="display:flex;gap:8px;justify-content:flex-end">
          <button type="button" class="btn btn-secondary btn-sm" id="srv-reset">Auto-detect</button>
          <button type="submit" class="btn btn-primary btn-sm">Save &amp; Test</button>
        </div>
      </form>
    `,
    onMount: (slot, close) => {
      slot.querySelector('#srv-reset')?.addEventListener('click', () => {
        setApiBaseUrl('');
        toast('Reset to automatic server detection.');
        close();
        refreshServerBadge();
        if (currentRoute.id === 'community') navigate();
      });
      slot.querySelector('#srv-form')?.addEventListener('submit', async (e) => {
        e.preventDefault();
        const url = String(new FormData(e.target).get('url') || '').trim();
        setApiBaseUrl(url);
        close();
        await refreshServerBadge();
        toast('Server URL updated.');
        if (currentRoute.id === 'community') navigate();
      });
    },
  });
}

function boot() {
  applyTheme(getState().theme);

  document.querySelectorAll('[data-set-theme]').forEach((btn) => {
    btn.addEventListener('click', () => {
      applyTheme(btn.getAttribute('data-set-theme'));
      renderNav();
    });
  });

  document.getElementById('mobile-theme-cycle')?.addEventListener('click', () => {
    const order = ['paper', 'midnight', 'oled'];
    const next = order[(order.indexOf(getState().theme) + 1) % order.length];
    applyTheme(next);
    renderNav();
  });

  document.getElementById('brand-home')?.addEventListener('click', () => { window.location.hash = '#/home'; });
  document.getElementById('mobile-brand-home')?.addEventListener('click', () => { window.location.hash = '#/home'; });
  document.getElementById('server-status-btn')?.addEventListener('click', openServerSettingsModal);
  document.getElementById('mobile-server-btn')?.addEventListener('click', openServerSettingsModal);

  initPlayerBar();
  initStickyNotes(() => currentRoute.label);

  window.addEventListener('hashchange', navigate);
  navigate();
  refreshServerBadge();

  if ('serviceWorker' in navigator && (location.protocol === 'https:' || location.hostname === 'localhost' || location.hostname === '127.0.0.1')) {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  }
}

boot();
