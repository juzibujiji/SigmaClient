package com.mentalfrostbyte.jello.gui.impl.jello.ingame.clickgui.musicplayer.elements;

import com.mentalfrostbyte.jello.gui.base.animations.Animation;
import com.mentalfrostbyte.jello.gui.base.elements.Element;
import com.mentalfrostbyte.jello.gui.combined.CustomGuiScreen;
import com.mentalfrostbyte.jello.managers.MusicManager;
import com.mentalfrostbyte.jello.util.client.render.ResourceRegistry;
import com.mentalfrostbyte.jello.util.client.render.theme.ClientColors;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import com.mentalfrostbyte.jello.util.game.render.SafeTextureUploader;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Path;
import io.github.humbleui.types.RRect;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.newdawn.slick.opengl.Texture;

import java.awt.image.BufferedImage;
import java.util.EnumMap;
import java.util.function.Consumer;

/**
 * Single minimalist Jello 5-state lyrics preset button matching {@code SpectrumButton} / {@code ChangingButton}:
 * {@code OFF -> BOTTOM_LEFT -> BOTTOM_LEFT_TL -> CENTER -> CENTER_TL}.
 *
 * <p>Uses 4x-supersampled Skija baked monochrome sprites (40x40 logical -> 160x160 physical)
 * rendered flat at integer pixel coordinates with restrained Jello alpha and zero {@code GL_LINE_SMOOTH}
 * driver halo blur.
 */
public class LyricsModeButton extends Element {
    private static final int LOGICAL_SIZE = 40;
    private static final int SS = 4;
    private static final int GUARD_BORDER = 2;
    private static final EnumMap<MusicManager.LyricsDisplayMode, Texture> ICON_CACHE =
            new EnumMap<>(MusicManager.LyricsDisplayMode.class);

    private MusicManager.LyricsDisplayMode mode;
    private final Animation hoverAnim = new Animation(100, 100);
    private long lastClickMs = 0L;

    public LyricsModeButton(CustomGuiScreen parent, String name, int x, int y, int width, int height,
                            MusicManager.LyricsDisplayMode initialMode) {
        super(parent, name, x, y, width, height, false);
        this.mode = initialMode != null ? initialMode : MusicManager.LyricsDisplayMode.BOTTOM_LEFT_TL;
    }

    public void setMode(MusicManager.LyricsDisplayMode mode) {
        if (mode != null) {
            this.mode = mode;
        }
    }

    public MusicManager.LyricsDisplayMode getMode() {
        return this.mode;
    }

    public void triggerClickPulse() {
        this.lastClickMs = System.currentTimeMillis();
    }

    @Override
    public void draw(float partialTicks) {
        this.hoverAnim.changeDirection(this.method13298() ? Animation.Direction.FORWARDS : Animation.Direction.BACKWARDS);
        float hover = this.hoverAnim.calcPercent();

        int baseRgb = ClientColors.LIGHT_GREYISH_BLUE.getColor();
        float baseAlpha = this.mode == MusicManager.LyricsDisplayMode.OFF ? 0.22F : 0.48F;
        float iconAlpha = Math.min(1.0F, (baseAlpha + 0.28F * hover) * partialTicks);

        Texture icon = getOrBakeIcon(this.mode);
        if (icon != null) {
            drawCrispIcon(icon, (float) this.xA, (float) this.yA, (float) this.widthA, (float) this.heightA,
                    RenderUtil2.applyAlpha(baseRgb, iconAlpha));
        }

        // Subtle tactile mode label beneath the icon (briefly on click or gently while hovered)
        long sinceClick = System.currentTimeMillis() - this.lastClickMs;
        float clickLabelAlpha = 0.0F;
        if (sinceClick >= 0L && sinceClick < 900L) {
            if (sinceClick < 520L) {
                clickLabelAlpha = 1.0F;
            } else {
                clickLabelAlpha = 1.0F - (float) (sinceClick - 520L) / 380.0F;
            }
        }
        float labelFactor = Math.max(hover * 0.78F, clickLabelAlpha);
        if (labelFactor > 0.02F) {
            String label = this.mode.shortLabel();
            float lw = (float) ResourceRegistry.JelloLightFont12.getWidth(label);
            float lx = (float) this.xA + ((float) this.widthA - lw) * 0.5F;
            float ly = (float) (this.yA + this.heightA - 3);
            RenderUtil.drawString(
                    ResourceRegistry.JelloLightFont12,
                    lx,
                    ly,
                    label,
                    RenderUtil2.applyAlpha(baseRgb, 0.46F * labelFactor * partialTicks));
        }

        super.draw(partialTicks);
    }

