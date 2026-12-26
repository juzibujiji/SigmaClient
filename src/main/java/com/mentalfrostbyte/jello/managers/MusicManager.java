package com.mentalfrostbyte.jello.managers;



import com.google.gson.JsonObject;

import com.google.gson.JsonParseException;

import com.mentalfrostbyte.Client;

import com.mentalfrostbyte.jello.event.impl.game.render.EventRender2DCustom;

import com.mentalfrostbyte.jello.event.impl.game.render.EventRender2DOffset;

import com.mentalfrostbyte.jello.event.impl.game.render.EventRenderChat;

import com.mentalfrostbyte.jello.event.impl.player.EventUpdate;

import com.mentalfrostbyte.jello.managers.data.Manager;

import com.mentalfrostbyte.jello.managers.util.Thumbnails;

import com.mentalfrostbyte.jello.managers.util.notifs.Notification;

import com.mentalfrostbyte.jello.module.impl.render.jello.CustomFont;

import com.mentalfrostbyte.jello.util.client.ClientMode;

import com.mentalfrostbyte.jello.util.client.music.JavaFFT;

import com.mentalfrostbyte.jello.util.client.network.youtube.YoutubeContentType;

import com.mentalfrostbyte.jello.util.client.network.youtube.YoutubeVideoData;

import com.mentalfrostbyte.jello.util.client.render.ResourceRegistry;

import com.mentalfrostbyte.jello.util.client.music.LrcParser;
import com.mentalfrostbyte.jello.util.client.music.YrcParser;

import com.mentalfrostbyte.jello.util.client.network.netease.NeteaseApiLogin;

import com.mentalfrostbyte.jello.util.client.network.netease.NeteaseApiSearch;

import com.mentalfrostbyte.jello.util.client.network.qqmusic.QQMusicApi;
import com.mentalfrostbyte.jello.util.client.network.qqmusic.QQMusicMatcher;

import com.mentalfrostbyte.jello.util.client.render.theme.ClientColors;

import com.mentalfrostbyte.jello.util.client.render.SkijaFontRenderer;

import com.mentalfrostbyte.jello.util.game.MinecraftUtil;

import com.mentalfrostbyte.jello.util.game.render.RenderUtil;

import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import com.mentalfrostbyte.jello.util.game.render.SafeTextureUploader;

import com.mentalfrostbyte.jello.util.system.math.MathHelper;

import com.mentalfrostbyte.jello.util.system.network.ImageUtil;

import com.mentalfrostbyte.jello.util.system.sound.AudioRepeatMode;

import com.mentalfrostbyte.jello.util.system.sound.BasicAudioProcessor;

import com.mentalfrostbyte.jello.util.system.sound.MusicStream;

import net.sourceforge.jaad.aac.Decoder;

import net.sourceforge.jaad.aac.SampleBuffer;

import net.sourceforge.jaad.mp4.MP4Container;

import net.sourceforge.jaad.mp4.api.*;

import org.apache.http.HttpEntity;

import org.apache.http.client.methods.CloseableHttpResponse;

import org.apache.http.client.methods.HttpGet;

import org.apache.http.impl.client.CloseableHttpClient;

import org.apache.http.impl.client.HttpClients;

import org.newdawn.slick.opengl.Texture;

import org.newdawn.slick.TrueTypeFont;

import net.minecraft.client.Minecraft;

import net.minecraft.util.Util;

import com.mojang.blaze3d.platform.GlStateManager;

import com.mojang.blaze3d.systems.RenderSystem;

import org.lwjgl.opengl.GL11;

import team.sdhq.eventBus.annotations.EventTarget;



import javax.imageio.ImageIO;

import javax.sound.sampled.*;

import javax.sound.sampled.FloatControl.Type;

import java.awt.Color;

import java.awt.Graphics2D;

import java.awt.image.BufferedImage;

import java.io.*;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;


public class MusicManager extends Manager implements MinecraftUtil {
    public enum LyricsDisplayMode {
        OFF(false, false, false, "Off"),
        BOTTOM_LEFT(true, false, false, "Bottom"),
        BOTTOM_LEFT_TL(true, false, true, "Bottom · TL"),
        CENTER(false, true, false, "Center"),
        CENTER_TL(false, true, true, "Center · TL");

        private final boolean bottomLeft;
        private final boolean center;
        private final boolean translation;
        private final String shortLabel;

        LyricsDisplayMode(boolean bottomLeft, boolean center, boolean translation, String shortLabel) {
            this.bottomLeft = bottomLeft;
            this.center = center;
            this.translation = translation;
            this.shortLabel = shortLabel;
        }

        public boolean isBottomLeft() {
            return this.bottomLeft;
        }

        public boolean isCenter() {
            return this.center;
        }

        public boolean isTranslationEnabled() {
            return this.translation;
        }

        public String shortLabel() {
            return this.shortLabel;
        }

        public LyricsDisplayMode next() {
            return switch (this) {
                case OFF -> BOTTOM_LEFT;
                case BOTTOM_LEFT -> BOTTOM_LEFT_TL;
                case BOTTOM_LEFT_TL -> CENTER;
                case CENTER -> CENTER_TL;
                case CENTER_TL -> OFF;
            };
        }

        public static LyricsDisplayMode fromConfig(String value, Boolean legacyShowTranslation) {
            boolean tl = legacyShowTranslation == null || legacyShowTranslation;
            if (value != null) {
                String normalized = value.trim();
                for (LyricsDisplayMode mode : values()) {
                    if (mode.name().equalsIgnoreCase(normalized)) {
                        if (legacyShowTranslation != null) {
                            if (mode == BOTTOM_LEFT && tl) {
                                return BOTTOM_LEFT_TL;
                            }
                            if (mode == CENTER && tl) {
                                return CENTER_TL;
                            }
                        }
                        return mode;
                    }
                }
                if ("LOWER_CENTER".equalsIgnoreCase(normalized)) {
                    return tl ? CENTER_TL : CENTER;
                }
            }
            return tl ? BOTTOM_LEFT_TL : BOTTOM_LEFT;
        }

        public static LyricsDisplayMode fromString(String value) {
            return fromConfig(value, null);
        }
    }

    private static volatile boolean cinemaHandleResolved = false;
    private static volatile MethodHandle cinemaBarHeightHandle = null;
    private static volatile MethodHandle cinemaHideHudHandle = null;

    private static void ensureCinemaHandles() {
        if (!cinemaHandleResolved) {
            cinemaHandleResolved = true;
            try {
                Class<?> cls = Class.forName("com.mentalfrostbyte.jello.module.impl.gui.jello.CinematicShader");
                cinemaBarHeightHandle = MethodHandles.publicLookup().findStatic(
                        cls, "getActiveBarHeight", MethodType.methodType(float.class));
                try {
                    cinemaHideHudHandle = MethodHandles.publicLookup().findStatic(
                            cls, "shouldHideVanillaHud", MethodType.methodType(boolean.class));
                } catch (Throwable ignored) {
                    cinemaHideHudHandle = null;
                }
            } catch (Throwable ignored) {
                cinemaBarHeightHandle = null;
                cinemaHideHudHandle = null;
            }
        }
    }

    private static float queryCinemaBarHeight() {
        ensureCinemaHandles();
        MethodHandle mh = cinemaBarHeightHandle;
        if (mh != null) {
            try {
                float h = (float) mh.invokeExact();
                return Float.isFinite(h) && h > 0.0F ? h : 0.0F;
            } catch (Throwable ignored) {
                return 0.0F;
            }
        }
        return 0.0F;
    }

