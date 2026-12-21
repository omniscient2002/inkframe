// Exact 1:1 port of Android Inkframe's AppPalette.kt + ThemeStudio custom accent & heading typography.

export const COLOR_PRESETS = [
  { id: 'MONOCHROME', label: 'Monochrome', desc: 'Porcelain, black and artwork', heading: 'sans-black', darkShell: false,
    shell: '#f8f6f1', shellSurface: '#f0ede6', shellAccent: '#111111', player: '#121212', playerSurface: '#242424', playerAccent: '#f8f5ec',
    cats: ['#c04d46', '#36699b', '#ae6c20', '#257d79', '#805790', '#4b7a47', '#b8860b'] },
  { id: 'EDITORIAL', label: 'Editorial Paper', desc: 'Ivory, cobalt and oxblood', heading: 'serif', darkShell: false,
    shell: '#faf1e2', shellSurface: '#f4e5ce', shellAccent: '#123edb', player: '#54191b', playerSurface: '#6d2428', playerAccent: '#ffad99',
    cats: ['#a74432', '#396480', '#746091', '#9e542f', '#326475', '#3c7557', '#b37422'] },
  { id: 'STUDIO_LINEN', label: 'Studio Linen', desc: 'Warm alabaster, terracotta and pine ink', heading: 'serif', darkShell: false,
    shell: '#f7f2ea', shellSurface: '#efe7db', shellAccent: '#c25438', player: '#1c2520', playerSurface: '#2a3630', playerAccent: '#e89b72',
    cats: ['#c25438', '#2d5e52', '#b87a28', '#3d5a80', '#6c4f7a', '#4b7843', '#a8576d'] },
  { id: 'COLOR_BLOCK', label: 'Color Block', desc: 'Bright tiles and a cobalt navigation bar', heading: 'sans-black', darkShell: false, solidTiles: true,
    shell: '#ffffff', shellSurface: '#f0f2ff', shellAccent: '#1433ec', player: '#34062f', playerSurface: '#4c1345', playerAccent: '#ff706b',
    cats: ['#ff5457', '#ffcc20', '#14d9c3', '#ff2b91', '#36b3f2', '#22c55e', '#a855f7'] },
  { id: 'MIDNIGHT', label: 'Midnight', desc: 'Navy, cyan and warm copper', heading: 'sans', darkShell: true,
    shell: '#0c1623', shellSurface: '#142235', shellAccent: '#5bf6ff', player: '#301213', playerSurface: '#492024', playerAccent: '#ffb879',
    cats: ['#ff9685', '#91c4ff', '#ffcc82', '#fca385', '#69d6ee', '#6ee7b7', '#d8b4fe'] },
  { id: 'AURORA_INK', label: 'Aurora Ink', desc: 'Obsidian slate, electric aurora teal and violet', heading: 'sans', darkShell: true,
    shell: '#090d16', shellSurface: '#131a29', shellAccent: '#38f2c7', player: '#0e1320', playerSurface: '#1a2236', playerAccent: '#a78bfa',
    cats: ['#f472b6', '#60a5fa', '#fbbf24', '#38f2c7', '#a78bfa', '#34d399', '#fb7185'] },
  { id: 'SOLARIZED_DUSK', label: 'Solarized Dusk', desc: 'Low-glare dusk teal, amber gold and coral', heading: 'serif', darkShell: true,
    shell: '#07262e', shellSurface: '#0d3640', shellAccent: '#d9a036', player: '#062027', playerSurface: '#103842', playerAccent: '#2aa198',
    cats: ['#cb4b16', '#268bd2', '#b58900', '#2aa198', '#6c71c4', '#859900', '#d33682'] },
  { id: 'COLLECTORS', label: 'Collector’s Shelf', desc: 'Pale mint, forest green and amber', heading: 'serif', darkShell: false, solidTiles: true,
    shell: '#ebf1df', shellSurface: '#f8f3e5', shellAccent: '#254727', player: '#653005', playerSurface: '#793c0a', playerAccent: '#ffbb65',
    cats: ['#4d602e', '#984728', '#474d66', '#9e540a', '#34565d', '#3b6e4c', '#875427'] },
  { id: 'KYOTO_KINTSUGI', label: 'Kyoto Kintsugi', desc: 'Sumi ink, antique gold and jade celadon', heading: 'serif', darkShell: true,
    shell: '#121110', shellSurface: '#1c1a18', shellAccent: '#d4af37', player: '#181614', playerSurface: '#26221e', playerAccent: '#e8c96a',
    cats: ['#d4af37', '#6ba292', '#c97b5d', '#8da9c4', '#b58db6', '#7ea87b', '#df9f64'] },
  { id: 'DEEP_REEF', label: 'Deep Reef', desc: 'Abyssal teal, sea-glass and mint', heading: 'sans', darkShell: true,
    shell: '#071418', shellSurface: '#0f2329', shellAccent: '#2dd4bf', player: '#0a1c22', playerSurface: '#143038', playerAccent: '#fb923c',
    cats: ['#2dd4bf', '#38bdf8', '#fb923c', '#818cf8', '#34d399', '#4ade80', '#f472b6'] },
  { id: 'BOTANICAL_CAFE', label: 'Botanical Café', desc: 'Oat linen, matcha moss and honey ochre', heading: 'serif', darkShell: false,
    shell: '#f3efe6', shellSurface: '#ffffff', shellAccent: '#4a6b53', player: '#1f1b18', playerSurface: '#2d2722', playerAccent: '#d99b26',
    cats: ['#4a6b53', '#c96f53', '#d99b26', '#5c7c8a', '#8c6d5e', '#638457', '#a86f4c'] },
  { id: 'RISOGRAPH_PRINT', label: 'Risograph Print', desc: 'Newsprint cream, vermilion and ultramarine', heading: 'sans-black', darkShell: false,
    shell: '#f7f3e9', shellSurface: '#efe9da', shellAccent: '#d62839', player: '#1a1c2c', playerSurface: '#292d42', playerAccent: '#f5b700',
    cats: ['#d62839', '#2346e8', '#f5b700', '#00a878', '#d63af9', '#159a6e', '#e66a2e'] },
  { id: 'VELVET_NOCTURNE', label: 'Velvet Nocturne', desc: 'Aubergine plum, champagne gold and rose', heading: 'serif', darkShell: true,
    shell: '#130e1a', shellSurface: '#1e1729', shellAccent: '#f2d2a9', player: '#1a1224', playerSurface: '#291d38', playerAccent: '#e87a90',
    cats: ['#f2d2a9', '#e87a90', '#a78bfa', '#67e8f9', '#fbbf24', '#6ee7b7', '#f9a8d4'] },
  { id: 'OLED_OBSIDIAN', label: 'OLED Obsidian', desc: 'True pitch black, electric amber and seafoam', heading: 'sans', darkShell: true,
    shell: '#000000', shellSurface: '#0e0f14', shellAccent: '#f59e0b', player: '#000000', playerSurface: '#101218', playerAccent: '#34d399',
    cats: ['#f59e0b', '#38bdf8', '#a78bfa', '#34d399', '#fb7185', '#4ade80', '#fbbf24'] },
  { id: 'KYOTO_MATCHA', label: 'Kyoto Matcha', desc: 'Warm washi paper, ceremonial matcha and vermilion', heading: 'serif', darkShell: false,
    shell: '#f2f0e6', shellSurface: '#e7e4d6', shellAccent: '#3d6b4b', player: '#17211a', playerSurface: '#223026', playerAccent: '#d8a45c',
    cats: ['#c24934', '#3d6b4b', '#a8742a', '#396873', '#6f5580', '#4e7a48', '#9c6b3b'] },
  { id: 'NORDIC_FROST', label: 'Nordic Frost', desc: 'Glacial snow, fjord cobalt and Nordic pine', heading: 'sans', darkShell: false,
    shell: '#f3f7fb', shellSurface: '#e7eef6', shellAccent: '#1d4ed8', player: '#0f1a2a', playerSurface: '#1a2a42', playerAccent: '#60a5fa',
    cats: ['#c2410c', '#1d4ed8', '#0f766e', '#2563eb', '#6d28d9', '#15803d', '#b45309'] },
  { id: 'TERRACOTTA_DUSK', label: 'Terracotta Dusk', desc: 'Desert adobe night, burnt sienna and warm sand', heading: 'serif', darkShell: true,
    shell: '#1a1210', shellSurface: '#281c18', shellAccent: '#ea7a4d', player: '#1e1411', playerSurface: '#2f201b', playerAccent: '#f2c572',
    cats: ['#ea7a4d', '#7dd3fc', '#f2c572', '#6ee7b7', '#d8b4fe', '#86efac', '#fda4af'] },
  { id: 'E_INK', label: 'E-Ink High Contrast', desc: 'Pure white paper and crisp black ink for e-readers', heading: 'serif', darkShell: false,
    shell: '#ffffff', shellSurface: '#ffffff', shellAccent: '#000000', player: '#ffffff', playerSurface: '#f2f2f2', playerAccent: '#000000',
    cats: ['#000000', '#111111', '#222222', '#111111', '#000000', '#1a1a1a', '#262626'] },
  { id: 'PAPER_ORCHARD', label: 'Paper Orchard', desc: 'Blush paper, mulberry ink and soft editorial curves', heading: 'serif', darkShell: false,
    shell: '#fff6f2', shellSurface: '#f2ded7', shellAccent: '#772d47', player: '#2b1822', playerSurface: '#3d2530', playerAccent: '#f7b2ab',
    tileRadius: 18, solidTiles: false, cats: ['#a14361', '#846153', '#a16640', '#85624a', '#7e566e', '#55705d', '#aa5963'] },
  { id: 'SIGNAL_GRID', label: 'Signal Grid', desc: 'Clean paper, electric chartreuse and square color blocks', heading: 'sans-serif-condensed-medium', darkShell: false,
    shell: '#f7f8f2', shellSurface: '#e4e8da', shellAccent: '#384900', player: '#222b11', playerSurface: '#303c1c', playerAccent: '#d8f64b',
    tileRadius: 6, solidTiles: true, cats: ['#e6fa63', '#c7e8fe', '#ffcf96', '#e1bdf0', '#bdd7ff', '#bee4aa', '#f8bfce'] },
  { id: 'CONCERT_INK', label: 'Concert Ink', desc: 'Blue-black, pale lilac and formal serif headings', heading: 'serif', darkShell: true,
    shell: '#151423', shellSurface: '#242236', shellAccent: '#e5d9ff', player: '#10101b', playerSurface: '#211f32', playerAccent: '#d8c0ff',
    tileRadius: 9, solidTiles: false, cats: ['#dd9abc', '#b6a3f4', '#e5cb91', '#c5b8ef', '#9eb7f1', '#a2c2b6', '#e1a997'] },
  { id: 'SUNROOM', label: 'Sunroom', desc: 'Butter paper, dark plum and generous rounded blocks', heading: 'sans-serif-black', darkShell: false,
    shell: '#fff9e8', shellSurface: '#f5e9bf', shellAccent: '#592a43', player: '#2a1c2b', playerSurface: '#3d2940', playerAccent: '#ffd782',
    tileRadius: 23, solidTiles: true, cats: ['#f4b9b1', '#edd99c', '#f9c87c', '#d8bbe7', '#badbd6', '#c4d49b', '#f3d583'] },
  { id: 'HARBOR_ATLAS', label: 'Harbor Atlas', desc: 'Salt-blue paper, deep petrol and compact field-guide type', heading: 'sans-serif-medium', darkShell: false,
    shell: '#eff5f5', shellSurface: '#dde9eb', shellAccent: '#145765', player: '#142b32', playerSurface: '#1a3d45', playerAccent: '#a8dce0',
    tileRadius: 10, solidTiles: false, cats: ['#9e5b52', '#2c6d78', '#92714b', '#438383', '#4d6486', '#4b775f', '#8b646e'] },
];

