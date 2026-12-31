package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.jello.util.client.render.ResourceRegistry;
import com.mentalfrostbyte.jello.util.client.render.Resources;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import com.mentalfrostbyte.jello.util.system.math.smoothing.EasingFunctions;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import static com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebStyle.*;

public final class BookmarkEditor {
    private static final float WIDTH = 368, HEIGHT = 224;
    private final SimpleWebTextInput title = new SimpleWebTextInput("Name");
    private final SimpleWebTextInput url = new SimpleWebTextInput("Website address");
    private final BookmarkManager manager;
    private final BookmarkRail rail;
    private BookmarkManager.BookmarkEntry editing;
    private float x, y, pointerY, progress;
    private boolean open;

    public BookmarkEditor(BookmarkManager manager, BookmarkRail rail) {
        this.manager = manager;
        this.rail = rail;
    }

    public boolean isOpen() {
        return open;
    }

    public void open(int index, WebTab tab) {
        editing = index < 0 ? null : manager.getBookmarks().get(index);
        String address = editing != null ? editing.url : tab.getEffectiveUrl();
        String name = editing != null ? editing.title : tab.isHomeView() ? "" : tab.getDisplayTitle();
        title.setText(name);
        url.setText(address);
        title.setFocused(!address.isEmpty(), true);
        url.setFocused(address.isEmpty(), true);
        open = true;
        progress = 0;
    }

    public void close() {
        open = false;
        title.setFocused(false, false);
        url.setFocused(false, false);
    }

    private void save() {
        String address = url.getText().trim();
        if (address.isEmpty()) {
            title.setFocused(false, false);
            url.setFocused(true, false);
            return;
        }
        if (editing == null) {
            manager.addBookmark(title.getText(), address);
            rail.reveal(manager.getBookmarks().size() - 1);
        } else {
            manager.updateBookmark(manager.getBookmarks().indexOf(editing), title.getText(), address);
        }
        close();
    }

    public void layout(float left, float top, float bottom, float dt) {
        if (!open) return;
        int index = manager.getBookmarks().indexOf(editing);
        progress = Math.min(1, progress + dt / 0.25F);
        x = snap(left + 12 - 15 * (1 - EasingFunctions.easeOutBack(progress, 0, 1, 1)));
        pointerY = index >= 0 ? rail.center(index) : bottom - 27;
        y = snap(Math.max(top + 8, Math.min(bottom - HEIGHT - 8, pointerY - HEIGHT / 2)));
    }

    public void drag(int mx) {
        focused().handleMouseDrag(x + 22, 4, 15, mx);
    }

    public void release() {
        title.handleMouseRelease();
        url.handleMouseRelease();
    }

    private SimpleWebTextInput focused() {
        return title.isFocused() ? title : url;
    }

    public void key(int key, long window) {
        if (key == GLFW.GLFW_KEY_ESCAPE) close();
        else if (key == GLFW.GLFW_KEY_TAB) {
            boolean fromTitle = title.isFocused();
            title.setFocused(!fromTitle, true);
            url.setFocused(fromTitle, true);
        } else if (focused().handleKeyPressed(key, window)) save();
    }

    public void typed(char chr, long window) {
        focused().handleCharTyped(chr, window);
    }

    public boolean overText(int mx, int my) {
        return inside(mx, my, x + 22, y + 49, WIDTH - 44, 34) || inside(mx, my, x + 22, y + 90, WIDTH - 44, 34);
    }

    private int presetAt(float mx, float my) {
        int i = (int) ((mx - x - 20) / 40);
        return inside(mx, my, x + 20, y + 134, BookmarkManager.QUICK_PRESETS.size() * 40, 32) ? i : -1;
    }

