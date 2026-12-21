package com.otrong.carcontrol.phone;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-integer 12x16 glyph recognizer and ink-digest computer for official widgets
 * (such as Hongqi Smart Link 6.1.01) that rasterize custom-font telemetry and timestamps
 * into transparent {@link Bitmap}s inside {@link android.widget.ImageView}s.
 */
final class BitmapTextReader {
    static final int MAX_WIDTH = 1200;
    static final int MAX_HEIGHT = 320;

    private static final Pattern VALID_SIMPLE = Pattern.compile("^(?:--|[0-9]{1,6}(?:%|km)?|km|%)$");
    private static final Pattern CLOCK_ONLY = Pattern.compile("^\\d{1,2}:\\d{2}(?::\\d{2})?$");
    private static final Pattern TRAILING_CLOCK = Pattern.compile("(\\d{1,2}:\\d{2}(?::\\d{2})?)$");

    record Inspection(String text, long inkDigest) {
        static final Inspection EMPTY = new Inspection("", 0L);
    }

    private record GlyphTemplate(char ch, long w0, long w1, long w2, float ar, int segs) {}
    private record SampledGlyph(long w0, long w1, long w2, float ar, int segs) {}
    private record MatchCandidate(char ch, float score) {}
    private record Token(char ch, int x0, int x1) {}

    private static final GlyphTemplate[] TEMPLATES = buildTemplates();

    private BitmapTextReader() {}

