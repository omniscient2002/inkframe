// Instagram-Inspired 1-on-1 Direct Messages (Inbox + Live Chat Bubbles + New Chat Picker).
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import { communityRequest as request } from '../services/api.js?v=3';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { getState } from '../state.js?v=3';

function avatarSrc(url, id, isMe = false) {
  if (isMe) {
    const local = getState().profile?.photo;
    if (local && String(local).startsWith('data:image/')) return local;
  }
  if (url) {
    try { return new URL(url, getApiBaseUrl() + '/').href; } catch { /* ignore */ }
  }
  return `${getApiBaseUrl()}/inkframe/avatar?kind=person&id=${encodeURIComponent(id || 1)}`;
}

function myIdentity() {
  const p = getState().profile || {};
  const author = (p.name || 'Alex Reader').trim() || 'Alex Reader';
  const handle = (p.handle || author.toLowerCase().replace(/[^a-z0-9_]+/g, '_').replace(/^_|_$/g, '') || 'alex_reader');
  return { author, handle };
}

export function openDirectChat({ peerId, peerName, peerHandle = '', peerAvatarUrl = '', onBack = null, onChanged = null }) {
  openModal({
    title: peerName || 'Message',
    fullscreen: true,
    bodyHtml: '<div class="loading-shell">Loading conversation…</div>',
    onMount(slot) {
      let messages = [];
      let peer = { id: peerId, name: peerName, handle: peerHandle, avatarUrl: peerAvatarUrl };

      function paint() {
        slot.innerHTML = `
          <div class="dm-chat-shell">
            <div class="dm-chat-peer">
              <span class="cm-avatar cm-avatar-person cm-avatar-md"><img src="${esc(avatarSrc(peer.avatarUrl, peer.id))}" alt="" /></span>
              <div style="flex:1;min-width:0">
                <strong style="display:block;font-size:15px">${esc(peer.name)}</strong>
                ${peer.handle ? `<small class="muted-note">@${esc(peer.handle)}</small>` : ''}
              </div>
              ${onBack ? '<button type="button" class="btn btn-secondary btn-sm" id="dm-all-btn">All Chats</button>' : ''}
            </div>
            <div class="dm-bubble-list" id="dm-bubble-list">
              ${messages.length ? messages.map((m) => `
                <div class="dm-bubble-row ${m.isMe ? 'mine' : 'theirs'}">
                  ${!m.isMe ? `<span class="cm-avatar cm-avatar-person cm-avatar-xs"><img src="${esc(avatarSrc(m.fromAvatarUrl || peer.avatarUrl, m.fromId || peer.id))}" alt="" /></span>` : ''}
                  <div class="dm-bubble">${esc(m.text)}</div>
                </div>
              `).join('') : `<p class="muted-note" style="text-align:center;margin:24px 0">Say hi to ${esc(peer.name)}!</p>`}
            </div>
            <form class="dm-compose-bar" id="dm-send-form">
              <input class="input" name="text" maxlength="1000" required placeholder="Message ${esc(peer.name)}…" autocomplete="off" />
              <button type="submit" class="btn btn-primary btn-sm" id="dm-send-btn">Send</button>
            </form>
          </div>
        `;
        const listEl = slot.querySelector('#dm-bubble-list');
        if (listEl) listEl.scrollTop = listEl.scrollHeight;
        slot.querySelector('#dm-all-btn')?.addEventListener('click', () => onBack?.());
        slot.querySelector('#dm-send-form').onsubmit = async (e) => {
          e.preventDefault();
          const input = e.target.elements.text;
          const btn = slot.querySelector('#dm-send-btn');
          const text = input.value.trim();
          if (!text || btn.disabled) return;
          btn.disabled = true;
          try {
            const iden = myIdentity();
            const res = await request('messages/send', {
              form: { peerId: String(peer.id), text, author: iden.author, handle: iden.handle },
            });
            if (res.message) messages.push(res.message);
            recordRewardEvent('community_action', { xpOverride: 10 });
            onChanged?.();
            paint();
            slot.querySelector('#dm-send-form input')?.focus();
          } catch (err) {
            toast(err.message || 'Could not send message.');
            btn.disabled = false;
          }
        };
      }

      request('messages/thread', { query: { peerId } })
        .then((data) => {
          if (!slot.isConnected) return;
          if (data.peer) peer = data.peer;
          messages = data.messages || [];
          onChanged?.();
          paint();
        })
        .catch((err) => {
          if (slot.isConnected) slot.innerHTML = `<p class="muted-note">${esc(err.message || 'Could not load messages.')}</p>`;
        });
    },
  });
}

