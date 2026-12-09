package com.slifecore.mascot

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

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

    /** 通知を出したアプリの名前（通知の中に入っている情報から取る） */
    private fun appName(sbn: StatusBarNotification): String = try {
        Notification.Builder.recoverBuilder(this, sbn.notification).loadHeaderAppName().toString()
    } catch (e: Exception) {
        sbn.packageName.substringAfterLast('.')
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
