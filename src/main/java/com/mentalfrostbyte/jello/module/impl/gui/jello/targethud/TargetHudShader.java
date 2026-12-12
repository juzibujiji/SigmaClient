package com.mentalfrostbyte.jello.module.impl.gui.jello.targethud;

import com.mentalfrostbyte.jello.managers.GuiManager;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

/**
 * TargetHUD 专用 SDF GLSL 着色器与独立实时高斯模糊管线。
 * <p>
 * 包含：
 * 1. SDF 抗锯齿圆角矩形 / 防色带水平渐变圆角 / 柔和渐变外发光；
 * 2. SDF 抗锯齿圆角纹理采样（玩家皮肤与生物贴图头像）；
 * 3. 独立两遍高斯模糊 FBO + 屏幕空间圆角模糊采样（不依赖 hqIngameBlur，也不会像 BlurEngine.endBlur 那样重置矩阵或漏出直角）。
 */
public final class TargetHudShader {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final String VERTEX_SRC =
            "#version 120\n" +
            "void main() {\n" +
            "    gl_TexCoord[0] = gl_MultiTexCoord0;\n" +
            "    gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;\n" +
            "}\n";

    private static final String ROUND_RECT_FRAG =
            "#version 120\n" +
            "uniform vec2 rectSize;\n" +
            "uniform float radius;\n" +
            "uniform vec4 color;\n" +
            "float roundedBoxSDF(vec2 center, vec2 size, float r) {\n" +
            "    return length(max(abs(center) - size + r, 0.0)) - r;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 pos = gl_TexCoord[0].st * rectSize;\n" +
            "    float dist = roundedBoxSDF(pos - rectSize * 0.5, rectSize * 0.5, radius);\n" +
            "    float smoothedAlpha = 1.0 - smoothstep(-0.75, 0.75, dist);\n" +
            "    gl_FragColor = vec4(color.rgb, color.a * smoothedAlpha);\n" +
            "}\n";

    private static final String ROUND_GRADIENT_FRAG =
            "#version 120\n" +
            "uniform vec2 rectSize;\n" +
            "uniform float radius;\n" +
            "uniform vec4 color1;\n" +
            "uniform vec4 color2;\n" +
            "#define NOISE (0.5 / 255.0)\n" +
            "float roundedBoxSDF(vec2 center, vec2 size, float r) {\n" +
            "    return length(max(abs(center) - size + r, 0.0)) - r;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 uv = gl_TexCoord[0].st;\n" +
            "    vec2 pos = uv * rectSize;\n" +
            "    float dist = roundedBoxSDF(pos - rectSize * 0.5, rectSize * 0.5, radius);\n" +
            "    float smoothedAlpha = 1.0 - smoothstep(-0.75, 0.75, dist);\n" +
            "    vec4 col = mix(color1, color2, uv.x);\n" +
            "    col.rgb += mix(NOISE, -NOISE, fract(sin(dot(uv, vec2(12.9898, 78.233))) * 43758.5453));\n" +
            "    gl_FragColor = vec4(col.rgb, col.a * smoothedAlpha);\n" +
            "}\n";

    private static final String ROUND_GLOW_FRAG =
            "#version 120\n" +
            "uniform vec2 rectSize;\n" +
            "uniform vec2 quadSize;\n" +
            "uniform float radius;\n" +
            "uniform float soft;\n" +
            "uniform vec4 color1;\n" +
            "uniform vec4 color2;\n" +
            "#define NOISE (0.5 / 255.0)\n" +
            "float roundedBoxSDF(vec2 center, vec2 size, float r) {\n" +
            "    return length(max(abs(center) - size + r, 0.0)) - r;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 uv = gl_TexCoord[0].st;\n" +
            "    vec2 pos = uv * quadSize - quadSize * 0.5;\n" +
            "    float dist = roundedBoxSDF(pos, rectSize * 0.5, radius);\n" +
            "    float smoothedAlpha = 1.0 - smoothstep(-soft, soft, dist);\n" +
            "    vec4 col = mix(color1, color2, clamp(uv.x, 0.0, 1.0));\n" +
            "    col.rgb += mix(NOISE, -NOISE, fract(sin(dot(uv, vec2(12.9898, 78.233))) * 43758.5453));\n" +
            "    gl_FragColor = vec4(col.rgb, col.a * smoothedAlpha);\n" +
            "}\n";

