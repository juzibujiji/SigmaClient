package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.BookmarkManager.BookmarkEntry;
import com.mentalfrostbyte.jello.util.client.render.Resources;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import com.mentalfrostbyte.jello.util.system.math.smoothing.QuadraticEasing;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebStyle.*;

public final class BookmarkRail {
    public static final int WIDTH = BookmarkDrag.WIDTH;
    private static final int FOOTER = BookmarkDrag.FOOTER;
    private final BookmarkDrag drag = new BookmarkDrag();
    private final BookmarkManager manager;
    private final Map<BookmarkEntry, Float> positions = new IdentityHashMap<>();
    private BookmarkEntry held, removed;
    private int removedIndex;
    private long removedAt;
    private float removedY, bin, lifted, footerHover;
    private float marker = Float.NaN;
    private float hoverSlot, hoverAmount;
    private int hoverIndex = -1;
    private long hoverStart;

    public BookmarkRail(BookmarkManager manager) {
        this.manager = manager;
    }

    public void layout(float x, float top, float end) {
        List<BookmarkEntry> list = manager.getBookmarks();
        drag.layout(x, top, end - FOOTER, list.size());
        if (held != null && (drag.source >= list.size() || list.get(drag.source) != held)) cancel();
    }

    public boolean pressed() {
        return held != null;
    }

    public void cancel() {
        held = null;
        drag.cancel();
    }

    public boolean footer(int mx, int my) {
        return inside(mx, my, drag.x + 5, drag.bottom + 4, WIDTH - 10, FOOTER - 8);
    }

    public boolean scroll(int mx, int my, float delta) {
        if (!drag.inStrip(mx, my)) return false;
        if (!pressed()) drag.targetScroll = drag.clamp(drag.targetScroll + delta * BookmarkDrag.PITCH);
        return true;
    }

    public float center(int i) {
        BookmarkEntry entry = manager.getBookmarks().get(i);
        Float slot = positions.get(entry);
        return drag.center(0) - (slot == null ? i : slot) * BookmarkDrag.PITCH;
    }

    public int hit(int mx, int my) {
        if (!drag.inStrip(mx, my) || Math.abs(mx - drag.x - WIDTH / 2F) > 22) return -1;
        for (int i = 0; i < drag.count; i++) {
            if (Math.abs(my - center(i)) < 22) return i;
        }
        return -1;
    }

    public void press(int index, int mx, int my) {
        held = manager.getBookmarks().get(index);
        drag.begin(index, mx, my, center(index));
    }

    public BookmarkEntry release(int mx, int my) {
        BookmarkEntry clicked = null;
        if (held != null && manager.getBookmarks().indexOf(held) == drag.source) {
            switch (drag.release(mx, my)) {
                case OPEN -> { if (hit(mx, my) == drag.source) clicked = held; }
                case MOVE -> manager.moveBookmark(held, drag.target);
                case REMOVE -> remove(drag.source);
                case CANCEL -> { }
            }
        }
        cancel();
        return clicked;
    }

    public void remove(int index) {
        removedY = pressed() ? drag.liftedY : center(index);
        removedIndex = index;
        removed = manager.getBookmarks().get(index);
        removedAt = System.currentTimeMillis();
        manager.removeBookmark(index);
        positions.remove(removed);
        drag.layout(drag.x, drag.top, drag.bottom, manager.getBookmarks().size());
    }

    public boolean canUndo() {
        return removed != null && System.currentTimeMillis() - removedAt < 5000L;
    }

    public boolean undo() {
        if (!canUndo()) return false;
        manager.restoreBookmark(removed, removedIndex);
        removed = null;
        reveal(removedIndex);
        return true;
    }

    public void reveal(int index) {
        drag.layout(drag.x, drag.top, drag.bottom, manager.getBookmarks().size());
        float cy = drag.center(index);
        float visibleY = Math.min(drag.bottom - 24, Math.max(drag.top + 24, cy));
        drag.targetScroll = drag.clamp(drag.scroll + visibleY - cy);
    }

    static int activeIndex(List<BookmarkEntry> list, String url) {
        if (url == null || url.isEmpty()) return -1;
        String host = BookmarkManager.extractHost(url);
        int unique = -1;
        for (int i = 0; i < list.size(); i++) {
            BookmarkEntry entry = list.get(i);
            if (entry.url.equals(url)) return i;
            if (!host.isEmpty() && host.equals(entry.host)) unique = unique == -1 ? i : -2;
        }
        return Math.max(-1, unique);
    }

    public String hint() {
        if (hoverIndex < 0 || hoverIndex >= drag.count || pressed() || System.currentTimeMillis() - hoverStart < 300) return "";
        BookmarkEntry e = manager.getBookmarks().get(hoverIndex);
        return e.title + "   ·   " + e.url;
    }

