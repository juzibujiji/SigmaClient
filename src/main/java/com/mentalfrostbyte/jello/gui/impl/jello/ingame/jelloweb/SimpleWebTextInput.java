package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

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
    private long focusTimestamp = System.currentTimeMillis();
    private long lastClickTimestamp = 0L;

    public SimpleWebTextInput(String placeholder) {
        this.placeholder = placeholder != null ? placeholder : "";
    }

    public String getText() {
        return this.text;
    }

    public void setText(String newText) {
        String safe = newText != null ? newText : "";
        this.text = safe;
        this.caretIndex = Math.max(0, Math.min(this.caretIndex, safe.length()));
        this.selectionAnchor = this.caretIndex;
        this.mouseSelecting = false;
    }

    public void setTextAndSelectAll(String newText) {
        String safe = newText != null ? newText : "";
        this.text = safe;
        this.selectionAnchor = 0;
        this.caretIndex = safe.length();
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
        if (focused && !this.focused) {
            this.focusTimestamp = System.currentTimeMillis();
            if (selectAllOnFocus && !this.text.isEmpty()) {
                this.selectionAnchor = 0;
                this.caretIndex = this.text.length();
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

    private int hitTestCharIndex(float boxX, float padLeft, float fontSize, int mouseX) {
        if (this.text.isEmpty()) {
            return 0;
        }
        float relX = (float) mouseX - (boxX + padLeft) + this.scrollOffsetX;
        if (relX <= 0.0F) {
            return 0;
        }
        int bestIdx = this.text.length();
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i <= this.text.length(); i++) {
            float w = SkijaFontRenderer.getHarmonyTextWidth(this.text.substring(0, i), fontSize, SkijaFontRenderer.FontWeight.REGULAR);
            float dist = Math.abs(w - relX);
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return bestIdx;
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
            this.mouseSelecting = false;
            this.lastClickTimestamp = 0L;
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
                        this.text = "";
                        this.caretIndex = 0;
                        this.selectionAnchor = 0;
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
                if (hasSelection()) {
                    deleteSelection();
                } else if (this.caretIndex > 0 && !this.text.isEmpty()) {
                    int prevIdx = Character.offsetByCodePoints(this.text, this.caretIndex, -1);
                    this.text = this.text.substring(0, prevIdx) + this.text.substring(this.caretIndex);
                    this.caretIndex = prevIdx;
                    this.selectionAnchor = prevIdx;
                }
            }
            case GLFW.GLFW_KEY_DELETE -> {
                if (hasSelection()) {
                    deleteSelection();
                } else if (this.caretIndex < this.text.length()) {
                    int nextIdx = Character.offsetByCodePoints(this.text, this.caretIndex, 1);
                    this.text = this.text.substring(0, this.caretIndex) + this.text.substring(nextIdx);
                    this.selectionAnchor = this.caretIndex;
                }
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
        if (!hasSelection()) {
            return;
        }
        int s = selStart();
        int e = selEnd();
        this.text = this.text.substring(0, s) + this.text.substring(e);
        this.caretIndex = s;
        this.selectionAnchor = s;
    }

    public void insertText(String str) {
        if (str == null || str.isEmpty()) {
            return;
        }
        if (hasSelection()) {
            int s = selStart();
            int e = selEnd();
            this.text = this.text.substring(0, s) + str + this.text.substring(e);
            this.caretIndex = s + str.length();
            this.selectionAnchor = this.caretIndex;
        } else {
            int idx = Math.max(0, Math.min(this.caretIndex, this.text.length()));
            this.text = this.text.substring(0, idx) + str + this.text.substring(idx);
            this.caretIndex = idx + str.length();
            this.selectionAnchor = this.caretIndex;
        }
        this.focusTimestamp = System.currentTimeMillis();
    }

    public void drawContent(float boxX, float boxY, float boxW, float boxH,
                            float padLeft, float padRight, float fontSize,
                            int textColor, int placeholderColor, float screenScale) {
        float innerX = boxX + padLeft;
        float innerW = Math.max(10.0F, boxW - padLeft - padRight);
        float textY = boxY + (boxH - fontSize) * 0.5F - 0.5F;

        int safeCaret = Math.max(0, Math.min(this.caretIndex, this.text.length()));
        float caretPixelX = this.text.isEmpty() ? 0.0F
                : SkijaFontRenderer.getHarmonyTextWidth(this.text.substring(0, safeCaret), fontSize, SkijaFontRenderer.FontWeight.REGULAR);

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
            if (this.text.isEmpty() && !this.focused) {
                SkijaFontRenderer.drawHarmonyText(
                        this.placeholder,
                        innerX,
                        textY,
                        fontSize,
                        placeholderColor,
                        SkijaFontRenderer.FontWeight.REGULAR,
                        screenScale
                );
            } else if (this.text.isEmpty()) {
                SkijaFontRenderer.drawHarmonyText(
                        this.placeholder,
                        innerX,
                        textY,
                        fontSize,
                        RenderUtil2.applyAlpha(placeholderColor, 0.55F),
                        SkijaFontRenderer.FontWeight.REGULAR,
                        screenScale
                );
            } else {
                float drawX = innerX - this.scrollOffsetX;
                if (this.focused && hasSelection()) {
                    int s = selStart();
                    int e = selEnd();
                    float startW = SkijaFontRenderer.getHarmonyTextWidth(this.text.substring(0, s), fontSize, SkijaFontRenderer.FontWeight.REGULAR);
                    float endW = SkijaFontRenderer.getHarmonyTextWidth(this.text.substring(0, e), fontSize, SkijaFontRenderer.FontWeight.REGULAR);
                    WebTextureShader.drawRoundedRect(
                            drawX + startW - 1.0F,
                            boxY + 5.0F,
                            Math.max(2.0F, endW - startW + 2.0F),
                            boxH - 10.0F,
                            3.5F,
                            0x423B82F6
                    );
                }
                SkijaFontRenderer.drawHarmonyText(
                        this.text,
                        drawX,
                        textY,
                        fontSize,
                        textColor,
                        SkijaFontRenderer.FontWeight.REGULAR,
                        screenScale
                );
            }

            if (this.focused && !hasSelection()) {
                boolean blinkOn = ((System.currentTimeMillis() - this.focusTimestamp) / 530L) % 2L == 0L;
                if (blinkOn) {
                    float cx = innerX + caretPixelX - this.scrollOffsetX;
                    WebTextureShader.drawRoundedRect(cx, boxY + 6.0F, 1.4F, boxH - 12.0F, 0.7F, 0xFF3B82F6);
                }
            }
        } finally {
            RenderUtil.restoreScissor();
        }
    }
}
