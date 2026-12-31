package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.sun.jna.CallbackReference;
import com.sun.jna.Function;
import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.win32.StdCallLibrary.StdCallCallback;
import com.sun.jna.win32.W32APIOptions;
import com.sun.jna.ptr.PointerByReference;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Windows-only WebView2 backend hosted in a child HWND owned by a dedicated STA thread that pumps its own
 * Win32 message loop (WebView2's controller-completed callback is not delivered on the AWT EDT).
 */
public final class WebView2Host {

    public interface Listener {
        void onReady();

        void onTitleChanged(String title);

        void onNavigationChanged(String url, boolean canGoBack, boolean canGoForward);

        void onUnavailable(String reason);

        /** Fired on the WebView2 thread for keys the page should not receive (ESC, Ctrl+W, F5...). */
        default void onAcceleratorKey(int virtualKey, boolean ctrl, boolean alt, boolean shift) {
        }

        default void onNewWindowRequested(String url) {
        }

        default void onWindowCloseRequested() {
        }

        default void onLoadingChanged(boolean loading) {
        }
    }

    public interface Ole32 extends Library {
        int CoInitializeEx(Pointer reserved, int coInit);
    }

    public interface WebView2Loader extends Library {
        int CreateCoreWebView2EnvironmentWithOptions(WString browserExecutableFolder, WString userDataFolder,
                                                     Pointer environmentOptions, Pointer environmentCreatedHandler);
    }

    public interface User32 extends Library {
        Pointer CreateWindowEx(int exStyle, String className, String windowName, int style, int x, int y, int w, int h,
                               Pointer parent, Pointer menu, Pointer instance, Pointer param);

        int DestroyWindow(Pointer hwnd);

        int ShowWindow(Pointer hwnd, int cmd);

        int MoveWindow(Pointer hwnd, int x, int y, int w, int h, int repaint);

        int PeekMessage(NativeMessage msg, Pointer hwnd, int minFilter, int maxFilter, int removeMsg);

        int TranslateMessage(NativeMessage msg);

        int DispatchMessage(NativeMessage msg);

        int SetFocus(Pointer hwnd);

        int GetClientRect(Pointer hwnd, RECT rect);

        short GetKeyState(int virtualKey);

        int IsChild(Pointer parent, Pointer child);

        Pointer GetWindow(Pointer hwnd, int cmd);

        int GetWindowRect(Pointer hwnd, RECT rect);

        int IsWindowVisible(Pointer hwnd);

        int SetForegroundWindow(Pointer hwnd);
    }

    public static class NativeMessage extends Structure {
        public Pointer hwnd;
        public int message;
        public long wParam;
        public long lParam;
        public int time;
        public int ptX;
        public int ptY;

        @Override
        protected List<String> getFieldOrder() {
            return java.util.Arrays.asList("hwnd", "message", "wParam", "lParam", "time", "ptX", "ptY");
        }
    }

    public static class RECT extends Structure {
        public int left, top, right, bottom;

        public RECT(int l, int t, int r, int b) {
            left = l;
            top = t;
            right = r;
            bottom = b;
        }

        @Override
        protected List<String> getFieldOrder() {
            return java.util.Arrays.asList("left", "top", "right", "bottom");
        }
    }

    public interface InvokeHrPtr extends StdCallCallback {
        int invoke(Pointer self, int hr, Pointer ptr);
    }

    public interface QueryInterfaceFn extends StdCallCallback {
        int invoke(Pointer self, Pointer riid, Pointer ptr);
    }

    public interface RefFn extends StdCallCallback {
        int invoke(Pointer self);
    }

    public interface EventFn extends StdCallCallback {
        int invoke(Pointer self, Pointer sender, Pointer args);
    }

    private static final int WS_CHILD = 0x40000000;
    private static final int WS_VISIBLE = 0x10000000;
    private static final int WS_CLIPCHILDREN = 0x02000000;
    private static final int WS_CLIPSIBLINGS = 0x04000000;
    private static final int SW_HIDE = 0;
    private static final int SW_SHOWNOACTIVATE = 4;
    private static final int PM_REMOVE = 0x0001;

    private static WebView2Host instance;

    /**
     * One-time import of the old JCEF profile's cookies + local storage into the WebView2 user data folder so the user
     * stays logged in after switching engines. Copies the Chromium SQLite cookie store together with CEF's
     * {@code os_crypt} key (Local State), which both engines protect with the same per-user DPAPI scheme.
     */
    private static void migrateLegacyProfile(String userDataDir) {
        try {
            java.io.File gameDir = com.mentalfrostbyte.Client.getInstance().file;
            if (gameDir == null || userDataDir == null || userDataDir.isEmpty()) {
                return;
            }
            java.io.File cefRoot = new java.io.File(new java.io.File(gameDir, "jelloweb"), "profile");
            java.io.File cefCookies = new java.io.File(cefRoot, "Default/Network/Cookies");
            java.io.File eb = new java.io.File(userDataDir, "EBWebView");
            java.io.File marker = new java.io.File(eb, "jello-legacy-migrated");
            if (marker.isFile() || !cefCookies.isFile() || cefCookies.length() < 512L) {
                return;
            }
            java.io.File dstCookies = new java.io.File(eb, "Default/Network/Cookies");
            dstCookies.getParentFile().mkdirs();
            copyFile(cefCookies, dstCookies);
            java.io.File srcState = new java.io.File(cefRoot, "Local State");
            java.io.File dstState = new java.io.File(eb, "Local State");
            if (srcState.isFile()) {
                if (!dstState.exists()) {
                    copyFile(srcState, dstState);
                } else {
                    String cefKey = extractEncryptedKey(readText(srcState));
                    String dstText = readText(dstState);
                    if (cefKey != null && dstText != null) {
                        String patched = dstText.replaceAll("(\"encrypted_key\"\\s*:\\s*\")[^\"]*(\")",
                                "$1" + java.util.regex.Matcher.quoteReplacement(cefKey) + "$2");
                        java.io.OutputStream os = new java.io.FileOutputStream(dstState);
                        try {
                            os.write(patched.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        } finally {
                            os.close();
                        }
                    }
                }
            }
            java.io.File srcLs = new java.io.File(cefRoot, "Default/Local Storage");
            java.io.File dstLs = new java.io.File(eb, "Default/Local Storage");
            if (srcLs.isDirectory() && !dstLs.exists()) {
                copyDir(srcLs, dstLs);
            }
            marker.createNewFile();
            log("migrated legacy CEF cookies/localStorage into WebView2 profile");
        } catch (Throwable t) {
            log("legacy profile migration failed: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private static void copyFile(java.io.File src, java.io.File dst) throws java.io.IOException {
        java.io.InputStream in = new java.io.FileInputStream(src);
        try {
            java.io.OutputStream out = new java.io.FileOutputStream(dst);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    private static void copyDir(java.io.File src, java.io.File dst) throws java.io.IOException {
        if (!dst.mkdirs() && !dst.isDirectory()) {
            return;
        }
        java.io.File[] children = src.listFiles();
        if (children == null) {
            return;
        }
        for (java.io.File c : children) {
            java.io.File t = new java.io.File(dst, c.getName());
            if (c.isDirectory()) {
                copyDir(c, t);
            } else if (c.isFile()) {
                copyFile(c, t);
            }
        }
    }

    private static String readText(java.io.File f) {
        try {
            java.io.InputStream in = new java.io.FileInputStream(f);
            try {
                byte[] buf = new byte[(int) Math.min(f.length(), 8_000_000L)];
                int off = 0;
                int n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) {
                    off += n;
                }
                return new String(buf, 0, off, java.nio.charset.StandardCharsets.UTF_8);
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static String extractEncryptedKey(String json) {
        if (json == null) {
            return null;
        }
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"encrypted_key\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
            return m.find() ? m.group(1) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void logChildren(Pointer hw, String tag) {
        try {
            Pointer child = user32.GetWindow(hw, 5);
            log("children(" + tag + ") hw=" + hw + " firstChild=" + child);
            for (int i = 0; child != null && i < 16; i++) {
                RECT r = new RECT(0, 0, 0, 0);
                r.write();
                user32.GetWindowRect(child, r);
                r.read();
                log("  child[" + i + "] " + child + " visible=" + user32.IsWindowVisible(child)
                        + " rect=" + r.left + "," + r.top + " " + (r.right - r.left) + "x" + (r.bottom - r.top)
                        + " (" + tag + ")");
                child = user32.GetWindow(child, 2);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void log(String message) {
        try {
            java.io.File dir = new java.io.File(com.mentalfrostbyte.Client.getInstance().file, "jelloweb");
            dir.mkdirs();
            try (java.io.FileWriter w = new java.io.FileWriter(new java.io.File(dir, "webview2-host.log"), true)) {
                w.write(System.currentTimeMillis() + " " + message + "\n");
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized WebView2Host getInstance() {
        if (instance == null) {
            instance = new WebView2Host();
        }
        return instance;
    }

    private final List<Object> keepAlive = new ArrayList<>();
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();

    private volatile Pointer hostWindow;
    private volatile Pointer controller;
    private volatile Pointer webView;
    private volatile boolean started;
    private volatile boolean available;
    private volatile boolean failed;
    private volatile boolean disposed;
    private volatile Listener listener;
    private volatile boolean visible = false;
    private volatile long tabRequest;
    private volatile int windowX, windowY, windowW, windowH;
    private volatile String pendingUrl;
    private volatile String currentSourceUrl = "";
    private volatile double zoomFactor = 1.0;
    private volatile double appliedZoom = -1.0;
    private volatile boolean appliedVisible = false;
    private volatile int appliedX = Integer.MIN_VALUE, appliedY, appliedW, appliedH;
    private volatile long parentHandle;

    private WebView2Host() {
    }

    public boolean isAvailable() {
        return available;
    }

    public boolean isStarted() {
        return started && !failed && !disposed;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void start(long parentHwnd, int x, int y, int w, int h, String userDataDir, Listener listener) {
        if (this.started || !isWindows()) {
            this.listener = listener;
            return;
        }
        this.started = true;
        this.listener = listener;
        this.windowX = x;
        this.windowY = y;
        this.windowW = Math.max(64, w);
        this.windowH = Math.max(64, h);

        this.parentHandle = parentHwnd;
        log("start parentHwnd=" + parentHwnd + " bounds=" + x + "," + y + " " + w + "x" + h + " userData=" + userDataDir);
        migrateLegacyProfile(userDataDir);
        Thread t = new Thread(() -> runHost(parentHwnd, userDataDir), "JelloWeb-WebView2");
        t.setDaemon(true);
        t.start();
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(15000L);
            } catch (InterruptedException ignored) {
                return;
            }
            failInitialization("WebView2 did not become ready in time");
        }, "JelloWeb-WebView2-Watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private void failInitialization(String reason) {
        synchronized (this) {
            if (this.available || this.failed || this.disposed) {
                return;
            }
            this.setVisible(false);
            this.failed = true;
        }
        log(reason);
        Listener l = this.listener;
        if (l != null) {
            l.onUnavailable(reason);
        }
    }

    public void setBounds(int x, int y, int w, int h) {
        w = Math.max(64, w);
        h = Math.max(64, h);
        if (x == this.windowX && y == this.windowY && w == this.windowW && h == this.windowH) {
            return;
        }
        this.windowX = x;
        this.windowY = y;
        this.windowW = w;
        this.windowH = h;
        this.tasks.add(this::applyBounds);
    }

    public synchronized void setVisible(boolean show) {
        if (this.visible == show || this.failed || this.disposed) {
            return;
        }
        this.visible = show;
        ++this.tabRequest;
        this.tasks.add(this::applyVisible);
    }

    /**
     * Mirrors the active tab into the single WebView2 page: hides the native child window for the Jello Web home
     * view, and navigates only when the target tab points at a URL the page is not already showing.
     */
    public synchronized void showTab(String url, double zoom) {
        if (this.failed || this.disposed) {
            return;
        }
        this.zoomFactor = zoom;
        if (url == null || url.isEmpty()) {
            setVisible(false);
            return;
        }
        // 调用时就记录显示意图，排队中的旧任务不能覆盖后续隐藏或切换。
        this.visible = true;
        long request = ++this.tabRequest;
        this.tasks.add(() -> {
            if (request != this.tabRequest || !this.visible) {
                return;
            }
            this.applyVisible();
            this.applyZoom();
            if (!url.equals(this.pendingUrl != null ? this.pendingUrl : this.currentSourceUrl)) {
                this.pendingUrl = url;
                this.applyNavigation();
            }
        });
    }

    public void navigate(String url) {
        if (url == null || url.isEmpty() || this.failed || this.disposed) {
            return;
        }
        this.tasks.add(() -> {
            this.pendingUrl = url;
            this.applyNavigation();
        });
    }

    public void goBack() {
        this.tasks.add(() -> {
            if (this.webView != null) callInt(this.webView, 40);
        });
    }

    public void goForward() {
        this.tasks.add(() -> {
            if (this.webView != null) callInt(this.webView, 41);
        });
    }

    public void reload() {
        this.tasks.add(() -> {
            if (this.webView != null) callInt(this.webView, 31);
        });
    }

    public void stop() {
        this.tasks.add(() -> {
            if (this.webView != null) callInt(this.webView, 43);
        });
    }

    public void dispose() {
        if (this.disposed) {
            return;
        }
        setVisible(false);
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        this.tasks.add(() -> {
            try {
                if (this.controller != null) {
                    callInt(this.controller, 24);
                    this.controller = null;
                }
                if (this.hostWindow != null) {
                    user32.DestroyWindow(this.hostWindow);
                    this.hostWindow = null;
                }
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(1500L, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        try {
            Thread.sleep(400L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        this.disposed = true;
    }

    /** Hands keyboard focus to the native page (programmatic move-focus). */
    public void focus() {
        this.tasks.add(() -> {
            if (!this.visible || this.failed || this.disposed) {
                return;
            }
            Pointer cw = this.controller;
            if (cw != null) {
                callInt(cw, 12, 0);
            } else {
                Pointer hw = this.hostWindow;
                if (hw != null) user32.SetFocus(hw);
            }
        });
    }

    /**
     * Pulls keyboard focus back to the Minecraft window. Called whenever the user interacts with the
     * Mod-drawn chrome (title bar drag, address bar, sidebar) so GLFW keeps receiving input.
     */
    public void refocusParent() {
        long ph = this.parentHandle;
        if (ph == 0L) {
            return;
        }
        this.tasks.add(() -> user32.SetFocus(new Pointer(ph)));
    }

    /** Returns keyboard focus to the Minecraft window that owns the page. */
    public void blurTo(long parentHwnd) {
        this.tasks.add(() -> {
            Pointer pw = new Pointer(parentHwnd);
            user32.SetFocus(pw);
        });
    }

    public void setZoomFactor(double zoom) {
        this.zoomFactor = zoom;
        this.tasks.add(this::applyZoom);
    }

    /** Deletes every cookie WebView2 holds for the given host names (and their subdomains) via ICoreWebView2CookieManager. */
    public void deleteCookiesForHosts(List<String> hosts, Runnable onComplete) {
        this.tasks.add(() -> {
            Pointer cm = this.cookieManager();
            if (cm == null || hosts == null || hosts.isEmpty()) {
                if (onComplete != null) {
                    onComplete.run();
                }
                return;
            }
            List<String> urls = new ArrayList<>();
            for (String host : hosts) {
                urls.add("https://" + host + "/");
                urls.add("http://" + host + "/");
            }
            final int[] remaining = {urls.size()};
            Runnable step = () -> {
                if (--remaining[0] <= 0 && onComplete != null) {
                    onComplete.run();
                }
            };
            for (String uri : urls) {
                EventFn onCookies = (self, hr, list) -> {
                    try {
                        if (list != null) {
                            int n = readInt(list, 3);
                            for (int i = 0; i < n; i++) {
                                Memory out = new Memory(8);
                                if (callInt(list, 4, Integer.valueOf(i), out) == 0) {
                                    Pointer cookie = out.getPointer(0);
                                    if (cookie != null) {
                                        callInt(cm, 7, cookie);
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    step.run();
                    return 0;
                };
                if (callInt(cm, 5, new WString(uri), makeEventHandler(onCookies)) != 0) {
                    step.run();
                }
            }
        });
    }

    /** Counts how many WebView2 cookies exist for each known host and reports the map back on the host thread. */
    public void scanCookieSites(List<String> hosts, java.util.function.Consumer<java.util.Map<String, Integer>> callback) {
        this.tasks.add(() -> {
            java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
            Pointer cm = this.cookieManager();
            log("scanCookieSites hosts=" + (hosts == null ? "null" : hosts.toString()) + " cm=" + (cm != null));
            if (cm == null || hosts == null || hosts.isEmpty()) {
                callback.accept(counts);
                return;
            }
            List<String> unique = new ArrayList<>(new java.util.LinkedHashSet<>(hosts));
            final int[] remaining = {unique.size()};
            Runnable step = () -> {
                if (--remaining[0] <= 0) {
                    log("scanCookieSites done counts=" + counts);
                    callback.accept(counts);
                }
            };
            for (String host : unique) {
                EventFn onCookies = (self, hr, list) -> {
                    int n = 0;
                    try {
                        n = list == null ? 0 : readInt(list, 3);
                        if (n > 0) {
                            counts.put(host, n);
                        }
                    } catch (Throwable t) {
                        log("  cookies " + host + " threw " + t.getClass().getSimpleName());
                    }
                    log("  cookies " + host + " hr=" + hr + " n=" + n);
                    step.run();
                    return 0;
                };
                int hrc = callInt(cm, 5, new WString("https://" + host + "/"), makeEventHandler(onCookies));
                if (hrc != 0) {
                    log("  GetCookies " + host + " failed hr=0x" + Integer.toHexString(hrc));
                    step.run();
                }
            }
        });
    }

    private Pointer cookieManager() {
        try {
            Pointer wv = this.webView;
            if (wv == null) {
                return null;
            }
            Memory iid = new Memory(16);
            iid.setInt(0, 0x9E8F0CF8);
            iid.setShort(4, (short) 0xE670);
            iid.setShort(6, (short) 0x4B5E);
            iid.write(8, new byte[]{(byte) 0xB2, (byte) 0xBC, 0x73, (byte) 0xE0, 0x61, (byte) 0xE3, 0x18, 0x4C}, 0, 8);
            Memory out = new Memory(8);
            if (callInt(wv, 0, iid, out) != 0) {
                log("cookieManager QueryInterface(ICoreWebView2_2) failed");
                return null;
            }
            Pointer v2 = out.getPointer(0);
            if (v2 == null) {
                log("cookieManager ICoreWebView2_2 is null");
                return null;
            }
            Memory cmOut = new Memory(8);
            int hrcm = callInt(v2, 66, cmOut);
            if (hrcm != 0) {
                log("cookieManager get_CookieManager hr=0x" + Integer.toHexString(hrcm));
                return null;
            }
            return cmOut.getPointer(0);
        } catch (Throwable t) {
            return null;
        }
    }

    private void applyZoom() {
        Pointer cw = this.controller;
        if (cw != null && Math.abs(this.zoomFactor - this.appliedZoom) > 0.0001) {
            this.appliedZoom = this.zoomFactor;
            callInt(cw, 8, Double.valueOf(this.zoomFactor));
        }
    }

    private void applyNavigation() {
        String url = this.pendingUrl;
        Pointer wv = this.webView;
        if (!this.available || wv == null || url == null || url.isEmpty()) {
            return;
        }
        // 在来源更新前保留请求，避免下一帧的 showTab 重复发起相同导航。
        if (callInt(wv, 5, new WString(url)) < 0) {
            this.pendingUrl = null;
        }
    }

    private void applyVisible() {
        boolean show = this.visible && this.available && !this.failed && !this.disposed;
        if (show == this.appliedVisible || this.hostWindow == null) {
            return;
        }
        this.appliedVisible = show;
        try {
            Pointer hw = this.hostWindow;
            Pointer cw = this.controller;
            log("applyVisible show=" + show + " hw=" + (hw != null) + " cw=" + (cw != null));
            if (hw != null) {
                int sw = user32.ShowWindow(hw, show ? SW_SHOWNOACTIVATE : SW_HIDE);
                log("  ShowWindow ret=" + sw);
            }
            if (cw != null) {
                int hrv = callInt(cw, 4, show ? 1 : 0);
                log("  put_IsVisible hr=0x" + Integer.toHexString(hrv));
            }
            if (show) {
                this.applyBounds();
            } else if (this.parentHandle != 0L) {
                Pointer pw = new Pointer(this.parentHandle);
                user32.SetFocus(pw);
                user32.SetForegroundWindow(pw);
            }
        } catch (Throwable t) {
            log("applyVisible threw: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void applyBounds() {
        Pointer cw = this.controller;
        Pointer hw = this.hostWindow;
        int x = this.windowX;
        int y = this.windowY;
        int w = this.windowW;
        int h = this.windowH;
        boolean sizeChanged = appliedW != w || appliedH != h;
        if (hw != null && (appliedX != x || appliedY != y || sizeChanged)) {
            appliedX = x;
            appliedY = y;
            appliedW = w;
            appliedH = h;
            user32.MoveWindow(hw, x, y, w, h, sizeChanged ? 1 : 0);
        }
        if (cw != null && sizeChanged) {
            RECT r = new RECT(0, 0, w, h);
            r.write();
            int hrb = callInt(cw, 6, r.getPointer());
            log("applyBounds " + x + "," + y + " " + w + "x" + h + " hr=0x" + Integer.toHexString(hrb));
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private static User32 user32;
    private static WebView2Loader loader;

    /** Client area size of the Minecraft window in physical pixels, or {0, 0} when unavailable. */
    public static int[] clientSize(long parentHwnd) {
        try {
            if (user32 == null) {
                user32 = Native.loadLibrary("user32", User32.class, W32APIOptions.DEFAULT_OPTIONS);
            }
            RECT r = new RECT(0, 0, 0, 0);
            r.write();
            if (user32.GetClientRect(new Pointer(parentHwnd), r) == 0) {
                return new int[]{0, 0};
            }
            r.read();
            return new int[]{Math.max(1, r.right - r.left), Math.max(1, r.bottom - r.top)};
        } catch (Throwable t) {
            return new int[]{0, 0};
        }
    }

    private void runHost(long parentHwnd, String userDataDir) {
        try {
            Ole32 ole = Native.loadLibrary("ole32", Ole32.class);
            int hrInit = ole.CoInitializeEx(null, 2);
            if (hrInit < 0) {
                failInitialization("CoInitializeEx failed: 0x" + Integer.toHexString(hrInit));
                return;
            }

            user32 = Native.loadLibrary("user32", User32.class, W32APIOptions.DEFAULT_OPTIONS);
            loader = loadWebView2Loader();
            if (loader == null) {
                failInitialization("WebView2Loader unavailable");
                return;
            }

            Pointer parent = new Pointer(parentHwnd);
            Pointer hw = user32.CreateWindowEx(0, "STATIC", "JelloWebView2",
                    WS_CHILD | WS_CLIPCHILDREN | WS_CLIPSIBLINGS,
                    this.windowX, this.windowY, this.windowW, this.windowH, parent, null, null, null);
            if (hw == null) {
                failInitialization("CreateWindowEx failed");
                return;
            }
            this.hostWindow = hw;

            Pointer envHandler = makeHandler((self, hr, env) -> {
                log("env hr=0x" + Integer.toHexString(hr) + " env=" + env);
                if (this.failed || this.disposed) {
                    return 0;
                }
                if (hr < 0 || env == null) {
                    failInitialization("WebView2 environment failed: 0x" + Integer.toHexString(hr));
                    return 0;
                }
                callInt(env, 1);
                Pointer ctrlHandler = makeHandler((s2, hr2, ctrl) -> {
                    log("ctrl hr=0x" + Integer.toHexString(hr2) + " ctrl=" + ctrl);
                    if (this.failed || this.disposed) {
                        return 0;
                    }
                    if (hr2 < 0 || ctrl == null) {
                        failInitialization("WebView2 controller failed: 0x" + Integer.toHexString(hr2));
                        return 0;
                    }
                    this.controller = ctrl;
                    log("ctrl addref=" + callInt(ctrl, 1));
                    int hrv0 = callInt(ctrl, 4, 0);
                    RECT r = new RECT(0, 0, this.windowW, this.windowH);
                    r.write();
                    int hrb0 = callInt(ctrl, 6, r.getPointer());
                    log("ctrl init visible=false hrv=0x" + Integer.toHexString(hrv0)
                            + " hrb=0x" + Integer.toHexString(hrb0)
                            + " bounds=" + this.windowX + "," + this.windowY + " " + this.windowW + "x" + this.windowH);
                    if (hrv0 < 0 || hrb0 < 0) {
                        failInitialization("WebView2 controller setup failed");
                        return 0;
                    }
                    registerAccelerators(ctrl);
                    PointerByReference pbr = new PointerByReference();
                    int hrView = callInt(ctrl, 25, pbr.getPointer());
                    if (hrView == 0 && pbr.getValue() != null) {
                        this.webView = pbr.getValue();
                        log("webview addref=" + callInt(this.webView, 1));
                        registerEvents(this.webView);
                        synchronized (this) {
                            if (this.failed || this.disposed) {
                                return 0;
                            }
                            this.available = true;
                        }
                        this.applyVisible();
                        log("webview ready " + this.webView);
                        logChildren(hw, "after-ready");
                        Thread probe = new Thread(() -> {
                            try {
                                Thread.sleep(2500L);
                                logChildren(hw, "after-2.5s");
                                Thread.sleep(3000L);
                                logChildren(hw, "after-5.5s");
                            } catch (Throwable ignored) {
                            }
                        }, "JelloWebView2-Probe");
                        probe.setDaemon(true);
                        probe.start();
                        this.applyZoom();
                        this.applyNavigation();
                        Listener l = this.listener;
                        if (l != null) {
                            l.onReady();
                        }
                    } else {
                        failInitialization("WebView2 core unavailable: 0x" + Integer.toHexString(hrView));
                    }
                    return 0;
                });
                int hrController = callInt(env, 3, hw, ctrlHandler);
                if (hrController < 0) {
                    failInitialization("WebView2 controller failed: 0x" + Integer.toHexString(hrController));
                }
                return 0;
            });

            int hrEnvironment = loader.CreateCoreWebView2EnvironmentWithOptions(null,
                    new WString(userDataDir == null ? "" : userDataDir), null, envHandler);
            if (hrEnvironment < 0) {
                failInitialization("WebView2 environment failed: 0x" + Integer.toHexString(hrEnvironment));
                return;
            }

            NativeMessage msg = new NativeMessage();
            while (!this.disposed) {
                boolean didWork = false;
                while (user32.PeekMessage(msg, null, 0, 0, PM_REMOVE) != 0) {
                    didWork = true;
                    user32.TranslateMessage(msg);
                    user32.DispatchMessage(msg);
                }
                Runnable task;
                while ((task = this.tasks.poll()) != null) {
                    didWork = true;
                    try {
                        task.run();
                    } catch (Throwable t) {
                        log("task failed: " + t.getClass().getSimpleName() + ": " + t.getMessage());
                    }
                }
                if (!didWork) {
                    Thread.sleep(2L);
                }
            }
        } catch (Throwable t) {
            this.available = false;
            this.applyVisible();
            failInitialization("host exception: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** True when this machine can run the native WebView2 backend (Windows + a loadable WebView2Loader.dll). */
    public static boolean isSupported() {
        WebView2Host h = instance;
        if (h != null && (h.failed || h.disposed)) return false;
        if (h != null && h.started) return true;
        return isWindows() && findLoaderFile() != null;
    }

    private static java.io.File findLoaderFile() {
        try {
            String prop = System.getProperty("jello.webview2.loader.dir", "");
            java.io.File gameDir = com.mentalfrostbyte.Client.getInstance().file != null
                    ? new java.io.File(com.mentalfrostbyte.Client.getInstance().file, "jelloweb")
                    : null;
            java.io.File[] candidates = {
                    prop.isEmpty() ? null : new java.io.File(prop, "WebView2Loader.dll"),
                    gameDir == null ? null : new java.io.File(gameDir, "WebView2Loader.dll")
            };
            for (java.io.File c : candidates) {
                if (c != null && c.isFile()) {
                    return c;
                }
            }
            String path = System.getenv("PATH");
            if (path != null) {
                for (String dir : path.split(java.io.File.pathSeparator)) {
                    java.io.File f = new java.io.File(dir, "WebView2Loader.dll");
                    if (f.isFile()) {
                        return f;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static WebView2Loader loadWebView2Loader() {
        String prop = System.getProperty("jello.webview2.loader.dir", "");
        String gameDir = com.mentalfrostbyte.Client.getInstance().file != null
                ? new java.io.File(com.mentalfrostbyte.Client.getInstance().file, "jelloweb").getAbsolutePath()
                : "";
        String[] candidates = {
                prop.isEmpty() ? null : prop + java.io.File.separator + "WebView2Loader.dll",
                gameDir.isEmpty() ? null : gameDir + java.io.File.separator + "WebView2Loader.dll",
                "WebView2Loader.dll"
        };
        for (String c : candidates) {
            try {
                if (c != null && !c.isEmpty()) {
                    return Native.loadLibrary(c, WebView2Loader.class);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Function vfn(Pointer com, int idx) {
        return Function.getFunction(com.getPointer(0).getPointer((long) idx * Native.POINTER_SIZE));
    }

    private static int callInt(Pointer com, int idx, Object... extra) {
        Object[] args = new Object[extra.length + 1];
        args[0] = com;
        System.arraycopy(extra, 0, args, 1, extra.length);
        return vfn(com, idx).invokeInt(args);
    }

    private static String readString(Pointer com, int getterIndex) {
        Memory out = new Memory(8);
        out.clear();
        if (callInt(com, getterIndex, out) != 0) {
            return null;
        }
        Pointer p = out.getPointer(0);
        return p == null ? null : p.getWideString(0);
    }

    private static boolean readBool(Pointer com, int getterIndex) {
        Memory out = new Memory(4);
        out.clear();
        if (callInt(com, getterIndex, out) != 0) {
            return false;
        }
        return out.getInt(0) != 0;
    }

    private void registerEvents(Pointer wv) {
        EventFn onSource = (self, sender, args) -> {
            try {
                String url = readString(sender, 4);
                if (url != null) {
                    this.currentSourceUrl = url;
                    this.pendingUrl = null;
                }
                Listener l = this.listener;
                if (l != null) {
                    l.onNavigationChanged(url, readBool(sender, 38), readBool(sender, 39));
                }
            } catch (Throwable ignored) {
            }
            return 0;
        };
        EventFn onTitle = (self, sender, args) -> {
            try {
                Listener l = this.listener;
                String title = readString(sender, 48);
                if (l != null && title != null) {
                    l.onTitleChanged(title);
                }
            } catch (Throwable ignored) {
            }
            return 0;
        };
        EventFn onNewWindow = (self, sender, args) -> {
            try {
                String uri = readString(args, 3);
                writeBool(args, 6, true);
                Listener l = this.listener;
                if (l != null && uri != null) {
                    l.onNewWindowRequested(uri);
                }
            } catch (Throwable ignored) {
            }
            return 0;
        };
        EventFn onCloseRequested = (self, sender, args) -> {
            try {
                Listener l = this.listener;
                if (l != null) {
                    l.onWindowCloseRequested();
                }
            } catch (Throwable ignored) {
            }
            return 0;
        };
        EventFn onProcessFailed = (self, sender, args) -> {
            log("PROCESS_FAILED kind=" + readInt(args, 3));
            return 0;
        };
        EventFn onNavStart = (self, sender, args) -> {
            Listener l = this.listener;
            if (l != null) {
                l.onLoadingChanged(true);
            }
            return 0;
        };
        EventFn onNavDone = (self, sender, args) -> {
            Listener l = this.listener;
            if (l != null) {
                l.onLoadingChanged(false);
            }
            return 0;
        };
        callInt(wv, 11, makeEventHandler(onSource), new Memory(8));
        callInt(wv, 46, makeEventHandler(onTitle), new Memory(8));
        callInt(wv, 44, makeEventHandler(onNewWindow), new Memory(8));
        callInt(wv, 59, makeEventHandler(onCloseRequested), new Memory(8));
        callInt(wv, 7, makeEventHandler(onNavStart), new Memory(8));
        callInt(wv, 15, makeEventHandler(onNavDone), new Memory(8));
        callInt(wv, 25, makeEventHandler(onProcessFailed), new Memory(8));
    }

    private void registerAccelerators(Pointer ctrl) {
        EventFn onAccel = (self, sender, args) -> {
            try {
                int kind = readInt(args, 3);
                if (kind != 0 && kind != 2) {
                    return 0;
                }
                int vk = readInt(args, 4);
                boolean ctrlDown = (user32.GetKeyState(0x11) & 0x8000) != 0;
                boolean altDown = (user32.GetKeyState(0x12) & 0x8000) != 0;
                boolean shiftDown = (user32.GetKeyState(0x10) & 0x8000) != 0;
                boolean escape = vk == 0x1B && !ctrlDown && !altDown;
                boolean ctrlCombo = ctrlDown && !altDown && (vk == 0x57 || vk == 0x52 || vk == 0x54 || vk == 0x09
                        || vk == 0x4C || vk == 0x44 || vk == 0xBB || vk == 0xBD || vk == 0x30 || vk == 0x6B || vk == 0x6D);
                boolean fKey = vk == 0x74;
                if (!escape && !ctrlCombo && !fKey) {
                    return 0;
                }
                writeBool(args, 8, true);
                Listener l = this.listener;
                if (l != null) {
                    l.onAcceleratorKey(vk, ctrlDown, altDown, shiftDown);
                }
            } catch (Throwable ignored) {
            }
            return 0;
        };
        callInt(ctrl, 19, makeEventHandler(onAccel), new Memory(8));
    }

    private static int readInt(Pointer com, int getterIndex) {
        Memory out = new Memory(4);
        out.clear();
        if (callInt(com, getterIndex, out) != 0) {
            return 0;
        }
        return out.getInt(0);
    }

    private static void writeBool(Pointer com, int putterIndex, boolean value) {
        callInt(com, putterIndex, value ? 1 : 0);
    }

    private Pointer makeEventHandler(EventFn handler) {
        QueryInterfaceFn qi = (self, riid, ppv) -> {
            ppv.setPointer(0, self);
            return 0;
        };
        RefFn addRef = self -> 1;
        RefFn release = self -> 1;
        this.keepAlive.add(qi);
        this.keepAlive.add(addRef);
        this.keepAlive.add(release);
        this.keepAlive.add(handler);
        Memory vtbl = new Memory(4L * Native.POINTER_SIZE);
        vtbl.setPointer(0L, CallbackReference.getFunctionPointer(qi));
        vtbl.setPointer(Native.POINTER_SIZE, CallbackReference.getFunctionPointer(addRef));
        vtbl.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(release));
        vtbl.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(handler));
        Memory obj = new Memory(Native.POINTER_SIZE);
        obj.setPointer(0L, vtbl);
        this.keepAlive.add(vtbl);
        this.keepAlive.add(obj);
        return obj;
    }

    private Pointer makeHandler(InvokeHrPtr handler) {
        QueryInterfaceFn qi = (self, riid, ppv) -> {
            ppv.setPointer(0, self);
            return 0;
        };
        RefFn addRef = self -> 1;
        RefFn release = self -> 1;
        this.keepAlive.add(qi);
        this.keepAlive.add(addRef);
        this.keepAlive.add(release);
        this.keepAlive.add(handler);
        Memory vtbl = new Memory(4L * Native.POINTER_SIZE);
        vtbl.setPointer(0L, CallbackReference.getFunctionPointer(qi));
        vtbl.setPointer(Native.POINTER_SIZE, CallbackReference.getFunctionPointer(addRef));
        vtbl.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(release));
        vtbl.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(handler));
        Memory obj = new Memory(Native.POINTER_SIZE);
        obj.setPointer(0L, vtbl);
        this.keepAlive.add(vtbl);
        this.keepAlive.add(obj);
        return obj;
    }
}
