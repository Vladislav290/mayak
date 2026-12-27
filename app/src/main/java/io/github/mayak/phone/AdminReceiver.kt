package io.github.mayak.phone

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context

/**
 * While this is an active device administrator, Android refuses to uninstall the app: the admin has to be turned off
 * first, and turning it off is held behind the owner's passcode. This is the usual anti-theft guard, nothing more; the
 * app never locks or wipes the phone on its own.
 */
class AdminReceiver : DeviceAdminReceiver()

object Admin {
    fun who(c: Context) = ComponentName(c, AdminReceiver::class.java)

    fun on(c: Context): Boolean =
        c.getSystemService(android.app.admin.DevicePolicyManager::class.java).isAdminActive(who(c))

    /** Lets the owner lock the screen of this phone from one of their own paired phones. */
    fun lockScreen(c: Context): Boolean = runCatching {
        val dpm = c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        if (!dpm.isAdminActive(who(c))) return false
        dpm.lockNow(); true
    }.getOrDefault(false)

    fun remove(c: Context) = runCatching {
        c.getSystemService(android.app.admin.DevicePolicyManager::class.java).removeActiveAdmin(who(c))
    }
}
