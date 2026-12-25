package de.tomkainz.sonoslive

/** One Sonos room as the system lists it. */
data class SonosRoom(
    val udn: String,
    val name: String,
    val ip: String,
    /** The speaker that leads the group this room plays in; its own [udn] when it plays alone or leads. */
    val coordinator: String,
    /** A Sub is bonded to this room. */
    val hasSub: Boolean = false,
    /** Surround speakers are bonded to this room. */
    val hasSurrounds: Boolean = false
) {
    val leads get() = coordinator == udn
}

/** What a Sonos speaker is playing by itself. */
data class SonosPlaying(
    val state: String,
    val title: String,
    val artist: String,
    val source: Source,
    val uri: String
) {
    enum class Source { NOTHING, LIVE, TV, LINE_IN, RADIO, MUSIC }

    val playing get() = state == "PLAYING" || state == "TRANSITIONING"

    /**
     * Whether the speaker plays something by itself, so that this is what the app shows. Not while
     * the app streams ([running]): then it plays the stream, also if it has not said so yet.
     */
    fun own(running: Boolean) = !running && source != Source.NOTHING && source != Source.LIVE
}

/** An entry of "My Sonos". */
data class SonosFavorite(
    val title: String,
    /** Where it comes from, as the Sonos app shows it: "TuneIn", "Spotify"… */
    val description: String,
    val uri: String,
    /** DIDL metadata, still escaped, as SetAVTransportURI wants it back. */
    val meta: String
) {
    /**
     * Shortcuts into a music service have no address a speaker could be sent to;
     * only the Sonos app can open them.
     */
    val playable get() = uri.isNotBlank()

    /** Albums and playlists go into the queue; stations and single titles play directly. */
    val container
        get() = uri.startsWith("x-rincon-cpcontainer:") || uri.startsWith("x-rincon-playlist:") ||
            uri.startsWith("file:///jffs/settings/savedqueues") || "object.container" in meta
}

data class SonosAlarm(
    val id: String,
    /** HH:MM:SS, the speaker's local time. */
    val time: String,
    val duration: String,
    /** DAILY, WEEKDAYS, WEEKENDS, ONCE, or ON_ and the days from 0 (Sunday) to 6. */
    val recurrence: String,
    val enabled: Boolean,
    val roomUdn: String,
    val programUri: String,
    val programMeta: String,
    val playMode: String,
    val volume: Int,
    val includeLinked: Boolean
) {
    val hour get() = time.substringBefore(':').toIntOrNull() ?: 0
    val minute get() = time.split(':').getOrNull(1)?.toIntOrNull() ?: 0

    companion object {
        /** The Sonos chime, the one alarm sound every system has. */
        const val CHIME = "x-rincon-buzzer:0"

        fun new(roomUdn: String, hour: Int, minute: Int, recurrence: String, volume: Int) = SonosAlarm(
            id = "", time = "%02d:%02d:00".format(hour, minute), duration = "01:00:00", recurrence = recurrence,
            enabled = true, roomUdn = roomUdn, programUri = CHIME, programMeta = "", playMode = "SHUFFLE",
            volume = volume.coerceIn(1, 100), includeLinked = false
        )
    }
}

/** Reading what the speakers answer. Without the network, so it can be tested. */
object SonosXml {

    private fun attr(tag: String, name: String): String? =
        Regex("\\b$name=\"([^\"]*)\"").find(tag)?.groupValues?.get(1)?.let { Sonos.unesc(it) }

