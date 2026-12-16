package dev.inkframe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal enum class NarratorState { IDLE, LOADING, PLAYING, PAUSED }

internal enum class NarratorEngine(val id: String, val label: String) {
    SUPERTONIC("supertonic3", "Supertonic 3"),
    KOKORO("kokoro82m", "Kokoro-82M"),
    AI_SERVER("ai_server", "AI Studio Server"),
    SYSTEM("system", "Device Neural"),
}

internal data class NarratorVoice(
    val engine: NarratorEngine,
    val id: Int,
    val name: String,
    val subtitle: String,
)

/**
 * Process-wide cache for on-device ONNX neural TTS engines (Supertonic 3 & Kokoro-82M).
 * Supports background pre-warming as soon as a book opens so playback starts immediately.
 */
internal object NarratorEngineStore {
    const val SUPERTONIC_DIR = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
    const val KOKORO_DIR = "kokoro-int8-en-v0_19"

    val supertonicVoices = listOf(
        NarratorVoice(NarratorEngine.SUPERTONIC, 0, "Alex (M1)", "Warm Male · Audiobook Narrator"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 1, "Arthur (M2)", "Classic Deep Male · Literature"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 2, "Clara (F1)", "Expressive Female · Fiction"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 3, "Maya (F2)", "Warm Female · Storytelling"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 4, "Marcus (M3)", "Rich Baritone · Drama"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 5, "Julian (M4)", "Calm Male · Non-Fiction"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 6, "Ethan (M5)", "Conversational Male"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 7, "Evelyn (F3)", "Refined Female · Classic"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 8, "Aria (F4)", "Crisp Clear Female"),
        NarratorVoice(NarratorEngine.SUPERTONIC, 9, "Sophie (F5)", "Soft Intimate Female"),
    )

    val kokoroVoices = listOf(
        NarratorVoice(NarratorEngine.KOKORO, 1, "Bella", "Kokoro · Expressive US Female"),
        NarratorVoice(NarratorEngine.KOKORO, 9, "George", "Kokoro · Classic British Male"),
        NarratorVoice(NarratorEngine.KOKORO, 5, "Adam", "Kokoro · Deep US Male"),
        NarratorVoice(NarratorEngine.KOKORO, 7, "Emma", "Kokoro · Warm British Female"),
        NarratorVoice(NarratorEngine.KOKORO, 0, "Heart", "Kokoro · Natural US Female"),
        NarratorVoice(NarratorEngine.KOKORO, 10, "Lewis", "Kokoro · Rich British Male"),
    )

    private val prewarmPool = Executors.newSingleThreadExecutor()
    private val cacheLock = Any()
    @Volatile
    private var cachedEngine: NarratorEngine? = null
    @Volatile
    private var cachedTts: OfflineTts? = null

    private fun locateDir(context: Context, dirName: String, markerFile: String): File {
        val internal = File(context.filesDir, dirName)
        if (File(internal, markerFile).isFile) return internal
        val external = context.getExternalFilesDir(null)?.let { File(it, dirName) }
        if (external != null && File(external, markerFile).isFile) return external
        return internal
    }

    fun isSupertonicInstalled(context: Context): Boolean {
        val d = locateDir(context, SUPERTONIC_DIR, "vocoder.int8.onnx")
        return File(d, "duration_predictor.int8.onnx").isFile &&
            File(d, "text_encoder.int8.onnx").isFile &&
            File(d, "vector_estimator.int8.onnx").isFile &&
            File(d, "vocoder.int8.onnx").isFile &&
            File(d, "tts.json").isFile &&
            File(d, "unicode_indexer.bin").isFile &&
            File(d, "voice.bin").isFile
    }

    fun isKokoroInstalled(context: Context): Boolean {
        val d = locateDir(context, KOKORO_DIR, "model.int8.onnx")
        return File(d, "model.int8.onnx").isFile &&
            File(d, "voices.bin").isFile &&
            File(d, "tokens.txt").isFile
    }

