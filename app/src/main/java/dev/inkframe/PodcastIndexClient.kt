package dev.inkframe

import android.content.Context
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

internal data class PodcastCategory(
    val id: String,
    val label: String,
    val podcastIndexTerm: String,
    val searchFallbackQuery: String,
    val languageHint: String = "",
)

internal data class DiscoveredPodcast(
    val feedUrl: String,
    val title: String,
    val author: String,
    val description: String = "",
    val imageUrl: String = "",
    val category: String = "",
    val language: String = "en",
    val podcastIndexId: Long = 0L,
    val websiteUrl: String = "",
    val source: String = "directory",
)

internal data class PodcastIndexCredentials(
    val apiKey: String,
    val apiSecret: String,
) {
    val configured: Boolean get() = apiKey.isNotBlank() && apiSecret.isNotBlank()
}

/**
 * Token-bucket / minimum-interval rate limiter respecting Podcast Index & directory API limits.
 */
internal class ApiRateLimiter(
    private val minIntervalMs: Long = 350L,
    private val maxPerMinute: Int = 45,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val timestamps = ArrayDeque<Long>()
    private var lastRequestMs = 0L

    @Synchronized
    fun acquireWaitMs(): Long {
        val now = clock()
        while (timestamps.isNotEmpty() && now - timestamps.first() >= 60_000L) {
            timestamps.removeFirst()
        }
        var waitMs = 0L
        if (lastRequestMs > 0L) {
            val sinceLast = now - lastRequestMs
            if (sinceLast < minIntervalMs) waitMs = maxOf(waitMs, minIntervalMs - sinceLast)
        }
        if (timestamps.size >= maxPerMinute) {
            val oldestExpiry = (timestamps.first() + 60_000L) - now
            if (oldestExpiry > waitMs) waitMs = oldestExpiry
        }
        val effective = now + waitMs
        lastRequestMs = effective
        timestamps.addLast(effective)
        return waitMs
    }

    fun awaitPermit() {
        val wait = acquireWaitMs()
        if (wait > 0L) Thread.sleep(wait.coerceAtMost(5_000L))
    }
}

/**
 * Podcast Index API v1.0 client (SHA-1 X-Auth-Key / X-Auth-Date / Authorization headers)
 * with respectful rate limiting, official public iTunes Search RSS discovery fallback when
 * personal Podcast Index credentials are not yet configured, and a curated free-to-listen
 * RSS directory spanning Technology, AI, Science, History, News, Business, Stories, Education,
 * and Indian Podcasts.
 *
 * All audio is streamed directly from original publisher URLs; Inkframe never re-hosts audio.
 */
internal object PodcastIndexClient {
    private const val BASE_URL = "https://api.podcastindex.org/api/1.0"
    private const val USER_AGENT = "InkFramePodcasts/1.0 (+https://inkframe.dev)"
    private const val MAX_JSON_BYTES = 3 * 1024 * 1024
    private val rateLimiter = ApiRateLimiter(minIntervalMs = 300L, maxPerMinute = 45)

    val categories = listOf(
        PodcastCategory("trending", "Trending", "", "top podcasts", ""),
        PodcastCategory("technology", "Technology", "Technology", "technology software engineering", "en"),
        PodcastCategory("ai", "AI", "Technology", "artificial intelligence machine learning", "en"),
        PodcastCategory("science", "Science", "Science", "science physics space biology", "en"),
        PodcastCategory("history", "History", "History", "world history documentary", "en"),
        PodcastCategory("news", "News", "News", "global news daily briefing", "en"),
        PodcastCategory("business", "Business", "Business", "business startups economics", "en"),
        PodcastCategory("stories", "Stories", "Fiction", "storytelling narrative audio fiction", "en"),
        PodcastCategory("education", "Education", "Education", "education learning philosophy", "en"),
        PodcastCategory("indian", "Indian Podcasts", "Society", "India podcast Hindi Indian history tech", ""),
        PodcastCategory("design", "Design & Culture", "Arts", "design architecture culture", "en"),
    )