    /** Every room that can play on its own, from a (unescaped) ZoneGroupState. */
    fun rooms(state: String): List<SonosRoom> {
        val rooms = ArrayList<SonosRoom>()
        val groups = Regex("<ZoneGroup [^>]*Coordinator=\"([^\"]+)\"[^>]*>(.*?)</ZoneGroup>", RegexOption.DOT_MATCHES_ALL)
        for (group in groups.findAll(state)) {
            val coordinator = group.groupValues[1]
            // Satellites are nested inside their member, so only the member's own tag is read.
            for (member in Regex("<ZoneGroupMember [^>]*>").findAll(group.groupValues[2])) {
                val tag = member.value
                if (attr(tag, "Invisible") == "1") continue
                val udn = attr(tag, "UUID") ?: continue
                val ip = Regex("http://([^:/]+)").find(attr(tag, "Location") ?: "")?.groupValues?.get(1) ?: continue
                val bonded = (attr(tag, "HTSatChanMapSet") ?: "") + ";" + (attr(tag, "ChannelMapSet") ?: "")
                rooms += SonosRoom(
                    udn = udn, name = attr(tag, "ZoneName") ?: ip, ip = ip, coordinator = coordinator,
                    hasSub = ":SW" in bonded, hasSurrounds = ":LR" in bonded || ":RR" in bonded
                )
            }
        }
        return rooms.sortedBy { it.name.lowercase() }
    }

