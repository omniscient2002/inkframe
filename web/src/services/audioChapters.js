const MAX_CHAPTERS = 3000;
const MAX_METADATA = 8 * 1024 * 1024;
const utf8 = new TextDecoder();
const fourcc = (view, offset) => String.fromCharCode(...new Uint8Array(view.buffer, view.byteOffset + offset, 4));
const read = async (file, offset, size) => new DataView(await file.slice(offset, offset + size).arrayBuffer());

async function boxes(file, start, end) {
  const result = [];
  for (let at = start; end - at >= 8 && result.length < 20000;) {
    const head = await read(file, at, Math.min(16, end - at));
    if (head.byteLength < 8) break;
    const basic = head.getUint32(0);
    const header = basic === 1 ? 16 : 8;
    if (head.byteLength < header) break;
    const size = basic === 1 ? Number(head.getBigUint64(8)) : basic || end - at;
    if (!Number.isSafeInteger(size) || size < header || size > end - at) break;
    result.push({ type: fourcc(head, 4), start: at + header, end: at + size });
    at += size;
  }
  return result;
}

async function payload(file, box) {
  if (!box || box.end - box.start > MAX_METADATA) return null;
  return read(file, box.start, box.end - box.start);
}

async function headerField(file, box) {
  if (!box) return 0;
  const view = await read(file, box.start, Math.min(24, box.end - box.start));
  if (!view.byteLength) return 0;
  const version = view.getUint8(0);
  const field = version === 0 ? 12 : version === 1 ? 20 : -1;
  return field >= 0 && view.byteLength >= field + 4 ? view.getUint32(field) : 0;
}

async function table(file, box, width, decode) {
  const view = await payload(file, box);
  if (!view || view.byteLength < 8) return [];
  const count = view.getUint32(4);
  if (count > MAX_CHAPTERS || 8 + count * width > view.byteLength) return [];
  return Array.from({ length: count }, (_, index) => decode(view, 8 + index * width));
}

async function textTrack(file, media) {
  const children = await boxes(file, media.start, media.end);
  const timescale = await headerField(file, children.find(({ type }) => type === 'mdhd'));
  const info = children.find(({ type }) => type === 'minf');
  if (!timescale || !info) return [];
  const sampleTable = (await boxes(file, info.start, info.end)).find(({ type }) => type === 'stbl');
  if (!sampleTable) return [];
  const entries = Object.fromEntries((await boxes(file, sampleTable.start, sampleTable.end)).map((box) => [box.type, box]));
  const desc = await payload(file, entries.stsd);
  if (!desc || desc.byteLength < 16 || !['text', 'tx3g'].includes(fourcc(desc, 12))) return [];
  const timing = await table(file, entries.stts, 8, (v, at) => [v.getUint32(at), v.getUint32(at + 4)]);
  const mapping = await table(file, entries.stsc, 12, (v, at) => [v.getUint32(at), v.getUint32(at + 4)]);
  const offsets = entries.co64
    ? await table(file, entries.co64, 8, (v, at) => Number(v.getBigUint64(at)))
    : await table(file, entries.stco, 4, (v, at) => v.getUint32(at));
  const sizes = await payload(file, entries.stsz);
  if (!sizes || sizes.byteLength < 12 || mapping[0]?.[0] !== 1) return [];
  if (mapping.some(([index, count], i) => count === 0 || (i && index <= mapping[i - 1][0]))) return [];
  const uniform = sizes.getUint32(4);
  const count = sizes.getUint32(8);
  if (!count || count > MAX_CHAPTERS || (!uniform && sizes.byteLength < 12 + count * 4)) return [];
  const starts = [];
  let ticks = 0;
  for (const [samples, delta] of timing) {
    if (samples > count - starts.length) return [];
    for (let i = 0; i < samples; i++) {
      starts.push(ticks / timescale);
      ticks += delta;
    }
  }
  if (starts.length !== count) return [];
  let map = 0;
  const chapters = [];
  for (const [index, first] of offsets.entries()) {
    while (map + 1 < mapping.length && mapping[map + 1][0] <= index + 1) map++;
    let at = first;
    const samples = mapping[map][1];
    if (samples > count - chapters.length) return [];
    for (let i = 0; i < samples; i++) {
      const sample = chapters.length;
      const size = uniform || sizes.getUint32(12 + sample * 4);
      if (!Number.isSafeInteger(at) || size < 2 || at + size > file.size) return [];
      const data = await read(file, at, Math.min(size, 4098));
      const length = data.getUint16(0);
      if (length > data.byteLength - 2) return [];
      chapters.push({ time: starts[sample], title: utf8.decode(new Uint8Array(data.buffer, 2, length)).trim() });
      at += size;
    }
    if (chapters.length === count) return chapters;
  }
  return [];
}

async function neroChapters(file, box) {
  const view = await payload(file, box);
  if (!view || view.byteLength < 5) return [];
  const version = view.getUint8(0);
  const countAt = version === 0 ? 4 : version === 1 ? 8 : -1;
  if (countAt < 0 || countAt >= view.byteLength) return [];
  const chapters = [];
  let at = countAt + 1;
  for (let i = 0; i < view.getUint8(countAt); i++) {
    if (at + 9 > view.byteLength) return [];
    const time = Number(view.getBigUint64(at)) / 10000000;
    const length = view.getUint8(at + 8);
    if (at + 9 + length > view.byteLength) return [];
    chapters.push({ time, title: utf8.decode(new Uint8Array(view.buffer, at + 9, length)).trim() });
    at += 9 + length;
  }
  return chapters;
}

