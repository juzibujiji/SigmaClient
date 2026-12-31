package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import org.cef.browser.LwjglCefBrowserOsr;

/**
 * Represents a single persistent browser tab inside {@link JelloWebManager}.
 * <p>
 * A tab starts on the clean {@code Jello Web} Home view ({@code homeView == true}, no native {@link LwjglCefBrowserOsr}
 * spun up until the user navigates to a URL or clicks a bookmark) and seamlessly switches between the Home view and its
 * live Chromium session without destroying cookies, WebRTC streams, or audio.
 */
public final class WebTab {
    private static int NEXT_ID = 1;

    public final int id;
    private volatile String title = "Jello Web";
    private volatile String currentUrl = "";
    private volatile String pendingUrl = null;
    private volatile boolean homeView = true;
    private volatile boolean loading = false;
    private volatile float loadingProgress = 0.0F;
    private volatile boolean canGoBack = false;
    private volatile boolean canGoForward = false;
    private volatile double zoomLevel = 0.0;
    private volatile LwjglCefBrowserOsr browser;

    public WebTab() {
        this.id = NEXT_ID++;
    }

    public boolean isHomeView() {
        return this.homeView || !hasPage();
    }

    private boolean hasPage() {
        return this.browser != null || !getPageUrl().isEmpty();
    }

    public void showHomeView() {
        this.homeView = true;
    }

    public String getDisplayTitle() {
        if (isHomeView()) {
            return "Jello Web";
        }
        String t = this.title;
        if (t != null && !t.trim().isEmpty() && !"about:blank".equalsIgnoreCase(t.trim())) {
            return t.trim();
        }
        String u = getEffectiveUrl();
        if (u != null && !u.isEmpty()) {
            String host = BookmarkManager.extractHost(u);
            return host.isEmpty() ? u : host;
        }
        return "New Tab";
    }

    public String getEffectiveUrl() {
        return this.homeView ? "" : getPageUrl();
    }

    private String getPageUrl() {
        String pending = this.pendingUrl;
        if (pending != null && !pending.isEmpty()) {
            return pending;
        }
        return this.currentUrl != null ? this.currentUrl : "";
    }

    public String getTitle() {
        return this.title;
    }

    public void setTitle(String title) {
        if (title != null && !title.trim().isEmpty()) {
            this.title = title.trim();
        }
    }

    public String getCurrentUrl() {
        return this.currentUrl;
    }

    public void setCurrentUrl(String url) {
        if (url != null) {
            this.currentUrl = url;
            if (!url.isEmpty() && !"about:blank".equalsIgnoreCase(url)) {
                this.pendingUrl = null;
            }
        }
    }

    public String getPendingUrl() {
        return this.pendingUrl;
    }

    public void setPendingUrl(String pendingUrl) {
        this.pendingUrl = pendingUrl;
        if (pendingUrl != null && !pendingUrl.isEmpty()) {
            this.homeView = false;
        }
    }

    public boolean isLoading() {
        return this.loading;
    }

    public void setLoading(boolean loading) {
        this.loading = loading;
        if (!loading) {
            this.loadingProgress = 1.0F;
        }
    }

    public float getLoadingProgress() {
        return this.loadingProgress;
    }

    public void setLoadingProgress(float progress) {
        this.loadingProgress = Math.max(0.0F, Math.min(1.0F, progress));
    }

    public boolean canGoBack() {
        return hasPage() && (this.homeView || this.canGoBack);
    }

    public boolean canGoForward() {
        return !isHomeView() && this.canGoForward;
    }

    public void updateNavState(boolean isLoading, boolean canGoBack, boolean canGoForward) {
        if (isLoading && !this.loading) {
            this.loadingProgress = 0.12F;
        } else if (!isLoading) {
            this.loadingProgress = 1.0F;
        }
        this.loading = isLoading;
        this.canGoBack = canGoBack;
        this.canGoForward = canGoForward;
    }

    public LwjglCefBrowserOsr getBrowser() {
        return this.browser;
    }

    public void attachBrowser(LwjglCefBrowserOsr browser) {
        this.browser = browser;
    }

    public double getZoomLevel() {
        return this.zoomLevel;
    }

    public void setZoomLevel(double newZoom) {
        double clamped = Math.max(-5.0, Math.min(7.0, Math.round(newZoom * 2.0) / 2.0));
        this.zoomLevel = clamped;
        LwjglCefBrowserOsr b = this.browser;
        if (b != null) {
            try {
                b.setZoomLevel(clamped);
            } catch (Throwable ignored) {
            }
        }
    }

    public void adjustZoom(double step) {
        setZoomLevel(this.zoomLevel + step);
    }

    public void resetZoom() {
        setZoomLevel(0.0);
    }

    public int getZoomPercent() {
        return (int) Math.round(Math.pow(1.2, this.zoomLevel) * 100.0);
    }

    public void applyStoredZoomToBrowser() {
        LwjglCefBrowserOsr b = this.browser;
        if (b != null && Math.abs(this.zoomLevel) > 0.001) {
            try {
                b.setZoomLevel(this.zoomLevel);
            } catch (Throwable ignored) {
            }
        }
    }

    public void navigate(String rawInput, JelloWebManager manager) {
        String url = BookmarkManager.normalizeUrl(rawInput);
        if (url.isEmpty()) {
            this.homeView = true;
            return;
        }
        this.homeView = false;
        this.currentUrl = url;
        this.title = BookmarkManager.extractHost(url);
        if (this.title.isEmpty()) {
            this.title = url;
        }

        LwjglCefBrowserOsr b = this.browser;
        if (b != null) {
            this.pendingUrl = null;
            b.loadURL(url);
            return;
        }
        this.pendingUrl = url;
        manager.ensureTabBrowserCreated(this);
        WebView2Host wv2 = WebView2Host.getInstance();
        if (wv2.isStarted() && manager.getActiveTab() == this) {
            wv2.navigate(url);
        }
    }

    public void goBack() {
        if (isHomeView()) {
            if (hasPage()) {
                this.homeView = false;
            }
            return;
        }
        LwjglCefBrowserOsr b = this.browser;
        if (b != null) {
            if (b.canGoBack()) {
                b.goBack();
            }
        } else if (WebView2Host.getInstance().isStarted()) {
            WebView2Host.getInstance().goBack();
        }
    }

    public void goForward() {
        if (isHomeView()) {
            return;
        }
        LwjglCefBrowserOsr b = this.browser;
        if (b != null) {
            if (b.canGoForward()) {
                b.goForward();
            }
        } else if (WebView2Host.getInstance().isStarted()) {
            WebView2Host.getInstance().goForward();
        }
    }

    public void reloadOrStop() {
        if (isHomeView()) {
            return;
        }
        LwjglCefBrowserOsr b = this.browser;
        if (b != null) {
            if (this.loading) {
                b.stopLoad();
            } else {
                b.reload();
            }
        } else if (WebView2Host.getInstance().isStarted()) {
            if (this.loading) {
                WebView2Host.getInstance().stop();
            } else {
                WebView2Host.getInstance().reload();
            }
        }
    }

    public void closeAndDestroy(boolean onRenderThread) {
        LwjglCefBrowserOsr b = this.browser;
        this.browser = null;
        this.pendingUrl = null;
        if (b != null) {
            try {
                b.destroyGlAndNativeBuffers(onRenderThread);
            } catch (Throwable ignored) {
            }
            try {
                b.setCloseAllowed();
                b.close(true);
            } catch (Throwable ignored) {
            }
        }
    }
}
