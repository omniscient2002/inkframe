// Community View — exact Android CommunityView heading, compact sort bar & synced live feed.
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import {
  createCommunityPost,
  fetchCommunityClubs,
  fetchCommunityFeed,
  fetchDiscussion,
  postCommunityReply,
  voteCommunityPost,
} from '../services/api.js?v=2';

let sortMode = 'hot';

export function renderCommunityView(root) {
  async function load() {
    root.innerHTML = `
      <div style="display:flex;align-items:flex-end;justify-content:space-between;gap:10px;margin-bottom:10px">
        <h1 class="home-heading" style="margin:0">Community</h1>
        <div style="display:flex;gap:6px">
          <button type="button" class="btn btn-primary btn-sm" id="cm-new-btn">+ Post</button>
          <button type="button" class="btn btn-secondary btn-sm" id="cm-refresh-btn">Refresh</button>
        </div>
      </div>

      <div class="tabs-row">
        <button type="button" class="tab-btn ${sortMode === 'hot' ? 'active' : ''}" data-cm-sort="hot">Trending</button>
        <button type="button" class="tab-btn ${sortMode === 'new' ? 'active' : ''}" data-cm-sort="new">Newest</button>
        <button type="button" class="tab-btn ${sortMode === 'top' ? 'active' : ''}" data-cm-sort="top">Top</button>
      </div>

      <div id="cm-slot" class="loading-shell">Connecting to Community…</div>
    `;

    root.querySelectorAll('[data-cm-sort]').forEach((b) => { b.onclick = () => { sortMode = b.getAttribute('data-cm-sort'); load(); }; });
    root.querySelector('#cm-refresh-btn')?.addEventListener('click', load);
    root.querySelector('#cm-new-btn')?.addEventListener('click', openComposer);

    const slot = root.querySelector('#cm-slot');
    try {
      const [feed, clubsRes] = await Promise.all([fetchCommunityFeed(sortMode), fetchCommunityClubs()]);
      const posts = feed.posts || [];
      const clubs = clubsRes.clubs || [];
      const apiBase = getApiBaseUrl();

      slot.className = '';
      slot.innerHTML = `
        ${clubs.length ? `<div class="chips-row">${clubs.map((c) => `<span class="chip">c/${esc(c.name)}</span>`).join('')}</div>` : ''}
        ${posts.map((p) => {
          const imgSrc = p.imageUrl ? (p.imageUrl.startsWith('http') ? p.imageUrl : `${apiBase}${p.imageUrl}`) : '';
          const emojis = p.emojis || {};
          return `
            <article class="post-card">
              <div class="post-head">
                <b>c/${esc(p.club || 'Community')}</b>
                <span>·</span>
                <span>${esc(p.author || 'Reader')}</span>
                ${p.flair ? `<span class="flair">${esc(p.flair)}</span>` : ''}
              </div>
              <h3 class="post-title">${esc(p.title)}</h3>
              <p class="post-text">${esc(p.text)}</p>
              ${imgSrc ? `<img class="post-img" src="${esc(imgSrc)}" alt="" loading="lazy" />` : ''}
              ${p.poll ? `
                <div class="poll-box">
                  <div style="font-weight:700;font-size:13px">${esc(p.poll.question)}</div>
                  ${(p.poll.options || []).map((o) => `<div class="poll-opt"><span>${esc(o.label)}</span><b>${o.votes || 0}</b></div>`).join('')}
                </div>
              ` : ''}
              <div class="post-footer">
                <button type="button" class="btn btn-secondary btn-sm" data-react-id="${p.id}" data-emoji="🔥">🔥 ${emojis['🔥'] || 0}</button>
                <button type="button" class="btn btn-secondary btn-sm" data-react-id="${p.id}" data-emoji="❤️">❤️ ${emojis['❤️'] || 0}</button>
                <button type="button" class="btn btn-secondary btn-sm" data-open-thread="${p.id}" data-thread-title="${esc(p.title)}">💬 ${p.repliesCount || 0}</button>
              </div>
            </article>
          `;
        }).join('')}
      `;

      slot.querySelectorAll('[data-react-id]').forEach((btn) => {
        btn.onclick = async () => { await voteCommunityPost(btn.getAttribute('data-react-id'), btn.getAttribute('data-emoji')); toast('Reacted.'); load(); };
      });
      slot.querySelectorAll('[data-open-thread]').forEach((btn) => {
        btn.onclick = () => openThread(btn.getAttribute('data-open-thread'), btn.getAttribute('data-thread-title'));
      });
    } catch (err) {
      slot.innerHTML = `<div class="post-card"><h3 class="post-title">Server offline</h3><p class="post-text">${esc(err.message)}</p><button type="button" class="btn btn-primary btn-sm" id="cm-retry">Retry</button></div>`;
      slot.querySelector('#cm-retry')?.addEventListener('click', load);
    }
  }

  function openComposer() {
    openModal({
      title: 'New Post',
      bodyHtml: `
        <form id="cm-post-form" style="display:flex;flex-direction:column;gap:10px">
          <select name="club" class="input">
            <option value="1">c/Comics &amp; Manga</option>
            <option value="2">c/Sci-Fi &amp; Fantasy Book Club</option>
            <option value="3">c/Audiobook Listeners</option>
            <option value="4">c/Vinyl &amp; Music Lounge</option>
            <option value="5">c/Indie Graphic Novels</option>
          </select>
          <input name="title" class="input" placeholder="Title…" required />
          <textarea name="message" class="input" rows="4" placeholder="Write your post…" required></textarea>
          <button type="submit" class="btn btn-primary">Publish</button>
        </form>
      `,
      onMount: (slot, close) => {
        slot.querySelector('#cm-post-form')?.addEventListener('submit', async (e) => {
          e.preventDefault();
          const fd = new FormData(e.target);
          await createCommunityPost(fd.get('club'), fd.get('title'), fd.get('message'));
          toast('Posted!');
          close();
          load();
        });
      },
    });
  }

  async function openThread(postId, title) {
    openModal({
      title: title || 'Discussion',
      bodyHtml: `<div class="loading-shell">Loading replies…</div>`,
      onMount: async (slot) => {
        async function refresh() {
          const data = await fetchDiscussion(postId);
          const comments = data.comments || [];
          slot.innerHTML = `
            <p class="post-text">${esc(data.post?.text || '')}</p>
            <div class="cards-stack" style="margin-bottom:12px">
              ${comments.length ? comments.map((c) => `
                <div class="settings-row" style="flex-direction:column;align-items:flex-start;gap:3px">
                  <div style="font-size:12px;color:var(--accent);font-weight:700">${esc(c.author)} (@${esc(c.handle)})</div>
                  <div style="font-size:13.5px">${esc(c.text)}</div>
                </div>
              `).join('') : `<div style="font-size:13px;color:var(--muted)">No replies yet.</div>`}
            </div>
            <form id="reply-form" style="display:flex;gap:8px">
              <input class="input" name="msg" placeholder="Write a reply…" required />
              <button type="submit" class="btn btn-primary btn-sm">Reply</button>
            </form>
          `;
          slot.querySelector('#reply-form')?.addEventListener('submit', async (e) => {
            e.preventDefault();
            await postCommunityReply(postId, new FormData(e.target).get('msg'));
            toast('Reply posted.');
            refresh();
          });
        }
        refresh().catch((e) => { slot.innerHTML = `<div class="loading-shell">${esc(e.message)}</div>`; });
      },
    });
  }
  load();
}
