// 100% Digital-Only Bookstore View — matches Android BookstoreActivity 1:1.
import { CATALOGS } from '../../data/catalogs.js';
import { esc, initialsOf, openModal, toast } from '../config.js';
import { buildDigitalOffers, searchStoreLive, trackReferralClick } from '../services/api.js?v=3';
import { getState, isWishlisted, toggleWishlist, updateState } from '../state.js?v=3';

let activeTab = 'book';
let activeCategory = 'All';
let searchQuery = '';
let liveResults = null;

export function renderBookstoreView(root, params) {
  const reqTab = params?.get('tab')?.toLowerCase();
  if (reqTab && ['book', 'comic', 'audiobook', 'wishlist'].includes(reqTab)) {
    activeTab = reqTab;
    activeCategory = 'All';
    liveResults = null;
  }

  function categoriesFor(tab) {
    if (tab === 'wishlist') return [];
    const items = CATALOGS.storeTitles.filter((t) => t.format === tab);
    return ['All', ...new Set(items.map((t) => t.category))];
  }

  function currentList() {
    if (activeTab === 'wishlist') return getState().wishlist || [];
    if (liveResults) return liveResults;
    const base = CATALOGS.storeTitles.filter((t) => t.format === activeTab);
    return activeCategory === 'All' ? base : base.filter((t) => t.category === activeCategory);
  }

  function paint() {
    const s = getState();
    const list = currentList();
    const cats = categoriesFor(activeTab);

    root.innerHTML = `
      <div class="ribbon-note">
        <span>100% Digital · ${s.region === 'IN' ? 'India' : 'Global'} store</span>
        <div style="display:flex;gap:6px">
          <button type="button" class="btn btn-secondary btn-sm" id="bs-region-toggle">${s.region === 'IN' ? 'Switch US' : 'Switch India'}</button>
          <button type="button" class="btn btn-secondary btn-sm" id="bs-partners-btn">Partners</button>
        </div>
      </div>

      <div class="tabs-row">
        <button type="button" class="tab-btn ${activeTab === 'book' ? 'active' : ''}" data-bs-tab="book">eBooks</button>
        <button type="button" class="tab-btn ${activeTab === 'comic' ? 'active' : ''}" data-bs-tab="comic">Comics &amp; Manga</button>
        <button type="button" class="tab-btn ${activeTab === 'audiobook' ? 'active' : ''}" data-bs-tab="audiobook">Audiobooks</button>
        <button type="button" class="tab-btn ${activeTab === 'wishlist' ? 'active' : ''}" data-bs-tab="wishlist">Wishlist (${(s.wishlist || []).length})</button>
      </div>

      ${activeTab !== 'wishlist' ? `
        <form class="search-row" id="bs-search-form">
          <input class="input" id="bs-search-input" value="${esc(searchQuery)}" placeholder="Search millions of eBooks, manga &amp; audiobooks…" />
          <button type="submit" class="btn btn-primary">Search</button>
          ${liveResults ? `<button type="button" class="btn btn-secondary" id="bs-clear">Clear</button>` : ''}
        </form>
        <div class="chips-row">
          ${cats.map((c) => `<button type="button" class="chip ${!liveResults && activeCategory === c ? 'active' : ''}" data-bs-cat="${esc(c)}">${esc(c)}</button>`).join('')}
        </div>
      ` : ''}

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
                <div class="card-meta">${esc(meta)}</div>
                <p class="card-desc">${esc(item.description)}</p>
                <div class="card-actions">
                  <button type="button" class="btn btn-primary btn-sm" data-buy-idx="${idx}">Buy Digital</button>
                  <button type="button" class="btn btn-secondary btn-sm" data-wish-idx="${idx}">${saved ? 'Saved ★' : 'Save'}</button>
                </div>
              </div>
            </article>
          `;
        }).join('') || `<div class="loading-shell">${activeTab === 'wishlist' ? 'Your wishlist is empty.' : 'No titles found.'}</div>`}
      </div>
    `;

    root.querySelector('#bs-region-toggle')?.addEventListener('click', () => {
      updateState((st) => { st.region = st.region === 'IN' ? 'US' : 'IN'; });
      paint();
    });
    root.querySelector('#bs-partners-btn')?.addEventListener('click', openPartnerModal);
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

  function openPartnerModal() {
    const p = getState().partners;
    openModal({
      title: 'Digital Partner Commission Setup',
      bodyHtml: `
        <p style="margin:0 0 10px;font-size:12.5px;color:var(--muted)">Set your digital affiliate IDs here for testing, or in Render environment variables so every Web &amp; Android user gets them automatically.</p>
        <form id="partner-form" style="display:flex;flex-direction:column;gap:8px">
          <label style="font-size:12px;font-weight:700">Bookshop.org eBooks Affiliate ID (10% commission)<input class="input" name="bookshopAffiliateId" value="${esc(p.bookshopAffiliateId || '')}" /></label>
          <label style="font-size:12px;font-weight:700">Libro.fm Affiliate ID (10%–30% / $15 annual)<input class="input" name="libroFmAffiliateId" value="${esc(p.libroFmAffiliateId)}" /></label>
          <label style="font-size:12px;font-weight:700">Google Play Books Partner Token (~7%)<input class="input" name="playBooksPartnerToken" value="${esc(p.playBooksPartnerToken)}" /></label>
          <label style="font-size:12px;font-weight:700">Rakuten Kobo Code (5%–6%)<input class="input" name="koboAffiliateCode" value="${esc(p.koboAffiliateCode)}" /></label>
          <label style="font-size:12px;font-weight:700">DriveThruComics Affiliate ID (5%–15%)<input class="input" name="driveThruAffiliateId" value="${esc(p.driveThruAffiliateId)}" /></label>
          <label style="font-size:12px;font-weight:700">Amazon India Tag (Audible &amp; Prime bounties; Kindle eBooks = 0%)<input class="input" name="amazonInTag" value="${esc(p.amazonInTag)}" /></label>
          <label style="font-size:12px;font-weight:700">Amazon US Tag<input class="input" name="amazonUsTag" value="${esc(p.amazonUsTag)}" /></label>
          <button type="submit" class="btn btn-primary" style="margin-top:6px">Save IDs</button>
        </form>
      `,
      onMount: (slot, close) => {
        slot.querySelector('#partner-form')?.addEventListener('submit', (e) => {
          e.preventDefault();
          const fd = new FormData(e.target);
          updateState((st) => { for (const [k, v] of fd.entries()) st.partners[k] = String(v).trim(); });
          toast('Partner IDs saved.');
          close();
          paint();
        });
      },
    });
  }

  paint();
}
