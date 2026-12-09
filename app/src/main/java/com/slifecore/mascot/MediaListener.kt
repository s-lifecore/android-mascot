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
        // 知らせなくてよいもの：消せない通知（音楽の再生中など）・まとめ用の通知・進み具合・システムの通知
        if (sbn.isOngoing || !sbn.isClearable) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category in SKIP_CATEGORIES) return
        // 音の鳴らない通知・「通知を鳴らさない（おやすみモード）」で止められている通知も知らせない
        if (rankingMap != null) {
            val r = Ranking()
            if (rankingMap.getRanking(sbn.key, r)) {
                if (!r.matchesInterruptionFilter()) return
                if (r.importance < NotificationManager.IMPORTANCE_DEFAULT) return
            }
        }
        svc.onNotificationPosted(sbn, appName(sbn))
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
        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_STATUS,
        )
    }
}
