package dev.inkframe

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

internal enum class StoreFormat(val id: String, val label: String) {
    BOOK("book", "Books"),
    COMIC("comic", "Comics & Manga"),
    AUDIOBOOK("audiobook", "Audiobooks"),
}

internal data class StoreTitle(
    val id: String,
    val title: String,
    val author: String,
    val format: StoreFormat,
    val category: String,
    val description: String,
    val coverUrl: String,
    val priceLabel: String = "",
    val ratingLabel: String = "",
    val isbn: String = "",
    val publisher: String = "",
    val releaseYear: String = "",
    val playBooksUrl: String = "",
    val appleUrl: String = "",
    val source: String = "curated",
)

internal data class AffiliatePartnerConfig(
    val amazonUsTag: String = "",
    val amazonInTag: String = "",
    val libroFmAffiliateId: String = "",
    val playBooksPartnerToken: String = "",
    val koboAffiliateCode: String = "",
    val driveThruAffiliateId: String = "",
    val bookshopAffiliateId: String = "",
    val region: String = defaultRegionCode(),
) {
    val configuredCount: Int
        get() = listOf(
            amazonUsTag,
            amazonInTag,
            libroFmAffiliateId,
            playBooksPartnerToken,
            koboAffiliateCode,
            driveThruAffiliateId,
            bookshopAffiliateId,
        ).count(String::isNotBlank)

    companion object {
        private const val PREFS = "inkframe-store-partners"

        fun defaultRegionCode(): String =
            if (Locale.getDefault().country.equals("IN", ignoreCase = true)) "IN" else "US"

        fun load(context: Context): AffiliatePartnerConfig {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AffiliatePartnerConfig(
                amazonUsTag = p.getString("amazon_us_tag", "").orEmpty().trim(),
                amazonInTag = p.getString("amazon_in_tag", "").orEmpty().trim(),
                libroFmAffiliateId = p.getString("librofm_id", "").orEmpty().trim(),
                playBooksPartnerToken = p.getString("playbooks_token", "").orEmpty().trim(),
                koboAffiliateCode = p.getString("kobo_code", "").orEmpty().trim(),
                driveThruAffiliateId = p.getString("drivethru_id", "").orEmpty().trim(),
                bookshopAffiliateId = p.getString("bookshop_id", "").orEmpty().trim(),
                region = p.getString("region", defaultRegionCode()).orEmpty().ifBlank { defaultRegionCode() },
            )
        }

        fun save(context: Context, config: AffiliatePartnerConfig) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("amazon_us_tag", config.amazonUsTag.trim())
                .putString("amazon_in_tag", config.amazonInTag.trim())
                .putString("librofm_id", config.libroFmAffiliateId.trim())
                .putString("playbooks_token", config.playBooksPartnerToken.trim())
                .putString("kobo_code", config.koboAffiliateCode.trim())
                .putString("drivethru_id", config.driveThruAffiliateId.trim())
                .putString("bookshop_id", config.bookshopAffiliateId.trim())
                .putString("region", config.region.trim().uppercase(Locale.ROOT).ifBlank { "US" })
                .apply()
        }
    }
}

internal data class StorePurchaseOffer(
    val partnerId: String,
    val partnerName: String,
    val subtitle: String,
    val url: String,
    val estimatedCommissionLabel: String,
    val drmFreeImportHint: Boolean = false,
)

internal data class StoreReferralStats(
    val totalClicks: Int,
    val clicksByPartner: Map<String, Int>,
)

/**
 * Paid Bookstore catalog, live vast-collection search (Google Books + Open Library + iTunes Audiobooks),
 * middleman affiliate commission link builder, wishlist, and referral analytics tracker.
 */
internal object BookstoreCatalog {
    private const val USER_AGENT = "InkframeBookstore/1.0 (+https://inkframe.dev)"
    private const val STATE_PREFS = "inkframe-store-state"

    val bookCategories = listOf(
        "Trending",
        "Indian Bestsellers",
        "Fiction",
        "Business & Growth",
        "Sci-Fi & Fantasy",
        "History & Science",
    )

    val comicCategories = listOf(
        "All Comics",
        "Manga",
        "Graphic Novels",
        "Superhero",
    )

    val audiobookCategories = listOf(
        "Top Audiobooks",
        "Self-Growth",
        "Fiction",
        "Sci-Fi & Fantasy",
        "Indian Voices",
    )

