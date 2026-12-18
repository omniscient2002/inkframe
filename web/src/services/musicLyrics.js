export const maxLyricsBytes = 32 * 1024;

export function parseMusicLyrics(source) {
  const groups = new Map();
  const plain = [];
  let offset = 0;
  for (const raw of source.trim().split(/\r\n?|\n/)) {
    let line = raw.trim();
    const metadata = /^\[([a-z]+):(.*)\]$/i.exec(line);
    if (metadata) {
      const value = metadata[2].trim();
      if (metadata[1].toLowerCase() === 'offset' && /^[+-]?\d+$/.test(value) && Math.abs(Number(value)) <= 2147483647) {
        offset = Number(value);
      }
      continue;
    }
    const times = [];
    let stamp;
    while ((stamp = /^\[(\d{1,6}):([0-5]\d)(?:[.:](\d{1,3}))?\]/.exec(line))) {
      times.push(Number(stamp[1]) * 60000 + Number(stamp[2]) * 1000 + Number((stamp[3] || '').padEnd(3, '0')));
      line = line.slice(stamp[0].length);
    }
    if (!times.length) plain.push(line);
    for (const time of times) {
      if (!groups.has(time)) groups.set(time, []);
      groups.get(time).push(line.trim());
    }
  }
  return {
    plainText: plain.join('\n').trim(),
    lines: [...groups].sort(([a], [b]) => a - b).map(([time, text]) => ({ startMs: time - offset, text: text.join('\n') })),
  };
}

export async function findMusicLyrics(track, duration, signal) {
  const params = new URLSearchParams({
    track_name: track.title.slice(0, 250),
    artist_name: track.subtitle.slice(0, 250),
  });
  const response = await fetch('https://lrclib.net/api/search?' + params, { signal });
  if (!response.ok) throw new Error('Lyrics lookup is unavailable.');
  const body = await response.text();
  if (body.length > 1000000) throw new Error('Lyrics response is too large.');
  const results = JSON.parse(body);
  if (!Array.isArray(results)) throw new Error('Unexpected lyrics response.');
  const normalize = (value) => typeof value === 'string' ? value.trim().toLowerCase() : '';
  const difference = (seconds) => duration > 0 && Number(seconds) > 0 ? Math.abs(duration - Number(seconds)) : Infinity;
  const matches = results.slice(0, 100).flatMap((item) => {
    if (!item || item.instrumental || normalize(item.trackName) !== normalize(track.title) ||
        normalize(item.artistName) !== normalize(track.subtitle)) return [];
    const distance = difference(item.duration);
    const text = ((distance <= 2 && item.syncedLyrics) || item.plainLyrics);
    if (typeof text !== 'string' || new TextEncoder().encode(text).length > maxLyricsBytes) return [];
    const parsed = parseMusicLyrics(text);
    const lines = parsed.lines.length ? parsed.lines.map((line) => line.text) : parsed.plainText.split('\n');
    const excerpt = lines.filter((line) => line.trim()).slice(0, 4).join('\n');
    if (!excerpt) return [];
    const album = typeof item.albumName === 'string' ? item.albumName.trim() : '';
    return [{ text, excerpt, album, seconds: Number(item.duration) || 0, distance, synced: parsed.lines.length > 0 }];
  }).sort((a, b) => Number(b.synced) - Number(a.synced) ||
    Number(normalize(b.album) === normalize(track.album)) - Number(normalize(a.album) === normalize(track.album)) ||
    a.distance - b.distance);
  const seen = new Set();
  return matches.filter(({ text }) => {
    if (seen.has(text)) return false;
    seen.add(text);
    return true;
  }).slice(0, 8);
}
