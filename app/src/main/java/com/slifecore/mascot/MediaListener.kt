package com.slifecore.mascot

import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ApplicationInfo
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.os.BundleCompat

/**
 * 「通知へのアクセス」を許可してもらうためのサービス。
 * - 再生中の曲名と再生状態を知る（MediaSessionManager。一緒に聴くモード）
 * - 通知が届いたことをキャラに伝える（通知を知らせるモード）。使うのはアプリ名と件名だけで、本文は使わない
 */
class MediaListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        sbn ?: return
        val svc = MascotService.instance ?: return
        if (!Prefs(this).notifyMode) return
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        // メッセージアプリ（LINE・Slack・Discord など）は、サイレントにしたトークや着信も必ず知らせる
        val messenger = isMessenger(sbn, n)
        val call = messenger && n.category == Notification.CATEGORY_CALL
        // 知らせなくてよいもの：消せない通知（音楽の再生中など）・まとめ用の通知・進み具合・システムの通知
        if (!call && (sbn.isOngoing || !sbn.isClearable)) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (!messenger && n.category in SKIP_CATEGORIES) return
        if (rankingMap != null) {
            val r = Ranking()
            if (rankingMap.getRanking(sbn.key, r)) {
                // おやすみモードで止められている通知は、メッセージアプリでも知らせない
                if (!r.matchesInterruptionFilter()) return
                // 通知を「オフ」にしたものは知らせない。音の鳴らない通知は、メッセージアプリだけ知らせる
                if (r.importance == NotificationManager.IMPORTANCE_NONE) return
                if (!messenger && r.importance < NotificationManager.IMPORTANCE_DEFAULT) return
            }
        }
        svc.onNotificationPosted(sbn, appName(sbn), messenger)
    }

    /** メッセージアプリの通知か（種類が「メッセージ」・メッセージの形の通知・よく使われるメッセージアプリ） */
    private fun isMessenger(sbn: StatusBarNotification, n: Notification): Boolean {
        if (n.category == Notification.CATEGORY_MESSAGE) return true
        val template = n.extras?.getString(Notification.EXTRA_TEMPLATE) ?: ""
        if (template.endsWith("MessagingStyle")) return true
        return sbn.packageName in MESSENGERS
    }

    /**
     * 通知を出したアプリの名前。
     * まず通知の中に入っているアプリの情報から取り、だめならアプリの一覧（ホーム画面に出るアプリ）から取る。
     */
    private fun appName(sbn: StatusBarNotification): String {
        try {
            val info = sbn.notification?.extras?.let { BundleCompat.getParcelable(it, "android.appInfo", ApplicationInfo::class.java) }
            if (info != null) return packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            // 次の方法へ
        }
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: Exception) {
            sbn.packageName.substringAfterLast('.')
        }
    }

    companion object {
        /** よく使われるメッセージアプリ（通知の種類を書いていないアプリもあるため） */
        private val MESSENGERS = setOf(
            "jp.naver.line.android", // LINE
            "com.Slack", // Slack
            "com.discord", // Discord
            "com.microsoft.teams", // Teams
            "com.google.android.apps.dynamite", // Google Chat
            "com.google.android.apps.messaging", // メッセージ（SMS）
            "com.facebook.orca", // Messenger
            "com.whatsapp", // WhatsApp
            "org.telegram.messenger", // Telegram
            "com.kakao.talk", // カカオトーク
            "com.viber.voip", // Viber
            "com.chatwork.android", // Chatwork
        )

        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_STATUS,
        )
    }
}
