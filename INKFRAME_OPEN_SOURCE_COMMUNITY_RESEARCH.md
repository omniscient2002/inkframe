# Open-source community platforms for Inkframe

## Decision

Pilot **HumHub Community Edition** as the community backend. Its Spaces map to clubs, including a comics discussion space, a book club, or an album-of-the-week group. It already has profiles, user follows, posts, replies, likes, and streams. Its free official REST module documents Spaces, posts, comments, likes, notifications, and user operations. The module remains beta, so native Android coverage must be verified against a pinned server release. The December 3, 2026 marketplace release is REST 0.12.10 for the HumHub 1.19 line. [HumHub core](https://github.com/humhub/humhub) · [Core releases](https://github.com/humhub/humhub/releases) · [REST API manual](https://marketplace.humhub.com/module/rest/manual) · [Space OpenAPI definition](https://github.com/humhub/rest/blob/master/docs/swagger/space.yaml)

**NeoDB is the best match for media catalog features.** It is an AGPL-3.0 project with an operating community, collections, ratings, and reviews across books, music, films, and podcasts. It documents a NeoDB catalog and collection API, plus Mastodon-compatible social API support. I found no documented first-class club system suitable for the requirements. Validate comic and manga edition coverage on actual titles before relying on it. Consider optional review and collection import once the community pilot works. [NeoDB overview](https://neodb.net/) · [NeoDB API](https://neodb.net/api/) · [NeoDB releases](https://github.com/neodb-social/neodb/releases)

| Platform | Why it fits | Main gap for Inkframe |
|---|---|---|
| HumHub | Spaces with visibility and join policies, feed, profiles, follows, posts, comments, likes | Generic content model. Confirm follow mutations, member-scoped API authentication, reporting and blocking before promising native parity |
| Discourse | Groups and category permissions, threaded discussions, likes, mature moderation, documented user API key flow; official Follow plugin | Clubs map to groups plus categories. Native client coverage of plugin actions needs proof |
| NeoDB | Multi-media identity, ratings, lists, reviews, external community and APIs | Club membership and moderation workflow unverified |
| BookWyrm | Federated reading, bookshelves, reviews, following, reading goals | Books first. Integration sources document federation and expose a long-running client API discussion; native client coverage needs proof |
| Friendica | Public and private groups, personal follow graph, Mastodon-compatible API | Group-specific client coverage needs endpoint verification; general-purpose social experience |
| NodeBB | Groups, discussion categories, open-source forum, published read/write API specifications | Forum-oriented. Validate exact member and social actions in a native pilot |

[Discourse API](https://docs.discourse.org/) · [Discourse user API keys](https://meta.discourse.org/t/user-api-keys-specification/48536) · [Official Follow plugin](https://github.com/discourse/discourse-follow) · [BookWyrm project](https://github.com/bookwyrm-social/bookwyrm) · [BookWyrm federation](https://github.com/bookwyrm-social/bookwyrm/blob/main/FEDERATION.md) · [BookWyrm client API discussion](https://github.com/bookwyrm-social/bookwyrm/discussions/2662) · [Friendica releases](https://github.com/friendica/friendica/releases) · [Friendica API](https://wiki.friendi.ca/docs/api-mastodon) · [NodeBB repository](https://github.com/NodeBB/NodeBB) · [NodeBB OpenAPI source](https://github.com/NodeBB/NodeBB/tree/master/public/openapi)

## Integration design

- **Hosted community first.** Deploy an unmodified HumHub Community Edition pilot. Seed Books, Comics & Manga, and Music Spaces. Open the site from Inkframe’s optional Community entry using a browser tab. This immediately exposes the tested web UI for joining, composing, and moderation after the instance is configured. Self-hosting provides the software and moderation tools. An Inkframe instance builds its own membership.
- **Native screens second.** Wrap the pinned API behind a small Inkframe adapter. Native entry points are club discovery, club feed, post detail, reply, and like. Keep browser links for unsupported or unverified actions. Confirm the separate browser OIDC login and API user-auth story with real accounts. Send user actions under the user’s identity. Keep any privileged integration credential server-side. Test club privacy, revocation, and user blocking across API and web views. [HumHub OIDC documentation](https://docs.humhub.org/docs/admin/oauth) · [REST version and permission history](https://marketplace.humhub.com/module/rest/changelog)
- **Media identity.** When someone shares from Inkframe, send only selected display fields such as title, creator, media type, and optional public catalog URL. Keep original files and local paths in the private library. My Library shelves, achievements, and club challenge scoring use Inkframe’s domain rules. A generic badge or reaction does not count a completed book or listening milestone.
- **Private sharing.** Keep the two-member hosting prototype as its own flow. A club post can link to a private share. The file service authorizes the recipient separately. HumHub and NeoDB community attachments or catalog links do not implement the proposed global search and distribution of user-uploaded books or albums. Defer the public file marketplace and launch community discussion with public references and explicit private shares.

## Open-source due diligence

HumHub Community core is AGPL-3.0, with optional commercial licensing and mixed marketplace offerings. The REST module is listed as free and has a source repository. Confirm the license for its exact release artifact and every selected module before redistribution, and review source-availability obligations before modifying a network-served component. NeoDB identifies its server as AGPL-3.0. Discourse Follow is GPL-2.0 and NodeBB identifies GPL-3.0 on its repository. Keep the first pilot on upstream releases and integrate over documented interfaces. [HumHub licensing](https://www.humhub.com/licenses/) · [HumHub REST source](https://github.com/humhub/rest) · [NeoDB license declaration](https://github.com/neodb-social/neodb) · [Discourse Follow license](https://github.com/discourse/discourse-follow) · [NodeBB license declaration](https://github.com/NodeBB/NodeBB)

## Proof before committing

Test three accounts against the exact versions selected for the pilot. A member joins a public club, follows another account, publishes a post, replies, and likes it. A moderator can act on a report. A non-member cannot see an invite-only club’s feed, attachments, or activity through direct API queries. Prove that signing out, leaving a club, and revoking access clear or isolate private cached data. Check that the Android client and native API share the same identity and permissions. If HumHub cannot meet these gates without a large custom extension, trial Discourse with permissioned categories and the official Follow plugin.

This was a source and API review. No candidate was installed or device-tested in this pass.

## Android pilot status

The app now has a Community destination and a Join Community entry from onboarding. Connect a HumHub installation using its HTTPS site URL. The app hands off sign-in, registration, feeds, and discussions to the browser. A user can pin club shortcuts by pasting HTTPS URLs from the same server, using its pretty URLs. Inkframe stores only the site address and shortcuts. The current build does not perform HumHub API sign-in or sync native posts, follows, or memberships yet. No community server is bundled or configured by default.

Inkframe can now preview a pinned shelf and send its display titles through Android’s share sheet, or copy those titles and open the connected HumHub site for posting. Community can also preview and share saved club links and pasted HumHub post or profile links. The link remains subject to HumHub’s visibility rules.

For guest-facing sharing, configure a HumHub Community Edition instance on HTTPS and connect its base URL in Community. Enable guest access only for a community intended to have public content. Publish a test post with the public audience and check its copied permalink in a signed-out browser. Repeat with a private post to verify that the same sharing flow respects the access decision. For setup and visibility controls, see [HumHub Docker installation](https://docs.humhub.org/docs/admin/installation-docker) and [user management](https://docs.humhub.org/docs/user/user-management/).

A loopback HumHub 1.19 pilot verified sign-in and permalink permissions with synthetic posts. An authenticated author could open both fixtures. A signed-out browser received HTTP 200 for the public post and HTTP 401 for the private post. The local test did not provision an internet-facing deployment.
