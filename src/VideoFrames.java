package cn.family.cookbook;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import java.io.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.*;
import java.util.regex.Pattern;

final class VideoFrames {
  private static final int MAX_FRAMES = 360, MAX_IMAGES = 12, SIDE = 1280;
  private static final int FP_W = 32, FP_H = 12, FP_TOP_ROWS = 3, FP_MAD_TH = 6, FP_ROW_MAD_TH = 14;
  private static final Pattern NOISE = Pattern.compile(
      "教你做|一学就会|这样做|太好吃|强烈推荐|点赞|点个赞|关注|收藏|转发|评论区|直播间|购物车|小黄车|主页|粉丝团|复制链接|抖音|小红书|快手|https?://|[@＠#＃]");
  private static final Pattern CONTENT = Pattern.compile(
      "[洗切剁拌搅揉抓捞沥倒淋撒捣煮焯炒煎煸炖炸烤蒸焖烫烧腌浸泡撇熬煲]|水开|沸腾|准备|去皮|打散|打发|加入?|放入?|下入|入锅|下锅|热锅|热油|开火|关火|调味|收汁|出锅|装盘|盛出|备用|[大小中]火|分钟|小时|静置|发酵|冷藏|食材|用料|配料|调料|适量|少许|少量|若干|一点点"
          + "|[0-9一二两三四五六七八九十半](?:千克|公斤|克|毫升|升|斤|两|[大茶汤小]?[匙勺]|个|只|颗|根|段|片|块|瓣|把|碗|杯|袋|包|瓶|滴|张|条|棵|枚|粒|朵|秒|度|kg|g|ml|l)", Pattern.CASE_INSENSITIVE);

  static String extract(Context context, File file, Recipe r, boolean screenshots, boolean ocr,
      BooleanSupplier cancelled, Consumer<String> progress) throws Exception {
    return extract(context, file, r, screenshots, ocr, cancelled, progress, false);
  }

