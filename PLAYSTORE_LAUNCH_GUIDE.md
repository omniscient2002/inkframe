# Inkframe Play Store Production Launch Guide (`dev.inkframe.reader`)

This guide contains everything needed to publish the **100% offline, zero-server Play Store edition** of Inkframe to Google Play Console.

## 1. Enable GitHub Pages (10 seconds)
Open: `https://github.com/omniscient2002/inkframe/settings/pages`
- **Source:** Deploy from a branch
- **Branch:** `gh-pages` → `/ (root)` (or `main` → `/docs`)
- Live URLs once enabled:
  - Home: `https://omniscient2002.github.io/inkframe/`
  - **Privacy Policy:** `https://omniscient2002.github.io/inkframe/privacy.html`
  - **Maintenance & Support:** `https://omniscient2002.github.io/inkframe/support.html`
  - Terms & Attributions: `https://omniscient2002.github.io/inkframe/terms.html`

## 2. Generate Your Play Store Upload Keystore (Once)
Run locally in PowerShell (do **NOT** commit `inkframe-upload.jks` or `keystore.properties` — both are gitignored):

```powershell
keytool -genkeypair -v -keystore inkframe-upload.jks -alias inkframe -keyalg RSA -keysize 2048 -validity 10000
```

Create `keystore.properties` in the repo root:
```properties
storeFile=inkframe-upload.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=inkframe
keyPassword=YOUR_KEY_PASSWORD
```

## 3. Build Signed Production AAB
```powershell
.\gradlew.bat bundlePlaystoreRelease `
  -PinkframePrivacyPolicyUrl="https://omniscient2002.github.io/inkframe/privacy.html" `
  -PinkframeSupportUrl="https://omniscient2002.github.io/inkframe/support.html" `
  -PinkframeSupportUpiId="" `
  -PinkframeSupportPayeeName="Inkframe" `
  --no-daemon
```
Output: `app/build/outputs/bundle/playstoreRelease/app-playstore-release.aab`

*(Optional: pass your Buy Me a Coffee / Ko-fi / GitHub Sponsors URL via `-PinkframeSupportUrl` and/or your UPI ID via `-PinkframeSupportUpiId`.)*

## 4. Play Console Declarations (Copy & Paste)
- **App name:** `Inkframe — Offline Reader`
- **Package name:** `dev.inkframe.reader`
- **Category:** `Books & Reference`
- **Short description (78 chars):**
  `Private offline reader for books, comics, audiobooks, music, video & notes.`
- **Full description:**
  `Inkframe is a calm, offline-first reader and media player designed with zero accounts, zero ads, zero tracking, and zero cloud servers. Your entire library stays privately on your device.`
  `- Read EPUB, PDF, CBZ, CBR, FB2, TXT, MD, RTF, HTML & DOCX offline`
  `- Listen to local audiobooks & music with background playback and sleep timer`
  `- Watch local videos with Picture-in-Picture support`
  `- Capture thoughts with the floating animated Sticky Notes companion`
  `- Organize cross-media collections and focus with offline ambient soundscapes`
  `- Optional direct access to free public-domain libraries, open RSS feeds, podcasts & radio`
  `- Five curated studio themes with true OLED dark mode`
  `- Every feature is permanently free and unlocked.`
- **App access:** `All functionality is available without special access` (no login required).
- **Ads:** `No, my app does not contain ads.`
- **Content rating:** `Everyone` / no user-generated social content.
- **Target audience:** `13+` (general audience).
- **Privacy Policy URL:** `https://omniscient2002.github.io/inkframe/privacy.html`
- **Support Website:** `https://omniscient2002.github.io/inkframe/support.html`
- **Data Safety Form:**
  - *Does your app collect or share any of the required user data types?* → **No**
- **Foreground Service Declaration (`mediaPlayback`):**
  - Check **Media playback**
  - Justification: *"Allows users to continue listening to offline audiobooks, local music, open podcasts, and public radio with lock-screen and notification media controls when the app is in the background or the screen is off."*
- **Play Payments Policy (Maintenance & Support page):**
  - External support link is strictly voluntary, framed for ongoing maintenance & support, with 100% of app features free and zero digital goods/badges/perks unlocked.

## 5. Production Technical Audit Checklist
- `compileSdk = 36` & `targetSdk = 36` (Android 16 compliant)
- `minSdk = 28`
- **16 KB ELF page size:** All 5 `arm64-v8a` native `.so` libraries verified `LOAD=0x4000` (`16KB_OK`)
- **R8 minification & resource shrinking:** Enabled on `release` build type
- **Zero debuggable flag** in release manifest
- **Zero server/community/store/auth activities** in Play Store merged manifest (`CommunityActivity`, `BookstoreActivity`, `SharedLibraryActivity`, `PublicCatalogActivity`, `SharedDownloadProvider` stripped)
- **`inkframe_community_origin`:** Strictly empty (`""`)
- **`allowBackup="false"`:** Local-only user data protection
- **`cleartextTrafficPermitted="false"`:** HTTPS-only base network security config
