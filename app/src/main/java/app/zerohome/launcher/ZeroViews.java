package app.zerohome.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

final class ZeroViews {
    static final int MUTED = 0xFFAAAAB0;
    private final Context context;

    ZeroViews(Context context) {
        this.context = context;
    }

    int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }

    LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    TextView text(int label, int size, int color) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    Button button(int size, int color) {
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setTextColor(color);
        button.setTextSize(size);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(44));
        button.setMinimumHeight(dp(44));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setPadding(0, 0, 0, 0);
        return button;
    }

    ImageButton icon(int drawable, int label) {
        ImageButton button = new ImageButton(context);
        button.setImageResource(drawable);
        button.setBackground(pill(false));
        button.setContentDescription(context.getString(label));
        button.setTooltipText(context.getString(label));
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        button.setPadding(0, 0, 0, 0);
        return button;
    }

    RippleDrawable pill(boolean selected) {
        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(28));
        fill.setColor(selected ? 0xFF28282B : Color.BLACK);
        fill.setStroke(dp(1), 0xFF414146);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), fill, null);
    }

    RippleDrawable appCell() {
        StateListDrawable fill = new StateListDrawable();
        fill.addState(new int[]{android.R.attr.state_pressed}, rounded(0xFF28282B));
        fill.addState(new int[]{android.R.attr.state_focused}, rounded(0xFF28282B));
        fill.addState(new int[0], rounded(Color.TRANSPARENT));
        return new RippleDrawable(ColorStateList.valueOf(0x24FFFFFF), fill, rounded(Color.WHITE));
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(8));
        return shape;
    }
}
