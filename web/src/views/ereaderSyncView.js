// Universal eReader Auto-Delivery & Cross-Device Sync Hub:
// Works for ANY offline book the user has (EPUB, PDF, CBZ, CBR, FB2, DOCX, HTML, RTF, TXT, MD, MOBI, AZW3 up to 50 MB)
// across Kobo Clara BW (Native Kobo Sync API + Zero-USB Browser), Kindle (@kindle.com), PocketBook (@pbsync.com),
// KOReader / Onyx Boox (OPDS 1.2 + KoSync), reMarkable, Tolino, Apple Books & any Wi-Fi eReader!
import { esc, formatBytes, getApiBaseUrl, openModal, toast } from '../config.js';
import { fetchSyncProgress, pushSyncProgress } from '../services/api.js?v=3';
import {
  EREADER_ACCEPT_ATTR,
  emailBookToEreader,
  fetchEreaderStatus,
  getAllOfflineEreaderEntries,
  getEreaderPrefs,
  removeEreaderBook,
  saveEreaderConfig,
  syncAllOfflineBooksToEreaders,
  uploadLocalBookToEreaders,
} from '../services/ereaderSync.js?v=16';
import { setTopbarAddAction } from '../services/navigation.js';
import { recordRewardEvent } from '../services/rewardsEngine.js';
import { registerLocalFile } from '../state.js?v=3';

