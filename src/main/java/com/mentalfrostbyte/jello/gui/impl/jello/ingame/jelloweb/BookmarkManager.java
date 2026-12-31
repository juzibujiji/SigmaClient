package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.util.game.render.SafeTextureUploader;
import com.mentalfrostbyte.jello.util.system.FileUtil;
import org.newdawn.slick.opengl.Texture;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Persistent bookmark & UI preference store ({@code sigma5/jelloweb/bookmarks.json}) with real website favicon
 * fetching (including a pure-Java Windows {@code .ico} BMP/DIB + PNG multi-directory decoder and live HTML
 * {@code <link rel="icon">} extraction), deterministic themed fallback badge colors, and persisted Dark/Light mode
 * and custom window bounds.
 */
public final class BookmarkManager {

    public static final class BookmarkEntry {
        public final String title;
        public final String url;
        public final String host;
        public final int accentColor;
        public final String monogram;

        public BookmarkEntry(String title, String url) {
            this.url = normalizeUrl(url);
            this.host = extractFullHost(this.url);
            String cleanTitle = (title == null || title.trim().isEmpty()) ? deriveDisplayName(this.url) : title.trim();
            this.title = cleanTitle;
            this.accentColor = computeDomainColor(this.url, cleanTitle);
            this.monogram = computeMonogram(cleanTitle, this.url);
        }
    }

    public static final class PresetSite {
        public final String title;
        public final String url;

        public PresetSite(String title, String url) {
            this.title = title;
            this.url = url;
        }
    }

    public static final List<PresetSite> QUICK_PRESETS;

    static {
        List<PresetSite> list = new ArrayList<>();
        list.add(new PresetSite("云·鸣潮", "https://mc.kurogames.com/cloud/"));
        list.add(new PresetSite("网易云游戏", "https://cg.163.com/"));
        list.add(new PresetSite("云·原神", "https://ys.mihoyo.com/cloud/"));
        list.add(new PresetSite("Bilibili", "https://www.bilibili.com/"));
        list.add(new PresetSite("YouTube", "https://www.youtube.com/"));
        QUICK_PRESETS = Collections.unmodifiableList(list);
    }

    private static final int[] BADGE_PALETTE = new int[]{
            0xFF3B82F6, // Ocean Blue
            0xFF6366F1, // Indigo
            0xFF8B5CF6, // Violet
            0xFFEC4899, // Pink
            0xFFF43F5E, // Rose
            0xFFF59E0B, // Amber
            0xFF10B981, // Emerald
            0xFF14B8A6, // Teal
            0xFF0EA5E9, // Sky
            0xFF334155  // Slate
    };