export function openMessagesInbox({ onChanged = null } = {}) {
  openModal({
    title: 'Messages',
    fullscreen: true,
    bodyHtml: '<div class="loading-shell">Loading messages…</div>',
    onMount(slot) {
      let pickingNew = false;
      let data = null;

      function paint() {
        const threads = data?.threads || [];
        const people = data?.people || [];
        slot.innerHTML = `
          <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;gap:8px">
            <span class="muted-note">${pickingNew ? 'Start a new conversation' : `${threads.length} conversation${threads.length === 1 ? '' : 's'}`}</span>
            <button type="button" class="btn ${pickingNew ? 'btn-secondary' : 'btn-primary'} btn-sm" id="dm-new-toggle">
              ${pickingNew ? '‹ Inbox' : '+ New Message'}
            </button>
          </div>
          ${pickingNew ? `
            <div class="cards-stack">
              ${people.map((p) => `
                <button type="button" class="settings-row dm-thread-row" data-pick-peer="${esc(p.id)}" data-pick-name="${esc(p.name)}" data-pick-handle="${esc(p.handle || '')}" data-pick-av="${esc(p.avatarUrl || '')}">
                  <span class="cm-avatar cm-avatar-person cm-avatar-md"><img src="${esc(avatarSrc(p.avatarUrl, p.id))}" alt="" /></span>
                  <div style="flex:1;min-width:0;text-align:left">
                    <div class="settings-row-title">${esc(p.name)}</div>
                    <div class="settings-row-sub">@${esc(p.handle || 'reader')}</div>
                  </div>
                  <span style="color:var(--accent);font-weight:700">Chat ›</span>
                </button>
              `).join('')}
            </div>
          ` : `
            <div class="cards-stack">
              ${threads.length ? threads.map((t) => `
                <button type="button" class="settings-row dm-thread-row" data-open-peer="${esc(t.peerId)}" data-open-name="${esc(t.peerName)}" data-open-handle="${esc(t.peerHandle || '')}" data-open-av="${esc(t.peerAvatarUrl || '')}">
                  <span class="cm-avatar cm-avatar-person cm-avatar-md"><img src="${esc(avatarSrc(t.peerAvatarUrl, t.peerId))}" alt="" /></span>
                  <div style="flex:1;min-width:0;text-align:left">
                    <div class="settings-row-title">${esc(t.peerName)} <small class="muted-note" style="font-weight:500">@${esc(t.peerHandle)}</small></div>
                    <div class="settings-row-sub dm-preview">${t.lastFromMe ? 'You: ' : ''}${esc(t.lastMessage)}</div>
                  </div>
                  ${t.unreadCount > 0 ? `<span class="dm-unread-dot">${t.unreadCount}</span>` : '<span class="muted-note">›</span>'}
                </button>
              `).join('') : '<p class="muted-note">No messages yet. Tap <strong>+ New Message</strong> to chat with any reader.</p>'}
            </div>
          `}
        `;

        slot.querySelector('#dm-new-toggle').onclick = () => { pickingNew = !pickingNew; paint(); };
        slot.querySelectorAll('[data-open-peer], [data-pick-peer]').forEach((btn) => {
          btn.onclick = () => {
            const peerId = btn.dataset.openPeer || btn.dataset.pickPeer;
            const peerName = btn.dataset.openName || btn.dataset.pickName;
            const peerHandle = btn.dataset.openHandle || btn.dataset.pickHandle;
            const peerAvatarUrl = btn.dataset.openAv || btn.dataset.pickAv;
            openDirectChat({
              peerId,
              peerName,
              peerHandle,
              peerAvatarUrl,
              onBack: () => openMessagesInbox({ onChanged }),
              onChanged,
            });
          };
        });
      }

      request('messages')
        .then((res) => { if (slot.isConnected) { data = res; paint(); } })
        .catch((err) => { if (slot.isConnected) slot.innerHTML = `<p class="muted-note">${esc(err.message || 'Could not load messages.')}</p>`; });
    },
  });
}
