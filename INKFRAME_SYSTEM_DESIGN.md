# Inkframe — Android comic reader research and system design

Research snapshot: December 10, 2026

Inkframe is an offline Android reader for legally imported comics. Its defining experience is a continuous camera over the original page, driven by on-device layout analysis and a conservative reading-order planner. The release architecture uses Kotlin, Compose for library and controls, a hardware-accelerated Android View for artwork, platform raster codecs, Room, and a small CPU-first detector behind a replaceable interface. Production weights require documented commercial provenance and a title-disjoint quality gate.

# 1. Product requirements

The primary user reads owned Western graphic novels and manga on a phone and wants legible dialogue without constant pinch and pan. Secondary users read on tablets, manage large collections, or read vertical strips. The first session is pick file → open page → optionally enable Guided. Repeat sessions resume with one tap, even if panel metadata is cold. A file permission repair, page error, or uncertain layout must preserve position and offer a direct recovery action.

Ship offline import, indexed local library, full-page reading, guided LTR and RTL, zoom, page preview, progress, bookmarks, and simple panel corrections in the premium prototype. Support CBZ/ZIP and JPEG/PNG/WebP first. Add image folders, CBR and PDF before general release. Tablet spread and virtualized vertical mode are general-release requirements. Keep e-ink conversion, EPUB, CB7, synchronization, and extension ecosystems outside the core release.

Measure success in local research sessions using time to first readable page, zoom corrections, pages completed without manual intervention, and preference in counterbalanced reading tasks. Compare the same rights-cleared local books against YACReader, Panels where platform permits, and Chika. Compare Marvel and Kindle on equivalent layout classes separately because their catalogs and authored assets differ. Record device, app version, mode, file and price storefront for every session.

# 2. Competitive research

Store listings and project documentation establish advertised behavior. Reviews are individual reports and cannot establish prevalence. No comparative instrumentation or hands-on animation and image-quality ranking was available for this report. Pricing below describes the business model unless a storefront amount was verified. Prices and entitlements vary by country and release.

