// Rewarding Activity, Reader Ranks, Daily Goal Ring, Daily Spark, Daily Quests,
// Variable-Reward Sweep Chest, 21 Tiered+Secret Achievements & Shareable Wrapped Card.
import { esc, openModal, toast } from '../config.js';
import { isPlayStoreEdition } from '../edition.js?v=27';
import { openQuoteCardStudio } from '../components/quoteCardStudio.js';
import { iconSvg } from '../icons.js?v=23';
import { communityRequest } from '../services/api.js?v=26';
import { activitySummary, dayKey, shiftDay } from '../services/activityClock.js';
import {
  claimDailySweepChest,
  DAILY_GOAL_OPTIONS,
  getDailySpark,
  getRewardsSnapshot,
  recordRewardEvent,
} from '../services/rewardsEngine.js';
import { getState, localShelfFiles, updateState } from '../state.js?v=26';

let selected = 'overview';
let achCategory = 'All';
let sparkOffset = 0;

export function openDailySparkModal(onReviewed) {
  function paintSpark(slot, close) {
    const spark = getDailySpark(sparkOffset);
    slot.innerHTML = `
      <div class="spark-modal-card">
        <div class="spark-kind-pill">${esc(spark.kind)}</div>
        <blockquote class="spark-quote">“${esc(spark.quote)}”</blockquote>
        <div class="spark-source">— ${esc(spark.source)}</div>
        <div class="spark-actions">
          <button type="button" class="btn btn-primary btn-sm" id="sp-review">${iconSvg('check', 14)}<span>Save &amp; Reflect (+25 XP)</span></button>
          <button type="button" class="btn btn-secondary btn-sm" id="sp-next">${iconSvg('refresh', 14)}<span>Another</span></button>
          <button type="button" class="btn btn-secondary btn-sm" id="sp-card">${iconSvg('sparkles', 14)}<span>Quote Card</span></button>
          <button type="button" class="btn btn-secondary btn-sm" id="sp-share">${iconSvg('share', 14)}<span>Share</span></button>
        </div>
      </div>
    `;
    slot.querySelector('#sp-review').onclick = () => {
      recordRewardEvent('spark_review');
      sparkOffset++;
      close();
      onReviewed?.();
    };
    slot.querySelector('#sp-next').onclick = () => {
      sparkOffset++;
      paintSpark(slot, close);
    };
    slot.querySelector('#sp-card').onclick = () => {
      close();
      openQuoteCardStudio({ quote: spark.quote, source: spark.source, kind: spark.kind });
    };
    slot.querySelector('#sp-share').onclick = () => {
      close();
      shareToCommunityModal({
        defaultTitle: `Daily Spark · ${spark.source}`,
        defaultText: `“${spark.quote}”\n\n— ${spark.source}`,
        flair: 'Quote Card',
      });
    };
  }

  openModal({
    title: 'Daily Spark',
    bodyHtml: '<div id="spark-slot"></div>',
    onMount(slot, close) { paintSpark(slot, close); },
  });
}

export function shareToCommunityModal({ defaultTitle, defaultText, flair = 'Achievement' }) {
  const profile = getState().profile || {};
  openModal({
    title: 'Share to Community',
    bodyHtml: `
      <form id="share-cm-form" class="cm-form">
        <label>Club
          <select name="club" id="sc-club-select">
            <option value="2">Sci-Fi &amp; Fantasy Book Club</option>
            <option value="1">Comics &amp; Manga</option>
            <option value="3">Audiobook Listeners</option>
            <option value="4">Vinyl &amp; Music Lounge</option>
          </select>
        </label>
        <label>Headline<input name="title" maxlength="120" required value="${esc(defaultTitle)}" /></label>
        <label>Message<textarea name="text" rows="5" maxlength="2000" required>${esc(defaultText)}</textarea></label>
        <div style="display:flex;justify-content:flex-end;gap:8px">
          <button type="button" class="btn btn-secondary btn-sm" id="sc-cancel">Cancel</button>
          <button type="submit" class="btn btn-primary btn-sm" id="sc-send">Post to Club (+25 XP)</button>
        </div>
      </form>
    `,
    onMount(slot, close) {
      slot.querySelector('#sc-cancel').onclick = close;
      // Dynamically populate all live joined clubs (including newly user-created clubs!)
      communityRequest('clubs').then((d) => {
        const sel = slot.querySelector('#sc-club-select');
        const joined = (d?.clubs || []).filter((c) => c.member);
        if (sel && joined.length) {
          sel.innerHTML = joined.map((c) => `<option value="${esc(c.id)}">${esc(c.name)}</option>`).join('');
        }
      }).catch(() => {});
      slot.querySelector('#share-cm-form').onsubmit = async (e) => {
        e.preventDefault();
        const btn = slot.querySelector('#sc-send');
        btn.disabled = true;
        try {
          const fd = new FormData(e.target);
          await communityRequest('publishing', {
            form: {
              club: fd.get('club'),
              title: fd.get('title'),
              text: fd.get('text'),
              flair,
              author: profile.name || 'Reader',
              audience: 'public',
            },
          });
          recordRewardEvent('community_action', { xpOverride: 25 });
          toast('Shared to Community!');
          close();
        } catch (err) {
          toast(err?.message || 'Could not reach Community server.');
          btn.disabled = false;
        }
      };
    },
  });
}

