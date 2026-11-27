package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.models.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveApiTest {

    @Test
    fun loadsLyricsForAVideo() = runBlocking {
        assumeTrue(System.getProperty("echo.live") == "1")
        val track = Track(
            id = "dQw4w9WgXcQ",
            title = "Never Gonna Give You Up",
            artists = listOf(Artist("1", "Rick Astley")),
            duration = 213000L,
            extras = mapOf("videoId" to "dQw4w9WgXcQ"),
        )
        val source = YouTubeMusicSource()
        val candidates = source.search(track, null)
        assertTrue("no candidates returned", candidates.isNotEmpty())
        val loaded = source.load(candidates.first(), null)
        val lyric = loaded.lyrics
        assertNotNull("no lyrics loaded", lyric)
        when (lyric) {
            is Lyrics.Simple -> {
                assertTrue("empty plain lyrics", lyric.text.isNotBlank())
                println("live: ytmusic plain lines=${lyric.text.lines().size}")
            }

            is Lyrics.Timed -> {
                assertTrue("empty timed lyrics", lyric.list.isNotEmpty())
                println("live: ytmusic timed lines=${lyric.list.size}")
            }

            else -> println("live: ytmusic ${lyric?.javaClass?.simpleName}")
        }
    }
}
