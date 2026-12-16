// Podcasts (102+ shows), Live Radio (81 stations incl. 24 India), and Daily Reading Feeds (68 sources).
import { CATALOGS } from '../../data/catalogs.js';
import { esc, initialsOf, openModal, toast } from '../config.js';
import { fetchRssXml, parseRssArticles, parseRssEpisodes } from '../services/api.js';
import { playTrack } from '../services/audioPlayer.js';

// === PODCASTS ===
let podCat = 'All';
let podQuery = '';
let podLimit = 30;

export function renderPodcastsView(root) {
  const cats = ['All', ...new Set(CATALOGS.podcasts.map((p) => p.category).filter(Boolean))];

  function filtered() {
    const q = podQuery.trim().toLowerCase();
    return CATALOGS.podcasts.filter((p) => {
      if (podCat !== 'All' && p.category !== podCat) return false;
      if (q && !`${p.title} ${p.author} ${p.description} ${p.category}`.toLowerCase().includes(q)) return false;
      return true;
    });
  }

  function paint() {
    const all = filtered();
    const shown = all.slice(0, podLimit);
    root.innerHTML = `
      <div class="page-head">
        <div>
          <h1 class="page-title">Podcasts</h1>
          <p class="page-sub">${CATALOGS.podcasts.length} curated free shows (Global &amp; Indian) — streams directly from publishers.</p>
        </div>
      </div>

      <div class="search-row">
        <input class="input" id="pod-q" value="${esc(podQuery)}" placeholder="Filter shows by title, host, or topic…" />
      </div>

      <div class="chips-row">
        ${cats.map((c) => `<button type="button" class="chip ${podCat === c ? 'active' : ''}" data-pod-cat="${esc(c)}">${esc(c)}</button>`).join('')}
      </div>

      <div class="media-grid">
        ${shown.map((p, i) => `
          <article class="media-card">
            <div class="cover-box square" style="background:linear-gradient(135deg,var(--audio),#1f2937)">
              <span>${esc(initialsOf(p.title))}</span>
              ${p.imageUrl ? `<img src="${esc(p.imageUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
            </div>
            <div class="card-body">
              <h3 class="card-title">${esc(p.title)}</h3>
              <div class="card-author">${esc(p.author)}</div>
              <div class="card-meta">${esc(p.category)}</div>
              <p class="card-desc">${esc(p.description)}</p>
              <div class="card-actions">
                <button type="button" class="btn btn-primary btn-sm" data-open-pod="${i}">Episodes ›</button>
              </div>
            </div>
          </article>
        `).join('')}
      </div>

      ${all.length > shown.length ? `
        <div style="text-align:center;margin-top:16px">
          <button type="button" class="btn btn-secondary" id="pod-more">Show more (${all.length - shown.length} remaining)</button>
        </div>
      ` : ''}
    `;

    root.querySelector('#pod-q')?.addEventListener('input', (e) => {
      podQuery = e.target.value;
      podLimit = 30;
      paint();
      const el = root.querySelector('#pod-q');
      if (el) { el.focus(); el.selectionStart = el.selectionEnd = el.value.length; }
    });
    root.querySelectorAll('[data-pod-cat]').forEach((b) => {
      b.onclick = () => { podCat = b.getAttribute('data-pod-cat'); podLimit = 30; paint(); };
    });
    root.querySelector('#pod-more')?.addEventListener('click', () => { podLimit += 36; paint(); });
    root.querySelectorAll('[data-open-pod]').forEach((b) => {
      b.onclick = () => openPodcastEpisodes(shown[Number(b.getAttribute('data-open-pod'))]);
    });
  }

  async function openPodcastEpisodes(show) {
    openModal({
      title: show.title,
      bodyHtml: `<div class="loading-shell">Fetching latest episodes…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(show.feedUrl);
          const eps = parseRssEpisodes(xml);
          if (!eps.length) throw new Error('No playable episodes found in feed.');
          slot.innerHTML = `
            <p style="margin:0 0 12px;font-size:13px;color:var(--muted)">${esc(show.author)} · ${eps.length} latest episodes</p>
            <div style="display:flex;flex-direction:column;gap:8px">
              ${eps.map((ep, idx) => `
                <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;padding:11px 12px;background:var(--surface);border-radius:10px">
                  <div style="min-width:0">
                    <div style="font-weight:600;font-size:14px">${esc(ep.title)}</div>
                    <div style="font-size:12px;color:var(--muted)">${esc([ep.pubDate, ep.duration].filter(Boolean).join(' · '))}</div>
                  </div>
                  <button type="button" class="btn btn-primary btn-sm" data-ep-idx="${idx}">▶ Play</button>
                </div>
              `).join('')}
            </div>
          `;
          slot.querySelectorAll('[data-ep-idx]').forEach((btn) => {
            btn.onclick = () => {
              const ep = eps[Number(btn.getAttribute('data-ep-idx'))];
              playTrack({
                title: ep.title,
                subtitle: show.title,
                src: ep.audioUrl,
                coverUrl: show.imageUrl,
                isLive: false,
                route: '#/podcasts',
              });
              toast(`Playing ${ep.title}`);
            };
          });
        } catch (err) {
          slot.innerHTML = `<div class="loading-shell">Connect your Inkframe backend server to fetch podcast episodes (${esc(err.message)}).</div>`;
        }
      },
    });
  }

  paint();
}

