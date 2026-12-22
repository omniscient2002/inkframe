// Unified Research-Backed Rewards, Ranks, 21 Tiered+Secret Achievements, Daily Quests,
// Variable-Reward Daily Sweep Chest, Auto Streak Shields & Readwise-Style Daily Spark.
// Mirrors Android InkRewardsEngine.kt 1:1.
import { CATALOGS } from '../../data/catalogs.js';
import { getApiBaseUrl } from '../config.js';
import { getState, localShelfFiles, updateState } from '../state.js?v=3';
import { activitySummary, dayKey, shiftDay } from './activityClock.js';
import { getFeedsSummary } from './feedsEngine.js';

export const READER_RANKS = [
  { level: 1, title: 'Novice Reader', minXp: 0 },
  { level: 2, title: 'Page Explorer', minXp: 150 },
  { level: 3, title: 'Ink Apprentice', minXp: 400 },
  { level: 4, title: 'Chapter Keeper', minXp: 800 },
  { level: 5, title: 'Shelf Archivist', minXp: 1400 },
  { level: 6, title: 'Polymath Curator', minXp: 2200 },
  { level: 7, title: 'Lore Master', minXp: 3300 },
  { level: 8, title: 'Grand Bibliophile', minXp: 4800 },
  { level: 9, title: 'Chronicle Weaver', minXp: 6800 },
  { level: 10, title: 'Inkframe Luminary', minXp: 9500 },
];

export const DAILY_GOAL_OPTIONS = [5, 15, 30, 60];

const CURATED_SPARKS = [
  { source: 'Marcus Aurelius · Meditations', quote: 'The impediment to action advances action. What stands in the way becomes the way.', route: '#/free-library?tab=books' },
  { source: 'Rabindranath Tagore · Gitanjali', quote: 'Let my thoughts come to you, when I am gone, like the afterglow of sunset at the margin of starry silence.', route: '#/free-library?tab=books' },
  { source: 'Mary Shelley · Frankenstein', quote: 'Nothing is so painful to the human mind as a great and sudden change — yet curiosity draws us ever onward.', route: '#/free-library?tab=books' },
  { source: 'Arthur Conan Doyle · Sherlock Holmes', quote: 'You see, but you do not observe. The distinction is clear.', route: '#/free-library?tab=books' },
  { source: 'Hermann Hesse · Siddhartha', quote: 'Wisdom cannot be imparted. Wisdom that a wise man attempts to impart always sounds like foolishness to someone else.', route: '#/free-library?tab=books' },
  { source: 'Jane Austen · Pride and Prejudice', quote: 'I declare after all there is no enjoyment like reading! How much sooner one tires of anything than of a book!', route: '#/free-library?tab=books' },
  { source: 'Jules Verne · 20,000 Leagues', quote: 'The sea is everything. It is an immense desert, where man is never lonely, for he feels life stirring on all sides.', route: '#/free-library?tab=books' },
  { source: 'Daily Reading Habit Note', quote: 'Five unhurried minutes with one thoughtful essay beats an hour of mindless scrolling.', route: '#/feeds' },
];

function ensureRewards(state) {
  const r = (state.rewards ??= {});
  if (typeof r.xp !== 'number') r.xp = 0;
  if (typeof r.streakShields !== 'number') r.streakShields = 1; // Complimentary starter shield
  if (typeof r.shieldMilestoneDays !== 'number') r.shieldMilestoneDays = 0;
  if (typeof r.boostUntilMs !== 'number') r.boostUntilMs = 0;
  if (typeof r.totalSweeps !== 'number') r.totalSweeps = 0;
  r.shieldedDays ??= {};
  r.daily ??= {};
  r.counts ??= {
    feedReads: 0,
    openFullText: 0,
    savedEpub: 0,
    bookmarks: 0,
    notes: 0,
    focusSessions: 0,
    focusWithAmbience: 0,
    communityActions: 0,
    sparksReviewed: 0,
    nightOrDawnSessions: 0,
  };
  r.unlocked ??= {};
  r.claimedSweeps ??= {};
  r.records ??= { bestDayMinutes: 0, bestXpDay: 0 };
  return r;
}

