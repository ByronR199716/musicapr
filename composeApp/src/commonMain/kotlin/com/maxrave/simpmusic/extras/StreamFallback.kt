package com.maxrave.simpmusic.extras

import com.maxrave.common.ITAG
import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.common.QUALITY
import com.maxrave.common.VIDEO_QUALITY
import com.maxrave.domain.data.entities.NewFormatEntity
import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.extension.now
import com.maxrave.domain.extension.plusSeconds
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.ktorext.getEngine
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.koin.core.Koin
import org.koin.dsl.module
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "StreamFallback"

/**
 * Musica Pr: segunda vía para las canciones que YouTube le niega al reproductor normal con
 * "This video is not available" (sobre todo las marcadas como contenido para niños).
 *
 * `core` pide el audio como visionOS y YouTube no da por ahí esas canciones. Cuando se queda sin
 * enlace, aquí se pide otra vez como la app "iOS Producer", que es lo que hace yt-dlp en este caso.
 * Lo que ya suena sigue por el camino de siempre. Se envuelve la interfaz porque `core` no se toca.
 */
object StreamFallback {
    /** Llamar dentro de startKoin, justo después de cargar los módulos: el reproductor ya recibe el envoltorio. */
    fun install(koin: Koin) {
        val base = koin.get<StreamRepository>()
        koin.loadModules(listOf(module { single<StreamRepository> { FallbackStreamRepository(base, IosProducerClient()) } }))
    }
}

private class FallbackStreamRepository(
    private val base: StreamRepository,
    private val producer: IosProducerClient,
) : StreamRepository by base {
    /** Las que ya se supo que solo salen por la segunda vía: se piden directo, sin esperar los tres intentos de `core`. */
    private val onlyHere = MutableStateFlow<Set<String>>(emptySet())

    override fun getStream(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isDownloading: Boolean,
        isVideo: Boolean,
        muxed: Boolean,
        audioMimeType: String?,
        keepItag: Int?,
    ): Flow<String?> =
        flow {
            suspend fun normal(): String? =
                base.getStream(dataStoreManager, videoId, isDownloading, isVideo, muxed, audioMimeType, keepItag).lastOrNull()

            suspend fun second(): String? = resolve(dataStoreManager, videoId, isDownloading, isVideo, keepItag)

            emit(
                when {
                    muxed -> normal()
                    videoId in onlyHere.value -> second() ?: normal()
                    else -> normal() ?: if (LiveStreamRegistry.isLive(videoId)) null else second()
                },
            )
        }.flowOn(Dispatchers.IO)

    // Su formato (AAC) nunca es el que piden los ajustes; sin esto se pediría otro enlace en cada tramo.
    override suspend fun storedFormatFitsNetwork(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isVideo: Boolean,
    ): Boolean = videoId in onlyHere.value || base.storedFormatFitsNetwork(dataStoreManager, videoId, isVideo)

    override fun getExtractSource(videoId: String): String? =
        if (videoId in onlyHere.value) "iOS Producer" else base.getExtractSource(videoId)

    private suspend fun resolve(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isDownloading: Boolean,
        isVideo: Boolean,
        keepItag: Int?,
    ): String? {
        val answer = producer.player(videoId) ?: return null
        val audio = answer.pickAudio(keepItag.takeIf { !isVideo }, dataStoreManager.quality.first())
        val video =
            answer.pickVideo(
                keepItag.takeIf { isVideo }
                    ?: (if (isDownloading) dataStoreManager.videoDownloadQuality else dataStoreManager.videoQuality).first().let { label ->
                        VIDEO_QUALITY.itags.getOrNull(VIDEO_QUALITY.items.indexOf(label))
                    },
            )
        val chosen = if (isVideo) video else audio
        if (chosen == null) {
            Logger.w(TAG, "$videoId: respuesta sin ${if (isVideo) "video" else "audio"}, itags ${answer.formats.map { it.itag }}")
            return null
        }
        if (base.is403Url(chosen.url).firstOrNull() != false) {
            Logger.w(TAG, "$videoId: enlace itag ${chosen.itag} rechazado")
            return null
        }
        val codecs = CODECS.find(chosen.mimeType)
        val stored = base.getNewFormat(videoId).lastOrNull()
        base.insertNewFormat(
            NewFormatEntity(
                videoId = if (isVideo) "${MERGING_DATA_TYPE.VIDEO}$videoId" else videoId,
                itag = chosen.itag,
                mimeType = codecs?.groupValues?.get(1) ?: chosen.mimeType,
                codecs = codecs?.groupValues?.get(2) ?: chosen.mimeType,
                bitrate = chosen.bitrate,
                sampleRate = chosen.sampleRate,
                contentLength = chosen.contentLength,
                loudnessDb = answer.loudnessDb,
                lengthSeconds = answer.lengthSeconds,
                // Es una petición sin cuenta: no hay seguimiento del historial de YouTube.
                playbackTrackingVideostatsPlaybackUrl = null,
                playbackTrackingAtrUrl = null,
                playbackTrackingVideostatsWatchtimeUrl = null,
                expiredTime = now().plusSeconds(answer.expiresInSeconds),
                cpn = null,
                audioUrl = chosen.url,
                videoUrl = video?.url,
                bpm = stored?.bpm,
                musicKey = stored?.musicKey,
                keyScale = stored?.keyScale,
            ),
        )
        onlyHere.update { it + videoId }
        Logger.i(TAG, "$videoId: iOS Producer, itag ${chosen.itag}, expira en ${answer.expiresInSeconds}s")
        return "${chosen.url}&range=0-${chosen.contentLength ?: 10_000_000}"
    }

    private companion object {
        val CODECS = Regex("""([^;]+);\s*codecs=["']([^"']+)["']""")
    }
}

