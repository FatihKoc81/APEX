package com.apex.canlidublaj

import android.service.notification.NotificationListenerService

/**
 * Only exists so the user can grant "notification access": Android then lets this app read which film app is playing
 * and at which second (MediaSession position), to speak each Turkish line in sync. No notification is read or kept.
 */
class MediaListener : NotificationListenerService()
