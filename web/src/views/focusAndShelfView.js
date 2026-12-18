// Deep Focus Studio (Background-safe Pomodoro + 12 Ambient Soundscapes matching Android FocusStudioActivity).
import { activeAmbienceId, playAmbience, stopAmbience } from '../services/ambience.js';
import { esc, formatClock, toast } from '../config.js';
import { getState, updateState } from '../state.js?v=3';

let focusEndAt = 0;
let focusRemainingSec = 25 * 60;
let focusInterval = null;
const focusAmbience = Symbol('Focus Studio');

const AMBIENCES = [
  { id: 'rain', label: 'Soft Rain', type: 'pink', freq: 950 },
  { id: 'thunder', label: 'Distant Thunder', type: 'brown', freq: 210 },
  { id: 'ocean', label: 'Ocean Waves', type: 'pink', freq: 520 },
  { id: 'stream', label: 'Forest Stream', type: 'pink', freq: 1350 },
  { id: 'wind', label: 'Mountain Wind', type: 'pink', freq: 740 },
  { id: 'fireplace', label: 'Cozy Fireplace', type: 'brown', freq: 410 },
  { id: 'night', label: 'Night Crickets', type: 'pink', freq: 1800 },
  { id: 'cafe', label: 'Coffee Shop Murmur', type: 'brown', freq: 560 },
  { id: 'library', label: 'Quiet Library', type: 'brown', freq: 340 },
  { id: 'train', label: 'Night Train', type: 'brown', freq: 260 },
  { id: 'brown', label: 'Deep Brown Noise', type: 'brown', freq: 300 },
  { id: 'pink', label: 'Warm Pink Noise', type: 'pink', freq: 1100 },
];

function toggleAmbience(preset) {
  if (activeAmbienceId() === preset.id) stopAmbience();
  else if (!playAmbience(preset, focusAmbience)) toast('Ambience is unavailable in this browser.');
}

export function renderFocusView(root) {
  function secondsLeft() {
    if (focusEndAt > 0) return Math.max(0, Math.ceil((focusEndAt - Date.now()) / 1000));
    return focusRemainingSec;
  }

  function paint() {
    const running = focusEndAt > Date.now();
    root.innerHTML = `
      <div class="focus-panel">
        <div style="font-size:12px;font-weight:700;color:var(--accent);text-transform:uppercase;letter-spacing:1px">${running ? 'Focus Active · Runs in Background' : 'Deep Focus Timer'}</div>
        <div class="timer-digits" id="focus-digits">${formatClock(secondsLeft())}</div>
        <div style="display:flex;justify-content:center;gap:8px;flex-wrap:wrap;margin-bottom:12px">
          <button type="button" class="btn btn-primary" id="fc-toggle">${running ? 'Pause' : 'Start Focus'}</button>
          <button type="button" class="btn btn-secondary" id="fc-reset">Reset</button>
        </div>
        <div style="display:flex;justify-content:center;gap:6px;flex-wrap:wrap">
          ${[15, 25, 45, 60].map((m) => `<button type="button" class="chip" data-fc-min="${m}">${m} min</button>`).join('')}
        </div>
      </div>

      <div class="settings-sec">Ambient Focus Sounds (12)</div>
      <div class="ambience-grid">
        ${AMBIENCES.map((a) => `
          <button type="button" class="ambience-card ${activeAmbienceId() === a.id ? 'active' : ''}" data-amb="${a.id}">
            ${activeAmbienceId() === a.id ? '🔊 ' : '○ '}${esc(a.label)}
          </button>
        `).join('')}
      </div>
    `;

    root.querySelector('#fc-toggle')?.addEventListener('click', () => {
      if (focusEndAt > Date.now()) {
        focusRemainingSec = secondsLeft();
        focusEndAt = 0;
        clearInterval(focusInterval);
        focusInterval = null;
      } else {
        const dur = secondsLeft() || 25 * 60;
        focusEndAt = Date.now() + dur * 1000;
        clearInterval(focusInterval);
        focusInterval = setInterval(() => {
          const left = secondsLeft();
          const el = document.getElementById('focus-digits');
          if (el) el.textContent = formatClock(left);
          if (left <= 0) {
            clearInterval(focusInterval);
            focusInterval = null;
            focusEndAt = 0;
            focusRemainingSec = 25 * 60;
            updateState((s) => { s.activity.focusMinutesToday = (s.activity.focusMinutesToday || 0) + 25; });
            toast('Focus session complete!');
          }
        }, 500);
      }
      paint();
    });

    root.querySelector('#fc-reset')?.addEventListener('click', () => {
      clearInterval(focusInterval); focusInterval = null; focusEndAt = 0; focusRemainingSec = 25 * 60; paint();
    });
    root.querySelectorAll('[data-fc-min]').forEach((b) => {
      b.onclick = () => {
        clearInterval(focusInterval); focusInterval = null; focusEndAt = 0;
        focusRemainingSec = Number(b.getAttribute('data-fc-min')) * 60; paint();
      };
    });
    root.querySelectorAll('[data-amb]').forEach((b) => {
      b.onclick = () => {
        const preset = AMBIENCES.find((x) => x.id === b.getAttribute('data-amb'));
        if (preset) toggleAmbience(preset);
        paint();
      };
    });
  }
  paint();
}
