package dev.inkframe

import java.net.URI
import java.util.Locale
import kotlin.math.exp

internal enum class FeedPillar(val id: String, val label: String) {
    SCIENCE("science", "Science"),
    IDEAS("ideas", "Ideas"),
    TECHNOLOGY("technology", "Technology"),
    WORLD("world", "World"),
    CUSTOM("custom", "Custom"),
    ;

    companion object {
        val corePillars = listOf(SCIENCE, IDEAS, TECHNOLOGY, WORLD)

        fun fromId(raw: String?): FeedPillar =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) || it.label.equals(raw?.trim(), ignoreCase = true) }
                ?: CUSTOM
    }
}

internal enum class FeedContentPolicy(val id: String, val badgeLabel: String) {
    /** Publisher distributes full text via RSS/Atom or under open Creative Commons / nonprofit open-access terms. */
    OPEN_FULL_TEXT("open_full_text", "Full article"),

    /** Publisher retains full-text rights or subscription gate; Inkframe shows official RSS metadata/summary and opens the original article. */
    PUBLISHER_EXCERPT_ONLY("publisher_excerpt", "Summary"),
    ;

    companion object {
        fun fromId(raw: String?): FeedContentPolicy =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PUBLISHER_EXCERPT_ONLY
    }
}

internal data class EssentialFeedPreset(
    val title: String,
    val feedUrl: String,
    val siteUrl: String,
    val pillar: FeedPillar,
    val contentPolicy: FeedContentPolicy,
    val licenseNote: String,
    val qualityWeight: Double = 1.0,
    val typicalReadMinutes: Int = 5,
    val preloadedByDefault: Boolean = true,
)

/**
 * Curated Essential Daily Reading catalog, cross-source deduplicator, diversity-aware
 * daily 10–15 article ranker, and publisher copyright / full-text licensing policy engine.
 *
 * Strictly zero fabricated articles or summaries: every card comes verbatim from live
 * publisher RSS/Atom feeds, and full-text reading is enabled only where publishers legally
 * provide full text in their feed or under open-access licensing.
 */
internal object DailyReadingEngine {
    const val DEFAULT_DAILY_TARGET = 14
    const val MIN_DAILY_TARGET = 10
    const val MAX_DAILY_TARGET = 15
    const val AUTO_REFRESH_STALE_MS = 30L * 60_000L

