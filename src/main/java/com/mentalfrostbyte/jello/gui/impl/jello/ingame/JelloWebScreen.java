package com.mentalfrostbyte.jello.gui.impl.jello.ingame;

import com.google.gson.JsonObject;
import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.base.elements.impl.critical.Screen;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.*;
import com.mentalfrostbyte.jello.util.client.render.ResourceRegistry;
import com.mentalfrostbyte.jello.util.client.render.Resources;
import com.mentalfrostbyte.jello.managers.GuiManager;
import com.mentalfrostbyte.jello.util.client.render.SkijaFontRenderer;
import com.mentalfrostbyte.jello.util.client.render.theme.ClientColors;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import com.mentalfrostbyte.jello.util.system.math.smoothing.EasingFunctions;
import net.minecraft.client.Minecraft;
import org.cef.browser.CefFrame;
import org.cef.browser.LwjglCefBrowserOsr;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import java.awt.Cursor;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebStyle.*;

public class JelloWebScreen extends Screen {
    private static final Minecraft MC = Minecraft.getInstance();

    private static final float WINDOW_RADIUS = 14;
    private static final int SIDEBAR_W = BookmarkRail.WIDTH;
    private static final int TOPBAR_H = 54;
    private static final float ADDRESS_FONT = 15;
    private static final float ADDRESS_PAD = 8;

    private static final float MIN_WINDOW_W = 560.0F;
    private static final float MIN_WINDOW_H = 360.0F;
    private static final float RESIZE_BORDER_PX = 7.0F;

    // Resize edge bitmask flags
    private static final int EDGE_NONE = 0;
    private static final int EDGE_LEFT = 1;
    private static final int EDGE_RIGHT = 2;
    private static final int EDGE_TOP = 4;
    private static final int EDGE_BOTTOM = 8;

    private static final int COL_DANGER_RED = 0xFFFF5555;
    private WebStyle style = WebStyle.LIGHT;
    private final BookmarkRail rail;
    private final WebTabs tabs = new WebTabs();
    private final BookmarkEditor editor;
    private final CookiePanel cookies;
    private final float[] hoverProgress = new float[10];
    private float homeProgress;
    private float addressFocus;
    private float cookiesX, themeX;
    private float addrBoxX, addrBoxY, addrBoxW;
    private static final float ADDRESS_HEIGHT = 34;
    private float navBackX, navFwdX, navReloadX, navIconsY;
    private float newTabBtnX, newTabBtnY;
    private final SimpleWebTextInput addressInput = new SimpleWebTextInput("Search or enter address");

    // Cached GLFW standard resize cursors (lazily created once, safe fallback on older drivers)
    private static boolean resizeCursorsInitialized = false;
    private static long cursorResizeEW = 0L;
    private static long cursorResizeNS = 0L;
    private static long cursorResizeNWSE = 0L;
    private static long cursorResizeNESW = 0L;

    private final long openTimestampMs;
    private final JelloWebManager webManager;

    private String lastSyncedAddressUrl = null;
    private int lastSyncedTabId = -1;
    private float maximizeProgress;
    private long lastFrameTimeNs;
    // Window drag-move & 8-way edge/corner drag-resize state
    private boolean draggingWindowMove = false;
    private int activeResizeMask = EDGE_NONE;
    private float dragStartMouseX;
    private float dragStartMouseY;
    private float dragStartCardX;
    private float dragStartCardY;
    private float dragStartCardW;
    private float dragStartCardH;
    private long lastLiveResizeNotifyMs = 0L;

    private long zoomHudTimestampMs = 0L;
    private int zoomHudPercent = 100;

    // Viewport focus & input state
    private boolean browserViewportFocused = true;
    private boolean webPointerLocked = false;
    private double lastRawCursorX = Double.NaN;
    private double lastRawCursorY = Double.NaN;
    private double virtualLockedMouseX = 640.0;
    private double virtualLockedMouseY = 360.0;
    private boolean mouseInsideViewport = false;
    private int heldMouseButtonsMask = 0;
    private int activeDragButton = -1;
    private long lastClickTimeMs = 0L;
    private int lastClickX = -999;
    private int lastClickY = -999;
    private int clickStreak = 1;
    private long currentAppliedCursor = 0L;

    // Cached layout geometry (snapped to physical pixel boundaries in logical screen space)
    private float cardX;
    private float cardY;
    private float cardW;
    private float cardH;
    private float vpX;
    private float vpY;
    private float vpW;
    private float vpH;

    // Window controls layout cache
    private float btnMinX;
    private float btnMaxX;
    private float btnCloseX;
    private float winBtnY;
    private final float winBtnW = 30.0F;
    private final float winBtnH = 28.0F;

    // Edge-style custom webpage right-click context menu state
    private static final class ContextMenuItem {
        final String label;
        final String shortcut;
        final Runnable action;
        final boolean separatorBefore;

        ContextMenuItem(String label, String shortcut, Runnable action, boolean separatorBefore) {
            this.label = label;
            this.shortcut = shortcut;
            this.action = action;
            this.separatorBefore = separatorBefore;
        }
    }

    private boolean webContextMenuOpen = false;
    private float ctxMenuX;
    private float ctxMenuY;
    private float ctxMenuW = 216.0F;
    private float ctxMenuH = 0.0F;
    private final List<ContextMenuItem> ctxMenuItems = new ArrayList<>();

    // Top-Left Globe Long-Press -> Selective Per-Website Cookie Cleaner Modal State
    private static final long GLOBE_LONG_PRESS_MS = 450L;
    private boolean globePressActive = false;
    private long globePressStartMs = 0L;
    private boolean globeLongPressTriggered = false;

    private boolean currentKeyIsRepeat = false;

    private boolean closingCleanly = false;

    public JelloWebScreen() {
        super("JelloWeb");
        this.setListening(false);
        this.openTimestampMs = System.currentTimeMillis();
        this.lastFrameTimeNs = System.nanoTime();
        this.webManager = JelloWebManager.getInstance();
        this.maximizeProgress = this.webManager.isMaximized() ? 1.0F : 0.0F;
        ensureResizeCursorsCreated();
        this.webManager.onScreenOpened();
        this.rail = new BookmarkRail(webManager.getBookmarkManager());
        this.editor = new BookmarkEditor(webManager.getBookmarkManager(), rail);
        this.cookies = new CookiePanel(webManager);
        this.homeProgress = webManager.getActiveTab().isHomeView() ? 1 : 0;
        if (WebView2Host.isSupported()) WebView2Host.getInstance().setListener(createWebView2Listener());
        recomputeGeometry();
        RenderUtil2.blur();
    }

    private static void ensureResizeCursorsCreated() {
        if (resizeCursorsInitialized) {
            return;
        }
        resizeCursorsInitialized = true;
        try {
            cursorResizeEW = GLFW.glfwCreateStandardCursor(GLFW.GLFW_HRESIZE_CURSOR);
        } catch (Throwable ignored) {
        }
        try {
            cursorResizeNS = GLFW.glfwCreateStandardCursor(GLFW.GLFW_VRESIZE_CURSOR);
        } catch (Throwable ignored) {
        }
        try {
            cursorResizeNWSE = GLFW.glfwCreateStandardCursor(GLFW.GLFW_RESIZE_NWSE_CURSOR);
        } catch (Throwable ignored) {
        }
        try {
            cursorResizeNESW = GLFW.glfwCreateStandardCursor(GLFW.GLFW_RESIZE_NESW_CURSOR);
        } catch (Throwable ignored) {
        }
        if (cursorResizeEW == 0L) {
            cursorResizeEW = GuiManager.arrowCursor;
        }
        if (cursorResizeNS == 0L) {
            cursorResizeNS = GuiManager.arrowCursor;
        }
        if (cursorResizeNWSE == 0L) {
            cursorResizeNWSE = cursorResizeEW;
        }
        if (cursorResizeNESW == 0L) {
            cursorResizeNESW = cursorResizeEW;
        }
    }

    @Override
    public int getFPS() {
        return 60;
    }

    /**
     * Prevents {@code InvMove} from walking the player while typing in the address bar, bookmark modal,
     * or interacting with an active webpage / cloud game.
     */
    @Override
    public boolean method13227() {
        WebTab active = this.webManager.getActiveTab();
        boolean activeWebPageFocused = this.browserViewportFocused && active != null && !active.isHomeView();
        return this.addressInput.isFocused()
                || overlayOpen() || rail.pressed()
                || activeWebPageFocused
                || super.method13227();
    }

    @Override
    public JsonObject toConfigWithExtra(JsonObject config) {
        setWebPointerLock(false);
        rail.cancel();
        if (cookies.isOpen()) cookies.close();
        editor.close();
        resetCursorToArrow();
        if (!(MC.currentScreen instanceof com.mentalfrostbyte.jello.gui.impl.jello.ingame.holders.JelloWebHolder)) {
            nativeOwner = null;
            WebView2Host.getInstance().setVisible(false);
            RenderUtil2.resetShaders();
        }
        return super.toConfigWithExtra(config);
    }

    public boolean isWebPointerLocked() {
        return this.webPointerLocked;
    }

