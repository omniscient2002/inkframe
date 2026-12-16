// Exact Pixel-for-Pixel port of Android Inkframe's LibraryHomeView.kt (3-3-2 grid, cover fades, Continue card)!
import { CATALOGS } from '../../data/catalogs.js';
import { esc, openModal } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { applyCurrentAppearance, getState, localShelfFiles } from '../state.js?v=3';
import { blendHex, readableOn, tileStyleForCategory } from '../theme.js?v=3';

const WAVEFORM_SVG = `<svg viewBox="0 0 80 60" width="76" height="58" aria-hidden="true" style="opacity:0.22"><rect x="6" y="22" width="4" height="16" rx="2" fill="currentColor"/><rect x="15" y="14" width="4" height="32" rx="2" fill="currentColor"/><rect x="24" y="6" width="4" height="48" rx="2" fill="currentColor"/><rect x="33" y="18" width="4" height="24" rx="2" fill="currentColor"/><rect x="42" y="10" width="4" height="40" rx="2" fill="currentColor"/><rect x="51" y="16" width="4" height="28" rx="2" fill="currentColor"/><rect x="60" y="22" width="4" height="16" rx="2" fill="currentColor"/></svg>`;

export function renderHomeView(root) {
  const s = getState();
  const palette = applyCurrentAppearance();

  // Exact Android 3-3-2 rows matching kinds.chunked(3) in LibraryHomeView.kt!
  const rows = [
    [
      { label: 'Comics', icon: 'pages', catIdx: 0, count: Math.max(localShelfFiles.comics.length, 0), route: '#/comics', artUrl: '' },
      { label: 'Books', icon: 'book', catIdx: 1, count: Math.max(localShelfFiles.books.length, 3), route: '#/books', artUrl: 'https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg' },
      { label: 'Audiobooks', icon: 'headphones', catIdx: 2, count: Math.max(localShelfFiles.audiobooks.length, 1), route: '#/audiobooks', waveform: true },
    ],
    [
      { label: 'Music', icon: 'note', catIdx: 3, count: localShelfFiles.music.length, route: '#/music', artUrl: '' },
      { label: 'Videos', icon: 'video', catIdx: 4, count: localShelfFiles.videos.length, route: '#/videos', artUrl: '' },
      { label: 'Podcasts', icon: 'podcast', catIdx: 2, count: CATALOGS.podcasts.length, route: '#/podcasts', artUrl: 'https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/79/d0/35/79d035ea-9043-b43e-7380-33cd47bd968b/mza_2606971010425550919.jpg/300x300bb.jpg' },
    ],
    [
      { label: 'Radio', icon: 'radio', catIdx: 3, count: 0, route: '#/radio', artUrl: '' },
      { label: 'Feeds', icon: 'feed', catIdx: 5, count: CATALOGS.feeds.length, route: '#/feeds', artUrl: '' },
    ],
  ];

  const flFill = blendHex(palette.surface, palette.preset.cats[1], palette.light ? 0.16 : 0.22);
  const flFg = readableOn(flFill);
  const bsFill = blendHex(palette.surface, palette.preset.cats[0], palette.light ? 0.16 : 0.22);
  const bsFg = readableOn(bsFill);

  const recent = s.recentItem;
  const pct = typeof recent?.progress === 'number' ? recent.progress : null;

  root.innerHTML = `
    <h1 class="home-heading">Library</h1>

    <div class="ribbon-strip">
      ${s.activity.streakDays > 0 ? `<a class="ribbon-pill highlight" href="#/activity">🔥 ${s.activity.streakDays}d streak</a>` : ''}
      ${s.activity.focusMinutesToday > 0 ? `<a class="ribbon-pill" href="#/focus">⏱ ${s.activity.focusMinutesToday}m focused</a>` : ''}
      <a class="ribbon-pill" href="#/feeds">📰 ${CATALOGS.feeds.length} feeds</a>
      ${s.notes.length > 0 ? `<button type="button" class="ribbon-pill" id="home-notes-pill">✎ ${s.notes.length} notes</button>` : ''}
    </div>

    ${recent ? `
      <a class="continue-hero" href="${esc(recent.route || '#/books')}" style="text-decoration:none">
        <div class="continue-art">
          ${recent.coverUrl ? `<img src="${esc(recent.coverUrl)}" alt="" onerror="this.remove()" />` : iconSvg('book', 30)}
        </div>
        <div style="flex:1;min-width:0">
          <div class="continue-label">Continue</div>
          <div class="continue-title">${esc(recent.title)}</div>
          ${pct !== null ? `
            <div class="continue-prog-row">
              <div class="continue-prog-track"><div class="continue-prog-fill" style="width:${pct}%"></div></div>
              <span class="continue-prog-pct">${pct}%</span>
            </div>
          ` : ''}
          <div class="continue-sub">${esc(recent.subtitle || recent.kind || '')}</div>
        </div>
      </a>
      <button type="button" class="continue-list-btn" id="home-continue-list">Continue list</button>
    ` : `
      <div class="empty-home-card">
        <p>Add files to your library.</p>
        <button type="button" class="text-link-btn" id="home-import-btn">Import files</button>
      </div>
    `}

    <!-- EXACT 3-3-2 Android Category Tile Rows -->
    <div class="cat-rows">
      ${rows.map((row) => `
        <div class="cat-row" style="grid-template-columns:repeat(${row.length}, 1fr)">
          ${row.map((c) => {
            const { fill, fg } = tileStyleForCategory(palette, c.catIdx);
            return `
              <a class="cat-tile" href="${c.route}" style="background:${fill};color:${fg};text-decoration:none">
                ${c.artUrl ? `
                  <div class="cat-tile-art-wrap">
                    <img src="${esc(c.artUrl)}" alt="" loading="lazy" onerror="this.parentElement.remove()" />
                    <div class="cat-tile-art-fade" style="background:linear-gradient(90deg, ${fill} 0%, transparent 100%)"></div>
                  </div>
                ` : ''}
                ${c.waveform ? `<div class="cat-tile-wave">${WAVEFORM_SVG}</div>` : ''}
                ${c.count > 0 ? `<span class="cat-tile-count">${c.count}</span>` : ''}
                <span class="cat-tile-icon">${iconSvg(c.icon, 24)}</span>
                <span class="cat-tile-label" style="text-shadow:0 0 6px ${fill}">${esc(c.label)}</span>
              </a>
            `;
          }).join('')}
        </div>
      `).join('')}
    </div>

    <!-- EXACT 2-Card Discovery Strip (Free Library + Bookstore) -->
    <div class="discover-strip-2">
      <a class="discover-tile" href="#/free-library" style="background:${flFill};color:${flFg};text-decoration:none">
        <div class="discover-top">
          <span class="discover-title">Free Library</span>
          <span class="discover-cta">Free ›</span>
        </div>
        <div class="discover-sub">Books · Comics · Audio</div>
      </a>
      <a class="discover-tile" href="#/bookstore" style="background:${bsFill};color:${bsFg};text-decoration:none">
        <div class="discover-top">
          <span class="discover-title">Bookstore</span>
          <span class="discover-cta">Shop ›</span>
        </div>
        <div class="discover-sub">Latest books &amp; manga</div>
      </a>
    </div>

    <!-- EXACT 4-Item Utility Row -->
    <div class="utility-row-4">
      <a class="utility-btn" href="#/focus">Focus</a>
      <a class="utility-btn" href="#/collections">Collections</a>
      <a class="utility-btn" href="#/shared">Shared</a>
      <a class="utility-btn" href="#/settings">Settings</a>
    </div>
  `;

  root.querySelector('#home-import-btn')?.addEventListener('click', () => {
    document.getElementById('global-import-input')?.click();
  });
  root.querySelector('#home-notes-pill')?.addEventListener('click', () => {
    document.getElementById('sticky-fab')?.click();
  });
  root.querySelector('#home-continue-list')?.addEventListener('click', () => {
    openModal({
      title: 'Continue',
      bodyHtml: `
        <div class="cards-stack">
          <a class="settings-row" href="#/free-library?tab=books" style="text-decoration:none;color:inherit">
            <div><div class="settings-row-title">Pride and Prejudice</div><div class="settings-row-sub">Books · Chapter 2 · 22%</div></div>
            <span style="color:var(--accent);font-weight:700">›</span>
          </a>
          <a class="settings-row" href="#/free-library?tab=books" style="text-decoration:none;color:inherit">
            <div><div class="settings-row-title">Alice's Adventures in Wonderland</div><div class="settings-row-sub">Books · Free Library</div></div>
            <span style="color:var(--accent);font-weight:700">›</span>
          </a>
          <a class="settings-row" href="#/podcasts" style="text-decoration:none;color:inherit">
            <div><div class="settings-row-title">99% Invisible</div><div class="settings-row-sub">Podcasts</div></div>
            <span style="color:var(--accent);font-weight:700">›</span>
          </a>
        </div>
      `,
    });
  });
}
