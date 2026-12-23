// Exact 1:1 Web port of Android Inkframe's FeedReaderActivity.kt (Essential Daily Reading & RSS/Atom Reader).
import { closeModal, esc, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { observeReading } from '../services/activityClock.js';
import {
  ALL_PILLARS,
  ALL_PRESETS,
  addArticleHighlight,
  cacheOpenArticlesOffline,
  clearReadingHistory,
  deduplicateArticles,
  deleteArticleHighlight,
  exportOpml,
  fetchOpenArticle,
  fetchRemoteFeed,
  findArticleById,
  getFeedsPrefs,
  isFullTextFetchPermitted,
  licenseNoteFor,
  loadArticleHighlights,
  loadFeedSnapshot,
  markAllArticlesRead,
  markArticleRead,
  normalizePillarId,
  parseOpml,
  PILLARS,
  pillarLabel,
  policyBadgeLabel,
  policyForUrl,
  recordReadingHistory,
  refreshSourcesBatch,
  resubscribePreset,
  saveArticleToBooksShelf,
  saveFullArticleBody,
  saveSourceToStore,
  toggleBookmark,
  unsubscribeSource,
  updateFeedsPrefs,
} from '../services/feedsEngine.js';
import { addQuickNote } from '../state.js?v=26';
import { goBack } from '../services/navigation.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';

const PAGE_SIZE = 25;
const FONT_CYCLE = [16, 18, 21, 24];

let activeTab = 'daily'; // 'daily' | 'all' | 'bookmarks' | 'history' | 'sources'
let dailyPillarFilter = null;
let allPillarFilter = null;
let activeSourceFilter = null;
let unreadOnlyInAll = false;
let allSearchQuery = '';
let allPageLimit = PAGE_SIZE;
let optionalSearchQuery = '';

let openArticle = null;
let openArticleHighlights = [];
let snap = null;
let initialLoading = true;
let refreshingInBackground = false;
let statusMessage = '';
let speaking = false;
let stopReadingClock = null;
let mountedRoot = null;
let mountToken = 0;

export function getFeedsContextLabel() {
  if (openArticle) return `${openArticle.feedTitle} · ${openArticle.title}`;
  return 'Daily Reading';
}

export function cleanupFeedsView() {
  stopNarrator();
  stopReadingClock?.();
  stopReadingClock = null;
  mountedRoot = null;
  document.body.classList.remove('feeds-area');
}

function stopNarrator() {
  if (speaking && 'speechSynthesis' in window) {
    try { window.speechSynthesis.cancel(); } catch { /* ignore */ }
  }
  speaking = false;
}

function formatEditionDate(date = new Date()) {
  try {
    return date.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' }).toUpperCase();
  } catch {
    return date.toDateString().toUpperCase();
  }
}

function formatHistoryDate(ms) {
  try {
    const d = new Date(ms);
    const day = d.toLocaleDateString(undefined, { day: 'numeric', month: 'short' });
    const time = d.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit', hour12: false });
    return `${day} · ${time}`;
  } catch {
    return '';
  }
}

function formatReadTimeBadge(article) {
  const m = Math.max(1, Number(article.readMinutes) || 1);
  return article.isFullText ? `${m} min read` : `~${m} min`;
}

function applyBionicToElement(container) {
  const walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT);
  const textNodes = [];
  let node;
  while ((node = walker.nextNode())) {
    if (!node.nodeValue || !node.nodeValue.trim()) continue;
    const parentTag = node.parentElement?.tagName;
    if (parentTag === 'B' || parentTag === 'STRONG' || parentTag === 'CODE' || parentTag === 'PRE') continue;
    textNodes.push(node);
  }
  for (const tn of textNodes) {
    const parts = tn.nodeValue.split(/(\s+)/);
    const frag = document.createDocumentFragment();
    for (const part of parts) {
      if (!part || /^\s+$/.test(part)) {
        frag.appendChild(document.createTextNode(part));
        continue;
      }
      const match = part.match(/^([^A-Za-z0-9]*)([A-Za-z0-9]+)([\s\S]*)$/);
      if (!match || match[2].length < 2) {
        frag.appendChild(document.createTextNode(part));
        continue;
      }
      const [, lead, word, tail] = match;
      if (lead) frag.appendChild(document.createTextNode(lead));
      const cut = word.length <= 3 ? 1 : Math.ceil(word.length * 0.45);
      const b = document.createElement('b');
      b.className = 'feeds-bionic';
      b.textContent = word.slice(0, cut);
      frag.appendChild(b);
      if (cut < word.length) frag.appendChild(document.createTextNode(word.slice(cut)));
      if (tail) frag.appendChild(document.createTextNode(tail));
    }
    tn.parentNode?.replaceChild(frag, tn);
  }
}

function markHighlightsInElement(container, highlights) {
  if (!highlights?.length) return;
  for (const hl of highlights) {
    const needle = (hl.quote || '').trim();
    if (needle.length < 4) continue;
    const walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT);
    let node;
    while ((node = walker.nextNode())) {
      const idx = (node.nodeValue || '').indexOf(needle);
      if (idx >= 0) {
        const range = document.createRange();
        range.setStart(node, idx);
        range.setEnd(node, idx + needle.length);
        const mark = document.createElement('mark');
        mark.className = 'feeds-hl-mark';
        try { range.surroundContents(mark); } catch { /* skip cross-node */ }
        break;
      }
    }
  }
}

