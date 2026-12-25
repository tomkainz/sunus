package de.tomkainz.sonoslive

import kotlinx.coroutines.launch
import android.app.Application
import android.content.Context
import android.os.Build
import org.lsposed.hiddenapibypass.HiddenApiBypass

class App : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // libadb-android uses hidden platform APIs; without the
        // exemption, connecting fails on Android 9+.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("L") }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(filesDir)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
        AppLog.append("---- App start $version, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL} ----")
        Lan.init(this)
        AppState.init(this)
        Sound.init(this)
        Shortcuts.init(this)
        Player.init(this)
        Scenes.init(this)
        Announcement.init(this)
        Jukebox.init(this)
        Lyrics.init(this)
        // The tile shows whether the stream runs, wherever it was started or stopped.
        AppState.scope.launch { AppState.running.collect { LiveTile.refresh(this@App) } }
        SunusWidget.follow(this)
        Diagnose.init(this)
    }
}