// === LIVE RADIO ===
let radioGenre = 'All';
let radioQuery = '';

export function renderRadioView(root) {
  const genres = ['All', ...new Set(CATALOGS.radios.map((r) => r.genre).filter(Boolean))];

  function paint() {
    const q = radioQuery.trim().toLowerCase();
    const list = CATALOGS.radios.filter((r) => {
      if (radioGenre !== 'All' && r.genre !== radioGenre) return false;
      if (q && !`${r.name} ${r.genre} ${r.country} ${r.tagline}`.toLowerCase().includes(q)) return false;
      return true;
    });

    root.innerHTML = `
      <div class="page-head">
        <div>
          <h1 class="page-title">Live Radio</h1>
          <p class="page-sub">${CATALOGS.radios.length} live-verified Indian &amp; global stations — instant 1-tap streaming.</p>
        </div>
      </div>

      <div class="search-row">
        <input class="input" id="rad-q" value="${esc(radioQuery)}" placeholder="Search stations (Hindi, Tamil, Jazz, Ambient, BBC…)" />
      </div>

      <div class="chips-row">
        ${genres.map((g) => `<button type="button" class="chip ${radioGenre === g ? 'active' : ''}" data-rad-g="${esc(g)}">${esc(g)}</button>`).join('')}
      </div>

      <div class="media-grid">
        ${list.map((st, idx) => `
          <article class="media-card">
            <div class="cover-box square" style="background:linear-gradient(135deg,var(--radio),#1e293b)">
              <span>📻</span>
              ${st.imageUrl ? `<img src="${esc(st.imageUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
            </div>
            <div class="card-body">
              <h3 class="card-title">${esc(st.name)}</h3>
              <div class="card-author">${esc(st.genre)} · ${esc(st.country)}</div>
              <p class="card-desc">${esc(st.tagline || 'Live internet radio stream')}</p>
              <div class="card-actions">
                <button type="button" class="btn btn-primary btn-sm" data-play-rad="${idx}">▶ Listen Live</button>
              </div>
            </div>
          </article>
        `).join('')}
      </div>
    `;

    root.querySelector('#rad-q')?.addEventListener('input', (e) => {
      radioQuery = e.target.value;
      paint();
      const el = root.querySelector('#rad-q');
      if (el) { el.focus(); el.selectionStart = el.selectionEnd = el.value.length; }
    });
    root.querySelectorAll('[data-rad-g]').forEach((b) => {
      b.onclick = () => { radioGenre = b.getAttribute('data-rad-g'); paint(); };
    });
    root.querySelectorAll('[data-play-rad]').forEach((b) => {
      b.onclick = () => {
        const st = list[Number(b.getAttribute('data-play-rad'))];
        playTrack({
          title: st.name,
          subtitle: `${st.genre} · ${st.country}`,
          src: st.streamUrl,
          coverUrl: st.imageUrl,
          isLive: true,
          route: '#/radio',
        });
        toast(`Tuning into ${st.name}…`);
      };
    });
  }

  paint();
}

// === ESSENTIAL DAILY READING FEEDS ===
let feedPillar = 'all';

export function renderFeedsView(root) {
  const pillars = ['all', 'science', 'ideas', 'technology', 'world'];

  function paint() {
    const list = feedPillar === 'all'
      ? CATALOGS.feeds
      : CATALOGS.feeds.filter((f) => f.pillar === feedPillar);

    root.innerHTML = `
      <div class="page-head">
        <div>
          <h1 class="page-title">Daily Reading</h1>
          <p class="page-sub">${CATALOGS.feeds.length} verified publications across Science, Ideas, Technology &amp; World.</p>
        </div>
      </div>

      <div class="chips-row">
        ${pillars.map((p) => `<button type="button" class="chip ${feedPillar === p ? 'active' : ''}" data-fd-p="${p}">${p === 'all' ? 'All Sources' : p[0].toUpperCase() + p.slice(1)}</button>`).join('')}
      </div>

      <div class="media-grid">
        ${list.map((f, idx) => `
          <article class="media-card">
            <div class="cover-box square" style="background:linear-gradient(135deg,var(--feeds),#1f2937)">
              <span>${esc(initialsOf(f.title))}</span>
            </div>
            <div class="card-body">
              <h3 class="card-title">${esc(f.title)}</h3>
              <div class="card-author">${esc(f.pillar.toUpperCase())}</div>
              <p class="card-desc">${esc(f.licenseNote || f.siteUrl)}</p>
              <div class="card-actions">
                <button type="button" class="btn btn-primary btn-sm" data-open-feed="${idx}">Read Latest ›</button>
                <a class="btn btn-secondary btn-sm" href="${esc(f.siteUrl)}" target="_blank" rel="noopener">Site</a>
              </div>
            </div>
          </article>
        `).join('')}
      </div>
    `;

    root.querySelectorAll('[data-fd-p]').forEach((b) => {
      b.onclick = () => { feedPillar = b.getAttribute('data-fd-p'); paint(); };
    });
    root.querySelectorAll('[data-open-feed]').forEach((b) => {
      b.onclick = () => openFeedArticles(list[Number(b.getAttribute('data-open-feed'))]);
    });
  }

  async function openFeedArticles(feed) {
    openModal({
      title: feed.title,
      wide: true,
      bodyHtml: `<div class="loading-shell">Fetching latest articles from ${esc(feed.title)}…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(feed.feedUrl);
          const articles = parseRssArticles(xml, feed.title);
          if (!articles.length) throw new Error('No articles parsed.');
          slot.innerHTML = `
            <p style="margin:0 0 12px;font-size:12.5px;color:var(--muted)">${esc(feed.licenseNote || '')}</p>
            <div style="display:flex;flex-direction:column;gap:10px">
              ${articles.map((a) => `
                <article style="padding:13px;background:var(--surface);border-radius:12px;border:1px solid var(--rule)">
                  <div style="font-size:11.5px;color:var(--muted);margin-bottom:4px">${esc(a.pubDate || feed.title)}</div>
                  <h4 style="margin:0 0 6px;font-family:var(--font-serif);font-size:17px">${esc(a.title)}</h4>
                  ${a.summary ? `<p style="margin:0 0 8px;font-size:13.5px;color:var(--muted);line-height:1.45">${esc(a.summary)}</p>` : ''}
                  ${a.link ? `<a class="btn btn-primary btn-sm" href="${esc(a.link)}" target="_blank" rel="noopener">Read Full Article ›</a>` : ''}
                </article>
              `).join('')}
            </div>
          `;
        } catch (err) {
          slot.innerHTML = `
            <div class="loading-shell">
              <p>Connect your Inkframe backend server to fetch live articles in-browser (${esc(err.message)}).</p>
              <a class="btn btn-primary btn-sm" href="${esc(feed.siteUrl)}" target="_blank" rel="noopener">Open ${esc(feed.title)} Directly ›</a>
            </div>
          `;
        }
      },
    });
  }

  paint();
}
