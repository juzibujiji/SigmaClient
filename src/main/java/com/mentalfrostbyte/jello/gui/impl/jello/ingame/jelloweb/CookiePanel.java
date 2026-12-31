package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.JelloWebManager.CookieSiteEntry;
import com.mentalfrostbyte.jello.util.client.render.ResourceRegistry;
import com.mentalfrostbyte.jello.util.client.render.Resources;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.system.math.smoothing.EasingFunctions;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebStyle.*;

public final class CookiePanel {
    private static final int WIDTH = 500, ROW = 50;
    private final SimpleWebTextInput search = new SimpleWebTextInput("Search websites");
    private final Set<String> selected = new LinkedHashSet<>();
    private final JelloWebManager manager;
    private List<CookieSiteEntry> sites = List.of(), rows = List.of();
    private boolean open, busy, confirming;
    private int request;
    private float x, y, height, scroll, targetScroll, progress;

    public CookiePanel(JelloWebManager manager) {
        this.manager = manager;
    }

    public boolean isOpen() {
        return open;
    }

    public void open() {
        open = true;
        confirming = false;
        progress = 0;
        search.setText("");
        selected.clear();
        sites = rows = List.of();
        refresh();
    }

    public void close() {
        request++;
        open = false;
        search.setFocused(false, false);
        selected.clear();
        sites = rows = List.of();
    }

    private void refresh() {
        busy = true;
        int id = ++request;
        manager.scanCookieSitesAsync(result -> Minecraft.getInstance().execute(() -> {
            if (!open || id != request) return;
            sites = result == null ? List.of() : List.copyOf(result);
            selected.clear();
            busy = false;
            filter();
        }));
    }

    private void filter() {
        String q = search.getText().strip().toLowerCase(Locale.ROOT);
        rows = sites.stream().filter(site -> confirming ? selected.contains(site.siteDomain)
                : site.siteDomain.toLowerCase(Locale.ROOT).contains(q) || site.sampleNames.toLowerCase(Locale.ROOT).contains(q)).toList();
        scroll = targetScroll = 0;
    }

    private void confirm(boolean value) {
        confirming = value;
        search.setFocused(false, false);
        filter();
    }

    private void remove() {
        if (!confirming || busy || selected.isEmpty()) return;
        busy = true;
        int id = ++request;
        manager.deleteCookiesForSites(new LinkedHashSet<>(selected), () -> Minecraft.getInstance().execute(() -> {
            if (!open || id != request) return;
            selected.clear();
            confirming = false;
            refresh();
        }));
    }

