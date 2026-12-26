package org.cef.browser;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.cef.CefBrowserSettings;
import org.cef.CefClient;
import org.cef.callback.CefDragData;
import org.cef.handler.CefRenderHandler;
import org.cef.handler.CefScreenInfo;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import java.awt.Component;
import java.awt.Cursor;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import sun.misc.Unsafe;

/**
 * Pure LWJGL3 off-screen JCEF browser implementation without any JOGL / GLCanvas dependency.
 * <p>
 * Pixel transfers from JCEF's render thread copy into raw native allocations ({@link MemoryUtil#nmemCalloc})
 * with 4 KB SIMD tail padding and upload on the Minecraft render thread via the raw {@code long} pointer
 * overload of {@link GL11#glTexSubImage2D}, eliminating {@code nvoglv64.dll} DirectByteBuffer access violations.
 */
public class LwjglCefBrowserOsr extends CefBrowser_N implements CefRenderHandler {
    private static final long TAIL_PAD = 4096L;

    /**
     * Inert, peerless event source shared purely to satisfy AWT {@link java.util.EventObject#EventObject(Object)}
     * non-null source checks inside JCEF's JNI {@code SendMouseEvent}/{@code SendKeyEvent}.
     * Never overrides {@code isDisplayable()}/{@code isShowing()} and never mutates AWT hierarchy state off-EDT,
     * eliminating {@code AWT-Windows} focus/IME native race crashes on {@code Alt+Tab} or window focus switches.
     */
    @SuppressWarnings("serial")
    private static final Component DUMMY_EVENT_SOURCE = new Component() {
    };

    private static final Unsafe UNSAFE;
    private static final long KEY_EVENT_SCANCODE_OFFSET;
    private static final long KEY_EVENT_RAWCODE_OFFSET;

    static {
        Unsafe u = null;
        long scOffset = -1L;
        long rawOffset = -1L;
        try {
            Field uf = Unsafe.class.getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            u = (Unsafe) uf.get(null);
            scOffset = u.objectFieldOffset(KeyEvent.class.getDeclaredField("scancode"));
            rawOffset = u.objectFieldOffset(KeyEvent.class.getDeclaredField("rawCode"));
        } catch (Throwable ignored) {
        }
        UNSAFE = u;
        KEY_EVENT_SCANCODE_OFFSET = scOffset;
        KEY_EVENT_RAWCODE_OFFSET = rawOffset;
    }

    private static void populateNativeKeyCodes(KeyEvent ev, int awtKeyCode, long winScancode) {
        if (UNSAFE != null && ev != null) {
            if (KEY_EVENT_SCANCODE_OFFSET >= 0L && winScancode > 0L) {
                UNSAFE.putLong(ev, KEY_EVENT_SCANCODE_OFFSET, winScancode);
            }
            if (KEY_EVENT_RAWCODE_OFFSET >= 0L && awtKeyCode > 0) {
                UNSAFE.putLong(ev, KEY_EVENT_RAWCODE_OFFSET, awtKeyCode);
            }
        }
    }

    private final Rectangle browserRect = new Rectangle(0, 0, 1280, 720);
    private final Point screenPoint = new Point(0, 0);
    private final boolean isTransparent;
    private final CopyOnWriteArrayList<Consumer<CefPaintEvent>> onPaintListeners = new CopyOnWriteArrayList<>();

    private double scaleFactor = 1.0;
    private final int depth = 32;
    private final int depthPerComponent = 8;

    private final Object pixelLock = new Object();
    private long mainPixelPtr = 0L;
    private long mainAllocBytes = 0L;
    private int frameWidth = 0;
    private int frameHeight = 0;
    private boolean fullDirty = false;
    private boolean hasDirty = false;
    private int dirtyX1 = 0;
    private int dirtyY1 = 0;
    private int dirtyX2 = 0;
    private int dirtyY2 = 0;

    private volatile boolean popupVisible = false;
    private final Rectangle popupRect = new Rectangle(0, 0, 0, 0);
    private long popupPixelPtr = 0L;
    private long popupAllocBytes = 0L;
    private int popupBufWidth = 0;
    private int popupBufHeight = 0;
    private boolean popupDirty = false;

    private int glTextureId = 0;
    private int glTexWidth = 0;
    private int glTexHeight = 0;
    private boolean hasUploadedFrame = false;

    private int glPopupTextureId = 0;
    private int glPopupTexWidth = 0;
    private int glPopupTexHeight = 0;
    private boolean hasUploadedPopup = false;

