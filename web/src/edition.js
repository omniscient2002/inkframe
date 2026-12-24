export function isPlayStoreEdition() {
  if (typeof window === 'undefined') return false;
  if (window.__INKFRAME_PLAYSTORE__ === true) return true;
  try {
    return new URLSearchParams(window.location.search).get('edition') === 'playstore';
  } catch {
    return false;
  }
}

export const SUPPORT_PAGE_URL = 'https://ko-fi.com/inkframe';
