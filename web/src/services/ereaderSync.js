// Universal eReader Auto-Delivery & Smart Queue Manager (Zero Unnecessary Double-Sync!)
// Sync Modes: 'new_only' (default — only syncs newly added books), 'all' (syncs all non-skipped offline books), 'manual' (send only books you pick).
import { getApiBaseUrl, toast } from '../config.js';
import { convertPdfFileToKoboEpubBlob } from './pdfToEpub.js?v=16';
import { getState, localShelfFiles, updateState } from '../state.js?v=26';

export const EREADER_OFFLINE_EXTS = new Set([
  'epub', 'pdf', 'cbz', 'cbr', 'zip', 'txt', 'md', 'markdown', 'html', 'htm', 'fb2', 'rtf', 'docx', 'mobi', 'azw3',
]);
export const EREADER_ACCEPT_ATTR = '.epub,.pdf,.cbz,.cbr,.zip,.txt,.md,.markdown,.html,.htm,.fb2,.rtf,.docx,.mobi,.azw3';
const MAX_UPLOAD_BYTES = 50 * 1024 * 1024;

let backgroundSyncRunning = false;
let autoSyncListenersBound = false;

export function getEreaderPrefs() {
  const saved = getState().ereader || {};
  const mode = ['new_only', 'all', 'manual'].includes(saved.syncMode)
    ? saved.syncMode
    : (saved.autoSendOnDownload === false ? 'manual' : 'new_only');
  return {
    autoSendOnDownload: mode !== 'manual',
    syncMode: mode,
    selectedDevice: saved.selectedDevice || 'kobo-clara-bw',
    kindleEmail: saved.kindleEmail || '',
    pocketbookEmail: saved.pocketbookEmail || '',
  };
}

export function setEreaderPrefsLocal(patch) {
  updateState((s) => {
    const next = { ...getEreaderPrefs(), ...patch };
    if (patch.syncMode) next.autoSendOnDownload = patch.syncMode !== 'manual';
    s.ereader = next;
  });
}

export function getSyncedOfflineEntryMap() {
  return getState().ereaderSyncedEntries || {};
}

export function getSkippedOfflineEntryMap() {
  return getState().ereaderSkippedEntries || {};
}

export function setOfflineEntrySkipped(entryId, skipped) {
  if (!entryId) return;
  updateState((s) => {
    s.ereaderSkippedEntries ??= {};
    if (skipped) s.ereaderSkippedEntries[entryId] = true;
    else delete s.ereaderSkippedEntries[entryId];
  });
}

export function markOfflineEntrySynced(entryId, meta) {
  if (!entryId) return;
  updateState((s) => {
    s.ereaderSyncedEntries ??= {};
    s.ereaderSyncedEntries[entryId] = {
      uuid: meta?.uuid || '',
      title: meta?.title || '',
      format: meta?.format || 'epub',
      convertedToEpub: Boolean(meta?.convertedToEpub),
      syncedAt: Date.now(),
    };
    if (s.ereaderSkippedEntries) delete s.ereaderSkippedEntries[entryId];
  });
}

export function markRemovedUuidAsSkipped(uuid) {
  if (!uuid) return;
  updateState((s) => {
    if (!s.ereaderSyncedEntries) return;
    s.ereaderSkippedEntries ??= {};
    for (const [entryId, info] of Object.entries(s.ereaderSyncedEntries)) {
      if (info?.uuid === uuid) {
        delete s.ereaderSyncedEntries[entryId];
        s.ereaderSkippedEntries[entryId] = true;
      }
    }
  });
}

export function skipAllExistingOfflineEntries() {
  const all = [...(localShelfFiles.books || []), ...(localShelfFiles.comics || [])];
  updateState((s) => {
    s.ereaderSyncedEntries = {};
    s.ereaderSkippedEntries ??= {};
    for (const entry of all) {
      if (entry?.id) s.ereaderSkippedEntries[entry.id] = true;
    }
  });
}

async function fetchJson(url, opts = {}, timeoutMs = 15000) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const auth = getState().auth || {};
    const headers = { ...(opts.headers || {}) };
    if (auth.token) headers.Authorization = `Bearer ${auth.token}`;
    if (auth.csrf) headers['X-CSRF-Token'] = auth.csrf;
    const res = await fetch(url, { ...opts, credentials: 'same-origin', headers, signal: ctrl.signal });
    const data = await res.json().catch(() => ({}));
    if (!res.ok || data.error) {
      const err = new Error(data.error || `Server returned ${res.status}`);
      err.status = res.status;
      err.code = data.code || '';
      if (res.status === 402 && data.code === 'SYNC_LIMIT_REACHED') {
        toast('Monthly free sync limit reached (3/3). Opening Membership plans…');
        window.location.hash = '#/pro';
      }
      throw err;
    }
    return data;
  } finally {
    clearTimeout(t);
  }
}

