const box = (left, top, right, bottom) => ({ left, top, right, bottom });
const widthOf = (area) => area.right - area.left;
const heightOf = (area) => area.bottom - area.top;

export function detectPanels(pixels, width, height, rtl = false) {
  if (width < 48 || height < 48 || height > width * 3) return [];
  const root = box(0, 0, width, height);
  const low = new Uint8Array(width * height);
  const high = new Uint8Array(width * height);
  for (let pixel = 0, i = 0; pixel < low.length; pixel++, i += 4) {
    const alpha = pixels[i + 3] / 255;
    const white = 255 * (1 - alpha);
    low[pixel] = Math.round(Math.min(pixels[i], pixels[i + 1], pixels[i + 2]) * alpha + white);
    high[pixel] = Math.round(Math.max(pixels[i], pixels[i + 1], pixels[i + 2]) * alpha + white);
  }

  function segment(dark, relaxed) {
    const isInk = (at) => relaxed && high[at] - low[at] > 30
      || (dark ? high[at] > (relaxed ? 55 : 30) : low[at] < (relaxed ? 202 : 231));
    function cuts(area, horizontal) {
      const start = horizontal ? area.top : area.left;
      const end = horizontal ? area.bottom : area.right;
      const across = horizontal ? widthOf(area) : heightOf(area);
      const minPanel = Math.max(12, Math.floor((horizontal ? height : width) / 12));
      const minGutter = Math.max(2, Math.floor(across / 140));
      const slice = (a, b) => horizontal ? box(area.left, a, area.right, b) : box(a, area.top, b, area.bottom);
      function blank(line) {
        for (let offset = 0; offset < across; offset++) {
          const x = horizontal ? area.left + offset : line;
          const y = horizontal ? line : area.top + offset;
          if (!isInk(y * width + x)) continue;
          if (!relaxed) return false;
          for (let yy = Math.max(area.top, y - 1); yy < Math.min(area.bottom, y + 2); yy++) {
            for (let xx = Math.max(area.left, x - 1); xx < Math.min(area.right, x + 2); xx++) {
              if ((xx !== x || yy !== y) && isInk(yy * width + xx)) return false;
            }
          }
        }
        return true;
      }
      const slices = [];
      let at = start;
      while (at < end && blank(at)) at++;
      let content = at;
      let lastInk = at;
      while (at < end) {
        if (!blank(at)) { lastInk = at++; continue; }
        const gutter = at;
        while (at < end && blank(at)) at++;
        if (at < end && at - gutter >= minGutter && gutter - content >= minPanel && end - at >= minPanel) {
          slices.push(slice(content, gutter));
          content = at;
        }
      }
      if (lastInk + 1 - content < minPanel) return [];
      slices.push(slice(content, lastInk + 1));
      return slices;
    }
    function split(area, depth = 0) {
      if (depth === 4) return [area];
      const rows = cuts(area, true);
      if (rows.length > 1) return rows.flatMap((row) => split(row, depth + 1));
      const row = rows[0] || area;
      const columns = cuts(row, false);
      if (columns.length > 1) return (rtl ? columns.reverse() : columns).flatMap((column) => split(column, depth + 1));
      return [columns[0] || row];
    }
    const result = split(root);
    return result.some((area) => widthOf(area) < width / 10 || heightOf(area) < height / 12) ? [] : result;
  }

  function mixedGutters(region) {
    const neutral = (x, y) => {
      const i = y * width + x;
      return high[i] - low[i] > 24 ? 0 : low[i] >= 216 ? 1 : high[i] <= 44 ? 2 : 0;
    };
    function splitAxis(area, horizontal) {
      const start = horizontal ? area.top : area.left;
      const end = horizontal ? area.bottom : area.right;
      const from = horizontal ? area.left : area.top;
      const to = horizontal ? area.right : area.bottom;
      const minPanel = Math.max(14, Math.floor((horizontal ? height : width) / 11));
      const minGutter = Math.max(3, Math.floor((to - from) / 95));
      function line(at) {
        const x = horizontal ? from : at;
        const y = horizontal ? at : from;
        const color = neutral(x, y);
        if (!color) return 0;
        for (let offset = 1; offset < to - from; offset++) {
          if (neutral(x + (horizontal ? offset : 0), y + (horizontal ? 0 : offset)) !== color) return 0;
        }
        return color;
      }
      const result = [];
      const slab = (a, b) => horizontal ? box(area.left, a, area.right, b) : box(a, area.top, b, area.bottom);
      let content = start;
      for (let at = start; at < end;) {
        const color = line(at);
        if (!color) { at++; continue; }
        const gutter = at++;
        while (at < end && line(at) === color) at++;
        if (at - gutter >= minGutter && at - gutter <= Math.max(minGutter, Math.floor((end - start) / 9))
          && gutter - content >= minPanel && end - at >= minPanel && !line(gutter - 1) && !line(at)) {
          result.push(slab(content, gutter));
          content = at;
        }
      }
      if (result.length) result.push(slab(content, end));
      return result;
    }
    let ambiguous = false;
    function split(area, depth = 0) {
      if (depth === 4) return [area];
      const rows = splitAxis(area, true);
      const columns = splitAxis(area, false);
      if (rows.length) {
        if (columns.length && rows.some((row) => splitAxis(row, false).length !== columns.length)) { ambiguous = true; return [area]; }
        return rows.flatMap((row) => split(row, depth + 1));
      }
      return columns.length ? (rtl ? columns.reverse() : columns).flatMap((column) => split(column, depth + 1)) : [area];
    }
    const result = split(region);
    return ambiguous ? [] : result;
  }

  let selected = [];
  for (const relaxed of [false, true]) {
    const light = segment(false, relaxed);
    const dark = segment(true, relaxed);
    if (light.length > 1 && dark.length > 1) return [];
    selected = light.length > 1 ? light : dark.length > 1 ? dark : [];
    if (selected.length) break;
  }
  const result = selected.length ? selected.flatMap((area) => {
    const parts = mixedGutters(area);
    return parts.length ? parts : [area];
  }) : mixedGutters(root);
  if (result.length < 2 || result.length > 12) return [];
  return result.map(({ left, top, right, bottom }) => box(left / width, top / height, right / width, bottom / height));
}

export async function findComicPanels(blob, rtl) {
  const image = await createImageBitmap(blob);
  try {
    const scale = Math.min(1, 576 / Math.max(image.width, image.height));
    const width = Math.round(image.width * scale);
    const height = Math.round(image.height * scale);
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const context = canvas.getContext('2d', { willReadFrequently: true });
    context.drawImage(image, 0, 0, width, height);
    return detectPanels(context.getImageData(0, 0, width, height).data, width, height, rtl);
  } finally {
    image.close();
  }
}
