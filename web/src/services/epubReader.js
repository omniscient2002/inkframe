import { activeAmbienceId, playAmbience, stopAmbience } from './ambience.js';
import { annotationButtons, annotationMarkup, annotationPanels, attachAnnotations, firstVisibleOffset, jumpToText } from './epubNotes.js';
import { esc, toast } from '../config.js';
import { getState, updateState } from '../state.js?v=3';

const markup = /\.(x?html|htm)$/i;
const host = 'https://epub.invalid';
const decoder = new TextDecoder();
const parser = new DOMParser();
const parseXML = (text) => parser.parseFromString(text, 'application/xml');
const elements = (root, tag) => Array.from(root.getElementsByTagNameNS('*', tag));
const normalText = (value) => value?.replace(/\s+/g, ' ').trim() || '';

function reference(path, href) {
  try {
    const base = new URL(path.split('/').map(encodeURIComponent).join('/'), host + '/');
    const result = new URL(href, base);
    if (result.origin !== host) return null;
    return { path: decodeURIComponent(result.pathname.slice(1)), id: decodeURIComponent(result.hash.slice(1)) };
  } catch {
    return null;
  }
}

async function bookSections(archive) {
  const { entries, readEntry } = archive;
  const paths = new Map(entries.map((entry) => [entry.name, entry]));
  const xml = async (entry) => parseXML(decoder.decode(await readEntry(entry)));
  const container = paths.get('META-INF/container.xml');
  const packagePath = container && elements(await xml(container), 'rootfile')[0]?.getAttribute('full-path');
  const opf = paths.get(packagePath) || entries.find(({ name }) => /\.opf$/i.test(name));
  let sections = [];
  let contents = [];
  if (opf) {
    const pack = await xml(opf);
    const manifest = new Map(elements(pack, 'item').map((item) => [item.getAttribute('id'), item]));
    const packageItem = (item) => item?.getAttribute('href') && paths.get(reference(opf.name, item.getAttribute('href'))?.path);
    const spine = elements(pack, 'spine')[0];
    if (spine) {
      const used = new Set();
      for (const ref of elements(spine, 'itemref')) {
        const entry = packageItem(manifest.get(ref.getAttribute('idref')));
        if (!entry || ref.getAttribute('linear') === 'no' || used.has(entry.name)) continue;
        used.add(entry.name);
        sections.push(entry);
      }
    }
    const nav = packageItem([...manifest.values()].find((item) => item.getAttribute('properties')?.split(/\s+/).includes('nav')));
    const ncx = packageItem(manifest.get(spine?.getAttribute('toc'))) || entries.find(({ name }) => /\.ncx$/i.test(name));
    const targets = new Map(sections.map((entry, index) => [entry.name, index]));
    function add(source, href, value) {
      const target = href && reference(source, href);
      const chapter = targets.get(target?.path);
      const label = normalText(value);
      if (chapter !== undefined && label) contents.push({ chapter, id: target.id, label });
    }
    if (nav) {
      const doc = parser.parseFromString(decoder.decode(await readEntry(nav)), 'text/html');
      const toc = [...doc.querySelectorAll('nav')].find((node) => node.getAttribute('epub:type')?.split(/\s+/).includes('toc')) || doc.querySelector('nav');
      for (const link of toc?.querySelectorAll('a[href]') || []) add(nav.name, link.getAttribute('href'), link.textContent);
    } else if (ncx) {
      for (const point of elements(await xml(ncx), 'navPoint')) {
        add(ncx.name, elements(point, 'content')[0]?.getAttribute('src'), elements(point, 'navLabel')[0]?.textContent);
      }
    }
  }
  if (!sections.length) sections = entries.filter(({ name }) => markup.test(name) && !/(?:^|\/)(toc|nav)\./i.test(name))
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
  if (!sections.length) throw new Error('No readable chapters found in EPUB.');
  if (!contents.length) contents = sections.map((_, chapter) => ({ chapter, id: '', label: 'Chapter ' + (chapter + 1) }));
  return { paths, sections, contents, readEntry };
}

