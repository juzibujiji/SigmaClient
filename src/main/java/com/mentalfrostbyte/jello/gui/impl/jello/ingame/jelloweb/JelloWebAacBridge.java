package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import net.sourceforge.jaad.aac.Decoder;
import net.sourceforge.jaad.aac.SampleBuffer;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java fragmented-MP4 (ISO-BMFF {@code moov}/{@code esds} + {@code moof}/{@code mdat}) AAC ({@code mp4a.40.2})
 * to WAV-PCM16 decoder powered by the bundled {@link Decoder JAAD AAC decoder}.
 * <p>
 * Open-source JCEF builds ship native hardware/SIMD decoders for AV1 and VP9 video, but omit patented AAC audio
 * decoding—causing Bilibili DASH streams (which pair AV1 video with {@code audio/mp4; codecs="mp4a.40.2"} audio)
 * and MP4 media to fail MSE audio initialization. Bridging MSE audio segments through this in-memory decoder
 * enables crisp stereo audio synchronized with 1080p/4K AV1/VP9 video with zero external binary downloads.
 */
public final class JelloWebAacBridge {

    private static final class StreamSession {
        Decoder decoder;
        int defaultSampleSize = 0;
        long mdhdTimescale = 0L;
        int sampleRate = 48000;
        int channels = 2;

        synchronized String configureFromInitSegment(byte[] initBytes) throws Exception {
            byte[] asc = extractEsdsDecoderSpecificInfo(initBytes);
            long parsedScale = extractMdhdTimescale(initBytes);
            if (parsedScale > 0L) {
                this.mdhdTimescale = parsedScale;
            }
            int[] defaultSizeOut = new int[1];
            extractTrexDefaultSampleSize(initBytes, defaultSizeOut);
            if (defaultSizeOut[0] > 0) {
                this.defaultSampleSize = defaultSizeOut[0];
            }
            if (asc == null || asc.length < 2) {
                // Standard 48kHz Stereo AAC-LC fallback AudioSpecificConfig (0x11, 0x90)
                asc = new byte[]{0x11, (byte) 0x90};
            }
            this.decoder = new Decoder(asc);
            return "OK";
        }

        synchronized String decodeMediaFragmentToWavBase64(byte[] segmentBytes) throws Exception {
            if (this.decoder == null) {
                byte[] inlineAsc = extractEsdsDecoderSpecificInfo(segmentBytes);
                this.decoder = new Decoder(inlineAsc != null && inlineAsc.length >= 2 ? inlineAsc : new byte[]{0x11, (byte) 0x90});
            }

            long inlineScale = extractMdhdTimescale(segmentBytes);
            if (inlineScale > 0L) {
                this.mdhdTimescale = inlineScale;
            }

            List<byte[]> aacFrames = extractFragmentSamples(segmentBytes, this.defaultSampleSize);
            if (aacFrames.isEmpty()) {
                return "";
            }

            SampleBuffer sampleBuffer = new SampleBuffer();
            sampleBuffer.setBigEndian(false);
            ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(aacFrames.size() * 4096);

            int resolvedRate = 0;
            int resolvedChannels = 0;

            for (byte[] frame : aacFrames) {
                if (frame == null || frame.length == 0) {
                    continue;
                }
                try {
                    this.decoder.decodeFrame(frame, sampleBuffer);
                    byte[] pcm = sampleBuffer.getData();
                    if (pcm != null && pcm.length > 0) {
                        if (resolvedRate <= 0 && sampleBuffer.getSampleRate() > 0) {
                            resolvedRate = sampleBuffer.getSampleRate();
                            resolvedChannels = Math.max(1, sampleBuffer.getChannels());
                        }
                        pcmOut.write(pcm);
                    }
                } catch (Throwable ignored) {
                }
            }

            byte[] allPcm = pcmOut.toByteArray();
            if (allPcm.length == 0) {
                return "";
            }
            if (resolvedRate > 0) {
                this.sampleRate = resolvedRate;
            }
            if (resolvedChannels > 0) {
                this.channels = resolvedChannels;
            }

            long effectiveTimescale = this.mdhdTimescale > 0L ? this.mdhdTimescale : (long) this.sampleRate;
            double startTimeSec = extractTfdtMediaTimeSeconds(segmentBytes, effectiveTimescale);
            byte[] wavBytes = wrapPcm16LeAsWav(allPcm, this.sampleRate, this.channels);
            String b64 = Base64.getEncoder().encodeToString(wavBytes);
            return startTimeSec + "|" + b64;
        }
    }