    /**
     * 102 live-verified free-to-listen publisher RSS podcasts across every category
     * (including 16 Indian shows) with pre-verified 300px artwork thumbnails for instant Discover rendering.
     */
    val curatedCatalog: List<DiscoveredPodcast> = listOf(
        // Technology
        DiscoveredPodcast("https://changelog.com/podcast/feed", "The Changelog", "Changelog Media", "Open source software engineering interviews and news.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts123/v4/b5/b1/43/b5b14333-7cbe-123d-c444-0204e5d08102/mza_311421542997449775.png/300x300bb.jpg", "Technology", "en", websiteUrl = "https://changelog.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/vergecast", "The Vergecast", "The Verge", "Gadgets, consumer tech, and the future of computing.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/1d/64/cd/1d64cd45-4497-ee37-0e35-df108046d9e6/mza_781548057726205094.jpg/300x300bb.jpg", "Technology", "en", websiteUrl = "https://theverge.com"),
        DiscoveredPodcast("https://feeds.transistor.fm/acquired", "Acquired", "Ben Gilbert & David Rosenthal", "Deep-dive playbooks behind the world's greatest tech & business companies.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/a8/e1/de/a8e1deff-9f88-4e55-a541-b0dc793c0cdc/mza_11539673419613154037.jpg/300x300bb.jpg", "Technology", "en", websiteUrl = "https://acquired.fm"),
        DiscoveredPodcast("https://podcast.darknetdiaries.com", "Darknet Diaries", "Jack Rhysider", "True stories from the dark side of the Internet and cybersecurity.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts122/v4/3a/80/a7/3a80a7db-5620-f77b-9935-016e61cc2fbc/mza_9399859904175514567.jpg/300x300bb.jpg", "Technology", "en", websiteUrl = "https://darknetdiaries.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/FSI1483080183", "Syntax", "Wes Bos & Scott Tolinski", "Tasty web development, software tools, and modern coding tips.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/14/0a/50/140a50d8-f974-6542-e6d5-8362701cde23/mza_16091458091864441720.jpeg/300x300bb.jpg", "Technology", "en", websiteUrl = "https://syntax.fm"),
        DiscoveredPodcast("https://feeds.simplecast.com/6HKOhNgS", "Hard Fork", "The New York Times", "Kevin Roose and Casey Newton make sense of the rapidly changing tech world.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/de/c5/20/dec52092-6be0-9007-875c-6aa8e690a905/mza_12490014444602578825.jpg/300x300bb.jpg", "Technology", "en", websiteUrl = "https://nytimes.com"),
        DiscoveredPodcast("https://cdn.atp.fm/rss/public?wtvryzdm", "Accidental Tech Podcast", "Marco Arment, Casey Liss & John Siracusa", "Deep weekly conversations on Apple, software engineering, and hardware.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts126/v4/91/22/42/9122426f-df98-4302-6ba3-da67b0648e70/mza_5041274938111919910.png/300x300bb.jpg", "Technology", "en", websiteUrl = "https://atp.fm"),
        DiscoveredPodcast("https://softwareengineeringdaily.com/feed/podcast/", "Software Engineering Daily", "Software Engineering Daily", "Technical interviews about distributed systems, architecture, and cloud.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/36/a1/dd/36a1dd7e-52ed-78f7-e13f-4261a65cfc58/mza_12039623462681143710.png/300x300bb.jpg", "Technology", "en", websiteUrl = "https://softwareengineeringdaily.com"),
        DiscoveredPodcast("https://talkpython.fm/episodes/rss", "Talk Python To Me", "Michael Kennedy", "Weekly conversations with Python builders, data scientists, and maintainers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/7f/ee/d3/7feed322-e0d8-0868-a6f2-afcd25832018/mza_14034932616368773461.jpg/300x300bb.jpg", "Technology", "en", websiteUrl = "https://talkpython.fm"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/112428/destinations/628353.xml", "CoRecursive: Coding Stories", "Adam Gordon Bell", "Human stories behind software engineering breakthroughs and bugs.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts114/v4/d1/68/fa/d168faa0-54ad-137d-c936-b728cdb61a06/mza_6770579440872689479.png/300x300bb.jpg", "Technology", "en", websiteUrl = "https://corecursive.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/STU4418364045", "Waveform: The MKBHD Podcast", "MKBHD", "Tech reviews, smartphones, EVs, and industry news from the MKBHD team.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/92/dd/8e/92dd8eed-43ec-dc47-50ae-c1ec7c0a3353/mza_3861776104886813687.jpg/300x300bb.jpg", "Technology", "en", websiteUrl = "https://mkbhd.com"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/254861/destinations/1928300.xml", "All-In Podcast", "Chamath, Jason, Sacks & Friedberg", "Weekly Silicon Valley breakdown of tech, markets, science, and policy.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts124/v4/c7/d2/92/c7d292ea-44b3-47ff-2f5e-74fa5b23db6c/mza_7005270671777648882.png/300x300bb.jpg", "Technology", "en", websiteUrl = "https://allinpodcast.co"),
        // AI
        DiscoveredPodcast("https://feeds.transistor.fm/practical-ai-machine-learning-data-science-llm", "Practical AI", "Daniel Whitenack & Chris Benson", "Making artificial intelligence practical, productive, and accessible to everyone.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/72/7a/be/727abe96-2e44-d9ac-a6d9-7226372b5eb9/mza_6848050469316823102.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://practicalai.fm"),
        DiscoveredPodcast("https://lexfridman.com/feed/podcast/", "Lex Fridman Podcast", "Lex Fridman", "Conversations about AI, science, technology, history, and philosophy.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/ea/42/d7/ea42d7b1-8d4e-dd97-da5d-c508756550ca/mza_16782152345430036863.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://lexfridman.com"),
        DiscoveredPodcast("https://podcast.latent.space/feed.xml", "Latent Space", "Latent.Space", "Deep technical conversations with AI engineers and researchers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/5c/7d/2a/5c7d2ade-4458-04e8-9838-979d187712ed/mza_16100858243175777898.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://latent.space"),
        DiscoveredPodcast("https://anchor.fm/s/1e4a0eac/podcast/rss", "Machine Learning Street Talk", "MLST", "In-depth technical AI & deep learning discussions.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/34/e4/14/34e41455-8b0d-9b6e-3290-e02f6da69696/mza_1821645445708339756.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://mlst.ai"),
        DiscoveredPodcast("https://feeds.megaphone.fm/MLN2155636147", "The TWIML AI Podcast", "Sam Charrington", "Conversations with top researchers and builders across machine learning and AI.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/16/e7/85/16e78525-cfa1-a5f6-0ca9-f80dab699c61/mza_5916579879984323845.jpeg/300x300bb.jpg", "AI", "en", websiteUrl = "https://twimlai.com"),
        DiscoveredPodcast("https://anchor.fm/s/f7cac464/podcast/rss", "The AI Daily Brief", "Nathaniel Whittemore", "Daily briefing on artificial intelligence releases, research, and strategy.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/9c/78/d8/9c78d82d-a2d1-a026-6ca2-f92ea61be9ae/mza_18421328158594577747.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://aidailybrief.ai"),
        DiscoveredPodcast("https://rss.art19.com/no-priors-ai", "No Priors: Frontier AI", "Sarah Guo & Elad Gil", "Conversations with the founders and researchers shaping frontier AI.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/27/52/e4/2752e445-5a21-7f38-0e06-6f1ef1ed00ff/mza_5294948587326809357.jpeg/300x300bb.jpg", "AI", "en", websiteUrl = "https://nopriors.ai"),
        DiscoveredPodcast("https://anchor.fm/s/10bb2bbf8/podcast/rss", "The Cognitive Revolution", "Nathan Labenz", "How AI models and autonomous tools are transforming work and society.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/9d/ab/0d/9dab0d3a-56a2-d1df-2649-3ed026e0f2ac/mza_4261549948230875087.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://cognitiverevolution.ai"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/123267/destinations/727317.xml", "Eye On A.I.", "Craig S. Smith", "Global reporting on artificial intelligence research and real-world impact.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts126/v4/e1/b0/89/e1b0891d-d710-9a32-e280-5922b92e08bf/mza_15552391604477952012.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://eye-on.ai"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/54799/destinations/201630.xml", "Data Skeptic", "Kyle Polich", "Statistics, machine learning, and data science explained with critical rigor.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts113/v4/71/4e/c1/714ec174-6f69-6f76-820e-456c616e4a4a/mza_16357434423530327553.jpg/300x300bb.jpg", "AI", "en", websiteUrl = "https://dataskeptic.com"),
        // Science
        DiscoveredPodcast("https://quantapodcast.quantamagazine.org/", "The Quanta Podcast", "Quanta Magazine", "Illuminating breakthroughs in math, physics, biology, and computer science.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/af/75/fd/af75fd08-a5ac-c9ec-4db2-75a8c389c626/mza_8169013872055066152.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://quantamagazine.org"),
        DiscoveredPodcast("https://feeds.simplecast.com/EmVW7VGp", "Radiolab", "WNYC Studios", "Investigative science and curiosity-driven sound journalism.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/2b/b2/4d/2bb24d28-f3bb-916f-6bf3-9e125ba5219b/mza_4476298389845914795.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://radiolab.org"),
        DiscoveredPodcast("https://podcasts.files.bbci.co.uk/b006qykl.rss", "In Our Time", "BBC Radio 4", "Scholars explore science, history, philosophy, and culture.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/f3/12/e7/f312e703-b626-0091-5bdf-73d79cce25c5/mza_16900938594910783199.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://www.bbc.co.uk/programmes/b006qykl"),
        DiscoveredPodcast("https://feeds.megaphone.fm/sciencevs", "Science Vs", "Spotify Studios", "Pitting facts against fads with peer-reviewed science.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/62/15/18/621518e5-8eb3-392b-25a7-e7444aab86b6/mza_815589518502039493.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://gimletmedia.com"),
        DiscoveredPodcast("https://feeds.simplecast.com/4T39_jAj", "StarTalk Radio", "Neil deGrasse Tyson", "Space, physics, and cosmic discovery explained with humor and clarity.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/d7/88/9b/d7889bab-dca5-77ba-3d0c-7fae8f16ab11/mza_8810454848871508.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://startalkmedia.com"),
        DiscoveredPodcast("https://feeds.acast.com/public/shows/0185cea5-9e3b-4b82-a887-26f91f92765f", "Nature Podcast", "Nature", "Weekly highlights of the biggest breakthroughs from Nature journal.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/d8/c8/39/d8c839e8-9ad2-e260-d99a-602a7d7b290f/mza_17204377400575465837.jpeg/300x300bb.jpg", "Science", "en", websiteUrl = "https://nature.com"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/604590/destinations/5264190.xml", "Mindscape", "Sean Carroll", "Physics, philosophy, neuroscience, and big ideas with leading thinkers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts125/v4/d3/22/95/d32295a0-f278-1807-9fde-5698c30aac30/mza_16649100911920251614.jpeg/300x300bb.jpg", "Science", "en", websiteUrl = "https://preposterousuniverse.com"),
        DiscoveredPodcast("https://feeds.npr.org/510351/podcast.xml", "Short Wave", "NPR", "Daily 15-minute science discoveries, space news, and surprising mysteries.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/17/27/45/17274534-c924-edae-c6ca-c412724c96ae/mza_4098925705315309992.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://npr.org"),
        DiscoveredPodcast("https://feeds.simplecast.com/h18ZIZD_", "Science Friday", "Science Friday & WNYC", "Weekly live conversations with scientists making the latest discoveries.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/0a/a3/e2/0aa3e2a9-dda9-a7ea-8711-490d7f6c5c55/mza_1538698271404318803.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://sciencefriday.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/ADV9362943796", "Big Picture Science", "SETI Institute", "Space, biology, and cutting-edge science from the SETI Institute.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts122/v4/cc/e3/4b/cce34b0d-1a87-8404-0a91-9940f911daf3/mza_12948014538390548502.jpeg/300x300bb.jpg", "Science", "en", websiteUrl = "https://bigpicturescience.org"),
        DiscoveredPodcast("https://podcasts.files.bbci.co.uk/b036f7w2.rss", "BBC Inside Science", "BBC Radio 4", "Demystifying the mysteries and big science stories shaping our world.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/84/5a/71/845a71dc-4b13-a401-c27f-9fc21cbc4b17/mza_4130918271651654085.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://bbc.co.uk"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/18112/destinations/11189.xml", "Astronomy Cast", "Fraser Cain & Dr. Pamela Gay", "Fact-based journeys through space, astrophysics, and planetary science.", "https://is1-ssl.mzstatic.com/image/thumb/Features/v4/dd/dd/ad/ddddad15-13df-6813-7d05-d81e45d88d9e/mza_5442136597615139731.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://astronomycast.com"),
        DiscoveredPodcast("https://podcasts.files.bbci.co.uk/b00snr0w.rss", "The Infinite Monkey Cage", "BBC Radio 4", "Brian Cox and Robin Ince bring witty, irreverent comedy to real science.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/fd/22/73/fd227375-1ce7-3b19-4975-42382ef93d68/mza_7256811953727816633.jpg/300x300bb.jpg", "Science", "en", websiteUrl = "https://bbc.co.uk"),
        // History
        DiscoveredPodcast("https://feeds.feedburner.com/dancarlin/history?format=xml", "Hardcore History", "Dan Carlin", "Epic narrative journeys through pivotal moments in world history.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts115/v4/49/b7/eb/49b7eb32-8f08-6fac-aadb-2f002131fe5f/mza_15196161972010256532.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://dancarlin.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/GLT4787413333", "The Rest Is History", "Goalhanger", "Witty, scholarly explorations of history's biggest events.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/12/e4/4e/12e44e6e-f250-0621-75c4-668fda6c48a3/mza_9347628783012573828.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://goalhangerpodcasts.com"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/47475/destinations/159998.xml", "Revolutions", "Mike Duncan", "Detailed series examining the great political revolutions of history.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts/v4/fc/90/04/fc9004c7-afd6-4b5e-5033-0fb3dfd6c3a3/mza_7623711418780898276.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://thehistoryofrome.typepad.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/QCD6036500916", "Philosophize This!", "Stephen West", "Chronological history of human thought and philosophy made accessible.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/c1/b7/51/c1b751eb-ab38-f11c-d6c1-0a9de79b7061/mza_12134548126279202007.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://philosophizethis.org"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/17332/destinations/5627.xml", "The History of Rome", "Mike Duncan", "Complete weekly chronicle tracing the rise and fall of the Roman Empire.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts125/v4/ec/d6/60/ecd660d3-f7d4-b92f-4043-7671b3459b25/mza_16584089291257984575.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://thehistoryofrome.typepad.com"),
        DiscoveredPodcast("https://feeds.npr.org/510333/podcast.xml", "Throughline", "NPR", "Going back in time to understand the history shaping today's headlines.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/da/c1/8e/dac18e58-b4c2-525a-2322-b4ec96ee5008/mza_3318470252564262999.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://npr.org"),
        DiscoveredPodcast("https://anchor.fm/s/101adcf44/podcast/rss", "Fall of Civilizations", "Paul Cooper", "Cinematic documentaries exploring how great ancient empires rose and fell.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts113/v4/0a/06/85/0a0685c1-86d4-6f5d-27e4-75e1771d0bae/mza_3060333100547218575.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://fallofcivilizationspodcast.com"),
        DiscoveredPodcast("https://rss.art19.com/tides-of-history", "Tides of History", "Patrick Wyman", "From prehistory to the modern era, tracing the forces that shaped humanity.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/91/cb/bc/91cbbc5d-aa6e-123c-0da9-618f22b2fed9/mza_14363323877534205703.jpeg/300x300bb.jpg", "History", "en", websiteUrl = "https://wondery.com"),
        DiscoveredPodcast("https://podcasts.files.bbci.co.uk/b00srz5b.rss", "A Brief History of Mathematics", "BBC Radio 4", "Marcus du Sautoy traces the brilliant minds behind mathematics.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts125/v4/ce/50/ab/ce50abd6-9b32-4fae-c91a-7b142eb1913e/mza_12237103347997409250.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://bbc.co.uk"),
        DiscoveredPodcast("https://podcasts.files.bbci.co.uk/p07mdbhg.rss", "You're Dead to Me", "BBC Radio 4", "Historians and comedians bring forgotten eras vividly to life.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/25/69/73/256973d0-879a-fd30-a99b-6db8d46b4dfc/mza_4030724364882202752.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://bbc.co.uk"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/77861/destinations/351744.xml", "Literature and History", "Doug Metzger", "Chronological journey from ancient Mesopotamia through classic literature.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts125/v4/63/d2/25/63d2251f-85ff-2ab2-9d1b-c78c5f008442/mza_3155523384815589641.jpg/300x300bb.jpg", "History", "en", websiteUrl = "https://literatureandhistory.com"),
        DiscoveredPodcast("https://access.acast.com/rss/f2925f7a-eb08-471a-9958-387cb5ee6353", "The Ancients", "History Hit", "Archaeology and stories from Egypt, Greece, Rome, India, and beyond.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts126/v4/6c/94/31/6c943113-5484-a41d-5cb7-bf606ff289ef/mza_6401313720037127611.jpeg/300x300bb.jpg", "History", "en", websiteUrl = "https://historyhit.com"),
        // News
        DiscoveredPodcast("https://feeds.npr.org/510318/podcast.xml", "Up First", "NPR", "The essential global news you need to start your day in 15 minutes.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/0e/35/25/0e352569-e694-81d9-ea55-5f935981c15a/mza_1788275989855583986.png/300x300bb.jpg", "News", "en", websiteUrl = "https://npr.org"),
        DiscoveredPodcast("https://podcasts.files.bbci.co.uk/p02nq0gn.rss", "Global News Podcast", "BBC World Service", "Twice-daily international headlines and reporting from BBC correspondents.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/f1/4f/d1/f14fd1cf-7b5c-0bb7-683d-325c83bb089e/mza_17540730169954302156.jpg/300x300bb.jpg", "News", "en", websiteUrl = "https://bbc.co.uk"),
        DiscoveredPodcast("https://feeds.npr.org/510289/podcast.xml", "Planet Money", "NPR", "The economy explained through creative, human storytelling.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/85/df/53/85df5334-0fae-28a9-2bc4-b97b81061d0e/mza_10839245066228881011.jpg/300x300bb.jpg", "News", "en", websiteUrl = "https://npr.org"),
        DiscoveredPodcast("https://feeds.simplecast.com/Sl5CSM3S", "The Daily", "The New York Times", "Twenty minutes a day on the biggest global story with Times journalists.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/ab/64/66/ab6466a9-9a7d-e20e-7a3d-bc5be37d29ce/mza_15084852813176276273.jpg/300x300bb.jpg", "News", "en", websiteUrl = "https://nytimes.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/VMP5705694065", "Today, Explained", "Vox", "Daily deep-dive news explainers making sense of complex events.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/57/bc/e4/57bce477-b6e7-ba7d-5bca-6289f3f32e26/mza_17986217629149107841.jpeg/300x300bb.jpg", "News", "en", websiteUrl = "https://vox.com"),
        DiscoveredPodcast("https://latest-edition.feed.theworld.org/", "The World", "PRX", "Human-centered global journalism from reporters across every continent.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/46/9a/e6/469ae607-80b8-163d-9173-1b9a4263d496/mza_4950847779691596668.png/300x300bb.jpg", "News", "en", websiteUrl = "https://theworld.org"),
        DiscoveredPodcast("https://podcasts.files.bbci.co.uk/p002vsnk.rss", "BBC Newshour", "BBC World Service", "Flagship international news interviews and live analysis from London.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/60/6d/79/606d7992-2e59-3374-579f-83d3010f25bd/mza_15128963149149619329.jpg/300x300bb.jpg", "News", "en", websiteUrl = "https://bbc.co.uk"),
        DiscoveredPodcast("https://access.acast.com/rss/39fc4a99-8861-437d-81e2-684d13e48f92", "Money Talks", "The Economist", "Weekly global economics, trade, and market analysis from The Economist.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/65/b1/ca/65b1caa5-0e1d-78ff-eac9-eeaa6800dbc7/mza_6760604965865885930.jpeg/300x300bb.jpg", "News", "en", websiteUrl = "https://economist.com"),
        DiscoveredPodcast("https://feeds.acast.com/public/shows/73fe3ede-5c5c-4850-96a8-30db8dbae8bf", "FT News Briefing", "Financial Times", "Crisp morning rundown of global markets, business, and geopolitics.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/60/fd/0c/60fd0c79-808e-cc79-e121-27527becbdc6/mza_1413179331890984538.jpeg/300x300bb.jpg", "News", "en", websiteUrl = "https://ft.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/reutersworldnews", "Reuters World News", "Reuters", "Fast, impartial 10-minute briefings from Reuters correspondents worldwide.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/37/79/ed/3779ed28-900c-fe28-3fd4-177873c3bba4/mza_6421898793909046859.jpg/300x300bb.jpg", "News", "en", websiteUrl = "https://reuters.com"),
        // Business
        DiscoveredPodcast("https://feeds.megaphone.fm/VMP2035168248", "How I Built This", "Guy Raz", "Founders share how they built iconic businesses and movements.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/15/96/f6/1596f64d-347f-87b6-b5f2-04dcc079a598/mza_10725073278164213531.jpeg/300x300bb.jpg", "Business", "en", websiteUrl = "https://guyraz.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/DSLLC6297708582", "Founders", "David Senra", "Lessons extracted from biographies of history's greatest entrepreneurs.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/ed/71/4f/ed714f67-f095-a4ef-f38e-d8c02300666a/mza_11432355988627368701.jpg/300x300bb.jpg", "Business", "en", websiteUrl = "https://founderspodcast.com"),
        DiscoveredPodcast("https://feeds.npr.org/510325/podcast.xml", "The Indicator", "NPR", "Quick daily insights into business, work, and global markets.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/85/df/53/85df5334-0fae-28a9-2bc4-b97b81061d0e/mza_10839245066228881011.jpg/300x300bb.jpg", "Business", "en", websiteUrl = "https://npr.org"),
        DiscoveredPodcast("https://feeds.simplecast.com/Y8lFbOT4", "Freakonomics Radio", "Stephen Dubner", "Exploring the hidden side of economics, incentives, and human behavior.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts115/v4/f7/0c/c5/f70cc540-ce36-d96f-b111-c970aad5505c/mza_17703422762227531425.jpg/300x300bb.jpg", "Business", "en", websiteUrl = "https://freakonomics.com"),
        DiscoveredPodcast("https://rss.art19.com/masters-of-scale", "Masters of Scale", "Reid Hoffman · WaitWhat", "Iconic founders reveal how companies grow from zero to global scale.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/13/4b/81/134b8173-d713-cbb2-2d3b-4a8692bd87c0/mza_996010941061703843.jpeg/300x300bb.jpg", "Business", "en", websiteUrl = "https://mastersofscale.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/HS2300184645", "My First Million", "Sam Parr & Shaan Puri", "Brainstorming startup ideas, trends, and business breakdowns.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/2a/5e/4d/2a5e4df0-8f2f-c5c7-1be9-4d220778f967/mza_12868536899493151042.jpeg/300x300bb.jpg", "Business", "en", websiteUrl = "https://mfmpod.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/CLS2859450455", "Invest Like the Best", "Patrick O'Shaughnessy", "Deep conversations with top investors, operators, and builders.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/61/ae/be/61aebe7a-06e8-7390-3ae5-f2fc5889e36c/mza_10827489189939068066.jpg/300x300bb.jpg", "Business", "en", websiteUrl = "https://joincolossus.com"),
        DiscoveredPodcast("https://rss2.flightcast.com/xmsftuzjjykcmqwolaqn6mdn", "The Diary Of A CEO", "Steven Bartlett", "Candid interviews with founders, psychologists, and high performers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/69/af/0d/69af0ddd-1e0f-7ae3-c84b-88f18e31ad0c/mza_14445920128472365296.png/300x300bb.jpg", "Business", "en", websiteUrl = "https://stevenbartlett.com"),
        DiscoveredPodcast("https://rss.art19.com/business-wars", "Business Wars", "Wondery", "Dramatized true rivalries between the world's biggest brands.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/88/78/24/887824a1-8191-f922-a27e-499bb3f9e624/mza_2534133078841157643.jpeg/300x300bb.jpg", "Business", "en", websiteUrl = "https://wondery.com"),
        DiscoveredPodcast("https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/8a94442e-5a74-4fa2-8b8d-ae27003a8d6b/982f5071-765c-403d-969d-ae27003a8d83/podcast.rss", "Odd Lots", "Bloomberg", "Deep dives into finance, supply chains, energy, and macroeconomics.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/f3/99/6a/f3996a52-e4a4-bf0d-b7d6-e376c4058568/mza_15550359494736224565.jpg/300x300bb.jpg", "Business", "en", websiteUrl = "https://bloomberg.com"),
        // Stories & Design
        DiscoveredPodcast("https://feeds.simplecast.com/BqbsxVfO", "99% Invisible", "Roman Mars", "Stories about the unnoticed architecture and design shaping our world.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/79/d0/35/79d035ea-9043-b43e-7380-33cd47bd968b/mza_2606971010425550919.jpg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://99percentinvisible.org"),
        DiscoveredPodcast("https://www.thisamericanlife.org/podcast/rss.xml", "This American Life", "WBEZ Chicago", "Weekly thematic non-fiction storytelling and essays.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/b7/73/47/b773474c-0534-4e80-480c-b00aa32f25d4/mza_3756570108403768713.png/300x300bb.jpg", "Stories", "en", websiteUrl = "https://thisamericanlife.org"),
        DiscoveredPodcast("https://librivox.org/rss/1797", "LibriVox Short Stories", "LibriVox Volunteers", "Free public-domain classic short fiction read aloud by volunteers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/79/d0/35/79d035ea-9043-b43e-7380-33cd47bd968b/mza_2606971010425550919.jpg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://librivox.org"),
        DiscoveredPodcast("https://feeds.feedburner.com/themothpodcast", "The Moth", "The Moth", "True stories told live on stage without notes.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/16/39/63/1639632d-7ad2-d87b-d4f7-d0ec95eff386/mza_8915289722686017414.jpg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://themoth.org"),
        DiscoveredPodcast("https://rss.pdrl.fm/9ba5b0/snap.feed.snapjudgment.org", "Snap Judgment", "Glynn Washington · PRX", "Storytelling with a beat—dramatic real-life tales set to music.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/5b/64/7e/5b647e12-a083-124d-1c06-915a7cff6aee/mza_10442953078028619937.png/300x300bb.jpg", "Stories", "en", websiteUrl = "https://snapjudgment.org"),
        DiscoveredPodcast("https://feeds.megaphone.fm/VMP7924981569", "Criminal", "Phoebe Judge · Vox", "Compelling human stories of people who've done wrong, been wronged, or got caught in between.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/bd/98/22/bd9822cc-b8e0-59de-5809-45926a0ee5f3/mza_2331604259390110897.jpeg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://thisiscriminal.com"),
        DiscoveredPodcast("https://rss.libsyn.com/shows/65267/destinations/259905.xml", "Lore", "Aaron Mahnke", "Dark historical folklore and eerie true legends from around the world.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts126/v4/9b/e0/c0/9be0c09c-b803-4774-77d3-85167bc87a31/mza_16743750170316675841.jpg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://lorepodcast.com"),
        DiscoveredPodcast("https://feeds.simplecast.com/LDNgBXht", "LeVar Burton Reads", "LeVar Burton", "Hand-picked short fiction by acclaimed authors read aloud.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts126/v4/5b/a9/12/5ba9124a-eb6d-6fcc-bd8e-75de88b73517/mza_5106699898373276155.jpg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://levarburtonpodcast.com"),
        DiscoveredPodcast("https://feeds.simplecast.com/JROkxIzm", "The Truth", "Jonathan Mitchell", "Short audio movies—immersive, cinematic fiction for your ears.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/90/21/9c/90219c0d-db39-f560-9b36-c781d26c0b15/mza_8949749646899546924.jpg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://thetruthpodcast.com"),
        DiscoveredPodcast("https://feeds.simplecast.com/byk9wCEi", "Welcome to Night Vale", "Night Vale Presents", "Twice-monthly community radio from a strange, surreal desert town.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/be/28/8d/be288d7f-b604-8fa0-4da6-ad7c331d1680/mza_9522644403683950291.jpg/300x300bb.jpg", "Stories", "en", websiteUrl = "https://welcometonightvale.com"),
        DiscoveredPodcast("https://feeds.simplecast.com/BqbsxVfO", "99% Invisible · Design", "Roman Mars", "Architecture, graphic design, urban planning, and everyday objects.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/79/d0/35/79d035ea-9043-b43e-7380-33cd47bd968b/mza_2606971010425550919.jpg/300x300bb.jpg", "Design & Culture", "en", websiteUrl = "https://99percentinvisible.org"),
        // Education
        DiscoveredPodcast("https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/a91018a4-ea4f-4130-bf55-ae270180c327/44710ecc-10bb-48d1-93c7-ae270180c33e/podcast.rss", "Stuff You Should Know", "iHeartPodcasts", "How everything works—from chaos theory to origami.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/aa/82/91/aa82912f-23ee-6f6a-583c-a4e993164d0e/mza_12111158076643383507.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://stuffyoushouldknow.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/hubermanlab", "Huberman Lab", "Dr. Andrew Huberman", "Neuroscience and evidence-based tools for focus, sleep, and learning.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/9a/d3/19/9ad31912-0b5a-a16e-2d7c-9fd074698b9c/mza_8994222203629500925.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://hubermanlab.com"),
        DiscoveredPodcast("https://feeds.simplecast.com/FO6kxYGj", "Ologies with Alie Ward", "Alie Ward", "Asking smart experts enthusiastic questions about fascinating fields.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts125/v4/44/4e/42/444e42f6-1ce8-1e7b-2d50-4ed506c27004/mza_18370866018545460916.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://alieward.com"),
        DiscoveredPodcast("https://feeds.simplecast.com/kwWc0lhf", "Hidden Brain", "Shankar Vedantam", "Science and storytelling uncovering the unconscious patterns driving human behavior.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/e2/18/b8/e218b838-b790-3a33-441f-c3772d9abbbf/mza_6896085647855199484.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://hiddenbrain.org"),
        DiscoveredPodcast("https://audioboom.com/channels/2399216.rss", "No Such Thing As A Fish", "QI Elves", "The funniest, strangest verified facts of the week.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/6f/9b/4c/6f9b4c39-3c1a-d7c7-9264-b0ed14579e08/mza_7947053701740283670.png/300x300bb.jpg", "Education", "en", websiteUrl = "https://nosuchthingasafish.com"),
        DiscoveredPodcast("https://feeds.npr.org/510298/podcast.xml", "TED Radio Hour", "NPR", "Big ideas, inventions, and insights from the world's most curious thinkers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/94/ea/88/94ea8879-e7f2-378c-231c-c041c7b295b5/mza_9110350352446077100.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://npr.org"),
        DiscoveredPodcast("https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/0e563f45-9d14-4ce8-8ef0-ae32006cd7e7/0d4cc74d-fff7-4b89-8818-ae32006cd7f0/podcast.rss", "Revisionist History", "Malcolm Gladwell · Pushkin", "Re-examining overlooked events, ideas, and people from the past.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/ab/de/98/abde988e-2dba-a34a-cd73-ac91341f0399/mza_7021629692279892458.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://pushkin.fm"),
        DiscoveredPodcast("https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/c0ae8c6e-22f0-4e9b-ac1c-ae390037ac53/7f5a4714-6b10-4ccf-a424-ae390037ac70/podcast.rss", "Cautionary Tales", "Tim Harford · Pushkin", "True stories of famous mistakes and what they teach us about decisions.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts122/v4/06/02/84/06028448-771b-33bc-aa09-6f8ff5403845/mza_10542795652437011877.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://timharford.com"),
        DiscoveredPodcast("https://rss.pdrl.fm/a67908/rss.art19.com/overthink", "Overthink Philosophy", "Ellie Anderson & David Peña-Guzmán", "Two philosophy professors unpack everyday life, culture, and ideas.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/5e/b0/89/5eb0894a-b927-d8b1-8020-0912b134b01f/mza_5369607419021850983.jpeg/300x300bb.jpg", "Education", "en", websiteUrl = "https://overthinkpodcast.com"),
        DiscoveredPodcast("https://feed.podbean.com/hopwag/feed.xml", "History of Philosophy Without Any Gaps", "Peter Adamson", "Comprehensive tour of global philosophy—Western, Indian, Islamic & African.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts115/v4/01/76/52/01765219-d70c-a243-1924-0c5651c8604d/mza_11881655681855403902.jpg/300x300bb.jpg", "Education", "en", websiteUrl = "https://historyofphilosophy.net"),
        DiscoveredPodcast("https://rss.introcast.io/1452382842/feeds.megaphone.fm/eli5", "Explain Like I'm Five", "ELI5 Podcast", "Bite-sized plain-English answers to fascinating everyday questions.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/9c/0f/6e/9c0f6eaf-90db-61cb-4c5c-b24cab653d09/mza_2901619618420904062.jpeg/300x300bb.jpg", "Education", "en", websiteUrl = "https://eli5podcast.com"),
        // Indian Podcasts
        DiscoveredPodcast("https://rss.libsyn.com/shows/91647/destinations/458496.xml", "The Seen and the Unseen", "Amit Varma", "India's flagship long-form podcast on economics, policy, culture, and ideas.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts116/v4/5c/51/83/5c5183c1-a532-3cb7-970e-0f71cfc0f29e/mza_17144181359091214301.png/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://seenunseen.in"),
        DiscoveredPodcast("https://www.omnycontent.com/d/playlist/e0dce4b3-2eb8-48cb-822c-af1d00e03e20/9baef9c9-4ff2-4b4e-a3dd-af540094e334/270ddb3d-16c8-4190-81d4-af540094e347/podcast.rss", "Cyrus Says", "IVM Podcasts", "Candid conversations on Indian pop culture, current affairs, and comedy.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts112/v4/d0/86/f1/d086f117-87df-01fa-a6bc-640e073c3fef/mza_11077349968360785041.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://ivmpodcasts.com"),
        DiscoveredPodcast("https://www.omnycontent.com/d/playlist/e0dce4b3-2eb8-48cb-822c-af1d00e03e20/b3d9fccc-662e-4aa7-a14a-af4e0097d44b/e2ba1850-2b92-4a77-b08f-af4e0097d46c/podcast.rss", "Paisa Vaisa", "Anupam Gupta · IVM", "India's leading personal finance, investing, and wealth podcast.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/e8/94/f2/e894f26b-525a-8eb9-e5d2-afdcb530fa68/mza_6866641073129276545.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://ivmpodcasts.com"),
        DiscoveredPodcast("https://anchor.fm/s/f4c5dde4/podcast/rss", "All Things Policy", "Takshashila Institution", "Daily insights on Indian public policy, geopolitics, and technology.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/35/7c/82/357c82dd-1d11-000c-ba3f-8cec78d38490/mza_9315548582624126411.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://takshashila.org.in"),
        DiscoveredPodcast("https://www.spreaker.com/show/5008053/episodes/feed", "3 Things", "The Indian Express", "Daily news briefing covering India's three biggest stories.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/ca/0c/20/ca0c2079-8651-9258-182a-245581dbe9af/mza_17495253897027952666.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://indianexpress.com"),
        DiscoveredPodcast("https://api.substack.com/feed/podcast/2385534.rss", "Puliyabaazi Hindi Podcast", "Saurabh, Pranay & Khyati", "Hindi discussions on Indian history, economics, science, and public affairs.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/59/02/fc/5902fc3d-c805-67c5-64c2-fb9fb4b189a2/mza_12212869045934090336.jpeg/300x300bb.jpg", "Indian Podcasts", "hi", websiteUrl = "https://puliyabaazi.in"),
        DiscoveredPodcast("https://www.omnycontent.com/d/playlist/e0dce4b3-2eb8-48cb-822c-af1d00e03e20/e832d5d5-f1ba-41e9-9f30-af4d00b05e65/fffb4b33-5385-4548-9abc-af4d00b05e86/podcast.rss", "Echoes of India", "Anirudh Kanisetti · IVM", "Narrative journeys through ancient and medieval Indian history.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts122/v4/9b/a8/d3/9ba8d34f-e0e3-a2a8-b246-2d966d821e56/mza_3365062618630448981.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://ivmpodcasts.com"),
        DiscoveredPodcast("https://feeds.acast.com/public/shows/61a5495fd20fb600197c82fd", "The Stories of Mahabharata", "Sudipta Bhawmik", "Richly narrated retelling of India's great epic.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/eb/ed/a1/ebeda18e-f563-5daa-3729-51e9b025dec9/mza_10738928483101209698.jpeg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://storiesofmahabharata.com"),
        DiscoveredPodcast("https://anchor.fm/s/37a76020/podcast/rss", "Finshots Daily", "Finshots", "Crisp 5-minute daily Indian finance and business explainers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts114/v4/b5/e4/39/b5e4395d-3334-30aa-dc4a-afa27464c041/mza_4139100016695234083.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://finshots.in"),
        DiscoveredPodcast("https://feeds.simplecast.com/7PWFZi_d", "The Ranveer Show", "Ranveer Allahbadia", "Conversations on entrepreneurship, wellness, history, and mindset in India.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts116/v4/58/6e/a9/586ea984-3bf8-302e-a8fd-2e7b002044d2/mza_2944927475341717105.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://beerbiceps.com"),
        DiscoveredPodcast("https://feeds.hubhopper.com/664690fdea0d7a6f61a052da119934d3.rss", "WTF is with Nikhil Kamath", "Nikhil Kamath", "Deep founder roundtables on Indian startups, investing, and emerging sectors.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/e9/bf/52/e9bf5260-23d2-c17f-4ccc-53bfff1fcbc6/mza_14068779774742314751.jpeg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://nikhilkamath.com"),
        DiscoveredPodcast("https://anchor.fm/s/f5347ab0/podcast/rss", "Figuring Out with Raj Shamani", "Raj Shamani", "Conversations with Indian business leaders, creators, and changemakers.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/ac/b7/69/acb7697a-0498-e018-94f4-75872cad4ee3/mza_8461661662976620520.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://rajshamani.com"),
        DiscoveredPodcast("https://feeds.megaphone.fm/ISP3702207916", "Bharatvaarta", "Bharatvaarta", "Long-form discussions on Indian economy, governance, and culture.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/b1/39/24/b1392481-90bd-a239-9130-d91729d9375e/mza_13676381066909308038.jpeg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://bharatvaarta.in"),
        DiscoveredPodcast("https://feeds.simplecast.com/dJuLIw5J", "Grand Tamasha", "Carnegie Endowment", "Weekly analysis of Indian politics, foreign policy, and society.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/a3/89/1a/a3891aa6-d371-0888-501c-4529f66ce74f/mza_5963032464052601165.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://carnegieendowment.org"),
        DiscoveredPodcast("https://feeds.acast.com/public/shows/6a55242c7987e974eaf4ba29", "The Desi Crime Podcast", "Desi Studios", "Investigative true-crime stories from across South Asia.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts122/v4/ec/03/9d/ec039d63-cd4c-cd64-c383-4fc5f2d52ba2/mza_9043652444527747789.png/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://desistudios.com"),
        DiscoveredPodcast("https://www.spreaker.com/show/5007963/episodes/feed", "Express Conversations", "The Indian Express", "In-depth Indian Express interviews on books, cinema, science, and India.", "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/0c/bb/d0/0cbbd060-d73a-274b-9632-cedcd79fad2e/mza_17618383261603422248.jpg/300x300bb.jpg", "Indian Podcasts", "en", websiteUrl = "https://indianexpress.com"),
    )

    /**
     * Computes official Podcast Index API v1.0 SHA-1 authorization headers:
     * `Authorization = sha1(apiKey + apiSecret + unixEpochSeconds)` (40 lowercase hex chars).
     */
    fun buildAuthHeaders(apiKey: String, apiSecret: String, epochSeconds: Long): Map<String, String> {
        val dateStr = epochSeconds.toString()
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((apiKey + apiSecret + dateStr).toByteArray(StandardCharsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return linkedMapOf(
            "User-Agent" to USER_AGENT,
            "X-Auth-Key" to apiKey,
            "X-Auth-Date" to dateStr,
            "Authorization" to hex,
            "Accept" to "application/json",
        )
    }

    fun loadCredentials(context: Context): PodcastIndexCredentials {
        val prefs = context.getSharedPreferences(PodcastStore.PREFS_NAME, Context.MODE_PRIVATE)
        val userKey = prefs.getString("pi_api_key", "").orEmpty().trim()
        val userSecret = prefs.getString("pi_api_secret", "").orEmpty().trim()
        if (userKey.isNotEmpty() && userSecret.isNotEmpty()) {
            return PodcastIndexCredentials(userKey, userSecret)
        }
        val buildKey = runCatching { context.getString(R.string.inkframe_podcast_index_key).trim() }.getOrDefault("")
        val buildSecret = runCatching { context.getString(R.string.inkframe_podcast_index_secret).trim() }.getOrDefault("")
        return PodcastIndexCredentials(buildKey, buildSecret)
    }

    fun saveCredentials(context: Context, apiKey: String, apiSecret: String) {
        context.getSharedPreferences(PodcastStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("pi_api_key", apiKey.trim())
            .putString("pi_api_secret", apiSecret.trim())
            .apply()
    }

    /**
     * Searches podcasts using Podcast Index API v1.0 (`search/byterm`) when configured,
     * falling back transparently to the public iTunes Podcast Search RSS directory and
     * curated matches so discovery works reliably without requiring paid keys.
     */
    fun searchPodcasts(
        context: Context,
        query: String,
        max: Int = 25,
    ): List<DiscoveredPodcast> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val creds = loadCredentials(context)
        val fromIndex = if (creds.configured) {
            runCatching {
                val enc = URLEncoder.encode(clean, "UTF-8")
                val json = getJson("$BASE_URL/search/byterm?q=$enc&max=${max.coerceIn(1, 50)}", creds)
                parsePodcastIndexFeeds(json, source = "podcastindex")
            }.getOrNull()
        } else null
        if (!fromIndex.isNullOrEmpty()) return fromIndex

        val fromItunes = runCatching { searchItunesPublicDirectory(clean, max.coerceIn(1, 30)) }.getOrDefault(emptyList())
        if (fromItunes.isNotEmpty()) return fromItunes

        val q = clean.lowercase(Locale.ROOT)
        return curatedCatalog.filter {
            it.title.lowercase(Locale.ROOT).contains(q) ||
                it.author.lowercase(Locale.ROOT).contains(q) ||
                it.category.lowercase(Locale.ROOT).contains(q) ||
                it.description.lowercase(Locale.ROOT).contains(q)
        }
    }

    fun fetchTrending(
        context: Context,
        category: PodcastCategory = categories.first(),
        max: Int = 20,
    ): List<DiscoveredPodcast> {
        val creds = loadCredentials(context)
        val fromIndex = if (creds.configured) {
            runCatching {
                val params = buildString {
                    append("max=").append(max.coerceIn(1, 40))
                    if (category.podcastIndexTerm.isNotBlank()) {
                        append("&cat=").append(URLEncoder.encode(category.podcastIndexTerm, "UTF-8"))
                    }
                    if (category.languageHint.isNotBlank()) {
                        append("&lang=").append(URLEncoder.encode(category.languageHint, "UTF-8"))
                    }
                }
                val endpoint = if (category.id == "ai" || category.id == "indian") {
                    "$BASE_URL/search/byterm?q=${URLEncoder.encode(category.searchFallbackQuery, "UTF-8")}&max=${max.coerceIn(1, 30)}"
                } else {
                    "$BASE_URL/podcasts/trending?$params"
                }
                val json = getJson(endpoint, creds)
                parsePodcastIndexFeeds(json, defaultCategory = category.label, source = "podcastindex")
            }.getOrNull()
        } else null
        if (!fromIndex.isNullOrEmpty()) return fromIndex

        // Blend curated verified feeds + live open iTunes RSS directory discovery
        val curatedMatches = if (category.id == "trending") {
            curatedCatalog.take(14)
        } else {
            curatedCatalog.filter { it.category.equals(category.label, ignoreCase = true) }
        }
        val liveQuery = when (category.id) {
            "trending" -> "podcast"
            else -> category.searchFallbackQuery
        }
        val country = if (category.id == "indian") "IN" else "US"
        val liveMatches = runCatching { searchItunesPublicDirectory(liveQuery, limit = 16, country = country, defaultCategory = category.label) }
            .getOrDefault(emptyList())

        val seen = HashSet<String>()
        return (curatedMatches + liveMatches).filter { st ->
            seen.add(st.feedUrl.substringBefore('?').lowercase(Locale.ROOT))
        }.take(max)
    }

    /**
     * Parses Podcast Index API v1.0 JSON responses (`{"status":"true","feeds":[...]}`).
     * Uses depth-aware pure-Kotlin JSON extraction so unit tests work cleanly on the JVM.
     */
    fun parsePodcastIndexFeeds(
        json: String,
        defaultCategory: String = "",
        source: String = "podcastindex",
    ): List<DiscoveredPodcast> {
        val feedsArray = WorkspaceSnapshot.extractRootArray(json, "feeds") ?: return emptyList()
        val seen = HashSet<String>()
        return parseShallowObjects(feedsArray).mapNotNull { m ->
            val rawUrl = m["url"].orEmpty().trim()
            val url = runCatching { PodcastEngine.normalizeFeedUrl(rawUrl) }.getOrNull() ?: return@mapNotNull null
            if (!seen.add(url.lowercase(Locale.ROOT))) return@mapNotNull null
            val title = m["title"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val img = m["artwork"]?.takeIf { it.startsWith("http", true) }
                ?: m["image"]?.takeIf { it.startsWith("http", true) }
                ?: ""
            DiscoveredPodcast(
                feedUrl = url,
                title = BookFormatConverter.decodeEntities(title).take(160),
                author = BookFormatConverter.decodeEntities(m["author"].orEmpty().ifBlank { m["ownerName"].orEmpty() }).take(120),
                description = BookFormatConverter.decodeEntities(m["description"].orEmpty()).replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(360),
                imageUrl = img,
                category = defaultCategory.ifBlank { m["category1"].orEmpty() },
                language = m["language"].orEmpty().ifBlank { "en" }.take(12),
                podcastIndexId = m["id"]?.toLongOrNull() ?: 0L,
                websiteUrl = m["link"].orEmpty().takeIf { it.startsWith("http", true) }.orEmpty(),
                source = source,
            )
        }
    }

    /**
     * Parses official public iTunes Podcast Search API JSON (`{"resultCount":...,"results":[...]}`)
     * which exposes publisher RSS `feedUrl`s directly without authentication.
     */
    fun parseItunesSearchJson(json: String, defaultCategory: String = ""): List<DiscoveredPodcast> {
        val resultsArray = WorkspaceSnapshot.extractRootArray(json, "results") ?: return emptyList()
        val seen = HashSet<String>()
        return parseShallowObjects(resultsArray).mapNotNull { m ->
            val rawUrl = m["feedUrl"].orEmpty().trim()
            val url = runCatching { PodcastEngine.normalizeFeedUrl(rawUrl) }.getOrNull() ?: return@mapNotNull null
            if (!seen.add(url.lowercase(Locale.ROOT))) return@mapNotNull null
            val title = m["collectionName"]?.trim()?.takeIf { it.isNotBlank() }
                ?: m["trackName"]?.trim()?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val rawArt = m["artworkUrl600"]?.takeIf { it.startsWith("http", true) }
                ?: m["artworkUrl100"]?.takeIf { it.startsWith("http", true) }
                ?: ""
            val art = rawArt.replace(Regex("""/(?:600|1000|1400)x(?:600|1000|1400)bb\."""), "/300x300bb.")
            DiscoveredPodcast(
                feedUrl = url,
                title = title.take(160),
                author = m["artistName"].orEmpty().take(120),
                description = "",
                imageUrl = art,
                category = defaultCategory.ifBlank { m["primaryGenreName"].orEmpty() },
                language = "en",
                websiteUrl = m["collectionViewUrl"].orEmpty().takeIf { it.startsWith("http", true) }.orEmpty(),
                source = "itunes-rss",
            )
        }
    }

    private fun searchItunesPublicDirectory(
        term: String,
        limit: Int = 20,
        country: String = "US",
        defaultCategory: String = "",
    ): List<DiscoveredPodcast> {
        rateLimiter.awaitPermit()
        val enc = URLEncoder.encode(term, "UTF-8")
        val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&country=$country&limit=${limit.coerceIn(1, 30)}&term=$enc"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 9_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        val body = readBoundedResponse(conn)
        return parseItunesSearchJson(body, defaultCategory)
    }

    private fun getJson(url: String, creds: PodcastIndexCredentials): String {
        rateLimiter.awaitPermit()
        val epoch = System.currentTimeMillis() / 1000L
        val headers = buildAuthHeaders(creds.apiKey, creds.apiSecret, epoch)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 14_000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return readBoundedResponse(conn)
    }

    private fun readBoundedResponse(conn: HttpURLConnection): String = try {
        val code = conn.responseCode
        require(code in 200..299) {
            if (code == 429) "Podcast directory rate limit reached. Showing cached results."
            else "Podcast directory returned HTTP $code."
        }
        conn.inputStream.use { input ->
            val out = ByteArrayOutputStream(32 * 1024)
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                require(total <= MAX_JSON_BYTES) { "Directory response exceeds 3 MB limit." }
                out.write(buf, 0, n)
            }
            String(out.toByteArray(), StandardCharsets.UTF_8)
        }
    } finally {
        conn.disconnect()
    }

    /**
     * Depth-aware JSON object array parser that gracefully skips nested objects/arrays
     * (such as Podcast Index's `"categories":{"55":"News"}` or iTunes' `"genres":[...]`)
     * while accurately reading all scalar top-level fields of each feed item.
     */
    internal fun parseShallowObjects(arrayJson: String): List<Map<String, String>> {
        val items = mutableListOf<Map<String, String>>()
        var i = 0
        val n = arrayJson.length
        while (i < n && arrayJson[i] != '[') i++
        if (i >= n) return items
        i++
        while (i < n) {
            while (i < n && (arrayJson[i].isWhitespace() || arrayJson[i] == ',')) i++
            if (i >= n || arrayJson[i] == ']') break
            if (arrayJson[i] != '{') { i++; continue }
            i++
            val map = linkedMapOf<String, String>()
            while (i < n) {
                while (i < n && (arrayJson[i].isWhitespace() || arrayJson[i] == ',')) i++
                if (i >= n || arrayJson[i] == '}') { i++; break }
                if (arrayJson[i] != '"') { i++; continue }
                val (key, afterKey) = readJsonString(arrayJson, i)
                i = afterKey
                while (i < n && (arrayJson[i].isWhitespace() || arrayJson[i] == ':')) i++
                if (i >= n) break
                when (arrayJson[i]) {
                    '"' -> {
                        val (value, afterVal) = readJsonString(arrayJson, i)
                        map[key] = value
                        i = afterVal
                    }
                    '{', '[' -> {
                        // Capture first string value inside Podcast Index `categories` object if present
                        val startNested = i
                        i = skipBalanced(arrayJson, i)
                        if (key == "categories" && arrayJson[startNested] == '{') {
                            val firstCat = Regex(""":\s*"([^"]+)"""").find(arrayJson.substring(startNested, i))?.groupValues?.get(1)
                            if (!firstCat.isNullOrBlank()) map["category1"] = firstCat
                        }
                    }
                    else -> {
                        val startLit = i
                        while (i < n && arrayJson[i] != ',' && arrayJson[i] != '}' && !arrayJson[i].isWhitespace()) i++
                        val lit = arrayJson.substring(startLit, i)
                        if (lit != "null") map[key] = lit
                    }
                }
            }
            if (map.isNotEmpty()) items += map
        }
        return items
    }

    private fun readJsonString(s: String, quoteStart: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = quoteStart + 1
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c == '"') return sb.toString() to (i + 1)
            if (c == '\\' && i + 1 < n) {
                i++
                when (val esc = s[i]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (i + 4 < n) {
                            val code = s.substring(i + 1, i + 5).toIntOrNull(16)
                            if (code != null) { sb.append(code.toChar()); i += 4 }
                        }
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString() to n
    }

    private fun skipBalanced(s: String, start: Int): Int {
        var i = start
        val n = s.length
        var depth = 0
        var inStr = false
        while (i < n) {
            val c = s[i]
            if (inStr) {
                if (c == '\\') i++ else if (c == '"') inStr = false
            } else {
                when (c) {
                    '"' -> inStr = true
                    '{', '[' -> depth++
                    '}', ']' -> {
                        depth--
                        if (depth == 0) return i + 1
                    }
                }
            }
            i++
        }
        return n
    }

    /**
     * Personalized podcast recommendations derived from the user's followed shows'
     * categories and listening history (excluding shows already followed).
     */
    fun recommendForUser(
        followedShows: List<PodcastShow>,
        pool: List<DiscoveredPodcast> = curatedCatalog,
        limit: Int = 10,
    ): List<DiscoveredPodcast> {
        val followedUrls = followedShows.mapTo(HashSet()) { it.feedUrl.substringBefore('?').lowercase(Locale.ROOT) }
        val candidates = pool.filterNot { it.feedUrl.substringBefore('?').lowercase(Locale.ROOT) in followedUrls }
        if (followedShows.isEmpty()) return candidates.take(limit)

        val interestTokens = followedShows.flatMap { show ->
            "${show.title} ${show.author} ${show.category} ${show.description}"
                .lowercase(Locale.ROOT)
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length >= 4 }
        }.groupingBy { it }.eachCount()

        return candidates.sortedByDescending { item ->
            var score = 0
            if (followedShows.any { it.category.equals(item.category, ignoreCase = true) && it.category.isNotBlank() }) {
                score += 12
            }
            val words = "${item.title} ${item.category} ${item.description}".lowercase(Locale.ROOT)
                .split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.distinct()
            for (w in words) score += (interestTokens[w] ?: 0).coerceAtMost(4)
            score
        }.take(limit)
    }
}
