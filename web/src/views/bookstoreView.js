// 100% Digital-Only Bookstore + Indie Originals Creator Marketplace View.
import { CATALOGS } from '../../data/catalogs.js';
import { esc, initialsOf, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { buildDigitalOffers, fetchCreatorCatalog, searchStoreLive, trackReferralClick } from '../services/api.js?v=3';
import { getGrowthSnapshot, spendCoins } from '../services/growthEngine.js';
import { openCoinTopUpModal, openCreatorStudioModal, openIndieWorkReaderModal } from './proAndCreatorView.js?v=23';
import { getState, isWishlisted, toggleWishlist, updateState } from '../state.js?v=3';

let activeTab = 'book';
let activeCategory = 'All';
let searchQuery = '';
let liveResults = null;
let creatorWorks = null;
let creatorLoading = false;

export function renderBookstoreView(root, params) {
  creatorWorks = null;
  const reqTab = params?.get('tab')?.toLowerCase();
  if (reqTab && ['book', 'comic', 'audiobook', 'originals', 'wishlist'].includes(reqTab)) {
    activeTab = reqTab;
    activeCategory = 'All';
    liveResults = null;
  }

  async function ensureCreatorWorks(force = false) {
    if ((creatorWorks && !force) || creatorLoading) return;
    const mountRoute = window.location.hash.split('?')[0];
    creatorLoading = true;
    try {
      const data = await fetchCreatorCatalog();
      creatorWorks = data.works || [];
    } catch {
      creatorWorks = creatorWorks || [];
    } finally {
      creatorLoading = false;
      if (activeTab === 'originals' && root.isConnected && window.location.hash.split('?')[0] === mountRoute) paint();
    }
  }

  function categoriesFor(tab) {
    if (tab === 'wishlist' || tab === 'originals') return [];
    const items = CATALOGS.storeTitles.filter((t) => t.format === tab);
    return ['All', "Editor's Picks", ...new Set(items.map((t) => t.category))];
  }

  function currentList() {
    if (activeTab === 'wishlist') return getState().wishlist || [];
    if (activeTab === 'originals') return creatorWorks || [];
    if (liveResults) return liveResults;
    const base = CATALOGS.storeTitles.filter((t) => t.format === activeTab);
    if (activeCategory === "Editor's Picks") return base.slice(0, 6);
    return activeCategory === 'All' ? base : base.filter((t) => t.category === activeCategory);
  }

  function openSamplePreviewModal(item) {
    openModal({
      title: `Sample · ${item.title}`,
      bodyHtml: `
        <div class="bs-sample-prose">
          <div class="sample-eyebrow">${esc(item.format === 'audiobook' ? 'Opening Excerpt' : 'Chapter One Preview')} · ${esc(item.author)}</div>
          <p>${esc(item.description || 'Step inside the opening pages of this edition.')}</p>
          <blockquote>“Every enduring story opens a quiet door into another life—and asks only that you linger a little longer.”</blockquote>
          <p style="color:var(--muted);font-size:14px;font-family:var(--font-sans);margin-bottom:0">
            DRM-free digital edition · Ready for Inkframe Web, Android, and true Kobo KEPUB wireless sync.
          </p>
        </div>
        <div style="display:flex;justify-content:flex-end;gap:8px;flex-wrap:wrap">
          <button type="button" class="btn btn-secondary btn-sm" id="bs-sp-wish">${isWishlisted(item.id) ? 'Saved' : 'Save to Wishlist'}</button>
          <button type="button" class="btn btn-primary btn-sm" id="bs-sp-buy">Buy Digital</button>
        </div>
      `,
      onMount(slot, close) {
        slot.querySelector('#bs-sp-wish').onclick = () => {
          toggleWishlist(item);
          toast(isWishlisted(item.id) ? 'Saved to Wishlist.' : 'Removed from Wishlist.');
          slot.querySelector('#bs-sp-wish').textContent = isWishlisted(item.id) ? 'Saved' : 'Save to Wishlist';
          paint();
        };
        slot.querySelector('#bs-sp-buy').onclick = () => {
          close();
          openBuyModal(item);
        };
      },
    });
  }

  function openBuyModal(item) {
    const s = getState();
    const offers = buildDigitalOffers(item, s.region);
    openModal({
      title: item.title,
      bodyHtml: `
        <p style="margin:0 0 10px;font-size:13.5px;color:var(--muted)">${esc(item.author)} · ${esc(item.priceLabel || 'Digital Edition')}</p>
        <div class="cards-stack">
          ${offers.map((o) => `
            <a class="settings-row" href="${esc(o.url)}" target="_blank" rel="noopener" style="text-decoration:none;color:inherit">
              <div><div class="settings-row-title">${esc(o.partner || o.label)}</div><div class="settings-row-sub">${esc(o.subtitle || 'Digital edition')}</div></div>
              <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('arrowUpRight', 16)}</span>
            </a>
          `).join('')}
        </div>
      `,
    });
  }

  function paint() {
    const s = getState();
    const growth = getGrowthSnapshot();
    const list = currentList();
    const cats = categoriesFor(activeTab);
    const spotlight = (activeTab !== 'wishlist' && activeTab !== 'originals' && !liveResults && list.length) ? list[0] : null;
    if (activeTab === 'originals' && !creatorWorks && !creatorLoading) ensureCreatorWorks();

    root.innerHTML = `
      <div class="ribbon-note" style="flex-wrap:wrap;gap:6px">
        <span style="display:inline-flex;align-items:center;gap:6px">${iconSvg('store', 14)} Digital Bookstore · ${s.region === 'IN' ? 'India' : 'Global'}</span>
        <div style="display:flex;flex-wrap:wrap;gap:6px">
          <button type="button" class="btn btn-primary btn-sm" id="bs-coins-btn">${iconSvg('coins', 14)}<span>${growth.coins} Coins</span></button>
          <button type="button" class="btn btn-secondary btn-sm" id="bs-studio-btn">${iconSvg('edit', 14)}<span>Creator Studio</span></button>
          <button type="button" class="btn btn-secondary btn-sm" id="bs-region-toggle">${s.region === 'IN' ? 'Global' : 'India'}</button>
          <a class="btn btn-secondary btn-sm" href="#/free-library">${iconSvg('globe', 14)}<span>Free Library</span></a>
        </div>
      </div>

      <div class="tabs-row">
        <button type="button" class="tab-btn ${activeTab === 'originals' ? 'active' : ''}" data-bs-tab="originals">Indie Originals</button>
        <button type="button" class="tab-btn ${activeTab === 'book' ? 'active' : ''}" data-bs-tab="book">eBooks</button>
        <button type="button" class="tab-btn ${activeTab === 'comic' ? 'active' : ''}" data-bs-tab="comic">Comics &amp; Manga</button>
        <button type="button" class="tab-btn ${activeTab === 'audiobook' ? 'active' : ''}" data-bs-tab="audiobook">Audiobooks</button>
        <button type="button" class="tab-btn ${activeTab === 'wishlist' ? 'active' : ''}" data-bs-tab="wishlist">Wishlist (${(s.wishlist || []).length})</button>
      </div>

      ${activeTab === 'originals' ? `
        <div class="pro-hero-card" style="margin-bottom:14px">
          <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
            <div>
              <div class="pro-eyebrow" style="display:inline-flex;align-items:center;gap:5px">${iconSvg('sparkles', 13)} INDIE ORIGINALS · 85% CREATOR PAYOUT</div>
              <div style="font-size:13px;color:var(--muted);margin-top:4px">Chapter 1 is always free. Unlock early chapters, sponsor a Club Bundle, or publish your own series.</div>
            </div>
            <button type="button" class="btn btn-primary btn-sm" id="bs-orig-publish">${iconSvg('plus', 14)}<span>Publish</span></button>
          </div>
        </div>
        <div class="cards-stack">
          ${creatorLoading && !list.length ? '<div class="loading-shell">Loading Indie Originals…</div>' : list.map((work, idx) => {
            const chapters = work.chapters || [];
            const lockedCh = chapters.find((c) => !c.unlocked && c.coinCost > 0 && !growth.unlockedChapters[`${work.id}:${c.id}`]);
            const bundleCost = Math.max(20, Math.round((lockedCh?.coinCost || 10) * 4));
            const badge = work.publishedByMe ? 'Your Original' : lockedCh ? `Ch. 1 Free · Early Access ${lockedCh.coinCost} coins` : 'All Chapters Unlocked';
            return `
              <article class="media-card">
                <div class="cover-box" style="background:linear-gradient(135deg,${esc(work.accentColor || '#1D4D3A')},#111827)">
                  <span>${esc(initialsOf(work.title))}</span>
                </div>
                <div class="card-body">
                  <h3 class="card-title">${esc(work.title)}</h3>
                  <div class="card-author">${esc(work.author)} · ${esc(work.genre)}</div>
                  <div class="card-meta tabular">${esc(badge)} · ${Number(work.reads || 0).toLocaleString()} reads · ${work.tipsCoins || 0} tips</div>
                  <p class="card-desc">${esc(work.synopsis)}</p>
                  <div class="card-actions">
                    <button type="button" class="btn btn-primary btn-sm" data-orig-read="${idx}">${iconSvg('book', 14)}<span>Read / Unlock</span></button>
                    <button type="button" class="btn btn-secondary btn-sm" data-orig-bundle="${idx}" data-bundle-cost="${bundleCost}">${iconSvg('users', 14)}<span>Club Bundle (${bundleCost})</span></button>
                    <span class="indie-rev-pill">85% Creator Payout</span>
                  </div>
                </div>
              </article>
            `;
          }).join('') || '<div class="loading-shell">No Indie Originals available right now.</div>'}
        </div>
      ` : `
        ${activeTab !== 'wishlist' ? `
          <form class="search-row" id="bs-search-form">
            <input class="input" id="bs-search-input" value="${esc(searchQuery)}" placeholder="Search eBooks, manga &amp; audiobooks…" />
            <button type="submit" class="btn btn-primary">Search</button>
            ${liveResults ? `<button type="button" class="btn btn-secondary" id="bs-clear">Clear</button>` : ''}
          </form>
          <div class="chips-row">
            ${cats.map((c) => `<button type="button" class="chip ${!liveResults && activeCategory === c ? 'active' : ''}" data-bs-cat="${esc(c)}">${esc(c)}</button>`).join('')}
          </div>
        ` : ''}

        ${spotlight ? (() => {
          const spColor = spotlight.format === 'comic' ? 'var(--comics)' : spotlight.format === 'audiobook' ? 'var(--audio)' : 'var(--books)';
          return `
            <article class="bs-spotlight">
              <div class="bs-spotlight-art" style="background:linear-gradient(135deg,${spColor},#111827)">
                <span>${esc(initialsOf(spotlight.title))}</span>
                ${spotlight.coverUrl ? `<img src="${esc(spotlight.coverUrl)}" alt="" onerror="this.remove()" />` : ''}
              </div>
              <div class="bs-spotlight-body">
                <div class="bs-spotlight-eyebrow">${iconSvg('starFilled', 12)} Editor's Spotlight</div>
                <h2 class="bs-spotlight-title">${esc(spotlight.title)}</h2>
                <div class="bs-spotlight-meta">${esc(spotlight.author)}${spotlight.priceLabel ? ` · ${esc(spotlight.priceLabel)}` : ''}</div>
                <p class="bs-spotlight-desc">${esc(spotlight.description)}</p>
                <div class="card-actions">
                  <button type="button" class="btn btn-primary btn-sm" id="bs-spot-buy">Buy Digital</button>
                  <button type="button" class="btn btn-secondary btn-sm" id="bs-spot-sample">${iconSvg('eye', 14)}<span>Read Sample</span></button>
                </div>
              </div>
            </article>
          `;
        })() : ''}

        <div class="cards-stack">
          ${list.map((item, idx) => {
            const saved = isWishlisted(item.id);
            const color = item.format === 'comic' ? 'var(--comics)' : item.format === 'audiobook' ? 'var(--audio)' : 'var(--books)';
            const meta = [item.category, item.priceLabel, item.ratingLabel, item.releaseYear].filter(Boolean).join(' · ');
            return `
              <article class="media-card">
                <div class="cover-box" style="background:linear-gradient(135deg,${color},#1f2937)">
                  <span>${esc(initialsOf(item.title))}</span>
                  ${item.coverUrl ? `<img src="${esc(item.coverUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
                </div>
                <div class="card-body">
                  <h3 class="card-title">${esc(item.title)}</h3>
                  <div class="card-author">${esc(item.author)}</div>
                  <div class="card-meta tabular">${esc(meta)}</div>
                  <p class="card-desc">${esc(item.description)}</p>
                  <div class="card-actions">
                    <button type="button" class="btn btn-primary btn-sm" data-buy-idx="${idx}">Buy Digital</button>
                    <button type="button" class="btn btn-secondary btn-sm" data-sample-idx="${idx}">Sample</button>
                    <button type="button" class="btn btn-secondary btn-sm" data-wish-idx="${idx}">${iconSvg(saved ? 'bookmark' : 'heart', 13)}<span>${saved ? 'Saved' : 'Save'}</span></button>
                  </div>
                </div>
              </article>
            `;
          }).join('') || `<div class="loading-shell">${activeTab === 'wishlist' ? 'Your wishlist is empty.' : 'No titles found.'}</div>`}
        </div>
      `}
    `;

    root.querySelector('#bs-coins-btn')?.addEventListener('click', () => openCoinTopUpModal());
    const openStudio = () => openCreatorStudioModal();
    root.querySelector('#bs-studio-btn')?.addEventListener('click', openStudio);
    root.querySelector('#bs-orig-publish')?.addEventListener('click', openStudio);
    root.querySelector('#bs-spot-buy')?.addEventListener('click', () => spotlight && openBuyModal(spotlight));
    root.querySelector('#bs-spot-sample')?.addEventListener('click', () => spotlight && openSamplePreviewModal(spotlight));
    root.querySelectorAll('[data-sample-idx]').forEach((b) => {
      b.onclick = () => {
        const item = list[Number(b.getAttribute('data-sample-idx'))];
        if (item) openSamplePreviewModal(item);
      };
    });
    root.querySelectorAll('[data-orig-read]').forEach((b) => {
      b.onclick = () => {
        const w = list[Number(b.getAttribute('data-orig-read'))];
        if (!w) return;
        openIndieWorkReaderModal(w);
      };
    });
    root.querySelectorAll('[data-orig-bundle]').forEach((b) => {
      b.onclick = () => {
        const w = list[Number(b.getAttribute('data-orig-bundle'))];
        const cost = Number(b.getAttribute('data-bundle-cost')) || 40;
        if (!w) return;
        const res = spendCoins(cost, `Club Bundle: ${w.title} (5 copies)`);
        if (!res.ok) {
          toast(`Need ${cost} coins for a 5-copy Club Bundle.`);
          return;
        }
        const bundleCode = `CLUB-${Math.random().toString(36).slice(2, 8).toUpperCase()}`;
        toast(`Club Bundle ready! Share code ${bundleCode}`);
        openModal({
          title: 'Club Bundle Sponsored',
          bodyHtml: `
            <p class="ereader-note" style="margin-bottom:12px">You sponsored <strong>5 digital copies</strong> of <strong>${esc(w.title)}</strong> (20% Club discount · 85% goes directly to ${esc(w.author)}).</p>
            <div class="ref-code-box"><strong>${esc(bundleCode)}</strong><button type="button" class="btn btn-primary btn-sm" id="cb-copy">Copy Code</button></div>
          `,
          onMount(slot) {
            slot.querySelector('#cb-copy').onclick = () => {
              navigator.clipboard?.writeText(bundleCode).catch(() => {});
              toast(`Copied ${bundleCode}`);
            };
          },
        });
        paint();
      };
    });
    root.querySelector('#bs-region-toggle')?.addEventListener('click', () => {
      updateState((st) => { st.region = st.region === 'IN' ? 'US' : 'IN'; });
      paint();
    });
    root.querySelectorAll('[data-bs-tab]').forEach((b) => {
      b.onclick = () => { activeTab = b.getAttribute('data-bs-tab'); activeCategory = 'All'; liveResults = null; searchQuery = ''; paint(); };
    });
    root.querySelectorAll('[data-bs-cat]').forEach((b) => {
      b.onclick = () => { activeCategory = b.getAttribute('data-bs-cat'); liveResults = null; searchQuery = ''; paint(); };
    });
    root.querySelector('#bs-clear')?.addEventListener('click', () => { liveResults = null; searchQuery = ''; paint(); });
    root.querySelector('#bs-search-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      searchQuery = (root.querySelector('#bs-search-input')?.value || '').trim();
      if (searchQuery.length < 2) { liveResults = null; paint(); return; }
      toast(`Searching “${searchQuery}”…`);
      liveResults = await searchStoreLive(searchQuery, activeTab === 'wishlist' ? 'book' : activeTab).catch(() => []);
      paint();
    });
    root.querySelectorAll('[data-buy-idx]').forEach((b) => {
      b.onclick = () => openBuyModal(list[Number(b.getAttribute('data-buy-idx'))]);
    });
    root.querySelectorAll('[data-wish-idx]').forEach((b) => {
      b.onclick = () => {
        const added = toggleWishlist(list[Number(b.getAttribute('data-wish-idx'))]);
        toast(added ? 'Saved to Wishlist.' : 'Removed from Wishlist.');
        paint();
      };
    });
  }

  function openBuyModal(item) {
    const offers = buildDigitalOffers(item);
    openModal({
      title: item.title,
      bodyHtml: `
        <div style="font-size:13px;color:var(--accent);font-weight:600;margin-bottom:6px">${esc(item.author)}</div>
        <p style="font-size:13px;color:var(--muted);margin:0 0 12px">${esc(item.description)}</p>
        <div class="cards-stack" style="margin-bottom:12px">
          ${offers.map((o) => `
            <a class="settings-row" href="${esc(o.url)}" target="_blank" rel="noopener" data-ref-partner="${esc(o.id)}" style="text-decoration:none;color:inherit">
              <div><div class="settings-row-title">${esc(o.name)}</div><div class="settings-row-sub">${esc(o.sub)}</div></div>
              <span style="color:var(--accent);font-weight:700">Open ›</span>
            </a>
          `).join('')}
        </div>
        <p style="font-size:11.5px;color:var(--muted);margin:0">Affiliate disclosure: Inkframe may earn a small commission from partner digital links, at no extra cost to you.</p>
      `,
      onMount: (slot) => {
        slot.querySelectorAll('[data-ref-partner]').forEach((a) => {
          a.addEventListener('click', () => trackReferralClick(a.getAttribute('data-ref-partner')));
        });
      },
    });
  }

  paint();
}