    fun defaultEngine(context: Context): NarratorEngine = when {
        isSupertonicInstalled(context) -> NarratorEngine.SUPERTONIC
        isKokoroInstalled(context) -> NarratorEngine.KOKORO
        else -> NarratorEngine.SYSTEM
    }

    fun prewarmAsync(context: Context) {
        val appCtx = context.applicationContext
        val engine = defaultEngine(appCtx)
        if (engine == NarratorEngine.SUPERTONIC) {
            prewarmPool.submit { getOrLoad(appCtx, NarratorEngine.SUPERTONIC) }
        }
    }

    fun getOrLoad(context: Context, engine: NarratorEngine): OfflineTts? {
        if (cachedEngine == engine && cachedTts != null) return cachedTts
        synchronized(cacheLock) {
            if (cachedEngine == engine && cachedTts != null) return cachedTts
            val startMs = System.currentTimeMillis()
            val loaded = when (engine) {
                NarratorEngine.SUPERTONIC -> loadSupertonic(context)
                NarratorEngine.KOKORO -> loadKokoro(context)
                else -> null
            }
            if (loaded != null) {
                runCatching { cachedTts?.release() }
                cachedTts = loaded
                cachedEngine = engine
                val elapsed = System.currentTimeMillis() - startMs
                android.util.Log.i("InkFrameNarrator", "Loaded ${engine.label} in ${elapsed}ms (speakers=${loaded.numSpeakers()}, sr=${loaded.sampleRate()})")
            }
            return loaded
        }
    }

    private fun loadSupertonic(context: Context): OfflineTts? {
        if (!isSupertonicInstalled(context)) return null
        val dir = locateDir(context, SUPERTONIC_DIR, "vocoder.int8.onnx").absolutePath
        // 2-4 threads works best on ARM big.LITTLE CPUs (avoids cache thrashing on efficiency cores)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        return runCatching {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = "$dir/duration_predictor.int8.onnx",
                        textEncoder = "$dir/text_encoder.int8.onnx",
                        vectorEstimator = "$dir/vector_estimator.int8.onnx",
                        vocoder = "$dir/vocoder.int8.onnx",
                        ttsJson = "$dir/tts.json",
                        unicodeIndexer = "$dir/unicode_indexer.bin",
                        voiceStyle = "$dir/voice.bin",
                    ),
                    numThreads = threads,
                    debug = false,
                    provider = "cpu",
                ),
            )
            OfflineTts(assetManager = null, config = config)
        }.onFailure { err ->
            android.util.Log.e("InkFrameNarrator", "Failed to load Supertonic 3 from $dir", err)
        }.getOrNull()
    }

    private fun loadKokoro(context: Context): OfflineTts? {
        if (!isKokoroInstalled(context)) return null
        val dir = locateDir(context, KOKORO_DIR, "model.int8.onnx").absolutePath
        val lex = File(dir, "lexicon-us-en.txt")
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        return runCatching {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = "$dir/model.int8.onnx",
                        voices = "$dir/voices.bin",
                        tokens = "$dir/tokens.txt",
                        dataDir = "$dir/espeak-ng-data",
                        lexicon = if (lex.isFile) lex.absolutePath else "",
                    ),
                    numThreads = threads,
                    debug = false,
                    provider = "cpu",
                ),
            )
            OfflineTts(assetManager = null, config = config)
        }.onFailure { err ->
            android.util.Log.e("InkFrameNarrator", "Failed to load Kokoro-82M from $dir", err)
        }.getOrNull()
    }

    fun synthesize(tts: OfflineTts, engine: NarratorEngine, text: String, voiceId: Int, speed: Float): GeneratedAudio? {
        val safeSid = voiceId.coerceIn(0, (tts.numSpeakers() - 1).coerceAtLeast(0))
        return runCatching {
            when (engine) {
                NarratorEngine.SUPERTONIC -> {
                    val cfg = GenerationConfig(
                        sid = safeSid,
                        speed = speed,
                        numSteps = 5, // 5 flow-matching steps: studio clarity + blazing fast on mobile CPU
                        extra = mapOf("lang" to "en"),
                    )
                    tts.generateWithConfig(text = text, config = cfg)
                }
                else -> tts.generate(text = text, sid = safeSid, speed = speed)
            }
        }.onFailure { err ->
            android.util.Log.e("InkFrameNarrator", "Synthesis failed for ${engine.label}", err)
        }.getOrNull()
    }
}

