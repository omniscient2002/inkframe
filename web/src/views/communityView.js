// Live Community View — connects Web & Android readers to the same Render / Local Inkframe backend.
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import {
  createCommunityPost,
  fetchCommunityClubs,
  fetchCommunityFeed,
  fetchDiscussion,
  postCommunityReply,
  voteCommunityPost,
} from '../services/api.js';

let sortMode = 'hot';

export function renderCommunityView(root) {
  async function load() {
    root.innerHTML = `
      <div class="page-head">
        <div>
          <h1 class="page-title">Community</h1>
          <p class="page-sub">Shared clubs, polls &amp; book discussions synced live across Web and Android.</p>
        </div>
        <div style="display:flex;gap:8px">
          <button type="button" class="btn btn-primary btn-sm" id="cm-new-btn">+ New Post</button>
          <button type="button" class="btn btn-secondary btn-sm" id="cm-refresh-btn">Refresh</button>
        </div>
      </div>

      <div class="tabs-row">
        <button type="button" class="tab-btn ${sortMode === 'hot' ? 'active' : ''}" data-cm-sort="hot">Trending</button>
        <button type="button" class="tab-btn ${sortMode === 'new' ? 'active' : ''}" data-cm-sort="new">Newest</button>
        <button type="button" class="tab-btn ${sortMode === 'top' ? 'active' : ''}" data-cm-sort="top">Top</button>
      </div>

      <div id="cm-slot" class="loading-shell">Connecting to ${esc(getApiBaseUrl())}…</div>
    `;

    root.querySelectorAll('[data-cm-sort]').forEach((b) => {
      b.onclick = () => { sortMode = b.getAttribute('data-cm-sort'); load(); };
    });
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
        ${clubs.length ? `
          <div class="chips-row">
            ${clubs.map((c) => `<span class="chip">c/${esc(c.name)}</span>`).join('')}
          </div>
        ` : ''}
        <div class="post-list">
          ${posts.map((p) => {
            const imgSrc = p.imageUrl ? (p.imageUrl.startsWith('http') ? p.imageUrl : `${apiBase}${p.imageUrl}`) : '';
            const emojis = p.emojis || {};
            return `
              <article class="post-card">
                <div class="post-head">
                  <b>c/${esc(p.club || 'Community')}</b>
                  <span>·</span>
                  <span>${esc(p.author || 'Reader')} (@${esc(p.handle || 'member')})</span>
                  ${p.flair ? `<span class="flair">${esc(p.flair)}</span>` : ''}
                </div>
                <h3 class="post-title">${esc(p.title)}</h3>
                <p class="post-text">${esc(p.text)}</p>
                ${imgSrc ? `<img class="post-img" src="${esc(imgSrc)}" alt="" loading="lazy" />` : ''}
                ${p.poll ? `
                  <div class="poll-box">
                    <div style="font-weight:700;font-size:13px">${esc(p.poll.question)}</div>
                    ${(p.poll.options || []).map((o) => `
                      <div class="poll-opt"><span>${esc(o.label)}</span><b>${o.votes || 0} votes</b></div>
                    `).join('')}
                  </div>
                ` : ''}
                <div class="post-footer">
                  <button type="button" class="btn btn-secondary btn-sm" data-react-id="${p.id}" data-emoji="🔥">🔥 ${emojis['🔥'] || 0}</button>
                  <button type="button" class="btn btn-secondary btn-sm" data-react-id="${p.id}" data-emoji="❤️">❤️ ${emojis['❤️'] || 0}</button>
                  <button type="button" class="btn btn-secondary btn-sm" data-open-thread="${p.id}" data-thread-title="${esc(p.title)}">💬 ${p.repliesCount || 0} Replies</button>
                </div>
              </article>
            `;
          }).join('')}
        </div>
      `;

      slot.querySelectorAll('[data-react-id]').forEach((btn) => {
        btn.onclick = async () => {
          await voteCommunityPost(btn.getAttribute('data-react-id'), btn.getAttribute('data-emoji'));
          toast('Reaction updated.');
          load();
        };
      });
      slot.querySelectorAll('[data-open-thread]').forEach((btn) => {
        btn.onclick = () => openThread(btn.getAttribute('data-open-thread'), btn.getAttribute('data-thread-title'));
      });
    } catch (err) {
      slot.innerHTML = `
        <div class="post-card" style="text-align:left">
          <h3 class="post-title">Backend server not reachable yet</h3>
          <p class="post-text">Could not reach <code>${esc(getApiBaseUrl())}</code> (${esc(err.message)}). If your server is hosted on Render Free tier, wait ~25 seconds for it to wake up and tap <b>Refresh</b>, or click the server status badge in the sidebar to set your live server URL.</p>
          <button type="button" class="btn btn-primary btn-sm" id="cm-retry">Retry Connection</button>
        </div>
      `;
      slot.querySelector('#cm-retry')?.addEventListener('click', load);
    }
  }

  function openComposer() {
    openModal({
      title: 'New Community Post',
      bodyHtml: `
        <form id="cm-post-form" style="display:flex;flex-direction:column;gap:10px">
          <select name="club" class="input">
            <option value="1">c/Comics &amp; Manga</option>
            <option value="2">c/Sci-Fi &amp; Fantasy Book Club</option>
            <option value="3">c/Audiobook Listeners</option>
            <option value="4">c/Vinyl &amp; Music Lounge</option>
            <option value="5">c/Indie Graphic Novels</option>
          </select>
          <input name="title" class="input" placeholder="Post title…" required />
          <textarea name="message" class="input" rows="4" placeholder="Share a book review, question, or recommendation…" required></textarea>
          <button type="submit" class="btn btn-primary">Publish Post</button>
        </form>
      `,
      onMount: (slot, close) => {
        slot.querySelector('#cm-post-form')?.addEventListener('submit', async (e) => {
          e.preventDefault();
          const fd = new FormData(e.target);
          try {
            await createCommunityPost(fd.get('club'), fd.get('title'), fd.get('message'));
            toast('Published to Community!');
            close();
            load();
          } catch (err) {
            toast(err.message || 'Could not publish post.');
          }
        });
      },
    });
  }

  async function openThread(postId, title) {
    openModal({
      title: title || 'Discussion',
      bodyHtml: `<div class="loading-shell">Loading replies…</div>`,
      onMount: async (slot) => {
        async function refreshThread() {
          const data = await fetchDiscussion(postId);
          const comments = data.comments || [];
          slot.innerHTML = `
            <p class="post-text" style="margin-bottom:14px">${esc(data.post?.text || '')}</p>
            <div style="display:flex;flex-direction:column;gap:8px;margin-bottom:14px">
              ${comments.length ? comments.map((c) => `
                <div style="padding:10px 12px;background:var(--surface);border-radius:10px">
                  <div style="font-size:12px;color:var(--accent);font-weight:700">${esc(c.author)} (@${esc(c.handle)})</div>
                  <div style="font-size:13.5px;margin-top:3px">${esc(c.text)}</div>
                </div>
              `).join('') : `<div style="font-size:13px;color:var(--muted)">No replies yet — start the conversation!</div>`}
            </div>
            <form id="reply-form" style="display:flex;gap:8px">
              <input class="input" name="msg" placeholder="Write a reply…" required />
              <button type="submit" class="btn btn-primary btn-sm">Reply</button>
            </form>
          `;
          slot.querySelector('#reply-form')?.addEventListener('submit', async (e) => {
            e.preventDefault();
            const msg = new FormData(e.target).get('msg');
            await postCommunityReply(postId, msg);
            toast('Reply posted.');
            refreshThread();
          });
        }
        refreshThread().catch((e) => { slot.innerHTML = `<div class="loading-shell">${esc(e.message)}</div>`; });
      },
    });
  }

  load();
}
