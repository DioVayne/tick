package nl.detussenpartij.tick.core.notify

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.StatusBarNotification

/** What stands on the screen, without the summary of the group (`Ringing`), which the phone only draws around them. */
fun NotificationManager.shown(): List<StatusBarNotification> = activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

/** The summary, when it stands there. */
fun NotificationManager.summary(): StatusBarNotification? = activeNotifications.singleOrNull { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
