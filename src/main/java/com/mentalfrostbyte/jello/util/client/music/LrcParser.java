package com.mentalfrostbyte.jello.util.client.music;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LrcParser {
    public static class LyricLine implements Comparable<LyricLine> {
        public long timestamp;
        public String content;
        private String translationText;

        public LyricLine(long timestamp, String content) {
            this.timestamp = timestamp;
            this.content = content;
        }

        public LyricLine(long timestamp, String content, String translationText) {
            this.timestamp = timestamp;
            this.content = content;
            this.translationText = translationText;
        }

        public String getTranslationText() {
            return this.translationText;
        }

        public void setTranslationText(String translationText) {
            this.translationText = translationText;
        }

        public boolean hasTranslation() {
            return this.translationText != null && !this.translationText.trim().isEmpty();
        }

        @Override
        public int compareTo(LyricLine o) {
            return Long.compare(this.timestamp, o.timestamp);
        }
    }

    public static List<LyricLine> parse(File file) {
        List<LyricLine> lyrics = new ArrayList<>();
        if (!file.exists())
            return lyrics;

        try (FileInputStream fis = new FileInputStream(file)) {
            return parse(fis);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return lyrics;
    }

    /**
     * 从 LRC 格式字符串解析歌词（适用于网易云 API 返回的歌词文本）。
     *
     * @param lrcText LRC 格式文本
     * @return 歌词行列表，按时间戳升序
     */
    public static List<LyricLine> parseString(String lrcText) {
        if (lrcText == null || lrcText.isEmpty()) {
            return new ArrayList<>();
        }
        return parse(new java.io.ByteArrayInputStream(lrcText.getBytes(StandardCharsets.UTF_8)));
    }

    public static List<LyricLine> parseLrc(String lrcText) {
        return parseString(lrcText);
    }

    public static List<LyricLine> parse(InputStream inputStream) {
        List<LyricLine> rawLyrics = new ArrayList<>();
        if (inputStream == null)
            return rawLyrics;

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String line;
            Pattern tagPattern = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");
            while ((line = reader.readLine()) != null) {
                Matcher matcher = tagPattern.matcher(line);
                List<Long> timestamps = new ArrayList<>();
                int lastTagEnd = 0;
                while (matcher.find()) {
                    long minutes = Long.parseLong(matcher.group(1));
                    long seconds = Long.parseLong(matcher.group(2));
                    String millisStr = matcher.group(3);
                    long millis = 0L;
                    if (millisStr != null && !millisStr.isEmpty()) {
                        millis = Long.parseLong(millisStr);
                        if (millisStr.length() == 1) {
                            millis *= 100L;
                        } else if (millisStr.length() == 2) {
                            millis *= 10L;
                        }
                    }
                    timestamps.add(minutes * 60000L + seconds * 1000L + millis);
                    lastTagEnd = matcher.end();
                }

                if (!timestamps.isEmpty()) {
                    String content = line.substring(lastTagEnd).trim();
                    if (!content.isEmpty() && !isIgnoredPlaceholder(content)) {
                        for (long ts : timestamps) {
                            rawLyrics.add(new LyricLine(ts, content));
                        }
                    }
                }
            }
            Collections.sort(rawLyrics);
        } catch (Exception e) {
            e.printStackTrace();
        }

        // Collapse consecutive lines sharing the exact same timestamp into bilingual translationText
        List<LyricLine> merged = new ArrayList<>(rawLyrics.size());
        for (LyricLine current : rawLyrics) {
            if (!merged.isEmpty()) {
                LyricLine prev = merged.get(merged.size() - 1);
                if (prev.timestamp == current.timestamp) {
                    if (!current.content.equals(prev.content)) {
                        if (!prev.hasTranslation()) {
                            prev.setTranslationText(current.content);
                        } else if (!prev.getTranslationText().contains(current.content)) {
                            prev.setTranslationText(prev.getTranslationText() + " " + current.content);
                        }
                    }
                    continue;
                }
            }
            merged.add(current);
        }
        return merged;
    }

    /**
     * Merges parsed translation LRC lines into primary lyric lines by closest timestamp.
     * Ignores empty lines and NetEase/QQ "//" instrumental placeholder lines.
     */
    public static void mergeTranslations(List<LyricLine> primaryLines, List<LyricLine> transLines) {
        if (primaryLines == null || primaryLines.isEmpty() || transLines == null || transLines.isEmpty()) {
            return;
        }

        int n = primaryLines.size();
        for (LyricLine trans : transLines) {
            if (trans == null || trans.content == null) {
                continue;
            }
            String text = trans.content.trim();
            if (text.isEmpty() || isIgnoredPlaceholder(text)) {
                continue;
            }

            long ts = trans.timestamp;
            int bestIdx = -1;
            long bestDiff = Long.MAX_VALUE;

            // 1. Prefer closest line by start timestamp within <= 450ms tolerance
            for (int i = 0; i < n; i++) {
                long diff = Math.abs(primaryLines.get(i).timestamp - ts);
                if (diff <= 450L && diff < bestDiff) {
                    bestDiff = diff;
                    bestIdx = i;
                }
            }

            // 2. Fallback: slight timestamp drift inside [line.startTime - 250ms, nextLine.startTime)
            if (bestIdx < 0) {
                for (int i = 0; i < n; i++) {
                    long start = primaryLines.get(i).timestamp;
                    long end = (i + 1 < n) ? primaryLines.get(i + 1).timestamp : (start + 8000L);
                    if (ts >= start - 250L && ts < end && (ts - start) <= 1800L) {
                        bestIdx = i;
                        break;
                    }
                }
            }

            if (bestIdx >= 0) {
                LyricLine target = primaryLines.get(bestIdx);
                if (!text.equals(target.content)) {
                    target.setTranslationText(text);
                }
            }
        }
    }

    public static boolean isIgnoredPlaceholder(String text) {
        if (text == null) {
            return true;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() || "//".equals(trimmed) || "///".equals(trimmed);
    }
}
