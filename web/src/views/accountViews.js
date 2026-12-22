// Exact Android Destination Tabs: Activity (JournalView), Profile (ProfileView), and Settings (18 ColorPresets)!
import { esc, getApiBaseUrl, openModal, setApiBaseUrl, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=3';
import { openShelfEntry } from '../services/localReader.js?v=3';
import { checkBackendHealth } from '../services/api.js?v=3';
import { getGrowthSnapshot } from '../services/growthEngine.js';
import { getRewardsSnapshot, syncLeaderboardQuietly } from '../services/rewardsEngine.js';
import { openQuoteCardStudio } from '../components/quoteCardStudio.js';
import { openCoinTopUpModal, openPersonalizePlanModal, openReferralModal } from './proAndCreatorView.js?v=14';
import { getState, localShelfFiles, setAppearance, updateState } from '../state.js?v=3';
import { COLOR_PRESETS, CUSTOM_ACCENT_SWATCHES } from '../theme.js?v=3';

const buckets = [
  ['comics', 'Favorite comics', 'pages'],
  ['music', 'On repeat', 'note'],
  ['books', 'Favorite books', 'book'],
  ['audiobooks', 'Favorite audiobooks', 'headphones'],
];

const fileTitle = (entry) => entry.name.replace(/\.[^.]+$/, '');

export function renderProfileView(root) {
  function avatar(profile) {
    const initials = profile.name.trim().split(/\s+/).slice(0, 2).map((word) => word[0]?.toUpperCase()).join('') || 'I';
    return `<span class="profile-avatar" aria-hidden="true">${profile.photo
      ? `<img src="${esc(profile.photo)}" alt="" />` : esc(initials)}</span>`;
  }

  function paint() {
    const profile = getState().profile;
    const rw = getRewardsSnapshot();
    const growth = getGrowthSnapshot();
    const rarityOrder = { Obsidian: 4, Gold: 3, Silver: 2, Bronze: 1 };
    const showcased = rw.achievements
      .filter((a) => a.unlocked)
      .sort((a, b) => (rarityOrder[b.rarity] || 0) - (rarityOrder[a.rarity] || 0))
      .slice(0, 3);
    root.innerHTML = `
      <div class="profile-screen">
        <h1 class="home-heading">Profile</h1>
        <div class="profile-identity">
          ${avatar(profile)}
          <div class="profile-name">
            <h2>${esc(profile.name || 'Your profile')}</h2>
            ${profile.handle ? `<span class="profile-handle">@${esc(profile.handle)}</span>` : ''}
            ${profile.bio ? `<p>${esc(profile.bio)}</p>` : ''}
          </div>
          <button type="button" class="profile-action" id="prof-edit-btn">Edit</button>
        </div>
        <section class="profile-rank-card">
          <div class="profile-rank-top">
            <span class="rank-level-pill">Lv ${rw.rank.level}</span>
            <strong>${esc(rw.rank.title)}</strong>
            <span class="profile-rank-xp">${rw.rank.xp} XP</span>
          </div>
          <div class="rank-xp-track"><div class="rank-xp-fill" style="width:${rw.rank.progressPct}%"></div></div>
          <div class="profile-rank-meta">
            <span>🔥 ${rw.streak}d streak</span>
            <span>🛡️ ${rw.shields} shield${rw.shields === 1 ? '' : 's'}</span>
            <a href="#/activity?tab=achievements">🏆 ${rw.unlockedCount}/${rw.totalAchievements} badges ›</a>
          </div>
          ${showcased.length ? `
            <div class="profile-badges-row">
              ${showcased.map((b) => `<a class="profile-badge-chip rarity-${b.rarity.toLowerCase()}" href="#/activity?tab=achievements">${b.secret ? '🗝️' : '🏆'} ${esc(b.title)}</a>`).join('')}
            </div>
          ` : ''}
        </section>
        <section class="profile-growth-grid">
          <a class="profile-growth-tile ${growth.proActive ? 'pro-lit' : ''}" href="#/pro">
            <strong>${growth.proActive ? '👑 Inkframe Pro' : '✨ Try Inkframe Pro'}</strong>
            <small>${growth.proActive ? `${growth.proDaysLeft}d active · All perks` : `From ${growth.pricing.annualMonthlyEquiv} · 14d free`}</small>
          </a>
          <button type="button" class="profile-growth-tile" id="prof-wallet-btn">
            <strong>🪙 ${growth.coins} Coins</strong>
            <small>Unlock indie chapters &amp; tips</small>
          </button>
          <button type="button" class="profile-growth-tile" id="prof-ref-btn">
            <strong>🤝 Invite Friends</strong>
            <small>${growth.referredCount}/5 toward Free Pro Pass</small>
          </button>
          <button type="button" class="profile-growth-tile" id="prof-qc-btn">
            <strong>🎨 Quote Card Studio</strong>
            <small>Create 9:16 shareable PNGs</small>
          </button>
        </section>
        ${buckets.map(([bucket, title, icon]) => {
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
                <span class="profile-pin-cover ${['music','audiobooks'].includes(bucket) ? 'short' : ''}">${iconSvg(icon, 32)}</span>
                <span>${esc(fileTitle(entry))}</span>
              </button>`).join('')}</div>` : `<p>${choices.length ? 'Pin up to three titles.' : 'Your imported titles will be available here.'}</p>`}
          </section>`;
        }).join('')}
      </div>`;
    root.querySelector('#prof-edit-btn').onclick = () => editProfile({ ...profile });
    root.querySelector('#prof-wallet-btn')?.addEventListener('click', () => openCoinTopUpModal(paint));
    root.querySelector('#prof-ref-btn')?.addEventListener('click', () => openReferralModal(paint));
    root.querySelector('#prof-qc-btn')?.addEventListener('click', () => {
      const latestNote = (getState().notes || [])[0];
      openQuoteCardStudio({
        quote: latestNote?.text || 'Every quiet page changes how you see the world.',
        source: latestNote?.context || profile.name || 'Inkframe Reader',
        kind: latestNote ? 'Your Sticky Note' : 'Quote Card',
      });
    });
    for (const [bucket, title] of buckets) {
      root.querySelector(`[data-pin="${bucket}"]`)?.addEventListener('click', () => choosePins(bucket, title));
      root.querySelector(`[data-share="${bucket}"]`)?.addEventListener('click', () => shareShelf(bucket, title));
      root.querySelectorAll(`[data-profile-shelf="${bucket}"] [data-open-pin]`).forEach((button) => {
        button.onclick = () => openShelfEntry(localShelfFiles[bucket].find((entry) => entry.id === button.dataset.openPin));
      });
    }
  }

  function editProfile(draft) {
    root.innerHTML = `
      <form class="profile-screen profile-editor">
        <header><button type="button" class="ink-icon-btn surface" id="profile-back" aria-label="Back to Profile">${iconSvg('back')}</button><h1>Edit profile</h1></header>
        <div class="profile-portrait">
          ${avatar(draft)}
          <div>
            <button type="button" class="profile-action" id="profile-photo-choose">Change photo</button>
            <button type="button" class="profile-action" id="profile-photo-remove" ${draft.photo ? '' : 'hidden'}>Remove photo</button>
            <input type="file" id="profile-photo" accept="image/*" hidden />
          </div>
        </div>
        <label>Name<input name="displayName" maxlength="60" value="${esc(draft.name)}" /></label>
        <label>Handle<input name="handle" maxlength="32" autocapitalize="none" value="${esc(draft.handle)}" /></label>
        <label>Bio<textarea name="bio" maxlength="160" rows="3">${esc(draft.bio)}</textarea></label>
        <p>Private profile · On this device</p>
        <button class="btn btn-primary" type="submit">Save profile</button>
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
    form.querySelector('#profile-photo-choose').onclick = () => photo.click();
    remove.onclick = () => { delete draft.photo; refreshPhoto(); };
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
        refreshPhoto();
      } catch {
        toast('Could not open this photo.');
      }
    };
    form.onsubmit = (event) => {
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
      toast('Profile saved!');
      paint();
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
}


