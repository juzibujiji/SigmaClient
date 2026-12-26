package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.jello.managers.GuiManager;
import com.mentalfrostbyte.jello.util.game.render.SafeTextureUploader;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Color;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Path;
import io.github.humbleui.types.Rect;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.newdawn.slick.opengl.Texture;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Procedural Skija 8x-supersampled vector icons & filleted slanted trapezoid tab shapes for Jello Web.
 * <p>
 * Icons are rasterized onto an {@link ColorAlphaType#OPAQUE} black canvas and converted via un-premultiplied
 * RGB luminance coverage {@code (r + g + b + 1) / 3} with a 4px transparent guard border and physical-pixel
 * coordinate snapping, eliminating premultiplied alpha quantization and POT edge bleeding.
 */
public final class JelloWebIcons {
    private static final int SS = 8;
    private static final int GUARD = 4;

    private static Texture globeTex;
    private static Texture plusTex;
    private static Texture closeSmallTex;
    private static Texture badgeCrossTex;
    private static Texture backTex;
    private static Texture forwardTex;
    private static Texture reloadTex;
    private static Texture stopTex;
    private static Texture minimizeTex;
    private static Texture maximizeTex;
    private static Texture restoreTex;
    private static Texture windowCloseTex;

    private static final Map<Long, Texture> slantedTabCache = new HashMap<>();
    private static final Map<Long, Texture> slantedTabBorderCache = new HashMap<>();

    private JelloWebIcons() {
    }

    public static void drawGlobe(float x, float y, float size, int argb) {
        if (globeTex == null) {
            globeTex = bakeVectorIcon("jelloweb_globe_classic", 24, canvas -> {
                try (Paint p = strokePaint(1.65F * SS)) {
                    float c = 12.0F * SS;
                    float r = 8.8F * SS;
                    canvas.drawCircle(c, c, r, p);
                    // Clean classic equator + upper/lower parallels + central meridian oval
                    canvas.drawLine(c - r, c, c + r, c, p);
                    float dy = 4.4F * SS;
                    float dx = (float) Math.sqrt(r * r - dy * dy);
                    canvas.drawLine(c - dx + 0.35F * SS, c - dy, c + dx - 0.35F * SS, c - dy, p);
                    canvas.drawLine(c - dx + 0.35F * SS, c + dy, c + dx - 0.35F * SS, c + dy, p);
                    canvas.drawOval(Rect.makeLTRB(c - 4.35F * SS, c - r, c + 4.35F * SS, c + r), p);
                }
            });
        }
        drawTintedTexture(globeTex, x, y, size, size, argb);
    }

    public static void drawPlus(float x, float y, float size, int argb) {
        if (plusTex == null) {
            plusTex = bakeVectorIcon("jelloweb_plus_v2", 20, canvas -> {
                try (Paint p = strokePaint(1.85F * SS)) {
                    float c = 10.0F * SS;
                    float arm = 5.1F * SS;
                    canvas.drawLine(c - arm, c, c + arm, c, p);
                    canvas.drawLine(c, c - arm, c, c + arm, p);
                }
            });
        }
        drawTintedTexture(plusTex, x, y, size, size, argb);
    }

    public static void drawSmallClose(float x, float y, float size, int argb) {
        if (closeSmallTex == null) {
            closeSmallTex = bakeVectorIcon("jelloweb_close_sm_v2", 16, canvas -> {
                try (Paint p = strokePaint(1.65F * SS)) {
                    float c = 8.0F * SS;
                    float arm = 3.3F * SS;
                    canvas.drawLine(c - arm, c - arm, c + arm, c + arm, p);
                    canvas.drawLine(c + arm, c - arm, c - arm, c + arm, p);
                }
            });
        }
        drawTintedTexture(closeSmallTex, x, y, size, size, argb);
    }

    /**
     * Ultra-crisp centered micro '×' icon specifically proportioned for the 14×14px bookmark delete badge.
     */
    public static void drawBadgeCross(float x, float y, float size, int argb) {
        if (badgeCrossTex == null) {
            badgeCrossTex = bakeVectorIcon("jelloweb_badge_cross_v2", 14, canvas -> {
                try (Paint p = strokePaint(1.65F * SS)) {
                    float c = 7.0F * SS;
                    float arm = 2.65F * SS;
                    canvas.drawLine(c - arm, c - arm, c + arm, c + arm, p);
                    canvas.drawLine(c + arm, c - arm, c - arm, c + arm, p);
                }
            });
        }
        drawTintedTexture(badgeCrossTex, x, y, size, size, argb);
    }

    public static void drawBack(float x, float y, float size, int argb) {
        if (backTex == null) {
            backTex = bakeVectorIcon("jelloweb_back_v2", 18, canvas -> {
                try (Paint p = strokePaint(1.7F * SS); Path path = new Path()) {
                    path.moveTo(11.2F * SS, 4.5F * SS);
                    path.lineTo(6.5F * SS, 9.0F * SS);
                    path.lineTo(11.2F * SS, 13.5F * SS);
                    canvas.drawPath(path, p);
                }
            });
        }
        drawTintedTexture(backTex, x, y, size, size, argb);
    }

    public static void drawForward(float x, float y, float size, int argb) {
        if (forwardTex == null) {
            forwardTex = bakeVectorIcon("jelloweb_fwd_v2", 18, canvas -> {
                try (Paint p = strokePaint(1.7F * SS); Path path = new Path()) {
                    path.moveTo(6.8F * SS, 4.5F * SS);
                    path.lineTo(11.5F * SS, 9.0F * SS);
                    path.lineTo(6.8F * SS, 13.5F * SS);
                    canvas.drawPath(path, p);
                }
            });
        }
        drawTintedTexture(forwardTex, x, y, size, size, argb);
    }

    public static void drawReload(float x, float y, float size, int argb) {
        if (reloadTex == null) {
            reloadTex = bakeVectorIcon("jelloweb_reload_v2", 18, canvas -> {
                try (Paint p = strokePaint(1.6F * SS); Path arc = new Path(); Path arrow = new Path()) {
                    float pad = 4.0F * SS;
                    arc.addArc(Rect.makeLTRB(pad, pad, 18.0F * SS - pad, 18.0F * SS - pad), 35.0F, 285.0F);
                    canvas.drawPath(arc, p);

                    arrow.moveTo(11.2F * SS, 3.6F * SS);
                    arrow.lineTo(14.1F * SS, 6.2F * SS);
                    arrow.lineTo(10.8F * SS, 6.9F * SS);
                    canvas.drawPath(arrow, p);
                }
            });
        }
        drawTintedTexture(reloadTex, x, y, size, size, argb);
    }

    public static void drawStop(float x, float y, float size, int argb) {
        if (stopTex == null) {
            stopTex = bakeVectorIcon("jelloweb_stop_v2", 18, canvas -> {
                try (Paint p = strokePaint(1.65F * SS)) {
                    float c = 9.0F * SS;
                    float arm = 3.8F * SS;
                    canvas.drawLine(c - arm, c - arm, c + arm, c + arm, p);
                    canvas.drawLine(c + arm, c - arm, c - arm, c + arm, p);
                }
            });
        }
        drawTintedTexture(stopTex, x, y, size, size, argb);
    }

    public static void drawMinimize(float x, float y, float size, int argb) {
        if (minimizeTex == null) {
            minimizeTex = bakeVectorIcon("jelloweb_min_v2", 18, canvas -> {
                try (Paint p = strokePaint(1.6F * SS)) {
                    canvas.drawLine(4.5F * SS, 9.0F * SS, 13.5F * SS, 9.0F * SS, p);
                }
            });
        }
        drawTintedTexture(minimizeTex, x, y, size, size, argb);
    }

    public static void drawMaximize(float x, float y, float size, boolean maximized, int argb) {
        if (!maximized) {
            if (maximizeTex == null) {
                maximizeTex = bakeVectorIcon("jelloweb_max_v2", 18, canvas -> {
                    try (Paint p = strokePaint(1.5F * SS)) {
                        canvas.drawRect(Rect.makeXYWH(4.6F * SS, 4.6F * SS, 8.8F * SS, 8.8F * SS), p);
                    }
                });
            }
            drawTintedTexture(maximizeTex, x, y, size, size, argb);
        } else {
            if (restoreTex == null) {
                restoreTex = bakeVectorIcon("jelloweb_restore_v2", 18, canvas -> {
                    try (Paint p = strokePaint(1.42F * SS); Path backBox = new Path()) {
                        canvas.drawRect(Rect.makeXYWH(4.3F * SS, 6.3F * SS, 7.2F * SS, 7.2F * SS), p);
                        backBox.moveTo(6.5F * SS, 6.3F * SS);
                        backBox.lineTo(6.5F * SS, 4.4F * SS);
                        backBox.lineTo(13.6F * SS, 4.4F * SS);
                        backBox.lineTo(13.6F * SS, 11.4F * SS);
                        backBox.lineTo(11.5F * SS, 11.4F * SS);
                        canvas.drawPath(backBox, p);
                    }
                });
            }
            drawTintedTexture(restoreTex, x, y, size, size, argb);
        }
    }

    public static void drawWindowClose(float x, float y, float size, int argb) {
        if (windowCloseTex == null) {
            windowCloseTex = bakeVectorIcon("jelloweb_win_close_v2", 18, canvas -> {
                try (Paint p = strokePaint(1.6F * SS)) {
                    float c = 9.0F * SS;
                    float arm = 4.1F * SS;
                    canvas.drawLine(c - arm, c - arm, c + arm, c + arm, p);
                    canvas.drawLine(c + arm, c - arm, c - arm, c + arm, p);
                }
            });
        }
        drawTintedTexture(windowCloseTex, x, y, size, size, argb);
    }

    /**
     * Draws a crisp filleted slanted trapezoid tab matching the hand-drawn sketch:
     * straight left edge (with filleted top-left) and angled {@code \} right edge with smooth top-right fillet.
     */
    public static void drawSlantedTab(float x, float y, int width, int height, int slantPx,
                                      int fillArgb, int borderArgb, boolean active) {
        if (width <= 8 || height <= 8) {
            return;
        }
        long key = (((long) width) << 32) | (((long) height & 0xFFFFL) << 16) | ((long) slantPx & 0xFFFL) | (active ? 0x8000L : 0L);
        Texture fillTex = slantedTabCache.get(key);
        Texture borderTex = slantedTabBorderCache.get(key);

        if (fillTex == null || borderTex == null) {
            if (slantedTabCache.size() > 32) {
                clearTabCaches();
            }
            fillTex = bakeSlantedTab("jelloweb_tab_fill_v2_" + key, width, height, slantPx, false, active);
            borderTex = bakeSlantedTab("jelloweb_tab_border_v2_" + key, width, height, slantPx, true, active);
            if (fillTex != null) {
                slantedTabCache.put(key, fillTex);
            }
            if (borderTex != null) {
                slantedTabBorderCache.put(key, borderTex);
            }
        }

        if (fillTex != null) {
            drawTintedTexture(fillTex, x, y, (float) width, (float) height, fillArgb);
        }
        if (borderTex != null && (borderArgb >>> 24) > 0) {
            drawTintedTexture(borderTex, x, y, (float) width, (float) height, borderArgb);
        }
    }

    private static Texture bakeSlantedTab(String name, int logicalW, int logicalH, int slantPx, boolean strokeOnly, boolean active) {
        int ss = 4;
        int w = logicalW * ss;
        int h = logicalH * ss;
        float slant = slantPx * ss;
        float rTop = 7.0F * ss;
        float inset = 0.75F * ss;

        return bakeCustomSize(name, w, h, canvas -> {
            try (Paint p = new Paint(); Path path = new Path()) {
                p.setAntiAlias(true);
                p.setColor(0xFFFFFFFF);
                if (strokeOnly) {
                    p.setMode(PaintMode.STROKE);
                    p.setStrokeWidth(1.0F * ss);
                    p.setStrokeCap(PaintStrokeCap.ROUND);
                    p.setStrokeJoin(PaintStrokeJoin.ROUND);

                    path.moveTo(inset, h);
                    path.lineTo(inset, inset + rTop);
                    path.quadTo(inset, inset, inset + rTop, inset);
                    path.lineTo(w - slant - rTop * 0.7F, inset);
                    path.quadTo(w - slant, inset, w - slant + rTop * 0.32F, inset + rTop * 0.85F);
                    path.lineTo(w - inset, h);
                    if (!active) {
                        path.lineTo(inset, h);
                    }
                    canvas.drawPath(path, p);
                } else {
                    p.setMode(PaintMode.FILL);
                    path.moveTo(inset, h);
                    path.lineTo(inset, inset + rTop);
                    path.quadTo(inset, inset, inset + rTop, inset);
                    path.lineTo(w - slant - rTop * 0.7F, inset);
                    path.quadTo(w - slant, inset, w - slant + rTop * 0.32F, inset + rTop * 0.85F);
                    path.lineTo(w - inset, h);
                    path.closePath();
                    canvas.drawPath(path, p);
                }
            }
        });
    }

    private static Paint strokePaint(float strokeWidth) {
        Paint p = new Paint();
        p.setAntiAlias(true);
        p.setMode(PaintMode.STROKE);
        p.setColor(0xFFFFFFFF);
        p.setStrokeWidth(strokeWidth);
        p.setStrokeCap(PaintStrokeCap.ROUND);
        p.setStrokeJoin(PaintStrokeJoin.ROUND);
        return p;
    }

    private static Texture bakeVectorIcon(String name, int logicalSize, Consumer<Canvas> drawer) {
        int px = logicalSize * SS;
        return bakeCustomSize(name, px, px, drawer);
    }

    private static Texture bakeCustomSize(String name, int pxW, int pxH, Consumer<Canvas> drawer) {
        BufferedImage img = new BufferedImage(pxW + GUARD, pxH + GUARD, BufferedImage.TYPE_INT_ARGB);
        Bitmap bitmap = new Bitmap();
        try {
            ImageInfo info = new ImageInfo(pxW, pxH, ColorType.RGBA_8888, ColorAlphaType.OPAQUE);
            if (!bitmap.allocPixels(info)) {
                return null;
            }
            Canvas canvas = new Canvas(bitmap);
            try {
                canvas.clear(Color.makeARGB(255, 0, 0, 0));
                drawer.accept(canvas);
                byte[] rgba = bitmap.readPixels(info, (long) pxW * 4L, 0, 0);
                if (rgba == null) {
                    return null;
                }
                int idx = 0;
                for (int y = 0; y < pxH; y++) {
                    for (int x = 0; x < pxW; x++) {
                        int r = rgba[idx++] & 0xFF;
                        int g = rgba[idx++] & 0xFF;
                        int b = rgba[idx++] & 0xFF;
                        idx++;
                        int cov = (r + g + b + 1) / 3;
                        img.setRGB(x, y, cov == 0 ? 0 : ((cov << 24) | 0x00FFFFFF));
                    }
                }
            } finally {
                canvas.close();
            }
        } finally {
            bitmap.close();
        }
        return SafeTextureUploader.upload(name, img, false);
    }

    public static void drawTintedTexture(Texture tex, float x, float y, float w, float h, int argb) {
        if (tex == null || w <= 0.0F || h <= 0.0F) {
            return;
        }
        float physScale = Math.max(1.0F, GuiManager.scaleFactor);
        float sx = Math.round(x * physScale) / physScale;
        float sy = Math.round(y * physScale) / physScale;

        float a = (float) (argb >> 24 & 0xFF) / 255.0F;
        float r = (float) (argb >> 16 & 0xFF) / 255.0F;
        float g = (float) (argb >> 8 & 0xFF) / 255.0F;
        float b = (float) (argb & 0xFF) / 255.0F;

        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        RenderSystem.enableBlend();
        RenderSystem.disableAlphaTest();
        RenderSystem.enableTexture();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );
        RenderSystem.color4f(r, g, b, a);
        GL11.glColor4f(r, g, b, a);

        tex.bind();
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);

        float usableW = Math.max(1.0F, (float) (tex.getImageWidth() - GUARD));
        float usableH = Math.max(1.0F, (float) (tex.getImageHeight() - GUARD));
        float uMax = usableW / (float) tex.getTextureWidth();
        float vMax = usableH / (float) tex.getTextureHeight();

        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(0.0F, 0.0F);
        GL11.glVertex2f(sx, sy);
        GL11.glTexCoord2f(0.0F, vMax);
        GL11.glVertex2f(sx, sy + h);
        GL11.glTexCoord2f(uMax, vMax);
        GL11.glVertex2f(sx + w, sy + h);
        GL11.glTexCoord2f(uMax, 0.0F);
        GL11.glVertex2f(sx + w, sy);
        GL11.glEnd();

        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.enableAlphaTest();
        RenderSystem.disableBlend();
        RenderSystem.activeTexture(prevActiveTex);
        GL13.glActiveTexture(prevActiveTex);
    }

    private static void clearTabCaches() {
        for (Texture t : slantedTabCache.values()) {
            try {
                t.release();
            } catch (Throwable ignored) {
            }
        }
        slantedTabCache.clear();
        for (Texture t : slantedTabBorderCache.values()) {
            try {
                t.release();
            } catch (Throwable ignored) {
            }
        }
        slantedTabBorderCache.clear();
    }
}
