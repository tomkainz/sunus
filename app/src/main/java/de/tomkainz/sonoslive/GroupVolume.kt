package de.tomkainz.sonoslive

import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** A speaker the sound comes from, with its own volume. Null: it cannot say. */
data class VolumeMember(val udn: String, val name: String, val volume: Int?)

/**
 * One volume for everything that plays: the selected speaker, those that play along and
 * the rooms a Sonos has grouped with it. Moving it moves each from where it is, so the
 * balance between the rooms stays, all the way down and back up.
 */
object GroupVolume {

    /** Everyone who plays, the selected speaker first. */
    val members: Flow<List<VolumeMember>> = combine(
        combine(AppState.selected, AppState.volume, AppState.extras, AppState.extraVolumes, ::Outputs),
        combine(SonosCenter.rooms, SonosCenter.volumes) { rooms, volumes -> rooms to volumes }
    ) { outputs, (rooms, volumes) -> list(outputs, rooms, volumes) }.distinctUntilChanged()

    /** The same as [members], right now. */
    fun now(): List<VolumeMember> = list(
        Outputs(AppState.selected.value, AppState.volume.value, AppState.extras.value, AppState.extraVolumes.value),
        SonosCenter.rooms.value, SonosCenter.volumes.value
    )

    /** Everyone [by] louder, or quieter with a minus; those that have not said how loud they are stay. */
    fun step(by: Int) {
        val known = now().filter { it.volume != null }
        val level = level(known.mapNotNull { it.volume }) ?: return
        setAll(known, (level + by).coerceIn(0, 100))
    }

    private class Outputs(val main: Speaker?, val volume: Int?, val extras: List<Speaker>, val volumes: Map<String, Int>)

    private fun list(o: Outputs, rooms: List<SonosRoom>, roomVolumes: Map<String, Int>): List<VolumeMember> {
        val main = o.main ?: return emptyList()
        return members(main, o.volume, o.extras, o.volumes, rooms, roomVolumes)
    }

    /** Without the app's state, so it can be tested. */
    fun members(
        main: Speaker, volume: Int?, extras: List<Speaker>, extraVolumes: Map<String, Int>,
        rooms: List<SonosRoom>, roomVolumes: Map<String, Int>
    ): List<VolumeMember> {
        val group = rooms.firstOrNull { it.udn == main.udn }?.coordinator
        val along = extras.map { VolumeMember(it.udn, it.room, extraVolumes[it.udn]) }
        val known = along.mapTo(hashSetOf(main.udn)) { it.udn }
        val grouped = rooms.filter { group != null && it.coordinator == group && it.udn !in known }
        return listOf(VolumeMember(main.udn, main.room, volume)) + along +
            grouped.map { VolumeMember(it.udn, it.name, roomVolumes[it.udn]) }
    }

    /** The one number for all: the average. */
    fun level(volumes: Collection<Int>): Int? = if (volumes.isEmpty()) null else volumes.average().roundToInt()

    /**
     * Each of [volumes] moved so that their average becomes [to]: down towards silence and up
     * towards full, every one by the same share of the way it has.
     */
    fun spread(volumes: Map<String, Int>, to: Int): Map<String, Int> {
        if (volumes.isEmpty()) return volumes
        val aim = to.coerceIn(0, 100).toDouble()
        val now = volumes.values.average()
        return volumes.mapValues { (_, v) ->
            when {
                aim <= now -> if (now == 0.0) 0.0 else v * aim / now
                else -> v + (100 - v) * (aim - now) / (100 - now)
            }.roundToInt().coerceIn(0, 100)
        }
    }

    /** The balance the last drag started from. It holds until a single speaker is set or one joins or leaves. */
    private var balance: Map<String, Int> = emptyMap()

    /** What the last drag made of it: as long as the speakers still say that, the balance counts. */
    private var made: Map<String, Int> = emptyMap()

    @Synchronized
    fun setAll(members: List<VolumeMember>, to: Int) {
        val now = members.mapNotNull { m -> m.volume?.let { m.udn to it } }.toMap()
        if (now != made) balance = now
        made = spread(balance, to)
        for ((udn, volume) in made) if (now[udn] != volume) send(udn, volume)
    }

    /** What each of [members] is to be set to so that all are as loud as [main]; without it, as their average. Those that are there already are left out. */
    fun levelled(members: List<VolumeMember>, main: Int?): Map<String, Int> {
        val known = members.filter { it.volume != null }
        val to = main ?: level(known.mapNotNull { it.volume }) ?: return emptyMap()
        return known.filter { it.volume != to }.associate { it.udn to to }
    }

    /** Everyone as loud as the main speaker. */
    @Synchronized
    fun equalize() {
        val changes = levelled(now(), AppState.volume.value)
        made = emptyMap()
        for ((udn, volume) in changes) send(udn, volume)
        AppState.log("Volume: ${changes.size} speakers brought to the same level")
    }

    @Synchronized
    fun set(udn: String, volume: Int) {
        made = emptyMap()
        send(udn, volume.coerceIn(0, 100))
    }

    private fun send(udn: String, volume: Int) {
        if (AppState.selected.value?.udn == udn) return AppState.setVolume(volume)
        AppState.extras.value.firstOrNull { it.udn == udn }?.let { return AppState.setExtraVolume(it, volume) }
        SonosCenter.rooms.value.firstOrNull { it.udn == udn }?.let { SonosCenter.setVolume(it, volume) }
    }
}
