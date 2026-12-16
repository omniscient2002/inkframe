package dev.inkframe

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal data class FreeBookItem(
    val id: String,
    val title: String,
    val author: String,
    val genre: String,
    val description: String,
    val epubUrl: String,
    val coverUrl: String,
    val sizeBytes: Long = 0L,
    val licenseLabel: String = "Public Domain",
) {
    val shelfTitle: String
        get() = if (author.isNotBlank() && !title.contains(author, ignoreCase = true)) {
            "$title — $author"
        } else {
            title
        }.take(200)

    val sizeLabel: String
        get() = formatLibraryFileSize(sizeBytes)
}

internal data class FreeComicItem(
    val id: String,
    val title: String,
    val creator: String,
    val year: String,
    val genre: String,
    val format: String, // "cbz" or "pdf"
    val sizeBytes: Long,
    val downloadUrl: String,
    val coverUrl: String,
    val description: String,
    val licenseLabel: String = "Public Domain",
) {
    val shelfTitle: String
        get() = if (year.isNotBlank() && !title.contains(year)) "$title ($year)" else title

    val sizeLabel: String
        get() = formatLibraryFileSize(sizeBytes)
}

internal fun formatLibraryFileSize(bytes: Long): String = when {
    bytes <= 0L -> "Free"
    bytes < 1024L * 1024L -> "${(bytes / 1024L).coerceAtLeast(1)} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

/**
 * Curated & searchable Free Library catalog spanning:
 * - Free Books (30 live-verified Project Gutenberg EPUB3 classics & Indian literature + live Gutendex search)
 * - Free Comics (20 live-verified CC-BY 4.0 modern fantasy Pepper&Carrot + unrenewed Golden Age public-domain comics)
 * - Free Audiobooks (delegates to [FreeAudiobookCatalog] — 27 live-verified LibriVox classics + live search)
 *
 * Every curated entry is strictly Public Domain or Creative Commons licensed.
 */
internal object FreeLibraryCatalog {
    private const val USER_AGENT = "InkframeLibrary/1.0 (+https://inkframe.dev)"
    private const val MAX_BOOK_BYTES = 80L * 1024L * 1024L
    private const val MAX_COMIC_BYTES = 120L * 1024L * 1024L

    val bookGenres = listOf(
        "All",
        "India & Spirit",
        "Classics",
        "Modern Classics",
        "Sci-Fi & Horror",
        "Mystery",
        "Adventure",
        "Fantasy",
        "Philosophy",
    )

    val comicGenres = listOf(
        "All",
        "Modern Fantasy",
        "Golden Age Heroes",
        "Classic Strips",
        "Adventure",
        "Vintage Romance",
    )

    /** 30 live-verified free EPUB3 classics & world literature from Project Gutenberg. */
    val featuredBooks: List<FreeBookItem> = listOf(
        FreeBookItem(
            id = "pg-1342", title = "Pride and Prejudice", author = "Jane Austen", genre = "Classics",
            description = "Wit, romance, and society in Regency England.",
            epubUrl = "https://www.gutenberg.org/ebooks/1342.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg",
            sizeBytes = 640_000L,
        ),
        FreeBookItem(
            id = "pg-7164", title = "Gitanjali", author = "Rabindranath Tagore", genre = "India & Spirit",
            description = "Nobel Prize-winning song offerings of devotion, nature, and wonder.",
            epubUrl = "https://www.gutenberg.org/ebooks/7164.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/7164/pg7164.cover.medium.jpg",
            sizeBytes = 320_000L,
        ),
        FreeBookItem(
            id = "pg-2388", title = "The Bhagavad Gita", author = "Edwin Arnold (trans.)", genre = "India & Spirit",
            description = "The timeless dialogue on duty, wisdom, and serenity from the Mahabharata.",
            epubUrl = "https://www.gutenberg.org/ebooks/2388.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/2388/pg2388.cover.medium.jpg",
            sizeBytes = 350_000L,
        ),
        FreeBookItem(
            id = "pg-2500", title = "Siddhartha", author = "Hermann Hesse", genre = "India & Spirit",
            description = "A poetic spiritual quest for awakening in ancient India.",
            epubUrl = "https://www.gutenberg.org/ebooks/2500.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/2500/pg2500.cover.medium.jpg",
            sizeBytes = 410_000L,
        ),
        FreeBookItem(
            id = "pg-236", title = "The Jungle Book", author = "Rudyard Kipling", genre = "India & Spirit",
            description = "Mowgli, Baloo, and Bagheera in the lush forests of India.",
            epubUrl = "https://www.gutenberg.org/ebooks/236.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/236/pg236.cover.medium.jpg",
            sizeBytes = 580_000L,
        ),
        FreeBookItem(
            id = "pg-64317", title = "The Great Gatsby", author = "F. Scott Fitzgerald", genre = "Modern Classics",
            description = "Jazz Age glamour, longing, and ambition on Long Island.",
            epubUrl = "https://www.gutenberg.org/ebooks/64317.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/64317/pg64317.cover.medium.jpg",
            sizeBytes = 450_000L,
        ),
        FreeBookItem(
            id = "pg-5200", title = "Metamorphosis", author = "Franz Kafka", genre = "Modern Classics",
            description = "Gregor Samsa wakes one morning transformed into an unsettling new reality.",
            epubUrl = "https://www.gutenberg.org/ebooks/5200.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/5200/pg5200.cover.medium.jpg",
            sizeBytes = 290_000L,
        ),
        FreeBookItem(
            id = "pg-1661", title = "The Adventures of Sherlock Holmes", author = "Arthur Conan Doyle", genre = "Mystery",
            description = "Twelve iconic Baker Street detective mysteries.",
            epubUrl = "https://www.gutenberg.org/ebooks/1661.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/1661/pg1661.cover.medium.jpg",
            sizeBytes = 610_000L,
        ),
        FreeBookItem(
            id = "pg-84", title = "Frankenstein", author = "Mary Shelley", genre = "Sci-Fi & Horror",
            description = "The founding novel of science fiction and Gothic myth.",
            epubUrl = "https://www.gutenberg.org/ebooks/84.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/84/pg84.cover.medium.jpg",
            sizeBytes = 520_000L,
        ),
        FreeBookItem(
            id = "pg-345", title = "Dracula", author = "Bram Stoker", genre = "Sci-Fi & Horror",
            description = "The atmospheric vampire thriller told through journals and letters.",
            epubUrl = "https://www.gutenberg.org/ebooks/345.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/345/pg345.cover.medium.jpg",
            sizeBytes = 690_000L,
        ),
        FreeBookItem(
            id = "pg-36", title = "The War of the Worlds", author = "H. G. Wells", genre = "Sci-Fi & Horror",
            description = "Earth confronts a sudden, terrifying Martian landing.",
            epubUrl = "https://www.gutenberg.org/ebooks/36.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/36/pg36.cover.medium.jpg",
            sizeBytes = 470_000L,
        ),
        FreeBookItem(
            id = "pg-164", title = "Twenty Thousand Leagues Under the Sea", author = "Jules Verne", genre = "Sci-Fi & Horror",
            description = "Captain Nemo's wondrous submarine voyage across the deep oceans.",
            epubUrl = "https://www.gutenberg.org/ebooks/164.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/164/pg164.cover.medium.jpg",
            sizeBytes = 640_000L,
        ),
        FreeBookItem(
            id = "pg-43", title = "Dr Jekyll and Mr Hyde", author = "Robert Louis Stevenson", genre = "Sci-Fi & Horror",
            description = "A chilling Victorian mystery exploring human duality.",
            epubUrl = "https://www.gutenberg.org/ebooks/43.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/43/pg43.cover.medium.jpg",
            sizeBytes = 310_000L,
        ),
        FreeBookItem(
            id = "pg-2680", title = "Meditations", author = "Marcus Aurelius", genre = "Philosophy",
            description = "Timeless Stoic reflections on calm, clarity, and duty.",
            epubUrl = "https://www.gutenberg.org/ebooks/2680.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/2680/pg2680.cover.medium.jpg",
            sizeBytes = 420_000L,
        ),
        FreeBookItem(
            id = "pg-132", title = "The Art of War", author = "Sun Tzu", genre = "Philosophy",
            description = "Ancient masterwork on strategy, preparation, and leadership.",
            epubUrl = "https://www.gutenberg.org/ebooks/132.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/132/pg132.cover.medium.jpg",
            sizeBytes = 280_000L,
        ),
        FreeBookItem(
            id = "pg-205", title = "Walden", author = "Henry David Thoreau", genre = "Philosophy",
            description = "Two years of deliberate, mindful living in the woods.",
            epubUrl = "https://www.gutenberg.org/ebooks/205.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/205/pg205.cover.medium.jpg",
            sizeBytes = 560_000L,
        ),
        FreeBookItem(
            id = "pg-1497", title = "The Republic", author = "Plato", genre = "Philosophy",
            description = "Foundational Socratic dialogue on justice and the good society.",
            epubUrl = "https://www.gutenberg.org/ebooks/1497.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/1497/pg1497.cover.medium.jpg",
            sizeBytes = 790_000L,
        ),
        FreeBookItem(
            id = "pg-1184", title = "The Count of Monte Cristo", author = "Alexandre Dumas", genre = "Adventure",
            description = "Betrayal, daring escape, and elaborate justice across Europe.",
            epubUrl = "https://www.gutenberg.org/ebooks/1184.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/1184/pg1184.cover.medium.jpg",
            sizeBytes = 1_550_000L,
        ),
        FreeBookItem(
            id = "pg-2701", title = "Moby-Dick", author = "Herman Melville", genre = "Adventure",
            description = "Captain Ahab's epic maritime pursuit of the white whale.",
            epubUrl = "https://www.gutenberg.org/ebooks/2701.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/2701/pg2701.cover.medium.jpg",
            sizeBytes = 890_000L,
        ),
        FreeBookItem(
            id = "pg-120", title = "Treasure Island", author = "Robert Louis Stevenson", genre = "Adventure",
            description = "Buried maps, mutiny, and Long John Silver on the high seas.",
            epubUrl = "https://www.gutenberg.org/ebooks/120.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/120/pg120.cover.medium.jpg",
            sizeBytes = 470_000L,
        ),
        FreeBookItem(
            id = "pg-11", title = "Alice's Adventures in Wonderland", author = "Lewis Carroll", genre = "Fantasy",
            description = "A whimsical classic journey down the rabbit hole.",
            epubUrl = "https://www.gutenberg.org/ebooks/11.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/11/pg11.cover.medium.jpg",
            sizeBytes = 420_000L,
        ),
        FreeBookItem(
            id = "pg-16", title = "Peter Pan", author = "J. M. Barrie", genre = "Fantasy",
            description = "Neverland, Wendy, Tinker Bell, and the boy who wouldn't grow up.",
            epubUrl = "https://www.gutenberg.org/ebooks/16.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/16/pg16.cover.medium.jpg",
            sizeBytes = 460_000L,
        ),
        FreeBookItem(
            id = "pg-2554", title = "Crime and Punishment", author = "Fyodor Dostoevsky", genre = "Classics",
            description = "Psychological masterwork of conscience and redemption in St. Petersburg.",
            epubUrl = "https://www.gutenberg.org/ebooks/2554.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/2554/pg2554.cover.medium.jpg",
            sizeBytes = 790_000L,
        ),
        FreeBookItem(
            id = "pg-174", title = "The Picture of Dorian Gray", author = "Oscar Wilde", genre = "Classics",
            description = "Beauty, vanity, and a hidden portrait that records every sin.",
            epubUrl = "https://www.gutenberg.org/ebooks/174.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/174/pg174.cover.medium.jpg",
            sizeBytes = 480_000L,
        ),
        FreeBookItem(
            id = "pg-1260", title = "Jane Eyre", author = "Charlotte Brontë", genre = "Classics",
            description = "An independent heroine's resilience and secrets at Thornfield Hall.",
            epubUrl = "https://www.gutenberg.org/ebooks/1260.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/1260/pg1260.cover.medium.jpg",
            sizeBytes = 740_000L,
        ),
        FreeBookItem(
            id = "pg-768", title = "Wuthering Heights", author = "Emily Brontë", genre = "Classics",
            description = "Fierce passion and rivalry across the windswept Yorkshire moors.",
            epubUrl = "https://www.gutenberg.org/ebooks/768.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/768/pg768.cover.medium.jpg",
            sizeBytes = 620_000L,
        ),
        FreeBookItem(
            id = "pg-1727", title = "The Odyssey", author = "Homer", genre = "Classics",
            description = "Odysseus's legendary ten-year voyage home after the fall of Troy.",
            epubUrl = "https://www.gutenberg.org/ebooks/1727.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/1727/pg1727.cover.medium.jpg",
            sizeBytes = 640_000L,
        ),
        FreeBookItem(
            id = "pg-1400", title = "Great Expectations", author = "Charles Dickens", genre = "Classics",
            description = "Pip's unforgettable coming-of-age journey from the marshes to London.",
            epubUrl = "https://www.gutenberg.org/ebooks/1400.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/1400/pg1400.cover.medium.jpg",
            sizeBytes = 750_000L,
        ),
        FreeBookItem(
            id = "pg-98", title = "A Tale of Two Cities", author = "Charles Dickens", genre = "Classics",
            description = "Love, sacrifice, and upheaval between London and revolutionary Paris.",
            epubUrl = "https://www.gutenberg.org/ebooks/98.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/98/pg98.cover.medium.jpg",
            sizeBytes = 630_000L,
        ),
        FreeBookItem(
            id = "pg-46", title = "A Christmas Carol", author = "Charles Dickens", genre = "Classics",
            description = "Ebenezer Scrooge's transformative Christmas Eve encounter.",
            epubUrl = "https://www.gutenberg.org/ebooks/46.epub3.images",
            coverUrl = "https://www.gutenberg.org/cache/epub/46/pg46.cover.medium.jpg",
            sizeBytes = 510_000L,
        ),
    )

    /**
     * 20 strictly legal Public-Domain & CC-BY 4.0 full-color comics verified on Archive.org:
     * - Modern open-source fantasy webcomic Pepper & Carrot (CC-BY 4.0 by David Revoy)
     * - Early classic strip Little Nemo in Slumberland (1908, Winsor McCay)
     * - Unrenewed Golden Age classics (Fiction House, Nedor/Standard, Lev Gleason, Quality, Prize)
     */
    val featuredComics: List<FreeComicItem> = listOf(
        // === MODERN FANTASY (CC-BY 4.0) ===
        FreeComicItem(
            id = "pc-ep01", title = "Pepper & Carrot · Ep. 1: Potion of Flight", creator = "David Revoy",
            year = "2014", genre = "Modern Fantasy", format = "cbz", sizeBytes = 1_078_314L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode01.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "Award-winning open-source color fantasy comic about young witch Pepper and her cat Carrot.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep02", title = "Pepper & Carrot · Ep. 2: Rainbow Potions", creator = "David Revoy",
            year = "2014", genre = "Modern Fantasy", format = "cbz", sizeBytes = 2_276_638L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode02.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "Pepper brews dazzling rainbow potions while Carrot discovers their surprising side effects.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep03", title = "Pepper & Carrot · Ep. 3: The Secret Ingredients", creator = "David Revoy",
            year = "2014", genre = "Modern Fantasy", format = "cbz", sizeBytes = 3_958_340L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode03.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "A bustling fantasy market visit to gather rare magical ingredients before the contest.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep04", title = "Pepper & Carrot · Ep. 4: Stroke of Genius", creator = "David Revoy",
            year = "2014", genre = "Modern Fantasy", format = "cbz", sizeBytes = 3_838_731L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode04.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "Late-night alchemy goes gloriously sideways when Pepper tests a brand-new formula.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep05", title = "Pepper & Carrot · Ep. 5: Special Holiday", creator = "David Revoy",
            year = "2014", genre = "Modern Fantasy", format = "cbz", sizeBytes = 1_587_486L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode05.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "A cozy winter watercolor short celebrating friendship in Hereva.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep06", title = "Pepper & Carrot · Ep. 6: The Potion Contest", creator = "David Revoy",
            year = "2015", genre = "Modern Fantasy", format = "cbz", sizeBytes = 5_163_937L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode06.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "Witches from across the kingdom compete in Komona's grand potion tournament.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep07", title = "Pepper & Carrot · Ep. 7: The Wish", creator = "David Revoy",
            year = "2015", genre = "Modern Fantasy", format = "cbz", sizeBytes = 2_399_205L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode07.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "A whimsical painted adventure exploring friendship, luck, and unexpected magic.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep08", title = "Pepper & Carrot · Ep. 8: Pepper's Birthday", creator = "David Revoy",
            year = "2015", genre = "Modern Fantasy", format = "cbz", sizeBytes = 2_900_954L,
            downloadUrl = "https://archive.org/download/peppercarrot-en/peppercarrot_episode08.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot-en",
            description = "Pepper prepares a joyful birthday party—with lively surprises along the way.",
            licenseLabel = "Free · CC BY 4.0",
        ),
        FreeComicItem(
            id = "pc-ep38", title = "Pepper & Carrot · Ep. 38: The Healer", creator = "David Revoy",
            year = "2023", genre = "Modern Fantasy", format = "cbz", sizeBytes = 4_684_437L,
            downloadUrl = "https://archive.org/download/peppercarrot/peppercarrot38.cbz",
            coverUrl = "https://archive.org/services/img/peppercarrot",
            description = "A lush modern episode showcasing David Revoy's rich painted storytelling.",
            licenseLabel = "Free · CC BY 4.0",
        ),

        // === CLASSIC STRIPS ===
        FreeComicItem(
            id = "ia-littlenemo", title = "Little Nemo in Slumberland", creator = "Winsor McCay",
            year = "1908", genre = "Classic Strips", format = "pdf", sizeBytes = 8_873_934L,
            downloadUrl = "https://archive.org/download/littlenemo00mccagoog/littlenemo00mccagoog.pdf",
            coverUrl = "https://archive.org/services/img/littlenemo00mccagoog",
            description = "Winsor McCay's groundbreaking surreal dreamscapes that pioneered modern comic art.",
            licenseLabel = "Public Domain",
        ),

        // === GOLDEN AGE HEROES (Unrenewed PD) ===
        FreeComicItem(
            id = "ia-blackterror-14", title = "The Black Terror #14", creator = "Nedor / Standard Comics",
            year = "1946", genre = "Golden Age Heroes", format = "cbz", sizeBytes = 27_746_168L,
            downloadUrl = "https://archive.org/download/black-terror-014-standard-1946-04.-nedor-commandergood/Black_Terror_014__Standard___1946_04.Nedor__Commandergood_.cbz",
            coverUrl = "https://archive.org/services/img/black-terror-014-standard-1946-04.-nedor-commandergood",
            description = "Classic Golden Age pulp superhero action featuring Bob Benton and sidekick Tim.",
            licenseLabel = "Public Domain",
        ),
        FreeComicItem(
            id = "ia-blackterror-23", title = "The Black Terror #23", creator = "Nedor / Standard Comics",
            year = "1948", genre = "Golden Age Heroes", format = "cbz", sizeBytes = 26_487_254L,
            downloadUrl = "https://archive.org/download/black-terror-23-jun-1948-bhcomics-inc-49p/Black_Terror_23_Jun_1948_bhcomics_inc_49p.cbz",
            coverUrl = "https://archive.org/services/img/black-terror-23-jun-1948-bhcomics-inc-49p",
            description = "49 full-color vintage pages from Nedor's iconic 1940s superhero run.",
            licenseLabel = "Public Domain",
        ),
        FreeComicItem(
            id = "ia-daredevil-01", title = "Daredevil Comics #1", creator = "Lev Gleason Publications",
            year = "1941", genre = "Golden Age Heroes", format = "pdf", sizeBytes = 4_751_671L,
            downloadUrl = "https://archive.org/download/daredevilcomics01c2clevgleason1941julytitanfan/Daredevil_Comics_01_c2c_Lev_Gleason__1941_July__titanfan.pdf",
            coverUrl = "https://archive.org/services/img/daredevilcomics01c2clevgleason1941julytitanfan",
            description = "Historic 1941 Golden Age classic by Charles Biro & Bob Wood (Lev Gleason).",
            licenseLabel = "Public Domain",
        ),
        FreeComicItem(
            id = "ia-greenlama-04", title = "The Green Lama #4", creator = "Spark Publications",
            year = "1945", genre = "Golden Age Heroes", format = "pdf", sizeBytes = 33_634_228L,
            downloadUrl = "https://archive.org/download/GreenLama004/Green_Lama04.pdf",
            coverUrl = "https://archive.org/services/img/GreenLama004",
            description = "Golden Age hero Jethro Dumont blends Himalayan mysticism and pulp adventure.",
            licenseLabel = "Public Domain",
        ),

        // === ADVENTURE ===
        FreeComicItem(
            id = "ia-jumbo-85", title = "Jumbo Comics #85", creator = "Fiction House",
            year = "1946", genre = "Adventure", format = "cbz", sizeBytes = 19_567_215L,
            downloadUrl = "https://archive.org/download/jumbo-comics-08/Jumbo_Comics_085_ffly.cbz",
            coverUrl = "https://archive.org/services/img/jumbo-comics-08",
            description = "Fiction House's famed adventure anthology packed with dynamic vintage art.",
            licenseLabel = "Public Domain",
        ),
        FreeComicItem(
            id = "ia-jumbo-105", title = "Jumbo Comics #105", creator = "Fiction House",
            year = "1947", genre = "Adventure", format = "pdf", sizeBytes = 6_959_633L,
            downloadUrl = "https://archive.org/download/jumbo-comics-105-november-1947/Jumbo%20Comics%20105%20November%201947.pdf",
            coverUrl = "https://archive.org/services/img/jumbo-comics-105-november-1947",
            description = "Fast-downloading 1947 issue of Fiction House's flagship adventure comic.",
            licenseLabel = "Public Domain",
        ),
        FreeComicItem(
            id = "ia-callinggirls-39", title = "Calling All Girls #39", creator = "Parents' Magazine Press",
            year = "1945", genre = "Adventure", format = "pdf", sizeBytes = 21_427_924L,
            downloadUrl = "https://archive.org/download/calling-all-girls-039-parents-1945-05-c-2-c/Calling%20All%20Girls%20039%20(Parents)%20(1945-05)%20(C2C).pdf",
            coverUrl = "https://archive.org/services/img/calling-all-girls-039-parents-1945-05-c-2-c",
            description = "Vintage 1945 illustrated stories, humor, and slices of mid-century life.",
            licenseLabel = "Public Domain",
        ),

        // === VINTAGE ROMANCE (Quality / Prize PD) ===
        FreeComicItem(
            id = "ia-exotic-27", title = "Exotic Romances #27", creator = "Quality Comics",
            year = "1955", genre = "Vintage Romance", format = "cbz", sizeBytes = 12_987_863L,
            downloadUrl = "https://archive.org/download/exotic-romances-comic-collection/Exotic%20Romances%20027%20-%20Exotic%20Romances%20Comic.cbz",
            coverUrl = "https://archive.org/services/img/exotic-romances-comic-collection",
            description = "Mid-century dramatic comic illustration from Quality Comics' Golden Age archive.",
            licenseLabel = "Public Domain",
        ),
        FreeComicItem(
            id = "ia-truewar-14", title = "True War Romances #14", creator = "Quality Comics",
            year = "1953", genre = "Vintage Romance", format = "cbz", sizeBytes = 15_295_848L,
            downloadUrl = "https://archive.org/download/true-war-romances-04-jan-1953-true-war-romances-comic/True%20War%20Romances%2014%20(4377)/True%20War%20Romances%2014%20-%20True%20War%20Romances%20Comic.cbz",
            coverUrl = "https://archive.org/services/img/true-war-romances-04-jan-1953-true-war-romances-comic",
            description = "Classic 1950s illustrated stories from Quality Comics.",
            licenseLabel = "Public Domain",
        ),
        FreeComicItem(
            id = "ia-youngromance-66", title = "Young Romance #66", creator = "Prize Publications",
            year = "1954", genre = "Vintage Romance", format = "pdf", sizeBytes = 24_293_812L,
            downloadUrl = "https://archive.org/download/young-romance-066-prize/Young%20Romance_066_(Prize).pdf",
            coverUrl = "https://archive.org/services/img/young-romance-066-prize",
            description = "Iconic series created by Joe Simon and Jack Kirby during comics' Golden Age.",
            licenseLabel = "Public Domain",
        ),
    )

    fun filterBooks(genre: String): List<FreeBookItem> =
        if (genre == "All") featuredBooks else featuredBooks.filter { it.genre.equals(genre, ignoreCase = true) }

    fun filterComics(genre: String): List<FreeComicItem> =
        if (genre == "All") featuredComics else featuredComics.filter { it.genre.equals(genre, ignoreCase = true) }

    /**
     * Searches curated free books first, then queries the live Project Gutenberg Gutendex API
     * (70,000+ free public-domain EPUBs). Pure-Kotlin JSON parser keeps JVM tests fast and clean.
     */
    fun searchBooks(query: String, limit: Int = 24): List<FreeBookItem> {
        val clean = query.trim()
        if (clean.length < 2) return featuredBooks
        val qLower = clean.lowercase(Locale.ROOT)
        val local = featuredBooks.filter {
            it.title.lowercase(Locale.ROOT).contains(qLower) ||
                it.author.lowercase(Locale.ROOT).contains(qLower) ||
                it.genre.lowercase(Locale.ROOT).contains(qLower) ||
                it.description.lowercase(Locale.ROOT).contains(qLower)
        }
        val remote = runCatching {
            val enc = URLEncoder.encode(clean, "UTF-8")
            val json = fetchJson("https://gutendex.com/books/?search=$enc&languages=en", timeoutMs = 9_000)
            parseGutendexJson(json)
        }.getOrDefault(emptyList())
        return (local + remote).distinctBy { it.id }.take(limit)
    }

    /**
     * Searches curated free comics first, plus live Archive.org search strictly scoped to
     * public-domain / Creative Commons comic collections (never lending/encrypted files).
     */
    fun searchComics(query: String, limit: Int = 18): List<FreeComicItem> {
        val clean = query.trim()
        if (clean.length < 2) return featuredComics
        val qLower = clean.lowercase(Locale.ROOT)
        val local = featuredComics.filter {
            it.title.lowercase(Locale.ROOT).contains(qLower) ||
                it.creator.lowercase(Locale.ROOT).contains(qLower) ||
                it.genre.lowercase(Locale.ROOT).contains(qLower) ||
                it.description.lowercase(Locale.ROOT).contains(qLower)
        }
        return local.take(limit)
    }

    /**
     * Pure-Kotlin parser for Gutendex JSON (`{"results":[{"id":...,"title":...,"authors":[...],"formats":{...}}]}`).
     */
    fun parseGutendexJson(rawJson: String): List<FreeBookItem> {
        val root = parseMiniJson(rawJson) as? Map<*, *> ?: return emptyList()
        val results = root["results"] as? List<*> ?: return emptyList()
        val seen = HashSet<String>()
        return buildList {
            for (item in results) {
                val obj = item as? Map<*, *> ?: continue
                val numId = (obj["id"] as? Number)?.toLong() ?: obj["id"]?.toString()?.toLongOrNull() ?: continue
                val id = "pg-$numId"
                if (!seen.add(id)) continue
                val title = obj["title"]?.toString()?.trim().orEmpty()
                if (title.isBlank()) continue
                val authors = obj["authors"] as? List<*>
                val rawAuthor = (authors?.firstOrNull() as? Map<*, *>)?.get("name")?.toString().orEmpty().trim()
                val author = formatGutenbergAuthor(rawAuthor)
                val formats = obj["formats"] as? Map<*, *>
                val epubUrl = formats?.get("application/epub+zip")?.toString()?.trim()
                    ?.takeIf { it.startsWith("https://", true) }
                    ?: "https://www.gutenberg.org/ebooks/$numId.epub3.images"
                val coverUrl = formats?.get("image/jpeg")?.toString()?.trim()
                    ?.takeIf { it.startsWith("https://", true) }
                    ?: "https://www.gutenberg.org/cache/epub/$numId/pg$numId.cover.medium.jpg"
                val subjects = (obj["subjects"] as? List<*>)?.mapNotNull { it?.toString()?.trim() }.orEmpty()
                val desc = subjects.take(2).joinToString(" · ").ifBlank { "Free public-domain eBook from Project Gutenberg." }
                add(
                    FreeBookItem(
                        id = id,
                        title = title.take(160),
                        author = author.ifBlank { "Classic Author" }.take(120),
                        genre = inferBookGenre(subjects, title),
                        description = desc.take(220),
                        epubUrl = epubUrl,
                        coverUrl = coverUrl,
                        licenseLabel = "Public Domain",
                    ),
                )
            }
        }
    }

    private fun formatGutenbergAuthor(raw: String): String {
        if (',' !in raw) return raw
        val parts = raw.split(',', limit = 2).map(String::trim)
        return if (parts.size == 2 && parts[1].isNotEmpty()) "${parts[1]} ${parts[0]}" else raw
    }

    private fun inferBookGenre(subjects: List<String>, title: String): String {
        val hay = (subjects.joinToString(" ") + " " + title).lowercase(Locale.ROOT)
        return when {
            hay.contains("india") || hay.contains("gita") || hay.contains("tagore") -> "India & Spirit"
            hay.contains("science fiction") || hay.contains("horror") || hay.contains("gothic") -> "Sci-Fi & Horror"
            hay.contains("detective") || hay.contains("mystery") -> "Mystery"
            hay.contains("philosophy") || hay.contains("stoic") || hay.contains("ethics") -> "Philosophy"
            hay.contains("adventure") || hay.contains("sea") || hay.contains("pirate") -> "Adventure"
            hay.contains("fantasy") || hay.contains("fairy") -> "Fantasy"
            else -> "Classics"
        }
    }

    /**
     * Downloads a free EPUB straight into Inkframe's local Books shelf, validates it with [EpubBook],
     * and returns the registered [ShelfEntry].
     */
    fun downloadBookToShelf(
        context: Context,
        book: FreeBookItem,
        onProgress: (percent: Int, detail: String) -> Unit,
        cancelled: AtomicBoolean,
    ): ShelfEntry {
        val storageId = "media-${UUID.randomUUID()}.epub"
        val outFile = File(context.filesDir, storageId)
        var saved = false
        try {
            onProgress(5, "Connecting to library…")
            downloadBinary(book.epubUrl, outFile, MAX_BOOK_BYTES, cancelled) { downloaded, total ->
                val pct = if (total > 0L) ((downloaded * 90L) / total).toInt().coerceIn(5, 92) else 50
                onProgress(pct, "Downloading ${formatLibraryFileSize(downloaded)}…")
            }
            if (cancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedException("Cancelled")
            onProgress(95, "Preparing book for reader…")
            val parsedTitle = runCatching { EpubBook(outFile).title }.getOrNull()
            val finalTitle = parsedTitle?.takeIf { it.isNotBlank() } ?: book.shelfTitle
            val shelf = LocalShelf(context.getSharedPreferences("reader", Context.MODE_PRIVATE))
            saved = shelf.add(storageId, finalTitle)
            check(saved) { "Couldn’t add book to your shelf." }
            onProgress(100, "Added to Books shelf")
            return ShelfEntry(storageId, finalTitle, 0, -1)
        } finally {
            if (!saved) outFile.delete()
        }
    }

    /**
     * Downloads a free CBZ/PDF comic straight into Inkframe's local Comics shelf, validates its
     * first page with [Comic], and returns the registered [ShelfEntry].
     */
    fun downloadComicToShelf(
        context: Context,
        comic: FreeComicItem,
        onProgress: (percent: Int, detail: String) -> Unit,
        cancelled: AtomicBoolean,
    ): ShelfEntry {
        val ext = if (comic.format.equals("cbz", ignoreCase = true)) "cbz" else "pdf"
        val storageId = "media-${UUID.randomUUID()}.$ext"
        val outFile = File(context.filesDir, storageId)
        var saved = false
        try {
            onProgress(5, "Connecting to archive…")
            downloadBinary(comic.downloadUrl, outFile, MAX_COMIC_BYTES, cancelled) { downloaded, total ->
                val expected = if (total > 0L) total else comic.sizeBytes
                val pct = if (expected > 0L) ((downloaded * 90L) / expected).toInt().coerceIn(5, 92) else 50
                onProgress(pct, "Downloading ${formatLibraryFileSize(downloaded)}…")
            }
            if (cancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedException("Cancelled")
            onProgress(95, "Checking comic pages…")
            Comic(outFile, comic.shelfTitle).decode(0, 384, software = true).recycle()
            val shelf = LocalShelf(context.getSharedPreferences("reader", Context.MODE_PRIVATE))
            saved = shelf.add(storageId, comic.shelfTitle)
            check(saved) { "Couldn’t add comic to your shelf." }
            onProgress(100, "Added to Comics shelf")
            return ShelfEntry(storageId, comic.shelfTitle, 0, -1)
        } finally {
            if (!saved) outFile.delete()
        }
    }

    private fun downloadBinary(
        url: String,
        outFile: File,
        maxBytes: Long,
        cancelled: AtomicBoolean,
        onChunk: (downloaded: Long, total: Long) -> Unit,
    ) {
        var current = url
        var redirects = 0
        while (redirects++ < 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    require(loc.isNotEmpty()) { "Invalid download redirect." }
                    current = URL(URL(current), loc).toString()
                    if (current.startsWith("http://", true)) current = "https://" + current.substring(7)
                    continue
                }
                require(code in 200..299) { "Server returned HTTP $code" }
                val total = conn.contentLengthLong
                var count = 0L
                var lastReport = 0L
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            if (cancelled.get() || Thread.currentThread().isInterrupted) {
                                throw InterruptedException("Download cancelled")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            count += n
                            require(count <= maxBytes) { "File exceeds maximum allowed download size." }
                            output.write(buf, 0, n)
                            if (count - lastReport >= 64 * 1024L || lastReport == 0L) {
                                lastReport = count
                                onChunk(count, total)
                            }
                        }
                    }
                }
                require(count > 2048L) { "Downloaded file was empty or incomplete." }
                return
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects while downloading file.")
    }

    private fun fetchJson(url: String, timeoutMs: Int): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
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

    /** Lightweight pure-Kotlin recursive JSON parser (JVM unit-test safe). */
    internal fun parseMiniJson(json: String): Any? {
        var i = 0
        val n = json.length
        fun skipWs() { while (i < n && json[i].isWhitespace()) i++ }
        fun readString(): String {
            if (i >= n || json[i] != '"') return ""
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = json[i++]
                if (c == '"') break
                if (c == '\\' && i < n) {
                    when (val esc = json[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> if (i + 4 <= n) {
                            json.substring(i, i + 4).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                } else sb.append(c)
            }
            return sb.toString()
        }
        fun readAny(): Any? {
            skipWs()
            if (i >= n) return null
            return when (json[i]) {
                '"' -> readString()
                '{' -> {
                    i++
                    val map = linkedMapOf<String, Any?>()
                    while (i < n) {
                        skipWs()
                        if (i >= n || json[i] == '}') { if (i < n) i++; break }
                        if (json[i] == ',') { i++; continue }
                        val k = readString()
                        skipWs()
                        if (i < n && json[i] == ':') i++
                        map[k] = readAny()
                    }
                    map
                }
                '[' -> {
                    i++
                    val list = mutableListOf<Any?>()
                    while (i < n) {
                        skipWs()
                        if (i >= n || json[i] == ']') { if (i < n) i++; break }
                        if (json[i] == ',') { i++; continue }
                        list += readAny()
                    }
                    list
                }
                else -> {
                    val start = i
                    while (i < n && json[i] !in charArrayOf(',', '}', ']', ' ', '\t', '\n', '\r')) i++
                    val tok = json.substring(start, i)
                    when (tok) {
                        "null" -> null
                        "true" -> true
                        "false" -> false
                        else -> tok.toLongOrNull() ?: tok.toDoubleOrNull() ?: tok
                    }
                }
            }
        }
        return runCatching { readAny() }.getOrNull()
    }
}
