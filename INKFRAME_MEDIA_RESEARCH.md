# Inkframe media expansion

Inkframe should expand from a personal reading library into a personal media library. Build Music and Videos as separate destinations, then add podcasts through publisher-provided feeds. Keep the app valuable in airplane mode, with separate playback behaviors, one import model, and user-owned data.

## What to add

| Priority | Addition | First version | Why it belongs |
|---|---|---|---|
| 1 | Music | Local tracks, albums and artists, Favorites, persistent queue, playlist import and export, background playback | Makes owned music useful without folding songs into the audiobook shelf |
| 1 | Video | Open without copying, video shelf, resume per file, selectable audio tracks, embedded and sidecar subtitles, fullscreen, picture-in-picture | Makes longer videos and offline collections easy to return to |
| 2 | Podcasts | Local episodes first, then direct RSS subscriptions, episode downloads, OPML, queue, chapters | Reuses audiobook controls while adding a repeatable subscription workflow |
| 2 | Structured video collections | Series and episode ordering, continue watching, watched state, manual corrections, timestamp bookmarks | Improves daily navigation for series, concert recordings and lectures |
| 2 | Learning collections | Group PDF notes, lecture videos, books, and recordings in a user-defined collection with timestamp bookmarks | Adds a use case across existing media without a new playback engine |
| 3 | Personal server access | Optional Jellyfin first, with explicitly chosen offline copies and clear server/profile boundaries | Useful after local playback and offline behavior are stable |
| 3 | Document and photo browsing | Finish PDF placement and image-folder browsing before evaluating standalone galleries | Existing PDF and image support meets part of the need |

A device gallery, live radio and broad social features would each add a separate browsing model. Revisit them only if they solve a demonstrated use case better than collections and direct import.

## Competitive evidence

| Benchmark | Documented strength | Inkframe opportunity |
|---|---|---|
| Spotify | Its Android app exposes a Local Files collection. Spotify documents crossfade between local files with matching sample rate and channel count, and lossless streaming on supported devices. | Put owned albums, folder navigation, portable playlists, and predictable queue edits first. Test offline use from a fresh launch. [Spotify Local Files](https://support.spotify.com/sg-en/article/local-files/) · [Spotify Lossless](https://support.spotify.com/us/article/lossless-audio-quality/) |
| Musicolet | The listing documents local playback, queues and playlists, embedded lyrics, batch metadata editing, and Android Auto. | Make queue changes legible with distinct Play now, Play next, and Add to queue actions. Keep tag edits reversible and portable. [Musicolet listing](https://play.google.com/store/apps/details/?id=in.krosbits.musicolet) |
| Poweramp | The listing documents equalization, ReplayGain and gapless smoothing. | Verify album continuity and replay normalization on real test audio before making an audio-quality claim. [Poweramp listing](https://play.google.com/store/apps/details?id=com.maxmpz.audioplayer) |
| VLC Android | VideoLAN documents broad file and network playback, audio and subtitle selection, and ISO playback. | Focus on fast open, per-file resume, saved language choices and a shelf that remembers series progress. Treat compatibility as a corpus to test. [VideoLAN distribution](https://get.videolan.org/vlc-android/) · [VLC Android listing](https://play.google.com/store/apps/details?id=org.videolan.vlc) |
| Just Player | Its repository documents Media3 playback, multiple subtitle types, picture-in-picture, and HDR on compatible hardware. | Match the friction of opening a single file and add an organized offline library. [Just Player source](https://github.com/moneytoo/Player) |
| AntennaPod | Its documentation explains subscribing by RSS address and importing OPML. | Share the mature audiobook transport while keeping episode downloads and subscription state separate. [AntennaPod subscription guide](https://antennapod.org/documentation/getting-started/subscribe) |
| Jellyfin | Its Android client connects to a separate Jellyfin server. | Treat server access as an optional connector. Cached content should remain usable if the server goes offline. [Jellyfin Android source](https://github.com/jellyfin/jellyfin-android) |

These sources establish product features. Relative speed, reliability, audio quality and device support require hands-on measurement.

## Music

- Library tabs for Albums, Artists, Folders and Playlists, with search over artist, album artist, album, track title and filename. Use disc and track numbers, preserve album order, and keep tracks with missing tags browseable.
- Persistent queue with separate Play next and Add to queue, reorder, shuffle, repeat, and clear. Store queue and last-played location separately from audiobook state. Resume the queue without automatically starting audio after restart.
- Distinct Now Playing surface with artwork, queue, lyrics, and output control. Keep screen-off playback, notification controls, audio focus and headset behavior in the playback service.
- Start format fixtures with MP3, AAC/M4A, FLAC, PCM WAV, Opus and Vorbis. Test VBR seek, corrupted files, metadata edge cases, and Android decoder differences.
- Add M3U/M3U8 import and export, embedded and sidecar lyrics, album ReplayGain, then EQ. Test gapless boundaries with continuous audio before adding optional crossfade. Use app-local metadata overrides initially.

## Video

- Support one-off opening and user-selected library folders. Show Watch next, resume time, duration, resolution and unavailable-source status. Keep audio language, subtitles and fit preferences per title.
- Build fullscreen landscape and portrait controls, precise scrubbing, speed, fit/fill, audio track selection, subtitles, and picture-in-picture. Include visible controls and accessible labels for gesture equivalents.
- Start with MP4 H.264/AAC, MP4 HEVC/AAC and WebM VP9/Opus; try MKV with explicit video, audio and subtitle combinations. Treat HEVC, AV1, HDR, Dolby Vision, DTS and lossless multichannel configurations as capability-dependent until tested. Test subtitle encodings, bidi text, multiple audio tracks, resumability and malformed files. Container recognition alone does not establish decoder support. [Media3 supported formats](https://developer.android.com/media/media3/exoplayer/supported-formats)
- Add server and network shares after the local experience is stable. Assess native fallback only for measured codec gaps, with separate license, binary-size, security, thermal and ABI review.

## Architecture and rollout

1. **Prototype in isolation.** Evaluate a stable Media3 release against Inkframe’s current build and API 28 minimum. Use Android platform decoders initially. Compare direct file open, fast seek, audio focus, display rotation, and low-memory recovery on the Pixel 7 and a lower-end device. [AndroidX Media3 release notes](https://developer.android.com/jetpack/androidx/releases/media3)
2. **Shared indexing, separate product state.** Keep source IDs stable when names and metadata change. Store track and album metadata, video progress, and playlist/queue state in a local database. Use user-granted document access for large media, with an explicit option to create offline copies. Test revoked grants, disconnected providers and removable storage. [Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)
3. **Ship Music and Video separately.** Music requires reliable background play, durable queue edits and explicit interruption behavior. Video requires predictable open/resume, tracks, subtitles, and a useful error for unsupported codec combinations. Keep the existing audiobook chapter and cross-track resume behavior covered by regression tests during any playback-service migration. [Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
4. **Measure the quality claim.** Compare matched local files across Inkframe and competitors under the same brightness, device, decoder and output conditions. Record cold/warm open to first presentation, seek-to-resume, dropped frames, thermal behavior, memory, battery and queue/open/resume task success. Publish the tested codec matrix and distinguish sample results from general claims.
5. **Add podcasts and server access.** Use publisher RSS feeds and direct audio enclosures. Keep an offline-only workflow for local episodes. Add user-controlled exports for playlists, progress and bookmarks before attempting multi-device sync.

The strongest first release is a Music player built around a durable local queue and a Video player built around reliable resumes and subtitles. Podcasts are the next destination because they reuse the listening experience and add a clear workflow of their own.