export const CUSTOM_ACCENT_SWATCHES = [
  { label: 'Default', hex: '' },
  { label: 'Burnished Amber', hex: '#D97706' },
  { label: 'Cobalt Ink', hex: '#1D4ED8' },
  { label: 'Terracotta', hex: '#C25438' },
  { label: 'Emerald Pine', hex: '#0F766E' },
  { label: 'Royal Violet', hex: '#7C3AED' },
  { label: 'Crimson Rose', hex: '#BE123C' },
];

function hexToRgb(hex) {
  const h = hex.replace('#', '');
  return [parseInt(h.slice(0, 2), 16), parseInt(h.slice(2, 4), 16), parseInt(h.slice(4, 6), 16)];
}

function rgbToHex(r, g, b) {
  const c = (n) => Math.max(0, Math.min(255, Math.round(n))).toString(16).padStart(2, '0');
  return `#${c(r)}${c(g)}${c(b)}`;
}

export function blendHex(hexA, hexB, ratio) {
  const [r1, g1, b1] = hexToRgb(hexA);
  const [r2, g2, b2] = hexToRgb(hexB);
  return rgbToHex(r1 + (r2 - r1) * ratio, g1 + (g2 - g1) * ratio, b1 + (b2 - b1) * ratio);
}

function luminance(hex) {
  const [r, g, b] = hexToRgb(hex).map((v) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function contrastRatio(a, b) {
  const l1 = luminance(a), l2 = luminance(b);
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
}

export function readableOn(hex) {
  return contrastRatio('#000000', hex) >= 4.5 ? '#121212' : '#f8f4eb';
}

export function getPresetById(id) {
  return COLOR_PRESETS.find((p) => p.id === id) || COLOR_PRESETS[0];
}

// Exact match to AppPalette.kt PaletteArea.accentFor(preset) lines 101-118!
export function resolvePalette(presetId, mode = 'system', oledBlack = false, customAccent = '', customHeading = '') {
  const preset = getPresetById(presetId);
  const light = mode === 'light' || (mode === 'system' && !preset.darkShell);
  const dark = !light;

  const bg = (dark && oledBlack)
    ? '#000000'
    : (light !== preset.darkShell ? preset.shell : (light ? '#f7f6f0' : '#151719'));

  const surface = (dark && oledBlack)
    ? '#101116'
    : (light !== preset.darkShell ? preset.shellSurface : (light ? '#eeece5' : '#232629'));

  let accent = preset.shellAccent;
  if (customAccent && /^#[0-9a-f]{6}$/i.test(customAccent.trim())) {
    let tint = customAccent.trim();
    const toward = light ? '#000000' : '#ffffff';
    const base = light ? '#f4f2ec' : '#121316';
    let guard = 0;
    while (contrastRatio(tint, base) < 4.5 && guard++ < 8) {
      tint = blendHex(tint, toward, 0.18);
    }
    accent = tint;
  } else if (light && preset.darkShell) {
    accent = '#006577';
  } else if (dark && !preset.darkShell) {
    accent = preset.id === 'MONOCHROME' ? '#ffffff' : blendHex('#ffffff', preset.shellAccent, 0.35);
  }

  const ink = dark ? '#f8f4eb' : '#121212';
  const muted = dark ? '#ccc4bc' : '#4d4c48';
  const rule = blendHex(bg, muted, 0.28);
  const onAccent = readableOn(accent);

  return { preset, light, dark, bg, surface, accent, onAccent, ink, muted, rule, customHeading };
}

export function tileStyleForCategory(palette, catIndex) {
  const marker = palette.preset.cats[catIndex % palette.preset.cats.length];
  const fill = palette.preset.solidTiles
    ? marker
    : blendHex(palette.surface, marker, palette.light ? 0.20 : 0.24);
  const fg = readableOn(fill);
  return { fill, fg, marker };
}

export function resolveAreaPalette(areaIndex, presetId, mode = 'system', oledBlack = false, customAccent = '', customHeading = '') {
  const base = resolvePalette(presetId, mode, oledBlack, customAccent, customHeading);
  const marker = base.preset.cats[areaIndex % base.preset.cats.length];
  const isMono = base.preset.id === 'MONOCHROME';
  const isColorBlock = base.preset.id === 'COLOR_BLOCK';

  // Exact match to AppPalette.kt PaletteArea.accentFor / background / surface
  let accent = marker;
  const toward = base.light ? '#000000' : '#ffffff';
  const contrastBase = base.light ? '#eceae5' : '#26292e';
  let guard = 0;
  while (contrastRatio(accent, contrastBase) < 5.0 && guard++ < 12) {
    accent = blendHex(accent, toward, 0.16);
  }
  const onAccent = readableOn(accent);

  let bg = base.bg;
  if (!(base.dark && oledBlack) && !isMono) {
    bg = blendHex(base.bg, marker, isColorBlock ? 0.12 : 0.065);
  }
  let surface = base.surface;
  if (base.dark && oledBlack) {
    surface = blendHex(base.surface, marker, 0.08);
  } else if (!isMono) {
    surface = blendHex(base.surface, marker, 0.10);
  }
  const rule = blendHex(bg, base.muted, 0.30);
  return { ...base, bg, surface, accent, onAccent, rule, marker };
}

export function applyInkframePalette(presetId, mode = 'system', oledBlack = false, customAccent = '', customHeading = '') {
  const p = resolvePalette(presetId, mode, oledBlack, customAccent, customHeading);
  const feeds = resolveAreaPalette(5, presetId, mode, oledBlack, customAccent, customHeading);
  const root = document.documentElement.style;
  root.setProperty('--bg', p.bg);
  root.setProperty('--home-tile-radius', (p.preset.tileRadius || 13) + 'px');
  root.setProperty('--surface', p.surface);
  root.setProperty('--surface-elevated', p.dark ? blendHex(p.surface, '#ffffff', 0.04) : blendHex(p.surface, '#ffffff', 0.42));
  root.setProperty('--ink', p.ink);
  root.setProperty('--muted', p.muted);
  root.setProperty('--rule', p.rule);
  root.setProperty('--accent', p.accent);
  root.setProperty('--accent-soft', blendHex(p.surface, p.accent, 0.18));
  root.setProperty('--on-accent', p.onAccent);
  root.setProperty('--books', p.preset.cats[1]);
  root.setProperty('--comics', p.preset.cats[0]);
  root.setProperty('--audio', p.preset.cats[2]);
  root.setProperty('--music', p.preset.cats[3]);
  root.setProperty('--video', p.preset.cats[4]);
  root.setProperty('--feeds', p.preset.cats[5]);
  root.setProperty('--feeds-bg', feeds.bg);
  root.setProperty('--feeds-surface', feeds.surface);
  root.setProperty('--feeds-accent', feeds.accent);
  root.setProperty('--feeds-on-accent', feeds.onAccent);
  root.setProperty('--feeds-rule', feeds.rule);
  root.setProperty('--notes', p.preset.cats[6]);
  root.setProperty('--radio', p.preset.cats[3]);

  const effectiveHead = customHeading || p.preset.heading;
  const headingFont = effectiveHead === 'serif'
    ? "Georgia, 'Iowan Old Style', 'Palatino Linotype', serif"
    : effectiveHead === 'sans-serif-condensed-medium'
      ? "'Roboto Condensed', 'Arial Narrow', 'Liberation Sans Narrow', sans-serif"
      : "Roboto, system-ui, -apple-system, 'Segoe UI', sans-serif";
  const headingWeight = (effectiveHead === 'sans-black' || effectiveHead === 'sans-serif-black') ? '900' : effectiveHead.endsWith('-medium') ? '600' : '700';
  root.setProperty('--font-heading', headingFont);
  root.setProperty('--weight-heading', headingWeight);

  const meta = document.getElementById('theme-color-meta');
  if (meta) meta.setAttribute('content', p.bg);
  return p;
}
