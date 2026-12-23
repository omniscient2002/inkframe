// Production-Grade Inkframe Auth Gate & Session Lifecycle:
// - Mandatory first-launch Sign In / Create Account (zero fake auto-login!)
// - Password strength meter (10+ chars, mixed classes or 14+ passphrase)
// - RFC 6238 TOTP 2FA challenge step (+ one-time recovery code support)
// - Real OAuth2 SSO buttons shown ONLY when live server keys are configured
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=26';
import { communityRequest as request } from '../services/api.js?v=26';
import { applyBillingSnapshot } from '../services/growthEngine.js?v=26';
import { getState, updateState } from '../state.js?v=26';

export function getAuthSession() {
  return getState().auth || { authenticated: false, token: '', csrf: '', sessionId: '', user: null };
}

export function evaluatePasswordStrength(pw = '') {
  const s = String(pw || '');
  const checks = {
    len: s.length >= 10,
    lower: /[a-z]/.test(s),
    upper: /[A-Z]/.test(s),
    digit: /\d/.test(s),
    symbol: /[^A-Za-z0-9]/.test(s),
    passphrase: s.length >= 14,
  };
  const classes = [checks.lower, checks.upper, checks.digit, checks.symbol].filter(Boolean).length;
  const ok = s.length >= 10 && s.length <= 128 && (checks.passphrase || classes >= 3);
  let score = 0;
  if (s.length >= 6) score = 1;
  if (s.length >= 10 && classes >= 2) score = 2;
  if (ok) score = 3;
  if (ok && (s.length >= 14 || classes === 4)) score = 4;
  const labels = ['', 'Weak', 'Fair', 'Strong', 'Excellent'];
  return { score, label: labels[score] || '', ok, checks, classes };
}

export function applySignedInUser(res) {
  const user = res?.user;
  if (!user) return;
  updateState((s) => {
    s.auth = {
      authenticated: true,
      token: res.token || s.auth?.token || '',
      csrf: res.csrf || s.auth?.csrf || '',
      sessionId: res.sessionId || s.auth?.sessionId || '',
      user,
    };
    s.profile = {
      ...s.profile,
      name: user.name || '',
      handle: user.handle || '',
      bio: user.bio || '',
      email: user.email || '',
    };
  });
  if (res.membership || res.entitlements) {
    applyBillingSnapshot({ membership: res.membership, entitlements: res.entitlements });
  }
}

export function clearAuthLocal() {
  updateState((s) => {
    s.auth = { authenticated: false, token: '', csrf: '', sessionId: '', user: null };
    s.membership = null;
    s.entitlements = null;
  });
}

export async function refreshSessionQuietly() {
  try {
    const res = await request('auth/me');
    if (res?.authenticated && res.user) {
      applySignedInUser(res);
      return res.user;
    }
    clearAuthLocal();
    return null;
  } catch {
    return null;
  }
}

export async function signOutAccount({ allDevices = false } = {}) {
  try {
    await request(allDevices ? 'auth/logout-all' : 'auth/logout', { form: {} });
  } catch { /* clear locally regardless */ }
  clearAuthLocal();
  toast(allDevices ? 'Signed out from all devices.' : 'Signed out.');
  window.dispatchEvent(new CustomEvent('inkframe-auth-required'));
}

