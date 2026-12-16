# Inkframe Multi-Platform Architecture & Free Cloud Hosting Guide

Inkframe is architected as a **single maintainable repository** powering **both Android (`app/`) and Web PWA (`web/`)** backed by one shared **Cloud-Ready Backend (`community/dev-server/`)**.

---

## Architecture Overview

```text
┌─────────────────────────────┐      ┌──────────────────────────────┐
│  Android App (Kotlin)       │      │  Web App PWA (web/)          │
│  app/src/main/java/         │      │  Zero-build ES Modules       │
│  Native EPUB/CBZ/Audio/UI   │      │  Cloudflare Pages (∞ free)   │
└─────────────┬───────────────┘      └──────────────┬───────────────┘
              │  HTTPS + GZIP + ETag                │  HTTPS + CORS
              └──────────────────┬──────────────────┘
                                 ▼
         ┌───────────────────────────────────────────────┐
         │  Inkframe Cloud Backend (v5)                  │
         │  community/dev-server/InkframeDevServer.java  │
         │  Render Free Docker / Oracle Always Free      │
         │  · Community Feed, Clubs, Polls, Replies      │
         │  · SSRF-Safe 5-Min Cached RSS/Podcast Proxy   │
         │  · Remote Digital Store Partner Config        │
         │  · KoSync Progress + /health + /metrics       │
         └───────────────────────────────────────────────┘
```

### Single Source of Truth (Zero Drift)
All verified curated catalogs live in Kotlin (`app/src/main/java/dev/inkframe/`). Whenever you add books, comics, podcasts, radio stations, feeds, or bookstore picks on Android, run:
```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\sync_web_catalogs.ps1
```
This regenerates `web/data/catalogs.js` automatically in < 1 second so Android and Web stay 100% synchronized.

---

## Free Permanent Deployment (Zero Credit Card — ~5 Minutes)

### Step 1: Push This Folder to GitHub
```powershell
cd C:\Users\chlik\.gemini\antigravity\scratch\inkframe
git branch -M main
git remote add origin https://github.com/<your-username>/inkframe.git
git push -u origin main
```

### Step 2: Deploy the Backend Free on Render (No Credit Card)
1. Sign up free at **https://render.com** with GitHub.
2. Click **New → Blueprint**, select your `inkframe` repo — Render auto-detects **`render.yaml`** and **`community/dev-server/Dockerfile`**!
3. Click **Apply**. Within ~2 minutes you get a live public HTTPS URL like:
   `https://inkframe-api.onrender.com`
4. *(Optional — Activate Commissions Instantly for ALL Web & Android Users)*:
   In Render Dashboard → **Environment**, add your digital affiliate IDs:
   - `INKFRAME_LIBROFM_ID` (Libro.fm 10%–30% DRM-free audiobooks)
   - `INKFRAME_PLAYBOOKS_TOKEN` (Google Play Books ~7%)
   - `INKFRAME_KOBO_CODE` (Rakuten Kobo 5%)
   - `INKFRAME_DRIVETHRU_ID` (DriveThruComics 5%–15%)
   - `INKFRAME_AMAZON_IN_TAG` / `INKFRAME_AMAZON_US_TAG` (Kindle / Audible)

### Step 3: Deploy the Web App Free on Cloudflare Pages (Unlimited Bandwidth, Commercial Allowed)
1. Sign up free at **https://dash.cloudflare.com** (no card needed).
2. Go to **Workers & Pages → Create → Pages → Connect to Git** and pick your `inkframe` repo.
3. Build settings:
   - **Framework preset:** `None`
   - **Build command:** *(leave empty)*
   - **Build output directory:** `web`
4. Click **Save and Deploy** — live in ~10 seconds at `https://inkframe.pages.dev`!
5. Open `https://inkframe.pages.dev/?api=https://inkframe-api.onrender.com` once (or click **Server status** in the sidebar) to link the frontend to your Render API.

### Step 4: Connect Your Android App Over Wi-Fi / 5G (No USB Needed)
In Inkframe on Android → **Community → Connect** → enter your Render URL (`https://inkframe-api.onrender.com`). Both Android and Web now share live posts, replies, and remote digital partner commission tags!

---

## Scaling Beyond Testing (1,000+ to 50,000+ Users)
When you're ready for zero cold-starts and permanent database persistence:
1. Move the backend container from Render Free → **Oracle Cloud Always Free (4 ARM cores, 24 GB RAM, 200 GB SSD)** or **Cloudflare Workers + D1**.
2. Store user-uploaded books/comics/audio in **Cloudflare R2** (10 GB free, **\$0 download egress fees**).
3. See [SCALING_ARCHITECTURE.md](community/SCALING_ARCHITECTURE.md) and [STORE_MONETIZATION_GUIDE.md](STORE_MONETIZATION_GUIDE.md) for the full database index and monetization blueprints.
