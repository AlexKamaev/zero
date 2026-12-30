package app.zerohome.launcher;

import android.content.ClipData;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.view.DragEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.StringJoiner;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class DockShortcuts {
    private enum Shortcut {
        CAMERA(R.drawable.ic_camera, R.string.camera, QuickActions::openCamera),
        TORCH(R.drawable.ic_torch, R.string.torch, QuickActions::toggleTorch),
        CALCULATOR(R.drawable.ic_calculator, R.string.calculator, QuickActions::openCalculator),
        CHROME(R.drawable.ic_chrome, R.string.chrome, QuickActions::openChrome),
        YOUTUBE(R.drawable.ic_youtube, R.string.youtube, QuickActions::openYouTube),
        GMAIL(R.drawable.ic_gmail, R.string.gmail, QuickActions::openGmail),
        TELEGRAM(R.drawable.ic_telegram, R.string.telegram, QuickActions::openTelegram),
        GALLERY(R.drawable.ic_gallery, R.string.gallery, QuickActions::openGallery),
        CALENDAR(R.drawable.ic_calendar, R.string.calendar_app, QuickActions::openCalendar),
        PHONE(R.drawable.ic_phone, R.string.phone, QuickActions::openPhone),
        MESSAGES(R.drawable.ic_messages, R.string.messages, QuickActions::openMessages),
        WHATSAPP(R.drawable.ic_whatsapp, R.string.whatsapp, QuickActions::openWhatsApp);

        final int drawable;
        final int label;
        final Consumer<QuickActions> action;

        Shortcut(int drawable, int label, Consumer<QuickActions> action) {
            this.drawable = drawable;
            this.label = label;
            this.action = action;
        }
    }

    private record DragSource(DockShortcuts dock, int slot) {}
    private static final int LEGACY_TOP_ROW_SIZE = 5;
    static final int TOP_ROW_SIZE = 7;

    private final Context context;
    private final ZeroViews ui;
    private final HomeProfiles profiles;
    private final List<Shortcut> order;
    private final List<ImageButton> slots = new ArrayList<>();
    private final LinearLayout topRow;
    private final LinearLayout bottomRow;
    private int dragging = -1;
    private int destination = -1;
    private boolean torchEnabled;

    DockShortcuts(Context context, ZeroViews ui, HomeProfiles profiles, Supplier<QuickActions> actions) {
        this.context = context;
        this.ui = ui;
        this.profiles = profiles;
        order = restore(profiles.dockOrder());
        topRow = new LinearLayout(context);
        bottomRow = new LinearLayout(context);
        for (int i = 0; i < order.size(); i++) {
            int position = i;
            Shortcut initial = order.get(i);
            ImageButton button = ui.icon(initial.drawable, initial.label);
            button.setOnClickListener(view -> order.get(position).action.accept(actions.get()));
            button.setOnLongClickListener(view -> startDrag(position, view));
            button.setOnDragListener((view, event) -> onDrag(position, event));
            LinearLayout parent = i < TOP_ROW_SIZE ? topRow : bottomRow;
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ui.dp(52), ui.dp(52));
            if (parent.getChildCount() != 0) {
                size.setMarginStart(ui.dp(5));
            }
            parent.addView(button, size);
            slots.add(button);
        }
        render();
    }

    private boolean startDrag(int position, View view) {
        int gap = ui.dp(14);
        View.DragShadowBuilder shadow = new View.DragShadowBuilder(view) {
            @Override
            public void onProvideShadowMetrics(Point size, Point touch) {
                size.set(view.getWidth(), view.getHeight() + gap);
                touch.set(view.getWidth() / 2, size.y - 1);
            }

            @Override
            public void onDrawShadow(Canvas canvas) {
                view.draw(canvas);
            }
        };
        if (!view.startDragAndDrop(ClipData.newPlainText("", ""), shadow, new DragSource(this, position), 0)) {
            return false;
        }
        dragging = position;
        bind(position);
        return true;
    }

    LinearLayout topRow() {
        return topRow;
    }

    LinearLayout bottomRow() {
        return bottomRow;
    }

    List<ImageButton> buttons() {
        return slots;
    }

    void setTorchEnabled(boolean enabled) {
        torchEnabled = enabled;
        bind(order.indexOf(Shortcut.TORCH));
    }

    void restoreDefault() {
        order.clear();
        order.addAll(Arrays.asList(Shortcut.values()));
        profiles.saveDockOrder(null);
        clearDrag();
        render();
    }

    private boolean onDrag(int position, DragEvent event) {
        if (!(event.getLocalState() instanceof DragSource source) || source.dock() != this) {
            return false;
        }
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_ENTERED -> {
                if (position != source.slot()) {
                    setDestination(position);
                }
            }
            case DragEvent.ACTION_DRAG_EXITED -> {
                if (destination == position) {
                    setDestination(-1);
                }
            }
            case DragEvent.ACTION_DROP -> {
                clearDrag();
                if (position == source.slot()) {
                    return false;
                }
                order.add(position, order.remove(source.slot()));
                StringJoiner saved = new StringJoiner(",");
                order.forEach(shortcut -> saved.add(shortcut.name()));
                profiles.saveDockOrder(saved.toString());
                render();
            }
            case DragEvent.ACTION_DRAG_ENDED -> clearDrag();
            default -> { }
        }
        return true;
    }

    private void clearDrag() {
        int source = dragging;
        dragging = -1;
        setDestination(-1);
        if (source != -1) {
            bind(source);
        }
    }

    private void setDestination(int position) {
        if (destination == position) {
            return;
        }
        int previous = destination;
        destination = position;
        if (previous != -1) {
            bind(previous);
        }
        if (destination != -1) {
            bind(destination);
        }
    }

    private void render() {
        for (int i = 0; i < slots.size(); i++) {
            bind(i);
        }
    }

    private void bind(int index) {
        Shortcut shortcut = order.get(index);
        ImageButton button = slots.get(index);
        boolean on = shortcut == Shortcut.TORCH && torchEnabled;
        boolean source = index == dragging;
        boolean target = index == destination && dragging != -1;
        String label = context.getString(on ? R.string.torch_on : shortcut.label);
        button.setImageResource(target ? order.get(dragging).drawable : shortcut.drawable);
        button.setContentDescription(label);
        button.setTooltipText(context.getString(shortcut.label));
        button.setImageAlpha(source ? 85 : 255);
        button.setBackground(target ? dropTargetBackground() : ui.pill(on));
    }

    private GradientDrawable dropTargetBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(0xFF57575E);
        background.setStroke(ui.dp(2), Color.WHITE);
        return background;
    }

    private static List<Shortcut> restore(String saved) {
        List<Shortcut> result = new ArrayList<>();
        EnumSet<Shortcut> remaining = EnumSet.allOf(Shortcut.class);
        for (String name : saved.split(",")) {
            if (name.isEmpty()) {
                continue;
            }
            try {
                Shortcut shortcut = Shortcut.valueOf(name);
                if (remaining.remove(shortcut)) {
                    result.add(shortcut);
                }
            } catch (IllegalArgumentException unknown) {
                // Skip a shortcut that was removed in a newer version.
            }
        }
        if (remaining.equals(EnumSet.of(Shortcut.GMAIL, Shortcut.TELEGRAM, Shortcut.WHATSAPP))) {
            // Extend both rows without moving the previously saved shortcuts between them.
            result.addAll(LEGACY_TOP_ROW_SIZE, List.of(Shortcut.GMAIL, Shortcut.TELEGRAM));
            result.add(Shortcut.WHATSAPP);
        } else {
            result.addAll(remaining);
        }
        return result;
    }
}
