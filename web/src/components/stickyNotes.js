// Draggable Floating Quick Notes Assistant — mirrors Android's StickyNotesAssistant.kt!
import { esc, openModal, toast } from '../config.js';
import { openQuoteCardStudio } from './quoteCardStudio.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { addQuickNote, deleteQuickNote, getState, updateState } from '../state.js?v=3';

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
  let editingId = null;
  function renderHtml() {
    const notes = getState().notes || [];
    return `
      <label class="quick-note-label" for="qn-input">Note</label>
      <textarea id="qn-input" class="quick-note-input" rows="7" placeholder="Write a sticky note…"></textarea>
      <div class="quick-note-actions">
        <button type="button" class="text-link-btn" id="qn-hide">Hide note button</button>
        <button type="button" class="btn btn-primary btn-sm" id="qn-save">Save note</button>
      </div>
      <div id="qn-list" style="display:flex;flex-direction:column;gap:8px">
        ${notes.length === 0
          ? `<div style="color:var(--muted);font-size:13px">No notes saved yet.</div>`
          : notes.map((n) => `
            <div style="background:var(--surface);padding:11px 13px;border-radius:10px;border:1px solid var(--rule)">
              <button type="button" class="quick-note-card" data-edit-note="${esc(n.id)}">${esc(n.text)}</button>
              <div style="display:flex;justify-content:space-between;align-items:center;font-size:11.5px;color:var(--muted)">
                <span>${esc(n.context)} · ${esc(n.createdAt)}</span>
                <div style="display:flex;gap:4px">
                  <button type="button" class="btn btn-ghost btn-sm" data-card-note="${esc(n.id)}">🎨 Card</button>
                  <button type="button" class="btn btn-ghost btn-sm" data-del-note="${esc(n.id)}">Delete</button>
                </div>
              </div>
            </div>
          `).join('')}
      </div>
    `;
  }

  openModal({
    title: 'Sticky Notes',
    bodyHtml: renderHtml(),
    onMount: (slot) => {
      function bind() {
        const input = slot.querySelector('#qn-input');
        const save = slot.querySelector('#qn-save');
        slot.querySelector('#qn-hide').onclick = () => {
          document.getElementById('sticky-fab').hidden = true;
          document.getElementById('modal-close-btn').click();
        };
        slot.querySelectorAll('[data-edit-note]').forEach((button) => {
          button.onclick = () => {
            editingId = button.dataset.editNote;
            input.value = getState().notes.find((note) => note.id === editingId).text;
            save.textContent = 'Update note';
            input.focus();
          };
        });
        slot.querySelector('#qn-save')?.addEventListener('click', () => {
          const val = slot.querySelector('#qn-input')?.value || '';
          if (!val.trim()) return;
          if (editingId) {
            updateState((state) => {
              const note = state.notes.find((item) => item.id === editingId);
              if (note) note.text = val.trim();
            });
            editingId = null;
          } else {
            addQuickNote(val, contextLabel);
            recordRewardEvent('note');
          }
          toast('Note saved.');
          slot.innerHTML = renderHtml();
          bind();
        });
        slot.querySelectorAll('[data-card-note]').forEach((btn) => {
          btn.addEventListener('click', () => {
            const note = (getState().notes || []).find((n) => n.id === btn.dataset.cardNote);
            if (!note) return;
            openQuoteCardStudio({ quote: note.text, source: note.context || 'Sticky Note', kind: 'Sticky Note' });
          });
        });
        slot.querySelectorAll('[data-del-note]').forEach((btn) => {
          btn.addEventListener('click', () => {
            if (editingId === btn.dataset.delNote) editingId = null;
            deleteQuickNote(btn.dataset.delNote);
            slot.innerHTML = renderHtml();
            bind();
          });
        });
      }
      bind();
    },
  });
}
