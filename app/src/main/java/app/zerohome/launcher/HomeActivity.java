package app.zerohome.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.Switch;
import android.widget.Toast;

import java.util.EnumMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class HomeActivity extends Activity {
    private enum Page { HOME, APPS, SETTINGS }
    private static final int CALENDAR_PERMISSION = 3;

    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refreshRankings = this::refreshApps;
    private final Map<HomeProfiles.Country, Button> countryButtons =
            new EnumMap<>(HomeProfiles.Country.class);
    private final BroadcastReceiver packageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshApps();
        }
    };
    private final BroadcastReceiver networkCountryChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            syncCountry();
        }
    };
    private final BroadcastReceiver agendaChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            agenda.refresh();
        }
    };

    private ZeroViews ui;
    private HomeProfiles profiles;
    private UsageHistory history;
    private AppScreens apps;
    private QuickActions actions;
    private VpnControl vpnControl;
    private AgendaMonitor agenda;
    private List<AgendaMonitor.Event> calendarEvents = Collections.emptyList();
    private HomeProfiles.Country visibleCountry;
    private Page page = Page.HOME;
    private boolean resumed;
    private int refreshVersion;
    private LinearLayout tabs;
    private LinearLayout dock;
    private ScrollView settings;
    private RadioGroup countryOptions;
    private Button allowUsage;
    private Button setHome;
    private Button allowCalendar;
    private Button allowReminders;
    private final List<ImageButton> dockIcons = new ArrayList<>();
    private DockShortcuts dockShortcuts;
    private FrameLayout vpnContainer;
    private ImageButton vpn;
    private ProgressBar vpnProgress;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new ZeroViews(this);
        profiles = new HomeProfiles(this);
        history = new UsageHistory(getApplicationContext());
        apps = new AppScreens(this, ui, profiles, this::openApp,
                () -> show(Page.HOME), () -> show(Page.SETTINGS));
        apps.setFavoritesOnly(profiles.favoritesOnly());
        createContent();
        actions = new QuickActions(this, dockShortcuts::setTorchEnabled);
        vpnControl = new VpnControl(this, this::reflectVpn);
        agenda = new AgendaMonitor(getApplicationContext(), LOADER, events -> {
            calendarEvents = events;
            showAgenda();
        });
        observeDevice();
        syncCountry();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        syncCountry();
        refreshApps();
        if (BuildConfig.REMINDER_ACCESS) {
            ReminderListener.watch(this::showAgenda);
        }
        if (BuildConfig.CALENDAR_ACCESS) {
            agenda.resume();
        }
        showAgenda();
    }

    @Override
    protected void onPause() {
        resumed = false;
        main.removeCallbacks(refreshRankings);
        if (BuildConfig.REMINDER_ACCESS) {
            ReminderListener.watch(null);
        }
        if (BuildConfig.CALENDAR_ACCESS) {
            agenda.pause();
        }
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            show(Page.HOME);
        }
    }

    @Override
    public void onBackPressed() {
        if (page == Page.SETTINGS) {
            show(Page.APPS);
        } else if (page == Page.APPS) {
            show(Page.HOME);
        } else if (!isDefaultHome()) {
            super.onBackPressed();
        } else {
            apps.home().smoothScrollTo(0, 0);
        }
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(packageChanges);
        unregisterReceiver(networkCountryChanges);
        unregisterReceiver(agendaChanges);
        actions.close();
        vpnControl.close();
        LOADER.execute(history::close);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == QuickActions.TORCH_PERMISSION && results.length > 0) {
            if (results[0] == PackageManager.PERMISSION_GRANTED) {
                actions.toggleTorch();
            } else {
                Toast.makeText(this, R.string.torch_unavailable, Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == CALENDAR_PERMISSION) {
            refreshSettings();
            agenda.refresh();
        }
    }

    private void observeDevice() {
        IntentFilter packages = new IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        IntentFilter network = new IntentFilter(TelephonyManager.ACTION_NETWORK_COUNTRY_CHANGED);
        IntentFilter agenda = new IntentFilter(Intent.ACTION_DATE_CHANGED);
        agenda.addAction(Intent.ACTION_TIME_CHANGED);
        agenda.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageChanges, packages, Context.RECEIVER_NOT_EXPORTED);
            registerReceiver(networkCountryChanges, network, Context.RECEIVER_EXPORTED);
            registerReceiver(agendaChanges, agenda, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(packageChanges, packages);
            registerReceiver(networkCountryChanges, network);
            registerReceiver(agendaChanges, agenda);
        }
    }

    private void createContent() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        LinearLayout root = ui.vertical();
        root.setBackgroundColor(Color.BLACK);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            }
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });

        tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setPaddingRelative(ui.dp(24), ui.dp(14), ui.dp(24), ui.dp(5));
        for (HomeProfiles.Country country : HomeProfiles.Country.values()) {
            Button button = ui.button(15, Color.WHITE);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(ui.dp(46));
            button.setOnClickListener(view -> {
                if (country != visibleCountry || !profiles.automatic()) {
                    choose(country == visibleCountry ? null : country);
                }
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            size.setMarginEnd(country == HomeProfiles.Country.ARMENIA ? ui.dp(6) : 0);
            tabs.addView(button, size);
            countryButtons.put(country, button);
        }
        root.addView(tabs);

        FrameLayout body = new FrameLayout(this);
        body.addView(apps.home(), filling());
        body.addView(apps.drawer(), filling());
        createSettings();
        body.addView(settings, filling());
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        createDock();
        root.addView(dock);
        setContentView(root);
        show(Page.HOME);
    }

    private FrameLayout.LayoutParams filling() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private void createDock() {
        dock = ui.vertical();
        dock.setPaddingRelative(ui.dp(24), ui.dp(6), ui.dp(24), ui.dp(12));
        dockShortcuts = new DockShortcuts(this, ui, profiles, () -> actions);
        dockIcons.addAll(dockShortcuts.buttons());
        LinearLayout top = dockRow();
        top.addView(dockShortcuts.topRow());
        ImageButton allApps = addIcon(controlsAtEnd(top), R.drawable.ic_apps, R.string.all_apps,
                () -> show(Page.APPS));
        allApps.setOnLongClickListener(view -> {
            show(Page.APPS);
            return true;
        });

        LinearLayout bottom = dockRow();
        LinearLayout.LayoutParams bottomSize = (LinearLayout.LayoutParams) bottom.getLayoutParams();
        bottomSize.topMargin = ui.dp(5);
        bottom.setLayoutParams(bottomSize);
        bottom.addView(dockShortcuts.bottomRow());
        LinearLayout bottomControls = controlsAtEnd(bottom);
        addIcon(bottomControls, R.drawable.ic_settings, R.string.phone_settings,
                () -> openSettings(Settings.ACTION_SETTINGS));
        vpnContainer = new FrameLayout(this);
        vpn = ui.icon(R.drawable.ic_vpn, R.string.connect_vpn);
        dockIcons.add(vpn);
        vpn.setOnClickListener(view -> vpnControl.request(!vpnControl.plannedConnection()));
        vpnContainer.addView(vpn, filling());
        vpnProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        vpnProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams spinner = new FrameLayout.LayoutParams(
                ui.dp(20), ui.dp(20), Gravity.CENTER);
        vpnContainer.addView(vpnProgress, spinner);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ui.dp(52), ui.dp(52));
        size.setMarginStart(ui.dp(5));
        bottomControls.addView(vpnContainer, size);
        dock.addOnLayoutChangeListener((view, left, topEdge, right, bottomEdge,
                                        oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) {
                dock.post(this::fitDock);
            }
        });
    }

    private LinearLayout dockRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        dock.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private LinearLayout controlsAtEnd(LinearLayout row) {
        row.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout controls = new LinearLayout(this);
        controls.setPaddingRelative(ui.dp(5), 0, 0, 0);
        row.addView(controls);
        return controls;
    }

    private void fitDock() {
        int width = dock.getWidth();
        if (width <= 0) {
            return;
        }
        int columns = DockShortcuts.TOP_ROW_SIZE + 1;
        int gaps = (columns - 1) * ui.dp(5);
        int minMargin = ui.dp(3);
        int iconSize = Math.min(ui.dp(52), Math.max(1, (width - gaps - 2 * minMargin) / columns));
        int margin = Math.min(ui.dp(24), Math.max(minMargin, (width - iconSize * columns - gaps) / 2));
        dock.setPaddingRelative(margin, ui.dp(6), margin, ui.dp(12));
        for (ImageButton button : dockIcons) {
            if (button != vpn) {
                resizeIcon(button, iconSize);
            }
            int padding = Math.max(ui.dp(5), (iconSize - ui.dp(26)) / 2);
            button.setScaleType(ImageView.ScaleType.FIT_CENTER);
            button.setPadding(padding, padding, padding, padding);
        }
        resizeIcon(vpnContainer, iconSize);
    }

    private static void resizeIcon(View icon, int size) {
        ViewGroup.LayoutParams layout = icon.getLayoutParams();
        if (layout.width != size || layout.height != size) {
            layout.width = size;
            layout.height = size;
            icon.setLayoutParams(layout);
        }
    }

    private ImageButton addIcon(LinearLayout bar, int drawable, int label, Runnable tap) {
        ImageButton button = ui.icon(drawable, label);
        dockIcons.add(button);
        LinearLayout.LayoutParams size = (LinearLayout.LayoutParams) button.getLayoutParams();
        size.width = ui.dp(52);
        size.height = ui.dp(52);
        if (bar.getChildCount() != 0) {
            size.setMarginStart(ui.dp(5));
        }
        button.setOnClickListener(view -> tap.run());
        bar.addView(button, size);
        return button;
    }

    private void createSettings() {
        settings = new ScrollView(this);
        LinearLayout panel = ui.vertical();
        panel.addView(AppScreens.pageTitle(this, ui, R.string.launcher_settings, () -> show(Page.APPS)));
        LinearLayout fields = ui.vertical();
        fields.setPaddingRelative(ui.dp(24), ui.dp(10), ui.dp(24), ui.dp(20));
        fields.addView(ui.text(R.string.country, 14, ZeroViews.MUTED));
        countryOptions = new RadioGroup(this);
        addCountryOption(null, R.string.automatic);
        for (HomeProfiles.Country mode : HomeProfiles.Country.values()) {
            addCountryOption(mode, mode.label);
        }
        fields.addView(countryOptions);
        Switch favoritesOnly = new Switch(this);
        favoritesOnly.setText(R.string.favorites_only);
        favoritesOnly.setTextSize(16);
        favoritesOnly.setMinHeight(ui.dp(48));
        favoritesOnly.setChecked(profiles.favoritesOnly());
        favoritesOnly.setOnCheckedChangeListener((view, enabled) -> {
            profiles.setFavoritesOnly(enabled);
            apps.setFavoritesOnly(enabled);
        });
        fields.addView(favoritesOnly);
        Button resetDock = ui.button(16, Color.WHITE);
        resetDock.setText(R.string.reset_dock);
        resetDock.setOnClickListener(view -> {
            dockShortcuts.restoreDefault();
            Toast.makeText(this, R.string.dock_reset, Toast.LENGTH_SHORT).show();
        });
        fields.addView(resetDock);
        setHome = ui.button(16, Color.WHITE);
        setHome.setOnClickListener(view -> requestHomeRole());
        fields.addView(setHome);
        allowUsage = ui.button(16, Color.WHITE);
        allowUsage.setOnClickListener(view -> openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        fields.addView(allowUsage);
        fields.addView(ui.text(R.string.usage_explanation, 14, ZeroViews.MUTED));
        if (BuildConfig.CALENDAR_ACCESS) {
            allowCalendar = ui.button(16, Color.WHITE);
            allowCalendar.setOnClickListener(view -> requestPermissions(
                    new String[]{Manifest.permission.READ_CALENDAR}, CALENDAR_PERMISSION));
            fields.addView(allowCalendar);
        }
        if (BuildConfig.REMINDER_ACCESS) {
            allowReminders = ui.button(16, Color.WHITE);
            allowReminders.setOnClickListener(view -> openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            fields.addView(allowReminders);
            fields.addView(ui.text(R.string.reminder_explanation, 14, ZeroViews.MUTED));
        }
        panel.addView(fields);
        settings.addView(panel);
    }

    private void addCountryOption(HomeProfiles.Country mode, int label) {
        RadioButton choice = new RadioButton(this);
        choice.setId(mode == null ? R.id.country_auto : countryId(mode));
        choice.setText(label);
        choice.setMinHeight(ui.dp(46));
        choice.setOnClickListener(view -> choose(mode));
        countryOptions.addView(choice);
    }

    private static int countryId(HomeProfiles.Country mode) {
        return mode == HomeProfiles.Country.ARMENIA ? R.id.country_am : R.id.country_ru;
    }

    private void choose(HomeProfiles.Country mode) {
        profiles.choose(mode);
        syncCountry();
    }

    private void syncCountry() {
        HomeProfiles.Country mode = profiles.country();
        if (mode != visibleCountry) {
            visibleCountry = mode;
            long changedAt = System.currentTimeMillis();
            LOADER.execute(() -> history.recordMode(mode, changedAt));
            apps.country(mode);
        }
        boolean automatic = profiles.automatic();
        countryButtons.forEach((country, button) -> {
            boolean selected = country == mode;
            String name = getString(country.label);
            if (selected && automatic) {
                SpannableString marked = new SpannableString(getString(R.string.country_auto, name));
                marked.setSpan(new RelativeSizeSpan(.78f), name.length(), marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                marked.setSpan(new ForegroundColorSpan(ZeroViews.MUTED), name.length(), marked.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                button.setText(marked);
            } else {
                button.setText(name);
            }
            button.setSelected(selected);
            button.setTextColor(selected ? Color.WHITE : ZeroViews.MUTED);
            button.setBackground(ui.pill(selected));
        });
        countryOptions.check(automatic ? R.id.country_auto : countryId(mode));
        reflectVpn();
        fitDock();
        // The preview leaves the phone's connection alone until Zero has the Home role.
        if (resumed && isDefaultHome() && profiles.needsVpnPolicy(mode)) {
            boolean connect = mode == HomeProfiles.Country.RUSSIA;
            boolean send = profiles.switchedVpnCountry(mode) || vpnControl.plannedConnection() != connect;
            if (!send || vpnControl.request(connect)) {
                profiles.markVpnPolicyApplied(mode);
            }
        }
    }

    private void reflectVpn() {
        if (vpnControl == null) {
            return;
        }
        vpnContainer.setVisibility(visibleCountry == HomeProfiles.Country.RUSSIA ? View.VISIBLE : View.GONE);
        boolean connected = vpnControl.connected();
        boolean pending = vpnControl.pending();
        vpn.setImageResource(connected ? R.drawable.ic_vpn_on : R.drawable.ic_vpn);
        vpn.setImageAlpha(pending ? 0 : 255);
        vpn.setBackground(ui.pill(connected));
        vpnProgress.setVisibility(pending ? View.VISIBLE : View.GONE);
        vpn.setContentDescription(getString(pending ? (vpnControl.plannedConnection()
                ? R.string.vpn_connecting : R.string.vpn_disconnecting)
                : connected ? R.string.disconnect_vpn : R.string.connect_vpn));
    }

    private void show(Page target) {
        Page previous = page;
        if (previous == Page.APPS && target != Page.APPS) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(
                    apps.drawer().getWindowToken(), 0);
        }
        page = target;
        tabs.setVisibility(target == Page.HOME ? View.VISIBLE : View.GONE);
        dock.setVisibility(target == Page.HOME ? View.VISIBLE : View.GONE);
        apps.home().setVisibility(target == Page.HOME ? View.VISIBLE : View.GONE);
        apps.drawer().setVisibility(target == Page.APPS ? View.VISIBLE : View.GONE);
        settings.setVisibility(target == Page.SETTINGS ? View.VISIBLE : View.GONE);
        if (target == Page.APPS) {
            apps.prepareDrawer(previous != Page.SETTINGS);
        } else if (target == Page.SETTINGS) {
            refreshSettings();
        }
    }

    private void refreshApps() {
        refreshSettings();
        int version = ++refreshVersion;
        Context context = getApplicationContext();
        LOADER.execute(() -> {
            List<AppCatalog.App> installed = AppCatalog.load(context);
            var ranking = history.refresh(context, AppCatalog.hasUsageAccess(context), installed);
            runOnUiThread(() -> {
                if (!isDestroyed() && refreshVersion == version) {
                    apps.update(installed, ranking);
                    main.removeCallbacks(refreshRankings);
                    if (resumed && ranking.nextRefreshAt() > 0) {
                        main.postDelayed(refreshRankings,
                                Math.max(1000, ranking.nextRefreshAt() - System.currentTimeMillis()));
                    }
                }
            });
        });
    }

    private void refreshSettings() {
        boolean allowed = AppCatalog.hasUsageAccess(this);
        boolean home = isDefaultHome();
        allowUsage.setText(allowed ? R.string.usage_enabled : R.string.allow_usage);
        allowUsage.setEnabled(!allowed);
        setHome.setText(home ? R.string.home_enabled : R.string.set_home);
        setHome.setEnabled(!home);
        if (BuildConfig.CALENDAR_ACCESS) {
            boolean calendar = AgendaMonitor.hasAccess(this);
            allowCalendar.setText(calendar ? R.string.calendar_enabled : R.string.allow_calendar);
            allowCalendar.setEnabled(!calendar);
        }
        if (BuildConfig.REMINDER_ACCESS) {
            allowReminders.setText(ReminderListener.hasAccess(this)
                    ? R.string.reminders_enabled : R.string.allow_reminders);
        }
    }

    private void showAgenda() {
        apps.updateAgenda(BuildConfig.CALENDAR_ACCESS && AgendaMonitor.hasAccess(this)
                        ? calendarEvents : Collections.emptyList(),
                BuildConfig.REMINDER_ACCESS && ReminderListener.hasAccess(this)
                        ? ReminderListener.active() : Collections.emptyList());
    }

    private void openApp(AppCatalog.App app) {
        Intent shortcut = Intent.makeMainActivity(app.component());
        if (startApp(shortcut)) {
            return;
        }
        Intent fallback = getPackageManager().getLaunchIntentForPackage(app.component().getPackageName());
        if (fallback == null || app.component().equals(fallback.getComponent()) || !startApp(fallback)) {
            Toast.makeText(this, getString(R.string.launch_error, profiles.shortcutName(app)), Toast.LENGTH_SHORT).show();
            refreshApps();
        }
    }

    private boolean startApp(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private boolean isDefaultHome() {
        return getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_HOME);
    }

    private void requestHomeRole() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
            try {
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1);
                return;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                // Fall back to the system home-app picker.
            }
        }
        openSettings(Settings.ACTION_HOME_SETTINGS);
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, R.string.settings_error, Toast.LENGTH_SHORT).show();
        }
    }
}
