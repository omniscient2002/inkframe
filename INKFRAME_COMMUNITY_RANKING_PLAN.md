# Inkframe Community ranking and engagement plan

Inkframe should help readers find the next discussion, club, or work worth returning to. Make a useful answer, a trustworthy recommendation, or a productive club visit the success event. Use session length only for diagnosis. Keep the library and offline reading independent of Community ranking.

## What to borrow

| Reference | Design decision |
| --- | --- |
| Reddit separates personalized discovery from Following and describes votes, freshness, comments, post type, and user feedback as inputs. Its archived implementation illustrates recency plus diminishing returns on votes and a confidence-aware reply sort. | Give people explicit feeds and sorts. Treat historical formulas as comparison baselines and build Inkframe’s own ranker. |
| YouTube describes using satisfaction surveys alongside behavioral signals. | Evaluate whether readers found something worthwhile. Collect occasional optional feedback in the pilot and measure valuable actions alongside repeat visits. |
| Instagram Explore describes a staged retrieval and ranking system with integrity filtering. | Separate candidate selection, scoring, diversity, and eligibility. Use HumHub and MariaDB for the initial scale with bounded PHP reranking. |

[Reddit’s current recommendation documentation](https://support.reddithelp.com/hc/en-us/articles/23511859482388-Reddit-s-Approach-to-Content-Recommendations) · [Archived Reddit sorting implementation](https://github.com/reddit-archive/reddit/blob/master/r2/r2/lib/db/_sorts.pyx) · [YouTube’s recommendation system](https://blog.youtube/inside-youtube/on-youtubes-recommendation-system/) · [Instagram Explore engineering](https://engineering.fb.com/2023/08/09/ml-applications/scaling-instagram-explore-recommendations-system/)

## Feed, discovery, and search

| Surface | Retrieval and ranking | Reader controls |
| --- | --- | --- |
| Following | Joined clubs and followed profiles. New is chronological with a stable time and ID tie-break. Hot favors early, broad participation and freshness. Top uses net votes within the selected time window. | New, Hot, and Top. Top gains 24 hours, 7 days, and 30 days when indexed queries can serve each window accurately. |
| For You | Retrieve separate pools for relevant topics, public activity in nearby clubs, discussions around intentionally shared works, and active smaller clubs. Score and mix the pools under the rules below. | Explicit opt-in to activity personalization, with an interests-only mode, Hide post, Show less like this, Mute club, and a clear reason per recommendation. |
| Discover | Retain the existing people and club rankers as baselines. Expand club retrieval with related public clubs only after the visibility and minimum-contributor checks pass. | A short optional interest picker, undo for dismissal, and distinct people and club suggestions. |
| Discussion | Group by conversation tree, rank sibling replies independently, and keep every reply attached to its parent. Offer Best and New. | Collapsible branches, jump to parent, accessible depth indicators, and spoiler-aware previews. |
| Search | Separate works, posts, clubs, and people. Prioritize exact and prefix matches for titles and authors. Use approved aliases and language-aware full-text matches next. Use quality and recency only to resolve similarly relevant results. | Filter by media, topic, club, and time. Keep search ranking reproducible and visibility-aware. |

The pilot has chronological Following, bounded Hot, full-window Top, people and club Discover, and post voting. Hot ranks a bounded recent pool. Top ranks eligible posts from the full selected time range in MariaDB. Both return up to 20 cards. The available Top ranges are 24 hours, seven days, and 30 days.

## Ranking decisions

1. **Eligibility first.** Check current membership, profile visibility, blocks in both directions, moderation status, mutes, and publication state. For You retrieves public or otherwise explicitly discovery-eligible posts. Apply audience checks again before hydration and opening a post. Scope cursors and caches to the account and preferences, with short expiration. An eligibility leak is a rollout stop.
2. **Votes that work across clients.** Keep existing HumHub likes as upvotes. Add reversible post downvotes scoped to one account and post. Define a single effective vote even if the web and Android clients interact with the same post. Add transactional mutation, audited moderation behavior, and a read-time consistency check. Test unauthorized targets, retries, and concurrent writes.
3. **Hot and Top.** For Hot, use a diminishing-return vote term and time decay. Compare at least two decay scales using the same candidate pool. Cap the boost from replies and count distinct participating accounts so repeated replies from one account provide little benefit. Give a small, bounded trial to eligible newer posts. Top uses net votes within the selected time window, with stable creation time and ID tie-breaks. Keep vote totals genuine and never count reports as votes.
4. **For You.** Use initial normalized weights of 35% explicit topic and work fit, 25% confidence-aware post quality, 15% visible club affinity, 15% freshness, and 10% quality of discussion. Treat these as pilot hypotheses. For missing inputs, use a documented neutral prior or omit and renormalize where appropriate. Never infer topics from private imports, filenames, reading progress, or playback. Use explicit community actions only when personalized ranking is enabled.
5. **Diversity and exploration.** Start with at most two posts per club and one per author in the first eight slots when alternatives qualify. Reserve at most one early exploration slot for an eligible newer or smaller club above a quality floor. Use the rest of the page to relax diversity constraints if the pool is too small. Deduplicate crossposts about the same work where a clear relationship exists. Keep cause-specific explanations grounded in signals readers are allowed to see.
6. **Replies and discovery.** Compare a smoothed positive-vote rate and a conservative confidence score against chronological replies, using a weak prior so an early lone vote cannot dominate. Keep moderator pins and original-author answers visibly labeled. For people and clubs, track accepted follows and successful club participation. Decrease influence from large common clubs and stale edges. Use language settings when declared and avoid inferring a language preference from someone’s name or location.
7. **Anti-spam and spoilers.** Limit the rate of vote mutations and disregard obvious duplicate actions. Flag bursts and coordinated patterns for moderation without automatically treating minority tastes as abuse. Mutes and spoiler settings take immediate effect. A title associated with a spoiler can still supply a work entity without revealing spoiler content in snippets or recommendation reasons.

## Evaluation and rollout

| Phase | Deliverable | Release gate |
| --- | --- | --- |
| 1. Voting and sorts | Upvote and downvote state, truthful scores, Hot versus New, full-window Top | Integration tests for role visibility, vote switching, duplicate requests, web/native consistency, and moderation. Pixel interaction and accessibility checks. |
| 2. Discussion quality | Ranked replies and accessible branch navigation | Verify deterministic sibling ranking, parent preservation across pages, deep-link behavior, spoiler controls, and small-screen layouts. |
| 3. For You pilot | Candidate retrieval, reason labels, transparent preference controls, diversification | Synthetic coverage for zero-history accounts, private membership changes, blocks, empty pools, sparse clubs, and duplicate sources. Load test on representative staging data. |
| 4. Controlled comparison | Limited, consented pilot with a stable HTTPS origin | Compare with chronology, topic-only, and public-activity baselines. Preserve the option to return to Following. Roll back remotely if integrity or latency deteriorates. |
| 5. Learned ranking decision | Evidence that rules leave meaningful value on the table | Require sufficient authorized observations and a chronological holdout. Test a simple interpretable model first. Keep permissions and diversity outside the model. |

Primary measure is weekly members who perform at least one meaningful action and return voluntarily within seven days. Meaningful actions include a saved recommendation, an accepted answer where the feature supports it, a constructive reply, or a return visit to a joined club. Validate with optional usefulness feedback. Track report rate, blocks, hides, club and author exposure concentration, newcomer visibility, and median and p95 latency. Separate first-week members, smaller clubs, and language cohorts. Predeclare denominators and sample sizes, run a user-level comparison, check intervals, and keep results explicitly inconclusive when underpowered.

Use server-side ranking versions and an aggregate experiment dashboard. For pilot logging, seek explicit consent, keep event retention short with a proposed 30-day maximum, and retain only pseudonymous session or account references, ranking version, displayed position, coarse source, and action. Drop raw query text and content from analytics. Keep account deletion and experiment opt-out testable. No engagement feature in Community requires telemetry from the local library.

## Interface direction

Keep Following and For You visually distinct above the feed. Use a compact toolbar with icon buttons for inbox, refresh, discussion, share, and overflow, each with a 48 dp target and accessible label. Keep text on non-obvious actions such as **Request to join** and on feed names. Cards lead with club and subject, then a readable excerpt, then votes and replies. Offer a small spoiler badge and reveal action. Avoid popups for routine navigation and avoid giving each action a large filled button.

## Engagement gap review

| Priority | Gap | Inkframe design |
| --- | --- | --- |
| First | Readers need to keep a good answer or recommendation they found. | Private, account-scoped Saved discussions with a one-tap bookmark. Recheck access every time a saved post is read. Extend to individual replies once stable reply deep links are available. |
| Next | A reader can discover a club but cannot search all relevant discussions about a work in one place. | Native post and reply search with club, media, and spoiler filters. Lead with exact work and author matches. Judge search by useful opens and saves, alongside zero-result and reformulation rates. |
| Next | Different discussion types are hard to identify in a mixed feed. | Add small club-managed labels such as Recommendation, Review, Question, and Book club. Model spoiler level separately and protect previews before ranking or sharing. |
| Later | Useful people are hard to identify from raw popularity. | Give a profile browsable public contributions and its explicitly published recommendations. Show reasons like shared interest or helpful participation in visible clubs. Measure retained follows and useful interactions. |
| Later | Readers miss the next step in a conversation they care about. | Let them watch a specific discussion and choose inbox or optional reminders. Keep Saved and Watch independent. Use the existing inbox, quiet hours, and rate limits when notification delivery is ready. |

The first delivery prioritizes a deliberate return action. A bookmark is private and is excluded from recommendation signals unless the reader later activates a separately explained personalization setting. [Reddit’s saved posts](https://support.reddithelp.com/hc/en-us/articles/205243605-How-do-I-save-a-post-and-where-does-it-get-saved) · [Reddit’s search filters](https://support.reddithelp.com/hc/en-us/articles/19696541895316-Available-search-features) · [Reddit post flair](https://support.reddithelp.com/hc/en-us/articles/15484545678996-Post-Flair) · [Discourse bookmarks and reminders](https://meta.discourse.org/t/improved-bookmarks-with-reminders/144542)
