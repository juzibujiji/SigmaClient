package com.mentalfrostbyte.jello.gui.impl.jello.ingame;

import com.google.gson.JsonObject;
import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.base.elements.impl.critical.Screen;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.BookmarkManager;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.GlfwToAwtKeyMapper;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.JelloWebIcons;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.JelloWebManager;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.SimpleWebTextInput;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebTab;
import com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebTextureShader;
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
import org.newdawn.slick.opengl.Texture;

import java.awt.Cursor;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Jello Web — Standalone floating rounded Chromium 135 browser & cloud gaming screen.
 * <p>
 * Supports:
 * <ul>
 *   <li>1:1 physical-pixel-snapped Chromium OSR rendering with HiDPI {@code deviceScale} and zero odd-pixel matrix blur.</li>
 *   <li>Snappy live-resized maximize/restore without texture smearing, plus free dragging of the top bar to move and
 *       8-direction edge/corner dragging to resize with persisted custom window bounds.</li>
 *   <li>Full Light & Dark theme toggle by right-clicking the 8x-supersampled top-left Globe icon.</li>
 *   <li>Real website favicons (including pure-Java {@code .ico} & live DOM icon extraction), right-click bookmark editing
 *       modal, crisp hover delete badge, and tactile elevated {@code +} add-bookmark button.</li>
 *   <li>{@code Ctrl + Mouse Wheel} / {@code Ctrl + +/-/0} page zoom with Chrome-style zoom HUD pill, native-speed wheel
 *       scrolling, and reliable click/drag/video-popup handling.</li>
 * </ul>
 */
public class JelloWebScreen extends Screen {
    private static final Minecraft MC = Minecraft.getInstance();

    private static final float WINDOW_RADIUS = 16.0F;
    private static final int SIDEBAR_W = 56;
    private static final int TOPBAR_H = 46;
    private static final int ADD_CELL_H = 54;
    private static final int BOOKMARK_ICON_SIZE = 36;
    private static final int BOOKMARK_SLOT_PITCH = 46;

    private static final float MIN_WINDOW_W = 560.0F;
    private static final float MIN_WINDOW_H = 360.0F;
    private static final float RESIZE_BORDER_PX = 7.0F;

    // Resize edge bitmask flags
    private static final int EDGE_NONE = 0;
    private static final int EDGE_LEFT = 1;
    private static final int EDGE_RIGHT = 2;
    private static final int EDGE_TOP = 4;
    private static final int EDGE_BOTTOM = 8;

    // Accent & danger colors shared across themes
    private static final int COL_ACCENT_BLUE = 0xFF3B82F6;
    private static final int COL_ACCENT_BLUE_DARK = 0xFF60A5FA;
    private static final int COL_DANGER_RED = 0xFFE5484D;
    private static final int COL_DANGER_RED_HOVER = 0xFFF2555A;

    // Cached GLFW standard resize cursors (lazily created once, safe fallback on older drivers)
    private static boolean resizeCursorsInitialized = false;
    private static long cursorResizeEW = 0L;
    private static long cursorResizeNS = 0L;
    private static long cursorResizeNWSE = 0L;
    private static long cursorResizeNESW = 0L;

    private final long openTimestampMs;
    private final JelloWebManager webManager;

    private final SimpleWebTextInput addressInput = new SimpleWebTextInput("Search Bing or enter URL (e.g. mc.kurogames.com/cloud)...");
    private String lastSyncedAddressUrl = null;
    private int lastSyncedTabId = -1;

    // Inline Add / Edit Bookmark Modal state (editingBookmarkIndex == -1 means Add, >= 0 means Edit)
    private boolean bookmarkModalOpen = false;
    private int editingBookmarkIndex = -1;
    private final SimpleWebTextInput modalTitleInput = new SimpleWebTextInput("Site name (e.g. 云·鸣潮)");
    private final SimpleWebTextInput modalUrlInput = new SimpleWebTextInput("https://...");

    // Smooth maximize animation & bookmark strip scrolling
    private float maximizeProgress;
    private long lastFrameTimeNs;
    private float bookmarkScrollOffset = 0.0F;
    private float bookmarkScrollTarget = 0.0F;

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

    // Temporary Chrome-style zoom indicator pill (1.3s fade)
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

    // Tab layout cache for hit testing
    private float tabsStartX;
    private float tabStepW;
    private float tabDrawW;
    private int tabSlantPx = 11;
    private int visibleTabCount = 1;
    private float newTabBtnX;
    private float newTabBtnY;

    // Navigation & address bar layout cache
    private float navBackX;
    private float navFwdX;
    private float navReloadX;
    private float navIconsY;
    private float addrBoxX;
    private float addrBoxY;
    private float addrBoxW;
    private float addrBoxH = 28.0F;

    // Window controls layout cache
    private float btnMinX;
    private float btnMaxX;
    private float btnCloseX;
    private float winBtnY;
    private final float winBtnW = 30.0F;
    private final float winBtnH = 28.0F;

    // Modal layout cache
    private float modalX;
    private float modalY;
    private final float modalW = 380.0F;
    private final float modalH = 236.0F;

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