    public void draw(WebStyle style, String url, int mx, int my, float dt, float scale) {
        List<BookmarkEntry> list = manager.getBookmarks();
        drag.update(mx, my, dt);
        int hover = pressed() ? -1 : hit(mx, my);
        long now = System.currentTimeMillis();
        if (hover != hoverIndex) {
            hoverIndex = hover;
            hoverStart = now;
        }
        if (hover >= 0) {
            float slot = (drag.center(0) - center(hover)) / BookmarkDrag.PITCH;
            hoverSlot = hoverAmount < 0.1F ? slot : approach(hoverSlot, slot, dt);
        }
        hoverAmount = approach(hoverAmount, hover >= 0 ? 1 : 0, dt);
        if (now - removedAt >= 5000L) removed = null;
        int active = activeIndex(list, url);
        float middle = drag.x + WIDTH / 2F;
        bin = Math.max(0, Math.min(1, bin + (drag.dragging ? dt : -dt) / 0.30F));
        lifted = Math.max(0, Math.min(1, lifted + (drag.dragging ? dt : -dt) / 0.114F));
        if (positions.size() > list.size() || positions.size() == list.size() && !positions.keySet().containsAll(list)) {
            positions.keySet().retainAll(list);
        }
        float height = drag.bottom - drag.top;
        RenderUtil.startScissor(drag.x, drag.top, WIDTH, height);
        try {
            style.hover(drag.x + 6, snap(drag.center(0) - hoverSlot * BookmarkDrag.PITCH - 21), WIDTH - 12, 42, hoverAmount);
            if (active >= 0) {
                float goal = drag.slot(active);
                marker = Float.isNaN(marker) ? goal : approach(marker, goal, dt);
                float y = drag.center(0) - marker * BookmarkDrag.PITCH;
                if (active == drag.source && drag.dragging) y = drag.liftedY;
                RenderUtil.drawRect2(drag.x, snap(y - 13), 3, 26, SELECTED);
            } else marker = Float.NaN;
            for (int i = 0; i < list.size(); i++) {
                BookmarkEntry entry = list.get(i);
                if (drag.dragging && entry == held) {
                    positions.put(entry, (drag.center(0) - drag.liftedY) / BookmarkDrag.PITCH);
                    continue;
                }
                Float old = positions.get(entry);
                int goal = drag.slot(i);
                if (old == null || old != goal) positions.put(entry, old == null ? (float) goal : approach(old, goal, dt));
                float y = snap(center(i));
                if (y < drag.top - 24 || y > drag.bottom + 24) continue;
                if (i == active) style.hover(drag.x + 6, y - 21, WIDTH - 12, 42, 0.5F);
                drawIcon(entry, middle, y, scale);
            }
            if (removed != null && now - removedAt < 200) {
                float t = (now - removedAt) / 200F;
                drawIcon(removed, middle + WIDTH * t * t, removedY, scale);
            }
            if (drag.dragging) {
                float y = drag.liftedY;
                RenderUtil.drawRoundedRect(middle - 16, y - 16, 32, 32, 14, 0.24F * lifted);
                WebTextureShader.drawRoundedRect(middle - 21, y - 21, 42, 42, 6, RenderUtil2.applyAlpha(style.popup, lifted));
                drawIcon(held, middle, y, scale);
            }
            if (drag.limit() > 0) {
                float bar = Math.max(18, height * height / (height + drag.limit()));
                float y = drag.bottom - bar - (height - bar) * drag.scroll / drag.limit();
                RenderUtil.drawRect2(drag.x + WIDTH - 4, snap(y), 2, bar, RenderUtil2.applyAlpha(style.ink, 0.24F));
            }
        } finally {
            RenderUtil.restoreScissor();
        }
        float cy = drag.bottom + FOOTER / 2F;
        footerHover = approach(footerHover, footer(mx, my) ? 1 : 0, dt);
        RenderUtil.drawRect2(drag.x + 10, drag.bottom, WIDTH - 20, 1, style.line);
        if (bin < 1) {
            if (removed != null) {
                text("Undo", middle - width("Undo", 14) / 2, cy - 7, 14, RenderUtil2.applyAlpha(style.action, 1 - bin), scale);
            } else {
                float s = 25 + 3 * footerHover;
                JelloWebIcons.drawPlus(middle - s / 2, cy - s / 2, s, RenderUtil2.applyAlpha(style.ink, (0.53F + 0.4F * footerHover) * (1 - bin)));
            }
        }
        if (bin > 0) {
            boolean hot = drag.dragging && drag.overBin(mx, my);
            float left = middle - 11 - QuadraticEasing.easeInQuad(1 - bin, 0, 1, 1) * 30;
            RenderUtil.drawImage(snap(left), cy - 13, 22, 26, Resources.trashcanPNG,
                    RenderUtil2.applyAlpha(hot ? 0xFFFF5555 : style.ink, bin * (hot ? 1 : 0.5F)), false);
        }
    }

    private void drawIcon(BookmarkEntry entry, float cx, float cy, float scale) {
        siteIcon(manager.pollFaviconTextureOnRenderThread(entry.url), entry.monogram, entry.accentColor,
                cx - 16, cy - 16, 32, scale);
    }
}
