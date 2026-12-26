package com.mentalfrostbyte.jello.module.impl.gui.jello;

import com.google.gson.JsonObject;
import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.event.impl.game.action.EventKeyPress;
import com.mentalfrostbyte.jello.managers.GuiManager;
import com.mentalfrostbyte.jello.managers.util.notifs.Notification;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.data.ModuleCategory;
import com.mentalfrostbyte.jello.module.settings.impl.BooleanSetting;
import com.mentalfrostbyte.jello.module.settings.impl.KeybindSetting;
import com.mentalfrostbyte.jello.module.settings.impl.ModeSetting;
import com.mentalfrostbyte.jello.util.system.other.GsonUtil;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.optifine.shaders.Shaders;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import team.sdhq.eventBus.annotations.EventTarget;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public class CinematicShader extends Module {
    public static final String MODE_AUTO_CYCLE = "Auto (Cycle All)";
    public static final String MODE_NO_SHADERS = "(No Shaderpacks)";
    public static final String STYLE_ADJUST_SCREEN = "Adjust Screen";
    public static final String STYLE_OVERLAY = "Overlay";

    private static volatile float activeBarHeight = 0.0F;
    private static CinematicShader instance;

    private static int adjustCopyTexId = -1;
    private static int adjustCopyTexW = 0;
    private static int adjustCopyTexH = 0;

    private final List<String> dynamicShaderModes = new ArrayList<>();
    private final ModeSetting shaderPackSetting;
    private final KeybindSetting shaderToggleKey;
    private final KeybindSetting cinemaBarsKey;
    private final BooleanSetting cinemaBars;
    private final ModeSetting letterboxMode;
    private final ModeSetting aspectRatio;
    private final BooleanSetting syncWithShader;
    private final BooleanSetting retractInGui;
    private final BooleanSetting hideVanillaHud;

    private String pendingSavedPack = null;
    private String lastExternalShader = "";
    private long lastFrameNanos = 0L;

    public CinematicShader() {
        super(ModuleCategory.GUI, "CinematicShader", "Quickly switch OptiFine shaders and toggle cinematic letterbox bars");
        instance = this;

        List<String> initialModes = buildShaderModeList();
        this.dynamicShaderModes.addAll(initialModes);

        this.registerSetting(this.shaderPackSetting = new ModeSetting(
                "Shader Pack", "Target shaderpack from shaderpacks folder, or cycle all", 0,
                initialModes.toArray(new String[0])) {
            @Override
            public List<String> getAvailableModes() {
                return CinematicShader.this.dynamicShaderModes;
            }

            @Override
            public int getModeIndex() {
                int idx = CinematicShader.this.dynamicShaderModes.indexOf(this.getCurrentValue());
                return Math.max(0, idx);
            }

            @Override
            public void setModeByIndex(int index) {
                if (index >= 0 && index < CinematicShader.this.dynamicShaderModes.size()) {
                    String chosen = CinematicShader.this.dynamicShaderModes.get(index);
                    CinematicShader.this.pendingSavedPack = chosen;
                    this.setCurrentValue(chosen);
                }
            }

            @Override
            public JsonObject loadCurrentValueFromJSONObject(JsonObject jsonObject) {
                String saved = GsonUtil.getStringOrDefault(jsonObject, "value", this.getDefaultValue());
                CinematicShader.this.pendingSavedPack = saved;
                CinematicShader.this.refreshAvailableShaderPacks();
                if (saved != null && CinematicShader.this.dynamicShaderModes.contains(saved)) {
                    this.currentValue = saved;
                } else if (!CinematicShader.this.dynamicShaderModes.isEmpty()) {
                    this.currentValue = CinematicShader.this.dynamicShaderModes.get(0);
                } else {
                    this.currentValue = MODE_NO_SHADERS;
                }
                return jsonObject;
            }
        });

        this.registerSetting(this.shaderToggleKey = new KeybindSetting(
                "Shader Key", "Key to toggle selected shaderpack or cycle packs", KeybindSetting.UNBOUND));
        this.registerSetting(this.cinemaBarsKey = new KeybindSetting(
                "Cinema Bars Key", "Key to toggle cinematic letterbox bars", KeybindSetting.UNBOUND));
        this.registerSetting(this.cinemaBars = new BooleanSetting(
                "Cinema Bars", "Show cinematic letterbox matte bars", false));
        this.registerSetting(this.letterboxMode = new ModeSetting(
                "Bar Style", "Adjust 3D widescreen viewport or draw pure overlay bars", 0,
                STYLE_ADJUST_SCREEN, STYLE_OVERLAY));
        this.registerSetting(this.aspectRatio = new ModeSetting(
                "Aspect Ratio", "Cinematic letterbox aspect ratio", 0,
                "21:9", "2.39:1", "16:9 Soft"));
        this.registerSetting(this.syncWithShader = new BooleanSetting(
                "Sync with Shader", "Automatically toggle cinema bars with shader", false));
        this.registerSetting(this.retractInGui = new BooleanSetting(
                "Retract in GUI", "Smoothly retract cinema bars while a GUI screen is open", true));
        this.registerSetting(this.hideVanillaHud = new BooleanSetting(
                "Hide Vanilla HUD", "Hide hotbar, crosshair and status bars while cinema bars are active", false));
    }

    /**
     * Dynamically refreshes the "Shader Pack" dropdown options from {@link Shaders#listOfShaders()}.
     */
    public void refreshAvailableShaderPacks() {
        List<String> fresh = buildShaderModeList();
        String desired = this.shaderPackSetting != null ? this.shaderPackSetting.getCurrentValue() : null;
        if ((desired == null || MODE_NO_SHADERS.equals(desired)) && this.pendingSavedPack != null) {
            desired = this.pendingSavedPack;
        }

        this.dynamicShaderModes.clear();
        this.dynamicShaderModes.addAll(fresh);

        if (this.shaderPackSetting != null) {
            if (desired != null && this.dynamicShaderModes.contains(desired)) {
                this.shaderPackSetting.updateCurrentValue(desired, false);
            } else if (!this.dynamicShaderModes.isEmpty()) {
                String fallback = this.dynamicShaderModes.get(0);
                if (isExternalShaderActive() && this.dynamicShaderModes.contains(Shaders.currentShaderName)) {
                    fallback = Shaders.currentShaderName;
                }
                this.shaderPackSetting.updateCurrentValue(fallback, false);
            }
        }
    }

    private static List<String> buildShaderModeList() {
        List<String> external = collectExternalShaderPacks();
        List<String> modes = new ArrayList<>();
        if (external.isEmpty()) {
            modes.add(MODE_NO_SHADERS);
        } else {
            modes.addAll(external);
            modes.add(MODE_AUTO_CYCLE);
        }
        return modes;
    }

    /**
     * Returns the current animated height of a single cinematic black bar in Jello GUI logical pixels
     * (same coordinate space as {@code mc.getMainWindow().getHeight()} used by Jello HUD & MusicManager).
     */
    public static float getActiveBarHeight() {
        CinematicShader mod = getInstance();
        if (mod == null || !mod.isEnabled()) {
            return 0.0F;
        }
        return activeBarHeight;
    }

    /**
     * Returns the current animated single-bar height in physical framebuffer pixels.
     */
    public static int getActiveBarFramebufferPixels(int fbWidth, int fbHeight) {
        if (fbWidth <= 0 || fbHeight <= 0 || mc == null || mc.getMainWindow() == null) {
            return 0;
        }
        float barLogical = getActiveBarHeight();
        if (barLogical <= 0.0F || (mc.gameSettings != null && mc.gameSettings.hideGUI && shouldHideInF1())) {
            return 0;
        }
        int winH = mc.getMainWindow().getHeight();
        if (winH <= 0) {
            return 0;
        }
        float ratio = Math.max(0.0F, Math.min(0.42F, barLogical / (float) winH));
        return Math.max(0, Math.min(fbHeight / 2 - 1, Math.round((float) fbHeight * ratio)));
    }

    /**
     * Returns the current animated single-bar height in Minecraft scaled GUI units (for IngameGui safe-area inset).
     */
    public static float getActiveBarScaledGuiUnits() {
        if (mc == null || mc.getMainWindow() == null) {
            return 0.0F;
        }
        int fbW = mc.getMainWindow().getFramebufferWidth();
        int fbH = mc.getMainWindow().getFramebufferHeight();
        int barFbPx = getActiveBarFramebufferPixels(fbW, fbH);
        if (barFbPx <= 0) {
            return 0.0F;
        }
        double guiScale = Math.max(1.0D, mc.getMainWindow().getGuiScaleFactor());
        return (float) ((double) barFbPx / guiScale);
    }

    private static boolean shouldHideInF1() {
        return false;
    }

    public static boolean isAdjustScreenMode() {
        CinematicShader mod = getInstance();
        return mod != null
                && mod.isEnabled()
                && STYLE_ADJUST_SCREEN.equals(mod.letterboxMode.getCurrentValue());
    }

    /**
     * Computes the 3D camera aspect ratio for {@link net.minecraft.client.renderer.GameRenderer#getProjectionMatrix}.
     * In "Adjust Screen" mode, widens the 3D perspective aspect to {@code fbW / (fbH - 2 * barFbPx)} so squeezing
     * the 3D scene into the safe frame produces true undistorted widescreen with zero cropped vertical FOV.
     */
    public static float getWorldProjectionAspectRatio(int fbWidth, int fbHeight) {
        int safeW = Math.max(1, fbWidth);
        int safeH = Math.max(1, fbHeight);
        if (!isAdjustScreenMode()) {
            return (float) safeW / (float) safeH;
        }
        int barFbPx = getActiveBarFramebufferPixels(safeW, safeH);
        if (barFbPx <= 0) {
            return (float) safeW / (float) safeH;
        }
        int innerH = Math.max(1, safeH - barFbPx * 2);
        return (float) safeW / (float) innerH;
    }

    /**
     * Returns true ONLY when CinematicShader is enabled, Hide Vanilla HUD is enabled, and activeBarHeight > 2.0F.
     */
    public static boolean shouldHideVanillaHud() {
        CinematicShader mod = getInstance();
        return mod != null
                && mod.isEnabled()
                && mod.hideVanillaHud.getCurrentValue()
                && activeBarHeight > 2.0F;
    }

    public static CinematicShader getInstance() {
        if (instance != null) {
            return instance;
        }
        if (Client.getInstance() != null && Client.getInstance().moduleManager != null) {
            Module mod = Client.getInstance().moduleManager.getModuleByClass(CinematicShader.class);
            if (mod instanceof CinematicShader cinematic) {
                instance = cinematic;
            }
        }
        return instance;
    }

    @Override
    public void onEnable() {
        super.onEnable();
        this.lastFrameNanos = System.nanoTime();
        Shaders.setKeepShaderVertexLayout(true);
        this.refreshAvailableShaderPacks();
        if (isExternalShaderActive()) {
            this.lastExternalShader = Shaders.currentShaderName;
        }
    }

    @Override
    public void onDisable() {
        super.onDisable();
        activeBarHeight = 0.0F;
        this.lastFrameNanos = 0L;
    }

    @EventTarget
    public void onKeyPress(EventKeyPress event) {
        if (!this.isEnabled() || event.isPressed() || mc.currentScreen != null) {
            return;
        }

        int key = event.getKey();
        boolean matchedShaderKey = this.shaderToggleKey.matchesKey(key);
        boolean matchedBarsKey = this.cinemaBarsKey.matchesKey(key);

        if (matchedShaderKey) {
            if (RenderSystem.isOnRenderThread()) {
                this.performShaderSwitch();
            } else {
                mc.execute(this::performShaderSwitch);
            }
        }

        if (matchedBarsKey && !(matchedShaderKey && this.syncWithShader.getCurrentValue())) {
            this.cinemaBars.setCurrentValue(!this.cinemaBars.getCurrentValue());
        }
    }

    private static boolean isExternalShaderActive() {
        String current = Shaders.currentShaderName;
        return current != null
                && !current.isEmpty()
                && !"OFF".equals(current)
                && !"(internal)".equals(current);
    }

    @SuppressWarnings("unchecked")
    public static List<String> collectExternalShaderPacks() {
        List<String> external = new ArrayList<>();
        ArrayList<?> raw = Shaders.listOfShaders();
        if (raw != null) {
            for (Object entry : raw) {
                if (entry instanceof String name) {
                    if (!"OFF".equals(name) && !"(internal)".equals(name)) {
                        external.add(name);
                    }
                }
            }
        }
        return external;
    }

    private void performShaderSwitch() {
        this.refreshAvailableShaderPacks();
        List<String> externalPacks = collectExternalShaderPacks();
        if (externalPacks.isEmpty()) {
            if (Client.getInstance() != null && Client.getInstance().notificationManager != null) {
                Client.getInstance().notificationManager.send(
                        new Notification("Cinematic Shader", "No shaderpacks found in shaderpacks folder"));
            }
            return;
        }

        String selected = this.shaderPackSetting.getCurrentValue();
        // Switch directly to true "OFF" (pure vanilla pipeline, never "(internal)") with zero chunk rebuilds!
        final String trueOffPack = "OFF";

        if (MODE_AUTO_CYCLE.equals(selected)) {
            int activeIdx = -1;
            if (isExternalShaderActive()) {
                for (int i = 0; i < externalPacks.size(); i++) {
                    if (externalPacks.get(i).equalsIgnoreCase(Shaders.currentShaderName)) {
                        activeIdx = i;
                        break;
                    }
                }
            }

            if (activeIdx < 0) {
                String nextPack = externalPacks.get(0);
                this.lastExternalShader = nextPack;
                Shaders.quickSwitchShaderPack(nextPack);
                if (this.syncWithShader.getCurrentValue()) {
                    this.cinemaBars.setCurrentValue(true);
                }
            } else if (activeIdx + 1 < externalPacks.size()) {
                String nextPack = externalPacks.get(activeIdx + 1);
                this.lastExternalShader = nextPack;
                Shaders.quickSwitchShaderPack(nextPack);
                if (this.syncWithShader.getCurrentValue()) {
                    this.cinemaBars.setCurrentValue(true);
                }
            } else {
                this.lastExternalShader = externalPacks.get(activeIdx);
                Shaders.quickSwitchShaderPack(trueOffPack);
                if (this.syncWithShader.getCurrentValue()) {
                    this.cinemaBars.setCurrentValue(false);
                }
            }
        } else {
            String targetPack = externalPacks.contains(selected) ? selected : externalPacks.get(0);
            if (isExternalShaderActive() && targetPack.equalsIgnoreCase(Shaders.currentShaderName)) {
                this.lastExternalShader = Shaders.currentShaderName;
                Shaders.quickSwitchShaderPack(trueOffPack);
                if (this.syncWithShader.getCurrentValue()) {
                    this.cinemaBars.setCurrentValue(false);
                }
            } else {
                this.lastExternalShader = targetPack;
                Shaders.quickSwitchShaderPack(targetPack);
                if (this.syncWithShader.getCurrentValue()) {
                    this.cinemaBars.setCurrentValue(true);
                }
            }
        }
    }

    private float computeTargetBarHeight(int winW, int winH) {
        if (!this.isEnabled() || !this.cinemaBars.getCurrentValue()) {
            return 0.0F;
        }
        if (this.retractInGui.getCurrentValue() && mc.currentScreen != null) {
            return 0.0F;
        }

        String ratio = this.aspectRatio.getCurrentValue();
        float target = switch (ratio) {
            case "2.39:1" -> Math.max((float) winH * 0.115F, ((float) winH - (float) winW / 2.39F) * 0.5F);
            case "16:9 Soft" -> (float) winH * 0.075F;
            default -> Math.max((float) winH * 0.095F, ((float) winH - (float) winW / 2.35F) * 0.5F);
        };
        return Math.max(0.0F, Math.min((float) winH * 0.42F, target));
    }

    /**
     * Advances bar animation once per frame and composites the cinematic frame (either squeezing the 3D scene
     * in "Adjust Screen" mode or overlaying matte bars in "Overlay" mode) right after 3D world rendering finishes
     * and BEFORE any 2D Vanilla HUD or Jello HUD renders, guaranteeing zero UI occlusion.
     */
    public static void updateAndCompositeWorldFrame(boolean renderedWorld) {
        CinematicShader mod = getInstance();
        if (mod == null || mc == null || mc.getMainWindow() == null) {
            activeBarHeight = 0.0F;
            return;
        }

        int winW = mc.getMainWindow().getWidth();
        int winH = mc.getMainWindow().getHeight();
        int fbW = mc.getMainWindow().getFramebufferWidth();
        int fbH = mc.getMainWindow().getFramebufferHeight();
        if (!mod.isEnabled() || winW <= 0 || winH <= 0 || fbW <= 0 || fbH <= 0) {
            activeBarHeight = 0.0F;
            return;
        }

        long now = System.nanoTime();
        float dt = mod.lastFrameNanos == 0L ? 0.016F : (now - mod.lastFrameNanos) * 1.0E-9F;
        mod.lastFrameNanos = now;
        if (dt < 0.0F || dt > 0.25F) {
            dt = 0.016F;
        }

        float targetBar = renderedWorld ? mod.computeTargetBarHeight(winW, winH) : 0.0F;
        float lerp = 1.0F - (float) Math.exp(-dt * 12.0F);
        float current = activeBarHeight + (targetBar - activeBarHeight) * lerp;
        if (targetBar == 0.0F && current < 0.3F) {
            current = 0.0F;
        } else if (Math.abs(targetBar - current) < 0.15F) {
            current = targetBar;
        }
        activeBarHeight = current;

        if (!renderedWorld || current <= 0.0F) {
            return;
        }

        int barFbPx = getActiveBarFramebufferPixels(fbW, fbH);
        if (barFbPx <= 0) {
            return;
        }

        applyPostWorldLetterbox(fbW, fbH, barFbPx, STYLE_ADJUST_SCREEN.equals(mod.letterboxMode.getCurrentValue()));
    }

    private static void ensureAdjustCopyTexture(int fbW, int fbH) {
        if (adjustCopyTexId <= 0) {
            adjustCopyTexId = TextureUtil.generateTextureId();
            adjustCopyTexW = 0;
            adjustCopyTexH = 0;
        }
        if (adjustCopyTexW != fbW || adjustCopyTexH != fbH) {
            GlStateManager.bindTexture(adjustCopyTexId);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, adjustCopyTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, fbW, fbH, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            adjustCopyTexW = fbW;
            adjustCopyTexH = fbH;
        }
    }

    private static void applyPostWorldLetterbox(int fbW, int fbH, int barFbPx, boolean adjustScreen) {
        mc.getFramebuffer().bindFramebuffer(true);

        boolean wasDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean wasBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean wasAlpha = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        boolean wasCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean wasLighting = GL11.glIsEnabled(GL11.GL_LIGHTING);
        boolean wasFog = GL11.glIsEnabled(GL11.GL_FOG);
        boolean wasColorMaterial = GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL);
        boolean wasScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);

        if (wasScissor) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }

        GL20.glUseProgram(0);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);

        RenderSystem.disableDepthTest();
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        RenderSystem.depthMask(false);
        GL11.glDepthMask(false);
        RenderSystem.disableLighting();
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        RenderSystem.disableColorMaterial();
        GL11.glDisable(GL11.GL_COLOR_MATERIAL);
        RenderSystem.disableAlphaTest();
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        RenderSystem.disableCull();
        GL11.glDisable(GL11.GL_CULL_FACE);
        RenderSystem.colorMask(true, true, true, true);
        GL11.glColorMask(true, true, true, true);

        RenderSystem.viewport(0, 0, fbW, fbH);
        RenderSystem.matrixMode(GL11.GL_PROJECTION);
        RenderSystem.pushMatrix();
        RenderSystem.loadIdentity();
        RenderSystem.ortho(0.0D, (double) fbW, (double) fbH, 0.0D, -1.0D, 1.0D);
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);
        RenderSystem.pushMatrix();
        RenderSystem.loadIdentity();

        int topEnd = barFbPx;
        int bottomStart = fbH - barFbPx;

        if (adjustScreen && bottomStart > topEnd) {
            ensureAdjustCopyTexture(fbW, fbH);
            RenderSystem.enableTexture();
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GlStateManager.bindTexture(adjustCopyTexId);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, adjustCopyTexId);
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, fbW, fbH);

            RenderSystem.disableBlend();
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.clearCurrentColor();
            RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);

            Tessellator tess = Tessellator.getInstance();
            BufferBuilder buf = tess.getBuffer();
            buf.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            buf.pos(0.0D, (double) bottomStart, 0.0D).tex(0.0F, 0.0F).color(255, 255, 255, 255).endVertex();
            buf.pos((double) fbW, (double) bottomStart, 0.0D).tex(1.0F, 0.0F).color(255, 255, 255, 255).endVertex();
            buf.pos((double) fbW, (double) topEnd, 0.0D).tex(1.0F, 1.0F).color(255, 255, 255, 255).endVertex();
            buf.pos(0.0D, (double) topEnd, 0.0D).tex(0.0F, 1.0F).color(255, 255, 255, 255).endVertex();
            tess.draw();

            GlStateManager.bindTexture(0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }

        // Pure black top & bottom cinema matte bars + subtle inner feather using rock-solid POSITION_COLOR
        drawPureBlackRect(0.0F, 0.0F, (float) fbW, (float) topEnd, 1.0F);
        drawPureBlackRect(0.0F, (float) bottomStart, (float) fbW, (float) fbH, 1.0F);

        int featherPx = Math.min(Math.max(2, Math.round(3.0F * GuiManager.scaleFactor)), Math.max(1, barFbPx));
        if (bottomStart - topEnd > featherPx * 2) {
            drawPureBlackVerticalFeather(0.0F, (float) topEnd, (float) fbW, (float) (topEnd + featherPx), 0.72F, 0.0F);
            drawPureBlackVerticalFeather(0.0F, (float) (bottomStart - featherPx), (float) fbW, (float) bottomStart, 0.0F, 0.72F);
        }

        RenderSystem.matrixMode(GL11.GL_MODELVIEW);
        RenderSystem.popMatrix();
        RenderSystem.matrixMode(GL11.GL_PROJECTION);
        RenderSystem.popMatrix();
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);

        RenderSystem.depthMask(true);
        GL11.glDepthMask(true);
        if (wasDepth) {
            RenderSystem.enableDepthTest();
        } else {
            RenderSystem.disableDepthTest();
        }
        if (wasBlend) {
            RenderSystem.enableBlend();
        } else {
            RenderSystem.disableBlend();
        }
        RenderSystem.defaultBlendFunc();
        if (wasAlpha) {
            RenderSystem.enableAlphaTest();
        } else {
            RenderSystem.disableAlphaTest();
        }
        if (wasCull) {
            RenderSystem.enableCull();
        } else {
            RenderSystem.disableCull();
        }
        if (wasLighting) {
            RenderSystem.enableLighting();
        } else {
            RenderSystem.disableLighting();
        }
        if (wasFog) {
            GL11.glEnable(GL11.GL_FOG);
        } else {
            GL11.glDisable(GL11.GL_FOG);
        }
        if (wasColorMaterial) {
            RenderSystem.enableColorMaterial();
        } else {
            RenderSystem.disableColorMaterial();
        }
        if (wasScissor) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }

        RenderSystem.enableTexture();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        RenderSystem.activeTexture(prevActiveTex);
        GL13.glActiveTexture(prevActiveTex);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.clearCurrentColor();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
    }

    /**
     * Draws a pure black quad with {@link DefaultVertexFormats#POSITION_COLOR} and explicit GL state isolation,
     * making it impossible for out-of-sync GlStateManager color caches, bound textures, lighting, fog, or GLSL
     * programs to turn the cinema bar white or grey.
     */
    public static void drawPureBlackRect(float x1, float y1, float x2, float y2, float alpha) {
        if (x2 <= x1 || y2 <= y1 || alpha <= 0.0F) {
            return;
        }
        int alphaInt = Math.max(0, Math.min(255, Math.round(alpha * 255.0F)));

        GL20.glUseProgram(0);
        RenderSystem.disableTexture();
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_COLOR_MATERIAL);
        RenderSystem.disableAlphaTest();
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        RenderSystem.enableBlend();
        GL11.glEnable(GL11.GL_BLEND);
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );

        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.clearCurrentColor();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);

        Tessellator tess = Tessellator.getInstance();
        BufferBuilder buffer = tess.getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        buffer.pos((double) x1, (double) y2, 0.0D).color(0, 0, 0, alphaInt).endVertex();
        buffer.pos((double) x2, (double) y2, 0.0D).color(0, 0, 0, alphaInt).endVertex();
        buffer.pos((double) x2, (double) y1, 0.0D).color(0, 0, 0, alphaInt).endVertex();
        buffer.pos((double) x1, (double) y1, 0.0D).color(0, 0, 0, alphaInt).endVertex();
        tess.draw();

        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.clearCurrentColor();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private static void drawPureBlackVerticalFeather(float x1, float y1, float x2, float y2, float topAlpha, float bottomAlpha) {
        if (x2 <= x1 || y2 <= y1) {
            return;
        }
        int topA = Math.max(0, Math.min(255, Math.round(topAlpha * 255.0F)));
        int botA = Math.max(0, Math.min(255, Math.round(bottomAlpha * 255.0F)));

        GL20.glUseProgram(0);
        RenderSystem.disableTexture();
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        RenderSystem.disableAlphaTest();
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );
        RenderSystem.shadeModel(GL11.GL_SMOOTH);

        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.clearCurrentColor();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);

        Tessellator tess = Tessellator.getInstance();
        BufferBuilder buffer = tess.getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        buffer.pos((double) x2, (double) y1, 0.0D).color(0, 0, 0, topA).endVertex();
        buffer.pos((double) x1, (double) y1, 0.0D).color(0, 0, 0, topA).endVertex();
        buffer.pos((double) x1, (double) y2, 0.0D).color(0, 0, 0, botA).endVertex();
        buffer.pos((double) x2, (double) y2, 0.0D).color(0, 0, 0, botA).endVertex();
        tess.draw();

        RenderSystem.shadeModel(GL11.GL_FLAT);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.clearCurrentColor();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
    }
}
