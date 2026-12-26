package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

/**
 * GLSL #version 120 SDF rounded-corner & per-corner shader for Jello Web.
 * <p>
 * Provides:
 * 1. Anti-aliased per-corner rounded rectangles (e.g. 16px outer window shell, sidebar L-corners, capsule inputs, modal cards).
 * 2. Anti-aliased bottom-right-only rounded browser texture clipping so the live Chromium viewport sits flush against
 *    the 56px left sidebar and 46px top bar while clipping cleanly at the 16px bottom-right window corner, even when
 *    OptiFine shaders are active (no stencil buffer dependency).
 */
public final class WebTextureShader {

    private static final String VERTEX_SRC =
            "#version 120\n" +
            "void main() {\n" +
            "    gl_TexCoord[0] = gl_MultiTexCoord0;\n" +
            "    gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;\n" +
            "}\n";

    /**
     * Per-corner rounded box SDF:
     * radii = vec4(topLeft, topRight, bottomRight, bottomLeft)
     */
    private static final String ROUND_RECT_4_FRAG =
            "#version 120\n" +
            "uniform vec2 rectSize;\n" +
            "uniform vec4 radii;\n" +
            "uniform vec4 fillColor;\n" +
            "uniform vec4 borderColor;\n" +
            "uniform float borderWidth;\n" +
            "float sdRoundBox4(vec2 p, vec2 b, vec4 r) {\n" +
            "    vec2 sel = (p.x > 0.0) ? vec2(r.y, r.z) : vec2(r.x, r.w);\n" +
            "    float cr = (p.y > 0.0) ? sel.y : sel.x;\n" +
            "    vec2 q = abs(p) - b + cr;\n" +
            "    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - cr;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 pos = gl_TexCoord[0].st * rectSize - rectSize * 0.5;\n" +
            "    float dist = sdRoundBox4(pos, rectSize * 0.5, radii);\n" +
            "    float outerAlpha = 1.0 - smoothstep(-0.65, 0.65, dist);\n" +
            "    if (borderWidth > 0.01) {\n" +
            "        float innerMask = 1.0 - smoothstep(-borderWidth - 0.65, -borderWidth + 0.65, dist);\n" +
            "        vec4 mixed = mix(borderColor, fillColor, innerMask);\n" +
            "        gl_FragColor = vec4(mixed.rgb, mixed.a * outerAlpha);\n" +
            "    } else {\n" +
            "        gl_FragColor = vec4(fillColor.rgb, fillColor.a * outerAlpha);\n" +
            "    }\n" +
            "}\n";

    /**
     * Samples a 2D texture inside a parent box with per-corner radii (tl, tr, br, bl).
     * Forces opaque alpha on browser frame RGB when forceOpaque == 1.0 so webpages with <canvas> alpha < 1
     * never punch holes into the Minecraft world behind the browser card.
     */
    private static final String ROUND_TEX_4_FRAG =
            "#version 120\n" +
            "uniform sampler2D textureIn;\n" +
            "uniform vec2 subOffset;\n" +
            "uniform vec2 subSize;\n" +
            "uniform vec2 boxSize;\n" +
            "uniform vec4 radii;\n" +
            "uniform vec4 uvRect;\n" +
            "uniform vec4 tint;\n" +
            "uniform float forceOpaque;\n" +
            "float sdRoundBox4(vec2 p, vec2 b, vec4 r) {\n" +
            "    vec2 sel = (p.x > 0.0) ? vec2(r.y, r.z) : vec2(r.x, r.w);\n" +
            "    float cr = (p.y > 0.0) ? sel.y : sel.x;\n" +
            "    vec2 q = abs(p) - b + cr;\n" +
            "    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - cr;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 localUv = gl_TexCoord[0].st;\n" +
            "    vec2 posInBox = subOffset + localUv * subSize - boxSize * 0.5;\n" +
            "    float dist = sdRoundBox4(posInBox, boxSize * 0.5, radii);\n" +
            "    float maskAlpha = 1.0 - smoothstep(-0.65, 0.65, dist);\n" +
            "    vec2 sampleUv = mix(uvRect.xy, uvRect.zw, localUv);\n" +
            "    vec4 texCol = texture2D(textureIn, sampleUv);\n" +
            "    float baseAlpha = mix(texCol.a, 1.0, forceOpaque);\n" +
            "    gl_FragColor = vec4(texCol.rgb * tint.rgb, baseAlpha * tint.a * maskAlpha);\n" +
            "}\n";