    private static final String ROUND_TEX_FRAG =
            "#version 120\n" +
            "uniform sampler2D textureIn;\n" +
            "uniform vec2 subOffset;\n" +
            "uniform vec2 subSize;\n" +
            "uniform vec2 boxSize;\n" +
            "uniform float radius;\n" +
            "uniform vec4 uvRect;\n" +
            "uniform vec4 tint;\n" +
            "float roundedBoxSDF(vec2 center, vec2 size, float r) {\n" +
            "    return length(max(abs(center) - size + r, 0.0)) - r;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 localUv = gl_TexCoord[0].st;\n" +
            "    vec2 posInBox = subOffset + localUv * subSize;\n" +
            "    float dist = roundedBoxSDF(posInBox - boxSize * 0.5, boxSize * 0.5, radius);\n" +
            "    float smoothedAlpha = 1.0 - smoothstep(-0.75, 0.75, dist);\n" +
            "    vec2 sampleUv = mix(uvRect.xy, uvRect.zw, localUv);\n" +
            "    vec4 texCol = texture2D(textureIn, sampleUv);\n" +
            "    gl_FragColor = vec4(texCol.rgb * tint.rgb, texCol.a * tint.a * smoothedAlpha);\n" +
            "}\n";

    private static final String ROUND_BLUR_FRAG =
            "#version 120\n" +
            "uniform sampler2D blurTex;\n" +
            "uniform vec2 screenSize;\n" +
            "uniform vec2 rectSize;\n" +
            "uniform float radius;\n" +
            "uniform float alpha;\n" +
            "float roundedBoxSDF(vec2 center, vec2 size, float r) {\n" +
            "    return length(max(abs(center) - size + r, 0.0)) - r;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 pos = gl_TexCoord[0].st * rectSize;\n" +
            "    float dist = roundedBoxSDF(pos - rectSize * 0.5, rectSize * 0.5, radius);\n" +
            "    float smoothedAlpha = 1.0 - smoothstep(-0.75, 0.75, dist);\n" +
            "    vec2 screenUv = gl_FragCoord.xy / screenSize;\n" +
            "    vec3 blurred = texture2D(blurTex, screenUv).rgb;\n" +
            "    gl_FragColor = vec4(blurred, alpha * smoothedAlpha);\n" +
            "}\n";

    private static final String GAUSSIAN_BLUR_FRAG =
            "#version 120\n" +
            "uniform sampler2D textureIn;\n" +
            "uniform vec2 texelSize;\n" +
            "uniform vec2 direction;\n" +
            "uniform float radius;\n" +
            "void main() {\n" +
            "    vec2 uv = gl_TexCoord[0].st;\n" +
            "    vec2 stepVec = texelSize * direction;\n" +
            "    float sigma = max(1.0, radius * 0.5);\n" +
            "    float twoSigmaSq = 2.0 * sigma * sigma;\n" +
            "    vec3 col = texture2D(textureIn, uv).rgb;\n" +
            "    float total = 1.0;\n" +
            "    int r = int(radius);\n" +
            "    for (int i = 1; i <= r; i++) {\n" +
            "        float fi = float(i);\n" +
            "        float w = exp(-(fi * fi) / twoSigmaSq);\n" +
            "        vec2 off = stepVec * fi;\n" +
            "        col += (texture2D(textureIn, uv + off).rgb + texture2D(textureIn, uv - off).rgb) * w;\n" +
            "        total += 2.0 * w;\n" +
            "    }\n" +
            "    gl_FragColor = vec4(col / total, 1.0);\n" +
            "}\n";

