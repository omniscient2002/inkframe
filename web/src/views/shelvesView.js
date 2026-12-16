// Exact Android Shelf Views: Comics, Books, Audiobooks, Music, Videos, Collections, Shared & Global Search!
import { CATALOGS } from '../../data/catalogs.js';
import { esc, formatBytes, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { playTrack } from '../services/audioPlayer.js?v=3';
import { openLocalFile } from '../services/localReader.js?v=3';
import { getState, localShelfFiles, registerLocalFile, updateState } from '../state.js?v=3';

function renderLocalMediaShelf(root, { bucket, title, emptyTitle, emptyDetail, accept, freeRoute, freeLabel, storeRoute }) {
  function paint() {
    const items = localShelfFiles[bucket];
    root.innerHTML = `
      <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;margin-bottom:12px;flex-wrap:wrap">
        <div style="font-size:13px;color:var(--muted)">${items.length} ${items.length === 1 ? 'title' : 'titles'} on device</div>
        <div style="display:flex;gap:7px">
          ${freeRoute ? `<a class="btn btn-secondary btn-sm" href="${freeRoute}">${esc(freeLabel)}</a>` : ''}
          ${storeRoute ? `<a class="btn btn-secondary btn-sm" href="${storeRoute}">Store ›</a>` : ''}
          <label class="btn btn-primary btn-sm">+ Import<input type="file" id="shelf-add" multiple accept="${accept}" hidden /></label>
        </div>
      </div>

      ${items.length === 0 ? `
        <div class="drop-zone" id="shelf-dz">
          <div style="margin-bottom:10px;opacity:0.75">${iconSvg(bucket === 'comics' ? 'pages' : bucket === 'music' ? 'note' : bucket === 'videos' ? 'video' : bucket === 'audiobooks' ? 'headphones' : 'book', 44)}</div>
          <div style="font-family:var(--font-serif);font-size:23px;font-weight:700;margin-bottom:5px">${esc(emptyTitle)}</div>
          <div style="font-size:14px;color:var(--muted);margin-bottom:16px">${esc(emptyDetail)}</div>
          <div style="display:flex;justify-content:center;gap:8px;flex-wrap:wrap">
            <label class="btn btn-primary">Import ${esc(title)}<input type="file" id="shelf-add-2" multiple accept="${accept}" hidden /></label>
            ${freeRoute ? `<a class="btn btn-secondary" href="${freeRoute}">${esc(freeLabel)}</a>` : ''}
          </div>
        </div>
      ` : `
        <div class="cards-stack">
          ${items.map((item, idx) => `
            <article class="media-card">
              <div class="cover-box square" style="background:var(--accent);color:var(--on-accent)">
                ${iconSvg(bucket === 'comics' ? 'pages' : bucket === 'music' ? 'note' : bucket === 'videos' ? 'video' : bucket === 'audiobooks' ? 'headphones' : 'book', 26)}
              </div>
              <div class="card-body">
                <h3 class="card-title">${esc(item.name.replace(/\.[^.]+$/, ''))}</h3>
                <div class="card-meta">${esc(item.ext.toUpperCase())} · ${formatBytes(item.size)} · Local</div>
                <div class="card-actions">
                  <button type="button" class="btn btn-primary btn-sm" data-open-idx="${idx}">${bucket === 'music' || bucket === 'audiobooks' || bucket === 'videos' ? '▶ Play' : 'Open'}</button>
                </div>
              </div>
            </article>
          `).join('')}
        </div>
      `}
    `;

    const handleFiles = (files) => {
      const arr = Array.from(files || []);
      if (!arr.length) return;
      arr.forEach((f) => registerLocalFile(f));
      paint();
      openItem(localShelfFiles[bucket][0]);
    };

    root.querySelector('#shelf-add')?.addEventListener('change', (e) => handleFiles(e.target.files));
    root.querySelector('#shelf-add-2')?.addEventListener('change', (e) => handleFiles(e.target.files));
    const dz = root.querySelector('#shelf-dz');
    if (dz) {
      dz.ondragover = (e) => { e.preventDefault(); dz.classList.add('over'); };
      dz.ondragleave = () => dz.classList.remove('over');
      dz.ondrop = (e) => { e.preventDefault(); dz.classList.remove('over'); handleFiles(e.dataTransfer.files); };
    }
    root.querySelectorAll('[data-open-idx]').forEach((b) => {
      b.onclick = () => openItem(items[Number(b.getAttribute('data-open-idx'))]);
    });
  }

  function openItem(entry) {
    if (!entry) return;
    if (bucket === 'videos') {
      const url = URL.createObjectURL(entry.file);
      openModal({
        title: entry.name.replace(/\.[^.]+$/, ''),
        wide: true,
        bodyHtml: `<video src="${url}" controls autoplay style="width:100%;max-height:74vh;border-radius:10px;background:#000"></video>`,
      });
      return;
    }
    if (bucket === 'music' || bucket === 'audiobooks') {
      const url = URL.createObjectURL(entry.file);
      playTrack({ title: entry.name.replace(/\.[^.]+$/, ''), subtitle: title, src: url, isLive: false, route: `#/${bucket}` });
      toast(`Playing ${entry.name}`);
      return;
    }
    openLocalFile(entry.file);
  }

  paint();
}

export function renderComicsShelf(root) {
  renderLocalMediaShelf(root, {
    bucket: 'comics',
    title: 'Comics',
    emptyTitle: 'Your comic shelf',
    emptyDetail: 'Import a CBZ, ZIP, or PDF comic — or grab free public-domain & CC comics.',
    accept: '.cbz,.zip,.pdf',
    freeRoute: '#/free-library?tab=comics',
    freeLabel: 'Free Comics',
    storeRoute: '#/bookstore?tab=comic',
  });
}

export function renderBooksShelf(root) {
  renderLocalMediaShelf(root, {
    bucket: 'books',
    title: 'Books',
    emptyTitle: 'Your book shelf',
    emptyDetail: 'Import an EPUB, TXT, or Markdown book — or download free classics.',
    accept: '.epub,.txt,.md',
    freeRoute: '#/free-library?tab=books',
    freeLabel: 'Free Books',
    storeRoute: '#/bookstore?tab=book',
  });
}

export function renderAudiobooksShelf(root) {
  renderLocalMediaShelf(root, {
    bucket: 'audiobooks',
    title: 'Audiobooks',
    emptyTitle: 'Your audiobook shelf',
    emptyDetail: 'Import M4B/MP3 audiobooks — or stream 27+ free LibriVox classics.',
    accept: '.m4b,.mp3,.m4a,.ogg',
    freeRoute: '#/free-library?tab=audiobooks',
    freeLabel: 'Free Classics',
    storeRoute: '#/bookstore?tab=audiobook',
  });
}

export function renderMusicShelf(root) {
  renderLocalMediaShelf(root, {
    bucket: 'music',
    title: 'Music',
    emptyTitle: 'Your music player',
    emptyDetail: 'Import local MP3, FLAC, OGG, M4A, or WAV tracks for ad-free playback.',
    accept: '.mp3,.flac,.ogg,.m4a,.wav',
    freeRoute: '#/radio',
    freeLabel: 'Live Radio ›',
  });
}

export function renderVideosShelf(root) {
  renderLocalMediaShelf(root, {
    bucket: 'videos',
    title: 'Videos',
    emptyTitle: 'Your video player',
    emptyDetail: 'Drop MP4 or WebM videos to play privately with speed & fullscreen controls.',
    accept: '.mp4,.webm,.mkv,.mov',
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
            </div>
          </div>
        `).join('')}
      </div>
    `;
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
        CATALOGS.feeds.filter((f) => `${f.title} ${f.pillar}`.toLowerCase().includes(q)).slice(0, 4)
          .forEach((f) => hits.push({ kind: 'Feed', title: f.title, sub: f.pillar, route: '#/feeds' }));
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
