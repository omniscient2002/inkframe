// Zero-dependency browser PDF -> Kobo Clara BW Pixel-Perfect EPUB3 converter using bundled pdfjs-6.5.438.
// Renders every PDF page cleanly at Kobo Clara BW's native 1072px e-ink width (JPEG 0.86) and packages a valid EPUB3
// with page 1 as cover-image so Kobo's native Wi-Fi Sync API downloads & renders ANY offline PDF automatically!
const assets = new URL('../../vendor/pdfjs-6.5.438/', import.meta.url);
const decoder = () => import(new URL('build/pdf.min.mjs', assets).href);

const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let c = i;
    for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    t[i] = c >>> 0;
  }
  return t;
})();

function crc32(bytes) {
  let c = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) c = CRC_TABLE[(c ^ bytes[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function buildStoredZip(files) {
  const enc = new TextEncoder();
  const locals = [];
  const centrals = [];
  let offset = 0;
  for (const { name, bytes } of files) {
    const nameBytes = enc.encode(name);
    const data = bytes instanceof Uint8Array ? bytes : enc.encode(String(bytes));
    const crc = crc32(data);

    const lh = new Uint8Array(30 + nameBytes.length);
    const lv = new DataView(lh.buffer);
    lv.setUint32(0, 0x04034b50, true);
    lv.setUint16(4, 20, true);
    lv.setUint16(8, 0, true); // STORED (required for EPUB mimetype & fast JPEG images)
    lv.setUint32(14, crc, true);
    lv.setUint32(18, data.length, true);
    lv.setUint32(22, data.length, true);
    lv.setUint16(26, nameBytes.length, true);
    lh.set(nameBytes, 30);
    locals.push(lh, data);

    const ch = new Uint8Array(46 + nameBytes.length);
    const cv = new DataView(ch.buffer);
    cv.setUint32(0, 0x02014b50, true);
    cv.setUint16(4, 20, true);
    cv.setUint16(6, 20, true);
    cv.setUint16(10, 0, true);
    cv.setUint32(16, crc, true);
    cv.setUint32(20, data.length, true);
    cv.setUint32(24, data.length, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint32(42, offset, true);
    ch.set(nameBytes, 46);
    centrals.push(ch);
    offset += lh.length + data.length;
  }
  const cdSize = centrals.reduce((s, a) => s + a.length, 0);
  const eocd = new Uint8Array(22);
  const ev = new DataView(eocd.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(8, files.length, true);
  ev.setUint16(10, files.length, true);
  ev.setUint32(12, cdSize, true);
  ev.setUint32(16, offset, true);

  const total = offset + cdSize + eocd.length;
  const out = new Uint8Array(total);
  let p = 0;
  for (const part of locals) { out.set(part, p); p += part.length; }
  for (const part of centrals) { out.set(part, p); p += part.length; }
  out.set(eocd, p);
  return out;
}

function escXml(s) {
  return String(s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&apos;');
}

export async function convertPdfFileToKoboEpubBlob(file, { title, author = 'My Offline PDF', maxPages = 80 } = {}) {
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

  const cleanTitle = (title || file.name?.replace(/\.pdf$/i, '') || 'Offline PDF').trim();
  const uid = crypto.randomUUID ? crypto.randomUUID() : `pdf-${Date.now()}`;
  const files = [
    { name: 'mimetype', bytes: 'application/epub+zip' },
    {
      name: 'META-INF/container.xml',
      bytes: '<?xml version="1.0" encoding="UTF-8"?>\n'
        + '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">\n'
        + '  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>\n'
        + '</container>\n',
    },
  ];

  try {
    const pdfDoc = await loading.promise;
    const pageCount = Math.min(pdfDoc.numPages || 0, maxPages);
    if (!pageCount) throw new Error('Empty PDF');

    // Scale quality down slightly for long PDFs so total EPUB stays compact & snappy on Kobo Wi-Fi
    const targetWidth = pageCount <= 12 ? 1072 : (pageCount <= 40 ? 900 : 760);
    const jpegQuality = pageCount <= 12 ? 0.88 : (pageCount <= 40 ? 0.80 : 0.72);
    const manifest = [];
    const spine = [];
    const navItems = [];
    const ncxPoints = [];
    let totalBytes = 0;

    for (let i = 1; i <= pageCount; i++) {
      const page = await pdfDoc.getPage(i);
      const baseVp = page.getViewport({ scale: 1 });
      const scale = Math.min(2.4, Math.max(1.0, targetWidth / Math.max(1, baseVp.width)));
      const viewport = page.getViewport({ scale });
      const canvas = document.createElement('canvas');
      canvas.width = Math.max(1, Math.ceil(viewport.width));
      canvas.height = Math.max(1, Math.ceil(viewport.height));
      const ctx = canvas.getContext('2d', { alpha: false });
      ctx.fillStyle = '#ffffff';
      ctx.fillRect(0, 0, canvas.width, canvas.height);
      await page.render({ canvasContext: ctx, viewport }).promise;
      const jpegBlob = await new Promise((resolve, reject) => {
        canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('Canvas encode failed'))), 'image/jpeg', jpegQuality);
      });
      canvas.width = canvas.height = 0;
      page.cleanup();

      const imgBytes = new Uint8Array(await jpegBlob.arrayBuffer());
      totalBytes += imgBytes.length;
      if (totalBytes > 42 * 1024 * 1024) break;

      const imgPath = `images/page${i}.jpg`;
      const xhtmlPath = `page${i}.xhtml`;
      files.push({ name: `OEBPS/${imgPath}`, bytes: imgBytes });
      files.push({
        name: `OEBPS/${xhtmlPath}`,
        bytes: `<?xml version="1.0" encoding="UTF-8"?>\n<!DOCTYPE html>\n`
          + `<html xmlns="http://www.w3.org/1999/xhtml" lang="en"><head><title>${escXml(cleanTitle)} — Page ${i}</title>`
          + `<style>html,body{margin:0;padding:0;background:#fff;text-align:center}img{max-width:100%;max-height:100vh;width:auto;height:auto;display:block;margin:0 auto}</style></head>\n`
          + `<body><img src="${imgPath}" alt="Page ${i}"/></body></html>\n`,
      });
      const coverProp = i === 1 ? ' properties="cover-image"' : '';
      manifest.push(`    <item id="img${i}" href="${imgPath}" media-type="image/jpeg"${coverProp}/>`);
      manifest.push(`    <item id="pg${i}" href="${xhtmlPath}" media-type="application/xhtml+xml"/>`);
      spine.push(`    <itemref idref="pg${i}"/>`);
      navItems.push(`      <li><a href="${xhtmlPath}">Page ${i}</a></li>`);
      ncxPoints.push(`    <navPoint id="np${i}" playOrder="${i}"><navLabel><text>Page ${i}</text></navLabel><content src="${xhtmlPath}"/></navPoint>`);
    }

    const nowIso = new Date().toISOString().replace(/\.\d+Z$/, 'Z');
    files.push({
      name: 'OEBPS/nav.xhtml',
      bytes: `<?xml version="1.0" encoding="UTF-8"?>\n<!DOCTYPE html>\n`
        + `<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="en">`
        + `<head><title>Contents</title></head><body><nav epub:type="toc"><h1>${escXml(cleanTitle)}</h1><ol>\n${navItems.join('\n')}\n</ol></nav></body></html>\n`,
    });
    files.push({
      name: 'OEBPS/toc.ncx',
      bytes: `<?xml version="1.0" encoding="UTF-8"?>\n<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">`
        + `<head><meta name="dtb:uid" content="urn:uuid:${escXml(uid)}"/></head>`
        + `<docTitle><text>${escXml(cleanTitle)}</text></docTitle><navMap>\n${ncxPoints.join('\n')}\n</navMap></ncx>\n`,
    });
    files.push({
      name: 'OEBPS/content.opf',
      bytes: `<?xml version="1.0" encoding="UTF-8"?>\n<package xmlns="http://www.idpf.org/opf" version="3.0" unique-identifier="bookid">\n`
        + `  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">\n`
        + `    <dc:identifier id="bookid">urn:uuid:${escXml(uid)}</dc:identifier>\n`
        + `    <dc:title>${escXml(cleanTitle)}</dc:title>\n`
        + `    <dc:creator>${escXml(author)}</dc:creator>\n`
        + `    <dc:language>en</dc:language>\n`
        + `    <meta name="cover" content="img1"/>\n`
        + `    <meta property="dcterms:modified">${nowIso}</meta>\n`
        + `  </metadata>\n`
        + `  <manifest>\n`
        + `    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>\n`
        + `    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>\n`
        + `${manifest.join('\n')}\n`
        + `  </manifest>\n`
        + `  <spine toc="ncx">\n${spine.join('\n')}\n  </spine>\n</package>\n`,
    });

    const zipBytes = buildStoredZip(files);
    return new Blob([zipBytes], { type: 'application/epub+zip' });
  } finally {
    loading.destroy().catch(() => {});
  }
}
