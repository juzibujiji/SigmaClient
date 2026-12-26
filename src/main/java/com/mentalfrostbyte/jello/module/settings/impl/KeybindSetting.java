package com.mentalfrostbyte.jello.module.settings.impl;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mentalfrostbyte.jello.module.settings.Setting;
import com.mentalfrostbyte.jello.module.settings.SettingType;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

public class KeybindSetting extends Setting<Integer> {
    public static final int UNBOUND = -1;

    public KeybindSetting(String name, String description) {
        this(name, description, UNBOUND);
    }

    public KeybindSetting(String name, String description, int defaultKey) {
        super(name, description, SettingType.KEYBIND, defaultKey);
    }

    @Override
    public @NotNull Integer getCurrentValue() {
        return this.currentValue;
    }

    public boolean isBound() {
        return this.currentValue != null && this.currentValue >= 2;
    }

    public boolean matchesKey(int keyCode) {
        return this.isBound() && this.currentValue == keyCode;
    }

    @Override
    public void updateCurrentValue(Integer value, boolean notify) {
        Integer normalized = value == null || value < 2 ? UNBOUND : value;
        if (!normalized.equals(this.currentValue)) {
            this.currentValue = normalized;
            if (notify) {
                this.notifyObservers();
            }
        }
    }

    @Override
    public JsonObject loadCurrentValueFromJSONObject(JsonObject jsonObject) {
        if (jsonObject == null) {
            this.currentValue = this.getDefaultValue();
            return null;
        }
        try {
            JsonElement element = jsonObject.get("value");
            if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
                int parsed = element.getAsInt();
                this.currentValue = parsed >= 2 ? parsed : UNBOUND;
            } else {
                this.currentValue = this.getDefaultValue();
            }
        } catch (Exception ignored) {
            this.currentValue = this.getDefaultValue();
        }
        return jsonObject;
    }

    public JsonObject saveCurrentValueToJSONObject(JsonObject jsonObject) {
        return this.buildUpSettingData(jsonObject);
    }

    @Override
    public JsonObject buildUpSettingData(JsonObject jsonObject) {
        jsonObject.addProperty("name", this.getName());
        jsonObject.addProperty("value", this.currentValue != null ? this.currentValue : UNBOUND);
        return jsonObject;
    }

    public String getKeyDisplayName() {
        return formatKeyName(this.currentValue != null ? this.currentValue : UNBOUND);
    }

    public static String formatKeyName(int code) {
        if (code < 2) {
            return "None";
        }
        if (code >= 2 && code <= 7) {
            return "Mouse " + (code + 1);
        }

        switch (code) {
            case GLFW.GLFW_KEY_SPACE:
                return "Space";
            case GLFW.GLFW_KEY_TAB:
                return "Tab";
            case GLFW.GLFW_KEY_ENTER:
                return "Return";
            case GLFW.GLFW_KEY_BACKSPACE:
                return "Back";
            case GLFW.GLFW_KEY_INSERT:
                return "Insert";
            case GLFW.GLFW_KEY_DELETE:
                return "Delete";
            case GLFW.GLFW_KEY_RIGHT:
                return "Right";
            case GLFW.GLFW_KEY_LEFT:
                return "Left";
            case GLFW.GLFW_KEY_DOWN:
                return "Down";
            case GLFW.GLFW_KEY_UP:
                return "Up";
            case GLFW.GLFW_KEY_PAGE_UP:
                return "PgUp";
            case GLFW.GLFW_KEY_PAGE_DOWN:
                return "PgDn";
            case GLFW.GLFW_KEY_HOME:
                return "Home";
            case GLFW.GLFW_KEY_END:
                return "End";
            case GLFW.GLFW_KEY_CAPS_LOCK:
                return "Caps";
            case GLFW.GLFW_KEY_SCROLL_LOCK:
                return "ScrLk";
            case GLFW.GLFW_KEY_NUM_LOCK:
                return "NumLk";
            case GLFW.GLFW_KEY_PRINT_SCREEN:
                return "PrtSc";
            case GLFW.GLFW_KEY_PAUSE:
                return "Pause";
            case GLFW.GLFW_KEY_LEFT_SHIFT:
                return "Shift";
            case GLFW.GLFW_KEY_RIGHT_SHIFT:
                return "RShift";
            case GLFW.GLFW_KEY_LEFT_CONTROL:
                return "Ctrl";
            case GLFW.GLFW_KEY_RIGHT_CONTROL:
                return "RCtrl";
            case GLFW.GLFW_KEY_LEFT_ALT:
                return "Alt";
            case GLFW.GLFW_KEY_RIGHT_ALT:
                return "RAlt";
            case GLFW.GLFW_KEY_LEFT_SUPER:
                return "Meta";
            case GLFW.GLFW_KEY_RIGHT_SUPER:
                return "RMeta";
            case GLFW.GLFW_KEY_MENU:
                return "Menu";
            case GLFW.GLFW_KEY_KP_DECIMAL:
                return "Num .";
            case GLFW.GLFW_KEY_KP_DIVIDE:
                return "Num /";
            case GLFW.GLFW_KEY_KP_MULTIPLY:
                return "Num *";
            case GLFW.GLFW_KEY_KP_SUBTRACT:
                return "Num -";
            case GLFW.GLFW_KEY_KP_ADD:
                return "Num +";
            case GLFW.GLFW_KEY_KP_ENTER:
                return "Num Ent";
            case GLFW.GLFW_KEY_KP_EQUAL:
                return "Num =";
            default:
                break;
        }

        if (code >= GLFW.GLFW_KEY_F1 && code <= GLFW.GLFW_KEY_F25) {
            return "F" + (code - GLFW.GLFW_KEY_F1 + 1);
        }
        if (code >= GLFW.GLFW_KEY_KP_0 && code <= GLFW.GLFW_KEY_KP_9) {
            return "Num " + (code - GLFW.GLFW_KEY_KP_0);
        }

        String jelloKeyName = RenderUtil.getKeyName(code);
        if (jelloKeyName != null && !jelloKeyName.isEmpty() && !"Unknown".equals(jelloKeyName)) {
            return jelloKeyName;
        }

        try {
            int scancode = GLFW.glfwGetKeyScancode(code);
            String glfwName = GLFW.glfwGetKeyName(code, scancode);
            if (glfwName != null && !glfwName.trim().isEmpty()) {
                String trimmed = glfwName.trim();
                if (trimmed.length() == 1) {
                    return trimmed.toUpperCase(Locale.ROOT);
                }
                return trimmed.substring(0, 1).toUpperCase(Locale.ROOT)
                        + trimmed.substring(1).toLowerCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
        }

        return "Key " + code;
    }
}
