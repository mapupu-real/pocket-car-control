package com.otrong.carcontrol.phone;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

/**
 * Pure-Java Xiaomi HyperOS / MIUIX visual primitives (zero Kotlin, zero Compose, zero 3rd-party dependencies).
 *
 * <p>Provides G2-approximated superellipse ({@code miuix-squircle}) drawables, 46x26dp HyperOS
 * capsule {@code SuperSwitch} track/thumb drawables, HyperOS day/dark/glass color tokens, and
 * non-intercepting {@code 0.965x} spring press feedback compatible with API 28+.
 */
final class MiuixUiPrimitives {
    static final float SMOOTHNESS_FACTOR = 0.62f;

    // HyperOS Accent & Semantic Tokens
    static final int HYPER_BLUE_DAY = 0xFF256FF0;
    static final int HYPER_BLUE_DARK = 0xFF4D94FF;
    static final int HYPER_BLUE_NIGHT_GLASS = 0xFF599CFF;

    // HyperOS Classic / Pure Dark Tokens (palette == null)
    static final int DARK_BG = 0xFF0A0C11;
    static final int DARK_CARD = 0xFF161922;
    static final int DARK_TILE = 0xFF222633;
    static final int DARK_PRIMARY_TILE = 0xFF1B3057;
    static final int DARK_INK = 0xFFF3F5F9;
    static final int DARK_MUTED = 0xFF8F98A8;
    static final int DARK_STROKE = 0x16FFFFFF;
    static final int DARK_BORDER = 0xFF2D3344;
    static final int DARK_SWITCH_OFF = 0xFF363C4A;

    // HyperOS Light / Day Wallpaper Tokens (palette == ThemeStyles.DAY)
    static final int LIGHT_BG = 0xFFF5F6FA;
    static final int LIGHT_CARD = 0xF2FFFFFF;
    static final int LIGHT_TILE = 0xFFEFF2F7;
    static final int LIGHT_PRIMARY_TILE = 0xFFDCE9FF;
    static final int LIGHT_INK = 0xFF11141C;
    static final int LIGHT_MUTED = 0xFF646E80;
    static final int LIGHT_STROKE = 0x12111622;
    static final int LIGHT_BORDER = 0xFFDCE2EC;
    static final int LIGHT_SWITCH_OFF = 0xFFD6DCE6;

    // HyperOS Night Glass Wallpaper Tokens (palette == ThemeStyles.NIGHT)
    static final int NIGHT_GLASS_BG = 0xFF0A0F1C;
    static final int NIGHT_GLASS_CARD = 0xDD141C2C;
    static final int NIGHT_GLASS_TILE = 0xFF212B40;
    static final int NIGHT_GLASS_PRIMARY_TILE = 0xFF1D3661;
    static final int NIGHT_GLASS_INK = 0xFFF4F7FC;
    static final int NIGHT_GLASS_MUTED = 0xFF9BA8BE;
    static final int NIGHT_GLASS_STROKE = 0x22FFFFFF;
    static final int NIGHT_GLASS_BORDER = 0xFF303C54;

    static final ThemeStyles.Palette PALETTE_DARK = new ThemeStyles.Palette(
            DARK_BG, DARK_CARD, DARK_TILE, DARK_PRIMARY_TILE,
            DARK_INK, DARK_MUTED, HYPER_BLUE_DARK, DARK_BORDER);

    static final ThemeStyles.Palette PALETTE_LIGHT = new ThemeStyles.Palette(
            LIGHT_BG, LIGHT_CARD, LIGHT_TILE, LIGHT_PRIMARY_TILE,
            LIGHT_INK, LIGHT_MUTED, HYPER_BLUE_DAY, LIGHT_BORDER);

    static final ThemeStyles.Palette PALETTE_NIGHT_GLASS = new ThemeStyles.Palette(
            NIGHT_GLASS_BG, NIGHT_GLASS_CARD, NIGHT_GLASS_TILE, NIGHT_GLASS_PRIMARY_TILE,
            NIGHT_GLASS_INK, NIGHT_GLASS_MUTED, HYPER_BLUE_NIGHT_GLASS, NIGHT_GLASS_BORDER);

    private MiuixUiPrimitives() {}

    static boolean isDayPalette(ThemeStyles.Palette palette) {
        return ThemeDialogs.isDayPalette(palette) || palette == PALETTE_LIGHT;
    }

    static ThemeStyles.Palette paletteFor(ThemeStyles.Palette themePalette) {
        if (isDayPalette(themePalette)) return PALETTE_LIGHT;
        if (themePalette == ThemeStyles.NIGHT
                || themePalette == PALETTE_NIGHT_GLASS
                || (themePalette != null && themePalette.accent() == HYPER_BLUE_NIGHT_GLASS)) {
            return PALETTE_NIGHT_GLASS;
        }
        return PALETTE_DARK;
    }

