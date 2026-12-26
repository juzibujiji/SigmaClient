package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import org.lwjgl.glfw.GLFW;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;

/**
 * Accurate GLFW -> AWT {@link KeyEvent} / {@link MouseEvent} keycode, location, and extended modifier bitmask mapper
 * so WASD, Arrow keys, Function keys, Space, Enter, Backspace, Tab, Ctrl+A/C/V/X/Z, and CJK IME characters work
 * seamlessly inside Chromium webpages and cloud gaming portals.
 */
public final class GlfwToAwtKeyMapper {

    public static final class MappedKey {
        public final int awtKeyCode;
        public final int winVirtualKey;
        public final char keyChar;
        public final int keyLocation;
        public final long winScancode;
        public final String domCode;
        public final String domKey;

        public MappedKey(int awtKeyCode, int winVirtualKey, char keyChar, int keyLocation, long winScancode, String domCode, String domKey) {
            this.awtKeyCode = awtKeyCode;
            this.winVirtualKey = winVirtualKey;
            this.keyChar = keyChar;
            this.keyLocation = keyLocation;
            this.winScancode = winScancode;
            this.domCode = domCode;
            this.domKey = domKey;
        }
    }

    private GlfwToAwtKeyMapper() {
    }

    public static int pollGlfwModifiers(long windowHandle, int heldMouseMask) {
        int mods = heldMouseMask;
        if (windowHandle == 0L) {
            return mods;
        }
        if (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS) {
            mods |= InputEvent.SHIFT_DOWN_MASK;
        }
        if (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS) {
            mods |= InputEvent.CTRL_DOWN_MASK;
        }
        if (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_ALT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_ALT) == GLFW.GLFW_PRESS) {
            mods |= InputEvent.ALT_DOWN_MASK;
        }
        if (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_SUPER) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_SUPER) == GLFW.GLFW_PRESS) {
            mods |= InputEvent.META_DOWN_MASK;
        }
        return mods;
    }

    public static int glfwMouseButtonToAwt(int glfwButton) {
        return switch (glfwButton) {
            case GLFW.GLFW_MOUSE_BUTTON_LEFT -> MouseEvent.BUTTON1;
            case GLFW.GLFW_MOUSE_BUTTON_RIGHT -> MouseEvent.BUTTON3;
            case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> MouseEvent.BUTTON2;
            default -> MouseEvent.NOBUTTON;
        };
    }

    public static int glfwMouseButtonDownMask(int glfwButton) {
        return switch (glfwButton) {
            case GLFW.GLFW_MOUSE_BUTTON_LEFT -> InputEvent.BUTTON1_DOWN_MASK;
            case GLFW.GLFW_MOUSE_BUTTON_RIGHT -> InputEvent.BUTTON3_DOWN_MASK;
            case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> InputEvent.BUTTON2_DOWN_MASK;
            default -> 0;
        };
    }

    public static MappedKey mapKey(int glfwKey, int modifiersEx) {
        boolean shift = (modifiersEx & InputEvent.SHIFT_DOWN_MASK) != 0;
        boolean ctrl = (modifiersEx & InputEvent.CTRL_DOWN_MASK) != 0;
        long sc = Math.max(0, GLFW.glfwGetKeyScancode(glfwKey));

        // Letters A-Z share identical codes (65..90) in GLFW and AWT VK_A..VK_Z
        if (glfwKey >= GLFW.GLFW_KEY_A && glfwKey <= GLFW.GLFW_KEY_Z) {
            char ch;
            if (ctrl) {
                ch = (char) (glfwKey - GLFW.GLFW_KEY_A + 1);
            } else {
                ch = shift ? (char) glfwKey : Character.toLowerCase((char) glfwKey);
            }
            char upper = (char) glfwKey;
            String domKey = shift ? String.valueOf(upper) : String.valueOf(Character.toLowerCase(upper));
            return new MappedKey(glfwKey, glfwKey, ch, KeyEvent.KEY_LOCATION_STANDARD,
                    sc != 0 ? sc : fallbackWinScancode(glfwKey), "Key" + upper, domKey);
        }

        // Top-row digits 0-9 share identical codes (48..57) in GLFW and AWT VK_0..VK_9
        if (glfwKey >= GLFW.GLFW_KEY_0 && glfwKey <= GLFW.GLFW_KEY_9) {
            int digit = glfwKey - GLFW.GLFW_KEY_0;
            char ch = shift ? shiftedDigit(digit) : (char) glfwKey;
            return new MappedKey(glfwKey, glfwKey, ch, KeyEvent.KEY_LOCATION_STANDARD,
                    sc != 0 ? sc : fallbackWinScancode(glfwKey), "Digit" + digit, String.valueOf(ch));
        }

        // Function keys F1..F24
        if (glfwKey >= GLFW.GLFW_KEY_F1 && glfwKey <= GLFW.GLFW_KEY_F12) {
            int fn = glfwKey - GLFW.GLFW_KEY_F1 + 1;
            int vk = KeyEvent.VK_F1 + (fn - 1);
            return new MappedKey(vk, vk, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD,
                    sc != 0 ? sc : fallbackWinScancode(glfwKey), "F" + fn, "F" + fn);
        }
        if (glfwKey >= GLFW.GLFW_KEY_F13 && glfwKey <= GLFW.GLFW_KEY_F24) {
            int fn = glfwKey - GLFW.GLFW_KEY_F13 + 13;
            int vk = KeyEvent.VK_F13 + (glfwKey - GLFW.GLFW_KEY_F13);
            return new MappedKey(vk, vk, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD,
                    sc, "F" + fn, "F" + fn);
        }

        // Numpad 0..9
        if (glfwKey >= GLFW.GLFW_KEY_KP_0 && glfwKey <= GLFW.GLFW_KEY_KP_9) {
            int digit = glfwKey - GLFW.GLFW_KEY_KP_0;
            int vk = KeyEvent.VK_NUMPAD0 + digit;
            return new MappedKey(vk, 0x60 + digit, (char) ('0' + digit), KeyEvent.KEY_LOCATION_NUMPAD,
                    sc != 0 ? sc : fallbackWinScancode(glfwKey), "Numpad" + digit, String.valueOf((char) ('0' + digit)));
        }

        long resolvedSc = sc != 0 ? sc : fallbackWinScancode(glfwKey);
        return switch (glfwKey) {
            case GLFW.GLFW_KEY_SPACE -> new MappedKey(KeyEvent.VK_SPACE, 0x20, ' ', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Space", " ");
            case GLFW.GLFW_KEY_ENTER -> new MappedKey(KeyEvent.VK_ENTER, 0x0D, '\n', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Enter", "Enter");
            case GLFW.GLFW_KEY_KP_ENTER -> new MappedKey(KeyEvent.VK_ENTER, 0x0D, '\n', KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc | 0x100L, "NumpadEnter", "Enter");
            case GLFW.GLFW_KEY_TAB -> new MappedKey(KeyEvent.VK_TAB, 0x09, '\t', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Tab", "Tab");
            case GLFW.GLFW_KEY_BACKSPACE -> new MappedKey(KeyEvent.VK_BACK_SPACE, 0x08, '\b', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Backspace", "Backspace");
            case GLFW.GLFW_KEY_DELETE -> new MappedKey(KeyEvent.VK_DELETE, 0x2E, (char) 127, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Delete", "Delete");
            case GLFW.GLFW_KEY_INSERT -> new MappedKey(KeyEvent.VK_INSERT, 0x2D, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Insert", "Insert");
            case GLFW.GLFW_KEY_ESCAPE -> new MappedKey(KeyEvent.VK_ESCAPE, 0x1B, (char) 27, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Escape", "Escape");

            case GLFW.GLFW_KEY_RIGHT -> new MappedKey(KeyEvent.VK_RIGHT, 0x27, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "ArrowRight", "ArrowRight");
            case GLFW.GLFW_KEY_LEFT -> new MappedKey(KeyEvent.VK_LEFT, 0x25, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "ArrowLeft", "ArrowLeft");
            case GLFW.GLFW_KEY_DOWN -> new MappedKey(KeyEvent.VK_DOWN, 0x28, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "ArrowDown", "ArrowDown");
            case GLFW.GLFW_KEY_UP -> new MappedKey(KeyEvent.VK_UP, 0x26, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "ArrowUp", "ArrowUp");
            case GLFW.GLFW_KEY_PAGE_UP -> new MappedKey(KeyEvent.VK_PAGE_UP, 0x21, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "PageUp", "PageUp");
            case GLFW.GLFW_KEY_PAGE_DOWN -> new MappedKey(KeyEvent.VK_PAGE_DOWN, 0x22, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "PageDown", "PageDown");
            case GLFW.GLFW_KEY_HOME -> new MappedKey(KeyEvent.VK_HOME, 0x24, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Home", "Home");
            case GLFW.GLFW_KEY_END -> new MappedKey(KeyEvent.VK_END, 0x23, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "End", "End");

            case GLFW.GLFW_KEY_CAPS_LOCK -> new MappedKey(KeyEvent.VK_CAPS_LOCK, 0x14, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "CapsLock", "CapsLock");
            case GLFW.GLFW_KEY_SCROLL_LOCK -> new MappedKey(KeyEvent.VK_SCROLL_LOCK, 0x91, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "ScrollLock", "ScrollLock");
            case GLFW.GLFW_KEY_NUM_LOCK -> new MappedKey(KeyEvent.VK_NUM_LOCK, 0x90, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc, "NumLock", "NumLock");
            case GLFW.GLFW_KEY_PRINT_SCREEN -> new MappedKey(KeyEvent.VK_PRINTSCREEN, 0x2C, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "PrintScreen", "PrintScreen");
            case GLFW.GLFW_KEY_PAUSE -> new MappedKey(KeyEvent.VK_PAUSE, 0x13, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Pause", "Pause");

            case GLFW.GLFW_KEY_LEFT_SHIFT -> new MappedKey(KeyEvent.VK_SHIFT, 0x10, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_LEFT, resolvedSc, "ShiftLeft", "Shift");
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> new MappedKey(KeyEvent.VK_SHIFT, 0x10, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_RIGHT, resolvedSc, "ShiftRight", "Shift");
            case GLFW.GLFW_KEY_LEFT_CONTROL -> new MappedKey(KeyEvent.VK_CONTROL, 0x11, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_LEFT, resolvedSc, "ControlLeft", "Control");
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> new MappedKey(KeyEvent.VK_CONTROL, 0x11, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_RIGHT, resolvedSc, "ControlRight", "Control");
            case GLFW.GLFW_KEY_LEFT_ALT -> new MappedKey(KeyEvent.VK_ALT, 0x12, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_LEFT, resolvedSc, "AltLeft", "Alt");
            case GLFW.GLFW_KEY_RIGHT_ALT -> new MappedKey(KeyEvent.VK_ALT, 0x12, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_RIGHT, resolvedSc, "AltRight", "Alt");
            case GLFW.GLFW_KEY_LEFT_SUPER -> new MappedKey(KeyEvent.VK_WINDOWS, 0x5B, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_LEFT, resolvedSc, "MetaLeft", "Meta");
            case GLFW.GLFW_KEY_RIGHT_SUPER -> new MappedKey(KeyEvent.VK_WINDOWS, 0x5C, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_RIGHT, resolvedSc, "MetaRight", "Meta");
            case GLFW.GLFW_KEY_MENU -> new MappedKey(KeyEvent.VK_CONTEXT_MENU, 0x5D, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "ContextMenu", "ContextMenu");

            case GLFW.GLFW_KEY_APOSTROPHE -> new MappedKey(KeyEvent.VK_QUOTE, 0xDE, shift ? '"' : '\'', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Quote", shift ? "\"" : "'");
            case GLFW.GLFW_KEY_COMMA -> new MappedKey(KeyEvent.VK_COMMA, 0xBC, shift ? '<' : ',', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Comma", shift ? "<" : ",");
            case GLFW.GLFW_KEY_MINUS -> new MappedKey(KeyEvent.VK_MINUS, 0xBD, shift ? '_' : '-', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Minus", shift ? "_" : "-");
            case GLFW.GLFW_KEY_PERIOD -> new MappedKey(KeyEvent.VK_PERIOD, 0xBE, shift ? '>' : '.', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Period", shift ? ">" : ".");
            case GLFW.GLFW_KEY_SLASH -> new MappedKey(KeyEvent.VK_SLASH, 0xBF, shift ? '?' : '/', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Slash", shift ? "?" : "/");
            case GLFW.GLFW_KEY_SEMICOLON -> new MappedKey(KeyEvent.VK_SEMICOLON, 0xBA, shift ? ':' : ';', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Semicolon", shift ? ":" : ";");
            case GLFW.GLFW_KEY_EQUAL -> new MappedKey(KeyEvent.VK_EQUALS, 0xBB, shift ? '+' : '=', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Equal", shift ? "+" : "=");
            case GLFW.GLFW_KEY_LEFT_BRACKET -> new MappedKey(KeyEvent.VK_OPEN_BRACKET, 0xDB, shift ? '{' : '[', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "BracketLeft", shift ? "{" : "[");
            case GLFW.GLFW_KEY_BACKSLASH -> new MappedKey(KeyEvent.VK_BACK_SLASH, 0xDC, shift ? '|' : '\\', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Backslash", shift ? "|" : "\\");
            case GLFW.GLFW_KEY_RIGHT_BRACKET -> new MappedKey(KeyEvent.VK_CLOSE_BRACKET, 0xDD, shift ? '}' : ']', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "BracketRight", shift ? "}" : "]");
            case GLFW.GLFW_KEY_GRAVE_ACCENT -> new MappedKey(KeyEvent.VK_BACK_QUOTE, 0xC0, shift ? '~' : '`', KeyEvent.KEY_LOCATION_STANDARD, resolvedSc, "Backquote", shift ? "~" : "`");

            case GLFW.GLFW_KEY_KP_DECIMAL -> new MappedKey(KeyEvent.VK_DECIMAL, 0x6E, '.', KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc, "NumpadDecimal", ".");
            case GLFW.GLFW_KEY_KP_DIVIDE -> new MappedKey(KeyEvent.VK_DIVIDE, 0x6F, '/', KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc, "NumpadDivide", "/");
            case GLFW.GLFW_KEY_KP_MULTIPLY -> new MappedKey(KeyEvent.VK_MULTIPLY, 0x6A, '*', KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc, "NumpadMultiply", "*");
            case GLFW.GLFW_KEY_KP_SUBTRACT -> new MappedKey(KeyEvent.VK_SUBTRACT, 0x6D, '-', KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc, "NumpadSubtract", "-");
            case GLFW.GLFW_KEY_KP_ADD -> new MappedKey(KeyEvent.VK_ADD, 0x6B, '+', KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc, "NumpadAdd", "+");
            case GLFW.GLFW_KEY_KP_EQUAL -> new MappedKey(KeyEvent.VK_EQUALS, 0xBB, '=', KeyEvent.KEY_LOCATION_NUMPAD, resolvedSc, "NumpadEqual", "=");

            default -> new MappedKey(KeyEvent.VK_UNDEFINED, 0, KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_UNKNOWN, 0L, "", "");
        };
    }

    public static int toCdpModifiers(int awtModifiersEx) {
        int cdp = 0;
        if ((awtModifiersEx & InputEvent.ALT_DOWN_MASK) != 0) cdp |= 1;
        if ((awtModifiersEx & InputEvent.CTRL_DOWN_MASK) != 0) cdp |= 2;
        if ((awtModifiersEx & InputEvent.META_DOWN_MASK) != 0) cdp |= 4;
        if ((awtModifiersEx & InputEvent.SHIFT_DOWN_MASK) != 0) cdp |= 8;
        return cdp;
    }

    private static long fallbackWinScancode(int glfwKey) {
        return switch (glfwKey) {
            case GLFW.GLFW_KEY_ESCAPE -> 0x01;
            case GLFW.GLFW_KEY_1 -> 0x02;
            case GLFW.GLFW_KEY_2 -> 0x03;
            case GLFW.GLFW_KEY_3 -> 0x04;
            case GLFW.GLFW_KEY_4 -> 0x05;
            case GLFW.GLFW_KEY_5 -> 0x06;
            case GLFW.GLFW_KEY_6 -> 0x07;
            case GLFW.GLFW_KEY_7 -> 0x08;
            case GLFW.GLFW_KEY_8 -> 0x09;
            case GLFW.GLFW_KEY_9 -> 0x0A;
            case GLFW.GLFW_KEY_0 -> 0x0B;
            case GLFW.GLFW_KEY_MINUS -> 0x0C;
            case GLFW.GLFW_KEY_EQUAL -> 0x0D;
            case GLFW.GLFW_KEY_BACKSPACE -> 0x0E;
            case GLFW.GLFW_KEY_TAB -> 0x0F;
            case GLFW.GLFW_KEY_Q -> 0x10;
            case GLFW.GLFW_KEY_W -> 0x11;
            case GLFW.GLFW_KEY_E -> 0x12;
            case GLFW.GLFW_KEY_R -> 0x13;
            case GLFW.GLFW_KEY_T -> 0x14;
            case GLFW.GLFW_KEY_Y -> 0x15;
            case GLFW.GLFW_KEY_U -> 0x16;
            case GLFW.GLFW_KEY_I -> 0x17;
            case GLFW.GLFW_KEY_O -> 0x18;
            case GLFW.GLFW_KEY_P -> 0x19;
            case GLFW.GLFW_KEY_LEFT_BRACKET -> 0x1A;
            case GLFW.GLFW_KEY_RIGHT_BRACKET -> 0x1B;
            case GLFW.GLFW_KEY_ENTER -> 0x1C;
            case GLFW.GLFW_KEY_KP_ENTER -> 0x11C;
            case GLFW.GLFW_KEY_LEFT_CONTROL -> 0x1D;
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> 0x11D;
            case GLFW.GLFW_KEY_A -> 0x1E;
            case GLFW.GLFW_KEY_S -> 0x1F;
            case GLFW.GLFW_KEY_D -> 0x20;
            case GLFW.GLFW_KEY_F -> 0x21;
            case GLFW.GLFW_KEY_G -> 0x22;
            case GLFW.GLFW_KEY_H -> 0x23;
            case GLFW.GLFW_KEY_J -> 0x24;
            case GLFW.GLFW_KEY_K -> 0x25;
            case GLFW.GLFW_KEY_L -> 0x26;
            case GLFW.GLFW_KEY_SEMICOLON -> 0x27;
            case GLFW.GLFW_KEY_APOSTROPHE -> 0x28;
            case GLFW.GLFW_KEY_GRAVE_ACCENT -> 0x29;
            case GLFW.GLFW_KEY_LEFT_SHIFT -> 0x2A;
            case GLFW.GLFW_KEY_BACKSLASH -> 0x2B;
            case GLFW.GLFW_KEY_Z -> 0x2C;
            case GLFW.GLFW_KEY_X -> 0x2D;
            case GLFW.GLFW_KEY_C -> 0x2E;
            case GLFW.GLFW_KEY_V -> 0x2F;
            case GLFW.GLFW_KEY_B -> 0x30;
            case GLFW.GLFW_KEY_N -> 0x31;
            case GLFW.GLFW_KEY_M -> 0x32;
            case GLFW.GLFW_KEY_COMMA -> 0x33;
            case GLFW.GLFW_KEY_PERIOD -> 0x34;
            case GLFW.GLFW_KEY_SLASH -> 0x35;
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> 0x36;
            case GLFW.GLFW_KEY_KP_MULTIPLY -> 0x37;
            case GLFW.GLFW_KEY_LEFT_ALT -> 0x38;
            case GLFW.GLFW_KEY_RIGHT_ALT -> 0x138;
            case GLFW.GLFW_KEY_SPACE -> 0x39;
            case GLFW.GLFW_KEY_CAPS_LOCK -> 0x3A;
            case GLFW.GLFW_KEY_F1 -> 0x3B;
            case GLFW.GLFW_KEY_F2 -> 0x3C;
            case GLFW.GLFW_KEY_F3 -> 0x3D;
            case GLFW.GLFW_KEY_F4 -> 0x3E;
            case GLFW.GLFW_KEY_F5 -> 0x3F;
            case GLFW.GLFW_KEY_F6 -> 0x40;
            case GLFW.GLFW_KEY_F7 -> 0x41;
            case GLFW.GLFW_KEY_F8 -> 0x42;
            case GLFW.GLFW_KEY_F9 -> 0x43;
            case GLFW.GLFW_KEY_F10 -> 0x44;
            case GLFW.GLFW_KEY_NUM_LOCK -> 0x45;
            case GLFW.GLFW_KEY_SCROLL_LOCK -> 0x46;
            case GLFW.GLFW_KEY_HOME -> 0x147;
            case GLFW.GLFW_KEY_UP -> 0x148;
            case GLFW.GLFW_KEY_PAGE_UP -> 0x149;
            case GLFW.GLFW_KEY_KP_SUBTRACT -> 0x4A;
            case GLFW.GLFW_KEY_LEFT -> 0x14B;
            case GLFW.GLFW_KEY_RIGHT -> 0x14D;
            case GLFW.GLFW_KEY_KP_ADD -> 0x4E;
            case GLFW.GLFW_KEY_END -> 0x14F;
            case GLFW.GLFW_KEY_DOWN -> 0x150;
            case GLFW.GLFW_KEY_PAGE_DOWN -> 0x151;
            case GLFW.GLFW_KEY_INSERT -> 0x152;
            case GLFW.GLFW_KEY_DELETE -> 0x153;
            case GLFW.GLFW_KEY_F11 -> 0x57;
            case GLFW.GLFW_KEY_F12 -> 0x58;
            default -> 0L;
        };
    }

    private static char shiftedDigit(int d) {
        return switch (d) {
            case 1 -> '!';
            case 2 -> '@';
            case 3 -> '#';
            case 4 -> '$';
            case 5 -> '%';
            case 6 -> '^';
            case 7 -> '&';
            case 8 -> '*';
            case 9 -> '(';
            case 0 -> ')';
            default -> (char) ('0' + d);
        };
    }
}
