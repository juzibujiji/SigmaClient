package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import org.newdawn.slick.opengl.Texture;

import java.util.List;

import static com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebStyle.*;

public final class WebTabs {
    public static final int HEIGHT = 34;
    private float x, y, step, indicator = Float.NaN;
    private int first, visible, count, lastActive = -1;

    public void layout(float x, float y, float width, int count, int active) {
        this.x = x;
        this.y = y;
        int capacity = Math.max(1, (int) ((width - 54) / 112));
        int previousVisible = this.visible;
        this.visible = count > 1 ? Math.min(count, capacity) : 0;
        this.step = Math.min(188, (width - (visible < count ? 52 : 8)) / Math.max(1, visible));
        if (count != this.count || active != lastActive || visible != previousVisible) {
            first = Math.max(0, Math.min(Math.min(first, count - visible), active));
            if (active >= first + visible) first = Math.max(0, active - visible + 1);
            if (visible == 0) first = 0;
        }
        this.count = count;
        lastActive = active;
    }

    public boolean scroll(int mx, int my, float delta) {
        if (!contains(mx, my)) return false;
        shift(delta > 0 ? -1 : 1);
        return true;
    }

    private void shift(int amount) {
        first = Math.max(0, Math.min(count - visible, first + amount));
    }

    public boolean contains(int mx, int my) {
        return visible > 0 && inside(mx, my, x, y, visible * step + (visible < count ? 48 : 0), HEIGHT);
    }

    public int hit(int mx, int my) {
        if (!inside(mx, my, x, y, visible * step, HEIGHT)) return -1;
        return first + Math.min(visible - 1, (int) ((mx - x) / step));
    }

    public boolean arrows(int mx, int my) {
        if (visible == 0 || visible == count || !inside(mx, my, x + visible * step, y, 48, HEIGHT)) return false;
        shift(mx < x + visible * step + 24 ? -1 : 1);
        return true;
    }

    public boolean closeAt(int index, int mx, int my) {
        return index >= 0 && index == hit(mx, my) && inside(mx, my, left(index) + step - 26, y + 6, 22, 22);
    }

    private float left(int i) {
        return x + (i - first) * step;
    }

    public void draw(WebStyle style, JelloWebManager manager, int mx, int my, float dt, float scale) {
        if (visible == 0) {
            indicator = Float.NaN;
            return;
        }
        List<WebTab> tabs = manager.getTabs();
        int active = manager.getActiveTabIndex();
        int hover = hit(mx, my);
        indicator = Float.isNaN(indicator) ? active - first : approach(indicator, active - first, dt);
        for (int i = first; i < first + visible && i < tabs.size(); i++) {
            WebTab tab = tabs.get(i);
            float tx = snap(left(i));
            if (i == hover || i == active) style.hover(tx + 2, y + 1, step - 4, HEIGHT - 3, i == hover ? 1 : 0.55F);
            Texture icon = tab.isHomeView() ? null : manager.getBookmarkManager().pollLocalIcon(BookmarkManager.extractHost(tab.getEffectiveUrl()));
            if (icon != null) siteIcon(icon, "", 0, tx + 10, y + 9, 16, scale);
            else JelloWebIcons.drawGlobe(tx + 9, y + 8, 18, i == active ? style.action : style.secondary);
            text(fit(tab.getDisplayTitle(), 14, step - 62), tx + 32, y + 10, 14, i == active ? style.ink : style.secondary, scale);
            if (i == active || i == hover) {
                boolean close = closeAt(i, mx, my);
                JelloWebIcons.drawSmallClose(tx + step - 23, y + 9, 16, close ? style.danger : style.secondary);
            }
        }
        if (active >= first && active < first + visible) {
            RenderUtil.drawRect2(snap(x + Math.max(0, Math.min(visible - 1, indicator)) * step), y + HEIGHT - 2, step, 2, SELECTED);
        }
        if (visible < count) {
            float ax = x + visible * step;
            JelloWebIcons.drawBack(ax + 3, y + 8, 18, first > 0 ? style.ink : style.line);
            JelloWebIcons.drawForward(ax + 27, y + 8, 18, first + visible < count ? style.ink : style.line);
        }
    }
}