    private static final Map<String, StreamSession> SESSIONS = new ConcurrentHashMap<>();

    private JelloWebAacBridge() {
    }

    public static String handleQuery(String request) {
        if (request == null || !request.startsWith("JELLO_AAC:")) {
            return null;
        }
        try {
            // Format: JELLO_AAC:<OP>:<SESSION_ID>:<BASE64_PAYLOAD>
            int p1 = request.indexOf(':', 10);
            if (p1 < 0) {
                return "";
            }
            String op = request.substring(10, p1);
            int p2 = request.indexOf(':', p1 + 1);
            String sessionId = p2 >= 0 ? request.substring(p1 + 1, p2) : request.substring(p1 + 1);
            String payload = p2 >= 0 ? request.substring(p2 + 1) : "";

            if ("CLOSE".equals(op)) {
                SESSIONS.remove(sessionId);
                return "OK";
            }

            byte[] raw = Base64.getDecoder().decode(payload);
            StreamSession session = SESSIONS.computeIfAbsent(sessionId, k -> new StreamSession());

            if ("INIT".equals(op)) {
                return session.configureFromInitSegment(raw);
            }
            if ("DECODE".equals(op)) {
                // Segment might be a combined init+media or pure media fragment
                if (containsFourCc(raw, 0, raw.length, "moov")) {
                    session.configureFromInitSegment(raw);
                }
                return session.decodeMediaFragmentToWavBase64(raw);
            }
        } catch (Throwable t) {
            return "";
        }
        return "";
    }

    public static void clearAllSessions() {
        SESSIONS.clear();
    }

    private static byte[] wrapPcm16LeAsWav(byte[] pcm16Le, int sampleRate, int channels) {
        int byteRate = sampleRate * channels * 2;
        int blockAlign = channels * 2;
        int dataLen = pcm16Le.length;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        buf.put((byte) 'R').put((byte) 'I').put((byte) 'F').put((byte) 'F');
        buf.putInt(36 + dataLen);
        buf.put((byte) 'W').put((byte) 'A').put((byte) 'V').put((byte) 'E');
        buf.put((byte) 'f').put((byte) 'm').put((byte) 't').put((byte) ' ');
        buf.putInt(16);
        buf.putShort((short) 1); // PCM
        buf.putShort((short) channels);
        buf.putInt(sampleRate);
        buf.putInt(byteRate);
        buf.putShort((short) blockAlign);
        buf.putShort((short) 16);
        buf.put((byte) 'd').put((byte) 'a').put((byte) 't').put((byte) 'a');
        buf.putInt(dataLen);
        buf.put(pcm16Le);
        return buf.array();
    }

    // =========================================================================
    // Minimal Zero-Copy ISO-BMFF (fMP4) Box Parsers
    // =========================================================================

    private static boolean containsFourCc(byte[] b, int start, int end, String fourCc) {
        return findBox(b, start, end, fourCc) != null;
    }

    private static int[] findBox(byte[] b, int start, int end, String targetType) {
        int pos = Math.max(0, start);
        int lim = Math.min(b.length, end);
        while (pos + 8 <= lim) {
            long size = readU32(b, pos);
            String type = readFourCc(b, pos + 4);
            int headerLen = 8;
            if (size == 1L) {
                if (pos + 16 > lim) {
                    break;
                }
                size = readU64(b, pos + 8);
                headerLen = 16;
            } else if (size == 0L) {
                size = lim - pos;
            }
            if (size < headerLen || pos + size > lim) {
                break;
            }
            int boxEnd = (int) (pos + size);
            if (targetType.equals(type)) {
                return new int[]{pos + headerLen, boxEnd, pos};
            }
            if (isContainerBox(type)) {
                int childOffset = "mp4a".equals(type) ? (pos + headerLen + 28) : ("stsd".equals(type) ? (pos + headerLen + 8) : (pos + headerLen));
                if (childOffset < boxEnd) {
                    int[] nested = findBox(b, childOffset, boxEnd, targetType);
                    if (nested != null) {
                        return nested;
                    }
                }
            }
            pos = boxEnd;
        }
        return null;
    }

    private static boolean isContainerBox(String type) {
        return switch (type) {
            case "moov", "trak", "mdia", "minf", "stbl", "stsd", "mp4a", "mvex", "moof", "traf", "edts" -> true;
            default -> false;
        };
    }

