package de.tomkainz.sonoslive

import de.tomkainz.sonoslive.sound.FilterKind
import de.tomkainz.sonoslive.sound.FilterSpec
import de.tomkainz.sonoslive.sound.SoundSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SonosHomeTest {

    /** As a Play:1 answers, shortened to what is read; names and addresses made up. */
    private val oneRoom = """<ZoneGroupState><ZoneGroups><ZoneGroup Coordinator="RINCON_000E5811223301400" ID="RINCON_000E5811223301400:100000001"><ZoneGroupMember UUID="RINCON_000E5811223301400" Location="http://192.168.1.32:1400/xml/device_description.xml" ZoneName="Bedroom" Icon="" Configuration="1" SoftwareVersion="86.11-82170" IdleState="0" MoreInfo="TargetRoomName:Bedroom"/></ZoneGroup></ZoneGroups><VanishedDevices></VanishedDevices></ZoneGroupState>"""

    /** A soundbar with Sub and surrounds leading the kitchen, and a stereo pair on its own. */
    private val home = """<ZoneGroupState><ZoneGroups>
        <ZoneGroup Coordinator="RINCON_BAR" ID="RINCON_BAR:1">
          <ZoneGroupMember UUID="RINCON_BAR" Location="http://10.0.0.5:1400/xml/device_description.xml" ZoneName="Wohnzimmer" HTSatChanMapSet="RINCON_BAR:LF,RF;RINCON_SUB:SW;RINCON_LS:LR;RINCON_RS:RR">
            <Satellite UUID="RINCON_SUB" Location="http://10.0.0.6:1400/xml/device_description.xml" ZoneName="Wohnzimmer" Invisible="1"/>
            <Satellite UUID="RINCON_LS" Location="http://10.0.0.7:1400/xml/device_description.xml" ZoneName="Wohnzimmer" Invisible="1"/>
          </ZoneGroupMember>
          <ZoneGroupMember UUID="RINCON_KITCHEN" Location="http://10.0.0.8:1400/xml/device_description.xml" ZoneName="Küche &amp; Bar"/>
        </ZoneGroup>
        <ZoneGroup Coordinator="RINCON_LEFT" ID="RINCON_LEFT:7">
          <ZoneGroupMember UUID="RINCON_LEFT" Location="http://10.0.0.9:1400/xml/device_description.xml" ZoneName="Bad" ChannelMapSet="RINCON_LEFT:LF,LF;RINCON_RIGHT:RF,RF"/>
          <ZoneGroupMember UUID="RINCON_RIGHT" Location="http://10.0.0.10:1400/xml/device_description.xml" ZoneName="Bad" ChannelMapSet="RINCON_LEFT:LF,LF;RINCON_RIGHT:RF,RF" Invisible="1"/>
        </ZoneGroup>
      </ZoneGroups></ZoneGroupState>"""

    @Test
    fun aSingleRoomLeadsItself() {
        val rooms = SonosXml.rooms(oneRoom)
        assertEquals(1, rooms.size)
        val room = rooms[0]
        assertEquals("Bedroom", room.name)
        assertEquals("192.168.1.32", room.ip)
        assertTrue(room.leads)
        assertFalse(room.hasSub || room.hasSurrounds)
    }

    @Test
    fun groupsSatellitesAndPairsAreToldApart() {
        val rooms = SonosXml.rooms(home)
        // The Sub, the surrounds and the right half of the pair cannot play alone.
        assertEquals(listOf("Bad", "Küche & Bar", "Wohnzimmer"), rooms.map { it.name })
        val bar = rooms.first { it.udn == "RINCON_BAR" }
        assertTrue(bar.leads && bar.hasSub && bar.hasSurrounds)
        val kitchen = rooms.first { it.udn == "RINCON_KITCHEN" }
        assertEquals("RINCON_BAR", kitchen.coordinator)
        assertFalse(kitchen.leads)
        assertEquals("10.0.0.8", kitchen.ip)
        val bath = rooms.first { it.udn == "RINCON_LEFT" }
        assertTrue(bath.leads)
        assertFalse(bath.hasSub)
    }

    /** The first entry is from the same Play:1: a shortcut, with no address of its own. */
    private val favorites = """<DIDL-Lite xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:r="urn:schemas-rinconnetworks-com:metadata-1-0/" xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"><item id="FV:2/0" parentID="FV:2" restricted="false"><dc:title>Aktuell angesagt</dc:title><upnp:class>object.itemobject.item.sonos-favorite</upnp:class><r:ordinal>0</r:ordinal><res></res><r:type>shortcut</r:type><r:description>Sonos Radio</r:description><r:resMD>&lt;DIDL-Lite xmlns:dc=&quot;http://purl.org/dc/elements/1.1/&quot;&gt;&lt;item id=&quot;10fe2064&quot; parentID=&quot;10fe2064&quot; restricted=&quot;true&quot;&gt;&lt;dc:title&gt;Aktuell angesagt&lt;/dc:title&gt;&lt;upnp:class&gt;object.container&lt;/upnp:class&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</r:resMD></item><item id="FV:2/5" parentID="FV:2" restricted="false"><dc:title>FM4 &amp; mehr</dc:title><upnp:class>object.itemobject.item.sonos-favorite</upnp:class><res protocolInfo="x-sonosapi-stream:*:*:*">x-sonosapi-stream:s8007?sid=254&amp;flags=8224&amp;sn=0</res><r:type>instantPlay</r:type><r:description>TuneIn</r:description><r:resMD>&lt;DIDL-Lite&gt;&lt;item id=&quot;-1&quot;&gt;&lt;dc:title&gt;FM4&lt;/dc:title&gt;&lt;upnp:class&gt;object.item.audioItem.audioBroadcast&lt;/upnp:class&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</r:resMD></item><item id="FV:2/6" parentID="FV:2" restricted="false"><dc:title>Album</dc:title><res protocolInfo="x-rincon-cpcontainer:*:*:*">x-rincon-cpcontainer:1004206cspotify%3aalbum%3a1</res><r:description>Spotify</r:description><r:resMD>&lt;DIDL-Lite&gt;&lt;item&gt;&lt;upnp:class&gt;object.container.album.musicAlbum&lt;/upnp:class&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</r:resMD></item></DIDL-Lite>"""

    @Test
    fun favouritesKeepWhatTheSpeakerNeedsBack() {
        val list = SonosXml.favorites(favorites)
        assertEquals(listOf("Aktuell angesagt", "FM4 & mehr", "Album"), list.map { it.title })
        assertFalse("a shortcut has no address", list[0].playable)
        val radio = list[1]
        assertTrue(radio.playable && !radio.container)
        assertEquals("x-sonosapi-stream:s8007?sid=254&flags=8224&sn=0", radio.uri)
        assertEquals("TuneIn", radio.description)
        // Still escaped once: that is how it goes back into the request.
        assertTrue(radio.meta.startsWith("&lt;DIDL-Lite&gt;"))
        assertTrue(list[2].playable && list[2].container)
    }

    @Test
    fun whatPlaysIsNamedByItsAddress() {
        val live = "http://192.168.1.77:8090/live.wav"
        assertEquals(SonosPlaying.Source.LIVE, SonosXml.source(live, live))
        assertEquals(SonosPlaying.Source.LIVE, SonosXml.source(live, null))
        assertEquals(SonosPlaying.Source.NOTHING, SonosXml.source("", live))
        assertEquals(SonosPlaying.Source.TV, SonosXml.source("x-sonos-htastream:RINCON_BAR:spdif", live))
        assertEquals(SonosPlaying.Source.LINE_IN, SonosXml.source("x-rincon-stream:RINCON_X", live))
        assertEquals(SonosPlaying.Source.RADIO, SonosXml.source("x-sonosapi-stream:s8007?sid=254", live))
        assertEquals(SonosPlaying.Source.MUSIC, SonosXml.source("x-sonos-spotify:spotify%3atrack%3a1", live))
    }

    @Test
    fun aRadioStationShowsWhatIsOnAir() {
        val track = """<DIDL-Lite><item id="-1"><res>x-sonosapi-stream:s8007</res><r:streamContent>Bilderbuch - Maschin</r:streamContent><dc:title>stream.mp3</dc:title></item></DIDL-Lite>"""
        val media = """<DIDL-Lite><item id="-1"><dc:title>FM4</dc:title></item></DIDL-Lite>"""
        val onAir = SonosXml.playing("PLAYING", "x-sonosapi-stream:s8007", track, media, null)
        assertEquals("Bilderbuch - Maschin", onAir.title)
        assertEquals("FM4", onAir.artist)
        assertTrue(onAir.playing)
        val silent = SonosXml.playing("PAUSED_PLAYBACK", "x-sonosapi-stream:s8007", track.replace("Bilderbuch - Maschin", ""), media, null)
        assertEquals("FM4", silent.title)
        assertFalse(silent.playing)
    }

    @Test
    fun aTitleFromTheQueueShowsTitleAndArtist() {
        val track = """<DIDL-Lite><item id="-1"><dc:title>Maschin</dc:title><dc:creator>Bilderbuch</dc:creator><upnp:album>Schick Schock</upnp:album></item></DIDL-Lite>"""
        val playing = SonosXml.playing("PLAYING", "x-sonos-spotify:spotify%3atrack%3a1", track, "", null)
        assertEquals("Maschin" to "Bilderbuch", playing.title to playing.artist)
        assertEquals(SonosPlaying.Source.MUSIC, playing.source)
    }

    @Test
    fun alarmsAreRead() {
        val list = """<Alarms><Alarm ID="12" StartTime="07:30:00" Duration="01:00:00" Recurrence="WEEKDAYS" Enabled="1" RoomUUID="RINCON_BAR" ProgramURI="x-rincon-buzzer:0" ProgramMetaData="" PlayMode="SHUFFLE" Volume="18" IncludeLinkedZones="0"/><Alarm ID="3" StartTime="06:05:00" Duration="00:30:00" Recurrence="ON_06" Enabled="0" RoomUUID="RINCON_KITCHEN" ProgramURI="x-sonosapi-stream:s8007?sid=254&amp;flags=8224" ProgramMetaData="&lt;DIDL-Lite&gt;&lt;/DIDL-Lite&gt;" PlayMode="NORMAL" Volume="25" IncludeLinkedZones="1"/></Alarms>"""
        val alarms = SonosXml.alarms(list)
        assertEquals(listOf("3", "12"), alarms.map { it.id })
        val early = alarms[0]
        assertEquals(6 to 5, early.hour to early.minute)
        assertFalse(early.enabled)
        assertTrue(early.includeLinked)
        assertEquals("x-sonosapi-stream:s8007?sid=254&flags=8224", early.programUri)
        assertEquals("<DIDL-Lite></DIDL-Lite>", early.programMeta)
        assertEquals("WEEKDAYS", alarms[1].recurrence)
        assertTrue(SonosXml.alarms("<Alarms></Alarms>").isEmpty())
    }

    @Test
    fun aNewAlarmWakesWithTheChime() {
        val alarm = SonosAlarm.new("RINCON_BAR", 7, 5, "DAILY", 0)
        assertEquals("07:05:00", alarm.time)
        assertEquals(SonosAlarm.CHIME, alarm.programUri)
        assertEquals("never silent", 1, alarm.volume)
        assertTrue(alarm.id.isEmpty() && alarm.enabled)
    }

    @Test
    fun durationsGoBothWays() {
        assertEquals(1781, SonosXml.seconds("0:29:41"))
        assertEquals(1800, SonosXml.seconds("00:30:00"))
        assertNull(SonosXml.seconds(""))
        assertNull(SonosXml.seconds("NOT_IMPLEMENTED"))
        assertEquals("01:30:00", SonosXml.duration(5400))
    }

    @Test
    fun soundSettingsSurviveBeingStored() {
        val settings = SoundSettings(
            on = true, bands = listOf(1.0, -2.0, 0.0, 0.0, 3.5, 0.0, 0.0, -12.0, 12.0, 0.0), roomOn = true,
            room = listOf(FilterSpec(FilterKind.PEAK, 118.0, -7.4, 2.9), FilterSpec(FilterKind.PEAK, 2400.0, 3.1, 1.0))
        )
        val bands = de.tomkainz.sonoslive.sound.Bands.CENTRES.size
        val curves = RoomCurves(List(bands) { it * 0.5 - 3 }, List(bands) { 0.1 * it }, null, 1795000000000, List(bands) { -0.5 })
        val (back, backCurves) = Sound.decode(Sound.encode(settings, curves))
        assertEquals(settings, back)
        assertEquals(curves, backCurves)
        // Checked later: the third curve comes back as well.
        val checked = curves.copy(checked = List(bands) { 0.25 })
        assertEquals(checked, Sound.decode(Sound.encode(settings, checked)).second)
        // Curves from 2.0-alpha1, which measured in 28 bands, cannot be drawn any more. The filters stay.
        val old = RoomCurves(List(28) { 1.0 }, List(28) { 0.0 })
        val (kept, gone) = Sound.decode(Sound.encode(settings, old))
        assertNull(gone)
        assertEquals(settings.room, kept.room)
        // Nothing measured: no curves, and a correction cannot be on without filters.
        val (plain, none) = Sound.decode(Sound.encode(SoundSettings(roomOn = true), null))
        assertNull(none)
        assertFalse(plain.roomOn)
    }

    /** What decides whose title, cover and colours are shown. */
    @Test
    fun theSpeakersOwnMusicOnlyCountsWhileNothingIsStreamed() {
        fun playing(source: SonosPlaying.Source) = SonosPlaying("PLAYING", "", "", source, "")
        assertTrue(playing(SonosPlaying.Source.MUSIC).own(running = false))
        assertTrue(playing(SonosPlaying.Source.TV).own(running = false))
        assertFalse(playing(SonosPlaying.Source.MUSIC).own(running = true))
        assertFalse(playing(SonosPlaying.Source.LIVE).own(running = false))
        assertFalse(playing(SonosPlaying.Source.NOTHING).own(running = false))
    }
}