    /**
     * 36 curated flagship bestsellers spanning Books, Modern Comics & Manga, and Audiobooks
     * with real ISBN-13s and Open Library cover art for instant rendering even before live queries run.
     */
    val curatedCatalog: List<StoreTitle> = listOf(
        // === BOOKS: TRENDING & BUSINESS ===
        StoreTitle(
            id = "bk-atomic-habits", title = "Atomic Habits", author = "James Clear",
            format = StoreFormat.BOOK, category = "Trending",
            description = "Tiny changes, remarkable results: an evidence-based system for building good habits and breaking bad ones.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780735211292-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.8 ★", isbn = "9780735211292",
            publisher = "Avery", releaseYear = "2018",
        ),
        StoreTitle(
            id = "bk-psychology-money", title = "The Psychology of Money", author = "Morgan Housel",
            format = StoreFormat.BOOK, category = "Business & Growth",
            description = "Timeless lessons on wealth, greed, patience, and happiness told through 19 crisp stories.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780857197689-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.7 ★", isbn = "9780857197689",
            publisher = "Harriman House", releaseYear = "2020",
        ),
        StoreTitle(
            id = "bk-deep-work", title = "Deep Work", author = "Cal Newport",
            format = StoreFormat.BOOK, category = "Business & Growth",
            description = "Rules for focused success in a distracted world.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781455586691-M.jpg",
            priceLabel = "Popular", ratingLabel = "4.6 ★", isbn = "9781455586691",
            publisher = "Grand Central", releaseYear = "2016",
        ),
        StoreTitle(
            id = "bk-sapiens", title = "Sapiens: A Brief History of Humankind", author = "Yuval Noah Harari",
            format = StoreFormat.BOOK, category = "History & Science",
            description = "Sweeping journey through human history, cognition, empire, and modern science.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780062316097-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.7 ★", isbn = "9780062316097",
            publisher = "Harper", releaseYear = "2015",
        ),
        StoreTitle(
            id = "bk-nexus", title = "Nexus: A Brief History of Information Networks", author = "Yuval Noah Harari",
            format = StoreFormat.BOOK, category = "History & Science",
            description = "How information networks—from the Stone Age to modern AI—shape human destiny.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780593734223-M.jpg",
            priceLabel = "New Release", ratingLabel = "4.5 ★", isbn = "9780593734223",
            publisher = "Random House", releaseYear = "2024",
        ),
        StoreTitle(
            id = "bk-thinking-fast", title = "Thinking, Fast and Slow", author = "Daniel Kahneman",
            format = StoreFormat.BOOK, category = "History & Science",
            description = "Nobel laureate Daniel Kahneman unpacks the two systems that drive how we think and decide.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780374533557-M.jpg",
            priceLabel = "Classic Hit", ratingLabel = "4.6 ★", isbn = "9780374533557",
            publisher = "FSG", releaseYear = "2011",
        ),
        // === BOOKS: SCI-FI & FANTASY ===
        StoreTitle(
            id = "bk-project-hail-mary", title = "Project Hail Mary", author = "Andy Weir",
            format = StoreFormat.BOOK, category = "Sci-Fi & Fantasy",
            description = "A lone astronaut wakes millions of miles from home with Earth's survival resting on an ingenious alliance.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780593135204-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.9 ★", isbn = "9780593135204",
            publisher = "Ballantine", releaseYear = "2021",
        ),
        StoreTitle(
            id = "bk-dune", title = "Dune", author = "Frank Herbert",
            format = StoreFormat.BOOK, category = "Sci-Fi & Fantasy",
            description = "The towering desert epic of politics, ecology, and prophecy on Arrakis.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780441172719-M.jpg",
            priceLabel = "Essential", ratingLabel = "4.8 ★", isbn = "9780441172719",
            publisher = "Ace", releaseYear = "1965",
        ),
        StoreTitle(
            id = "bk-three-body", title = "The Three-Body Problem", author = "Cixin Liu",
            format = StoreFormat.BOOK, category = "Sci-Fi & Fantasy",
            description = "Hugo Award-winning first-contact sci-fi masterpiece spanning astrophysics and civilizations.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780765382030-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.6 ★", isbn = "9780765382030",
            publisher = "Tor", releaseYear = "2014",
        ),
        StoreTitle(
            id = "bk-way-of-kings", title = "The Way of Kings", author = "Brandon Sanderson",
            format = StoreFormat.BOOK, category = "Sci-Fi & Fantasy",
            description = "Book One of The Stormlight Archive—epic worldbuilding, radiant knights, and highstorms.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780765326355-M.jpg",
            priceLabel = "Epic Fantasy", ratingLabel = "4.9 ★", isbn = "9780765326355",
            publisher = "Tor", releaseYear = "2010",
        ),
        // === BOOKS: FICTION ===
        StoreTitle(
            id = "bk-james", title = "James", author = "Percival Everett",
            format = StoreFormat.BOOK, category = "Fiction",
            description = "Pulitzer Prize-winning, electrifying reimagining of Huckleberry Finn told through Jim's eyes.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780385550369-M.jpg",
            priceLabel = "Award Winner", ratingLabel = "4.8 ★", isbn = "9780385550369",
            publisher = "Doubleday", releaseYear = "2024",
        ),
        StoreTitle(
            id = "bk-tomorrow", title = "Tomorrow, and Tomorrow, and Tomorrow", author = "Gabrielle Zevin",
            format = StoreFormat.BOOK, category = "Fiction",
            description = "Two friends reunite to build groundbreaking video games across thirty years of art and ambition.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780593321201-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.7 ★", isbn = "9780593321201",
            publisher = "Knopf", releaseYear = "2022",
        ),
        StoreTitle(
            id = "bk-pachinko", title = "Pachinko", author = "Min Jin Lee",
            format = StoreFormat.BOOK, category = "Fiction",
            description = "Sweeping four-generation saga of resilience, family, and identity between Korea and Japan.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781455563920-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.7 ★", isbn = "9781455563920",
            publisher = "Grand Central", releaseYear = "2017",
        ),
        // === BOOKS: INDIAN BESTSELLERS ===
        StoreTitle(
            id = "bk-wings-fire", title = "Wings of Fire: An Autobiography", author = "A. P. J. Abdul Kalam",
            format = StoreFormat.BOOK, category = "Indian Bestsellers",
            description = "The inspiring life story of India's Missile Man and former President, from Rameswaram to ISRO.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9788173711466-M.jpg",
            priceLabel = "India Classic", ratingLabel = "4.8 ★", isbn = "9788173711466",
            publisher = "Universities Press", releaseYear = "1999",
        ),
        StoreTitle(
            id = "bk-meluha", title = "The Immortals of Meluha", author = "Amish Tripathi",
            format = StoreFormat.BOOK, category = "Indian Bestsellers",
            description = "Book One of the Shiva Trilogy—mythological adventure set in the ancient Indus Valley.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9789380658742-M.jpg",
            priceLabel = "India Bestseller", ratingLabel = "4.6 ★", isbn = "9789380658742",
            publisher = "Westland", releaseYear = "2010",
        ),
        StoreTitle(
            id = "bk-palace-illusions", title = "The Palace of Illusions", author = "Chitra Banerjee Divakaruni",
            format = StoreFormat.BOOK, category = "Indian Bestsellers",
            description = "The Mahabharata brilliantly retold through the fierce voice of Draupadi.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781400096206-M.jpg",
            priceLabel = "India Favorite", ratingLabel = "4.7 ★", isbn = "9781400096206",
            publisher = "Anchor", releaseYear = "2008",
        ),
        StoreTitle(
            id = "bk-discovery-india", title = "The Discovery of India", author = "Jawaharlal Nehru",
            format = StoreFormat.BOOK, category = "Indian Bestsellers",
            description = "A sweeping, deeply personal panorama of Indian history, philosophy, and culture.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780143031031-M.jpg",
            priceLabel = "Essential", ratingLabel = "4.7 ★", isbn = "9780143031031",
            publisher = "Penguin India", releaseYear = "1946",
        ),
        StoreTitle(
            id = "bk-tomb-of-sand", title = "Tomb of Sand", author = "Geetanjali Shree",
            format = StoreFormat.BOOK, category = "Indian Bestsellers",
            description = "International Booker Prize-winning Hindi novel of wit, borders, and reinvention.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781911284611-M.jpg",
            priceLabel = "Booker Winner", ratingLabel = "4.5 ★", isbn = "9781911284611",
            publisher = "Tilted Axis", releaseYear = "2022",
        ),
        StoreTitle(
            id = "bk-ikigai", title = "Ikigai: The Japanese Secret to a Long and Happy Life", author = "Héctor García & Francesc Miralles",
            format = StoreFormat.BOOK, category = "Trending",
            description = "Discovering purpose, flow, and calm daily rituals inspired by Okinawa's centenarians.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780143130727-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.6 ★", isbn = "9780143130727",
            publisher = "Penguin Life", releaseYear = "2017",
        ),

        // === COMICS & MANGA ===
        StoreTitle(
            id = "cm-one-piece-1", title = "One Piece, Vol. 1: Romance Dawn", author = "Eiichiro Oda",
            format = StoreFormat.COMIC, category = "Manga",
            description = "Monkey D. Luffy sets sail across the Grand Line in the world's bestselling manga adventure.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781569319017-M.jpg",
            priceLabel = "Top Manga", ratingLabel = "4.9 ★", isbn = "9781569319017",
            publisher = "VIZ Media", releaseYear = "2003",
        ),
        StoreTitle(
            id = "cm-vagabond-1", title = "Vagabond (VIZBIG Edition), Vol. 1", author = "Takehiko Inoue",
            format = StoreFormat.COMIC, category = "Manga",
            description = "Breathtaking ink-brush samurai masterpiece following Miyamoto Musashi's path.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781421520544-M.jpg",
            priceLabel = "Collector's", ratingLabel = "4.9 ★", isbn = "9781421520544",
            publisher = "VIZ Media", releaseYear = "2008",
        ),
        StoreTitle(
            id = "cm-spy-family-1", title = "Spy x Family, Vol. 1", author = "Tatsuya Endo",
            format = StoreFormat.COMIC, category = "Manga",
            description = "A master spy, an assassin, and a telepathic child form the world's funniest fake family.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781974715466-M.jpg",
            priceLabel = "Trending Manga", ratingLabel = "4.8 ★", isbn = "9781974715466",
            publisher = "VIZ Media", releaseYear = "2020",
        ),
        StoreTitle(
            id = "cm-solo-leveling-1", title = "Solo Leveling, Vol. 1 (Full Color Comic)", author = "DUBU & Chugong",
            format = StoreFormat.COMIC, category = "Manga",
            description = "Full-color hit manhwa: the world's weakest hunter unlocks a secret system to level up endlessly.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781975319434-M.jpg",
            priceLabel = "Full Color", ratingLabel = "4.9 ★", isbn = "9781975319434",
            publisher = "Yen Press", releaseYear = "2021",
        ),
        StoreTitle(
            id = "cm-watchmen", title = "Watchmen", author = "Alan Moore & Dave Gibbons",
            format = StoreFormat.COMIC, category = "Graphic Novels",
            description = "The landmark graphic novel that transformed superhero storytelling forever.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781779501127-M.jpg",
            priceLabel = "Essential", ratingLabel = "4.8 ★", isbn = "9781779501127",
            publisher = "DC Comics", releaseYear = "2019",
        ),
        StoreTitle(
            id = "cm-saga-1", title = "Saga, Volume 1", author = "Brian K. Vaughan & Fiona Staples",
            format = StoreFormat.COMIC, category = "Graphic Novels",
            description = "Eisner-winning space opera about two star-crossed parents fleeing a galactic war.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781607066019-M.jpg",
            priceLabel = "Eisner Winner", ratingLabel = "4.8 ★", isbn = "9781607066019",
            publisher = "Image Comics", releaseYear = "2012",
        ),
        StoreTitle(
            id = "cm-maus", title = "The Complete Maus", author = "Art Spiegelman",
            format = StoreFormat.COMIC, category = "Graphic Novels",
            description = "Pulitzer Prize-winning graphic memoir of survival, memory, and family history.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780679406419-M.jpg",
            priceLabel = "Pulitzer Winner", ratingLabel = "4.9 ★", isbn = "9780679406419",
            publisher = "Pantheon", releaseYear = "1996",
        ),
        StoreTitle(
            id = "cm-invincible-1", title = "Invincible Compendium, Vol. 1", author = "Robert Kirkman & Ryan Ottley",
            format = StoreFormat.COMIC, category = "Superhero",
            description = "High-stakes modern superhero saga starting from Mark Grayson's first day discovering his powers.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781607064114-M.jpg",
            priceLabel = "Compendium", ratingLabel = "4.9 ★", isbn = "9781607064114",
            publisher = "Image Comics", releaseYear = "2011",
        ),
        StoreTitle(
            id = "cm-batman-year-one", title = "Batman: Year One", author = "Frank Miller & David Mazzucchelli",
            format = StoreFormat.COMIC, category = "Superhero",
            description = "The definitive noir origin of Batman and Lieutenant James Gordon in Gotham City.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781401207526-M.jpg",
            priceLabel = "Classic", ratingLabel = "4.8 ★", isbn = "9781401207526",
            publisher = "DC Comics", releaseYear = "2005",
        ),

        // === AUDIOBOOKS ===
        StoreTitle(
            id = "ab-atomic-habits", title = "Atomic Habits (Unabridged Audiobook)", author = "James Clear",
            format = StoreFormat.AUDIOBOOK, category = "Self-Growth",
            description = "Read by the author—practical frameworks for compounding 1% daily improvements.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780735211292-M.jpg",
            priceLabel = "Top Audiobook", ratingLabel = "4.9 ★", isbn = "9781524779269",
            publisher = "Penguin Audio", releaseYear = "2018",
        ),
        StoreTitle(
            id = "ab-project-hail-mary", title = "Project Hail Mary (Audible Award Winner)", author = "Andy Weir · Read by Ray Porter",
            format = StoreFormat.AUDIOBOOK, category = "Sci-Fi & Fantasy",
            description = "Widely acclaimed as one of the finest sci-fi audiobook performances ever recorded.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780593135204-M.jpg",
            priceLabel = "Award Winner", ratingLabel = "4.9 ★", isbn = "9780593395561",
            publisher = "Audible Studios", releaseYear = "2021",
        ),
        StoreTitle(
            id = "ab-cant-hurt-me", title = "Can't Hurt Me: Master Your Mind", author = "David Goggins",
            format = StoreFormat.AUDIOBOOK, category = "Self-Growth",
            description = "Includes bonus unscripted podcast-style commentary between chapters.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781544512280-M.jpg",
            priceLabel = "Bestseller", ratingLabel = "4.8 ★", isbn = "9781544512280",
            publisher = "Lioncrest", releaseYear = "2018",
        ),
        StoreTitle(
            id = "ab-dune", title = "Dune (Full-Cast Audiobook)", author = "Frank Herbert",
            format = StoreFormat.AUDIOBOOK, category = "Sci-Fi & Fantasy",
            description = "Immersive multi-voice audio production of Frank Herbert's science fiction milestone.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780441172719-M.jpg",
            priceLabel = "Full Cast", ratingLabel = "4.8 ★", isbn = "9781427201430",
            publisher = "Macmillan Audio", releaseYear = "2007",
        ),
        StoreTitle(
            id = "ab-psychology-money", title = "The Psychology of Money (Audiobook)", author = "Morgan Housel",
            format = StoreFormat.AUDIOBOOK, category = "Self-Growth",
            description = "Crisp, listener-friendly 6-hour masterclass on long-term wealth and behavior.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780857197689-M.jpg",
            priceLabel = "Top Finance", ratingLabel = "4.8 ★", isbn = "9780857197689",
            publisher = "Harriman House", releaseYear = "2020",
        ),
        StoreTitle(
            id = "ab-covenant-water", title = "The Covenant of Water (Read by the Author)", author = "Abraham Verghese",
            format = StoreFormat.AUDIOBOOK, category = "Indian Voices",
            description = "Luminous generational saga set across Kerala, warmly narrated by Abraham Verghese himself.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780802162175-M.jpg",
            priceLabel = "Oprah Pick", ratingLabel = "4.9 ★", isbn = "9780802162175",
            publisher = "Grove Press", releaseYear = "2023",
        ),
        StoreTitle(
            id = "ab-mythos", title = "Mythos (Read by Stephen Fry)", author = "Stephen Fry",
            format = StoreFormat.AUDIOBOOK, category = "Fiction",
            description = "Greek myths retold with unforgettable wit and warmth by Stephen Fry.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9781452178912-M.jpg",
            priceLabel = "Listener Pick", ratingLabel = "4.9 ★", isbn = "9781452178912",
            publisher = "Penguin Audio", releaseYear = "2018",
        ),
        StoreTitle(
            id = "ab-shantaram", title = "Shantaram", author = "Gregory David Roberts",
            format = StoreFormat.AUDIOBOOK, category = "Indian Voices",
            description = "Epic, atmospheric audiobook journey through the streets and soul of Bombay.",
            coverUrl = "https://covers.openlibrary.org/b/isbn/9780312330538-M.jpg",
            priceLabel = "Epic Listen", ratingLabel = "4.8 ★", isbn = "9780312330538",
            publisher = "Macmillan Audio", releaseYear = "2003",
        ),
    )

