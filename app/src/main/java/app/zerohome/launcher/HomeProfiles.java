package app.zerohome.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.provider.Settings;
import android.telephony.TelephonyManager;

final class HomeProfiles {
    enum Country {
        ARMENIA(R.string.armenia), RUSSIA(R.string.russia);

        final int label;

        Country(int label) {
            this.label = label;
        }
    }

    enum Group {
        COMMUNICATION(R.string.group_communication),
        FINANCE(R.string.group_finance),
        TRAVEL(R.string.group_travel),
        SHOPPING(R.string.group_shopping),
        MEDIA(R.string.group_media),
        OTHER(R.string.group_other);

        final int label;

        Group(int label) {
            this.label = label;
        }
    }

    private final Context context;
    private final SharedPreferences preferences;

    HomeProfiles(Context context) {
        this.context = context;
        preferences = context.getSharedPreferences("home_profiles", Context.MODE_PRIVATE);
    }

    boolean automatic() {
        return !preferences.contains("manual_country");
    }

    String dockOrder() {
        return preferences.getString("dock_order", "");
    }

    void saveDockOrder(String order) {
        preferences.edit().putString("dock_order", order).apply();
    }

    boolean favoritesOnly() {
        return preferences.getBoolean("favorites_only", false);
    }

    void setFavoritesOnly(boolean enabled) {
        preferences.edit().putBoolean("favorites_only", enabled).apply();
    }

    String shortcutName(AppCatalog.App app) {
        return preferences.getString("shortcut_name:" + app.component().flattenToString(), app.label());
    }

    void setShortcutName(AppCatalog.App app, String name) {
        preferences.edit().putString("shortcut_name:" + app.component().flattenToString(), name).apply();
    }

    boolean useStarterFavorites() {
        long now = System.currentTimeMillis();
        long started = preferences.getLong("favorites_start_at", 0);
        if (started == 0) {
            preferences.edit().putLong("favorites_start_at", now).apply();
            return true;
        }
        return now - started < UsageHistory.PERIOD_MS;
    }

    void choose(Country country) {
        SharedPreferences.Editor change = preferences.edit();
        if (country == null) {
            change.remove("manual_country");
        } else {
            change.putString("manual_country", country.name());
            change.putString("last_country", country.name());
        }
        change.apply();
    }

    Country country() {
        if (!automatic()) {
            return Country.valueOf(preferences.getString("manual_country", Country.ARMENIA.name()));
        }
        TelephonyManager network = context.getSystemService(TelephonyManager.class);
        Country detected = null;
        if (network != null) {
            try {
                detected = switch (network.getNetworkCountryIso()) {
                    case "am" -> Country.ARMENIA;
                    case "ru" -> Country.RUSSIA;
                    default -> null;
                };
            } catch (UnsupportedOperationException unavailable) {
                // Devices without a cellular radio use the last visible country.
            }
        }
        if (detected != null) {
            preferences.edit().putString("last_country", detected.name()).apply();
            return detected;
        }
        return Country.valueOf(preferences.getString("last_country", Country.ARMENIA.name()));
    }

    Group group(AppCatalog.App app) {
        String name = app.component().getPackageName();
        Group suggested = switch (name) {
            case "org.telegram.messenger", "com.whatsapp", "com.viber.voip",
                    "com.google.android.apps.messaging", "com.samsung.android.dialer",
                    "com.imo.android.imoim", "com.facebook.katana", "com.instagram.android",
                    "com.instagram.barcelona", "com.google.android.gm", "com.microsoft.office.outlook",
                    "com.samsung.android.app.contacts" -> Group.COMMUNICATION;
            case "am.araratbank.araratbankmobile", "am.imwallet.android", "com.gic.idpay",
                    "com.idamob.tinkoff.android", "ru.vtb24.mobilebanking.android",
                    "com.google.android.apps.walletnfcrel", "com.samsung.android.spay",
                    "ru.fns.lkfl" -> Group.FINANCE;
            case "com.google.android.apps.maps", "eu.flyone.android", "ru.yandex.taxi",
                    "ru.yandex.yandexmaps", "ru.dublgis.dgismobile", "com.taxsee.taxsee",
                    "com.flightradar24free", "earlyone.earlyone" -> Group.TRAVEL;
            case "am.listmobile", "am.yerevancity", "com.wildberries.ru", "ru.ozon.app.android",
                    "ru.pyaterochka.app.browser", "ru.vkusvill", "ru.globus.app",
                    "com.einnovation.temu", "com.glovo", "ru.foodfox.client" -> Group.SHOPPING;
            case "com.spotify.music", "com.google.android.youtube", "ru.yandex.music",
                    "com.google.android.apps.youtube.music" -> Group.MEDIA;
            default -> switch (app.category()) {
                case ApplicationInfo.CATEGORY_SOCIAL -> Group.COMMUNICATION;
                case ApplicationInfo.CATEGORY_MAPS -> Group.TRAVEL;
                case ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> Group.MEDIA;
                default -> Group.OTHER;
            };
        };
        return Group.valueOf(preferences.getString("group:" + name, suggested.name()));
    }

    boolean needsVpnPolicy(Country country) {
        return preferences.contains("last_country")
                && (!country.name().equals(preferences.getString("vpn_country", null))
                    || preferences.getInt("vpn_boot", -1) != bootCount());
    }

    boolean switchedVpnCountry(Country country) {
        String previous = preferences.getString("vpn_country", null);
        return previous != null && !previous.equals(country.name());
    }

    void markVpnPolicyApplied(Country country) {
        preferences.edit().putString("vpn_country", country.name())
                .putInt("vpn_boot", bootCount()).apply();
    }

    private int bootCount() {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }
}
