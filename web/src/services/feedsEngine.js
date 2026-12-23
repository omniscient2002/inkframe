// Exact 1:1 Web port of Android's DailyReadingEngine.kt, FeedReaderEngine.kt, FeedStore, and WebArticleImporter.kt.
// Zero fabricated articles or summaries: every card comes verbatim from live publisher RSS/Atom feeds.
import { CATALOGS } from '../../data/catalogs.js';
import { getApiBaseUrl } from '../config.js';
import { autoSyncImportedFileIfEnabled } from './ereaderSync.js?v=26';
import { registerLocalFile } from '../state.js?v=26';

export const DEFAULT_DAILY_TARGET = 14;
export const MIN_DAILY_TARGET = 10;
export const MAX_DAILY_TARGET = 15;
export const AUTO_REFRESH_STALE_MS = 30 * 60_000;
const MAX_ARTICLES_PER_FEED = 80;
const FULL_TEXT_WORD_THRESHOLD = 320;

export const PILLARS = [
  { id: 'science', label: 'Science' },
  { id: 'ideas', label: 'Ideas' },
  { id: 'technology', label: 'Technology' },
  { id: 'world', label: 'World' },
];

export const ALL_PILLARS = [...PILLARS, { id: 'custom', label: 'Custom' }];

export function pillarLabel(id) {
  const clean = String(id || '').trim().toLowerCase();
  return ALL_PILLARS.find((p) => p.id === clean || p.label.toLowerCase() === clean)?.label || 'Custom';
}

export function normalizePillarId(id) {
  const clean = String(id || '').trim().toLowerCase();
  return ALL_PILLARS.find((p) => p.id === clean || p.label.toLowerCase() === clean)?.id || 'custom';
}

export function policyBadgeLabel(policy) {
  return policy === 'open_full_text' ? 'Full article' : 'Summary';
}

const RESTRICTED_FULL_TEXT_HOSTS = new Set([
  'economist.com', 'wired.com', 'technologyreview.com', 'nautil.us',
  'sciencedaily.com', 'bbc.co.uk', 'bbc.com', 'theguardian.com',
  'spectrum.ieee.org', 'nature.com', 'newscientist.com', 'arstechnica.com',
  'nytimes.com', 'wsj.com', 'ft.com', 'bloomberg.com',
  'theatlantic.com', 'newyorker.com',
]);

const PROMO_SIGNALS = [
  'this article is brought to you by', 'sponsored content', 'promo code',
  'coupon code', 'best deals', 'black friday deals', 'cyber monday deals',
  'shopping guide', 'buying guide:',
];

const STOP_WORDS = new Set([
  'about', 'after', 'again', 'against', 'almost', 'already', 'also', 'among', 'another',
  'around', 'because', 'before', 'being', 'between', 'could', 'during', 'every', 'first',
  'from', 'have', 'here', 'into', 'just', 'like', 'make', 'more', 'most', 'much', 'must',
  'never', 'only', 'other', 'over', 'said', 'says', 'should', 'since', 'some', 'still',
  'such', 'than', 'that', 'their', 'them', 'then', 'there', 'these', 'they', 'this',
  'those', 'through', 'today', 'under', 'very', 'what', 'when', 'where', 'which', 'while',
  'will', 'with', 'within', 'without', 'world', 'would', 'year', 'years', 'your',
]);

const TRACKING_PARAMS = new Set([
  'fbclid', 'gclid', 'mc_cid', 'mc_eid', 'ref', 'source', 'rss', 'cmpid', 'ocid',
]);

export const ALL_PRESETS = (CATALOGS.feeds || []).map((f) => ({
  title: f.title,
  feedUrl: f.feedUrl,
  siteUrl: f.siteUrl || '',
  pillar: normalizePillarId(f.pillar),
  contentPolicy: f.contentPolicy === 'open_full_text' ? 'open_full_text' : 'publisher_excerpt',
  licenseNote: f.licenseNote || '',
  qualityWeight: Number(f.qualityWeight) || 1.0,
  typicalReadMinutes: Number(f.typicalReadMinutes) || 5,
  preloadedByDefault: Boolean(f.preloadedByDefault),
}));

export const PRELOADED_PRESETS = ALL_PRESETS.filter((p) => p.preloadedByDefault);
export const OPTIONAL_PRESETS = ALL_PRESETS.filter((p) => !p.preloadedByDefault);

export function hostOf(rawUrl) {
  try {
    return new URL(String(rawUrl || '').trim()).hostname.toLowerCase().replace(/^www\./, '');
  } catch {
    return '';
  }
}

export function canonicalUrl(raw) {
  const trimmed = String(raw || '').trim();
  if (!trimmed) return '';
  try {
    const uri = new URL(trimmed);
    const host = uri.hostname.toLowerCase().replace(/^www\./, '');
    const path = uri.pathname.replace(/\/+$/, '') || '/';
    const kept = [];
    for (const [k, v] of uri.searchParams.entries()) {
      const kl = k.toLowerCase();
      if (!kl || kl.startsWith('utm_') || kl.startsWith('at_') || TRACKING_PARAMS.has(kl)) continue;
      kept.push(`${k}=${v}`);
    }
    kept.sort();
    return kept.length ? `${host}${path}?${kept.join('&')}` : `${host}${path}`;
  } catch {
    return trimmed.split('#')[0].replace(/\/+$/, '').toLowerCase();
  }
}

