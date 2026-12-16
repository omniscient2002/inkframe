// Local File Shelf (EPUB/CBZ/PDF/TXT/MP3 reader) + Deep Focus Pomodoro & WebAudio Ambient Studio.
import { esc, formatClock, toast } from '../config.js';
import { openLocalFile } from '../services/localReader.js';
import { getState, updateState } from '../state.js';

// === MY SHELF (LOCAL IN-BROWSER READER) ===
const sessionFiles = [];

export function renderShelfView(root) {
  function paint() {
    root.innerHTML = `
      <div class="page-head">
        <div>
          <h1 class="page-title">My Shelf</h1>
          <p class="page-sub">100% private in-browser reader — drop any EPUB, CBZ, PDF, TXT, MD, or MP3 file.</p>
        </div>
        <label class="btn btn-primary">
          + Open Files
          <input type="file" id="shelf-file-input" multiple accept=".epub,.cbz,.zip,.pdf,.txt,.md,.mp3,.m4a,.m4b,.ogg,.wav" hidden />
        </label>
      </div>

      <div class="drop-zone" id="shelf-drop">
        <div style="font-size:28px;margin-bottom:6px">📖</div>
        <div style="font-weight:700;margin-bottom:4px">Drag &amp; drop books, comics, or audiobooks here</div>
        <div style="font-size:13px;color:var(--muted)">Processed locally on your device — never uploaded to any server.</div>
      </div>

      ${sessionFiles.length ? `
        <div class="media-grid">
          ${sessionFiles.map((f, idx) => `
            <article class="media-card">
              <div class="cover-box square"><span>📄</span></div>
              <div class="card-body">
                <h3 class="card-title">${esc(f.name)}</h3>
                <div class="card-meta">${(f.size / (1024 * 1024)).toFixed(2)} MB · Local</div>
                <div class="card-actions">
                  <button type="button" class="btn btn-primary btn-sm" data-open-local="${idx}">Open Now</button>
                </div>
              </div>
            </article>
          `).join('')}
        </div>
      ` : `<div class="loading-shell">Tip: Download a free EPUB or CBZ from <a href="#/free-library">Free Library</a> and drop it here to read right inside your browser!</div>`}
    `;

    const addFiles = (files) => {
      const arr = Array.from(files || []);
      if (!arr.length) return;
      arr.forEach((f) => sessionFiles.unshift(f));
      paint();
      openLocalFile(arr[0]);
    };

    root.querySelector('#shelf-file-input')?.addEventListener('change', (e) => addFiles(e.target.files));
    const dz = root.querySelector('#shelf-drop');
    if (dz) {
      dz.ondragover = (e) => { e.preventDefault(); dz.classList.add('over'); };
      dz.ondragleave = () => dz.classList.remove('over');
      dz.ondrop = (e) => { e.preventDefault(); dz.classList.remove('over'); addFiles(e.dataTransfer.files); };
    }
    root.querySelectorAll('[data-open-local]').forEach((b) => {
      b.onclick = () => openLocalFile(sessionFiles[Number(b.getAttribute('data-open-local'))]);
    });
  }
  paint();
}

// === DEEP FOCUS STUDIO (PERSISTENT POMODORO + SYNTHESIZED AMBIENT SOUNDS) ===
let focusEndAt = 0;
let focusRemainingSec = 25 * 60;
let focusInterval = null;
let audioCtx = null;
let noiseNode = null;
let activeAmbience = null;

const AMBIENCES = [
  { id: 'rain', label: 'Soft Rain', type: 'pink', freq: 950 },
  { id: 'brown', label: 'Deep Brown Noise', type: 'brown', freq: 320 },
  { id: 'ocean', label: 'Ocean Surf', type: 'pink', freq: 520 },
  { id: 'forest', label: 'Forest Breeze', type: 'pink', freq: 1400 },
  { id: 'library', label: 'Warm Library', type: 'brown', freq: 480 },
  { id: 'night', label: 'Midnight Calm', type: 'brown', freq: 240 },
];

