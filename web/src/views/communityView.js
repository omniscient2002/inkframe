// Real End-to-End Inkframe Community:
// Create Clubs (Public & Invite-Only), Invite Members & Shareable Invite Codes,
// Join by Code, Membership Applications, User-Created Polls & Spoiler-Locked Buddy Reads,
// User-Created Weekly Challenges, Daily Prompt, Reader Circle, Reply Upvotes, Watch, Delete & Report.
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import {
  AVATAR_PALETTES,
  CLUB_ICONS,
  buildClubSvgDataUrl,
  openClubPicStudio,
  syncMyAvatarToServer,
} from '../components/avatarStudio.js?v=23';
import { openDirectChat, openMessagesInbox } from '../components/messagesModal.js?v=23';
import { communityRequest as request } from '../services/api.js?v=3';
import { getRewardsSnapshot, recordRewardEvent, syncLeaderboardQuietly } from '../services/rewardsEngine.js';
import { getState } from '../state.js?v=3';

const sections = ['Feed', 'Clubs', 'People', 'Discover'];
const EMOJI_CHOICES = ['🔥', '❤️', '🤯', '👏', '😂'];
const CLUB_TAGS = ['Books', 'Manga', 'Comics', 'Sci-Fi', 'Fantasy', 'Audiobooks', 'Music', 'Ideas', 'Cinema', 'General'];
let section = 'Feed';
let sort = 'new';
let mode = 'Following';
let promptBoxOpen = false;
let challengesCache = null;
let unreadInboxCount = 0;
let unreadDmCount = 0;
let scrollHandler = null;
let clubSearchTerm = '';
let peopleSearchTerm = '';

function myIdentity() {
  const p = getState().profile || {};
  const author = (p.name || 'Alex Reader').trim() || 'Alex Reader';
  const handle = (p.handle || author.toLowerCase().replace(/[^a-z0-9_]+/g, '_').replace(/^_|_$/g, '') || 'alex_reader');
  return { author, handle };
}

function iconButton(icon, label, action, surface = false, badge = 0) {
  const badgeHtml = badge > 0 ? `<span class="cm-badge" aria-hidden="true">${badge > 99 ? '99+' : badge}</span>` : '';
  return `<button type="button" class="ink-icon-btn ${surface ? 'surface' : ''} cm-icon-wrap" data-action="${action}" aria-label="${esc(badge > 0 ? `${label}, ${badge} unread` : label)}">${iconSvg(icon, 19)}${badgeHtml}</button>`;
}

function imageUrl(value) {
  if (!value) return '';
  if (String(value).startsWith('data:image/')) return String(value);
  try {
    const url = new URL(value, getApiBaseUrl() + '/');
    return ['https:', 'http:'].includes(url.protocol) ? url.href : '';
  } catch {
    return '';
  }
}

function resolveAvatarSrc(url, kind, id, isMe = false) {
  if (isMe) {
    const localPhoto = getState().profile?.photo;
    if (localPhoto && String(localPhoto).startsWith('data:image/')) return localPhoto;
  }
  const direct = imageUrl(url);
  if (direct) return direct;
  if (id != null && String(id) !== '') {
    return `${getApiBaseUrl()}/inkframe/avatar?kind=${kind === 'club' ? 'club' : 'person'}&id=${encodeURIComponent(id)}`;
  }
  return '';
}

function avatarHtml({ url, kind = 'person', id = '', name = '', size = 'md', isMe = false }) {
  const src = resolveAvatarSrc(url, kind, id, isMe);
  const shape = kind === 'club' ? 'cm-avatar-club' : 'cm-avatar-person';
  const alt = name ? `${name} ${kind === 'club' ? 'club' : 'profile'} picture` : '';
  return `<span class="cm-avatar ${shape} cm-avatar-${size}" aria-hidden="${alt ? 'false' : 'true'}"><img src="${esc(src)}" alt="${esc(alt)}" loading="lazy" /></span>`;
}

function copyText(text, okMsg = 'Copied to clipboard!') {
  if (navigator.clipboard?.writeText) {
    navigator.clipboard.writeText(text).then(() => toast(okMsg)).catch(() => toast(text));
  } else {
    toast(text);
  }
}

function buddyReadHtml(post) {
  const br = post.buddyRead;
  if (!br) return '';
  const total = Math.max(1, Number(br.totalChapters) || 10);
  const mine = Math.max(0, Math.min(total, Number(br.myChapter) || 0));
  const target = Math.max(1, Number(br.targetChapter) || 1);
  const pct = Math.round((mine / total) * 100);
  const unlockedMilestone = mine >= target;
  const notes = Array.isArray(br.chapterNotes) ? br.chapterNotes : [];

  return `
    <div class="cm-buddy-card" data-buddy-box="${esc(post.id)}">
      <div class="cm-buddy-head">
        <div>
          <span class="cm-buddy-tag">${iconSvg('book', 12)} Buddy Read</span>
          <strong>${esc(br.bookTitle)}</strong>
        </div>
        <span class="cm-buddy-parts">${esc(br.participants)} reading</span>
      </div>
      <div class="cm-buddy-prog-meta">
        <span>Your progress: Ch. ${mine} / ${total}</span>
        <span>Milestone: Ch. ${target}</span>
      </div>
      <div class="cm-buddy-bar"><div class="cm-buddy-bar-fill" style="width:${pct}%"></div></div>
      <div class="cm-buddy-actions">
        <button type="button" class="btn ${br.joined ? 'btn-secondary' : 'btn-primary'} btn-sm" data-br-join="${esc(post.id)}" aria-pressed="${Boolean(br.joined)}">
          ${br.joined ? 'Joined ✓' : 'Join Buddy Read'}
        </button>
        <button type="button" class="btn btn-primary btn-sm" data-br-step="${esc(post.id)}" ${mine >= total ? 'disabled' : ''}>
          ${mine >= total ? 'Finished ✓' : '+1 Chapter (+25 XP)'}
        </button>
      </div>
      ${unlockedMilestone && br.milestoneNote ? `
        <div class="cm-buddy-milestone">
          <strong>🔓 ${esc(br.milestoneNote)}</strong>
        </div>
      ` : `<div class="cm-buddy-locked">🔒 Reach Ch. ${target} to unlock the group milestone discussion</div>`}
      ${notes.length ? `
        <div class="cm-br-notes">
          ${notes.slice(0, 6).map((n) => {
            const ch = Number(n.chapter) || 1;
            const visible = mine >= ch;
            return visible
              ? `<div class="cm-br-note unlocked"><span><b>Ch. ${ch}</b> · @${esc(n.handle || n.author)}</span><p>${esc(n.text)}</p></div>`
              : `<div class="cm-br-note locked">🔒 Chapter ${ch} note by @${esc(n.handle || n.author)} — reach Ch. ${ch} to reveal</div>`;
          }).join('')}
        </div>
      ` : ''}
      ${br.joined && mine > 0 ? `
        <form class="cm-br-note-form" data-br-note-form="${esc(post.id)}">
          <input class="input" name="note" maxlength="360" placeholder="Drop spoiler-locked reaction for Ch. ${mine}…" aria-label="Add spoiler-locked chapter note" />
          <button type="submit" class="btn btn-secondary btn-sm">Post</button>
        </form>
      ` : ''}
    </div>
  `;
}

function postCard(post) {
  const image = post.imageUrl && imageUrl(post.imageUrl);
  const options = post.poll?.options || [];
  const total = options.reduce((sum, choice) => sum + (Number(choice.votes) || 0), 0);
  const emojis = post.emojis || {};
  const myEmojis = new Set(post.myEmojis || []);

  const authorId = post.authorId ?? post.authorProfile?.id;
  const isMe = Number(authorId) === 1;
  return `<article class="post-card cm-post" data-post="${esc(post.id)}">
    <div class="cm-byline">
      <button type="button" class="cm-inline-link cm-byline-entity" data-open-club-id="${esc(post.clubId || '')}" data-open-club-name="${esc(post.club || 'Community')}">
        ${avatarHtml({ url: post.clubAvatarUrl, kind: 'club', id: post.clubId || 1, name: post.club || 'Club', size: 'sm' })}
        <b>c/${esc(post.club || 'Community')}</b>
      </button>
      <span class="cm-byline-dot">·</span>
      ${authorId && !isMe
        ? `<button type="button" class="cm-inline-link cm-byline-entity" data-open-person-id="${esc(authorId)}" data-open-person-name="${esc(post.author || 'Reader')}">
            ${avatarHtml({ url: post.authorAvatarUrl || post.authorProfile?.avatarUrl, kind: 'person', id: authorId, name: post.author || 'Reader', size: 'xs' })}
            <span>u/${esc(post.author || 'Reader')}</span>
          </button>`
        : `<span class="cm-byline-entity">
            ${avatarHtml({ url: post.authorAvatarUrl || post.authorProfile?.avatarUrl, kind: 'person', id: authorId || 1, name: post.author || 'Reader', size: 'xs', isMe })}
            <span>u/${esc(post.author || 'Reader')}</span>
          </span>`}
    </div>
    ${post.flair ? `<div class="cm-flair-pill">${esc(post.flair)}</div>` : ''}
    ${post.recommendationReason ? `<p class="cm-reason">${esc(post.recommendationReason)}</p>` : ''}
    <button type="button" class="cm-post-title" data-thread>${esc(post.title)}</button>
    ${post.spoiler ? '<button type="button" class="btn btn-secondary btn-sm" data-spoiler>Show spoiler</button>' : ''}
    <div class="cm-post-body" ${post.spoiler ? 'hidden' : ''}>
      ${post.text ? `<p>${esc(post.text)}</p>` : ''}
      ${image ? `<button type="button" class="cm-image-button" data-image="${esc(image)}" aria-label="View post image"><img src="${esc(image)}" alt="" loading="lazy" /></button>` : ''}
      ${buddyReadHtml(post)}
      ${options.length ? `<div class="cm-poll"><strong>📊 ${esc(post.poll.question)}</strong>
        ${options.map((choice) => {
          const count = Number(choice.votes) || 0;
          const pct = total ? Math.round((100 * count) / total) : 0;
          return `<button type="button" class="cm-poll-opt" data-option="${esc(choice.id)}" aria-pressed="${choice.id === post.poll.myVote}" style="--poll-pct:${pct}%"><span>${esc(choice.label)}</span><span>${pct}% (${count})</span></button>`;
        }).join('')}</div>` : ''}
    </div>
    <div class="cm-emoji-row" role="group" aria-label="Reactions">
      ${EMOJI_CHOICES.map((em) => {
        const cnt = Number(emojis[em]) || 0;
        const active = myEmojis.has(em);
        return `<button type="button" class="cm-emoji-btn ${active ? 'active' : ''}" data-emoji="${em}" aria-pressed="${active}">${em}${cnt > 0 ? ` <span>${cnt}</span>` : ''}</button>`;
      }).join('')}
    </div>
    <div class="cm-post-actions">
      <button type="button" class="btn btn-secondary btn-sm" data-vote="1" aria-label="Upvote" aria-pressed="${post.vote === 1}">↑</button>
      <span class="cm-score">${esc(post.score ?? post.likes ?? 0)}</span>
      <button type="button" class="btn btn-secondary btn-sm" data-vote="-1" aria-label="Downvote" aria-pressed="${post.vote === -1}">↓</button>
      <button type="button" class="btn btn-secondary btn-sm" data-thread>💬 ${esc(post.repliesCount ?? 0)}</button>
      <button type="button" class="btn btn-secondary btn-sm" data-save aria-pressed="${Boolean(post.saved)}">${post.saved ? '★ Saved' : '☆ Save'}</button>
      ${post.canDelete
        ? `<button type="button" class="btn btn-secondary btn-sm cm-post-end-btn" data-delete-post="${esc(post.id)}" title="Delete your post">Delete</button>`
        : `<button type="button" class="btn btn-secondary btn-sm cm-post-end-btn" data-report-post="${esc(post.id)}" title="Report post">Report</button>`}
    </div>
  </article>`;
}

