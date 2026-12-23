// Unified API & Live Discovery Client with in-memory TTL caching, timeout protection, and RSS/Atom parser.
import { getApiBaseUrl } from '../config.js';
import { getState, updateState } from '../state.js?v=26';

const memCache = new Map(); // key -> { data, exp }

async function cachedJson(key, ttlMs, fetcher) {
  const now = Date.now();
  const hit = memCache.get(key);
  if (hit && hit.exp > now) return hit.data;
  const data = await fetcher();
  if (memCache.size > 200) memCache.clear();
  memCache.set(key, { data, exp: now + ttlMs });
  return data;
}

async function fetchWithTimeout(url, opts = {}, timeoutMs = 10000) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, { ...opts, signal: ctrl.signal });
    return res;
  } finally {
    clearTimeout(timer);
  }
}

// === Backend Health & Remote Partner Config ===
export async function checkBackendHealth() {
  try {
    const res = await fetchWithTimeout(`${getApiBaseUrl()}/health`, {}, 4500);
    if (!res.ok) return { ok: false };
    const data = await res.json();
    return { ok: data?.state === 'OK' || data?.status === 'healthy', data };
  } catch {
    return { ok: false };
  }
}

export async function syncRemotePartners() {
  try {
    const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/store/config`, {}, 5000);
    if (!res.ok) return;
    const remote = await res.json();
    updateState((s) => {
      for (const k of ['bookshopAffiliateId', 'libroFmAffiliateId', 'playBooksPartnerToken', 'koboAffiliateCode', 'driveThruAffiliateId', 'amazonInTag', 'amazonUsTag']) {
        if (remote[k] && String(remote[k]).trim()) {
          s.partners[k] = String(remote[k]).trim();
        }
      }
    });
  } catch { /* backend optional */ }
}

export function trackReferralClick(partnerId) {
  updateState((s) => { s.referralClicks = (s.referralClicks || 0) + 1; });
  fetch(`${getApiBaseUrl()}/inkframe/store/referral`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: `partner=${encodeURIComponent(partnerId)}`,
  }).catch(() => {});
}

// === RSS / Atom / Podcast / LibriVox Proxy & XML Parser ===
export async function fetchRssXml(feedUrl) {
  return cachedJson(`rss:${feedUrl}`, 5 * 60_000, async () => {
    const proxyUrl = `${getApiBaseUrl()}/inkframe/proxy/rss?url=${encodeURIComponent(feedUrl)}`;
    const res = await fetchWithTimeout(proxyUrl, {}, 12000);
    if (!res.ok) throw new Error(`Feed server returned ${res.status}`);
    return await res.text();
  });
}

function stripTags(html) {
  return String(html || '')
    .replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/\s+/g, ' ')
    .trim();
}

export function parseRssEpisodes(xml) {
  const doc = new DOMParser().parseFromString(xml, 'text/xml');
  const items = Array.from(doc.querySelectorAll('item, entry')).slice(0, 60);
  return items.map((el, idx) => {
    const title = stripTags(el.querySelector('title')?.textContent) || `Episode ${idx + 1}`;
    const enc = el.querySelector('enclosure');
    let audioUrl = enc?.getAttribute('url') || '';
    if (!audioUrl) {
      const media = Array.from(el.getElementsByTagName('*')).find((n) => n.localName === 'content' && n.getAttribute('url'));
      audioUrl = media?.getAttribute('url') || '';
    }
    if (audioUrl.startsWith('http://')) audioUrl = 'https://' + audioUrl.slice(7);
    const pubDate = stripTags(el.querySelector('pubDate, published, updated')?.textContent).slice(0, 22);
    const durNode = Array.from(el.getElementsByTagName('*')).find((n) => n.localName === 'duration');
    const duration = stripTags(durNode?.textContent);
    const desc = stripTags(el.querySelector('description, summary')?.textContent).slice(0, 220);
    return { title, audioUrl, pubDate, duration, description: desc };
  }).filter((ep) => ep.audioUrl.startsWith('https://'));
}

export function parseRssArticles(xml, sourceName) {
  const doc = new DOMParser().parseFromString(xml, 'text/xml');
  const items = Array.from(doc.querySelectorAll('item, entry')).slice(0, 24);
  return items.map((el) => {
    const title = stripTags(el.querySelector('title')?.textContent);
    let link = el.querySelector('link')?.getAttribute('href') || el.querySelector('link')?.textContent?.trim() || '';
    const summary = stripTags(el.querySelector('description, summary, content')?.textContent).slice(0, 280);
    const pubDate = stripTags(el.querySelector('pubDate, published, updated')?.textContent).slice(0, 22);
    return { title, link, summary, pubDate, source: sourceName };
  }).filter((a) => a.title);
}

// === Live Multi-Provider Search (Free Books, Free Audiobooks, Digital Bookstore) ===
export async function searchFreeBooksLive(query) {
  return cachedJson(`guten:${query.toLowerCase()}`, 10 * 60_000, async () => {
    const res = await fetchWithTimeout(`https://gutendex.com/books/?search=${encodeURIComponent(query)}&languages=en`, {}, 9000);
    if (!res.ok) return [];
    const data = await res.json();
    return (data.results || []).slice(0, 20).map((b) => ({
      id: `pg-${b.id}`,
      title: b.title || 'Untitled',
      author: (b.authors?.[0]?.name || 'Classic Author').split(',').reverse().map((s) => s.trim()).join(' '),
      genre: 'Public Domain',
      description: (b.subjects || []).slice(0, 2).join(' · ') || 'Free public-domain eBook from Project Gutenberg.',
      epubUrl: b.formats?.['application/epub+zip'] || `https://www.gutenberg.org/ebooks/${b.id}.epub3.images`,
      coverUrl: b.formats?.['image/jpeg'] || `https://www.gutenberg.org/cache/epub/${b.id}/pg${b.id}.cover.medium.jpg`,
      sizeBytes: 0,
      licenseLabel: 'Public Domain',
    }));
  });
}

