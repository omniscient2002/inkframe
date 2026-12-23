// Inkframe Membership & Growth Engine — server-backed recurring plans only.
// Zero virtual coins, zero wallets, zero lifetime offers.
// Tiers: Free Reader | Inkframe Plus (Monthly/Annual) | Inkframe Atelier (Monthly/Annual)
import { getState, setAppearance, updateState } from '../state.js?v=26';
import { billingRequest } from './api.js?v=26';
import { recordRewardEvent, showRewardToast } from './rewardsEngine.js';

export const PRO_PLANS = {
  IN: {
    currency: 'INR',
    symbol: '₹',
    plus: { monthly: '₹149/mo', annual: '₹1,199/yr', annualMonthlyEquiv: '₹99/mo', studentAnnual: '₹599/yr' },
    atelier: { monthly: '₹299/mo', annual: '₹2,499/yr', annualMonthlyEquiv: '₹208/mo', studentAnnual: '₹1,249/yr' },
    savingsBadge: 'Save 32% on Annual · Rate locked',
  },
  US: {
    currency: 'USD',
    symbol: '$',
    plus: { monthly: '$5.99/mo', annual: '$49.00/yr', annualMonthlyEquiv: '$4.08/mo', studentAnnual: '$24.50/yr' },
    atelier: { monthly: '$11.99/mo', annual: '$99.00/yr', annualMonthlyEquiv: '$8.25/mo', studentAnnual: '$49.50/yr' },
    savingsBadge: 'Save 32% on Annual · Rate locked',
  },
};

export const REFERRAL_MILESTONES = [
  { target: 1, title: 'Reader Ambassador', reward: '+7 Days Inkframe Plus & +1 Streak Shield' },
  { target: 3, title: 'Patron Circle', reward: '+14 Days Inkframe Plus & Priority Sync' },
  { target: 5, title: 'Founding Luminary', reward: '30-Day Inkframe Plus Pass' },
];

export function createGiftPassCode() {
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  let tail = '';
  for (let i = 0; i < 6; i++) tail += chars[Math.floor(Math.random() * chars.length)];
  return `GIFT-INK-${tail}`;
}

export function ensureGrowth(state) {
  const g = (state.growth ??= {});
  g.onboarding ??= { completed: false, formats: [], goalMinutes: 15, vibe: '' };
  g.referrals ??= { referredCount: 0, claimedCodes: [] };
  g.unlockedChapters ??= {};
  delete g.coins;
  delete g.coinHistory;
  return g;
}

export function deriveReferralCode(handle) {
  const raw = String(handle || getState().profile?.handle || getState().profile?.name || 'INK')
    .replace(/[^A-Za-z0-9]/g, '')
    .toUpperCase();
  const base = (raw.length >= 3 ? raw.slice(0, 6) : (raw + 'INK').slice(0, 3));
  return `REF-${base}26`;
}

export function getGrowthSnapshot() {
  const s = getState();
  const g = ensureGrowth(s);
  const region = (s.region || 'US').toUpperCase() === 'IN' ? 'IN' : 'US';
  const pricing = PRO_PLANS[region];
  const m = s.membership || { plan: 'free', cycle: 'none', status: 'active', active: false, daysLeft: 0 };
  const ent = s.entitlements || {
    unlimitedSync: false,
    monthlySyncUsed: 0,
    monthlySyncLimit: 3,
    storageLimitMb: 100,
    feedLimit: 15,
    streakShieldLimit: 1,
    allThemes: false,
    indieOriginalsFull: false,
    watermarkFreeQuotes: false,
    neuralAudio: false,
    patronCrest: false,
  };
  const planId = m.plan || 'free';
  const proActive = planId === 'plus' || planId === 'atelier';
  const referredCount = Number(g.referrals.referredCount) || 0;
  return {
    region,
    pricing,
    proActive,
    proPlan: planId,
    proDaysLeft: Number(m.daysLeft) || 0,
    membership: m,
    entitlements: ent,
    onboarding: g.onboarding,
    referralCode: deriveReferralCode(s.profile?.handle || s.profile?.name),
    referredCount,
    claimedCodes: g.referrals.claimedCodes || [],
    milestones: REFERRAL_MILESTONES.map((ms) => ({ ...ms, reached: referredCount >= ms.target })),
    unlockedChapters: g.unlockedChapters || {},
  };
}

