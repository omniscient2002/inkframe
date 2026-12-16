// Zero-dependency client-side ZIP / EPUB / CBZ / PDF / TXT reader using native browser DecompressionStream.
import { esc, openModal, toast } from '../config.js';
import { playTrack } from './audioPlayer.js';

async function parseZipEntries(buffer) {
  const view = new DataView(buffer);
  const bytes = new Uint8Array(buffer);
  // Locate End of Central Directory (0x06054b50)
  let eocd = -1;
  for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 65557); i--) {
    if (view.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('Invalid ZIP/EPUB/CBZ archive');
  const cdSize = view.getUint32(eocd + 12, true);
  const cdOffset = view.getUint32(eocd + 16, true);
  const dec = new TextDecoder('utf-8');
  const entries = [];
  let pos = cdOffset;
  while (pos < cdOffset + cdSize) {
    if (view.getUint32(pos, true) !== 0x02014b50) break;
    const method = view.getUint16(pos + 10, true);
    const compSize = view.getUint32(pos + 20, true);
    const nameLen = view.getUint16(pos + 28, true);
    const extraLen = view.getUint16(pos + 30, true);
    const commentLen = view.getUint16(pos + 32, true);
    const localOff = view.getUint32(pos + 42, true);
    const name = dec.decode(bytes.subarray(pos + 46, pos + 46 + nameLen));
    entries.push({ name, method, compSize, localOff });
    pos += 46 + nameLen + extraLen + commentLen;
  }

  async function readEntry(entry) {
    const lNameLen = view.getUint16(entry.localOff + 26, true);
    const lExtraLen = view.getUint16(entry.localOff + 28, true);
    const start = entry.localOff + 30 + lNameLen + lExtraLen;
    const slice = bytes.subarray(start, start + entry.compSize);
    if (entry.method === 0) return slice;
    if (entry.method === 8 && typeof DecompressionStream !== 'undefined') {
      const ds = new DecompressionStream('deflate-raw');
      const stream = new Blob([slice]).stream().pipeThrough(ds);
      return new Uint8Array(await new Response(stream).arrayBuffer());
    }
    throw new Error(`Unsupported compression method ${entry.method}`);
  }
  return { entries, readEntry };
}

export async function openLocalFile(file) {
  const name = file.name || 'Document';
  const ext = name.split('.').pop().toLowerCase();

  if (['mp3', 'm4a', 'm4b', 'ogg', 'wav', 'flac'].includes(ext)) {
    const url = URL.createObjectURL(file);
    playTrack({ title: name.replace(/\.[^.]+$/, ''), subtitle: 'Local Audio File', src: url, isLive: false, route: '#/shelf' });
    toast(`Playing ${name}`);
    return;
  }

  if (ext === 'pdf') {
    const url = URL.createObjectURL(file);
    openModal({
      title: name,
      wide: true,
      bodyHtml: `<iframe src="${url}" style="width:100%;height:78vh;border:none;border-radius:10px;background:#fff"></iframe>`,
    });
    return;
  }

  if (ext === 'txt' || ext === 'md') {
    const text = await file.text();
    const html = esc(text).replace(/\n\n+/g, '</p><p>').replace(/\n/g, '<br/>');
    openModal({
      title: name,
      wide: true,
      bodyHtml: `<article class="reader-prose"><p>${html}</p></article>`,
    });
    return;
  }

  if (ext === 'cbz' || ext === 'zip') {
    try {
      const buf = await file.arrayBuffer();
      const { entries, readEntry } = await parseZipEntries(buf);
      const imgs = entries
        .filter((e) => !e.name.startsWith('__MACOSX') && /\.(jpe?g|png|webp|gif)$/i.test(e.name))
        .sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
      if (!imgs.length) throw new Error('No comic pages found in archive.');
      let page = 0;
      let activeUrl = null;
      openModal({
        title: name,
        wide: true,
        bodyHtml: `
          <div class="comic-canvas-wrap">
            <div style="display:flex;gap:8px;align-items:center">
              <button class="btn btn-secondary btn-sm" id="cbz-prev">← Prev</button>
              <span id="cbz-counter" style="font-size:13px;font-weight:700">1 / ${imgs.length}</span>
              <button class="btn btn-secondary btn-sm" id="cbz-next">Next →</button>
            </div>
            <img id="cbz-img" class="comic-page-img" alt="Comic page" />
          </div>
        `,
        onMount: (slot) => {
          const imgEl = slot.querySelector('#cbz-img');
          const counterEl = slot.querySelector('#cbz-counter');
          async function show(i) {
            page = Math.max(0, Math.min(imgs.length - 1, i));
            const data = await readEntry(imgs[page]);
            if (activeUrl) URL.revokeObjectURL(activeUrl);
            activeUrl = URL.createObjectURL(new Blob([data]));
            imgEl.src = activeUrl;
            counterEl.textContent = `${page + 1} / ${imgs.length}`;
          }
          slot.querySelector('#cbz-prev').onclick = () => show(page - 1);
          slot.querySelector('#cbz-next').onclick = () => show(page + 1);
          imgEl.onclick = () => show(page + 1);
          show(0);
        },
      });
    } catch (e) {
      toast(e.message || 'Could not open comic archive.');
    }
    return;
  }

  if (ext === 'epub') {
    try {
      const buf = await file.arrayBuffer();
      const { entries, readEntry } = await parseZipEntries(buf);
      const chapters = entries
        .filter((e) => /\.(x?html|htm)$/i.test(e.name) && !/toc|nav/i.test(e.name))
        .sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
      if (!chapters.length) throw new Error('No readable chapters found in EPUB.');
      const dec = new TextDecoder('utf-8');
      let ch = 0;
      openModal({
        title: name.replace(/\.epub$/i, ''),
        wide: true,
        bodyHtml: `
          <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;gap:8px">
            <button class="btn btn-secondary btn-sm" id="ep-prev">← Previous</button>
            <span id="ep-pos" style="font-size:13px;font-weight:700">Chapter 1 / ${chapters.length}</span>
            <button class="btn btn-secondary btn-sm" id="ep-next">Next →</button>
          </div>
          <article class="reader-prose" id="ep-body">Loading chapter…</article>
        `,
        onMount: (slot) => {
          const bodyEl = slot.querySelector('#ep-body');
          const posEl = slot.querySelector('#ep-pos');
          async function renderChapter(i) {
            ch = Math.max(0, Math.min(chapters.length - 1, i));
            const raw = dec.decode(await readEntry(chapters[ch]));
            const parsed = new DOMParser().parseFromString(raw, 'text/html');
            // Strip scripts/styles for safe, clean editorial rendering
            parsed.querySelectorAll('script,style,iframe,link').forEach((n) => n.remove());
            bodyEl.innerHTML = parsed.body?.innerHTML || '<p>(Empty section)</p>';
            posEl.textContent = `Section ${ch + 1} / ${chapters.length}`;
            slot.scrollTop = 0;
          }
          slot.querySelector('#ep-prev').onclick = () => renderChapter(ch - 1);
          slot.querySelector('#ep-next').onclick = () => renderChapter(ch + 1);
          renderChapter(0);
        },
      });
    } catch (e) {
      toast(e.message || 'Could not open EPUB.');
    }
    return;
  }

  toast('Supported local formats: EPUB, CBZ, PDF, TXT, MD, MP3, M4A, OGG.');
}
