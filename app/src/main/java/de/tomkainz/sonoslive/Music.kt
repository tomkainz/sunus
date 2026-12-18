package de.tomkainz.sonoslive

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** A piece of music that lies on the phone. */
data class Track(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    /** Disc and number on the album, as one number that sorts. */
    val number: Int
)

/**
 * The music on the phone, as Android's own list of it knows it. Reading that list needs
 * the user's leave once; nothing else does, and nothing leaves the phone but the sound.
 */
object MusicLibrary {

    val tracks = MutableStateFlow<List<Track>>(emptyList())
    val loading = MutableStateFlow(false)

    /** Null: not asked yet in this run. */
    val allowed = MutableStateFlow<Boolean?>(null)

    val permission: String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    private val covers = LruCache<Long, Bitmap>(60)
    private val noCover = HashSet<Long>()

    fun isAllowed(context: Context) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Reads the list anew, if the user has allowed it. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val ok = isAllowed(app)
        allowed.value = ok
        if (!ok || loading.value) return
        loading.value = true
        AppState.scope.launch {
            val found = runCatching { query(app) }.onFailure { AppState.log("Music: reading the list failed: $it") }.getOrDefault(emptyList())
            tracks.value = found
            loading.value = false
            AppState.log("Music: ${found.size} titles")
        }
    }

    /** Like [refresh], but waits for the list. Not on the main thread. */
    fun load(context: Context): List<Track> {
        val ok = isAllowed(context)
        allowed.value = ok
        if (!ok) return emptyList()
        runCatching { query(context.applicationContext) }
            .onSuccess { tracks.value = it }
            .onFailure { AppState.log("Music: reading the list failed: $it") }
        return tracks.value
    }

    private fun query(context: Context): List<Track> {
        val media = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.IS_MUSIC, MediaStore.Audio.Media.DISPLAY_NAME
        )
        val list = ArrayList<Track>()
        context.contentResolver.query(media, columns, null, null, null)?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val title = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val album = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val duration = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val number = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val isMusic = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_MUSIC)
            val name = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            while (c.moveToNext()) {
                val length = c.getLong(duration)
                // Ringtones, notification sounds and the like are not music; neither is what lasts a moment.
                if (c.getInt(isMusic) == 0 && length < 60_000) continue
                if (length in 1 until 5_000) continue
                val key = c.getLong(id)
                list += Track(
                    id = key, uri = ContentUris.withAppendedId(media, key),
                    title = c.getString(title)?.takeIf { it.isNotBlank() } ?: c.getString(name).orEmpty(),
                    artist = known(c.getString(artist)), album = known(c.getString(album)),
                    albumId = c.getLong(albumId), durationMs = length, number = c.getInt(number)
                )
            }
        }
        return list.sortedBy { it.title.lowercase() }
    }

    /** Android writes "<unknown>" where a file names no artist or album. */
    private fun known(text: String?) = text?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING }.orEmpty()

    /** By album, and within one in the order of the album. */
    fun byAlbum(list: List<Track>): List<Track> =
        list.sortedWith(compareBy({ it.album.lowercase().ifEmpty { "￿" } }, { it.albumId }, { it.number }, { it.title.lowercase() }))

    /** Titles, artists and albums that contain every word of [query]. */
    fun search(list: List<Track>, query: String): List<Track> {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return list
        return list.filter { t ->
            val text = "${t.title} ${t.artist} ${t.album}".lowercase()
            words.all { it in text }
        }
    }

    /** The picture of the track's album, small. Not on the main thread. Null if it has none. */
    fun cover(context: Context, track: Track): Bitmap? {
        covers.get(track.albumId)?.let { return it }
        synchronized(noCover) { if (track.albumId in noCover) return null }
        val picture = runCatching { context.contentResolver.loadThumbnail(track.uri, Size(COVER_PX, COVER_PX), null) }.getOrNull()
        if (picture != null) covers.put(track.albumId, picture) else synchronized(noCover) { noCover += track.albumId }
        return picture
    }

    private const val COVER_PX = 256
}
