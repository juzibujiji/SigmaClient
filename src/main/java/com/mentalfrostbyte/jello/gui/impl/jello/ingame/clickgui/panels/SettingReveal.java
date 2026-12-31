package com.mentalfrostbyte.jello.gui.impl.jello.ingame.clickgui.panels;

final class SettingReveal {
    private float progress;

    SettingReveal(boolean visible) {
        progress = visible ? 1 : 0;
    }

    float advance(boolean visible, float dt) {
        progress = Math.max(0, Math.min(1, progress + (visible ? dt / 0.18F : -dt / 0.14F)));
        return progress * progress * (3 - 2 * progress);
    }

    boolean expanded() {
        return progress == 1;
    }
}
