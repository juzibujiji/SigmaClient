package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.jello.managers.GuiManager;
import com.mentalfrostbyte.jello.util.client.render.SkijaFontRenderer;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import org.lwjgl.glfw.GLFW;

/**
 * Self-contained single-line Unicode text editor supporting HarmonyOS Sans CJK & ASCII rendering,
 * click-to-place caret, double-click select-all, mouse drag range selection, Shift+Left/Right/Home/End
 * range selection, Ctrl+A/C/X/V clipboard, Backspace/Delete, and horizontal auto-scrolling.
 */
public final class SimpleWebTextInput {
    private String text = "";
    private String placeholder = "";
    private int caretIndex = 0;
    private int selectionAnchor = 0;
    private boolean focused = false;
    private boolean mouseSelecting = false;
    private float scrollOffsetX = 0.0F;
    private float deviceScale = 1.0F;
    private float measuredFontSize;
    private float[] prefixPixels;
    private long focusTimestamp = System.currentTimeMillis();
    private long lastClickTimestamp = 0L;

    public SimpleWebTextInput(String placeholder) {
        this.placeholder = placeholder != null ? placeholder : "";
    }

    public String getText() {
        return this.text;
    }

    public void setText(String newText) {
        updateText(newText != null ? newText : "", this.caretIndex);
    }

    private void updateText(String value, int caret) {
        this.text = value;
        this.prefixPixels = null;
        this.caretIndex = codePointBoundary(Math.min(caret, value.length()));
        this.selectionAnchor = this.caretIndex;
        this.mouseSelecting = false;
    }

    private int codePointBoundary(int index) {
        return index > 0 && index < this.text.length()
                && Character.isSurrogatePair(this.text.charAt(index - 1), this.text.charAt(index)) ? index - 1 : index;
    }

    public void setTextAndSelectAll(String newText) {
        setText(newText);
        selectAll();
    }

    public boolean hasSelection() {
        return this.caretIndex != this.selectionAnchor && !this.text.isEmpty();
    }

    private int selStart() {
        return Math.max(0, Math.min(Math.min(this.caretIndex, this.selectionAnchor), this.text.length()));
    }

    private int selEnd() {
        return Math.max(0, Math.min(Math.max(this.caretIndex, this.selectionAnchor), this.text.length()));
    }

    public String getSelectedText() {
        if (!hasSelection()) {
            return "";
        }
        return this.text.substring(selStart(), selEnd());
    }

    public void selectAll() {
        this.mouseSelecting = false;
        this.lastClickTimestamp = 0L;
        this.selectionAnchor = 0;
        this.caretIndex = this.text.length();
    }

    public String getPlaceholder() {
        return this.placeholder;
    }

    public void setPlaceholder(String placeholder) {
        this.placeholder = placeholder != null ? placeholder : "";
    }

    public boolean isFocused() {
        return this.focused;
    }

    public void setFocused(boolean focused, boolean selectAllOnFocus) {
        if (focused && (!this.focused || selectAllOnFocus)) {
            this.focusTimestamp = System.currentTimeMillis();
            if (selectAllOnFocus) {
                selectAll();
            } else {
                this.selectionAnchor = this.caretIndex;
            }
        }
        this.focused = focused;
        if (!focused) {
            this.selectionAnchor = this.caretIndex;
            this.mouseSelecting = false;
            this.scrollOffsetX = 0.0F;
        }
    }

    private float snap(float value) {
        return Math.round(value * this.deviceScale) / this.deviceScale;
    }

    private float textOriginX(float innerX) {
        // Skija 先对齐纹理左边界，再留出两个物理像素的内边距。
        return snap(innerX - this.scrollOffsetX) + 2.0F / this.deviceScale;
    }

    private float prefixWidth(int index, float fontSize) {
        if (index == 0) {
            return 0.0F;
        }
        // 只测量二分查找和绘制用到的前缀，拖选时复用相同字号下的结果。
        float pixelSize = fontSize * this.deviceScale;
        if (this.prefixPixels == null || this.measuredFontSize != pixelSize) {
            this.prefixPixels = new float[this.text.length() + 1];
            this.measuredFontSize = pixelSize;
        }
        if (this.prefixPixels[index] == 0.0F) {
            this.prefixPixels[index] = SkijaFontRenderer.getHarmonyTextWidth(
                    this.text.substring(0, index), pixelSize, SkijaFontRenderer.FontWeight.REGULAR);
        }
        return this.prefixPixels[index] / this.deviceScale;
    }

