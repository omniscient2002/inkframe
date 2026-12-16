# Inkframe profiles, clubs, and achievements

Center the social experience on **My Library**, a personal profile that can showcase comics, books, audiobooks, music, and video on curated shelves. An optional account connects the profile, clubs, and private shared folders. Following a profile or joining a club grants access to posts within their chosen audience. Access to files comes from shared-folder membership or a deliberate public publication.

Goodreads establishes an annual challenge baseline. Letterboxd offers useful references for visual lists, favorites, diaries, and a follows-based feed. Inkframe can let the same person publish a comic reading order, an audiobook recommendation list, and a film shelf. [Goodreads Reading Challenge](https://www.goodreads.com/blog/show/3144-join-the-goodreads-reading-challenge) · [Letterboxd profiles and diaries](https://letterboxd.com/welcome/?register=true)

| Screen | First release | Follow-up |
|---|---|---|
| My Library | Handle, bio, avatar, pinned favorites, curated shelves, audience preview | Profile themes and annual recaps |
| Shelf | Manual ordering, mixed media, audience setting | Collaborative collections |
| Activity | Private diary, completions, undo, milestones | Selected entries shared to a chosen audience |
| Following | Chronological reviews and shelf updates | Feed filters and opt-in notifications |
| Clubs | Member roster, featured title, spoilers, challenge | Moderated discussion and buddy reads |
| Rankings | Opt-in club leaderboard with a score breakdown | Public seasons after moderation and abuse validation |

Place Shared inside Library and social discovery inside Community. Open My Library from the user avatar. Prioritize the shelves and covers in the profile layout. Preview the chosen audience before publishing. A social title card shows a download action only when the person already has download access.

## Data and authorization

Use the same account identity as hosting once the managed account service is available. Give profiles, shelves, reviews, follows, blocks, clubs, achievements, and challenges separate domain tables and endpoints in the same backend. Store profile visibility and the audience of each post and shelf. Record local activity on-device by default. A published shelf copies selected metadata and can reference a canonical work or edition. Keep local filenames, file hashes, bookmarks, and playback sessions out of social records.

A protected profile requires follow approval. Audiences are private, approved followers, club members, or public. Posts must pass both the profile and item audience checks. Block rules apply to profile, feed, search, and ranking surfaces. Implement report, block, and moderation tools alongside profiles and reviews. Account deletion queues cleanup of derived search and feed records. [Google Play user-generated content policy](https://support.google.com/googleplay/android-developer/answer/9876937)

Build the first feed with indexed chronology in PostgreSQL and a stable cursor of publication time plus post ID. Recheck permissions and blocks on reads. Use the hosting outbox pattern to update public profile search and derived counts. Keep the local library usable during online outages.

## Achievements and rankings

Start with private goals and milestones. Count an explicitly logged completion, which users can undo. Use stable award IDs derived from the user, rule version, and qualifying window to make offline retries idempotent. Offer sharing per milestone. Examples include completing a first graphic novel, finishing a series, and reaching a personal audiobook goal.

Begin rankings with opt-in club seasons. Freeze the rules for the season, deduplicate work completions, cap qualifying entries per day, and give tied scores the same rank. Keep media categories visible and explain each score. Treat completions as self-reported. Offline app activity cannot establish that a human consumed an entire work. Recompute the ranking when a completion is withdrawn. Avoid global charts of background playback time or upload volume.

## Delivery sequence and release tests

1. **Private file sharing.** Prove two members can access the same file and that an unrelated account cannot list or fetch it. The loopback API comes before Android and managed identity.
2. **Offline profile and goals.** Build the personal profile, mixed shelves, private diary, and undoable milestones.
3. **Online profiles and follows.** Add explicit publishing, protected profiles, reviews, reporting, blocking, and spoiler controls.
4. **Clubs and rankings.** Add seasonal leaderboards and moderation. Expand to public challenges after the scoring and abuse controls hold up in a club pilot.

Acceptance tests should cover profile privacy, post visibility after blocking, idempotent scores after offline retries, and isolation between club membership and file permissions.