  static String extract(Context context, File file, Recipe r, boolean screenshots, boolean ocr,
      BooleanSupplier cancelled, Consumer<String> progress, boolean autoDetect) throws Exception {
    check(cancelled);
    if (!screenshots && !ocr) return "未选择截图或识别字幕";
    MediaMetadataRetriever video = new MediaMetadataRetriever();
    List<int[]> pictures = new ArrayList<>();
    Map<String, String> lines = new LinkedHashMap<>();
    boolean initFailed = false, sparse;
    int decoded = 0, ocrAttempts = 0, ocrFails = 0;
    String ocrErr = null;
    try {
      video.setDataSource(file.getAbsolutePath());
      long duration = parseLong(video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
      if (duration <= 0) throw new IOException("无法读取视频时长");
      sparse = duration > MAX_FRAMES * 500L;
      int count = sparse ? MAX_FRAMES : (int) ((duration + 499) / 500);
      if (Build.VERSION.SDK_INT < 27) {
        long w = parseLong(video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
        long h = parseLong(video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
        if (w <= 0 || h <= 0 || w * h > 2560L * 1440L)
          throw new IOException("Android 8.0 请先将视频缩小到 1080p");
      }
      LocalOcr engine = null;
      if (ocr) {
        try {
          engine = new LocalOcr(context);
        } catch (CancellationException e) {
          throw e;
        } catch (Exception | LinkageError e) {
          initFailed = true;
          ocrErr = briefErr(e);
        }
      }
      try (LocalOcr reader = engine) {
        int savedBucket = -1, captionBucket = -1;
        byte[] lastOcrFp = null;
        int[] fpRow = null;
        for (int i = 0; i < count; i++) {
          check(cancelled);
          if (initFailed && !screenshots) break;
          if (i % 5 == 0) progress.accept("本地抽帧 " + (i + 1) + "/" + count);
          long ms = sparse ? duration * i / count : i * 500L;
          Bitmap frame = decode(video, ms * 1000);
          if (frame == null) continue;
          try {
            check(cancelled);
            decoded++;
            int before = lines.size();
            int bucket = i * MAX_IMAGES / count;
            boolean caption = false;
            if (reader != null) {
              int fw = frame.getWidth();
              if (fpRow == null || fpRow.length < fw) fpRow = new int[Math.max(1, fw)];
              byte[] fp = captionFingerprint(frame, fpRow);
              // 首帧必跑 OCR；新分段首帧强制刷新以保持代表图逻辑；静止字幕区跳过冗余 OCR。
              boolean forceOcr = lastOcrFp == null || (screenshots && bucket != savedBucket);
              if (forceOcr || !sameCaptionRegion(lastOcrFp, fp)) {
                ocrAttempts++;
                try {
                  caption = collect(lines, reader.read(frame));
                  if (fp != null) lastOcrFp = fp;
                } catch (CancellationException e) {
                  throw e;
                } catch (Exception | LinkageError e) {
                  ocrFails++;
                  if (ocrErr == null) ocrErr = briefErr(e);
                }
              }
            }
            // 每段先留代表图；首次出现新字幕时替换无字图，重复字幕不再截图。
            if (!screenshots || bucket == captionBucket) continue;
            if (caption ? lines.size() == before : bucket == savedBucket) continue;
            int[] pixels = sample(frame);
            if (!caption && similar(pictures, pixels)) continue;
            boolean replace = bucket == savedBucket;
            File image = replace ? new File(r.dir, r.images.get(r.images.size() - 1)) : r.fresh(true);
            try (FileOutputStream out = new FileOutputStream(image)) {
              if (!frame.compress(Bitmap.CompressFormat.JPEG, 88, out))
                throw new IOException("截图保存失败");
            }
            if (replace) pictures.set(pictures.size() - 1, pixels);
            else {
              r.images.add(image.getName());
              pictures.add(pixels);
            }
            savedBucket = bucket;
            if (caption) captionBucket = bucket;
          } finally {
            frame.recycle();
          }
        }
      }
    } finally {
      video.release();
    }
    check(cancelled);
    if (decoded == 0 && (screenshots || !initFailed)) throw new IOException("未解码出视频画面");
    if (r.rawText.isEmpty() && r.text != null && !r.text.isEmpty()) r.rawText = r.text;
    String captionsText = String.join("\n", lines.values());
    r.videoCaptions = captionsText;
    if (autoDetect && !r.isTip() && !captionsText.isEmpty()
        && Import.looksLikeTip(r.title, r.rawText + "\n" + captionsText)) {
      r.kind = "tip";
    }
    r.text = r.isTip() ? mergeTip(r.rawText, r.videoCaptions) : merge(r.rawText, lines);
    boolean ocrFailed = ocr && (initFailed || (ocrFails > 0 && (ocrFails == ocrAttempts || lines.isEmpty())));
    String result = !ocr ? "未开启字幕识别"
        : ocrFailed ? ("字幕识别失败" + (ocrErr == null || ocrErr.isEmpty() ? "" : "（" + ocrErr + "）"))
        : lines.isEmpty() ? "未识别到有效字幕" : "识别到" + lines.size() + "行字幕" + (r.isTip() ? "" : "，请核对用量");
    if (screenshots) result += "，保留" + pictures.size() + "张截图";
    return result + (sparse ? "（长视频已间隔采样）" : "");
  }

  private static long parseLong(String s) {
    if (s == null) return 0L;
    try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0L; }
  }

  private static String briefErr(Throwable e) {
    String m = e == null ? null : e.getMessage();
    if (m != null) m = m.replaceAll("\\s+", " ").trim();
    if (m == null || m.isEmpty()) m = e == null ? "未知错误" : e.getClass().getSimpleName();
    return m.length() > 40 ? m.substring(0, 40) + "…" : m;
  }

  private static void check(BooleanSupplier cancelled) {
    if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
      throw new CancellationException();
  }

  private static Bitmap decode(MediaMetadataRetriever video, long us) {
    int option = MediaMetadataRetriever.OPTION_CLOSEST;
    if (Build.VERSION.SDK_INT >= 27) return video.getScaledFrameAtTime(us, option, SIDE, SIDE);
    Bitmap full = video.getFrameAtTime(us, option);
    if (full == null) return null;
    int w = full.getWidth(), h = full.getHeight(), side = Math.max(w, h);
    if (side <= SIDE) return full;
    try {
      return Bitmap.createScaledBitmap(full, Math.max(1, w * SIDE / side), Math.max(1, h * SIDE / side), true);
    } finally {
      full.recycle();
    }
  }

  private static byte[] captionFingerprint(Bitmap frame, int[] rowBuf) {
    int fw = frame.getWidth(), fh = frame.getHeight();
    if (fw <= 0 || fh <= 0 || rowBuf == null || rowBuf.length < fw) return null;
    byte[] fp = new byte[FP_W * FP_H];
    int idx = 0;
    for (int r = 0; r < FP_H; r++) {
      // 顶部标题带(6%~22%)占 3 行，底部字幕高频区(55%~98%)占 9 行。
      int y = r < FP_TOP_ROWS
          ? fh * (6 + r * 8) / 100
          : fh * (55 + (r - FP_TOP_ROWS) * 43 / (FP_H - FP_TOP_ROWS - 1)) / 100;
      y = Math.max(0, Math.min(fh - 1, y));
      frame.getPixels(rowBuf, 0, fw, 0, y, fw, 1);
      for (int c = 0; c < FP_W; c++) {
        int x = (c * 2 + 1) * fw / (FP_W * 2);
        int p = rowBuf[x];
        int v = (299 * ((p >> 16) & 255) + 587 * ((p >> 8) & 255) + 114 * (p & 255) + 500) / 1000;
        fp[idx++] = (byte) v;
      }
    }
    return fp;
  }

  private static boolean sameCaptionRegion(byte[] prev, byte[] cur) {
    if (prev == null || cur == null || prev.length != cur.length) return false;
    int total = 0;
    for (int r = 0; r < FP_H; r++) {
      int rowDiff = 0, base = r * FP_W;
      for (int c = 0; c < FP_W; c++) rowDiff += Math.abs((prev[base + c] & 255) - (cur[base + c] & 255));
      if (rowDiff >= FP_W * FP_ROW_MAD_TH) return false;
      total += rowDiff;
    }
    return total < prev.length * FP_MAD_TH;
  }

  private static int[] sample(Bitmap frame) {
    Bitmap small = Bitmap.createScaledBitmap(frame, 16, 16, true);
    int[] pixels = new int[256];
    small.getPixels(pixels, 0, 16, 0, 0, 16, 16);
    if (small != frame) small.recycle();
    return pixels;
  }

  private static boolean similar(List<int[]> pictures, int[] pixels) {
    for (int[] old : pictures) {
      int diff = 0;
      for (int i = 0; i < pixels.length; i++)
        for (int shift = 0; shift <= 16; shift += 8)
          diff += Math.abs(((pixels[i] >> shift) & 255) - ((old[i] >> shift) & 255));
      if (diff < pixels.length * 3 * 15) return true;
    }
    return false;
  }

  private static String key(String line) {
    return line.toLowerCase(Locale.ROOT).replaceAll("[\\s，,。！!；;：:、]", "");
  }

  private static String normKey(String line) {
    return key(line).replaceAll("^[-=_]+|[-=_]+$", "").replaceAll("[-=_]+", "");
  }

  private static int editDistance(String a, String b) {
    int n = a.length(), m = b.length();
    int[] prev = new int[m + 1], cur = new int[m + 1];
    for (int j = 0; j <= m; j++) prev[j] = j;
    for (int i = 1; i <= n; i++) {
      cur[0] = i;
      char ca = a.charAt(i - 1);
      for (int j = 1; j <= m; j++) {
        int cost = ca == b.charAt(j - 1) ? 0 : 1;
        cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
      }
      int[] tmp = prev; prev = cur; cur = tmp;
    }
    return prev[m];
  }

  private static int captionScore(String line) {
    int score = 0;
    java.util.regex.Matcher cm = CONTENT.matcher(line);
    while (cm.find()) score += 2;
    java.util.regex.Matcher im = INGREDIENT.matcher(line);
    while (im.find()) score += 2;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '-' || c == '=' || c == '_') score -= 3;
      else if ("烂精倘羡灿藉蒋汗".indexOf(c) >= 0) score -= 2;
    }
    if (line.matches("^[和与].*")) score -= 1;
    return score;
  }

