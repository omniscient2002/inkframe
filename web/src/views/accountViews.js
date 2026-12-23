// Instagram-Inspired Community Profile (Posts · Followers · Following · Messages · Liked · Saved · Shelves · Auth/SSO)
// + Clean, Locked Settings (zero server/dev/partner exposure).
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=20';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { communityRequest as request } from '../services/api.js?v=3';
import { getGrowthSnapshot } from '../services/growthEngine.js';
import { getRewardsSnapshot, syncLeaderboardQuietly } from '../services/rewardsEngine.js';
import { openQuoteCardStudio } from '../components/quoteCardStudio.js';
import { buildAvatarSvgDataUrl, openAvatarStudio, syncMyAvatarToServer } from '../components/avatarStudio.js?v=20';
import { getAuthSession, openAuthModal, refreshSessionQuietly, signOutAccount } from '../components/authModal.js?v=20';
import { openDirectChat, openMessagesInbox } from '../components/messagesModal.js?v=20';
import { openCoinTopUpModal, openPersonalizePlanModal, openReferralModal } from './proAndCreatorView.js?v=20';
import { getState, localShelfFiles, setAppearance, updateState } from '../state.js?v=3';
import { COLOR_PRESETS, CUSTOM_ACCENT_SWATCHES } from '../theme.js?v=20';

const buckets = [
  ['comics', 'Favorite comics', 'pages'],
  ['music', 'On repeat', 'note'],
  ['books', 'Favorite books', 'book'],
  ['audiobooks', 'Favorite audiobooks', 'headphones'],
];

const fileTitle = (entry) => entry.name.replace(/\.[^.]+$/, '');

function resolveImg(url, kind = 'person', id = 1) {
  if (url && String(url).startsWith('data:image/')) return url;
  if (url) {
    try { return new URL(url, getApiBaseUrl() + '/').href; } catch { /* ignore */ }
  }
  return `${getApiBaseUrl()}/inkframe/avatar?kind=${kind}&id=${encodeURIComponent(id)}`;
}

