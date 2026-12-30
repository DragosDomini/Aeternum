package com.cyndyr.crossworlds.audio

import android.service.notification.NotificationListenerService

/**
 * Lightweight listener service required by Android's MediaSessionManager
 * to allow Aeternum Media Player to query active media session metadata
 * (song title, artist, track duration, and position) from phone audio apps.
 */
class AeternumMediaNotificationListener : NotificationListenerService()