const allowed = new Set('p div span br hr h1 h2 h3 h4 h5 h6 strong b em i u s sub sup blockquote pre code ol ul li dl dt dd table thead tbody tfoot tr th td caption img figure figcaption a small ruby rt rp'.split(' '));
const discarded = new Set('script style iframe link svg math object embed template form input button video audio source'.split(' '));

function readableContent(raw, chapter) {
  const doc = parser.parseFromString(raw, 'text/html');
  const result = document.createDocumentFragment();
  const images = [];
  const links = [];
  function append(node, parent) {
    if (node.nodeType === Node.TEXT_NODE) { parent.append(document.createTextNode(node.data)); return; }
    if (node.nodeType !== Node.ELEMENT_NODE || discarded.has(node.localName)) return;
    const type = node.localName;
    let target = parent;
    if (allowed.has(type)) {
      target = document.createElement(type);
      const id = node.getAttribute('id') || (type === 'a' && node.getAttribute('name'));
      if (id) target.dataset.epubAnchor = id;
      if (type === 'a') {
        const href = node.getAttribute('href');
        const destination = href && reference(chapter, href);
        if (destination) { target.href = '#'; links.push([target, destination]); }
      }
      if (type === 'img') {
        const src = node.getAttribute('src');
        const image = src && reference(chapter, src);
        target.alt = node.getAttribute('alt') || '';
        if (image) images.push([target, image.path]);
        else return;
      }
      parent.append(target);
    }
    for (const child of node.childNodes) append(child, target);
  }
  for (const child of doc.body.childNodes) append(child, result);
  return { result, links, images };
}

const defaults = { size: 18, spacing: 4, margin: 22, pace: 240, sans: false, bionic: false };
const ranges = [['size','Text size',14,34],['spacing','Line spacing',0,12],['margin','Side margins',12,42],['pace','Reading pace (WPM)',140,460]];
const imageTypes = { jpg:'image/jpeg', jpeg:'image/jpeg', png:'image/png', gif:'image/gif', webp:'image/webp', avif:'image/avif' };

