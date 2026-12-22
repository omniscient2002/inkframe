package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class FreeLibraryAndBookstoreTest {

    @Test
    fun podcastFeedOver6MbParsesNewestEpisodesCleanlyWithoutSizeError() {
        // Synthesize a ~9 MB RSS feed containing 200 long episodes (> old 6 MB failure limit)
        val filler = "A".repeat(45_000)
        val sb = StringBuilder(9_200_000)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"><channel>""")
        sb.append("<title>Giant Daily Show</title><description>Long running podcast</description>")
        for (i in 1..200) {
            sb.append("<item>")
            sb.append("<title>Episode $i</title>")
            sb.append("<guid>ep-$i</guid>")
            sb.append("<description>$filler</description>")
            sb.append("""<enclosure url="https://cdn.example.org/ep-$i.mp3" type="audio/mpeg" length="1234567" />""")
            sb.append("</item>")
        }
        sb.append("</channel></rss>")
        val giantBytes = sb.toString().toByteArray(StandardCharsets.UTF_8)
        assertTrue("Synthetic test feed should exceed old 6 MB limit", giantBytes.size > 6 * 1024 * 1024)

        val trimmedXml = PodcastEngine.readFeedStreamPrefix(ByteArrayInputStream(giantBytes))
        assertTrue("Trimmed XML should close </channel></rss>", trimmedXml.trimEnd().endsWith("</rss>"))

        val parsed = PodcastEngine.parseFeedXml(trimmedXml, "https://example.org/giant.rss")
        assertEquals("Giant Daily Show", parsed.title)
        assertTrue("Should capture >= 15 newest episodes even from >9 MB feed", parsed.episodes.size >= 15)
        assertEquals("Episode 1", parsed.episodes.first().title)
    }

    @Test
    fun freeLibraryBooksAndComicsAreCleanVerifiedAndUnique() {
        val books = FreeLibraryCatalog.featuredBooks
        assertTrue("Expected at least 28 curated free books", books.size >= 28)
        assertEquals("Book IDs must be unique", books.size, books.map { it.id }.toSet().size)
        books.forEach { b ->
            assertTrue("Book epubUrl must be HTTPS: ${b.id}", b.epubUrl.startsWith("https://"))
            assertTrue("Book coverUrl must be HTTPS: ${b.id}", b.coverUrl.startsWith("https://"))
            assertTrue("Book title must not be blank", b.title.isNotBlank())
        }
        assertTrue("Should include Indian literature in India & Spirit", FreeLibraryCatalog.filterBooks("India & Spirit").size >= 4)

        val comics = FreeLibraryCatalog.featuredComics
        assertTrue("Expected at least 18 curated free comics", comics.size >= 18)
        assertEquals("Comic IDs must be unique", comics.size, comics.map { it.id }.toSet().size)
        comics.forEach { c ->
            assertTrue("Comic downloadUrl must be HTTPS: ${c.id}", c.downloadUrl.startsWith("https://"))
            assertTrue("Comic coverUrl must be HTTPS: ${c.id}", c.coverUrl.startsWith("https://"))
            assertFalse("Comic must never link to encrypted lending PDF: ${c.downloadUrl}", c.downloadUrl.contains("_encrypted.pdf", true))
            assertTrue("Format must be cbz or pdf: ${c.id}", c.format == "cbz" || c.format == "pdf")
        }
    }

    @Test
    fun gutendexJsonParserHandlesLiveFormatCleanly() {
        val sample = """
            {
              "count": 1,
              "results": [
                {
                  "id": 84,
                  "title": "Frankenstein; Or, The Modern Prometheus",
                  "authors": [{"name": "Shelley, Mary Wollstonecraft"}],
                  "subjects": ["Science fiction", "Gothic fiction"],
                  "formats": {
                    "application/epub+zip": "https://www.gutenberg.org/ebooks/84.epub3.images",
                    "image/jpeg": "https://www.gutenberg.org/cache/epub/84/pg84.cover.medium.jpg"
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = FreeLibraryCatalog.parseGutendexJson(sample)
        assertEquals(1, parsed.size)
        assertEquals("pg-84", parsed[0].id)
        assertEquals("Mary Wollstonecraft Shelley", parsed[0].author)
        assertEquals("Sci-Fi & Horror", parsed[0].genre)
        assertTrue(parsed[0].epubUrl.endsWith("84.epub3.images"))
    }

    @Test
    fun bookstoreCatalogCoversAllFormatsAndInjectsAffiliateCommissionTags() {
        val all = BookstoreCatalog.curatedCatalog
        assertTrue("Expected >= 32 curated bookstore bestsellers", all.size >= 32)
        assertTrue(all.count { it.format == StoreFormat.BOOK } >= 15)
        assertTrue(all.count { it.format == StoreFormat.COMIC } >= 8)
        assertTrue(all.count { it.format == StoreFormat.AUDIOBOOK } >= 8)

        val atomic = all.first { it.id == "bk-atomic-habits" }
        val cfg = AffiliatePartnerConfig(
            amazonUsTag = "inkframe-20",
            amazonInTag = "inkframe-21",
            libroFmAffiliateId = "inkframeaudio",
            playBooksPartnerToken = "partner123",
            koboAffiliateCode = "kobo77",
            driveThruAffiliateId = "dtc999",
            region = "IN",
        )
        val bookOffers = BookstoreCatalog.buildPurchaseOffers(atomic, cfg)
        assertTrue("Digital-only store must never include physical print bookshop.org links", bookOffers.none { it.partnerId == "bookshop" })
        val play = bookOffers.first { it.partnerId == "play_books" }
        assertTrue(play.url.contains("pcampaignid=partner123"))

        val kobo = bookOffers.first { it.partnerId == "kobo" }
        assertTrue(kobo.url.contains("kobo77"))

        val amazonDigital = bookOffers.first { it.partnerId == "amazon_in" }
        assertTrue(amazonDigital.url.contains("amazon.in"))
        assertTrue(amazonDigital.url.contains("i=digital-text"))
        assertTrue(amazonDigital.url.contains("tag=inkframe-21"))

        val comicItem = all.first { it.format == StoreFormat.COMIC }
        val comicOffers = BookstoreCatalog.buildPurchaseOffers(comicItem, cfg)
        val dtc = comicOffers.first { it.partnerId == "drivethru" }
        assertTrue(dtc.url.contains("affiliate_id=dtc999"))
        assertTrue(dtc.drmFreeImportHint)

        val audioItem = all.first { it.format == StoreFormat.AUDIOBOOK }
        val audioOffers = BookstoreCatalog.buildPurchaseOffers(audioItem, cfg.copy(region = "US"))
        val libro = audioOffers.first { it.partnerId == "librofm" }
        assertTrue(libro.url.contains("affiliate=inkframeaudio"))
        assertTrue(libro.drmFreeImportHint)

        val remoteMerged = BookstoreCatalog.parseRemotePartnerConfig(
            """{"bookshopAffiliateId":"remote-bs","libroFmAffiliateId":"remote-libro","playBooksPartnerToken":"remote-play","driveThruAffiliateId":"remote-dtc"}""",
            AffiliatePartnerConfig(),
        )
        assertEquals("remote-bs", remoteMerged.bookshopAffiliateId)
        assertEquals("remote-libro", remoteMerged.libroFmAffiliateId)
        assertEquals("remote-play", remoteMerged.playBooksPartnerToken)
        assertEquals("remote-dtc", remoteMerged.driveThruAffiliateId)
    }

    @Test
    fun bookstoreLiveApiParsersWorkOnJvm() {
        val gbJson = """
            {
              "items": [
                {
                  "id": "vol123",
                  "volumeInfo": {
                    "title": "Dune Messiah",
                    "authors": ["Frank Herbert"],
                    "categories": ["Fiction"],
                    "publishedDate": "2019-06-04",
                    "averageRating": 4.5,
                    "industryIdentifiers": [{"type": "ISBN_13", "identifier": "9780593098233"}],
                    "imageLinks": {"thumbnail": "http://books.google.com/cover.jpg"}
                  },
                  "saleInfo": {
                    "retailPrice": {"amount": 9.99, "currencyCode": "USD"},
                    "buyLink": "https://play.google.com/store/books/details?id=vol123"
                  }
                }
              ]
            }
        """.trimIndent()
        val gb = BookstoreCatalog.parseGoogleBooksJson(gbJson, StoreFormat.BOOK)
        assertEquals(1, gb.size)
        assertEquals("Dune Messiah", gb[0].title)
        assertEquals("$9.99", gb[0].priceLabel)
        assertEquals("9780593098233", gb[0].isbn)
        assertTrue(gb[0].coverUrl.startsWith("https://"))

        val itunesJson = """
            {
              "results": [
                {
                  "collectionId": 555,
                  "collectionName": "Project Hail Mary",
                  "artistName": "Andy Weir",
                  "collectionPrice": 19.95,
                  "currency": "USD",
                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/x/100x100bb.jpg",
                  "primaryGenreName": "Sci-Fi",
                  "releaseDate": "2021-05-04T07:00:00Z"
                }
              ]
            }
        """.trimIndent()
        val ab = BookstoreCatalog.parseItunesAudiobooksJson(itunesJson)
        assertEquals(1, ab.size)
        assertEquals(StoreFormat.AUDIOBOOK, ab[0].format)
        assertEquals("$19.95", ab[0].priceLabel)
        assertTrue(ab[0].coverUrl.contains("300x300bb.jpg"))
    }

    @Test
    fun expandedPodcastsRadioFeedsAndAudiobooksCatalogsMeetScaleTargets() {
        assertTrue("Podcasts >= 95", PodcastIndexClient.curatedCatalog.size >= 95)
        assertTrue(
            "Every curated podcast has HTTPS artwork",
            PodcastIndexClient.curatedCatalog.all { it.imageUrl.startsWith("https://") },
        )

        assertTrue("Radio stations >= 80", RadioEngine.curatedStations.size >= 80)
        assertTrue(
            "India radio stations >= 22",
            RadioEngine.curatedStations.count { it.genre == "India" } >= 22,
        )
        assertTrue(
            "All radio stations must be progressive (no .m3u8 HLS)",
            RadioEngine.curatedStations.none { it.streamUrl.contains(".m3u8", ignoreCase = true) },
        )

        assertTrue("Verified RSS feeds >= 65", DailyReadingEngine.allKnownPresets.size >= 65)
        assertEquals(
            "Feed URLs must be unique",
            DailyReadingEngine.allKnownPresets.size,
            DailyReadingEngine.allKnownPresets.map { DailyReadingEngine.canonicalUrl(it.feedUrl) }.toSet().size,
        )

        assertTrue("Curated free audiobooks >= 25", FreeAudiobookCatalog.featured.size >= 25)
        assertTrue(
            "Should include Indian classics on free audiobooks shelf",
            FreeAudiobookCatalog.filterFeatured("India & Spirit").size >= 4,
        )
    }
}
