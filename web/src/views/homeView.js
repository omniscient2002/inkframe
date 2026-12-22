// Exact Pixel-for-Pixel port of Android Inkframe's LibraryHomeView.kt (3-3-2 grid, cover fades, Continue card)!
import { CATALOGS } from '../../data/catalogs.js';
import { esc, openModal } from '../config.js';
import { activitySummary } from '../services/activityClock.js';
import { getFeedsSummary } from '../services/feedsEngine.js';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { getRewardsSnapshot, getSurprisePick } from '../services/rewardsEngine.js';
import { getGrowthSnapshot } from '../services/growthEngine.js';
import { openDailySparkModal } from './activityView.js?v=3';
import { openCoinTopUpModal, openPersonalizePlanModal, openReferralModal } from './proAndCreatorView.js?v=17';
import { getActiveFocusTimer } from './focusAndShelfView.js?v=12';
import { iconSvg } from '../icons.js?v=3';
import { applyCurrentAppearance, getState, localShelfFiles } from '../state.js?v=3';
import { blendHex, readableOn, tileStyleForCategory } from '../theme.js?v=3';

const WAVEFORM_SVG = `<svg viewBox="0 0 80 60" width="76" height="58" aria-hidden="true" style="opacity:0.22"><rect x="6" y="22" width="4" height="16" rx="2" fill="currentColor"/><rect x="15" y="14" width="4" height="32" rx="2" fill="currentColor"/><rect x="24" y="6" width="4" height="48" rx="2" fill="currentColor"/><rect x="33" y="18" width="4" height="24" rx="2" fill="currentColor"/><rect x="42" y="10" width="4" height="40" rx="2" fill="currentColor"/><rect x="51" y="16" width="4" height="28" rx="2" fill="currentColor"/><rect x="60" y="22" width="4" height="16" rx="2" fill="currentColor"/></svg>`;

