// Podcasts (105), Spotify-style Live Radio (81 incl. 24 India), and Essential Daily Reading (68).
import { CATALOGS } from '../../data/catalogs.js';
import { esc, initialsOf, openModal, toast } from '../config.js';
import { fetchRssXml, parseRssArticles, parseRssEpisodes } from '../services/api.js?v=3';
import { playTrack } from '../services/audioPlayer.js?v=3';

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
      <div class="search-row">
        <input class="input" id="pod-q" value="${esc(podQuery)}" placeholder="Search ${CATALOGS.podcasts.length} free podcasts…" />
      </div>
      <div class="chips-row">
        ${cats.map((c) => `<button type="button" class="chip ${podCat === c ? 'active' : ''}" data-pod-cat="${esc(c)}">${esc(c)}</button>`).join('')}
      </div>
      <div class="cards-stack">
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
      ${all.length > shown.length ? `<div style="text-align:center;margin-top:12px"><button type="button" class="btn btn-secondary" id="pod-more">Show more (${all.length - shown.length})</button></div>` : ''}
    `;

    root.querySelector('#pod-q')?.addEventListener('input', (e) => {
      podQuery = e.target.value; podLimit = 30; paint();
      const el = root.querySelector('#pod-q');
      if (el) { el.focus(); el.selectionStart = el.selectionEnd = el.value.length; }
    });
    root.querySelectorAll('[data-pod-cat]').forEach((b) => { b.onclick = () => { podCat = b.getAttribute('data-pod-cat'); podLimit = 30; paint(); }; });
    root.querySelector('#pod-more')?.addEventListener('click', () => { podLimit += 36; paint(); });
    root.querySelectorAll('[data-open-pod]').forEach((b) => { b.onclick = () => openPodcastEpisodes(shown[Number(b.getAttribute('data-open-pod'))]); });
  }

  async function openPodcastEpisodes(show) {
    openModal({
      title: show.title,
      bodyHtml: `<div class="loading-shell">Loading episodes…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(show.feedUrl);
          const eps = parseRssEpisodes(xml);
          if (!eps.length) throw new Error('No playable episodes found.');
          slot.innerHTML = `
            <p style="margin:0 0 10px;font-size:13px;color:var(--muted)">${esc(show.author)} · ${eps.length} episodes</p>
            <div class="cards-stack">
              ${eps.map((ep, idx) => `
                <div class="settings-row">
                  <div>
                    <div class="settings-row-title">${esc(ep.title)}</div>
                    <div class="settings-row-sub">${esc([ep.pubDate, ep.duration].filter(Boolean).join(' · '))}</div>
                  </div>
                  <button type="button" class="btn btn-primary btn-sm" data-ep-idx="${idx}">▶ Play</button>
                </div>
              `).join('')}
            </div>
          `;
          slot.querySelectorAll('[data-ep-idx]').forEach((btn) => {
            btn.onclick = () => {
              const ep = eps[Number(btn.getAttribute('data-ep-idx'))];
              playTrack({ title: ep.title, subtitle: show.title, src: ep.audioUrl, coverUrl: show.imageUrl, isLive: false, route: '#/podcasts' });
              toast(`Playing ${ep.title}`);
            };
          });
        } catch (err) {
          slot.innerHTML = `<div class="loading-shell">Could not load feed (${esc(err.message)}).</div>`;
        }
      },
    });
  }
  paint();
}

// === SPOTIFY-STYLE LIVE RADIO (matches RadioLibraryActivity) ===
let radioGenre = 'All';
let radioQuery = '';