export async function searchFreeAudiobooksLive(query) {
  const cleaned = query.trim().replace(/^(the|a|an)\s+/i, '');
  if (cleaned.length < 2) return [];
  return cachedJson(`lv:${cleaned.toLowerCase()}`, 10 * 60_000, async () => {
    const res = await fetchWithTimeout(`https://librivox.org/api/feed/audiobooks/?title=^${encodeURIComponent(cleaned)}&format=json&limit=20`, {}, 9000);
    if (!res.ok) return [];
    const data = await res.json();
    return (data.books || []).filter((b) => b.url_rss?.startsWith('https://')).map((b) => ({
      id: String(b.id),
      title: stripTags(b.title),
      author: b.authors?.[0] ? `${b.authors[0].first_name || ''} ${b.authors[0].last_name || ''}`.trim() : 'LibriVox',
      durationLabel: b.totaltime || 'Public Domain',
      durationSeconds: Number(b.totaltimesecs) || 0,
      sectionsCount: Number(b.num_sections) || 0,
      rssUrl: b.url_rss,
      genre: b.language || 'Public Domain',
      description: stripTags(b.description).slice(0, 220),
    }));
  });
}

export async function searchFreeComicsLive(query) {
  return cachedJson(`iacomics:${query.toLowerCase()}`, 10 * 60_000, async () => {
    const q = `(${query}) AND (collection:comic_book_archive OR collection:comics) AND mediatype:texts`;
    const url = `https://archive.org/advancedsearch.php?q=${encodeURIComponent(q)}&fl[]=identifier,title,creator,date,description&rows=20&page=1&output=json`;
    const res = await fetchWithTimeout(url, {}, 9000);
    if (!res.ok) return [];
    const data = await res.json();
    return (data.response?.docs || []).filter((d) => d.identifier && d.title).map((d) => ({
      id: `ia-${d.identifier}`,
      title: String(d.title),
      creator: Array.isArray(d.creator) ? d.creator[0] : (d.creator || 'Classic Comics Archive'),
      year: String(d.date || '').slice(0, 4),
      genre: 'Public Domain Archive',
      format: 'cbz / pdf',
      sizeBytes: 0,
      licenseLabel: 'Public Domain',
      description: stripTags(Array.isArray(d.description) ? d.description[0] : d.description).slice(0, 220) || 'Free public-domain comic issue from Internet Archive.',
      coverUrl: `https://archive.org/services/img/${encodeURIComponent(d.identifier)}`,
      downloadUrl: `https://archive.org/details/${encodeURIComponent(d.identifier)}`,
    }));
  });
}

