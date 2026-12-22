// Clean Account Authentication: Email+Password Login, Sign Up, 6-Digit Email Code,
// and Google / Apple / GitHub SSO (supports real OAuth2 on Render + instant staging SSO).
import { esc, getApiBaseUrl, openModal, toast } from '../config.js';
import { communityRequest as request } from '../services/api.js?v=3';
import { getState, updateState } from '../state.js?v=3';

const SSO_PROVIDERS = [
  {
    id: 'google',
    label: 'Continue with Google',
    short: 'Google',
    icon: '<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path fill="#EA4335" d="M12 10.2v3.9h5.5c-.2 1.3-1.5 3.9-5.5 3.9-3.3 0-6-2.7-6-6s2.7-6 6-6c1.9 0 3.1.8 3.8 1.5l2.6-2.5C16.8 3.5 14.6 2.5 12 2.5 6.8 2.5 2.5 6.8 2.5 12S6.8 21.5 12 21.5c6.9 0 9.1-4.8 9.1-7.3 0-.5-.1-.9-.1-1.3H12z"/></svg>',
  },
  {
    id: 'apple',
    label: 'Continue with Apple',
    short: 'Apple',
    icon: '<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true"><path d="M16.7 12.6c0-2 1.6-3 1.7-3.1-.9-1.4-2.4-1.6-2.9-1.6-1.2-.1-2.4.7-3 .7-.6 0-1.6-.7-2.6-.7-1.3 0-2.6.8-3.3 2-1.4 2.4-.4 6 1 8 .7 1 1.5 2.1 2.5 2 1 0 1.4-.6 2.6-.6 1.2 0 1.5.6 2.6.6 1.1 0 1.8-1 2.4-1.9.8-1.1 1.1-2.2 1.1-2.2-.1 0-2.1-.8-2.1-3.2zM14.7 6.5c.5-.7.9-1.6.8-2.5-.8 0-1.8.5-2.3 1.2-.5.6-.9 1.5-.8 2.4.9.1 1.8-.4 2.3-1.1z"/></svg>',
  },
  {
    id: 'github',
    label: 'Continue with GitHub',
    short: 'GitHub',
    icon: '<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true"><path d="M12 2C6.5 2 2 6.5 2 12c0 4.4 2.9 8.2 6.8 9.5.5.1.7-.2.7-.5v-1.7c-2.8.6-3.4-1.3-3.4-1.3-.5-1.2-1.1-1.5-1.1-1.5-.9-.6.1-.6.1-.6 1 .1 1.5 1 1.5 1 .9 1.5 2.3 1.1 2.9.8.1-.6.3-1.1.6-1.3-2.2-.3-4.6-1.1-4.6-5 0-1.1.4-2 1-2.7-.1-.3-.4-1.3.1-2.7 0 0 .8-.3 2.8 1a9.6 9.6 0 0 1 5 0c1.9-1.3 2.8-1 2.8-1 .5 1.4.2 2.4.1 2.7.6.7 1 1.6 1 2.7 0 3.9-2.3 4.7-4.6 5 .4.3.7.9.7 1.9v2.8c0 .3.2.6.7.5A10 10 0 0 0 22 12c0-5.5-4.5-10-10-10z"/></svg>',
  },
];

export function getAuthSession() {
  return getState().auth || { authenticated: false, token: '', user: null };
}

function applySignedInUser(res) {
  const user = res?.user;
  if (!user) return;
  updateState((s) => {
    s.auth = {
      authenticated: true,
      token: res.token || s.auth?.token || '',
      user,
    };
    s.profile = {
      ...s.profile,
      name: user.name || s.profile.name,
      handle: user.handle || s.profile.handle,
      bio: user.bio || s.profile.bio || '',
      email: user.email || '',
    };
  });
}

export async function refreshSessionQuietly() {
  try {
    const res = await request('auth/me');
    if (res?.authenticated && res.user) {
      applySignedInUser(res);
      return res.user;
    }
    return null;
  } catch {
    return null;
  }
}

export async function signOutAccount() {
  try {
    await request('auth/logout', { form: {} });
  } catch { /* ignore offline logout */ }
  updateState((s) => {
    s.auth = { authenticated: false, token: '', user: null };
  });
  toast('Signed out.');
}