function dailyPromptCardHtml(data) {
  const p = data?.dailyPrompt;
  if (!p) return '';
  return `
    <section class="post-card cm-prompt-card">
      <div class="cm-prompt-top">
        <span class="cm-prompt-eyebrow">✨ TODAY’S QUESTION · c/${esc(p.club)}</span>
        <span class="cm-prompt-xp">${p.answeredByMe ? '✓ Answered' : `+${p.xpReward || 40} XP`}</span>
      </div>
      <h2 class="cm-prompt-q">${esc(p.question)}</h2>
      <p class="cm-prompt-hint">${esc(p.hint || '')} · <strong>${esc(p.answersCount || 0)} readers answered today</strong></p>
      ${promptBoxOpen ? `
        <form id="cm-prompt-form" class="cm-form" style="margin-top:10px;margin-bottom:0">
          <textarea name="text" rows="3" maxlength="1000" required placeholder="Share your pick with the club…" autofocus></textarea>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="cm-prompt-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm">Post Answer (+40 XP)</button>
          </div>
        </form>
      ` : `
        <div class="cm-prompt-actions">
          <button type="button" class="btn btn-primary btn-sm" id="cm-prompt-open">${p.answeredByMe ? 'Add another pick' : 'Answer & Earn +40 XP'}</button>
          <button type="button" class="btn btn-secondary btn-sm" id="cm-jump-challenges">🏆 Weekly Challenges &amp; Circle ›</button>
        </div>
      `}
    </section>
  `;
}

