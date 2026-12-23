// Customizable Avatar Studio & Club Picture Studio — crisp vector illustrations,
// studio palettes, accessories, frames, photo cropping, and live backend sync.
import { esc, openModal, toast } from '../config.js';
import { communityRequest as request } from '../services/api.js?v=26';

export const AVATAR_PALETTES = [
  { id: 'amber', label: 'Amber', c1: '#78350F', c2: '#D97706', c3: '#FDE68A' },
  { id: 'indigo', label: 'Indigo', c1: '#172554', c2: '#3B82F6', c3: '#93C5FD' },
  { id: 'emerald', label: 'Emerald', c1: '#064E3B', c2: '#10B981', c3: '#A7F3D0' },
  { id: 'rose', label: 'Rose', c1: '#881337', c2: '#F43F5E', c3: '#FECDD3' },
  { id: 'violet', label: 'Violet', c1: '#3B0764', c2: '#8B5CF6', c3: '#DDD6FE' },
  { id: 'ocean', label: 'Ocean', c1: '#0C4A6E', c2: '#06B6D4', c3: '#A5F3FC' },
  { id: 'kintsugi', label: 'Kintsugi', c1: '#18181B', c2: '#B48228', c3: '#FDE68A' },
  { id: 'sunset', label: 'Sunset', c1: '#7C2D12', c2: '#F97316', c3: '#FED7AA' },
  { id: 'sage', label: 'Sage', c1: '#264233', c2: '#6E9B74', c3: '#DCEEDE' },
  { id: 'midnight', label: 'Midnight', c1: '#0F172A', c2: '#38BDF8', c3: '#BAE6FD' },
  { id: 'crimson', label: 'Crimson', c1: '#7F1D1D', c2: '#DC2626', c3: '#FECACA' },
  { id: 'aurora', label: 'Aurora', c1: '#312E81', c2: '#10B981', c3: '#C4B5FD' },
];

export const PERSON_STYLES = [
  { id: 'reader', label: 'Reader' },
  { id: 'scholar', label: 'Scholar' },
  { id: 'artist', label: 'Artist' },
  { id: 'audiophile', label: 'Listener' },
  { id: 'astronaut', label: 'Explorer' },
  { id: 'cat', label: 'Cat' },
  { id: 'owl', label: 'Owl' },
  { id: 'fox', label: 'Fox' },
  { id: 'bot', label: 'Bot' },
  { id: 'spark', label: 'Spark' },
  { id: 'lotus', label: 'Lotus' },
  { id: 'monogram', label: 'Initials' },
];

export const ACCESSORIES = [
  { id: 'none', label: 'None' },
  { id: 'glasses', label: 'Glasses' },
  { id: 'headphones', label: 'Headphones' },
  { id: 'crown', label: 'Crown' },
  { id: 'beret', label: 'Beret' },
  { id: 'stars', label: 'Stars' },
];

export const AVATAR_RINGS = [
  { id: 'none', label: 'Clean' },
  { id: 'minimal', label: 'Soft' },
  { id: 'gold', label: 'Gold' },
  { id: 'neon', label: 'Neon' },
  { id: 'prism', label: 'Prism' },
  { id: 'double', label: 'Double' },
];

export const CLUB_ICONS = [
  { id: 'book', label: 'Book' },
  { id: 'comic', label: 'Manga' },
  { id: 'planet', label: 'Sci-Fi' },
  { id: 'headphones', label: 'Audio' },
  { id: 'vinyl', label: 'Vinyl' },
  { id: 'palette', label: 'Art' },
  { id: 'coffee', label: 'Cafe' },
  { id: 'sparkles', label: 'Fantasy' },
  { id: 'film', label: 'Cinema' },
  { id: 'quill', label: 'Essays' },
];

export function paletteById(id) {
  return AVATAR_PALETTES.find((p) => p.id === id) || AVATAR_PALETTES[0];
}

export function deriveInitials(name, fallback = 'AR') {
  const clean = String(name || '').trim().split(/\s+/).filter(Boolean).slice(0, 2)
    .map((w) => w[0]?.toUpperCase() || '').join('').replace(/[^A-Z0-9]/g, '');
  return clean || fallback;
}

