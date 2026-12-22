// Exact Android Shelf Views + Full Collections Manager, Cross-Device Reading Sync Hub & Unified Global Search!
import { CATALOGS } from '../../data/catalogs.js';
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { fetchSyncProgress, pushSyncProgress } from '../services/api.js?v=3';
import { loadFeedSnapshot } from '../services/feedsEngine.js';
import { openQuoteCardStudio } from '../components/quoteCardStudio.js';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { goBack, setTopbarAddAction } from '../services/navigation.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { addQuickNote, deleteQuickNote, getState, localShelfFiles, updateState } from '../state.js?v=3';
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

function collectablePool() {
  const s = getState();
  const pool = [];
  for (const file of Object.values(localShelfFiles).flat()) {
    pool.push({ id: file.id, kind: 'Local File', title: shelfTitle(file), localEntry: file });
  }
  for (const p of s.followedPodcasts || []) {
    pool.push({ id: `pod:${p.feedUrl}`, kind: 'Podcast', title: p.title, route: '#/podcasts' });
  }
  for (const r of s.savedRadioStations || []) {
    pool.push({ id: `rad:${r.streamUrl}`, kind: 'Radio', title: r.name, route: '#/radio' });
  }
  for (const w of s.wishlist || []) {
    pool.push({ id: `wish:${w.id}`, kind: 'Wishlist', title: w.title, route: '#/bookstore?tab=wishlist' });
  }
  for (const n of (s.notes || []).slice(0, 20)) {
    pool.push({ id: `note:${n.id}`, kind: 'Note', title: (n.text || '').slice(0, 60), route: '#/activity' });
  }
  return pool;
}