export async function fetchEreaderStatus() {
  const data = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/status`, {}, 10000);
  const localPrefs = getEreaderPrefs();
  setEreaderPrefsLocal({
    syncMode: ['new_only', 'all', 'manual'].includes(data.syncMode) ? data.syncMode : localPrefs.syncMode,
    selectedDevice: data.selectedDevice || localPrefs.selectedDevice,
    kindleEmail: data.kindleEmail || '',
    pocketbookEmail: data.pocketbookEmail || '',
  });
  return data;
}

export async function saveEreaderConfig(patch) {
  const body = new URLSearchParams();
  if (patch.syncMode !== undefined) {
    body.set('syncMode', patch.syncMode);
    body.set('autoSendOnDownload', patch.syncMode === 'manual' ? '0' : '1');
  } else if (patch.autoSendOnDownload !== undefined) {
    body.set('autoSendOnDownload', patch.autoSendOnDownload ? '1' : '0');
    body.set('syncMode', patch.autoSendOnDownload ? 'new_only' : 'manual');
  }
  if (patch.selectedDevice !== undefined) body.set('selectedDevice', patch.selectedDevice);
  if (patch.kindleEmail !== undefined) body.set('kindleEmail', patch.kindleEmail);
  if (patch.pocketbookEmail !== undefined) body.set('pocketbookEmail', patch.pocketbookEmail);
  if (patch.regenerateCode) body.set('regenerateCode', '1');
  const data = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/config`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body,
  });
  setEreaderPrefsLocal({
    syncMode: data.syncMode || (data.autoSendOnDownload ? 'new_only' : 'manual'),
    selectedDevice: data.selectedDevice || getEreaderPrefs().selectedDevice,
    kindleEmail: data.kindleEmail || '',
    pocketbookEmail: data.pocketbookEmail || '',
  });
  return data;
}

export async function queueRemoteBookToEreaders(book) {
  const body = new URLSearchParams({
    title: String(book.title || 'Untitled Book'),
    author: String(book.author || book.creator || 'Inkframe Library'),
    sourceUrl: String(book.epubUrl || book.sourceUrl || book.downloadUrl || ''),
    coverUrl: String(book.coverUrl || ''),
    format: String(book.format || 'epub').toLowerCase().split(/\s+/)[0] || 'epub',
    description: String(book.description || ''),
    genre: String(book.genre || 'Books'),
    externalId: String(book.id || book.externalId || ''),
    sizeBytes: String(Number(book.sizeBytes) || 0),
  });
  return fetchJson(`${getApiBaseUrl()}/inkframe/ereader/queue`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body,
  });
}

export async function queueCreatorWorkToEreaders(creatorWorkId) {
  return fetchJson(`${getApiBaseUrl()}/inkframe/ereader/queue`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ creatorWorkId: String(creatorWorkId) }),
  });
}

export async function uploadLocalBookToEreaders(file, { title, author, entryId } = {}) {
  if (!file) throw new Error('Select an offline book file.');
  const ext = (file.name || '').split('.').pop().toLowerCase();
  if (!EREADER_OFFLINE_EXTS.has(ext)) {
    throw new Error('Supported offline book formats: EPUB, PDF, CBZ, CBR, MOBI, AZW3, FB2, DOCX, HTML, RTF, TXT & MD.');
  }
  if (file.size > MAX_UPLOAD_BYTES) throw new Error('Offline book exceeds the 50 MB wireless delivery limit.');
  const cleanTitle = (title || file.name.replace(/\.[^.]+$/, '')).trim();
  const qs = new URLSearchParams({
    filename: file.name || `${cleanTitle}.${ext}`,
    title: cleanTitle,
    author: (author || getState().profile?.name || 'My Offline Book').trim(),
  });
  if (entryId) qs.set('externalId', `local:${entryId}`);
  const res = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/upload?${qs.toString()}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/octet-stream' },
    body: file,
  }, 45000);
  if (ext === 'pdf' && res?.uuid) {
    try {
      const koboBlob = await convertPdfFileToKoboEpubBlob(file, {
        title: cleanTitle,
        author: (author || getState().profile?.name || 'My Offline PDF').trim(),
      });
      const koboRes = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/kobo-epub?uuid=${encodeURIComponent(res.uuid)}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/epub+zip' },
        body: koboBlob,
      }, 60000);
      res.koboReady = true;
      res.convertedToEpub = true;
      if (Array.isArray(koboRes.books)) res.books = koboRes.books;
      if (koboRes.syncRevision) res.syncRevision = koboRes.syncRevision;
    } catch {
      // Original PDF still remains downloadable via Wireless Inbox (/ereader), OPDS, Kindle & PocketBook!
    }
  }
  if (entryId) markOfflineEntrySynced(entryId, res);
  return res;
}