    private static byte[] extractEsdsDecoderSpecificInfo(byte[] b) {
        int[] esds = findBox(b, 0, b.length, "esds");
        if (esds == null) {
            return null;
        }
        int p = esds[0] + 4; // skip FullBox version + flags
        int end = esds[1];
        while (p + 2 <= end) {
            int tag = b[p++] & 0xFF;
            int len = 0;
            for (int i = 0; i < 4 && p < end; i++) {
                int c = b[p++] & 0xFF;
                len = (len << 7) | (c & 0x7F);
                if ((c & 0x80) == 0) {
                    break;
                }
            }
            if (tag == 0x03) {
                // ES_Descriptor: skip ES_ID (2) + flags (1) (+ optional dependsOn/URL/OCR)
                if (p + 3 > end) {
                    break;
                }
                int flags = b[p + 2] & 0xFF;
                p += 3;
                if ((flags & 0x80) != 0) p += 2;
                if ((flags & 0x40) != 0 && p < end) {
                    int urlLen = b[p] & 0xFF;
                    p += 1 + urlLen;
                }
                if ((flags & 0x20) != 0) p += 2;
            } else if (tag == 0x04) {
                // DecoderConfigDescriptor: skip objectTypeIndication(1) + streamType(1) + bufferSizeDB(3) + maxBitrate(4) + avgBitrate(4) = 13 bytes
                p += 13;
            } else if (tag == 0x05) {
                // DecoderSpecificInfo (AudioSpecificConfig!)
                if (len > 0 && p + len <= end) {
                    byte[] asc = new byte[len];
                    System.arraycopy(b, p, asc, 0, len);
                    return asc;
                }
                break;
            } else {
                p += len;
            }
        }
        return null;
    }

    private static void extractTrexDefaultSampleSize(byte[] b, int[] outSize) {
        int[] trex = findBox(b, 0, b.length, "trex");
        if (trex != null && trex[0] + 20 <= trex[1]) {
            // version/flags(4) + track_ID(4) + default_sample_description_index(4) + default_sample_duration(4) + default_sample_size(4)
            outSize[0] = (int) readU32(b, trex[0] + 16);
        }
    }

    private static long extractMdhdTimescale(byte[] b) {
        int[] mdhd = findBox(b, 0, b.length, "mdhd");
        if (mdhd != null && mdhd[0] + 16 <= mdhd[1]) {
            int ver = b[mdhd[0]] & 0xFF;
            if (ver == 1 && mdhd[0] + 24 <= mdhd[1]) {
                return Math.max(1L, readU32(b, mdhd[0] + 20));
            }
            return Math.max(1L, readU32(b, mdhd[0] + 12));
        }
        return 0L;
    }

    private static double extractTfdtMediaTimeSeconds(byte[] b, long timescale) {
        long safeScale = Math.max(1L, timescale);
        int[] tfdt = findBox(b, 0, b.length, "tfdt");
        if (tfdt != null && tfdt[0] + 8 <= tfdt[1]) {
            int ver = b[tfdt[0]] & 0xFF;
            long decodeTime = (ver == 1 && tfdt[0] + 12 <= tfdt[1])
                    ? readU64(b, tfdt[0] + 4)
                    : readU32(b, tfdt[0] + 4);
            return (double) decodeTime / (double) safeScale;
        }
        return -1.0;
    }

