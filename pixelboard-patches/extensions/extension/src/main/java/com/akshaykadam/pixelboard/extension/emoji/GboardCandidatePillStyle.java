/**
 * PixelBoard - Gboard Enhancement Mod
 *
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.emoji;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * Draws pill-shaped backgrounds behind the suggestion candidates.
 *
 * <p>The pills are drawn by ONE drawable installed as the background of the candidates holder
 * view (not on every slot view), because Gboard resets slot backgrounds while candidates
 * update, which made per-slot pills blink or vanish.</p>
 *
 * <ul>
 *   <li>Colour follows the keyboard theme: the pill is the candidate text colour at low alpha.</li>
 *   <li>All pills have the same width: (holder width / slot count) minus a gap, centred in
 *       their slot.</li>
 *   <li>A background the holder already had stays underneath the pills.</li>
 * </ul>
 */
public final class GboardCandidatePillStyle {

    /** Master switch for the pill style. */
    static final boolean ENABLED = true;

    /** Pill fill alpha (0-255) applied to the candidate text colour. */
    static final int FILL_ALPHA = 0x26;

    private static final float HORIZONTAL_GAP_DP = 3f;
    private static final float VERTICAL_GAP_DP = 5f;
    private static final float MIN_SLOT_WIDTH_DP = 24f;

    private GboardCandidatePillStyle() {
    }

    /** Candidate text colour with its alpha replaced by {@link #FILL_ALPHA}. */
    static int pillFillColor(int textColor) {
        return (FILL_ALPHA << 24) | (textColor & 0x00FFFFFF);
    }

    /** Installs (or updates) the pills on the holder view. Safe to call repeatedly. */
    public static void apply(Object holderView, int slotCount) {
        if (!ENABLED || !(holderView instanceof View) || slotCount <= 0) {
            return;
        }
        try {
            installOnHolder((View) holderView, slotCount);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Entry point driven by a candidate text view (called while it draws): finds the candidates
     * holder among its ancestors, so no obfuscated Gboard method names are needed.
     */
    public static void applyFromCandidateText(TextView textView) {
        if (!ENABLED || textView == null) {
            return;
        }
        try {
            View current = textView;
            for (int depth = 0; depth < 6; depth++) {
                if (!(current.getParent() instanceof View)) {
                    return;
                }
                View parent = (View) current.getParent();
                if (parent.getClass().getName().contains("CandidatesHolderView")) {
                    installOnHolder(parent,
                            GboardCandidateEmojiRuntime.resolveCandidateStripCapacity(parent));
                    return;
                }
                current = parent;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void installOnHolder(View holder, int slotCount) {
        PillsDrawable existing = findPills(holder.getBackground());
        if (existing != null) {
            existing.slotCount = slotCount;
            existing.refresh();
            return;
        }
        PillsDrawable pills = new PillsDrawable(holder, slotCount);
        Drawable original = holder.getBackground();
        if (original == null) {
            holder.setBackground(pills);
        } else {
            // Detach first so the platform does not clear the callback we are about to set.
            holder.setBackground(null);
            holder.setBackground(new LayerDrawable(new Drawable[] {original, pills}));
        }
    }

    private static PillsDrawable findPills(Drawable background) {
        if (background instanceof PillsDrawable) {
            return (PillsDrawable) background;
        }
        if (background instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) background;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) {
                if (layers.getDrawable(i) instanceof PillsDrawable) {
                    return (PillsDrawable) layers.getDrawable(i);
                }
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

    private static final class PillsDrawable extends Drawable {
        private final View holder;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float density;
        private String lastSignature = "";
        int slotCount;

        PillsDrawable(View holder, int slotCount) {
            this.holder = holder;
            this.slotCount = slotCount;
            this.density = holder.getContext().getResources().getDisplayMetrics().density;
        }

        /** Repaints only when the slots' text or position changed. */
        void refresh() {
            if (!(holder instanceof ViewGroup)) {
                return;
            }
            ViewGroup group = (ViewGroup) holder;
            StringBuilder signature = new StringBuilder();
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                TextView text = findTextView(child);
                signature.append(child.getVisibility()).append(':')
                        .append(child.getLeft()).append(':').append(child.getRight()).append(':')
                        .append(text == null ? "" : String.valueOf(text.getText()))
                        .append('|');
            }
            String current = signature.toString();
            if (!current.equals(lastSignature)) {
                lastSignature = current;
                invalidateSelf();
            }
        }

        @Override
        public void draw(Canvas canvas) {
            if (!(holder instanceof ViewGroup) || slotCount <= 0) {
                return;
            }
            ViewGroup group = (ViewGroup) holder;
            int holderWidth = holder.getWidth();
            if (holderWidth <= 0 || group.getChildCount() == 0) {
                return;
            }
            float hGap = HORIZONTAL_GAP_DP * density;
            float vGap = VERTICAL_GAP_DP * density;
            float minSlotWidth = MIN_SLOT_WIDTH_DP * density;
            float pillWidth = holderWidth / (float) slotCount - 2f * hGap;
            if (pillWidth <= 0f) {
                return;
            }

            // Theme colour: text colour of the first slot that has a text view.
            boolean haveColor = false;
            for (int i = 0; i < group.getChildCount() && !haveColor; i++) {
                TextView text = findTextView(group.getChildAt(i));
                if (text != null) {
                    paint.setColor(pillFillColor(text.getCurrentTextColor()));
                    haveColor = true;
                }
            }
            if (!haveColor) {
                return;
            }

            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE
                        || child.getWidth() < minSlotWidth) {
                    continue;
                }
                TextView text = findTextView(child);
                if (text != null) {
                    CharSequence value = text.getText();
                    if (value == null || value.length() == 0) {
                        continue;
                    }
                }
                float top = child.getTop() + vGap;
                float bottom = child.getBottom() - vGap;
                if (bottom - top <= 0f) {
                    continue;
                }
                float centerX = (child.getLeft() + child.getRight()) / 2f
                        + child.getTranslationX();
                rect.set(centerX - pillWidth / 2f, top, centerX + pillWidth / 2f, bottom);
                float radius = (bottom - top) / 2f;
                canvas.drawRoundRect(rect, radius, radius, paint);
            }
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
