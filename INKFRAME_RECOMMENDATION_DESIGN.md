# Inkframe recommendations for people and clubs

Add a **Discover** view in Community with **People for you** and **Clubs for you**. Keep Following chronological. Discovery should help someone find readers with similar tastes or a club worth returning to.

## Retrieve candidates

HumHub remains authoritative for follows, membership, profiles, and visibility. Keep recommendation indexes as derived data. Recheck eligibility at response time against the same rules as native People and Clubs.

| Source | People | Clubs |
|---|---|---|
| Shared interests | People who opted into discovery with overlapping topics or public shelf works | Clubs tagged with matching topics and media |
| Social graph | People followed by people the viewer follows | Discoverable clubs followed people have chosen to show on their profiles |
| Community graph | People in shared discoverable clubs | Related discoverable clubs based on aggregate member overlap, once enough members contribute |
| Exploration | New opt-in profiles with relevant topics | Recently active small clubs with relevant topics |

Start with topics the user chooses and social actions already visible to them. Private reading history, imported files, bookmarks, and playback stay on-device. A club’s private roster or another person's hidden membership must never supply a suggestion or explanation. Do not recommend invisible invite-only clubs. Show invitations through the existing authorized invitation flow.

Retrieve up to 50 candidates per source initially, deduplicate them, and keep the source indicators for ranking. Index topic-to-entity, follow adjacency, and discoverable club tags in MariaDB for the pilot. Bound graph expansion and filter source edges before aggregation. No graph database or vector service is required for this launch.

## Rank and diversify

Normalize features to [0,1] using pilot distributions and cap graph features. Separate the two rankers because following someone and joining a club have different costs.

| Feature | People weight | Clubs weight |
|---|---:|---:|
| Interest overlap | 0.40 | 0.40 |
| Network affinity | 0.35 | 0.25 |
| Club fit or community overlap | 0.10 | 0.15 |
| Recent relevant activity | 0.10 | 0.15 |
| Language match if declared | 0.05 | 0.05 |

These are initial weights, not measured optima. Use weighted topic cosine similarity, with confidence from the number of explicit signals. Count two-hop follow paths with a degree discount such as 1/log(2 + number of accounts the intermediary follows). Give club memberships in fewer publicly listed clubs more weight than memberships in large ubiquitous ones. Use a time-decayed count of distinct contributors instead of raw post volume for club activity. Treat missing features as unavailable and normalize over the remaining weights. Use a separate onboarding fallback when personalized evidence is sparse so weak one-feature matches do not dominate.

Filter self, followed people, joined clubs, pending applications, blocks in either direction, muted or dismissed entities, suspended accounts, and unavailable clubs. Then rerank for topic and source diversity. Avoid stacking near-identical clubs, and reserve one lower slot for a relevant candidate from a smaller or newer cohort when one clears the same eligibility and quality checks. Start cold users with a short interest picker and language-appropriate active clubs. Show fewer results if the eligible pool is small.

## Serving and user controls

Add a versioned native endpoint under the Inkframe HumHub module. Return entity IDs, public display fields, one safe reason, the permitted action, and a cursor. Build candidate lists in a scheduled job or lazily cache candidate IDs per user for a short TTL. Recheck current blocks, memberships, and visibility before returning any row. Fetch public display fields only after that check. Treat a visibility change or block as an immediate read-time exclusion. The endpoint should use the signed-in HumHub session and the existing native access predicates.

Give each card one reason that can be independently verified, such as “Matches your Comics interests” or “You both follow Mira Sen,” only if the underlying relationships are visible. Otherwise omit the reason. Use **Follow**, **Join**, or **Request to join** according to current server permissions. Add **Not interested** and a mute control to suppress repeats.

## Measure and improve

Log a request ID, shown position, candidate source, and action under a documented retention period. Separate shown-but-ignored items from items never served. Evaluate people on follows retained after seven days, and clubs on accepted membership and a return or meaningful action in that club within 14 days. Track blocks, reports, dismissals, exposure concentration, and eligibility failures as guardrails. Measure cold-start users, small clubs, and each language separately.

Compare first against topic-only and recent-activity baselines with a chronological holdout, then use a user-level A/B test. Once there are enough interactions, train separate gradient-boosted rankers using logged impressions and position-aware sampling. Keep hard eligibility checks and diversity outside the model. Add graph random walks only if the simpler two-hop candidates leave meaningful recall on the table.

The retrieval/ranking split is documented in [YouTube’s recommendations paper](https://research.google.com/pubs/pub45530.html). Graph-based account suggestions are documented in [Twitter’s Who to Follow paper](https://cs.uwaterloo.ca/~jimmylin/publications/Gupta_etal_WWW2013.pdf).