/**
 * Multi-engine Audiobook Narrator powered by on-device Supertonic 3 (MIT, lightning-fast),
 * Kokoro-82M (Apache 2.0), and BookNarrationPreprocessor (Roman numerals, abbreviations,
 * ALL-CAPS headings, breathing pauses), with 4-sentence lookahead pipelining and
 * automatic Device Neural fallback.
 */
internal class BookReadAloud(
    private val context: Context,
    private val onStateChanged: (NarratorState) -> Unit,
    private val onSegmentChanged: (segment: NarrationSegment?, index: Int, total: Int) -> Unit,
    private val onChapterFinished: () -> Unit,
) {
    private val prefs = context.getSharedPreferences("inkframe-narrator-v2", Context.MODE_PRIVATE)
    private val synthPool = Executors.newSingleThreadExecutor()
    private val playPool = Executors.newSingleThreadExecutor()

    private val sessionGen = AtomicInteger(0)
    private val paused = AtomicBoolean(false)

    private var segments: List<NarrationSegment> = emptyList()
    @Volatile
    private var currentIndex: Int = 0
    @Volatile
    private var state: NarratorState = NarratorState.IDLE
    @Volatile
    private var sleepDeadlineMs: Long = 0L
    @Volatile
    private var stopAtChapterEnd: Boolean = false
    @Volatile
    private var activeTrack: AudioTrack? = null

    private var systemTts: TextToSpeech? = null
    private var systemTtsReady = false
    private val audioManager by lazy { context.getSystemService(AudioManager::class.java) }
    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                if (change < 0 && state == NarratorState.PLAYING) togglePause()
            }
            .build()
    }
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (state == NarratorState.PLAYING) togglePause()
        }
    }
    private var noisyRegistered = false

    private fun acquireAudioFocus() {
        runCatching { audioManager?.requestAudioFocus(focusRequest) }
        if (!noisyRegistered) {
            runCatching {
                val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                if (Build.VERSION.SDK_INT >= 33) {
                    context.applicationContext.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    context.applicationContext.registerReceiver(noisyReceiver, filter)
                }
                noisyRegistered = true
            }
        }
    }

    private fun releaseAudioFocus() {
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
        if (noisyRegistered) {
            noisyRegistered = false
            runCatching { context.applicationContext.unregisterReceiver(noisyReceiver) }
        }
    }

    var engine: NarratorEngine
        get() {
            val saved = prefs.getString("engine", null)
            val parsed = NarratorEngine.entries.firstOrNull { it.id == saved }
                ?: NarratorEngineStore.defaultEngine(context)
            return when (parsed) {
                NarratorEngine.SUPERTONIC -> if (NarratorEngineStore.isSupertonicInstalled(context)) parsed else NarratorEngineStore.defaultEngine(context)
                NarratorEngine.KOKORO -> if (NarratorEngineStore.isKokoroInstalled(context)) parsed else NarratorEngineStore.defaultEngine(context)
                NarratorEngine.AI_SERVER -> NarratorEngine.AI_SERVER
                NarratorEngine.SYSTEM -> NarratorEngine.SYSTEM
            }
        }
        set(value) { prefs.edit().putString("engine", value.id).apply() }

    var voiceId: Int
        get() = prefs.getInt("voice_id", 2) // Default: Clara (F1 - Expressive Female) on Supertonic 3
        set(value) { prefs.edit().putInt("voice_id", value).apply() }

    var speed: Float
        get() = prefs.getFloat("speed", 1.0f).coerceIn(0.75f, 2.0f)
        set(value) { prefs.edit().putFloat("speed", value.coerceIn(0.75f, 2.0f)).apply() }

    val isSpeakingOrPaused: Boolean
        get() = state == NarratorState.PLAYING || state == NarratorState.PAUSED || state == NarratorState.LOADING

    val currentVoiceLabel: String
        get() = when (engine) {
            NarratorEngine.SUPERTONIC -> NarratorEngineStore.supertonicVoices.firstOrNull { it.id == voiceId }?.name ?: "Clara (F1)"
            NarratorEngine.KOKORO -> NarratorEngineStore.kokoroVoices.firstOrNull { it.id == voiceId }?.name ?: "Bella"
            NarratorEngine.AI_SERVER -> ChapterAudiobookRenderer.loadServerConfig(context).voice.ifBlank { "AI Studio" }
            NarratorEngine.SYSTEM -> "Device"
        }

    private fun updateState(newState: NarratorState) {
        state = newState
        onStateChanged(newState)
    }

    fun startFrom(chapterText: String, visibleCharOffset: Int = 0) {
        val parsed = BookNarrationPreprocessor.segmentChapter(chapterText)
        if (parsed.isEmpty()) return
        segments = parsed
        val startIdx = parsed.indexOfFirst { it.rawEnd > visibleCharOffset }.coerceAtLeast(0)
        startAtSegment(startIdx)
    }

    fun togglePause() {
        when (state) {
            NarratorState.PLAYING -> {
                paused.set(true)
                runCatching { activeTrack?.pause() }
                if (engine == NarratorEngine.SYSTEM) systemTts?.stop()
                releaseAudioFocus()
                updateState(NarratorState.PAUSED)
            }
            NarratorState.PAUSED -> {
                paused.set(false)
                acquireAudioFocus()
                if (engine != NarratorEngine.SYSTEM) {
                    runCatching { activeTrack?.play() }
                    updateState(NarratorState.PLAYING)
                } else {
                    startAtSegment(currentIndex)
                }
            }
            else -> Unit
        }
    }

    fun skip(delta: Int) {
        if (segments.isEmpty()) return
        val target = (currentIndex + delta).coerceIn(0, segments.lastIndex)
        startAtSegment(target)
    }

    fun applySpeed(newSpeed: Float) {
        speed = newSpeed
        if (state == NarratorState.PLAYING) startAtSegment(currentIndex)
    }

    fun applyVoice(newEngine: NarratorEngine, newVoiceId: Int) {
        engine = newEngine
        voiceId = newVoiceId
        if (state == NarratorState.PLAYING || state == NarratorState.PAUSED) {
            startAtSegment(currentIndex)
        }
    }

    fun setSleepTimer(minutes: Int) {
        when {
            minutes > 0 -> {
                sleepDeadlineMs = System.currentTimeMillis() + minutes * 60_000L
                stopAtChapterEnd = false
            }
            minutes == -1 -> {
                sleepDeadlineMs = 0L
                stopAtChapterEnd = true
            }
            else -> {
                sleepDeadlineMs = 0L
                stopAtChapterEnd = false
            }
        }
    }

    fun sleepTimerLabel(): String = when {
        stopAtChapterEnd -> "End of chapter"
        sleepDeadlineMs > System.currentTimeMillis() -> {
            val mins = ((sleepDeadlineMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
            "${mins}m"
        }
        else -> "Off"
    }

    private fun startAtSegment(index: Int) {
        val gen = sessionGen.incrementAndGet()
        paused.set(false)
        currentIndex = index.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
        stopAudioTrack()
        systemTts?.stop()
        acquireAudioFocus()

        val activeEngine = engine
        if (activeEngine == NarratorEngine.SUPERTONIC || activeEngine == NarratorEngine.KOKORO) {
            startOfflineNeuralPipeline(gen, currentIndex, activeEngine)
        } else {
            startSystemTtsPipeline(gen, currentIndex)
        }
    }

    private data class SynthesizedChunk(
        val index: Int,
        val segment: NarrationSegment,
        val samples: FloatArray,
        val sampleRate: Int,
    )

    private fun startOfflineNeuralPipeline(gen: Int, startIdx: Int, activeEngine: NarratorEngine) {
        updateState(NarratorState.LOADING)
        val queue = LinkedBlockingQueue<SynthesizedChunk>(4) // 4-sentence lookahead eliminates underruns!
        val synthDone = AtomicBoolean(false)
        val localSegments = segments
        val chosenVoice = voiceId
        val chosenSpeed = speed

        synthPool.submit {
            val tts = NarratorEngineStore.getOrLoad(context, activeEngine)
            if (tts == null) {
                if (sessionGen.get() == gen) startSystemTtsPipeline(gen, startIdx)
                return@submit
            }
            try {
                for (i in startIdx until localSegments.size) {
                    if (sessionGen.get() != gen) break
                    val seg = localSegments[i]
                    val t0 = System.currentTimeMillis()
                    val audio = NarratorEngineStore.synthesize(tts, activeEngine, seg.spokenText, chosenVoice, chosenSpeed)
                    val dt = System.currentTimeMillis() - t0
                    if (i == startIdx) {
                        android.util.Log.i("InkFrameNarrator", "${activeEngine.label} first sentence (${seg.spokenText.length} chars) synthesized in ${dt}ms")
                    }
                    if (sessionGen.get() != gen) break
                    if (audio != null && audio.samples.isNotEmpty()) {
                        val chunk = SynthesizedChunk(i, seg, audio.samples, audio.sampleRate)
                        while (sessionGen.get() == gen && !queue.offer(chunk, 80, TimeUnit.MILLISECONDS)) {
                            // wait for playback consumer
                        }
                    }
                }
            } finally {
                synthDone.set(true)
            }
        }

        playPool.submit {
            var track: AudioTrack? = null
            var trackRate = 0
            try {
                while (sessionGen.get() == gen) {
                    val chunk = queue.poll(80, TimeUnit.MILLISECONDS)
                    if (chunk == null) {
                        if (synthDone.get() && queue.isEmpty()) break
                        continue
                    }
                    if (sessionGen.get() != gen) break

                    if (sleepDeadlineMs > 0L && System.currentTimeMillis() >= sleepDeadlineMs) {
                        sleepDeadlineMs = 0L
                        paused.set(true)
                        updateState(NarratorState.PAUSED)
                    }
                    while (paused.get() && sessionGen.get() == gen) Thread.sleep(40)
                    if (sessionGen.get() != gen) break

                    if (track == null || trackRate != chunk.sampleRate) {
                        track?.release()
                        track = createAudioTrack(chunk.sampleRate)
                        trackRate = chunk.sampleRate
                        activeTrack = track
                        track.play()
                    }

                    currentIndex = chunk.index
                    updateState(NarratorState.PLAYING)
                    onSegmentChanged(chunk.segment, chunk.index, localSegments.size)

                    val frameSize = (chunk.sampleRate / 50).coerceAtLeast(256)
                    var offset = 0
                    val samples = chunk.samples
                    while (offset < samples.size && sessionGen.get() == gen) {
                        while (paused.get() && sessionGen.get() == gen) Thread.sleep(35)
                        if (sessionGen.get() != gen) break
                        val count = minOf(frameSize, samples.size - offset)
                        track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                        offset += count
                    }

                    if (sessionGen.get() == gen && chunk.segment.pauseAfterMs > 0) {
                        val silenceSamples = FloatArray((chunk.sampleRate * chunk.segment.pauseAfterMs) / 1000)
                        var sOff = 0
                        while (sOff < silenceSamples.size && sessionGen.get() == gen) {
                            while (paused.get() && sessionGen.get() == gen) Thread.sleep(35)
                            if (sessionGen.get() != gen) break
                            val count = minOf(frameSize, silenceSamples.size - sOff)
                            track.write(silenceSamples, sOff, count, AudioTrack.WRITE_BLOCKING)
                            sOff += count
                        }
                    }
                }

                if (sessionGen.get() == gen) {
                    updateState(NarratorState.IDLE)
                    onSegmentChanged(null, 0, 0)
                    if (stopAtChapterEnd) stopAtChapterEnd = false else onChapterFinished()
                }
            } catch (_: InterruptedException) {
                // normal cancellation
            } finally {
                runCatching {
                    track?.pause()
                    track?.flush()
                    track?.release()
                }
                if (activeTrack === track) activeTrack = null
            }
        }
    }

    private fun createAudioTrack(sampleRate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        ).coerceAtLeast(sampleRate * 4 / 10)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun startSystemTtsPipeline(gen: Int, startIdx: Int) {
        updateState(NarratorState.LOADING)
        if (systemTts == null) {
            systemTts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    selectBestSystemVoice(systemTts)
                    systemTtsReady = true
                    if (sessionGen.get() == gen) speakSystemSegment(gen, startIdx)
                } else {
                    if (sessionGen.get() == gen) updateState(NarratorState.IDLE)
                }
            }
        } else if (systemTtsReady) {
            speakSystemSegment(gen, startIdx)
        }
    }

    private fun selectBestSystemVoice(tts: TextToSpeech?) {
        tts ?: return
        tts.language = Locale.US
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val best = voices
            .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired }
            .maxWithOrNull(compareBy<Voice> { it.quality }.thenBy { it.name.contains("neural", true) })
            ?: voices.filter { it.locale.language == "en" }.maxByOrNull { it.quality }
        if (best != null) tts.voice = best
    }

    private fun speakSystemSegment(gen: Int, idx: Int) {
        if (sessionGen.get() != gen) return
        val localSegments = segments
        if (idx !in localSegments.indices) {
            updateState(NarratorState.IDLE)
            onSegmentChanged(null, 0, 0)
            if (!stopAtChapterEnd) onChapterFinished() else stopAtChapterEnd = false
            return
        }
        val seg = localSegments[idx]
        currentIndex = idx
        val tts = systemTts ?: return
        tts.setSpeechRate(speed)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (sessionGen.get() == gen) {
                    updateState(NarratorState.PLAYING)
                    onSegmentChanged(seg, idx, localSegments.size)
                }
            }
            override fun onDone(utteranceId: String?) {
                if (sessionGen.get() == gen && !paused.get()) {
                    if (sleepDeadlineMs > 0L && System.currentTimeMillis() >= sleepDeadlineMs) {
                        sleepDeadlineMs = 0L
                        paused.set(true)
                        updateState(NarratorState.PAUSED)
                    } else {
                        speakSystemSegment(gen, idx + 1)
                    }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (sessionGen.get() == gen) updateState(NarratorState.IDLE)
            }
        })
        tts.speak(seg.spokenText, TextToSpeech.QUEUE_FLUSH, null, "ink_seg_${gen}_$idx")
    }

    private fun stopAudioTrack() {
        val track = activeTrack
        activeTrack = null
        runCatching {
            track?.pause()
            track?.flush()
            track?.release()
        }
    }

    fun stop() {
        sessionGen.incrementAndGet()
        paused.set(false)
        stopAudioTrack()
        systemTts?.stop()
        releaseAudioFocus()
        if (state != NarratorState.IDLE) updateState(NarratorState.IDLE)
        onSegmentChanged(null, 0, 0)
    }

    fun shutdown() {
        stop()
        systemTts?.shutdown()
        systemTts = null
        synthPool.shutdownNow()
        playPool.shutdownNow()
    }

    companion object {
        fun chunkText(text: String, maxLen: Int): List<String> {
            if (text.length <= maxLen) return listOf(text)
            val result = mutableListOf<String>()
            var start = 0
            while (start < text.length) {
                var end = (start + maxLen).coerceAtMost(text.length)
                if (end < text.length) {
                    val split = text.lastIndexOf('.', end).takeIf { it > start + maxLen / 2 }
                        ?: text.lastIndexOf(' ', end).takeIf { it > start + maxLen / 2 }
                    if (split != null) end = split + 1
                }
                result += text.substring(start, end).trim()
                start = end
            }
            return result.filter { it.isNotEmpty() }
        }
    }
}
