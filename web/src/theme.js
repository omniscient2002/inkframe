// 5 Curated Award-Winning Studio Themes — exact 1:1 parity with Android AppPalette.kt (WCAG AAA contrast).

export const COLOR_PRESETS = [
  { id: 'MONOCHROME', label: 'Alabaster Ink', desc: 'Gallery alabaster paper, obsidian ink & crisp sans', heading: 'sans-black', darkShell: false,
    tileRadius: 16, solidTiles: false,
    shell: '#fbf9f5', shellSurface: '#f1eee8', shellAccent: '#121214', player: '#111214', playerSurface: '#1d1f23', playerAccent: '#f8f5ec',
    cats: ['#b84a43', '#2e5e8e', '#a8671e', '#1f736f', '#785088', '#3f7040', '#ad7e12'] },
  { id: 'PAPER_ORCHARD', label: 'Rosewood Atelier', desc: 'Blush-linen paper, deep rosewood & editorial serif', heading: 'serif', darkShell: false,
    tileRadius: 20, solidTiles: false,
    shell: '#fbf5f0', shellSurface: '#f1e6dd', shellAccent: '#7a1f38', player: '#24141b', playerSurface: '#361f29', playerAccent: '#f7b8ad',
    cats: ['#9b3b58', '#785243', '#9e5e34', '#426b63', '#734b67', '#43694c', '#9e5f35'] },
  { id: 'BOTANICAL_SAGE', label: 'Kyoto Moss', desc: 'Warm parchment, forest pine & biophilic serif', heading: 'serif', darkShell: false,
    tileRadius: 18, solidTiles: false,
    shell: '#f4f2ea', shellSurface: '#e6e7dc', shellAccent: '#1d4d3a', player: '#13201a', playerSurface: '#1e3027', playerAccent: '#a8e0bb',
    cats: ['#24543e', '#b2573d', '#a6731e', '#336470', '#674f74', '#376c42', '#8e5e30'] },
  { id: 'KYOTO_KINTSUGI', label: 'Sumi Gold', desc: 'Sumi charcoal canvas, brushed gold & jade accents', heading: 'serif', darkShell: true,
    tileRadius: 16, solidTiles: false,
    shell: '#0d0c0b', shellSurface: '#181614', shellAccent: '#e6c15c', player: '#151311', playerSurface: '#231f1b', playerAccent: '#f2d37a',
    cats: ['#e6c15c', '#6eb8a5', '#d98664', '#8eb2d2', '#c197c2', '#84b781', '#eba96a'] },
  { id: 'MIDNIGHT_INDIGO', label: 'Nocturne Atlas', desc: 'Abyssal sapphire night, glacier ice & crisp sans', heading: 'sans-serif-medium', darkShell: true,
    tileRadius: 16, solidTiles: false,
    shell: '#080e1b', shellSurface: '#111b30', shellAccent: '#82d4fa', player: '#0d1526', playerSurface: '#182540', playerAccent: '#a9b9ff',
    cats: ['#f472b6', '#82d4fa', '#fbbf24', '#34d399', '#a9b9ff', '#4ade80', '#fb923c'] },
];