    fun filterCurated(format: StoreFormat, category: String): List<StoreTitle> {
        val byFormat = curatedCatalog.filter { it.format == format }
        return when (category) {
            "Trending", "All Comics", "Top Audiobooks" -> byFormat
            else -> byFormat.filter { it.category.equals(category, ignoreCase = true) }
        }
    }

    /**
     * Builds 100% digital-only affiliate-attributed purchase links across partner digital stores
     * (eBooks, Digital Comics & Manga, and Digital Audiobooks — zero physical/offline shipping).
     */
    fun buildPurchaseOffers(item: StoreTitle, config: AffiliatePartnerConfig): List<StorePurchaseOffer> {
        val cleanQuery = "${item.title} ${item.author}".trim()
        val encQuery = URLEncoder.encode(cleanQuery, "UTF-8")
        val isIndia = config.region.equals("IN", ignoreCase = true)

        val playUrl = buildString {
            if (item.playBooksUrl.startsWith("https://", true)) {
                append(item.playBooksUrl)
            } else {
                append("https://play.google.com/store/search?q=").append(encQuery).append("&c=books")
            }
            if (config.playBooksPartnerToken.isNotBlank()) {
                append(if ('?' in this) "&" else "?")
                append("pcampaignid=").append(URLEncoder.encode(config.playBooksPartnerToken, "UTF-8"))
            }
        }

        val amazonHost = if (isIndia) "www.amazon.in" else "www.amazon.com"
        val amazonTag = if (isIndia) config.amazonInTag.ifBlank { config.amazonUsTag } else config.amazonUsTag
        val amazonDigitalQuery = when (item.format) {
            StoreFormat.AUDIOBOOK -> "$cleanQuery audible audiobook"
            StoreFormat.COMIC -> "$cleanQuery kindle comic manga"
            StoreFormat.BOOK -> "$cleanQuery kindle ebook"
        }
        val amazonDigitalUrl = buildString {
            append("https://").append(amazonHost).append("/s?k=")
                .append(URLEncoder.encode(amazonDigitalQuery, "UTF-8"))
                .append("&i=digital-text")
            if (amazonTag.isNotBlank()) {
                append("&tag=").append(URLEncoder.encode(amazonTag, "UTF-8"))
            }
        }

        val libroUrl = buildString {
            append("https://libro.fm/search?q=").append(encQuery)
            if (config.libroFmAffiliateId.isNotBlank()) {
                append("&affiliate=").append(URLEncoder.encode(config.libroFmAffiliateId, "UTF-8"))
            }
        }

        val koboUrl = buildString {
            append("https://www.kobo.com/search?query=").append(encQuery)
            if (config.koboAffiliateCode.isNotBlank()) {
                append("&utm_source=inkframe&utm_medium=affiliate&utm_campaign=")
                    .append(URLEncoder.encode(config.koboAffiliateCode, "UTF-8"))
            }
        }

        val driveThruUrl = buildString {
            append("https://www.drivethrucomics.com/browse.php?keywords=").append(encQuery)
            if (config.driveThruAffiliateId.isNotBlank()) {
                append("&affiliate_id=").append(URLEncoder.encode(config.driveThruAffiliateId, "UTF-8"))
            }
        }

        val cleanIsbn = item.isbn.replace(Regex("[^0-9Xx]"), "")
        val bookshopUrl = when {
            config.bookshopAffiliateId.isNotBlank() && cleanIsbn.length == 13 ->
                "https://bookshop.org/a/${URLEncoder.encode(config.bookshopAffiliateId, "UTF-8")}/$cleanIsbn"
            config.bookshopAffiliateId.isNotBlank() ->
                "https://bookshop.org/a/${URLEncoder.encode(config.bookshopAffiliateId, "UTF-8")}?keywords=$encQuery"
            else ->
                "https://bookshop.org/beta-search?keywords=$encQuery"
        }

        val offers = mutableListOf<StorePurchaseOffer>()
        when (item.format) {
            StoreFormat.AUDIOBOOK -> {
                offers += StorePurchaseOffer(
                    partnerId = "librofm",
                    partnerName = "Libro.fm (DRM-Free MP3)",
                    subtitle = "Download MP3s & import straight into Inkframe Audiobooks",
                    url = libroUrl,
                    estimatedCommissionLabel = "10%–30%",
                    drmFreeImportHint = true,
                )
                offers += StorePurchaseOffer(
                    partnerId = "play_books",
                    partnerName = "Google Play Audiobooks",
                    subtitle = "Instant digital audiobook on Android",
                    url = playUrl,
                    estimatedCommissionLabel = "~7%",
                )
                offers += StorePurchaseOffer(
                    partnerId = if (isIndia) "amazon_in" else "amazon_us",
                    partnerName = if (isIndia) "Audible India" else "Audible",
                    subtitle = "Instant digital streaming & trial offers",
                    url = amazonDigitalUrl,
                    estimatedCommissionLabel = "Bounty + 4.5%",
                )
            }
            StoreFormat.COMIC -> {
                offers += StorePurchaseOffer(
                    partnerId = "play_books",
                    partnerName = "Google Play Comics & Manga",
                    subtitle = "Instant digital comic & manga volumes on Android",
                    url = playUrl,
                    estimatedCommissionLabel = "~7%",
                )
                offers += StorePurchaseOffer(
                    partnerId = "drivethru",
                    partnerName = "DriveThruComics (DRM-Free PDF/CBZ)",
                    subtitle = "Many indie digital comics import directly into Inkframe",
                    url = driveThruUrl,
                    estimatedCommissionLabel = "5%–15%",
                    drmFreeImportHint = true,
                )
                offers += StorePurchaseOffer(
                    partnerId = if (isIndia) "amazon_in" else "amazon_us",
                    partnerName = if (isIndia) "Kindle / ComiXology India" else "Kindle / ComiXology",
                    subtitle = "Instant digital manga & graphic novels",
                    url = amazonDigitalUrl,
                    estimatedCommissionLabel = "4.5%",
                )
            }
            StoreFormat.BOOK -> {
                offers += StorePurchaseOffer(
                    partnerId = "bookshop_ebooks",
                    partnerName = "Bookshop.org eBooks (10% Indie Partner)",
                    subtitle = "Supports indie bookstores · Readium LCP digital edition",
                    url = bookshopUrl,
                    estimatedCommissionLabel = "10%",
                )
                offers += StorePurchaseOffer(
                    partnerId = "play_books",
                    partnerName = "Google Play Books (eBook)",
                    subtitle = "Instant digital eBook edition on Android",
                    url = playUrl,
                    estimatedCommissionLabel = "~7%",
                )
                offers += StorePurchaseOffer(
                    partnerId = "kobo",
                    partnerName = "Rakuten Kobo (eBook)",
                    subtitle = "Global digital EPUB & eBook store",
                    url = koboUrl,
                    estimatedCommissionLabel = "5%",
                )
                offers += StorePurchaseOffer(
                    partnerId = if (isIndia) "amazon_in" else "amazon_us",
                    partnerName = if (isIndia) "Kindle Store India" else "Kindle eBook Store",
                    subtitle = "Instant Kindle digital edition",
                    url = amazonDigitalUrl,
                    estimatedCommissionLabel = "4.5%",
                )
            }
        }
        return offers
    }

