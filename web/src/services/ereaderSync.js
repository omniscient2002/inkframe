// Universal eReader Auto-Delivery & Offline-First Sync Client
// Mirrors ANY offline book (EPUB, PDF, CBZ, CBR, FB2, DOCX, HTML, RTF, TXT, MD, MOBI, AZW3 up to 50 MB)
// automatically to Kobo Clara BW, Kindle, PocketBook, KOReader/OPDS & Wireless E-Ink Inbox — including automatic retry on reconnect!
import { getApiBaseUrl, toast } from '../config.js';
import { convertPdfFileToKoboEpubBlob } from './pdfToEpub.js?v=16';
import { getState, localShelfFiles, updateState } from '../state.js?v=3';

export const EREADER_OFFLINE_EXTS = new Set([
  'epub', 'pdf', 'cbz', 'cbr', 'zip', 'txt', 'md', 'markdown', 'html', 'htm', 'fb2', 'rtf', 'docx', 'mobi', 'azw3',
]);
export const EREADER_ACCEPT_ATTR = '.epub,.pdf,.cbz,.cbr,.zip,.txt,.md,.markdown,.html,.htm,.fb2,.rtf,.docx,.mobi,.azw3';
const MAX_UPLOAD_BYTES = 50 * 1024 * 1024;

let backgroundSyncRunning = false;
let autoSyncListenersBound = false;

export function getEreaderPrefs() {
  const saved = getState().ereader || {};
  return {
    autoSendOnDownload: saved.autoSendOnDownload !== false,
    selectedDevice: saved.selectedDevice || 'kobo-clara-bw',
    kindleEmail: saved.kindleEmail || '',
    pocketbookEmail: saved.pocketbookEmail || '',
  };
}

export function setEreaderPrefsLocal(patch) {
  updateState((s) => {
    s.ereader = { ...getEreaderPrefs(), ...patch };
  });
}

export function getSyncedOfflineEntryMap() {
  return getState().ereaderSyncedEntries || {};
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
  });
}

export function unmarkOfflineEntryByUuid(uuid) {
  if (!uuid) return;
  updateState((s) => {
    if (!s.ereaderSyncedEntries) return;
    for (const [k, v] of Object.entries(s.ereaderSyncedEntries)) {
      if (v?.uuid === uuid) delete s.ereaderSyncedEntries[k];
    }
  });
}

async function fetchJson(url, opts = {}, timeoutMs = 15000) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, { ...opts, signal: ctrl.signal });
    const data = await res.json().catch(() => ({}));
    if (!res.ok || data.error) throw new Error(data.error || `Server returned ${res.status}`);
    return data;
  } finally {
    clearTimeout(t);
  }
}

export async function fetchEreaderStatus() {
  const data = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/status`, {}, 10000);
  setEreaderPrefsLocal({
    autoSendOnDownload: Boolean(data.autoSendOnDownload),
    selectedDevice: data.selectedDevice || getEreaderPrefs().selectedDevice,
    kindleEmail: data.kindleEmail || '',
    pocketbookEmail: data.pocketbookEmail || '',
  });
  return data;
}

export async function saveEreaderConfig(patch) {
  const body = new URLSearchParams();
  if (patch.autoSendOnDownload !== undefined) body.set('autoSendOnDownload', patch.autoSendOnDownload ? '1' : '0');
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
    autoSendOnDownload: Boolean(data.autoSendOnDownload),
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

export async function removeEreaderBook(uuid) {
  const res = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/remove`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ uuid }),
  });
  unmarkOfflineEntryByUuid(uuid);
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
  const all = [...(localShelfFiles.books || []), ...(localShelfFiles.comics || [])];
  return all
    .filter((entry) => isEreaderCompatibleFile(entry?.file))
    .map((entry) => ({
      entry,
      title: (entry.name || entry.file?.name || 'Offline Book').replace(/\.[^.]+$/, ''),
      synced: Boolean(syncedMap[entry.id]),
      syncInfo: syncedMap[entry.id] || null,
    }));
}

export async function syncAllOfflineBooksToEreaders({ onlyUnsynced = true, silent = false, onProgress } = {}) {
  if (backgroundSyncRunning) return { syncedCount: 0, failedCount: 0, total: 0 };
  const items = getAllOfflineEreaderEntries().filter((it) => (!onlyUnsynced || !it.synced));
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
  if (!getEreaderPrefs().autoSendOnDownload) return;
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
      // Stays unmarked in local IndexedDB — automatically retried when online / backend wakes!
    });
}

export function autoSyncRemoteBookIfEnabled(book) {
  if (!getEreaderPrefs().autoSendOnDownload) return;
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
      if (getEreaderPrefs().autoSendOnDownload) {
        syncAllOfflineBooksToEreaders({ onlyUnsynced: true, silent: false }).catch(() => {});
      }
    });
  }
  if (getEreaderPrefs().autoSendOnDownload && navigator.onLine) {
    syncAllOfflineBooksToEreaders({ onlyUnsynced: true, silent: true }).catch(() => {});
  }
}
