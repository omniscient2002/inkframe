// Instagram-Inspired Community Profile (Posts · Followers · Following · Messages · Liked · Saved · Shelves · Auth/SSO)
// + Clean, Locked Settings (zero server/dev/partner exposure).
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import { isPlayStoreEdition } from '../edition.js?v=27';
import { iconSvg } from '../icons.js?v=23';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { communityRequest as request } from '../services/api.js?v=26';
import { getGrowthSnapshot } from '../services/growthEngine.js?v=26';
import { getRewardsSnapshot, syncLeaderboardQuietly } from '../services/rewardsEngine.js';
import { openQuoteCardStudio } from '../components/quoteCardStudio.js';
import { buildAvatarSvgDataUrl, openAvatarStudio, syncMyAvatarToServer } from '../components/avatarStudio.js?v=23';
import { applySignedInUser, evaluatePasswordStrength, getAuthSession, openAuthModal, refreshSessionQuietly, signOutAccount } from '../components/authModal.js?v=26';
import { openDirectChat, openMessagesInbox } from '../components/messagesModal.js?v=23';
import { openPersonalizePlanModal, openReferralModal } from './proAndCreatorView.js?v=26';
import { getState, localShelfFiles, setAppearance, updateState } from '../state.js?v=26';
import { COLOR_PRESETS, CUSTOM_ACCENT_SWATCHES } from '../theme.js?v=23';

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
  const playStore = isPlayStoreEdition();
  let activeTab = 'posts'; // 'posts' | 'liked' | 'saved' | 'shelves'
  let social = null;
  let loadingSocial = true;

  function avatar(profile, interactive = false) {
    const fallbackSvg = buildAvatarSvgDataUrl(profile.avatarSpec || { bg: 'obsidian', style: 'monogram', ring: 'gold' }, profile.name || 'Reader');
    const src = profile.photo || (playStore ? fallbackSvg : (profile.avatarSpec ? buildAvatarSvgDataUrl(profile.avatarSpec, profile.name) : `${getApiBaseUrl()}/inkframe/avatar?kind=person&id=1`));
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
      name: targetProfile.name || getAuthSession().user?.name || 'Reader',
      async onSave({ photo, avatarSpec }) {
        if (afterSave) {
          afterSave({ photo, avatarSpec });
        } else {
          updateState((state) => {
            state.profile = { ...state.profile, photo, avatarSpec };
          });
          if (!playStore) {
            await syncMyAvatarToServer(getState().profile, true);
            toast('Avatar saved & synced to Community!');
            loadSocial(true);
          } else {
            toast('Avatar saved on this device.');
            paint();
          }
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

  function paintOffline() {
    const profile = getState().profile;
    const displayName = profile.name || 'Reader';
    root.innerHTML = `
      <div class="profile-screen ig-profile">
        <div class="ig-topbar">
          <div class="ig-handle-title"><span>Profile</span></div>
          <div class="ig-topbar-actions">
            <a class="ink-icon-btn surface" href="#/settings" aria-label="Settings" title="Settings">${iconSvg('settings', 19)}</a>
          </div>
        </div>

        <div class="ig-header-row" style="align-items:center">
          ${avatar(profile, true)}
          <div style="min-width:0;flex:1">
            <h2 style="margin:0;font-size:21px;font-family:var(--heading-font, inherit)">${esc(displayName)}</h2>
            ${profile.bio ? `<p class="ig-bio-text" style="margin:4px 0 0">${esc(profile.bio)}</p>` : ''}
            <small style="display:block;margin-top:4px;color:var(--accent)">Private · Stored only on this device</small>
          </div>
        </div>

        <div class="ig-action-row" style="grid-template-columns:1fr 1fr">
          <button type="button" class="btn btn-secondary btn-sm" id="prof-edit-btn">Edit Profile</button>
          <button type="button" class="btn btn-secondary btn-sm" id="prof-avatar-open">Avatar</button>
        </div>

        <a class="settings-row" href="#/support" style="text-decoration:none;color:inherit;margin-top:4px">
          <div>
            <div class="settings-row-title">Maintenance &amp; Support</div>
            <div class="settings-row-sub">100% offline &amp; free. Support ongoing updates and maintenance.</div>
          </div>
          <span style="color:var(--accent);font-weight:600;white-space:nowrap">Support ›</span>
        </a>

        <div style="margin-top:8px">${renderShelvesTab(profile)}</div>
      </div>`;

    root.querySelector('#prof-avatar-btn')?.addEventListener('click', () => launchAvatarStudio(profile));
    root.querySelector('#prof-avatar-open')?.addEventListener('click', () => launchAvatarStudio(profile));
    root.querySelector('#prof-edit-btn')?.addEventListener('click', () => editProfile({ ...profile }));
    for (const [bucket, title] of buckets) {
      root.querySelector(`[data-pin="${bucket}"]`)?.addEventListener('click', () => choosePins(bucket, title));
      root.querySelector(`[data-share="${bucket}"]`)?.addEventListener('click', () => shareShelf(bucket, title));
      root.querySelectorAll(`[data-profile-shelf="${bucket}"] [data-open-pin]`).forEach((button) => {
        button.onclick = () => openShelfEntry(localShelfFiles[bucket].find((entry) => entry.id === button.dataset.openPin));
      });
    }
  }

  function paint() {
    if (playStore) {
      paintOffline();
      return;
    }
    const profile = getState().profile;
    const auth = getAuthSession();
    const rw = getRewardsSnapshot();
    const growth = getGrowthSnapshot();
    const displayName = profile.name || auth.user?.name || 'Reader';
    const handle = profile.handle || auth.user?.handle || 'reader';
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
          <a class="ig-highlight-pill ${growth.proActive ? 'pro-lit' : ''}" href="#/pro"><span>${iconSvg('crown', 17)}</span><small>${growth.proPlan === 'atelier' ? 'Atelier' : growth.proActive ? 'Plus' : 'Plans'}</small></a>
          <a class="ig-highlight-pill" href="#/security"><span>${iconSvg('shield', 17)}</span><small>Security</small></a>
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
          <button type="button" class="profile-action" id="profile-avatar-studio">${playStore ? 'Avatar Studio' : '✨ Avatar Studio'}</button>
          <button type="button" class="profile-action" id="profile-photo-choose">Upload Photo</button>
          <button type="button" class="profile-action" id="profile-photo-remove" ${draft.photo ? '' : 'hidden'}>Reset</button>
          <input type="file" id="profile-photo" accept="image/*" hidden />
        </div>
        </div>
        <label>Name<input name="displayName" maxlength="60" value="${esc(draft.name)}" /></label>
        ${playStore ? '<input name="handle" type="hidden" value="" />' : `<label>Handle<input name="handle" maxlength="32" autocapitalize="none" value="${esc(draft.handle)}" /></label>`}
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
        state.profile = { ...draft, name: form.elements.displayName.value.trim(), handle: playStore ? '' : username, bio: form.elements.bio.value.trim() };
      });
      if (!playStore) {
        syncLeaderboardQuietly();
        await syncMyAvatarToServer(getState().profile, true);
        toast('Profile saved!');
        paint();
        loadSocial(true);
      } else {
        toast('Profile saved on this device.');
        paint();
      }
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
  if (!playStore) {
    refreshSessionQuietly().then(() => { if (root.isConnected) paint(); });
    loadSocial(false);
  }
}

export function renderSettingsView(root, onThemeChanged) {
  const playStore = isPlayStoreEdition();
  function paint() {
    const s = getState();
    const auth = getAuthSession();
    root.innerHTML = `
      ${playStore ? '' : `
      <div class="settings-sec">Account &amp; Security</div>
      ${auth.authenticated && auth.user ? `
        <a class="settings-row" href="#/security" style="text-decoration:none;color:inherit">
          <div>
            <div class="settings-row-title">${esc(auth.user.name || 'Signed In')} · Security &amp; 2FA</div>
            <div class="settings-row-sub">${esc(auth.user.email || `@${auth.user.handle}`)} · ${auth.user.totpEnabled ? '2FA Enabled' : 'Password & active sessions'}</div>
          </div>
          <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
        </a>
        <div class="settings-row">
          <div>
            <div class="settings-row-title">Sign Out</div>
            <div class="settings-row-sub">End this device session cleanly</div>
          </div>
          <button type="button" class="btn btn-secondary btn-sm" id="set-signout-btn">Sign Out</button>
        </div>
      ` : `
        <button type="button" class="settings-row" id="set-auth-btn">
          <div>
            <div class="settings-row-title">Sign In or Create Account</div>
            <div class="settings-row-sub">Email, password &amp; TOTP 2FA</div>
          </div>
          <span style="color:var(--accent);font-weight:700">Sign In ›</span>
        </button>
      `}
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

      <div class="settings-sec">${playStore ? 'Library' : 'Library &amp; Sync'}</div>
      ${playStore ? '' : `
      <a class="settings-row" href="#/pro" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Membership &amp; Billing</div><div class="settings-row-sub">Free, Plus &amp; Atelier recurring plans, usage &amp; invoices</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      <button type="button" class="settings-row" id="set-personalize-btn">
        <div><div class="settings-row-title">Reading Plan</div><div class="settings-row-sub">Formats, daily goal &amp; theme</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </button>
      `}
      <a class="settings-row" href="#/free-library" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Free Library</div><div class="settings-row-sub">Books, comics, audiobooks &amp; films</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      ${playStore ? '' : `
      <a class="settings-row" href="#/bookstore" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Digital Bookstore</div><div class="settings-row-sub">eBooks, comics &amp; audiobooks</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      <a class="settings-row" href="#/shared" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">eReader Sync</div><div class="settings-row-sub">Kobo, Kindle, PocketBook &amp; more</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      `}
      ${playStore ? `
      <div class="settings-sec">Maintenance &amp; Support</div>
      <a class="settings-row" href="#/support" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Maintenance &amp; Support</div><div class="settings-row-sub">Help keep Inkframe offline, updated, and free for everyone</div></div>
        <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
      </a>
      ` : ''}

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

export function renderSecurityView(root) {
  let sessions = null;
  let totpSetup = null; // { secret, otpauthUri }
  let recoveryCodesOnce = null;

  async function loadAll() {
    try {
      const [, sessData] = await Promise.all([
        refreshSessionQuietly(),
        request('auth/sessions'),
      ]);
      sessions = sessData?.sessions || [];
    } catch {
      sessions = sessions || [];
    }
    if (root.isConnected) paint();
  }

  function paint() {
    const auth = getAuthSession();
    const u = auth.user || {};
    const totpOn = Boolean(u.totpEnabled);

    root.innerHTML = `
      <div class="detail-page sec-page">
        <div class="sec-card">
          <div class="sec-card-head">
            <div>
              <div class="pro-eyebrow">ACCOUNT &amp; CREDENTIALS</div>
              <h2 class="sec-title">${esc(u.name || 'Inkframe Reader')}</h2>
              <div class="sec-sub">${esc(u.email || '')} · @${esc(u.handle || '')} · ${esc(u.role || 'member')}</div>
            </div>
            <span class="sec-badge ${totpOn ? 'ok' : ''}">${totpOn ? '2FA Active' : 'Password Only'}</span>
          </div>
          <div class="sec-meta-row">
            <span>Last password update: ${esc(String(u.passwordChangedAt || u.createdAt || '—').slice(0, 10))}</span>
            <a class="btn btn-secondary btn-sm" href="#/pro">Manage Membership</a>
          </div>
        </div>

        <div class="sec-card">
          <h3 class="sec-section-title">${iconSvg('mail', 15)}<span>Email Address</span></h3>
          <form class="cm-form" id="sec-email-form">
            <label>Email<input class="input" name="email" type="email" required value="${esc(u.email || '')}" /></label>
            <label>Current Password (required to change email)<input class="input" name="currentPassword" type="password" required placeholder="Confirm current password" autocomplete="current-password" /></label>
            <div style="display:flex;justify-content:flex-end"><button type="submit" class="btn btn-secondary btn-sm">Update Email</button></div>
          </form>
        </div>

        <div class="sec-card">
          <h3 class="sec-section-title">${iconSvg('lock', 15)}<span>Change Password</span></h3>
          <form class="cm-form" id="sec-pw-form">
            <label>Current Password<input class="input" name="currentPassword" type="password" required autocomplete="current-password" placeholder="Current password" /></label>
            <label>New Password<input class="input" id="sec-new-pw" name="newPassword" type="password" required minlength="10" maxlength="128" autocomplete="new-password" placeholder="10+ chars, mixed case, number &amp; symbol" /></label>
            <div class="pw-meter" id="sec-pw-meter"><div class="pw-bars"><span></span><span></span><span></span><span></span></div><div class="pw-meta"><span id="sec-pw-label">Minimum 10 characters</span><span>Rotates all sessions</span></div></div>
            <label>Confirm New Password<input class="input" name="confirmPassword" type="password" required minlength="10" autocomplete="new-password" placeholder="Re-enter new password" /></label>
            <div style="display:flex;justify-content:flex-end"><button type="submit" class="btn btn-primary btn-sm">Update Password</button></div>
          </form>
        </div>

        <div class="sec-card">
          <div class="sec-card-head">
            <h3 class="sec-section-title" style="margin:0">${iconSvg('shield', 15)}<span>Two-Factor Authentication (TOTP)</span></h3>
            <span class="sec-badge ${totpOn ? 'ok' : ''}">${totpOn ? 'Enabled' : 'Off'}</span>
          </div>
          ${recoveryCodesOnce ? `
            <div class="sec-recovery-box">
              <strong>Save these 8 recovery codes now</strong>
              <p class="sec-sub" style="margin:4px 0 8px">Each code works once if you lose your authenticator app. They will not be shown again.</p>
              <div class="sec-recovery-grid">${recoveryCodesOnce.map((c) => `<code>${esc(c)}</code>`).join('')}</div>
              <div style="display:flex;gap:8px;margin-top:10px">
                <button type="button" class="btn btn-secondary btn-sm" id="sec-copy-rc">Copy Codes</button>
                <button type="button" class="btn btn-primary btn-sm" id="sec-done-rc">I Saved Them</button>
              </div>
            </div>
          ` : totpOn ? `
            <p class="sec-sub" style="margin:8px 0 10px">Protected by TOTP authenticator (${Number(u.recoveryCodesRemaining) || 0} recovery codes remaining).</p>
            <form class="cm-form" id="sec-2fa-disable">
              <label>Current Password<input class="input" name="password" type="password" required autocomplete="current-password" /></label>
              <label>6-Digit Authenticator or Recovery Code<input class="input" name="code" required maxlength="20" placeholder="123456" /></label>
              <div style="display:flex;justify-content:flex-end"><button type="submit" class="btn btn-secondary btn-sm">Disable 2FA</button></div>
            </form>
          ` : totpSetup ? `
            <p class="sec-sub" style="margin:8px 0">Add this secret key to Google Authenticator, 1Password, or Authy, then confirm with the 6-digit code:</p>
            <div class="ref-code-box" style="margin-bottom:8px">
              <code style="font-size:13px;word-break:break-all">${esc(totpSetup.secret)}</code>
              <button type="button" class="btn btn-secondary btn-sm" id="sec-copy-secret">Copy Key</button>
            </div>
            <form class="cm-form" id="sec-2fa-enable">
              <label>6-Digit Confirmation Code<input class="input" name="code" required maxlength="6" inputmode="numeric" placeholder="123456" /></label>
              <div style="display:flex;justify-content:flex-end;gap:8px">
                <button type="button" class="btn btn-secondary btn-sm" id="sec-2fa-cancel">Cancel</button>
                <button type="submit" class="btn btn-primary btn-sm">Verify &amp; Enable 2FA</button>
              </div>
            </form>
          ` : `
            <p class="sec-sub" style="margin:8px 0 10px">Require a 6-digit code from your authenticator app every time you sign in on a new device.</p>
            <button type="button" class="btn btn-primary btn-sm" id="sec-2fa-start">Set Up Authenticator App</button>
          `}
        </div>

        <div class="sec-card">
          <div class="sec-card-head">
            <h3 class="sec-section-title" style="margin:0">${iconSvg('tablet', 15)}<span>Active Sessions (${sessions ? sessions.length : '…'})</span></h3>
            <button type="button" class="btn btn-secondary btn-sm" id="sec-logout-all">Sign Out All</button>
          </div>
          <div class="cards-stack" style="margin-top:10px">
            ${!sessions ? '<div class="loading-shell">Loading active sessions…</div>' : sessions.map((s) => `
              <div class="session-row">
                <div style="min-width:0">
                  <div class="settings-row-title">${esc(s.deviceLabel)} ${s.current ? '<span class="sec-badge ok">This Device</span>' : ''}</div>
                  <div class="settings-row-sub tabular">${esc(s.ipMasked)} · Active ${esc(s.lastSeenAt)}</div>
                </div>
                ${s.current ? '' : `<button type="button" class="btn btn-secondary btn-sm" data-revoke-sid="${esc(s.sessionId)}">Revoke</button>`}
              </div>
            `).join('') || '<p class="muted-note">No active sessions.</p>'}
          </div>
        </div>

        <div class="sec-card sec-danger-card">
          <h3 class="sec-section-title" style="color:#E11D48">${iconSvg('trash', 15)}<span>Delete Account</span></h3>
          <p class="sec-sub" style="margin:4px 0 10px">Permanently removes your server account, sessions, and billing history. Cannot be undone.</p>
          <form class="cm-form" id="sec-del-form">
            <label>Confirm Password<input class="input" name="password" type="password" required placeholder="Enter password to permanently delete" /></label>
            <div style="display:flex;justify-content:flex-end"><button type="submit" class="btn btn-secondary btn-sm" style="color:#E11D48;border-color:rgba(225,29,72,0.4)">Delete Account</button></div>
          </form>
        </div>
      </div>
    `;

    const pwInp = root.querySelector('#sec-new-pw');
    const pwMeter = root.querySelector('#sec-pw-meter');
    const pwLbl = root.querySelector('#sec-pw-label');
    pwInp?.addEventListener('input', () => {
      const res = evaluatePasswordStrength(pwInp.value);
      if (pwMeter) pwMeter.dataset.score = String(res.score);
      if (pwLbl) pwLbl.textContent = !pwInp.value ? 'Minimum 10 characters' : res.ok ? `${res.label} password` : 'Add uppercase, number, symbol (or 14+ chars)';
    });

    root.querySelector('#sec-email-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      try {
        const fd = new FormData(e.target);
        const res = await request('auth/profile', { form: { email: fd.get('email'), currentPassword: fd.get('currentPassword') } });
        applySignedInUser(res);
        toast('Email updated.');
        paint();
      } catch (err) { toast(err.message || 'Could not update email.'); }
    });

    root.querySelector('#sec-pw-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const fd = new FormData(e.target);
      if (fd.get('newPassword') !== fd.get('confirmPassword')) { toast('Passwords do not match.'); return; }
      try {
        const res = await request('auth/password', { form: { currentPassword: fd.get('currentPassword'), newPassword: fd.get('newPassword') } });
        applySignedInUser(res);
        toast('Password updated. Other devices signed out.');
        loadAll();
      } catch (err) { toast(err.message || 'Could not change password.'); }
    });

    root.querySelector('#sec-2fa-start')?.addEventListener('click', async () => {
      try {
        totpSetup = await request('auth/2fa/setup', { form: {} });
        paint();
      } catch (err) { toast(err.message || 'Could not start 2FA setup.'); }
    });
    root.querySelector('#sec-2fa-cancel')?.addEventListener('click', () => { totpSetup = null; paint(); });
    root.querySelector('#sec-copy-secret')?.addEventListener('click', () => {
      navigator.clipboard?.writeText(totpSetup.secret).then(() => toast('Secret key copied.')).catch(() => {});
    });
    root.querySelector('#sec-2fa-enable')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      try {
        const code = e.target.elements.code.value.trim();
        const res = await request('auth/2fa/enable', { form: { code } });
        applySignedInUser(res);
        totpSetup = null;
        recoveryCodesOnce = res.recoveryCodes || [];
        toast('Two-Factor Authentication enabled.');
        paint();
      } catch (err) { toast(err.message || 'Invalid code.'); }
    });
    root.querySelector('#sec-copy-rc')?.addEventListener('click', () => {
      navigator.clipboard?.writeText((recoveryCodesOnce || []).join('\n')).then(() => toast('Recovery codes copied.')).catch(() => {});
    });
    root.querySelector('#sec-done-rc')?.addEventListener('click', () => { recoveryCodesOnce = null; paint(); });

    root.querySelector('#sec-2fa-disable')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      try {
        const fd = new FormData(e.target);
        const res = await request('auth/2fa/disable', { form: { password: fd.get('password'), code: fd.get('code') } });
        applySignedInUser(res);
        toast('Two-Factor Authentication disabled.');
        paint();
      } catch (err) { toast(err.message || 'Could not disable 2FA.'); }
    });

    root.querySelectorAll('[data-revoke-sid]').forEach((btn) => {
      btn.onclick = async () => {
        try {
          await request('auth/sessions/revoke', { form: { sessionId: btn.dataset.revokeSid } });
          toast('Session revoked.');
          loadAll();
        } catch (err) { toast(err.message || 'Could not revoke session.'); }
      };
    });
    root.querySelector('#sec-logout-all')?.addEventListener('click', () => signOutAccount({ allDevices: true }));

    root.querySelector('#sec-del-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      try {
        await request('auth/delete', { form: { password: e.target.elements.password.value } });
        await signOutAccount();
        toast('Account deleted permanently.');
      } catch (err) { toast(err.message || 'Could not delete account.'); }
    });
  }

  paint();
  loadAll();
}
