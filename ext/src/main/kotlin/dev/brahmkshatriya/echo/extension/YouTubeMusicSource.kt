package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.Settings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * YouTube Music lyrics come from the lyrics page of a specific video, so the provider is keyed
 * by YouTube video id. Echo tracks only carry the music extension's own id; this extension uses
 * `extras["videoId"]` when the music extension supplies it, and reports no candidates otherwise
 * (never a wrong match).
 *
 * The lyrics tab is discovered through Innertube: `next` is asked for the watch-next tabs with a
 * playlist id, and only the tab whose page type is MUSIC_PAGE_TYPE_TRACK_LYRICS is used. The
 * lyrics themselves are only rendered for the ANDROID_MUSIC client; WEB_REMIX returns the
 * "source" shelf without the lines.
 */
internal class YouTubeMusicSource : LyricsSource {

    private val throttle = Throttle(500)

    override suspend fun search(track: Track, settings: Settings?): List<Lyrics> {
        val videoId = videoId(track) ?: return emptyList()
        return listOf(
            Lyrics(
                id = "ytmusic:$videoId",
                title = track.title,
                subtitle = "YouTube Music • video $videoId",
                lyrics = null,
                extras = mapOf("videoId" to videoId),
            ),
        )
    }

    override suspend fun load(lyrics: Lyrics, settings: Settings?): Lyrics {
        val videoId = lyrics.extras["videoId"]
            ?: throw LyricsException("YouTube Music candidate is missing its video id")
        throttle.await()
        val browseId = lyricsBrowseId(videoId)
            ?: throw LyricsException("This video has no YouTube Music lyrics page")
        throttle.await()
        val lines = fetchLyrics(browseId)
        if (lines.isEmpty()) throw LyricsException("YouTube Music returned no lyrics for this video")
        return lyrics.copy(lyrics = plain(lines.joinToString("\n")))
    }

    /** The browse id of the video's lyrics tab, or null when it has none. */
    private suspend fun lyricsBrowseId(videoId: String): String? {
        val next = innertube(
            "next",
            buildJsonObject {
                put("videoId", videoId)
                put("playlistId", "RDAMVM$videoId")
                put("context", context("WEB_REMIX", WEB_REMIX_VERSION))
            },
            WEB_REMIX_VERSION,
        )
        val tabs = mutableListOf<JsonObject>()
        collect(next, "tabRenderer", tabs)
        for (tab in tabs) {
            val pageType = (findValue(tab, "pageType") as? JsonPrimitive)?.contentOrNull
            if (pageType != MUSIC_PAGE_TYPE_TRACK_LYRICS) continue
            val browseId = (findValue(tab, "browseId") as? JsonPrimitive)?.contentOrNull
            if (!browseId.isNullOrBlank()) return browseId
        }
        return null
    }

    /** The lyric lines of a lyrics page, in order. */
    private suspend fun fetchLyrics(browseId: String): List<String> {
        val browse = innertube(
            "browse",
            buildJsonObject {
                put("browseId", browseId)
                put("context", context("ANDROID_MUSIC", ANDROID_MUSIC_VERSION))
            },
            ANDROID_MUSIC_VERSION,
        )
        val timed = findValue(browse, "timedLyricsData") as? JsonArray ?: return emptyList()
        val lyrics = findValue(browse, "lyrics") as? JsonPrimitive
        val lines = timed.mapNotNull { entry ->
            when (entry) {
                is JsonObject -> entry["lyricLine"]?.let { (it as? JsonPrimitive)?.contentOrNull }
                    ?: entry["text"]?.let { (it as? JsonPrimitive)?.contentOrNull }

                is JsonPrimitive -> entry.contentOrNull
                else -> null
            }
        }.map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isNotEmpty()) return lines
        return lyrics?.contentOrNull?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    }

    private fun context(clientName: String, clientVersion: String): JsonObject = buildJsonObject {
        putJsonObject("client") {
            put("clientName", clientName)
            put("clientVersion", clientVersion)
            put("hl", "en")
        }
        putJsonObject("user") {}
    }

    private suspend fun innertube(path: String, payload: JsonObject, clientVersion: String): JsonElement {
        val body = Http.postJson(
            "https://music.youtube.com/youtubei/v1/$path?key=$INNERTUBE_KEY&alt=json",
            payload.toString(),
            mapOf(
                "Origin" to "https://music.youtube.com",
                "Referer" to "https://music.youtube.com/",
                "X-YouTube-Client-Version" to clientVersion,
                "Accept" to "*/*",
                "Cookie" to "SOCS=CAI",
            ),
        )
        return Http.json(body)
    }

    private fun videoId(track: Track): String? {
        val fromExtras = track.extras["videoId"]?.takeIf { it.matches(VIDEO_ID) }
        if (fromExtras != null) return fromExtras
        return track.id.takeIf { it.matches(VIDEO_ID) }
    }

    /** Every value stored under [key] that is a JSON object, at any depth. */
    private fun collect(root: JsonElement, key: String, out: MutableList<JsonObject>) {
        when (root) {
            is JsonObject -> {
                (root[key] as? JsonObject)?.let { out += it }
                root.values.forEach { collect(it, key, out) }
            }

            is JsonArray -> root.forEach { collect(it, key, out) }
            else -> Unit
        }
    }

    companion object {
        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
        private const val INNERTUBE_KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"
        private const val WEB_REMIX_VERSION = "1.20260914.01.00"
        private const val ANDROID_MUSIC_VERSION = "7.21.50"
        private const val MUSIC_PAGE_TYPE_TRACK_LYRICS = "MUSIC_PAGE_TYPE_TRACK_LYRICS"

        fun settings(): List<Setting> = emptyList()
    }
}

/** Depth first search for the first value stored under [key] anywhere in the document. */
internal fun findValue(root: JsonElement, key: String): JsonElement? {
    return when (root) {
        is JsonObject -> {
            root[key] ?: root.values.firstNotNullOfOrNull { findValue(it, key) }
        }

        is JsonArray -> root.firstNotNullOfOrNull { findValue(it, key) }
        else -> null
    }
}
