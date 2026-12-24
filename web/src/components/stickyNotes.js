// Cute Living Note Companion Orb — idle float, natural blinks, curious eye gaze,
// velocity-driven squash/stretch/tilt, and magnetic bezel edge-snap physics.
import { closeModal, openModal, toast } from '../config.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { addQuickNote } from '../state.js?v=26';

const POS_KEY = 'inkframe_sticky_fab_pos_v2';

export function initStickyNotes(getContextLabel) {
  const fab = document.getElementById('sticky-fab');
  if (!fab) return;

  const EDGE_MARGIN = 16;
  const TOP_SAFE = 72;
  const BOTTOM_SAFE = 104;

  function applySavedPos() {
    try {
      const raw = localStorage.getItem(POS_KEY);
      if (!raw) return;
      const { side, yFrac } = JSON.parse(raw);
      if (typeof yFrac !== 'number') return;
      const w = fab.offsetWidth || 52;
      const h = fab.offsetHeight || 52;
      const maxY = Math.max(TOP_SAFE, window.innerHeight - h - BOTTOM_SAFE);
      fab.style.right = 'auto';
      fab.style.bottom = 'auto';
      fab.style.left = `${side === 'left' ? EDGE_MARGIN : Math.max(EDGE_MARGIN, window.innerWidth - w - EDGE_MARGIN)}px`;
      fab.style.top = `${Math.round(Math.max(TOP_SAFE, Math.min(maxY, TOP_SAFE + yFrac * (maxY - TOP_SAFE))))}px`;
    } catch { /* default dock-safe corner */ }
  }

  applySavedPos();
  window.addEventListener('resize', applySavedPos);

  // Living blink & curious glance loop
  const reduceMotion = () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
  let lifeTimer = null;
  function scheduleLife() {
    clearTimeout(lifeTimer);
    if (reduceMotion()) return;
    lifeTimer = setTimeout(() => {
      if (!fab.classList.contains('dragging') && !fab.classList.contains('happy')) {
        const roll = Math.random();
        if (roll < 0.65) {
          fab.classList.add('blinking');
          setTimeout(() => fab.classList.remove('blinking'), 150);
          if (roll < 0.2) {
            setTimeout(() => {
              fab.classList.add('blinking');
              setTimeout(() => fab.classList.remove('blinking'), 140);
            }, 220);
          }
        } else {
          const lx = ((Math.random() * 2 - 1) * 2.2).toFixed(2);
          const ly = ((Math.random() * 2 - 1) * 1.4).toFixed(2);
          fab.style.setProperty('--look-x', `${lx}px`);
          fab.style.setProperty('--look-y', `${ly}px`);
          setTimeout(() => {
            fab.style.setProperty('--look-x', '0px');
            fab.style.setProperty('--look-y', '0px');
          }, 1100);
        }
      }
      scheduleLife();
    }, 3200 + Math.random() * 2800);
  }
  scheduleLife();

  let downX = 0, downY = 0, startLeft = 0, startTop = 0;
  let lastX = 0, lastY = 0, lastT = 0, vx = 0, vy = 0;
  let dragging = false, activePointer = null, suppressClick = false;

  function flashHappy(ms = 480) {
    fab.classList.add('happy');
    setTimeout(() => fab.classList.remove('happy'), ms);
  }

  fab.addEventListener('pointerdown', (e) => {
    activePointer = e.pointerId;
    fab.setPointerCapture(e.pointerId);
    const rect = fab.getBoundingClientRect();
    downX = lastX = e.clientX;
    downY = lastY = e.clientY;
    lastT = performance.now();
    vx = 0;
    vy = 0;
    startLeft = rect.left;
    startTop = rect.top;
    dragging = false;
    fab.classList.add('happy');
    fab.style.transition = 'transform 90ms ease';
    fab.style.transform = 'scale(1.14, 0.86)';
  });

  fab.addEventListener('pointermove', (e) => {
    if (activePointer !== e.pointerId) return;
    const now = performance.now();
    const dt = Math.max(8, now - lastT) / 1000;
    vx = (e.clientX - lastX) / dt;
    vy = (e.clientY - lastY) / dt;
    lastX = e.clientX;
    lastY = e.clientY;
    lastT = now;

    const dx = e.clientX - downX;
    const dy = e.clientY - downY;
    if (!dragging && Math.hypot(dx, dy) > 8) {
      dragging = true;
      fab.classList.add('dragging');
      fab.classList.remove('happy');
      fab.style.right = 'auto';
      fab.style.bottom = 'auto';
      fab.style.transition = 'none';
    }
    if (dragging) {
      const w = fab.offsetWidth || 52;
      const h = fab.offsetHeight || 52;
      const maxX = Math.max(EDGE_MARGIN, window.innerWidth - w - EDGE_MARGIN);
      const maxY = Math.max(TOP_SAFE, window.innerHeight - h - BOTTOM_SAFE);
      fab.style.left = `${Math.round(Math.max(4, Math.min(maxX + 12, startLeft + dx)))}px`;
      fab.style.top = `${Math.round(Math.max(TOP_SAFE, Math.min(maxY, startTop + dy)))}px`;

      const speed = Math.hypot(vx, vy);
      const stretch = Math.min(0.16, speed / 2600);
      const sx = Math.abs(vx) >= Math.abs(vy) ? 1 + stretch : 1 - stretch * 0.7;
      const sy = Math.abs(vy) > Math.abs(vx) ? 1 + stretch : 1 - stretch * 0.7;
      const rot = Math.max(-16, Math.min(16, vx / 120));
      fab.style.transform = `scale(${sx.toFixed(3)}, ${sy.toFixed(3)}) rotate(${rot.toFixed(1)}deg)`;
      fab.style.setProperty('--look-x', `${Math.max(-2.6, Math.min(2.6, vx / 260)).toFixed(2)}px`);
      fab.style.setProperty('--look-y', `${Math.max(-2.0, Math.min(2.0, vy / 260)).toFixed(2)}px`);
    }
  });

  function finishPointer(isUp) {
    activePointer = null;
    fab.classList.remove('dragging');
    fab.style.setProperty('--look-x', '0px');
    fab.style.setProperty('--look-y', '0px');
    if (dragging) {
      const rect = fab.getBoundingClientRect();
      const w = rect.width || 52;
      const h = rect.height || 52;
      const maxY = Math.max(TOP_SAFE, window.innerHeight - h - BOTTOM_SAFE);
      const projX = rect.left + vx * 0.12;
      const projY = rect.top + vy * 0.12;
      const snapLeft = projX + w / 2 < window.innerWidth / 2;
      const targetX = snapLeft ? EDGE_MARGIN : Math.max(EDGE_MARGIN, window.innerWidth - w - EDGE_MARGIN);
      const targetY = Math.max(TOP_SAFE, Math.min(maxY, projY));
      const yRange = Math.max(1, maxY - TOP_SAFE);

      fab.style.transition = 'left 380ms cubic-bezier(0.34, 1.56, 0.64, 1), top 380ms cubic-bezier(0.34, 1.56, 0.64, 1), transform 320ms cubic-bezier(0.34, 1.56, 0.64, 1)';
      fab.style.left = `${Math.round(targetX)}px`;
      fab.style.top = `${Math.round(targetY)}px`;
      fab.style.transform = 'scale(1, 1) rotate(0deg)';
      setTimeout(() => { fab.style.transition = ''; fab.style.transform = ''; }, 400);

      localStorage.setItem(POS_KEY, JSON.stringify({
        side: snapLeft ? 'left' : 'right',
        yFrac: Math.max(0, Math.min(1, (targetY - TOP_SAFE) / yRange)),
      }));
      dragging = false;
      suppressClick = true;
      setTimeout(() => { suppressClick = false; }, 0);
    } else if (isUp) {
      fab.style.transition = 'transform 300ms cubic-bezier(0.34, 1.65, 0.64, 1)';
      fab.style.transform = 'scale(1, 1)';
      setTimeout(() => { fab.style.transition = ''; fab.style.transform = ''; }, 320);
      flashHappy(520);
    } else {
      fab.classList.remove('happy');
      fab.style.transition = '';
      fab.style.transform = '';
    }
  }

  fab.addEventListener('pointerup', (e) => { if (activePointer === e.pointerId) finishPointer(true); });
  fab.addEventListener('pointercancel', () => finishPointer(false));
  fab.addEventListener('click', () => {
    if (!suppressClick) openQuickNotesDrawer(getContextLabel());
  });
}

