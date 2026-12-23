import com.sun.net.httpserver.*;
import java.awt.*;
import java.awt.image.*;
import javax.imageio.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * High-concurrency InkFrame Multi-Platform Backend (Android + Web PWA) — v5 Cloud-Ready.
 *
 * Designed to scale smoothly for thousands of concurrent clients on Render, Docker, or OCI:
 * - Cloud-native $PORT / 0.0.0.0 binding + CORS preflight for Cloudflare Pages frontends
 * - Bounded thread pool (16..128 workers, 2048 queue, backlog 1024) with 503 overload shedding
 * - Per-IP sliding-window rate limiting (429 + Retry-After) & 1 MiB request body cap (413)
 * - O(1) indexed post/club/person maps + atomic versioned read-response cache + ETag (304)
 * - SSRF-hardened, 5-min TTL cached, streaming GZIP RSS/Podcast proxy (/inkframe/proxy/rss)
 * - Remote affiliate commission config (/inkframe/store/config) & referral telemetry
 * - Optional static Web PWA serving (auto-detects ../../web or INKFRAME_WEB_DIR)
 * - Headless-safe pre-rendered PNG artwork & live /health + /metrics observability
 */
public class InkframeDevServer {
    static final String CSRF = "inkframe-dev-csrf-token";
    static final int MAX_BODY_BYTES = 1024 * 1024; // 1 MiB safety cap
    static final int GZIP_MIN_BYTES = 512;

    static final Map<Integer, Map<String, Object>> CLUBS = new ConcurrentHashMap<>();
    static final Map<Long, Map<String, Object>> PEOPLE = new ConcurrentHashMap<>();
    static final List<Map<String, Object>> POSTS = new CopyOnWriteArrayList<>();
    static final Map<Long, Map<String, Object>> POSTS_BY_ID = new ConcurrentHashMap<>();
    static final Map<Long, List<Map<String, Object>>> REPLIES = new ConcurrentHashMap<>();
    static final Map<Long, Map<String, Integer>> EMOJIS = new ConcurrentHashMap<>();
    static final Map<Long, Set<String>> MY_EMOJIS = new ConcurrentHashMap<>();
    static final Map<Long, Map<String, Object>> POLLS = new ConcurrentHashMap<>();
    static final Map<Long, Map<String, Object>> BUDDY_READS = new ConcurrentHashMap<>();
    static final List<Map<String, Object>> CHALLENGES = new CopyOnWriteArrayList<>();
    static final Map<String, Map<String, Object>> CHALLENGES_BY_ID = new ConcurrentHashMap<>();
    static final List<Map<String, Object>> LEADERBOARD = new CopyOnWriteArrayList<>();
    static final Map<String, Object> DAILY_PROMPT = new ConcurrentHashMap<>();
    static final Map<String, Map<String, Object>> SYNC_PROGRESS = new ConcurrentHashMap<>();
    static final Map<String, String> KOSYNC_USERS = new ConcurrentHashMap<>();
    static final List<Map<String, Object>> INBOX = new CopyOnWriteArrayList<>();
    static final Set<Long> SAVED = ConcurrentHashMap.newKeySet();
    static final Set<Long> LIKED_POSTS = ConcurrentHashMap.newKeySet();
    static final Set<Long> MY_FOLLOWERS = ConcurrentHashMap.newKeySet();
    static final Map<Long, List<Map<String, Object>>> DIRECT_MESSAGES = new ConcurrentHashMap<>();
    static final Map<Long, AtomicInteger> DM_UNREAD = new ConcurrentHashMap<>();
    static final AtomicLong NEXT_DM_ID = new AtomicLong(1000);
    // Real Accounts, PBKDF2-SHA256 (310,000 rounds), Hashed Sessions, Per-Session CSRF, TOTP 2FA & Recurring Billing
    static final int PBKDF2_ITERATIONS = 310_000;
    static final long SESSION_ABSOLUTE_TTL_MS = 30L * 86_400_000L;
    static final long SESSION_IDLE_TTL_MS = 14L * 86_400_000L;
    static final long TOTP_CHALLENGE_TTL_MS = 5L * 60_000L;
    static final int FREE_MONTHLY_SYNC_LIMIT = 3;
    static final Set<String> COMMON_BAD_PASSWORDS = new HashSet<>(Arrays.asList(
        "password", "password123", "password1234", "inkframe123", "inkframe2026",
        "1234567890", "123456789012", "qwerty12345", "qwertyuiop", "admin12345",
        "letmein123", "welcome123", "iloveyou123", "changeme123", "abc12345678"
    ));
    static final List<String> ACADEMIC_DOMAINS = Arrays.asList(".edu", ".ac.in", ".edu.in", ".ac.uk", ".edu.au", ".ac.jp", ".edu.sg");
    static final Map<Long, Map<String, Object>> USERS_BY_ID = new ConcurrentHashMap<>();
    static final Map<String, Long> USERS_BY_EMAIL = new ConcurrentHashMap<>();
    static final Map<String, Long> USERS_BY_HANDLE = new ConcurrentHashMap<>();
    static final Map<String, SessionRecord> SESSIONS_BY_HASH = new ConcurrentHashMap<>();
    static final Map<String, TotpChallenge> TOTP_CHALLENGES = new ConcurrentHashMap<>();
    static final Map<String, AuthRateBucket> AUTH_RATE_BUCKETS = new ConcurrentHashMap<>();
    static final Map<String, Long> TOTP_USED_STEPS = new ConcurrentHashMap<>();
    static final Map<String, String> OAUTH_STATES = new ConcurrentHashMap<>();
    static final Map<String, Long> OAUTH_STATE_EXP = new ConcurrentHashMap<>();
    static final Map<String, String> OAUTH_PKCE_VERIFIERS = new ConcurrentHashMap<>();
    static final Map<String, String> MAGIC_CODES = new ConcurrentHashMap<>();
    static final Map<Long, Map<String, Object>> MEMBERSHIPS_BY_USER = new ConcurrentHashMap<>();
    static final Map<Long, List<Map<String, Object>>> INVOICES_BY_USER = new ConcurrentHashMap<>();
    static final Map<Long, Map<String, Object>> SYNC_QUOTA_BY_USER = new ConcurrentHashMap<>();
    static final AtomicLong NEXT_USER_ID = new AtomicLong(100);
    static final AtomicLong NEXT_INVOICE_NUM = new AtomicLong(1001);
    static volatile String DUMMY_PBKDF2_HASH = "";
    static final File AUTH_DATA_FILE = resolveAuthDataFile();
    static final Object AUTH_PERSIST_LOCK = new Object();

    static File resolveAuthDataFile() {
        String envDir = envOrEmpty("INKFRAME_DATA_DIR");
        File dir;
        if (!envDir.isEmpty()) dir = new File(envDir);
        else {
            File local = new File("community/dev-server/data");
            dir = local.getParentFile() != null && local.getParentFile().isDirectory()
                ? local
                : new File(System.getProperty("java.io.tmpdir"), "inkframe-data");
        }
        try { if (!dir.exists()) dir.mkdirs(); } catch (Exception ignored) {}
        return new File(dir, "inkframe_auth_store.json");
    }

    static final class SessionRecord {
        final String sessionId;
        final String tokenHash;
        final long userId;
        final String deviceLabel;
        final String userAgent;
        final String ipMasked;
        final long createdAtMs;
        volatile long lastSeenAtMs;
        final long expiresAtMs;
        final String csrfToken;

        SessionRecord(String sessionId, String tokenHash, long userId, String deviceLabel, String userAgent, String ipMasked, long createdAtMs, long lastSeenAtMs, long expiresAtMs, String csrfToken) {
            this.sessionId = sessionId;
            this.tokenHash = tokenHash;
            this.userId = userId;
            this.deviceLabel = deviceLabel;
            this.userAgent = userAgent;
            this.ipMasked = ipMasked;
            this.createdAtMs = createdAtMs;
            this.lastSeenAtMs = lastSeenAtMs;
            this.expiresAtMs = expiresAtMs;
            this.csrfToken = csrfToken;
        }
    }

    static final class TotpChallenge {
        final long userId;
        final long expiresAtMs;
        final AtomicInteger attempts = new AtomicInteger(0);
        TotpChallenge(long userId, long expiresAtMs) { this.userId = userId; this.expiresAtMs = expiresAtMs; }
    }

    static final class AuthRateBucket {
        final Deque<Long> hits = new ArrayDeque<>();
        synchronized boolean allow(long now, long windowMs, int maxHits) {
            long cutoff = now - windowMs;
            while (!hits.isEmpty() && hits.peekFirst() < cutoff) hits.pollFirst();
            return hits.size() < maxHits;
        }
        synchronized void record(long now, long windowMs) {
            long cutoff = now - windowMs;
            while (!hits.isEmpty() && hits.peekFirst() < cutoff) hits.pollFirst();
            hits.addLast(now);
        }
        synchronized void clear() { hits.clear(); }
        synchronized int retryAfterSec(long now, long windowMs) {
            if (hits.isEmpty()) return 1;
            long wait = (hits.peekFirst() + windowMs - now) / 1000L;
            return (int) Math.max(1L, wait);
        }
    }
    static final Set<Long> BLOCKED = ConcurrentHashMap.newKeySet();
    static final Set<Long> WATCHING_POSTS = ConcurrentHashMap.newKeySet();
    static final Set<String> SELECTED_TOPICS = ConcurrentHashMap.newKeySet();
    static final Map<Integer, Set<Long>> CLUB_MEMBER_IDS = new ConcurrentHashMap<>();
    static final List<Map<String, Object>> CLUB_INVITES = new CopyOnWriteArrayList<>();
    static final Map<Integer, List<Map<String, Object>>> CLUB_APPLICATIONS = new ConcurrentHashMap<>();
    static final List<Map<String, Object>> REPORTS = new CopyOnWriteArrayList<>();
    static final List<Map<String, Object>> CREATOR_WORKS = new CopyOnWriteArrayList<>();
    static final Map<String, Map<String, Object>> CREATOR_WORKS_BY_ID = new ConcurrentHashMap<>();
    static final Set<String> UNLOCKED_CHAPTERS = ConcurrentHashMap.newKeySet();
    static final List<Map<String, Object>> REFERRED_FRIENDS = new CopyOnWriteArrayList<>();
    static final Set<String> CLAIMED_REFERRAL_CODES = ConcurrentHashMap.newKeySet();
    static volatile String myClaimedReferralCode = "";

    // Universal eReader Auto-Delivery Hub (Kobo Clara BW / Kobo Sync API, OPDS 1.2, Wireless E-Ink Inbox, Kindle & PocketBook Email Relay)
    static final int MAX_UPLOAD_BOOK_BYTES = 50 * 1024 * 1024;
    static final long MAX_EREADER_DISK_BYTES = 256L * 1024 * 1024;
    static final File EREADER_STORAGE_DIR = new File(System.getProperty("java.io.tmpdir"), "inkframe-ereader-books");
    static final List<Map<String, Object>> EREADER_BOOKS = new CopyOnWriteArrayList<>();
    static final Map<String, Map<String, Object>> EREADER_BOOKS_BY_UUID = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, byte[]> EREADER_COVERS = new ConcurrentHashMap<>();
    static final Map<String, Object> EREADER_CONFIG = new ConcurrentHashMap<>();
    static final AtomicLong EREADER_SYNC_REV = new AtomicLong(1);
    static final AtomicLong EREADER_DELIVERIES = new AtomicLong();
    static final String SERVER_BOOT_ID = UUID.randomUUID().toString().substring(0, 8);
    static final List<String> EREADER_ACCESS_LOG = new CopyOnWriteArrayList<>();
    static final SecureRandom SECURE_RANDOM = new SecureRandom();

    static void recordEreaderAccess(String method, String path, int status, String ua) {
        String shortUa = ua == null ? "" : (ua.length() > 48 ? ua.substring(0, 48) : ua);
        EREADER_ACCESS_LOG.add(0, nowIso() + " " + method + " " + path + " -> " + status + (shortUa.isEmpty() ? "" : (" [" + shortUa + "]")));
        while (EREADER_ACCESS_LOG.size() > 25) EREADER_ACCESS_LOG.remove(EREADER_ACCESS_LOG.size() - 1);
    }

    static final AtomicInteger NEXT_CLUB_ID = new AtomicInteger(10);
    static final AtomicLong NEXT_POST_ID = new AtomicLong(200);
    static final AtomicLong NEXT_REPLY_ID = new AtomicLong(700);
    static final AtomicLong NEXT_INBOX_ID = new AtomicLong(950);
    static final AtomicLong NEXT_INVITE_ID = new AtomicLong(300);
    static final AtomicLong NEXT_APP_ID = new AtomicLong(400);
    static final AtomicInteger NEXT_WORK_ID = new AtomicInteger(200);

    // High-throughput response & media caches (versioned; invalidated atomically on writes)
    static final AtomicLong DATA_VERSION = new AtomicLong(1);
    static final ConcurrentHashMap<Integer, CachedPayload> ARTWORK_CACHE = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, CachedPayload> AVATAR_CACHE = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, Map<String, String>> AVATAR_SPECS = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, byte[]> AVATAR_CUSTOM_BYTES = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, String> AVATAR_CUSTOM_MIME = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, AtomicInteger> AVATAR_VERSIONS = new ConcurrentHashMap<>();
    static final int MAX_AVATAR_BYTES = 512 * 1024;
    static final ConcurrentHashMap<String, CachedPayload> READ_CACHE = new ConcurrentHashMap<>();
    static volatile long cachedDataVersion = 1;

    // Observability counters
    static final long STARTED_AT_MS = System.currentTimeMillis();
    static final AtomicLong REQ_TOTAL = new AtomicLong();
    static final AtomicLong REQ_304 = new AtomicLong();
    static final AtomicLong REQ_429 = new AtomicLong();
    static final AtomicLong REQ_5XX = new AtomicLong();
    static final AtomicLong CACHE_HITS = new AtomicLong();
    static final AtomicLong CACHE_MISSES = new AtomicLong();
    static final AtomicLong TOTAL_LATENCY_US = new AtomicLong();
    static final AtomicLong RSS_PROXY_HITS = new AtomicLong();
    static final AtomicLong STORE_REFERRALS = new AtomicLong();
    static final ConcurrentHashMap<String, AtomicLong> STORE_REFERRALS_BY_PARTNER = new ConcurrentHashMap<>();

    static final class CachedRss {
        final byte[] raw;
        final byte[] gzipped;
        final String contentType;
        final long expiresAtMs;
        CachedRss(byte[] raw, String contentType, long ttlMs) throws IOException {
            this.raw = raw;
            this.contentType = contentType;
            this.gzipped = raw.length >= GZIP_MIN_BYTES ? gzipBytes(raw) : null;
            this.expiresAtMs = System.currentTimeMillis() + ttlMs;
        }
    }

    static final ConcurrentHashMap<String, CachedRss> RSS_PROXY_CACHE = new ConcurrentHashMap<>();
    static final long RSS_CACHE_TTL_MS = 5L * 60_000L;
    static final int RSS_CACHE_MAX_ENTRIES = 256;
    static final ConcurrentHashMap<String, CachedRss> ARTICLE_PROXY_CACHE = new ConcurrentHashMap<>();
    static final long ARTICLE_CACHE_TTL_MS = 10L * 60_000L;
    static final int ARTICLE_CACHE_MAX_ENTRIES = 64;
    static final Set<String> RESTRICTED_FULL_TEXT_HOSTS = new HashSet<>(Arrays.asList(
        "economist.com", "wired.com", "technologyreview.com", "nautil.us",
        "sciencedaily.com", "bbc.co.uk", "bbc.com", "theguardian.com",
        "spectrum.ieee.org", "nature.com", "newscientist.com", "arstechnica.com",
        "nytimes.com", "wsj.com", "ft.com", "bloomberg.com",
        "theatlantic.com", "newyorker.com"
    ));
    static volatile String corsOrigin = "*";
    static volatile File webRootDir = null;

    static int rateLimitPerMinute = 600;
    static final ConcurrentHashMap<String, RateBucket> RATE_BUCKETS = new ConcurrentHashMap<>();
    static ThreadPoolExecutor executor;

    static final class CachedPayload {
        final byte[] raw;
        final byte[] gzipped;
        final String etag;
        final String contentType;

        CachedPayload(byte[] raw, String contentType) throws IOException {
            this.raw = raw;
            this.contentType = contentType;
            this.etag = "\"" + sha256Hex(raw).substring(0, 16) + "\"";
            this.gzipped = (raw.length >= GZIP_MIN_BYTES && contentType.startsWith("application/json"))
                ? gzipBytes(raw) : null;
        }
    }

    static final class RateBucket {
        long windowStartMs;
        int count;

        synchronized boolean allow(long nowMs, int limit) {
            if (limit <= 0) return true;
            if (nowMs - windowStartMs >= 60_000L) {
                windowStartMs = nowMs;
                count = 1;
                return true;
            }
            if (count >= limit) return false;
            count++;
            return true;
        }
    }

    static void invalidateReadCache() {
        long v = DATA_VERSION.incrementAndGet();
        READ_CACHE.clear();
        cachedDataVersion = v;
    }

    static void seed() {
        SELECTED_TOPICS.addAll(Arrays.asList("manga", "scifi", "audiobooks", "music", "comics"));

        addClub(1, "Comics & Manga", "Weekly manga discussions, graphic novel reading orders, and panel breakdowns.", true, "Manga");
        addClub(2, "Sci-Fi & Fantasy Book Club", "Deep dives into Dune, Hyperion, Project Hail Mary, and buddy reads.", true, "Sci-Fi");
        addClub(3, "Audiobook Listeners", "Best narrators, full-cast productions, and long-commute listening picks.", true, "Audiobooks");
        addClub(4, "Vinyl & Music Lounge", "Album of the week, soundtrack appreciation, and hi-fi listening setups.", true, "Music");
        addClub(5, "Indie Graphic Novels", "Hidden gems, small-press zines, and creator-owned art showcases.", false, "Comics");

        setDefaultAvatarSpec("club:1", "crimson", "comic", "none", "gold", "CM");
        setDefaultAvatarSpec("club:2", "indigo", "planet", "stars", "neon", "SF");
        setDefaultAvatarSpec("club:3", "violet", "headphones", "none", "prism", "AL");
        setDefaultAvatarSpec("club:4", "kintsugi", "vinyl", "none", "gold", "VM");
        setDefaultAvatarSpec("club:5", "emerald", "palette", "none", "minimal", "IG");

        setDefaultAvatarSpec("person:1", "amber", "reader", "glasses", "gold", "AR");
        setDefaultAvatarSpec("person:10", "rose", "artist", "glasses", "gold", "ML");
        setDefaultAvatarSpec("person:11", "emerald", "audiophile", "headphones", "minimal", "DB");
        setDefaultAvatarSpec("person:12", "ocean", "astronaut", "stars", "neon", "ST");
        setDefaultAvatarSpec("person:13", "violet", "scholar", "glasses", "double", "EV");
        setDefaultAvatarSpec("person:14", "kintsugi", "fox", "beret", "gold", "MC");

        addPerson(10, "Maya Lin", "maya_lin", "Graphic novel collector, sci-fi reader, and late-night manga binge reader.", true, 142, 38, 4, 3, Arrays.asList("Manga", "Sci-Fi", "Comics"));
        addPerson(11, "Devon Brooks", "devon_b", "Audiobook narrator enthusiast and fantasy worldbuilding nerd.", true, 89, 51, 4, 3, Arrays.asList("Audiobooks", "Fantasy", "Sci-Fi"));
        addPerson(12, "Sora Takahashi", "sora_t", "Curating cyberpunk manga shelves and ambient synthwave playlists.", true, 215, 64, 4, 3, Arrays.asList("Manga", "Music", "Sci-Fi"));
        addPerson(13, "Elena Vance", "elena_v", "Literary fiction, history podcasts, and weekend book club host.", false, 67, 29, 3, 2, Arrays.asList("Books", "Audiobooks"));
        addPerson(14, "Marcus Chen", "marcus_c", "Indie comic artist & vinyl soundtrack hunter.", false, 118, 44, 3, 2, Arrays.asList("Comics", "Music", "Manga"));

        addPost(35, 1, "Comics & Manga", 10, "Maya Lin", "maya_lin", "Poll",
            "Weekend Buddy Read Vote: Which sci-fi manga should we read next? 🚀",
            "Vote below for our December Buddy Read in c/Comics & Manga! @sora_t @devon_b @marcus_c drop your pitch in the replies! 📚",
            42, false, "/inkframe/media?id=1", null, null);
        addPoll(35, "Pick our December Buddy Read:", Arrays.asList("Planetes (Makoto Yukimura)", "Pluto (Naoki Urasawa)", "Blame! (Tsutomu Nihei)", "Nausicaä (Hayao Miyazaki)"), new int[]{24, 19, 15, 31});

        addPost(34, 2, "Sci-Fi & Fantasy Book Club", 11, "Devon Brooks", "devon_b", "Discussion",
            "Project Hail Mary audiobook vs EPUB — which hits harder? 🎧✨",
            "Everyone says Ray Porter's narration elevates the story. @elena_v @maya_lin is it worth switching from EPUB to the audiobook halfway through?",
            38, false, null, "https://archive.org/details/alice_in_wonderland_librivox", "Narrator comparison clip (2:14)");

        addPost(33, 1, "Comics & Manga", 12, "Sora Takahashi", "sora_t", "Media Showcase",
            "Akira 4K restoration vs original manga panel layout 🔥",
            "Re-reading volume 1 alongside the film—the architectural detail in Neo-Tokyo still hasn't been topped. Tap the artwork below to zoom in!",
            54, false, "/inkframe/media?id=2", null, null);

        addPost(32, 4, "Vinyl & Music Lounge", 14, "Marcus Chen", "marcus_c", "Poll",
            "Best reading soundtrack genre for late-night sessions? 🎵",
            "Testing lossless FLAC albums on InkFrame's player tonight. @sora_t what's on your turntable right now?",
            29, false, "/inkframe/media?id=3", null, null);
        addPoll(32, "Favorite reading background music:", Arrays.asList("Lo-Fi & Ambient Synth", "Anime & Film OSTs", "Classical / Piano", "Pure Silence"), new int[]{34, 28, 19, 12});

        addPost(31, 5, "Indie Graphic Novels", 14, "Marcus Chen", "marcus_c", "Art & Process",
            "Color palette study: Kyoto Kintsugi vs Deep Reef for night reading 🎨",
            "Tested both new InkFrame themes while lettering my indie sci-fi zine. @maya_lin @alex_reader which one feels easier on the eyes?",
            46, false, "/inkframe/media?id=4", null, null);

        addPost(30, 2, "Sci-Fi & Fantasy Book Club", 13, "Elena Vance", "elena_v", "Spoiler",
            "[SPOILER] Dune Messiah ending discussion — did Paul make the only choice?",
            "Full spoiler thread for Chapter 24 onwards! Let's unpack the golden path and Alia's transformation with @devon_b.",
            31, true, null, null, null);

        addPost(29, 3, "Audiobook Listeners", 13, "Elena Vance", "elena_v", "Community Shelf",
            "Top 5 full-cast audiobooks for long holiday flights ✈️🎧",
            "Compiling a community shelf for travel season. Drop your favorite multi-narrator productions below—tagging @devon_b for his sci-fi picks!",
            27, false, null, "https://archive.org/details/alice_in_wonderland_librivox", "Sample full-cast preview (1:45)");

        addPost(28, 1, "Comics & Manga", 10, "Maya Lin", "maya_lin", "Buddy Read",
            "Buddy Read Check-in: Planetes Vol. 1 (Chapters 1–6) 🌌",
            "Share your favorite panel from the first 6 chapters! No spoilers past Chapter 6 please—@sora_t loved the debris-collector EVA sequence.",
            22, false, "/inkframe/media?id=5", null, null);
        addBuddyRead(28, "Planetes Vol. 1", 12, 6, 14, true, 4, "Milestone Ch. 6 Unlocked: Hachimaki's EVA rescue sequence sets up his entire character arc for Vol. 2!");

        addPost(27, 4, "Vinyl & Music Lounge", 12, "Sora Takahashi", "sora_t", "Media Showcase",
            "Blade Runner & Cowboy Bebop vinyl pressings side-by-side 💿",
            "Finally tracked down a clean Japanese pressing of Seatbelts' OST. Listen to the horn section warm-up clip!",
            49, false, "/inkframe/media?id=6", "https://archive.org/details/alice_in_wonderland_librivox", "Turntable soundcheck (0:58)");

        addPost(26, 2, "Sci-Fi & Fantasy Book Club", 11, "Devon Brooks", "devon_b", "Poll",
            "How do you read long fantasy epics (Stormlight / Malazan)? 📖",
            "Curious how everyone here splits between EPUB, physical hardcovers, and M4B audiobooks! @elena_v",
            33, false, null, null, null);
        addPoll(26, "Your preferred epic fantasy format:", Arrays.asList("EPUB / Digital Reader", "Audiobook (M4B / MP3)", "Both (Immersion Reading)", "Physical Hardcover"), new int[]{29, 22, 37, 18});

        String[][] extraTopics = {
            {"25", "5", "Indie Graphic Novels", "10", "Maya Lin", "maya_lin", "Recommendation", "5 European bande dessinée albums every Moebius fan needs", "Start with The Incal and World of Edena—@marcus_c the linework is jaw-dropping! ✨", "26", "/inkframe/media?id=7"},
            {"24", "3", "Audiobook Listeners", "11", "Devon Brooks", "devon_b", "Discussion", "Playback speed check: 1.0x purist or 1.5x speed listener? ⏩", "I stick to 1.15x for fiction and 1.5x for non-fiction. Where do you land @elena_v?", "35", null},
            {"23", "1", "Comics & Manga", "12", "Sora Takahashi", "sora_t", "Media Showcase", "Double-page spread appreciation: Berserk vs Vagabond ⚔️", "InkFrame's spread reader makes Inoue's brushwork look insane on a tablet.", "61", "/inkframe/media?id=8"},
            {"22", "2", "Sci-Fi & Fantasy Book Club", "13", "Elena Vance", "elena_v", "Recommendation", "Cozy sci-fi books like Becky Chambers' Monk & Robot ☕🤖", "Looking for warm, low-stakes, philosophical sci-fi novellas for rainy weekends.", "28", null},
            {"21", "4", "Vinyl & Music Lounge", "14", "Marcus Chen", "marcus_c", "Discussion", "FLAC vs 320kbps MP3 on mobile IEMs — can you hear the difference? 🎧", "Tested both in InkFrame's Music player today with a neutral EQ curve.", "24", null},
            {"20", "5", "Indie Graphic Novels", "14", "Marcus Chen", "marcus_c", "Art & Process", "How I scan & package my handmade zines into CBZ files 📦", "Using 300 DPI PNGs + WebP compression keeps a 48-page zine under 18 MB!", "32", "/inkframe/media?id=9"},
            {"19", "1", "Comics & Manga", "10", "Maya Lin", "maya_lin", "Spoiler", "[SPOILER] Chainsaw Man Part 1 finale retrospective", "Marking this spoiler-protected for anyone still catching up—@sora_t that pacing was wild.", "41", null},
            {"18", "3", "Audiobook Listeners", "13", "Elena Vance", "elena_v", "Recommendation", "Best public-domain LibriVox recordings that sound studio-grade 🎙️", "Just imported Alice in Wonderland and The Time Machine—drop your favorites!", "19", null},
            {"17", "2", "Sci-Fi & Fantasy Book Club", "11", "Devon Brooks", "devon_b", "Buddy Read", "Hyperion Cantos Buddy Read — Priest's Tale reactions 😱", "That first pilgrim tale sets the tone like nothing else in sci-fi. @maya_lin thoughts?", "37", "/inkframe/media?id=10"},
            {"16", "4", "Vinyl & Music Lounge", "12", "Sora Takahashi", "sora_t", "Recommendation", "Ambient Japanese jazz albums for Sunday morning reading 🎷", "Ryo Fukui's Scenery + a cup of pour-over coffee is undefeated.", "44", null},
            {"15", "1", "Comics & Manga", "14", "Marcus Chen", "marcus_c", "Discussion", "Vertical scroll vs page-by-page spread mode for webtoons & manga?", "InkFrame's toggle between scroll and spread is honestly my favorite feature.", "29", null},
            {"14", "5", "Indie Graphic Novels", "10", "Maya Lin", "maya_lin", "Media Showcase", "Risograph zine haul from this weekend's indie comic fest! 🎨", "Picked up 6 tiny print runs—sharing the cover collage below!", "36", "/inkframe/media?id=11"},
            {"13", "3", "Audiobook Listeners", "11", "Devon Brooks", "devon_b", "Discussion", "Sleep timer habits: 15 min, 30 min, or End of Chapter? 🌙", "End of Chapter saves me from losing my place every single night.", "23", null},
            {"12", "2", "Sci-Fi & Fantasy Book Club", "13", "Elena Vance", "elena_v", "Discussion", "Importing .FB2, .MD, and .TXT fan-translations cleanly into Books 📚", "Just tested InkFrame's new automatic EPUB3 converter on an old .fb2 sci-fi novel—flawless!", "48", null},
            {"11", "4", "Vinyl & Music Lounge", "14", "Marcus Chen", "marcus_c", "Media Showcase", "Studio Ghibli Joe Hisaishi symphonic suite appreciation 🎻", "Nothing pairs better with reading Nausicaä than the original orchestral vinyl.", "52", "/inkframe/media?id=12"},
            {"10", "1", "Comics & Manga", "12", "Sora Takahashi", "sora_t", "Recommendation", "Underrated cyberpunk manga from the 1990s besides Ghost in the Shell", "Check out Battle Angel Alita, Eden: It's an Endless World, and Appleseed!", "33", null},
            {"9", "2", "Sci-Fi & Fantasy Book Club", "10", "Maya Lin", "maya_lin", "Spoiler", "[SPOILER] Three-Body Problem: Dark Forest theory breakdown", "Full spoiler zone for Book 2! @devon_b @elena_v did you see the droplet twist coming?", "39", null},
            {"8", "3", "Audiobook Listeners", "13", "Elena Vance", "elena_v", "Buddy Read", "December Audiobook Challenge: 10 hours before New Year's! 🎯", "Post your InkFrame Wrapped stats here when you hit the milestone!", "25", null},
            {"7", "5", "Indie Graphic Novels", "14", "Marcus Chen", "marcus_c", "Discussion", "Best wordless / silent graphic novels? (The Arrival, Robot Dreams)", "Visual storytelling without a single speech bubble is pure magic.", "31", null},
            {"6", "4", "Vinyl & Music Lounge", "12", "Sora Takahashi", "sora_t", "Discussion", "Favorite video game soundtracks for focus work? (Hollow Knight, Nier)", "Christopher Larkin's Greenpath track has been on loop all week.", "40", null},
            {"5", "1", "Comics & Manga", "11", "Devon Brooks", "devon_b", "Discussion", "What was the very first manga or comic that got you hooked?", "Mine was Bone by Jeff Smith in middle school—still holds up!", "27", null},
            {"4", "2", "Sci-Fi & Fantasy Book Club", "13", "Elena Vance", "elena_v", "Recommendation", "Short story anthologies by Ted Chiang & Ken Liu ✨", "Stories of Your Life and Others is mandatory reading for sci-fi fans.", "45", null},
            {"3", "3", "Audiobook Listeners", "10", "Maya Lin", "maya_lin", "Discussion", "Do you annotate quotes while listening to audiobooks?", "I drop quick timestamp bookmarks and post my favorite quotes to c/Audiobook Listeners!", "18", null},
            {"2", "5", "Indie Graphic Novels", "12", "Sora Takahashi", "sora_t", "Recommendation", "Best indie sci-fi comics of the last 5 years (Saga, Descender, Monstress)", "Monstress's art style alone deserves a physical deluxe edition.", "34", null},
            {"1", "1", "Comics & Manga", "10", "Maya Lin", "maya_lin", "Recommendation", "Best completed sci-fi manga to read in a weekend? 🚀📚", "Just finished Pluto and looking for another tight, completed sci-fi series under 10 volumes. @sora_t @marcus_c any hidden gems?", "28", "/inkframe/media?id=1"}
        };

        for (String[] row : extraTopics) {
            long id = Long.parseLong(row[0]);
            boolean spoiler = "Spoiler".equals(row[6]);
            addPost(id, Integer.parseInt(row[1]), row[2], Long.parseLong(row[3]), row[4], row[5], row[6],
                row[7], row[8], Integer.parseInt(row[9]), spoiler, row[10], null, null);
        }

        seedEmojis(35, "🔥", 18, "❤️", 14, "🤯", 6, "👏", 9);
        addBuddyRead(17, "Hyperion Cantos", 10, 3, 9, false, 0, "Milestone Ch. 3 Unlocked: Father Hoyt's journal reveals the Cruciform secret on Hyperion!");
        addBuddyRead(8, "December Audiobook Challenge", 10, 5, 19, true, 5, "Milestone 5h Unlocked: Halfway there! Drop your favorite narrator pick in the replies.");
        seedEmojis(34, "❤️", 19, "👏", 11, "🔥", 8);
        seedEmojis(33, "🤯", 24, "🔥", 17, "❤️", 15);
        seedEmojis(32, "🔥", 12, "❤️", 10, "😂", 4);
        seedEmojis(31, "👏", 16, "❤️", 13, "🔥", 9);
        seedEmojis(29, "❤️", 11, "👏", 7);
        seedEmojis(27, "🔥", 21, "❤️", 18, "🤯", 9);
        seedEmojis(1, "🔥", 12, "❤️", 8, "🤯", 4);

        REPLIES.put(35L, new CopyOnWriteArrayList<>(Arrays.asList(
            reply(501, 11, "Devon Brooks", "devon_b", "@maya_lin Voting Planetes! Only 4 omnibus volumes and the hard sci-fi character work is phenomenal. 🚀", 14),
            reply(502, 12, "Sora Takahashi", "sora_t", "Seconding @devon_b on Planetes! Though Nausicaä's manga is a masterpiece too 🔥", 11),
            reply(503, 14, "Marcus Chen", "marcus_c", "@maya_lin @sora_t If Nausicaä wins I'll share my favorite panel breakdowns every week! 🎨", 9),
            reply(504, 13, "Elena Vance", "elena_v", "Count me in for whichever wins—first time doing a manga Buddy Read! ❤️", 7)
        )));
        REPLIES.put(34L, new CopyOnWriteArrayList<>(Arrays.asList(
            reply(505, 10, "Maya Lin", "maya_lin", "@devon_b 100% switch to the audiobook—there's a musical element in the second half that hits way harder in audio! 🎶", 16),
            reply(506, 13, "Elena Vance", "elena_v", "Agreed with @maya_lin! Ray Porter's comedic timing makes Rocky unforgettable. 😂", 12)
        )));
        REPLIES.put(33L, new CopyOnWriteArrayList<>(Arrays.asList(
            reply(507, 14, "Marcus Chen", "marcus_c", "@sora_t Otomo's perspective grids are still the gold standard. That Neo-Tokyo skyline spread is pure art! 🤯", 15),
            reply(508, 10, "Maya Lin", "maya_lin", "Zooming in on the lightbox view makes those background buildings pop!", 8)
        )));
        REPLIES.put(31L, new CopyOnWriteArrayList<>(Arrays.asList(
            reply(509, 10, "Maya Lin", "maya_lin", "@marcus_c Kyoto Kintsugi for late-night reading, Botanical Café for Sunday mornings! ✨", 10)
        )));
        REPLIES.put(1L, new CopyOnWriteArrayList<>(Arrays.asList(
            reply(510, 11, "Devon Brooks", "devon_b", "@maya_lin Try Planetes! Only 4 omnibus volumes and unforgettable character arcs.", 9),
            reply(511, 12, "Sora Takahashi", "sora_t", "Seconding @devon_b! Also check out Blame! for pure atmosphere.", 6)
        )));

        INBOX.add(inbox(901, "Mentioned you", "@marcus_c tagged you in c/Indie Graphic Novels", false, "2026-12-14 23:10:00", 31L, null));
        INBOX.add(inbox(902, "Replied to a discussion", "Devon Brooks replied in c/Comics & Manga", false, "2026-12-14 22:45:00", 35L, 501L));
        INBOX.add(inbox(903, "Started following you", "Sora Takahashi (@sora_t)", false, "2026-12-14 21:40:00", null, null));
        INBOX.add(inbox(904, "Liked your post", "Maya Lin reacted 🔥 to your discussion", true, "2026-12-14 20:10:00", 35L, null));

        seedEngagementLoops();
        seedSocialProfileAndDms();
        seedAuthAccounts();
        seedCreatorMarketplace();
        seedEreaderHub();

        KOSYNC_USERS.put("alex_reader", "inkframe");
        putSync("demo-alice-epub-md5", "Alice in Wonderland", 0.42, "Chapter 5 · Advice from a Caterpillar", "Kobo Libra Colour (KOReader)", "kobo-libra-01");
        putSync("demo-planetes-cbz-md5", "Planetes Vol. 1", 0.50, "Chapter 6 · Page 112", "Boox Page E-Ink", "boox-page-01");
        putSync("demo-orbital-fb2-md5", "Orbital Drift", 0.78, "Chapter 9 · Re-entry", "Kobo Clara BW (Nickel)", "kobo-clara-01");
        putSync("15dd3107f199ca36c96cde18893e6073", "Alice's Adventures in Wonderland", 0.4667, "/body/DocFragment[7]/body", "Google Pixel 7", "inkframe-client");

        // Pre-warm all 12 gallery PNGs into memory cache at startup (0ms first-load latency)
        for (int i = 1; i <= 12; i++) {
            try { getOrRenderArtwork(i); } catch (IOException ignored) {}
        }
    }

    static void seedEreaderHub() {
        EREADER_CONFIG.put("koboToken", "inkframe-sync-token");
        EREADER_CONFIG.put("pairCode", "K7M4");
        EREADER_CONFIG.put("autoSendOnDownload", true);
        EREADER_CONFIG.put("syncMode", "new_only"); // new_only | all | manual
        EREADER_CONFIG.put("selectedDevice", "kobo-clara-bw");
        EREADER_CONFIG.put("kindleEmail", "");
        EREADER_CONFIG.put("pocketbookEmail", "");
        String fromEmail = envOrEmpty("INKFRAME_FROM_EMAIL");
        EREADER_CONFIG.put("senderEmail", fromEmail.isEmpty() ? "delivery@inkframe.app" : fromEmail);

        addEreaderBook(
            "6d3f1c8a-2b74-4f10-9e11-100000000011",
            "Alice's Adventures in Wonderland",
            "Lewis Carroll",
            "epub",
            "https://www.gutenberg.org/ebooks/11.epub3.images",
            "https://www.gutenberg.org/cache/epub/11/pg11.cover.medium.jpg",
            "Public Domain classic — auto-synced to Kobo, OPDS, Kindle & Wireless eReader Inbox.",
            "Fantasy",
            "pg-11",
            365000L,
            null
        );
        addEreaderBook(
            "6d3f1c8a-2b74-4f10-9e11-100000001342",
            "Pride and Prejudice",
            "Jane Austen",
            "epub",
            "https://www.gutenberg.org/ebooks/1342.epub3.images",
            "https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg",
            "Beloved Regency classic — ready for wireless Kobo Clara BW & universal eReader sync.",
            "Classic",
            "pg-1342",
            720000L,
            null
        );
        addEreaderBook(
            "6d3f1c8a-2b74-4f10-9e11-100000000084",
            "Frankenstein; Or, The Modern Prometheus",
            "Mary Wollstonecraft Shelley",
            "epub",
            "https://www.gutenberg.org/ebooks/84.epub3.images",
            "https://www.gutenberg.org/cache/epub/84/pg84.cover.medium.jpg",
            "The foundational science-fiction classic — DRM-free EPUB3 ready for all eReaders.",
            "Sci-Fi",
            "pg-84",
            510000L,
            null
        );
    }

    static Map<String, Object> addEreaderBook(
        String uuid,
        String title,
        String author,
        String format,
        String sourceUrl,
        String coverUrl,
        String description,
        String genre,
        String externalId,
        long sizeBytes,
        byte[] uploadedBytes
    ) {
        String cleanFmt = (format == null || format.isBlank()) ? "epub" : format.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (cleanFmt.isEmpty()) cleanFmt = "epub";
        String cleanTitle = (title == null || title.isBlank()) ? "Untitled Book" : title.trim();
        if (cleanTitle.length() > 140) cleanTitle = cleanTitle.substring(0, 140);
        String cleanAuthor = (author == null || author.isBlank()) ? "Inkframe Library" : author.trim();
        if (cleanAuthor.length() > 90) cleanAuthor = cleanAuthor.substring(0, 90);

        // Deduplicate existing active entry by externalId, sourceUrl, or exact title+author
        for (Map<String, Object> existing : EREADER_BOOKS) {
            boolean matchExt = externalId != null && !externalId.isBlank() && externalId.equals(existing.get("externalId"));
            boolean matchUrl = sourceUrl != null && !sourceUrl.isBlank() && sourceUrl.equals(existing.get("sourceUrl"));
            boolean matchName = cleanTitle.equalsIgnoreCase(String.valueOf(existing.get("title")))
                && cleanAuthor.equalsIgnoreCase(String.valueOf(existing.get("author")));
            if (matchExt || matchUrl || matchName) {
                long rev = EREADER_SYNC_REV.incrementAndGet();
                existing.put("removed", false);
                existing.put("updatedRev", rev);
                existing.put("updatedAt", nowIso());
                if (uploadedBytes != null && uploadedBytes.length > 0) {
                    storeEreaderBytes(String.valueOf(existing.get("uuid")), uploadedBytes);
                    existing.put("sizeBytes", (long) uploadedBytes.length);
                    existing.put("hasLocalBytes", true);
                }
                return existing;
            }
        }

        String id = (uuid != null && !uuid.isBlank()) ? uuid : UUID.randomUUID().toString();
        long rev = EREADER_SYNC_REV.incrementAndGet();
        Map<String, Object> book = new ConcurrentHashMap<>();
        book.put("uuid", id);
        book.put("title", cleanTitle);
        book.put("author", cleanAuthor);
        book.put("format", cleanFmt);
        book.put("sourceUrl", sourceUrl != null ? sourceUrl.trim() : "");
        book.put("coverUrl", coverUrl != null ? coverUrl.trim() : "");
        book.put("description", description != null && !description.isBlank() ? description.trim() : "Synced wirelessly via Inkframe eReader Hub.");
        book.put("genre", genre != null && !genre.isBlank() ? genre.trim() : "Books");
        book.put("externalId", externalId != null ? externalId.trim() : "");
        book.put("sizeBytes", uploadedBytes != null ? (long) uploadedBytes.length : Math.max(0L, sizeBytes));
        book.put("hasLocalBytes", uploadedBytes != null && uploadedBytes.length > 0);
        book.put("createdAt", nowIso());
        book.put("updatedAt", nowIso());
        book.put("updatedRev", rev);
        book.put("removed", false);
        book.put("emailStatus", "ready");
        if (uploadedBytes != null && uploadedBytes.length > 0) {
            storeEreaderBytes(id, uploadedBytes);
        }
        EREADER_BOOKS.add(0, book);
        EREADER_BOOKS_BY_UUID.put(id, book);
        return book;
    }

    static File ereaderBookFile(String uuid) {
        String safe = uuid.replaceAll("[^a-zA-Z0-9_-]", "");
        return new File(EREADER_STORAGE_DIR, safe + ".bin");
    }

    static File ereaderKoboEpubFile(String uuid) {
        String safe = uuid.replaceAll("[^a-zA-Z0-9_-]", "");
        return new File(EREADER_STORAGE_DIR, safe + ".kobo.epub");
    }

    static synchronized void storeKoboEpubBytes(String uuid, byte[] bytes) {
        if (bytes == null || bytes.length < 30 || bytes.length > MAX_UPLOAD_BOOK_BYTES) return;
        if (!EREADER_STORAGE_DIR.exists()) EREADER_STORAGE_DIR.mkdirs();
        File target = ereaderKoboEpubFile(uuid);
        try {
            java.nio.file.Files.write(target.toPath(), bytes);
        } catch (IOException ignored) {}
    }

    static byte[] buildImagePagesEpubFromCbz(String uuid, String title, String author, byte[] cbzBytes) {
        if (cbzBytes == null || cbzBytes.length < 30 || cbzBytes[0] != 'P' || cbzBytes[1] != 'K') return null;
        List<Map.Entry<String, byte[]>> pages = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(cbzBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null && pages.size() < 160) {
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.startsWith("__macosx") || lower.contains("/.")) continue;
                if (!(lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp"))) continue;
                byte[] img = readBoundedStream(zis, 4 * 1024 * 1024);
                if (img.length > 100) pages.add(new AbstractMap.SimpleEntry<>(name, img));
            }
        } catch (Exception e) {
            return null;
        }
        if (pages.isEmpty()) return null;
        pages.sort(Comparator.comparing(Map.Entry::getKey, String.CASE_INSENSITIVE_ORDER));
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
            try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
                byte[] mimeBytes = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
                ZipEntry mimeEntry = new ZipEntry("mimetype");
                mimeEntry.setMethod(ZipEntry.STORED);
                mimeEntry.setSize(mimeBytes.length);
                mimeEntry.setCompressedSize(mimeBytes.length);
                CRC32 crc = new CRC32();
                crc.update(mimeBytes);
                mimeEntry.setCrc(crc.getValue());
                zos.putNextEntry(mimeEntry);
                zos.write(mimeBytes);
                zos.closeEntry();

                writeZipText(zos, "META-INF/container.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n"
                    + "  <rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles>\n"
                    + "</container>\n");

                StringBuilder manifest = new StringBuilder();
                StringBuilder spine = new StringBuilder();
                StringBuilder navItems = new StringBuilder();
                StringBuilder ncxPoints = new StringBuilder();
                int idx = 1;
                for (Map.Entry<String, byte[]> p : pages) {
                    String lower = p.getKey().toLowerCase(Locale.ROOT);
                    String ext = lower.endsWith(".png") ? "png" : (lower.endsWith(".webp") ? "webp" : "jpg");
                    String imgMime = ext.equals("png") ? "image/png" : (ext.equals("webp") ? "image/webp" : "image/jpeg");
                    String imgFile = "images/page" + idx + "." + ext;
                    String xhtmlFile = "page" + idx + ".xhtml";
                    zos.putNextEntry(new ZipEntry("OEBPS/" + imgFile));
                    zos.write(p.getValue());
                    zos.closeEntry();
                    String coverProp = (idx == 1) ? " properties=\"cover-image\"" : "";
                    manifest.append("    <item id=\"img").append(idx).append("\" href=\"").append(imgFile).append("\" media-type=\"").append(imgMime).append("\"").append(coverProp).append("/>\n");
                    manifest.append("    <item id=\"pg").append(idx).append("\" href=\"").append(xhtmlFile).append("\" media-type=\"application/xhtml+xml\"/>\n");
                    spine.append("    <itemref idref=\"pg").append(idx).append("\"/>\n");
                    navItems.append("      <li><a href=\"").append(xhtmlFile).append("\">Page ").append(idx).append("</a></li>\n");
                    ncxPoints.append("    <navPoint id=\"np").append(idx).append("\" playOrder=\"").append(idx).append("\"><navLabel><text>Page ").append(idx).append("</text></navLabel><content src=\"").append(xhtmlFile).append("\"/></navPoint>\n");
                    writeZipText(zos, "OEBPS/" + xhtmlFile,
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n"
                        + "<html xmlns=\"http://www.w3.org/1999/xhtml\" lang=\"en\"><head><title>" + escXml(title) + " - Page " + idx + "</title>"
                        + "<style>html,body{margin:0;padding:0;background:#fff;text-align:center}img{max-width:100%;max-height:100vh;width:auto;height:auto;display:block;margin:0 auto}</style></head>\n"
                        + "<body><img src=\"" + imgFile + "\" alt=\"Page " + idx + "\"/></body></html>\n");
                    idx++;
                }
                writeZipText(zos, "OEBPS/nav.xhtml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n"
                    + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"en\">\n"
                    + "<head><title>Contents</title></head><body><nav epub:type=\"toc\"><h1>" + escXml(title) + "</h1><ol>\n"
                    + navItems + "</ol></nav></body></html>\n");
                writeZipText(zos, "OEBPS/toc.ncx",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n"
                    + "  <head><meta name=\"dtb:uid\" content=\"urn:uuid:" + escXml(uuid) + "\"/></head>\n"
                    + "  <docTitle><text>" + escXml(title) + "</text></docTitle>\n"
                    + "  <navMap>\n" + ncxPoints + "  </navMap>\n</ncx>\n");
                writeZipText(zos, "OEBPS/content.opf",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\">\n"
                    + "  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n"
                    + "    <dc:identifier id=\"bookid\">urn:uuid:" + escXml(uuid) + "</dc:identifier>\n"
                    + "    <dc:title>" + escXml(title) + "</dc:title>\n"
                    + "    <dc:creator>" + escXml(author) + "</dc:creator>\n"
                    + "    <dc:language>en</dc:language>\n"
                    + "    <meta name=\"cover\" content=\"img1\"/>\n"
                    + "    <meta property=\"dcterms:modified\">" + nowIso() + "</meta>\n"
                    + "  </metadata>\n"
                    + "  <manifest>\n"
                    + "    <item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n"
                    + "    <item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n"
                    + manifest
                    + "  </manifest>\n"
                    + "  <spine toc=\"ncx\">\n" + spine + "  </spine>\n</package>\n");
            }
            return baos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    static synchronized void storeEreaderBytes(String uuid, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_UPLOAD_BOOK_BYTES) return;
        if (!EREADER_STORAGE_DIR.exists()) EREADER_STORAGE_DIR.mkdirs();
        File target = ereaderBookFile(uuid);
        try {
            java.nio.file.Files.write(target.toPath(), bytes);
        } catch (IOException ignored) {
            return;
        }
        // Keep temp disk usage strictly under 256 MiB
        long total = 0L;
        File[] files = EREADER_STORAGE_DIR.listFiles();
        if (files != null) {
            for (File f : files) total += f.length();
            if (total > MAX_EREADER_DISK_BYTES) {
                Arrays.sort(files, Comparator.comparingLong(File::lastModified));
                for (File f : files) {
                    if (total <= MAX_EREADER_DISK_BYTES) break;
                    if (f.getName().equals(target.getName())) continue;
                    long len = f.length();
                    if (f.delete()) total -= len;
                }
            }
        }
    }

    static void deleteEreaderStoredFile(String uuid) {
        File f = ereaderBookFile(uuid);
        if (f.exists()) f.delete();
        File ke = ereaderKoboEpubFile(uuid);
        if (ke.exists()) ke.delete();
    }

    static File resolveEreaderBookFile(Map<String, Object> book) throws IOException {
        String uuid = String.valueOf(book.get("uuid"));
        File f = ereaderBookFile(uuid);
        if (f.isFile() && f.length() > 0) return f;
        String src = String.valueOf(book.getOrDefault("sourceUrl", ""));
        if (src.isEmpty()) return null;
        byte[] fetched = fetchRemoteBinarySafe(src, MAX_UPLOAD_BOOK_BYTES);
        if (fetched != null && fetched.length > 0) {
            storeEreaderBytes(uuid, fetched);
            book.put("sizeBytes", (long) fetched.length);
            return f.isFile() ? f : null;
        }
        return null;
    }

    static byte[] extractEpubCoverBytes(byte[] epubBytes) {
        if (epubBytes == null || epubBytes.length < 30 || epubBytes[0] != 'P' || epubBytes[1] != 'K') return null;
        byte[] fallbackImg = null;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(epubBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("__macosx")) continue;
                boolean isImg = name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp");
                if (!isImg) continue;
                boolean looksCover = name.contains("cover");
                if (looksCover || fallbackImg == null) {
                    byte[] img = readBoundedStream(zis, 2 * 1024 * 1024);
                    if (img.length > 200) {
                        if (looksCover) return img;
                        fallbackImg = img;
                    }
                }
            }
        } catch (Exception ignored) {}
        return fallbackImg;
    }

    static List<Map<String, String>> splitMarkdownOrTextChapters(String raw, String fallbackTitle) {
        List<Map<String, String>> chapters = new ArrayList<>();
        String normalized = raw.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n");
        String curTitle = fallbackTitle;
        StringBuilder curBody = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.matches("^#{1,2}\\s+.+")) {
                if (curBody.toString().trim().length() > 0) {
                    chapters.add(mapStr("title", curTitle, "body", curBody.toString().trim()));
                    curBody.setLength(0);
                }
                curTitle = trimmed.replaceFirst("^#{1,2}\\s+", "").trim();
            } else {
                curBody.append(line).append('\n');
            }
        }
        if (curBody.toString().trim().length() > 0 || chapters.isEmpty()) {
            chapters.add(mapStr("title", curTitle, "body", curBody.toString().trim().isEmpty() ? normalized : curBody.toString().trim()));
        }
        return chapters;
    }

    static String stripHtmlToPlain(String html) {
        String s = html
            .replaceAll("(?is)<!--.*?-->", "")
            .replaceAll("(?is)<(script|style|head|noscript|svg)[^>]*>.*?</\\1>", "")
            .replaceAll("(?i)</?(p|div|br|h[1-6]|li|tr|blockquote|section)[^>]*>", "\n\n")
            .replaceAll("<[^>]+>", " ");
        return decodeBasicEntities(s).replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").trim();
    }

    static String stripRtfToPlain(String rtf) {
        String s = rtf
            .replaceAll("(?s)\\{\\\\\\*\\\\[^}]+\\}", "")
            .replaceAll("\\\\par\\b|\\\\line\\b", "\n\n")
            .replaceAll("\\\\tab\\b", " ")
            .replaceAll("\\\\'[0-9a-fA-F]{2}", "")
            .replaceAll("\\\\[a-zA-Z]+-?\\d* ?", "")
            .replace("{", "").replace("}", "");
        return s.replaceAll("\\n{3,}", "\n\n").trim();
    }

    static String extractDocxPlainText(byte[] docxBytes) {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(docxBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if ("word/document.xml".equalsIgnoreCase(entry.getName())) {
                    byte[] xmlBytes = readBoundedStream(zis, 12 * 1024 * 1024);
                    String xml = new String(xmlBytes, StandardCharsets.UTF_8);
                    String plain = xml
                        .replaceAll("(?i)</w:p>", "\n\n")
                        .replaceAll("(?i)<w:br[^>]*/>", "\n")
                        .replaceAll("<[^>]+>", "");
                    return decodeBasicEntities(plain).replaceAll("\\n{3,}", "\n\n").trim();
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    static String decodeBasicEntities(String s) {
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ");
    }

    static List<Map<String, String>> parseFb2ToChapters(String xml, String fallbackTitle) {
        List<Map<String, String>> chapters = new ArrayList<>();
        Matcher secM = Pattern.compile("(?is)<section[^>]*>(.*?)</section>").matcher(xml);
        int idx = 1;
        while (secM.find()) {
            String sec = secM.group(1);
            Matcher tM = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(sec);
            String cTitle = tM.find() ? decodeBasicEntities(tM.group(1).replaceAll("<[^>]+>", " ")).replaceAll("\\s+", " ").trim() : ("Chapter " + idx);
            if (cTitle.isEmpty()) cTitle = "Chapter " + idx;
            String body = stripHtmlToPlain(sec.replaceFirst("(?is)<title[^>]*>.*?</title>", ""));
            if (!body.isEmpty()) {
                chapters.add(mapStr("title", cTitle, "body", body));
                idx++;
            }
        }
        if (chapters.isEmpty()) {
            chapters.add(mapStr("title", fallbackTitle, "body", stripHtmlToPlain(xml)));
        }
        return chapters;
    }

    static byte[] convertOfflineDocumentToEpub(String uuid, String ext, String title, String author, String desc, byte[] rawBytes) throws IOException {
        List<Map<String, String>> chapters;
        if ("docx".equals(ext)) {
            String text = extractDocxPlainText(rawBytes);
            if (text.isEmpty()) text = title;
            chapters = splitMarkdownOrTextChapters(text, title);
        } else {
            String rawText = new String(rawBytes, StandardCharsets.UTF_8);
            if ("fb2".equals(ext)) chapters = parseFb2ToChapters(rawText, title);
            else if ("html".equals(ext) || "htm".equals(ext)) chapters = Collections.singletonList(mapStr("title", title, "body", stripHtmlToPlain(rawText)));
            else if ("rtf".equals(ext)) chapters = Collections.singletonList(mapStr("title", title, "body", stripRtfToPlain(rawText)));
            else chapters = splitMarkdownOrTextChapters(rawText, title);
        }
        return buildSimpleEpubBytes(uuid, title, author, desc, chapters);
    }

    static String generatePairCode() {
        final String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder(4);
        for (int i = 0; i < 4; i++) sb.append(chars.charAt(SECURE_RANDOM.nextInt(chars.length())));
        return sb.toString();
    }

    static String publicBaseUrl(HttpExchange ex) {
        String host = ex.getRequestHeaders().getFirst("X-Forwarded-Host");
        if (host == null || host.isBlank()) host = ex.getRequestHeaders().getFirst("Host");
        if (host == null || host.isBlank()) host = "127.0.0.1:18766";
        host = host.split(",")[0].trim();
        String proto = ex.getRequestHeaders().getFirst("X-Forwarded-Proto");
        if (proto != null && !proto.isBlank()) {
            proto = proto.split(",")[0].trim().toLowerCase(Locale.ROOT);
        } else {
            String lower = host.toLowerCase(Locale.ROOT);
            boolean local = lower.startsWith("127.0.0.1") || lower.startsWith("localhost")
                || lower.startsWith("10.") || lower.startsWith("192.168.") || lower.startsWith("[::1]");
            proto = local ? "http" : "https";
        }
        return proto + "://" + host;
    }

    static String safeSlugFilename(String title, String ext) {
        String base = (title == null ? "book" : title).replaceAll("[^a-zA-Z0-9._-]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "book";
        if (base.length() > 64) base = base.substring(0, 64);
        String cleanExt = (ext == null || ext.isBlank()) ? "epub" : ext.toLowerCase(Locale.ROOT);
        return base + "." + cleanExt;
    }

    static String mimeForBookFormat(String fmt, String filename) {
        String lower = (filename != null ? filename : "").toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf") || "pdf".equalsIgnoreCase(fmt)) return "application/pdf";
        if (lower.endsWith(".cbz") || "cbz".equalsIgnoreCase(fmt)) return "application/vnd.comicbook+zip";
        if (lower.endsWith(".cbr") || "cbr".equalsIgnoreCase(fmt)) return "application/vnd.comicbook-rar";
        if (lower.endsWith(".mobi") || "mobi".equalsIgnoreCase(fmt)) return "application/x-mobipocket-ebook";
        if (lower.endsWith(".azw3") || "azw3".equalsIgnoreCase(fmt)) return "application/vnd.amazon.ebook";
        if (lower.endsWith(".txt") || "txt".equalsIgnoreCase(fmt)) return "text/plain; charset=utf-8";
        return "application/epub+zip";
    }

    static byte[] readBoundedStream(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buf = new byte[16384];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > maxBytes) throw new IllegalStateException("PAYLOAD_TOO_LARGE");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static byte[] fetchRemoteBinarySafe(String rawUrl, int maxBytes) throws IOException {
        if (rawUrl == null || rawUrl.isBlank()) return null;
        String current = rawUrl.trim();
        for (int hop = 0; hop < 6; hop++) {
            URI u;
            try { u = new URI(current); } catch (Exception e) { return null; }
            String sch = u.getScheme();
            if (sch == null || (!sch.equalsIgnoreCase("https") && !sch.equalsIgnoreCase("http"))) return null;
            if (!isSafePublicHost(u.getHost())) return null;
            HttpURLConnection conn = (HttpURLConnection) u.toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(25000);
            conn.setRequestProperty("User-Agent", "InkframeEreaderSync/1.0 (+https://inkframe.dev)");
            conn.setRequestProperty("Accept", "*/*");
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isBlank()) return null;
                    current = u.resolve(loc.trim()).toString();
                    continue;
                }
                if (code < 200 || code >= 300) return null;
                try (InputStream in = conn.getInputStream()) {
                    return readBoundedStream(in, maxBytes);
                }
            } finally {
                conn.disconnect();
            }
        }
        return null;
    }

    static byte[] resolveEreaderBookBytes(Map<String, Object> book) throws IOException {
        File f = resolveEreaderBookFile(book);
        if (f == null || !f.isFile()) return null;
        return java.nio.file.Files.readAllBytes(f.toPath());
    }

    static byte[] buildSimpleEpubBytes(String uuid, String title, String author, String description, List<Map<String, String>> chapters) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            byte[] mimeBytes = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            ZipEntry mimeEntry = new ZipEntry("mimetype");
            mimeEntry.setMethod(ZipEntry.STORED);
            mimeEntry.setSize(mimeBytes.length);
            mimeEntry.setCompressedSize(mimeBytes.length);
            CRC32 crc = new CRC32();
            crc.update(mimeBytes);
            mimeEntry.setCrc(crc.getValue());
            zos.putNextEntry(mimeEntry);
            zos.write(mimeBytes);
            zos.closeEntry();

            writeZipText(zos, "META-INF/container.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n"
                + "  <rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles>\n"
                + "</container>\n");

            StringBuilder manifest = new StringBuilder();
            StringBuilder spine = new StringBuilder();
            StringBuilder navItems = new StringBuilder();
            StringBuilder ncxPoints = new StringBuilder();
            int idx = 1;
            for (Map<String, String> ch : chapters) {
                String chFile = "chapter" + idx + ".xhtml";
                String chTitle = ch.getOrDefault("title", "Chapter " + idx);
                String chBody = ch.getOrDefault("body", "");
                manifest.append("    <item id=\"ch").append(idx).append("\" href=\"").append(chFile).append("\" media-type=\"application/xhtml+xml\"/>\n");
                spine.append("    <itemref idref=\"ch").append(idx).append("\"/>\n");
                navItems.append("      <li><a href=\"").append(chFile).append("\">").append(escXml(chTitle)).append("</a></li>\n");
                ncxPoints.append("    <navPoint id=\"np").append(idx).append("\" playOrder=\"").append(idx).append("\"><navLabel><text>")
                    .append(escXml(chTitle)).append("</text></navLabel><content src=\"").append(chFile).append("\"/></navPoint>\n");
                StringBuilder paras = new StringBuilder();
                for (String para : chBody.split("\\n+")) {
                    String p = para.trim();
                    if (!p.isEmpty()) paras.append("  <p>").append(escXml(p)).append("</p>\n");
                }
                writeZipText(zos, "OEBPS/" + chFile,
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<!DOCTYPE html>\n"
                    + "<html xmlns=\"http://www.w3.org/1999/xhtml\" lang=\"en\"><head><title>" + escXml(chTitle) + "</title>"
                    + "<style>body{font-family:serif;line-height:1.65;margin:1.2em}h1{font-size:1.35em;margin-bottom:0.8em}p{margin:0.75em 0}</style></head>\n"
                    + "<body><h1>" + escXml(chTitle) + "</h1>\n" + paras + "</body></html>\n");
                idx++;
            }

            writeZipText(zos, "OEBPS/nav.xhtml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"en\">\n"
                + "<head><title>Contents</title></head><body><nav epub:type=\"toc\"><h1>" + escXml(title) + "</h1><ol>\n"
                + navItems + "</ol></nav></body></html>\n");

            writeZipText(zos, "OEBPS/toc.ncx",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n"
                + "  <head><meta name=\"dtb:uid\" content=\"urn:uuid:" + escXml(uuid) + "\"/></head>\n"
                + "  <docTitle><text>" + escXml(title) + "</text></docTitle>\n"
                + "  <navMap>\n" + ncxPoints + "  </navMap>\n</ncx>\n");

            writeZipText(zos, "OEBPS/content.opf",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\">\n"
                + "  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n"
                + "    <dc:identifier id=\"bookid\">urn:uuid:" + escXml(uuid) + "</dc:identifier>\n"
                + "    <dc:title>" + escXml(title) + "</dc:title>\n"
                + "    <dc:creator>" + escXml(author) + "</dc:creator>\n"
                + "    <dc:language>en</dc:language>\n"
                + "    <dc:description>" + escXml(description != null ? description : "") + "</dc:description>\n"
                + "    <meta property=\"dcterms:modified\">" + nowIso() + "</meta>\n"
                + "  </metadata>\n"
                + "  <manifest>\n"
                + "    <item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n"
                + "    <item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n"
                + manifest
                + "  </manifest>\n"
                + "  <spine toc=\"ncx\">\n" + spine + "  </spine>\n</package>\n");
        }
        return baos.toByteArray();
    }

    static void writeZipText(ZipOutputStream zos, String path, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(path));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    static String escXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    static String escHtml(String s) {
        return escXml(s);
    }

    static boolean isEmailRelayConfigured() {
        return !envOrEmpty("INKFRAME_RESEND_API_KEY").isEmpty();
    }

    static boolean dispatchBookEmailAsync(Map<String, Object> book, String recipientEmail) {
        String apiKey = envOrEmpty("INKFRAME_RESEND_API_KEY");
        if (apiKey.isEmpty() || recipientEmail == null || !recipientEmail.contains("@")) return false;
        String from = String.valueOf(EREADER_CONFIG.getOrDefault("senderEmail", "delivery@inkframe.app"));
        Thread t = new Thread(() -> {
            try {
                byte[] bytes = resolveEreaderBookBytes(book);
                if (bytes == null || bytes.length == 0 || bytes.length > 24 * 1024 * 1024) {
                    book.put("emailStatus", "too_large");
                    return;
                }
                String title = String.valueOf(book.get("title"));
                String fmt = String.valueOf(book.getOrDefault("format", "epub"));
                String filename = safeSlugFilename(title, fmt);
                String b64 = Base64.getEncoder().encodeToString(bytes);
                String payload = "{"
                    + "\"from\":" + toJson("Inkframe eReader Delivery <" + from + ">") + ","
                    + "\"to\":[" + toJson(recipientEmail.trim()) + "],"
                    + "\"subject\":" + toJson(title) + ","
                    + "\"text\":" + toJson("Delivered wirelessly from Inkframe: " + title) + ","
                    + "\"attachments\":[{\"filename\":" + toJson(filename) + ",\"content\":" + toJson(b64) + "}]"
                    + "}";
                HttpURLConnection conn = (HttpURLConnection) new URL("https://api.resend.com/emails").openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(25000);
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                conn.disconnect();
                book.put("emailStatus", (code >= 200 && code < 300) ? ("sent:" + recipientEmail.trim()) : ("error:" + code));
                if (code >= 200 && code < 300) EREADER_DELIVERIES.incrementAndGet();
            } catch (Exception e) {
                book.put("emailStatus", "error");
            }
        }, "InkframeEmailRelay");
        t.setDaemon(true);
        t.start();
        return true;
    }

    static void triggerAutoEmailDeliveryIfEnabled(Map<String, Object> book) {
        if (!Boolean.TRUE.equals(EREADER_CONFIG.get("autoSendOnDownload"))) return;
        if (!isEmailRelayConfigured()) return;
        String kindle = String.valueOf(EREADER_CONFIG.getOrDefault("kindleEmail", "")).trim();
        String pb = String.valueOf(EREADER_CONFIG.getOrDefault("pocketbookEmail", "")).trim();
        if (!kindle.isEmpty() && kindle.contains("@")) dispatchBookEmailAsync(book, kindle);
        if (!pb.isEmpty() && pb.contains("@")) dispatchBookEmailAsync(book, pb);
    }

    static boolean isKoboSyncCompatible(Map<String, Object> book) {
        String fmt = String.valueOf(book.getOrDefault("format", "epub")).toLowerCase(Locale.ROOT);
        if ("epub".equals(fmt)) return true;
        String uuid = String.valueOf(book.get("uuid"));
        File ke = ereaderKoboEpubFile(uuid);
        return ke.isFile() && ke.length() > 30;
    }

    static Map<String, Object> buildKoboMetadata(Map<String, Object> book, String baseUrl, String token) {
        String uuid = String.valueOf(book.get("uuid"));
        String title = String.valueOf(book.get("title"));
        String author = String.valueOf(book.get("author"));
        String fmt = String.valueOf(book.getOrDefault("format", "epub"));
        File koboComp = ereaderKoboEpubFile(uuid);
        boolean useKoboCompanion = !"epub".equalsIgnoreCase(fmt) && koboComp.isFile() && koboComp.length() > 30;
        long size = useKoboCompanion ? koboComp.length() : ((Number) book.getOrDefault("sizeBytes", 0L)).longValue();
        String createdAt = String.valueOf(book.getOrDefault("createdAt", nowIso()));
        String dlFile = safeSlugFilename(title, useKoboCompanion ? "epub" : fmt);
        String dlUrl = baseUrl + "/kobo/" + token + "/download/" + uuid + "/"
            + URLEncoder.encode(dlFile, StandardCharsets.UTF_8).replace("+", "%20")
            + (useKoboCompanion ? "?variant=kobo" : "");
        Map<String, Object> dlEntry = new LinkedHashMap<>();
        dlEntry.put("DrmType", "None");
        dlEntry.put("Format", "EPUB3");
        dlEntry.put("Platform", "Generic");
        dlEntry.put("Size", size > 0 ? size : 250000L);
        dlEntry.put("Url", dlUrl);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("Categories", Collections.singletonList("00000000-0000-0000-0000-000000000001"));
        meta.put("ContributorRoles", Collections.singletonList(map("Name", author)));
        meta.put("Contributors", Collections.singletonList(author));
        meta.put("CoverImageId", uuid);
        meta.put("CrossRevisionId", uuid);
        meta.put("CurrentDisplayPrice", map("CurrencyCode", "USD", "TotalAmount", 0));
        meta.put("CurrentLoveDisplayPrice", map("TotalAmount", 0));
        meta.put("Description", String.valueOf(book.getOrDefault("description", "")));
        meta.put("DownloadUrls", Collections.singletonList(dlEntry));
        meta.put("EntitlementId", uuid);
        meta.put("ExternalIds", Collections.emptyList());
        meta.put("Genre", "00000000-0000-0000-0000-000000000001");
        meta.put("IsEligibleForKoboLove", false);
        meta.put("IsInternetArchive", false);
        meta.put("IsPreOrder", false);
        meta.put("IsSocialEnabled", true);
        meta.put("Language", "en");
        meta.put("PhoneticPronunciations", Collections.emptyMap());
        meta.put("PublicationDate", createdAt);
        meta.put("Publisher", map("Imprint", "Inkframe", "Name", "Inkframe Library"));
        meta.put("RevisionId", uuid);
        meta.put("Title", title);
        meta.put("WorkId", uuid);
        return meta;
    }

    static Map<String, Object> buildKoboReadingState(Map<String, Object> book) {
        String uuid = String.valueOf(book.get("uuid"));
        String createdAt = String.valueOf(book.getOrDefault("createdAt", nowIso()));
        Map<String, Object> syncRec = SYNC_PROGRESS.get(uuid);
        int pctInt = syncRec != null ? (int) Math.round(((Number) syncRec.get("percentage")).doubleValue() * 100) : 0;
        String locVal = syncRec != null ? String.valueOf(syncRec.getOrDefault("progress", "")) : "";
        String status = pctInt >= 99 ? "Finished" : (pctInt > 0 ? "Reading" : "ReadyToRead");
        Map<String, Object> bookmark = new LinkedHashMap<>();
        bookmark.put("LastModified", createdAt);
        if (pctInt > 0) bookmark.put("ProgressPercent", pctInt);
        if (!locVal.isEmpty()) bookmark.put("Location", map("Source", "OEBPS/chapter1.xhtml", "Type", "KoboSpan", "Value", locVal));
        return map(
            "EntitlementId", uuid,
            "Created", createdAt,
            "LastModified", createdAt,
            "PriorityTimestamp", createdAt,
            "StatusInfo", map("LastModified", createdAt, "Status", status, "TimesStartedReading", pctInt > 0 ? 1 : 0),
            "CurrentBookmark", bookmark,
            "Statistics", map("LastModified", createdAt)
        );
    }

    static Map<String, Object> buildKoboEntitlement(Map<String, Object> book) {
        String uuid = String.valueOf(book.get("uuid"));
        String createdAt = String.valueOf(book.getOrDefault("createdAt", nowIso()));
        String updatedAt = String.valueOf(book.getOrDefault("updatedAt", createdAt));
        boolean removed = Boolean.TRUE.equals(book.get("removed"));
        Map<String, Object> ent = new LinkedHashMap<>();
        ent.put("Accessibility", "Full");
        ent.put("ActivePeriod", map("From", createdAt));
        ent.put("Created", createdAt);
        ent.put("CrossRevisionId", uuid);
        ent.put("Id", uuid);
        ent.put("IsHiddenFromArchive", false);
        ent.put("IsLocked", false);
        ent.put("IsRemoved", removed);
        ent.put("LastModified", updatedAt);
        ent.put("OriginCategory", "Imported");
        ent.put("RevisionId", uuid);
        ent.put("Status", removed ? "Removed" : "Active");
        return ent;
    }

    static long parseKoboSyncTokenRev(HttpExchange ex) {
        String raw = ex.getRequestHeaders().getFirst("x-kobo-synctoken");
        if (raw == null || raw.isBlank()) return 0L;
        try {
            String decoded = new String(Base64.getDecoder().decode(raw.trim()), StandardCharsets.UTF_8);
            Matcher bm = Pattern.compile("\"boot\"\\s*:\\s*\"([^\"]+)\"").matcher(decoded);
            if (!bm.find() || !SERVER_BOOT_ID.equals(bm.group(1))) return 0L;
            Matcher m = Pattern.compile("\"rev\"\\s*:\\s*(\\d+)").matcher(decoded);
            if (m.find()) {
                long r = Long.parseLong(m.group(1));
                return r <= EREADER_SYNC_REV.get() ? r : 0L;
            }
        } catch (Exception ignored) {}
        return 0L;
    }

    static String encodeKoboSyncToken(long rev) {
        String now = nowIso();
        String payload = "{\"version\":\"1-1-0\",\"data\":{"
            + "\"books_last_modified\":\"" + now + "\","
            + "\"books_last_created\":\"" + now + "\","
            + "\"archive_last_modified\":\"" + now + "\","
            + "\"reading_state_last_modified\":\"" + now + "\","
            + "\"tags_last_modified\":\"" + now + "\","
            + "\"raw_kobo_store_token\":\"\","
            + "\"boot\":\"" + SERVER_BOOT_ID + "\","
            + "\"rev\":" + rev + "}}";
        return Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    static void sendBookBinary(HttpExchange ex, String uuid, String requestedFilename, boolean headOnly) throws IOException {
        sendBookBinary(ex, uuid, requestedFilename, headOnly, false);
    }

    static File ereaderKepubCacheFile(String uuid) {
        String safe = uuid.replaceAll("[^a-zA-Z0-9_-]", "");
        return new File(EREADER_STORAGE_DIR, safe + ".kepub.epub");
    }

    /**
     * Pure-Java Kobo KEPUB converter (inspired by pgaskin/kepubify):
     * Wraps EPUB body content in #book-columns/#book-inner and sentences in
     * span.koboSpan elements so Kobo eReaders unlock native chapter stats,
     * reading-time estimates, and fast page turns.
     */
    static File ensureKepubFile(String uuid, File sourceEpub) {
        if (sourceEpub == null || !sourceEpub.isFile() || sourceEpub.length() < 30) return sourceEpub;
        try {
            if (!EREADER_STORAGE_DIR.isDirectory()) EREADER_STORAGE_DIR.mkdirs();
            File cached = ereaderKepubCacheFile(uuid);
            if (cached.isFile() && cached.length() > 30 && cached.lastModified() >= sourceEpub.lastModified()) {
                return cached;
            }
            File tmp = new File(EREADER_STORAGE_DIR, uuid.replaceAll("[^a-zA-Z0-9_-]", "") + ".kepub.tmp");
            byte[] mimeBytes = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            CRC32 mimeCrc = new CRC32();
            mimeCrc.update(mimeBytes);

            try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new BufferedInputStream(new FileInputStream(sourceEpub)));
                 java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
                // EPUB spec requires uncompressed mimetype as first entry
                ZipEntry mimeEntry = new ZipEntry("mimetype");
                mimeEntry.setMethod(ZipEntry.STORED);
                mimeEntry.setSize(mimeBytes.length);
                mimeEntry.setCompressedSize(mimeBytes.length);
                mimeEntry.setCrc(mimeCrc.getValue());
                zos.putNextEntry(mimeEntry);
                zos.write(mimeBytes);
                zos.closeEntry();

                ZipEntry inEntry;
                byte[] buf = new byte[16384];
                while ((inEntry = zis.getNextEntry()) != null) {
                    String name = inEntry.getName();
                    if ("mimetype".equals(name)) {
                        zis.closeEntry();
                        continue;
                    }
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    int n;
                    while ((n = zis.read(buf)) >= 0) baos.write(buf, 0, n);
                    zis.closeEntry();
                    byte[] data = baos.toByteArray();

                    String low = name.toLowerCase(Locale.ROOT);
                    boolean isContentDoc = (low.endsWith(".xhtml") || low.endsWith(".html") || low.endsWith(".htm"))
                        && !low.endsWith("nav.xhtml") && !low.endsWith("toc.xhtml");
                    if (isContentDoc) {
                        String xhtml = new String(data, StandardCharsets.UTF_8);
                        if (!xhtml.contains("koboSpan") && !xhtml.contains("book-columns")) {
                            data = transformXhtmlToKepub(xhtml).getBytes(StandardCharsets.UTF_8);
                        }
                    }

                    ZipEntry outEntry = new ZipEntry(name);
                    zos.putNextEntry(outEntry);
                    zos.write(data);
                    zos.closeEntry();
                }
            }
            if (tmp.isFile() && tmp.length() > 30) {
                if (cached.exists()) cached.delete();
                if (!tmp.renameTo(cached)) {
                    java.nio.file.Files.copy(tmp.toPath(), cached.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    tmp.delete();
                }
                return cached;
            }
            tmp.delete();
        } catch (Exception ignored) { /* fall back gracefully to original EPUB */ }
        return sourceEpub;
    }

    static String transformXhtmlToKepub(String xhtml) {
        Matcher bodyOpen = Pattern.compile("(?is)<body\\b[^>]*>").matcher(xhtml);
        if (!bodyOpen.find()) return xhtml;
        int bodyStart = bodyOpen.end();
        int bodyClose = xhtml.toLowerCase(Locale.ROOT).lastIndexOf("</body>");
        if (bodyClose < bodyStart) return xhtml;

        String headPart = xhtml.substring(0, bodyStart);
        String bodyInner = xhtml.substring(bodyStart, bodyClose);
        String tailPart = xhtml.substring(bodyClose);

        StringBuilder out = new StringBuilder(bodyInner.length() + 512);
        out.append("<div id=\"book-columns\"><div id=\"book-inner\">");

        int len = bodyInner.length();
        int i = 0;
        int paraIdx = 0;
        int spanIdx = 0;
        int skipDepth = 0;
        boolean inTextBlock = false;

        while (i < len) {
            char ch = bodyInner.charAt(i);
            if (ch == '<') {
                int end = bodyInner.indexOf('>', i + 1);
                if (end < 0) {
                    out.append(bodyInner.substring(i));
                    break;
                }
                String tag = bodyInner.substring(i, end + 1);
                String innerTag = tag.substring(1, tag.length() - 1).trim();
                boolean isClosing = innerTag.startsWith("/");
                boolean isSelfClosing = innerTag.endsWith("/") || innerTag.startsWith("!") || innerTag.startsWith("?");
                String rawName = isClosing ? innerTag.substring(1).trim() : innerTag;
                int sp = 0;
                while (sp < rawName.length() && Character.isLetterOrDigit(rawName.charAt(sp))) sp++;
                String tagName = rawName.substring(0, sp).toLowerCase(Locale.ROOT);

                if (tagName.equals("script") || tagName.equals("style") || tagName.equals("pre") || tagName.equals("code") || tagName.equals("svg")) {
                    if (!isSelfClosing) {
                        if (isClosing && skipDepth > 0) skipDepth--;
                        else if (!isClosing) skipDepth++;
                    }
                } else if (tagName.equals("p") || tagName.equals("li") || tagName.equals("blockquote")
                    || tagName.equals("h1") || tagName.equals("h2") || tagName.equals("h3")
                    || tagName.equals("h4") || tagName.equals("h5") || tagName.equals("h6")) {
                    if (!isClosing && !isSelfClosing) {
                        paraIdx++;
                        spanIdx = 0;
                        inTextBlock = true;
                    } else if (isClosing) {
                        inTextBlock = false;
                    }
                }
                out.append(tag);
                i = end + 1;
            } else {
                int nextTag = bodyInner.indexOf('<', i);
                if (nextTag < 0) nextTag = len;
                String text = bodyInner.substring(i, nextTag);
                if (skipDepth == 0 && inTextBlock && !text.trim().isEmpty()) {
                    // Split into sentence chunks while preserving original trailing whitespace & entities
                    int start = 0;
                    int tLen = text.length();
                    for (int k = 0; k < tLen; k++) {
                        char c = text.charAt(k);
                        boolean isBoundary = (c == '.' || c == '!' || c == '?')
                            && (k + 1 >= tLen || Character.isWhitespace(text.charAt(k + 1)));
                        if (isBoundary) {
                            int endChunk = k + 1;
                            while (endChunk < tLen && Character.isWhitespace(text.charAt(endChunk))) endChunk++;
                            String seg = text.substring(start, endChunk);
                            if (!seg.trim().isEmpty()) {
                                spanIdx++;
                                out.append("<span class=\"koboSpan\" id=\"kobo.").append(paraIdx).append('.').append(spanIdx).append("\">")
                                   .append(seg).append("</span>");
                            } else {
                                out.append(seg);
                            }
                            start = endChunk;
                            k = endChunk - 1;
                        }
                    }
                    if (start < tLen) {
                        String rem = text.substring(start);
                        if (!rem.trim().isEmpty()) {
                            spanIdx++;
                            out.append("<span class=\"koboSpan\" id=\"kobo.").append(paraIdx).append('.').append(spanIdx).append("\">")
                               .append(rem).append("</span>");
                        } else {
                            out.append(rem);
                        }
                    }
                } else {
                    out.append(text);
                }
                i = nextTag;
            }
        }
        out.append("</div></div>");
        return headPart + out + tailPart;
    }

    static void sendBookBinary(HttpExchange ex, String uuid, String requestedFilename, boolean headOnly, boolean preferKoboEpub) throws IOException {
        Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(uuid);
        if (book == null || Boolean.TRUE.equals(book.get("removed"))) {
            sendJsonRaw(ex, 404, map("error", "book-not-found"), false);
            return;
        }
        String fmt = String.valueOf(book.getOrDefault("format", "epub"));
        boolean wantsKepub = preferKoboEpub || (requestedFilename != null && requestedFilename.toLowerCase(Locale.ROOT).endsWith(".kepub.epub"));
        boolean wantsKoboComp = wantsKepub || (requestedFilename != null && requestedFilename.toLowerCase(Locale.ROOT).endsWith(".epub") && !"epub".equalsIgnoreCase(fmt));
        File koboComp = ereaderKoboEpubFile(uuid);
        boolean servingKoboComp = wantsKoboComp && koboComp.isFile() && koboComp.length() > 30;
        File bookFile = servingKoboComp ? koboComp : resolveEreaderBookFile(book);
        if (bookFile == null || !bookFile.isFile() || bookFile.length() == 0) {
            sendJsonRaw(ex, 502, map("error", "book-download-unavailable"), false);
            return;
        }
        String effectiveFmt = servingKoboComp ? "epub" : fmt;
        boolean servedKepub = false;
        if (wantsKepub && "epub".equalsIgnoreCase(effectiveFmt)) {
            File kepubFile = ensureKepubFile(uuid, bookFile);
            if (kepubFile != null && kepubFile != bookFile && kepubFile.isFile() && kepubFile.length() > 30) {
                bookFile = kepubFile;
                servedKepub = true;
            }
        }
        long fileLen = bookFile.length();
        String title = String.valueOf(book.getOrDefault("title", "book"));
        String fname = (requestedFilename != null && !requestedFilename.isBlank())
            ? requestedFilename.replaceAll("[^a-zA-Z0-9._-]+", "_")
            : safeSlugFilename(title, effectiveFmt);
        String mime = mimeForBookFormat(effectiveFmt, fname);
        ex.getResponseHeaders().set("Content-Type", mime);
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + fname + "\"");
        ex.getResponseHeaders().set("Accept-Ranges", "bytes");
        ex.getResponseHeaders().set("Cache-Control", "private, max-age=3600");
        if (servedKepub) ex.getResponseHeaders().set("X-Inkframe-Format", "kepub");
        if (!headOnly) EREADER_DELIVERIES.incrementAndGet();
        if (headOnly) {
            ex.getResponseHeaders().set("Content-Length", String.valueOf(fileLen));
            ex.sendResponseHeaders(200, -1);
            ex.close();
            return;
        }
        String rangeHeader = ex.getRequestHeaders().getFirst("Range");
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            try {
                String spec = rangeHeader.substring(6).split(",")[0].trim();
                String[] parts = spec.split("-", -1);
                long start = parts[0].isEmpty() ? 0L : Math.max(0L, Long.parseLong(parts[0]));
                long end = (parts.length > 1 && !parts[1].isEmpty()) ? Math.min(fileLen - 1, Long.parseLong(parts[1])) : (fileLen - 1);
                if (start <= end && start < fileLen) {
                    long len = end - start + 1;
                    ex.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + fileLen);
                    ex.sendResponseHeaders(206, len);
                    try (RandomAccessFile raf = new RandomAccessFile(bookFile, "r"); OutputStream os = ex.getResponseBody()) {
                        raf.seek(start);
                        byte[] buf = new byte[16384];
                        long rem = len;
                        while (rem > 0) {
                            int n = raf.read(buf, 0, (int) Math.min(buf.length, rem));
                            if (n < 0) break;
                            os.write(buf, 0, n);
                            rem -= n;
                        }
                    }
                    return;
                }
            } catch (Exception ignored) { /* fall back to full 200 */ }
        }
        ex.sendResponseHeaders(200, fileLen);
        try (InputStream is = new BufferedInputStream(new FileInputStream(bookFile)); OutputStream os = ex.getResponseBody()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) >= 0) os.write(buf, 0, n);
        }
    }

    static void sendBookCover(HttpExchange ex, String uuid) throws IOException {
        Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(uuid);
        if (book != null) {
            byte[] cached = EREADER_COVERS.get(uuid);
            if (cached != null && cached.length > 0) {
                ex.getResponseHeaders().set("Content-Type", "image/jpeg");
                ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
                ex.sendResponseHeaders(200, cached.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(cached); }
                return;
            }
            String cUrl = String.valueOf(book.getOrDefault("coverUrl", ""));
            if (!cUrl.isEmpty()) {
                byte[] fetched = fetchRemoteBinarySafe(cUrl, 2 * 1024 * 1024);
                if (fetched != null && fetched.length > 100) {
                    if (EREADER_COVERS.size() > 64) EREADER_COVERS.clear();
                    EREADER_COVERS.put(uuid, fetched);
                    ex.getResponseHeaders().set("Content-Type", "image/jpeg");
                    ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
                    ex.sendResponseHeaders(200, fetched.length);
                    try (OutputStream os = ex.getResponseBody()) { os.write(fetched); }
                    return;
                }
            }
        }
        int artId = Math.abs(uuid.hashCode() % 12) + 1;
        CachedPayload png = getOrRenderArtwork(artId);
        ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
        sendCachedPayload(ex, png, false);
    }

    static void handleOpdsFeed(HttpExchange ex, Map<String, String> q) throws IOException {
        String base = publicBaseUrl(ex);
        String query = q.getOrDefault("q", "").trim().toLowerCase(Locale.ROOT);
        String updated = nowIso();
        StringBuilder xml = new StringBuilder(4096);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<feed xmlns=\"http://www.w3.org/2005/Atom\" xmlns:dc=\"http://purl.org/dc/terms/\" xmlns:opds=\"http://opds-spec.org/2010/catalog\">\n");
        xml.append("  <id>urn:inkframe:opds:library</id>\n");
        xml.append("  <title>Inkframe eReader Library</title>\n");
        xml.append("  <subtitle>Wireless DRM-free books synced across Kobo, KOReader, Boox, PocketBook &amp; all OPDS eReaders</subtitle>\n");
        xml.append("  <updated>").append(updated).append("</updated>\n");
        xml.append("  <author><name>Inkframe</name></author>\n");
        xml.append("  <link rel=\"self\" href=\"").append(escXml(base + "/opds")).append("\" type=\"application/atom+xml;profile=opds-catalog;kind=acquisition\"/>\n");
        xml.append("  <link rel=\"start\" href=\"").append(escXml(base + "/opds")).append("\" type=\"application/atom+xml;profile=opds-catalog;kind=acquisition\"/>\n");
        for (Map<String, Object> b : EREADER_BOOKS) {
            if (Boolean.TRUE.equals(b.get("removed"))) continue;
            String title = String.valueOf(b.get("title"));
            String author = String.valueOf(b.get("author"));
            if (!query.isEmpty() && !title.toLowerCase(Locale.ROOT).contains(query) && !author.toLowerCase(Locale.ROOT).contains(query)) continue;
            String uuid = String.valueOf(b.get("uuid"));
            String fmt = String.valueOf(b.getOrDefault("format", "epub"));
            String fname = safeSlugFilename(title, fmt);
            String dlUrl = base + "/inkframe/ereader/download/" + uuid + "/" + URLEncoder.encode(fname, StandardCharsets.UTF_8).replace("+", "%20");
            String covUrl = base + "/inkframe/ereader/cover/" + uuid;
            String mime = mimeForBookFormat(fmt, fname);
            xml.append("  <entry>\n");
            xml.append("    <id>urn:uuid:").append(escXml(uuid)).append("</id>\n");
            xml.append("    <title>").append(escXml(title)).append("</title>\n");
            xml.append("    <updated>").append(escXml(String.valueOf(b.getOrDefault("updatedAt", updated)))).append("</updated>\n");
            xml.append("    <author><name>").append(escXml(author)).append("</name></author>\n");
            xml.append("    <dc:language>en</dc:language>\n");
            xml.append("    <summary type=\"text\">").append(escXml(String.valueOf(b.getOrDefault("description", "")))).append("</summary>\n");
            xml.append("    <link rel=\"http://opds-spec.org/image\" href=\"").append(escXml(covUrl)).append("\" type=\"image/jpeg\"/>\n");
            xml.append("    <link rel=\"http://opds-spec.org/image/thumbnail\" href=\"").append(escXml(covUrl)).append("\" type=\"image/jpeg\"/>\n");
            xml.append("    <link rel=\"http://opds-spec.org/acquisition\" href=\"").append(escXml(dlUrl)).append("\" type=\"").append(escXml(mime)).append("\"/>\n");
            xml.append("  </entry>\n");
        }
        xml.append("</feed>\n");
        byte[] out = xml.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/atom+xml;profile=opds-catalog;kind=acquisition;charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "private, no-cache");
        ex.sendResponseHeaders(200, out.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(out); }
    }

    static void handleEreaderInboxHtml(HttpExchange ex, Map<String, String> q) throws IOException {
        String base = publicBaseUrl(ex);
        String expectedCode = String.valueOf(EREADER_CONFIG.getOrDefault("pairCode", "K7M4")).toUpperCase(Locale.ROOT);
        String enteredCode = q.getOrDefault("code", "").trim().toUpperCase(Locale.ROOT);
        boolean unlocked = enteredCode.isEmpty() || enteredCode.equals(expectedCode);
        boolean codeError = !enteredCode.isEmpty() && !enteredCode.equals(expectedCode);

        StringBuilder html = new StringBuilder(4096);
        html.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"/><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"/>");
        html.append("<title>Inkframe Wireless eReader Inbox</title>");
        html.append("<style>");
        html.append("body{font-family:Georgia,serif;background:#fff;color:#000;max-width:700px;margin:0 auto;padding:18px;line-height:1.45}");
        html.append("h1{font-size:24px;margin:0 0 6px;border-bottom:2px solid #000;padding-bottom:8px}");
        html.append(".sub{font-size:14px;color:#333;margin:0 0 16px}");
        html.append(".bar{border:2px solid #000;padding:12px;margin-bottom:18px}");
        html.append(".bar input{font-size:18px;padding:8px;width:120px;text-transform:uppercase;border:2px solid #000;margin-right:8px}");
        html.append(".btn{display:inline-block;padding:10px 14px;border:2px solid #000;background:#000;color:#fff;text-decoration:none;font-family:sans-serif;font-weight:700;font-size:14px;margin:6px 8px 0 0}");
        html.append(".btn2{background:#fff;color:#000}");
        html.append(".card{border:2px solid #000;padding:14px;margin-bottom:14px}");
        html.append(".t{font-size:19px;font-weight:700;margin:0 0 4px}.a{font-size:14px;margin:0 0 6px}.m{font-size:13px;color:#333;margin:0 0 8px}");
        html.append("</style></head><body>");
        html.append("<h1>Inkframe eReader Inbox</h1>");
        html.append("<p class=\"sub\">Tap any book below to download directly onto your Kobo Clara BW, Kindle, PocketBook, Boox, or any Wi-Fi eReader.</p>");
        html.append("<form class=\"bar\" method=\"get\" action=\"/ereader\">");
        html.append("<strong>Pairing Code (optional):</strong> ");
        html.append("<input name=\"code\" maxlength=\"6\" value=\"").append(escHtml(enteredCode)).append("\" placeholder=\"").append(escHtml(expectedCode)).append("\"/>");
        html.append("<button type=\"submit\" class=\"btn\">Refresh Shelf</button>");
        if (codeError) html.append("<div style=\"margin-top:8px;font-weight:700\">Code did not match. Check Reading Sync in your Inkframe app.</div>");
        html.append("</form>");
        if (unlocked) {
            int count = 0;
            for (Map<String, Object> b : EREADER_BOOKS) {
                if (Boolean.TRUE.equals(b.get("removed"))) continue;
                count++;
                String uuid = String.valueOf(b.get("uuid"));
                String title = String.valueOf(b.get("title"));
                String author = String.valueOf(b.get("author"));
                String fmt = String.valueOf(b.getOrDefault("format", "epub"));
                String fname = safeSlugFilename(title, fmt);
                String epubHref = base + "/inkframe/ereader/download/" + uuid + "/" + URLEncoder.encode(fname, StandardCharsets.UTF_8).replace("+", "%20");
                String kepubName = safeSlugFilename(title, "kepub.epub");
                String kepubHref = base + "/inkframe/ereader/download/" + uuid + "/" + URLEncoder.encode(kepubName, StandardCharsets.UTF_8).replace("+", "%20");
                html.append("<div class=\"card\">");
                html.append("<div class=\"t\">").append(escHtml(title)).append("</div>");
                html.append("<div class=\"a\">").append(escHtml(author)).append("</div>");
                html.append("<div class=\"m\">").append(escHtml(fmt.toUpperCase(Locale.ROOT))).append(" · DRM-Free · Ready for Wi-Fi Download</div>");
                html.append("<a class=\"btn\" href=\"").append(escHtml(epubHref)).append("\">Download ").append(escHtml(fmt.toUpperCase(Locale.ROOT))).append("</a>");
                if ("epub".equalsIgnoreCase(fmt) || (ereaderKoboEpubFile(uuid).isFile() && ereaderKoboEpubFile(uuid).length() > 30)) {
                    html.append("<a class=\"btn btn2\" href=\"").append(escHtml(kepubHref)).append("\">Kobo KEPUB (.kepub.epub)</a>");
                }
                html.append("</div>");
            }
            if (count == 0) {
                html.append("<div class=\"card\">No books in your eReader queue yet. Download or import any DRM-free book in Inkframe on your phone or browser, then tap Refresh Shelf!</div>");
            }
        }
        html.append("<p class=\"sub\">OPDS Catalog URL for KOReader / Boox / PocketBook: <code>").append(escHtml(base + "/opds")).append("</code></p>");
        html.append("</body></html>");
        sendHtml(ex, 200, html.toString());
    }

    static List<Map<String, Object>> activeEreaderBooksJson(String baseUrl) {
        List<Map<String, Object>> out = new ArrayList<>();
        String token = String.valueOf(EREADER_CONFIG.getOrDefault("koboToken", "inkframe-sync-token"));
        for (Map<String, Object> b : EREADER_BOOKS) {
            if (Boolean.TRUE.equals(b.get("removed"))) continue;
            String uuid = String.valueOf(b.get("uuid"));
            String title = String.valueOf(b.get("title"));
            String fmt = String.valueOf(b.getOrDefault("format", "epub"));
            String fname = safeSlugFilename(title, fmt);
            String encName = URLEncoder.encode(fname, StandardCharsets.UTF_8).replace("+", "%20");
            String kepubName = URLEncoder.encode(safeSlugFilename(title, "kepub.epub"), StandardCharsets.UTF_8).replace("+", "%20");
            Map<String, Object> copy = new LinkedHashMap<>();
            copy.put("uuid", uuid);
            copy.put("title", title);
            copy.put("author", b.get("author"));
            copy.put("format", fmt);
            copy.put("genre", b.get("genre"));
            copy.put("description", b.get("description"));
            copy.put("sizeBytes", b.get("sizeBytes"));
            copy.put("hasLocalBytes", b.get("hasLocalBytes"));
            copy.put("koboReady", isKoboSyncCompatible(b));
            copy.put("createdAt", b.get("createdAt"));
            copy.put("updatedRev", b.get("updatedRev"));
            copy.put("emailStatus", b.getOrDefault("emailStatus", "ready"));
            copy.put("coverUrl", baseUrl + "/inkframe/ereader/cover/" + uuid);
            copy.put("downloadUrl", baseUrl + "/inkframe/ereader/download/" + uuid + "/" + encName);
            copy.put("kepubDownloadUrl", baseUrl + "/inkframe/ereader/download/" + uuid + "/" + kepubName);
            copy.put("koboDownloadUrl", baseUrl + "/kobo/" + token + "/download/" + uuid + "/" + encName);
            out.add(copy);
        }
        return out;
    }

    static void putSync(String doc, String title, double pct, String progress, String device, String deviceId) {
        Map<String, Object> rec = new ConcurrentHashMap<>();
        rec.put("document", doc);
        rec.put("title", title != null && !title.isEmpty() ? title : doc);
        rec.put("percentage", Math.max(0.0, Math.min(1.0, pct)));
        rec.put("progress", progress != null ? progress : "");
        rec.put("device", device != null && !device.isEmpty() ? device : "Unknown Device");
        rec.put("device_id", deviceId != null ? deviceId : "device-0");
        rec.put("timestamp", System.currentTimeMillis() / 1000L);
        SYNC_PROGRESS.put(doc, rec);
    }

    static void addBuddyRead(long postId, String bookTitle, int totalChapters, int targetChapter, int participants, boolean joined, int myChapter, String milestoneNote) {
        Map<String, Object> br = new ConcurrentHashMap<>();
        br.put("bookTitle", bookTitle);
        br.put("totalChapters", totalChapters);
        br.put("targetChapter", targetChapter);
        br.put("participants", participants);
        br.put("joined", joined);
        br.put("myChapter", myChapter);
        br.put("milestoneNote", milestoneNote);
        List<Map<String, Object>> notes = new CopyOnWriteArrayList<>();
        notes.add(map("author", "Maya Lin", "handle", "maya_lin", "chapter", Math.max(1, targetChapter - 2),
            "text", "Opening worldbuilding immediately hooked me — zero wasted panels!"));
        notes.add(map("author", "Sora Takahashi", "handle", "sora_t", "chapter", targetChapter,
            "text", milestoneNote));
        notes.add(map("author", "Devon Brooks", "handle", "devon_b", "chapter", Math.min(totalChapters, targetChapter + 2),
            "text", "Wait until you reach the twist in Ch. " + Math.min(totalChapters, targetChapter + 2) + " — totally reframes the first arc!"));
        br.put("chapterNotes", notes);
        BUDDY_READS.put(postId, br);
    }

    static void seedEngagementLoops() {
        String[][] prompts = {
            {"What book, manga, essay, or podcast kept you hooked past midnight recently?", "Drop the title and what pulled you in — spoiler-free!", "2", "Sci-Fi & Fantasy Book Club"},
            {"Which soundtrack, album, or ambient soundscape puts you in instant deep-focus mode?", "Share your favorite reading or study companion audio.", "4", "Vinyl & Music Lounge"},
            {"What is one line, idea, or panel from this week that you saved to your notes?", "Short quotes and takeaways welcome!", "1", "Comics & Manga"},
            {"Audiobook narrator or essayist who instantly elevates anything they touch?", "Tell the club who to listen to or read next.", "3", "Audiobook Listeners"},
        };
        int daySlot = (int) (Math.abs(System.currentTimeMillis() / 86_400_000L) % prompts.length);
        String[] pick = prompts[daySlot];
        DAILY_PROMPT.put("id", "prompt-" + (System.currentTimeMillis() / 86_400_000L));
        DAILY_PROMPT.put("question", pick[0]);
        DAILY_PROMPT.put("hint", pick[1]);
        DAILY_PROMPT.put("clubId", Integer.parseInt(pick[2]));
        DAILY_PROMPT.put("club", pick[3]);
        DAILY_PROMPT.put("answersCount", 18);
        DAILY_PROMPT.put("answeredByMe", false);
        DAILY_PROMPT.put("xpReward", 40);

        addChallenge("ch-streak-sprint", "7-Day Reading Sprint", "Log 15+ minutes of reading, listening, or focus each day this week.", "sessions", 412, 600, 1, 7, 64, true, 150, "Sprint Flame");
        addChallenge("ch-daily-polymath", "Daily Reading Polymath", "Explore stories across Science, Ideas, Technology & World.", "stories", 184, 300, 1, 5, 43, true, 120, "Polymath");
        addChallenge("ch-buddy-weekender", "Buddy Read & Club Weekender", "Advance a Buddy Read or drop a recommendation in any club.", "check-ins", 96, 150, 0, 3, 29, false, 100, "Club Spark");

        LEADERBOARD.add(leaderRow(12L, "Sora Takahashi", "sora_t", "Lore Master", 7, 1420, 14, 11, false));
        LEADERBOARD.add(leaderRow(10L, "Maya Lin", "maya_lin", "Polymath Curator", 6, 1185, 11, 9, false));
        LEADERBOARD.add(leaderRow(14L, "Marcus Chen", "marcus_c", "Shelf Archivist", 5, 890, 8, 8, false));
        LEADERBOARD.add(leaderRow(11L, "Devon Brooks", "devon_b", "Chapter Keeper", 4, 640, 6, 6, false));
        LEADERBOARD.add(leaderRow(13L, "Elena Vance", "elena_v", "Ink Apprentice", 3, 410, 4, 5, false));
        LEADERBOARD.add(leaderRow(1L, "Likhith", "likhith", "Page Explorer", 2, 220, 2, 3, true));
    }

    static void seedSocialProfileAndDms() {
        MY_FOLLOWERS.addAll(Arrays.asList(10L, 11L, 12L, 14L));
        SAVED.add(35L);
        SAVED.add(28L);
        LIKED_POSTS.add(33L);
        LIKED_POSTS.add(27L);
        Map<String, Object> p33 = POSTS_BY_ID.get(33L);
        if (p33 != null) { p33.put("vote", 1); p33.put("liked", true); }
        Map<String, Object> p27 = POSTS_BY_ID.get(27L);
        if (p27 != null) { p27.put("vote", 1); p27.put("liked", true); }
        addPost(19L, 2, "Sci-Fi & Fantasy Book Club", 1L, "Likhith", "likhith", "Micro-Review",
            "Late-night reading setup: warm lamp + Focus Studio rain",
            "Finally switched my evening scrolling into 30 quiet minutes of reading before bed. Drop your favorite cozy sci-fi novellas!",
            14, false, null, null, null);

        List<Map<String, Object>> mayaThread = new CopyOnWriteArrayList<>();
        mayaThread.add(dmMessage(NEXT_DM_ID.incrementAndGet(), 10L, "Maya Lin", "maya_lin",
            "Hey! Welcome to Comics & Manga — loved seeing you join the Planetes buddy read.", "2026-12-21 19:15:00"));
        mayaThread.add(dmMessage(NEXT_DM_ID.incrementAndGet(), 1L, "Likhith", "likhith",
            "Thanks Maya! Just finished Chapter 3 — the orbital debris artwork is incredible.", "2026-12-21 19:22:00"));
        mayaThread.add(dmMessage(NEXT_DM_ID.incrementAndGet(), 10L, "Maya Lin", "maya_lin",
            "Wait till Chapter 6! Let me know when you get there so we can compare notes.", "2026-12-22 10:08:00"));
        DIRECT_MESSAGES.put(10L, mayaThread);
        DM_UNREAD.put(10L, new AtomicInteger(1));

        List<Map<String, Object>> soraThread = new CopyOnWriteArrayList<>();
        soraThread.add(dmMessage(NEXT_DM_ID.incrementAndGet(), 12L, "Sora Takahashi", "sora_t",
            "Saw you climbing the Weekly Reader Circle! What soundtrack are you pairing with your books this week?", "2026-12-22 08:45:00"));
        DIRECT_MESSAGES.put(12L, soraThread);
        DM_UNREAD.put(12L, new AtomicInteger(1));
    }

    static String ownerEmail() {
        String v = envOrEmpty("INKFRAME_USER_EMAIL");
        return v.isEmpty() ? "likhith@inkframe.app" : v.toLowerCase(Locale.ROOT);
    }
    static String ownerPassword() {
        String v = envOrEmpty("INKFRAME_USER_PASSWORD");
        return v.isEmpty() ? "Inkframe@2026!" : v;
    }
    static String ownerName() {
        String v = envOrEmpty("INKFRAME_USER_NAME");
        return v.isEmpty() ? "Likhith" : v;
    }
    static String ownerHandle() {
        String v = envOrEmpty("INKFRAME_USER_HANDLE");
        return v.isEmpty() ? "likhith" : v.toLowerCase(Locale.ROOT).replaceFirst("^@", "").replaceAll("[^a-z0-9._-]", "");
    }

    static void seedAuthAccounts() {
        byte[] dummySalt = new byte[16];
        SECURE_RANDOM.nextBytes(dummySalt);
        DUMMY_PBKDF2_HASH = hashPassword("DummyTimingGuard!2026", dummySalt);
        loadAuthStoreFromDisk();

        String oEmail = ownerEmail();
        String oHandle = ownerHandle();
        String oName = ownerName();
        String oPass = ownerPassword();
        if (!USERS_BY_ID.containsKey(1L) && !USERS_BY_EMAIL.containsKey(oEmail)) {
            Map<String, Object> owner = createUserRecord(1L, oName, oHandle, oEmail, oPass, "email", "Inkframe founder & calm digital library curator.");
            owner.put("role", "owner");
            owner.put("emailVerified", true);
            long now = System.currentTimeMillis();
            Map<String, Object> m = defaultMembership("plus", "annual", "IN", "active", "razorpay_sandbox", now, now + 365L * 86_400_000L, false, false);
            MEMBERSHIPS_BY_USER.put(1L, m);
            List<Map<String, Object>> invs = new CopyOnWriteArrayList<>();
            invs.add(buildInvoiceRecord(1L, "plus", "annual", "IN", 119900, "INR", "₹1,199", "razorpay_sandbox", "paid", "Inkframe Plus (Annual)"));
            INVOICES_BY_USER.put(1L, invs);
            saveAuthStoreToDisk();
        } else {
            Map<String, Object> existing = USERS_BY_ID.get(1L);
            if (existing != null) {
                existing.putIfAbsent("role", "owner");
                existing.putIfAbsent("emailVerified", true);
            }
            if (!MEMBERSHIPS_BY_USER.containsKey(1L)) {
                long now = System.currentTimeMillis();
                MEMBERSHIPS_BY_USER.put(1L, defaultMembership("plus", "annual", "IN", "active", "razorpay_sandbox", now, now + 365L * 86_400_000L, false, false));
            }
        }
    }

    static String validatePasswordStrength(String password, String email, String handle) {
        if (password == null || password.length() < 10) return "Password must be at least 10 characters.";
        if (password.length() > 128) return "Password must be 128 characters or fewer.";
        String low = password.toLowerCase(Locale.ROOT);
        if (COMMON_BAD_PASSWORDS.contains(low)) return "That password is too common. Choose a stronger password.";
        if (email != null && !email.isBlank()) {
            String local = email.split("@")[0].toLowerCase(Locale.ROOT);
            if (local.length() >= 4 && low.contains(local)) return "Password cannot contain your email username.";
        }
        if (handle != null && !handle.isBlank()) {
            String h = handle.toLowerCase(Locale.ROOT).replaceFirst("^@", "");
            if (h.length() >= 4 && low.contains(h)) return "Password cannot contain your @handle.";
        }
        int classes = 0;
        if (password.chars().anyMatch(Character::isLowerCase)) classes++;
        if (password.chars().anyMatch(Character::isUpperCase)) classes++;
        if (password.chars().anyMatch(Character::isDigit)) classes++;
        if (password.chars().anyMatch(c -> !Character.isLetterOrDigit(c))) classes++;
        if (password.length() < 14 && classes < 3) {
            return "Use at least 3 of: lowercase, uppercase, numbers, symbols (or a 14+ character passphrase).";
        }
        return null;
    }

    static Map<String, Object> createUserRecord(long id, String name, String handle, String email, String rawPassword, String provider, String bio) {
        String cleanEmail = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        String cleanHandle = handle == null ? "" : handle.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "");
        if (cleanHandle.isEmpty()) cleanHandle = "reader_" + id;
        Map<String, Object> u = new ConcurrentHashMap<>();
        u.put("id", id);
        u.put("name", name != null && !name.isBlank() ? name.trim() : "Inkframe Reader");
        u.put("handle", cleanHandle);
        u.put("email", cleanEmail);
        u.put("bio", bio != null ? bio.trim() : "");
        u.put("provider", provider != null ? provider : "email");
        u.put("role", id == 1L ? "owner" : "member");
        u.put("emailVerified", "google".equals(provider) || "github".equals(provider) || id == 1L);
        u.put("totpEnabled", false);
        u.put("totpSecret", "");
        u.put("totpPendingSecret", "");
        u.put("recoveryCodeHashes", new CopyOnWriteArrayList<String>());
        u.put("passwordChangedAt", nowIso());
        u.put("createdAt", nowIso());
        if (rawPassword != null && !rawPassword.isEmpty()) {
            byte[] salt = new byte[16];
            SECURE_RANDOM.nextBytes(salt);
            u.put("pwHash", hashPassword(rawPassword, salt));
            u.put("salt", bytesToHex(salt));
        }
        USERS_BY_ID.put(id, u);
        if (!cleanEmail.isEmpty()) USERS_BY_EMAIL.put(cleanEmail, id);
        USERS_BY_HANDLE.put(cleanHandle, id);
        MEMBERSHIPS_BY_USER.putIfAbsent(id, defaultMembership("free", "none", "US", "active", "none", System.currentTimeMillis(), 0L, false, false));
        return u;
    }

    static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) ((Character.digit(hex.charAt(i), 16) << 4) + Character.digit(hex.charAt(i + 1), 16));
        }
        return out;
    }

    static String hashPassword(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, 256);
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return "pbkdf2_sha256$" + PBKDF2_ITERATIONS + "$" + bytesToHex(salt) + "$" + bytesToHex(key);
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2WithHmacSHA256 unavailable", e);
        }
    }

    static boolean verifyPassword(Map<String, Object> user, String candidate) {
        if (user == null || candidate == null) {
            verifyStoredHash(DUMMY_PBKDF2_HASH, candidate == null ? "" : candidate);
            return false;
        }
        String stored = String.valueOf(user.getOrDefault("pwHash", ""));
        if (stored.startsWith("pbkdf2_sha256$")) {
            return verifyStoredHash(stored, candidate);
        }
        String saltHex = String.valueOf(user.getOrDefault("salt", ""));
        if (saltHex.isEmpty() || stored.isEmpty()) {
            verifyStoredHash(DUMMY_PBKDF2_HASH, candidate);
            return false;
        }
        try {
            PBEKeySpec spec = new PBEKeySpec(candidate.toCharArray(), hexToBytes(saltHex), 65536, 256);
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return MessageDigest.isEqual(stored.getBytes(StandardCharsets.UTF_8), bytesToHex(key).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    static boolean verifyStoredHash(String stored, String candidate) {
        if (stored == null || !stored.startsWith("pbkdf2_sha256$")) return false;
        String[] parts = stored.split("\\$");
        if (parts.length != 4) return false;
        try {
            int iters = Integer.parseInt(parts[1]);
            byte[] salt = hexToBytes(parts[2]);
            String expected = parts[3];
            PBEKeySpec spec = new PBEKeySpec(candidate.toCharArray(), salt, iters, 256);
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), bytesToHex(key).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    static String generateSecureToken(int numBytes) {
        byte[] b = new byte[numBytes];
        SECURE_RANDOM.nextBytes(b);
        return bytesToHex(b);
    }

    static String tokenDigest(String rawToken) {
        return sha256Hex(rawToken.getBytes(StandardCharsets.UTF_8));
    }

    static String maskIp(String ip) {
        if (ip == null || ip.isBlank()) return "unknown";
        if (ip.contains(".")) {
            String[] p = ip.split("\\.");
            return p.length == 4 ? p[0] + "." + p[1] + "." + p[2] + ".x" : ip;
        }
        int idx = ip.indexOf(':', Math.max(0, ip.indexOf(':') + 1));
        return idx > 0 ? ip.substring(0, idx) + ":…" : ip;
    }

    static String summarizeDevice(String ua) {
        if (ua == null || ua.isBlank()) return "Inkframe Client";
        String u = ua.toLowerCase(Locale.ROOT);
        String os = u.contains("android") ? "Android"
            : u.contains("iphone") || u.contains("ipad") ? "iOS"
            : u.contains("windows") ? "Windows"
            : u.contains("mac os") ? "macOS"
            : u.contains("linux") ? "Linux" : "Device";
        String br = u.contains("inkframe") ? "Inkframe App"
            : u.contains("edg/") ? "Edge"
            : u.contains("chrome/") ? "Chrome"
            : u.contains("firefox/") ? "Firefox"
            : u.contains("safari/") ? "Safari"
            : u.contains("java") ? "API Client" : "Browser";
        return br + " · " + os;
    }

    static SessionRecord createSession(HttpExchange ex, long userId) {
        String rawToken = generateSecureToken(32);
        String hash = tokenDigest(rawToken);
        String ua = String.valueOf(ex.getRequestHeaders().getFirst("User-Agent") == null ? "" : ex.getRequestHeaders().getFirst("User-Agent"));
        long now = System.currentTimeMillis();
        SessionRecord rec = new SessionRecord(
            "sess_" + generateSecureToken(8),
            hash,
            userId,
            summarizeDevice(ua),
            ua.length() > 120 ? ua.substring(0, 120) : ua,
            maskIp(clientIp(ex)),
            now,
            now,
            now + SESSION_ABSOLUTE_TTL_MS,
            generateSecureToken(32)
        );
        SESSIONS_BY_HASH.put(hash, rec);
        setSessionCookie(ex, rawToken);
        // Attach transient rawToken via thread-local or return holder; caller reads rawToken via issueSessionResponse
        LAST_ISSUED_RAW_TOKEN.set(rawToken);
        saveAuthStoreToDisk();
        return rec;
    }

    static final ThreadLocal<String> LAST_ISSUED_RAW_TOKEN = new ThreadLocal<>();

    static void revokeUserSessions(long userId, String keepTokenHash) {
        SESSIONS_BY_HASH.entrySet().removeIf(e -> e.getValue().userId == userId && !Objects.equals(e.getKey(), keepTokenHash));
        saveAuthStoreToDisk();
    }

    static String extractSessionToken(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String tok = auth.substring(7).trim();
            if (!tok.isEmpty()) return tok;
        }
        String cookie = ex.getRequestHeaders().getFirst("Cookie");
        if (cookie != null) {
            for (String part : cookie.split(";")) {
                String p = part.trim();
                if (p.startsWith("inkframe_session=")) {
                    String tok = p.substring("inkframe_session=".length()).trim();
                    if (!tok.isEmpty()) return tok;
                }
            }
        }
        return null;
    }

    static SessionRecord authenticatedSession(HttpExchange ex) {
        String tok = extractSessionToken(ex);
        if (tok == null || tok.length() < 32) return null;
        String hash = tokenDigest(tok);
        SessionRecord rec = SESSIONS_BY_HASH.get(hash);
        if (rec == null) return null;
        long now = System.currentTimeMillis();
        if (now > rec.expiresAtMs || (now - rec.lastSeenAtMs) > SESSION_IDLE_TTL_MS || !USERS_BY_ID.containsKey(rec.userId)) {
            SESSIONS_BY_HASH.remove(hash);
            return null;
        }
        rec.lastSeenAtMs = now;
        return rec;
    }

    static Long authenticatedUserId(HttpExchange ex) {
        SessionRecord s = authenticatedSession(ex);
        return s != null ? s.userId : null;
    }

    static SessionRecord requireAuthSession(HttpExchange ex) throws IOException {
        SessionRecord s = authenticatedSession(ex);
        if (s == null) {
            ex.getResponseHeaders().set("Cache-Control", "no-store, private");
            sendJsonRaw(ex, 401, map("error", "Authentication required. Please sign in.", "code", "AUTH_REQUIRED"), false);
            return null;
        }
        return s;
    }

    static void setSessionCookie(HttpExchange ex, String token) {
        boolean secure = isHttpsRequest(ex);
        ex.getResponseHeaders().add("Set-Cookie", "inkframe_session=" + token + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=2592000" + (secure ? "; Secure" : ""));
    }

    static void clearSessionCookie(HttpExchange ex) {
        boolean secure = isHttpsRequest(ex);
        ex.getResponseHeaders().add("Set-Cookie", "inkframe_session=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0" + (secure ? "; Secure" : ""));
    }

    static boolean isHttpsRequest(HttpExchange ex) {
        String xf = ex.getRequestHeaders().getFirst("X-Forwarded-Proto");
        return "https".equalsIgnoreCase(xf);
    }

    static void applySecurityHeaders(HttpExchange ex, String path) {
        Headers h = ex.getResponseHeaders();
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "DENY");
        h.set("Referrer-Policy", "strict-origin-when-cross-origin");
        h.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        if (isHttpsRequest(ex)) {
            h.set("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
        if (path != null && (path.startsWith("/inkframe/auth/") || path.startsWith("/inkframe/billing/"))) {
            h.set("Cache-Control", "no-store, private");
            h.set("Pragma", "no-cache");
        }
    }

    // === RFC 6238 TOTP 2FA (Pure Java, Zero Dependencies) ===
    static final char[] BASE32_ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();

    static String base32Encode(byte[] data) {
        StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0, bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                out.append(BASE32_ALPHA[(buffer >> (bitsLeft - 5)) & 31]);
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) out.append(BASE32_ALPHA[(buffer << (5 - bitsLeft)) & 31]);
        return out.toString();
    }

    static byte[] base32Decode(String s) {
        String clean = s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z2-7]", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream(clean.length() * 5 / 8);
        int buffer = 0, bitsLeft = 0;
        for (int i = 0; i < clean.length(); i++) {
            int val = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(clean.charAt(i));
            if (val < 0) continue;
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out.write((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out.toByteArray();
    }

    static String computeTotpCode(String base32Secret, long timeStep) {
        try {
            byte[] key = base32Decode(base32Secret);
            byte[] msg = new byte[8];
            long t = timeStep;
            for (int i = 7; i >= 0; i--) { msg[i] = (byte) (t & 0xFF); t >>>= 8; }
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] h = mac.doFinal(msg);
            int off = h[h.length - 1] & 0x0F;
            int bin = ((h[off] & 0x7F) << 24) | ((h[off + 1] & 0xFF) << 16) | ((h[off + 2] & 0xFF) << 8) | (h[off + 3] & 0xFF);
            return String.format("%06d", bin % 1_000_000);
        } catch (Exception e) {
            return "";
        }
    }

    static boolean verifyTotpCode(long uid, String base32Secret, String code) {
        if (base32Secret == null || base32Secret.isBlank() || code == null) return false;
        String clean = code.trim().replaceAll("\\s+", "");
        if (!clean.matches("\\d{6}")) return false;
        long nowStep = System.currentTimeMillis() / 30_000L;
        for (long delta = -1; delta <= 1; delta++) {
            long step = nowStep + delta;
            String expected = computeTotpCode(base32Secret, step);
            if (!expected.isEmpty() && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), clean.getBytes(StandardCharsets.UTF_8))) {
                String replayKey = uid + ":" + step;
                if (TOTP_USED_STEPS.containsKey(replayKey)) return false;
                TOTP_USED_STEPS.put(replayKey, System.currentTimeMillis());
                TOTP_USED_STEPS.entrySet().removeIf(e -> System.currentTimeMillis() - e.getValue() > 180_000L);
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    static List<String> generateRecoveryCodes(Map<String, Object> user) {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        List<String> plain = new ArrayList<>();
        List<String> hashes = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 8; i++) {
            StringBuilder sb = new StringBuilder("INKF-");
            for (int j = 0; j < 4; j++) sb.append(chars.charAt(SECURE_RANDOM.nextInt(chars.length())));
            sb.append('-');
            for (int j = 0; j < 4; j++) sb.append(chars.charAt(SECURE_RANDOM.nextInt(chars.length())));
            String code = sb.toString();
            plain.add(code);
            hashes.add(tokenDigest(code));
        }
        user.put("recoveryCodeHashes", hashes);
        return plain;
    }

    @SuppressWarnings("unchecked")
    static boolean consumeRecoveryCode(Map<String, Object> user, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) return false;
        String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
        String digest = tokenDigest(normalized);
        Object obj = user.get("recoveryCodeHashes");
        if (!(obj instanceof List<?>)) return false;
        List<String> hashes = (List<String>) obj;
        for (int i = 0; i < hashes.size(); i++) {
            String h = String.valueOf(hashes.get(i));
            if (MessageDigest.isEqual(h.getBytes(StandardCharsets.UTF_8), digest.getBytes(StandardCharsets.UTF_8))) {
                hashes.remove(i);
                saveAuthStoreToDisk();
                return true;
            }
        }
        return false;
    }

    // === Recurring Membership & Billing Engine (NO Lifetime, NO Virtual Coins) ===
    static String currentMonthKey() {
        return java.time.YearMonth.now(java.time.ZoneOffset.UTC).toString();
    }

    static Map<String, Object> defaultMembership(String plan, String cycle, String region, String status, String rail, long periodStart, long periodEnd, boolean cancelAtPeriodEnd, boolean studentVerified) {
        Map<String, Object> m = new ConcurrentHashMap<>();
        m.put("plan", plan);
        m.put("cycle", cycle);
        m.put("region", "IN".equalsIgnoreCase(region) ? "IN" : "US");
        m.put("status", status);
        m.put("rail", rail);
        m.put("periodStartMs", periodStart);
        m.put("periodEndMs", periodEnd);
        m.put("cancelAtPeriodEnd", cancelAtPeriodEnd);
        m.put("studentVerified", studentVerified);
        m.put("studentEmail", "");
        m.put("trialUsed", "trialing".equals(status) || "plus".equals(plan) || "atelier".equals(plan));
        m.put("priceLock", true);
        m.put("updatedAt", nowIso());
        return m;
    }

    static Map<String, Object> buildInvoiceRecord(long uid, String plan, String cycle, String region, int amountMinor, String currency, String formatted, String rail, String status, String description) {
        Map<String, Object> inv = new LinkedHashMap<>();
        inv.put("id", "INV-" + java.time.Year.now().getValue() + "-" + NEXT_INVOICE_NUM.incrementAndGet());
        inv.put("userId", uid);
        inv.put("plan", plan);
        inv.put("cycle", cycle);
        inv.put("region", region);
        inv.put("amountMinor", amountMinor);
        inv.put("currency", currency);
        inv.put("amountLabel", formatted);
        inv.put("rail", rail);
        inv.put("status", status);
        inv.put("description", description);
        inv.put("issuedAt", nowIso());
        return inv;
    }

    static Map<String, Object> getEffectiveMembership(long uid) {
        long now = System.currentTimeMillis();
        Map<String, Object> m = MEMBERSHIPS_BY_USER.computeIfAbsent(uid, k -> defaultMembership("free", "none", "US", "active", "none", now, 0L, false, false));
        String plan = String.valueOf(m.getOrDefault("plan", "free"));
        long endMs = ((Number) m.getOrDefault("periodEndMs", 0L)).longValue();
        if (!"free".equals(plan) && endMs > 0 && now > endMs) {
            m.put("plan", "free");
            m.put("cycle", "none");
            m.put("status", "expired");
            m.put("cancelAtPeriodEnd", false);
            m.put("updatedAt", nowIso());
        }
        return m;
    }

    static int getMonthlySyncUsed(long uid) {
        String mk = currentMonthKey();
        Map<String, Object> q = SYNC_QUOTA_BY_USER.get(uid);
        if (q == null || !mk.equals(q.get("month"))) return 0;
        return ((Number) q.getOrDefault("count", 0)).intValue();
    }

    static boolean checkAndConsumeSyncQuota(HttpExchange ex) throws IOException {
        SessionRecord sess = authenticatedSession(ex);
        if (sess == null) return true; // Keep legacy Kobo/smoke non-auth uploads working if server called unauth internally? Wait — enforce on auth users!
        Map<String, Object> m = getEffectiveMembership(sess.userId);
        String plan = String.valueOf(m.getOrDefault("plan", "free"));
        if ("plus".equals(plan) || "atelier".equals(plan)) return true;
        String mk = currentMonthKey();
        Map<String, Object> q = SYNC_QUOTA_BY_USER.computeIfAbsent(sess.userId, k -> new ConcurrentHashMap<>());
        synchronized (q) {
            if (!mk.equals(q.get("month"))) { q.put("month", mk); q.put("count", 0); }
            int used = ((Number) q.getOrDefault("count", 0)).intValue();
            if (used >= FREE_MONTHLY_SYNC_LIMIT) {
                sendJsonRaw(ex, 402, map(
                    "error", "You used all 3 free wireless eReader syncs this month. Upgrade to Inkframe Plus for unlimited syncs.",
                    "code", "SYNC_LIMIT_REACHED",
                    "used", used,
                    "limit", FREE_MONTHLY_SYNC_LIMIT
                ), false);
                return false;
            }
            q.put("count", used + 1);
        }
        saveAuthStoreToDisk();
        return true;
    }

    static List<Map<String, Object>> buildPlanCatalog(String region, boolean student) {
        boolean in = "IN".equalsIgnoreCase(region);
        String cur = in ? "INR" : "USD";
        String sym = in ? "₹" : "$";
        int plusMo = in ? 149 : 599;
        int plusYr = in ? (student ? 599 : 1199) : (student ? 2450 : 4900);
        int atMo = in ? 299 : 1199;
        int atYr = in ? (student ? 1249 : 2499) : (student ? 4950 : 9900);
        return Arrays.asList(
            map(
                "id", "free", "name", "Free Reader", "tagline", "Local offline reading & community, free forever.",
                "currency", cur, "symbol", sym,
                "monthlyMinor", 0, "annualMinor", 0,
                "monthlyLabel", in ? "₹0/mo" : "$0/mo",
                "annualLabel", in ? "₹0/yr" : "$0/yr",
                "annualMonthlyEquiv", in ? "₹0/mo" : "$0/mo",
                "features", Arrays.asList(
                    "Unlimited offline EPUB, PDF, CBZ, Audio, Podcasts & Radio",
                    "3 wireless Kobo KEPUB & Kindle syncs / month",
                    "100 MB encrypted cloud shelf",
                    "Up to 15 Daily Reading RSS feeds",
                    "Community, Book Clubs & 1 Streak Shield"
                )
            ),
            map(
                "id", "plus", "name", "Inkframe Plus", "tagline", "Unlimited wireless eReader sync & encrypted cloud library.", "recommended", true,
                "currency", cur, "symbol", sym,
                "monthlyMinor", plusMo, "annualMinor", plusYr,
                "monthlyLabel", in ? "₹149/mo" : "$5.99/mo",
                "annualLabel", in ? ("₹" + plusYr + "/yr") : ("$" + String.format(Locale.US, "%.2f", plusYr / 100.0) + "/yr"),
                "annualMonthlyEquiv", in ? ("₹" + Math.round(plusYr / 12.0) + "/mo") : ("$" + String.format(Locale.US, "%.2f", (plusYr / 12.0) / 100.0) + "/mo"),
                "savingsBadge", student ? "50% Student / Educator Verified" : "Save 32% on Annual · Rate locked",
                "features", Arrays.asList(
                    "Unlimited wireless Kobo KEPUB & Kindle Auto-Sync",
                    "1-tap PDF & CBZ → Kobo KEPUB conversion",
                    "10 GB encrypted cloud shelf across Web, Android & Kobo",
                    "Unlimited RSS feeds + Flashcards & Obsidian/Markdown export",
                    "All 5 Studio Themes, Pure Black OLED & watermark-free Quote Cards",
                    "Full Indie Originals access & 3 Streak Shields"
                )
            ),
            map(
                "id", "atelier", "name", "Inkframe Atelier", "tagline", "100 GB vault, Neural Read-Aloud & Inkwell AI Companion.",
                "currency", cur, "symbol", sym,
                "monthlyMinor", atMo, "annualMinor", atYr,
                "monthlyLabel", in ? "₹299/mo" : "$11.99/mo",
                "annualLabel", in ? ("₹" + atYr + "/yr") : ("$" + String.format(Locale.US, "%.2f", atYr / 100.0) + "/yr"),
                "annualMonthlyEquiv", in ? ("₹" + Math.round(atYr / 12.0) + "/mo") : ("$" + String.format(Locale.US, "%.2f", (atYr / 12.0) / 100.0) + "/mo"),
                "savingsBadge", student ? "50% Student / Educator Verified" : "Save 31% on Annual · Patron crest",
                "features", Arrays.asList(
                    "Everything in Inkframe Plus",
                    "100 GB media vault for manga, PDFs & audiobooks",
                    "Neural Read-Aloud Studio for personal books & articles",
                    "Inkwell Reading Companion (chapter recaps & PDF-to-flashcards)",
                    "Atelier Patron Profile Crest & priority roadmap voting"
                )
            )
        );
    }

    static Map<String, Object> buildBillingStatusPayload(long uid) {
        Map<String, Object> m = getEffectiveMembership(uid);
        String plan = String.valueOf(m.getOrDefault("plan", "free"));
        boolean student = Boolean.TRUE.equals(m.get("studentVerified"));
        String region = String.valueOf(m.getOrDefault("region", "US"));
        boolean paid = "plus".equals(plan) || "atelier".equals(plan);
        int syncLimit = paid ? -1 : FREE_MONTHLY_SYNC_LIMIT;
        int storageMb = "atelier".equals(plan) ? 102400 : "plus".equals(plan) ? 10240 : 100;
        int feedLimit = paid ? -1 : 15;
        int shieldLimit = paid ? 3 : 1;
        long endMs = ((Number) m.getOrDefault("periodEndMs", 0L)).longValue();
        int daysLeft = endMs > System.currentTimeMillis() ? (int) Math.max(1L, Math.ceil((endMs - System.currentTimeMillis()) / 86_400_000.0)) : 0;
        boolean rzpLive = !envOrEmpty("INKFRAME_RAZORPAY_KEY_ID").isEmpty() && !envOrEmpty("INKFRAME_RAZORPAY_KEY_SECRET").isEmpty();
        boolean paddleLive = !envOrEmpty("INKFRAME_PADDLE_API_KEY").isEmpty();
        Map<String, Object> memOut = new LinkedHashMap<>(m);
        memOut.put("active", paid);
        memOut.put("daysLeft", daysLeft);
        memOut.put("renewsAt", endMs > 0 ? java.time.Instant.ofEpochMilli(endMs).toString().substring(0, 10) : "");
        return map(
            "version", 1,
            "membership", memOut,
            "entitlements", map(
                "unlimitedSync", paid,
                "monthlySyncUsed", getMonthlySyncUsed(uid),
                "monthlySyncLimit", syncLimit,
                "storageLimitMb", storageMb,
                "feedLimit", feedLimit,
                "streakShieldLimit", shieldLimit,
                "allThemes", paid,
                "indieOriginalsFull", paid,
                "watermarkFreeQuotes", paid,
                "neuralAudio", "atelier".equals(plan),
                "patronCrest", "atelier".equals(plan)
            ),
            "rails", map(
                "razorpayLive", rzpLive,
                "paddleLive", paddleLive,
                "mode", (rzpLive || paddleLive) ? "live" : "sandbox"
            ),
            "studentVerified", student,
            "plans", buildPlanCatalog(region, student),
            "invoices", new ArrayList<>(INVOICES_BY_USER.getOrDefault(uid, Collections.emptyList()))
        );
    }

    static boolean verifyHmacSha256Hex(String body, String secret, String providedHex) {
        if (secret == null || secret.isEmpty() || providedHex == null || providedHex.isEmpty()) return false;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = bytesToHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), providedHex.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    static void saveAuthStoreToDisk() {
        synchronized (AUTH_PERSIST_LOCK) {
            try {
                List<Map<String, Object>> users = new ArrayList<>();
                for (Map<String, Object> u : USERS_BY_ID.values()) users.add(new LinkedHashMap<>(u));
                List<Map<String, Object>> sessions = new ArrayList<>();
                long now = System.currentTimeMillis();
                for (SessionRecord s : SESSIONS_BY_HASH.values()) {
                    if (s.expiresAtMs > now) {
                        sessions.add(map(
                            "sessionId", s.sessionId, "tokenHash", s.tokenHash, "userId", s.userId,
                            "deviceLabel", s.deviceLabel, "userAgent", s.userAgent, "ipMasked", s.ipMasked,
                            "createdAtMs", s.createdAtMs, "lastSeenAtMs", s.lastSeenAtMs,
                            "expiresAtMs", s.expiresAtMs, "csrfToken", s.csrfToken
                        ));
                    }
                }
                Map<String, Object> memberships = new LinkedHashMap<>();
                for (Map.Entry<Long, Map<String, Object>> e : MEMBERSHIPS_BY_USER.entrySet()) {
                    memberships.put(String.valueOf(e.getKey()), new LinkedHashMap<>(e.getValue()));
                }
                Map<String, Object> invoices = new LinkedHashMap<>();
                for (Map.Entry<Long, List<Map<String, Object>>> e : INVOICES_BY_USER.entrySet()) {
                    invoices.put(String.valueOf(e.getKey()), new ArrayList<>(e.getValue()));
                }
                Map<String, Object> quotas = new LinkedHashMap<>();
                for (Map.Entry<Long, Map<String, Object>> e : SYNC_QUOTA_BY_USER.entrySet()) {
                    quotas.put(String.valueOf(e.getKey()), new LinkedHashMap<>(e.getValue()));
                }
                Map<String, Object> root = map(
                    "version", 2,
                    "nextUserId", NEXT_USER_ID.get(),
                    "nextInvoiceNum", NEXT_INVOICE_NUM.get(),
                    "users", users,
                    "sessions", sessions,
                    "memberships", memberships,
                    "invoices", invoices,
                    "syncQuotas", quotas
                );
                File tmp = new File(AUTH_DATA_FILE.getParentFile(), AUTH_DATA_FILE.getName() + ".tmp");
                Files.writeString(tmp.toPath(), toJson(root), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp.toPath(), AUTH_DATA_FILE.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp.toPath(), AUTH_DATA_FILE.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception ignored) { /* best-effort atomic persist */ }
        }
    }

    static void loadAuthStoreFromDisk() {
        if (!AUTH_DATA_FILE.isFile()) return;
        try {
            String raw = Files.readString(AUTH_DATA_FILE.toPath(), StandardCharsets.UTF_8);
            Object parsed = parseSimpleJson(raw);
            if (!(parsed instanceof Map<?, ?>)) return;
            @SuppressWarnings("unchecked")
            Map<String, Object> root = (Map<String, Object>) parsed;
            if (root.get("nextUserId") instanceof Number) NEXT_USER_ID.set(Math.max(100L, ((Number) root.get("nextUserId")).longValue()));
            if (root.get("nextInvoiceNum") instanceof Number) NEXT_INVOICE_NUM.set(Math.max(1001L, ((Number) root.get("nextInvoiceNum")).longValue()));
            if (root.get("users") instanceof List<?>) {
                for (Object item : (List<?>) root.get("users")) {
                    if (!(item instanceof Map<?, ?>)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> u = new ConcurrentHashMap<>((Map<String, Object>) item);
                    long id = ((Number) u.get("id")).longValue();
                    if (u.get("recoveryCodeHashes") instanceof List<?>) {
                        List<String> rc = new CopyOnWriteArrayList<>();
                        for (Object x : (List<?>) u.get("recoveryCodeHashes")) rc.add(String.valueOf(x));
                        u.put("recoveryCodeHashes", rc);
                    }
                    USERS_BY_ID.put(id, u);
                    String em = String.valueOf(u.getOrDefault("email", "")).trim().toLowerCase(Locale.ROOT);
                    String hd = String.valueOf(u.getOrDefault("handle", "")).trim().toLowerCase(Locale.ROOT);
                    if (!em.isEmpty()) USERS_BY_EMAIL.put(em, id);
                    if (!hd.isEmpty()) USERS_BY_HANDLE.put(hd, id);
                }
            }
            if (root.get("sessions") instanceof List<?>) {
                long now = System.currentTimeMillis();
                for (Object item : (List<?>) root.get("sessions")) {
                    if (!(item instanceof Map<?, ?>)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> s = (Map<String, Object>) item;
                    long exp = ((Number) s.getOrDefault("expiresAtMs", 0L)).longValue();
                    if (exp <= now) continue;
                    String hash = String.valueOf(s.get("tokenHash"));
                    SESSIONS_BY_HASH.put(hash, new SessionRecord(
                        String.valueOf(s.get("sessionId")), hash, ((Number) s.get("userId")).longValue(),
                        String.valueOf(s.getOrDefault("deviceLabel", "Inkframe Client")),
                        String.valueOf(s.getOrDefault("userAgent", "")),
                        String.valueOf(s.getOrDefault("ipMasked", "unknown")),
                        ((Number) s.getOrDefault("createdAtMs", now)).longValue(),
                        ((Number) s.getOrDefault("lastSeenAtMs", now)).longValue(),
                        exp,
                        String.valueOf(s.getOrDefault("csrfToken", generateSecureToken(32)))
                    ));
                }
            }
            if (root.get("memberships") instanceof Map<?, ?>) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) root.get("memberships")).entrySet()) {
                    if (e.getValue() instanceof Map<?, ?>) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> m = new ConcurrentHashMap<>((Map<String, Object>) e.getValue());
                        MEMBERSHIPS_BY_USER.put(safeLong(String.valueOf(e.getKey()), -1L), m);
                    }
                }
            }
            if (root.get("invoices") instanceof Map<?, ?>) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) root.get("invoices")).entrySet()) {
                    if (e.getValue() instanceof List<?>) {
                        List<Map<String, Object>> list = new CopyOnWriteArrayList<>();
                        for (Object iv : (List<?>) e.getValue()) {
                            if (iv instanceof Map<?, ?>) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> m = new LinkedHashMap<>((Map<String, Object>) iv);
                                list.add(m);
                            }
                        }
                        INVOICES_BY_USER.put(safeLong(String.valueOf(e.getKey()), -1L), list);
                    }
                }
            }
            if (root.get("syncQuotas") instanceof Map<?, ?>) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) root.get("syncQuotas")).entrySet()) {
                    if (e.getValue() instanceof Map<?, ?>) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> q = new ConcurrentHashMap<>((Map<String, Object>) e.getValue());
                        SYNC_QUOTA_BY_USER.put(safeLong(String.valueOf(e.getKey()), -1L), q);
                    }
                }
            }
        } catch (Exception ignored) { /* corrupt store falls back to clean seed */ }
    }

    // Minimal pure-Java JSON parser (for auth persistence & webhooks, zero deps)
    static Object parseSimpleJson(String src) {
        int[] idx = {0};
        return parseJsonVal(src, idx);
    }
    static void skipWs(String s, int[] i) { while (i[0] < s.length() && Character.isWhitespace(s.charAt(i[0]))) i[0]++; }
    static Object parseJsonVal(String s, int[] i) {
        skipWs(s, i);
        if (i[0] >= s.length()) return null;
        char c = s.charAt(i[0]);
        if (c == '{') {
            i[0]++;
            Map<String, Object> m = new LinkedHashMap<>();
            skipWs(s, i);
            if (i[0] < s.length() && s.charAt(i[0]) == '}') { i[0]++; return m; }
            while (i[0] < s.length()) {
                skipWs(s, i);
                String k = parseJsonStr(s, i);
                skipWs(s, i);
                if (i[0] < s.length() && s.charAt(i[0]) == ':') i[0]++;
                m.put(k, parseJsonVal(s, i));
                skipWs(s, i);
                if (i[0] < s.length() && s.charAt(i[0]) == ',') { i[0]++; continue; }
                if (i[0] < s.length() && s.charAt(i[0]) == '}') { i[0]++; break; }
                break;
            }
            return m;
        }
        if (c == '[') {
            i[0]++;
            List<Object> list = new ArrayList<>();
            skipWs(s, i);
            if (i[0] < s.length() && s.charAt(i[0]) == ']') { i[0]++; return list; }
            while (i[0] < s.length()) {
                list.add(parseJsonVal(s, i));
                skipWs(s, i);
                if (i[0] < s.length() && s.charAt(i[0]) == ',') { i[0]++; continue; }
                if (i[0] < s.length() && s.charAt(i[0]) == ']') { i[0]++; break; }
                break;
            }
            return list;
        }
        if (c == '"') return parseJsonStr(s, i);
        if (s.startsWith("true", i[0])) { i[0] += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i[0])) { i[0] += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i[0])) { i[0] += 4; return null; }
        int start = i[0];
        while (i[0] < s.length() && "-+0123456789.eE".indexOf(s.charAt(i[0])) >= 0) i[0]++;
        String num = s.substring(start, i[0]);
        if (num.contains(".") || num.contains("e") || num.contains("E")) return Double.parseDouble(num);
        return Long.parseLong(num);
    }
    static String parseJsonStr(String s, int[] i) {
        if (s.charAt(i[0]) == '"') i[0]++;
        StringBuilder sb = new StringBuilder();
        while (i[0] < s.length()) {
            char c = s.charAt(i[0]++);
            if (c == '"') break;
            if (c == '\\' && i[0] < s.length()) {
                char e = s.charAt(i[0]++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case 'u':
                        if (i[0] + 4 <= s.length()) {
                            sb.append((char) Integer.parseInt(s.substring(i[0], i[0] + 4), 16));
                            i[0] += 4;
                        }
                        break;
                    default: sb.append(e); break;
                }
            } else sb.append(c);
        }
        return sb.toString();
    }

    static Map<String, Object> publicUserJson(Map<String, Object> u) {
        if (u == null) return null;
        long uid = ((Number) u.get("id")).longValue();
        Object rc = u.get("recoveryCodeHashes");
        int rcCount = rc instanceof List<?> ? ((List<?>) rc).size() : 0;
        return map(
            "id", uid,
            "name", u.get("name"),
            "handle", u.get("handle"),
            "email", u.get("email"),
            "bio", u.getOrDefault("bio", ""),
            "provider", u.getOrDefault("provider", "email"),
            "role", u.getOrDefault("role", "member"),
            "emailVerified", Boolean.TRUE.equals(u.get("emailVerified")),
            "totpEnabled", Boolean.TRUE.equals(u.get("totpEnabled")),
            "recoveryCodesRemaining", rcCount,
            "passwordChangedAt", u.getOrDefault("passwordChangedAt", ""),
            "avatarUrl", personAvatarUrl(uid),
            "createdAt", u.getOrDefault("createdAt", "")
        );
    }

    static Map<String, Object> findOrCreateSsoUser(String provider, String email, String name) {
        String cleanEmail = email.trim().toLowerCase(Locale.ROOT);
        Long existingId = USERS_BY_EMAIL.get(cleanEmail);
        if (existingId != null && USERS_BY_ID.containsKey(existingId)) {
            return USERS_BY_ID.get(existingId);
        }
        long id = NEXT_USER_ID.incrementAndGet();
        String display = (name != null && !name.isBlank()) ? name.trim() : cleanEmail.split("@")[0].replaceAll("[._-]+", " ");
        String baseHandle = cleanEmail.split("@")[0].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
        if (baseHandle.length() < 3) baseHandle = "reader" + id;
        String handle = USERS_BY_HANDLE.containsKey(baseHandle) ? baseHandle + "_" + id : baseHandle;
        Map<String, Object> created = createUserRecord(id, display, handle, cleanEmail, null, provider, "Joined via " + provider.substring(0, 1).toUpperCase(Locale.ROOT) + provider.substring(1) + ".");
        String[] bgs = {"indigo", "emerald", "rose", "violet", "ocean", "amber", "aurora"};
        setDefaultAvatarSpec("person:" + id, bgs[(int) (id % bgs.length)], "reader", "none", "gold", initialsOf(display));
        addPerson(id, display, handle, String.valueOf(created.get("bio")), false, 1, 0, 1, 0, Arrays.asList("Books", "Ideas"));
        saveAuthStoreToDisk();
        return created;
    }

    static String httpFormPost(String targetUrl, String formBody, String accept) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(targetUrl).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("Accept", accept != null ? accept : "application/json");
        try (OutputStream os = conn.getOutputStream()) { os.write(formBody.getBytes(StandardCharsets.UTF_8)); }
        InputStream in = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) return "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    static String httpBearerGet(String targetUrl, String accessToken) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(targetUrl).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Authorization", "Bearer " + accessToken);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "InkframeAuth/1.0");
        InputStream in = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) return "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    static Map<String, Object> dmMessage(long id, long fromId, String fromName, String fromHandle, String text, String createdAt) {
        Map<String, Object> m = new ConcurrentHashMap<>();
        m.put("id", id);
        m.put("fromId", fromId);
        m.put("fromName", fromName);
        m.put("fromHandle", fromHandle);
        m.put("text", text);
        m.put("createdAt", createdAt);
        return m;
    }

    static int totalUnreadDms() {
        int sum = 0;
        for (AtomicInteger c : DM_UNREAD.values()) sum += Math.max(0, c.get());
        return sum;
    }

    static List<Map<String, Object>> buildDmThreadList() {
        List<Map<String, Object>> threads = new ArrayList<>();
        for (Map.Entry<Long, List<Map<String, Object>>> entry : DIRECT_MESSAGES.entrySet()) {
            long peerId = entry.getKey();
            if (BLOCKED.contains(peerId)) continue;
            List<Map<String, Object>> msgs = entry.getValue();
            if (msgs == null || msgs.isEmpty()) continue;
            Map<String, Object> peer = PEOPLE.get(peerId);
            String peerName = peer != null ? String.valueOf(peer.get("name")) : "Reader";
            String peerHandle = peer != null ? String.valueOf(peer.get("handle")) : "reader";
            Map<String, Object> last = msgs.get(msgs.size() - 1);
            threads.add(map(
                "peerId", peerId,
                "peerName", peerName,
                "peerHandle", peerHandle,
                "peerAvatarUrl", personAvatarUrl(peerId),
                "lastMessage", last.get("text"),
                "lastFromMe", Objects.equals(last.get("fromId"), 1L),
                "lastAt", last.get("createdAt"),
                "unreadCount", DM_UNREAD.getOrDefault(peerId, new AtomicInteger(0)).get(),
                "messagesCount", msgs.size()
            ));
        }
        threads.sort((a, b) -> String.valueOf(b.get("lastAt")).compareTo(String.valueOf(a.get("lastAt"))));
        return threads;
    }

    static Map<String, Object> creatorChapter(String id, int number, String title, int coinCost, int waitFreeHours, String teaser, String content) {
        Map<String, Object> ch = new LinkedHashMap<>();
        ch.put("id", id);
        ch.put("number", number);
        ch.put("title", title);
        ch.put("coinCost", coinCost);
        ch.put("waitFreeHours", waitFreeHours);
        ch.put("teaser", teaser);
        ch.put("content", content);
        return ch;
    }

    static void addCreatorWork(String id, String title, String author, String handle, String format, String genre, String synopsis, String accent, int reads, int unlocks, int tips, boolean publishedByMe, List<Map<String, Object>> chapters) {
        Map<String, Object> w = new ConcurrentHashMap<>();
        w.put("id", id);
        w.put("title", title);
        w.put("author", author);
        w.put("handle", handle);
        w.put("format", format);
        w.put("genre", genre);
        w.put("synopsis", synopsis);
        w.put("accentColor", accent);
        w.put("reads", reads);
        w.put("unlockCount", unlocks);
        w.put("tipsCoins", tips);
        int creatorFromUnlocks = Math.round(unlocks * 8.0f);
        int creatorFromTips = Math.round(tips * 0.9f);
        w.put("creatorEarnedCoins", creatorFromUnlocks + creatorFromTips);
        w.put("platformEarnedCoins", (unlocks * 2) + (tips - creatorFromTips));
        w.put("publishedByMe", publishedByMe);
        w.put("createdAt", nowIso());
        w.put("chapters", new CopyOnWriteArrayList<>(chapters));
        CREATOR_WORKS.add(w);
        CREATOR_WORKS_BY_ID.put(id, w);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> creatorWorkView(Map<String, Object> w) {
        String wid = String.valueOf(w.get("id"));
        boolean mine = Boolean.TRUE.equals(w.get("publishedByMe"));
        List<Map<String, Object>> rawChapters = (List<Map<String, Object>>) w.get("chapters");
        List<Map<String, Object>> chaptersOut = new ArrayList<>();
        for (Map<String, Object> ch : rawChapters) {
            String cid = String.valueOf(ch.get("id"));
            int cost = ((Number) ch.get("coinCost")).intValue();
            boolean unlocked = cost == 0 || mine || UNLOCKED_CHAPTERS.contains(wid + ":" + cid);
            Map<String, Object> copy = new LinkedHashMap<>();
            copy.put("id", cid);
            copy.put("number", ch.get("number"));
            copy.put("title", ch.get("title"));
            copy.put("coinCost", cost);
            copy.put("waitFreeHours", ch.get("waitFreeHours"));
            copy.put("unlocked", unlocked);
            copy.put("teaser", ch.get("teaser"));
            copy.put("content", unlocked ? ch.get("content") : "");
            chaptersOut.add(copy);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", wid);
        out.put("title", w.get("title"));
        out.put("author", w.get("author"));
        out.put("handle", w.get("handle"));
        out.put("format", w.get("format"));
        out.put("genre", w.get("genre"));
        out.put("synopsis", w.get("synopsis"));
        out.put("accentColor", w.get("accentColor"));
        out.put("reads", w.get("reads"));
        out.put("unlockCount", w.get("unlockCount"));
        out.put("tipsCoins", w.get("tipsCoins"));
        out.put("creatorEarnedCoins", w.get("creatorEarnedCoins"));
        out.put("platformEarnedCoins", w.get("platformEarnedCoins"));
        out.put("publishedByMe", mine);
        out.put("createdAt", w.get("createdAt"));
        out.put("chapters", chaptersOut);
        return out;
    }

    static void seedCreatorMarketplace() {
        addCreatorWork(
            "orig-101",
            "Glass Monsoons of Neo-Bengaluru",
            "Ananya Deshmukh",
            "ananya_writes",
            "book",
            "Solarpunk Sci-Fi",
            "In 2084, atmospheric rainwater harvesters power a vertical garden metropolis — until an archivist finds a missing cloud ledger.",
            "#0F766E",
            1284, 84, 140, false,
            Arrays.asList(
                creatorChapter("ch-1", 1, "The Sky-Catcher's Ledger", 0, 0,
                    "Every monsoon above the canopy gardens left behind silver condensation — and secrets nobody wanted indexed.",
                    "At 05:14 above the Indiranagar Canopy, the brass anemometers began to hum in a key Mira had never heard before.\n\nShe leaned over the glass balustrade, her thumb smudging damp chalk across the rain-ledger. Down below, seven tiers of terraced bamboo bridges gleamed under amber fog lamps while commuter gliders whispered between banyan towers.\n\nFor twelve years, Neo-Bengaluru's Sky-Catchers had balanced every milliliter of cloud harvest with public precision. Every neighborhood got its cool water, its hydro-wattage, and its quiet evening mist. Yet on Page 408 of the municipal archive, three entire storms from last July had been erased — not corrupted, not flooded, simply lifted clean out of history.\n\nMira tapped her brass pen against the rail. Someone above Tier Nine was bottling the monsoon."),
                creatorChapter("ch-2", 2, "Rain Over Indiranagar Spire", 10, 18,
                    "The elevator to Tier Nine hadn't stopped for a municipal archivist in six years. Tonight, its copper doors slid open without a keycard.",
                    "The elevator to Tier Nine hadn't stopped for a municipal archivist in six years. Tonight, its copper doors slid open without a keycard.\n\nInside the conservatory waited Kabir — former hydro-architect, current ghost — holding two steaming tumblers of filter kaapi beside a humming barometer the size of a cello.\n\n'You found the July gap,' Kabir said without turning around. Through the curved greenhouse dome, lightning forked silently across the Deccan cloudbank. 'Good. Because the city's reservoirs aren't losing water to drought, Mira. They're diverting it into an acoustic mirror suspended six kilometers overhead.'\n\nMira set her ledger on the slate bench. 'Why would anyone build a lens out of monsoon clouds?'\n\nKabir handed her a brass eyepiece and pointed straight up through the glass. 'Look at the stars tonight. Half of them are blinking back in Morse.'"),
                creatorChapter("ch-3", 3, "The Quiet Frequency", 15, 42,
                    "Across the silver cloud-mirror, a signal from an orbital relay older than the city itself began translating line by line.",
                    "Across the silver cloud-mirror, a signal from an orbital relay older than the city itself began translating line by line.\n\nMira watched the copper needles scratch coordinates across waxed parchment. It wasn't a corporate siphon at all — it was an automated climate seed-vault left behind by the 2049 Monsoon Compact, waiting for two civic keys to open its next century of drought-resilient flora.\n\n'They didn't hide the storms to hoard them,' Mira whispered, her pulse steadying. 'They hid them so nobody could privatize the harvest before the vault woke up.'\n\nOutside, the first honest raindrops of the season struck the dome like applause.")
            )
        );

        addCreatorWork(
            "orig-102",
            "Kintsugi Circuit: Episode Zero",
            "Marcus Chen",
            "marcus_c",
            "comic",
            "Indie Cyberpunk",
            "A serialized indie graphic story about a Kyoto watchmaker who repairs cracked cybernetic memories with liquid gold.",
            "#B45309",
            940, 62, 110, false,
            Arrays.asList(
                creatorChapter("ch-1", 1, "Gold in the Fracture", 0, 0,
                    "PANEL 1: Wide rain-slicked alley in Higashiyama. A warm lantern glows inside a cramped wooden repair shop.",
                    "PANEL 1 (FULL-WIDTH SPLASH): Rain falls diagonally across wooden machiya eaves in Kyoto, neon kanji reflecting off wet cobblestones.\n\nPANEL 2 (CLOSE-UP): Kenji's gloved hands heat a tiny crucible of conductive lacquer mixed with 24k gold dust. CAPTION: 'Most clinics erase damaged memory cores. Erasure is cheap. Repair leaves a seam.'\n\nPANEL 3: The wooden sliding door rattles open. A courier in a drenched charcoal raincoat places a cracked ceramic drive onto the cedar counter.\n\nCOURIER: 'It holds the last song my sister recorded before the blackout. Every lab in Tokyo said it's dead.'\n\nPANEL 4 (EXTREME CLOSE-UP ON KENJI'S LOUPES): A golden spark bridges two hair-thin fractures. KENJI: 'Nothing broken is useless. Sit down — the tea is still hot.'"),
                creatorChapter("ch-2", 2, "Shibuya Signal Tower", 10, 24,
                    "PANEL 1: As the golden lacquer cools, the memory core projects a hidden rooftop concert nobody in Tokyo remembers.",
                    "PANEL 1: As the golden lacquer cools, a faint holographic skyline rises from the cedar workbench — Shibuya in 2039, bathed in golden-hour twilight.\n\nPANEL 2: Through crackling static, a solo cello melody fills the tiny workshop. The courier freezes, tears catching the lantern light.\n\nPANEL 3 (WIDE REVEAL): Behind the cellist on the rooftop stands a broadcast antenna pulsing with an unencrypted archive key — the exact frequency the city's media syndicate tried to bury.\n\nKENJI: 'Your sister didn't just record a song, friend. She hid the entire city's public library inside the harmonics.'")
            )
        );

        addCreatorWork(
            "orig-103",
            "Midnight Express to Shimla",
            "Rohan Kulkarni",
            "rohan_audio",
            "audiobook",
            "Serialized Mystery",
            "A cozy locked-carriage detective audio-serial aboard the Kalka–Shimla mountain railway during a winter snowstorm.",
            "#4F46E5",
            760, 49, 95, false,
            Arrays.asList(
                creatorChapter("ch-1", 1, "Compartment 4B", 0, 0,
                    "[SFX: Rhythmic narrow-gauge steam whistle echoing through Himalayan cedar valleys. Warm chai cups clinking.]",
                    "[SFX: Narrow-gauge train wheels clacking steadily over steel trestles. Distant snowfall against frosted windowpanes.]\n\nNARRATOR: By the time the toy train cleared Tunnel 33, only four passengers remained awake in First Class.\n\nInspector Meera Sen folded her newspaper cleanly on her lap. Opposite her sat a retired botanist cradling a locked teak specimen box, an antique horologist polishing his spectacles, and a nervous journalist who had checked his watch six times since Barog station.\n\nThen the carriage lights flickered once — plunged into cedar-scented darkness for eleven seconds — and returned to reveal the teak box standing wide open, and a single pressed blue Himalayan poppy resting on Meera's newspaper."),
                creatorChapter("ch-2", 2, "The Brass Pocket Watch", 10, 12,
                    "[SFX: A faint metallic tick-tock inside the luggage rack — slightly too slow to be a standard timepiece.]",
                    "[SFX: A faint metallic tick-tock inside the luggage rack — slightly too slow to be a standard timepiece.]\n\nMEERA SEN: 'Nobody left this carriage while the lights were out. And nobody needed to.'\n\nShe lifted the horologist's brass watch chain gently toward the gaslamp. Inside the hinged backplate wasn't a spring at all — it was a folded 1928 botanical map of the Spiti glacier seeds.\n\n'You didn't steal the poppy,' Meera smiled, pouring fresh ginger chai for the table. 'You swapped the map before we even boarded at Kalka — to keep it out of an auction house in London.'")
            )
        );

        addCreatorWork(
            "orig-104",
            "Notes From a Slow Internet",
            "Elena Vance",
            "elena_v",
            "book",
            "Essays & Ideas",
            "Short, practical essays on building calm digital libraries, RSS curation, and escaping algorithmic feeds.",
            "#0369A1",
            615, 38, 70, false,
            Arrays.asList(
                creatorChapter("ch-1", 1, "Why Digital Libraries Feel Different", 0, 0,
                    "An endless scroll optimizes for your next three seconds; a personal library optimizes for your next ten years.",
                    "Walk into a quiet second-hand bookshop and notice what happens to your breathing within thirty seconds. Nothing flashes red to demand urgency. No headline shouts that you are falling behind.\n\nMost modern apps treat reading like a slot machine. Yet the happiest readers on earth share one boring superpower: they replace infinite algorithmic feeds with finite, hand-picked shelves.\n\nFive RSS essays in the morning. One book chapter before sleep. A sticky note whenever a sentence rearranges how you see the world. When your media has edges, your attention returns home."),
                creatorChapter("ch-2", 2, "Designing Tools That Calm the Mind", 5, 6,
                    "Calm software isn't empty software — it's software where every button respects the reader's time and intelligence.",
                    "Calm software isn't empty software — it's software where every button respects the reader's time and intelligence.\n\nConsider the difference between a guilt-inducing streak counter and a streak paired with an auto-equipping Streak Shield. One punishes you for having a busy Tuesday; the other celebrates returning on Wednesday.\n\nWhen indie creators and readers transact directly — with transparent 80/20 splits, no dark patterns, and zero ad surveillance — the incentives of the tool finally match the wellbeing of the person holding it.")
            )
        );
    }

    static String makeReferralCode(String handle) {
        String clean = (handle == null ? "ALEX" : handle.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT));
        if (clean.length() > 6) clean = clean.substring(0, 6);
        if (clean.length() < 3) clean = (clean + "INK").substring(0, 3);
        return "REF-" + clean + "26";
    }

    static Map<String, Object> buildReferralPayload(String handle) {
        String code = makeReferralCode(handle);
        int count = REFERRED_FRIENDS.size();
        List<Map<String, Object>> milestones = Arrays.asList(
            map("target", 1, "title", "Community Ambassador", "reward", "Ambassador Badge + 200 XP + 1 Streak Shield", "reached", count >= 1),
            map("target", 3, "title", "Patron Circle", "reward", "+14 Days Inkframe Plus & Priority Sync", "reached", count >= 3),
            map("target", 5, "title", "Founding Luminary", "reward", "30-Day Inkframe Plus Pass (Free)", "reached", count >= 5)
        );
        return map(
            "version", 1,
            "code", code,
            "sharePath", "#/home?ref=" + code,
            "referredCount", count,
            "referredFriends", new ArrayList<>(REFERRED_FRIENDS),
            "claimedCode", myClaimedReferralCode,
            "milestones", milestones,
            "csrf", CSRF
        );
    }

    static void addChallenge(String id, String title, String subtitle, String unit, int communityProgress, int communityGoal, int myProgress, int myGoal, int participants, boolean joined, int xpReward, String badgeLabel) {
        Map<String, Object> ch = new ConcurrentHashMap<>();
        ch.put("id", id);
        ch.put("title", title);
        ch.put("subtitle", subtitle);
        ch.put("unit", unit);
        ch.put("communityProgress", communityProgress);
        ch.put("communityGoal", communityGoal);
        ch.put("myProgress", myProgress);
        ch.put("myGoal", myGoal);
        ch.put("participants", participants);
        ch.put("joined", joined);
        ch.put("xpReward", xpReward);
        ch.put("badgeLabel", badgeLabel);
        CHALLENGES.add(ch);
        CHALLENGES_BY_ID.put(id, ch);
    }

    static Map<String, Object> leaderRow(long id, String name, String handle, String rankTitle, int level, int weeklyXp, int streakDays, int badgesCount, boolean isMe) {
        Map<String, Object> r = new ConcurrentHashMap<>();
        r.put("id", id);
        r.put("name", name);
        r.put("handle", handle);
        r.put("rankTitle", rankTitle);
        r.put("level", level);
        r.put("weeklyXp", weeklyXp);
        r.put("streakDays", streakDays);
        r.put("badgesCount", badgesCount);
        r.put("isMe", isMe);
        return r;
    }

    static void addMeLeaderboardXp(int delta) {
        if (delta <= 0) return;
        for (Map<String, Object> row : LEADERBOARD) {
            if (Boolean.TRUE.equals(row.get("isMe"))) {
                synchronized (row) {
                    int xp = ((Number) row.get("weeklyXp")).intValue() + delta;
                    row.put("weeklyXp", xp);
                }
                break;
            }
        }
    }

    static void addPoll(long postId, String question, List<String> labels, int[] votes) {
        List<Map<String, Object>> opts = new CopyOnWriteArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            Map<String, Object> o = new ConcurrentHashMap<>();
            o.put("id", i + 1); o.put("label", labels.get(i)); o.put("votes", votes[i]);
            opts.add(o);
        }
        Map<String, Object> poll = new ConcurrentHashMap<>();
        poll.put("question", question); poll.put("options", opts); poll.put("myVote", 0);
        POLLS.put(postId, poll);
    }

    static void seedEmojis(long postId, Object... kv) {
        Map<String, Integer> m = new ConcurrentHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        EMOJIS.put(postId, m);
        MY_EMOJIS.put(postId, ConcurrentHashMap.newKeySet());
    }

    static String nowIso() {
        return java.time.Instant.now().toString().replace("T", " ").substring(0, 19);
    }

    static String generateInviteCode(int clubId, String name) {
        String prefix = (name == null ? "CL" : name.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT));
        if (prefix.length() < 2) prefix = (prefix + "CL").substring(0, 2);
        else prefix = prefix.substring(0, 2);
        String suffix = String.format("%02X%02d", Math.abs((name + clubId).hashCode()) % 256, clubId % 100);
        return "INK-" + prefix + suffix;
    }

    static void addClub(int id, String name, String desc, boolean member, String tag) {
        addClub(id, name, desc, member, false, false, tag);
    }

    static void addClub(int id, String name, String desc, boolean member, boolean inviteOnly, boolean owner, String tag) {
        Map<String, Object> c = new ConcurrentHashMap<>();
        c.put("id", id); c.put("name", name); c.put("description", desc);
        c.put("member", member); c.put("inviteOnly", inviteOnly); c.put("owner", owner);
        c.put("tag", tag != null && !tag.isEmpty() ? tag : "General");
        c.put("inviteCode", generateInviteCode(id, name));
        c.put("createdAt", nowIso());
        c.put("url", "/s/club-" + id);
        Set<Long> members = ConcurrentHashMap.newKeySet();
        if (id <= 5) {
            members.addAll(Arrays.asList(10L, 11L, 12L));
            if (id % 2 == 0) members.add(13L);
            if (id == 1 || id == 4 || id == 5) members.add(14L);
        }
        if (member) members.add(1L);
        CLUB_MEMBER_IDS.put(id, members);
        c.put("membersCount", members.size());
        CLUBS.put(id, c);
    }

    static void addPerson(long id, String name, String handle, String bio, boolean following, int followers, int followingCount, int clubs, int mutual, List<String> interests) {
        Map<String, Object> p = new ConcurrentHashMap<>();
        p.put("id", id); p.put("name", name); p.put("handle", handle); p.put("bio", bio); p.put("following", following);
        p.put("followersCount", followers); p.put("followingCount", followingCount);
        p.put("clubsCount", clubs); p.put("mutualClubsCount", mutual);
        p.put("interests", interests); p.put("url", "/u/" + handle);
        PEOPLE.put(id, p);
    }

    static void addPost(long id, int clubId, String club, long authorId, String author, String handle, String flair, String title, String text, int likes, boolean spoiler, String imageUrl, String videoUrl, String videoTitle) {
        Map<String, Object> p = new ConcurrentHashMap<>();
        p.put("id", id); p.put("clubId", clubId); p.put("club", club);
        p.put("authorId", authorId); p.put("author", author); p.put("handle", handle);
        p.put("flair", flair); p.put("title", title); p.put("text", text);
        p.put("likes", likes); p.put("score", likes); p.put("vote", 0); p.put("liked", false);
        p.put("spoiler", spoiler); p.put("membersOnly", false);
        p.put("createdAt", nowIso());
        if (imageUrl != null) p.put("imageUrl", imageUrl);
        if (videoUrl != null) { p.put("videoUrl", videoUrl); p.put("videoTitle", videoTitle); }
        p.put("url", "/content/perma?id=" + id);
        POSTS.add(p);
        POSTS_BY_ID.put(id, p);
    }

    static Map<String, Object> reply(long id, long authorId, String author, String handle, String text, int likes) {
        Map<String, Object> r = new ConcurrentHashMap<>();
        r.put("id", id); r.put("authorId", authorId); r.put("author", author); r.put("handle", handle);
        r.put("text", text); r.put("likes", likes); r.put("score", likes); r.put("vote", 0); r.put("liked", false);
        r.put("canLike", true); r.put("reportReasons", Collections.emptyList()); r.put("reported", false);
        r.put("authorProfile", map("id", authorId, "url", "/u/" + handle));
        return r;
    }

    static Map<String, Object> inbox(long id, String title, String detail, boolean seen, String createdAt, Long postId, Long parentId) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("id", id); n.put("title", title); n.put("detail", detail);
        n.put("seen", seen); n.put("createdAt", createdAt);
        n.put("postId", postId); n.put("parentId", parentId);
        return Collections.synchronizedMap(n);
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String renderPort = System.getenv("PORT");
        boolean cloudMode = renderPort != null && !renderPort.isBlank();
        String host = System.getenv().getOrDefault("INKFRAME_HOST", cloudMode ? "0.0.0.0" : "127.0.0.1");
        int port = Integer.parseInt(cloudMode ? renderPort.trim() : System.getenv().getOrDefault("INKFRAME_PORT", "18766"));
        rateLimitPerMinute = Integer.parseInt(System.getenv().getOrDefault("INKFRAME_RATE_LIMIT_PER_MIN", "600"));
        corsOrigin = System.getenv().getOrDefault("INKFRAME_CORS_ORIGINS", "*").trim();
        if (corsOrigin.isEmpty()) corsOrigin = "*";

        String envWeb = System.getenv("INKFRAME_WEB_DIR");
        if (envWeb != null && !envWeb.isBlank()) {
            File f = new File(envWeb.trim());
            if (f.isDirectory()) webRootDir = f.getCanonicalFile();
        } else {
            for (String candidate : new String[]{"web", "../../web", "../web"}) {
                File f = new File(candidate);
                if (f.isDirectory() && new File(f, "index.html").isFile()) {
                    webRootDir = f.getCanonicalFile();
                    break;
                }
            }
        }

        seed();

        // Scalable bounded thread pool (16 core -> 128 max, 2048 queue, socket backlog 1024)
        executor = new ThreadPoolExecutor(
            16, 128, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2048),
            r -> {
                Thread t = new Thread(r, "InkframeHttpWorker");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy()
        );

        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 1024);
        server.createContext("/", ex -> {
            try {
                handle(ex);
            } catch (RejectedExecutionException overloaded) {
                REQ_5XX.incrementAndGet();
                ex.getResponseHeaders().set("Retry-After", "1");
                sendJsonRaw(ex, 503, map("error", "overloaded"), false);
            }
        });
        server.setExecutor(executor);
        server.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(2);
            executor.shutdown();
        }));

        System.out.println("InkFrame Multi-Platform Server v5 (Cloud-Ready · CORS · Cached RSS Proxy · GZIP · ETag) running on http://" + host + ":" + port + (webRootDir != null ? " [serving Web PWA from " + webRootDir.getAbsolutePath() + "]" : " [API-only mode]"));
    }

    static void applyCorsHeaders(HttpExchange ex) {
        Headers h = ex.getResponseHeaders();
        String reqOrigin = ex.getRequestHeaders().getFirst("Origin");
        if ("*".equals(corsOrigin)) {
            h.set("Access-Control-Allow-Origin", "*");
        } else if (reqOrigin != null && !reqOrigin.isBlank()) {
            for (String allowed : corsOrigin.split(",")) {
                if (allowed.trim().equalsIgnoreCase(reqOrigin.trim())) {
                    h.set("Access-Control-Allow-Origin", reqOrigin.trim());
                    h.set("Vary", "Origin, Accept-Encoding");
                    break;
                }
            }
        }
        h.set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        h.set("Access-Control-Allow-Headers", "Content-Type, Authorization, X-CSRF-Token, If-None-Match, x-auth-user, x-auth-key, x-kobo-synctoken");
        h.set("Access-Control-Expose-Headers", "ETag, X-Kobo-Sync, X-Kobo-SyncToken");
        h.set("Access-Control-Max-Age", "86400");
    }

    static String clientIp(HttpExchange ex) {
        String fwd = ex.getRequestHeaders().getFirst("CF-Connecting-IP");
        if (fwd != null && !fwd.isBlank()) return fwd.trim();
        String xff = ex.getRequestHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        return ex.getRemoteAddress().getAddress().getHostAddress();
    }

    static boolean acceptsGzip(HttpExchange ex) {
        String ae = ex.getRequestHeaders().getFirst("Accept-Encoding");
        return ae != null && ae.toLowerCase(Locale.ROOT).contains("gzip");
    }

    static byte[] readBoundedBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > MAX_BODY_BYTES) throw new IllegalStateException("PAYLOAD_TOO_LARGE");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static void handle(HttpExchange ex) throws IOException {
        long startNs = System.nanoTime();
        REQ_TOTAL.incrementAndGet();
        try {
            String path = ex.getRequestURI().getPath();
            String rawQuery = ex.getRequestURI().getRawQuery();
            String method = ex.getRequestMethod();
            applyCorsHeaders(ex);
            applySecurityHeaders(ex, path);

            if ("OPTIONS".equalsIgnoreCase(method)) {
                ex.sendResponseHeaders(204, -1);
                ex.close();
                return;
            }

            // Health & Metrics bypass rate limit for Render / Load Balancer / Kubernetes probes
            if (path.equals("/health") || path.equals("/healthcheck") || path.endsWith("/kosync/healthcheck")) {
                sendJsonRaw(ex, 200, map("state", "OK", "status", "healthy", "version", "v5", "webEnabled", webRootDir != null, "uptimeSec", (System.currentTimeMillis() - STARTED_AT_MS) / 1000L), acceptsGzip(ex));
                return;
            }
            if (path.equals("/metrics")) {
                long total = Math.max(1L, REQ_TOTAL.get());
                long hits = CACHE_HITS.get();
                long misses = CACHE_MISSES.get();
                double hitRate = (hits + misses) > 0 ? (100.0 * hits / (hits + misses)) : 0.0;
                Runtime rt = Runtime.getRuntime();
                long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
                sendJsonRaw(ex, 200, map(
                    "uptimeSec", (System.currentTimeMillis() - STARTED_AT_MS) / 1000L,
                    "requestsTotal", REQ_TOTAL.get(),
                    "notModified304", REQ_304.get(),
                    "rateLimited429", REQ_429.get(),
                    "errors5xx", REQ_5XX.get(),
                    "cacheHits", hits,
                    "cacheMisses", misses,
                    "cacheHitPercent", Math.round(hitRate * 10.0) / 10.0,
                    "avgLatencyMs", Math.round((TOTAL_LATENCY_US.get() / (double) total) / 10.0) / 100.0,
                    "activeWorkers", executor != null ? executor.getActiveCount() : 0,
                    "queuedTasks", executor != null ? executor.getQueue().size() : 0,
                    "heapUsedMb", usedMb,
                    "dataVersion", DATA_VERSION.get(),
                    "postsCount", POSTS.size(),
                    "artworkCached", ARTWORK_CACHE.size(),
                    "rssProxyCacheEntries", RSS_PROXY_CACHE.size(),
                    "rssProxyHits", RSS_PROXY_HITS.get(),
                    "storeReferrals", STORE_REFERRALS.get(),
                    "creatorWorksCount", CREATOR_WORKS.size(),
                    "referredFriendsCount", REFERRED_FRIENDS.size(),
                    "ereaderBooksCount", EREADER_BOOKS.size(),
                    "ereaderDeliveries", EREADER_DELIVERIES.get()
                ), acceptsGzip(ex));
                return;
            }

            // Per-IP sliding-window rate limiter
            if (rateLimitPerMinute > 0) {
                String ip = clientIp(ex);
                RateBucket bucket = RATE_BUCKETS.computeIfAbsent(ip, k -> new RateBucket());
                if (!bucket.allow(System.currentTimeMillis(), rateLimitPerMinute)) {
                    REQ_429.incrementAndGet();
                    ex.getResponseHeaders().set("Retry-After", "10");
                    sendJsonRaw(ex, 429, map("error", "rate-limited", "retryAfterSec", 10), false);
                    return;
                }
            }

            Map<String, String> q = parseQuery(rawQuery);

            // === Companion Kobo EPUB3 Upload for PDFs & Comics (enables automatic Wi-Fi Kobo Clara BW Sync!) ===
            if (path.endsWith("/inkframe/ereader/kobo-epub") && "POST".equalsIgnoreCase(method)) {
                ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                String uuid = q.getOrDefault("uuid", "").trim();
                Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(uuid);
                if (book == null || Boolean.TRUE.equals(book.get("removed"))) {
                    sendJsonRaw(ex, 404, map("error", "book-not-found"), false);
                    return;
                }
                byte[] epubBytes;
                try {
                    epubBytes = readBoundedStream(ex.getRequestBody(), MAX_UPLOAD_BOOK_BYTES);
                } catch (IllegalStateException tooBig) {
                    sendJsonRaw(ex, 413, map("error", "Kobo EPUB exceeds 50 MB cap."), false);
                    return;
                }
                if (epubBytes.length < 30 || epubBytes[0] != 'P' || epubBytes[1] != 'K') {
                    sendJsonRaw(ex, 400, map("error", "invalid-epub-package"), false);
                    return;
                }
                storeKoboEpubBytes(uuid, epubBytes);
                byte[] cover = extractEpubCoverBytes(epubBytes);
                if (cover != null && cover.length > 200) {
                    if (EREADER_COVERS.size() > 64) EREADER_COVERS.clear();
                    EREADER_COVERS.put(uuid, cover);
                }
                book.put("updatedRev", EREADER_SYNC_REV.incrementAndGet());
                book.put("updatedAt", nowIso());
                String base = publicBaseUrl(ex);
                sendJsonRaw(ex, 200, map("koboReady", true, "uuid", uuid, "koboEpubBytes", epubBytes.length,
                    "syncRevision", EREADER_SYNC_REV.get(), "books", activeEreaderBooksJson(base)), acceptsGzip(ex));
                return;
            }

            // === Binary Offline Book Upload (up to 50 MiB, disk-backed, universal format conversion -> EPUB3) ===
            if (path.endsWith("/inkframe/ereader/upload") && "POST".equalsIgnoreCase(method)) {
                ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                if (!checkAndConsumeSyncQuota(ex)) return;
                byte[] fileBytes;
                try {
                    fileBytes = readBoundedStream(ex.getRequestBody(), MAX_UPLOAD_BOOK_BYTES);
                } catch (IllegalStateException tooBig) {
                    sendJsonRaw(ex, 413, map("error", "Book exceeds 50 MB wireless delivery cap."), false);
                    return;
                }
                if (fileBytes.length == 0) {
                    sendJsonRaw(ex, 400, map("error", "empty-file"), false);
                    return;
                }
                String filename = q.getOrDefault("filename", "book.epub").trim();
                String ext = "epub";
                int dot = filename.lastIndexOf('.');
                if (dot >= 0 && dot + 1 < filename.length()) {
                    ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                }
                Set<String> convertibleExts = new HashSet<>(Arrays.asList("txt", "md", "markdown", "html", "htm", "fb2", "rtf", "docx"));
                Set<String> directExts = new HashSet<>(Arrays.asList("epub", "pdf", "cbz", "cbr", "zip", "mobi", "azw3"));
                if (!convertibleExts.contains(ext) && !directExts.contains(ext)) {
                    sendJsonRaw(ex, 415, map("error", "Unsupported offline book format. Use EPUB, PDF, CBZ, CBR, MOBI, AZW3, FB2, DOCX, HTML, RTF, TXT or MD."), false);
                    return;
                }
                String title = q.getOrDefault("title", "").trim();
                if (title.isEmpty()) title = filename.replaceFirst("\\.[^.]+$", "");
                String author = q.getOrDefault("author", "My Offline Book").trim();
                String desc = q.getOrDefault("description", "Synced from your offline library to all connected eReaders.").trim();
                String externalId = q.getOrDefault("externalId", "").trim();
                if (externalId.isEmpty()) externalId = "offline:" + sha256Hex(fileBytes).substring(0, 20);
                byte[] storedBytes = fileBytes;
                String storedFmt = "zip".equals(ext) ? "cbz" : ext;
                boolean convertedToEpub = false;
                String newUuid = UUID.randomUUID().toString();
                if (convertibleExts.contains(ext)) {
                    storedBytes = convertOfflineDocumentToEpub(newUuid, ext, title, author, desc, fileBytes);
                    storedFmt = "epub";
                    convertedToEpub = true;
                }
                Map<String, Object> book = addEreaderBook(newUuid, title, author, storedFmt, "", "", desc,
                    convertedToEpub ? ("Offline " + ext.toUpperCase(Locale.ROOT) + " → EPUB") : "My Offline Library",
                    externalId, storedBytes.length, storedBytes);
                if ("epub".equals(storedFmt) && !convertedToEpub) {
                    byte[] cover = extractEpubCoverBytes(storedBytes);
                    if (cover != null && cover.length > 200) {
                        if (EREADER_COVERS.size() > 64) EREADER_COVERS.clear();
                        EREADER_COVERS.put(String.valueOf(book.get("uuid")), cover);
                    }
                } else if ("cbz".equals(storedFmt)) {
                    String bid = String.valueOf(book.get("uuid"));
                    byte[] koboEpub = buildImagePagesEpubFromCbz(bid, title, author, storedBytes);
                    if (koboEpub != null && koboEpub.length > 30) {
                        storeKoboEpubBytes(bid, koboEpub);
                        byte[] cover = extractEpubCoverBytes(koboEpub);
                        if (cover != null && cover.length > 200) {
                            if (EREADER_COVERS.size() > 64) EREADER_COVERS.clear();
                            EREADER_COVERS.put(bid, cover);
                        }
                    }
                }
                triggerAutoEmailDeliveryIfEnabled(book);
                String base = publicBaseUrl(ex);
                sendJsonRaw(ex, 200, map("uploaded", true, "uuid", book.get("uuid"), "title", book.get("title"),
                    "format", book.get("format"), "originalFormat", ext, "convertedToEpub", convertedToEpub,
                    "sizeBytes", book.get("sizeBytes"), "syncRevision", EREADER_SYNC_REV.get(),
                    "books", activeEreaderBooksJson(base)), acceptsGzip(ex));
                return;
            }

            String rawBody = "";
            if ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)) {
                try {
                    rawBody = new String(readBoundedBody(ex.getRequestBody()), StandardCharsets.UTF_8);
                } catch (IllegalStateException tooBig) {
                    sendJsonRaw(ex, 413, map("error", "payload-too-large"), false);
                    return;
                }
            }
            Map<String, String> form = rawBody.startsWith("{") ? Collections.emptyMap() : parseQuery(rawBody);
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");

            // === UNIVERSAL EREADER AUTO-DELIVERY HUB (All eReaders: Kobo Clara BW, Kindle, PocketBook, KOReader, Boox, Tolino, reMarkable) ===
            if (path.equals("/opds") || path.equals("/opds/") || path.startsWith("/opds/")) {
                handleOpdsFeed(ex, q);
                return;
            }
            if (path.equals("/ereader") || path.equals("/ereader/") || path.equals("/send") || path.equals("/send/")) {
                handleEreaderInboxHtml(ex, q);
                return;
            }
            if (path.startsWith("/inkframe/ereader/download/")) {
                String rest = path.substring("/inkframe/ereader/download/".length());
                String[] parts = rest.split("/", 2);
                String uuid = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                String reqName = parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                sendBookBinary(ex, uuid, reqName, "HEAD".equalsIgnoreCase(method));
                return;
            }
            if (path.startsWith("/inkframe/ereader/cover/")) {
                String uuid = URLDecoder.decode(path.substring("/inkframe/ereader/cover/".length()), StandardCharsets.UTF_8);
                sendBookCover(ex, uuid);
                return;
            }
            if (path.endsWith("/inkframe/ereader/status")) {
                String base = publicBaseUrl(ex);
                String token = String.valueOf(EREADER_CONFIG.getOrDefault("koboToken", "inkframe-sync-token"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("version", 2);
                out.put("koboToken", token);
                out.put("koboApiEndpoint", base + "/kobo/" + token);
                out.put("koboConfBlock", "[OneStoreServices]\napi_endpoint=" + base + "/kobo/" + token);
                out.put("opdsUrl", base + "/opds");
                out.put("kosyncUrl", base + "/kosync");
                out.put("inboxUrl", base + "/ereader");
                out.put("pairCode", EREADER_CONFIG.getOrDefault("pairCode", "K7M4"));
                out.put("autoSendOnDownload", Boolean.TRUE.equals(EREADER_CONFIG.get("autoSendOnDownload")));
                out.put("syncMode", EREADER_CONFIG.getOrDefault("syncMode", "new_only"));
                out.put("selectedDevice", EREADER_CONFIG.getOrDefault("selectedDevice", "kobo-clara-bw"));
                out.put("kindleEmail", EREADER_CONFIG.getOrDefault("kindleEmail", ""));
                out.put("pocketbookEmail", EREADER_CONFIG.getOrDefault("pocketbookEmail", ""));
                out.put("senderEmail", EREADER_CONFIG.getOrDefault("senderEmail", "delivery@inkframe.app"));
                out.put("emailRelayConfigured", isEmailRelayConfigured());
                out.put("syncRevision", EREADER_SYNC_REV.get());
                out.put("deliveriesCount", EREADER_DELIVERIES.get());
                out.put("maxUploadMb", MAX_UPLOAD_BOOK_BYTES / (1024 * 1024));
                out.put("supportedFormats", Arrays.asList("EPUB", "PDF", "CBZ", "CBR", "MOBI", "AZW3", "FB2", "DOCX", "HTML", "RTF", "TXT", "MD"));
                out.put("recentDeviceActivity", new ArrayList<>(EREADER_ACCESS_LOG));
                out.put("books", activeEreaderBooksJson(base));
                sendJsonRaw(ex, 200, out, acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/ereader/config") && "POST".equalsIgnoreCase(method)) {
                if (form.containsKey("autoSendOnDownload")) {
                    String v = form.get("autoSendOnDownload");
                    EREADER_CONFIG.put("autoSendOnDownload", "1".equals(v) || "true".equalsIgnoreCase(v));
                }
                if (form.containsKey("syncMode")) {
                    String sm = form.get("syncMode").trim().toLowerCase(Locale.ROOT);
                    if (Arrays.asList("new_only", "all", "manual").contains(sm)) {
                        EREADER_CONFIG.put("syncMode", sm);
                        EREADER_CONFIG.put("autoSendOnDownload", !"manual".equals(sm));
                    }
                }
                if (form.containsKey("selectedDevice")) {
                    String dev = form.get("selectedDevice").trim().replaceAll("[^a-zA-Z0-9_-]", "");
                    if (!dev.isEmpty()) EREADER_CONFIG.put("selectedDevice", dev);
                }
                if (form.containsKey("kindleEmail")) {
                    String ke = form.get("kindleEmail").trim();
                    if (!ke.isEmpty() && (!ke.contains("@") || ke.length() > 120)) {
                        sendJsonRaw(ex, 400, map("error", "Enter a valid @kindle.com email address."), false);
                        return;
                    }
                    EREADER_CONFIG.put("kindleEmail", ke);
                }
                if (form.containsKey("pocketbookEmail")) {
                    String pe = form.get("pocketbookEmail").trim();
                    if (!pe.isEmpty() && (!pe.contains("@") || pe.length() > 120)) {
                        sendJsonRaw(ex, 400, map("error", "Enter a valid @pbsync.com email address."), false);
                        return;
                    }
                    EREADER_CONFIG.put("pocketbookEmail", pe);
                }
                if ("1".equals(form.get("regenerateCode")) || "true".equalsIgnoreCase(form.get("regenerateCode"))) {
                    EREADER_CONFIG.put("pairCode", generatePairCode());
                }
                sendJsonRaw(ex, 200, map("saved", true, "pairCode", EREADER_CONFIG.get("pairCode"),
                    "autoSendOnDownload", EREADER_CONFIG.get("autoSendOnDownload"),
                    "syncMode", EREADER_CONFIG.getOrDefault("syncMode", "new_only"),
                    "selectedDevice", EREADER_CONFIG.get("selectedDevice"),
                    "kindleEmail", EREADER_CONFIG.get("kindleEmail"),
                    "pocketbookEmail", EREADER_CONFIG.get("pocketbookEmail")), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/ereader/queue") && "POST".equalsIgnoreCase(method)) {
                if (!checkAndConsumeSyncQuota(ex)) return;
                String creatorWorkId = form.getOrDefault("creatorWorkId", "").trim();
                Map<String, Object> queued;
                if (!creatorWorkId.isEmpty()) {
                    Map<String, Object> work = CREATOR_WORKS_BY_ID.get(creatorWorkId);
                    if (work == null) { sendJsonRaw(ex, 404, map("error", "creator-work-not-found"), false); return; }
                    Map<String, Object> view = creatorWorkView(work);
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> chList = (List<Map<String, Object>>) view.get("chapters");
                    List<Map<String, String>> epubChapters = new ArrayList<>();
                    for (Map<String, Object> ch : chList) {
                        if (Boolean.TRUE.equals(ch.get("unlocked"))) {
                            epubChapters.add(mapStr("title", "Chapter " + ch.get("number") + ": " + ch.get("title"),
                                "body", String.valueOf(ch.getOrDefault("content", ""))));
                        }
                    }
                    if (epubChapters.isEmpty()) { sendJsonRaw(ex, 403, map("error", "Unlock at least one chapter first."), false); return; }
                    String uid = UUID.nameUUIDFromBytes(("inkframe-orig-" + creatorWorkId).getBytes(StandardCharsets.UTF_8)).toString();
                    String wTitle = String.valueOf(view.get("title"));
                    String wAuthor = String.valueOf(view.get("author"));
                    String wDesc = String.valueOf(view.getOrDefault("synopsis", ""));
                    byte[] epubBytes = buildSimpleEpubBytes(uid, wTitle, wAuthor, wDesc, epubChapters);
                    queued = addEreaderBook(uid, wTitle, wAuthor, "epub", "", "", wDesc, String.valueOf(view.getOrDefault("genre", "Indie Original")), "orig:" + creatorWorkId, epubBytes.length, epubBytes);
                } else {
                    String title = form.getOrDefault("title", "").trim();
                    String author = form.getOrDefault("author", "Inkframe Library").trim();
                    String sourceUrl = form.getOrDefault("sourceUrl", "").trim();
                    String coverUrl = form.getOrDefault("coverUrl", "").trim();
                    String format = form.getOrDefault("format", "epub").trim();
                    String desc = form.getOrDefault("description", "").trim();
                    String genre = form.getOrDefault("genre", "Books").trim();
                    String extId = form.getOrDefault("externalId", "").trim();
                    long sizeBytes = safeLong(form.get("sizeBytes"), 0L);
                    if (title.isEmpty()) { sendJsonRaw(ex, 400, map("error", "missing-title"), false); return; }
                    if (sourceUrl.isEmpty()) { sendJsonRaw(ex, 400, map("error", "missing-source-url"), false); return; }
                    try {
                        URI u = new URI(sourceUrl);
                        if (u.getScheme() == null || (!u.getScheme().equalsIgnoreCase("https") && !u.getScheme().equalsIgnoreCase("http")) || !isSafePublicHost(u.getHost())) {
                            sendJsonRaw(ex, 403, map("error", "blocked-source-host"), false);
                            return;
                        }
                    } catch (Exception e) {
                        sendJsonRaw(ex, 400, map("error", "invalid-source-url"), false);
                        return;
                    }
                    queued = addEreaderBook(null, title, author, format, sourceUrl, coverUrl, desc, genre, extId, sizeBytes, null);
                }
                triggerAutoEmailDeliveryIfEnabled(queued);
                String base = publicBaseUrl(ex);
                sendJsonRaw(ex, 200, map("queued", true, "uuid", queued.get("uuid"), "title", queued.get("title"),
                    "syncRevision", EREADER_SYNC_REV.get(), "books", activeEreaderBooksJson(base)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/ereader/remove") && "POST".equalsIgnoreCase(method)) {
                String uuid = form.getOrDefault("uuid", "").trim();
                String mode = form.getOrDefault("mode", "queue").trim().toLowerCase(Locale.ROOT);
                Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(uuid);
                if (book == null) { sendJsonRaw(ex, 404, map("error", "book-not-found"), false); return; }
                boolean deleteFromKobo = "device".equals(mode) || "kobo".equals(mode);
                book.put("removed", true);
                book.put("deleteFromKobo", deleteFromKobo);
                if (deleteFromKobo) {
                    book.put("updatedRev", EREADER_SYNC_REV.incrementAndGet());
                }
                book.put("updatedAt", nowIso());
                deleteEreaderStoredFile(uuid);
                EREADER_COVERS.remove(uuid);
                if (!deleteFromKobo) {
                    EREADER_BOOKS.remove(book);
                    EREADER_BOOKS_BY_UUID.remove(uuid);
                }
                String base = publicBaseUrl(ex);
                sendJsonRaw(ex, 200, map("removed", true, "uuid", uuid, "mode", deleteFromKobo ? "device" : "queue",
                    "books", activeEreaderBooksJson(base)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/ereader/clear") && "POST".equalsIgnoreCase(method)) {
                String mode = form.getOrDefault("mode", "queue").trim().toLowerCase(Locale.ROOT);
                boolean deleteFromKobo = "device".equals(mode) || "kobo".equals(mode);
                int cleared = 0;
                for (Map<String, Object> book : new ArrayList<>(EREADER_BOOKS)) {
                    if (Boolean.TRUE.equals(book.get("removed"))) continue;
                    String uuid = String.valueOf(book.get("uuid"));
                    book.put("removed", true);
                    book.put("deleteFromKobo", deleteFromKobo);
                    if (deleteFromKobo) {
                        book.put("updatedRev", EREADER_SYNC_REV.incrementAndGet());
                    }
                    book.put("updatedAt", nowIso());
                    deleteEreaderStoredFile(uuid);
                    EREADER_COVERS.remove(uuid);
                    if (!deleteFromKobo) {
                        EREADER_BOOKS.remove(book);
                        EREADER_BOOKS_BY_UUID.remove(uuid);
                    }
                    cleared++;
                }
                String base = publicBaseUrl(ex);
                sendJsonRaw(ex, 200, map("cleared", cleared, "mode", deleteFromKobo ? "device" : "queue",
                    "books", activeEreaderBooksJson(base)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/ereader/email") && "POST".equalsIgnoreCase(method)) {
                String uuid = form.getOrDefault("uuid", "").trim();
                String target = form.getOrDefault("target", "kindle").trim().toLowerCase(Locale.ROOT);
                Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(uuid);
                if (book == null || Boolean.TRUE.equals(book.get("removed"))) {
                    sendJsonRaw(ex, 404, map("error", "book-not-found"), false);
                    return;
                }
                String recipient = "pocketbook".equals(target)
                    ? String.valueOf(EREADER_CONFIG.getOrDefault("pocketbookEmail", "")).trim()
                    : ("kindle".equals(target) ? String.valueOf(EREADER_CONFIG.getOrDefault("kindleEmail", "")).trim() : form.getOrDefault("email", "").trim());
                if (recipient.isEmpty() || !recipient.contains("@")) {
                    sendJsonRaw(ex, 400, map("error", "Save your " + ("pocketbook".equals(target) ? "@pbsync.com" : "@kindle.com") + " address first."), false);
                    return;
                }
                String base = publicBaseUrl(ex);
                String fname = safeSlugFilename(String.valueOf(book.get("title")), String.valueOf(book.getOrDefault("format", "epub")));
                String dlUrl = base + "/inkframe/ereader/download/" + uuid + "/" + URLEncoder.encode(fname, StandardCharsets.UTF_8).replace("+", "%20");
                if (isEmailRelayConfigured()) {
                    dispatchBookEmailAsync(book, recipient);
                    sendJsonRaw(ex, 200, map("dispatched", true, "mode", "relay", "recipient", recipient, "downloadUrl", dlUrl), acceptsGzip(ex));
                } else {
                    sendJsonRaw(ex, 200, map("dispatched", false, "mode", "manual_fallback", "recipient", recipient,
                        "downloadUrl", dlUrl, "senderEmail", EREADER_CONFIG.getOrDefault("senderEmail", "delivery@inkframe.app"),
                        "hint", "Set INKFRAME_RESEND_API_KEY & INKFRAME_FROM_EMAIL on Render to enable automatic background email delivery, or download the EPUB and email it to " + recipient), acceptsGzip(ex));
                }
                return;
            }

            // === Remote Digital Bookstore Partner Config & Referral Telemetry ===
            if (path.endsWith("/inkframe/store/config")) {
                Map<String, Object> cfg = map(
                    "version", 2,
                    "digitalOnly", true,
                    "bookshopAffiliateId", envOrEmpty("INKFRAME_BOOKSHOP_ID"),
                    "libroFmAffiliateId", envOrEmpty("INKFRAME_LIBROFM_ID"),
                    "playBooksPartnerToken", envOrEmpty("INKFRAME_PLAYBOOKS_TOKEN"),
                    "koboAffiliateCode", envOrEmpty("INKFRAME_KOBO_CODE"),
                    "amazonInTag", envOrEmpty("INKFRAME_AMAZON_IN_TAG"),
                    "amazonUsTag", envOrEmpty("INKFRAME_AMAZON_US_TAG"),
                    "driveThruAffiliateId", envOrEmpty("INKFRAME_DRIVETHRU_ID")
                );
                ex.getResponseHeaders().set("Cache-Control", "public, max-age=300");
                sendJsonRaw(ex, 200, cfg, acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/store/referral") && "POST".equalsIgnoreCase(method)) {
                String partner = form.getOrDefault("partner", jsonStr(rawBody, "partner"));
                if (partner == null || partner.isBlank()) partner = "unknown";
                String cleanPartner = partner.replaceAll("[^a-zA-Z0-9_-]", "").toLowerCase(Locale.ROOT);
                if (cleanPartner.isEmpty()) cleanPartner = "unknown";
                STORE_REFERRALS.incrementAndGet();
                STORE_REFERRALS_BY_PARTNER.computeIfAbsent(cleanPartner, k -> new AtomicLong()).incrementAndGet();
                sendJsonRaw(ex, 200, map("recorded", true, "partner", cleanPartner, "total", STORE_REFERRALS.get()), false);
                return;
            }

            // === SSRF-Hardened, Cached, Streaming RSS / Podcast / LibriVox Proxy for Web PWA ===
            if (path.endsWith("/inkframe/proxy/rss")) {
                handleRssProxy(ex, q.get("url"));
                return;
            }

            // === SSRF-Hardened, Publisher-Copyright-Respecting Open-Access Article Proxy ===
            if (path.endsWith("/inkframe/proxy/article")) {
                handleArticleProxy(ex, q.get("url"));
                return;
            }

            // === Cached PNG Media (immutable ETag + 24h Cache-Control) ===
            if (path.endsWith("/inkframe/media")) {
                int id = safeInt(q.get("id"), 1);
                CachedPayload png = getOrRenderArtwork(id);
                ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400, immutable");
                sendCachedPayload(ex, png, false);
                return;
            }

            // === Customizable Avatars, Club Pics & People Pics ===
            if (path.endsWith("/inkframe/avatar")) {
                String kind = "club".equalsIgnoreCase(q.get("kind")) ? "club" : "person";
                String idStr = q.getOrDefault("id", "1").replaceAll("[^a-zA-Z0-9_-]", "");
                if (idStr.isEmpty()) idStr = "1";
                CachedPayload imgPayload = getOrRenderAvatar(kind, idStr);
                ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
                sendCachedPayload(ex, imgPayload, false);
                return;
            }
            // === Webhooks (HMAC-SHA256 Verified — Razorpay & Paddle) ===
            if (path.endsWith("/inkframe/webhooks/razorpay") && "POST".equalsIgnoreCase(method)) {
                String secret = envOrEmpty("INKFRAME_RAZORPAY_WEBHOOK_SECRET");
                String sig = ex.getRequestHeaders().getFirst("X-Razorpay-Signature");
                if (secret.isEmpty() || !verifyHmacSha256Hex(rawBody, secret, sig)) {
                    sendJsonRaw(ex, 401, map("error", "Invalid Razorpay webhook signature."), false);
                    return;
                }
                sendJsonRaw(ex, 200, map("received", true, "provider", "razorpay"), false);
                return;
            }
            if (path.endsWith("/inkframe/webhooks/paddle") && "POST".equalsIgnoreCase(method)) {
                String secret = envOrEmpty("INKFRAME_PADDLE_WEBHOOK_SECRET");
                String sigHeader = ex.getRequestHeaders().getFirst("Paddle-Signature");
                if (secret.isEmpty() || sigHeader == null || sigHeader.isBlank()) {
                    sendJsonRaw(ex, 401, map("error", "Invalid Paddle webhook signature."), false);
                    return;
                }
                String ts = "", h1 = "";
                for (String part : sigHeader.split(";")) {
                    String[] kv = part.trim().split("=", 2);
                    if (kv.length == 2 && "ts".equals(kv[0])) ts = kv[1];
                    if (kv.length == 2 && "h1".equals(kv[0])) h1 = kv[1];
                }
                if (ts.isEmpty() || !verifyHmacSha256Hex(ts + ":" + rawBody, secret, h1)) {
                    sendJsonRaw(ex, 401, map("error", "Invalid Paddle webhook signature."), false);
                    return;
                }
                sendJsonRaw(ex, 200, map("received", true, "provider", "paddle"), false);
                return;
            }

            // === Authentication: Hardened Sign Up, PBKDF2 Login, TOTP 2FA, Active Sessions & Live OAuth2 ===
            if (path.endsWith("/inkframe/auth/providers")) {
                boolean googleLive = !envOrEmpty("INKFRAME_GOOGLE_CLIENT_ID").isEmpty() && !envOrEmpty("INKFRAME_GOOGLE_CLIENT_SECRET").isEmpty();
                boolean githubLive = !envOrEmpty("INKFRAME_GITHUB_CLIENT_ID").isEmpty() && !envOrEmpty("INKFRAME_GITHUB_CLIENT_SECRET").isEmpty();
                boolean magicLive = isEmailRelayConfigured() || "true".equalsIgnoreCase(envOrEmpty("INKFRAME_ALLOW_DEV_OTP"));
                sendJsonRaw(ex, 200, map(
                    "version", 2,
                    "emailPassword", true,
                    "totp2fa", true,
                    "magicCode", magicLive,
                    "passwordPolicy", map("minLength", 10, "maxLength", 128, "passphraseLength", 14, "minClasses", 3),
                    "google", map("enabled", googleLive, "oauthLive", googleLive, "startUrl", "/inkframe/auth/oauth/google"),
                    "apple", map("enabled", false, "oauthLive", false, "startUrl", ""),
                    "github", map("enabled", githubLive, "oauthLive", githubLive, "startUrl", "/inkframe/auth/oauth/github")
                ), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/me")) {
                SessionRecord sess = authenticatedSession(ex);
                if (sess == null || !USERS_BY_ID.containsKey(sess.userId)) {
                    sendJsonRaw(ex, 200, map("version", 2, "authenticated", false, "user", null), acceptsGzip(ex));
                    return;
                }
                Map<String, Object> billing = buildBillingStatusPayload(sess.userId);
                sendJsonRaw(ex, 200, map(
                    "version", 2,
                    "authenticated", true,
                    "user", publicUserJson(USERS_BY_ID.get(sess.userId)),
                    "csrf", sess.csrfToken,
                    "sessionId", sess.sessionId,
                    "membership", billing.get("membership"),
                    "entitlements", billing.get("entitlements")
                ), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/signup") && "POST".equalsIgnoreCase(method)) {
                String ipKey = "signup:" + clientIp(ex);
                AuthRateBucket sb = AUTH_RATE_BUCKETS.computeIfAbsent(ipKey, k -> new AuthRateBucket());
                long now = System.currentTimeMillis();
                if (!sb.allow(now, 3_600_000L, 12)) {
                    ex.getResponseHeaders().set("Retry-After", String.valueOf(sb.retryAfterSec(now, 3_600_000L)));
                    sendJsonRaw(ex, 429, map("error", "Too many signup attempts. Try again later."), false);
                    return;
                }
                sb.record(now, 3_600_000L);
                String name = form.getOrDefault("name", "").trim();
                String email = form.getOrDefault("email", "").trim().toLowerCase(Locale.ROOT);
                String handle = form.getOrDefault("handle", "").trim().replaceFirst("^@", "").toLowerCase(Locale.ROOT);
                String password = form.getOrDefault("password", "");
                if (name.length() < 2 || name.length() > 60) { sendJsonRaw(ex, 400, map("error", "Enter your name (2–60 characters)."), false); return; }
                if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) { sendJsonRaw(ex, 400, map("error", "Enter a valid email address."), false); return; }
                if (handle.isEmpty()) {
                    handle = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_").replaceAll("^_|_$", "");
                    if (handle.length() < 3) handle = email.split("@")[0].replaceAll("[^a-z0-9_]", "");
                }
                if (!handle.matches("^[a-z0-9._-]{2,32}$")) { sendJsonRaw(ex, 400, map("error", "Handle can use letters, numbers, dots, dashes, or underscores."), false); return; }
                String pwErr = validatePasswordStrength(password, email, handle);
                if (pwErr != null) { sendJsonRaw(ex, 400, map("error", pwErr), false); return; }
                if (USERS_BY_EMAIL.containsKey(email)) { sendJsonRaw(ex, 409, map("error", "An account with this email already exists. Try signing in."), false); return; }
                if (USERS_BY_HANDLE.containsKey(handle)) { sendJsonRaw(ex, 409, map("error", "That @handle is already taken."), false); return; }
                long uid = NEXT_USER_ID.incrementAndGet();
                Map<String, Object> user = createUserRecord(uid, name, handle, email, password, "email", "");
                String[] bgs = {"amber", "indigo", "emerald", "rose", "violet", "ocean", "aurora"};
                setDefaultAvatarSpec("person:" + uid, bgs[(int) (uid % bgs.length)], "reader", "none", "gold", initialsOf(name));
                SessionRecord sess = createSession(ex, uid);
                String rawTok = LAST_ISSUED_RAW_TOKEN.get(); LAST_ISSUED_RAW_TOKEN.remove();
                invalidateReadCache();
                Map<String, Object> billing = buildBillingStatusPayload(uid);
                sendJsonRaw(ex, 200, map(
                    "version", 2, "authenticated", true, "created", true,
                    "token", rawTok, "csrf", sess.csrfToken, "sessionId", sess.sessionId,
                    "user", publicUserJson(user),
                    "membership", billing.get("membership"), "entitlements", billing.get("entitlements")
                ), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/login") && "POST".equalsIgnoreCase(method)) {
                String ident = form.getOrDefault("identifier", form.getOrDefault("email", "")).trim().toLowerCase(Locale.ROOT).replaceFirst("^@", "");
                String password = form.getOrDefault("password", "");
                if (ident.isEmpty() || password.isEmpty()) { sendJsonRaw(ex, 400, map("error", "Enter your email (or @handle) and password."), false); return; }
                String rateKey = "login:" + clientIp(ex) + ":" + ident;
                AuthRateBucket lb = AUTH_RATE_BUCKETS.computeIfAbsent(rateKey, k -> new AuthRateBucket());
                long now = System.currentTimeMillis();
                if (!lb.allow(now, 15 * 60_000L, 5)) {
                    int retry = lb.retryAfterSec(now, 15 * 60_000L);
                    ex.getResponseHeaders().set("Retry-After", String.valueOf(retry));
                    sendJsonRaw(ex, 429, map("error", "Too many failed attempts. Please wait " + Math.max(1, retry / 60) + " min and try again.", "retryAfterSec", retry), false);
                    return;
                }
                Long uid = ident.contains("@") ? USERS_BY_EMAIL.get(ident) : USERS_BY_HANDLE.get(ident);
                Map<String, Object> user = uid != null ? USERS_BY_ID.get(uid) : null;
                if (!verifyPassword(user, password)) {
                    lb.record(now, 15 * 60_000L);
                    sendJsonRaw(ex, 401, map("error", "Incorrect email/handle or password."), false);
                    return;
                }
                lb.clear();
                if (Boolean.TRUE.equals(user.get("totpEnabled"))) {
                    String chTok = generateSecureToken(24);
                    TOTP_CHALLENGES.put(tokenDigest(chTok), new TotpChallenge(uid, now + TOTP_CHALLENGE_TTL_MS));
                    sendJsonRaw(ex, 200, map("version", 2, "authenticated", false, "requires2fa", true, "challengeToken", chTok), acceptsGzip(ex));
                    return;
                }
                SessionRecord sess = createSession(ex, uid);
                String rawTok = LAST_ISSUED_RAW_TOKEN.get(); LAST_ISSUED_RAW_TOKEN.remove();
                Map<String, Object> billing = buildBillingStatusPayload(uid);
                sendJsonRaw(ex, 200, map(
                    "version", 2, "authenticated", true,
                    "token", rawTok, "csrf", sess.csrfToken, "sessionId", sess.sessionId,
                    "user", publicUserJson(user),
                    "membership", billing.get("membership"), "entitlements", billing.get("entitlements")
                ), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/2fa/verify") && "POST".equalsIgnoreCase(method)) {
                String chTok = form.getOrDefault("challengeToken", "").trim();
                String code = form.getOrDefault("code", "").trim();
                if (chTok.isEmpty() || code.isEmpty()) { sendJsonRaw(ex, 400, map("error", "Enter your 6-digit authenticator code or recovery code."), false); return; }
                String chHash = tokenDigest(chTok);
                TotpChallenge ch = TOTP_CHALLENGES.get(chHash);
                long now = System.currentTimeMillis();
                if (ch == null || now > ch.expiresAtMs) {
                    TOTP_CHALLENGES.remove(chHash);
                    sendJsonRaw(ex, 401, map("error", "2FA challenge expired. Please sign in again."), false);
                    return;
                }
                if (ch.attempts.incrementAndGet() > 5) {
                    TOTP_CHALLENGES.remove(chHash);
                    sendJsonRaw(ex, 429, map("error", "Too many invalid codes. Please sign in again."), false);
                    return;
                }
                Map<String, Object> user = USERS_BY_ID.get(ch.userId);
                boolean ok = user != null && (verifyTotpCode(ch.userId, String.valueOf(user.getOrDefault("totpSecret", "")), code) || consumeRecoveryCode(user, code));
                if (!ok) { sendJsonRaw(ex, 401, map("error", "Invalid authenticator or recovery code."), false); return; }
                TOTP_CHALLENGES.remove(chHash);
                SessionRecord sess = createSession(ex, ch.userId);
                String rawTok = LAST_ISSUED_RAW_TOKEN.get(); LAST_ISSUED_RAW_TOKEN.remove();
                Map<String, Object> billing = buildBillingStatusPayload(ch.userId);
                sendJsonRaw(ex, 200, map(
                    "version", 2, "authenticated", true,
                    "token", rawTok, "csrf", sess.csrfToken, "sessionId", sess.sessionId,
                    "user", publicUserJson(user),
                    "membership", billing.get("membership"), "entitlements", billing.get("entitlements")
                ), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/2fa/setup") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                Map<String, Object> user = USERS_BY_ID.get(sess.userId);
                byte[] secretBytes = new byte[20];
                SECURE_RANDOM.nextBytes(secretBytes);
                String secret = base32Encode(secretBytes);
                user.put("totpPendingSecret", secret);
                saveAuthStoreToDisk();
                String label = "Inkframe:" + String.valueOf(user.getOrDefault("email", user.get("handle")));
                String otpauth = "otpauth://totp/" + URLEncoder.encode(label, StandardCharsets.UTF_8)
                    + "?secret=" + secret + "&issuer=Inkframe&algorithm=SHA1&digits=6&period=30";
                sendJsonRaw(ex, 200, map("version", 2, "secret", secret, "otpauthUri", otpauth), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/2fa/enable") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                Map<String, Object> user = USERS_BY_ID.get(sess.userId);
                String pending = String.valueOf(user.getOrDefault("totpPendingSecret", ""));
                String code = form.getOrDefault("code", "").trim();
                if (pending.isEmpty()) { sendJsonRaw(ex, 400, map("error", "Start 2FA setup first."), false); return; }
                if (!verifyTotpCode(sess.userId, pending, code)) { sendJsonRaw(ex, 400, map("error", "Invalid 6-digit code. Check your authenticator clock and try again."), false); return; }
                user.put("totpSecret", pending);
                user.put("totpPendingSecret", "");
                user.put("totpEnabled", true);
                List<String> recovery = generateRecoveryCodes(user);
                saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, map("version", 2, "enabled", true, "recoveryCodes", recovery, "user", publicUserJson(user)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/2fa/disable") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                Map<String, Object> user = USERS_BY_ID.get(sess.userId);
                String password = form.getOrDefault("password", "");
                String code = form.getOrDefault("code", "").trim();
                if (!verifyPassword(user, password)) { sendJsonRaw(ex, 401, map("error", "Current password is incorrect."), false); return; }
                boolean codeOk = verifyTotpCode(sess.userId, String.valueOf(user.getOrDefault("totpSecret", "")), code) || consumeRecoveryCode(user, code);
                if (!codeOk) { sendJsonRaw(ex, 401, map("error", "Enter a valid 6-digit authenticator or recovery code."), false); return; }
                user.put("totpEnabled", false);
                user.put("totpSecret", "");
                user.put("totpPendingSecret", "");
                user.put("recoveryCodeHashes", new CopyOnWriteArrayList<String>());
                saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, map("version", 2, "disabled", true, "user", publicUserJson(user)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/sessions") && "GET".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                List<Map<String, Object>> out = new ArrayList<>();
                for (SessionRecord r : SESSIONS_BY_HASH.values()) {
                    if (r.userId != sess.userId) continue;
                    out.add(map(
                        "sessionId", r.sessionId,
                        "deviceLabel", r.deviceLabel,
                        "ipMasked", r.ipMasked,
                        "createdAt", java.time.Instant.ofEpochMilli(r.createdAtMs).toString().replace("T", " ").substring(0, 19),
                        "lastSeenAt", java.time.Instant.ofEpochMilli(r.lastSeenAtMs).toString().replace("T", " ").substring(0, 19),
                        "current", r.sessionId.equals(sess.sessionId)
                    ));
                }
                sendJsonRaw(ex, 200, map("version", 2, "sessions", out), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/sessions/revoke") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                String sid = form.getOrDefault("sessionId", "").trim();
                boolean removed = SESSIONS_BY_HASH.entrySet().removeIf(e -> e.getValue().userId == sess.userId && e.getValue().sessionId.equals(sid));
                if (removed) saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, map("version", 2, "revoked", removed, "sessionId", sid), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/logout-all") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                SESSIONS_BY_HASH.entrySet().removeIf(e -> e.getValue().userId == sess.userId);
                clearSessionCookie(ex);
                saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, map("version", 2, "loggedOutAll", true), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/password") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                String rk = "pwchg:" + sess.userId;
                AuthRateBucket pb = AUTH_RATE_BUCKETS.computeIfAbsent(rk, k -> new AuthRateBucket());
                long now = System.currentTimeMillis();
                if (!pb.allow(now, 10 * 60_000L, 5)) {
                    sendJsonRaw(ex, 429, map("error", "Too many password change attempts. Try again in a few minutes."), false);
                    return;
                }
                Map<String, Object> user = USERS_BY_ID.get(sess.userId);
                String cur = form.getOrDefault("currentPassword", "");
                String next = form.getOrDefault("newPassword", "");
                if (!verifyPassword(user, cur)) {
                    pb.record(now, 10 * 60_000L);
                    sendJsonRaw(ex, 401, map("error", "Current password is incorrect."), false);
                    return;
                }
                String err = validatePasswordStrength(next, String.valueOf(user.getOrDefault("email", "")), String.valueOf(user.getOrDefault("handle", "")));
                if (err != null) { sendJsonRaw(ex, 400, map("error", err), false); return; }
                byte[] salt = new byte[16];
                SECURE_RANDOM.nextBytes(salt);
                user.put("salt", bytesToHex(salt));
                user.put("pwHash", hashPassword(next, salt));
                user.put("passwordChangedAt", nowIso());
                // Revoke all previous sessions & rotate current session
                SESSIONS_BY_HASH.entrySet().removeIf(e -> e.getValue().userId == sess.userId);
                SessionRecord fresh = createSession(ex, sess.userId);
                String rawTok = LAST_ISSUED_RAW_TOKEN.get(); LAST_ISSUED_RAW_TOKEN.remove();
                pb.clear();
                sendJsonRaw(ex, 200, map("version", 2, "changed", true, "token", rawTok, "csrf", fresh.csrfToken, "sessionId", fresh.sessionId, "user", publicUserJson(user)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/profile") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                Map<String, Object> user = USERS_BY_ID.get(sess.userId);
                String newName = form.getOrDefault("name", String.valueOf(user.getOrDefault("name", ""))).trim();
                String newHandle = form.getOrDefault("handle", String.valueOf(user.getOrDefault("handle", ""))).trim().replaceFirst("^@", "").toLowerCase(Locale.ROOT);
                String newBio = form.getOrDefault("bio", String.valueOf(user.getOrDefault("bio", ""))).trim();
                String newEmail = form.getOrDefault("email", String.valueOf(user.getOrDefault("email", ""))).trim().toLowerCase(Locale.ROOT);
                String oldEmail = String.valueOf(user.getOrDefault("email", "")).trim().toLowerCase(Locale.ROOT);
                String oldHandle = String.valueOf(user.getOrDefault("handle", "")).trim().toLowerCase(Locale.ROOT);
                if (newName.length() < 2 || newName.length() > 60) { sendJsonRaw(ex, 400, map("error", "Name must be 2–60 characters."), false); return; }
                if (!newHandle.matches("^[a-z0-9._-]{2,32}$")) { sendJsonRaw(ex, 400, map("error", "Invalid @handle format."), false); return; }
                if (!newHandle.equals(oldHandle) && USERS_BY_HANDLE.containsKey(newHandle)) { sendJsonRaw(ex, 409, map("error", "That @handle is already taken."), false); return; }
                if (!newEmail.equals(oldEmail)) {
                    if (!newEmail.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) { sendJsonRaw(ex, 400, map("error", "Enter a valid email address."), false); return; }
                    if (USERS_BY_EMAIL.containsKey(newEmail)) { sendJsonRaw(ex, 409, map("error", "That email is already registered."), false); return; }
                    if (!verifyPassword(user, form.getOrDefault("currentPassword", ""))) {
                        sendJsonRaw(ex, 401, map("error", "Enter your current password to change your email."), false);
                        return;
                    }
                    USERS_BY_EMAIL.remove(oldEmail);
                    USERS_BY_EMAIL.put(newEmail, sess.userId);
                    user.put("email", newEmail);
                }
                if (!newHandle.equals(oldHandle)) {
                    USERS_BY_HANDLE.remove(oldHandle);
                    USERS_BY_HANDLE.put(newHandle, sess.userId);
                    user.put("handle", newHandle);
                }
                user.put("name", newName);
                user.put("bio", newBio.length() > 160 ? newBio.substring(0, 160) : newBio);
                saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, map("version", 2, "saved", true, "user", publicUserJson(user)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/delete") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                Map<String, Object> user = USERS_BY_ID.get(sess.userId);
                if (!verifyPassword(user, form.getOrDefault("password", ""))) {
                    sendJsonRaw(ex, 401, map("error", "Password is incorrect. Account was not deleted."), false);
                    return;
                }
                String em = String.valueOf(user.getOrDefault("email", "")).toLowerCase(Locale.ROOT);
                String hd = String.valueOf(user.getOrDefault("handle", "")).toLowerCase(Locale.ROOT);
                USERS_BY_EMAIL.remove(em);
                USERS_BY_HANDLE.remove(hd);
                USERS_BY_ID.remove(sess.userId);
                MEMBERSHIPS_BY_USER.remove(sess.userId);
                INVOICES_BY_USER.remove(sess.userId);
                SYNC_QUOTA_BY_USER.remove(sess.userId);
                SESSIONS_BY_HASH.entrySet().removeIf(e -> e.getValue().userId == sess.userId);
                clearSessionCookie(ex);
                saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, map("version", 2, "deleted", true), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/magic/request") && "POST".equalsIgnoreCase(method)) {
                boolean allowDevOtp = "true".equalsIgnoreCase(envOrEmpty("INKFRAME_ALLOW_DEV_OTP"));
                if (!isEmailRelayConfigured() && !allowDevOtp) {
                    sendJsonRaw(ex, 503, map("error", "Email sign-in codes require SMTP/Resend configuration on this server."), false);
                    return;
                }
                String email = form.getOrDefault("email", "").trim().toLowerCase(Locale.ROOT);
                if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) { sendJsonRaw(ex, 400, map("error", "Enter a valid email address."), false); return; }
                String code = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
                MAGIC_CODES.put(email, tokenDigest(code) + "|" + (System.currentTimeMillis() + 10 * 60_000L));
                boolean deliveredByEmail = false;
                if (isEmailRelayConfigured()) {
                    final String fEmail = email, fCode = code;
                    executor.execute(() -> {
                        try {
                            String apiKey = envOrEmpty("INKFRAME_RESEND_API_KEY");
                            String from = envOrEmpty("INKFRAME_FROM_EMAIL");
                            if (from.isEmpty()) from = "Inkframe <login@inkframe.app>";
                            String json = "{\"from\":\"" + from + "\",\"to\":[\"" + fEmail + "\"],\"subject\":\"Your Inkframe sign-in code: " + fCode + "\",\"text\":\"Your 6-digit Inkframe sign-in code is: " + fCode + " (expires in 10 minutes).\"}";
                            HttpURLConnection c = (HttpURLConnection) new URL("https://api.resend.com/emails").openConnection();
                            c.setRequestMethod("POST"); c.setDoOutput(true);
                            c.setRequestProperty("Authorization", "Bearer " + apiKey);
                            c.setRequestProperty("Content-Type", "application/json");
                            try (OutputStream os = c.getOutputStream()) { os.write(json.getBytes(StandardCharsets.UTF_8)); }
                            c.getResponseCode(); c.disconnect();
                        } catch (Exception ignored) {}
                    });
                    deliveredByEmail = true;
                }
                Map<String, Object> resp = map("version", 2, "sent", true, "email", email, "deliveredByEmail", deliveredByEmail);
                if (!deliveredByEmail && allowDevOtp) resp.put("previewCode", code);
                sendJsonRaw(ex, 200, resp, acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/magic/verify") && "POST".equalsIgnoreCase(method)) {
                String email = form.getOrDefault("email", "").trim().toLowerCase(Locale.ROOT);
                String code = form.getOrDefault("code", "").trim();
                String stored = MAGIC_CODES.get(email);
                if (stored == null) { sendJsonRaw(ex, 400, map("error", "Request a sign-in code first."), false); return; }
                String[] parts = stored.split("\\|");
                long exp = parts.length > 1 ? safeLong(parts[1], 0L) : 0L;
                if (System.currentTimeMillis() > exp || !MessageDigest.isEqual(parts[0].getBytes(StandardCharsets.UTF_8), tokenDigest(code).getBytes(StandardCharsets.UTF_8))) {
                    sendJsonRaw(ex, 401, map("error", "Invalid or expired 6-digit code."), false);
                    return;
                }
                MAGIC_CODES.remove(email);
                Map<String, Object> user = findOrCreateSsoUser("email", email, form.getOrDefault("name", ""));
                SessionRecord sess = createSession(ex, ((Number) user.get("id")).longValue());
                String rawTok = LAST_ISSUED_RAW_TOKEN.get(); LAST_ISSUED_RAW_TOKEN.remove();
                sendJsonRaw(ex, 200, map("version", 2, "authenticated", true, "token", rawTok, "csrf", sess.csrfToken, "user", publicUserJson(user)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/auth/sso") && "POST".equalsIgnoreCase(method)) {
                sendJsonRaw(ex, 403, map("error", "Unverified SSO is disabled. Sign in with Email & Password or live OAuth2."), false);
                return;
            }
            if (path.endsWith("/inkframe/auth/oauth/google")) {
                String clientId = envOrEmpty("INKFRAME_GOOGLE_CLIENT_ID");
                if (clientId.isEmpty()) { sendJsonRaw(ex, 501, map("error", "Google OAuth keys not configured yet."), false); return; }
                String state = generateSecureToken(24);
                String verifier = generateSecureToken(32);
                String challenge = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8)));
                OAUTH_STATES.put(state, "google");
                OAUTH_STATE_EXP.put(state, System.currentTimeMillis() + 10 * 60_000L);
                OAUTH_PKCE_VERIFIERS.put(state, verifier);
                String redirect = publicBaseUrl(ex) + "/inkframe/auth/oauth/google/callback";
                String authUrl = "https://accounts.google.com/o/oauth2/v2/auth?response_type=code&scope=openid%20email%20profile"
                    + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                    + "&redirect_uri=" + URLEncoder.encode(redirect, StandardCharsets.UTF_8)
                    + "&code_challenge=" + URLEncoder.encode(challenge, StandardCharsets.UTF_8)
                    + "&code_challenge_method=S256"
                    + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Location", authUrl);
                ex.sendResponseHeaders(302, -1); ex.close(); return;
            }
            if (path.endsWith("/inkframe/auth/oauth/google/callback")) {
                String state = q.getOrDefault("state", "");
                String code = q.getOrDefault("code", "");
                Long exp = OAUTH_STATE_EXP.remove(state);
                String verifier = OAUTH_PKCE_VERIFIERS.remove(state);
                if (!"google".equals(OAUTH_STATES.remove(state)) || exp == null || System.currentTimeMillis() > exp || code.isEmpty()) {
                    ex.getResponseHeaders().set("Location", "/#/home?auth_error=google_state");
                    ex.sendResponseHeaders(302, -1); ex.close(); return;
                }
                String redirect = publicBaseUrl(ex) + "/inkframe/auth/oauth/google/callback";
                String tokJson = httpFormPost("https://oauth2.googleapis.com/token",
                    "grant_type=authorization_code&code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                        + "&client_id=" + URLEncoder.encode(envOrEmpty("INKFRAME_GOOGLE_CLIENT_ID"), StandardCharsets.UTF_8)
                        + "&client_secret=" + URLEncoder.encode(envOrEmpty("INKFRAME_GOOGLE_CLIENT_SECRET"), StandardCharsets.UTF_8)
                        + "&code_verifier=" + URLEncoder.encode(verifier == null ? "" : verifier, StandardCharsets.UTF_8)
                        + "&redirect_uri=" + URLEncoder.encode(redirect, StandardCharsets.UTF_8),
                    "application/json");
                String accessToken = jsonStr(tokJson, "access_token");
                String infoJson = accessToken != null ? httpBearerGet("https://www.googleapis.com/oauth2/v3/userinfo", accessToken) : "";
                String email = jsonStr(infoJson, "email");
                String name = jsonStr(infoJson, "name");
                if (email == null || email.isEmpty()) {
                    ex.getResponseHeaders().set("Location", "/#/home?auth_error=google_profile");
                    ex.sendResponseHeaders(302, -1); ex.close(); return;
                }
                Map<String, Object> user = findOrCreateSsoUser("google", email, name);
                createSession(ex, ((Number) user.get("id")).longValue());
                LAST_ISSUED_RAW_TOKEN.remove();
                ex.getResponseHeaders().set("Location", "/#/profile?signed_in=google");
                ex.sendResponseHeaders(302, -1); ex.close(); return;
            }
            if (path.endsWith("/inkframe/auth/oauth/github")) {
                String clientId = envOrEmpty("INKFRAME_GITHUB_CLIENT_ID");
                if (clientId.isEmpty()) { sendJsonRaw(ex, 501, map("error", "GitHub OAuth keys not configured yet."), false); return; }
                String state = generateSecureToken(24);
                OAUTH_STATES.put(state, "github");
                OAUTH_STATE_EXP.put(state, System.currentTimeMillis() + 10 * 60_000L);
                String redirect = publicBaseUrl(ex) + "/inkframe/auth/oauth/github/callback";
                String authUrl = "https://github.com/login/oauth/authorize?scope=read:user%20user:email"
                    + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                    + "&redirect_uri=" + URLEncoder.encode(redirect, StandardCharsets.UTF_8)
                    + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Location", authUrl);
                ex.sendResponseHeaders(302, -1); ex.close(); return;
            }
            if (path.endsWith("/inkframe/auth/oauth/github/callback")) {
                String state = q.getOrDefault("state", "");
                String code = q.getOrDefault("code", "");
                Long exp = OAUTH_STATE_EXP.remove(state);
                if (!"github".equals(OAUTH_STATES.remove(state)) || exp == null || System.currentTimeMillis() > exp || code.isEmpty()) {
                    ex.getResponseHeaders().set("Location", "/#/home?auth_error=github_state");
                    ex.sendResponseHeaders(302, -1); ex.close(); return;
                }
                String tokJson = httpFormPost("https://github.com/login/oauth/access_token",
                    "code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                        + "&client_id=" + URLEncoder.encode(envOrEmpty("INKFRAME_GITHUB_CLIENT_ID"), StandardCharsets.UTF_8)
                        + "&client_secret=" + URLEncoder.encode(envOrEmpty("INKFRAME_GITHUB_CLIENT_SECRET"), StandardCharsets.UTF_8),
                    "application/json");
                String accessToken = jsonStr(tokJson, "access_token");
                String infoJson = accessToken != null ? httpBearerGet("https://api.github.com/user", accessToken) : "";
                String login = jsonStr(infoJson, "login");
                String email = jsonStr(infoJson, "email");
                String name = jsonStr(infoJson, "name");
                if (email == null || email.isEmpty()) email = (login != null ? login : "reader") + "@users.noreply.github.com";
                Map<String, Object> user = findOrCreateSsoUser("github", email, name != null ? name : login);
                createSession(ex, ((Number) user.get("id")).longValue());
                LAST_ISSUED_RAW_TOKEN.remove();
                ex.getResponseHeaders().set("Location", "/#/profile?signed_in=github");
                ex.sendResponseHeaders(302, -1); ex.close(); return;
            }
            if (path.endsWith("/inkframe/auth/logout") && "POST".equalsIgnoreCase(method)) {
                String tok = extractSessionToken(ex);
                if (tok != null) {
                    SESSIONS_BY_HASH.remove(tokenDigest(tok));
                    saveAuthStoreToDisk();
                }
                clearSessionCookie(ex);
                sendJsonRaw(ex, 200, map("version", 2, "loggedOut", true), acceptsGzip(ex));
                return;
            }

            // === Recurring Membership & Billing Engine (Free / Plus / Atelier — NO Lifetime Offer) ===
            if (path.endsWith("/inkframe/billing/plans") && "GET".equalsIgnoreCase(method)) {
                String region = "IN".equalsIgnoreCase(q.get("region")) ? "IN" : "US";
                boolean student = "1".equals(q.get("student")) || "true".equalsIgnoreCase(q.get("student"));
                sendJsonRaw(ex, 200, map("version", 1, "region", region, "studentDiscount", student, "plans", buildPlanCatalog(region, student)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/billing/status") && "GET".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                sendJsonRaw(ex, 200, buildBillingStatusPayload(sess.userId), acceptsGzip(ex));
                return;
            }
            if ((path.endsWith("/inkframe/billing/checkout") || path.endsWith("/inkframe/billing/change")) && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                String plan = form.getOrDefault("plan", "plus").trim().toLowerCase(Locale.ROOT);
                String cycle = form.getOrDefault("cycle", "annual").trim().toLowerCase(Locale.ROOT);
                String region = "IN".equalsIgnoreCase(form.get("region")) ? "IN" : "US";
                if ("lifetime".equals(plan) || "lifetime".equals(cycle)) {
                    sendJsonRaw(ex, 400, map("error", "Lifetime plans are not offered. Choose Monthly or Annual recurring billing."), false);
                    return;
                }
                if (!Arrays.asList("free", "plus", "atelier").contains(plan)) {
                    sendJsonRaw(ex, 400, map("error", "Invalid plan. Choose free, plus, or atelier."), false);
                    return;
                }
                if (!"free".equals(plan) && !Arrays.asList("monthly", "annual").contains(cycle)) {
                    sendJsonRaw(ex, 400, map("error", "Billing cycle must be monthly or annual."), false);
                    return;
                }
                Map<String, Object> cur = getEffectiveMembership(sess.userId);
                boolean student = Boolean.TRUE.equals(cur.get("studentVerified"));
                boolean wantTrial = "1".equals(form.get("trial")) || "true".equalsIgnoreCase(form.get("trial"));
                boolean trialEligible = !Boolean.TRUE.equals(cur.get("trialUsed"));
                long now = System.currentTimeMillis();
                if ("free".equals(plan)) {
                    cur.put("plan", "free"); cur.put("cycle", "none"); cur.put("status", "active");
                    cur.put("cancelAtPeriodEnd", false); cur.put("periodEndMs", 0L); cur.put("updatedAt", nowIso());
                } else {
                    boolean in = "IN".equals(region);
                    String currency = in ? "INR" : "USD";
                    String rail = in ? (envOrEmpty("INKFRAME_RAZORPAY_KEY_ID").isEmpty() ? "razorpay_sandbox" : "razorpay")
                        : (envOrEmpty("INKFRAME_PADDLE_API_KEY").isEmpty() ? "paddle_sandbox" : "paddle");
                    int minor = "atelier".equals(plan)
                        ? ("annual".equals(cycle) ? (in ? (student ? 1249 : 2499) : (student ? 4950 : 9900)) : (in ? 299 : 1199))
                        : ("annual".equals(cycle) ? (in ? (student ? 599 : 1199) : (student ? 2450 : 4900)) : (in ? 149 : 599));
                    String label = in ? ("₹" + minor) : ("$" + String.format(Locale.US, "%.2f", minor / 100.0));
                    boolean startTrial = wantTrial && trialEligible && path.endsWith("/inkframe/billing/checkout");
                    long durationMs = startTrial ? 14L * 86_400_000L : ("annual".equals(cycle) ? 365L : 30L) * 86_400_000L;
                    cur.put("plan", plan); cur.put("cycle", cycle); cur.put("region", region);
                    cur.put("status", startTrial ? "trialing" : "active");
                    cur.put("rail", rail);
                    cur.put("periodStartMs", now); cur.put("periodEndMs", now + durationMs);
                    cur.put("cancelAtPeriodEnd", false); cur.put("trialUsed", true); cur.put("updatedAt", nowIso());
                    String desc = ("atelier".equals(plan) ? "Inkframe Atelier" : "Inkframe Plus")
                        + " (" + ("annual".equals(cycle) ? "Annual" : "Monthly") + (startTrial ? " · 14-Day Trial" : "") + (student && "annual".equals(cycle) ? " · Student 50%" : "") + ")";
                    INVOICES_BY_USER.computeIfAbsent(sess.userId, k -> new CopyOnWriteArrayList<>())
                        .add(0, buildInvoiceRecord(sess.userId, plan, cycle, region, startTrial ? 0 : (in ? minor * 100 : minor), currency, startTrial ? (in ? "₹0" : "$0.00") : label, rail, startTrial ? "trial" : "paid", desc));
                }
                saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, buildBillingStatusPayload(sess.userId), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/billing/cancel") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                Map<String, Object> cur = getEffectiveMembership(sess.userId);
                if (!"free".equals(String.valueOf(cur.get("plan")))) {
                    cur.put("cancelAtPeriodEnd", true);
                    cur.put("status", "canceling");
                    cur.put("updatedAt", nowIso());
                    saveAuthStoreToDisk();
                }
                sendJsonRaw(ex, 200, buildBillingStatusPayload(sess.userId), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/billing/resume") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                Map<String, Object> cur = getEffectiveMembership(sess.userId);
                if (!"free".equals(String.valueOf(cur.get("plan")))) {
                    cur.put("cancelAtPeriodEnd", false);
                    cur.put("status", "active");
                    cur.put("updatedAt", nowIso());
                    saveAuthStoreToDisk();
                }
                sendJsonRaw(ex, 200, buildBillingStatusPayload(sess.userId), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/billing/student-verify") && "POST".equalsIgnoreCase(method)) {
                SessionRecord sess = requireAuthSession(ex); if (sess == null) return;
                String email = form.getOrDefault("email", "").trim().toLowerCase(Locale.ROOT);
                boolean ok = email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") && ACADEMIC_DOMAINS.stream().anyMatch(email::endsWith);
                if (!ok) {
                    sendJsonRaw(ex, 400, map("error", "Use a valid academic email (.edu, .ac.in, .edu.in, .ac.uk, .edu.au)."), false);
                    return;
                }
                Map<String, Object> cur = getEffectiveMembership(sess.userId);
                cur.put("studentVerified", true);
                cur.put("studentEmail", email);
                cur.put("updatedAt", nowIso());
                saveAuthStoreToDisk();
                sendJsonRaw(ex, 200, buildBillingStatusPayload(sess.userId), acceptsGzip(ex));
                return;
            }

            // === Instagram-Style Community Profile & Direct Messages (Auth Required) ===
            if (path.endsWith("/inkframe/profile/me")) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                long myUid = authSess.userId;
                String myCsrf = authSess.csrfToken;
                {
                    List<Map<String, Object>> myPosts = new ArrayList<>();
                    List<Map<String, Object>> liked = new ArrayList<>();
                    List<Map<String, Object>> saved = new ArrayList<>();
                    for (Map<String, Object> p : POSTS) {
                        long pid = ((Number) p.get("id")).longValue();
                        long aid = ((Number) p.getOrDefault("authorId", 0L)).longValue();
                        if (aid == myUid && myPosts.size() < 30) myPosts.add(postCard(p));
                        if ((LIKED_POSTS.contains(pid) || Integer.valueOf(1).equals(p.get("vote"))) && liked.size() < 30) liked.add(postCard(p));
                        if (SAVED.contains(pid) && saved.size() < 30) saved.add(postCard(p));
                    }
                    List<Map<String, Object>> followers = new ArrayList<>();
                    List<Map<String, Object>> following = new ArrayList<>();
                    for (Map<String, Object> p : PEOPLE.values()) {
                        long id = ((Number) p.get("id")).longValue();
                        if (BLOCKED.contains(id)) continue;
                        if (MY_FOLLOWERS.contains(id)) followers.add(personRow(p));
                        if (Boolean.TRUE.equals(p.get("following"))) following.add(personRow(p));
                    }
                    List<Map<String, Object>> myClubs = new ArrayList<>();
                    for (Map<String, Object> c : CLUBS.values()) {
                        if (Boolean.TRUE.equals(c.get("member"))) myClubs.add(clubSummary(c));
                    }
                    sendJsonRaw(ex, 200, map(
                        "version", 2,
                        "id", myUid,
                        "avatarUrl", personAvatarUrl(myUid),
                        "postsCount", myPosts.size(),
                        "followersCount", followers.size(),
                        "followingCount", following.size(),
                        "likedCount", liked.size(),
                        "savedCount", saved.size(),
                        "clubsCount", myClubs.size(),
                        "unreadMessagesCount", totalUnreadDms(),
                        "followers", followers,
                        "following", following,
                        "clubs", myClubs,
                        "posts", myPosts,
                        "likedPosts", liked,
                        "savedPosts", saved,
                        "csrf", myCsrf
                    ), acceptsGzip(ex));
                }
                return;
            }
            if (path.endsWith("/inkframe/messages/send") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                Map<String, Object> me = USERS_BY_ID.get(authSess.userId);
                long peerId = safeLong(form.get("peerId"), -1L);
                String text = form.getOrDefault("text", "").trim();
                if (peerId <= 0 || !PEOPLE.containsKey(peerId)) {
                    sendJsonRaw(ex, 404, map("error", "recipient-not-found"), false);
                    return;
                }
                if (text.isEmpty()) {
                    sendJsonRaw(ex, 400, map("error", "Write a message first."), false);
                    return;
                }
                if (text.length() > 1000) text = text.substring(0, 1000);
                String authorName = String.valueOf(me != null ? me.getOrDefault("name", "Reader") : "Reader");
                String authorHandle = String.valueOf(me != null ? me.getOrDefault("handle", "reader") : "reader");
                Map<String, Object> msg = dmMessage(NEXT_DM_ID.incrementAndGet(), authSess.userId, authorName, authorHandle, text, nowIso());
                DIRECT_MESSAGES.computeIfAbsent(peerId, k -> new CopyOnWriteArrayList<>()).add(msg);
                DM_UNREAD.computeIfAbsent(peerId, k -> new AtomicInteger(0)).set(0);
                addMeLeaderboardXp(10);
                invalidateReadCache();
                Map<String, Object> enriched = new LinkedHashMap<>(msg);
                enriched.put("isMe", true);
                enriched.put("fromAvatarUrl", personAvatarUrl(authSess.userId));
                sendJsonRaw(ex, 200, map("version", 2, "sent", true, "message", enriched, "unreadMessagesCount", totalUnreadDms(), "csrf", authSess.csrfToken), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/messages/thread")) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                long peerId = safeLong(q.get("peerId"), 10L);
                Map<String, Object> peer = PEOPLE.get(peerId);
                if (peer == null) { sendJsonRaw(ex, 404, map("error", "reader-not-found"), false); return; }
                AtomicInteger unread = DM_UNREAD.get(peerId);
                if (unread != null && unread.getAndSet(0) > 0) invalidateReadCache();
                List<Map<String, Object>> rawMsgs = DIRECT_MESSAGES.getOrDefault(peerId, Collections.emptyList());
                List<Map<String, Object>> outMsgs = new ArrayList<>();
                for (Map<String, Object> m : rawMsgs) {
                    long fid = ((Number) m.getOrDefault("fromId", 1L)).longValue();
                    Map<String, Object> copy = new LinkedHashMap<>(m);
                    copy.put("isMe", fid == authSess.userId);
                    copy.put("fromAvatarUrl", personAvatarUrl(fid));
                    outMsgs.add(copy);
                }
                sendJsonRaw(ex, 200, map(
                    "version", 2,
                    "peer", personRow(peer),
                    "messages", outMsgs,
                    "unreadMessagesCount", totalUnreadDms(),
                    "csrf", authSess.csrfToken
                ), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/messages")) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                List<Map<String, Object>> peopleList = new ArrayList<>();
                for (Map<String, Object> p : PEOPLE.values()) {
                    long pid = ((Number) p.get("id")).longValue();
                    if (!BLOCKED.contains(pid)) peopleList.add(personRow(p));
                }
                sendJsonRaw(ex, 200, map(
                    "version", 2,
                    "threads", buildDmThreadList(),
                    "people", peopleList,
                    "unreadCount", totalUnreadDms(),
                    "csrf", authSess.csrfToken
                ), acceptsGzip(ex));
                return;
            }

            if (path.endsWith("/inkframe/profile/avatar")) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String key = "person:" + authSess.userId;
                if ("POST".equalsIgnoreCase(method)) {
                    String mode = form.getOrDefault("mode", "studio").trim().toLowerCase(Locale.ROOT);
                    if ("reset".equals(mode)) {
                        AVATAR_CUSTOM_BYTES.remove(key);
                        AVATAR_CUSTOM_MIME.remove(key);
                        setDefaultAvatarSpec(key, "amber", "reader", "glasses", "gold", "AR");
                    } else {
                        String bg = cleanToken(form.get("bg"), "amber");
                        String style = cleanToken(form.get("style"), "reader");
                        String accessory = cleanToken(form.get("accessory"), "none");
                        String ring = cleanToken(form.get("ring"), "gold");
                        String initials = cleanInitials(form.get("initials"), "AR");
                        setDefaultAvatarSpec(key, bg, style, accessory, ring, initials);
                        String photoData = form.getOrDefault("photoData", "").trim();
                        if (!photoData.isEmpty()) {
                            byte[] decoded = parseDataUrlImage(photoData);
                            if (decoded == null) {
                                sendJsonRaw(ex, 400, map("error", "Invalid or oversized avatar image (PNG/JPEG up to 512 KB)."), false);
                                return;
                            }
                            AVATAR_CUSTOM_BYTES.put(key, decoded);
                            AVATAR_CUSTOM_MIME.put(key, isPngBytes(decoded) ? "image/png" : "image/jpeg");
                        } else if ("studio".equals(mode)) {
                            AVATAR_CUSTOM_BYTES.remove(key);
                            AVATAR_CUSTOM_MIME.remove(key);
                        }
                    }
                    AVATAR_CACHE.remove(key);
                    int ver = bumpAvatarVersion(key);
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "saved", true, "avatarVersion", ver,
                        "avatarUrl", personAvatarUrl(1L), "spec", AVATAR_SPECS.get(key), "csrf", CSRF), acceptsGzip(ex));
                    return;
                }
                sendJsonRaw(ex, 200, map("version", 1, "avatarUrl", personAvatarUrl(1L),
                    "hasCustomImage", AVATAR_CUSTOM_BYTES.containsKey(key),
                    "spec", AVATAR_SPECS.getOrDefault(key, mapStr("bg", "amber", "style", "reader", "accessory", "glasses", "ring", "gold", "initials", "AR"))), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/clubs/avatar") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                int cid = safeInt(form.getOrDefault("clubId", form.get("id")), -1);
                Map<String, Object> club = CLUBS.get(cid);
                if (club == null) { sendJsonRaw(ex, 404, map("error", "club-not-found"), false); return; }
                String key = "club:" + cid;
                String bg = cleanToken(form.get("bg"), "indigo");
                String icon = cleanToken(form.get("icon"), "book");
                String ring = cleanToken(form.get("ring"), "minimal");
                String initials = cleanInitials(form.get("initials"), initialsOf(String.valueOf(club.get("name"))));
                setDefaultAvatarSpec(key, bg, icon, "none", ring, initials);
                String photoData = form.getOrDefault("photoData", "").trim();
                if (!photoData.isEmpty()) {
                    byte[] decoded = parseDataUrlImage(photoData);
                    if (decoded == null) {
                        sendJsonRaw(ex, 400, map("error", "Invalid or oversized club image (PNG/JPEG up to 512 KB)."), false);
                        return;
                    }
                    AVATAR_CUSTOM_BYTES.put(key, decoded);
                    AVATAR_CUSTOM_MIME.put(key, isPngBytes(decoded) ? "image/png" : "image/jpeg");
                } else if ("studio".equalsIgnoreCase(form.getOrDefault("mode", "studio"))) {
                    AVATAR_CUSTOM_BYTES.remove(key);
                    AVATAR_CUSTOM_MIME.remove(key);
                }
                AVATAR_CACHE.remove(key);
                bumpAvatarVersion(key);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "saved", true, "club", clubSummary(club), "csrf", CSRF), acceptsGzip(ex));
                return;
            }

            // === PROTOCOL 1: KOReader KoSync v1 ===
            if (path.equals("/users/create") || path.endsWith("/kosync/users/create")) {
                String u = jsonStr(rawBody, "username");
                String p = jsonStr(rawBody, "password");
                if (u != null && !u.isEmpty()) KOSYNC_USERS.put(u, p != null ? p : "");
                sendJsonRaw(ex, 201, map("username", u != null ? u : "alex_reader"), acceptsGzip(ex));
                return;
            }
            if (path.equals("/users/auth") || path.endsWith("/kosync/users/auth")) {
                sendJsonRaw(ex, 200, map("authorized", "OK"), acceptsGzip(ex));
                return;
            }
            if (path.equals("/syncs/progress") || path.endsWith("/kosync/syncs/progress")) {
                String doc = jsonStr(rawBody, "document");
                String prog = jsonStr(rawBody, "progress");
                double pct = jsonDouble(rawBody, "percentage", 0.0);
                String dev = jsonStr(rawBody, "device");
                String devId = jsonStr(rawBody, "device_id");
                if (doc == null || doc.isEmpty()) { sendJsonRaw(ex, 400, map("error", "missing-document"), false); return; }
                String existingTitle = SYNC_PROGRESS.containsKey(doc) ? String.valueOf(SYNC_PROGRESS.get(doc).get("title")) : doc;
                putSync(doc, existingTitle, pct, prog, dev != null ? dev : "KOReader Device", devId);
                sendJsonRaw(ex, 200, map("document", doc, "timestamp", SYNC_PROGRESS.get(doc).get("timestamp")), acceptsGzip(ex));
                return;
            }
            if (path.startsWith("/syncs/progress/") || path.contains("/kosync/syncs/progress/")) {
                String doc = URLDecoder.decode(path.substring(path.lastIndexOf('/') + 1), StandardCharsets.UTF_8);
                Map<String, Object> rec = SYNC_PROGRESS.get(doc);
                if (rec == null) { sendJsonRaw(ex, 200, map("document", doc, "percentage", 0.0, "progress", "", "device", "", "timestamp", 0), acceptsGzip(ex)); return; }
                Map<String, Object> out = new LinkedHashMap<>(rec);
                String prog = String.valueOf(out.getOrDefault("progress", ""));
                if (prog.endsWith("/body/p[1]")) {
                    out.put("progress", prog.substring(0, prog.length() - "/p[1]".length()));
                } else if (!prog.startsWith("/")) {
                    out.put("progress", String.valueOf(out.get("percentage")));
                }
                sendJsonRaw(ex, 200, out, acceptsGzip(ex));
                return;
            }

            // === PROTOCOL 2: Stock Kobo Nickel Sync API (Full Spec for Kobo Clara BW 4.45+ & All Kobo eReaders) ===
            if (path.startsWith("/kobo/")) {
                String afterKobo = path.substring("/kobo/".length());
                int slashIdx = afterKobo.indexOf('/');
                String token = slashIdx > 0 ? afterKobo.substring(0, slashIdx) : afterKobo;
                String subPath = slashIdx > 0 ? afterKobo.substring(slashIdx) : "/";
                String baseUrl = publicBaseUrl(ex);
                String koboBase = baseUrl + "/kobo/" + token;
                String ua = ex.getRequestHeaders().getFirst("User-Agent");
                if (!subPath.contains("/v1/analytics/event")) {
                    recordEreaderAccess(method, subPath, 200, ua);
                }

                if (subPath.startsWith("/download/")) {
                    String rest = subPath.substring("/download/".length());
                    String[] parts = rest.split("/", 2);
                    String uuid = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                    String reqName = parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                    boolean preferKobo = "kobo".equalsIgnoreCase(q.getOrDefault("variant", "")) || reqName.toLowerCase(Locale.ROOT).endsWith(".epub");
                    sendBookBinary(ex, uuid, reqName, "HEAD".equalsIgnoreCase(method), preferKobo);
                    return;
                }
                if (subPath.startsWith("/cover/")) {
                    String rest = subPath.substring("/cover/".length());
                    String uuid = URLDecoder.decode(rest.split("/", 2)[0], StandardCharsets.UTF_8);
                    sendBookCover(ex, uuid);
                    return;
                }
                if (subPath.contains("/v1/auth/device") || subPath.contains("/v1/auth/refresh")) {
                    sendJsonRaw(ex, 200, map(
                        "AccessToken", "inkframe-kobo-access-" + token,
                        "RefreshToken", "inkframe-kobo-refresh-" + token,
                        "TokenType", "Bearer",
                        "TrackingId", "00000000-0000-0000-0000-000000000001",
                        "UserKey", "inkframe-user-" + token
                    ), acceptsGzip(ex));
                    return;
                }
                if (subPath.contains("/v1/initialization")) {
                    Map<String, Object> resources = new LinkedHashMap<>();
                    resources.put("library_sync", koboBase + "/v1/library/sync");
                    resources.put("library_state", koboBase + "/v1/library/{Ids}/state");
                    resources.put("library_metadata", koboBase + "/v1/library/{Ids}/metadata");
                    resources.put("library_items", koboBase + "/v1/user/library");
                    resources.put("library_stack", koboBase + "/v1/library/stack");
                    resources.put("user_profile", koboBase + "/v1/user/profile");
                    resources.put("user_wishlist", koboBase + "/v1/user/wishlist");
                    resources.put("user_recommendations", koboBase + "/v1/user/recommendations");
                    resources.put("user_loyalty_benefits", koboBase + "/v1/user/loyalty/benefits");
                    resources.put("user_reviews", koboBase + "/v1/user/reviews");
                    resources.put("user_ratings", koboBase + "/v1/user/ratings");
                    resources.put("analytics_event", koboBase + "/v1/analytics/event");
                    resources.put("get_tests_request", koboBase + "/v1/analytics/gettests");
                    resources.put("notifications_registration_issue", koboBase + "/v1/notifications/register");
                    resources.put("image_host", koboBase);
                    resources.put("image_url_template", koboBase + "/cover/{ImageId}/{Width}/{Height}/false/image.jpg");
                    resources.put("image_url_quality_template", koboBase + "/cover/{ImageId}/{Width}/{Height}/{Quality}/{IsGreyscale}/image.jpg");
                    resources.put("oauth_host", "https://oauth.kobo.com");
                    resources.put("reading_services_host", baseUrl);
                    resources.put("store_host", "www.kobo.com");
                    resources.put("store_home", "www.kobo.com/{region}/{language}");
                    resources.put("eula_page", "https://www.kobo.com/termsofuse?style=onestore");
                    resources.put("privacy_page", "https://www.kobo.com/privacypolicy?style=onestore");
                    resources.put("dictionary_host", "https://ereaderfiles.kobo.com");
                    resources.put("userguide_host", "https://ereaderfiles.kobo.com");
                    sendJsonRaw(ex, 200, map("Resources", resources), acceptsGzip(ex));
                    return;
                }
                if (subPath.endsWith("/v1/library/sync")) {
                    long clientRev = parseKoboSyncTokenRev(ex);
                    long currentRev = EREADER_SYNC_REV.get();
                    List<Map<String, Object>> syncItems = new ArrayList<>();
                    for (Map<String, Object> book : EREADER_BOOKS) {
                        long bookRev = ((Number) book.getOrDefault("updatedRev", 1L)).longValue();
                        boolean removed = Boolean.TRUE.equals(book.get("removed"));
                        if (clientRev > 0 && bookRev <= clientRev) continue;
                        if (removed) {
                            if (clientRev > 0 && Boolean.TRUE.equals(book.get("deleteFromKobo"))) {
                                syncItems.add(map("ChangedEntitlement", map(
                                    "BookEntitlement", buildKoboEntitlement(book)
                                )));
                            }
                        } else if (isKoboSyncCompatible(book)) {
                            syncItems.add(map("NewEntitlement", map(
                                "BookEntitlement", buildKoboEntitlement(book),
                                "BookMetadata", buildKoboMetadata(book, baseUrl, token),
                                "ReadingState", buildKoboReadingState(book)
                            )));
                        }
                    }
                    ex.getResponseHeaders().set("X-Kobo-Sync", "done");
                    ex.getResponseHeaders().set("X-Kobo-SyncToken", encodeKoboSyncToken(currentRev));
                    recordEreaderAccess("SYNC", "clientRev=" + clientRev + " currentRev=" + currentRev + " sent=" + syncItems.size(), 200, ua);
                    sendJsonRaw(ex, 200, syncItems, acceptsGzip(ex));
                    return;
                }
                if (subPath.contains("/v1/library/") && subPath.endsWith("/metadata")) {
                    String seg = subPath.substring(subPath.indexOf("/v1/library/") + 12, subPath.lastIndexOf("/metadata"));
                    String uuid = URLDecoder.decode(seg, StandardCharsets.UTF_8);
                    Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(uuid);
                    if (book == null || Boolean.TRUE.equals(book.get("removed"))) {
                        sendJsonRaw(ex, 404, Collections.emptyList(), acceptsGzip(ex));
                        return;
                    }
                    sendJsonRaw(ex, 200, Collections.singletonList(buildKoboMetadata(book, baseUrl, token)), acceptsGzip(ex));
                    return;
                }
                if (subPath.contains("/v1/library/") && subPath.endsWith("/state")) {
                    String seg = subPath.substring(subPath.indexOf("/v1/library/") + 12, subPath.lastIndexOf("/state"));
                    String doc = URLDecoder.decode(seg, StandardCharsets.UTF_8);
                    Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(doc);
                    if ("PUT".equalsIgnoreCase(method)) {
                        double pctInt = jsonDouble(rawBody, "ProgressPercent", -1);
                        if (pctInt >= 0) {
                            String existingTitle = book != null ? String.valueOf(book.get("title"))
                                : (SYNC_PROGRESS.containsKey(doc) ? String.valueOf(SYNC_PROGRESS.get(doc).get("title")) : doc);
                            putSync(doc, existingTitle, pctInt / 100.0, "Kobo Bookmark " + (int) pctInt + "%", "Kobo Clara BW (Nickel)", "kobo-nickel");
                        }
                        sendJsonRaw(ex, 200, map("RequestResult", "Success", "UpdateResults",
                            Collections.singletonList(map("EntitlementId", doc, "CurrentBookmarkResult", map("Result", "Success"), "StatusInfoResult", map("Result", "Success")))), acceptsGzip(ex));
                        return;
                    }
                    if (book != null) {
                        sendJsonRaw(ex, 200, Collections.singletonList(buildKoboReadingState(book)), acceptsGzip(ex));
                        return;
                    }
                    Map<String, Object> rec = SYNC_PROGRESS.get(doc);
                    int pctInt = rec != null ? (int) Math.round(((Number) rec.get("percentage")).doubleValue() * 100) : 0;
                    sendJsonRaw(ex, 200, Collections.singletonList(map(
                        "EntitlementId", doc,
                        "StatusInfo", map("Status", pctInt >= 99 ? "Finished" : (pctInt > 0 ? "Reading" : "ReadyToRead")),
                        "CurrentBookmark", map("ProgressPercent", pctInt, "Location", map("Value", rec != null ? rec.get("progress") : ""))
                    )), acceptsGzip(ex));
                    return;
                }
                if (subPath.startsWith("/v1/library/") && "DELETE".equalsIgnoreCase(method)) {
                    String uuid = URLDecoder.decode(subPath.substring("/v1/library/".length()).split("/", 2)[0], StandardCharsets.UTF_8);
                    Map<String, Object> book = EREADER_BOOKS_BY_UUID.get(uuid);
                    if (book != null) {
                        book.put("removed", true);
                        book.put("deleteFromKobo", true);
                        book.put("updatedRev", EREADER_SYNC_REV.incrementAndGet());
                        book.put("updatedAt", nowIso());
                    }
                    ex.sendResponseHeaders(204, -1);
                    ex.close();
                    return;
                }
                if (subPath.contains("/v1/analytics/event")) {
                    sendJsonRaw(ex, 200, map("Result", "Success"), acceptsGzip(ex));
                    return;
                }
                if (subPath.contains("/v1/analytics/gettests")) {
                    sendJsonRaw(ex, 200, map("Result", "Success", "TestKey", "", "Tests", Collections.emptyMap()), acceptsGzip(ex));
                    return;
                }
                if (subPath.contains("/v1/user/profile")) {
                    sendJsonRaw(ex, 200, map("UserId", "alex_reader", "UserDisplayName", "Alex Reader"), acceptsGzip(ex));
                    return;
                }
                if (subPath.contains("/v1/user/loyalty/benefits")) {
                    sendJsonRaw(ex, 200, map("Benefits", Collections.emptyMap()), acceptsGzip(ex));
                    return;
                }
                if (subPath.contains("/v1/deals") || subPath.contains("/v1/library/tags") || subPath.contains("/v1/user/wishlist") || subPath.contains("/v1/user/recommendations")) {
                    sendJsonRaw(ex, 200, Collections.emptyList(), acceptsGzip(ex));
                    return;
                }
                sendJsonRaw(ex, 200, Collections.emptyMap(), acceptsGzip(ex));
                return;
            }

            // === PROTOCOL 3: InkFrame Native Cross-Device Sync API ===
            if (path.endsWith("/inkframe/sync/progress")) {
                if ("POST".equalsIgnoreCase(method)) {
                    String doc = form.getOrDefault("document", "").trim();
                    String title = form.getOrDefault("title", doc).trim();
                    double pct = safeDouble(form.get("percentage"), 0.0);
                    String loc = form.getOrDefault("locator", "");
                    String dev = form.getOrDefault("device", "InkFrame Android");
                    if (doc.isEmpty()) { sendJsonRaw(ex, 400, map("error", "invalid-document"), false); return; }
                    putSync(doc, title, pct, loc, dev, "inkframe-client");
                    sendJsonRaw(ex, 200, map("version", 1, "record", SYNC_PROGRESS.get(doc)), acceptsGzip(ex));
                    return;
                }
                String doc = q.get("document");
                if (doc != null && !doc.isEmpty()) {
                    sendJsonRaw(ex, 200, map("version", 1, "record", SYNC_PROGRESS.get(doc)), acceptsGzip(ex));
                    return;
                }
                sendJsonRaw(ex, 200, map("version", 1, "records", new ArrayList<>(SYNC_PROGRESS.values()),
                    "kosyncPath", "/syncs/progress", "koboToken", "inkframe-sync-token"), acceptsGzip(ex));
                return;
            }

            if (path.equals("/") && webRootDir != null) {
                if (tryServeStaticWeb(ex, "/", "HEAD".equalsIgnoreCase(method))) return;
            }
            if (path.equals("/") || path.equals("/index.php")) {
                sendHtml(ex, 200, "<!doctype html><html><body style='font-family:sans-serif;padding:24px;background:#0e1113;color:#f1f5f9'><h2>InkFrame Community</h2><p>Signed in as <b>Alex Reader (@alex_reader)</b>. Press Back to enter the native Community tabs!</p></body></html>");
                return;
            }

            // === WRITES (invalidate versioned read cache immediately) ===
            if (path.endsWith("/inkframe/challenges/create") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String title = form.getOrDefault("title", "").trim();
                String subtitle = form.getOrDefault("subtitle", "").trim();
                String unit = form.getOrDefault("unit", "sessions").trim();
                int myGoal = Math.max(1, Math.min(365, safeInt(form.get("myGoal"), 5)));
                int comGoal = Math.max(myGoal * 5, Math.min(100000, safeInt(form.get("communityGoal"), myGoal * 20)));
                int xpReward = Math.max(50, Math.min(500, safeInt(form.get("xpReward"), 150)));
                if (title.length() < 3) { sendJsonRaw(ex, 400, map("error", "Challenge title must be at least 3 characters."), false); return; }
                if (title.length() > 80) title = title.substring(0, 80);
                if (subtitle.isEmpty()) subtitle = "Community-created weekly reading goal.";
                if (subtitle.length() > 180) subtitle = subtitle.substring(0, 180);
                if (unit.isEmpty() || unit.length() > 24) unit = "sessions";
                String cid = "ch-user-" + System.currentTimeMillis();
                addChallenge(cid, title, subtitle, unit, 0, comGoal, 0, myGoal, 1, true, xpReward, "Creator");
                addMeLeaderboardXp(30);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "created", true, "challenge", CHALLENGES_BY_ID.get(cid), "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/challenges/join") && "POST".equalsIgnoreCase(method)) {
                String cid = form.getOrDefault("id", "");
                Map<String, Object> ch = CHALLENGES_BY_ID.get(cid);
                if (ch == null) { sendJsonRaw(ex, 404, map("error", "challenge-not-found"), false); return; }
                boolean wantJoin = !"0".equals(form.get("join"));
                synchronized (ch) {
                    boolean wasJoined = Boolean.TRUE.equals(ch.get("joined"));
                    if (wantJoin != wasJoined) {
                        ch.put("joined", wantJoin);
                        int p = ((Number) ch.get("participants")).intValue();
                        ch.put("participants", Math.max(0, p + (wantJoin ? 1 : -1)));
                    }
                }
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "challenge", ch), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/challenges/checkin") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String cid = form.getOrDefault("id", "");
                Map<String, Object> ch = CHALLENGES_BY_ID.get(cid);
                if (ch == null) { sendJsonRaw(ex, 404, map("error", "challenge-not-found"), false); return; }
                boolean completedNow = false;
                int xpAwarded = 35;
                synchronized (ch) {
                    if (!Boolean.TRUE.equals(ch.get("joined"))) {
                        ch.put("joined", true);
                        ch.put("participants", ((Number) ch.get("participants")).intValue() + 1);
                    }
                    int cur = ((Number) ch.get("myProgress")).intValue();
                    int goal = ((Number) ch.get("myGoal")).intValue();
                    if (cur < goal) {
                        ch.put("myProgress", cur + 1);
                        ch.put("communityProgress", ((Number) ch.get("communityProgress")).intValue() + 1);
                        if (cur + 1 >= goal) {
                            completedNow = true;
                            xpAwarded = ((Number) ch.get("xpReward")).intValue();
                        }
                    } else {
                        xpAwarded = 15;
                    }
                }
                addMeLeaderboardXp(xpAwarded);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "challenge", ch, "completedNow", completedNow, "xpAwarded", xpAwarded), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/prompt/answer") && "POST".equalsIgnoreCase(method)) {
                String text = form.getOrDefault("text", "").trim();
                if (text.isEmpty()) { sendJsonRaw(ex, 400, map("error", "empty-answer"), false); return; }
                int cid = safeInt(form.get("club"), ((Number) DAILY_PROMPT.getOrDefault("clubId", 2)).intValue());
                String clubName = CLUBS.containsKey(cid) ? CLUBS.get(cid).get("name").toString() : String.valueOf(DAILY_PROMPT.getOrDefault("club", "Community"));
                String authorName = form.getOrDefault("author", "Alex Reader").trim();
                if (authorName.isEmpty()) authorName = "Alex Reader";
                String authorHandle = form.getOrDefault("handle", authorName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_")).trim();
                if (authorHandle.isEmpty()) authorHandle = "alex_reader";
                long pid = NEXT_POST_ID.incrementAndGet();
                Map<String, Object> created = new ConcurrentHashMap<>();
                created.put("id", pid); created.put("clubId", cid); created.put("club", clubName);
                created.put("authorId", 1L); created.put("author", authorName); created.put("handle", authorHandle);
                created.put("flair", "Daily Prompt");
                created.put("createdAt", nowIso());
                created.put("title", String.valueOf(DAILY_PROMPT.getOrDefault("question", "Today's Question")));
                created.put("text", text);
                created.put("likes", 1); created.put("score", 1); created.put("vote", 1); created.put("liked", true);
                created.put("spoiler", false); created.put("membersOnly", false);
                created.put("url", "/content/perma?id=" + pid);
                POSTS_BY_ID.put(pid, created);
                POSTS.add(0, created);
                int answers;
                synchronized (DAILY_PROMPT) {
                    answers = ((Number) DAILY_PROMPT.getOrDefault("answersCount", 18)).intValue() + 1;
                    DAILY_PROMPT.put("answersCount", answers);
                    DAILY_PROMPT.put("answeredByMe", true);
                }
                addMeLeaderboardXp(40);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "created", true, "id", pid, "answersCount", answers, "xpAwarded", 40, "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/leaderboard/sync") && "POST".equalsIgnoreCase(method)) {
                String name = form.getOrDefault("name", "").trim();
                String handle = form.getOrDefault("handle", "").trim();
                String rankTitle = form.getOrDefault("rankTitle", "").trim();
                int level = Math.max(1, Math.min(10, safeInt(form.get("level"), 1)));
                int xp = Math.max(0, safeInt(form.get("xp"), 0));
                int streakDays = Math.max(0, safeInt(form.get("streakDays"), 0));
                int badges = Math.max(0, safeInt(form.get("badgesCount"), 0));
                for (Map<String, Object> row : LEADERBOARD) {
                    if (Boolean.TRUE.equals(row.get("isMe"))) {
                        synchronized (row) {
                            if (!name.isEmpty()) row.put("name", name.length() > 40 ? name.substring(0, 40) : name);
                            if (!handle.isEmpty()) row.put("handle", handle.length() > 32 ? handle.substring(0, 32) : handle);
                            if (!rankTitle.isEmpty()) row.put("rankTitle", rankTitle.length() > 40 ? rankTitle.substring(0, 40) : rankTitle);
                            row.put("level", level);
                            row.put("weeklyXp", Math.max(((Number) row.get("weeklyXp")).intValue(), xp));
                            row.put("streakDays", streakDays);
                            row.put("badgesCount", badges);
                        }
                        break;
                    }
                }
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "synced", true), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/challenges")) {
                serveCachedJson(ex, "challenges", () -> {
                    List<Map<String, Object>> board = new ArrayList<>();
                    for (Map<String, Object> raw : LEADERBOARD) {
                        Map<String, Object> row = new LinkedHashMap<>(raw);
                        long pid = ((Number) row.getOrDefault("id", 1L)).longValue();
                        row.put("avatarUrl", personAvatarUrl(pid));
                        row.put("isCurrentUser", Boolean.TRUE.equals(row.get("isMe")));
                        row.put("xp", row.get("weeklyXp"));
                        board.add(row);
                    }
                    board.sort((a, b) -> Integer.compare(((Number) b.get("weeklyXp")).intValue(), ((Number) a.get("weeklyXp")).intValue()));
                    return map("version", 1, "dailyPrompt", new LinkedHashMap<>(DAILY_PROMPT),
                        "challenges", new ArrayList<>(CHALLENGES), "leaderboard", board, "csrf", CSRF);
                });
                return;
            }
            if (path.endsWith("/inkframe/buddy-read")) {
                if ("POST".equalsIgnoreCase(method)) { SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return; }
                long pid = safeLong(form.get("id"), 28L);
                Map<String, Object> br = BUDDY_READS.get(pid);
                if (br != null) {
                    synchronized (br) {
                        if (form.containsKey("join")) {
                            boolean wantJoin = "1".equals(form.get("join"));
                            boolean wasJoined = Boolean.TRUE.equals(br.get("joined"));
                            if (wantJoin != wasJoined) {
                                br.put("joined", wantJoin);
                                int count = ((Number) br.get("participants")).intValue();
                                br.put("participants", Math.max(0, count + (wantJoin ? 1 : -1)));
                            }
                        }
                        if (form.containsKey("chapter")) {
                            int total = ((Number) br.get("totalChapters")).intValue();
                            int ch = Math.max(0, Math.min(total, safeInt(form.get("chapter"), 0)));
                            br.put("myChapter", ch);
                        }
                        String noteText = form.getOrDefault("note", "").trim();
                        if (!noteText.isEmpty()) {
                            int noteCh = Math.max(1, ((Number) br.get("myChapter")).intValue());
                            String noteAuthor = form.getOrDefault("author", "Alex Reader").trim();
                            if (noteAuthor.isEmpty() || noteAuthor.length() > 40) noteAuthor = "Alex Reader";
                            String noteHandle = form.getOrDefault("handle", noteAuthor.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_")).trim();
                            if (noteHandle.isEmpty()) noteHandle = "alex_reader";
                            @SuppressWarnings("unchecked")
                            List<Map<String, Object>> notes = (List<Map<String, Object>>) br.get("chapterNotes");
                            if (notes != null) {
                                notes.add(0, map("author", noteAuthor, "handle", noteHandle, "chapter", noteCh,
                                    "text", noteText.length() > 360 ? noteText.substring(0, 360) : noteText));
                            }
                            addMeLeaderboardXp(25);
                        }
                    }
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "buddyRead", br), acceptsGzip(ex));
                    return;
                }
                sendJsonRaw(ex, 404, map("error", "buddy-read-not-found"), false);
                return;
            }
            if (path.endsWith("/inkframe/poll")) {
                long pid = safeLong(form.get("id"), 35L);
                int optionId = safeInt(form.get("option"), 1);
                Map<String, Object> poll = POLLS.get(pid);
                if (poll != null) {
                    synchronized (poll) {
                        int prev = ((Number) poll.get("myVote")).intValue();
                        @SuppressWarnings("unchecked")
                        List<Map<String, Object>> opts = (List<Map<String, Object>>) poll.get("options");
                        for (Map<String, Object> o : opts) {
                            int oid = ((Number) o.get("id")).intValue();
                            int v = ((Number) o.get("votes")).intValue();
                            if (oid == prev) o.put("votes", Math.max(0, v - 1));
                            if (oid == optionId && prev != optionId) o.put("votes", v + 1);
                        }
                        poll.put("myVote", prev == optionId ? 0 : optionId);
                    }
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "poll", poll), acceptsGzip(ex));
                    return;
                }
                sendJsonRaw(ex, 404, map("error", "poll-not-found"), false);
                return;
            }
            if (path.endsWith("/inkframe/emoji")) {
                long pid = safeLong(form.get("id"), 35L);
                String emoji = form.getOrDefault("emoji", "🔥");
                Map<String, Integer> counts = EMOJIS.computeIfAbsent(pid, k -> new ConcurrentHashMap<>());
                Set<String> mine = MY_EMOJIS.computeIfAbsent(pid, k -> ConcurrentHashMap.newKeySet());
                synchronized (counts) {
                    if (mine.contains(emoji)) {
                        mine.remove(emoji);
                        counts.put(emoji, Math.max(0, counts.getOrDefault(emoji, 1) - 1));
                    } else {
                        mine.add(emoji);
                        counts.put(emoji, counts.getOrDefault(emoji, 0) + 1);
                    }
                }
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "emojis", counts, "myEmojis", new ArrayList<>(mine)), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/clubs/join-code") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String code = form.getOrDefault("code", "").trim().toUpperCase(Locale.ROOT);
                if (code.isEmpty()) { sendJsonRaw(ex, 400, map("error", "Enter a club invite code."), false); return; }
                Map<String, Object> matched = null;
                for (Map<String, Object> c : CLUBS.values()) {
                    if (code.equalsIgnoreCase(String.valueOf(c.get("inviteCode")))) { matched = c; break; }
                }
                if (matched == null) { sendJsonRaw(ex, 404, map("error", "No club matches invite code " + code + "."), false); return; }
                int cid = ((Number) matched.get("id")).intValue();
                synchronized (matched) {
                    matched.put("member", true);
                    Set<Long> mems = CLUB_MEMBER_IDS.computeIfAbsent(cid, k -> ConcurrentHashMap.newKeySet());
                    mems.add(1L);
                    matched.put("membersCount", mems.size());
                }
                addMeLeaderboardXp(20);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "joined", true, "club", clubSummary(matched), "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/clubs/invites/respond") && "POST".equalsIgnoreCase(method)) {
                long invId = safeLong(form.get("id"), -1L);
                String decision = form.getOrDefault("decision", "accept").trim().toLowerCase(Locale.ROOT);
                Map<String, Object> inv = null;
                for (Map<String, Object> item : CLUB_INVITES) {
                    if (Objects.equals(item.get("id"), invId)) { inv = item; break; }
                }
                if (inv == null) { sendJsonRaw(ex, 404, map("error", "invite-not-found"), false); return; }
                boolean accept = "accept".equals(decision);
                inv.put("status", accept ? "accepted" : "declined");
                int cid = ((Number) inv.get("clubId")).intValue();
                Map<String, Object> club = CLUBS.get(cid);
                if (accept && club != null) {
                    synchronized (club) {
                        club.put("member", true);
                        Set<Long> mems = CLUB_MEMBER_IDS.computeIfAbsent(cid, k -> ConcurrentHashMap.newKeySet());
                        mems.add(1L);
                        club.put("membersCount", mems.size());
                    }
                    addMeLeaderboardXp(20);
                }
                for (Map<String, Object> n : INBOX) {
                    if (Objects.equals(n.get("inviteId"), invId)) n.put("seen", true);
                }
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "decision", accept ? "accepted" : "declined",
                    "club", club != null ? clubSummary(club) : null, "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/clubs/invites")) {
                serveCachedJson(ex, "club-invites", () -> map("version", 1, "invites", new ArrayList<>(CLUB_INVITES), "csrf", CSRF));
                return;
            }
            if (path.endsWith("/inkframe/clubs/invite") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                int cid = safeInt(form.getOrDefault("clubId", form.get("id")), -1);
                Map<String, Object> club = CLUBS.get(cid);
                if (club == null) { sendJsonRaw(ex, 404, map("error", "club-not-found"), false); return; }
                long personId = safeLong(form.get("personId"), -1L);
                String recipient = form.getOrDefault("recipient", "").trim();
                String inviter = form.getOrDefault("inviter", "Alex Reader").trim();
                if (inviter.isEmpty()) inviter = "Alex Reader";
                String targetName = recipient;
                if (personId > 0 && PEOPLE.containsKey(personId)) {
                    targetName = String.valueOf(PEOPLE.get(personId).get("name"));
                    // Add invited person to pending or member list so club feels alive
                    Set<Long> mems = CLUB_MEMBER_IDS.computeIfAbsent(cid, k -> ConcurrentHashMap.newKeySet());
                    mems.add(personId);
                    club.put("membersCount", mems.size());
                }
                if (targetName.isEmpty()) targetName = "Guest Reader";
                long invId = NEXT_INVITE_ID.incrementAndGet();
                String code = String.valueOf(club.get("inviteCode"));
                String clubName = String.valueOf(club.get("name"));
                Map<String, Object> inv = new ConcurrentHashMap<>();
                inv.put("id", invId);
                inv.put("clubId", cid);
                inv.put("clubName", clubName);
                inv.put("code", code);
                inv.put("invitedPersonId", personId > 0 ? personId : 0L);
                inv.put("invitedName", targetName);
                inv.put("invitedBy", inviter);
                inv.put("status", "pending");
                inv.put("createdAt", nowIso());
                CLUB_INVITES.add(0, inv);

                Map<String, Object> notif = inbox(NEXT_INBOX_ID.incrementAndGet(),
                    "Club invite sent · c/" + clubName,
                    inviter + " invited " + targetName + " (Code: " + code + ")",
                    false, nowIso(), null, null);
                notif.put("kind", "club-invite");
                notif.put("inviteId", invId);
                notif.put("clubId", cid);
                notif.put("inviteCode", code);
                INBOX.add(0, notif);
                addMeLeaderboardXp(15);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "invited", true, "invite", inv, "inviteCode", code, "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/membership/applications")) {
                int cid = safeInt(q.getOrDefault("id", form.get("id")), 1);
                List<Map<String, Object>> apps = CLUB_APPLICATIONS.computeIfAbsent(cid, k -> new CopyOnWriteArrayList<>());
                if ("POST".equalsIgnoreCase(method)) {
                    long appId = safeLong(form.get("application"), -1L);
                    String decision = form.getOrDefault("decision", "approve").trim().toLowerCase(Locale.ROOT);
                    Map<String, Object> found = null;
                    for (Map<String, Object> a : apps) {
                        if (Objects.equals(a.get("id"), appId)) { found = a; break; }
                    }
                    if (found != null) {
                        apps.remove(found);
                        Map<String, Object> club = CLUBS.get(cid);
                        if ("approve".equals(decision) && club != null) {
                            long uid = safeLong(String.valueOf(found.getOrDefault("userId", "1")), 1L);
                            Set<Long> mems = CLUB_MEMBER_IDS.computeIfAbsent(cid, k -> ConcurrentHashMap.newKeySet());
                            mems.add(uid);
                            if (uid == 1L) club.put("member", true);
                            club.put("membersCount", mems.size());
                            INBOX.add(0, inbox(NEXT_INBOX_ID.incrementAndGet(),
                                "Membership approved · c/" + club.get("name"),
                                found.get("name") + " joined c/" + club.get("name"),
                                false, nowIso(), null, null));
                        }
                        invalidateReadCache();
                    }
                    sendJsonRaw(ex, 200, map("version", 1, "decision", decision, "clubId", cid, "csrf", CSRF), acceptsGzip(ex));
                    return;
                }
                serveCachedJson(ex, "apps:" + cid, () -> map("version", 1, "applications", new ArrayList<>(apps), "next", null, "csrf", CSRF));
                return;
            }
            if (path.endsWith("/inkframe/membership")) {
                int cid = safeInt(form.get("id"), 1);
                String action = form.getOrDefault("action", "").trim().toLowerCase(Locale.ROOT);
                boolean wantJoin = "1".equals(form.get("member")) || "join".equals(action) || "apply".equals(action);
                Map<String, Object> club = CLUBS.get(cid);
                boolean memberNow = false;
                boolean appPending = false;
                if (club != null) {
                    boolean inviteOnly = Boolean.TRUE.equals(club.get("inviteOnly"));
                    boolean owner = Boolean.TRUE.equals(club.get("owner"));
                    boolean alreadyMember = Boolean.TRUE.equals(club.get("member"));
                    if (wantJoin && inviteOnly && !owner && !alreadyMember) {
                        String applicant = form.getOrDefault("author", "Alex Reader").trim();
                        if (applicant.isEmpty()) applicant = "Alex Reader";
                        String msg = form.getOrDefault("message", "Would love to join this reading club!").trim();
                        List<Map<String, Object>> apps = CLUB_APPLICATIONS.computeIfAbsent(cid, k -> new CopyOnWriteArrayList<>());
                        long aid = NEXT_APP_ID.incrementAndGet();
                        apps.add(0, map("id", aid, "userId", 1L, "name", applicant, "message", msg, "createdAt", nowIso()));
                        appPending = true;
                        memberNow = false;
                    } else {
                        synchronized (club) {
                            club.put("member", wantJoin);
                            Set<Long> mems = CLUB_MEMBER_IDS.computeIfAbsent(cid, k -> ConcurrentHashMap.newKeySet());
                            if (wantJoin) mems.add(1L); else mems.remove(1L);
                            club.put("membersCount", mems.size());
                            memberNow = wantJoin;
                        }
                    }
                }
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "member", memberNow, "applicationPending", appPending, "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/watch")) {
                long pid = safeLong(form.get("id"), -1L);
                boolean watching = "1".equals(form.get("watch"));
                if (pid > 0) {
                    if (watching) WATCHING_POSTS.add(pid); else WATCHING_POSTS.remove(pid);
                    invalidateReadCache();
                }
                sendJsonRaw(ex, 200, map("version", 1, "watching", watching), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/reports") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                long pid = safeLong(form.get("id"), -1L);
                long rid = safeLong(form.get("reply"), -1L);
                String reason = form.getOrDefault("reason", "spam_or_offtopic").trim();
                String note = form.getOrDefault("note", "").trim();
                REPORTS.add(map("postId", pid, "replyId", rid, "reason", reason, "note", note, "createdAt", nowIso()));
                sendJsonRaw(ex, 200, map("version", 1, "reported", true, "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/posts/delete") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                long pid = safeLong(form.get("id"), -1L);
                Map<String, Object> p = POSTS_BY_ID.get(pid);
                if (p == null) { sendJsonRaw(ex, 404, map("error", "post-not-found"), false); return; }
                long authorId = ((Number) p.getOrDefault("authorId", 0L)).longValue();
                if (authorId != authSess.userId) { sendJsonRaw(ex, 403, map("error", "You can only delete your own posts."), false); return; }
                POSTS_BY_ID.remove(pid);
                POSTS.removeIf(item -> Objects.equals(item.get("id"), pid));
                POLLS.remove(pid);
                BUDDY_READS.remove(pid);
                SAVED.remove(pid);
                REPLIES.remove(pid);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "deleted", true, "id", pid), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/reactions")) {
                if ("POST".equalsIgnoreCase(method)) { SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return; }
                long pid = safeLong(form.get("id"), 35L);
                long rid = safeLong(form.get("reply"), -1L);
                String rawVote = form.containsKey("vote") ? form.get("vote") : form.getOrDefault("liked", "1");
                int dir = Math.max(-1, Math.min(1, safeInt(rawVote, 1)));
                if (rid > 0) {
                    List<Map<String, Object>> reps = REPLIES.getOrDefault(pid, Collections.emptyList());
                    for (Map<String, Object> r : reps) {
                        if (Objects.equals(r.get("id"), rid)) {
                            synchronized (r) {
                                int base = ((Number) r.getOrDefault("likes", 1)).intValue();
                                r.put("vote", dir);
                                r.put("liked", dir == 1);
                                r.put("score", base + dir);
                            }
                            invalidateReadCache();
                            sendJsonRaw(ex, 200, map("version", 1, "likes", ((Number) r.get("likes")).intValue() + (dir == 1 ? 1 : 0),
                                "score", r.get("score"), "vote", dir, "liked", dir == 1), acceptsGzip(ex));
                            return;
                        }
                    }
                }
                Map<String, Object> p = POSTS_BY_ID.get(pid);
                if (p != null) {
                    int base = ((Number) p.get("likes")).intValue();
                    p.put("vote", dir); p.put("liked", dir == 1); p.put("score", base + dir);
                    if (dir == 1) LIKED_POSTS.add(pid); else LIKED_POSTS.remove(pid);
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "likes", base + (dir == 1 ? 1 : 0), "score", base + dir, "vote", dir, "liked", dir == 1), acceptsGzip(ex));
                    return;
                }
                sendJsonRaw(ex, 200, map("version", 1, "likes", 1, "score", 1, "vote", dir, "liked", dir == 1), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/publishing")) {
                if ("POST".equalsIgnoreCase(method)) { SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return; }
                int cid = safeInt(form.get("club"), 1);
                String title = form.getOrDefault("title", "New discussion").trim();
                String msg = form.getOrDefault("text", form.getOrDefault("message", "")).trim();
                if (title.isEmpty()) title = "New discussion";
                String clubName = CLUBS.containsKey(cid) ? CLUBS.get(cid).get("name").toString() : "Comics & Manga";
                long pid = NEXT_POST_ID.incrementAndGet();
                Map<String, Object> created = new ConcurrentHashMap<>();
                String flair = form.getOrDefault("flair", "Discussion").trim();
                if (flair.isEmpty() || flair.length() > 28) flair = "Discussion";
                String authorName = form.getOrDefault("author", "Alex Reader").trim();
                if (authorName.isEmpty() || authorName.length() > 40) authorName = "Alex Reader";
                String authorHandle = form.getOrDefault("handle", authorName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_")).trim();
                if (authorHandle.isEmpty()) authorHandle = "alex_reader";
                created.put("id", pid); created.put("clubId", cid); created.put("club", clubName);
                created.put("authorId", 1L); created.put("author", authorName); created.put("handle", authorHandle);
                created.put("flair", flair); created.put("title", title); created.put("text", msg);
                created.put("likes", 1); created.put("score", 1); created.put("vote", 1); created.put("liked", true);
                created.put("spoiler", "1".equals(form.get("spoiler"))); created.put("membersOnly", "members".equals(form.get("audience")));
                created.put("createdAt", nowIso());
                created.put("url", "/content/perma?id=" + pid);

                // Optional Poll attachment created by user
                String pollQ = form.getOrDefault("pollQuestion", "").trim();
                String pollOptsRaw = form.getOrDefault("pollOptions", "").trim();
                if (!pollQ.isEmpty() && !pollOptsRaw.isEmpty()) {
                    List<String> labels = new ArrayList<>();
                    for (String part : pollOptsRaw.split("\\|\\||\\r?\\n")) {
                        String trimmed = part.trim();
                        if (!trimmed.isEmpty() && labels.size() < 6) labels.add(trimmed.length() > 80 ? trimmed.substring(0, 80) : trimmed);
                    }
                    if (labels.size() >= 2) {
                        int[] zeros = new int[labels.size()];
                        addPoll(pid, pollQ.length() > 120 ? pollQ.substring(0, 120) : pollQ, labels, zeros);
                        if ("Discussion".equals(flair)) created.put("flair", "Poll");
                    }
                }

                // Optional Buddy Read attachment created by user
                String brBook = form.getOrDefault("buddyBook", "").trim();
                if (!brBook.isEmpty()) {
                    int totalCh = Math.max(1, Math.min(200, safeInt(form.get("buddyTotalChapters"), 12)));
                    int targetCh = Math.max(1, Math.min(totalCh, safeInt(form.get("buddyTargetChapter"), Math.max(1, totalCh / 2))));
                    String milestone = form.getOrDefault("buddyMilestoneNote", "").trim();
                    if (milestone.isEmpty()) milestone = "Milestone Ch. " + targetCh + " unlocked! Share your spoiler-safe thoughts below.";
                    Map<String, Object> br = new ConcurrentHashMap<>();
                    br.put("bookTitle", brBook.length() > 100 ? brBook.substring(0, 100) : brBook);
                    br.put("totalChapters", totalCh);
                    br.put("targetChapter", targetCh);
                    br.put("participants", 1);
                    br.put("joined", true);
                    br.put("myChapter", 1);
                    br.put("milestoneNote", milestone.length() > 240 ? milestone.substring(0, 240) : milestone);
                    br.put("chapterNotes", new CopyOnWriteArrayList<Map<String, Object>>());
                    BUDDY_READS.put(pid, br);
                    if ("Discussion".equals(flair)) created.put("flair", "Buddy Read");
                }

                POSTS_BY_ID.put(pid, created);
                POSTS.add(0, created);
                addMeLeaderboardXp(30);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "created", true, "id", pid, "post", postCard(created), "csrf", CSRF), acceptsGzip(ex));
                return;
            }

            // === HIGH-TRAFFIC VERSIONED READ ENDPOINTS (GZIP + ETag 304 + Memory Cache) ===
            if (path.endsWith("/inkframe/feed")) {
                String sort = q.getOrDefault("sort", "new");
                Long before = q.containsKey("before") ? safeLong(q.get("before"), -1L) : null;
                if (before != null && before < 0) before = null;
                String cacheKey = "feed:" + sort + ":" + before;
                final Long fBefore = before;
                serveCachedJson(ex, cacheKey, () -> {
                    List<Map<String, Object>> filtered = new ArrayList<>();
                    for (Map<String, Object> p : POSTS) {
                        long aid = ((Number) p.getOrDefault("authorId", 0L)).longValue();
                        if (BLOCKED.contains(aid)) continue;
                        int cid = ((Number) p.getOrDefault("clubId", 0)).intValue();
                        Map<String, Object> club = CLUBS.get(cid);
                        Map<String, Object> person = PEOPLE.get(aid);
                        boolean inJoinedClub = club != null && Boolean.TRUE.equals(club.get("member"));
                        boolean fromFollowed = person != null && Boolean.TRUE.equals(person.get("following"));
                        if (aid == 1L || inJoinedClub || fromFollowed) filtered.add(p);
                    }
                    List<Map<String, Object>> sorted = filtered.isEmpty() ? new ArrayList<>(POSTS) : filtered;
                    if ("hot".equals(sort) || "top".equals(sort)) {
                        sorted.sort((a, b) -> Integer.compare(((Number) b.get("score")).intValue(), ((Number) a.get("score")).intValue()));
                    }
                    List<Map<String, Object>> page = new ArrayList<>();
                    Long next = null;
                    for (Map<String, Object> p : sorted) {
                        long id = ((Number) p.get("id")).longValue();
                        if (fBefore != null && id >= fBefore) continue;
                        if (page.size() < 15) page.add(postCard(p));
                        else { next = ((Number) page.get(page.size() - 1).get("id")).longValue(); break; }
                    }
                    return map("version", 1, "posts", page, "next", next, "csrf", CSRF, "moderationUrl", null, "mutedClubs", Collections.emptyList());
                });
                return;
            }
            if (path.endsWith("/inkframe/for-you")) {
                serveCachedJson(ex, "for-you", () -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (int i = 0; i < Math.min(15, POSTS.size()); i++) {
                        Map<String, Object> p = POSTS.get(i);
                        Map<String, Object> c = postCard(p);
                        c.put("recommendationClubId", p.get("clubId"));
                        c.put("recommendationReason", "Popular in c/" + p.get("club"));
                        list.add(c);
                    }
                    return map("version", 1, "posts", list, "csrf", CSRF, "moderationUrl", null, "mutedClubs", Collections.emptyList());
                });
                return;
            }
            if (path.endsWith("/inkframe/discover")) {
                if ("POST".equalsIgnoreCase(method) && "interests".equals(form.get("operation"))) {
                    SELECTED_TOPICS.clear();
                    String t = form.getOrDefault("topics", "");
                    if (!t.isEmpty()) SELECTED_TOPICS.addAll(Arrays.asList(t.split(",")));
                    invalidateReadCache();
                }
                serveCachedJson(ex, "discover", () -> {
                    Map<String, String> topics = new LinkedHashMap<>();
                    topics.put("manga", "Manga"); topics.put("comics", "Comics"); topics.put("scifi", "Sci-Fi");
                    topics.put("fantasy", "Fantasy"); topics.put("audiobooks", "Audiobooks"); topics.put("music", "Music");
                    List<Map<String, Object>> ppl = new ArrayList<>();
                    for (Map<String, Object> p : PEOPLE.values()) {
                        if (!Boolean.TRUE.equals(p.get("following"))) {
                            long pid = ((Number) p.get("id")).longValue();
                            ppl.add(map("id", pid, "name", p.get("name"), "handle", p.get("handle"),
                                "avatarUrl", personAvatarUrl(pid), "description", p.get("bio"),
                                "reason", "Shares your interests & " + p.get("mutualClubsCount") + " mutual clubs", "url", p.get("url")));
                        }
                    }
                    List<Map<String, Object>> clb = new ArrayList<>();
                    for (Map<String, Object> c : CLUBS.values()) {
                        if (!Boolean.TRUE.equals(c.get("member"))) {
                            int cid = ((Number) c.get("id")).intValue();
                            clb.add(map("id", cid, "name", c.get("name"), "description", c.get("description"),
                                "tag", c.get("tag"), "inviteOnly", c.get("inviteOnly"),
                                "membersCount", CLUB_MEMBER_IDS.getOrDefault(cid, Collections.emptySet()).size(),
                                "avatarUrl", clubAvatarUrl(cid),
                                "reason", "Active community in " + c.get("tag"), "action", "Join", "url", c.get("url")));
                        }
                    }
                    List<Map<String, Object>> trending = new ArrayList<>();
                    for (int i = 0; i < Math.min(4, POSTS.size()); i++) trending.add(postCard(POSTS.get(i)));
                    return map("version", 1, "algorithm", "discovery-v4", "hiddenCount", 0,
                        "interestsReviewed", true, "topics", topics, "selected", new ArrayList<>(SELECTED_TOPICS),
                        "mutedTopics", Collections.emptyList(), "shareInterests", true,
                        "people", ppl, "clubs", clb, "trending", trending, "page", 1, "next", null, "csrf", CSRF);
                });
                return;
            }
            if (path.endsWith("/inkframe/clubs/posts")) {
                int cid = safeInt(q.get("id"), 1);
                serveCachedJson(ex, "club-posts:" + cid, () -> {
                    Map<String, Object> club = CLUBS.getOrDefault(cid, CLUBS.get(1));
                    boolean isMember = Boolean.TRUE.equals(club.get("member"));
                    boolean isInviteOnly = Boolean.TRUE.equals(club.get("inviteOnly"));
                    boolean isOwner = Boolean.TRUE.equals(club.get("owner"));
                    List<Map<String, Object>> apps = CLUB_APPLICATIONS.getOrDefault(cid, Collections.emptyList());
                    boolean appPending = false;
                    for (Map<String, Object> a : apps) {
                        if (Objects.equals(a.get("userId"), 1L)) { appPending = true; break; }
                    }
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (Map<String, Object> p : POSTS) if (Objects.equals(p.get("clubId"), cid) && list.size() < 18) list.add(postCard(p));
                    return map("version", 1, "club", clubSummary(club), "posts", list, "next", null, "csrf", CSRF,
                        "moderationUrl", null, "mutedClubs", Collections.emptyList(),
                        "membership", map("member", isMember, "canJoin", !isMember && !isInviteOnly,
                            "canLeave", isMember && !isOwner, "canApply", !isMember && isInviteOnly && !appPending,
                            "applicationPending", appPending, "canReview", isOwner),
                        "canViewMembers", true,
                        "pendingApplicationsCount", apps.size(),
                        "composer", isMember ? map("public", true, "publicLabel", "Public", "titleRequired", false, "spoilers", true, "topicRequired", false, "topics", Collections.emptyList()) : null);
                });
                return;
            }
            if (path.endsWith("/inkframe/clubs/members")) {
                int cid = safeInt(q.get("id"), 1);
                serveCachedJson(ex, "club-members:" + cid, () -> {
                    Set<Long> memIds = CLUB_MEMBER_IDS.getOrDefault(cid, Collections.emptySet());
                    Map<String, Object> club = CLUBS.get(cid);
                    boolean isOwner = club != null && Boolean.TRUE.equals(club.get("owner"));
                    List<Map<String, Object>> list = new ArrayList<>();
                    if (memIds.contains(1L)) {
                        list.add(map("id", 1L, "name", "Alex Reader (You)", "handle", "alex_reader", "url", "/u/alex_reader",
                            "avatarUrl", personAvatarUrl(1L),
                            "following", false, "mutualClubs", CLUBS.size(), "canBlock", false, "canFollow", false,
                            "role", isOwner ? "Owner" : "Member"));
                    }
                    for (Map<String, Object> p : PEOPLE.values()) {
                        long pid = ((Number) p.get("id")).longValue();
                        if (memIds.isEmpty() || memIds.contains(pid)) {
                            Map<String, Object> row = new LinkedHashMap<>(personRow(p));
                            row.put("role", "Member");
                            list.add(row);
                        }
                    }
                    List<Map<String, Object>> androidMembers = new ArrayList<>();
                    for (Map<String, Object> p : list) {
                        androidMembers.add(map("author", p.get("name"), "avatarUrl", p.get("avatarUrl"),
                            "authorProfile", map("id", p.get("id"), "url", p.get("url"), "avatarUrl", p.get("avatarUrl"))));
                    }
                    return map("version", 1, "people", list, "members", androidMembers,
                        "inviteCode", club != null ? club.get("inviteCode") : "", "next", null, "csrf", CSRF);
                });
                return;
            }
            if (path.endsWith("/inkframe/clubs")) {
                if ("POST".equalsIgnoreCase(method)) {
                    SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                    String name = form.getOrDefault("name", "").trim();
                    String desc = form.getOrDefault("description", "").trim();
                    String tag = form.getOrDefault("tag", "General").trim();
                    boolean inviteOnly = "1".equals(form.get("inviteOnly")) || "true".equalsIgnoreCase(form.get("inviteOnly"));
                    if (name.length() < 3) { sendJsonRaw(ex, 400, map("error", "Club name must be at least 3 characters."), false); return; }
                    if (name.length() > 60) name = name.substring(0, 60);
                    if (desc.isEmpty()) desc = "Reader-created Inkframe club.";
                    if (desc.length() > 280) desc = desc.substring(0, 280);
                    int cid = NEXT_CLUB_ID.incrementAndGet();
                    addClub(cid, name, desc, true, inviteOnly, true, tag);
                    String cKey = "club:" + cid;
                    String avatarBg = cleanToken(form.get("avatarBg"), defaultBgForTag(tag));
                    String avatarIcon = cleanToken(form.get("avatarIcon"), defaultIconForTag(tag));
                    setDefaultAvatarSpec(cKey, avatarBg, avatarIcon, "none", "gold", initialsOf(name));
                    String clubPhoto = form.getOrDefault("photoData", "").trim();
                    if (!clubPhoto.isEmpty()) {
                        byte[] decoded = parseDataUrlImage(clubPhoto);
                        if (decoded != null) {
                            AVATAR_CUSTOM_BYTES.put(cKey, decoded);
                            AVATAR_CUSTOM_MIME.put(cKey, isPngBytes(decoded) ? "image/png" : "image/jpeg");
                        }
                    }
                    AVATAR_CACHE.remove(cKey);
                    bumpAvatarVersion(cKey);
                    Map<String, Object> club = CLUBS.get(cid);
                    // Seed an optional starter pending application on invite-only clubs? No — keep it real (0 fake requests)!
                    INBOX.add(0, inbox(NEXT_INBOX_ID.incrementAndGet(),
                        "Created club c/" + name,
                        "Share invite code " + club.get("inviteCode") + " to invite friends!",
                        false, nowIso(), null, null));
                    addMeLeaderboardXp(40);
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "created", true, "club", clubSummary(club), "csrf", CSRF), acceptsGzip(ex));
                    return;
                }
                String kw = q.getOrDefault("keyword", "").toLowerCase(Locale.ROOT);
                serveCachedJson(ex, "clubs:" + kw, () -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    List<Integer> ids = new ArrayList<>(CLUBS.keySet());
                    Collections.sort(ids);
                    for (Integer id : ids) {
                        Map<String, Object> c = CLUBS.get(id);
                        if (kw.isEmpty() || c.get("name").toString().toLowerCase(Locale.ROOT).contains(kw)
                            || String.valueOf(c.getOrDefault("tag", "")).toLowerCase(Locale.ROOT).contains(kw)
                            || String.valueOf(c.getOrDefault("description", "")).toLowerCase(Locale.ROOT).contains(kw)) {
                            list.add(clubSummary(c));
                        }
                    }
                    return map("version", 1, "clubs", list, "next", null, "csrf", CSRF);
                });
                return;
            }
            if (path.endsWith("/inkframe/people/profile")) {
                long pid = safeLong(q.get("id"), 10L);
                serveCachedJson(ex, "person:" + pid, () -> {
                    Map<String, Object> p = PEOPLE.getOrDefault(pid, PEOPLE.get(10L));
                    List<Map<String, Object>> posts = new ArrayList<>();
                    for (Map<String, Object> post : POSTS) if (Objects.equals(post.get("authorId"), pid) && posts.size() < 20) posts.add(postCard(post));
                    List<Map<String, Object>> personClubs = new ArrayList<>();
                    for (Map<String, Object> c : CLUBS.values()) {
                        int cid = ((Number) c.get("id")).intValue();
                        if (CLUB_MEMBER_IDS.getOrDefault(cid, Collections.emptySet()).contains(pid)) personClubs.add(clubSummary(c));
                    }
                    return map("version", 1, "id", pid, "name", p.get("name"), "handle", p.get("handle"), "bio", p.get("bio"),
                        "avatarUrl", personAvatarUrl(pid),
                        "postsCount", posts.size(),
                        "followersCount", p.get("followersCount"), "followingCount", p.get("followingCount"),
                        "clubsCount", personClubs.size(), "mutualClubsCount", p.get("mutualClubsCount"),
                        "clubs", personClubs,
                        "interests", p.get("interests"), "following", p.get("following"),
                        "canFollow", true, "canBlock", true, "canMessage", true, "csrf", CSRF, "posts", posts,
                        "canBrowseReplies", true, "replies", Collections.emptyList());
                });
                return;
            }
            if (path.endsWith("/inkframe/people")) {
                if ("POST".equalsIgnoreCase(method)) {
                    long pid = safeLong(form.get("id"), 10L);
                    boolean follow = "1".equals(form.get("follow"));
                    if (PEOPLE.containsKey(pid)) PEOPLE.get(pid).put("following", follow);
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "following", follow), acceptsGzip(ex));
                    return;
                }
                String kw = q.getOrDefault("keyword", "").toLowerCase(Locale.ROOT);
                serveCachedJson(ex, "people:" + kw, () -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    List<Long> ids = new ArrayList<>(PEOPLE.keySet());
                    Collections.sort(ids);
                    for (Long id : ids) {
                        Map<String, Object> p = PEOPLE.get(id);
                        if (!BLOCKED.contains(id) && (kw.isEmpty() || p.get("name").toString().toLowerCase(Locale.ROOT).contains(kw))) {
                            list.add(personRow(p));
                        }
                    }
                    return map("version", 1, "people", list, "next", null, "csrf", CSRF, "blocksEnabled", true);
                });
                return;
            }
            if (path.endsWith("/inkframe/inbox")) {
                if ("POST".equalsIgnoreCase(method)) {
                    if ("mark-all-read".equals(form.get("operation"))) {
                        for (Map<String, Object> n : INBOX) n.put("seen", true);
                        invalidateReadCache();
                        sendJsonRaw(ex, 200, map("version", 1, "unreadCount", 0, "csrf", CSRF), acceptsGzip(ex));
                        return;
                    }
                    long nid = safeLong(form.get("id"), 901L);
                    for (Map<String, Object> n : INBOX) {
                        if (Objects.equals(n.get("id"), nid)) {
                            n.put("seen", true);
                            invalidateReadCache();
                            Map<String, Object> disc = n.get("postId") != null ? POSTS_BY_ID.get(n.get("postId")) : null;
                            sendJsonRaw(ex, 200, map("version", 1, "url", "/u/maya_lin",
                                "discussion", disc != null ? postCard(disc) : null, "parent", n.get("parentId"), "csrf", CSRF), acceptsGzip(ex));
                            return;
                        }
                    }
                }
                serveCachedJson(ex, "inbox", () -> {
                    int unread = 0;
                    for (Map<String, Object> n : INBOX) if (!Boolean.TRUE.equals(n.get("seen"))) unread++;
                    return map("version", 1, "items", new ArrayList<>(INBOX), "unreadCount", unread, "next", null, "csrf", CSRF);
                });
                return;
            }
            if (path.endsWith("/inkframe/discussion")) {
                long pid = safeLong(q.getOrDefault("id", form.get("id")), 35L);
                if ("POST".equalsIgnoreCase(method)) {
                    String msg = form.getOrDefault("message", form.getOrDefault("text", "")).trim();
                    if (!msg.isEmpty()) {
                        long rid = NEXT_REPLY_ID.incrementAndGet();
                        String authorName = form.getOrDefault("author", "Alex Reader").trim();
                        if (authorName.isEmpty() || authorName.length() > 40) authorName = "Alex Reader";
                        String authorHandle = form.getOrDefault("handle", authorName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_")).trim();
                        if (authorHandle.isEmpty()) authorHandle = "alex_reader";
                        REPLIES.computeIfAbsent(pid, k -> new CopyOnWriteArrayList<>()).add(reply(rid, 1, authorName, authorHandle, msg, 1));
                        Matcher m = Pattern.compile("@([a-zA-Z0-9_]+)").matcher(msg);
                        while (m.find()) {
                            String mentioned = m.group(1);
                            INBOX.add(0, inbox(NEXT_INBOX_ID.incrementAndGet(), "Mentioned @" + mentioned,
                                authorName + " mentioned @" + mentioned + " in a discussion", false, nowIso(), pid, rid));
                        }
                        invalidateReadCache();
                    }
                    sendJsonRaw(ex, 200, map("version", 1, "created", true, "csrf", CSRF), acceptsGzip(ex));
                    return;
                }
                Long parentParam = q.containsKey("parent") ? safeLong(q.get("parent"), -1L) : null;
                final Long fParent = (parentParam != null && parentParam > 0) ? parentParam : null;
                serveCachedJson(ex, "disc:" + pid + ":" + fParent, () -> {
                    Map<String, Object> post = POSTS_BY_ID.getOrDefault(pid, POSTS.get(0));
                    List<Map<String, Object>> reps = new ArrayList<>();
                    for (Map<String, Object> rawRep : REPLIES.getOrDefault(pid, Collections.emptyList())) {
                        Map<String, Object> rc = new LinkedHashMap<>(rawRep);
                        long rAid = ((Number) rc.getOrDefault("authorId", 1L)).longValue();
                        String rAv = personAvatarUrl(rAid);
                        rc.put("authorAvatarUrl", rAv);
                        rc.put("authorProfile", map("id", rAid, "url", "/u/" + rc.get("handle"), "avatarUrl", rAv));
                        reps.add(rc);
                    }
                    Map<String, Object> parentReply = null;
                    if (fParent != null) {
                        for (Map<String, Object> r : reps) if (Objects.equals(r.get("id"), fParent)) { parentReply = r; break; }
                    }
                    Map<String, Object> postBody = map("title", post.get("title"), "text", post.get("text"),
                        "truncated", false, "membersOnly", post.get("membersOnly"), "attachments", Collections.emptyList());
                    return map("version", 1, "post", postBody, "parent", parentReply,
                        "comments", parentReply != null ? Collections.emptyList() : reps, "next", null,
                        "csrf", CSRF, "reportCsrf", CSRF, "watchCsrf", CSRF, "replyVoteCsrf", CSRF, "watching", WATCHING_POSTS.contains(pid));
                });
                return;
            }
            if (path.endsWith("/inkframe/saved")) {
                if ("POST".equalsIgnoreCase(method)) {
                    SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                    long pid = safeLong(form.get("id"), 35L);
                    boolean save = "1".equals(form.get("saved"));
                    if (save) SAVED.add(pid); else SAVED.remove(pid);
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "saved", save), acceptsGzip(ex));
                    return;
                }
                serveCachedJson(ex, "saved", () -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (Map<String, Object> p : POSTS) if (SAVED.contains(p.get("id")) && list.size() < 20) list.add(postCard(p));
                    return map("version", 1, "posts", list, "next", null, "csrf", CSRF, "moderationUrl", null, "mutedClubs", Collections.emptyList());
                });
                return;
            }
            if (path.endsWith("/inkframe/search")) {
                String kw = q.getOrDefault("q", "").toLowerCase(Locale.ROOT);
                serveCachedJson(ex, "search:" + kw, () -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (Map<String, Object> p : POSTS) {
                        if ((p.get("title").toString().toLowerCase(Locale.ROOT).contains(kw) ||
                             p.get("text").toString().toLowerCase(Locale.ROOT).contains(kw)) && list.size() < 20) {
                            list.add(postCard(p));
                        }
                    }
                    return map("version", 1, "posts", list, "next", null, "csrf", CSRF, "moderationUrl", null, "mutedClubs", Collections.emptyList());
                });
                return;
            }
            if (path.endsWith("/inkframe/blocks")) {
                if ("POST".equalsIgnoreCase(method)) {
                    long pid = safeLong(form.get("id"), 10L);
                    boolean block = "1".equals(form.get("blocked"));
                    if (block) BLOCKED.add(pid); else BLOCKED.remove(pid);
                    invalidateReadCache();
                    sendJsonRaw(ex, 200, map("version", 1, "blocked", block), acceptsGzip(ex));
                    return;
                }
                serveCachedJson(ex, "blocks", () -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (Long id : BLOCKED) if (PEOPLE.containsKey(id)) list.add(map("id", id, "name", PEOPLE.get(id).get("name")));
                    return map("version", 1, "people", list, "next", null, "csrf", CSRF);
                });
                return;
            }
            // === Indie Creator Marketplace & Coin Economy (80% Creator / 20% Platform) ===
            if (path.endsWith("/inkframe/creator/catalog")) {
                serveCachedJson(ex, "creator-catalog", () -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    int totalCreatorCoins = 0;
                    for (Map<String, Object> w : CREATOR_WORKS) {
                        list.add(creatorWorkView(w));
                        totalCreatorCoins += ((Number) w.getOrDefault("creatorEarnedCoins", 0)).intValue();
                    }
                    return map(
                        "version", 1,
                        "works", list,
                        "totalWorks", list.size(),
                        "totalCreatorCoins", totalCreatorCoins,
                        "revenueSplit", map("creatorPct", 80, "platformPct", 20, "tipCreatorPct", 90),
                        "csrf", CSRF
                    );
                });
                return;
            }
            if (path.endsWith("/inkframe/creator/publish") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String title = form.getOrDefault("title", "").trim();
                String author = form.getOrDefault("author", "Alex Reader").trim();
                String handle = form.getOrDefault("handle", "alex_reader").trim().replaceAll("[^a-zA-Z0-9_]", "");
                String format = form.getOrDefault("format", "book").trim().toLowerCase(Locale.ROOT);
                String genre = form.getOrDefault("genre", "Indie Original").trim();
                String synopsis = form.getOrDefault("synopsis", "").trim();
                String ch1Title = form.getOrDefault("ch1Title", "Chapter 1: Opening").trim();
                String ch1Content = form.getOrDefault("ch1Content", "").trim();
                String ch2Title = form.getOrDefault("ch2Title", "").trim();
                String ch2Content = form.getOrDefault("ch2Content", "").trim();
                int ch2Coins = Math.max(5, Math.min(50, safeInt(form.get("ch2Coins"), 10)));

                if (title.length() < 3) { sendJsonRaw(ex, 400, map("error", "Title must be at least 3 characters."), false); return; }
                if (ch1Content.length() < 20) { sendJsonRaw(ex, 400, map("error", "Free preview chapter must be at least 20 characters."), false); return; }
                if (!Arrays.asList("book", "comic", "audiobook").contains(format)) format = "book";
                if (author.isEmpty()) author = "Alex Reader";
                if (handle.isEmpty()) handle = "alex_reader";
                if (genre.isEmpty()) genre = "Indie Original";
                if (synopsis.isEmpty()) synopsis = ch1Content.substring(0, Math.min(140, ch1Content.length()));
                if (ch1Title.isEmpty()) ch1Title = "Chapter 1: Free Preview";

                String wid = "orig-" + NEXT_WORK_ID.incrementAndGet();
                List<Map<String, Object>> chapters = new ArrayList<>();
                chapters.add(creatorChapter("ch-1", 1, ch1Title, 0, 0,
                    ch1Content.substring(0, Math.min(120, ch1Content.length())), ch1Content));
                if (ch2Content.length() >= 10) {
                    String c2t = ch2Title.isEmpty() ? "Chapter 2: Early Access" : ch2Title;
                    chapters.add(creatorChapter("ch-2", 2, c2t, ch2Coins, 24,
                        ch2Content.substring(0, Math.min(120, ch2Content.length())), ch2Content));
                }
                String accent = "comic".equals(format) ? "#B45309" : "audiobook".equals(format) ? "#4F46E5" : "#0F766E";
                addCreatorWork(wid, title, author, handle, format, genre, synopsis, accent, 1, 0, 0, true, chapters);
                // Put newly published work at the top of the catalog
                Map<String, Object> created = CREATOR_WORKS_BY_ID.get(wid);
                CREATOR_WORKS.remove(created);
                CREATOR_WORKS.add(0, created);
                INBOX.add(0, inbox(NEXT_INBOX_ID.incrementAndGet(),
                    "Published Indie Original: " + title,
                    "Live in Inkframe Bookstore with 80% creator payout!",
                    false, nowIso(), null, null));
                addMeLeaderboardXp(60);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map("version", 1, "created", true, "work", creatorWorkView(created), "csrf", CSRF), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/creator/unlock") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String workId = form.getOrDefault("workId", "").trim();
                String chapterId = form.getOrDefault("chapterId", "").trim();
                Map<String, Object> work = CREATOR_WORKS_BY_ID.get(workId);
                if (work == null) { sendJsonRaw(ex, 404, map("error", "Indie Original not found."), false); return; }
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> chapters = (List<Map<String, Object>>) work.get("chapters");
                Map<String, Object> target = null;
                for (Map<String, Object> ch : chapters) {
                    if (Objects.equals(ch.get("id"), chapterId)) { target = ch; break; }
                }
                if (target == null) { sendJsonRaw(ex, 404, map("error", "Chapter not found."), false); return; }
                int cost = ((Number) target.get("coinCost")).intValue();
                boolean already = UNLOCKED_CHAPTERS.contains(workId + ":" + chapterId) || cost == 0;
                int creatorShare = 0;
                int platformShare = 0;
                if (!already) {
                    UNLOCKED_CHAPTERS.add(workId + ":" + chapterId);
                    creatorShare = Math.round(cost * 0.8f);
                    platformShare = cost - creatorShare;
                    synchronized (work) {
                        work.put("reads", ((Number) work.get("reads")).intValue() + 1);
                        work.put("unlockCount", ((Number) work.get("unlockCount")).intValue() + 1);
                        work.put("creatorEarnedCoins", ((Number) work.get("creatorEarnedCoins")).intValue() + creatorShare);
                        work.put("platformEarnedCoins", ((Number) work.get("platformEarnedCoins")).intValue() + platformShare);
                    }
                    addMeLeaderboardXp(25);
                    invalidateReadCache();
                }
                Map<String, Object> unlockedChapter = new LinkedHashMap<>(target);
                unlockedChapter.put("unlocked", true);
                sendJsonRaw(ex, 200, map(
                    "version", 1,
                    "unlocked", true,
                    "alreadyUnlocked", already,
                    "coinCost", already ? 0 : cost,
                    "creatorShare", creatorShare,
                    "platformShare", platformShare,
                    "chapter", unlockedChapter,
                    "work", creatorWorkView(work),
                    "csrf", CSRF
                ), acceptsGzip(ex));
                return;
            }
            if (path.endsWith("/inkframe/creator/tip") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String workId = form.getOrDefault("workId", "").trim();
                int coins = Math.max(5, Math.min(500, safeInt(form.get("coins"), 10)));
                String sender = form.getOrDefault("sender", "Alex Reader").trim();
                String message = form.getOrDefault("message", "").trim();
                Map<String, Object> work = CREATOR_WORKS_BY_ID.get(workId);
                if (work == null) { sendJsonRaw(ex, 404, map("error", "Indie Original not found."), false); return; }
                int creatorShare = Math.round(coins * 0.9f);
                int platformShare = coins - creatorShare;
                synchronized (work) {
                    work.put("tipsCoins", ((Number) work.get("tipsCoins")).intValue() + coins);
                    work.put("creatorEarnedCoins", ((Number) work.get("creatorEarnedCoins")).intValue() + creatorShare);
                    work.put("platformEarnedCoins", ((Number) work.get("platformEarnedCoins")).intValue() + platformShare);
                }
                INBOX.add(0, inbox(NEXT_INBOX_ID.incrementAndGet(),
                    "Tipped " + work.get("author") + " " + coins + " Coins",
                    (message.isEmpty() ? "90% (" + creatorShare + " Coins) went directly to the creator of " + work.get("title") : message),
                    false, nowIso(), null, null));
                addMeLeaderboardXp(30);
                invalidateReadCache();
                sendJsonRaw(ex, 200, map(
                    "version", 1,
                    "tipped", true,
                    "coins", coins,
                    "creatorShare", creatorShare,
                    "totalTips", work.get("tipsCoins"),
                    "creatorEarnedCoins", work.get("creatorEarnedCoins"),
                    "sender", sender,
                    "csrf", CSRF
                ), acceptsGzip(ex));
                return;
            }
            // === Viral Two-Sided Friend Referral Ladder ===
            if (path.endsWith("/inkframe/referral/status")) {
                String handle = q.getOrDefault("handle", "alex_reader");
                serveCachedJson(ex, "referral:" + handle, () -> buildReferralPayload(handle));
                return;
            }
            if (path.endsWith("/inkframe/referral/claim") && "POST".equalsIgnoreCase(method)) {
                SessionRecord authSess = requireAuthSession(ex); if (authSess == null) return;
                String code = form.getOrDefault("code", "").trim().toUpperCase(Locale.ROOT);
                String friendName = form.getOrDefault("friendName", "Invited Reader").trim();
                if (friendName.isEmpty()) friendName = "Invited Reader";
                if (!code.matches("REF-[A-Z0-9]{4,14}")) {
                    sendJsonRaw(ex, 400, map("error", "Enter a valid referral code (example: REF-MAYA26)."), false);
                    return;
                }
                if (CLAIMED_REFERRAL_CODES.contains(code)) {
                    sendJsonRaw(ex, 409, map("error", "Referral code " + code + " has already been claimed."), false);
                    return;
                }
                CLAIMED_REFERRAL_CODES.add(code);
                myClaimedReferralCode = code;
                REFERRED_FRIENDS.add(0, map(
                    "code", code,
                    "name", friendName,
                    "joinedAt", nowIso(),
                    "reward", "+200 XP · +7 Days Inkframe Plus · +1 Shield"
                ));
                INBOX.add(0, inbox(NEXT_INBOX_ID.incrementAndGet(),
                    "Referral Reward Unlocked!",
                    "Code " + code + " claimed — +200 XP, +7 Days Inkframe Plus & +1 Streak Shield awarded!",
                    false, nowIso(), null, null));
                addMeLeaderboardXp(200);
                invalidateReadCache();
                Map<String, Object> payload = new LinkedHashMap<>(buildReferralPayload(form.getOrDefault("handle", ownerHandle())));
                payload.put("claimed", true);
                payload.put("claimedNow", code);
                payload.put("bonusXp", 200);
                payload.put("bonusProDays", 7);
                payload.put("bonusShields", 1);
                sendJsonRaw(ex, 200, payload, acceptsGzip(ex));
                return;
            }
            if (webRootDir != null && ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) && !path.startsWith("/inkframe/") && !path.startsWith("/kosync/")) {
                if (tryServeStaticWeb(ex, path, "HEAD".equalsIgnoreCase(method))) return;
            }
            sendJsonRaw(ex, 404, map("error", "not-found"), false);
        } catch (Exception e) {
            REQ_5XX.incrementAndGet();
            e.printStackTrace();
            sendJsonRaw(ex, 500, map("error", e.getMessage() != null ? e.getMessage() : "internal-error"), false);
        } finally {
            TOTAL_LATENCY_US.addAndGet((System.nanoTime() - startNs) / 1000L);
        }
    }

    interface JsonSupplier { Object get(); }

    static void serveCachedJson(HttpExchange ex, String key, JsonSupplier supplier) throws IOException {
        long ver = DATA_VERSION.get();
        if (ver != cachedDataVersion) {
            READ_CACHE.clear();
            cachedDataVersion = ver;
        }
        String fullKey = ver + ":" + key;
        CachedPayload payload = READ_CACHE.get(fullKey);
        if (payload != null) {
            CACHE_HITS.incrementAndGet();
        } else {
            CACHE_MISSES.incrementAndGet();
            byte[] bytes = toJson(supplier.get()).getBytes(StandardCharsets.UTF_8);
            payload = new CachedPayload(bytes, "application/json; charset=utf-8");
            if (READ_CACHE.size() < 512) READ_CACHE.put(fullKey, payload);
        }
        ex.getResponseHeaders().set("Cache-Control", "private, no-cache");
        sendCachedPayload(ex, payload, acceptsGzip(ex));
    }

    static void sendCachedPayload(HttpExchange ex, CachedPayload payload, boolean useGzip) throws IOException {
        ex.getResponseHeaders().set("ETag", payload.etag);
        ex.getResponseHeaders().set("Vary", "Accept-Encoding");
        String inm = ex.getRequestHeaders().getFirst("If-None-Match");
        if (inm != null && etagMatches(inm, payload.etag)) {
            REQ_304.incrementAndGet();
            ex.sendResponseHeaders(304, -1);
            ex.close();
            return;
        }
        ex.getResponseHeaders().set("Content-Type", payload.contentType);
        byte[] body;
        if (useGzip && payload.gzipped != null) {
            ex.getResponseHeaders().set("Content-Encoding", "gzip");
            body = payload.gzipped;
        } else {
            body = payload.raw;
        }
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    static boolean etagMatches(String ifNoneMatch, String currentEtag) {
        String normCurrent = currentEtag.replace("W/", "").replace("\"", "").trim();
        for (String part : ifNoneMatch.split(",")) {
            String p = part.trim();
            if ("*".equals(p)) return true;
            if (p.replace("W/", "").replace("\"", "").trim().equals(normCurrent)) return true;
        }
        return false;
    }

    static CachedPayload getOrRenderArtwork(int rawId) throws IOException {
        int slot = (Math.abs(rawId - 1) % 12) + 1;
        CachedPayload cached = ARTWORK_CACHE.get(slot);
        if (cached != null) return cached;

        BufferedImage img = new BufferedImage(800, 420, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color[][] palettes = {
            {new Color(20, 28, 52), new Color(217, 58, 0)},
            {new Color(52, 18, 36), new Color(255, 107, 53)},
            {new Color(14, 34, 44), new Color(45, 212, 191)},
            {new Color(24, 20, 18), new Color(212, 175, 55)},
            {new Color(19, 14, 26), new Color(232, 122, 144)},
            {new Color(32, 46, 36), new Color(217, 155, 38)}
        };
        String[] headings = {
            "DECEMBER BUDDY READ", "AKIRA PANEL STUDY", "LO-FI VINYL SESSIONS",
            "KYOTO KINTSUGI ZINE", "PLANETES VOL. 1", "COWBOY BEBOP VINYL",
            "MOEBIUS ARCHIVE", "VAGABOND SPREADS", "INDIE ZINE CBZ",
            "HYPERION CANTOS", "RISOGRAPH FEST HAUL", "GHIBLI ORCHESTRAL"
        };
        Color[] pal = palettes[(slot - 1) % palettes.length];
        String heading = headings[(slot - 1) % headings.length];
        g.setPaint(new GradientPaint(0, 0, pal[0], 800, 420, pal[1]));
        g.fillRect(0, 0, 800, 420);
        g.setColor(new Color(255, 255, 255, 36));
        g.fillOval(520, -60, 340, 340);
        g.fillOval(-60, 260, 220, 220);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 38));
        g.drawString(heading, 48, 195);
        g.setFont(new Font("SansSerif", Font.PLAIN, 22));
        g.setColor(new Color(241, 245, 249));
        g.drawString("InkFrame Community Gallery · Tap to Zoom #" + slot, 48, 248);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream(16384);
        ImageIO.write(img, "png", baos);
        CachedPayload created = new CachedPayload(baos.toByteArray(), "image/png");
        ARTWORK_CACHE.putIfAbsent(slot, created);
        return created;
    }

    static void setDefaultAvatarSpec(String key, String bg, String style, String accessory, String ring, String initials) {
        Map<String, String> spec = new ConcurrentHashMap<>();
        spec.put("bg", bg);
        spec.put("style", style);
        spec.put("accessory", accessory);
        spec.put("ring", ring);
        spec.put("initials", initials);
        AVATAR_SPECS.put(key, spec);
    }

    static int avatarVersion(String key) {
        return AVATAR_VERSIONS.computeIfAbsent(key, k -> new AtomicInteger(1)).get();
    }

    static int bumpAvatarVersion(String key) {
        return AVATAR_VERSIONS.computeIfAbsent(key, k -> new AtomicInteger(1)).incrementAndGet();
    }

    static String clubAvatarUrl(int clubId) {
        return "/inkframe/avatar?kind=club&id=" + clubId + "&v=" + avatarVersion("club:" + clubId);
    }

    static String personAvatarUrl(long personId) {
        long safeId = personId > 0 ? personId : 1L;
        return "/inkframe/avatar?kind=person&id=" + safeId + "&v=" + avatarVersion("person:" + safeId);
    }

    static String cleanToken(String raw, String fallback) {
        if (raw == null) return fallback;
        String t = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
        return t.isEmpty() ? fallback : (t.length() > 24 ? t.substring(0, 24) : t);
    }

    static String cleanInitials(String raw, String fallback) {
        if (raw == null) return fallback;
        String t = raw.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (t.isEmpty()) return fallback;
        return t.length() > 2 ? t.substring(0, 2) : t;
    }

    static String initialsOf(String name) {
        if (name == null || name.isBlank()) return "IF";
        String[] parts = name.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!part.isEmpty() && Character.isLetterOrDigit(part.charAt(0))) {
                sb.append(Character.toUpperCase(part.charAt(0)));
                if (sb.length() == 2) break;
            }
        }
        return sb.length() > 0 ? sb.toString() : "IF";
    }

    static String defaultBgForTag(String tag) {
        String t = (tag == null ? "" : tag).toLowerCase(Locale.ROOT);
        if (t.contains("manga") || t.contains("comic")) return "crimson";
        if (t.contains("sci") || t.contains("space")) return "indigo";
        if (t.contains("fantasy")) return "violet";
        if (t.contains("audio")) return "ocean";
        if (t.contains("music") || t.contains("vinyl")) return "kintsugi";
        if (t.contains("cinema") || t.contains("film")) return "sunset";
        if (t.contains("idea")) return "emerald";
        return "amber";
    }

    static String defaultIconForTag(String tag) {
        String t = (tag == null ? "" : tag).toLowerCase(Locale.ROOT);
        if (t.contains("manga") || t.contains("comic")) return "comic";
        if (t.contains("sci") || t.contains("space")) return "planet";
        if (t.contains("fantasy")) return "sparkles";
        if (t.contains("audio")) return "headphones";
        if (t.contains("music") || t.contains("vinyl")) return "vinyl";
        if (t.contains("cinema") || t.contains("film")) return "film";
        if (t.contains("idea")) return "quill";
        return "book";
    }

    static boolean isPngBytes(byte[] b) {
        return b != null && b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    static boolean isJpegBytes(byte[] b) {
        return b != null && b.length > 4 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    static byte[] parseDataUrlImage(String dataUrl) {
        if (dataUrl == null || !dataUrl.startsWith("data:image/")) return null;
        int comma = dataUrl.indexOf(',');
        if (comma < 0 || !dataUrl.substring(0, comma).contains(";base64")) return null;
        String b64 = dataUrl.substring(comma + 1).trim();
        if (b64.length() > (MAX_AVATAR_BYTES * 4 / 3) + 64) return null;
        try {
            byte[] bytes = Base64.getDecoder().decode(b64);
            if (bytes.length < 32 || bytes.length > MAX_AVATAR_BYTES) return null;
            if (!isPngBytes(bytes) && !isJpegBytes(bytes)) return null;
            return bytes;
        } catch (Exception e) {
            return null;
        }
    }

    static Color[] avatarPaletteColors(String bg) {
        switch (bg == null ? "amber" : bg) {
            case "indigo": return new Color[]{new Color(23, 37, 84), new Color(59, 130, 246), new Color(147, 197, 253)};
            case "emerald": return new Color[]{new Color(6, 78, 59), new Color(16, 185, 129), new Color(167, 243, 208)};
            case "rose": return new Color[]{new Color(136, 19, 55), new Color(244, 63, 94), new Color(254, 205, 211)};
            case "violet": return new Color[]{new Color(59, 7, 100), new Color(139, 92, 246), new Color(221, 214, 254)};
            case "ocean": return new Color[]{new Color(12, 74, 110), new Color(6, 182, 212), new Color(165, 243, 252)};
            case "kintsugi": return new Color[]{new Color(24, 24, 27), new Color(180, 130, 40), new Color(253, 230, 138)};
            case "sunset": return new Color[]{new Color(124, 45, 18), new Color(249, 115, 22), new Color(254, 215, 170)};
            case "sage": return new Color[]{new Color(38, 66, 51), new Color(110, 155, 116), new Color(220, 238, 222)};
            case "midnight": return new Color[]{new Color(15, 23, 42), new Color(56, 189, 248), new Color(186, 230, 253)};
            case "crimson": return new Color[]{new Color(127, 29, 29), new Color(220, 38, 38), new Color(254, 202, 202)};
            case "aurora": return new Color[]{new Color(49, 46, 129), new Color(16, 185, 129), new Color(196, 181, 253)};
            case "amber":
            default: return new Color[]{new Color(120, 53, 15), new Color(217, 119, 6), new Color(253, 230, 138)};
        }
    }

    static CachedPayload getOrRenderAvatar(String kind, String idStr) throws IOException {
        String key = kind + ":" + idStr;
        CachedPayload cached = AVATAR_CACHE.get(key);
        if (cached != null) return cached;

        byte[] custom = AVATAR_CUSTOM_BYTES.get(key);
        if (custom != null && custom.length > 32) {
            CachedPayload cp = new CachedPayload(custom, AVATAR_CUSTOM_MIME.getOrDefault(key, "image/png"));
            AVATAR_CACHE.put(key, cp);
            return cp;
        }

        Map<String, String> spec = AVATAR_SPECS.get(key);
        if (spec == null) {
            int hash = Math.abs(key.hashCode());
            String[] bgs = {"amber", "indigo", "emerald", "rose", "violet", "ocean", "kintsugi", "sunset", "crimson", "aurora"};
            String bg = bgs[hash % bgs.length];
            String style;
            String initials = "IF";
            if ("club".equals(kind)) {
                int cid = safeInt(idStr, 1);
                Map<String, Object> club = CLUBS.get(cid);
                String tag = club != null ? String.valueOf(club.getOrDefault("tag", "")) : "";
                bg = defaultBgForTag(tag);
                style = defaultIconForTag(tag);
                initials = club != null ? initialsOf(String.valueOf(club.get("name"))) : "CL";
            } else {
                String[] pStyles = {"reader", "scholar", "astronaut", "artist", "audiophile", "cat", "owl", "fox"};
                style = pStyles[hash % pStyles.length];
                long pid = safeLong(idStr, 1L);
                Map<String, Object> p = PEOPLE.get(pid);
                initials = p != null ? initialsOf(String.valueOf(p.get("name"))) : "AR";
            }
            spec = mapStr("bg", bg, "style", style, "accessory", "none", "ring", "minimal", "initials", initials);
        }

        BufferedImage img = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        Color[] pal = avatarPaletteColors(spec.get("bg"));
        g.setPaint(new GradientPaint(0, 0, pal[0], 256, 256, pal[1]));
        g.fillRect(0, 0, 256, 256);

        // Soft studio glow orbs
        g.setColor(new Color(255, 255, 255, 34));
        g.fillOval(138, -42, 168, 168);
        g.setColor(new Color(0, 0, 0, 32));
        g.fillOval(-56, 162, 180, 180);
        g.setColor(new Color(pal[2].getRed(), pal[2].getGreen(), pal[2].getBlue(), 44));
        g.fillOval(22, 22, 212, 212);

        if ("club".equals(kind)) {
            drawClubEmblem(g, spec.getOrDefault("style", "book"), pal, spec.getOrDefault("initials", "CL"));
        } else {
            drawPersonIllustration(g, spec.getOrDefault("style", "reader"), spec.getOrDefault("accessory", "none"), pal, spec.getOrDefault("initials", "AR"));
        }

        drawAvatarRing(g, spec.getOrDefault("ring", "minimal"), pal, "club".equals(kind));
        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream(12288);
        ImageIO.write(img, "png", baos);
        CachedPayload created = new CachedPayload(baos.toByteArray(), "image/png");
        if (AVATAR_CACHE.size() > 256) AVATAR_CACHE.clear();
        AVATAR_CACHE.put(key, created);
        return created;
    }

    static void drawAvatarRing(Graphics2D g, String ring, Color[] pal, boolean squareFrame) {
        if ("none".equals(ring)) return;
        Stroke prev = g.getStroke();
        if ("gold".equals(ring)) {
            g.setPaint(new GradientPaint(0, 0, new Color(253, 230, 138), 256, 256, new Color(217, 119, 6)));
            g.setStroke(new BasicStroke(10f));
        } else if ("neon".equals(ring)) {
            g.setPaint(new GradientPaint(0, 0, new Color(56, 189, 248), 256, 256, new Color(192, 132, 252)));
            g.setStroke(new BasicStroke(10f));
        } else if ("prism".equals(ring)) {
            g.setPaint(new GradientPaint(0, 0, new Color(244, 114, 182), 256, 256, new Color(52, 211, 153)));
            g.setStroke(new BasicStroke(10f));
        } else if ("double".equals(ring)) {
            g.setColor(new Color(255, 255, 255, 190));
            g.setStroke(new BasicStroke(5f));
            if (squareFrame) {
                g.drawRoundRect(10, 10, 236, 236, 46, 46);
                g.drawRoundRect(22, 22, 212, 212, 36, 36);
            } else {
                g.drawOval(10, 10, 236, 236);
                g.drawOval(22, 22, 212, 212);
            }
            g.setStroke(prev);
            return;
        } else {
            g.setColor(new Color(255, 255, 255, 120));
            g.setStroke(new BasicStroke(6f));
        }
        if (squareFrame) g.drawRoundRect(9, 9, 238, 238, 48, 48);
        else g.drawOval(9, 9, 238, 238);
        g.setStroke(prev);
    }

    static void drawPersonIllustration(Graphics2D g, String style, String accessory, Color[] pal, String initials) {
        if ("monogram".equals(style)) {
            g.setColor(new Color(255, 255, 255, 245));
            g.setFont(new Font("Serif", Font.BOLD, 96));
            FontMetrics fm = g.getFontMetrics();
            int x = (256 - fm.stringWidth(initials)) / 2;
            int y = (256 - fm.getHeight()) / 2 + fm.getAscent();
            g.drawString(initials, x, y);
            return;
        }
        if ("spark".equals(style) || "lotus".equals(style)) {
            g.setColor(new Color(255, 255, 255, 235));
            if ("spark".equals(style)) {
                int[] xs = {128, 150, 214, 150, 128, 106, 42, 106};
                int[] ys = {42, 106, 128, 150, 214, 150, 128, 106};
                g.fillPolygon(xs, ys, 8);
                g.setColor(pal[2]);
                g.fillOval(112, 112, 32, 32);
            } else {
                g.fillOval(102, 54, 52, 118);
                g.setColor(new Color(255, 255, 255, 190));
                g.fillOval(58, 92, 68, 92);
                g.fillOval(130, 92, 68, 92);
                g.setColor(pal[2]);
                g.fillOval(92, 146, 72, 42);
            }
            return;
        }
        if ("cat".equals(style) || "owl".equals(style) || "fox".equals(style)) {
            Color fur = "fox".equals(style) ? new Color(249, 115, 22) : ("owl".equals(style) ? new Color(226, 200, 168) : new Color(245, 241, 235));
            Color dark = new Color(28, 25, 35);
            // Ears
            if ("cat".equals(style) || "fox".equals(style)) {
                g.setColor(fur);
                g.fillPolygon(new int[]{62, 82, 116}, new int[]{118, 50, 92}, 3);
                g.fillPolygon(new int[]{194, 174, 140}, new int[]{118, 50, 92}, 3);
                g.setColor(new Color(251, 182, 206));
                g.fillPolygon(new int[]{74, 86, 106}, new int[]{108, 66, 94}, 3);
                g.fillPolygon(new int[]{182, 170, 150}, new int[]{108, 66, 94}, 3);
            } else {
                g.setColor(new Color(168, 134, 96));
                g.fillPolygon(new int[]{68, 80, 112}, new int[]{106, 56, 86}, 3);
                g.fillPolygon(new int[]{188, 176, 144}, new int[]{106, 56, 86}, 3);
            }
            // Body shoulders
            g.setColor(new Color(255, 255, 255, 50));
            g.fillOval(42, 184, 172, 116);
            // Face
            g.setColor(fur);
            g.fillOval(62, 78, 132, 122);
            if ("fox".equals(style)) {
                g.setColor(Color.WHITE);
                g.fillArc(66, 124, 124, 76, 180, 180);
            }
            // Eyes
            if ("owl".equals(style)) {
                g.setColor(Color.WHITE);
                g.fillOval(80, 108, 44, 44);
                g.fillOval(132, 108, 44, 44);
                g.setColor(dark);
                g.fillOval(94, 120, 18, 18);
                g.fillOval(146, 120, 18, 18);
                g.setColor(new Color(245, 158, 11));
                g.fillPolygon(new int[]{118, 138, 128}, new int[]{148, 148, 170}, 3);
            } else {
                g.setColor(dark);
                g.fillOval(94, 124, 16, 18);
                g.fillOval(146, 124, 16, 18);
                g.setColor(Color.WHITE);
                g.fillOval(98, 127, 6, 6);
                g.fillOval(150, 127, 6, 6);
                g.setColor(dark);
                g.fillPolygon(new int[]{120, 136, 128}, new int[]{152, 152, 162}, 3);
            }
            drawPersonAccessory(g, accessory, pal);
            return;
        }
        if ("bot".equals(style)) {
            g.setColor(new Color(241, 245, 249));
            g.fillRoundRect(64, 78, 128, 110, 34, 34);
            g.fillRoundRect(52, 194, 152, 82, 36, 36);
            g.setColor(new Color(15, 23, 42));
            g.fillRoundRect(82, 106, 92, 46, 20, 20);
            g.setColor(pal[2]);
            g.fillOval(96, 118, 20, 20);
            g.fillOval(140, 118, 20, 20);
            g.setStroke(new BasicStroke(6f));
            g.drawLine(128, 78, 128, 48);
            g.fillOval(118, 38, 20, 20);
            return;
        }

        // Stylized illustrated human reader portrait (reader, scholar, astronaut, artist, audiophile)
        Color skin = "artist".equals(style) ? new Color(248, 214, 188)
            : "audiophile".equals(style) ? new Color(198, 134, 92)
            : "astronaut".equals(style) ? new Color(244, 210, 184)
            : "scholar".equals(style) ? new Color(235, 190, 156)
            : new Color(242, 200, 168);
        Color hair = "astronaut".equals(style) ? new Color(226, 232, 240)
            : "artist".equals(style) ? new Color(30, 27, 46)
            : "scholar".equals(style) ? new Color(74, 38, 28)
            : "audiophile".equals(style) ? new Color(28, 25, 23)
            : new Color(41, 37, 36);
        Color shirt = "astronaut".equals(style) ? new Color(241, 245, 249)
            : new Color(Math.max(0, pal[0].getRed() + 18), Math.max(0, pal[0].getGreen() + 18), Math.max(0, pal[0].getBlue() + 24));

        // Shoulders & shirt
        g.setColor(shirt);
        g.fillOval(38, 178, 180, 126);
        g.setColor(pal[2]);
        g.fillPolygon(new int[]{106, 128, 150}, new int[]{182, 212, 182}, 3);

        // Back hair for artist/scholar
        g.setColor(hair);
        if ("artist".equals(style) || "scholar".equals(style)) {
            g.fillRoundRect(68, 72, 120, 118, 52, 52);
        }

        // Neck & head
        g.setColor(skin.darker());
        g.fillRoundRect(114, 160, 28, 34, 12, 12);
        g.setColor(skin);
        g.fillOval(78, 72, 100, 108);

        // Top hair
        g.setColor(hair);
        g.fillArc(74, 62, 108, 74, 0, 180);
        if ("reader".equals(style)) {
            g.fillOval(82, 66, 56, 36);
        } else if ("audiophile".equals(style)) {
            g.fillArc(84, 134, 88, 48, 195, 150); // neat beard
        }

        // Eyes & warm smile
        g.setColor(new Color(28, 25, 35));
        g.fillOval(102, 116, 12, 14);
        g.fillOval(142, 116, 12, 14);
        g.setColor(Color.WHITE);
        g.fillOval(105, 118, 4, 4);
        g.fillOval(145, 118, 4, 4);
        g.setColor(new Color(148, 78, 68));
        g.setStroke(new BasicStroke(4.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawArc(112, 136, 32, 20, 200, 140);

        // Astronaut visor rim
        if ("astronaut".equals(style)) {
            g.setColor(new Color(255, 255, 255, 120));
            g.setStroke(new BasicStroke(5f));
            g.drawOval(62, 56, 132, 132);
        }

        drawPersonAccessory(g, accessory, pal);
    }

    static void drawPersonAccessory(Graphics2D g, String accessory, Color[] pal) {
        if ("glasses".equals(accessory)) {
            g.setColor(new Color(255, 255, 255, 235));
            g.setStroke(new BasicStroke(4.5f));
            g.drawOval(90, 108, 34, 28);
            g.drawOval(132, 108, 34, 28);
            g.drawLine(124, 122, 132, 122);
        } else if ("headphones".equals(accessory)) {
            g.setColor(new Color(250, 204, 21));
            g.setStroke(new BasicStroke(8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawArc(64, 54, 128, 128, 0, 180);
            g.setColor(new Color(30, 41, 59));
            g.fillRoundRect(56, 104, 22, 46, 12, 12);
            g.fillRoundRect(178, 104, 22, 46, 12, 12);
        } else if ("crown".equals(accessory)) {
            g.setColor(new Color(250, 204, 21));
            g.fillPolygon(new int[]{88, 96, 112, 128, 144, 160, 168}, new int[]{72, 42, 60, 34, 60, 42, 72}, 7);
        } else if ("beret".equals(accessory)) {
            g.setColor(pal[2]);
            g.fillOval(72, 46, 114, 42);
            g.fillOval(122, 38, 14, 14);
        } else if ("stars".equals(accessory)) {
            g.setColor(new Color(254, 240, 138));
            g.fillOval(42, 54, 12, 12);
            g.fillOval(196, 62, 14, 14);
            g.fillOval(188, 182, 10, 10);
            g.fillOval(50, 166, 9, 9);
        }
    }

    static void drawClubEmblem(Graphics2D g, String icon, Color[] pal, String initials) {
        g.setColor(new Color(255, 255, 255, 242));
        Stroke prev = g.getStroke();
        switch (icon == null ? "book" : icon) {
            case "comic": {
                // Manga 2x2 panels + speech burst
                g.setStroke(new BasicStroke(6f));
                g.drawRoundRect(52, 52, 70, 68, 10, 10);
                g.drawRoundRect(134, 52, 70, 68, 10, 10);
                g.drawRoundRect(52, 132, 152, 70, 10, 10);
                g.setColor(pal[2]);
                g.fillPolygon(new int[]{128, 142, 174, 148, 160, 128, 96, 108, 82, 114},
                    new int[]{80, 106, 102, 124, 154, 138, 154, 124, 102, 106}, 10);
                break;
            }
            case "planet": {
                // Ringed Sci-Fi Saturn planet + stars
                g.fillOval(78, 78, 100, 100);
                g.setColor(pal[0]);
                g.fillOval(100, 96, 22, 22);
                g.setColor(pal[2]);
                g.setStroke(new BasicStroke(10f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawArc(34, 104, 188, 52, -25, 230);
                g.setColor(Color.WHITE);
                g.fillOval(56, 56, 12, 12);
                g.fillOval(192, 66, 10, 10);
                g.fillOval(182, 186, 12, 12);
                break;
            }
            case "headphones": {
                g.setStroke(new BasicStroke(14f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawArc(58, 56, 140, 134, 0, 180);
                g.fillRoundRect(48, 116, 34, 72, 18, 18);
                g.fillRoundRect(174, 116, 34, 72, 18, 18);
                g.setColor(pal[2]);
                g.setStroke(new BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(108, 154, 108, 132);
                g.drawLine(128, 166, 128, 118);
                g.drawLine(148, 154, 148, 132);
                break;
            }
            case "vinyl": {
                g.setColor(new Color(20, 20, 24));
                g.fillOval(44, 44, 168, 168);
                g.setColor(new Color(255, 255, 255, 70));
                g.setStroke(new BasicStroke(3f));
                g.drawOval(62, 62, 132, 132);
                g.drawOval(78, 78, 100, 100);
                g.setColor(pal[2]);
                g.fillOval(94, 94, 68, 68);
                g.setColor(new Color(20, 20, 24));
                g.fillOval(120, 120, 16, 16);
                break;
            }
            case "palette": {
                g.fillOval(50, 62, 156, 136);
                g.setColor(pal[0]);
                g.fillOval(146, 142, 34, 34);
                g.setColor(new Color(244, 63, 94)); g.fillOval(82, 92, 22, 22);
                g.setColor(new Color(250, 204, 21)); g.fillOval(118, 78, 22, 22);
                g.setColor(new Color(56, 189, 248)); g.fillOval(154, 94, 22, 22);
                g.setColor(new Color(52, 211, 153)); g.fillOval(76, 134, 22, 22);
                break;
            }
            case "coffee": {
                g.fillRoundRect(68, 96, 104, 96, 22, 22);
                g.setStroke(new BasicStroke(12f));
                g.drawArc(152, 110, 44, 54, -90, 180);
                g.setColor(pal[2]);
                g.setStroke(new BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(98, 76, 98, 54);
                g.drawLine(122, 76, 122, 48);
                g.drawLine(146, 76, 146, 54);
                break;
            }
            case "sparkles": {
                int[] xs = {128, 148, 206, 148, 128, 108, 50, 108};
                int[] ys = {46, 108, 128, 148, 210, 148, 128, 108};
                g.fillPolygon(xs, ys, 8);
                g.setColor(pal[2]);
                g.fillOval(176, 54, 24, 24);
                g.fillOval(56, 174, 20, 20);
                break;
            }
            case "film": {
                g.setStroke(new BasicStroke(8f));
                g.drawRoundRect(50, 68, 156, 120, 18, 18);
                g.fillRect(50, 68, 156, 30);
                g.setColor(pal[2]);
                g.fillPolygon(new int[]{114, 156, 114}, new int[]{114, 138, 162}, 3);
                break;
            }
            case "quill": {
                g.fillPolygon(new int[]{188, 146, 80, 68, 116, 174}, new int[]{56, 72, 144, 198, 176, 104}, 6);
                g.setColor(pal[0]);
                g.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(72, 194, 168, 78);
                break;
            }
            case "book":
            default: {
                // Crisp open book emblem
                g.fillRoundRect(48, 72, 74, 112, 14, 14);
                g.fillRoundRect(134, 72, 74, 112, 14, 14);
                g.setColor(pal[0]);
                g.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(64, 102, 106, 102);
                g.drawLine(64, 126, 106, 126);
                g.drawLine(64, 150, 96, 150);
                g.drawLine(150, 102, 192, 102);
                g.drawLine(150, 126, 192, 126);
                g.drawLine(150, 150, 182, 150);
                break;
            }
        }
        g.setStroke(prev);
    }

    static byte[] gzipBytes(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(raw.length / 2);
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) { gz.write(raw); }
        return baos.toByteArray();
    }

    static String sha256Hex(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Long.toHexString(Arrays.hashCode(data));
        }
    }

    static int safeInt(String s, int def) {
        try { return s != null ? Integer.parseInt(s.trim()) : def; } catch (Exception e) { return def; }
    }

    static long safeLong(String s, long def) {
        try { return s != null ? Long.parseLong(s.trim()) : def; } catch (Exception e) { return def; }
    }

    static double safeDouble(String s, double def) {
        try { return s != null ? Double.parseDouble(s.trim()) : def; } catch (Exception e) { return def; }
    }

    static Map<String, Object> clubSummary(Map<String, Object> c) {
        int cid = ((Number) c.get("id")).intValue();
        Map<String, Object> out = new LinkedHashMap<>(c);
        out.put("membersCount", CLUB_MEMBER_IDS.getOrDefault(cid, Collections.emptySet()).size());
        out.put("pendingApplicationsCount", CLUB_APPLICATIONS.getOrDefault(cid, Collections.emptyList()).size());
        out.put("avatarUrl", clubAvatarUrl(cid));
        Map<String, String> spec = AVATAR_SPECS.get("club:" + cid);
        if (spec != null) {
            out.put("avatarBg", spec.getOrDefault("bg", "indigo"));
            out.put("avatarIcon", spec.getOrDefault("style", "book"));
        }
        return out;
    }

    static Map<String, Object> personRow(Map<String, Object> p) {
        long pid = ((Number) p.get("id")).longValue();
        return map("id", pid, "name", p.get("name"), "handle", p.get("handle"), "url", p.get("url"),
            "avatarUrl", personAvatarUrl(pid),
            "bio", p.get("bio"), "following", p.get("following"), "mutualClubs", p.get("mutualClubsCount"),
            "canBlock", true, "canFollow", true);
    }

    static Map<String, Object> postCard(Map<String, Object> p) {
        long id = ((Number) p.get("id")).longValue();
        long authorId = ((Number) p.getOrDefault("authorId", 0L)).longValue();
        int clubId = ((Number) p.getOrDefault("clubId", 1)).intValue();
        String authorAv = personAvatarUrl(authorId > 0 ? authorId : 1L);
        String clubAv = clubAvatarUrl(clubId);
        Map<String, Object> c = new LinkedHashMap<>(p);
        c.put("saved", SAVED.contains(id));
        c.put("canDelete", authorId == 1L);
        c.put("repliesCount", REPLIES.getOrDefault(id, Collections.emptyList()).size());
        c.put("emojis", EMOJIS.getOrDefault(id, Collections.emptyMap()));
        c.put("myEmojis", new ArrayList<>(MY_EMOJIS.getOrDefault(id, Collections.emptySet())));
        if (POLLS.containsKey(id)) c.put("poll", POLLS.get(id));
        if (BUDDY_READS.containsKey(id)) c.put("buddyRead", BUDDY_READS.get(id));
        c.put("clubAvatarUrl", clubAv);
        c.put("authorAvatarUrl", authorAv);
        c.put("authorProfile", map("id", authorId, "url", "/u/" + p.get("handle"), "avatarUrl", authorAv));
        c.put("labels", p.get("flair") != null ? Collections.singletonList(p.get("flair")) : Collections.emptyList());
        c.put("reportReasons", Arrays.asList("Spam or off-topic", "Unmarked spoilers", "Harassment"));
        c.put("reported", false);
        c.put("canLike", true);
        c.put("canReact", true);
        return c;
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    static Map<String, String> mapStr(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    static String jsonStr(String json, String key) {
        if (json == null) return null;
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    static double jsonDouble(String json, String key, double fallback) {
        if (json == null) return fallback;
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : fallback;
    }

    static Map<String, String> parseQuery(String raw) {
        Map<String, String> m = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return m;
        for (String pair : raw.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) m.put(URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8),
                URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    static void sendHtml(HttpExchange ex, int status, String html) throws IOException {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    static void sendJsonRaw(HttpExchange ex, int status, Object obj, boolean useGzip) throws IOException {
        byte[] raw = toJson(obj).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "private, no-store");
        byte[] out = raw;
        if (useGzip && raw.length >= GZIP_MIN_BYTES) {
            out = gzipBytes(raw);
            ex.getResponseHeaders().set("Content-Encoding", "gzip");
            ex.getResponseHeaders().set("Vary", "Accept-Encoding");
        }
        ex.sendResponseHeaders(status, out.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(out); }
    }

    static String envOrEmpty(String name) {
        String v = System.getenv(name);
        return v == null ? "" : v.trim();
    }

    static boolean isSafePublicHost(String host) {
        if (host == null || host.isBlank()) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.equals("localhost") || lower.endsWith(".local") || lower.endsWith(".internal")) return false;
        try {
            InetAddress[] addrs = InetAddress.getAllByName(host);
            if (addrs.length == 0) return false;
            for (InetAddress a : addrs) {
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                    || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
                byte[] b = a.getAddress();
                if (b.length == 4) {
                    int b0 = b[0] & 0xFF, b1 = b[1] & 0xFF;
                    if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return false; // CGNAT 100.64.0.0/10
                    if (b0 == 0 || b0 == 127 || b0 == 10) return false;
                    if (b0 == 169 && b1 == 254) return false; // Cloud metadata
                } else if (b.length == 16) {
                    int b0 = b[0] & 0xFF;
                    if ((b0 & 0xFE) == 0xFC) return false; // IPv6 ULA fc00::/7
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static void handleRssProxy(HttpExchange ex, String rawUrl) throws IOException {
        if (rawUrl == null || rawUrl.isBlank()) {
            sendJsonRaw(ex, 400, map("error", "missing-url"), false);
            return;
        }
        String cleanUrl = rawUrl.trim();
        URI parsed;
        try {
            parsed = new URI(cleanUrl);
        } catch (Exception e) {
            sendJsonRaw(ex, 400, map("error", "invalid-url"), false);
            return;
        }
        String scheme = parsed.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))) {
            sendJsonRaw(ex, 400, map("error", "invalid-scheme"), false);
            return;
        }
        if (!isSafePublicHost(parsed.getHost())) {
            sendJsonRaw(ex, 403, map("error", "blocked-host"), false);
            return;
        }
        long now = System.currentTimeMillis();
        CachedRss hit = RSS_PROXY_CACHE.get(cleanUrl);
        if (hit != null && hit.expiresAtMs > now) {
            RSS_PROXY_HITS.incrementAndGet();
            sendRssBytes(ex, hit);
            return;
        }

        // Follow up to 4 safe redirects with GZIP + streaming early-stop for >6 MB podcast feeds
        String current = cleanUrl;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 5; hop++) {
                URI u = new URI(current);
                if (!isSafePublicHost(u.getHost())) {
                    sendJsonRaw(ex, 403, map("error", "blocked-redirect-host"), false);
                    return;
                }
                conn = (HttpURLConnection) u.toURL().openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("User-Agent", "InkframeWebProxy/1.0 (+https://inkframe.dev)");
                conn.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml;q=0.9, */*;q=0.5");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isBlank()) { sendJsonRaw(ex, 502, map("error", "bad-redirect"), false); return; }
                    current = u.resolve(loc.trim()).toString();
                    continue;
                }
                if (code == 401 || code == 403) {
                    sendJsonRaw(ex, 403, map("error", "publisher-restricted-rss", "upstreamStatus", code), false);
                    return;
                }
                if (code < 200 || code >= 300) {
                    sendJsonRaw(ex, 502, map("error", "upstream-http-" + code), false);
                    return;
                }
                InputStream rawIn = conn.getInputStream();
                boolean isGz = "gzip".equalsIgnoreCase(conn.getContentEncoding());
                InputStream in = isGz ? new GZIPInputStream(rawIn) : rawIn;
                String xml = readRssStreamPrefix(in, 96, 3 * 1024 * 1024, 16 * 1024 * 1024);
                in.close();
                CachedRss cached = new CachedRss(xml.getBytes(StandardCharsets.UTF_8), "application/xml; charset=utf-8", RSS_CACHE_TTL_MS);
                if (RSS_PROXY_CACHE.size() >= RSS_CACHE_MAX_ENTRIES) {
                    RSS_PROXY_CACHE.entrySet().removeIf(e -> e.getValue().expiresAtMs <= now);
                    if (RSS_PROXY_CACHE.size() >= RSS_CACHE_MAX_ENTRIES) RSS_PROXY_CACHE.clear();
                }
                RSS_PROXY_CACHE.put(cleanUrl, cached);
                sendRssBytes(ex, cached);
                return;
            }
            sendJsonRaw(ex, 502, map("error", "too-many-redirects"), false);
        } catch (Exception e) {
            sendJsonRaw(ex, 502, map("error", "proxy-fetch-failed"), false);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String readRssStreamPrefix(InputStream in, int maxItems, int softBytes, int hardBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
        byte[] buf = new byte[16384];
        int total = 0;
        int items = 0;
        int lastCloseEnd = -1;
        boolean atom = false;
        String tail = "";
        int n;
        while ((n = in.read(buf)) >= 0) {
            int allowed = Math.min(n, hardBytes - total);
            if (allowed > 0) {
                out.write(buf, 0, allowed);
                String chunk = new String(buf, 0, allowed, StandardCharsets.UTF_8);
                String combined = tail + chunk;
                int baseOffset = total - tail.length();
                int pos = 0;
                while (true) {
                    int ri = combined.indexOf("</item>", pos);
                    int ai = combined.indexOf("</entry>", pos);
                    int hit = (ri >= 0 && (ai < 0 || ri < ai)) ? ri : ai;
                    if (hit < 0) break;
                    boolean isAtomHit = (hit == ai);
                    if (isAtomHit) atom = true;
                    int tagLen = isAtomHit ? 8 : 7;
                    items++;
                    lastCloseEnd = baseOffset + hit + tagLen;
                    pos = hit + tagLen;
                }
                tail = combined.length() > 16 ? combined.substring(combined.length() - 16) : combined;
                total += allowed;
            }
            if (items >= maxItems || (total >= softBytes && items >= 12) || total >= hardBytes) break;
        }
        String xml = out.toString(StandardCharsets.UTF_8);
        if (lastCloseEnd > 0 && lastCloseEnd < xml.length() && !xml.contains("</rss>") && !xml.contains("</feed>")) {
            return xml.substring(0, lastCloseEnd) + (atom ? "\n</feed>" : "\n</channel></rss>");
        }
        return xml;
    }

    static boolean isRestrictedFullTextHost(String host) {
        if (host == null || host.isBlank()) return true;
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.startsWith("www.")) lower = lower.substring(4);
        for (String blocked : RESTRICTED_FULL_TEXT_HOSTS) {
            if (lower.equals(blocked) || lower.endsWith("." + blocked)) return true;
        }
        return false;
    }

    static void handleArticleProxy(HttpExchange ex, String rawUrl) throws IOException {
        if (rawUrl == null || rawUrl.isBlank()) {
            sendJsonRaw(ex, 400, map("error", "missing-url"), false);
            return;
        }
        String cleanUrl = rawUrl.trim();
        URI parsed;
        try {
            parsed = new URI(cleanUrl);
        } catch (Exception e) {
            sendJsonRaw(ex, 400, map("error", "invalid-url"), false);
            return;
        }
        String scheme = parsed.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))) {
            sendJsonRaw(ex, 400, map("error", "invalid-scheme"), false);
            return;
        }
        if (isRestrictedFullTextHost(parsed.getHost())) {
            sendJsonRaw(ex, 403, map("error", "restricted-by-publisher"), false);
            return;
        }
        if (!isSafePublicHost(parsed.getHost())) {
            sendJsonRaw(ex, 403, map("error", "blocked-host"), false);
            return;
        }
        long now = System.currentTimeMillis();
        CachedRss hit = ARTICLE_PROXY_CACHE.get(cleanUrl);
        if (hit != null && hit.expiresAtMs > now) {
            sendRssBytes(ex, hit);
            return;
        }

        String current = cleanUrl;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 5; hop++) {
                URI u = new URI(current);
                if (isRestrictedFullTextHost(u.getHost())) {
                    sendJsonRaw(ex, 403, map("error", "restricted-by-publisher"), false);
                    return;
                }
                if (!isSafePublicHost(u.getHost())) {
                    sendJsonRaw(ex, 403, map("error", "blocked-redirect-host"), false);
                    return;
                }
                conn = (HttpURLConnection) u.toURL().openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("User-Agent", "InkFrameFeeds/1.0 (+https://inkframe.dev)");
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isBlank()) { sendJsonRaw(ex, 502, map("error", "bad-redirect"), false); return; }
                    current = u.resolve(loc.trim()).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    sendJsonRaw(ex, 502, map("error", "upstream-http-" + code), false);
                    return;
                }
                String cacheControl = conn.getHeaderField("Cache-Control");
                String ccLower = cacheControl != null ? cacheControl.toLowerCase(Locale.ROOT) : "";
                if (ccLower.contains("no-store") || ccLower.contains("private")) {
                    sendJsonRaw(ex, 403, map("error", "restricted-by-publisher"), false);
                    return;
                }
                String ct = conn.getContentType();
                String ctLower = ct != null ? ct.toLowerCase(Locale.ROOT) : "";
                if (!ctLower.isEmpty() && !ctLower.contains("html") && !ctLower.contains("xml") && !ctLower.contains("text/")) {
                    sendJsonRaw(ex, 415, map("error", "unsupported-media-type"), false);
                    return;
                }
                InputStream rawIn = conn.getInputStream();
                boolean isGz = "gzip".equalsIgnoreCase(conn.getContentEncoding());
                InputStream in = isGz ? new GZIPInputStream(rawIn) : rawIn;
                ByteArrayOutputStream out = new ByteArrayOutputStream(32768);
                byte[] buf = new byte[16384];
                int total = 0;
                int maxBytes = 1536 * 1024;
                int n;
                while ((n = in.read(buf)) >= 0) {
                    int allowed = Math.min(n, maxBytes - total);
                    if (allowed > 0) { out.write(buf, 0, allowed); total += allowed; }
                    if (total >= maxBytes) break;
                }
                in.close();
                String html = out.toString(StandardCharsets.UTF_8);
                String prefixLower = html.substring(0, Math.min(16000, html.length())).toLowerCase(Locale.ROOT);
                if (prefixLower.contains("noarchive")
                    || prefixLower.contains("\"isaccessibleforfree\":false")
                    || prefixLower.contains("\"isaccessibleforfree\": false")
                    || prefixLower.contains("content=\"paywall\"")) {
                    sendJsonRaw(ex, 403, map("error", "restricted-by-publisher"), false);
                    return;
                }
                CachedRss cached = new CachedRss(html.getBytes(StandardCharsets.UTF_8), "text/html; charset=utf-8", ARTICLE_CACHE_TTL_MS);
                if (ARTICLE_PROXY_CACHE.size() >= ARTICLE_CACHE_MAX_ENTRIES) {
                    ARTICLE_PROXY_CACHE.entrySet().removeIf(e -> e.getValue().expiresAtMs <= now);
                    if (ARTICLE_PROXY_CACHE.size() >= ARTICLE_CACHE_MAX_ENTRIES) ARTICLE_PROXY_CACHE.clear();
                }
                ARTICLE_PROXY_CACHE.put(cleanUrl, cached);
                sendRssBytes(ex, cached);
                return;
            }
            sendJsonRaw(ex, 502, map("error", "too-many-redirects"), false);
        } catch (Exception e) {
            sendJsonRaw(ex, 502, map("error", "article-fetch-failed"), false);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static void sendRssBytes(HttpExchange ex, CachedRss rss) throws IOException {
        ex.getResponseHeaders().set("Content-Type", rss.contentType);
        ex.getResponseHeaders().set("Cache-Control", "public, max-age=300");
        boolean useGz = acceptsGzip(ex) && rss.gzipped != null;
        byte[] body = useGz ? rss.gzipped : rss.raw;
        if (useGz) ex.getResponseHeaders().set("Content-Encoding", "gzip");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    static boolean tryServeStaticWeb(HttpExchange ex, String rawPath, boolean headOnly) throws IOException {
        File root = webRootDir;
        if (root == null) return false;
        String clean = (rawPath == null || rawPath.isEmpty() || rawPath.equals("/")) ? "/index.html" : rawPath;
        File target = new File(root, clean.substring(1)).getCanonicalFile();
        if (!target.getPath().startsWith(root.getPath())) return false;
        if (target.isDirectory()) target = new File(target, "index.html").getCanonicalFile();
        if (!target.isFile()) {
            // SPA fallback for clean browser URLs without extensions
            if (!clean.contains(".")) {
                target = new File(root, "index.html").getCanonicalFile();
                if (!target.isFile()) return false;
            } else {
                return false;
            }
        }
        String name = target.getName().toLowerCase(Locale.ROOT);
        String mime = "application/octet-stream";
        if (name.endsWith(".html")) mime = "text/html; charset=utf-8";
        else if (name.endsWith(".js") || name.endsWith(".mjs")) mime = "application/javascript; charset=utf-8";
        else if (name.endsWith(".wasm")) mime = "application/wasm";
        else if (name.endsWith(".css")) mime = "text/css; charset=utf-8";
        else if (name.endsWith(".json") || name.endsWith(".webmanifest")) mime = "application/manifest+json; charset=utf-8";
        else if (name.endsWith(".svg")) mime = "image/svg+xml";
        else if (name.endsWith(".png")) mime = "image/png";
        else if (name.endsWith(".jpg") || name.endsWith(".jpeg")) mime = "image/jpeg";
        else if (name.endsWith(".ico")) mime = "image/x-icon";
        else if (name.endsWith(".ogg")) mime = "audio/ogg";
        else if (name.endsWith(".mp3")) mime = "audio/mpeg";
        else if (name.endsWith(".txt")) mime = "text/plain; charset=utf-8";

        byte[] data = java.nio.file.Files.readAllBytes(target.toPath());
        String etag = "\"" + sha256Hex(data).substring(0, 16) + "\"";
        ex.getResponseHeaders().set("Content-Type", mime);
        ex.getResponseHeaders().set("ETag", etag);
        ex.getResponseHeaders().set("Accept-Ranges", "bytes");
        ex.getResponseHeaders().set("Cache-Control", mime.startsWith("audio/") ? "public, max-age=86400" : "no-cache");
        String rangeHeader = ex.getRequestHeaders().getFirst("Range");
        if (!headOnly && rangeHeader != null && rangeHeader.startsWith("bytes=") && data.length > 0) {
            try {
                String spec = rangeHeader.substring(6).split(",")[0].trim();
                String[] parts = spec.split("-", -1);
                int start = parts[0].isEmpty() ? 0 : Math.max(0, Integer.parseInt(parts[0]));
                int end = (parts.length > 1 && !parts[1].isEmpty()) ? Math.min(data.length - 1, Integer.parseInt(parts[1])) : data.length - 1;
                if (start <= end && start < data.length) {
                    int len = end - start + 1;
                    ex.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + data.length);
                    ex.sendResponseHeaders(206, len);
                    try (OutputStream os = ex.getResponseBody()) { os.write(data, start, len); }
                    return true;
                }
            } catch (Exception ignored) { /* fall through to full 200 */ }
        }
        String inm = ex.getRequestHeaders().getFirst("If-None-Match");
        if (inm != null && etagMatches(inm, etag)) {
            REQ_304.incrementAndGet();
            ex.sendResponseHeaders(304, -1);
            ex.close();
            return true;
        }
        if (headOnly) {
            ex.sendResponseHeaders(200, -1);
            ex.close();
        } else {
            ex.sendResponseHeaders(200, data.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(data); }
        }
        return true;
    }

    static String toJson(Object o) {
        if (o == null) return "null";
        if (o instanceof Boolean || o instanceof Number) return o.toString();
        if (o instanceof String) {
            String s = (String) o;
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "") + "\"";
        }
        if (o instanceof Collection<?>) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object item : (Collection<?>) o) {
                if (!first) sb.append(',');
                sb.append(toJson(item));
                first = false;
            }
            return sb.append(']').toString();
        }
        if (o instanceof Map<?, ?>) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                if (!first) sb.append(',');
                sb.append(toJson(String.valueOf(e.getKey()))).append(':').append(toJson(e.getValue()));
                first = false;
            }
            return sb.append('}').toString();
        }
        return toJson(o.toString());
    }
}
