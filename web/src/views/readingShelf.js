import { waveform } from '../components/audioNowPlaying.js';
import { esc, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { loadShelfCover, openShelfEntry } from '../services/localReader.js?v=3';
import {
  autoSyncImportedFileIfEnabled,
  getSkippedOfflineEntryMap,
  getSyncedOfflineEntryMap,
  isEreaderCompatibleFile,
  removeEreaderBook,
  syncAllOfflineBooksToEreaders,
  uploadLocalBookToEreaders,
} from '../services/ereaderSync.js?v=26';
import { setTopbarAddAction } from '../services/navigation.js';
import { deleteLocalFile, getState, localShelfFiles, registerLocalFile, updateState } from '../state.js?v=26';
import { editReadingLog } from './activityView.js?v=23';

const SORTS = [['recent','Recently opened'],['added','Recently added'],['progress','Most progress'],
  ['series','Grouped by series'],['asc','Title A–Z'],['desc','Title Z–A']];
const FILTERS = [['all','All statuses'],['unfinished','To finish'],['finished','Finished'],['abandoned','Did not finish']];
const compare = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' }).compare;
export const shelfTitle = (item) => item.name.replace(/\.[^.]+$/, '');

function seriesParts(title) {
  const clean = title.trim().replace(/\s+/g, ' ');
  const tagged = /^(.+?)[\s,:\-–—(]*(?:vol(?:ume)?\.?|book|bk\.?|part|pt\.?|tome|ch(?:apter)?\.?|issue|#|v)\s*0*(\d{1,4})(?:\b|\s*\).*$)/i.exec(clean);
  const trailing = /^(.+?)\s+0*(\d{1,4})(?:\s*\([^)]*\))?$/.exec(clean);
  const volume = Number(trailing?.[2]);
  const match = tagged || (volume < 1900 || volume > 2099 ? trailing : null);
  const base = match?.[1].replace(/[-–—:,([\s]+$/, '');
  return base?.length >= 2 ? [base, Number(match[2])] : [clean, Infinity];
}

function seriesGroups(entries) {
  const groups = new Map();
  const single = [];
  for (const entry of entries) {
    const [title, volume] = seriesParts(shelfTitle(entry));
    const key = title.toLowerCase();
    if (!groups.has(key)) groups.set(key, { title, entries: [] });
    groups.get(key).entries.push({ entry, volume });
  }
  const result = [];
  for (const group of groups.values()) {
    if (group.entries.length === 1) { single.push(group.entries[0].entry); continue; }
    group.entries.sort((a, b) => (a.volume === b.volume ? compare(shelfTitle(a.entry), shelfTitle(b.entry)) : a.volume - b.volume));
    result.push({ title: group.title, entries: group.entries.map(({ entry }) => entry) });
  }
  result.sort((a, b) => compare(a.title, b.title));
  if (single.length) result.push({ title: result.length ? 'Standalone' : 'All Titles', entries: single.sort((a, b) => compare(shelfTitle(a), shelfTitle(b))) });
  return result;
}

export function renderReadingShelf(root, { bucket, title, accept, freeRoute, icon }) {
  let query = '';
  let search = localShelfFiles[bucket].length >= 3;

  function paint(focusSelector) {
    const state = getState();
    const all = localShelfFiles[bucket];
    const prefs = state.shelfPreferences?.[bucket] || {};
    const sort = prefs.sort || 'recent';
    const filter = prefs.filter || 'all';
    const recent = state.recentItems;
    const progress = (entry) => state.shelfProgress?.[entry.id] || recent.find((item) => item.localId === entry.id);
    const status = (entry) => state.activity.journal?.[entry.id];
    const featured = recent.map((item) => all.find((entry) => entry.id === item.localId)).find((entry) => entry && !status(entry)?.finishedAt && !status(entry)?.abandoned);
    const matches = all.filter((entry) => {
      if (!shelfTitle(entry).toLowerCase().includes(query.trim().toLowerCase())) return false;
      if (filter === 'finished') return Boolean(status(entry)?.finishedAt);
      if (filter === 'abandoned') return Boolean(status(entry)?.abandoned);
      if (filter === 'unfinished') return !status(entry)?.finishedAt && !status(entry)?.abandoned;
      return true;
    });
    matches.sort((a, b) => {
      if (sort === 'added') return b.importedAt - a.importedAt;
      if (sort === 'progress') return (progress(b)?.progress || 0) - (progress(a)?.progress || 0);
      if (sort === 'asc' || sort === 'desc') return compare(shelfTitle(a), shelfTitle(b)) * (sort === 'desc' ? -1 : 1);
      return (progress(b)?.openedAt || 0) - (progress(a)?.openedAt || 0) || b.importedAt - a.importedAt;
    });
    const groups = sort === 'series' ? seriesGroups(matches) : [{ entries: matches }];
    const syncedMap = getSyncedOfflineEntryMap();
    const skippedMap = getSkippedOfflineEntryMap();
    const isEreaderShelf = bucket === 'books' || bucket === 'comics';
    const unsyncedOnShelf = isEreaderShelf ? all.filter((e) => isEreaderCompatibleFile(e?.file) && !syncedMap[e.id] && !skippedMap[e.id]).length : 0;
    const cover = (entry) => `<span class="reading-cover" data-cover="${esc(entry.id)}"><span>${bucket === 'audiobooks' ? waveform : iconSvg(icon, 28)}</span></span>`;
    const subtitle = (entry) => {
      const baseSub = progress(entry)?.subtitle || (bucket === 'comics' ? 'Page 1' : entry.ext === 'epub' ? 'Chapter 1' : 'Offline book');
      if (isEreaderShelf && syncedMap[entry.id]) return `${baseSub} · ✓ eReader`;
      return baseSub;
    };

    root.innerHTML = `<div class="reading-shelf" data-reading-shelf="${bucket}">
      <div class="tabs-row shelf-mode-tabs">
        <button type="button" class="tab-btn active" aria-current="page">My Library</button>
        <a class="tab-btn" href="${freeRoute}">Free Library</a>
      </div>
      ${featured ? `<button type="button" class="reading-feature" data-reading-continue="${esc(featured.id)}">
        ${cover(featured)}<span><small>${bucket === 'audiobooks' ? 'Continue listening' : 'Continue reading'}</small>
        <strong>${esc(shelfTitle(featured))}</strong><span>${esc(subtitle(featured))}</span>${bucket === 'audiobooks' ? `<progress aria-label="Listening progress" max="100" value="${progress(featured)?.progress || 0}"></progress>` : ''}</span>
      </button>` : ''}
      <div class="reading-shelf-heading">
        <h2>${all.length ? `${all.length} ${all.length === 1 ? 'title' : 'titles'}` : `Your ${title.toLowerCase()}`}</h2>
        ${isEreaderShelf && all.length ? `<button type="button" class="reading-shelf-control" id="reading-sync-ereaders">${iconSvg(unsyncedOnShelf > 0 ? 'tablet' : 'check', 14)}<span>${unsyncedOnShelf > 0 ? `Sync ${unsyncedOnShelf}` : 'Synced'}</span></button>` : ''}
        <a href="#/collections" class="reading-shelf-control">${iconSvg('layers', 14)}<span>Collections</span></a>
        <button type="button" class="reading-shelf-control" id="reading-sort">${iconSvg('sliders', 14)}<span>Sort</span></button>
      </div>
      ${search ? `<label class="reading-search"><input type="search" aria-label="Search titles" placeholder="Search titles" value="${esc(query)}" /></label>
        <div class="reading-filters">${[['all','All'],...FILTERS.slice(1),['series','Series']].filter(([value])=>value !== 'abandoned' || filter === 'abandoned').map(([value,label]) =>
          `<button type="button" data-filter="${value}" aria-pressed="${value === 'series' ? sort === 'series' : value === filter}">${label}</button>`).join('')}</div>` : ''}
      <div data-reading-grid class="${prefs.compact ? 'reading-compact' : ''}">
        ${groups.map((group) => `
          ${group.title ? `<h2>${esc(group.title)}</h2>` : ''}
          <div class="reading-grid">${group.entries.map((entry) => `<article class="reading-tile">
            <button type="button" class="reading-open" data-open-idx="${all.indexOf(entry)}">${cover(entry)}
              <span><strong class="card-title">${esc(shelfTitle(entry))}</strong>
              <small>${esc(status(entry)?.finishedAt ? 'Finished' : status(entry)?.abandoned ? 'Did not finish' : subtitle(entry))}</small></span>
            </button>
            <button type="button" class="reading-item-menu ink-icon-btn" data-log-idx="${all.indexOf(entry)}" aria-label="Options for ${esc(shelfTitle(entry))}">${iconSvg('more', 17)}</button>
          </article>`).join('')}</div>`).join('')}
        ${!matches.length && all.length ? '<p>No titles match your filters.</p>' : ''}
      </div>
      ${all.length ? '' : `<div class="reading-empty empty-home-card" style="align-items:center;text-align:center">
        <span style="color:var(--accent)">${iconSvg(icon, 36)}</span>
        <p style="margin:6px 0 12px">No ${title.toLowerCase()} yet. Add files from this device or browse the Free Library.</p>
        <div class="empty-actions-row">
          <button type="button" class="btn btn-primary" id="reading-import">${iconSvg('plus', 15)}<span>Add ${esc(title)}</span></button>
          <a class="btn btn-secondary" href="${freeRoute}">${iconSvg('globe', 15)}<span>Free Library</span></a>
        </div>
      </div>`}
      <input type="file" id="shelf-add" accept="${accept}" multiple hidden />
    </div>`;

    const shelf = root.querySelector('.reading-shelf');
    function open(entry) { openShelfEntry(entry); }
    shelf.querySelector('[data-reading-continue]')?.addEventListener('click', () => open(featured));
    shelf.querySelectorAll('[data-open-idx]').forEach((button) => { button.onclick = () => open(all[Number(button.dataset.openIdx)]); });
    shelf.querySelectorAll('[data-log-idx]').forEach((button) => {
      button.onclick = () => showTitleActions(all[Number(button.dataset.logIdx)]);
    });
    const picker = shelf.querySelector('#shelf-add');
    setTopbarAddAction(() => picker?.click());
    shelf.querySelector('#reading-import')?.addEventListener('click', () => picker.click());
    picker.onchange = async () => {
      const results = await Promise.allSettled([...picker.files].map((file) => registerLocalFile(file, bucket)));
      results.filter((r) => r.status === 'fulfilled').forEach((r) => autoSyncImportedFileIfEnabled(r.value, () => {
        if (shelf.isConnected) paint();
      }));
      if (!shelf.isConnected) return;
      if (results.some(({status}) => status === 'rejected')) toast('Some files could not be saved.');
      paint();
    };
    const searchInput = shelf.querySelector('.reading-search input');
    if (searchInput) {
      searchInput.oninput = () => { query = searchInput.value; paint('.reading-search input'); };
    }
    shelf.querySelectorAll('[data-filter]').forEach((button) => {
      button.onclick = () => {
        const value = button.dataset.filter;
        if (value === 'series') setPrefs({ sort: sort === 'series' ? 'recent' : 'series' });
        else setPrefs({ filter: value });
        paint(`[data-filter="${value}"]`);
      };
    });
    shelf.querySelector('#reading-sort').onclick = () => showSort(prefs, sort, filter);
    shelf.querySelector('#reading-sync-ereaders')?.addEventListener('click', async (e) => {
      const btn = e.currentTarget;
      btn.disabled = true;
      btn.textContent = 'Syncing…';
      try {
        const res = await syncAllOfflineBooksToEreaders({ onlyUnsynced: unsyncedOnShelf > 0, silent: false });
        if (res.syncedCount === 0 && res.failedCount === 0) toast('All offline books are already on your eReaders!');
      } catch (err) {
        toast(err?.message || 'Could not sync offline books right now.');
      }
      if (shelf.isConnected) paint();
    });
    if (focusSelector) root.querySelector(focusSelector)?.focus();

    const observer = new IntersectionObserver((records) => {
      for (const record of records) {
        if (!record.isIntersecting) continue;
        observer.unobserve(record.target);
        const entry = all.find((item) => item.id === record.target.dataset.cover);
        if (entry) loadShelfCover(entry, record.target);
      }
    }, { rootMargin: '160px' });
    shelf.querySelectorAll('[data-cover]').forEach((element) => observer.observe(element));
  }

  function setPrefs(update) {
    updateState((state) => {
      const shelves = state.shelfPreferences ??= {};
      shelves[bucket] = { ...shelves[bucket], ...update };
    });
  }

  function showSort(prefs, sort, filter) {
    openModal({
      title: 'Sort this shelf',
      bodyHtml: `<div class="reading-sort">
        ${SORTS.map(([value, label]) => `<label><input type="radio" name="sort" value="${value}" ${value === sort ? 'checked' : ''} />${label}</label>`).join('')}
        <div class="reading-sort-actions"><button type="button" class="btn btn-secondary" id="reading-layout">${prefs.compact ? 'Cover grid' : 'Compact list'}</button>
        <button type="button" class="btn btn-secondary" id="reading-search-toggle">${search ? 'Hide search' : 'Search titles'}</button>
        <button type="button" class="btn btn-primary" id="reading-status">Status</button></div>
      </div>`,
      onMount(slot, close) {
        const apply = (values) => { setPrefs(values); close(); paint('#reading-sort'); };
        slot.querySelectorAll('input').forEach((input) => { input.onchange = () => apply({ sort: input.value }); });
        slot.querySelector('#reading-layout').onclick = () => apply({ compact: !prefs.compact });
        slot.querySelector('#reading-search-toggle').onclick = () => { search = !search; if (!search) query = ''; close(); paint(); };
        slot.querySelector('#reading-status').onclick = () => openModal({
          title: 'Status',
          bodyHtml: `<div class="reading-sort">${FILTERS.map(([value, label]) => `<label><input type="radio" name="status" value="${value}" ${filter === value ? 'checked' : ''} />${label}</label>`).join('')}</div>`,
          onMount(statusSlot, dismiss) {
            statusSlot.querySelectorAll('input').forEach((input) => {
              input.onchange = () => { setPrefs({ filter: input.value }); dismiss(); paint('#reading-sort'); };
            });
          },
        });
      },
    });
  }

  function showTitleActions(entry) {
    const canSend = isEreaderCompatibleFile(entry?.file);
    const syncInfo = getSyncedOfflineEntryMap()[entry?.id];
    const alreadySynced = Boolean(syncInfo);
    openModal({
      title: shelfTitle(entry),
      bodyHtml: `<div class="reading-sort">
        ${canSend ? `<button type="button" class="settings-row" data-send-ereader>${alreadySynced ? '✓ Re-send ONLY this to Kobo &amp; eReaders' : '📲 Send ONLY this to Kobo &amp; eReaders'}</button>` : ''}
        ${alreadySynced ? '<button type="button" class="settings-row" data-unsync-ereader>⊘ Remove from eReader Sync Queue</button>' : ''}
        <button type="button" class="settings-row" data-journal>Reading log</button>
        <button type="button" class="settings-row" data-collect>Add to collection</button>
        <button type="button" class="settings-row" data-del-book>🗑 Delete from this device</button>
      </div>`,
      onMount(slot, close) {
        slot.querySelector('[data-send-ereader]')?.addEventListener('click', async (e) => {
          const btn = e.currentTarget;
          btn.disabled = true;
          btn.textContent = 'Syncing to eReaders…';
          try {
            const res = await uploadLocalBookToEreaders(entry.file, { title: shelfTitle(entry), entryId: entry.id });
            toast(res.convertedToEpub
              ? `Converted & sent “${shelfTitle(entry)}” (EPUB3) to Kobo Clara BW & all eReaders!`
              : `Sent “${shelfTitle(entry)}” to Kobo Clara BW, OPDS & Inbox!`);
            close();
            paint();
          } catch (err) {
            toast(err?.message || 'Could not sync to eReaders.');
            btn.disabled = false;
            btn.textContent = '📲 Send ONLY this to Kobo & eReaders';
          }
        });
        slot.querySelector('[data-unsync-ereader]')?.addEventListener('click', async (e) => {
          const btn = e.currentTarget;
          btn.disabled = true;
          try {
            if (syncInfo?.uuid) await removeEreaderBook(syncInfo.uuid, 'queue');
            toast(`Removed “${shelfTitle(entry)}” from sync queue (kept on your Kobo).`);
            close();
            paint();
          } catch (err) {
            toast(err?.message || 'Could not remove from sync queue.');
            btn.disabled = false;
          }
        });
        slot.querySelector('[data-del-book]')?.addEventListener('click', async () => {
          if (syncInfo?.uuid) await removeEreaderBook(syncInfo.uuid, 'queue').catch(() => {});
          await deleteLocalFile(entry.id).catch(() => {});
          toast(`Deleted “${shelfTitle(entry)}” from this device.`);
          close();
          paint();
        });
        slot.querySelector('[data-journal]').onclick = () => editReadingLog(entry, paint);
        slot.querySelector('[data-collect]').onclick = () => chooseCollection(entry);
      },
    });
  }

  paint();
}

function chooseCollection(entry) {
  const collections = getState().collections;
  openModal({
    title: 'Add to collection',
    bodyHtml: `<form class="reading-sort">
      ${collections.map((collection) => `<label><input type="checkbox" value="${esc(collection.id)}" ${collection.items.includes(entry.id) ? 'checked' : ''} />${esc(collection.name)}</label>`).join('')}
      <label class="reading-new-collection">New collection<input name="collectionName" maxlength="80" placeholder="Collection name" /></label>
      <button class="btn btn-primary">Save</button>
    </form>`,
    onMount(slot, close) {
      const form = slot.querySelector('form');
      form.onsubmit = (event) => {
        event.preventDefault();
        const selected = new Set([...form.querySelectorAll('input:checked')].map((input) => input.value));
        const name = form.elements.collectionName.value.trim();
        updateState((state) => {
          for (const collection of state.collections) {
            collection.items = collection.items.filter((id) => id !== entry.id);
            if (selected.has(collection.id)) collection.items.push(entry.id);
          }
          if (name) state.collections.unshift({ id: crypto.randomUUID(), name, items: [entry.id] });
        });
        close();
      };
    },
  });
}
