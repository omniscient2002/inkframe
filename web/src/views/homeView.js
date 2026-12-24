// Editorial Home Screen — Serene header, tonal Continue hero, bento category grid, discovery strip & utility dock.
import { CATALOGS } from '../../data/catalogs.js';
import { esc, openModal } from '../config.js';
import { isPlayStoreEdition } from '../edition.js?v=27';
import { activitySummary } from '../services/activityClock.js';
import { getFeedsSummary } from '../services/feedsEngine.js';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { getRewardsSnapshot, getSurprisePick } from '../services/rewardsEngine.js';
import { getGrowthSnapshot } from '../services/growthEngine.js?v=26';
import { openDailySparkModal } from './activityView.js?v=27';
import { openPersonalizePlanModal, openReferralModal } from './proAndCreatorView.js?v=26';
import { getActiveFocusTimer } from './focusAndShelfView.js?v=23';
import { iconSvg } from '../icons.js?v=23';
import { applyCurrentAppearance, getState, localShelfFiles } from '../state.js?v=26';
import { blendHex, readableOn, tileStyleForCategory } from '../theme.js?v=23';

const WAVEFORM_SVG = `<svg viewBox="0 0 80 60" width="76" height="58" aria-hidden="true" style="opacity:0.2"><rect x="6" y="22" width="4" height="16" rx="2" fill="currentColor"/><rect x="15" y="14" width="4" height="32" rx="2" fill="currentColor"/><rect x="24" y="6" width="4" height="48" rx="2" fill="currentColor"/><rect x="33" y="18" width="4" height="24" rx="2" fill="currentColor"/><rect x="42" y="10" width="4" height="40" rx="2" fill="currentColor"/><rect x="51" y="16" width="4" height="28" rx="2" fill="currentColor"/><rect x="60" y="22" width="4" height="16" rx="2" fill="currentColor"/></svg>`;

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
  const playStore = isPlayStoreEdition();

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
      { label: 'Feeds', icon: 'feed', catIdx: 5, count: feedsSummary.unreadCount > 0 ? feedsSummary.unreadCount : feedsSummary.sourceCount, badgeSuffix: feedsSummary.unreadCount > 0 ? ' unread' : '', route: '#/feeds', artUrl: '' },
    ],
  ];

  const flFill = neutralTiles
    ? blendHex(palette.surface, palette.ink, palette.dark ? 0.08 : 0.04)
    : blendHex(palette.surface, palette.preset.cats[1], palette.light ? 0.14 : 0.22);
  const flFg = readableOn(flFill);
  const bsFill = neutralTiles
    ? blendHex(palette.surface, palette.ink, palette.dark ? 0.10 : 0.06)
    : blendHex(palette.surface, palette.preset.cats[0], palette.light ? 0.14 : 0.22);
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
  const recentKind = String(recent?.kind || '').toLowerCase();
  const recentRoute = String(recent?.route || '').toLowerCase();
  const recentIsAudio = /radio|podcast|audio|music/.test(recentKind) || /^#\/(radio|podcast|audiobooks|music)/.test(recentRoute);
  const recentIsVideo = /video|film|cinema/.test(recentKind) || /^#\/(videos|film)/.test(recentRoute);
  const continueLabel = recentIsAudio ? 'Continue listening' : recentIsVideo ? 'Continue watching' : 'Continue reading';
  const continueIcon = recentIsAudio ? (recentRoute.startsWith('#/radio') ? 'radio' : 'headphones') : recentIsVideo ? 'video' : 'book';
  const questsText = rw.dailyQuests.chestReady
    ? 'Chest ready'
    : `${rw.dailyQuests.completedCount}/${rw.dailyQuests.quests.length} today`;

  root.innerHTML = `
    <div class="home-header-row">
      <h1 class="home-heading">Library</h1>
      ${playStore ? '' : `
      <a class="home-status-capsule" href="#/activity" aria-label="Reading progress and daily quests">
        <span class="status-ico">${iconSvg(streak > 0 ? 'flame' : 'star', 14)}</span>
        <span>${streak > 0 ? `${streak}d` : `Lv ${rw.rank.level}`}</span>
        <span class="status-sep">·</span>
        <span class="status-muted">Lv ${rw.rank.level}</span>
        <span class="status-sep">·</span>
        <span class="status-muted">${questsText}</span>
      </a>
      `}
    </div>

    ${focusTimer ? `
      <a class="home-live-pill" href="#/focus" id="home-live-focus">
        <span class="home-live-pill-left"><span class="home-live-dot" aria-hidden="true"></span><span id="home-live-focus-text">Focus session · ${focusTimer.clock} left</span></span>
        <span>Open ${iconSvg('chevron', 14)}</span>
      </a>
    ` : ''}

    ${recent ? `
      <a class="continue-hero" href="${esc(recent.route || '#/books')}" style="text-decoration:none">
        <div class="continue-art">
          ${recent.coverUrl ? `<img src="${esc(recent.coverUrl)}" alt="" onerror="this.remove()" />` : iconSvg(continueIcon, 28)}
        </div>
        <div style="flex:1;min-width:0">
          <div class="continue-label">${continueLabel}</div>
          <div class="continue-title">${esc(recent.title)}</div>
          ${pct !== null ? `
            <div class="continue-prog-row">
              <div class="continue-prog-track"><div class="continue-prog-fill" style="width:${pct}%"></div></div>
              <span class="continue-prog-pct">${pct}%</span>
            </div>
          ` : ''}
          <div class="continue-sub">${esc(recent.subtitle || recent.kind || '')}</div>
        </div>
        <span class="continue-resume-circle" aria-hidden="true">${iconSvg('play', 16)}</span>
      </a>
      ${history.length > 1 ? `<button type="button" class="continue-list-btn" id="home-continue-list">Recently opened ${iconSvg('chevron', 14)}</button>` : ''}
    ` : `
      <div class="empty-home-card">
        <span class="empty-home-eyebrow">${iconSvg('sparkles', 13)} Your quiet studio</span>
        <h2 class="empty-home-title">Your library is empty</h2>
        <p>Add books, comics, audiobooks, or music — or explore thousands of free classics.</p>
        <div class="empty-home-actions">
          <button type="button" class="btn btn-primary" id="home-import-btn">${iconSvg('plus', 15)}<span>Add files</span></button>
          <a class="btn btn-secondary" href="#/free-library">${iconSvg('globe', 15)}<span>Free Library</span></a>
        </div>
      </div>
    `}

    <div class="home-section-label">Shelves</div>
    <div class="cat-rows">
      ${rows.map((row) => `
        <div class="cat-row" style="grid-template-columns:repeat(${row.length}, 1fr)">
          ${row.map((c) => {
            const fill = neutralTiles
              ? blendHex(palette.surface, palette.ink, palette.dark ? 0.08 : 0.03)
              : tileStyleForCategory(palette, c.catIdx).fill;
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
                ${c.count > 0 ? `<span class="cat-tile-count">${c.count}${c.badgeSuffix || ''}</span>` : ''}
                <span class="cat-tile-icon">${iconSvg(c.icon, 18)}</span>
                <span class="cat-tile-label">${esc(c.label)}</span>
              </a>
            `;
          }).join('')}
        </div>
      `).join('')}
    </div>

    <div class="home-section-label">Discover</div>
    <div class="discover-strip-2" ${playStore ? 'style="grid-template-columns:1fr"' : ''}>
      <a class="discover-tile" href="#/free-library" style="background:${flFill};color:${flFg};text-decoration:none">
        <div class="discover-top">
          <span class="discover-title">${iconSvg('globe', 16)} Free Library</span>
          <span class="discover-cta">Free</span>
        </div>
        <div class="discover-sub">${playStore ? 'Public-domain books, comics, audiobooks &amp; cinema' : 'Classics, comics, audio &amp; cinema'}</div>
      </a>
      ${playStore ? '' : `
      <a class="discover-tile" href="#/bookstore" style="background:${bsFill};color:${bsFg};text-decoration:none">
        <div class="discover-top">
          <span class="discover-title">${iconSvg('store', 16)} Bookstore</span>
          <span class="discover-cta">Store</span>
        </div>
        <div class="discover-sub">New releases &amp; indie originals</div>
      </a>
      `}
    </div>

    <div class="utility-row-4">
      <a class="utility-btn" href="#/focus">${iconSvg('focus', 15)}<span>Focus</span></a>
      <a class="utility-btn" href="#/collections">${iconSvg('layers', 15)}<span>Collections</span></a>
      ${playStore
        ? `<a class="utility-btn" href="#/support">${iconSvg('heart', 15)}<span>Support</span></a>`
        : `<a class="utility-btn" href="#/shared">${iconSvg('tablet', 15)}<span>eReaders</span></a>`}
      <a class="utility-btn" href="#/settings">${iconSvg('settings', 15)}<span>Settings</span></a>
    </div>

    <div class="home-subtle-actions">
      ${playStore ? '' : `<button type="button" class="home-subtle-link" id="home-spark-pill">${iconSvg('sparkle', 13)} Daily Spark</button>`}
      <button type="button" class="home-subtle-link" id="home-surprise-pill">${iconSvg('shuffle', 13)} Surprise pick</button>
      ${!playStore && !growth.onboarding.completed
        ? `<button type="button" class="home-subtle-link" id="home-plan-pill">${iconSvg('compass', 13)} Personalize</button>`
        : ''}
      ${playStore ? '' : `<a class="home-subtle-link" href="#/pro">${iconSvg('crown', 13)} ${growth.proActive ? 'Pro active' : 'Inkframe Pro'}</a>`}
      ${s.notes.length > 0 ? `<a class="home-subtle-link" href="#/notes">${iconSvg('notes', 13)} ${s.notes.length} ${s.notes.length === 1 ? 'note' : 'notes'}</a>` : ''}
    </div>
  `;

  root.querySelector('#home-import-btn')?.addEventListener('click', () => {
    document.getElementById('tb-import')?.click();
  });
  root.querySelector('#home-plan-pill')?.addEventListener('click', () => {
    openPersonalizePlanModal(() => renderHomeView(root));
  });
  if (!playStore && params?.get('ref')) {
    setTimeout(() => openReferralModal(() => renderHomeView(root)), 120);
  }
  root.querySelector('#home-spark-pill')?.addEventListener('click', () => {
    openDailySparkModal(() => renderHomeView(root));
  });
  root.querySelector('#home-surprise-pill')?.addEventListener('click', () => {
    let pick = getSurprisePick();
    openModal({
      title: 'Surprise Pick',
      bodyHtml: '<div id="surprise-slot"></div>',
      onMount(slot, close) {
        function paintPick() {
          slot.innerHTML = `
            <div class="activity-card" style="display:grid;gap:6px;margin-bottom:14px">
              <strong style="font-size:17px">${esc(pick.label)}</strong>
              <p style="margin:0;color:var(--muted);font-size:14px">${esc(pick.subtitle)}</p>
            </div>
            <div style="display:flex;justify-content:flex-end;gap:8px">
              <button type="button" class="btn btn-secondary btn-sm" id="sp-reroll">${iconSvg('shuffle', 14)}<span>Another</span></button>
              <button type="button" class="btn btn-primary btn-sm" id="sp-open"><span>Open</span>${iconSvg('chevron', 14)}</button>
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
        txt.textContent = 'Focus session complete';
        clearInterval(tick);
      } else {
        txt.textContent = `Focus session · ${live.clock} left`;
      }
    }, 1000);
  }
  if (recent) bindRecent(root.querySelector('.continue-hero'), recent);
  root.querySelector('#home-continue-list')?.addEventListener('click', () => {
    openModal({
      title: 'Recently opened',
      bodyHtml: `
        <div class="cards-stack">
          ${history.map((item, index) => `
            <a class="settings-row" data-recent-index="${index}" href="${esc(item.route || '#/books')}" style="text-decoration:none;color:inherit">
              <div><div class="settings-row-title">${esc(item.title)}</div><div class="settings-row-sub">${esc(item.subtitle || '')}</div></div>
              <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
            </a>`).join('')}
        </div>
      `,
      onMount(slot, close) {
        slot.querySelectorAll('[data-recent-index]').forEach((link) => bindRecent(link, history[Number(link.dataset.recentIndex)], close));
      },
    });
  });
}
