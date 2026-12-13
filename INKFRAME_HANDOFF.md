# Inkframe community handoff

## Resume here

Continue the production community, socials, and public sharing work in `/home/cassandra/fullapp`. The user wants Community, groups, and social actions to feel like Inkframe and stay inside the app. Use live server data. Keep HumHub as the source of truth for accounts, Spaces, memberships, follows, permissions, and moderation. Keep the native Android application, offline library, imports, reading progress, playback, and private sharing intact.

The most recent work is **native Block and Unblock**. The code is in the workspace, and the new server code was copied onto synthetic staging. Android unit tests and APK assembly passed. **The blocking APK was not installed or tested on the Pixel.** The latest APK that was installed and verified on the phone contains native post reporting.

### Blocking work to finish first

1. In `community/modules/inkframe/controllers/BlocksController.php`, return an idempotent `blocked: false` for an Unblock request when the target is absent from the caller’s own list. Do this before looking up the target. The current code can otherwise distinguish an existing hidden account from a nonexistent ID for Unblock. Confirm the no-op returns the same response for both.
2. Verify the latest server version after the explicit follow-removal change. The earlier staging test verified CSRF rejection, repeated Block and Unblock, the caller’s blocked list, reciprocal hiding in native People, and denial of the direct native discussion endpoint. The latest adjustment explicitly removes the viewer’s follow in addition to HumHub’s built-in handling. Verify that both follow directions are cleared, that native Following and club posts hide the author, and that unblocking does not recreate an old follow.
3. Add a repeatable block check to `community/staging/check-club-access.py`, restoring the initial synthetic relationship state after the test.
4. Install the blocking APK in place. On the Pixel, use the synthetic Stage Reader to search for Stage Collector, block them, inspect the Blocked people list, unblock them, and verify they reappear in People. Restore the original follow state. Confirm Android Back from the blocked list returns to People.
5. Audit HumHub handoffs separately. Upstream `Content::canView()` permits public content independently of a personal block. The native HTML discussion handoff, direct upstream post permalinks, and profile access need explicit checks before promising block enforcement across all surfaces. One staging profile request returned HTTP 400 during a block. Its corresponding unblocked response and raw public-post routes were not verified. Native endpoints currently check both block directions for post authors. They also omit blocked reply authors. Keep native authorization enforced server-side.

## Current implementation and verified behavior

| Area | Current state |
|---|---|
| Native Following | Real HumHub dashboard posts. Verified on Pixel and tested after membership revocation. |
| Native Clubs | Search, real club cards, member and invite-only badges, post previews, audience labels, Join and Leave. Verified on Pixel. Requests and invitations open in-app HumHub screens. |
| Native People | Search, Follow and Unfollow. Verified on Pixel that a followed profile’s post appears in Following and disappears after unfollowing. Full profiles open in the in-app HumHub view. |
| Posts and replies | Native text club posts and top-level discussion replies. Tested on Pixel. Server protects audience, membership, CSRF, author attribution, and retries. Nested replies, attachments, and required-topic posts use HumHub’s themed in-app screens. |
| Likes | Native Like and Unlike with live HumHub counts. Verified on Pixel and independently on staging. |
| Reporting | Native post report with reasons supplied by the official Report Content module. A Pixel report reached the real HumHub queue and the synthetic administrator dismissed it. A regular account was denied queue access and could not dismiss the report. The native feed offers an admin-only queue shortcut. Native comment reports and a native moderator queue remain unimplemented. |
| Blocking | Native controls and server enforcement are implemented in the worktree. Android build passed. Device verification and final privacy checks are pending as listed above. |
| Sharing | Private sharing and a separate public catalog already exist. Inspect `sharing/server.py`, `sharing/catalog.py`, `sharing/test_server.py`, and `PublicCatalogActivity.kt` before changing them. Public catalog uses its own server configuration. Global upload/search/download production readiness and shared identity with HumHub are still open. |

## Code map

- Android application package `dev.inkframe`. Main community entry and route construction are in `app/src/main/java/dev/inkframe/CommunityView.kt`. Native tabs and same-origin HumHub WebView are in `CommunityActivity.kt`. Feed, clubs, people, social write controls, and HTTP transport currently share `CommunityContentView.kt`. Public shelf and community link previews are in `CommunitySharing.kt`.
- HumHub extension is `community/modules/inkframe`. The newest work is in `controllers/BlocksController.php` and `services/ReadablePost.php`. Feed, club, and discussion controllers use the post author check. Review related code together when changing privacy.
- Community deployment and test instructions are in [community/README.md](community/README.md). Design references and original intent are in `INKFRAME_SOCIAL_ARCHITECTURE.md`, `INKFRAME_OPEN_SOURCE_COMMUNITY_RESEARCH.md`, and `research/mockups/SCREEN_ATLAS.md` with the community and sharing boards.