    private static final Pattern LINK_TAG_PATTERN = Pattern.compile(
            "<link\\b[^>]*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern REL_ATTR_PATTERN = Pattern.compile(
            "\\brel\\s*=\\s*[\"']([^\"']*)[\"']",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern HREF_ATTR_PATTERN = Pattern.compile(
            "\\bhref\\s*=\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE
    );

    private final CopyOnWriteArrayList<BookmarkEntry> bookmarks = new CopyOnWriteArrayList<>();
    private final Map<String, BufferedImage> pendingFaviconImages = new ConcurrentHashMap<>();
    private final Map<String, Texture> faviconTextures = new ConcurrentHashMap<>();
    private final Set<String> checkedLocalIcons = ConcurrentHashMap.newKeySet();
    private final Map<String, Boolean> attemptedFavicons = new ConcurrentHashMap<>();
    private final ExecutorService faviconPool = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "JelloWeb-Favicon");
        t.setDaemon(true);
        return t;
    });

    // Persisted UI state in bookmarks.json
    private volatile boolean darkMode = false;
    private volatile boolean hasCustomBounds = false;
    private volatile float customX = 0.0F;
    private volatile float customY = 0.0F;
    private volatile float customW = 0.0F;
    private volatile float customH = 0.0F;

    private boolean loaded = false;
    private final File directory;

    public BookmarkManager() {
        this(null);
    }

    BookmarkManager(File directory) {
        this.directory = directory;
    }

    public synchronized void ensureLoaded() {
        if (this.loaded) {
            return;
        }
        this.loaded = true;

        cleanInvalidCachedFavicons();

        File file = getBookmarksFile();
        if (!file.exists()) {
            this.bookmarks.add(new BookmarkEntry("云·鸣潮", "https://mc.kurogames.com/cloud/"));
            this.bookmarks.add(new BookmarkEntry("网易云游戏", "https://cg.163.com/"));
            this.bookmarks.add(new BookmarkEntry("Bilibili", "https://www.bilibili.com/"));
            save();
            return;
        }

        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            JsonElement rootEl = new JsonParser().parse(reader);
            if (rootEl != null && rootEl.isJsonObject()) {
                JsonObject root = rootEl.getAsJsonObject();
                if (root.has("darkMode") && root.get("darkMode").isJsonPrimitive()) {
                    this.darkMode = root.get("darkMode").getAsBoolean();
                }
                if (root.has("hasCustomBounds") && root.get("hasCustomBounds").isJsonPrimitive()
                        && root.get("hasCustomBounds").getAsBoolean()
                        && root.has("customW") && root.has("customH")) {
                    float cw = root.get("customW").getAsFloat();
                    float ch = root.get("customH").getAsFloat();
                    if (cw >= 400.0F && ch >= 260.0F) {
                        this.hasCustomBounds = true;
                        this.customX = root.has("customX") ? root.get("customX").getAsFloat() : 60.0F;
                        this.customY = root.has("customY") ? root.get("customY").getAsFloat() : 40.0F;
                        this.customW = cw;
                        this.customH = ch;
                    }
                }
                if (root.has("bookmarks") && root.get("bookmarks").isJsonArray()) {
                    JsonArray arr = root.getAsJsonArray("bookmarks");
                    for (JsonElement el : arr) {
                        if (el != null && el.isJsonObject()) {
                            JsonObject obj = el.getAsJsonObject();
                            String url = obj.has("url") ? obj.get("url").getAsString() : "";
                            String title = obj.has("title") ? obj.get("title").getAsString() : "";
                            if (!url.trim().isEmpty()) {
                                this.bookmarks.add(new BookmarkEntry(title, url));
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Client.logger.warn("Failed to read jelloweb/bookmarks.json", t);
        }
    }

    private void cleanInvalidCachedFavicons() {
        try {
            File cacheDir = new File(getJelloWebDir(), "favicons");
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f != null && f.isFile() && f.length() <= 64L) {
                        f.delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public boolean isDarkMode() {
        ensureLoaded();
        return this.darkMode;
    }

    public synchronized void setDarkMode(boolean darkMode) {
        ensureLoaded();
        if (this.darkMode != darkMode) {
            this.darkMode = darkMode;
            save();
        }
    }

    public boolean hasCustomBounds() {
        ensureLoaded();
        return this.hasCustomBounds;
    }

    public float getCustomX() {
        return this.customX;
    }

    public float getCustomY() {
        return this.customY;
    }

    public float getCustomW() {
        return this.customW;
    }

    public float getCustomH() {
        return this.customH;
    }

    public synchronized void setCustomBounds(float x, float y, float w, float h, boolean persistToDisk) {
        ensureLoaded();
        this.hasCustomBounds = true;
        this.customX = x;
        this.customY = y;
        this.customW = w;
        this.customH = h;
        if (persistToDisk) {
            save();
        }
    }

    public List<BookmarkEntry> getBookmarks() {
        ensureLoaded();
        return this.bookmarks;
    }

    public synchronized void addBookmark(String title, String rawUrl) {
        ensureLoaded();
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return;
        }
        String normalized = normalizeUrl(rawUrl);
        BookmarkEntry entry = new BookmarkEntry(title, normalized);
        this.bookmarks.add(entry);
        save();
        String host = extractFullHost(entry.url);
        if (!host.isEmpty()) {
            this.attemptedFavicons.remove(host);
        }
        requestFaviconAsync(entry.url);
    }

    public synchronized void updateBookmark(int index, String title, String rawUrl) {
        ensureLoaded();
        if (index < 0 || index >= this.bookmarks.size() || rawUrl == null || rawUrl.trim().isEmpty()) {
            return;
        }
        String normalized = normalizeUrl(rawUrl);
        BookmarkEntry updated = new BookmarkEntry(title, normalized);
        this.bookmarks.set(index, updated);
        save();
        String host = extractFullHost(updated.url);
        if (!host.isEmpty() && !this.faviconTextures.containsKey(host)) {
            this.attemptedFavicons.remove(host);
        }
        requestFaviconAsync(updated.url);
    }

    public synchronized void removeBookmark(int index) {
        ensureLoaded();
        if (index >= 0 && index < this.bookmarks.size()) {
            this.bookmarks.remove(index);
            save();
        }
    }

    synchronized void moveBookmark(BookmarkEntry entry, int target) {
        int source = getBookmarks().indexOf(entry);
        if (source < 0 || source == target || target < 0 || target >= this.bookmarks.size()) {
            return;
        }
        this.bookmarks.remove(source);
        this.bookmarks.add(target, entry);
        save();
    }

    synchronized void restoreBookmark(BookmarkEntry entry, int index) {
        this.bookmarks.add(Math.min(index, this.bookmarks.size()), entry);
        save();
    }

    public synchronized void save() {
        try {
            File file = getBookmarksFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JsonObject root = new JsonObject();
            root.addProperty("darkMode", this.darkMode);
            root.addProperty("hasCustomBounds", this.hasCustomBounds);
            if (this.hasCustomBounds) {
                root.addProperty("customX", Math.round(this.customX));
                root.addProperty("customY", Math.round(this.customY));
                root.addProperty("customW", Math.round(this.customW));
                root.addProperty("customH", Math.round(this.customH));
            }
            JsonArray arr = new JsonArray();
            for (BookmarkEntry entry : this.bookmarks) {
                JsonObject item = new JsonObject();
                item.addProperty("title", entry.title);
                item.addProperty("url", entry.url);
                arr.add(item);
            }
            root.add("bookmarks", arr);
            FileUtil.save(root, file);
        } catch (Throwable t) {
            Client.logger.warn("Failed to save jelloweb/bookmarks.json", t);
        }
    }

    /**
     * Called when a live Chromium page discovers an explicit favicon URL from its DOM {@code <link rel="icon">}
     * so subdomains / SPAs with CDN-hosted favicons update their cached icon immediately.
     */
    public void notifyResolvedFaviconUrl(String pageUrl, String iconUrl) {
        String host = extractFullHost(pageUrl);
        if (host.isEmpty() || iconUrl == null || iconUrl.trim().isEmpty()) {
            return;
        }
        if (this.faviconTextures.containsKey(host) || this.pendingFaviconImages.containsKey(host)) {
            return;
        }
        String trimmedIcon = iconUrl.trim();
        if (!trimmedIcon.startsWith("http://") && !trimmedIcon.startsWith("https://")) {
            return;
        }
        this.faviconPool.submit(() -> {
            BufferedImage img = downloadAndDecodeIcon(trimmedIcon);
            if (img != null) {
                storeDecodedFavicon(host, img);
            }
        });
    }

    /**
     * Must be called on the Minecraft render thread: uploads any newly decoded favicon images via
     * {@link SafeTextureUploader} and returns the cached {@link Texture} if available, or {@code null} to render
     * the fallback monogram badge while fetching.
     */
    public Texture pollFaviconTextureOnRenderThread(String url) {
        String host = extractFullHost(url);
        if (host.isEmpty()) {
            return null;
        }
        return pollIcon(host, url);
    }

    // 查看站点数据不能因缺少图标而向浏览过的站点发送请求。
    public Texture pollLocalIcon(String domain) {
        String host = domain.startsWith(".") ? domain.substring(1) : domain;
        if (host.startsWith("www.")) host = host.substring(4);
        return host.isEmpty() ? null : pollIcon(host, null);
    }

    private Texture pollIcon(String host, String url) {
        Texture existing = this.faviconTextures.get(host);
        if (existing != null) {
            return existing;
        }
        BufferedImage pending = this.pendingFaviconImages.remove(host);
        if (pending != null) {
            Texture uploaded = SafeTextureUploader.upload("jelloweb_fav_v2_" + host, pending, false);
            if (uploaded != null) {
                this.faviconTextures.put(host, uploaded);
                return uploaded;
            }
        }
        if (url != null) {
            requestFaviconAsync(url);
        } else if (!attemptedFavicons.containsKey(host) && checkedLocalIcons.add(host)) {
            faviconPool.submit(() -> loadLocalIcon(host));
        }
        return null;
    }

    private File iconFile(String host) {
        String name = host.replaceAll("[^a-zA-Z0-9._-]", "_") + "_v2.png";
        return new File(new File(getJelloWebDir(), "favicons"), name);
    }

    private boolean loadLocalIcon(String host) {
        File file = iconFile(host);
        try {
            if (file.length() <= 64L) return false;
            BufferedImage image = ImageIO.read(file);
            if (image == null || image.getWidth() < 12 || image.getHeight() < 12) return false;
            // v2 缓存已经带透明保护边，重复缩放会让图标偏离中心。
            int storedSize = 64 + getFaviconGuardPx();
            if (image.getWidth() != storedSize || image.getHeight() != storedSize) {
                image = normalizeIconSize(image, 64);
            }
            pendingFaviconImages.putIfAbsent(host, image);
            return true;
        } catch (java.io.IOException ignored) {
            return false;
        }
    }

    public void requestFaviconAsync(String rawPageUrl) {
        String pageUrl = normalizeUrl(rawPageUrl);
        String host = extractFullHost(pageUrl);
        if (host.isEmpty() || Boolean.TRUE.equals(this.attemptedFavicons.putIfAbsent(host, Boolean.TRUE))) {
            return;
        }

        this.faviconPool.submit(() -> {
            if (loadLocalIcon(host)) return;

            Set<String> candidates = new LinkedHashSet<>();
            // 1. Try fast standard origin endpoints FIRST so opening bookmarks never wastes bandwidth scraping 48KB HTML!
            String schemeOrigin = pageUrl.startsWith("http://") ? ("http://" + host) : ("https://" + host);
            candidates.add(schemeOrigin + "/favicon.ico");
            candidates.add(schemeOrigin + "/favicon.png");
            candidates.add(schemeOrigin + "/apple-touch-icon.png");

            String rootDomain = extractRootDomain(host);
            if (!rootDomain.isEmpty() && !rootDomain.equals(host)) {
                candidates.add("https://www." + rootDomain + "/favicon.ico");
                candidates.add("https://" + rootDomain + "/favicon.ico");
            } else if (!host.startsWith("www.")) {
                candidates.add("https://www." + host + "/favicon.ico");
            }

            for (String candidate : candidates) {
                BufferedImage decoded = downloadAndDecodeIcon(candidate);
                if (decoded != null) {
                    storeDecodedFavicon(host, decoded);
                    return;
                }
            }

            // 2. Fallback: inspect <link rel="icon"> only if standard endpoints returned nothing
            Set<String> htmlCandidates = new LinkedHashSet<>();
            extractHtmlIconLinks(pageUrl, htmlCandidates);
            htmlCandidates.removeAll(candidates);
            for (String candidate : htmlCandidates) {
                BufferedImage decoded = downloadAndDecodeIcon(candidate);
                if (decoded != null) {
                    storeDecodedFavicon(host, decoded);
                    return;
                }
            }
        });
    }

    private void storeDecodedFavicon(String host, BufferedImage rawDecoded) {
        BufferedImage scaled = normalizeIconSize(rawDecoded, 64);
        try {
            File cacheDir = new File(getJelloWebDir(), "favicons");
            if (!cacheDir.exists()) {
                cacheDir.mkdirs();
            }
            ImageIO.write(scaled, "PNG", iconFile(host));
        } catch (Throwable ignored) {
        }
        this.pendingFaviconImages.put(host, scaled);
    }

    private static void extractHtmlIconLinks(String pageUrl, Set<String> outCandidates) {
        if (pageUrl == null || (!pageUrl.startsWith("http://") && !pageUrl.startsWith("https://"))) {
            return;
        }
        HttpURLConnection conn = null;
        try {
            URI baseUri = URI.create(pageUrl);
            conn = (HttpURLConnection) baseUri.toURL().openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/135.0.0.0 Safari/537.36");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                URI effectiveUri = conn.getURL() != null ? conn.getURL().toURI() : baseUri;
                byte[] headBytes = readUpTo(conn.getInputStream(), 49_152);
                if (headBytes.length > 0) {
                    String html = new String(headBytes, StandardCharsets.UTF_8);
                    List<String> appleIcons = new ArrayList<>();
                    List<String> stdIcons = new ArrayList<>();
                    Matcher linkMatcher = LINK_TAG_PATTERN.matcher(html);
                    while (linkMatcher.find()) {
                        String tag = linkMatcher.group();
                        Matcher relM = REL_ATTR_PATTERN.matcher(tag);
                        if (!relM.find()) {
                            continue;
                        }
                        String rel = relM.group(1).toLowerCase(Locale.ROOT);
                        if (!rel.contains("icon")) {
                            continue;
                        }
                        Matcher hrefM = HREF_ATTR_PATTERN.matcher(tag);
                        if (!hrefM.find()) {
                            continue;
                        }
                        String rawHref = hrefM.group(1).trim().replace("&amp;", "&");
                        if (rawHref.isEmpty() || rawHref.startsWith("data:") || rawHref.endsWith(".svg")) {
                            continue;
                        }
                        String resolved = resolveHref(effectiveUri, rawHref);
                        if (resolved != null) {
                            if (rel.contains("apple-touch-icon")) {
                                appleIcons.add(resolved);
                            } else {
                                stdIcons.add(resolved);
                            }
                        }
                    }
                    // Prefer standard rel="icon" first (often transparent background), then apple-touch-icon
                    outCandidates.addAll(stdIcons);
                    outCandidates.addAll(appleIcons);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String resolveHref(URI base, String href) {
        try {
            if (href.startsWith("//")) {
                String scheme = base.getScheme() != null ? base.getScheme() : "https";
                return scheme + ":" + href;
            }
            if (href.startsWith("http://") || href.startsWith("https://")) {
                return href;
            }
            return base.resolve(href).toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static BufferedImage downloadAndDecodeIcon(String iconUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) URI.create(iconUrl).toURL().openConnection();
            conn.setConnectTimeout(1800);
            conn.setReadTimeout(2000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/135.0.0.0 Safari/537.36");
            conn.setRequestProperty("Accept", "image/png,image/x-icon,image/vnd.microsoft.icon,image/*,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                byte[] bytes = readUpTo(conn.getInputStream(), 1_048_576);
                if (bytes.length >= 22) {
                    BufferedImage decoded = decodeImageOrIco(bytes);
                    if (decoded != null && decoded.getWidth() >= 12 && decoded.getHeight() >= 12) {
                        return decoded;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return null;
    }

    private static byte[] readUpTo(InputStream is, int maxBytes) throws Exception {
        if (is == null) {
            return new byte[0];
        }
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(16384, maxBytes))) {
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while (total < maxBytes && (n = in.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
                bos.write(buf, 0, n);
                total += n;
            }
            return bos.toByteArray();
        }
    }

    /**
     * Pure-Java decoder supporting PNG/JPEG/GIF/BMP via {@link ImageIO} AND multi-resolution Windows {@code .ico}
     * containers (both embedded PNG slices and 32-bit/24-bit/8-bit/4-bit bottom-up DIB/BMP XOR+AND masks), which
     * standard JDK {@code ImageIO.read} returns {@code null} on!
     */
    public static BufferedImage decodeImageOrIco(byte[] bytes) {
        if (bytes == null || bytes.length < 22) {
            return null;
        }
        // Check Windows ICO header: Reserved=0x0000, Type=0x0001 (Icon) or 0x0002 (Cursor), Count >= 1
        int reserved = readLe16(bytes, 0);
        int type = readLe16(bytes, 2);
        int count = readLe16(bytes, 4);
        if (reserved == 0 && (type == 1 || type == 2) && count >= 1 && count <= 64 && bytes.length >= 6 + count * 16) {
            BufferedImage best = null;
            int bestScore = -1;
            for (int i = 0; i < count; i++) {
                int entryOff = 6 + i * 16;
                int w = bytes[entryOff] & 0xFF;
                int h = bytes[entryOff + 1] & 0xFF;
                if (w == 0) w = 256;
                if (h == 0) h = 256;
                int bppHint = readLe16(bytes, entryOff + 6);
                int dataSize = readLe32(bytes, entryOff + 8);
                int dataOffset = readLe32(bytes, entryOff + 12);
                if (dataOffset < 6 || dataSize <= 16 || (long) dataOffset + (long) dataSize > bytes.length) {
                    continue;
                }
                BufferedImage candidate = decodeSingleIcoEntry(bytes, dataOffset, dataSize, w, h);
                if (candidate == null) {
                    continue;
                }
                int cw = candidate.getWidth();
                int ch = candidate.getHeight();
                // Prefer crisp sizes in [48..128], then larger/higher-bpp icons
                int sizeScore = (cw >= 48 && cw <= 128) ? (1000 + cw) : (cw > 128 ? 900 : cw * 10);
                int score = sizeScore * 100 + Math.max(bppHint, 32);
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
            if (best != null) {
                return best;
            }
        }

        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static BufferedImage decodeSingleIcoEntry(byte[] buf, int offset, int length, int dirW, int dirH) {
        try {
            // Embedded PNG magic: 89 50 4E 47
            if (length >= 8
                    && (buf[offset] & 0xFF) == 0x89
                    && (buf[offset + 1] & 0xFF) == 0x50
                    && (buf[offset + 2] & 0xFF) == 0x4E
                    && (buf[offset + 3] & 0xFF) == 0x47) {
                return ImageIO.read(new ByteArrayInputStream(buf, offset, length));
            }

            // DIB BITMAPINFOHEADER (40 bytes)
            int headerSize = readLe32(buf, offset);
            if (headerSize < 40 || offset + headerSize > buf.length) {
                return null;
            }
            int bmpW = readLe32(buf, offset + 4);
            int bmpH2 = readLe32(buf, offset + 8); // Stored height is 2 * iconHeight (XOR bitmap + 1-bit AND mask)
            int bpp = readLe16(buf, offset + 14);
            int compression = readLe32(buf, offset + 16);
            int clrUsed = readLe32(buf, offset + 32);

            int w = bmpW > 0 ? bmpW : dirW;
            int h = bmpH2 > 0 ? (bmpH2 / 2) : dirH;
            if (w <= 0 || h <= 0 || w > 512 || h > 512 || compression != 0) {
                return null;
            }

            int paletteEntries = 0;
            if (bpp <= 8) {
                paletteEntries = clrUsed > 0 ? clrUsed : (1 << bpp);
            }
            int paletteOffset = offset + headerSize;
            int xorOffset = paletteOffset + paletteEntries * 4;
            int xorRowStride = ((w * bpp + 31) / 32) * 4;
            int andOffset = xorOffset + xorRowStride * h;
            int andRowStride = ((w + 31) / 32) * 4;

            if (xorOffset + xorRowStride * h > offset + length) {
                return null;
            }
            boolean hasAndMask = (andOffset + andRowStride * h <= offset + length);

            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            boolean anyNonZeroAlpha32 = false;

            if (bpp == 32) {
                for (int y = 0; y < h; y++) {
                    int srcRow = xorOffset + (h - 1 - y) * xorRowStride;
                    for (int x = 0; x < w; x++) {
                        int p = srcRow + x * 4;
                        int b = buf[p] & 0xFF;
                        int g = buf[p + 1] & 0xFF;
                        int r = buf[p + 2] & 0xFF;
                        int a = buf[p + 3] & 0xFF;
                        if (a != 0) {
                            anyNonZeroAlpha32 = true;
                        }
                        img.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                    }
                }
                // Legacy 32-bpp ICOs with 0 in alpha channel rely on the 1-bit AND mask for transparency
                if (!anyNonZeroAlpha32) {
                    for (int y = 0; y < h; y++) {
                        int andRow = andOffset + (h - 1 - y) * andRowStride;
                        for (int x = 0; x < w; x++) {
                            boolean transparent = hasAndMask && (((buf[andRow + (x >> 3)] >> (7 - (x & 7))) & 1) != 0);
                            int rgb = img.getRGB(x, y) & 0x00FFFFFF;
                            img.setRGB(x, y, transparent ? 0 : (0xFF000000 | rgb));
                        }
                    }
                }
                return img;
            } else if (bpp == 24) {
                for (int y = 0; y < h; y++) {
                    int srcRow = xorOffset + (h - 1 - y) * xorRowStride;
                    int andRow = andOffset + (h - 1 - y) * andRowStride;
                    for (int x = 0; x < w; x++) {
                        int p = srcRow + x * 3;
                        int b = buf[p] & 0xFF;
                        int g = buf[p + 1] & 0xFF;
                        int r = buf[p + 2] & 0xFF;
                        boolean transparent = hasAndMask && (((buf[andRow + (x >> 3)] >> (7 - (x & 7))) & 1) != 0);
                        img.setRGB(x, y, transparent ? 0 : (0xFF000000 | (r << 16) | (g << 8) | b));
                    }
                }
                return img;
            } else if (bpp == 8 || bpp == 4 || bpp == 1) {
                int[] palette = new int[paletteEntries];
                for (int i = 0; i < paletteEntries; i++) {
                    int po = paletteOffset + i * 4;
                    int b = buf[po] & 0xFF;
                    int g = buf[po + 1] & 0xFF;
                    int r = buf[po + 2] & 0xFF;
                    palette[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
                for (int y = 0; y < h; y++) {
                    int srcRow = xorOffset + (h - 1 - y) * xorRowStride;
                    int andRow = andOffset + (h - 1 - y) * andRowStride;
                    for (int x = 0; x < w; x++) {
                        int idx;
                        if (bpp == 8) {
                            idx = buf[srcRow + x] & 0xFF;
                        } else if (bpp == 4) {
                            int byteVal = buf[srcRow + (x >> 1)] & 0xFF;
                            idx = ((x & 1) == 0) ? (byteVal >> 4) : (byteVal & 0x0F);
                        } else {
                            idx = (buf[srcRow + (x >> 3)] >> (7 - (x & 7))) & 1;
                        }
                        boolean transparent = hasAndMask && (((buf[andRow + (x >> 3)] >> (7 - (x & 7))) & 1) != 0);
                        int argb = (idx >= 0 && idx < palette.length) ? palette[idx] : 0xFF000000;
                        img.setRGB(x, y, transparent ? 0 : argb);
                    }
                }
                return img;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int readLe16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readLe32(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static BufferedImage normalizeIconSize(BufferedImage src, int targetSize) {
        // Multi-step progressive downscale when source is > 2x target (e.g. 180x180 apple-touch-icon -> 64x64)
        // so Java2D BICUBIC doesn't alias high-frequency logo edges!
        BufferedImage cur = src;
        int cw = cur.getWidth();
        int ch = cur.getHeight();
        while (cw > targetSize * 2 && ch > targetSize * 2) {
            cw = Math.max(targetSize, cw / 2);
            ch = Math.max(targetSize, ch / 2);
            BufferedImage step = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
            Graphics2D gs = step.createGraphics();
            try {
                gs.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                gs.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                gs.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                gs.drawImage(cur, 0, 0, cw, ch, null);
            } finally {
                gs.dispose();
            }
            cur = step;
        }

        // Add 2px transparent guard border on right/bottom so SafeTextureUploader POT padding never bleeds
        int guard = 2;
        BufferedImage dst = new BufferedImage(targetSize + guard, targetSize + guard, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(cur, 0, 0, targetSize, targetSize, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    public static int getFaviconGuardPx() {
        return 2;
    }

    public void shutdown() {
        this.faviconPool.shutdownNow();
    }

    private File getJelloWebDir() {
        if (directory != null) return directory;
        File base = Client.getInstance().file != null ? Client.getInstance().file : new File("sigma5");
        return new File(base, "jelloweb");
    }

    private File getBookmarksFile() {
        return new File(getJelloWebDir(), "bookmarks.json");
    }

    public static String normalizeUrl(String input) {
        if (input == null) {
            return "";
        }
        String trimmed = input.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("about:") || lower.startsWith("data:") || lower.startsWith("chrome:")) {
            return trimmed;
        }
        if (!trimmed.contains(" ") && (trimmed.contains(".") || lower.startsWith("localhost"))) {
            if (lower.startsWith("localhost") || lower.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+(:\\d+)?(/.*)?$")) {
                return "http://" + trimmed;
            }
            return "https://" + trimmed;
        }
        try {
            return "https://www.bing.com/search?q=" + java.net.URLEncoder.encode(trimmed, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "https://www.bing.com/search?q=" + trimmed.replace(" ", "+");
        }
    }

    /**
     * Preserves distinct subdomains (e.g. {@code mc.kurogames.com}, {@code cg.163.com}, {@code ys.mihoyo.com})
     * while stripping only a leading {@code www.} so different subdomains under the same company keep their own
     * distinct game favicons!
     */
    public static String extractFullHost(String url) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) {
                host = host.toLowerCase(Locale.ROOT);
                if (host.startsWith("www.")) {
                    host = host.substring(4);
                }
                return host;
            }
        } catch (Throwable ignored) {
        }
        String stripped = url.replaceFirst("^https?://", "");
        int slash = stripped.indexOf('/');
        if (slash > 0) {
            stripped = stripped.substring(0, slash);
        }
        int colon = stripped.indexOf(':');
        if (colon > 0) {
            stripped = stripped.substring(0, colon);
        }
        if (stripped.startsWith("www.")) {
            stripped = stripped.substring(4);
        }
        return stripped.toLowerCase(Locale.ROOT);
    }

    public static String extractHost(String url) {
        return extractFullHost(url);
    }

    private static String extractRootDomain(String host) {
        if (host == null || host.isEmpty()) {
            return "";
        }
        String[] parts = host.split("\\.");
        if (parts.length <= 2) {
            return host;
        }
        if (parts.length >= 3 && parts[parts.length - 2].length() <= 3
                && (parts[parts.length - 1].length() == 2)) {
            // e.g. co.uk, com.cn
            return parts[parts.length - 3] + "." + parts[parts.length - 2] + "." + parts[parts.length - 1];
        }
        return parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    private static String deriveDisplayName(String url) {
        String host = extractFullHost(url);
        if (host.isEmpty()) {
            return "Web";
        }
        int dot = host.indexOf('.');
        String core = dot > 0 ? host.substring(0, dot) : host;
        if (core.isEmpty()) {
            return host;
        }
        return Character.toUpperCase(core.charAt(0)) + core.substring(1);
    }

    static int computeDomainColor(String url, String title) {
        String host = extractFullHost(url);
        if (host.contains("kurogames")) {
            return 0xFF2B3344;
        }
        if (host.contains("163.com")) {
            return 0xFFE11D48;
        }
        if (host.contains("mihoyo") || host.contains("hoyoverse")) {
            return 0xFF3B82F6;
        }
        if (host.contains("bilibili")) {
            return 0xFFFB7299;
        }
        if (host.contains("youtube")) {
            return 0xFFEF4444;
        }
        if (host.contains("github")) {
            return 0xFF24292F;
        }
        if (host.contains("bing")) {
            return 0xFF0284C7;
        }
        String key = host.isEmpty() ? title : host;
        int hash = key.hashCode();
        return BADGE_PALETTE[Math.abs(hash % BADGE_PALETTE.length)];
    }

    private static String computeMonogram(String title, String url) {
        if (title != null) {
            String t = title.trim();
            if (t.length() >= 3 && (t.startsWith("云·") || t.startsWith("云-") || t.startsWith("云 "))) {
                t = t.substring(2).trim();
            }
            if (!t.isEmpty()) {
                int cp0 = t.codePointAt(0);
                if (cp0 > 0x7F) {
                    return new String(Character.toChars(cp0));
                }
                StringBuilder sb = new StringBuilder();
                sb.append(Character.toUpperCase((char) cp0));
                for (int i = 1; i < t.length(); i++) {
                    char c = t.charAt(i);
                    if (Character.isUpperCase(c) || Character.isDigit(c)) {
                        sb.append(c);
                        break;
                    }
                }
                if (sb.length() == 1 && t.length() >= 2 && Character.isLetterOrDigit(t.charAt(1))) {
                    sb.append(Character.toLowerCase(t.charAt(1)));
                }
                return sb.toString();
            }
        }
        String host = extractFullHost(url);
        if (!host.isEmpty()) {
            return host.substring(0, Math.min(2, host.length())).toUpperCase(Locale.ROOT);
        }
        return "W";
    }
}