    private int hitTestCharIndex(float boxX, float padLeft, float fontSize, int mouseX) {
        float relX = mouseX - textOriginX(boxX + padLeft);
        if (relX <= 0.0F || this.text.isEmpty()) {
            return 0;
        }
        int low = 0;
        int high = this.text.length();
        // 找到鼠标右侧的第一个码点边界，再与左侧边界比较距离。
        while (low < high) {
            int mid = codePointBoundary((low + high) >>> 1);
            if (prefixWidth(mid, fontSize) < relX) {
                low = this.text.offsetByCodePoints(mid, 1);
            } else {
                high = mid;
            }
        }
        int prev = this.text.offsetByCodePoints(low, -1);
        return relX - prefixWidth(prev, fontSize) <= prefixWidth(low, fontSize) - relX ? prev : low;
    }

    public void handleMouseClick(float boxX, float boxY, float boxW, float boxH,
                                 int mouseX, int mouseY, float padLeft, float fontSize) {
        long now = System.currentTimeMillis();
        if (!this.focused) {
            setFocused(true, true);
            this.lastClickTimestamp = now;
            return;
        }
        this.focusTimestamp = now;
        if (now - this.lastClickTimestamp <= 330L && !this.text.isEmpty()) {
            selectAll();
            return;
        }
        this.lastClickTimestamp = now;
        int idx = hitTestCharIndex(boxX, padLeft, fontSize, mouseX);
        this.caretIndex = idx;
        this.selectionAnchor = idx;
        this.mouseSelecting = true;
    }

    public void handleMouseDrag(float boxX, float padLeft, float fontSize, int mouseX) {
        if (!this.focused || !this.mouseSelecting) {
            return;
        }
        this.caretIndex = hitTestCharIndex(boxX, padLeft, fontSize, mouseX);
        this.focusTimestamp = System.currentTimeMillis();
    }

    public void handleMouseRelease() {
        this.mouseSelecting = false;
    }