    private fun inner(xml: String, tag: String): String? =
        Regex("<$tag(?: [^>]*)?>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)

    /** The entries of "My Sonos", from the (unescaped) result of browsing FV:2. */
    fun favorites(didl: String): List<SonosFavorite> =
        Regex("<item [^>]*>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(didl).map { item ->
            val body = item.groupValues[1]
            SonosFavorite(
                title = Sonos.unesc(inner(body, "dc:title") ?: ""),
                description = Sonos.unesc(inner(body, "r:description") ?: ""),
                uri = Sonos.unesc(inner(body, "res") ?: ""),
                meta = inner(body, "r:resMD") ?: ""
            )
        }.filter { it.title.isNotBlank() }.toList()

    fun source(uri: String, liveUrl: String?): SonosPlaying.Source = when {
        uri.isBlank() -> SonosPlaying.Source.NOTHING
        liveUrl != null && uri == liveUrl -> SonosPlaying.Source.LIVE
        uri.endsWith(LiveStreamServer.PATH) && uri.startsWith("http://") -> SonosPlaying.Source.LIVE
        uri.startsWith("x-sonos-htastream:") -> SonosPlaying.Source.TV
        uri.startsWith("x-rincon-stream:") -> SonosPlaying.Source.LINE_IN
        listOf("x-rincon-mp3radio:", "x-sonosapi-stream:", "x-sonosapi-radio:", "x-sonosapi-hls:", "aac:", "hls-radio:")
            .any { uri.startsWith(it) } -> SonosPlaying.Source.RADIO
        else -> SonosPlaying.Source.MUSIC
    }

    /** The kind of address alone, for the log: "x-rincon-queue". What is played is nobody's business. */
    fun scheme(uri: String): String = uri.substringBefore(':', "").take(40)

    /**
     * Title and artist from the track's (unescaped) metadata. A radio station sends
     * what is on air as one line, "Artist - Title", and its own name with the station.
     */
    fun playing(state: String, trackUri: String, trackMeta: String, mediaMeta: String, liveUrl: String?): SonosPlaying {
        val source = source(trackUri, liveUrl)
        val station = Sonos.unesc(inner(mediaMeta, "dc:title") ?: "")
        val onAir = Sonos.unesc(inner(trackMeta, "r:streamContent") ?: "")
        var title = Sonos.unesc(inner(trackMeta, "dc:title") ?: "")
        var artist = Sonos.unesc(inner(trackMeta, "dc:creator") ?: "")
        if (source == SonosPlaying.Source.RADIO) {
            // The track's title is the stream's file name; the station's name says more.
            if (onAir.isNotBlank()) {
                title = onAir
                artist = station
            } else if (station.isNotBlank()) {
                title = station
                artist = ""
            }
        }
        return SonosPlaying(state, title, artist, source, trackUri)
    }

    /** From the (unescaped) list ListAlarms answers with. */
    fun alarms(list: String): List<SonosAlarm> = Regex("<Alarm [^>]*/?>").findAll(list).mapNotNull { match ->
        val tag = match.value
        SonosAlarm(
            id = attr(tag, "ID") ?: return@mapNotNull null,
            time = attr(tag, "StartTime") ?: return@mapNotNull null,
            duration = attr(tag, "Duration") ?: "",
            recurrence = attr(tag, "Recurrence") ?: "DAILY",
            enabled = attr(tag, "Enabled") == "1",
            roomUdn = attr(tag, "RoomUUID") ?: "",
            programUri = attr(tag, "ProgramURI") ?: SonosAlarm.CHIME,
            programMeta = attr(tag, "ProgramMetaData") ?: "",
            playMode = attr(tag, "PlayMode") ?: "SHUFFLE",
            volume = attr(tag, "Volume")?.toIntOrNull() ?: 25,
            includeLinked = attr(tag, "IncludeLinkedZones") == "1"
        )
    }.sortedBy { it.time }.toList()

    /** "0:29:41" or "00:30:00" to seconds; empty means no timer. */
    fun seconds(duration: String): Int? {
        val parts = duration.trim().split(':').map { it.toIntOrNull() ?: return null }
        if (parts.size != 3) return null
        return parts[0] * 3600 + parts[1] * 60 + parts[2]
    }

    fun duration(seconds: Int): String = "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}

/**
 * The rest of what a Sonos can be told over its local interface, beyond the stream:
 * rooms and groups, what it plays by itself, favourites, inputs, sleep timer, alarms.
 * Everything goes to the speaker at [ip]; what concerns playback has to go to the
 * group's coordinator.
 */
class SonosHome(private val ip: String) {

    companion object {
        private const val AVT = "urn:schemas-upnp-org:service:AVTransport:1"
        private const val RC = "urn:schemas-upnp-org:service:RenderingControl:1"
        private const val ZGT = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
        private const val CD = "urn:schemas-upnp-org:service:ContentDirectory:1"
        private const val ALARM = "urn:schemas-upnp-org:service:AlarmClock:1"
        private const val AVT_PATH = "/MediaRenderer/AVTransport/Control"
        private const val RC_PATH = "/MediaRenderer/RenderingControl/Control"
        private const val ZGT_PATH = "/ZoneGroupTopology/Control"
        private const val CD_PATH = "/MediaServer/ContentDirectory/Control"
        private const val ALARM_PATH = "/AlarmClock/Control"
        private const val INSTANCE = "<InstanceID>0</InstanceID>"
    }

    private fun call(service: String, path: String, action: String, body: String, timeoutMs: Int = 8000) =
        Soap.call("http://$ip:1400$path", service, action, body, timeoutMs)

    private fun avt(action: String, body: String = INSTANCE, timeoutMs: Int = 8000) = call(AVT, AVT_PATH, action, body, timeoutMs)
    private fun value(xml: String, tag: String) = Sonos.xmlValue(xml, tag)

    // ---- Rooms ------------------------------------------------------------

    fun rooms(): List<SonosRoom> =
        SonosXml.rooms(Sonos.unesc(value(call(ZGT, ZGT_PATH, "GetZoneGroupState", ""), "ZoneGroupState") ?: ""))

    /** Makes this room play along with the group that [coordinatorUdn] leads. */
    fun join(coordinatorUdn: String) {
        avt("SetAVTransportURI", "$INSTANCE<CurrentURI>x-rincon:$coordinatorUdn</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>")
    }

    /** Takes this room out of its group; it then stands alone and is silent. */
    fun leave() {
        avt("BecomeCoordinatorOfStandaloneGroup")
    }

    // ---- What the speaker plays by itself ---------------------------------

    fun playing(liveUrl: String?): SonosPlaying {
        val transport = avt("GetTransportInfo")
        val position = avt("GetPositionInfo")
        val media = avt("GetMediaInfo")
        return SonosXml.playing(
            state = value(transport, "CurrentTransportState") ?: "",
            trackUri = Sonos.unesc(value(position, "TrackURI") ?: ""),
            trackMeta = Sonos.unesc(value(position, "TrackMetaData") ?: ""),
            mediaMeta = Sonos.unesc(value(media, "CurrentURIMetaData") ?: ""),
            liveUrl = liveUrl
        )
    }

    fun play() {
        avt("Play", "$INSTANCE<Speed>1</Speed>", timeoutMs = 20_000)
    }

    fun pause() {
        avt("Pause")
    }

    fun next() {
        avt("Next")
    }

    fun previous() {
        avt("Previous")
    }

    fun favorites(): List<SonosFavorite> = SonosXml.favorites(
        Sonos.unesc(
            value(
                call(
                    CD, CD_PATH, "Browse",
                    "<ObjectID>FV:2</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter>" +
                        "<StartingIndex>0</StartingIndex><RequestedCount>200</RequestedCount><SortCriteria></SortCriteria>"
                ), "Result"
            ) ?: ""
        )
    )

    /** [udn] is this speaker's own: its queue is addressed by it. */
    fun play(favorite: SonosFavorite, udn: String) {
        if (favorite.container) {
            avt("RemoveAllTracksFromQueue")
            avt(
                "AddURIToQueue",
                "$INSTANCE<EnqueuedURI>${Sonos.esc(favorite.uri)}</EnqueuedURI>" +
                    "<EnqueuedURIMetaData>${favorite.meta}</EnqueuedURIMetaData>" +
                    "<DesiredFirstTrackNumberEnqueued>0</DesiredFirstTrackNumberEnqueued><EnqueueAsNext>0</EnqueueAsNext>",
                timeoutMs = 20_000
            )
            setSource("x-rincon-queue:$udn#0", "")
        } else {
            setSource(favorite.uri, favorite.meta)
        }
        play()
    }

    /** The TV input of a soundbar. */
    fun playTv(udn: String) {
        setSource("x-sonos-htastream:$udn:spdif", "")
        play()
    }

    fun playLineIn(udn: String) {
        setSource("x-rincon-stream:$udn", "")
        play()
    }

    /** [metaEscaped] goes in as it is: it must already be escaped once. */
    private fun setSource(uri: String, metaEscaped: String) {
        avt(
            "SetAVTransportURI",
            "$INSTANCE<CurrentURI>${Sonos.esc(uri)}</CurrentURI><CurrentURIMetaData>$metaEscaped</CurrentURIMetaData>"
        )
    }

    /** Which inputs this speaker has, from what its description offers. */
    fun inputs(): Set<SonosPlaying.Source> {
        val description = UpnpDescription.get("http://$ip:1400/xml/device_description.xml")
        return buildSet {
            if ("service:HTControl:" in description) add(SonosPlaying.Source.TV)
            if ("service:AudioIn:" in description) add(SonosPlaying.Source.LINE_IN)
        }
    }

    // ---- Sleep timer ------------------------------------------------------

    /** Seconds left, or null without a timer. */
    fun sleepLeft(): Int? =
        SonosXml.seconds(value(avt("GetRemainingSleepTimerDuration"), "RemainingSleepTimerDuration") ?: "")

    /** Null or zero turns the timer off. */
    fun setSleep(seconds: Int?) {
        val duration = if (seconds == null || seconds <= 0) "" else SonosXml.duration(seconds)
        avt("ConfigureSleepTimer", "$INSTANCE<NewSleepTimerDuration>$duration</NewSleepTimerDuration>")
    }

    // ---- Alarms -----------------------------------------------------------

    fun alarms(): List<SonosAlarm> =
        SonosXml.alarms(Sonos.unesc(value(call(ALARM, ALARM_PATH, "ListAlarms", ""), "CurrentAlarmList") ?: ""))

    private fun fields(a: SonosAlarm) =
        "<StartLocalTime>${a.time}</StartLocalTime><Duration>${a.duration}</Duration>" +
            "<Recurrence>${a.recurrence}</Recurrence><Enabled>${if (a.enabled) 1 else 0}</Enabled>" +
            "<RoomUUID>${a.roomUdn}</RoomUUID><ProgramURI>${Sonos.esc(a.programUri)}</ProgramURI>" +
            "<ProgramMetaData>${Sonos.esc(a.programMeta)}</ProgramMetaData><PlayMode>${a.playMode}</PlayMode>" +
            "<Volume>${a.volume}</Volume><IncludeLinkedZones>${if (a.includeLinked) 1 else 0}</IncludeLinkedZones>"

    fun createAlarm(alarm: SonosAlarm): String =
        value(call(ALARM, ALARM_PATH, "CreateAlarm", fields(alarm)), "AssignedID") ?: ""

    fun updateAlarm(alarm: SonosAlarm) {
        call(ALARM, ALARM_PATH, "UpdateAlarm", "<ID>${alarm.id}</ID>" + fields(alarm))
    }

    fun deleteAlarm(id: String) {
        call(ALARM, ALARM_PATH, "DestroyAlarm", "<ID>$id</ID>")
    }

    // ---- Sub and surrounds ------------------------------------------------

    /** SubGain and SurroundLevel go from -15 to 15. Null: this speaker has no such setting. */
    fun level(type: String): Int? = runCatching {
        value(call(RC, RC_PATH, "GetEQ", "$INSTANCE<EQType>$type</EQType>"), "CurrentValue")?.toIntOrNull()
    }.getOrNull()

    fun setLevel(type: String, level: Int) {
        call(RC, RC_PATH, "SetEQ", "$INSTANCE<EQType>$type</EQType><DesiredValue>${level.coerceIn(-15, 15)}</DesiredValue>")
    }

    fun volume(): Int? = value(call(RC, RC_PATH, "GetVolume", "$INSTANCE<Channel>Master</Channel>"), "CurrentVolume")?.toIntOrNull()

    fun setVolume(v: Int) {
        call(RC, RC_PATH, "SetVolume", "$INSTANCE<Channel>Master</Channel><DesiredVolume>${v.coerceIn(0, 100)}</DesiredVolume>")
    }

    fun setMuted(on: Boolean) {
        call(RC, RC_PATH, "SetMute", "$INSTANCE<Channel>Master</Channel><DesiredMute>${if (on) 1 else 0}</DesiredMute>")
    }

    // ---- What played before ------------------------------------------------

    /** What the group plays and where in it, so that it can go on there. Null if it plays nothing of its own. */
    fun remember(): SonosMoment? {
        val media = avt("GetMediaInfo")
        val uri = Sonos.unesc(value(media, "CurrentURI") ?: "")
        // "x-rincon:" is a member of a group: what plays there belongs to its coordinator.
        if (uri.isBlank() || uri.startsWith("x-rincon:")) return null
        val position = avt("GetPositionInfo")
        return SonosMoment(
            uri = uri, metaEscaped = value(media, "CurrentURIMetaData") ?: "",
            track = value(position, "Track")?.toIntOrNull() ?: 0,
            position = value(position, "RelTime") ?: "",
            playing = value(avt("GetTransportInfo"), "CurrentTransportState") in setOf("PLAYING", "TRANSITIONING")
        )
    }

    fun restore(moment: SonosMoment) {
        setSource(moment.uri, moment.metaEscaped)
        if (moment.uri.startsWith("x-rincon-queue:")) {
            // A place in the queue; a station has none.
            if (moment.track > 0) runCatching { avt("Seek", "$INSTANCE<Unit>TRACK_NR</Unit><Target>${moment.track}</Target>") }
            if (Regex("\\d+:\\d\\d:\\d\\d").matches(moment.position)) {
                runCatching { avt("Seek", "$INSTANCE<Unit>REL_TIME</Unit><Target>${moment.position}</Target>") }
            }
        }
        if (moment.playing) play()
    }
}

/** What a Sonos played before something else took its place. */
data class SonosMoment(val uri: String, val metaEscaped: String, val track: Int, val position: String, val playing: Boolean)