function ringSvg(ring, square = false) {
  if (!ring || ring === 'none') return '';
  if (ring === 'double') {
    return square
      ? '<rect x="10" y="10" width="236" height="236" rx="46" fill="none" stroke="rgba(255,255,255,0.75)" stroke-width="5"/><rect x="22" y="22" width="212" height="212" rx="36" fill="none" stroke="rgba(255,255,255,0.55)" stroke-width="4"/>'
      : '<circle cx="128" cy="128" r="118" fill="none" stroke="rgba(255,255,255,0.75)" stroke-width="5"/><circle cx="128" cy="128" r="106" fill="none" stroke="rgba(255,255,255,0.55)" stroke-width="4"/>';
  }
  const stroke = ring === 'gold' ? 'url(#rgGold)' : ring === 'neon' ? 'url(#rgNeon)' : ring === 'prism' ? 'url(#rgPrism)' : 'rgba(255,255,255,0.5)';
  const sw = ring === 'minimal' ? 6 : 10;
  return square
    ? `<rect x="9" y="9" width="238" height="238" rx="48" fill="none" stroke="${stroke}" stroke-width="${sw}"/>`
    : `<circle cx="128" cy="128" r="119" fill="none" stroke="${stroke}" stroke-width="${sw}"/>`;
}

function accessorySvg(acc, pal) {
  if (acc === 'glasses') {
    return '<g fill="none" stroke="#ffffff" stroke-width="4.5"><ellipse cx="107" cy="122" rx="17" ry="14"/><ellipse cx="149" cy="122" rx="17" ry="14"/><line x1="124" y1="122" x2="132" y2="122"/></g>';
  }
  if (acc === 'headphones') {
    return '<g><path d="M64 118 A64 64 0 0 1 192 118" fill="none" stroke="#FACC15" stroke-width="8" stroke-linecap="round"/><rect x="56" y="104" width="22" height="46" rx="11" fill="#1E293B"/><rect x="178" y="104" width="22" height="46" rx="11" fill="#1E293B"/></g>';
  }
  if (acc === 'crown') {
    return '<polygon points="88,72 96,42 112,60 128,34 144,60 160,42 168,72" fill="#FACC15"/>';
  }
  if (acc === 'beret') {
    return `<ellipse cx="129" cy="67" rx="57" ry="21" fill="${pal.c3}"/><circle cx="129" cy="45" r="7" fill="${pal.c3}"/>`;
  }
  if (acc === 'stars') {
    return '<g fill="#FEF08A"><circle cx="48" cy="60" r="6"/><circle cx="203" cy="69" r="7"/><circle cx="193" cy="187" r="5"/><circle cx="55" cy="171" r="4.5"/></g>';
  }
  return '';
}

