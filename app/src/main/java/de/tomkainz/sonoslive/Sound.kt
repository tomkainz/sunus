package de.tomkainz.sonoslive

import android.content.Context
import android.content.SharedPreferences
import de.tomkainz.sonoslive.sound.Correction
import de.tomkainz.sonoslive.sound.FilterKind
import de.tomkainz.sonoslive.sound.FilterSpec
import de.tomkainz.sonoslive.sound.SoundProcessor
import de.tomkainz.sonoslive.sound.SoundSettings
import de.tomkainz.sonoslive.sound.Bands
import de.tomkainz.sonoslive.sound.Measurement
import de.tomkainz.sonoslive.sound.RawRoom
import de.tomkainz.sonoslive.sound.RoomCorrection
import de.tomkainz.sonoslive.sound.TargetCurve
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** What the last room measurement of a speaker found, for the picture in the card. */
data class RoomCurves(
    /** At [de.tomkainz.sonoslive.sound.Bands.CENTRES], in dB. */
    val before: List<Double>,
    /** What the correction should leave. */
    val after: List<Double>,
    /** What a second measurement, through the correction, really found. */
    val checked: List<Double>? = null,
    val time: Long = 0,
    /** The speaker measured up close: what a later check is compared against. */
    val speaker: List<Double>? = null,
    /** The [TargetCurve] the correction aims for, by name. */
    val target: String = TargetCurve.NEUTRAL.name
)

/** A place to listen from, with what was measured there. [sound] as [Sound.encode] writes it, [raw] as [Sound.encodeRaw] does. */
internal class RoomSlot(val name: String, val target: TargetCurve, val sound: String, val raw: String?)

/**
 * The app's own equalizer and room correction, kept for each speaker. They work on
 * the stream inside the phone, so on any speaker, but only on what the phone streams.
 *
 * A room sounds different on the sofa than at the desk, so a speaker can have several
 * places to listen from, each with its own correction. The equalizer is one for all of
 * them, and can be remembered for each app that plays instead.
 */
object Sound {

    val processor = SoundProcessor()
    val settings = MutableStateFlow(SoundSettings())
    val curves = MutableStateFlow<RoomCurves?>(null)

    private lateinit var prefs: SharedPreferences
    private var key: String? = null

    /** The speaker whose sound is loaded: choosing another takes a moment to arrive here. */
    val loadedFor = MutableStateFlow<String?>(null)

    /** The places to listen from that this speaker has, by name; always at least one. */
    val profiles = MutableStateFlow<List<String>>(emptyList())

    /** Which of [profiles] is in use. */
    val profile = MutableStateFlow(0)

    /** The tone the room correction aims for at this place. */
    val target = MutableStateFlow(TargetCurve.NEUTRAL)

    /** What the microphone heard is still known: another [target] can be worked out without measuring again. */
    val canRetarget = MutableStateFlow(false)

    /** The equalizer is remembered for each app that plays. */
    val perApp = MutableStateFlow(false)

    /** The app whose setting the equalizer shows, by its package ([OWN_PLAYER] for the app's own player). Null: none, or [perApp] is off. */
    val appNow = MutableStateFlow<String?>(null)

    const val OWN_PLAYER = "player"
    const val MOST_PROFILES = 6

