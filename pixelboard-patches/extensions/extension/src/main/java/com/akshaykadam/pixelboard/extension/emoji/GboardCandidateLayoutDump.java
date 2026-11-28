/**
 * PixelBoard - Gboard Enhancement Mod
 *
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.emoji;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.reflect.Field;

/**
 * Temporary debug helper: once per process, after suggestions are shown, copies the view
 * structure around the candidate strip to the clipboard (class names, ids, sizes, no typed
 * text) so the strip layout can be inspected without decompiling Gboard.
 */
final class GboardCandidateLayoutDump {

    private static volatile boolean dumped = false;

    private GboardCandidateLayoutDump() {
    }

    static void dumpOnce(View holder) {
        if (!GboardCandidatePillStyle.DEBUG_DUMP || dumped || !(holder instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) holder;
        if (holder.getWidth() <= 0 || !hasShownText(group)) {
            return;
        }
        dumped = true;
        try {
            String text = build(holder);
            Context context = holder.getContext();
            ClipboardManager clipboard =
                    (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("PixelBoard layout", text));
                Toast.makeText(context, "PixelBoard: структура скопирована в буфер обмена",
                        Toast.LENGTH_LONG).show();
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasShownText(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            TextView text = GboardCandidatePillStyle.findTextView(group.getChildAt(i));
            if (text != null && text.getText() != null && text.getText().length() > 0) {
                return true;
            }
        }
        return false;
    }

    private static String build(View holder) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("== holder class chain ==\n");
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            sb.append(c.getName()).append('\n');
        }

        sb.append("== holder declared fields (Drawable/View/int/boolean) ==\n");
        for (Class<?> c = holder.getClass(); c != null && c != Object.class
                && !c.getName().startsWith("android."); c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                Class<?> t = f.getType();
                if (Drawable.class.isAssignableFrom(t) || View.class.isAssignableFrom(t)
                        || t == int.class || t == boolean.class) {
                    sb.append(c.getSimpleName()).append('.').append(f.getName())
                            .append(" : ").append(t.getSimpleName());
                    if (Drawable.class.isAssignableFrom(t)) {
                        try {
                            f.setAccessible(true);
                            Object value = f.get(holder);
                            sb.append(" = ").append(value == null ? "null"
                                    : value.getClass().getName()
                                    + " " + ((Drawable) value).getIntrinsicWidth() + "x"
                                    + ((Drawable) value).getIntrinsicHeight());
                        } catch (Throwable ignored) {
                        }
                    }
                    sb.append('\n');
                }
            }
        }

        sb.append("== ancestors (holder first) ==\n");
        View v = holder;
        for (int depth = 0; v != null && depth < 14; depth++) {
            describe(sb, v, depth);
            ViewParent parent = v.getParent();
            v = parent instanceof View ? (View) parent : null;
        }

        sb.append("== children of each ancestor ==\n");
        v = holder;
        for (int depth = 0; v != null && depth < 8; depth++) {
            ViewParent parent = v.getParent();
            if (parent instanceof ViewGroup) {
                ViewGroup pg = (ViewGroup) parent;
                sb.append("-- children of level ").append(depth + 1).append(" --\n");
                for (int i = 0; i < pg.getChildCount(); i++) {
                    describe(sb, pg.getChildAt(i), 1);
                }
            }
            v = parent instanceof View ? (View) parent : null;
        }

        sb.append("== holder subtree ==\n");
        tree(sb, holder, 0);

        sb.append("== keyboard holder subtree (all rows) ==\n");
        for (ViewParent p = holder.getParent(); p instanceof View; p = p.getParent()) {
            if (p.getClass().getName().endsWith(".KeyboardHolder")) {
                tree(sb, (View) p, 0);
                break;
            }
        }
        return sb.toString();
    }

    private static void tree(StringBuilder sb, View view, int depth) {
        describe(sb, view, depth);
        if (depth >= 3 || !(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            tree(sb, group.getChildAt(i), depth + 1);
        }
    }

    private static void describe(StringBuilder sb, View view, int depth) {
        for (int i = 0; i < depth && i < 6; i++) {
            sb.append("  ");
        }
        sb.append(view.getClass().getName());
        int id = view.getId();
        if (id != View.NO_ID) {
            sb.append(" id=0x").append(Integer.toHexString(id));
            try {
                sb.append('/').append(view.getResources().getResourceEntryName(id));
            } catch (Throwable ignored) {
            }
        }
        sb.append(" [").append(view.getLeft()).append(',').append(view.getTop()).append(',')
                .append(view.getRight()).append(',').append(view.getBottom()).append("] ")
                .append(view.getWidth()).append('x').append(view.getHeight());
        sb.append(" vis=").append(view.getVisibility());
        if (view.getAlpha() != 1f) {
            sb.append(" alpha=").append(view.getAlpha());
        }
        Drawable bg = view.getBackground();
        if (bg != null) {
            sb.append(" bg=").append(bg.getClass().getSimpleName());
        }
        if (view.getOutlineProvider() != null) {
            sb.append(" outline=").append(view.getOutlineProvider().getClass().getSimpleName());
        }
        if (view.getClipToOutline()) {
            sb.append(" clipToOutline");
        }
        if (view instanceof ViewGroup && !((ViewGroup) view).getClipChildren()) {
            sb.append(" noClipChildren");
        }
        if (view.getElevation() != 0f) {
            sb.append(" elev=").append(view.getElevation());
        }
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            sb.append(" textLen=").append(text == null ? 0 : text.length());
        }
        if (view instanceof ViewGroup) {
            sb.append(" children=").append(((ViewGroup) view).getChildCount());
        }
        sb.append('\n');
    }
}
