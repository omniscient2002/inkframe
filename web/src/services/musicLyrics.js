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
