import { getState, updateState } from '../state.js?v=26';

const DAY = 86400000;
const KINDS = ['reading', 'listening', 'watching'];

export function dayKey(date) {
  return [date.getFullYear(), String(date.getMonth() + 1).padStart(2, '0'), String(date.getDate()).padStart(2, '0')].join('-');
}

export function shiftDay(date, days) {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate() + days);
}

export function activitySummary(now = new Date()) {
  const days = getState().activity.days || {};
  const today = dayKey(now);
  const active = Object.keys(days).filter((key) => key <= today && KINDS.some((kind) => days[key][kind] > 0)).sort();
  const activeSet = new Set(active);
  let date = activeSet.has(today) ? now : shiftDay(now, -1);
  let streak = 0;
  while (activeSet.has(dayKey(date))) {
    streak++;
    date = shiftDay(date, -1);
  }

  let longest = 0;
  let run = 0;
  let previous = -Infinity;
  for (const key of active) {
    const day = Date.parse(key);
    run = day - previous === DAY ? run + 1 : 1;
    longest = Math.max(longest, run);
    previous = day;
  }
  const summarize = (from) => Object.fromEntries(KINDS.map((kind) => [
    kind, active.filter((key) => key >= from).reduce((sum, key) => sum + (days[key][kind] || 0), 0),
  ]));
  return {
    days, streak, longest,
    last30: active.filter((key) => key >= dayKey(shiftDay(now, -29))).length,
    week: summarize(dayKey(shiftDay(now, -((now.getDay() + 6) % 7)))),
    month: summarize(today.slice(0, 7) + '-01'),
  };
}

// Clock time follows active playback or a visible reader, independent of media seeks.
export function activityClock(kind) {
  let since = null;
  let interval;
  let pendingRewardMs = 0;
  function flush() {
    if (since === null) return;
    const duration = Math.round(performance.now() - since);
    since = performance.now();
    if (duration < 1) return;
    const end = new Date();
    const midnight = shiftDay(end, 0).getTime();
    const today = Math.min(duration, end.getTime() - midnight);
    updateState((state) => {
      const days = state.activity.days ??= {};
      for (const [date, amount] of [[end, today], [shiftDay(end, -1), duration - today]]) {
        if (amount <= 0) continue;
        const totals = days[dayKey(date)] ??= {};
        totals[kind] = (totals[kind] || 0) + amount;
      }
    });
    pendingRewardMs += duration;
    if (pendingRewardMs >= 60000) {
      const minutes = Math.floor(pendingRewardMs / 60000);
      pendingRewardMs -= minutes * 60000;
      if (minutes > 0 && typeof window !== 'undefined') {
        window.dispatchEvent(new CustomEvent('inkframe-active-minute', { detail: { minutes, kind } }));
      }
    }
  }
  function setActive(active) {
    if (active === (since !== null)) return;
    if (active) {
      since = performance.now();
      interval = setInterval(flush, 30000);
      window.addEventListener('pagehide', pause);
    } else {
      flush();
      since = null;
      clearInterval(interval);
      window.removeEventListener('pagehide', pause);
    }
  }
  function pause() { setActive(false); }
  return { setActive, pause };
}

export function observePlayback(media, kind) {
  const clock = activityClock(kind);
  const start = () => clock.setActive(true);
  const stopEvents = ['pause', 'ended', 'waiting', 'seeking', 'emptied', 'error'];
  media.addEventListener('playing', start);
  stopEvents.forEach((event) => media.addEventListener(event, clock.pause));
  const resumeSeek = () => { if (!media.paused && media.readyState >= 3) start(); };
  media.addEventListener('seeked', resumeSeek);
  window.addEventListener('pageshow', resumeSeek);
  return () => {
    clock.pause();
    media.removeEventListener('playing', start);
    stopEvents.forEach((event) => media.removeEventListener(event, clock.pause));
    media.removeEventListener('seeked', resumeSeek);
    window.removeEventListener('pageshow', resumeSeek);
  };
}

export function observeReading() {
  const clock = activityClock('reading');
  const refresh = () => clock.setActive(!document.hidden);
  document.addEventListener('visibilitychange', refresh);
  window.addEventListener('pageshow', refresh);
  refresh();
  return () => {
    clock.pause();
    document.removeEventListener('visibilitychange', refresh);
    window.removeEventListener('pageshow', refresh);
  };
}
