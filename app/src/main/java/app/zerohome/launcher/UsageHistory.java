package app.zerohome.launcher;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

final class UsageHistory extends SQLiteOpenHelper {
    static final long PERIOD_MS = TimeUnit.HOURS.toMillis(24);
    private static final long EVENT_DELAY_MS = 1500;
    private static final long EVENT_HISTORY_MS = TimeUnit.DAYS.toMillis(7);
    private static final int FAVORITE_CARRY = 5;
    private static final String INITIAL = "initial";
    record Ranking(Map<HomeProfiles.Country, Map<String, Integer>> countries,
                   Map<String, Integer> initial,
                   Map<HomeProfiles.Country, List<String>> orders, long nextRefreshAt) {}
    private record Mode(long since, String country) {}
    private record Open(String country, String packageName) {}
    private record Sample(Map<Long, Map<Open, Integer>> periods, String foreground) {}

    UsageHistory(Context context) {
        super(context, "usage_history.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE modes (timestamp INTEGER PRIMARY KEY, country TEXT NOT NULL)");
        db.execSQL("CREATE TABLE metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
        for (String table : new String[] {"counts", "ranking"}) {
            db.execSQL("CREATE TABLE " + table + " (country TEXT NOT NULL, package TEXT NOT NULL,"
                    + " opens INTEGER NOT NULL, PRIMARY KEY (country, package))");
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Unsupported usage history migration");
    }

    void recordMode(HomeProfiles.Country mode, long timestamp) {
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor last = db.rawQuery("SELECT country FROM modes ORDER BY timestamp DESC LIMIT 1", null)) {
            if (last.moveToFirst() && mode.name().equals(last.getString(0))) {
                return;
            }
        }
        db.execSQL("INSERT OR REPLACE INTO modes VALUES (?, ?)", new Object[]{timestamp, mode.name()});
    }

    Ranking refresh(Context context, boolean hasAccess, List<AppCatalog.App> apps) {
        SQLiteDatabase db = getWritableDatabase();
        if (hasAccess) {
            collect(context, db, apps);
        }
        Map<HomeProfiles.Country, Map<String, Integer>> ranks = new EnumMap<>(HomeProfiles.Country.class);
        Map<HomeProfiles.Country, List<String>> orders = new EnumMap<>(HomeProfiles.Country.class);
        for (HomeProfiles.Country country : HomeProfiles.Country.values()) {
            ranks.put(country, new HashMap<>());
            orders.put(country, readOrder(db, country));
        }
        Map<String, Integer> initial = new HashMap<>();
        try (Cursor rows = db.rawQuery("SELECT country, package, opens FROM ranking", null)) {
            while (rows.moveToNext()) {
                String key = rows.getString(0);
                Map<String, Integer> counts = INITIAL.equals(key)
                        ? initial : ranks.get(HomeProfiles.Country.valueOf(key));
                counts.put(rows.getString(1), rows.getInt(2));
            }
        }
        long period = Long.parseLong(getMetadata(db, "score_period_start", "0"));
        long nextRefresh = hasAccess && period > 0 ? period + PERIOD_MS + EVENT_DELAY_MS : 0;
        return new Ranking(ranks, initial, orders, nextRefresh);
    }

    private void collect(Context context, SQLiteDatabase db, List<AppCatalog.App> apps) {
        List<Mode> modes = new ArrayList<>();
        try (Cursor rows = db.rawQuery("SELECT timestamp, country FROM modes ORDER BY timestamp", null)) {
            while (rows.moveToNext()) {
                modes.add(new Mode(rows.getLong(0), rows.getString(1)));
            }
        }
        if (modes.isEmpty()) {
            return;
        }
        // Give the usage service time to publish events before advancing the cursor.
        long end = System.currentTimeMillis() - EVENT_DELAY_MS;
        long firstMode = modes.get(0).since();
        long previousPeriod = Long.parseLong(getMetadata(db, "score_period_start", "0"));
        long period = previousPeriod == 0 ? Math.max(end, firstMode) : previousPeriod;
        long oldest = end - EVENT_HISTORY_MS;
        long cursor = Long.parseLong(getMetadata(db, "cursor", Long.toString(firstMode)));
        long start = Math.max(Math.max(cursor, period), oldest);
        Set<String> launchable = new HashSet<>();
        for (AppCatalog.App app : apps) {
            launchable.add(app.component().getPackageName());
        }
        Sample initial = null;
        if (getMetadata(db, "initial_usage_loaded", "").isEmpty()) {
            long last = Math.min(end, firstMode);
            initial = oldest < last
                    ? sample(context, Collections.singletonList(new Mode(oldest, INITIAL)),
                            oldest, last, "", launchable, 0)
                    : new Sample(Collections.emptyMap(), "");
        }
        String foreground = start == cursor ? getMetadata(db, "foreground", "") : "";
        Sample current = end > start ? sample(context, modes, start, end,
                foreground, launchable, period) : null;
        if (initial == null && current == null && previousPeriod != 0) {
            return;
        }
        db.beginTransaction();
        try {
            if (previousPeriod == 0) {
                // Upgrade from lifetime counts without dropping the previously visible order.
                resetLiveScores(db, apps, true);
            }
            if (getMetadata(db, "rank_order_initialized", "").isEmpty()) {
                for (HomeProfiles.Country country : HomeProfiles.Country.values()) {
                    if (readOrder(db, country).isEmpty()) {
                        saveOrder(db, country, AppCatalog.ranked(
                                apps, countryScores(db, country), Collections.emptyList()));
                    }
                }
                writeMetadata(db, "rank_order_initialized", "1");
            }
            if (initial != null) {
                addCounts(db, initial.periods().getOrDefault(0L, Collections.emptyMap()));
                db.execSQL("INSERT OR REPLACE INTO ranking SELECT country, package, opens"
                        + " FROM counts WHERE country = ?", new Object[]{INITIAL});
                writeMetadata(db, "initial_usage_loaded", "1");
            }
            if (current != null) {
                long activePeriod = periodFor(end, period);
                for (var entry : current.periods().entrySet()) {
                    if (entry.getKey() > period) {
                        closeThrough(db, apps, period, entry.getKey());
                        period = entry.getKey();
                    }
                    addCounts(db, entry.getValue());
                }
                if (activePeriod > period) {
                    closeThrough(db, apps, period, activePeriod);
                    period = activePeriod;
                }
                writeMetadata(db, "cursor", Long.toString(end));
                writeMetadata(db, "foreground", current.foreground());
            }
            writeMetadata(db, "score_period_start", Long.toString(period));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private Sample sample(Context context, List<Mode> modes, long start, long end,
                          String foreground, Set<String> launchable, long origin) {
        UsageEvents events;
        try {
            events = context.getSystemService(UsageStatsManager.class).queryEvents(start, end);
        } catch (SecurityException revoked) {
            return null;
        }
        if (events == null) {
            return null;
        }
        Map<Long, Map<Open, Integer>> periods = new TreeMap<>();
        UsageEvents.Event event = new UsageEvents.Event();
        int modeIndex = 0;
        while (events.getNextEvent(event)) {
            if (event.getEventType() == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                    || event.getEventType() == UsageEvents.Event.DEVICE_SHUTDOWN) {
                foreground = "";
            } else if (event.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) {
                String name = event.getPackageName();
                if (name == null || name.equals(foreground)) {
                    continue;
                }
                foreground = name;
                if (!launchable.contains(name)) {
                    continue;
                }
                while (modeIndex + 1 < modes.size()
                        && modes.get(modeIndex + 1).since() <= event.getTimeStamp()) {
                    modeIndex++;
                }
                long bucket = origin == 0 ? 0 : periodFor(event.getTimeStamp(), origin);
                periods.computeIfAbsent(bucket, key -> new HashMap<>())
                        .merge(new Open(modes.get(modeIndex).country(), name), 1, Integer::sum);
            }
        }
        return new Sample(periods, foreground);
    }

    private static long periodFor(long timestamp, long origin) {
        return origin + Math.floorDiv(timestamp - origin, PERIOD_MS) * PERIOD_MS;
    }

    private void closeThrough(SQLiteDatabase db, List<AppCatalog.App> apps, long period, long next) {
        closePeriod(db, apps);
        if (next - period > PERIOD_MS) {
            // After one empty period the only scores left are the favorite carry values.
            closePeriod(db, apps);
        }
    }

    private void closePeriod(SQLiteDatabase db, List<AppCatalog.App> apps) {
        db.execSQL("DELETE FROM ranking WHERE country <> ?", new Object[]{INITIAL});
        db.execSQL("INSERT INTO ranking SELECT country, package, opens FROM counts WHERE country <> ?",
                new Object[]{INITIAL});
        resetLiveScores(db, apps, false);
    }

    private void resetLiveScores(SQLiteDatabase db, List<AppCatalog.App> apps, boolean migration) {
        db.execSQL("DELETE FROM counts WHERE country <> ?", new Object[]{INITIAL});
        for (HomeProfiles.Country country : HomeProfiles.Country.values()) {
            Map<String, Integer> scores = countryScores(db, country);
            if (migration && scores.isEmpty()) {
                continue;
            }
            List<AppCatalog.App> ranked = AppCatalog.ranked(apps, scores, readOrder(db, country));
            saveOrder(db, country, ranked);
            List<AppCatalog.App> favorites = Favorites.select(ranked, scores, false);
            int limit = Math.min(favorites.size(), Favorites.VISIBLE_LIMIT);
            for (int i = 0; i < limit; i++) {
                String name = favorites.get(i).component().getPackageName();
                db.execSQL("INSERT INTO counts VALUES (?, ?, ?)",
                        new Object[]{country.name(), name, FAVORITE_CARRY});
            }
        }
    }

    private static Map<String, Integer> countryScores(SQLiteDatabase db, HomeProfiles.Country country) {
        Map<String, Integer> scores = new HashMap<>();
        try (Cursor rows = db.rawQuery("SELECT package, opens FROM ranking WHERE country = ?",
                new String[]{country.name()})) {
            while (rows.moveToNext()) {
                scores.put(rows.getString(0), rows.getInt(1));
            }
        }
        return scores;
    }

    private static List<String> readOrder(SQLiteDatabase db, HomeProfiles.Country country) {
        String saved = getMetadata(db, "rank_order_" + country.name(), "");
        return saved.isEmpty() ? Collections.emptyList() : List.of(saved.split("\n"));
    }

    private static void saveOrder(SQLiteDatabase db, HomeProfiles.Country country, List<AppCatalog.App> apps) {
        List<String> packages = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (AppCatalog.App app : apps) {
            String name = app.component().getPackageName();
            if (seen.add(name)) {
                packages.add(name);
            }
        }
        writeMetadata(db, "rank_order_" + country.name(), String.join("\n", packages));
    }

    private void addCounts(SQLiteDatabase db, Map<Open, Integer> increments) {
        for (var entry : increments.entrySet()) {
            Open open = entry.getKey();
            db.execSQL("INSERT OR IGNORE INTO counts VALUES (?, ?, 0)",
                    new Object[]{open.country(), open.packageName()});
            db.execSQL("UPDATE counts SET opens = opens + ? WHERE country = ? AND package = ?",
                    new Object[]{entry.getValue(), open.country(), open.packageName()});
        }
    }

    private static String getMetadata(SQLiteDatabase db, String key, String fallback) {
        try (Cursor row = db.rawQuery("SELECT value FROM metadata WHERE key = ?", new String[]{key})) {
            return row.moveToFirst() ? row.getString(0) : fallback;
        }
    }

    private static void writeMetadata(SQLiteDatabase db, String key, String value) {
        db.execSQL("INSERT OR REPLACE INTO metadata VALUES (?, ?)", new Object[]{key, value});
    }
}
