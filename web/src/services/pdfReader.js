const assets = new URL('../../vendor/pdfjs-6.5.438/', import.meta.url);
const decoder = () => import(new URL('build/pdf.min.mjs', assets).href);

export async function openPdf(file, openComicReader, openReader, savedPage, savePage, localId) {
  const { getDocument, GlobalWorkerOptions } = await decoder();
  GlobalWorkerOptions.workerSrc = new URL('build/pdf.worker.min.mjs', assets).href;
  const loading = getDocument({
    data: new Uint8Array(await file.arrayBuffer()),
    cMapUrl: new URL('cmaps/', assets).href,
    standardFontDataUrl: new URL('standard_fonts/', assets).href,
    wasmUrl: new URL('wasm/', assets).href,
    iccUrl: new URL('iccs/', assets).href,
    enableXfa: false,
  });
  const tasks = new Set();
  let closed = false;
  function release() {
    if (closed) return;
    closed = true;
    for (const task of tasks) task.cancel();
    loading.destroy().catch(() => {});
  }

  try {
    const document = await loading.promise;
    if (!document.numPages) throw new Error('This PDF has no pages.');
    const pages = Array.from({ length: document.numPages }, (_, index) => ({ index, name: (index + 1) + '.png' }));
    async function readPage(entry) {
      const page = await document.getPage(entry.index + 1);
      if (closed) throw new Error('The PDF was closed.');
      const original = page.getViewport({ scale: 1 });
      const scale = Math.min(3, 1920 / Math.max(original.width, original.height));
      const viewport = page.getViewport({ scale });
      const canvas = window.document.createElement('canvas');
      canvas.width = Math.max(1, Math.ceil(viewport.width));
      canvas.height = Math.max(1, Math.ceil(viewport.height));
      const task = page.render({ canvas, viewport });
      tasks.add(task);
      try {
        await task.promise;
        return await new Promise((resolve, reject) => {
          canvas.toBlob((blob) => blob ? resolve(blob) : reject(new Error('Could not render this PDF page.')), 'image/png');
        });
      } finally {
        tasks.delete(task);
        canvas.width = canvas.height = 0;
        page.cleanup();
      }
    }

    async function findPages(query, isCurrent) {
      const matches = [];
      for (const entry of pages) {
        if (closed || !isCurrent()) break;
        const page = await document.getPage(entry.index + 1);
        const content = await page.getTextContent();
        const text = content.items.map((item) => item.str || '').join(' ');
        const at = text.toLowerCase().indexOf(query.toLowerCase());
        if (at >= 0) matches.push({
          index: entry.index,
          preview: text.slice(Math.max(0, at - 28), at + query.length + 45).trim(),
        });
        if (matches.length >= 100) break;
      }
      return matches;
    }

    openComicReader(file, pages, readPage, openReader, savedPage, savePage, localId, { release, findPages });
  } catch (error) {
    release();
    if (error?.name === 'PasswordException') throw new Error('This PDF is locked. Unlock it before importing it into Inkframe.');
    throw error;
  }
}
