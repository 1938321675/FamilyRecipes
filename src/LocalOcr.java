package cn.family.cookbook;

import android.content.Context;
import android.graphics.*;
import com.googlecode.tesseract.android.TessBaseAPI;
import java.io.*;
import java.util.Arrays;

final class LocalOcr implements AutoCloseable {
  private final TessBaseAPI api;

  LocalOcr(Context context) throws Exception {
    File root = new File(context.getNoBackupFilesDir(), "ocr-fast-4.1.0");
    File file = new File(root, "tessdata/chi_sim.traineddata");
    if (!file.isFile()) {
      file.getParentFile().mkdirs();
      File tmp = File.createTempFile("chi", ".tmp", file.getParentFile());
      try {
        try (InputStream in = context.getAssets().open(file.getName());
            OutputStream out = new FileOutputStream(tmp)) {
          byte[] buf = new byte[32768];
          int n;
          while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
        if (!tmp.renameTo(file)) throw new IOException("无法安装简中文字库");
      } finally {
        tmp.delete();
      }
    }
    api = new TessBaseAPI();
    try {
      if (!api.init(root.getPath(), "chi_sim", TessBaseAPI.OEM_LSTM_ONLY))
        throw new IOException("无法加载简中文字库");
    } catch (Exception e) {
      api.recycle();
      throw e;
    }
  }

  String readPage(Bitmap page) {
    int w = page.getWidth(), h = page.getHeight();
    byte[] gray = new byte[w * h];
    byte[] yellow = w >= 300 ? new byte[w * h] : null;
    int[] row = new int[w], dark = new int[h];
    for (int y = 0; y < h; y++) {
      page.getPixels(row, 0, w, 0, y, w, 1);
      for (int x = 0; x < w; x++) {
        int p = row[x];
        int v = (299 * Color.red(p) + 587 * Color.green(p) + 114 * Color.blue(p) + 500) / 1000;
        gray[y * w + x] = (byte) v;
        if (v < 205) dark[y]++;
        int r = Color.red(p), g = Color.green(p);
        if (yellow != null && r >= 175 && g >= 150 && g - Color.blue(p) > 85 && r - g < 50)
          yellow[y * w + x] = 1;
      }
    }
    if (yellow != null) {
      String steps = yellowSteps(gray, yellow, w, h);
      if (!steps.isEmpty()) return steps;
    }
    // 连续照片下方若有三栏说明，按栏读完再换栏，避免整页排版分析横向串行。
    int run = 0, top = 0;
    for (int y = h - 1; y > h / 2; y--) {
      run = dark[y] > w * 4 / 9 ? run + 1 : 0;
      if (run == 8) {
        top = y + run;
        break;
      }
    }
    int auto = TessBaseAPI.PageSegMode.PSM_AUTO;
    if (w < 300 || top < w / 4 || h - top < w / 20) return block(gray, w, h, auto);
    int left = gutter(gray, w, top, w / 3), right = gutter(gray, w, top, 2 * w / 3);
    if (left < 0 || right < 0) return block(gray, w, h, auto);

    // 在说明文字后的留白或横线处分开通栏页脚。
    int bottom = h, blank = 0;
    for (int y = top + w / 16; y < h; y++) {
      blank = dark[y] < w / 100 ? blank + 1 : 0;
      if (blank >= w / 45 || dark[y] > w * 2 / 3) {
        bottom = y - blank / 2;
        break;
      }
    }
    // 浅底深字卡片提亮背景，降低照片纹理干扰。
    for (int i = 0; i < gray.length; i++) gray[i] = (byte) Math.min(255, (gray[i] & 255) * 3 / 2);
    StringBuilder text = new StringBuilder(block(Arrays.copyOf(gray, top * w), w, top, auto));
    int[] edges = {0, left, right, w};
    for (int col = 0; col < 3; col++) {
      int width = edges[col + 1] - edges[col];
      byte[] part = new byte[width * (bottom - top)];
      for (int y = top; y < bottom; y++)
        System.arraycopy(gray, y * w + edges[col], part, (y - top) * width, width);
      String step = block(part, width, bottom - top, TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK);
      if (!step.isEmpty()) text.append('\n').append(step.replace("\n", ""));
    }
    if (h - bottom >= w / 40)
      text.append('\n').append(block(Arrays.copyOfRange(gray, bottom * w, gray.length), w, h - bottom, auto));
    return text.toString().trim();
  }

  // 黄字拼图：只保留紧邻黑描边的笔画，按两栏共同的空白带分排。
  private String yellowSteps(byte[] gray, byte[] ink, int w, int h) {
    int radius = Math.max(3, w / 200), min = Math.max(10, w / 54);
    int[][] count = new int[2][h];
    for (int y = radius; y < h - radius; y++) {
      for (int x = radius; x < w - radius; x++) {
        int i = y * w + x;
        if (ink[i] == 0) continue;
        ink[i] = 0;
        for (int d = 1; d <= radius; d++) {
          if ((gray[i - d] & 255) < 85 || (gray[i + d] & 255) < 85
              || (gray[i - w * d] & 255) < 85 || (gray[i + w * d] & 255) < 85) {
            ink[i] = 1;
            count[x < w / 2 ? 0 : 1][y]++;
            break;
          }
        }
      }
    }
    StringBuilder result = new StringBuilder();
    int start = -1, last = 0;
    for (int y = 0; y <= h; y++) {
      if (y < h && Math.max(count[0][y], count[1][y]) >= min) {
        if (start < 0) start = y;
        last = y;
      }
      if (start < 0 || (y < h && y - last <= w / 25)) continue;
      // 两边都应有文字，且栏缝没有贯穿的字形，避免误切通栏标题。
      int left = 0, right = 0, middle = 0;
      for (int row = start; row <= last; row++) {
        if (count[0][row] >= min) left++;
        if (count[1][row] >= min) right++;
        for (int x = w / 2 - w / 60; x < w / 2 + w / 60; x++) middle += ink[row * w + x];
      }
      if (Math.min(left, right) >= min && middle < (last - start + 1) * w / 300) {
        String a = yellowColumn(ink, w, start, last, 0, w / 2, count[0], min);
        String b = yellowColumn(ink, w, start, last, w / 2, w, count[1], min);
        if (!a.isEmpty() && !b.isEmpty()) result.append(a).append('\n').append(b).append('\n');
      }
      start = -1;
    }
    // 至少一栏出现续行分隔符，避免并排标签覆盖常规整页结果。
    return result.indexOf(" ") < 0 ? "" : result.toString().trim();
  }

  private String yellowColumn(byte[] ink, int w, int start, int last, int from, int to, int[] count, int min) {
    StringBuilder step = new StringBuilder();
    for (int y = start; y <= last; y++) {
      if (count[y] < min) continue;
      int first = y, end = y;
      while (y < last && y - end < 3) {
        if (count[++y] >= min) end = y;
      }
      int height = end - first + 1;
      if (height < 12 || height > w / 12) continue;
      // 保留顿号后的全角空隙，排除左右零散的食材高光。
      int left = from, right = from, begin = from, prev = -w;
      for (int x = from; x < to; x++) {
        int n = 0;
        for (int row = first; row <= end; row++) n += ink[row * w + x];
        if (n < 3) continue;
        if (x - prev > height * 5 / 4) begin = x;
        prev = x;
        if (x + 1 - begin > right - left) {
          left = begin;
          right = x + 1;
        }
      }
      if (right - left < 2 * height) continue;
      // 补回投影阈值可能截掉的笔画边缘，再留白交给原始单行模式。
      first--;
      end++;
      height += 2;
      left = Math.max(from, left - 1);
      right = Math.min(to, right + 1);
      int width = right - left;
      int stride = width + 20;
      byte[] image = new byte[stride * (height + 20)];
      Arrays.fill(image, (byte) 255);
      for (int row = first; row <= end; row++)
        for (int x = left; x < right; x++)
          if (ink[row * w + x] != 0) image[(row - first + 10) * stride + x - left + 10] = 0;
      String line = block(image, stride, height + 20, TessBaseAPI.PageSegMode.PSM_RAW_LINE)
          .replaceAll("\\s+", "");
      if (step.length() == 0) line = line.replaceFirst("^工[.、]", "1.");
      if (!line.isEmpty()) {
        if (step.length() > 0) step.append(' ');
        step.append(line);
      }
    }
    // 仅在黄字步骤中按烹饪搭配纠错。简体字库缺“蚝”“焯”，不能按单字替换。
    return step.toString()
        .replaceAll("(生抽|老抽|料酒|酱油)([、，])是油(?=$|[、， ])", "$1$2蚝油")
        .replaceAll("([大中小]火)类[章煮](?=\\d+(?:分钟|小时))", "$1炖煮")
        .replaceAll("[息炉]水(?=后|捞出)", "焯水")
        .replaceAll("(洗净|撇去|去除)浮[流沪]", "$1浮沫")
        .replace("干阅概", "干辣椒")
        .replaceAll("类至(?=[^，。]{1,8}软烂)", "炖至")
        .replaceAll("([大中小]火)收汗", "$1收汁")
        .replace("防止丫锅", "防止粘锅")
        .replace("汤汁浓币", "汤汁浓稠")
        .replace("软轩入味", "软糯入味");
  }

  private int gutter(byte[] gray, int w, int top, int center) {
    int run = 0, best = 0, pos = -1;
    for (int x = center - w / 30; x <= center + w / 30; x++) {
      int light = 0;
      for (int y = top - w / 4; y < top; y++) if ((gray[y * w + x] & 255) > 210) light++;
      run = light > w * 24 / 100 ? run + 1 : 0;
      if (run >= 2 && run > best) {
        best = run;
        pos = x - run / 2;
      }
    }
    return pos;
  }

  private String block(byte[] gray, int w, int h, int mode) {
    try {
      api.setPageSegMode(mode);
      api.setImage(gray, w, h, 1, w);
      String text = api.getUTF8Text();
      if (text == null || api.meanConfidence() < 40) return "";
      StringBuilder out = new StringBuilder();
      for (String line : text.split("[\\r\\n]+")) {
        line = line.replaceFirst(".收录到《.*$", "").trim()
            .replaceAll("(?<=[一-龥0-9])\\s+(?=[一-龥0-9])", "")
            .replaceAll("(?<=\\d)一(?=\\d)", "～");
        if (pageLine(line)) out.append(line).append('\n');
      }
      return out.toString().trim();
    } finally {
      api.clear();
    }
  }

  private static boolean pageLine(String line) {
    if (line.equals("小红书") || line.matches("^已收录到.*合集$")) return false;
    // 保留短标题、单字食材和用量；过滤图片纹理产生的孤立虚词、单字夹杂英文字母。
    String han = line.replaceAll("[^一-龥]", "");
    if (han.isEmpty()) return line.matches("(?i)\\d[\\d.～~/-]*\\s*(?:kg|g|mg|ml|l|℃|°C|min)");
    if (han.length() > 1 || line.matches(".*\\d.*")) return true;
    if (han.matches("[的了和与向让在是把将也]")) return false;
    if (han.matches("[汤粉汁酱面茶油糖盐醋水蛋肉葱姜蒜奶酒]") || !line.matches(".*[A-Za-z]{2,}.*")) return true;
    return !line.matches(".*(?:\\s|[/|]).*");
  }

  String readPhoto(Bitmap bitmap, boolean screenshot) throws Exception {
    if (screenshot) return VideoFrames.captions(read(bitmap));
    String page = readPage(bitmap).trim();
    // 旧版未记录视频来源。仅对符合抽帧尺寸、整页结果稀少的图片尝试字幕模式。
    if (Math.max(bitmap.getWidth(), bitmap.getHeight()) == 1280 && page.length() < 24) {
      String captions = VideoFrames.captions(read(bitmap));
      if (!captions.isEmpty()) return captions;
      if (page.contains("》") != page.contains("《")) return "";
      if (page.length() <= 2 && VideoFrames.captions(page).isEmpty()) return "";
    }
    return page;
  }

  String read(Bitmap frame) throws Exception {
    api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE);
    int fw = frame.getWidth(), fh = frame.getHeight();
    int w = fw < fh ? 720 : 960, h = Math.min(1600, Math.round(fh * (float) w / fw));
    if (h < 24) return "";
    int[] pixels = new int[w * h];
    Bitmap scaled = frame;
    try {
      if (fw != w || fh != h) {
        scaled = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        new Canvas(scaled).drawBitmap(frame, null, new Rect(0, 0, w, h),
            new Paint(Paint.FILTER_BITMAP_FLAG));
      }
      scaled.getPixels(pixels, 0, w, 0, 0, w, h);
    } finally {
      if (scaled != frame) scaled.recycle();
    }

    // 用深色描边定位字幕，不把高光或整块黄色食物当作字形。
    byte[] mask = new byte[w * h];
    for (int y = Math.max(4, h * 8 / 100); y < Math.min(h - 4, h * 94 / 100); y++) {
      for (int i = y * w + 4; i < (y + 1) * w - 4; i++) {
        int p = pixels[i], r = Color.red(p), g = Color.green(p), b = Color.blue(p);
        boolean yellow = r > 170 && g > 150 && g - b > 65 && r - g < 65;
        if (!yellow && !(y >= h / 2 && r > 185 && g > 185 && b > 185)) continue;
        for (int d = 1; d <= 4; d++) {
          if (dark(pixels[i - d]) || dark(pixels[i + d])
              || dark(pixels[i - w * d]) || dark(pixels[i + w * d])) {
            mask[i] = (byte) (yellow ? 1 : 2);
            break;
          }
        }
      }
    }
    String text = lines(pixels, mask, w, h, 1);
    return text.isEmpty() ? lines(pixels, mask, w, h, 2) : text;
  }