const DEVICE_GUIDES = [
  { id: 'kobo-clara-bw', label: 'Kobo (Clara BW & All)', badge: 'Full Wi-Fi Sync' },
  { id: 'kindle', label: 'Kindle', badge: 'Email + Browser' },
  { id: 'pocketbook', label: 'PocketBook', badge: 'Email + OPDS' },
  { id: 'koreader-boox', label: 'KOReader & Boox', badge: 'OPDS + KoSync' },
  { id: 'other', label: 'Any eReader', badge: 'No-USB Inbox' },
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
            Two wireless ways to auto-download <strong>any offline book</strong> (EPUB, PDF, FB2, DOCX, HTML, RTF, TXT, MD — auto-converted to EPUB3) onto your <strong>Kobo Clara BW</strong>:
          </p>

          <div class="ereader-method">
            <div class="ereader-method-title">Method 1 · Automatic Wi-Fi Sync (Recommended — Books, Covers &amp; Progress)</div>
            <ol class="ereader-steps">
              <li>Connect your Kobo Clara BW to a computer once via USB and open the hidden file <code>.kobo/Kobo/Kobo eReader.conf</code>.</li>
              <li>Under <code>[OneStoreServices]</code>, set <code>api_endpoint</code> to the line below, save, and eject safely:</li>
            </ol>
            <pre class="ereader-code" id="er-kobo-conf">${esc(koboConf)}</pre>
            <div class="card-actions">
              <button type="button" class="btn btn-primary btn-sm" id="er-copy-kobo">Copy Kobo Config</button>
              <button type="button" class="btn btn-secondary btn-sm" id="er-copy-opds-inline">Copy OPDS (KOReader)</button>
            </div>
            <p class="ereader-tiny">From then on, whenever you add any offline book in Inkframe (even while offline — it auto-syncs when back online!), tap <strong>Sync</strong> on your Kobo Clara BW and it downloads automatically over Wi-Fi!</p>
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
            <p class="ereader-tiny">Includes direct <strong>Kobo KEPUB (.kepub.epub)</strong> &amp; <strong>EPUB</strong> buttons tailored for Kobo Clara BW.</p>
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
            <li>Every offline book up to <strong>50 MB</strong> (EPUB, PDF, DOCX, FB2, HTML, RTF, TXT, MD) is packaged cleanly and ready to send over Wi-Fi.</li>
            <li>No email setup? Open <code>${esc(inboxUrl)}</code> in Kindle’s Web Browser (Code: <strong>${esc(pairCode)}</strong>).</li>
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
          <p class="ereader-tiny">Approve <code>${esc(sender)}</code> once when PocketBook sends a confirmation email, OR add Inkframe’s OPDS feed directly inside PocketBook Reader:</p>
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
            <strong>Onyx Boox / Meebook / Bigme (Android E-Ink):</strong> You can install Inkframe’s Android app directly on your tablet, OR browse all your synced offline books via OPDS in NeoReader / KOReader / Moon+!
          </p>
          <div class="ereader-method">
            <div class="ereader-method-title">1. OPDS 1.2 Book Catalog (Auto-Download Offline Books)</div>
            <div class="ereader-url-row"><code>${esc(opdsUrl)}</code></div>
            <div class="card-actions" style="margin-top:6px">
              <button type="button" class="btn btn-primary btn-sm" id="er-copy-opds-inline">Copy OPDS URL</button>
              <a class="btn btn-secondary btn-sm" href="${esc(opdsUrl)}" target="_blank" rel="noopener">Inspect XML ›</a>
            </div>
          </div>
          <div class="ereader-method">
            <div class="ereader-method-title">2. KoSync Server (Two-Way Reading Progress)</div>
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
          Works on <strong>every eReader or tablet with a web browser</strong> — no cables, no plugins, no subscriptions. Supports any offline EPUB, PDF, CBZ, FB2, DOCX, HTML, RTF, TXT or MD book up to 50 MB.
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
    const autoOn = status ? Boolean(status.autoSendOnDownload) : prefs.autoSendOnDownload;
    const books = status?.books || [];
    const pairCode = status?.pairCode || 'K7M4';
    const offlineEntries = getAllOfflineEreaderEntries();
    const unsyncedCount = offlineEntries.filter((x) => !x.synced).length;

    setTopbarAddAction(activeTab === 'devices' ? triggerBookUploadPicker : openLogProgressModal);

    root.innerHTML = `
      <div class="detail-page">
        <div class="tabs-row" style="margin-bottom:12px">
          <button type="button" class="tab-btn ${activeTab === 'devices' ? 'active' : ''}" data-er-tab="devices">eReader Delivery (${books.length})</button>
          <button type="button" class="tab-btn ${activeTab === 'progress' ? 'active' : ''}" data-er-tab="progress">Reading Progress</button>
        </div>

        ${activeTab === 'devices' ? `
          <section class="ereader-hero">
            <div class="ereader-hero-row">
              <div>
                <div class="ereader-hero-title">Auto-Download Any Offline Book to Your eReaders</div>
                <div class="ereader-hero-sub">
                  ${autoOn
                    ? 'ON · Every offline book on your shelf (EPUB, PDF, CBZ, FB2, DOCX, HTML, RTF, TXT, MD, MOBI, AZW3 · up to 50 MB) automatically mirrors to Kobo Clara BW, Kindle, PocketBook, KOReader/OPDS &amp; Wireless Inbox — even if added while offline.'
                    : 'OFF · Turn on to automatically mirror all offline books to your eReaders.'}
                </div>
              </div>
              <button type="button" class="btn ${autoOn ? 'btn-primary' : 'btn-secondary'} btn-sm" id="er-auto-toggle" aria-pressed="${autoOn}">
                ${autoOn ? 'Auto-Sync ON' : 'Auto-Sync OFF'}
              </button>
            </div>
            <div class="ereader-stats-strip">
              <span>📚 ${books.length} ready on eReaders</span>
              <span>💾 ${offlineEntries.length} offline on device${unsyncedCount > 0 ? ` (${unsyncedCount} pending)` : ''}</span>
              <span>🔑 Code: <strong>${esc(pairCode)}</strong></span>
              <span>📦 Up to ${status?.maxUploadMb || 50} MB/book</span>
            </div>
          </section>

          <section class="ereader-guide-card" style="margin-bottom:14px">
            <div class="ereader-guide-head">
              <strong>Your Offline Books on This Device (${offlineEntries.length})</strong>
              <div style="display:flex;gap:6px;flex-wrap:wrap">
                <button type="button" class="btn btn-primary btn-sm" id="er-upload-btn">+ Pick Offline Books</button>
                ${offlineEntries.length ? `<button type="button" class="btn btn-secondary btn-sm" id="er-sync-all-offline" ${syncingAllLabel ? 'disabled' : ''}>${esc(syncingAllLabel || (unsyncedCount > 0 ? `🔄 Sync ${unsyncedCount} Pending` : `🔄 Re-sync All (${offlineEntries.length})`))}</button>` : ''}
              </div>
            </div>
            <p class="ereader-tiny">
              Select any offline book files from your phone or computer — Inkframe adds them to your offline library AND converts/syncs them wirelessly to Kobo Clara BW &amp; every eReader.
            </p>
            <input type="file" id="er-upload-input" accept="${EREADER_ACCEPT_ATTR}" multiple hidden />
            ${offlineEntries.length ? `
              <div class="cards-stack" style="margin-top:4px">
                ${offlineEntries.map((item, idx) => `
                  <div class="settings-row" style="padding:9px 11px">
                    <div style="min-width:0">
                      <div class="settings-row-title">${esc(item.title)}</div>
                      <div class="settings-row-sub">
                        ${esc((item.entry.ext || 'book').toUpperCase())} · ${formatBytes(item.entry.size || item.entry.file?.size || 0)}
                        · ${item.synced ? '✓ Synced to Kobo &amp; eReaders' : '⏳ Offline on device — ready to sync'}
                      </div>
                    </div>
                    <button type="button" class="btn ${item.synced ? 'btn-secondary' : 'btn-primary'} btn-sm" data-er-push-offline="${idx}">
                      ${item.synced ? 'Re-sync' : 'Send Now'}
                    </button>
                  </div>
                `).join('')}
              </div>
            ` : `<p class="ereader-tiny" style="opacity:0.85">No offline books imported on this device yet. Tap <strong>+ Pick Offline Books</strong> above (or import in Books / Comics) to sync your own offline files!</p>`}
          </section>

          <div class="settings-sec">Choose Your eReader</div>
          <div class="chips-row wrap-chips" style="margin:0 0 10px">
            ${DEVICE_GUIDES.map((d) => `
              <button type="button" class="chip ${selectedDevice === d.id ? 'active' : ''}" data-er-dev="${d.id}">
                ${esc(d.label)}
              </button>
            `).join('')}
          </div>

          ${renderDeviceInstructions(status)}

          <div class="settings-sec" style="display:flex;justify-content:space-between;align-items:center;gap:8px;margin-top:16px">
            <span>Ready to Download on Your eReaders (${books.length})</span>
            <a class="btn btn-secondary btn-sm" href="#/free-library?tab=books">+ Free Classics</a>
          </div>

          ${loadError && !status ? `<div class="loading-shell">Could not reach Inkframe sync server (${esc(loadError)}). Any offline books you add stay saved on this device and will auto-sync as soon as the server reconnects.</div>` : ''}

          <div class="cards-stack">
            ${!status && !loadError ? '<div class="loading-shell">Loading your eReader library…</div>' : ''}
            ${status && books.length === 0 ? '<div class="loading-shell">No books queued yet. Tap <strong>+ Pick Offline Books</strong> above or browse <a href="#/free-library?tab=books">Free Library</a>!</div>' : ''}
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
                    ${esc((b.format || 'epub').toUpperCase())}${b.sizeBytes ? ` · ${formatBytes(b.sizeBytes)}` : ''}${b.genre ? ` · ${esc(b.genre)}` : ''}${b.koboReady ? ' · ✓ Kobo Wi-Fi Sync Ready' : ''}
                  </div>
                  <div class="card-actions">
                    <a class="btn btn-primary btn-sm" href="${esc(b.downloadUrl)}" download>Download ${esc((b.format || 'epub').toUpperCase())}</a>
                    ${((b.format || 'epub') === 'epub' || b.koboReady) ? `<a class="btn btn-secondary btn-sm" href="${esc(b.kepubDownloadUrl)}" download>Kobo KEPUB</a>` : ''}
                    ${status?.kindleEmail ? `<button type="button" class="btn btn-secondary btn-sm" data-er-email="${esc(b.uuid)}" data-er-target="kindle">📧 Kindle</button>` : ''}
                    ${status?.pocketbookEmail ? `<button type="button" class="btn btn-secondary btn-sm" data-er-email="${esc(b.uuid)}" data-er-target="pocketbook">📧 PocketBook</button>` : ''}
                    <button type="button" class="btn btn-secondary btn-sm" data-er-rm="${esc(b.uuid)}">Remove</button>
                  </div>
                </div>
              </article>
            `).join('')}
          </div>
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

    root.querySelectorAll('[data-er-dev]').forEach((b) => {
      b.onclick = () => {
        selectedDevice = b.getAttribute('data-er-dev');
        saveEreaderConfig({ selectedDevice }).catch(() => {});
        paint();
      };
    });

    root.querySelector('#er-auto-toggle')?.addEventListener('click', async (e) => {
      const btn = e.currentTarget;
      btn.disabled = true;
      const next = !autoOn;
      try {
        await saveEreaderConfig({ autoSendOnDownload: next });
        if (status) status.autoSendOnDownload = next;
        toast(next ? 'Auto-Sync ON! Every offline book will sync to your eReaders.' : 'Auto-Sync paused.');
        if (next) {
          syncAllOfflineBooksToEreaders({ onlyUnsynced: true, silent: false }).then(() => {
            if (root.isConnected && window.location.hash === mountHash) loadAll();
          });
        }
      } catch (err) {
        toast(err.message || 'Could not update setting.');
      }
      if (root.isConnected && window.location.hash === mountHash) paint();
    });

    root.querySelector('#er-sync-all-offline')?.addEventListener('click', async () => {
      const onlyUnsynced = unsyncedCount > 0;
      syncingAllLabel = 'Syncing…';
      paint();
      const res = await syncAllOfflineBooksToEreaders({
        onlyUnsynced,
        silent: false,
        onProgress: (done, total) => {
          syncingAllLabel = `Syncing ${done}/${total}…`;
          if (root.isConnected && window.location.hash === mountHash) paint();
        },
      });
      syncingAllLabel = '';
      if (res.syncedCount === 0 && res.failedCount > 0) {
        toast('Could not reach sync server — books remain queued offline and will retry automatically.');
      }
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
            ? `Converted & sent “${item.title}” (EPUB3) to Kobo Clara BW & all eReaders!`
            : `Sent “${item.title}” to Kobo Clara BW, OPDS & Inbox!`);
          if (root.isConnected && window.location.hash === mountHash) paint();
        } catch (err) {
          toast(err.message || 'Could not send offline book.');
          if (btn.isConnected) { btn.disabled = false; btn.textContent = 'Send Now'; }
        }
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
      toast(`Saving & syncing ${files.length} offline ${files.length === 1 ? 'book' : 'books'} to your eReaders…`);
      let uploaded = 0;
      for (const file of files) {
        let savedEntry = null;
        try {
          const ext = (file.name || '').split('.').pop().toLowerCase();
          const preferred = ['cbz', 'cbr', 'zip'].includes(ext) ? 'comics' : 'books';
          savedEntry = await registerLocalFile(file, preferred);
        } catch { /* still allow direct eReader upload even if unsupported by in-browser reader */ }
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
        toast(`Synced ${uploaded} offline ${uploaded === 1 ? 'book' : 'books'} to Kobo Clara BW, OPDS & Inbox!`);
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
                  Right now you can download the DRM-free EPUB below and email it directly to <strong>${esc(res.recipient)}</strong>!
                </p>
                <div style="display:flex;gap:8px;flex-wrap:wrap">
                  <a class="btn btn-primary btn-sm" href="${esc(res.downloadUrl)}" download>1. Download EPUB</a>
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
        btn.disabled = true;
        try {
          const res = await removeEreaderBook(uuid);
          if (status && Array.isArray(res.books)) status.books = res.books;
          toast('Removed from eReader sync queue.');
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