function todaySlot(rewards, now = new Date()) {
  const key = dayKey(now);
  const d = (rewards.daily[key] ??= {
    feedReads: 0,
    communityActions: 0,
    notesOrBookmarks: 0,
    focusSessions: 0,
    sparksReviewed: 0,
    xpEarned: 0,
  });
  // Keep daily map bounded to last 21 days
  const keys = Object.keys(rewards.daily).sort();
  if (keys.length > 21) {
    for (const k of keys.slice(0, keys.length - 21)) delete rewards.daily[k];
  }
  return { key, d };
}

export function getRankForXp(xp) {
  const safe = Math.max(0, Math.floor(Number(xp) || 0));
  let current = READER_RANKS[0];
  let next = READER_RANKS[1];
  for (let i = 0; i < READER_RANKS.length; i++) {
    if (safe >= READER_RANKS[i].minXp) {
      current = READER_RANKS[i];
      next = READER_RANKS[i + 1] || null;
    }
  }
  const span = next ? Math.max(1, next.minXp - current.minXp) : 1;
  const into = next ? Math.min(span, safe - current.minXp) : span;
  return {
    ...current,
    xp: safe,
    nextRank: next,
    xpIntoRank: into,
    xpForNext: next ? next.minXp - safe : 0,
    progressPct: next ? Math.round((into / span) * 100) : 100,
  };
}

export function getShieldedStreak(now = new Date()) {
  const state = getState();
  const r = state.rewards || {};
  const summary = activitySummary(now);
  const days = summary.days || {};
  const shielded = r.shieldedDays || {};
  const today = dayKey(now);
  const yesterday = dayKey(shiftDay(now, -1));
  const hasActivity = (k) => {
    const rec = days[k];
    if (rec && ((rec.reading || 0) + (rec.listening || 0) + (rec.watching || 0)) > 0) return true;
    const daily = r.daily?.[k];
    if (daily && (daily.feedReads > 0 || daily.focusSessions > 0 || daily.sparksReviewed > 0 || daily.communityActions > 0 || daily.notesOrBookmarks > 0)) return true;
    return Boolean(shielded[k]);
  };

  // Auto-equip Streak Shield if yesterday was missed, day before was active, and user has >= 1 shield
  const dayBefore = dayKey(shiftDay(now, -2));
  if (!hasActivity(yesterday) && hasActivity(dayBefore) && (r.streakShields ?? 1) > 0 && !shielded[yesterday]) {
    updateState((s) => {
      const rw = ensureRewards(s);
      if (rw.streakShields > 0 && !rw.shieldedDays[yesterday]) {
        rw.streakShields -= 1;
        rw.shieldedDays[yesterday] = true;
      }
    });
  }

  let streak = 0;
  let cursor = hasActivity(today) ? now : shiftDay(now, -1);
  while (hasActivity(dayKey(cursor)) && streak < 3650) {
    streak++;
    cursor = shiftDay(cursor, -1);
  }
  const longest = Math.max(summary.longest, streak);
  return {
    streak,
    longest,
    last30: Math.max(summary.last30, streak > 0 ? Math.min(30, streak) : 0),
    activeToday: hasActivity(today),
    shields: getState().rewards?.streakShields ?? 1,
    shieldUsedYesterday: Boolean(getState().rewards?.shieldedDays?.[yesterday]),
  };
}

export function getTodayMinutes(now = new Date()) {
  const state = getState();
  const rec = state.activity?.days?.[dayKey(now)] || {};
  const ms = (rec.reading || 0) + (rec.listening || 0) + (rec.watching || 0);
  const clockMin = Math.floor(ms / 60000);
  return Math.max(clockMin, Number(state.activity?.focusMinutesToday) || 0);
}