    /**
     * Parses remote partner config JSON served by `/inkframe/store/config` so your cloud server
     * can update digital affiliate IDs across all Android & Web users without pushing an app update.
     */
    fun parseRemotePartnerConfig(rawJson: String, current: AffiliatePartnerConfig): AffiliatePartnerConfig {
        val obj = FreeLibraryCatalog.parseMiniJson(rawJson) as? Map<*, *> ?: return current
        fun pick(key: String, fallback: String): String =
            obj[key]?.toString()?.trim()?.takeIf(String::isNotBlank) ?: fallback
        return current.copy(
            libroFmAffiliateId = pick("libroFmAffiliateId", current.libroFmAffiliateId),
            playBooksPartnerToken = pick("playBooksPartnerToken", current.playBooksPartnerToken),
            koboAffiliateCode = pick("koboAffiliateCode", current.koboAffiliateCode),
            amazonInTag = pick("amazonInTag", current.amazonInTag),
            amazonUsTag = pick("amazonUsTag", current.amazonUsTag),
            driveThruAffiliateId = pick("driveThruAffiliateId", current.driveThruAffiliateId),
            bookshopAffiliateId = pick("bookshopAffiliateId", current.bookshopAffiliateId),
        )
    }

    /** Fetches remote partner IDs from the configured Inkframe server (if available). */
    fun syncRemotePartnerConfig(context: Context, serverBaseUrl: String): AffiliatePartnerConfig {
        val current = AffiliatePartnerConfig.load(context)
        val base = serverBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("http://", true) && !base.startsWith("https://", true)) return current
        val json = runCatching { fetchJson("$base/inkframe/store/config") }.getOrDefault("")
        if (json.isBlank()) return current
        val merged = parseRemotePartnerConfig(json, current)
        if (merged != current) AffiliatePartnerConfig.save(context, merged)
        return merged
    }

    /**
     * Searches millions of latest commercial Books, Modern Comics & Manga, and Audiobooks
     * via live Google Books API, Open Library API, and Apple iTunes Audiobooks API.
     */
    fun searchLiveCatalog(query: String, format: StoreFormat, limit: Int = 24): List<StoreTitle> {
        val clean = query.trim()
        if (clean.length < 2) return curatedCatalog.filter { it.format == format }
        val qLower = clean.lowercase(Locale.ROOT)
        val local = curatedCatalog.filter {
            it.format == format && (
                it.title.lowercase(Locale.ROOT).contains(qLower) ||
                    it.author.lowercase(Locale.ROOT).contains(qLower) ||
                    it.category.lowercase(Locale.ROOT).contains(qLower)
                )
        }
        val remote = when (format) {
            StoreFormat.AUDIOBOOK -> {
                val enc = URLEncoder.encode(clean, "UTF-8")
                runCatching {
                    val json = fetchJson("https://itunes.apple.com/search?term=$enc&media=audiobook&limit=$limit")
                    parseItunesAudiobooksJson(json)
                }.getOrDefault(emptyList())
            }
            StoreFormat.COMIC -> {
                val enc = URLEncoder.encode("$clean comic OR manga OR graphic novel", "UTF-8")
                val fromGoogle = runCatching {
                    val json = fetchJson("https://www.googleapis.com/books/v1/volumes?q=$enc&maxResults=$limit&printType=books")
                    parseGoogleBooksJson(json, StoreFormat.COMIC)
                }.getOrDefault(emptyList())
                if (fromGoogle.size >= 4) fromGoogle else {
                    val olEnc = URLEncoder.encode("$clean manga comic", "UTF-8")
                    val fromOl = runCatching {
                        val json = fetchJson("https://openlibrary.org/search.json?q=$olEnc&limit=16")
                        parseOpenLibraryJson(json, StoreFormat.COMIC)
                    }.getOrDefault(emptyList())
                    fromGoogle + fromOl
                }
            }
            StoreFormat.BOOK -> {
                val enc = URLEncoder.encode(clean, "UTF-8")
                val fromGoogle = runCatching {
                    val json = fetchJson("https://www.googleapis.com/books/v1/volumes?q=$enc&maxResults=$limit&printType=books")
                    parseGoogleBooksJson(json, StoreFormat.BOOK)
                }.getOrDefault(emptyList())
                if (fromGoogle.size >= 4) fromGoogle else {
                    val fromOl = runCatching {
                        val json = fetchJson("https://openlibrary.org/search.json?q=$enc&limit=16")
                        parseOpenLibraryJson(json, StoreFormat.BOOK)
                    }.getOrDefault(emptyList())
                    fromGoogle + fromOl
                }
            }
        }
        return (local + remote).distinctBy { "${it.title.lowercase(Locale.ROOT)}|${it.author.lowercase(Locale.ROOT)}" }.take(limit)
    }

    /** Pure-Kotlin parser for Google Books Volumes JSON (`{"items":[...]}`). */
    fun parseGoogleBooksJson(rawJson: String, format: StoreFormat): List<StoreTitle> {
        val root = FreeLibraryCatalog.parseMiniJson(rawJson) as? Map<*, *> ?: return emptyList()
        val items = root["items"] as? List<*> ?: return emptyList()
        return buildList {
            for (raw in items) {
                val obj = raw as? Map<*, *> ?: continue
                val volId = obj["id"]?.toString()?.trim().orEmpty()
                val info = obj["volumeInfo"] as? Map<*, *> ?: continue
                val title = info["title"]?.toString()?.trim().orEmpty()
                if (volId.isEmpty() || title.isEmpty()) continue
                val authors = (info["authors"] as? List<*>)?.mapNotNull { it?.toString()?.trim() }
                    ?.filter(String::isNotBlank).orEmpty()
                val author = authors.take(2).joinToString(", ").ifBlank { "Publisher Edition" }
                val cats = (info["categories"] as? List<*>)?.mapNotNull { it?.toString()?.trim() }.orEmpty()
                val category = cats.firstOrNull().orEmpty().ifBlank { if (format == StoreFormat.COMIC) "Comics & Manga" else "Books" }
                val desc = info["description"]?.toString().orEmpty()
                    .replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(240)
                val images = info["imageLinks"] as? Map<*, *>
                val rawThumb = (images?.get("thumbnail") ?: images?.get("smallThumbnail"))?.toString().orEmpty().trim()
                val coverUrl = if (rawThumb.startsWith("http://", true)) "https://" + rawThumb.substring(7) else rawThumb
                val identifiers = info["industryIdentifiers"] as? List<*>
                val isbn13 = identifiers?.mapNotNull { it as? Map<*, *> }
                    ?.firstOrNull { it["type"]?.toString() == "ISBN_13" }
                    ?.get("identifier")?.toString().orEmpty()
                val isbn10 = identifiers?.mapNotNull { it as? Map<*, *> }
                    ?.firstOrNull { it["type"]?.toString() == "ISBN_10" }
                    ?.get("identifier")?.toString().orEmpty()
                val rating = (info["averageRating"] as? Number)?.toDouble()
                val ratingLabel = if (rating != null && rating > 0.0) String.format(Locale.US, "%.1f ★", rating) else ""
                val saleInfo = obj["saleInfo"] as? Map<*, *>
                val priceMap = (saleInfo?.get("retailPrice") ?: saleInfo?.get("listPrice")) as? Map<*, *>
                val priceLabel = formatRetailPrice(priceMap?.get("amount"), priceMap?.get("currencyCode")?.toString().orEmpty())
                val buyLink = saleInfo?.get("buyLink")?.toString()?.trim()
                    ?.takeIf { it.startsWith("https://", true) }
                    ?: info["infoLink"]?.toString()?.trim()?.takeIf { it.startsWith("https://", true) }.orEmpty()
                val pubDate = info["publishedDate"]?.toString().orEmpty().take(4)
                add(
                    StoreTitle(
                        id = "gb-$volId",
                        title = title.take(160),
                        author = author.take(120),
                        format = format,
                        category = category.take(40),
                        description = desc,
                        coverUrl = coverUrl,
                        priceLabel = priceLabel,
                        ratingLabel = ratingLabel,
                        isbn = isbn13.ifBlank { isbn10 },
                        publisher = info["publisher"]?.toString().orEmpty().take(80),
                        releaseYear = pubDate,
                        playBooksUrl = buyLink,
                        source = "google_books",
                    ),
                )
            }
        }
    }

    /** Pure-Kotlin parser for Open Library Search JSON (`{"docs":[...]}`). */
    fun parseOpenLibraryJson(rawJson: String, format: StoreFormat): List<StoreTitle> {
        val root = FreeLibraryCatalog.parseMiniJson(rawJson) as? Map<*, *> ?: return emptyList()
        val docs = root["docs"] as? List<*> ?: return emptyList()
        return buildList {
            for (raw in docs) {
                val obj = raw as? Map<*, *> ?: continue
                val title = obj["title"]?.toString()?.trim().orEmpty()
                if (title.isEmpty()) continue
                val key = obj["key"]?.toString()?.trim().orEmpty().ifBlank { title }
                val author = (obj["author_name"] as? List<*>)?.firstOrNull()?.toString()?.trim().orEmpty()
                val coverId = (obj["cover_i"] as? Number)?.toLong()
                val isbn = (obj["isbn"] as? List<*>)?.firstOrNull { it?.toString()?.length == 13 }?.toString()
                    ?: (obj["isbn"] as? List<*>)?.firstOrNull()?.toString().orEmpty()
                val coverUrl = when {
                    coverId != null && coverId > 0 -> "https://covers.openlibrary.org/b/id/$coverId-M.jpg"
                    isbn.isNotBlank() -> "https://covers.openlibrary.org/b/isbn/$isbn-M.jpg"
                    else -> ""
                }
                val yr = (obj["first_publish_year"] as? Number)?.toInt()?.toString().orEmpty()
                add(
                    StoreTitle(
                        id = "ol-${key.hashCode()}",
                        title = title.take(160),
                        author = author.ifBlank { "Author" }.take(120),
                        format = format,
                        category = if (format == StoreFormat.COMIC) "Comics & Manga" else "Books",
                        description = if (yr.isNotBlank()) "First published $yr · Available in print and digital editions." else "",
                        coverUrl = coverUrl,
                        isbn = isbn,
                        releaseYear = yr,
                        source = "open_library",
                    ),
                )
            }
        }
    }

    /** Pure-Kotlin parser for Apple iTunes Audiobooks Search JSON (`{"results":[...]}`). */
    fun parseItunesAudiobooksJson(rawJson: String): List<StoreTitle> {
        val root = FreeLibraryCatalog.parseMiniJson(rawJson) as? Map<*, *> ?: return emptyList()
        val results = root["results"] as? List<*> ?: return emptyList()
        return buildList {
            for (raw in results) {
                val obj = raw as? Map<*, *> ?: continue
                val title = obj["collectionName"]?.toString()?.trim().orEmpty()
                if (title.isEmpty()) continue
                val colId = (obj["collectionId"] as? Number)?.toLong()?.toString() ?: title.hashCode().toString()
                val author = obj["artistName"]?.toString()?.trim().orEmpty()
                val rawArt = obj["artworkUrl100"]?.toString()?.trim().orEmpty()
                val coverUrl = rawArt.replace("/100x100bb.", "/300x300bb.")
                val priceLabel = formatRetailPrice(obj["collectionPrice"], obj["currency"]?.toString().orEmpty())
                val desc = BookFormatConverter.decodeEntities(
                    obj["description"]?.toString().orEmpty().replace(Regex("<[^>]+>"), " "),
                ).replace(Regex("\\s+"), " ").trim().take(240)
                val yr = obj["releaseDate"]?.toString().orEmpty().take(4)
                val appleUrl = obj["collectionViewUrl"]?.toString()?.trim().orEmpty()
                add(
                    StoreTitle(
                        id = "it-$colId",
                        title = title.take(160),
                        author = author.ifBlank { "Narrated Edition" }.take(120),
                        format = StoreFormat.AUDIOBOOK,
                        category = obj["primaryGenreName"]?.toString().orEmpty().ifBlank { "Audiobook" },
                        description = desc,
                        coverUrl = coverUrl,
                        priceLabel = priceLabel,
                        releaseYear = yr,
                        appleUrl = appleUrl,
                        source = "itunes_audiobooks",
                    ),
                )
            }
        }
    }

    private fun formatRetailPrice(amountObj: Any?, currency: String): String {
        val num = (amountObj as? Number)?.toDouble() ?: amountObj?.toString()?.toDoubleOrNull() ?: return ""
        if (num <= 0.0) return ""
        val sym = when (currency.uppercase(Locale.ROOT)) {
            "INR" -> "₹"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            else -> if (currency.isNotBlank()) "$currency " else "$"
        }
        return String.format(Locale.US, "%s%.2f", sym, num)
    }

    // === WISHLIST & REFERRAL CLICK TRACKER ===

    fun wishlistIds(context: Context): Set<String> =
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            .getStringSet("wishlist_ids", emptySet()).orEmpty()

    fun toggleWishlist(context: Context, item: StoreTitle): Boolean {
        val p = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val current = p.getStringSet("wishlist_ids", emptySet()).orEmpty().toMutableSet()
        val added = if (item.id in current) {
            current.remove(item.id)
            false
        } else {
            current.add(item.id)
            true
        }
        val ed = p.edit().putStringSet("wishlist_ids", current)
        if (added) {
            // Store compact tab-delimited metadata so dynamic search results persist in Wishlist too
            val payload = listOf(
                item.title.replace('\t', ' '),
                item.author.replace('\t', ' '),
                item.format.id,
                item.category.replace('\t', ' '),
                item.coverUrl.replace('\t', ' '),
                item.priceLabel.replace('\t', ' '),
                item.isbn.replace('\t', ' '),
                item.playBooksUrl.replace('\t', ' '),
            ).joinToString("\t")
            ed.putString("wish_meta:${item.id}", payload)
        } else {
            ed.remove("wish_meta:${item.id}")
        }
        ed.apply()
        return added
    }

    fun loadWishlist(context: Context): List<StoreTitle> {
        val p = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val ids = p.getStringSet("wishlist_ids", emptySet()).orEmpty()
        return ids.mapNotNull { id ->
            curatedCatalog.firstOrNull { it.id == id } ?: run {
                val raw = p.getString("wish_meta:$id", null) ?: return@mapNotNull null
                val parts = raw.split('\t')
                if (parts.size < 3) return@mapNotNull null
                StoreTitle(
                    id = id,
                    title = parts[0],
                    author = parts.getOrElse(1) { "" },
                    format = StoreFormat.entries.firstOrNull { it.id == parts.getOrElse(2) { "" } } ?: StoreFormat.BOOK,
                    category = parts.getOrElse(3) { "Saved" },
                    description = "Saved in your Bookstore wishlist.",
                    coverUrl = parts.getOrElse(4) { "" },
                    priceLabel = parts.getOrElse(5) { "" },
                    isbn = parts.getOrElse(6) { "" },
                    playBooksUrl = parts.getOrElse(7) { "" },
                    source = "wishlist",
                )
            }
        }
    }

    fun recordReferralClick(context: Context, partnerId: String) {
        val p = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val total = p.getInt("ref_total", 0) + 1
        val partnerCount = p.getInt("ref_partner:$partnerId", 0) + 1
        p.edit()
            .putInt("ref_total", total)
            .putInt("ref_partner:$partnerId", partnerCount)
            .apply()
    }

    fun loadReferralStats(context: Context): StoreReferralStats {
        val p = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val partners = listOf("bookshop_ebooks", "librofm", "play_books", "kobo", "drivethru", "amazon_in", "amazon_us")
        val map = linkedMapOf<String, Int>()
        partners.forEach { id ->
            val count = p.getInt("ref_partner:$id", 0)
            if (count > 0) map[id] = count
        }
        return StoreReferralStats(
            totalClicks = p.getInt("ref_total", 0),
            clicksByPartner = map,
        )
    }

    private fun fetchJson(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 9_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode !in 200..299) "" else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
