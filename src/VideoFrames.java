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
  private static final Pattern NOISE = Pattern.compile(
      "教你做|一学就会|这样做|太好吃|强烈推荐|点赞|点个赞|关注|收藏|转发|评论区|直播间|购物车|小黄车|主页|粉丝团|复制链接|抖音|小红书|快手|https?://|[@＠#＃]");
  private static final Pattern CONTENT = Pattern.compile(
      "[洗切剁拌搅揉抓捞沥倒淋撒捣煮焯炒煎煸炖炸烤蒸焖烫烧腌浸泡撇熬煲]|水开|沸腾|准备|去皮|打散|打发|加入?|放入?|下入|入锅|下锅|热锅|热油|开火|关火|调味|收汁|出锅|装盘|盛出|备用|[大小中]火|分钟|小时|静置|发酵|冷藏|食材|用料|配料|调料|适量|少许|少量|若干|一点点"
          + "|[0-9一二两三四五六七八九十半](?:千克|公斤|克|毫升|升|斤|两|[大茶汤小]?[匙勺]|个|只|颗|根|段|片|块|瓣|把|碗|杯|袋|包|瓶|滴|张|条|棵|枚|粒|朵|秒|度|kg|g|ml|l)", Pattern.CASE_INSENSITIVE);

  static String extract(Context context, File file, Recipe r, boolean screenshots, boolean ocr,
      BooleanSupplier cancelled, Consumer<String> progress) throws Exception {
    check(cancelled);
    if (!screenshots && !ocr) return "未选择截图或识别字幕";
    MediaMetadataRetriever video = new MediaMetadataRetriever();
    List<int[]> pictures = new ArrayList<>();
    Map<String, String> lines = new LinkedHashMap<>();
    boolean failed = false, sparse;
    int decoded = 0;
    try {
      video.setDataSource(file.getAbsolutePath());
      long duration = Long.parseLong(video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
      if (duration <= 0) throw new IOException("无法读取视频时长");
      sparse = duration > MAX_FRAMES * 500L;
      int count = sparse ? MAX_FRAMES : (int) ((duration + 499) / 500);
      if (Build.VERSION.SDK_INT < 27) {
        int w = Integer.parseInt(video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
        int h = Integer.parseInt(video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
        if (w <= 0 || h <= 0 || (long) w * h > 2560 * 1440)
          throw new IOException("Android 8.0 请先将视频缩小到 1080p");
      }
      LocalOcr engine = null;
      if (ocr) {
        try {
          engine = new LocalOcr(context);
        } catch (CancellationException e) {
          throw e;
        } catch (Exception | LinkageError e) {
          failed = true;
        }
      }
      try (LocalOcr reader = engine) {
        int savedBucket = -1;
        for (int i = 0; i < count; i++) {
          check(cancelled);
          if (failed && !screenshots) break;
          if (i % 5 == 0) progress.accept("本地抽帧 " + (i + 1) + "/" + count);
          long ms = sparse ? duration * i / count : i * 500L;
          Bitmap frame = decode(video, ms * 1000);
          if (frame == null) continue;
          try {
            check(cancelled);
            decoded++;
            int bucket = i * MAX_IMAGES / count;
            if (screenshots && bucket != savedBucket) {
              int[] sample = sample(frame);
              if (!similar(pictures, sample)) {
                File image = r.fresh();
                try (FileOutputStream out = new FileOutputStream(image)) {
                  if (!frame.compress(Bitmap.CompressFormat.JPEG, 88, out))
                    throw new IOException("截图保存失败");
                }
                r.images.add(image.getName());
                pictures.add(sample);
                savedBucket = bucket;
              }
            }
            // 同一场景也会换字幕，画面去重只用于选图。
            if (reader != null && !failed) {
              try {
                collect(lines, reader.read(frame));
              } catch (CancellationException e) {
                throw e;
              } catch (Exception | LinkageError e) {
                failed = true;
              }
            }
          } finally {
            frame.recycle();
          }
        }
      }
    } finally {
      video.release();
    }
    check(cancelled);
    if (decoded == 0 && (screenshots || !failed)) throw new IOException("未解码出视频画面");
    r.text = merge(r.text, lines);
    String result = !ocr ? "未开启字幕识别" : failed ? "字幕识别失败" : lines.isEmpty()
        ? "未识别到有效字幕" : "识别到" + lines.size() + "行字幕，请核对用量";
    if (failed && !lines.isEmpty()) result += "，已保留部分字幕";
    if (screenshots) result += "，保留" + pictures.size() + "张截图";
    return result + (sparse ? "（长视频已间隔采样）" : "");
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

  private static void collect(Map<String, String> lines, String text) {
    for (String raw : text.split("[\\r\\n]+")) {
      String line = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC)
          .replaceAll("\\s+", "").replaceFirst("[#@].*$", "");
      String k = key(line);
      if (k.length() < 2 || k.length() > 120 || NOISE.matcher(line).find()
          || !CONTENT.matcher(line).find() || lines.containsKey(k)) continue;
      lines.put(k, line);
    }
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