    /**
     * @return {@code true} if Enter was pressed (caller should submit).
     */
    public boolean handleKeyPressed(int glfwKey, long windowHandle) {
        if (!this.focused) {
            return false;
        }
        boolean ctrl = windowHandle != 0L && (
                GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS);
        boolean shift = windowHandle != 0L && (
                GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS);

        this.focusTimestamp = System.currentTimeMillis();

        if (glfwKey == GLFW.GLFW_KEY_ENTER || glfwKey == GLFW.GLFW_KEY_KP_ENTER) {
            this.selectionAnchor = this.caretIndex;
            return true;
        }

        if (ctrl) {
            if (glfwKey == GLFW.GLFW_KEY_A) {
                selectAll();
                return false;
            }
            if (glfwKey == GLFW.GLFW_KEY_C) {
                if (!this.text.isEmpty() && windowHandle != 0L) {
                    String toCopy = hasSelection() ? getSelectedText() : this.text;
                    GLFW.glfwSetClipboardString(windowHandle, toCopy);
                }
                return false;
            }
            if (glfwKey == GLFW.GLFW_KEY_X) {
                if (!this.text.isEmpty() && windowHandle != 0L) {
                    if (hasSelection()) {
                        GLFW.glfwSetClipboardString(windowHandle, getSelectedText());
                        deleteSelection();
                    } else {
                        GLFW.glfwSetClipboardString(windowHandle, this.text);
                        setText("");
                    }
                }
                return false;
            }
            if (glfwKey == GLFW.GLFW_KEY_V) {
                if (windowHandle != 0L) {
                    String clip = GLFW.glfwGetClipboardString(windowHandle);
                    if (clip != null && !clip.isEmpty()) {
                        String sanitized = clip.replace("\r", "").replace("\n", "").trim();
                        insertText(sanitized);
                    }
                }
                return false;
            }
        }

        switch (glfwKey) {
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (!hasSelection() && this.caretIndex > 0) {
                    this.selectionAnchor = this.text.offsetByCodePoints(this.caretIndex, -1);
                }
                deleteSelection();
            }
            case GLFW.GLFW_KEY_DELETE -> {
                if (!hasSelection() && this.caretIndex < this.text.length()) {
                    this.selectionAnchor = this.text.offsetByCodePoints(this.caretIndex, 1);
                }
                deleteSelection();
            }
            case GLFW.GLFW_KEY_LEFT -> {
                if (!shift && hasSelection()) {
                    this.caretIndex = selStart();
                    this.selectionAnchor = this.caretIndex;
                } else if (this.caretIndex > 0) {
                    this.caretIndex = Character.offsetByCodePoints(this.text, this.caretIndex, -1);
                    if (!shift) {
                        this.selectionAnchor = this.caretIndex;
                    }
                } else if (!shift) {
                    this.selectionAnchor = this.caretIndex;
                }
            }
            case GLFW.GLFW_KEY_RIGHT -> {
                if (!shift && hasSelection()) {
                    this.caretIndex = selEnd();
                    this.selectionAnchor = this.caretIndex;
                } else if (this.caretIndex < this.text.length()) {
                    this.caretIndex = Character.offsetByCodePoints(this.text, this.caretIndex, 1);
                    if (!shift) {
                        this.selectionAnchor = this.caretIndex;
                    }
                } else if (!shift) {
                    this.selectionAnchor = this.caretIndex;
                }
            }
            case GLFW.GLFW_KEY_HOME -> {
                this.caretIndex = 0;
                if (!shift) {
                    this.selectionAnchor = 0;
                }
            }
            case GLFW.GLFW_KEY_END -> {
                this.caretIndex = this.text.length();
                if (!shift) {
                    this.selectionAnchor = this.caretIndex;
                }
            }
            default -> {
            }
        }
        return false;
    }

    public void handleCharTyped(char chr, long windowHandle) {
        if (!this.focused) {
            return;
        }
        boolean ctrl = windowHandle != 0L && (
                GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS);
        if (ctrl || chr < 0x20 || chr == 0x7F) {
            return;
        }
        insertText(String.valueOf(chr));
    }

    public void deleteSelection() {
        if (hasSelection()) {
            replaceSelection("");
        }
    }

    public void insertText(String str) {
        if (str != null && !str.isEmpty()) {
            replaceSelection(str);
            this.focusTimestamp = System.currentTimeMillis();
        }
    }

    private void replaceSelection(String value) {
        int start = selStart();
        updateText(this.text.substring(0, start) + value + this.text.substring(selEnd()), start + value.length());
    }

    private void drawTextRect(float x1, float x2, float top, float bottom, int color) {
        // 右下角在前，避免 RenderUtil 交换坐标时截断高分屏上的小数部分。
        RenderUtil.drawRect(snap(Math.max(x1, x2)), snap(bottom), snap(Math.min(x1, x2)), snap(top), color);
    }

    public void drawContent(float boxX, float boxY, float boxW, float boxH,
                            float padLeft, float padRight, float fontSize,
                            int textColor, int placeholderColor, float screenScale) {
        float innerX = boxX + padLeft;
        float innerW = Math.max(10.0F, boxW - padLeft - padRight);
        float textY = boxY + (boxH - fontSize) * 0.5F - 0.5F;

        // 与 drawHarmonyText 的实际栅格字号和像素网格保持一致。
        this.deviceScale = Math.max(1.0F, Math.round(GuiManager.scaleFactor * Math.max(0.5F, screenScale) * 20.0F) / 20.0F);
        float caretPixelX = this.focused ? prefixWidth(this.caretIndex, fontSize) : 0.0F;

        if (this.focused) {
            if (caretPixelX - this.scrollOffsetX > innerW - 6.0F) {
                this.scrollOffsetX = caretPixelX - (innerW - 6.0F);
            } else if (caretPixelX - this.scrollOffsetX < 0.0F) {
                this.scrollOffsetX = Math.max(0.0F, caretPixelX - 12.0F);
            }
        } else {
            this.scrollOffsetX = 0.0F;
        }

        RenderUtil.startScissor(innerX - 1.0F, boxY + 2.0F, innerW + 2.0F, boxH - 4.0F);
        try {
            float originX = textOriginX(innerX);
            float caretX = snap(originX + caretPixelX);
            if (this.focused && hasSelection()) {
                float anchorX = originX + prefixWidth(this.selectionAnchor, fontSize);
                // 深色主题使用浅色文字，降低选区不透明度以保持对比度。
                int brightness = (textColor >> 16 & 255) + (textColor >> 8 & 255) + (textColor & 255);
                int selectionColor = brightness > 3 * 128 ? 0x60ABD2FE : 0xFFABD2FE;
                drawTextRect(anchorX, caretX, boxY + 5.0F, boxY + boxH - 5.0F, selectionColor);
            } else if (this.focused && ((System.currentTimeMillis() - this.focusTimestamp) / 530L) % 2L == 0L) {
                drawTextRect(caretX, caretX + 1.0F / this.deviceScale, boxY + 6.0F, boxY + boxH - 6.0F, textColor);
            }

            boolean empty = this.text.isEmpty();
            int color = empty ? placeholderColor : textColor;
            if (empty && this.focused) {
                color = RenderUtil2.applyAlpha(placeholderColor, 0.55F);
            }
            SkijaFontRenderer.drawHarmonyText(empty ? this.placeholder : this.text, innerX - this.scrollOffsetX,
                    textY, fontSize, color, SkijaFontRenderer.FontWeight.REGULAR, screenScale);
        } finally {
            RenderUtil.restoreScissor();
        }
    }
}