    private volatile int currentCursorType = Cursor.DEFAULT_CURSOR;
    private volatile boolean created = false;
    private volatile boolean closed = false;
    private volatile boolean hasCefFocus = false;
    private volatile boolean docStartScriptInstalled = false;

    private int lastSentMouseX = Integer.MIN_VALUE;
    private int lastSentMouseY = Integer.MIN_VALUE;

    public LwjglCefBrowserOsr(CefClient client,
                              String url,
                              boolean transparent,
                              CefRequestContext context,
                              CefBrowserSettings settings,
                              int initialWidth,
                              int initialHeight) {
        this(client, url, transparent, context, null, null, settings, initialWidth, initialHeight);
    }

    private LwjglCefBrowserOsr(CefClient client,
                               String url,
                               boolean transparent,
                               CefRequestContext context,
                               LwjglCefBrowserOsr parent,
                               Point inspectAt,
                               CefBrowserSettings settings,
                               int initialWidth,
                               int initialHeight) {
        super(client, url, context, parent, inspectAt, settings);
        this.isTransparent = transparent;
        int w = Math.max(16, initialWidth);
        int h = Math.max(16, initialHeight);
        this.browserRect.setBounds(0, 0, w, h);
    }

    @Override
    public synchronized void createImmediately() {
        if (this.closed) {
            return;
        }
        createBrowserIfRequired();
    }

    private void createBrowserIfRequired() {
        if (getNativeRef("CefBrowser") == 0L && !this.created) {
            this.created = true;
            if (getParentBrowser() != null) {
                createDevTools(getParentBrowser(), getClient(), 0L, true, this.isTransparent, null, getInspectAt());
            } else {
                createBrowser(getClient(), 0L, getUrl(), true, this.isTransparent, null, getRequestContext());
            }
        }
    }

    @Override
    public Component getUIComponent() {
        return DUMMY_EVENT_SOURCE;
    }

    @Override
    public CefRenderHandler getRenderHandler() {
        return this;
    }

    @Override
    protected CefBrowser_N createDevToolsBrowser(CefClient client,
                                                 String url,
                                                 CefRequestContext context,
                                                 CefBrowser_N parent,
                                                 Point inspectAt) {
        return new LwjglCefBrowserOsr(
                client,
                url,
                this.isTransparent,
                context,
                this,
                inspectAt,
                null,
                this.browserRect.width,
                this.browserRect.height
        );
    }

    /**
     * Updates the off-screen viewport size and notifies Chromium.
     */
    public void resizeViewport(int width, int height, double deviceScale) {
        if (this.closed) {
            return;
        }
        int clampedW = Math.max(16, width);
        int clampedH = Math.max(16, height);
        double clampedScale = Math.max(1.0, deviceScale);

        boolean changed = false;
        synchronized (this.browserRect) {
            if (this.browserRect.width != clampedW
                    || this.browserRect.height != clampedH
                    || Math.abs(this.scaleFactor - clampedScale) > 0.001) {
                this.browserRect.setBounds(0, 0, clampedW, clampedH);
                this.scaleFactor = clampedScale;
                changed = true;
            }
        }

        if (changed && getNativeRef("CefBrowser") != 0L) {
            wasResized(clampedW, clampedH);
        }
    }

    public void updateScreenOrigin(int screenX, int screenY) {
        this.screenPoint.setLocation(screenX, screenY);
    }

    public int getCursorType() {
        return this.currentCursorType;
    }

    public void setCursorType(int cursorType) {
        this.currentCursorType = cursorType;
    }

    @Override
    public Rectangle getViewRect(CefBrowser browser) {
        synchronized (this.browserRect) {
            return new Rectangle(this.browserRect);
        }
    }

    @Override
    public boolean getScreenInfo(CefBrowser browser, CefScreenInfo screenInfo) {
        Rectangle bounds;
        double scale;
        synchronized (this.browserRect) {
            bounds = new Rectangle(this.browserRect);
            scale = this.scaleFactor;
        }
        screenInfo.Set(scale, this.depth, this.depthPerComponent, false, bounds, bounds);
        return true;
    }

    @Override
    public Point getScreenPoint(CefBrowser browser, Point viewPoint) {
        Point pt = new Point(this.screenPoint);
        if (viewPoint != null) {
            pt.translate(viewPoint.x, viewPoint.y);
        }
        return pt;
    }

    @Override
    public void onPopupShow(CefBrowser browser, boolean show) {
        synchronized (this.pixelLock) {
            this.popupVisible = show;
            if (!show) {
                this.popupRect.setBounds(0, 0, 0, 0);
                this.popupDirty = false;
                this.hasUploadedPopup = false;
            }
        }
        if (!show) {
            invalidate();
        }
    }