  private static boolean dark(int p) {
    return Color.red(p) < 115 && Color.green(p) < 115 && Color.blue(p) < 115;
  }

  private String lines(int[] pixels, byte[] mask, int w, int h, int color) {
    int[] scores = new int[h];
    for (int i = 0; i < mask.length; i++) if (mask[i] == color) scores[i / w]++;
    StringBuilder result = new StringBuilder();
    int strictEnd = -1;
    for (int y = 0; y < h; y++) {
      if (scores[y] < 14) continue;
      int first = y, last = y;
      while (y < h && y - last <= 3) {
        if (scores[y] >= 14) last = y;
        y++;
      }
      int height = last - first + 1;
      if (height < 12 || height > 104) continue;

      // 按列找连续字组，保留词间距，剔除两侧孤立的杂色。
      int left = 0, right = 0, start = 0, end = -w;
      for (int x = 0; x < w; x++) {
        int count = 0;
        for (int row = first - 3; row <= last + 3; row++)
          if (mask[row * w + x] == color) count++;
        if (count < 2) continue;
        if (x - end > 25) start = x;
        end = x;
        if (start < w * 64 / 100 && end >= w * 36 / 100 && end + 1 - start > right - left) {
          left = start;
          right = end + 1;
        }
      }
      if (right - left < height * 1.6) continue;
      boolean strict = first <= strictEnd;
      String line = recognize(pixels, w, left - 2, first - 4, right - left + 4, height + 8,
          color == 1, strict ? 140 : 85);
      // 背景反光可能把两排黄字连在一起。仅在高字带识别失败时，去掉低饱和度反光再分行一次。
      if (line.isEmpty() && color == 1 && height >= 60 && !strict) {
        strictEnd = last;
        for (int i = first * w; i < (last + 1) * w; i++) {
          if (mask[i] == 1 && Color.green(pixels[i]) - Color.blue(pixels[i]) <= 140) {
            mask[i] = 0;
            scores[i / w]--;
          }
        }
        y = first - 1;
        continue;
      }
      if (!line.isEmpty()) {
        if (result.length() > 0) result.append('\n');
        result.append(line);
      }
    }
    return result.toString();
  }

