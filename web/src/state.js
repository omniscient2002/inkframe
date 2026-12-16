// Centralized Inkframe state persisted to localStorage — mirrors Android SharedPreferences ("reader").
import { applyInkframePalette } from './theme.js';

const KEY = 'inkframe_web_state_v2';

const defaultState = {
  colorPreset: 'KYOTO_KINTSUGI', // Rich dark Inkframe default matching Android dark feel; all 18 presets selectable in Settings!
  themeMode: 'system', // 'system' | 'light' | 'dark'
  oledBlack: false,
  region: (navigator.language || '').toUpperCase().includes('IN') ? 'IN' : 'US',
  profile: {
    name: 'Alex Reader',
    handle: 'alex_reader',
    bio: 'Collecting books, comics, audiobooks & daily reads in Inkframe.',
  },
  activity: {
    streakDays: 3,
    dailyGoalMinutes: 30,
    focusMinutesToday: 0,
    sessions: [
      { title: 'Pride and Prejudice', kind: 'Books', minutes: 18, date: 'Today' },
      { title: 'The Rest Is History', kind: 'Podcasts', minutes: 24, date: 'Yesterday' },
    ],
  },
  collections: [
    { id: 'col-weekend', name: 'Weekend Reads', items: [] },
    { id: 'col-study', name: 'Deep Focus & Learning', items: [] },
  ],
  wishlist: [],
  notes: [],
  recentItem: null, // { kind, title, subtitle, progress, route }
  partners: {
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
  return applyInkframePalette(state.colorPreset, state.themeMode, state.oledBlack);
}

export function setAppearance({ colorPreset, themeMode, oledBlack }) {
  updateState((s) => {
    if (colorPreset !== undefined) s.colorPreset = colorPreset;
    if (themeMode !== undefined) s.themeMode = themeMode;
    if (oledBlack !== undefined) s.oledBlack = Boolean(oledBlack);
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

// Runtime in-memory imported local files per session (Comics, Books, Audiobooks, Music, Videos)
export const localShelfFiles = {
  comics: [],
  books: [],
  audiobooks: [],
  music: [],
  videos: [],
};

export function registerLocalFile(file) {
  const ext = (file.name || '').split('.').pop().toLowerCase();
  let bucket = 'books';
  if (['cbz', 'zip', 'pdf'].includes(ext)) bucket = 'comics';
  else if (['epub', 'txt', 'md'].includes(ext)) bucket = 'books';
  else if (['m4b'].includes(ext)) bucket = 'audiobooks';
  else if (['mp3', 'm4a', 'ogg', 'wav', 'flac'].includes(ext)) bucket = 'music';
  else if (['mp4', 'webm', 'mkv', 'mov'].includes(ext)) bucket = 'videos';
  const entry = { id: `loc-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`, file, name: file.name, size: file.size, ext, bucket };
  localShelfFiles[bucket].unshift(entry);
  updateState((s) => {
    s.recentItem = { kind: bucket, title: file.name.replace(/\.[^.]+$/, ''), subtitle: `Local ${bucket}`, route: `#/${bucket}` };
  });
  return entry;
}
