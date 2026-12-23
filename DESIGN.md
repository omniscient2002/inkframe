# Inkframe Design System (`DESIGN.md`)

> Quiet-luxury reading and media studio — synthesized from **Apple Books**, **Kinfolk**, **Linear**, **Readest**, **Spotify**, and **Readium CSS**.
> Architecture: zero-build ES modules + CSS custom properties (`web/`), pure Java server (`community/dev-server/`), native Kotlin Android (`app/`).

---

## 1. Core Principles

1. **Liquid Glass on chrome only.** Floating navigation dock, frosted top bar, floating mini-player capsule, draggable Note pill, and floating toasts use `backdrop-filter: blur(24px) saturate(190%)`, a `1px` specular top rim (`--glass-specular`), hairline border (`--glass-border`), and a subtle ambient viewport aura (`--ambient-aura`) so glass genuinely refracts depth. Never blur the reading canvas.
2. **Platform-agnostic craft.** Zero OS-specific keycap symbols (no Mac `⌘K` badges or keycaps in visible UI). Keyboard shortcuts (`Ctrl+K` / `Cmd+K` / `/`) work silently for power users.
3. **Zero UI emoji spam.** Every control, tab, badge, and action uses crisp `1.75px` optical-stroke SVG icons (`web/src/icons.js` on Web, `InkIconDrawable` on Android).
4. **Perceptual contrast (WCAG AAA targets).** All 5 Studio Themes maintain verified light/dark shell luminance bounds and strong accent contrast (`ThemeContrastAuditTest.kt`).
5. **GPU-only spring motion.** Animate only `transform` and `opacity` with `--ease-spring: cubic-bezier(0.16, 1, 0.3, 1)`. Use native View Transitions API where supported and respect `prefers-reduced-motion` and `prefers-reduced-transparency`.
6. **Tabular numerals everywhere.** Stats, timers, counts, prices, and progress bars use `font-variant-numeric: tabular-nums`.

---

## 2. The 5 Curated Studio Themes

Preserving internal enum IDs for backward compatibility with saved preferences:

| ID | Display Name | Mode | Shell | Surface | Accent | Radius | Voice |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `MONOCHROME` | **Alabaster Ink** | Light | `#FBF9F5` | `#F1EEE8` | `#121214` | `16px` | Gallery alabaster paper, architectural ink, crisp sans |
| `PAPER_ORCHARD` | **Rosewood Atelier** | Light | `#FBF5F0` | `#F1E6DD` | `#7A1F38` | `20px` | Blush-linen paper, deep rosewood ink, editorial serif |
| `BOTANICAL_SAGE` | **Kyoto Moss** | Light | `#F4F2EA` | `#E6E7DC` | `#1D4D3A` | `18px` | Warm parchment, deep pine moss, calm serif |
| `KYOTO_KINTSUGI` | **Sumi Gold** | Dark | `#0D0C0B` | `#181614` | `#E6C15C` | `16px` | Sumi charcoal night canvas, brushed gold, jade accents |
| `MIDNIGHT_INDIGO` | **Nocturne Atlas** | Dark | `#080E1B` | `#111B30` | `#82D4FA` | `16px` | Abyssal sapphire dark mode, glacier ice, crisp sans |

Each theme defines 7 category signature hues (Comics, Books, Audio/Podcasts, Music/Radio, Video, Feeds, Notes) plus an `--ambient-aura` radial wash.

---

## 3. Editorial Reader Typography (Readium CSS-Inspired)

- Measure: `max-width: 64ch`, centered.
- Line height: `1.74` (body prose), `1.12–1.22` (display headings).
- Word wrap: `hyphens: auto; text-wrap: pretty;`.
- Paper presets: `white`, `ivory`, `sepia`, `dusk`, `night`.
- Reader controls stay collapsible and calm so prose commands the viewport.

---

## 4. Motion, Sheets & Toasts

- **View Transitions:** Subtle `180ms` cross-fade via `document.startViewTransition` on route & theme switches.
- **Bottom Sheets (Vaul-style):** Centered drag handle, 1:1 pointer swipe-to-dismiss (`> 90px` threshold), gentle background `#app` scale-down (`0.982`).
- **Toasts (Sonner-style):** Max 3 stacked floating glass pills, accent indicator dot, `220ms` exit fade.
- **Centered Floating Mini-Player:** Always dead-center (`translate(-50%, 0)`) above the floating dock with dedicated `playerIn` keyframe.

---

## 5. Anti-Slop Audit Checklist (Run on Every Screen)

- [ ] Zero raw emojis in buttons, tabs, headers, or nav chrome
- [ ] Zero virtual coins, gems, or wallets — clean **Inkframe Pro**, **Digital Bookstore**, and **Direct Creator Patronage** only
- [ ] Zero OS-specific keycap glyphs (`⌘`, `⌥`)
- [ ] Zero user-facing dev jargon, server URL editors, or exposed partner/affiliate IDs
- [ ] Every control (`Collections`, `Sort`, selects, pills) inherits active theme tokens across all 5 themes
- [ ] `document.documentElement.scrollWidth <= window.innerWidth` at `375×812` mobile
- [ ] `0` console errors, `0` uncaught page errors, `0` broken images (`naturalWidth === 0`)
- [ ] Sticky Notes pill remains dismissible, large textarea (`rows="8"`), NO recent notes list inside popup
