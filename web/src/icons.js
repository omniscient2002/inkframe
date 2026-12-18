// Crisp minimalist vector stroke icons matching Android Inkframe's MusicIcons / InkIconDrawable.

const PATHS = {
  inbox: `<path d="M3 13l3-9h12l3 9v7H3zM3 13h5l2 3h4l2-3h5"/>`,
  folder: `<path d="M3 5h7l2 2h9v12H3z"/>`,
  more: `<path d="M12 5h.01M12 12h.01M12 19h.01" stroke-width="4"/>`,
  plusCircle: `<circle cx="12" cy="12" r="9"/><path d="M12 8v8m-4-4h8"/>`,
  refresh: `<path d="M20 9a8 8 0 1 0 .3 6M20 4v5h-5"/>`,
  back: `<path d="M15 18l-6-6 6-6"/>`,
  search: `<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/>`,
  import: `<path d="M12 3v13m-5-5 5 5 5-5M3 15v6h18v-6"/>`,
  book: `<path d="M2 5.5A2.5 2.5 0 0 1 4.5 3H12v17H4.5A2.5 2.5 0 0 0 2 22V5.5z"/><path d="M22 5.5A2.5 2.5 0 0 0 19.5 3H12v17h7.5a2.5 2.5 0 0 1 2.5 2V5.5z"/>`,
  pages: `<rect x="4" y="4" width="12" height="14" rx="2"/><path d="M8 8h4M8 12h4"/><path d="M18 8v10a2 2 0 0 1-2 2H8"/>`,
  headphones: `<path d="M4 13a8 8 0 0 1 16 0"/><rect x="3" y="13" width="4" height="7" rx="1.5"/><rect x="17" y="13" width="4" height="7" rx="1.5"/>`,
  note: `<path d="M9 18V5l10-2v4l-10 2"/><circle cx="7" cy="18" r="2.5"/>`,
  video: `<rect x="3" y="5" width="18" height="14" rx="3"/><polygon points="10,9 16,12 10,15" fill="currentColor" stroke="none"/>`,
  podcast: `<rect x="9" y="4" width="6" height="9" rx="3"/><path d="M6 11a6 6 0 0 0 12 0"/><path d="M12 17v4M9 21h6"/>`,
  radio: `<circle cx="12" cy="12" r="2"/><path d="M8.5 15.5a5 5 0 0 1 0-7M15.5 8.5a5 5 0 0 1 0 7M5.5 18.5a9.2 9.2 0 0 1 0-13M18.5 5.5a9.2 9.2 0 0 1 0 13"/><path d="M12 14v7"/>`,
  feed: `<circle cx="6" cy="18" r="1.5" fill="currentColor" stroke="none"/><path d="M5 11a8 8 0 0 1 8 8"/><path d="M5 5a14 14 0 0 1 14 14"/>`,
  community: `<circle cx="9" cy="8" r="3"/><path d="M3.5 19a5.5 5.5 0 0 1 11 0"/><circle cx="16.5" cy="9.5" r="2.3"/><path d="M15 19a4.5 4.5 0 0 1 5.5-4.3"/>`,
  journal: `<rect x="5" y="3" width="14" height="18" rx="2"/><path d="M9 8h6M9 12h6M9 16h4"/>`,
  profile: `<circle cx="12" cy="8" r="4"/><path d="M4.5 20a7.5 7.5 0 0 1 15 0"/>`,
  notes: `<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z"/>`,
  settings: `<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.2a1.7 1.7 0 0 0-1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.2a1.7 1.7 0 0 0 1.5-1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.2a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9c.2.6.8 1 1.5 1h.2a2 2 0 1 1 0 4h-.2a1.7 1.7 0 0 0-1.5 1z"/>`,
  focus: `<circle cx="12" cy="13" r="8"/><path d="M12 9v4l2.5 2M9 2h6"/>`,
  play: `<polygon points="7,5 19,12 7,19" fill="currentColor" stroke="none"/>`,
  pause: `<rect x="6" y="5" width="4" height="14" rx="1" fill="currentColor" stroke="none"/><rect x="14" y="5" width="4" height="14" rx="1" fill="currentColor" stroke="none"/>`,
  sparkle: `<path d="M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8L12 3z"/>`,
};

export function iconSvg(name, size = 22) {
  const d = PATHS[name] || PATHS.book;
  return `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${d}</svg>`;
}
