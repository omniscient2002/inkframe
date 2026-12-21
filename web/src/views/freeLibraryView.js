// Unified Free Library View — matches Android FreeLibraryActivity 1:1 (Books · Comics · Audiobooks).
import { CATALOGS } from '../../data/catalogs.js';
import { esc, formatBytes, initialsOf, openModal, toast } from '../config.js';
import { fetchRssXml, parseRssEpisodes, searchFreeAudiobooksLive, searchFreeBooksLive, searchFreeComicsLive } from '../services/api.js?v=3';
import { playTrack } from '../services/audioPlayer.js?v=3';
import { recordRewardEvent } from '../services/rewardsEngine.js';

let activeTab = 'books';
let activeGenre = 'All';
let searchQuery = '';
let liveResults = null;

export function renderFreeLibraryView(root, params) {
  const reqTab = params?.get('tab')?.toLowerCase();
  if (reqTab && ['books', 'comics', 'audiobooks'].includes(reqTab)) {
    activeTab = reqTab;
    activeGenre = 'All';
    liveResults = null;
  }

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
    return activeGenre === 'All' ? list : list.filter((x) => x.genre === activeGenre);
  }

  function paint() {
    const items = filteredItems();
    const hint = activeTab === 'books' ? 'Search 70,000+ free books…'
      : activeTab === 'comics' ? 'Search free & classic comics…'
        : 'Search 20,000+ free audiobooks…';

    root.innerHTML = `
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

      <div class="cards-stack">
        ${items.map((item, idx) => renderCard(item, idx)).join('') || `<div class="loading-shell">No matches found.</div>`}
      </div>
    `;

    root.querySelectorAll('[data-fl-tab]').forEach((btn) => {
      btn.onclick = () => { activeTab = btn.getAttribute('data-fl-tab'); activeGenre = 'All'; searchQuery = ''; liveResults = null; paint(); };
    });
    root.querySelectorAll('[data-fl-genre]').forEach((btn) => {
      btn.onclick = () => { activeGenre = btn.getAttribute('data-fl-genre'); liveResults = null; searchQuery = ''; paint(); };
    });
    root.querySelector('#fl-clear')?.addEventListener('click', () => { searchQuery = ''; liveResults = null; paint(); });

    root.querySelector('#fl-search-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      searchQuery = (root.querySelector('#fl-search-input')?.value || '').trim();
      if (searchQuery.length < 2) { liveResults = null; paint(); return; }
      const q = searchQuery.toLowerCase();
      toast(`Searching ${activeTab}…`);
      if (activeTab === 'comics') {
        const local = CATALOGS.freeComics.filter((c) => `${c.title} ${c.creator} ${c.genre} ${c.description}`.toLowerCase().includes(q));
        const remote = await searchFreeComicsLive(searchQuery).catch(() => []);
        const seen = new Set(local.map((x) => x.id));
        liveResults = [...local, ...remote.filter((r) => !seen.has(r.id))];
        paint();
        return;
      }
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
              <a class="btn btn-primary btn-sm" href="${esc(item.epubUrl)}" target="_blank" rel="noopener">Get Book</a>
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
              <a class="btn btn-primary btn-sm" href="${esc(item.downloadUrl)}" target="_blank" rel="noopener">Get Comic</a>
            </div>
          </div>
        </article>
      `;
    }
    return `
      <article class="media-card">
        <div class="cover-box" style="background:linear-gradient(135deg,var(--audio),#1f2937)">
          <span>${esc(initialsOf(item.title))}</span>
        </div>
        <div class="card-body">
          <h3 class="card-title">${esc(item.title)}</h3>
          <div class="card-author">${esc(item.author)}</div>
          <div class="card-meta">${esc(item.genre)} · ${esc(item.durationLabel)}${item.sectionsCount ? ` · ${item.sectionsCount} chapters` : ''}</div>
          <p class="card-desc">${esc(item.description)}</p>
          <div class="card-actions">
            <button type="button" class="btn btn-primary btn-sm" data-play-ab="${idx}">▶ Listen</button>
          </div>
        </div>
      </article>
    `;
  }

  async function openAudiobookChapters(book) {
    openModal({
      title: book.title,
      bodyHtml: `<div class="loading-shell">Loading LibriVox chapters…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(book.rssUrl);
          const chapters = parseRssEpisodes(xml);
          if (!chapters.length) throw new Error('No chapters found.');
          slot.innerHTML = `
            <p style="margin:0 0 10px;font-size:13px;color:var(--muted)">${esc(book.author)} · ${chapters.length} chapters</p>
            <div class="cards-stack">
              ${chapters.map((ch, i) => `
                <div class="settings-row">
                  <div>
                    <div class="settings-row-title">${esc(ch.title)}</div>
                    ${ch.duration ? `<div class="settings-row-sub">${esc(ch.duration)}</div>` : ''}
                  </div>
                  <button type="button" class="btn btn-primary btn-sm" data-ch-idx="${i}">▶ Play</button>
                </div>
              `).join('')}
            </div>
          `;
          const queue = chapters.map((c) => ({ title: `${book.title} — ${c.title}`, subtitle: book.author, src: c.audioUrl, isLive: false, route: '#/free-library?tab=audiobooks' }));
          slot.querySelectorAll('[data-ch-idx]').forEach((b) => {
            b.onclick = () => {
              const i = Number(b.getAttribute('data-ch-idx'));
              playTrack({ ...queue[i], queue, queueIndex: i });
              recordRewardEvent('reading_minute', { amount: 1, silent: true });
              toast(`Playing ${chapters[i].title}`);
            };
          });
        } catch (err) {
          slot.innerHTML = `<div class="loading-shell">Connect Inkframe backend to stream chapters (${esc(err.message)}).</div>`;
        }
      },
    });
  }

  paint();
}