  private static final Pattern INGREDIENT = Pattern.compile(
      "生抽|老抽|味精|鸡精|料酒|蚝油|酱油|香油|食用油|淀粉|生粉|[黑白]?胡椒粉?|花椒粉?|辣椒粉?|"
          + "白糖|白砂糖|冰糖|陈醋|白醋|香醋|食盐|鸡蛋|豆腐|葱姜水|蒜水|蒜末|葱花|姜末|[葱姜蒜盐糖醋油水]");

  // 截图和视频共用字幕过滤，避免把水印、孤字当成可覆盖校对结果的正文。
  static String captions(String text) {
    Map<String, String> lines = new LinkedHashMap<>();
    collect(lines, text);
    return String.join("\n", lines.values());
  }

  private static String fixOcr(String s) {
    return LocalOcr.fixCookingText(s);
  }

  private static String digitKey(String line) {
    StringBuilder sb = new StringBuilder();
    java.util.regex.Matcher m = Pattern.compile("\\d+").matcher(line);
    while (m.find()) {
      if (sb.length() > 0) sb.append(',');
      sb.append(m.group());
    }
    return sb.toString();
  }

  static String cleanBody(String text) {
    return cleanBody(text, null);
  }

  // 温和清理老菜谱正文：保留空行、列表项与普通内容，仅纠错并合并相邻窗口内的OCR重复抖动行。
  static String cleanBody(String text, int[] stats) {
    if (stats != null && stats.length >= 2) { stats[0] = 0; stats[1] = 0; }
    if (text == null || text.isEmpty()) return "";
    String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
    String[] lines = normalized.split("\n", -1);
    List<String> out = new ArrayList<>(lines.length);
    List<Integer> recent = new ArrayList<>();
    boolean inList = false;
    for (int lineIdx = 0; lineIdx < lines.length; lineIdx++) {
      String raw = lines[lineIdx];
      String trimmed = raw.trim();
      if (trimmed.isEmpty()) {
        out.add(raw);
        continue;
      }
      if (trimmed.matches(".*(?:食材|用料|材料|主料|配料|辅料|调料|调味品|调味料|腌料)\\s*[:：]?$")) inList = true;
      else if (trimmed.matches(".*(?:做法|步骤|制作方法|制作过程|Tips|小贴士|小技巧).*")) inList = false;
      boolean paren = trimmed.matches("^[(（].*[)）]$");
      boolean bullet = trimmed.matches("^[*•·]\\s*.*") || trimmed.matches("^[-=_]\\s+.*");
      boolean prevDash = lineIdx > 0 && lines[lineIdx - 1].trim().startsWith("-");
      boolean nextDash = lineIdx + 1 < lines.length && lines[lineIdx + 1].trim().startsWith("-");
      boolean dashListItem = trimmed.startsWith("-") && (inList || prevDash || nextDash);
      String cleaned = raw;
      if (!paren) {
        String stripped = trimmed.replaceAll("(?<=[^\\s\\-=_])[-=_]+$", "");
        if (!dashListItem) stripped = stripped.replaceAll("^[-=_]+(?=[^\\s\\-=_])", "");
        String fixed = fixOcr(stripped);
        if (!fixed.equals(trimmed)) {
          cleaned = fixed;
          if (stats != null && stats.length >= 2) stats[0]++;
        }
      }
      String nk = normKey(cleaned);
      if (paren || inList || bullet || dashListItem || nk.length() < 4) {
        out.add(cleaned);
        continue;
      }
      String dk = digitKey(cleaned);
      int matchedIdx = -1;
      for (int i = Math.max(0, recent.size() - 6); i < recent.size(); i++) {
        int idx = recent.get(i);
        String old = out.get(idx);
        String onk = normKey(old);
        if (onk.length() < 4 || !dk.equals(digitKey(old))) continue;
        int maxLen = Math.max(nk.length(), onk.length());
        int minLen = Math.min(nk.length(), onk.length());
        int dist = editDistance(nk, onk);
        if (1.0 - (double) dist / maxLen >= 0.65 || (minLen >= 5 && dist <= 2)) {
          matchedIdx = idx;
          break;
        }
      }
      if (matchedIdx >= 0) {
        if (captionScore(cleaned) > captionScore(out.get(matchedIdx))) out.set(matchedIdx, cleaned);
        if (stats != null && stats.length >= 2) stats[1]++;
      } else {
        recent.add(out.size());
        out.add(cleaned);
      }
    }
    return String.join("\n", out);
  }