export async function searchPodcastsLive(query) {
  return cachedJson(`itpod:${query.toLowerCase()}`, 10 * 60_000, async () => {
    const res = await fetchWithTimeout(`https://itunes.apple.com/search?term=${encodeURIComponent(query)}&media=podcast&limit=24`, {}, 9000);
    if (!res.ok) return [];
    const data = await res.json();
    return (data.results || []).filter((r) => r.feedUrl && r.collectionName).map((r) => ({
      id: `pod-it-${r.collectionId || r.trackId}`,
      title: r.collectionName || r.trackName,
      author: r.artistName || 'Podcast Creator',
      category: r.primaryGenreName || 'Podcasts',
      description: `${r.primaryGenreName || 'Podcast'} · ${r.trackCount ? `${r.trackCount} episodes` : 'Free RSS podcast'}`,
      imageUrl: r.artworkUrl600 || r.artworkUrl100 || '',
      feedUrl: r.feedUrl,
    }));
  });
}

export async function searchFreeMoviesLive(query) {
  return cachedJson(`iamovies:${query.toLowerCase()}`, 10 * 60_000, async () => {
    const q = `(${query}) AND (collection:feature_films OR collection:SciFi_Horror OR collection:classic_tv) AND mediatype:movies`;
    const url = `https://archive.org/advancedsearch.php?q=${encodeURIComponent(q)}&fl[]=identifier,title,creator,date,description&rows=20&page=1&output=json`;
    const res = await fetchWithTimeout(url, {}, 9000);
    if (!res.ok) return [];
    const data = await res.json();
    return (data.response?.docs || []).filter((d) => d.identifier && d.title).map((d) => ({
      id: `ia-film-${d.identifier}`,
      identifier: String(d.identifier),
      title: String(d.title),
      director: Array.isArray(d.creator) ? d.creator[0] : (d.creator || 'Classic Cinema Archive'),
      year: String(d.date || '').slice(0, 4) || 'Classic',
      genre: 'Public Domain',
      description: stripTags(Array.isArray(d.description) ? d.description[0] : d.description).slice(0, 220) || 'Public-domain classic film from Internet Archive.',
      posterUrl: `https://archive.org/services/img/${encodeURIComponent(d.identifier)}`,
      watchUrl: `https://archive.org/details/${encodeURIComponent(d.identifier)}`,
    }));
  });
}

function authHeaders(extra = {}) {
  const auth = getState().auth || {};
  const h = { ...extra };
  if (auth.token) h.Authorization = `Bearer ${auth.token}`;
  if (auth.csrf) h['X-CSRF-Token'] = auth.csrf;
  return h;
}

function notifyUnauthorized(response) {
  if (response?.status === 401) {
    const cur = getState().auth;
    if (cur?.authenticated) {
      updateState((s) => {
        s.auth = { authenticated: false, token: '', csrf: '', sessionId: '', user: null };
        s.membership = null;
        s.entitlements = null;
      });
      if (typeof window !== 'undefined') window.dispatchEvent(new CustomEvent('inkframe-auth-required'));
    }
  }
}

export async function fetchSyncProgress() {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/sync/progress`, { credentials: 'same-origin', headers: authHeaders() }, 8000);
  if (!res.ok) throw new Error(`Sync server returned ${res.status}`);
  return await res.json();
}

export async function pushSyncProgress({ document: doc, title, percentage, locator = '', device = 'Inkframe Web' }) {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/sync/progress`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: new URLSearchParams({
      document: doc,
      title,
      percentage: String(Math.max(0, Math.min(1, Number(percentage) || 0))),
      locator,
      device,
    }),
  }, 8000);
  if (!res.ok) throw new Error(`Sync server returned ${res.status}`);
  return await res.json();
}

export async function billingRequest(subroute, { query = {}, form } = {}) {
  const url = new URL(`${getApiBaseUrl()}/inkframe/billing/${subroute}`);
  Object.entries(query).forEach(([k, v]) => { if (v != null) url.searchParams.set(k, v); });
  const options = form ? {
    method: 'POST',
    credentials: 'same-origin',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: new URLSearchParams(form),
  } : {
    credentials: 'same-origin',
    headers: authHeaders(),
  };
  const res = await fetchWithTimeout(url.toString(), options, 10000);
  let data = null;
  try { data = await res.json(); } catch { /* ignore */ }
  if (!res.ok) {
    if (res.status === 401) notifyUnauthorized(res);
    const err = new Error(data?.error || `Billing request failed (${res.status}).`);
    err.status = res.status;
    err.code = data?.code || '';
    throw err;
  }
  return data;
}