  private String recognize(int[] pixels, int w, int left, int top, int width, int height, boolean yellow, int contrast) {
    // 黄色食材也可能通过描边筛选，黄字使用更高的置信度门槛。
    int best = yellow ? 60 : 45;
    String line = "";
    // 先分离鲜亮的黄字；置信度低时降低阈值，补回较暗的细笔画。
    for (int pass = 0; pass < (yellow ? 2 : 1) && best < 80; pass++) {
      int threshold = pass == 0 ? 205 : 160;
      byte[] binary = new byte[width * height];
      for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
          int p = pixels[(top + y) * w + left + x];
          int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
          boolean ink = yellow ? r >= threshold && g >= threshold && g - b > contrast && r - g < 50
              : r > 185 && g > 185 && b > 185;
          if (!ink) binary[y * width + x] = 1;
        }
      }
      double scale = pass == 0 ? 0.8 : 0.65;
      int cols = (int) (width * scale), rows = (int) (height * scale);
      int stride = cols + 20;
      byte[] image = new byte[stride * (rows + 20)];
      Arrays.fill(image, (byte) 255);
      // 双线性缩小二值字形以平滑锯齿，周围留白，避免首尾文字贴边。
      for (int y = 0; y < rows; y++) {
        double sy = (y + 0.5) * height / rows - 0.5, dy = sy - (int) sy;
        for (int x = 0; x < cols; x++) {
          double sx = (x + 0.5) * width / cols - 0.5, dx = sx - (int) sx;
          int i = (int) sy * width + (int) sx;
          double a = binary[i] * (1 - dx) + binary[i + 1] * dx;
          double b = binary[i + width] * (1 - dx) + binary[i + width + 1] * dx;
          image[(y + 10) * stride + x + 10] = (byte) (255 * (a * (1 - dy) + b * dy));
        }
      }
      try {
        api.setImage(image, stride, rows + 20, 1, stride);
        String text = api.getUTF8Text();
        int confidence = api.meanConfidence();
        if (text != null && confidence >= best && text.trim().matches(".*[一-龥].*[一-龥].*")) {
          best = confidence;
          line = text.trim().replaceAll("\\s+", " ");
        }
      } finally {
        api.clear();
      }
    }
    return line;
  }

  @Override
  public void close() {
    api.recycle();
  }
}