export function renderCollectionsView(root) {
  function openCreateCollection(existing = null) {
    openModal({
      title: existing ? 'Rename Collection' : 'New Collection',
      bodyHtml: `
        <form class="cm-form" id="col-edit-form">
          <label>Collection name<input name="name" maxlength="60" required value="${esc(existing?.name || '')}" placeholder="e.g. Weekend Sci-Fi Reads" /></label>
          <label>Description (optional)<input name="desc" maxlength="140" value="${esc(existing?.desc || '')}" placeholder="Short note about this shelf…" /></label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="col-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm">${existing ? 'Save' : 'Create'}</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#col-cancel').onclick = close;
        slot.querySelector('#col-edit-form').onsubmit = (e) => {
          e.preventDefault();
          const name = e.target.elements.name.value.trim();
          const desc = e.target.elements.desc.value.trim();
          if (!name) return;
          updateState((s) => {
            if (existing) {
              const target = s.collections.find((c) => c.id === existing.id);
              if (target) { target.name = name; target.desc = desc; }
            } else {
              s.collections.unshift({ id: `c-${Date.now()}`, name, desc, items: [] });
            }
          });
          toast(existing ? 'Collection updated.' : `Created “${name}”!`);
          close();
          paint();
        };
      },
    });
  }

  function paint() {
    const cols = getState().collections || [];
    setTopbarAddAction(() => openCreateCollection(null));
    root.innerHTML = `
      <p style="margin:0 0 12px;font-size:13px;color:var(--muted)">Group books, comics, podcasts, radio &amp; notes into personal shelves.</p>
      <div class="cards-stack">
        ${cols.map((c) => {
          const count = (c.items || []).length;
          return `
            <div class="media-card">
              <div class="cover-box square" style="background:var(--accent);color:var(--on-accent)">${iconSvg('book', 24)}</div>
              <div class="card-body">
                <h3 class="card-title">${esc(c.name)}</h3>
                <div class="card-meta">${count} ${count === 1 ? 'item' : 'items'}${c.desc ? ` · ${esc(c.desc)}` : ''}</div>
                <div class="card-actions">
                  <a class="btn btn-primary btn-sm" href="#/collection?id=${encodeURIComponent(c.id)}">Open ›</a>
                </div>
              </div>
            </div>
          `;
        }).join('') || '<div class="loading-shell">No collections yet. Tap + Add above to create one!</div>'}
      </div>
    `;
  }
  paint();
}

export function renderCollectionDetailView(root, params) {
  const colId = params?.get('id') || '';

  function openRename(collection) {
    openModal({
      title: 'Rename Collection',
      bodyHtml: `
        <form class="cm-form" id="col-edit-form">
          <label>Collection name<input name="name" maxlength="60" required value="${esc(collection.name)}" /></label>
          <label>Description (optional)<input name="desc" maxlength="140" value="${esc(collection.desc || '')}" /></label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="col-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm">Save</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#col-cancel').onclick = close;
        slot.querySelector('#col-edit-form').onsubmit = (e) => {
          e.preventDefault();
          const name = e.target.elements.name.value.trim();
          const desc = e.target.elements.desc.value.trim();
          if (!name) return;
          updateState((s) => {
            const t = (s.collections || []).find((c) => c.id === collection.id);
            if (t) { t.name = name; t.desc = desc; }
          });
          toast('Collection updated.');
          close();
          paint();
        };
      },
    });
  }

  function openItemPicker(collection) {
    const pool = collectablePool();
    const curSet = new Set(collection.items || []);
    openModal({
      title: `Add Items · ${collection.name}`,
      bodyHtml: pool.length ? `
        <form class="cm-form" id="col-pick-form">
          <div class="cards-stack" style="max-height:50vh;overflow:auto">
            ${pool.map((item) => `
              <label class="cm-check-row settings-row">
                <input type="checkbox" value="${esc(item.id)}" ${curSet.has(item.id) ? 'checked' : ''} />
                <span><strong>${esc(item.title)}</strong> <small style="color:var(--muted)">· ${esc(item.kind)}</small></span>
              </label>
            `).join('')}
          </div>
          <button type="submit" class="btn btn-primary btn-sm">Save Items</button>
        </form>
      ` : '<p class="muted-note">Add a file, follow a podcast, save a radio station, wishlist a book, or save a note first — then pick them here!</p>',
      onMount(pSlot, close) {
        pSlot.querySelector('#col-pick-form')?.addEventListener('submit', (e) => {
          e.preventDefault();
          const picked = [...pSlot.querySelectorAll('input:checked')].map((i) => i.value);
          updateState((s) => {
            const t = (s.collections || []).find((c) => c.id === collection.id);
            if (t) t.items = picked;
          });
          toast('Collection updated!');
          close();
          paint();
        });
      },
    });
  }

  function paint() {
    const collection = (getState().collections || []).find((c) => c.id === colId);
    const titleEl = document.getElementById('tb-title');
    if (titleEl) titleEl.textContent = collection?.name || 'Collection';
    if (!collection) {
      root.innerHTML = '<div class="loading-shell">Collection not found.</div>';
      return;
    }
    setTopbarAddAction(() => openItemPicker(collection));
    const pool = collectablePool();
    const byId = new Map(pool.map((item) => [item.id, item]));
    const resolved = (collection.items || []).map((id) => byId.get(id)).filter(Boolean);

    root.innerHTML = `
      <div class="detail-page">
        ${collection.desc ? `<p class="muted-note" style="margin:0 0 10px">${esc(collection.desc)}</p>` : ''}
        <div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:14px">
          <button type="button" class="btn btn-primary btn-sm" id="col-pick-items">+ Manage Items</button>
          <button type="button" class="btn btn-secondary btn-sm" id="col-rename">Rename</button>
          <button type="button" class="btn btn-secondary btn-sm" id="col-delete">Delete</button>
        </div>
        <div class="cards-stack">
          ${resolved.length ? resolved.map((item, idx) => `
            <div class="settings-row cm-dir-item">
              <button type="button" class="cm-directory-row" data-col-open="${idx}">
                <span><strong>${esc(item.title)}</strong><small>${esc(item.kind)}</small></span>
              </button>
              <button type="button" class="btn btn-secondary btn-sm" data-col-rm="${esc(item.id)}">Remove</button>
            </div>
          `).join('') : '<div class="loading-shell">No items in this collection yet. Tap + Add above to add books, podcasts, radio, wishlist items, or notes.</div>'}
        </div>
      </div>
    `;

    root.querySelector('#col-pick-items').onclick = () => openItemPicker(collection);
    root.querySelector('#col-rename').onclick = () => openRename(collection);
    root.querySelector('#col-delete').onclick = () => {
      updateState((s) => { s.collections = (s.collections || []).filter((c) => c.id !== collection.id); });
      toast(`Deleted “${collection.name}”.`);
      goBack('#/collections');
    };
    root.querySelectorAll('[data-col-open]').forEach((row) => {
      row.onclick = () => {
        const item = resolved[Number(row.dataset.colOpen)];
        if (item.localEntry) openShelfEntry(item.localEntry);
        else if (item.route) window.location.hash = item.route;
      };
    });
    root.querySelectorAll('[data-col-rm]').forEach((btn) => {
      btn.onclick = () => {
        const rid = btn.dataset.colRm;
        updateState((s) => {
          const t = (s.collections || []).find((c) => c.id === collection.id);
          if (t) t.items = (t.items || []).filter((x) => x !== rid);
        });
        paint();
      };
    });
  }
  paint();
}