function personBodySvg(style, accessory, pal, initials) {
  if (style === 'monogram') {
    return `<text x="128" y="156" text-anchor="middle" fill="#ffffff" font-family="Georgia,serif" font-weight="700" font-size="94">${esc(initials)}</text>`;
  }
  if (style === 'spark') {
    return `<polygon points="128,42 150,106 214,128 150,150 128,214 106,150 42,128 106,106" fill="rgba(255,255,255,0.92)"/><circle cx="128" cy="128" r="16" fill="${pal.c3}"/>`;
  }
  if (style === 'lotus') {
    return `<ellipse cx="128" cy="113" rx="26" ry="59" fill="rgba(255,255,255,0.92)"/><ellipse cx="92" cy="138" rx="34" ry="46" fill="rgba(255,255,255,0.72)"/><ellipse cx="164" cy="138" rx="34" ry="46" fill="rgba(255,255,255,0.72)"/><ellipse cx="128" cy="167" rx="36" ry="21" fill="${pal.c3}"/>`;
  }
  if (style === 'bot') {
    return `<rect x="64" y="78" width="128" height="110" rx="34" fill="#F1F5F9"/><rect x="52" y="194" width="152" height="82" rx="36" fill="#F1F5F9"/><rect x="82" y="106" width="92" height="46" rx="20" fill="#0F172A"/><circle cx="106" cy="128" r="10" fill="${pal.c3}"/><circle cx="150" cy="128" r="10" fill="${pal.c3}"/><line x1="128" y1="78" x2="128" y2="48" stroke="${pal.c3}" stroke-width="6"/><circle cx="128" cy="48" r="10" fill="${pal.c3}"/>`;
  }
  if (style === 'cat' || style === 'owl' || style === 'fox') {
    const fur = style === 'fox' ? '#F97316' : style === 'owl' ? '#E2C8A8' : '#F5F1EB';
    const ears = style === 'owl'
      ? '<polygon points="68,106 80,56 112,86" fill="#A88660"/><polygon points="188,106 176,56 144,86" fill="#A88660"/>'
      : `<polygon points="62,118 82,50 116,92" fill="${fur}"/><polygon points="194,118 174,50 140,92" fill="${fur}"/><polygon points="74,108 86,66 106,94" fill="#FBB6CE"/><polygon points="182,108 170,66 150,94" fill="#FBB6CE"/>`;
    const faceExtra = style === 'fox' ? '<path d="M68 158 Q128 212 188 158 Q128 176 68 158 Z" fill="#ffffff"/>' : '';
    const eyes = style === 'owl'
      ? '<circle cx="102" cy="130" r="22" fill="#ffffff"/><circle cx="154" cy="130" r="22" fill="#ffffff"/><circle cx="103" cy="129" r="9" fill="#1C1923"/><circle cx="155" cy="129" r="9" fill="#1C1923"/><polygon points="118,148 138,148 128,170" fill="#F59E0B"/>'
      : '<ellipse cx="102" cy="133" rx="8" ry="9" fill="#1C1923"/><ellipse cx="154" cy="133" rx="8" ry="9" fill="#1C1923"/><circle cx="101" cy="130" r="3" fill="#ffffff"/><circle cx="153" cy="130" r="3" fill="#ffffff"/><polygon points="120,152 136,152 128,162" fill="#1C1923"/>';
    return `<ellipse cx="128" cy="242" rx="86" ry="58" fill="rgba(255,255,255,0.2)" />${ears}<ellipse cx="128" cy="139" rx="66" ry="61" fill="${fur}"/>${faceExtra}${eyes}${accessorySvg(accessory, pal)}`;
  }

  // Stylized reader portrait (reader, scholar, artist, audiophile, astronaut)
  const skin = style === 'artist' ? '#F8D6BC' : style === 'audiophile' ? '#C6865C' : style === 'astronaut' ? '#F4D2B8' : style === 'scholar' ? '#EBBE9C' : '#F2C8A8';
  const hair = style === 'astronaut' ? '#E2E8F0' : style === 'artist' ? '#1E1B2E' : style === 'scholar' ? '#4A261C' : '#292524';
  const shirt = style === 'astronaut' ? '#F1F5F9' : pal.c1;
  const backHair = (style === 'artist' || style === 'scholar') ? `<rect x="68" y="72" width="120" height="118" rx="52" fill="${hair}"/>` : '';
  const beard = style === 'audiophile' ? `<path d="M88 152 Q128 192 168 152 Q128 176 88 152 Z" fill="${hair}"/>` : '';
  const visor = style === 'astronaut' ? '<circle cx="128" cy="122" r="66" fill="none" stroke="rgba(255,255,255,0.5)" stroke-width="5"/>' : '';
  return `
    <ellipse cx="128" cy="241" rx="90" ry="63" fill="${shirt}"/>
    <polygon points="106,182 128,212 150,182" fill="${pal.c3}"/>
    ${backHair}
    <rect x="114" y="160" width="28" height="34" rx="12" fill="${skin}" opacity="0.88"/>
    <ellipse cx="128" cy="126" rx="50" ry="54" fill="${skin}"/>
    <path d="M74 102 A54 40 0 0 1 182 102 Z" fill="${hair}"/>
    ${style === 'reader' ? `<ellipse cx="110" cy="84" rx="28" ry="18" fill="${hair}"/>` : ''}
    ${beard}
    <ellipse cx="108" cy="123" rx="6" ry="7" fill="#1C1923"/>
    <ellipse cx="148" cy="123" rx="6" ry="7" fill="#1C1923"/>
    <circle cx="107" cy="120" r="2.2" fill="#ffffff"/>
    <circle cx="147" cy="120" r="2.2" fill="#ffffff"/>
    <path d="M114 146 Q128 158 142 146" fill="none" stroke="#944E44" stroke-width="4.5" stroke-linecap="round"/>
    ${visor}
    ${accessorySvg(accessory, pal)}
  `;
}

