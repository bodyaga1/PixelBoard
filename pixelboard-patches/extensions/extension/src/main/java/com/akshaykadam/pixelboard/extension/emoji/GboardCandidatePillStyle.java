/**
 * PixelBoard - Gboard Enhancement Mod
 *
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.emoji;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import com.akshaykadam.pixelboard.extension.settings.GboardKeyboardStyleSettings;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Map;
import java.util.WeakHashMap;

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
 *   <li>With exactly one suggestion the pill is sized to the word instead.</li>
 *   <li>The thin divider views between the slots are hidden.</li>
 * </ul>
 */
public final class GboardCandidatePillStyle {

    /** Master switch for the pill style. */
    static final boolean ENABLED = true;

    /** Temporary: copy the candidate strip view structure to the clipboard once. */
    static final boolean DEBUG_DUMP = false;

    /** Pill fill alpha (0-255) applied to the candidate text colour. */
    static final int FILL_ALPHA = 0x26;

    private static final float HORIZONTAL_GAP_DP = 3f;
    private static final float VERTICAL_GAP_DP = 5f;
    private static final float MIN_SLOT_WIDTH_DP = 24f;
    private static final float SINGLE_WORD_PADDING_DP = 16f;

    /** Corner radius of the sides where two segments meet (outer ends are fully round). */
    private static final float SEGMENT_INNER_RADIUS_DP = 6f;

    /** Radius of the top corners of the whole suggestion row (0 disables rounding). */
    private static final float HEADER_CORNER_RADIUS_DP = 28f;

    /** Top strip (dp) cut off the keyboard: hides the thin line Gboard draws at its top edge. */
    private static final float HEADER_TOP_TRIM_DP = 2f;

    /** Nested divider views (e.g. 3x72 px) are at most this wide and clearly taller than wide. */
    private static final float NESTED_DIVIDER_MAX_WIDTH_DP = 2.5f;

    /** Last candidate text colour seen; the toolbar plates reuse it so both match the theme. */
    private static volatile int themeTextColor = 0;

    /** Views that already got a plate (weak, so views can be collected). */
    private static final Map<View, Boolean> PLATED =
            java.util.Collections.synchronizedMap(new WeakHashMap<View, Boolean>());

    /** Plate and layout listener per view, so the plate can be removed when turned off. */
    private static final Map<View, Object[]> PLATES =
            java.util.Collections.synchronizedMap(new WeakHashMap<View, Object[]>());

