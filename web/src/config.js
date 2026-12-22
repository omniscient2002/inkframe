// Runtime configuration, safe DOM/HTML helpers, toast & modal primitives.

const STORAGE_API_KEY = 'inkframe_api_base_url';

export function getApiBaseUrl() {
  const params = new URLSearchParams(window.location.search);
  const fromQuery = params.get('api')?.trim();
  if (fromQuery && /^https?:\/\//i.test(fromQuery)) {
    const clean = fromQuery.replace(/\/+$/, '');
    localStorage.setItem(STORAGE_API_KEY, clean);
    return clean;
  }
  const saved = localStorage.getItem(STORAGE_API_KEY)?.trim();
  if (saved) return saved.replace(/\/+$/, '');
  // If hosted directly by InkframeDevServer or same-origin reverse proxy, use same origin!
  if (window.location.origin && window.location.origin !== 'null') {
    return window.location.origin.replace(/\/+$/, '');
  }
  return 'http://127.0.0.1:18766';
}

export function setApiBaseUrl(url) {
  const clean = (url || '').trim().replace(/\/+$/, '');
  if (!clean) {
    localStorage.removeItem(STORAGE_API_KEY);
  } else {
    localStorage.setItem(STORAGE_API_KEY, clean);
  }
}

export function esc(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

export function formatBytes(bytes) {
  const n = Number(bytes) || 0;
  if (n <= 0) return 'Free';
  if (n < 1024 * 1024) return `${Math.max(1, Math.round(n / 1024))} KB`;
  return `${(n / (1024 * 1024)).toFixed(1)} MB`;
}

export function initialsOf(title) {
  return String(title || 'IF')
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0].toUpperCase())
    .join('') || 'IF';
}

export function formatClock(sec) {
  const s = Math.max(0, Math.floor(Number(sec) || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const rem = s % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(rem).padStart(2, '0')}`;
  return `${m}:${String(rem).padStart(2, '0')}`;
}

export function toast(message, durationMs = 2600) {
  const root = document.getElementById('toast-root');
  if (!root) return;
  const el = document.createElement('div');
  el.className = 'toast';
  el.textContent = message;
  root.appendChild(el);
  setTimeout(() => el.remove(), durationMs);
}

let cleanupModal;

export function openModal({ title, bodyHtml, wide = false, sheet = false, fullscreen = false, onMount = null, onClose = null }) {
  const root = document.getElementById('modal-root');
  if (!root) return;
  cleanupModal?.();
  cleanupModal = onClose;
  root.classList.remove('hidden');
  root.classList.toggle('modal-sheet', Boolean(sheet && !fullscreen));
  root.classList.toggle('modal-fullscreen', Boolean(fullscreen));
  root.innerHTML = fullscreen ? `
    <div class="modal-card modal-page">
      <div class="modal-head modal-page-head">
        <button type="button" class="ink-icon-btn surface" id="modal-close-btn" aria-label="Go back">‹</button>
        <h3>${esc(title)}</h3>
      </div>
      <div class="modal-body" id="modal-body-slot">${bodyHtml}</div>
    </div>
  ` : `
    <div class="modal-card ${wide ? 'reader-wide' : ''}">
      <div class="modal-head">
        <h3>${esc(title)}</h3>
        <button type="button" class="btn btn-secondary btn-sm" id="modal-close-btn">Close</button>
      </div>
      <div class="modal-body" id="modal-body-slot">${bodyHtml}</div>
    </div>
  `;
  const close = () => closeModal();
  root.querySelector('#modal-close-btn')?.addEventListener('click', close);
  root.onclick = (e) => { if (!fullscreen && e.target === root) close(); };
  if (onMount) onMount(root.querySelector('#modal-body-slot'), close);
}

export function closeModal() {
  const root = document.getElementById('modal-root');
  if (!root) return;
  const cleanup = cleanupModal;
  cleanupModal = null;
  cleanup?.();
  root.classList.add('hidden');
  root.classList.remove('modal-sheet', 'modal-fullscreen');
  root.innerHTML = '';
}
