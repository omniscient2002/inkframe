// Inkframe Growth, Monetization, Coin Wallet, Pro Membership & Onboarding Engine.
// Transparent, zero-dark-pattern founder economics:
// - Welcome Coins + Earn Free Coins via Daily Sweep Chests & Referrals
// - 80% Creator / 20% Platform Indie Originals split (90% on Creator Tips)
// - Web-Direct Inkframe Pro pricing (India ₹99/mo · ₹799/yr | Global $4.99/mo · $39.99/yr)
import { getState, setAppearance, updateState } from '../state.js?v=3';
import { recordRewardEvent, showRewardToast } from './rewardsEngine.js';

export const PRO_PLANS = {
  IN: {
    currency: '₹',
    monthly: '₹99/mo',
    annual: '₹799/yr',
    annualMonthlyEquiv: '₹66/mo',
    lifetime: '₹1,999 once',
    savingsBadge: 'Save 33% on Annual · Direct web checkout',
    coinPacks: [
      { id: 'pack-50', coins: 50, bonus: 0, price: '₹19', label: 'Starter Pouch', note: 'Unlock 5 indie chapters' },
      { id: 'pack-150', coins: 150, bonus: 20, price: '₹49', label: 'Reader Bundle', note: 'Best value · +20 bonus coins', popular: true },
      { id: 'pack-350', coins: 350, bonus: 60, price: '₹99', label: 'Patron Chest', note: 'Support indie creators · +60 bonus' },
    ],
  },
  US: {
    currency: '$',
    monthly: '$4.99/mo',
    annual: '$39.99/yr',
    annualMonthlyEquiv: '$3.33/mo',
    lifetime: '$89.99 once',
    savingsBadge: 'Save 33% on Annual · Direct web checkout',
    coinPacks: [
      { id: 'pack-50', coins: 50, bonus: 0, price: '$0.99', label: 'Starter Pouch', note: 'Unlock 5 indie chapters' },
      { id: 'pack-150', coins: 150, bonus: 20, price: '$2.49', label: 'Reader Bundle', note: 'Best value · +20 bonus coins', popular: true },
      { id: 'pack-350', coins: 350, bonus: 60, price: '$4.99', label: 'Patron Chest', note: 'Support indie creators · +60 bonus' },
    ],
  },
};

export function createGiftPassCode() {
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  let tail = '';
  for (let i = 0; i < 6; i++) tail += chars[Math.floor(Math.random() * chars.length)];
  return `GIFT-INK-${tail}`;
}

export const REFERRAL_MILESTONES = [
  { target: 1, title: 'Community Ambassador', reward: 'Ambassador Badge + 200 XP + 1 Streak Shield' },
  { target: 3, title: 'Patron Circle', reward: '+50 Inkframe Coins & Pro Theme Preview' },
  { target: 5, title: 'Founding Luminary', reward: '30-Day Inkframe Pro Pass (Free)' },
];

export function ensureGrowth(state) {
  const g = (state.growth ??= {});
  if (typeof g.coins !== 'number' || Number.isNaN(g.coins)) g.coins = 50; // Welcome Coins
  if (!Array.isArray(g.coinHistory)) {
    g.coinHistory = [{ delta: 50, reason: 'Welcome Reader Bonus', at: new Date().toLocaleDateString() }];
  }
  g.pro ??= { active: false, plan: 'free', trialStartedAt: 0, expiresAt: 0, bonusClaimed: false };
  g.onboarding ??= { completed: false, formats: [], goalMinutes: 15, vibe: '' };
  g.referrals ??= { referredCount: 0, claimedCodes: [] };
  g.unlockedChapters ??= {};
  return g;
}

export function deriveReferralCode(handle) {
  const raw = String(handle || getState().profile?.handle || getState().profile?.name || 'ALEX')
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
  const now = Date.now();
  const proActive = Boolean(g.pro.active && (!g.pro.expiresAt || g.pro.expiresAt > now));
  const proDaysLeft = proActive && g.pro.expiresAt
    ? Math.max(1, Math.ceil((g.pro.expiresAt - now) / 86_400_000))
    : 0;
  const referredCount = Number(g.referrals.referredCount) || 0;
  return {
    region,
    pricing,
    coins: Math.max(0, Math.floor(g.coins)),
    coinHistory: g.coinHistory.slice(0, 20),
    proActive,
    proPlan: g.pro.plan || 'free',
    proDaysLeft,
    onboarding: g.onboarding,
    referralCode: deriveReferralCode(s.profile?.handle || s.profile?.name),
    referredCount,
    claimedCodes: g.referrals.claimedCodes || [],
    milestones: REFERRAL_MILESTONES.map((m) => ({ ...m, reached: referredCount >= m.target })),
    unlockedChapters: g.unlockedChapters || {},
  };
}

export function addCoins(delta, reason = 'Reward') {
  const amt = Math.max(1, Math.floor(Number(delta) || 0));
  updateState((s) => {
    const g = ensureGrowth(s);
    g.coins += amt;
    g.coinHistory.unshift({ delta: amt, reason, at: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) });
    if (g.coinHistory.length > 30) g.coinHistory.length = 30;
  });
  return getGrowthSnapshot().coins;
}

