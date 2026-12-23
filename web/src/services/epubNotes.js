import { esc, toast } from '../config.js';
import { getState, updateState } from '../state.js?v=26';

const TONES = [['amber', 'Amber'], ['mint', 'Mint'], ['ocean', 'Ocean'], ['rose', 'Rose']];

export const annotationPanels = [
  ['ep-marks', 'ep-marks-panel'],
  ['ep-notes', 'ep-notes-panel'],
];

export const annotationButtons = `<button type="button" class="btn btn-secondary" id="ep-mark">Bookmark this spot</button>
  <button type="button" class="btn btn-secondary" id="ep-marks" aria-expanded="false">Bookmarks</button>
  <button type="button" class="btn btn-secondary" id="ep-notes" aria-expanded="false">Highlights &amp; notes</button>`;
export const annotationMarkup = `<div class="epub-panel" id="ep-marks-panel" hidden></div>
  <div class="epub-panel" id="ep-notes-panel" hidden></div>
  <div class="epub-selection" id="ep-selection" hidden><button type="button" class="btn btn-secondary" id="ep-highlight">Highlight</button><button type="button" class="btn btn-primary" id="ep-add-note">Add note</button></div>`;

function textNodes(body) {
  const walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT);
  const nodes = [];
  let offset = 0;
  while (walker.nextNode()) {
    const node = walker.currentNode;
    if (!node.length) continue;
    nodes.push({ node, offset, end: offset + node.length });
    offset += node.length;
  }
  return nodes;
}

export function textRange(body, start, end = start + 1) {
  const nodes = textNodes(body);
  const first = nodes.find((entry) => entry.end > start);
  const last = nodes.find((entry) => entry.end >= end) || nodes.at(-1);
  if (!first || !last || end <= start) return null;
  const range = document.createRange();
  range.setStart(first.node, start - first.offset);
  range.setEnd(last.node, Math.min(last.node.length, end - last.offset));
  return range;
}

export function firstVisibleOffset(slot, body) {
  const top = slot.querySelector('.epub-actions').getBoundingClientRect().bottom;
  const pages = body.closest('.epub-reader[data-mode="pages"]') && body.parentElement;
  if (pages) {
    const view = pages.getBoundingClientRect();
    const range = document.createRange();
    for (const { node, offset } of textNodes(body)) {
      if (!node.data.trim()) continue;
      range.selectNodeContents(node);
      if (![...range.getClientRects()].some((rect) => rect.right > view.left + 1 && rect.left < view.right - 1)) continue;
      let low = 0;
      let high = node.length - 1;
      while (low < high) {
        const cursor = (low + high) >> 1;
        range.setStart(node, cursor);
        range.setEnd(node, cursor + 1);
        if (range.getBoundingClientRect().right <= view.left + 1) low = cursor + 1;
        else high = cursor;
      }
      return offset + low;
    }
    return 0;
  }
  for (const { node, offset } of textNodes(body)) {
    if (!node.data.trim()) continue;
    const range = document.createRange();
    range.selectNodeContents(node);
    if (range.getBoundingClientRect().bottom <= top) continue;
    let low = 0;
    let high = node.length - 1;
    while (low < high) {
      const cursor = (low + high) >> 1;
      range.setStart(node, cursor);
      range.setEnd(node, cursor + 1);
      if (range.getBoundingClientRect().bottom <= top) low = cursor + 1;
      else high = cursor;
    }
    return offset + low;
  }
  return 0;
}

export function jumpToText(slot, body, offset) {
  const range = textRange(body, offset);
  if (!range) return;
  const pages = body.closest('.epub-reader[data-mode="pages"]') && body.parentElement;
  if (pages && pages.clientWidth) {
    const left = range.getBoundingClientRect().left - pages.getBoundingClientRect().left + pages.scrollLeft;
    pages.scrollLeft = Math.max(0, Math.floor(left / pages.clientWidth) * pages.clientWidth);
    return;
  }
  const header = slot.querySelector('.epub-actions').getBoundingClientRect();
  slot.scrollTop += range.getBoundingClientRect().top - header.bottom - 6;
}