export function renderNotesView(root) {
  function openNewNoteModal() {
    openModal({
      title: 'New Note',
      bodyHtml: `
        <form class="cm-form" id="notes-add-form">
          <label>Note<textarea name="text" rows="7" required placeholder="Write a note…"></textarea></label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="notes-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm">Save note</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#notes-cancel').onclick = close;
        slot.querySelector('#notes-add-form').onsubmit = (e) => {
          e.preventDefault();
          const val = e.target.elements.text.value.trim();
          if (!val) return;
          addQuickNote(val, 'Notes');
          recordRewardEvent('note');
          toast('Note saved.');
          close();
          paint();
        };
      },
    });
  }

  function paint() {
    const notes = getState().notes || [];
    setTopbarAddAction(openNewNoteModal);
    root.innerHTML = `
      <div class="detail-page">
        <div class="cards-stack">
          ${notes.length ? notes.map((n) => `
            <article class="media-card" style="flex-direction:column;align-items:stretch;gap:8px">
              <div style="white-space:pre-wrap;font-size:14.5px;line-height:1.5">${esc(n.text)}</div>
              <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;font-size:12px;color:var(--muted)">
                <span>${esc(n.context || 'Note')} · ${esc(n.createdAt || '')}</span>
                <div style="display:flex;gap:6px">
                  <button type="button" class="btn btn-secondary btn-sm" data-note-card="${esc(n.id)}">🎨 Quote Card</button>
                  <button type="button" class="btn btn-secondary btn-sm" data-note-del="${esc(n.id)}">Delete</button>
                </div>
              </div>
            </article>
          `).join('') : '<div class="loading-shell">No saved notes yet. Tap + Add above or the floating Note button anytime!</div>'}
        </div>
      </div>
    `;
    root.querySelectorAll('[data-note-card]').forEach((b) => {
      b.onclick = () => {
        const note = (getState().notes || []).find((x) => x.id === b.dataset.noteCard);
        if (note) openQuoteCardStudio({ quote: note.text, source: note.context || 'Saved Note', kind: 'Saved Note' });
      };
    });
    root.querySelectorAll('[data-note-del]').forEach((b) => {
      b.onclick = () => {
        deleteQuickNote(b.dataset.noteDel);
        toast('Note deleted.');
        paint();
      };
    });
  }
  paint();
}

export function renderSharedView(root) {
  function openLogProgressModal(onSaved) {
    openModal({
      title: 'Sync Reading Progress',
      bodyHtml: `
        <form class="cm-form" id="sync-push-form">
          <label>Book or Comic title<input name="title" required maxlength="100" placeholder="e.g. Dune, Planetes Vol. 1" /></label>
          <div class="cm-two-col">
            <label>Progress (%)<input name="pct" type="number" min="0" max="100" value="25" required /></label>
            <label>Chapter / Page<input name="locator" maxlength="80" placeholder="Chapter 5 · p. 94" /></label>
          </div>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="sp-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="sp-save">Sync Now (+15 XP)</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#sp-cancel').onclick = close;
        slot.querySelector('#sync-push-form').onsubmit = async (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#sp-save');
          btn.disabled = true;
          try {
            const title = e.target.elements.title.value.trim();
            const pct = Math.max(0, Math.min(100, Number(e.target.elements.pct.value) || 0)) / 100;
            const locator = e.target.elements.locator.value.trim();
            const doc = title.toLowerCase().replace(/[^a-z0-9]+/g, '-').slice(0, 48) || `doc-${Date.now()}`;
            await pushSyncProgress({ document: doc, title, percentage: pct, locator, device: 'Inkframe Web' });
            recordRewardEvent('bookmark', { xpOverride: 15 });
            toast(`Synced “${title}” (${Math.round(pct * 100)}%)!`);
            close();
            onSaved?.();
          } catch (err) {
            toast(err.message || 'Sync failed.');
            btn.disabled = false;
          }
        };
      },
    });
  }

  async function paint() {
    const base = getApiBaseUrl();
    setTopbarAddAction(() => openLogProgressModal(paint));
    root.innerHTML = `
      <p style="margin:0 0 12px;font-size:13px;color:var(--muted)">Your reading progress synced across Inkframe Web, Android, KOReader &amp; Kobo. Tap + Add above to log progress.</p>
      <div id="sync-records-slot" class="cards-stack"><div class="loading-shell">Loading synced reading progress…</div></div>
      <div class="media-card" style="flex-direction:column;align-items:flex-start;gap:8px;margin-top:14px">
        <h3 class="card-title">eReader Sync Endpoints (KOReader &amp; Kobo)</h3>
        <p class="card-desc" style="-webkit-line-clamp:4;margin:0">
          Connect KOReader (KoSync) or Kobo eReaders directly to your Inkframe cloud server to keep reading progress synced across Web, Android, and e-ink devices.
        </p>
        <div class="card-actions">
          <button type="button" class="btn btn-secondary btn-sm" id="copy-kosync">Copy KoSync URL</button>
          <a class="btn btn-primary btn-sm" href="#/community">Community ›</a>
          <a class="btn btn-secondary btn-sm" href="#/free-library">Free Library ›</a>
        </div>
      </div>
    `;
    root.querySelector('#copy-kosync').onclick = () => {
      const url = `${base}/kosync`;
      navigator.clipboard?.writeText(url).then(() => toast(`Copied ${url}`)).catch(() => toast(url));
    };

    const slot = root.querySelector('#sync-records-slot');
    try {
      const data = await fetchSyncProgress();
      if (!slot.isConnected) return;
      const records = (data.records || []).sort((a, b) => (b.timestamp || 0) - (a.timestamp || 0));
      slot.innerHTML = records.length ? records.map((rec) => {
        const pct = Math.round((Number(rec.percentage) || 0) * 100);
        return `
          <article class="post-card" style="padding:12px;margin-bottom:0">
            <div style="display:flex;justify-content:space-between;align-items:center;gap:8px">
              <strong>${esc(rec.title || rec.document)}</strong>
              <span class="cm-prompt-xp">${pct}%</span>
            </div>
            <div class="muted-note" style="margin:4px 0 8px">${esc([rec.progress, rec.device].filter(Boolean).join(' · '))}</div>
            <div class="cm-buddy-bar"><div class="cm-buddy-bar-fill" style="width:${pct}%"></div></div>
          </article>
        `;
      }).join('') : '<p class="muted-note">No synced reading progress yet. Click “+ Sync Progress” above to log your first title.</p>';
    } catch (err) {
      if (slot.isConnected) slot.innerHTML = `<p class="muted-note">Could not load cloud sync (${esc(err.message)}).</p>`;
    }
  }
  paint();
}