export function spendCoins(amount, reason = 'Chapter unlock') {
  const cost = Math.max(0, Math.floor(Number(amount) || 0));
  if (cost === 0) return { ok: true, balance: getGrowthSnapshot().coins };
  let ok = false;
  let balance = 0;
  updateState((s) => {
    const g = ensureGrowth(s);
    if (g.coins >= cost) {
      g.coins -= cost;
      g.coinHistory.unshift({ delta: -cost, reason, at: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) });
      if (g.coinHistory.length > 30) g.coinHistory.length = 30;
      ok = true;
    }
    balance = g.coins;
  });
  return { ok, balance };
}

export function markChapterUnlockedLocal(workId, chapterId) {
  updateState((s) => {
    const g = ensureGrowth(s);
    g.unlockedChapters[`${workId}:${chapterId}`] = Date.now();
  });
}

export function activateProTrial(plan = 'annual') {
  let awardedBonus = false;
  updateState((s) => {
    const g = ensureGrowth(s);
    g.pro.active = true;
    g.pro.plan = plan;
    g.pro.trialStartedAt = Date.now();
    g.pro.expiresAt = Date.now() + 14 * 86_400_000;
    if (!g.pro.bonusClaimed) {
      g.pro.bonusClaimed = true;
      g.coins += 50;
      g.coinHistory.unshift({ delta: 50, reason: 'Inkframe Pro Trial Welcome Coins', at: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) });
      awardedBonus = true;
    }
    if (s.rewards) s.rewards.streakShields = Math.max(3, s.rewards.streakShields || 1);
  });
  showRewardToast({
    badge: '👑',
    title: 'Inkframe Pro Trial Active (14 Days)',
    detail: awardedBonus ? '+50 Bonus Coins & 3 Streak Shields unlocked!' : 'All Pro perks enabled.',
    celebration: true,
  });
  return getGrowthSnapshot();
}

export function cancelProTrial() {
  updateState((s) => {
    const g = ensureGrowth(s);
    g.pro.active = false;
    g.pro.plan = 'free';
    g.pro.expiresAt = 0;
  });
  return getGrowthSnapshot();
}

export function saveOnboardingPlan({ formats = [], goalMinutes = 15, vibe = '' }) {
  const firstTime = !getState().growth?.onboarding?.completed;
  const cleanGoal = [5, 15, 30, 60].includes(Number(goalMinutes)) ? Number(goalMinutes) : 15;
  updateState((s) => {
    const g = ensureGrowth(s);
    g.onboarding = { completed: true, formats: [...formats], goalMinutes: cleanGoal, vibe };
    s.activity.dailyGoalMinutes = cleanGoal;
    if (firstTime) {
      g.coins += 50;
      g.coinHistory.unshift({ delta: 50, reason: 'Personalized Reading Plan Bonus', at: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) });
    }
  });
  if (vibe && ['MONOCHROME', 'PAPER_ORCHARD', 'BOTANICAL_SAGE', 'KYOTO_KINTSUGI', 'MIDNIGHT_INDIGO'].includes(vibe)) {
    setAppearance({ colorPreset: vibe, themeMode: 'system', customAccent: '', customHeading: '', ...(vibe === 'KYOTO_KINTSUGI' || vibe === 'MIDNIGHT_INDIGO' ? { oledBlack: false } : {}) });
  }
  if (firstTime) {
    recordRewardEvent('onboarding_plan', { xpOverride: 50, silent: true });
    showRewardToast({
      badge: '🧭',
      title: 'Reading Plan Created!',
      detail: '+50 Welcome Coins added to your wallet',
      xp: 50,
      celebration: true,
    });
  }
  return { firstTime, snapshot: getGrowthSnapshot() };
}

export function applyReferralRewardsLocal({ code, bonusXp = 200, bonusCoins = 25, bonusShields = 1, referredCount = 1 }) {
  updateState((s) => {
    const g = ensureGrowth(s);
    if (code && !g.referrals.claimedCodes.includes(code)) {
      g.referrals.claimedCodes.push(code);
    }
    g.referrals.referredCount = Math.max(g.referrals.referredCount || 0, Number(referredCount) || 1);
    if (bonusCoins > 0) {
      g.coins += bonusCoins;
      g.coinHistory.unshift({ delta: bonusCoins, reason: `Referral Bonus (${code || 'Friend'})`, at: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) });
    }
    if (s.rewards && bonusShields > 0) {
      s.rewards.streakShields = Math.min(5, (s.rewards.streakShields || 1) + bonusShields);
    }
    if (g.referrals.referredCount >= 5 && !g.pro.active) {
      g.pro.active = true;
      g.pro.plan = 'referral-pass';
      g.pro.expiresAt = Date.now() + 30 * 86_400_000;
    }
  });
  if (bonusXp > 0) {
    recordRewardEvent('referral_claim', { xpOverride: bonusXp, silent: true });
  }
  showRewardToast({
    badge: '🤝',
    title: 'Referral Reward Unlocked!',
    detail: `+${bonusCoins} Coins & +${bonusShields} Streak Shield`,
    xp: bonusXp,
    celebration: true,
  });
}

// Listen for Daily Sweep Chest unwraps to award +15 Free Coins automatically!
if (typeof window !== 'undefined' && !window.__inkframeCoinChestHooked) {
  window.__inkframeCoinChestHooked = true;
  window.addEventListener('inkframe-chest-unwrapped', () => {
    addCoins(15, 'Daily Sweep Chest Bonus');
  });
}