    private static List<byte[]> extractFragmentSamples(byte[] b, int trexDefaultSampleSize) {
        List<byte[]> frames = new ArrayList<>();
        int pos = 0;
        int lim = b.length;

        while (pos + 8 <= lim) {
            long boxSize = readU32(b, pos);
            String type = readFourCc(b, pos + 4);
            int hdr = 8;
            if (boxSize == 1L && pos + 16 <= lim) {
                boxSize = readU64(b, pos + 8);
                hdr = 16;
            } else if (boxSize == 0L) {
                boxSize = lim - pos;
            }
            if (boxSize < hdr || pos + boxSize > lim) {
                break;
            }
            int boxEnd = (int) (pos + boxSize);

            if ("moof".equals(type)) {
                int moofStart = pos;
                int[] tfhd = findBox(b, pos + hdr, boxEnd, "tfhd");
                int defaultSampleSize = trexDefaultSampleSize;
                long baseDataOffset = moofStart;

                if (tfhd != null && tfhd[0] + 8 <= tfhd[1]) {
                    int tfhdFlags = ((b[tfhd[0] + 1] & 0xFF) << 16) | ((b[tfhd[0] + 2] & 0xFF) << 8) | (b[tfhd[0] + 3] & 0xFF);
                    int tp = tfhd[0] + 8; // version/flags(4) + track_ID(4)
                    if ((tfhdFlags & 0x000001) != 0 && tp + 8 <= tfhd[1]) {
                        baseDataOffset = readU64(b, tp);
                        tp += 8;
                    }
                    if ((tfhdFlags & 0x000002) != 0) tp += 4;
                    if ((tfhdFlags & 0x000008) != 0) tp += 4;
                    if ((tfhdFlags & 0x000010) != 0 && tp + 4 <= tfhd[1]) {
                        defaultSampleSize = (int) readU32(b, tp);
                    }
                }

                // Iterate all trun boxes inside traf
                int[] traf = findBox(b, pos + hdr, boxEnd, "traf");
                if (traf != null) {
                    int cPos = traf[0];
                    int mdatFallbackPayStart = -1;
                    if (boxEnd + 8 <= lim && "mdat".equals(readFourCc(b, boxEnd + 4))) {
                        mdatFallbackPayStart = boxEnd + 8;
                    }
                    while (cPos + 8 <= traf[1]) {
                        long cSize = readU32(b, cPos);
                        String cType = readFourCc(b, cPos + 4);
                        if (cSize < 8 || cPos + cSize > traf[1]) {
                            break;
                        }
                        if ("trun".equals(cType)) {
                            parseTrunSamples(b, cPos + 8, (int) (cPos + cSize), baseDataOffset, defaultSampleSize, mdatFallbackPayStart, frames);
                        }
                        cPos += (int) cSize;
                    }
                }
            }
            pos = boxEnd;
        }
        return frames;
    }

    private static void parseTrunSamples(byte[] b, int trunBody, int trunEnd,
                                         long baseDataOffset, int defaultSampleSize,
                                         int mdatFallbackStart, List<byte[]> outFrames) {
        if (trunBody + 8 > trunEnd) {
            return;
        }
        int flags = ((b[trunBody + 1] & 0xFF) << 16) | ((b[trunBody + 2] & 0xFF) << 8) | (b[trunBody + 3] & 0xFF);
        int sampleCount = (int) readU32(b, trunBody + 4);
        if (sampleCount <= 0 || sampleCount > 50_000) {
            return;
        }
        int p = trunBody + 8;
        int dataOffset = -1;
        if ((flags & 0x000001) != 0 && p + 4 <= trunEnd) {
            int signedOffset = (int) readU32(b, p);
            dataOffset = (int) (baseDataOffset + signedOffset);
            p += 4;
        }
        if ((flags & 0x000004) != 0) {
            p += 4; // first_sample_flags
        }

        boolean hasDuration = (flags & 0x000100) != 0;
        boolean hasSize = (flags & 0x000200) != 0;
        boolean hasFlags = (flags & 0x000400) != 0;
        boolean hasCto = (flags & 0x000800) != 0;

        int cursor = (dataOffset >= 0 && dataOffset < b.length) ? dataOffset : mdatFallbackStart;
        if (cursor < 0 || cursor >= b.length) {
            return;
        }

        for (int i = 0; i < sampleCount; i++) {
            if (hasDuration) p += 4;
            int sampleSize = defaultSampleSize;
            if (hasSize && p + 4 <= trunEnd) {
                sampleSize = (int) readU32(b, p);
                p += 4;
            }
            if (hasFlags) p += 4;
            if (hasCto) p += 4;

            if (sampleSize > 0 && cursor >= 0 && cursor + sampleSize <= b.length) {
                byte[] sample = new byte[sampleSize];
                System.arraycopy(b, cursor, sample, 0, sampleSize);
                outFrames.add(sample);
                cursor += sampleSize;
            } else {
                break;
            }
        }
    }

    private static long readU32(byte[] b, int off) {
        return ((long) (b[off] & 0xFF) << 24)
                | ((long) (b[off + 1] & 0xFF) << 16)
                | ((long) (b[off + 2] & 0xFF) << 8)
                | ((long) (b[off + 3] & 0xFF));
    }

    private static long readU64(byte[] b, int off) {
        return (readU32(b, off) << 32) | (readU32(b, off + 4) & 0xFFFFFFFFL);
    }

    private static String readFourCc(byte[] b, int off) {
        return new String(b, off, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
    }
}
