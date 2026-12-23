// High-Craft 9:16 Shareable Quote Card Studio (Instagram Stories / WhatsApp Status / X).
// Turns any Sticky Note, Daily Spark, or book highlight into an exportable 1080×1920 PNG card.
import { closeModal, esc, toast } from '../config.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { shareToCommunityModal } from '../views/activityView.js?v=23';

let pendingQuoteDraft = {
  quote: 'Five unhurried minutes with one thoughtful essay beats an hour of mindless scrolling.',
  source: 'Inkframe Daily Reading',
  kind: 'Quote Card',
};

const CARD_THEMES = [
  {
    id: 'obsidian',
    label: 'Midnight Obsidian',
    bg1: '#0D1017',
    bg2: '#1C2230',
    accent: '#F59E0B',
    ink: '#F8F4EB',
    muted: '#B8B1A6',
    border: 'rgba(245, 158, 11, 0.35)',
  },
  {
    id: 'paper',
    label: 'Editorial Paper',
    bg1: '#FBF7EE',
    bg2: '#F1E8D6',
    accent: '#B45309',
    ink: '#1F1B16',
    muted: '#665D52',
    border: 'rgba(180, 83, 9, 0.28)',
  },
  {
    id: 'kyoto',
    label: 'Kyoto Gold',
    bg1: '#16120F',
    bg2: '#2A2117',
    accent: '#D4AF37',
    ink: '#FBF5E6',
    muted: '#C8B99B',
    border: 'rgba(212, 175, 55, 0.42)',
  },
  {
    id: 'sage',
    label: 'Botanical Sage',
    bg1: '#101F18',
    bg2: '#1C3529',
    accent: '#6EE7B7',
    ink: '#F2FAF6',
    muted: '#A7C7B8',
    border: 'rgba(110, 231, 183, 0.32)',
  },
  {
    id: 'cinema',
    label: 'Sunset Cinema',
    bg1: '#23111E',
    bg2: '#5B2333',
    accent: '#FDBA74',
    ink: '#FFF7ED',
    muted: '#E5C3B6',
    border: 'rgba(253, 186, 116, 0.35)',
  },
];

function wrapTextLines(ctx, text, maxWidth) {
  const paragraphs = String(text || '').split(/\n+/);
  const lines = [];
  for (const para of paragraphs) {
    const words = para.trim().split(/\s+/).filter(Boolean);
    if (!words.length) continue;
    let cur = '';
    for (const w of words) {
      const test = cur ? `${cur} ${w}` : w;
      if (ctx.measureText(test).width > maxWidth && cur) {
        lines.push(cur);
        cur = w;
      } else {
        cur = test;
      }
    }
    if (cur) lines.push(cur);
    lines.push('');
  }
  while (lines.length && lines[lines.length - 1] === '') lines.pop();
  return lines.slice(0, 14);
}

function drawQuoteCard(canvas, { quote, source, kind, theme }) {
  const W = 1080;
  const H = 1920;
  canvas.width = W;
  canvas.height = H;
  const ctx = canvas.getContext('2d');

  // Rich vertical gradient backdrop
  const grad = ctx.createLinearGradient(0, 0, W * 0.4, H);
  grad.addColorStop(0, theme.bg1);
  grad.addColorStop(1, theme.bg2);
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, W, H);

  // Subtle decorative glow orbs
  ctx.save();
  const glow = ctx.createRadialGradient(W * 0.82, H * 0.16, 20, W * 0.82, H * 0.16, 420);
  glow.addColorStop(0, theme.border);
  glow.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = glow;
  ctx.fillRect(0, 0, W, H);
  ctx.restore();

  // Editorial inner frame
  ctx.strokeStyle = theme.border;
  ctx.lineWidth = 3;
  ctx.strokeRect(72, 92, W - 144, H - 184);

  // Top eyebrow badge
  ctx.fillStyle = theme.accent;
  ctx.font = '700 28px system-ui, -apple-system, sans-serif';
  ctx.fillText((kind || 'READING HIGHLIGHT').toUpperCase(), 132, 210);

  // Giant decorative open quote
  ctx.fillStyle = theme.accent;
  ctx.globalAlpha = 0.35;
  ctx.font = '700 220px Georgia, serif';
  ctx.fillText('“', 112, 460);
  ctx.globalAlpha = 1;

  // Main Quote Typography (auto-sized for short vs long quotes)
  const cleanQuote = String(quote || 'Every quiet page changes how you see the world.').trim();
  const fontSize = cleanQuote.length > 210 ? 48 : cleanQuote.length > 120 ? 58 : 68;
  const lineHeight = Math.round(fontSize * 1.38);
  ctx.fillStyle = theme.ink;
  ctx.font = `600 ${fontSize}px Georgia, "Times New Roman", serif`;

  const lines = wrapTextLines(ctx, cleanQuote, W - 264);
  const blockH = lines.length * lineHeight;
  let y = Math.max(520, Math.round((H - blockH) / 2) - 40);
  for (const line of lines) {
    if (line) ctx.fillText(line, 132, y);
    y += lineHeight;
  }

  // Accent divider rule
  const ruleY = Math.min(H - 390, y + 48);
  ctx.fillStyle = theme.accent;
  ctx.fillRect(132, ruleY, 120, 6);

  // Source / Attribution
  ctx.fillStyle = theme.muted;
  ctx.font = '600 34px system-ui, -apple-system, sans-serif';
  const cleanSource = String(source || 'Saved in Inkframe').trim();
  ctx.fillText(`— ${cleanSource.slice(0, 52)}`, 132, ruleY + 68);

  // Footer brand signature (subtle viral organic growth watermark!)
  ctx.fillStyle = theme.border;
  ctx.fillRect(132, H - 230, W - 264, 2);

  ctx.fillStyle = theme.ink;
  ctx.font = '800 38px system-ui, -apple-system, sans-serif';
  ctx.fillText('Inkframe', 132, H - 162);

  ctx.fillStyle = theme.muted;
  ctx.font = '500 26px system-ui, -apple-system, sans-serif';
  ctx.fillText('Calm Library · Daily Reading · Indie Creators', 320, H - 164);
}