export async function removeEreaderBook(uuid, mode = 'queue') {
  const res = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/remove`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ uuid, mode }),
  });
  markRemovedUuidAsSkipped(uuid);
  return res;
}

export async function clearEreaderQueue(mode = 'queue') {
  const res = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/clear`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ mode }),
  });
  skipAllExistingOfflineEntries();
  return res;
}

export async function emailBookToEreader(uuid, target = 'kindle') {
  return fetchJson(`${getApiBaseUrl()}/inkframe/ereader/email`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ uuid, target }),
  });
}

export function isEreaderCompatibleFile(file) {
  if (!file?.name) return false;
  const ext = file.name.split('.').pop().toLowerCase();
  return EREADER_OFFLINE_EXTS.has(ext) && file.size > 0 && file.size <= MAX_UPLOAD_BYTES;
}

export function getAllOfflineEreaderEntries() {
  const syncedMap = getSyncedOfflineEntryMap();
  const skippedMap = getSkippedOfflineEntryMap();
  const all = [...(localShelfFiles.books || []), ...(localShelfFiles.comics || [])];
  return all
    .filter((entry) => isEreaderCompatibleFile(entry?.file))
    .map((entry) => ({
      entry,
      title: (entry.name || entry.file?.name || 'Offline Book').replace(/\.[^.]+$/, ''),
      synced: Boolean(syncedMap[entry.id]),
      skipped: Boolean(skippedMap[entry.id]),
      syncInfo: syncedMap[entry.id] || null,
    }));
}

export async function syncAllOfflineBooksToEreaders({ onlyUnsynced = true, includeSkipped = false, silent = false, onProgress } = {}) {
  if (backgroundSyncRunning) return { syncedCount: 0, failedCount: 0, total: 0 };
  const items = getAllOfflineEreaderEntries().filter((it) => {
    if (!includeSkipped && it.skipped) return false;
    return !onlyUnsynced || !it.synced;
  });
  if (!items.length) return { syncedCount: 0, failedCount: 0, total: 0 };
  backgroundSyncRunning = true;
  let syncedCount = 0;
  let failedCount = 0;
  try {
    for (let i = 0; i < items.length; i++) {
      const it = items[i];
      onProgress?.(i + 1, items.length, it.title);
      try {
        await uploadLocalBookToEreaders(it.entry.file, { title: it.title, entryId: it.entry.id });
        syncedCount++;
      } catch {
        failedCount++;
      }
    }
    if (!silent && syncedCount > 0) {
      toast(`Synced ${syncedCount} offline ${syncedCount === 1 ? 'book' : 'books'} to your Kobo & eReaders!`);
    }
    return { syncedCount, failedCount, total: items.length };
  } finally {
    backgroundSyncRunning = false;
  }
}

export function autoSyncImportedFileIfEnabled(entry, onSynced) {
  const { syncMode } = getEreaderPrefs();
  if (syncMode === 'manual') return;
  const file = entry?.file;
  if (!isEreaderCompatibleFile(file)) return;
  const title = (entry.name || file.name).replace(/\.[^.]+$/, '');
  uploadLocalBookToEreaders(file, { title, entryId: entry.id })
    .then((res) => {
      toast(res.convertedToEpub
        ? `Converted & synced “${title}” (EPUB) to your Kobo & eReaders!`
        : `Synced “${title}” to your Kobo & eReaders!`);
      onSynced?.(res);
    })
    .catch(() => {
      // Stays unsynced locally so user can retry or reconnect!
    });
}

export function autoSyncRemoteBookIfEnabled(book) {
  const { syncMode } = getEreaderPrefs();
  if (syncMode === 'manual') return;
  const src = book?.epubUrl || book?.sourceUrl || '';
  if (!src.startsWith('https://')) return;
  queueRemoteBookToEreaders(book)
    .then(() => toast(`Auto-queued “${book.title}” for your Kobo & eReaders!`))
    .catch(() => {});
}

export function initOfflineEreaderAutoSync() {
  if (!autoSyncListenersBound) {
    autoSyncListenersBound = true;
    window.addEventListener('online', () => {
      if (getEreaderPrefs().syncMode === 'all') {
        syncAllOfflineBooksToEreaders({ onlyUnsynced: true, silent: false }).catch(() => {});
      }
    });
  }
  // Only bulk-upload previous offline books when Sync Mode is explicitly 'all' (prevents unnecessary double-sync!)
  if (getEreaderPrefs().syncMode === 'all' && navigator.onLine) {
    syncAllOfflineBooksToEreaders({ onlyUnsynced: true, silent: true }).catch(() => {});
  }
}
