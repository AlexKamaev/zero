package app.zerohome.launcher;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Attendees;
import android.provider.CalendarContract.Instances;
import android.util.Log;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class AgendaMonitor {
    private static final long ONE_DAY_MS = TimeUnit.HOURS.toMillis(24);
    record Event(long id, String title, long begin, long end, boolean allDay) {}
    private record Schedule(List<Event> events, long refreshAt) {}

    private final Context context;
    private final Executor loader;
    private final Consumer<List<Event>> update;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable requery = this::refresh;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) {
            handler.removeCallbacks(requery);
            handler.postDelayed(requery, 180);
        }
    };
    private boolean running;
    private boolean observing;
    private int request;

    AgendaMonitor(Context context, Executor loader, Consumer<List<Event>> update) {
        this.context = context;
        this.loader = loader;
        this.update = update;
    }

    static boolean hasAccess(Context context) {
        return context.checkSelfPermission(Manifest.permission.READ_CALENDAR)
                == PackageManager.PERMISSION_GRANTED;
    }

    void resume() {
        running = true;
        refresh();
    }

    void pause() {
        running = false;
        request++;
        handler.removeCallbacks(requery);
        if (observing) {
            context.getContentResolver().unregisterContentObserver(observer);
            observing = false;
        }
    }

    void refresh() {
        if (!running) {
            return;
        }
        handler.removeCallbacks(requery);
        int version = ++request;
        if (!hasAccess(context)) {
            update.accept(Collections.emptyList());
            return;
        }
        if (!observing) {
            try {
                context.getContentResolver().registerContentObserver(CalendarContract.CONTENT_URI, true, observer);
                observing = true;
            } catch (SecurityException revoked) {
                update.accept(Collections.emptyList());
                return;
            }
        }
        loader.execute(() -> {
            Schedule schedule = upcomingEvents(context);
            handler.post(() -> {
                if (running && request == version) {
                    update.accept(schedule.events());
                    handler.postDelayed(requery,
                            Math.max(1000, schedule.refreshAt() - System.currentTimeMillis()));
                }
            });
        });
    }

    private static Schedule upcomingEvents(Context context) {
        ZoneId zone = ZoneId.systemDefault();
        long now = System.currentTimeMillis();
        long horizon = now + ONE_DAY_MS;
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        long tomorrow = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long allDayStart = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long lookAhead = horizon + ONE_DAY_MS;
        long allDayEnd = Instant.ofEpochMilli(lookAhead).atZone(zone).toLocalDate()
                .plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long refreshAt = tomorrow;
        List<Event> events = new ArrayList<>();
        String[] columns = {Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END,
                Instances.ALL_DAY, Instances.STATUS, Instances.SELF_ATTENDEE_STATUS};
        try (Cursor rows = Instances.query(context.getContentResolver(), columns,
                Math.min(now, allDayStart), Math.max(lookAhead, allDayEnd))) {
            while (rows != null && rows.moveToNext()) {
                if (rows.getInt(5) == Instances.STATUS_CANCELED
                        || rows.getInt(6) == Attendees.ATTENDEE_STATUS_DECLINED) {
                    continue;
                }
                long begin = rows.getLong(2);
                long end = rows.getLong(3);
                boolean allDay = rows.getInt(4) != 0;
                // All-day dates are stored at UTC midnight, unlike timed events.
                long startsAt = allDay ? localMidnight(begin, zone) : begin;
                long expiresAt = allDay ? localMidnight(end, zone) : Math.max(begin, end) + 1;
                if (expiresAt <= now) {
                    continue;
                }
                if (startsAt > horizon) {
                    refreshAt = Math.min(refreshAt, startsAt - ONE_DAY_MS);
                } else {
                    events.add(new Event(rows.getLong(0), rows.getString(1), begin, end, allDay));
                    refreshAt = Math.min(refreshAt, expiresAt);
                }
            }
        } catch (SecurityException | IllegalArgumentException unavailable) {
            Log.w("ZeroAgenda", "Calendar access unavailable");
            return new Schedule(Collections.emptyList(), tomorrow);
        }
        events.sort(Comparator.comparingLong(event ->
                event.allDay() ? localMidnight(event.begin(), zone) : event.begin()));
        return new Schedule(events, refreshAt);
    }

    private static long localMidnight(long utcMidnight, ZoneId zone) {
        return Instant.ofEpochMilli(utcMidnight).atZone(ZoneOffset.UTC).toLocalDate()
                .atStartOfDay(zone).toInstant().toEpochMilli();
    }
}