export function renderFeedsView(root, params) {
  cleanupFeedsView();
  mountedRoot = root;
  const token = ++mountToken;
  document.body.classList.add('feeds-area');

  const requestedTab = params?.get?.('tab');
  if (requestedTab && ['daily', 'all', 'bookmarks', 'history', 'sources'].includes(requestedTab)) {
    activeTab = requestedTab;
  }
  const requestedArticleId = params?.get?.('article') || null;
  const requestedSource = params?.get?.('source') || null;
  if (requestedSource) {
    activeSourceFilter = requestedSource;
    activeTab = 'all';
  }

  function isMounted() {
    return mountedRoot === root && token === mountToken;
  }

  function setStatus(msg) {
    statusMessage = msg || '';
    const el = root.querySelector('#feeds-status');
    if (el) {
      el.textContent = statusMessage;
      el.hidden = !statusMessage;
    }
  }

  async function reloadSnapshot({ autoRefresh = false, openArticleId = null } = {}) {
    const loaded = await loadFeedSnapshot();
    if (!isMounted()) return;
    snap = loaded;
    initialLoading = false;
    if (openArticleId) {
      const hit = await findArticleById(openArticleId);
      if (hit && isMounted()) {
        await beginReadingArticle(hit);
        return;
      }
    }
    if (!openArticle) paint();
    if (autoRefresh && loaded.prefs.autoRefreshEnabled) {
      const hasArticles = loaded.sources.some((s) => (s.articles || []).length > 0);
      setTimeout(() => {
        if (isMounted()) triggerBackgroundRefresh(!hasArticles);
      }, hasArticles ? 700 : 80);
    }
  }

  async function triggerBackgroundRefresh(forceInitial = false) {
    if (refreshingInBackground || !snap?.sources?.length) return;
    const targets = forceInitial
      ? snap.sources
      : snap.sources.filter((s) => !s.lastRefreshedMs || (Date.now() - s.lastRefreshedMs) >= 30 * 60_000);
    if (!targets.length) return;

    refreshingInBackground = true;
    if (forceInitial) {
      setStatus(`Loading today’s Essential Daily Reading from ${targets.length} sources…`);
      if (!openArticle) paint();
    }
    try {
      await refreshSourcesBatch(snap.sources, {
        force: forceInitial,
        onProgress: async ({ finished, total }) => {
          const fresh = await loadFeedSnapshot();
          if (!isMounted()) return;
          snap = fresh;
          if (finished < total) setStatus(`Loaded ${finished} of ${total} sources…`);
          else setStatus('');
          if (!openArticle) paint();
        },
      });
    } finally {
      refreshingInBackground = false;
      if (isMounted()) {
        snap = await loadFeedSnapshot();
        setStatus('');
        if (!openArticle) paint();
      }
    }
  }

  async function triggerManualRefreshAll() {
    if (!snap?.sources?.length) {
      toast('Subscribe to a feed in Sources first.');
      return;
    }
    if (refreshingInBackground) return;
    refreshingInBackground = true;
    setStatus(`Refreshing ${snap.sources.length} feeds…`);
    if (!openArticle) paint();
    try {
      const res = await refreshSourcesBatch(snap.sources, {
        force: true,
        onProgress: async ({ finished, total }) => {
          const fresh = await loadFeedSnapshot();
          if (!isMounted()) return;
          snap = fresh;
          if (finished < total) setStatus(`Refreshed ${finished} of ${total} sources…`);
          if (!openArticle) paint();
        },
      });
      if (isMounted()) {
        snap = await loadFeedSnapshot();
        toast(`Refreshed ${res.ok} of ${res.total} sources`);
      }
    } finally {
      refreshingInBackground = false;
      if (isMounted()) {
        setStatus('');
        if (!openArticle) paint();
      }
    }
  }

  async function triggerOfflineCache(candidates) {
    if (!candidates?.length) {
      toast('Refresh your edition first to cache articles offline.');
      return;
    }
    setStatus('Saving open-access articles offline…');
    try {
      const res = await cacheOpenArticlesOffline(candidates, ({ index, total }) => {
        if (isMounted()) setStatus(`Saving offline ${index} of ${total}…`);
      });
      if (!isMounted()) return;
      snap = await loadFeedSnapshot();
      setStatus('');
      if (!openArticle) paint();
      if (res.attempted === 0) {
        toast(
          res.alreadyFull > 0
            ? `${res.alreadyFull} full-text articles and all summaries are already saved offline.`
            : 'Summaries are saved offline; subscriber articles open directly on their publisher’s site.',
          3400,
        );
      } else {
        toast(`Saved ${res.cached} open-access articles offline (+ ${res.alreadyFull} already saved).`, 3400);
      }
    } finally {
      if (isMounted()) setStatus('');
    }
  }

  async function beginReadingArticle(article) {
    markArticleRead(article.id);
    await recordReadingHistory(article);
    recordRewardEvent('feed_read');
    const full = (await findArticleById(article.id)) || article;
    openArticleHighlights = await loadArticleHighlights(full.id);
    openArticle = full;
    snap = await loadFeedSnapshot();
    if (!isMounted()) return;
    stopReadingClock?.();
    stopReadingClock = observeReading();
    paint();
    window.scrollTo({ top: 0, behavior: 'instant' });
  }

  function closeArticleReader() {
    stopNarrator();
    stopReadingClock?.();
    stopReadingClock = null;
    openArticle = null;
    openArticleHighlights = [];
    paint();
  }

  function handleBack() {
    if (openArticle) {
      closeArticleReader();
    } else if (activeSourceFilter) {
      activeSourceFilter = null;
      paint();
    } else if (activeTab !== 'daily') {
      activeTab = 'daily';
      paint();
    } else {
      goBack('#/home');
    }
  }

  async function subscribeFeedUrl(rawUrl) {
    setStatus('Fetching feed…');
    try {
      const fetched = await fetchRemoteFeed(rawUrl);
      await saveSourceToStore(fetched);
      snap = await loadFeedSnapshot();
      if (!isMounted()) return;
      setStatus('');
      toast(`Subscribed to ${fetched.title} (${fetched.articles.length} articles)`);
      paint();
    } catch (err) {
      if (!isMounted()) return;
      setStatus('');
      toast(err?.message || 'Could not load feed.', 3400);
    }
  }

  function openAddMenu() {
    openModal({
      title: 'Manage Feeds',
      sheet: true,
      bodyHtml: `
        <button type="button" class="import-row" id="fm-add-url">
          <span class="import-row-icon">${iconSvg('feed', 22)}</span>
          <span><strong>Add feed link</strong><small>Subscribe to any RSS or Atom feed</small></span>
          <span class="import-chevron" aria-hidden="true">›</span>
        </button>
        <button type="button" class="import-row" id="fm-browse">
          <span class="import-row-icon">${iconSvg('search', 22)}</span>
          <span><strong>Browse sources</strong><small>${ALL_PRESETS.length} verified publications across 4 pillars</small></span>
          <span class="import-chevron" aria-hidden="true">›</span>
        </button>
        <button type="button" class="import-row" id="fm-import-opml">
          <span class="import-row-icon">${iconSvg('import', 22)}</span>
          <span><strong>Import feed list</strong><small>Load subscriptions from an exported feed list file</small></span>
          <span class="import-chevron" aria-hidden="true">›</span>
        </button>
        <button type="button" class="import-row" id="fm-export-opml">
          <span class="import-row-icon">${iconSvg('pages', 22)}</span>
          <span><strong>Export feed list</strong><small>Save your ${snap?.sources?.length || 0} active feeds as a backup file</small></span>
          <span class="import-chevron" aria-hidden="true">›</span>
        </button>
      `,
      onMount(slot, close) {
        slot.querySelector('#fm-add-url').onclick = () => { close(); promptAddFeedUrl(); };
        slot.querySelector('#fm-browse').onclick = () => { close(); openCuratedDirectoryModal(); };
        slot.querySelector('#fm-import-opml').onclick = () => { close(); triggerOpmlImportPicker(); };
        slot.querySelector('#fm-export-opml').onclick = () => { close(); triggerOpmlExport(); };
      },
    });
  }

  function promptAddFeedUrl() {
    openModal({
      title: 'Subscribe to feed',
      bodyHtml: `
        <form id="feeds-sub-form" class="cm-form">
          <label>Feed address
            <input class="input" type="url" name="url" placeholder="https://example.com/feed.xml" required autofocus />
          </label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="feeds-sub-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm">Subscribe</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#feeds-sub-cancel').onclick = close;
        slot.querySelector('#feeds-sub-form').onsubmit = (e) => {
          e.preventDefault();
          const url = e.target.elements.url.value.trim();
          if (!url) return;
          close();
          subscribeFeedUrl(url);
        };
      },
    });
  }

  function openCuratedDirectoryModal() {
    let filterQ = '';
    openModal({
      title: 'Curated editorial sources',
      bodyHtml: `
        <input class="input" id="cur-dir-q" placeholder="Filter ${ALL_PRESETS.length} publications…" style="width:100%;margin-bottom:10px" />
        <div id="cur-dir-list" class="cards-stack"></div>
      `,
      onMount(slot, close) {
        const inp = slot.querySelector('#cur-dir-q');
        const listEl = slot.querySelector('#cur-dir-list');
        function renderList() {
          const q = filterQ.trim().toLowerCase();
          const items = ALL_PRESETS.filter((p) => !q || `${p.title} ${p.pillar} ${p.licenseNote}`.toLowerCase().includes(q));
          listEl.innerHTML = items.map((p, idx) => `
            <button type="button" class="settings-row" data-cur-idx="${idx}">
              <div>
                <div class="settings-row-title">${esc(p.title)}</div>
                <div class="settings-row-sub">${esc(pillarLabel(p.pillar))} · ${esc(policyBadgeLabel(p.contentPolicy))}</div>
              </div>
              <span style="color:var(--feeds-accent);font-weight:700">+ Add</span>
            </button>
          `).join('') || '<p style="color:var(--muted);font-size:13px">No matching publications.</p>';
          listEl.querySelectorAll('[data-cur-idx]').forEach((btn) => {
            btn.onclick = () => {
              const p = items[Number(btn.dataset.curIdx)];
              close();
              subscribeFeedUrl(p.feedUrl);
            };
          });
        }
        inp.addEventListener('input', () => { filterQ = inp.value; renderList(); });
        renderList();
      },
    });
  }

  function triggerOpmlExport() {
    const sources = snap?.sources || [];
    if (!sources.length) {
      toast('Subscribe to a feed before exporting your feed list.');
      return;
    }
    const xml = exportOpml(sources);
    const url = URL.createObjectURL(new Blob([xml], { type: 'text/x-opml+xml;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = 'inkframe-daily-reading.opml';
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    toast(`Exported ${sources.length} feeds to your feed list.`);
  }

  function triggerOpmlImportPicker() {
    const picker = document.createElement('input');
    picker.type = 'file';
    picker.accept = '.opml,.xml,text/xml,application/xml';
    picker.onchange = async () => {
      const file = picker.files?.[0];
      if (!file) return;
      setStatus('Importing feed list…');
      try {
        const xml = await file.text();
        const entries = parseOpml(xml);
        if (!entries.length) throw new Error('No feeds found in that file.');
        let count = 0;
        for (const entry of entries.slice(0, 30)) {
          try {
            const loaded = await fetchRemoteFeed(entry.feedUrl);
            await saveSourceToStore(loaded);
          } catch {
            await saveSourceToStore({
              feedUrl: entry.feedUrl,
              title: entry.title,
              siteUrl: '',
              description: '',
              lastRefreshedMs: 0,
              articles: [],
              pillar: 'custom',
              contentPolicy: 'publisher_excerpt',
              licenseNote: licenseNoteFor(entry.feedUrl),
              lastError: '',
              isPreloaded: false,
              subscribed: true,
            });
          }
          count++;
        }
        snap = await loadFeedSnapshot();
        if (!isMounted()) return;
        setStatus('');
        toast(`Imported ${count} feeds from feed list.`);
        paint();
      } catch (err) {
        if (isMounted()) {
          setStatus('');
          toast(err?.message || 'Feed list import failed.', 3400);
        }
      }
    };
    picker.click();
  }

  function openBackupDialog() {
    openModal({
      title: 'Feed List Backup',
      bodyHtml: `
        <div class="cards-stack">
          <button type="button" class="settings-row" id="bk-imp">
            <div><div class="settings-row-title">Import feed list</div><div class="settings-row-sub">Add feeds from a saved backup file</div></div>
            <span style="color:var(--feeds-accent);font-weight:700">›</span>
          </button>
          <button type="button" class="settings-row" id="bk-exp">
            <div><div class="settings-row-title">Export feed list</div><div class="settings-row-sub">Download all ${snap?.sources?.length || 0} subscribed feeds</div></div>
            <span style="color:var(--feeds-accent);font-weight:700">›</span>
          </button>
        </div>
      `,
      onMount(slot, close) {
        slot.querySelector('#bk-imp').onclick = () => { close(); triggerOpmlImportPicker(); };
        slot.querySelector('#bk-exp').onclick = () => { close(); triggerOpmlExport(); };
      },
    });
  }

  function renderEditorialCardHtml(article, idx, { isHero = false, isBookmarked = false, isRead = false } = {}) {
    const pLabel = pillarLabel(article.pillar);
    const eyebrow = [
      article.feedTitle,
      pLabel !== 'Custom' ? pLabel : '',
      article.pubDate || '',
      formatReadTimeBadge(article),
    ].filter(Boolean).join(' · ');

    const modeTag = article.isFullText
      ? 'Full text · Offline ready'
      : policyForUrl(article.feedUrl) === 'open_full_text'
        ? 'Open essay · Reader available'
        : 'Summary · Opens on publisher ↗';

    const thumbHtml = article.thumbnailUrl
      ? (isHero
        ? `<div class="feeds-hero-media"><img src="${esc(article.thumbnailUrl)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.parentElement.remove()" /></div>`
        : `<div class="feeds-thumb-box"><img src="${esc(article.thumbnailUrl)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.parentElement.remove()" /></div>`)
      : '';

    return `
      <article class="feeds-card ${isHero ? 'hero' : ''} ${isRead ? 'is-read' : ''}" data-open-art="${idx}">
        ${isHero ? thumbHtml : ''}
        <div class="feeds-card-body-row">
          <div class="feeds-card-text">
            <div class="feeds-eyebrow">${esc(eyebrow)}</div>
            <h3 class="feeds-card-title"><button type="button" class="feeds-card-title-btn" data-open-art-btn="${idx}">${esc(article.title)}</button></h3>
            ${article.excerpt ? `<p class="feeds-card-excerpt">${esc(article.excerpt)}</p>` : ''}
          </div>
          ${!isHero ? thumbHtml : ''}
        </div>
        <div class="feeds-card-foot">
          <span class="feeds-mode-tag">${esc(modeTag)}</span>
          ${isRead ? '<span class="feeds-read-tag">Read</span>' : ''}
          <button type="button" class="feeds-save-btn ${isBookmarked ? 'saved' : ''}" data-save-art="${idx}" aria-pressed="${isBookmarked}">
            ${isBookmarked ? '★ Saved' : '☆ Save'}
          </button>
        </div>
      </article>
    `;
  }

  function renderNoSourcesHtml() {
    return `
      <section class="feeds-empty-card">
        <h3>No active feed subscriptions</h3>
        <p>Restore the Essential Daily Reading collection in Sources or paste any custom RSS/Atom feed link.</p>
        <div class="feeds-empty-actions">
          <button type="button" class="feeds-btn-primary" id="feeds-empty-sources">Manage Sources</button>
          <button type="button" class="feeds-btn-bg" id="feeds-empty-add">Add feed link</button>
        </div>
      </section>
    `;
  }

  function renderDailyTabHtml(visibleArticles) {
    if (initialLoading || !snap) {
      return `
        <section class="feeds-masthead">
          <div class="feeds-masthead-top">
            <span class="feeds-date">${esc(formatEditionDate())}</span>
          </div>
          <h2 class="feeds-masthead-title">Essential Daily Reading</h2>
          <p class="feeds-masthead-sub">Preparing today’s curated edition…</p>
        </section>
      `;
    }
    const sources = snap.sources;
    const fullEdition = snap.dailyEdition;
    const bookmarkedIds = snap.bookmarkedIds;
    const readIds = snap.readIds;

    const editionPill = fullEdition.length
      ? `${fullEdition.length} curated reads`
      : refreshingInBackground
        ? 'Refreshing…'
        : `${sources.length} sources`;

    const pillarsCovered = [...new Set(fullEdition.map((a) => pillarLabel(a.pillar)))].join(' · ');
    const subtitle = pillarsCovered
      ? `Today’s top stories across ${pillarsCovered}.`
      : 'Today’s top reads across Science, Ideas, Technology & World.';

    const pillarChips = [{ id: null, label: 'All Pillars' }, ...PILLARS];

    let bodyHtml = '';
    if (!sources.length) {
      bodyHtml = renderNoSourcesHtml();
    } else if (!visibleArticles.length) {
      const emptyMsg = refreshingInBackground
        ? `Importing real articles from your ${sources.length} subscribed publications…`
        : dailyPillarFilter
          ? `No articles fetched yet for ${pillarLabel(dailyPillarFilter)}. Tap Refresh above.`
          : 'Tap Refresh above to import today’s real articles from your sources.';
      bodyHtml = `<div class="feeds-empty-card"><p style="margin:0">${esc(emptyMsg)}</p></div>`;
    } else {
      bodyHtml = visibleArticles.map((art, i) => renderEditorialCardHtml(art, i, {
        isHero: i === 0,
        isBookmarked: bookmarkedIds.has(art.id),
        isRead: readIds.has(art.id),
      })).join('') + `
        <p class="feeds-disclaimer">
          Every headline, summary, and thumbnail comes directly from its publisher’s official RSS/Atom feed. Full-text reading is enabled only where legally provided; other articles open directly on the publisher’s site.
        </p>
      `;
    }

    return `
      <section class="feeds-masthead">
        <div class="feeds-masthead-top">
          <span class="feeds-date">${esc(formatEditionDate())}</span>
          <span class="feeds-edition-pill">${esc(editionPill)}</span>
        </div>
        <h2 class="feeds-masthead-title">Essential Daily Reading</h2>
        <p class="feeds-masthead-sub">${esc(subtitle)}</p>
        <div class="feeds-masthead-actions">
          <button type="button" class="feeds-btn-primary" id="fd-refresh" ${refreshingInBackground ? 'disabled' : ''}>${refreshingInBackground ? 'Updating…' : 'Refresh'}</button>
          <button type="button" class="feeds-btn-bg" id="fd-save-offline">Save offline</button>
          <button type="button" class="feeds-btn-bg accent-text" id="fd-go-sources">Sources</button>
        </div>
      </section>

      <div class="feeds-pillar-row" role="group" aria-label="Filter by pillar">
        ${pillarChips.map((p) => `
          <button type="button" class="feeds-pill-chip ${dailyPillarFilter === p.id ? 'active' : ''}" data-daily-pillar="${p.id || ''}" aria-pressed="${dailyPillarFilter === p.id}">${esc(p.label)}</button>
        `).join('')}
      </div>

      ${bodyHtml}
    `;
  }

  function computeDailyVisible() {
    if (!snap) return [];
    if (!dailyPillarFilter) return snap.dailyEdition;
    const fromEdition = snap.dailyEdition.filter((a) => normalizePillarId(a.pillar) === dailyPillarFilter);
    if (fromEdition.length >= 4) return fromEdition;
    return deduplicateArticles(
      snap.allArticles.filter((a) => normalizePillarId(a.pillar) === dailyPillarFilter),
    ).slice(0, 12);
  }

  function computeAllVisible() {
    if (!snap) return { list: [], total: 0 };
    const q = allSearchQuery.trim().toLowerCase();
    const filteredSources = snap.sources
      .filter((s) => !activeSourceFilter || s.feedUrl === activeSourceFilter)
      .filter((s) => !allPillarFilter || normalizePillarId(s.pillar) === allPillarFilter);
    const deduped = deduplicateArticles(filteredSources.flatMap((s) => s.articles || []))
      .filter((a) => !unreadOnlyInAll || !snap.readIds.has(a.id))
      .filter((a) => !q || `${a.title} ${a.feedTitle} ${a.excerpt}`.toLowerCase().includes(q))
      .sort((a, b) => (b.pubEpochMs || 0) - (a.pubEpochMs || 0));
    return { list: deduped.slice(0, allPageLimit), total: deduped.length };
  }

  function renderAllFeedsTabHtml(visible, total) {
    if (!snap?.sources?.length) return renderNoSourcesHtml();
    const filterPills = [
      { url: null, pillar: null, label: 'All' },
      ...PILLARS.map((p) => ({ url: null, pillar: p.id, label: p.label })),
      ...snap.sources.map((s) => ({ url: s.feedUrl, pillar: null, label: s.title })),
    ];

    const listHtml = !visible.length
      ? `<p class="feeds-muted-note">${allSearchQuery ? `No articles matched “${esc(allSearchQuery)}”.` : 'No articles here yet. Tap Refresh to pull the latest publisher feeds.'}</p>`
      : visible.map((art, i) => renderEditorialCardHtml(art, i, {
        isHero: false,
        isBookmarked: snap.bookmarkedIds.has(art.id),
        isRead: snap.readIds.has(art.id),
      })).join('')
      + (total > visible.length
        ? `<button type="button" class="feeds-load-more" id="fd-load-more">Load more articles (${total - visible.length} remaining)</button>`
        : '');

    return `
      <form class="feeds-search-row" id="fd-all-search-form">
        <input class="feeds-search-input" id="fd-all-q" type="search" value="${esc(allSearchQuery)}" placeholder="Search articles, topics, publications…" aria-label="Search articles" />
        <button type="submit" class="feeds-btn-primary compact" id="fd-all-q-btn">${allSearchQuery ? 'Clear' : 'Filter'}</button>
      </form>

      <div class="feeds-action-row">
        <button type="button" class="feeds-btn-surface accent-text" id="fd-all-refresh">Refresh</button>
        <button type="button" class="feeds-btn-surface ${unreadOnlyInAll ? 'active' : ''}" id="fd-all-unread" aria-pressed="${unreadOnlyInAll}">${unreadOnlyInAll ? 'Unread only ✓' : 'All articles'}</button>
        <button type="button" class="feeds-btn-surface" id="fd-all-mark-read">Mark read</button>
      </div>

      <div class="feeds-pillar-row" role="group" aria-label="Filter by pillar or publication">
        ${filterPills.map((fp, idx) => {
          const on = (fp.url && activeSourceFilter === fp.url)
            || (!fp.url && fp.pillar && !activeSourceFilter && allPillarFilter === fp.pillar)
            || (!fp.url && !fp.pillar && !activeSourceFilter && !allPillarFilter);
          return `<button type="button" class="feeds-pill-chip compact ${on ? 'active' : ''}" data-all-chip="${idx}" aria-pressed="${on}">${esc(fp.label)}</button>`;
        }).join('')}
      </div>

      ${listHtml}
    `;
  }

  function renderBookmarksTabHtml() {
    const saved = snap?.bookmarks || [];
    return `
      <div class="feeds-section-head">
        <h2>Bookmarked Articles (${saved.length})</h2>
        ${saved.length ? '<button type="button" class="feeds-text-btn" id="fd-bm-offline">Save offline</button>' : ''}
      </div>
      ${saved.length
        ? saved.map((art, i) => renderEditorialCardHtml(art, i, {
          isHero: false,
          isBookmarked: true,
          isRead: snap.readIds.has(art.id),
        })).join('')
        : '<p class="feeds-muted-note">Tap ☆ Save on any article to bookmark it here. Bookmarks stay saved even if you unsubscribe from a source.</p>'}
    `;
  }

  function renderHistoryTabHtml() {
    const history = snap?.history || [];
    return `
      <div class="feeds-section-head">
        <h2>Reading History</h2>
        ${history.length ? '<button type="button" class="feeds-text-btn" id="fd-hist-clear">Clear</button>' : ''}
      </div>
      ${history.length
        ? history.map((entry, idx) => `
          <button type="button" class="feeds-history-row" data-open-hist="${idx}">
            ${entry.thumbnailUrl ? `<span class="feeds-hist-thumb"><img src="${esc(entry.thumbnailUrl)}" alt="" referrerpolicy="no-referrer" onerror="this.parentElement.remove()" /></span>` : ''}
            <span class="feeds-hist-copy">
              <span class="feeds-eyebrow">${esc(entry.feedTitle)} · ${esc(pillarLabel(entry.pillar))}</span>
              <span class="feeds-hist-title">${esc(entry.title)}</span>
              <span class="feeds-hist-meta">${esc(formatHistoryDate(entry.readAtMs))} · ~${Math.max(1, Number(entry.readMinutes) || 1)} min</span>
            </span>
          </button>
        `).join('')
        : '<p class="feeds-muted-note">Articles you open from Essential Daily Reading or any RSS feed will appear here chronologically.</p>'}
    `;
  }

  function renderSourcesTabHtml() {
    const sources = snap?.sources || [];
    const autoOn = snap?.prefs?.autoRefreshEnabled !== false;
    const grouped = new Map(ALL_PILLARS.map((p) => [p.id, []]));
    for (const s of sources) {
      const pid = normalizePillarId(s.pillar);
      (grouped.get(pid) || grouped.get('custom')).push(s);
    }

    const activeSections = [];
    for (const p of ALL_PILLARS) {
      const list = grouped.get(p.id) || [];
      if (!list.length) continue;
      activeSections.push(`
        <div class="feeds-group-label">${esc(p.label.toUpperCase())} (${list.length})</div>
        ${list.map((src) => {
          const unread = (src.articles || []).filter((a) => !snap.readIds.has(a.id)).length;
          return `
            <div class="feeds-source-card" data-filter-src="${esc(src.feedUrl)}">
              <div class="feeds-source-top">
                <button type="button" class="feeds-source-title-btn" data-filter-src-btn="${esc(src.feedUrl)}">${esc(src.title)}</button>
                <button type="button" class="feeds-unsub-btn" data-unsub-src="${esc(src.feedUrl)}">Unsubscribe</button>
              </div>
              <div class="feeds-source-stats">${(src.articles || []).length} articles · ${unread} unread · ${esc(policyBadgeLabel(src.contentPolicy))}</div>
              ${src.licenseNote ? `<div class="feeds-source-note">${esc(src.licenseNote)}</div>` : ''}
              ${src.lastError ? `
                <div class="feeds-source-err">
                  <span>${esc(src.lastError)}</span>
                  ${src.siteUrl ? `<a href="${esc(src.siteUrl)}" target="_blank" rel="noopener noreferrer" data-stop-prop>Visit site ↗</a>` : ''}
                </div>
              ` : ''}
            </div>
          `;
        }).join('')}
      `);
    }

    const removed = snap?.removedPreloaded || [];
    const removedHtml = removed.length ? `
      <div class="feeds-group-label">REMOVED ESSENTIAL SOURCES (TAP TO RESTORE)</div>
      ${removed.map((p, idx) => `
        <button type="button" class="feeds-preset-row" data-restore-pre="${idx}">
          <div>
            <strong>${esc(p.title)}</strong>
            <small>${esc(pillarLabel(p.pillar))} · ${esc(policyBadgeLabel(p.contentPolicy))}</small>
          </div>
          <span class="feeds-restore-cta">+ Restore</span>
        </button>
      `).join('')}
    ` : '';

    const extrasAll = snap?.optionalExtras || [];
    const optQ = optionalSearchQuery.trim().toLowerCase();
    const extras = extrasAll.filter((p) => !optQ || `${p.title} ${p.pillar} ${p.licenseNote}`.toLowerCase().includes(optQ));
    const extrasHtml = extrasAll.length ? `
      <div class="feeds-group-label">MORE CURATED EDITORIAL SOURCES (${extrasAll.length})</div>
      <input class="feeds-search-input" id="fd-opt-q" type="search" value="${esc(optionalSearchQuery)}" placeholder="Filter curated publications…" style="margin-bottom:8px" />
      ${extras.map((p, idx) => `
        <div class="feeds-preset-row" data-add-extra="${idx}" tabindex="0" role="button">
          <div>
            <strong>${esc(p.title)}</strong>
            <small>${esc(pillarLabel(p.pillar))} · ${esc(p.licenseNote)}</small>
          </div>
          <span class="feeds-add-pill">+ Add</span>
        </div>
      `).join('') || '<p class="feeds-muted-note">No matching publications.</p>'}
    ` : '';

    return `
      <div class="feeds-action-row">
        <button type="button" class="feeds-btn-primary compact" id="fd-src-refresh" style="flex:1">Refresh all</button>
        <button type="button" class="feeds-btn-surface" id="fd-src-auto" aria-pressed="${autoOn}" style="flex:1">${autoOn ? 'Auto-update' : 'Paused'}</button>
        <button type="button" class="feeds-btn-surface accent-text" id="fd-src-backup" style="flex:0.75">Backup</button>
      </div>
      ${activeSections.join('') || renderNoSourcesHtml()}
      ${removedHtml}
      ${extrasHtml}
    `;
  }

  function renderArticleReaderHtml(article) {
    const starred = snap?.bookmarkedIds?.has(article.id) || false;
    const src = snap?.sources?.find((s) => s.feedUrl === article.feedUrl);
    const policy = src?.contentPolicy || policyForUrl(article.feedUrl);
    const licenseText = src?.licenseNote || licenseNoteFor(article.feedUrl, article.link);
    const hasHttpLink = /^https?:\/\//i.test(article.link || '');
    const canFetchOpen = !article.isFullText && hasHttpLink && isFullTextFetchPermitted(article.link, policy);
    const p = getFeedsPrefs();
    const bionicOn = Boolean(article.isFullText && p.bionic);
    const fontSize = FONT_CYCLE.includes(p.fontSize) ? p.fontSize : 18;

    const byline = [
      article.author ? `By ${article.author}` : '',
      article.pubDate || '',
      formatReadTimeBadge(article),
    ].filter(Boolean).join(' · ');

    const bodyContent = article.isFullText
      ? (article.contentHtml || `<p>${esc(article.excerpt)}</p>`)
      : `<p>${esc(article.excerpt || 'Open the publisher’s page below to read this article in full.')}</p>`;

    const highlightsHtml = openArticleHighlights.length ? `
      <section class="feeds-highlights-box">
        <h4>Saved Highlights (${openArticleHighlights.length})</h4>
        ${openArticleHighlights.map((hl) => `
          <div class="feeds-hl-card">
            <blockquote>“${esc(hl.quote)}”</blockquote>
            ${hl.note ? `<p class="feeds-hl-note">${esc(hl.note)}</p>` : ''}
            <button type="button" class="feeds-text-btn" data-del-hl="${esc(hl.id)}">Remove</button>
          </div>
        `).join('')}
      </section>
    ` : '';

    const bottomCtaHtml = hasHttpLink
      ? (!article.isFullText ? `
        <section class="feeds-publisher-cta">
          <p>${canFetchOpen
            ? `Publisher RSS provides an excerpt. Read the open full article in Inkframe or visit ${esc(article.feedTitle)} directly.`
            : `${esc(article.feedTitle)} distributes RSS summaries only. Inkframe respects publisher copyright and opens the original article directly.`}</p>
          <a class="feeds-btn-primary full" href="${esc(article.link)}" target="_blank" rel="noopener noreferrer">Read Full Article on ${esc(article.feedTitle)} ↗</a>
          ${canFetchOpen ? '<button type="button" class="feeds-btn-bg full accent-text" id="fd-cta-load-open">Load Open Reader View (Offline Cache)</button>' : ''}
        </section>
      ` : `
        <div class="feeds-original-footer">
          <a href="${esc(article.link)}" target="_blank" rel="noopener noreferrer">Open original article on ${esc(article.feedTitle)} ↗</a>
        </div>
      `)
      : '';

    return `
      <div class="feeds-reader">
        <div class="feeds-reader-strip" role="toolbar" aria-label="Article actions">
          <button type="button" class="feeds-reader-pill ${starred ? 'active' : ''}" id="fd-rd-bm" aria-pressed="${starred}">${starred ? '★ Saved' : '☆ Bookmark'}</button>
          ${canFetchOpen ? '<button type="button" class="feeds-reader-pill" id="fd-rd-open-full">Full open text</button>' : ''}
          ${hasHttpLink ? `<a class="feeds-reader-pill ${!article.isFullText ? 'active' : ''}" href="${esc(article.link)}" target="_blank" rel="noopener noreferrer">Original ↗</a>` : ''}
          ${article.isFullText && 'speechSynthesis' in window ? `<button type="button" class="feeds-reader-pill ${speaking ? 'active' : ''}" id="fd-rd-listen" aria-pressed="${speaking}">${speaking ? '■ Stop' : '🔊 Listen'}</button>` : ''}
          ${article.isFullText ? '<button type="button" class="feeds-reader-pill" id="fd-rd-epub">→ Books</button>' : ''}
          ${article.isFullText ? `<button type="button" class="feeds-reader-pill ${bionicOn ? 'active' : ''}" id="fd-rd-bionic" aria-pressed="${bionicOn}">${bionicOn ? 'Bionic ✓' : 'Bionic'}</button>` : ''}
          <button type="button" class="feeds-reader-pill" id="fd-rd-font" title="Cycle text size (${fontSize}px)">A±</button>
        </div>

        <div class="feeds-selection-bar" id="fd-sel-bar" hidden>
          <span class="feeds-sel-hint">Selection</span>
          <button type="button" class="feeds-reader-pill active" id="fd-sel-hl">Highlight</button>
          <button type="button" class="feeds-reader-pill" id="fd-sel-note">Add note</button>
        </div>

        ${article.thumbnailUrl ? `<div class="feeds-reader-hero"><img src="${esc(article.thumbnailUrl)}" alt="" referrerpolicy="no-referrer" onerror="this.parentElement.remove()" /></div>` : ''}

        <div class="feeds-eyebrow">${esc(article.feedTitle)} · ${esc(pillarLabel(article.pillar))}</div>
        <h2 class="feeds-reader-title">${esc(article.title)}</h2>
        ${byline ? `<div class="feeds-reader-byline">${esc(byline)}</div>` : ''}
        <div class="feeds-license-box">${esc(licenseText)}</div>

        <div class="feeds-reader-body" id="feeds-article-body" style="font-size:${fontSize}px">${bodyContent}</div>

        ${highlightsHtml}
        ${bottomCtaHtml}
      </div>
    `;
  }

  async function handleFetchFullOpen(article) {
    const src = snap?.sources?.find((s) => s.feedUrl === article.feedUrl);
    const policy = src?.contentPolicy || policyForUrl(article.feedUrl);
    setStatus(`Loading open-access article from ${article.feedTitle}…`);
    try {
      const extracted = await fetchOpenArticle(article, policy);
      const updated = await saveFullArticleBody(article, extracted.bodyHtml, extracted.readMinutes, extracted.wordCount);
      if (!isMounted()) return;
      snap = await loadFeedSnapshot();
      openArticle = updated;
      setStatus('');
      recordRewardEvent('open_full_text');
      toast(`Cached open full article (${extracted.wordCount} words)`);
      paint();
    } catch (err) {
      if (!isMounted()) return;
      setStatus('');
      if (err?.message === 'RESTRICTED_BY_PUBLISHER') {
        toast('Publisher restricts reader caching — opening original article.', 3200);
      } else {
        toast(err?.message || 'Could not load open article — opening publisher site.', 3200);
      }
      if (/^https?:\/\//i.test(article.link || '')) {
        window.open(article.link, '_blank', 'noopener,noreferrer');
      }
    }
  }

  function paint() {
    if (!isMounted()) return;
    const sources = snap?.sources || [];
    const bmCount = snap?.bookmarks?.length || 0;
    const headerTitle = openArticle
      ? openArticle.feedTitle
      : activeTab === 'daily'
        ? 'Daily Reading'
        : activeSourceFilter
          ? (sources.find((s) => s.feedUrl === activeSourceFilter)?.title || 'Feeds')
          : 'Feeds';

    const tabs = [
      { id: 'daily', label: 'Daily' },
      { id: 'all', label: 'All Feeds' },
      { id: 'bookmarks', label: bmCount > 0 ? `Bookmarks (${bmCount})` : 'Bookmarks' },
      { id: 'history', label: 'History' },
      { id: 'sources', label: `Sources (${sources.length})` },
    ];

    let bodyHtml = '';
    let visibleCards = [];
    let allMeta = null;

    if (openArticle) {
      bodyHtml = renderArticleReaderHtml(openArticle);
    } else if (activeTab === 'daily') {
      visibleCards = computeDailyVisible();
      bodyHtml = renderDailyTabHtml(visibleCards);
    } else if (activeTab === 'all') {
      allMeta = computeAllVisible();
      visibleCards = allMeta.list;
      bodyHtml = renderAllFeedsTabHtml(allMeta.list, allMeta.total);
    } else if (activeTab === 'bookmarks') {
      visibleCards = snap?.bookmarks || [];
      bodyHtml = renderBookmarksTabHtml();
    } else if (activeTab === 'history') {
      bodyHtml = renderHistoryTabHtml();
    } else if (activeTab === 'sources') {
      bodyHtml = renderSourcesTabHtml();
    }

    root.innerHTML = `
      <section class="feeds-screen">
        <header class="feeds-header">
          <button type="button" class="feeds-back-btn" id="feeds-back" aria-label="Back">${iconSvg('back', 22)}</button>
          <h1 class="feeds-header-title">${esc(headerTitle)}</h1>
          <button type="button" class="feeds-add-btn" id="feeds-add">+ Add</button>
        </header>

        <div class="feeds-status" id="feeds-status" role="status" aria-live="polite" ${statusMessage ? '' : 'hidden'}>${esc(statusMessage)}</div>

        ${openArticle ? '' : `
          <nav class="feeds-tabs" aria-label="Feeds sections">
            ${tabs.map((t) => `
              <button type="button" class="feeds-tab-btn ${activeTab === t.id ? 'active' : ''}" data-feeds-tab="${t.id}" aria-pressed="${activeTab === t.id}">${esc(t.label)}</button>
            `).join('')}
          </nav>
        `}

        <div class="feeds-content">${bodyHtml}</div>
      </section>
    `;

    root.querySelector('#feeds-back')?.addEventListener('click', handleBack);
    root.querySelector('#feeds-add')?.addEventListener('click', openAddMenu);

    root.querySelectorAll('[data-feeds-tab]').forEach((btn) => {
      btn.onclick = () => {
        const next = btn.dataset.feedsTab;
        if (next === activeTab) return;
        activeTab = next;
        if (next !== 'all') activeSourceFilter = null;
        allPageLimit = PAGE_SIZE;
        paint();
        window.scrollTo({ top: 0, behavior: 'instant' });
      };
    });

    // Empty-state buttons
    root.querySelector('#feeds-empty-sources')?.addEventListener('click', () => { activeTab = 'sources'; paint(); });
    root.querySelector('#feeds-empty-add')?.addEventListener('click', promptAddFeedUrl);

    // Article cards (shared across Daily, All Feeds, Bookmarks)
    if (visibleCards.length && !openArticle) {
      root.querySelectorAll('[data-open-art]').forEach((card) => {
        const idx = Number(card.dataset.openArt);
        const art = visibleCards[idx];
        const open = () => beginReadingArticle(art);
        card.addEventListener('click', (e) => {
          if (e.target.closest('[data-save-art]')) return;
          open();
        });
      });
      root.querySelectorAll('[data-save-art]').forEach((btn) => {
        btn.addEventListener('click', async (e) => {
          e.stopPropagation();
          const art = visibleCards[Number(btn.dataset.saveArt)];
          const savedNow = await toggleBookmark(art);
          snap = await loadFeedSnapshot();
          if (savedNow) recordRewardEvent('bookmark');
          toast(savedNow ? 'Saved to Bookmarks' : 'Removed from Bookmarks');
          paint();
        });
      });
    }

    // Tab-specific bindings
    if (!openArticle && activeTab === 'daily') {
      root.querySelector('#fd-refresh')?.addEventListener('click', triggerManualRefreshAll);
      root.querySelector('#fd-save-offline')?.addEventListener('click', () => triggerOfflineCache(snap?.dailyEdition || []));
      root.querySelector('#fd-go-sources')?.addEventListener('click', () => { activeTab = 'sources'; paint(); });
      root.querySelectorAll('[data-daily-pillar]').forEach((b) => {
        b.onclick = () => {
          dailyPillarFilter = b.dataset.dailyPillar || null;
          paint();
        };
      });
    } else if (!openArticle && activeTab === 'all') {
      const form = root.querySelector('#fd-all-search-form');
      const input = root.querySelector('#fd-all-q');
      form?.addEventListener('submit', (e) => {
        e.preventDefault();
        if (allSearchQuery && input.value.trim() === allSearchQuery) {
          allSearchQuery = '';
        } else {
          allSearchQuery = input.value.trim();
        }
        allPageLimit = PAGE_SIZE;
        paint();
      });
      root.querySelector('#fd-all-refresh')?.addEventListener('click', triggerManualRefreshAll);
      root.querySelector('#fd-all-unread')?.addEventListener('click', () => {
        unreadOnlyInAll = !unreadOnlyInAll;
        allPageLimit = PAGE_SIZE;
        paint();
      });
      root.querySelector('#fd-all-mark-read')?.addEventListener('click', async () => {
        await markAllArticlesRead(activeSourceFilter);
        snap = await loadFeedSnapshot();
        toast('Marked articles as read');
        paint();
      });
      const filterPills = [
        { url: null, pillar: null },
        ...PILLARS.map((p) => ({ url: null, pillar: p.id })),
        ...(snap?.sources || []).map((s) => ({ url: s.feedUrl, pillar: null })),
      ];
      root.querySelectorAll('[data-all-chip]').forEach((b) => {
        b.onclick = () => {
          const picked = filterPills[Number(b.dataset.allChip)];
          activeSourceFilter = picked.url;
          allPillarFilter = picked.pillar;
          allPageLimit = PAGE_SIZE;
          paint();
        };
      });
      root.querySelector('#fd-load-more')?.addEventListener('click', () => {
        const y = window.scrollY;
        allPageLimit += PAGE_SIZE;
        paint();
        window.scrollTo({ top: y, behavior: 'instant' });
      });
    } else if (!openArticle && activeTab === 'bookmarks') {
      root.querySelector('#fd-bm-offline')?.addEventListener('click', () => triggerOfflineCache(snap?.bookmarks || []));
    } else if (!openArticle && activeTab === 'history') {
      root.querySelector('#fd-hist-clear')?.addEventListener('click', () => {
        openModal({
          title: 'Clear reading history?',
          bodyHtml: `
            <p style="margin:0 0 14px;color:var(--muted);font-size:14px">This clears your recent chronological reading history. Bookmarks remain saved.</p>
            <div style="display:flex;justify-content:flex-end;gap:8px">
              <button type="button" class="btn btn-secondary btn-sm" id="hc-cancel">Cancel</button>
              <button type="button" class="btn btn-primary btn-sm" id="hc-ok">Clear</button>
            </div>
          `,
          onMount(slot, close) {
            slot.querySelector('#hc-cancel').onclick = close;
            slot.querySelector('#hc-ok').onclick = async () => {
              close();
              await clearReadingHistory();
              snap = await loadFeedSnapshot();
              toast('Reading history cleared');
              paint();
            };
          },
        });
      });
      const history = snap?.history || [];
      root.querySelectorAll('[data-open-hist]').forEach((btn) => {
        btn.onclick = async () => {
          const entry = history[Number(btn.dataset.openHist)];
          const found = await findArticleById(entry.articleId);
          if (found) await beginReadingArticle(found);
          else if (/^https?:\/\//i.test(entry.link || '')) window.open(entry.link, '_blank', 'noopener,noreferrer');
        };
      });
    } else if (!openArticle && activeTab === 'sources') {
      root.querySelector('#fd-src-refresh')?.addEventListener('click', triggerManualRefreshAll);
      root.querySelector('#fd-src-auto')?.addEventListener('click', async () => {
        const next = !(snap?.prefs?.autoRefreshEnabled !== false);
        updateFeedsPrefs({ autoRefreshEnabled: next });
        snap = await loadFeedSnapshot();
        toast(next ? 'Automatic updates on' : 'Automatic updates paused');
        paint();
      });
      root.querySelector('#fd-src-backup')?.addEventListener('click', openBackupDialog);
      root.querySelectorAll('[data-stop-prop]').forEach((a) => a.addEventListener('click', (e) => e.stopPropagation()));
      root.querySelectorAll('[data-filter-src]').forEach((card) => {
        const url = card.dataset.filterSrc;
        const jump = () => {
          activeSourceFilter = url;
          allPillarFilter = null;
          activeTab = 'all';
          paint();
        };
        card.addEventListener('click', (e) => {
          if (e.target.closest('[data-unsub-src], a')) return;
          jump();
        });
      });
      root.querySelectorAll('[data-unsub-src]').forEach((btn) => {
        btn.addEventListener('click', (e) => {
          e.stopPropagation();
          const url = btn.dataset.unsubSrc;
          const src = snap?.sources?.find((s) => s.feedUrl === url);
          openModal({
            title: `Unsubscribe from ${src?.title || 'feed'}?`,
            bodyHtml: `
              <p style="margin:0 0 14px;color:var(--muted);font-size:14px">Your bookmarked articles stay saved. You can restore this source anytime from Sources.</p>
              <div style="display:flex;justify-content:flex-end;gap:8px">
                <button type="button" class="btn btn-secondary btn-sm" id="unsub-no">Cancel</button>
                <button type="button" class="btn btn-primary btn-sm" id="unsub-yes">Unsubscribe</button>
              </div>
            `,
            onMount(slot, close) {
              slot.querySelector('#unsub-no').onclick = close;
              slot.querySelector('#unsub-yes').onclick = async () => {
                close();
                await unsubscribeSource(url);
                snap = await loadFeedSnapshot();
                toast(`Unsubscribed from ${src?.title || 'source'}`);
                paint();
              };
            },
          });
        });
      });
      const removed = snap?.removedPreloaded || [];
      root.querySelectorAll('[data-restore-pre]').forEach((btn) => {
        btn.onclick = async () => {
          const preset = removed[Number(btn.dataset.restorePre)];
          await resubscribePreset(preset);
          snap = await loadFeedSnapshot();
          paint();
          await subscribeFeedUrl(preset.feedUrl);
        };
      });
      const optInput = root.querySelector('#fd-opt-q');
      optInput?.addEventListener('input', () => {
        optionalSearchQuery = optInput.value;
        paint();
        const nextInp = root.querySelector('#fd-opt-q');
        if (nextInp) {
          nextInp.focus();
          nextInp.selectionStart = nextInp.selectionEnd = nextInp.value.length;
        }
      });
      const extrasAll = snap?.optionalExtras || [];
      const optQ = optionalSearchQuery.trim().toLowerCase();
      const extras = extrasAll.filter((p) => !optQ || `${p.title} ${p.pillar} ${p.licenseNote}`.toLowerCase().includes(optQ));
      root.querySelectorAll('[data-add-extra]').forEach((row) => {
        const preset = extras[Number(row.dataset.addExtra)];
        const addIt = async () => {
          await resubscribePreset(preset);
          snap = await loadFeedSnapshot();
          paint();
          await subscribeFeedUrl(preset.feedUrl);
        };
        row.addEventListener('click', addIt);
        row.addEventListener('keydown', (e) => {
          if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); addIt(); }
        });
      });
    } else if (openArticle) {
      const art = openArticle;
      const bodyEl = root.querySelector('#feeds-article-body');
      const p = getFeedsPrefs();
      if (bodyEl) {
        // Avoid duplicating the lead thumbnail when the feed's hero image also appears first inside content HTML
        if (art.thumbnailUrl) {
          const heroBase = art.thumbnailUrl.split('?')[0].toLowerCase();
          const firstImg = bodyEl.querySelector('img');
          if (firstImg) {
            const imgBase = (firstImg.getAttribute('src') || '').split('?')[0].toLowerCase();
            if (imgBase === heroBase || (heroBase && imgBase && heroBase.endsWith(imgBase.slice(-24)))) {
              const fig = firstImg.closest('figure');
              if (fig && (fig.textContent || '').trim().length < 180) fig.remove();
              else firstImg.remove();
            }
          }
        }
        if (art.isFullText && p.bionic) applyBionicToElement(bodyEl);
        if (openArticleHighlights.length) markHighlightsInElement(bodyEl, openArticleHighlights);
      }

      root.querySelector('#fd-rd-bm')?.addEventListener('click', async () => {
        const savedNow = await toggleBookmark(art);
        snap = await loadFeedSnapshot();
        if (savedNow) recordRewardEvent('bookmark');
        toast(savedNow ? 'Saved to Bookmarks' : 'Removed from Bookmarks');
        paint();
      });
      root.querySelector('#fd-rd-open-full')?.addEventListener('click', () => handleFetchFullOpen(art));
      root.querySelector('#fd-cta-load-open')?.addEventListener('click', () => handleFetchFullOpen(art));
      root.querySelector('#fd-rd-listen')?.addEventListener('click', () => {
        if (speaking) {
          stopNarrator();
          paint();
          return;
        }
        const plain = (bodyEl?.textContent || art.excerpt || '').trim();
        if (!plain) return;
        try {
          window.speechSynthesis.cancel();
          const utt = new SpeechSynthesisUtterance(`${art.title}. ${plain.slice(0, 12000)}`);
          utt.onend = () => { speaking = false; if (isMounted()) paint(); };
          utt.onerror = () => { speaking = false; if (isMounted()) paint(); };
          speaking = true;
          window.speechSynthesis.speak(utt);
          toast('Reading article aloud');
          paint();
        } catch {
          toast('Read aloud is unavailable in this browser.');
        }
      });
      root.querySelector('#fd-rd-epub')?.addEventListener('click', async () => {
        try {
          await saveArticleToBooksShelf(art);
          recordRewardEvent('save_epub');
          toast(`Saved “${art.title}” to Books shelf!`, 3200);
        } catch (err) {
          toast(err?.message || 'Could not save article to Books shelf.');
        }
      });
      root.querySelector('#fd-rd-bionic')?.addEventListener('click', () => {
        updateFeedsPrefs({ bionic: !getFeedsPrefs().bionic });
        paint();
      });
      root.querySelector('#fd-rd-font')?.addEventListener('click', () => {
        const cur = getFeedsPrefs().fontSize || 18;
        const idx = FONT_CYCLE.indexOf(cur);
        const next = FONT_CYCLE[(idx + 1) % FONT_CYCLE.length];
        updateFeedsPrefs({ fontSize: next });
        paint();
      });

      // Selection highlight & note bar
      const selBar = root.querySelector('#fd-sel-bar');
      let selectedQuote = '';
      const updateSel = () => {
        const sel = window.getSelection();
        const text = sel ? sel.toString().trim() : '';
        const inside = text.length >= 3 && bodyEl && sel.anchorNode && bodyEl.contains(sel.anchorNode);
        selectedQuote = inside ? text.slice(0, 1200) : '';
        if (selBar) selBar.hidden = !selectedQuote;
      };
      bodyEl?.addEventListener('mouseup', updateSel);
      bodyEl?.addEventListener('touchend', () => setTimeout(updateSel, 60));
      bodyEl?.addEventListener('keyup', updateSel);

      root.querySelector('#fd-sel-hl')?.addEventListener('click', async () => {
        if (!selectedQuote) return;
        openArticleHighlights = await addArticleHighlight(art.id, { quote: selectedQuote });
        window.getSelection()?.removeAllRanges();
        recordRewardEvent('note');
        toast('Saved highlight');
        paint();
      });
      root.querySelector('#fd-sel-note')?.addEventListener('click', () => {
        const quote = selectedQuote;
        if (!quote) return;
        window.getSelection()?.removeAllRanges();
        openModal({
          title: 'Highlight & note',
          bodyHtml: `
            <blockquote class="feeds-modal-quote">“${esc(quote.slice(0, 320))}”</blockquote>
            <form id="fd-hl-note-form" class="cm-form">
              <label>Note
                <textarea class="quick-note-input" name="note" rows="5" placeholder="Write a note about this passage…" autofocus></textarea>
              </label>
              <div style="display:flex;justify-content:flex-end;gap:8px">
                <button type="button" class="btn btn-secondary btn-sm" id="fd-hn-cancel">Cancel</button>
                <button type="submit" class="btn btn-primary btn-sm">Save</button>
              </div>
            </form>
          `,
          onMount(slot, close) {
            slot.querySelector('#fd-hn-cancel').onclick = close;
            slot.querySelector('#fd-hl-note-form').onsubmit = async (e) => {
              e.preventDefault();
              const note = e.target.elements.note.value.trim();
              close();
              openArticleHighlights = await addArticleHighlight(art.id, { quote, note });
              if (note) addQuickNote(`“${quote.slice(0, 140)}”\n${note}`, `${art.feedTitle} · ${art.title}`);
              toast('Saved highlight & note');
              paint();
            };
          },
        });
      });
      root.querySelectorAll('[data-del-hl]').forEach((btn) => {
        btn.onclick = async () => {
          openArticleHighlights = await deleteArticleHighlight(art.id, btn.dataset.delHl);
          toast('Removed highlight');
          paint();
        };
      });
    }
  }

  paint();
  reloadSnapshot({ autoRefresh: true, openArticleId: requestedArticleId });
}
