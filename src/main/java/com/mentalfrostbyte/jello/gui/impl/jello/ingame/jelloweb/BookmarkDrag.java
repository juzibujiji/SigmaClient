package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import static com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebStyle.inside;

// 旧存档中第 0 项贴近底部的添加键，向上递增。预览期间不改存档顺序。
final class BookmarkDrag {
    static final int PITCH = 48;
    static final int WIDTH = 58;
    static final int FOOTER = 54;
    enum Drop { OPEN, MOVE, REMOVE, CANCEL }

    float x, top, bottom, scroll, targetScroll;
    int count, source = -1, target = -1;
    boolean dragging;
    private float pressX, pressY, grabOffset;
    float liftedY;

    void layout(float x, float top, float bottom, int count) {
        this.x = x;
        this.top = top;
        this.bottom = bottom;
        this.count = count;
        scroll = clamp(scroll);
        targetScroll = clamp(targetScroll);
    }

    float limit() {
        return Math.max(0, count * PITCH + 8 - (bottom - top));
    }

    float clamp(float value) {
        return Math.max(0, Math.min(limit(), value));
    }

    boolean inStrip(float mx, float my) {
        return inside(mx, my, x, top, WIDTH, bottom - top);
    }

    boolean overBin(float mx, float my) {
        return inside(mx, my, x + (WIDTH - 40) / 2F, bottom + (FOOTER - 40) / 2F, 40, 40);
    }

    float center(int index) {
        return bottom - 4 - PITCH / 2F - index * PITCH + scroll;
    }

    int nearest(float y) {
        return Math.round((center(0) - y) / PITCH);
    }

    void begin(int index, float mx, float my, float center) {
        source = target = index;
        targetScroll = scroll;
        pressX = mx;
        pressY = my;
        grabOffset = my - center;
        liftedY = center;
        dragging = false;
    }

    void update(float mx, float my, float dt) {
        if (source >= 0 && (Math.abs(mx - pressX) > 4 || Math.abs(my - pressY) > 4)) dragging = true;
        if (!dragging) {
            scroll = WebStyle.approach(scroll, targetScroll, dt);
            return;
        }
        if (inStrip(mx, my)) {
            float velocity = Math.max(0, 1 - (my - top) / 34) - Math.max(0, 1 - (bottom - my) / 34);
            targetScroll = scroll = clamp(scroll + velocity * dt * 350);
        }
        liftedY = Math.max(top + 17, Math.min(bottom - 17, my - grabOffset));
        target = inStrip(mx, my) ? Math.max(0, Math.min(count - 1, nearest(liftedY))) : source;
    }

    int slot(int index) {
        if (!dragging) return index;
        if (index == source) return target;
        if (index > source && index <= target) return index - 1;
        if (index < source && index >= target) return index + 1;
        return index;
    }

    Drop release(float mx, float my) {
        if (source < 0 || source >= count) return Drop.CANCEL;
        update(mx, my, 0);
        if (!dragging) return inStrip(mx, my) ? Drop.OPEN : Drop.CANCEL;
        if (overBin(mx, my)) return Drop.REMOVE;
        return inStrip(mx, my) && target != source ? Drop.MOVE : Drop.CANCEL;
    }

    void cancel() {
        source = target = -1;
        dragging = false;
    }
}
