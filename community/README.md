# Inkframe community deployment

HumHub owns community identities, Spaces, posts and moderation. Inkframe has a native Following feed, People directory, club directory, and club post list backed by the Inkframe HumHub module. Discussions, reply threads, and text replies are native. Invitations and other same-origin HumHub pages open in the themed Community activity. Explicit external links and identity-provider handoffs can open the system browser. The staging instance uses an independent database and upload volume. After a community address is configured, the main Community tab opens the native Following feed directly. Following, Clubs, and People use the app’s shared bottom navigation. Connection settings and saved club shortcuts are in Options.

## Local staging

Run from the repository root with Docker Compose. Create an ignored `community/stage.secrets.env` from `community/.env.example` and supply independent random database credentials. Use the same project name for subsequent commands to retain the staging volumes.

```sh
docker compose -p inkframe-community-stage --env-file community/stage.secrets.env \
  -f community/compose.yaml -f community/compose.stage.yaml up -d
```

For a fresh instance, open `http://127.0.0.1:18766/` and finish the HumHub installer. Use the built-in administrator and set its username and email to `stageadmin` and `admin@example.invalid` if running the smoke suite. Create two regular synthetic accounts with the CLI or administration UI. The suite expects `stage_reader` and `stage_collector` using their matching `@example.invalid` email addresses. Store their credentials locally as `username=password` lines in the ignored `community/members.stage.secrets.env` with mode 0600.

Seed and check the synthetic clubs with PHP in the container and Python with Requests and Beautiful Soup on the host.

```sh
docker compose -p inkframe-community-stage --env-file community/stage.secrets.env \
  -f community/compose.yaml -f community/compose.stage.yaml exec -T --user www-data humhub php \
  < community/staging/seed-clubs.php > /tmp/inkframe-stage-clubs.json
python3 community/staging/check-club-access.py /tmp/inkframe-stage-clubs.json \
  community/members.stage.secrets.env
```

Pass `--verify-revocation` to revoke and restore the synthetic reader while reusing the same authenticated session. The script checks the existing private post and direct attachment URLs before revocation, immediately after revocation, and again after restoring membership. It compares the authorized download against the fixture bytes. Run the seeder as the web worker so its generated attachment is readable by HumHub.

The script verifies access to actual rendered post permalinks. The open club is visible to signed-in members. The invite-only post is visible to the invited member. The unrelated member is denied the invite-only post and its attachment. Guests are denied both club posts and the attachment. The seeder also disables anonymous signup and guest access on the synthetic instance.

## Native club directory

Install the Inkframe module on the pinned HumHub staging release. For the default Compose project:

```sh
docker cp community/modules/inkframe inkframe-community-stage-humhub-1:/data/modules-custom/inkframe
docker exec inkframe-community-stage-humhub-1 /app/yii module/enable inkframe
docker exec inkframe-community-stage-humhub-1 /app/yii migrate/up --interactive=0
```

Pass `--verify-native-directory` to the access suite to check the member-scoped club directory, published club posts, and Following feed endpoints. Pair it with `--verify-revocation` to verify the directory against an already-open session after removing and restoring membership. Android uses the embedded web session on the same HTTPS origin and keeps directory responses in memory. On installations without the module, the in-app web directory is available. The native club screen displays bounded text previews and post audience labels. Likes use the same HumHub service as the full discussion, with the signed-in account and the session’s CSRF token. Original post formatting and invitations use HumHub’s permission-checked web screens.

## Native club member roster

Club posts offer **View members** when HumHub allows the viewer to see the roster. The roster uses the signed-in session, excludes blocked and hidden users, and links to native profiles when the viewer may access them. The native directory smoke suite checks roster access before and after revocation.

## Native club membership

Open clubs offer Join when HumHub allows immediate membership. Approval-only clubs offer Request to join with a message for moderators and show Pending until approved. Retrying a pending request preserves the original message. Members can leave when HumHub’s policy permits it, with an explicit confirmation. Club administrators can review, approve, or decline pending requests inside Inkframe. The app uses HumHub’s membership transitions and requires the same reviewer roles, an active session, and a CSRF token. Invite-only flows still use HumHub inside Inkframe. Successful membership changes affect Following through HumHub’s dashboard filters.