export function openQuoteCardStudio({ quote = '', source = '', kind = 'Quote Card' } = {}) {
  pendingQuoteDraft = {
    quote: quote || 'Five unhurried minutes with one thoughtful essay beats an hour of mindless scrolling.',
    source: source || 'Inkframe Daily Reading',
    kind: kind || 'Quote Card',
  };
  closeModal();
  if (window.location.hash.split('?')[0] === '#/quote-card') {
    window.dispatchEvent(new HashChangeEvent('hashchange'));
  } else {
    window.location.hash = '#/quote-card';
  }
}

export function renderQuoteCardView(root) {
  let activeTheme = CARD_THEMES[0];
  let draftQuote = pendingQuoteDraft.quote;
  let draftSource = pendingQuoteDraft.source;
  const kind = pendingQuoteDraft.kind || 'Quote Card';

  root.innerHTML = `
    <div class="qc-studio detail-page">
      <div class="qc-preview-wrap">
        <canvas id="qc-canvas" class="qc-canvas" aria-label="Quote card preview"></canvas>
      </div>
      <div class="chips-row wrap-chips" style="margin:10px 0">
        ${CARD_THEMES.map((t) => `
          <button type="button" class="chip ${t.id === activeTheme.id ? 'active' : ''}" data-qc-theme="${t.id}">
            <span style="display:inline-block;width:10px;height:10px;border-radius:50%;background:${t.accent};margin-right:5px;vertical-align:middle"></span>${esc(t.label)}
          </button>
        `).join('')}
      </div>
      <div class="cm-form" style="margin:0">
        <label>Quote<textarea id="qc-quote" rows="3" maxlength="320">${esc(draftQuote)}</textarea></label>
        <label>Author / Source<input id="qc-source" maxlength="70" value="${esc(draftSource)}" /></label>
      </div>
      <div style="display:flex;flex-wrap:wrap;gap:8px;justify-content:flex-end;margin-top:12px">
        <button type="button" class="btn btn-secondary btn-sm" id="qc-share-cm">📣 Post to Community</button>
        <button type="button" class="btn btn-primary btn-sm" id="qc-download">⬇ Download 9:16 PNG</button>
      </div>
    </div>
  `;

  const canvas = root.querySelector('#qc-canvas');
  const quoteEl = root.querySelector('#qc-quote');
  const sourceEl = root.querySelector('#qc-source');

  function redraw() {
    draftQuote = quoteEl.value;
    draftSource = sourceEl.value;
    drawQuoteCard(canvas, { quote: draftQuote, source: draftSource, kind, theme: activeTheme });
  }

  redraw();
  quoteEl.addEventListener('input', redraw);
  sourceEl.addEventListener('input', redraw);

  root.querySelectorAll('[data-qc-theme]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const id = btn.getAttribute('data-qc-theme');
      activeTheme = CARD_THEMES.find((t) => t.id === id) || CARD_THEMES[0];
      root.querySelectorAll('[data-qc-theme]').forEach((b) => b.classList.toggle('active', b === btn));
      redraw();
    });
  });

  root.querySelector('#qc-download')?.addEventListener('click', () => {
    redraw();
    const a = document.createElement('a');
    a.href = canvas.toDataURL('image/png');
    a.download = `inkframe-quote-${Date.now()}.png`;
    a.click();
    recordRewardEvent('quote_card', { xpOverride: 15 });
    toast('Downloaded 9:16 PNG Quote Card!');
  });

  root.querySelector('#qc-share-cm')?.addEventListener('click', () => {
    redraw();
    shareToCommunityModal({
      defaultTitle: `Quote Card · ${draftSource || 'Reading Highlight'}`,
      defaultText: `“${draftQuote.trim()}”\n\n— ${draftSource.trim() || 'Inkframe Reader'}`,
      flair: 'Quote Card',
    });
  });
}