function buildAuthMarkup({ tab, challenge, providers, errorMsg }) {
  const liveGoogle = Boolean(providers?.google?.oauthLive);
  const liveGithub = Boolean(providers?.github?.oauthLive);
  const hasLiveSso = liveGoogle || liveGithub;

  if (challenge) {
    return `
      <div class="auth-gate-card">
        <div class="auth-brand-row">
          <span class="inkframe-mark">${iconSvg('lock', 16)}</span>
          <span class="inkframe-wordmark">Two-Factor Verification</span>
        </div>
        <h1 class="auth-gate-title">Enter your verification code</h1>
        <p class="auth-gate-sub">Open your authenticator app and enter the 6-digit code—or use one of your <code>INKF-XXXX-XXXX</code> recovery codes.</p>
        ${errorMsg ? `<div class="auth-error-banner" role="alert">${esc(errorMsg)}</div>` : ''}
        <form class="cm-form" id="auth-2fa-form" novalidate>
          <label>Authenticator or recovery code
            <input class="input" name="code" required maxlength="20" autocomplete="one-time-code" placeholder="123456" autofocus />
          </label>
          <div class="auth-gate-actions">
            <button type="button" class="btn btn-secondary" id="auth-2fa-back">Back</button>
            <button type="submit" class="btn btn-primary" id="auth-submit-btn">Verify &amp; Sign In</button>
          </div>
        </form>
      </div>
    `;
  }

  return `
    <div class="auth-gate-card">
      <div class="auth-brand-row">
        <span class="inkframe-mark">${iconSvg('book', 16)}</span>
        <span class="inkframe-wordmark">Inkframe</span>
      </div>
      <h1 class="auth-gate-title">${tab === 'signup' ? 'Create your account' : 'Welcome back'}</h1>
      <p class="auth-gate-sub">${tab === 'signup'
        ? 'Your quiet-luxury reading, media & wireless Kobo studio. Encrypted sessions with optional 2FA.'
        : 'Sign in with your email (or @handle) and password to open your library.'}</p>

      <div class="tabs-row auth-mode-tabs" role="tablist">
        <button type="button" class="tab-btn ${tab === 'login' ? 'active' : ''}" data-auth-tab="login" role="tab" aria-selected="${tab === 'login'}">Sign In</button>
        <button type="button" class="tab-btn ${tab === 'signup' ? 'active' : ''}" data-auth-tab="signup" role="tab" aria-selected="${tab === 'signup'}">Create Account</button>
      </div>

      ${errorMsg ? `<div class="auth-error-banner" role="alert">${esc(errorMsg)}</div>` : ''}

      ${hasLiveSso ? `
        <div class="auth-sso-stack">
          ${liveGoogle ? `<a class="auth-sso-btn" href="${esc(getApiBaseUrl())}/inkframe/auth/oauth/google"><span>Continue with Google</span></a>` : ''}
          ${liveGithub ? `<a class="auth-sso-btn" href="${esc(getApiBaseUrl())}/inkframe/auth/oauth/github"><span>Continue with GitHub</span></a>` : ''}
        </div>
        <div class="auth-divider"><span>or</span></div>
      ` : ''}

      ${tab === 'login' ? `
        <form class="cm-form" id="auth-login-form">
          <label>Email or @handle
            <input class="input" name="identifier" required autocomplete="username" placeholder="you@example.com or @handle" />
          </label>
          <label>Password
            <div class="pw-field-wrap">
              <input class="input" name="password" type="password" required autocomplete="current-password" placeholder="Enter your password" />
              <button type="button" class="pw-toggle-btn" data-pw-toggle aria-label="Show password">Show</button>
            </div>
          </label>
          <button type="submit" class="btn btn-primary auth-submit-full" id="auth-submit-btn">Sign In</button>
        </form>
      ` : `
        <form class="cm-form" id="auth-signup-form">
          <label>Full Name
            <input class="input" name="name" required minlength="2" maxlength="60" autocomplete="name" placeholder="Your name" />
          </label>
          <label>Username (@handle)
            <input class="input" name="handle" maxlength="32" autocapitalize="none" autocomplete="off" placeholder="your_handle" />
          </label>
          <label>Email
            <input class="input" name="email" type="email" required autocomplete="email" placeholder="you@example.com" />
          </label>
          <label>Password
            <div class="pw-field-wrap">
              <input class="input" name="password" id="signup-pw-input" type="password" required minlength="10" maxlength="128" autocomplete="new-password" placeholder="10+ chars, mixed case, number & symbol" />
              <button type="button" class="pw-toggle-btn" data-pw-toggle aria-label="Show password">Show</button>
            </div>
          </label>
          <div class="pw-meter" id="signup-pw-meter" aria-live="polite">
            <div class="pw-bars"><span></span><span></span><span></span><span></span></div>
            <div class="pw-meta">
              <span id="signup-pw-label">Minimum 10 characters</span>
              <span>PBKDF2 · 310k rounds</span>
            </div>
          </div>
          <label>Confirm Password
            <input class="input" name="confirmPassword" type="password" required minlength="10" autocomplete="new-password" placeholder="Re-enter password" />
          </label>
          <button type="submit" class="btn btn-primary auth-submit-full" id="auth-submit-btn">Create Account</button>
        </form>
      `}

      <div class="auth-security-foot">
        <span>${iconSvg('shield', 13)} HttpOnly session cookies</span>
        <span>${iconSvg('lock', 13)} Optional TOTP 2FA</span>
      </div>
    </div>
  `;
}