    public void setWebPointerLock(boolean lock) {
        long handle = MC.getMainWindow() != null ? MC.getMainWindow().getHandle() : 0L;
        if (lock && !this.webPointerLocked) {
            this.webPointerLocked = true;
            this.browserViewportFocused = true;
            this.virtualLockedMouseX = Math.max(16.0, this.vpW * 0.5);
            this.virtualLockedMouseY = Math.max(16.0, this.vpH * 0.5);
            this.lastRawCursorX = Double.NaN;
            this.lastRawCursorY = Double.NaN;
            if (handle != 0L) {
                GLFW.glfwSetInputMode(handle, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_DISABLED);
                if (GLFW.glfwRawMouseMotionSupported()) {
                    GLFW.glfwSetInputMode(handle, GLFW.GLFW_RAW_MOUSE_MOTION, GLFW.GLFW_TRUE);
                }
            }
        } else if (!lock && this.webPointerLocked) {
            this.webPointerLocked = false;
            this.lastRawCursorX = Double.NaN;
            this.lastRawCursorY = Double.NaN;
            if (handle != 0L) {
                if (GLFW.glfwRawMouseMotionSupported()) {
                    GLFW.glfwSetInputMode(handle, GLFW.GLFW_RAW_MOUSE_MOTION, GLFW.GLFW_FALSE);
                }
                GLFW.glfwSetInputMode(handle, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
                double centerX = this.vpX + this.vpW * 0.5;
                double centerY = this.vpY + this.vpH * 0.5;
                GLFW.glfwSetCursorPos(handle, centerX, centerY);
            }
            this.webManager.notifyPointerLockExitedToJs();
        }
    }

    public void onRawCursorMovedWhileLocked(double rawX, double rawY) {
        if (!this.webPointerLocked) {
            return;
        }
        if (Double.isNaN(this.lastRawCursorX) || Double.isNaN(this.lastRawCursorY)) {
            this.lastRawCursorX = rawX;
            this.lastRawCursorY = rawY;
            return;
        }
        double dx = rawX - this.lastRawCursorX;
        double dy = rawY - this.lastRawCursorY;
        this.lastRawCursorX = rawX;
        this.lastRawCursorY = rawY;
        if (dx == 0.0 && dy == 0.0) {
            return;
        }
        this.virtualLockedMouseX += dx;
        this.virtualLockedMouseY += dy;

        WebTab active = this.webManager.getActiveTab();
        LwjglCefBrowserOsr browser = (active != null && !active.isHomeView()) ? active.getBrowser() : null;
        if (browser != null) {
            int cx = Math.max(1, Math.round(this.vpW * 0.5F));
            int cy = Math.max(1, Math.round(this.vpH * 0.5F));
            this.webManager.dispatchLockedPointerMoveToJs(browser, dx, dy, cx, cy, this.heldMouseButtonsMask);
            this.webManager.pumpCefMessageLoopImmediate();
        }
    }

    private static double getPhysicalScale() {
        int winW = Math.max(1, MC.getMainWindow().getWidth());
        int winH = Math.max(1, MC.getMainWindow().getHeight());
        int fbW = Math.max(1, MC.getMainWindow().getFramebufferWidth());
        int fbH = Math.max(1, MC.getMainWindow().getFramebufferHeight());
        double sx = (double) fbW / (double) winW;
        double sy = (double) fbH / (double) winH;
        return Math.max(1.0, (sx + sy) * 0.5);
    }

    private static float snapToPhysicalPixel(float logicalCoord, double physScale) {
        return (float) (Math.round((double) logicalCoord * physScale) / physScale);
    }

    private float[] computeNormalBounds() {
        float screenW = (float) Math.max(320, this.widthA);
        float screenH = (float) Math.max(240, this.heightA);

        float w;
        float h;
        float x;
        float y;

        if (this.webManager.hasCustomBounds()) {
            w = Math.max(MIN_WINDOW_W, Math.min(screenW - 12.0F, this.webManager.getCustomW()));
            h = Math.max(MIN_WINDOW_H, Math.min(screenH - 12.0F, this.webManager.getCustomH()));
            x = this.webManager.getCustomX();
            y = this.webManager.getCustomY();
        } else {
            w = Math.max(MIN_WINDOW_W, Math.min(screenW - 32.0F, Math.round(screenW * 0.86F)));
            h = Math.max(MIN_WINDOW_H, Math.min(screenH - 28.0F, Math.round(screenH * 0.84F)));
            x = (screenW - w) * 0.5F;
            y = (screenH - h) * 0.5F;
        }

        // Keep at least 90px of top bar visible on screen so window can never be lost off-screen
        x = Math.max(90.0F - w, Math.min(screenW - 90.0F, x));
        y = Math.max(4.0F, Math.min(screenH - TOPBAR_H - 4.0F, y));
        return new float[]{x, y, w, h};
    }

    private float[] computeMaximizedBounds() {
        float screenW = (float) Math.max(320, this.widthA);
        float screenH = (float) Math.max(240, this.heightA);
        float maxW = Math.max(MIN_WINDOW_W, Math.min(screenW - 10.0F, Math.round(screenW * 0.965F)));
        float maxH = Math.max(MIN_WINDOW_H, Math.min(screenH - 10.0F, Math.round(screenH * 0.945F)));
        float maxX = (screenW - maxW) * 0.5F;
        float maxY = (screenH - maxH) * 0.5F;
        return new float[]{maxX, maxY, maxW, maxH};
    }

    private boolean overlayOpen() {
        return editor.isOpen() || cookies.isOpen() || webContextMenuOpen;
    }

    private int headerHeight() {
        return TOPBAR_H + (webManager.getTabs().size() > 1 ? WebTabs.HEIGHT : 0);
    }

    private void recomputeGeometry() {
        this.widthA = MC.getMainWindow().getWidth();
        this.heightA = MC.getMainWindow().getHeight();
        double physScale = getPhysicalScale();

        float[] norm = computeNormalBounds();
        float[] maxB = computeMaximizedBounds();

        float t = this.maximizeProgress;
        float rawX = norm[0] + (maxB[0] - norm[0]) * t;
        float rawY = norm[1] + (maxB[1] - norm[1]) * t;
        float rawW = norm[2] + (maxB[2] - norm[2]) * t;
        float rawH = norm[3] + (maxB[3] - norm[3]) * t;

        // Snap card & viewport edges to exact physical framebuffer pixel boundaries for 1:1 native texel sampling!
        this.cardX = snapToPhysicalPixel(rawX, physScale);
        this.cardY = snapToPhysicalPixel(rawY, physScale);
        float cardRight = snapToPhysicalPixel(rawX + rawW, physScale);
        float cardBottom = snapToPhysicalPixel(rawY + rawH, physScale);
        this.cardW = Math.max(MIN_WINDOW_W, cardRight - this.cardX);
        this.cardH = Math.max(MIN_WINDOW_H, cardBottom - this.cardY);

        this.vpX = snapToPhysicalPixel(this.cardX + SIDEBAR_W, physScale);
        this.vpY = snapToPhysicalPixel(this.cardY + headerHeight(), physScale);
        this.vpW = Math.max(64.0F, cardRight - this.vpX);
        this.vpH = Math.max(64.0F, cardBottom - this.vpY);

        // Right window controls: | — □ ×
        float rightCursor = this.cardX + this.cardW - 10.0F;
        this.winBtnY = this.cardY + (TOPBAR_H - this.winBtnH) * 0.5F;
        this.btnCloseX = rightCursor - this.winBtnW;
        this.btnMaxX = this.btnCloseX - 4.0F - this.winBtnW;
        this.btnMinX = this.btnMaxX - 4.0F - this.winBtnW;
        navBackX = vpX + 10;
        navFwdX = navBackX + 30;
        navReloadX = navFwdX + 30;
        navIconsY = cardY + 13;
        themeX = btnMinX - 56;
        cookiesX = themeX - 69;
        newTabBtnX = cookiesX - 33;
        newTabBtnY = navIconsY;
        float left = navReloadX + 40;
        float width = newTabBtnX - left - 16;
        float homeWidth = Math.min(460, vpW - 80);
        float home = homeProgress * homeProgress * (3 - 2 * homeProgress);
        addrBoxX = snapToPhysicalPixel(left + (vpX + (vpW - homeWidth) / 2 - left) * home, physScale);
        addrBoxY = snapToPhysicalPixel(cardY + 10 + (vpY + vpH * 0.48F - cardY - 10) * home, physScale);
        addrBoxW = snapToPhysicalPixel(width + (homeWidth - width) * home, physScale);
        tabs.layout(vpX + 6, cardY + TOPBAR_H, vpW - 12, webManager.getTabs().size(), webManager.getActiveTabIndex());
        rail.layout(cardX, cardY + TOPBAR_H, cardY + cardH);
    }

    /**
     * Computes the exact target logical viewport width & height that the card is heading toward (so maximize/restore
     * notifies Chromium on frame 0 instead of stretching the old small texture across 96% of the screen!).
     */
    private int[] computeTargetLogicalViewportSize() {
        double physScale = getPhysicalScale();
        float[] targetCard = this.webManager.isMaximized() ? computeMaximizedBounds() : computeNormalBounds();
        float cx = snapToPhysicalPixel(targetCard[0], physScale);
        float cy = snapToPhysicalPixel(targetCard[1], physScale);
        float cRight = snapToPhysicalPixel(targetCard[0] + targetCard[2], physScale);
        float cBottom = snapToPhysicalPixel(targetCard[1] + targetCard[3], physScale);
        float vx = snapToPhysicalPixel(cx + SIDEBAR_W, physScale);
        float vy = snapToPhysicalPixel(cy + headerHeight(), physScale);
        int vw = Math.max(64, Math.round(cRight - vx));
        int vh = Math.max(64, Math.round(cBottom - vy));
        return new int[]{vw, vh, Math.round(vx), Math.round(vy)};
    }

    @Override
    public void updatePanelDimensions(int mouseX, int mouseY) {
        super.updatePanelDimensions(mouseX, mouseY);
        this.setListening(false);

        int[] localMouse = toUnscaledCardSpace(mouseX, mouseY);
        int mx = localMouse[0];
        int my = localMouse[1];

        if (!MC.isGameFocused()) {
            heldMouseButtonsMask = 0;
            activeDragButton = -1;
            draggingWindowMove = false;
            activeResizeMask = EDGE_NONE;
            globePressActive = false;
            rail.cancel();
            addressInput.handleMouseRelease();
            editor.release();
            cookies.release();
            return;
        }
        if (rail.pressed()) {
            applyGlfwCursor(GuiManager.pointingHandCursor);
            return;
        }
        if (overlayOpen()) {
            boolean input = false;
            if (cookies.isOpen()) {
                cookies.drag(mx);
                input = cookies.overText(mx, my);
            } else if (editor.isOpen()) {
                editor.drag(mx);
                input = editor.overText(mx, my);
            }
            applyGlfwCursor(input ? GuiManager.iBeamCursor : GuiManager.arrowCursor);
            return;
        }
        if (addressInput.isFocused()) addressInput.handleMouseDrag(addrBoxX, addressInset(), ADDRESS_FONT, mx);

        // 1. Handle active window move drag
        if (this.draggingWindowMove) {
            float screenW = (float) Math.max(320, this.widthA);
            float screenH = (float) Math.max(240, this.heightA);
            float newX = this.dragStartCardX + (mx - this.dragStartMouseX);
            float newY = this.dragStartCardY + (my - this.dragStartMouseY);
            newX = Math.max(90.0F - this.dragStartCardW, Math.min(screenW - 90.0F, newX));
            newY = Math.max(4.0F, Math.min(screenH - TOPBAR_H - 4.0F, newY));
            this.webManager.setCustomBounds(newX, newY, this.dragStartCardW, this.dragStartCardH, false);
            recomputeGeometry();
            applyGlfwCursor(GuiManager.arrowCursor);
            return;
        }

        // 2. Handle active 8-direction window edge/corner resize drag
        if (this.activeResizeMask != EDGE_NONE) {
            float screenW = (float) Math.max(320, this.widthA);
            float screenH = (float) Math.max(240, this.heightA);
            float dx = mx - this.dragStartMouseX;
            float dy = my - this.dragStartMouseY;

            float left = this.dragStartCardX;
            float top = this.dragStartCardY;
            float right = this.dragStartCardX + this.dragStartCardW;
            float bottom = this.dragStartCardY + this.dragStartCardH;

            if ((this.activeResizeMask & EDGE_LEFT) != 0) {
                left = Math.max(4.0F, Math.min(right - MIN_WINDOW_W, left + dx));
            }
            if ((this.activeResizeMask & EDGE_RIGHT) != 0) {
                right = Math.min(screenW - 4.0F, Math.max(left + MIN_WINDOW_W, right + dx));
            }
            if ((this.activeResizeMask & EDGE_TOP) != 0) {
                top = Math.max(4.0F, Math.min(bottom - MIN_WINDOW_H, top + dy));
            }
            if ((this.activeResizeMask & EDGE_BOTTOM) != 0) {
                bottom = Math.min(screenH - 4.0F, Math.max(top + MIN_WINDOW_H, bottom + dy));
            }

            this.webManager.setCustomBounds(left, top, right - left, bottom - top, false);
            recomputeGeometry();
            applyGlfwCursor(cursorForResizeMask(this.activeResizeMask));
            return;
        }

        WebTab active = this.webManager.getActiveTab();
        LwjglCefBrowserOsr browser = (active != null && !active.isHomeView()) ? active.getBrowser() : null;

        if (this.webPointerLocked) {
            if (active == null || active.isHomeView() || browser == null) {
                setWebPointerLock(false);
            } else {
                return;
            }
        }

        int hoverResizeMask = webManager.isMaximized() ? EDGE_NONE : hitTestResizeEdges(mx, my);
        boolean overViewport = hoverResizeMask == EDGE_NONE && inside(mx, my, vpX, vpY, vpW, vpH);

        if (browser != null) {
            int bx = clampInt(Math.round(mx - this.vpX), 0, Math.max(1, Math.round(this.vpW) - 1));
            int by = clampInt(Math.round(my - this.vpY), 0, Math.max(1, Math.round(this.vpH) - 1));
            int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(MC.getMainWindow().getHandle(), this.heldMouseButtonsMask);

            if (this.activeDragButton >= 0 && this.heldMouseButtonsMask != 0) {
                int awtBtn = GlfwToAwtKeyMapper.glfwMouseButtonToAwt(this.activeDragButton);
                browser.injectMouseDragged(bx, by, awtBtn, mods);
            } else if (overViewport) {
                this.mouseInsideViewport = true;
                browser.injectMouseMoved(bx, by, mods);
            } else if (this.mouseInsideViewport) {
                this.mouseInsideViewport = false;
                browser.injectMouseExited(bx, by, mods);
            }
        } else {
            this.mouseInsideViewport = false;
        }

        updateCursorShape(mx, my, hoverResizeMask, overViewport, browser);
    }

    private static long cursorForResizeMask(int mask) {
        boolean l = (mask & EDGE_LEFT) != 0;
        boolean r = (mask & EDGE_RIGHT) != 0;
        boolean t = (mask & EDGE_TOP) != 0;
        boolean b = (mask & EDGE_BOTTOM) != 0;
        if ((l && t) || (r && b)) {
            return cursorResizeNWSE;
        }
        if ((r && t) || (l && b)) {
            return cursorResizeNESW;
        }
        if (l || r) {
            return cursorResizeEW;
        }
        if (t || b) {
            return cursorResizeNS;
        }
        return GuiManager.arrowCursor;
    }

    private int hitTestResizeEdges(int mx, int my) {
        float outer = RESIZE_BORDER_PX;
        float inner = 5.0F;
        if (mx < this.cardX - outer || mx > this.cardX + this.cardW + outer
                || my < this.cardY - outer || my > this.cardY + this.cardH + outer) {
            return EDGE_NONE;
        }

        // Larger 12px corner grab zone so diagonal corner resizing feels effortless
        float cornerZone = 13.0F;
        boolean nearLeft = mx >= this.cardX - outer && mx <= this.cardX + inner;
        boolean nearRight = mx >= this.cardX + this.cardW - inner && mx <= this.cardX + this.cardW + outer;
        boolean nearTop = my >= this.cardY - outer && my <= this.cardY + inner;
        boolean nearBottom = my >= this.cardY + this.cardH - inner && my <= this.cardY + this.cardH + outer;

        boolean cornerLeft = mx >= this.cardX - outer && mx <= this.cardX + cornerZone;
        boolean cornerRight = mx >= this.cardX + this.cardW - cornerZone && mx <= this.cardX + this.cardW + outer;
        boolean cornerTop = my >= this.cardY - outer && my <= this.cardY + cornerZone;
        boolean cornerBottom = my >= this.cardY + this.cardH - cornerZone && my <= this.cardY + this.cardH + outer;

        if ((nearLeft && cornerTop) || (cornerLeft && nearTop)) {
            return EDGE_LEFT | EDGE_TOP;
        }
        if ((nearRight && cornerTop) || (cornerRight && nearTop)) {
            return EDGE_RIGHT | EDGE_TOP;
        }
        if ((nearLeft && cornerBottom) || (cornerLeft && nearBottom)) {
            return EDGE_LEFT | EDGE_BOTTOM;
        }
        if ((nearRight && cornerBottom) || (cornerRight && nearBottom)) {
            return EDGE_RIGHT | EDGE_BOTTOM;
        }

        // Avoid stealing clicks from the close '×' button or '+' bookmark icon inside the card interior
        int mask = EDGE_NONE;
        if (nearLeft) mask |= EDGE_LEFT;
        if (nearRight) mask |= EDGE_RIGHT;
        if (nearTop) mask |= EDGE_TOP;
        if (nearBottom) mask |= EDGE_BOTTOM;
        return mask;
    }

    private void updateCursorShape(int mx, int my, int hoverResizeMask, boolean overViewport, LwjglCefBrowserOsr browser) {
        long desired = GuiManager.arrowCursor;

        if (hoverResizeMask != EDGE_NONE) desired = cursorForResizeMask(hoverResizeMask);
        else if (inside(mx, my, addrBoxX, addrBoxY, addrBoxW, ADDRESS_HEIGHT)) desired = GuiManager.iBeamCursor;
        else if (isOverInteractiveChrome(mx, my) || homeHit(mx, my) >= 0) desired = GuiManager.pointingHandCursor;
        else if (overViewport && browser != null) {
            if (browser.getCursorType() == Cursor.HAND_CURSOR) desired = GuiManager.pointingHandCursor;
            if (browser.getCursorType() == Cursor.TEXT_CURSOR) desired = GuiManager.iBeamCursor;
        }
        applyGlfwCursor(desired);
    }

    private boolean isOverInteractiveChrome(int mx, int my) {
        return inside(mx, my, cardX, cardY, SIDEBAR_W, TOPBAR_H) || rail.footer(mx, my) || rail.hit(mx, my) >= 0
                || tabs.contains(mx, my) || inside(mx, my, navBackX, navIconsY, 88, 28)
                || inside(mx, my, newTabBtnX, newTabBtnY, btnCloseX + winBtnW - newTabBtnX, 28);
    }

    private void applyGlfwCursor(long cursorHandle) {
        if (cursorHandle != 0L && cursorHandle != this.currentAppliedCursor) {
            this.currentAppliedCursor = cursorHandle;
            GLFW.glfwSetCursor(MC.getMainWindow().getHandle(), cursorHandle);
        }
    }

    private void resetCursorToArrow() {
        if (GuiManager.arrowCursor != 0L) {
            this.currentAppliedCursor = GuiManager.arrowCursor;
            GLFW.glfwSetCursor(MC.getMainWindow().getHandle(), GuiManager.arrowCursor);
        }
    }

    private int[] toUnscaledCardSpace(int rawX, int rawY) {
        float sx = this.method13273();
        float sy = this.method13275();
        if (Math.abs(sx - 1.0F) < 0.0005F && Math.abs(sy - 1.0F) < 0.0005F) {
            return new int[]{rawX, rawY};
        }
        float cx = (float) this.widthA * 0.5F;
        float cy = (float) this.heightA * 0.5F;
        int ux = Math.round(cx + ((float) rawX - cx) / Math.max(0.1F, sx));
        int uy = Math.round(cy + ((float) rawY - cy) / Math.max(0.1F, sy));
        return new int[]{ux, uy};
    }

    @Override
    public void draw(float partialTicks) {
        long nowNs = System.nanoTime();
        float dt = Math.min(0.1F, Math.max(0.001F, (float) (nowNs - this.lastFrameTimeNs) / 1_000_000_000.0F));
        this.lastFrameTimeNs = nowNs;

        // Snappy ~95ms maximize / restore transition
        float targetMax = this.webManager.isMaximized() ? 1.0F : 0.0F;
        if (Math.abs(this.maximizeProgress - targetMax) > 0.001F) {
            float speed = 1.0F - (float) Math.pow(0.000015, dt);
            this.maximizeProgress += (targetMax - this.maximizeProgress) * speed;
            if (Math.abs(this.maximizeProgress - targetMax) <= 0.003F) {
                this.maximizeProgress = targetMax;
            }
        }

        WebTab activeTab = webManager.getActiveTab();
        homeProgress = Math.max(0, Math.min(1, homeProgress + (activeTab.isHomeView() ? dt : -dt) / 0.22F));
        addressFocus = approach(addressFocus, addressInput.isFocused() ? 1 : 0, dt);
        style = isDark() ? WebStyle.DARK : WebStyle.LIGHT;
        recomputeGeometry();
        editor.layout(vpX, cardY, cardY + cardH, dt);
        cookies.layout(cardX, cardY, cardW, cardH, dt);
        if (lastSyncedTabId != activeTab.id || !addressInput.isFocused()) {
            String effectiveUrl = activeTab.getEffectiveUrl();
            if (lastSyncedTabId != activeTab.id || !effectiveUrl.equals(lastSyncedAddressUrl)) {
                addressInput.setText(effectiveUrl);
                lastSyncedTabId = activeTab.id;
                lastSyncedAddressUrl = effectiveUrl;
            }
        }

        // Tick JCEF render-thread tasks & resize active browser at full HiDPI physical deviceScale!
        // During maximize/restore animation, immediately request the final target size so Chromium paints the crisp
        // high-res buffer right away; during live user edge-resizing, throttle resizeViewport calls to 35ms (28 Hz).
        double physScale = getPhysicalScale();
        long nowMs = System.currentTimeMillis();
        if (this.activeResizeMask != EDGE_NONE) {
            if (nowMs - this.lastLiveResizeNotifyMs >= 35L) {
                this.lastLiveResizeNotifyMs = nowMs;
                this.webManager.tickOnRenderThread(
                        Math.round(this.vpW),
                        Math.round(this.vpH),
                        physScale,
                        Math.round(this.vpX),
                        Math.round(this.vpY)
                );
            }
        } else {
            int[] targetVp = computeTargetLogicalViewportSize();
            this.webManager.tickOnRenderThread(
                    targetVp[0],
                    targetVp[1],
                    physScale,
                    targetVp[2],
                    targetVp[3]
            );
        }

        long openMs = Math.max(0L, nowMs - openTimestampMs);
        float openElapsed = Math.min(1, openMs / 200F);
        // 原生子窗口不受 GL 矩阵影响。恢复网页时保持两层坐标一致。
        float currentScale = openElapsed >= 1 || !activeTab.isHomeView() ? 1 :
                0.8F + EasingFunctions.easeOutBack(openElapsed, 0, 1, 1) * 0.2F;
        syncWebView2Overlay();
        this.method13279(currentScale, currentScale);

        float backdropAlpha = 0.25F * openElapsed;
        RenderUtil.drawRoundedRect(
                (float) this.xA,
                (float) this.yA,
                (float) (this.xA + this.widthA),
                (float) (this.yA + this.heightA),
                RenderUtil2.applyAlpha(ClientColors.DEEP_TEAL.getColor(), backdropAlpha)
        );

        boolean pushedScaleMatrix = Math.abs(currentScale - 1.0F) > 0.0001F;
        if (pushedScaleMatrix) {
            GL11.glPushMatrix();
            float cx = (float) this.xA + (float) this.widthA * 0.5F;
            float cy = (float) this.yA + (float) this.heightA * 0.5F;
            GL11.glTranslatef(cx, cy, 0.0F);
            GL11.glScalef(currentScale, currentScale, 1.0F);
            GL11.glTranslatef(-cx, -cy, 0.0F);
        }

        try {
            int[] localMouse = toUnscaledCardSpace(
                    Client.getInstance().guiManager.field41354[0],
                    Client.getInstance().guiManager.field41354[1]
            );
            int mx = localMouse[0];
            int my = localMouse[1];

            // Check top-left Globe long-press (450ms hold opens Cookie Cleaner!)
            if (this.globePressActive && !this.globeLongPressTriggered) {
                if (!isInside(mx, my, this.cardX, this.cardY, SIDEBAR_W, TOPBAR_H)) {
                    this.globePressActive = false;
                } else if (nowMs - this.globePressStartMs >= GLOBE_LONG_PRESS_MS) {
                    this.globeLongPressTriggered = true;
                    this.globePressActive = false;
                    openCookieCleanerModal();
                }
            }

            JelloWebManager.WebContextMenuRequest pendingCtx = webManager.pollContextMenuRequest();
            if (pendingCtx != null && !overlayOpen() && !webPointerLocked && !rail.pressed()) openWebContextMenu(pendingCtx);
            Boolean lock = webManager.pollPointerLockRequest();
            if (lock != null && (!lock || !overlayOpen() && !rail.pressed() && !addressInput.isFocused())) setWebPointerLock(lock);
            boolean blocked = overlayOpen() || webPointerLocked;
            drawWindowShell(openElapsed, currentScale, blocked ? -100000 : mx, blocked ? -100000 : my, dt);
            if (webContextMenuOpen) drawWebContextMenu(currentScale, mx, my);
            if (editor.isOpen() || cookies.isOpen()) {
                WebTextureShader.drawRoundedRect(cardX, cardY, cardW, cardH, WINDOW_RADIUS,
                        cookies.isOpen() ? 0x72010101 : 0x23010101);
                if (editor.isOpen()) editor.draw(style, mx, my, currentScale);
                else cookies.draw(style, mx, my, currentScale);
            }
        } finally {
            if (pushedScaleMatrix) {
                GL11.glPopMatrix();
            }
        }

        super.draw(partialTicks);
    }

    private boolean isDark() { return webManager.isDarkMode(); }

    private void drawWindowShell(float elapsed, float scale, int mx, int my, float dt) {
        RenderUtil.drawRoundedRect(cardX + 7, cardY + 7, cardW - 14, cardH - 14, 20, elapsed * 0.9F);
        float opacity = Client.getInstance().guiManager.getGuiBlur() ? 0.88F : 0.95F;
        WebTextureShader.drawRoundedRect(cardX, cardY, cardW, cardH, WINDOW_RADIUS,
                RenderUtil2.applyAlpha(style.paper, isDark() ? 0.96F : opacity));
        WebTextureShader.drawRoundedRect4(vpX, vpY, vpW, vpH, 0, 0, WINDOW_RADIUS, 0, style.paper);
        drawMainViewport(scale, mx, my);
        RenderUtil.drawRect2(vpX - 1, cardY, 1, cardH, style.line);
        RenderUtil.drawRect2(vpX, vpY - 1, vpW, 1, style.line);
        WebTab active = webManager.getActiveTab();
        rail.draw(style, active.getEffectiveUrl(), mx, my, dt, scale);
        tabs.draw(style, webManager, mx, my, dt, scale);
        drawToolbar(active, mx, my, scale, dt);
        if (active.isLoading() && !active.isHomeView()) {
            float progress = Math.max(0.08F, Math.min(1, active.getLoadingProgress()));
            RenderUtil.drawRect2(vpX, vpY - 2, vpW * progress, 2, WebStyle.SELECTED);
        }
    }

    private int tool(int index, float x, float w, boolean enabled, int mx, int my, float dt) {
        float p = approach(hoverProgress[index], enabled && inside(mx, my, x, navIconsY, w, 28) ? 1 : 0, dt);
        hoverProgress[index] = p;
        if (index == 9) {
            if (p > 0.001F) WebTextureShader.drawRoundedRect(x, navIconsY, w, 28, 4, RenderUtil2.applyAlpha(COL_DANGER_RED, p));
            if (p > 0.5F) return 0xFFFEFEFE;
        } else style.hover(x, navIconsY, w, 28, p);
        return enabled ? RenderUtil2.applyAlpha(style.ink, 0.65F + p * 0.35F) : style.line;
    }

    private void drawToolbar(WebTab tab, int mx, int my, float scale, float dt) {
        float y = navIconsY;
        boolean overHome = inside(mx, my, cardX, cardY, SIDEBAR_W, TOPBAR_H);
        int globe = tool(0, cardX + 12, 34, true, mx, my, dt);
        JelloWebIcons.drawGlobe(cardX + 17, y + 2, 24, tab.isHomeView() ? style.action : globe);
        if (globePressActive) {
            float pct = Math.min(1, (System.currentTimeMillis() - globePressStartMs) / (float) GLOBE_LONG_PRESS_MS);
            RenderUtil.drawRect2(cardX + 13, y + 30, 32 * pct, 2, SELECTED);
        }
        JelloWebIcons.drawBack(navBackX + 4, y + 4, 20, tool(1, navBackX, 28, tab.canGoBack(), mx, my, dt));
        JelloWebIcons.drawForward(navFwdX + 4, y + 4, 20, tool(2, navFwdX, 28, tab.canGoForward(), mx, my, dt));
        int reload = tool(3, navReloadX, 28, !tab.isHomeView(), mx, my, dt);
        if (tab.isLoading() && !tab.isHomeView()) JelloWebIcons.drawStop(navReloadX + 4, y + 4, 20, reload);
        else JelloWebIcons.drawReload(navReloadX + 4, y + 4, 20, reload);
        JelloWebIcons.drawPlus(newTabBtnX + 3, y + 3, 22, tool(4, newTabBtnX, 28, true, mx, my, dt));
        text("Cookies", cookiesX + 6, y + 7, 14, tool(5, cookiesX, 66, true, mx, my, dt), scale);
        text(isDark() ? "Light" : "Dark", themeX + 7, y + 7, 14, tool(6, themeX, 48, true, mx, my, dt), scale);
        RenderUtil.drawRect2(btnMinX - 5, y + 5, 1, 18, style.line);
        JelloWebIcons.drawMinimize(btnMinX + 6, y + 5, 18, tool(7, btnMinX, winBtnW, true, mx, my, dt));
        JelloWebIcons.drawMaximize(btnMaxX + 6, y + 5, 18, webManager.isMaximized(), tool(8, btnMaxX, winBtnW, true, mx, my, dt));
        JelloWebIcons.drawWindowClose(btnCloseX + 6, y + 5, 18, tool(9, btnCloseX, winBtnW, true, mx, my, dt));

        String hint = rail.hint();
        if (overHome) hint = "Home";
        if (rail.footer(mx, my) && !rail.pressed()) hint = rail.canUndo() ? "Restore bookmark" : "Add bookmark   Ctrl+D";
        boolean zoom = !tab.isHomeView() && System.currentTimeMillis() - zoomHudTimestampMs < 1200;
        if (zoom) hint = zoomHudPercent + "%";
        boolean showHint = !hint.isEmpty() && (!addressInput.isFocused() || homeProgress == 1);
        if (showHint) {
            // WebView2 会盖住视口上的 GL 文字，提示只使用导航栏内的空位。
            float start = navReloadX + 40;
            text(fit(hint, 14, newTabBtnX - start - 16), start, y + 7, 14, style.secondary, scale);
        }
        if (!showHint || homeProgress > 0.99F) {
            if (homeProgress > 0) {
                RenderUtil.drawImage(addrBoxX, addrBoxY + 8, 18, 18, Resources.searchPNG,
                        RenderUtil2.applyAlpha(style.ink, homeProgress * 0.52F), false);
            }
            float inset = addressInset();
            addressInput.drawContent(addrBoxX, addrBoxY, addrBoxW, ADDRESS_HEIGHT, inset, ADDRESS_PAD, ADDRESS_FONT, style.ink, style.secondary, scale);
            RenderUtil.drawRect2(addrBoxX, addrBoxY + ADDRESS_HEIGHT, addrBoxW, 1, style.line);
            if (addressFocus > 0) {
                float w = addrBoxW * addressFocus;
                RenderUtil.drawRect2(addrBoxX + (addrBoxW - w) / 2, addrBoxY + ADDRESS_HEIGHT - 1, w, 2, SELECTED);
            }
        }
    }

    private float addressInset() { return ADDRESS_PAD + Math.round(20 * homeProgress); }

    private int homeCount() {
        return Math.min(Math.min(5, (int) ((vpW - 32) / 90)), webManager.getBookmarkManager().getBookmarks().size());
    }

    private float homeStart() { return vpX + vpW / 2 - homeCount() * 45; }
    private float homeRowY() { return vpY + vpH * 0.48F + 54; }

    private int homeHit(int mx, int my) {
        if (!webManager.getActiveTab().isHomeView() || homeProgress < 1 || !inside(mx, my, homeStart(), homeRowY(), homeCount() * 90, 64)) return -1;
        return (int) ((mx - homeStart()) / 90);
    }

    private void drawHome(float scale, int mx, int my) {
        float mid = vpX + vpW / 2;
        float titleY = vpY + vpH * 0.48F - 76;
        int titleColor = RenderUtil2.applyAlpha(style.ink, 0.8F * homeProgress);
        float jello = ResourceRegistry.JelloLightFont40.getWidth("Jello");
        float web = ResourceRegistry.JelloLightFont25.getWidth("Web");
        float start = mid - (jello + 9 + web) / 2;
        RenderUtil.drawString(ResourceRegistry.JelloLightFont40, start, titleY, "Jello", titleColor);
        RenderUtil.drawString(ResourceRegistry.JelloLightFont25, start + jello + 9, titleY + 15, "Web", titleColor);
        if (homeProgress < 1) return;
        BookmarkManager bm = webManager.getBookmarkManager();
        float y = homeRowY();
        int hover = homeHit(mx, my);
        for (int i = 0; i < homeCount(); i++) {
            BookmarkManager.BookmarkEntry item = bm.getBookmarks().get(i);
            float cx = homeStart() + 45 + i * 90;
            if (i == hover) style.hover(cx - 43, y, 86, 64, 1);
            siteIcon(bm.pollFaviconTextureOnRenderThread(item.url), item.monogram, item.accentColor, cx - 14, y + 7, 28, scale);
            String title = fit(item.title, 13, 82);
            text(title, cx - WebStyle.width(title, 13) / 2, y + 43, 13, style.secondary, scale);
        }
    }

    private void drawMainViewport(float renderScale, int mx, int my) {
        WebTab activeTab = this.webManager.getActiveTab();
        if (activeTab == null || activeTab.isHomeView() || homeProgress > 0) {
            drawHome(renderScale, mx, my);
            return;
        }
        if (WebView2Host.isSupported() && WebView2Host.getInstance().isAvailable()) return;

        JelloWebManager.CefInitState initState = this.webManager.getInitState();
        if (initState == JelloWebManager.CefInitState.FAILED) {
            drawCefFailedView(renderScale, mx, my);
            return;
        }
        if (initState != JelloWebManager.CefInitState.READY) {
            drawCefInitializingView(renderScale);
            return;
        }

        LwjglCefBrowserOsr browser = activeTab.getBrowser();
        if (browser == null) {
            drawCefInitializingView(renderScale);
            return;
        }

        int texId = browser.uploadPendingTexture();
        if (texId <= 0) {
            drawPageLoadingPlaceholder(activeTab, renderScale);
            return;
        }

        // Prevent blurry texture stretching during maximize/restore/edge-resize frames!
        // Draw the uploaded texture at its exact 1:1 native physical-pixel scale clipped inside [vpX, vpY, vpW, vpH]
        // while Chromium's async onPaint catches up within ~1-2 frames!
        double physScale = getPhysicalScale();
        float texLogicalW = (float) ((double) browser.getGlTexWidth() / physScale);
        float texLogicalH = (float) ((double) browser.getGlTexHeight() / physScale);

        // 容差不得吃掉整列纹理，否则双线性采样会把文字拉糊。
        boolean exactMatch = Math.abs(texLogicalW - vpW) * physScale < 0.01F
                && Math.abs(texLogicalH - vpH) * physScale < 0.01F;
        if (exactMatch) {
            WebTextureShader.drawBrowserViewportTexture(
                    texId,
                    this.vpX,
                    this.vpY,
                    this.vpW,
                    this.vpH,
                    WINDOW_RADIUS,
                    1.0F
            );
        } else {
            float drawW = Math.min(this.vpW, texLogicalW);
            float drawH = Math.min(this.vpH, texLogicalH);
            float uMax = Math.min(1.0F, drawW / Math.max(1.0F, texLogicalW));
            float vMax = Math.min(1.0F, drawH / Math.max(1.0F, texLogicalH));
            WebTextureShader.drawClippedTexture4(
                    texId,
                    this.vpX, this.vpY, this.vpW, this.vpH,
                    0.0F, 0.0F, WINDOW_RADIUS, 0.0F,
                    this.vpX, this.vpY, drawW, drawH,
                    0.0F, 0.0F, uMax, vMax,
                    1.0F, 1.0F, 1.0F, 1.0F,
                    true
            );
        }

        // Composite HTML <select> dropdown popup overlay if active (popup coords from CEF are in logical view pixels)
        if (browser.isPopupVisible()) {
            Rectangle pop = browser.getPopupBoundsSnapshot();
            int popTex = browser.getGlPopupTextureId();
            if (popTex > 0 && pop.width > 0 && pop.height > 0) {
                WebTextureShader.drawClippedTexture4(
                        popTex,
                        this.vpX, this.vpY, this.vpW, this.vpH,
                        0.0F, 0.0F, WINDOW_RADIUS, 0.0F,
                        this.vpX + pop.x,
                        this.vpY + pop.y,
                        pop.width,
                        pop.height,
                        0.0F, 0.0F, 1.0F, 1.0F,
                        1.0F, 1.0F, 1.0F, 1.0F,
                        true
                );
            }
        }
    }

    private void drawCefInitializingView(float renderScale) {
        float centerX = this.vpX + this.vpW * 0.5F;
        float centerY = this.vpY + this.vpH * 0.5F;

        String title = "Jello Web";
        float titleW = SkijaFontRenderer.getHarmonyTextWidth(title, 32.0F, SkijaFontRenderer.FontWeight.LIGHT);
        SkijaFontRenderer.drawHarmonyText(
                title,
                centerX - titleW * 0.5F,
                centerY - 52.0F,
                32.0F,
                style.ink,
                SkijaFontRenderer.FontWeight.LIGHT,
                renderScale
        );

        float barW = Math.min(320.0F, this.vpW - 80.0F);
        float barH = 6.0F;
        float barX = centerX - barW * 0.5F;
        float barY = centerY + 2.0F;

        WebTextureShader.drawRoundedRect(barX, barY, barW, barH, 3.0F, style.line);
        float progress = Math.max(0.06F, Math.min(1.0F, this.webManager.getProgressFraction()));
        WebTextureShader.drawRoundedRect(barX, barY, barW * progress, barH, 3.0F, WebStyle.SELECTED);

        String status = this.webManager.getStatusMessage();
        float stW = SkijaFontRenderer.getHarmonyTextWidth(status, 12.5F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(
                status,
                centerX - stW * 0.5F,
                barY + 16.0F,
                12.5F,
                style.secondary,
                SkijaFontRenderer.FontWeight.REGULAR,
                renderScale
        );
    }

    private void drawCefFailedView(float renderScale, int mx, int my) {
        float centerX = this.vpX + this.vpW * 0.5F;
        float centerY = this.vpY + this.vpH * 0.5F;

        String errTitle = "Unable to start Chromium runtime";
        float tw = SkijaFontRenderer.getHarmonyTextWidth(errTitle, 18.0F, SkijaFontRenderer.FontWeight.MEDIUM);
        SkijaFontRenderer.drawHarmonyText(errTitle, centerX - tw * 0.5F, centerY - 38.0F, 18.0F, style.ink, SkijaFontRenderer.FontWeight.MEDIUM, renderScale);

        String detail = this.webManager.getErrorMessage() != null ? this.webManager.getErrorMessage() : "Check network connection or jcef-bundle permissions.";
        String clipped = WebStyle.fit(detail, 12.0F, this.vpW - 80.0F);
        float dw = SkijaFontRenderer.getHarmonyTextWidth(clipped, 12.0F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(clipped, centerX - dw * 0.5F, centerY - 10.0F, 12.0F, style.secondary, SkijaFontRenderer.FontWeight.REGULAR, renderScale);

        float btnW = 96.0F;
        float btnH = 30.0F;
        float btnX = centerX - btnW * 0.5F;
        float btnY = centerY + 18.0F;
        boolean hover = !overlayOpen() && isInside(mx, my, btnX, btnY, btnW, btnH);
        WebTextureShader.drawRoundedRect(btnX, btnY, btnW, btnH, 8.0F, hover ? 0xFF29B8FF : SELECTED);
        String retry = "Retry";
        float rw = SkijaFontRenderer.getHarmonyTextWidth(retry, 12.5F, SkijaFontRenderer.FontWeight.MEDIUM);
        SkijaFontRenderer.drawHarmonyText(retry, centerX - rw * 0.5F, btnY + 8.0F, 12.5F, 0xFFFFFFFF, SkijaFontRenderer.FontWeight.MEDIUM, renderScale);
    }

    private void drawPageLoadingPlaceholder(WebTab tab, float renderScale) {
        float centerX = this.vpX + this.vpW * 0.5F;
        float centerY = this.vpY + this.vpH * 0.5F;
        String msg = "Loading " + BookmarkManager.extractHost(tab.getEffectiveUrl()) + "...";
        float mw = SkijaFontRenderer.getHarmonyTextWidth(msg, 13.5F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(msg, centerX - mw * 0.5F, centerY - 7.0F, 13.5F, style.secondary, SkijaFontRenderer.FontWeight.REGULAR, renderScale);
    }

    private void leavePage() {
        browserViewportFocused = false;
        webView2FocusedUrl = "";
        WebTab tab = webManager.getActiveTab();
        if (tab.getBrowser() != null) tab.getBrowser().setFocus(false);
        if (WebView2Host.isSupported()) WebView2Host.getInstance().refocusParent();
    }

    private void restoreAddress() {
        addressInput.setFocused(false, false);
        WebTab tab = webManager.getActiveTab();
        lastSyncedTabId = tab.id;
        lastSyncedAddressUrl = tab.getEffectiveUrl();
        addressInput.setText(lastSyncedAddressUrl);
    }

    private void focusAddress() {
        leavePage();
        addressInput.setFocused(true, true);
        addressInput.selectAll();
    }

    private void openTab(boolean restore) {
        restoreAddress();
        if (restore && webManager.reopenLastClosedTab()) {
            browserViewportFocused = true;
            return;
        }
        webManager.createNewTab(null, true);
        restoreAddress();
        focusAddress();
    }

    private void cycleTab(boolean backwards) {
        int count = webManager.getTabs().size();
        if (count < 2) return;
        addressInput.setFocused(false, false);
        webManager.setActiveTabIndex(Math.floorMod(webManager.getActiveTabIndex() + (backwards ? -1 : 1), count));
        browserViewportFocused = !webManager.getActiveTab().isHomeView();
        restoreAddress();
    }

    private void navigate(String address) {
        if (!address.isBlank()) {
            WebTab tab = webManager.getActiveTab();
            nativeOwner = tab;
            tab.navigate(address, webManager);
            if (tab.getBrowser() != null) tab.getBrowser().setFocus(true);
        }
        restoreAddress();
        browserViewportFocused = !webManager.getActiveTab().isHomeView();
    }

    private void openAddBookmarkModal() {
        leavePage();
        restoreAddress();
        editor.open(-1, webManager.getActiveTab());
        editor.layout(vpX, cardY, cardY + cardH, 0);
    }

    private void openCookieCleanerModal() {
        leavePage();
        restoreAddress();
        cookies.open();
        cookies.layout(cardX, cardY, cardW, cardH, 0);
    }

    @Override
    public boolean onClick(int rawMouseX, int rawMouseY, int mouseButton) {
        recomputeGeometry();
        int[] localMouse = toUnscaledCardSpace(rawMouseX, rawMouseY);
        int mx = localMouse[0];
        int my = localMouse[1];

        boolean left = mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT;
        boolean middle = mouseButton == GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
        if (cookies.isOpen()) {
            if (left) cookies.click(mx, my);
            return true;
        }
        if (editor.isOpen()) {
            if (left) editor.click(mx, my);
            return true;
        }
        if (rail.pressed()) return true;
        // 1b. Webpage Right-Click Context Menu Active
        if (this.webContextMenuOpen) {
            if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT && isInside(mx, my, this.ctxMenuX, this.ctxMenuY, this.ctxMenuW, this.ctxMenuH)) {
                handleWebContextMenuClick(mx, my);
                return true;
            }
            this.webContextMenuOpen = false;
            if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                return true;
            }
        }

        // Mouse Back / Forward side buttons (buttons 3 and 4)
        WebTab activeTab = this.webManager.getActiveTab();
        if (mouseButton == 3 && activeTab != null) {
            activeTab.goBack();
            return true;
        }
        if (mouseButton == 4 && activeTab != null) {
            activeTab.goForward();
            return true;
        }

        // 2.5 While cloud-game 3D pointer lock is active, forward all mouse clicks straight to viewport center!
        if (this.webPointerLocked) {
            if (activeTab != null && !activeTab.isHomeView()) {
                LwjglCefBrowserOsr browser = activeTab.getBrowser();
                if (browser != null) {
                    int awtBtn = GlfwToAwtKeyMapper.glfwMouseButtonToAwt(mouseButton);
                    if (awtBtn != java.awt.event.MouseEvent.NOBUTTON) {
                        int downMask = GlfwToAwtKeyMapper.glfwMouseButtonDownMask(mouseButton);
                        this.heldMouseButtonsMask |= downMask;
                        this.activeDragButton = mouseButton;
                        int cx = Math.max(1, Math.round(this.vpW * 0.5F));
                        int cy = Math.max(1, Math.round(this.vpH * 0.5F));
                        int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(MC.getMainWindow().getHandle(), this.heldMouseButtonsMask);
                        browser.injectMousePressed(cx, cy, awtBtn, 1, mods);
                        this.webManager.pumpCefMessageLoopImmediate();
                    }
                }
            }
            return true;
        }

        if (left && inside(mx, my, addrBoxX, addrBoxY, addrBoxW, ADDRESS_HEIGHT)) {
            leavePage();
            addressInput.handleMouseClick(addrBoxX, addrBoxY, addrBoxW, ADDRESS_HEIGHT, mx, my, addressInset(), ADDRESS_FONT);
            return true;
        }
        if (addressInput.isFocused()) restoreAddress();
        // 2. Window Edge / Corner Resize Grab (when not maximized and left mouse button pressed on 7px border)
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT && !this.webManager.isMaximized()) {
            int resizeMask = hitTestResizeEdges(mx, my);
            // Don't hijack the top-right close button or bottom-left '+' button interior, only actual outer edges/corners
            boolean overWinControls = isInside(mx, my, this.btnMinX, this.winBtnY, (this.btnCloseX + this.winBtnW) - this.btnMinX, this.winBtnH);
            boolean overPlusBtn = rail.footer(mx, my);
            boolean overGlobeBtn = isInside(mx, my, this.cardX + 8.0F, this.cardY + 6.0F, SIDEBAR_W - 16.0F, TOPBAR_H - 12.0F);
            if (resizeMask != EDGE_NONE && !overWinControls && !overPlusBtn && !overGlobeBtn) {
                this.browserViewportFocused = false;
                this.activeResizeMask = resizeMask;
                this.dragStartMouseX = mx;
                this.dragStartMouseY = my;
                this.dragStartCardX = this.cardX;
                this.dragStartCardY = this.cardY;
                this.dragStartCardW = this.cardW;
                this.dragStartCardH = this.cardH;
                this.lastLiveResizeNotifyMs = System.currentTimeMillis();
                return true;
            }
        }

        if (inside(mx, my, vpX, vpY, vpW, vpH) && (activeTab.isHomeView() || homeProgress > 0)) {
            int shortcut = homeHit(mx, my);
            if (shortcut >= 0) {
                BookmarkManager.BookmarkEntry item = webManager.getBookmarkManager().getBookmarks().get(shortcut);
                if (left) navigate(item.url);
                else if (middle) webManager.createNewTab(item.url, false);
                else if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                    rail.reveal(shortcut);
                    editor.open(shortcut, activeTab);
                }
            }
            return true;
        }
        // 3. Click inside Live Browser Viewport
        if (isInside(mx, my, this.vpX, this.vpY, this.vpW, this.vpH)) {
            this.browserViewportFocused = true;
            if (activeTab != null && !activeTab.isHomeView()) {
                if (this.webManager.getInitState() == JelloWebManager.CefInitState.FAILED) {
                    float centerX = this.vpX + this.vpW * 0.5F;
                    float centerY = this.vpY + this.vpH * 0.5F;
                    if (isInside(mx, my, centerX - 48.0F, centerY + 18.0F, 96.0F, 30.0F)) {
                        this.webManager.retryInitialization();
                    }
                    return true;
                }
                LwjglCefBrowserOsr browser = activeTab.getBrowser();
                if (browser != null) {
                    browser.setFocus(true);
                    int awtBtn = GlfwToAwtKeyMapper.glfwMouseButtonToAwt(mouseButton);
                    if (awtBtn != java.awt.event.MouseEvent.NOBUTTON) {
                        int downMask = GlfwToAwtKeyMapper.glfwMouseButtonDownMask(mouseButton);
                        this.heldMouseButtonsMask |= downMask;
                        this.activeDragButton = mouseButton;

                        long now = System.currentTimeMillis();
                        if (now - this.lastClickTimeMs <= 380L
                                && Math.abs(mx - this.lastClickX) <= 6
                                && Math.abs(my - this.lastClickY) <= 6) {
                            this.clickStreak = (this.clickStreak % 3) + 1;
                        } else {
                            this.clickStreak = 1;
                        }
                        this.lastClickTimeMs = now;
                        this.lastClickX = mx;
                        this.lastClickY = my;

                        int bx = clampInt(Math.round(mx - this.vpX), 0, Math.max(1, Math.round(this.vpW) - 1));
                        int by = clampInt(Math.round(my - this.vpY), 0, Math.max(1, Math.round(this.vpH) - 1));
                        int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(MC.getMainWindow().getHandle(), this.heldMouseButtonsMask);
                        browser.injectMousePressed(bx, by, awtBtn, this.clickStreak, mods);
                        this.webManager.pumpCefMessageLoopImmediate();
                    }
                }
            }
            return true;
        }

        leavePage();
        // 4. Left Sidebar: Top-Left Globe (Short Left-click = Home, Long-press Left = Cookie Cleaner, Right-click = Toggle Dark/Light Mode!)
        if (isInside(mx, my, this.cardX, this.cardY, SIDEBAR_W, TOPBAR_H)) {
            if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                this.webManager.setDarkMode(!this.webManager.isDarkMode());
                return true;
            }
            if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                this.globePressActive = true;
                this.globePressStartMs = System.currentTimeMillis();
                this.globeLongPressTriggered = false;
                return true;
            }
        }

        int bookmark = rail.hit(mx, my);
        if (bookmark >= 0) {
            BookmarkManager.BookmarkEntry entry = webManager.getBookmarkManager().getBookmarks().get(bookmark);
            if (left) rail.press(bookmark, mx, my);
            else if (middle) webManager.createNewTab(entry.url, false);
            else if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                editor.open(bookmark, activeTab);
                editor.layout(vpX, cardY, cardY + cardH, 0);
            }
            return true;
        }
        if (left && rail.footer(mx, my)) {
            if (!rail.undo()) openAddBookmarkModal();
            return true;
        }
        if (left && inside(mx, my, cookiesX, navIconsY, 66, 28)) {
            openCookieCleanerModal();
            return true;
        }
        if (left && inside(mx, my, themeX, navIconsY, 48, 28)) {
            webManager.setDarkMode(!isDark());
            return true;
        }
        if (left && inside(mx, my, newTabBtnX, newTabBtnY, 28, 28)) {
            openTab(false);
            return true;
        }
        if (tabs.contains(mx, my)) {
            if (left && tabs.arrows(mx, my)) return true;
            int index = tabs.hit(mx, my);
            if (index >= 0) {
                if (middle || left && tabs.closeAt(index, mx, my)) webManager.closeTab(index, true);
                else if (left) webManager.setActiveTabIndex(index);
                browserViewportFocused = !webManager.getActiveTab().isHomeView();
                restoreAddress();
            }
            return true;
        }
        // 7. Window Control Buttons: — □ ×
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (isInside(mx, my, this.btnMinX, this.winBtnY, this.winBtnW, this.winBtnH)) {
                minimizeToBackground();
                return true;
            }
            if (isInside(mx, my, this.btnMaxX, this.winBtnY, this.winBtnW, this.winBtnH)) {
                toggleMaximizeCleanly();
                return true;
            }
            if (isInside(mx, my, this.btnCloseX, this.winBtnY, this.winBtnW, this.winBtnH)) {
                closeAndThrottle();
                return true;
            }
        }

        if (left && inside(mx, my, navBackX, navIconsY, 88, 28)) {
            if (mx < navBackX + 28 && activeTab.canGoBack()) activeTab.goBack();
            else if (mx >= navFwdX && mx < navFwdX + 28 && activeTab.canGoForward()) activeTab.goForward();
            else if (mx >= navReloadX && !activeTab.isHomeView()) activeTab.reloadOrStop();
            browserViewportFocused = !activeTab.isHomeView();
            restoreAddress();
            return true;
        }
        if (left && (inside(mx, my, cardX + SIDEBAR_W, cardY, cardW - SIDEBAR_W, headerHeight())
                || inside(mx, my, cardX, cardY + TOPBAR_H, SIDEBAR_W, cardH - TOPBAR_H))) {
            if (this.webManager.isMaximized()) {
                // Un-maximize smoothly anchored under the cursor just like Windows titlebar drag!
                float[] norm = computeNormalBounds();
                float ratioX = Math.max(0.1F, Math.min(0.9F, (mx - this.cardX) / Math.max(1.0F, this.cardW)));
                float restoredW = norm[2];
                float restoredH = norm[3];
                float restoredX = mx - restoredW * ratioX;
                float restoredY = Math.max(4.0F, my - TOPBAR_H * 0.5F);
                this.webManager.setMaximized(false);
                this.maximizeProgress = 0.0F;
                this.webManager.setCustomBounds(restoredX, restoredY, restoredW, restoredH, false);
                recomputeGeometry();
            }
            this.draggingWindowMove = true;
            this.dragStartMouseX = mx;
            this.dragStartMouseY = my;
            this.dragStartCardX = this.cardX;
            this.dragStartCardY = this.cardY;
            this.dragStartCardW = this.cardW;
            this.dragStartCardH = this.cardH;
            return true;
        }

        return super.onClick(rawMouseX, rawMouseY, mouseButton);
    }

    private void toggleMaximizeCleanly() {
        boolean newMax = !this.webManager.isMaximized();
        this.webManager.setMaximized(newMax);
        // Immediately notify Chromium of the target logical viewport size + physical scale so onPaint starts right now!
        int[] targetVp = computeTargetLogicalViewportSize();
        this.webManager.tickOnRenderThread(targetVp[0], targetVp[1], getPhysicalScale(), targetVp[2], targetVp[3]);
    }

    @Override
    public void onClick2(int rawMouseX, int rawMouseY, int mouseButton) {
        super.onClick2(rawMouseX, rawMouseY, mouseButton);
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            this.addressInput.handleMouseRelease();
            editor.release();
            cookies.release();
            if (rail.pressed()) {
                int[] local = toUnscaledCardSpace(rawMouseX, rawMouseY);
                if (!MC.isGameFocused()) rail.cancel();
                else {
                    BookmarkManager.BookmarkEntry item = rail.release(local[0], local[1]);
                    if (item != null) navigate(item.url);
                }
                return;
            }
            if (this.globePressActive) {
                boolean wasLongPress = this.globeLongPressTriggered
                        || (System.currentTimeMillis() - this.globePressStartMs >= GLOBE_LONG_PRESS_MS);
                this.globePressActive = false;
                if (!wasLongPress) {
                    int[] localMouse = toUnscaledCardSpace(rawMouseX, rawMouseY);
                    if (isInside(localMouse[0], localMouse[1], this.cardX, this.cardY, SIDEBAR_W, TOPBAR_H)) {
                        WebTab activeTab = this.webManager.getActiveTab();
                        if (activeTab != null) {
                            activeTab.showHomeView();
                            focusAddress();
                            this.addressInput.setText("");
                            this.lastSyncedAddressUrl = "";
                        }
                    }
                } else if (!this.globeLongPressTriggered) {
                    this.globeLongPressTriggered = true;
                    openCookieCleanerModal();
                }
                return;
            }
            if (this.draggingWindowMove) {
                this.draggingWindowMove = false;
                this.webManager.setCustomBounds(this.cardX, this.cardY, this.cardW, this.cardH, true);
                return;
            }
            if (this.activeResizeMask != EDGE_NONE) {
                this.activeResizeMask = EDGE_NONE;
                this.webManager.setCustomBounds(this.cardX, this.cardY, this.cardW, this.cardH, true);
                this.webManager.tickOnRenderThread(
                        Math.round(this.vpW),
                        Math.round(this.vpH),
                        getPhysicalScale(),
                        Math.round(this.vpX),
                        Math.round(this.vpY)
                );
                return;
            }
        }

        int downMask = GlfwToAwtKeyMapper.glfwMouseButtonDownMask(mouseButton);
        this.heldMouseButtonsMask &= ~downMask;
        int releasedButton = this.activeDragButton;
        if (this.activeDragButton == mouseButton) {
            this.activeDragButton = -1;
        }

        int awtBtn = GlfwToAwtKeyMapper.glfwMouseButtonToAwt(mouseButton);
        if (awtBtn != java.awt.event.MouseEvent.NOBUTTON && releasedButton == mouseButton) {
            WebTab activeTab = this.webManager.getActiveTab();
            LwjglCefBrowserOsr browser = (activeTab != null && !activeTab.isHomeView()) ? activeTab.getBrowser() : null;
            if (browser != null) {
                int bx;
                int by;
                if (this.webPointerLocked) {
                    bx = Math.max(1, Math.round(this.vpW * 0.5F));
                    by = Math.max(1, Math.round(this.vpH * 0.5F));
                } else {
                    int[] localMouse = toUnscaledCardSpace(rawMouseX, rawMouseY);
                    bx = clampInt(Math.round(localMouse[0] - this.vpX), 0, Math.max(1, Math.round(this.vpW) - 1));
                    by = clampInt(Math.round(localMouse[1] - this.vpY), 0, Math.max(1, Math.round(this.vpH) - 1));
                }
                int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(MC.getMainWindow().getHandle(), this.heldMouseButtonsMask);
                browser.injectMouseReleased(bx, by, awtBtn, Math.max(1, this.clickStreak), mods);
                this.webManager.pumpCefMessageLoopImmediate();
            }
        }
    }

    @Override
    public void voidEvent3(float scroll) {
        super.voidEvent3(scroll);
        if (scroll == 0 || rail.pressed() || editor.isOpen() || webContextMenuOpen) return;
        if (cookies.isOpen()) {
            cookies.scroll(scroll);
            return;
        }
        int[] localMouse = toUnscaledCardSpace(
                Client.getInstance().guiManager.field41354[0],
                Client.getInstance().guiManager.field41354[1]
        );
        int mx = localMouse[0];
        int my = localMouse[1];
        if (rail.scroll(mx, my, scroll) || tabs.scroll(mx, my, scroll)) return;
        // Scroll (or Ctrl + Wheel Page Zoom!) over Live Browser Viewport
        if (homeProgress == 0 && inside(mx, my, vpX, vpY, vpW, vpH)) {
            WebTab activeTab = webManager.getActiveTab();
            LwjglCefBrowserOsr browser = activeTab.getBrowser();
            if (!activeTab.isHomeView()) {
                long winHandle = MC.getMainWindow().getHandle();
                boolean ctrlHeld = GLFW.glfwGetKey(winHandle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(winHandle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
                if (ctrlHeld) {
                    applyTabZoomDelta(activeTab, scroll > 0.0F ? 0.5 : -0.5);
                } else if (browser != null) {
                    int bx = clampInt(Math.round(mx - this.vpX), 0, Math.max(1, Math.round(this.vpW) - 1));
                    int by = clampInt(Math.round(my - this.vpY), 0, Math.max(1, Math.round(this.vpH) - 1));
                    int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(winHandle, this.heldMouseButtonsMask);
                    browser.injectMouseWheel(bx, by, scroll, mods);
                }
            }
        }
    }

    private void applyTabZoomDelta(WebTab tab, double delta) {
        if (tab == null || tab.isHomeView()) {
            return;
        }
        tab.adjustZoom(delta);
        this.zoomHudPercent = tab.getZoomPercent();
        this.zoomHudTimestampMs = System.currentTimeMillis();
    }

    private void resetTabZoom(WebTab tab) {
        if (tab == null || tab.isHomeView()) {
            return;
        }
        tab.resetZoom();
        this.zoomHudPercent = 100;
        this.zoomHudTimestampMs = System.currentTimeMillis();
    }

    public void onDirectGlfwKey(int keyCode, int action) {
        if (action == GLFW.GLFW_PRESS || action == GLFW.GLFW_REPEAT) {
            this.currentKeyIsRepeat = (action == GLFW.GLFW_REPEAT);
            try {
                keyPressed(keyCode);
            } finally {
                this.currentKeyIsRepeat = false;
            }
        } else if (action == GLFW.GLFW_RELEASE) {
            modifierPressed(keyCode);
        }
    }

    private boolean isCloudGamingActiveTab(WebTab tab) {
        if (tab == null || tab.isHomeView()) {
            return false;
        }
        String curUrl = tab.getEffectiveUrl().toLowerCase(Locale.ROOT);
        return curUrl.contains("cg.163.com")
                || curUrl.contains("mihoyo.com")
                || curUrl.contains("hoyoverse.com")
                || curUrl.contains("kurogames.com")
                || curUrl.contains("mingchao")
                || curUrl.contains("start.qq.com")
                || curUrl.contains("xcloud");
    }

    @Override
    public void keyPressed(int keyCode) {
        long windowHandle = MC.getMainWindow().getHandle();

        if (rail.pressed()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) rail.cancel();
            return;
        }
        if (cookies.isOpen()) {
            cookies.key(keyCode, windowHandle);
            return;
        }
        if (editor.isOpen()) {
            editor.key(keyCode, windowHandle);
            return;
        }
        if (webContextMenuOpen) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) webContextMenuOpen = false;
            return;
        }
        // 0b. Cloud Gaming 3D Pointer Lock Mode (Yun Genshin / Yun Wuthering Waves / NetEase Cloud Game):
        // Forward ALL game keys (WASD, 1-4 character swap, Left/Right Ctrl, Left/Right Alt, Tab, R, E, Q, Space, Shift, F1-F12) straight to webpage!
        if (this.webPointerLocked) {
            WebTab lockedTab = this.webManager.getActiveTab();
            LwjglCefBrowserOsr lockedBrowser = (lockedTab != null && !lockedTab.isHomeView()) ? lockedTab.getBrowser() : null;
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                setWebPointerLock(false);
                if (lockedBrowser != null) {
                    int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(windowHandle, this.heldMouseButtonsMask);
                    GlfwToAwtKeyMapper.MappedKey escKey = GlfwToAwtKeyMapper.mapKey(keyCode, mods);
                    lockedBrowser.injectKeyPressed(
                            escKey.awtKeyCode, escKey.winVirtualKey, escKey.keyChar, mods,
                            escKey.keyLocation, escKey.winScancode, escKey.domCode, escKey.domKey,
                            this.currentKeyIsRepeat, true
                    );
                }
                this.webManager.pumpCefMessageLoopImmediate();
                return;
            }
            if (lockedBrowser != null) {
                int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(windowHandle, this.heldMouseButtonsMask);
                GlfwToAwtKeyMapper.MappedKey mapped = GlfwToAwtKeyMapper.mapKey(keyCode, mods);
                if (mapped.awtKeyCode != KeyEvent.VK_UNDEFINED) {
                    lockedBrowser.injectKeyPressed(
                            mapped.awtKeyCode, mapped.winVirtualKey, mapped.keyChar, mods,
                            mapped.keyLocation, mapped.winScancode, mapped.domCode, mapped.domKey,
                            this.currentKeyIsRepeat, true
                    );
                    this.webManager.pumpCefMessageLoopImmediate();
                }
                return;
            }
        }

        // Global Ctrl / Alt shortcuts (Edge parity: Ctrl+L, Ctrl+T, Ctrl+Shift+T, Ctrl+W, Ctrl+R, Ctrl+D, Ctrl+Tab, Alt+Left/Right, Zoom)
        boolean ctrl = (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS);
        boolean shift = (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS);
        boolean alt = (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_ALT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_ALT) == GLFW.GLFW_PRESS);

        WebTab currentActive = this.webManager.getActiveTab();
        boolean isCloudGamingTab = isCloudGamingActiveTab(currentActive);

        if (alt && !ctrl && !this.addressInput.isFocused() && !isCloudGamingTab) {
            WebTab activeNav = this.webManager.getActiveTab();
            if (activeNav != null) {
                if (keyCode == GLFW.GLFW_KEY_LEFT) {
                    activeNav.goBack();
                    return;
                }
                if (keyCode == GLFW.GLFW_KEY_RIGHT) {
                    activeNav.goForward();
                    return;
                }
            }
        }

        if (ctrl && (!isCloudGamingTab || addressInput.isFocused() || keyCode == GLFW.GLFW_KEY_L)) {
            switch (keyCode) {
                case GLFW.GLFW_KEY_L -> { focusAddress(); return; }
                case GLFW.GLFW_KEY_T -> { openTab(shift); return; }
                case GLFW.GLFW_KEY_W -> {
                    webManager.closeTab(webManager.getActiveTabIndex(), true);
                    restoreAddress();
                    browserViewportFocused = !webManager.getActiveTab().isHomeView();
                    return;
                }
                case GLFW.GLFW_KEY_D -> { openAddBookmarkModal(); return; }
                case GLFW.GLFW_KEY_TAB -> { cycleTab(shift); return; }
                case GLFW.GLFW_KEY_Z -> { if (!addressInput.isFocused() && rail.undo()) return; }
            }
            WebTab activeForCtrl = this.webManager.getActiveTab();
            if (activeForCtrl != null && !activeForCtrl.isHomeView() && !this.addressInput.isFocused()) {
                if (keyCode == GLFW.GLFW_KEY_R) {
                    LwjglCefBrowserOsr b = activeForCtrl.getBrowser();
                    if (b != null) {
                        if (shift) {
                            b.reloadIgnoreCache();
                        } else {
                            b.reload();
                        }
                    } else {
                        WebView2Host.getInstance().reload();
                    }
                    return;
                }
                if (keyCode == GLFW.GLFW_KEY_EQUAL || keyCode == GLFW.GLFW_KEY_KP_ADD) {
                    applyTabZoomDelta(activeForCtrl, 0.5);
                    return;
                }
                if (keyCode == GLFW.GLFW_KEY_MINUS || keyCode == GLFW.GLFW_KEY_KP_SUBTRACT) {
                    applyTabZoomDelta(activeForCtrl, -0.5);
                    return;
                }
                if (keyCode == GLFW.GLFW_KEY_0 || keyCode == GLFW.GLFW_KEY_KP_0) {
                    resetTabZoom(activeForCtrl);
                    return;
                }
            }
        }

        if (addressInput.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                restoreAddress();
                browserViewportFocused = !currentActive.isHomeView();
                if (browserViewportFocused && currentActive.getBrowser() != null) currentActive.getBrowser().setFocus(true);
            } else if (addressInput.handleKeyPressed(keyCode, windowHandle)) {
                navigate(addressInput.getText().trim());
            }
            return;
        }

        // 3. ESC closes JelloWebScreen (minimizing cleanly so streams/games stay alive)
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            minimizeToBackground();
            return;
        }

        // 4. Forward Key Press & Native Clipboard Commands (Ctrl+C/V/X/A/Z/Y) into Active Chromium Browser
        WebTab active = this.webManager.getActiveTab();
        if (this.browserViewportFocused && active != null && !active.isHomeView()) {
            LwjglCefBrowserOsr browser = active.getBrowser();
            if (browser != null) {
                if (keyCode == GLFW.GLFW_KEY_F5) {
                    if (shift) {
                        browser.reloadIgnoreCache();
                    } else {
                        browser.reload();
                    }
                    return;
                }
                int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(windowHandle, this.heldMouseButtonsMask);
                GlfwToAwtKeyMapper.MappedKey mapped = GlfwToAwtKeyMapper.mapKey(keyCode, mods);
                if (mapped.awtKeyCode != KeyEvent.VK_UNDEFINED) {
                    // Use rawKeyDown so printable text is emitted cleanly once by charTyped (or suppressed on cloud games)
                    browser.injectKeyPressed(
                            mapped.awtKeyCode, mapped.winVirtualKey, mapped.keyChar, mods,
                            mapped.keyLocation, mapped.winScancode, mapped.domCode, mapped.domKey,
                            this.currentKeyIsRepeat, true
                    );
                    if (!isCloudGamingTab && mapped.awtKeyCode == KeyEvent.VK_ENTER) {
                        browser.injectKeyTyped('\r', mods);
                    }
                    this.webManager.pumpCefMessageLoopImmediate();
                }
                return;
            }
        }

        super.keyPressed(keyCode);
    }

    @Override
    public void modifierPressed(int keyReleasedCode) {
        super.modifierPressed(keyReleasedCode);
        if (overlayOpen() || rail.pressed() || addressInput.isFocused()) {
            return;
        }
        WebTab active = this.webManager.getActiveTab();
        if ((this.browserViewportFocused || this.webPointerLocked) && active != null && !active.isHomeView()) {
            LwjglCefBrowserOsr browser = active.getBrowser();
            if (browser != null) {
                int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(MC.getMainWindow().getHandle(), this.heldMouseButtonsMask);
                GlfwToAwtKeyMapper.MappedKey mapped = GlfwToAwtKeyMapper.mapKey(keyReleasedCode, mods);
                if (mapped.awtKeyCode != KeyEvent.VK_UNDEFINED) {
                    browser.injectKeyReleased(
                            mapped.awtKeyCode, mapped.winVirtualKey, mapped.keyChar, mods,
                            mapped.keyLocation, mapped.winScancode, mapped.domCode, mapped.domKey
                    );
                    this.webManager.pumpCefMessageLoopImmediate();
                }
            }
        }
    }

    @Override
    public void charTyped(char chr) {
        long windowHandle = MC.getMainWindow().getHandle();

        if (cookies.isOpen()) {
            cookies.typed(chr, windowHandle);
            return;
        }
        if (editor.isOpen()) {
            editor.typed(chr, windowHandle);
            return;
        }
        if (webContextMenuOpen || rail.pressed()) return;
        if (this.addressInput.isFocused()) {
            this.addressInput.handleCharTyped(chr, windowHandle);
            return;
        }

        WebTab active = this.webManager.getActiveTab();
        if (this.webPointerLocked || (isCloudGamingActiveTab(active) && chr < 128)) {
            return;
        }

        if (this.browserViewportFocused && active != null && !active.isHomeView()) {
            LwjglCefBrowserOsr browser = active.getBrowser();
            if (browser != null) {
                int mods = GlfwToAwtKeyMapper.pollGlfwModifiers(windowHandle, this.heldMouseButtonsMask);
                browser.injectKeyTyped(chr, mods);
                this.webManager.pumpCefMessageLoopImmediate();
                return;
            }
        }

        super.charTyped(chr);
    }

    private void openWebContextMenu(JelloWebManager.WebContextMenuRequest req) {
        WebTab active = this.webManager.getActiveTab();
        LwjglCefBrowserOsr browser = active != null ? active.getBrowser() : null;
        if (browser == null) {
            return;
        }
        this.ctxMenuItems.clear();
        long winHandle = MC.getMainWindow().getHandle();

        if (!req.linkUrl.isEmpty() && (req.linkUrl.startsWith("http://") || req.linkUrl.startsWith("https://"))) {
            final String link = req.linkUrl;
            this.ctxMenuItems.add(new ContextMenuItem("Open link in new tab", "", () -> this.webManager.createNewTab(link, true), false));
            this.ctxMenuItems.add(new ContextMenuItem("Copy link address", "", () -> {
                if (winHandle != 0L) {
                    GLFW.glfwSetClipboardString(winHandle, link);
                }
            }, false));
        }

        if (!req.selectionText.isEmpty()) {
            this.ctxMenuItems.add(new ContextMenuItem("Copy", "Ctrl+C", () -> {
                CefFrame f = browser.getFocusedFrame() != null ? browser.getFocusedFrame() : browser.getMainFrame();
                if (f != null) {
                    f.copy();
                } else if (winHandle != 0L) {
                    GLFW.glfwSetClipboardString(winHandle, req.selectionText);
                }
            }, !this.ctxMenuItems.isEmpty()));
        }

        if (req.isEditable) {
            boolean sep = !this.ctxMenuItems.isEmpty() && req.selectionText.isEmpty();
            if (!req.selectionText.isEmpty()) {
                this.ctxMenuItems.add(new ContextMenuItem("Cut", "Ctrl+X", () -> {
                    CefFrame f = browser.getFocusedFrame() != null ? browser.getFocusedFrame() : browser.getMainFrame();
                    if (f != null) f.cut();
                }, false));
            }
            this.ctxMenuItems.add(new ContextMenuItem("Paste", "Ctrl+V", () -> {
                CefFrame f = browser.getFocusedFrame() != null ? browser.getFocusedFrame() : browser.getMainFrame();
                if (f != null) f.paste();
            }, sep));
            this.ctxMenuItems.add(new ContextMenuItem("Select all", "Ctrl+A", () -> {
                CefFrame f = browser.getFocusedFrame() != null ? browser.getFocusedFrame() : browser.getMainFrame();
                if (f != null) f.selectAll();
            }, false));
        }

        boolean navSep = !this.ctxMenuItems.isEmpty();
        if (req.canGoBack) {
            this.ctxMenuItems.add(new ContextMenuItem("Back", "Alt+←", active::goBack, navSep));
            navSep = false;
        }
        if (req.canGoForward) {
            this.ctxMenuItems.add(new ContextMenuItem("Forward", "Alt+→", active::goForward, navSep));
            navSep = false;
        }
        this.ctxMenuItems.add(new ContextMenuItem("Reload", "Ctrl+R", browser::reload, navSep));
        if (!req.isEditable) {
            this.ctxMenuItems.add(new ContextMenuItem("Select all", "Ctrl+A", () -> {
                CefFrame f = browser.getFocusedFrame() != null ? browser.getFocusedFrame() : browser.getMainFrame();
                if (f != null) f.selectAll();
            }, false));
        }
        String pageUrl = !req.pageUrl.isEmpty() ? req.pageUrl : active.getEffectiveUrl();
        if (!pageUrl.isEmpty()) {
            this.ctxMenuItems.add(new ContextMenuItem("Copy page URL", "", () -> {
                if (winHandle != 0L) {
                    GLFW.glfwSetClipboardString(winHandle, pageUrl);
                }
            }, true));
            this.ctxMenuItems.add(new ContextMenuItem("Bookmark this page", "Ctrl+D", this::openAddBookmarkModal, false));
        }

        float h = 10.0F;
        for (ContextMenuItem item : this.ctxMenuItems) {
            if (item.separatorBefore) {
                h += 7.0F;
            }
            h += 26.0F;
        }
        this.ctxMenuW = 212.0F;
        this.ctxMenuH = h;
        float rawX = this.vpX + req.viewX;
        float rawY = this.vpY + req.viewY;
        this.ctxMenuX = Math.max(this.vpX + 4.0F, Math.min(this.vpX + this.vpW - this.ctxMenuW - 6.0F, rawX));
        this.ctxMenuY = Math.max(this.vpY + 4.0F, Math.min(this.vpY + this.vpH - this.ctxMenuH - 6.0F, rawY));
        this.webContextMenuOpen = true;
    }

    private void drawWebContextMenu(float renderScale, int mx, int my) {
        if (this.ctxMenuItems.isEmpty()) {
            this.webContextMenuOpen = false;
            return;
        }
        int bg = style.popup;
        int border = style.line;
        RenderUtil.drawRoundedRect(this.ctxMenuX + 3.0F, this.ctxMenuY + 4.0F, this.ctxMenuW - 6.0F, this.ctxMenuH - 6.0F, 14.0F, isDark() ? 0.65F : 0.42F);
        WebTextureShader.drawRoundedRectBorder(this.ctxMenuX, this.ctxMenuY, this.ctxMenuW, this.ctxMenuH, 10.0F, bg, border, 1.0F);

        float curY = this.ctxMenuY + 5.0F;
        for (ContextMenuItem item : this.ctxMenuItems) {
            if (item.separatorBefore) {
                RenderUtil.drawRect2(this.ctxMenuX + 8.0F, curY + 3.0F, this.ctxMenuW - 16.0F, 1.0F, style.line);
                curY += 7.0F;
            }
            boolean hover = isInside(mx, my, this.ctxMenuX + 4.0F, curY, this.ctxMenuW - 8.0F, 26.0F);
            if (hover) {
                WebTextureShader.drawRoundedRect(this.ctxMenuX + 5.0F, curY + 1.0F, this.ctxMenuW - 10.0F, 24.0F, 6.0F,
                        RenderUtil2.applyAlpha(style.ink, 0.06F));
            }
            SkijaFontRenderer.drawHarmonyText(
                    item.label,
                    this.ctxMenuX + 13.0F,
                    curY + 6.5F,
                    12.0F,
                    hover ? WebStyle.SELECTED : style.ink,
                    SkijaFontRenderer.FontWeight.REGULAR,
                    renderScale
            );
            if (item.shortcut != null && !item.shortcut.isEmpty()) {
                float sw = SkijaFontRenderer.getHarmonyTextWidth(item.shortcut, 11.0F, SkijaFontRenderer.FontWeight.REGULAR);
                SkijaFontRenderer.drawHarmonyText(
                        item.shortcut,
                        this.ctxMenuX + this.ctxMenuW - 13.0F - sw,
                        curY + 7.0F,
                        11.0F,
                        style.secondary,
                        SkijaFontRenderer.FontWeight.REGULAR,
                        renderScale
                );
            }
            curY += 26.0F;
        }
    }

    private void handleWebContextMenuClick(int mx, int my) {
        float curY = this.ctxMenuY + 5.0F;
        for (ContextMenuItem item : this.ctxMenuItems) {
            if (item.separatorBefore) {
                curY += 7.0F;
            }
            if (isInside(mx, my, this.ctxMenuX + 4.0F, curY, this.ctxMenuW - 8.0F, 26.0F)) {
                this.webContextMenuOpen = false;
                if (item.action != null) {
                    item.action.run();
                }
                return;
            }
            curY += 26.0F;
        }
        this.webContextMenuOpen = false;
    }
    // 原生回调可能排到下一帧才执行，不能把旧页面的信息写到刚切换的标签。
    private volatile WebTab nativeOwner;
    private boolean ownsNativePage(WebTab owner) {
        return owner != null && !closingCleanly && owner == nativeOwner && owner == webManager.getActiveTab() && !owner.isHomeView();
    }

    private String webView2FocusedUrl = "";
    private String webView2ShownUrl = null;
    private double webView2ShownZoom = 1.0;

    private WebView2Host.Listener createWebView2Listener() {
        return new WebView2Host.Listener() {
            @Override
            public void onReady() {
            }

            @Override
            public void onTitleChanged(String title) {
                WebTab owner = nativeOwner;
                MC.execute(() -> {
                    if (ownsNativePage(owner)) owner.setTitle(title);
                });
            }

            @Override
            public void onNavigationChanged(String url, boolean canGoBack, boolean canGoForward) {
                if (url == null || url.isEmpty() || "about:blank".equalsIgnoreCase(url)) {
                    return;
                }
                WebTab owner = nativeOwner;
                MC.execute(() -> {
                    if (!ownsNativePage(owner)) return;
                    owner.setCurrentUrl(url);
                    owner.updateNavState(owner.isLoading(), canGoBack, canGoForward);
                    webManager.recordVisitedUrl(url);
                });
            }

            @Override
            public void onUnavailable(String reason) {
                WebView2Host.log("onUnavailable: " + reason);
                MC.execute(() -> JelloWebScreen.this.webManager.switchToCefFallback());
            }

            @Override
            public void onAcceleratorKey(int virtualKey, boolean ctrl, boolean alt, boolean shift) {
                MC.execute(() -> {
                    if (closingCleanly || overlayOpen() || rail.pressed()) {
                        return;
                    }
                    WebTab tab = webManager.getActiveTab();
                    if (virtualKey == 0x1B) {
                        JelloWebScreen.this.minimizeToBackground();
                    } else if (ctrl && virtualKey == 0x57) {
                        int idx = JelloWebScreen.this.webManager.getActiveTabIndex();
                        JelloWebScreen.this.webManager.closeTab(idx, true);
                    } else if (virtualKey == 0x74 || (ctrl && virtualKey == 0x52)) {
                        if (tab != null && !tab.isHomeView()) {
                            tab.reloadOrStop();
                        }
                    } else if (ctrl && (virtualKey == 0xBB || virtualKey == 0x6B)) {
                        JelloWebScreen.this.applyTabZoomDelta(tab, 0.5);
                    } else if (ctrl && (virtualKey == 0xBD || virtualKey == 0x6D)) {
                        JelloWebScreen.this.applyTabZoomDelta(tab, -0.5);
                    } else if (ctrl && virtualKey == 0x30) {
                        JelloWebScreen.this.resetTabZoom(tab);
                    } else if (ctrl && virtualKey == 0x54) {
                        openTab(shift);
                    } else if (ctrl && virtualKey == 0x09) {
                        cycleTab(shift);
                    } else if (ctrl && virtualKey == 0x4C) {
                        focusAddress();
                    } else if (ctrl && virtualKey == 0x44) {
                        openAddBookmarkModal();
                    }
                });
            }

            @Override
            public void onNewWindowRequested(String url) {
                if (url == null || url.isEmpty()) {
                    return;
                }
                MC.execute(() -> JelloWebScreen.this.webManager.createNewTab(url, true));
            }

            @Override
            public void onWindowCloseRequested() {
                MC.execute(() -> {
                    if (!JelloWebScreen.this.closingCleanly) {
                        JelloWebScreen.this.minimizeToBackground();
                    }
                });
            }

            @Override
            public void onLoadingChanged(boolean loading) {
                WebTab owner = nativeOwner;
                MC.execute(() -> {
                    if (ownsNativePage(owner)) owner.setLoading(loading);
                });
            }
        };
    }

    private void syncWebView2Overlay() {
        if (this.closingCleanly) {
            return;
        }
        try {
            if (!WebView2Host.isSupported()) {
                return;
            }
            long glfwHandle = MC.getMainWindow().getHandle();
            long hwnd = org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(glfwHandle);
            if (hwnd == 0L) {
                return;
            }
            WebView2Host host = WebView2Host.getInstance();
            if (!host.isStarted()) {
                String userDataDir = new java.io.File(
                        com.mentalfrostbyte.Client.getInstance().file, "jelloweb/webview2").getAbsolutePath();
                host.start(hwnd, 0, 0, 64, 64, userDataDir, createWebView2Listener());
            }
            int[] client = WebView2Host.clientSize(hwnd);
            float guiW = Math.max(1.0F, (float) this.widthA);
            float guiH = Math.max(1.0F, (float) this.heightA);
            float sx = client[0] > 0 ? client[0] / guiW : 1.0F;
            float sy = client[1] > 0 ? client[1] / guiH : 1.0F;
            int x = Math.round(this.vpX * sx);
            int y = Math.round(this.vpY * sy);
            int w = Math.max(64, Math.round(this.vpW * sx));
            int h = Math.max(64, Math.round(this.vpH * sy));

            WebTab tab = this.webManager.getActiveTab();
            nativeOwner = tab.isHomeView() ? null : tab;
            boolean chromeModalOpen = overlayOpen() || homeProgress > 0;
            String url = tab != null && !tab.isHomeView() && !chromeModalOpen ? tab.getEffectiveUrl() : "";
            host.setBounds(x, y, w, h);
            double zoom = Math.pow(1.2, tab != null ? tab.getZoomLevel() : 0.0);
            if (!url.equals(this.webView2ShownUrl) || Math.abs(zoom - this.webView2ShownZoom) > 0.0001) {
                this.webView2ShownUrl = url;
                this.webView2ShownZoom = zoom;
                host.showTab(url, zoom);
            }
            if (!url.isEmpty() && browserViewportFocused && !addressInput.isFocused() && !url.equals(webView2FocusedUrl)) {
                webView2FocusedUrl = url;
                host.focus();
            } else if (url.isEmpty() || !browserViewportFocused) webView2FocusedUrl = "";
        } catch (Throwable ignored) {
        }
    }

    private void minimizeToBackground() {
        if (this.closingCleanly) {
            return;
        }
        this.closingCleanly = true;
        resetCursorToArrow();
        WebView2Host.getInstance().setVisible(false);
        this.webManager.onScreenMinimizedKeepAlive();
        RenderUtil2.resetShaders();
        MC.displayGuiScreen(null);
    }

    private void closeAndThrottle() {
        if (this.closingCleanly) {
            return;
        }
        this.closingCleanly = true;
        resetCursorToArrow();
        WebView2Host.getInstance().setVisible(false);
        this.webManager.onScreenClosedThrottle();
        RenderUtil2.resetShaders();
        MC.displayGuiScreen(null);
    }
    private static boolean isInside(int mx, int my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static int clampInt(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