export function openQuickNotesDrawer(contextLabel = 'Library') {
  openModal({
    title: 'Sticky Notes',
    bodyHtml: `
      <label class="quick-note-label" for="qn-input">Note</label>
      <textarea id="qn-input" class="quick-note-input" rows="8" placeholder="Write a sticky note…"></textarea>
      <div class="quick-note-actions">
        <button type="button" class="text-link-btn" id="qn-hide">Hide note button</button>
        <div style="display:flex;align-items:center;gap:8px">
          <a href="#/notes" class="text-link-btn" id="qn-all">All notes ›</a>
          <button type="button" class="btn btn-primary btn-sm" id="qn-save">Save note</button>
        </div>
      </div>
    `,
    onMount: (slot, close) => {
      const input = slot.querySelector('#qn-input');
      slot.querySelector('#qn-hide').onclick = () => {
        document.getElementById('sticky-fab').hidden = true;
        close();
      };
      slot.querySelector('#qn-all')?.addEventListener('click', () => { closeModal(); });
      slot.querySelector('#qn-save')?.addEventListener('click', () => {
        const val = input?.value || '';
        if (!val.trim()) return;
        addQuickNote(val, contextLabel);
        recordRewardEvent('note');
        toast('Note saved.');
        if (input) input.value = '';
        close();
      });
      input?.focus();
    },
  });
}
