package de.tomkainz.sonoslive

import android.content.Context
import android.content.SharedPreferences
import de.tomkainz.sonoslive.sound.SoundSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first

/** What a scene lets play. */
enum class SceneSource {
    /** Leaves what plays as it is: only speakers, volumes and sound change. */
    NOTHING,

    /** The phone's sound; with [Scene.app] that app opens, too. */
    PHONE,

    /** Music on the phone, in any order. */
    MUSIC,

    /** The inputs of a Sonos. */
    TV, LINE_IN
}

/**
 * A state of the whole system under a name: which speakers, how loud each, how they
 * sound, what plays and for how long. One tap brings it back.
 */
data class Scene(
    val id: String,
    val name: String,
    val main: Speaker,
    val extras: List<Speaker> = emptyList(),
    /** By UDN. A speaker that is not in here keeps the volume it has. */
    val volumes: Map<String, Int> = emptyMap(),
    /** The equalizer's bands; null leaves the sound alone, empty turns the equalizer off. */
    val bands: List<Double>? = null,
    val source: SceneSource = SceneSource.NOTHING,
    /** The package of the app to open with [SceneSource.PHONE]. */
    val app: String? = null,
    /** Minutes until it stops; null for no timer. */
    val sleep: Int? = null
)

object Scenes {

    val all = MutableStateFlow<List<Scene>>(emptyList())

    /** The scene that was brought up last, as long as it is on its way. */
    val running = MutableStateFlow<String?>(null)

    private lateinit var prefs: SharedPreferences
    const val MOST = 12
    const val NAME_LENGTH = 24

