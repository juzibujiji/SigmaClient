package com.mentalfrostbyte.jello.gui.impl.classic.clickgui.buttons;

import com.mentalfrostbyte.jello.gui.base.elements.Element;
import com.mentalfrostbyte.jello.gui.combined.CustomGuiScreen;
import com.mentalfrostbyte.jello.module.settings.impl.KeybindSetting;
import com.mentalfrostbyte.jello.util.client.render.Resources;
import com.mentalfrostbyte.jello.util.client.render.theme.ClientColors;
import com.mentalfrostbyte.jello.util.client.render.theme.ColorHelper;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import org.lwjgl.glfw.GLFW;

public class ClassicKeybindButton extends Element {
    private final KeybindSetting setting;
    private boolean keybindListening;

    public ClassicKeybindButton(CustomGuiScreen parent, String name, int x, int y, int width, int height, KeybindSetting setting) {
        super(parent, name, x, y, width, height, ColorHelper.field27961, "", false);
        this.setting = setting;
    }

    private void applyBind(int code) {
        this.setting.setCurrentValue(code);
        this.keybindListening = false;
        this.callUIHandlers();
    }

    @Override
    public boolean onClick(int mouseX, int mouseY, int mouseButton) {
        boolean handled = super.onClick(mouseX, mouseY, mouseButton);
        if (this.method13114(mouseX, mouseY)) {
            if (mouseButton == 0) {
                this.keybindListening = !this.keybindListening;
                return true;
            } else if (mouseButton == 1) {
                if (this.keybindListening) {
                    this.keybindListening = false;
                } else {
                    this.applyBind(KeybindSetting.UNBOUND);
                }
                return true;
            } else if (mouseButton >= 2 && mouseButton <= 7 && this.keybindListening) {
                this.applyBind(mouseButton);
                return true;
            }
        } else if (this.keybindListening) {
            if (mouseButton >= 2 && mouseButton <= 7) {
                this.applyBind(mouseButton);
                return true;
            }
            this.keybindListening = false;
        }
        return handled;
    }

    @Override
    public void keyPressed(int keyCode) {
        if (this.keybindListening) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE
                    || keyCode == GLFW.GLFW_KEY_DELETE
                    || keyCode == GLFW.GLFW_KEY_BACKSPACE) {
                this.applyBind(KeybindSetting.UNBOUND);
                return;
            }
            if ((keyCode >= 2 && keyCode <= 7) || keyCode >= 32) {
                this.applyBind(keyCode);
                return;
            }
        }
        super.keyPressed(keyCode);
    }

    @Override
    public void updatePanelDimensions(int newHeight, int newWidth) {
        super.updatePanelDimensions(newHeight, newWidth);
        if (this.keybindListening && !this.isVisible()) {
            this.keybindListening = false;
        }
    }

    @Override
    public void draw(float partialTicks) {
        boolean hovered = this.method13298();
        int bgColor = this.keybindListening
                ? 0xFF3E7BFA
                : (hovered ? RenderUtil2.applyAlpha(ClientColors.DEEP_TEAL.getColor(), 0.85F) : ClientColors.DEEP_TEAL.getColor());

        RenderUtil.drawRoundedRect(
                (float) this.xA,
                (float) this.yA,
                (float) (this.xA + this.widthA),
                (float) (this.yA + this.heightA),
                bgColor
        );

        String label = this.keybindListening ? "..." : this.setting.getKeyDisplayName();
        float textX = (float) this.xA + ((float) this.widthA - (float) Resources.regular15.getWidth(label)) * 0.5F;
        float textY = (float) this.yA + ((float) this.heightA - (float) Resources.regular15.getHeight(label)) * 0.5F - 1.0F;
        RenderUtil.drawString(Resources.regular15, textX, textY, label, ClientColors.LIGHT_GREYISH_BLUE.getColor());
        super.draw(partialTicks);
    }
}