// === Indie Creator Marketplace & Viral Referral APIs ===
export async function fetchCreatorCatalog() {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/creator/catalog`, { credentials: 'same-origin', headers: authHeaders() }, 8000);
  if (!res.ok) throw new Error(`Creator catalog returned ${res.status}`);
  return await res.json();
}

export async function publishCreatorWork(payload) {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/creator/publish`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: new URLSearchParams(payload),
  }, 9000);
  const data = await res.json();
  if (!res.ok || data.error) { notifyUnauthorized(res); throw new Error(data.error || `Publish returned ${res.status}`); }
  return data;
}

export async function unlockCreatorChapter({ workId, chapterId }) {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/creator/unlock`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: new URLSearchParams({ workId, chapterId }),
  }, 8000);
  const data = await res.json();
  if (!res.ok || data.error) { notifyUnauthorized(res); throw new Error(data.error || `Unlock returned ${res.status}`); }
  return data;
}

export async function tipCreatorWork({ workId, amount, sender, message = '' }) {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/creator/tip`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: new URLSearchParams({ workId, coins: String(amount || 10), sender, message }),
  }, 8000);
  const data = await res.json();
  if (!res.ok || data.error) { notifyUnauthorized(res); throw new Error(data.error || `Support request returned ${res.status}`); }
  return data;
}

export async function fetchReferralStatus(handle = '') {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/referral/status?handle=${encodeURIComponent(handle)}`, { credentials: 'same-origin', headers: authHeaders() }, 8000);
  if (!res.ok) throw new Error(`Referral server returned ${res.status}`);
  return await res.json();
}

export async function claimReferralCode({ code, friendName = '', handle = '' }) {
  const res = await fetchWithTimeout(`${getApiBaseUrl()}/inkframe/referral/claim`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: new URLSearchParams({ code, friendName, handle }),
  }, 8000);
  const data = await res.json();
  if (!res.ok || data.error) { notifyUnauthorized(res); throw new Error(data.error || `Referral claim returned ${res.status}`); }
  return data;
}

export async function searchFreeMusicLive(query) {
  return cachedJson(`iamusic:${query.toLowerCase()}`, 10 * 60_000, async () => {
    const q = `(${query}) AND (collection:netlabels OR collection:audio_music OR collection:opensource_audio) AND mediatype:audio`;
    const url = `https://archive.org/advancedsearch.php?q=${encodeURIComponent(q)}&fl[]=identifier,title,creator,date,description&rows=18&page=1&output=json`;
    const res = await fetchWithTimeout(url, {}, 9000);
    if (!res.ok) return [];
    const data = await res.json();
    return (data.response?.docs || []).filter((d) => d.identifier && d.title).map((d) => ({
      id: `ia-mus-${d.identifier}`,
      identifier: String(d.identifier),
      title: String(d.title),
      artist: Array.isArray(d.creator) ? d.creator[0] : (d.creator || 'Open-License Artist'),
      genre: 'Creative Commons / Netlabel',
      year: String(d.date || '').slice(0, 4) || 'Free',
      coverUrl: `https://archive.org/services/img/${encodeURIComponent(d.identifier)}`,
      archiveUrl: `https://archive.org/details/${encodeURIComponent(d.identifier)}`,
      streamUrl: '',
    }));
  });
}

export async function resolveArchiveAudioStream(identifier) {
  return cachedJson(`iameta:${identifier}`, 30 * 60_000, async () => {
    const res = await fetchWithTimeout(`https://archive.org/metadata/${encodeURIComponent(identifier)}/files`, {}, 9000);
    if (!res.ok) return null;
    const data = await res.json();
    const files = Array.isArray(data.result) ? data.result : [];
    const mp3 = files.find((f) => /\.mp3$/i.test(f.name || '') && !/64kb/i.test(f.name || ''))
      || files.find((f) => /\.(mp3|ogg)$/i.test(f.name || ''));
    if (!mp3?.name) return null;
    return `https://archive.org/download/${encodeURIComponent(identifier)}/${encodeURIComponent(mp3.name).replace(/%2F/g, '/')}`;
  });
}