export function normalizeFeedUrl(raw) {
  let t = String(raw || '').trim();
  if (/^feed:\/\//i.test(t)) t = 'https://' + t.slice(7);
  else if (!t.includes('://') && t.includes('.')) t = 'https://' + t;
  let parsed;
  try { parsed = new URL(t); } catch { throw new Error('Enter a valid HTTP or HTTPS RSS/Atom feed link.'); }
  if (!['https:', 'http:'].includes(parsed.protocol) || !parsed.hostname) {
    throw new Error('Enter a valid HTTP or HTTPS RSS/Atom feed link.');
  }
  return parsed.href;
}

export function presetForUrl(feedUrl) {
  const norm = canonicalUrl(feedUrl);
  const byUrl = ALL_PRESETS.find((p) => canonicalUrl(p.feedUrl) === norm);
  if (byUrl) return byUrl;
  const h = hostOf(feedUrl);
  if (!h) return null;
  return ALL_PRESETS.find((p) => hostOf(p.feedUrl) === h) || null;
}

export function inferPillar(feedUrl, title = '') {
  const preset = presetForUrl(feedUrl);
  if (preset) return preset.pillar;
  const hay = `${feedUrl} ${title}`.toLowerCase();
  if (/science|quanta|nature|biology|physics|nasa|space/.test(hay)) return 'science';
  if (/aeon|psyche|philosophy|conversation|essay|ideas|culture/.test(hay)) return 'ideas';
  if (/tech|wired|ieee|restofworld|ars|verge|linux|ai|cloud|mozilla/.test(hay)) return 'technology';
  if (/bbc|economist|guardian|world|news|propublica|npr|hindu|scroll|dw|france24/.test(hay)) return 'world';
  return 'custom';
}

export function policyForUrl(feedUrl) {
  return presetForUrl(feedUrl)?.contentPolicy || 'publisher_excerpt';
}

export function licenseNoteFor(feedUrl, siteUrl = '') {
  const preset = presetForUrl(feedUrl);
  if (preset?.licenseNote) return preset.licenseNote;
  const host = hostOf(siteUrl || feedUrl);
  return host
    ? `Original publisher: ${host} · Respects publisher copyright & RSS terms`
    : 'Respects publisher copyright & RSS terms';
}

export function isFullTextFetchPermitted(articleUrl, sourcePolicy, httpCacheControl = '', htmlSnippet = '') {
  if (sourcePolicy !== 'open_full_text') return false;
  const host = hostOf(articleUrl);
  if (!host) return false;
  for (const blocked of RESTRICTED_FULL_TEXT_HOSTS) {
    if (host === blocked || host.endsWith(`.${blocked}`)) return false;
  }
  const cc = String(httpCacheControl || '').toLowerCase();
  if (cc.includes('no-store') || cc.includes('private')) return false;
  const hl = String(htmlSnippet || '').toLowerCase();
  if (
    hl.includes('noarchive')
    || hl.includes('"isaccessibleforfree":false')
    || hl.includes('"isaccessibleforfree": false')
    || hl.includes('content="paywall"')
  ) {
    return false;
  }
  return true;
}

// === DEDUPLICATION & DAILY RANKING (exact mirror of DailyReadingEngine.kt) ===

function normalizedHeadline(title) {
  return String(title || '')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function headlineTokens(title) {
  const set = new Set();
  for (const tok of normalizedHeadline(title).split(' ')) {
    if (tok.length >= 4 && !STOP_WORDS.has(tok)) set.add(tok);
  }
  return set;
}

function jaccardSimilarity(a, b) {
  if (!a.size || !b.size) return 0;
  let inter = 0;
  for (const t of a) if (b.has(t)) inter++;
  if (!inter) return 0;
  return inter / (a.size + b.size - inter);
}

export function isPromotionalOrDeal(article) {
  const hay = `${article.title || ''} ${article.excerpt || ''}`.toLowerCase();
  return PROMO_SIGNALS.some((s) => hay.includes(s));
}

export function deduplicateArticles(articles) {
  if (!articles || articles.length <= 1) return articles ? [...articles] : [];
  const prioritized = [...articles].sort((a, b) => {
    const score = (x) => {
      const w = presetForUrl(x.feedUrl)?.qualityWeight || 1.0;
      return (x.isFullText ? 30 : 0)
        + (x.thumbnailUrl ? 8 : 0)
        + (Math.min((x.excerpt || '').length, 240) / 20)
        + (w * 15);
    };
    return score(b) - score(a);
  });

  const kept = [];
  const keptUrls = new Set();
  const keptHeadlines = new Set();
  const keptTokens = [];

  for (const art of prioritized) {
    const cUrl = canonicalUrl(art.link);
    if (cUrl && keptUrls.has(cUrl)) continue;
    const normTitle = normalizedHeadline(art.title);
    if (normTitle.length >= 12 && keptHeadlines.has(normTitle)) continue;

    const tokens = headlineTokens(art.title);
    let nearDup = false;
    if (tokens.size >= 3) {
      for (const [otherTokens, otherEpoch] of keptTokens) {
        const sim = jaccardSimilarity(tokens, otherTokens);
        const within72h = !art.pubEpochMs || !otherEpoch || Math.abs(art.pubEpochMs - otherEpoch) <= 72 * 3_600_000;
        if ((within72h && sim >= 0.58) || sim >= 0.72) {
          nearDup = true;
          break;
        }
      }
    }
    if (nearDup) continue;

    kept.push(art);
    if (cUrl) keptUrls.add(cUrl);
    if (normTitle.length >= 12) keptHeadlines.add(normTitle);
    if (tokens.size >= 3) keptTokens.push([tokens, art.pubEpochMs || 0]);
  }
  return kept;
}

export function scoreArticle(article, alreadyRead, nowMs = Date.now()) {
  const preset = presetForUrl(article.feedUrl);
  const quality = preset?.qualityWeight || 1.0;
  let ageHours = 36.0;
  if (article.pubEpochMs > 0 && article.pubEpochMs <= nowMs) {
    ageHours = Math.max(0, (nowMs - article.pubEpochMs) / 3_600_000);
  } else if (article.pubEpochMs > nowMs) {
    ageHours = 0;
  }
  const recencyScore = 45.0 * Math.exp(-ageHours / 60.0);
  let depthScore = 0;
  if ((article.excerpt || '').length >= 90) depthScore += 8;
  if ((article.excerpt || '').length >= 160) depthScore += 4;
  if (article.author) depthScore += 4;
  if (article.thumbnailUrl) depthScore += 6;
  if (article.isFullText) depthScore += 10;
  if (article.readMinutes >= 4 && article.readMinutes <= 18) depthScore += 5;
  if ((article.title || '').length >= 24 && (article.title || '').length <= 115) depthScore += 3;
  const unreadBoost = alreadyRead ? -14.0 : 8.0;
  return (recencyScore + depthScore + unreadBoost) * quality;
}

export function curateDailyReading(articles, readIds = new Set(), targetCount = DEFAULT_DAILY_TARGET, nowMs = Date.now()) {
  const goal = Math.max(MIN_DAILY_TARGET, Math.min(MAX_DAILY_TARGET, targetCount));
  const unique = deduplicateArticles(articles).filter((a) => !isPromotionalOrDeal(a));
  if (!unique.length) return [];

  const scored = unique
    .map((art) => ({ art, score: scoreArticle(art, readIds.has(art.id), nowMs) }))
    .sort((a, b) => b.score - a.score);

  const byPillar = { science: [], ideas: [], technology: [], world: [], custom: [] };
  for (const { art } of scored) {
    let p = normalizePillarId(art.pillar);
    if (p === 'custom') p = inferPillar(art.feedUrl, art.feedTitle);
    (byPillar[p] || byPillar.custom).push(art);
  }

  const selected = [];
  const selectedIds = new Set();
  const perSource = new Map();
  const pillarOrder = ['science', 'ideas', 'technology', 'world', 'custom'];

  function pickFrom(pillar, maxPerSource) {
    const queue = byPillar[pillar];
    if (!queue?.length) return false;
    for (let i = 0; i < queue.length; i++) {
      const cand = queue[i];
      if (selectedIds.has(cand.id)) {
        queue.splice(i, 1);
        i--;
        continue;
      }
      const srcKey = canonicalUrl(cand.feedUrl) || (cand.feedTitle || '').toLowerCase();
      const used = perSource.get(srcKey) || 0;
      if (used < maxPerSource) {
        queue.splice(i, 1);
        selected.push(cand);
        selectedIds.add(cand.id);
        perSource.set(srcKey, used + 1);
        return true;
      }
    }
    return false;
  }

  // Pass 1: max 1 article per source, round-robin pillars
  let progressed = true;
  while (selected.length < goal && progressed) {
    progressed = false;
    for (const p of pillarOrder) {
      if (selected.length >= goal) break;
      if (pickFrom(p, 1)) progressed = true;
    }
  }
  // Pass 2: max 2 per source, round-robin pillars
  progressed = true;
  while (selected.length < goal && progressed) {
    progressed = false;
    for (const p of pillarOrder) {
      if (selected.length >= goal) break;
      if (pickFrom(p, 2)) progressed = true;
    }
  }
  // Pass 3: fill cleanly from remaining real articles
  if (selected.length < goal) {
    for (const { art } of scored) {
      if (selected.length >= goal) break;
      if (!selectedIds.has(art.id)) {
        selectedIds.add(art.id);
        selected.push(art);
      }
    }
  }
  return selected;
}

export function isFeedStale(lastRefreshedMs, staleMs = AUTO_REFRESH_STALE_MS, nowMs = Date.now()) {
  return !lastRefreshedMs || lastRefreshedMs <= 0 || (nowMs - lastRefreshedMs) >= staleMs;
}

// === STABLE HASH, SANITIZER & XML/HTML PARSERS ===

function stableHashHex(input) {
  // Deterministic 64-bit FNV-1a pair (16 hex chars) for fast synchronous stable IDs
  let h1 = 0x811c9dc5;
  let h2 = 0x9e3779b1;
  const str = String(input || '');
  for (let i = 0; i < str.length; i++) {
    const c = str.charCodeAt(i);
    h1 ^= c;
    h1 = Math.imul(h1, 0x01000193);
    h2 ^= (c + i);
    h2 = Math.imul(h2, 0x85ebca6b);
  }
  return ((h1 >>> 0).toString(16).padStart(8, '0') + (h2 >>> 0).toString(16).padStart(8, '0'));
}

export function stableArticleId(feedUrl, guid, link, title) {
  let key;
  if (guid && guid.trim()) key = `${feedUrl}|g|${guid.trim()}`;
  else if (link && link.trim()) key = `${feedUrl}|l|${link.split('#')[0].trim()}`;
  else key = `${feedUrl}|t|${String(title || '').trim().toLowerCase()}`;
  return `art-${stableHashHex(key)}`;
}

const ENTITY_HELPER = typeof document !== 'undefined' ? document.createElement('textarea') : null;
function decodeEntities(raw) {
  const s = String(raw || '');
  if (!s || !s.includes('&')) return s;
  if (ENTITY_HELPER) {
    ENTITY_HELPER.innerHTML = s;
    return ENTITY_HELPER.value;
  }
  return s
    .replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&nbsp;/g, ' ');
}

function stripHtmlToPlain(raw) {
  const unwrapped = String(raw || '').replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1');
  const cleaned = unwrapped
    .replace(/<(script|style)\b[^>]*>[\s\S]*?<\/\1\s*>/gi, ' ')
    .replace(/<(p|br|div|li|h[1-6])\b[^>]*>/gi, '\n')
    .replace(/<[^>]+>/g, ' ');
  return decodeEntities(cleaned).replace(/[ \t]+/g, ' ').replace(/\n{2,}/g, '\n\n').trim();
}

function cleanFeedBoilerplate(plain) {
  return String(plain || '')
    .replace(/The post\s+.+?\s+appeared first on\s+[^.]+\.?/gi, '')
    .replace(/\s*-\s*by\s+[^\n]{2,60}\s*Read on Aeon\s*$/gi, '')
    .replace(/\s*Read on Aeon\s*$/gi, '')
    .replace(/\s*Continue reading\.{2,3}\s*$/gi, '')
    .replace(/[ \t]+/g, ' ')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

function countWords(text) {
  const clean = String(text || '').trim();
  if (!clean) return 0;
  return clean.split(/\s+/).filter((w) => /[a-z0-9]/i.test(w)).length;
}

export function estimateReadMinutes(text) {
  const words = countWords(text);
  return Math.max(1, Math.round(words / 220));
}

function shortenDate(raw) {
  const clean = String(raw || '').replace(/\s+/g, ' ').trim();
  if (!clean) return '';
  const parsed = Date.parse(clean);
  if (!Number.isNaN(parsed)) {
    const d = new Date(parsed);
    const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
    return `${String(d.getDate()).padStart(2, '0')} ${months[d.getMonth()]} ${d.getFullYear()}`;
  }
  const rfc = clean.match(/\b(\d{1,2}\s+[A-Za-z]{3}\s+\d{4})\b/);
  if (rfc) return rfc[1];
  if (clean.length >= 10 && clean[4] === '-' && clean[7] === '-') return clean.slice(0, 10);
  return clean.slice(0, 16);
}

function parsePubEpochMs(raw) {
  const clean = String(raw || '').trim();
  if (!clean) return 0;
  const ms = Date.parse(clean);
  return Number.isNaN(ms) ? 0 : ms;
}

function isValidImageUrl(url) {
  const u = String(url || '').trim();
  return /^https?:\/\//i.test(u)
    && !/\.svg(\?|$)/i.test(u)
    && !/gravatar\.com\/avatar/i.test(u)
    && !/(1x1|pixel|tracker|beacon|doubleclick|feedburner\.com\/~)/i.test(u);
}

function cleanImageUrl(url) {
  const decoded = decodeEntities(decodeEntities(String(url || '').trim())).replace(/&amp;/g, '&').trim();
  return decoded.startsWith('http://') ? `https://${decoded.slice(7)}` : decoded;
}

const ALLOWED_TAGS = new Set([
  'p', 'div', 'span', 'br', 'hr', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
  'strong', 'b', 'em', 'i', 'u', 's', 'sub', 'sup', 'blockquote', 'pre', 'code',
  'ol', 'ul', 'li', 'dl', 'dt', 'dd', 'figure', 'figcaption', 'img', 'a', 'small',
  'table', 'thead', 'tbody', 'tr', 'th', 'td',
]);
const DISCARDED_TAGS = new Set([
  'script', 'style', 'iframe', 'link', 'svg', 'canvas', 'math', 'object', 'embed',
  'template', 'form', 'input', 'button', 'select', 'textarea', 'noscript', 'video', 'audio', 'source',
]);

export function sanitizeArticleHtml(rawHtml, baseUrl = '', plainFallback = '') {
  const unwrapped = decodeEntities(String(rawHtml || '').replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1'));
  const parser = new DOMParser();
  const doc = parser.parseFromString(unwrapped || '', 'text/html');
  const container = document.createElement('div');

  function walk(node, targetParent) {
    if (node.nodeType === Node.TEXT_NODE) {
      targetParent.appendChild(document.createTextNode(node.nodeValue || ''));
      return;
    }
    if (node.nodeType !== Node.ELEMENT_NODE) return;
    const tag = node.localName.toLowerCase();
    if (DISCARDED_TAGS.has(tag)) return;

    let nextParent = targetParent;
    if (ALLOWED_TAGS.has(tag)) {
      const el = document.createElement(tag === 'h1' ? 'h2' : tag);
      if (tag === 'a') {
        const href = node.getAttribute('href') || '';
        try {
          const resolved = baseUrl ? new URL(href, baseUrl).href : href;
          if (/^https?:\/\//i.test(resolved)) {
            el.setAttribute('href', resolved);
            el.setAttribute('target', '_blank');
            el.setAttribute('rel', 'noopener noreferrer');
          }
        } catch { /* drop unsafe link */ }
      } else if (tag === 'img') {
        const src = node.getAttribute('src') || node.getAttribute('data-src') || '';
        let resolved = src;
        try { if (baseUrl && src) resolved = new URL(src, baseUrl).href; } catch { /* ignore */ }
        if (!isValidImageUrl(resolved)) return;
        el.setAttribute('src', cleanImageUrl(resolved));
        el.setAttribute('alt', (node.getAttribute('alt') || '').slice(0, 200));
        el.setAttribute('loading', 'lazy');
        el.setAttribute('referrerpolicy', 'no-referrer');
      }
      targetParent.appendChild(el);
      nextParent = el;
    }
    for (const child of node.childNodes) walk(child, nextParent);
  }

  for (const child of doc.body.childNodes) walk(child, container);
  const result = container.innerHTML.trim();
  if (result && countWords(container.textContent || '') >= 5) return result.slice(0, 68_000);
  const paras = String(plainFallback || '').split(/\n{2,}/).map((p) => p.trim()).filter(Boolean);
  if (!paras.length) return '';
  return paras.map((p) => `<p>${p.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')}</p>`).join('\n');
}

function extractThumbnailFromElement(el, rawHtmlFields) {
  // 1. media:thumbnail
  const allNodes = Array.from(el.getElementsByTagName('*'));
  for (const n of allNodes) {
    if (n.localName === 'thumbnail' && (n.prefix === 'media' || (n.namespaceURI || '').includes('mrss'))) {
      const u = n.getAttribute('url');
      if (isValidImageUrl(u)) return cleanImageUrl(u);
    }
  }
  // 2. media:content
  for (const n of allNodes) {
    if (n.localName === 'content' && (n.prefix === 'media' || (n.namespaceURI || '').includes('mrss'))) {
      const u = n.getAttribute('url') || '';
      const medium = (n.getAttribute('medium') || '').toLowerCase();
      const type = (n.getAttribute('type') || '').toLowerCase();
      const looksImg = medium === 'image' || type.startsWith('image/') || /\.(jpe?g|png|webp)(\?|$)/i.test(u);
      if (looksImg && isValidImageUrl(u)) return cleanImageUrl(u);
    }
  }
  // 3. enclosure type="image/..."
  for (const n of allNodes) {
    if (n.localName === 'enclosure') {
      const type = (n.getAttribute('type') || '').toLowerCase();
      const u = n.getAttribute('url') || '';
      if (type.startsWith('image/') && isValidImageUrl(u)) return cleanImageUrl(u);
    }
  }
  // 4. First valid <img src="..."> in content/description HTML
  const decoded = decodeEntities(String(rawHtmlFields || ''));
  const imgMatches = decoded.matchAll(/<img\b[^>]*\bsrc\s*=\s*(["'])(.*?)\1/gi);
  for (const m of imgMatches) {
    const u = decodeEntities(m[2]);
    if (isValidImageUrl(u)) return cleanImageUrl(u);
  }
  return '';
}

function findDirectChildText(el, localNames) {
  for (const child of el.children) {
    const ln = (child.localName || '').toLowerCase();
    const tn = (child.tagName || '').toLowerCase();
    if (localNames.includes(ln) || localNames.includes(tn)) {
      const txt = (child.textContent || '').trim();
      if (txt) return txt;
    }
  }
  return '';
}

function findItemLink(el) {
  let fallback = '';
  for (const child of el.children) {
    if ((child.localName || '').toLowerCase() !== 'link') continue;
    const href = (child.getAttribute('href') || '').trim();
    if (href && /^https?:\/\//i.test(href)) {
      const rel = (child.getAttribute('rel') || '').toLowerCase();
      if (!rel || rel === 'alternate') return href;
      if (!fallback) fallback = href;
    }
    const text = (child.textContent || '').trim();
    if (text && /^https?:\/\//i.test(text) && !fallback) fallback = text;
  }
  return fallback;
}

export function parseFeedXml(xml, feedUrl, refreshedAtMs = Date.now()) {
  const parser = new DOMParser();
  let doc = parser.parseFromString(String(xml || ''), 'text/xml');
  if (doc.querySelector('parsererror')) {
    // Fallback: repair stray unescaped ampersands common in publisher XML
    const fixed = String(xml || '').replace(/&(?!(?:amp|lt|gt|quot|apos|#\d+|#x[0-9a-f]+);)/gi, '&amp;');
    doc = parser.parseFromString(fixed, 'text/xml');
  }
  const items = Array.from(doc.querySelectorAll('item, entry')).slice(0, MAX_ARTICLES_PER_FEED);
  const channel = doc.querySelector('channel') || doc.querySelector('feed') || doc.documentElement;
  const preset = presetForUrl(feedUrl);

  const parsedTitle = channel ? findDirectChildText(channel, ['title']) : '';
  const title = (preset?.title || decodeEntities(parsedTitle).replace(/<[^>]+>/g, '').trim() || hostOf(feedUrl) || 'Feed').slice(0, 120);
  const siteUrl = (channel ? findItemLink(channel) : '') || preset?.siteUrl || '';
  const desc = stripHtmlToPlain(channel ? findDirectChildText(channel, ['description', 'subtitle']) : '').slice(0, 320);
  const pillar = preset?.pillar || inferPillar(feedUrl, title);
  const contentPolicy = preset?.contentPolicy || policyForUrl(feedUrl);
  const licenseNote = preset?.licenseNote || licenseNoteFor(feedUrl, siteUrl);

  const seen = new Set();
  const articles = [];

  for (const el of items) {
    const rawArtTitle = findDirectChildText(el, ['title']);
    const artTitle = decodeEntities(rawArtTitle).replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
    if (!artTitle) continue;
    const link = findItemLink(el);
    const guid = findDirectChildText(el, ['guid', 'id']);
    const id = stableArticleId(feedUrl, guid, link, artTitle);
    if (seen.has(id)) continue;
    seen.add(id);

    let author = findDirectChildText(el, ['dc:creator', 'creator']);
    if (!author) {
      const authorEl = Array.from(el.children).find((c) => (c.localName || '').toLowerCase() === 'author');
      if (authorEl) {
        author = findDirectChildText(authorEl, ['name']) || (authorEl.textContent || '').trim();
      }
    }
    author = decodeEntities(author).replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim().slice(0, 80);

    const rawPub = findDirectChildText(el, ['pubdate', 'published', 'updated', 'dc:date', 'date']);
    const pubDate = shortenDate(rawPub);
    const pubEpochMs = parsePubEpochMs(rawPub);

    const rawContent = findDirectChildText(el, ['content:encoded', 'encoded', 'content']);
    const rawDesc = findDirectChildText(el, ['description', 'summary']);
    const rawBody = rawContent || rawDesc || '';
    const thumbnailUrl = extractThumbnailFromElement(el, `${rawContent} ${rawDesc}`);

    const rawBodyText = stripHtmlToPlain(rawBody);
    const looksTruncated = /appeared first on/i.test(rawBodyText)
      || /\[\u2026\]$|\[\.\.\.\]$|Read on Aeon$/i.test(rawBodyText);
    const plainDesc = cleanFeedBoilerplate(stripHtmlToPlain(rawDesc));
    const plainBody = cleanFeedBoilerplate(rawBodyText);
    const summarySource = plainDesc.length >= 40 ? plainDesc : plainBody;
    const excerpt = summarySource.slice(0, 260).trim();

    const wordCount = countWords(plainBody);
    const isFullText = wordCount >= FULL_TEXT_WORD_THRESHOLD && (!looksTruncated || wordCount >= 600);
    const contentHtml = sanitizeArticleHtml(rawBody, link || siteUrl, plainBody);
    const readMinutes = isFullText
      ? estimateReadMinutes(plainBody)
      : Math.max(1, preset?.typicalReadMinutes || estimateReadMinutes(plainBody));

    articles.push({
      id,
      feedUrl,
      feedTitle: title,
      title: artTitle.slice(0, 200),
      link,
      author,
      pubDate,
      excerpt,
      contentHtml,
      readMinutes,
      pubEpochMs,
      thumbnailUrl,
      pillar,
      isFullText,
      wordCount,
      cachedOffline: isFullText,
    });
  }

  return {
    feedUrl,
    title,
    siteUrl,
    description: desc,
    lastRefreshedMs: refreshedAtMs,
    articles,
    pillar,
    contentPolicy,
    licenseNote,
    lastError: '',
    isPreloaded: Boolean(preset?.preloadedByDefault),
    subscribed: true,
  };
}

export function mergeFeedRefresh(existing, refreshed) {
  if (!existing) return refreshed;
  const existingMap = new Map((existing.articles || []).map((a) => [a.id, a]));
  const incomingIds = new Set();
  const mergedIncoming = (refreshed.articles || []).map((art) => {
    incomingIds.add(art.id);
    const prev = existingMap.get(art.id);
    // Preserve already-cached open full text if a newer RSS pull only sends excerpt
    if (prev && prev.isFullText && !art.isFullText && prev.contentHtml) {
      return {
        ...art,
        contentHtml: prev.contentHtml,
        isFullText: true,
        cachedOffline: true,
        readMinutes: prev.readMinutes || art.readMinutes,
        wordCount: prev.wordCount || art.wordCount,
      };
    }
    return art;
  });
  const retained = (existing.articles || []).filter((a) => !incomingIds.has(a.id));
  return {
    ...refreshed,
    title: refreshed.title || existing.title,
    siteUrl: refreshed.siteUrl || existing.siteUrl,
    description: refreshed.description || existing.description,
    pillar: refreshed.pillar || existing.pillar,
    contentPolicy: refreshed.contentPolicy || existing.contentPolicy,
    licenseNote: refreshed.licenseNote || existing.licenseNote,
    isPreloaded: Boolean(existing.isPreloaded || refreshed.isPreloaded),
    subscribed: true,
    lastError: '',
    articles: [...mergedIncoming, ...retained].slice(0, MAX_ARTICLES_PER_FEED),
  };
}

// === READABILITY-STYLE OPEN ARTICLE EXTRACTOR (mirrors WebArticleImporter.kt) ===

const NOISE_CLASS_RE = /\b(cookie|consent|newsletter|subscribe|sidebar|share-bar|social-share|social-links|related-posts|comment-list|comments-area|ad-slot|advert|popup|breadcrumb|paywall|promo|toolbar|masthead-nav)\b/i;

// Mozilla Readability-inspired content scoring (paragraph mass + punctuation density - link density)
export function extractReadableArticle(html, sourceUrl) {
  const parser = new DOMParser();
  const doc = parser.parseFromString(String(html || ''), 'text/html');
  doc.querySelectorAll('script,style,head,noscript,svg,canvas,iframe,form,nav,footer,aside,dialog,button,select,[role="navigation"],[aria-hidden="true"]').forEach((n) => n.remove());
  doc.querySelectorAll('div,section,ul,header').forEach((n) => {
    const idCls = `${n.id || ''} ${typeof n.className === 'string' ? n.className : ''}`;
    if (NOISE_CLASS_RE.test(idCls)) n.remove();
  });

  const scoreNode = (el) => {
    const paragraphs = [...el.querySelectorAll('p')];
    let pLen = 0;
    let commas = 0;
    for (const p of paragraphs) {
      const txt = (p.textContent || '').trim();
      if (txt.length < 25) continue;
      pLen += txt.length;
      commas += (txt.match(/[,;—]/g) || []).length;
    }
    const total = (el.textContent || '').trim().length;
    let linkLen = 0;
    el.querySelectorAll('a').forEach((a) => { linkLen += (a.textContent || '').trim().length; });
    const linkDensity = total > 0 ? Math.min(0.95, linkLen / total) : 0;
    const tagBonus = el.tagName === 'ARTICLE' ? 180 : el.tagName === 'MAIN' ? 100 : 0;
    return (pLen * 2 + commas * 24 + tagBonus) * (1 - linkDensity * 0.75);
  };

  const candidates = [...doc.querySelectorAll('article, main, section, div')];
  let best = null;
  let bestScore = 0;
  for (const c of candidates) {
    if (c.tagName === 'DIV' && c.querySelectorAll('p').length < 2) continue;
    const sc = scoreNode(c);
    if (sc > bestScore) { bestScore = sc; best = c; }
  }
  const region = (best && bestScore >= 140) ? best : doc.body;
  const plainFallback = (region?.textContent || '').trim();
  const bodyHtml = sanitizeArticleHtml(region?.innerHTML || '', sourceUrl, plainFallback);
  const words = countWords(stripHtmlToPlain(bodyHtml));
  return { bodyHtml, wordCount: words, readMinutes: Math.max(1, Math.round(words / 220)) };
}

// === NETWORK FETCHERS ===

async function fetchWithTimeout(url, timeoutMs = 13000) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    return await fetch(url, { signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

export async function fetchRemoteFeed(feedUrl) {
  const normalized = normalizeFeedUrl(feedUrl);
  const proxyUrl = `${getApiBaseUrl()}/inkframe/proxy/rss?url=${encodeURIComponent(normalized)}`;
  const res = await fetchWithTimeout(proxyUrl, 14000);
  if (res.status === 403) {
    throw new Error('Publisher restricts automated RSS access. Open directly on publisher site.');
  }
  if (!res.ok) {
    throw new Error(`Feed server returned HTTP ${res.status}`);
  }
  const xml = await res.text();
  if (!xml.trim()) throw new Error('Feed returned an empty response.');
  return parseFeedXml(xml, normalized, Date.now());
}

export async function fetchOpenArticle(article, sourcePolicy) {
  if (!isFullTextFetchPermitted(article.link, sourcePolicy)) {
    throw new Error('RESTRICTED_BY_PUBLISHER');
  }
  const proxyUrl = `${getApiBaseUrl()}/inkframe/proxy/article?url=${encodeURIComponent(article.link)}`;
  const res = await fetchWithTimeout(proxyUrl, 15000);
  if (res.status === 403) throw new Error('RESTRICTED_BY_PUBLISHER');
  if (!res.ok) throw new Error(`Publisher returned HTTP ${res.status}`);
  const cc = res.headers.get('cache-control') || '';
  const html = await res.text();
  if (!isFullTextFetchPermitted(article.link, sourcePolicy, cc, html.slice(0, 16000))) {
    throw new Error('RESTRICTED_BY_PUBLISHER');
  }
  const extracted = extractReadableArticle(html, article.link);
  if (extracted.wordCount < 60) throw new Error('Could not extract readable full text from publisher page.');
  return extracted;
}

// === OPML 2.0 IMPORT & EXPORT ===

function escapeXml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&apos;');
}

export function exportOpml(sources) {
  const lines = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<opml version="2.0">',
    '  <head><title>Inkframe Essential Daily Reading &amp; Feeds</title></head>',
    '  <body>',
  ];
  for (const src of sources) {
    const t = escapeXml(src.title);
    const u = escapeXml(src.feedUrl);
    const cat = escapeXml(pillarLabel(src.pillar));
    lines.push(`    <outline type="rss" text="${t}" title="${t}" category="${cat}" xmlUrl="${u}"/>`);
  }
  lines.push('  </body>', '</opml>');
  return lines.join('\n');
}

export function parseOpml(xml) {
  const doc = new DOMParser().parseFromString(String(xml || ''), 'text/xml');
  const outlines = Array.from(doc.querySelectorAll('outline[xmlUrl], outline[xmlurl]'));
  const found = [];
  const seen = new Set();
  for (const o of outlines) {
    const url = (o.getAttribute('xmlUrl') || o.getAttribute('xmlurl') || '').trim();
    if (!/^https?:\/\//i.test(url) || seen.has(url)) continue;
    seen.add(url);
    const title = (o.getAttribute('title') || o.getAttribute('text') || hostOf(url) || 'Feed').trim();
    found.push({ title, feedUrl: url });
  }
  return found;
}

// === PURE-JS STORED-ZIP EPUB3 PACKER (saves full-text articles directly to Books shelf!) ===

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
  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const { name, content } of files) {
    const nameBytes = enc.encode(name);
    const dataBytes = typeof content === 'string' ? enc.encode(content) : content;
    const crc = crc32(dataBytes);

    const lh = new Uint8Array(30 + nameBytes.length);
    const lv = new DataView(lh.buffer);
    lv.setUint32(0, 0x04034b50, true);
    lv.setUint16(4, 20, true);
    lv.setUint16(6, 0x0800, true); // UTF-8
    lv.setUint16(8, 0, true); // stored
    lv.setUint32(14, crc, true);
    lv.setUint32(18, dataBytes.length, true);
    lv.setUint32(22, dataBytes.length, true);
    lv.setUint16(26, nameBytes.length, true);
    lh.set(nameBytes, 30);
    localParts.push(lh, dataBytes);

    const ch = new Uint8Array(46 + nameBytes.length);
    const cv = new DataView(ch.buffer);
    cv.setUint32(0, 0x02014b50, true);
    cv.setUint16(4, 20, true);
    cv.setUint16(6, 20, true);
    cv.setUint16(8, 0x0800, true);
    cv.setUint16(10, 0, true);
    cv.setUint32(16, crc, true);
    cv.setUint32(20, dataBytes.length, true);
    cv.setUint32(24, dataBytes.length, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint32(42, offset, true);
    ch.set(nameBytes, 46);
    centralParts.push(ch);

    offset += lh.length + dataBytes.length;
  }

  const centralSize = centralParts.reduce((s, p) => s + p.length, 0);
  const eocd = new Uint8Array(22);
  const ev = new DataView(eocd.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(8, files.length, true);
  ev.setUint16(10, files.length, true);
  ev.setUint32(12, centralSize, true);
  ev.setUint32(16, offset, true);

  const totalLen = offset + centralSize + eocd.length;
  const out = new Uint8Array(totalLen);
  let pos = 0;
  for (const part of [...localParts, ...centralParts, eocd]) {
    out.set(part, pos);
    pos += part.length;
  }
  return out;
}

function htmlToXhtmlBody(sanitizedHtml) {
  const doc = new DOMParser().parseFromString(`<div>${sanitizedHtml}</div>`, 'text/html');
  const root = doc.body.firstChild;
  if (!root) return '<p></p>';
  return new XMLSerializer().serializeToString(root)
    .replace(/^<div[^>]*>/, '').replace(/<\/div>$/, '');
}

export async function saveArticleToBooksShelf(article) {
  if (!article?.isFullText) throw new Error('Full-text export is available only for open full-text articles.');
  const titleXml = escapeXml(article.title || 'Article');
  const authorXml = escapeXml(article.author || article.feedTitle || 'Inkframe');
  const metaLine = escapeXml([article.feedTitle, article.author ? `By ${article.author}` : '', article.pubDate].filter(Boolean).join(' · '));
  const bodyXhtml = htmlToXhtmlBody(article.contentHtml || `<p>${escapeXml(article.excerpt)}</p>`);
  const sourceLink = article.link ? `<p><em>Original source: ${escapeXml(article.link)}</em></p>` : '';
  const uid = `urn:inkframe:feed:${escapeXml(article.id)}`;
  const nowIso = new Date().toISOString().replace(/\.\d+Z$/, 'Z');

  const files = [
    { name: 'mimetype', content: 'application/epub+zip' },
    {
      name: 'META-INF/container.xml',
      content: `<?xml version="1.0" encoding="UTF-8"?>\n<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>`,
    },
    {
      name: 'OEBPS/content.opf',
      content: `<?xml version="1.0" encoding="UTF-8"?>\n<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">${uid}</dc:identifier><dc:title>${titleXml}</dc:title><dc:creator>${authorXml}</dc:creator><dc:language>en</dc:language><meta property="dcterms:modified">${nowIso}</meta></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="article" href="article.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="article"/></spine></package>`,
    },
    {
      name: 'OEBPS/nav.xhtml',
      content: `<?xml version="1.0" encoding="UTF-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>${titleXml}</title></head><body><nav epub:type="toc"><h1>Contents</h1><ol><li><a href="article.xhtml">${titleXml}</a></li></ol></nav></body></html>`,
    },
    {
      name: 'OEBPS/article.xhtml',
      content: `<?xml version="1.0" encoding="UTF-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml"><head><title>${titleXml}</title></head><body><h1>${titleXml}</h1><p><em>${metaLine}</em></p><hr/>${bodyXhtml}<hr/>${sourceLink}</body></html>`,
    },
  ];
  const bytes = buildStoredZip(files);
  const safeName = (article.title || 'Article').replace(/[\\/:*?"<>|]+/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 72) || 'Article';
  const file = new File([bytes], `${safeName}.epub`, { type: 'application/epub+zip' });
  const entry = await registerLocalFile(file, 'books');
  autoSyncImportedFileIfEnabled(entry);
  return entry;
}

// === PERSISTENT INDEXEDDB + LOCALSTORAGE SUMMARY STORE (mirrors FeedStore + FeedDatabase.kt) ===

const DB_NAME = 'inkframe-feeds';
const DB_VERSION = 1;
const PREFS_KEY = 'inkframe_feeds_prefs_v1';
const SUMMARY_KEY = 'inkframe_feeds_summary_v1';

const defaultPrefs = {
  seededEssentialV1: false,
  autoRefreshEnabled: true,
  fontSize: 18,
  bionic: false,
  readIds: [],
};

function loadPrefs() {
  try {
    const raw = localStorage.getItem(PREFS_KEY);
    if (!raw) return { ...defaultPrefs, readIds: [] };
    const parsed = JSON.parse(raw);
    return { ...defaultPrefs, ...parsed, readIds: Array.isArray(parsed.readIds) ? parsed.readIds : [] };
  } catch {
    return { ...defaultPrefs, readIds: [] };
  }
}

let prefs = loadPrefs();
let readIdSet = new Set(prefs.readIds);

function savePrefs() {
  prefs.readIds = Array.from(readIdSet).slice(-3000);
  try { localStorage.setItem(PREFS_KEY, JSON.stringify(prefs)); } catch { /* ignore */ }
}

export function getFeedsSummary() {
  try {
    const raw = localStorage.getItem(SUMMARY_KEY);
    if (raw) return JSON.parse(raw);
  } catch { /* ignore */ }
  return { sourceCount: PRELOADED_PRESETS.length, articleCount: 0, unreadCount: 0, bookmarkedCount: 0 };
}

function writeSummary(sources, bookmarks) {
  const subscribed = sources.filter((s) => s.subscribed !== false);
  let articleCount = 0;
  let unreadCount = 0;
  for (const s of subscribed) {
    for (const a of (s.articles || [])) {
      articleCount++;
      if (!readIdSet.has(a.id)) unreadCount++;
    }
  }
  const summary = {
    sourceCount: subscribed.length,
    articleCount,
    unreadCount,
    bookmarkedCount: bookmarks.length,
  };
  try { localStorage.setItem(SUMMARY_KEY, JSON.stringify(summary)); } catch { /* ignore */ }
  return summary;
}

let memFallback = { sources: new Map(), bookmarks: new Map(), history: new Map(), highlights: new Map() };
let dbAvailable = true;

function openDb() {
  if (!dbAvailable || typeof indexedDB === 'undefined') return Promise.resolve(null);
  return new Promise((resolve) => {
    try {
      const req = indexedDB.open(DB_NAME, DB_VERSION);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains('sources')) db.createObjectStore('sources', { keyPath: 'feedUrl' });
        if (!db.objectStoreNames.contains('bookmarks')) db.createObjectStore('bookmarks', { keyPath: 'id' });
        if (!db.objectStoreNames.contains('history')) db.createObjectStore('history', { keyPath: 'articleId' });
        if (!db.objectStoreNames.contains('highlights')) db.createObjectStore('highlights', { keyPath: 'articleId' });
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => { dbAvailable = false; resolve(null); };
    } catch {
      dbAvailable = false;
      resolve(null);
    }
  });
}

async function idbGetAll(storeName) {
  const db = await openDb();
  if (!db) return Array.from(memFallback[storeName].values());
  return new Promise((resolve) => {
    const tx = db.transaction(storeName, 'readonly');
    const req = tx.objectStore(storeName).getAll();
    tx.oncomplete = () => { db.close(); resolve(req.result || []); };
    tx.onerror = () => { db.close(); resolve(Array.from(memFallback[storeName].values())); };
  });
}

async function idbPut(storeName, value) {
  const key = storeName === 'sources' ? value.feedUrl : storeName === 'bookmarks' ? value.id : value.articleId;
  memFallback[storeName].set(key, value);
  const db = await openDb();
  if (!db) return;
  return new Promise((resolve) => {
    const tx = db.transaction(storeName, 'readwrite');
    tx.objectStore(storeName).put(value);
    tx.oncomplete = () => { db.close(); resolve(); };
    tx.onerror = () => { db.close(); resolve(); };
  });
}

async function idbDelete(storeName, key) {
  memFallback[storeName].delete(key);
  const db = await openDb();
  if (!db) return;
  return new Promise((resolve) => {
    const tx = db.transaction(storeName, 'readwrite');
    tx.objectStore(storeName).delete(key);
    tx.oncomplete = () => { db.close(); resolve(); };
    tx.onerror = () => { db.close(); resolve(); };
  });
}

async function idbClear(storeName) {
  memFallback[storeName].clear();
  const db = await openDb();
  if (!db) return;
  return new Promise((resolve) => {
    const tx = db.transaction(storeName, 'readwrite');
    tx.objectStore(storeName).clear();
    tx.oncomplete = () => { db.close(); resolve(); };
    tx.onerror = () => { db.close(); resolve(); };
  });
}

async function ensureSeeded() {
  if (prefs.seededEssentialV1) return;
  const existing = await idbGetAll('sources');
  const existingCanon = new Set(existing.map((s) => canonicalUrl(s.feedUrl)));
  for (const preset of PRELOADED_PRESETS) {
    if (existingCanon.has(canonicalUrl(preset.feedUrl))) continue;
    await idbPut('sources', {
      feedUrl: preset.feedUrl,
      title: preset.title,
      siteUrl: preset.siteUrl,
      description: preset.licenseNote,
      lastRefreshedMs: 0,
      articles: [],
      pillar: preset.pillar,
      contentPolicy: preset.contentPolicy,
      licenseNote: preset.licenseNote,
      lastError: '',
      isPreloaded: true,
      subscribed: true,
    });
  }
  prefs.seededEssentialV1 = true;
  savePrefs();
}

export async function loadFeedSnapshot() {
  await ensureSeeded();
  const allRows = await idbGetAll('sources');
  const subscribed = allRows.filter((s) => s.subscribed !== false);
  const bookmarks = (await idbGetAll('bookmarks')).sort((a, b) => (b.bookmarkedAtMs || 0) - (a.bookmarkedAtMs || 0));
  const history = (await idbGetAll('history')).sort((a, b) => (b.readAtMs || 0) - (a.readAtMs || 0)).slice(0, 80);

  const allArticles = subscribed.flatMap((s) => s.articles || []);
  const dailyEdition = curateDailyReading(allArticles, readIdSet, DEFAULT_DAILY_TARGET);
  const bookmarkedIds = new Set(bookmarks.map((b) => b.id));
  const subscribedCanon = new Set(subscribed.map((s) => canonicalUrl(s.feedUrl)));
  const removedPreloaded = PRELOADED_PRESETS.filter((p) => !subscribedCanon.has(canonicalUrl(p.feedUrl)));
  const optionalExtras = OPTIONAL_PRESETS.filter((p) => !subscribedCanon.has(canonicalUrl(p.feedUrl)));
  writeSummary(subscribed, bookmarks);

  return {
    sources: subscribed,
    allArticles,
    dailyEdition,
    bookmarks,
    bookmarkedIds,
    readIds: new Set(readIdSet),
    history,
    removedPreloaded,
    optionalExtras,
    prefs: { ...prefs },
  };
}

export async function saveSourceToStore(fetchedSource) {
  await ensureSeeded();
  const allRows = await idbGetAll('sources');
  const existing = allRows.find((s) => s.feedUrl === fetchedSource.feedUrl || canonicalUrl(s.feedUrl) === canonicalUrl(fetchedSource.feedUrl));
  const merged = mergeFeedRefresh(existing, fetchedSource);
  await idbPut('sources', { ...merged, subscribed: true });
  return merged;
}

export async function markSourceError(feedUrl, errorMessage) {
  const allRows = await idbGetAll('sources');
  const existing = allRows.find((s) => s.feedUrl === feedUrl);
  if (!existing) return;
  await idbPut('sources', {
    ...existing,
    lastRefreshedMs: Date.now(),
    lastError: String(errorMessage || '').slice(0, 140),
  });
}

export async function unsubscribeSource(feedUrl) {
  const allRows = await idbGetAll('sources');
  const existing = allRows.find((s) => s.feedUrl === feedUrl);
  if (!existing) return;
  await idbPut('sources', { ...existing, subscribed: false });
}

export async function resubscribePreset(preset) {
  const allRows = await idbGetAll('sources');
  const existing = allRows.find((s) => canonicalUrl(s.feedUrl) === canonicalUrl(preset.feedUrl));
  const next = existing
    ? { ...existing, subscribed: true, lastError: '' }
    : {
      feedUrl: preset.feedUrl,
      title: preset.title,
      siteUrl: preset.siteUrl,
      description: preset.licenseNote,
      lastRefreshedMs: 0,
      articles: [],
      pillar: preset.pillar,
      contentPolicy: preset.contentPolicy,
      licenseNote: preset.licenseNote,
      lastError: '',
      isPreloaded: Boolean(preset.preloadedByDefault),
      subscribed: true,
    };
  await idbPut('sources', next);
  return next;
}

export async function saveFullArticleBody(article, bodyHtml, readMinutes, wordCount) {
  const updatedArticle = {
    ...article,
    contentHtml: bodyHtml,
    readMinutes: Math.max(1, readMinutes || 1),
    wordCount: wordCount || 0,
    isFullText: true,
    cachedOffline: true,
  };
  const allRows = await idbGetAll('sources');
  const src = allRows.find((s) => s.feedUrl === article.feedUrl || canonicalUrl(s.feedUrl) === canonicalUrl(article.feedUrl));
  if (src) {
    const articles = (src.articles || []).map((a) => (a.id === article.id ? updatedArticle : a));
    await idbPut('sources', { ...src, articles });
  }
  const bms = await idbGetAll('bookmarks');
  const bm = bms.find((b) => b.id === article.id);
  if (bm) {
    await idbPut('bookmarks', { ...updatedArticle, bookmarkedAtMs: bm.bookmarkedAtMs || Date.now() });
  }
  return updatedArticle;
}

export function isArticleRead(articleId) { return readIdSet.has(articleId); }

export function markArticleRead(articleId) {
  readIdSet.add(articleId);
  savePrefs();
}

export async function markAllArticlesRead(feedUrlFilter = null) {
  const allRows = await idbGetAll('sources');
  for (const s of allRows) {
    if (s.subscribed === false) continue;
    if (feedUrlFilter && s.feedUrl !== feedUrlFilter) continue;
    for (const a of (s.articles || [])) readIdSet.add(a.id);
  }
  savePrefs();
}

export async function toggleBookmark(article) {
  const bms = await idbGetAll('bookmarks');
  const exists = bms.some((b) => b.id === article.id);
  if (exists) {
    await idbDelete('bookmarks', article.id);
    return false;
  }
  await idbPut('bookmarks', { ...article, bookmarkedAtMs: Date.now() });
  return true;
}

export async function recordReadingHistory(article) {
  await idbPut('history', {
    articleId: article.id,
    feedUrl: article.feedUrl,
    feedTitle: article.feedTitle,
    title: article.title,
    link: article.link || '',
    pillar: article.pillar || 'custom',
    thumbnailUrl: article.thumbnailUrl || '',
    readMinutes: article.readMinutes || 1,
    readAtMs: Date.now(),
  });
}

export async function clearReadingHistory() {
  await idbClear('history');
}

export async function findArticleById(articleId) {
  const allRows = await idbGetAll('sources');
  for (const s of allRows) {
    const hit = (s.articles || []).find((a) => a.id === articleId);
    if (hit) return hit;
  }
  const bms = await idbGetAll('bookmarks');
  return bms.find((b) => b.id === articleId) || null;
}

export async function loadArticleHighlights(articleId) {
  const all = await idbGetAll('highlights');
  const row = all.find((h) => h.articleId === articleId);
  return row?.items || [];
}

export async function addArticleHighlight(articleId, { quote, note = '', color = 'mint' }) {
  const items = await loadArticleHighlights(articleId);
  const entry = {
    id: `fhl-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    quote: String(quote || '').trim().slice(0, 1200),
    note: String(note || '').trim().slice(0, 1500),
    color,
    createdAt: Date.now(),
  };
  if (!entry.quote) return items;
  const next = [entry, ...items].slice(0, 50);
  await idbPut('highlights', { articleId, items: next });
  return next;
}

export async function deleteArticleHighlight(articleId, highlightId) {
  const items = await loadArticleHighlights(articleId);
  const next = items.filter((i) => i.id !== highlightId);
  await idbPut('highlights', { articleId, items: next });
  return next;
}

export function getFeedsPrefs() { return { ...prefs }; }

export function updateFeedsPrefs(patch) {
  prefs = { ...prefs, ...patch };
  savePrefs();
  return { ...prefs };
}

// === CONCURRENT FEED REFRESH (pool of 3, progressive callbacks every 3 sources) ===

export async function refreshSourcesBatch(sourcesList, { force = false, onProgress = null } = {}) {
  const targets = force ? sourcesList : sourcesList.filter((s) => isFeedStale(s.lastRefreshedMs));
  if (!targets.length) return { total: 0, ok: 0 };

  let cursor = 0;
  let finished = 0;
  let ok = 0;
  const total = targets.length;
  const concurrency = Math.min(3, total);

  async function worker() {
    while (cursor < total) {
      const src = targets[cursor++];
      try {
        const fetched = await fetchRemoteFeed(src.feedUrl);
        await saveSourceToStore(fetched);
        ok++;
      } catch (err) {
        await markSourceError(src.feedUrl, err?.message || 'Could not refresh feed');
      } finally {
        finished++;
        if (onProgress && (finished === total || finished % 3 === 0)) {
          onProgress({ finished, total, ok });
        }
      }
    }
  }

  await Promise.all(Array.from({ length: concurrency }, worker));
  return { total, ok };
}

export async function cacheOpenArticlesOffline(candidates, onProgress = null) {
  const alreadyFull = candidates.filter((a) => a.isFullText).length;
  const openToFetch = candidates.filter((a) => {
    if (a.isFullText || !/^https?:\/\//i.test(a.link || '')) return false;
    return isFullTextFetchPermitted(a.link, policyForUrl(a.feedUrl));
  }).slice(0, 10);

  if (!openToFetch.length) {
    return { cached: 0, alreadyFull, attempted: 0 };
  }

  let cached = 0;
  for (let i = 0; i < openToFetch.length; i++) {
    const art = openToFetch[i];
    if (onProgress) onProgress({ index: i + 1, total: openToFetch.length, title: art.title });
    try {
      const extracted = await fetchOpenArticle(art, policyForUrl(art.feedUrl));
      if (extracted.wordCount >= 180) {
        await saveFullArticleBody(art, extracted.bodyHtml, extracted.readMinutes, extracted.wordCount);
        cached++;
      }
    } catch {
      // Respect publisher restrictions or network errors gracefully
    }
  }
  return { cached, alreadyFull, attempted: openToFetch.length };
}
