package io.github.mayak.phone

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import rikka.shizuku.Shizuku

/**
 * Keeps Tailscale switched on without being able to be turned off by accident. It uses Shizuku (or a compatible fork
 * such as Sui or Shevery), which lends the app shell rights for a moment: with them it sets Tailscale as Android's
 * always-on VPN with lockdown. No root, no fork of Tailscale. The owner passcode guards turning this off inside Mayak.
 */
object Tailscale {
    const val PKG = "com.tailscale.ipn"

    enum class Shiz { NO_SERVICE, NEED_GRANT, READY }

    fun installed(c: Context): Boolean = runCatching { c.packageManager.getPackageInfo(PKG, 0); true }.getOrDefault(false)

    /** The state of Shizuku right now. */
    fun shiz(): Shiz = runCatching {
        when {
            !Shizuku.pingBinder() || Shizuku.isPreV11() -> Shiz.NO_SERVICE
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> Shiz.READY
            else -> Shiz.NEED_GRANT
        }
    }.getOrDefault(Shiz.NO_SERVICE)

    fun request(code: Int) { runCatching { Shizuku.requestPermission(code) } }

    /** Runs a shell line with Shizuku's rights; true on exit code 0. The method is hidden in the API, so it is called by name. */
    private fun shell(cmd: String): Boolean = runCatching {
        val make = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java).apply { isAccessible = true }
        val proc = make.invoke(null, arrayOf("sh", "-c", cmd), null, null)!!
        proc.javaClass.getMethod("waitFor").invoke(proc) as Int == 0
    }.getOrDefault(false)

    /** Makes Tailscale the always-on VPN with lockdown, or clears it. Needs Shizuku ready. */
    fun hold(on: Boolean): Boolean {
        if (shiz() != Shiz.READY) return false
        return if (on) shell("settings put secure always_on_vpn_app $PKG; settings put secure always_on_vpn_lockdown 1")
        else shell("settings put secure always_on_vpn_lockdown 0; settings delete secure always_on_vpn_app")
    }

    /** True while Tailscale really is the always-on VPN. Reading a secure setting needs no permission. */
    fun held(c: Context): Boolean = runCatching { Settings.Secure.getString(c.contentResolver, "always_on_vpn_app") == PKG }.getOrDefault(false)
}