export async function openEpub(file, archive, openReader, savedPage, savePage, localId) {
  const { paths, sections, contents, readEntry } = await bookSections(archive);
  const addresses = new Map(sections.map(({ name }, index) => [name, index]));
  const labels = new Map();
  contents.forEach(({ chapter, label }) => { if (!labels.has(chapter)) labels.set(chapter, label); });
  const title = file.name.replace(/\.epub$/i, '');
  const urls = new Set();
  const releaseImages = () => { urls.forEach((url) => URL.revokeObjectURL(url)); urls.clear(); };
  let speaking = false;
  let annotations;
  let closeReadingTools;
  const stopSpeech = () => { if (speaking) window.speechSynthesis.cancel(); speaking = false; };
  openReader({
    title,
    wide: true,
    bodyHtml: `<div class="epub-reader">
      <div class="epub-actions"><button type="button" class="btn btn-secondary" id="ep-toc" aria-expanded="false">Contents</button>
        <button type="button" class="btn btn-secondary" id="ep-speak" ${'speechSynthesis' in window ? '' : 'hidden'}>Read aloud</button>
        <button type="button" class="btn btn-secondary" id="ep-type" aria-label="Typography" aria-expanded="false">Aa</button><button type="button" class="btn btn-secondary" id="ep-options" aria-expanded="false">Reading options</button><button type="button" class="btn btn-secondary" id="ep-auto-stop" hidden>Stop auto-scroll</button></div>
      <div id="ep-options-panel" class="epub-panel epub-options" hidden>
        <button type="button" class="btn btn-secondary" id="ep-scrub" aria-expanded="false">Jump in chapter</button>
        <button type="button" class="btn btn-secondary" id="ep-find" aria-expanded="false">Find in book</button>
        <button type="button" class="btn btn-secondary" id="ep-mode">Use page turns</button>
        <button type="button" class="btn btn-secondary" id="ep-auto" aria-expanded="false">Auto-scroll</button>
        <button type="button" class="btn btn-secondary" id="ep-ambience" aria-expanded="false">Focus ambience</button>
        <button type="button" class="btn btn-secondary" id="ep-paper" aria-expanded="false">Page color</button>
        ${localId ? annotationButtons : ''}
      </div>
      <div id="ep-scrub-panel" class="epub-panel" hidden>
        <label>Position in this chapter <output id="ep-scrub-value"></output><input id="ep-scrub-range" type="range" min="0" max="100" /></label>
      </div>
      <div id="ep-find-panel" class="epub-panel" hidden>
        <form id="ep-find-form"><label>Find in book<input type="search" name="query" required maxlength="100" /></label><button class="btn btn-primary">Find</button></form>
        <div id="ep-find-results" aria-live="polite"></div>
      </div>
      <div id="ep-toc-panel" class="epub-panel" hidden>
        ${contents.map((entry, index) => `<button type="button" class="settings-row" data-epub-index="${index}">${esc(entry.label)}</button>`).join('')}
      </div>
      <div id="ep-type-panel" class="epub-panel" hidden>
        ${ranges.map(([key,label,min,max]) => `<label>${label}<output data-typography-value="${key}"></output><input type="range" data-typography="${key}" min="${min}" max="${max}" /></label>`).join('')}
        <label><input type="checkbox" data-typography="sans" /> Use sans-serif type</label>
        <label><input type="checkbox" data-typography="bionic" /> Bionic focus reading</label>
      </div>
      <div id="ep-auto-panel" class="epub-panel" hidden><label>Auto-scroll speed<select id="ep-auto-speed"><option value="0">Off</option><option value="30">Slow (relaxed)</option><option value="60">Medium (steady)</option><option value="120">Fast (brisk)</option></select></label><button type="button" class="btn btn-primary" id="ep-auto-apply">Apply</button></div>
      <div id="ep-ambience-panel" class="epub-panel" hidden><label>Focus ambience<select id="ep-ambience-select"><option value="">Off</option><option value="rain">Rain</option><option value="brown">Brown noise</option></select></label></div>
      <div id="ep-paper-panel" class="epub-panel" hidden><label>Page color<select id="ep-paper-select"><option value="theme">App theme</option><option value="white">White</option><option value="sepia">Sepia</option><option value="night">Night</option></select></label></div>
      ${localId ? annotationMarkup : ''}
      <div class="epub-pages"><article class="reader-prose" id="ep-body">Loading chapter…</article></div>
      <footer class="epub-position">
        <button class="btn btn-secondary" id="ep-prev" aria-label="Previous chapter">‹</button>
        <span><strong id="ep-pos"></strong><small id="ep-chapter-title"></small></span>
        <button class="btn btn-secondary" id="ep-next" aria-label="Next chapter">›</button>
      </footer>
    </div>`,
    onMount(slot) {
      const body = slot.querySelector('#ep-body');
      const prev = slot.querySelector('#ep-prev');
      const next = slot.querySelector('#ep-next');
      const speech = slot.querySelector('#ep-speak');
      const panels = [['ep-toc','ep-toc-panel'], ['ep-type','ep-type-panel'], ['ep-options','ep-options-panel'], ['ep-find','ep-find-panel'], ['ep-scrub','ep-scrub-panel'], ['ep-auto','ep-auto-panel'], ['ep-ambience','ep-ambience-panel'], ['ep-paper','ep-paper-panel'], ...(localId ? annotationPanels : [])];
      let chapter = 0;
      let request = 0;
      const settings = { ...defaults, ...getState().epubTypography };
      const reader = slot.querySelector('.epub-reader');
      const pages = body.parentElement;
      const reading = { mode: 'scroll', paper: 'theme', ...getState().epubReading };
      const modeButton = slot.querySelector('#ep-mode');
      const speedInput = slot.querySelector('#ep-auto-speed');
      const ambience = slot.querySelector('#ep-ambience-select');
      const paper = slot.querySelector('#ep-paper-select');
      const ambienceOwner = Symbol('EPUB focus ambience');
      let timer = null;
      let previousTick = 0;
      let speed = 0;
      let carry = 0;
      function setReading(changes) {
        Object.assign(reading, changes);
        updateState((state) => { state.epubReading = { ...reading }; });
        paintReading();
      }
      function paintReading() {
        reader.dataset.mode = reading.mode;
        reader.dataset.paper = reading.paper;
        modeButton.textContent = reading.mode === 'pages' ? 'Use continuous scrolling' : 'Use page turns';
        paper.value = reading.paper;
      }
      function stopAuto() {
        if (timer !== null) cancelAnimationFrame(timer);
        timer = null;
        speed = 0;
        previousTick = 0;
        carry = 0;
        speedInput.value = '0';
        slot.querySelector('#ep-auto').textContent = 'Auto-scroll';
        pauseAuto.hidden = true;
      }
      const pauseAuto = slot.querySelector('#ep-auto-stop');
      function tick(now) {
        if (!slot.isConnected || !speed) return stopAuto();
        if (previousTick) carry += Math.min(now - previousTick, 100) * speed / 1000;
        previousTick = now;
        if (slot.scrollTop >= slot.scrollHeight - slot.clientHeight - 1) {
          stopAuto();
          toast('Reached end of chapter.');
          return;
        }
        const step = Math.floor(carry);
        if (step) { slot.scrollTop += step; carry -= step; }
        timer = requestAnimationFrame(tick);
      }
      modeButton.onclick = () => {
        const offset = firstVisibleOffset(slot, body);
        stopAuto();
        setReading({ mode: reading.mode === 'pages' ? 'scroll' : 'pages' });
        showPanel('');
        requestAnimationFrame(() => { if (slot.isConnected) jumpToText(slot, body, offset); });
        progress();
      };
      paper.onchange = () => { setReading({ paper: paper.value }); showPanel(''); };
      slot.querySelector('#ep-auto-apply').onclick = () => {
        const nextSpeed = Number(speedInput.value);
        const offset = firstVisibleOffset(slot, body);
        stopAuto();
        showPanel('');
        if (!nextSpeed) return;
        if (reading.mode === 'pages') {
          setReading({ mode: 'scroll' });
          jumpToText(slot, body, offset);
        }
        speed = nextSpeed;
        speedInput.value = String(speed);
        pauseAuto.hidden = false;
        slot.querySelector('#ep-auto').textContent = 'Auto-scroll · Active';
        timer = requestAnimationFrame(tick);
        progress();
      };
      pauseAuto.onclick = stopAuto;
      ambience.value = ['rain', 'brown'].includes(activeAmbienceId()) ? activeAmbienceId() : '';
      ambience.onchange = () => {
        if (!ambience.value) stopAmbience();
        else if (!playAmbience({ id: ambience.value, type: ambience.value === 'rain' ? 'pink' : 'brown', freq: ambience.value === 'rain' ? 950 : 300 }, ambienceOwner)) {
          ambience.value = '';
          toast('Ambience is unavailable in this browser.');
        }
      };
      paintReading();
      closeReadingTools = () => { stopAuto(); stopAmbience(ambienceOwner); };
      function showPanel(id) {
        for (const [button, panel] of panels) {
          const element = slot.querySelector('#' + panel);
          const open = panel === id && element.hidden;
          element.hidden = !open;
          slot.querySelector('#' + button).setAttribute('aria-expanded', open);
        }
      }
      for (const [button, panel] of panels) slot.querySelector('#' + button).onclick = () => showPanel(panel);
      const scrubber = slot.querySelector('#ep-scrub-range');
      const scrubValue = slot.querySelector('#ep-scrub-value');
      const updateScrubber = () => {
        scrubber.value = Math.round(100 * firstVisibleOffset(slot, body) / Math.max(1, body.textContent.length - 1));
        scrubValue.value = scrubber.value + '%';
      };
      slot.querySelector('#ep-scrub').addEventListener('click', updateScrubber);
      scrubber.oninput = () => {
        scrubValue.value = scrubber.value + '%';
        jumpToText(slot, body, Math.round(Number(scrubber.value) / 100 * Math.max(0, body.textContent.length - 1)));
      };
      const search = slot.querySelector('#ep-find-form');
      const results = slot.querySelector('#ep-find-results');
      let searchId = 0;
      search.onsubmit = async (event) => {
        event.preventDefault();
        const query = search.elements.query.value.trim().toLowerCase();
        const sequence = ++searchId;
        if (!query) { results.textContent = ''; return; }
        results.textContent = 'Searching…';
        const found = [];
        for (const [index, entry] of sections.entries()) {
          if (sequence !== searchId || !slot.isConnected) return;
          let text;
          try { text = readableContent(decoder.decode(await readEntry(entry)), entry.name).result.textContent; }
          catch { continue; }
          const normalized = text.toLowerCase();
          for (let at = normalized.indexOf(query); at >= 0; at = normalized.indexOf(query, at + query.length)) {
            found.push({ index, at, detail: text.slice(Math.max(0, at - 25), at + query.length + 35).trim() });
            if (found.length >= 100) break;
          }
          if (found.length >= 100) break;
        }
        if (sequence !== searchId || !slot.isConnected) return;
        results.innerHTML = found.map(({ index, detail }, result) =>
          `<button type="button" class="settings-row" data-find-result="${result}"><span><strong>${esc(labels.get(index) || 'Chapter ' + (index + 1))}</strong><small>${esc(detail)}</small></span></button>`).join('') || '<p>No matches.</p>';
        results.querySelectorAll('[data-find-result]').forEach((button) => {
          button.onclick = () => {
            const match = found[Number(button.dataset.findResult)];
            showPanel('');
            if (match.index === chapter) jumpToText(slot, body, match.at);
            else show(match.index, '', match.at);
          };
        });
      };
      function applyTypography() {
        body.style.setProperty('--epub-size', settings.size + 'px');
        body.style.setProperty('--epub-spacing', settings.spacing + 'px');
        body.style.setProperty('--epub-margin', settings.margin + 'px');
        body.classList.toggle('epub-sans', settings.sans);
        for (const item of body.querySelectorAll('[data-bionic]')) item.replaceWith(document.createTextNode(item.textContent));
        body.normalize();
        if (settings.bionic) {
          const walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT);
          const texts = [];
          while (walker.nextNode()) {
            const node = walker.currentNode;
            if (node.data.trim() && !node.parentElement.closest('pre,code,strong,b')) texts.push(node);
          }
          for (const node of texts) {
            const fragment = document.createDocumentFragment();
            for (const part of node.data.split(/(\p{L}+)/u)) {
              if (/^\p{L}{3,}$/u.test(part)) {
                const prefix = document.createElement('b');
                prefix.dataset.bionic = '';
                prefix.textContent = part.slice(0, Math.ceil(part.length / 2));
                fragment.append(prefix, part.slice(prefix.textContent.length));
              } else fragment.append(part);
            }
            node.replaceWith(fragment);
          }
        }
        annotations?.refresh();
      }
      function progress() {
        const remaining = Math.max(1, Math.ceil((body.textContent.trim().match(/\S+/g)?.length || 0) / settings.pace));
        const pageWidth = Math.max(1, pages.clientWidth);
        const page = Math.round(pages.scrollLeft / pageWidth);
        const count = Math.max(1, Math.ceil((pages.scrollWidth - 1) / pageWidth));
        const paginated = reading.mode === 'pages';
        slot.querySelector('#ep-pos').textContent = paginated
          ? 'Page ' + (page + 1) + ' of ' + count + ' · Chapter ' + (chapter + 1)
          : 'Chapter ' + (chapter + 1) + ' of ' + sections.length + ' · ~' + remaining + 'm left';
        prev.disabled = chapter <= 0 && (!paginated || page === 0);
        next.disabled = chapter >= sections.length - 1 && (!paginated || page >= count - 1);
        slot.querySelector('#ep-chapter-title').textContent = labels.get(chapter) || title;
      }
      slot.querySelectorAll('[data-typography]').forEach((input) => {
        const key = input.dataset.typography;
        const output = slot.querySelector('[data-typography-value="' + key + '"]');
        if (input.type === 'checkbox') input.checked = settings[key];
        else { input.value = settings[key]; output.value = input.value; }
        input.oninput = () => {
          settings[key] = input.type === 'checkbox' ? input.checked : Number(input.value);
          if (output) output.value = input.value;
          applyTypography();
          progress();
        };
        input.onchange = () => updateState((state) => { state.epubTypography = { ...settings }; });
      });
      const resetSpeech = () => { stopSpeech(); speech.textContent = 'Read aloud'; };
      speech.onclick = () => {
        if (speaking) { resetSpeech(); return; }
        const text = body.innerText.trim();
        if (!text) return;
        const parts = text.match(/[^.!?\n]+[.!?\n]*/g) || [text];
        let at = 0;
        speaking = true;
        speech.textContent = 'Stop reading';
        function speakNext() {
          if (!speaking || !slot.isConnected) return;
          if (at >= parts.length) { resetSpeech(); return; }
          const utterance = new SpeechSynthesisUtterance(parts[at++]);
          utterance.onend = speakNext;
          utterance.onerror = resetSpeech;
          speechSynthesis.speak(utterance);
        }
        speakNext();
      };
      async function show(index, id = '', offset = null) {
        const sequence = ++request;
        index = Math.max(0, Math.min(sections.length - 1, index));
        try {
          const entry = sections[index];
          const raw = decoder.decode(await readEntry(entry));
          if (sequence !== request || !slot.isConnected) return;
          resetSpeech();
          releaseImages();
          const { result, links, images } = readableContent(raw, entry.name);
          const frame = (node) => body.querySelectorAll('[data-epub-anchor]').forEach((anchor) => {
            if (anchor.dataset.epubAnchor === node) anchor.scrollIntoView({ block:'start' });
          });
          for (const [link,destination] of links) {
            link.onclick = (event) => {
              event.preventDefault();
              const target = addresses.get(destination.path);
              if (target === index) frame(destination.id);
              else if (target !== undefined) show(target, destination.id);
            };
          }
          body.replaceChildren(result);
          chapter = index;
          prev.disabled = chapter <= 0;
          next.disabled = chapter >= sections.length - 1;
          applyTypography();
          progress();
          slot.scrollTop = 0;
          pages.scrollLeft = 0;
          progress();
          if (id) frame(id);
          if (offset !== null) jumpToText(slot, body, offset);
          savePage(chapter, sections.length, labels.get(chapter) || 'Chapter ' + (chapter + 1));
          for (const [image,path] of images) {
            const type = imageTypes[path.split('.').pop()?.toLowerCase()];
            const asset = paths.get(path);
            if (!type || !asset) continue;
            readEntry(asset).then((data) => {
              if (sequence !== request || !image.isConnected) return;
              const url = URL.createObjectURL(new Blob([data], { type }));
              urls.add(url);
              image.src = url;
            }).catch(() => {});
          }
        } catch (error) {
          if (sequence === request && slot.isConnected) toast(error.message || 'Could not read this chapter.');
        }
      }
      function turn(direction) {
        stopAuto();
        if (reading.mode === 'pages') {
          const width = pages.clientWidth;
          const max = pages.scrollWidth - width;
          if ((direction < 0 && pages.scrollLeft > 1) || (direction > 0 && pages.scrollLeft < max - 1)) {
            pages.scrollLeft += direction * width;
            progress();
            return;
          }
          if (direction < 0 && chapter > 0) { show(chapter - 1).then(() => { pages.scrollLeft = pages.scrollWidth; progress(); }); return; }
        }
        show(chapter + direction);
      }
      prev.onclick = () => turn(-1);
      next.onclick = () => turn(1);
      pages.addEventListener('scroll', progress);
      slot.addEventListener('keydown', (event) => {
        if (event.target.closest('input, select, textarea, button, a')) return;
        if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
          event.preventDefault();
          turn(event.key === 'ArrowLeft' ? -1 : 1);
        }
      });
      const resize = new ResizeObserver(progress);
      resize.observe(pages);
      const disposeTools = closeReadingTools;
      closeReadingTools = () => { resize.disconnect(); disposeTools(); };
      slot.querySelectorAll('[data-epub-index]').forEach((button) => {
        button.onclick = () => {
          const item = contents[Number(button.dataset.epubIndex)];
          showPanel('');
          show(item.chapter, item.id);
        };
      });
      if (localId) annotations = attachAnnotations(slot, localId, title,
        () => ({ path: sections[chapter]?.name, chapter, label: labels.get(chapter) || 'Chapter ' + (chapter + 1) }),
        showPanel,
        (item) => {
          const target = addresses.get(item.path);
          if (target === chapter) jumpToText(slot, body, item.start);
          else if (target !== undefined) show(target, '', item.start);
        });
      show(savedPage);
    },
    onClose() { annotations?.close(); closeReadingTools?.(); stopSpeech(); releaseImages(); },
  });
}
