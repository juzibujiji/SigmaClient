package com.mentalfrostbyte.jello.gui.impl.jello.ingame.clickgui.panels;

import com.mentalfrostbyte.jello.gui.base.elements.Element;
import com.mentalfrostbyte.jello.gui.combined.CustomGuiScreen;
import com.mentalfrostbyte.jello.module.impl.gui.jello.targethud.TargetHudShader;
import com.mentalfrostbyte.jello.module.settings.impl.KeybindSetting;
import com.mentalfrostbyte.jello.util.client.render.ResourceRegistry;
import com.mentalfrostbyte.jello.util.client.render.theme.ClientColors;
import com.mentalfrostbyte.jello.util.client.render.theme.ColorHelper;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.newdawn.slick.TrueTypeFont;

public class KeybindComponent extends Element {
    private static final int CAP_HEIGHT = 30;
    private static final int BASE_DEPTH = 4;
    private static final float CORNER_RADIUS = 7.0F;
    private static final int HORIZONTAL_PADDING = 22;
    private static final int MIN_WIDTH = 48;
    private static final int MAX_WIDTH = 123;
    private static final float MAX_PRESS_TRAVEL = 2.5F;

    private static final int BASE_REST_COLOR = -3092272; // 0xFFD0D0D0 (exact KeyButton base)
    private static final int BASE_PRESSED_COLOR = -2171170; // 0xFFDFDFDF (exact KeyButton pressed base)
    private static final int FACE_COLOR = -986896; // 0xFFF0F0F0 (exact KeyButton top face)

    private static KeybindComponent activeListeningComponent;

    private final KeybindSetting setting;
    private final int rightInset;
    private boolean keybindListening;
    private float pressAnim;
    private long lastAnimNanos;

    public KeybindComponent(CustomGuiScreen parent, String name, int x, int y, int rightInset, KeybindSetting setting) {
        super(parent, name, x, y, MIN_WIDTH, CAP_HEIGHT, ColorHelper.field27961, "", false);
        this.setting = setting;
        this.rightInset = rightInset;
        this.lastAnimNanos = System.nanoTime();
        this.recalculateBounds();
    }

    public static boolean isAnyListening() {
        return activeListeningComponent != null
                && activeListeningComponent.keybindListening
                && activeListeningComponent.isVisible();
    }

    public static void clearActiveListening() {
        if (activeListeningComponent != null) {
            activeListeningComponent.keybindListening = false;
            activeListeningComponent = null;
        }
    }

    /**
     * Intercepts key events when a keycap is actively waiting for input.
     * Returns true if the key event was consumed (including ESC, preventing ClickGuiScreen from closing).
     */
    public static boolean handleListeningKeyPress(int keyCode) {
        KeybindComponent active = activeListeningComponent;
        if (active == null) {
            return false;
        }
        if (!active.keybindListening || !active.isVisible()) {
            active.keybindListening = false;
            activeListeningComponent = null;
            return false;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE
                || keyCode == GLFW.GLFW_KEY_DELETE
                || keyCode == GLFW.GLFW_KEY_BACKSPACE) {
            active.applyBind(KeybindSetting.UNBOUND);
            return true;
        }

        if ((keyCode >= 2 && keyCode <= 7) || keyCode >= 32) {
            active.applyBind(keyCode);
            return true;
        }

        return true;
    }

    /**
     * Intercepts mouse clicks at the top screen level while a keycap is actively listening.
     * Returns true if the click was consumed outside the keycap (binding side buttons or cancelling).
     */
    public static boolean handleGlobalMouseClick(int mouseX, int mouseY, int mouseButton) {
        KeybindComponent active = activeListeningComponent;
        if (active == null) {
            return false;
        }
        if (!active.keybindListening || !active.isVisible()) {
            active.keybindListening = false;
            activeListeningComponent = null;
            return false;
        }

        if (mouseButton >= 2 && mouseButton <= 7) {
            active.applyBind(mouseButton);
            return true;
        }

        if (!active.method13114(mouseX, mouseY)) {
            if (mouseButton == 0 || mouseButton == 1) {
                active.setKeybindListening(false);
                return true;
            }
        }

        return false;
    }

    public boolean isKeybindListening() {
        return this.keybindListening;
    }

    private void setKeybindListening(boolean state) {
        if (state) {
            if (activeListeningComponent != null && activeListeningComponent != this) {
                activeListeningComponent.keybindListening = false;
            }
            this.keybindListening = true;
            activeListeningComponent = this;
        } else {
            this.keybindListening = false;
            if (activeListeningComponent == this) {
                activeListeningComponent = null;
            }
        }
        this.recalculateBounds();
    }

    private void applyBind(int newKey) {
        this.setting.setCurrentValue(newKey);
        this.setKeybindListening(false);
        this.callUIHandlers();
    }

    private String getDisplayLabel() {
        if (this.keybindListening) {
            return "...";
        }
        return this.setting.getKeyDisplayName();
    }

