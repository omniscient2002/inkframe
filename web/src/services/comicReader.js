import { mountComicPanelEditor } from './comicPanelEditor.js';
import { findComicPanels } from './comicPanels.js';
import { esc, toast } from '../config.js';
import { getState, updateState } from '../state.js?v=26';

const pageTypes = { jpg:'image/jpeg', jpeg:'image/jpeg', png:'image/png', webp:'image/webp', gif:'image/gif' };

export function openComicReader(file, images, readEntry, openReader, savedPage, savePage, localId, { release: releaseSource, findPages } = {}) {
  const total = images.length;
  const entries = new Map();
  const dimensions = new Map();
  let dispose;
  function pageBlob(index) {
    if (!entries.has(index)) {
      const entry = images[index];
      const type = pageTypes[entry.name.split('.').pop().toLowerCase()];
      const promise = readEntry(entry).then((data) => data instanceof Blob ? data : new Blob([data], { type }));
      entries.set(index, promise);
      if (entries.size > 12) entries.delete(entries.keys().next().value);
    }
    return entries.get(index);
  }
  async function isWide(index) {
    if (dimensions.has(index)) return dimensions.get(index);
    try {
      const bitmap = await createImageBitmap(await pageBlob(index));
      const wide = bitmap.width > bitmap.height;
      bitmap.close();
      dimensions.set(index, wide);
      return wide;
    } catch {
      return true;
    }
  }

  const spreads = [{ start: 0, count: 1 }];
  let pending = Promise.resolve();
  function spreadAt(index) {
    const work = pending.then(async () => {
      while (index >= spreads.at(-1).start + spreads.at(-1).count) {
        const last = spreads.at(-1);
        const start = last.start + last.count;
        const pair = start + 1 < total && !(await isWide(start)) && !(await isWide(start + 1));
        spreads.push({ start, count: pair ? 2 : 1 });
      }
      const at = spreads.findLastIndex((spread) => spread.start <= index);
      return { ...spreads[at], previous: spreads[at - 1]?.start };
    });
    pending = work.catch(() => {});
    return work;
  }

  openReader({
    title: file.name.replace(/\.[^.]+$/, ''),
    wide: true,
    bodyHtml: `<div class="comic-reader">
      <div class="comic-toolbar">
        <button type="button" class="btn btn-secondary" id="cbz-options" aria-expanded="false">Reading mode</button>
        ${localId ? '<button type="button" class="btn btn-secondary" id="cbz-edit-panels">Edit panels</button>' : ''}
        ${findPages ? '<button type="button" class="btn btn-secondary" id="cbz-find" aria-expanded="false">Find in PDF</button>' : ''}
        <button type="button" class="btn btn-secondary" id="cbz-contents" aria-expanded="false">Go to page</button>
        ${localId ? '<button type="button" class="btn btn-secondary" id="cbz-marks" aria-expanded="false">Bookmarks</button>' : ''}
      </div>
      <div class="comic-panel" id="cbz-options-panel" hidden>
        <label>Layout<select id="cbz-layout"><option value="guided">Guided view</option><option value="single">Full page</option><option value="spread">Two-page view</option><option value="scroll">Vertical scrolling</option></select></label>
        <label>Direction<select id="cbz-direction"><option value="ltr">Left to right</option><option value="rtl">Right to left</option></select></label>
      </div>
      <div class="comic-panel" id="cbz-contents-panel" hidden>
        <form id="cbz-jump"><label>Page<input type="number" name="page" min="1" max="${total}" required /></label><button type="submit" class="btn btn-primary">Go</button></form>
      </div>
      <div class="comic-panel" id="cbz-marks-panel" hidden></div>
      ${findPages ? '<div class="comic-panel" id="cbz-find-panel" hidden><form id="cbz-find-form"><label>Search PDF<input type="search" name="query" maxlength="100" required /></label><button class="btn btn-primary">Find</button></form><div id="cbz-find-results" aria-live="polite"></div></div>' : ''}
      <div class="comic-stage" tabindex="0" aria-label="Comic pages"></div>
      <div class="comic-toolbar comic-footer">
        <button class="btn btn-secondary" id="cbz-prev" type="button" aria-label="Previous page">‹</button>
        <button type="button" class="btn btn-secondary" id="cbz-preview" hidden>Full page preview</button>
        <span id="cbz-counter" aria-live="polite">1 / ${total}</span>
        <button class="btn btn-secondary" id="cbz-next" type="button" aria-label="Next page">›</button>
      </div>
    </div>`,
    onMount(slot) {
      const root = slot.querySelector('.comic-reader');
      const stage = root.querySelector('.comic-stage');
      const prev = root.querySelector('#cbz-prev');
      const next = root.querySelector('#cbz-next');
      const preview = root.querySelector('#cbz-preview');
      const editPanels = root.querySelector('#cbz-edit-panels');
      let discardEditor;
      let guided = [];
      let panel = 0;
      let showingPage = false;
      let bitmap;
      const detected = new Map();
      const counter = root.querySelector('#cbz-counter');
      const marks = root.querySelector('#cbz-marks-panel');
      const pageInput = root.querySelector('#cbz-jump input');
      const layout = root.querySelector('#cbz-layout');
      const direction = root.querySelector('#cbz-direction');
      const prefs = { mode: 'single', direction: 'ltr', ...getState().comicPreferences?.[localId] };
      let saved = null;
      let page = Math.min(total - 1, Math.max(0, savedPage));
      let step = { start: page, count: 1 };
      let request = 0;
      let observer;
      let frame;
      let scrollRows = [];
      let delayedScroll = false;
      const visible = new Map();

      function paintSettings() {
        root.dataset.layout = layout.value = prefs.mode;
        root.dataset.direction = direction.value = prefs.direction;
        prev.textContent = prefs.direction === 'rtl' ? '›' : '‹';
        next.textContent = prefs.direction === 'rtl' ? '‹' : '›';
      }

      function release(image) {
        const url = visible.get(image);
        if (url) URL.revokeObjectURL(url);
        visible.delete(image);
        image.removeAttribute('src');
      }
      function clear() {
        observer?.disconnect();
        observer = null;
        cancelAnimationFrame(frame);
        scrollRows = [];
        for (const element of visible.keys()) release(element);
        stage.replaceChildren();
        bitmap?.close();
        bitmap = null;
        guided = [];
        showingPage = false;
        preview.hidden = true;
      }
      dispose = () => { request++; discardEditor?.(); clear(); entries.clear(); };

      function position(current, count = 1) {
        if (saved !== current) {
          savePage(current, total, 'Page ' + (current + 1));
          saved = current;
        }
        page = current;
        counter.textContent = count === 1 ? (page + 1) + ' / ' + total : (page + 1) + '–' + (page + count) + ' / ' + total;
        prev.disabled = page <= 0;
        next.disabled = page + count >= total;
        pageInput.value = page + 1;
      }

      function paintPanel(name) {
        for (const key of ['options', 'contents', 'marks', ...(findPages ? ['find'] : [])]) {
          const panel = root.querySelector('#cbz-' + key + '-panel');
          const button = root.querySelector('#cbz-' + key);
          const open = name === key && panel.hidden;
          panel.hidden = !open;
          button?.setAttribute('aria-expanded', open);
        }
      }
      for (const key of ['options','contents','marks', ...(findPages ? ['find'] : [])]) root.querySelector('#cbz-' + key)?.addEventListener('click', () => paintPanel(key));

      function bookmarks() { return getState().comicBookmarks?.[localId] || []; }
      function setBookmarks(list) {
        updateState((state) => { (state.comicBookmarks ??= {})[localId] = list; });
        paintBookmarks();
      }
      function paintBookmarks() {
        marks.replaceChildren();
        const add = document.createElement('button');
        add.className = 'btn btn-primary';
        add.type = 'button';
        add.textContent = 'Bookmark this page';
        add.onclick = () => {
          setBookmarks([...new Set([...bookmarks(), page])].sort((a,b) => a-b));
          toast('Bookmark saved.');
        };
        marks.append(add);
        for (const saved of bookmarks()) {
          const row = document.createElement('div');
          row.className = 'comic-bookmark-row';
          const jump = document.createElement('button');
          jump.type = 'button';
          jump.className = 'btn btn-secondary';
          jump.textContent = 'Page ' + (saved + 1);
          jump.onclick = () => { paintPanel(''); show(saved); };
          const remove = document.createElement('button');
          remove.type = 'button';
          remove.className = 'text-link-btn';
          remove.textContent = 'Remove';
          remove.setAttribute('aria-label', 'Remove bookmark for page ' + (saved + 1));
          remove.onclick = () => setBookmarks(bookmarks().filter((item) => saved !== item));
          row.append(jump, remove);
          marks.append(row);
        }
      }

      function makeImage(index) {
        const img = document.createElement('img');
        img.className = 'comic-page-img';
        img.alt = 'Page ' + (index + 1);
        img.draggable = false;
        img.dataset.index = index;
        return img;
      }
      async function load(img, sequence, wanted = () => true) {
        try {
          const blob = await pageBlob(Number(img.dataset.index));
          if (sequence !== request || !img.isConnected || !wanted() || visible.has(img)) return;
          const url = URL.createObjectURL(blob);
          visible.set(img, url);
          img.src = url;
        } catch (error) {
          if (sequence === request && img.isConnected) toast(error.message || 'Could not read this page.');
        }
      }

      function activeScrollPage() {
        if (delayedScroll || prefs.mode !== 'scroll' || !scrollRows.length) return;
        const focus = stage.scrollTop + stage.clientHeight * 0.42;
        let low = 0;
        let high = scrollRows.length - 1;
        while (low < high) {
          const mid = (low + high + 1) >> 1;
          if (scrollRows[mid].offsetTop <= focus) low = mid; else high = mid - 1;
        }
        position(low);
      }
      stage.addEventListener('scroll', () => {
        cancelAnimationFrame(frame);
        frame = requestAnimationFrame(activeScrollPage);
      });
      function jumpScroll(index) {
        delayedScroll = true;
        stage.scrollTop = scrollRows[index].offsetTop;
        position(index);
        const sequence = request;
        requestAnimationFrame(() => { if (sequence === request) delayedScroll = false; });
      }

      function paintPanelCrop(canvas) {
        const bounds = guided[panel];
        const image = stage.querySelector('img');
        if (!bounds || !bitmap || !image) return;
        const x = Math.floor(bounds.left * bitmap.width);
        const y = Math.floor(bounds.top * bitmap.height);
        const width = Math.max(1, Math.ceil(bounds.right * bitmap.width) - x);
        const height = Math.max(1, Math.ceil(bounds.bottom * bitmap.height) - y);
        const scale = Math.min(1, 1600 / Math.max(width, height));
        canvas.width = Math.max(1, Math.round(width * scale));
        canvas.height = Math.max(1, Math.round(height * scale));
        const context = canvas.getContext('2d');
        if (bounds.outline) {
          context.beginPath();
          bounds.outline.forEach((vertex, index) => {
            const dx = (vertex.x * bitmap.width - x) * canvas.width / width;
            const dy = (vertex.y * bitmap.height - y) * canvas.height / height;
            if (index === 0) context.moveTo(dx, dy); else context.lineTo(dx, dy);
          });
          context.closePath();
          context.clip();
        }
        context.drawImage(bitmap, x, y, width, height, 0, 0, canvas.width, canvas.height);
        canvas.hidden = showingPage;
        image.hidden = !showingPage;
        canvas.dataset.panel = String(panel + 1);
        canvas.dataset.left = String(bounds.left);
        canvas.setAttribute('aria-label', 'Page ' + (page + 1) + ', panel ' + (panel + 1) + ' of ' + guided.length);
        preview.textContent = showingPage ? 'Return to panel' : 'Full page preview';
        counter.textContent = (page + 1) + ' / ' + total + ' · Panel ' + (panel + 1) + ' of ' + guided.length;
        prev.disabled = page === 0 && panel === 0;
        next.disabled = page === total - 1 && panel === guided.length - 1;
        if (localId) updateState((state) => {
          (state.comicGuidedPositions ??= {})[localId] = { page, panel };
        });
      }

      async function panelsFor(index, blob) {
        const custom = getState().comicPanelEdits?.[localId]?.[index];
        if (custom?.length) return custom;
        const key = index + ':' + prefs.direction;
        if (!detected.has(key)) detected.set(key, findComicPanels(blob, prefs.direction === 'rtl').catch(() => []));
        return detected.get(key);
      }

      if (editPanels) editPanels.onclick = async () => {
        const index = page;
        const sequence = request;
        editPanels.disabled = true;
        let image;
        try {
          const blob = await pageBlob(index);
          const existing = await panelsFor(index, blob);
          image = await createImageBitmap(blob);
          if (!root.isConnected || sequence !== request) { image.close(); return; }
          discardEditor = mountComicPanelEditor(root, image, existing, prefs.direction === 'rtl', (panels) => {
            discardEditor = null;
            editPanels.disabled = false;
            if (!panels) return;
            updateState((state) => {
              const byPage = (state.comicPanelEdits ??= {})[localId] ??= {};
              if (panels.length) byPage[index] = panels; else delete byPage[index];
            });
            if (prefs.mode === 'guided') show(index, 0);
            toast(panels.length ? 'Panels saved.' : 'Automatic panels restored.');
          });
        } catch {
          image?.close();
          editPanels.disabled = false;
          toast('Could not open the panel editor.');
        } finally {
          if (!discardEditor) editPanels.disabled = false;
        }
      };

      async function prepareGuided(index, panelHint, sequence) {
        const blob = await pageBlob(index);
        const panels = await panelsFor(index, blob);
        const custom = getState().comicPanelEdits?.[localId]?.[index];
        if (sequence !== request || !stage.isConnected || (!custom?.length && panels.length < 2)) return;
        const image = await createImageBitmap(blob);
        if (sequence !== request || !stage.isConnected) { image.close(); return; }
        bitmap = image;
        guided = panels;
        panel = panelHint === 'last' ? guided.length - 1 : Math.max(0, Math.min(panelHint ?? 0, guided.length - 1));
        const canvas = document.createElement('canvas');
        canvas.className = 'comic-guided-crop';
        stage.querySelector('.comic-spread').append(canvas);
        preview.hidden = false;
        preview.onclick = () => { showingPage = !showingPage; paintPanelCrop(canvas); };
        paintPanelCrop(canvas);
      }

      async function show(index, panelHint) {
        index = Math.max(0, Math.min(total - 1, index));
        if (prefs.mode === 'scroll' && scrollRows.length) { jumpScroll(index); return; }
        const sequence = ++request;
        clear();
        try {
          if (prefs.mode === 'scroll') {
            const fragment = document.createDocumentFragment();
            const inRange = new WeakSet();
            observer = new IntersectionObserver((records) => {
              for (const { target, isIntersecting } of records) {
                const img = target.firstElementChild;
                if (isIntersecting) { inRange.add(img); load(img, sequence, () => inRange.has(img)); }
                else { inRange.delete(img); release(img); }
              }
            }, { root: stage, rootMargin: '650px' });
            scrollRows = images.map((_, rowIndex) => {
              const row = document.createElement('div');
              row.className = 'comic-scroll-page';
              row.append(makeImage(rowIndex));
              fragment.append(row);
              observer.observe(row);
              return row;
            });
            stage.append(fragment);
            jumpScroll(index);
            const first = scrollRows[index].firstElementChild;
            first.id = 'cbz-img';
            load(first, sequence);
            return;
          }
          const spread = prefs.mode === 'spread' ? await spreadAt(index) : { start: index, count: 1 };
          if (sequence !== request || !stage.isConnected) return;
          step = spread;
          const group = document.createElement('div');
          group.className = 'comic-spread';
          for (let i = 0; i < step.count; i++) {
            const img = makeImage(step.start + i);
            if (i === 0) img.id = 'cbz-img';
            group.append(img);
          }
          stage.append(group);
          const loaded = [...group.children].map((img) => load(img, sequence));
          await Promise.all(loaded);
          if (sequence === request && stage.isConnected) {
            position(step.start, step.count);
            if (prefs.mode === 'guided') await prepareGuided(step.start, panelHint, sequence);
          }
        } catch (error) {
          if (sequence === request && stage.isConnected) toast(error.message || 'Could not read this page.');
        }
      }

      function turn(delta) {
        if (prefs.mode === 'guided') {
          const target = panel + delta;
          if (guided.length && target >= 0 && target < guided.length) {
            panel = target;
            showingPage = false;
            paintPanelCrop(stage.querySelector('.comic-guided-crop'));
          } else if (page + delta >= 0 && page + delta < total) {
            show(page + delta, delta < 0 ? 'last' : 0);
          }
          return;
        }
        if (prefs.mode !== 'spread') show(page + delta);
        else if (delta > 0 && step.start + step.count < total) show(step.start + step.count);
        else if (delta < 0 && step.previous != null) show(step.previous);
      }

      function savePreference(key, value) {
        prefs[key] = value;
        if (localId) updateState((state) => { (state.comicPreferences ??= {})[localId] = { ...prefs }; });
        request++;
        clear();
        paintSettings();
        paintPanel('');
        show(page);
      }
      if (findPages) {
        const search = root.querySelector('#cbz-find-form');
        const results = root.querySelector('#cbz-find-results');
        let sequence = 0;
        search.onsubmit = async (event) => {
          event.preventDefault();
          const query = search.elements.query.value.trim();
          const current = ++sequence;
          if (!query) { results.textContent = ''; return; }
          results.textContent = 'Searching…';
          const isCurrent = () => sequence === current && root.isConnected;
          try {
            const matches = await findPages(query, isCurrent);
            if (!isCurrent()) return;
            results.innerHTML = matches.map(({ index, preview }) => `<button type="button" class="btn btn-secondary" data-pdf-result="${index}">Page ${index + 1} · ${esc(preview)}</button>`).join('') || '<p>No text matches.</p>';
            results.querySelectorAll('[data-pdf-result]').forEach((button) => {
              button.onclick = () => { paintPanel(''); show(Number(button.dataset.pdfResult)); };
            });
          } catch (error) { if (isCurrent()) results.textContent = error.message || 'Search failed.'; }
        };
      }
      layout.onchange = () => savePreference('mode', layout.value);
      direction.onchange = () => savePreference('direction', direction.value);
      root.querySelector('#cbz-jump').onsubmit = (event) => { event.preventDefault(); paintPanel(''); show(Number(pageInput.value) - 1); };
      prev.onclick = () => turn(-1);
      next.onclick = () => turn(1);
      slot.onkeydown = (event) => {
        if (discardEditor || event.target.closest('input,select,textarea') || !['ArrowLeft','ArrowRight'].includes(event.key)) return;
        event.preventDefault();
        const delta = event.key === 'ArrowRight' ? 1 : -1;
        turn(prefs.direction === 'rtl' ? -delta : delta);
      };
      let touch;
      stage.addEventListener('pointerdown', (event) => {
        touch = event.pointerType === 'touch' ? { x: event.clientX, y: event.clientY } : null;
      });
      stage.addEventListener('pointerup', (event) => {
        if (prefs.mode === 'scroll') { touch = null; return; }
        if (touch) {
          const delta = event.clientX - touch.x;
          const horizontal = Math.abs(delta) > 40 && Math.abs(delta) > Math.abs(event.clientY - touch.y);
          touch = null;
          if (horizontal) turn((delta < 0 ? 1 : -1) * (prefs.direction === 'rtl' ? -1 : 1));
        }
      });
      stage.addEventListener('pointercancel', () => { touch = null; });
      paintSettings();
      paintBookmarks();
      const location = getState().comicGuidedPositions?.[localId];
      show(page, location?.page === page ? location.panel : 0);
    },
    onClose() { dispose?.(); releaseSource?.(); },
  });
}
