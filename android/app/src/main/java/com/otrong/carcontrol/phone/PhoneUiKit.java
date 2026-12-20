package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;

/**
 * Shared palette constants and theme-bound View builders for phone home and settings controllers.
 */
final class PhoneUiKit {
    static final int BG = Color.rgb(16, 22, 27);
    static final int PANEL = Color.rgb(25, 35, 43);
    static final int CONTROL = Color.rgb(35, 49, 59);
    static final int PRIMARY_CONTROL = Color.rgb(32, 61, 56);
    static final int INK = Color.rgb(239, 246, 247);
    static final int MUTED = Color.rgb(164, 183, 189);
    static final int MINT = Color.rgb(154, 232, 206);
    static final int[][] BUTTON_STATES = {{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}};

    private final Activity activity;
    private final ThemeStyles themeStyles;

    PhoneUiKit(Activity activity, ThemeStyles themeStyles) {
        this.activity = activity;
        this.themeStyles = themeStyles;
    }

    ThemeStyles themeStyles() {
        return themeStyles;
    }

    int dp(int size) {
        return Math.round(activity.getResources().getDisplayMetrics().density * size);
    }

    LinearLayout column() {
        LinearLayout value = new LinearLayout(activity);
        value.setOrientation(LinearLayout.VERTICAL);
        return value;
    }

    LinearLayout row() {
        LinearLayout value = new LinearLayout(activity);
        value.setGravity(Gravity.CENTER_VERTICAL);
        return value;
    }

    LinearLayout panel() {
        LinearLayout value = column();
        value.setPadding(dp(16), dp(14), dp(16), dp(16));
        bindSurface(value, PANEL, 18);
        return value;
    }

    void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    TextView text(String value, int size, int color, boolean strong) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        themeStyles.bind(view, (target, palette) -> ((TextView) target).setTextColor(foreground(color, palette)));
        if (strong) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    TextView photoText(String value, int size, int color, boolean strong) {
        TextView view = text(value, size, color, strong);
        themeStyles.bind(view, (target, palette) -> ((TextView) target).setTextColor(
                palette == null ? color : color == MINT ? 0xffb5f1df : 0xfff3f8fc));
        return view;
    }

    Button button(String title, Runnable clicked) {
        return button(title, clicked, false);
    }

    Button button(String title, Runnable clicked, boolean quiet) {
        Button button = new Button(activity);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(quiet ? 13 : 14);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        int horizontal = dp(quiet ? 8 : 13);
        button.setPadding(horizontal, dp(6), horizontal, dp(6));
        button.setStateListAnimator(null);
        button.setElevation(0f);
        themeStyles.bind(button, (target, palette) -> {
            if (quiet) ((Button) target).setTextColor(palette == ThemeStyles.DAY ? palette.ink()
                    : palette == null ? MUTED : 0xffdce6ed);
            else ((Button) target).setTextColor(new ColorStateList(BUTTON_STATES, new int[]{
                    foreground(0xff81939a, palette), foreground(MINT, palette), foreground(INK, palette)}));
            applyButtonBackground(target, palette, quiet);
        });
        button.setOnClickListener(view -> clicked.run());
        return button;
    }

    ImageButton addHeaderIcon(LinearLayout row, int icon, String label, Runnable clicked) {
        return addHeaderIcon(row, icon, label, clicked, false);
    }

    ImageButton addHeaderIcon(LinearLayout row, int icon, String label, Runnable clicked, boolean overPhoto) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setImageResource(icon);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        themeStyles.bind(button, (view, palette) -> {
            int tint = overPhoto && palette != null ? 0xfff3f8fc : foreground(INK, palette);
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(tint));
            applyButtonBackground(view, palette, true);
        });
        button.setOnClickListener(view -> clicked.run());
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(dp(48), dp(48));
        bounds.setMarginStart(dp(6));
        row.addView(button, bounds);
        return button;
    }

    LinearLayout addSettingsGroup(LinearLayout parent, String label, int top) {
        LinearLayout group = panel();
        TextView heading = text(label, 17, INK, true);
        heading.setAccessibilityHeading(true);
        add(group, heading, 0);
        add(parent, group, top);
        return group;
    }

    TextView addSettingsRow(LinearLayout parent, String label, String summary, Runnable open) {
        LinearLayout item = row();
        item.setMinimumHeight(dp(48));
        item.setPaddingRelative(dp(10), dp(8), dp(10), dp(8));
        themeStyles.bind(item, (view, palette) -> applyButtonBackground(view, palette, false));
        LinearLayout copy = column();
        TextView title = text(label, 15, INK, false);
        title.setGravity(Gravity.START | Gravity.TOP);
        add(copy, title, 0);
        item.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView detail = text(summary, 13, MUTED, false);
        detail.setGravity(Gravity.START | Gravity.TOP);
        add(copy, detail, 2);
        TextView chevron = text("›", 22, MUTED, false);
        chevron.setPaddingRelative(dp(8), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(chevron);
        item.setFocusable(true);
        item.setOnClickListener(view -> open.run());
        add(parent, item, 8);
        return detail;
    }

    void applyButtonBackground(View view, ThemeStyles.Palette palette, boolean quiet) {
        int ripple = quiet && palette != ThemeStyles.DAY ? 0x25ffffff
                : (foreground(MINT, palette) & 0x00ffffff) | 0x29000000;
        if (quiet) {
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null, rounded(Color.WHITE, 12)));
            return;
        }
        int control = surfaceColor(CONTROL, palette);
        GradientDrawable surface = rounded(control, 12);
        surface.setColor(new ColorStateList(BUTTON_STATES,
                new int[]{control, surfaceColor(PRIMARY_CONTROL, palette), control}));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, null));
    }

    void bindSurface(View view, int color, int radius) {
        themeStyles.bind(view, (target, palette) -> target.setBackground(rounded(surfaceColor(color, palette), radius)));
    }

    Switch styledSwitch(String description) {
        Switch toggle = new Switch(activity);
        toggle.setContentDescription(description);
        themeStyles.bind(toggle, (view, palette) -> ((Switch) view).setThumbTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{foreground(MINT, palette), foreground(MUTED, palette)})));
        return toggle;
    }

    GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    static int foreground(int color, ThemeStyles.Palette palette) {
        if (palette == null) return color;
        if (color == MINT) return palette.accent();
        if (color == MUTED || color == 0xff81939a) return palette.muted();
        if (color == 0xffffbd69) return palette == ThemeStyles.DAY ? 0xff8d4b13 : color;
        return palette.ink();
    }

    static int surfaceColor(int color, ThemeStyles.Palette palette) {
        if (palette == null) return color;
        if (color == BG) return palette.background();
        if (color == PANEL) return palette == ThemeStyles.DAY ? 0xe6f5f9fc : 0xe6132132;
        if (color == PRIMARY_CONTROL) return palette.primary();
        if (color == 0xff3a3028) return palette == ThemeStyles.DAY ? 0xfff6e7d6 : color;
        return palette.control();
    }
}
