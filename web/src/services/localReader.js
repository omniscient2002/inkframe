// Zero-dependency client-side ZIP / EPUB / CBZ / PDF / TXT reader using native browser DecompressionStream.
import { startMusic } from './musicTracks.js';
import { openCinemaPlayer } from './videoCinema.js';
import { openPdf } from './pdfReader.js';
import { openComicReader } from './comicReader.js';
import { openEpub } from './epubReader.js';
import { openAudioNowPlaying } from '../components/audioNowPlaying.js';
import { esc, openModal, toast } from '../config.js';
import { observeReading } from './activityClock.js';
import { readAudioChapters } from './audioChapters.js';
import { playTrack } from './audioPlayer.js?v=3';
import { getState, recordRecentItem, updateState } from '../state.js?v=26';

export function openShelfEntry(entry, { play = false } = {}) {
  const { id: localId, file, bucket } = entry;
  const title = entry.name.replace(/\.[^.]+$/, '');
  const subtitle = bucket[0].toUpperCase() + bucket.slice(1);
  const route = `#/${bucket}`;
  if (bucket === 'music') { startMusic([entry], localId); return; }
  if (bucket === 'audiobooks') {
    const audiobook = bucket === 'audiobooks';
    playTrack({ localId, title, subtitle, route, src: URL.createObjectURL(file), isLive: false, resume: audiobook, chapters: audiobook ? readAudioChapters(file) : null }, { autoplay: play || !audiobook });
    if (audiobook && !play) openAudioNowPlaying();
    return;
  }
  if (bucket !== 'videos' && !['cbz', 'zip', 'epub'].includes(entry.ext)) recordRecentItem({ localId, kind: bucket, title, subtitle, route });
  if (bucket === 'videos') { openCinemaPlayer(entry); return; }
  const item = { localId, kind: bucket, title, subtitle, route };
  const savedPage = getState().readingPositions?.[localId] ?? 0;
  return openLocalFile(file, savedPage, (page, total, label) => {
    updateState((state) => {
      state.readingPositions ??= {};
      state.readingPositions[localId] = page;
    });
    recordRecentItem({ ...item, subtitle: label, progress: Math.round((page + 1) * 100 / total) });
  }, localId);
}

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

const covers = new WeakMap();

async function coverBlob(entry) {
  if (!['zip', 'cbz', 'epub'].includes(entry.ext)) return null;
  const { entries, readEntry } = await parseZipEntries(await entry.file.arrayBuffer());
  const images = entries.filter(({ name }) => !name.startsWith('__MACOSX') && /\.(jpe?g|png|gif|webp)$/i.test(name));
  let cover;
  if (entry.ext === 'epub') {
    const opf = entries.find(({ name }) => /\.opf$/i.test(name));
    if (opf) {
      const xml = new DOMParser().parseFromString(new TextDecoder().decode(await readEntry(opf)), 'application/xml');
      const manifest = Array.from(xml.getElementsByTagNameNS('*', 'item'));
      const id = Array.from(xml.getElementsByTagNameNS('*', 'meta')).find((meta) => meta.getAttribute('name') === 'cover')?.getAttribute('content');
      const item = manifest.find((node) => node.getAttribute('id') === id || node.getAttribute('properties')?.split(/\s+/).includes('cover-image'));
      const href = item?.getAttribute('href');
      if (href) {
        const path = decodeURIComponent(new URL(href, new URL(opf.name, 'https://epub.invalid/')).pathname.slice(1));
        cover = images.find(({ name }) => name === path);
      }
    }
    cover ||= images.find(({ name }) => /(?:^|\/)cover[^/]*\./i.test(name));
  } else {
    cover = images.sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }))[0];
  }
  if (!cover) return null;
  const ext = cover.name.split('.').pop().toLowerCase();
  return new Blob([await readEntry(cover)], { type: ext === 'jpg' ? 'image/jpeg' : `image/${ext}` });
}

export async function loadShelfCover(entry, target) {
  if (!covers.has(entry.file)) covers.set(entry.file, coverBlob(entry).catch(() => null));
  const blob = await covers.get(entry.file);
  if (!blob || !target.isConnected) return;
  const img = new Image();
  const url = URL.createObjectURL(blob);
  img.alt = '';
  img.onload = () => {
    if (target.isConnected) target.append(img);
    URL.revokeObjectURL(url);
  };
  img.onerror = () => URL.revokeObjectURL(url);
  img.src = url;
}

function openReader(options) {
  let stopReading;
  openModal({
    ...options,
    onMount(slot, close) {
      options.onMount?.(slot, close);
      stopReading = observeReading();
    },
    onClose() {
      stopReading?.();
      options.onClose?.();
    },
  });
}

export async function openLocalFile(file, savedPage = 0, savePage = () => {}, localId) {
  const name = file.name || 'Document';
  const ext = name.split('.').pop().toLowerCase();

  if (['mp3', 'm4a', 'm4b', 'ogg', 'wav', 'flac'].includes(ext)) {
    const url = URL.createObjectURL(file);
    playTrack({ title: name.replace(/\.[^.]+$/, ''), subtitle: 'Local Audio File', src: url, isLive: false, route: '#/shelf' });
    toast(`Playing ${name}`);
    return;
  }

  if (ext === 'pdf') {
    try {
      await openPdf(file, openComicReader, openReader, savedPage, savePage, localId);
    } catch (error) {
      toast(error.message || 'Could not open this PDF.');
    }
    return;
  }

  if (['txt', 'md', 'markdown', 'html', 'htm', 'fb2', 'rtf'].includes(ext)) {
    const rawText = await file.text();
    const cleaned = (ext === 'html' || ext === 'htm' || ext === 'fb2')
      ? rawText.replace(/<(script|style|head)[\s\S]*?<\/\1>/gi, '').replace(/<\/?(p|div|br|h[1-6]|li|section)[^>]*>/gi, '\n\n').replace(/<[^>]+>/g, ' ').replace(/\n{3,}/g, '\n\n').trim()
      : ext === 'rtf'
        ? rawText.replace(/\\par\b|\\line\b/g, '\n\n').replace(/\\[a-z]+-?\d* ?/gi, '').replace(/[{}]/g, '').trim()
        : rawText;
    const html = esc(cleaned).replace(/\n\n+/g, '</p><p>').replace(/\n/g, '<br/>');
    openReader({
      title: name,
      wide: true,
      bodyHtml: `<article class="reader-prose"><p>${html}</p></article>`,
    });
    return;
  }

  if (['docx', 'mobi', 'azw3', 'cbr'].includes(ext)) {
    toast(`“${name}” is saved offline & auto-synced to your eReaders (Kobo Clara BW · OPDS · Inbox)!`);
    window.location.hash = '#/shared';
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
      openComicReader(file, imgs, readEntry, openReader, savedPage, savePage, localId);
    } catch (e) {
      toast(e.message || 'Could not open comic archive.');
    }
    return;
  }

  if (ext === 'epub') {
    try {
      const archive = await parseZipEntries(await file.arrayBuffer());
      await openEpub(file, archive, openReader, savedPage, savePage, localId);
    } catch (error) {
      toast(error.message || 'Could not open EPUB.');
    }
    return;
  }

  toast('Supported local formats: EPUB, CBZ, PDF, TXT, MD, MP3, M4A, OGG.');
}
