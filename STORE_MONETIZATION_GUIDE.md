# Inkframe Paid Bookstore & Middleman Commission Blueprint

This guide explains how **Inkframe Bookstore** (`BookstoreCatalog.kt` & `BookstoreActivity.kt`) turns your reading app into a high-margin middleman bookstore for **latest Books, Modern Comics & Manga, and Audiobooks**—starting on Day 1 with zero inventory or upfront licensing fees, and scaling cleanly into a direct wholesale bookstore as your user base grows into the thousands.

---

## Phase 1 (Ready Today): Affiliate Commission Marketplace

Inkframe Bookstore already connects readers to **millions of latest commercial titles** (live Google Books API + Open Library + Apple iTunes Audiobooks + 36 curated flagship bestsellers) and routes every **Buy** click through your personal affiliate tags.

### Recommended Partner Stack & Commission Rates

| Partner | Best For | Commission Rate | Cookie Window | Signup Portal |
| :--- | :--- | :--- | :--- | :--- |
| **Bookshop.org** | Print Books, Graphic Novels & Manga (US/UK) | **10%** (up to 30% as registered indie store) | 48 hours | https://bookshop.org/info/affiliates |
| **Libro.fm** | DRM-Free MP3 Audiobooks *(importable straight into Inkframe!)* | **10%** per audiobook · **30%** monthly memberships · **\$15** annual | 30 days | https://libro.fm/affiliates (via CJ Affiliate) |
| **Google Play Books** | Digital eBooks, Comics & Audiobooks (100% Play-native) | **~7%** on eBooks & audiobooks | 24 hours | Partnerize — Google Play Affiliate Program |
| **Amazon Associates (India & Global)** | India print/Kindle, Manga box sets & Audible | **4.5%** print books · **\$5–\$25** Audible trial bounties · full-cart halo | 24 hours | https://affiliate-program.amazon.in & https://affiliate-program.amazon.com |
| **Rakuten Kobo** | Global eBooks & EPUBs | **5%** digital books & audio | 14 days | Rakuten Advertising (Kobo program) |

### How to Activate Your Commissions (2 Minutes)

1. **Test live in the app right now**: Open **Bookstore → Partners** in the top-right corner, enter your affiliate IDs (Bookshop.org ID, Libro.fm ID, Amazon India tag `yourtag-21`, Amazon US tag `yourtag-20`, Google Play Partnerize token, Kobo code), and tap **Save IDs**.
2. **Ship your defaults to all users**: Before publishing on Google Play, set your default partner tags inside `AffiliatePartnerConfig` in `app/src/main/java/dev/inkframe/BookstoreCatalog.kt` (or load them dynamically from your Community server so you can rotate/update partner links anytime without pushing an app update!).
3. **Track performance**: Inkframe tracks local outbound referrals per partner (`BookstoreCatalog.loadReferralStats`), and your official payouts & conversions appear directly in each affiliate dashboard.

---

## Google Play Store & Legal Compliance Checklist

1. **Physical Books & Manga (Bookshop.org / Amazon Print)**: 100% exempt from Google Play's in-app digital billing fee—standard web links are permitted globally without extra fees.
2. **Google Play Books Links**: Native Google Play Store links are 100% compliant on Android.
3. **External Digital Stores (Kindle eBooks, Kobo, Libro.fm digital purchases)**:
   - Under Google Play's Payments Policy, linking users outside Google Play to buy digital content requires either keeping digital checkouts on Google Play Books OR enrolling your Play Console developer account in Google Play's **External Content Links (ECL)** program (available across U.S., EEA, Japan, and expanding regions) and displaying the Play-mandated external-link notice.
   - Keep **physical books + Google Play Books** as default worldwide, and enable external digital links for ECL-enrolled builds/regions.
4. **FTC / ASCI Affiliate Disclosure**: Inkframe Bookstore already displays a clear disclosure on both the catalog ribbon and every Buy sheet (*"Inkframe may earn a small commission when you purchase through partner bookstore links, at no extra cost to you"*). Never hide or remove this notice.

---

## Revenue Projection (Middleman Model)

Assuming conservative reading-app conversion (3%–5% of monthly active readers buy 1 book/month at \$14 / ₹500 average order value, blended 8% commission):

| Monthly Active Readers | Monthly Purchases | Blended Gross Sales | Est. Monthly Commission |
| :--- | :--- | :--- | :--- |
| 1,000 readers | ~40 orders | \$560 | **~\$45 / mo** |
| 10,000 readers | ~450 orders | \$6,300 | **~\$500 / mo** |
| 50,000 readers | ~2,500 orders | \$35,000 | **~\$2,800 / mo** |

*Audible trial bounties (\$5–\$25 each) and Libro.fm memberships (30% recurring/bounty) typically add an extra 40%–80% on top of single-book commissions.*

---

## Phase 2 (Scaling Past 10,000+ Readers): Direct Wholesale In-App Bookstore

Once Inkframe has strong reader volume and you want **25%–45% wholesale margins** with 1-tap instant delivery straight onto Inkframe's Books & Audiobooks shelves:

1. **Wholesale Distribution**: Partner with **Ingram Content Group (CoreSource)**, **OverDrive / Kobo Publisher API**, or **Findaway Voices / Author's Republic** for publisher-licensed eBooks and audiobooks.
2. **DRM-Free Indie Storefront (Zero DRM Friction)**: Start with independent authors & indie comic creators (using **Stripe Connect** globally or **Razorpay Route** in India) where creators upload DRM-free `.epub`, `.cbz`, and `.mp3` titles and you take a clean **15%–20% platform commission** with automatic split payouts!
3. **Protected Commercial eBooks**: Add **Readium LCP** (open-source lightweight DRM supported by European & global publishers) for major-publisher EPUBs.
4. **Server Delivery**: Host the catalog, pricing, and signed expiring download URLs on your MariaDB + Inkframe backend (`SCALING_ARCHITECTURE.md`), keeping zero copyrighted files inside the APK.
