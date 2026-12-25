package de.tomkainz.sonoslive

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How a speaker that plays along is doing. */
enum class OutputState { STARTING, PLAYING, FAILED, LEFT }

/**
 * The speakers that play along with the main one. Each has its own driver and its own
 * fate: one that fails or is given another source drops out, the stream goes on.
 *
 * Speakers of one make are kept in time by the make's own means: a Sonos joins the
 * group of the Sonos that has the stream ([SonosMemberDriver]), AirPlay speakers share
 * the stream's clock. Different makes each buffer as they like and play a moment apart;
 * [AppState.delays] holds the early ones back.
 */
class ExtraOutputs(private val context: Context, private var stream: StreamEndpoint) {

    private class Slot(val speaker: Speaker, val plan: String, val driver: SpeakerDriver, val stream: StreamEndpoint) {
        /** One call into the driver at a time. */
        val busy = AtomicBoolean(false)

        /** Failed or left: not checked any more. */
        @Volatile
        var over = false

        /** No longer wanted: whoever holds the driver stops it when done. */
        @Volatile
        var ended = false
        var lastError = ""
    }

    private val slots = LinkedHashMap<String, Slot>()
    private var stopped = false
    private var tags = 0

    /** Starts what is new in [wanted] and stops what is gone or has to play differently. No network in here. */
    @Synchronized
    fun apply(main: Speaker?, wanted: List<Speaker>, delays: Map<String, Int>) {
        if (stopped) return
        val leader = sonosLeader(main, wanted)
        val plans = LinkedHashMap<String, Pair<Speaker, String>>()
        for (speaker in wanted) {
            if (main != null && AppState.sameDevice(speaker, main)) continue
            plans[speaker.udn] = speaker to plan(speaker, leader, delays[speaker.udn] ?: 0)
        }
        val running = slots.entries.iterator()
        while (running.hasNext()) {
            val (udn, slot) = running.next()
            if (plans[udn]?.second != slot.plan) {
                running.remove()
                end(slot)
                AppState.extraStates.update { it - udn }
            }
        }
        for ((udn, wantedPlan) in plans) {
            if (udn in slots) continue
            val (speaker, plan) = wantedPlan
            val driver = if (leader != null && follows(speaker, leader)) SonosMemberDriver(speaker, leader)
            else SpeakerDrivers.driver(context, speaker, delays[speaker.udn] ?: 0)
            // Cast and UPnP speakers each want the stream announced their way, so each fetches
            // under a path of its own. A Sonos keeps the address it has always had.
            val own = speaker.protocol == SpeakerProtocol.CAST || speaker.protocol == SpeakerProtocol.UPNP
            val slot = Slot(speaker, plan, driver, if (own) stream.tagged("${++tags}", delays[speaker.udn] ?: 0) else stream)
            slots[udn] = slot
            begin(slot)
        }
    }

    /** The stream is at another address now: everybody starts anew. */
    @Synchronized
    fun moveTo(moved: StreamEndpoint, main: Speaker?, wanted: List<Speaker>, delays: Map<String, Int>) {
        if (stopped) return
        stream = moved
        slots.values.forEach { end(it) }
        slots.clear()
        apply(main, wanted, delays)
    }

    /** Every 2.5 s, from the watchdog. */
    fun check() {
        for (slot in snapshot()) {
            if (slot.over || !slot.busy.compareAndSet(false, true)) continue
            AppState.scope.launch {
                try {
                    when (val check = slot.driver.check(slot.stream)) {
                        is SpeakerCheck.Fine -> if (check.state == "PLAYING") set(slot, OutputState.PLAYING)
                        is SpeakerCheck.Restart -> {
                            AppLog.append("${slot.speaker.room}: pointing it at the stream again: ${check.reason}")
                            slot.driver.start(slot.stream)
                        }
                        is SpeakerCheck.Left -> {
                            // Someone chose another source there: it plays that now, leave it alone.
                            slot.over = true
                            set(slot, OutputState.LEFT)
                            AppState.log("${slot.speaker.room} left the stream for another source${check.scheme.let { if (it.isEmpty()) "" else " ($it)" }}")
                        }
                        is SpeakerCheck.Failed -> fail(slot, check.reason)
                    }
                    slot.lastError = ""
                } catch (e: Exception) {
                    val error = "${e.javaClass.simpleName}: ${e.message}"
                    if (error != slot.lastError) AppState.log("${slot.speaker.room}: check failed: $error")
                    slot.lastError = error
                } finally {
                    release(slot)
                }
            }
        }
    }

    /** May this address fetch the stream? */
    fun allows(peer: String) = snapshot().any {
        !it.ended && it.driver.pullsStream && (it.speaker.ip == peer || it.driver.allowsPeer(peer))
    }

    @Synchronized
    fun stop() {
        stopped = true
        slots.values.forEach { end(it) }
        slots.clear()
        AppState.extraStates.value = emptyMap()
    }

    @Synchronized
    private fun snapshot() = slots.values.toList()

    private fun begin(slot: Slot) {
        slot.busy.set(true)
        set(slot, OutputState.STARTING)
        AppState.scope.launch {
            try {
                AppState.log("${slot.speaker.room} plays along: ${slot.speaker.protocol}, ${slot.plan}")
                slot.driver.start(slot.stream)
                AppState.refreshExtraVolumes()
            } catch (e: Exception) {
                AppState.log("${slot.speaker.room}: ${e.javaClass.simpleName}: ${e.message}")
                fail(slot, e.message ?: e.javaClass.simpleName)
            } finally {
                release(slot)
            }
        }
    }

    private fun fail(slot: Slot, reason: String) {
        slot.over = true
        runCatching { slot.driver.stop() }
        if (slot.ended) return
        set(slot, OutputState.FAILED)
        AppState.log("${slot.speaker.room} does not play along: $reason")
        AppState.message.value = AppState.text(R.string.msg_extra_failed, slot.speaker.room, reason)
    }

    /** Stops the speaker, now or as soon as the call it is in has come back. */
    private fun end(slot: Slot) {
        slot.ended = true
        if (slot.busy.compareAndSet(false, true)) AppState.scope.launch { runCatching { slot.driver.stop() } }
    }

    private fun release(slot: Slot) {
        slot.busy.set(false)
        if (slot.ended) runCatching { slot.driver.stop() }
    }

    private fun set(slot: Slot, state: OutputState) {
        if (!slot.ended) AppState.extraStates.update { it + (slot.speaker.udn to state) }
    }

    companion object {
        /** The Sonos that gets the stream; every other Sonos plays along with it. */
        fun sonosLeader(main: Speaker?, extras: List<Speaker>): Speaker? =
            (listOfNotNull(main) + extras).firstOrNull { it.protocol == SpeakerProtocol.SONOS }

        fun follows(speaker: Speaker, leader: Speaker?) =
            speaker.protocol == SpeakerProtocol.SONOS && leader != null && leader.udn != speaker.udn

        /** What a speaker is to do; when this changes, it is started anew. */
        fun plan(speaker: Speaker, leader: Speaker?, delayMs: Int) =
            if (follows(speaker, leader)) "in the group of ${leader?.udn}" else "own stream, held back $delayMs ms"
    }
}