    @Override
    public void onPopupSize(CefBrowser browser, Rectangle size) {
        if (size == null || size.width <= 0 || size.height <= 0) {
            return;
        }
        synchronized (this.pixelLock) {
            this.popupRect.setBounds(size.x, size.y, size.width, size.height);
        }
    }

    @Override
    public void onPaint(CefBrowser browser,
                        boolean popup,
                        Rectangle[] dirtyRects,
                        ByteBuffer buffer,
                        int width,
                        int height) {
        if (this.closed || buffer == null || width <= 0 || height <= 0) {
            return;
        }

        long srcAddr = MemoryUtil.memAddress(buffer);
        long frameBytes = (long) width * (long) height * 4L;
        if (srcAddr == 0L || buffer.capacity() < frameBytes) {
            return;
        }

        synchronized (this.pixelLock) {
            if (this.closed) {
                return;
            }

            if (!popup) {
                long requiredAlloc = frameBytes + TAIL_PAD;
                boolean sizeChanged = (width != this.frameWidth || height != this.frameHeight || this.mainPixelPtr == 0L);

                if (this.mainPixelPtr == 0L || this.mainAllocBytes < requiredAlloc) {
                    if (this.mainPixelPtr != 0L) {
                        MemoryUtil.nmemFree(this.mainPixelPtr);
                    }
                    this.mainPixelPtr = MemoryUtil.nmemCalloc(1L, requiredAlloc);
                    this.mainAllocBytes = this.mainPixelPtr != 0L ? requiredAlloc : 0L;
                }

                if (this.mainPixelPtr == 0L) {
                    return;
                }

                this.frameWidth = width;
                this.frameHeight = height;

                if (sizeChanged || dirtyRects == null || dirtyRects.length == 0) {
                    MemoryUtil.memCopy(srcAddr, this.mainPixelPtr, frameBytes);
                    this.fullDirty = true;
                    this.hasDirty = true;
                    this.dirtyX1 = 0;
                    this.dirtyY1 = 0;
                    this.dirtyX2 = width;
                    this.dirtyY2 = height;
                } else {
                    long rowStride = (long) width * 4L;
                    for (Rectangle r : dirtyRects) {
                        if (r == null) {
                            continue;
                        }
                        int rx1 = Math.max(0, r.x);
                        int ry1 = Math.max(0, r.y);
                        int rx2 = Math.min(width, r.x + r.width);
                        int ry2 = Math.min(height, r.y + r.height);
                        if (rx2 <= rx1 || ry2 <= ry1) {
                            continue;
                        }

                        if (rx1 == 0 && rx2 == width) {
                            long offset = (long) ry1 * rowStride;
                            long bytes = (long) (ry2 - ry1) * rowStride;
                            MemoryUtil.memCopy(srcAddr + offset, this.mainPixelPtr + offset, bytes);
                        } else {
                            long copyRowBytes = (long) (rx2 - rx1) * 4L;
                            long xOffsetBytes = (long) rx1 * 4L;
                            for (int row = ry1; row < ry2; row++) {
                                long offset = (long) row * rowStride + xOffsetBytes;
                                MemoryUtil.memCopy(srcAddr + offset, this.mainPixelPtr + offset, copyRowBytes);
                            }
                        }

                        if (!this.hasDirty) {
                            this.dirtyX1 = rx1;
                            this.dirtyY1 = ry1;
                            this.dirtyX2 = rx2;
                            this.dirtyY2 = ry2;
                            this.hasDirty = true;
                        } else {
                            this.dirtyX1 = Math.min(this.dirtyX1, rx1);
                            this.dirtyY1 = Math.min(this.dirtyY1, ry1);
                            this.dirtyX2 = Math.max(this.dirtyX2, rx2);
                            this.dirtyY2 = Math.max(this.dirtyY2, ry2);
                        }
                    }

                    if (sizeChanged) {
                        this.fullDirty = true;
                    }
                }
            } else {
                long requiredAlloc = frameBytes + TAIL_PAD;
                if (this.popupPixelPtr == 0L || this.popupAllocBytes < requiredAlloc) {
                    if (this.popupPixelPtr != 0L) {
                        MemoryUtil.nmemFree(this.popupPixelPtr);
                    }
                    this.popupPixelPtr = MemoryUtil.nmemCalloc(1L, requiredAlloc);
                    this.popupAllocBytes = this.popupPixelPtr != 0L ? requiredAlloc : 0L;
                }
                if (this.popupPixelPtr != 0L) {
                    MemoryUtil.memCopy(srcAddr, this.popupPixelPtr, frameBytes);
                    this.popupBufWidth = width;
                    this.popupBufHeight = height;
                    this.popupDirty = true;
                }
            }
        }

        if (!this.onPaintListeners.isEmpty()) {
            CefPaintEvent paintEvent = new CefPaintEvent(browser, popup, dirtyRects, buffer, width, height);
            for (Consumer<CefPaintEvent> listener : this.onPaintListeners) {
                listener.accept(paintEvent);
            }
        }
    }

