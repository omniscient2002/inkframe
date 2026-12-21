// Alive, Rewarding Inkframe Community: Collapsible Header, Daily Prompt, Weekly Challenges,
// Friendly Reader Circle, Emoji Reactions, Visual Polls & StoryGraph-Style Spoiler-Locked Buddy Reads.
import { esc, getApiBaseUrl, openModal, setApiBaseUrl, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { communityRequest as request } from '../services/api.js?v=3';
import { getRewardsSnapshot, recordRewardEvent, syncLeaderboardQuietly } from '../services/rewardsEngine.js';
import { getState } from '../state.js?v=3';

const sections = ['Feed', 'Clubs', 'People', 'Discover'];
const EMOJI_CHOICES = ['🔥', '❤️', '🤯', '👏', '😂'];
let section = 'Feed';
let sort = 'new';
let mode = 'Following';
let promptBoxOpen = false;
let challengesCache = null;
let unreadInboxCount = 0;
let scrollHandler = null;

function iconButton(icon, label, action, surface = false, badge = 0) {
  const badgeHtml = badge > 0 ? `<span class="cm-badge" aria-hidden="true">${badge > 99 ? '99+' : badge}</span>` : '';
  return `<button type="button" class="ink-icon-btn ${surface ? 'surface' : ''} cm-icon-wrap" data-action="${action}" aria-label="${esc(badge > 0 ? `${label}, ${badge} unread` : label)}">${iconSvg(icon, 21)}${badgeHtml}</button>`;
}

function imageUrl(value) {
  try {
    const url = new URL(value, getApiBaseUrl() + '/');
    return ['https:', 'http:'].includes(url.protocol) ? url.href : '';
  } catch {
    return '';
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
          <span class="cm-buddy-tag">📚 Buddy Read</span>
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
          ${notes.slice(0, 4).map((n) => {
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

  return `<article class="post-card cm-post" data-post="${esc(post.id)}">
    <div class="cm-byline"><b>c/${esc(post.club || 'Community')}</b> · u/${esc(post.author || 'Reader')}</div>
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
  if (!challenges.length && !board.length) return '';

  return `
    ${challenges.length ? `
      <h2 class="cm-sec-heading">Weekly Reading Challenges</h2>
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
    ` : ''}

    ${board.length ? `
      <h2 class="cm-sec-heading">Weekly Reader Circle</h2>
      <div class="post-card cm-board-card">
        <p class="cm-ch-sub" style="margin-top:0">Friendly weekly momentum across your reading circle — every quiet session counts.</p>
        ${board.map((row, idx) => `
          <div class="cm-leader-row ${row.isMe ? 'is-me' : ''}">
            <span class="cm-leader-pos">${idx === 0 ? '🥇' : idx === 1 ? '🥈' : idx === 2 ? '🥉' : `#${idx + 1}`}</span>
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

export function renderCommunityView(root) {
  if (scrollHandler) {
    window.removeEventListener('scroll', scrollHandler);
    scrollHandler = null;
  }

  root.innerHTML = `<div class="community-screen">
    <header class="cm-header" id="cm-sticky-header">
      <div class="cm-heading"><h1>Community</h1>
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
      </div>${iconButton('search', 'Search Community', 'search')}${iconButton('plusCircle', 'New post', 'compose')}</div>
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

  // Reddit/Android-style collapsible header on downward scroll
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

  // Quietly sync unread inbox badge & weekly leaderboard
  syncLeaderboardQuietly();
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

  function refresh() {
    if (screen.isConnected) renderCommunityView(root);
  }

  function recover(slot, error, retry) {
    slot.innerHTML = `<div class="cm-unavailable"><p>${esc(error.message)}</p>
      <button type="button" class="text-link-btn" data-retry>Try again</button>
      <button type="button" class="text-link-btn" data-server>Change server</button></div>`;
    slot.querySelector('[data-retry]').onclick = retry;
    slot.querySelector('[data-server]').onclick = changeServer;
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

  function bindChallenges(container, data, onUpdated) {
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
        const profile = getState().profile || {};
        await request('prompt/answer', {
          form: { text, club: data?.dailyPrompt?.clubId || 2, author: profile.name || 'Alex Reader' },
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
      mutate(e.target.querySelector('button'), async () => {
        const res = await request('buddy-read', { form: { id: post.id, chapter: String(post.buddyRead.myChapter || 1), note }, csrf });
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

  function paintPosts(slot, data, reload, append = false, headerHtml = '') {
    const posts = data.posts || [];
    if (!append) slot.innerHTML = headerHtml;
    slot.querySelector('[data-next]')?.remove();
    const page = document.createElement('div');
    page.className = 'cm-post-list';
    page.innerHTML = posts.length ? posts.map(postCard).join('') : append ? '' : '<p>No posts yet.</p>';
    slot.append(page);

    page.querySelectorAll('[data-post]').forEach((card, index) => {
      const post = posts[index];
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
      const toggleLabel = kind === 'club' ? (isJoined ? 'Joined ✓' : 'Join') : (isJoined ? 'Following' : 'Follow');
      return `
        <div class="settings-row cm-dir-item">
          <button type="button" class="cm-directory-row" data-${kind}="${esc(item.id)}">
            <span><strong>${esc(item.name)}</strong><small>${esc(item.description || item.bio || item.reason || '')}</small></span>
          </button>
          <button type="button" class="btn ${isJoined ? 'btn-secondary' : 'btn-primary'} btn-sm" data-toggle-${kind}="${esc(item.id)}" data-state="${isJoined ? '1' : '0'}" data-csrf="${esc(csrf || '')}">${toggleLabel}</button>
        </div>`;
    }).join('') : '<p>No matches.</p>';
  }

  async function showDirectory() {
    const route = section.toLowerCase();
    const [data, chData] = await Promise.all([
      request(route),
      route === 'discover' ? request('challenges').catch(() => null) : Promise.resolve(null),
    ]);
    if (chData) challengesCache = chData;
    if (!screen.isConnected) return;
    const discover = route === 'discover';
    content.innerHTML = discover ? `
      ${chData ? challengesAndCircleHtml(chData) : ''}
      <h2 class="cm-sec-heading">Interests</h2><div class="cm-topics">${Object.entries(data.topics || {}).map(([key, label]) =>
        `<button type="button" class="chip" data-topic="${esc(key)}" aria-pressed="${(data.selected || []).includes(key)}">${esc(label)}</button>`).join('')}</div>
      <h2 class="cm-sec-heading">People to follow</h2>${directoryRows(data.people || [], 'person', data.csrf)}
      <h2 class="cm-sec-heading">Clubs to explore</h2>${directoryRows(data.clubs || [], 'club', data.csrf)}
      <h2 class="cm-sec-heading">Trending discussions</h2><div data-trending></div>` :
      directoryRows(data[route] || [], route === 'clubs' ? 'club' : 'person', data.csrf);

    if (discover && chData) bindChallenges(content, chData, showDirectory);
    if (discover) paintPosts(content.querySelector('[data-trending]'), { posts: data.trending, csrf: data.csrf });

    content.querySelectorAll('[data-person]').forEach((button) => {
      button.onclick = () => openDirectoryEntry('people/profile', button.dataset.person, button.querySelector('strong').textContent);
    });
    content.querySelectorAll('[data-club]').forEach((button) => {
      button.onclick = () => openDirectoryEntry('clubs/posts', button.dataset.club, button.querySelector('strong').textContent);
    });
    content.querySelectorAll('[data-toggle-club]').forEach((button) => {
      button.onclick = () => mutate(button, async () => {
        const want = button.dataset.state !== '1';
        await request('membership', { form: { id: button.dataset.toggleClub, member: want ? '1' : '0' }, csrf: button.dataset.csrf });
        if (want) recordRewardEvent('community_action', { xpOverride: 15 });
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

  function openDirectoryEntry(route, id, title) {
    showPanel(title, async (slot) => {
      const data = await request(route, { query: { id } });
      if (!slot.isConnected) return;
      slot.innerHTML = `${data.bio ? `<p>${esc(data.bio)}</p>` : ''}<div data-entry-posts></div>`;
      paintPosts(slot.querySelector('[data-entry-posts]'), data);
    });
  }

  function showPanel(title, load) {
    openModal({
      title,
      bodyHtml: '<div>Loading…</div>',
      onMount(slot) {
        const retry = () => load(slot).catch((error) => { if (slot.isConnected) recover(slot, error, retry); });
        retry();
      },
    });
  }

  function changeServer() {
    openModal({
      title: 'Change server',
      bodyHtml: `<form class="cm-form"><label>Community server<input type="url" name="server" value="${esc(getApiBaseUrl())}" required /></label><button class="btn btn-primary">Save</button></form>`,
      onMount(slot, close) {
        const form = slot.querySelector('form');
        form.onsubmit = (event) => {
          event.preventDefault();
          const url = new URL(form.elements.server.value);
          if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.search || url.hash) {
            toast('Enter an HTTP or HTTPS server address.');
            return;
          }
          const current = new URL(location.href);
          current.searchParams.delete('api');
          history.replaceState(null, '', current);
          setApiBaseUrl(url.href);
          close();
          refresh();
        };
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

  function openComposer() {
    showPanel('New post', async (slot) => {
      const data = await request('clubs');
      if (!slot.isConnected) return;
      const clubs = (data.clubs || []).filter((item) => item.member);
      if (!clubs.length) { slot.textContent = 'Join a club to publish a post.'; return; }
      const rw = getRewardsSnapshot();
      slot.innerHTML = `<form class="cm-form">
        <div style="display:flex;justify-content:flex-end">
          <button type="button" class="btn btn-secondary btn-sm" id="cm-fill-progress">✨ Insert my streak &amp; rank</button>
        </div>
        <label>Club<select name="club">${clubs.map((item) => `<option value="${esc(item.id)}">${esc(item.name)}</option>`).join('')}</select></label>
        <div data-composer-fields></div>
        <button class="btn btn-primary" disabled>Publish (+30 XP)</button></form>`;
      const form = slot.querySelector('form');
      const fieldset = form.querySelector('[data-composer-fields]');
      const publish = form.querySelector('button[type="submit"], form > button.btn-primary');
      let csrf;
      let requestId;
      let lastPayload;
      let attempt = 0;

      slot.querySelector('#cm-fill-progress')?.addEventListener('click', () => {
        if (form.elements.title) form.elements.title.value = `Reading Check-In · Lv ${rw.rank.level} ${rw.rank.title} 🔥`;
        if (form.elements.text) form.elements.text.value = `Checking in with a ${rw.streak}-day streak, ${rw.rank.xp} XP, and ${rw.unlockedCount}/${rw.totalAchievements} badges unlocked on Inkframe! What is everyone reading or listening to this week?`;
      });

      async function loadFields() {
        const current = ++attempt;
        publish.disabled = true;
        const draft = Object.fromEntries(new FormData(form));
        fieldset.textContent = 'Loading club settings…';
        try {
          const response = await request('clubs/posts', { query: { id: form.elements.club.value } });
          if (!slot.isConnected || current !== attempt) return;
          const composer = response.composer;
          csrf = response.csrf;
          if (!composer) { fieldset.textContent = 'Posting is unavailable in this club.'; return; }
          fieldset.innerHTML = `
            <label>Title<input name="title" maxlength="120" value="${esc(draft.title)}" ${composer.titleRequired ? 'required' : ''} /></label>
            <label>Post<textarea name="text" required rows="7" maxlength="4000">${esc(draft.text)}</textarea></label>
            <label>Flair<select name="flair"><option value="Discussion">Discussion</option><option value="Recommendation">Recommendation</option><option value="Micro-Review">Micro-Review</option><option value="Achievement">Achievement</option><option value="Quote Card">Quote Card</option></select></label>
            <label>Audience<select name="audience"><option value="members">Club members</option>${composer.public ? `<option value="public">${esc(composer.publicLabel || 'Public')}</option>` : ''}</select></label>
            ${composer.spoilers ? '<label><input name="spoiler" type="checkbox" value="1" /> Spoiler</label>' : ''}`;
          publish.disabled = false;
        } catch (error) {
          if (current === attempt) fieldset.textContent = error.message;
        }
      }
      form.elements.club.onchange = loadFields;
      form.onsubmit = (event) => {
        event.preventDefault();
        mutate(publish, async () => {
          const fields = Object.fromEntries(new FormData(form));
          const profile = getState().profile || {};
          fields.author = profile.name || 'Alex Reader';
          const payload = JSON.stringify(fields);
          if (payload !== lastPayload) requestId = crypto.randomUUID();
          lastPayload = payload;
          await request('publishing', { form: { ...fields, requestId }, csrf });
          recordRewardEvent('community_action', { xpOverride: 30 });
          toast('Posted to club!');
          if (slot.isConnected) document.getElementById('modal-close-btn').click();
          refresh();
        });
      };
      loadFields();
    });
  }

  function openThread(id, title) {
    showPanel(title || 'Discussion', async (slot) => {
      const data = await request('discussion', { query: { id } });
      if (!slot.isConnected) return;
      slot.innerHTML = `<p class="cm-discussion-text">${esc(data.post?.text || '')}</p>
        <div class="cards-stack">${(data.comments || []).map((comment) => `<div class="settings-row"><div><strong>${esc(comment.author)}</strong><p class="cm-discussion-text">${esc(comment.text)}</p></div></div>`).join('') || '<p>No replies yet.</p>'}</div>
        <form class="cm-form"><label>Reply<textarea name="message" rows="3" maxlength="2000" required></textarea></label><button class="btn btn-primary">Reply (+20 XP)</button></form>`;
      const form = slot.querySelector('form');
      let lastMessage;
      let requestId;
      form.onsubmit = (event) => {
        event.preventDefault();
        mutate(form.querySelector('button'), async () => {
          const text = form.elements.message.value.trim();
          if (!text) return;
          if (lastMessage !== text) requestId = crypto.randomUUID();
          lastMessage = text;
          await request('discussion', { query: { id }, form: { text, message: text, requestId }, csrf: data.csrf });
          recordRewardEvent('community_action', { xpOverride: 20 });
          if (slot.isConnected) openThread(id, title);
        });
      };
    });
  }

  function openInbox() {
    showPanel('Inbox', async (slot) => {
      const data = await request('inbox');
      if (!slot.isConnected) return;
      unreadInboxCount = Number(data.unreadCount) || 0;
      slot.innerHTML = `
        ${unreadInboxCount > 0 ? '<div style="display:flex;justify-content:flex-end;margin-bottom:8px"><button type="button" class="btn btn-secondary btn-sm" id="cm-mark-all-inbox">Mark all read</button></div>' : ''}
        ${(data.items || []).map((item) => `<button class="settings-row" data-notification="${esc(item.id)}">
          <div><div class="settings-row-title">${item.seen ? '' : '• '}${esc(item.title)}</div><div class="settings-row-sub">${esc(item.detail)}</div></div></button>`).join('') || '<p>No notifications.</p>'}
      `;
      slot.querySelector('#cm-mark-all-inbox')?.addEventListener('click', (e) => mutate(e.currentTarget, async () => {
        await request('inbox', { form: { operation: 'mark-all-read' }, csrf: data.csrf });
        unreadInboxCount = 0;
        screen.querySelector('[data-action="inbox"] .cm-badge')?.remove();
        openInbox();
      }));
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
    inbox: openInbox,
    saved: () => showPanel('Saved', async (slot) => paintPosts(slot, await request('saved'))),
    options: changeServer, search: openSearch, compose: openComposer, refresh,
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
  const load = section === 'Feed' ? feed : showDirectory;
  load().catch((error) => { if (screen.isConnected) recover(content, error, refresh); });
}