export function renderProfileView(root) {
  let activeTab = 'posts'; // 'posts' | 'liked' | 'saved' | 'shelves'
  let social = null;
  let loadingSocial = true;

  function avatar(profile, interactive = false) {
    const src = profile.photo || (profile.avatarSpec ? buildAvatarSvgDataUrl(profile.avatarSpec, profile.name) : `${getApiBaseUrl()}/inkframe/avatar?kind=person&id=1`);
    const inner = `<img src="${esc(src)}" alt="" />`;
    if (interactive) {
      return `<button type="button" class="profile-avatar ig-avatar profile-avatar-btn" id="prof-avatar-btn" aria-label="Customize avatar" title="Customize avatar">${inner}<span class="profile-avatar-edit-dot" aria-hidden="true">${iconSvg('edit', 11)}</span></button>`;
    }
    return `<span class="profile-avatar" aria-hidden="true">${inner}</span>`;
  }

  function launchAvatarStudio(targetProfile, afterSave) {
    openAvatarStudio({
      initialSpec: targetProfile.avatarSpec || null,
      initialPhoto: targetProfile.photo || '',
      name: targetProfile.name || 'Alex Reader',
      async onSave({ photo, avatarSpec }) {
        if (afterSave) {
          afterSave({ photo, avatarSpec });
        } else {
          updateState((state) => {
            state.profile = { ...state.profile, photo, avatarSpec };
          });
          await syncMyAvatarToServer(getState().profile, true);
          toast('Avatar saved & synced to Community!');
          loadSocial(true);
        }
      },
    });
  }

  function openFollowListModal(kind) {
    const list = kind === 'followers' ? (social?.followers || []) : (social?.following || []);
    openModal({
      title: kind === 'followers' ? `Followers (${list.length})` : `Following (${list.length})`,
      bodyHtml: list.length ? `
        <div class="cards-stack">
          ${list.map((p) => `
            <div class="settings-row cm-dir-item">
              <div class="cm-member-ident">
                <span class="cm-avatar cm-avatar-person cm-avatar-md"><img src="${esc(resolveImg(p.avatarUrl, 'person', p.id))}" alt="" /></span>
                <div style="min-width:0">
                  <div class="settings-row-title">${esc(p.name)}</div>
                  <div class="settings-row-sub">@${esc(p.handle || 'reader')}</div>
                </div>
              </div>
              <div style="display:flex;gap:6px;flex:0 0 auto">
                <button type="button" class="btn btn-secondary btn-sm" data-fl-msg="${esc(p.id)}" data-fl-name="${esc(p.name)}" data-fl-handle="${esc(p.handle || '')}" data-fl-av="${esc(p.avatarUrl || '')}">Message</button>
                <button type="button" class="btn ${p.following ? 'btn-secondary' : 'btn-primary'} btn-sm" data-fl-toggle="${esc(p.id)}" data-state="${p.following ? '1' : '0'}">${p.following ? 'Following' : 'Follow'}</button>
              </div>
            </div>
          `).join('')}
        </div>
      ` : `<p class="muted-note">${kind === 'followers' ? 'No followers yet.' : 'You are not following anyone yet.'}</p>`,
      onMount(slot, close) {
        slot.querySelectorAll('[data-fl-msg]').forEach((btn) => {
          btn.onclick = () => {
            close();
            openDirectChat({
              peerId: btn.dataset.flMsg,
              peerName: btn.dataset.flName,
              peerHandle: btn.dataset.flHandle,
              peerAvatarUrl: btn.dataset.flAv,
              onChanged: () => loadSocial(true),
            });
          };
        });
        slot.querySelectorAll('[data-fl-toggle]').forEach((btn) => {
          btn.onclick = async () => {
            if (btn.disabled) return;
            btn.disabled = true;
            try {
              const want = btn.dataset.state !== '1';
              await request('people', { form: { id: btn.dataset.flToggle, follow: want ? '1' : '0' }, csrf: social?.csrf });
              btn.dataset.state = want ? '1' : '0';
              btn.textContent = want ? 'Following' : 'Follow';
              btn.className = `btn ${want ? 'btn-secondary' : 'btn-primary'} btn-sm`;
              loadSocial(true);
            } catch (err) {
              toast(err.message || 'Could not update follow.');
            } finally {
              btn.disabled = false;
            }
          };
        });
      },
    });
  }

  function renderSocialPosts(list, emptyText, kind) {
    if (loadingSocial && !social) return '<div class="loading-shell">Loading…</div>';
    if (!list.length) {
      return `<div class="ig-empty">
        <p class="muted-note">${esc(emptyText)}</p>
        ${kind === 'posts' ? '<a class="btn btn-primary btn-sm" href="#/community">Share in Community ›</a>' : '<a class="btn btn-secondary btn-sm" href="#/community">Browse Community ›</a>'}
      </div>`;
    }
    return `<div class="cards-stack">
      ${list.map((post) => {
        const img = post.imageUrl ? resolveImg(post.imageUrl, 'media', 1) : '';
        return `
          <article class="post-card ig-post-card">
            <div class="cm-byline">
              <span class="cm-byline-entity">
                <span class="cm-avatar cm-avatar-club cm-avatar-sm"><img src="${esc(resolveImg(post.clubAvatarUrl, 'club', post.clubId || 1))}" alt="" /></span>
                <b>c/${esc(post.club || 'Community')}</b>
              </span>
              <span class="cm-byline-dot">·</span>
              <span class="cm-byline-entity">
                <span class="cm-avatar cm-avatar-person cm-avatar-xs"><img src="${esc(resolveImg(post.authorAvatarUrl, 'person', post.authorId || 1))}" alt="" /></span>
                <span>u/${esc(post.author || 'Reader')}</span>
              </span>
            </div>
            <h3 class="ig-post-title">${esc(post.title)}</h3>
            ${post.text ? `<p class="ig-post-text">${esc(post.text)}</p>` : ''}
            ${img ? `<img class="ig-post-img" src="${esc(img)}" alt="" loading="lazy" />` : ''}
            <div class="ig-post-foot">
              <button type="button" class="btn btn-secondary btn-sm" data-ig-like="${esc(post.id)}" data-liked="${post.vote === 1 || post.liked ? '1' : '0'}">${iconSvg('heart', 14)}<span>${esc(post.score ?? post.likes ?? 0)}</span></button>
              <button type="button" class="btn btn-secondary btn-sm" data-ig-save="${esc(post.id)}" data-saved="${post.saved ? '1' : '0'}">${iconSvg('bookmark', 14)}<span>${post.saved ? 'Saved' : 'Save'}</span></button>
              <a class="btn btn-secondary btn-sm" href="#/community" style="margin-left:auto;display:inline-flex;align-items:center;gap:5px">${iconSvg('message', 14)}<span>${esc(post.repliesCount ?? 0)}</span></a>
            </div>
          </article>
        `;
      }).join('')}
    </div>`;
  }

  function renderShelvesTab(profile) {
    return buckets.map(([bucket, title, icon]) => {
      const choices = localShelfFiles[bucket];
      const favorites = (profile.pins?.[bucket] || []).map((id) => choices.find((entry) => entry.id === id)).filter(Boolean);
      return `<section class="profile-shelf" data-profile-shelf="${bucket}">
        <div class="profile-shelf-head">
          <h2>${title}</h2>
          ${choices.length ? `<button class="profile-action" data-pin="${bucket}">${favorites.length ? 'Edit' : 'Add'}</button>` : ''}
          ${favorites.length ? `<button class="profile-action" data-share="${bucket}" aria-label="Share ${title}">Share</button>` : ''}
        </div>
        ${favorites.length ? `<div class="profile-pins">${favorites.map((entry) => `
          <button class="profile-pin" data-open-pin="${esc(entry.id)}">
            <span class="profile-pin-cover ${['music', 'audiobooks'].includes(bucket) ? 'short' : ''}">${iconSvg(icon, 32)}</span>
            <span>${esc(fileTitle(entry))}</span>
          </button>`).join('')}</div>` : `<p>${choices.length ? 'Pin up to three titles.' : 'Imported titles will appear here.'}</p>`}
      </section>`;
    }).join('');
  }

  function paint() {
    const profile = getState().profile;
    const auth = getAuthSession();
    const rw = getRewardsSnapshot();
    const growth = getGrowthSnapshot();
    const displayName = profile.name || auth.user?.name || 'Alex Reader';
    const handle = profile.handle || auth.user?.handle || 'alex_reader';
    const postsCount = social?.postsCount ?? (social?.posts?.length || 0);
    const followersCount = social?.followersCount ?? 0;
    const followingCount = social?.followingCount ?? 0;
    const likedPosts = social?.likedPosts || [];
    const savedPosts = social?.savedPosts || [];
    const myPosts = social?.posts || [];
    const unreadDm = Number(social?.unreadMessagesCount) || 0;

    root.innerHTML = `
      <div class="profile-screen ig-profile">
        <div class="ig-topbar">
          <div class="ig-handle-title">
            <span>@${esc(handle)}</span>
            ${auth.authenticated ? '<span class="ig-verified-pill" title="Signed in">✓</span>' : ''}
          </div>
          <div class="ig-topbar-actions">
            <button type="button" class="ink-icon-btn surface cm-icon-wrap" id="ig-msg-icon" aria-label="Messages" title="Messages">
              ${iconSvg('message', 18)}${unreadDm > 0 ? `<span class="cm-badge" aria-hidden="true">${unreadDm > 99 ? '99+' : unreadDm}</span>` : ''}
            </button>
            <a class="ink-icon-btn surface" href="#/settings" aria-label="Settings" title="Settings">${iconSvg('settings', 19)}</a>
          </div>
        </div>

        ${!auth.authenticated ? `
          <div class="ig-auth-banner">
            <span>Sign in to sync your profile, messages &amp; shelves.</span>
            <div style="display:flex;gap:6px;flex:0 0 auto">
              <button type="button" class="btn btn-secondary btn-sm" id="ig-login-btn">Log In</button>
              <button type="button" class="btn btn-primary btn-sm" id="ig-signup-btn">Sign Up</button>
            </div>
          </div>
        ` : ''}

        <div class="ig-header-row">
          ${avatar(profile, true)}
          <div class="ig-stats-bar">
            <button type="button" class="ig-stat" id="ig-stat-posts">
              <strong>${postsCount}</strong>
              <span>Posts</span>
            </button>
            <button type="button" class="ig-stat" id="ig-stat-followers">
              <strong>${followersCount}</strong>
              <span>Followers</span>
            </button>
            <button type="button" class="ig-stat" id="ig-stat-following">
              <strong>${followingCount}</strong>
              <span>Following</span>
            </button>
          </div>
        </div>

        <div class="ig-bio-block">
          <div class="ig-name-line">
            <h2>${esc(displayName)}</h2>
            <a class="ig-rank-chip" href="#/activity?tab=achievements" style="display:inline-flex;align-items:center;gap:4px">Lv ${rw.rank.level} · ${esc(rw.rank.title)} · ${iconSvg('flame', 12)} ${rw.streak}d</a>
          </div>
          ${profile.bio ? `<p class="ig-bio-text">${esc(profile.bio)}</p>` : ''}
        </div>

        <div class="ig-action-row">
          <button type="button" class="btn btn-secondary btn-sm" id="prof-edit-btn">Edit Profile</button>
          <button type="button" class="btn btn-secondary btn-sm" id="prof-avatar-open">Avatar</button>
          <button type="button" class="btn btn-primary btn-sm" id="prof-messages-btn">Messages${unreadDm > 0 ? ` (${unreadDm})` : ''}</button>
        </div>

        <div class="ig-highlights-row">
          <a class="ig-highlight-pill" href="#/activity?tab=achievements"><span>${iconSvg('trophy', 17)}</span><small>${rw.unlockedCount}/${rw.totalAchievements}</small></a>
          <button type="button" class="ig-highlight-pill" id="prof-wallet-btn"><span>${iconSvg('coins', 17)}</span><small>${growth.coins}</small></button>
          <a class="ig-highlight-pill ${growth.proActive ? 'pro-lit' : ''}" href="#/pro"><span>${iconSvg('crown', 17)}</span><small>${growth.proActive ? 'Pro' : 'Pro'}</small></a>
          <button type="button" class="ig-highlight-pill" id="prof-qc-btn"><span>${iconSvg('sparkles', 17)}</span><small>Quote</small></button>
          <button type="button" class="ig-highlight-pill" id="prof-ref-btn"><span>${iconSvg('userPlus', 17)}</span><small>Invite</small></button>
        </div>

        <div class="ig-tabs" role="tablist" aria-label="Profile sections">
          <button type="button" class="ig-tab ${activeTab === 'posts' ? 'active' : ''}" data-ig-tab="posts" role="tab" aria-selected="${activeTab === 'posts'}" style="display:inline-flex;align-items:center;justify-content:center;gap:5px">${iconSvg('grid', 14)}<span>Posts</span></button>
          <button type="button" class="ig-tab ${activeTab === 'liked' ? 'active' : ''}" data-ig-tab="liked" role="tab" aria-selected="${activeTab === 'liked'}" style="display:inline-flex;align-items:center;justify-content:center;gap:5px">${iconSvg('heart', 14)}<span>Liked</span></button>
          <button type="button" class="ig-tab ${activeTab === 'saved' ? 'active' : ''}" data-ig-tab="saved" role="tab" aria-selected="${activeTab === 'saved'}" style="display:inline-flex;align-items:center;justify-content:center;gap:5px">${iconSvg('bookmark', 14)}<span>Saved</span></button>
          <button type="button" class="ig-tab ${activeTab === 'shelves' ? 'active' : ''}" data-ig-tab="shelves" role="tab" aria-selected="${activeTab === 'shelves'}" style="display:inline-flex;align-items:center;justify-content:center;gap:5px">${iconSvg('library', 14)}<span>Shelves</span></button>
        </div>

        <div class="ig-tab-panel">
          ${activeTab === 'posts' ? renderSocialPosts(myPosts, 'No posts yet. Share your first review, poll, or buddy read!', 'posts') : ''}
          ${activeTab === 'liked' ? renderSocialPosts(likedPosts, 'Posts you like in Community will appear here.', 'liked') : ''}
          ${activeTab === 'saved' ? renderSocialPosts(savedPosts, 'Posts you save in Community will appear here.', 'saved') : ''}
          ${activeTab === 'shelves' ? renderShelvesTab(profile) : ''}
        </div>
      </div>`;

    root.querySelector('#prof-avatar-btn')?.addEventListener('click', () => launchAvatarStudio(profile));
    root.querySelector('#prof-avatar-open')?.addEventListener('click', () => launchAvatarStudio(profile));
    root.querySelector('#prof-edit-btn')?.addEventListener('click', () => editProfile({ ...profile }));
    root.querySelector('#ig-login-btn')?.addEventListener('click', () => openAuthModal({ initialTab: 'login', onSuccess: () => loadSocial(true) }));
    root.querySelector('#ig-signup-btn')?.addEventListener('click', () => openAuthModal({ initialTab: 'signup', onSuccess: () => loadSocial(true) }));

    const openDms = () => openMessagesInbox({ onChanged: () => loadSocial(true) });
    root.querySelector('#ig-msg-icon')?.addEventListener('click', openDms);
    root.querySelector('#prof-messages-btn')?.addEventListener('click', openDms);

    root.querySelector('#ig-stat-posts')?.addEventListener('click', () => { activeTab = 'posts'; paint(); });
    root.querySelector('#ig-stat-followers')?.addEventListener('click', () => openFollowListModal('followers'));
    root.querySelector('#ig-stat-following')?.addEventListener('click', () => openFollowListModal('following'));

    root.querySelectorAll('[data-ig-tab]').forEach((b) => {
      b.onclick = () => { activeTab = b.dataset.igTab; paint(); };
    });

    root.querySelectorAll('[data-ig-like]').forEach((btn) => {
      btn.onclick = async () => {
        const pid = btn.dataset.igLike;
        const wasLiked = btn.dataset.liked === '1';
        btn.disabled = true;
        try {
          await request('reactions', { form: { id: pid, vote: wasLiked ? '0' : '1' }, csrf: social?.csrf });
          loadSocial(true);
        } catch (err) {
          toast(err.message || 'Could not update like.');
          btn.disabled = false;
        }
      };
    });

    root.querySelectorAll('[data-ig-save]').forEach((btn) => {
      btn.onclick = async () => {
        const pid = btn.dataset.igSave;
        const wasSaved = btn.dataset.saved === '1';
        btn.disabled = true;
        try {
          await request('saved', { form: { id: pid, saved: wasSaved ? '0' : '1' }, csrf: social?.csrf });
          loadSocial(true);
        } catch (err) {
          toast(err.message || 'Could not update save.');
          btn.disabled = false;
        }
      };
    });

    root.querySelector('#prof-wallet-btn')?.addEventListener('click', () => openCoinTopUpModal(paint));
    root.querySelector('#prof-ref-btn')?.addEventListener('click', () => openReferralModal(paint));
    root.querySelector('#prof-qc-btn')?.addEventListener('click', () => {
      const latestNote = (getState().notes || [])[0];
      openQuoteCardStudio({
        quote: latestNote?.text || 'Every quiet page changes how you see the world.',
        source: latestNote?.context || displayName,
        kind: latestNote ? 'Your Sticky Note' : 'Quote Card',
      });
    });

    if (activeTab === 'shelves') {
      for (const [bucket, title] of buckets) {
        root.querySelector(`[data-pin="${bucket}"]`)?.addEventListener('click', () => choosePins(bucket, title));
        root.querySelector(`[data-share="${bucket}"]`)?.addEventListener('click', () => shareShelf(bucket, title));
        root.querySelectorAll(`[data-profile-shelf="${bucket}"] [data-open-pin]`).forEach((button) => {
          button.onclick = () => openShelfEntry(localShelfFiles[bucket].find((entry) => entry.id === button.dataset.openPin));
        });
      }
    }
  }

  function loadSocial(silent = false) {
    if (!silent) loadingSocial = true;
    request('profile/me')
      .then((data) => {
        social = data;
        loadingSocial = false;
        if (root.isConnected) paint();
      })
      .catch(() => {
        loadingSocial = false;
        if (root.isConnected) paint();
      });
  }

  function editProfile(draft) {
    root.innerHTML = `
      <form class="profile-screen profile-editor">
        <header><button type="button" class="ink-icon-btn surface" id="profile-back" aria-label="Back to Profile">${iconSvg('back')}</button><h1>Edit Profile</h1></header>
        <div class="profile-portrait">
          ${avatar(draft)}
          <div style="display:flex;flex-wrap:wrap;gap:4px">
            <button type="button" class="profile-action" id="profile-avatar-studio">✨ Avatar Studio</button>
            <button type="button" class="profile-action" id="profile-photo-choose">Upload Photo</button>
            <button type="button" class="profile-action" id="profile-photo-remove" ${draft.photo ? '' : 'hidden'}>Reset</button>
            <input type="file" id="profile-photo" accept="image/*" hidden />
          </div>
        </div>
        <label>Name<input name="displayName" maxlength="60" value="${esc(draft.name)}" /></label>
        <label>Handle<input name="handle" maxlength="32" autocapitalize="none" value="${esc(draft.handle)}" /></label>
        <label>Bio<textarea name="bio" maxlength="160" rows="3">${esc(draft.bio)}</textarea></label>
        <button class="btn btn-primary" type="submit">Save Profile</button>
      </form>`;
    const form = root.querySelector('form');
    const handle = form.elements.handle;
    handle.oninput = () => handle.setCustomValidity('');
    const photo = form.querySelector('#profile-photo');
    const remove = form.querySelector('#profile-photo-remove');
    const refreshPhoto = () => {
      form.querySelector('.profile-avatar').outerHTML = avatar(draft);
      remove.hidden = !draft.photo;
    };
    form.querySelector('#profile-back').onclick = paint;
    form.querySelector('#profile-avatar-studio').onclick = () => {
      launchAvatarStudio(draft, ({ photo: nextPhoto, avatarSpec }) => {
        draft.photo = nextPhoto;
        draft.avatarSpec = avatarSpec;
        refreshPhoto();
      });
    };
    form.querySelector('#profile-photo-choose').onclick = () => photo.click();
    remove.onclick = () => { delete draft.photo; delete draft.avatarSpec; refreshPhoto(); };
    photo.onchange = async () => {
      const file = photo.files[0];
      if (!file) return;
      try {
        const bitmap = await createImageBitmap(file);
        const canvas = document.createElement('canvas');
        canvas.width = canvas.height = 256;
        const edge = Math.min(bitmap.width, bitmap.height);
        canvas.getContext('2d').drawImage(bitmap, (bitmap.width - edge) / 2, (bitmap.height - edge) / 2, edge, edge, 0, 0, 256, 256);
        bitmap.close();
        draft.photo = canvas.toDataURL('image/jpeg', 0.85);
        delete draft.avatarSpec;
        refreshPhoto();
      } catch {
        toast('Could not open this photo.');
      }
    };
    form.onsubmit = async (event) => {
      event.preventDefault();
      const username = handle.value.trim().replace(/^@/, '');
      if (username && !/^[A-Za-z0-9._-]{1,32}$/.test(username)) {
        handle.setCustomValidity('Use letters, numbers, periods, hyphens or underscores.');
        handle.reportValidity();
        return;
      }
      updateState((state) => {
        state.profile = { ...draft, name: form.elements.displayName.value.trim(), handle: username, bio: form.elements.bio.value.trim() };
      });
      syncLeaderboardQuietly();
      await syncMyAvatarToServer(getState().profile, true);
      toast('Profile saved!');
      paint();
      loadSocial(true);
    };
  }

  function choosePins(bucket, title) {
    const choices = localShelfFiles[bucket];
    const selected = new Set((getState().profile.pins?.[bucket] || []).filter((id) => choices.some((entry) => entry.id === id)));
    openModal({
      title,
      bodyHtml: `<form class="profile-pin-picker">${choices.map((entry) => `
        <label><input type="checkbox" value="${esc(entry.id)}" ${selected.has(entry.id) ? 'checked' : ''} />${esc(fileTitle(entry))}</label>`
      ).join('')}<button class="btn btn-primary" type="submit">Save</button></form>`,
      onMount(slot, close) {
        const form = slot.querySelector('form');
        form.onchange = ({ target }) => {
          if (!target.checked) selected.delete(target.value);
          else if (selected.size < 3) selected.add(target.value);
          else target.checked = false;
        };
        form.onsubmit = (event) => {
          event.preventDefault();
          updateState((state) => { (state.profile.pins ??= {})[bucket] = [...selected]; });
          close();
          paint();
        };
      },
    });
  }

  function shareShelf(bucket, title) {
    const choices = localShelfFiles[bucket];
    const titles = getState().profile.pins[bucket]
      .map((id) => choices.find((entry) => entry.id === id)).filter(Boolean).map(fileTitle);
    openModal({
      title,
      bodyHtml: `<ol class="profile-share-list">${titles.map((item) => `<li>${esc(item)}</li>`).join('')}</ol>
        <button class="btn btn-primary" type="button" id="profile-share-confirm">${navigator.share ? 'Share' : 'Copy list'}</button>`,
      onMount(slot) {
        slot.querySelector('#profile-share-confirm').onclick = async () => {
          const text = [title, ...titles].join('\n');
          try {
            if (navigator.share) await navigator.share({ title, text });
            else { await navigator.clipboard.writeText(text); toast('Copied shelf.'); }
          } catch (error) {
            if (error.name !== 'AbortError') toast('Could not share this shelf.');
          }
        };
      },
    });
  }

  paint();
  refreshSessionQuietly().then(() => { if (root.isConnected) paint(); });
  loadSocial(false);
}