function toggleAmbience(preset) {
  if (activeAmbience === preset.id) {
    try { noiseNode?.stop(); audioCtx?.close(); } catch {}
    noiseNode = null; audioCtx = null; activeAmbience = null;
    return;
  }
  try { noiseNode?.stop(); audioCtx?.close(); } catch {}
  const Ctx = window.AudioContext || window.webkitAudioContext;
  audioCtx = new Ctx();
  const len = audioCtx.sampleRate * 3;
  const buf = audioCtx.createBuffer(1, len, audioCtx.sampleRate);
  const ch = buf.getChannelData(0);
  let last = 0;
  for (let i = 0; i < len; i++) {
    const white = Math.random() * 2 - 1;
    if (preset.type === 'brown') {
      last = (last + 0.02 * white) / 1.02;
      ch[i] = last * 3.0;
    } else {
      last = 0.85 * last + 0.15 * white;
      ch[i] = last * 1.6;
    }
  }
  const src = audioCtx.createBufferSource();
  src.buffer = buf;
  src.loop = true;
  const filter = audioCtx.createBiquadFilter();
  filter.type = 'lowpass';
  filter.frequency.value = preset.freq;
  const gain = audioCtx.createGain();
  gain.gain.value = 0.22;
  src.connect(filter).connect(gain).connect(audioCtx.destination);
  src.start();
  noiseNode = src;
  activeAmbience = preset.id;
}

export function renderFocusView(root) {
  function secondsLeft() {
    if (focusEndAt > 0) return Math.max(0, Math.ceil((focusEndAt - Date.now()) / 1000));
    return focusRemainingSec;
  }

  function paint() {
    const running = focusEndAt > Date.now();
    root.innerHTML = `
      <div class="page-head">
        <div>
          <h1 class="page-title">Deep Focus Studio</h1>
          <p class="page-sub">Background-safe Pomodoro timer (never resets when switching pages) + pure ambient soundscapes.</p>
        </div>
        <span class="chip">Today: ${getState().focusMinutesToday || 0}m focused</span>
      </div>

      <div class="focus-panel">
        <div style="font-size:12.5px;font-weight:700;color:var(--accent);text-transform:uppercase;letter-spacing:1px">${running ? 'Focus Session Active' : 'Ready to Focus'}</div>
        <div class="timer-digits" id="focus-digits">${formatClock(secondsLeft())}</div>
        <div style="display:flex;justify-content:center;gap:8px;flex-wrap:wrap;margin-bottom:14px">
          <button type="button" class="btn btn-primary" id="fc-toggle">${running ? 'Pause' : 'Start Focus'}</button>
          <button type="button" class="btn btn-secondary" id="fc-reset">Reset</button>
        </div>
        <div style="display:flex;justify-content:center;gap:6px;flex-wrap:wrap">
          ${[15, 25, 45, 60].map((m) => `<button type="button" class="chip" data-fc-min="${m}">${m} min</button>`).join('')}
        </div>
      </div>

      <h3 style="font-family:var(--font-serif);margin:0 0 10px">Ambient Focus Soundscapes</h3>
      <div class="ambience-grid">
        ${AMBIENCES.map((a) => `
          <button type="button" class="ambience-card ${activeAmbience === a.id ? 'active' : ''}" data-amb="${a.id}">
            ${activeAmbience === a.id ? '🔊 ' : '○ '}${esc(a.label)}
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
            updateState((s) => { s.focusMinutesToday = (s.focusMinutesToday || 0) + 25; });
            toast('Focus session complete! Great work.');
          }
        }, 500);
      }
      paint();
    });

    root.querySelector('#fc-reset')?.addEventListener('click', () => {
      clearInterval(focusInterval);
      focusInterval = null;
      focusEndAt = 0;
      focusRemainingSec = 25 * 60;
      paint();
    });

    root.querySelectorAll('[data-fc-min]').forEach((b) => {
      b.onclick = () => {
        clearInterval(focusInterval);
        focusInterval = null;
        focusEndAt = 0;
        focusRemainingSec = Number(b.getAttribute('data-fc-min')) * 60;
        paint();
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
