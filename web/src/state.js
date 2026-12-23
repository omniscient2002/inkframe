// Centralized Inkframe state persisted to localStorage — mirrors Android SharedPreferences ("reader").
import { applyInkframePalette } from './theme.js?v=23';

const KEY = 'inkframe_web_state_v3';

const defaultState = {
  colorPreset: 'MONOCHROME', // Exact match to user's Pixel 7 (Monochrome + #D97706 custom accent + sans-serif-black!)
  themeMode: 'system', // 'system' | 'light' | 'dark'
  oledBlack: true,
  customAccent: '#D97706',
  customHeading: 'sans-serif-black',
  region: (navigator.language || '').toUpperCase().includes('IN') ? 'IN' : 'US',
  profile: {
    name: '',
    handle: '',
    bio: '',
    email: '',
  },
  auth: {
    authenticated: false,
    token: '',
    csrf: '',
    sessionId: '',
    user: null,
  },
  membership: null,
  entitlements: null,
  activity: {
    streakDays: 0,
    dailyGoalMinutes: 30,
    focusMinutesToday: 0,
    sessions: [],
  },
  collections: [
    { id: 'col-weekend', name: 'Weekend Reads', items: [] },
    { id: 'col-study', name: 'Deep Focus & Learning', items: [] },
  ],
  wishlist: [],
  notes: [],
  followedPodcasts: [],
  savedEpisodes: [],
  podcastHistory: [],
  recentItem: null,
  recentItems: [],
  partners: {
    bookshopAffiliateId: '',
    libroFmAffiliateId: '',
    playBooksPartnerToken: '',
    koboAffiliateCode: '',
    driveThruAffiliateId: '',
    amazonInTag: '',
    amazonUsTag: '',
  },
  referralClicks: 0,
};

function loadState() {
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return structuredClone(defaultState);
    const parsed = JSON.parse(raw);
    return {
      ...structuredClone(defaultState),
      ...parsed,
      profile: { ...defaultState.profile, ...(parsed.profile || {}) },
      activity: { ...defaultState.activity, ...(parsed.activity || {}) },
      partners: { ...defaultState.partners, ...(parsed.partners || {}) },
    };
  } catch {
    return structuredClone(defaultState);
  }
}

let state = loadState();
const listeners = new Set();

function persist() {
  try { localStorage.setItem(KEY, JSON.stringify(state)); } catch { /* ignore */ }
}

export function getState() { return state; }

export function updateState(mutator) {
  mutator(state);
  persist();
  listeners.forEach((fn) => fn(state));
}

export function subscribe(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export function applyCurrentAppearance() {
  return applyInkframePalette(state.colorPreset, state.themeMode, state.oledBlack, state.customAccent, state.customHeading);
}

export function setAppearance({ colorPreset, themeMode, oledBlack, customAccent, customHeading }) {
  updateState((s) => {
    if (colorPreset !== undefined) s.colorPreset = colorPreset;
    if (themeMode !== undefined) s.themeMode = themeMode;
    if (oledBlack !== undefined) s.oledBlack = Boolean(oledBlack);
    if (customAccent !== undefined) s.customAccent = customAccent;
    if (customHeading !== undefined) s.customHeading = customHeading;
  });
  return applyCurrentAppearance();
}

export function toggleWishlist(item) {
  let added = false;
  updateState((s) => {
    const idx = s.wishlist.findIndex((x) => x.id === item.id);
    if (idx >= 0) { s.wishlist.splice(idx, 1); added = false; }
    else { s.wishlist.unshift(item); added = true; }
  });
  return added;
}

export function isWishlisted(id) {
  return state.wishlist.some((x) => x.id === id);
}

export function addQuickNote(text, context = 'Library') {
  const clean = (text || '').trim();
  if (!clean) return;
  updateState((s) => {
    s.notes.unshift({ id: `n-${Date.now()}`, text: clean, context, createdAt: new Date().toLocaleString() });
    if (s.notes.length > 100) s.notes.length = 100;
  });
}

export function deleteQuickNote(id) {
  updateState((s) => { s.notes = s.notes.filter((n) => n.id !== id); });
}

// Imported files are kept in IndexedDB so they can be reopened after a reload.
export const localShelfFiles = {
  comics: [],
  books: [],
  audiobooks: [],
  music: [],
  videos: [],
};

export const SUPPORTED_LOCAL_EXTENSIONS = [
  'cbz', 'cbr', 'zip', 'pdf', 'epub', 'txt', 'md', 'markdown', 'html', 'htm', 'fb2', 'rtf', 'docx', 'mobi', 'azw3',
  'm4b', 'mp3', 'm4a', 'ogg', 'wav', 'flac', 'mp4', 'webm', 'mkv', 'mov', 'avi',
];

function shelfRequest(mode, operation) {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open('inkframe-library', 1);
    request.onupgradeneeded = () => request.result.createObjectStore('files', { keyPath: 'id' });
    request.onerror = () => reject(request.error);
    request.onsuccess = () => {
      const db = request.result;
      const transaction = db.transaction('files', mode);
      const result = operation(transaction.objectStore('files'));
      transaction.oncomplete = () => { db.close(); resolve(result.result); };
      transaction.onabort = () => { db.close(); reject(transaction.error); };
    };
  });
}

