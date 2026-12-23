package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Pure-Java HyperOS / MIUIX floating capsule 3-tab bottom navigation bar
 * ({@code 座舱 · 无感 · 穿戴}).
 */
final class MiuixNavigationBar extends LinearLayout {
    private final PhoneUiKit ui;
    private final Consumer<HomeLayoutMode.Tab> onTabSelected;
    private final Map<HomeLayoutMode.Tab, LinearLayout> tabContainers =
            new EnumMap<>(HomeLayoutMode.Tab.class);
    private final Map<HomeLayoutMode.Tab, TabIconView> tabIcons =
            new EnumMap<>(HomeLayoutMode.Tab.class);
    private final Map<HomeLayoutMode.Tab, TextView> tabLabels =
            new EnumMap<>(HomeLayoutMode.Tab.class);

    private HomeLayoutMode.Tab selectedTab = HomeLayoutMode.Tab.COCKPIT;
    private ThemeStyles.Palette activePalette;

    MiuixNavigationBar(
            Context context,
            PhoneUiKit ui,
            Consumer<HomeLayoutMode.Tab> onTabSelected) {
        super(context);
        this.ui = Objects.requireNonNull(ui, "ui");
        this.onTabSelected = onTabSelected == null ? tab -> {} : onTabSelected;

        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int pad = ui.dp(5);
        setPadding(pad, pad, pad, pad);
        setElevation(ui.dp(10));
        setClipToPadding(false);

        for (HomeLayoutMode.Tab tab : HomeLayoutMode.Tab.values()) {
            LinearLayout cell = buildTabCell(context, tab);
            LayoutParams lp = new LayoutParams(0, ui.dp(48), 1f);
            if (tab != HomeLayoutMode.Tab.COCKPIT) {
                lp.setMarginStart(ui.dp(4));
            }
            addView(cell, lp);
            tabContainers.put(tab, cell);
        }

        ui.themeStyles().bind(this, (view, palette) -> {
            this.activePalette = palette;
            applyBarChrome(palette);
            refreshTabStyles();
        });
    }

    private LinearLayout buildTabCell(Context context, HomeLayoutMode.Tab tab) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setFocusable(true);
        cell.setClickable(true);
        cell.setContentDescription(tab.label + "栏目");

        TabIconView iconView = new TabIconView(context, tab);
        cell.addView(iconView, new LayoutParams(ui.dp(20), ui.dp(20)));
        tabIcons.put(tab, iconView);

        TextView labelView = new TextView(context);
        labelView.setText(tab.label);
        labelView.setTextSize(11.5f);
        labelView.setSingleLine(true);
        labelView.setGravity(Gravity.CENTER);
        LayoutParams labelLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = ui.dp(2);
        cell.addView(labelView, labelLp);
        tabLabels.put(tab, labelView);