    static int cardStrokeFor(ThemeStyles.Palette themePalette) {
        if (isDayPalette(themePalette)) return LIGHT_STROKE;
        if (themePalette == ThemeStyles.NIGHT
                || themePalette == PALETTE_NIGHT_GLASS
                || (themePalette != null && themePalette.accent() == HYPER_BLUE_NIGHT_GLASS)) {
            return NIGHT_GLASS_STROKE;
        }
        return DARK_STROKE;
    }

    static int rippleFor(ThemeStyles.Palette themePalette) {
        ThemeStyles.Palette resolved = paletteFor(themePalette);
        return (resolved.accent() & 0x00FFFFFF) | 0x26000000;
    }

    static int upgradedCardRadiusDp(int requestedDp) {
        if (requestedDp >= 18) return 23;
        if (requestedDp == 16) return 20;
        if (requestedDp == 14) return 18;
        return requestedDp;
    }

    /**
     * Pure JVM-testable normalized top-bar scroll collapse progress in {@code [0f, 1f]}.
     */
    static float headerCollapseFraction(int scrollY, int collapseRangePx) {
        if (scrollY <= 0 || collapseRangePx <= 0) return 0f;
        if (scrollY >= collapseRangePx) return 1f;
        return scrollY / (float) collapseRangePx;
    }

    /**
     * Pure JVM-testable HyperOS pinned header title scale factor ({@code 1.0f -> 0.90f}).
     */
    static float headerTitleScale(float collapseFraction) {
        float clamped = Math.max(0f, Math.min(1f, collapseFraction));
        return 1.0f - 0.10f * clamped;
    }

    /**
     * Pure JVM-testable clamped corner radius for G2 squircle geometry.
     */
    static float clampedCornerRadius(float width, float height, float requestedRadiusPx) {
        if (width <= 0f || height <= 0f || requestedRadiusPx <= 0f) {
            return 0f;
        }
        return Math.min(requestedRadiusPx, Math.min(width, height) / 2f);
    }

    /**
     * Pure JVM-testable cubic Bézier handle offset approximating G2 continuous curvature.
     */
    static float controlArmOffset(float clampedRadiusPx) {
        return Math.max(0f, clampedRadiusPx * SMOOTHNESS_FACTOR);
    }

    /**
     * Populates {@code out} with a closed G2-approximated superellipse squircle path.
     */
    static void buildSquirclePath(Path out, float left, float top, float right, float bottom, float radiusPx) {
        out.reset();
        float w = right - left;
        float h = bottom - top;
        if (w <= 0f || h <= 0f) return;
        float cr = clampedCornerRadius(w, h, radiusPx);
        if (cr <= 0.5f) {
            out.addRect(left, top, right, bottom, Path.Direction.CW);
            return;
        }
        float k = controlArmOffset(cr);
        out.moveTo(left, top + cr);
        out.cubicTo(left, top + cr - k, left + cr - k, top, left + cr, top);
        out.lineTo(right - cr, top);
        out.cubicTo(right - cr + k, top, right, top + cr - k, right, top + cr);
        out.lineTo(right, bottom - cr);
        out.cubicTo(right, bottom - cr + k, right - cr + k, bottom, right - cr, bottom);
        out.lineTo(left + cr, bottom);
        out.cubicTo(left + cr - k, bottom, left, bottom - cr + k, left, bottom - cr);
        out.close();
    }

    /**
     * Attaches MIUIX {@code 0.965x} spring press feedback without consuming touch events,
     * preserving click, long-click, ripple hotspot, and parent ScrollView interception.
     */
    static void attachSpringPress(View target) {
        if (target == null) return;
        OvershootInterpolator spring = new OvershootInterpolator(1.35f);
        target.setOnTouchListener((v, event) -> {
            if (!v.isEnabled()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(105L).setInterpolator(null).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(spring).start();
            }
            return false;
        });
    }

    /**
     * Builds a 46x26dp HyperOS capsule track drawable for {@link android.widget.Switch}.
     */
    static Drawable createSuperSwitchTrack(int checkedColor, int uncheckedColor, float density) {
        int widthPx = Math.max(2, Math.round(46f * density));
        int heightPx = Math.max(2, Math.round(26f * density));
        float radiusPx = heightPx / 2f;

        int disabledChecked = (checkedColor & 0x00FFFFFF) | 0x66000000;
        int disabledUnchecked = (uncheckedColor & 0x00FFFFFF) | 0x66000000;

        StateListDrawable states = new StateListDrawable();
        states.addState(
                new int[]{-android.R.attr.state_enabled, android.R.attr.state_checked},
                pillTrack(widthPx, heightPx, radiusPx, disabledChecked));
        states.addState(
                new int[]{-android.R.attr.state_enabled},
                pillTrack(widthPx, heightPx, radiusPx, disabledUnchecked));
        states.addState(
                new int[]{android.R.attr.state_checked},
                pillTrack(widthPx, heightPx, radiusPx, checkedColor));
        states.addState(
                new int[]{},
                pillTrack(widthPx, heightPx, radiusPx, uncheckedColor));
        return states;
    }