    fun init(context: Context) {
        prefs = context.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)
        all.value = decode(prefs.getString("scenes", null))
    }

    /** A new one goes to the end, one that is there already is replaced in its place. */
    fun save(scene: Scene) {
        val list = all.value
        all.value = if (list.any { it.id == scene.id }) list.map { if (it.id == scene.id) scene else it } else (list + scene).take(MOST)
        store()
        AppState.log("Scene saved: ${list.size} -> ${all.value.size}, ${scene.source}, ${1 + scene.extras.size} speaker(s)")
    }

    fun delete(id: String) {
        all.value = all.value.filterNot { it.id == id }
        store()
    }

    fun move(id: String, by: Int) {
        val from = all.value.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in all.value.indices) return
        all.value = all.value.toMutableList().also { it.add(to, it.removeAt(from)) }
        store()
    }

    private fun store() = prefs.edit().putString("scenes", encode(all.value)).apply()

    /** The way everything is right now, to be given a name. Null without a speaker. */
    fun snapshot(): Scene? {
        val main = AppState.selected.value ?: return null
        val extras = AppState.extras.value
        val volumes = buildMap {
            AppState.volume.value?.let { put(main.udn, it) }
            extras.forEach { e -> AppState.extraVolumes.value[e.udn]?.let { put(e.udn, it) } }
        }
        val sound = Sound.settings.value
        return Scene(
            id = java.util.UUID.randomUUID().toString(), name = "", main = main, extras = extras, volumes = volumes,
            bands = if (sound.on) sound.bands else emptyList(),
            source = when {
                Player.active.value -> SceneSource.MUSIC
                AppState.source.value?.captures == true -> SceneSource.PHONE
                SonosCenter.playing.value?.source == SonosPlaying.Source.TV -> SceneSource.TV
                SonosCenter.playing.value?.source == SonosPlaying.Source.LINE_IN -> SceneSource.LINE_IN
                else -> SceneSource.NOTHING
            }
        )
    }

    // ---- Bringing one up ---------------------------------------------------

    /**
     * Puts everything the way [scene] has it. [startPhone] starts the stream with the phone's
     * sound: it may have to ask the user for something, which only a screen can.
     * [open] opens an app. Both are called on a thread of the app's own scope.
     */
    fun apply(context: Context, scene: Scene, startPhone: () -> Unit, open: (String) -> Unit) {
        if (!running.compareAndSet(null, scene.id)) return
        val app = context.applicationContext
        AppState.scope.launch {
            try {
                AppState.log("Scene: ${scene.source}, ${1 + scene.extras.size} speaker(s), sleep ${scene.sleep ?: "off"}")
                bring(app, scene, startPhone, open)
            } catch (e: Exception) {
                AppState.log("Scene failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                running.value = null
            }
        }
    }

    private suspend fun bring(context: Context, scene: Scene, startPhone: () -> Unit, open: (String) -> Unit) {
        val sameMain = AppState.sameDevice(scene.main, AppState.selected.value)
        val was = AppState.running.value
        val playerWas = Player.active.value
        // The stream belongs to its main speaker: for another one it starts anew. An input of
        // the speaker takes the stream's place, too.
        val input = scene.source == SceneSource.TV || scene.source == SceneSource.LINE_IN
        if (was && (!sameMain || input)) {
            LiveService.stop(context)
            withTimeoutOrNull(5000) { AppState.running.first { !it } }
            // The speaker is told to stop in the background; what comes next must not overtake that.
            delay(800)
        }
        // A speaker may have got another address since the scene was saved.
        fun now(speaker: Speaker) = AppState.speakers.value.firstOrNull { it.udn == speaker.udn } ?: speaker
        AppState.setOutputs(now(scene.main), scene.extras.map { now(it) })
        // Volumes before the first sound, so that nothing starts too loud.
        for (speaker in listOf(scene.main) + scene.extras) {
            val volume = scene.volumes[speaker.udn] ?: continue
            if (speaker == scene.main) AppState.setVolume(volume) else AppState.setExtraVolume(now(speaker), volume)
        }
        scene.bands?.let { bands ->
            // The bands only: the correction of the room belongs to the speaker, not to the scene.
            withTimeoutOrNull(1500) { Sound.loadedFor.first { it == AppState.selected.value?.udn } }
            val set = Sound.settings.value
            Sound.update(if (bands.isEmpty()) set.copy(on = false) else set.copy(on = true, bands = bands))
        }
        when (scene.source) {
            // What ran goes on, on the scene's speakers.
            SceneSource.NOTHING -> if (was && !AppState.running.value) {
                if (playerWas) Player.resume(context) else startPhone()
            }
            SceneSource.PHONE -> {
                if (!AppState.running.value || Player.active.value) startPhone()
                // With Android's question in between this takes as long as the user does.
                val runs = withTimeoutOrNull(20_000) { AppState.running.first { it } } ?: false
                if (runs) scene.app?.let(open)
            }
            SceneSource.MUSIC -> if (!Player.active.value || !Player.playing.value) Player.playAny(context)
            SceneSource.TV -> SonosCenter.playInputOf(scene.main, SonosPlaying.Source.TV)
            SceneSource.LINE_IN -> SonosCenter.playInputOf(scene.main, SonosPlaying.Source.LINE_IN)
        }
        val streams = scene.source == SceneSource.PHONE || scene.source == SceneSource.MUSIC
        if (streams) withTimeoutOrNull(20_000) { AppState.running.first { it } }
        if (scene.source != SceneSource.NOTHING || scene.sleep != null) SonosCenter.setSleep(scene.sleep)
    }

    // ---- Kept as text ------------------------------------------------------

    fun encode(scenes: List<Scene>): String = MiniJson.write(scenes.map { s ->
        mapOf(
            "id" to s.id, "name" to s.name, "main" to s.main.toMap(), "extras" to s.extras.map { it.toMap() },
            "volumes" to s.volumes, "bands" to s.bands, "source" to s.source.name, "app" to s.app, "sleep" to s.sleep
        )
    })

    /** What cannot be read is left out; one broken scene does not take the others with it. */
    fun decode(text: String?): List<Scene> {
        if (text == null) return emptyList()
        val list = runCatching { MiniJson.parse(text) as List<*> }.getOrNull() ?: return emptyList()
        return list.mapNotNull { row ->
            runCatching {
                val map = row as Map<*, *>
                Scene(
                    id = map["id"] as String, name = map["name"] as String,
                    main = speakerOf(map["main"] as? Map<*, *>)!!,
                    extras = (map["extras"] as? List<*>).orEmpty().mapNotNull { speakerOf(it as? Map<*, *>) },
                    volumes = (map["volumes"] as? Map<*, *>).orEmpty()
                        .map { (udn, v) -> udn as String to (v as Number).toInt().coerceIn(0, 100) }.toMap(),
                    bands = (map["bands"] as? List<*>)?.map { (it as Number).toDouble() }
                        ?.takeIf { it.isEmpty() || it.size == SoundSettings.BANDS.size },
                    source = SceneSource.entries.firstOrNull { it.name == map["source"] } ?: SceneSource.NOTHING,
                    app = map["app"] as? String, sleep = (map["sleep"] as? Number)?.toInt()?.takeIf { it in 1..600 }
                )
            }.getOrNull()
        }
    }
}

/** A speaker as it is kept in the settings. */
fun Speaker.toMap(): Map<String, String> = mapOf(
    "room" to room, "ip" to ip, "udn" to udn, "model" to model,
    "protocol" to protocol.name, "address" to address, "details" to details
)

fun speakerOf(map: Map<*, *>?): Speaker? {
    val ip = map?.get("ip") as? String ?: return null
    val udn = map["udn"] as? String ?: return null
    return Speaker(
        room = map["room"] as? String ?: ip, ip = ip, udn = udn, model = map["model"] as? String ?: "",
        protocol = runCatching { SpeakerProtocol.valueOf(map["protocol"] as String) }.getOrDefault(SpeakerProtocol.SONOS),
        address = map["address"] as? String ?: "", details = map["details"] as? String ?: ""
    )
}
