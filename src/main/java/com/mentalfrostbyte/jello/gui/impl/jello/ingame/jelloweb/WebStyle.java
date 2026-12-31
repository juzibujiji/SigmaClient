package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.jello.managers.GuiManager;
import com.mentalfrostbyte.jello.util.client.render.SkijaFontRenderer;
import com.mentalfrostbyte.jello.util.client.render.SkijaFontRenderer.FontWeight;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import org.newdawn.slick.opengl.Texture;

public enum WebStyle {
    LIGHT(0xFFFEFEFE, 0xFFF4F4F4, 0xFF282828, 0xFF636363, 0x23010101, 0xFF3B99FD, 0xFFDA4545),
    DARK(0xFF262626, 0xFF323232, 0xFFFEFEFE, 0xFFBBBBBB, 0x23FEFEFE, 0xFF70C3FF, 0xFFFF7979);

    public final int paper, popup, ink, secondary, line, action, danger;
    public static final int SELECTED = 0xFF29A6FF;

    WebStyle(int paper, int popup, int ink, int secondary, int line, int action, int danger) {
        this.paper = paper;
        this.popup = popup;
        this.ink = ink;
        this.secondary = secondary;
        this.line = line;
        this.action = action;
        this.danger = danger;
    }

    public static boolean inside(float mx, float my, float x, float y, float w, float h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    public static float approach(float current, float target, float dt) {
        float update = target + (current - target) * (float) Math.pow(0.79, dt * 60);
        return Math.abs(update - target) < 0.001F ? target : update;
    }

    public static float snap(float coord) {
        float scale = Math.max(1, GuiManager.scaleFactor);
        return Math.round(coord * scale) / scale;
    }

    public static void text(String value, float x, float y, float size, int color, float scale) {
        SkijaFontRenderer.drawHarmonyText(value, x, y, size, color, FontWeight.REGULAR, scale);
    }

    public static float width(String value, float size) {
        return SkijaFontRenderer.getHarmonyTextWidth(value, size, FontWeight.REGULAR);
    }

    public static String fit(String value, float size, float available) {
        if (available <= 0 || value == null || value.isEmpty()) return "";
        if (width(value, size) <= available) return value;
        float limit = available - width("…", size);
        if (limit < 0) return "";
        int low = 0, high = value.codePointCount(0, value.length());
        while (low < high) {
            int mid = (low + high + 1) / 2;
            if (width(value.substring(0, value.offsetByCodePoints(0, mid)), size) <= limit) low = mid;
            else high = mid - 1;
        }
        return value.substring(0, value.offsetByCodePoints(0, low)) + "…";
    }

    public static void siteIcon(Texture icon, String fallback, int color, float x, float y, float size, float scale) {
        x = snap(x);
        y = snap(y);
        if (icon != null) {
            int guard = BookmarkManager.getFaviconGuardPx();
            float u = (float) (icon.getImageWidth() - guard) / icon.getTextureWidth();
            float v = (float) (icon.getImageHeight() - guard) / icon.getTextureHeight();
            float r = Math.min(5, size * 0.16F);
            WebTextureShader.drawClippedTexture4(icon.getTextureID(), x, y, size, size, r, r, r, r,
                    x, y, size, size, 0, 0, u, v, 1, 1, 1, 1, false);
            return;
        }
        if (fallback == null || fallback.isBlank()) fallback = "?";
        String letter = fallback.substring(0, fallback.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.ROOT);
        float font = size * 0.58F;
        WebTextureShader.drawRoundedRect(x, y, size, size, size * 0.25F, color);
        text(letter, x + (size - width(letter, font)) / 2, y + (size - font) / 2, font, 0xFFFFFFFF, scale);
    }

    public void hover(float x, float y, float w, float h, float progress) {
        if (progress > 0.001F) WebTextureShader.drawRoundedRect(x, y, w, h, 4, RenderUtil2.applyAlpha(ink, progress * 0.08F));
    }
}
