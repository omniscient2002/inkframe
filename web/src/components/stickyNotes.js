// Draggable Floating Quick Notes Assistant — clean, minimal sticky-note capture (mirrors StickyNotesAssistant.kt).
import { closeModal, openModal, toast } from '../config.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { addQuickNote } from '../state.js?v=26';

const POS_KEY = 'inkframe_sticky_fab_pos_v1';

export function initStickyNotes(getContextLabel) {
  const fab = document.getElementById('sticky-fab');
  if (!fab) return;

  function applySavedPos() {
    try {
      const raw = localStorage.getItem(POS_KEY);
      if (!raw) return;
      const { xFrac, yFrac } = JSON.parse(raw);
      if (typeof xFrac !== 'number' || typeof yFrac !== 'number') return;
      const maxX = Math.max(8, window.innerWidth - fab.offsetWidth - 8);
      const maxY = Math.max(8, window.innerHeight - fab.offsetHeight - 8);
      fab.style.right = 'auto';
      fab.style.left = `${Math.round(Math.max(8, Math.min(maxX, xFrac * maxX)))}px`;
      fab.style.top = `${Math.round(Math.max(8, Math.min(maxY, yFrac * maxY)))}px`;
      fab.style.bottom = 'auto';
    } catch { /* default corner */ }
  }

  applySavedPos();
  window.addEventListener('resize', applySavedPos);

  let downX = 0, downY = 0, startLeft = 0, startTop = 0, dragging = false, activePointer = null;

  fab.addEventListener('pointerdown', (e) => {
    activePointer = e.pointerId;
    fab.setPointerCapture(e.pointerId);
    const rect = fab.getBoundingClientRect();
    downX = e.clientX;
    downY = e.clientY;
    startLeft = rect.left;
    startTop = rect.top;
    dragging = false;
  });

  fab.addEventListener('pointermove', (e) => {
    if (activePointer !== e.pointerId) return;
    const dx = e.clientX - downX;
    const dy = e.clientY - downY;
    if (!dragging && Math.hypot(dx, dy) > 8) {
      dragging = true;
      fab.classList.add('dragging');
      fab.style.right = 'auto';
      fab.style.bottom = 'auto';
    }
    if (dragging) {
      const maxX = Math.max(8, window.innerWidth - fab.offsetWidth - 8);
      const maxY = Math.max(8, window.innerHeight - fab.offsetHeight - 8);
      const nx = Math.max(8, Math.min(maxX, startLeft + dx));
      const ny = Math.max(8, Math.min(maxY, startTop + dy));
      fab.style.left = `${Math.round(nx)}px`;
      fab.style.top = `${Math.round(ny)}px`;
    }
  });

  let suppressClick = false;
  fab.addEventListener('pointerup', (e) => {
    if (activePointer !== e.pointerId) return;
    activePointer = null;
    fab.classList.remove('dragging');
    if (dragging) {
      const rect = fab.getBoundingClientRect();
      const maxX = Math.max(1, window.innerWidth - fab.offsetWidth - 8);
      const maxY = Math.max(1, window.innerHeight - fab.offsetHeight - 8);
      localStorage.setItem(POS_KEY, JSON.stringify({
        xFrac: Math.max(0, Math.min(1, rect.left / maxX)),
        yFrac: Math.max(0, Math.min(1, rect.top / maxY)),
      }));
      dragging = false;
      suppressClick = true;
      setTimeout(() => { suppressClick = false; }, 0);
    }
  });
  fab.addEventListener('pointercancel', () => {
    activePointer = null;
    dragging = false;
    fab.classList.remove('dragging');
  });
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
