package app.zerohome.launcher;

import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Process;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class AppCatalog {
    record App(ComponentName component, String label, int category) {}

    private AppCatalog() {}

    static boolean hasUsageAccess(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName())
                == AppOpsManager.MODE_ALLOWED;
    }

    static List<App> load(Context context) {
        PackageManager packages = context.getPackageManager();
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<App> apps = new ArrayList<>();
        for (ResolveInfo resolved : packages.queryIntentActivities(launcherIntent, 0)) {
            String packageName = resolved.activityInfo.packageName;
            if (packageName.equals(context.getPackageName())) {
                continue;
            }
            String label = switch (packageName) {
                case "com.google.android.apps.authenticator2" -> "Google Authenticator";
                case "com.azure.authenticator" -> "Microsoft Authenticator";
                default -> resolved.loadLabel(packages).toString().trim();
            };
            apps.add(new App(new ComponentName(packageName, resolved.activityInfo.name),
                    label.isEmpty() ? packageName : label, resolved.activityInfo.applicationInfo.category));
        }

        Collator labels = Collator.getInstance(
                context.getResources().getConfiguration().getLocales().get(0));
        apps.sort(Comparator.comparing(App::label, labels)
                .thenComparing(app -> app.component().flattenToString()));
        return apps;
    }

    static List<App> ranked(List<App> apps, Map<String, Integer> scores, List<String> previousOrder) {
        if (scores.isEmpty() && previousOrder.isEmpty()) {
            return apps;
        }
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 0; i < previousOrder.size(); i++) {
            positions.put(previousOrder.get(i), i);
        }
        List<App> ranked = new ArrayList<>(apps);
        // Apps absent from the previous ranking keep their catalog order on ties.
        ranked.sort(Comparator.<App>comparingInt(
                app -> scores.getOrDefault(app.component().getPackageName(), 0)).reversed()
                .thenComparingInt(app -> positions.getOrDefault(
                        app.component().getPackageName(), Integer.MAX_VALUE)));
        return ranked;
    }
}