export function renderSettingsView(root, onThemeChanged) {
  function paint() {
    const s = getState();
    root.innerHTML = `
      <div class="settings-sec">Appearance</div>
      ${[
        ['system', 'Theme default', 'Use the light or dark canvas from the theme'],
        ['light', 'Light', 'Use light surfaces'],
        ['dark', 'Dark', 'Use dark surfaces'],
      ].map(([mode, title, sub]) => `
        <button type="button" class="settings-row ${s.themeMode === mode ? 'selected' : ''}" data-mode="${mode}">
          <div><div class="settings-row-title">${title}</div><div class="settings-row-sub">${sub}</div></div>
          <span style="color:var(--accent);font-weight:700">${s.themeMode === mode ? '✓' : ''}</span>
        </button>
      `).join('')}

      <button type="button" class="settings-row ${s.oledBlack ? 'selected' : ''}" id="set-oled">
        <div>
          <div class="settings-row-title">True OLED Black</div>
          <div class="settings-row-sub">${s.oledBlack ? 'On · Pure #000000 canvas in dark mode' : 'Off · Use theme dark canvas'}</div>
        </div>
        <span style="color:var(--accent);font-weight:700">${s.oledBlack ? 'ON' : 'OFF'}</span>
      </button>

      <div class="settings-sec">Custom Theme Studio</div>
      <div class="settings-row" style="flex-direction:column;align-items:stretch;gap:8px">
        <div class="settings-row-title">Custom Accent Color</div>
        <div class="chips-row wrap-chips" style="margin:0;padding:0">
          ${CUSTOM_ACCENT_SWATCHES.map((sw) => `
            <button type="button" class="chip ${(s.customAccent || '').toUpperCase() === sw.hex.toUpperCase() ? 'active' : ''}" data-accent-hex="${sw.hex}">
              ${sw.hex ? `<span style="display:inline-block;width:10px;height:10px;border-radius:50%;background:${sw.hex};margin-right:5px;vertical-align:middle"></span>` : ''}${sw.label}
            </button>
          `).join('')}
        </div>
        <div class="settings-row-title" style="margin-top:4px">Heading Typography</div>
        <div class="chips-row wrap-chips" style="margin:0;padding:0">
          ${[['sans-serif-black', 'Bold Sans'], ['serif', 'Editorial Serif'], ['', 'Theme Default']].map(([val, lbl]) => `
            <button type="button" class="chip ${(s.customHeading || '') === val ? 'active' : ''}" data-head-face="${val}">${lbl}</button>
          `).join('')}
        </div>
      </div>

      <div class="settings-sec">Inkframe Theme (${COLOR_PRESETS.length} Curated Studio Themes)</div>
      ${COLOR_PRESETS.map((p) => `
        <button type="button" class="settings-row ${s.colorPreset === p.id ? 'selected' : ''}" data-preset="${p.id}">
          <div>
            <div class="settings-row-title">${esc(p.label)}</div>
            <div class="settings-row-sub">${esc(p.desc)}</div>
          </div>
          <div class="swatch-row">
            <span class="swatch-dot" style="background:${p.shell}"></span>
            <span class="swatch-dot" style="background:${p.shellAccent}"></span>
            <span class="swatch-dot" style="background:${p.cats[0]}"></span>
            <span class="swatch-dot" style="background:${p.cats[1]}"></span>
          </div>
        </button>
      `).join('')}

      <div class="settings-sec">Library &amp; Cloud Sync</div>
      <a class="settings-row" href="#/pro" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">👑 Inkframe Pro &amp; Coin Wallet</div><div class="settings-row-sub">Web-Direct Pro trial, Coins &amp; Friend Referral rewards</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
      <button type="button" class="settings-row" id="set-personalize-btn">
        <div><div class="settings-row-title">🧭 Personalize Reading Plan</div><div class="settings-row-sub">Pick favorite formats, daily goal &amp; signature theme</div></div>
        <span style="color:var(--accent);font-weight:700">Open ›</span>
      </button>
      <a class="settings-row" href="#/free-library" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Free Library</div><div class="settings-row-sub">Books · Comics · Audiobooks · Music · Classic Cinema</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
      <a class="settings-row" href="#/bookstore" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Digital Bookstore &amp; Partner IDs</div><div class="settings-row-sub">100% digital eBooks, comics &amp; audiobooks</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
      <a class="settings-row" href="#/shared" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">📲 eReader Auto-Delivery &amp; Sync</div><div class="settings-row-sub">Kobo Clara BW, Kindle, PocketBook, KOReader OPDS &amp; All eReaders</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
      <button type="button" class="settings-row" id="set-server-btn">
        <div>
          <div class="settings-row-title">Cloud Backend Server</div>
          <div class="settings-row-sub">${esc(getApiBaseUrl())}</div>
        </div>
        <span style="color:var(--accent);font-weight:700">Edit ›</span>
      </button>
      <div class="settings-sec">Backup &amp; Restore</div>
      <button type="button" class="settings-row" id="set-export-backup">
        <div>
          <div class="settings-row-title">Export Full Inkframe Backup</div>
          <div class="settings-row-sub">Save XP, streaks, badges, notes, collections, podcasts &amp; settings as JSON</div>
        </div>
        <span style="color:var(--accent);font-weight:700">Export ›</span>
      </button>
      <button type="button" class="settings-row" id="set-import-backup">
        <div>
          <div class="settings-row-title">Restore Backup File</div>
          <div class="settings-row-sub">Import a previously exported Inkframe JSON backup</div>
        </div>
        <span style="color:var(--accent);font-weight:700">Import ›</span>
      </button>
      <input type="file" id="set-backup-file" accept=".json,application/json" hidden />
    `;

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
    root.querySelector('#set-server-btn')?.addEventListener('click', () => {
      openModal({
        title: 'Cloud Backend Server',
        bodyHtml: `
          <form class="cm-form" id="set-srv-form">
            <label>Backend URL
              <input type="url" name="url" required value="${esc(getApiBaseUrl())}" placeholder="https://inkframe-staging.onrender.com" />
            </label>
            <div style="display:flex;justify-content:flex-end;gap:8px">
              <button type="button" class="btn btn-secondary btn-sm" id="set-srv-cancel">Cancel</button>
              <button type="submit" class="btn btn-primary btn-sm" id="set-srv-save">Save &amp; Test</button>
            </div>
          </form>
        `,
        onMount(slot, close) {
          slot.querySelector('#set-srv-cancel').onclick = close;
          slot.querySelector('#set-srv-form').onsubmit = async (e) => {
            e.preventDefault();
            const btn = slot.querySelector('#set-srv-save');
            btn.disabled = true;
            setApiBaseUrl(e.target.elements.url.value.trim());
            const h = await checkBackendHealth();
            toast(h.ok ? 'Connected to Inkframe server!' : 'Saved URL (server currently unreachable).');
            close();
            paint();
          };
        },
      });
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
      toast('Exported Inkframe backup JSON!');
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
          for (const key of ['profile', 'activity', 'rewards', 'growth', 'collections', 'wishlist', 'notes', 'followedPodcasts', 'savedEpisodes', 'podcastHistory', 'savedRadioStations', 'partners', 'colorPreset', 'themeMode', 'oledBlack', 'customAccent', 'customHeading', 'region']) {
            if (incoming[key] !== undefined) st[key] = incoming[key];
          }
        });
        onThemeChanged?.();
        toast('Backup restored cleanly!');
        paint();
      } catch (err) {
        toast(err?.message || 'Could not read backup JSON.');
      } finally {
        backupFile.value = '';
      }
    });
  }
  paint();
}