    private var slots = ArrayList<RoomSlot>()
    private var raw: RawRoom? = null
    private val byApp = HashMap<String, Pair<Boolean, List<Double>>>()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("sound", Context.MODE_PRIVATE)
        perApp.value = prefs.getBoolean(KEY_PER_APP, false)
        runCatching {
            for ((pkg, kept) in MiniJson.parse(prefs.getString(KEY_APPS, "{}")!!) as Map<*, *>) {
                val map = kept as Map<*, *>
                val bands = (map["bands"] as List<*>).map { (it as Number).toDouble() }
                if (pkg is String && bands.size == SoundSettings.BANDS.size) byApp[pkg] = (map["on"] == true) to bands
            }
        }
        AppState.scope.launch { AppState.selected.collect { load(it?.udn) } }
        // Whose sound it is: the app's own player while it plays, otherwise the app the phone names.
        AppState.scope.launch {
            combine(NowPlaying.app, Player.active, perApp) { app, player, on -> if (!on) null else if (player) OWN_PLAYER else app }
                .distinctUntilChanged().collect { appChanged(it) }
        }
    }

    @Synchronized
    private fun load(udn: String?) {
        key = udn
        val stored = udn?.let { prefs.getString(it, null) }
        val (loaded, loadedCurves) = stored?.let { runCatching { decode(it) }.getOrNull() } ?: (SoundSettings() to null)
        val places = udn?.let { prefs.getString(it + KEY_PLACES, null) }?.let { runCatching { decodeSlots(it) }.getOrNull() }
        if (places != null && places.second.isNotEmpty()) {
            slots = ArrayList(places.second)
            profile.value = places.first.coerceIn(slots.indices)
        } else {
            // From before there were places: what is there belongs to the first one.
            slots = arrayListOf(RoomSlot(placeName(1), TargetCurve.NEUTRAL, "", null))
            profile.value = 0
        }
        val slot = slots[profile.value]
        raw = slot.raw?.let { runCatching { decodeRaw(it) }.getOrNull() }
        canRetarget.value = raw != null
        target.value = loadedCurves?.let { curve -> TargetCurve.entries.firstOrNull { it.name == curve.target } } ?: slot.target
        profiles.value = slots.map { it.name }
        settings.value = loaded
        curves.value = loadedCurves
        processor.set(loaded)
        loadedFor.value = udn
        if (loaded.filters().isNotEmpty()) AppState.log("Sound for $udn: ${describe(loaded)}")
        // The app that plays keeps its equalizer on whatever speaker it plays.
        if (perApp.value) appNow.value?.let { byApp[it] }?.let { kept ->
            if (loaded.on != kept.first || loaded.bands != kept.second) update(loaded.copy(on = kept.first, bands = kept.second))
        }
    }

    private fun placeName(number: Int) = runCatching { AppState.text(R.string.room_place_default, number) }.getOrDefault("$number")

    @Synchronized
    fun update(value: SoundSettings) {
        settings.value = value
        processor.set(value)
        if (perApp.value) appNow.value?.let { app ->
            val kept = value.on to value.bands
            if (byApp[app] != kept) {
                byApp[app] = kept
                prefs.edit().putString(KEY_APPS, MiniJson.write(byApp.mapValues { (_, it) -> mapOf("on" to it.first, "bands" to it.second) })).apply()
            }
        }
        save()
    }

    // ---- The equalizer of each app ------------------------------------------

    fun setPerApp(on: Boolean) {
        perApp.value = on
        prefs.edit().putBoolean(KEY_PER_APP, on).apply()
        AppState.log("Sound: equalizer for each app ${if (on) "on" else "off"}")
    }

    /** Another app plays now: its equalizer comes back, if it has one. One that plays for the first time keeps what is set. */
    @Synchronized
    private fun appChanged(app: String?) {
        appNow.value = app
        val kept = app?.let { byApp[it] } ?: return
        val now = settings.value
        if (now.on == kept.first && now.bands == kept.second) return
        AppState.log("Sound: $app plays, its equalizer is back")
        update(now.copy(on = kept.first, bands = kept.second))
    }

    // ---- The room -----------------------------------------------------------

    /** A new measurement: its correction replaces the old one and is switched on. */
    @Synchronized
    fun setRoom(correction: Correction, speaker: DoubleArray?, heard: RawRoom? = null) {
        raw = heard
        canRetarget.value = heard != null
        curves.value = RoomCurves(
            correction.before.toList(), correction.after.toList(), null, System.currentTimeMillis(), speaker?.toList(), target.value.name
        )
        update(settings.value.copy(room = correction.filters, roomOn = correction.filters.isNotEmpty()))
    }

    /** Another tone to aim for. With the last measurement still known the correction follows at once; otherwise with the next one. */
    @Synchronized
    fun setTarget(value: TargetCurve) {
        if (value == target.value) return
        target.value = value
        val heard = raw
        if (heard == null) {
            save()
            return
        }
        setRoom(RoomCorrection.of(heard.room, heard.speaker, value), heard.speaker?.db, heard)
        AppState.log("Room tuning: towards $value: ${describe(settings.value)}")
    }

    @Synchronized
    fun setChecked(db: DoubleArray) {
        curves.value = curves.value?.copy(checked = db.toList())
        save()
    }

    @Synchronized
    fun clearRoom() {
        curves.value = null
        raw = null
        canRetarget.value = false
        update(settings.value.copy(room = emptyList(), roomOn = false))
    }

    // ---- Places to listen from ----------------------------------------------

    /** A new place, named by the user, and at once the one in use: it is to be measured next. */
    @Synchronized
    fun addProfile(name: String) {
        if (key == null || slots.size >= MOST_PROFILES) return
        save()
        val given = name.trim().take(24).ifEmpty { placeName(slots.size + 1) }
        slots += RoomSlot(given, TargetCurve.NEUTRAL, "", null)
        AppState.log("Room tuning: new place to listen from, ${slots.size} now")
        show(slots.lastIndex)
    }

    @Synchronized
    fun selectProfile(index: Int) {
        if (index !in slots.indices || index == profile.value) return
        save()
        show(index)
        AppState.log("Room tuning: place ${index + 1} of ${slots.size}: ${describe(settings.value)}")
    }

    /** The place in use is forgotten, with its correction. The last one stays. */
    @Synchronized
    fun removeProfile() {
        if (slots.size < 2) return
        val gone = profile.value
        slots.removeAt(gone)
        AppState.log("Room tuning: place ${gone + 1} removed, ${slots.size} left")
        show(gone.coerceAtMost(slots.lastIndex))
    }

    /** Brings the place at [index] into use. The equalizer stays as it is: it is the same at every place. */
    private fun show(index: Int) {
        val slot = slots[index]
        val (stored, storedCurves) = slot.sound.takeIf { it.isNotEmpty() }?.let { runCatching { decode(it) }.getOrNull() }
            ?: (SoundSettings() to null)
        profile.value = index
        profiles.value = slots.map { it.name }
        raw = slot.raw?.let { runCatching { decodeRaw(it) }.getOrNull() }
        canRetarget.value = raw != null
        target.value = slot.target
        curves.value = storedCurves
        update(settings.value.copy(room = stored.room, roomOn = stored.roomOn))
    }

    private fun save() {
        val udn = key ?: return
        val now = encode(settings.value, curves.value)
        val at = profile.value
        if (at in slots.indices) slots[at] = RoomSlot(slots[at].name, target.value, now, raw?.let { encodeRaw(it) })
        prefs.edit().putString(udn, now).putString(udn + KEY_PLACES, encodeSlots(at, slots)).apply()
    }

    private const val KEY_PLACES = "#places"
    private const val KEY_PER_APP = "#perApp"
    private const val KEY_APPS = "#apps"

    fun describe(s: SoundSettings): String =
        "equalizer ${if (s.on) s.bands.joinToString(" ") { "%+.1f".format(java.util.Locale.ROOT, it) } else "off"}, " +
            "room correction ${if (s.roomOn) s.room.joinToString("; ") { "${if (it.kind == FilterKind.PEAK) "" else it.kind.name.lowercase() + " "}${it.hz.toInt()} Hz ${it.gainDb} dB Q ${it.q}" } else "off"}"

    internal fun encode(s: SoundSettings, c: RoomCurves?): String = MiniJson.write(
        mapOf(
            "on" to s.on,
            "bands" to s.bands,
            "roomOn" to s.roomOn,
            // Peaks as three numbers, as ever; any other kind says what it is.
            "room" to s.room.map { if (it.kind == FilterKind.PEAK) listOf(it.hz, it.gainDb, it.q) else listOf(it.hz, it.gainDb, it.q, it.kind.name) },
            "before" to c?.before,
            "after" to c?.after,
            "checked" to c?.checked,
            "speaker" to c?.speaker,
            "time" to (c?.time ?: 0L),
            "target" to (c?.target ?: TargetCurve.NEUTRAL.name)
        )
    )

    internal fun decode(text: String): Pair<SoundSettings, RoomCurves?> {
        val map = MiniJson.parse(text) as Map<*, *>
        fun numbers(name: String) = (map[name] as? List<*>)?.map { (it as Number).toDouble() }
        val bands = numbers("bands")?.takeIf { it.size == SoundSettings.BANDS.size } ?: SoundSettings().bands
        val room = (map["room"] as? List<*>).orEmpty().mapNotNull { row ->
            val list = row as? List<*> ?: return@mapNotNull null
            val numbers = list.take(3).map { (it as? Number)?.toDouble() ?: return@mapNotNull null }
            if (numbers.size < 3 || list.size > 4) return@mapNotNull null
            // A kind a later version wrote and this one does not know: left out rather than guessed at.
            val kind = if (list.size == 3) FilterKind.PEAK else FilterKind.entries.firstOrNull { it.name == list[3] } ?: return@mapNotNull null
            FilterSpec(kind, numbers[0], numbers[1], numbers[2])
        }
        val settings = SoundSettings(
            on = map["on"] == true,
            bands = bands.map { it.coerceIn(-SoundSettings.MAX_GAIN, SoundSettings.MAX_GAIN) },
            roomOn = map["roomOn"] == true && room.isNotEmpty(),
            room = room
        )
        val before = numbers("before")
        val after = numbers("after")
        // Curves from a version that measured in other bands cannot be drawn any more; the filters still work.
        val points = Bands.CENTRES.size
        val curves = if (before?.size == points && after?.size == points) {
            RoomCurves(
                before, after, numbers("checked")?.takeIf { it.size == points },
                (map["time"] as? Number)?.toLong() ?: 0, numbers("speaker")?.takeIf { it.size == points },
                TargetCurve.entries.firstOrNull { it.name == map["target"] }?.name ?: TargetCurve.NEUTRAL.name
            )
        } else null
        return settings to curves
    }

    internal fun encodeSlots(active: Int, list: List<RoomSlot>): String = MiniJson.write(
        mapOf(
            "active" to active,
            "list" to list.map { mapOf("name" to it.name, "target" to it.target.name, "sound" to it.sound, "raw" to it.raw) }
        )
    )

    /** Which place is in use, and all of them. */
    internal fun decodeSlots(text: String): Pair<Int, List<RoomSlot>> {
        val map = MiniJson.parse(text) as Map<*, *>
        val list = (map["list"] as? List<*>).orEmpty().mapNotNull { row ->
            val slot = row as? Map<*, *> ?: return@mapNotNull null
            val name = slot["name"] as? String ?: return@mapNotNull null
            RoomSlot(
                name, TargetCurve.entries.firstOrNull { it.name == slot["target"] } ?: TargetCurve.NEUTRAL,
                slot["sound"] as? String ?: "", slot["raw"] as? String
            )
        }
        return ((map["active"] as? Number)?.toInt() ?: 0) to list.take(MOST_PROFILES)
    }

    internal fun encodeRaw(heard: RawRoom): String {
        fun one(m: Measurement) = mapOf("db" to m.db.toList(), "snr" to m.snr.toList(), "above" to m.aboveRoomDb, "spread" to m.spread?.toList())
        return MiniJson.write(mapOf("room" to one(heard.room), "speaker" to heard.speaker?.let { one(it) }))
    }

    /** Throws if it is not what [encodeRaw] wrote, or was measured in other bands. */
    internal fun decodeRaw(text: String): RawRoom {
        val points = Bands.CENTRES.size
        fun numbers(value: Any?) = (value as? List<*>)?.map { (it as Number).toDouble() }?.takeIf { it.size == points }?.toDoubleArray()
        fun one(value: Any?): Measurement? {
            val map = value as? Map<*, *> ?: return null
            return Measurement(
                numbers(map["db"]) ?: return null, numbers(map["snr"]) ?: return null,
                (map["above"] as? Number)?.toDouble() ?: 99.0, 0, numbers(map["spread"])
            )
        }
        val map = MiniJson.parse(text) as Map<*, *>
        return RawRoom(one(map["room"]) ?: error("no measurement of the room"), one(map["speaker"]))
    }
}
