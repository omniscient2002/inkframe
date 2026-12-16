# Inkframe expansion research

December 11, 2026 · Research and product decisions for Inkframe 0.50.0

## Recommendation

Make **Shared Libraries** Inkframe’s next flagship addition. Let a family, book club, or group of creators browse one privately shared folder, contribute files, and open them in the right Inkframe reader or player. Put it under **Library → Shared** so it works across media. Start with a focused pilot using a folder on a host the group controls. Build **Podcasts** as the first new media section, then add **Saved Articles**. Develop search, collections, and private notes where they make these workflows easier.

This assessment is based on current source and public documentation. Relative priorities are product judgments. There are no device benchmarks, user-study results, or claims that the proposed integrations already work.

## What Inkframe has today

The workspace declares version 0.50.0 and Android API 28 as its minimum. It exposes Comics, Books, Audiobooks, Videos, and Music. The code includes PDF rendering in the comic flow, shelf search and organization, and dedicated music code for playlists, playback, lyrics, downloads, and session transfer. This makes a second music or video destination a low-value use of navigation. Inkframe already requests Internet access for network features. Preserve offline local playback and reading while making group access and remote downloads explicit actions.

## Expansion priorities

| Proposed addition | What the user gains | Effort and main dependency | Placement |
|---|---|---|---|
| Shared Libraries | A single mixed shelf that family or friends can contribute to and browse | High · host availability, access control, transfer reliability | Library → Shared |
| Cross-media collections and search | Keep a book, relevant episode, article, and video together and find any item quickly | Medium · durable item identities and location-aware links | Library and global search |
| Podcasts | Follow shows and listen offline without managing audio files by hand | Medium–high · RSS, episode identity, download management | Dedicated section after pilot |
| Saved Articles | Save an article from the Android share sheet and read it offline | Medium–high · extraction, sanitization, supported site coverage | Saved destination first |
| Documents and magazines | Search a report, follow a PDF outline, and resume long magazines | Medium · renderer capabilities across Android versions | Books sub-shelf first |
| Annotations and portable backup | Keep and export highlights, timestamped notes, and progress | Medium · format-specific anchors and relinking | Saved and Settings |
| Personal server browsing | Browse an existing home catalog and download directly into Inkframe | Medium per connector · server contracts and authentication | Add a source |
| Offline reference packs | Carry a self-contained reference archive for travel or study | High · large packages, search and content licensing | Optional experiment |
| Internet radio and photo albums | Live listening or general photo browsing | Medium · new playback or asset management workflows | Defer |

## Shared Libraries

### The experience

An owner chooses **Create shared library**, names it, and previews the specific folder and files members will see. Members join through an invitation, browse by type or contributor, and choose **Open** or **Keep offline**. A contributor chooses **Add files**, sees size and destination, and can resume a failed upload. Show when the catalog was last updated and distinguish **Available offline**, **Download required**, **Host unavailable**, and **Access removed**.

For example, a family can share home recordings, public-domain ebooks, and videos in one shelf. A club can share material it has permission to distribute, with each member keeping their own bookmarks and progress. An existing personal copy can be offered as a match where content identity is verified. A matching filename alone is insufficient. Organized folders and per-item media labels can coexist in one view. For ambiguous MP3s and PDFs, let the contributor confirm the media type.

### Hosting options and competitor evidence

| Approach | Evidence and fit | Decision |
|---|---|---|
| Existing private file server | Nextcloud demonstrates folder sharing, per-link controls, and upload-only file drops. A general-purpose folder supports mixed media and gives the group a persistent location it already controls. | First pilot. Use one tested Nextcloud/WebDAV configuration over HTTPS with named accounts. Let the host manage membership initially. |
| Phone hosting on the same Wi-Fi | Android provides local service discovery and user-granted folder access. Availability depends on the host phone and network. Android has platform-specific local-network access requirements. | Later for a temporary transfer session. Validate permission denial, sleep, and Wi-Fi isolation before offering it. |
| Folder synchronization | Syncthing has distinct send/receive modes and synchronizes file replicas. Bulk replication can consume storage and introduces conflict handling. | Advanced option through a user-managed local folder. Keep download-on-demand as the product default. |
| Dedicated media server | Jellyfin supports per-library access and warns about mixed-library metadata. Audiobookshelf provides per-user access and progress for its narrower media domain. | Consider dedicated connectors once the mixed-folder workflow is stable. |
| Inkframe-hosted service | Gives a group a simpler remote join flow and availability independent of the owner’s phone. It adds storage, bandwidth, account recovery, security operations, and abuse handling. | Revisit after private pilots show sustained use and the hosting costs are quantified. |