const RADIO_GRADIENTS = {
  India: 'linear-gradient(135deg,#c2410c,#7c2d12)',
  'Focus & Ambient': 'linear-gradient(135deg,#0f766e,#1e293b)',
  'Indie & Rock': 'linear-gradient(135deg,#b91c1c,#3b0764)',
  'Jazz & Soul': 'linear-gradient(135deg,#b45309,#1e1b4b)',
  Classical: 'linear-gradient(135deg,#4338ca,#111827)',
  Electronic: 'linear-gradient(135deg,#7e22ce,#0f172a)',
  'News & World': 'linear-gradient(135deg,#1d4ed8,#0f172a)',
};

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
      <div class="search-row">
        <input class="input" id="rad-q" value="${esc(radioQuery)}" placeholder="Search ${CATALOGS.radios.length} Indian &amp; global stations…" />
      </div>
      <div class="chips-row">
        ${genres.map((g) => `<button type="button" class="chip ${radioGenre === g ? 'active' : ''}" data-rad-g="${esc(g)}">${esc(g)}</button>`).join('')}
      </div>
      <div class="radio-grid">
        ${list.map((st, idx) => `
          <button type="button" class="radio-card" data-play-rad="${idx}">
            <div class="radio-art" style="background:${RADIO_GRADIENTS[st.genre] || 'linear-gradient(135deg,var(--radio),#111827)'}">
              ${st.imageUrl ? `<img src="${esc(st.imageUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
              <div class="radio-art-scrim"></div>
              <span class="radio-art-badge">LIVE · ${esc(st.country)}</span>
            </div>
            <div>
              <div class="card-title" style="font-size:15px">${esc(st.name)}</div>
              <div class="card-meta" style="margin:2px 0 0">${esc(st.tagline || st.genre)}</div>
            </div>
          </button>
        `).join('')}
      </div>
    `;

    root.querySelector('#rad-q')?.addEventListener('input', (e) => {
      radioQuery = e.target.value; paint();
      const el = root.querySelector('#rad-q');
      if (el) { el.focus(); el.selectionStart = el.selectionEnd = el.value.length; }
    });
    root.querySelectorAll('[data-rad-g]').forEach((b) => { b.onclick = () => { radioGenre = b.getAttribute('data-rad-g'); paint(); }; });
    root.querySelectorAll('[data-play-rad]').forEach((b) => {
      b.onclick = () => {
        const st = list[Number(b.getAttribute('data-play-rad'))];
        playTrack({ title: st.name, subtitle: `${st.genre} · ${st.country}`, src: st.streamUrl, coverUrl: st.imageUrl, isLive: true, route: '#/radio' });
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
    const list = feedPillar === 'all' ? CATALOGS.feeds : CATALOGS.feeds.filter((f) => f.pillar === feedPillar);
    root.innerHTML = `
      <div class="chips-row">
        ${pillars.map((p) => `<button type="button" class="chip ${feedPillar === p ? 'active' : ''}" data-fd-p="${p}">${p === 'all' ? `All (${CATALOGS.feeds.length})` : p[0].toUpperCase() + p.slice(1)}</button>`).join('')}
      </div>
      <div class="cards-stack">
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
    root.querySelectorAll('[data-fd-p]').forEach((b) => { b.onclick = () => { feedPillar = b.getAttribute('data-fd-p'); paint(); }; });
    root.querySelectorAll('[data-open-feed]').forEach((b) => { b.onclick = () => openFeedArticles(list[Number(b.getAttribute('data-open-feed'))]); });
  }

  async function openFeedArticles(feed) {
    openModal({
      title: feed.title,
      wide: true,
      bodyHtml: `<div class="loading-shell">Fetching latest articles…</div>`,
      onMount: async (slot) => {
        try {
          const xml = await fetchRssXml(feed.feedUrl);
          const articles = parseRssArticles(xml, feed.title);
          if (!articles.length) throw new Error('No articles parsed.');
          slot.innerHTML = `
            <div class="cards-stack">
              ${articles.map((a) => `
                <article class="post-card" style="margin:0">
                  <div class="card-meta">${esc(a.pubDate || feed.title)}</div>
                  <h4 class="post-title" style="font-size:17px">${esc(a.title)}</h4>
                  ${a.summary ? `<p class="post-text" style="font-size:13px;color:var(--muted)">${esc(a.summary)}</p>` : ''}
                  ${a.link ? `<a class="btn btn-primary btn-sm" href="${esc(a.link)}" target="_blank" rel="noopener">Read Full Article ›</a>` : ''}
                </article>
              `).join('')}
            </div>
          `;
        } catch (err) {
          slot.innerHTML = `<div class="loading-shell"><p>Could not fetch feed (${esc(err.message)}).</p><a class="btn btn-primary btn-sm" href="${esc(feed.siteUrl)}" target="_blank" rel="noopener">Open ${esc(feed.title)} ›</a></div>`;
        }
      },
    });
  }
  paint();
}
