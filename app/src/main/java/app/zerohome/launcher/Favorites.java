package app.zerohome.launcher;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Favorites {
    static final int VISIBLE_LIMIT = 6;
    private static final int EXPANDED_LIMIT = VISIBLE_LIMIT * 2;
    private static final String[] STARTER = {
            "com.android.chrome", "com.google.android.youtube", "org.telegram.messenger",
            "com.whatsapp", "com.imo.android.imoim", "com.samsung.android.calendar"
    };

    private Favorites() {}

    static List<AppCatalog.App> select(List<AppCatalog.App> ranked, Map<String, Integer> scores,
                                       boolean starterFirst) {
        List<AppCatalog.App> favorites = new ArrayList<>(EXPANDED_LIMIT);
        Set<String> included = new HashSet<>();
        if (starterFirst) {
            fillFromStarter(ranked, favorites, included);
        }
        for (AppCatalog.App app : ranked) {
            String name = app.component().getPackageName();
            if (favorites.size() >= EXPANDED_LIMIT || scores.getOrDefault(name, 0) <= 0) {
                break;
            }
            if (included.add(name)) {
                favorites.add(app);
            }
        }
        if (favorites.size() < VISIBLE_LIMIT) {
            fillFromStarter(ranked, favorites, included);
        }
        return favorites;
    }

    private static void fillFromStarter(List<AppCatalog.App> apps, List<AppCatalog.App> favorites,
                                        Set<String> included) {
        Map<String, AppCatalog.App> installed = new HashMap<>();
        for (AppCatalog.App app : apps) {
            installed.putIfAbsent(app.component().getPackageName(), app);
        }
        for (String packageName : STARTER) {
            AppCatalog.App app = installed.get(packageName);
            if (app == null && "com.samsung.android.calendar".equals(packageName)) {
                app = installed.get("com.google.android.calendar");
            }
            if (app != null && included.add(app.component().getPackageName())) {
                favorites.add(app);
                if (favorites.size() == VISIBLE_LIMIT) {
                    break;
                }
            }
        }
    }
}
