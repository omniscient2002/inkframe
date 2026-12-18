import { esc, openModal } from '../config.js';
import { activitySummary, dayKey, shiftDay } from '../services/activityClock.js';
import { iconSvg } from '../icons.js?v=3';
import { getState, localShelfFiles, updateState } from '../state.js?v=3';

let selected = 'overview';

export function renderActivityView(root) {
  const { activity, notes } = getState();
  const { days, streak, longest, last30, week, month } = activitySummary();
  const now = new Date();
  const monthlyLabel = now.toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
  const entries = Object.values(localShelfFiles).flat();
  const year = new Date().getFullYear();
  const log = Object.values(activity.journal || {});
  const complete = log.filter((item) => item.finishedAt);
  const yearly = complete.filter((item) => new Date(item.finishedAt).getFullYear() === year);
  const goal = activity.yearlyGoal || 0;
  const monthlyFinished = yearly.filter((item) => new Date(item.finishedAt).getMonth() === now.getMonth()).length;
  const kinds = Object.values(localShelfFiles).filter((items) => items.length).length + Number(notes.length > 0);
  const achievements = [
    ['pages', 'First Graphic Novel', 'Finish one comic or manga volume.', complete.some((item) => ['comics', 'manga'].includes(item.bucket))],
    ['book', 'Bookworm', 'Finish five books.', complete.filter((item) => item.bucket === 'books').length >= 5],
    ['headphones', 'Audio Explorer', 'Finish five audiobooks.', complete.filter((item) => item.bucket === 'audiobooks').length >= 5],
    ['journal', 'Consistent Habit', 'Keep a 3-day reading or listening streak.', longest >= 3],
    ['focus', 'Dedicated Week', 'Reach a 7-day active streak.', longest >= 7],
    ['pages', 'Omni-Media Curator', 'Collect titles across 3 or more media types.', kinds >= 3],
    ['notes', 'Thoughtful Critic', 'Rate 3 titles in your reading journal.', log.filter((item) => item.rating > 0).length >= 3],
    ['book', 'Yearly Goal', 'Reach your yearly reading goal.', goal > 0 && yearly.length >= goal],
  ];
  const goalSection = `
    <h2>Yearly goal</h2>
    <button type="button" class="settings-row" id="act-goal-btn">
      <span><strong>${goal ? `${yearly.length} of ${goal} finished` : 'Set a yearly goal'}</strong>
      <small>${goal ? 'Tap to edit goal' : 'Choose how many titles you’d like to finish.'}</small></span><span>›</span>
    </button>
    ${goal ? `<progress aria-label="Yearly reading goal" value="${Math.min(goal, yearly.length)}" max="${goal}"></progress>` : ''}`;
  root.innerHTML = `<div class="activity-screen">
    <h1 class="home-heading">Activity</h1>
    <div class="activity-tabs" role="group" aria-label="Activity view">
      ${['overview','achievements'].map((tab) => `<button type="button" data-activity-tab="${tab}" aria-pressed="${tab === selected}">${tab === 'overview' ? 'Overview' : 'Achievements'}</button>`).join('')}
    </div>
    <button type="button" class="activity-card activity-link" id="act-wrapped">
      <span><strong>✨ ${year} InkFrame Wrapped</strong><small>${entries.length} items · Tap to preview</small></span><span>View ›</span>
    </button>
    ${selected === 'achievements' ? `
      <h2>Achievements</h2>
      <div class="activity-achievements">${achievements.map(([icon, name, description, unlocked]) => `
        <article class="activity-card activity-badge ${unlocked ? 'unlocked' : ''}">
          <span class="activity-badge-icon">${iconSvg(icon, 24)}</span><h3>${name}</h3><p>${description}</p><small>${unlocked ? 'Unlocked' : 'Locked'}</small>
        </article>`).join('')}</div>
      ${goalSection}` : `
      <section class="activity-card">
        <div class="activity-streak"><h3>${streak ? `${streak}-day reading streak` : 'Start a reading streak'}</h3><button type="button" class="btn btn-secondary btn-sm" id="act-export">Export Log</button></div>
        <p>Best: ${longest} days · Active ${last30} of last 30 days</p>
        <hr />
        <strong>${esc(monthlyLabel)} recap · Private on-device</strong>
        <p>${minutes(month.reading + month.listening + month.watching)} total (${minutes(month.reading)} read · ${minutes(month.listening)} listen · ${minutes(month.watching)} watch) · ${monthlyFinished} finished</p>
      </section>
      <section class="activity-card">
        <div class="activity-streak"><strong>16-Week Rhythm</strong><span>${rhythmDays(days, now)} active days</span></div>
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
        ${[['comics','Comics'], ['manga','Manga'], ['books','Books'], ['audiobooks','Audiobooks']].map(([kind, label]) => `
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
      root.querySelector(`[data-activity-tab="${selected}"]`).focus();
    };
  });
  root.querySelector('#act-wrapped').onclick = () => openModal({
    title: `${year} InkFrame Wrapped`,
    bodyHtml: `<div class="activity-card"><h3>${entries.length} items in your library</h3><p>${yearly.length} titles finished this year</p><p>${kinds} media types collected</p></div>`,
  });
  root.querySelector('#act-goal-btn').onclick = () => showYearlyGoal(goal, () => renderActivityView(root));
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
    ${week.map(({date, values}) => {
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
  return Array.from({length:112}, (_, index) => {
    const day = shiftDay(first, index);
    const total = Object.values(days[dayKey(day)] || {}).reduce((sum, ms) => sum + ms, 0);
    const minutes = total > 0 ? Math.max(8, Math.floor(total / 60000)) : 0;
    return `<span class="rhythm-cell ${day > today ? 'future' : ''}" style="--minutes:${Math.min(60, minutes)}" title="${esc(day.toLocaleDateString())}: ${Math.floor(total / 60000)} min"></span>`;
  }).join('');
}

function showYearlyGoal(existing, repaint) {
  openModal({
    title: 'Yearly goal',
    bodyHtml: `<form class="activity-goal">
      <output for="act-range"></output><p id="act-pace"></p>
      <input type="range" aria-label="Yearly target in titles" id="act-range" min="1" max="${Math.max(100, existing)}" value="${existing || 24}" />
      <div class="activity-presets">${[12,24,52,100].map((amount) => `<button class="btn btn-secondary" type="button" data-amount="${amount}">${amount}</button>`).join('')}</div>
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
      <label>Rating <select name="rating"><option value="0">Unrated</option>${[1,2,3,4,5].map((value) => `<option value="${value}" ${previous.rating === value ? 'selected' : ''}>${value} / 5</option>`).join('')}</select></label>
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
          else journal[entry.id] = { title, bucket: form.elements.format?.value || entry.bucket, rating, abandoned: status === 'abandoned',
            finishedAt: status === 'finished' ? previous.finishedAt || Date.now() : null };
        });
        close();
        onSave?.();
      };
    },
  });
}