export function getDailyQuests(now = new Date()) {
  const state = getState();
  const r = state.rewards || {};
  const key = dayKey(now);
  const d = r.daily?.[key] || {};
  const todayMin = getTodayMinutes(now);
  const dayNum = Math.floor(Date.parse(key + 'T00:00:00Z') / 86_400_000) || 1;
  const variant = Math.abs(dayNum) % 2;

  const q1 = variant === 0
    ? {
      id: 'q-read',
      title: 'Read 1 Daily Reading story',
      subtitle: 'Explore Science, Ideas, Tech, or World',
      current: Math.min(1, d.feedReads || 0),
      target: 1,
      xp: 60,
      ctaLabel: 'Daily Reading ›',
      route: '#/feeds',
    }
    : {
      id: 'q-minutes',
      title: 'Spend 5+ minutes with your library',
      subtitle: 'Read, listen, watch, or run Deep Focus',
      current: Math.min(5, todayMin),
      target: 5,
      xp: 60,
      ctaLabel: 'Focus Studio ›',
      route: '#/focus',
    };

  const q2 = {
    id: 'q-reflect',
    title: 'Spark, note, or bookmark 1 idea',
    subtitle: 'Review today’s Daily Spark or save a note',
    current: Math.min(1, (d.sparksReviewed || 0) + (d.notesOrBookmarks || 0)),
    target: 1,
    xp: 50,
    ctaLabel: 'Daily Spark ›',
    action: 'spark',
  };

  const q3 = {
    id: 'q-community',
    title: 'Join in Community once',
    subtitle: 'React, vote on a poll, reply, or answer Today’s Question',
    current: Math.min(1, d.communityActions || 0),
    target: 1,
    xp: 50,
    ctaLabel: 'Community ›',
    route: '#/community',
  };

  const quests = [q1, q2, q3].map((q) => ({
    ...q,
    completed: q.current >= q.target,
    pct: Math.min(100, Math.round((q.current / q.target) * 100)),
  }));
  const completedCount = quests.filter((q) => q.completed).length;
  const claimed = Boolean(r.claimedSweeps?.[key]);
  return {
    dateKey: key,
    quests,
    completedCount,
    allComplete: completedCount === quests.length,
    chestClaimed: claimed,
    chestReady: completedCount === quests.length && !claimed,
  };
}