export function renderSettingsView(root, onThemeChanged) {
  function paint() {
    const s = getState();
    const auth = getAuthSession();
    root.innerHTML = `
      <div class="settings-sec">Account</div>
      ${auth.authenticated && auth.user ? `
        <div class="settings-row">
          <div>
            <div class="settings-row-title">${esc(auth.user.name || 'Signed In')}</div>
            <div class="settings-row-sub">${esc(auth.user.email || `@${auth.user.handle}`)} · Signed in via ${esc(auth.user.provider || 'email')}</div>
          </div>
          <button type="button" class="btn btn-secondary btn-sm" id="set-signout-btn">Sign Out</button>
        </div>
      ` : `
        <button type="button" class="settings-row" id="set-auth-btn">
          <div>
            <div class="settings-row-title">Sign In or Create Account</div>
            <div class="settings-row-sub">Email, 6-digit code, Google, Apple &amp; GitHub</div>
          </div>
          <span style="color:var(--accent);font-weight:700">Sign In ›</span>
        </button>
      `}

      <div class="settings-sec">Appearance</div>
      ${[
        ['system', 'Theme default', 'Match theme canvas'],
        ['light', 'Light', 'Light surfaces'],
        ['dark', 'Dark', 'Dark surfaces'],
      ].map(([mode, title, sub]) => `
        <button type="button" class="settings-row ${s.themeMode === mode ? 'selected' : ''}" data-mode="${mode}">
          <div><div class="settings-row-title">${title}</div><div class="settings-row-sub">${sub}</div></div>
          <span style="color:var(--accent);font-weight:700">${s.themeMode === mode ? '✓' : ''}</span>
        </button>
      `).join('')}

      <button type="button" class="settings-row ${s.oledBlack ? 'selected' : ''}" id="set-oled">
        <div>
          <div class="settings-row-title">Pure Black</div>
          <div class="settings-row-sub">True black background for OLED screens</div>
        </div>
        <span style="color:var(--accent);font-weight:700">${s.oledBlack ? 'On' : 'Off'}</span>
      </button>

      <div class="settings-sec">Accent &amp; Typography</div>
      <div class="settings-row" style="flex-direction:column;align-items:stretch;gap:8px">
        <div class="settings-row-title">Accent Color</div>
        <div class="chips-row wrap-chips" style="margin:0;padding:0">
          ${CUSTOM_ACCENT_SWATCHES.map((sw) => `
            <button type="button" class="chip ${(s.customAccent || '').toUpperCase() === sw.hex.toUpperCase() ? 'active' : ''}" data-accent-hex="${sw.hex}">
              ${sw.hex ? `<span style="display:inline-block;width:10px;height:10px;border-radius:50%;background:${sw.hex};margin-right:5px;vertical-align:middle"></span>` : ''}${sw.label}
            </button>
          `).join('')}
        </div>
        <div class="settings-row-title" style="margin-top:4px">Headings</div>
        <div class="chips-row wrap-chips" style="margin:0;padding:0">
          ${[['sans-serif-black', 'Bold Sans'], ['serif', 'Editorial Serif'], ['', 'Theme Default']].map(([val, lbl]) => `
            <button type="button" class="chip ${(s.customHeading || '') === val ? 'active' : ''}" data-head-face="${val}">${lbl}</button>
          `).join('')}
        </div>
      </div>

      <div class="settings-sec">Themes</div>
      ${COLOR_PRESETS.map((p) => `
        <button type="button" class="settings-row ${s.colorPreset === p.id ? 'selected' : ''}" data-preset="${p.id}">
          <div style="min-width:0">
            <div class="settings-row-title">${esc(p.label)}</div>
            <div class="settings-row-sub">${esc(p.desc)}</div>
          </div>
          <div style="display:flex;align-items:center;gap:10px;flex-shrink:0">
            <div class="swatch-row">
              <span class="swatch-dot" style="background:${p.shell}"></span>
              <span class="swatch-dot" style="background:${p.shellSurface}"></span>
              <span class="swatch-dot" style="background:${p.shellAccent}"></span>
            </div>
            ${s.colorPreset === p.id ? `<span class="theme-card-check" aria-hidden="true">${iconSvg('check', 13)}</span>` : ''}
          </div>
        </button>
      `).join('')}

      <div class="settings-sec">Library &amp; Sync</div>
      <a class="settings-row" href="#/pro" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Inkframe Pro &amp; Coins</div><div class="settings-row-sub">Membership, coins &amp; friend invites</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      <button type="button" class="settings-row" id="set-personalize-btn">
        <div><div class="settings-row-title">Reading Plan</div><div class="settings-row-sub">Formats, daily goal &amp; theme</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </button>
      <a class="settings-row" href="#/free-library" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Free Library</div><div class="settings-row-sub">Books, comics, audiobooks &amp; films</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      <a class="settings-row" href="#/bookstore" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Digital Bookstore</div><div class="settings-row-sub">eBooks, comics &amp; audiobooks</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      <a class="settings-row" href="#/shared" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">eReader Sync</div><div class="settings-row-sub">Kobo, Kindle, PocketBook &amp; more</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>

      <div class="settings-sec">Backup</div>
      <button type="button" class="settings-row" id="set-export-backup">
        <div>
          <div class="settings-row-title">Export Backup</div>
          <div class="settings-row-sub">Save your profile, notes, collections &amp; progress</div>
        </div>
        <span style="color:var(--accent);font-weight:700">Export ›</span>
      </button>
      <button type="button" class="settings-row" id="set-import-backup">
        <div>
          <div class="settings-row-title">Restore Backup</div>
          <div class="settings-row-sub">Load a saved Inkframe backup file</div>
        </div>
        <span style="color:var(--accent);font-weight:700">Import ›</span>
      </button>
      <input type="file" id="set-backup-file" accept=".json,application/json" hidden />
    `;

    root.querySelector('#set-auth-btn')?.addEventListener('click', () => {
      openAuthModal({ initialTab: 'login', onSuccess: paint });
    });
    root.querySelector('#set-signout-btn')?.addEventListener('click', async () => {
      await signOutAccount();
      paint();
    });
    root.querySelectorAll('[data-mode]').forEach((b) => {
      b.onclick = () => { setAppearance({ themeMode: b.getAttribute('data-mode') }); onThemeChanged?.(); paint(); };
    });
    root.querySelector('#set-oled')?.addEventListener('click', () => {
      setAppearance({ oledBlack: !getState().oledBlack });
      onThemeChanged?.();
      paint();
    });
    root.querySelectorAll('[data-accent-hex]').forEach((b) => {
      b.onclick = () => { setAppearance({ customAccent: b.getAttribute('data-accent-hex') }); onThemeChanged?.(); paint(); };
    });
    root.querySelectorAll('[data-head-face]').forEach((b) => {
      b.onclick = () => { setAppearance({ customHeading: b.getAttribute('data-head-face') }); onThemeChanged?.(); paint(); };
    });
    root.querySelectorAll('[data-preset]').forEach((b) => {
      b.onclick = () => {
        const preset = COLOR_PRESETS.find(({ id }) => id === b.dataset.preset);
        if (!preset) return;
        setAppearance({ colorPreset: preset.id, themeMode: 'system', ...(preset.tileRadius ? {
          customAccent: '', customHeading: '', ...(preset.darkShell ? { oledBlack: false } : {}),
        } : {}) });
        onThemeChanged?.();
        paint();
      };
    });
    root.querySelector('#set-personalize-btn')?.addEventListener('click', () => {
      openPersonalizePlanModal(() => { onThemeChanged?.(); paint(); });
    });
    root.querySelector('#set-export-backup')?.addEventListener('click', () => {
      const payload = { version: 1, exportedAt: new Date().toISOString(), state: getState() };
      const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `inkframe-backup-${new Date().toISOString().slice(0, 10)}.json`;
      a.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      toast('Backup exported.');
    });
    const backupFile = root.querySelector('#set-backup-file');
    root.querySelector('#set-import-backup')?.addEventListener('click', () => backupFile?.click());
    backupFile?.addEventListener('change', async () => {
      const file = backupFile.files?.[0];
      if (!file) return;
      try {
        const parsed = JSON.parse(await file.text());
        const incoming = parsed?.state;
        if (!incoming || typeof incoming !== 'object') throw new Error('Invalid backup file.');
        updateState((st) => {
          for (const key of ['profile', 'activity', 'rewards', 'growth', 'collections', 'wishlist', 'notes', 'followedPodcasts', 'savedEpisodes', 'podcastHistory', 'savedRadioStations', 'colorPreset', 'themeMode', 'oledBlack', 'customAccent', 'customHeading', 'region']) {
            if (incoming[key] !== undefined) st[key] = incoming[key];
          }
        });
        onThemeChanged?.();
        toast('Backup restored.');
        paint();
      } catch (err) {
        toast(err?.message || 'Could not read backup file.');
      } finally {
        backupFile.value = '';
      }
    });
  }
  paint();
}