## Staging and Android verification

- Docker project `inkframe-community-stage`. The upstream HumHub 1.19 image and MariaDB are pinned. Loopback origin is `http://127.0.0.1:18766/`. Keep it separate from the earlier pilot on port 18765. The server has only synthetic fixtures, with guest browsing and anonymous registration disabled.
- Temporary Cloudflare origin used by the Pixel was `https://producer-club-second-parts.trycloudflare.com/`. Recheck it and the connector, as Quick Tunnel URLs expire. The connector process was started as tool session `33534`. The HTTPS staging proxy fix is in `community/staging/configure-tunnel.sh`. A temporary URL is not the production community address.
- Synthetic accounts are `stage_reader`, `stage_collector`, and `stageadmin`. Credentials are untracked local files in `community/`. The member file uses `name=password` lines. The admin file contains a raw password. Never print or copy secret values into logs, screenshots, handoff files, or chat.
- Deploy changed extension files with `docker cp community/modules/inkframe/. inkframe-community-stage-humhub-1:/data/modules-custom/inkframe/`. Run `/app/yii migrate/up --interactive=0` inside the container when migrations change. The upstream `reportcontent` 1.3.1 module is already enabled on staging. Its verified archive hash and installation instructions are in the runbook.
- Regenerate staging fixtures with `docker exec -i --user www-data inkframe-community-stage-humhub-1 php < community/staging/seed-clubs.php > /tmp/inkframe-stage-clubs.json`. This seeds synthetic fixtures only and restores baseline invite-only membership.
- Staging regression command:

```sh
python3 community/staging/check-club-access.py \
  /tmp/inkframe-stage-clubs.json community/members.stage.secrets.env \
  --verify-native-directory --verify-reactions --verify-publishing \
  --verify-discussions --verify-people --verify-membership --verify-revocation
```

- Build from the project root:

```sh
ANDROID_HOME=/home/cassandra/Android/Sdk ./gradlew --offline testDebugUnitTest assembleDebug
```

- The Pixel 7 was available over USB and uses the existing signing key at `/tmp/tmp.WcjX8ucbhQ/debug.jks`. Recheck the key and device before use. Only use in-place installation. The temporary helper `/tmp/inkframe-phone-ui.py` can inspect or tap explicit labels using ADB. Typical build signing and install:

```sh
/home/cassandra/Android/Sdk/build-tools/36.0.0/apksigner sign \
  --ks /tmp/tmp.WcjX8ucbhQ/debug.jks --ks-key-alias androiddebugkey --ks-pass pass:android \
  --out /tmp/inkframe-pixel.apk app/build/outputs/apk/debug/app-debug.apk
adb -d install -r /tmp/inkframe-pixel.apk
```

The latest known device build was `/tmp/inkframe-native-reports.apk`, installed and tested after assembly. The block build log is `/tmp/inkframe-native-blocks-build.log`. Files in `/tmp` and existing tool sessions may not survive the handoff. USB, Gradle cache, Docker, and live staging access used sandbox escalation. In this workspace snapshot Git metadata has previously been absent or inaccessible, so verify worktree status before making assumptions about commits.

## Production work that remains

- Durable HTTPS hosting, persistent storage, backup and tested restoration, app onboarding and account lifecycle, release monitoring, and deployment rollback. Do not expose the real library or use real books as public staging fixtures.
- Complete abuse workflows across posts, replies, profiles, and shared files. Verify moderator role boundaries, action auditing and abuse throttling, account deletion, and blocking across native and embedded screens.
- Keep private and public sharing separate. Public shelf previews must explicitly show the exact metadata being shared. Do not publish local paths, filenames, history, file hashes, or progress. Confirm catalog ownership and permissions before any production public publishing.
- Expand native profiles, club invites and applications, and deeper sharing only where the server access contract is verified. Public rankings and achievements still require opt-in design and a privacy and abuse review.
- Keep the overall goal active. The staging demo and working Android flows do not establish production readiness.