    private static int roundRect4Program = -1;
    private static int roundTex4Program = -1;
    private static boolean initialized = false;
    private static boolean available = false;

    private WebTextureShader() {
    }

    private static void ensureInit() {
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            roundRect4Program = linkProgram(VERTEX_SRC, ROUND_RECT_4_FRAG);
            roundTex4Program = linkProgram(VERTEX_SRC, ROUND_TEX_4_FRAG);
            available = roundRect4Program > 0 && roundTex4Program > 0;
        } catch (Throwable t) {
            available = false;
        }
    }

    private static int linkProgram(String vertSrc, String fragSrc) {
        int vert = compileShader(vertSrc, GL20.GL_VERTEX_SHADER);
        int frag = compileShader(fragSrc, GL20.GL_FRAGMENT_SHADER);
        if (vert <= 0 || frag <= 0) {
            return -1;
        }
        int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vert);
        GL20.glAttachShader(program, frag);
        GL20.glLinkProgram(program);
        GL20.glDeleteShader(vert);
        GL20.glDeleteShader(frag);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
            GL20.glDeleteProgram(program);
            return -1;
        }
        return program;
    }

    private static int compileShader(String src, int type) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, src);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
            GL20.glDeleteShader(shader);
            return -1;
        }
        return shader;
    }

    public static void drawRoundedRect(float x, float y, float width, float height, float radius, int fillArgb) {
        drawRoundedRect4(x, y, width, height, radius, radius, radius, radius, fillArgb, 0, 0.0F);
    }

    public static void drawRoundedRectBorder(float x, float y, float width, float height, float radius,
                                             int fillArgb, int borderArgb, float borderWidth) {
        drawRoundedRect4(x, y, width, height, radius, radius, radius, radius, fillArgb, borderArgb, borderWidth);
    }

    public static void drawRoundedRect4(float x, float y, float width, float height,
                                        float rTopLeft, float rTopRight, float rBottomRight, float rBottomLeft,
                                        int fillArgb) {
        drawRoundedRect4(x, y, width, height, rTopLeft, rTopRight, rBottomRight, rBottomLeft, fillArgb, 0, 0.0F);
    }

    public static void drawRoundedRect4(float x, float y, float width, float height,
                                        float rTopLeft, float rTopRight, float rBottomRight, float rBottomLeft,
                                        int fillArgb, int borderArgb, float borderWidth) {
        if (width <= 0.0F || height <= 0.0F) {
            return;
        }
        ensureInit();
        float maxR = Math.min(width, height) * 0.5F;
        float tl = Math.max(0.0F, Math.min(rTopLeft, maxR));
        float tr = Math.max(0.0F, Math.min(rTopRight, maxR));
        float br = Math.max(0.0F, Math.min(rBottomRight, maxR));
        float bl = Math.max(0.0F, Math.min(rBottomLeft, maxR));

        if (!available) {
            com.mentalfrostbyte.jello.util.game.render.RenderUtil.drawRoundedButton(x, y, width, height, Math.max(tl, br), fillArgb);
            return;
        }

        RenderSystem.enableBlend();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.disableTexture();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );

        GL20.glUseProgram(roundRect4Program);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundRect4Program, "rectSize"), width, height);
        GL20.glUniform4f(GL20.glGetUniformLocation(roundRect4Program, "radii"), tl, tr, br, bl);
        setColorUniform(roundRect4Program, "fillColor", fillArgb);
        setColorUniform(roundRect4Program, "borderColor", borderArgb);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundRect4Program, "borderWidth"), borderWidth);

        drawQuad(x, y, width, height);
        GL20.glUseProgram(0);

        restoreState();
    }

    /**
     * Draws the live browser GL texture over [vpX, vpY, vpW, vpH] with a 16px anti-aliased bottom-right rounded clip,
     * keeping top-left, top-right, and bottom-left flush square against the sidebar and top bar.
     */
    public static void drawBrowserViewportTexture(int glTexId,
                                                  float vpX, float vpY, float vpW, float vpH,
                                                  float bottomRightRadius,
                                                  float alpha) {
        drawClippedTexture4(
                glTexId,
                vpX, vpY, vpW, vpH,
                0.0F, 0.0F, bottomRightRadius, 0.0F,
                vpX, vpY, vpW, vpH,
                0.0F, 0.0F, 1.0F, 1.0F,
                1.0F, 1.0F, 1.0F, alpha,
                true
        );
    }

    /**
     * Draws a child texture (e.g., an HTML {@code <select>} popup or favicon) clipped inside a parent rounded box.
     */
    public static void drawClippedTexture4(int glTexId,
                                           float boxX, float boxY, float boxW, float boxH,
                                           float rTopLeft, float rTopRight, float rBottomRight, float rBottomLeft,
                                           float drawX, float drawY, float drawW, float drawH,
                                           float u0, float v0, float u1, float v1,
                                           float r, float g, float b, float a,
                                           boolean forceOpaque) {
        if (glTexId <= 0 || drawW <= 0.0F || drawH <= 0.0F || boxW <= 0.0F || boxH <= 0.0F) {
            return;
        }
        ensureInit();
        float maxR = Math.min(boxW, boxH) * 0.5F;
        float tl = Math.max(0.0F, Math.min(rTopLeft, maxR));
        float tr = Math.max(0.0F, Math.min(rTopRight, maxR));
        float br = Math.max(0.0F, Math.min(rBottomRight, maxR));
        float bl = Math.max(0.0F, Math.min(rBottomLeft, maxR));

        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        RenderSystem.enableBlend();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.enableTexture();
        GlStateManager.bindTexture(glTexId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glTexId);
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );

        if (available) {
            GL20.glUseProgram(roundTex4Program);
            GL20.glUniform1i(GL20.glGetUniformLocation(roundTex4Program, "textureIn"), 0);
            GL20.glUniform2f(GL20.glGetUniformLocation(roundTex4Program, "subOffset"), drawX - boxX, drawY - boxY);
            GL20.glUniform2f(GL20.glGetUniformLocation(roundTex4Program, "subSize"), drawW, drawH);
            GL20.glUniform2f(GL20.glGetUniformLocation(roundTex4Program, "boxSize"), boxW, boxH);
            GL20.glUniform4f(GL20.glGetUniformLocation(roundTex4Program, "radii"), tl, tr, br, bl);
            GL20.glUniform4f(GL20.glGetUniformLocation(roundTex4Program, "uvRect"), u0, v0, u1, v1);
            GL20.glUniform4f(GL20.glGetUniformLocation(roundTex4Program, "tint"), r, g, b, a);
            GL20.glUniform1f(GL20.glGetUniformLocation(roundTex4Program, "forceOpaque"), forceOpaque ? 1.0F : 0.0F);
            drawQuad(drawX, drawY, drawW, drawH);
            GL20.glUseProgram(0);
        } else {
            RenderSystem.color4f(r, g, b, a);
            GL11.glColor4f(r, g, b, a);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glTexCoord2f(u0, v0);
            GL11.glVertex2f(drawX, drawY);
            GL11.glTexCoord2f(u0, v1);
            GL11.glVertex2f(drawX, drawY + drawH);
            GL11.glTexCoord2f(u1, v1);
            GL11.glVertex2f(drawX + drawW, drawY + drawH);
            GL11.glTexCoord2f(u1, v0);
            GL11.glVertex2f(drawX + drawW, drawY);
            GL11.glEnd();
        }

        GlStateManager.bindTexture(0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        RenderSystem.activeTexture(prevActiveTex);
        GL13.glActiveTexture(prevActiveTex);
        restoreState();
    }

    private static void setColorUniform(int program, String name, int argb) {
        float a = (float) (argb >> 24 & 0xFF) / 255.0F;
        float r = (float) (argb >> 16 & 0xFF) / 255.0F;
        float g = (float) (argb >> 8 & 0xFF) / 255.0F;
        float b = (float) (argb & 0xFF) / 255.0F;
        GL20.glUniform4f(GL20.glGetUniformLocation(program, name), r, g, b, a);
    }

    private static void drawQuad(float x, float y, float width, float height) {
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(0.0F, 0.0F);
        GL11.glVertex2f(x, y);
        GL11.glTexCoord2f(0.0F, 1.0F);
        GL11.glVertex2f(x, y + height);
        GL11.glTexCoord2f(1.0F, 1.0F);
        GL11.glVertex2f(x + width, y + height);
        GL11.glTexCoord2f(1.0F, 0.0F);
        GL11.glVertex2f(x + width, y);
        GL11.glEnd();
    }

    private static void restoreState() {
        RenderSystem.enableTexture();
        RenderSystem.enableCull();
        RenderSystem.enableAlphaTest();
        RenderSystem.disableBlend();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
    }
}
