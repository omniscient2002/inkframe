package dev.inkframe

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

internal data class AiServerConfig(
    val mode: String, // "none", "openai", "gemini"
    val baseUrl: String, // e.g. http://192.168.1.10:8880/v1/audio/speech (Orpheus / Chatterbox / Kokoro-FastAPI / OpenAI)
    val apiKey: String,
    val model: String,
    val voice: String,
)

/**
 * Full-Chapter Batch-to-Audiobook Renderer.
 *
 * Converts an entire EPUB chapter (via BookNarrationPreprocessor) into a single
 * gapless, seekable, permanently cached audio file (.wav or .mp3) using:
 *  - On-device Supertonic 3 (MIT, lightning-fast offline)
 *  - On-device Kokoro-82M (Apache 2.0, offline)
 *  - Custom Open-Source / Cloud AI Server (Orpheus-3B, Chatterbox, Kokoro-FastAPI, OpenAI /v1/audio/speech)
 *  - Google Gemini Native TTS (gemini-2.5-flash-preview-tts with Audiobook Director prompting)
 */
internal object ChapterAudiobookRenderer {
    private const val PREFS = "inkframe-audiobook-server"

    fun loadServerConfig(context: Context): AiServerConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AiServerConfig(
            mode = p.getString("mode", "none") ?: "none",
            baseUrl = p.getString("base_url", "https://api.openai.com/v1/audio/speech") ?: "",
            apiKey = p.getString("api_key", "") ?: "",
            model = p.getString("model", "gpt-4o-mini-tts") ?: "gpt-4o-mini-tts",
            voice = p.getString("voice", "Kore") ?: "Kore",
        )
    }

    fun saveServerConfig(context: Context, cfg: AiServerConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("mode", cfg.mode)
            .putString("base_url", cfg.baseUrl.trim())
            .putString("api_key", cfg.apiKey.trim())
            .putString("model", cfg.model.trim())
            .putString("voice", cfg.voice.trim())
            .apply()
    }

    fun cacheDir(context: Context): File =
        File(context.filesDir, "audiobook_chapters").apply { mkdirs() }

    fun cacheKey(chapterText: String, engineTag: String, voiceTag: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(engineTag.toByteArray())
        md.update(0)
        md.update(voiceTag.toByteArray())
        md.update(0)
        md.update(chapterText.toByteArray())
        return md.digest().take(12).joinToString("") { "%02x".format(it) }
    }

    fun findCachedChapter(context: Context, chapterText: String, engineTag: String, voiceTag: String): File? {
        val key = cacheKey(chapterText, engineTag, voiceTag)
        val dir = cacheDir(context)
        val wav = File(dir, "$key.wav")
        if (wav.isFile && wav.length() > 44) return wav
        val mp3 = File(dir, "$key.mp3")
        if (mp3.isFile && mp3.length() > 100) return mp3
        return null
    }

    /**
     * Groups normalized sentences into scene-sized batches (~maxChars) at natural
     * sentence/paragraph boundaries for efficient cloud/AI chapter batching.
     */
    fun buildSceneBatches(chapterText: String, maxChars: Int = 2200): List<String> {
        val segments = BookNarrationPreprocessor.segmentChapter(chapterText)
        if (segments.isEmpty()) return emptyList()
        val batches = mutableListOf<String>()
        val cur = StringBuilder()
        for (seg in segments) {
            val piece = seg.spokenText
            if (piece.isBlank()) continue
            if (cur.isNotEmpty() && cur.length + piece.length + 2 > maxChars) {
                batches += cur.toString().trim()
                cur.clear()
            }
            if (cur.isNotEmpty()) cur.append(if (seg.isHeading) "\n\n" else " ")
            cur.append(piece)
            if (seg.isHeading) cur.append("\n\n")
        }
        if (cur.isNotBlank()) batches += cur.toString().trim()
        return batches
    }

    /**
     * Writes a standard 16-bit mono PCM WAV header (44 bytes).
     */
    fun buildWavHeader(pcmDataBytes: Int, sampleRate: Int, channels: Int = 1, bitsPerSample: Int = 16): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalSize = 36 + pcmDataBytes
        val out = ByteArray(44)
        fun putAscii(off: Int, s: String) { for (i in s.indices) out[off + i] = s[i].code.toByte() }
        fun putIntLE(off: Int, v: Int) {
            out[off] = (v and 0xff).toByte()
            out[off + 1] = ((v ushr 8) and 0xff).toByte()
            out[off + 2] = ((v ushr 16) and 0xff).toByte()
            out[off + 3] = ((v ushr 24) and 0xff).toByte()
        }
        fun putShortLE(off: Int, v: Int) {
            out[off] = (v and 0xff).toByte()
            out[off + 1] = ((v ushr 8) and 0xff).toByte()
        }
        putAscii(0, "RIFF")
        putIntLE(4, totalSize)
        putAscii(8, "WAVE")
        putAscii(12, "fmt ")
        putIntLE(16, 16)
        putShortLE(20, 1) // PCM
        putShortLE(22, channels)
        putIntLE(24, sampleRate)
        putIntLE(28, byteRate)
        putShortLE(32, blockAlign)
        putShortLE(34, bitsPerSample)
        putAscii(36, "data")
        putIntLE(40, pcmDataBytes)
        return out
    }

    fun floatSamplesToPcm16LE(samples: FloatArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        var j = 0
        for (sample in samples) {
            val clamped = sample.coerceIn(-1.0f, 1.0f)
            val s16 = (clamped * 32767.0f).toInt()
            bytes[j++] = (s16 and 0xff).toByte()
            bytes[j++] = ((s16 ushr 8) and 0xff).toByte()
        }
        return bytes
    }

    /**
     * Renders an entire chapter into a cached, gapless, seekable audio file.
     * Supports on-device Supertonic 3, on-device Kokoro-82M, Gemini Native TTS,
     * and OpenAI-compatible servers (Orpheus-3B, Chatterbox, Kokoro-FastAPI, OpenAI).
     */
    fun renderChapter(
        context: Context,
        chapterText: String,
        engine: NarratorEngine,
        voiceId: Int,
        cancelled: AtomicBoolean,
        onProgress: (done: Int, total: Int, label: String) -> Unit,
    ): File? {
        val server = loadServerConfig(context)
        if (engine == NarratorEngine.AI_SERVER && server.mode == "gemini" && server.apiKey.isNotBlank()) {
            return renderViaGemini(context, chapterText, server, cancelled, onProgress)
        }
        if (engine == NarratorEngine.AI_SERVER && server.mode == "openai" && server.baseUrl.isNotBlank()) {
            return renderViaOpenAiCompatible(context, chapterText, server, cancelled, onProgress)
        }
        return renderOfflineNeural(context, chapterText, engine, voiceId, cancelled, onProgress)
    }

    private fun renderOfflineNeural(
        context: Context,
        chapterText: String,
        engine: NarratorEngine,
        voiceId: Int,
        cancelled: AtomicBoolean,
        onProgress: (Int, Int, String) -> Unit,
    ): File? {
        val segments = BookNarrationPreprocessor.segmentChapter(chapterText)
        if (segments.isEmpty()) return null

        val key = cacheKey(chapterText, engine.id, voiceId.toString())
        val finalFile = File(cacheDir(context), "$key.wav")
        if (finalFile.isFile && finalFile.length() > 44) return finalFile

        onProgress(0, segments.size, "Loading ${engine.label}…")
        val tts = NarratorEngineStore.getOrLoad(context, engine) ?: return null

        val tmpFile = File(cacheDir(context), "$key.tmp")
        var sampleRate = 24000
        var totalPcmBytes = 0

        try {
            BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { out ->
                // Reserve 44-byte WAV header
                out.write(ByteArray(44))
                segments.forEachIndexed { idx, seg ->
                    if (cancelled.get()) return null
                    onProgress(idx, segments.size, "Rendering ${idx + 1}/${segments.size}…")
                    val audio = NarratorEngineStore.synthesize(tts, engine, seg.spokenText, voiceId, 1.0f)
                    if (audio != null && audio.samples.isNotEmpty()) {
                        sampleRate = audio.sampleRate
                        val pcm = floatSamplesToPcm16LE(audio.samples)
                        out.write(pcm)
                        totalPcmBytes += pcm.size

                        // Natural audiobook pause silence
                        if (seg.pauseAfterMs > 0) {
                            val silenceBytes = (sampleRate * seg.pauseAfterMs / 1000) * 2
                            if (silenceBytes > 0) {
                                out.write(ByteArray(silenceBytes))
                                totalPcmBytes += silenceBytes
                            }
                        }
                    }
                }
            }
            if (cancelled.get() || totalPcmBytes <= 0) {
                tmpFile.delete()
                return null
            }
            // Patch WAV header with exact PCM byte length & sample rate
            RandomAccessFile(tmpFile, "rw").use { raf ->
                raf.seek(0)
                raf.write(buildWavHeader(totalPcmBytes, sampleRate))
            }
            if (finalFile.exists()) finalFile.delete()
            tmpFile.renameTo(finalFile)
            onProgress(segments.size, segments.size, "Ready!")
            return finalFile
        } catch (e: Exception) {
            android.util.Log.e("InkFrameAudiobook", "Offline chapter render failed", e)
            tmpFile.delete()
            return null
        }
    }

    /**
     * Full-chapter scene batching via Google Gemini Native TTS (`gemini-2.5-flash-preview-tts`).
     * Sends literary director instructions so Gemini acts out the prose with Audible-grade warmth.
     */
    private fun renderViaGemini(
        context: Context,
        chapterText: String,
        cfg: AiServerConfig,
        cancelled: AtomicBoolean,
        onProgress: (Int, Int, String) -> Unit,
    ): File? {
        val batches = buildSceneBatches(chapterText, maxChars = 2400)
        if (batches.isEmpty()) return null

        val key = cacheKey(chapterText, "gemini-${cfg.model}", cfg.voice)
        val finalFile = File(cacheDir(context), "$key.wav")
        if (finalFile.isFile && finalFile.length() > 44) return finalFile

        val tmpFile = File(cacheDir(context), "$key.tmp")
        var totalPcmBytes = 0
        val sampleRate = 24000 // Gemini native TTS returns 24 kHz 16-bit mono PCM

        try {
            BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { out ->
                out.write(ByteArray(44))
                val modelName = cfg.model.ifBlank { "gemini-2.5-flash-preview-tts" }
                val voiceName = cfg.voice.ifBlank { "Kore" }
                batches.forEachIndexed { idx, scene ->
                    if (cancelled.get()) return null
                    onProgress(idx, batches.size, "AI Narrating scene ${idx + 1}/${batches.size}…")
                    val prompt = "Read this book passage aloud like a warm, expressive, award-winning audiobook narrator. " +
                        "Pronounce Roman numerals naturally, pause briefly after chapter headings, and bring dialogue to life:\n\n$scene"
                    val body = JSONObject().apply {
                        put("contents", JSONArray().put(JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                        }))
                        put("generationConfig", JSONObject().apply {
                            put("responseModalities", JSONArray().put("AUDIO"))
                            put("speechConfig", JSONObject().apply {
                                put("voiceConfig", JSONObject().apply {
                                    put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName))
                                })
                            })
                        })
                    }
                    val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=${cfg.apiKey}")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 20_000
                        readTimeout = 120_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                    }
                    conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                    if (conn.responseCode !in 200..299) {
                        val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull()
                        android.util.Log.e("InkFrameAudiobook", "Gemini TTS HTTP ${conn.responseCode}: $err")
                        throw IllegalStateException("Gemini HTTP ${conn.responseCode}")
                    }
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    val b64 = json.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getJSONObject("inlineData")
                        .getString("data")
                    val pcm = Base64.decode(b64, Base64.DEFAULT)
                    out.write(pcm)
                    totalPcmBytes += pcm.size
                    // Small scene pause (350ms)
                    val pauseBytes = (sampleRate * 350 / 1000) * 2
                    out.write(ByteArray(pauseBytes))
                    totalPcmBytes += pauseBytes
                }
            }
            if (cancelled.get() || totalPcmBytes <= 0) {
                tmpFile.delete()
                return null
            }
            RandomAccessFile(tmpFile, "rw").use { raf ->
                raf.seek(0)
                raf.write(buildWavHeader(totalPcmBytes, sampleRate))
            }
            if (finalFile.exists()) finalFile.delete()
            tmpFile.renameTo(finalFile)
            onProgress(batches.size, batches.size, "Ready!")
            return finalFile
        } catch (e: Exception) {
            android.util.Log.e("InkFrameAudiobook", "Gemini chapter render failed", e)
            tmpFile.delete()
            return null
        }
    }

    /**
     * OpenAI `/v1/audio/speech` compatible batch renderer.
     * Works with OpenAI (`gpt-4o-mini-tts`), self-hosted **Orpheus-3B**, **Chatterbox**,
     * **Kokoro-FastAPI**, **OpenedAI-Speech**, and **LocalAI**.
     */
    private fun renderViaOpenAiCompatible(
        context: Context,
        chapterText: String,
        cfg: AiServerConfig,
        cancelled: AtomicBoolean,
        onProgress: (Int, Int, String) -> Unit,
    ): File? {
        val batches = buildSceneBatches(chapterText, maxChars = 2400)
        if (batches.isEmpty()) return null

        val key = cacheKey(chapterText, "oai-${cfg.baseUrl}-${cfg.model}", cfg.voice)
        val finalFile = File(cacheDir(context), "$key.mp3")
        if (finalFile.isFile && finalFile.length() > 100) return finalFile

        val tmpFile = File(cacheDir(context), "$key.tmp")
        try {
            BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { out ->
                batches.forEachIndexed { idx, scene ->
                    if (cancelled.get()) return null
                    onProgress(idx, batches.size, "Server narrating scene ${idx + 1}/${batches.size}…")
                    val body = JSONObject().apply {
                        put("model", cfg.model.ifBlank { "gpt-4o-mini-tts" })
                        put("voice", cfg.voice.ifBlank { "coral" })
                        put("input", scene)
                        put("response_format", "mp3")
                        put("instructions", "Narrate like a warm, natural human audiobook voice actor with clear literary pacing.")
                    }
                    val conn = (URL(cfg.baseUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 20_000
                        readTimeout = 120_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        if (cfg.apiKey.isNotBlank()) {
                            setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")
                        }
                    }
                    conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                    if (conn.responseCode !in 200..299) {
                        throw IllegalStateException("AI Server HTTP ${conn.responseCode}")
                    }
                    val buf = ByteArrayOutputStream()
                    conn.inputStream.copyTo(buf)
                    out.write(buf.toByteArray())
                }
            }
            if (cancelled.get() || tmpFile.length() < 100) {
                tmpFile.delete()
                return null
            }
            if (finalFile.exists()) finalFile.delete()
            tmpFile.renameTo(finalFile)
            onProgress(batches.size, batches.size, "Ready!")
            return finalFile
        } catch (e: Exception) {
            android.util.Log.e("InkFrameAudiobook", "OpenAI-compat chapter render failed", e)
            tmpFile.delete()
            return null
        }
    }
}