export function evaluateAchievements(now = new Date()) {
  const state = getState();
  const r = state.rewards || {};
  const counts = r.counts || {};
  const feedsSum = getFeedsSummary();
  const streakInfo = getShieldedStreak(now);
  const year = now.getFullYear();
  const log = Object.values(state.activity?.journal || {});
  const finished = log.filter((item) => item.finishedAt);
  const yearlyFinished = finished.filter((item) => new Date(item.finishedAt).getFullYear() === year);
  const goal = state.activity?.yearlyGoal || 0;
  const rated = log.filter((item) => item.rating > 0).length;

  const mediaTypes = new Set();
  if (localShelfFiles.comics.length) mediaTypes.add('comics');
  if (localShelfFiles.books.length) mediaTypes.add('books');
  if (localShelfFiles.audiobooks.length) mediaTypes.add('audiobooks');
  if (localShelfFiles.music.length) mediaTypes.add('music');
  if (localShelfFiles.videos.length) mediaTypes.add('videos');
  if ((state.savedRadioStations || []).length) mediaTypes.add('radio');
  if ((counts.feedReads || 0) > 0 || feedsSum.bookmarkedCount > 0) mediaTypes.add('feeds');
  if ((state.notes || []).length > 0) mediaTypes.add('notes');

  const totalShelfItems = Object.values(localShelfFiles).reduce((s, arr) => s + arr.length, 0);
  const vaultCount = (state.notes || []).length + (feedsSum.bookmarkedCount || 0) + (counts.bookmarks || 0);
  const activeSessions = (counts.feedReads || 0) + (counts.focusSessions || 0) + (counts.sparksReviewed || 0) + (getTodayMinutes(now) > 0 ? 1 : 0) + (streakInfo.longest > 0 ? 1 : 0);

  const defs = [
    // Day-1 Quick Wins (Bronze)
    { id: 'first_spark', icon: 'focus', title: 'First Spark', desc: 'Complete your first reading, listening, or focus session.', category: 'Streaks', rarity: 'Bronze', xp: 50, current: Math.min(1, activeSessions), target: 1 },
    { id: 'daily_reader', icon: 'feed', title: 'Daily Reader', desc: 'Read your first story in Essential Daily Reading.', category: 'Discovery', rarity: 'Bronze', xp: 60, current: Math.min(1, counts.feedReads || 0), target: 1 },
    { id: 'thought_catcher', icon: 'notes', title: 'Thought Catcher', desc: 'Save your first Sticky Note or article highlight.', category: 'Reading', rarity: 'Bronze', xp: 50, current: Math.min(1, (state.notes || []).length + (counts.notes || 0)), target: 1 },
    { id: 'voice_in_club', icon: 'community', title: 'Voice in the Club', desc: 'React, vote, reply, or answer Today’s Question in Community.', category: 'Community', rarity: 'Bronze', xp: 60, current: Math.min(1, counts.communityActions || 0), target: 1 },
    { id: 'focus_starter', icon: 'focus', title: 'Deep Focus Starter', desc: 'Complete 1 Deep Focus timer session.', category: 'Streaks', rarity: 'Bronze', xp: 60, current: Math.min(1, counts.focusSessions || 0), target: 1 },
    { id: 'shelf_starter', icon: 'book', title: 'Shelf Starter', desc: 'Add a title to your library or bookmark a story.', category: 'Reading', rarity: 'Bronze', xp: 60, current: Math.min(1, totalShelfItems + (feedsSum.bookmarkedCount || 0) + (counts.bookmarks || 0)), target: 1 },

    // Core Habit & Mastery (Silver / Gold / Obsidian)
    { id: 'consistent_habit', icon: 'journal', title: 'Consistent Habit', desc: 'Keep a 3-day reading, listening, or focus streak.', category: 'Streaks', rarity: 'Silver', xp: 120, current: Math.min(3, streakInfo.longest), target: 3 },
    { id: 'dedicated_week', icon: 'focus', title: 'Dedicated Week', desc: 'Reach a 7-day active streak.', category: 'Streaks', rarity: 'Gold', xp: 250, current: Math.min(7, streakInfo.longest), target: 7 },
    { id: 'unbroken_flame', icon: 'journal', title: 'Unbroken Flame', desc: 'Reach a 30-day active streak.', category: 'Streaks', rarity: 'Obsidian', xp: 500, current: Math.min(30, streakInfo.longest), target: 30 },
    { id: 'quest_streaker', icon: 'focus', title: 'Daily Sweeper', desc: 'Unwrap 3 Daily Quest Sweep Chests.', category: 'Streaks', rarity: 'Silver', xp: 150, current: Math.min(3, r.totalSweeps || 0), target: 3 },
    { id: 'first_graphic', icon: 'pages', title: 'First Graphic Novel', desc: 'Finish one comic or manga volume.', category: 'Reading', rarity: 'Silver', xp: 120, current: Math.min(1, finished.filter((i) => ['comics', 'manga'].includes(i.bucket)).length), target: 1 },
    { id: 'bookworm', icon: 'book', title: 'Bookworm', desc: 'Finish five books.', category: 'Reading', rarity: 'Gold', xp: 250, current: Math.min(5, finished.filter((i) => i.bucket === 'books').length), target: 5 },
    { id: 'audio_explorer', icon: 'headphones', title: 'Audio Explorer', desc: 'Finish five audiobooks.', category: 'Reading', rarity: 'Gold', xp: 250, current: Math.min(5, finished.filter((i) => i.bucket === 'audiobooks').length), target: 5 },
    { id: 'omni_curator', icon: 'pages', title: 'Omni-Media Curator', desc: 'Explore 3 or more Inkframe media types.', category: 'Discovery', rarity: 'Silver', xp: 150, current: Math.min(3, mediaTypes.size), target: 3 },
    { id: 'thoughtful_critic', icon: 'notes', title: 'Thoughtful Critic', desc: 'Rate 3 titles in your reading journal.', category: 'Reading', rarity: 'Silver', xp: 120, current: Math.min(3, rated), target: 3 },
    { id: 'vault_collector', icon: 'notes', title: 'Vault Collector', desc: 'Collect 5 notes, highlights, or bookmarked stories.', category: 'Discovery', rarity: 'Silver', xp: 140, current: Math.min(5, vaultCount), target: 5 },
    { id: 'club_pillar', icon: 'community', title: 'Club Pillar', desc: 'Take 10 social actions in Community.', category: 'Community', rarity: 'Gold', xp: 220, current: Math.min(10, counts.communityActions || 0), target: 10 },
    { id: 'yearly_goal', icon: 'book', title: 'Yearly Goal', desc: 'Reach your yearly reading goal.', category: 'Reading', rarity: 'Obsidian', xp: 400, current: goal > 0 ? Math.min(goal, yearlyFinished.length) : 0, target: goal > 0 ? goal : 1, lockedGoal: goal <= 0 },

    // Secret / Mystery Silhouettes (Curiosity Drive!)
    { id: 'secret_night_owl', secret: true, icon: 'focus', title: 'Night Owl & Dawn Reader', secretHint: 'Read, listen, or reflect late at night or early dawn.', desc: 'Enjoyed a quiet session after 10 PM or before 6 AM.', category: 'Streaks', rarity: 'Gold', xp: 150, current: Math.min(1, counts.nightOrDawnSessions || 0), target: 1 },
    { id: 'secret_deep_scholar', secret: true, icon: 'feed', title: 'Deep Scholar', secretHint: 'Dive deeper inside Essential Daily Reading.', desc: 'Loaded an open full-text essay or saved an article to Books.', category: 'Discovery', rarity: 'Gold', xp: 160, current: Math.min(1, (counts.openFullText || 0) + (counts.savedEpub || 0)), target: 1 },
    { id: 'secret_soundscape', secret: true, icon: 'headphones', title: 'Soundscape Architect', secretHint: 'Combine Deep Focus with atmosphere.', desc: 'Started a Deep Focus timer paired with an ambient soundscape.', category: 'Discovery', rarity: 'Silver', xp: 120, current: Math.min(1, counts.focusWithAmbience || 0), target: 1 },
  ];

  return defs.map((a) => {
    const unlocked = (!a.lockedGoal && a.current >= a.target) || Boolean(r.unlocked?.[a.id]);
    const pct = a.lockedGoal ? 0 : Math.min(100, Math.round((a.current / Math.max(1, a.target)) * 100));
    return { ...a, unlocked, pct };
  });
}