[Nextcloud file sharing](https://docs.nextcloud.com/server/stable/user_manual/en/files/sharing.html) · [Nextcloud WebDAV and app passwords](https://docs.nextcloud.com/server/stable/user_manual/en/files/access_webdav.html) · [Android file and folder access](https://developer.android.com/training/data-storage/shared/documents-files) · [Android local-network permissions](https://developer.android.com/privacy-and-security/local-network-permission) · [Syncthing folder modes](https://docs.syncthing.net/users/config) · [Jellyfin user access](https://jellyfin.org/docs/general/server/users/adding-managing-users/) · [Jellyfin library types](https://jellyfin.org/docs/general/server/libraries/) · [Audiobookshelf user access](https://audiobookshelf.org/docs/documentation/server-management/user-management/)

### Pilot design

- An administrator creates a dedicated host folder. Grant read access to approved readers and provide a distinct upload inbox to contributors. Publish uploads through owner review. Delegating permissions to the host makes the first integration testable. Later, an Inkframe-managed implementation can expose owner, contributor, and viewer roles with server-side checks.
- Index metadata and covers on demand. Cache the last catalog for browsing, and keep media downloads opt-in. Download to temporary storage, verify the expected length and available integrity metadata, then publish the completed local copy to the existing import path. If a transfer cannot safely resume because the source changed, restart it and explain why.
- Use the connected library ID plus a stable source item identifier when the backend provides one. Track revisions independently. For a path-only backend, treat a rename as disappearance and addition unless there is evidence to relink. Preserve local progress through confirmed matches and keep notes, ratings, and history on the device.
- Scope access to the shared folder and upload inbox. Avoid exposing the owner’s personal library or arbitrary paths. Use revocable Nextcloud app passwords and store them in platform-protected storage, exclude them from backups, enforce HTTPS, and avoid sending credentials to redirected origins.
- Explain access and offline behavior at join time. Removing a member blocks future server access when enforced at the host. A device that is offline learns about the removal on reconnection, and files a member already copied can remain with them. Deleting a shelf entry and deleting a local file should be separate actions.
- Start with complete downloads across media. Evaluate range-based audio and video playback later where the server and file format support it. Books and comics benefit most from opening an intact local copy. Use licensed, public-domain, or self-created fixtures for testing.

**Release gates.** Two members on separate Android devices can browse one shelf, contribute a file, and open verified copies of EPUB, CBZ, MP3, M4B, PDF, and MP4 in the appropriate existing flow. A viewer cannot upload, edit, or remove files. A removed user loses server access. A member’s unrelated files and reading position remain private. Interrupt transfers over slow Wi-Fi, kill the app, and test low storage, duplicate uploads, host downtime, access revocation, and offline reopening. The personal library must still start, open, and play while the share is unavailable. Record cold and cached catalog times and download memory use on Pixel 7 and a lower-end device before setting performance promises.

## Podcasts

AntennaPod establishes the baseline for feed subscriptions and OPML portability. Podcasting 2.0 defines publisher-provided transcripts and chapter metadata that can add practical value. Audiobookshelf provides a useful example of combining spoken-word libraries while retaining distinct audiobook and podcast workflows. Inkframe can reuse audio playback, progress, speed, and sleep controls while giving Podcasts an episode queue, download limits, played states, and a show-first interface. [AntennaPod subscriptions](https://antennapod.org/documentation/getting-started/subscribe) · [AntennaPod backup and export](https://antennapod.org/documentation/general/backup) · [Podcasting 2.0 namespace](https://github.com/Podcastindex-org/podcast-namespace/blob/main/README.md) · [Audiobookshelf overview](https://audiobookshelf.org/docs/documentation/introduction/)

Launch with pasted RSS URLs, OPML import and export, episode downloads, and airplane-mode resume. Accept feeds and playback URLs from their publishers and support user-imported audio. Start with manual refresh, then test optional scheduled refresh and Wi-Fi downloads. Add time-linked transcripts when the publisher supplies them. Use feed identity and stable episode IDs when available, with conservative fallbacks for malformed feeds. Prove duplicate-free refresh, preserved progress when an enclosure changes, bounded storage, and successful resume after app restart.

## Saved Articles

Readwise Reader brings articles and other reading formats into one place and documents highlight export. Readeck is a useful benchmark for clean article extraction, offline article reading, and recoverability when the clean view is insufficient. Inkframe’s opportunity is a simple Android flow. Share a URL from the browser, save a clean reading copy, and open it alongside the user’s books. Reuse typography and reading controls from Books. [Readwise Reader documentation](https://docs.readwise.io/reader/docs) · [Readwise export options](https://docs.readwise.io/reader/docs/faqs/exporting) · [Readeck for Android](https://play.google.com/store/apps/details?id=org.readeck.apps.android) · [Android sharing intake](https://developer.android.com/training/sharing/receive)

Keep the original link and capture date. Prototype Mozilla Readability against a fixture set before selecting it. Extraction and HTML sanitization are separate tasks in Mozilla’s documentation. Bound downloads, disable active scripts in saved content, and show a link-only fallback when extraction fails. Leave authenticated newsletters and background feed aggregation for later. Measure successful extraction across a fixed set of news, essays, developer blogs, long features, and pages with heavy scripting. Verify images and text reopen offline and saved copies make no background requests while being read. [Mozilla Readability implementation and security guidance](https://github.com/mozilla/readability)

## Documents and magazines

Start with PDF outlines, thumbnail navigation, per-document zoom, selectable text and search for supported text PDFs, plus a magazine sub-shelf for fixed-layout content. Retain the existing page renderer as a fallback. Android’s implementation guide and Jetpack PDF release notes describe different compatibility paths as the library evolves. Verify the exact artifact and its feature set on API 28, newer Android versions, and devices with different SDK extension levels. Treat OCR as a later opt-in feature for scanned documents and benchmark storage, latency, quality, and battery before indexing large libraries. [Android PDF viewer implementation](https://developer.android.com/develop/ui/views/layout/pdf/implement-pdf-viewer) · [Jetpack PDF release notes](https://developer.android.com/jetpack/androidx/releases/pdf)

## Features that make the library feel like one app

- **Mixed collections.** Put an EPUB, panel, video timestamp, and podcast episode into one ordered collection. Keep a shared collection’s membership separate from the shared files and private progress. A recipient can see when an item requires access to a shared library.
- **Global search.** Find by title, creator, series, file name, or source first. Add separate filters for highlights and explicitly indexed text. Cache search metadata locally and delimit private from shared results. Evaluate SQLite full-text indexing once catalog volume calls for it. [Android database full-text search documentation](https://developer.android.com/training/data-storage/room/defining-data#fts)
- **Notes and export.** Anchor an ebook quote to text and its position, a comic note to page and region, and an audio or video note to time. A human-readable Markdown export and a versioned restore archive meet different needs. Test changed editions and missing files, allow relinking, and keep exports under user control.
- **Personal sources.** Start with the shared-folder connector. Add OPDS if groups with calibre want richer book discovery, and test the actual server and standard versions against fixtures. Consider Jellyfin for music and video and Audiobookshelf for spoken word when there is demand. Each service is independently optional. [calibre Content Server](https://manual.calibre-ebook.com/server.html) · [OPDS standard](https://specs.opds.io/opds-2.0) · [Audiobookshelf API](https://api.audiobookshelf.org/)
- **Activity.** Build on the existing activity experience with an opt-in monthly recap, private ratings, and an explicit undo for manually marked completions. Keep completed titles, time spent, and distance through a book as separate measures. Skip counting overlapping playback sessions twice and keep recaps private by default.

## What to defer and how to decide

Offline reference packs have a credible niche demonstrated by Kiwix. Pilot linking an existing reference reader before taking on another archive format and catalog. Keep Internet radio inside Music if requests justify it. Photos and camera backups introduce asset-management workflows well beyond reading and listening. Defer public uploads, anonymous invites, and hosted distribution. A mixed private library delivers the core benefit with a smaller operating burden. [Kiwix offline reference ecosystem](https://kiwix.org/en/) · [Immich mobile backup](https://docs.immich.app/features/mobile-backup/)

Pilot Shared Libraries first with a household and a small club if both are available. Observe whether members can join without help, whether they add and open multiple media types, how often they return, and where transfers fail. Collect pilot feedback with consent and no default telemetry. Keep the next release focused on the two-device folder workflow and media handoff. Once that is reliable, prioritize Podcasts if users want recurring listening and Saved Articles if they mainly use Inkframe to gather material to read. Reserve new top-level destinations for workflows that people repeatedly return to.
