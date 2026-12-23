// Inkframe Entrepreneur Suite — Dedicated Full-Screen Views (No Cramped Content Dialog Boxes!):
// 1. Personalize Reading Plan Quiz
// 2. Inkframe Pro Membership (#/pro)
// 3. Coin Wallet & Micro-Packs (#/wallet)
// 4. Two-Sided Friend Referral Ladder (#/referrals)
// 5. Indie Originals Full-Screen Reader (#/original?id=...)
// 6. Creator Studio Dashboard & Publisher (#/creator-studio)
import { closeModal, esc, openModal, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import {
  claimReferralCode,
  fetchCreatorCatalog,
  fetchReferralStatus,
  publishCreatorWork,
  tipCreatorWork,
  unlockCreatorChapter,
} from '../services/api.js?v=3';
import { queueCreatorWorkToEreaders } from '../services/ereaderSync.js?v=17';
import {
  activateProTrial,
  addCoins,
  applyReferralRewardsLocal,
  cancelProTrial,
  createGiftPassCode,
  getGrowthSnapshot,
  markChapterUnlockedLocal,
  saveOnboardingPlan,
  spendCoins,
} from '../services/growthEngine.js';
import { goBack } from '../services/navigation.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { getState, updateState } from '../state.js?v=3';

const FORMAT_CHOICES = [
  { id: 'books', label: '📚 Books & EPUBs' },
  { id: 'comics', label: '🎨 Comics & Manga' },
  { id: 'feeds', label: '📰 Daily Reading' },
  { id: 'audiobooks', label: '🎧 Audiobooks' },
  { id: 'podcasts', label: '🎙️ Podcasts & Radio' },
  { id: 'music', label: '🎵 Free Indie Music' },
];

const VIBE_CHOICES = [
  { id: 'MONOCHROME', label: 'Alabaster Ink', desc: 'Gallery alabaster paper, obsidian ink & crisp sans' },
  { id: 'PAPER_ORCHARD', label: 'Rosewood Atelier', desc: 'Blush-linen paper, deep rosewood & editorial serif' },
  { id: 'BOTANICAL_SAGE', label: 'Kyoto Moss', desc: 'Warm parchment, forest pine & biophilic serif' },
  { id: 'KYOTO_KINTSUGI', label: 'Sumi Gold', desc: 'Sumi charcoal canvas, brushed gold & jade accents' },
  { id: 'MIDNIGHT_INDIGO', label: 'Nocturne Atlas', desc: 'Abyssal sapphire night, glacier ice & crisp sans' },
];

const workCache = new Map();

export function openPersonalizePlanModal(onSaved) {
  const snap = getGrowthSnapshot();
  const chosenFormats = new Set(snap.onboarding.formats?.length ? snap.onboarding.formats : ['books', 'feeds']);
  let chosenGoal = snap.onboarding.goalMinutes || 15;
  let chosenVibe = snap.onboarding.vibe || getState().colorPreset || 'MONOCHROME';
  let step = 1;

  openModal({
    title: '🧭 Personalize Your Inkframe Plan',
    fullscreen: true,
    bodyHtml: '<div id="ob-slot"></div>',
    onMount(slot, close) {
      function paint() {
        if (step === 1) {
          slot.innerHTML = `
            <p class="ob-sub">Step 1 of 2 · Tell Inkframe what you love so your shelf, daily quests, and reading goal fit your routine.</p>
            <div class="ob-label">What do you enjoy most?</div>
            <div class="chips-row wrap-chips" style="margin:6px 0 14px">
              ${FORMAT_CHOICES.map((f) => `
                <button type="button" class="chip ${chosenFormats.has(f.id) ? 'active' : ''}" data-ob-fmt="${f.id}">${f.label}</button>
              `).join('')}
            </div>
            <div class="ob-label">Daily calm reading or listening goal</div>
            <div class="chips-row wrap-chips" style="margin:6px 0 14px">
              ${[5, 15, 30, 60].map((m) => `
                <button type="button" class="chip ${chosenGoal === m ? 'active' : ''}" data-ob-goal="${m}">${m} min / day</button>
              `).join('')}
            </div>
            <div class="ob-label">Pick your signature theme (5 curated studio themes)</div>
            <div class="cards-stack" style="margin:6px 0 14px">
              ${VIBE_CHOICES.map((v) => `
                <button type="button" class="settings-row ${chosenVibe === v.id ? 'selected' : ''}" data-ob-vibe="${v.id}">
                  <div><div class="settings-row-title">${esc(v.label)}</div><div class="settings-row-sub">${esc(v.desc)}</div></div>
                  <span style="color:var(--accent);font-weight:700">${chosenVibe === v.id ? '✓' : ''}</span>
                </button>
              `).join('')}
            </div>
            <div style="display:flex;justify-content:flex-end;gap:8px">
              <button type="button" class="btn btn-secondary btn-sm" id="ob-skip">Later</button>
              <button type="button" class="btn btn-primary btn-sm" id="ob-next">Build My Plan ›</button>
            </div>
          `;
          slot.querySelectorAll('[data-ob-fmt]').forEach((b) => {
            b.onclick = () => {
              const id = b.getAttribute('data-ob-fmt');
              if (chosenFormats.has(id) && chosenFormats.size > 1) chosenFormats.delete(id);
              else chosenFormats.add(id);
              paint();
            };
          });
          slot.querySelectorAll('[data-ob-goal]').forEach((b) => {
            b.onclick = () => { chosenGoal = Number(b.getAttribute('data-ob-goal')); paint(); };
          });
          slot.querySelectorAll('[data-ob-vibe]').forEach((b) => {
            b.onclick = () => { chosenVibe = b.getAttribute('data-ob-vibe'); paint(); };
          });
          slot.querySelector('#ob-skip').onclick = close;
          slot.querySelector('#ob-next').onclick = () => {
            saveOnboardingPlan({ formats: [...chosenFormats], goalMinutes: chosenGoal, vibe: chosenVibe });
            step = 2;
            paint();
          };
        } else {
          const fresh = getGrowthSnapshot();
          const estBooksYr = Math.max(6, Math.round((chosenGoal * 365) / 360));
          slot.innerHTML = `
            <div class="pro-hero-card">
              <div class="pro-eyebrow">YOUR PERSONALIZED INKFRAME PLAN</div>
              <h3 style="margin:6px 0 8px;font-size:20px">${chosenGoal} min/day · ~${estBooksYr} titles/year</h3>
              <p style="margin:0 0 12px;font-size:13.5px;color:var(--muted)">
                Your daily goal, Starter Streak Shield, and curated reading shelves are ready.
              </p>
              <div class="pro-perks-mini">
                <span>Daily Goal set to ${chosenGoal} min</span>
                <span>${[...chosenFormats].length} favorite media hubs curated</span>
                <span>Includes Starter Streak Shield</span>
              </div>
            </div>
            <div style="display:flex;flex-wrap:wrap;gap:8px;justify-content:flex-end;margin-top:12px">
              <button type="button" class="btn btn-secondary btn-sm" id="ob-pro-btn">Explore Inkframe Pro ›</button>
              <button type="button" class="btn btn-primary btn-sm" id="ob-finish">Start Reading ✓</button>
            </div>
          `;
          slot.querySelector('#ob-pro-btn').onclick = () => {
            close();
            onSaved?.();
            window.location.hash = '#/pro';
          };
          slot.querySelector('#ob-finish').onclick = () => {
            close();
            onSaved?.();
          };
        }
      }
      paint();
    },
  });
}

export function openCoinTopUpModal() {
  closeModal();
  window.location.hash = '#/pro';
}

export function renderCoinWalletView(root) {
  renderProView(root);
}

export function openReferralModal() {
  closeModal();
  window.location.hash = '#/referrals';
}

export function renderReferralsView(root) {
  const profile = getState().profile || {};
  const handle = profile.handle || 'alex_reader';
  let serverData = null;

  function paint() {
    const snap = getGrowthSnapshot();
    const code = serverData?.code || snap.referralCode;
    const count = Math.max(snap.referredCount, Number(serverData?.referredCount) || 0);
    const shareUrl = `${window.location.origin}/#/home?ref=${encodeURIComponent(code)}`;
    const milestones = snap.milestones.map((m) => ({ ...m, reached: count >= m.target }));
    const pct = Math.min(100, Math.round((count / 5) * 100));

    root.innerHTML = `
      <div class="detail-page">
        <div class="pro-hero-card" style="margin-bottom:14px">
          <div class="pro-eyebrow">TWO-SIDED READER REFERRAL</div>
          <p style="margin:6px 0 10px;font-size:13.5px;color:var(--muted)">
            Share your personal invite code. Both you and your friend unlock <strong>+7 Free Days of Inkframe Pro &amp; +1 Streak Shield</strong> immediately.
          </p>
          <div class="ref-code-box">
            <strong id="ref-my-code">${esc(code)}</strong>
            <button type="button" class="btn btn-primary btn-sm" id="ref-copy-link">Copy Invite Link</button>
          </div>
          <div class="rank-xp-track" style="margin-top:10px"><div class="rank-xp-fill" style="width:${pct}%"></div></div>
          <div style="font-size:12px;color:var(--muted);margin-top:5px">${count} of 5 friends invited toward a Free 30-Day Pro Pass</div>
        </div>

        <h2 style="margin:12px 0 8px;font-size:17px">Milestone Ladder</h2>
        <div class="cards-stack" style="margin-bottom:14px">
          ${milestones.map((m) => `
            <div class="settings-row ${m.reached ? 'selected' : ''}">
              <div>
                <div class="settings-row-title">${m.reached ? '✓ ' : '🔒 '}${m.target} ${m.target === 1 ? 'Friend' : 'Friends'} · ${esc(m.title)}</div>
                <div class="settings-row-sub">${esc(m.reward)}</div>
              </div>
              <span style="color:var(--accent);font-weight:700">${m.reached ? 'Unlocked' : `${count}/${m.target}`}</span>
            </div>
          `).join('')}
        </div>

        <form class="cm-form" id="ref-claim-form" style="margin:0">
          <label>Have a friend’s referral code? (Try <code>REF-MAYA26</code>)
            <div style="display:flex;gap:8px;margin-top:4px">
              <input class="input" name="code" placeholder="REF-MAYA26" maxlength="20" required />
              <button type="submit" class="btn btn-primary btn-sm" id="ref-claim-btn">Claim</button>
            </div>
          </label>
        </form>
      </div>
    `;

    root.querySelector('#ref-copy-link').onclick = () => {
      if (navigator.clipboard?.writeText) {
        navigator.clipboard.writeText(shareUrl).then(() => toast(`Copied invite link (${code})!`)).catch(() => toast(shareUrl));
      } else {
        toast(shareUrl);
      }
    };

    root.querySelector('#ref-claim-form').onsubmit = async (e) => {
      e.preventDefault();
      const btn = root.querySelector('#ref-claim-btn');
      const inputCode = String(e.target.elements.code.value || '').trim().toUpperCase();
      if (!inputCode) return;
      btn.disabled = true;
      try {
        const res = await claimReferralCode({ code: inputCode, friendName: profile.name || 'Alex Reader', handle });
        serverData = res;
        applyReferralRewardsLocal({
          code: inputCode,
          bonusXp: res.bonusXp || 200,
          bonusCoins: res.bonusCoins || 25,
          bonusShields: res.bonusShields || 1,
          referredCount: res.referredCount || (count + 1),
        });
        paint();
      } catch (err) {
        toast(err?.message || 'Could not claim referral code.');
        btn.disabled = false;
      }
    };
  }

  const mountHash = window.location.hash;
  root.innerHTML = '<div class="loading-shell">Loading your referral ladder…</div>';
  fetchReferralStatus(handle)
    .then((data) => { if (!root.isConnected || window.location.hash !== mountHash) return; serverData = data; paint(); })
    .catch(() => { if (root.isConnected && window.location.hash === mountHash) paint(); });
}

export function renderProView(root) {
  let billing = 'annual';

  function paint() {
    const snap = getGrowthSnapshot();
    const p = snap.pricing;
    const priceLine = billing === 'lifetime' ? p.lifetime : billing === 'annual' ? `${p.annual} (${p.annualMonthlyEquiv})` : p.monthly;
    root.innerHTML = `
      <div class="pro-screen">
        <div class="pro-hero-card">
          <div style="display:flex;justify-content:space-between;align-items:center;gap:8px">
            <span class="pro-eyebrow" style="display:inline-flex;align-items:center;gap:5px">${iconSvg('crown', 13)} INKFRAME PRO</span>
            <button type="button" class="btn btn-secondary btn-sm" id="pro-region-btn">${snap.region === 'IN' ? 'India (₹)' : 'Global ($)'}</button>
          </div>
          <h1 style="margin:8px 0 6px;font-size:26px;font-family:var(--font-heading);letter-spacing:-0.025em">Read deeper. Sync everywhere.</h1>
          <p style="margin:0 0 14px;font-size:13.5px;color:var(--muted)">
            Your library, Free Classics, Daily Reading &amp; Community are always free. Pro unlocks automatic Kobo KEPUB sync, full Indie Originals access, cloud shelves, and studio craft.
          </p>
          ${snap.proActive ? `
            <div class="pro-active-banner">
              <strong style="display:inline-flex;align-items:center;gap:6px">${iconSvg('crown', 15)} Inkframe Pro Active (${snap.proDaysLeft} days remaining)</strong>
              <button type="button" class="btn btn-secondary btn-sm" id="pro-cancel-btn">Switch to Free</button>
            </div>
          ` : `
            <div class="pro-tier-track" role="tablist" aria-label="Billing cycle">
              <button type="button" class="pro-tier-btn ${billing === 'monthly' ? 'active' : ''}" data-bill="monthly">Monthly</button>
              <button type="button" class="pro-tier-btn ${billing === 'annual' ? 'active' : ''}" data-bill="annual">Annual · -33%</button>
              <button type="button" class="pro-tier-btn ${billing === 'lifetime' ? 'active' : ''}" data-bill="lifetime">Lifetime</button>
            </div>
            <div style="text-align:center;margin:10px 0 12px">
              <div class="tabular" style="font-size:28px;font-family:var(--font-heading);font-weight:var(--weight-heading)">${esc(priceLine)}</div>
              <div style="font-size:12px;color:var(--accent);font-weight:600;margin-top:2px">${billing === 'lifetime' ? 'Pay once · Keep Inkframe Pro forever' : esc(p.savingsBadge)}</div>
            </div>
            <button type="button" class="btn btn-primary" id="pro-start-trial" style="width:100%">${billing === 'lifetime' ? 'Activate Lifetime Studio' : 'Start 14-Day Free Trial'}</button>
          `}
        </div>

        <h2 style="margin:18px 0 8px;font-size:17px">Free vs Pro</h2>
        <div class="pro-compare-grid">
          <div class="pro-compare-head">Feature</div>
          <div class="pro-compare-head" style="text-align:center">Free</div>
          <div class="pro-compare-head" style="text-align:center;color:var(--accent)">Pro</div>
          ${[
            ['Library, Free Classics & Community', 'Included', 'Included'],
            ['All Indie Originals Included', 'Ch. 1 Free', 'Full Access'],
            ['Automatic Kobo KEPUB & Kindle Sync', 'Manual', 'Auto'],
            ['Streak Shields', '1', '3'],
            ['Studio Themes & Pure Black OLED', 'All 5', 'All 5 + Custom'],
            ['Priority Cloud Sync & Archive', '—', 'Included'],
          ].map(([feat, freeVal, proVal]) => `
            <div>${feat}</div>
            <div class="pro-compare-free">${freeVal}</div>
            <div class="pro-compare-pro">${proVal === 'Included' ? iconSvg('check', 15) : proVal}</div>
          `).join('')}
        </div>

        <div class="settings-row" style="margin-bottom:14px">
          <div>
            <div class="settings-row-title" style="display:inline-flex;align-items:center;gap:6px">${iconSvg('gift', 15)} Gift an Inkframe Pro Pass</div>
            <div class="settings-row-sub">Generate a shareable 30-day Pro gift code for a friend or book club.</div>
          </div>
          <button type="button" class="btn btn-secondary btn-sm" id="pro-gift-btn">Create Gift</button>
        </div>

        <h2 style="margin:16px 0 8px;font-size:17px">Creator &amp; Growth</h2>
        <div class="cards-stack">
          <a class="settings-row" href="#/referrals" style="text-decoration:none;color:inherit">
            <div><div class="settings-row-title">Invite Friends (Earn Free Pro Days)</div><div class="settings-row-sub">Your code: ${esc(snap.referralCode)} · ${snap.referredCount}/5 invited</div></div>
            <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
          </a>
          <a class="settings-row" href="#/bookstore?tab=originals" style="text-decoration:none;color:inherit">
            <div><div class="settings-row-title">Indie Originals &amp; Creator Studio</div><div class="settings-row-sub">Read indie series or publish your own (85% creator payout)</div></div>
            <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
          </a>
        </div>
      </div>
    `;

    root.querySelector('#pro-region-btn').onclick = () => {
      updateState((st) => { st.region = st.region === 'IN' ? 'US' : 'IN'; });
      paint();
    };
    root.querySelectorAll('[data-bill]').forEach((b) => {
      b.onclick = () => { billing = b.getAttribute('data-bill'); paint(); };
    });
    root.querySelector('#pro-start-trial')?.addEventListener('click', () => {
      activateProTrial(billing);
      paint();
    });
    root.querySelector('#pro-gift-btn')?.addEventListener('click', () => {
      const code = createGiftPassCode();
      navigator.clipboard?.writeText(code).catch(() => {});
      toast(`Gift pass created & copied: ${code}`);
    });
    root.querySelector('#pro-cancel-btn')?.addEventListener('click', () => {
      cancelProTrial();
      toast('Switched back to Inkframe Free.');
      paint();
    });
  }

  paint();
}

export function openIndieWorkReaderModal(work) {
  if (!work?.id) return;
  workCache.set(work.id, work);
  closeModal();
  window.location.hash = `#/original?id=${encodeURIComponent(work.id)}`;
}

export function renderIndieOriginalView(root, params) {
  const workId = params?.get('id') || '';
  let work = workCache.get(workId) || null;
  let activeChIdx = 0;

  function paint() {
    const titleEl = document.getElementById('tb-title');
    if (titleEl) titleEl.textContent = work?.title || 'Indie Original';
    if (!work) {
      root.innerHTML = '<div class="loading-shell">Loading Indie Original…</div>';
      return;
    }
    const snap = getGrowthSnapshot();
    const chapters = work.chapters || [];
    const ch = chapters[activeChIdx] || chapters[0];
    const isUnlocked = Boolean(ch?.unlocked || ch?.coinCost === 0 || snap.proActive || snap.unlockedChapters[`${work.id}:${ch?.id}`]);

    root.innerHTML = `
      <div class="detail-page">
        <div class="indie-head-bar">
          <div>
            <div style="font-size:13.5px;font-weight:700;color:var(--accent)">${esc(work.author)} · @${esc(work.handle || 'creator')}</div>
            <div style="font-size:12px;color:var(--muted)">${esc(work.genre)} · ${Number(work.reads || 0).toLocaleString()} reads</div>
          </div>
          <div style="display:flex;gap:6px;align-items:center;flex-wrap:wrap">
            <button type="button" class="btn btn-secondary btn-sm" id="ir-ereader">${iconSvg('tablet', 14)}<span>eReader</span></button>
            <button type="button" class="btn btn-secondary btn-sm" id="ir-tip">${iconSvg('heart', 14)}<span>Support Author</span></button>
          </div>
        </div>

        <div class="tabs-row" style="margin:12px 0">
          ${chapters.map((c, idx) => {
            const chOpen = Boolean(c.unlocked || c.coinCost === 0 || snap.proActive || snap.unlockedChapters[`${work.id}:${c.id}`]);
            return `<button type="button" class="tab-btn ${idx === activeChIdx ? 'active' : ''}" data-ir-ch="${idx}">
              Ch. ${c.number} ${chOpen ? '' : '· Pro'}
            </button>`;
          }).join('')}
        </div>

        ${ch ? `
          <h2 style="margin:8px 0 12px;font-family:var(--font-serif);font-size:22px">${esc(ch.title)}</h2>
          ${isUnlocked ? `
            <div class="indie-chapter-text reader-prose">${esc(ch.content || ch.teaser).replace(/\n\n/g, '</p><p>').replace(/^/, '<p>').replace(/$/, '</p>')}</div>
            <div class="indie-split-note">Included with Inkframe Pro · 85% of member payouts and 90% of direct support go to ${esc(work.author)}.</div>
          ` : `
            <div class="indie-teaser-box">
              <p class="indie-teaser-blur">${esc(ch.teaser)}</p>
              <div class="indie-lock-panel">
                <strong>Full Series Included with Inkframe Pro</strong>
                <p style="margin:4px 0 12px;font-size:13px;color:var(--muted)">
                  Chapter 1 is always free. Read every chapter of <strong>${esc(work.title)}</strong> with Inkframe Pro — 85% of payouts support ${esc(work.author)}.
                </p>
                <div style="display:flex;flex-wrap:wrap;gap:8px;justify-content:center">
                  <button type="button" class="btn btn-primary btn-sm" id="ir-unlock-btn">Unlock Preview</button>
                  <a class="btn btn-secondary btn-sm" href="#/pro">Explore Inkframe Pro</a>
                </div>
              </div>
            </div>
          `}
        ` : ''}
      </div>
    `;

    root.querySelectorAll('[data-ir-ch]').forEach((b) => {
      b.onclick = () => { activeChIdx = Number(b.getAttribute('data-ir-ch')); paint(); };
    });

    root.querySelector('#ir-unlock-btn')?.addEventListener('click', async (e) => {
      const btn = e.currentTarget;
      btn.disabled = true;
      try {
        const res = await unlockCreatorChapter({ workId: work.id, chapterId: ch.id });
        markChapterUnlockedLocal(work.id, ch.id);
        if (res.work) { work = res.work; workCache.set(work.id, work); }
        recordRewardEvent('indie_unlock', { xpOverride: 25, silent: true });
        toast(`Unlocked Ch. ${ch.number} of ${work.title}.`);
        paint();
      } catch (err) {
        toast(err?.message || 'Could not unlock chapter.');
        btn.disabled = false;
      }
    });

    root.querySelector('#ir-ereader')?.addEventListener('click', async (e) => {
      const btn = e.currentTarget;
      btn.disabled = true;
      btn.textContent = 'Packaging…';
      try {
        await queueCreatorWorkToEreaders(work.id);
        toast(`Packaged “${work.title}” as EPUB3 for Kobo Clara BW & all eReaders!`);
        if (btn.isConnected) btn.textContent = '✓ On eReader';
      } catch (err) {
        toast(err?.message || 'Could not send to eReader.');
        if (btn.isConnected) { btn.disabled = false; btn.textContent = '📲 eReader'; }
      }
    });

    root.querySelector('#ir-tip').onclick = () => {
      const profile = getState().profile || {};
      const isIN = getGrowthSnapshot().region === 'IN';
      openModal({
        title: `Support ${work.author}`,
        bodyHtml: `
          <p style="margin:0 0 12px;font-size:13px;color:var(--muted)">Direct creator patronage: <strong>90% goes straight to ${esc(work.author)}</strong> with zero virtual tokens.</p>
          <form class="cm-form" id="tip-form" style="margin:0">
            <label>Support Amount (preview checkout)
              <select name="coins">
                <option value="5">${isIN ? '₹49 — Coffee Patron' : '$2 — Coffee Patron'}</option>
                <option value="10" selected>${isIN ? '₹99 — Reader Patron' : '$5 — Reader Patron'}</option>
                <option value="25">${isIN ? '₹249 — Founding Patron' : '$10 — Founding Patron'}</option>
              </select>
            </label>
            <label>Note to Author (optional)<input name="message" maxlength="160" placeholder="Loved the opening chapter!" /></label>
            <div style="display:flex;justify-content:flex-end;gap:8px">
              <button type="button" class="btn btn-secondary btn-sm" id="tip-cancel">Cancel</button>
              <button type="submit" class="btn btn-primary btn-sm" id="tip-send">Send Support</button>
            </div>
          </form>
        `,
        onMount(tSlot, closeTip) {
          tSlot.querySelector('#tip-cancel').onclick = closeTip;
          tSlot.querySelector('#tip-form').onsubmit = async (ev) => {
            ev.preventDefault();
            const sendBtn = tSlot.querySelector('#tip-send');
            const amt = Number(ev.target.elements.coins.value) || 10;
            const msg = ev.target.elements.message.value.trim();
            sendBtn.disabled = true;
            try {
              const res = await tipCreatorWork({ workId: work.id, coins: amt, sender: profile.name || 'Alex Reader', message: msg });
              work.tipsCoins = res.totalTips;
              work.creatorEarnedCoins = res.creatorEarnedCoins;
              recordRewardEvent('creator_tip', { xpOverride: 30 });
              toast(`Thank you for supporting ${work.author}. (Preview checkout)`);
              closeTip();
              paint();
            } catch (err) {
              toast(err?.message || 'Could not send support.');
              sendBtn.disabled = false;
            }
          };
        },
      });
    };
  }

  const mountHash = window.location.hash;
  paint();
  fetchCreatorCatalog()
    .then((data) => {
      if (!root.isConnected || window.location.hash !== mountHash) return;
      const found = (data.works || []).find((w) => w.id === workId);
      if (found) {
        work = found;
        workCache.set(found.id, found);
        paint();
      } else if (!work) {
        root.innerHTML = '<div class="loading-shell">Indie Original not found.</div>';
      }
    })
    .catch(() => { if (!work && root.isConnected && window.location.hash === mountHash) root.innerHTML = '<div class="loading-shell">Could not load Indie Original.</div>'; });
}

export function openCreatorStudioModal() {
  closeModal();
  window.location.hash = '#/creator-studio';
}

export function renderCreatorStudioView(root) {
  const profile = getState().profile || {};
  let catalog = null;

  function paint() {
    const works = catalog?.works || [];
    const myWorks = works.filter((w) => w.publishedByMe);
    const totalCreatorCoins = works.reduce((acc, w) => acc + (Number(w.creatorEarnedCoins) || 0), 0);

    root.innerHTML = `
      <div class="detail-page">
        <div class="pro-hero-card" style="margin-bottom:14px">
          <div class="pro-eyebrow">CREATOR-FIRST PUBLISHING · 85% PAYOUT</div>
          <p style="margin:6px 0 8px;font-size:13.5px;color:var(--muted)">
            Publish serialized books, indie comics, or audio scripts directly inside Inkframe. Keep <strong>85% of Pro reader payouts</strong> and <strong>90% of direct patronage</strong>.
          </p>
          <div class="pro-perks-mini">
            <span>${works.length} Live Originals</span>
            <span>${myWorks.length} Published by You</span>
            <span>Auto Kobo KEPUB Ready</span>
          </div>
        </div>

        <form class="cm-form" id="cs-pub-form" style="margin:0">
          <label>Series Title<input name="title" maxlength="90" required placeholder="e.g. Echoes of the Orbital Library" /></label>
          <div style="display:grid;grid-template-columns:1fr 1fr;gap:8px">
            <label>Format
              <select name="format">
                <option value="book">Serialized Book</option>
                <option value="comic">Indie Comic Script</option>
                <option value="audiobook">Audio Drama / Serial</option>
              </select>
            </label>
            <label>Genre<input name="genre" maxlength="40" value="Sci-Fi" /></label>
          </div>
          <label>Short Synopsis<input name="synopsis" maxlength="200" placeholder="One-sentence hook for readers…" /></label>
          <label>Chapter 1 Title (Free Preview)<input name="ch1Title" maxlength="80" value="Chapter 1: First Light" required /></label>
          <label>Chapter 1 Content (Free Preview · min 20 chars)<textarea name="ch1Content" rows="4" required placeholder="Write the opening scene readers can read free…"></textarea></label>
          <div style="display:grid;grid-template-columns:2fr 1fr;gap:8px">
            <label>Chapter 2 Title (Inkframe Pro)<input name="ch2Title" maxlength="80" value="Chapter 2: Into the Vault" /></label>
            <label>Access
              <select name="ch2Coins">
                <option value="10" selected>Pro Members</option>
                <option value="0">Free for All</option>
              </select>
            </label>
          </div>
          <label>Chapter 2 Content (optional)<textarea name="ch2Content" rows="4" placeholder="Write chapter 2 (included for Inkframe Pro members)…"></textarea></label>
          <div style="display:flex;justify-content:flex-end;gap:8px;margin-top:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="cs-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="cs-submit">🚀 Publish Original (+60 XP)</button>
          </div>
        </form>
      </div>
    `;

    root.querySelector('#cs-cancel').onclick = () => goBack('#/bookstore?tab=originals');
    root.querySelector('#cs-pub-form').onsubmit = async (e) => {
      e.preventDefault();
      const btn = root.querySelector('#cs-submit');
      btn.disabled = true;
      const fd = new FormData(e.target);
      try {
        const res = await publishCreatorWork({
          title: fd.get('title'),
          author: profile.name || 'Alex Reader',
          handle: profile.handle || 'alex_reader',
          format: fd.get('format'),
          genre: fd.get('genre'),
          synopsis: fd.get('synopsis'),
          ch1Title: fd.get('ch1Title'),
          ch1Content: fd.get('ch1Content'),
          ch2Title: fd.get('ch2Title'),
          ch2Content: fd.get('ch2Content'),
          ch2Coins: fd.get('ch2Coins'),
        });
        recordRewardEvent('creator_publish', { xpOverride: 60 });
        toast(`Published “${res.work?.title || 'Indie Original'}” live!`);
        window.location.hash = '#/bookstore?tab=originals';
      } catch (err) {
        toast(err?.message || 'Could not publish work.');
        btn.disabled = false;
      }
    };
  }

  const mountHash = window.location.hash;
  root.innerHTML = '<div class="loading-shell">Loading Creator Studio…</div>';
  fetchCreatorCatalog()
    .then((d) => { if (!root.isConnected || window.location.hash !== mountHash) return; catalog = d; paint(); })
    .catch(() => { if (root.isConnected && window.location.hash === mountHash) paint(); });
}
