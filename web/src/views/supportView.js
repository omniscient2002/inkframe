// Google Play Policy–compliant Maintenance & Support page for the Offline Edition.
// Strictly framed around ongoing maintenance & support (zero charity/donation wording, zero unlocked perks).
import { esc, toast } from '../config.js';
import { SUPPORT_PAGE_URL } from '../edition.js?v=27';
import { iconSvg } from '../icons.js?v=23';

export const SUPPORT_COPY = {
  title: 'Maintenance & Support',
  subtitle: 'Offline-first, zero-server reading & media',
  principles: [
    ['100% Offline & On-Device', 'Your library, notes, bookmarks, and reading activity stay completely on your device. No accounts, no cloud hosting, and no servers required.'],
    ['Every Feature Unlocked', 'All readers, players, themes, focus tools, and free public-domain libraries are permanently free for everyone.'],
    ['Why Support Maintenance', 'Voluntary contributions help fund ongoing compatibility updates, format parser maintenance, and bug fixes.'],
  ],
  tiers: [
    ['Coffee / Bug Fix', 'Covers small maintenance tasks and quick fixes.'],
    ['Monthly Upkeep', 'Helps keep dependencies and browser/Android targets current.'],
    ['Annual Maintainer', 'Backs long-term offline reader and media player development.'],
  ],
  disclosure: 'Contributions are completely voluntary and go directly toward independent maintenance and support of Inkframe. Contributing does not unlock any features, badges, themes, or digital items.',
};

export function renderSupportView(root) {
  root.innerHTML = `
    <div class="detail-page" style="display:grid;gap:14px;padding-bottom:32px">
      <div class="settings-sec" style="margin-top:0">${esc(SUPPORT_COPY.subtitle)}</div>

      <section class="activity-card" style="display:grid;gap:12px">
        ${SUPPORT_COPY.principles.map(([heading, body], idx) => `
          ${idx > 0 ? '<hr style="margin:0;border:0;border-top:1px solid var(--rule)" />' : ''}
          <div>
            <strong style="display:block;font-size:15px;color:var(--ink)">${esc(heading)}</strong>
            <p style="margin:4px 0 0;font-size:13.5px;line-height:1.45;color:var(--muted)">${esc(body)}</p>
          </div>
        `).join('')}
      </section>

      <section class="activity-card" style="display:grid;gap:10px">
        <div>
          <h2 style="margin:0;font-size:18px;font-family:var(--heading-font, inherit)">Support Ongoing Maintenance</h2>
          <p style="margin:4px 0 0;font-size:13.5px;color:var(--muted)">If Inkframe helps you read, listen, or watch offline every day, you can chip in toward its ongoing upkeep.</p>
        </div>

        <div style="display:grid;gap:8px">
          ${SUPPORT_COPY.tiers.map(([title, desc]) => `
            <a class="settings-row" href="${esc(SUPPORT_PAGE_URL)}" target="_blank" rel="noopener noreferrer" style="text-decoration:none;color:inherit">
              <div>
                <div class="settings-row-title">${esc(title)}</div>
                <div class="settings-row-sub">${esc(desc)}</div>
              </div>
              <span style="color:var(--accent);font-weight:600;white-space:nowrap">Open ›</span>
            </a>
          `).join('')}
        </div>

        <a class="btn btn-primary" href="${esc(SUPPORT_PAGE_URL)}" target="_blank" rel="noopener noreferrer" style="text-align:center;text-decoration:none;justify-content:center">
          Open Maintenance Support Page
        </a>

        <p style="margin:2px 0 0;font-size:12px;line-height:1.45;color:var(--muted)">${esc(SUPPORT_COPY.disclosure)}</p>
      </section>

      <section class="activity-card" style="display:grid;gap:10px">
        <div>
          <h2 style="margin:0;font-size:17px;font-family:var(--heading-font, inherit)">Free Ways to Help</h2>
          <p style="margin:3px 0 0;font-size:13px;color:var(--muted)">Spreading the word helps just as much as financial upkeep.</p>
        </div>
        <button type="button" class="settings-row" id="sup-share-btn">
          <div>
            <div class="settings-row-title">Share Inkframe with a Friend</div>
            <div class="settings-row-sub">Recommend a private, offline, ad-free reader &amp; media player.</div>
          </div>
          <span style="color:var(--accent);display:grid;place-items:center">${iconSvg('chevron', 16)}</span>
        </button>
      </section>
    </div>
  `;

  root.querySelector('#sup-share-btn')?.addEventListener('click', async () => {
    const text = "I've been using Inkframe — a private, offline, ad-free reader & media player for books, comics, audiobooks, music, and videos.";
    if (navigator.share) {
      try {
        await navigator.share({ title: 'Inkframe Offline Reader', text });
        return;
      } catch {
        // fallback to clipboard
      }
    }
    try {
      await navigator.clipboard.writeText(text);
      toast('Share message copied.');
    } catch {
      toast('Could not copy share message.');
    }
  });
}
