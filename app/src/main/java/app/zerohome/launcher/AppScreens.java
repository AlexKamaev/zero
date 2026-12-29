package app.zerohome.launcher;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ContentUris;
import android.content.Intent;
import android.graphics.Color;
import android.provider.CalendarContract;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class AppScreens {
    private static final int COLLAPSED_SIZE = 4;

    private final Activity activity;
    private final ZeroViews ui;
    private final HomeProfiles profiles;
    private final Consumer<AppCatalog.App> open;
    private final Map<HomeProfiles.Country, EnumSet<HomeProfiles.Group>> expanded =
            new EnumMap<>(HomeProfiles.Country.class);
    private final Map<HomeProfiles.Group, View> headings = new EnumMap<>(HomeProfiles.Group.class);
    private final EnumSet<HomeProfiles.Country> expandedFavorites = EnumSet.noneOf(HomeProfiles.Country.class);
    private final ScrollView home;
    private final LinearLayout agenda;
    private final LinearLayout groups;
    private final LinearLayout drawer;
    private final ScrollView drawerScroll;
    private final LinearLayout results;
    private final EditText search;

    private List<AppCatalog.App> apps = Collections.emptyList();
    private Map<HomeProfiles.Country, Map<String, Integer>> ranks = Collections.emptyMap();
    private Map<String, Integer> initialRank = Collections.emptyMap();
    private HomeProfiles.Country country = HomeProfiles.Country.ARMENIA;
    private boolean loaded;
    private boolean starterFavorites;
    private View favoritesHeading;
    private List<AgendaMonitor.Event> events = Collections.emptyList();
    private List<ReminderListener.Reminder> reminders = Collections.emptyList();
    private LocalDate agendaDate;
    private ZoneId agendaZone;

    AppScreens(Activity activity, ZeroViews ui, HomeProfiles profiles,
               Consumer<AppCatalog.App> open, Runnable back, Runnable settings) {
        this.activity = activity;
        this.ui = ui;
        this.profiles = profiles;
        this.open = open;
        for (HomeProfiles.Country mode : HomeProfiles.Country.values()) {
            expanded.put(mode, EnumSet.noneOf(HomeProfiles.Group.class));
        }
        home = scroll();
        LinearLayout firstScreen = content();
        agenda = ui.vertical();
        agenda.setVisibility(View.GONE);
        groups = ui.vertical();
        firstScreen.addView(agenda);
        firstScreen.addView(groups);
        home.addView(firstScreen);

        drawer = ui.vertical();
        drawer.setFocusableInTouchMode(true);
        LinearLayout drawerHeader = pageTitle(activity, ui, R.string.all_apps, back);
        View setup = ui.icon(R.drawable.ic_adjust, R.string.launcher_settings);
        setup.setOnClickListener(view -> settings.run());
        drawerHeader.addView(setup);
        drawer.addView(drawerHeader);
        search = new EditText(activity);
        search.setSingleLine(true);
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(ZeroViews.MUTED);
        search.setTextSize(17);
        search.setHint(R.string.search_apps);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setSelectAllOnFocus(false);
        search.setPaddingRelative(ui.dp(14), 0, ui.dp(14), 0);
        search.setBackground(ui.pill(false));
        LinearLayout.LayoutParams searchSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(48));
        searchSize.setMargins(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(6));
        drawer.addView(search, searchSize);
        drawerScroll = scroll();
        results = content();
        drawerScroll.addView(results);
        drawer.addView(drawerScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                renderDrawer();
                drawerScroll.scrollTo(0, 0);
            }
            @Override public void afterTextChanged(Editable value) {}
        });
    }

    static LinearLayout pageTitle(Activity activity, ZeroViews ui, int title, Runnable back) {
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(ui.dp(24), ui.dp(10), ui.dp(24), ui.dp(8));
        View icon = ui.icon(R.drawable.ic_back, R.string.back);
        icon.setOnClickListener(view -> back.run());
        header.addView(icon);
        TextView label = ui.text(title, 23, Color.WHITE);
        label.setAccessibilityHeading(true);
        label.setPaddingRelative(ui.dp(12), 0, 0, 0);
        header.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return header;
    }

    ScrollView home() {
        return home;
    }

    View drawer() {
        return drawer;
    }

    void prepareDrawer() {
        search.setText("");
        drawer.requestFocus();
        drawerScroll.scrollTo(0, 0);
    }

    void update(List<AppCatalog.App> updated, UsageHistory.Ranking ranking) {
        boolean start = !updated.isEmpty() && profiles.useStarterFavorites();
        if (!loaded || !apps.equals(updated) || !ranks.equals(ranking.countries())
                || !initialRank.equals(ranking.initial()) || starterFavorites != start) {
            apps = updated;
            ranks = ranking.countries();
            initialRank = ranking.initial();
            starterFavorites = start;
            loaded = true;
            renderHome();
            renderDrawer();
        }
    }

    void country(HomeProfiles.Country mode) {
        if (country != mode) {
            country = mode;
            renderHome();
            home.scrollTo(0, 0);
        }
    }

    void updateAgenda(List<AgendaMonitor.Event> calendar, List<ReminderListener.Reminder> notifications) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        if (events.equals(calendar) && reminders.equals(notifications)
                && today.equals(agendaDate) && zone.equals(agendaZone)) {
            return;
        }
        events = calendar;
        reminders = notifications;
        agendaDate = today;
        agendaZone = zone;
        agenda.removeAllViews();
        if (events.isEmpty() && reminders.isEmpty()) {
            agenda.setVisibility(View.GONE);
            return;
        }
        agenda.setVisibility(View.VISIBLE);
        int heading = events.isEmpty() ? R.string.reminders
                : reminders.isEmpty() ? R.string.calendar_upcoming : R.string.agenda;
        agenda.addView(sectionTitle(heading));
        for (ReminderListener.Reminder reminder : reminders) {
            addAgendaRow(reminder.title(), activity.getString(R.string.reminder), () -> openReminder(reminder));
        }
        var timeFormat = DateFormat.getTimeFormat(activity);
        var dateFormat = DateFormat.getMediumDateFormat(activity);
        for (AgendaMonitor.Event event : events) {
            String title = TextUtils.isEmpty(event.title()) ? activity.getString(R.string.calendar_event) : event.title();
            String detail = event.allDay() ? activity.getString(R.string.all_day)
                    : timeFormat.format(new Date(event.begin()));
            LocalDate eventDay = Instant.ofEpochMilli(event.begin())
                    .atZone(event.allDay() ? ZoneOffset.UTC : zone).toLocalDate();
            if (!today.equals(eventDay)) {
                String date = eventDay.equals(today.plusDays(1)) ? activity.getString(R.string.tomorrow)
                        : dateFormat.format(Date.from(eventDay.atStartOfDay(zone).toInstant()));
                detail = activity.getString(R.string.agenda_entry, date, detail);
            }
            addAgendaRow(title, detail, () -> openEvent(event));
        }
    }

    private void addAgendaRow(String title, String detail, Runnable tap) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(46));
        row.setPaddingRelative(0, 0, ui.dp(8), 0);
        TextView name = ui.text(R.string.calendar_event, 17, Color.WHITE);
        name.setText(title);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView info = ui.text(R.string.calendar_event, 13, ZeroViews.MUTED);
        info.setPaddingRelative(ui.dp(10), 0, 0, 0);
        info.setText(detail);
        row.addView(info);
        row.setContentDescription(activity.getString(R.string.agenda_entry, title, detail));
        row.setFocusable(true);
        row.setOnClickListener(view -> tap.run());
        agenda.addView(row);
    }

    private void openEvent(AgendaMonitor.Event event) {
        Intent view = new Intent(Intent.ACTION_VIEW,
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id()))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin())
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end())
                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, event.allDay());
        openAgendaIntent(view);
    }

    private void openReminder(ReminderListener.Reminder reminder) {
        if (reminder.open() != null) {
            try {
                reminder.open().send();
                return;
            } catch (PendingIntent.CanceledException expired) {
                // Open the reminder app when the notification no longer has a working action.
            }
        }
        openAgendaIntent(activity.getPackageManager().getLaunchIntentForPackage(reminder.packageName()));
    }

    private void openAgendaIntent(Intent intent) {
        if (intent != null) {
            try {
                activity.startActivity(intent);
                return;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                // The event or reminder's application is unavailable.
            }
        }
        Toast.makeText(activity, R.string.agenda_open_failed, Toast.LENGTH_SHORT).show();
    }

    void renderHome() {
        groups.removeAllViews();
        headings.clear();
        favoritesHeading = null;
        if (apps.isEmpty()) {
            if (loaded) {
                groups.addView(ui.text(R.string.no_apps, 16, ZeroViews.MUTED));
            }
            return;
        }
        HomeProfiles.Country other = country == HomeProfiles.Country.ARMENIA
                ? HomeProfiles.Country.RUSSIA : HomeProfiles.Country.ARMENIA;
        Map<String, Integer> local = ranks.getOrDefault(country, Collections.emptyMap());
        Map<String, Integer> alternate = ranks.getOrDefault(other, Collections.emptyMap());
        Map<String, Integer> counts = !local.isEmpty() ? local : !alternate.isEmpty() ? alternate : initialRank;
        List<AppCatalog.App> ranked = AppCatalog.ranked(apps, counts);
        List<AppCatalog.App> favorites = Favorites.select(
                local == counts ? ranked : AppCatalog.ranked(apps, local), local, starterFavorites);
        if (!favorites.isEmpty()) {
            favoritesHeading = addSection(R.string.favorites, favorites, Favorites.VISIBLE_LIMIT,
                    expandedFavorites.contains(country), this::toggleFavorites);
        }

        Map<HomeProfiles.Group, List<AppCatalog.App>> byGroup = new EnumMap<>(HomeProfiles.Group.class);
        for (AppCatalog.App app : ranked) {
            byGroup.computeIfAbsent(profiles.group(app), group -> new ArrayList<>()).add(app);
        }
        byGroup.forEach(this::addGroup);
    }

    private TextView sectionTitle(int label) {
        TextView title = ui.text(label, 14, ZeroViews.MUTED);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setMinHeight(ui.dp(44));
        title.setAccessibilityHeading(true);
        return title;
    }

    private void addGroup(HomeProfiles.Group group, List<AppCatalog.App> apps) {
        headings.put(group, addSection(group.label, apps, COLLAPSED_SIZE,
                expanded.get(country).contains(group), () -> toggle(group)));
    }

    private View addSection(int label, List<AppCatalog.App> apps, int collapsedSize, boolean open, Runnable toggle) {
        boolean hasMore = apps.size() > collapsedSize;
        View heading;
        if (hasMore) {
            Button title = ui.button(14, ZeroViews.MUTED);
            title.setText(label);
            title.setOnClickListener(view -> toggle.run());
            heading = title;
        } else {
            heading = sectionTitle(label);
        }
        heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams headingSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headingSize.topMargin = groups.getChildCount() == 0 ? 0 : ui.dp(7);
        groups.addView(heading, headingSize);
        addRows(groups, apps.subList(0, open ? apps.size() : Math.min(collapsedSize, apps.size())));
        if (hasMore) {
            Button more = ui.button(14, ZeroViews.MUTED);
            more.setText(open ? activity.getString(R.string.collapse) + "  ⌃"
                    : activity.getString(R.string.more_apps, apps.size() - collapsedSize) + "  ⌄");
            more.setOnClickListener(view -> toggle.run());
            groups.addView(more, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return heading;
    }

    private void toggle(HomeProfiles.Group group) {
        EnumSet<HomeProfiles.Group> open = expanded.get(country);
        boolean collapsing = open.remove(group);
        if (!collapsing) {
            open.add(group);
        }
        refreshAfterToggle(collapsing, () -> headings.get(group));
    }

    private void toggleFavorites() {
        boolean collapsing = expandedFavorites.remove(country);
        if (!collapsing) {
            expandedFavorites.add(country);
        }
        refreshAfterToggle(collapsing, () -> favoritesHeading);
    }

    private void refreshAfterToggle(boolean collapsing, Supplier<View> sectionHeading) {
        int previousScroll = home.getScrollY();
        renderHome();
        home.post(() -> {
            View heading = sectionHeading.get();
            if (heading != null) {
                int headingY = groups.getTop() + heading.getTop();
                home.scrollTo(0, collapsing ? Math.min(previousScroll, headingY) : previousScroll);
            }
        });
    }

    private void renderDrawer() {
        String query = normalize(search.getText().toString().trim());
        List<AppCatalog.App> matches = new ArrayList<>();
        for (AppCatalog.App app : apps) {
            if (normalize(app.label()).contains(query)) {
                matches.add(app);
            }
        }
        results.removeAllViews();
        if (matches.isEmpty() && loaded) {
            results.addView(ui.text(R.string.no_search_results, 16, ZeroViews.MUTED));
        }
        addRows(results, matches);
    }

    private void addRows(LinearLayout parent, List<AppCatalog.App> items) {
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(activity);
            addCell(row, items.get(i));
            addCell(row, i + 1 < items.size() ? items.get(i + 1) : null);
            parent.addView(row);
        }
    }

    private void addCell(LinearLayout row, AppCatalog.App app) {
        View cell = new View(activity);
        if (app != null) {
            Button label = ui.button(21, Color.WHITE);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setText(app.label());
            label.setContentDescription(app.label());
            label.setMinHeight(ui.dp(48));
            label.setMinimumHeight(ui.dp(48));
            label.setPaddingRelative(ui.dp(6), 0, ui.dp(8), 0);
            label.setBackground(ui.appCell());
            label.setOnClickListener(view -> open.accept(app));
            cell = label;
        }
        row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private ScrollView scroll() {
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        return scroll;
    }

    private LinearLayout content() {
        LinearLayout content = ui.vertical();
        content.setPaddingRelative(ui.dp(24), ui.dp(6), ui.dp(16), ui.dp(8));
        return content;
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }
}