async function mp4(file) {
  const movie = (await boxes(file, 0, file.size)).find(({ type }) => type === 'moov');
  if (!movie) return [];
  const parts = await boxes(file, movie.start, movie.end);
  const tracks = new Map();
  const references = [];
  for (const track of parts.filter(({ type }) => type === 'trak').slice(0, 128)) {
    const children = await boxes(file, track.start, track.end);
    const id = await headerField(file, children.find(({ type }) => type === 'tkhd'));
    const media = children.find(({ type }) => type === 'mdia');
    if (id && media) tracks.set(id, media);
    for (const link of children.filter(({ type }) => type === 'tref')) {
      for (const ref of (await boxes(file, link.start, link.end)).filter(({ type }) => type === 'chap')) {
        const view = await read(file, ref.start, Math.min(256, ref.end - ref.start));
        for (let offset = 0; offset + 4 <= view.byteLength; offset += 4) references.push(view.getUint32(offset));
      }
    }
  }
  for (const id of new Set(references)) {
    if (!tracks.has(id)) continue;
    const chapters = await textTrack(file, tracks.get(id)).catch(() => []);
    if (chapters.length) return chapters;
  }
  for (const data of parts.filter(({ type }) => type === 'udta')) {
    const chpl = (await boxes(file, data.start, data.end)).find(({ type }) => type === 'chpl');
    if (chpl) return neroChapters(file, chpl);
  }
  return [];
}

function syncSafe(view, start) {
  let size = 0;
  for (let i = 0; i < 4; i++) {
    const byte = view.getUint8(start + i);
    if (byte > 127) return -1;
    size = size * 128 + byte;
  }
  return size;
}

function* id3Frames(view, start, end, version) {
  for (let at = start, count = 0; at >= 0 && at + 10 <= end && count < 32768; count++) {
    if (!view.getUint8(at)) break;
    const size = version === 4 ? syncSafe(view, at + 4) : view.getUint32(at + 4);
    const next = at + 10 + size;
    if (size < 0 || next > end) break;
    if (!view.getUint8(at + 9)) yield { type: fourcc(view, at), start: at + 10, end: next };
    at = next;
  }
}

function readId3Text(view, frame) {
  if (frame.end - frame.start < 2) return '';
  const encoding = ['iso-8859-1', 'utf-16', 'utf-16be', 'utf-8'][view.getUint8(frame.start)];
  if (!encoding) return '';
  const data = new Uint8Array(view.buffer, frame.start + 1, Math.min(4096, frame.end - frame.start - 1));
  const decoder = new TextDecoder(encoding === 'utf-16' && data[0] === 0xfe && data[1] === 0xff ? 'utf-16be' : encoding);
  return decoder.decode(data).replace(/\0/g, '').trim();
}

function id3Title(view, start, end, version) {
  for (const frame of id3Frames(view, start, end, version)) {
    if (frame.type === 'TIT2') return readId3Text(view, frame);
  }
  return '';
}

async function readId3(file) {
  const header = await read(file, 0, 10);
  if (header.byteLength < 10 || fourcc(header, 0).slice(0, 3) !== 'ID3') return null;
  const version = header.getUint8(3);
  const flags = header.getUint8(5);
  const size = syncSafe(header, 6);
  if (![3, 4].includes(version) || (flags & 128) || size < 1 || size > MAX_METADATA || size + 10 > file.size) return null;
  const view = await read(file, 10, size);
  const limit = version === 4 && (flags & 16) ? size - 10 : size;
  const offset = flags & 64 ? (version === 4 ? syncSafe(view, 0) : view.getUint32(0) + 4) : 0;
  return { view, limit, offset, version };
}

async function id3(file) {
  const tag = await readId3(file);
  if (!tag) return [];
  const { view, limit, offset, version } = tag;
  const chapters = [];
  const bytes = new Uint8Array(view.buffer);
  for (const frame of id3Frames(view, offset, limit, version)) {
    if (frame.type !== 'CHAP') continue;
    const marker = bytes.indexOf(0, frame.start);
    if (marker < frame.start || marker + 17 > frame.end) continue;
    const time = view.getUint32(marker + 1) / 1000;
    chapters.push({ time, title: id3Title(view, marker + 17, frame.end, version) });
    if (chapters.length >= MAX_CHAPTERS) break;
  }
  return chapters;
}

export async function readAudioChapters(file) {
  if (!file) return [];
  try {
    const ext = file.name?.split('.').pop()?.toLowerCase();
    const chapters = ['m4a', 'm4b'].includes(ext) ? await mp4(file) : ['mp3', 'aac'].includes(ext) ? await id3(file) : [];
    chapters.sort((a, b) => a.time - b.time);
    return chapters.filter((chapter, index) => chapter.time !== chapters[index - 1]?.time)
      .map((chapter, index) => ({ ...chapter, title: chapter.title || 'Chapter ' + (index + 1) }));
  } catch {
    return [];
  }
}

export async function readMusicTags(file) {
  try {
    if (!/\.mp3$/i.test(file.name)) return {};
    const tag = await readId3(file);
    if (!tag) return {};
    const names = { TIT2:'title', TPE1:'artist', TALB:'album', TPE2:'albumArtist' };
    const result = {};
    for (const frame of id3Frames(tag.view, tag.offset, tag.limit, tag.version)) {
      const name = names[frame.type];
      if (name && !result[name]) {
        const value = readId3Text(tag.view, frame);
        if (value) result[name] = value;
      }
    }
    return result;
  } catch {
    return {};
  }
}
