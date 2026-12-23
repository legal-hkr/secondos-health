package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.media.PlaybackInfo

class PlaybackInfoTest {
    private fun info(playing: Boolean, position: Long, duration: Long, speed: Float = 1f) = PlaybackInfo(
        fromPhone = true, phoneAway = false, appName = null, appIcon = null, title = null, artist = null, cover = null, playing = playing, buffering = false,
        position = position, positionAt = 1_000, speed = speed, duration = duration, canPlay = true, canPause = true, canPrevious = true, canNext = true, volume = 0, volumeMax = 0,
    )

    @Test
    fun `counts on while it plays, by its speed`() {
        assertEquals(15_000, info(playing = true, position = 10_000, duration = 60_000).positionAt(6_000))
        assertEquals(20_000, info(playing = true, position = 10_000, duration = 60_000, speed = 2f).positionAt(6_000))
    }

    @Test
    fun `stands still while it is paused`() = assertEquals(10_000, info(playing = false, position = 10_000, duration = 60_000).positionAt(6_000))

    @Test
    fun `stays within the length`() {
        assertEquals(60_000, info(playing = true, position = 58_000, duration = 60_000).positionAt(9_000))
        // The clock of the frame before the state came
        assertEquals(0, info(playing = true, position = 200, duration = 60_000).positionAt(0))
    }

    @Test
    fun `a stream without a length counts on`() = assertEquals(65_000, info(playing = true, position = 58_000, duration = 0).positionAt(8_000))
}