export function renderActivityView(root, params) {
  const playStore = isPlayStoreEdition();
  const reqTab = params?.get?.('tab');
  if (playStore) selected = 'overview';
  else if (reqTab === 'overview' || reqTab === 'achievements') selected = reqTab;

  const { activity } = getState();
  const { days, week, month } = activitySummary();
  const rw = getRewardsSnapshot();
  const now = new Date();
  const monthlyLabel = now.toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
  const entries = Object.values(localShelfFiles).flat();
  const year = now.getFullYear();
  const log = Object.values(activity.journal || {});
  const complete = log.filter((item) => item.finishedAt);
  const yearly = complete.filter((item) => new Date(item.finishedAt).getFullYear() === year);
  const goal = activity.yearlyGoal || 0;
  const monthlyFinished = yearly.filter((item) => new Date(item.finishedAt).getMonth() === now.getMonth()).length;
  const spark = getDailySpark(sparkOffset);

  const ringCirc = 2 * Math.PI * 26;
  const ringOffset = ringCirc * (1 - rw.dailyGoalPct / 100);

  const goalSection = `
    <h2>Yearly goal</h2>
    <button type="button" class="settings-row" id="act-goal-btn">
      <span><strong>${goal ? `${yearly.length} of ${goal} finished` : 'Set a yearly goal'}</strong>
      <small>${goal ? 'Tap to edit goal' : 'Choose how many titles you’d like to finish.'}</small></span><span>›</span>
    </button>
    ${goal ? `<progress aria-label="Yearly reading goal" value="${Math.min(goal, yearly.length)}" max="${goal}"></progress>` : ''}`;

  const rankHeroHtml = `
    <section class="activity-card rank-hero-card">
      <div class="rank-hero-top">
        <div class="daily-ring-wrap" title="Today’s goal: ${rw.todayMin} / ${rw.dailyGoalMin} min">
          <svg viewBox="0 0 64 64" width="64" height="64" aria-hidden="true">
            <circle cx="32" cy="32" r="26" fill="none" stroke="var(--rule)" stroke-width="6" />
            <circle cx="32" cy="32" r="26" fill="none" stroke="var(--accent)" stroke-width="6" stroke-linecap="round"
              stroke-dasharray="${ringCirc.toFixed(1)}" stroke-dashoffset="${ringOffset.toFixed(1)}" transform="rotate(-90 32 32)" />
          </svg>
          <span class="daily-ring-val">${rw.todayMin}m</span>
        </div>
        <div class="rank-hero-copy">
          <div class="rank-pill-row">
            <span class="rank-level-pill">Lv ${rw.rank.level}</span>
            <strong class="rank-title">${esc(rw.rank.title)}</strong>
            ${rw.boostActive ? `<span class="boost-chip">⚡ 2× XP · ${rw.boostMinsLeft}m</span>` : ''}
          </div>
          <div class="rank-xp-meta">
            <span>${rw.rank.xp} XP</span>
            <span>${rw.rank.nextRank ? `${rw.rank.xpForNext} XP to ${esc(rw.rank.nextRank.title)}` : 'Max Rank Achieved'}</span>
          </div>
          <div class="rank-xp-track"><div class="rank-xp-fill" style="width:${rw.rank.progressPct}%"></div></div>
        </div>
      </div>
      <div class="rank-stats-strip">
        <button type="button" class="rank-stat-chip" id="act-daily-goal-btn" title="Change daily reading goal">
          🎯 Goal: ${rw.todayMin}/${rw.dailyGoalMin}m ▾
        </button>
        <span class="rank-stat-chip">🔥 ${rw.streak}d streak</span>
        <span class="rank-stat-chip" title="Streak Shield auto-protects 1 missed day">🛡️ ${rw.shields} shield${rw.shields === 1 ? '' : 's'}</span>
        <span class="rank-stat-chip">🏆 ${rw.unlockedCount}/${rw.totalAchievements}</span>
      </div>
    </section>
  `;

  const dq = rw.dailyQuests;
  const questsHtml = `
    <section class="activity-card quests-card">
      <div class="activity-streak">
        <h3>Today’s Quests (${dq.completedCount}/${dq.quests.length})</h3>
        <span class="quests-sub-pill">${dq.chestClaimed ? '✓ Chest claimed' : dq.chestReady ? '🎁 Chest ready!' : 'Complete all 3 for Chest'}</span>
      </div>
      <div class="quests-list">
        ${dq.quests.map((q) => `
          <div class="quest-row ${q.completed ? 'done' : ''}">
            <div class="quest-main">
              <div class="quest-head">
                <strong>${q.completed ? '✓ ' : ''}${esc(q.title)}</strong>
                <span class="quest-xp">+${q.xp} XP</span>
              </div>
              <small>${esc(q.subtitle)}</small>
              <div class="quest-bar-row">
                <div class="quest-bar"><div class="quest-bar-fill" style="width:${q.pct}%"></div></div>
                <span class="quest-frac">${q.current}/${q.target}</span>
              </div>
            </div>
            ${!q.completed ? (q.action === 'spark'
              ? `<button type="button" class="btn btn-secondary btn-sm" data-quest-spark>${esc(q.ctaLabel)}</button>`
              : `<a class="btn btn-secondary btn-sm" href="${q.route}">${esc(q.ctaLabel)}</a>`)
              : '<span class="quest-done-mark" aria-label="Completed">Done</span>'}
          </div>
        `).join('')}
      </div>
      ${dq.chestReady ? `
        <button type="button" class="btn btn-primary chest-unwrap-btn" id="act-claim-chest">
          🎁 Unwrap Daily Sweep Chest (+100–150 XP &amp; Bonus Perk!)
        </button>
      ` : ''}
    </section>
  `;

  const sparkCardHtml = `
    <section class="activity-card spark-card">
      <div class="activity-streak">
        <span class="spark-kind-pill">✨ Daily Spark · ${esc(spark.kind)}</span>
        <button type="button" class="text-link-btn" id="act-spark-next">Next ↻</button>
      </div>
      <blockquote class="spark-quote compact">“${esc(spark.quote)}”</blockquote>
      <div class="spark-footer">
        <small>— ${esc(spark.source)}</small>
        <div style="display:flex;gap:6px">
          <button type="button" class="btn btn-secondary btn-sm" id="act-spark-card">🎨 Quote Card</button>
          <button type="button" class="btn btn-primary btn-sm" id="act-spark-done">✓ Reflect (+25 XP)</button>
        </div>
      </div>
    </section>
  `;

  const categories = ['All', 'Reading', 'Streaks', 'Discovery', 'Community'];
  const shownAch = achCategory === 'All'
    ? rw.achievements
    : rw.achievements.filter((a) => a.category === achCategory);

  const achievementsTabHtml = `
    <section class="activity-card ach-summary-bar">
      <div>
        <strong>${rw.unlockedCount} of ${rw.totalAchievements} Unlocked</strong>
        <small>${rw.secretFound}/${rw.totalSecret} secret milestones discovered · ${rw.rank.xp} total XP</small>
      </div>
      <span class="rank-level-pill">Lv ${rw.rank.level}</span>
    </section>
    <div class="chips-row wrap-chips" role="group" aria-label="Achievement categories">
      ${categories.map((c) => `<button type="button" class="chip ${achCategory === c ? 'active' : ''}" data-ach-cat="${c}">${c}</button>`).join('')}
    </div>
    <div class="activity-achievements">
      ${shownAch.map((badge, idx) => {
        const hiddenSecret = badge.secret && !badge.unlocked;
        return `
          <article class="activity-card activity-badge rarity-${badge.rarity.toLowerCase()} ${badge.unlocked ? 'unlocked' : ''} ${hiddenSecret ? 'secret-locked' : ''}">
            <div class="ach-badge-top">
              <span class="ach-rarity-pill rarity-${badge.rarity.toLowerCase()}">${hiddenSecret ? 'Secret' : badge.rarity}</span>
              <span class="ach-xp-tag">+${badge.xp} XP</span>
            </div>
            <span class="activity-badge-icon">${hiddenSecret ? '🗝️' : iconSvg(badge.icon, 24)}</span>
            <h3>${hiddenSecret ? '??? Secret Milestone' : esc(badge.title)}</h3>
            <p>${hiddenSecret ? esc(badge.secretHint) : esc(badge.desc)}</p>
            <div class="ach-prog-row">
              <div class="ach-prog-bar"><div class="ach-prog-fill" style="width:${badge.pct}%"></div></div>
              <span class="ach-prog-text">${badge.unlocked ? 'Unlocked ✓' : `${badge.current}/${badge.target}`}</span>
            </div>
            ${badge.unlocked ? `<button type="button" class="ach-share-btn" data-share-ach="${idx}">Share to Club ›</button>` : ''}
          </article>
        `;
      }).join('')}
    </div>
    ${goalSection}
  `;

  root.innerHTML = `<div class="activity-screen">
    <h1 class="home-heading">Activity</h1>
    ${playStore ? '' : `
    <div class="activity-tabs" role="group" aria-label="Activity view">
      ${['overview', 'achievements'].map((tab) => `<button type="button" data-activity-tab="${tab}" aria-pressed="${tab === selected}">${tab === 'overview' ? 'Overview' : `Achievements (${rw.unlockedCount}/${rw.totalAchievements})`}</button>`).join('')}
    </div>
    ${rankHeroHtml}
    `}

    <button type="button" class="activity-card activity-link" id="act-wrapped">
      <span><strong>${playStore ? `${year} Inkframe Wrapped` : `✨ ${year} InkFrame Wrapped`}</strong><small>${esc(computePersona(entries, complete).title)} · ${entries.length} ${entries.length === 1 ? 'item' : 'items'} · Tap to preview &amp; share</small></span><span>View ›</span>
    </button>

    ${selected === 'achievements' ? achievementsTabHtml : `
      ${playStore ? '' : questsHtml}
      ${playStore ? '' : sparkCardHtml}
      <section class="activity-card">
        <div class="activity-streak"><h3>${rw.streak ? (playStore ? `${rw.streak}-day streak` : `🔥 ${rw.streak}-day streak`) : 'Start a reading streak'}</h3><button type="button" class="btn btn-secondary btn-sm" id="act-export">Export Log</button></div>
        <p>Best: ${rw.longestStreak} ${rw.longestStreak === 1 ? 'day' : 'days'} · Active ${rw.last30} of last 30 days · Best day: ${rw.records.bestDayMinutes} min${!playStore && rw.shieldUsedYesterday ? ' · 🛡️ Shield protected yesterday!' : ''}</p>
        <hr />
        <strong>${esc(monthlyLabel)} recap · Private on-device</strong>
        <p>${minutes(month.reading + month.listening + month.watching)} total (${minutes(month.reading)} read · ${minutes(month.listening)} listen · ${minutes(month.watching)} watch) · ${monthlyFinished} finished</p>
      </section>
      <section class="activity-card">
        <div class="activity-streak"><strong>16-Week Rhythm</strong><span>${(() => { const n = rhythmDays(days, now); return `${n} active ${n === 1 ? 'day' : 'days'}`; })()}</span></div>
        <div class="activity-rhythm" aria-label="16-week activity grid">${rhythm(days)}</div>
        <small>Mon–Sun · Darker squares = more reading, listening &amp; watching</small>
      </section>
      <h2>This week</h2>
      <div class="activity-week">
        ${Object.entries(week).map(([kind, total]) => `<div class="activity-card activity-metric" data-series="${kind}"><strong>${minutes(total)}</strong><small>${kind}</small></div>`).join('')}
      </div>
      ${weekChart(days, now)}
      <section class="activity-card activity-finished"><h3>${yearly.length}</h3><strong>Finished in ${year}</strong></section>
      <div class="activity-completed">
        ${[['comics', 'Comics'], ['manga', 'Manga'], ['books', 'Books'], ['audiobooks', 'Audiobooks']].map(([kind, label]) => `
          <div class="activity-card activity-metric" data-series="${kind}"><strong>${yearly.filter((item) => item.bucket === kind).length}</strong><small>${label}</small></div>`).join('')}
      </div>
      ${goalSection}
      <h2>Journal</h2>
      ${log.length ? log.map((item) => `<div class="settings-row"><span><strong>${esc(item.title)}</strong><small>${item.finishedAt ? 'Finished' : item.abandoned ? 'Did not finish' : ''} ${item.rating ? `· ${item.rating} / 5` : ''}</small></span></div>`).join('')
        : '<p>Mark a title finished or rate it from its reading log.</p>'}
    `}
  </div>`;

  root.querySelectorAll('[data-activity-tab]').forEach((button) => {
    button.onclick = () => {
      selected = button.dataset.activityTab;
      renderActivityView(root);
      root.querySelector(`[data-activity-tab="${selected}"]`)?.focus();
    };
  });
  root.querySelector('#act-daily-goal-btn')?.addEventListener('click', () => {
    openModal({
      title: 'Daily Reading Goal',
      bodyHtml: `
        <p style="margin:0 0 12px;color:var(--muted);font-size:13.5px">Choose a comfortable daily pace. Even 1 story or 1 minute keeps your streak alive!</p>
        <div class="cards-stack">
          ${DAILY_GOAL_OPTIONS.map((m) => `
            <button type="button" class="settings-row ${rw.dailyGoalMin === m ? 'selected' : ''}" data-dg-min="${m}">
              <div>
                <div class="settings-row-title">${m} minutes / day</div>
                <div class="settings-row-sub">${m === 5 ? 'Casual · Zero-pressure daily spark' : m === 15 ? 'Steady · Recommended daily habit' : m === 30 ? 'Deep · Dedicated chapter pace' : 'Scholar · Immersion reader'}</div>
              </div>
              <span style="color:var(--accent);font-weight:700">${rw.dailyGoalMin === m ? '✓' : ''}</span>
            </button>
          `).join('')}
        </div>
      `,
      onMount(slot, close) {
        slot.querySelectorAll('[data-dg-min]').forEach((btn) => {
          btn.onclick = () => {
            updateState((s) => { s.activity.dailyGoalMinutes = Number(btn.dataset.dgMin); });
            close();
            toast(`Daily goal set to ${btn.dataset.dgMin} min/day`);
            renderActivityView(root);
          };
        });
      },
    });
  });

  root.querySelector('#act-claim-chest')?.addEventListener('click', () => {
    claimDailySweepChest();
    renderActivityView(root);
  });
  root.querySelector('[data-quest-spark]')?.addEventListener('click', () => openDailySparkModal(() => renderActivityView(root)));
  root.querySelector('#act-spark-next')?.addEventListener('click', () => { sparkOffset++; renderActivityView(root); });
  root.querySelector('#act-spark-card')?.addEventListener('click', () => {
    openQuoteCardStudio({ quote: spark.quote, source: spark.source, kind: spark.kind });
  });
  root.querySelector('#act-spark-done')?.addEventListener('click', () => {
    recordRewardEvent('spark_review');
    sparkOffset++;
    renderActivityView(root);
  });

  root.querySelectorAll('[data-ach-cat]').forEach((b) => {
    b.onclick = () => { achCategory = b.dataset.achCat; renderActivityView(root); };
  });
  root.querySelectorAll('[data-share-ach]').forEach((b) => {
    b.onclick = () => {
      const badge = shownAch[Number(b.dataset.shareAch)];
      shareToCommunityModal({
        defaultTitle: `Unlocked "${badge.title}" (${badge.rarity}) on Inkframe! 🏆`,
        defaultText: `Just unlocked the ${badge.rarity} achievement "${badge.title}" — ${badge.desc}\nCurrently Lv ${rw.rank.level} ${rw.rank.title} (${rw.rank.xp} XP · 🔥 ${rw.streak}d streak).`,
        flair: 'Achievement',
      });
    };
  });

  root.querySelector('#act-wrapped')?.addEventListener('click', () => openWrappedModal(year, entries, yearly, week, rw));
  root.querySelector('#act-goal-btn')?.addEventListener('click', () => showYearlyGoal(goal, () => renderActivityView(root)));
  root.querySelector('#act-export')?.addEventListener('click', () => {
    const text = ['# Inkframe Reading Journal', ...log.map((item) => `- ${item.title.replace(/\s+/g, ' ')}${item.finishedAt ? ' — Finished' : item.abandoned ? ' — Did not finish' : ''}${item.rating ? ` — ${item.rating}/5` : ''}`)].join('\n');
    const url = URL.createObjectURL(new Blob([text], { type: 'text/markdown' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = 'inkframe-reading-journal.md';
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  });
}

function computePersona(entries, complete) {
  const comics = localShelfFiles.comics.length;
  const books = localShelfFiles.books.length;
  const audio = localShelfFiles.audiobooks.length;
  const used = [comics > 0, books > 0, audio > 0].filter(Boolean).length;
  if (used >= 3) return { title: 'Omni-Media Archivist', sub: 'You fluidly jump between comics, books, and audio.' };
  if (comics > books && comics >= 2) return { title: 'Panel Pacing Devotee', sub: 'Visual storytelling and graphic worlds lead your shelf.' };
  if (books > comics && books >= 2) return { title: 'Midnight Page-Turner', sub: 'Deep chapters and quiet reading sessions define your year.' };
  if (audio > 0 && audio >= comics) return { title: 'Sonic Storyteller', sub: 'Narrated worlds keep you company everywhere you go.' };
  if (complete.length >= 5) return { title: 'Focused Finisher', sub: 'You turn every started work into a finished milestone.' };
  return { title: 'Rising Curator', sub: 'Your personal cross-media library is taking shape.' };
}

function openWrappedModal(year, entries, yearly, week, rw) {
  const persona = computePersona(entries, yearly);
  const weekMin = Math.floor((week.reading + week.listening + week.watching) / 60000);
  const summaryText = `✨ My ${year} InkFrame Wrapped\nPersona: ${persona.title}\nRank: Lv ${rw.rank.level} ${rw.rank.title} (${rw.rank.xp} XP)\n🔥 Streak: ${rw.streak}d (Best ${rw.longestStreak}d)\n🏆 Achievements: ${rw.unlockedCount}/${rw.totalAchievements}\n📚 Library: ${entries.length} items · ✅ Completed: ${yearly.length}`;

  openModal({
    title: `✨ ${year} InkFrame Wrapped`,
    bodyHtml: `
      <div class="wrapped-card-preview">
        <div class="wrapped-eyebrow">INKFRAME WRAPPED · ${year}</div>
        <h2 class="wrapped-persona">${esc(persona.title)}</h2>
        <p class="wrapped-sub">${esc(persona.sub)}</p>
        <div class="wrapped-grid">
          <div class="wrapped-tile"><span>READER RANK</span><strong>Lv ${rw.rank.level}</strong><small>${esc(rw.rank.title)}</small></div>
          <div class="wrapped-tile"><span>TOTAL XP</span><strong>${rw.rank.xp}</strong><small>${rw.unlockedCount}/${rw.totalAchievements} badges</small></div>
          <div class="wrapped-tile"><span>STREAK</span><strong>🔥 ${rw.streak}d</strong><small>Best ${rw.longestStreak}d</small></div>
          <div class="wrapped-tile"><span>THIS WEEK</span><strong>${weekMin}m</strong><small>${entries.length} library items</small></div>
        </div>
      </div>
      <div class="wrapped-actions">
        <button type="button" class="btn btn-primary btn-sm" id="wr-share-cm">Share to Community</button>
        <button type="button" class="btn btn-secondary btn-sm" id="wr-dl-png">Save Card PNG</button>
        <button type="button" class="btn btn-secondary btn-sm" id="wr-copy">Copy Summary</button>
      </div>
    `,
    onMount(slot, close) {
      slot.querySelector('#wr-share-cm').onclick = () => {
        close();
        shareToCommunityModal({
          defaultTitle: `My ${year} InkFrame Wrapped · ${persona.title} ✨`,
          defaultText: summaryText,
          flair: 'Achievement',
        });
      };
      slot.querySelector('#wr-copy').onclick = async () => {
        try { await navigator.clipboard.writeText(summaryText); toast('Copied Wrapped summary!'); } catch { toast('Could not copy summary.'); }
      };
      slot.querySelector('#wr-dl-png').onclick = () => {
        const cs = getComputedStyle(document.documentElement);
        const bg = cs.getPropertyValue('--bg').trim() || '#151719';
        const surface = cs.getPropertyValue('--surface').trim() || '#232629';
        const accent = cs.getPropertyValue('--accent').trim() || '#d97706';
        const ink = cs.getPropertyValue('--ink').trim() || '#f8f4eb';
        const muted = cs.getPropertyValue('--muted').trim() || '#ccc4bc';
        const canvas = document.createElement('canvas');
        canvas.width = 1080; canvas.height = 1350;
        const ctx = canvas.getContext('2d');
        ctx.fillStyle = bg; ctx.fillRect(0, 0, 1080, 1350);
        ctx.fillStyle = accent; ctx.font = 'bold 34px system-ui, sans-serif';
        ctx.fillText(`INKFRAME WRAPPED · ${year}`, 76, 140);
        ctx.fillStyle = ink; ctx.font = '900 72px system-ui, sans-serif';
        ctx.fillText(persona.title, 76, 240);
        ctx.fillStyle = muted; ctx.font = '32px system-ui, sans-serif';
        ctx.fillText(persona.sub, 76, 300);
        const tiles = [
          ['READER RANK', `Lv ${rw.rank.level} · ${rw.rank.title}`],
          ['TOTAL XP', `${rw.rank.xp} XP (${rw.unlockedCount}/${rw.totalAchievements})`],
          ['BEST STREAK', `${rw.longestStreak} days`],
          ['COMPLETED', `${yearly.length} titles in ${year}`],
        ];
        tiles.forEach(([lbl, val], i) => {
          const x = 76 + (i % 2) * 482;
          const y = 390 + Math.floor(i / 2) * 246;
          ctx.fillStyle = surface;
          ctx.beginPath(); ctx.roundRect(x, y, 446, 210, 28); ctx.fill();
          ctx.fillStyle = muted; ctx.font = 'bold 24px system-ui, sans-serif';
          ctx.fillText(lbl, x + 32, y + 66);
          ctx.fillStyle = i === 0 ? accent : ink;
          ctx.font = val.length > 14 ? '800 34px system-ui, sans-serif' : '800 54px system-ui, sans-serif';
          ctx.fillText(val, x + 32, y + 148);
        });
        ctx.fillStyle = muted; ctx.font = '28px system-ui, sans-serif';
        ctx.fillText('inkframe.dev · Offline Library + Social Community', 76, 1260);
        const link = document.createElement('a');
        link.href = canvas.toDataURL('image/png');
        link.download = `inkframe-wrapped-${year}.png`;
        link.click();
        toast('Saved Wrapped card PNG!');
      };
    },
  });
}

function weekChart(days, now) {
  const monday = shiftDay(now, -((now.getDay() + 6) % 7));
  const series = ['reading', 'listening', 'watching'];
  const week = Array.from({ length: 7 }, (_, index) => {
    const date = shiftDay(monday, index);
    const values = series.map((kind) => days[dayKey(date)]?.[kind] || 0);
    return { date, values, total: values.reduce((sum, ms) => sum + ms, 0) };
  });
  const max = Math.max(1, ...week.map((day) => day.total));
  return `<div class="activity-card activity-chart" aria-label="This week by day">
    ${week.map(({ date, values }) => {
      const day = date.toLocaleDateString(undefined, { weekday: 'short' });
      const description = series.map((kind, index) => `${minutes(values[index])} ${kind}`).join(', ');
      return `<div aria-label="${esc(day + ', ' + description)}" role="img" title="${esc(description)}">
        <div class="activity-bars" aria-hidden="true">${values.map((value, index) => value ? `
          <span data-series="${series[index]}" style="height:${value * 100 / max}%"></span>` : '').join('')}</div>
        <small aria-hidden="true">${esc(day)}</small>
      </div>`;
    }).join('')}
  </div>`;
}

function minutes(ms) {
  return `${Math.floor(ms / 60000)} min`;
}

function rhythmStart(today) {
  return shiftDay(today, -(today.getDay() + 6) % 7 - 105);
}

function rhythmDays(days, today) {
  const first = dayKey(rhythmStart(today));
  const last = dayKey(today);
  return Object.keys(days).filter((key) => key >= first && key <= last && Object.values(days[key]).some((ms) => ms > 0)).length;
}

function rhythm(days) {
  const today = new Date();
  const first = rhythmStart(today);
  return Array.from({ length: 112 }, (_, index) => {
    const day = shiftDay(first, index);
    const total = Object.values(days[dayKey(day)] || {}).reduce((sum, ms) => sum + ms, 0);
    const mins = total > 0 ? Math.max(8, Math.floor(total / 60000)) : 0;
    return `<span class="rhythm-cell ${day > today ? 'future' : ''}" style="--minutes:${Math.min(60, mins)}" title="${esc(day.toLocaleDateString())}: ${Math.floor(total / 60000)} min"></span>`;
  }).join('');
}

function showYearlyGoal(existing, repaint) {
  openModal({
    title: 'Yearly goal',
    bodyHtml: `<form class="activity-goal">
      <output for="act-range"></output><p id="act-pace"></p>
      <input type="range" aria-label="Yearly target in titles" id="act-range" min="1" max="${Math.max(100, existing)}" value="${existing || 24}" />
      <div class="activity-presets">${[12, 24, 52, 100].map((amount) => `<button class="btn btn-secondary" type="button" data-amount="${amount}">${amount}</button>`).join('')}</div>
      <label>Set an exact number<input type="number" id="act-exact" min="1" max="9999" required value="${existing || 24}" /></label>
      <div class="activity-presets">${existing ? '<button type="button" class="btn btn-secondary" id="act-clear">Clear goal</button>' : ''}<button class="btn btn-primary">Save goal</button></div>
    </form>`,
    onMount(slot, close) {
      const form = slot.querySelector('form');
      const range = slot.querySelector('#act-range');
      const exact = slot.querySelector('#act-exact');
      function set(amount) {
        range.max = String(Math.max(100, amount));
        range.value = amount;
        exact.value = amount;
        slot.querySelector('output').textContent = amount === 1 ? '1 title' : `${amount} titles`;
        slot.querySelector('#act-pace').textContent = amount < 12
          ? `One title every ${Math.round(365 / amount)} days on average`
          : amount % 12 === 0 ? `${amount / 12} per month` : `About ${(amount / 12).toFixed(1)} per month`;
      }
      function save(amount) {
        updateState((state) => { state.activity.yearlyGoal = amount; });
        close();
        repaint();
      }
      set(Number(range.value));
      range.oninput = () => set(Number(range.value));
      exact.onchange = () => { if (exact.checkValidity()) set(Number(exact.value)); };
      slot.querySelectorAll('[data-amount]').forEach((button) => { button.onclick = () => set(Number(button.dataset.amount)); });
      slot.querySelector('#act-clear')?.addEventListener('click', () => save(0));
      form.onsubmit = (event) => { event.preventDefault(); save(Number(exact.value)); };
    },
  });
}

export function editReadingLog(entry, onSave) {
  const previous = getState().activity.journal?.[entry.id] || {};
  const title = entry.name.replace(/\.[^.]+$/, '');
  openModal({
    title: 'Reading log',
    bodyHtml: `<form class="activity-goal"><strong>${esc(title)}</strong>
      <label>Status <select name="status"><option value="">In progress</option><option value="finished" ${previous.finishedAt ? 'selected' : ''}>Finished</option><option value="abandoned" ${previous.abandoned ? 'selected' : ''}>Did not finish</option></select></label>
      ${entry.bucket === 'comics' ? `<label>Format <select name="format"><option value="comics">Comic</option><option value="manga" ${previous.bucket === 'manga' ? 'selected' : ''}>Manga</option></select></label>` : ''}
      <label>Rating <select name="rating"><option value="0">Unrated</option>${[1, 2, 3, 4, 5].map((value) => `<option value="${value}" ${previous.rating === value ? 'selected' : ''}>${value} / 5</option>`).join('')}</select></label>
      <button class="btn btn-primary">Save</button></form>`,
    onMount(slot, close) {
      const form = slot.querySelector('form');
      form.onsubmit = (event) => {
        event.preventDefault();
        const status = form.elements.status.value;
        const rating = Number(form.elements.rating.value);
        updateState((state) => {
          const journal = state.activity.journal ??= {};
          if (!status && !rating) delete journal[entry.id];
          else journal[entry.id] = {
            title,
            bucket: form.elements.format?.value || entry.bucket,
            rating,
            abandoned: status === 'abandoned',
            finishedAt: status === 'finished' ? previous.finishedAt || Date.now() : null,
          };
        });
        if (status === 'finished' && !previous.finishedAt) recordRewardEvent('journal_finish');
        else if (rating > 0 && rating !== previous.rating) recordRewardEvent('journal_rate');
        close();
        onSave?.();
      };
    },
  });
}
