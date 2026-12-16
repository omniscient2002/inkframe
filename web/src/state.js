// Centralized reactive store backed by localStorage — keeps UI state predictable and maintainable.

const KEY = 'inkframe_web_state_v1';

const defaultState = {
  theme: 'paper', // 'paper' | 'midnight' | 'oled'
  region: (navigator.language || '').toUpperCase().includes('IN') ? 'IN' : 'US',
  wishlist: [], // array of StoreTitle objects
  savedArticles: [], // array of { title, link, source }
  followedPodcasts: [], // array of feedUrl
  notes: [], // array of { id, text, context, createdAt }
  recentItem: null, // { type, title, subtitle, route }
  focusMinutesToday: 0,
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
      partners: { ...defaultState.partners, ...(parsed.partners || {}) },
    };
  } catch {
    return structuredClone(defaultState);
  }
}

let state = loadState();
const listeners = new Set();

function persist() {
  try {
    localStorage.setItem(KEY, JSON.stringify(state));
  } catch { /* ignore quota */ }
}

export function getState() {
  return state;
}

export function updateState(mutator) {
  mutator(state);
  persist();
  listeners.forEach((fn) => fn(state));
}

export function subscribe(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export function applyTheme(theme) {
  const valid = ['paper', 'midnight', 'oled'].includes(theme) ? theme : 'paper';
  document.documentElement.setAttribute('data-theme', valid);
  const meta = document.getElementById('theme-color-meta');
  if (meta) {
    meta.setAttribute('content', valid === 'paper' ? '#F7F3EA' : valid === 'oled' ? '#000000' : '#111318');
  }
  updateState((s) => { s.theme = valid; });
}

export function toggleWishlist(item) {
  let added = false;
  updateState((s) => {
    const idx = s.wishlist.findIndex((x) => x.id === item.id);
    if (idx >= 0) {
      s.wishlist.splice(idx, 1);
      added = false;
    } else {
      s.wishlist.unshift(item);
      added = true;
    }
  });
  return added;
}

export function isWishlisted(id) {
  return state.wishlist.some((x) => x.id === id);
}

export function addQuickNote(text, context = 'Web') {
  const clean = (text || '').trim();
  if (!clean) return;
  updateState((s) => {
    s.notes.unshift({
      id: `n-${Date.now()}`,
      text: clean,
      context,
      createdAt: new Date().toLocaleString(),
    });
    if (s.notes.length > 100) s.notes.length = 100;
  });
}

export function deleteQuickNote(id) {
  updateState((s) => {
    s.notes = s.notes.filter((n) => n.id !== id);
  });
}