export function getRewardsSnapshot(now = new Date()) {
  const state = getState();
  const r = state.rewards || {};
  const achievements = evaluateAchievements(now);
  const unlockedList = achievements.filter((a) => a.unlocked);
  const rank = getRankForXp(r.xp || 0);
  const streakInfo = getShieldedStreak(now);
  const dailyQuests = getDailyQuests(now);
  const todayMin = getTodayMinutes(now);
  const dailyGoalMin = state.activity?.dailyGoalMinutes || 15;
  const boostActive = (r.boostUntilMs || 0) > now.getTime();
  const boostMinsLeft = boostActive ? Math.max(1, Math.ceil((r.boostUntilMs - now.getTime()) / 60000)) : 0;

  return {
    rank,
    achievements,
    unlockedCount: unlockedList.length,
    totalAchievements: achievements.length,
    secretFound: unlockedList.filter((a) => a.secret).length,
    totalSecret: achievements.filter((a) => a.secret).length,
    streak: streakInfo.streak,
    longestStreak: streakInfo.longest,
    last30: streakInfo.last30,
    activeToday: streakInfo.activeToday,
    shields: streakInfo.shields,
    shieldUsedYesterday: streakInfo.shieldUsedYesterday,
    dailyQuests,
    todayMin,
    dailyGoalMin,
    dailyGoalPct: Math.min(100, Math.round((todayMin / Math.max(1, dailyGoalMin)) * 100)),
    boostActive,
    boostMinsLeft,
    records: {
      bestDayMinutes: Math.max(r.records?.bestDayMinutes || 0, todayMin),
      longestStreak: streakInfo.longest,
      totalSweeps: r.totalSweeps || 0,
    },
  };
}