    private boolean cookieModalOpen = false;
    private volatile boolean cookieScanLoading = false;
    private volatile List<JelloWebManager.CookieSiteEntry> cookieSites = Collections.emptyList();
    private final Set<String> selectedCookieDomains = new LinkedHashSet<>();
    private final SimpleWebTextInput cookieSearchInput = new SimpleWebTextInput("Filter website domain (e.g. bilibili.com)...");
    private float cookieScrollOffset = 0.0F;
    private float cookieScrollTarget = 0.0F;
    private float cookieModalX;
    private float cookieModalY;
    private final float cookieModalW = 468.0F;
    private final float cookieModalH = 384.0F;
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
                || this.bookmarkModalOpen
                || this.cookieModalOpen
                || activeWebPageFocused
                || super.method13227();
    }

    @Override
    public JsonObject toConfigWithExtra(JsonObject config) {
        setWebPointerLock(false);
        resetCursorToArrow();
        if (!(MC.currentScreen instanceof com.mentalfrostbyte.jello.gui.impl.jello.ingame.holders.JelloWebHolder)) {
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
        this.vpY = snapToPhysicalPixel(this.cardY + TOPBAR_H, physScale);
        this.vpW = Math.max(64.0F, cardRight - this.vpX);
        this.vpH = Math.max(64.0F, cardBottom - this.vpY);

        this.syncWebView2Overlay();

        // Right window controls: | — □ ×
        float rightCursor = this.cardX + this.cardW - 10.0F;
        this.winBtnY = this.cardY + (TOPBAR_H - this.winBtnH) * 0.5F;
        this.btnCloseX = rightCursor - this.winBtnW;
        this.btnMaxX = this.btnCloseX - 4.0F - this.winBtnW;
        this.btnMinX = this.btnMaxX - 4.0F - this.winBtnW;
        float rightDividerX = this.btnMinX - 8.0F;

        // Top bar split between slanted tabs on the left and nav+capsule address bar in the middle-right
        float topContentLeft = this.cardX + SIDEBAR_W + 8.0F;
        float totalTopAvail = Math.max(200.0F, rightDividerX - 10.0F - topContentLeft);

        List<WebTab> tabs = this.webManager.getTabs();
        this.visibleTabCount = Math.max(1, tabs.size());

        // Leave a comfortable ~26px draggable titlebar grip gap between '+' new-tab and '<' back button when space allows
        float dragGripGap = totalTopAvail > 480.0F ? 28.0F : 10.0F;
        float maxTabZone = Math.max(120.0F, Math.min(totalTopAvail * 0.44F, totalTopAvail - 220.0F));
        float newTabSpace = 28.0F;
        float perTabIdeal = 140.0F;
        float rawStep = Math.min(perTabIdeal, (maxTabZone - newTabSpace) / (float) this.visibleTabCount);
        this.tabStepW = Math.max(56.0F, rawStep);
        this.tabDrawW = this.tabStepW + 7.0F;
        this.tabsStartX = topContentLeft;

        this.newTabBtnX = this.tabsStartX + this.tabStepW * this.visibleTabCount + 8.0F;
        this.newTabBtnY = this.cardY + (TOPBAR_H - 24.0F) * 0.5F;

        float navZoneStart = this.newTabBtnX + 24.0F + dragGripGap;
        this.navIconsY = this.cardY + (TOPBAR_H - 24.0F) * 0.5F;
        this.navBackX = navZoneStart;
        this.navFwdX = this.navBackX + 24.0F;
        this.navReloadX = this.navFwdX + 24.0F;

        this.addrBoxX = this.navReloadX + 28.0F;
        this.addrBoxY = this.cardY + (TOPBAR_H - this.addrBoxH) * 0.5F;
        this.addrBoxW = Math.max(84.0F, rightDividerX - 10.0F - this.addrBoxX);

        this.modalX = snapToPhysicalPixel(this.cardX + (this.cardW - this.modalW) * 0.5F, physScale);
        this.modalY = snapToPhysicalPixel(this.cardY + (this.cardH - this.modalH) * 0.5F, physScale);
        this.cookieModalX = snapToPhysicalPixel(this.cardX + (this.cardW - this.cookieModalW) * 0.5F, physScale);
        this.cookieModalY = snapToPhysicalPixel(this.cardY + (this.cardH - this.cookieModalH) * 0.5F, physScale);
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
        float vy = snapToPhysicalPixel(cy + TOPBAR_H, physScale);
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

        // Clear stuck mouse drag state immediately if Minecraft lost OS window focus (Alt+Tab / clicked another monitor)
        if (!MC.isGameFocused() && (this.heldMouseButtonsMask != 0 || this.activeDragButton >= 0
                || this.draggingWindowMove || this.activeResizeMask != EDGE_NONE || this.globePressActive)) {
            this.heldMouseButtonsMask = 0;
            this.activeDragButton = -1;
            this.draggingWindowMove = false;
            this.activeResizeMask = EDGE_NONE;
            this.globePressActive = false;
            this.addressInput.handleMouseRelease();
            this.modalTitleInput.handleMouseRelease();
            this.modalUrlInput.handleMouseRelease();
            this.cookieSearchInput.handleMouseRelease();
        }

        // Update mouse drag selection inside active text inputs
        if (this.cookieModalOpen) {
            if (this.cookieSearchInput.isFocused()) {
                this.cookieSearchInput.handleMouseDrag(this.cookieModalX + 20.0F, 10.0F, 12.0F, mx);
            }
        } else if (this.bookmarkModalOpen) {
            float fieldX = this.modalX + 20.0F;
            if (this.modalTitleInput.isFocused()) {
                this.modalTitleInput.handleMouseDrag(fieldX, 10.0F, 12.5F, mx);
            } else if (this.modalUrlInput.isFocused()) {
                this.modalUrlInput.handleMouseDrag(fieldX, 10.0F, 12.5F, mx);
            }
        } else if (this.addressInput.isFocused()) {
            this.addressInput.handleMouseDrag(this.addrBoxX, 13.0F, 12.5F, mx);
        }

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

        int hoverResizeMask = (!this.bookmarkModalOpen && !this.cookieModalOpen && !this.webManager.isMaximized()) ? hitTestResizeEdges(mx, my) : EDGE_NONE;

        boolean overViewport = !this.bookmarkModalOpen
                && !this.cookieModalOpen
                && hoverResizeMask == EDGE_NONE
                && mx >= this.vpX && mx < this.vpX + this.vpW
                && my >= this.vpY && my < this.vpY + this.vpH;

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

        if (this.bookmarkModalOpen) {
            if (isInside(mx, my, this.modalX + 20.0F, this.modalY + 62.0F, this.modalW - 40.0F, 32.0F)
                    || isInside(mx, my, this.modalX + 20.0F, this.modalY + 114.0F, this.modalW - 40.0F, 32.0F)) {
                desired = GuiManager.iBeamCursor;
            } else if (isOverModalButtonsOrPresets(mx, my)) {
                desired = GuiManager.pointingHandCursor;
            }
        } else if (hoverResizeMask != EDGE_NONE) {
            desired = cursorForResizeMask(hoverResizeMask);
        } else if (isInside(mx, my, this.addrBoxX, this.addrBoxY, this.addrBoxW, this.addrBoxH)) {
            desired = GuiManager.iBeamCursor;
        } else if (overViewport && browser != null) {
            int cefCursor = browser.getCursorType();
            if (cefCursor == Cursor.HAND_CURSOR) {
                desired = GuiManager.pointingHandCursor;
            } else if (cefCursor == Cursor.TEXT_CURSOR) {
                desired = GuiManager.iBeamCursor;
            } else {
                desired = GuiManager.arrowCursor;
            }
        } else if (isOverInteractiveChrome(mx, my)) {
            desired = GuiManager.pointingHandCursor;
        }

        applyGlfwCursor(desired);
    }

    private boolean isOverModalButtonsOrPresets(int mx, int my) {
        float btnY = this.modalY + this.modalH - 46.0F;
        if (isInside(mx, my, this.modalX + this.modalW - 186.0F, btnY, 76.0F, 30.0F)
                || isInside(mx, my, this.modalX + this.modalW - 100.0F, btnY, 80.0F, 30.0F)) {
            return true;
        }
        if (this.editingBookmarkIndex >= 0 && isInside(mx, my, this.modalX + 20.0F, btnY, 72.0F, 30.0F)) {
            return true;
        }
        float chipX = this.modalX + 20.0F;
        float chipY = this.modalY + 156.0F;
        for (BookmarkManager.PresetSite preset : BookmarkManager.QUICK_PRESETS) {
            float w = SkijaFontRenderer.getHarmonyTextWidth(preset.title, 11.5F, SkijaFontRenderer.FontWeight.REGULAR) + 16.0F;
            if (chipX + w > this.modalX + this.modalW - 20.0F) {
                break;
            }
            if (isInside(mx, my, chipX, chipY, w, 22.0F)) {
                return true;
            }
            chipX += w + 6.0F;
        }
        return false;
    }

    private boolean isOverInteractiveChrome(int mx, int my) {
        if (isInside(mx, my, this.cardX, this.cardY, SIDEBAR_W, TOPBAR_H)) {
            return true;
        }
        if (isInside(mx, my, this.cardX, this.cardY + this.cardH - ADD_CELL_H, SIDEBAR_W, ADD_CELL_H)) {
            return true;
        }
        if (hitTestBookmarkIndex(mx, my) >= 0) {
            return true;
        }
        if (hitTestTabIndex(mx, my) >= 0 || isInside(mx, my, this.newTabBtnX, this.newTabBtnY, 24.0F, 24.0F)) {
            return true;
        }
        if (isInside(mx, my, this.navBackX, this.navIconsY, 72.0F, 24.0F)) {
            return true;
        }
        return isInside(mx, my, this.btnMinX, this.winBtnY, (this.btnCloseX + this.winBtnW) - this.btnMinX, this.winBtnH);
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

        // Smooth bookmark & cookie list scroll interpolation
        if (Math.abs(this.bookmarkScrollOffset - this.bookmarkScrollTarget) > 0.1F) {
            float scrollLerp = 1.0F - (float) Math.pow(0.0002, dt);
            this.bookmarkScrollOffset += (this.bookmarkScrollTarget - this.bookmarkScrollOffset) * scrollLerp;
        } else {
            this.bookmarkScrollOffset = this.bookmarkScrollTarget;
        }
        if (Math.abs(this.cookieScrollOffset - this.cookieScrollTarget) > 0.1F) {
            float scrollLerp = 1.0F - (float) Math.pow(0.0002, dt);
            this.cookieScrollOffset += (this.cookieScrollTarget - this.cookieScrollOffset) * scrollLerp;
        } else {
            this.cookieScrollOffset = this.cookieScrollTarget;
        }

        recomputeGeometry();

        // Sync address bar text with active tab whenever not actively editing
        WebTab activeTab = this.webManager.getActiveTab();
        if (activeTab != null && !this.addressInput.isFocused()) {
            String effectiveUrl = activeTab.getEffectiveUrl();
            if (activeTab.id != this.lastSyncedTabId || !effectiveUrl.equals(this.lastSyncedAddressUrl)) {
                this.addressInput.setText(effectiveUrl);
                this.lastSyncedTabId = activeTab.id;
                this.lastSyncedAddressUrl = effectiveUrl;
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

        // 180ms easeOutBack opening animation -> snaps to EXACT 1.0F with ZERO CustomGuiScreen.method13224()
        // integer-division half-pixel drift or z=0 matrix collapse once settled!
        long openMs = Math.max(0L, nowMs - this.openTimestampMs);
        float openElapsed = Math.min(1.0F, (float) openMs / 180.0F);
        float currentScale;
        if (openElapsed >= 1.0F) {
            currentScale = 1.0F;
        } else {
            float easedScale = EasingFunctions.easeOutBack(openElapsed, 0.0F, 1.0F, 1.0F);
            currentScale = 0.84F + easedScale * 0.16F;
        }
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

            JelloWebManager.WebContextMenuRequest pendingCtx = this.webManager.pollContextMenuRequest();
            if (pendingCtx != null && !this.bookmarkModalOpen && !this.cookieModalOpen && !this.webPointerLocked) {
                openWebContextMenu(pendingCtx);
            }

            Boolean pendingPtrLock = this.webManager.pollPointerLockRequest();
            if (pendingPtrLock != null) {
                setWebPointerLock(pendingPtrLock);
            }

            drawWindowShell(openElapsed, currentScale, mx, my);

            if (this.webContextMenuOpen && !this.bookmarkModalOpen && !this.cookieModalOpen) {
                drawWebContextMenu(currentScale, mx, my);
            }

            if (this.bookmarkModalOpen) {
                drawBookmarkModal(currentScale, mx, my);
            }

            if (this.cookieModalOpen) {
                drawCookieCleanerModal(currentScale, mx, my);
            }
        } finally {
            if (pushedScaleMatrix) {
                GL11.glPopMatrix();
            }
        }

        super.draw(partialTicks);
    }

    // =========================================================================
    // Theme Palette Helpers (Light & Dark Mode)
    // =========================================================================

    private boolean isDark() {
        return this.webManager.isDarkMode();
    }

    private int colWindowBg() {
        return isDark() ? 0xFF16181F : 0xFFFAFBFD;
    }

    private int colChromeBg() {
        return isDark() ? 0xFF1E212B : 0xFFF1F3F7;
    }

    private int colDivider() {
        return isDark() ? 0xFF2D3242 : 0xFFE1E4EB;
    }

    private int colTabActive() {
        return isDark() ? 0xFF16181F : 0xFFFFFFFF;
    }

    private int colTabInactive() {
        return isDark() ? 0xFF262B38 : 0xFFE6E9F1;
    }

    private int colTabHover() {
        return isDark() ? 0xFF2F3545 : 0xFFEDF0F6;
    }

    private int colTabBorderActive() {
        return isDark() ? 0xFF363C4E : 0xFFD5DAE3;
    }

    private int colTabBorderInactive() {
        return isDark() ? 0xAA2F3546 : 0xB0D5DAE3;
    }

    private int colInkPrimary() {
        return isDark() ? 0xFFEEF1F7 : 0xFF252A34;
    }

    private int colInkSecondary() {
        return isDark() ? 0xFFA2AAB9 : 0xFF646C7E;
    }

    private int colInkMuted() {
        return isDark() ? 0xFF6C7487 : 0xFF98A0AF;
    }

    private int colInkDisabled() {
        return isDark() ? 0xFF474E60 : 0xFFBDC3CF;
    }

    private int colHoverPill() {
        return isDark() ? 0x26FFFFFF : 0x162C313C;
    }

    private int colAddressBg() {
        return isDark() ? 0xFF13151C : 0xFFFFFFFF;
    }

    private int colAddressBorder(boolean focused) {
        if (focused) {
            return 0xFF58A6FF;
        }
        return isDark() ? 0xFF32384A : 0xFFD8DCE6;
    }

    private int colAccent() {
        return isDark() ? COL_ACCENT_BLUE_DARK : COL_ACCENT_BLUE;
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    private void drawWindowShell(float fadeAlpha, float renderScale, int mx, int my) {
        // 1. Soft Jello 24px drop shadow around the floating rounded card
        RenderUtil.drawRoundedRect(
                this.cardX + 6.0F,
                this.cardY + 6.0F,
                this.cardW - 12.0F,
                this.cardH - 12.0F,
                24.0F,
                fadeAlpha * (isDark() ? 0.92F : 0.85F)
        );

        // 2. Main 16px rounded window surface
        WebTextureShader.drawRoundedRect4(
                this.cardX, this.cardY, this.cardW, this.cardH,
                WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS,
                colWindowBg()
        );

        // 3. Left Sidebar with 16px top-left & bottom-left corners
        WebTextureShader.drawRoundedRect4(
                this.cardX, this.cardY, SIDEBAR_W, this.cardH,
                WINDOW_RADIUS, 0.0F, 0.0F, WINDOW_RADIUS,
                colChromeBg()
        );

        // 4. Top Bar with 16px top-right corner
        WebTextureShader.drawRoundedRect4(
                this.cardX + SIDEBAR_W, this.cardY, this.cardW - SIDEBAR_W, TOPBAR_H,
                0.0F, WINDOW_RADIUS, 0.0F, 0.0F,
                colChromeBg()
        );

        // 5. Crisp 1px structural dividers
        int div = colDivider();
        RenderUtil.drawRect2(this.cardX + SIDEBAR_W - 1.0F, this.cardY, 1.0F, this.cardH, div);
        RenderUtil.drawRect2(this.cardX, this.cardY + TOPBAR_H - 1.0F, SIDEBAR_W, 1.0F, div);
        RenderUtil.drawRect2(this.cardX + SIDEBAR_W, this.cardY + TOPBAR_H - 1.0F, this.cardW - SIDEBAR_W, 1.0F, div);
        RenderUtil.drawRect2(this.cardX, this.cardY + this.cardH - ADD_CELL_H, SIDEBAR_W - 1.0F, 1.0F, div);

        // Subtle outer border ring in Dark Mode so the floating window pops against dark Minecraft nights
        if (isDark()) {
            WebTextureShader.drawRoundedRect4(
                    this.cardX, this.cardY, this.cardW, this.cardH,
                    WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS,
                    0x00000000, 0x553A4154, 1.0F
            );
        }

        // 6. Draw sub-regions (viewport first, then sidebar & topbar overlays so tooltips render cleanly on top!)
        drawMainViewport(renderScale, mx, my);
        drawTopBar(renderScale, mx, my);
        drawLeftSidebar(renderScale, mx, my);
    }

    private void drawLeftSidebar(float renderScale, int mx, int my) {
        WebTab activeTab = this.webManager.getActiveTab();
        boolean onHome = activeTab != null && activeTab.isHomeView();
        boolean dark = isDark();

        // ---- Top-Left Globe Cell (56×46px) — Click: Home | Right-click: Theme | Long-press (0.45s): Cookie Cleaner ----
        boolean globeHover = !this.bookmarkModalOpen && !this.cookieModalOpen && isInside(mx, my, this.cardX + 4.0F, this.cardY + 4.0F, SIDEBAR_W - 8.0F, TOPBAR_H - 8.0F);
        if (globeHover || onHome || this.globePressActive) {
            int pillBg = onHome
                    ? (globeHover ? 0x2E3B82F6 : 0x203B82F6)
                    : colHoverPill();
            WebTextureShader.drawRoundedRect(this.cardX + 10.0F, this.cardY + 5.5F, 36.0F, 35.0F, 9.5F, pillBg);
        }
        if (this.globePressActive && !this.globeLongPressTriggered) {
            float holdPct = Math.max(0.05F, Math.min(1.0F, (float) (System.currentTimeMillis() - this.globePressStartMs) / (float) GLOBE_LONG_PRESS_MS));
            WebTextureShader.drawRoundedRect(this.cardX + 11.0F, this.cardY + 37.5F, 34.0F * holdPct, 2.5F, 1.25F, colAccent());
        }
        int globeColor = (onHome || this.globePressActive) ? colAccent() : (globeHover ? colInkPrimary() : colInkSecondary());
        JelloWebIcons.drawGlobe(this.cardX + (SIDEBAR_W - 22.0F) * 0.5F, this.cardY + (TOPBAR_H - 22.0F) * 0.5F, 22.0F, globeColor);

        // ---- Bottom-Left Prominent Tactile '+' Add-Bookmark Button (36×36px inside 56×54px cell) ----
        float addCellTop = this.cardY + this.cardH - ADD_CELL_H;
        float plusBtnX = this.cardX + (SIDEBAR_W - BOOKMARK_ICON_SIZE) * 0.5F;
        float plusBtnY = addCellTop + (ADD_CELL_H - BOOKMARK_ICON_SIZE) * 0.5F;
        boolean plusHover = !this.bookmarkModalOpen && isInside(mx, my, plusBtnX - 2.0F, plusBtnY - 2.0F, BOOKMARK_ICON_SIZE + 4.0F, BOOKMARK_ICON_SIZE + 4.0F);

        // Soft drop shadow + subtle 3D bottom rim so the '+' button clearly pops as a tactile elevated action key!
        RenderUtil.drawRoundedRect(
                plusBtnX + 2.0F,
                plusBtnY + 3.5F,
                BOOKMARK_ICON_SIZE - 4.0F,
                BOOKMARK_ICON_SIZE - 4.0F,
                10.0F,
                plusHover ? 0.52F : 0.38F
        );
        int plusRimColor = dark
                ? (plusHover ? 0xFF2563EB : 0xFF1A1E28)
                : (plusHover ? 0xFF93C5FD : 0xFFC5CDDD);
        WebTextureShader.drawRoundedRect(plusBtnX, plusBtnY + 1.5F, BOOKMARK_ICON_SIZE, BOOKMARK_ICON_SIZE, 10.0F, plusRimColor);

        int plusSurface = dark
                ? (plusHover ? 0xFF333C52 : 0xFF2A3042)
                : (plusHover ? 0xFFF2F7FF : 0xFFFFFFFF);
        int plusBorder = dark
                ? (plusHover ? 0xFF60A5FA : 0xFF424B63)
                : (plusHover ? 0xFF7EB3FF : 0xFFD0D7E5);
        WebTextureShader.drawRoundedRectBorder(
                plusBtnX, plusBtnY, BOOKMARK_ICON_SIZE, BOOKMARK_ICON_SIZE,
                10.0F, plusSurface, plusBorder, plusHover ? 1.4F : 1.0F
        );
        int plusGlyphCol = dark
                ? (plusHover ? 0xFF93C5FD : 0xFF60A5FA)
                : (plusHover ? 0xFF2563EB : 0xFF3B82F6);
        JelloWebIcons.drawPlus(plusBtnX + 9.0F, plusBtnY + 9.0F, 18.0F, plusGlyphCol);

        // ---- Middle-to-Bottom Bookmark Strip (GROWS FROM BOTTOM TO TOP!) ----
        float stripTop = this.cardY + TOPBAR_H + 1.0F;
        float stripBottom = addCellTop - 1.0F;
        float stripH = Math.max(10.0F, stripBottom - stripTop);

        BookmarkManager bm = this.webManager.getBookmarkManager();
        List<BookmarkManager.BookmarkEntry> entries = bm.getBookmarks();
        int count = entries.size();

        float totalContentH = count * BOOKMARK_SLOT_PITCH + 8.0F;
        float maxScroll = Math.max(0.0F, totalContentH - stripH);
        this.bookmarkScrollTarget = Math.max(0.0F, Math.min(this.bookmarkScrollTarget, maxScroll));
        this.bookmarkScrollOffset = Math.max(0.0F, Math.min(this.bookmarkScrollOffset, maxScroll));

        BookmarkManager.BookmarkEntry hoveredBookmark = null;
        float hoveredBookmarkCenterY = 0.0F;

        RenderUtil.startScissor(this.cardX, stripTop, SIDEBAR_W - 1.0F, stripH);
        try {
            float iconX = this.cardX + (SIDEBAR_W - BOOKMARK_ICON_SIZE) * 0.5F;
            for (int i = 0; i < count; i++) {
                BookmarkManager.BookmarkEntry entry = entries.get(i);
                float iconY = stripBottom - 8.0F - BOOKMARK_ICON_SIZE - (i * BOOKMARK_SLOT_PITCH) + this.bookmarkScrollOffset;

                if (iconY + BOOKMARK_ICON_SIZE < stripTop - 8.0F || iconY > stripBottom + 8.0F) {
                    continue;
                }

                boolean slotHovered = !this.bookmarkModalOpen
                        && my >= stripTop && my <= stripBottom
                        && isInside(mx, my, iconX - 3.0F, iconY - 4.0F, BOOKMARK_ICON_SIZE + 8.0F, BOOKMARK_ICON_SIZE + 8.0F);

                // Base rounded 36×36px icon (radius 9.5px): real website favicon texture when available!
                Texture favTex = bm.pollFaviconTextureOnRenderThread(entry.url);
                if (favTex != null) {
                    int cardTileBg = dark ? 0xFF272C3A : 0xFFFFFFFF;
                    int cardTileBorder = dark ? 0xFF383F52 : 0xFFE1E5EE;
                    WebTextureShader.drawRoundedRectBorder(
                            iconX, iconY, BOOKMARK_ICON_SIZE, BOOKMARK_ICON_SIZE, 9.5F,
                            cardTileBg, cardTileBorder, 1.0F
                    );
                    int guard = BookmarkManager.getFaviconGuardPx();
                    float uMax = Math.max(1.0F, (float) (favTex.getImageWidth() - guard)) / (float) favTex.getTextureWidth();
                    float vMax = Math.max(1.0F, (float) (favTex.getImageHeight() - guard)) / (float) favTex.getTextureHeight();
                    WebTextureShader.drawClippedTexture4(
                            favTex.getTextureID(),
                            iconX, iconY, BOOKMARK_ICON_SIZE, BOOKMARK_ICON_SIZE,
                            9.5F, 9.5F, 9.5F, 9.5F,
                            iconX + 4.0F, iconY + 4.0F, BOOKMARK_ICON_SIZE - 8.0F, BOOKMARK_ICON_SIZE - 8.0F,
                            0.0F, 0.0F, uMax, vMax,
                            1.0F, 1.0F, 1.0F, 1.0F,
                            false
                    );
                } else {
                    WebTextureShader.drawRoundedRect(iconX, iconY, BOOKMARK_ICON_SIZE, BOOKMARK_ICON_SIZE, 9.5F, entry.accentColor);
                    float monoSize = entry.monogram.length() > 1 ? 13.5F : 15.5F;
                    float monoW = SkijaFontRenderer.getHarmonyTextWidth(entry.monogram, monoSize, SkijaFontRenderer.FontWeight.MEDIUM);
                    SkijaFontRenderer.drawHarmonyText(
                            entry.monogram,
                            iconX + (BOOKMARK_ICON_SIZE - monoW) * 0.5F,
                            iconY + (BOOKMARK_ICON_SIZE - monoSize) * 0.5F - 0.5F,
                            monoSize,
                            0xFFFFFFFF,
                            SkijaFontRenderer.FontWeight.MEDIUM,
                            renderScale
                    );
                }

                // Active URL left indicator pill
                if (activeTab != null && !activeTab.isHomeView()) {
                    String curHost = BookmarkManager.extractHost(activeTab.getEffectiveUrl());
                    String bmHost = BookmarkManager.extractHost(entry.url);
                    if (!curHost.isEmpty() && curHost.equals(bmHost)) {
                        WebTextureShader.drawRoundedRect(this.cardX + 2.5F, iconY + 8.0F, 3.0F, 20.0F, 1.5F, colAccent());
                    }
                }

                // HOVER STATE: subtle dim + sleek, pixel-snapped 14×14px coral-slate circular delete badge with crisp 8x micro-cross
                if (slotHovered) {
                    hoveredBookmark = entry;
                    hoveredBookmarkCenterY = iconY + BOOKMARK_ICON_SIZE * 0.5F;

                    WebTextureShader.drawRoundedRect(
                            iconX, iconY, BOOKMARK_ICON_SIZE, BOOKMARK_ICON_SIZE, 9.5F,
                            0x330F1219
                    );

                    float badgeSize = 14.0F;
                    float badgeX = Math.round(iconX + 25.0F);
                    float badgeY = Math.round(iconY - 4.0F);
                    boolean overDeleteBadge = isInside(mx, my, badgeX - 2.0F, badgeY - 2.0F, badgeSize + 4.0F, badgeSize + 4.0F);
                    int badgeFill = overDeleteBadge ? COL_DANGER_RED_HOVER : COL_DANGER_RED;

                    // Single-pass SDF rounded circle with 1.5px sidebar-matching ring + 8x-supersampled micro cross
                    WebTextureShader.drawRoundedRectBorder(
                            badgeX - 1.5F, badgeY - 1.5F, badgeSize + 3.0F, badgeSize + 3.0F,
                            (badgeSize + 3.0F) * 0.5F,
                            badgeFill, colChromeBg(), 1.5F
                    );
                    JelloWebIcons.drawBadgeCross(badgeX + 2.0F, badgeY + 2.0F, 10.0F, 0xFFFFFFFF);
                }
            }

            // Slim 3px rounded capsule scrollbar when bookmarks overflow strip height
            if (maxScroll > 0.5F) {
                float trackH = stripH - 10.0F;
                float thumbH = Math.max(20.0F, trackH * (stripH / totalContentH));
                float scrollRatio = this.bookmarkScrollOffset / maxScroll;
                float thumbY = (stripTop + 5.0F + trackH - thumbH) - scrollRatio * (trackH - thumbH);
                WebTextureShader.drawRoundedRect(this.cardX + SIDEBAR_W - 5.0F, thumbY, 3.0F, thumbH, 1.5F, 0x668C95A6);
            }
        } finally {
            RenderUtil.restoreScissor();
        }

        // Floating tooltip for top-left Globe (shows Dark/Light mode right-click & Cookie Cleaner hold hint!)
        if (globeHover) {
            String tip = dark
                    ? "Home  ·  Right-click: Light Mode  ·  Hold: Cookies"
                    : "Home  ·  Right-click: Dark Mode  ·  Hold: Cookies";
            drawSidebarTooltip(tip, this.cardY + TOPBAR_H * 0.5F, this.cardY + 6.0F, this.cardY + this.cardH - 6.0F, renderScale);
        } else if (plusHover) {
            drawSidebarTooltip("Add Bookmark", plusBtnY + BOOKMARK_ICON_SIZE * 0.5F, this.cardY + 6.0F, this.cardY + this.cardH - 6.0F, renderScale);
        } else if (hoveredBookmark != null) {
            String tip = hoveredBookmark.title + "  ·  Right-click to edit";
            drawSidebarTooltip(tip, hoveredBookmarkCenterY, stripTop + 2.0F, stripBottom - 2.0F, renderScale);
        }
    }

    private void drawSidebarTooltip(String tip, float centerY, float minY, float maxY, float renderScale) {
        float tipW = SkijaFontRenderer.getHarmonyTextWidth(tip, 12.0F, SkijaFontRenderer.FontWeight.MEDIUM) + 18.0F;
        float tipH = 24.0F;
        float tipX = this.cardX + SIDEBAR_W + 8.0F;
        float tipY = Math.max(minY, Math.min(maxY - tipH, centerY - tipH * 0.5F));
        WebTextureShader.drawRoundedRectBorder(tipX, tipY, tipW, tipH, 6.0F, 0xF21E232E, 0x38FFFFFF, 1.0F);
        SkijaFontRenderer.drawHarmonyText(
                tip,
                tipX + 9.0F,
                tipY + 5.5F,
                12.0F,
                0xFFF8FAFC,
                SkijaFontRenderer.FontWeight.MEDIUM,
                renderScale
        );
    }

    private void drawTopBar(float renderScale, int mx, int my) {
        List<WebTab> tabs = this.webManager.getTabs();
        int activeIdx = this.webManager.getActiveTabIndex();

        // ---- 1. Slanted Multi-Tabs (Inactive tabs first, then Active tab on top) ----
        float tabTopY = this.cardY + 8.0F;
        int tabH = TOPBAR_H - 8;

        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < tabs.size(); i++) {
                boolean isActive = (i == activeIdx);
                if ((pass == 0 && isActive) || (pass == 1 && !isActive)) {
                    continue;
                }
                WebTab tab = tabs.get(i);
                float tx = this.tabsStartX + i * this.tabStepW;
                boolean tabHover = !this.bookmarkModalOpen && hitTestTabIndex(mx, my) == i;

                int fill = isActive ? colTabActive() : (tabHover ? colTabHover() : colTabInactive());
                int border = isActive ? colTabBorderActive() : colTabBorderInactive();

                JelloWebIcons.drawSlantedTab(tx, tabTopY, Math.round(this.tabDrawW), tabH, this.tabSlantPx, fill, border, isActive);

                if (isActive) {
                    // Fuse active tab seamlessly into viewport background
                    RenderUtil.drawRect2(tx + 1.5F, this.cardY + TOPBAR_H - 1.5F, this.tabDrawW - 3.0F, 2.5F, colTabActive());
                }

                float closeSize = 15.0F;
                float closeX = tx + this.tabDrawW - this.tabSlantPx - closeSize - 4.0F;
                float closeY = tabTopY + (tabH - closeSize) * 0.5F + 0.5F;
                boolean closeHover = tabHover && isInside(mx, my, closeX - 1.0F, closeY - 1.0F, closeSize + 2.0F, closeSize + 2.0F);
                if (closeHover) {
                    WebTextureShader.drawRoundedRect(closeX, closeY, closeSize, closeSize, 4.5F, colHoverPill());
                }
                if (isActive || tabHover || this.tabStepW >= 95.0F) {
                    JelloWebIcons.drawSmallClose(
                            closeX + 2.5F,
                            closeY + 2.5F,
                            closeSize - 5.0F,
                            closeHover ? COL_DANGER_RED_HOVER : (isActive ? colInkSecondary() : colInkMuted())
                    );
                }

                float titlePadL = 11.0F;
                float maxTitleW = Math.max(16.0F, (closeX - 4.0F) - (tx + titlePadL));
                String displayTitle = truncateToWidth(tab.getDisplayTitle(), 12.0F, maxTitleW);
                SkijaFontRenderer.drawHarmonyText(
                        displayTitle,
                        tx + titlePadL,
                        tabTopY + (tabH - 12.0F) * 0.5F - 0.5F,
                        12.0F,
                        isActive ? colInkPrimary() : colInkSecondary(),
                        isActive ? SkijaFontRenderer.FontWeight.MEDIUM : SkijaFontRenderer.FontWeight.REGULAR,
                        renderScale
                );

                if (tab.isLoading() && !tab.isHomeView()) {
                    float pulse = 0.45F + 0.45F * (float) Math.sin((double) System.currentTimeMillis() / 180.0);
                    WebTextureShader.drawRoundedRect(
                            tx + 8.0F,
                            this.cardY + TOPBAR_H - 2.5F,
                            Math.max(16.0F, (this.tabDrawW - this.tabSlantPx - 16.0F) * pulse),
                            2.0F,
                            1.0F,
                            colAccent()
                    );
                }
            }
        }

        // Small '+' new-tab button right after the last slanted tab
        boolean newTabHover = !this.bookmarkModalOpen && isInside(mx, my, this.newTabBtnX, this.newTabBtnY, 24.0F, 24.0F);
        if (newTabHover) {
            WebTextureShader.drawRoundedRect(this.newTabBtnX, this.newTabBtnY, 24.0F, 24.0F, 6.0F, colHoverPill());
        }
        JelloWebIcons.drawPlus(this.newTabBtnX + 5.0F, this.newTabBtnY + 5.0F, 14.0F, newTabHover ? colInkPrimary() : colInkSecondary());

        // ---- 2. Micro Back / Forward / Reload Icons + Rounded Capsule Address Bar ----
        WebTab active = this.webManager.getActiveTab();
        boolean canBack = active != null && (active.canGoBack() || (active.isHomeView() && active.getBrowser() != null));
        boolean canFwd = active != null && active.canGoForward();
        boolean canReload = active != null && !active.isHomeView();

        boolean backHover = !this.bookmarkModalOpen && canBack && isInside(mx, my, this.navBackX, this.navIconsY, 22.0F, 24.0F);
        boolean fwdHover = !this.bookmarkModalOpen && canFwd && isInside(mx, my, this.navFwdX, this.navIconsY, 22.0F, 24.0F);
        boolean reloadHover = !this.bookmarkModalOpen && canReload && isInside(mx, my, this.navReloadX, this.navIconsY, 22.0F, 24.0F);

        if (backHover) {
            WebTextureShader.drawRoundedRect(this.navBackX, this.navIconsY + 1.0F, 22.0F, 22.0F, 6.0F, colHoverPill());
        }
        if (fwdHover) {
            WebTextureShader.drawRoundedRect(this.navFwdX, this.navIconsY + 1.0F, 22.0F, 22.0F, 6.0F, colHoverPill());
        }
        if (reloadHover) {
            WebTextureShader.drawRoundedRect(this.navReloadX, this.navIconsY + 1.0F, 22.0F, 22.0F, 6.0F, colHoverPill());
        }

        JelloWebIcons.drawBack(this.navBackX + 3.0F, this.navIconsY + 4.0F, 16.0F,
                canBack ? (backHover ? colInkPrimary() : colInkSecondary()) : colInkDisabled());
        JelloWebIcons.drawForward(this.navFwdX + 3.0F, this.navIconsY + 4.0F, 16.0F,
                canFwd ? (fwdHover ? colInkPrimary() : colInkSecondary()) : colInkDisabled());
        if (active != null && active.isLoading() && !active.isHomeView()) {
            JelloWebIcons.drawStop(this.navReloadX + 3.0F, this.navIconsY + 4.0F, 16.0F,
                    reloadHover ? colInkPrimary() : colInkSecondary());
        } else {
            JelloWebIcons.drawReload(this.navReloadX + 3.0F, this.navIconsY + 4.0F, 16.0F,
                    canReload ? (reloadHover ? colInkPrimary() : colInkSecondary()) : colInkDisabled());
        }

        // Pill-shaped rounded capsule address bar (height 28px, radius 14px)
        boolean addrFocused = this.addressInput.isFocused();
        int addrBorder = colAddressBorder(addrFocused);
        float addrBorderW = addrFocused ? 1.5F : 1.0F;
        if (addrFocused) {
            WebTextureShader.drawRoundedRect(this.addrBoxX - 2.0F, this.addrBoxY - 2.0F, this.addrBoxW + 4.0F, this.addrBoxH + 4.0F, 16.0F, 0x2458A6FF);
        }
        WebTextureShader.drawRoundedRectBorder(
                this.addrBoxX, this.addrBoxY, this.addrBoxW, this.addrBoxH,
                14.0F, colAddressBg(), addrBorder, addrBorderW
        );
        this.addressInput.drawContent(
                this.addrBoxX, this.addrBoxY, this.addrBoxW, this.addrBoxH,
                13.0F, 13.0F, 12.5F,
                colInkPrimary(), colInkMuted(), renderScale
        );

        // ---- 3. Right Vertical Divider '|' + Window Controls '—' '□' '×' ----
        float dividerX = this.btnMinX - 8.0F;
        RenderUtil.drawRect2(dividerX, this.cardY + (TOPBAR_H - 20.0F) * 0.5F, 1.0F, 20.0F, colDivider());

        boolean minHover = !this.bookmarkModalOpen && isInside(mx, my, this.btnMinX, this.winBtnY, this.winBtnW, this.winBtnH);
        boolean maxHover = !this.bookmarkModalOpen && isInside(mx, my, this.btnMaxX, this.winBtnY, this.winBtnW, this.winBtnH);
        boolean closeHover = !this.bookmarkModalOpen && isInside(mx, my, this.btnCloseX, this.winBtnY, this.winBtnW, this.winBtnH);

        if (minHover) {
            WebTextureShader.drawRoundedRect(this.btnMinX, this.winBtnY, this.winBtnW, this.winBtnH, 7.0F, colHoverPill());
        }
        if (maxHover) {
            WebTextureShader.drawRoundedRect(this.btnMaxX, this.winBtnY, this.winBtnW, this.winBtnH, 7.0F, colHoverPill());
        }
        if (closeHover) {
            WebTextureShader.drawRoundedRect(this.btnCloseX, this.winBtnY, this.winBtnW, this.winBtnH, 7.0F, COL_DANGER_RED);
        }

        JelloWebIcons.drawMinimize(this.btnMinX + 7.0F, this.winBtnY + 6.0F, 16.0F, minHover ? colInkPrimary() : colInkSecondary());
        JelloWebIcons.drawMaximize(this.btnMaxX + 7.0F, this.winBtnY + 6.0F, 16.0F, this.webManager.isMaximized(), maxHover ? colInkPrimary() : colInkSecondary());
        JelloWebIcons.drawWindowClose(this.btnCloseX + 7.0F, this.winBtnY + 6.0F, 16.0F, closeHover ? 0xFFFFFFFF : colInkSecondary());
    }

    private void drawMainViewport(float renderScale, int mx, int my) {
        WebTab activeTab = this.webManager.getActiveTab();
        if (activeTab == null || activeTab.isHomeView()) {
            drawHomeEmptyView(renderScale);
            return;
        }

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

        // If within 2 pixels of current vpW/vpH, snap to exact vpW/vpH for 1:1 texel alignment;
        // otherwise render unstretched 1:1 top-left anchored (cropping or leaving clean windowBG margin for ~20ms)
        boolean exactMatch = Math.abs(texLogicalW - this.vpW) <= 2.5F && Math.abs(texLogicalH - this.vpH) <= 2.5F;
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

        // Edge-style slim 2.5px loading progress bar at top of viewport
        if (activeTab.isLoading()) {
            float prog = Math.max(0.10F, Math.min(0.96F, activeTab.getLoadingProgress()));
            WebTextureShader.drawRoundedRect(this.vpX, this.vpY, this.vpW * prog, 2.5F, 1.25F, colAccent());
        }

        // Temporary Chrome-style zoom pill indicator in top-right of viewport ("125%")
        long zoomAgeMs = System.currentTimeMillis() - this.zoomHudTimestampMs;
        if (zoomAgeMs >= 0L && zoomAgeMs < 1300L) {
            float alpha = zoomAgeMs < 950L ? 1.0F : Math.max(0.0F, 1.0F - (zoomAgeMs - 950L) / 350.0F);
            String zoomText = this.zoomHudPercent + "%";
            float zw = SkijaFontRenderer.getHarmonyTextWidth(zoomText, 12.5F, SkijaFontRenderer.FontWeight.MEDIUM);
            float pillW = zw + 22.0F;
            float pillH = 26.0F;
            float pillX = this.vpX + this.vpW - pillW - 14.0F;
            float pillY = this.vpY + 12.0F;
            WebTextureShader.drawRoundedRectBorder(
                    pillX, pillY, pillW, pillH, 13.0F,
                    RenderUtil2.applyAlpha(0xEE1E232E, alpha * 0.94F),
                    RenderUtil2.applyAlpha(0x44FFFFFF, alpha * 0.35F),
                    1.0F
            );
            SkijaFontRenderer.drawHarmonyText(
                    zoomText,
                    pillX + (pillW - zw) * 0.5F,
                    pillY + 6.0F,
                    12.5F,
                    RenderUtil2.applyAlpha(0xFFF8FAFC, alpha),
                    SkijaFontRenderer.FontWeight.MEDIUM,
                    renderScale
            );
        }
    }

    private void drawHomeEmptyView(float renderScale) {
        String heroTitle = "Jello Web";
        float titleSize = 42.0F;
        float titleW = SkijaFontRenderer.getHarmonyTextWidth(heroTitle, titleSize, SkijaFontRenderer.FontWeight.LIGHT);
        float centerX = this.vpX + this.vpW * 0.5F;
        float centerY = this.vpY + this.vpH * 0.5F;

        SkijaFontRenderer.drawHarmonyText(
                heroTitle,
                centerX - titleW * 0.5F,
                centerY - 30.0F,
                titleSize,
                colInkPrimary(),
                SkijaFontRenderer.FontWeight.LIGHT,
                renderScale
        );

        String subtitle = "Enter a URL above or select a bookmark on the left";
        float subSize = 13.5F;
        float subW = SkijaFontRenderer.getHarmonyTextWidth(subtitle, subSize, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(
                subtitle,
                centerX - subW * 0.5F,
                centerY + 24.0F,
                subSize,
                colInkMuted(),
                SkijaFontRenderer.FontWeight.REGULAR,
                renderScale
        );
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
                colInkPrimary(),
                SkijaFontRenderer.FontWeight.LIGHT,
                renderScale
        );

        float barW = Math.min(320.0F, this.vpW - 80.0F);
        float barH = 6.0F;
        float barX = centerX - barW * 0.5F;
        float barY = centerY + 2.0F;

        WebTextureShader.drawRoundedRect(barX, barY, barW, barH, 3.0F, isDark() ? 0xFF282E3D : 0xFFE5E8F0);
        float progress = Math.max(0.06F, Math.min(1.0F, this.webManager.getProgressFraction()));
        WebTextureShader.drawRoundedRect(barX, barY, barW * progress, barH, 3.0F, colAccent());

        String status = this.webManager.getStatusMessage();
        float stW = SkijaFontRenderer.getHarmonyTextWidth(status, 12.5F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(
                status,
                centerX - stW * 0.5F,
                barY + 16.0F,
                12.5F,
                colInkSecondary(),
                SkijaFontRenderer.FontWeight.REGULAR,
                renderScale
        );
    }

    private void drawCefFailedView(float renderScale, int mx, int my) {
        float centerX = this.vpX + this.vpW * 0.5F;
        float centerY = this.vpY + this.vpH * 0.5F;

        String errTitle = "Unable to start Chromium runtime";
        float tw = SkijaFontRenderer.getHarmonyTextWidth(errTitle, 18.0F, SkijaFontRenderer.FontWeight.MEDIUM);
        SkijaFontRenderer.drawHarmonyText(errTitle, centerX - tw * 0.5F, centerY - 38.0F, 18.0F, colInkPrimary(), SkijaFontRenderer.FontWeight.MEDIUM, renderScale);

        String detail = this.webManager.getErrorMessage() != null ? this.webManager.getErrorMessage() : "Check network connection or jcef-bundle permissions.";
        String clipped = truncateToWidth(detail, 12.0F, this.vpW - 80.0F);
        float dw = SkijaFontRenderer.getHarmonyTextWidth(clipped, 12.0F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(clipped, centerX - dw * 0.5F, centerY - 10.0F, 12.0F, colInkMuted(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);

        float btnW = 96.0F;
        float btnH = 30.0F;
        float btnX = centerX - btnW * 0.5F;
        float btnY = centerY + 18.0F;
        boolean hover = !this.bookmarkModalOpen && isInside(mx, my, btnX, btnY, btnW, btnH);
        WebTextureShader.drawRoundedRect(btnX, btnY, btnW, btnH, 8.0F, hover ? 0xFF2563EB : COL_ACCENT_BLUE);
        String retry = "Retry";
        float rw = SkijaFontRenderer.getHarmonyTextWidth(retry, 12.5F, SkijaFontRenderer.FontWeight.MEDIUM);
        SkijaFontRenderer.drawHarmonyText(retry, centerX - rw * 0.5F, btnY + 8.0F, 12.5F, 0xFFFFFFFF, SkijaFontRenderer.FontWeight.MEDIUM, renderScale);
    }

    private void drawPageLoadingPlaceholder(WebTab tab, float renderScale) {
        float centerX = this.vpX + this.vpW * 0.5F;
        float centerY = this.vpY + this.vpH * 0.5F;
        String msg = "Loading " + BookmarkManager.extractHost(tab.getEffectiveUrl()) + "...";
        float mw = SkijaFontRenderer.getHarmonyTextWidth(msg, 13.5F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(msg, centerX - mw * 0.5F, centerY - 7.0F, 13.5F, colInkMuted(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);
    }

    private void drawBookmarkModal(float renderScale, int mx, int my) {
        boolean dark = isDark();
        boolean isEdit = this.editingBookmarkIndex >= 0;

        // Dimmed rounded overlay across the card
        WebTextureShader.drawRoundedRect4(
                this.cardX, this.cardY, this.cardW, this.cardH,
                WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS,
                dark ? 0x660B0D13 : 0x45181D26
        );

        int modalSurface = dark ? 0xFF1E222D : 0xFFFFFFFF;
        int modalBorder = dark ? 0xFF343B4E : COL_DIVIDER_LIGHT;
        int inputBg = dark ? 0xFF141720 : 0xFFF8FAFC;
        int inputIdleBorder = dark ? 0xFF32384A : 0xFFD8DCE6;

        RenderUtil.drawRoundedRect(this.modalX + 4.0F, this.modalY + 6.0F, this.modalW - 8.0F, this.modalH - 8.0F, 18.0F, dark ? 0.72F : 0.55F);
        WebTextureShader.drawRoundedRectBorder(
                this.modalX, this.modalY, this.modalW, this.modalH,
                14.0F, modalSurface, modalBorder, 1.0F
        );

        SkijaFontRenderer.drawHarmonyText(
                isEdit ? "Edit Bookmark" : "Add Bookmark",
                this.modalX + 20.0F,
                this.modalY + 18.0F,
                16.0F,
                colInkPrimary(),
                SkijaFontRenderer.FontWeight.MEDIUM,
                renderScale
        );

        // Name field
        SkijaFontRenderer.drawHarmonyText("Name", this.modalX + 20.0F, this.modalY + 45.0F, 11.5F, colInkSecondary(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);
        float fieldX = this.modalX + 20.0F;
        float fieldW = this.modalW - 40.0F;
        float titleBoxY = this.modalY + 62.0F;
        WebTextureShader.drawRoundedRectBorder(
                fieldX, titleBoxY, fieldW, 32.0F, 8.0F,
                inputBg,
                this.modalTitleInput.isFocused() ? 0xFF58A6FF : inputIdleBorder,
                this.modalTitleInput.isFocused() ? 1.5F : 1.0F
        );
        this.modalTitleInput.drawContent(fieldX, titleBoxY, fieldW, 32.0F, 10.0F, 10.0F, 12.5F, colInkPrimary(), colInkMuted(), renderScale);

        // URL field
        SkijaFontRenderer.drawHarmonyText("URL", this.modalX + 20.0F, this.modalY + 98.0F, 11.5F, colInkSecondary(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);
        float urlBoxY = this.modalY + 114.0F;
        WebTextureShader.drawRoundedRectBorder(
                fieldX, urlBoxY, fieldW, 32.0F, 8.0F,
                inputBg,
                this.modalUrlInput.isFocused() ? 0xFF58A6FF : inputIdleBorder,
                this.modalUrlInput.isFocused() ? 1.5F : 1.0F
        );
        this.modalUrlInput.drawContent(fieldX, urlBoxY, fieldW, 32.0F, 10.0F, 10.0F, 12.5F, colInkPrimary(), colInkMuted(), renderScale);

        // Quick preset chips
        float chipX = fieldX;
        float chipY = this.modalY + 156.0F;
        for (BookmarkManager.PresetSite preset : BookmarkManager.QUICK_PRESETS) {
            float cw = SkijaFontRenderer.getHarmonyTextWidth(preset.title, 11.5F, SkijaFontRenderer.FontWeight.REGULAR) + 16.0F;
            if (chipX + cw > this.modalX + this.modalW - 20.0F) {
                break;
            }
            boolean chipHover = isInside(mx, my, chipX, chipY, cw, 22.0F);
            int chipFill = dark
                    ? (chipHover ? 0xFF28354E : 0xFF262B38)
                    : (chipHover ? 0xFFEFF6FF : 0xFFF1F3F7);
            int chipBorder = dark
                    ? (chipHover ? 0xFF60A5FA : 0xFF363D50)
                    : (chipHover ? 0xFF93C5FD : 0xFFE2E6EE);
            WebTextureShader.drawRoundedRectBorder(chipX, chipY, cw, 22.0F, 11.0F, chipFill, chipBorder, 1.0F);
            SkijaFontRenderer.drawHarmonyText(
                    preset.title,
                    chipX + 8.0F,
                    chipY + 4.5F,
                    11.5F,
                    chipHover ? colAccent() : colInkSecondary(),
                    SkijaFontRenderer.FontWeight.REGULAR,
                    renderScale
            );
            chipX += cw + 6.0F;
        }

        // Footer buttons: optional Delete (in Edit mode on left) + Cancel & Save (on right)
        float btnY = this.modalY + this.modalH - 46.0F;

        if (isEdit) {
            float delX = this.modalX + 20.0F;
            boolean delHover = isInside(mx, my, delX, btnY, 72.0F, 30.0F);
            int delBg = dark
                    ? (delHover ? 0x40E5484D : 0x26E5484D)
                    : (delHover ? 0xFFFEE2E2 : 0xFFFEF2F2);
            int delBorder = delHover ? COL_DANGER_RED_HOVER : (dark ? 0x66E5484D : 0xFFFECACA);
            WebTextureShader.drawRoundedRectBorder(delX, btnY, 72.0F, 30.0F, 8.0F, delBg, delBorder, 1.0F);
            String delLbl = "Delete";
            float delW = SkijaFontRenderer.getHarmonyTextWidth(delLbl, 12.5F, SkijaFontRenderer.FontWeight.REGULAR);
            SkijaFontRenderer.drawHarmonyText(delLbl, delX + (72.0F - delW) * 0.5F, btnY + 8.0F, 12.5F,
                    dark ? 0xFFF87171 : 0xFFDC2626, SkijaFontRenderer.FontWeight.REGULAR, renderScale);
        }

        float cancelX = this.modalX + this.modalW - 186.0F;
        float saveX = this.modalX + this.modalW - 100.0F;

        boolean cancelHover = isInside(mx, my, cancelX, btnY, 76.0F, 30.0F);
        boolean saveHover = isInside(mx, my, saveX, btnY, 80.0F, 30.0F);

        int cancelBg = dark
                ? (cancelHover ? 0xFF323848 : 0xFF282D3B)
                : (cancelHover ? 0xFFE4E7EE : 0xFFF1F3F7);
        WebTextureShader.drawRoundedRect(cancelX, btnY, 76.0F, 30.0F, 8.0F, cancelBg);
        String cancelLbl = "Cancel";
        float cancelW = SkijaFontRenderer.getHarmonyTextWidth(cancelLbl, 12.5F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(cancelLbl, cancelX + (76.0F - cancelW) * 0.5F, btnY + 8.0F, 12.5F, colInkSecondary(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);

        boolean canSubmit = !this.modalUrlInput.getText().trim().isEmpty();
        int saveBg = canSubmit ? (saveHover ? 0xFF2563EB : COL_ACCENT_BLUE) : (dark ? 0xFF283A5E : 0xFF93C5FD);
        WebTextureShader.drawRoundedRect(saveX, btnY, 80.0F, 30.0F, 8.0F, saveBg);
        String saveLbl = "Save";
        float saveW = SkijaFontRenderer.getHarmonyTextWidth(saveLbl, 13.0F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(saveLbl, saveX + (80.0F - saveW) * 0.5F, btnY + 7.5F, 13.0F,
                canSubmit ? 0xFFFFFFFF : 0xAAFFFFFF, SkijaFontRenderer.FontWeight.REGULAR, renderScale);
    }

    private static final int COL_DIVIDER_LIGHT = 0xFFE1E4EB;

    // =========================================================================
    // Mouse & Keyboard Event Routing
    // =========================================================================

    @Override
    public boolean onClick(int rawMouseX, int rawMouseY, int mouseButton) {
        recomputeGeometry();
        int[] localMouse = toUnscaledCardSpace(rawMouseX, rawMouseY);
        int mx = localMouse[0];
        int my = localMouse[1];

        // 0. Cookie Cleaner Modal Active
        if (this.cookieModalOpen) {
            handleCookieModalClick(mx, my, mouseButton);
            return true;
        }

        // 1. Bookmark Modal Active
        if (this.bookmarkModalOpen) {
            handleModalClick(mx, my, mouseButton);
            return true;
        }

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

        // Unfocus address bar unless clicked inside it
        if (!isInside(mx, my, this.addrBoxX, this.addrBoxY, this.addrBoxW, this.addrBoxH)) {
            this.addressInput.setFocused(false, false);
        }

        // 2. Window Edge / Corner Resize Grab (when not maximized and left mouse button pressed on 7px border)
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT && !this.webManager.isMaximized()) {
            int resizeMask = hitTestResizeEdges(mx, my);
            // Don't hijack the top-right close button or bottom-left '+' button interior, only actual outer edges/corners
            boolean overWinControls = isInside(mx, my, this.btnMinX, this.winBtnY, (this.btnCloseX + this.winBtnW) - this.btnMinX, this.winBtnH);
            boolean overPlusBtn = isInside(mx, my, this.cardX + 10.0F, this.cardY + this.cardH - ADD_CELL_H + 9.0F, BOOKMARK_ICON_SIZE, BOOKMARK_ICON_SIZE);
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

        // Clicking outside viewport unfocuses browser keyboard capture
        this.browserViewportFocused = false;
        if (activeTab != null && activeTab.getBrowser() != null) {
            activeTab.getBrowser().setFocus(false);
        }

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

        // 5. Left Sidebar: Bottom-Up Bookmark Strip (Left-click = Delete Badge or Navigate, Right-click = Edit Bookmark Modal!)
        int bmIdx = hitTestBookmarkIndex(mx, my);
        if (bmIdx >= 0) {
            List<BookmarkManager.BookmarkEntry> entries = this.webManager.getBookmarkManager().getBookmarks();
            if (bmIdx < entries.size()) {
                if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                    openEditBookmarkModal(bmIdx, entries.get(bmIdx));
                    return true;
                }
                if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                    float addCellTop = this.cardY + this.cardH - ADD_CELL_H;
                    float stripBottom = addCellTop - 1.0F;
                    float iconX = this.cardX + (SIDEBAR_W - BOOKMARK_ICON_SIZE) * 0.5F;
                    float iconY = stripBottom - 8.0F - BOOKMARK_ICON_SIZE - (bmIdx * BOOKMARK_SLOT_PITCH) + this.bookmarkScrollOffset;

                    float badgeSize = 14.0F;
                    float badgeX = Math.round(iconX + 25.0F);
                    float badgeY = Math.round(iconY - 4.0F);

                    if (isInside(mx, my, badgeX - 2.0F, badgeY - 2.0F, badgeSize + 4.0F, badgeSize + 4.0F)) {
                        this.webManager.getBookmarkManager().removeBookmark(bmIdx);
                    } else {
                        BookmarkManager.BookmarkEntry chosen = entries.get(bmIdx);
                        WebTab target = this.webManager.getActiveTab();
                        if (target != null) {
                            target.navigate(chosen.url, this.webManager);
                            this.addressInput.setText(target.getEffectiveUrl());
                            this.lastSyncedAddressUrl = target.getEffectiveUrl();
                            this.browserViewportFocused = true;
                        }
                    }
                    return true;
                }
            }
        }

        if (mouseButton != GLFW.GLFW_MOUSE_BUTTON_LEFT && mouseButton != GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
            return super.onClick(rawMouseX, rawMouseY, mouseButton);
        }

        // 6. Address Bar
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && isInside(mx, my, this.addrBoxX, this.addrBoxY, this.addrBoxW, this.addrBoxH)) {
            this.addressInput.handleMouseClick(this.addrBoxX, this.addrBoxY, this.addrBoxW, this.addrBoxH, mx, my, 13.0F, 12.5F);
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

        // 8. Navigation Buttons: < > ↻
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT && activeTab != null) {
            if (isInside(mx, my, this.navBackX, this.navIconsY, 22.0F, 24.0F)) {
                activeTab.goBack();
                return true;
            }
            if (isInside(mx, my, this.navFwdX, this.navIconsY, 22.0F, 24.0F)) {
                activeTab.goForward();
                return true;
            }
            if (isInside(mx, my, this.navReloadX, this.navIconsY, 22.0F, 24.0F)) {
                activeTab.reloadOrStop();
                return true;
            }
        }

        // 9. Slanted Multi-Tabs & '+' New Tab Button
        int clickedTabIdx = hitTestTabIndex(mx, my);
        if (clickedTabIdx >= 0) {
            if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
                this.webManager.closeTab(clickedTabIdx, true);
                return true;
            }
            float tx = this.tabsStartX + clickedTabIdx * this.tabStepW;
            float tabTopY = this.cardY + 8.0F;
            int tabH = TOPBAR_H - 8;
            float closeSize = 15.0F;
            float closeX = tx + this.tabDrawW - this.tabSlantPx - closeSize - 4.0F;
            float closeY = tabTopY + (tabH - closeSize) * 0.5F + 0.5F;
            if (isInside(mx, my, closeX - 1.0F, closeY - 1.0F, closeSize + 2.0F, closeSize + 2.0F)) {
                this.webManager.closeTab(clickedTabIdx, true);
            } else {
                this.webManager.setActiveTabIndex(clickedTabIdx);
                WebTab newlyActive = this.webManager.getActiveTab();
                this.browserViewportFocused = newlyActive != null && !newlyActive.isHomeView();
            }
            return true;
        }
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && isInside(mx, my, this.newTabBtnX, this.newTabBtnY, 24.0F, 24.0F)) {
            this.webManager.createNewTab(null, true);
            this.addressInput.setText("");
            this.addressInput.setFocused(true, false);
            return true;
        }

        // 10. Left Sidebar: Bottom-Left '+' Add Bookmark
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && isInside(mx, my, this.cardX, this.cardY + this.cardH - ADD_CELL_H, SIDEBAR_W, ADD_CELL_H)) {
            openAddBookmarkModal();
            return true;
        }

        // 11. Empty Area of Top Bar (or empty strip of Left Sidebar) -> Drag to Move Window!
        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && (isInside(mx, my, this.cardX + SIDEBAR_W, this.cardY, this.cardW - SIDEBAR_W, TOPBAR_H)
                || isInside(mx, my, this.cardX, this.cardY + TOPBAR_H, SIDEBAR_W, this.cardH - TOPBAR_H - ADD_CELL_H))) {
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
        if (com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.isSupported()) {
            com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.getInstance().refocusParent();
        }

        if (mouseButton == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            this.addressInput.handleMouseRelease();
            this.modalTitleInput.handleMouseRelease();
            this.modalUrlInput.handleMouseRelease();
            this.cookieSearchInput.handleMouseRelease();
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
        if (scroll == 0.0F || this.bookmarkModalOpen) {
            return;
        }
        if (this.cookieModalOpen) {
            List<JelloWebManager.CookieSiteEntry> filtered = getFilteredCookieSites();
            float listH = this.cookieModalH - 166.0F;
            float maxScroll = Math.max(0.0F, filtered.size() * 40.0F - listH);
            this.cookieScrollTarget = Math.max(0.0F, Math.min(maxScroll, this.cookieScrollTarget - scroll * 38.0F));
            return;
        }

        int[] localMouse = toUnscaledCardSpace(
                Client.getInstance().guiManager.field41354[0],
                Client.getInstance().guiManager.field41354[1]
        );
        int mx = localMouse[0];
        int my = localMouse[1];

        // Scroll over Left Sidebar Bookmark Strip
        float stripTop = this.cardY + TOPBAR_H + 1.0F;
        float stripBottom = this.cardY + this.cardH - ADD_CELL_H - 1.0F;
        if (isInside(mx, my, this.cardX, stripTop, SIDEBAR_W, Math.max(10.0F, stripBottom - stripTop))) {
            float stripH = Math.max(10.0F, stripBottom - stripTop);
            int count = this.webManager.getBookmarkManager().getBookmarks().size();
            float maxScroll = Math.max(0.0F, count * BOOKMARK_SLOT_PITCH + 8.0F - stripH);
            this.bookmarkScrollTarget = Math.max(0.0F, Math.min(maxScroll, this.bookmarkScrollTarget + scroll * 32.0F));
            return;
        }

        // Scroll (or Ctrl + Wheel Page Zoom!) over Live Browser Viewport
        if (isInside(mx, my, this.vpX, this.vpY, this.vpW, this.vpH)) {
            WebTab activeTab = this.webManager.getActiveTab();
            LwjglCefBrowserOsr browser = (activeTab != null && !activeTab.isHomeView()) ? activeTab.getBrowser() : null;
            if (browser != null) {
                long winHandle = MC.getMainWindow().getHandle();
                boolean ctrlHeld = GLFW.glfwGetKey(winHandle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(winHandle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
                if (ctrlHeld) {
                    applyTabZoomDelta(activeTab, scroll > 0.0F ? 0.5 : -0.5);
                } else {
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

        // 0. Cookie Cleaner Modal Focus
        if (this.cookieModalOpen) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closeCookieCleanerModal();
                return;
            }
            if (this.cookieSearchInput.isFocused()) {
                this.cookieSearchInput.handleKeyPressed(keyCode, windowHandle);
                this.cookieScrollTarget = 0.0F;
                this.cookieScrollOffset = 0.0F;
            }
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

        // 1. Add / Edit Bookmark Modal Focus
        if (this.bookmarkModalOpen) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closeBookmarkModal();
                return;
            }
            if (keyCode == GLFW.GLFW_KEY_TAB) {
                if (this.modalTitleInput.isFocused()) {
                    this.modalTitleInput.setFocused(false, false);
                    this.modalUrlInput.setFocused(true, true);
                } else {
                    this.modalUrlInput.setFocused(false, false);
                    this.modalTitleInput.setFocused(true, true);
                }
                return;
            }
            if (this.modalTitleInput.isFocused() && this.modalTitleInput.handleKeyPressed(keyCode, windowHandle)) {
                submitBookmarkModal();
                return;
            }
            if (this.modalUrlInput.isFocused() && this.modalUrlInput.handleKeyPressed(keyCode, windowHandle)) {
                submitBookmarkModal();
                return;
            }
            return;
        }

        // Global Ctrl / Alt shortcuts (Edge parity: Ctrl+L, Ctrl+T, Ctrl+Shift+T, Ctrl+W, Ctrl+R, Ctrl+D, Ctrl+Tab, Alt+Left/Right, Zoom)
        boolean ctrl = (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS);
        boolean shift = (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS);
        boolean alt = (GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_LEFT_ALT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_RIGHT_ALT) == GLFW.GLFW_PRESS);

        if (this.webContextMenuOpen && keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.webContextMenuOpen = false;
            return;
        }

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

        if (ctrl && (!isCloudGamingTab || this.addressInput.isFocused())) {
            if (keyCode == GLFW.GLFW_KEY_L) {
                this.webContextMenuOpen = false;
                this.browserViewportFocused = false;
                this.addressInput.setFocused(true, true);
                return;
            }
            if (keyCode == GLFW.GLFW_KEY_T) {
                this.webContextMenuOpen = false;
                if (shift) {
                    if (this.webManager.reopenLastClosedTab()) {
                        this.browserViewportFocused = true;
                        return;
                    }
                }
                this.webManager.createNewTab(null, true);
                this.browserViewportFocused = false;
                this.addressInput.setText("");
                this.addressInput.setFocused(true, false);
                return;
            }
            if (keyCode == GLFW.GLFW_KEY_W) {
                this.webContextMenuOpen = false;
                this.webManager.closeTab(this.webManager.getActiveTabIndex(), true);
                return;
            }
            if (keyCode == GLFW.GLFW_KEY_D) {
                this.webContextMenuOpen = false;
                openAddBookmarkModal();
                return;
            }
            if (keyCode == GLFW.GLFW_KEY_TAB) {
                List<WebTab> allTabs = this.webManager.getTabs();
                if (allTabs.size() > 1) {
                    int cur = this.webManager.getActiveTabIndex();
                    int next = shift ? ((cur - 1 + allTabs.size()) % allTabs.size()) : ((cur + 1) % allTabs.size());
                    this.webManager.setActiveTabIndex(next);
                }
                return;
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
                        com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.getInstance().reload();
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

        // 2. Address Bar Focus
        if (this.addressInput.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                this.addressInput.setFocused(false, false);
                return;
            }
            if (this.addressInput.handleKeyPressed(keyCode, windowHandle)) {
                String typed = this.addressInput.getText().trim();
                this.addressInput.setFocused(false, false);
                WebTab active = this.webManager.getActiveTab();
                if (active != null && !typed.isEmpty()) {
                    active.navigate(typed, this.webManager);
                    this.addressInput.setText(active.getEffectiveUrl());
                    this.lastSyncedAddressUrl = active.getEffectiveUrl();
                    this.browserViewportFocused = true;
                }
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
        if (this.cookieModalOpen || this.bookmarkModalOpen || this.addressInput.isFocused()) {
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

        if (this.cookieModalOpen) {
            if (this.cookieSearchInput.isFocused()) {
                this.cookieSearchInput.handleCharTyped(chr, windowHandle);
                this.cookieScrollTarget = 0.0F;
                this.cookieScrollOffset = 0.0F;
            }
            return;
        }

        // While 3D cloud-game pointer lock or cloud gaming canvas is active, suppress ASCII printable char events
        // so games never treat WASD/1-4/E/Q/R as chat text, while still allowing CJK IME characters if user opens chat!
        WebTab active = this.webManager.getActiveTab();
        if (this.webPointerLocked || (isCloudGamingActiveTab(active) && chr < 128)) {
            return;
        }

        if (this.bookmarkModalOpen) {
            if (this.modalTitleInput.isFocused()) {
                this.modalTitleInput.handleCharTyped(chr, windowHandle);
            } else if (this.modalUrlInput.isFocused()) {
                this.modalUrlInput.handleCharTyped(chr, windowHandle);
            }
            return;
        }

        if (this.addressInput.isFocused()) {
            this.addressInput.handleCharTyped(chr, windowHandle);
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
        boolean dark = isDark();
        int bg = dark ? 0xF51F2430 : 0xFAFFFFFF;
        int border = dark ? 0xFF363E52 : 0xFFD9DEE8;
        RenderUtil.drawRoundedRect(this.ctxMenuX + 3.0F, this.ctxMenuY + 4.0F, this.ctxMenuW - 6.0F, this.ctxMenuH - 6.0F, 14.0F, dark ? 0.65F : 0.42F);
        WebTextureShader.drawRoundedRectBorder(this.ctxMenuX, this.ctxMenuY, this.ctxMenuW, this.ctxMenuH, 10.0F, bg, border, 1.0F);

        float curY = this.ctxMenuY + 5.0F;
        for (ContextMenuItem item : this.ctxMenuItems) {
            if (item.separatorBefore) {
                RenderUtil.drawRect2(this.ctxMenuX + 8.0F, curY + 3.0F, this.ctxMenuW - 16.0F, 1.0F, colDivider());
                curY += 7.0F;
            }
            boolean hover = isInside(mx, my, this.ctxMenuX + 4.0F, curY, this.ctxMenuW - 8.0F, 26.0F);
            if (hover) {
                WebTextureShader.drawRoundedRect(this.ctxMenuX + 5.0F, curY + 1.0F, this.ctxMenuW - 10.0F, 24.0F, 6.0F,
                        dark ? 0xFF2B3448 : 0xFFEFF4FF);
            }
            SkijaFontRenderer.drawHarmonyText(
                    item.label,
                    this.ctxMenuX + 13.0F,
                    curY + 6.5F,
                    12.0F,
                    hover ? colAccent() : colInkPrimary(),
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
                        colInkMuted(),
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

    // =========================================================================
    // Selective Per-Website Cookie Cleaner Modal (Long-Press Top-Left Globe)
    // =========================================================================

    private void openCookieCleanerModal() {
        this.webContextMenuOpen = false;
        this.bookmarkModalOpen = false;
        this.addressInput.setFocused(false, false);
        this.browserViewportFocused = false;
        this.cookieModalOpen = true;
        this.cookieScrollOffset = 0.0F;
        this.cookieScrollTarget = 0.0F;
        this.cookieSearchInput.setText("");
        this.cookieSearchInput.setFocused(false, false);
        this.selectedCookieDomains.clear();
        refreshCookieSites();
    }

    private void closeCookieCleanerModal() {
        this.cookieModalOpen = false;
        this.cookieSearchInput.setFocused(false, false);
        this.selectedCookieDomains.clear();
    }

    private void refreshCookieSites() {
        this.cookieScanLoading = true;
        this.webManager.scanCookieSitesAsync(sites -> {
            com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.log(
                    "cookie modal refresh sites=" + (sites == null ? -1 : sites.size()));
            this.cookieSites = sites != null ? sites : Collections.emptyList();
            Set<String> valid = new LinkedHashSet<>();
            for (JelloWebManager.CookieSiteEntry e : this.cookieSites) {
                valid.add(e.siteDomain);
            }
            synchronized (this.selectedCookieDomains) {
                this.selectedCookieDomains.retainAll(valid);
            }
            this.cookieScanLoading = false;
        });
    }

    private List<JelloWebManager.CookieSiteEntry> getFilteredCookieSites() {
        List<JelloWebManager.CookieSiteEntry> all = this.cookieSites;
        String q = this.cookieSearchInput.getText().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return all;
        }
        List<JelloWebManager.CookieSiteEntry> out = new ArrayList<>();
        for (JelloWebManager.CookieSiteEntry e : all) {
            if (e.siteDomain.toLowerCase(Locale.ROOT).contains(q)
                    || e.sampleNames.toLowerCase(Locale.ROOT).contains(q)) {
                out.add(e);
            }
        }
        return out;
    }

    private void drawCookieCleanerModal(float renderScale, int mx, int my) {
        boolean dark = isDark();

        // Dimmed rounded overlay across the card
        WebTextureShader.drawRoundedRect4(
                this.cardX, this.cardY, this.cardW, this.cardH,
                WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS, WINDOW_RADIUS,
                dark ? 0x720B0D13 : 0x50181D26
        );

        int surface = dark ? 0xFF1E222D : 0xFFFFFFFF;
        int border = dark ? 0xFF343B4E : COL_DIVIDER_LIGHT;
        int inputBg = dark ? 0xFF141720 : 0xFFF8FAFC;
        int inputBorder = dark ? 0xFF32384A : 0xFFD8DCE6;

        float x = this.cookieModalX;
        float y = this.cookieModalY;
        float w = this.cookieModalW;
        float h = this.cookieModalH;

        RenderUtil.drawRoundedRect(x + 4.0F, y + 6.0F, w - 8.0F, h - 8.0F, 18.0F, dark ? 0.76F : 0.58F);
        WebTextureShader.drawRoundedRectBorder(x, y, w, h, 14.0F, surface, border, 1.0F);

        // Header title + count badge + quick action pills (Select All / None / Refresh)
        SkijaFontRenderer.drawHarmonyText(
                "Website Cookies",
                x + 20.0F,
                y + 17.0F,
                16.0F,
                colInkPrimary(),
                SkijaFontRenderer.FontWeight.MEDIUM,
                renderScale
        );

        List<JelloWebManager.CookieSiteEntry> filtered = getFilteredCookieSites();
        int totalCookies = 0;
        for (JelloWebManager.CookieSiteEntry e : this.cookieSites) {
            totalCookies += e.cookieCount;
        }
        String subSummary = this.cookieSites.size() + " sites · " + totalCookies + " cookies";
        SkijaFontRenderer.drawHarmonyText(
                subSummary,
                x + 20.0F,
                y + 37.5F,
                11.5F,
                colInkMuted(),
                SkijaFontRenderer.FontWeight.REGULAR,
                renderScale
        );

        // Top-right mini action buttons: [Select All] [Clear] [↻]
        float actY = y + 18.0F;
        float refreshX = x + w - 20.0F - 56.0F;
        float clearSelX = refreshX - 6.0F - 52.0F;
        float selAllX = clearSelX - 6.0F - 68.0F;

        drawMiniActionChip("Select All", selAllX, actY, 68.0F, 24.0F, mx, my, dark, renderScale);
        drawMiniActionChip("None", clearSelX, actY, 52.0F, 24.0F, mx, my, dark, renderScale);
        drawMiniActionChip("Refresh", refreshX, actY, 56.0F, 24.0F, mx, my, dark, renderScale);

        // Search filter input box
        float searchX = x + 20.0F;
        float searchY = y + 58.0F;
        float searchW = w - 40.0F;
        WebTextureShader.drawRoundedRectBorder(
                searchX, searchY, searchW, 30.0F, 8.0F,
                inputBg,
                this.cookieSearchInput.isFocused() ? 0xFF58A6FF : inputBorder,
                this.cookieSearchInput.isFocused() ? 1.5F : 1.0F
        );
        this.cookieSearchInput.drawContent(searchX, searchY, searchW, 30.0F, 10.0F, 10.0F, 12.0F, colInkPrimary(), colInkMuted(), renderScale);

        // Scrollable Website List Box
        float listX = x + 20.0F;
        float listY = y + 98.0F;
        float listW = w - 40.0F;
        float listH = h - 158.0F;
        WebTextureShader.drawRoundedRectBorder(
                listX, listY, listW, listH, 10.0F,
                dark ? 0xFF151821 : 0xFFF7F9FC,
                border, 1.0F
        );

        float rowH = 40.0F;
        float maxScroll = Math.max(0.0F, filtered.size() * rowH - listH);
        this.cookieScrollTarget = Math.max(0.0F, Math.min(this.cookieScrollTarget, maxScroll));
        this.cookieScrollOffset = Math.max(0.0F, Math.min(this.cookieScrollOffset, maxScroll));

        RenderUtil.startScissor(listX + 1.0F, listY + 1.0F, listW - 2.0F, listH - 2.0F);
        try {
            if (this.cookieScanLoading) {
                String loadingTxt = "Scanning Chromium cookie store...";
                float lw = SkijaFontRenderer.getHarmonyTextWidth(loadingTxt, 12.5F, SkijaFontRenderer.FontWeight.REGULAR);
                SkijaFontRenderer.drawHarmonyText(loadingTxt, listX + (listW - lw) * 0.5F, listY + listH * 0.5F - 7.0F,
                        12.5F, colInkMuted(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);
            } else if (filtered.isEmpty()) {
                String emptyTxt = this.cookieSites.isEmpty() ? "No cookies stored yet" : "No matching websites";
                float ew = SkijaFontRenderer.getHarmonyTextWidth(emptyTxt, 12.5F, SkijaFontRenderer.FontWeight.REGULAR);
                SkijaFontRenderer.drawHarmonyText(emptyTxt, listX + (listW - ew) * 0.5F, listY + listH * 0.5F - 7.0F,
                        12.5F, colInkMuted(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);
            } else {
                for (int i = 0; i < filtered.size(); i++) {
                    JelloWebManager.CookieSiteEntry site = filtered.get(i);
                    float ry = listY + i * rowH - this.cookieScrollOffset;
                    if (ry + rowH < listY || ry > listY + listH) {
                        continue;
                    }

                    boolean checked;
                    synchronized (this.selectedCookieDomains) {
                        checked = this.selectedCookieDomains.contains(site.siteDomain);
                    }
                    boolean rowHover = my >= listY && my <= listY + listH
                            && isInside(mx, my, listX + 2.0F, ry + 1.0F, listW - 8.0F, rowH - 2.0F);

                    if (checked || rowHover) {
                        int rowFill = checked
                                ? (dark ? 0x283B82F6 : 0x1A3B82F6)
                                : (dark ? 0x16FFFFFF : 0x0E1E293B);
                        WebTextureShader.drawRoundedRect(listX + 4.0F, ry + 2.0F, listW - 10.0F, rowH - 4.0F, 7.0F, rowFill);
                    }

                    // Checkbox (16×16px)
                    float cbX = listX + 12.0F;
                    float cbY = ry + (rowH - 16.0F) * 0.5F;
                    if (checked) {
                        WebTextureShader.drawRoundedRect(cbX, cbY, 16.0F, 16.0F, 4.5F, colAccent());
                        // Crisp checkmark tick
                        SkijaFontRenderer.drawHarmonyText("✓", cbX + 3.2F, cbY + 1.2F, 12.0F, 0xFFFFFFFF, SkijaFontRenderer.FontWeight.MEDIUM, renderScale);
                    } else {
                        WebTextureShader.drawRoundedRectBorder(
                                cbX, cbY, 16.0F, 16.0F, 4.5F,
                                dark ? 0xFF1F2432 : 0xFFFFFFFF,
                                rowHover ? colAccent() : (dark ? 0xFF434C63 : 0xFFCBD5E1),
                                1.2F
                        );
                    }

                    // Cookie count badge on right
                    String countTxt = site.cookieCount + (site.cookieCount == 1 ? " cookie" : " cookies");
                    float countW = SkijaFontRenderer.getHarmonyTextWidth(countTxt, 11.0F, SkijaFontRenderer.FontWeight.MEDIUM) + 14.0F;
                    float badgeX = listX + listW - countW - 12.0F;
                    float badgeY = ry + (rowH - 20.0F) * 0.5F;
                    WebTextureShader.drawRoundedRect(
                            badgeX, badgeY, countW, 20.0F, 10.0F,
                            dark ? 0xFF252B3B : 0xFFE8EDF5
                    );
                    SkijaFontRenderer.drawHarmonyText(
                            countTxt,
                            badgeX + 7.0F,
                            badgeY + 4.0F,
                            11.0F,
                            checked ? colAccent() : colInkSecondary(),
                            SkijaFontRenderer.FontWeight.MEDIUM,
                            renderScale
                    );

                    // Website domain + sample cookie names
                    float textLeft = cbX + 26.0F;
                    float maxTextW = Math.max(60.0F, badgeX - 10.0F - textLeft);
                    String domainStr = truncateToWidth(site.siteDomain, 12.5F, maxTextW);
                    SkijaFontRenderer.drawHarmonyText(
                            domainStr,
                            textLeft,
                            ry + 6.0F,
                            12.5F,
                            colInkPrimary(),
                            SkijaFontRenderer.FontWeight.MEDIUM,
                            renderScale
                    );
                    String keysStr = truncateToWidth(site.sampleNames.isEmpty() ? "Session / Auth Cookies" : site.sampleNames, 10.5F, maxTextW);
                    SkijaFontRenderer.drawHarmonyText(
                            keysStr,
                            textLeft,
                            ry + 22.5F,
                            10.5F,
                            colInkMuted(),
                            SkijaFontRenderer.FontWeight.REGULAR,
                            renderScale
                    );
                }

                if (maxScroll > 0.5F) {
                    float trackH = listH - 10.0F;
                    float totalH = filtered.size() * rowH;
                    float thumbH = Math.max(22.0F, trackH * (listH / totalH));
                    float thumbY = listY + 5.0F + (this.cookieScrollOffset / maxScroll) * (trackH - thumbH);
                    WebTextureShader.drawRoundedRect(listX + listW - 5.5F, thumbY, 3.0F, thumbH, 1.5F, 0x778C95A6);
                }
            }
        } finally {
            RenderUtil.restoreScissor();
        }

        // Footer: Selected count + [Close] & [Delete Selected (N)]
        float btnY = y + h - 44.0F;
        int selectedCount;
        synchronized (this.selectedCookieDomains) {
            selectedCount = this.selectedCookieDomains.size();
        }

        String selHint = selectedCount > 0 ? (selectedCount + " site(s) selected") : "Select websites above to clear";
        SkijaFontRenderer.drawHarmonyText(selHint, x + 20.0F, btnY + 8.5F, 12.0F,
                selectedCount > 0 ? colAccent() : colInkMuted(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);

        String delLabel = selectedCount > 0 ? ("Delete Selected (" + selectedCount + ")") : "Delete Selected";
        float delBtnW = Math.max(128.0F, SkijaFontRenderer.getHarmonyTextWidth(delLabel, 12.5F, SkijaFontRenderer.FontWeight.MEDIUM) + 26.0F);
        float delBtnX = x + w - 20.0F - delBtnW;
        float closeBtnW = 74.0F;
        float closeBtnX = delBtnX - 8.0F - closeBtnW;

        boolean closeHover = isInside(mx, my, closeBtnX, btnY, closeBtnW, 30.0F);
        int closeBg = dark ? (closeHover ? 0xFF323848 : 0xFF282D3B) : (closeHover ? 0xFFE4E7EE : 0xFFF1F3F7);
        WebTextureShader.drawRoundedRect(closeBtnX, btnY, closeBtnW, 30.0F, 8.0F, closeBg);
        float closeLw = SkijaFontRenderer.getHarmonyTextWidth("Close", 12.5F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText("Close", closeBtnX + (closeBtnW - closeLw) * 0.5F, btnY + 8.0F, 12.5F,
                colInkSecondary(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);

        boolean canDelete = selectedCount > 0 && !this.cookieScanLoading;
        boolean delHover = canDelete && isInside(mx, my, delBtnX, btnY, delBtnW, 30.0F);
        int delBg = canDelete
                ? (delHover ? COL_DANGER_RED_HOVER : COL_DANGER_RED)
                : (dark ? 0xFF35242A : 0xFFF3D4D6);
        WebTextureShader.drawRoundedRect(delBtnX, btnY, delBtnW, 30.0F, 8.0F, delBg);
        float delLw = SkijaFontRenderer.getHarmonyTextWidth(delLabel, 12.5F, SkijaFontRenderer.FontWeight.MEDIUM);
        SkijaFontRenderer.drawHarmonyText(delLabel, delBtnX + (delBtnW - delLw) * 0.5F, btnY + 8.0F, 12.5F,
                canDelete ? 0xFFFFFFFF : (dark ? 0x88FFFFFF : 0x99994448),
                SkijaFontRenderer.FontWeight.MEDIUM, renderScale);
    }

    private void drawMiniActionChip(String label, float x, float y, float w, float h, int mx, int my, boolean dark, float renderScale) {
        boolean hover = isInside(mx, my, x, y, w, h);
        int bg = dark ? (hover ? 0xFF2D364B : 0xFF252A38) : (hover ? 0xFFE8F0FE : 0xFFF1F3F7);
        int bdr = dark ? (hover ? 0xFF60A5FA : 0xFF363D50) : (hover ? 0xFF93C5FD : 0xFFE2E6EE);
        WebTextureShader.drawRoundedRectBorder(x, y, w, h, 7.0F, bg, bdr, 1.0F);
        float tw = SkijaFontRenderer.getHarmonyTextWidth(label, 11.5F, SkijaFontRenderer.FontWeight.REGULAR);
        SkijaFontRenderer.drawHarmonyText(label, x + (w - tw) * 0.5F, y + 5.5F, 11.5F,
                hover ? colAccent() : colInkSecondary(), SkijaFontRenderer.FontWeight.REGULAR, renderScale);
    }

    private void handleCookieModalClick(int mx, int my, int mouseButton) {
        if (mouseButton != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return;
        }
        float x = this.cookieModalX;
        float y = this.cookieModalY;
        float w = this.cookieModalW;
        float h = this.cookieModalH;

        if (!isInside(mx, my, x, y, w, h)) {
            closeCookieCleanerModal();
            return;
        }

        // Search input focus
        float searchX = x + 20.0F;
        float searchY = y + 58.0F;
        float searchW = w - 40.0F;
        if (isInside(mx, my, searchX, searchY, searchW, 30.0F)) {
            this.cookieSearchInput.handleMouseClick(searchX, searchY, searchW, 30.0F, mx, my, 10.0F, 12.0F);
            return;
        } else {
            this.cookieSearchInput.setFocused(false, false);
        }

        // Top-right mini action chips: [Select All] [None] [Refresh]
        float actY = y + 18.0F;
        float refreshX = x + w - 20.0F - 56.0F;
        float clearSelX = refreshX - 6.0F - 52.0F;
        float selAllX = clearSelX - 6.0F - 68.0F;

        List<JelloWebManager.CookieSiteEntry> filtered = getFilteredCookieSites();
        if (isInside(mx, my, selAllX, actY, 68.0F, 24.0F)) {
            synchronized (this.selectedCookieDomains) {
                for (JelloWebManager.CookieSiteEntry e : filtered) {
                    this.selectedCookieDomains.add(e.siteDomain);
                }
            }
            return;
        }
        if (isInside(mx, my, clearSelX, actY, 52.0F, 24.0F)) {
            synchronized (this.selectedCookieDomains) {
                this.selectedCookieDomains.clear();
            }
            return;
        }
        if (isInside(mx, my, refreshX, actY, 56.0F, 24.0F)) {
            refreshCookieSites();
            return;
        }

        // Website list row toggle
        float listX = x + 20.0F;
        float listY = y + 98.0F;
        float listW = w - 40.0F;
        float listH = h - 158.0F;
        if (isInside(mx, my, listX, listY, listW, listH) && !this.cookieScanLoading) {
            int idx = (int) Math.floor((my - listY + this.cookieScrollOffset) / 40.0F);
            if (idx >= 0 && idx < filtered.size()) {
                String domain = filtered.get(idx).siteDomain;
                synchronized (this.selectedCookieDomains) {
                    if (!this.selectedCookieDomains.remove(domain)) {
                        this.selectedCookieDomains.add(domain);
                    }
                }
            }
            return;
        }

        // Footer buttons: [Close] & [Delete Selected (N)]
        float btnY = y + h - 44.0F;
        int selectedCount;
        Set<String> toDelete;
        synchronized (this.selectedCookieDomains) {
            selectedCount = this.selectedCookieDomains.size();
            toDelete = new LinkedHashSet<>(this.selectedCookieDomains);
        }
        String delLabel = selectedCount > 0 ? ("Delete Selected (" + selectedCount + ")") : "Delete Selected";
        float delBtnW = Math.max(128.0F, SkijaFontRenderer.getHarmonyTextWidth(delLabel, 12.5F, SkijaFontRenderer.FontWeight.MEDIUM) + 26.0F);
        float delBtnX = x + w - 20.0F - delBtnW;
        float closeBtnW = 74.0F;
        float closeBtnX = delBtnX - 8.0F - closeBtnW;

        if (isInside(mx, my, closeBtnX, btnY, closeBtnW, 30.0F)) {
            closeCookieCleanerModal();
            return;
        }
        if (selectedCount > 0 && !this.cookieScanLoading && isInside(mx, my, delBtnX, btnY, delBtnW, 30.0F)) {
            this.cookieScanLoading = true;
            this.webManager.deleteCookiesForSites(toDelete, () -> {
                synchronized (this.selectedCookieDomains) {
                    this.selectedCookieDomains.clear();
                }
                refreshCookieSites();
            });
        }
    }

    // =========================================================================
    // Modal & Lifecycle Helpers
    // =========================================================================

    private void openAddBookmarkModal() {
        this.addressInput.setFocused(false, false);
        this.browserViewportFocused = false;
        this.editingBookmarkIndex = -1;
        WebTab active = this.webManager.getActiveTab();
        if (active != null && !active.isHomeView() && !active.getEffectiveUrl().isEmpty()) {
            this.modalTitleInput.setText(active.getDisplayTitle());
            this.modalUrlInput.setText(active.getEffectiveUrl());
            this.modalTitleInput.setFocused(true, true);
            this.modalUrlInput.setFocused(false, false);
        } else {
            this.modalTitleInput.setText("");
            this.modalUrlInput.setText("");
            this.modalUrlInput.setFocused(true, false);
            this.modalTitleInput.setFocused(false, false);
        }
        this.bookmarkModalOpen = true;
    }

    private void openEditBookmarkModal(int index, BookmarkManager.BookmarkEntry entry) {
        if (entry == null) {
            return;
        }
        this.addressInput.setFocused(false, false);
        this.browserViewportFocused = false;
        this.editingBookmarkIndex = index;
        this.modalTitleInput.setText(entry.title);
        this.modalUrlInput.setText(entry.url);
        this.modalTitleInput.setFocused(true, true);
        this.modalUrlInput.setFocused(false, false);
        this.bookmarkModalOpen = true;
    }

    private void closeBookmarkModal() {
        this.bookmarkModalOpen = false;
        this.editingBookmarkIndex = -1;
        this.modalTitleInput.setFocused(false, false);
        this.modalUrlInput.setFocused(false, false);
    }

    private void submitBookmarkModal() {
        String rawUrl = this.modalUrlInput.getText().trim();
        if (rawUrl.isEmpty()) {
            return;
        }
        String rawTitle = this.modalTitleInput.getText().trim();
        if (this.editingBookmarkIndex >= 0) {
            this.webManager.getBookmarkManager().updateBookmark(this.editingBookmarkIndex, rawTitle, rawUrl);
        } else {
            this.webManager.getBookmarkManager().addBookmark(rawTitle, rawUrl);
        }
        closeBookmarkModal();
    }

    private void handleModalClick(int mx, int my, int mouseButton) {
        if (mouseButton != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return;
        }
        if (!isInside(mx, my, this.modalX, this.modalY, this.modalW, this.modalH)) {
            closeBookmarkModal();
            return;
        }

        float fieldX = this.modalX + 20.0F;
        float fieldW = this.modalW - 40.0F;
        float titleBoxY = this.modalY + 62.0F;
        float urlBoxY = this.modalY + 114.0F;

        if (isInside(mx, my, fieldX, titleBoxY, fieldW, 32.0F)) {
            this.modalUrlInput.setFocused(false, false);
            this.modalTitleInput.handleMouseClick(fieldX, titleBoxY, fieldW, 32.0F, mx, my, 10.0F, 12.5F);
            return;
        }
        if (isInside(mx, my, fieldX, urlBoxY, fieldW, 32.0F)) {
            this.modalTitleInput.setFocused(false, false);
            this.modalUrlInput.handleMouseClick(fieldX, urlBoxY, fieldW, 32.0F, mx, my, 10.0F, 12.5F);
            return;
        }

        float chipX = fieldX;
        float chipY = this.modalY + 156.0F;
        for (BookmarkManager.PresetSite preset : BookmarkManager.QUICK_PRESETS) {
            float cw = SkijaFontRenderer.getHarmonyTextWidth(preset.title, 11.5F, SkijaFontRenderer.FontWeight.REGULAR) + 16.0F;
            if (chipX + cw > this.modalX + this.modalW - 20.0F) {
                break;
            }
            if (isInside(mx, my, chipX, chipY, cw, 22.0F)) {
                this.modalTitleInput.setText(preset.title);
                this.modalUrlInput.setText(preset.url);
                return;
            }
            chipX += cw + 6.0F;
        }

        float btnY = this.modalY + this.modalH - 46.0F;
        if (this.editingBookmarkIndex >= 0 && isInside(mx, my, this.modalX + 20.0F, btnY, 72.0F, 30.0F)) {
            this.webManager.getBookmarkManager().removeBookmark(this.editingBookmarkIndex);
            closeBookmarkModal();
            return;
        }

        float cancelX = this.modalX + this.modalW - 186.0F;
        float saveX = this.modalX + this.modalW - 100.0F;

        if (isInside(mx, my, cancelX, btnY, 76.0F, 30.0F)) {
            closeBookmarkModal();
            return;
        }
        if (isInside(mx, my, saveX, btnY, 80.0F, 30.0F)) {
            submitBookmarkModal();
        }
    }

    private String webView2FocusedUrl = "";
    private String webView2ShownUrl = null;
    private double webView2ShownZoom = 1.0;

    private com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.Listener createWebView2Listener() {
        return new com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.Listener() {
            @Override
            public void onReady() {
            }

            @Override
            public void onTitleChanged(String title) {
                MC.execute(() -> {
                    com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebTab tab = JelloWebScreen.this.webManager.getActiveTab();
                    if (tab != null && title != null) {
                        tab.setTitle(title);
                    }
                });
            }

            @Override
            public void onNavigationChanged(String url, boolean canGoBack, boolean canGoForward) {
                if (url == null || url.isEmpty() || "about:blank".equalsIgnoreCase(url)) {
                    return;
                }
                MC.execute(() -> {
                    com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebTab tab = JelloWebScreen.this.webManager.getActiveTab();
                    if (tab != null) {
                        tab.setCurrentUrl(url);
                        tab.updateNavState(tab.isLoading(), canGoBack, canGoForward);
                    }
                    JelloWebScreen.this.webManager.recordVisitedUrl(url);
                });
            }

            @Override
            public void onUnavailable(String reason) {
                com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.log("onUnavailable: " + reason);
                MC.execute(() -> JelloWebScreen.this.webManager.switchToCefFallback());
            }

            @Override
            public void onAcceleratorKey(int virtualKey, boolean ctrl, boolean alt, boolean shift) {
                MC.execute(() -> {
                    if (JelloWebScreen.this.closingCleanly) {
                        return;
                    }
                    WebTab tab = JelloWebScreen.this.webManager.getActiveTab();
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
                        JelloWebScreen.this.webManager.createNewTab(null, true);
                    } else if (ctrl && virtualKey == 0x09) {
                        int n = JelloWebScreen.this.webManager.getTabs().size();
                        if (n > 1) {
                            JelloWebScreen.this.webManager.setActiveTabIndex(
                                    (JelloWebScreen.this.webManager.getActiveTabIndex() + 1) % n);
                        }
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
                MC.execute(() -> {
                    com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebTab tab = JelloWebScreen.this.webManager.getActiveTab();
                    if (tab != null) {
                        tab.setLoading(loading);
                    }
                });
            }
        };
    }

    private void syncWebView2Overlay() {
        if (this.closingCleanly) {
            return;
        }
        try {
            if (!com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.isSupported()) {
                return;
            }
            long glfwHandle = MC.getMainWindow().getHandle();
            long hwnd = org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(glfwHandle);
            if (hwnd == 0L) {
                return;
            }
            com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host host =
                    com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.getInstance();
            if (!host.isStarted()) {
                String userDataDir = new java.io.File(
                        com.mentalfrostbyte.Client.getInstance().file, "jelloweb/webview2").getAbsolutePath();
                host.start(hwnd, 0, 0, 64, 64, userDataDir, createWebView2Listener());
            }
            int[] client = com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.clientSize(hwnd);
            float guiW = Math.max(1.0F, (float) this.widthA);
            float guiH = Math.max(1.0F, (float) this.heightA);
            float sx = client[0] > 0 ? client[0] / guiW : 1.0F;
            float sy = client[1] > 0 ? client[1] / guiH : 1.0F;
            int x = Math.round(this.vpX * sx);
            int y = Math.round(this.vpY * sy);
            int w = Math.max(64, Math.round(this.vpW * sx));
            int h = Math.max(64, Math.round(this.vpH * sy));

            com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebTab tab = this.webManager.getActiveTab();
            boolean chromeModalOpen = this.bookmarkModalOpen || this.cookieModalOpen || this.webContextMenuOpen;
            String url = tab != null && !tab.isHomeView() && !chromeModalOpen ? tab.getEffectiveUrl() : "";
            host.setBounds(x, y, w, h);
            double zoom = Math.pow(1.2, tab != null ? tab.getZoomLevel() : 0.0);
            if (!url.equals(this.webView2ShownUrl) || Math.abs(zoom - this.webView2ShownZoom) > 0.0001) {
                this.webView2ShownUrl = url;
                this.webView2ShownZoom = zoom;
                host.showTab(url, zoom);
            }
            if (!url.isEmpty() && !url.equals(this.webView2FocusedUrl)) {
                this.webView2FocusedUrl = url;
                host.focus();
            } else if (url.isEmpty()) {
                this.webView2FocusedUrl = "";
            }
        } catch (Throwable ignored) {
        }
    }

    private void minimizeToBackground() {
        if (this.closingCleanly) {
            return;
        }
        this.closingCleanly = true;
        resetCursorToArrow();
        com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.getInstance().setVisible(false);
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
        com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb.WebView2Host.getInstance().setVisible(false);
        this.webManager.onScreenClosedThrottle();
        RenderUtil2.resetShaders();
        MC.displayGuiScreen(null);
    }

    // =========================================================================
    // Hit Testing & Formatting Utilities
    // =========================================================================

    private int hitTestTabIndex(int mx, int my) {
        float tabTopY = this.cardY + 8.0F;
        int tabH = TOPBAR_H - 8;
        if (my < tabTopY || my > tabTopY + tabH) {
            return -1;
        }
        List<WebTab> tabs = this.webManager.getTabs();
        int activeIdx = this.webManager.getActiveTabIndex();
        if (activeIdx >= 0 && activeIdx < tabs.size()) {
            float ax = this.tabsStartX + activeIdx * this.tabStepW;
            if (mx >= ax && mx <= ax + this.tabDrawW - 3.0F) {
                return activeIdx;
            }
        }
        for (int i = tabs.size() - 1; i >= 0; i--) {
            float tx = this.tabsStartX + i * this.tabStepW;
            if (mx >= tx && mx <= tx + this.tabStepW) {
                return i;
            }
        }
        return -1;
    }

    private int hitTestBookmarkIndex(int mx, int my) {
        float stripTop = this.cardY + TOPBAR_H + 1.0F;
        float stripBottom = this.cardY + this.cardH - ADD_CELL_H - 1.0F;
        if (mx < this.cardX || mx >= this.cardX + SIDEBAR_W || my < stripTop || my > stripBottom) {
            return -1;
        }
        float iconX = this.cardX + (SIDEBAR_W - BOOKMARK_ICON_SIZE) * 0.5F;
        int count = this.webManager.getBookmarkManager().getBookmarks().size();
        for (int i = 0; i < count; i++) {
            float iconY = stripBottom - 8.0F - BOOKMARK_ICON_SIZE - (i * BOOKMARK_SLOT_PITCH) + this.bookmarkScrollOffset;
            if (isInside(mx, my, iconX - 3.0F, iconY - 5.0F, BOOKMARK_ICON_SIZE + 10.0F, BOOKMARK_ICON_SIZE + 9.0F)) {
                return i;
            }
        }
        return -1;
    }

    private static String truncateToWidth(String str, float fontSize, float maxWidth) {
        if (str == null || str.isEmpty()) {
            return "";
        }
        if (SkijaFontRenderer.getHarmonyTextWidth(str, fontSize, SkijaFontRenderer.FontWeight.REGULAR) <= maxWidth) {
            return str;
        }
        String ellipsis = "...";
        float ellW = SkijaFontRenderer.getHarmonyTextWidth(ellipsis, fontSize, SkijaFontRenderer.FontWeight.REGULAR);
        float avail = Math.max(4.0F, maxWidth - ellW);
        int end = str.length();
        while (end > 1) {
            end = Character.offsetByCodePoints(str, end, -1);
            String sub = str.substring(0, end);
            if (SkijaFontRenderer.getHarmonyTextWidth(sub, fontSize, SkijaFontRenderer.FontWeight.REGULAR) <= avail) {
                return sub + ellipsis;
            }
        }
        return ellipsis;
    }

    private static boolean isInside(int mx, int my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static int clampInt(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