| Reader | Reading, formats and offline scope | Guidance, library and commercial model | User evidence or limitation |
| --- | --- | --- | --- |
| YACReader | Android documents manga, continuous, double-page, filters and margin trimming. Desktop project and mobile products have separate release tracks. Verify each format on the Android build. | Android and iOS document automatic detection. Desktop library and mobile progress make this the broadest established guided local-reader benchmark in this comparison. Paid mobile listing, regional price requires checking. | Community requests include flexible folder ordering and story-arc metadata on iPad. No comparable device traces. [Android](https://android.yacreader.com/) · [iOS guide](https://ios.yacreader.com/user-guide/index.html) · [Discussion](https://www.reddit.com/r/comicbooks/comments/1k6ewn4) |
| Panels | Apple platforms. Local CBR, CBZ, CB7, PDF, comic EPUB and WebP advertised, plus optional iCloud. | Horizontal, vertical, RTL and guided presets. Cover-centric folders and curated presentation are the design benchmark. Free entry, subscription or major-version purchase. Internal detector architecture unverified. | Store reviews report guided navigation errors and premium-tier friction. [Listing](https://apps.apple.com/us/app/panels-comic-reader/id1236567663) · [Reviews](https://apps.apple.com/in/app/panels-comic-reader/id1236567663?platform=iphone&see-all=reviews) |
| Marvel Unlimited | Subscription catalog, with downloaded issues for offline reading. Local archive import outside its documented workflow. | Smart Panel is the cinematic reference for supported Marvel titles. Public evidence here establishes the feature, with its panel production workflow and detection algorithm unverified. Catalog discovery and saved library. | A recent community thread describes download-control differences after an app change. [Offline help](https://help.marvel.com/article/marvel-can-i-read-comics-offline) · [Discussion](https://www.reddit.com/r/MarvelUnlimited/comments/1y00bq8/downloaded_comics_function_a_bit_differently_on/) |
| Kindle Guided View | Compatible Kindle comics and downloaded Kindle books. Treat local CBZ as a separate use case. | Author-defined regions through Kindle Create and compatible content metadata. Kindle library and title-dependent purchase or subscription. Strong reference for authored pacing and region intent. | Availability depends on edition and device. Public authoring documentation does not establish automatic detection of arbitrary local pages. A dedicated review sample remains open. [Kindle Create](https://kdp.amazon.com/en_US/help/topic/GJMRD9F78MS9F43R) |
| CDisplayEx | Local Android archives including CBZ/CBR/CB7/CBT, with optional network sources. Fine-grained scaling and page-flow traversal. | Folder navigation and configuration depth. Lite with ads and paid edition. Settings describe viewport traversal, which is insufficient evidence for semantic panel detection. | Desktop user reports divergent high-resolution rendering between CDisplayEx and YACReader. Reproduce separately on Android. [Settings](https://www.cdisplayex.com/mobile/settings/) · [Discussion](https://www.reddit.com/r/comicrackusers/comments/1qh27rl/decades_later_is_cdisplayex_still_the_best_comic/) |
| Perfect Viewer | Local ZIP/RAR/7z-family archives, images, and PDF via plugin. Fit modes, image controls and bookshelf. | Free listing and paid/donation route. No automatic semantic guidance established. The listing’s speed claim is promotional. | Store feedback requests updated SMB support. [Play listing and reviews](https://play.google.com/store/apps/details?id=com.rookiestudio.perfectviewer) |
| ComicScreen | Android local ZIP/RAR/CBZ/CBR/PDF and images. Horizontal spread and vertical reading, file-oriented library. | Free with ads. No automatic guidance established. | Play reviews include complaints about ads between files and Play Services prompts, alongside praise for fit behavior on an older tablet. [Play listing and reviews](https://play.google.com/store/apps/details?id=com.viewer.comicscreen) |
| Mihon | Android local image folders, ZIP/CBZ, RAR/CBR and EPUB. Paged manga and vertical reading, categories and tracking workflows. | Free open-source distribution. Local source uses series/chapter hierarchy. No semantic guidance established. Best reference here for documented Android manga and local chapter workflows. | Official docs warn that formats differ in performance and nested archive structure is ignored. [Local-source guide](https://mihon.app/docs/guides/local-source/) · [Repository](https://github.com/mihonapp/mihon) |
| OpenComic | Open-source desktop reader with local archives and EPUB support. | Project activity includes panel detection changes, and v2.0.1 adds region-based navigation for EPUB Guided View. Evaluate the tagged detection path separately from authored regions. | Guided reading was explicitly requested in issue 504. Android applicability and comparative performance unverified. [Releases](https://opencomic.app/releases/) · [Activity](https://github.com/ollm/OpenComic/activity) · [Issue](https://github.com/ollm/OpenComic/issues/504) |
| Chika | Android beta reads CBZ/CBR offline, with pinch, scrubber and direction toggle. | On-device YOLO/TFLite detection of panels and text, page-to-panel camera and full-page fallback. Free source and APK releases. Closest open Android reference for feasibility. | Beta maturity and model licensing discrepancy, plus limited evidence across Western styles. [Source](https://github.com/batunii/chika/blob/main/README.md) · [Releases](https://github.com/batunii/chika/releases) · [Beta discussion](https://www.reddit.com/r/graphicnovels/comments/1uk04yj/chika_an_opensource_comic_reader_that_autozooms/) |
| Chunky | iPad local CBZ/CBR/CBT/PDF, RTL and single/two-up view. Vendor advertises upsampling and contrast fixes. | Self-organizing library and ComicRack/ComicBookLover tags. Free with Pro upgrade. Automatic panel detection unverified. | Users report extra import steps after an iOS update and praise story-arc metadata. [App Store](https://apps.apple.com/us/app/chunky-comic-reader/id663567628) · [Import discussion](https://www.reddit.com/r/comicbooks/comments/1o8tdme/chunky_comic_reader_issues_since_ios_update/) |
| ComicDrive, Kuro Reader, TritonPanels | Useful additional Android candidates for local archive, panel, and metadata comparisons. | ComicDrive and TritonPanels are worth including in the guided bake-off. Kuro is a library and format comparator. | Available comparison is competitor-authored. Verify installed capabilities, tariffs, and reviews before scoring. [Comparison and product links](https://tritonpanels.tritonapps.com/guides/best-comic-reader-apps-android) |

Use Panels for library presentation, Marvel for transition choreography, Kindle for authored view intent, Mihon for reading-direction ergonomics, and YACReader and Chika as direct local-guided comparators. Rendering fidelity, latency, animation quality and battery superiority require controlled measurements. The qualitative review sample is small. Expand it with recent low- and high-rating reviews across locales, categorize by app version and failure type, and report counts with denominators rather than treating repeated anecdotes as prevalence.

# 3. Open-source technology and provenance

| Candidate | Evidence and constraints | Decision |
| --- | --- | --- |
| Chika | MPL-2.0 source, Android beta release v0.2.2, Kotlin/Compose/Room, TFLite, KMP shared core and native archive dependency. Release notes record dropping OpenCV. README model license conflicts with current upstream. | Review state handling and model integration. Keep product code and assets independent. Reconcile exact bundled weight hash and historical grant even for any experimental redistribution. [Notices](https://github.com/batunii/chika/blob/main/THIRD_PARTY_NOTICES.md) · [Releases](https://github.com/batunii/chika/releases) · [Upstream model](https://huggingface.co/leoxs22/manga-panel-detector-yolo26n) |
| OpenComic and YACReader | Desktop repos provide active release/history evidence. OpenComic’s Electron/JS architecture and YACReader’s Qt/C++ desktop code are references with copyleft considerations. Mobile YACReader implementation is distinct. | Study metadata, spread and navigation behaviors. No copied reader implementation. Verify exact tagged licenses if reuse is reconsidered. [OpenComic repository](https://github.com/ollm/OpenComic) · [YACReader repository](https://github.com/YACReader/yacreader) |
| Panelizer | Offline/classical and model preprocessing, PWA viewer and manual overrides. README model scores are project claims with dataset dependence. | Study manifest and review workflow. Verify pinned license and release activity before borrowing any code. [Repository](https://github.com/hummat/panelizer) |
| Manga Guided Reader | Web project documents geometric row grouping, LTR/RTL, and manual panel editing. Android performance and release maturity unverified. | Interaction reference. Check package/lockfile and license before any reuse. [Repository](https://github.com/Yash081004/manga-guided-reader) |
| ComicPipe | Offline desktop pipeline producing ACBF regions and crops, explicit detection provenance, validation, Kumiko integration. | Evaluate export manifests and validation checks. No Android dependency. Audit exact code and transitive licensing if adapting. [Repository](https://github.com/trevor-vaughan/comicpipe) |
| OpenCV and Kumiko | OpenCV 4.x offers mature reusable primitives, with Apache-2.0 for modern versions. Kumiko is a classical desktop reference. Native package and ABI size matter. | Use OpenCV in desktop experiment harness. Add a selective Android build only if device profiling justifies it. Verify Kumiko’s tag/license separately. [OpenCV](https://github.com/opencv/opencv) · [Kumiko](https://github.com/njean42/kumiko) |
| LiteRT, ORT Mobile, NCNN | Offline Android runtimes. LiteRT Apache-2.0, ONNX Runtime MIT, NCNN BSD-3-Clause. CPU is the universal baseline. LiteRT delegate availability is device/model dependent. ORT reduced builds can trim operators. NCNN Vulkan needs device validation. | LiteRT CPU candidate first. ORT CPU for ONNX reference or production if conversion fails. NCNN only if it materially improves energy or tail latency. Benchmark complete pipeline and exact binaries. [LiteRT](https://github.com/google-ai-edge/LiteRT) · [ORT Mobile](https://onnxruntime.ai/docs/tutorials/mobile/) · [NCNN](https://github.com/Tencent/ncnn) |
| leoxs22 YOLO26n | Current HF card says AGPL-3.0 after September 2026 change. Manga109-s training. Mobile export availability is not device throughput evidence. | Experimental reference subject to its terms. Closed-source shipment requires appropriate rights. Record exact export sizes and conversion provenance. [Model card and files](https://huggingface.co/leoxs22/manga-panel-detector-yolo26n) |
| RF-DETR and forkger | Architecture supports detection and segmentation variants. Forkger’s Manga109-s Medium model card lists Apache-2.0 weights with NOTICE, 121 MB FP32 ONNX and 58 MB FP16 Core ML. Core ML is an Apple deployment artifact. | Desktop quality comparator or potential teacher only with rights clearance. Test exact upstream variant and base checkpoint terms. No Android Medium model by default. [RF-DETR](https://github.com/roboflow/rf-detr) · [Weights and notice](https://huggingface.co/forkger/manga-panel-rfdetr) |
| mosesb YOLO and MAGI v2 | YOLO checkpoint advertises strong scores, with commercial chain and generalization unresolved. MAGI is a layout/text research reference with noncommercial model terms. | Compare only within granted terms. Audit base checkpoint, exporter and training datasets independently of model-card badges. [YOLO model](https://huggingface.co/mosesb/best-comic-panel-detection) · [MAGI v2](https://huggingface.co/ragavsachdeva/magiv2) |

For unpinned research repositories, existence and published design were established. Release recency, commit-level verification, exact model sizes, runtime memory, and commercial rights for candidate artifacts remain incomplete wherever unspecified. Gate each proposed import on its tag/commit, release/maintenance dates, pinned license, native ABI and dependency inventory, artifact digest, and a reproduced benchmark. Capture build size per ABI and model asset bytes separately. A repository or model-card license cannot grant third-party artwork rights.

# 4. Panel detection research and production design

| Approach | Expected behavior | Deployment tradeoff |
| --- | --- | --- |
| Global/adaptive threshold, connectivity, contours | Good candidates for solid borders and simple whitespace. Test light and dark polarity independently. Scan noise, text and artwork crossings fragment or fuse components. | Linear pixel passes at analysis resolution, modest reusable scratch. CPU first. |
| Edge detection and morphology | Sobel/Canny-style gradients identify diagonal and outlined frames. Closing can bridge broken borders, but a large kernel erases narrow gutters or merges insets. | Cheap enough to prototype on CPU. Cap resolution and kernels. Use contours as evidence, with clipping independent of inferred geometry. |
| Gutters, projections and recursive cuts | Strong structural evidence for grids and unambiguous section breaks. Projection profiles alone miss broken gutters, irregular boundaries and overlap. | Prefix/run statistics and bounded recursion. Use as ordering evidence and possible fast path after calibration. |
| Compact CNN object detector | Learns borderless and inset proposals. Boxes simplify deployment, but collect unrelated art in diagonal layouts. | Train compact SSD-style or anchor-free model with exportable ops and panel/text heads. Compare FP16 and integer variants against FP32 on the same corpus. CPU first, then GPU/NPU experiments. |
| Lightweight instance segmentation | Better polygons and overlap reasoning where masks are learned reliably. Incorrect masks can cut story content. | Additional annotation, tensor memory and mask decoding. Trial only for pages where boxes fail. |
| RF-DETR and layout transformers | Capture global context and non-grid relationships. Existing manga model offers a quality comparator. | Larger artifact and scratch, potentially poor delegate partitioning. Desktop baseline unless compact variant wins on real phones. |
| Balloon and learned sequence models | Text regions help framing, coverage and cross-boundary safety. Learned ordering could resolve some geometric ties, with annotation and generalization costs. | Use region detection without transcription. Add a compact pairwise scorer only if deterministic order fails a measured quality slice. |

Pipeline per page. Normalize EXIF rotation and PDF crop/rotation once. Build a color-preserving letterboxed analysis image at candidate long-edge sizes 512, 640 and 768 and store the inverse affine transform. Run gutter and structure analysis on luminance in both polarities. Invoke the detector unless a calibrated strict fast path accepts the page. Start with ML plus CV on every eligible page during evaluation to measure false accepts and the value of gating. Decode into canonical coordinates with panel, caption/balloon and page-level signals. Merge near-identical proposals using geometry and model evidence, retain intentional containment, and preserve alternate hypotheses for uncertain merges. Apply conservative gap and text-coverage checks. Run one bounded higher-resolution or overlapping crop pass for candidate small insets only if device budgets permit. Never treat a missed detection as proof of a splash.

| Layout slice | Expected treatment |
| --- | --- |
| Rectangular, white or dark gutters, color or B&W | Compare dual-polarity cut evidence and detector agreement. Explicit LTR or RTL rules. |
| Diagonal, irregular, borderless or overlapping | Retain boxes and optional polygons, frame text and art together. Full-page fallback if evidence disagrees or safe clipping is unresolved. |
| Insets | Preserve child identity through dedupe and ordering. Group with parent when editorial sequence is uncertain and visibility fits. |
| Full-page art and spreads | Explicit splash hypothesis. Treat source spreads as a continuous plane. Split only with reliable composition evidence, and preserve full-spread preview. |
| Crossing balloons | Assign by overlap and context, mark ambiguous ownership, use union framing or full-page fallback. |
| Scans and high-resolution originals | Contrast normalization only on analysis inputs. Evaluate scan noise, dark paper and fine typography separately. Original render stays untouched. |
| Webtoons | Default vertical continuous mode. Windowed detection is a later opt-in experiment, with dedupe in overlap and no arbitrary tile-boundary turns. |

Persist reliability separately for detection completeness, ordering and dialogue safety. Features include candidate score margins, text outside candidate coverage, agreement across scales, unresolved overlaps and gutter consistency. Calibrate against page-level failure labels using a title-disjoint validation set. Check Brier score, reliability plots and risk–coverage curves per style. Uncalibrated confidence defaults conservatively. A rendering fallback is a visible full-page step with optional correction. Never make an invisible jump from an uncertain panel list to the next page.

Run ablations for classical only, model only, model + refinement, and strict classical fast path + model. Log wall time, thread CPU time, heap/native/graphics peak, warm/cold model init, delegate partitions, throughput under heat, and energy per accepted page. Measure binary size and peak tensor arena on-device. Optimize quality at matched coverage and energy, then minimize latency. [Comics research survey](https://onlinelibrary.wiley.com/doi/10.1111/tops.12476) · [Manga109 detector research](https://arxiv.org/abs/1803.08670) · [Western indexing research](https://doi.org/10.3390/jimaging4070089)

# 5. Technology selection decision record

Kotlin with structured coroutines owns app state, scheduling and persistence. Compose handles library, settings, actions and semantic controls. A custom View hosted through AndroidView owns reader drawing and gestures. Android hardware-accelerated Canvas records draw operations and leverages platform rendering. Prototype an equivalent Compose Canvas path with draw-phase state reads to quantify overhead. Select the smallest rendering path that meets frame-time tails. Keep geometry and viewport planning portable between them. [Android hardware acceleration](https://developer.android.com/topic/performance/views/hardware-accel-views)

OpenGL ES gives direct texture control and introduces explicit context, lifecycle and synchronization work. Vulkan adds deeper command and resource management. Direct Skia adds distribution and integration work where HWUI already provides a 2D pipeline. Add a SurfaceView/GL experiment only if profiling isolates reproducible platform Canvas upload/fencing bottlenecks that bitmap and scheduling changes fail to fix. No Vulkan baseline. Flutter is capable of custom rendering but introduces a second runtime and native plugin boundaries for SAF, regional decode and offline inference, with no Inkframe-specific measured win. NDK C++ is acceptable for a maintained archive ABI or measured critical kernel. Rust is an option for an in-house native parser if needed, with JNI/ABI costs and no baseline requirement. [Flutter architecture](https://docs.flutter.dev/resources/architectural-overview) · [Android NDK](https://developer.android.com/ndk)

Support API 28+ initially to simplify image and lifecycle behavior. Revisit only with a compatibility and market case. Compile and target the Play-required API at ship time. Vulkan, special display modes and accelerators are optional. Start with a compact, commercially cleared detector using LiteRT CPU at bounded parallelism. Use OpenCV in the benchmark harness and keep shipping CV limited to measured primitives. Use native libarchive for RAR/RAR5 only after method, seek, device and safety validation. Platform PdfRenderer is the PDF baseline. Own the reading order, confidence and fallback policy, viewport, scheduling, corrections, and library UX.

# 6. System architecture and contracts

```mermaid
flowchart LR
  UI[Compose shell and library] --> LIB[Library and Room]
  UI --> SESSION[Reader session]
  LIB --> INGEST[SAF ingestion and metadata]
  INGEST --> SRC[Page sources]
  SESSION --> SCHED[Priority scheduler]
  SCHED --> SRC
  SRC --> DECODE[Bitmap and PDF decoding]
  DECODE --> CACHE[Preview and tile cache]
  DECODE --> CV[Panel and text detection]
  CV --> ORDER[Reading order and confidence]
  ORDER --> ROOM[(Room layout records)]
  ROOM --> SESSION
  SESSION --> PLAN[Viewport planner]
  PLAN --> RENDER[Hardware Canvas reader]
  CACHE --> RENDER
  RENDER --> SESSION
  ROOM --> EXPORT[Optional export]
  SRC --> EXPORT
```

Module boundaries follow ownership. App composes dependencies and routes. Library owns catalog, collections, imports, search and progress repositories. IO exposes PageSource and bounded PageAccess, and owns archive, metadata, image and PDF adapters. Layout owns Detector, Orderer and calibrated policy. Reader owns session, prefetch, camera, gestures and painter. Data owns Room, DataStore and disk stores. Export is a separate consumer of canonical geometry and pixels. Keep these as packages until build isolation or native deployment merits Gradle modules.

| Contract | Inputs and invariants |
| --- | --- |
| PageSource | BookRevision → ordered immutable descriptors and openPage(id). Each descriptor includes locator, logical index, source digest/fingerprint, raw bounds when examined, canonical orientation and source kind. No source ownership escapes its session. |
| PageAccess | Read-only seekable FD or bounded encoded stream, or a PDF page render adapter. Explicit Closeable lifetime. Callers specify read/decode budget and cancellation. |
| Pixel request | PageRevision, canonical source rectangle, level, output format and color policy → immutable bitmap lease or typed failure. Bounds and arithmetic validated before allocation. |
| Detection | Analysis image and inverse transform → candidate panels, text regions, evidence and artifact version. Shapes in normalized canonical coordinates. Persist finite points with a defined top-left origin and validate containment, clipping and degeneracy. |
| Order | Canonical layout, direction and spread policy → ordered steps, remaining ambiguities, dialogue ownership and calibrated confidence. One panel can have several viewports. Group step records each member ID. |
| Viewport | Step, display bounds/insets, direction and zoom state → target transform and optional spoiler mask path. Includes transform inverse for gesture hit tests. |
| Reader session | BookRevision, anchor, mode, generation → discrete UI StateFlow. Frame transforms remain local to the View. Events are serialized. Speculative jobs cannot publish into a stale generation. |

Use a process application scope for the database, optional opted-in WorkManager job registration and library indexing. Each open book has a SupervisorJob and cancellable request queue. Each window has a lifecycle-registered View with frame callbacks active only during interaction or transitions. Main thread owns gesture state and immutable frame snapshot swaps. Bounded IO handles provider reads and staging. A decode lane handles bitmap work and a serial lane owns the PDF renderer and native page handles. One inference worker owns its interpreter initially, with explicit internal thread count. Background work uses lower priority and yields to requested decodes. Cancel queued work immediately and drop outputs of native calls that finish after cancellation. Keep their FD and buffer leases alive until the call returns. Close archive/PDF handles after outstanding operations drain. Retain session anchors through rotation, and release memory-heavy surfaces on lifecycle loss.

Use distinct PermissionLost, SourceChanged, OfflineProvider, UnsupportedVariant, PasswordRequired, CorruptPage, BudgetExceeded and DecodeFailed results. Preserve library identity and progress. Recover with reselect or copy locally, explicit retry, or visible page-level navigation. Reader progress remains authoritative across speculative completion. Write journaled disk artifacts to temporary names, validate and atomically rename, then commit DB provenance. Clean orphan cache writes on a bounded sweep.

```mermaid
sequenceDiagram
  actor U as Reader
  participant S as Session
  participant P as Scheduler
  participant D as Decode
  participant L as Layout
  participant V as View
  U->>S: Open indexed book
  S->>P: Request anchored page with generation
  P->>D: Load preview from cache or source
  D-->>V: Publish preview lease
  P->>L: Load persisted layout or analyze
  L-->>S: Steps and confidence
  S->>V: Install at deliberate navigation boundary
  U->>V: Tap or gesture
  V->>S: Commit anchor after settled navigation
  S->>P: Prefetch in movement direction
```

```mermaid
flowchart LR
  RAW[Original bytes] --> IX[Validated page index]
  IX --> PIX[Canonical pixels]
  PIX --> TILE[Display previews and tiles]
  PIX --> AN[Analysis raster]
  AN --> PROP[Panel and text candidates]
  PROP --> QA[Coverage and order policy]
  QA --> AUTO[Versioned automatic layout]
  EDIT[User correction] --> RES[Effective layout]
  AUTO --> RES
  RES --> CAM[Camera steps and full page fallback]
  TILE --> DRAW[Render]
  CAM --> DRAW
```

# 7. Rendering engine and image quality

Keep the original page in canonical coordinates. Draw a fit-scale preview over a neutral backdrop, and composite visible higher-resolution tiles as they arrive, sharing one affine camera transform. Use overlap or consistent-edge sampling to prevent seams and avoid intermediate bitmap crops. Prepare only surfaces likely to be drawn. View frames reuse Paint, Matrix, geometry and tile lists, with no source IO, decode, allocation-heavy work or Compose recomposition on pointer movement. Use one frame callback per display tick while animating. The refresh interval is 16.67 ms at 60 Hz, 11.11 ms at 90 Hz and 8.33 ms at 120 Hz. Request a higher cadence only if justified while interactive and verify on device. [Android frame rate](https://developer.android.com/media/optimize/performance/frame-rate)

For a step, union art, assigned text and safety padding. With usable viewport W × H and target bounds w × h, fit at min(W/w, H/h) with scale clamps for art resolution and user zoom. Pick the least abrupt camera center that contains the union, then constrain panning to the page plus intentional letterbox. If lettering is too small and the layout has unambiguous text clusters, emit ordered overlapping subviews that preserve the overall panel and cover all associated text. If that evidence is weak, keep the whole panel with fast pinch access. Group adjacent small panels only when both remain legible, their order is unambiguous, and neither is a reveal. Full-page preview always restores the prior camera.

Interpolate center in canonical coordinates and scale in log space, using a monotonic eased path. Prototype 140–260 ms based on travel and zoom, with instant/short transitions across pages, long moves, or reduced-motion settings. Pinch and drag sample the current displayed transform and take ownership immediately. Mid-transition next/back targets start from that same transform. Never queue several animations. Tap moves one step. Swipe turns a page at fit scale in paged modes, pans while zoomed, and respects explicit RTL. One-finger tap at center toggles controls, double tap anchors zoom to the touch point, and accessible controls expose Previous, Next, Full Page and Exit. On rotation replan from the canonical anchor and new insets.

Spoiler masking is off by default. Offer a restrained mask around the target only when the panel polygon and text ownership are reliable. Include the complete dialogue-safe area. Disable it during gestures, on unresolved polygons and in preview. No speculative crop may hide text with no recovery. Show the previous preview until the next preview is ready, with a quiet loading indicator for a sustained miss. Refine on the same anchor without flash.

Use platform ImageDecoder with headers checked before pixel allocation, and BitmapRegionDecoder after format, orientation and tile-correctness validation. A compressed archive entry may need a bounded encoded staging file even where the underlying codec supports regions. Use sampled full previews or stripes if regional decode fails. For PDF, render directly into bounded target tiles through a serialized PdfRenderer session. Choose preview level near screen resolution and switch levels with hysteresis as zoom changes. Use filtered sampling for interactive transforms. Compare codec downsample against high-quality offline resampling using fine-line and glyph charts and licensed artwork. Preserve embedded RGB profiles where supported, use sRGB fallback for untagged images, and test wide-gamut behavior on capable devices before enabling a wide-gamut window. Keep enhancements opt-in and reversible. Apply grayscale, contrast and sharpening to display or export only. Keep original data immutable and crop margins as a viewport preference. [ImageDecoder](https://developer.android.com/reference/android/graphics/ImageDecoder) · [BitmapRegionDecoder](https://developer.android.com/reference/android/graphics/BitmapRegionDecoder) · [PdfRenderer](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer)

# 8. Reading-order algorithm

Use deterministic hierarchical cuts plus weighted precedence. Basic coordinate sorting is a baseline and a deterministic tie-break, since a slightly taller panel can reorder an entire row. Recursive XY-cut groups clear rows and columns, but ambiguous cuts and overlap need graph reasoning. Learned ranking is a Phase 0 comparator if geometry fails sufficiently often. Its score may add evidence but cannot override validated manual sequence.

1. Respect authored or manual order when present and valid. In RTL map horizontal positions into mirrored space for comparisons and keep geometry unchanged. Vertical mode uses increasing y across the logical scroll axis.
2. Build a hierarchy from clean gutter cuts supported by pixel runs and layout gaps. Score by span, width, absence of cuts through candidates, consistency across analysis scales and direction priors. Child ordering follows the cut axis. Where horizontal and vertical splits conflict, retain both interpretations for scoring.
3. Inside unsplit clusters, construct candidate precedence edges for strong above/below separation, common-row alignment and leading-side relationship. Consider parent/inset edges and cross-spread continuity separately. For overlap with weak separation, avoid manufacturing a strong pairwise constraint. A contained panel can be shown with its parent, visited separately with clear sequence evidence, or fall back.
4. Apply strong structural edges first. Coalesce duplicate evidence. Resolve cycles by rejecting the least-supported edge only when evidence margins exceed a calibrated threshold, and otherwise surface ambiguity. Run stable topological sort ordered by hierarchy, top coordinate, mirrored x and stable ID. Compare near-tied alternatives by conflicting pair mass and text ownership. Leave ambiguous leaves grouped only if all content fits.
5. Require coverage of every accepted panel identity and assigned dialogue region. Maintain an auditable reason list, such as missing coverage, alternate order tied, or ambiguous overlap. If the policy declines, return a specifically labeled full-page step and optional edit action. Preserve accepted annotations for inspection. Do not auto-edit order after the reader has entered a page.

Record order accuracy under exact sequence and pairwise accuracy, with annotator-accepted alternative sequences. Map across model revisions by geometry and step ID where possible, falling back to the page-level anchor. For two separately scanned pages, use explicit book viewing order, first-page side and one-page offset. Treat a physically single spread as a separate logical plane. [Comics layout research survey](https://onlinelibrary.wiley.com/doi/10.1111/tops.12476)

# 9. Database and versioning

| Table | Key and important fields |
| --- | --- |
| Book | UUID, activeRevisionId, title, sortTitle, seriesId, issueLabel, issueSort, importAt, lastOpenedAt, readingDirection, metadataSource |
| Source | UUID, bookId FK, provider URI or managed relative path, persistedGrant, sourceKind, availability, lastCheckedAt |
| BookRevision | UUID, sourceId FK, quickFingerprint, optional verifiedContentSHA256, byteSize, modifiedAt, indexVersion, indexStatus |
| Page | revisionId + stable locator ID, ordinal unique in revision, original name, entry offset/locator, encoded fingerprint, width, height, orientation, spreadHint |
| Series, Contributor, BookContributor | Normalized sort/display names, role, junction unique by book/person/role |
| Collection, CollectionBook | User name and sort preference, membership, user-defined order |
| AutoLayout | pageKey + detector key, geometry codec version, order version/direction, provenance, candidate payload, resolved steps, confidence/reasons, readyAt |
| ManualLayout | page content identity + revision, parent auto provenance, ordered shape/step payload, safe areas, user edit revision and timestamp |
| Progress | bookId, revision/page key, canonical center, scale intent, mode, stepId nullable, generation/update timestamp |
| Bookmark, History | Stable ID, bookId, content/page anchor, time and optional label, history coalesced per book session |
| CacheEntry | Cache key, relative path, bytes, creation and last-use buckets, state |

Use FKs and indexes for book series/author, progress recent, ordinals, collection sort and queued revision status. Use Room FTS for title, series and creator search, with fallback Unicode-token strategy tested for CJK. DataStore holds small global preferences, with per-book overrides in the database. Save navigation on settled boundaries with short coalescing and on backgrounding. Update layout edits and result metadata transactionally. Manual edits remain pinned to content identity across model updates. On source replacement, confirm ambiguous relocation and never silently bind a correction to a different image. Export a user-controlled versioned metadata backup with content signatures and optional labels. Reconnect provider files via picker on restore. Exclude artwork, cached tiles and URI grants from backups. Browser-visible or system logs have redacted paths and titles.

Separate DB migrations, index schema, coordinate schema, decoder/color revision, detector artifact digest, preprocessing/postprocessing version, ordering version and export profile. Order can be recomputed from retained candidates independently of inference. Test forward migration over fixtures and refuse unsupported future backup formats without modifying existing state. [Room](https://developer.android.com/training/data-storage/room)

# 10. Cache and prefetch

Use priority bands. P0 visible preview, then current visible tiles. P1 current layout and next/previous previews, biased toward actual direction. P2 layouts on the next two pages with cached preview reuse. P3 covers and opt-in background analysis. Keep P0 reserved execution capacity. Number of pages is a window, with bytes as the hard limit. Deduplicate in-flight requests by key and own each cancellation by subscriber count and session generation. Publish a new layout mid-page only on explicit user action or at the next page boundary, avoiding a moving target.

Preview/tile key = page content identity + canonical orientation + decoder/recipe version + region + sample level + pixel/color policy. Cover key adds selected source page/crop. Layout key = page content identity + detector SHA-256 + preprocess × postprocess versions. Order adds geometry revision, direction, spread policy and algorithm version. Prefer verified page digest obtained as bytes are already consumed. Use source/index fingerprint and revision identity before a digest exists. Reopen invalidation handles changed provider IDs, file size/time anomalies, stale grants and partial indexing.

Use byte-weighted LRU with active-frame leases, visible preview pinning, and separate reservations for pixel work and analysis. Example planning caps are 32 MiB steady decoded pixels on low-RAM devices and 64 MiB on Pixel 7, with separately budgeted pending allocation and GPU/native overhead. Tune after PSS and Graphics measurements. A 3000 × 4500 RGBA bitmap alone consumes about 51.5 MiB. Use sampled previews plus candidate 512px tiles. Software readable analysis surfaces and display tiles have separate lifetimes. On memory pressure, cancel speculative work, drop offscreen tiles, shrink buffers, release inactive interpreter when practical and retain active preview. Verify stale references are released.

Disk cache is bounded by user-configurable and available-space limits, initially 256 MiB for derived displays/staging subject to measurement. Store original compressed entries temporarily only when seekability or repeated region decode requires it. Store covers and layout metadata across sessions with independent quotas. Evict derived bytes before metadata, preserve manual edits and progress, and allow transparent regeneration. Never evict managed original files through cache cleanup. Intra-process concurrency reserves bytes before work. Cleanup handles app death and stale locks.

Lazy current/next is the default. Whole-book preprocessing moves latency forward but consumes energy and processes unread content. Offer Analyze book as explicit work capped by storage, thermal and charging policy. Use WorkManager only for opted-in deferred work, constrained to charging and suitable battery/storage conditions, with checkpoint per page. Interactive reader preempts it. No periodic polling or persistent service. [WorkManager constraints](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)

# 11. UI/UX design system

Use warm off-white or neutral charcoal surfaces, high-contrast ink text and one subtle accent for selected actions. Prototype light #F7F5F0 / #1B1B1B, dark #151515 / #F1EFEA, and author-independent reader backgrounds #000000, #151515 or off-white. Measure actual contrast including translucent chrome over artwork. Use system UI typography or a locally bundled, OFL-cleared Instrument Sans candidate with system glyph fallback. Screen title 28sp, section 18sp, body 16sp and metadata 13–14sp with flexible wrapping. Use 4dp spacing steps, 16dp phone margins, 24dp larger gutters, minimal corner rounding, 48dp minimum targets and visible keyboard/focus states. Artwork covers retain aspect ratio and never receive decorative overlays that obscure title art. Progress uses a thin track below the cover with accessible textual percentage.

Adopt e-reader progress and resume patterns, album-library cover rhythm, and photo-viewer chrome that disappears during inspection. Use Panels and YACReader as reviewed product references and Apple Books, Apple Music and Google Photos as design-review subjects for Phase 0. Distill interaction principles and create original visual assets and component geometry. No network font loading.

Respect system font scale, reduce motion, talkback, contrast, keyboard/D-pad and orientation. Expose meaningful actions beyond gestures, announce page/step on navigation with throttling, and avoid forced content announcements during pan. Artwork semantics describe the page and position. Text transcription is outside this scope. [Android accessibility guidance](https://developer.android.com/guide/topics/ui/accessibility)

# 12. Screen specifications

| Screen | Layout and default behavior | Empty, error and accessibility |
| --- | --- | --- |
| Library | Continue row if available, then compact cover grid. Search, collection filter and import action. List toggle uses covers, title, creator, issue and progress. Sort by recency, title, series or import date. | Empty library has one primary Add comics action. Missing sources show repair state. Covers announce title and progress once. |
| Import | Android picker for files/folder and Open with intent support. Stage only if provider lacks durable local access. Open first readable page while metadata completes. | Explain local copy size if known, progress/cancel for staging, picker repair for revoked grants. Duplicate content offers existing copy or separate entry. |
| Search and collections | Search title/series/author with incremental results. Collection detail supports add/remove, manual ordering and grid/list. History and bookmarks available from library or book context. | Clear empty results and active filters. Collection removal affects membership only. |
| Book details | Cover, title, issue, creators, series, progress, resume, bookmarks, source health and analysis status. Direct cover tap resumes from library. | Unknown metadata remains editable. Reveal source error without losing metadata. |
| Reader | Fit page first. Chrome hidden once reading starts. Mode menu offers Page, Guided, Spread and Vertical. Per-book LTR/RTL, left/right first-page side, progress indicator toggle. Scrubber previews pages without committing until release. | Explicit next/back and preview actions. Pending analysis remains full page. Failure shows recoverable overlay with Retry or page navigation. |
| Reader controls | Top exit/title and overflow. Bottom page count, modes, bookmarks, scrubber. Quick brightness adjusts window brightness only, with reset to system. | Respect cutouts, system back and gesture insets. Orientation follows user or per-book setting. |
| Settings | Motion speed/instant, page-fit, rendering preferences, processing/battery policy, cache storage, metadata backup and privacy/licenses. | Controls include current values and defaults. Cache clear leaves originals, progress and corrections intact. |
| Edit Panels | Whole page with numbered regions. Select shape, resize via handles, draw rectangle, advanced polygon handles, merge/split, delete, reorder via accessible list and adjust dialogue-safe extent. | Undo/redo within draft. Save atomic and immediately replan current anchor. Preview uses draft. Reset auto with undo of reset where possible. Give keyboard and button alternative to dragging. |

Tap center reveals controls or closes preview. Dedicated Full Page action toggles preview for the current source plane. Explicit jump clears temporary zoom and keeps reading preferences. Back closes preview or editor first, then chrome and reader. A save conflict after source change keeps the draft and offers reopening it on its original revision. Remove-from-library and delete-managed-copy are distinct actions. Never request deletion of source originals as a side effect.

# 13. File formats, security and privacy

| Format | Implementation and limits |
| --- | --- |
| CBZ/ZIP | Read the central directory with ZipFile where a filesystem path exists. Compare Apache Commons Compress seekable-channel support for SAF FDs; stage a bounded private original copy for nonseekable providers if approved in import UX. Open individual entries, verify size/CRC where available, validate actual decompressed byte count. ZIP64 and encoding fixtures required. |
| CBR/RAR and CB7/7z | The reader imports supported single-file archives through libarchive into a local seekable CBZ. It streams only supported regular image entries, retains the original image bytes, and uses the same reader and cache as a native CBZ. Initial import uses temporary space for the source archive plus the local CBZ. Verify large solid archives, decoder memory, older Android devices, and malformed archive recovery before production release. [Pinned dependency and packaging details](app/libs/README.md) |
| PDF | PdfRenderer with seekable FD, raster output into preview and tile surfaces. Serialize access and close each page promptly. Android 35 adds password parameters. Verify on device, offer explicit supported-platform behavior, and use an isolated renderer for untrusted documents where feasible via FD handoff. Compare PDFium only if supported feature gaps justify native maintenance. |
| Folders and images | SAF open document tree for folders, document picker for files, persist grants. Use opaque document IDs as locators and canonicalize EXIF. Recursion is bounded with cycle/duplicate detection. |
| Fixed-layout comic EPUB | Parse comic EPUB spine and fixed layout separately, with external URLs disabled and no active scripts. |

Use deterministic natural sort by path components, digit runs compared without integer overflow, normalized case and Unicode for sorting only, then original path and entry ordinal as tie-breaks. Keep actual locators lossless. Ignore non-image entries and resource forks, resolve duplicate names by central-directory identity, and prefer explicit ComicInfo.xml cover role when consistent with ordinal mapping. Disable XML external entities and DTDs and bound depth and size. Read only needed entries, preserve the original, and label unsupported password cases. Do not store passwords. [SAF](https://developer.android.com/training/data-storage/shared/documents-files) · [libarchive](https://github.com/libarchive/libarchive) · [PdfRenderer](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer) · [ComicInfo schema](https://github.com/anansi-project/comicinfo)

Treat document providers, ZIP/RAR headers, image metadata, PDFs, XML and backups as untrusted. Read via explicit grants, match magic and structure, reject traversal on any filesystem write and use generated cache names. Never recursively extract archives or honor links/device entries. Set configurable, documented ceilings per job for archive entries, output bytes, dimensions, pixel multiplication, cache allocation and decode wall time. Combine compression-ratio heuristics with absolute byte ceilings and show errors for legitimate oversized inputs. Test initial bounds against thousand-page and high-resolution volumes before freezing them. Keep native methods behind narrow FD/byte contracts, and prefer a killable isolated process for risky decoding when compatibility and startup budgets allow. Export only to a user-selected SAF destination. No INTERNET permission in the core build, no telemetry SDKs, no auth, no broad storage permission, no copyrighted bundled art and no unauthorized sources. Use app-private database, layout and cache stores, and opt out of default cloud backup for sensitive data. Verify merged manifest, outbound traffic and airplane-mode behavior. [Android backup controls](https://developer.android.com/identity/data/autobackup)

# 14. Performance engineering plan

These are proposed acceptance gates, with feasibility to be established in Phase 0. Pixel 7 is the reference. Add an older 4 GB/60 Hz phone, a genuinely low-RAM Android device, and a 120 Hz phone or tablet. Use production-equivalent signed/minified builds. Record OS/API, device, refresh mode, battery, charging, ambient temperature, thermal state, brightness, compilation profile, file size and cache state. Bench directories and archives on internal storage separately from removable and remote SAF providers. Compile with and without Baseline Profiles for attribution.

| Scenario | Instrumented measurement | Provisional Pixel 7 gate |
| --- | --- | --- |
| Cold start, indexed library | Process killed, warm OS baseline, first usable library and fully drawn. Separate reboot/storage-cold trial. | p90 usable library ≤1 s |
| Open indexed CBZ | Tap → first readable page, baseline local ZIP, 2–6 MP JPEG pages. Fresh process and warm process reported separately. Report cold decoded-cache path and disk hit separately. | p90 ≤300 ms for warm process and disk-preview hit; gate cold cache after feasibility |
| Cached guided navigation | Input → first changed frame and settled transform. | p95 first visible response within two refresh intervals |
| Rendering | Transition, pinch and continuous scroll frame deadlines, using missed-frame ratios and p95/p99 intervals. | 60 Hz first, <1% missed deadlines in standard scripted run. Qualify 90/120 separately on supporting devices. |
| Inference | Model load, preprocessing, inference, postprocessing and total queue delay versus preview lead time. | Aspirational warm p95 ≤200 ms on reference initial resolution; current preview remains independent if missed |
| Long session | Graphic/native/managed memory, peak PSS and OOM, GC and thermal behavior in 60-min scripted run. | Zero OOM/ANR and stable post-warmup retained memory; set absolute PSS after measured base cost |
| Idle and energy | CPU/core residency, wakeups and mWh for matched full-page and guided sessions, plus foreground idle and app background. | No periodic work with analysis disabled; interactive guided energy ceiling set against measured baseline after Phase 0 |

Run at least 30 independent opening/startup trials per device and condition initially, with more runs for tail confidence. Use Macrobenchmark StartupTimingMetric and FrameTimingMetric, AndroidX Microbenchmark for sorting, decode and geometry, Perfetto FrameTimeline and scheduling traces, plus graphics and native memory counters. Baseline Profiles cover launch, resume, cached open and reader controls. Add release trace sections for stage timings and frame publication. For battery compare fixed brightness, temperature and reading cadence. Use supported power rails or external power measurement where available, and battery telemetry for coarse trends. Report bytes, run counts, confidence intervals and raw trace locations. [Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview) · [Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/overview) · [Perfetto FrameTimeline](https://perfetto.dev/docs/data-sources/frametimeline)

When frame debt or thermal load rises, reduce speculation, stop background analysis, decrease inference concurrency and tighten tile residency before degrading current visible lettering. Sustained throttling may switch to page-only analysis-on-demand. Test GPU and NPU only with the same outputs, delegate warmup and complete energy accounting. Keep a CPU route for unsupported devices.

### Pixel 7 debug baseline

Inkframe 0.28.0 on Android 16, using Daytripper in full-page mode. The [ADB harness](research/benchmark_page_turns.py) times the interval from the app's page-navigation handler to its next artwork draw callback. It does not measure physical touch-to-photon latency or frame presentation. The app's trace classifies decoded-page cache hits and misses. Image sources may still be warm in the operating system's file cache.

| Condition | Samples | p50 | Observed range |
|---|---:|---:|---:|
| Six forward turns and six reverse turns; all cache hits | 12 | 7 ms | 6–10 ms |
| Backward and return turn after each of three process restarts; all cache misses | 6 | 49 ms | 42–63 ms |

The warm samples in order were 10, 7, 8, 9, 7, 7, 9, 8, 6, 7, 9, and 7 ms. The restart pairs were 42 and 49 ms, 42 and 54 ms, and 52 and 63 ms. Percentiles use nearest rank. These small samples establish a baseline for this comic and device. Release-mode measurements across varied source files and device classes are still needed.

Open a comic in full-page mode and run `python3 research/benchmark_page_turns.py <adb-serial>`. To sample the first backward turn, reopen the reader in a fresh process on a page past the beginning and add `--distance 1 --backward-first`. The script returns to the starting page after each completed run.

# 15. Testing and benchmarking

Build a licensed fixture corpus with source/rights manifest, title, publisher, acquisition, permission scope, jurisdiction, representation, edition and hash. The complete Manga109 dataset is academic/noncommercial. The official Manga109-s subset has 87 commercially approved volumes under its terms. Review the exact download terms, citation, redistribution and model-use rights. eBDtheque offers 100 heterogeneous annotated pages by request, with commercial clearance to verify. DCM772 and COMICS offer historical Western material for research, with image/annotation rights verified per asset and territory. Historical pages cannot represent current Western layout. Commission contemporary rights-cleared layouts or obtain publisher permission for train and release evaluation. Commercial copies of Daytripper, Watchmen, Sandman, Saga and Batman can define separately controlled internal reading tasks within applicable terms. Do not bundle, upload, share, or train on those editions without documented rights. [Manga109 terms](https://manga109.github.io/manga109-project-website/en/index.html) · [eBDtheque](https://ebdtheque.univ-lr.fr/database/) · [DCM772 paper](https://doi.org/10.3390/jimaging4070089) · [COMICS](https://github.com/miyyer/comics)

Split by title, creator and related edition where practical, with explicit Western contemporary, historical, manga, webtoon, color, scan, dark-gutter, splash, spread, inset and difficult overlap strata. Ensure a held-out common comparison set and an oversampled hard set. Double-label challenging pages for polygons/boxes, text bounds and ownership, admissible orders and fallback expectation. Adjudicate high disagreement and report slice sample sizes. Propose 1,000 held-out pages from at least 30 titles with sample-size expansion for rare severe failures. Keep synthetic fixtures separate from accuracy estimates.

| Area | Proposed release criterion and test |
| --- | --- |
| Guided quality | On accepted guided pages use one-to-one matching at box IoU ≥0.5, report mask IoU where applicable, AP across IoU thresholds, recall and precision. Target ≥99% panel recall, ≥97% precision, ≥97% exact accepted sequence and ≤0.5% clipped dialogue regions. Report bootstrap intervals clustered by book. Track silent miss at page level with a proposed ≤1% upper confidence bound across accepted pages. Report coverage of eligible pages by style, initially ≥75% for Western and manga separately. |
| Safe fallback | All fixtures forced to low confidence, missing model, timeout or ambiguous ordering expose full page and advance explicitly. Fallback preserves content, anchor and edit action. Test score calibration and coverage by slice before broadening acceptance. |
| Formats and security | Corpus covers Unicode and numeric ordering, very large CBZ, ZIP64, duplicate names, solid and encrypted variants, bad CRC, corrupt PDF, oversized dimensions, provider disconnect, revoked grant, low disk and process death. No crash/leak or unintended filesystem write, and typed recoveries remain accessible. |
| Reader and image quality | Golden or tolerance-based transform tests for LTR/RTL, anchors, pinch focus, interruption, rotation and spoiler safe areas. Compare screenshots of thin lines, glyphs and profile transforms, with zero visible seams or blank-frame flicker in repeated cached navigation. |
| Library and editing | Import → resume → edit → reopen → back up/restore works offline. Enforce correction precedence, atomicity, migration and source replacement behavior. Search creator/series with accented and CJK text. |
| Stability and access | Zero unrecoverable reader error in planned fixtures and 60-min stress run. Test TalkBack, 200% font scale, contrast, reduce motion, keyboard/D-pad, tablet and fold window changes. Verify no required gesture lacks an accessible action. |

Add unit and property tests for transforms, order graph determinism, confidence thresholds, identity and sorting. Run integration tests against fake SAF providers and Room migration fixtures. Run fuzzing at parser and metadata boundaries using bounded, authorized test fixtures. Add instrumentation for thousands of pages, concurrent import/reading and abandoned job cleanup. Add lab script smoke tests for each comparator and counterbalanced user tasks for clipped dialogue and orientation recovery. Publish metrics with detector, data and runtime hashes.

# 16. Dependency and license inventory

| Item | Baseline and obligations |
| --- | --- |
| Kotlin, kotlinx.coroutines, AndroidX Compose, Room, DataStore, WorkManager, benchmarks | Apache-2.0 upstream projects. Pin artifacts with Gradle verification and retain applicable license/NOTICE files, audit transitive binaries. [Kotlin](https://github.com/JetBrains/kotlin) · [AndroidX](https://github.com/androidx/androidx) |
| Platform codecs, Canvas, PdfRenderer and SAF | Use public platform APIs. Audit app-bundled libraries separately from device platform code. |
| Commons Compress | Apache-2.0 candidate if required for seekable ZIP; verify exact dependency tree. [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) |
| libarchive | BSD-style upstream with component-specific terms. Inspect compiled RAR/ZIP modules and linked libraries, pin version, enable only required readers and track upstream updates. [License](https://github.com/libarchive/libarchive/blob/master/COPYING) |
| LiteRT and optional ORT/NCNN | Apache-2.0 / MIT / BSD-3-Clause upstream. Pin operator/runtime artifacts. Validate native builds, ABI splits, transitive notices and accelerator redistribution independently. |
| OpenCV | Apache-2.0 for modern versions, inspect contrib and build config if moved to app. Keep desktop harness versions pinned. |
| Detection weights and data | No third-party weights preapproved. Keep training-data rights, base checkpoint and toolchain, exporter, checkpoint/digest, quantization inputs, runtime and notices as independent fields. |
| Typography and icons | System type by default. Bundle font only after recording OFL notice and reserved-name handling if modified. Use original icons or an audited set. |

Generate SBOM and release notices from the resolved graph and amend with native/model/font inventories. For every shipped artifact record source URL, version, license expression, digest, transitive dependencies, modification state, notices and review disposition. Review commercial rights and redistribution terms before release. Verify again on upgrades. No test data in release build.

# 17. Roadmap

| Phase | Scope and dependency | Deliverable, tests and exit requirement |
| --- | --- | --- |
| 0 Feasibility | Rights review, fixtures and baseline spikes. | Compare View and Compose Canvas on Pixel 7 and low-end, APK/native weight and energy for LiteRT vs ORT; verify format, provenance, image tile and source-access risks. Exit with committed dataset manifest, captured traces, reproducible model harness and selection decisions. |
| 1 Reader | Depends on source/index and renderer spike. | CBZ/ZIP, images, fullscreen, gestures, progress, preview cache. Automated reopen, turn, tile, orientation and source-loss tests. Exit when reference opening and 60 Hz gates pass on representative local fixtures. |
| 2 Detection | Depends on paid-use/redistribution rights and corpus. | Offline detector, calibration, persistent layouts and abstention. Automated title-disjoint metrics and inference reports. Exit with approved weight chain and style-stratified quality/coverage. |
| 3 Guidance | Depends on detector contracts and reader. | Order graph, viewport plans, motion, preview and dialogue-safe fallback. Geometry and gesture tests. Exit on dialogue and order gates and stable navigation under interruption. |
| 4 Library | Depends on catalog and progress schema. | Grid/list, import, search, series, collections, bookmarks, history and accessible controls. UI smoke and migration tests. Exit on airplane-mode end-to-end tasks and accessibility review. |
| 5 Formats and editor | Depends on format spikes and layout contracts. | CBR/PDF/folders, advanced corrections, spread/vertical and format error recovery. Parser fixtures, migration and correction tests. Exit with explicit supported variant matrix. |
| 6 Optimization | Depends on representative end-to-end workload. | Profiles, power/thermal data, memory budgets, lower-device tuning and optional high refresh. Run automated benchmark regression comparisons. Exit after stable 60-min sessions and measured performance gates. |
| 7 Production | Depends on signed build and all prior gates. | Release readiness review, app store, notices, compatibility, security, accessibility. Exit with install/update/restore and release rollback process verified. |

Phase 0 uses disposable experiments. Keep implementation work gated on results from real hardware and rights-cleared material. Verify regional pricing and review coverage before using any competitive claims externally.

# 18. Risk register

| Risk | Impact and observable trigger | Mitigation and owner |
| --- | --- | --- |
| Western domain shift | Missing insets or clipped balloons on held-out contemporary pages | CV lead acquires modern licensed data, calibrates per failure type, keeps recall and coverage gates |
| Model rights ambiguity | Inconsistent code/model/dataset declarations | Release lead verifies exact digests and grants. Train independently if needed |
| Ambiguous order | High disagreement or graph cycles in overlaps/spreads | Layout lead adds observed grouping evidence and preserves full-page view |
| GPU upload jank | Perfetto shows frame debt despite warm decode | Rendering lead bounds tile uploads/residency, compares Canvas variants and direct GL only if justified |
| Nonseekable SAF or solid CBR | Unbounded staging or slow jumps | IO lead profiles local copy and bounded sequential cursor, communicates unsupported variants |
| Decoder failure or malicious input | Native crash, OOM or malformed container | Security lead enforces budgets, uses isolation when validated, tracks dependency updates |
| Thermal drain | Tail latency and battery increase in long sessions | Performance lead limits queue and worker concurrency, adapts prefetch from traces |
| Data loss | Changed source or migration remaps edits | Data lead preserves content identity, tests migrations and backup restore |
| Product quality | Guided benchmarks pass yet readers prefer overview | UX lead runs matched reading sessions and prioritizes preview, text and reliable modes |

# 19. Repository structure

```text
app/                       composition root, Android lifecycle and navigation
core/data/                 Room, migrations, settings, catalog repositories
core/io/                   source, index, SAF, decode and metadata
core/layout/               detector adapters, geometry, order and confidence
feature/library/           library, import, collections and search
feature/reader/            session, cache, camera, gestures, artwork View
feature/editor/            local corrections and preview
feature/export/            optional e-ink conversion after core release
benchmark/                 macrobenchmark, microbenchmark and profile generation
research/                  experiment harness, rights manifest, scorecards
docs/                      decisions, format matrix, threat model, benchmark methods
```

Treat the structure as ownership boundaries. Start compact and promote folders to Gradle modules when native build, test isolation or dependency boundaries warrant it. Store only fixtures permitted for distribution, and keep restricted corpora locally with manifest pointers.

# 20. Smallest premium MVP and e-ink roadmap

The closed beta needs CBZ/ZIP and JPEG/PNG/WebP, immediate fullscreen preview, pinch/double tap, LTR and RTL paged plus Guided, adjustable/instant motion, one-action full-page preview, local progress and bookmarks, simple panel correction, and cover grid with import and Continue Reading. Include approved offline weights and Western/manga acceptance gates. General release adds remaining essential formats, full editor, mature library and tablet/vertical modes. A launch-quality spatial experience depends on predictable fallback and fine lettering even when the model declines.

E-ink is post-release. Kobo documents native CBZ/CBR support and Clara BW at 1072 × 1448 portrait. Export zero-padded sequential cropped images in a new CBZ, with explicit review for fallback pages, optional interstitial overview and intact splash compositions. Preserve order and validate decoded file output. Profile rotation, scaling, trim, grayscale transfer and optional ordered versus error-diffusion dithering against fine lettering and refresh ghosting. Compare PNG and quality-controlled JPEG; keep color default for general Android exports. Validate each actual Kobo model/firmware.

For Kindle sideloading evaluate supported PDF and Send to Kindle EPUB paths on real hardware. Treat Send to Kindle as an optional external user action. Guided View for published comics uses Kindle Create/KDP workflow and authored regions. Keep published-format authoring and personal sideload tests separate. Examine KCC’s ISC-licensed approach and dependencies, and prototype device-specific output only after checking support and distribution. [Kobo formats](https://help.kobo.com/hc/en-us/articles/360017763713-File-formats-your-Kobo-eReader-and-Kobo-Books-app-support) · [Clara BW specification](https://kobo-blog.files.svdcdn.com/production/assets/KoboClaraBW_Factsheet_2024-07-23-160601_ikbw.pdf) · [Kindle Create](https://kdp.amazon.com/en_US/help/topic/GUGQ4WDZ92F733GC) · [KCC](https://github.com/ciromattia/kcc)

# 21. Production readiness checklist

- [ ] Reproduce startup, cached open, frame deadlines and power tests on the device matrix with build, corpus and trace IDs.
- [ ] Validate held-out Western and manga quality, subgroup coverage, fallback and dialogue safety with confidence intervals.
- [ ] Approve model, native code, dependency, font and evaluation rights. Bundle required notices and verify release manifest.
- [ ] Pass CBZ/ZIP/CBR/PDF/folder and image fixture matrix, corrupt-input safety, source repair and thousand-page memory tests.
- [ ] Verify accessibility, reduced motion, orientation, high-font-scale layouts and keyboard/TalkBack actions.
- [ ] Test process death, Room migration, local backup/restore, partial imports, storage exhaustion and cache cleanup.
- [ ] Verify all essential flows offline, no default telemetry, app-private metadata and explicit export destination.
- [ ] Check current Play target SDK, ABI requirements including native page-size compatibility, signed install/update and store privacy declarations.
- [ ] Validate release candidate with reader sessions and publish known format/firmware limitations.

## Final engineering decision

Build Kotlin + Compose around a purpose-built hardware Canvas View. Use platform decode and PDF APIs, SAF, Room and a narrow archive layer. Ship a CPU-first compact detector only after artifact clearance, with CV for gutter evidence and conservative proposal refinement. Independently build hierarchical/graph order, calibrated fallback, dialogue-safe cameras, user overrides and a byte-budgeted scheduler. Render from original pixels, open at preview quality immediately, and decouple inference from first paint. Keep speculative work small and lifecycle-bound. Use a no-network build for the core.

The largest risks are model provenance, Western layout generalization, dialogue omissions, solid-archive latency and texture-upload tails. Inkframe differentiates itself through instant local access, honest full-page fallback, clear lettering across styles, interruptible motion, and persistent personal corrections. Validate those behaviors with measured device traces and actual reading preference before expanding scope.

## Implementation decisions

Start with a single Android app module, Kotlin, Compose for controls, and a custom hardware-accelerated View for artwork. Keep the boundaries above as packages until there is a build or dependency reason to split them. Adopt API 28 as the minimum. Use the View as the reference renderer and revisit it only if profiling connects persistent missed frame deadlines to that rendering path.

Build the first slice from file picker to readable page. Support local CBZ/ZIP with JPEG, PNG and WebP, ordered page indexing, preview-first decoding, tap navigation, pinch-to-zoom, and position resume. Use platform ZipFile for directly accessible files and an explicitly labeled, bounded local copy when a provider cannot supply a usable archive path. Evaluate a seekable SAF ZIP adapter once real-file measurements show where copies matter. Implement with synthetic or rights-cleared fixtures and measure on Pixel 7 and a lower-end 60 Hz device as soon as the slice runs.

Build the panel evaluation harness alongside the reader. Start with dual-polarity gutter detection and synthetic layouts with known ground truth. Use the classical baseline to test geometry, LTR/RTL order, and full-page fallback. For the production candidate, train a compact panel-and-text detector using rights-cleared modern Western and manga material and a documented base checkpoint. Use LiteRT CPU first. Do not bundle Chika’s detector. Keep a full-page step whenever evidence leaves panel coverage, sequence, or dialogue inclusion uncertain. Only broaden guided coverage after the held-out style-specific quality gates pass.

Keep PDF on PdfRenderer and use libarchive as the candidate for CBR. Validate both after the CBZ vertical slice, with explicit unsupported-variant behavior. Keep e-ink export outside the core release. Device traces, corpus licenses, and measured detector quality remain release gates. They do not block implementation of import, rendering, navigation, or the evaluation harness.

## Shared library expansion

Keep one local catalog and distinct reading and playback experiences. Comics and manga share one image reader with per-book direction. Add reflowable EPUB as a text reader, and handle fixed-layout PDF separately. Audiobooks provide the next distinct media experience. Use typed progress anchors for image page/panel, EPUB locator, and audio chapter/time. Store book editions, creators with role, cover, source grants, and progress in a local database before broadening supported formats. Preserve existing comic anchors and corrections in that migration.

Release text EPUB with table of contents, typography, bookmarks, find-in-book and accessibility. Evaluate Readium Kotlin Toolkit for publication navigation and verify its exact dependency and license chain. For audio, start with DRM-free local MP3/M4B and explicit import of ordered tracks. Include resume by chapter/time, 15/30-second jumps, speed, sleep timer, volume interruption handling, headset and lock-screen controls, and a session notification. Verify chapter extraction by format and expose a fallback for files without chapter metadata. Use Media3 ExoPlayer and a MediaSessionService for user-initiated active playback, or MediaLibraryService when browsing by external media clients is required. Audio playback changes the original service policy only while needed to support an explicit playback session. [Media3 background playback](https://developer.android.com/media/media3/session/background-playback) · [Readium Kotlin Toolkit](https://github.com/readium/kotlin-toolkit)

Plan metadata editing, series and author grouping, deduplication, storage accounting, source repair, exportable progress/bookmarks, and separate handling for protected formats. Import by reference where a durable seekable local grant is available, with explicit local copies for incompatible providers. Add video as a later decision after validating subtitle/audio track selection, picture-in-picture, storage and codec coverage, and whether video belongs alongside a reading library.

### Production checkpoint for 0.16

The standard Gradle wrapper builds the Android app and runs the reader core regression suite with `./gradlew :app:testDebugUnitTest :app:assembleDebug`. The tests cover reflow page bounds, archive number sorting, EPUB resource paths, and idle reading-time accounting.

Audiobook playback now belongs to an Android foreground media service with a platform MediaSession. This increment retains the existing platform decoder and keeps its implementation behind a UI-independent connection. Playback position and listening time are saved by the service, speed is saved per book, and sleep timers continue while the UI is closed. On the Pixel 7, a generated long MP3 kept playing from the launcher and accepted Android media Pause. Validate physical Bluetooth and lock-screen behavior, then extend the shared audio path with chapter boundaries and multi-file books. Keep the current platform implementation or migrate to Media3 after comparing feature coverage, dependency cost, and regression risk on the same device tests. [Android Media3 background playback guidance](https://developer.android.com/media/media3/session/background-playback)
