package dev.inkframe

import android.content.Context
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

internal data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val genre: String = "Radio",
    val country: String = "",
    val bitrateKbps: Int = 128,
    val curated: Boolean = false,
    val imageUrl: String = "",
    val tagline: String = "",
)

/**
 * Pure-Kotlin live internet radio engine: curated ad-free global stations,
 * open Radio Browser API directory search, and M3U / PLS stream playlist parser & exporter.
 */
internal object RadioEngine {
    private const val MAX_API_BYTES = 2 * 1024 * 1024

    /**
     * 81 live-verified free public, community, and listener-supported progressive MP3/AAC streams
     * spanning India (24 stations), Focus & Ambient, Indie & Rock, Jazz & Soul, Classical, Electronic, and World News.
     */
    val curatedStations = listOf(
        // === INDIA (24 Live-Verified Stations) ===
        RadioStation(
            "in-malayali", "Radio Digital Malayali", "https://radio.digitalmalayali.in/listen/stream/radio.mp3",
            "India", "India", 128, true,
            "https://radio.digitalmalayali.in/static/uploads/album_art.1688135987.jpg",
            "Indian indie, lo-fi & Malayalam/Tamil/Hindi chill",
        ),
        RadioStation(
            "in-hindigold", "Hindi Gold Radio", "https://azuracast.vibesounds.in:8010/radio.mp3",
            "India", "India", 128, true,
            "https://onlineradiohub.com/wp-content/uploads/2023/07/hindi-gold-radio.jpg",
            "Golden era Hindi melodies & evergreen vocals",
        ),
        RadioStation(
            "in-gaane", "Bollywood Gaane Purane", "https://stream.zeno.fm/6n6ewddtad0uv",
            "India", "India", 128, true,
            "https://mytuner.global.ssl.fastly.net/media/tvos_radios/ppqbgfej6skx.jpeg",
            "Timeless retro Hindi film classics non-stop",
        ),
        RadioStation(
            "in-retro", "Radio Retro Bollywood", "https://stream.zeno.fm/v2zfmxef798uv",
            "India", "India", 128, true,
            "https://onlineradiohub.com/wp-content/uploads/2023/06/radio-retro-bollywood.jpg",
            "70s, 80s & 90s nostalgic Bollywood favorites",
        ),
        RadioStation(
            "in-retro90s", "Retro Bollywood 90s", "https://stream-143.zeno.fm/fdgs82xkzhhvv",
            "India", "India", 128, true,
            "",
            "Nonstop 1990s Bollywood hits & romantic tracks",
        ),
        RadioStation(
            "in-2010s", "Bollywood 2010s Hits", "https://drive.uber.radio/uber/bollywood2010s/icecast.audio",
            "India", "India", 128, true,
            "",
            "Modern 2010s Bollywood chartbusters & soundtracks",
        ),
        RadioStation(
            "in-love", "Bollywood Love Radio", "https://drive.uber.radio/uber/bollywoodlove/icecast.audio",
            "India", "India", 128, true,
            "",
            "Romantic Hindi ballads & soulful Bollywood songs",
        ),
        RadioStation(
            "in-dilse", "Bollywood Dil Se", "https://stream.zeno.fm/143d7gty24zuv",
            "India", "India", 128, true,
            "https://onlineradiohub.com/wp-content/uploads/2023/02/bollywood-dilse.jpg",
            "Heartfelt Hindi chart hits & film melodies",
        ),
        RadioStation(
            "in-bigfm", "BIG 92.7 FM India", "https://stream.zeno.fm/dbstwo3dvhhtv",
            "India", "India", 128, true,
            "https://bigfmindia.com/wp-content/themes/big-fm/assets/images/favicon.png",
            "Popular Indian FM hits, talk & Bollywood classics",
        ),
        RadioStation(
            "in-top100", "Top 100 India Hits", "https://stream.zeno.fm/a5h7vfret68uv",
            "India", "India", 128, true,
            "https://cdn.instant.audio/images/logos/emisora-org-es/free-top-100.png",
            "India's top trending Hindi & pop chart hits",
        ),
        RadioStation(
            "in-kishore", "Kishore Kumar Classics", "https://stream.zeno.fm/0ghtfp8ztm0uv",
            "India", "India", 128, true,
            "https://radiosindia.com/images/kishorekumarradio.jpg",
            "Iconic hits from legendary playback singer Kishore Kumar",
        ),
        RadioStation(
            "in-rafi", "Mohammed Rafi Classics", "https://stream.zeno.fm/6yqvumgfxtzuv",
            "India", "India", 128, true,
            "",
            "Unforgettable golden melodies by Mohammed Rafi",
        ),
        RadioStation(
            "in-mukesh", "Mukesh Golden Classics", "https://stream.zeno.fm/t39watus1p8uv",
            "India", "India", 112, true,
            "",
            "Classic retro vocals & timeless Mukesh songs",
        ),
        RadioStation(
            "in-60s", "60s Forever Hindi", "https://stream.zeno.fm/btrks671ynhvv",
            "India", "India", 128, true,
            "https://radiosindia.com/images/60sforever.jpg",
            "Vintage 1960s golden Indian cinema classics",
        ),
        RadioStation(
            "in-evergreen", "Goldy Evergreen Hindi", "https://stream.zeno.fm/n2fd0edh9k8uv",
            "India", "India", 64, true,
            "",
            "Relaxed all-day classic Hindi listening",
        ),
        RadioStation(
            "in-bhakti", "Classic Bhakti Sangeet", "https://stream.zeno.fm/epylmeu4zf7vv",
            "India", "India", 128, true,
            "",
            "Peaceful Indian devotional bhajans & morning ragas",
        ),
        RadioStation(
            "in-tamil", "90s Tamil Melodies", "https://stream.zeno.fm/tqnws2eafwzuv.aac",
            "India", "India", 128, true,
            "https://liveradios.in/wp-content/uploads/90hd.jpg",
            "Classic 90s Tamil soundtracks & melodies",
        ),
        RadioStation(
            "in-suntamil", "Sun Tamil Radio", "https://stream.zeno.fm/yavek61461zuv.aac",
            "India", "India", 128, true,
            "https://liveradios.in/wp-content/uploads/suntamilradio.jpg",
            "24/7 Tamil cinema hits & fresh melodies",
        ),
        RadioStation(
            "in-evergreentamil", "Evergreen Tamil Radio", "https://stream.zeno.fm/2fhh49f3zf8uv",
            "India", "India", 128, true,
            "https://liveradios.in/wp-content/uploads/evergreen-tamil-radio.jpg",
            "Classic Ilaiyaraaja & A. R. Rahman era Tamil gems",
        ),
        RadioStation(
            "in-bigtamil", "BIG FM Tamil", "https://stream.zeno.fm/r2gn1pgm4qruv",
            "India", "India", 128, true,
            "https://liveradios.in/wp-content/uploads/bigfm.jpg",
            "Upbeat Tamil FM radio & favorite songs",
        ),
        RadioStation(
            "in-kalaitamil", "Kalai FM Tamil", "https://stream.zenolive.com/2vghnwshsqzuv.aac",
            "India", "India", 128, true,
            "",
            "Live Tamil music, culture & community radio",
        ),
        RadioStation(
            "in-kannada", "Kannada Hits Radio", "https://stream.zeno.fm/68snnbug8rhvv",
            "India", "India", 128, true,
            "",
            "Nonstop Kannada film hits & Sandalwood favorites",
        ),
        RadioStation(
            "in-tuneindia", "Tune India Radio", "https://s2.radio.co/se5e166e2f/listen#.mp3",
            "India", "India", 96, true,
            "https://onlineradiohub.com/wp-content/uploads/2023/09/tune-india-radio.jpg",
            "Indian community talk, Bollywood & classical flavors",
        ),
        RadioStation(
            "in-goa", "SomaFM · Suburbs of Goa", "https://ice2.somafm.com/suburbsofgoa-128-mp3",
            "India", "India · Global", 128, true,
            "https://somafm.com/img3/suburbsofgoa-400.jpg",
            "Desi-influenced Asian & Indian beats and world groove",
        ),

        // === FOCUS & AMBIENT ===
        RadioStation(
            "cur-groove", "SomaFM · Groove Salad", "https://ice2.somafm.com/groovesalad-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/groovesalad-400.jpg",
            "Warm ambient & downtempo beats for deep focus",
        ),
        RadioStation(
            "cur-soma-gsclassic", "SomaFM · Groove Salad Classic", "https://ice2.somafm.com/gsclassic-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/gsclassic-400.jpg",
            "Classic 2000s ambient & chillout favorites",
        ),
        RadioStation(
            "cur-drone", "SomaFM · Drone Zone", "https://ice2.somafm.com/dronezone-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/dronezone-400.jpg",
            "Atmospheric textures with minimal beats for reading",
        ),
        RadioStation(
            "cur-space", "SomaFM · Deep Space One", "https://ice2.somafm.com/deepspaceone-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/deepspaceone-400.jpg",
            "Deep ambient electronic & cosmic soundscapes",
        ),
        RadioStation(
            "cur-spacestation", "SomaFM · Space Station", "https://ice2.somafm.com/spacestation-128-aac",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/spacestation-400.png",
            "Spaced-out mid-tempo electronica for late nights",
        ),
        RadioStation(
            "cur-soma-synphaera", "SomaFM · Synphaera Radio", "https://ice2.somafm.com/synphaera-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/synphaera-400.jpg",
            "Space music & ambient electronics for reading",
        ),
        RadioStation(
            "cur-soma-n5md", "SomaFM · n5MD Radio", "https://ice2.somafm.com/n5md-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/n5md-400.jpg",
            "Emotional ambient & post-rock instrumentals",
        ),
        RadioStation(
            "cur-soma-beatblender", "SomaFM · Beat Blender", "https://ice2.somafm.com/beatblender-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/beatblender-400.jpg",
            "Late-night deep house & downtempo chill",
        ),
        RadioStation(
            "cur-lush", "SomaFM · Lush", "https://ice4.somafm.com/lush-128-mp3",
            "Focus & Ambient", "USA", 128, true,
            "https://somafm.com/img3/lush-400.jpg",
            "Sensuous mellow vocals & electronic dream pop",
        ),
        RadioStation(
            "cur-isekoi", "ISEKOI · Chill Zone", "https://public.isekoi-radio.com/listen/chill/radio.mp3",
            "Focus & Ambient", "France", 320, true,
            "https://i.postimg.cc/ncdMKNsn/LOGO-3-2-bg4.png",
            "High-bitrate chillhop, lo-fi & liquid study beats",
        ),

        // === INDIE & ROCK ===
        RadioStation(
            "cur-rp-main", "Radio Paradise · Main Mix", "https://stream.radioparadise.com/aac-128",
            "Indie & Rock", "USA", 128, true,
            "https://img.radioparadise.com/channels/0/cover.jpg",
            "Listener-supported eclectic indie, rock & world",
        ),
        RadioStation(
            "cur-rp-mellow", "Radio Paradise · Mellow", "https://stream.radioparadise.com/mellow-128",
            "Indie & Rock", "USA", 128, true,
            "https://img.radioparadise.com/channels/1/cover.jpg",
            "Acoustic, folk & laid-back handcrafted mixes",
        ),
        RadioStation(
            "cur-rp-rock", "Radio Paradise · Rock Mix", "https://stream.radioparadise.com/rock-128",
            "Indie & Rock", "USA", 128, true,
            "https://img.radioparadise.com/channels/2/cover.jpg",
            "Ad-free classic, alt & modern rock radio",
        ),
        RadioStation(
            "cur-rp-global", "Radio Paradise · Global", "https://stream.radioparadise.com/global-128",
            "Indie & Rock", "USA", 128, true,
            "https://img.radioparadise.com/channels/3/cover.jpg",
            "World music discoveries across continents",
        ),
        RadioStation(
            "cur-kexp", "KEXP 90.3 FM Seattle", "https://kexp-mp3-128.streamguys1.com/kexp128.mp3",
            "Indie & Rock", "USA", 128, true,
            "",
            "Iconic nonprofit live sessions & indie discovery",
        ),
        RadioStation(
            "cur-kcrw-eclectic", "KCRW · Eclectic 24", "https://streams.kcrw.com/e24_mp3",
            "Indie & Rock", "USA", 128, true,
            "",
            "24-hour curated music discovery from Santa Monica",
        ),
        RadioStation(
            "cur-indiepop", "SomaFM · Indie Pop Rocks!", "https://ice6.somafm.com/indiepop-128-aac",
            "Indie & Rock", "USA", 128, true,
            "https://somafm.com/img3/indiepop-400.jpg",
            "Bright indie pop and alternative favorites",
        ),
        RadioStation(
            "cur-soma-folkfwd", "SomaFM · Folk Forward", "https://ice2.somafm.com/folkfwd-128-mp3",
            "Indie & Rock", "USA", 128, true,
            "https://somafm.com/img3/folkfwd-400.jpg",
            "Indie folk, alt-folk & acoustic storytellers",
        ),
        RadioStation(
            "cur-soma-seventies", "SomaFM · Left Coast 70s", "https://ice2.somafm.com/seventies-128-mp3",
            "Indie & Rock", "USA", 128, true,
            "https://somafm.com/img3/seventies-400.jpg",
            "Mellow album rock from the seventies",
        ),
        RadioStation(
            "cur-soma-u80s", "SomaFM · Underground 80s", "https://ice2.somafm.com/u80s-128-mp3",
            "Indie & Rock", "USA", 128, true,
            "https://somafm.com/img3/u80s-400.jpg",
            "Early 80s UK synthpop & new wave",
        ),
        RadioStation(
            "cur-fip-rock", "FIP · Rock", "https://icecast.radiofrance.fr/fiprock-midfi.mp3",
            "Indie & Rock", "France", 128, true,
            "",
            "Classic & indie rock curated by Radio France",
        ),
        RadioStation(
            "cur-swiss-pop", "Radio Swiss Pop", "https://stream.srg-ssr.ch/m/rsp/mp3_128",
            "Indie & Rock", "Switzerland", 128, true,
            "",
            "Ad-free Swiss public pop & acoustic favorites",
        ),
        RadioStation(
            "cur-wfmu", "WFMU Freeform Radio", "https://stream0.wfmu.org/freeform-128k",
            "Indie & Rock", "USA", 128, true,
            "",
            "America's longest-running listener-supported station",
        ),

        // === JAZZ & SOUL ===
        RadioStation(
            "cur-fip", "FIP · Radio France", "https://icecast.radiofrance.fr/fip-midfi.mp3",
            "Jazz & Soul", "France", 128, true,
            "",
            "Cult Parisian public radio blending jazz, soul & groove",
        ),
        RadioStation(
            "cur-fip-jazz", "FIP · Jazz", "https://icecast.radiofrance.fr/fipjazz-midfi.mp3",
            "Jazz & Soul", "France", 128, true,
            "",
            "24/7 curated jazz from Radio France",
        ),
        RadioStation(
            "cur-fip-groove", "FIP · Groove", "https://icecast.radiofrance.fr/fipgroove-midfi.mp3",
            "Jazz & Soul", "France", 128, true,
            "",
            "R&B, funk, soul & Parisian groove",
        ),
        RadioStation(
            "cur-swiss-jazz", "Radio Swiss Jazz", "https://stream.srg-ssr.ch/m/rsj/mp3_128",
            "Jazz & Soul", "Switzerland", 128, true,
            "",
            "24/7 commercial-free Swiss public jazz & swing",
        ),
        RadioStation(
            "cur-smoothjazz", "SmoothJazz.com Monterey", "https://smoothjazz.cdnstream1.com/2585_128.mp3",
            "Jazz & Soul", "USA", 128, true,
            "https://www.smoothjazz.com/sites/default/files/theme/sj-circle-logo.png",
            "Coastal California smooth jazz & contemporary instrumental",
        ),
        RadioStation(
            "cur-0n-smooth", "0N Smooth Jazz", "https://0n-smoothjazz.radionetz.de/0n-smoothjazz.aac",
            "Jazz & Soul", "Germany", 64, true,
            "https://www.0nradio.com/logos/0n-smooth-jazz_600x600.jpg",
            "Relaxed European smooth jazz & lounge",
        ),
        RadioStation(
            "cur-soma-sonic", "SomaFM · Sonic Universe", "https://ice2.somafm.com/sonicuniverse-128-mp3",
            "Jazz & Soul", "USA", 128, true,
            "https://somafm.com/img3/sonicuniverse-400.jpg",
            "Nu-jazz, avant-garde & transcendent grooves",
        ),
        RadioStation(
            "cur-soma-bossa", "SomaFM · Bossa Beyond", "https://ice2.somafm.com/bossa-128-mp3",
            "Jazz & Soul", "USA", 128, true,
            "https://somafm.com/img3/bossa-400.jpg",
            "Warm Brazilian bossa nova & Rio jazz vibes",
        ),
        RadioStation(
            "cur-soma-illstreet", "SomaFM · Illinois Street Lounge", "https://ice2.somafm.com/illstreet-128-mp3",
            "Jazz & Soul", "USA", 128, true,
            "https://somafm.com/img3/illstreet-400.jpg",
            "Classic vintage lounge & mellow cocktail jazz",
        ),
        RadioStation(
            "cur-secret", "SomaFM · Secret Agent", "https://ice6.somafm.com/secretagent-128-mp3",
            "Jazz & Soul", "USA", 128, true,
            "https://somafm.com/img3/secretagent-400.jpg",
            "Stylish lounge, cool jazz & cinematic downtempo",
        ),
        RadioStation(
            "cur-vinyl", "Classic Vinyl HD", "https://icecast.walmradio.com:8443/classic",
            "Jazz & Soul", "USA", 320, true,
            "https://icecast.walmradio.com:8443/classic.jpg",
            "Warm 320kbps big band, crooners & vintage strings",
        ),

        // === CLASSICAL ===
        RadioStation(
            "cur-wcrb", "Classical Radio Boston", "https://wgbh-live.streamguys1.com/classical-hi",
            "Classical", "USA", 128, true,
            "",
            "Public symphonic, chamber & piano repertoire",
        ),
        RadioStation(
            "cur-wqxr", "WQXR 105.9 Classical NY", "https://stream.wqxr.org/wqxr",
            "Classical", "USA", 128, true,
            "",
            "New York's public classical radio station",
        ),
        RadioStation(
            "cur-swiss-cls", "Radio Swiss Classic", "https://stream.srg-ssr.ch/m/rsc_de/mp3_128",
            "Classical", "Switzerland", 128, true,
            "",
            "Peaceful 24/7 commercial-free classical masterworks",
        ),
        RadioStation(
            "cur-fm-cls", "France Musique · Classique", "https://icecast.radiofrance.fr/francemusique-midfi.mp3",
            "Classical", "France", 128, true,
            "",
            "Live concerts & orchestral curation from Paris",
        ),
        RadioStation(
            "cur-fm-baroque", "France Musique · Baroque", "https://icecast.radiofrance.fr/francemusiquebaroque-midfi.mp3",
            "Classical", "France", 128, true,
            "",
            "Bach, Vivaldi, Handel & early baroque repertoire",
        ),
        RadioStation(
            "cur-fm-contemp", "France Musique · Concerts", "https://icecast.radiofrance.fr/francemusiqueconcertsradiofrance-midfi.mp3",
            "Classical", "France", 128, true,
            "",
            "Live orchestral recordings from Radio France",
        ),
        RadioStation(
            "cur-fm-cinema", "France Musique · Cinema Scores", "https://icecast.radiofrance.fr/francemusiquelabo-midfi.mp3",
            "Classical", "France", 128, true,
            "",
            "Iconic film scores & orchestral soundtracks",
        ),
        RadioStation(
            "cur-fm-opera", "France Musique · Opera", "https://icecast.radiofrance.fr/francemusiqueopera-hifi.aac",
            "Classical", "France", 192, true,
            "",
            "Great vocal arias & symphonic opera highlights",
        ),

        // === ELECTRONIC ===
        RadioStation(
            "cur-nightride", "Nightride FM · Synthwave", "https://stream.nightride.fm/nightride.mp3",
            "Electronic", "Global", 192, true,
            "",
            "Neon synthwave, outrun & late-night coding drive",
        ),
        RadioStation(
            "cur-chillsynth", "Chillsynth FM", "https://stream.nightride.fm/chillsynth.mp3",
            "Electronic", "Global", 192, true,
            "",
            "Dreamy analog synths for calm evening focus",
        ),
        RadioStation(
            "cur-datawave", "Nightride · Datawave", "https://stream.nightride.fm/datawave.mp3",
            "Electronic", "Global", 192, true,
            "",
            "Coding & cyber-focus ambient synth streams",
        ),
        RadioStation(
            "cur-fip-electro", "FIP · Electro", "https://icecast.radiofrance.fr/fipelectro-midfi.mp3",
            "Electronic", "France", 128, true,
            "",
            "Eclectic French & international electronica",
        ),
        RadioStation(
            "cur-defcon", "SomaFM · DEF CON Radio", "https://ice2.somafm.com/defcon-128-mp3",
            "Electronic", "USA", 128, true,
            "https://somafm.com/img3/defcon-400.png",
            "Driving electronic tracks built for hacking & flow",
        ),
        RadioStation(
            "cur-fluid", "SomaFM · Fluid Beats", "https://ice6.somafm.com/fluid-128-mp3",
            "Electronic", "USA", 128, true,
            "https://somafm.com/img3/fluid-400.jpg",
            "Instrumental hip-hop, future soul & chilled beats",
        ),
        RadioStation(
            "cur-soma-cliqhop", "SomaFM · cliqhop idm", "https://ice2.somafm.com/cliqhop-128-mp3",
            "Electronic", "USA", 128, true,
            "https://somafm.com/img3/cliqhop-400.jpg",
            "Blips, clicks, and intelligent dance music",
        ),
        RadioStation(
            "cur-soma-poptron", "SomaFM · PopTron!", "https://ice2.somafm.com/poptron-128-mp3",
            "Electronic", "USA", 128, true,
            "https://somafm.com/img3/poptron-400.jpg",
            "Electropop & indie dance rock",
        ),
        RadioStation(
            "cur-soma-vaporwaves", "SomaFM · Vaporwaves", "https://ice2.somafm.com/vaporwaves-128-mp3",
            "Electronic", "USA", 128, true,
            "https://somafm.com/img3/vaporwaves-400.jpg",
            "Vaporwave, future funk & synth nostalgia",
        ),
        RadioStation(
            "cur-soma-dubstep", "SomaFM · Dub Step Beyond", "https://ice2.somafm.com/dubstep-128-mp3",
            "Electronic", "USA", 128, true,
            "https://somafm.com/img3/dubstep-400.jpg",
            "Deep bass, dub & heavy electronic rhythms",
        ),
        RadioStation(
            "cur-soma-thetrip", "SomaFM · The Trip", "https://ice2.somafm.com/thetrip-128-mp3",
            "Electronic", "USA", 128, true,
            "https://somafm.com/img3/thetrip-400.jpg",
            "Progressive house & trance nonstop",
        ),

        // === NEWS & WORLD ===
        RadioStation(
            "cur-bbc-ws", "BBC World Service", "https://stream.live.vc.bbcmedia.co.uk/bbc_world_service",
            "News & World", "UK", 96, true,
            "",
            "Live 24-hour global public news & documentaries",
        ),
        RadioStation(
            "cur-npr", "NPR 24-Hour News", "https://npr-ice.streamguys1.com/live.mp3",
            "News & World", "USA", 128, true,
            "",
            "Public journalism, interviews & world analysis",
        ),
        RadioStation(
            "cur-fip-world", "FIP · Monde", "https://icecast.radiofrance.fr/fipworld-midfi.mp3",
            "News & World", "France", 128, true,
            "",
            "Global rhythms & world music from Paris",
        ),
        RadioStation(
            "cur-franceinfo", "Franceinfo Live", "https://icecast.radiofrance.fr/franceinfo-midfi.mp3",
            "News & World", "France", 128, true,
            "",
            "Live international public news radio",
        ),
    )