    /**
     * Builds a 26x26dp inset thumb drawable housing a crisp 20x20dp white circular thumb,
     * yielding an exact 20dp horizontal travel inside the 46x26dp capsule track.
     */
    static Drawable createSuperSwitchThumb(float density) {
        int outerPx = Math.max(4, Math.round(26f * density));
        int insetPx = Math.max(1, Math.round(3f * density));
        int innerPx = Math.max(2, outerPx - insetPx * 2);

        GradientDrawable shadowRing = new GradientDrawable();
        shadowRing.setShape(GradientDrawable.OVAL);
        shadowRing.setColor(0x22000000);
        shadowRing.setSize(innerPx, innerPx);

        GradientDrawable knob = new GradientDrawable();
        knob.setShape(GradientDrawable.OVAL);
        knob.setColor(Color.WHITE);
        knob.setSize(innerPx, innerPx);

        LayerDrawable layer = new LayerDrawable(new Drawable[]{shadowRing, knob});
        layer.setLayerInset(0, insetPx, insetPx + Math.max(1, Math.round(0.8f * density)),
                insetPx, Math.max(0, insetPx - Math.max(1, Math.round(0.8f * density))));
        layer.setLayerInset(1, insetPx, insetPx, insetPx, insetPx);
        return layer;
    }

    private static GradientDrawable pillTrack(int widthPx, int heightPx, float radiusPx, int color) {
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(radiusPx);
        pill.setSize(widthPx, heightPx);
        pill.setColor(color);
        return pill;
    }

    /**
     * G2-approximated superellipse squircle drawable supporting stateful fill {@link ColorStateList},
     * crisp hairline borders, and hardware ripple outline clipping on API 28+.
     */
    static final class SquircleDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path fillPath = new Path();
        private final Path strokePath = new Path();
        private final float radiusPx;
        private final float strokeWidthPx;
        private ColorStateList fillColors;
        private int currentFillColor;
        private final int strokeColor;
        private int alpha = 255;

        SquircleDrawable(int fillColor, int strokeColor, float radiusPx, float strokeWidthPx) {
            this(ColorStateList.valueOf(fillColor), strokeColor, radiusPx, strokeWidthPx);
        }

        SquircleDrawable(ColorStateList fillColors, int strokeColor, float radiusPx, float strokeWidthPx) {
            this.fillColors = fillColors == null ? ColorStateList.valueOf(Color.TRANSPARENT) : fillColors;
            this.strokeColor = strokeColor;
            this.radiusPx = Math.max(0f, radiusPx);
            this.strokeWidthPx = Math.max(0f, strokeWidthPx);
            this.currentFillColor = this.fillColors.getDefaultColor();

            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(this.strokeWidthPx);
            syncPaintColors();
        }

        private void syncPaintColors() {
            fillPaint.setColor(applyAlpha(currentFillColor, alpha));
            strokePaint.setColor(applyAlpha(strokeColor, alpha));
        }

        private static int applyAlpha(int color, int alphaScale) {
            if (color == 0) return 0;
            int baseAlpha = Color.alpha(color);
            int scaled = (baseAlpha * Math.max(0, Math.min(255, alphaScale))) / 255;
            return (color & 0x00FFFFFF) | (scaled << 24);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            RectF r = new RectF(bounds);
            buildSquirclePath(fillPath, r.left, r.top, r.right, r.bottom, radiusPx);
            if (strokeWidthPx > 0f && Color.alpha(strokeColor) > 0) {
                float half = strokeWidthPx / 2f;
                buildSquirclePath(
                        strokePath,
                        r.left + half,
                        r.top + half,
                        r.right - half,
                        r.bottom - half,
                        Math.max(0f, radiusPx - half));
            } else {
                strokePath.reset();
            }
        }

        @Override
        public void draw(Canvas canvas) {
            if (Color.alpha(fillPaint.getColor()) > 0) {
                canvas.drawPath(fillPath, fillPaint);
            }
            if (strokeWidthPx > 0f && Color.alpha(strokePaint.getColor()) > 0 && !strokePath.isEmpty()) {
                canvas.drawPath(strokePath, strokePaint);
            }
        }

        @Override
        public void getOutline(Outline outline) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                outline.setRect(0, 0, 0, 0);
                return;
            }
            if (Build.VERSION.SDK_INT >= 30 && !fillPath.isEmpty()) {
                outline.setPath(fillPath);
            } else {
                float cr = clampedCornerRadius(b.width(), b.height(), radiusPx);
                outline.setRoundRect(b, cr);
            }
            outline.setAlpha(Color.alpha(fillPaint.getColor()) / 255f);
        }

        @Override
        public boolean isStateful() {
            return fillColors != null && fillColors.isStateful();
        }

        @Override
        protected boolean onStateChange(int[] state) {
            if (fillColors == null) return false;
            int next = fillColors.getColorForState(state, fillColors.getDefaultColor());
            if (next != currentFillColor) {
                currentFillColor = next;
                syncPaintColors();
                invalidateSelf();
                return true;
            }
            return false;
        }

        @Override
        public void setAlpha(int alpha) {
            if (this.alpha != alpha) {
                this.alpha = alpha;
                syncPaintColors();
                invalidateSelf();
            }
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