export function renderGlobalSearchModal() {
  openModal({
    title: 'Search Everything',
    bodyHtml: `
      <input class="input" id="gs-input" placeholder="Search your files, notes, podcasts, radio, feeds, books, comics…" autofocus style="width:100%;margin-bottom:12px" />
      <div id="gs-results" class="cards-stack"><div style="color:var(--muted);font-size:13px">Type at least 2 characters to search across your library, notes, and catalogs.</div></div>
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
        const st = getState();
        const hits = [];
        Object.values(localShelfFiles).flat()
          .filter((f) => shelfTitle(f).toLowerCase().includes(q)).slice(0, 4)
          .forEach((f) => hits.push({ kind: 'My Library', title: shelfTitle(f), sub: f.ext.toUpperCase(), localEntry: f }));
        (st.notes || [])
          .filter((n) => `${n.text} ${n.context}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((n) => hits.push({ kind: 'Sticky Note', title: (n.text || '').slice(0, 70), sub: n.context || 'Note', openNotes: true }));
        (st.collections || [])
          .filter((c) => c.name.toLowerCase().includes(q)).slice(0, 3)
          .forEach((c) => hits.push({ kind: 'Collection', title: c.name, sub: `${(c.items || []).length} items`, route: '#/collections' }));
        (st.followedPodcasts || [])
          .filter((p) => `${p.title} ${p.author}`.toLowerCase().includes(q)).slice(0, 3)
          .forEach((p) => hits.push({ kind: 'Following Podcast', title: p.title, sub: p.author, route: '#/podcasts' }));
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
          ? `<div style="color:var(--muted);font-size:13px">No matches for “${esc(inp.value)}”.</div>`
          : hits.map((h, i) => `
            <button type="button" class="settings-row" data-gs-idx="${i}" style="text-align:left;width:100%">
              <div>
                <div class="settings-row-title">${esc(h.title)}</div>
                <div class="settings-row-sub">${esc(h.kind)} · ${esc(h.sub)}</div>
              </div>
              <span style="color:var(--accent);font-weight:700">›</span>
            </button>
          `).join('');
        resBox.querySelectorAll('[data-gs-idx]').forEach((btn) => {
          btn.onclick = () => {
            const hit = hits[Number(btn.dataset.gsIdx)];
            close();
            if (hit.localEntry) openShelfEntry(hit.localEntry);
            else if (hit.openNotes) document.getElementById('sticky-fab')?.click();
            else if (hit.route) window.location.hash = hit.route;
          };
        });
      });
    },
  });
}