    fun normalizeStreamUrl(raw: String): String {
        val trimmed = raw.trim()
        val withScheme = if (!trimmed.contains("://") && '.' in trimmed) "https://$trimmed" else trimmed
        val uri = runCatching { URI(withScheme) }.getOrNull()
        require(uri != null && (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank()) {
            "Enter a valid HTTP or HTTPS live stream URL."
        }
        return withScheme
    }

    fun stableId(streamUrl: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(streamUrl.trim().lowercase(Locale.ROOT).toByteArray(StandardCharsets.UTF_8))
        return "rad-" + d.take(10).joinToString("") { "%02x".format(it) }
    }

    fun parseM3u(text: String): List<RadioStation> {
        val out = mutableListOf<RadioStation>()
        val seen = HashSet<String>()
        var pendingTitle: String? = null
        for (rawLine in text.replace("\r\n", "\n").lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingTitle = line.substringAfter(',', "").trim().takeIf { it.isNotBlank() }
                continue
            }
            if (line.startsWith("#")) continue
            val url = runCatching { normalizeStreamUrl(line) }.getOrNull() ?: continue
            if (!seen.add(url.lowercase(Locale.ROOT))) continue
            val fallbackName = runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("Custom Stream")
            out += RadioStation(
                id = stableId(url),
                name = (pendingTitle ?: fallbackName).take(100),
                streamUrl = url,
                genre = "Custom Stream",
            )
            pendingTitle = null
        }
        return out
    }