    /**
     * All 10 required Essential Daily Reading sources + 4 live-verified high-signal complements
     * (one per pillar) organized into Science, Ideas, Technology, and World.
     * Every source is preloaded once on first run and remains 100% optional to unsubscribe from.
     */
    val preloadedSources: List<EssentialFeedPreset> = listOf(
        // === SCIENCE ===
        EssentialFeedPreset(
            title = "Quanta Magazine",
            feedUrl = "https://www.quantamagazine.org/feed/",
            siteUrl = "https://www.quantamagazine.org",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Simons Foundation editorial · Open RSS & full article on quantamagazine.org",
            qualityWeight = 1.18,
            typicalReadMinutes = 8,
        ),
        EssentialFeedPreset(
            title = "Nautilus",
            feedUrl = "https://nautil.us/feed",
            siteUrl = "https://nautil.us",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© Nautilus · Official RSS summary · Full essay hosted on nautil.us",
            qualityWeight = 1.12,
            typicalReadMinutes = 7,
        ),
        EssentialFeedPreset(
            title = "ScienceDaily",
            feedUrl = "https://www.sciencedaily.com/rss/top.xml",
            siteUrl = "https://www.sciencedaily.com",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© ScienceDaily · Research summaries · Original release on sciencedaily.com",
            qualityWeight = 0.94,
            typicalReadMinutes = 3,
        ),
        EssentialFeedPreset(
            title = "Knowable Magazine",
            feedUrl = "https://knowablemagazine.org/rss",
            siteUrl = "https://knowablemagazine.org",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Annual Reviews · CC BY-ND 4.0 open science journalism",
            qualityWeight = 1.08,
            typicalReadMinutes = 7,
        ),

        // === IDEAS ===
        EssentialFeedPreset(
            title = "Aeon",
            feedUrl = "https://aeon.co/feed.rss",
            siteUrl = "https://aeon.co",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Aeon Media Group · Open-access essays · Attribution preserved",
            qualityWeight = 1.18,
            typicalReadMinutes = 10,
        ),
        EssentialFeedPreset(
            title = "The Conversation",
            feedUrl = "https://theconversation.com/us/articles.atom",
            siteUrl = "https://theconversation.com",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "The Conversation · CC BY-ND 4.0 full-text academic journalism",
            qualityWeight = 1.10,
            typicalReadMinutes = 5,
        ),
        EssentialFeedPreset(
            title = "Psyche",
            feedUrl = "https://psyche.co/feed.rss",
            siteUrl = "https://psyche.co",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Aeon Media Group · Open psychology & philosophy guides",
            qualityWeight = 1.06,
            typicalReadMinutes = 7,
        ),

        // === TECHNOLOGY ===
        EssentialFeedPreset(
            title = "MIT Technology Review",
            feedUrl = "https://www.technologyreview.com/feed/",
            siteUrl = "https://www.technologyreview.com",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© MIT Technology Review · RSS excerpt · Read full piece on technologyreview.com",
            qualityWeight = 1.15,
            typicalReadMinutes = 6,
        ),
        EssentialFeedPreset(
            title = "Rest of World",
            feedUrl = "https://restofworld.org/feed/latest",
            siteUrl = "https://restofworld.org",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Rest of World · Nonprofit global technology journalism",
            qualityWeight = 1.14,
            typicalReadMinutes = 6,
        ),
        EssentialFeedPreset(
            title = "WIRED",
            feedUrl = "https://www.wired.com/feed/rss",
            siteUrl = "https://www.wired.com",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© Condé Nast / WIRED · RSS summary · Read full story on wired.com",
            qualityWeight = 1.02,
            typicalReadMinutes = 5,
        ),
        EssentialFeedPreset(
            title = "IEEE Spectrum",
            feedUrl = "https://spectrum.ieee.org/feeds/feed.rss",
            siteUrl = "https://spectrum.ieee.org",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© IEEE Spectrum · Engineering & AI reporting · Read on spectrum.ieee.org",
            qualityWeight = 1.05,
            typicalReadMinutes = 5,
        ),

        // === WORLD ===
        EssentialFeedPreset(
            title = "BBC World News",
            feedUrl = "https://feeds.bbci.co.uk/news/world/rss.xml",
            siteUrl = "https://www.bbc.com/news/world",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© BBC · Official World RSS headlines & summaries · Read on bbc.com",
            qualityWeight = 1.08,
            typicalReadMinutes = 3,
        ),
        EssentialFeedPreset(
            title = "The Economist",
            feedUrl = "https://www.economist.com/the-world-this-week/rss.xml",
            siteUrl = "https://www.economist.com",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© The Economist · Subscriber publication · Opens on economist.com",
            qualityWeight = 1.16,
            typicalReadMinutes = 5,
        ),
        EssentialFeedPreset(
            title = "The Guardian World",
            feedUrl = "https://www.theguardian.com/world/rss",
            siteUrl = "https://www.theguardian.com/world",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© Guardian News & Media · Official World RSS · Full story on theguardian.com",
            qualityWeight = 1.06,
            typicalReadMinutes = 4,
        ),
    )