        MiuixUiPrimitives.attachSpringPress(cell);
        cell.setOnClickListener(v -> {
            if (selectedTab != tab) {
                setSelectedTab(tab);
                this.onTabSelected.accept(tab);
            }
        });
        return cell;
    }

    void setSelectedTab(HomeLayoutMode.Tab tab) {
        HomeLayoutMode.Tab next = tab == null ? HomeLayoutMode.Tab.COCKPIT : tab;
        if (this.selectedTab == next) {
            refreshTabStyles();
            return;
        }
        this.selectedTab = next;
        refreshTabStyles();
    }

    HomeLayoutMode.Tab selectedTab() {
        return selectedTab;
    }

    private void applyBarChrome(ThemeStyles.Palette palette) {
        int fill;
        int stroke;
        if (palette == ThemeStyles.DAY) {
            fill = 0xF2FFFFFF;
            stroke = 0x16111622;
        } else if (palette == ThemeStyles.NIGHT) {
            fill = 0xEB151E30;
            stroke = 0x26FFFFFF;
        } else {
            fill = 0xF2181C26;
            stroke = 0x1EFFFFFF;
        }
        float strokePx = Math.max(1f, getResources().getDisplayMetrics().density);
        setBackground(new MiuixUiPrimitives.SquircleDrawable(fill, stroke, ui.dp(25), strokePx));
    }

    private void refreshTabStyles() {
        int activeInk = PhoneUiKit.foreground(PhoneUiKit.MINT, activePalette);
        int inactiveInk = PhoneUiKit.foreground(PhoneUiKit.MUTED, activePalette);
        int activePillFill = activePalette == ThemeStyles.DAY
                ? 0x22256FF0
                : 0x2E4D94FF;

        for (HomeLayoutMode.Tab tab : HomeLayoutMode.Tab.values()) {
            boolean active = tab == selectedTab;
            LinearLayout cell = tabContainers.get(tab);
            TabIconView icon = tabIcons.get(tab);
            TextView label = tabLabels.get(tab);
            if (cell == null || icon == null || label == null) continue;

            cell.setSelected(active);
            if (active) {
                cell.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                        activePillFill, 0, ui.dp(20), 0f));
            } else {
                cell.setBackground(null);
            }
            icon.setTint(active ? activeInk : inactiveInk);
            label.setTextColor(active ? activeInk : inactiveInk);
            label.setTypeface(Typeface.create(
                    "sans-serif-medium", active ? Typeface.BOLD : Typeface.NORMAL));
        }
    }

    /**
     * Pure-Java vector icon renderer for Cockpit, Seamless, and Wearable tabs (0 XML drawables needed).
     */
    private static final class TabIconView extends View {
        private final HomeLayoutMode.Tab tab;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path path = new Path();

        TabIconView(Context context, HomeLayoutMode.Tab tab) {
            super(context);
            this.tab = tab;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(Color.WHITE);
        }

        void setTint(int color) {
            if (paint.getColor() != color) {
                paint.setColor(color);
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float stroke = Math.max(1.8f, Math.min(w, h) * 0.095f);
            paint.setStrokeWidth(stroke);
            paint.setStyle(Paint.Style.STROKE);

            switch (tab) {
                case COCKPIT -> {
                    // Sleek dashboard card + gauge indicator
                    float padX = w * 0.13f;
                    float padY = h * 0.17f;
                    rect.set(padX, padY, w - padX, h - padY);
                    float r = Math.min(w, h) * 0.18f;
                    canvas.drawRoundRect(rect, r, r, paint);
                    canvas.drawLine(w * 0.29f, h * 0.62f, w * 0.49f, h * 0.62f, paint);
                    canvas.drawLine(w * 0.63f, h * 0.39f, w * 0.72f, h * 0.39f, paint);
                }
                case SEAMLESS -> {
                    // Proximity radar arcs + key beacon dot
                    rect.set(w * 0.12f, h * 0.22f, w * 0.88f, h * 0.98f);
                    canvas.drawArc(rect, 205f, 130f, false, paint);
                    rect.set(w * 0.27f, h * 0.38f, w * 0.73f, h * 0.84f);
                    canvas.drawArc(rect, 208f, 124f, false, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(w * 0.5f, h * 0.68f, stroke * 1.15f, paint);
                }
                case WEARABLE -> {
                    // Smart watch / band dial + top & bottom straps
                    float cx = w * 0.5f;
                    float cy = h * 0.5f;
                    float dialR = Math.min(w, h) * 0.25f;
                    canvas.drawCircle(cx, cy, dialR, paint);
                    path.reset();
                    path.moveTo(w * 0.38f, cy - dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.13f);
                    path.lineTo(w * 0.59f, h * 0.13f);
                    path.lineTo(w * 0.62f, cy - dialR * 0.92f);
                    path.moveTo(w * 0.38f, cy + dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.87f);
                    path.lineTo(w * 0.59f, h * 0.87f);
                    path.lineTo(w * 0.62f, cy + dialR * 0.92f);
                    canvas.drawPath(path, paint);
                }
            }
        }
    }
}
