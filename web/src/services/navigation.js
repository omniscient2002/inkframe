// History-aware in-app navigation & unified topbar "+ Add" action registry.
// Ensures Back (<) always returns to the real previous screen instead of jumping to #/home!

const TOP_LEVEL_IDS = new Set(['home', 'community', 'activity', 'profile']);
const navStack = [];
let navigatingBack = false;
let currentAddAction = null;

function normalizeHash(rawHash) {
  const h = String(rawHash || '').trim();
  if (!h || h === '#' || h === '#/') return '#/home';
  return h.startsWith('#/') ? h : `#/${h.replace(/^#?\/?/, '')}`;
}

export function routeIdOf(hash) {
  const clean = normalizeHash(hash).replace(/^#\//, '');
  return (clean.split('?')[0] || 'home').toLowerCase();
}

export function recordRoute(rawHash) {
  const normalized = normalizeHash(rawHash);
  if (navigatingBack) {
    navigatingBack = false;
    if (!navStack.length || navStack[navStack.length - 1] !== normalized) {
      navStack.push(normalized);
    }
    return;
  }
  const prev = navStack[navStack.length - 1];
  if (prev === normalized) return;

  // Keep the stack bounded and clean without losing multi-step back trails
  // (e.g., Home -> Books -> Free Library -> Back -> Books -> Back -> Home,
  //  or Profile -> Pro -> Bookstore -> Back -> Pro -> Back -> Profile).
  const id = routeIdOf(normalized);
  if (TOP_LEVEL_IDS.has(id) && navStack.length > 0 && TOP_LEVEL_IDS.has(routeIdOf(prev))) {
    // Switching directly between bottom tabs replaces only if revisiting same tab earlier,
    // otherwise keeps clean history so Back works from sub-screens opened from any tab.
    navStack.push(normalized);
  } else {
    navStack.push(normalized);
  }
  if (navStack.length > 40) navStack.splice(0, navStack.length - 40);
}

export function canGoBack() {
  return navStack.length > 1;
}

export function peekPreviousRoute(fallback = '#/home') {
  return navStack.length > 1 ? navStack[navStack.length - 2] : fallback;
}

export function goBack(fallback = '#/home') {
  if (navStack.length > 1) {
    navStack.pop(); // remove current
    const target = navStack[navStack.length - 1] || fallback;
    navigatingBack = true;
    if (normalizeHash(window.location.hash) === target) {
      navigatingBack = false;
      window.dispatchEvent(new HashChangeEvent('hashchange'));
    } else {
      window.location.hash = target;
    }
    return target;
  }
  const fb = normalizeHash(fallback);
  navigatingBack = true;
  window.location.hash = fb;
  return fb;
}

export function setTopbarAddAction(handler) {
  currentAddAction = typeof handler === 'function' ? handler : null;
}

export function clearTopbarAddAction() {
  currentAddAction = null;
}

export function triggerTopbarAddAction() {
  if (typeof currentAddAction === 'function') {
    currentAddAction();
    return true;
  }
  return false;
}