    /** Additional live-verified high-signal editorial sources users can optionally add in 1 tap. */
    val optionalDirectory: List<EssentialFeedPreset> = listOf(
        EssentialFeedPreset(
            title = "Nature",
            feedUrl = "https://www.nature.com/nature.rss",
            siteUrl = "https://www.nature.com",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© Springer Nature · Science journal dispatch",
            qualityWeight = 1.12,
            typicalReadMinutes = 6,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Undark Magazine",
            feedUrl = "https://undark.org/feed/",
            siteUrl = "https://undark.org",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Knight Science Journalism at MIT · Open nonprofit reporting",
            qualityWeight = 1.10,
            typicalReadMinutes = 8,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Our World in Data",
            feedUrl = "https://ourworldindata.org/atom.xml",
            siteUrl = "https://ourworldindata.org",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Our World in Data · CC BY 4.0 open research & global data",
            qualityWeight = 1.14,
            typicalReadMinutes = 6,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "The Public Domain Review",
            feedUrl = "https://publicdomainreview.org/rss.xml",
            siteUrl = "https://publicdomainreview.org",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "The Public Domain Review · CC BY-SA 3.0 essays on art, history & ideas",
            qualityWeight = 1.12,
            typicalReadMinutes = 9,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "ProPublica",
            feedUrl = "https://www.propublica.org/feeds/propublica/main",
            siteUrl = "https://www.propublica.org",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "ProPublica · CC BY-NC-ND 3.0 investigative journalism",
            qualityWeight = 1.15,
            typicalReadMinutes = 9,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Ars Technica",
            feedUrl = "https://feeds.arstechnica.com/arstechnica/index",
            siteUrl = "https://arstechnica.com",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© Condé Nast / Ars Technica · Tech & science journalism",
            qualityWeight = 1.04,
            typicalReadMinutes = 6,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "New Scientist",
            feedUrl = "https://www.newscientist.com/feed/",
            siteUrl = "https://www.newscientist.com",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "© New Scientist · Subscriber science weekly",
            qualityWeight = 1.04,
            typicalReadMinutes = 5,
            preloadedByDefault = false,
        ),
        // === LIVE-VERIFIED PUBLIC DOMAIN & OPEN-ACCESS EXPANSION ===
        EssentialFeedPreset(
            title = "NASA Breaking News",
            feedUrl = "https://www.nasa.gov/rss/dyn/breaking_news.rss",
            siteUrl = "https://www.nasa.gov",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "NASA · Public domain space & science dispatches",
            qualityWeight = 1.10,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Phys.org Science",
            feedUrl = "https://phys.org/rss-feed/",
            siteUrl = "https://phys.org",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "Phys.org · Daily physics, tech & earth research summaries",
            qualityWeight = 1.02,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "BBC Science & Environment",
            feedUrl = "https://feeds.bbci.co.uk/news/science_and_environment/rss.xml",
            siteUrl = "https://www.bbc.com/news/science_and_environment",
            pillar = FeedPillar.SCIENCE,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "BBC · Science & climate reporting on bbc.com",
            qualityWeight = 1.06,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Open Culture",
            feedUrl = "https://www.openculture.com/feed",
            siteUrl = "https://www.openculture.com",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Open Culture · Free cultural, literary & educational finds",
            qualityWeight = 1.08,
            typicalReadMinutes = 5,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "The Marginalian",
            feedUrl = "https://www.themarginalian.org/feed/",
            siteUrl = "https://www.themarginalian.org",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "The Marginalian · Essays on literature, science, art & philosophy",
            qualityWeight = 1.14,
            typicalReadMinutes = 8,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Longreads",
            feedUrl = "https://longreads.com/feed/",
            siteUrl = "https://longreads.com",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "Longreads · Curated nonfiction essays & deep reporting",
            qualityWeight = 1.10,
            typicalReadMinutes = 10,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Literary Hub",
            feedUrl = "https://lithub.com/feed/",
            siteUrl = "https://lithub.com",
            pillar = FeedPillar.IDEAS,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "Literary Hub · Books, essays & writing culture",
            qualityWeight = 1.04,
            typicalReadMinutes = 6,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "The Markup",
            feedUrl = "https://themarkup.org/feeds/rss.xml",
            siteUrl = "https://themarkup.org",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "The Markup · Nonprofit investigative tech journalism (CC BY-NC-ND)",
            qualityWeight = 1.12,
            typicalReadMinutes = 7,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "EFF Deeplinks",
            feedUrl = "https://www.eff.org/rss/updates.xml",
            siteUrl = "https://www.eff.org",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Electronic Frontier Foundation · CC BY 3.0 digital rights & open web",
            qualityWeight = 1.06,
            typicalReadMinutes = 5,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "404 Media",
            feedUrl = "https://www.404media.co/rss/",
            siteUrl = "https://www.404media.co",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "404 Media · Independent technology & cybersecurity reporting",
            qualityWeight = 1.05,
            typicalReadMinutes = 5,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Simon Willison",
            feedUrl = "https://simonwillison.net/atom/everything/",
            siteUrl = "https://simonwillison.net",
            pillar = FeedPillar.TECHNOLOGY,
            contentPolicy = FeedContentPolicy.OPEN_FULL_TEXT,
            licenseNote = "Open engineering & AI research notes",
            qualityWeight = 1.06,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "NPR World News",
            feedUrl = "https://feeds.npr.org/1004/rss.xml",
            siteUrl = "https://www.npr.org/sections/world/",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "NPR · Public radio global journalism on npr.org",
            qualityWeight = 1.06,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Al Jazeera World",
            feedUrl = "https://www.aljazeera.com/xml/rss/all.xml",
            siteUrl = "https://www.aljazeera.com",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "Al Jazeera · International news & analysis",
            qualityWeight = 1.02,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "BBC Asia",
            feedUrl = "https://feeds.bbci.co.uk/news/world/asia/rss.xml",
            siteUrl = "https://www.bbc.com/news/world/asia",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "BBC · Asia & India regional news",
            qualityWeight = 1.05,
            typicalReadMinutes = 3,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "Scroll.in India",
            feedUrl = "https://feeds.feedburner.com/ScrollinArticles.rss",
            siteUrl = "https://scroll.in",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "Scroll.in · Independent Indian journalism & culture",
            qualityWeight = 1.06,
            typicalReadMinutes = 5,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "The Hindu National",
            feedUrl = "https://www.thehindu.com/news/national/feeder/default.rss",
            siteUrl = "https://www.thehindu.com",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "The Hindu · Indian national news on thehindu.com",
            qualityWeight = 1.05,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        EssentialFeedPreset(
            title = "The Indian Express",
            feedUrl = "https://indianexpress.com/feed/",
            siteUrl = "https://indianexpress.com",
            pillar = FeedPillar.WORLD,
            contentPolicy = FeedContentPolicy.PUBLISHER_EXCERPT_ONLY,
            licenseNote = "The Indian Express · India news & explainers",
            qualityWeight = 1.04,
            typicalReadMinutes = 4,
            preloadedByDefault = false,
        ),
        // === EXPANDED LIVE-VERIFIED OPEN SCIENCE, IDEAS, TECH & WORLD DIRECTORY ===
        EssentialFeedPreset("Live Science", "https://www.livescience.com/feeds/all", "https://www.livescience.com", FeedPillar.SCIENCE, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Live Science · Daily discoveries across space, health & earth", 1.01, 4, false),
        EssentialFeedPreset("Space.com", "https://www.space.com/feeds/all", "https://www.space.com", FeedPillar.SCIENCE, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Space.com · Astronomy, rockets & spaceflight reporting", 1.01, 4, false),
        EssentialFeedPreset("ESA Space Science", "https://www.esa.int/rssfeed/Our_Activities/Space_Science", "https://www.esa.int", FeedPillar.SCIENCE, FeedContentPolicy.OPEN_FULL_TEXT, "European Space Agency · Open space mission updates", 1.08, 4, false),
        EssentialFeedPreset("Scientific American", "https://rss.sciam.com/ScientificAmerican-Global", "https://www.scientificamerican.com", FeedPillar.SCIENCE, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Scientific American · Global science essays & news", 1.12, 6, false),
        EssentialFeedPreset("New Atlas", "https://newatlas.com/index.rss", "https://newatlas.com", FeedPillar.SCIENCE, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "New Atlas · Emerging engineering, science & invention news", 1.02, 4, false),
        EssentialFeedPreset("MIT News", "https://news.mit.edu/rss/feed", "https://news.mit.edu", FeedPillar.SCIENCE, FeedContentPolicy.OPEN_FULL_TEXT, "MIT News Office · Open research releases from MIT", 1.11, 5, false),
        EssentialFeedPreset("PIB India Science & ISRO", "https://pib.gov.in/RssMain.aspx?ModId=6&Lang=1&Regid=3", "https://pib.gov.in", FeedPillar.SCIENCE, FeedContentPolicy.OPEN_FULL_TEXT, "Press Information Bureau · Open public Indian science dispatches", 1.04, 3, false),
        EssentialFeedPreset("Harvard Gazette", "https://news.harvard.edu/gazette/feed/", "https://news.harvard.edu/gazette", FeedPillar.IDEAS, FeedContentPolicy.OPEN_FULL_TEXT, "Harvard Gazette · Open university journalism on arts & science", 1.09, 5, false),
        EssentialFeedPreset("Big Think", "https://bigthink.com/feed/", "https://bigthink.com", FeedPillar.IDEAS, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Big Think · Expert perspectives on science, culture & philosophy", 1.05, 5, false),
        EssentialFeedPreset("Works in Progress", "https://worksinprogress.co/rss.xml", "https://worksinprogress.co", FeedPillar.IDEAS, FeedContentPolicy.OPEN_FULL_TEXT, "Works in Progress · Long-form essays on history & human progress", 1.15, 10, false),
        EssentialFeedPreset("Noema Magazine", "https://www.noemamag.com/feed/", "https://www.noemamag.com", FeedPillar.IDEAS, FeedContentPolicy.OPEN_FULL_TEXT, "Berggruen Institute · Global philosophy, governance & technology", 1.14, 9, false),
        EssentialFeedPreset("JSTOR Daily", "https://daily.jstor.org/feed/", "https://daily.jstor.org", FeedPillar.IDEAS, FeedContentPolicy.OPEN_FULL_TEXT, "JSTOR Daily · Free scholarly context behind today's world", 1.13, 6, false),
        EssentialFeedPreset("Colossal Art & Design", "https://www.thisiscolossal.com/feed/", "https://www.thisiscolossal.com", FeedPillar.IDEAS, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Colossal · Visual arts, architecture & creative craft", 1.06, 4, false),
        EssentialFeedPreset("Kottke.org", "https://feeds.kottke.org/main", "https://kottke.org", FeedPillar.IDEAS, FeedContentPolicy.OPEN_FULL_TEXT, "Kottke.org · Curated links across art, science & web culture", 1.08, 3, false),
        EssentialFeedPreset("Hacker News Best", "https://hnrss.org/best", "https://news.ycombinator.com", FeedPillar.TECHNOLOGY, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Hacker News · Community-curated engineering & startup links", 1.07, 4, false),
        EssentialFeedPreset("The Verge", "https://www.theverge.com/rss/index.xml", "https://www.theverge.com", FeedPillar.TECHNOLOGY, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "The Verge · Consumer technology, science & digital culture", 1.03, 4, false),
        EssentialFeedPreset("TechCrunch", "https://techcrunch.com/feed/", "https://techcrunch.com", FeedPillar.TECHNOLOGY, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "TechCrunch · Startups, venture capital & new products", 1.01, 4, false),
        EssentialFeedPreset("Lobsters Tech", "https://lobste.rs/rss", "https://lobste.rs", FeedPillar.TECHNOLOGY, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Lobsters · Computing-focused technical links & essays", 1.08, 5, false),
        EssentialFeedPreset("Linux Weekly News", "https://lwn.net/headlines/rss", "https://lwn.net", FeedPillar.TECHNOLOGY, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "LWN.net · Deep Linux, kernel & open-source reporting", 1.12, 7, false),
        EssentialFeedPreset("Cloudflare Blog", "https://blog.cloudflare.com/rss/", "https://blog.cloudflare.com", FeedPillar.TECHNOLOGY, FeedContentPolicy.OPEN_FULL_TEXT, "Cloudflare Engineering · Open internet scale & security writeups", 1.08, 7, false),
        EssentialFeedPreset("Mozilla Blog", "https://blog.mozilla.org/en/feed/", "https://blog.mozilla.org", FeedPillar.TECHNOLOGY, FeedContentPolicy.OPEN_FULL_TEXT, "Mozilla · Open web, privacy & browser technology", 1.05, 4, false),
        EssentialFeedPreset("Hugging Face Blog", "https://huggingface.co/blog/feed.xml", "https://huggingface.co/blog", FeedPillar.TECHNOLOGY, FeedContentPolicy.OPEN_FULL_TEXT, "Hugging Face · Open-source AI models & engineering tutorials", 1.11, 6, false),
        EssentialFeedPreset("OpenAI News", "https://openai.com/news/rss.xml", "https://openai.com/news", FeedPillar.TECHNOLOGY, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "OpenAI · Research publications & product announcements", 1.08, 5, false),
        EssentialFeedPreset("Google DeepMind Blog", "https://deepmind.google/blog/rss.xml", "https://deepmind.google/blog", FeedPillar.TECHNOLOGY, FeedContentPolicy.OPEN_FULL_TEXT, "Google DeepMind · AI for science & research breakthroughs", 1.12, 6, false),
        EssentialFeedPreset("DW World News", "https://rss.dw.com/rdf/rss-en-world", "https://www.dw.com", FeedPillar.WORLD, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Deutsche Welle · International public broadcasting headlines", 1.05, 3, false),
        EssentialFeedPreset("France 24 World", "https://www.france24.com/en/rss", "https://www.france24.com", FeedPillar.WORLD, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "France 24 · Global reporting in English", 1.04, 3, false),
        EssentialFeedPreset("Global Voices", "https://globalvoices.org/feed/", "https://globalvoices.org", FeedPillar.WORLD, FeedContentPolicy.OPEN_FULL_TEXT, "Global Voices · CC BY 3.0 citizen journalism from 150+ countries", 1.09, 5, false),
        EssentialFeedPreset("Mint India", "https://www.livemint.com/rss/news", "https://www.livemint.com", FeedPillar.WORLD, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Mint · Indian business, economy & national headlines", 1.05, 4, false),
        EssentialFeedPreset("NDTV India Top Stories", "https://feeds.feedburner.com/ndtvnews-top-stories", "https://www.ndtv.com", FeedPillar.WORLD, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "NDTV · India breaking news & national stories", 1.02, 3, false),
        EssentialFeedPreset("Hindustan Times India", "https://www.hindustantimes.com/feeds/rss/india-news/rssfeed.xml", "https://www.hindustantimes.com", FeedPillar.WORLD, FeedContentPolicy.PUBLISHER_EXCERPT_ONLY, "Hindustan Times · India news & policy updates", 1.03, 4, false),
    )

    val allKnownPresets: List<EssentialFeedPreset> = preloadedSources + optionalDirectory

    private val restrictedFullTextHosts = setOf(
        "economist.com",
        "wired.com",
        "technologyreview.com",
        "nautil.us",
        "sciencedaily.com",
        "bbc.co.uk",
        "bbc.com",
        "theguardian.com",
        "spectrum.ieee.org",
        "nature.com",
        "newscientist.com",
        "arstechnica.com",
        "nytimes.com",
        "wsj.com",
        "ft.com",
        "bloomberg.com",
        "theatlantic.com",
        "newyorker.com",
    )

    private val promoSignals = listOf(
        "this article is brought to you by",
        "sponsored content",
        "promo code",
        "coupon code",
        "best deals",
        "black friday deals",
        "cyber monday deals",
        "shopping guide",
        "buying guide:",
    )

    private val stopWords = setOf(
        "about", "after", "again", "against", "almost", "already", "also", "among", "another",
        "around", "because", "before", "being", "between", "could", "during", "every", "first",
        "from", "have", "here", "into", "just", "like", "make", "more", "most", "much", "must",
        "never", "only", "other", "over", "said", "says", "should", "since", "some", "still",
        "such", "than", "that", "their", "them", "then", "there", "these", "they", "this",
        "those", "through", "today", "under", "very", "what", "when", "where", "which", "while",
        "will", "with", "within", "without", "world", "would", "year", "years", "your",
    )

    fun presetForUrl(feedUrl: String): EssentialFeedPreset? {
        val norm = canonicalUrl(feedUrl)
        return allKnownPresets.firstOrNull { canonicalUrl(it.feedUrl) == norm }
            ?: allKnownPresets.firstOrNull { hostOf(it.feedUrl) == hostOf(feedUrl) && hostOf(feedUrl).isNotBlank() }
    }

    fun inferPillar(feedUrl: String, title: String = ""): FeedPillar {
        presetForUrl(feedUrl)?.let { return it.pillar }
        val hay = "$feedUrl $title".lowercase(Locale.ROOT)
        return when {
            hay.contains("science") || hay.contains("quanta") || hay.contains("nature") || hay.contains("biology") || hay.contains("physics") -> FeedPillar.SCIENCE
            hay.contains("aeon") || hay.contains("psyche") || hay.contains("philosophy") || hay.contains("conversation") || hay.contains("essay") -> FeedPillar.IDEAS
            hay.contains("tech") || hay.contains("wired") || hay.contains("ieee") || hay.contains("restofworld") || hay.contains("ars") || hay.contains("ai") -> FeedPillar.TECHNOLOGY
            hay.contains("bbc") || hay.contains("economist") || hay.contains("guardian") || hay.contains("world") || hay.contains("news") || hay.contains("propublica") -> FeedPillar.WORLD
            else -> FeedPillar.CUSTOM
        }
    }

    fun policyForUrl(feedUrl: String): FeedContentPolicy =
        presetForUrl(feedUrl)?.contentPolicy ?: FeedContentPolicy.PUBLISHER_EXCERPT_ONLY

    fun licenseNoteFor(feedUrl: String, siteUrl: String = ""): String {
        presetForUrl(feedUrl)?.let { return it.licenseNote }
        val host = hostOf(siteUrl.ifBlank { feedUrl })
        return if (host.isNotBlank()) "Original publisher: $host · Respects publisher copyright & RSS terms"
        else "Respects publisher copyright & RSS terms"
    }

    /**
     * Checks whether fetching & rendering full-text reader mode from [articleUrl] is permitted
     * under publisher policy, HTTP cache directives, and HTML paywall/noarchive metadata.
     * Never scrapes commercial/paywalled publishers or bypasses subscription walls.
     */
    fun isFullTextFetchPermitted(
        articleUrl: String,
        sourcePolicy: FeedContentPolicy,
        httpCacheControl: String = "",
        htmlSnippet: String = "",
    ): Boolean {
        if (sourcePolicy != FeedContentPolicy.OPEN_FULL_TEXT) return false
        val host = hostOf(articleUrl)
        if (host.isEmpty()) return false
        if (restrictedFullTextHosts.any { host == it || host.endsWith(".$it") }) return false
        val cc = httpCacheControl.lowercase(Locale.ROOT)
        if (cc.contains("no-store") || cc.contains("private")) return false
        val htmlLower = htmlSnippet.lowercase(Locale.ROOT)
        if (htmlLower.contains("noarchive") ||
            htmlLower.contains("\"isaccessibleforfree\":false") ||
            htmlLower.contains("\"isaccessibleforfree\": false") ||
            htmlLower.contains("content=\"paywall\"")
        ) {
            return false
        }
        return true
    }

    fun hostOf(url: String): String =
        runCatching { URI(url.trim()).host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.") }.getOrDefault("")

    /**
     * Normalizes an article or feed URL by stripping tracking query parameters (`utm_*`,
     * `at_medium`, `fbclid`, etc.), fragments, trailing slashes, and `www.` for reliable
     * cross-source deduplication.
     */
    fun canonicalUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val uri = URI(trimmed)
            val host = uri.host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.")
            val path = (uri.path.orEmpty().trimEnd('/')).ifEmpty { "/" }
            val keptQuery = uri.rawQuery.orEmpty()
                .split('&')
                .filter { param ->
                    val k = param.substringBefore('=').lowercase(Locale.ROOT)
                    k.isNotBlank() &&
                        !k.startsWith("utm_") &&
                        !k.startsWith("at_") &&
                        k !in setOf("fbclid", "gclid", "mc_cid", "mc_eid", "ref", "source", "rss", "cmpid", "ocid")
                }
                .sorted()
                .joinToString("&")
            if (keptQuery.isEmpty()) "$host$path" else "$host$path?$keptQuery"
        }.getOrElse { trimmed.substringBefore('#').trimEnd('/').lowercase(Locale.ROOT) }
    }

    fun normalizedHeadline(title: String): String =
        title.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun headlineTokens(title: String): Set<String> =
        normalizedHeadline(title)
            .split(' ')
            .filter { it.length >= 4 && it !in stopWords }
            .toSet()

    fun jaccardSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var intersection = 0
        for (t in a) if (t in b) intersection++
        if (intersection == 0) return 0.0
        val union = a.size + b.size - intersection
        return intersection.toDouble() / union.toDouble()
    }

    fun isPromotionalOrDeal(article: FeedArticle): Boolean {
        val hay = "${article.title} ${article.excerpt}".lowercase(Locale.ROOT)
        return promoSignals.any { hay.contains(it) }
    }

    /**
     * Removes duplicate and near-duplicate stories across all RSS sources:
     * 1. Identical canonical URL (ignoring tracking query params & `www.`)
     * 2. Identical normalized headline
     * 3. High Jaccard headline token overlap (>= 0.58 within 72h, or >= 0.72 anytime)
     *
     * When duplicates collide, retains the higher-editorial-quality / legally full-text version.
     */
    fun deduplicateArticles(articles: List<FeedArticle>): List<FeedArticle> {
        if (articles.size <= 1) return articles
        val prioritized = articles.sortedByDescending { a ->
            val presetWeight = presetForUrl(a.feedUrl)?.qualityWeight ?: 1.0
            (if (a.isFullText) 30.0 else 0.0) +
                (if (a.thumbnailUrl.isNotBlank()) 8.0 else 0.0) +
                (a.excerpt.length.coerceAtMost(240) / 20.0) +
                (presetWeight * 15.0)
        }

        val kept = mutableListOf<FeedArticle>()
        val keptUrls = HashSet<String>()
        val keptHeadlines = HashSet<String>()
        val keptTokens = mutableListOf<Pair<Set<String>, Long>>()

        for (art in prioritized) {
            val cUrl = canonicalUrl(art.link)
            if (cUrl.isNotEmpty() && cUrl in keptUrls) continue

            val normTitle = normalizedHeadline(art.title)
            if (normTitle.length >= 12 && normTitle in keptHeadlines) continue

            val tokens = headlineTokens(art.title)
            var nearDup = false
            if (tokens.size >= 3) {
                for ((otherTokens, otherEpoch) in keptTokens) {
                    val sim = jaccardSimilarity(tokens, otherTokens)
                    val within72h = art.pubEpochMs <= 0L || otherEpoch <= 0L ||
                        kotlin.math.abs(art.pubEpochMs - otherEpoch) <= 72L * 3_600_000L
                    if ((within72h && sim >= 0.58) || sim >= 0.72) {
                        nearDup = true
                        break
                    }
                }
            }
            if (nearDup) continue

            kept += art
            if (cUrl.isNotEmpty()) keptUrls += cUrl
            if (normTitle.length >= 12) keptHeadlines += normTitle
            if (tokens.size >= 3) keptTokens += tokens to art.pubEpochMs
        }
        return kept
    }

    /**
     * Curates the best 10–15 real articles for today's Essential Daily Reading edition,
     * balancing quality, freshness, topic diversity across Science / Ideas / Technology / World,
     * and per-source fairness so high-volume feeds never drown out long-form essays.
     */
    fun curateDailyReading(
        articles: List<FeedArticle>,
        readIds: Set<String> = emptySet(),
        targetCount: Int = DEFAULT_DAILY_TARGET,
        nowMs: Long = System.currentTimeMillis(),
    ): List<FeedArticle> {
        val goal = targetCount.coerceIn(MIN_DAILY_TARGET, MAX_DAILY_TARGET)
        val unique = deduplicateArticles(articles).filterNot(::isPromotionalOrDeal)
        if (unique.isEmpty()) return emptyList()

        val scored = unique.map { art -> art to scoreArticle(art, art.id in readIds, nowMs) }
            .sortedByDescending { it.second }

        val byPillar = linkedMapOf<FeedPillar, ArrayDeque<FeedArticle>>()
        for (p in FeedPillar.entries) byPillar[p] = ArrayDeque()
        for ((art, _) in scored) {
            val pillar = FeedPillar.fromId(art.pillar).let { if (it == FeedPillar.CUSTOM) inferPillar(art.feedUrl, art.feedTitle) else it }
            byPillar[pillar]?.addLast(art)
        }

        val selected = mutableListOf<FeedArticle>()
        val selectedIds = HashSet<String>()
        val perSourceCount = HashMap<String, Int>()
        val pillarOrder = listOf(FeedPillar.SCIENCE, FeedPillar.IDEAS, FeedPillar.TECHNOLOGY, FeedPillar.WORLD, FeedPillar.CUSTOM)

        fun pickFromPillar(pillar: FeedPillar, maxPerSource: Int): Boolean {
            val queue = byPillar[pillar] ?: return false
            val iter = queue.iterator()
            while (iter.hasNext()) {
                val cand = iter.next()
                if (cand.id in selectedIds) {
                    iter.remove()
                    continue
                }
                val srcKey = canonicalUrl(cand.feedUrl).ifBlank { cand.feedTitle.lowercase(Locale.ROOT) }
                val used = perSourceCount[srcKey] ?: 0
                if (used < maxPerSource) {
                    iter.remove()
                    selected += cand
                    selectedIds += cand.id
                    perSourceCount[srcKey] = used + 1
                    return true
                }
            }
            return false
        }

        // Pass 1: Strict diversity — max 1 article per source first, round-robin across pillars
        var progressed = true
        while (selected.size < goal && progressed) {
            progressed = false
            for (pillar in pillarOrder) {
                if (selected.size >= goal) break
                if (pickFromPillar(pillar, maxPerSource = 1)) progressed = true
            }
        }

        // Pass 2: Allow up to 2 articles per source, still round-robin across pillars
        progressed = true
        while (selected.size < goal && progressed) {
            progressed = false
            for (pillar in pillarOrder) {
                if (selected.size >= goal) break
                if (pickFromPillar(pillar, maxPerSource = 2)) progressed = true
            }
        }

        // Pass 3: If the user unsubscribed most sources and still has fewer than goal, fill cleanly from remaining top real articles
        if (selected.size < goal) {
            for ((art, _) in scored) {
                if (selected.size >= goal) break
                if (selectedIds.add(art.id)) selected += art
            }
        }

        return selected
    }

    internal fun scoreArticle(article: FeedArticle, alreadyRead: Boolean, nowMs: Long): Double {
        val preset = presetForUrl(article.feedUrl)
        val quality = preset?.qualityWeight ?: 1.0

        // Smooth exponential recency decay (half-life ~48 hours)
        val ageHours = if (article.pubEpochMs in 1L..nowMs) {
            ((nowMs - article.pubEpochMs).toDouble() / 3_600_000.0).coerceAtLeast(0.0)
        } else if (article.pubEpochMs > nowMs) {
            0.0 // slight clock skew from publisher timezone
        } else {
            36.0 // unknown pubDate treated neutrally
        }
        val recencyScore = 45.0 * exp(-ageHours / 60.0)

        var depthScore = 0.0
        if (article.excerpt.length >= 90) depthScore += 8.0
        if (article.excerpt.length >= 160) depthScore += 4.0
        if (article.author.isNotBlank()) depthScore += 4.0
        if (article.thumbnailUrl.isNotBlank()) depthScore += 6.0
        if (article.isFullText) depthScore += 10.0
        if (article.readMinutes in 4..18) depthScore += 5.0 // long-form substance sweet spot
        if (article.title.length in 24..115) depthScore += 3.0

        val unreadBoost = if (alreadyRead) -14.0 else 8.0
        return (recencyScore + depthScore + unreadBoost) * quality
    }

    fun isFeedStale(lastRefreshedMs: Long, staleMs: Long = AUTO_REFRESH_STALE_MS, nowMs: Long = System.currentTimeMillis()): Boolean =
        lastRefreshedMs <= 0L || (nowMs - lastRefreshedMs) >= staleMs
}