    private static Texture getOrBakeIcon(MusicManager.LyricsDisplayMode mode) {
        MusicManager.LyricsDisplayMode safeMode = mode != null ? mode : MusicManager.LyricsDisplayMode.OFF;
        Texture cached = ICON_CACHE.get(safeMode);
        if (cached != null) {
            return cached;
        }
        Texture baked = switch (safeMode) {
            case OFF -> bakeIcon("jello_lyrics_off", LyricsModeButton::drawOffGlyph);
            case BOTTOM_LEFT -> bakeIcon("jello_lyrics_bl", canvas -> drawBottomLeftGlyph(canvas, false));
            case BOTTOM_LEFT_TL -> bakeIcon("jello_lyrics_bl_tl", canvas -> drawBottomLeftGlyph(canvas, true));
            case CENTER -> bakeIcon("jello_lyrics_center", canvas -> drawCenterGlyph(canvas, false));
            case CENTER_TL -> bakeIcon("jello_lyrics_center_tl", canvas -> drawCenterGlyph(canvas, true));
        };
        if (baked != null) {
            ICON_CACHE.put(safeMode, baked);
        }
        return baked;
    }

    private static void drawScreenFrame(Canvas canvas, boolean reserveTopRightBadge) {
        // 20x14 logical mini-screen centered at (20, 20): x in [10..30], y in [13..27]
        float left = 10.0F * SS;
        float top = 13.0F * SS;
        float right = 30.0F * SS;
        float bottom = 27.0F * SS;
        float r = 2.8F * SS;

        try (Paint stroke = makeStrokePaint(1.5F * SS, 255)) {
            if (!reserveTopRightBadge) {
                canvas.drawRRect(RRect.makeLTRB(left, top, right, bottom, r), stroke);
            } else {
                // Leave a clean gap in the top-right corner so the micro "TL" badge sits sharply without stroke collision
                try (Path frame = new Path()) {
                    float topGapStart = 20.6F * SS;
                    float rightGapEnd = 18.8F * SS;
                    frame.moveTo(topGapStart, top);
                    frame.lineTo(left + r, top);
                    frame.quadTo(left, top, left, top + r);
                    frame.lineTo(left, bottom - r);
                    frame.quadTo(left, bottom, left + r, bottom);
                    frame.lineTo(right - r, bottom);
                    frame.quadTo(right, bottom, right, bottom - r);
                    frame.lineTo(right, rightGapEnd);
                    canvas.drawPath(frame, stroke);
                }
            }
        }
    }

    private static void drawMicroTlBadge(Canvas canvas) {
        // Crisp geometric micro "TL" tucked cleanly in the top-right corner of the mini-screen
        // Coordinates in logical 40x40 space: x in [22.2 .. 30.4], y in [11.6 .. 16.4]
        try (Paint p = makeStrokePaint(1.25F * SS, 255); Path tl = new Path()) {
            float topY = 11.8F * SS;
            float botY = 16.2F * SS;

            // 'T': crossbar [22.2 .. 25.8], stem at 24.0
            tl.moveTo(22.2F * SS, topY);
            tl.lineTo(25.8F * SS, topY);
            tl.moveTo(24.0F * SS, topY);
            tl.lineTo(24.0F * SS, botY);

            // 'L': vertical stem at 27.3, foot to 30.3
            tl.moveTo(27.3F * SS, topY);
            tl.lineTo(27.3F * SS, botY);
            tl.lineTo(30.3F * SS, botY);

            canvas.drawPath(tl, p);
        }
    }

    private static void drawOffGlyph(Canvas canvas) {
        // Screen frame with clean diagonal mute slash + subtle cut gap so lines don't muddy together
        float left = 10.0F * SS;
        float top = 13.0F * SS;
        float right = 30.0F * SS;
        float bottom = 27.0F * SS;
        float r = 2.8F * SS;

        try (Paint stroke = makeStrokePaint(1.5F * SS, 255)) {
            canvas.drawRRect(RRect.makeLTRB(left, top, right, bottom, r), stroke);
            // Diagonal mute slash inside/across the screen
            canvas.drawLine(12.6F * SS, 24.8F * SS, 27.4F * SS, 15.2F * SS, stroke);
        }
    }

    private static void drawBottomLeftGlyph(Canvas canvas, boolean withTl) {
        drawScreenFrame(canvas, withTl);
        // Two left-aligned lyric lines anchored in the bottom-left corner of the mini-screen
        try (Paint primary = makeStrokePaint(1.55F * SS, 255);
             Paint secondary = makeStrokePaint(1.35F * SS, 185)) {
            canvas.drawLine(13.2F * SS, 21.0F * SS, 22.0F * SS, 21.0F * SS, primary);
            canvas.drawLine(13.2F * SS, 23.8F * SS, 19.2F * SS, 23.8F * SS, secondary);
        }
        if (withTl) {
            drawMicroTlBadge(canvas);
        }
    }

