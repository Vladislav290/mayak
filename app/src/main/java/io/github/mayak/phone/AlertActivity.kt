package io.github.mayak.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.mayak.MayakApp
import io.github.mayak.ui.AlertScreen
import io.github.mayak.ui.MayakTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** What the finder of the lost phone sees over the lock screen. */
class AlertActivity : ComponentActivity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge()
        draw(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); draw(i) }

    private fun draw(i: Intent) {
        val siren = MayakApp.of(this).keeper.siren
        val ringing = i.getBooleanExtra("siren", false)
        val phone = i.getStringExtra("phone").orEmpty()
        setContent {
            val prefs by MayakApp.of(this).book.state.collectAsState()
            MayakTheme(prefs.prefs) {
                if (ringing) LaunchedEffect(i) { delay(800); siren.on.first { !it }; finish() }
                AlertScreen(
                    from = i.getStringExtra("from").orEmpty(), text = i.getStringExtra("text").orEmpty(), phone = phone, siren = ringing,
                    onStop = { siren.stop(); Notes.hush(this); finish() },
                    onCall = { runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))) } },
                )
            }
        }
    }

    companion object {
        fun siren(c: Context, from: String) = Intent(c, AlertActivity::class.java).putExtra("siren", true).putExtra("from", from)
        fun message(c: Context, from: String, text: String, phone: String) = Intent(c, AlertActivity::class.java).putExtra("from", from).putExtra("text", text).putExtra("phone", phone)
    }
}