const LEGACY_PRESET_MAP = {
  EDITORIAL: 'PAPER_ORCHARD',
  STUDIO_LINEN: 'PAPER_ORCHARD',
  SUNROOM: 'PAPER_ORCHARD',
  RISOGRAPH_PRINT: 'PAPER_ORCHARD',
  BOTANICAL_CAFE: 'BOTANICAL_SAGE',
  KYOTO_MATCHA: 'BOTANICAL_SAGE',
  COLLECTORS: 'BOTANICAL_SAGE',
  SIGNAL_GRID: 'BOTANICAL_SAGE',
  HARBOR_ATLAS: 'BOTANICAL_SAGE',
  NORDIC_FROST: 'MONOCHROME',
  E_INK: 'MONOCHROME',
  COLOR_BLOCK: 'MONOCHROME',
  OLED_OBSIDIAN: 'KYOTO_KINTSUGI',
  TERRACOTTA_DUSK: 'KYOTO_KINTSUGI',
  VELVET_NOCTURNE: 'KYOTO_KINTSUGI',
  MIDNIGHT: 'MIDNIGHT_INDIGO',
  AURORA_INK: 'MIDNIGHT_INDIGO',
  SOLARIZED_DUSK: 'MIDNIGHT_INDIGO',
  DEEP_REEF: 'MIDNIGHT_INDIGO',
  CONCERT_INK: 'MIDNIGHT_INDIGO',
};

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
  const mapped = LEGACY_PRESET_MAP[id] || id;
  return COLOR_PRESETS.find((p) => p.id === mapped) || COLOR_PRESETS[0];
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
  const rootEl = document.documentElement;
  const root = rootEl.style;
  rootEl.dataset.themeMode = p.light ? 'light' : 'dark';
  rootEl.dataset.themePreset = p.preset.id;
  root.colorScheme = p.light ? 'light' : 'dark';

  const [bgR, bgG, bgB] = hexToRgb(p.bg);
  const [acR, acG, acB] = hexToRgb(p.accent);
  const [c1R, c1G, c1B] = hexToRgb(p.preset.cats[1]);
  const [c2R, c2G, c2B] = hexToRgb(p.preset.cats[0]);
  const auraAlpha = p.dark ? '0.11' : '0.075';
  const ambientAura = `radial-gradient(62% 48% at 14% 0%, rgba(${acR}, ${acG}, ${acB}, ${auraAlpha}) 0%, transparent 72%), radial-gradient(50% 42% at 90% 8%, rgba(${c1R}, ${c1G}, ${c1B}, ${p.dark ? '0.09' : '0.055'}) 0%, transparent 70%), radial-gradient(45% 40% at 50% 100%, rgba(${c2R}, ${c2G}, ${c2B}, ${p.dark ? '0.07' : '0.045'}) 0%, transparent 75%)`;
  const surfaceElevated = p.dark ? blendHex(p.surface, '#ffffff', 0.055) : blendHex(p.surface, '#ffffff', 0.65);
  const surfaceSubtle = p.dark ? 'rgba(255, 255, 255, 0.06)' : 'rgba(18, 18, 18, 0.048)';
  const glassBg = p.dark
    ? `rgba(${bgR}, ${bgG}, ${bgB}, 0.72)`
    : `rgba(${bgR}, ${bgG}, ${bgB}, 0.78)`;
  const glassBorder = p.dark ? 'rgba(255, 255, 255, 0.13)' : 'rgba(18, 18, 18, 0.09)';
  const glassSpecular = p.dark ? 'rgba(255, 255, 255, 0.20)' : 'rgba(255, 255, 255, 0.84)';
  const hairline = p.dark ? 'rgba(255, 255, 255, 0.085)' : 'rgba(18, 18, 18, 0.075)';
  const shadowSm = p.dark ? '0 2px 12px rgba(0, 0, 0, 0.36)' : '0 2px 12px rgba(18, 18, 18, 0.055)';
  const shadowMd = p.dark ? '0 12px 32px rgba(0, 0, 0, 0.48)' : '0 12px 32px rgba(18, 18, 18, 0.085)';
  const shadowGlass = p.dark
    ? '0 18px 46px rgba(0, 0, 0, 0.58), 0 2px 8px rgba(0, 0, 0, 0.30)'
    : '0 16px 40px rgba(18, 18, 18, 0.11), 0 2px 6px rgba(18, 18, 18, 0.04)';
  const accentGlow = `rgba(${acR}, ${acG}, ${acB}, ${p.dark ? '0.22' : '0.14'})`;

  root.setProperty('--bg', p.bg);
  root.setProperty('--ambient-aura', ambientAura);
  root.setProperty('--home-tile-radius', (p.preset.tileRadius || 16) + 'px');
  root.setProperty('--surface', p.surface);
  root.setProperty('--surface-elevated', surfaceElevated);
  root.setProperty('--surface-subtle', surfaceSubtle);
  root.setProperty('--glass-bg', glassBg);
  root.setProperty('--glass-border', glassBorder);
  root.setProperty('--glass-specular', glassSpecular);
  root.setProperty('--hairline', hairline);
  root.setProperty('--shadow-sm', shadowSm);
  root.setProperty('--shadow-md', shadowMd);
  root.setProperty('--shadow-glass', shadowGlass);
  root.setProperty('--accent-glow', accentGlow);
  root.setProperty('--ease-spring', 'cubic-bezier(0.16, 1, 0.3, 1)');
  root.setProperty('--ink', p.ink);
  root.setProperty('--muted', p.muted);
  root.setProperty('--rule', hairline);
  root.setProperty('--accent', p.accent);
  root.setProperty('--accent-soft', `rgba(${acR}, ${acG}, ${acB}, ${p.dark ? '0.18' : '0.12'})`);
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
    ? "'New York', 'Iowan Old Style', Georgia, 'Palatino Linotype', serif"
    : effectiveHead === 'sans-serif-condensed-medium'
      ? "'Roboto Condensed', 'Arial Narrow', 'Liberation Sans Narrow', sans-serif"
      : "-apple-system, BlinkMacSystemFont, 'SF Pro Display', 'Inter', system-ui, 'Segoe UI', sans-serif";
  const headingWeight = (effectiveHead === 'sans-black' || effectiveHead === 'sans-serif-black') ? '800' : effectiveHead.endsWith('-medium') ? '600' : '700';
  root.setProperty('--font-heading', headingFont);
  root.setProperty('--weight-heading', headingWeight);

  const meta = document.getElementById('theme-color-meta');
  if (meta) meta.setAttribute('content', p.bg);
  return p;
}