internal class ProducerFormat(
    val itag: Int,
    val url: String,
    val mimeType: String,
    val bitrate: Int?,
    val sampleRate: Int?,
    val contentLength: Long?,
    val isOriginalTrack: Boolean,
)

internal class ProducerAnswer(
    val formats: List<ProducerFormat>,
    val expiresInSeconds: Long,
    val lengthSeconds: Int?,
    val loudnessDb: Float?,
) {
    /** Solo da AAC: 141 (256 kbps), 140 (128) o 139 (48). [keepItag] manda si ya hay parte de la canción guardada. */
    fun pickAudio(
        keepItag: Int?,
        qualityLabel: String?,
    ): ProducerFormat? {
        val audio = formats.filter { it.mimeType.startsWith("audio/mp4") }.sortedByDescending { it.isOriginalTrack }
        if (keepItag != null) audio.find { it.itag == keepItag }?.let { return it }
        val order =
            when (QUALITY.itagOf(qualityLabel)) {
                ITAG.AUDIO_OPUS_HIGH, ITAG.AUDIO_AAC_HIGH -> listOf(ITAG.AUDIO_AAC_HIGH, ITAG.AUDIO_AAC_MEDIUM, ITAG.AUDIO_AAC_LOW)
                else -> listOf(ITAG.AUDIO_AAC_MEDIUM, ITAG.AUDIO_AAC_LOW, ITAG.AUDIO_AAC_HIGH)
            }
        return order.firstNotNullOfOrNull { itag -> audio.find { it.itag == itag } } ?: audio.firstOrNull()
    }

    fun pickVideo(wantedItag: Int?): ProducerFormat? {
        val video = formats.filter { it.mimeType.startsWith("video/mp4") }
        return listOfNotNull(wantedItag, ITAG.VIDEO_720P, ITAG.VIDEO_360P)
            .firstNotNullOfOrNull { itag -> video.find { it.itag == itag } } ?: video.firstOrNull()
    }
}

