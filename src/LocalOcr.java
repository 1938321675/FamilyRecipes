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
      api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE);
    } catch (Exception e) {
      api.recycle();
      throw e;
    }
  }

  String read(Bitmap frame) throws Exception {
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
      String line = recognize(pixels, w, left - 2, first - 4, right - left + 4, height + 8, color == 1);
      if (!line.isEmpty()) {
        if (result.length() > 0) result.append('\n');
        result.append(line);
      }
    }
    return result.toString();
  }

  private String recognize(int[] pixels, int w, int left, int top, int width, int height, boolean yellow) {
    // 黄色食材也可能通过描边筛选，黄字使用更高的置信度门槛。
    int best = yellow ? 59 : 44;
    String line = "";
    // 先分离鲜亮的黄字；置信度低时降低阈值，补回较暗的细笔画。
    for (int pass = 0; pass < (yellow ? 2 : 1) && best < 75; pass++) {
      int threshold = pass == 0 ? 205 : 160;
      byte[] binary = new byte[width * height];
      for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
          int p = pixels[(top + y) * w + left + x];
          int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
          boolean ink = yellow ? r >= threshold && g >= threshold && g - b > 85 && r - g < 50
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
        if (text != null && confidence > best && text.matches(".*[一-龥].*[一-龥].*")) {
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