    public void click(int mx, int my) {
        if (!inside(mx, my, x, y, WIDTH, HEIGHT)) {
            close();
            return;
        }
        if (overText(mx, my)) {
            boolean first = my < y + 85;
            (first ? url : title).setFocused(false, false);
            (first ? title : url).handleMouseClick(x + 22, y + (first ? 49 : 90), WIDTH - 44, 34, mx, my, 4, 15);
            return;
        }
        int preset = presetAt(mx, my);
        if (preset >= 0 && preset < BookmarkManager.QUICK_PRESETS.size()) {
            BookmarkManager.PresetSite site = BookmarkManager.QUICK_PRESETS.get(preset);
            title.setText(site.title);
            url.setText(site.url);
            url.setFocused(false, false);
            title.setFocused(true, true);
            title.selectAll();
        } else if (inside(mx, my, x + WIDTH - 82, y + 180, 64, 34)) save();
        else if (inside(mx, my, x + WIDTH - 162, y + 180, 76, 34)) close();
        else if (editing != null && inside(mx, my, x + 16, y + 180, 86, 34)) {
            int index = manager.getBookmarks().indexOf(editing);
            if (index >= 0) rail.remove(index);
            close();
        }
    }

    public void draw(WebStyle style, int mx, int my, float scale) {
        RenderUtil.drawRoundedRect(x + 5, y + 5, WIDTH - 10, HEIGHT - 10, 35, progress);
        float arrow = Math.max(y + 24, Math.min(y + HEIGHT - 24, pointerY));
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(x + 3, arrow, 0);
            GL11.glRotatef(180, 0, 0, 1);
            RenderUtil.drawImage(0, -23, 18, 47, Resources.selectPNG, style.popup);
        } finally {
            GL11.glPopMatrix();
        }
        WebTextureShader.drawRoundedRect(x, y, WIDTH, HEIGHT, 10, style.popup);
        RenderUtil.drawString(ResourceRegistry.JelloLightFont25, x + 24, y + 14, editing == null ? "Add Bookmark" : "Edit Bookmark", style.ink);
        field(style, title, y + 49, scale);
        field(style, url, y + 90, scale);
        int hover = presetAt(mx, my);
        for (int i = 0; i < BookmarkManager.QUICK_PRESETS.size(); i++) {
            BookmarkManager.PresetSite site = BookmarkManager.QUICK_PRESETS.get(i);
            String host = BookmarkManager.extractHost(site.url);
            float left = x + 20 + i * 40;
            if (hover == i) {
                style.hover(left + 2, y + 134, 34, 32, 1);
                text(fit(site.title, 13, WIDTH - 250), x + 226, y + 144, 13, style.secondary, scale);
            }
            siteIcon(manager.pollLocalIcon(host), site.title.startsWith("云·") ? site.title.substring(2) : site.title,
                    BookmarkManager.computeDomainColor(site.url, site.title), left + 8, y + 139, 22, scale);
        }
        RenderUtil.drawRect2(x + 22, y + 174, WIDTH - 44, 1, style.line);
        if (editing != null) text("Remove", x + 22, y + 190, 15, style.danger, scale);
        text("Cancel", x + WIDTH - 152, y + 190, 15, style.secondary, scale);
        String label = editing == null ? "Add" : "Save";
        RenderUtil.drawString(ResourceRegistry.JelloLightFont20, x + WIDTH - 75, y + 185, label,
                url.getText().isBlank() ? style.secondary : style.action);
        if (inside(mx, my, x + WIDTH - 82, y + 180, 64, 34)) {
            RenderUtil.drawRect2(x + WIDTH - 75, y + 208, ResourceRegistry.JelloLightFont20.getWidth(label), 2, style.action);
        }
    }

    private void field(WebStyle style, SimpleWebTextInput input, float top, float scale) {
        input.drawContent(x + 22, top, WIDTH - 44, 34, 4, 4, 15, style.ink, style.secondary, scale);
        RenderUtil.drawRect2(x + 22, top + 34, WIDTH - 44, input.isFocused() ? 2 : 1,
                input.isFocused() ? WebStyle.SELECTED : RenderUtil2.applyAlpha(style.ink, 0.16F));
    }
}