export function applyBillingSnapshot(data) {
  if (!data) return null;
  updateState((s) => {
    if (data.membership) s.membership = data.membership;
    if (data.entitlements) s.entitlements = data.entitlements;
    if (data.membership?.region) s.region = data.membership.region;
    if (s.rewards && data.entitlements?.streakShieldLimit) {
      s.rewards.streakShields = Math.max(s.rewards.streakShields || 1, data.entitlements.streakShieldLimit);
    }
  });
  return data;
}

export async function refreshBillingStatus() {
  const data = await billingRequest('status');
  return applyBillingSnapshot(data);
}

export async function startSubscriptionCheckout({ plan, cycle, region, trial = false }) {
  const data = await billingRequest('checkout', {
    form: { plan, cycle, region, trial: trial ? '1' : '0' },
  });
  applyBillingSnapshot(data);
  const label = plan === 'atelier' ? 'Inkframe Atelier' : plan === 'plus' ? 'Inkframe Plus' : 'Free Reader';
  showRewardToast({
    badge: plan === 'atelier' ? 'Atelier' : 'Plus',
    title: data.membership?.status === 'trialing' ? `${label} 14-Day Trial Active` : `${label} Active`,
    detail: plan === 'free' ? 'Switched to Free Reader.' : 'Unlimited wireless Kobo/Kindle sync & cloud shelf unlocked.',
    celebration: plan !== 'free',
  });
  return data;
}

export async function cancelSubscriptionRenewal() {
  const data = await billingRequest('cancel', { form: {} });
  return applyBillingSnapshot(data);
}

export async function resumeSubscriptionRenewal() {
  const data = await billingRequest('resume', { form: {} });
  return applyBillingSnapshot(data);
}

export async function verifyStudentDiscountEmail(email) {
  const data = await billingRequest('student-verify', { form: { email } });
  return applyBillingSnapshot(data);
}

export function markChapterUnlockedLocal(workId, chapterId) {
  updateState((s) => {
    const g = ensureGrowth(s);
    g.unlockedChapters[`${workId}:${chapterId}`] = Date.now();
  });
}

export function saveOnboardingPlan({ formats = [], goalMinutes = 15, vibe = '' }) {
  const firstTime = !getState().growth?.onboarding?.completed;
  const cleanGoal = [5, 15, 30, 60].includes(Number(goalMinutes)) ? Number(goalMinutes) : 15;
  updateState((s) => {
    const g = ensureGrowth(s);
    g.onboarding = { completed: true, formats: [...formats], goalMinutes: cleanGoal, vibe };
    s.activity.dailyGoalMinutes = cleanGoal;
  });
  if (vibe && ['MONOCHROME', 'PAPER_ORCHARD', 'BOTANICAL_SAGE', 'KYOTO_KINTSUGI', 'MIDNIGHT_INDIGO'].includes(vibe)) {
    setAppearance({ colorPreset: vibe, themeMode: 'system', customAccent: '', customHeading: '', ...(vibe === 'KYOTO_KINTSUGI' || vibe === 'MIDNIGHT_INDIGO' ? { oledBlack: false } : {}) });
  }
  if (firstTime) {
    recordRewardEvent('onboarding_plan', { xpOverride: 50, silent: true });
    showRewardToast({
      badge: 'Plan',
      title: 'Reading Plan Ready',
      detail: `Daily goal set to ${cleanGoal} min with your curated shelves.`,
      xp: 50,
      celebration: true,
    });
  }
  return { firstTime, snapshot: getGrowthSnapshot() };
}

export function applyReferralRewardsLocal({ code, bonusXp = 200, bonusShields = 1, referredCount = 1 }) {
  updateState((s) => {
    const g = ensureGrowth(s);
    if (code && !g.referrals.claimedCodes.includes(code)) g.referrals.claimedCodes.push(code);
    g.referrals.referredCount = Math.max(g.referrals.referredCount || 0, Number(referredCount) || 1);
    if (s.rewards && bonusShields > 0) {
      s.rewards.streakShields = Math.min(5, (s.rewards.streakShields || 1) + bonusShields);
    }
  });
  if (bonusXp > 0) recordRewardEvent('referral_claim', { xpOverride: bonusXp, silent: true });
  showRewardToast({
    badge: 'Plus',
    title: 'Referral Reward Unlocked',
    detail: `+7 Days Inkframe Plus & +${bonusShields} Streak Shield added.`,
    xp: bonusXp,
    celebration: true,
  });
}