    public void key(int key, long window) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (confirming && !busy) confirm(false);
            else close();
        } else if (!confirming) {
            String previous = search.getText();
            search.handleKeyPressed(key, window);
            if (!previous.equals(search.getText())) filter();
        }
    }

    public void typed(char chr, long window) {
        if (!confirming && search.isFocused()) {
            search.handleCharTyped(chr, window);
            filter();
        }
    }

    public void drag(int mx) {
        search.handleMouseDrag(x + 22, 4, 15, mx);
    }

    public void release() {
        search.handleMouseRelease();
    }

    public void layout(float left, float top, float w, float h, float dt) {
        if (!open) return;
        height = Math.min(454, h - 28);
        progress = Math.min(1, progress + dt / 0.2F);
        x = snap(left + (w - WIDTH) / 2);
        y = snap(top + (h - height) / 2 + 16 * (1 - EasingFunctions.easeOutBack(progress, 0, 1, 1)));
        targetScroll = Math.min(targetScroll, limit());
        scroll = Math.min(limit(), approach(scroll, targetScroll, dt));
    }

    private float listH() { return height - 154; }
    private float limit() { return Math.max(0, rows.size() * ROW - listH()); }

    public boolean overText(int mx, int my) {
        return !confirming && inside(mx, my, x + 22, y + 52, WIDTH - 44, 32);
    }

    public void scroll(float delta) {
        targetScroll = Math.max(0, Math.min(limit(), targetScroll - delta * ROW));
    }

    private int hit(int mx, int my) {
        if (!inside(mx, my, x + 12, y + 94, WIDTH - 24, listH())) return -1;
        int i = (int) ((my - y - 94 + scroll) / ROW);
        return i < rows.size() ? i : -1;
    }

    public void click(int mx, int my) {
        if (!inside(mx, my, x, y, WIDTH, height)) {
            close();
            return;
        }
        if (overText(mx, my)) {
            search.handleMouseClick(x + 22, y + 52, WIDTH - 44, 32, mx, my, 4, 15);
            return;
        }
        search.setFocused(false, false);
        if (inside(mx, my, x + WIDTH - 200, y + height - 48, 82, 36)) {
            if (confirming && !busy) confirm(false);
            else close();
            return;
        }
        if (busy) return;
        if (!selected.isEmpty() && inside(mx, my, x + WIDTH - 110, y + height - 48, 96, 36)) {
            if (confirming) remove();
            else confirm(true);
            return;
        }
        if (confirming) return;
        int index = hit(mx, my);
        if (inside(mx, my, x + WIDTH - 224, y + 13, 78, 32)) {
            for (CookieSiteEntry entry : rows) selected.add(entry.siteDomain);
        } else if (inside(mx, my, x + WIDTH - 146, y + 13, 52, 32)) selected.clear();
        else if (inside(mx, my, x + WIDTH - 90, y + 13, 74, 32)) refresh();
        else if (index >= 0) {
            String key = rows.get(index).siteDomain;
            if (!selected.remove(key)) selected.add(key);
        }
    }

    public void draw(WebStyle style, int mx, int my, float scale) {
        RenderUtil.drawRoundedRect(x + 5, y + 5, WIDTH - 10, height - 10, 30, progress * 0.83F);
        WebTextureShader.drawRoundedRect(x, y, WIDTH, height, 10, style.paper);
        RenderUtil.drawString(ResourceRegistry.JelloLightFont25, x + 24, y + 15, confirming ? "Clear Site Data?" : "Website Cookies", style.ink);
        if (confirming) {
            text("Includes subdomains. Clearing data may sign you out.", x + 24, y + 61, 14, style.secondary, scale);
        } else {
            text("Select All", x + WIDTH - 218, y + 22, 14, style.action, scale);
            text("None", x + WIDTH - 141, y + 22, 14, style.action, scale);
            text("Refresh", x + WIDTH - 83, y + 22, 14, style.action, scale);
            search.drawContent(x + 22, y + 52, WIDTH - 44, 32, 4, 4, 15, style.ink, style.secondary, scale);
        }
        RenderUtil.drawRect2(x + 22, y + 85, WIDTH - 44, 1, search.isFocused() ? SELECTED : style.line);
        if (busy || rows.isEmpty()) {
            String state = busy ? "Loading…" : sites.isEmpty() ? "No website cookies" : "No matching websites";
            text(state, x + (WIDTH - width(state, 15)) / 2, y + height / 2, 15, style.secondary, scale);
        } else drawRows(style, hit(mx, my), scale);
        float footer = y + height - 38;
        RenderUtil.drawRect2(x + 22, footer - 19, WIDTH - 44, 1, style.line);
        String count = selected.isEmpty() ? rows.size() + " websites" : selected.size() + " selected";
        text(count, x + 24, footer + 2, 14, style.secondary, scale);
        text(confirming ? "Cancel" : "Close", x + WIDTH - 189, footer, 16, style.secondary, scale);
        text(confirming ? "Clear" : "Review…", x + WIDTH - 94, footer, 16, busy || selected.isEmpty() ? style.secondary : confirming ? style.danger : style.action, scale);
    }

    private void drawRows(WebStyle style, int hover, float scale) {
        RenderUtil.startScissor(x + 12, y + 94, WIDTH - 24, listH());
        try {
            for (int i = (int) (scroll / ROW); i < rows.size() && i * ROW < scroll + listH(); i++) {
                CookieSiteEntry item = rows.get(i);
                float top = snap(y + 94 + i * ROW - scroll);
                if (hover == i && !confirming) style.hover(x + 12, top, WIDTH - 24, ROW, 0.7F);
                String domain = item.siteDomain;
                siteIcon(manager.getBookmarkManager().pollLocalIcon(domain), domain, BookmarkManager.computeDomainColor("https://" + domain, domain),
                        x + 24, top + 11, 28, scale);
                text(fit(domain, 16, WIDTH - 136), x + 66, top + 7, 16, style.ink, scale);
                text(item.cookieCount + (item.cookieCount == 1 ? " cookie" : " cookies"), x + 66, top + 28, 13, style.secondary, scale);
                boolean checked = selected.contains(domain);
                WebTextureShader.drawRoundedRect(x + WIDTH - 48, top + 13, 24, 24, 9, checked ? SELECTED : style.line);
                if (checked) RenderUtil.drawImage(x + WIDTH - 48, top + 13, 24, 24, Resources.checkPNG, 0xFFFEFEFE, false);
            }
            if (limit() > 0) {
                float thumb = Math.max(20, listH() * listH() / (rows.size() * ROW));
                RenderUtil.drawRect2(x + WIDTH - 16, y + 94 + (listH() - thumb) * scroll / limit(), 3, thumb, style.line);
            }
        } finally {
            RenderUtil.restoreScissor();
        }
    }
}