    /** Divider views we hid ourselves (restored when the setting is turned off). */
    private static final Map<View, Boolean> HIDDEN_DIVIDERS =
            java.util.Collections.synchronizedMap(new WeakHashMap<View, Boolean>());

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
                    GboardCandidateLayoutDump.dumpOnce(parent);
                    return;
                }
                current = parent;
            }
        } catch (Throwable ignored) {
        }
    }

    /** Roots (keyboard windows) that already have our layout watcher. */
    private static final Map<View, Boolean> WATCHED_ROOTS =
            java.util.Collections.synchronizedMap(new WeakHashMap<View, Boolean>());

    /**
     * Plates used to be installed only while a candidate text view was drawing. After a language
     * switch Gboard builds NEW toolbar views, and with no suggestions on screen nothing drew a
     * candidate, so the new toolbar stayed without plates. This watcher re-runs the plate
     * installation on every layout pass of the keyboard window (it is idempotent and cheap).
     */
    private static void watchRootForToolbar(View holder) {
        final View root = holder.getRootView();
        if (root == null || WATCHED_ROOTS.put(root, Boolean.TRUE) != null) {
            return;
        }
        root.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    private java.lang.ref.WeakReference<View> cachedHolder;
                    private long lastBarScan;

                    @Override
                    public void onGlobalLayout() {
                        try {
                            View h = cachedHolder == null ? null : cachedHolder.get();
                            if (h == null || !h.isAttachedToWindow()) {
                                h = findCandidatesHolder(root, 0);
                                cachedHolder = h == null ? null
                                        : new java.lang.ref.WeakReference<View>(h);
                            }
                            if (h != null) {
                                installToolbarPlates(h);
                            }
                            // The toolbar pill: the bar is not always a sibling of the
                            // candidates holder (e.g. after a language switch), so look for it
                            // in the whole window, at most every 100 ms.
                            long now = android.os.SystemClock.uptimeMillis();
                            if (now - lastBarScan >= 100L) {
                                lastBarScan = now;
                                plateAccessPointsBars(root, 0);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
    }

    /** Puts the toolbar pill and the two round button plates on every matching view in the window (idempotent). */
    private static void plateAccessPointsBars(View view, int depth) {
        if (view.getId() != View.NO_ID && !PLATED.containsKey(view)) {
            try {
                String name = view.getResources().getResourceEntryName(view.getId());
                android.content.Context ctx = view.getContext();
                if ("key_pos_header_access_points_menu".equals(name)
                        && GboardKeyboardStyleSettings.isEnabled(ctx,
                                GboardKeyboardStyleSettings.PREF_KEY_TOOLBAR_PLATES)) {
                    addPlate(view, true);
                } else if ("key_pos_header_power_key".equals(name)
                        && GboardKeyboardStyleSettings.isEnabled(ctx,
                                GboardKeyboardStyleSettings.PREF_KEY_RIGHT_BUTTON_PLATE)) {
                    hideNativeBackgrounds(view);
                    addPlate(view, true);
                }
            } catch (Throwable ignored) {
            }
        }
        if (view.getClass().getName().endsWith("AccessPointsBar")) {
            if (GboardKeyboardStyleSettings.isEnabled(view.getContext(),
                    GboardKeyboardStyleSettings.PREF_KEY_TOOLBAR_PLATES)) {
                addPlate(view, false);
            }
            return;
        }
        if (depth > 14 || !(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            plateAccessPointsBars(group.getChildAt(i), depth + 1);
        }
    }

    private static View findCandidatesHolder(View view, int depth) {
        if (view.getClass().getName().contains("CandidatesHolderView")) {
            return view;
        }
        if (depth > 12 || !(view instanceof ViewGroup)) {
            return null;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = findCandidatesHolder(group.getChildAt(i), depth + 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static void installOnHolder(View holder, int slotCount) {
        android.content.Context context = holder.getContext();
        if (GboardKeyboardStyleSettings.isEnabled(context,
                GboardKeyboardStyleSettings.PREF_KEY_HIDE_DIVIDERS)) {
            hideDividers(holder);
        } else {
            restoreDividers(holder);
        }
        if (GboardKeyboardStyleSettings.isEnabled(context,
                GboardKeyboardStyleSettings.PREF_KEY_ROUND_TOP)) {
            roundHeaderTop(holder);
        } else {
            restoreHeaderTop(holder);
        }
        installToolbarPlates(holder);
        watchRootForToolbar(holder);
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

    /**
     * Toolbar plates: a pill behind the toolbar buttons (AccessPointsBar, shown when there are no
     * suggestions) and a round plate behind the menu button on the left. Both are drawn in the
     * view overlay, so Gboard resetting backgrounds cannot remove them.
     */
    private static void installToolbarPlates(View holder) {
        if (!(holder.getParent() instanceof ViewGroup)) {
            return;
        }
        android.content.Context context = holder.getContext();
        boolean toolbarPlates = GboardKeyboardStyleSettings.isEnabled(context,
                GboardKeyboardStyleSettings.PREF_KEY_TOOLBAR_PLATES);
        boolean rightPlate = GboardKeyboardStyleSettings.isEnabled(context,
                GboardKeyboardStyleSettings.PREF_KEY_RIGHT_BUTTON_PLATE);
        ViewGroup siblings = (ViewGroup) holder.getParent();
        for (int i = 0; i < siblings.getChildCount(); i++) {
            View child = siblings.getChildAt(i);
            if (child.getClass().getName().endsWith("AccessPointsBar")) {
                if (toolbarPlates) {
                    addPlate(child, false);
                } else {
                    removePlate(child);
                }
            }
        }
        for (ViewParent p = holder.getParent(); p instanceof View; p = p.getParent()) {
            if (!p.getClass().getName().endsWith("ScaledKeyboardViewInner")) {
                continue;
            }
            ViewGroup row = (ViewGroup) p;
            for (int i = 0; i < row.getChildCount(); i++) {
                View child = row.getChildAt(i);
                if (child.getId() == View.NO_ID) {
                    continue;
                }
                try {
                    String name = child.getResources().getResourceEntryName(child.getId());
                    if ("key_pos_header_access_points_menu".equals(name)) {
                        if (toolbarPlates) {
                            addPlate(child, true);
                        } else {
                            removePlate(child);
                        }
                    } else if ("key_pos_header_power_key".equals(name)) {
                        // Right button (mic / settings): replace Gboard's own, differently
                        // coloured circle with the same plate as the other buttons.
                        if (rightPlate) {
                            hideNativeBackgrounds(child);
                            addPlate(child, true);
                        } else {
                            removePlate(child);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            return;
        }
    }

    /** Makes Gboard's own circle behind the button transparent (icons are left untouched). */
    private static void hideNativeBackgrounds(View view) {
        if (!(view instanceof ImageView) && !(view instanceof TextView)) {
            Drawable bg = view.getBackground();
            if (bg != null && bg.getAlpha() != 0) {
                try {
                    bg.mutate().setAlpha(0);
                } catch (Throwable ignored) {
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                hideNativeBackgrounds(group.getChildAt(i));
            }
        }
    }

    private static void addPlate(final View view, boolean circle) {
        if (PLATED.put(view, Boolean.TRUE) != null) {
            return;
        }
        final PlateDrawable plate = new PlateDrawable(view, circle);
        view.getOverlay().add(plate);
        if (view.getWidth() > 0) {
            plate.setBounds(0, 0, view.getWidth(), view.getHeight());
        }
        View.OnLayoutChangeListener listener = new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                    int ol, int ot, int or, int ob) {
                plate.setBounds(0, 0, r - l, b - t);
            }
        };
        view.addOnLayoutChangeListener(listener);
        PLATES.put(view, new Object[] {plate, listener});
    }

    private static void removePlate(View view) {
        Object[] entry = PLATES.remove(view);
        if (entry == null) {
            return;
        }
        view.getOverlay().remove((Drawable) entry[0]);
        view.removeOnLayoutChangeListener((View.OnLayoutChangeListener) entry[1]);
        PLATED.remove(view);
        view.invalidate();
    }

    /** Theme colour for the plates: candidate text colour, else a toolbar icon tint, else a default. */
    private static int themeColor(View view) {
        if (themeTextColor != 0) {
            return themeTextColor;
        }
        int tint = findIconTint(view);
        if (tint != 0) {
            return tint;
        }
        boolean night = (view.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        return night ? 0xFFEDE0DC : 0xFF201A19;
    }

    private static int findIconTint(View view) {
        if (view instanceof ImageView) {
            ColorStateList tint = ((ImageView) view).getImageTintList();
            if (tint != null) {
                return tint.getDefaultColor() | 0xFF000000;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                int found = findIconTint(group.getChildAt(i));
                if (found != 0) {
                    return found;
                }
            }
        }
        return 0;
    }

    private static final class PlateDrawable extends Drawable {
        private final View view;
        private final boolean circle;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path path = new Path();
        private final float[] radii = new float[8];
        private final float density;

        PlateDrawable(View view, boolean circle) {
            this.view = view;
            this.circle = circle;
            this.density = view.getResources().getDisplayMetrics().density;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) {
                return;
            }
            paint.setColor(pillFillColor(themeColor(view)));
            float hGap = HORIZONTAL_GAP_DP * density;
            float vGap = VERTICAL_GAP_DP * density;
            if (circle) {
                float size = Math.min(b.width(), b.height() - 2f * vGap);
                if (size > 0f) {
                    canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), size / 2f, paint);
                }
                return;
            }
            rect.set(b.left + hGap, b.top + vGap, b.right - hGap, b.bottom - vGap);
            if (rect.height() <= 0f) {
                return;
            }
            float outer = rect.height() / 2f;
            float[] cuts = segmentCuts(view, rect.left, rect.right);
            if (cuts.length == 0) {
                canvas.drawRoundRect(rect, outer, outer, paint);
                return;
            }
            // Segmented pill: one segment per toolbar button, small gaps between them,
            // fully round outer ends and a small radius where segments meet.
            float inner = SEGMENT_INNER_RADIUS_DP * density;
            float top = rect.top;
            float bottom = rect.bottom;
            for (int i = 0; i <= cuts.length; i++) {
                boolean first = i == 0;
                boolean last = i == cuts.length;
                float left = first ? rect.left : cuts[i - 1] + hGap / 2f;
                float right = last ? rect.right : cuts[i] - hGap / 2f;
                if (right - left <= 0f) {
                    continue;
                }
                float l = first ? outer : inner;
                float r = last ? outer : inner;
                radii[0] = l; radii[1] = l;
                radii[2] = r; radii[3] = r;
                radii[4] = r; radii[5] = r;
                radii[6] = l; radii[7] = l;
                RectF seg = new RectF(left, top, right, bottom);
                path.reset();
                path.addRoundRect(seg, radii, Path.Direction.CW);
                canvas.drawPath(path, paint);
            }
        }

        /**
         * X positions (bar coordinates) halfway between neighbouring toolbar buttons. Descends
         * through single-child wrappers (e.g. a scroll view). Empty when fewer than two buttons.
         */
        private static float[] segmentCuts(View bar, float min, float max) {
            if (!(bar instanceof ViewGroup)) {
                return new float[0];
            }
            ViewGroup group = (ViewGroup) bar;
            float offset = 0f;
            for (int depth = 0; depth < 3; depth++) {
                int visible = 0;
                View only = null;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View c = group.getChildAt(i);
                    if (c.getVisibility() == View.VISIBLE && c.getWidth() > 0) {
                        visible++;
                        only = c;
                    }
                }
                if (visible == 1 && only instanceof ViewGroup) {
                    offset += only.getLeft() - group.getScrollX();
                    group = (ViewGroup) only;
                } else {
                    break;
                }
            }
            java.util.ArrayList<float[]> spans = new java.util.ArrayList<float[]>();
            for (int i = 0; i < group.getChildCount(); i++) {
                View c = group.getChildAt(i);
                if (c.getVisibility() == View.VISIBLE && c.getWidth() > 0) {
                    spans.add(new float[] {c.getLeft() + offset, c.getRight() + offset});
                }
            }
            if (spans.size() < 2) {
                return new float[0];
            }
            java.util.Collections.sort(spans, new java.util.Comparator<float[]>() {
                @Override
                public int compare(float[] a, float[] b) {
                    return Float.compare(a[0], b[0]);
                }
            });
            java.util.ArrayList<Float> cuts = new java.util.ArrayList<Float>();
            for (int i = 0; i + 1 < spans.size(); i++) {
                float x = (spans.get(i)[1] + spans.get(i + 1)[0]) / 2f;
                if (x > min && x < max) {
                    cuts.add(x);
                }
            }
            float[] result = new float[cuts.size()];
            for (int i = 0; i < result.length; i++) {
                result[i] = cuts.get(i);
            }
            return result;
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

    /** Hides the thin separator views Gboard puts between candidate slots. */
    private static void hideDividers(View holder) {
        if (!(holder instanceof ViewGroup)) {
            return;
        }
        if (holder instanceof LinearLayout) {
            LinearLayout linear = (LinearLayout) holder;
            if (linear.getShowDividers() != LinearLayout.SHOW_DIVIDER_NONE) {
                linear.setShowDividers(LinearLayout.SHOW_DIVIDER_NONE);
            }
        }
        ViewGroup group = (ViewGroup) holder;
        float density = holder.getResources().getDisplayMetrics().density;
        float minSlotWidth = MIN_SLOT_WIDTH_DP * density;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getAlpha() != 0f && isDivider(child, minSlotWidth)) {
                HIDDEN_DIVIDERS.put(child, Boolean.TRUE);
                child.setAlpha(0f);
            } else if (child instanceof ViewGroup) {
                hideNestedDividers((ViewGroup) child, density);
            }
        }
    }

    /**
     * Gboard keeps the separator inside each suggestion slot (SoftKeyView > FrameLayout > thin
     * view), so it is not a direct child of the holder. Matches by shape, not by obfuscated
     * class name or id: very narrow, clearly taller than wide, and no text inside.
     */
    private static void hideNestedDividers(ViewGroup group, float density) {
        float maxWidth = Math.max(NESTED_DIVIDER_MAX_WIDTH_DP * density, 4f);
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            int width = child.getWidth();
            int height = child.getHeight();
            if (child instanceof ViewGroup) {
                hideNestedDividers((ViewGroup) child, density);
            } else if (width > 0 && width <= maxWidth && height >= width * 4
                    && !(child instanceof TextView) && child.getAlpha() != 0f) {
                HIDDEN_DIVIDERS.put(child, Boolean.TRUE);
                child.setAlpha(0f);
            }
        }
    }

    /** Brings back the divider views this class hid earlier. */
    private static void restoreDividers(View holder) {
        if (HIDDEN_DIVIDERS.isEmpty()) {
            return;
        }
        View[] views = HIDDEN_DIVIDERS.keySet().toArray(new View[0]);
        for (View view : views) {
            if (view != null) {
                view.setAlpha(1f);
            }
        }
        HIDDEN_DIVIDERS.clear();
        if (holder instanceof LinearLayout) {
            // Divider drawables of the holder itself are Gboard's own; leave them as they were.
            holder.invalidate();
        }
    }

    /** Removes the rounded outline from the views clipTopCorners() changed. */
    private static void restoreHeaderTop(View holder) {
        for (ViewParent p = holder.getParent(); p instanceof View; p = p.getParent()) {
            View view = (View) p;
            if (view.getOutlineProvider() instanceof TopRoundedOutline) {
                view.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
                view.setClipToOutline(false);
            }
        }
    }

    /**
     * Rounds the top corners of the whole keyboard (emoji row + suggestions + keys), not just
     * the suggestion row: finds KeyboardHolder (class name is not obfuscated), which stacks all
     * the rows, and clips it together with the ancestors that have the same height (the
     * keyboard background lives there). Falls back to the suggestion row if it is not found.
     */
    private static void roundHeaderTop(View holder) {
        if (HEADER_CORNER_RADIUS_DP <= 0f) {
            return;
        }
        float radius = HEADER_CORNER_RADIUS_DP * holder.getResources().getDisplayMetrics().density;
        View rows = null;
        View fallback = null;
        for (ViewParent p = holder.getParent(); p instanceof View; p = p.getParent()) {
            String name = p.getClass().getName();
            if (fallback == null && name.endsWith("ScaledKeyboardViewInner")) {
                fallback = (View) p;
            }
            if (name.endsWith(".KeyboardHolder")) {
                rows = (View) p;
                break;
            }
        }
        if (rows == null) {
            if (fallback != null) {
                clipTopCorners(fallback, radius);
            }
            return;
        }
        clipTopCorners(rows, radius);
        int height = rows.getHeight();
        for (ViewParent p = rows.getParent(); p instanceof View; p = p.getParent()) {
            View view = (View) p;
            if (height <= 0 || view.getHeight() > height + 4) {
                break; // reached the full-screen input view
            }
            clipTopCorners(view, radius);
        }
    }

    private static void clipTopCorners(View view, float radius) {
        if (view.getOutlineProvider() instanceof TopRoundedOutline) {
            return;
        }
        float trim = HEADER_TOP_TRIM_DP * view.getResources().getDisplayMetrics().density;
        view.setOutlineProvider(new TopRoundedOutline(radius, trim));
        view.setClipToOutline(true);
        // The elevation shadow would draw a line along the top edge.
        view.setElevation(0f);
        view.setTranslationZ(0f);
    }

    private static final class TopRoundedOutline extends ViewOutlineProvider {
        private final float radius;
        private final float trim;

        TopRoundedOutline(float radius, float trim) {
            this.radius = radius;
            this.trim = trim;
        }

        @Override
        public void getOutline(View view, Outline outline) {
            // Bottom edge is pushed past the view so only the top corners are rounded.
            outline.setRoundRect(0, (int) trim, view.getWidth(),
                    (int) (view.getHeight() + radius), radius);
        }
    }

    private static boolean isDivider(View child, float minSlotWidth) {
        if (findTextView(child) != null) {
            return false;
        }
        if (child.getId() != View.NO_ID) {
            try {
                String name = child.getResources().getResourceEntryName(child.getId());
                if (name != null) {
                    String lower = name.toLowerCase();
                    if (lower.contains("divider") || lower.contains("separator")) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        int width = child.getWidth();
        return width > 0 && width < minSlotWidth;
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

    static TextView findTextView(View view) {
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
        private final Path path = new Path();
        private final float[] radii = new float[8];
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
                    themeTextColor = text.getCurrentTextColor();
                    paint.setColor(pillFillColor(themeTextColor));
                    haveColor = true;
                }
            }
            if (!haveColor) {
                return;
            }

            // Slots that actually show a suggestion.
            int shown = 0;
            View onlyChild = null;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (isShownSlot(child, minSlotWidth)) {
                    shown++;
                    onlyChild = child;
                }
            }

            // Segmented pill: all shown slots form ONE pill. The outer ends are fully round,
            // the sides facing a neighbour get a small radius, with a small gap between segments.
            float innerRadius = SEGMENT_INNER_RADIUS_DP * density;
            int index = 0;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (!isShownSlot(child, minSlotWidth)) {
                    continue;
                }
                float top = child.getTop() + vGap;
                float bottom = child.getBottom() - vGap;
                if (bottom - top <= 0f) {
                    continue;
                }
                float outerRadius = (bottom - top) / 2f;
                float shift = child.getTranslationX();
                float left;
                float right;
                boolean first = index == 0;
                boolean last = index == shown - 1;
                if (shown == 1) {
                    // A single suggestion: a full pill sized to the word.
                    float width = pillWidth;
                    TextView text = findTextView(child);
                    if (text != null) {
                        CharSequence value = text.getText();
                        float textWidth = text.getPaint().measureText(value, 0, value.length());
                        width = Math.min(textWidth + 2f * SINGLE_WORD_PADDING_DP * density,
                                holderWidth - 2f * hGap);
                    }
                    float centerX = (child.getLeft() + child.getRight()) / 2f + shift;
                    left = centerX - width / 2f;
                    right = centerX + width / 2f;
                } else {
                    left = child.getLeft() + shift + (first ? hGap : hGap / 2f);
                    right = child.getRight() + shift - (last ? hGap : hGap / 2f);
                }
                float l = first ? outerRadius : innerRadius;
                float r = last ? outerRadius : innerRadius;
                radii[0] = l; radii[1] = l;
                radii[2] = r; radii[3] = r;
                radii[4] = r; radii[5] = r;
                radii[6] = l; radii[7] = l;
                rect.set(left, top, right, bottom);
                path.reset();
                path.addRoundRect(rect, radii, Path.Direction.CW);
                canvas.drawPath(path, paint);
                index++;
            }
        }

        private boolean isShownSlot(View child, float minSlotWidth) {
            if (child.getVisibility() != View.VISIBLE || child.getWidth() < minSlotWidth) {
                return false;
            }
            TextView text = findTextView(child);
            if (text == null) {
                return true;
            }
            CharSequence value = text.getText();
            return value != null && value.length() > 0;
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
