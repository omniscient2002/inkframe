// Deep Focus Studio (Background-safe Pomodoro + Ambient Soundscapes + Volume + XP).
import {
  activeAmbienceId,
  AMBIENT_SOUNDSCAPES,
  getAmbienceVolume,
  playAmbience,
  setAmbienceVolume,
  stopAmbience,
} from '../services/ambience.js?v=12';
import { dayKey } from '../services/activityClock.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { esc, formatClock, toast } from '../config.js';
import { iconSvg } from '../icons.js?v=23';
import { getState, updateState } from '../state.js?v=26';

let focusEndAt = 0;
let focusPlannedMin = 25;
let focusRemainingSec = 25 * 60;
let focusInterval = null;
const focusAmbience = Symbol('Focus Studio');

export function getActiveFocusTimer() {
  if (focusEndAt <= Date.now()) return null;
  const sec = Math.max(0, Math.ceil((focusEndAt - Date.now()) / 1000));
  return { remainingSec: sec, clock: formatClock(sec), plannedMin: focusPlannedMin };
}

function toggleAmbience(preset) {
  if (activeAmbienceId() === preset.id) {
    stopAmbience();
  } else if (!playAmbience(preset, focusAmbience)) {
    toast('Ambience is unavailable in this browser.');
  } else if (focusEndAt > Date.now()) {
    recordRewardEvent('focus_ambience');
  }
}

export function renderFocusView(root) {
  function secondsLeft() {
    if (focusEndAt > 0) return Math.max(0, Math.ceil((focusEndAt - Date.now()) / 1000));
    return focusRemainingSec;
  }

  function finishSession(mins) {
    const loggedMin = Math.max(1, Number(mins) || 25);
    updateState((s) => {
      s.activity.focusMinutesToday = (s.activity.focusMinutesToday || 0) + loggedMin;
      const days = (s.activity.days ??= {});
      const today = (days[dayKey(new Date())] ??= {});
      today.reading = (today.reading || 0) + loggedMin * 60_000;
    });
    recordRewardEvent('focus_complete', { amount: loggedMin });
  }

  function paint() {
    const running = focusEndAt > Date.now();
    const todayFocus = getState().activity?.focusMinutesToday || 0;
    const currentId = activeAmbienceId();
    const currentPreset = AMBIENT_SOUNDSCAPES.find((a) => a.id === currentId);
    const volPct = Math.round(getAmbienceVolume() * 100);

    root.innerHTML = `
      <div class="focus-panel">
        <div style="font-size:11.5px;font-weight:700;color:var(--accent);text-transform:uppercase;letter-spacing:0.09em">${running ? 'Focus session active' : 'Focus timer'}</div>
        <div class="timer-digits" id="focus-digits">${formatClock(secondsLeft())}</div>
        <div style="font-size:12.5px;color:var(--muted);margin-bottom:14px">${Math.max(30, focusPlannedMin * 2)} XP on completion${todayFocus > 0 ? ` · ${todayFocus}m today` : ''}</div>
        <div style="display:flex;justify-content:center;gap:8px;flex-wrap:wrap;margin-bottom:14px">
          <button type="button" class="btn btn-primary" id="fc-toggle">${iconSvg(running ? 'pause' : 'play', 15)}<span>${running ? 'Pause' : 'Start Focus'}</span></button>
          <button type="button" class="btn btn-secondary" id="fc-reset">Reset</button>
        </div>
        <div style="display:flex;justify-content:center;gap:6px;flex-wrap:wrap">
          ${[5, 15, 25, 45, 60].map((m) => `<button type="button" class="chip ${focusPlannedMin === m ? 'active' : ''}" data-fc-min="${m}">${m} min</button>`).join('')}
        </div>
      </div>

      <div class="settings-sec" style="display:flex;justify-content:space-between;align-items:center;gap:8px">
        <span>Ambient Soundscapes</span>
        ${currentPreset ? `<button type="button" class="btn btn-secondary btn-sm" id="fc-stop-amb">Stop</button>` : ''}
      </div>

      <div class="ambience-vol-row">
        <span style="display:inline-flex;align-items:center;gap:6px">${iconSvg('volume', 15)} Volume</span>
        <input type="range" id="fc-amb-vol" min="5" max="100" value="${volPct}" aria-label="Ambient sound volume" />
        <span id="fc-amb-vol-val" class="tabular">${volPct}%</span>
      </div>

      <div class="ambience-grid">
        ${AMBIENT_SOUNDSCAPES.map((a) => {
          const isOn = currentId === a.id;
          return `
            <button type="button" class="ambience-card ${isOn ? 'active' : ''}" data-amb="${a.id}" aria-pressed="${isOn}">
              <span class="amb-title" style="display:inline-flex;align-items:center;gap:6px">${iconSvg(isOn ? 'volume' : 'play', 13)}<span>${esc(a.label)}</span></span>
              <small class="amb-sub">${esc(a.subtitle)}</small>
            </button>
          `;
        }).join('')}
      </div>
    `;

    root.querySelector('#fc-toggle')?.addEventListener('click', () => {
      if (focusEndAt > Date.now()) {
        focusRemainingSec = secondsLeft();
        focusEndAt = 0;
        clearInterval(focusInterval);
        focusInterval = null;
      } else {
        const dur = secondsLeft() || focusPlannedMin * 60;
        focusEndAt = Date.now() + dur * 1000;
        if (activeAmbienceId()) recordRewardEvent('focus_ambience');
        clearInterval(focusInterval);
        focusInterval = setInterval(() => {
          const left = secondsLeft();
          const el = document.getElementById('focus-digits');
          if (el) el.textContent = formatClock(left);
          if (left <= 0) {
            clearInterval(focusInterval);
            focusInterval = null;
            focusEndAt = 0;
            focusRemainingSec = focusPlannedMin * 60;
            finishSession(focusPlannedMin);
            if (root.querySelector('#focus-digits')) paint();
          }
        }, 500);
      }
      paint();
    });

    root.querySelector('#fc-reset')?.addEventListener('click', () => {
      clearInterval(focusInterval); focusInterval = null; focusEndAt = 0; focusRemainingSec = focusPlannedMin * 60; paint();
    });
    root.querySelector('#fc-stop-amb')?.addEventListener('click', () => { stopAmbience(); paint(); });
    root.querySelector('#fc-amb-vol')?.addEventListener('input', (e) => {
      const v = Number(e.target.value);
      setAmbienceVolume(v / 100);
      const lbl = root.querySelector('#fc-amb-vol-val');
      if (lbl) lbl.textContent = `${v}%`;
    });
    root.querySelectorAll('[data-fc-min]').forEach((b) => {
      b.onclick = () => {
        clearInterval(focusInterval); focusInterval = null; focusEndAt = 0;
        focusPlannedMin = Number(b.getAttribute('data-fc-min'));
        focusRemainingSec = focusPlannedMin * 60;
        paint();
      };
    });
    root.querySelectorAll('[data-amb]').forEach((b) => {
      b.onclick = () => {
        const preset = AMBIENT_SOUNDSCAPES.find((x) => x.id === b.getAttribute('data-amb'));
        if (preset) toggleAmbience(preset);
        paint();
      };
    });
  }
  paint();
}