    private static final String ROUND_GRADIENT_VERTICAL_FRAG =
            "#version 120\n" +
            "uniform vec2 rectSize;\n" +
            "uniform float radius;\n" +
            "uniform vec4 topColor;\n" +
            "uniform vec4 bottomColor;\n" +
            "#define NOISE (0.5 / 255.0)\n" +
            "float roundedBoxSDF(vec2 center, vec2 size, float r) {\n" +
            "    return length(max(abs(center) - size + r, 0.0)) - r;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 uv = gl_TexCoord[0].st;\n" +
            "    vec2 pos = uv * rectSize;\n" +
            "    float dist = roundedBoxSDF(pos - rectSize * 0.5, rectSize * 0.5, radius);\n" +
            "    float smoothedAlpha = 1.0 - smoothstep(-0.75, 0.75, dist);\n" +
            "    vec4 col = mix(topColor, bottomColor, uv.y);\n" +
            "    col.rgb += mix(NOISE, -NOISE, fract(sin(dot(uv, vec2(12.9898, 78.233))) * 43758.5453));\n" +
            "    gl_FragColor = vec4(col.rgb, col.a * smoothedAlpha);\n" +
            "}\n";

    private static final String ROUND_AMBIENT_FRAG =
            "#version 120\n" +
            "uniform sampler2D screenTex;\n" +
            "uniform vec2 screenSize;\n" +
            "uniform vec2 rectSize;\n" +
            "uniform float radius;\n" +
            "uniform float alpha;\n" +
            "#define NOISE (0.5 / 255.0)\n" +
            "float roundedBoxSDF(vec2 center, vec2 size, float r) {\n" +
            "    return length(max(abs(center) - size + r, 0.0)) - r;\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 uv = gl_TexCoord[0].st;\n" +
            "    vec2 pos = uv * rectSize;\n" +
            "    float dist = roundedBoxSDF(pos - rectSize * 0.5, rectSize * 0.5, radius);\n" +
            "    float smoothedAlpha = 1.0 - smoothstep(-0.75, 0.75, dist);\n" +
            "    vec2 sUv = gl_FragCoord.xy / screenSize;\n" +
            "    vec2 spanX = vec2(rectSize.x * 0.35, 0.0) / screenSize;\n" +
            "    vec2 spanY = vec2(0.0, rectSize.y * 0.45) / screenSize;\n" +
            "    vec3 topCol = (texture2D(screenTex, clamp(sUv - spanX + spanY, 0.004, 0.996)).rgb\n" +
            "                 + texture2D(screenTex, clamp(sUv + spanY, 0.004, 0.996)).rgb\n" +
            "                 + texture2D(screenTex, clamp(sUv + spanX + spanY, 0.004, 0.996)).rgb) / 3.0;\n" +
            "    vec3 midCol = (texture2D(screenTex, clamp(sUv - spanX, 0.004, 0.996)).rgb\n" +
            "                 + texture2D(screenTex, clamp(sUv, 0.004, 0.996)).rgb\n" +
            "                 + texture2D(screenTex, clamp(sUv + spanX, 0.004, 0.996)).rgb) / 3.0;\n" +
            "    vec3 botCol = (texture2D(screenTex, clamp(sUv - spanX - spanY, 0.004, 0.996)).rgb\n" +
            "                 + texture2D(screenTex, clamp(sUv - spanY, 0.004, 0.996)).rgb\n" +
            "                 + texture2D(screenTex, clamp(sUv + spanX - spanY, 0.004, 0.996)).rgb) / 3.0;\n" +
            "    topCol = mix(midCol, topCol, 0.75);\n" +
            "    botCol = mix(midCol, botCol, 0.75);\n" +
            "    vec3 grad = mix(topCol, botCol, uv.y);\n" +
            "    grad += mix(NOISE, -NOISE, fract(sin(dot(uv, vec2(12.9898, 78.233))) * 43758.5453));\n" +
            "    gl_FragColor = vec4(grad, alpha * smoothedAlpha);\n" +
            "}\n";

