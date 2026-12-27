package io.github.mayak

import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.Settings
import io.github.mayak.core.Book
import io.github.mayak.core.Node
import io.github.mayak.phone.BeaconService
import io.github.mayak.phone.Keeper
import io.github.mayak.phone.Notes
import io.github.mayak.phone.SafeDisk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.Locale

class MayakApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val book by lazy { Book(SafeDisk(this), deviceName(this)) }
    val keeper by lazy { Keeper(this) }
    val node by lazy { Node(book, scope, keeper) }

    override fun onCreate() {
        super.onCreate()
        Notes.channels(this)
        if (book.now.prefs.listen && book.now.prefs.welcomed) BeaconService.start(this)
    }

    companion object {
        fun of(c: Context) = c.applicationContext as MayakApp
        fun deviceName(c: Context): String =
            runCatching { Settings.Global.getString(c.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }
}

/** Russian for those who read it, English for everyone else. */
fun tr(ru: String, en: String): String = if (Locale.getDefault().language in setOf("ru", "uk", "be", "kk")) ru else en