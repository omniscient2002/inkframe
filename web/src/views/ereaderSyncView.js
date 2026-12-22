// Universal eReader Auto-Delivery & Smart Queue Manager:
// Manage synced books individually (Remove from Queue without wiping Kobo, Clear Queue, Delete from Device,
// Sync Mode: New Books Only / All Offline / Manual Only — zero unnecessary double-sync!).
import { esc, formatBytes, getApiBaseUrl, openModal, toast } from '../config.js';
import { fetchSyncProgress, pushSyncProgress } from '../services/api.js?v=3';
import {
  clearEreaderQueue,
  EREADER_ACCEPT_ATTR,
  emailBookToEreader,
  fetchEreaderStatus,
  getAllOfflineEreaderEntries,
  getEreaderPrefs,
  removeEreaderBook,
  saveEreaderConfig,
  setOfflineEntrySkipped,
  syncAllOfflineBooksToEreaders,
  uploadLocalBookToEreaders,
} from '../services/ereaderSync.js?v=17';
import { setTopbarAddAction } from '../services/navigation.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { deleteLocalFile, registerLocalFile } from '../state.js?v=3';

const DEVICE_GUIDES = [
  { id: 'kobo-clara-bw', label: 'Kobo (Clara BW & All)', badge: 'Full Wi-Fi Sync' },
  { id: 'kindle', label: 'Kindle', badge: 'Email + Browser' },
  { id: 'pocketbook', label: 'PocketBook', badge: 'Email + OPDS' },
  { id: 'koreader-boox', label: 'KOReader & Boox', badge: 'OPDS + KoSync' },
  { id: 'other', label: 'Any eReader', badge: 'No-USB Inbox' },
];

const SYNC_MODES = [
  { id: 'new_only', label: 'New Books Only', desc: 'Auto-syncs ONLY newly added books. Previous books are never double-synced.' },
  { id: 'all', label: 'All Offline Books', desc: 'Automatically mirrors all non-skipped offline books on this device.' },
  { id: 'manual', label: 'Manual Only', desc: 'Nothing auto-syncs — send only the exact book(s) you tap.' },
];

function copyText(text, label) {
  if (navigator.clipboard?.writeText) {
    navigator.clipboard.writeText(text).then(() => toast(`Copied ${label}!`)).catch(() => toast(text));
  } else {
    toast(text);
  }
}