    private static void drawCenterGlyph(Canvas canvas, boolean withTl) {
        drawScreenFrame(canvas, withTl);
        // 3 centered horizontal lyric lines representing multi-line scrolling context lyrics:
        // short dim top context line, bold longer middle active line, short dim bottom context line
        try (Paint active = makeStrokePaint(1.6F * SS, 255);
             Paint context = makeStrokePaint(1.25F * SS, 145)) {
            float topLineHalf = withTl ? 2.5F : 3.0F;
            canvas.drawLine((20.0F - topLineHalf) * SS, 17.2F * SS, (20.0F + topLineHalf) * SS, 17.2F * SS, context);
            canvas.drawLine(14.6F * SS, 20.4F * SS, 25.4F * SS, 20.4F * SS, active);
            canvas.drawLine(16.8F * SS, 23.6F * SS, 23.2F * SS, 23.6F * SS, context);
        }
        if (withTl) {
            drawMicroTlBadge(canvas);
        }
    }

    private static Paint makeStrokePaint(float strokeWidth, int alpha) {
        Paint p = new Paint();
        p.setAntiAlias(true);
        p.setMode(PaintMode.STROKE);
        p.setColor(((alpha & 0xFF) << 24) | 0x00FFFFFF);
        p.setStrokeWidth(strokeWidth);
        p.setStrokeCap(PaintStrokeCap.ROUND);
        p.setStrokeJoin(PaintStrokeJoin.ROUND);
        return p;
    }

    private static Texture bakeIcon(String name, Consumer<Canvas> drawer) {
        int px = LOGICAL_SIZE * SS;
        BufferedImage img = new BufferedImage(px + GUARD_BORDER, px + GUARD_BORDER, BufferedImage.TYPE_INT_ARGB);
        Bitmap bitmap = new Bitmap();
        try {
            ImageInfo info = new ImageInfo(px, px, ColorType.RGBA_8888, ColorAlphaType.PREMUL);
            if (!bitmap.allocPixels(info)) {
                return null;
            }
            Canvas canvas = new Canvas(bitmap);
            try {
                canvas.clear(0);
                drawer.accept(canvas);
                byte[] rgba = bitmap.readPixels(info, (long) px * 4L, 0, 0);
                if (rgba == null) {
                    return null;
                }
                int idx = 0;
                for (int y = 0; y < px; y++) {
                    for (int x = 0; x < px; x++) {
                        idx += 3;
                        int a = rgba[idx++] & 0xFF;
                        img.setRGB(x, y, a == 0 ? 0 : ((a << 24) | 0x00FFFFFF));
                    }
                }
            } finally {
                canvas.close();
            }
        } catch (Throwable t) {
            t.printStackTrace();
            return null;
        } finally {
            bitmap.close();
        }
        return SafeTextureUploader.upload(name, img, false);
    }

    private static void drawCrispIcon(Texture tex, float x, float y, float w, float h, int argb) {
        if (tex == null || w <= 0.0F || h <= 0.0F) {
            return;
        }
        float snappedX = (float) Math.round(x);
        float snappedY = (float) Math.round(y);
        float snappedW = (float) Math.round(w);
        float snappedH = (float) Math.round(h);

        float a = (float) (argb >> 24 & 0xFF) / 255.0F;
        float r = (float) (argb >> 16 & 0xFF) / 255.0F;
        float g = (float) (argb >> 8 & 0xFF) / 255.0F;
        float b = (float) (argb & 0xFF) / 255.0F;

        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        RenderSystem.enableBlend();
        RenderSystem.enableTexture();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );
        RenderSystem.color4f(r, g, b, a);
        GL11.glColor4f(r, g, b, a);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glEnable(GL11.GL_TEXTURE_2D);

        tex.bind();
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);

        float usableW = Math.max(1.0F, (float) (tex.getImageWidth() - GUARD_BORDER));
        float usableH = Math.max(1.0F, (float) (tex.getImageHeight() - GUARD_BORDER));
        float uMax = usableW / (float) tex.getTextureWidth();
        float vMax = usableH / (float) tex.getTextureHeight();

        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(0.0F, 0.0F);
        GL11.glVertex2f(snappedX, snappedY);
        GL11.glTexCoord2f(0.0F, vMax);
        GL11.glVertex2f(snappedX, snappedY + snappedH);
        GL11.glTexCoord2f(uMax, vMax);
        GL11.glVertex2f(snappedX + snappedW, snappedY + snappedH);
        GL11.glTexCoord2f(uMax, 0.0F);
        GL11.glVertex2f(snappedX + snappedW, snappedY);
        GL11.glEnd();

        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.disableBlend();
        RenderSystem.activeTexture(prevActiveTex);
        GL13.glActiveTexture(prevActiveTex);
    }
}