function clubEmblemSvg(icon, pal) {
  switch (icon) {
    case 'comic':
      return `<g fill="none" stroke="#ffffff" stroke-width="6"><rect x="52" y="52" width="70" height="68" rx="10"/><rect x="134" y="52" width="70" height="68" rx="10"/><rect x="52" y="132" width="152" height="70" rx="10"/></g><polygon points="128,80 142,106 174,102 148,124 160,154 128,138 96,154 108,124 82,102 114,106" fill="${pal.c3}"/>`;
    case 'planet':
      return `<circle cx="128" cy="128" r="50" fill="#ffffff"/><circle cx="111" cy="107" r="11" fill="${pal.c1}"/><path d="M40 142 Q128 182 216 116" fill="none" stroke="${pal.c3}" stroke-width="11" stroke-linecap="round"/><circle cx="62" cy="62" r="6" fill="#ffffff"/><circle cx="196" cy="70" r="5" fill="#ffffff"/><circle cx="188" cy="190" r="6" fill="#ffffff"/>`;
    case 'headphones':
      return `<path d="M58 124 A70 68 0 0 1 198 124" fill="none" stroke="#ffffff" stroke-width="14" stroke-linecap="round"/><rect x="48" y="116" width="34" height="72" rx="17" fill="#ffffff"/><rect x="174" y="116" width="34" height="72" rx="17" fill="#ffffff"/><g stroke="${pal.c3}" stroke-width="7" stroke-linecap="round"><line x1="108" y1="154" x2="108" y2="132"/><line x1="128" y1="166" x2="128" y2="118"/><line x1="148" y1="154" x2="148" y2="132"/></g>`;
    case 'vinyl':
      return `<circle cx="128" cy="128" r="84" fill="#141418"/><circle cx="128" cy="128" r="66" fill="none" stroke="rgba(255,255,255,0.28)" stroke-width="3"/><circle cx="128" cy="128" r="50" fill="none" stroke="rgba(255,255,255,0.28)" stroke-width="3"/><circle cx="128" cy="128" r="34" fill="${pal.c3}"/><circle cx="128" cy="128" r="8" fill="#141418"/>`;
    case 'palette':
      return `<ellipse cx="128" cy="130" rx="78" ry="68" fill="#ffffff"/><circle cx="163" cy="159" r="17" fill="${pal.c1}"/><circle cx="93" cy="103" r="11" fill="#F43F5E"/><circle cx="129" cy="89" r="11" fill="#FACC15"/><circle cx="165" cy="105" r="11" fill="#38BDF8"/><circle cx="87" cy="145" r="11" fill="#34D399"/>`;
    case 'coffee':
      return `<rect x="68" y="96" width="104" height="96" rx="22" fill="#ffffff"/><path d="M172 114 C202 114 202 164 172 164" fill="none" stroke="#ffffff" stroke-width="12"/><g stroke="${pal.c3}" stroke-width="7" stroke-linecap="round"><line x1="98" y1="76" x2="98" y2="54"/><line x1="122" y1="76" x2="122" y2="48"/><line x1="146" y1="76" x2="146" y2="54"/></g>`;
    case 'sparkles':
      return `<polygon points="128,46 148,108 206,128 148,148 128,210 108,148 50,128 108,108" fill="#ffffff"/><circle cx="188" cy="66" r="12" fill="${pal.c3}"/><circle cx="66" cy="184" r="10" fill="${pal.c3}"/>`;
    case 'film':
      return `<rect x="50" y="68" width="156" height="120" rx="18" fill="none" stroke="#ffffff" stroke-width="8"/><rect x="50" y="68" width="156" height="30" rx="8" fill="#ffffff"/><polygon points="114,114 156,138 114,162" fill="${pal.c3}"/>`;
    case 'quill':
      return `<polygon points="188,56 146,72 80,144 68,198 116,176 174,104" fill="#ffffff"/><line x1="72" y1="194" x2="168" y2="78" stroke="${pal.c1}" stroke-width="6" stroke-linecap="round"/>`;
    case 'book':
    default:
      return `<rect x="48" y="72" width="74" height="112" rx="14" fill="#ffffff"/><rect x="134" y="72" width="74" height="112" rx="14" fill="#ffffff"/><g stroke="${pal.c1}" stroke-width="6" stroke-linecap="round"><line x1="64" y1="102" x2="106" y2="102"/><line x1="64" y1="126" x2="106" y2="126"/><line x1="64" y1="150" x2="96" y2="150"/><line x1="150" y1="102" x2="192" y2="102"/><line x1="150" y1="126" x2="192" y2="126"/><line x1="150" y1="150" x2="182" y2="150"/></g>`;
  }
}

