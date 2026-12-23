// Runtime configuration, safe DOM/HTML helpers, toast & modal primitives.
// API base URL is locked to the hosted Inkframe origin (users cannot redirect traffic to arbitrary servers).

export function getApiBaseUrl() {
  if (window.location.origin && window.location.origin !== 'null') {
    return window.location.origin.replace(/\/+$/, '');
  }
  return 'http://127.0.0.1:18766';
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

export function withViewTransition(fn) {
  const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
  if (!reduced && typeof document.startViewTransition === 'function') {
    try {
      const vt = document.startViewTransition(() => { fn(); });
      vt?.ready?.catch(() => {});
      vt?.finished?.catch(() => {});
      return vt;
    } catch { /* fallback */ }
  }
  fn();
  return null;
}

export function toast(message, durationMs = 2800) {
  const root = document.getElementById('toast-root');
  if (!root) return;
  while (root.children.length >= 3) {
    root.firstElementChild?.remove();
  }
  const el = document.createElement('div');
  el.className = 'toast';
  const dot = document.createElement('span');
  dot.className = 'toast-dot';
  dot.setAttribute('aria-hidden', 'true');
  const text = document.createElement('span');
  text.className = 'toast-text';
  text.textContent = String(message ?? '');
  el.append(dot, text);
  root.appendChild(el);
  setTimeout(() => {
    el.classList.add('toast-leaving');
    setTimeout(() => el.remove(), 220);
  }, durationMs);
}

let cleanupModal;
let escListener;

const BACK_ICON = '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M15 18l-6-6 6-6"/></svg>';
const CLOSE_ICON = '<svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M18 6L6 18M6 6l12 12"/></svg>';

export function openModal({ title, bodyHtml, wide = false, sheet = false, fullscreen = false, onMount = null, onClose = null }) {
  const root = document.getElementById('modal-root');
  if (!root) return;
  cleanupModal?.();
  if (escListener) {
    document.removeEventListener('keydown', escListener);
    escListener = null;
  }
  cleanupModal = onClose;
  root.classList.remove('hidden');
  const isSheet = Boolean(sheet && !fullscreen);
  root.classList.toggle('modal-sheet', isSheet);
  root.classList.toggle('modal-fullscreen', Boolean(fullscreen));
  document.body.classList.toggle('sheet-open', isSheet);
  root.innerHTML = fullscreen ? `
    <div class="modal-card modal-page">
      <div class="modal-head modal-page-head">
        <button type="button" class="ink-icon-btn surface" id="modal-close-btn" aria-label="Go back">${BACK_ICON}</button>
        <h3>${esc(title)}</h3>
      </div>
      <div class="modal-body" id="modal-body-slot">${bodyHtml}</div>
    </div>
  ` : `
    <div class="modal-card ${wide ? 'reader-wide' : ''}">
      ${isSheet ? '<div class="sheet-handle" aria-hidden="true"></div>' : ''}
      <div class="modal-head">
        <h3>${esc(title)}</h3>
        <button type="button" class="modal-close-circle" id="modal-close-btn" aria-label="Close">${CLOSE_ICON}</button>
      </div>
      <div class="modal-body" id="modal-body-slot">${bodyHtml}</div>
    </div>
  `;
  const close = () => closeModal();
  root.querySelector('#modal-close-btn')?.addEventListener('click', close);
  root.onclick = (e) => { if (!fullscreen && e.target === root) close(); };
  if (!fullscreen) {
    escListener = (e) => { if (e.key === 'Escape') close(); };
    document.addEventListener('keydown', escListener);
  }
  if (isSheet) {
    const card = root.querySelector('.modal-card');
    const handle = root.querySelector('.sheet-handle');
    const head = root.querySelector('.modal-head');
    const startTargets = [handle, head].filter(Boolean);
    let dragging = false;
    let startY = 0;
    let deltaY = 0;
    const onDown = (e) => {
      if (e.target.closest('button, a, input, select, textarea')) return;
      dragging = true;
      startY = e.clientY;
      deltaY = 0;
      card.style.transition = 'none';
      e.currentTarget.setPointerCapture?.(e.pointerId);
    };
    const onMove = (e) => {
      if (!dragging) return;
      deltaY = Math.max(0, e.clientY - startY);
      card.style.transform = `translateY(${deltaY}px)`;
      card.style.opacity = String(Math.max(0.55, 1 - deltaY / 320));
    };
    const onUp = () => {
      if (!dragging) return;
      dragging = false;
      card.style.transition = 'transform 240ms var(--ease-spring), opacity 200ms ease';
      if (deltaY > 90) {
        card.style.transform = 'translateY(100%)';
        card.style.opacity = '0';
        setTimeout(close, 160);
      } else {
        card.style.transform = '';
        card.style.opacity = '';
      }
    };
    for (const t of startTargets) {
      t.addEventListener('pointerdown', onDown);
      t.addEventListener('pointermove', onMove);
      t.addEventListener('pointerup', onUp);
      t.addEventListener('pointercancel', onUp);
    }
  }
  if (onMount) onMount(root.querySelector('#modal-body-slot'), close);
}

export function closeModal() {
  const root = document.getElementById('modal-root');
  if (!root) return;
  if (escListener) {
    document.removeEventListener('keydown', escListener);
    escListener = null;
  }
  const cleanup = cleanupModal;
  cleanupModal = null;
  cleanup?.();
  root.classList.add('hidden');
  root.classList.remove('modal-sheet', 'modal-fullscreen');
  document.body.classList.remove('sheet-open');
  root.innerHTML = '';
}
