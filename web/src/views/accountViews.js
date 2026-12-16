// Exact Android Destination Tabs: Activity (JournalView), Profile (ProfileView), and Settings (18 ColorPresets)!
import { esc, getApiBaseUrl, setApiBaseUrl, toast } from '../config.js';
import { checkBackendHealth } from '../services/api.js?v=3';
import { getState, localShelfFiles, setAppearance, updateState } from '../state.js?v=3';
import { COLOR_PRESETS, CUSTOM_ACCENT_SWATCHES } from '../theme.js?v=3';

export function renderActivityView(root) {
  const s = getState();
  const act = s.activity;
  const cells = Array.from({ length: 28 }, (_, i) => {
    const level = i === 27 ? 3 : (i % 5 === 0 ? 2 : i % 3 === 0 ? 1 : 0);
    const alpha = [0.08, 0.35, 0.65, 1.0][level];
    return `<div class="heat-cell" style="background:var(--accent);opacity:${alpha}"></div>`;
  }).join('');

  root.innerHTML = `
    <h1 class="home-heading">Activity</h1>
    <div class="stat-grid-3">
      <div class="stat-box"><div class="stat-val">${act.streakDays}d</div><div class="stat-lbl">Streak</div></div>
      <div class="stat-box"><div class="stat-val">${act.focusMinutesToday}m</div><div class="stat-lbl">Focused Today</div></div>
      <div class="stat-box"><div class="stat-val">${act.dailyGoalMinutes}m</div><div class="stat-lbl">Daily Goal</div></div>
    </div>

    <div class="media-card" style="flex-direction:column;align-items:stretch;margin-bottom:12px">
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px">
        <span style="font-weight:700;font-size:14px">Last 28 Days</span>
        <button type="button" class="btn btn-secondary btn-sm" id="act-goal-btn">Edit Goal</button>
      </div>
      <div class="heatmap-grid">${cells}</div>
    </div>

    <div class="settings-sec">Recent Sessions</div>
    <div class="cards-stack">
      ${(act.sessions || []).map((ses) => `
        <div class="settings-row">
          <div>
            <div class="settings-row-title">${esc(ses.title)}</div>
            <div class="settings-row-sub">${esc(ses.kind)} · ${esc(ses.date)}</div>
          </div>
          <span style="color:var(--accent);font-weight:700">${ses.minutes}m</span>
        </div>
      `).join('')}
    </div>
  `;

  root.querySelector('#act-goal-btn')?.addEventListener('click', () => {
    const next = Number(prompt('Daily reading goal (minutes):', String(act.dailyGoalMinutes)));
    if (next >= 5 && next <= 600) {
      updateState((st) => { st.activity.dailyGoalMinutes = Math.round(next); });
      renderActivityView(root);
    }
  });
}

export function renderProfileView(root) {
  function paint() {
    const s = getState();
    const p = s.profile;
    const totalLocal = Object.values(localShelfFiles).reduce((a, b) => a + b.length, 0);
    const initials = (p.name || 'AR').split(/\s+/).slice(0, 2).map((w) => w[0]?.toUpperCase() || '').join('');
    root.innerHTML = `
      <h1 class="home-heading">Profile</h1>
      <div class="media-card" style="margin-bottom:14px">
        <div class="cover-box square" style="border-radius:50%;background:var(--accent);color:var(--on-accent);font-size:22px">${esc(initials)}</div>
        <div class="card-body">
          <h3 class="card-title">${esc(p.name)}</h3>
          <div class="card-author">@${esc(p.handle)}</div>
          <p class="card-desc" style="-webkit-line-clamp:3">${esc(p.bio)}</p>
          <button type="button" class="btn btn-secondary btn-sm" id="prof-edit-btn">Edit Profile</button>
        </div>
      </div>

      <div class="stat-grid-3">
        <div class="stat-box"><div class="stat-val">${totalLocal}</div><div class="stat-lbl">Local Files</div></div>
        <div class="stat-box"><div class="stat-val">${s.wishlist.length}</div><div class="stat-lbl">Wishlist</div></div>
        <div class="stat-box"><div class="stat-val">${s.notes.length}</div><div class="stat-lbl">Quick Notes</div></div>
      </div>

      <div class="settings-sec">Shortcuts</div>
      <a class="settings-row" href="#/settings" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Settings &amp; 18 Themes</div><div class="settings-row-sub">Appearance, OLED black, server &amp; store partners</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
      <a class="settings-row" href="#/bookstore" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Digital Bookstore Wishlist</div><div class="settings-row-sub">${s.wishlist.length} saved digital titles</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
    `;

    root.querySelector('#prof-edit-btn')?.addEventListener('click', () => {
      const name = prompt('Display name:', p.name);
      if (name === null) return;
      const bio = prompt('Short bio:', p.bio);
      updateState((st) => {
        if (name.trim()) st.profile.name = name.trim();
        if (bio !== null) st.profile.bio = bio.trim();
      });
      paint();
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
        <div class="chips-row" style="margin:0;padding:0">
          ${CUSTOM_ACCENT_SWATCHES.map((sw) => `
            <button type="button" class="chip ${(s.customAccent || '').toUpperCase() === sw.hex.toUpperCase() ? 'active' : ''}" data-accent-hex="${sw.hex}">
              ${sw.hex ? `<span style="display:inline-block;width:10px;height:10px;border-radius:50%;background:${sw.hex};margin-right:5px;vertical-align:middle"></span>` : ''}${sw.label}
            </button>
          `).join('')}
        </div>
        <div class="settings-row-title" style="margin-top:4px">Heading Typography</div>
        <div class="chips-row" style="margin:0;padding:0">
          ${[['sans-serif-black', 'Bold Sans'], ['serif', 'Editorial Serif'], ['', 'Theme Default']].map(([val, lbl]) => `
            <button type="button" class="chip ${(s.customHeading || '') === val ? 'active' : ''}" data-head-face="${val}">${lbl}</button>
          `).join('')}
        </div>
      </div>

      <div class="settings-sec">Inkframe Theme (${COLOR_PRESETS.length} Android Presets)</div>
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
      <a class="settings-row" href="#/free-library" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Free Library</div><div class="settings-row-sub">30 Free Books · 20 Free Comics · 27 Free Audiobooks</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
      <a class="settings-row" href="#/bookstore" style="text-decoration:none;color:inherit">
        <div><div class="settings-row-title">Digital Bookstore &amp; Partner IDs</div><div class="settings-row-sub">100% digital eBooks, comics &amp; audiobooks</div></div>
        <span style="color:var(--accent);font-weight:700">›</span>
      </a>
      <button type="button" class="settings-row" id="set-server-btn">
        <div>
          <div class="settings-row-title">Cloud Backend Server</div>
          <div class="settings-row-sub">${esc(getApiBaseUrl())}</div>
        </div>
        <span style="color:var(--accent);font-weight:700">Edit ›</span>
      </button>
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
        setAppearance({ colorPreset: b.getAttribute('data-preset'), themeMode: 'system' });
        onThemeChanged?.();
        paint();
      };
    });
    root.querySelector('#set-server-btn')?.addEventListener('click', async () => {
      const next = prompt('Inkframe Backend URL (e.g. https://inkframe-api.onrender.com):', getApiBaseUrl());
      if (next === null) return;
      setApiBaseUrl(next);
      const h = await checkBackendHealth();
      toast(h.ok ? 'Connected to Inkframe server!' : 'Saved URL (server currently unreachable).');
      paint();
    });
  }
  paint();
}
