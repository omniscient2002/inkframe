# InkFrame for iOS & iPadOS (SwiftUI Companion)

This directory contains the native SwiftUI companion app (`InkFrameApp.swift`) for iPhone and iPad, designed to match InkFrame's Android Community experience and connect to the exact same `/inkframe/*` HumHub/dev-server JSON API.

## Included Features
- **Reddit-style Feed** (`c/Club · u/Author`, score, reply count, bookmark indicator, pull-to-refresh)
- **Clubs Directory** (`c/Club` listing and descriptions)
- **Discover** (Trending discussions powered by `/inkframe/discover`)
- **Inbox** (Unread badge on tab bar + unread status highlights)

## Running in Xcode (macOS required)
1. Open **Xcode 15+** on macOS → **File → New → Project → iOS → App** (Interface: SwiftUI, Language: Swift, Name: `InkFrame`).
2. Replace the generated `InkFrameApp.swift` with `ios/InkFrameApp.swift`.
3. Optionally set `INKFRAME_COMMUNITY_URL` in the Xcode scheme environment variables to your production or staging HTTPS HumHub URL.
4. Select an iPhone or iPad simulator (or physical device) and press **Run (`Cmd + R`)**.