    static Inspection inspect(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return Inspection.EMPTY;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w < 4 || h < 2 || w > MAX_WIDTH || h > MAX_HEIGHT) return Inspection.EMPTY;
        Bitmap readable = bitmap;
        Bitmap converted = null;
        if (bitmap.getConfig() == Bitmap.Config.HARDWARE) {
            converted = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (converted == null) return Inspection.EMPTY;
            readable = converted;
        }
        try {
            int[] pixels = new int[w * h];
            readable.getPixels(pixels, 0, w, 0, 0, w, h);
            return inspect(pixels, w, h);
        } catch (RuntimeException ignored) {
            return Inspection.EMPTY;
        } finally {
            if (converted != null) converted.recycle();
        }
    }

    static String readTelemetryText(Bitmap bitmap) {
        return inspect(bitmap).text();
    }

    static String readTelemetryText(int[] argbPixels, int w, int h) {
        return inspect(argbPixels, w, h).text();
    }

    static long inkDigest(int[] argbPixels, int w, int h) {
        return inspect(argbPixels, w, h).inkDigest();
    }

    static Inspection inspect(int[] argbPixels, int w, int h) {
        boolean[] grid = extractInk(argbPixels, w, h);
        if (grid == null) return Inspection.EMPTY;

        int gy0 = h;
        int gy1 = -1;
        int gx0 = w;
        int gx1 = -1;
        int[] colCounts = new int[w];
        for (int y = 0; y < h; y++) {
            int base = y * w;
            for (int x = 0; x < w; x++) {
                if (grid[base + x]) {
                    if (y < gy0) gy0 = y;
                    if (y > gy1) gy1 = y;
                    if (x < gx0) gx0 = x;
                    if (x > gx1) gx1 = x;
                    colCounts[x]++;
                }
            }
        }
        if (gy1 < gy0 || gx1 < gx0) return Inspection.EMPTY;

        long digest = computeInkDigest(grid, w, gx0, gx1, gy0, gy1);
        String text = decodeTelemetry(grid, w, h, gy0, gy1, colCounts);
        return new Inspection(text, digest);
    }

    private static long computeInkDigest(boolean[] grid, int w, int x0, int x1, int y0, int y1) {
        long hash = 0xcbf29ce484222325L;
        hash = (hash ^ (x1 - x0 + 1)) * 0x100000001b3L;
        hash = (hash ^ (y1 - y0 + 1)) * 0x100000001b3L;
        long acc = 0L;
        int bits = 0;
        for (int y = y0; y <= y1; y++) {
            int base = y * w;
            for (int x = x0; x <= x1; x++) {
                acc = (acc << 1) | (grid[base + x] ? 1L : 0L);
                if (++bits == 64) {
                    hash = (hash ^ acc) * 0x100000001b3L;
                    acc = 0L;
                    bits = 0;
                }
            }
        }
        if (bits > 0) {
            hash = (hash ^ acc) * 0x100000001b3L;
        }
        return hash == 0L ? 1L : hash;
    }

    private static boolean[] extractInk(int[] argbPixels, int w, int h) {
        if (argbPixels == null || w <= 1 || h <= 1 || argbPixels.length < w * h) return null;
        int bc = 0;
        long sumA = 0;
        long sumR = 0;
        long sumG = 0;
        long sumB = 0;
        for (int x = 0; x < w; x++) {
            int cTop = argbPixels[x];
            sumA += (cTop >>> 24) & 0xff;
            sumR += (cTop >>> 16) & 0xff;
            sumG += (cTop >>> 8) & 0xff;
            sumB += cTop & 0xff;
            bc++;
            if (h > 1) {
                int cBot = argbPixels[(h - 1) * w + x];
                sumA += (cBot >>> 24) & 0xff;
                sumR += (cBot >>> 16) & 0xff;
                sumG += (cBot >>> 8) & 0xff;
                sumB += cBot & 0xff;
                bc++;
            }
        }
        for (int y = 1; y < h - 1; y++) {
            int cLeft = argbPixels[y * w];
            sumA += (cLeft >>> 24) & 0xff;
            sumR += (cLeft >>> 16) & 0xff;
            sumG += (cLeft >>> 8) & 0xff;
            sumB += cLeft & 0xff;
            bc++;
            int cRight = argbPixels[y * w + (w - 1)];
            sumA += (cRight >>> 24) & 0xff;
            sumR += (cRight >>> 16) & 0xff;
            sumG += (cRight >>> 8) & 0xff;
            sumB += cRight & 0xff;
            bc++;
        }
        int denom = Math.max(1, bc);
        int avgA = (int) (sumA / denom);
        int total = w * h;
        boolean[] grid = new boolean[total];
        int inkCount = 0;
        if (avgA < 64) {
            int maxA = 0;
            for (int i = 0; i < total; i++) {
                int a = (argbPixels[i] >>> 24) & 0xff;
                if (a > maxA) maxA = a;
            }
            if (maxA < 52) return null;
            int thr = Math.max(52, (maxA * 34) / 100);
            for (int i = 0; i < total; i++) {
                if (((argbPixels[i] >>> 24) & 0xff) >= thr) {
                    grid[i] = true;
                    inkCount++;
                }
            }
        } else {
            int bgR = (int) (sumR / denom);
            int bgG = (int) (sumG / denom);
            int bgB = (int) (sumB / denom);
            int maxD = 0;
            for (int i = 0; i < total; i++) {
                int c = argbPixels[i];
                if (((c >>> 24) & 0xff) < 64) continue;
                int d = maxDiff3((c >>> 16) & 0xff, (c >>> 8) & 0xff, c & 0xff, bgR, bgG, bgB);
                if (d > maxD) maxD = d;
            }
            if (maxD < 36) return null;
            int thr = Math.max(36, (maxD * 38) / 100);
            for (int i = 0; i < total; i++) {
                int c = argbPixels[i];
                if (((c >>> 24) & 0xff) >= 64) {
                    int d = maxDiff3((c >>> 16) & 0xff, (c >>> 8) & 0xff, c & 0xff, bgR, bgG, bgB);
                    if (d >= thr) {
                        grid[i] = true;
                        inkCount++;
                    }
                }
            }
        }
        return inkCount > 0 ? grid : null;
    }

    private static int maxDiff3(int r, int g, int b, int bgR, int bgG, int bgB) {
        return Math.max(Math.abs(r - bgR), Math.max(Math.abs(g - bgG), Math.abs(b - bgB)));
    }

    private static SampledGlyph sample12x16(boolean[] grid, int w, int x0, int x1, int y0, int y1) {
        int gw = x1 - x0 + 1;
        int gh = y1 - y0 + 1;
        int segs = 0;
        boolean inRun = false;
        for (int y = y0; y <= y1; y++) {
            int base = y * w;
            boolean has = false;
            for (int x = x0; x <= x1; x++) {
                if (grid[base + x]) {
                    has = true;
                    break;
                }
            }
            if (has && !inRun) {
                segs++;
                inRun = true;
            } else if (!has) {
                inRun = false;
            }
        }
        long w0 = 0L;
        long w1 = 0L;
        long w2 = 0L;
        for (int gy = 0; gy < 16; gy++) {
            int sy0 = Math.max(y0, Math.min(y1, y0 + (gy * gh) / 16));
            int sy1 = Math.max(sy0, Math.min(y1, y0 + ((gy + 1) * gh - 1) / 16));
            for (int gx = 0; gx < 12; gx++) {
                int sx0 = Math.max(x0, Math.min(x1, x0 + (gx * gw) / 12));
                int sx1 = Math.max(sx0, Math.min(x1, x0 + ((gx + 1) * gw - 1) / 12));
                int ink = 0;
                int tot = 0;
                for (int yy = sy0; yy <= sy1; yy++) {
                    int base = yy * w;
                    for (int xx = sx0; xx <= sx1; xx++) {
                        tot++;
                        if (grid[base + xx]) ink++;
                    }
                }
                if (ink * 2 >= tot) {
                    int bit = gy * 12 + gx;
                    if (bit < 64) w0 |= (1L << bit);
                    else if (bit < 128) w1 |= (1L << (bit - 64));
                    else w2 |= (1L << (bit - 128));
                }
            }
        }
        return new SampledGlyph(w0, w1, w2, gw / (float) Math.max(1, gh), segs);
    }

    private static MatchCandidate matchBox(boolean[] grid, int w, int lineH, boolean pureDashLine,
                                           int x0, int x1, int y0, int y1) {
        int gw = x1 - x0 + 1;
        int gh = y1 - y0 + 1;
        if (gw < 1 || gh < 1) return null;
        SampledGlyph sampled = sample12x16(grid, w, x0, x1, y0, y1);
        if (pureDashLine) {
            return sampled.segs() == 1 && sampled.ar() >= 1.65f && gw >= 3
                    ? new MatchCandidate('-', 0.0f) : null;
        }
        if (sampled.segs() > 2) return null;
        float relH = gh / (float) Math.max(1, lineH);
        if (sampled.segs() == 1 && sampled.ar() >= 1.65f && gw >= 3 && relH <= 0.36f) {
            return new MatchCandidate('-', 4.0f);
        }
        if (gh < 2 || relH < 0.38f) return null;

        char bestCh = 0;
        float bestScore = 999.0f;
        for (GlyphTemplate t : TEMPLATES) {
            if (t.ch() == ':') {
                if (sampled.segs() != 2 || sampled.ar() > 0.62f) continue;
            } else if (sampled.segs() == 2 && t.ch() != '%') {
                if (t.segs() != 2) continue;
            }
            float arDiff = Math.abs(sampled.ar() - t.ar());
            if (arDiff > Math.max(0.28f, t.ar() * 0.35f)) continue;
            int hd = Long.bitCount(t.w0() ^ sampled.w0())
                    + Long.bitCount(t.w1() ^ sampled.w1())
                    + Long.bitCount(t.w2() ^ sampled.w2());
            float score = hd + arDiff * 30.0f + Math.abs(sampled.segs() - t.segs()) * 20.0f;
            if (score < bestScore) {
                bestScore = score;
                bestCh = t.ch();
            }
        }
        float limit = bestCh == 'm' ? 26.0f : 35.0f;
        return bestCh != 0 && bestScore <= limit ? new MatchCandidate(bestCh, bestScore) : null;
    }

    private static String decodeTelemetry(boolean[] grid, int w, int h, int gy0, int gy1, int[] colCounts) {
        int lineH = gy1 - gy0 + 1;
        List<int[]> runs = new ArrayList<>();
        int x = 0;
        while (x < w) {
            if (colCounts[x] == 0) {
                x++;
                continue;
            }
            int x0 = x;
            while (x + 1 < w && colCounts[x + 1] > 0) x++;
            runs.add(new int[]{x0, x});
            x++;
        }
        if (runs.isEmpty()) return "";

        boolean pureDashLine = lineH <= Math.max(5, h / 4) && runs.size() >= 2;
        if (pureDashLine) {
            for (int[] run : runs) {
                if ((run[1] - run[0] + 1) < lineH * 1.6f) {
                    pureDashLine = false;
                    break;
                }
            }
        }

        List<Token> tokens = new ArrayList<>();
        int trailingUnmatched = 0;
        for (int[] run : runs) {
            int x0 = run[0];
            int x1 = run[1];
            int y0 = h;
            int y1 = -1;
            for (int yy = gy0; yy <= gy1; yy++) {
                int base = yy * w;
                for (int xx = x0; xx <= x1; xx++) {
                    if (grid[base + xx]) {
                        if (yy < y0) y0 = yy;
                        if (yy > y1) y1 = yy;
                        break;
                    }
                }
            }
            if (y1 < y0) continue;

            MatchCandidate single = matchBox(grid, w, lineH, pureDashLine, x0, x1, y0, y1);
            int rw = x1 - x0 + 1;
            if (!pureDashLine
                    && (single == null || single.score() > 15.0f || rw >= (int) (lineH * 0.94f))
                    && rw >= Math.max(8, (int) (lineH * 0.72f))) {
                char bestC1 = 0;
                char bestC2 = 0;
                int bestSx = -1;
                float bestPairScore = 999.0f;
                int margin = Math.max(2, rw / 5);
                int maxValleyInk = Math.max(3, (y1 - y0 + 1) / 3);
                for (int sx = x0 + margin; sx <= x1 - margin; sx++) {
                    if (colCounts[sx] > maxValleyInk) continue;
                    int ly0 = h;
                    int ly1 = -1;
                    int ry0 = h;
                    int ry1 = -1;
                    for (int yy = y0; yy <= y1; yy++) {
                        int base = yy * w;
                        for (int xx = x0; xx < sx; xx++) {
                            if (grid[base + xx]) {
                                if (yy < ly0) ly0 = yy;
                                if (yy > ly1) ly1 = yy;
                                break;
                            }
                        }
                        for (int xx = sx; xx <= x1; xx++) {
                            if (grid[base + xx]) {
                                if (yy < ry0) ry0 = yy;
                                if (yy > ry1) ry1 = yy;
                                break;
                            }
                        }
                    }
                    if (ly1 < ly0 || ry1 < ry0) continue;
                    MatchCandidate left = matchBox(grid, w, lineH, false, x0, sx - 1, ly0, ly1);
                    if (left == null) continue;
                    MatchCandidate right = matchBox(grid, w, lineH, false, sx, x1, ry0, ry1);
                    if (right == null) continue;
                    float pairScore = (left.score() + right.score()) * 0.5f + colCounts[sx] * 2.5f;
                    if (pairScore < bestPairScore) {
                        bestPairScore = pairScore;
                        bestC1 = left.ch();
                        bestC2 = right.ch();
                        bestSx = sx;
                    }
                }
                if (bestSx >= 0 && (single == null || bestPairScore + 4.0f < single.score())) {
                    tokens.add(new Token(bestC1, x0, bestSx - 1));
                    tokens.add(new Token(bestC2, bestSx, x1));
                    trailingUnmatched = 0;
                    continue;
                }
            }

            if (single != null) {
                tokens.add(new Token(single.ch(), x0, x1));
                trailingUnmatched = 0;
            } else if (rw >= Math.max(3, lineH / 4)) {
                trailingUnmatched++;
            }
        }

        if (tokens.isEmpty() || trailingUnmatched > 0) return "";
        StringBuilder sb = new StringBuilder(tokens.size());
        for (Token t : tokens) sb.append(t.ch());
        String joined = sb.toString();
        if (joined.indexOf(':') >= 0) {
            return formatDateTimeTokens(tokens, joined);
        }
        return VALID_SIMPLE.matcher(joined).matches() ? joined : "";
    }

    private static String formatDateTimeTokens(List<Token> tokens, String s) {
        int colonIdx = s.indexOf(':');
        if (colonIdx < 0) return s;
        int sepIdx = Math.max(s.lastIndexOf('/', colonIdx), s.lastIndexOf('-', colonIdx));
        if (sepIdx < 0) {
            Matcher m = TRAILING_CLOCK.matcher(s);
            return m.find() ? m.group(1) : "";
        }
        int start = sepIdx;
        while (start > 0) {
            char prev = s.charAt(start - 1);
            if (Character.isDigit(prev) || prev == '/' || prev == '-') start--;
            else break;
        }
        List<Token> sub = tokens.subList(start, tokens.size());
        String subStr = s.substring(start);
        int cPos = subStr.indexOf(':');
        int sPos = Math.max(subStr.lastIndexOf('/', cPos), subStr.lastIndexOf('-', cPos));
        int midLen = cPos - (sPos + 1);
        if (midLen < 2 || midLen > 4) return "";

        int bestSplit = -1;
        int bestGap = Integer.MIN_VALUE;
        for (int dayDigits = 1; dayDigits <= 2; dayDigits++) {
            int hrDigits = midLen - dayDigits;
            if (hrDigits < 1 || hrDigits > 2) continue;
            int splitIdx = sPos + 1 + dayDigits;
            int gap = sub.get(splitIdx).x0() - sub.get(splitIdx - 1).x1();
            if (gap > bestGap) {
                bestGap = gap;
                bestSplit = splitIdx;
            }
        }
        if (bestSplit < 0) return "";
        String datePart = subStr.substring(0, bestSplit);
        String timePart = subStr.substring(bestSplit);
        return CLOCK_ONLY.matcher(timePart).matches() ? datePart + " " + timePart : "";
    }

    private static GlyphTemplate[] buildTemplates() {
        GlyphTemplate[] a = templatesA();
        GlyphTemplate[] b = templatesB();
        GlyphTemplate[] all = new GlyphTemplate[a.length + b.length];
        System.arraycopy(a, 0, all, 0, a.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }

    private static GlyphTemplate[] templatesA() {
        return new GlyphTemplate[]{
            new GlyphTemplate('0', 9081508648592603134L, 567592125344909280L, 9218868437227397246L, 0.8f, 1),
            new GlyphTemplate('1', 1121396307215253488L, -9153549196038536968L, -572096824752408561L, 0.5f, 1),
            new GlyphTemplate('2', 1009084492435945471L, 2242777214809530592L, -65296L, 0.8f, 1),
            new GlyphTemplate('3', 540563931026944254L, 33785778262229116L, 2302464759594807311L, 0.727f, 1),
            new GlyphTemplate('4', -8649024512605812800L, -9210659619717L, 8649022862541193215L, 0.8f, 1),
            new GlyphTemplate('5', 8072491191460952063L, 67571038987484928L, 2302464759737348110L, 0.8f, 1),
            new GlyphTemplate('6', 8072491191460952062L, 572097372620062464L, 9218868437227397246L, 0.8f, 1),
            new GlyphTemplate('7', 540713430261170175L, -1144475330690170760L, 252263166824156928L, 0.8f, 1),
            new GlyphTemplate('8', 9081508614224476158L, 576460750154891232L, 9218868437227397246L, 0.8f, 1),
            new GlyphTemplate('9', 9081508614224476158L, 72004812681383904L, 9221119687016636430L, 0.8f, 1),
            new GlyphTemplate('/', 558582759823511296L, 8649023378172272700L, 67588095918080960L, 0.636f, 1),
            new GlyphTemplate(':', 1152921504606846975L, 0L, -16L, 0.286f, 2),
            new GlyphTemplate('%', -1090682610086513777L, -504667109508186353L, -445965224158625905L, 1.3f, 1),
            new GlyphTemplate('k', -139892032381325297L, 9155802647083585520L, -216226112924086288L, 0.7f, 1),
            new GlyphTemplate('m', 4537358482625525759L, 7189500254368850886L, -4162342252529334724L, 1.714f, 1),
            new GlyphTemplate('0', 9081508648580005984L, 567592125344909280L, 9218868437194367102L, 0.75f, 1),
            new GlyphTemplate('1', 1098865114938867696L, 67570491112489200L, -1148698348912316401L, 0.545f, 1),
            new GlyphTemplate('2', 1009070680345407740L, -54104781130596128L, -267976464L, 0.75f, 1),
            new GlyphTemplate('3', 504526337914958846L, 71925637606537328L, 4608308318690140175L, 0.75f, 1),
            new GlyphTemplate('4', -8651276311882627136L, -40260682187850637L, 8072421956596531199L, 0.818f, 1),
            new GlyphTemplate('5', -2301901328764375042L, 67571570488639007L, 4608308318690144271L, 0.818f, 1),
            new GlyphTemplate('6', -1150950681562056706L, 567594290536513343L, 9218868437194367102L, 0.818f, 1),
            new GlyphTemplate('7', 504667109775638527L, -1144472993691090824L, 270281980559494912L, 0.75f, 1),
            new GlyphTemplate('8', 9081508648580005984L, 1152912702070325216L, 9218868437194367103L, 0.75f, 1),
            new GlyphTemplate('9', 9081474013976328190L, -504455934823757856L, 9218867336876974095L, 0.818f, 1),
            new GlyphTemplate('/', 270347983476755968L, 4037337359744876572L, 31541698123006848L, 0.615f, 1),
            new GlyphTemplate(':', 281474976710655L, 0L, -65536L, 0.25f, 2),
            new GlyphTemplate('%', -1091263431465897569L, -1081137181219553521L, -518044809551098097L, 1.364f, 1),
            new GlyphTemplate('k', 9081227654769700870L, -67569390819751968L, -2274590505941131280L, 0.615f, 1),
            new GlyphTemplate('0', 9081492121550054396L, 567592125344909280L, 4595921770448412798L, 0.857f, 1),
            new GlyphTemplate('1', 1143914305352093664L, -4540737002759274244L, -283796062672454641L, 0.5f, 1),
            new GlyphTemplate('2', 1009052675838306302L, 9097209644506382560L, -267452176L, 0.786f, 1),
            new GlyphTemplate('3', 1081127862016140286L, 71925637607061744L, 9223372036821278734L, 0.786f, 1),
            new GlyphTemplate('4', -8939575974450953344L, -58279552865846217L, 3459609145177538559L, 0.857f, 1),
            new GlyphTemplate('5', -1148698280444559361L, 63067986968444672L, 2288954510611046414L, 0.667f, 1),
            new GlyphTemplate('6', 8072280016492151792L, 572089091923115776L, 2272064362472464510L, 0.8f, 1),
            new GlyphTemplate('7', 540555169306247167L, -2297396835297017800L, 252263184003501824L, 0.857f, 1),
            new GlyphTemplate('8', -1871402909720124420L, 576451948690538105L, 4595922320203702398L, 0.857f, 1),
            new GlyphTemplate('9', -139611588465277960L, 71934435850588128L, 2297960610085527566L, 0.733f, 1),
            new GlyphTemplate('/', 252333550608584192L, 4039589159575339068L, 67569395628245952L, 0.625f, 1),
            new GlyphTemplate('%', -1082256227849080417L, -1081409680519954681L, -445969640511190257L, 1.357f, 1),
            new GlyphTemplate('k', -139892032381325297L, -67570490859859984L, -2238834437199552784L, 0.667f, 1),
            new GlyphTemplate('m', 4351603139938351103L, 7189500254368850886L, -4162342252529334724L, 1.8f, 1),
            new GlyphTemplate('2', 1009070749077469183L, 4557616404522565856L, -267976592L, 0.737f, 1),
            new GlyphTemplate('3', 1081127862070670335L, 71996014943272176L, 4609434218596986895L, 0.737f, 1),
            new GlyphTemplate('4', -8655779912046869632L, -38025937588602753L, 4037336844113805311L, 0.842f, 1),
            new GlyphTemplate('5', -1148698314804297729L, 67571580153233152L, 9223372036838055950L, 0.778f, 1),
            new GlyphTemplate('6', 8072421372480978942L, 567594290536513280L, 9209860138446348414L, 0.737f, 1),
            new GlyphTemplate('8', 9081500952002814972L, 576460750154891232L, -33038210L, 0.737f, 1),
            new GlyphTemplate('9', 9081502051514446846L, 72040001851754464L, 9223372036552843278L, 0.737f, 1),
            new GlyphTemplate('%', -5648893056936972018L, -6848278014210285811L, -1040444791307838707L, 1.263f, 1),
            new GlyphTemplate('k', 9081227654769700871L, 9153549746675615728L, -1117025213976473616L, 0.65f, 1),
            new GlyphTemplate('m', 4537376624567120648L, 7189500254368850886L, -4162342252529334724L, 1.571f, 1),
            new GlyphTemplate('0', 9081473979587215864L, 567592125344909280L, 2270936263509401726L, 0.778f, 1),
            new GlyphTemplate('1', 1085354316056743904L, 67570491112489200L, -1148698348912316401L, 0.48f, 1),
            new GlyphTemplate('2', 1009052675855086591L, 4544105622786670816L, -267976592L, 0.731f, 1),
            new GlyphTemplate('3', 1009070268032742398L, 67562775467458784L, 4609434218580205582L, 0.769f, 1),
            new GlyphTemplate('8', -141898058861387272L, 572089087627362032L, 2272064912463749246L, 0.778f, 1),
            new GlyphTemplate('9', 9081474013967934460L, 71934444440520672L, 4604929518635900942L, 0.769f, 1),
            new GlyphTemplate('/', 252254385770335232L, 4037196621988085820L, 67569390796407680L, 0.621f, 1),
            new GlyphTemplate('%', -5702953844651462386L, -5693104752738410739L, -536041770500175089L, 1.269f, 1),
            new GlyphTemplate('k', 8072421338238709767L, 9153549712349185904L, -1119277288716300432L, 0.667f, 1),
            new GlyphTemplate('m', 4392135536593074077L, 7189500254368850886L, -4162342252529334724L, 1.579f, 1),
            new GlyphTemplate('0', 9081474010209838076L, 567592125344909280L, 2272064912463749246L, 0.771f, 1),
            new GlyphTemplate('2', 1009052673967649791L, 2236006415712780512L, -1097632382864L, 0.765f, 1),
            new GlyphTemplate('5', 8072421338389676031L, 63067980525862656L, 4609434218580205582L, 0.714f, 1),
            new GlyphTemplate('6', 8072421372472584184L, 567594288388636416L, 4595923393928749182L, 0.743f, 1),
            new GlyphTemplate('7', 504667105497448447L, -2301900434991513552L, 252263181856018176L, 0.794f, 1),
            new GlyphTemplate('8', -141898026913373188L, 567594284090916576L, 4595922320186925182L, 0.771f, 1),
            new GlyphTemplate('9', 8937358824289855484L, 71934444440391616L, 4604929519172763660L, 0.743f, 1),
            new GlyphTemplate('/', 126162394437127680L, 4036210909813727260L, 31532897732919744L, 0.632f, 1),
            new GlyphTemplate('%', -5702953844718571250L, -5694230669842948339L, 8110869651506912013L, 1.286f, 1),
            new GlyphTemplate('0', -27021597776821768L, 1148698348912316400L, 2270936813566687743L, 0.636f, 1),
            new GlyphTemplate('1', -28688L, -9153549196038536968L, -572096824752408561L, 0.455f, 1),
            new GlyphTemplate('2', 5701543934111512574L, -1117447132097298184L, -260173885L, 0.636f, 1),
            new GlyphTemplate('3', 1085351017521869820L, -4540736799772512001L, 4598175219529543935L, 0.545f, 1),
            new GlyphTemplate('4', -4595919569426611984L, -64051160316518881L, 2018106313782853631L, 0.727f, 1),
            new GlyphTemplate('5', -2288387231347380226L, 356048253352410687L, 9218867337434689999L, 0.636f, 1),
            new GlyphTemplate('6', -2270931861601582624L, -6917529027641606593L, 9218867337703191039L, 0.636f, 1),
            new GlyphTemplate('7', 1135184251747041279L, -1144472992583524228L, 567589924710649729L, 0.636f, 1),
            new GlyphTemplate('8', -27038090438641666L, 2302465307344109311L, 9218868437211672831L, 0.636f, 1),
            new GlyphTemplate('9', -27021597764225026L, -252219171318792199L, 540704767343607303L, 0.636f, 1),
            new GlyphTemplate('/', 270281964462542592L, -284007220457181121L, 67623279753167808L, 0.545f, 1),
            new GlyphTemplate(':', -1L, -72057594037927681L, -1L, 0.25f, 2),
            new GlyphTemplate('%', -1018062340970908786L, -1118291354982519281L, 8705401994092281743L, 1.091f, 1),
            new GlyphTemplate('k', -31805641324433393L, -63065791184506884L, -1080987056005496847L, 0.636f, 1),
            new GlyphTemplate('m', 9149062642994509759L, -581106223567407121L, -1189240643579809922L, 1.25f, 1),
            new GlyphTemplate('0', -135114585903480328L, 2297115119743537121L, 2270936813560390142L, 0.667f, 1),
            new GlyphTemplate('2', 5153945327664873976L, -567592158152376200L, -264368255L, 0.667f, 1),
            new GlyphTemplate('3', -8664787178968059394L, -8649146039795189633L, 2297961709859502207L, 0.667f, 1),
            new GlyphTemplate('4', -4576774595938418464L, -13403521024481L, 4324511431266467839L, 0.75f, 1),
            new GlyphTemplate('5', -1135184183027564546L, 69946325554167615L, 9218868437227401231L, 0.583f, 1),
            new GlyphTemplate('6', -4595906368841578560L, 2301901947221835327L, 2274314513280918014L, 0.667f, 1),
            new GlyphTemplate('7', 540704702887624703L, -1144193647944155012L, 279359582927064833L, 0.667f, 1),
            new GlyphTemplate('8', -1180231243153815560L, 2301901945073827583L, 9191843540921999870L, 0.667f, 1),
            new GlyphTemplate('9', -135114585890897416L, -2233838196028866575L, 1117165521795579655L, 0.667f, 1),
            new GlyphTemplate('/', 567592124816297920L, 8937253238953078846L, 283796062403954656L, 0.583f, 1),
            new GlyphTemplate('%', -1009017475389851745L, -1081127861811609841L, -436958025975529585L, 1.083f, 1),
            new GlyphTemplate('k', 9153285248807628807L, -63065791192381448L, -540563909766078479L, 0.615f, 1),
            new GlyphTemplate('m', 9149062643003160379L, 7189500254507296751L, -4162342252529334724L, 1.333f, 1),
            new GlyphTemplate('2', 542542966055485948L, -567732896680918920L, -63552L, 0.667f, 1),
            new GlyphTemplate('3', 542542966055485948L, 67571518942738559L, 4594794221289861247L, 0.667f, 1),
            new GlyphTemplate('4', -9189587339040652832L, -13339132314621L, 4324511431404814335L, 0.733f, 1),
            new GlyphTemplate('5', -2297328494272583682L, 67571573709864479L, 2288950662320353359L, 0.667f, 1),
            new GlyphTemplate('6', -4577891974763314192L, 1148699379955400223L, 2288950662320353535L, 0.667f, 1),
            new GlyphTemplate('7', 540713430261170175L, -1144191449961348996L, 270352384746065793L, 0.667f, 1),
            new GlyphTemplate('8', -1216253443149167624L, 1148699376731028735L, 4594794221289861375L, 0.667f, 1),
            new GlyphTemplate('9', -67553994423155720L, -1116945488441045008L, 1135179851585560067L, 0.667f, 1),
            new GlyphTemplate('/', 558723497312391040L, -572095724980543364L, 139680874328098752L, 0.533f, 1),
            new GlyphTemplate(':', -3841L, 15L, -16L, 0.273f, 2),
            new GlyphTemplate('%', -1009052659761940577L, -1081136726641934561L, -445969623276789873L, 1.067f, 1),
            new GlyphTemplate('k', -1148698348912316401L, -63065791218069512L, -1080987618715418639L, 0.625f, 1),
            new GlyphTemplate('m', 9223372036854775679L, -581106223567407121L, -1189240643579809922L, 1.364f, 1),
            new GlyphTemplate('0', -67560625865235460L, 1148698348912316400L, 4595922319945232639L, 0.684f, 1),
            new GlyphTemplate('2', 1119136776447844860L, -567730765336968968L, -264370240L, 0.684f, 1),
            new GlyphTemplate('3', 1118010876541006334L, 70940422570244220L, 4604930618978988159L, 0.684f, 1),
            new GlyphTemplate('4', -4577901320613264928L, -36600682653417981L, 8937323624616951807L, 0.737f, 1),
            new GlyphTemplate('5', -1144193615682080770L, 67641470008950591L, 4595922320213668079L, 0.684f, 1),
            new GlyphTemplate('6', -4576766074856471584L, 1148699379955662343L, 4595922320213668095L, 0.684f, 1),
            new GlyphTemplate('7', 1117165455191048191L, -1144191518680563592L, 558582726538039169L, 0.684f, 1),
            new GlyphTemplate('8', -1179949733825747972L, 1150942380453789311L, 4595922320213668095L, 0.737f, 1),
            new GlyphTemplate('9', -67560591488719876L, -2269866993047855120L, 558719097134661123L, 0.684f, 1),
            new GlyphTemplate('/', 270281981633761152L, 8651275177734303774L, 139644590444251072L, 0.579f, 1),
            new GlyphTemplate(':', 142144863238877688L, 0L, 2274317811822043008L, 0.286f, 2),
            new GlyphTemplate('%', -1019192631408069874L, -5692823294424584691L, 8128888449137171343L, 1.105f, 1),
            new GlyphTemplate('m', 9149062642994509627L, 7486810415263803367L, -1837917358259706242L, 1.429f, 1),
            new GlyphTemplate('0', -67560694588915208L, 1148698348912316400L, 2270936263536079103L, 0.692f, 1),
            new GlyphTemplate('3', 1082263520143205372L, 67562722841587960L, 4595922320204230735L, 0.692f, 1),
            new GlyphTemplate('4', -4595915169366867488L, -54901028308280317L, 4324511431199358975L, 0.769f, 1),
            new GlyphTemplate('5', -1144193684401557506L, 67571099117027103L, 2272064912489443343L, 0.654f, 1),
            new GlyphTemplate('6', -4594781023121832992L, 1148699377806867471L, 2272062713189363967L, 0.692f, 1),
            new GlyphTemplate('8', -1215987292578003976L, 1148699376731290879L, 4595922320204230911L, 0.692f, 1),
            new GlyphTemplate('9', -67570487110155272L, -4575710010851520528L, 558719097134660611L, 0.692f, 1),
            new GlyphTemplate('/', 270352383671799552L, -572237596340391874L, 139644590444251072L, 0.577f, 1),
            new GlyphTemplate('%', -1090124325539679474L, -1081137207680381427L, 8128870856951122703L, 1.154f, 1),
            new GlyphTemplate('k', 8072421338238709767L, -67570525228775560L, -542816534216630288L, 0.704f, 1),
            new GlyphTemplate('m', 9223372036854773567L, 7198509653183850479L, -1855936155889703362L, 1.421f, 1),
            new GlyphTemplate('0', -67570521474088456L, 1144052877648332784L, 2270936263526707455L, 0.658f, 1),
            new GlyphTemplate('3', 1082254689669464568L, 69814522655273080L, 2272064362725240943L, 0.632f, 1),
            new GlyphTemplate('4', -9207601737550069536L, -56027203162235901L, 4036210669329055743L, 0.75f, 1),
            new GlyphTemplate('5', -2297396663985123332L, 67571167836503809L, 1118014758928248847L, 0.622f, 1),
            new GlyphTemplate('6', -4595915169365884448L, 572238213187632643L, 2270936263526703230L, 0.676f, 1),
            new GlyphTemplate('7', 540555169306247167L, -1144475192714346376L, 270347951257685760L, 0.667f, 1),
            new GlyphTemplate('8', -67570521474088456L, 572229824039878384L, 2272064912481050750L, 0.658f, 1),
            new GlyphTemplate('9', 9081492121529074168L, -4575718798455271456L, 540563961135766531L, 0.676f, 1),
            new GlyphTemplate('/', 270352349312585600L, 8937253788432064542L, 67588087328146368L, 0.528f, 1),
            new GlyphTemplate(':', 576179277326709756L, 0L, 4598175219545243616L, 0.296f, 2),
            new GlyphTemplate('%', -1039459379487575282L, -5695075094638829811L, 8128730118389029775L, 1.026f, 1),
            new GlyphTemplate('k', 8072421338238709767L, -67569494436362384L, -1119277013786484752L, 0.676f, 1),
            new GlyphTemplate('m', 9149062642994508569L, 7189500254368850927L, -4162342252529334724L, 1.423f, 1),
            new GlyphTemplate('0', 9081492154307573758L, 567592125344909280L, 9218868301902897278L, 0.8f, 1),
            new GlyphTemplate('2', 864937552270850047L, 4557633996675055808L, -1098706124304L, 0.7f, 1),
            new GlyphTemplate('3', 1009070265910413310L, 71925620422998240L, 9223371899650760718L, 0.8f, 1),
            new GlyphTemplate('4', 495532330672719744L, 2297387895314872431L, 6919218290086641662L, 0.8f, 1),
            new GlyphTemplate('5', 3459609420055445503L, 72057590278848256L, 9223371968387018767L, 0.7f, 1),
            new GlyphTemplate('6', 8072421888401340414L, 572088574916296448L, 9216615952333398142L, 0.8f, 1),
            new GlyphTemplate('7', 504649509016436735L, -4603802794531258248L, 252263164676148736L, 0.8f, 1),
            new GlyphTemplate('8', 9081491569780979710L, 288221577910157280L, 9218868301902897214L, 0.8f, 1),
            new GlyphTemplate('9', 4324546903539709950L, 72057592980703168L, 9223371968370229260L, 0.7f, 1),
            new GlyphTemplate('0', 9081474563719544928L, 567592125344909280L, 9218867273258229886L, 0.75f, 1),
            new GlyphTemplate('2', 1008929496180453472L, 4548569586107089120L, -1097632120720L, 0.75f, 1),
            new GlyphTemplate('3', 1009052675842502704L, 71996014811087072L, 9223371968638672910L, 0.667f, 1),
            new GlyphTemplate('4', -8975604771469917312L, -58297153612466125L, 3459609213494362111L, 0.909f, 1),
            new GlyphTemplate('5', -1150950698599317505L, 63067983747022599L, 9223371968638672910L, 0.727f, 1),
            new GlyphTemplate('6', 8072421905044324576L, 576451952988258048L, 9218868372769857662L, 0.75f, 1),
            new GlyphTemplate('8', 9081474013963731040L, 576451949766901728L, 9218868372769857662L, 0.75f, 1),
            new GlyphTemplate('9', 4324546907566227648L, -504403159331108928L, 9223371899617198095L, 0.667f, 1),
            new GlyphTemplate('0', 8937358722796086268L, 558582726529910720L, 4595921770162602108L, 0.857f, 1),
            new GlyphTemplate('3', 1009052675855087615L, 71925637607061728L, 9223372036821278734L, 0.714f, 1),
            new GlyphTemplate('4', 283794962355061504L, -58297153646020553L, 3459609145177538559L, 0.857f, 1),
            new GlyphTemplate('5', 8072421406840717311L, 72004811036557056L, 9223372036821278734L, 0.714f, 1),
            new GlyphTemplate('6', -1148698400720433156L, 1148698896771579655L, 9209857939136766206L, 0.786f, 1),
            new GlyphTemplate('7', 504649517589594111L, -2297959784780693456L, 252263181856017920L, 0.786f, 1),
            new GlyphTemplate('8', -1871702595358170116L, 540423151671574128L, 4595922320186916926L, 0.857f, 1),
            new GlyphTemplate('9', 9081474013963744254L, 72004812949819360L, 4603803618729058318L, 0.786f, 1),
            new GlyphTemplate('0', 8937323641519989756L, 558582726529910720L, 9218868301869334652L, 0.737f, 1),
            new GlyphTemplate('2', 864902303407142911L, 2251773395275219136L, -1098706124752L, 0.684f, 1),
            new GlyphTemplate('3', 1009070268032742399L, 71925637607031008L, 9223371899650760718L, 0.737f, 1),
            new GlyphTemplate('5', 8072421338255458303L, 54060781271056128L, -274676531188L, 0.722f, 1),
            new GlyphTemplate('6', 8072421372480972796L, 572097888016006912L, 9218868301902897278L, 0.737f, 1),
            new GlyphTemplate('8', 9081474013967934460L, 288221573615189984L, -4503873498398660L, 0.737f, 1),
            new GlyphTemplate('9', 8937358825892078588L, 72004813184567232L, 9223370800105570316L, 0.737f, 1),
            new GlyphTemplate('0', 4468661777936146940L, 279291363264955360L, 2288952794738319422L, 0.741f, 1),
            new GlyphTemplate('2', 864902301779751934L, 2166165385509732544L, -1097632120720L, 0.731f, 1),
            new GlyphTemplate('3', 1009052667273540606L, 63067954749571296L, 4609434081376124940L, 0.704f, 1),
            new GlyphTemplate('4', 247766165336359808L, 518022861173241907L, 3459609145177538551L, 0.84f, 1),
            new GlyphTemplate('5', 8072421338255458303L, 63066889604103936L, 4609434218580197388L, 0.692f, 1),
            new GlyphTemplate('6', 3459609433200388092L, 279293542418875136L, 9218868301869072444L, 0.731f, 1),
            new GlyphTemplate('8', 7783311378541953528L, 279355110772440672L, 2272064777138454588L, 0.778f, 1),
            new GlyphTemplate('9', 4324546631069328380L, 72004812119212992L, 4609432981898051596L, 0.731f, 1),
            new GlyphTemplate('0', 4324511439852135420L, 270281964449956800L, 4595922184861630524L, 0.743f, 1),
            new GlyphTemplate('2', 864902286244050943L, 1083084893724606656L, -1098706124752L, 0.735f, 1),
            new GlyphTemplate('5', 8072421338247069695L, 63059184432742144L, 4609433600641785870L, 0.686f, 1),
            new GlyphTemplate('6', 3459609145034926076L, 270284162394619648L, 4595922184861630524L, 0.714f, 1),
            new GlyphTemplate('8', 8937323633064272892L, 279355110772416224L, 4595922184861630524L, 0.771f, 1),
            new GlyphTemplate('9', 4324511439852135420L, 71512231975323584L, 2299086373023432716L, 0.743f, 1),
            new GlyphTemplate('0', -67553994410560516L, 1148698348912316400L, 4598175206657224959L, 0.6f, 1),
            new GlyphTemplate('1', 1152921504606846912L, -4540737002759274244L, -283796062672454641L, 0.4f, 1),
            new GlyphTemplate('2', 542539684148920824L, -1144475329079295880L, -4505782003693696L, 0.8f, 1),
            new GlyphTemplate('3', 1081986511135568892L, 71793643585794288L, 4611686005539336255L, 0.6f, 1),
            new GlyphTemplate('5', -1135118246698027010L, 69814317586054919L, 2297961159973664895L, 0.7f, 1),
            new GlyphTemplate('6', -864902286290205712L, 1148698349164035903L, 4598175167993082108L, 0.6f, 1),
            new GlyphTemplate('7', 270356474595639295L, -1144475330690301924L, 252263166824156928L, 0.8f, 1),
            new GlyphTemplate('8', -67553994410560516L, 1152921501382475760L, 4598175155105034495L, 0.6f, 1),
            new GlyphTemplate('9', 4544132024016827388L, -216172782365503504L, 1136028882030100431L, 0.6f, 1),
            new GlyphTemplate('0', -67553994423156232L, 1148698348912316400L, 9218868437211672831L, 0.583f, 1),
            new GlyphTemplate('2', 8612989650012717304L, 8655357460078903416L, -824900189312L, 0.667f, 1),
            new GlyphTemplate('3', 9155814743896748536L, 71784882934640880L, 9218868437211672591L, 0.583f, 1),
            new GlyphTemplate('4', 283794962355061504L, -54918620462712769L, 4324511447376658431L, 0.75f, 1),
            new GlyphTemplate('5', -1144475176566528002L, -9188390221866860793L, 2297961159967897615L, 0.667f, 1),
            new GlyphTemplate('6', -1144191511196368704L, -8684919616965443833L, 2297960060456269951L, 0.667f, 1),
            new GlyphTemplate('8', -67553994423156232L, 1152912702070325232L, 9218868437211672831L, 0.583f, 1),
            new GlyphTemplate('9', -67553994423156232L, -216172782365503504L, 2297960059654696975L, 0.583f, 1),
            new GlyphTemplate('0', -67553994473504544L, 1144193649504817120L, 4594794221274128638L, 0.6f, 1),
            new GlyphTemplate('2', 4001307479876026608L, -567732965433966472L, -264501376L, 0.667f, 1),
            new GlyphTemplate('3', 4544132024004231264L, 71780449446232304L, 4607182418784280639L, 0.6f, 1),
            new GlyphTemplate('4', -8939577073962581056L, -55798444580423621L, 4036210669329055743L, 0.786f, 1),
            new GlyphTemplate('5', -2301901380312373250L, 67562242893413919L, 4594793671518318719L, 0.714f, 1),
            new GlyphTemplate('6', -1130680716609223688L, 1148690100678557471L, 4594793671249883391L, 0.714f, 1),
            new GlyphTemplate('7', 252333589247557631L, -1148697249182531524L, 135173975632777088L, 0.714f, 1),
            new GlyphTemplate('8', -67553994473504544L, 1152912695625752560L, 9209857939422044415L, 0.6f, 1),
            new GlyphTemplate('9', -67554046015209376L, -216190374551613456L, 1135465930999001103L, 0.6f, 1),
            new GlyphTemplate('0', -67570521474080260L, 1148698348912316400L, 4595922294434427135L, 0.684f, 1),
            new GlyphTemplate('2', 1083099183340053500L, -568012377819741968L, -266468416L, 0.684f, 1),
            new GlyphTemplate('3', 1013293423475549180L, 71784848566513888L, 9218868411425087614L, 0.632f, 1),
            new GlyphTemplate('4', -8651276311882627200L, -38008405530002305L, 8649022862541193215L, 0.684f, 1),
            new GlyphTemplate('5', -1148979858525657090L, 67633157099486976L, 4604930610380140671L, 0.632f, 1),
            new GlyphTemplate('6', -1144472986170981408L, 1148698965491056385L, 4595922294165991679L, 0.684f, 1),
            new GlyphTemplate('8', -67570521457303044L, 1116861905152507632L, 4595922294434427135L, 0.684f, 1),
            new GlyphTemplate('9', -67569421958257668L, -504420754998292512L, 2270931863742771215L, 0.632f, 1),
            new GlyphTemplate('0', 9153549715583787512L, 572096824752408560L, 2288952831263109247L, 0.654f, 1),
            new GlyphTemplate('1', 1136033006004146048L, -4540737002759274244L, -283796062672454641L, 0.423f, 1),
            new GlyphTemplate('2', 1083099183319073784L, -1144473131196940048L, -532936832L, 0.692f, 1),
            new GlyphTemplate('3', 1081128854455566840L, 67562722841325680L, 1118014733150056575L, 0.667f, 1),
            new GlyphTemplate('4', -8939577073962581056L, -56185532836497345L, 4036210669190709247L, 0.731f, 1),
            new GlyphTemplate('5', -1148979892340133890L, 67570489231671071L, 2270936787512713342L, 0.63f, 1),
            new GlyphTemplate('6', -1148976723239403040L, 572096857223986974L, 4577905696633250046L, 0.654f, 1),
            new GlyphTemplate('8', -67570523336351240L, 572229824039616112L, 2270938437048594559L, 0.63f, 1),
            new GlyphTemplate('9', -139628081148083720L, -504455939638816800L, 1117447132148723727L, 0.654f, 1),
            new GlyphTemplate('0', 9083743851012669944L, 567592125344909280L, 2270936237622616318L, 0.639f, 1),
            new GlyphTemplate('2', 506497143234617848L, 8078896706634612848L, -1091454631040L, 0.686f, 1),
            new GlyphTemplate('3', 1081128856871485944L, 31529527776084080L, 2270936238024810511L, 0.639f, 1),
            new GlyphTemplate('6', -1148978791266156048L, 567593223136476958L, 2270936246346834046L, 0.629f, 1),
            new GlyphTemplate('7', 504526368009093119L, -2301900434924404680L, 252263184003501824L, 0.706f, 1),
            new GlyphTemplate('8', -1220492096411024904L, 1112639780501823088L, 2270936237756899454L, 0.639f, 1),
            new GlyphTemplate('9', 9153408959288164600L, 8718915685167532016L, 540986366901645319L, 0.657f, 1),
            new GlyphTemplate('0', 4324511431203485694L, 270281964449956800L, 9218868163356377148L, 0.714f, 1),
            new GlyphTemplate('1', 864903321314332416L, 54056392889991360L, -4608307493871763444L, 0.429f, 1),
            new GlyphTemplate('2', 1009052632909595646L, 2021977627518500960L, 9219993238428123248L, 0.786f, 1),
            new GlyphTemplate('3', 1009052667273541631L, 71925637606537440L, 9223371762178244620L, 0.714f, 1),
            new GlyphTemplate('4', 171187379484754688L, 441601305195190307L, 2306406096874504178L, 0.857f, 1),
            new GlyphTemplate('5', 8072421338255458303L, 63058092437405440L, 9221120099837075470L, 0.714f, 1),
            new GlyphTemplate('6', 3459609144963627006L, 270284161320877824L, 9218868163356377148L, 0.714f, 1),
            new GlyphTemplate('7', 216278386786435071L, -4608306394158759888L, 252254368582075904L, 0.786f, 1),
            new GlyphTemplate('8', 7784120576162908156L, 567734059507121344L, 9218867064918753404L, 0.786f, 1),
        };
    }

    private static GlyphTemplate[] templatesB() {
        return new GlyphTemplate[]{
            new GlyphTemplate('9', 4324511431203485694L, 72004812119212992L, 9218864864015990796L, 0.714f, 1),
            new GlyphTemplate('/', 216295953200581632L, 3460735251209306172L, 31531798220243904L, 0.562f, 1),
            new GlyphTemplate(':', 16777215L, 0L, -1099511627776L, 0.2f, 2),
            new GlyphTemplate('%', 1189231849634853135L, -6848269278262567155L, -1112520396361394167L, 1.214f, 1),
            new GlyphTemplate('k', 3459609144959447043L, 4540737776193307392L, -2288106545793003728L, 0.6f, 1),
            new GlyphTemplate('m', 1756832768932708351L, 7027331075698876806L, -8784163844623596008L, 1.6f, 1),
            new GlyphTemplate('0', 2018105472027976700L, 126131583409979840L, 9217746661495914524L, 0.737f, 1),
            new GlyphTemplate('1', 864902356018384864L, 54056392889991360L, -4608307493871763444L, 0.444f, 1),
            new GlyphTemplate('2', 576671910092339199L, 508840651636080768L, -4502499847241712L, 0.684f, 1),
            new GlyphTemplate('3', 864902286235661311L, 71925637602607296L, 9222246686837997576L, 0.684f, 1),
            new GlyphTemplate('4', 513537932015437696L, -40471895849101197L, 8072421338389676023L, 0.778f, 1),
            new GlyphTemplate('5', 1153203048319819775L, 54059689275556096L, 9222809911736451084L, 0.667f, 1),
            new GlyphTemplate('6', 1153203185796506620L, 126127174623182592L, 9217746661495914524L, 0.737f, 1),
            new GlyphTemplate('7', 432556722008100863L, 4615064543184486432L, 216225567263949824L, 0.778f, 1),
            new GlyphTemplate('8', 4324511431195096062L, 135239923772818368L, 9222249985641381912L, 0.737f, 1),
            new GlyphTemplate('9', 4324511431195091964L, 72004812115018688L, 9217743362155659276L, 0.737f, 1),
            new GlyphTemplate('/', 108139180506222080L, 1730226888099545100L, 13518497074905472L, 0.55f, 1),
            new GlyphTemplate(':', 1073741823L, 0L, -1082600194048L, 0.154f, 2),
            new GlyphTemplate('%', 1189231849634852878L, 2337933647721553664L, -538021271610294008L, 1.211f, 1),
            new GlyphTemplate('m', 1756903272384413696L, 7027331075698876806L, -8784163844623596008L, 1.571f, 1),
            new GlyphTemplate('0', 1729804589657515004L, 108112785779982720L, 4595658162954141720L, 0.704f, 1),
            new GlyphTemplate('1', 1009052667800948672L, 63065791704989920L, -2301901397232132082L, 0.44f, 1),
            new GlyphTemplate('2', 576601541337678846L, 433403158585933952L, -4500300823986128L, 0.731f, 1),
            new GlyphTemplate('3', 864902286233568254L, 54059690342744256L, 4611413064800043016L, 0.667f, 1),
            new GlyphTemplate('4', 153161981564027648L, 225217382489135139L, 2306406096706797558L, 0.8f, 1),
            new GlyphTemplate('5', 3459609144959451135L, 54056390740674304L, 2303318255839789068L, 0.654f, 1),
            new GlyphTemplate('6', 3459609144959494140L, 270281963106992896L, 4597909963304828984L, 0.667f, 1),
            new GlyphTemplate('7', 144220758384578559L, 4615064268172230688L, 108103996129936384L, 0.8f, 1),
            new GlyphTemplate('8', 1729804589657515004L, 108119407542535104L, 4595650191494840344L, 0.704f, 1),
            new GlyphTemplate('9', 4036210686306608124L, 36042113568736128L, 4604649968844701704L, 0.667f, 1),
            new GlyphTemplate('/', 72110396378449920L, 1729663938146123784L, 4506899773653120L, 0.517f, 1),
            new GlyphTemplate(':', 16777215L, 0L, -1099511627776L, 0.111f, 2),
            new GlyphTemplate('%', 1193745345135349774L, -6858412685379217147L, -538030067703316472L, 1.192f, 1),
            new GlyphTemplate('k', 3459609144959447043L, 4540737020279325664L, -4596483001595785680L, 0.615f, 1),
            new GlyphTemplate('m', 1729811188381906844L, 108112785779982720L, -9216614987743526888L, 1.579f, 1),
            new GlyphTemplate('2', 576601524164102142L, 432840279499210880L, -4502499847241680L, 0.706f, 1),
            new GlyphTemplate('3', 864902286233569278L, 54050893175587008L, 4608872093428252680L, 0.686f, 1),
            new GlyphTemplate('5', 3459609144959451135L, 36044191254446848L, 4611123618364030984L, 0.629f, 1),
            new GlyphTemplate('6', 1153203048353392636L, 108117183823872256L, 4595367617543372824L, 0.686f, 1),
            new GlyphTemplate('8', 1729804572483926014L, 108108395244159616L, 4597053168331882520L, 0.714f, 1),
            new GlyphTemplate('9', 1729804572475537406L, 36046382766227840L, 4604368493800882184L, 0.686f, 1),
            new GlyphTemplate('%', 1153203048320930063L, 36599581064055556L, 8072711678044700680L, 1.171f, 1),
            new GlyphTemplate('k', 1153203048319815681L, 4540526042893451616L, -4606618300334406128L, 0.629f, 1),
            new GlyphTemplate('1', 135141463513100798L, -2297396697824632802L, -4507868793397759L, 0.7f, 1),
            new GlyphTemplate('2', 1081136691512603134L, 8651135472867180656L, -1095483063360L, 0.7f, 1),
            new GlyphTemplate('3', 1117165901053949950L, 69814317578973308L, 2297961143995592719L, 0.7f, 1),
            new GlyphTemplate('4', -1730368485009258528L, -9055989407873L, 8937323624478605311L, 0.7f, 1),
            new GlyphTemplate('5', -1081144354497628161L, 67570489181339423L, 2297961143995592719L, 0.7f, 1),
            new GlyphTemplate('6', -1148662034166986760L, 1148980028150906624L, 9191843489105572095L, 0.7f, 1),
            new GlyphTemplate('7', 558719097118916607L, -2297396697858064260L, 252263184004026113L, 0.7f, 1),
            new GlyphTemplate('8', -67570491111507970L, 1148698347014979440L, 9218868372787163391L, 0.7f, 1),
            new GlyphTemplate('9', -67561726169583106L, 72004813134467056L, 2297961147217211407L, 0.7f, 1),
            new GlyphTemplate('/', 283788364224139136L, 8939575974169800767L, 31541698389344704L, 0.417f, 1),
            new GlyphTemplate('%', -8009342349440650994L, -8008554974871586555L, 8090589567554996620L, 1.2f, 1),
            new GlyphTemplate('k', -139892032381325297L, 4540737002960711676L, -1080987893625843728L, 0.636f, 1),
            new GlyphTemplate('m', 4351407928976865215L, 7189500254368850886L, -4162342252529334724L, 1.5f, 1),
            new GlyphTemplate('0', 9081474009937199608L, 567592125344909280L, 2270936749109141630L, 0.667f, 1),
            new GlyphTemplate('1', -9189586791181062018L, 8649022862398617607L, -1067291506816L, 0.583f, 1),
            new GlyphTemplate('2', 1009052877840183806L, -568014576842473232L, -1082596126847L, 0.667f, 1),
            new GlyphTemplate('3', 1009052671681753598L, 67562241276508400L, 2297961643260305422L, 0.667f, 1),
            new GlyphTemplate('4', -8667037810798229568L, -38149173083136901L, 8649022862398652415L, 0.667f, 1),
            new GlyphTemplate('5', -2304153746931718146L, 63065789965794847L, 2297961643260305422L, 0.667f, 1),
            new GlyphTemplate('6', -1150949056999077904L, 567592125772857151L, 9191843476202250366L, 0.667f, 1),
            new GlyphTemplate('8', -141898026904991752L, 572238208885587184L, 9191843476470751358L, 0.667f, 1),
            new GlyphTemplate('9', 9081474009937199608L, -504456351964067872L, 2297959993053339663L, 0.667f, 1),
            new GlyphTemplate('/', 279495922368384512L, -283865382651695041L, 139645681638576064L, 0.385f, 1),
            new GlyphTemplate('%', -7937249564318173425L, -5696473673428316403L, -1085635131594990711L, 1.083f, 1),
            new GlyphTemplate('k', 9189314045826592775L, 9152423021379839996L, -2270087730983137424L, 0.667f, 1),
            new GlyphTemplate('m', 4387577227537284927L, -2049638230412172402L, -8198552921648689608L, 1.444f, 1),
            new GlyphTemplate('0', -644172097200881160L, 1148557577055831920L, 2270368639977681143L, 0.733f, 1),
            new GlyphTemplate('1', 63067922528989438L, -2301901397232132082L, -253751808L, 0.6f, 1),
            new GlyphTemplate('2', 1081128308743074812L, -1148978929981259536L, -264501376L, 0.667f, 1),
            new GlyphTemplate('3', 1009052950703621116L, 63067919315366112L, 4603804719062966286L, 0.667f, 1),
            new GlyphTemplate('4', -8939575974450953280L, -55041765815363523L, 4324511431404814335L, 0.733f, 1),
            new GlyphTemplate('5', -2301901380312373250L, 63066908930604575L, 4603804719062966286L, 0.667f, 1),
            new GlyphTemplate('6', -1148943712118668304L, 1148690580640952064L, 2270931864943259887L, 0.733f, 1),
            new GlyphTemplate('7', 504667109775638527L, -2297959784713584592L, 252263184011890433L, 0.667f, 1),
            new GlyphTemplate('8', -1292848721641356296L, 1144195765293284576L, 4598171920709443838L, 0.667f, 1),
            new GlyphTemplate('9', 9081474529343030268L, 67430836223217632L, 2288387437204135950L, 0.667f, 1),
            new GlyphTemplate('/', 135244361557085952L, 8649022862776197150L, 67570503732036576L, 0.438f, 1),
            new GlyphTemplate('%', -5720950653187984625L, -5702947570646459635L, -1094642060199667443L, 1.133f, 1),
            new GlyphTemplate('k', 9153285248807628807L, 4540737827854600184L, -1117025488884789264L, 0.6f, 1),
            new GlyphTemplate('0', 9081491567763513852L, 567521739416667104L, 2288952796902842494L, 0.684f, 1),
            new GlyphTemplate('1', 67570491229991167L, -1148698348912316401L, -1035071385856L, 0.579f, 1),
            new GlyphTemplate('2', 1009070334738953215L, -1135465930867932960L, -1091186063424L, 0.632f, 1),
            new GlyphTemplate('3', 1081127859990295551L, 67562757213649008L, 4609434184757338126L, 0.684f, 1),
            new GlyphTemplate('4', -8669295108438620224L, -38149143035143045L, 8649022862398652415L, 0.737f, 1),
            new GlyphTemplate('5', -2304153746927523842L, 63066891625168415L, 4609434185310986254L, 0.632f, 1),
            new GlyphTemplate('6', 8072421905577003000L, 567593257596616448L, 4595922255762415742L, 0.684f, 1),
            new GlyphTemplate('7', 504667105497448447L, -2297396834760163272L, 252333550600195840L, 0.632f, 1),
            new GlyphTemplate('8', 9081474009941406718L, 572229824041713264L, 4604930552381300862L, 0.684f, 1),
            new GlyphTemplate('9', 4540737243332997630L, 72040001591773168L, 2297961126404616206L, 0.684f, 1),
            new GlyphTemplate('/', 270281980559494912L, 4325426998156517438L, 67570490844906432L, 0.429f, 1),
            new GlyphTemplate('%', 3572226628135285518L, 3526889584881360653L, 8110711149967218953L, 1.158f, 1),
            new GlyphTemplate('k', 8504766902466277383L, 4540737278081992560L, -1119277288716303376L, 0.65f, 1),
            new GlyphTemplate('m', 4351548714111989531L, 7171481456738853830L, -8775154445808597448L, 1.5f, 1),
            new GlyphTemplate('0', 9081351313710629368L, 567592125344909280L, 2270936237622616190L, 0.731f, 1),
            new GlyphTemplate('2', 1009052671820165630L, -1144473405134864160L, -1091454630016L, 0.654f, 1),
            new GlyphTemplate('3', 1009052671618839039L, 67562757209686256L, 2303591141720776718L, 0.654f, 1),
            new GlyphTemplate('4', -8957590372960435264L, -56238343769056199L, 4036210669123600383L, 0.731f, 1),
            new GlyphTemplate('5', -1150950698611902465L, 63066889604169479L, 2302464726434635790L, 0.654f, 1),
            new GlyphTemplate('6', 8072140353248937968L, 567593257596616462L, 2270936203380318334L, 0.731f, 1),
            new GlyphTemplate('8', -1294819565900938760L, 536183434293517424L, 4595922255762415742L, 0.731f, 1),
            new GlyphTemplate('9', 9081350832405864956L, 8142455345172580320L, 1145038246871326734L, 0.731f, 1),
            new GlyphTemplate('/', 270277580373888512L, 4037196621988028444L, 67569395628245952L, 0.4f, 1),
            new GlyphTemplate('%', 1193745345303065358L, -5705481130012026099L, 8128162628570745096L, 1.154f, 1),
            new GlyphTemplate('k', 9153285248807628807L, 4540174327860021112L, -2272339668250458256L, 0.63f, 1),
            new GlyphTemplate('0', 9081333238072328696L, 567521739416667104L, 2270936198950674558L, 0.676f, 1),
            new GlyphTemplate('1', 63065791755448574L, -2301901397232132082L, -2138879029760L, 0.6f, 1),
            new GlyphTemplate('2', 1009052637254906366L, -2297959783840939808L, -1095751694592L, 0.639f, 1),
            new GlyphTemplate('3', 1009052637242319358L, 63058642186006640L, 2299086992337592334L, 0.649f, 1),
            new GlyphTemplate('6', 8072421819635697648L, 567592157984325376L, 2272062098991669372L, 0.676f, 1),
            new GlyphTemplate('7', 252254385772429311L, -2301901534436163528L, 108147976600291072L, 0.657f, 1),
            new GlyphTemplate('8', -1294819565896735748L, 567585074607029344L, 4595922255493980286L, 0.649f, 1),
            new GlyphTemplate('9', 9081333238072336892L, 72004400616179680L, 1145038246871359502L, 0.649f, 1),
            new GlyphTemplate('%', -8027356749829721842L, -5703238144009155827L, 8092133556691179785L, 1.081f, 1),
            new GlyphTemplate('m', 4351548434805421849L, 7189500254368850886L, -4162342252529334724L, 1.444f, 1),
            new GlyphTemplate('0', -27028230816927240L, -6919499867999989767L, 2270939536569661951L, 0.8f, 1),
            new GlyphTemplate('1', 139646162786316798L, -1144193649504817121L, -966335127807L, 0.8f, 1),
            new GlyphTemplate('2', 1135184697471529470L, -558578361827344132L, -1082591862847L, 0.8f, 1),
            new GlyphTemplate('3', 1135184697471529470L, -9152431820979832708L, 2297961143999789071L, 0.8f, 1),
            new GlyphTemplate('4', -4037337393861294112L, -9004400509825L, 8937323624478605311L, 0.9f, 1),
            new GlyphTemplate('5', -1009085660679636993L, -9153549198112325857L, 2297961145073924111L, 0.8f, 1),
            new GlyphTemplate('6', -864933062914357256L, -6919218289918869633L, 2270936237766343167L, 0.8f, 1),
            new GlyphTemplate('7', 558723498386653183L, -567592159712911236L, 279359582927064960L, 0.8f, 1),
            new GlyphTemplate('8', -27028196444604418L, -6919218291967262855L, 9218868411451308543L, 0.8f, 1),
            new GlyphTemplate('9', 9191844605530731006L, -72057731577573384L, 2297961144939708367L, 0.8f, 1),
            new GlyphTemplate('/', 283999521996279680L, -283796061879537601L, 139645681632284608L, 0.417f, 1),
            new GlyphTemplate(':', -1L, -72057594037927681L, -1L, 0.375f, 2),
            new GlyphTemplate('%', -5693922454530296929L, -1089888702010230001L, -445969614720409843L, 1.4f, 1),
            new GlyphTemplate('k', -63329738935898081L, -67569390795104259L, -432381573468315664L, 0.727f, 1),
            new GlyphTemplate('m', 9149044496632119295L, -581106223567407121L, -1189240643579809922L, 1.625f, 1),
            new GlyphTemplate('0', -608128937760931332L, -8072421338238709896L, 2288387437352679671L, 0.833f, 1),
            new GlyphTemplate('1', -9081473524364742146L, -567592125344909281L, -235397247L, 0.667f, 1),
            new GlyphTemplate('2', 1135184732770792446L, -567730765336428292L, -264370240L, 0.75f, 1),
            new GlyphTemplate('3', -8664648056387406850L, 69823113675930687L, 4603804719075815439L, 0.75f, 1),
            new GlyphTemplate('4', -4324511706144373776L, -55041761518301633L, 4324512272949968895L, 0.833f, 1),
            new GlyphTemplate('5', -2301901380312373250L, 69823139447832095L, 4603804719075815439L, 0.75f, 1),
            new GlyphTemplate('6', -1148448760041322512L, 1148980030299176767L, 4598171920729305343L, 0.75f, 1),
            new GlyphTemplate('7', 558723499443617791L, -1144191518680817540L, 567589960152780544L, 0.75f, 1),
            new GlyphTemplate('8', -54056389667981314L, 1148980028150120191L, 9209857939425194239L, 0.75f, 1),
            new GlyphTemplate('9', -67557292958039044L, -216172782164144144L, 1145039655365242895L, 0.75f, 1),
            new GlyphTemplate('/', 270282016002150144L, 4327889904202936380L, 67570504000340928L, 0.462f, 1),
            new GlyphTemplate('%', -1009052668353977954L, -1117446998755082737L, 8757136215254826895L, 1.333f, 1),
            new GlyphTemplate('k', -608266393627856881L, -67570490843992260L, -504456763953700880L, 0.833f, 1),
            new GlyphTemplate('m', 9223372036846385151L, -576601524159907841L, -36037595259994241L, 1.667f, 1),
            new GlyphTemplate('0', -67701363357793800L, 1148698348912316400L, 2270936263401926911L, 0.8f, 1),
            new GlyphTemplate('1', 67571522156359934L, -1148698348912316401L, -252702976L, 0.733f, 1),
            new GlyphTemplate('2', 1117165936214799356L, -1135465928720416520L, -264501375L, 0.733f, 1),
            new GlyphTemplate('3', 1117165730039579644L, -9153548718098353928L, 4603804719071361039L, 0.733f, 1),
            new GlyphTemplate('4', -4325637606185499680L, -55041761501520321L, 4324511431404814335L, 0.8f, 1),
            new GlyphTemplate('6', -1144367407280700432L, 1148980440468029247L, 2272062163442921983L, 0.8f, 1),
            new GlyphTemplate('8', -1797083620263861764L, 1151223851133697657L, 2290078761244160255L, 0.8f, 1),
            new GlyphTemplate('9', -608133318642245128L, -216190374400520200L, 1135468131499014159L, 0.8f, 1),
            new GlyphTemplate('/', 558582760898039552L, 8649024512043638910L, 67623280290170848L, 0.438f, 1),
            new GlyphTemplate('%', -5703512396558437489L, -1081136700200026363L, 8703079808371314061L, 1.267f, 1),
            new GlyphTemplate('k', -67834438343397361L, -67570490843869192L, -504527141322416144L, 0.733f, 1),
            new GlyphTemplate('m', 9007181662554947455L, -1743318670702221362L, -3567721930739429764L, 1.636f, 1),
            new GlyphTemplate('2', 1117170334265504767L, -559000780450840328L, -264305696L, 0.737f, 1),
            new GlyphTemplate('3', 1135184457897079807L, -9151446399248238340L, 4609434218609637391L, 0.737f, 1),
            new GlyphTemplate('5', -1144193615665299457L, -9153548912438018241L, 4609434218609768463L, 0.737f, 1),
            new GlyphTemplate('6', -1144367372912588808L, 2301901947222359839L, 2270936263536079359L, 0.842f, 1),
            new GlyphTemplate('8', -1179949699466009604L, 2269783409759354489L, 4595922320213668095L, 0.842f, 1),
            new GlyphTemplate('/', 279289180888502144L, 4325567770013069343L, 67570495139873728L, 0.476f, 1),
            new GlyphTemplate('%', -5720950651042008306L, -5694230607834358003L, 8128883912577964301L, 1.263f, 1),
            new GlyphTemplate('m', 9149062642994771775L, 7486810415263803374L, -1837917358259706242L, 1.643f, 1),
            new GlyphTemplate('3', 1117170265546028030L, 70940456930244856L, 4604930618982658063L, 0.769f, 1),
            new GlyphTemplate('4', -4325638155941313568L, -55041765813265347L, 4324511431404814335L, 0.885f, 1),
            new GlyphTemplate('5', -1148698314812688385L, 69823143743848223L, 2297961160106309647L, 0.769f, 1),
            new GlyphTemplate('7', 540704702887624703L, -1144475192714346372L, 270347951266074369L, 0.769f, 1),
            new GlyphTemplate('8', -67560591488719876L, 1151223851133697785L, 4595922320213668095L, 0.808f, 1),
            new GlyphTemplate('/', 270352383671799552L, 8939505588514185278L, 67588087328146368L, 0.433f, 1),
            new GlyphTemplate('m', 9149062642994771771L, 8351712701507860463L, -1783860965369714882L, 1.6f, 1),
            new GlyphTemplate('2', 1081136864322122751L, -567730765403553552L, -264304704L, 0.694f, 1),
            new GlyphTemplate('3', 1117165420806136318L, 70940456930244728L, 2303590659635933199L, 0.73f, 1),
            new GlyphTemplate('4', -4325638155941313568L, -56167970729911239L, 4036210669329055743L, 0.829f, 1),
            new GlyphTemplate('5', -1148698314812688385L, 69822838801170191L, 2303590659635933199L, 0.722f, 1),
            new GlyphTemplate('6', -1148697284070897680L, 1148698965491056384L, 2270936263527756031L, 0.757f, 1),
            new GlyphTemplate('9', -67560625869438472L, 72004813084102640L, 2288952586054725647L, 0.757f, 1),
            new GlyphTemplate('m', 9149062643003160379L, 7477801016583055310L, -4144323454899337604L, 1.556f, 1),
            new GlyphTemplate('0', -283759833830668296L, 1135184250689818560L, 9191843489105502460L, 0.7f, 1),
            new GlyphTemplate('1', 68415947036147952L, -1148698348912316401L, -1035071385856L, 0.6f, 1),
            new GlyphTemplate('2', 1081973313774810108L, 4341403796015874288L, -1095484111936L, 0.6f, 1),
            new GlyphTemplate('3', 1081973313774810108L, 67570488142983408L, 4598175155105022012L, 0.6f, 1),
            new GlyphTemplate('4', -9081475655725743680L, -8711947817813166053L, 1729804572722986993L, 0.8f, 1),
            new GlyphTemplate('5', 3459609144976211967L, 67834435373104896L, 4598175155105022012L, 0.6f, 1),
            new GlyphTemplate('6', 3463251616746959868L, 284007217486888704L, 4598175155105022012L, 0.6f, 1),
            new GlyphTemplate('7', 270479924874182655L, 3462987669464924220L, 270281964449956608L, 0.6f, 1),
            new GlyphTemplate('8', -67570491111508996L, 284007217484529648L, 4598175155105022012L, 0.6f, 1),
            new GlyphTemplate('9', 4540737827595351036L, 72004804343173056L, 4594796630750785548L, 0.6f, 1),
            new GlyphTemplate('/', 126377934158827456L, 4044093893082478620L, 31594483539706752L, 0.4f, 1),
            new GlyphTemplate(':', 68719476735L, 0L, -268435456L, 0.286f, 2),
            new GlyphTemplate('%', 3590241576383800078L, -6872799320691188979L, 8110728742220372745L, 1.2f, 1),
            new GlyphTemplate('k', 4540473055528366083L, 4544115476518650864L, -1134973917736267792L, 0.6f, 1),
            new GlyphTemplate('m', 4536232582718420927L, -869406985647361041L, -1207259441209807042L, 1.429f, 1),
            new GlyphTemplate('0', 7928272611694331896L, 486525132491982816L, 2270936761727115374L, 0.667f, 1),
            new GlyphTemplate('1', 135142013537337848L, -2297396697824632802L, -970631143935L, 0.583f, 1),
            new GlyphTemplate('2', 1081128891260598270L, 4327679830592028912L, -1095484111904L, 0.583f, 1),
            new GlyphTemplate('3', 1081128891260598270L, 67570489224589560L, 9218868411441070094L, 0.583f, 1),
            new GlyphTemplate('4', -8939577073962581056L, -54901028327007169L, 4324511431199358975L, 0.75f, 1),
            new GlyphTemplate('5', -1148698348895600641L, 63066891702239039L, 9218868404998422540L, 0.583f, 1),
            new GlyphTemplate('6', -1148698288497637384L, 1144194749536665407L, 9191843515142750460L, 0.583f, 1),
            new GlyphTemplate('7', 558569563537539071L, 8651135471289745468L, 540563928899913600L, 0.583f, 1),
            new GlyphTemplate('9', 4540737829998686718L, -216172782365505552L, 2297961677637021711L, 0.583f, 1),
            new GlyphTemplate('/', 1135184250687983104L, -567592125403643652L, 283796062671995777L, 0.333f, 1),
            new GlyphTemplate('%', -5693922456206445793L, -5694221324009840883L, -445969777933362419L, 1.167f, 1),
            new GlyphTemplate('k', -67834438343397361L, -69822840430145544L, -1080987893625839888L, 0.583f, 1),
            new GlyphTemplate('m', 9000389429474361343L, -1743318670702221362L, -3567721930739429764L, 1.222f, 1),
            new GlyphTemplate('0', 9081474563719545852L, 567592125344909280L, 4594794221274128510L, 0.643f, 1),
            new GlyphTemplate('1', 63066754247524592L, -2301901397232132082L, -1059058176L, 0.643f, 1),
            new GlyphTemplate('2', 1009898131564774396L, -567730765537804048L, -266468416L, 0.643f, 1),
            new GlyphTemplate('3', 1009897581808960508L, 71784847491985648L, 4598171920977354814L, 0.643f, 1),
            new GlyphTemplate('4', -8957591473008933952L, -56044795348150213L, 4036210669127532543L, 0.786f, 1),
            new GlyphTemplate('5', -1150950681553666049L, 63065815862476575L, 4594794221256564766L, 0.643f, 1),
            new GlyphTemplate('6', 8072633062799688688L, 567732897721614111L, 4594794220988915838L, 0.643f, 1),
            new GlyphTemplate('7', 252465530642890751L, -1148698417648517060L, 558582725455382272L, 0.643f, 1),
            new GlyphTemplate('8', -141898022891043844L, 576451948690275568L, 4598171920977354878L, 0.643f, 1),
            new GlyphTemplate('9', 9081492155905590268L, -504455939647207456L, 4594793671517528078L, 0.643f, 1),
            new GlyphTemplate('/', 270281964462542592L, 4324512204482211903L, 67570491115439040L, 0.4f, 1),
            new GlyphTemplate(':', 68719476735L, 0L, -268435456L, 0.182f, 2),
            new GlyphTemplate('%', -8009342351320222961L, -5703125375581271795L, -1094642060199666803L, 1.143f, 1),
            new GlyphTemplate('k', 9153285248807628807L, -69822325042460680L, -1117166243522601232L, 0.6f, 1),
            new GlyphTemplate('m', 4536232582718683071L, 8351712701503665127L, -1783860965369714882L, 1.364f, 1),
            new GlyphTemplate('2', 1011023477685086204L, 8655641271316971744L, -1095751564352L, 0.667f, 1),
            new GlyphTemplate('3', 1011023477693474812L, 67571520008847584L, 9218867273258221694L, 0.667f, 1),
            new GlyphTemplate('4', 261276964218471360L, -56167940654647237L, 4036210669328990207L, 0.778f, 1),
            new GlyphTemplate('5', 8072421338242873343L, 63065790092672783L, 4604930002625224718L, 0.722f, 1),
            new GlyphTemplate('6', 8072386699721689080L, 558584926618255167L, 9209857879007215740L, 0.667f, 1),
            new GlyphTemplate('7', 504526363714125823L, 8074392144464429112L, 216225588744029952L, 0.667f, 1),
            new GlyphTemplate('8', 7928552505326168060L, 567735021581836000L, 9218867204538744958L, 0.667f, 1),
            new GlyphTemplate('9', 9081474009941402620L, -504455939647207456L, 4595921705738100750L, 0.667f, 1),
            new GlyphTemplate('/', 558582760897777408L, 8651276311874101308L, 139680874328097760L, 0.368f, 1),
            new GlyphTemplate('%', -8027356749827607794L, -5720962252657338099L, 8128725303663565065L, 1.167f, 1),
            new GlyphTemplate('k', 8288594120352493575L, 9153549161787934520L, -1120403188608463248L, 0.579f, 1),
            new GlyphTemplate('m', 4351549538746234687L, 7189500254368850886L, -4162342252529334724L, 1.286f, 1),
            new GlyphTemplate('2', 1009897573357446136L, 8650853860384833760L, -1097631661120L, 0.64f, 1),
            new GlyphTemplate('3', 1081691254653174780L, 31529527775821936L, 4595922255762415678L, 0.72f, 1),
            new GlyphTemplate('4', 265780563845841792L, -8703079225218590661L, 4036210669329055731L, 0.72f, 1),
            new GlyphTemplate('5', -1148698417644443650L, 63066915374104320L, 2288952796886065166L, 0.72f, 1),
            new GlyphTemplate('6', 3460735349997683192L, 567593223236747008L, 2270936199084892286L, 0.68f, 1),
            new GlyphTemplate('7', 216278395376369663L, 8074673619441139736L, 252263166819960704L, 0.64f, 1),
            new GlyphTemplate('8', -1220492030107466756L, 572212223263837808L, 4595922255762415742L, 0.72f, 1),
            new GlyphTemplate('9', 9081474009807184380L, 72004812656216032L, 2288952794738581518L, 0.64f, 1),
            new GlyphTemplate('%', 1193744245523002126L, -5723427314512803571L, 8128162594202618120L, 1.2f, 1),
            new GlyphTemplate('k', 8576824496504205319L, 9152423262115972920L, -2272339547976691984L, 0.615f, 1),
            new GlyphTemplate('m', 4351539643149973439L, 7189500254368850886L, -4162342252529334724L, 1.368f, 1),
            new GlyphTemplate('1', 27028334387380336L, 6919218289918894086L, -1073735531008L, 0.667f, 1),
            new GlyphTemplate('2', 1009053148544746488L, 8074393106872926432L, -1097900227712L, 0.667f, 1),
            new GlyphTemplate('3', 1009053118475788792L, 31529458519474288L, 2290078694645424142L, 0.697f, 1),
            new GlyphTemplate('4', 247757369243337600L, 518022869746391091L, 3459609144967888883L, 0.727f, 1),
            new GlyphTemplate('5', 8072421338226092030L, 63058119280951040L, 2288952794738319374L, 0.697f, 1),
            new GlyphTemplate('6', 8072421299672039928L, 567583361991964416L, 2270936199084826750L, 0.697f, 1),
            new GlyphTemplate('8', 7928552466524267000L, 531551870410529888L, 2289973072809681022L, 0.697f, 1),
            new GlyphTemplate('9', 9081333238072328696L, 8718915066415417312L, 1136031014867460110L, 0.697f, 1),
            new GlyphTemplate('/', 558578361777000192L, 8651275178002735164L, 67588087328146368L, 0.371f, 1),
            new GlyphTemplate('%', -8027375441795828978L, -5721144721899370227L, 8128162319349881097L, 1.182f, 1),
        };
    }
}