export function getDailySpark(offset = 0) {
  const state = getState();
  const pool = [];
  for (const n of (state.notes || []).slice(0, 12)) {
    if ((n.text || '').trim().length >= 8) {
      pool.push({
        kind: 'Your Note',
        source: `${n.context || 'Personal Note'} · ${n.createdAt || 'Saved'}`,
        quote: n.text.trim().slice(0, 260),
        route: '#/activity',
      });
    }
  }
  for (const s of CURATED_SPARKS) {
    pool.push({ kind: 'Reading Spark', ...s });
  }
  const daySeed = Math.floor(Date.now() / 86_400_000);
  const idx = Math.abs(daySeed + offset) % pool.length;
  return pool[idx];
}

export function getSurprisePick() {
  const picks = [
    { label: 'Essential Daily Reading', subtitle: 'Fresh curated stories across 4 pillars', route: '#/feeds' },
    { label: 'Free Library Classics', subtitle: `${CATALOGS.freeBooks.length} public-domain books & ${CATALOGS.freeComics.length} comics`, route: '#/free-library' },
    { label: 'Live Radio Vibe', subtitle: `${CATALOGS.radios.length} ad-free stations including India & Lo-Fi`, route: '#/radio' },
    { label: 'Trending Podcasts', subtitle: `${CATALOGS.podcasts.length} free shows ready to stream`, route: '#/podcasts' },
    { label: 'Deep Focus Studio', subtitle: '15-min focus timer + 12 ambient soundscapes', route: '#/focus' },
    { label: 'Community Daily Question', subtitle: 'Join today’s club conversation (+40 XP)', route: '#/community' },
  ];
  return picks[Math.floor(Math.random() * picks.length)];
}

export function showRewardToast({ badge = '✨', title, detail = '', xp = 0, celebration = false }) {
  const root = document.getElementById('toast-root');
  if (!root) return;
  const el = document.createElement('div');
  el.className = `toast reward-toast ${celebration ? 'celebration' : ''}`;
  const xpChip = xp > 0 ? `<span class="reward-xp-pill">+${xp} XP</span>` : '';
  el.innerHTML = `<span class="reward-toast-icon" aria-hidden="true">${badge}</span>
    <span class="reward-toast-copy"><strong>${escapeHtml(title)}</strong>${detail ? `<small>${escapeHtml(detail)}</small>` : ''}</span>
    ${xpChip}`;
  root.appendChild(el);
  // Keep toast stack clean (max 2 visible)
  while (root.children.length > 2) root.firstElementChild.remove();
  setTimeout(() => el.remove(), celebration ? 3800 : 2800);
}