function clearHighlights() {
  TONES.forEach(([tone]) => window.CSS?.highlights?.delete('inkframe-epub-' + tone));
}

export function attachAnnotations(slot, bookId, title, currentSection, showPanel, jump) {
  const body = slot.querySelector('#ep-body');
  const toolbar = slot.querySelector('#ep-selection');
  const marks = slot.querySelector('#ep-marks-panel');
  const notes = slot.querySelector('#ep-notes-panel');
  const read = () => getState().epubNotes?.[bookId] || { bookmarks: [], highlights: [] };
  const edit = (mutate) => updateState((state) => {
    const books = state.epubNotes ??= {};
    mutate(books[bookId] ??= { bookmarks: [], highlights: [] });
  });
  let selected = null;

  function paintHighlights() {
    clearHighlights();
    if (!window.CSS?.highlights || !window.Highlight) return;
    const groups = new Map();
    const section = currentSection().path;
    const text = body.textContent;
    for (const note of read().highlights) {
      if (note.path !== section || text.slice(note.start, note.end) !== note.quote) continue;
      const range = textRange(body, note.start, note.end);
      if (!range) continue;
      if (!groups.has(note.tone)) groups.set(note.tone, []);
      groups.get(note.tone).push(range);
    }
    for (const [tone, ranges] of groups) CSS.highlights.set('inkframe-epub-' + tone, new Highlight(...ranges));
  }

  function captureSelection() {
    const selection = window.getSelection();
    if (!selection || selection.isCollapsed || !selection.rangeCount) { toolbar.hidden = true; return; }
    const range = selection.getRangeAt(0);
    if (!body.contains(range.startContainer) || !body.contains(range.endContainer)) { toolbar.hidden = true; return; }
    const before = document.createRange();
    before.selectNodeContents(body);
    before.setEnd(range.startContainer, range.startOffset);
    const start = before.toString().length;
    const quote = range.toString();
    if (!quote.trim()) { toolbar.hidden = true; return; }
    selected = { ...currentSection(), start, end: start + quote.length, quote, tone: 'amber', note: '' };
    toolbar.hidden = false;
  }
  document.addEventListener('selectionchange', captureSelection);
  toolbar.addEventListener('pointerdown', (event) => event.preventDefault());

  function saveHighlight(item) {
    const existing = read().highlights.find((note) =>
      note.path === item.path && note.start === item.start && note.end === item.end);
    const next = { ...item, id: item.id || existing?.id || crypto.randomUUID() };
    edit((book) => {
      const index = book.highlights.findIndex((note) => note.id === next.id);
      if (index < 0) book.highlights.push(next);
      else book.highlights[index] = next;
    });
    selected = null;
    window.getSelection()?.removeAllRanges();
    toolbar.hidden = true;
    paintHighlights();
  }

  function noteEditor(item) {
    notes.innerHTML = `<form class="epub-note-form">
      <blockquote>${esc(item.quote.trim())}</blockquote>
      <label>Note<textarea name="note" rows="4" maxlength="3000">${esc(item.note)}</textarea></label>
      <label>Highlight color<select name="tone">${TONES.map(([id,label]) => `<option value="${id}" ${id === item.tone ? 'selected' : ''}>${label}</option>`).join('')}</select></label>
      <div><button type="submit" class="btn btn-primary">Save</button><button type="button" class="btn btn-secondary" data-cancel>Cancel</button></div>
    </form>`;
    if (notes.hidden) showPanel(notes.id);
    const form = notes.querySelector('form');
    form.onsubmit = (event) => {
      event.preventDefault();
      saveHighlight({ ...item, note: form.elements.note.value.trim(), tone: form.elements.tone.value });
      renderNotes();
    };
    form.querySelector('[data-cancel]').onclick = renderNotes;
    form.elements.note.focus();
  }

  function exportNotes() {
    const highlights = read().highlights;
    if (!highlights.length) { toast('Highlight a passage first.'); return; }
    const markdown = ['# ' + title.replace(/[\r\n]+/g, ' '), ...highlights.map((item) => [
      '## ' + item.label.replace(/[\r\n]+/g, ' '),
      item.quote.trim().split(/\r?\n/).map((line) => '> ' + line).join('\n'),
      item.note,
    ].filter(Boolean).join('\n\n'))].join('\n\n');
    const link = document.createElement('a');
    link.download = (title.replace(/[<>:"/\\|?*]/g, '_') || 'Inkframe') + ' - notes.md';
    const url = URL.createObjectURL(new Blob([markdown], { type: 'text/markdown;charset=utf-8' }));
    link.href = url;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function renderNotes() {
    const items = [...read().highlights].sort((a,b) => a.chapter - b.chapter || a.start - b.start);
    notes.innerHTML = `<h2>Highlights &amp; notes</h2>
      ${items.map((item, index) => `<div class="epub-note-row">
        <button type="button" class="settings-row" data-jump-note="${index}"><span>${esc(item.label)} · “${esc(item.quote.trim().slice(0, 90))}”</span></button>
        ${item.note ? `<p>${esc(item.note)}</p>` : ''}
        <button type="button" class="text-link-btn" data-edit-note="${index}">Edit</button>
        <button type="button" class="text-link-btn" data-delete-note="${index}">Remove</button>
      </div>`).join('') || '<p>Select a passage to highlight it or add a note.</p>'}
      <button class="btn btn-secondary" type="button" data-export-notes>Export notes (Markdown)</button>`;
    notes.querySelector('[data-export-notes]').onclick = exportNotes;
    notes.querySelectorAll('[data-jump-note]').forEach((button) => {
      button.onclick = () => { showPanel(''); jump(items[Number(button.dataset.jumpNote)]); };
    });
    notes.querySelectorAll('[data-edit-note]').forEach((button) => { button.onclick = () => noteEditor(items[Number(button.dataset.editNote)]); });
    notes.querySelectorAll('[data-delete-note]').forEach((button) => {
      button.onclick = () => {
        const item = items[Number(button.dataset.deleteNote)];
        edit((book) => { book.highlights = book.highlights.filter(({ id }) => id !== item.id); });
        paintHighlights();
        renderNotes();
      };
    });
  }

  function renderMarks() {
    const items = read().bookmarks;
    marks.innerHTML = `<h2>Bookmarks</h2>${items.map((item, index) => `<div class="epub-note-row">
      <button type="button" class="settings-row" data-jump-mark="${index}"><span>${esc(item.label)} · ${esc(item.preview)}</span></button>
      <button type="button" class="text-link-btn" data-delete-mark="${index}">Remove</button>
    </div>`).join('') || '<p>No bookmarks yet.</p>'}`;
    marks.querySelectorAll('[data-jump-mark]').forEach((button) => {
      button.onclick = () => { showPanel(''); jump(items[Number(button.dataset.jumpMark)]); };
    });
    marks.querySelectorAll('[data-delete-mark]').forEach((button) => {
      button.onclick = () => {
        const mark = items[Number(button.dataset.deleteMark)];
        edit((book) => { book.bookmarks = book.bookmarks.filter(({ id }) => id !== mark.id); });
        renderMarks();
      };
    });
  }

  slot.querySelector('#ep-mark').onclick = () => {
    const start = firstVisibleOffset(slot, body);
    const section = currentSection();
    const preview = body.textContent.slice(start, start + 48).trim();
    if (!preview || !section.path) return;
    edit((book) => {
      if (!book.bookmarks.some((mark) => mark.path === section.path && mark.start === start)) {
        book.bookmarks.push({ ...section, id: crypto.randomUUID(), start, preview });
      }
    });
    toast('Bookmark saved.');
    renderMarks();
  };
  slot.querySelector('#ep-highlight').onclick = () => { if (selected) { saveHighlight(selected); renderNotes(); } };
  slot.querySelector('#ep-add-note').onclick = () => {
    if (!selected) return;
    const previous = read().highlights.find((item) => item.path === selected.path && item.start === selected.start && item.end === selected.end);
    noteEditor(previous || selected);
  };
  renderMarks();
  renderNotes();
  return {
    refresh: paintHighlights,
    close() { document.removeEventListener('selectionchange', captureSelection); clearHighlights(); },
  };
}