function wrapAvatarSvg(pal, body, ring, square = false) {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 256 256" width="256" height="256">
    <defs>
      <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="${pal.c1}"/><stop offset="100%" stop-color="${pal.c2}"/></linearGradient>
      <linearGradient id="rgGold" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#FDE68A"/><stop offset="100%" stop-color="#D97706"/></linearGradient>
      <linearGradient id="rgNeon" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#38BDF8"/><stop offset="100%" stop-color="#C084FC"/></linearGradient>
      <linearGradient id="rgPrism" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#F472B6"/><stop offset="100%" stop-color="#34D399"/></linearGradient>
    </defs>
    <rect width="256" height="256" fill="url(#bg)"/>
    <circle cx="222" cy="42" r="84" fill="rgba(255,255,255,0.14)"/>
    <circle cx="34" cy="252" r="90" fill="rgba(0,0,0,0.14)"/>
    <circle cx="128" cy="128" r="106" fill="${pal.c3}" opacity="0.16"/>
    ${body}
    ${ringSvg(ring, square)}
  </svg>`;
}

export function buildAvatarSvgDataUrl(spec = {}, name = '') {
  const pal = paletteById(spec.bg || 'amber');
  const style = spec.style || 'reader';
  const accessory = spec.accessory || 'none';
  const ring = spec.ring || 'gold';
  const initials = deriveInitials(spec.initials || name, 'AR');
  const svg = wrapAvatarSvg(pal, personBodySvg(style, accessory, pal, initials), ring, false);
  return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
}

export function buildClubSvgDataUrl(bgId = 'indigo', iconId = 'book', ringId = 'gold', name = 'Club') {
  const pal = paletteById(bgId);
  const svg = wrapAvatarSvg(pal, clubEmblemSvg(iconId, pal), ringId, true);
  return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
}

export function renderSvgToPngDataUrl(svgDataUrl, size = 256) {
  return new Promise((resolve) => {
    try {
      const img = new Image();
      img.onload = () => {
        const canvas = document.createElement('canvas');
        canvas.width = size;
        canvas.height = size;
        const ctx = canvas.getContext('2d');
        ctx.drawImage(img, 0, 0, size, size);
        resolve(canvas.toDataURL('image/png'));
      };
      img.onerror = () => resolve('');
      img.src = svgDataUrl;
    } catch {
      resolve('');
    }
  });
}

async function cropImageFileToDataUrl(file, size = 256) {
  const bitmap = await createImageBitmap(file);
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = size;
  const edge = Math.min(bitmap.width, bitmap.height);
  canvas.getContext('2d').drawImage(bitmap, (bitmap.width - edge) / 2, (bitmap.height - edge) / 2, edge, edge, 0, 0, size, size);
  bitmap.close();
  return canvas.toDataURL('image/jpeg', 0.86);
}

let lastSyncedAvatarKey = '';
export async function syncMyAvatarToServer(profile, force = false) {
  if (!profile) return null;
  const spec = profile.avatarSpec || null;
  const photo = profile.photo || '';
  if (!spec && !photo) return null;
  const sig = `${photo.slice(0, 48)}|${photo.length}|${JSON.stringify(spec || {})}`;
  if (!force && sig === lastSyncedAvatarKey) return null;
  lastSyncedAvatarKey = sig;
  try {
    let photoData = '';
    if (photo.startsWith('data:image/png') || photo.startsWith('data:image/jpeg')) {
      photoData = photo;
    } else if (photo.startsWith('data:image/svg+xml')) {
      photoData = await renderSvgToPngDataUrl(photo, 256);
    }
    const form = {
      mode: photoData && !spec ? 'photo' : 'studio',
      bg: spec?.bg || 'amber',
      style: spec?.style || 'reader',
      accessory: spec?.accessory || 'none',
      ring: spec?.ring || 'gold',
      initials: deriveInitials(spec?.initials || profile.name, 'AR'),
    };
    if (photoData) form.photoData = photoData;
    return await request('profile/avatar', { form });
  } catch {
    return null;
  }
}

export function openAvatarStudio({ initialSpec = null, initialPhoto = '', name = '', onSave }) {
  let tab = initialPhoto && !initialSpec ? 'photo' : 'studio';
  let spec = {
    bg: initialSpec?.bg || 'amber',
    style: initialSpec?.style || 'reader',
    accessory: initialSpec?.accessory || 'glasses',
    ring: initialSpec?.ring || 'gold',
    initials: deriveInitials(initialSpec?.initials || name, 'AR'),
  };
  let uploadedPhoto = initialPhoto && !initialPhoto.startsWith('data:image/svg+xml') ? initialPhoto : '';

  openModal({
    title: 'Customize Avatar',
    bodyHtml: `
      <div class="av-studio">
        <div class="av-studio-stage">
          <div class="av-preview-wrap">
            <img id="av-preview-img" class="av-preview-circle" alt="Avatar preview" />
          </div>
          <div class="av-stage-actions">
            <div class="av-mode-tabs" role="group" aria-label="Avatar mode">
              <button type="button" class="chip ${tab === 'studio' ? 'active' : ''}" data-av-tab="studio">✨ Studio Builder</button>
              <button type="button" class="chip ${tab === 'photo' ? 'active' : ''}" data-av-tab="photo">📷 Upload Photo</button>
            </div>
            <button type="button" class="btn btn-secondary btn-sm" id="av-randomize">🎲 Randomize</button>
          </div>
        </div>

        <div id="av-studio-panel" ${tab === 'studio' ? '' : 'hidden'}>
          <div class="av-group">
            <div class="av-group-label">Style &amp; Character</div>
            <div class="av-style-grid">
              ${PERSON_STYLES.map((st) => `
                <button type="button" class="av-style-tile ${spec.style === st.id ? 'active' : ''}" data-av-style="${st.id}">
                  <img src="${buildAvatarSvgDataUrl({ ...spec, style: st.id, ring: 'none', accessory: 'none' }, name)}" alt="" />
                  <span>${esc(st.label)}</span>
                </button>
              `).join('')}
            </div>
          </div>

          <div class="av-group">
            <div class="av-group-label">Backdrop Palette</div>
            <div class="av-swatch-row">
              ${AVATAR_PALETTES.map((p) => `
                <button type="button" class="av-swatch ${spec.bg === p.id ? 'active' : ''}" data-av-bg="${p.id}" title="${esc(p.label)}" aria-label="${esc(p.label)}" style="background:linear-gradient(135deg,${p.c1},${p.c2})"></button>
              `).join('')}
            </div>
          </div>

          <div class="av-group">
            <div class="av-group-label">Accessory</div>
            <div class="av-pill-row">
              ${ACCESSORIES.map((a) => `
                <button type="button" class="chip ${spec.accessory === a.id ? 'active' : ''}" data-av-acc="${a.id}">${esc(a.label)}</button>
              `).join('')}
            </div>
          </div>

          <div class="av-group">
            <div class="av-group-label">Frame Ring</div>
            <div class="av-pill-row">
              ${AVATAR_RINGS.map((r) => `
                <button type="button" class="chip ${spec.ring === r.id ? 'active' : ''}" data-av-ring="${r.id}">${esc(r.label)}</button>
              `).join('')}
            </div>
          </div>
        </div>

        <div id="av-photo-panel" ${tab === 'photo' ? '' : 'hidden'}>
          <p class="muted-note" style="margin:0 0 10px">Upload a square photo from your device — it automatically syncs to your Profile &amp; Community posts.</p>
          <div style="display:flex;gap:8px;flex-wrap:wrap">
            <button type="button" class="btn btn-primary btn-sm" id="av-upload-btn">Choose Image…</button>
            <button type="button" class="btn btn-secondary btn-sm" id="av-clear-photo" ${uploadedPhoto ? '' : 'hidden'}>Remove Photo</button>
          </div>
          <input type="file" id="av-file-input" accept="image/*" hidden />
        </div>

        <div class="av-footer">
          <button type="button" class="btn btn-secondary btn-sm" id="av-cancel">Cancel</button>
          <button type="button" class="btn btn-primary" id="av-save">Save Avatar</button>
        </div>
      </div>
    `,
    onMount(slot, close) {
      const preview = slot.querySelector('#av-preview-img');
      const studioPanel = slot.querySelector('#av-studio-panel');
      const photoPanel = slot.querySelector('#av-photo-panel');
      const fileInput = slot.querySelector('#av-file-input');
      const clearBtn = slot.querySelector('#av-clear-photo');

      function updatePreview() {
        if (tab === 'photo' && uploadedPhoto) {
          preview.src = uploadedPhoto;
        } else {
          preview.src = buildAvatarSvgDataUrl(spec, name);
        }
        slot.querySelectorAll('[data-av-tab]').forEach((b) => b.classList.toggle('active', b.dataset.avTab === tab));
        studioPanel.hidden = tab !== 'studio';
        photoPanel.hidden = tab !== 'photo';
        clearBtn.hidden = !uploadedPhoto;
        slot.querySelectorAll('[data-av-style]').forEach((b) => b.classList.toggle('active', b.dataset.avStyle === spec.style));
        slot.querySelectorAll('[data-av-bg]').forEach((b) => b.classList.toggle('active', b.dataset.avBg === spec.bg));
        slot.querySelectorAll('[data-av-acc]').forEach((b) => b.classList.toggle('active', b.dataset.avAcc === spec.accessory));
        slot.querySelectorAll('[data-av-ring]').forEach((b) => b.classList.toggle('active', b.dataset.avRing === spec.ring));
      }
      updatePreview();

      slot.querySelectorAll('[data-av-tab]').forEach((b) => {
        b.onclick = () => { tab = b.dataset.avTab; updatePreview(); };
      });
      slot.querySelectorAll('[data-av-style]').forEach((b) => {
        b.onclick = () => { spec.style = b.dataset.avStyle; tab = 'studio'; updatePreview(); };
      });
      slot.querySelectorAll('[data-av-bg]').forEach((b) => {
        b.onclick = () => {
          spec.bg = b.dataset.avBg;
          tab = 'studio';
          // Refresh mini style tiles with chosen backdrop
          slot.querySelectorAll('[data-av-style]').forEach((tile) => {
            tile.querySelector('img').src = buildAvatarSvgDataUrl({ ...spec, style: tile.dataset.avStyle, ring: 'none', accessory: 'none' }, name);
          });
          updatePreview();
        };
      });
      slot.querySelectorAll('[data-av-acc]').forEach((b) => {
        b.onclick = () => { spec.accessory = b.dataset.avAcc; tab = 'studio'; updatePreview(); };
      });
      slot.querySelectorAll('[data-av-ring]').forEach((b) => {
        b.onclick = () => { spec.ring = b.dataset.avRing; tab = 'studio'; updatePreview(); };
      });
      slot.querySelector('#av-randomize').onclick = () => {
        tab = 'studio';
        spec.bg = AVATAR_PALETTES[Math.floor(Math.random() * AVATAR_PALETTES.length)].id;
        spec.style = PERSON_STYLES[Math.floor(Math.random() * PERSON_STYLES.length)].id;
        spec.accessory = ACCESSORIES[Math.floor(Math.random() * ACCESSORIES.length)].id;
        spec.ring = AVATAR_RINGS[Math.floor(Math.random() * AVATAR_RINGS.length)].id;
        slot.querySelectorAll('[data-av-style]').forEach((tile) => {
          tile.querySelector('img').src = buildAvatarSvgDataUrl({ ...spec, style: tile.dataset.avStyle, ring: 'none', accessory: 'none' }, name);
        });
        updatePreview();
      };
      slot.querySelector('#av-upload-btn').onclick = () => fileInput.click();
      clearBtn.onclick = () => { uploadedPhoto = ''; updatePreview(); };
      fileInput.onchange = async () => {
        const f = fileInput.files?.[0];
        if (!f) return;
        try {
          uploadedPhoto = await cropImageFileToDataUrl(f, 256);
          tab = 'photo';
          updatePreview();
        } catch {
          toast('Could not read that image file.');
        }
      };
      slot.querySelector('#av-cancel').onclick = close;
      slot.querySelector('#av-save').onclick = async () => {
        const saveBtn = slot.querySelector('#av-save');
        saveBtn.disabled = true;
        saveBtn.textContent = 'Saving…';
        try {
          let finalPhoto;
          let finalSpec;
          let pngForServer = '';
          if (tab === 'photo' && uploadedPhoto) {
            finalPhoto = uploadedPhoto;
            finalSpec = null;
            pngForServer = uploadedPhoto;
          } else {
            const svgUrl = buildAvatarSvgDataUrl(spec, name);
            pngForServer = await renderSvgToPngDataUrl(svgUrl, 256);
            finalPhoto = pngForServer || svgUrl;
            finalSpec = { ...spec };
          }
          await onSave({ photo: finalPhoto, avatarSpec: finalSpec, pngForServer });
          close();
        } finally {
          if (saveBtn.isConnected) {
            saveBtn.disabled = false;
            saveBtn.textContent = 'Save Avatar';
          }
        }
      };
    },
  });
}

export function openClubPicStudio({ club, onSave }) {
  let bg = club.avatarBg || 'indigo';
  let icon = club.avatarIcon || 'book';
  let ring = 'gold';
  let uploadedPhoto = '';

  openModal({
    title: `Club Picture · c/${club.name || 'Club'}`,
    bodyHtml: `
      <div class="av-studio">
        <div class="av-studio-stage">
          <div class="av-preview-wrap">
            <img id="cav-preview" class="av-preview-square" alt="Club picture preview" />
          </div>
          <div class="av-stage-actions">
            <button type="button" class="btn btn-secondary btn-sm" id="cav-upload-btn">📷 Upload Club Photo</button>
            <button type="button" class="btn btn-secondary btn-sm" id="cav-clear-photo" hidden>Use Emblem</button>
            <input type="file" id="cav-file-input" accept="image/*" hidden />
          </div>
        </div>

        <div class="av-group">
          <div class="av-group-label">Club Emblem</div>
          <div class="av-style-grid">
            ${CLUB_ICONS.map((ic) => `
              <button type="button" class="av-style-tile club-tile ${icon === ic.id ? 'active' : ''}" data-cav-icon="${ic.id}">
                <img src="${buildClubSvgDataUrl(bg, ic.id, 'none', club.name)}" alt="" />
                <span>${esc(ic.label)}</span>
              </button>
            `).join('')}
          </div>
        </div>

        <div class="av-group">
          <div class="av-group-label">Cover Color</div>
          <div class="av-swatch-row">
            ${AVATAR_PALETTES.map((p) => `
              <button type="button" class="av-swatch ${bg === p.id ? 'active' : ''}" data-cav-bg="${p.id}" title="${esc(p.label)}" aria-label="${esc(p.label)}" style="background:linear-gradient(135deg,${p.c1},${p.c2})"></button>
            `).join('')}
          </div>
        </div>

        <div class="av-footer">
          <button type="button" class="btn btn-secondary btn-sm" id="cav-cancel">Cancel</button>
          <button type="button" class="btn btn-primary" id="cav-save">Save Club Pic</button>
        </div>
      </div>
    `,
    onMount(slot, close) {
      const preview = slot.querySelector('#cav-preview');
      const fileInput = slot.querySelector('#cav-file-input');
      const clearBtn = slot.querySelector('#cav-clear-photo');

      function update() {
        preview.src = uploadedPhoto || buildClubSvgDataUrl(bg, icon, ring, club.name);
        clearBtn.hidden = !uploadedPhoto;
        slot.querySelectorAll('[data-cav-icon]').forEach((b) => b.classList.toggle('active', !uploadedPhoto && b.dataset.cavIcon === icon));
        slot.querySelectorAll('[data-cav-bg]').forEach((b) => b.classList.toggle('active', !uploadedPhoto && b.dataset.cavBg === bg));
      }
      update();

      slot.querySelectorAll('[data-cav-icon]').forEach((b) => {
        b.onclick = () => { icon = b.dataset.cavIcon; uploadedPhoto = ''; update(); };
      });
      slot.querySelectorAll('[data-cav-bg]').forEach((b) => {
        b.onclick = () => {
          bg = b.dataset.cavBg;
          uploadedPhoto = '';
          slot.querySelectorAll('[data-cav-icon]').forEach((tile) => {
            tile.querySelector('img').src = buildClubSvgDataUrl(bg, tile.dataset.cavIcon, 'none', club.name);
          });
          update();
        };
      });
      slot.querySelector('#cav-upload-btn').onclick = () => fileInput.click();
      clearBtn.onclick = () => { uploadedPhoto = ''; update(); };
      fileInput.onchange = async () => {
        const f = fileInput.files?.[0];
        if (!f) return;
        try {
          uploadedPhoto = await cropImageFileToDataUrl(f, 256);
          update();
        } catch {
          toast('Could not open that image.');
        }
      };
      slot.querySelector('#cav-cancel').onclick = close;
      slot.querySelector('#cav-save').onclick = async () => {
        const btn = slot.querySelector('#cav-save');
        btn.disabled = true;
        btn.textContent = 'Saving…';
        try {
          const form = { clubId: String(club.id), mode: uploadedPhoto ? 'photo' : 'studio', bg, icon, ring };
          if (uploadedPhoto) form.photoData = uploadedPhoto;
          const res = await request('clubs/avatar', { form });
          toast(`Updated picture for c/${club.name}!`);
          close();
          if (onSave) onSave(res.club);
        } catch (err) {
          toast(err.message || 'Could not save club picture.');
          if (btn.isConnected) { btn.disabled = false; btn.textContent = 'Save Club Pic'; }
        }
      };
    },
  });
}
