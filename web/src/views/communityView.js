import { esc, getApiBaseUrl, openModal, setApiBaseUrl, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { communityRequest as request } from '../services/api.js?v=3';

const sections = ['Feed', 'Clubs', 'People', 'Discover'];
let section = 'Feed';
let sort = 'new';
let mode = 'Following';

function iconButton(icon, label, action, surface = false) {
  return `<button type="button" class="ink-icon-btn ${surface ? 'surface' : ''}" data-action="${action}" aria-label="${label}">${iconSvg(icon, 21)}</button>`;
}

function imageUrl(value) {
  try {
    const url = new URL(value, getApiBaseUrl() + '/');
    return ['https:', 'http:'].includes(url.protocol) ? url.href : '';
  } catch {
    return '';
  }
}

function postCard(post) {
  const image = post.imageUrl && imageUrl(post.imageUrl);
  const options = post.poll?.options || [];
  const total = options.reduce((sum, choice) => sum + (Number(choice.votes) || 0), 0);
  return `<article class="post-card cm-post" data-post="${esc(post.id)}">
    <div class="cm-byline"><b>c/${esc(post.club || 'Community')}</b> · u/${esc(post.author || 'Reader')}</div>
    ${post.flair ? `<div class="cm-flair">${esc(post.flair)}</div>` : ''}
    ${post.recommendationReason ? `<p class="cm-reason">${esc(post.recommendationReason)}</p>` : ''}
    <button type="button" class="cm-post-title" data-thread>${esc(post.title)}</button>
    ${post.spoiler ? '<button type="button" class="btn btn-secondary btn-sm" data-spoiler>Show spoiler</button>' : ''}
    <div class="cm-post-body" ${post.spoiler ? 'hidden' : ''}>
      ${post.text ? `<p>${esc(post.text)}</p>` : ''}
      ${image ? `<button type="button" class="cm-image-button" data-image="${esc(image)}" aria-label="View post image"><img src="${esc(image)}" alt="" loading="lazy" /></button>` : ''}
      ${options.length ? `<div class="cm-poll"><strong>📊 ${esc(post.poll.question)}</strong>
        ${options.map((choice) => {
          const count = Number(choice.votes) || 0;
          return `<button type="button" data-option="${esc(choice.id)}" aria-pressed="${choice.id === post.poll.myVote}"><span>${esc(choice.label)}</span><span>${total ? Math.round(100 * count / total) : 0}% (${count})</span></button>`;
        }).join('')}</div>` : ''}
    </div>
    <div class="cm-post-actions">
      <button type="button" class="btn btn-secondary btn-sm" data-vote="1" aria-label="Upvote" aria-pressed="${post.vote === 1}">↑</button>
      <span>${esc(post.score ?? post.likes ?? 0)}</span>
      <button type="button" class="btn btn-secondary btn-sm" data-vote="-1" aria-label="Downvote" aria-pressed="${post.vote === -1}">↓</button>
      <button type="button" class="btn btn-secondary btn-sm" data-thread>💬 ${esc(post.repliesCount ?? 0)}</button>
      <button type="button" class="btn btn-secondary btn-sm" data-save aria-pressed="${Boolean(post.saved)}">${post.saved ? 'Saved' : 'Save'}</button>
    </div>
  </article>`;
}

export function renderCommunityView(root) {
  root.innerHTML = `<div class="community-screen">
    <header class="cm-header">
      <div class="cm-heading"><h1>Community</h1>
        ${iconButton('inbox', 'Inbox', 'inbox', true)}
        ${iconButton('folder', 'Saved', 'saved', true)}
        ${iconButton('more', 'Community options', 'options', true)}
      </div>
      <div class="cm-sections" role="group" aria-label="Community sections">
        ${sections.map((name) => `<button type="button" data-section="${name}" aria-pressed="${name === section}">${name}</button>`).join('')}
      </div>
    </header>
    ${section === 'Feed' ? `<div class="cm-controls">
      <div class="cm-feed-row"><div class="cm-modes" role="group" aria-label="Feed">
        ${['Following','For You'].map((name) => `<button type="button" data-mode="${name}" aria-pressed="${name === mode}">${name}</button>`).join('')}
      </div>${iconButton('search', 'Search Community', 'search')}${iconButton('plusCircle', 'New post', 'compose')}</div>
      ${mode === 'Following' ? `<div class="cm-sort" role="group" aria-label="Sort posts">
        ${[['new','New'],['hot','Hot'],['top','Top']].map(([value,label]) => `<button type="button" data-sort="${value}" aria-pressed="${sort === value}">${label}</button>`).join('')}
        ${iconButton('refresh', 'Refresh feed', 'refresh')}
      </div>` : ''}
    </div>` : ''}
    <div class="cm-content" aria-live="polite">Loading ${section.toLowerCase()}…</div>
  </div>`;
  const screen = root.querySelector('.community-screen');
  const content = screen.querySelector('.cm-content');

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

  function paintPosts(slot, data, reload, append = false) {
    const posts = data.posts || [];
    if (!append) slot.innerHTML = '';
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
      card.querySelectorAll('[data-vote]').forEach((button) => {
        button.onclick = () => mutate(button, async () => {
          const value = Number(button.dataset.vote);
          const result = await request('reactions', { form: { id: post.id, vote: post.vote === value ? 0 : value }, csrf: data.csrf });
          post.vote = result.vote;
          card.querySelectorAll('[data-vote]').forEach((vote) => vote.setAttribute('aria-pressed', Number(vote.dataset.vote) === post.vote));
          card.querySelector('.cm-post-actions > span').textContent = result.score;
        });
      });
      const save = card.querySelector('[data-save]');
      save.onclick = () => mutate(save, async () => {
        const result = await request('saved', { form: { id: post.id, saved: post.saved ? '0' : '1' }, csrf: data.csrf });
        post.saved = result.saved;
        save.textContent = post.saved ? 'Saved' : 'Save';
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
            option.lastElementChild.textContent = `${votes ? Math.round(100 * choice.votes / votes) : 0}% (${choice.votes})`;
            option.setAttribute('aria-pressed', choice.id === result.poll.myVote);
          }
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
    const data = await request(route, { query: route === 'feed' ? { sort, before } : {} });
    if (screen.isConnected) paintPosts(content, data, feed, before != null);
  }

  function directoryRows(items, kind) {
    return items.length ? items.map((item) => `
      <button type="button" class="settings-row cm-directory-row" data-${kind}="${esc(item.id)}">
        <span><strong>${esc(item.name)}</strong><small>${esc(item.description || item.bio || item.reason || '')}</small></span><span>›</span>
      </button>`).join('') : '<p>No matches.</p>';
  }

  async function showDirectory() {
    const route = section.toLowerCase();
    const data = await request(route);
    if (!screen.isConnected) return;
    const discover = route === 'discover';
    content.innerHTML = discover ? `
      <h2>Interests</h2><div class="cm-topics">${Object.entries(data.topics || {}).map(([key, label]) =>
        `<button type="button" class="chip" data-topic="${esc(key)}" aria-pressed="${(data.selected || []).includes(key)}">${esc(label)}</button>`).join('')}</div>
      <h2>People to follow</h2>${directoryRows(data.people || [], 'person')}
      <h2>Clubs to explore</h2>${directoryRows(data.clubs || [], 'club')}
      <h2>Trending discussions</h2><div data-trending></div>` :
      directoryRows(data[route] || [], route === 'clubs' ? 'club' : 'person');
    if (discover) paintPosts(content.querySelector('[data-trending]'), { posts: data.trending, csrf: data.csrf });
    content.querySelectorAll('[data-person]').forEach((button) => {
      button.onclick = () => openDirectoryEntry('people/profile', button.dataset.person, button.querySelector('strong').textContent);
    });
    content.querySelectorAll('[data-club]').forEach((button) => {
      button.onclick = () => openDirectoryEntry('clubs/posts', button.dataset.club, button.querySelector('strong').textContent);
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
      slot.innerHTML = `<form class="cm-form">
        <label>Club<select name="club">${clubs.map((item) => `<option value="${esc(item.id)}">${esc(item.name)}</option>`).join('')}</select></label>
        <div data-composer-fields></div>
        <button class="btn btn-primary" disabled>Publish</button></form>`;
      const form = slot.querySelector('form');
      const fieldset = form.querySelector('[data-composer-fields]');
      const publish = form.querySelector('button');
      let csrf;
      let requestId;
      let lastPayload;
      let attempt = 0;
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
            <label>Audience<select name="audience"><option value="members">Club members</option>${composer.public ? `<option value="public">${esc(composer.publicLabel || 'Public')}</option>` : ''}</select></label>
            ${composer.topics?.length ? `<label>Topic<select name="topic" ${composer.topicRequired ? 'required' : ''}><option value="">Choose a topic</option>
              ${composer.topics.map((topic) => `<option value="${esc(topic.id)}">${esc(topic.name)}</option>`).join('')}</select></label>` : ''}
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
          if (!fields.topic) delete fields.topic;
          const payload = JSON.stringify(fields);
          if (payload !== lastPayload) requestId = crypto.randomUUID();
          lastPayload = payload;
          await request('publishing', { form: { ...fields, requestId }, csrf });
          toast('Posted.');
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
        <form class="cm-form"><label>Reply<textarea name="message" rows="3" maxlength="2000" required></textarea></label><button class="btn btn-primary">Reply</button></form>`;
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
          if (slot.isConnected) openThread(id, title);
        });
      };
    });
  }

  function openInbox() {
    showPanel('Inbox', async (slot) => {
      const data = await request('inbox');
      if (!slot.isConnected) return;
      slot.innerHTML = (data.items || []).map((item) => `<button class="settings-row" data-notification="${esc(item.id)}">
        <span><strong>${item.seen ? '' : '• '}${esc(item.title)}</strong><small>${esc(item.detail)}</small></span></button>`).join('') || '<p>No notifications.</p>';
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