/** La petición de yt-dlp para `ios_producer` (yt_dlp/extractor/youtube/_base.py, 2026-12). */
private class IosProducerClient {
    private val client by lazy {
        HttpClient(getEngine()) {
            expectSuccess = false
            install(HttpTimeout) { requestTimeoutMillis = 10_000 }
        }
    }
    private val visitorData = MutableStateFlow<String?>(null)

    suspend fun player(videoId: String): ProducerAnswer? =
        try {
            val visitor = visitorData.value ?: fetchVisitorData().also { visitorData.value = it }
            val json =
                post("player", visitor) {
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
            val status = json.obj("playabilityStatus")
            if (status?.str("status") != "OK") {
                Logger.w(TAG, "$videoId: ${status?.str("status")} ${status?.str("reason").orEmpty()}")
                visitorData.value = null
                null
            } else {
                parseProducerAnswer(json)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "$videoId: ${e::class.simpleName} ${e.message}")
            null
        }

    private suspend fun fetchVisitorData(): String? = post("visitor_id", null) {}.obj("responseContext")?.str("visitorData")

    private suspend fun post(
        endpoint: String,
        visitor: String?,
        body: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val payload =
            buildJsonObject {
                putJsonObject("context") {
                    putJsonObject("client") {
                        put("clientName", "IOS_PRODUCER")
                        put("clientVersion", VERSION)
                        put("deviceMake", "Apple")
                        put("deviceModel", "iPhone16,2")
                        put("userAgent", USER_AGENT)
                        put("osName", "iPhone")
                        put("osVersion", "18.3.2.22D82")
                        put("hl", "en")
                        put("gl", "US")
                        if (visitor != null) put("visitorData", visitor)
                    }
                }
                body()
            }
        val response =
            client.post("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false") {
                header("User-Agent", USER_AGENT)
                header("X-YouTube-Client-Name", "92")
                header("X-YouTube-Client-Version", VERSION)
                header("Origin", "https://www.youtube.com")
                if (visitor != null) header("X-Goog-Visitor-Id", visitor)
                setBody(TextContent(payload.toString(), ContentType.Application.Json))
            }
        if (!response.status.isSuccess()) error("$endpoint HTTP ${response.status.value}")
        return Json.parseToJsonElement(response.bodyAsText()) as JsonObject
    }

    private companion object {
        const val VERSION = "0.147.945"
        const val USER_AGENT = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    }
}

internal fun parseProducerAnswer(json: JsonObject): ProducerAnswer {
    val data = json.obj("streamingData")
    val formats =
        (data?.get("adaptiveFormats") as? JsonArray).orEmpty().mapNotNull { element ->
            val format = element as? JsonObject ?: return@mapNotNull null
            ProducerFormat(
                itag = format.str("itag")?.toIntOrNull() ?: return@mapNotNull null,
                url = format.str("url") ?: return@mapNotNull null,
                mimeType = format.str("mimeType").orEmpty(),
                bitrate = format.str("bitrate")?.toIntOrNull(),
                sampleRate = format.str("audioSampleRate")?.toIntOrNull(),
                contentLength = format.str("contentLength")?.toLongOrNull(),
                // Con varios idiomas, el original va antes que los doblajes.
                isOriginalTrack = format.obj("audioTrack")?.str("audioIsDefault") != "false",
            )
        }
    return ProducerAnswer(
        formats = formats,
        expiresInSeconds = data?.str("expiresInSeconds")?.toLongOrNull() ?: 0L,
        lengthSeconds = json.obj("videoDetails")?.str("lengthSeconds")?.toIntOrNull(),
        loudnessDb = json.obj("playerConfig")?.obj("audioConfig")?.str("loudnessDb")?.toFloatOrNull(),
    )
}

private fun JsonElement.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject

/** Textos y números por igual: YouTube manda unos números como texto y otros no. */
private fun JsonObject.str(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
