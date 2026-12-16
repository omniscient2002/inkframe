// Inkframe Web Home Hub — mirrors Android's LibraryHomeView cleanly across desktop & mobile.
import { CATALOGS } from '../../data/catalogs.js';
import { esc } from '../config.js';
import { getState } from '../state.js';

export function renderHomeView(root) {
  const s = getState();
  const recent = s.recentItem;
  const tiles = [
    { icon: '📚', label: 'My Shelf', sub: 'Drop EPUB, CBZ, PDF, MP3', count: 'Local', route: '#/shelf' },
    { icon: '🎙️', label: 'Podcasts', sub: 'Free global & Indian shows', count: `${CATALOGS.podcasts.length}`, route: '#/podcasts' },
    { icon: '📻', label: 'Live Radio', sub: '24 Indian + 57 global', count: `${CATALOGS.radios.length}`, route: '#/radio' },
    { icon: '📰', label: 'Daily Reading', sub: 'Science, Ideas, Tech, World', count: `${CATALOGS.feeds.length}`, route: '#/feeds' },
    { icon: '💬', label: 'Community', sub: 'Clubs, polls & discussions', count: 'Live', route: '#/community' },
    { icon: '⏱️', label: 'Deep Focus', sub: 'Pomodoro + ambient audio', count: s.focusMinutesToday ? `${s.focusMinutesToday}m` : 'Studio', route: '#/focus' },
  ];

  root.innerHTML = `
    <div class="page-head">
      <div>
        <h1 class="page-title">Library</h1>
        <p class="page-sub">Read, listen, discover &amp; connect — fast on both Web and Android.</p>
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <a class="btn btn-primary" href="#/free-library">Explore Free Library</a>
        <a class="btn btn-secondary" href="#/shelf">Open Local File</a>
      </div>
    </div>

    ${recent ? `
      <div class="hero-banner">
        <div>
          <div style="font-size:12px;font-weight:700;opacity:0.85;text-transform:uppercase;letter-spacing:0.8px">Continue · ${esc(recent.type)}</div>
          <h2>${esc(recent.title)}</h2>
          <p>${esc(recent.subtitle || 'Pick up right where you left off.')}</p>
        </div>
        <a class="btn btn-secondary" href="${esc(recent.route || '#/home')}">Resume ›</a>
      </div>
    ` : `
      <div class="hero-banner">
        <div>
          <h2>Welcome to Inkframe Web</h2>
          <p>${CATALOGS.freeBooks.length} free books, ${CATALOGS.freeComics.length} public-domain &amp; CC comics, ${CATALOGS.freeAudiobooks.length} audiobooks, ${CATALOGS.podcasts.length} podcasts, ${CATALOGS.radios.length} live radios, ${CATALOGS.feeds.length} daily feeds &amp; a 100% digital bookstore — zero bloat.</p>
        </div>
        <a class="btn btn-secondary" href="#/bookstore">Browse Store ›</a>
      </div>
    `}

    <div class="discover-row">
      <a class="discover-card" href="#/free-library" style="text-decoration:none;color:inherit">
        <div>
          <h3>Free Library</h3>
          <p>${CATALOGS.freeBooks.length} Books · ${CATALOGS.freeComics.length} Comics · ${CATALOGS.freeAudiobooks.length} Audiobooks</p>
        </div>
        <span class="discover-badge">All Free ›</span>
      </a>
      <a class="discover-card" href="#/bookstore" style="text-decoration:none;color:inherit">
        <div>
          <h3>Digital Bookstore</h3>
          <p>Latest eBooks, Comics &amp; Manga, Audiobooks — 100% digital</p>
        </div>
        <span class="discover-badge">Shop ›</span>
      </a>
    </div>

    <div class="tile-grid">
      ${tiles.map((t) => `
        <a class="cat-tile" href="${t.route}" style="text-decoration:none;color:inherit">
          <div class="cat-tile-top">
            <span class="cat-tile-icon">${t.icon}</span>
            <span class="cat-tile-count">${esc(t.count)}</span>
          </div>
          <div>
            <div class="cat-tile-label">${esc(t.label)}</div>
            <div class="cat-tile-sub">${esc(t.sub)}</div>
          </div>
        </a>
      `).join('')}
    </div>
  `;
}
