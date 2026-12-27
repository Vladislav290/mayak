package io.github.mayak.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.mayak.MainActivity
import io.github.mayak.R
import io.github.mayak.core.Peer
import io.github.mayak.tr

object Notes {
    const val SERVICE = 1
    const val ALERT = 2
    private const val QUIET = "service"
    private const val ASKED = "asked"
    private const val LOUD = "alert"
    private const val EDGE = "edge"

    fun channels(c: Context) {
        val m = c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(QUIET, tr("Телефон на связи", "Phone is reachable"), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        m.createNotificationChannel(NotificationChannel(ASKED, tr("Кто искал этот телефон", "Who looked for this phone"), NotificationManager.IMPORTANCE_DEFAULT))
        m.createNotificationChannel(NotificationChannel(EDGE, tr("Телефон пересёк границу", "A phone crossed a zone"), NotificationManager.IMPORTANCE_HIGH))
        m.createNotificationChannel(
            NotificationChannel(LOUD, tr("Сигнал и сообщения владельца", "Siren and owner's messages"), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    private fun home(c: Context): PendingIntent = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    fun service(c: Context, text: String): Notification = Notification.Builder(c, QUIET).setSmallIcon(R.drawable.ic_stat)
        .setContentTitle(tr("Маяк на связи", "Mayak is reachable")).setContentText(text).setContentIntent(home(c)).setOngoing(true).setShowWhen(false).build()

    /** Whoever carries this phone always learns that its position was asked for. This cannot be switched off from afar. */
    fun asked(c: Context, tag: String, text: String) {
        val note = Notification.Builder(c, ASKED).setSmallIcon(R.drawable.ic_stat).setContentTitle(tr("Маяк", "Mayak")).setContentText(text)
            .setContentIntent(home(c)).setAutoCancel(true).build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(tag, 10, note) }
    }

    private fun show(c: Context, tag: String, id: Int, n: Notification) = runCatching { c.getSystemService(NotificationManager::class.java).notify(tag, id, n) }

    /** Another phone wants to follow this one for longer. Nothing is sent until somebody here presses the button. */
    fun consent(c: Context, p: Peer) {
        val yes = PendingIntent.getBroadcast(c, p.id.hashCode(), Intent(c, AllowReceiver::class.java).putExtra("id", p.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = tr("Просит: ", "Asks for: ") + Keeper.words(p.theirs)
        show(c, p.id, 11, Notification.Builder(c, EDGE).setSmallIcon(R.drawable.ic_stat).setContentTitle(tr("«${p.name}» хочет видеть, где этот телефон", "“${p.name}” wants to follow this phone")).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(home(c)).addAction(Notification.Action.Builder(null, tr("Разрешить", "Allow"), yes).build()).build())
    }

    fun unask(c: Context, id: String) = c.getSystemService(NotificationManager::class.java).cancel(id, 11)

    fun crossed(c: Context, p: Peer, title: String) {
        val open = PendingIntent.getActivity(c, p.id.hashCode(), Intent(c, MainActivity::class.java).putExtra("peer", p.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        show(c, p.id, 12, Notification.Builder(c, EDGE).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(tr("Нажми, чтобы увидеть на карте", "Tap to see it on the map"))
            .setCategory(Notification.CATEGORY_STATUS).setContentIntent(open).setAutoCancel(true).build())
    }

    fun alert(c: Context, title: String, text: String, open: Intent) {
        val go = PendingIntent.getActivity(c, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = Notification.Builder(c, LOUD).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(go).setFullScreenIntent(go, true).setAutoCancel(true).build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(ALERT, note) }
    }

    fun hush(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(ALERT)
}