export async function restoreLocalShelf() {
  const entries = await shelfRequest('readonly', (store) => store.getAll());
  entries.sort((a, b) => b.importedAt - a.importedAt);
  for (const entry of entries) localShelfFiles[entry.bucket]?.push(entry);
}

export function recordRecentItem(item) {
  updateState((s) => {
    if (item.localId) {
      item = { ...item, openedAt: Date.now() };
      (s.shelfProgress ??= {})[item.localId] = { openedAt: item.openedAt, progress: item.progress, subtitle: item.subtitle };
    }
    s.recentItem = item;
    s.recentItems = [item, ...s.recentItems.filter((previous) => item.localId
      ? previous.localId !== item.localId
      : previous.route !== item.route || previous.title !== item.title)].slice(0, 20);
  });
}

export async function registerLocalFile(file, preferredBucket) {
  const ext = (file.name || '').split('.').pop().toLowerCase();
  if (!SUPPORTED_LOCAL_EXTENSIONS.includes(ext)) throw new Error('Unsupported file type');
  let bucket = 'books';
  if (['cbz', 'cbr', 'zip'].includes(ext)) bucket = 'comics';
  else if (ext === 'pdf') bucket = preferredBucket === 'comics' ? 'comics' : 'books';
  else if (['epub', 'txt', 'md', 'markdown', 'html', 'htm', 'fb2', 'rtf', 'docx', 'mobi', 'azw3'].includes(ext)) bucket = 'books';
  else if (['m4b'].includes(ext)) bucket = 'audiobooks';
  else if (['mp3', 'm4a', 'ogg', 'wav', 'flac'].includes(ext)) bucket = 'music';
  else if (['mp4', 'webm', 'mkv', 'mov', 'avi'].includes(ext)) bucket = 'videos';
  if (preferredBucket === 'audiobooks' && bucket === 'music') bucket = 'audiobooks';
  if (preferredBucket && preferredBucket !== bucket) throw new Error('This type belongs on a different shelf');
  const entry = { id: crypto.randomUUID(), file, name: file.name, relativePath: file.webkitRelativePath || '', size: file.size, ext, bucket, importedAt: Date.now() };
  await shelfRequest('readwrite', (store) => store.add(entry));
  localShelfFiles[bucket].unshift(entry);
  return entry;
}

export async function deleteLocalFile(entryId) {
  if (!entryId) return false;
  await shelfRequest('readwrite', (store) => store.delete(entryId));
  for (const list of Object.values(localShelfFiles)) {
    const idx = list.findIndex((item) => item.id === entryId);
    if (idx >= 0) list.splice(idx, 1);
  }
  updateState((s) => {
    s.recentItems = (s.recentItems || []).filter((r) => r.localId !== entryId);
    if (s.recentItem?.localId === entryId) s.recentItem = s.recentItems[0] || null;
    if (s.shelfProgress) delete s.shelfProgress[entryId];
    if (s.ereaderSyncedEntries) delete s.ereaderSyncedEntries[entryId];
    if (s.ereaderSkippedEntries) delete s.ereaderSkippedEntries[entryId];
  });
  return true;
}


export async function saveMusicStream(sourceUrl, title, existingId) {
  const address = new URL(sourceUrl);
  if (address.protocol !== 'https:' || address.username || address.password) throw new Error('Enter a valid HTTPS audio link.');
  address.hash = '';
  const streamUrl = address.href;
  const entry = await shelfRequest('readwrite', (store) => {
    const read = store.getAll();
    const result = { result: null };
    read.onsuccess = () => {
      const entries = read.result;
      if (entries.some((item) => item.id !== existingId && item.streamUrl === streamUrl)) {
        result.result = { error: 'This link already belongs to a track.' };
        return;
      }
      const previous = existingId && entries.find((item) => item.id === existingId && item.streamUrl);
      if (existingId && !previous) {
        result.result = { error: 'This track is no longer in the library.' };
        return;
      }
      const updated = previous ? { ...previous, streamUrl } : {
        id: crypto.randomUUID(), bucket: 'music', name: title, streamUrl,
        ext: 'stream', size: 0, importedAt: Date.now(),
      };
      store.put(updated);
      result.result = updated;
    };
    return result;
  });
  if (entry.error) throw new Error(entry.error);
  const index = localShelfFiles.music.findIndex((item) => item.id === entry.id);
  if (index < 0) localShelfFiles.music.unshift(entry);
  else localShelfFiles.music[index] = entry;
  return entry;
}