    fun parsePls(text: String): List<RadioStation> {
        val files = linkedMapOf<Int, String>()
        val titles = mutableMapOf<Int, String>()
        val fileRe = Regex("""^File(\d+)\s*=\s*(.+)$""", RegexOption.IGNORE_CASE)
        val titleRe = Regex("""^Title(\d+)\s*=\s*(.+)$""", RegexOption.IGNORE_CASE)
        for (rawLine in text.replace("\r\n", "\n").lines()) {
            val line = rawLine.trim()
            fileRe.matchEntire(line)?.let { m ->
                val idx = m.groupValues[1].toIntOrNull() ?: return@let
                files[idx] = m.groupValues[2].trim()
            }
            titleRe.matchEntire(line)?.let { m ->
                val idx = m.groupValues[1].toIntOrNull() ?: return@let
                titles[idx] = m.groupValues[2].trim()
            }
        }
        val seen = HashSet<String>()
        return files.entries.mapNotNull { (idx, rawUrl) ->
            val url = runCatching { normalizeStreamUrl(rawUrl) }.getOrNull() ?: return@mapNotNull null
            if (!seen.add(url.lowercase(Locale.ROOT))) return@mapNotNull null
            val fallback = runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("Radio Stream")
            RadioStation(
                id = stableId(url),
                name = titles[idx]?.takeIf { it.isNotBlank() }?.take(100) ?: fallback,
                streamUrl = url,
                genre = "Custom Stream",
            )
        }
    }

