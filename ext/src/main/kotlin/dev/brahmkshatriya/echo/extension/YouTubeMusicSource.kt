package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.Settings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * YouTube Music lyrics come from the trailered lyrics page of a specific video, so the
 * provider is keyed by YouTube video id. Echo tracks only carry the music extension's own id;
 * this extension uses `extras["videoId"]` when the music extension supplies it, and reports
 * no candidates otherwise (never a wrong match).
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
        val next = innertube("next", buildJsonObject {
            put("videoId", videoId)
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB_REMIX"); put("clientVersion", "1.20240101.01.00") } }
        })
        val browseId = findString(next, "browseId", "MUSIC_PAGE_TYPE_TRACK_LYRICS")
            ?: findBrowseIdForLyrics(next)
            ?: throw LyricsException("This video has no YouTube Music lyrics page")

        throttle.await()
        val browse = innertube("browse", buildJsonObject {
            put("browseId", browseId)
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB_REMIX"); put("clientVersion", "1.20240101.01.00") } }
        })

        val timed = findValue(browse, "timedLyricsData") as? JsonArray
        if (timed != null) {
            val text = timed.joinToString("\n") { (it as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() }
            val lines = Lrc.parse(text)
            if (lines.isNotEmpty()) return lyrics.copy(lyrics = timed(lines, false))
        }
        val plainText = findValue(browse, "lyrics")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        if (!plainText.isNullOrBlank()) {
            val lines = Lrc.parsePlain(plainText)
            if (lines.isNotEmpty()) return lyrics.copy(lyrics = plain(lines.joinToString("\n")))
        }
        throw LyricsException("YouTube Music returned no lyrics for this video")
    }

    private suspend fun innertube(path: String, payload: JsonObject): JsonElement {
        val body = Http.postJson(
            "https://music.youtube.com/youtubei/v1/$path?prettyPrint=false",
            payload.toString(),
            mapOf("Origin" to "https://music.youtube.com", "Referer" to "https://music.youtube.com/"),
        )
        return Http.json(body)
    }

    private fun videoId(track: Track): String? {
        val fromExtras = track.extras["videoId"]?.takeIf { it.matches(VIDEO_ID) }
        if (fromExtras != null) return fromExtras
        return track.id.takeIf { it.matches(VIDEO_ID) }
    }

    private fun findBrowseIdForLyrics(root: JsonElement): String? {
        val tabs = findValue(root, "tabs") as? JsonArray ?: return null
        for (tab in tabs) {
            val pageType = findValue(tab, "pageType")?.toString().orEmpty()
            if (pageType.contains("MUSIC_PAGE_TYPE_TRACK_LYRICS")) {
                return findValue(tab, "browseId")?.toString()?.trim('"')
            }
        }
        return null
    }

    private fun findString(root: JsonElement, key: String, needle: String): String? {
        val value = findValue(root, key)?.toString()?.trim('"') ?: return null
        return value.takeIf { needle.isEmpty() || it.isNotEmpty() }
    }

    companion object {
        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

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