function challengesAndCircleHtml(data) {
  const challenges = data?.challenges || [];
  const board = data?.leaderboard || [];

  return `
    <div class="cm-sec-bar">
      <h2 class="cm-sec-heading" style="margin:0">Weekly Reading Challenges</h2>
      <button type="button" class="btn btn-primary btn-sm" id="cm-new-challenge">+ Create Challenge</button>
    </div>
    ${challenges.length ? `
      <div class="cm-challenges-stack">
        ${challenges.map((ch) => {
          const comPct = Math.min(100, Math.round(((Number(ch.communityProgress) || 0) / Math.max(1, Number(ch.communityGoal) || 1)) * 100));
          const myCur = Number(ch.myProgress) || 0;
          const myGoal = Math.max(1, Number(ch.myGoal) || 1);
          const done = myCur >= myGoal;
          return `
            <article class="post-card cm-challenge-card" data-ch-id="${esc(ch.id)}">
              <div class="cm-ch-top">
                <strong>🏆 ${esc(ch.title)}</strong>
                <span class="cm-prompt-xp">+${ch.xpReward} XP</span>
              </div>
              <p class="cm-ch-sub">${esc(ch.subtitle)}</p>
              <div class="cm-buddy-prog-meta">
                <span>Community: ${ch.communityProgress}/${ch.communityGoal} ${esc(ch.unit)}</span>
                <span>${ch.participants} joined</span>
              </div>
              <div class="cm-buddy-bar"><div class="cm-buddy-bar-fill" style="width:${comPct}%"></div></div>
              <div class="cm-ch-foot">
                <span class="cm-ch-mine">Your progress: <strong>${myCur}/${myGoal}</strong> ${done ? '✓ Complete!' : ''}</span>
                <div style="display:flex;gap:6px">
                  <button type="button" class="btn btn-secondary btn-sm" data-ch-join="${esc(ch.id)}" aria-pressed="${Boolean(ch.joined)}">${ch.joined ? 'Joined ✓' : 'Join'}</button>
                  <button type="button" class="btn btn-primary btn-sm" data-ch-checkin="${esc(ch.id)}">${done ? '+1 Bonus' : 'Check in +1'}</button>
                </div>
              </div>
            </article>
          `;
        }).join('')}
      </div>
    ` : '<p class="muted-note">No challenges yet — create one above!</p>'}

    ${board.length ? `
      <h2 class="cm-sec-heading">Weekly Reader Circle</h2>
      <div class="post-card cm-board-card">
        <p class="cm-ch-sub" style="margin-top:0">Friendly weekly momentum across your reading circle — every quiet session counts.</p>
        ${board.map((row, idx) => `
          <div class="cm-leader-row ${row.isMe ? 'is-me' : ''}" ${!row.isMe && row.id ? `data-leader-person="${esc(row.id)}" data-leader-name="${esc(row.name)}"` : ''}>
            <span class="cm-leader-pos">${idx === 0 ? '🥇' : idx === 1 ? '🥈' : idx === 2 ? '🥉' : `#${idx + 1}`}</span>
            ${avatarHtml({ url: row.avatarUrl, kind: 'person', id: row.id || (row.isMe ? 1 : 10), name: row.name, size: 'sm', isMe: Boolean(row.isMe) })}
            <div class="cm-leader-copy">
              <strong>${esc(row.name)}${row.isMe ? ' (You)' : ''}</strong>
              <small>Lv ${row.level} ${esc(row.rankTitle)} · 🔥 ${row.streakDays}d · 🏆 ${row.badgesCount}</small>
            </div>
            <span class="cm-leader-xp">${row.weeklyXp} XP</span>
          </div>
        `).join('')}
      </div>
    ` : ''}
  `;
}

export function renderCommunityView(root, params) {
  if (scrollHandler) {
    window.removeEventListener('scroll', scrollHandler);
    scrollHandler = null;
  }

  root.innerHTML = `<div class="community-screen">
    <header class="cm-header" id="cm-sticky-header">
      <div class="cm-heading"><h1>Community</h1>
        <button type="button" class="ink-icon-btn surface cm-icon-wrap" data-action="messages" aria-label="Direct messages" title="Messages">💬${unreadDmCount > 0 ? `<span class="cm-badge" aria-hidden="true">${unreadDmCount > 99 ? '99+' : unreadDmCount}</span>` : ''}</button>
        ${iconButton('inbox', 'Inbox', 'inbox', true, unreadInboxCount)}
        ${iconButton('folder', 'Saved', 'saved', true)}
        ${iconButton('more', 'Community options', 'options', true)}
      </div>
      <div class="cm-sections" role="group" aria-label="Community sections">
        ${sections.map((name) => `<button type="button" data-section="${name}" aria-pressed="${name === section}">${name}</button>`).join('')}
      </div>
    </header>
    ${section === 'Feed' ? `<div class="cm-controls">
      <div class="cm-feed-row"><div class="cm-modes" role="group" aria-label="Feed">
        ${['Following', 'For You'].map((name) => `<button type="button" data-mode="${name}" aria-pressed="${name === mode}">${name}</button>`).join('')}
      </div>${iconButton('search', 'Search Community', 'search')}${iconButton('plusCircle', 'New post, poll, or buddy read', 'compose')}</div>
      ${mode === 'Following' ? `<div class="cm-sort" role="group" aria-label="Sort posts">
        ${[['new', 'New'], ['hot', 'Hot'], ['top', 'Top']].map(([value, label]) => `<button type="button" data-sort="${value}" aria-pressed="${sort === value}">${label}</button>`).join('')}
        ${iconButton('refresh', 'Refresh feed', 'refresh')}
      </div>` : ''}
    </div>` : ''}
    <div class="cm-content" aria-live="polite">Loading ${section.toLowerCase()}…</div>
  </div>`;
  const screen = root.querySelector('.community-screen');
  const content = screen.querySelector('.cm-content');
  const stickyHeader = screen.querySelector('#cm-sticky-header');

  let lastY = window.scrollY;
  scrollHandler = () => {
    if (!screen.isConnected) {
      window.removeEventListener('scroll', scrollHandler);
      scrollHandler = null;
      return;
    }
    const y = window.scrollY;
    if (y > 90 && y > lastY + 8) stickyHeader?.classList.add('collapsed');
    else if (y < lastY - 6 || y <= 40) stickyHeader?.classList.remove('collapsed');
    lastY = y;
  };
  window.addEventListener('scroll', scrollHandler, { passive: true });

  syncLeaderboardQuietly();
  syncMyAvatarToServer(getState().profile).catch(() => {});
  function syncInboxBadge() {
    request('inbox').then((d) => {
      const nextUnread = Number(d?.unreadCount) || 0;
      if (nextUnread !== unreadInboxCount && screen.isConnected) {
        unreadInboxCount = nextUnread;
        const btn = screen.querySelector('[data-action="inbox"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadInboxCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadInboxCount > 99 ? '99+' : String(unreadInboxCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  function syncDmBadge() {
    request('messages').then((d) => {
      const next = Number(d?.unreadCount) || 0;
      if (next !== unreadDmCount && screen.isConnected) {
        unreadDmCount = next;
        const btn = screen.querySelector('[data-action="messages"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadDmCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadDmCount > 99 ? '99+' : String(unreadDmCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  syncInboxBadge();
  syncDmBadge();

  function refresh() {
    if (screen.isConnected) renderCommunityView(root);
  }

  function recover(slot, error, retry) {
    slot.innerHTML = `<div class="cm-unavailable"><p>${esc(error.message)}</p>
      <button type="button" class="text-link-btn" data-retry>Try again</button></div>`;
    slot.querySelector('[data-retry]').onclick = retry;
  }

  async function mutate(button, task) {
    if (button.disabled) return;
    button.disabled = true;
    try {
      await task();
    } catch (error) {
      toast(error.message);
    } finally {
      button.disabled = false;
    }
  }

  // === REAL FLOW: CREATE CLUB ===
  function openCreateClub() {
    let selectedBg = 'indigo';
    let selectedIcon = 'book';
    let clubPhotoData = '';
    openModal({
      title: 'Create a Reading Club',
      bodyHtml: `
        <form class="cm-form" id="cm-create-club-form">
          <div class="cm-club-pic-picker">
            <img id="cc-pic-preview" class="av-preview-square av-preview-sm" src="${buildClubSvgDataUrl(selectedBg, selectedIcon, 'gold', 'Club')}" alt="Club picture preview" />
            <div style="flex:1;min-width:0;display:grid;gap:6px">
              <div class="av-swatch-row compact">
                ${AVATAR_PALETTES.slice(0, 8).map((p) => `<button type="button" class="av-swatch sm ${p.id === selectedBg ? 'active' : ''}" data-cc-bg="${p.id}" title="${esc(p.label)}" style="background:linear-gradient(135deg,${p.c1},${p.c2})"></button>`).join('')}
              </div>
              <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center">
                ${CLUB_ICONS.slice(0, 6).map((ic) => `<button type="button" class="chip ${ic.id === selectedIcon ? 'active' : ''}" data-cc-icon="${ic.id}">${esc(ic.label)}</button>`).join('')}
                <button type="button" class="btn btn-secondary btn-sm" id="cc-upload-photo">📷 Photo</button>
                <input type="file" id="cc-photo-input" accept="image/*" hidden />
              </div>
            </div>
          </div>
          <label>Club name
            <input name="name" maxlength="60" required placeholder="e.g. Late-Night Sci-Fi Readers" />
          </label>
          <label>Description
            <textarea name="description" rows="3" maxlength="280" required placeholder="What will members read, discuss, or listen to together?"></textarea>
          </label>
          <label>Category
            <select name="tag">${CLUB_TAGS.map((t) => `<option value="${esc(t)}">${esc(t)}</option>`).join('')}</select>
          </label>
          <label class="cm-check-row">
            <input type="checkbox" name="inviteOnly" value="1" />
            <span>🔒 Invite-Only club (members join via invite code or owner approval)</span>
          </label>
          <div style="display:flex;justify-content:flex-end;gap:8px;margin-top:4px">
            <button type="button" class="btn btn-secondary btn-sm" id="cc-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="cc-submit">Create Club (+40 XP)</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        const preview = slot.querySelector('#cc-pic-preview');
        const photoInput = slot.querySelector('#cc-photo-input');
        const updatePic = () => {
          preview.src = clubPhotoData || buildClubSvgDataUrl(selectedBg, selectedIcon, 'gold', 'Club');
          slot.querySelectorAll('[data-cc-bg]').forEach((b) => b.classList.toggle('active', !clubPhotoData && b.dataset.ccBg === selectedBg));
          slot.querySelectorAll('[data-cc-icon]').forEach((b) => b.classList.toggle('active', !clubPhotoData && b.dataset.ccIcon === selectedIcon));
        };
        slot.querySelectorAll('[data-cc-bg]').forEach((b) => { b.onclick = () => { selectedBg = b.dataset.ccBg; clubPhotoData = ''; updatePic(); }; });
        slot.querySelectorAll('[data-cc-icon]').forEach((b) => { b.onclick = () => { selectedIcon = b.dataset.ccIcon; clubPhotoData = ''; updatePic(); }; });
        slot.querySelector('#cc-upload-photo').onclick = () => photoInput.click();
        photoInput.onchange = async () => {
          const f = photoInput.files?.[0];
          if (!f) return;
          try {
            const bmp = await createImageBitmap(f);
            const c = document.createElement('canvas');
            c.width = c.height = 256;
            const e = Math.min(bmp.width, bmp.height);
            c.getContext('2d').drawImage(bmp, (bmp.width - e) / 2, (bmp.height - e) / 2, e, e, 0, 0, 256, 256);
            bmp.close();
            clubPhotoData = c.toDataURL('image/jpeg', 0.85);
            updatePic();
          } catch { toast('Could not load club image.'); }
        };
        slot.querySelector('#cc-cancel').onclick = close;
        slot.querySelector('#cm-create-club-form').onsubmit = (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#cc-submit');
          mutate(btn, async () => {
            const fd = new FormData(e.target);
            const form = {
              name: fd.get('name'),
              description: fd.get('description'),
              tag: fd.get('tag'),
              inviteOnly: fd.get('inviteOnly') ? '1' : '0',
              avatarBg: selectedBg,
              avatarIcon: selectedIcon,
            };
            if (clubPhotoData) form.photoData = clubPhotoData;
            const res = await request('clubs', { form });
            recordRewardEvent('community_action', { xpOverride: 40 });
            function syncDmBadge() {
    request('messages').then((d) => {
      const next = Number(d?.unreadCount) || 0;
      if (next !== unreadDmCount && screen.isConnected) {
        unreadDmCount = next;
        const btn = screen.querySelector('[data-action="messages"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadDmCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadDmCount > 99 ? '99+' : String(unreadDmCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  syncInboxBadge();
  syncDmBadge();
            toast(`Created c/${res.club.name}! Invite code: ${res.club.inviteCode}`);
            close();
            if (section === 'Clubs') showDirectory();
            openClubModal(res.club.id, res.club.name);
          });
        };
      },
    });
  }

  // === REAL FLOW: JOIN CLUB BY INVITE CODE ===
  function openJoinByCode(prefill = '') {
    openModal({
      title: 'Join Club with Invite Code',
      bodyHtml: `
        <form class="cm-form" id="cm-join-code-form">
          <p class="muted-note" style="margin:0">Enter a club invite code (like <code>INK-MI11</code>) to join public or invite-only clubs immediately.</p>
          <label>Invite code
            <input name="code" required maxlength="24" value="${esc(prefill)}" placeholder="INK-XXXX" style="text-transform:uppercase;letter-spacing:1px" />
          </label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="jc-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="jc-submit">Join Club (+20 XP)</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#jc-cancel').onclick = close;
        slot.querySelector('#cm-join-code-form').onsubmit = (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#jc-submit');
          mutate(btn, async () => {
            const code = e.target.elements.code.value.trim().toUpperCase();
            const res = await request('clubs/join-code', { form: { code } });
            recordRewardEvent('community_action', { xpOverride: 20 });
            toast(`Joined c/${res.club.name}!`);
            close();
            if (section === 'Clubs' || section === 'Discover') showDirectory();
            openClubModal(res.club.id, res.club.name);
          });
        };
      },
    });
  }

  // === REAL FLOW: INVITE MEMBERS & SHAREABLE INVITE LINK ===
  function openInviteModal(club) {
    showPanel(`Invite to c/${club.name}`, async (slot) => {
      const peopleData = await request('people');
      if (!slot.isConnected) return;
      const code = club.inviteCode || '';
      const shareLink = `${location.origin}${location.pathname}#/community?invite=${encodeURIComponent(code)}`;
      const iden = myIdentity();
      slot.innerHTML = `
        <div class="cm-invite-code-box">
          <div>
            <small style="color:var(--muted);display:block">Shareable Club Invite Code</small>
            <strong class="cm-code-display">${esc(code)}</strong>
          </div>
          <div style="display:flex;gap:6px;flex-wrap:wrap">
            <button type="button" class="btn btn-secondary btn-sm" id="cm-copy-code">Copy Code</button>
            <button type="button" class="btn btn-primary btn-sm" id="cm-copy-link">Copy Link</button>
          </div>
        </div>
        <form class="cm-form" id="cm-direct-invite-form" style="margin-top:12px">
          <label>Invite by name, @handle, or email
            <div style="display:flex;gap:6px">
              <input name="recipient" required maxlength="80" placeholder="@friend or reader@example.com" />
              <button type="submit" class="btn btn-primary btn-sm" style="flex:0 0 auto">Send (+15 XP)</button>
            </div>
          </label>
        </form>
        <h3 class="cm-sub-head">Quick-Invite Readers</h3>
        <div class="cards-stack">
          ${(peopleData.people || []).map((p) => `
            <div class="settings-row cm-dir-item">
              <div class="cm-member-ident">
                ${avatarHtml({ url: p.avatarUrl, kind: 'person', id: p.id, name: p.name, size: 'md' })}
                <div>
                  <div class="settings-row-title">${esc(p.name)}</div>
                  <div class="settings-row-sub">@${esc(p.handle)}</div>
                </div>
              </div>
              <button type="button" class="btn btn-secondary btn-sm" data-inv-person="${esc(p.id)}" data-inv-name="${esc(p.name)}">Invite</button>
            </div>
          `).join('')}
        </div>
      `;
      slot.querySelector('#cm-copy-code').onclick = () => copyText(code, `Copied invite code ${code}`);
      slot.querySelector('#cm-copy-link').onclick = () => copyText(shareLink, 'Copied shareable invite link!');
      slot.querySelector('#cm-direct-invite-form').onsubmit = (e) => {
        e.preventDefault();
        const btn = e.target.querySelector('button[type="submit"]');
        mutate(btn, async () => {
          const recipient = e.target.elements.recipient.value.trim();
          if (!recipient) return;
          await request('clubs/invite', { form: { clubId: club.id, recipient, inviter: iden.author } });
          recordRewardEvent('community_action', { xpOverride: 15 });
          function syncDmBadge() {
    request('messages').then((d) => {
      const next = Number(d?.unreadCount) || 0;
      if (next !== unreadDmCount && screen.isConnected) {
        unreadDmCount = next;
        const btn = screen.querySelector('[data-action="messages"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadDmCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadDmCount > 99 ? '99+' : String(unreadDmCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  syncInboxBadge();
  syncDmBadge();
          e.target.reset();
          toast(`Invited ${recipient} to c/${club.name}!`);
        });
      };
      slot.querySelectorAll('[data-inv-person]').forEach((btn) => {
        btn.onclick = () => mutate(btn, async () => {
          await request('clubs/invite', {
            form: { clubId: club.id, personId: btn.dataset.invPerson, inviter: iden.author },
          });
          recordRewardEvent('community_action', { xpOverride: 15 });
          function syncDmBadge() {
    request('messages').then((d) => {
      const next = Number(d?.unreadCount) || 0;
      if (next !== unreadDmCount && screen.isConnected) {
        unreadDmCount = next;
        const btn = screen.querySelector('[data-action="messages"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadDmCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadDmCount > 99 ? '99+' : String(unreadDmCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  syncInboxBadge();
  syncDmBadge();
          btn.textContent = 'Invited ✓';
          btn.disabled = true;
          toast(`Invited ${btn.dataset.invName} to c/${club.name}!`);
        });
      });
    });
  }

  // === REAL FLOW: CLUB MEMBERS & PENDING REQUESTS ===
  function openClubMembers(club) {
    showPanel(`Members · c/${club.name}`, async (slot) => {
      const data = await request('clubs/members', { query: { id: club.id } });
      if (!slot.isConnected) return;
      slot.innerHTML = `
        <div class="cards-stack">
          ${(data.people || []).map((p) => `
            <div class="settings-row cm-dir-item">
              <div class="cm-member-ident">
                ${avatarHtml({ url: p.avatarUrl, kind: 'person', id: p.id, name: p.name, size: 'md', isMe: Number(p.id) === 1 })}
                <div>
                  <div class="settings-row-title">${esc(p.name)}</div>
                  <div class="settings-row-sub">@${esc(p.handle || 'reader')} · ${esc(p.role || 'Member')}</div>
                </div>
              </div>
              ${p.canFollow ? `<button type="button" class="btn ${p.following ? 'btn-secondary' : 'btn-primary'} btn-sm" data-m-follow="${esc(p.id)}" data-state="${p.following ? '1' : '0'}">${p.following ? 'Following' : 'Follow'}</button>` : ''}
            </div>
          `).join('') || '<p>No members yet.</p>'}
        </div>
      `;
      slot.querySelectorAll('[data-m-follow]').forEach((btn) => {
        btn.onclick = () => mutate(btn, async () => {
          const want = btn.dataset.state !== '1';
          await request('people', { form: { id: btn.dataset.mFollow, follow: want ? '1' : '0' }, csrf: data.csrf });
          btn.dataset.state = want ? '1' : '0';
          btn.textContent = want ? 'Following' : 'Follow';
        });
      });
    });
  }

  function openClubApplications(club) {
    showPanel(`Join Requests · c/${club.name}`, async (slot) => {
      const data = await request('membership/applications', { query: { id: club.id } });
      if (!slot.isConnected) return;
      const apps = data.applications || [];
      slot.innerHTML = apps.length ? `
        <div class="cards-stack">
          ${apps.map((app) => `
            <div class="post-card" style="padding:12px">
              <strong>${esc(app.name)}</strong>
              <p class="muted-note" style="margin:4px 0 8px">${esc(app.message || 'Requested to join this club.')}</p>
              <div style="display:flex;gap:8px">
                <button type="button" class="btn btn-primary btn-sm" data-app-dec="approve" data-app-id="${esc(app.id)}">Approve</button>
                <button type="button" class="btn btn-secondary btn-sm" data-app-dec="decline" data-app-id="${esc(app.id)}">Decline</button>
              </div>
            </div>
          `).join('')}
        </div>
      ` : '<p class="muted-note">No pending join requests right now.</p>';
      slot.querySelectorAll('[data-app-dec]').forEach((btn) => {
        btn.onclick = () => mutate(btn, async () => {
          const decision = btn.dataset.appDec;
          await request('membership/applications', {
            query: { id: club.id },
            form: { id: club.id, application: btn.dataset.appId, decision },
            csrf: data.csrf,
          });
          toast(decision === 'approve' ? 'Request approved!' : 'Request declined.');
          openClubApplications(club);
        });
      });
    });
  }

  // === REAL FLOW: FULL CLUB DETAIL MODAL ===
  function openClubModal(clubId, title) {
    showPanel(title || 'Club', async (slot) => {
      const data = await request('clubs/posts', { query: { id: clubId } });
      if (!slot.isConnected) return;
      const club = data.club || { id: clubId, name: title };
      const mem = data.membership || {};
      const appsCount = Number(data.pendingApplicationsCount) || 0;
      const iden = myIdentity();

      slot.innerHTML = `
        <div class="cm-club-hero">
          <div class="cm-hero-row">
            ${avatarHtml({ url: club.avatarUrl, kind: 'club', id: club.id, name: club.name, size: 'lg' })}
            <div class="cm-hero-copy">
              <div class="cm-club-badges">
                <span class="cm-flair-pill">${club.inviteOnly ? '🔒 Invite-Only' : '🌐 Public Club'}</span>
                ${club.tag ? `<span class="cm-flair-pill">${esc(club.tag)}</span>` : ''}
                ${club.owner ? '<span class="cm-flair-pill">★ Owner</span>' : ''}
                <span class="muted-note">${esc(club.membersCount || 1)} members</span>
              </div>
              ${club.description ? `<p style="margin:6px 0 0;font-size:14px">${esc(club.description)}</p>` : ''}
            </div>
          </div>
          <div class="cm-club-bar" style="margin-top:10px">
            ${mem.member
              ? `<button type="button" class="btn btn-primary btn-sm" id="cm-club-post">+ New Post / Poll</button>
                 <button type="button" class="btn btn-secondary btn-sm" id="cm-club-invite">✉️ Invite</button>
                 <button type="button" class="btn btn-secondary btn-sm" id="cm-club-members">👥 Members</button>
                 <button type="button" class="btn btn-secondary btn-sm" id="cm-club-pic">🎨 Club Pic</button>
                 ${mem.canReview ? `<button type="button" class="btn btn-secondary btn-sm" id="cm-club-apps">📋 Requests${appsCount ? ` (${appsCount})` : ''}</button>` : ''}
                 ${mem.canLeave ? `<button type="button" class="btn btn-secondary btn-sm" id="cm-club-leave">Leave</button>` : ''}`
              : mem.applicationPending
                ? `<span class="cm-flair-pill">⏳ Join request pending approval</span>`
                : `<button type="button" class="btn btn-primary btn-sm" id="cm-club-join">${club.inviteOnly ? 'Request to Join' : 'Join Club (+15 XP)'}</button>
                   <button type="button" class="btn btn-secondary btn-sm" id="cm-club-members">👥 Members</button>`}
          </div>
        </div>
        <div data-entry-posts></div>
      `;

      slot.querySelector('#cm-club-post')?.addEventListener('click', () => openComposer(club.id));
      slot.querySelector('#cm-club-invite')?.addEventListener('click', () => openInviteModal(club));
      slot.querySelector('#cm-club-members')?.addEventListener('click', () => openClubMembers(club));
      slot.querySelector('#cm-club-pic')?.addEventListener('click', () => {
        openClubPicStudio({
          club,
          onSave() {
            if (section === 'Clubs' || section === 'Discover') showDirectory();
            openClubModal(club.id, club.name);
          },
        });
      });
      slot.querySelector('#cm-club-apps')?.addEventListener('click', () => openClubApplications(club));
      slot.querySelector('#cm-club-join')?.addEventListener('click', (e) => mutate(e.currentTarget, async () => {
        const res = await request('membership', {
          form: { id: club.id, action: club.inviteOnly ? 'apply' : 'join', member: '1', author: iden.author },
          csrf: data.csrf,
        });
        if (res.applicationPending) toast('Join request sent to club owner!');
        else {
          recordRewardEvent('community_action', { xpOverride: 15 });
          toast(`Joined c/${club.name}!`);
        }
        openClubModal(club.id, club.name);
      }));
      slot.querySelector('#cm-club-leave')?.addEventListener('click', (e) => mutate(e.currentTarget, async () => {
        await request('membership', { form: { id: club.id, action: 'leave', member: '0' }, csrf: data.csrf });
        toast(`Left c/${club.name}.`);
        openClubModal(club.id, club.name);
      }));

      paintPosts(slot.querySelector('[data-entry-posts]'), data, null, false, '', () => openClubModal(club.id, club.name));
    });
  }

  // === REAL FLOW: CREATE WEEKLY CHALLENGE ===
  function openCreateChallenge() {
    openModal({
      title: 'Create Weekly Challenge',
      bodyHtml: `
        <form class="cm-form" id="cm-create-ch-form">
          <label>Challenge title
            <input name="title" required maxlength="80" placeholder="e.g. Weekend Sci-Fi Essay Sprint" />
          </label>
          <label>Description
            <textarea name="subtitle" rows="2" maxlength="180" required placeholder="What counts as a check-in?"></textarea>
          </label>
          <div class="cm-two-col">
            <label>Your weekly target
              <input type="number" name="myGoal" min="1" max="30" value="5" required />
            </label>
            <label>Unit label
              <input name="unit" maxlength="20" value="chapters" required placeholder="chapters / essays" />
            </label>
          </div>
          <label>Completion reward XP
            <select name="xpReward">
              <option value="100">+100 XP (Light)</option>
              <option value="150" selected>+150 XP (Standard)</option>
              <option value="250">+250 XP (Ambitious)</option>
            </select>
          </label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="cch-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="cch-submit">Launch Challenge (+30 XP)</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#cch-cancel').onclick = close;
        slot.querySelector('#cm-create-ch-form').onsubmit = (e) => {
          e.preventDefault();
          mutate(slot.querySelector('#cch-submit'), async () => {
            const fd = new FormData(e.target);
            await request('challenges/create', {
              form: {
                title: fd.get('title'),
                subtitle: fd.get('subtitle'),
                myGoal: fd.get('myGoal'),
                unit: fd.get('unit'),
                xpReward: fd.get('xpReward'),
              },
            });
            recordRewardEvent('community_action', { xpOverride: 30 });
            toast('Weekly Challenge launched!');
            close();
            showDirectory();
          });
        };
      },
    });
  }

  // === REAL FLOW: REPORT POST ===
  function openReportModal(postId, csrf) {
    openModal({
      title: 'Report Post',
      bodyHtml: `
        <form class="cm-form" id="cm-report-form">
          <label>Reason
            <select name="reason">
              <option value="Unmarked spoilers">Unmarked spoilers</option>
              <option value="Spam or off-topic">Spam or off-topic</option>
              <option value="Harassment or abusive">Harassment or abusive</option>
            </select>
          </label>
          <label>Details (optional)
            <textarea name="note" rows="3" maxlength="400" placeholder="Add brief context for club moderators…"></textarea>
          </label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="rep-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="rep-send">Submit Report</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#rep-cancel').onclick = close;
        slot.querySelector('#cm-report-form').onsubmit = (e) => {
          e.preventDefault();
          mutate(slot.querySelector('#rep-send'), async () => {
            const fd = new FormData(e.target);
            await request('reports', { form: { id: postId, reason: fd.get('reason'), note: fd.get('note') }, csrf });
            toast('Report submitted — thank you for keeping clubs helpful.');
            close();
          });
        };
      },
    });
  }

  // === REAL FLOW: BLOCKED USERS MANAGER ===
  function openBlockedUsers() {
    showPanel('Blocked Users', async (slot) => {
      const data = await request('blocks');
      if (!slot.isConnected) return;
      const people = data.people || [];
      slot.innerHTML = people.length ? `
        <div class="cards-stack">
          ${people.map((p) => `
            <div class="settings-row cm-dir-item">
              <div class="settings-row-title">${esc(p.name)}</div>
              <button type="button" class="btn btn-secondary btn-sm" data-unblock="${esc(p.id)}">Unblock</button>
            </div>
          `).join('')}
        </div>
      ` : '<p class="muted-note">You have not blocked anyone.</p>';
      slot.querySelectorAll('[data-unblock]').forEach((btn) => {
        btn.onclick = () => mutate(btn, async () => {
          await request('blocks', { form: { id: btn.dataset.unblock, blocked: '0' }, csrf: data.csrf });
          toast('User unblocked.');
          openBlockedUsers();
          if (section === 'People') showDirectory();
        });
      });
    });
  }

  // === REAL FLOW: PENDING INVITES LIST ===
  function openInvitesList() {
    showPanel('Club Invitations', async (slot) => {
      const data = await request('clubs/invites');
      if (!slot.isConnected) return;
      const invites = data.invites || [];
      slot.innerHTML = `
        <div style="display:flex;justify-content:flex-end;margin-bottom:10px">
          <button type="button" class="btn btn-primary btn-sm" id="cm-inv-enter-code">🎟️ Enter Invite Code</button>
        </div>
        ${invites.length ? `<div class="cards-stack">${invites.map((inv) => `
          <div class="post-card" style="padding:12px">
            <strong>c/${esc(inv.clubName)}</strong>
            <div class="muted-note" style="margin:4px 0">Invited ${esc(inv.invitedName)} · Code: <code>${esc(inv.code)}</code> · Status: <b>${esc(inv.status)}</b></div>
            ${inv.status === 'pending' ? `
              <div style="display:flex;gap:8px;margin-top:8px">
                <button type="button" class="btn btn-primary btn-sm" data-inv-act="accept" data-inv-id="${esc(inv.id)}">Accept &amp; Join</button>
                <button type="button" class="btn btn-secondary btn-sm" data-inv-act="decline" data-inv-id="${esc(inv.id)}">Decline</button>
              </div>
            ` : ''}
          </div>
        `).join('')}</div>` : '<p class="muted-note">No club invitations yet. Create or open a club to invite friends!</p>'}
      `;
      slot.querySelector('#cm-inv-enter-code').onclick = () => openJoinByCode();
      slot.querySelectorAll('[data-inv-act]').forEach((btn) => {
        btn.onclick = () => mutate(btn, async () => {
          const decision = btn.dataset.invAct;
          await request('clubs/invites/respond', { form: { id: btn.dataset.invId, decision }, csrf: data.csrf });
          function syncDmBadge() {
    request('messages').then((d) => {
      const next = Number(d?.unreadCount) || 0;
      if (next !== unreadDmCount && screen.isConnected) {
        unreadDmCount = next;
        const btn = screen.querySelector('[data-action="messages"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadDmCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadDmCount > 99 ? '99+' : String(unreadDmCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  syncInboxBadge();
  syncDmBadge();
          toast(decision === 'accept' ? 'Invitation accepted!' : 'Invitation declined.');
          openInvitesList();
        });
      });
    });
  }

  // === COMMUNITY OPTIONS (⋮) MENU ===
  function openOptionsMenu() {
    openModal({
      title: 'Community Options',
      bodyHtml: `
        <div class="cards-stack">
          <button type="button" class="settings-row" id="opt-create-club">
            <div><div class="settings-row-title">➕ Create a New Club</div><div class="settings-row-sub">Start a public or invite-only reading club</div></div><span>›</span>
          </button>
          <button type="button" class="settings-row" id="opt-join-code">
            <div><div class="settings-row-title">🎟️ Join Club by Invite Code</div><div class="settings-row-sub">Enter an INK-XXXX code from a friend</div></div><span>›</span>
          </button>
          <button type="button" class="settings-row" id="opt-invites">
            <div><div class="settings-row-title">✉️ Club Invitations</div><div class="settings-row-sub">View sent &amp; pending invitations</div></div><span>›</span>
          </button>
          <button type="button" class="settings-row" id="opt-blocked">
            <div><div class="settings-row-title">🚫 Blocked Users</div><div class="settings-row-sub">Review or unblock hidden accounts</div></div><span>›</span>
          </button>
        </div>
      `,
      onMount(slot, close) {
        slot.querySelector('#opt-create-club').onclick = () => { close(); openCreateClub(); };
        slot.querySelector('#opt-join-code').onclick = () => { close(); openJoinByCode(); };
        slot.querySelector('#opt-invites').onclick = () => { close(); openInvitesList(); };
        slot.querySelector('#opt-blocked').onclick = () => { close(); openBlockedUsers(); };
      },
    });
  }

  function bindChallenges(container, data, onUpdated) {
    container.querySelector('#cm-new-challenge')?.addEventListener('click', openCreateChallenge);
    container.querySelectorAll('[data-ch-join]').forEach((btn) => {
      btn.onclick = () => mutate(btn, async () => {
        const id = btn.dataset.chJoin;
        const joined = btn.getAttribute('aria-pressed') === 'true';
        await request('challenges/join', { form: { id, join: joined ? '0' : '1' }, csrf: data?.csrf });
        if (!joined) recordRewardEvent('community_action', { xpOverride: 15 });
        await onUpdated();
      });
    });
    container.querySelectorAll('[data-ch-checkin]').forEach((btn) => {
      btn.onclick = () => mutate(btn, async () => {
        const id = btn.dataset.chCheckin;
        btn.textContent = 'Checking in…';
        const res = await request('challenges/checkin', { form: { id }, csrf: data?.csrf });
        recordRewardEvent('community_action', { xpOverride: res.xpAwarded || 35 });
        if (res.completedNow) toast('Challenge complete! Bonus XP awarded!');
        await onUpdated();
      });
    });
  }

  function bindPrompt(container, data) {
    container.querySelector('#cm-prompt-open')?.addEventListener('click', () => {
      promptBoxOpen = true;
      feed();
    });
    container.querySelector('#cm-prompt-cancel')?.addEventListener('click', () => {
      promptBoxOpen = false;
      feed();
    });
    container.querySelector('#cm-jump-challenges')?.addEventListener('click', () => {
      section = 'Discover';
      refresh();
    });
    container.querySelector('#cm-prompt-form')?.addEventListener('submit', (e) => {
      e.preventDefault();
      const submitBtn = e.target.querySelector('button[type="submit"]');
      mutate(submitBtn, async () => {
        const text = e.target.elements.text.value.trim();
        if (!text) return;
        const iden = myIdentity();
        await request('prompt/answer', {
          form: { text, club: data?.dailyPrompt?.clubId || 2, author: iden.author, handle: iden.handle },
          csrf: data?.csrf,
        });
        promptBoxOpen = false;
        recordRewardEvent('community_action', { xpOverride: 40 });
        toast('Answer posted to Today’s Question!');
        await feed();
      });
    });
  }

  function bindBuddyCard(card, post, csrf) {
    const box = card.querySelector(`[data-buddy-box="${post.id}"]`);
    if (!box) return;
    box.querySelector('[data-br-join]')?.addEventListener('click', (e) => mutate(e.currentTarget, async () => {
      const wantJoin = !post.buddyRead.joined;
      const res = await request('buddy-read', { form: { id: post.id, join: wantJoin ? '1' : '0' }, csrf });
      if (res.buddyRead) {
        post.buddyRead = res.buddyRead;
        if (wantJoin) recordRewardEvent('community_action', { xpOverride: 20 });
        box.outerHTML = buddyReadHtml(post);
        bindBuddyCard(card, post, csrf);
      }
    }));
    box.querySelector('[data-br-step]')?.addEventListener('click', (e) => mutate(e.currentTarget, async () => {
      const nextCh = Math.min(Number(post.buddyRead.totalChapters) || 12, (Number(post.buddyRead.myChapter) || 0) + 1);
      const res = await request('buddy-read', { form: { id: post.id, join: '1', chapter: String(nextCh) }, csrf });
      if (res.buddyRead) {
        post.buddyRead = res.buddyRead;
        recordRewardEvent('community_action', { xpOverride: 25 });
        box.outerHTML = buddyReadHtml(post);
        bindBuddyCard(card, post, csrf);
      }
    }));
    box.querySelector('[data-br-note-form]')?.addEventListener('submit', (e) => {
      e.preventDefault();
      const input = e.target.elements.note;
      const note = input.value.trim();
      if (!note) return;
      const iden = myIdentity();
      mutate(e.target.querySelector('button'), async () => {
        const res = await request('buddy-read', {
          form: { id: post.id, chapter: String(post.buddyRead.myChapter || 1), note, author: iden.author, handle: iden.handle },
          csrf,
        });
        if (res.buddyRead) {
          post.buddyRead = res.buddyRead;
          recordRewardEvent('community_action', { xpOverride: 25 });
          toast(`Spoiler-locked note added at Ch. ${post.buddyRead.myChapter}!`);
          box.outerHTML = buddyReadHtml(post);
          bindBuddyCard(card, post, csrf);
        }
      });
    });
  }

  function paintPosts(slot, data, reload, append = false, headerHtml = '', onDeleted = null) {
    const posts = data.posts || [];
    if (!append) slot.innerHTML = headerHtml;
    slot.querySelector('[data-next]')?.remove();
    const page = document.createElement('div');
    page.className = 'cm-post-list';
    page.innerHTML = posts.length ? posts.map(postCard).join('') : append ? '' : '<p class="muted-note">No posts yet. Start the first discussion, poll, or buddy read!</p>';
    slot.append(page);

    page.querySelectorAll('[data-post]').forEach((card, index) => {
      const post = posts[index];
      card.querySelector('[data-open-club-id]')?.addEventListener('click', (e) => {
        const cid = e.currentTarget.dataset.openClubId;
        if (cid) openClubModal(cid, e.currentTarget.dataset.openClubName);
      });
      card.querySelector('[data-open-person-id]')?.addEventListener('click', (e) => {
        const pid = e.currentTarget.dataset.openPersonId;
        if (pid) openPersonModal(pid, e.currentTarget.dataset.openPersonName);
      });
      card.querySelectorAll('[data-thread]').forEach((button) => { button.onclick = () => openThread(post.id, post.title); });
      card.querySelector('[data-spoiler]')?.addEventListener('click', (event) => {
        card.querySelector('.cm-post-body').hidden = false;
        event.currentTarget.remove();
      });
      card.querySelector('[data-image]')?.addEventListener('click', (event) => {
        openModal({ title: post.title, wide: true, bodyHtml: `<img class="cm-preview" src="${esc(event.currentTarget.dataset.image)}" alt="" />` });
      });
      bindBuddyCard(card, post, data.csrf);
      card.querySelectorAll('[data-emoji]').forEach((button) => {
        button.onclick = () => mutate(button, async () => {
          const em = button.dataset.emoji;
          const res = await request('emoji', { form: { id: post.id, emoji: em }, csrf: data.csrf });
          post.emojis = res.emojis || {};
          post.myEmojis = res.myEmojis || [];
          const mine = new Set(post.myEmojis);
          card.querySelectorAll('[data-emoji]').forEach((b) => {
            const k = b.dataset.emoji;
            const c = Number(post.emojis[k]) || 0;
            const on = mine.has(k);
            b.classList.toggle('active', on);
            b.setAttribute('aria-pressed', String(on));
            b.innerHTML = `${k}${c > 0 ? ` <span>${c}</span>` : ''}`;
          });
          if (mine.has(em)) recordRewardEvent('community_action', { xpOverride: 10 });
        });
      });
      card.querySelectorAll('[data-vote]').forEach((button) => {
        button.onclick = () => mutate(button, async () => {
          const value = Number(button.dataset.vote);
          const result = await request('reactions', { form: { id: post.id, vote: post.vote === value ? 0 : value }, csrf: data.csrf });
          post.vote = result.vote;
          card.querySelectorAll('[data-vote]').forEach((vote) => vote.setAttribute('aria-pressed', Number(vote.dataset.vote) === post.vote));
          card.querySelector('.cm-score').textContent = result.score;
          if (result.vote === 1) recordRewardEvent('community_action', { xpOverride: 10 });
        });
      });
      const save = card.querySelector('[data-save]');
      save.onclick = () => mutate(save, async () => {
        const result = await request('saved', { form: { id: post.id, saved: post.saved ? '0' : '1' }, csrf: data.csrf });
        post.saved = result.saved;
        save.textContent = post.saved ? '★ Saved' : '☆ Save';
        save.setAttribute('aria-pressed', Boolean(post.saved));
      });
      card.querySelector('[data-delete-post]')?.addEventListener('click', (e) => mutate(e.currentTarget, async () => {
        await request('posts/delete', { form: { id: post.id }, csrf: data.csrf });
        card.remove();
        toast('Post deleted.');
        onDeleted?.();
      }));
      card.querySelector('[data-report-post]')?.addEventListener('click', () => openReportModal(post.id, data.csrf));
      card.querySelectorAll('[data-option]').forEach((button) => {
        button.onclick = () => mutate(button, async () => {
          const result = await request('poll', { form: { id: post.id, option: button.dataset.option }, csrf: data.csrf });
          if (!result.poll) return;
          const votes = result.poll.options.reduce((sum, choice) => sum + Number(choice.votes), 0);
          for (const choice of result.poll.options) {
            const option = [...card.querySelectorAll('[data-option]')].find((el) => el.dataset.option === String(choice.id));
            if (!option) continue;
            const pct = votes ? Math.round((100 * choice.votes) / votes) : 0;
            option.style.setProperty('--poll-pct', `${pct}%`);
            option.lastElementChild.textContent = `${pct}% (${choice.votes})`;
            option.setAttribute('aria-pressed', choice.id === result.poll.myVote);
          }
          if (result.poll.myVote) recordRewardEvent('community_action', { xpOverride: 15 });
        });
      });
    });

    if (data.next != null && reload) {
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = 'Load more';
      button.className = 'btn btn-secondary';
      button.dataset.next = '';
      button.onclick = () => mutate(button, () => reload(data.next));
      slot.append(button);
    }
  }

  async function feed(before) {
    const route = mode === 'Following' ? 'feed' : 'for-you';
    const [data, chData] = await Promise.all([
      request(route, { query: route === 'feed' ? { sort, before } : {} }),
      before == null ? request('challenges').catch(() => null) : Promise.resolve(challengesCache),
    ]);
    if (chData) challengesCache = chData;
    if (!screen.isConnected) return;
    const headerHtml = before == null && challengesCache ? dailyPromptCardHtml(challengesCache) : '';
    paintPosts(content, data, feed, before != null, headerHtml);
    if (before == null && challengesCache) bindPrompt(content, challengesCache);
  }

  function directoryRows(items, kind, csrf) {
    return items.length ? items.map((item) => {
      const isJoined = kind === 'club' ? Boolean(item.member) : Boolean(item.following);
      const isInviteOnly = kind === 'club' && Boolean(item.inviteOnly);
      const toggleLabel = kind === 'club'
        ? (isJoined ? 'Joined ✓' : isInviteOnly ? 'Request' : 'Join')
        : (isJoined ? 'Following' : 'Follow');
      const metaBadges = kind === 'club'
        ? `${isInviteOnly ? '🔒 Invite-Only · ' : ''}${item.membersCount ? `${item.membersCount} members · ` : ''}`
        : (item.handle ? `@${item.handle} · ` : '');
      return `
        <div class="settings-row cm-dir-item">
          <button type="button" class="cm-directory-row" data-${kind}="${esc(item.id)}">
            ${avatarHtml({ url: item.avatarUrl, kind, id: item.id, name: item.name, size: 'md' })}
            <span class="cm-dir-copy"><strong>${esc(item.name)}</strong><small>${esc(metaBadges + (item.description || item.bio || item.reason || ''))}</small></span>
          </button>
          <button type="button" class="btn ${isJoined ? 'btn-secondary' : 'btn-primary'} btn-sm" data-toggle-${kind}="${esc(item.id)}" data-state="${isJoined ? '1' : '0'}" data-invite-only="${isInviteOnly ? '1' : '0'}" data-csrf="${esc(csrf || '')}">${toggleLabel}</button>
        </div>`;
    }).join('') : '<p class="muted-note">No matches found.</p>';
  }

  async function showDirectory() {
    const route = section.toLowerCase();
    const query = route === 'clubs' && clubSearchTerm
      ? { keyword: clubSearchTerm }
      : route === 'people' && peopleSearchTerm
        ? { keyword: peopleSearchTerm }
        : {};
    const [data, chData] = await Promise.all([
      request(route, { query }),
      route === 'discover' ? request('challenges').catch(() => null) : Promise.resolve(null),
    ]);
    if (chData) challengesCache = chData;
    if (!screen.isConnected) return;
    const discover = route === 'discover';

    if (discover) {
      content.innerHTML = `
        ${chData ? challengesAndCircleHtml(chData) : ''}
        <h2 class="cm-sec-heading">Interests</h2><div class="cm-topics">${Object.entries(data.topics || {}).map(([key, label]) =>
          `<button type="button" class="chip" data-topic="${esc(key)}" aria-pressed="${(data.selected || []).includes(key)}">${esc(label)}</button>`).join('')}</div>
        <h2 class="cm-sec-heading">People to follow</h2>${directoryRows(data.people || [], 'person', data.csrf)}
        <div class="cm-sec-bar" style="margin-top:14px">
          <h2 class="cm-sec-heading" style="margin:0">Clubs to explore</h2>
          <button type="button" class="btn btn-secondary btn-sm" id="cm-disc-create-club">+ Create Club</button>
        </div>
        ${directoryRows(data.clubs || [], 'club', data.csrf)}
        <h2 class="cm-sec-heading">Trending discussions</h2><div data-trending></div>`;
      content.querySelector('#cm-disc-create-club')?.addEventListener('click', openCreateClub);
    } else if (route === 'clubs') {
      content.innerHTML = `
        <div class="cm-dir-toolbar">
          <form class="search-row" id="cm-club-search-form" style="margin:0;flex:1">
            <input class="input" name="q" type="search" value="${esc(clubSearchTerm)}" placeholder="Search clubs by name or topic…" aria-label="Search clubs" />
            <button type="submit" class="btn btn-secondary btn-sm">Search</button>
          </form>
          <div class="cm-dir-btn-row">
            <button type="button" class="btn btn-primary btn-sm" id="cm-btn-create-club">+ Create Club</button>
            <button type="button" class="btn btn-secondary btn-sm" id="cm-btn-join-code">🎟️ Join by Code</button>
          </div>
        </div>
        ${directoryRows(data.clubs || [], 'club', data.csrf)}
      `;
      content.querySelector('#cm-btn-create-club').onclick = openCreateClub;
      content.querySelector('#cm-btn-join-code').onclick = () => openJoinByCode();
      content.querySelector('#cm-club-search-form').onsubmit = (e) => {
        e.preventDefault();
        clubSearchTerm = e.target.elements.q.value.trim();
        showDirectory();
      };
    } else {
      content.innerHTML = `
        <div class="cm-dir-toolbar">
          <form class="search-row" id="cm-people-search-form" style="margin:0;flex:1">
            <input class="input" name="q" type="search" value="${esc(peopleSearchTerm)}" placeholder="Search readers…" aria-label="Search people" />
            <button type="submit" class="btn btn-secondary btn-sm">Search</button>
          </form>
          <button type="button" class="btn btn-secondary btn-sm" id="cm-btn-blocked">Blocked Users</button>
        </div>
        ${directoryRows(data.people || [], 'person', data.csrf)}
      `;
      content.querySelector('#cm-btn-blocked').onclick = openBlockedUsers;
      content.querySelector('#cm-people-search-form').onsubmit = (e) => {
        e.preventDefault();
        peopleSearchTerm = e.target.elements.q.value.trim();
        showDirectory();
      };
    }

    if (discover && chData) bindChallenges(content, chData, showDirectory);
    if (discover) paintPosts(content.querySelector('[data-trending]'), { posts: data.trending, csrf: data.csrf });

    content.querySelectorAll('[data-leader-person]').forEach((row) => {
      row.style.cursor = 'pointer';
      row.onclick = () => openPersonModal(row.dataset.leaderPerson, row.dataset.leaderName);
    });
    content.querySelectorAll('[data-person]').forEach((button) => {
      button.onclick = () => openPersonModal(button.dataset.person, button.querySelector('strong').textContent);
    });
    content.querySelectorAll('[data-club]').forEach((button) => {
      button.onclick = () => openClubModal(button.dataset.club, button.querySelector('strong').textContent);
    });
    content.querySelectorAll('[data-toggle-club]').forEach((button) => {
      button.onclick = () => mutate(button, async () => {
        const want = button.dataset.state !== '1';
        const inviteOnly = button.dataset.inviteOnly === '1';
        const iden = myIdentity();
        const res = await request('membership', {
          form: { id: button.dataset.toggleClub, action: want && inviteOnly ? 'apply' : want ? 'join' : 'leave', member: want ? '1' : '0', author: iden.author },
          csrf: button.dataset.csrf,
        });
        if (res.applicationPending) toast('Join request sent to club owner!');
        else if (want) recordRewardEvent('community_action', { xpOverride: 15 });
        showDirectory();
      });
    });
    content.querySelectorAll('[data-toggle-person]').forEach((button) => {
      button.onclick = () => mutate(button, async () => {
        const want = button.dataset.state !== '1';
        await request('people', { form: { id: button.dataset.togglePerson, follow: want ? '1' : '0' }, csrf: button.dataset.csrf });
        if (want) recordRewardEvent('community_action', { xpOverride: 10 });
        showDirectory();
      });
    });
    const topics = new Set(data.selected || []);
    content.querySelectorAll('[data-topic]').forEach((button) => {
      button.onclick = () => mutate(button, async () => {
        const next = new Set(topics);
        if (next.has(button.dataset.topic)) next.delete(button.dataset.topic);
        else next.add(button.dataset.topic);
        await request('discover', { form: { operation: 'interests', topics: [...next].join(',') }, csrf: data.csrf });
        refresh();
      });
    });
  }

  function openPersonModal(personId, title) {
    showPanel(title, async (slot) => {
      const data = await request('people/profile', { query: { id: personId } });
      if (!slot.isConnected) return;
      let personTab = 'posts';
      const clubs = data.clubs || [];

      function paintPerson() {
        slot.innerHTML = `
          <div class="cm-club-hero ig-person-hero">
            <div class="ig-header-row" style="margin-bottom:10px">
              ${avatarHtml({ url: data.avatarUrl, kind: 'person', id: personId, name: data.name || title, size: 'lg', isMe: Number(personId) === 1 })}
              <div class="ig-stats-bar">
                <div class="ig-stat"><strong>${esc(data.postsCount ?? (data.posts?.length || 0))}</strong><span>Posts</span></div>
                <div class="ig-stat"><strong>${esc(data.followersCount || 0)}</strong><span>Followers</span></div>
                <div class="ig-stat"><strong>${esc(data.followingCount || 0)}</strong><span>Following</span></div>
              </div>
            </div>
            ${data.handle ? `<div class="profile-handle" style="font-size:13.5px;font-weight:700;margin-bottom:4px">@${esc(data.handle)}</div>` : ''}
            ${data.bio ? `<p style="margin:0 0 6px;font-size:14px">${esc(data.bio)}</p>` : ''}
            ${(data.interests || []).length ? `<div class="cm-club-badges" style="margin-bottom:10px">${data.interests.map((t) => `<span class="cm-flair-pill">${esc(t)}</span>`).join('')}</div>` : ''}
            <div class="ig-action-row">
              <button type="button" class="btn ${data.following ? 'btn-secondary' : 'btn-primary'} btn-sm" id="cm-prof-follow" data-state="${data.following ? '1' : '0'}">${data.following ? 'Following' : 'Follow'}</button>
              <button type="button" class="btn btn-secondary btn-sm" id="cm-prof-msg">💬 Message</button>
              <button type="button" class="btn btn-secondary btn-sm" id="cm-prof-block">Block</button>
            </div>
          </div>
          <div class="ig-tabs" style="margin-bottom:10px">
            <button type="button" class="ig-tab ${personTab === 'posts' ? 'active' : ''}" data-ptab="posts">⊞ Posts (${(data.posts || []).length})</button>
            <button type="button" class="ig-tab ${personTab === 'clubs' ? 'active' : ''}" data-ptab="clubs">🏛️ Clubs (${clubs.length})</button>
          </div>
          <div data-entry-posts></div>
        `;
        slot.querySelectorAll('[data-ptab]').forEach((b) => {
          b.onclick = () => { personTab = b.dataset.ptab; paintPerson(); };
        });
        slot.querySelector('#cm-prof-follow').onclick = (e) => mutate(e.currentTarget, async () => {
          const btn = e.currentTarget;
          const want = btn.dataset.state !== '1';
          await request('people', { form: { id: personId, follow: want ? '1' : '0' }, csrf: data.csrf });
          data.following = want;
          if (want) recordRewardEvent('community_action', { xpOverride: 10 });
          paintPerson();
        });
        slot.querySelector('#cm-prof-msg').onclick = () => {
          openDirectChat({
            peerId: personId,
            peerName: data.name || title,
            peerHandle: data.handle || '',
            peerAvatarUrl: data.avatarUrl || '',
            onChanged: syncDmBadge,
          });
        };
        slot.querySelector('#cm-prof-block').onclick = (e) => mutate(e.currentTarget, async () => {
          await request('blocks', { form: { id: personId, blocked: '1' }, csrf: data.csrf });
          toast(`Blocked ${data.name || title}.`);
          document.getElementById('modal-close-btn')?.click();
          if (section === 'People') await showDirectory();
          else refresh();
        });
        const area = slot.querySelector('[data-entry-posts]');
        if (personTab === 'posts') {
          paintPosts(area, data);
        } else {
          area.innerHTML = clubs.length ? clubs.map((c) => `
            <div class="settings-row cm-dir-item">
              <button type="button" class="cm-directory-row" data-pclub="${esc(c.id)}" data-pclub-name="${esc(c.name)}">
                ${avatarHtml({ url: c.avatarUrl, kind: 'club', id: c.id, name: c.name, size: 'md' })}
                <span class="cm-dir-copy"><strong>${esc(c.name)}</strong><small>${esc(c.description || '')}</small></span>
              </button>
            </div>
          `).join('') : '<p class="muted-note">No public clubs yet.</p>';
          area.querySelectorAll('[data-pclub]').forEach((b) => {
            b.onclick = () => openClubModal(b.dataset.pclub, b.dataset.pclubName);
          });
        }
      }
      paintPerson();
    });
  }

  function showPanel(title, load) {
    openModal({
      title,
      fullscreen: true,
      bodyHtml: '<div>Loading…</div>',
      onMount(slot) {
        const retry = () => load(slot).catch((error) => { if (slot.isConnected) recover(slot, error, retry); });
        retry();
      },
    });
  }

  function openSearch() {
    openModal({
      title: 'Search Community',
      bodyHtml: '<form class="cm-form"><label>Search posts<input type="search" name="query" required /></label><button class="btn btn-primary">Search</button></form><div data-results></div>',
      onMount(slot) {
        const form = slot.querySelector('form');
        form.onsubmit = (event) => {
          event.preventDefault();
          mutate(form.querySelector('button'), async () => {
            const query = form.elements.query.value.trim();
            if (query) paintPosts(slot.querySelector('[data-results]'), await request('search', { query: { q: query } }));
          });
        };
      },
    });
  }

  // === REAL FLOW: FULL COMPOSER (POST / POLL / BUDDY READ) ===
  function openComposer(preselectedClubId = null) {
    showPanel('New Post', async (slot) => {
      const data = await request('clubs');
      if (!slot.isConnected) return;
      const clubs = (data.clubs || []).filter((item) => item.member);
      if (!clubs.length) {
        slot.innerHTML = `<p class="muted-note">Join or create a club to publish posts, polls, and buddy reads.</p>
          <button type="button" class="btn btn-primary btn-sm" id="cm-no-club-create">+ Create a Club</button>`;
        slot.querySelector('#cm-no-club-create').onclick = openCreateClub;
        return;
      }
      const rw = getRewardsSnapshot();
      let postKind = 'post';
      slot.innerHTML = `<form class="cm-form" id="cm-composer-form">
        <div class="cm-composer-tabs" role="group" aria-label="Post type">
          <button type="button" class="chip active" data-pk="post">📝 Discussion</button>
          <button type="button" class="chip" data-pk="poll">📊 Poll</button>
          <button type="button" class="chip" data-pk="buddy">📚 Buddy Read</button>
          <button type="button" class="btn btn-secondary btn-sm" id="cm-fill-progress" style="margin-left:auto">✨ My Streak</button>
        </div>
        <label>Club<select name="club">${clubs.map((item) => `<option value="${esc(item.id)}" ${String(item.id) === String(preselectedClubId) ? 'selected' : ''}>${esc(item.name)}</option>`).join('')}</select></label>
        <label>Title<input name="title" maxlength="120" required placeholder="Headline for the club…" /></label>
        <label>Post<textarea name="text" required rows="4" maxlength="4000" placeholder="Share your thoughts, review, or discussion starter…"></textarea></label>

        <div id="cm-poll-builder" class="cm-sub-card" hidden>
          <strong style="font-size:13.5px">📊 Poll Settings</strong>
          <label>Poll question<input name="pollQuestion" maxlength="120" placeholder="e.g. Which book should we read next?" /></label>
          <div id="cm-poll-opts-list" style="display:grid;gap:6px">
            <input class="input" name="pollOpt" maxlength="80" placeholder="Option 1" />
            <input class="input" name="pollOpt" maxlength="80" placeholder="Option 2" />
            <input class="input" name="pollOpt" maxlength="80" placeholder="Option 3 (optional)" />
          </div>
          <button type="button" class="btn btn-secondary btn-sm" id="cm-add-poll-opt" style="justify-self:start">+ Add option</button>
        </div>

        <div id="cm-buddy-builder" class="cm-sub-card" hidden>
          <strong style="font-size:13.5px">📚 Buddy Read Settings</strong>
          <label>Book / Series title<input name="buddyBook" maxlength="100" placeholder="e.g. Dune, Planetes Vol. 1" /></label>
          <div class="cm-two-col">
            <label>Total chapters<input type="number" name="buddyTotalChapters" min="1" max="200" value="12" /></label>
            <label>Milestone chapter<input type="number" name="buddyTargetChapter" min="1" max="200" value="6" /></label>
          </div>
          <label>Spoiler-locked milestone note (optional)
            <input name="buddyMilestoneNote" maxlength="240" placeholder="Unlocked once members reach the milestone chapter…" />
          </label>
        </div>

        <div class="cm-two-col">
          <label>Flair<select name="flair">
            <option value="Discussion">Discussion</option>
            <option value="Poll">Poll</option>
            <option value="Buddy Read">Buddy Read</option>
            <option value="Recommendation">Recommendation</option>
            <option value="Micro-Review">Micro-Review</option>
            <option value="Achievement">Achievement</option>
            <option value="Quote Card">Quote Card</option>
          </select></label>
          <label>Audience<select name="audience">
            <option value="public">Public</option>
            <option value="members">Club members only</option>
          </select></label>
        </div>
        <label class="cm-check-row"><input name="spoiler" type="checkbox" value="1" /><span>Contains spoilers (blur body until clicked)</span></label>
        <button type="submit" class="btn btn-primary" id="cm-pub-btn">Publish (+30 XP)</button>
      </form>`;

      const form = slot.querySelector('#cm-composer-form');
      const publish = slot.querySelector('#cm-pub-btn');
      const pollBox = slot.querySelector('#cm-poll-builder');
      const buddyBox = slot.querySelector('#cm-buddy-builder');
      const pollList = slot.querySelector('#cm-poll-opts-list');

      slot.querySelectorAll('[data-pk]').forEach((btn) => {
        btn.onclick = () => {
          postKind = btn.dataset.pk;
          slot.querySelectorAll('[data-pk]').forEach((b) => b.classList.toggle('active', b === btn));
          pollBox.hidden = postKind !== 'poll';
          buddyBox.hidden = postKind !== 'buddy';
          if (postKind === 'poll') form.elements.flair.value = 'Poll';
          else if (postKind === 'buddy') form.elements.flair.value = 'Buddy Read';
          else if (['Poll', 'Buddy Read'].includes(form.elements.flair.value)) form.elements.flair.value = 'Discussion';
        };
      });

      slot.querySelector('#cm-add-poll-opt').onclick = (e) => {
        e.preventDefault();
        e.stopPropagation();
        const count = pollList.querySelectorAll('input[name="pollOpt"]').length;
        if (count >= 6) { toast('Maximum 6 poll options.'); return; }
        const inp = document.createElement('input');
        inp.className = 'input';
        inp.name = 'pollOpt';
        inp.maxLength = 80;
        inp.placeholder = `Option ${count + 1}`;
        pollList.appendChild(inp);
        inp.focus();
      };

      slot.querySelector('#cm-fill-progress').onclick = () => {
        form.elements.title.value = `Reading Check-In · Lv ${rw.rank.level} ${rw.rank.title} 🔥`;
        form.elements.text.value = `Checking in with a ${rw.streak}-day streak, ${rw.rank.xp} XP, and ${rw.unlockedCount}/${rw.totalAchievements} badges unlocked on Inkframe! What is everyone reading or listening to this week?`;
      };

      form.onsubmit = (event) => {
        event.preventDefault();
        mutate(publish, async () => {
          const iden = myIdentity();
          const payload = {
            club: form.elements.club.value,
            title: form.elements.title.value.trim(),
            text: form.elements.text.value.trim(),
            flair: form.elements.flair.value,
            audience: form.elements.audience.value,
            author: iden.author,
            handle: iden.handle,
          };
          if (form.elements.spoiler.checked) payload.spoiler = '1';

          if (postKind === 'poll') {
            const q = form.elements.pollQuestion.value.trim();
            const opts = [...pollList.querySelectorAll('input[name="pollOpt"]')]
              .map((el) => el.value.trim()).filter(Boolean);
            if (!q || opts.length < 2) {
              toast('Enter a poll question and at least 2 options.');
              return;
            }
            payload.pollQuestion = q;
            payload.pollOptions = opts.join('||');
          } else if (postKind === 'buddy') {
            const book = form.elements.buddyBook.value.trim();
            if (!book) {
              toast('Enter the book or series title for your Buddy Read.');
              return;
            }
            payload.buddyBook = book;
            payload.buddyTotalChapters = form.elements.buddyTotalChapters.value || '12';
            payload.buddyTargetChapter = form.elements.buddyTargetChapter.value || '6';
            payload.buddyMilestoneNote = form.elements.buddyMilestoneNote.value.trim();
          }

          await request('publishing', { form: payload, csrf: data.csrf });
          recordRewardEvent('community_action', { xpOverride: 30 });
          toast(postKind === 'poll' ? 'Poll published!' : postKind === 'buddy' ? 'Buddy Read started!' : 'Posted to club!');
          if (slot.isConnected) document.getElementById('modal-close-btn').click();
          if (preselectedClubId) openClubModal(preselectedClubId, form.elements.club.selectedOptions[0]?.textContent || 'Club');
          else refresh();
        });
      };
    });
  }

  // === REAL FLOW: DISCUSSION THREAD WITH REPLY UPVOTING & WATCH ===
  function openThread(id, title) {
    showPanel(title || 'Discussion', async (slot) => {
      const data = await request('discussion', { query: { id } });
      if (!slot.isConnected) return;
      let watching = Boolean(data.watching);
      slot.innerHTML = `
        <div style="display:flex;justify-content:flex-end;margin-bottom:8px">
          <button type="button" class="btn btn-secondary btn-sm" id="cm-watch-btn">${watching ? '🔕 Watching' : '🔔 Watch Thread'}</button>
        </div>
        <p class="cm-discussion-text">${esc(data.post?.text || '')}</p>
        <div class="cards-stack">
          ${(data.comments || []).map((comment) => `
            <div class="settings-row cm-reply-row">
              ${avatarHtml({ url: comment.authorAvatarUrl || comment.authorProfile?.avatarUrl, kind: 'person', id: comment.authorId || comment.authorProfile?.id || 1, name: comment.author, size: 'sm', isMe: Number(comment.authorId) === 1 })}
              <div style="flex:1;min-width:0">
                <strong>${esc(comment.author)} <small style="color:var(--muted);font-weight:500">@${esc(comment.handle || 'reader')}</small></strong>
                <p class="cm-discussion-text" style="margin:4px 0 0">${esc(comment.text)}</p>
              </div>
              <button type="button" class="btn btn-secondary btn-sm" data-reply-vote="${esc(comment.id)}" data-vote-state="${comment.vote === 1 ? '1' : '0'}" aria-pressed="${comment.vote === 1}">↑ <span>${esc(comment.score ?? comment.likes ?? 0)}</span></button>
            </div>
          `).join('') || '<p class="muted-note">No replies yet — start the conversation! Tip: tag @maya_lin or @sora_t.</p>'}
        </div>
        <form class="cm-form" style="margin-top:12px">
          <label>Reply<textarea name="message" rows="3" maxlength="2000" required placeholder="Write a reply (use @handle to mention someone)…"></textarea></label>
          <button class="btn btn-primary">Reply (+20 XP)</button>
        </form>`;

      slot.querySelector('#cm-watch-btn').onclick = (e) => {
        const watchBtn = e.currentTarget;
        mutate(watchBtn, async () => {
          const next = !watching;
          await request('watch', { form: { id, watch: next ? '1' : '0' }, csrf: data.watchCsrf || data.csrf });
          watching = next;
          watchBtn.textContent = watching ? '🔕 Watching' : '🔔 Watch Thread';
          watchBtn.setAttribute('aria-pressed', String(watching));
          toast(watching ? 'Watching thread for replies.' : 'Stopped watching thread.');
        });
      };

      slot.querySelectorAll('[data-reply-vote]').forEach((btn) => {
        btn.onclick = () => mutate(btn, async () => {
          const rid = btn.dataset.replyVote;
          const nextVote = btn.dataset.voteState === '1' ? 0 : 1;
          const res = await request('reactions', { form: { id, reply: rid, vote: String(nextVote) }, csrf: data.replyVoteCsrf || data.csrf });
          btn.dataset.voteState = res.vote === 1 ? '1' : '0';
          btn.setAttribute('aria-pressed', String(res.vote === 1));
          btn.querySelector('span').textContent = res.score;
          if (res.vote === 1) recordRewardEvent('community_action', { xpOverride: 10 });
        });
      });

      const form = slot.querySelector('form');
      form.onsubmit = (event) => {
        event.preventDefault();
        mutate(form.querySelector('button'), async () => {
          const text = form.elements.message.value.trim();
          if (!text) return;
          const iden = myIdentity();
          await request('discussion', {
            query: { id },
            form: { text, message: text, author: iden.author, handle: iden.handle },
            csrf: data.csrf,
          });
          recordRewardEvent('community_action', { xpOverride: 20 });
          function syncDmBadge() {
    request('messages').then((d) => {
      const next = Number(d?.unreadCount) || 0;
      if (next !== unreadDmCount && screen.isConnected) {
        unreadDmCount = next;
        const btn = screen.querySelector('[data-action="messages"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadDmCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadDmCount > 99 ? '99+' : String(unreadDmCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  syncInboxBadge();
  syncDmBadge();
          if (slot.isConnected) openThread(id, title);
        });
      };
    });
  }

  // === REAL FLOW: ACTIONABLE INBOX (INCLUDING CLUB INVITES) ===
  function openInbox() {
    showPanel('Inbox', async (slot) => {
      const data = await request('inbox');
      if (!slot.isConnected) return;
      unreadInboxCount = Number(data.unreadCount) || 0;
      slot.innerHTML = `
        ${unreadInboxCount > 0 ? '<div style="display:flex;justify-content:flex-end;margin-bottom:8px"><button type="button" class="btn btn-secondary btn-sm" id="cm-mark-all-inbox">Mark all read</button></div>' : ''}
        ${(data.items || []).map((item) => item.kind === 'club-invite' && item.inviteId
          ? `<div class="settings-row" style="flex-direction:column;align-items:stretch;gap:8px">
              <div><div class="settings-row-title">${item.seen ? '' : '• '}✉️ ${esc(item.title)}</div><div class="settings-row-sub">${esc(item.detail)}</div></div>
              <div style="display:flex;gap:8px">
                <button type="button" class="btn btn-primary btn-sm" data-inbox-inv="accept" data-inv-id="${esc(item.inviteId)}" data-club-id="${esc(item.clubId || '')}">Accept &amp; Open</button>
                <button type="button" class="btn btn-secondary btn-sm" data-inbox-inv="decline" data-inv-id="${esc(item.inviteId)}">Decline</button>
              </div>
            </div>`
          : `<button class="settings-row" data-notification="${esc(item.id)}">
              <div><div class="settings-row-title">${item.seen ? '' : '• '}${esc(item.title)}</div><div class="settings-row-sub">${esc(item.detail)}</div></div></button>`).join('') || '<p>No notifications.</p>'}
      `;
      slot.querySelector('#cm-mark-all-inbox')?.addEventListener('click', (e) => mutate(e.currentTarget, async () => {
        await request('inbox', { form: { operation: 'mark-all-read' }, csrf: data.csrf });
        unreadInboxCount = 0;
        screen.querySelector('[data-action="inbox"] .cm-badge')?.remove();
        openInbox();
      }));
      slot.querySelectorAll('[data-inbox-inv]').forEach((btn) => {
        btn.onclick = () => mutate(btn, async () => {
          const decision = btn.dataset.inboxInv;
          const res = await request('clubs/invites/respond', { form: { id: btn.dataset.invId, decision }, csrf: data.csrf });
          function syncDmBadge() {
    request('messages').then((d) => {
      const next = Number(d?.unreadCount) || 0;
      if (next !== unreadDmCount && screen.isConnected) {
        unreadDmCount = next;
        const btn = screen.querySelector('[data-action="messages"]');
        if (btn) {
          btn.querySelector('.cm-badge')?.remove();
          if (unreadDmCount > 0) {
            const sp = document.createElement('span');
            sp.className = 'cm-badge';
            sp.setAttribute('aria-hidden', 'true');
            sp.textContent = unreadDmCount > 99 ? '99+' : String(unreadDmCount);
            btn.appendChild(sp);
          }
        }
      }
    }).catch(() => {});
  }
  syncInboxBadge();
  syncDmBadge();
          toast(decision === 'accept' ? `Joined c/${res.club?.name || 'club'}!` : 'Invitation declined.');
          if (decision === 'accept' && res.club?.id) openClubModal(res.club.id, res.club.name);
          else openInbox();
        });
      });
      slot.querySelectorAll('[data-notification]').forEach((button) => {
        button.onclick = () => mutate(button, async () => {
          const result = await request('inbox', { form: { id: button.dataset.notification }, csrf: data.csrf });
          if (result.discussion) openThread(result.discussion.id, result.discussion.title);
          else if (slot.isConnected) openInbox();
        });
      });
    });
  }

  const actions = {
    messages: () => openMessagesInbox({ onChanged: syncDmBadge }),
    inbox: openInbox,
    saved: () => showPanel('Saved', async (slot) => paintPosts(slot, await request('saved'))),
    options: openOptionsMenu,
    search: openSearch,
    compose: () => openComposer(null),
    refresh,
  };
  screen.querySelectorAll('[data-action]').forEach((button) => { button.onclick = actions[button.dataset.action]; });
  screen.querySelectorAll('[data-section]').forEach((button) => {
    button.onclick = () => { section = button.dataset.section; refresh(); root.querySelector(`[data-section="${section}"]`)?.focus(); };
  });
  screen.querySelectorAll('[data-mode]').forEach((button) => {
    button.onclick = () => { mode = button.dataset.mode; refresh(); root.querySelector(`[data-mode="${mode}"]`)?.focus(); };
  });
  screen.querySelectorAll('[data-sort]').forEach((button) => {
    button.onclick = () => { sort = button.dataset.sort; refresh(); root.querySelector(`[data-sort="${sort}"]`)?.focus(); };
  });

  // Handle shareable deep-link invite (#/community?invite=INK-XXXX)
  const inviteParam = params?.get?.('invite');
  if (inviteParam) {
    setTimeout(() => openJoinByCode(inviteParam), 120);
  }

  const load = section === 'Feed' ? feed : showDirectory;
  load().catch((error) => { if (screen.isConnected) recover(content, error, refresh); });
}
