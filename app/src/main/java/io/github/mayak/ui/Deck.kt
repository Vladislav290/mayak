package io.github.mayak.ui

import android.content.Context
import android.location.Geocoder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mayak.core.Book
import io.github.mayak.core.Fix
import io.github.mayak.core.Geo
import io.github.mayak.core.Node
import io.github.mayak.core.Peer
import io.github.mayak.core.Seal
import io.github.mayak.core.Zone
import io.github.mayak.near.NearView
import io.github.mayak.phone.Feel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

enum class Page { HOME, FAMILY, PAIR, NEAR, SETTINGS, WELCOME }

/** What the screens need from the phone. Tests give their own answers. */
interface Hands {
    val near: StateFlow<NearView>
    suspend fun whereAmI(better: (Fix) -> Unit): Fix?
    fun nearStart(session: String, loud: Boolean)
    fun nearStop()
    fun listen(on: Boolean)
    fun route(to: Fix, name: String)
    fun scan(got: (String?) -> Unit)
    fun copy(text: String)
    /** Google's Find Hub: strangers' phones help there, but only in Google's own app. */
    fun googleFind() {}
    fun googleOffline() {}
    fun paste(): String
    fun checks(): List<Check>

    /** Lets a paired phone follow this one, or stops it, and tells it so. */
    fun allowWatch(id: String, yes: Boolean)

    /** Whether the app is an active device administrator, which blocks ordinary uninstall. */
    fun deviceAdmin(): Boolean
    fun setDeviceAdmin(on: Boolean)

    /** Whether a VPN (Tailscale) tunnel is up right now, and a way to the system VPN settings. */
    fun vpnActive(): Boolean
    fun openVpn()

    /** Opens Tailscale, or its page in the store when it is not installed. */
    fun openTailscale()

    /** State of Shizuku for holding Tailscale on: "no_service", "need_grant" or "ready". */
    fun shizuku(): String
    fun vpnHeld(): Boolean
    fun setVpnHold(on: Boolean): Boolean
    fun requestShizuku()

    /** Looks for the own relay in the home network. */
    suspend fun findServer(): Boolean

    /** The fastest refresh rate of this screen. */
    fun topHz(): Int
}

/** One thing that has to be right for this phone to be found. */
class Check(val title: String, val note: String, val ok: Boolean?, val vital: Boolean = true, val fix: () -> Unit)

/** The state shared by all screens. */
class Deck(val book: Book, val node: Node, val feel: Feel, val hands: Hands, val scope: CoroutineScope, private val c: Context?) {
    var page by mutableStateOf(if (book.now.prefs.welcomed) Page.HOME else Page.WELCOME)
    var chosen by mutableStateOf(book.now.peers.firstOrNull()?.id)
    var my by mutableStateOf<Fix?>(null)
    var seeking by mutableStateOf(false)
    var focus by mutableStateOf<Focus?>(null)
    var nearSession = ""

    /** The zone being drawn right now, before it is switched on. */
    var draft by mutableStateOf<Zone?>(null)

    fun fit(z: Zone) = look(*Geo.ring(z.lat, z.lon, z.radius, 8).map { Fix(it[1], it[0], 5f, 0) }.toTypedArray())
    private var wishes by mutableIntStateOf(0)

    fun look(vararg f: Fix?) { val p = f.filterNotNull(); if (p.isNotEmpty()) focus = Focus(++wishes, p) }

    fun findMe() {
        if (seeking) return
        seeking = true
        scope.launch(Dispatchers.Main) {
            var first = true
            val f = hands.whereAmI { my = it; if (first && chosen == null) look(it); first = false }
            seeking = false
            if (f == null) feel.fail() else { my = f; if (chosen == null) look(f); feel.drop() }
        }
    }

    fun nearOpen(p: Peer) {
        nearSession = Seal.newId()
        val loud = book.now.prefs.loudPulse
        node.near(p.id, true, nearSession, loud)
        hands.nearStart(nearSession, loud)
        page = Page.NEAR
    }

    fun nearLoud(p: Peer, loud: Boolean) {
        book.prefs { it.copy(loudPulse = loud) }
        node.near(p.id, true, nearSession, loud)
        hands.nearStart(nearSession, loud)
    }

    fun nearClose(p: Peer?) {
        hands.nearStop()
        if (p != null) node.near(p.id, false, nearSession, false)
        page = Page.HOME
    }

    /** Street and town for a position. The country also decides whose aerial photos the satellite map may use. */
    fun name(p: Peer) {
        val f = p.fix ?: return
        val ctx = c ?: return
        scope.launch(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            val a = runCatching { Geocoder(ctx, Locale.getDefault()).getFromLocation(f.lat, f.lon, 1)?.firstOrNull() }.getOrNull() ?: return@launch
            val street = listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(" ")
            val text = listOf(street, a.locality ?: a.subAdminArea ?: a.adminArea.orEmpty()).filter { it.isNotBlank() }.joinToString(", ")
            book.peer(p.id) { if (it.fix?.at == f.at) it.copy(address = text, country = a.countryCode.orEmpty().lowercase()) else it }
        }
    }
}