    public void recalculateBounds() {
        TrueTypeFont labelFont = this.getLabelFont();
        String label = this.getDisplayLabel();
        int textW = labelFont.getWidth(label);
        int computedW = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, textW + HORIZONTAL_PADDING));
        this.setWidthA(computedW);
        this.setHeightA(CAP_HEIGHT);
        if (this.parent != null && this.parent.getWidthA() > 0) {
            this.setXA(this.parent.getWidthA() - computedW - this.rightInset);
        }
    }

    private TrueTypeFont getLabelFont() {
        return this.setting.isBound() && !this.keybindListening
                ? ResourceRegistry.RegularFont20
                : ResourceRegistry.JelloLightFont18;
    }

    private boolean isBoundKeyPhysicallyDown() {
        if (!this.setting.isBound()) {
            return false;
        }
        int code = this.setting.getCurrentValue();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getMainWindow() == null) {
            return false;
        }
        long handle = mc.getMainWindow().getHandle();
        if (handle == 0L) {
            return false;
        }
        try {
            if (code >= 2 && code <= 7) {
                return GLFW.glfwGetMouseButton(handle, code) == GLFW.GLFW_PRESS;
            }
            if (code >= 32 && code <= GLFW.GLFW_KEY_LAST) {
                return GLFW.glfwGetKey(handle, code) == GLFW.GLFW_PRESS;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Override
    public void updatePanelDimensions(int newHeight, int newWidth) {
        this.recalculateBounds();
        super.updatePanelDimensions(newHeight, newWidth);
        if (this.keybindListening && !this.isVisible()) {
            this.setKeybindListening(false);
        }
    }

    @Override
    public boolean onClick(int mouseX, int mouseY, int mouseButton) {
        boolean handledByChild = super.onClick(mouseX, mouseY, mouseButton);
        if (this.method13114(mouseX, mouseY)) {
            if (mouseButton == 0) {
                this.setKeybindListening(!this.keybindListening);
                return true;
            } else if (mouseButton == 1) {
                if (this.keybindListening) {
                    this.setKeybindListening(false);
                } else {
                    this.applyBind(KeybindSetting.UNBOUND);
                }
                return true;
            } else if (mouseButton >= 2 && mouseButton <= 7 && this.keybindListening) {
                this.applyBind(mouseButton);
                return true;
            }
        }
        return handledByChild;
    }

    @Override
    public void draw(float partialTicks) {
        this.recalculateBounds();

        long now = System.nanoTime();
        float dt = (now - this.lastAnimNanos) * 1.0E-9F;
        this.lastAnimNanos = now;
        if (dt < 0.0F || dt > 0.1F) {
            dt = 0.016F;
        }

        boolean hoveredCap = this.method13298();
        boolean mouseHeldOnCap = this.method13212() && hoveredCap;
        boolean depressed = this.keybindListening || mouseHeldOnCap || this.isBoundKeyPhysicallyDown();
        float targetAnim = depressed ? 1.0F : 0.0F;
        float lerpFactor = 1.0F - (float) Math.exp(-dt * 22.0F);
        this.pressAnim += (targetAnim - this.pressAnim) * lerpFactor;
        if (Math.abs(targetAnim - this.pressAnim) < 0.01F) {
            this.pressAnim = targetAnim;
        }

        float capX = (float) this.xA;
        float capY = (float) this.yA;
        float capW = (float) this.widthA;
        float faceH = (float) (CAP_HEIGHT - BASE_DEPTH);
        float topY = capY + MAX_PRESS_TRAVEL * this.pressAnim;

        // 1:1 KeyButton two-layer borderless keycap rendered via SDF smooth rounded rect
        int baseColor = RenderUtil2.applyAlpha(
                RenderUtil2.shiftTowardsOther(BASE_REST_COLOR, BASE_PRESSED_COLOR, this.pressAnim),
                partialTicks
        );
        int faceColor = RenderUtil2.applyAlpha(FACE_COLOR, partialTicks);

        TargetHudShader.drawRoundedRect(capX, capY + (float) BASE_DEPTH, capW, faceH, CORNER_RADIUS, baseColor);
        TargetHudShader.drawRoundedRect(capX, topY, capW, faceH, CORNER_RADIUS, faceColor);

        TrueTypeFont labelFont = this.getLabelFont();
        String label = this.getDisplayLabel();
        int maxTextWidth = (int) capW - 12;
        if (labelFont.getWidth(label) > maxTextWidth && label.length() > 3) {
            while (label.length() > 2 && labelFont.getWidth(label + "..") > maxTextWidth) {
                label = label.substring(0, label.length() - 1);
            }
            label = label + "..";
        }

        float textX = capX + (capW - (float) labelFont.getWidth(label)) * 0.5F;
        float textY = topY + (faceH - (float) labelFont.getHeight(label)) * 0.5F;

        float textAlpha;
        if (this.keybindListening) {
            textAlpha = 0.65F;
        } else if (!this.setting.isBound()) {
            textAlpha = 0.38F;
        } else {
            textAlpha = 0.60F;
        }
        int textColor = RenderUtil2.applyAlpha(ClientColors.DEEP_TEAL.getColor(), textAlpha * partialTicks);

        RenderUtil.drawString(labelFont, textX, textY, label, textColor);

        super.draw(partialTicks);
    }
}
