package com.krishna.sleeptimer

import android.service.notification.NotificationListenerService

/**
 * Optional NotificationListenerService so MediaSessionManager.getActiveSessions()
 * can directly call transportControls.stop() / .pause() on every active player.
 */
class SleepMediaListenerService : NotificationListenerService()