    fun exportM3u(stations: List<RadioStation>): String = buildString {
        appendLine("#EXTM3U")
        for (st in stations) {
            appendLine("#EXTINF:-1,${st.name.replace('\n', ' ')}")
            appendLine(st.streamUrl)
        }
    }

    fun parseRadioBrowserJson(json: String): List<RadioStation> {
        if (json.isBlank()) return emptyList()
        val seen = HashSet<String>()
        return MiniJson.parseObjectsArray(json).mapNotNull { m ->
            if (m["hls"] == "1") return@mapNotNull null
            val rawUrl = m["url_resolved"]?.takeIf { it.isNotBlank() } ?: m["url"].orEmpty()
            if (rawUrl.contains(".m3u8", ignoreCase = true)) return@mapNotNull null
            val url = runCatching { normalizeStreamUrl(rawUrl) }.getOrNull() ?: return@mapNotNull null
            if (!seen.add(url.lowercase(Locale.ROOT))) return@mapNotNull null
            val name = m["name"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val tags = m["tags"].orEmpty().split(',').map(String::trim).filter(String::isNotBlank)
            val genre = tags.firstOrNull()?.replaceFirstChar { it.uppercase() } ?: "World Radio"
            val rawImg = m["favicon"].orEmpty().trim()
            val img = when {
                rawImg.startsWith("https://", true) -> rawImg
                rawImg.startsWith("http://", true) -> "https://" + rawImg.substring(7)
                else -> ""
            }
            val desc = tags.take(3).joinToString(" · ")
            RadioStation(
                id = stableId(url),
                name = name.take(100),
                streamUrl = url,
                genre = genre.take(40),
                country = m["countrycode"].orEmpty().ifBlank { m["country"].orEmpty() }.take(24),
                bitrateKbps = m["bitrate"]?.toIntOrNull()?.coerceIn(0, 1024) ?: 0,
                imageUrl = img,
                tagline = desc.take(80),
            )
        }
    }

    fun searchDirectory(query: String, limit: Int = 24): List<RadioStation> {
        val clean = query.trim()
        require(clean.isNotEmpty()) { "Enter a station name, genre, or city." }
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val endpoint = "https://de1.api.radio-browser.info/json/stations/search?name=$encoded&limit=$limit&hidebroken=true&order=clickcount&reverse=true"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 9_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", "InkFrameRadio/1.0 (+https://inkframe.dev)")
            setRequestProperty("Accept", "application/json")
        }
        val body = try {
            require(conn.responseCode in 200..299) { "Radio directory returned HTTP ${conn.responseCode}." }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream(24 * 1024)
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_API_BYTES) { "Radio response too large." }
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), StandardCharsets.UTF_8)
            }
        } finally {
            conn.disconnect()
        }
        return parseRadioBrowserJson(body)
    }

    fun encodeStations(stations: List<RadioStation>): String = buildString {
        append('[')
        stations.forEachIndexed { idx, s ->
            if (idx > 0) append(',')
            append('{')
            append("\"id\":\"").append(MiniJson.escape(s.id)).append("\",")
            append("\"name\":\"").append(MiniJson.escape(s.name)).append("\",")
            append("\"url\":\"").append(MiniJson.escape(s.streamUrl)).append("\",")
            append("\"genre\":\"").append(MiniJson.escape(s.genre)).append("\",")
            append("\"country\":\"").append(MiniJson.escape(s.country)).append("\",")
            append("\"bitrate\":").append(s.bitrateKbps).append(',')
            append("\"image\":\"").append(MiniJson.escape(s.imageUrl)).append("\",")
            append("\"tagline\":\"").append(MiniJson.escape(s.tagline)).append('"')
            append('}')
        }
        append(']')
    }

    fun decodeStations(raw: String?): List<RadioStation> {
        if (raw.isNullOrBlank()) return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val url = m["url"]?.let { runCatching { normalizeStreamUrl(it) }.getOrNull() } ?: return@mapNotNull null
            val name = m["name"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RadioStation(
                id = m["id"]?.takeIf { it.isNotBlank() } ?: stableId(url),
                name = name,
                streamUrl = url,
                genre = m["genre"].orEmpty().ifBlank { "Radio" },
                country = m["country"].orEmpty(),
                bitrateKbps = m["bitrate"]?.toIntOrNull() ?: 128,
                imageUrl = m["image"].orEmpty(),
                tagline = m["tagline"].orEmpty(),
            )
        }
    }
}

