# Inkframe File Hosting and Sharing Architecture

## Product and scope

The service stores user-uploaded files, gives named people private access, publishes eligible files to a global search catalog, and delivers downloads. The service handles bytes and file metadata. Inkframe’s readers and players remain clients of the downloaded files. There is one hosting backend and two visibility models. A person can use the existing offline Inkframe library without an account. Uploaders and private invitees sign in. Public search is available to guests, and public downloads are available through short-lived grants with abuse controls.

The backend can store general files in private collections within supported size and safety policies. Public publishing begins with allowlisted formats that have a workable inspection path. Music, books, and other media are categories in the catalog. Give compatible files an **Open in Inkframe** action after download and unsupported files a **Save to device** action.

## Architecture decision

Deploy one Kotlin/JVM service using Ktor, with an API process and a separate worker process built from the same repository. Use managed PostgreSQL for authoritative state, private S3 buckets for bytes, SQS for background jobs, CloudFront for public delivery, and managed OpenSearch for the public catalog when the global discovery beta opens. Use managed OIDC for identity and a separate moderator console. Deploy the API and catalog in one primary region initially, with CDN delivery close to downloaders. Run database backups and rehearsed recovery before customer uploads.

Ktor fits the existing Kotlin team. The Android client shares versioned API contracts, while upload policy and authorization remain server-side. Keep uploads and downloads off the application servers so their CPU and connection pools serve control requests. PostgreSQL full-text search and indexed filters are enough for the private-library pilot. Public search adds ranking, multilingual analysis, and autocomplete at scale. Avoid using the public index as a permission store. [PostgreSQL row security](https://www.postgresql.org/docs/current/ddl-rowsecurity.html) · [OpenSearch query and ranking capabilities](https://docs.opensearch.org/latest/search-plugins/index/) · [S3 signed requests](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html) · [CloudFront signed delivery](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-signed-urls.html)

```mermaid
flowchart LR
    C[Android or web client] --> A[Hosting API]
    A --> I[OIDC identity]
    A --> D[(PostgreSQL)]
    A --> O[(Public OpenSearch)]
    C -->|Signed multipart upload| Q[(Staging object storage)]
    D -->|Transactional outbox| J[Queue]
    J --> W[Validation and indexing workers]
    Q --> W
    W -->|Promote verified bytes| S[(Private object storage)]
    W --> D
    W --> O
    C -->|Authorized private range download| S
    C -->|Authorized public range download| E[CDN]
    E -->|Restricted origin access| S
    M[Moderation console] --> A
```

## Visibility and authorization

| Capability | Private collection | Public publication |
|---|---|---|
| Discover | Only active members search or browse the collection | Anyone can search published listings |
| Contribute | Owner invites people as viewer or contributor | Verified uploader submits an individual publication |
| Inspect before download | API checks membership and file status | API checks publication status, region policy, and abuse limits |
| Delivery | Per-version, short-lived signed S3 request | Short-lived signed CDN URL with restricted bucket origin |
| Removal | Revoke membership or remove a collection entry | Unpublish listing, block new grants, queue index removal and cache invalidation |
| User identity | Account required to accept a private invitation | Public profile uses a chosen handle, and guest downloads can be rate-limited |

An owner creates a private collection such as **Family Library**, selects files, and invites named recipients. Invitations use random single-use tokens stored as hashes. Bind each to the intended verified account or verified address, set expiry, and exchange it for membership in a transaction. A contributor can upload and manage their own pending submissions. Publishing into the folder, removing others’ files, inviting members, and deleting the collection belong to the owner or delegated manager. Audit role changes and invitations. Authorize every private metadata, preview, and download request. Apply PostgreSQL row-level security where it helps constrain private queries, and run the API with a role subject to those policies. [PostgreSQL row security](https://www.postgresql.org/docs/current/ddl-rowsecurity.html)

Public publishing creates a separate record and requires explicit selection of the file version, public metadata, and distribution rights. Show a preview of exactly what will become searchable. A folder never becomes public because an item in it was published. Strip local paths, original device filenames when unnecessary, private collection names, account email, and embedded location data from published metadata and generated previews. A public collection can reference approved publications later. It cannot enumerate a private folder.

## Authoritative data model

| Table | Main fields and constraints |
|---|---|
| account | ID, identity provider subject, account state, public handle |
| collection | ID, owner, name, revision, state |
| membership | Collection and account unique pair, role, state, updated time |
| invitation | Token hash, collection, intended recipient, role, expiry, redeemed time |
| file | ID, owner, display name, creation time, state |
| file_version | File ID, version number, storage key, validated media type, byte size, SHA-256, scan state. Unique file and version pair |
| collection_item | Collection and file IDs, contributor ID, owner approval state |
| publication | ID, owner, pinned file version, title, creators, language, tags, license claim, release territories, moderation state, revision |
| upload_session | Owner, reserved bytes, staging key, target, multipart state, expiry, idempotency key |
| report and case | Reporter, target, reason, evidence reference, status, action history |
| outbox | Event ID, entity ID, revision, event kind, created time, delivery state |
| download grant audit | Grant ID, file version, actor when present, expiry, policy result, limited retention |

Object keys are generated server-side. Store timestamps in UTC, use opaque external IDs, and never use a filename as an identity or storage path. Object versions are immutable after verification. An updated file can become a new version and pass validation. Public listings stay pinned to a particular version until the owner explicitly submits the update. Metadata, search events, reports, and byte deletion follow independently documented retention rules.

Use scoped deduplication where it pays off. A match can save storage within the same account or collection after authorization and scanning. A private hash match must never tell an uploader that somebody else already hosts that file. Public search can group reviewed duplicate editions while preserving material differences such as language, format, or license.

## API and end-to-end transfers

| Endpoint | Purpose |
|---|---|
| POST /v1/uploads | Reserve quota, create an upload session, return instructions for signing parts |
| POST /v1/uploads/{id}/parts | Issue short-lived URLs for requested parts |
| POST /v1/uploads/{id}/complete | Finalize multipart upload and enqueue verification |
| GET /v1/uploads/{id} | Return upload, scanning, or rejection state |
| POST /v1/collections/{id}/invites | Create a scoped invitation |
| POST /v1/invitations/redeem | Redeem an invitation for the intended account |
| GET /v1/collections/{id}/items | Search and paginate permitted private items |
| POST /v1/publications | Submit a verified version for public review |
| GET /v1/discover | Return public results, suggestions or facets and an opaque cursor |
| POST /v1/download-grants | Authorize and return access for one exact file version |
| POST /v1/reports | Report a listing, file, or uploader |
| PUT /v1/me/blocked-users/{id} | Hide an uploader for the current user |

Use versioned JSON, stable error codes, idempotency for creation and finalization, and revision checks where concurrent edits could overwrite ownership or publication decisions. Treat upload notifications as hints and use reconciliation to find orphaned uploads and unfinished transitions.

**Upload.** The client reserves quota using declared size. The API grants narrowly scoped multipart access to staging. After completion, a worker reads authoritative size and type and computes SHA-256 while inspecting bytes. Use bounded parsing of approved types, archive expansion limits, and disposable workers with no outbound network by default. Produce safe derivative previews separately. Promote verified files and mark ready only after the durable object is confirmed. Reject mismatched sizes and unsafe content. Release unused quota, expire abandoned sessions, and clean up staging data. A public publication stays pending until cleared by policy and review.

**Download.** The API rechecks entitlement and returns the exact version ID, size, SHA-256, validator, expiry, and signed URL. The Android client stores a transfer record and partial file. Resume using a byte range with a matching strong validator. Check status and Content-Range before appending. If the server returns the whole representation or validators differ, restart that transfer instead of appending. Renew expired grants through the API. Verify size and digest before moving the file into the offline library. Make finalization idempotent so an app crash between the move and catalog registration can recover. Use Android user-initiated transfer jobs for eligible long transfers on API 34 and newer, and test the appropriate user-visible fallback and restart behavior on lower APIs. [CloudFront expiry and range requests](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-signed-urls.html) · [Android user-initiated transfers](https://developer.android.com/develop/background-work/background-tasks/uidt)

**Revocation.** Commit the access decision first, deny new grants immediately, suppress the listing from results, and issue cache invalidation and index updates. Keep signed grants short and treat a running transfer and already-downloaded bytes as outside that immediate guarantee. CDN invalidation removes cached copies and does not itself revoke the signature if the origin can still serve the file. If a legal or security workflow requires faster denial than grant expiry, add a public delivery deny check at the edge and test propagation across regions. Design the UI around honest offline availability. [CloudFront signature validation](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-trusted-signers.html)

## Global public search

Index approved public presentation data only. The search document carries publication ID, revision, display title, alternative titles, creators, media category, format, size, language, keywords, publisher or contributor, license, and release territories. Build exact-match fields and language-aware analyzed fields. Use Unicode normalization, transliteration as a secondary match, controlled fuzziness, synonym sets reviewed per language, and bounded prefix suggestions. Avoid fuzzy matching for short identifiers. Store filename as low-weight metadata only when deliberately published.

Rank exact title and creator matches first, then phrase and lexical BM25 matches weighted by field. Add modest, abuse-resistant discovery signals only after the core ranking is measured. Facet by file type, language, license, size, and collection. Use cursor pagination with stable tie-breaking and a point-in-time snapshot where useful. Provide filters for file availability in a requester’s region. Start with metadata. Consider semantic retrieval only after query tests show a measurable gap, and consider full-text indexing only with explicit permission and a legally reviewed policy. [OpenSearch search capabilities](https://docs.opensearch.org/latest/search-plugins/index/)

Publish and remove through a transactional outbox. Index workers ignore stale revisions and replay failed work. The search API batch-checks candidate publication IDs against current authoritative status before returning them. Serve suggestions only from validated public records or controlled vocabulary. Keep facets consistent with the viewer’s region and visibility, and prefer omitting approximate counts if stale summaries can reveal removed material. On authorization-store failure, fail closed. Private searches, filenames, covers, and queries never go into the global index.

Measure exact-title top-three accuracy, nDCG@10, recall by language and script, zero-result rate, and p95 latency. Include ambiguous titles, pen names, misspellings, transliteration, explicit license filters, and multilingual works in relevance fixtures. Add adversarial test fixtures for spam, hidden listings, and leaked search suggestions.

## Hosting operations and release sequence

Offer reporting for a file and uploader, blocking for users, and an audit trail for moderator actions. Require uploaders to accept terms. For public submissions, record the claimed basis for distribution and provide a review workflow for original work, authorized distributions, open licenses, and public-domain material. Start with trusted uploaders, staffed review and appeals, and documented rights notices. A claim checkbox provides evidence of what the uploader declared. It cannot establish the authenticity of that claim. Define applicable obligations by launch jurisdiction with counsel, including any US Section 512 processes and EU notice and action obligations that apply to the service. [Google Play UGC policy](https://support.google.com/googleplay/android-developer/answer/9876937) · [U.S. Copyright Office Section 512](https://www.copyright.gov/512/) · [European Commission Digital Services Act overview](https://digital-strategy.ec.europa.eu/en/policies/digital-services-act)

- **Operations.** Enforce per-account and per-collection quotas, per-file limits, scan-time caps, and upload rate limits. Rate-limit guest download grants and monitor hot files. Maintain spend alerts and a circuit breaker for abnormal transfer growth. Measure stored GiB-month, bytes delivered, scan CPU, index size, and cache hit rate before setting a commercial limit. Account deletion and takedowns need a lifecycle that covers stored files, derivatives, search, and backups.
- **Reliability.** Track transfer completion, range retries, scan backlog, publication lag, removal lag, and database restore health. Use structured logs without credentials, signed URL query strings, private filenames, or raw search queries by default. Rehearse queue replay, index rebuild, role revocation, and point-in-time database recovery.
- **Phase 1, private hosting.** Prove two accounts can upload, invite, search, and download a mixed folder, and a third account cannot infer filenames, fetch covers, or obtain grants. Verify retry after network loss and offline use after process death.
- **Phase 2, public catalog.** Start with curated publishers. Prove search quality in initial languages, publish and unpublish under concurrent index lag, validate report and appeal handling, and load-test CDN delivery separately from API and search. Public launch depends on verified abuse handling and a known bandwidth budget.
- **Phase 3, wider public publishing.** Add uploader onboarding and risk-based review. Expand regions and formats when staffing, legal review, scan coverage, and transfer economics support them. Add capacity from measured demand.

Initial targets for testing are public search p95 under 350 ms from supported regions at a declared load, zero cross-account disclosures in automated authorization tests, and byte-identical files after interrupted downloads. These are proposed gates. Benchmarks and real operating cost remain to be measured.

## Final engineering choice

Build a hosted file service with direct object transfers, a private membership model, and a separately moderated public catalog. Put **Shared** and **Discover** in the client. Route every verified download into the user’s offline library or device storage. This delivers the two kinds of sharing on the same storage and transfer foundations while giving private and public access distinct publication, search, and revocation rules.
