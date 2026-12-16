// Unified Free Library View — Books (30+ & 70k search), Comics (20 PD/CC), Audiobooks (27+ & 20k search).
import { CATALOGS } from '../../data/catalogs.js';
import { esc, formatBytes, initialsOf, openModal, toast } from '../config.js';
import {
  fetchRssXml,
  parseRssEpisodes,
  searchFreeAudiobooksLive,
  searchFreeBooksLive,
} from '../services/api.js';
import { playTrack } from '../services/audioPlayer.js';

let activeTab = 'books'; // 'books' | 'comics' | 'audiobooks'
let activeGenre = 'All';
let searchQuery = '';
let liveResults = null;

export function renderFreeLibraryView(root) {
  const bookGenres = ['All', ...new Set(CATALOGS.freeBooks.map((b) => b.genre))];
  const comicGenres = ['All', ...new Set(CATALOGS.freeComics.map((c) => c.genre))];
  const audioGenres = ['All', ...new Set(CATALOGS.freeAudiobooks.map((a) => a.genre))];

  function currentGenres() {
    return activeTab === 'books' ? bookGenres : activeTab === 'comics' ? comicGenres : audioGenres;
  }

  function filteredItems() {
    if (liveResults) return liveResults;
    const list = activeTab === 'books' ? CATALOGS.freeBooks
      : activeTab === 'comics' ? CATALOGS.freeComics
        : CATALOGS.freeAudiobooks;
    if (activeGenre === 'All') return list;
    return list.filter((x) => x.genre === activeGenre);
  }

  function paint() {
    const items = filteredItems();
    const hint = activeTab === 'books'
      ? 'Search 70,000+ free books (Gutenberg)…'
      : activeTab === 'comics'
        ? 'Filter classic & CC-BY comics…'
        : 'Search 20,000+ free audiobooks (LibriVox)…';

    root.innerHTML = `
      <div class="page-head">
        <div>
          <h1 class="page-title">Free Library</h1>
          <p class="page-sub">100% legally free Public Domain &amp; Creative Commons books, comics, and audiobooks.</p>
        </div>
        <a class="btn btn-secondary btn-sm" href="#/bookstore">Digital Bookstore ›</a>
      </div>

      <div class="tabs-row">
        <button type="button" class="tab-btn ${activeTab === 'books' ? 'active' : ''}" data-fl-tab="books">Books (${CATALOGS.freeBooks.length})</button>
        <button type="button" class="tab-btn ${activeTab === 'comics' ? 'active' : ''}" data-fl-tab="comics">Comics (${CATALOGS.freeComics.length})</button>
        <button type="button" class="tab-btn ${activeTab === 'audiobooks' ? 'active' : ''}" data-fl-tab="audiobooks">Audiobooks (${CATALOGS.freeAudiobooks.length})</button>
      </div>

      <form class="search-row" id="fl-search-form">
        <input class="input" id="fl-search-input" value="${esc(searchQuery)}" placeholder="${esc(hint)}" />
        <button type="submit" class="btn btn-primary">Search</button>
        ${liveResults ? `<button type="button" class="btn btn-secondary" id="fl-clear">Clear</button>` : ''}
      </form>

      <div class="chips-row">
        ${currentGenres().map((g) => `<button type="button" class="chip ${!liveResults && activeGenre === g ? 'active' : ''}" data-fl-genre="${esc(g)}">${esc(g)}</button>`).join('')}
      </div>

      <div class="media-grid">
        ${items.map((item, idx) => renderCard(item, idx)).join('') || `<div class="loading-shell">No matches found. Try another keyword.</div>`}
      </div>
    `;

    root.querySelectorAll('[data-fl-tab]').forEach((btn) => {
      btn.onclick = () => {
        activeTab = btn.getAttribute('data-fl-tab');
        activeGenre = 'All';
        searchQuery = '';
        liveResults = null;
        paint();
      };
    });

    root.querySelectorAll('[data-fl-genre]').forEach((btn) => {
      btn.onclick = () => {
        activeGenre = btn.getAttribute('data-fl-genre');
        liveResults = null;
        searchQuery = '';
        paint();
      };
    });

    root.querySelector('#fl-clear')?.addEventListener('click', () => {
      searchQuery = '';
      liveResults = null;
      paint();
    });

    root.querySelector('#fl-search-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      searchQuery = (root.querySelector('#fl-search-input')?.value || '').trim();
      if (searchQuery.length < 2) { liveResults = null; paint(); return; }
      const q = searchQuery.toLowerCase();
      if (activeTab === 'comics') {
        liveResults = CATALOGS.freeComics.filter((c) =>
          `${c.title} ${c.creator} ${c.genre} ${c.description}`.toLowerCase().includes(q));
        paint();
        return;
      }
      toast(`Searching ${activeTab} for “${searchQuery}”…`);
      if (activeTab === 'books') {
        const local = CATALOGS.freeBooks.filter((b) => `${b.title} ${b.author} ${b.genre}`.toLowerCase().includes(q));
        const remote = await searchFreeBooksLive(searchQuery).catch(() => []);
        const seen = new Set(local.map((x) => x.id));
        liveResults = [...local, ...remote.filter((r) => !seen.has(r.id))];
      } else {
        const local = CATALOGS.freeAudiobooks.filter((a) => `${a.title} ${a.author} ${a.genre}`.toLowerCase().includes(q));
        const remote = await searchFreeAudiobooksLive(searchQuery).catch(() => []);
        const seen = new Set(local.map((x) => x.id));
        liveResults = [...local, ...remote.filter((r) => !seen.has(r.id))];
      }
      paint();
    });

    root.querySelectorAll('[data-play-ab]').forEach((btn) => {
      btn.onclick = () => openAudiobookChapters(items[Number(btn.getAttribute('data-play-ab'))]);
    });
  }

  function renderCard(item, idx) {
    if (activeTab === 'books') {
      return `
        <article class="media-card">
          <div class="cover-box" style="background:linear-gradient(135deg,var(--books),#1f2937)">
            <span>${esc(initialsOf(item.title))}</span>
            ${item.coverUrl ? `<img src="${esc(item.coverUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
          </div>
          <div class="card-body">
            <h3 class="card-title">${esc(item.title)}</h3>
            <div class="card-author">${esc(item.author)}</div>
            <div class="card-meta">${esc(item.genre)} · ${formatBytes(item.sizeBytes)} · ${esc(item.licenseLabel || 'Public Domain')}</div>
            <p class="card-desc">${esc(item.description)}</p>
            <div class="card-actions">
              <a class="btn btn-primary btn-sm" href="${esc(item.epubUrl)}" target="_blank" rel="noopener">Download EPUB</a>
              <a class="btn btn-secondary btn-sm" href="https://www.gutenberg.org/ebooks/${esc(String(item.id).replace('pg-', ''))}" target="_blank" rel="noopener">Read Online</a>
            </div>
          </div>
        </article>
      `;
    }
    if (activeTab === 'comics') {
      return `
        <article class="media-card">
          <div class="cover-box" style="background:linear-gradient(135deg,var(--comics),#1f2937)">
            <span>${esc(initialsOf(item.title))}</span>
            ${item.coverUrl ? `<img src="${esc(item.coverUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
          </div>
          <div class="card-body">
            <h3 class="card-title">${esc(item.title)}</h3>
            <div class="card-author">${esc(item.creator)}${item.year ? ` (${esc(item.year)})` : ''}</div>
            <div class="card-meta">${esc(item.genre)} · ${esc(item.format?.toUpperCase())} · ${formatBytes(item.sizeBytes)} · ${esc(item.licenseLabel)}</div>
            <p class="card-desc">${esc(item.description)}</p>
            <div class="card-actions">
              <a class="btn btn-primary btn-sm" href="${esc(item.downloadUrl)}" target="_blank" rel="noopener">Download ${esc(item.format?.toUpperCase())}</a>
            </div>
          </div>
        </article>
      `;
    }
    return `
      <article class="media-card">
        <div class="cover-box" style="background:linear-gradient(135deg,var(--audio),#1f2937)">
          <span>🎧</span>
        </div>
        <div class="card-body">
          <h3 class="card-title">${esc(item.title)}</h3>
          <div class="card-author">${esc(item.author)}</div>
          <div class="card-meta">${esc(item.genre)} · ${esc(item.durationLabel)}${item.sectionsCount ? ` · ${item.sectionsCount} chapters` : ''}</div>
          <p class="card-desc">${esc(item.description)}</p>
          <div class="card-actions">
            <button type="button" class="btn btn-primary btn-sm" data-play-ab="${idx}">▶ Listen Chapters</button>
          </div>
        </div>
      </article>
    `;
  }

  async function openAudiobookChapters(book) {
    openModal({
      title: book.title,
      bodyHtml: `<div class="loading-shell">Loading free LibriVox chapters…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(book.rssUrl);
          const chapters = parseRssEpisodes(xml);
          if (!chapters.length) throw new Error('No playable chapters found.');
          slot.innerHTML = `
            <p style="margin:0 0 12px;font-size:13px;color:var(--muted)">${esc(book.author)} · ${chapters.length} chapters · Free Public Domain</p>
            <div style="display:flex;flex-direction:column;gap:8px">
              ${chapters.map((ch, i) => `
                <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;padding:10px 12px;background:var(--surface);border-radius:10px">
                  <div style="min-width:0">
                    <div style="font-weight:600;font-size:14px">${esc(ch.title)}</div>
                    ${ch.duration ? `<div style="font-size:12px;color:var(--muted)">${esc(ch.duration)}</div>` : ''}
                  </div>
                  <button type="button" class="btn btn-primary btn-sm" data-ch-idx="${i}">▶ Play</button>
                </div>
              `).join('')}
            </div>
          `;
          const queue = chapters.map((c) => ({
            title: `${book.title} — ${c.title}`,
            subtitle: book.author,
            src: c.audioUrl,
            isLive: false,
            route: '#/free-library',
          }));
          slot.querySelectorAll('[data-ch-idx]').forEach((b) => {
            b.onclick = () => {
              const i = Number(b.getAttribute('data-ch-idx'));
              playTrack({ ...queue[i], queue, queueIndex: i });
              toast(`Playing ${chapters[i].title}`);
            };
          });
        } catch (err) {
          slot.innerHTML = `<div class="loading-shell">Connect your Inkframe backend server to stream RSS chapters in-browser (${esc(err.message)}).</div>`;
        }
      },
    });
  }

  paint();
}