Pass `--verify-membership` to verify CSRF protection, invite-only denial, repeated Join and Leave requests, and feed changes. The test restores the synthetic collector's original membership.

## Native club publishing

The native text composer appears for members who can create posts in that club. It defaults to club members only and offers a wider audience only when the club and the user permit it. Clubs that require topics still use the in-app HumHub editor. Publishing uses the signed-in session, CSRF validation, and a database-backed request ID so the same retry does not insert a second post.

Pass `--verify-publishing` to exercise the synthetic invite-only club. The smoke test leaves one clearly labeled staging post, reuses its request ID on later runs, and checks that unrelated or revoked members cannot publish.

## Native discussions

Native discussions show top-level replies and open each reply thread in Inkframe. Both levels offer a text composer when HumHub permits comments on the original post. Replies inherit the post’s audience. Native discussions list post attachments and save them via the Android document picker. The server rechecks post and file access on download. The native transfer limit is 100 MiB per attachment.

Pass `--verify-discussions` to exercise a labeled reply in the staging private club. It checks CSRF, author attribution, and duplicate prevention. Together with `--verify-revocation`, it verifies that a removed member cannot read or write replies with their existing session.

## Native People directory

Search and Follow or Unfollow use HumHub’s People access and follow rules. Hidden profiles and accounts blocked in either direction are excluded from the native directory and cannot be opened through a direct native profile request. A member profile shows up to ten recent posts allowed by HumHub and the About field when the viewer can read it. Follow, Block, and Share profile link are available on the native profile. Author names in feed posts, club posts, and replies open profiles when the viewer has access. Back returns to the originating feed, club, discussion, or reply thread.

Pass `--verify-people` to check signed-out denial, CSRF, repeated Follow and Unfollow requests, and the matching change to Following. The suite restores the original follow state of the synthetic reader.

## Reporting and moderation

Enable HumHub's upstream Report Content module to expose native post and reply reporting. Staging uses release 1.3.1 for HumHub 1.19. Its package declares AGPL-3.0-or-later. Keep the upstream source and license information with deployment records. [Marketplace release](https://marketplace.humhub.com/module/reportcontent/downloads) · [Upstream source](https://github.com/humhub/reportcontent)

Download the official `reportcontent-v1.3.1.zip` release and verify SHA-256 `036caf0ae5399801a8212b520e81eafeeccb1286ec035fc5cb78649e2bae1c08`. Extract the `reportcontent` directory, then run:

```sh
docker cp reportcontent inkframe-community-stage-humhub-1:/data/modules/reportcontent
docker exec inkframe-community-stage-humhub-1 /app/yii module/enable reportcontent
```

Native post and reply reports pass the same read and report permissions as HumHub and require the signed-in session's CSRF token. They enter the upstream moderation queue. System administrators can open **Moderation** from the native feed. Eligible club moderators use the club's HumHub settings. Private reports about club administrators go to system administrators.

## Native identity

The authentication chain in the official REST 0.12.10 source includes optional JWT, API bearer and Basic authentication plus an impersonation filter. The chain has no OAuth access-token adapter. HumHub's separate OAuth2 Server offers consent and PKCE for identity. Treat access to REST content under the same OAuth identity as a separate integration gate. The embedded community uses HumHub’s normal web session. The native Following feed uses the embedded session and HumHub’s dashboard stream rules. Native likes validate the same session and CSRF contract as HumHub web writes. Pass `--verify-reactions` to test changes and restore the original reaction on the synthetic private post. Combine it with `--verify-revocation` to verify that the existing session loses permission to react. Verify the behavior of account revocation and enforced two-factor authentication before enabling any native credential flow.