function mountAuthController(slot, { initialTab = 'login', onSuccess }) {
  let tab = initialTab;
  let challenge = null;
  let providers = null;
  let errorMsg = '';

  request('auth/providers').then((d) => { providers = d; render(); }).catch(() => { providers = {}; });

  function finish(res, msg) {
    applySignedInUser(res);
    toast(msg);
    if (onSuccess) onSuccess(res.user);
  }

  function bindPasswordToggles() {
    slot.querySelectorAll('[data-pw-toggle]').forEach((btn) => {
      btn.onclick = () => {
        const input = btn.parentElement?.querySelector('input');
        if (!input) return;
        const showing = input.type === 'text';
        input.type = showing ? 'password' : 'text';
        btn.textContent = showing ? 'Show' : 'Hide';
      };
    });
  }

  function bindStrengthMeter() {
    const inp = slot.querySelector('#signup-pw-input');
    const meter = slot.querySelector('#signup-pw-meter');
    const lbl = slot.querySelector('#signup-pw-label');
    if (!inp || !meter || !lbl) return;
    inp.addEventListener('input', () => {
      const res = evaluatePasswordStrength(inp.value);
      meter.dataset.score = String(res.score);
      lbl.textContent = !inp.value
        ? 'Minimum 10 characters'
        : res.ok ? `${res.label} password` : 'Add uppercase, number, symbol (or 14+ chars)';
    });
  }

  function render() {
    slot.innerHTML = buildAuthMarkup({ tab, challenge, providers, errorMsg });
    bindPasswordToggles();
    bindStrengthMeter();

    slot.querySelectorAll('[data-auth-tab]').forEach((b) => {
      b.onclick = () => { tab = b.dataset.authTab; errorMsg = ''; render(); };
    });

    slot.querySelector('#auth-2fa-back')?.addEventListener('click', () => {
      challenge = null; errorMsg = ''; render();
    });

    slot.querySelector('#auth-2fa-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      errorMsg = '';
      const btn = slot.querySelector('#auth-submit-btn');
      btn.disabled = true;
      try {
        const code = e.target.elements.code.value.trim();
        const res = await request('auth/2fa/verify', { form: { challengeToken: challenge, code } });
        finish(res, `Welcome back, ${res.user?.name || 'Reader'}!`);
      } catch (err) {
        errorMsg = err.message || 'Invalid verification code.';
        render();
      }
    });

    slot.querySelector('#auth-login-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      errorMsg = '';
      const btn = slot.querySelector('#auth-submit-btn');
      btn.disabled = true;
      try {
        const fd = new FormData(e.target);
        const res = await request('auth/login', { form: { identifier: fd.get('identifier'), password: fd.get('password') } });
        if (res.requires2fa && res.challengeToken) {
          challenge = res.challengeToken;
          render();
          return;
        }
        finish(res, `Welcome back, ${res.user?.name || 'Reader'}!`);
      } catch (err) {
        errorMsg = err.message || 'Sign-in failed.';
        render();
      }
    });

    slot.querySelector('#auth-signup-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      errorMsg = '';
      const fd = new FormData(e.target);
      const pw = String(fd.get('password') || '');
      const confirmPw = String(fd.get('confirmPassword') || '');
      if (pw !== confirmPw) {
        errorMsg = 'Passwords do not match.';
        render();
        return;
      }
      const strength = evaluatePasswordStrength(pw);
      if (!strength.ok) {
        errorMsg = 'Use at least 10 chars with 3 of: lowercase, uppercase, numbers, symbols (or a 14+ char passphrase).';
        render();
        return;
      }
      const btn = slot.querySelector('#auth-submit-btn');
      btn.disabled = true;
      try {
        const res = await request('auth/signup', {
          form: { name: fd.get('name'), handle: fd.get('handle'), email: fd.get('email'), password: pw },
        });
        finish(res, `Account created! Welcome, ${res.user?.name || 'Reader'}.`);
      } catch (err) {
        errorMsg = err.message || 'Could not create account.';
        render();
      }
    });
  }

  render();
}

export function renderAuthGate(root, { initialTab = 'login', onAuthenticated } = {}) {
  root.innerHTML = '<div class="auth-gate-shell"><div id="auth-gate-slot"></div></div>';
  mountAuthController(root.querySelector('#auth-gate-slot'), {
    initialTab,
    onSuccess: (user) => {
      if (onAuthenticated) onAuthenticated(user);
    },
  });
}

export function openAuthModal({ initialTab = 'login', onSuccess = null } = {}) {
  openModal({
    title: initialTab === 'signup' ? 'Create Account' : 'Sign In',
    bodyHtml: '<div id="auth-modal-slot"></div>',
    onMount(slot, close) {
      mountAuthController(slot, {
        initialTab,
        onSuccess: (user) => { close(); if (onSuccess) onSuccess(user); },
      });
    },
  });
}
