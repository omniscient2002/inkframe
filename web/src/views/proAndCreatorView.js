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
} from '../services/api.js?v=26';
import { queueCreatorWorkToEreaders } from '../services/ereaderSync.js?v=26';
import {
  applyReferralRewardsLocal,
  cancelSubscriptionRenewal,
  createGiftPassCode,
  getGrowthSnapshot,
  markChapterUnlockedLocal,
  refreshBillingStatus,
  resumeSubscriptionRenewal,
  saveOnboardingPlan,
  startSubscriptionCheckout,
  verifyStudentDiscountEmail,
} from '../services/growthEngine.js?v=26';
import { goBack } from '../services/navigation.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { getState, updateState } from '../state.js?v=26';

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
  const handle = profile.handle || 'reader';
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
        const res = await claimReferralCode({ code: inputCode, friendName: profile.name || 'Reader', handle });
        serverData = res;
        applyReferralRewardsLocal({
          code: inputCode,
          bonusXp: res.bonusXp || 200,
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
  let billing = 'annual'; // 'monthly' | 'annual' (NO lifetime offer)
  let serverBilling = null;
  let busy = false;

  async function syncBilling() {
    try {
      serverBilling = await refreshBillingStatus();
    } catch { /* fallback to snapshot */ }
    if (root.isConnected) paint();
  }

  function openReceiptModal(inv) {
    openModal({
      title: `Receipt · ${inv.id}`,
      bodyHtml: `
        <div class="sec-card" style="margin:0">
          <div class="sec-meta-row"><strong>Plan</strong><span>${esc(inv.description)}</span></div>
          <div class="sec-meta-row"><strong>Amount</strong><span class="tabular"><strong>${esc(inv.amountLabel)}</strong></span></div>
          <div class="sec-meta-row"><strong>Status</strong><span class="sec-badge ok">${esc(inv.status)}</span></div>
          <div class="sec-meta-row"><strong>Payment Rail</strong><span>${esc(inv.rail)}</span></div>
          <div class="sec-meta-row"><strong>Issued</strong><span class="tabular">${esc(inv.issuedAt)}</span></div>
        </div>
      `,
    });
  }

  function openStudentModal() {
    openModal({
      title: '50% Student & Educator Discount',
      bodyHtml: `
        <p class="sec-sub" style="margin:0 0 10px">Verify an academic email (<code>.edu</code>, <code>.ac.in</code>, <code>.edu.in</code>, <code>.ac.uk</code>, <code>.edu.au</code>) to unlock 50% off annual Inkframe Plus &amp; Atelier plans.</p>
        <form class="cm-form" id="stu-form">
          <label>Academic Email<input class="input" name="email" type="email" required placeholder="you@university.edu" /></label>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="stu-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm">Verify &amp; Apply 50% Off</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#stu-cancel').onclick = close;
        slot.querySelector('#stu-form').onsubmit = async (e) => {
          e.preventDefault();
          try {
            serverBilling = await verifyStudentDiscountEmail(e.target.elements.email.value.trim());
            toast('Student discount verified! 50% off applied to annual plans.');
            close();
            paint();
          } catch (err) { toast(err.message || 'Could not verify academic email.'); }
        };
      },
    });
  }

  function paint() {
    const snap = getGrowthSnapshot();
    const m = serverBilling?.membership || snap.membership;
    const ent = serverBilling?.entitlements || snap.entitlements;
    const plans = serverBilling?.plans || [];
    const invoices = serverBilling?.invoices || [];
    const student = Boolean(serverBilling?.studentVerified || m.studentVerified);
    const region = m.region || snap.region;
    const p = snap.pricing;
    const rails = serverBilling?.rails || { mode: 'sandbox' };
    const activePlan = m.plan || 'free';
    const syncUsed = Number(ent.monthlySyncUsed) || 0;
    const syncLimit = Number(ent.monthlySyncLimit);
    const syncPct = syncLimit > 0 ? Math.min(100, Math.round((syncUsed / syncLimit) * 100)) : 12;
    const storageGb = ent.storageLimitMb >= 1024 ? `${Math.round(ent.storageLimitMb / 1024)} GB` : `${ent.storageLimitMb} MB`;

    const cardSpecs = [
      {
        id: 'free', name: 'Free Reader', tagline: 'Offline reading & community forever.',
        price: region === 'IN' ? '₹0' : '$0', sub: 'Forever free',
        feats: ['Unlimited local EPUB, PDF, CBZ & audio', '3 wireless Kobo/Kindle syncs / month', '100 MB cloud shelf · 15 RSS feeds', '1 Streak Shield & Community clubs'],
      },
      {
        id: 'plus', name: 'Inkframe Plus', tagline: 'Unlimited wireless sync & cloud shelf.', recommended: true,
        price: billing === 'annual' ? (student ? p.plus.studentAnnual : p.plus.annual) : p.plus.monthly,
        sub: billing === 'annual' ? (student ? '50% Student verified' : `${p.plus.annualMonthlyEquiv} · Rate locked`) : 'Billed monthly · Cancel anytime',
        feats: ['Unlimited Kobo KEPUB & Kindle Auto-Sync', '1-tap PDF/CBZ → KEPUB conversion', '10 GB encrypted cloud shelf', 'Unlimited RSS, Flashcards & Obsidian export', 'All 5 Studio Themes + OLED + Full Originals'],
      },
      {
        id: 'atelier', name: 'Inkframe Atelier', tagline: '100 GB vault, Neural Audio & Inkwell AI.',
        price: billing === 'annual' ? (student ? p.atelier.studentAnnual : p.atelier.annual) : p.atelier.monthly,
        sub: billing === 'annual' ? (student ? '50% Student verified' : `${p.atelier.annualMonthlyEquiv} · Rate locked`) : 'Billed monthly · Cancel anytime',
        feats: ['Everything in Inkframe Plus', '100 GB media vault (manga & PDFs)', 'Neural Read-Aloud Studio', 'Inkwell AI Companion & PDF-to-flashcards', 'Atelier Patron Crest & priority voting'],
      },
    ];

    root.innerHTML = `
      <div class="pro-screen">
        <div class="pro-hero-card">
          <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap">
            <span class="pro-eyebrow" style="display:inline-flex;align-items:center;gap:5px">${iconSvg('crown', 13)} MEMBERSHIP &amp; BILLING</span>
            <div style="display:flex;gap:6px;flex-wrap:wrap">
              <button type="button" class="btn btn-secondary btn-sm" id="pro-region-btn">${region === 'IN' ? 'India (₹)' : 'Global ($)'}</button>
              <span class="sec-badge ${rails.mode === 'live' ? 'ok' : ''}">${rails.mode === 'live' ? 'Live Billing' : 'Sandbox Mode'}</span>
            </div>
          </div>
          <h1 style="margin:8px 0 4px;font-size:24px;font-family:var(--font-heading)">${activePlan === 'atelier' ? 'Inkframe Atelier' : activePlan === 'plus' ? 'Inkframe Plus' : 'Free Reader'}</h1>
          <div class="sec-sub" style="margin-bottom:12px">
            ${activePlan === 'free'
              ? 'Upgrade to recurring Monthly or Annual billing for unlimited wireless Kobo/Kindle sync and cloud storage.'
              : m.cancelAtPeriodEnd
                ? `Canceling at period end · Access through ${esc(m.renewsAt || 'end of cycle')} (${m.daysLeft}d left)`
                : `${m.status === 'trialing' ? '14-Day Free Trial' : 'Active'} · ${esc(m.cycle)} · Renews ${esc(m.renewsAt || '')}`}
          </div>
          <div class="entitlement-grid">
            <div class="entitlement-tile">
              <div class="ent-label">Wireless eReader Syncs</div>
              <div class="ent-val tabular">${syncLimit < 0 ? 'Unlimited' : `${syncUsed} / ${syncLimit} mo`}</div>
              <div class="ent-bar"><span style="width:${syncLimit < 0 ? 100 : syncPct}%"></span></div>
            </div>
            <div class="entitlement-tile">
              <div class="ent-label">Cloud Shelf Storage</div>
              <div class="ent-val tabular">${storageGb}</div>
              <div class="ent-bar"><span style="width:${activePlan === 'atelier' ? 100 : activePlan === 'plus' ? 45 : 15}%"></span></div>
            </div>
            <div class="entitlement-tile">
              <div class="ent-label">Streak Shields</div>
              <div class="ent-val tabular">${ent.streakShieldLimit} Included</div>
              <div class="ent-bar"><span style="width:${activePlan === 'free' ? 33 : 100}%"></span></div>
            </div>
          </div>
          ${activePlan !== 'free' ? `
            <div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:12px">
              ${m.cancelAtPeriodEnd
                ? `<button type="button" class="btn btn-primary btn-sm" id="pro-resume-btn" ${busy ? 'disabled' : ''}>Resume Renewal</button>`
                : `<button type="button" class="btn btn-secondary btn-sm" id="pro-cancel-btn" ${busy ? 'disabled' : ''}>Cancel Renewal</button>`}
              <a class="btn btn-secondary btn-sm" href="#/security">Account Security</a>
            </div>
          ` : ''}
        </div>

        <div class="pro-controls-row">
          <div class="pro-tier-track" role="tablist" aria-label="Billing cycle" style="grid-template-columns:1fr 1fr;margin:0;flex:1">
            <button type="button" class="pro-tier-btn ${billing === 'monthly' ? 'active' : ''}" data-bill="monthly">Monthly</button>
            <button type="button" class="pro-tier-btn ${billing === 'annual' ? 'active' : ''}" data-bill="annual">Annual · Save 32%</button>
          </div>
          <button type="button" class="btn btn-secondary btn-sm" id="pro-student-btn">${student ? '✓ Student 50%' : 'Student 50% Off'}</button>
        </div>

        <div class="tier-grid-3">
          ${cardSpecs.map((spec) => {
            const isCurrent = activePlan === spec.id && (spec.id === 'free' || m.cycle === billing);
            const btnLabel = isCurrent
              ? 'Current Plan'
              : spec.id === 'free'
                ? 'Switch to Free'
                : (activePlan === 'free' && !m.trialUsed ? `Start 14-Day Trial` : `Choose ${spec.name.replace('Inkframe ', '')}`);
            return `
              <article class="tier-card ${spec.recommended ? 'recommended' : ''} ${activePlan === spec.id ? 'current' : ''}">
                <div class="tier-head">
                  <strong>${esc(spec.name)}</strong>
                  ${spec.recommended ? '<span class="sec-badge ok">Most Popular</span>' : ''}
                </div>
                <div class="tier-tagline">${esc(spec.tagline)}</div>
                <div class="tier-price tabular">${esc(spec.price)}</div>
                <div class="tier-price-sub">${esc(spec.sub)}</div>
                <ul class="tier-feats">${spec.feats.map((f) => `<li>${iconSvg('check', 13)}<span>${esc(f)}</span></li>`).join('')}</ul>
                <button type="button" class="btn ${spec.recommended && !isCurrent ? 'btn-primary' : 'btn-secondary'} btn-sm" data-choose-plan="${spec.id}" ${isCurrent || busy ? 'disabled' : ''}>${esc(btnLabel)}</button>
              </article>
            `;
          }).join('')}
        </div>

        <p class="sec-sub" style="text-align:center;margin:8px 0 18px">
          Recurring billing only (cancel anytime). ${region === 'IN' ? 'India checkout via Razorpay UPI Autopay' : 'Global checkout via Paddle / Polar MoR'} · Price-lock guarantee.
        </p>

        <h2 style="margin:12px 0 8px;font-size:17px">Billing &amp; Invoice History</h2>
        <div class="cards-stack" style="margin-bottom:14px">
          ${invoices.length ? invoices.map((inv, idx) => `
            <div class="invoice-row">
              <div>
                <div class="settings-row-title">${esc(inv.description)}</div>
                <div class="settings-row-sub tabular">${esc(inv.id)} · ${esc(inv.issuedAt)} · ${esc(inv.status)}</div>
              </div>
              <div style="display:flex;align-items:center;gap:8px">
                <strong class="tabular">${esc(inv.amountLabel)}</strong>
                <button type="button" class="btn btn-secondary btn-sm" data-inv-idx="${idx}">Receipt</button>
              </div>
            </div>
          `).join('') : '<div class="settings-row"><div class="settings-row-sub">No invoices yet.</div></div>'}
        </div>

        <div class="settings-row" style="margin-bottom:14px">
          <div>
            <div class="settings-row-title" style="display:inline-flex;align-items:center;gap:6px">${iconSvg('gift', 15)} Gift a 30-Day Plus Pass</div>
            <div class="settings-row-sub">Generate a shareable gift code for a friend or book club.</div>
          </div>
          <button type="button" class="btn btn-secondary btn-sm" id="pro-gift-btn">Create Gift</button>
        </div>

        <div class="cards-stack">
          <a class="settings-row" href="#/referrals" style="text-decoration:none;color:inherit">
            <div><div class="settings-row-title">Invite Friends (Earn Free Plus Days)</div><div class="settings-row-sub">Your code: ${esc(snap.referralCode)} · ${snap.referredCount}/5 invited</div></div>
            <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
          </a>
          <a class="settings-row" href="#/bookstore?tab=originals" style="text-decoration:none;color:inherit">
            <div><div class="settings-row-title">Indie Originals &amp; Creator Studio</div><div class="settings-row-sub">85% member payout · 90% direct patronage</div></div>
            <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
          </a>
        </div>
      </div>
    `;

    root.querySelector('#pro-region-btn').onclick = () => {
      updateState((st) => { st.region = st.region === 'IN' ? 'US' : 'IN'; });
      paint();
    };
    root.querySelector('#pro-student-btn').onclick = openStudentModal;
    root.querySelectorAll('[data-bill]').forEach((b) => {
      b.onclick = () => { billing = b.getAttribute('data-bill'); paint(); };
    });
    root.querySelectorAll('[data-choose-plan]').forEach((btn) => {
      btn.onclick = async () => {
        const plan = btn.dataset.choosePlan;
        busy = true; paint();
        try {
          const wantTrial = plan !== 'free' && activePlan === 'free' && !m.trialUsed;
          serverBilling = await startSubscriptionCheckout({ plan, cycle: plan === 'free' ? 'none' : billing, region, trial: wantTrial });
        } catch (err) {
          toast(err.message || 'Could not update membership.');
        } finally {
          busy = false;
          if (root.isConnected) paint();
        }
      };
    });
    root.querySelector('#pro-cancel-btn')?.addEventListener('click', async () => {
      busy = true; paint();
      try { serverBilling = await cancelSubscriptionRenewal(); toast('Renewal canceled. Access stays active until period end.'); }
      catch (err) { toast(err.message || 'Could not cancel.'); }
      finally { busy = false; if (root.isConnected) paint(); }
    });
    root.querySelector('#pro-resume-btn')?.addEventListener('click', async () => {
      busy = true; paint();
      try { serverBilling = await resumeSubscriptionRenewal(); toast('Subscription renewal resumed.'); }
      catch (err) { toast(err.message || 'Could not resume.'); }
      finally { busy = false; if (root.isConnected) paint(); }
    });
    root.querySelectorAll('[data-inv-idx]').forEach((btn) => {
      btn.onclick = () => openReceiptModal(invoices[Number(btn.dataset.invIdx)]);
    });
    root.querySelector('#pro-gift-btn')?.addEventListener('click', () => {
      const code = createGiftPassCode();
      navigator.clipboard?.writeText(code).catch(() => {});
      toast(`Gift pass created & copied: ${code}`);
    });
  }

  paint();
  syncBilling();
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
              <select name="amount">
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
            const amt = Number(ev.target.elements.amount.value) || 10;
            const msg = ev.target.elements.message.value.trim();
            sendBtn.disabled = true;
            try {
              const res = await tipCreatorWork({ workId: work.id, amount: amt, sender: profile.name || 'Reader', message: msg });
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
          author: profile.name || 'Reader',
          handle: profile.handle || 'reader',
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