    private static int roundRectProgram = -1;
    private static int roundGradientProgram = -1;
    private static int roundVerticalGradientProgram = -1;
    private static int roundGlowProgram = -1;
    private static int roundTexProgram = -1;
    private static int roundBlurProgram = -1;
    private static int roundAmbientProgram = -1;
    private static int gaussianProgram = -1;
    private static boolean initialized = false;
    private static boolean available = false;

    private static Framebuffer blurDownFbo;
    private static Framebuffer blurPass1Fbo;
    private static Framebuffer blurPass2Fbo;
    private static Framebuffer ambientSnapFbo;

    private TargetHudShader() {
    }

    private static void ensureInit() {
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            roundRectProgram = linkProgram(VERTEX_SRC, ROUND_RECT_FRAG);
            roundGradientProgram = linkProgram(VERTEX_SRC, ROUND_GRADIENT_FRAG);
            roundVerticalGradientProgram = linkProgram(VERTEX_SRC, ROUND_GRADIENT_VERTICAL_FRAG);
            roundGlowProgram = linkProgram(VERTEX_SRC, ROUND_GLOW_FRAG);
            roundTexProgram = linkProgram(VERTEX_SRC, ROUND_TEX_FRAG);
            roundBlurProgram = linkProgram(VERTEX_SRC, ROUND_BLUR_FRAG);
            roundAmbientProgram = linkProgram(VERTEX_SRC, ROUND_AMBIENT_FRAG);
            gaussianProgram = linkProgram(VERTEX_SRC, GAUSSIAN_BLUR_FRAG);
            available = roundRectProgram > 0
                    && roundGradientProgram > 0
                    && roundVerticalGradientProgram > 0
                    && roundGlowProgram > 0
                    && roundTexProgram > 0
                    && roundBlurProgram > 0
                    && roundAmbientProgram > 0
                    && gaussianProgram > 0;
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

    private static Framebuffer ensureBlurFbo(Framebuffer fbo, int w, int h) {
        if (fbo == null || fbo.framebufferWidth != w || fbo.framebufferHeight != h) {
            if (fbo != null) {
                fbo.deleteFramebuffer();
            }
            fbo = new Framebuffer(w, h, false, Minecraft.IS_RUNNING_ON_MAC);
            fbo.setFramebufferColor(0.0F, 0.0F, 0.0F, 0.0F);
        }
        return fbo;
    }

    private static void bindTex0(int texId) {
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GlStateManager.bindTexture(texId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
        if (texId > 0) {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        }
    }

    /**
     * 对当前主 Framebuffer 执行实时降采样双通高斯模糊，并完整恢复 Jello HUD 投影/模型矩阵。
     * 在 glPushMatrix 局部面板变换之前调用一次即可，随后在任意变换下用 {@link #drawRoundedBlur} 贴出圆角毛玻璃。
     */
    public static boolean prepareBlur(int radius, float compression) {
        ensureInit();
        if (!available) {
            return false;
        }
        Framebuffer mainFbo = mc.getFramebuffer();
        int fullW = mainFbo.framebufferWidth;
        int fullH = mainFbo.framebufferHeight;
        if (fullW <= 2 || fullH <= 2) {
            return false;
        }
        // 先做 1/2 -> 1/4 连续双级线性降采样消除高频方块锯齿，再以 step=1.0 做丝滑高斯模糊（绝无跳采样网格纹）
        int halfW = Math.max(4, fullW / 2);
        int halfH = Math.max(4, fullH / 2);
        int fboW = Math.max(4, fullW / 3);
        int fboH = Math.max(4, fullH / 3);
        blurDownFbo = ensureBlurFbo(blurDownFbo, halfW, halfH);
        blurPass1Fbo = ensureBlurFbo(blurPass1Fbo, fboW, fboH);
        blurPass2Fbo = ensureBlurFbo(blurPass2Fbo, fboW, fboH);

        int clampedRadius = Math.max(4, Math.min(28, radius));

        boolean wasDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean wasBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean wasAlpha = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        boolean wasCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean wasScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);

        if (wasScissor) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }

        RenderSystem.matrixMode(GL11.GL_PROJECTION);
        RenderSystem.pushMatrix();
        RenderSystem.loadIdentity();
        RenderSystem.ortho(0.0, 1.0, 1.0, 0.0, -1.0, 1.0);
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);
        RenderSystem.pushMatrix();
        RenderSystem.loadIdentity();

        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.enableTexture();
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);

        // Stage 0: 主 FBO -> 1/2 分辨率预降采样（消除草地像素格摩尔纹）
        GL20.glUseProgram(0);
        blurDownFbo.bindFramebuffer(true);
        bindTex0(mainFbo.func_242996_f());
        drawFullscreenFboQuad();

        // Stage 1 & 2: 步长恒为 1.0 的浓郁双通高斯模糊（等效全屏 ~36px Jello 原生奶油毛玻璃）
        GL20.glUseProgram(gaussianProgram);
        GL20.glUniform1i(GL20.glGetUniformLocation(gaussianProgram, "textureIn"), 0);
        GL20.glUniform1f(GL20.glGetUniformLocation(gaussianProgram, "radius"), (float) clampedRadius);

        blurPass1Fbo.bindFramebuffer(true);
        GL20.glUniform2f(GL20.glGetUniformLocation(gaussianProgram, "texelSize"), 1.0F / halfW, 1.0F / halfH);
        GL20.glUniform2f(GL20.glGetUniformLocation(gaussianProgram, "direction"), 1.0F, 0.0F);
        bindTex0(blurDownFbo.func_242996_f());
        drawFullscreenFboQuad();

        blurPass2Fbo.bindFramebuffer(true);
        GL20.glUniform2f(GL20.glGetUniformLocation(gaussianProgram, "texelSize"), 1.0F / fboW, 1.0F / fboH);
        GL20.glUniform2f(GL20.glGetUniformLocation(gaussianProgram, "direction"), 0.0F, 1.0F);
        bindTex0(blurPass1Fbo.func_242996_f());
        drawFullscreenFboQuad();

        GL20.glUseProgram(0);
        bindTex0(0);

        // 切回主 FBO 并完整恢复矩阵与状态
        mainFbo.bindFramebuffer(true);
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);
        RenderSystem.popMatrix();
        RenderSystem.matrixMode(GL11.GL_PROJECTION);
        RenderSystem.popMatrix();
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);

        if (wasDepth) {
            RenderSystem.enableDepthTest();
        }
        if (wasBlend) {
            RenderSystem.enableBlend();
        }
        if (wasAlpha) {
            RenderSystem.enableAlphaTest();
        }
        if (wasCull) {
            RenderSystem.enableCull();
        }
        if (wasScissor) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
        RenderSystem.activeTexture(prevActiveTex);
        GL13.glActiveTexture(prevActiveTex);
        GlStateManager.viewport(0, 0, fullW, fullH);
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        return true;
    }

    /**
     * 为无 Blur 模式捕获一张 1/8 极小分辨率的环境色调快照（无模糊循环开销，杜绝同 FBO 自采样驱动隐患）。
     */
    public static boolean prepareAmbientSnapshot() {
        ensureInit();
        if (!available) {
            return false;
        }
        Framebuffer mainFbo = mc.getFramebuffer();
        int fullW = mainFbo.framebufferWidth;
        int fullH = mainFbo.framebufferHeight;
        if (fullW <= 2 || fullH <= 2) {
            return false;
        }
        int snapW = Math.max(4, fullW / 8);
        int snapH = Math.max(4, fullH / 8);
        ambientSnapFbo = ensureBlurFbo(ambientSnapFbo, snapW, snapH);

        boolean wasDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean wasBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean wasAlpha = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        boolean wasCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean wasScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);

        if (wasScissor) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }

        RenderSystem.matrixMode(GL11.GL_PROJECTION);
        RenderSystem.pushMatrix();
        RenderSystem.loadIdentity();
        RenderSystem.ortho(0.0, 1.0, 1.0, 0.0, -1.0, 1.0);
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);
        RenderSystem.pushMatrix();
        RenderSystem.loadIdentity();

        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.enableTexture();
        GL20.glUseProgram(0);

        ambientSnapFbo.bindFramebuffer(true);
        bindTex0(mainFbo.func_242996_f());
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        drawFullscreenFboQuad();

        bindTex0(0);
        mainFbo.bindFramebuffer(true);
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);
        RenderSystem.popMatrix();
        RenderSystem.matrixMode(GL11.GL_PROJECTION);
        RenderSystem.popMatrix();
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);

        if (wasDepth) {
            RenderSystem.enableDepthTest();
        }
        if (wasBlend) {
            RenderSystem.enableBlend();
        }
        if (wasAlpha) {
            RenderSystem.enableAlphaTest();
        }
        if (wasCull) {
            RenderSystem.enableCull();
        }
        if (wasScissor) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
        RenderSystem.activeTexture(prevActiveTex);
        GL13.glActiveTexture(prevActiveTex);
        GlStateManager.viewport(0, 0, fullW, fullH);
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        return true;
    }

    /**
     * 关闭 Blur 时的 Jello TabGUI 原生环境原色平滑垂直渐变底板（不掺黑、不偏蓝）。
     */
    public static void drawRoundedAmbientBackdrop(float x, float y, float width, float height, float radius, float alpha) {
        if (width <= 0.0F || height <= 0.0F) {
            return;
        }
        ensureInit();
        if (!available || ambientSnapFbo == null) {
            AbstractTargetHUDStyle.drawSmoothRoundedRect(x, y, width, height, radius,
                    ((int) (alpha * 135.0F) << 24) | 0x454D5C);
            return;
        }

        Framebuffer mainFbo = mc.getFramebuffer();
        float clampedRadius = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));

        RenderSystem.enableBlend();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.enableTexture();
        bindTex0(ambientSnapFbo.func_242996_f());
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );

        GL20.glUseProgram(roundAmbientProgram);
        GL20.glUniform1i(GL20.glGetUniformLocation(roundAmbientProgram, "screenTex"), 0);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundAmbientProgram, "screenSize"),
                (float) mainFbo.framebufferWidth, (float) mainFbo.framebufferHeight);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundAmbientProgram, "rectSize"), width, height);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundAmbientProgram, "radius"), clampedRadius);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundAmbientProgram, "alpha"), 0.92F * alpha);
        drawTexturedQuad(x, y, width, height);
        GL20.glUseProgram(0);

        bindTex0(0);
        endShaderState();
    }

    /**
     * 在局部坐标绘制 SDF 抗锯齿圆角毛玻璃（采样 {@link #prepareBlur} 生成的模糊纹理）。
     */
    public static void drawRoundedBlur(float x, float y, float width, float height, float radius, float alpha) {
        if (width <= 0.0F || height <= 0.0F || blurPass2Fbo == null) {
            return;
        }
        ensureInit();
        if (!available) {
            return;
        }

        Framebuffer mainFbo = mc.getFramebuffer();
        float clampedRadius = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));

        RenderSystem.enableBlend();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.enableTexture();
        bindTex0(blurPass2Fbo.func_242996_f());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );

        GL20.glUseProgram(roundBlurProgram);
        GL20.glUniform1i(GL20.glGetUniformLocation(roundBlurProgram, "blurTex"), 0);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundBlurProgram, "screenSize"),
                (float) mainFbo.framebufferWidth, (float) mainFbo.framebufferHeight);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundBlurProgram, "rectSize"), width, height);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundBlurProgram, "radius"), clampedRadius);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundBlurProgram, "alpha"), alpha);
        drawTexturedQuad(x, y, width, height);
        GL20.glUseProgram(0);

        bindTex0(0);
        endShaderState();
    }

    /**
     * 使用当前绑定的纹理绘制 SDF 抗锯齿圆角贴图。
     */
    public static void drawRoundedTextureRegion(
            float x, float y, float width, float height, float radius,
            float u0, float v0, float u1, float v1,
            float r, float g, float b, float a) {
        drawClippedTextureRegion(x, y, width, height, radius, x, y, width, height, u0, v0, u1, v1, r, g, b, a);
    }

    /**
     * 在父圆角框 (boxX, boxY, boxW, boxH, boxRadius) 的 SDF 抗锯齿遮罩内绘制子贴图区域 (drawX, drawY, drawW, drawH)，
     * 用于史莱姆眼睛嘴巴、村民/铁傀儡鼻子、蜘蛛发光眼等多层复合生物头像，保证任意贴边子部件也被外层圆角丝滑裁切。
     */
    public static void drawClippedTextureRegion(
            float boxX, float boxY, float boxW, float boxH, float boxRadius,
            float drawX, float drawY, float drawW, float drawH,
            float u0, float v0, float u1, float v1,
            float r, float g, float b, float a) {
        if (drawW <= 0.0F || drawH <= 0.0F || boxW <= 0.0F || boxH <= 0.0F) {
            return;
        }
        ensureInit();
        if (!available) {
            return;
        }

        float clampedRadius = Math.max(0.0F, Math.min(boxRadius, Math.min(boxW, boxH) * 0.5F));

        RenderSystem.enableBlend();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.enableTexture();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );

        GL20.glUseProgram(roundTexProgram);
        GL20.glUniform1i(GL20.glGetUniformLocation(roundTexProgram, "textureIn"), 0);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundTexProgram, "subOffset"), drawX - boxX, drawY - boxY);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundTexProgram, "subSize"), drawW, drawH);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundTexProgram, "boxSize"), boxW, boxH);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundTexProgram, "radius"), clampedRadius);
        GL20.glUniform4f(GL20.glGetUniformLocation(roundTexProgram, "uvRect"), u0, v0, u1, v1);
        GL20.glUniform4f(GL20.glGetUniformLocation(roundTexProgram, "tint"), r, g, b, a);
        drawTexturedQuad(drawX, drawY, drawW, drawH);
        GL20.glUseProgram(0);

        endShaderState();
    }

    public static void drawRoundedRect(float x, float y, float width, float height, float radius, int argb) {
        if (width <= 0.0F || height <= 0.0F) {
            return;
        }
        ensureInit();
        if (!available) {
            AbstractTargetHUDStyle.drawSmoothRoundedRect(x, y, width, height, radius, argb);
            return;
        }

        float a = (float) (argb >> 24 & 0xFF) / 255.0F;
        float r = (float) (argb >> 16 & 0xFF) / 255.0F;
        float g = (float) (argb >> 8 & 0xFF) / 255.0F;
        float b = (float) (argb & 0xFF) / 255.0F;
        float clampedRadius = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));

        beginShaderState();
        GL20.glUseProgram(roundRectProgram);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundRectProgram, "rectSize"), width, height);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundRectProgram, "radius"), clampedRadius);
        GL20.glUniform4f(GL20.glGetUniformLocation(roundRectProgram, "color"), r, g, b, a);
        drawTexturedQuad(x, y, width, height);
        GL20.glUseProgram(0);
        endShaderState();
    }

    public static void drawRoundedGradientVertical(
            float x, float y, float width, float height, float radius, int topArgb, int bottomArgb) {
        if (width <= 0.0F || height <= 0.0F) {
            return;
        }
        ensureInit();
        if (!available) {
            AbstractTargetHUDStyle.drawSmoothRoundedRect(x, y, width, height, radius, bottomArgb);
            return;
        }

        float clampedRadius = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));

        beginShaderState();
        GL20.glUseProgram(roundVerticalGradientProgram);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundVerticalGradientProgram, "rectSize"), width, height);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundVerticalGradientProgram, "radius"), clampedRadius);
        setColorUniform(roundVerticalGradientProgram, "topColor", topArgb);
        setColorUniform(roundVerticalGradientProgram, "bottomColor", bottomArgb);
        drawTexturedQuad(x, y, width, height);
        GL20.glUseProgram(0);
        endShaderState();
    }

    public static void drawRoundedGradientHorizontal(
            float x, float y, float width, float height, float radius, int leftArgb, int rightArgb) {
        if (width <= 0.0F || height <= 0.0F) {
            return;
        }
        ensureInit();
        if (!available) {
            AbstractTargetHUDStyle.drawSmoothRoundedGradientHorizontal(x, y, width, height, radius, leftArgb, rightArgb);
            return;
        }

        float clampedRadius = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));

        beginShaderState();
        GL20.glUseProgram(roundGradientProgram);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundGradientProgram, "rectSize"), width, height);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundGradientProgram, "radius"), clampedRadius);
        setColorUniform(roundGradientProgram, "color1", leftArgb);
        setColorUniform(roundGradientProgram, "color2", rightArgb);
        drawTexturedQuad(x, y, width, height);
        GL20.glUseProgram(0);
        endShaderState();
    }

    public static void drawRoundedGlowHorizontal(
            float x, float y, float width, float height, float radius, float soft, int leftArgb, int rightArgb) {
        if (width <= 0.0F || height <= 0.0F || soft <= 0.0F) {
            return;
        }
        ensureInit();
        if (!available) {
            return;
        }

        float clampedRadius = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));
        float pad = soft + 1.0F;
        float qx = x - pad;
        float qy = y - pad;
        float qw = width + pad * 2.0F;
        float qh = height + pad * 2.0F;

        beginShaderState();
        GL20.glUseProgram(roundGlowProgram);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundGlowProgram, "rectSize"), width, height);
        GL20.glUniform2f(GL20.glGetUniformLocation(roundGlowProgram, "quadSize"), qw, qh);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundGlowProgram, "radius"), clampedRadius);
        GL20.glUniform1f(GL20.glGetUniformLocation(roundGlowProgram, "soft"), soft);
        setColorUniform(roundGlowProgram, "color1", leftArgb);
        setColorUniform(roundGlowProgram, "color2", rightArgb);
        drawTexturedQuad(qx, qy, qw, qh);
        GL20.glUseProgram(0);
        endShaderState();
    }

    private static void setColorUniform(int program, String name, int argb) {
        float a = (float) (argb >> 24 & 0xFF) / 255.0F;
        float r = (float) (argb >> 16 & 0xFF) / 255.0F;
        float g = (float) (argb >> 8 & 0xFF) / 255.0F;
        float b = (float) (argb & 0xFF) / 255.0F;
        GL20.glUniform4f(GL20.glGetUniformLocation(program, name), r, g, b, a);
    }

    private static void beginShaderState() {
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
    }

    private static void endShaderState() {
        RenderSystem.enableTexture();
        RenderSystem.enableCull();
        RenderSystem.enableAlphaTest();
        RenderSystem.disableBlend();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private static void drawFullscreenFboQuad() {
        // ortho(0, 1, 1, 0): 屏幕顶部 y=0 对应 FBO 纹理顶部 v=1，底部 y=1 对应 v=0
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(0.0F, 1.0F);
        GL11.glVertex2f(0.0F, 0.0F);
        GL11.glTexCoord2f(0.0F, 0.0F);
        GL11.glVertex2f(0.0F, 1.0F);
        GL11.glTexCoord2f(1.0F, 0.0F);
        GL11.glVertex2f(1.0F, 1.0F);
        GL11.glTexCoord2f(1.0F, 1.0F);
        GL11.glVertex2f(1.0F, 0.0F);
        GL11.glEnd();
    }

    private static void drawTexturedQuad(float x, float y, float width, float height) {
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
}
