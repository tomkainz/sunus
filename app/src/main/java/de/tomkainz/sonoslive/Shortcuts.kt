package de.tomkainz.sonoslive

import android.os.Build
import android.graphics.drawable.AdaptiveIconDrawable
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

/** An app on this phone that can be opened from the start page. */
data class AppEntry(val pkg: String, val label: String)

/**
 * The apps on the start page: shortcuts that open the app that plays the music.
 * Sunus streams whatever plays on the phone, so the music app is one tap away.
 */
object Shortcuts {

    /** Package names, in the order they are shown. */
    val apps = MutableStateFlow<List<String>>(emptyList())

    private lateinit var app: Context
    private val icons = ConcurrentHashMap<String, ImageBitmap>()
    private val labels = ConcurrentHashMap<String, String>()

    /** Music apps that are offered by themselves the first time, if they are installed. */
    private val KNOWN = listOf(
        "com.spotify.music", "com.google.android.apps.youtube.music", "com.apple.android.music",
        "com.amazon.mp3", "deezer.android.app", "com.aspiro.tidal", "com.soundcloud.android",
        "tunein.player", "de.radio.android", "com.audible.application", "com.google.android.youtube"
    )
    private const val MOST_AT_FIRST = 4

    fun init(context: Context) {
        app = context.applicationContext
        val prefs = prefs()
        val stored = prefs.getString("apps", null)
        apps.value = if (stored != null) {
            runCatching { (MiniJson.parse(stored) as List<*>).filterIsInstance<String>() }.getOrDefault(emptyList())
        } else {
            KNOWN.filter { launchIntent(it) != null }.take(MOST_AT_FIRST).also { save(it) }
        }
    }

    private fun prefs() = app.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)

    private fun save(list: List<String>) {
        prefs().edit().putString("apps", MiniJson.write(list)).apply()
    }

    private fun launchIntent(pkg: String): Intent? = runCatching { app.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()

    fun add(pkg: String) {
        if (pkg in apps.value) return
        apps.value = apps.value + pkg
        save(apps.value)
    }

    fun remove(pkg: String) {
        apps.value = apps.value - pkg
        save(apps.value)
    }

    /** False if the app is gone or will not open. */
    fun open(context: Context, pkg: String): Boolean {
        val intent = launchIntent(pkg) ?: return false
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    fun label(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = app.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
    }

    /** The app's own icon, as the phone shows it. Null if the app is not installed any more. */
    fun icon(pkg: String, px: Int = ICON_PX): ImageBitmap? {
        icons["$pkg $px"]?.let { return it }
        val drawable = runCatching { app.packageManager.getApplicationIcon(pkg) }.getOrNull() ?: return null
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, px, px)
        val canvas = Canvas(bitmap)
        drawable.draw(canvas)
        // A white icon would have no outline on a white page.
        if (px == TILE_PX && drawable is AdaptiveIconDrawable) canvas.drawPath(drawable.iconMask, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = px / 60f
            color = 0x40808080
        })
        return bitmap.asImageBitmap().also { icons["$pkg $px"] = it }
    }

    /** What an app shows on its tile. [plain]: a sign in one colour, to be drawn in any; otherwise its icon. */
    class Sign(val picture: ImageBitmap, val plain: Boolean)

    private val signs = ConcurrentHashMap<String, Sign>()

    /** The app's sign in one colour, which many bring along since Android 13; failing that its icon. */
    fun sign(pkg: String): Sign? {
        signs[pkg]?.let { return it }
        val own = if (Build.VERSION.SDK_INT >= 33) {
            runCatching { (app.packageManager.getApplicationIcon(pkg) as? AdaptiveIconDrawable)?.monochrome }.getOrNull()
        } else null
        val found = if (own != null) {
            val bitmap = Bitmap.createBitmap(TILE_PX, TILE_PX, Bitmap.Config.ARGB_8888)
            // The layers of such an icon are half as large again as what is seen of them.
            val over = (TILE_PX * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
            own.mutate().setTint(android.graphics.Color.WHITE)
            own.setBounds(-over, -over, TILE_PX + over, TILE_PX + over)
            own.draw(Canvas(bitmap))
            Sign(bitmap.asImageBitmap(), plain = true)
        } else icon(pkg, TILE_PX)?.let { Sign(it, plain = false) }
        return found?.also { signs[pkg] = it }
    }

    /** Every app that can be opened, by name; without this one and, unless [all], those already on the start page. */
    fun installed(all: Boolean = false): List<AppEntry> {
        val pm = app.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != app.packageName && (all || it !in apps.value) }
            .map { AppEntry(it, label(it)) }
            .sortedBy { it.label.lowercase() }
    }

    private const val ICON_PX = 144

    /** For the start page, where they are drawn larger. */
    const val TILE_PX = 240
}