export function renderEreaderSyncView(root) {
  const mountHash = window.location.hash;
  let activeTab = 'devices'; // 'devices' | 'progress'
  let selectedDevice = getEreaderPrefs().selectedDevice || 'kobo-clara-bw';
  let status = null;
  let progressRecords = null;
  let loadError = '';
  let syncingAllLabel = '';

  function openLogProgressModal() {
    openModal({
      title: 'Log Reading Progress',
      bodyHtml: `
        <form class="cm-form" id="sync-push-form">
          <label>Book or Comic title<input name="title" required maxlength="100" placeholder="e.g. Dune, Planetes Vol. 1" /></label>
          <div class="cm-two-col">
            <label>Progress (%)<input name="pct" type="number" min="0" max="100" value="25" required /></label>
            <label>Chapter / Page<input name="locator" maxlength="80" placeholder="Chapter 5 · p. 94" /></label>
          </div>
          <div style="display:flex;justify-content:flex-end;gap:8px">
            <button type="button" class="btn btn-secondary btn-sm" id="sp-cancel">Cancel</button>
            <button type="submit" class="btn btn-primary btn-sm" id="sp-save">Sync Now (+15 XP)</button>
          </div>
        </form>
      `,
      onMount(slot, close) {
        slot.querySelector('#sp-cancel').onclick = close;
        slot.querySelector('#sync-push-form').onsubmit = async (e) => {
          e.preventDefault();
          const btn = slot.querySelector('#sp-save');
          btn.disabled = true;
          try {
            const title = e.target.elements.title.value.trim();
            const pct = Math.max(0, Math.min(100, Number(e.target.elements.pct.value) || 0)) / 100;
            const locator = e.target.elements.locator.value.trim();
            const doc = title.toLowerCase().replace(/[^a-z0-9]+/g, '-').slice(0, 48) || `doc-${Date.now()}`;
            await pushSyncProgress({ document: doc, title, percentage: pct, locator, device: 'Inkframe Web' });
            recordRewardEvent('bookmark', { xpOverride: 15 });
            toast(`Synced “${title}” (${Math.round(pct * 100)}%)!`);
            close();
            loadAll();
          } catch (err) {
            toast(err.message || 'Sync failed.');
            btn.disabled = false;
          }
        };
      },
    });
  }

  function triggerBookUploadPicker() {
    root.querySelector('#er-upload-input')?.click();
  }

  function renderDeviceInstructions(st) {
    const base = getApiBaseUrl();
    const koboConf = st?.koboConfBlock || `[OneStoreServices]\napi_endpoint=${base}/kobo/inkframe-sync-token`;
    const opdsUrl = st?.opdsUrl || `${base}/opds`;
    const kosyncUrl = st?.kosyncUrl || `${base}/kosync`;
    const inboxUrl = st?.inboxUrl || `${base}/ereader`;
    const pairCode = st?.pairCode || 'K7M4';
    const sender = st?.senderEmail || 'delivery@inkframe.app';

    if (selectedDevice === 'kobo-clara-bw') {
      return `
        <div class="ereader-guide-card">
          <div class="ereader-guide-head">
            <strong>Kobo Clara BW &amp; All Kobo eReaders</strong>
            <span class="ereader-pill-ok">Free · No Kobo Plus Required</span>
          </div>
          <p class="ereader-note">
            Two wireless ways to sync your chosen offline books (EPUB, PDF, CBZ, FB2, DOCX, HTML, RTF, TXT, MD — PDFs &amp; docs auto-convert to crisp Kobo EPUB3) onto your <strong>Kobo Clara BW</strong>:
          </p>

          <div class="ereader-method">
            <div class="ereader-method-title">Method 1 · Automatic Wi-Fi Sync (Books, Covers &amp; Two-Way Progress)</div>
            <ol class="ereader-steps">
              <li>Connect your Kobo Clara BW via USB once and open <code>.kobo/Kobo/Kobo eReader.conf</code>.</li>
              <li>Under <code>[OneStoreServices]</code>, set <code>api_endpoint</code> to the line below, save, and safely eject:</li>
            </ol>
            <pre class="ereader-code" id="er-kobo-conf">${esc(koboConf)}</pre>
            <div class="card-actions">
              <button type="button" class="btn btn-primary btn-sm" id="er-copy-kobo">Copy Kobo Config</button>
              <button type="button" class="btn btn-secondary btn-sm" id="er-copy-opds-inline">Copy OPDS (KOReader)</button>
            </div>
            <p class="ereader-tiny">Tip: Tap <strong>Clear Queue</strong> before adding a single new book if you only want that one book in the active sync queue (already-downloaded books on your Kobo stay safe!).</p>
          </div>

          <div class="ereader-method">
            <div class="ereader-method-title">Method 2 · Zero-USB Wireless Browser (Works Right Now!)</div>
            <p class="ereader-tiny">On your Kobo Clara BW, open <strong>More → Beta Features → Web Browser</strong> and visit:</p>
            <div class="ereader-url-row">
              <code>${esc(inboxUrl)}</code>
              <span class="ereader-code-badge">Code: ${esc(pairCode)}</span>
            </div>
            <div class="card-actions" style="margin-top:8px">
              <button type="button" class="btn btn-secondary btn-sm" id="er-copy-inbox">Copy Inbox URL</button>
              <a class="btn btn-secondary btn-sm" href="${esc(inboxUrl)}" target="_blank" rel="noopener">Preview E-Ink Inbox ›</a>
              <button type="button" class="btn btn-secondary btn-sm" id="er-regen-code">New Code</button>
            </div>
          </div>
        </div>
      `;
    }

    if (selectedDevice === 'kindle') {
      return `
        <div class="ereader-guide-card">
          <div class="ereader-guide-head">
            <strong>Amazon Kindle (All Paperwhite, Scribe, Colorsoft &amp; Apps)</strong>
            <span class="ereader-pill-ok">${st?.emailRelayConfigured ? 'Auto-Relay Active' : 'Email + Browser Ready'}</span>
          </div>
          <form class="cm-form" id="er-kindle-form" style="margin:8px 0 10px">
            <label>Your Send-to-Kindle Email Address
              <div style="display:flex;gap:8px;margin-top:4px">
                <input class="input" type="email" name="kindleEmail" value="${esc(st?.kindleEmail || '')}" placeholder="yourname@kindle.com" />
                <button type="submit" class="btn btn-primary btn-sm">Save</button>
              </div>
            </label>
          </form>
          <ol class="ereader-steps">
            <li>In Amazon’s <strong>Manage Your Content &amp; Devices → Preferences → Personal Document Settings</strong>, add <code>${esc(sender)}</code> to your <em>Approved Personal Document E-mail List</em>.</li>
            <li>Send any queued offline book up to <strong>50 MB</strong> directly over Wi-Fi, or open <code>${esc(inboxUrl)}</code> in Kindle’s Web Browser (Code: <strong>${esc(pairCode)}</strong>).</li>
          </ol>
          <div class="card-actions">
            <button type="button" class="btn btn-secondary btn-sm" id="er-copy-sender">Copy ${esc(sender)}</button>
            <button type="button" class="btn btn-secondary btn-sm" id="er-copy-inbox">Copy Inbox URL</button>
          </div>
        </div>
      `;
    }

    if (selectedDevice === 'pocketbook') {
      return `
        <div class="ereader-guide-card">
          <div class="ereader-guide-head">
            <strong>PocketBook eReaders (Era, Verse, InkPad &amp; All Models)</strong>
            <span class="ereader-pill-ok">Email + OPDS + Browser</span>
          </div>
          <form class="cm-form" id="er-pb-form" style="margin:8px 0 10px">
            <label>Your Send-to-PocketBook Email Address
              <div style="display:flex;gap:8px;margin-top:4px">
                <input class="input" type="email" name="pocketbookEmail" value="${esc(st?.pocketbookEmail || '')}" placeholder="yourname@pbsync.com" />
                <button type="submit" class="btn btn-primary btn-sm">Save</button>
              </div>
            </label>
          </form>
          <p class="ereader-tiny">Approve <code>${esc(sender)}</code> once when PocketBook confirms, OR add Inkframe’s OPDS catalog inside PocketBook Reader:</p>
          <div class="ereader-url-row"><code>${esc(opdsUrl)}</code></div>
          <div class="card-actions" style="margin-top:8px">
            <button type="button" class="btn btn-primary btn-sm" id="er-copy-opds-inline">Copy OPDS URL</button>
            <button type="button" class="btn btn-secondary btn-sm" id="er-copy-inbox">Copy Inbox URL</button>
          </div>
        </div>
      `;
    }

    if (selectedDevice === 'koreader-boox') {
      return `
        <div class="ereader-guide-card">
          <div class="ereader-guide-head">
            <strong>KOReader, Onyx Boox, Meebook, Moon+ &amp; Open eReaders</strong>
            <span class="ereader-pill-ok">OPDS 1.2 + KoSync</span>
          </div>
          <p class="ereader-note">
            <strong>Onyx Boox / Meebook / Bigme (Android E-Ink):</strong> Install Inkframe Android directly, OR browse your eReader sync queue via OPDS in NeoReader / KOReader / Moon+!
          </p>
          <div class="ereader-method">
            <div class="ereader-method-title">1. OPDS 1.2 Book Catalog</div>
            <div class="ereader-url-row"><code>${esc(opdsUrl)}</code></div>
            <div class="card-actions" style="margin-top:6px">
              <button type="button" class="btn btn-primary btn-sm" id="er-copy-opds-inline">Copy OPDS URL</button>
              <a class="btn btn-secondary btn-sm" href="${esc(opdsUrl)}" target="_blank" rel="noopener">Inspect XML ›</a>
            </div>
          </div>
          <div class="ereader-method">
            <div class="ereader-method-title">2. KoSync Server (Two-Way Progress)</div>
            <div class="ereader-url-row"><code>${esc(kosyncUrl)}</code></div>
            <div class="card-actions" style="margin-top:6px">
              <button type="button" class="btn btn-secondary btn-sm" id="er-copy-kosync">Copy KoSync URL</button>
            </div>
          </div>
        </div>
      `;
    }

    return `
      <div class="ereader-guide-card">
        <div class="ereader-guide-head">
          <strong>reMarkable, Tolino, Apple Books, Nook &amp; Any Wi-Fi eReader</strong>
          <span class="ereader-pill-ok">Universal Zero-Cable Delivery</span>
        </div>
        <p class="ereader-note">
          Works on <strong>every eReader or tablet with a web browser</strong> — high-contrast black-on-white e-ink layout with direct DRM-free EPUB &amp; PDF downloads up to 50 MB.
        </p>
        <div class="ereader-url-row">
          <code>${esc(inboxUrl)}</code>
          <span class="ereader-code-badge">Code: ${esc(pairCode)}</span>
        </div>
        <div class="card-actions" style="margin-top:10px">
          <button type="button" class="btn btn-primary btn-sm" id="er-copy-inbox">Copy Inbox URL</button>
          <a class="btn btn-secondary btn-sm" href="${esc(inboxUrl)}" target="_blank" rel="noopener">Open E-Ink Inbox ›</a>
          <button type="button" class="btn btn-secondary btn-sm" id="er-copy-opds-inline">Copy OPDS URL</button>
        </div>
      </div>
    `;
  }

  function paint() {
    const base = getApiBaseUrl();
    const prefs = getEreaderPrefs();
    const syncMode = status?.syncMode && ['new_only', 'all', 'manual'].includes(status.syncMode) ? status.syncMode : prefs.syncMode;
    const modeInfo = SYNC_MODES.find((m) => m.id === syncMode) || SYNC_MODES[0];
    const books = status?.books || [];
    const pairCode = status?.pairCode || 'K7M4';
    const offlineEntries = getAllOfflineEreaderEntries();
    const pendingUnsynced = offlineEntries.filter((x) => !x.synced && !x.skipped).length;

    setTopbarAddAction(activeTab === 'devices' ? triggerBookUploadPicker : openLogProgressModal);

    root.innerHTML = `
      <div class="detail-page">
        <div class="tabs-row" style="margin-bottom:12px">
          <button type="button" class="tab-btn ${activeTab === 'devices' ? 'active' : ''}" data-er-tab="devices">eReader Sync Queue (${books.length})</button>
          <button type="button" class="tab-btn ${activeTab === 'progress' ? 'active' : ''}" data-er-tab="progress">Reading Progress</button>
        </div>

        ${activeTab === 'devices' ? `
          <section class="ereader-hero">
            <div class="ereader-hero-row">
              <div>
                <div class="ereader-hero-title">Manage eReader Book Sync</div>
                <div class="ereader-hero-sub">${esc(modeInfo.desc)}</div>
              </div>
            </div>
            <div class="chips-row wrap-chips" style="margin:0;padding:0">
              ${SYNC_MODES.map((m) => `
                <button type="button" class="chip ${syncMode === m.id ? 'active' : ''}" data-er-mode="${m.id}">
                  ${syncMode === m.id ? '✓ ' : ''}${esc(m.label)}
                </button>
              `).join('')}
            </div>
            <div class="ereader-stats-strip">
              <span>📚 ${books.length} in active sync queue</span>
              <span>💾 ${offlineEntries.length} offline on device</span>
              <span>🔑 Code: <strong>${esc(pairCode)}</strong></span>
              <span>📦 Up to ${status?.maxUploadMb || 50} MB/book</span>
            </div>
          </section>

          <section class="ereader-guide-card" style="margin-bottom:14px">
            <div class="ereader-guide-head">
              <strong>Active eReader Sync Queue (${books.length})</strong>
              <div style="display:flex;gap:6px;flex-wrap:wrap">
                <button type="button" class="btn btn-primary btn-sm" id="er-upload-btn">+ Sync New Book</button>
                ${books.length ? `<button type="button" class="btn btn-secondary btn-sm" id="er-clear-queue">Clear Queue</button>` : ''}
              </div>
            </div>
            <p class="ereader-tiny">
              Only the books listed below sync when you tap <strong>Sync (↻)</strong> on your Kobo Clara BW (or open OPDS / Inbox). Removing a book from the queue stops it from double-syncing while <strong>keeping your downloaded copy safe on your Kobo</strong>.
            </p>
            <input type="file" id="er-upload-input" accept="${EREADER_ACCEPT_ATTR}" multiple hidden />

            ${loadError && !status ? `<div class="loading-shell">Could not reach Inkframe sync server (${esc(loadError)}).</div>` : ''}
            ${!status && !loadError ? '<div class="loading-shell">Loading your active eReader queue…</div>' : ''}
            ${status && books.length === 0 ? '<div class="loading-shell">Sync queue is clean! Tap <strong>+ Sync New Book</strong> above (or <strong>Send Only This</strong> on any offline book below) to sync just that single book.</div>' : ''}
            <div class="cards-stack">
              ${books.map((b) => `
                <article class="media-card">
                  <div class="cover-box" style="background:linear-gradient(135deg,var(--books),#1f2937)">
                    <span>📖</span>
                    ${b.coverUrl ? `<img src="${esc(b.coverUrl)}" alt="" loading="lazy" onerror="this.remove()" />` : ''}
                  </div>
                  <div class="card-body">
                    <h3 class="card-title">${esc(b.title)}</h3>
                    <div class="card-author">${esc(b.author || 'Inkframe Library')}</div>
                    <div class="card-meta">
                      ${esc((b.format || 'epub').toUpperCase())}${b.sizeBytes ? ` · ${formatBytes(b.sizeBytes)}` : ''}${b.koboReady ? ' · ✓ Kobo Wi-Fi Ready' : ''}
                    </div>
                    <div class="card-actions">
                      <button type="button" class="btn btn-secondary btn-sm" data-er-rm="${esc(b.uuid)}" data-er-rm-mode="queue" title="Remove from sync queue — keeps downloaded book on Kobo">Remove from Queue</button>
                      <a class="btn btn-primary btn-sm" href="${esc(b.downloadUrl)}" download>Download</a>
                      ${((b.format || 'epub') === 'epub' || b.koboReady) ? `<a class="btn btn-secondary btn-sm" href="${esc(b.kepubDownloadUrl)}" download>KEPUB</a>` : ''}
                      ${status?.kindleEmail ? `<button type="button" class="btn btn-secondary btn-sm" data-er-email="${esc(b.uuid)}" data-er-target="kindle">📧 Kindle</button>` : ''}
                      ${status?.pocketbookEmail ? `<button type="button" class="btn btn-secondary btn-sm" data-er-email="${esc(b.uuid)}" data-er-target="pocketbook">📧 PocketBook</button>` : ''}
                      <button type="button" class="btn btn-secondary btn-sm" data-er-rm="${esc(b.uuid)}" data-er-rm-mode="device" title="Also remove this book from your Kobo on next sync">Delete from Kobo</button>
                    </div>
                  </div>
                </article>
              `).join('')}
            </div>
          </section>

          <section class="ereader-guide-card" style="margin-bottom:14px">
            <div class="ereader-guide-head">
              <strong>Your Offline Books on This Device (${offlineEntries.length})</strong>
              <div style="display:flex;gap:6px;flex-wrap:wrap">
                ${pendingUnsynced > 0 ? `<button type="button" class="btn btn-primary btn-sm" id="er-sync-pending" ${syncingAllLabel ? 'disabled' : ''}>${esc(syncingAllLabel || `Sync ${pendingUnsynced} Pending`)}</button>` : ''}
                <a class="btn btn-secondary btn-sm" href="#/free-library?tab=books">+ Free Classics</a>
              </div>
            </div>
            <p class="ereader-tiny">
              Pick any single book to send by itself, mark old books as <strong>Skipped</strong> so they never double-sync, or <strong>Delete</strong> local copies you no longer need.
            </p>
            ${offlineEntries.length ? `
              <div class="cards-stack" style="margin-top:4px">
                ${offlineEntries.map((item, idx) => `
                  <div class="settings-row" style="padding:10px 11px;flex-direction:column;align-items:stretch;gap:8px">
                    <div style="min-width:0">
                      <div class="settings-row-title">${esc(item.title)}</div>
                      <div class="settings-row-sub">
                        ${esc((item.entry.ext || 'book').toUpperCase())} · ${formatBytes(item.entry.size || item.entry.file?.size || 0)}
                        · ${item.synced ? '✓ In Sync Queue' : (item.skipped ? '⊘ Skipped (won’t re-sync)' : 'Offline on device')}
                      </div>
                    </div>
                    <div class="card-actions" style="margin:0">
                      <button type="button" class="btn ${item.synced ? 'btn-secondary' : 'btn-primary'} btn-sm" data-er-push-offline="${idx}">
                        ${item.synced ? 'Send Again' : 'Send Only This'}
                      </button>
                      <button type="button" class="btn btn-secondary btn-sm" data-er-skip-offline="${idx}">
                        ${item.skipped ? 'Include in Sync' : 'Skip Auto-Sync'}
                      </button>
                      <button type="button" class="btn btn-secondary btn-sm" data-er-del-local="${idx}">Delete</button>
                    </div>
                  </div>
                `).join('')}
              </div>
            ` : `<p class="ereader-tiny" style="opacity:0.85">No offline books saved on this device yet. Tap <strong>+ Sync New Book</strong> above to pick any offline book!</p>`}
          </section>

          <div class="settings-sec">eReader Setup Guides</div>
          <div class="chips-row wrap-chips" style="margin:0 0 10px">
            ${DEVICE_GUIDES.map((d) => `
              <button type="button" class="chip ${selectedDevice === d.id ? 'active' : ''}" data-er-dev="${d.id}">
                ${esc(d.label)}
              </button>
            `).join('')}
          </div>

          ${renderDeviceInstructions(status)}
        ` : `
          <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;margin-bottom:10px;flex-wrap:wrap">
            <p style="margin:0;font-size:13px;color:var(--muted)">Two-way reading progress synced across Inkframe Web, Android, Kobo Clara BW &amp; KOReader.</p>
            <button type="button" class="btn btn-primary btn-sm" id="er-log-prog-btn">+ Log Progress</button>
          </div>
          <div class="cards-stack">
            ${progressRecords === null ? '<div class="loading-shell">Loading synced reading progress…</div>'
              : progressRecords.length === 0 ? '<div class="loading-shell">No synced reading progress yet. Tap + Log Progress above!</div>'
              : progressRecords.map((rec) => {
                const pct = Math.round((Number(rec.percentage) || 0) * 100);
                return `
                  <article class="post-card" style="padding:12px;margin-bottom:0">
                    <div style="display:flex;justify-content:space-between;align-items:center;gap:8px">
                      <strong>${esc(rec.title || rec.document)}</strong>
                      <span class="cm-prompt-xp">${pct}%</span>
                    </div>
                    <div class="muted-note" style="margin:4px 0 8px">${esc([rec.progress, rec.device].filter(Boolean).join(' · '))}</div>
                    <div class="cm-buddy-bar"><div class="cm-buddy-bar-fill" style="width:${pct}%"></div></div>
                  </article>
                `;
              }).join('')}
          </div>
          <div class="media-card" style="flex-direction:column;align-items:flex-start;gap:8px;margin-top:14px">
            <h3 class="card-title">KOReader KoSync Endpoint</h3>
            <p class="card-desc" style="-webkit-line-clamp:3;margin:0">Paste <code>${esc(base)}/kosync</code> in KOReader’s Progress Sync settings to sync page positions with your phone and Kobo.</p>
            <button type="button" class="btn btn-secondary btn-sm" id="er-copy-kosync">Copy KoSync URL</button>
          </div>
        `}
      </div>
    `;

    root.querySelectorAll('[data-er-tab]').forEach((b) => {
      b.onclick = () => { activeTab = b.getAttribute('data-er-tab'); paint(); };
    });

    root.querySelectorAll('[data-er-mode]').forEach((b) => {
      b.onclick = async () => {
        const nextMode = b.getAttribute('data-er-mode');
        try {
          await saveEreaderConfig({ syncMode: nextMode });
          if (status) {
            status.syncMode = nextMode;
            status.autoSendOnDownload = nextMode !== 'manual';
          }
          const lbl = SYNC_MODES.find((m) => m.id === nextMode)?.label || nextMode;
          toast(`Sync Mode: ${lbl}`);
          if (nextMode === 'all') {
            syncAllOfflineBooksToEreaders({ onlyUnsynced: true, silent: false }).then(() => {
              if (root.isConnected && window.location.hash === mountHash) loadAll();
            });
          }
        } catch (err) {
          toast(err.message || 'Could not save sync mode.');
        }
        if (root.isConnected && window.location.hash === mountHash) paint();
      };
    });

    root.querySelectorAll('[data-er-dev]').forEach((b) => {
      b.onclick = () => {
        selectedDevice = b.getAttribute('data-er-dev');
        saveEreaderConfig({ selectedDevice }).catch(() => {});
        paint();
      };
    });

    root.querySelector('#er-clear-queue')?.addEventListener('click', async (e) => {
      const btn = e.currentTarget;
      btn.disabled = true;
      btn.textContent = 'Clearing…';
      try {
        const res = await clearEreaderQueue('queue');
        if (status && Array.isArray(res.books)) status.books = res.books;
        toast('Sync queue cleared! Already-downloaded books stay safe on your Kobo — only your next new book will sync.');
        if (root.isConnected && window.location.hash === mountHash) paint();
      } catch (err) {
        toast(err.message || 'Could not clear queue.');
        if (btn.isConnected) { btn.disabled = false; btn.textContent = 'Clear Queue'; }
      }
    });

    root.querySelector('#er-sync-pending')?.addEventListener('click', async () => {
      syncingAllLabel = 'Syncing…';
      paint();
      await syncAllOfflineBooksToEreaders({
        onlyUnsynced: true,
        includeSkipped: false,
        silent: false,
        onProgress: (done, total) => {
          syncingAllLabel = `Syncing ${done}/${total}…`;
          if (root.isConnected && window.location.hash === mountHash) paint();
        },
      });
      syncingAllLabel = '';
      if (root.isConnected && window.location.hash === mountHash) loadAll();
    });

    root.querySelectorAll('[data-er-push-offline]').forEach((btn) => {
      btn.onclick = async () => {
        const item = offlineEntries[Number(btn.getAttribute('data-er-push-offline'))];
        if (!item) return;
        btn.disabled = true;
        btn.textContent = 'Syncing…';
        try {
          const res = await uploadLocalBookToEreaders(item.entry.file, { title: item.title, entryId: item.entry.id });
          if (status && Array.isArray(res.books)) {
            status.books = res.books;
            status.syncRevision = res.syncRevision || status.syncRevision;
          }
          toast(res.convertedToEpub
            ? `Sent ONLY “${item.title}” (Kobo EPUB3 ready)! Tap Sync on your Kobo.`
            : `Sent ONLY “${item.title}” to your eReader queue!`);
          if (root.isConnected && window.location.hash === mountHash) paint();
        } catch (err) {
          toast(err.message || 'Could not send offline book.');
          if (btn.isConnected) { btn.disabled = false; btn.textContent = 'Send Only This'; }
        }
      };
    });

    root.querySelectorAll('[data-er-skip-offline]').forEach((btn) => {
      btn.onclick = () => {
        const item = offlineEntries[Number(btn.getAttribute('data-er-skip-offline'))];
        if (!item) return;
        const nextSkip = !item.skipped;
        setOfflineEntrySkipped(item.entry.id, nextSkip);
        toast(nextSkip ? `Skipped “${item.title}” — won’t auto-sync.` : `Included “${item.title}” in sync.`);
        paint();
      };
    });

    root.querySelectorAll('[data-er-del-local]').forEach((btn) => {
      btn.onclick = async () => {
        const item = offlineEntries[Number(btn.getAttribute('data-er-del-local'))];
        if (!item) return;
        btn.disabled = true;
        if (item.syncInfo?.uuid) {
          await removeEreaderBook(item.syncInfo.uuid, 'queue').then((res) => {
            if (status && Array.isArray(res.books)) status.books = res.books;
          }).catch(() => {});
        }
        await deleteLocalFile(item.entry.id).catch(() => {});
        toast(`Deleted “${item.title}” from this device.`);
        if (root.isConnected && window.location.hash === mountHash) paint();
      };
    });

    root.querySelector('#er-copy-kobo')?.addEventListener('click', () => {
      copyText(status?.koboConfBlock || `[OneStoreServices]\napi_endpoint=${base}/kobo/inkframe-sync-token`, 'Kobo Clara BW config');
    });
    root.querySelector('#er-copy-opds-inline')?.addEventListener('click', () => {
      copyText(status?.opdsUrl || `${base}/opds`, 'OPDS Catalog URL');
    });
    root.querySelector('#er-copy-kosync')?.addEventListener('click', () => {
      copyText(status?.kosyncUrl || `${base}/kosync`, 'KoSync URL');
    });
    root.querySelector('#er-copy-inbox')?.addEventListener('click', () => {
      copyText(status?.inboxUrl || `${base}/ereader`, 'Wireless eReader Inbox URL');
    });
    root.querySelector('#er-copy-sender')?.addEventListener('click', () => {
      copyText(status?.senderEmail || 'delivery@inkframe.app', 'approved sender email');
    });
    root.querySelector('#er-regen-code')?.addEventListener('click', async () => {
      try {
        const res = await saveEreaderConfig({ regenerateCode: true });
        if (status && res.pairCode) status.pairCode = res.pairCode;
        toast(`New pairing code: ${res.pairCode}`);
        paint();
      } catch (err) {
        toast(err.message || 'Could not regenerate code.');
      }
    });

    root.querySelector('#er-kindle-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const email = e.target.elements.kindleEmail.value.trim();
      try {
        await saveEreaderConfig({ kindleEmail: email });
        if (status) status.kindleEmail = email;
        toast(email ? `Saved Kindle email (${email})!` : 'Cleared Kindle email.');
        paint();
      } catch (err) {
        toast(err.message || 'Invalid Kindle email.');
      }
    });

    root.querySelector('#er-pb-form')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const email = e.target.elements.pocketbookEmail.value.trim();
      try {
        await saveEreaderConfig({ pocketbookEmail: email });
        if (status) status.pocketbookEmail = email;
        toast(email ? `Saved PocketBook email (${email})!` : 'Cleared PocketBook email.');
        paint();
      } catch (err) {
        toast(err.message || 'Invalid PocketBook email.');
      }
    });

    root.querySelector('#er-upload-btn')?.addEventListener('click', triggerBookUploadPicker);
    root.querySelector('#er-upload-input')?.addEventListener('change', async (e) => {
      const files = Array.from(e.target.files || []);
      e.target.value = '';
      if (!files.length) return;
      toast(`Syncing ONLY the ${files.length} selected ${files.length === 1 ? 'book' : 'books'}…`);
      let uploaded = 0;
      for (const file of files) {
        let savedEntry = null;
        try {
          const ext = (file.name || '').split('.').pop().toLowerCase();
          const preferred = ['cbz', 'cbr', 'zip'].includes(ext) ? 'comics' : 'books';
          savedEntry = await registerLocalFile(file, preferred);
        } catch { /* direct upload still works */ }
        try {
          const res = await uploadLocalBookToEreaders(file, {
            title: file.name.replace(/\.[^.]+$/, ''),
            entryId: savedEntry?.id,
          });
          if (status && Array.isArray(res.books)) {
            status.books = res.books;
            status.syncRevision = res.syncRevision || status.syncRevision;
          }
          uploaded++;
        } catch (err) {
          toast(err.message || `Could not upload ${file.name}.`);
        }
      }
      if (uploaded > 0) {
        recordRewardEvent('bookmark', { xpOverride: 15, silent: true });
        toast(`Queued ${uploaded} new ${uploaded === 1 ? 'book' : 'books'} — tap Sync on your Kobo Clara BW!`);
      }
      if (root.isConnected && window.location.hash === mountHash) paint();
    });

    root.querySelectorAll('[data-er-email]').forEach((btn) => {
      btn.onclick = async () => {
        const uuid = btn.getAttribute('data-er-email');
        const target = btn.getAttribute('data-er-target') || 'kindle';
        btn.disabled = true;
        try {
          const res = await emailBookToEreader(uuid, target);
          if (res.dispatched) {
            toast(`Sent to ${res.recipient}! It will appear over Wi-Fi shortly.`);
          } else {
            openModal({
              title: `Send to ${target === 'pocketbook' ? 'PocketBook' : 'Kindle'}`,
              bodyHtml: `
                <p style="margin:0 0 10px;font-size:13.5px;color:var(--muted)">
                  Automatic background email relay activates once <code>INKFRAME_RESEND_API_KEY</code> is added on Render.
                  Right now you can download the DRM-free book below and email it directly to <strong>${esc(res.recipient)}</strong>!
                </p>
                <div style="display:flex;gap:8px;flex-wrap:wrap">
                  <a class="btn btn-primary btn-sm" href="${esc(res.downloadUrl)}" download>1. Download Book</a>
                  <a class="btn btn-secondary btn-sm" href="mailto:${encodeURIComponent(res.recipient)}?subject=Send%20to%20eReader">2. Open Email App ›</a>
                </div>
              `,
            });
          }
        } catch (err) {
          toast(err.message || 'Email delivery failed.');
        } finally {
          if (btn.isConnected) btn.disabled = false;
        }
      };
    });

    root.querySelectorAll('[data-er-rm]').forEach((btn) => {
      btn.onclick = async () => {
        const uuid = btn.getAttribute('data-er-rm');
        const mode = btn.getAttribute('data-er-rm-mode') || 'queue';
        btn.disabled = true;
        try {
          const res = await removeEreaderBook(uuid, mode);
          if (status && Array.isArray(res.books)) status.books = res.books;
          toast(mode === 'device'
            ? 'Marked for deletion on your Kobo on next Sync (and removed from queue).'
            : 'Removed from sync queue! Already-downloaded copy stays safe on your Kobo and won’t double-sync.');
          if (root.isConnected && window.location.hash === mountHash) paint();
        } catch (err) {
          toast(err.message || 'Could not remove book.');
          if (btn.isConnected) btn.disabled = false;
        }
      };
    });

    root.querySelector('#er-log-prog-btn')?.addEventListener('click', openLogProgressModal);
  }

  function loadAll() {
    fetchEreaderStatus()
      .then((data) => {
        if (!root.isConnected || window.location.hash !== mountHash) return;
        status = data;
        if (data.selectedDevice) selectedDevice = data.selectedDevice;
        paint();
      })
      .catch((err) => {
        if (!root.isConnected || window.location.hash !== mountHash) return;
        loadError = err.message || 'Offline';
        paint();
      });

    fetchSyncProgress()
      .then((data) => {
        if (!root.isConnected || window.location.hash !== mountHash) return;
        progressRecords = (data.records || []).sort((a, b) => (b.timestamp || 0) - (a.timestamp || 0));
        if (activeTab === 'progress') paint();
      })
      .catch(() => {
        if (!root.isConnected || window.location.hash !== mountHash) return;
        progressRecords = [];
        if (activeTab === 'progress') paint();
      });
  }

  paint();
  loadAll();
}