    private static boolean queryCinemaHideVanillaHud() {
        ensureCinemaHandles();
        MethodHandle mh = cinemaHideHudHandle;
        if (mh != null) {
            try {
                return (boolean) mh.invokeExact();
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }
    // Use a neutral pink fallback instead of green when artwork color extraction fails.
    private static final int DEFAULT_COVER_ACCENT_COLOR = 0xFFFF85C2;
    private static final int COVER_CONNECT_TIMEOUT_MS = 3000;
    private static final int COVER_READ_TIMEOUT_MS = 5000;
    private static final int COVER_PROCESS_SIZE = 256;
    private static final int COVER_NOTIFICATION_SIZE = 114;
    private static final int PROCESSED_COVER_CACHE_MAX = 24;

    private static final LinkedHashMap<String, ProcessedCoverImages> PROCESSED_COVER_CACHE =
            new LinkedHashMap<String, ProcessedCoverImages>(32, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ProcessedCoverImages> eldest) {
                    return size() > PROCESSED_COVER_CACHE_MAX;
                }
            };

    private static final class ProcessedCoverImages {
        final BufferedImage backgroundStrip;
        final BufferedImage notificationCover;
        final int accentColor;

        private ProcessedCoverImages(BufferedImage backgroundStrip,
                                     BufferedImage notificationCover,
                                     int accentColor) {
            this.backgroundStrip = backgroundStrip;
            this.notificationCover = notificationCover;
            this.accentColor = accentColor;
        }
    }

    private static final class ProcessedCoverResult {
        final String title;
        final String coverKey;
        final int generation;
        final ProcessedCoverImages images;

        private ProcessedCoverResult(String title, String coverKey, int generation,
                                     ProcessedCoverImages images) {
            this.title = title;
            this.coverKey = coverKey;
            this.generation = generation;
            this.images = images;
        }
    }

    private static final class PendingCoverUpload {
        final ProcessedCoverResult result;
        Texture songThumbnail;
        Texture notificationImage;
        int step;

        private PendingCoverUpload(ProcessedCoverResult result) {
            this.result = result;
        }
    }

    public BufferedImage scaledThumbnail;
    public String songTitle = "";
    public List<double[]> visualizerData = new ArrayList<double[]>();

    public ArrayList<Double> amplitudes = new ArrayList<Double>();

    public SourceDataLine sourceDataLine;

    private boolean playing = false;

    private Thumbnails videoManager;

    private int volume = 50;

    private long duration = -1L;

    private Texture notificationImage;

    private BufferedImage thumbnailImage;

    private Texture songThumbnail;

    private volatile boolean processing = false;

    private transient volatile Thread audioThread = null;

    // 播放线程"代际"计数：每次 initializeAudioPlayback 递增，
    // 旧线程发现自己的代际号过期时立即退出，避免多个播放线程并发抢音频线导致卡死。
    private transient volatile int playbackGeneration = 0;

    private int currentVideoIndex2;

    private long totalDuration = 0L;

    private int currentVideoIndex;

    private volatile YoutubeVideoData currentVideo;

    private boolean spectrum = true;

    private LyricsDisplayMode lyricsDisplayMode = LyricsDisplayMode.BOTTOM_LEFT_TL;

    private AudioRepeatMode repeat = AudioRepeatMode.REPEAT;

    private boolean finished = false;

    private double field32168;

    private boolean field32169 = false;

    private double field32170 = 0.0;

    private volatile List<LrcParser.LyricLine> currentLyrics = new ArrayList<>();

    // YRC 逐词歌词数据（非空时优先使用逐词高亮，为空时回退到 LRC 行级高亮）
    private volatile List<YrcParser.YrcLine> currentYrcLyrics = null;

    // QQ QRC 异步获取的"代际"号：每次切歌递增，异步结果回来时比对，
    // 号过期则丢弃，避免上一首歌的 QRC 贴到当前歌上。
    private final AtomicInteger lyricsGeneration = new AtomicInteger();

    private volatile long currentPositionMs = 0;

    private volatile long lastPlayingTimestampMs = 0L;

    // Center context scrolling lyrics animation state
    private List<LrcParser.LyricLine> scrollTrackLinesRef = null;
    private int scrollTargetIndex = -1;
    private float scrollAnimFromIndex = 0.0F;
    private float scrollCurrentIndex = 0.0F;
    private long scrollAnimStartMs = 0L;

    // 歌词高亮插值动画状态
    private float smoothedLyricProgress = 0.0f;
    private String lastLyricText = "";
    private long lastProgressUpdateTime = 0L;

    // 逐词（YRC/QRC）高亮插值动画状态
    private float smoothedYrcChars = 0.0f;
    private String lastYrcLineText = "";
    private long lastYrcUpdateTime = 0L;

    // --- 频谱歌词渲染缓存：避免每帧重复查模块表 / 重复 Skija 文本测量 ---
    // A. custom font 查找节流缓存（每秒最多查一次模块表）
    private CustomFont cachedSpectrumFont = null;
    private long lastSpectrumFontLookupMs = 0L;
    private boolean spectrumFontLookupInit = false;
    // B. 频谱文本布局缓存：输入(屏幕尺寸/歌名/歌手/歌词/字体/缩放)不变时复用整套布局
    private SpectrumTextLayout cachedSpectrumLayout = null;
    private String cachedSpectrumLayoutKey = null;
    // C. 逐词前缀宽度缓存：逐词行/字号/字体不变时复用累计宽度数组，避免每帧拼串+测量
    private String cachedYrcPrefixKey = null;
    private float[] cachedYrcPrefixWidths = null;
    private final float[][] cachedCenterPrefixMatrix = new float[2][];
    private final String[] cachedCenterPrefixKeys = new String[2];
    private int cachedCenterPrefixSlot = 0;

    private volatile long mp3SeekTargetSec = -1;

    // Suppresses the Now Playing toast caused by restarting the same track for a seek.
    private volatile String seekNotificationSuppressionKey = null;



    // --- Texture cache to avoid re-creating every tick & prevent native crash ---

    /** The song title for which the cached textures were created */

    private String cachedTextureSongTitle = null;
    private String cachedTextureCoverKey = null;

    /** Pending CPU-side cover result from worker thread, uploaded on render thread. */
    private volatile ProcessedCoverResult pendingProcessedCover = null;
    private volatile String requestedCoverKey = null;
    private volatile int requestedCoverGeneration = 0;
    private volatile int coverAccentColor = DEFAULT_COVER_ACCENT_COLOR;
    private final AtomicInteger coverGeneration = new AtomicInteger();
    private PendingCoverUpload activeCoverUpload = null;


    @Override

    public void init() {

        super.init();



        try {

            this.loadSettings();

        } catch (JsonParseException e) {

            Client.logger.error(e);

        }



        this.finished = false;



        // 尝试恢复网易云登录状态

        NeteaseApiLogin.loadPersistentCookie();

    }



    public void saveMusicSettings() {

        JsonObject jsonObject = new JsonObject();

        jsonObject.addProperty("volume", this.volume);

        jsonObject.addProperty("spectrum", this.spectrum);

        jsonObject.addProperty("repeat", this.repeat.type);

        jsonObject.addProperty("lyricsDisplayMode", this.lyricsDisplayMode.name());

        Client.getInstance().config.add("music", jsonObject);

    }



    private void loadSettings() throws JsonParseException {

        if (Client.getInstance().config.has("music")) {

            JsonObject jsonObject = Client.getInstance().config.getAsJsonObject("music");

            if (jsonObject != null) {

                if (jsonObject.has("volume")) {

                    this.volume = Math.max(0, Math.min(100, jsonObject.get("volume").getAsInt()));

                }



                if (jsonObject.has("spectrum")) {

                    this.spectrum = jsonObject.get("spectrum").getAsBoolean();

                }



                if (jsonObject.has("repeat")) {

                    this.repeat = AudioRepeatMode.parseRepeat(jsonObject.get("repeat").getAsInt());

                }

                String rawMode = (jsonObject.has("lyricsDisplayMode") && !jsonObject.get("lyricsDisplayMode").isJsonNull())
                        ? jsonObject.get("lyricsDisplayMode").getAsString()
                        : null;
                Boolean legacyTl = (jsonObject.has("showLyricsTranslation") && !jsonObject.get("showLyricsTranslation").isJsonNull())
                        ? jsonObject.get("showLyricsTranslation").getAsBoolean()
                        : null;
                if (rawMode != null || legacyTl != null) {
                    this.lyricsDisplayMode = LyricsDisplayMode.fromConfig(rawMode, legacyTl);
                }

            }

        }

    }

    public LyricsDisplayMode getLyricsDisplayMode() {
        return this.lyricsDisplayMode;
    }

    public void setLyricsDisplayMode(LyricsDisplayMode mode) {
        this.lyricsDisplayMode = mode != null ? mode : LyricsDisplayMode.BOTTOM_LEFT_TL;
        this.saveMusicSettings();
    }

    public LyricsDisplayMode cycleLyricsDisplayMode() {
        this.lyricsDisplayMode = this.lyricsDisplayMode.next();
        this.saveMusicSettings();
        return this.lyricsDisplayMode;
    }

    public boolean isShowLyricsTranslation() {
        return this.lyricsDisplayMode.isTranslationEnabled();
    }

    /** Returns true if the currently loaded song has at least one translated lyric line. */
    public boolean hasLoadedLyricsTranslations() {
        List<LrcParser.LyricLine> lines = this.currentLyrics;
        if (lines == null || lines.isEmpty()) {
            return false;
        }
        for (int i = 0; i < lines.size(); i++) {
            LrcParser.LyricLine line = lines.get(i);
            if (line != null && line.hasTranslation()) {
                return true;
            }
        }
        return false;
    }



    @EventTarget

    public void onRender2D(EventRender2DOffset event) {

        if (Client.getInstance().clientMode == ClientMode.JELLO) {

            if (this.playing && !this.visualizerData.isEmpty()) {

                double[] var4 = this.visualizerData.get(0);

                if (this.amplitudes.isEmpty()) {

                    for (double v : var4) {

                        if (this.amplitudes.size() < 1024) {

                            this.amplitudes.add(v);

                        }

                    }

                }



                float fps = 60.0F / (float) Minecraft.getFps();



                for (int i = 0; i < var4.length; i++) {

                    double var7 = this.amplitudes.get(i) - var4[i];

                    boolean var9 = !(this.amplitudes.get(i) < Double.MAX_VALUE);

                    this.amplitudes.set(i, Math.min(2.256E7,

                            Math.max(0.0, this.amplitudes.get(i) - var7 * (double) Math.min(0.335F * fps, 1.0F))));

                    if (var9) {

                        this.amplitudes.set(i, 0.0);

                    }

                }

            }

            if (this.playing) {
                this.lastPlayingTimestampMs = System.currentTimeMillis();
            }

            if (!mc.gameSettings.hideGUI
                    && this.lyricsDisplayMode.isCenter()
                    && this.getLowerCenterPlaybackAlpha() > 0.01F) {
                float cinemaBarH = queryCinemaBarHeight();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.alphaFunc(519, 0.0F);
                try {
                    this.renderLowerCenterSubtitles(cinemaBarH);
                } finally {
                    RenderSystem.alphaFunc(518, 0.1F);
                    RenderSystem.defaultBlendFunc();
                    GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
                    RenderSystem.color4f(1.0f, 1.0f, 1.0f, 1.0f);
                    RenderSystem.clearCurrentColor();
                }
            }

        }

    }



    @EventTarget

    public void onRenderChat(EventRenderChat eventRenderChat) {

        if (isPlayingSong())

            eventRenderChat.addOffset(-45);

    }



    @EventTarget

    public void onRender2D(EventRender2DCustom event) {
        if (this.playing) {
            this.lastPlayingTimestampMs = System.currentTimeMillis();
        }

        boolean shouldRenderSpectrum = this.playing && !this.visualizerData.isEmpty() && this.spectrum;
        if (shouldRenderSpectrum) {
            float cinemaBarH = queryCinemaBarHeight();
            try {
                this.renderSpectrum(cinemaBarH);
            } finally {
                // Leave a known-good, shadow-consistent state for the rest of the GUI,
                // mirroring IngameGui.renderIngameGui's own post-event reset.
                RenderSystem.defaultBlendFunc();
                GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
                RenderSystem.color4f(1.0f, 1.0f, 1.0f, 1.0f);
                RenderSystem.clearCurrentColor();
            }
        }
    }



    private void renderSpectrum(float cinemaBarH) {
        if (!this.visualizerData.isEmpty()) {
            // Guard: only render artwork-driven HUD effects when both textures are fully ready.
            if (this.hasReadySongArtwork()) {
                if (!this.amplitudes.isEmpty()) {
                    float barShift = cinemaBarH > 0.5F ? cinemaBarH : 0.0F;
                    float winW = (float) mc.getMainWindow().getWidth();
                    float winH = (float) mc.getMainWindow().getHeight();
                    float baseBottomY = winH - barShift;

                    float maxWidth = 114.0F;
                    float width = (float) Math.ceil(winW / maxWidth);

                    for (int i = 0; (float) i < maxWidth; i++) {
                        float alphaValue = 1.0F - (float) (i + 1) / maxWidth;
                        float heightRatio = winH / 1080.0F;
                        float height = ((float) (Math.sqrt(this.amplitudes.get(i)) / 12.0) - 5.0F) * heightRatio;
                        if (height > 0.0F) {
                            RenderUtil.drawRoundedRect2(
                                    (float) i * width,
                                    baseBottomY - height,
                                    width,
                                    height,
                                    RenderUtil2.applyAlpha(ClientColors.MID_GREY.getColor(), 0.2F * alphaValue)
                            );
                        }
                    }

                    RenderUtil.initStencilBuffer();

                    for (int i = 0; (float) i < maxWidth; i++) {
                        float heightRatio = winH / 1080.0F;
                        float height = ((float) (Math.sqrt(this.amplitudes.get(i)) / 12.0) - 5.0F) * heightRatio;
                        if (height > 0.0F) {
                            RenderUtil.drawRoundedRect2(
                                    (float) i * width,
                                    baseBottomY - height,
                                    width,
                                    height,
                                    ClientColors.LIGHT_GREYISH_BLUE.getColor());
                        }
                    }

                    RenderUtil.configureStencilTest();
                    if (this.hasReadySongArtwork()) {
                        RenderUtil.drawImage(0.0F, -barShift, winW, winH, this.songThumbnail, 0.4F);
                        GL11.glDisable(GL11.GL_TEXTURE_2D);
                        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
                        GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
                        RenderSystem.color4f(1.0f, 1.0f, 1.0f, 1.0f);
                    }

                    RenderUtil.restorePreviousStencilBuffer();
                    double var9 = 0.0;
                    float var16 = 4750;

                    for (int i = 0; i < 3; i++) {
                        var9 = Math.max(var9, Math.sqrt(this.amplitudes.get(i)) - 1000.0);
                    }

                    float scale = 1.0F + (float) Math.round((float) (var9 / (double) (var16 - 1000)) * 0.14F * 75.0F) / 75.0F;
                    float coverTopY = baseBottomY - 110.0F;
                    float coverCenterY = baseBottomY - 55.0F;
                    GL11.glPushMatrix();
                    GL11.glTranslated(60.0, coverCenterY, 0.0);
                    GL11.glScalef(scale, scale, 0.0F);
                    GL11.glTranslated(-60.0, -coverCenterY, 0.0);
                    RenderUtil.drawImage(10.0F, coverTopY, 100.0F, 100.0F, this.notificationImage);
                    RenderUtil.drawRoundedRect(10.0F, coverTopY, 100.0F, 100.0F, 14.0F, 0.3F);
                    GL11.glPopMatrix();

                    GL11.glDisable(GL11.GL_TEXTURE_2D);
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
                    GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
                    RenderSystem.color4f(1.0f, 1.0f, 1.0f, 1.0f);

                    int screenWidth = mc.getMainWindow().getWidth();
                    int screenHeight = mc.getMainWindow().getHeight();

                    TrackTitleParts titleParts = parseTrackTitle(this.songTitle);
                    boolean showBottomLeftLyrics = this.lyricsDisplayMode.isBottomLeft();
                    boolean showTl = this.lyricsDisplayMode.isTranslationEnabled();
                    LrcParser.LyricLine activeLine = showBottomLeftLyrics ? this.getCurrentLyricLine() : null;
                    String lyric = (activeLine != null && activeLine.content != null) ? activeLine.content : "";
                    String secondLyric = "";
                    boolean secondIsTranslation = false;
                    if (showBottomLeftLyrics && !lyric.isEmpty()) {
                        if (showTl && activeLine != null && activeLine.hasTranslation()) {
                            secondLyric = activeLine.getTranslationText().trim();
                            secondIsTranslation = true;
                        } else {
                            LrcParser.LyricLine nextLine = this.getNextLyricLine();
                            if (nextLine != null && nextLine.content != null && !nextLine.content.isEmpty()) {
                                secondLyric = nextLine.content;
                            }
                        }
                    }

                    CustomFont customFont = this.getSpectrumCustomFont();
                    boolean customSpectrumFont = customFont != null && customFont.ensureSpectrumTypeface();
                    int customSpectrumColor = customSpectrumFont
                            ? customFont.getSpectrumTextColor()
                            : ClientColors.LIGHT_GREYISH_BLUE.getColor();
                    SpectrumTextLayout spectrumLayout = this.buildSpectrumTextLayout(
                            screenWidth, screenHeight, barShift, titleParts, lyric, secondLyric, customSpectrumFont, customFont);

                    if (titleParts.artist.isEmpty()) {
                        drawSpectrumText(
                                screenWidth, screenHeight,
                                titleParts.title,
                                130.0F,
                                spectrumLayout.titleY,
                                spectrumLayout.titleSize,
                                customSpectrumFont
                                        ? RenderUtil2.applyAlpha(customSpectrumColor, 0.35F)
                                        : RenderUtil2.applyAlpha(ClientColors.DEEP_TEAL.getColor(), 0.5F),
                                customSpectrumFont
                                        ? RenderUtil2.applyAlpha(customSpectrumColor, 0.82F)
                                        : RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), 0.7F),
                                ResourceRegistry.JelloLightFont18_1,
                                ResourceRegistry.JelloLightFont18,
                                customSpectrumFont);
                    } else {
                        drawSpectrumText(
                                screenWidth, screenHeight,
                                titleParts.artist,
                                130.0F,
                                spectrumLayout.artistY,
                                spectrumLayout.artistSize,
                                customSpectrumFont
                                        ? RenderUtil2.applyAlpha(customSpectrumColor, 0.3F)
                                        : RenderUtil2.applyAlpha(ClientColors.DEEP_TEAL.getColor(), 0.4F),
                                customSpectrumFont
                                        ? RenderUtil2.applyAlpha(customSpectrumColor, 0.72F)
                                        : RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), 0.6F),
                                ResourceRegistry.JelloMediumFont20_1,
                                ResourceRegistry.JelloMediumFont20,
                                customSpectrumFont);

                        drawSpectrumText(
                                screenWidth, screenHeight,
                                titleParts.title,
                                130.0F,
                                spectrumLayout.titleY,
                                spectrumLayout.titleSize,
                                customSpectrumFont
                                        ? RenderUtil2.applyAlpha(customSpectrumColor, 0.35F)
                                        : RenderUtil2.applyAlpha(ClientColors.DEEP_TEAL.getColor(), 0.5F),
                                customSpectrumFont
                                        ? RenderUtil2.applyAlpha(customSpectrumColor, 0.86F)
                                        : RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), 0.7F),
                                ResourceRegistry.JelloLightFont18_1,
                                ResourceRegistry.JelloLightFont18,
                                customSpectrumFont);
                    }

                    // Bottom-Left Lyrics: original crisp Jello spectrum font renderer (drawSpectrumPlainText)
                    if (!lyric.isEmpty()) {
                        float fontSize = spectrumLayout.lyricSize;
                        float lyricY = spectrumLayout.lyricY;
                        float lyricX = 130.0F;

                        float lyricWidth = this.measureSpectrumText(
                                screenWidth, screenHeight, lyric, fontSize, customSpectrumFont, ResourceRegistry.JelloLightFont18);
                        float progressWidth = this.computeLyricHighlightWidth(
                                screenWidth, screenHeight, lyric, fontSize, lyricWidth,
                                customSpectrumFont, ResourceRegistry.JelloLightFont18);

                        int dimColor = RenderUtil2.applyAlpha(customSpectrumColor, 0.35F);
                        this.drawSpectrumPlainText(
                                screenWidth, screenHeight, lyric, lyricX, lyricY, fontSize, dimColor,
                                ResourceRegistry.JelloLightFont18, customSpectrumFont);

                        RenderUtil.startScissor((int) lyricX, (int) (lyricY - 3.0F),
                                (int) Math.ceil(lyricX + progressWidth),
                                (int) Math.ceil(lyricY + fontSize + 6.0F), true);
                        try {
                            int brightColor = RenderUtil2.applyAlpha(customSpectrumColor, 0.95F);
                            this.drawSpectrumPlainText(
                                    screenWidth, screenHeight, lyric, lyricX, lyricY, fontSize, brightColor,
                                    ResourceRegistry.JelloLightFont18, customSpectrumFont);
                        } finally {
                            RenderUtil.restoreScissor();
                        }

                        if (!secondLyric.isEmpty()) {
                            float secondAlpha = secondIsTranslation ? 0.78F : 0.44F;
                            int secondColor = RenderUtil2.applyAlpha(customSpectrumColor, secondAlpha);
                            this.drawSpectrumPlainText(
                                    screenWidth, screenHeight, secondLyric, lyricX, spectrumLayout.secondLyricY,
                                    spectrumLayout.secondLyricSize, secondColor,
                                    ResourceRegistry.JelloLightFont14, customSpectrumFont);
                        }
                    }

                    GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
                    RenderSystem.color4f(1.0f, 1.0f, 1.0f, 1.0f);
                }
            }
        }
    }

    private float getLowerCenterPlaybackAlpha() {
        if (this.playing) {
            return 1.0F;
        }
        if (this.lastPlayingTimestampMs <= 0L) {
            return 0.0F;
        }
        long elapsed = System.currentTimeMillis() - this.lastPlayingTimestampMs;
        if (elapsed >= 1500L) {
            return 0.0F;
        }
        if (elapsed <= 300L) {
            return 1.0F;
        }
        return Math.max(0.0F, Math.min(1.0F, 1.0F - (float) (elapsed - 300L) / 1200.0F));
    }

    private float computeBottomLeftHarmonyHighlightWidth(String lyric, float fontSize, float lyricWidth) {
        YrcParser.YrcLine line = this.getCurrentYrcLine();
        float highlightChars = this.getYrcHighlightChars();
        if (line != null && line.words != null && !line.words.isEmpty()
                && highlightChars >= 0.0F
                && lyric != null && lyric.equals(line.content)) {
            return this.computeHarmonyWordSweepWidth(
                    line, highlightChars, fontSize, SkijaFontRenderer.FontWeight.REGULAR, lyricWidth);
        }
        return lyricWidth * this.getLyricProgress() + 2.0F;
    }

    private int findActiveLyricIndex(List<LrcParser.LyricLine> lines, long currentMs) {
        if (lines == null || lines.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < lines.size(); i++) {
            LrcParser.LyricLine line = lines.get(i);
            if (line != null && line.timestamp > currentMs) {
                return i - 1;
            }
        }
        return lines.size() - 1;
    }

    /**
     * Cubic-bezier(0.22, 0.61, 0.36, 1.0) solver matching the HTML reference's
     * {@code transition: transform .46s cubic-bezier(.22,.61,.36,1)}.
     */
    private static float cubicBezier022_061_036_1(float x) {
        if (x <= 0.0F) {
            return 0.0F;
        }
        if (x >= 1.0F) {
            return 1.0F;
        }
        // Newton-Raphson solve for parameter t given x(t) with P1=(0.22, 0.61), P2=(0.36, 1.0)
        float t = x;
        for (int iter = 0; iter < 5; iter++) {
            float inv = 1.0F - t;
            float bx = 3.0F * inv * inv * t * 0.22F + 3.0F * inv * t * t * 0.36F + t * t * t;
            float dx = 3.0F * inv * inv * 0.22F + 6.0F * inv * t * (0.36F - 0.22F) + 3.0F * t * t * (1.0F - 0.36F);
            if (Math.abs(dx) < 1.0E-5F) {
                break;
            }
            t -= (bx - x) / dx;
            t = Math.max(0.0F, Math.min(1.0F, t));
        }
        float inv = 1.0F - t;
        return 3.0F * inv * inv * t * 0.61F + 3.0F * inv * t * t * 1.0F + t * t * t;
    }

    /**
     * Evaluates smooth top/bottom edge fade for the compact 3-line lower-center lyrics viewport
     * so the previous, active, and next lines remain crisp and legible while outer entering/exiting
     * lines fade cleanly without hard clipping.
     */
    private static float evaluateHtmlViewportMask(float normY) {
        if (normY <= 0.0F || normY >= 1.0F) {
            return 0.0F;
        }
        if (normY < 0.14F) {
            return normY / 0.14F;
        }
        if (normY <= 0.86F) {
            return 1.0F;
        }
        return (1.0F - normY) / 0.14F;
    }

    /**
     * Matches an active LRC line to its corresponding YRC/QRC word-timed line, tolerating leading/trailing
     * whitespace differences or minor punctuation normalization by checking both trimmed content equality
     * and timestamp proximity.
     */
    private YrcParser.YrcLine matchYrcLineForActiveLrc(LrcParser.LyricLine lrcLine, String trimmedLrcText) {
        List<YrcParser.YrcLine> yrcLines = this.currentYrcLyrics;
        if (yrcLines == null || yrcLines.isEmpty() || lrcLine == null) {
            return null;
        }
        YrcParser.YrcLine currentYrc = this.getCurrentYrcLine();
        if (currentYrc != null && currentYrc.words != null && !currentYrc.words.isEmpty()) {
            String yrcTrimmed = currentYrc.content != null ? currentYrc.content.trim() : "";
            if (trimmedLrcText.equals(yrcTrimmed) || Math.abs(currentYrc.startTime - lrcLine.timestamp) <= 650L) {
                return currentYrc;
            }
        }
        YrcParser.YrcLine best = null;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0; i < yrcLines.size(); i++) {
            YrcParser.YrcLine candidate = yrcLines.get(i);
            if (candidate == null || candidate.words == null || candidate.words.isEmpty()) {
                continue;
            }
            long diff = Math.abs(candidate.startTime - lrcLine.timestamp);
            if (diff <= 650L && diff < bestDiff) {
                bestDiff = diff;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * Draws a crisp 1:1 physical-pixel-aligned lyric string using the exact same HarmonyOS Sans SC
     * {@link SkijaFontRenderer#drawHarmonyText} pipeline as JelloWeb's Add Bookmark modal
     * ({@code Name}, {@code URL}, {@code Site name (e.g. 云·鸣潮)}), falling back to the user's CustomFont
     * only when explicitly enabled.
     */
    private void drawCrispCenterLyricText(int screenW, int screenH, String text, float x, float y,
                                          float fontSize, int color, SkijaFontRenderer.FontWeight weight,
                                          boolean useCustomTypeface, TrueTypeFont fallback) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (useCustomTypeface && SkijaFontRenderer.hasCustomTypeface()) {
            this.drawSpectrumPlainText(screenW, screenH, text, x, y, fontSize, color, fallback, true);
            return;
        }
        SkijaFontRenderer.drawHarmonyText(text, x, y, fontSize, color, weight, 1.0F);
    }

    private float measureCrispCenterLyricWidth(int screenW, int screenH, String text, float fontSize,
                                               SkijaFontRenderer.FontWeight weight,
                                               boolean useCustomTypeface, TrueTypeFont fallback) {
        if (text == null || text.isEmpty()) {
            return 0.0F;
        }
        if (useCustomTypeface && SkijaFontRenderer.hasCustomTypeface()) {
            return this.measureSpectrumText(screenW, screenH, text, fontSize, true, fallback);
        }
        return SkijaFontRenderer.getHarmonyTextWidth(text, fontSize, weight);
    }

    /**
     * Compact, lower-anchored multi-line scrolling lyrics renderer:
     * <ul>
     *   <li>Uses {@link SkijaFontRenderer#drawHarmonyText} ({@code MEDIUM} for active line, {@code REGULAR} for
     *       translations and context lines) — identical to JelloWeb's Add Bookmark inputs for razor-sharp, solid strokes.</li>
     *   <li>Adaptive tight row spacing ({@code ~23px} single-line, {@code ~37px} bilingual only on lines that actually
     *       have a translation) and a compact 3-line viewport seated right above the hotbar / status bars.</li>
     *   <li>High-contrast word-by-word (YRC/QRC) karaoke highlight: muted translucent slate-grey unsung base
     *       ({@code 0xFFC5CEDA @ 38%}) with crisp dark outline shadow vs. 100% pure bright white ({@code 0xFFFFFFFF})
     *       sung word sweep so every single word progression stands out unmistakably.</li>
     * </ul>
     */
    private void renderLowerCenterSubtitles(float cinemaBarH) {
        List<LrcParser.LyricLine> lines = this.currentLyrics;
        if (lines == null || lines.isEmpty()) {
            return;
        }

        float playbackAlpha = this.getLowerCenterPlaybackAlpha();
        if (playbackAlpha <= 0.01F) {
            return;
        }

        int screenW = mc.getMainWindow().getWidth();
        int screenH = mc.getMainWindow().getHeight();
        if (screenW <= 0 || screenH <= 0 || !SkijaFontRenderer.ensureInitialized(screenW, screenH)) {
            return;
        }

        int size = lines.size();
        long currentMs = this.currentPositionMs;
        int activeIdx = this.findActiveLyricIndex(lines, currentMs);
        if (activeIdx < 0) {
            LrcParser.LyricLine first = lines.get(0);
            if (first == null || first.timestamp - currentMs > 4500L) {
                return;
            }
            activeIdx = 0;
        }

        long now = System.currentTimeMillis();
        if (this.scrollTrackLinesRef != lines) {
            this.scrollTrackLinesRef = lines;
            this.scrollTargetIndex = activeIdx;
            this.scrollAnimFromIndex = (float) activeIdx;
            this.scrollCurrentIndex = (float) activeIdx;
            this.scrollAnimStartMs = now;
        } else if (activeIdx != this.scrollTargetIndex) {
            if (Math.abs(activeIdx - this.scrollCurrentIndex) > 4.0F) {
                this.scrollAnimFromIndex = (float) activeIdx;
                this.scrollCurrentIndex = (float) activeIdx;
            } else {
                this.scrollAnimFromIndex = this.scrollCurrentIndex;
            }
            this.scrollTargetIndex = activeIdx;
            this.scrollAnimStartMs = now;
        }

        float scrollT = Math.min(1.0F, Math.max(0.0F, (float) (now - this.scrollAnimStartMs) / 380.0F));
        float scrollEase = cubicBezier022_061_036_1(scrollT);
        this.scrollCurrentIndex = this.scrollAnimFromIndex
                + ((float) this.scrollTargetIndex - this.scrollAnimFromIndex) * scrollEase;

        boolean showTlMode = this.lyricsDisplayMode.isTranslationEnabled() && this.hasLoadedLyricsTranslations();
        float maxLineWidth = Math.min(920.0F, Math.max(220.0F, (float) screenW * 0.70F));

        // Tight, adaptive row heights so lines sit close together without huge vertical gaps
        final float singleRowStep = 23.0F;
        final float bilingualRowStep = 37.0F;

        // Reserve only the actual vanilla HUD height (49 GUI units in Survival with health/armor bars,
        // 25 GUI units in Creative/Spectator, 12px when HUD is hidden) so lyrics sit low near the bottom!
        float guiScale = (float) Math.max(1.0D, mc.getMainWindow().getGuiScaleFactor());
        float jelloScale = Math.max(0.5F, GuiManager.scaleFactor);
        boolean hideHud = queryCinemaHideVanillaHud();
        boolean drawsSurvivalBars = mc.player != null && mc.playerController != null && mc.playerController.shouldDrawHUD();
        float vanillaHudGuiUnits = drawsSurvivalBars ? 50.0F : (mc.world != null ? 26.0F : 16.0F);
        float hudReservedPx = (vanillaHudGuiUnits * guiScale) / jelloScale;
        float bottomSafeY = (float) screenH - (hideHud ? Math.max(12.0F, cinemaBarH + 6.0F) : (hudReservedPx + cinemaBarH + 4.0F));

        // Compact 3-line viewport anchored right on top of bottomSafeY (never floating up near the crosshair!)
        float avgStep = showTlMode ? bilingualRowStep : singleRowStep;
        float viewportH = avgStep * 3.15F;
        float trackCenterY = bottomSafeY - viewportH * 0.48F;
        float viewportTop = trackCenterY - viewportH * 0.5F;

        CustomFont customFont = this.getSpectrumCustomFont();
        boolean useCustomTypeface = customFont != null && customFont.ensureSpectrumTypeface();

        int centerSlot = Math.max(0, Math.min(size - 1, Math.round(this.scrollCurrentIndex)));
        int visibleRadius = 3;
        int minIdx = Math.max(0, centerSlot - visibleRadius);
        int maxIdx = Math.min(size - 1, centerSlot + visibleRadius);

        // Compute adaptive cumulative Y offsets around scrollCurrentIndex so rows without translations never leave empty gaps
        int baseFloor = Math.max(0, Math.min(size - 1, (int) Math.floor(this.scrollCurrentIndex)));
        float baseFrac = this.scrollCurrentIndex - (float) baseFloor;

        float[] relOffset = new float[maxIdx - minIdx + 1];
        int anchorLocal = Math.max(0, Math.min(relOffset.length - 1, baseFloor - minIdx));
        relOffset[anchorLocal] = 0.0F;
        for (int idx = baseFloor + 1; idx <= maxIdx; idx++) {
            LrcParser.LyricLine prevL = lines.get(idx - 1);
            LrcParser.LyricLine curL = lines.get(idx);
            boolean prevTl = showTlMode && prevL != null && prevL.hasTranslation() && !prevL.getTranslationText().trim().isEmpty();
            boolean curTl = showTlMode && curL != null && curL.hasTranslation() && !curL.getTranslationText().trim().isEmpty();
            float step = ((prevTl ? bilingualRowStep : singleRowStep) + (curTl ? bilingualRowStep : singleRowStep)) * 0.5F;
            relOffset[idx - minIdx] = relOffset[idx - 1 - minIdx] + step;
        }
        for (int idx = baseFloor - 1; idx >= minIdx; idx--) {
            LrcParser.LyricLine nextL = lines.get(idx + 1);
            LrcParser.LyricLine curL = lines.get(idx);
            boolean nextTl = showTlMode && nextL != null && nextL.hasTranslation() && !nextL.getTranslationText().trim().isEmpty();
            boolean curTl = showTlMode && curL != null && curL.hasTranslation() && !curL.getTranslationText().trim().isEmpty();
            float step = ((nextTl ? bilingualRowStep : singleRowStep) + (curTl ? bilingualRowStep : singleRowStep)) * 0.5F;
            relOffset[idx - minIdx] = relOffset[idx + 1 - minIdx] - step;
        }
        float interpShift = 0.0F;
        if (baseFrac > 0.0001F && baseFloor + 1 <= maxIdx) {
            interpShift = relOffset[baseFloor + 1 - minIdx] * baseFrac;
        }

        RenderUtil.startScissor(
                (int) Math.floor(((float) screenW - maxLineWidth - 28.0F) * 0.5F),
                (int) Math.floor(viewportTop),
                (int) Math.ceil(((float) screenW + maxLineWidth + 28.0F) * 0.5F),
                (int) Math.ceil(viewportTop + viewportH),
                true);
        try {
            for (int i = minIdx; i <= maxIdx; i++) {
                LrcParser.LyricLine line = lines.get(i);
                if (line == null || line.content == null) {
                    continue;
                }
                String text = line.content.trim();
                if (text.isEmpty()) {
                    continue;
                }

                float rowCenterY = trackCenterY + (relOffset[i - minIdx] - interpShift);
                float normY = (rowCenterY - viewportTop) / Math.max(1.0F, viewportH);
                float maskAlpha = evaluateHtmlViewportMask(normY);
                if (maskAlpha <= 0.015F) {
                    continue;
                }

                int tierDist = Math.abs(i - activeIdx);
                boolean isCurrent = (i == activeIdx);
                boolean isNear = !isCurrent && tierDist == 1;

                float tierOpacity = isCurrent ? 1.0F : (isNear ? 0.62F : 0.28F);
                float finalRowAlpha = tierOpacity * maskAlpha * playbackAlpha;
                if (finalRowAlpha <= 0.015F) {
                    continue;
                }

                SkijaFontRenderer.FontWeight primaryWeight = isCurrent
                        ? SkijaFontRenderer.FontWeight.MEDIUM
                        : SkijaFontRenderer.FontWeight.REGULAR;
                float primarySize = isCurrent ? 17.5F : (isNear ? 14.0F : 13.0F);
                TrueTypeFont primaryFallback = isCurrent
                        ? ResourceRegistry.JelloMediumFont20
                        : ResourceRegistry.JelloLightFont14;

                float primaryWidth = this.measureCrispCenterLyricWidth(
                        screenW, screenH, text, primarySize, primaryWeight, useCustomTypeface, primaryFallback);
                if (primaryWidth > maxLineWidth && primaryWidth > 1.0F) {
                    primarySize = Math.max(11.5F, Math.round((primarySize * maxLineWidth / primaryWidth) * 2.0F) * 0.5F);
                    primaryWidth = this.measureCrispCenterLyricWidth(
                            screenW, screenH, text, primarySize, primaryWeight, useCustomTypeface, primaryFallback);
                }

                boolean hasTrans = showTlMode && line.hasTranslation();
                String transText = hasTrans ? line.getTranslationText().trim() : "";
                if (transText.isEmpty()) {
                    hasTrans = false;
                }

                float transSize = isCurrent ? 13.0F : 11.5F;
                float transWidth = 0.0F;
                if (hasTrans) {
                    transWidth = this.measureCrispCenterLyricWidth(
                            screenW, screenH, transText, transSize, SkijaFontRenderer.FontWeight.REGULAR,
                            useCustomTypeface, ResourceRegistry.JelloLightFont14);
                    if (transWidth > maxLineWidth && transWidth > 1.0F) {
                        transSize = Math.max(10.5F, Math.round((transSize * maxLineWidth / transWidth) * 2.0F) * 0.5F);
                        transWidth = this.measureCrispCenterLyricWidth(
                                screenW, screenH, transText, transSize, SkijaFontRenderer.FontWeight.REGULAR,
                                useCustomTypeface, ResourceRegistry.JelloLightFont14);
                    }
                }

                float gap = hasTrans ? 2.0F : 0.0F;
                float totalH = hasTrans ? (primarySize + gap + transSize) : primarySize;
                float primaryX = ((float) screenW - primaryWidth) * 0.5F;
                float primaryY = rowCenterY - totalH * 0.5F;

                if (isCurrent) {
                    YrcParser.YrcLine matchedYrc = this.matchYrcLineForActiveLrc(line, text);
                    float highlightChars = (matchedYrc != null) ? this.getYrcHighlightCharsForLine(matchedYrc) : -1.0F;
                    float sweepWidth;
                    if (matchedYrc != null && highlightChars >= 0.0F) {
                        if (useCustomTypeface && SkijaFontRenderer.hasCustomTypeface()) {
                            sweepWidth = this.computeLyricHighlightWidth(
                                    screenW, screenH, text, primarySize, primaryWidth, true, primaryFallback);
                        } else {
                            sweepWidth = this.computeHarmonyWordSweepWidth(
                                    matchedYrc, highlightChars, primarySize, primaryWeight, primaryWidth);
                        }
                    } else {
                        sweepWidth = primaryWidth * this.getLyricProgress();
                    }

                    // Crisp dark contrast shadow behind current line so both unsung & sung words pop over bright sky/snow
                    int activeShadow = RenderUtil2.applyAlpha(0xFF070A10, Math.min(1.0F, 0.62F * maskAlpha * playbackAlpha));
                    this.drawCrispCenterLyricText(
                            screenW, screenH, text, primaryX + 0.8F, primaryY + 0.9F, primarySize,
                            activeShadow, primaryWeight, useCustomTypeface, primaryFallback);

                    // Unsung base: subdued cool slate-grey at 38% alpha (high contrast against 100% pure white sung sweep!)
                    int unsungBaseCol = RenderUtil2.applyAlpha(0xFFB8C4D4, 0.38F * maskAlpha * playbackAlpha);
                    this.drawCrispCenterLyricText(
                            screenW, screenH, text, primaryX, primaryY, primarySize,
                            unsungBaseCol, primaryWeight, useCustomTypeface, primaryFallback);

                    if (sweepWidth > 0.4F) {
                        int clipRight = (int) Math.ceil(primaryX + Math.min(primaryWidth + 4.0F, sweepWidth));
                        RenderUtil.startScissor(
                                (int) Math.floor(primaryX - 2.0F),
                                (int) Math.floor(primaryY - 4.0F),
                                clipRight,
                                (int) Math.ceil(primaryY + primarySize + 8.0F),
                                true);
                        try {
                            // Sung word-by-word fill: 100% crisp pure white!
                            int sungFillCol = RenderUtil2.applyAlpha(0xFFFFFFFF, Math.min(1.0F, maskAlpha * playbackAlpha));
                            this.drawCrispCenterLyricText(
                                    screenW, screenH, text, primaryX, primaryY, primarySize,
                                    sungFillCol, primaryWeight, useCustomTypeface, primaryFallback);
                        } finally {
                            RenderUtil.restoreScissor();
                        }
                    }
                } else {
                    int ctxShadow = RenderUtil2.applyAlpha(0xFF070A10, 0.46F * finalRowAlpha);
                    this.drawCrispCenterLyricText(
                            screenW, screenH, text, primaryX + 0.75F, primaryY + 0.85F, primarySize,
                            ctxShadow, primaryWeight, useCustomTypeface, primaryFallback);

                    int contextRgb = isNear ? 0xFFE6ECF5 : 0xFFD0D8E5;
                    this.drawCrispCenterLyricText(
                            screenW, screenH, text, primaryX, primaryY, primarySize,
                            RenderUtil2.applyAlpha(contextRgb, Math.min(1.0F, finalRowAlpha)),
                            primaryWeight, useCustomTypeface, primaryFallback);
                }

                if (hasTrans) {
                    float transX = ((float) screenW - transWidth) * 0.5F;
                    float transY = primaryY + primarySize + gap;
                    float transAlpha = (isCurrent ? 0.88F : (isNear ? 0.82F : 0.72F)) * finalRowAlpha;
                    int transShadow = RenderUtil2.applyAlpha(0xFF070A10, 0.52F * transAlpha);
                    this.drawCrispCenterLyricText(
                            screenW, screenH, transText, transX + 0.75F, transY + 0.85F, transSize,
                            transShadow, SkijaFontRenderer.FontWeight.REGULAR,
                            useCustomTypeface, ResourceRegistry.JelloLightFont14);
                    int transRgb = isCurrent ? 0xFFF1F5FA : 0xFFDCE3EE;
                    this.drawCrispCenterLyricText(
                            screenW, screenH, transText, transX, transY, transSize,
                            RenderUtil2.applyAlpha(transRgb, Math.min(1.0F, transAlpha)),
                            SkijaFontRenderer.FontWeight.REGULAR,
                            useCustomTypeface, ResourceRegistry.JelloLightFont14);
                }
            }
        } finally {
            RenderUtil.restoreScissor();
        }
    }

    private float computeHarmonyWordSweepWidth(YrcParser.YrcLine line, float highlightChars,
                                               float fontSize, SkijaFontRenderer.FontWeight weight,
                                               float totalLineWidth) {
        int wordCount = line.words.size();
        int fullWords = (int) Math.floor(highlightChars);
        float frac = highlightChars - fullWords;

        String key = line.content + "|harmony|" + weight.name() + "|" + Math.round(fontSize * 100.0F);
        float[] prefixWidths = null;
        for (int s = 0; s < this.cachedCenterPrefixKeys.length; s++) {
            if (key.equals(this.cachedCenterPrefixKeys[s]) && this.cachedCenterPrefixMatrix[s] != null) {
                prefixWidths = this.cachedCenterPrefixMatrix[s];
                break;
            }
        }
        if (prefixWidths == null) {
            prefixWidths = new float[wordCount + 1];
            prefixWidths[0] = 0.0F;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < wordCount; i++) {
                sb.append(line.words.get(i).text);
                prefixWidths[i + 1] = SkijaFontRenderer.getHarmonyTextWidth(
                        sb.toString(), fontSize, weight);
            }
            int slot = this.cachedCenterPrefixSlot;
            this.cachedCenterPrefixKeys[slot] = key;
            this.cachedCenterPrefixMatrix[slot] = prefixWidths;
            this.cachedCenterPrefixSlot = (slot + 1) % this.cachedCenterPrefixKeys.length;
        }

        int idx = Math.max(0, Math.min(fullWords, wordCount));
        float width = prefixWidths[idx];
        if (frac > 0.0F && fullWords >= 0 && fullWords < wordCount) {
            float wordW = prefixWidths[fullWords + 1] - prefixWidths[fullWords];
            width += wordW * frac;
        }
        return Math.min(width + 2.0F, totalLineWidth + 4.0F);
    }



    private void drawSpectrumText(int screenWidth, int screenHeight, String text, float x, float y, float fontSize,
                                  int shadowColor, int mainColor, TrueTypeFont shadowFallback,
                                  TrueTypeFont mainFallback, boolean useCustomTypeface) {
        if (text == null || text.isEmpty()) {
            return;
        }

        this.drawSpectrumPlainText(
                screenWidth, screenHeight, text, x, y, fontSize, shadowColor, shadowFallback, useCustomTypeface);
        this.drawSpectrumPlainText(
                screenWidth, screenHeight, text, x, y, fontSize, mainColor, mainFallback, useCustomTypeface);
    }

    private void drawSpectrumPlainText(int screenWidth, int screenHeight, String text, float x, float y,
                                       float fontSize, int color, TrueTypeFont fallback,
                                       boolean useCustomTypeface) {
        if (text == null || text.isEmpty()) {
            return;
        }

        if (SkijaFontRenderer.ensureInitialized(screenWidth, screenHeight)) {
            SkijaFontRenderer.beginFrame(screenWidth, screenHeight);
            if (useCustomTypeface && SkijaFontRenderer.hasCustomTypeface()) {
                SkijaFontRenderer.drawCustomText(text, x, y, fontSize, color);
            } else {
                SkijaFontRenderer.drawText(text, x, y, fontSize, color);
            }
            SkijaFontRenderer.endFrame();
            return;
        }

        RenderUtil.drawString(fallback, x, y, text, color);
    }

    private SpectrumTextLayout buildSpectrumTextLayout(int screenWidth, int screenHeight, float barShift,
                                                       TrackTitleParts titleParts, String lyric, String secondLyric,
                                                       boolean useCustomTypeface, CustomFont customFont) {
        float scale = (useCustomTypeface && customFont != null) ? customFont.getSpectrumFontScale() : 1.0F;
        String artist = titleParts == null ? "" : titleParts.artist;
        String title = titleParts == null ? "" : titleParts.title;
        int shiftKey = Math.round(barShift * 10.0F);
        String key = screenWidth + "x" + screenHeight + "|s" + shiftKey + "|" + useCustomTypeface + "|" + scale
                + "|" + artist + " " + title + " " + (lyric == null ? "" : lyric)
                + "|" + (secondLyric == null ? "" : secondLyric);

        if (this.cachedSpectrumLayout != null && key.equals(this.cachedSpectrumLayoutKey)) {
            return this.cachedSpectrumLayout;
        }

        SpectrumTextLayout layout = this.computeSpectrumTextLayout(
                screenWidth, screenHeight, barShift, titleParts, lyric, secondLyric, useCustomTypeface, customFont);
        this.cachedSpectrumLayout = layout;
        this.cachedSpectrumLayoutKey = key;
        return layout;
    }

    private SpectrumTextLayout computeSpectrumTextLayout(int screenWidth, int screenHeight, float barShift,
                                                         TrackTitleParts titleParts, String lyric, String secondLyric,
                                                         boolean useCustomTypeface, CustomFont customFont) {
        SpectrumTextLayout layout = new SpectrumTextLayout();
        boolean hasArtist = titleParts != null && !titleParts.artist.isEmpty();
        boolean hasLyric = lyric != null && !lyric.isEmpty();
        boolean hasSecondLyric = hasLyric && secondLyric != null && !secondLyric.isEmpty();
        float baseH = (float) screenHeight - barShift;

        if (!useCustomTypeface || customFont == null) {
            layout.artistSize = 20.0F;
            layout.titleSize = 18.0F;
            layout.lyricSize = hasSecondLyric ? 18.0F : 20.0F;
            layout.secondLyricSize = 14.0F;

            if (!hasLyric) {
                float coverTop = baseH - 110.0F;
                float coverH = 100.0F;
                if (hasArtist) {
                    float pairHeight = layout.artistSize + 6.0F + layout.titleSize;
                    layout.artistY = coverTop + (coverH - pairHeight) * 0.5F;
                    layout.titleY = layout.artistY + layout.artistSize + 6.0F;
                } else {
                    layout.titleY = coverTop + (coverH - layout.titleSize) * 0.5F;
                    layout.artistY = layout.titleY;
                }
                layout.lyricY = baseH - 38.0F;
                layout.secondLyricY = baseH - 18.0F;
            } else if (hasSecondLyric) {
                layout.artistY = baseH - 102.0F;
                layout.titleY = baseH - (hasArtist ? 78.0F : 90.0F);
                layout.lyricY = baseH - 52.0F;
                layout.secondLyricY = baseH - 29.0F;
            } else {
                layout.artistY = baseH - 81.0F;
                layout.titleY = baseH - (hasArtist ? 56.0F : 70.0F);
                layout.lyricY = baseH - 38.0F;
                layout.secondLyricY = baseH - 18.0F;
            }
            return layout;
        }

        float scale = customFont.getSpectrumFontScale();
        layout.artistSize = this.clampSpectrumFontSize(20.0F * scale);
        layout.titleSize = this.clampSpectrumFontSize(18.0F * scale);
        layout.lyricSize = this.clampSpectrumFontSize((hasSecondLyric ? 18.0F : 20.0F) * scale);
        layout.secondLyricSize = this.clampSpectrumFontSize(14.0F * scale);

        float maxTextWidth = Math.max(80.0F, (float) screenWidth - 150.0F);
        if (hasArtist) {
            layout.artistSize = this.fitSpectrumFontSize(
                    screenWidth, screenHeight, titleParts.artist, layout.artistSize, maxTextWidth,
                    true, ResourceRegistry.JelloMediumFont20);
        }
        layout.titleSize = this.fitSpectrumFontSize(
                screenWidth, screenHeight, titleParts.title, layout.titleSize, maxTextWidth,
                true, ResourceRegistry.JelloLightFont18);
        if (hasLyric) {
            layout.lyricSize = this.fitSpectrumFontSize(
                    screenWidth, screenHeight, lyric, layout.lyricSize, maxTextWidth,
                    true, ResourceRegistry.JelloLightFont18);
        }
        if (hasSecondLyric) {
            layout.secondLyricSize = this.fitSpectrumFontSize(
                    screenWidth, screenHeight, secondLyric, layout.secondLyricSize, maxTextWidth,
                    true, ResourceRegistry.JelloLightFont14);
        }

        float gap = Math.max(3.5F, Math.min(8.0F, 4.5F * scale));
        float topLimit = baseH - 108.0F;
        float bottomLimit = baseH - 12.0F;
        float totalHeight = layout.titleSize;
        if (hasArtist) {
            totalHeight += gap + layout.artistSize;
        }
        if (hasLyric) {
            totalHeight += gap + layout.lyricSize;
        }
        if (hasSecondLyric) {
            totalHeight += Math.max(2.5F, gap * 0.75F) + layout.secondLyricSize;
        }

        float verticalBudget = Math.max(42.0F, bottomLimit - topLimit);
        if (totalHeight > verticalBudget) {
            float fit = verticalBudget / totalHeight;
            layout.artistSize = Math.max(10.0F, layout.artistSize * fit);
            layout.titleSize = Math.max(10.0F, layout.titleSize * fit);
            layout.lyricSize = Math.max(10.0F, layout.lyricSize * fit);
            layout.secondLyricSize = Math.max(9.5F, layout.secondLyricSize * fit);
            gap = Math.max(2.5F, gap * fit);
        }

        if (hasLyric) {
            if (hasSecondLyric) {
                float subGap = Math.max(2.5F, gap * 0.75F);
                layout.secondLyricY = bottomLimit - layout.secondLyricSize;
                layout.lyricY = layout.secondLyricY - subGap - layout.lyricSize;
            } else {
                layout.lyricY = bottomLimit - layout.lyricSize;
                layout.secondLyricY = bottomLimit;
            }
            layout.titleY = layout.lyricY - gap - layout.titleSize;
            layout.artistY = hasArtist ? layout.titleY - gap - layout.artistSize : layout.titleY;
        } else if (hasArtist) {
            float pairHeight = layout.artistSize + gap + layout.titleSize;
            layout.artistY = topLimit + (verticalBudget - pairHeight) * 0.5F;
            layout.titleY = layout.artistY + layout.artistSize + gap;
            layout.lyricY = bottomLimit - layout.lyricSize;
            layout.secondLyricY = bottomLimit;
        } else {
            layout.titleY = topLimit + (verticalBudget - layout.titleSize) * 0.5F;
            layout.artistY = layout.titleY;
            layout.lyricY = bottomLimit - layout.lyricSize;
            layout.secondLyricY = bottomLimit;
        }

        float top = hasArtist ? layout.artistY : layout.titleY;
        if (top < topLimit) {
            float offset = topLimit - top;
            layout.artistY += offset;
            layout.titleY += offset;
            layout.lyricY += offset;
            layout.secondLyricY += offset;
        }

        layout.titleSize = this.fitSpectrumFontSize(
                screenWidth, screenHeight, titleParts.title, layout.titleSize, maxTextWidth,
                true, ResourceRegistry.JelloLightFont18);
        if (hasArtist) {
            layout.artistSize = this.fitSpectrumFontSize(
                    screenWidth, screenHeight, titleParts.artist, layout.artistSize, maxTextWidth,
                    true, ResourceRegistry.JelloMediumFont20);
        }
        if (hasLyric) {
            layout.lyricSize = this.fitSpectrumFontSize(
                    screenWidth, screenHeight, lyric, layout.lyricSize, maxTextWidth,
                    true, ResourceRegistry.JelloLightFont18);
        }
        if (hasSecondLyric) {
            layout.secondLyricSize = this.fitSpectrumFontSize(
                    screenWidth, screenHeight, secondLyric, layout.secondLyricSize, maxTextWidth,
                    true, ResourceRegistry.JelloLightFont14);
        }

        return layout;
    }

    private float fitSpectrumFontSize(int screenWidth, int screenHeight, String text, float fontSize, float maxWidth,
                                      boolean useCustomTypeface, TrueTypeFont fallback) {
        if (text == null || text.isEmpty()) {
            return fontSize;
        }

        float width = this.measureSpectrumText(screenWidth, screenHeight, text, fontSize, useCustomTypeface, fallback);
        if (width <= 0.0F || width <= maxWidth) {
            return fontSize;
        }
        return Math.max(10.0F, fontSize * maxWidth / width);
    }

    private float measureSpectrumText(int screenWidth, int screenHeight, String text, float fontSize,
                                      boolean useCustomTypeface, TrueTypeFont fallback) {
        if (text == null || text.isEmpty()) {
            return 0.0F;
        }

        if (SkijaFontRenderer.ensureInitialized(screenWidth, screenHeight)) {
            if (useCustomTypeface && SkijaFontRenderer.hasCustomTypeface()) {
                return SkijaFontRenderer.getCustomTextWidth(text, fontSize);
            }
            return SkijaFontRenderer.getTextWidth(text, fontSize);
        }

        if (fallback != null) {
            return fallback.getWidth(text);
        }
        return text.length() * fontSize * 0.55F;
    }

    private float clampSpectrumFontSize(float fontSize) {
        return Math.max(10.0F, Math.min(34.0F, fontSize));
    }

    /**
     * 计算歌词高亮的像素宽度。
     *
     * <p>优先使用当前 YRC/QRC 逐词行：按 {@link #getYrcHighlightChars()} 得到的
     * "已高亮词数"累加对应词的实际文本宽度，当前词按其内部比例插值，
     * 从而让高亮边界精确停在正在唱的那个字上（真正的逐字对准）。
     *
     * <p>当没有逐词数据、或当前逐词行文本与显示文本不一致时，回退到整行
     * 线性进度（{@link #getLyricProgress()}），保持旧行为。
     *
     * @param lyric     当前显示的整行歌词文本
     * @param lyricWidth 整行文本的像素宽度
     * @return 高亮部分的像素宽度
     */
    private float computeLyricHighlightWidth(int screenWidth, int screenHeight, String lyric,
                                             float fontSize, float lyricWidth,
                                             boolean useCustomTypeface, TrueTypeFont fallback) {
        YrcParser.YrcLine line = this.getCurrentYrcLine();
        float highlightChars = this.getYrcHighlightChars();

        // 逐词数据可用，且逐词行文本与当前显示文本一致时，走逐字对准
        if (line != null && line.words != null && !line.words.isEmpty()
                && highlightChars >= 0.0f
                && lyric != null && lyric.equals(line.content)) {

            int fullWords = (int) Math.floor(highlightChars);
            float frac = highlightChars - fullWords;

            // 预计算/复用累计前缀宽度：prefixWidths[i] = 前 i 个词拼接后的像素宽度。
            // 逐词行/字号/字体不变时整帧只查表，避免每帧 new StringBuilder + 整段 shaping。
            float[] prefixWidths = this.getYrcPrefixWidths(
                    screenWidth, screenHeight, line, fontSize, useCustomTypeface, fallback);

            int wordCount = line.words.size();
            int idx = Math.max(0, Math.min(fullWords, wordCount));
            float width = prefixWidths[idx];

            // 当前词内部插值：加上正在唱的这个词的部分宽度（由相邻累计差得到词宽）
            if (frac > 0.0f && fullWords < wordCount) {
                float currentWordWidth = prefixWidths[fullWords + 1] - prefixWidths[fullWords];
                width += currentWordWidth * frac;
            }

            return Math.min(width + 3.0f, lyricWidth + 3.0f);
        }

        // 回退：整行线性进度
        float progress = this.getLyricProgress();
        return lyricWidth * progress + 3.0f;
    }

    /**
     * 返回当前逐词行的累计前缀宽度数组：{@code prefixWidths[i]} 为前 {@code i} 个词
     * 拼接后的像素宽度（{@code prefixWidths[0] == 0}，长度为 {@code words.size()+1}）。
     * 按 (行内容 + 字号 + 字体) 缓存，行未变时每帧直接复用，避免重复文本测量。
     */
    private float[] getYrcPrefixWidths(int screenWidth, int screenHeight, YrcParser.YrcLine line,
                                       float fontSize, boolean useCustomTypeface, TrueTypeFont fallback) {
        String key = line.content + "|" + fontSize + "|" + useCustomTypeface + "|" + screenWidth + "x" + screenHeight;
        if (this.cachedYrcPrefixWidths != null && key.equals(this.cachedYrcPrefixKey)) {
            return this.cachedYrcPrefixWidths;
        }

        int wordCount = line.words.size();
        float[] widths = new float[wordCount + 1];
        widths[0] = 0.0f;
        StringBuilder prefix = new StringBuilder();
        for (int i = 0; i < wordCount; i++) {
            prefix.append(line.words.get(i).text);
            widths[i + 1] = this.measureSpectrumText(
                    screenWidth, screenHeight, prefix.toString(), fontSize, useCustomTypeface, fallback);
        }

        this.cachedYrcPrefixKey = key;
        this.cachedYrcPrefixWidths = widths;
        return widths;
    }

    private CustomFont getSpectrumCustomFont() {
        // 每帧调用会遍历模块表；这里做 1 秒节流缓存，模块引用是稳定的，
        // 偶尔晚 1 秒刷新到最新引用对渲染无影响。
        long now = System.currentTimeMillis();
        if (this.spectrumFontLookupInit && now - this.lastSpectrumFontLookupMs < 1000L) {
            return this.cachedSpectrumFont;
        }
        this.lastSpectrumFontLookupMs = now;
        this.spectrumFontLookupInit = true;
        try {
            if (Client.getInstance() == null || Client.getInstance().moduleManager == null) {
                this.cachedSpectrumFont = null;
                return null;
            }
            this.cachedSpectrumFont =
                    (CustomFont) Client.getInstance().moduleManager.getModuleByClass(CustomFont.class);
            return this.cachedSpectrumFont;
        } catch (Throwable ignored) {
            this.cachedSpectrumFont = null;
            return null;
        }
    }



    private static TrackTitleParts parseTrackTitle(String rawTitle) {
        String safeTitle = rawTitle == null ? "" : rawTitle.trim();
        if (safeTitle.isEmpty()) {
            return new TrackTitleParts("", "Jello Music");
        }

        String[] delimiters = {" - ", " – ", " — ", "-", "–", "—"};
        for (String delimiter : delimiters) {
            int splitAt = safeTitle.indexOf(delimiter);
            if (splitAt > 0 && splitAt + delimiter.length() < safeTitle.length()) {
                String artist = safeTitle.substring(0, splitAt).trim();
                String title = safeTitle.substring(splitAt + delimiter.length()).trim();
                if (!artist.isEmpty() && !title.isEmpty()) {
                    return new TrackTitleParts(artist, title);
                }
            }
        }

        return new TrackTitleParts("", safeTitle);
    }

    private static class SpectrumTextLayout {
        private float artistY;
        private float titleY;
        private float lyricY;
        private float secondLyricY;
        private float artistSize;
        private float titleSize;
        private float lyricSize;
        private float secondLyricSize;
    }

    private static class TrackTitleParts {
        private final String artist;
        private final String title;

        private TrackTitleParts(String artist, String title) {
            this.artist = artist;
            this.title = title;
        }
    }



    @EventTarget

    public void onTick(EventUpdate event) {

        if (!this.playing) {

            this.visualizerData.clear();

            this.amplitudes.clear();

        }



        // --- Upload pending textures on the render thread (safe for OpenGL) ---
        try {
            if (!mc.isGamePaused()) {
                this.preparePendingCoverUpload();
                this.uploadNextCoverTexture();
            }
        } catch (Throwable exc) {
            // Catch all exceptions (including native wrapper errors) to prevent render thread crash
            System.err.println("[MusicManager] Texture upload failed: " + exc.getMessage());
            exc.printStackTrace();
            // Release any textures that were successfully created before the error

            if (this.songThumbnail != null) {

                try { this.songThumbnail.release(); } catch (Exception ignored) {}

            }

            if (this.notificationImage != null) {

                try { this.notificationImage.release(); } catch (Exception ignored) {}

            }

            this.songThumbnail = null;
            this.notificationImage = null;
            this.cachedTextureSongTitle = null; // allow retry on next tick
            this.cachedTextureCoverKey = null;
            this.pendingProcessedCover = null;
            this.releaseActiveCoverUpload();
            this.coverAccentColor = DEFAULT_COVER_ACCENT_COLOR;
            this.processing = false;
        }


        if (!this.processing) {

            this.startProcessingVideoThumbnail();

        }

    }

    private void preparePendingCoverUpload() {
        if (this.activeCoverUpload != null) {
            return;
        }

        ProcessedCoverResult result = this.pendingProcessedCover;
        if (result == null) {
            return;
        }

        this.pendingProcessedCover = null;
        if (!this.isCurrentCoverResult(result)) {
            this.processing = false;
            return;
        }

        if (result.coverKey != null
                && result.coverKey.equals(this.cachedTextureCoverKey)
                && this.hasReadySongArtwork()) {
            this.songTitle = result.title;
            this.cachedTextureSongTitle = result.title;
            this.coverAccentColor = sanitizeAccentColor(result.images.accentColor);
            this.currentVideo = null;
            this.processing = false;
            if (this.notificationImage != null) {
                Client.getInstance().notificationManager
                        .send(new Notification("Now Playing", this.songTitle, 7000, this.notificationImage));
            }
            return;
        }

        this.activeCoverUpload = new PendingCoverUpload(result);
    }

    private void uploadNextCoverTexture() {
        PendingCoverUpload upload = this.activeCoverUpload;
        if (upload == null) {
            return;
        }

        if (!this.isCurrentCoverResult(upload.result)) {
            this.releaseActiveCoverUpload();
            this.processing = false;
            return;
        }

        if (upload.step == 0) {
            upload.step = 1;
            try {
                upload.songThumbnail = SafeTextureUploader.upload(
                        uniqueTextureName("music_bg"), upload.result.images.backgroundStrip);
            } catch (Exception e) {
                System.err.println("[MusicManager] Failed to create songThumbnail texture: " + e.getMessage());
                e.printStackTrace();
                upload.songThumbnail = null;
            }
            return;
        }

        if (upload.step == 1) {
            upload.step = 2;
            try {
                upload.notificationImage = SafeTextureUploader.upload(
                        uniqueTextureName("music_cover"), upload.result.images.notificationCover);
            } catch (Exception e) {
                System.err.println("[MusicManager] Failed to create notificationImage texture: " + e.getMessage());
                e.printStackTrace();
                upload.notificationImage = null;
            }
            this.finishCoverUpload(upload);
        }
    }

    private void finishCoverUpload(PendingCoverUpload upload) {
        Texture oldSongThumbnail = this.songThumbnail;
        Texture oldNotificationImage = this.notificationImage;

        this.songThumbnail = upload.songThumbnail;
        this.notificationImage = upload.notificationImage;

        if (oldSongThumbnail != null && oldSongThumbnail != this.songThumbnail) {
            try { oldSongThumbnail.release(); } catch (Exception ignored) {}
        }

        if (oldNotificationImage != null && oldNotificationImage != this.notificationImage) {
            try { oldNotificationImage.release(); } catch (Exception ignored) {}
        }

        this.songTitle = upload.result.title;
        this.cachedTextureSongTitle = upload.result.title;
        this.cachedTextureCoverKey = upload.result.coverKey;
        this.coverAccentColor = sanitizeAccentColor(upload.result.images.accentColor);
        this.currentVideo = null;
        this.activeCoverUpload = null;
        this.processing = false;

        if (this.notificationImage != null) {
            Client.getInstance().notificationManager
                    .send(new Notification("Now Playing", this.songTitle, 7000, this.notificationImage));
        } else {
            Client.getInstance().notificationManager
                    .send(new Notification("Now Playing", this.songTitle));
        }
    }

    private void releaseActiveCoverUpload() {
        PendingCoverUpload upload = this.activeCoverUpload;
        this.activeCoverUpload = null;
        if (upload == null) {
            return;
        }

        if (upload.songThumbnail != null) {
            try { upload.songThumbnail.release(); } catch (Exception ignored) {}
        }

        if (upload.notificationImage != null) {
            try { upload.notificationImage.release(); } catch (Exception ignored) {}
        }
    }

    private boolean isCurrentCoverResult(ProcessedCoverResult result) {
        if (result == null) {
            return false;
        }

        String expectedKey = this.requestedCoverKey;
        return expectedKey != null
                && expectedKey.equals(result.coverKey)
                && result.generation == this.requestedCoverGeneration;
    }



    /**

     * Create a deep copy of the image as TYPE_INT_ARGB with power-of-two dimensions.

     * This guarantees:

     * 1. No shared raster from getSubimage() views (prevents GC-related native crashes)

     * 2. Predictable TYPE_INT_ARGB pixel layout for OpenGL

     * 3. Power-of-two dimensions required by OpenGL 1.x / some drivers

     */

    private static BufferedImage ensureSafeTexture(BufferedImage src) {

        if (src == null) return null;

        // Deep-copy to TYPE_INT_ARGB to avoid shared raster issues from getSubimage().

        // Do NOT pad to power-of-two here; SafeTextureUploader handles that

        // internally and stores the original image dimensions for correct UV mapping.

        BufferedImage safe = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);

        Graphics2D g = safe.createGraphics();

        g.drawImage(src, 0, 0, null);

        g.dispose();

        return safe;

    }



    private static int nextPowerOfTwo(int n) {
        if (n <= 1) return 1;
        if ((n & (n - 1)) == 0) return n; // already a power of two
        return Integer.highestOneBit(n - 1) << 1;
    }

    private static String uniqueTextureName(String prefix) {
        return prefix + "_" + System.nanoTime();
    }

    private static String buildCoverKey(YoutubeVideoData videoData) {
        if (videoData == null) {
            return "missing-cover";
        }

        String fullUrl = normalizeSongKeyPart(videoData.fullUrl);
        if (fullUrl.isEmpty()) {
            return "missing-cover";
        }

        try {
            URL url = new URL(fullUrl);
            if ("file".equalsIgnoreCase(url.getProtocol())) {
                File file = new File(url.toURI());
                return "file:" + file.getAbsolutePath()
                        + "|" + file.lastModified()
                        + "|" + file.length();
            }
        } catch (Exception ignored) {
        }

        return "url:" + fullUrl;
    }

    private static ProcessedCoverImages processedCoverCacheGet(String coverKey) {
        synchronized (PROCESSED_COVER_CACHE) {
            return PROCESSED_COVER_CACHE.get(coverKey);
        }
    }

    private static void processedCoverCachePut(String coverKey, ProcessedCoverImages images) {
        if (coverKey == null || images == null) {
            return;
        }

        synchronized (PROCESSED_COVER_CACHE) {
            PROCESSED_COVER_CACHE.put(coverKey, images);
        }
    }

    private static BufferedImage readCoverImage(String fullUrl) throws IOException {
        String normalized = normalizeSongKeyPart(fullUrl);
        if (normalized.isEmpty()) {
            return null;
        }

        URL url = new URL(normalized);
        URLConnection connection = url.openConnection();
        connection.setConnectTimeout(COVER_CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(COVER_READ_TIMEOUT_MS);
        connection.setUseCaches(true);

        if (connection instanceof HttpURLConnection httpConnection) {
            httpConnection.setRequestMethod("GET");
            httpConnection.setRequestProperty("User-Agent", "Mozilla/5.0");
            int responseCode = httpConnection.getResponseCode();
            if (responseCode < 200 || responseCode >= 300) {
                httpConnection.disconnect();
                return null;
            }
        }

        try (InputStream inputStream = new BufferedInputStream(connection.getInputStream())) {
            return ImageIO.read(inputStream);
        } finally {
            if (connection instanceof HttpURLConnection httpConnection) {
                httpConnection.disconnect();
            }
        }
    }

    private static String buildSongNotificationKey(YoutubeVideoData videoData) {
        if (videoData == null) {
            return "";
        }
        if (videoData.isNeteaseTrack()) {
            return "netease:" + videoData.neteaseSongId;
        }

        String id = normalizeSongKeyPart(videoData.videoId);
        String fullUrl = normalizeSongKeyPart(videoData.fullUrl);
        String title = normalizeSongKeyPart(videoData.title);
        return id + "|" + fullUrl + "|" + title;
    }

    private static String normalizeSongKeyPart(String value) {
        return value == null ? "" : value.trim();
    }

    private YoutubeVideoData getCurrentPlaylistVideo() {
        if (this.videoManager == null
                || this.currentVideoIndex2 < 0
                || this.currentVideoIndex2 >= this.videoManager.videoList.size()) {
            return null;
        }

        return this.videoManager.videoList.get(this.currentVideoIndex2);
    }

    private void suppressNextNowPlayingForCurrentSong() {
        String songKey = buildSongNotificationKey(this.getCurrentPlaylistVideo());
        this.seekNotificationSuppressionKey = songKey.isEmpty() ? null : songKey;
    }

    private boolean shouldSuppressNowPlayingForSeek(YoutubeVideoData videoData) {
        String songKey = buildSongNotificationKey(videoData);
        boolean suppress = songKey != null
                && !songKey.isEmpty()
                && songKey.equals(this.seekNotificationSuppressionKey);
        this.seekNotificationSuppressionKey = null;
        return suppress;
    }

    private void sendNowPlayingNotification(YoutubeVideoData videoData) {
        if (videoData == null || this.shouldSuppressNowPlayingForSeek(videoData)) {
            return;
        }

        Client.getInstance().notificationManager
                .send(new Notification("Now Playing", videoData.title));
    }

    private static boolean isTextureReady(Texture texture) {
        if (texture == null) {
            return false;
        }
        try {
            return texture.getTextureID() > 0 && texture.getImageWidth() > 1 && texture.getImageHeight() > 1;
        } catch (Exception ignored) {
            return false;
        }
    }

    public boolean hasReadySongArtwork() {
        return isTextureReady(this.songThumbnail) && isTextureReady(this.notificationImage);
    }

    public int getDynamicCoverColor() {
        // Guard fallback for early frames where async artwork upload is not finished yet.
        return this.hasReadySongArtwork() ? this.coverAccentColor : DEFAULT_COVER_ACCENT_COLOR;
    }

    private static int sanitizeAccentColor(Integer color) {
        if (color == null) {
            return DEFAULT_COVER_ACCENT_COLOR;
        }

        int argb = color | 0xFF000000;
        Color awt = new Color(argb, true);
        float[] hsb = Color.RGBtoHSB(awt.getRed(), awt.getGreen(), awt.getBlue(), null);
        // If the picked color is too gray/too dark/too bright, use the neutral pink fallback.
        if (hsb[1] < 0.15F || hsb[2] < 0.1F || hsb[2] > 0.95F) {
            return DEFAULT_COVER_ACCENT_COLOR;
        }
        return argb;
    }

    private static BufferedImage createDefaultCoverImage() {
        BufferedImage fallback = new BufferedImage(COVER_PROCESS_SIZE, COVER_PROCESS_SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = fallback.createGraphics();
        g.setColor(new Color(DEFAULT_COVER_ACCENT_COLOR, true));
        g.fillRect(0, 0, fallback.getWidth(), fallback.getHeight());
        g.dispose();
        return fallback;
    }

    private static BufferedImage copyRegionToArgb(BufferedImage source, int x, int y, int width, int height) {
        BufferedImage copy = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        g.drawImage(source, 0, 0, width, height, x, y, x + width, y + height, null);
        g.dispose();
        return copy;
    }

    private static BufferedImage normalizeCoverForSampling(BufferedImage source, String title) {
        if (source == null || source.getWidth() <= 1 || source.getHeight() <= 1) {
            return createDefaultCoverImage();
        }

        int width = source.getWidth();
        int height = source.getHeight();
        if (title != null && title.contains("[NCS Release]") && width >= 173 && height >= 173) {
            // Keep legacy NCS crop behavior, but copy into a detached ARGB buffer.
            return copyRegionToArgb(source, 1, 3, 170, 170);
        }

        return source;
    }

    private static BufferedImage createBottomStripSample(BufferedImage blurredSquare) {
        int blurH = blurredSquare.getHeight();
        int blurW = blurredSquare.getWidth();
        int subY = Math.min((int) (blurH * 0.75F), blurH - 1);
        int subH = Math.max(1, Math.min((int) (blurH * 0.2F), blurH - subY));
        return copyRegionToArgb(blurredSquare, 0, subY, blurW, subH);
    }

    private static boolean isGreenHue(float hueDegrees) {
        return hueDegrees >= 90.0F && hueDegrees <= 150.0F;
    }

    private static int extractDominantCoverColor(BufferedImage coverImage) {
        if (coverImage == null || coverImage.getWidth() <= 1 || coverImage.getHeight() <= 1) {
            return DEFAULT_COVER_ACCENT_COLOR;
        }

        Map<Integer, ColorBucket> buckets = new HashMap<>();
        int visiblePixelCount = 0;
        int validCandidateCount = 0;
        int greenCandidateCount = 0;
        int width = coverImage.getWidth();
        int height = coverImage.getHeight();
        int step = Math.max(1, Math.min(width, height) / 64);

        for (int y = 0; y < height; y += step) {
            for (int x = 0; x < width; x += step) {
                int argb = coverImage.getRGB(x, y);
                int alpha = (argb >> 24) & 0xFF;
                // Skip mostly-transparent pixels so blank fallback images do not pollute the palette.
                if (alpha < 128) {
                    continue;
                }
                visiblePixelCount++;

                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                float[] hsb = Color.RGBtoHSB(r, g, b, null);
                float sat = hsb[1];
                float bri = hsb[2];
                float hue = hsb[0] * 360.0F;

                // Filter gray/black noise before scoring. This keeps UI background and empty pixels out.
                if (sat < 0.15F || bri < 0.08F) {
                    continue;
                }

                validCandidateCount++;
                if (isGreenHue(hue)) {
                    greenCandidateCount++;
                }

                int quantizedKey = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
                ColorBucket bucket = buckets.computeIfAbsent(quantizedKey, ignored -> new ColorBucket());
                bucket.add(r, g, b, sat, bri, hue);
            }
        }

        // A fully transparent image means there was no usable artwork yet, so return the pink fallback directly.
        if (visiblePixelCount <= 0) {
            return DEFAULT_COVER_ACCENT_COLOR;
        }

        if (validCandidateCount <= 0 || buckets.isEmpty()) {
            return DEFAULT_COVER_ACCENT_COLOR;
        }

        // Only allow green-dominant outputs when the cover itself is genuinely green-heavy.
        boolean coverLooksGreen = greenCandidateCount >= Math.max(4, (int) (validCandidateCount * 0.35F));
        ColorBucket best = null;
        ColorBucket bestGreen = null;
        for (ColorBucket bucket : buckets.values()) {
            if (!coverLooksGreen && bucket.greenSamples > bucket.count * 0.6F) {
                if (bestGreen == null
                        || bucket.getAverageSaturation() > bestGreen.getAverageSaturation()
                        || (Math.abs(bucket.getAverageSaturation() - bestGreen.getAverageSaturation()) < 1.0E-4F
                        && bucket.count > bestGreen.count)) {
                    bestGreen = bucket;
                }
                continue;
            }

            // Pick the most saturated remaining bucket first; frequency only breaks ties.
            if (best == null
                    || bucket.getAverageSaturation() > best.getAverageSaturation()
                    || (Math.abs(bucket.getAverageSaturation() - best.getAverageSaturation()) < 1.0E-4F
                    && bucket.count > best.count)
                    || (Math.abs(bucket.getAverageSaturation() - best.getAverageSaturation()) < 1.0E-4F
                    && bucket.count == best.count
                    && bucket.getAverageBrightness() > best.getAverageBrightness())) {
                best = bucket;
            }
        }

        if (best == null) {
            best = bestGreen;
        }

        if (best == null) {
            return DEFAULT_COVER_ACCENT_COLOR;
        }

        return sanitizeAccentColor(best.toArgb());
    }

    private static final class ColorBucket {
        private int count;
        private int greenSamples;
        private long rSum;
        private long gSum;
        private long bSum;
        private float saturationSum;
        private float brightnessSum;

        private void add(int r, int g, int b, float sat, float bri, float hue) {
            this.count++;
            this.rSum += r;
            this.gSum += g;
            this.bSum += b;
            this.saturationSum += sat;
            this.brightnessSum += bri;
            if (isGreenHue(hue)) {
                this.greenSamples++;
            }
        }

        private float getAverageSaturation() {
            return this.count <= 0 ? 0.0F : this.saturationSum / (float) this.count;
        }

        private float getAverageBrightness() {
            return this.count <= 0 ? 0.0F : this.brightnessSum / (float) this.count;
        }

        private int toArgb() {
            if (this.count <= 0) {
                return DEFAULT_COVER_ACCENT_COLOR;
            }
            int r = (int) Math.max(0, Math.min(255, this.rSum / this.count));
            int g = (int) Math.max(0, Math.min(255, this.gSum / this.count));
            int b = (int) Math.max(0, Math.min(255, this.bSum / this.count));
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    private void startProcessingVideoThumbnail() {
        this.startProcessingVideoThumbnail(this.currentVideo);
    }

    private void startProcessingVideoThumbnail(YoutubeVideoData videoData) {
        if (videoData != null) {
            String coverKey = buildCoverKey(videoData);
            int generation = this.coverGeneration.incrementAndGet();
            this.requestedCoverKey = coverKey;
            this.requestedCoverGeneration = generation;
            this.visualizerData.clear();

            if (this.processing) {
                return;
            }

            // Mark processing before starting thread to prevent duplicate workers racing each other.
            this.processing = true;
            Thread worker = new Thread(
                    () -> this.processVideoThumbnail(videoData, coverKey, generation),
                    "MusicCoverProcessor");
            worker.setDaemon(true);
            worker.start();
        }
    }


    private void initializeAudioPlayback() {

        this.visualizerData.clear();

        if (this.videoManager != null) {

            // 递增代际号：旧线程会检测到自己已过期并主动退出。
            final int myGeneration = ++this.playbackGeneration;

            // 中断旧播放线程，并 join 等待其真正结束（最多等 2 秒），
            // 避免多个播放线程同时抢占 sourceDataLine 导致卡死。
            Thread old = this.audioThread;
            if (old != null && old.isAlive()) {
                old.interrupt();
                try {
                    old.join(2000L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }

            this.audioThread = new Thread(

                    () -> {

                        byte[] pcmBufferData;

                        if (this.currentVideoIndex < 0

                                || this.currentVideoIndex >= this.videoManager.videoList.size()) {

                            this.currentVideoIndex = 0;

                        }



                        for (int index = this.currentVideoIndex; index < this.videoManager.videoList.size(); index++) {

                            // 代际检查：若已有更新的播放线程启动，本线程立即退出。
                            if (myGeneration != this.playbackGeneration) {
                                return;
                            }

                            URL songUrl;

                            YoutubeVideoData videoData = this.videoManager.videoList.get(index);



                            // 延迟解析 netease:// 占位URL为真实播放URL

                            String videoUrl = videoData.videoId;

                            if (videoUrl != null && videoUrl.startsWith("netease://")) {

                                try {

                                    long neteaseId = Long.parseLong(videoUrl.substring("netease://".length()));

                                    System.out.println("[MusicManager] Resolving Netease song URL for ID: " + neteaseId);

                                    String realUrl = NeteaseApiSearch.getSongUrl(neteaseId);

                                    if (realUrl == null || realUrl.isEmpty()) {

                                        System.err.println("[MusicManager] Failed to get song URL for Netease ID: " + neteaseId);

                                        continue;

                                    }

                                    videoUrl = realUrl;

                                    // 缓存已解析的URL避免重复请求

                                    videoData.videoId = realUrl;

                                } catch (NumberFormatException e) {

                                    System.err.println("[MusicManager] Invalid Netease song ID: " + videoUrl);

                                    continue;

                                }

                            }



                            // 支持 file:, http:, https: URL

                            try {

                                songUrl = new URL(videoUrl);

                            } catch (MalformedURLException e) {

                                System.err.println("[MusicManager] Invalid URL: " + videoUrl);

                                continue;

                            }



                            this.currentVideoIndex2 = index;

                            // 同步 currentVideoIndex，否则帧循环里的
                            // currentVideoIndex2 != currentVideoIndex 判断会在自动切歌后
                            // 第一帧就误判为"用户切歌"而立即 return 退出线程。
                            this.currentVideoIndex = index;

                            this.currentVideo = this.videoManager.videoList.get(index);

                            this.visualizerData.clear();



                            while (!this.playing) {

                                try {

                                    Thread.sleep(300L);

                                } catch (final InterruptedException ignored) {

                                }



                                double[] var6 = new double[0];

                                this.visualizerData.clear();

                                if (Thread.interrupted()) {

                                    if (this.sourceDataLine != null) {

                                        this.sourceDataLine.close();

                                    }



                                    return;

                                }

                            }



                            try {

                                URL url = this.resolveAudioStream(songUrl);

                                if (url != null) {

                                    // Use JLayer MP3 decoding for file: and http(s): streams

                                    boolean isMp3Stream = url.getProtocol().equals("file")

                                            || url.getProtocol().equals("http")

                                            || url.getProtocol().equals("https");

                                    if (isMp3Stream) {

                                        try {

                                            InputStream fileStream = url.openStream();

                                            javazoom.jl.decoder.Bitstream bitstream = new javazoom.jl.decoder.Bitstream(

                                                    fileStream);

                                            javazoom.jl.decoder.Decoder mp3Decoder = new javazoom.jl.decoder.Decoder();



                                            this.songTitle = videoData.title;

                                            this.startProcessingVideoThumbnail(videoData);

                                            this.sendNowPlayingNotification(videoData);



                                            // Load lyrics for local files

                                            if (url.getProtocol().equals("file")) {

                                                try {

                                                    File audioFile = new File(url.toURI());

                                                    String name = audioFile.getName();

                                                    String lrcName = name.substring(0, name.lastIndexOf('.')) + ".lrc";

                                                    File lrcFile = new File(audioFile.getParent(), lrcName);

                                                    if (lrcFile.exists()) {

                                                        this.currentLyrics = Collections.unmodifiableList(LrcParser.parse(lrcFile));
                                                        this.currentYrcLyrics = null;

                                                    } else {

                                                        this.currentLyrics = null;
                                                        this.currentYrcLyrics = null;

                                                    }

                                                } catch (Exception e) {

                                                    e.printStackTrace();

                                                    this.currentLyrics = null;
                                                    this.currentYrcLyrics = null;

                                                }

                                            } else {

                                                // For Netease streams: load lyrics + bilingual translations via API using song ID

                                                if (videoData.isNeteaseTrack()) {

                                                    // 新歌开始加载歌词：递增代际号，作废上一首的异步 QQ 结果
                                                    this.lyricsGeneration.incrementAndGet();

                                                    try {

                                                        NeteaseApiSearch.NeteaseLyricsResult bundle =
                                                                NeteaseApiSearch.fetchLyricsBundle(videoData.neteaseSongId);

                                                        if (bundle != null && bundle.hasLines()) {

                                                            if (bundle.hasYrc()) {
                                                                this.currentYrcLyrics = Collections.unmodifiableList(bundle.yrcLines);
                                                                this.currentLyrics = Collections.unmodifiableList(bundle.lines);
                                                                System.out.println("[MusicManager] Loaded Netease YRC lyrics for song ID: "
                                                                        + videoData.neteaseSongId + " (" + bundle.yrcLines.size() + " YRC lines)");
                                                            } else {
                                                                // 网易云只有行级 LRC（无 yrc 逐词）：
                                                                // 先用带翻译的网易云 LRC 兜底，再异步尝试从 QQ 音乐补充 QRC 逐词歌词与翻译。
                                                                this.currentLyrics = Collections.unmodifiableList(bundle.lines);
                                                                this.currentYrcLyrics = null;
                                                                System.out.println("[MusicManager] Loaded Netease LRC lyrics for song ID: "
                                                                        + videoData.neteaseSongId + " (" + bundle.lines.size() + " lines), trying QQ QRC...");
                                                                this.fetchQqQrcAsync(videoData);
                                                            }

                                                        } else {

                                                            this.currentLyrics = null;
                                                            this.currentYrcLyrics = null;
                                                            // 网易云完全没有歌词：仍尝试 QQ 逐词歌词
                                                            this.fetchQqQrcAsync(videoData);

                                                        }

                                                    } catch (Exception e) {

                                                        System.err.println("[MusicManager] Failed to load Netease lyrics: " + e.getMessage());

                                                        this.currentLyrics = null;
                                                        this.currentYrcLyrics = null;

                                                    }

                                                } else {

                                                    this.currentLyrics = null;
                                                    this.currentYrcLyrics = null;

                                                }

                                            }



                                            // Estimate duration

                                            if (url.getProtocol().equals("file")) {

                                                java.io.File audioFile = new java.io.File(new java.net.URI(url.toString()));

                                                long fileSize = audioFile.length();

                                                // Estimate ~128kbps bitrate -> duration in seconds = fileSize * 8 / 128000

                                                this.duration = (fileSize * 8) / 128000;

                                            } else {

                                                // For HTTP streams: use Netease duration if available

                                                if (videoData.isNeteaseTrack() && videoData.neteaseDurationMs > 0) {

                                                    this.duration = videoData.neteaseDurationMs / 1000;

                                                } else {

                                                    this.duration = 300; // 5 min default

                                                }

                                            }



                                            // Read first frame to get actual sample rate

                                            javazoom.jl.decoder.Header firstHeader = bitstream.readFrame();

                                            if (firstHeader == null) {

                                                Client.getInstance().notificationManager

                                                        .send(new Notification("Error", "Invalid MP3 file"));

                                                continue;

                                            }



                                            int sampleRate = firstHeader.frequency();

                                            int channels = (firstHeader

                                                    .mode() == javazoom.jl.decoder.Header.SINGLE_CHANNEL) ? 1 : 2;



                                            // Set up audio output with correct sample rate

                                            AudioFormat mp3Format = new AudioFormat(sampleRate, 16, channels, true,

                                                    false);

                                            this.sourceDataLine = AudioSystem.getSourceDataLine(mp3Format);

                                            this.sourceDataLine.open(mp3Format);

                                            this.sourceDataLine.start();



                                            // Start playback state

                                            this.playing = true;



                                            javazoom.jl.decoder.Header frameHeader = firstHeader;

                                            int frameCount = 0;

                                            float msPerFrame = firstHeader.ms_per_frame();

                                            byte[] pcmBytes = null; // Initialize pcmBytes here



                                            // Handle seek: skip frames to target position

                                            if (this.mp3SeekTargetSec >= 0 && msPerFrame > 0) {

                                                int targetFrame = (int) (this.mp3SeekTargetSec * 1000 / msPerFrame);

                                                bitstream.closeFrame(); // close the first frame

                                                for (int skipI = 1; skipI < targetFrame; skipI++) {

                                                    javazoom.jl.decoder.Header skipHeader = bitstream.readFrame();

                                                    if (skipHeader == null)

                                                        break;

                                                    bitstream.closeFrame();

                                                }

                                                // Read the frame we'll start playing from

                                                frameHeader = bitstream.readFrame();

                                                if (frameHeader == null) {

                                                    this.mp3SeekTargetSec = -1;

                                                    this.sourceDataLine.close();

                                                    bitstream.close();

                                                    fileStream.close();

                                                    continue;

                                                }

                                                frameCount = targetFrame;

                                                this.totalDuration = this.mp3SeekTargetSec;

                                                this.currentPositionMs = this.mp3SeekTargetSec * 1000;

                                                this.mp3SeekTargetSec = -1;

                                            }



                                            do {

                                                if (this.currentVideoIndex2 != this.currentVideoIndex) {

                                                    this.sourceDataLine.close();

                                                    bitstream.close();

                                                    return;

                                                }



                                                if (this.sourceDataLine == null) {

                                                    AudioFormat audioFormat = new AudioFormat(

                                                            (float) frameHeader.frequency(),

                                                            16,

                                                            frameHeader.mode() == 3 ? 1 : 2,

                                                            true,

                                                            false);

                                                    this.sourceDataLine = AudioSystem.getSourceDataLine(audioFormat);

                                                    this.sourceDataLine.open(audioFormat);

                                                    this.sourceDataLine.start();

                                                }



                                                // Check for pause

                                                while (!this.playing) {

                                                    Thread.sleep(300L);

                                                    this.visualizerData.clear();

                                                    if (Thread.interrupted()) {

                                                        this.sourceDataLine.close();

                                                        bitstream.close();

                                                        this.playing = false; // Reset playing state on interrupt

                                                        return;

                                                    }

                                                }



                                                // Decode frame

                                                javazoom.jl.decoder.SampleBuffer output = (javazoom.jl.decoder.SampleBuffer) mp3Decoder

                                                        .decodeFrame(frameHeader, bitstream);

                                                short[] samples = output.getBuffer();

                                                int len = output.getBufferLength();



                                                if (pcmBytes == null || pcmBytes.length != len * 2) {

                                                    pcmBytes = new byte[len * 2];

                                                    mp3Format = new AudioFormat( // Re-initialize mp3Format if needed

                                                            (float) frameHeader.frequency(),

                                                            16,

                                                            frameHeader.mode() == 3 ? 1 : 2,

                                                            true,

                                                            false);

                                                }



                                                for (int i = 0; i < len; i++) {

                                                    pcmBytes[i * 2] = (byte) (samples[i] & 0xFF);

                                                    pcmBytes[i * 2 + 1] = (byte) ((samples[i] >> 8) & 0xFF);

                                                }



                                                this.sourceDataLine.write(pcmBytes, 0, pcmBytes.length);



                                                // Update progress

                                                if (msPerFrame == 0) {

                                                    msPerFrame = frameHeader.ms_per_frame();

                                                }

                                                frameCount++;

                                                this.totalDuration = (long) ((frameCount * msPerFrame) / 1000);

                                                this.currentPositionMs = (long) (frameCount * msPerFrame);

                                                this.field32170 = this.totalDuration;



                                                // Visualizer logic

                                                float[] pcmFloat = MathHelper.convertToPCMFloatArray(pcmBytes,

                                                        mp3Format);



                                                // Pad to next power of 2 for FFT

                                                int n = pcmFloat.length;

                                                if (n >= 2) {

                                                    int p = 2;

                                                    while (p < n)

                                                        p <<= 1;



                                                    float[] paddedPcm = new float[p];

                                                    System.arraycopy(pcmFloat, 0, paddedPcm, 0, n);



                                                    JavaFFT fft = new JavaFFT(paddedPcm.length);

                                                    float[][] transformed = fft.transform(paddedPcm);

                                                    float[] fftLeft = transformed[0];

                                                    float[] fftRight = transformed[1];



                                                    this.visualizerData

                                                            .add(MathHelper.calculateAmplitudes(fftLeft, fftRight));

                                                    if (this.visualizerData.size() > 18) {

                                                        this.visualizerData.remove(0);

                                                    }

                                                }



                                                // Volume control

                                                this.adjustAudioVolume(this.sourceDataLine, this.volume);



                                                // Check for stop（中断，或被更新的播放线程取代）

                                                if (Thread.interrupted() || myGeneration != this.playbackGeneration) {

                                                    this.sourceDataLine.close();

                                                    bitstream.close();

                                                    // 仅当自己仍是当前代际时才重置 playing，
                                                    // 避免误关掉接替线程的播放状态。
                                                    if (myGeneration == this.playbackGeneration) {
                                                        this.playing = false;
                                                    }

                                                    return;

                                                }



                                                bitstream.closeFrame();

                                            } while ((frameHeader = bitstream.readFrame()) != null);



                                            this.sourceDataLine.drain();

                                            this.sourceDataLine.close();

                                            bitstream.close();

                                            fileStream.close();

                                            // 当前歌曲自然播放结束：保持 playing=true，
                                            // 让外层循环继续播放下一首（避免卡在 while(!playing) 死等）。
                                            // 同时按 repeat 模式决定下一首索引。
                                            if (this.repeat == AudioRepeatMode.LOOP_CURRENT) {
                                                index--; // 单曲循环：重播当前歌
                                            } else if (this.repeat == AudioRepeatMode.REPEAT
                                                    && index == this.videoManager.videoList.size() - 1) {
                                                index = -1; // 列表循环：播完最后一首回到开头
                                            } else if (this.repeat == AudioRepeatMode.NO_REPEAT
                                                    && index == this.videoManager.videoList.size() - 1) {
                                                this.playing = false; // 顺序播放到列表末尾：停止
                                            }
                                            // 其余情况保持 playing=true，for 循环自然 index++ 播下一首

                                        } catch (Exception e) {

                                            this.playing = false; // Reset playing state on exception

                                            e.printStackTrace();

                                            Client.getInstance().notificationManager

                                                    .send(new Notification("Error",

                                                            "Failed to play MP3: " + e.getMessage()));

                                        }

                                        continue; // Move to next track

                                    }



                                    // Otherwise use MP4Container for YouTube streams (AAC)

                                    URLConnection connection = url.openConnection();

                                    connection.setConnectTimeout(14000);

                                    connection.setReadTimeout(14000);

                                    connection.setUseCaches(true);

                                    connection.setDoOutput(true);

                                    connection.setRequestProperty("Connection", "Keep-Alive");



                                    InputStream iS = connection.getInputStream();

                                    MusicStream mS = new MusicStream(iS, new BasicAudioProcessor());



                                    MP4Container container = new MP4Container(mS);

                                    Movie movie = container.getMovie();

                                    List<Track> tracks = movie.getTracks();



                                    AudioTrack var13 = (AudioTrack) movie.getTracks().get(1);

                                    AudioFormat var14 = new AudioFormat((float) var13.getSampleRate(),

                                            var13.getSampleSize(), var13.getChannelCount(), true, true);

                                    this.sourceDataLine = AudioSystem.getSourceDataLine(var14);

                                    this.sourceDataLine.open();

                                    this.sourceDataLine.start();

                                    this.duration = (long) movie.getDuration();



                                    if (this.duration > 1300L) {

                                        mS.close();

                                        Client.getInstance().notificationManager

                                                .send(new Notification("Now Playing", "Music is too long."));

                                    }



                                    Decoder var15 = new Decoder(var13.getDecoderSpecificInfo());

                                    SampleBuffer var16 = new SampleBuffer();



                                    while (var13.hasMoreFrames()) {

                                        while (!this.playing) {

                                            Thread.sleep(300L);

                                            this.visualizerData.clear();

                                            if (Thread.interrupted()) {

                                                this.sourceDataLine.close();

                                                return;

                                            }

                                        }



                                        Frame var18 = var13.readNextFrame();

                                        var15.decodeFrame(var18.getData(), var16);

                                        pcmBufferData = var16.getData();



                                        this.sourceDataLine.write(pcmBufferData, 0, pcmBufferData.length);

                                        float[] var29 = MathHelper.convertToPCMFloatArray(var16.getData(), var14);



                                        JavaFFT var19 = new JavaFFT(var29.length);



                                        float[][] var20 = var19.transform(var29);

                                        float[] var21 = var20[0];

                                        float[] var22 = var20[1];



                                        this.visualizerData.add(MathHelper.calculateAmplitudes(var21, var22));

                                        if (this.visualizerData.size() > 18) {

                                            this.visualizerData.remove(0);

                                        }



                                        this.adjustAudioVolume(this.sourceDataLine, this.volume);

                                        if (!Thread.interrupted()) {

                                            this.totalDuration = Math.round(var13.getNextTimeStamp());

                                            this.field32170 = var13.method23326();

                                            if (this.field32169) {

                                                var13.seek(this.field32168);

                                                this.totalDuration = (long) this.field32168;

                                                this.field32169 = false;

                                            }

                                        }



                                        if (!var13.hasMoreFrames()

                                                && (this.repeat == AudioRepeatMode.LOOP_CURRENT

                                                        || this.repeat == AudioRepeatMode.REPEAT

                                                                && this.videoManager.videoList.size() == 1)) {

                                            var13.seek(0.0);

                                            this.totalDuration = 0L;

                                        }



                                        if (Thread.interrupted()) {

                                            this.sourceDataLine.close();

                                            return;

                                        }

                                    }



                                    this.sourceDataLine.close();

                                    mS.close();

                                } else {

                                    Thread.sleep(1000L);

                                }

                            } catch (IOException exc) {

                                System.err.println("[MusicManager] IO error: " + exc.getMessage());

                                exc.printStackTrace();

                            } catch (LineUnavailableException | InterruptedException exc) {

                                throw new RuntimeException(exc);

                            }



                            if (this.repeat == AudioRepeatMode.LOOP_CURRENT) {

                                index--;

                            } else if (this.repeat == AudioRepeatMode.REPEAT

                                    && index == this.videoManager.videoList.size() - 1) {

                                index = -1;

                            } else if (this.repeat == AudioRepeatMode.NO_REPEAT) {

                                return;

                            }



                            if (index >= this.videoManager.videoList.size()) {

                                index = 0;

                            }

                        }

                    });

            this.audioThread.start();

        }

    }



    public void setRepeat(AudioRepeatMode repeatMode) {

        this.repeat = repeatMode;

        this.saveMusicSettings();

    }



    public AudioRepeatMode getRepeat() {

        return this.repeat;

    }



    public void processVideoThumbnail(YoutubeVideoData videoData) {
        String coverKey = buildCoverKey(videoData);
        int generation = this.coverGeneration.incrementAndGet();
        this.requestedCoverKey = coverKey;
        this.requestedCoverGeneration = generation;
        this.processVideoThumbnail(videoData, coverKey, generation);
    }

    private void processVideoThumbnail(YoutubeVideoData videoData, String coverKey, int generation) {
        try {
            if (videoData == null) {
                this.processing = false;
                return;
            }

            String title = videoData.title;
            ProcessedCoverImages images = processedCoverCacheGet(coverKey);
            if (images == null) {
                BufferedImage buffImage = readCoverImage(videoData.fullUrl);
                if (buffImage == null) {
                    buffImage = createDefaultCoverImage();
                }

                BufferedImage normalizedCover = normalizeCoverForSampling(buffImage, title);
                BufferedImage workingCover = ImageUtil.resizeCover(normalizedCover, COVER_PROCESS_SIZE);
                if (workingCover == null) {
                    workingCover = createDefaultCoverImage();
                }

                BufferedImage blurred = ImageUtil.applyBlur(workingCover, 15);
                if (blurred == null) {
                    blurred = workingCover;
                }

                BufferedImage thumbSub = createBottomStripSample(blurred);
                BufferedImage sampledCover = ImageUtil.resizeCover(
                        workingCover, COVER_NOTIFICATION_SIZE, COVER_NOTIFICATION_SIZE);
                if (sampledCover == null) {
                    sampledCover = ImageUtil.resizeCover(
                            createDefaultCoverImage(), COVER_NOTIFICATION_SIZE, COVER_NOTIFICATION_SIZE);
                }

                int extractedAccent = extractDominantCoverColor(workingCover);
                images = new ProcessedCoverImages(
                        ensureSafeTexture(thumbSub),
                        ensureSafeTexture(sampledCover),
                        extractedAccent);
                processedCoverCachePut(coverKey, images);
            }

            // Async guard: do not let stale worker results override a newer song's artwork/color.
            if (!coverKey.equals(this.requestedCoverKey) || generation != this.requestedCoverGeneration) {
                this.processing = false;
                return;
            }

            // Store results for the render thread to pick up (no GL calls here!)
            this.pendingProcessedCover = new ProcessedCoverResult(title, coverKey, generation, images);
        } catch (Exception var5) {
            var5.printStackTrace();
            this.processing = false;
        }
    }



    public void setPlaying(boolean playing) {
        if (!playing && this.playing) {
            this.lastPlayingTimestampMs = System.currentTimeMillis();
        }
        if (!playing && this.sourceDataLine != null) {
            this.sourceDataLine.flush();
        }
        this.playing = playing;
    }



    public void setVolume(int var1) {

        this.volume = var1;

        this.saveMusicSettings();

    }



    public void setSpectrum(boolean var1) {

        this.spectrum = var1;

        this.saveMusicSettings();

    }



    public boolean isSpectrum() {

        return this.spectrum;

    }



    public int getVolume() {

        return this.volume;

    }



    public void playPreviousSong() {

        if (this.videoManager != null) {

            this.seekNotificationSuppressionKey = null;

            this.currentVideoIndex = this.currentVideoIndex2 - 1;

            this.totalDuration = 0L;

            this.field32170 = 0.0;

            this.initializeAudioPlayback();

        }

    }



    public void playNextSong() {

        if (this.videoManager != null) {

            this.seekNotificationSuppressionKey = null;

            this.currentVideoIndex = this.currentVideoIndex2 + 1;

            this.totalDuration = 0L;

            this.field32170 = 0.0;

            this.initializeAudioPlayback();

        }

    }



    public void playSong(Thumbnails vidManager, YoutubeVideoData videoData) {

        this.seekNotificationSuppressionKey = null;

        if (vidManager == null) {

            vidManager = new Thumbnails("temp", "temp", YoutubeContentType.PLAYLIST);

            vidManager.videoList.add(videoData);

        }



        this.videoManager = vidManager;

        this.playing = true;

        this.totalDuration = 0L;

        this.field32170 = 0.0;



        for (int i = 0; i < vidManager.videoList.size(); i++) {

            if (vidManager.videoList.get(i) == videoData) {

                this.currentVideoIndex = i;

            }

        }



        this.initializeAudioPlayback();

    }



    public boolean isPlayingSong() {

        return this.playing;

    }



    public long getDuration() {

        return this.totalDuration;

    }



    public double method24322() {

        return this.field32170;

    }



    public URL resolveAudioStream(URL songURL) {

        if (songURL.getProtocol().equals("file")) {

            return songURL;

        }

        // 对于网易云音乐等 HTTP/HTTPS URL 直接返回

        if (songURL.getProtocol().equals("http") || songURL.getProtocol().equals("https")) {

            return songURL;

        }

        System.out.println("[MusicManager] Unsupported URL protocol: " + songURL.getProtocol());

        return null;

    }



    public String getSongTitle() {

        return this.songTitle;

    }



    public Texture getSongThumbnail() {

        return this.songThumbnail;

    }



    /**
     * 异步从 QQ 音乐获取 QRC 逐词歌词，成功则覆盖 currentYrcLyrics 与 currentLyrics。
     *
     * <p>在独立线程中执行（搜索 + 取词 + 解密均为网络/CPU 操作，不能阻塞播放线程）。
     * 用 {@link #lyricsGeneration} 代际号防止切歌后旧结果错误覆盖新歌歌词。
     * QQ 匹配失败或解密失败时不改动现有歌词（保留网易云 LRC 兜底）。
     *
     * @param videoData 当前网易云在播歌曲
     */
    private void fetchQqQrcAsync(final YoutubeVideoData videoData) {
        if (videoData == null) {
            return;
        }
        final int myGeneration = this.lyricsGeneration.get();
        final long durationMs = videoData.neteaseDurationMs;

        Thread worker = new Thread(() -> {
            try {
                // videoData.title 形如 "歌手 - 歌名"；拆出歌名/歌手用于搜索与匹配
                TrackTitleParts parts = parseTrackTitle(videoData.title);
                String name = parts.title;
                String artist = parts.artist;
                String keyword = (name + " " + artist).trim();

                List<QQMusicApi.QQTrack> candidates = QQMusicApi.search(keyword, 10);
                if (candidates.isEmpty()) {
                    return;
                }

                QQMusicMatcher.MatchResult match =
                        QQMusicMatcher.match(candidates, name, artist, durationMs);
                if (match == null) {
                    System.out.println("[MusicManager] QQ QRC: no confident match for \""
                            + keyword + "\"");
                    return;
                }

                QQMusicApi.QQLyricsResult qqBundle = QQMusicApi.fetchLyricsBundle(match.track.songId);
                if (qqBundle == null || !qqBundle.hasQrc()) {
                    return; // 无逐词 QRC，保留网易云 LRC
                }

                List<YrcParser.YrcLine> yrc = qqBundle.yrcLines;
                if (yrc == null || yrc.isEmpty()) {
                    return;
                }

                // 代际检查：切歌后旧结果作废
                if (myGeneration != this.lyricsGeneration.get()) {
                    return;
                }

                List<LrcParser.LyricLine> lines = qqBundle.lines;
                if (lines == null || lines.isEmpty()) {
                    lines = new ArrayList<>();
                    for (YrcParser.YrcLine yl : yrc) {
                        lines.add(new LrcParser.LyricLine(yl.startTime, yl.content));
                    }
                }

                // 若 QQ 侧缺失翻译而之前网易云 LRC 已有翻译，将网易云翻译合并过来
                boolean qqHasTrans = false;
                for (LrcParser.LyricLine l : lines) {
                    if (l.hasTranslation()) {
                        qqHasTrans = true;
                        break;
                    }
                }
                List<LrcParser.LyricLine> existing = this.currentLyrics;
                if (!qqHasTrans && existing != null && !existing.isEmpty()) {
                    List<LrcParser.LyricLine> fallbackTrans = new ArrayList<>();
                    for (LrcParser.LyricLine oldLine : existing) {
                        if (oldLine != null && oldLine.hasTranslation()) {
                            fallbackTrans.add(new LrcParser.LyricLine(oldLine.timestamp, oldLine.getTranslationText()));
                        }
                    }
                    if (!fallbackTrans.isEmpty()) {
                        LrcParser.mergeTranslations(lines, fallbackTrans);
                    }
                }

                this.currentYrcLyrics = Collections.unmodifiableList(yrc);
                this.currentLyrics = Collections.unmodifiableList(lines);
                System.out.println("[MusicManager] Loaded QQ QRC lyrics for \"" + keyword
                        + "\" via mid=" + match.track.songMid
                        + " (score=" + String.format("%.2f", match.score)
                        + ", " + yrc.size() + " lines)");
            } catch (Exception e) {
                System.err.println("[MusicManager] QQ QRC fetch failed: " + e.getMessage());
            }
        }, "QQMusicQrcFetcher");
        worker.setDaemon(true);
        worker.start();
    }



    public LrcParser.LyricLine getCurrentLyricLine() {
        List<LrcParser.LyricLine> lines = this.currentLyrics;
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        long current = this.currentPositionMs;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).timestamp > current) {
                return i > 0 ? lines.get(i - 1) : null;
            }
        }
        return lines.get(lines.size() - 1);
    }

    public LrcParser.LyricLine getNextLyricLine() {
        List<LrcParser.LyricLine> lines = this.currentLyrics;
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        long current = this.currentPositionMs;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).timestamp > current) {
                return i > 0 ? lines.get(i) : null;
            }
        }
        return null;
    }

    public String getCurrentLyric() {
        LrcParser.LyricLine line = this.getCurrentLyricLine();
        return line != null && line.content != null ? line.content : "";
    }

    public float getLyricProgress() {
        List<LrcParser.LyricLine> lines = this.currentLyrics;
        if (lines == null || lines.isEmpty())
            return 0.0f;

        long current = this.currentPositionMs;

        // ===== 计算原始目标进度 =====
        float rawProgress = 0.0f;

        for (int i = 0; i < lines.size(); i++) {

            if (lines.get(i).timestamp > current) {

                if (i > 0) {

                    long start = lines.get(i - 1).timestamp;

                    long end = lines.get(i).timestamp;

                    // 压缩时间轴：高亮在下一行开始前 500ms 就填满，
                    // 让高亮比读词快 0.5 秒，但行选择仍用真实时间避免倒退
                    long fillSpan = end - start - 500L;
                    if (fillSpan <= 0L) fillSpan = end - start; // 间隔太短时不压缩

                    rawProgress = (float) (current - start) / (float) fillSpan;

                    rawProgress = Math.max(0.0f, Math.min(1.0f, rawProgress));

                }

                break;

            }

            if (i == lines.size() - 1) rawProgress = 1.0f;

        }

        // ===== 插值动画 =====
        // 歌词切换时重置平滑进度，避免从上一行的尾部滑到新行的头部
        String currentText = this.getCurrentLyric();
        if (!currentText.equals(lastLyricText)) {
            lastLyricText = currentText;
            smoothedLyricProgress = 0.0f;
        }

        // 帧率无关的指数平滑：每帧向目标值靠近，speed 越大越跟手
        long now = System.currentTimeMillis();
        if (lastProgressUpdateTime == 0L) lastProgressUpdateTime = now;
        long deltaMs = Math.min(now - lastProgressUpdateTime, 100L);
        lastProgressUpdateTime = now;

        float speed = 12.0f;
        float alpha = 1.0f - (float) Math.exp(-speed * deltaMs / 1000.0f);
        smoothedLyricProgress += (rawProgress - smoothedLyricProgress) * alpha;

        // 指数平滑渐近趋近目标但永远差一点，差值足够小时直接 snap 到目标
        if (Math.abs(rawProgress - smoothedLyricProgress) < 0.005f) {
            smoothedLyricProgress = rawProgress;
        }

        return smoothedLyricProgress;

    }



    // ==================== 逐词（YRC/QRC）高亮 ====================

    /** 当前是否有可用的逐词歌词数据。 */
    public boolean hasYrcLyrics() {
        List<YrcParser.YrcLine> lines = this.currentYrcLyrics;
        return lines != null && !lines.isEmpty();
    }

    /**
     * 按当前播放时间选中的逐词行。行选择用真实播放时间，
     * 与 {@link #getCurrentLyric()} 的行级选择逻辑保持一致，避免高亮与文本错位。
     *
     * @return 当前逐词行，无数据时返回 null
     */
    public YrcParser.YrcLine getCurrentYrcLine() {
        List<YrcParser.YrcLine> lines = this.currentYrcLyrics;
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        long current = this.currentPositionMs;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startTime > current) {
                return i > 0 ? lines.get(i - 1) : lines.get(0);
            }
        }
        return lines.get(lines.size() - 1);
    }

    /**
     * 计算当前逐词行的高亮进度：已完整唱过的词数 + 当前词内部的插值比例，
     * 得到一个 [0, wordCount] 的浮点"已高亮词数"。渲染层据此累加对应词的
     * 文本宽度来精确定位高亮边界，从而实现真正的逐字对准（而非整行匀速）。
     *
     * <p>返回值经过帧率无关的指数平滑，避免逐词跳变。行切换时重置平滑状态。
     *
     * @return 已高亮的"词数"（含小数），无逐词数据返回 -1
     */
    public float getYrcHighlightChars() {
        return getYrcHighlightCharsForLine(getCurrentYrcLine());
    }

    public float getYrcHighlightCharsForLine(YrcParser.YrcLine line) {
        if (line == null || line.words == null || line.words.isEmpty()) {
            return -1.0f;
        }

        long current = this.currentPositionMs;
        List<YrcParser.YrcWord> words = line.words;

        // ===== 计算原始目标：已高亮词数 =====
        float rawChars;
        long lineEnd = line.words.get(words.size() - 1).start
                + line.words.get(words.size() - 1).duration;
        if (current >= lineEnd) {
            rawChars = words.size();
        } else if (current < words.get(0).start) {
            rawChars = 0.0f;
        } else {
            rawChars = words.size();
            for (int i = 0; i < words.size(); i++) {
                YrcParser.YrcWord w = words.get(i);
                if (current < w.start) {
                    // 落在上一个词结束与本词开始之间的空隙：停在已完成词数上
                    rawChars = i;
                    break;
                }
                long wordEnd = w.start + w.duration;
                if (current < wordEnd) {
                    // 落在本词内部：i 个完整词 + 本词内部插值
                    float frac = w.duration > 0
                            ? (float) (current - w.start) / (float) w.duration
                            : 1.0f;
                    rawChars = i + Math.max(0.0f, Math.min(1.0f, frac));
                    break;
                }
            }
        }

        // ===== 行切换重置平滑，避免从上一行尾部滑到新行头部 =====
        if (!line.content.equals(lastYrcLineText)) {
            lastYrcLineText = line.content;
            smoothedYrcChars = rawChars;
        }

        // ===== 帧率无关的指数平滑 =====
        long now = System.currentTimeMillis();
        if (lastYrcUpdateTime == 0L) lastYrcUpdateTime = now;
        long deltaMs = Math.min(now - lastYrcUpdateTime, 100L);
        lastYrcUpdateTime = now;

        float speed = 14.0f;
        float alpha = 1.0f - (float) Math.exp(-speed * deltaMs / 1000.0f);
        smoothedYrcChars += (rawChars - smoothedYrcChars) * alpha;
        if (Math.abs(rawChars - smoothedYrcChars) < 0.01f) {
            smoothedYrcChars = rawChars;
        }

        return smoothedYrcChars;
    }



    public Texture getNotificationImage() {

        return this.notificationImage;

    }



    public int getDurationInt() {

        return (int) this.duration;

    }



    private void adjustAudioVolume(SourceDataLine var1, int var2) {

        try {

            FloatControl var5 = (FloatControl) var1.getControl(Type.MASTER_GAIN);

            BooleanControl var6 = (BooleanControl) var1.getControl(javax.sound.sampled.BooleanControl.Type.MUTE);

            if (var2 == 0) {

                var6.setValue(true);

            } else {

                var6.setValue(false);

                var5.setValue((float) (Math.log((double) var2 / 100.0) / Math.log(10.0) * 20.0));

            }

        } catch (Exception ignored) {

        }

    }



    public void setDuration(double duration) {

        double targetDuration = this.duration > 0L

                ? Math.min(Math.max(duration, 0.0), (double) this.duration)

                : Math.max(duration, 0.0);

        this.field32168 = targetDuration;

        this.totalDuration = (long) this.field32168;

        this.currentPositionMs = this.totalDuration * 1000;

        this.field32170 = this.totalDuration;

        this.field32169 = true;

        if (this.videoManager != null

                && this.currentVideoIndex2 >= 0

                && this.currentVideoIndex2 < this.videoManager.videoList.size()) {

            this.currentVideoIndex = this.currentVideoIndex2;

        }

        this.suppressNextNowPlayingForCurrentSong();



        // For MP3: seek by interrupting and restarting with a target frame

        this.mp3SeekTargetSec = this.totalDuration;

        // Keep playing state so seek doesn't pause

        boolean wasPlaying = this.playing;

        this.initializeAudioPlayback();

        if (wasPlaying) {

            this.playing = true;

        }

    }



    /** @deprecated YouTube support removed; kept as stub for compatibility. */

    public boolean doesYTDLPExist() {

        return false;

    }



    /** @deprecated YouTube support removed. */

    public void setupDownloadThread() {

        // No-op: yt-dlp downloads removed

    }



    /** @deprecated YouTube support removed. */

    public void download() {

        // No-op: yt-dlp downloads removed

    }



    /** @deprecated YouTube support removed. */

    public String prepareYtDlpExecutable() {

        return "";

    }



    /** @deprecated YouTube support removed. */

    public boolean hasPython() {

        return false;

    }



    /** @deprecated YouTube support removed. */

    public boolean hasVCRedist() {

        return true;

    }

}
