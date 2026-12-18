package de.tomkainz.sonoslive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScenesTest {

    private val main = Speaker("Wohnzimmer \"groß\"", "192.168.1.2", "RINCON_1", "Sonos Arc")
    private val cast = Speaker("Küche", "192.168.1.3", "cast-1", "Nest", SpeakerProtocol.CAST, "8009", "x")
    private val scene = Scene(
        "1", "Abend & Ruhe", main, listOf(cast), mapOf("RINCON_1" to 12, "cast-1" to 30),
        List(10) { it / 2.0 }, SceneSource.PHONE, "com.spotify.music", 45
    )

    @Test
    fun `what was saved comes back`() {
        val plain = Scene("2", "Nur so", main)
        assertEquals(listOf(scene, plain), Scenes.decode(Scenes.encode(listOf(scene, plain))))
    }

    @Test
    fun `equalizer off and equalizer left alone are two things`() {
        assertEquals(emptyList<Double>(), Scenes.decode(Scenes.encode(listOf(scene.copy(bands = emptyList())))).single().bands)
        assertNull(Scenes.decode(Scenes.encode(listOf(scene.copy(bands = null)))).single().bands)
    }

    @Test
    fun `one broken scene does not take the others with it`() {
        val text = Scenes.encode(listOf(scene)).dropLast(1) + ",{\"id\":\"3\",\"name\":\"x\"},7]"
        assertEquals(listOf(scene), Scenes.decode(text))
        assertTrue(Scenes.decode("{nonsense").isEmpty())
        assertTrue(Scenes.decode(null).isEmpty())
    }

    @Test
    fun `what a later version wrote is taken as far as it goes`() {
        val text = Scenes.encode(listOf(scene)).replace("\"PHONE\"", "\"RADIO\"").replace("\"sleep\":45", "\"sleep\":-3").replace("\"RINCON_1\":12", "\"RINCON_1\":900")
        val read = Scenes.decode(text).single()
        assertEquals(SceneSource.NOTHING, read.source)
        assertNull(read.sleep)
        assertEquals(100, read.volumes["RINCON_1"])
    }
}