function escapeHtml(s) {
  return String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

let syncTimer = null;
export function syncLeaderboardQuietly() {
  clearTimeout(syncTimer);
  syncTimer = setTimeout(() => {
    const snap = getRewardsSnapshot();
    const profile = getState().profile || {};
    const body = new URLSearchParams({
      name: profile.name || 'Alex Reader',
      handle: profile.handle || 'alex_reader',
      rankTitle: snap.rank.title,
      level: String(snap.rank.level),
      xp: String(snap.rank.xp),
      streakDays: String(snap.streak),
      badgesCount: String(snap.unlockedCount),
    });
    fetch(`${getApiBaseUrl()}/inkframe/leaderboard/sync`, { method: 'POST', body }).catch(() => {});
  }, 900);
}

export function recordRewardEvent(type, { amount = 1, xpOverride = null, silent = false } = {}) {
  const now = new Date();
  const prevRank = getRankForXp(getState().rewards?.xp || 0);
  const prevQuests = getDailyQuests(now);
  const prevCompletedIds = new Set(prevQuests.quests.filter((q) => q.completed).map((q) => q.id));

  let baseXp = 0;
  let label = '';
  const hour = now.getHours();
  const isNightOrDawn = hour >= 22 || hour < 6;

  updateState((s) => {
    const r = ensureRewards(s);
    const { d } = todaySlot(r, now);
    if (isNightOrDawn && ['feed_read', 'focus_complete', 'reading_minute', 'spark_review'].includes(type)) {
      r.counts.nightOrDawnSessions = (r.counts.nightOrDawnSessions || 0) + 1;
    }

    switch (type) {
      case 'feed_read':
        r.counts.feedReads = (r.counts.feedReads || 0) + 1;
        d.feedReads += 1;
        baseXp = 15; label = 'Story read';
        break;
      case 'open_full_text':
        r.counts.openFullText = (r.counts.openFullText || 0) + 1;
        baseXp = 25; label = 'Open essay cached';
        break;
      case 'save_epub':
        r.counts.savedEpub = (r.counts.savedEpub || 0) + 1;
        baseXp = 25; label = 'Saved to Books shelf';
        break;
      case 'bookmark':
        r.counts.bookmarks = (r.counts.bookmarks || 0) + 1;
        d.notesOrBookmarks += 1;
        baseXp = 10; label = 'Story bookmarked';
        break;
      case 'note':
        r.counts.notes = (r.counts.notes || 0) + 1;
        d.notesOrBookmarks += 1;
        baseXp = 12; label = 'Note saved';
        break;
      case 'spark_review':
        r.counts.sparksReviewed = (r.counts.sparksReviewed || 0) + 1;
        d.sparksReviewed += 1;
        baseXp = 25; label = 'Daily Spark reviewed';
        break;
      case 'focus_ambience':
        r.counts.focusWithAmbience = (r.counts.focusWithAmbience || 0) + 1;
        baseXp = 15; label = 'Focus atmosphere set';
        break;
      case 'focus_complete':
        r.counts.focusSessions = (r.counts.focusSessions || 0) + 1;
        d.focusSessions += 1;
        baseXp = Math.max(30, Math.round(amount * 2)); label = 'Focus session complete';
        break;
      case 'reading_minute':
        baseXp = Math.max(2, Math.round(amount * 3)); label = 'Active session';
        break;
      case 'community_action':
        r.counts.communityActions = (r.counts.communityActions || 0) + 1;
        d.communityActions += 1;
        baseXp = xpOverride ?? 15; label = 'Community boost';
        break;
      case 'journal_finish':
        baseXp = 45; label = 'Title finished';
        break;
      case 'journal_rate':
        baseXp = 20; label = 'Rating logged';
        break;
      default:
        baseXp = xpOverride ?? 10;
    }

    if (xpOverride !== null) baseXp = xpOverride;
    const boosted = (r.boostUntilMs || 0) > now.getTime();
    const earned = boosted ? baseXp * 2 : baseXp;
    r.xp += earned;
    d.xpEarned = (d.xpEarned || 0) + earned;
    r.records.bestXpDay = Math.max(r.records.bestXpDay || 0, d.xpEarned);
  });

  // Check newly completed daily quests & award quest XP!
  const nextQuests = getDailyQuests(now);
  let questBonusXp = 0;
  let completedQuestTitle = '';
  for (const q of nextQuests.quests) {
    if (q.completed && !prevCompletedIds.has(q.id)) {
      questBonusXp += q.xp;
      completedQuestTitle = q.title;
    }
  }
  if (questBonusXp > 0) {
    updateState((s) => { ensureRewards(s).xp += questBonusXp; });
  }

  // Check newly unlocked achievements & award achievement XP!
  const evaluated = evaluateAchievements(now);
  const newlyUnlocked = [];
  updateState((s) => {
    const r = ensureRewards(s);
    for (const a of evaluated) {
      if (a.unlocked && !r.unlocked[a.id]) {
        r.unlocked[a.id] = Date.now();
        r.xp += a.xp;
        newlyUnlocked.push(a);
      }
    }
    const todayM = getTodayMinutes(now);
    if (todayM > (r.records.bestDayMinutes || 0)) r.records.bestDayMinutes = todayM;
    // Earn 1 Streak Shield every 3 consecutive streak days (capped at 3)
    const st = getShieldedStreak(now).streak;
    if (st >= 3 && Math.floor(st / 3) > Math.floor((r.shieldMilestoneDays || 0) / 3)) {
      r.shieldMilestoneDays = st;
      if (r.streakShields < 3) r.streakShields += 1;
    }
  });

  const nextRank = getRankForXp(getState().rewards?.xp || 0);
  syncLeaderboardQuietly();

  if (!silent) {
    if (nextRank.level > prevRank.level) {
      showRewardToast({
        badge: '⭐',
        title: `Rank Up! Lv ${nextRank.level} ${nextRank.title}`,
        detail: 'Your reading momentum keeps compounding.',
        celebration: true,
      });
    } else if (newlyUnlocked.length > 0) {
      const top = newlyUnlocked[0];
      showRewardToast({
        badge: top.secret ? '🗝️' : '🏆',
        title: `${top.secret ? 'Secret Unlocked' : 'Achievement'}: ${top.title}`,
        detail: `${top.rarity} tier · ${top.desc}`,
        xp: top.xp,
        celebration: true,
      });
    } else if (completedQuestTitle) {
      showRewardToast({
        badge: '🎯',
        title: 'Daily Quest Complete!',
        detail: nextQuests.chestReady ? 'All 3 done — unwrap your Daily Chest in Activity!' : completedQuestTitle,
        xp: questBonusXp,
        celebration: true,
      });
    } else if (baseXp >= 15 && type !== 'reading_minute') {
      const boosted = (getState().rewards?.boostUntilMs || 0) > now.getTime();
      showRewardToast({
        badge: boosted ? '⚡' : '✨',
        title: label,
        detail: boosted ? '2× XP Boost active' : '',
        xp: boosted ? baseXp * 2 : baseXp,
      });
    }
  }

  return { newlyUnlocked, leveledUp: nextRank.level > prevRank.level, nextRank };
}

export function claimDailySweepChest(now = new Date()) {
  const quests = getDailyQuests(now);
  if (!quests.chestReady) return null;
  const key = quests.dateKey;
  const seed = Math.abs(Math.floor(Date.parse(key + 'T00:00:00Z') / 86_400_000));
  const bonusXp = 100 + ((seed % 3) * 25); // Variable 100 / 125 / 150 XP
  let perkLabel = '2× Reading XP Boost (30 min)';

  updateState((s) => {
    const r = ensureRewards(s);
    r.claimedSweeps[key] = true;
    r.totalSweeps = (r.totalSweeps || 0) + 1;
    r.xp += bonusXp;
    if (r.streakShields < 3 && (seed % 2 === 0 || r.streakShields === 0)) {
      r.streakShields += 1;
      perkLabel = '+1 Streak Shield (auto-protects a missed day)';
    } else {
      r.boostUntilMs = Date.now() + 30 * 60_000;
    }
  });

  // Check if Quest Streaker unlocked
  recordRewardEvent('chest_eval', { xpOverride: 0, silent: true });
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent('inkframe-chest-unwrapped', { detail: { bonusXp, coins: 15 } }));
  }
  showRewardToast({
    badge: '🎁',
    title: 'Daily Chest Unwrapped! (+15 Coins)',
    detail: perkLabel,
    xp: bonusXp,
    celebration: true,
  });
  return { bonusXp, perkLabel, bonusCoins: 15 };
}

if (typeof window !== 'undefined' && !window.__inkframeRewardsMinuteHooked) {
  window.__inkframeRewardsMinuteHooked = true;
  window.addEventListener('inkframe-active-minute', (ev) => {
    const mins = Math.max(1, Number(ev?.detail?.minutes) || 1);
    recordRewardEvent('reading_minute', { amount: mins, silent: false });
  });
}