export function renderHomeView(root, params) {
  const s = getState();
  const { streak: rawStreak } = activitySummary();
  const rw = getRewardsSnapshot();
  const growth = getGrowthSnapshot();
  const streak = Math.max(rawStreak, rw.streak);
  const feedsSummary = getFeedsSummary();
  const focusTimer = getActiveFocusTimer();
  const palette = applyCurrentAppearance();
  const neutralTiles = palette.preset.id === 'MONOCHROME';

  // Exact Android 3-3-2 rows matching kinds.chunked(3) in LibraryHomeView.kt!
  const rows = [
    [
      { label: 'Comics', icon: 'pages', catIdx: 0, count: localShelfFiles.comics.length, route: '#/comics', artUrl: '' },
      { label: 'Books', icon: 'book', catIdx: 1, count: localShelfFiles.books.length, route: '#/books', artUrl: '' },
      { label: 'Audiobooks', icon: 'headphones', catIdx: 2, count: localShelfFiles.audiobooks.length, route: '#/audiobooks', waveform: true },
    ],
    [
      { label: 'Music', icon: 'note', catIdx: 3, count: localShelfFiles.music.length, route: '#/music', artUrl: '' },
      { label: 'Videos', icon: 'video', catIdx: 4, count: localShelfFiles.videos.length, route: '#/videos', artUrl: '' },
      { label: 'Podcasts', icon: 'podcast', catIdx: 2, count: CATALOGS.podcasts.length, route: '#/podcasts', artUrl: CATALOGS.podcasts.find((show) => show.imageUrl)?.imageUrl || '' },
    ],
    [
      { label: 'Radio', icon: 'radio', catIdx: 3, count: 0, route: '#/radio', artUrl: '' },
      { label: 'Feeds', icon: 'feed', catIdx: 5, count: feedsSummary.unreadCount > 0 ? feedsSummary.unreadCount : feedsSummary.sourceCount, route: '#/feeds', artUrl: '' },
    ],
  ];

  const flFill = neutralTiles ? blendHex(palette.bg, palette.ink, 0.17) : blendHex(palette.surface, palette.preset.cats[1], palette.light ? 0.16 : 0.22);
  const flFg = readableOn(flFill);
  const bsFill = neutralTiles ? blendHex(palette.bg, palette.ink, 0.19) : blendHex(palette.surface, palette.preset.cats[0], palette.light ? 0.16 : 0.22);
  const bsFg = readableOn(bsFill);

  const findFile = (item) => Object.values(localShelfFiles).flat().find((file) => file.id === item?.localId);
  const history = (s.recentItems.length ? s.recentItems : [s.recentItem])
    .filter((item) => item && (!item.localId || findFile(item)));
  const recent = history[0];
  const bindRecent = (link, item, close) => {
    const file = findFile(item);
    link.addEventListener('click', (event) => {
      close?.();
      if (!file) return;
      event.preventDefault();
      openShelfEntry(file);
    });
  };

  const pct = typeof recent?.progress === 'number' ? recent.progress : null;

  root.innerHTML = `
    <h1 class="home-heading">Library</h1>

    <div class="ribbon-strip">
      <a class="ribbon-pill highlight" href="#/activity">⭐ Lv ${rw.rank.level} · ${rw.rank.xp} XP</a>
      ${streak > 0 ? `<a class="ribbon-pill highlight" href="#/activity">🔥 ${streak}d${rw.shields > 0 ? ` · 🛡️${rw.shields}` : ''}</a>` : ''}
      <a class="ribbon-pill ${rw.dailyQuests.chestReady ? 'highlight' : ''}" href="#/activity">${rw.dailyQuests.chestReady ? '🎁 Chest ready!' : `🎯 ${rw.dailyQuests.completedCount}/${rw.dailyQuests.quests.length} quests`}</a>
      ${!growth.onboarding.completed
        ? `<button type="button" class="ribbon-pill highlight" id="home-plan-pill">🧭 Personalize (+50 🪙)</button>`
        : `<button type="button" class="ribbon-pill" id="home-coins-pill">🪙 ${growth.coins}</button>`}
      <a class="ribbon-pill ${growth.proActive ? 'highlight' : ''}" href="#/pro">${growth.proActive ? '👑 Pro' : '✨ Pro'}</a>
      <button type="button" class="ribbon-pill" id="home-spark-pill">✨ Daily Spark</button>
      <a class="ribbon-pill" href="#/feeds">📰 ${feedsSummary.unreadCount > 0 ? `${feedsSummary.unreadCount} unread` : `${feedsSummary.sourceCount} feeds`}</a>
      <button type="button" class="ribbon-pill" id="home-surprise-pill">🎲 Surprise</button>
      ${s.notes.length > 0 ? `<a class="ribbon-pill" href="#/notes" id="home-notes-pill">✎ ${s.notes.length} ${s.notes.length === 1 ? 'note' : 'notes'}</a>` : ''}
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
            const fill = neutralTiles ? blendHex(palette.bg, palette.ink, 0.21) : tileStyleForCategory(palette, c.catIdx).fill;
            const fg = readableOn(fill);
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
        <div class="discover-sub">Books · Comics · Audio · Music · Video</div>
      </a>
      <a class="discover-tile" href="#/bookstore" style="background:${bsFill};color:${bsFg};text-decoration:none">
        <div class="discover-top">
          <span class="discover-title">Bookstore</span>
          <span class="discover-cta">Shop ›</span>
        </div>
        <div class="discover-sub">Latest books &amp; manga</div>
      </a>
    </div>

    ${focusTimer ? `
      <a class="live-focus-pill" href="#/focus" id="home-live-focus">
        <span id="home-live-focus-text">⏱ Deep Focus · ${focusTimer.clock} left</span>
        <span class="live-focus-open">Open ›</span>
      </a>
    ` : ''}

    <!-- EXACT 4-Item Utility Row -->
    <div class="utility-row-4">
      <a class="utility-btn" href="#/focus">Focus</a>
      <a class="utility-btn" href="#/collections">Collections</a>
      <a class="utility-btn" href="#/shared">eReaders</a>
      <a class="utility-btn" href="#/settings">Settings</a>
    </div>
  `;

  root.querySelector('#home-import-btn')?.addEventListener('click', () => {
    document.getElementById('tb-import')?.click();
  });
  root.querySelector('#home-notes-pill')?.addEventListener('click', () => {
    document.getElementById('sticky-fab')?.click();
  });
  root.querySelector('#home-plan-pill')?.addEventListener('click', () => {
    openPersonalizePlanModal(() => renderHomeView(root));
  });
  root.querySelector('#home-coins-pill')?.addEventListener('click', () => {
    openCoinTopUpModal(() => renderHomeView(root));
  });
  if (params?.get('ref')) {
    setTimeout(() => openReferralModal(() => renderHomeView(root)), 120);
  }
  root.querySelector('#home-spark-pill')?.addEventListener('click', () => {
    openDailySparkModal(() => renderHomeView(root));
  });
  root.querySelector('#home-surprise-pill')?.addEventListener('click', () => {
    let pick = getSurprisePick();
    openModal({
      title: '🎲 Surprise Pick',
      bodyHtml: '<div id="surprise-slot"></div>',
      onMount(slot, close) {
        function paintPick() {
          slot.innerHTML = `
            <div class="activity-card" style="display:grid;gap:8px;margin-bottom:12px">
              <strong style="font-size:17px">${esc(pick.label)}</strong>
              <p style="margin:0;color:var(--muted);font-size:14px">${esc(pick.subtitle)}</p>
            </div>
            <div style="display:flex;justify-content:flex-end;gap:8px">
              <button type="button" class="btn btn-secondary btn-sm" id="sp-reroll">🎲 Another</button>
              <button type="button" class="btn btn-primary btn-sm" id="sp-open">Open ›</button>
            </div>
          `;
          slot.querySelector('#sp-reroll').onclick = () => {
            const prev = pick.route;
            for (let i = 0; i < 4; i++) {
              const candidate = getSurprisePick();
              if (candidate.route !== prev) { pick = candidate; break; }
            }
            paintPick();
          };
          slot.querySelector('#sp-open').onclick = () => {
            close();
            window.location.hash = pick.route;
          };
        }
        paintPick();
      },
    });
  });
  if (focusTimer) {
    const tick = setInterval(() => {
      const txt = root.querySelector('#home-live-focus-text');
      if (!txt || !root.isConnected) { clearInterval(tick); return; }
      const live = getActiveFocusTimer();
      if (!live) {
        txt.textContent = '✓ Deep Focus complete!';
        clearInterval(tick);
      } else {
        txt.textContent = `⏱ Deep Focus · ${live.clock} left`;
      }
    }, 1000);
  }
  if (recent) bindRecent(root.querySelector('.continue-hero'), recent);
  root.querySelector('#home-continue-list')?.addEventListener('click', () => {
    openModal({
      title: 'Continue',
      bodyHtml: `
        <div class="cards-stack">
          ${history.map((item, index) => `
            <a class="settings-row" data-recent-index="${index}" href="${esc(item.route || '#/books')}" style="text-decoration:none;color:inherit">
              <div><div class="settings-row-title">${esc(item.title)}</div><div class="settings-row-sub">${esc(item.subtitle || '')}</div></div>
              <span style="color:var(--accent);font-weight:700">›</span>
            </a>`).join('')}
        </div>
      `,
      onMount(slot, close) {
        slot.querySelectorAll('[data-recent-index]').forEach((link) => bindRecent(link, history[Number(link.dataset.recentIndex)], close));
      },
    });
  });
}
