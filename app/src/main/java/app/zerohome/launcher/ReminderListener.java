package app.zerohome.launcher;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.os.Bundle;
import android.os.Process;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class ReminderListener extends NotificationListenerService {
    record Reminder(String key, String title, long postedAt, PendingIntent open, String packageName) {}

    private static volatile List<Reminder> current = Collections.emptyList();
    private static Runnable onChange;

    static List<Reminder> active() {
        return current;
    }

    static void watch(Runnable listener) {
        onChange = listener;
    }

    static boolean hasAccess(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager.isNotificationListenerAccessGranted(new ComponentName(context, ReminderListener.class));
    }

    @Override public void onListenerConnected() {
        refresh();
    }

    @Override public void onListenerDisconnected() {
        publish(Collections.emptyList());
    }

    @Override public void onNotificationPosted(StatusBarNotification notification) {
        if (fromReminderApp(notification)) {
            refresh();
        }
    }

    @Override public void onNotificationRemoved(StatusBarNotification notification) {
        if (fromReminderApp(notification)) {
            refresh();
        }
    }

    private void refresh() {
        StatusBarNotification[] active;
        try {
            active = getActiveNotifications();
        } catch (SecurityException unavailable) {
            publish(Collections.emptyList());
            return;
        }
        List<Reminder> reminders = new ArrayList<>();
        if (active != null) {
            for (StatusBarNotification notification : active) {
                if (!fromReminderApp(notification)) {
                    continue;
                }
                Notification alert = notification.getNotification();
                if ((alert.flags & (Notification.FLAG_GROUP_SUMMARY | Notification.FLAG_FOREGROUND_SERVICE)) != 0
                        || alert.extras == null) {
                    continue;
                }
                Bundle extras = alert.extras;
                String title = notificationText(extras.getCharSequence(Notification.EXTRA_TITLE));
                if (title.isEmpty()) {
                    title = notificationText(extras.getCharSequence(Notification.EXTRA_TEXT));
                }
                if (!title.isEmpty()) {
                    reminders.add(new Reminder(notification.getKey(), title, notification.getPostTime(),
                            alert.contentIntent, notification.getPackageName()));
                }
            }
        }
        reminders.sort(Comparator.comparingLong(Reminder::postedAt).reversed().thenComparing(Reminder::key));
        publish(reminders);
    }

    private static boolean fromReminderApp(StatusBarNotification notification) {
        String source = notification.getPackageName();
        return Process.myUserHandle().equals(notification.getUser())
                && ("com.samsung.android.app.reminder".equals(source)
                    || "com.google.android.apps.tasks".equals(source));
    }

    private static String notificationText(CharSequence text) {
        return text == null ? "" : text.toString().trim();
    }

    private void publish(List<Reminder> reminders) {
        if (!reminders.equals(current)) {
            current = Collections.unmodifiableList(reminders);
            if (onChange != null) {
                onChange.run();
            }
        }
    }
}