export function openAuthModal({ initialTab = 'login', onSuccess = null } = {}) {
  let tab = initialTab; // 'login' | 'signup' | 'code'
  let providers = null;
  let ssoPrompt = null; // { id, short }
  let magicEmail = '';
  let magicHint = '';

  openModal({
    title: tab === 'signup' ? 'Create Account' : 'Sign In',
    bodyHtml: '<div id="auth-modal-root">Loading…</div>',
    onMount(slot, close) {
      request('auth/providers').then((d) => { providers = d; render(); }).catch(() => { providers = {}; render(); });

      function finishAuth(res, msg) {
        applySignedInUser(res);
        toast(msg);
        close();
        if (onSuccess) onSuccess(res.user);
      }

      function render() {
        const titleEl = document.querySelector('#modal-root .modal-head h3');
        if (titleEl) {
          titleEl.textContent = ssoPrompt
            ? `Continue with ${ssoPrompt.short}`
            : tab === 'signup' ? 'Create Account' : tab === 'code' ? 'Email Code Sign-In' : 'Sign In';
        }

        if (ssoPrompt) {
          slot.innerHTML = `
            <form class="cm-form" id="auth-sso-form">
              <p class="muted-note" style="margin:0">Enter your ${esc(ssoPrompt.short)} email to sign in or create your Inkframe account.</p>
              <label>Email<input name="email" type="email" required placeholder="you@example.com" autofocus /></label>
              <label>Display Name (optional)<input name="name" maxlength="60" placeholder="Your name" /></label>
              <div style="display:flex;justify-content:space-between;gap:8px;margin-top:4px">
                <button type="button" class="btn btn-secondary btn-sm" id="auth-sso-back">‹ Back</button>
                <button type="submit" class="btn btn-primary" id="auth-sso-go">Continue</button>
              </div>
            </form>
          `;
          slot.querySelector('#auth-sso-back').onclick = () => { ssoPrompt = null; render(); };
          slot.querySelector('#auth-sso-form').onsubmit = async (e) => {
            e.preventDefault();
            const btn = slot.querySelector('#auth-sso-go');
            btn.disabled = true;
            try {
              const fd = new FormData(e.target);
              const res = await request('auth/sso', {
                form: { provider: ssoPrompt.id, email: fd.get('email'), name: fd.get('name') },
              });
              finishAuth(res, `Signed in with ${ssoPrompt.short}!`);
            } catch (err) {
              toast(err.message || 'Sign-in failed.');
              btn.disabled = false;
            }
          };
          return;
        }

        slot.innerHTML = `
          <div class="auth-box">
            <div class="tabs-row" style="margin-bottom:10px">
              <button type="button" class="tab-btn ${tab === 'login' ? 'active' : ''}" data-auth-tab="login">Log In</button>
              <button type="button" class="tab-btn ${tab === 'signup' ? 'active' : ''}" data-auth-tab="signup">Sign Up</button>
              <button type="button" class="tab-btn ${tab === 'code' ? 'active' : ''}" data-auth-tab="code">Email Code</button>
            </div>

            <div class="auth-sso-stack">
              ${SSO_PROVIDERS.map((p) => `
                <button type="button" class="auth-sso-btn" data-sso="${p.id}">
                  ${p.icon}
                  <span>${esc(p.label)}</span>
                </button>
              `).join('')}
            </div>

            <div class="auth-divider"><span>or</span></div>

            ${tab === 'login' ? `
              <form class="cm-form" id="auth-login-form">
                <label>Email or @handle<input name="identifier" required autocomplete="username" placeholder="you@example.com or @alex_reader" /></label>
                <label>Password<input name="password" type="password" required autocomplete="current-password" placeholder="Enter password" /></label>
                <button type="submit" class="btn btn-primary" id="auth-submit-btn">Log In</button>
              </form>
            ` : tab === 'signup' ? `
              <form class="cm-form" id="auth-signup-form">
                <label>Full Name<input name="name" required maxlength="60" autocomplete="name" placeholder="Alex Reader" /></label>
                <label>Username (@handle)<input name="handle" maxlength="32" autocapitalize="none" placeholder="alex_reader" /></label>
                <label>Email<input name="email" type="email" required autocomplete="email" placeholder="you@example.com" /></label>
                <label>Password<input name="password" type="password" required minlength="8" autocomplete="new-password" placeholder="At least 8 characters" /></label>
                <button type="submit" class="btn btn-primary" id="auth-submit-btn">Create Account</button>
              </form>
            ` : `
              ${!magicEmail ? `
                <form class="cm-form" id="auth-magic-req-form">
                  <label>Email<input name="email" type="email" required placeholder="you@example.com" /></label>
                  <button type="submit" class="btn btn-primary" id="auth-submit-btn">Send 6-Digit Code</button>
                </form>
              ` : `
                <form class="cm-form" id="auth-magic-ver-form">
                  <p class="muted-note" style="margin:0">Enter the 6-digit code sent to <strong>${esc(magicEmail)}</strong>.${magicHint ? ` <span style="color:var(--accent);font-weight:700">Code: ${esc(magicHint)}</span>` : ''}</p>
                  <label>6-Digit Code<input name="code" required maxlength="6" inputmode="numeric" placeholder="123456" autofocus /></label>
                  <div style="display:flex;gap:8px;justify-content:space-between">
                    <button type="button" class="btn btn-secondary btn-sm" id="auth-magic-reset">Change Email</button>
                    <button type="submit" class="btn btn-primary" id="auth-submit-btn">Verify &amp; Sign In</button>
                  </div>
                </form>
              `}
            `}
          </div>
        `;

        slot.querySelectorAll('[data-auth-tab]').forEach((b) => {
          b.onclick = () => { tab = b.dataset.authTab; magicEmail = ''; magicHint = ''; render(); };
        });

        slot.querySelectorAll('[data-sso]').forEach((btn) => {
          btn.onclick = () => {
            const pid = btn.dataset.sso;
            const info = providers?.[pid];
            if (info?.oauthLive && info.startUrl) {
              window.location.href = `${getApiBaseUrl()}${info.startUrl}`;
              return;
            }
            const meta = SSO_PROVIDERS.find((x) => x.id === pid);
            ssoPrompt = { id: pid, short: meta?.short || pid };
            render();
          };
        });

        slot.querySelector('#auth-login-form')?.addEventListener('submit', async (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#auth-submit-btn');
          btn.disabled = true;
          try {
            const fd = new FormData(e.target);
            const res = await request('auth/login', { form: { identifier: fd.get('identifier'), password: fd.get('password') } });
            finishAuth(res, `Welcome back, ${res.user?.name || 'Reader'}!`);
          } catch (err) {
            toast(err.message || 'Login failed.');
            btn.disabled = false;
          }
        });

        slot.querySelector('#auth-signup-form')?.addEventListener('submit', async (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#auth-submit-btn');
          btn.disabled = true;
          try {
            const fd = new FormData(e.target);
            const res = await request('auth/signup', {
              form: { name: fd.get('name'), handle: fd.get('handle'), email: fd.get('email'), password: fd.get('password') },
            });
            finishAuth(res, `Account created! Welcome, ${res.user?.name || 'Reader'}.`);
          } catch (err) {
            toast(err.message || 'Could not create account.');
            btn.disabled = false;
          }
        });

        slot.querySelector('#auth-magic-req-form')?.addEventListener('submit', async (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#auth-submit-btn');
          btn.disabled = true;
          try {
            const email = e.target.elements.email.value.trim();
            const res = await request('auth/magic/request', { form: { email } });
            magicEmail = email;
            magicHint = res.previewCode || '';
            render();
          } catch (err) {
            toast(err.message || 'Could not send code.');
            btn.disabled = false;
          }
        });

        slot.querySelector('#auth-magic-reset')?.addEventListener('click', () => {
          magicEmail = '';
          magicHint = '';
          render();
        });

        slot.querySelector('#auth-magic-ver-form')?.addEventListener('submit', async (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#auth-submit-btn');
          btn.disabled = true;
          try {
            const code = e.target.elements.code.value.trim();
            const res = await request('auth/magic/verify', { form: { email: magicEmail, code } });
            finishAuth(res, `Signed in as ${res.user?.name || magicEmail}!`);
          } catch (err) {
            toast(err.message || 'Invalid code.');
            btn.disabled = false;
          }
        });
      }

      render();
    },
  });
}
