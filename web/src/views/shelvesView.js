// Exact Android Shelf Views: Comics, Books, Audiobooks, Music, Videos, Collections, Shared & Global Search!
import { CATALOGS } from '../../data/catalogs.js';
import { esc, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { loadFeedSnapshot } from '../services/feedsEngine.js';
import { getState, localShelfFiles, updateState } from '../state.js?v=3';

import { renderReadingShelf, shelfTitle } from './readingShelf.js?v=3';

export function renderComicsShelf(root) {
  renderReadingShelf(root, {
    bucket: 'comics', icon: 'pages',
    title: 'Comics',
    accept: '.cbz,.zip,.pdf',
    freeRoute: '#/free-library?tab=comics',
  });
}

export function renderBooksShelf(root) {
  renderReadingShelf(root, {
    bucket: 'books', icon: 'book',
    title: 'Books',
    accept: '.epub,.txt,.md',
    freeRoute: '#/free-library?tab=books',
  });
}

export function renderAudiobooksShelf(root) {
  renderReadingShelf(root, {
    bucket: 'audiobooks', icon: 'headphones',
    title: 'Audiobooks',
    accept: '.m4b,.mp3,.m4a,.ogg',
    freeRoute: '#/free-library?tab=audiobooks',
  });
}

export function renderCollectionsView(root) {
  function paint() {
    const cols = getState().collections || [];
    root.innerHTML = `
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px">
        <span style="font-size:13px;color:var(--muted)">Group books, comics, podcasts &amp; articles together.</span>
        <button type="button" class="btn btn-primary btn-sm" id="col-add">+ New</button>
      </div>
      <div class="cards-stack">
        ${cols.map((c) => `
          <div class="media-card">
            <div class="cover-box square" style="background:var(--accent);color:var(--on-accent)">${iconSvg('book', 24)}</div>
            <div class="card-body">
              <h3 class="card-title">${esc(c.name)}</h3>
              <div class="card-meta">${(c.items || []).length} titles</div>
              <button type="button" class="btn btn-secondary btn-sm" data-collection="${esc(c.id)}">Open</button>
            </div>
          </div>
        `).join('')}
      </div>
    `;
    root.querySelectorAll('[data-collection]').forEach((button) => {
      button.onclick = () => {
        const collection = cols.find((item) => item.id === button.dataset.collection);
        const entries = Object.values(localShelfFiles).flat();
        const titles = collection.items.map((id) => entries.find((entry) => entry.id === id)).filter(Boolean);
        openModal({
          title: collection.name,
          bodyHtml: titles.map((entry, index) => `<button type="button" class="settings-row" data-collection-title="${index}">${esc(shelfTitle(entry))}</button>`).join('') || '<p>No titles yet.</p>',
          onMount(slot, close) {
            slot.querySelectorAll('[data-collection-title]').forEach((row) => {
              row.onclick = () => { close(); openShelfEntry(titles[Number(row.dataset.collectionTitle)]); };
            });
          },
        });
      };
    });
    root.querySelector('#col-add')?.addEventListener('click', () => {
      const name = prompt('Collection name:');
      if (!name?.trim()) return;
      updateState((s) => { s.collections.unshift({ id: `c-${Date.now()}`, name: name.trim(), items: [] }); });
      paint();
    });
  }
  paint();
}

export function renderSharedView(root) {
  root.innerHTML = `
    <div class="media-card" style="flex-direction:column;align-items:flex-start;gap:8px">
      <h3 class="card-title">Shared Files &amp; Public Catalog</h3>
      <p class="card-desc" style="-webkit-line-clamp:4;margin:0">
        Browse community-shared reading files from your connected Inkframe server, or open the unified Free Library for 77+ verified public-domain Books, Comics, and Audiobooks.
      </p>
      <div class="card-actions">
        <a class="btn btn-primary btn-sm" href="#/community">Open Community ›</a>
        <a class="btn btn-secondary btn-sm" href="#/free-library">Free Library ›</a>
      </div>
    </div>
  `;
}

export function renderGlobalSearchModal() {
  openModal({
    title: 'Search Library',
    bodyHtml: `
      <input class="input" id="gs-input" placeholder="Search books, comics, podcasts, radio, feeds, store…" autofocus style="width:100%;margin-bottom:12px" />
      <div id="gs-results" class="cards-stack"><div style="color:var(--muted);font-size:13px">Type at least 2 characters to search across every Inkframe section.</div></div>
    `,
    onMount: (slot, close) => {
      const inp = slot.querySelector('#gs-input');
      const resBox = slot.querySelector('#gs-results');
      let cachedFeedArticles = [];
      loadFeedSnapshot().then((s) => { cachedFeedArticles = s.allArticles || []; }).catch(() => {});
      inp.addEventListener('input', () => {
        const q = inp.value.trim().toLowerCase();
        if (q.length < 2) {
          resBox.innerHTML = `<div style="color:var(--muted);font-size:13px">Type at least 2 characters…</div>`;
          return;
        }
        const hits = [];
        CATALOGS.freeBooks.filter((b) => `${b.title} ${b.author}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((b) => hits.push({ kind: 'Free Book', title: b.title, sub: b.author, route: '#/free-library?tab=books' }));
        CATALOGS.freeComics.filter((c) => `${c.title} ${c.creator}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((c) => hits.push({ kind: 'Free Comic', title: c.title, sub: c.creator, route: '#/free-library?tab=comics' }));
        CATALOGS.podcasts.filter((p) => `${p.title} ${p.author}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((p) => hits.push({ kind: 'Podcast', title: p.title, sub: p.author, route: '#/podcasts' }));
        CATALOGS.radios.filter((r) => `${r.name} ${r.genre} ${r.country}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((r) => hits.push({ kind: 'Live Radio', title: r.name, sub: `${r.genre} · ${r.country}`, route: '#/radio' }));
        cachedFeedArticles.filter((a) => `${a.title} ${a.feedTitle}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((a) => hits.push({ kind: 'Article', title: a.title, sub: a.feedTitle, route: `#/feeds?article=${encodeURIComponent(a.id)}` }));
        CATALOGS.feeds.filter((f) => `${f.title} ${f.pillar}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((f) => hits.push({ kind: 'Feed', title: f.title, sub: f.pillar, route: `#/feeds?source=${encodeURIComponent(f.feedUrl)}` }));
        CATALOGS.storeTitles.filter((t) => `${t.title} ${t.author}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((t) => hits.push({ kind: 'Bookstore', title: t.title, sub: t.author, route: '#/bookstore' }));

        resBox.innerHTML = hits.length === 0
          ? `<div style="color:var(--muted);font-size:13px">No local or catalog matches for “${esc(inp.value)}”.</div>`
          : hits.map((h) => `
            <a class="settings-row" href="${h.route}" data-gs-hit style="text-decoration:none;color:inherit">
              <div>
                <div class="settings-row-title">${esc(h.title)}</div>
                <div class="settings-row-sub">${esc(h.kind)} · ${esc(h.sub)}</div>
              </div>
              <span style="color:var(--accent);font-weight:700">›</span>
            </a>
          `).join('');
        resBox.querySelectorAll('[data-gs-hit]').forEach((a) => { a.onclick = () => close(); });
      });
    },
  });
}
