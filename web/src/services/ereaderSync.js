// Universal eReader Auto-Delivery & Sync Client (Kobo Clara BW, Kindle, PocketBook, KOReader, Boox, OPDS & E-Ink Browser Inbox).
import { getApiBaseUrl, toast } from '../config.js';
import { getState, updateState } from '../state.js?v=3';

const EREADER_EXTS = new Set(['epub', 'pdf', 'cbz', 'txt', 'md']);
const MAX_UPLOAD_BYTES = 24 * 1024 * 1024;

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

async function fetchJson(url, opts = {}, timeoutMs = 12000) {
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
  const data = await fetchJson(`${getApiBaseUrl()}/inkframe/ereader/status`, {}, 9000);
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

export async function uploadLocalBookToEreaders(file, { title, author } = {}) {
  if (!file) throw new Error('Select an EPUB, PDF, CBZ, TXT or MD file.');
  const ext = (file.name || '').split('.').pop().toLowerCase();
  if (!EREADER_EXTS.has(ext)) throw new Error('Only DRM-free EPUB, PDF, CBZ, TXT or MD files can be sent to eReaders.');
  if (file.size > MAX_UPLOAD_BYTES) throw new Error('Book exceeds the 24 MB wireless delivery limit.');
  const cleanTitle = (title || file.name.replace(/\.[^.]+$/, '')).trim();
  const qs = new URLSearchParams({
    filename: file.name || `${cleanTitle}.${ext}`,
    title: cleanTitle,
    author: (author || getState().profile?.name || 'Imported on Inkframe').trim(),
  });
  return fetchJson(`${getApiBaseUrl()}/inkframe/ereader/upload?${qs.toString()}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/octet-stream' },
    body: file,
  }, 30000);
}

export async function removeEreaderBook(uuid) {
  return fetchJson(`${getApiBaseUrl()}/inkframe/ereader/remove`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ uuid }),
  });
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
  return EREADER_EXTS.has(ext) && file.size > 0 && file.size <= MAX_UPLOAD_BYTES;
}

export function autoSyncImportedFileIfEnabled(entry) {
  if (!getEreaderPrefs().autoSendOnDownload) return;
  const file = entry?.file;
  if (!isEreaderCompatibleFile(file)) return;
  const title = (entry.name || file.name).replace(/\.[^.]+$/, '');
  uploadLocalBookToEreaders(file, { title })
    .then(() => toast(`Synced “${title}” to your Kobo & eReaders!`))
    .catch(() => { /* backend offline or unavailable — keep local import smooth */ });
}

export function autoSyncRemoteBookIfEnabled(book) {
  if (!getEreaderPrefs().autoSendOnDownload) return;
  const src = book?.epubUrl || book?.sourceUrl || '';
  if (!src.startsWith('https://')) return;
  queueRemoteBookToEreaders(book)
    .then(() => toast(`Auto-queued “${book.title}” for your Kobo & eReaders!`))
    .catch(() => {});
}