[REST 0.12.10 release](https://github.com/humhub/rest/releases/tag/v0.12.10) · [REST authentication chain](https://github.com/humhub/rest/blob/v0.12.10/components/BaseController.php) · [HumHub OAuth2 Server](https://marketplace.humhub.com/module/oauth2server/description)

## Hosted deployment gates

Use a stable HTTPS origin with persistent database and upload volumes. Back up both the database and uploads and validate restoration to a separate project. Before onboarding users, verify registration and invitation settings, report handling, account deletion, private post and attachment access, membership revocation, and Android browser handoff against that origin. The local permalink suite covers a subset of those gates.

A Cloudflare Quick Tunnel can provide temporary HTTPS for the synthetic demo. It exposes a local origin while the connector runs. Persistent hosting still requires a host for HumHub and MariaDB. For the loopback-only Compose staging deployment, run `bash community/staging/configure-tunnel.sh` before exercising the public URL. This trusts the staging Docker gateway for the forwarded scheme and keeps HTTPS redirects and session cookies secure.

[HumHub Docker installation](https://docs.humhub.org/docs/admin/installation-docker) · [HumHub backup guide](https://docs.humhub.org/docs/admin/backup/) · [Cloudflare Quick Tunnels](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/)

## Discover

The native Community tab opens a signed-in, versioned recommendation endpoint at `inkframe/discover`. Apply module migrations to create the interest and dismissal tables. Following defaults to **New** with chronological pagination. **Hot** ranks up to 80 recent candidates from the same signed-in feed, using a logarithmic net vote score and a 24-hour age scale, then returns up to 20 eligible posts. Distinct top-level participants from the past 48 hours add an 8% boost each, capped at five. The post author, disabled accounts, and accounts blocked in either direction do not contribute. **Top** ranks the full eligible 24-hour, seven-day, or 30-day window (seven days by default) in MariaDB by net votes, breaking ties by creation time and ID. It returns up to 20 posts. Ranked sorts return one page. Discover is a separate surface for people and club recommendations.

People are ranked by explicitly selected shared interests and bounded two-hop paths through public profiles. People can also be suggested through shared public clubs. Club ranking uses topic fit, public membership connections, and a capped activity signal that weights each distinct public contributor by the age of their latest post, with a seven-day half-life and a 30-day cutoff. Roster signals require public profiles and public clubs with a visible roster. The endpoint filters hidden profiles, blocks, existing follows, private clubs, memberships, pending applications, and dismissals at request time. Saved interests personalize the account’s own results. Interest discovery is off by default. A member must opt in before those interests can suggest their profile to someone else or appear in a shared-interest explanation. Turning it off removes that signal on the next request. Run `python3 community/staging/check-discover-interests.py` to verify both directions of that preference. Suggested people and clubs can be dismissed and immediately restored using Undo.

The baseline has no impression logging or learned ranking. Run `python3 community/staging/check-discover-rosters.py` to test both roster signals and verify that hiding a roster removes them immediately. The script restores the synthetic fixture state. The ranker reduces repeated topics and applies a smaller capped penalty when the same source dominates, using each candidate’s strongest score contribution. Unclassified cards carry no topic penalty. The last slot can promote a club with a small visible public roster and recent activity when it is relevant and scores at least 65% of the regular choice. The ranker test in `community/staging/check-discovery-ranking.php` checks that slot, topic diversity, and deterministic ties. Discover pages use a signed cursor tied to the viewer and current interests. Each page reruns eligibility and excludes prior results. A pagination run expires 15 minutes after it starts, and the app offers to return to the first page. The app offers up to four pages per run. Run `python3 community/staging/check-discover-pages.py` to check cursor tampering, account isolation, and a club turned private between pages. Cohort evaluation and production hosting remain open.


### Post votes

Android can upvote, downvote, or clear a vote on an eligible post. Upvotes use HumHub likes. Downvotes are private and count toward the public net score. When a HumHub web like and an Inkframe downvote coexist, the web like takes precedence while it exists. Android vote changes clear the opposite vote. Existing Android builds can continue using the legacy like endpoint fields. Apply the downvote migration before serving the updated module. Run `python3 community/staging/check-post-votes.py` for score, duplicate request, and transition checks.

## Default community in release builds

Set Gradle property `inkframeCommunityUrl` to the deployment’s stable HTTPS HumHub base URL. A new install opens that community directly from the Community tab. User-entered servers take precedence, and Disconnect persists until the user reconnects or selects **Use default community**. Builds without the property retain manual setup. The phone’s temporary Cloudflare demo URL is unsuitable as a release default.

```sh
./gradlew --offline -PinkframeCommunityUrl=https://community.example.org assembleDebug
```

## Staging backup and recovery drill

Run these from the repository root against the synthetic staging project. The snapshot command briefly stops the HumHub web service to avoid writes between the database dump and storage archive. It restarts the source service even if the backup job fails. The pinned HumHub image writes database, configuration, modules, themes, and uploads into a single archive. The archive and its checksum stay in a private temporary directory.

```sh
snapshot=$(bash community/staging/snapshot.sh)
bash community/staging/restore-drill.sh "$snapshot" /tmp/inkframe-stage-clubs.json
```

The drill checks the archive checksum, restores into a fresh localhost-only project with independently generated database credentials, and runs the staging access suite against that instance. It checks sign-in, post visibility, the native API, and private attachment bytes. It removes the isolated instance and its volumes afterward. The source database and storage remain in place.

For production, provision encrypted off-host storage and set the retention and recovery targets before onboarding users. Back up any external object storage, credentials, and deployment configuration separately. Repeat the restore drill with the production topology while isolated from production networks and outbound notifications. [HumHub backup and restore guide](https://docs.humhub.org/docs/admin/backup/)

## Community inbox

The **Inbox** button in Following shows HumHub web notifications for replies, mentions, and membership decisions. The endpoint only reads records addressed to the signed-in account, checks author blocks and current content access, and returns no post text or destination URL in the list response. Opening an item rechecks access and marks it read under the same session before showing its destination inside Inkframe. Push delivery and native notification preference controls are still open.

Use **Watch discussion** on a post to enable reply notifications through HumHub’s existing post subscription. **Stop** disables those notifications for that discussion. A watch is independent of the private bookmark and respects the account’s notification preferences.

## Synthetic club pilot

Run `bash community/staging/seed-pilot.sh > /tmp/inkframe-stage-clubs.json` from the repository root. It requires the existing synthetic accounts on the staging container and adds Comics & Manga, Book Club, and Music as signed-in-only clubs with immediate joining. The three use real HumHub topic tags, a synthetic host, and one labeled discussion each. Re-running the command keeps the club and discussion identities. Use the pilot to test Discover with Manga, Audiobooks, or Music interests and to exercise joining and discussions. Production still requires real hosts and their own first posts.

## Account lifecycle

Open Community → Options for the community account, notification preferences, and deletion. These use the connected HumHub session inside Inkframe. The HumHub account menu provides sign-out. Account deletion follows the server’s password and ownership policy and leaves the local Android library and reading history intact. A synthetic deletion drill verified session invalidation and cleanup of discovery records. Android push delivery still requires a separate production configuration.

First-time Discover shows an optional interest picker above recommendations. Saving interests or selecting **Skip for now** records that the picker was reviewed for that account. Sharing and muted topics are independent settings. Run `python3 community/staging/check-discover-onboarding.py` for a fresh-account regression check against synthetic loopback staging.

Cold-start retrieval samples up to 2,048 recent visible posts and proposes up to 50 active clubs based on distinct contributors. A recommended club needs a matching interest, visible membership connection, or at least 0.5 weighted recent contributors. New clubs with no qualifying signal do not fill unused slots. Run `python3 community/staging/check-discover-activity.py` to verify activity retrieval and immediate visibility filtering.

**Mute topics** hides clubs tagged or named for those topics and removes the selected topics from interest-based people matching. A person can still be recommended through an independent public connection. Following, saved interests, and interest-sharing settings stay intact. Changing mutes invalidates an existing Discover cursor. Run `python3 community/staging/check-discover-mutes.py` after seeding the pilot clubs to verify account isolation and clearing a mute.

Run `python3 community/staging/check-discover-graph.py` for a reversible two-hop graph fixture and a 30-request loopback timing sample. Discover counts bounded intermediate degree in MariaDB and fetches only IDs for intermediate follow and roster edges. This benchmark is a smoke check on a small synthetic graph. It cannot establish public HTTPS or production-cohort latency.

## For You pilot

Open Community → Following → **For You**. The separate feed uses explicitly selected Discover interests, topic mutes, aggregate post votes, and recency. It retrieves public posts from public enabled clubs over the past seven days, excludes marked spoilers, and checks current access before serving cards. It gives preference to a mix of authors and clubs and returns up to 20 posts. The feed can show recent public posts when a member has no interests selected. Private reading history, imported files, bookmarks, and playback are outside the ranker.

## Discussion search

Open the search icon in Following, then choose **Posts** or **Replies**. Posts search titles, author names, and text. Replies search the message and open the matching branch. Both views support a topic filter from a post label. Search excludes spoiler-marked discussions and checks current post and author access before displaying any result.
