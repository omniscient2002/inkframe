// Exact 1:1 port of Android Inkframe's LibraryHomeView.kt!
import { CATALOGS } from '../../data/catalogs.js';
import { esc } from '../config.js';
import { iconSvg } from '../icons.js';
import { applyCurrentAppearance, getState, localShelfFiles } from '../state.js?v=2';
import { blendHex, readableOn, tileStyleForCategory } from '../theme.js';

export function renderHomeView(root) {
  const s = getState();
  const palette = applyCurrentAppearance();

  // Exact Android 8 category tiles in exact LibrarySearchKind order (excluding ALL & NOTES):
  // Comics(0), Books(1), Audiobooks(2), Music(3), Videos(4), Podcasts(2), Radio(3), Feeds(5)
  const categories = [
    { label: 'Comics', icon: 'pages', catIdx: 0, count: localShelfFiles.comics.length, route: '#/comics' },
    { label: 'Books', icon: 'book', catIdx: 1, count: localShelfFiles.books.length, route: '#/books' },
    { label: 'Audiobooks', icon: 'headphones', catIdx: 2, count: localShelfFiles.audiobooks.length, route: '#/audiobooks' },
    { label: 'Music', icon: 'note', catIdx: 3, count: localShelfFiles.music.length, route: '#/music' },
    { label: 'Videos', icon: 'video', catIdx: 4, count: localShelfFiles.videos.length, route: '#/videos' },
    { label: 'Podcasts', icon: 'podcast', catIdx: 2, count: CATALOGS.podcasts.length, route: '#/podcasts' },
    { label: 'Radio', icon: 'radio', catIdx: 3, count: CATALOGS.radios.length, route: '#/radio' },
    { label: 'Feeds', icon: 'feed', catIdx: 5, count: CATALOGS.feeds.length, route: '#/feeds' },
  ];

  // Discovery strip exact Android blending (BOOKS marker for Free Library, COMICS marker for Bookstore)
  const flFill = blendHex(palette.surface, palette.preset.cats[1], palette.light ? 0.16 : 0.22);
  const flFg = readableOn(flFill);
  const bsFill = blendHex(palette.surface, palette.preset.cats[0], palette.light ? 0.16 : 0.22);
  const bsFg = readableOn(bsFill);

  const recent = s.recentItem;
  const totalLocal = localShelfFiles.comics.length + localShelfFiles.books.length + localShelfFiles.audiobooks.length + localShelfFiles.music.length + localShelfFiles.videos.length;

  root.innerHTML = `
    <h1 class="home-heading">Library</h1>

    <div class="ribbon-strip">
      ${s.activity.streakDays > 0 ? `<a class="ribbon-pill highlight" href="#/activity">🔥 ${s.activity.streakDays}d streak</a>` : ''}
      ${s.activity.focusMinutesToday > 0 ? `<a class="ribbon-pill" href="#/focus">⏱ ${s.activity.focusMinutesToday}m focused</a>` : ''}
      <a class="ribbon-pill" href="#/feeds">📰 ${CATALOGS.feeds.length} feeds</a>
      ${s.notes.length > 0 ? `<button type="button" class="ribbon-pill" id="home-notes-pill">✎ ${s.notes.length} notes</button>` : ''}
    </div>

    ${recent ? `
      <a class="continue-hero" href="${esc(recent.route || '#/home')}" style="text-decoration:none">
        <div class="continue-art">
          ${iconSvg(recent.kind === 'comics' ? 'pages' : recent.kind === 'radio' ? 'radio' : 'book', 30)}
        </div>
        <div style="flex:1;min-width:0">
          <div class="continue-label">Continue</div>
          <div class="continue-title">${esc(recent.title)}</div>
          <div class="continue-sub">${esc(recent.subtitle || recent.kind || '')}</div>
        </div>
      </a>
    ` : `
      <div class="empty-home-card">
        <p>${totalLocal === 0 ? 'Add files to your library.' : 'Start a title to see it here.'}</p>
        <button type="button" class="text-link-btn" id="home-import-btn">Import files</button>
      </div>
    `}

    <!-- EXACT 3-Column Colored Category Grid -->
    <div class="cat-grid-3">
      ${categories.map((c) => {
        const { fill, fg } = tileStyleForCategory(palette, c.catIdx);
        return `
          <a class="cat-tile" href="${c.route}" style="background:${fill};color:${fg};text-decoration:none">
            ${c.count > 0 ? `<span class="cat-tile-count">${c.count}</span>` : ''}
            <span class="cat-tile-icon">${iconSvg(c.icon, 24)}</span>
            <span class="cat-tile-label">${esc(c.label)}</span>
          </a>
        `;
      }).join('')}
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
}