internal class RadioStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadFavorites(): List<RadioStation> =
        RadioEngine.decodeStations(prefs.getString(KEY_FAVORITES, null))

    fun isFavorite(stationId: String): Boolean =
        loadFavorites().any { it.id == stationId }

    fun toggleFavorite(station: RadioStation): Boolean {
        val current = loadFavorites().toMutableList()
        val existingIdx = current.indexOfFirst { it.id == station.id || it.streamUrl.equals(station.streamUrl, true) }
        val saved = if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            false
        } else {
            current.add(0, station)
            true
        }
        prefs.edit().putString(KEY_FAVORITES, RadioEngine.encodeStations(current)).apply()
        return saved
    }

    fun addFavorites(stations: List<RadioStation>): Int {
        if (stations.isEmpty()) return 0
        val current = loadFavorites().toMutableList()
        val seen = current.mapTo(HashSet()) { it.streamUrl.lowercase(Locale.ROOT) }
        var added = 0
        for (st in stations) {
            if (seen.add(st.streamUrl.lowercase(Locale.ROOT))) {
                current.add(0, st)
                added++
            }
        }
        if (added > 0) prefs.edit().putString(KEY_FAVORITES, RadioEngine.encodeStations(current)).apply()
        return added
    }

    fun rememberLastPlayed(station: RadioStation) {
        prefs.edit()
            .putString("last_id", station.id)
            .putString("last_name", station.name)
            .putString("last_url", station.streamUrl)
            .putLong("last_ts", System.currentTimeMillis())
            .apply()
    }

    companion object {
        const val PREFS_NAME = "inkframe-radio"
        const val KEY_FAVORITES = "favorites_json"
    }
}