    /**
     * Uploads any pending pixel data to this browser's persistent GL_TEXTURE_2D on the Minecraft render thread.
     *
     * @return the main browser OpenGL texture ID, or 0 if no frame has been painted yet.
     */
    public int uploadPendingTexture() {
        synchronized (this.pixelLock) {
            if (this.closed) {
                return 0;
            }

            if (this.mainPixelPtr != 0L && this.frameWidth > 0 && this.frameHeight > 0 && (this.hasDirty || this.glTextureId == 0)) {
                int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
                RenderSystem.activeTexture(GL13.GL_TEXTURE0);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);

                if (this.glTextureId == 0) {
                    this.glTextureId = GL11.glGenTextures();
                }

                GlStateManager.bindTexture(this.glTextureId);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.glTextureId);

                boolean reallocateStorage = (this.glTexWidth != this.frameWidth || this.glTexHeight != this.frameHeight);
                if (reallocateStorage) {
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                }

                int prevSwapBytes = GL11.glGetInteger(GL11.GL_UNPACK_SWAP_BYTES);
                int prevLsbFirst = GL11.glGetInteger(GL11.GL_UNPACK_LSB_FIRST);
                int prevRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
                int prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
                int prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
                int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);

                try {
                    GL11.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, 0);
                    GL11.glPixelStorei(GL11.GL_UNPACK_LSB_FIRST, 0);
                    GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
                    GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
                    GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);

                    if (reallocateStorage) {
                        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
                        // Generic GL_RGBA internalFormat so NVIDIA picks native BGRA8 without SIMD conversion
                        GL11.glTexImage2D(
                                GL11.GL_TEXTURE_2D,
                                0,
                                GL11.GL_RGBA,
                                this.frameWidth,
                                this.frameHeight,
                                0,
                                GL12.GL_BGRA,
                                GL11.GL_UNSIGNED_BYTE,
                                (IntBuffer) null
                        );
                        this.glTexWidth = this.frameWidth;
                        this.glTexHeight = this.frameHeight;
                        this.fullDirty = true;
                    }

                    GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, this.frameWidth);

                    if (this.fullDirty) {
                        GL11.glTexSubImage2D(
                                GL11.GL_TEXTURE_2D,
                                0,
                                0,
                                0,
                                this.frameWidth,
                                this.frameHeight,
                                GL12.GL_BGRA,
                                GL11.GL_UNSIGNED_BYTE,
                                this.mainPixelPtr
                        );
                    } else {
                        int ux = Math.max(0, Math.min(this.dirtyX1, this.frameWidth - 1));
                        int uy = Math.max(0, Math.min(this.dirtyY1, this.frameHeight - 1));
                        int uw = Math.min(this.frameWidth - ux, Math.max(1, this.dirtyX2 - ux));
                        int uh = Math.min(this.frameHeight - uy, Math.max(1, this.dirtyY2 - uy));
                        long ptrOffset = this.mainPixelPtr + ((long) uy * (long) this.frameWidth + (long) ux) * 4L;
                        GL11.glTexSubImage2D(
                                GL11.GL_TEXTURE_2D,
                                0,
                                ux,
                                uy,
                                uw,
                                uh,
                                GL12.GL_BGRA,
                                GL11.GL_UNSIGNED_BYTE,
                                ptrOffset
                        );
                    }

                    this.hasUploadedFrame = true;
                    this.fullDirty = false;
                    this.hasDirty = false;
                } finally {
                    GL11.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, prevSwapBytes);
                    GL11.glPixelStorei(GL11.GL_UNPACK_LSB_FIRST, prevLsbFirst);
                    GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLength);
                    GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
                    GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
                    GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign);
                    RenderSystem.activeTexture(prevActiveTex);
                    GL13.glActiveTexture(prevActiveTex);
                }
            }

            if (this.popupVisible && this.popupDirty && this.popupPixelPtr != 0L
                    && this.popupBufWidth > 0 && this.popupBufHeight > 0) {
                uploadPopupTextureLocked();
            }

            return this.hasUploadedFrame ? this.glTextureId : 0;
        }
    }

    private void uploadPopupTextureLocked() {
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);

        if (this.glPopupTextureId == 0) {
            this.glPopupTextureId = GL11.glGenTextures();
        }

        GlStateManager.bindTexture(this.glPopupTextureId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.glPopupTextureId);

        boolean realloc = (this.glPopupTexWidth != this.popupBufWidth || this.glPopupTexHeight != this.popupBufHeight);
        if (realloc) {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        }

        int prevSwapBytes = GL11.glGetInteger(GL11.GL_UNPACK_SWAP_BYTES);
        int prevLsbFirst = GL11.glGetInteger(GL11.GL_UNPACK_LSB_FIRST);
        int prevRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
        int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);

        try {
            GL11.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_LSB_FIRST, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);

            if (realloc) {
                GL11.glTexImage2D(
                        GL11.GL_TEXTURE_2D,
                        0,
                        GL11.GL_RGBA,
                        this.popupBufWidth,
                        this.popupBufHeight,
                        0,
                        GL12.GL_BGRA,
                        GL11.GL_UNSIGNED_BYTE,
                        (IntBuffer) null
                );
                this.glPopupTexWidth = this.popupBufWidth;
                this.glPopupTexHeight = this.popupBufHeight;
            }

            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, this.popupBufWidth);
            GL11.glTexSubImage2D(
                    GL11.GL_TEXTURE_2D,
                    0,
                    0,
                    0,
                    this.popupBufWidth,
                    this.popupBufHeight,
                    GL12.GL_BGRA,
                    GL11.GL_UNSIGNED_BYTE,
                    this.popupPixelPtr
            );
            this.hasUploadedPopup = true;
            this.popupDirty = false;
        } finally {
            GL11.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, prevSwapBytes);
            GL11.glPixelStorei(GL11.GL_UNPACK_LSB_FIRST, prevLsbFirst);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLength);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign);
            RenderSystem.activeTexture(prevActiveTex);
            GL13.glActiveTexture(prevActiveTex);
        }
    }

    public int getGlTextureId() {
        return this.hasUploadedFrame ? this.glTextureId : 0;
    }

    public int getGlTexWidth() {
        return this.glTexWidth;
    }

    public int getGlTexHeight() {
        return this.glTexHeight;
    }

    public boolean isPopupVisible() {
        return this.popupVisible && this.hasUploadedPopup && this.glPopupTextureId != 0;
    }

    public int getGlPopupTextureId() {
        return this.glPopupTextureId;
    }

    public Rectangle getPopupBoundsSnapshot() {
        synchronized (this.pixelLock) {
            return new Rectangle(this.popupRect);
        }
    }

    /**
     * Releases GL textures on the render thread and frees native memory buffers.
     */
    public void destroyGlAndNativeBuffers(boolean onRenderThread) {
        synchronized (this.pixelLock) {
            this.closed = true;
            if (onRenderThread) {
                if (this.glTextureId != 0) {
                    GL11.glDeleteTextures(this.glTextureId);
                }
                if (this.glPopupTextureId != 0) {
                    GL11.glDeleteTextures(this.glPopupTextureId);
                }
            }
            this.glTextureId = 0;
            this.glPopupTextureId = 0;
            this.hasUploadedFrame = false;
            this.hasUploadedPopup = false;

            if (this.mainPixelPtr != 0L) {
                MemoryUtil.nmemFree(this.mainPixelPtr);
                this.mainPixelPtr = 0L;
                this.mainAllocBytes = 0L;
            }
            if (this.popupPixelPtr != 0L) {
                MemoryUtil.nmemFree(this.popupPixelPtr);
                this.popupPixelPtr = 0L;
                this.popupAllocBytes = 0L;
            }
        }
    }

    @Override
    public synchronized void onBeforeClose() {
        super.onBeforeClose();
        synchronized (this.pixelLock) {
            this.closed = true;
            if (this.mainPixelPtr != 0L) {
                MemoryUtil.nmemFree(this.mainPixelPtr);
                this.mainPixelPtr = 0L;
                this.mainAllocBytes = 0L;
            }
            if (this.popupPixelPtr != 0L) {
                MemoryUtil.nmemFree(this.popupPixelPtr);
                this.popupPixelPtr = 0L;
                this.popupAllocBytes = 0L;
            }
        }
    }

    @Override
    public void setFocus(boolean enable) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            this.hasCefFocus = false;
            return;
        }
        if (this.hasCefFocus != enable) {
            this.hasCefFocus = enable;
            super.setFocus(enable);
        }
    }

    /**
     * Registers a JavaScript payload via Chromium DevTools {@code Page.addScriptToEvaluateOnNewDocument} so it runs
     * deterministically BEFORE the very first line of any page or iframe script (fixing Bilibili bpx-player & NetEase
     * Cloud Gaming early MediaSource/WebRTC checks that previously ran ahead of {@code onLoadStart}).
     */
    public void ensureDocumentStartScriptInstalled(String jsSource) {
        if (this.closed || this.docStartScriptInstalled || getNativeRef("CefBrowser") == 0L || jsSource == null) {
            return;
        }
        this.docStartScriptInstalled = true;
        try {
            String escaped = escapeJsonString(jsSource);
            executeDevToolsMethod("Page.enable", "{}");
            executeDevToolsMethod("Page.addScriptToEvaluateOnNewDocument", "{\"source\":\"" + escaped + "\"}");
        } catch (Throwable ignored) {
        }
    }

    private static String escapeJsonString(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 64);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    // ---- Input Injection Helpers ----

    public void injectMouseMoved(int x, int y, int modifiersEx) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        if (x == this.lastSentMouseX && y == this.lastSentMouseY) {
            return;
        }
        this.lastSentMouseX = x;
        this.lastSentMouseY = y;
        MouseEvent ev = new MouseEvent(
                DUMMY_EVENT_SOURCE,
                MouseEvent.MOUSE_MOVED,
                System.currentTimeMillis(),
                modifiersEx,
                x,
                y,
                0,
                false,
                MouseEvent.NOBUTTON
        );
        sendMouseEvent(ev);
    }

    public void injectMouseDragged(int x, int y, int awtButton, int modifiersEx) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        if (x == this.lastSentMouseX && y == this.lastSentMouseY) {
            return;
        }
        this.lastSentMouseX = x;
        this.lastSentMouseY = y;
        // Standard AWT MouseMotionListener.mouseDragged uses MouseEvent.NOBUTTON with BUTTON*_DOWN_MASK in modifiersEx
        MouseEvent ev = new MouseEvent(
                DUMMY_EVENT_SOURCE,
                MouseEvent.MOUSE_DRAGGED,
                System.currentTimeMillis(),
                modifiersEx,
                x,
                y,
                0,
                false,
                MouseEvent.NOBUTTON
        );
        sendMouseEvent(ev);
    }

    public void injectMouseExited(int x, int y, int modifiersEx) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        this.lastSentMouseX = Integer.MIN_VALUE;
        this.lastSentMouseY = Integer.MIN_VALUE;
        MouseEvent ev = new MouseEvent(
                DUMMY_EVENT_SOURCE,
                MouseEvent.MOUSE_EXITED,
                System.currentTimeMillis(),
                modifiersEx,
                x,
                y,
                0,
                false,
                MouseEvent.NOBUTTON
        );
        sendMouseEvent(ev);
    }

    public void injectMousePressed(int x, int y, int awtButton, int clickCount, int modifiersEx) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        setFocus(true);
        if (x != this.lastSentMouseX || y != this.lastSentMouseY) {
            int hoverMods = modifiersEx & ~(java.awt.event.InputEvent.BUTTON1_DOWN_MASK
                    | java.awt.event.InputEvent.BUTTON2_DOWN_MASK
                    | java.awt.event.InputEvent.BUTTON3_DOWN_MASK);
            MouseEvent moveEv = new MouseEvent(
                    DUMMY_EVENT_SOURCE,
                    MouseEvent.MOUSE_MOVED,
                    System.currentTimeMillis(),
                    hoverMods,
                    x,
                    y,
                    0,
                    false,
                    MouseEvent.NOBUTTON
            );
            sendMouseEvent(moveEv);
            this.lastSentMouseX = x;
            this.lastSentMouseY = y;
        }
        MouseEvent ev = new MouseEvent(
                DUMMY_EVENT_SOURCE,
                MouseEvent.MOUSE_PRESSED,
                System.currentTimeMillis(),
                modifiersEx,
                x,
                y,
                Math.max(1, clickCount),
                awtButton == MouseEvent.BUTTON3,
                awtButton
        );
        sendMouseEvent(ev);
    }

    public void injectMouseReleased(int x, int y, int awtButton, int clickCount, int modifiersEx) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        this.lastSentMouseX = x;
        this.lastSentMouseY = y;
        MouseEvent ev = new MouseEvent(
                DUMMY_EVENT_SOURCE,
                MouseEvent.MOUSE_RELEASED,
                System.currentTimeMillis(),
                modifiersEx,
                x,
                y,
                Math.max(1, clickCount),
                false,
                awtButton
        );
        sendMouseEvent(ev);
    }

    public void injectMouseWheel(int x, int y, float scrollDelta, int modifiersEx) {
        if (this.closed || getNativeRef("CefBrowser") == 0L || scrollDelta == 0.0F) {
            return;
        }
        // Verified directly against jcef.dll JNI SendMouseWheelEvent disassembly:
        // JCEF passes MouseWheelEvent.getUnitsToScroll() (= wheelRotation * scrollAmount) straight to
        // CefBrowserHost::SendMouseWheelEvent(event, 0, deltaY) WITHOUT sign inversion!
        // In CEF, positive deltaY (+110) scrolls UP (when GLFW scrollDelta > 0) and negative deltaY (-110) scrolls DOWN!
        int wheelRotation = scrollDelta > 0.0F ? 1 : -1;
        int scrollAmount = Math.max(28, Math.round(Math.abs(scrollDelta) * 110.0F));
        MouseWheelEvent ev = new MouseWheelEvent(
                DUMMY_EVENT_SOURCE,
                MouseEvent.MOUSE_WHEEL,
                System.currentTimeMillis(),
                modifiersEx,
                x,
                y,
                0,
                false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL,
                scrollAmount,
                wheelRotation
        );
        sendMouseWheelEvent(ev);
    }

    public void injectKeyPressed(int awtKeyCode, int winVk, char keyChar, int modifiersEx, int keyLocation,
                                 long winScancode, String domCode, String domKey, boolean isRepeat, boolean suppressText) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        setFocus(true);
        // Use Chromium's direct C++ DevTools Input.dispatchKeyEvent when domCode is available:
        // 1) Eliminates Windows WM_SYSKEYDOWN swallowing Left-Alt into browser menu focus!
        // 2) Guarantees exact KeyboardEvent.code ("ControlLeft", "AltLeft", "ShiftLeft", "KeyW", "Digit1"..) & location!
        if (domCode != null && !domCode.isEmpty()) {
            int cdpMods = 0;
            if ((modifiersEx & java.awt.event.InputEvent.ALT_DOWN_MASK) != 0) cdpMods |= 1;
            if ((modifiersEx & java.awt.event.InputEvent.CTRL_DOWN_MASK) != 0) cdpMods |= 2;
            if ((modifiersEx & java.awt.event.InputEvent.META_DOWN_MASK) != 0) cdpMods |= 4;
            if ((modifiersEx & java.awt.event.InputEvent.SHIFT_DOWN_MASK) != 0) cdpMods |= 8;
            int loc = switch (keyLocation) {
                case KeyEvent.KEY_LOCATION_LEFT -> 1;
                case KeyEvent.KEY_LOCATION_RIGHT -> 2;
                case KeyEvent.KEY_LOCATION_NUMPAD -> 3;
                default -> 0;
            };
            String type = suppressText ? "rawKeyDown" : "keyDown";
            StringBuilder json = new StringBuilder(160);
            json.append("{\"type\":\"").append(type).append('"');
            json.append(",\"modifiers\":").append(cdpMods);
            json.append(",\"windowsVirtualKeyCode\":").append(winVk > 0 ? winVk : awtKeyCode);
            json.append(",\"nativeVirtualKeyCode\":").append(winVk > 0 ? winVk : awtKeyCode);
            json.append(",\"code\":\"").append(escapeJsonString(domCode)).append('"');
            if (domKey != null && !domKey.isEmpty()) {
                json.append(",\"key\":\"").append(escapeJsonString(domKey)).append('"');
            }
            if (loc > 0) {
                json.append(",\"location\":").append(loc);
            }
            if (isRepeat) {
                json.append(",\"autoRepeat\":true");
            }
            json.append('}');
            executeDevToolsMethod("Input.dispatchKeyEvent", json.toString());
            return;
        }

        KeyEvent ev = new KeyEvent(
                DUMMY_EVENT_SOURCE,
                KeyEvent.KEY_PRESSED,
                System.currentTimeMillis(),
                modifiersEx,
                awtKeyCode,
                keyChar,
                keyLocation
        );
        populateNativeKeyCodes(ev, winVk > 0 ? winVk : awtKeyCode, winScancode);
        sendKeyEvent(ev);
    }

    public void injectKeyReleased(int awtKeyCode, int winVk, char keyChar, int modifiersEx, int keyLocation,
                                  long winScancode, String domCode, String domKey) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        if (domCode != null && !domCode.isEmpty()) {
            int cdpMods = 0;
            if ((modifiersEx & java.awt.event.InputEvent.ALT_DOWN_MASK) != 0) cdpMods |= 1;
            if ((modifiersEx & java.awt.event.InputEvent.CTRL_DOWN_MASK) != 0) cdpMods |= 2;
            if ((modifiersEx & java.awt.event.InputEvent.META_DOWN_MASK) != 0) cdpMods |= 4;
            if ((modifiersEx & java.awt.event.InputEvent.SHIFT_DOWN_MASK) != 0) cdpMods |= 8;
            int loc = switch (keyLocation) {
                case KeyEvent.KEY_LOCATION_LEFT -> 1;
                case KeyEvent.KEY_LOCATION_RIGHT -> 2;
                case KeyEvent.KEY_LOCATION_NUMPAD -> 3;
                default -> 0;
            };
            StringBuilder json = new StringBuilder(144);
            json.append("{\"type\":\"keyUp\"");
            json.append(",\"modifiers\":").append(cdpMods);
            json.append(",\"windowsVirtualKeyCode\":").append(winVk > 0 ? winVk : awtKeyCode);
            json.append(",\"nativeVirtualKeyCode\":").append(winVk > 0 ? winVk : awtKeyCode);
            json.append(",\"code\":\"").append(escapeJsonString(domCode)).append('"');
            if (domKey != null && !domKey.isEmpty()) {
                json.append(",\"key\":\"").append(escapeJsonString(domKey)).append('"');
            }
            if (loc > 0) {
                json.append(",\"location\":").append(loc);
            }
            json.append('}');
            executeDevToolsMethod("Input.dispatchKeyEvent", json.toString());
            return;
        }

        KeyEvent ev = new KeyEvent(
                DUMMY_EVENT_SOURCE,
                KeyEvent.KEY_RELEASED,
                System.currentTimeMillis(),
                modifiersEx,
                awtKeyCode,
                keyChar,
                keyLocation
        );
        populateNativeKeyCodes(ev, winVk > 0 ? winVk : awtKeyCode, winScancode);
        sendKeyEvent(ev);
    }

    public void injectKeyTyped(char keyChar, int modifiersEx) {
        if (this.closed || getNativeRef("CefBrowser") == 0L) {
            return;
        }
        if ((modifiersEx & (java.awt.event.InputEvent.CTRL_DOWN_MASK | java.awt.event.InputEvent.ALT_DOWN_MASK)) != 0) {
            return;
        }
        String chStr = escapeJsonString(String.valueOf(keyChar));
        executeDevToolsMethod("Input.dispatchKeyEvent", "{\"type\":\"char\",\"text\":\"" + chStr + "\",\"unmodifiedText\":\"" + chStr + "\"}");
    }

    @Override
    public void addOnPaintListener(Consumer<CefPaintEvent> listener) {
        if (listener != null) {
            this.onPaintListeners.add(listener);
        }
    }

    @Override
    public void setOnPaintListener(Consumer<CefPaintEvent> listener) {
        this.onPaintListeners.clear();
        if (listener != null) {
            this.onPaintListeners.add(listener);
        }
    }

    @Override
    public void removeOnPaintListener(Consumer<CefPaintEvent> listener) {
        if (listener != null) {
            this.onPaintListeners.remove(listener);
        }
    }

    @Override
    public boolean onCursorChange(CefBrowser browser, int cursorType) {
        this.currentCursorType = cursorType;
        return true;
    }

    @Override
    public boolean startDragging(CefBrowser browser, CefDragData dragData, int mask, int x, int y) {
        return false;
    }

    @Override
    public void updateDragCursor(CefBrowser browser, int operation) {
    }

    @Override
    public CompletableFuture<BufferedImage> createScreenshot(boolean nativeResolution) {
        synchronized (this.pixelLock) {
            if (this.mainPixelPtr == 0L || this.frameWidth <= 0 || this.frameHeight <= 0) {
                return CompletableFuture.completedFuture(null);
            }
            int w = this.frameWidth;
            int h = this.frameHeight;
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                long rowPtr = this.mainPixelPtr + (long) y * (long) w * 4L;
                for (int x = 0; x < w; x++) {
                    row[x] = MemoryUtil.memGetInt(rowPtr + (long) x * 4L);
                }
                img.setRGB(0, y, w, 1, row, 0, w);
            }
            return CompletableFuture.completedFuture(img);
        }
    }
}