export async function searchStoreLive(query, format) {
  return cachedJson(`store:${format}:${query.toLowerCase()}`, 10 * 60_000, async () => {
    if (format === 'audiobook') {
      const res = await fetchWithTimeout(`https://itunes.apple.com/search?term=${encodeURIComponent(query)}&media=audiobook&limit=20`, {}, 9000);
      if (!res.ok) return [];
      const data = await res.json();
      return (data.results || []).map((r) => ({
        id: `it-${r.collectionId}`,
        title: r.collectionName || '',
        author: r.artistName || 'Audiobook',
        format: 'audiobook',
        category: r.primaryGenreName || 'Audiobook',
        description: stripTags(r.description).slice(0, 220),
        coverUrl: (r.artworkUrl100 || '').replace('/100x100bb.', '/300x300bb.'),
        priceLabel: r.collectionPrice ? `${r.currency === 'INR' ? '₹' : '$'}${r.collectionPrice}` : '',
        ratingLabel: '',
        isbn: '',
        releaseYear: (r.releaseDate || '').slice(0, 4),
      })).filter((x) => x.title);
    }

    const q = format === 'comic' ? `${query} comic OR manga OR graphic novel` : query;
    const res = await fetchWithTimeout(`https://www.googleapis.com/books/v1/volumes?q=${encodeURIComponent(q)}&maxResults=20&printType=books`, {}, 9000);
    if (!res.ok) return [];
    const data = await res.json();
    return (data.items || []).map((v) => {
      const info = v.volumeInfo || {};
      const sale = v.saleInfo || {};
      const price = sale.retailPrice || sale.listPrice;
      const thumb = (info.imageLinks?.thumbnail || info.imageLinks?.smallThumbnail || '').replace(/^http:\/\//i, 'https://');
      const isbn = (info.industryIdentifiers || []).find((i) => i.type === 'ISBN_13')?.identifier || '';
      return {
        id: `gb-${v.id}`,
        title: info.title || '',
        author: (info.authors || []).slice(0, 2).join(', ') || 'Publisher Edition',
        format,
        category: info.categories?.[0] || (format === 'comic' ? 'Comics & Manga' : 'eBooks'),
        description: stripTags(info.description).slice(0, 220),
        coverUrl: thumb,
        priceLabel: price?.amount ? `${price.currencyCode === 'INR' ? '₹' : '$'}${price.amount}` : '',
        ratingLabel: info.averageRating ? `${info.averageRating} ★` : '',
        isbn,
        releaseYear: (info.publishedDate || '').slice(0, 4),
        playBooksUrl: sale.buyLink || info.infoLink || '',
      };
    }).filter((x) => x.title);
  });
}

// === Digital-Only Store Purchase Offer Builder (Matches Android BookstoreCatalog.kt) ===
export function buildDigitalOffers(item) {
  const { partners, region } = getState();
  const cleanQuery = `${item.title} ${item.author || ''}`.trim();
  const enc = encodeURIComponent(cleanQuery);
  const isIndia = (region || 'US').toUpperCase() === 'IN';

  let playUrl = item.playBooksUrl?.startsWith('https://')
    ? item.playBooksUrl
    : `https://play.google.com/store/search?q=${enc}&c=books`;
  if (partners.playBooksPartnerToken) {
    playUrl += (playUrl.includes('?') ? '&' : '?') + `pcampaignid=${encodeURIComponent(partners.playBooksPartnerToken)}`;
  }

  const amazonHost = isIndia ? 'www.amazon.in' : 'www.amazon.com';
  const amazonTag = isIndia ? (partners.amazonInTag || partners.amazonUsTag) : partners.amazonUsTag;
  const amzQuery = item.format === 'audiobook' ? `${cleanQuery} audible audiobook`
    : item.format === 'comic' ? `${cleanQuery} kindle comic manga` : `${cleanQuery} kindle ebook`;
  let amzUrl = `https://${amazonHost}/s?k=${encodeURIComponent(amzQuery)}&i=digital-text`;
  if (amazonTag) amzUrl += `&tag=${encodeURIComponent(amazonTag)}`;

  const cleanIsbn = String(item.isbn || '').replace(/[^0-9Xx]/g, '');
  let bookshopUrl = `https://bookshop.org/beta-search?keywords=${enc}`;
  if (partners.bookshopAffiliateId && cleanIsbn.length === 13) {
    bookshopUrl = `https://bookshop.org/a/${encodeURIComponent(partners.bookshopAffiliateId)}/${cleanIsbn}`;
  } else if (partners.bookshopAffiliateId) {
    bookshopUrl = `https://bookshop.org/a/${encodeURIComponent(partners.bookshopAffiliateId)}?keywords=${enc}`;
  }

  let libroUrl = `https://libro.fm/search?q=${enc}`;
  if (partners.libroFmAffiliateId) libroUrl += `&affiliate=${encodeURIComponent(partners.libroFmAffiliateId)}`;

  let koboUrl = `https://www.kobo.com/search?query=${enc}`;
  if (partners.koboAffiliateCode) koboUrl += `&utm_source=inkframe&utm_medium=affiliate&utm_campaign=${encodeURIComponent(partners.koboAffiliateCode)}`;

  let dtcUrl = `https://www.drivethrucomics.com/browse.php?keywords=${enc}`;
  if (partners.driveThruAffiliateId) dtcUrl += `&affiliate_id=${encodeURIComponent(partners.driveThruAffiliateId)}`;

  if (item.format === 'audiobook') {
    return [
      { id: 'librofm', name: 'Libro.fm (DRM-Free MP3)', sub: '10%–30% / $15 partner · Download MP3s & play in Inkframe', url: libroUrl, drmFree: true },
      { id: 'play_books', name: 'Google Play Audiobooks', sub: 'Instant digital audiobook on Android & Web', url: playUrl },
      { id: isIndia ? 'amazon_in' : 'amazon_us', name: isIndia ? 'Audible India' : 'Audible', sub: 'Member trial bounty & instant streaming', url: amzUrl },
    ];
  }
  if (item.format === 'comic') {
    return [
      { id: 'play_books', name: 'Google Play Comics & Manga', sub: 'Instant digital comic & manga volumes', url: playUrl },
      { id: 'drivethru', name: 'DriveThruComics (DRM-Free PDF/CBZ)', sub: 'Indie comics that open directly in Inkframe', url: dtcUrl, drmFree: true },
      { id: isIndia ? 'amazon_in' : 'amazon_us', name: isIndia ? 'Kindle / ComiXology India' : 'Kindle / ComiXology', sub: 'Instant digital graphic novels & manga', url: amzUrl },
    ];
  }
  return [
    { id: 'bookshop_ebooks', name: 'Bookshop.org eBooks (10% Indie Partner)', sub: 'Supports indie bookstores · Readium LCP digital edition', url: bookshopUrl },
    { id: 'kobo', name: 'Rakuten Kobo (eBook)', sub: '5%–6% partner · Global digital EPUB & eBook store', url: koboUrl },
    { id: 'play_books', name: 'Google Play Books (eBook)', sub: 'Instant digital eBook on Android & Web', url: playUrl },
    { id: isIndia ? 'amazon_in' : 'amazon_us', name: isIndia ? 'Kindle Store India' : 'Kindle eBook Store', sub: isIndia ? 'Instant Kindle edition (Note: 0% affiliate in India)' : 'Instant Kindle digital edition', url: amzUrl },
  ];
}

// Community routes shared with Android.
export async function communityRequest(route, { query = {}, form, csrf } = {}) {
  const url = new URL(getApiBaseUrl());
  const basePath = url.pathname.replace(/\/+$/, '');
  if (basePath.endsWith('/index.php')) url.searchParams.set('r', `inkframe/${route}`);
  else url.pathname = `${basePath}/inkframe/${route}`;
  Object.entries(query).forEach(([key, value]) => {
    if (value != null) url.searchParams.set(key, value);
  });
  const auth = getState().auth || {};
  const headers = {};
  if (csrf || auth.csrf) headers['X-CSRF-Token'] = csrf || auth.csrf;
  if (auth.token) headers.Authorization = `Bearer ${auth.token}`;
  const options = form ? {
    method: 'POST',
    credentials: 'same-origin',
    headers,
    body: new URLSearchParams(form),
  } : {
    credentials: 'same-origin',
    headers,
  };
  let response;
  try {
    response = await fetchWithTimeout(url.toString(), options, 8000);
  } catch {
    throw new Error('Could not connect right now. Please try again.');
  }
  let data = null;
  try { data = await response.json(); } catch { /* non-json */ }
  if (!response.ok) {
    if (response.status === 401 && !route.startsWith('auth/')) notifyUnauthorized(response);
    const err = new Error(typeof data?.error === 'string' ? data.error : `Request failed (${response.status}).`);
    err.status = response.status;
    err.code = data?.code || '';
    throw err;
  }
  if (data?.error) throw new Error(typeof data.error === 'string' ? data.error : 'Request failed.');
  return data;
}