  private static boolean collect(Map<String, String> lines, String text) {
    boolean caption = false;
    for (String raw : text.split("[\\r\\n]+")) {
      String spaced = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC)
          .replaceFirst("[#@].*$", "").trim();
      spaced = fixOcr(spaced);
      String line = spaced.replaceAll("\\s+", "");
      String k = key(line);
      if (k.isEmpty() || k.length() > 120 || NOISE.matcher(line).find()) continue;
      // 仅在短食材词组成的列表里把空格转成顿号，不能拆开“排骨 500 克”。
      String[] words = spaced.split("[\\s、,+;]+");
      boolean list = words.length > 0;
      for (String word : words) {
        if (INGREDIENT.matcher(word).matches()) continue;
        if (words.length == 1 || !word.matches("[一-龥]{1,4}[粉油醋酱糖盐酒椒汁肉蛋菜菇葱姜蒜]")) {
          list = false;
          break;
        }
      }
      if (list && words.length > 1) line = String.join("、", words);
      // “速泡”“免泡”是食材属性，不单独作为操作步骤的依据。
      else if (k.length() < 2 || !CONTENT.matcher(line.replaceAll("[速免]泡", "")).find()) {
        if (list && k.length() >= 2) line = "• " + line;
        else if (!line.matches("调(?:个|制)?料汁:?")) continue;
      }
      caption = true;
      if (lines.containsKey(k)) {
        if (captionScore(line) > captionScore(lines.get(k))) lines.put(k, line);
        continue;
      }
      String nk = normKey(line);
      String matched = null;
      if (nk.length() >= 4) {
        String dk = digitKey(line);
        List<String> keys = new ArrayList<>(lines.keySet());
        for (int i = Math.max(0, keys.size() - 6); i < keys.size(); i++) {
          String ok = keys.get(i);
          String old = lines.get(ok);
          String onk = normKey(old);
          if (onk.length() < 4 || !dk.equals(digitKey(old))) continue;
          int maxLen = Math.max(nk.length(), onk.length());
          int minLen = Math.min(nk.length(), onk.length());
          int dist = editDistance(nk, onk);
          if (1.0 - (double) dist / maxLen >= 0.65 || (minLen >= 5 && dist <= 2)) {
            matched = ok;
            break;
          }
        }
      }
      if (matched != null) {
        if (captionScore(line) > captionScore(lines.get(matched))) lines.put(matched, line);
      } else {
        lines.put(k, line);
      }
    }
    return caption;
  }

  static String merge(String original, String captionsText) {
    Map<String, String> lines = new LinkedHashMap<>();
    if (captionsText != null) {
      for (String raw : captionsText.split("[\\r\\n]+")) {
        String t = raw.trim();
        String k = key(t);
        if (!t.isEmpty() && !k.isEmpty()) lines.put(k, t);
      }
    }
    return merge(original == null ? "" : original, lines);
  }

  static String mergeTip(String original, String captionsText) {
    String raw = original == null ? "" : original.replace("\r\n", "\n").replace("\r", "\n").trim();
    String caps = captionsText == null ? "" : captionsText.replace("\r\n", "\n").replace("\r", "\n").trim();
    if (caps.isEmpty()) return raw;
    if (raw.isEmpty()) return caps;
    // 清理后有效中文 >= 120 字或已能提取 >= 3 条要点时正文优先，不追加冗余字幕。
    int han = 0;
    for (String line : raw.split("\\n+")) {
      String t = line.replaceAll("(?:\\s*[#＃][^#＃\\s]+[#＃]?)+$", "").trim();
      if (t.isEmpty() || NOISE.matcher(t).find()) continue;
      for (int i = 0; i < t.length(); i++) {
        char c = t.charAt(i);
        if (c >= '\u4e00' && c <= '\u9fa5') han++;
      }
    }
    if (han >= 120 || Import.tipPoints(raw, Collections.emptyList(), Collections.emptyMap()).size() >= 3) {
      return raw;
    }
    Set<String> known = new HashSet<>();
    for (String line : raw.split("\\n+")) {
      String k = key(line);
      if (!k.isEmpty()) known.add(k);
    }
    StringBuilder out = new StringBuilder(raw);
    for (String line : caps.split("\\n+")) {
      String t = line.trim();
      String k = key(t);
      if (t.isEmpty() || k.isEmpty() || NOISE.matcher(t).find() || known.contains(k) || raw.contains(t)) continue;
      boolean dup = false;
      for (String ex : known) {
        if (ex.length() >= 4 && (ex.contains(k) || k.contains(ex))) { dup = true; break; }
      }
      if (dup) continue;
      known.add(k);
      out.append('\n').append(t);
    }
    return out.toString();
  }

  private static String merge(String original, Map<String, String> lines) {
    StringBuilder out = new StringBuilder();
    Set<String> known = new HashSet<>();
    boolean foodList = false;
    for (String raw : original.split("[\\r\\n]+")) {
      String line = raw.trim();
      if (line.isEmpty()) continue;
      // 原说明保留可编辑；清单解析会忽略括号内的推广文案。
      int hash = line.indexOf('#');
      String body = hash < 0 ? line : line.substring(0, hash).trim();
      // 按行判断，菜名中的“煲”等字不应让其他行的宣传语进入清单。
      if (body.matches("(?:食材准备|准备食材|所需食材|食材|用料|材料|主料|配料|辅料|调料|调味料|腌料)\\s*(?:[：:].*)?"))
        foodList = true;
      boolean method = body.matches("(?:做法|步骤|制作步骤|烹饪步骤|详细步骤|制作方法|制作过程).*");
      if (method) foodList = false;
      boolean descriptionOnly = !foodList && !method && !CONTENT.matcher(body).find();
      known.add(key(body));
      for (String part : body.split("(?<=[，,。！!；;])")) {
        if (part.isEmpty()) continue;
        if (descriptionOnly || NOISE.matcher(part).find()) out.append('（').append(part).append('）');
        else {
          known.add(key(part));
          out.append(part);
        }
      }
      if (hash >= 0) out.append('（').append(line.substring(hash)).append('）');
      out.append('\n');
    }
    for (Map.Entry<String, String> e : lines.entrySet())
      if (!known.contains(e.getKey())) out.append(e.getValue()).append('\n');
    return out.toString().trim();
  }
}
