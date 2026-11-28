/**
 * PixelBoard - Gboard Enhancement Mod
 *
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.emoji;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * Draws pill-shaped backgrounds behind the suggestion candidates.
 *
 * <ul>
 *   <li>Colour follows the keyboard theme: the pill is the candidate text colour at low alpha,
 *       so dark themes get a light translucent pill and light themes a dark one.</li>
 *   <li>All pills have the same width: every pill is (holder width / slot count) wide minus a
 *       gap, centred in its slot, regardless of how wide the slot view itself is.</li>
 *   <li>Any background the slot view already had is kept on top of the pill (ripples, pressed
 *       feedback).</li>
 * </ul>
 */
public final class GboardCandidatePillStyle {

    /** Master switch for the pill style. */
    static final boolean ENABLED = true;

    /** Pill fill alpha (0-255) applied to the candidate text colour. */
    static final int FILL_ALPHA = 0x26;

    private static final float HORIZONTAL_GAP_DP = 3f;
    private static final float VERTICAL_GAP_DP = 5f;

    private GboardCandidatePillStyle() {
    }

    /** Candidate text colour with its alpha replaced by {@link #FILL_ALPHA}. */
    static int pillFillColor(int textColor) {
        return (FILL_ALPHA << 24) | (textColor & 0x00FFFFFF);
    }

    /**
     * Installs (or updates) the pill background on each candidate slot of the holder view.
     * Safe to call repeatedly; never throws.
     */
    public static void apply(Object holderView, int slotCount) {
        if (!ENABLED || !(holderView instanceof View) || slotCount <= 0) {
            return;
        }
        try {
            View holder = (View) holderView;
            for (int slot = 0; slot < slotCount; slot++) {
                Object slotObject = GboardCandidateEmojiRuntime.getSoftKeyView(holderView, slot);
                if (!(slotObject instanceof View)) {
                    continue;
                }
                View slotView = (View) slotObject;
                installOnSlot(holder, slotView, slotCount);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Fallback entry point driven by the candidate text view itself, so it does not depend on
     * obfuscated Gboard method names: finds the candidates holder among the ancestors and
     * installs the pill on the slot (direct child of the holder) that contains this text view.
     */
    public static void applyFromCandidateText(TextView textView) {
        if (!ENABLED || textView == null) {
            return;
        }
        try {
            View slot = textView;
            for (int depth = 0; depth < 6; depth++) {
                if (!(slot.getParent() instanceof View)) {
                    return;
                }
                View parent = (View) slot.getParent();
                if (parent.getClass().getName().contains("CandidatesHolderView")) {
                    installOnSlot(parent, slot,
                            GboardCandidateEmojiRuntime.resolveCandidateStripCapacity(parent));
                    return;
                }
                slot = parent;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void installOnSlot(View holder, View slotView, int slotCount) {
        PillDrawable existing = findPill(slotView.getBackground());
        if (existing != null) {
            existing.slotCount = slotCount;
            return;
        }
        PillDrawable pill = new PillDrawable(holder, slotView, slotCount);
        Drawable original = slotView.getBackground();
        if (original == null) {
            slotView.setBackground(pill);
        } else {
            slotView.setBackground(new LayerDrawable(new Drawable[] {pill, original}));
        }
    }

    private static PillDrawable findPill(Drawable background) {
        if (background instanceof PillDrawable) {
            return (PillDrawable) background;
        }
        if (background instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) background;
            if (layers.getNumberOfLayers() > 0
                    && layers.getDrawable(0) instanceof PillDrawable) {
                return (PillDrawable) layers.getDrawable(0);
            }
        }
        return null;
    }

    private static TextView findTextView(View view) {
        if (view instanceof TextView) {
            return (TextView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findTextView(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static final class PillDrawable extends Drawable {
        private final View holder;
        private final View slotView;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float density;
        int slotCount;

        PillDrawable(View holder, View slotView, int slotCount) {
            this.holder = holder;
            this.slotView = slotView;
            this.slotCount = slotCount;
            Context context = holder.getContext();
            this.density = context.getResources().getDisplayMetrics().density;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) {
                return;
            }
            TextView text = findTextView(slotView);
            if (text == null) {
                return;
            }
            float hGap = HORIZONTAL_GAP_DP * density;
            float vGap = VERTICAL_GAP_DP * density;

            float slotWidth = bounds.width();
            int holderWidth = holder.getWidth();
            if (holderWidth > 0 && slotCount > 0) {
                slotWidth = Math.min(slotWidth, holderWidth / (float) slotCount);
            }
            float width = slotWidth - 2f * hGap;
            float height = bounds.height() - 2f * vGap;
            if (width <= 0f || height <= 0f) {
                return;
            }
            float centerX = bounds.exactCenterX();
            rect.set(centerX - width / 2f, bounds.top + vGap,
                    centerX + width / 2f, bounds.bottom - vGap);

            paint.setColor(pillFillColor(text.getCurrentTextColor()));
            float radius = height / 2f;
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
