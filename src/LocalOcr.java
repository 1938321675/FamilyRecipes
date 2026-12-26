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
    int top = fh * (fw < fh ? 52 : 65) / 100;
    int w = 960, h = Math.min(1200, Math.round((fh - top) * 960f / fw));
    if (h < 12) return "";
    Bitmap crop = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    int[] pixels = new int[w * h];
    try {
      new Canvas(crop).drawBitmap(frame, new Rect(0, top, fw, fh), new Rect(0, 0, w, h),
          new Paint(Paint.FILTER_BITMAP_FLAG));
      crop.getPixels(pixels, 0, w, 0, 0, w, h);
    } finally {
      crop.recycle();
    }

    // 白色或黄色字幕常有深色描边。按行统计明暗交界，排除大块高光背景。
    int[] scores = new int[h];
    for (int i = 0; i < pixels.length; i++) {
      int p = pixels[i];
      pixels[i] = Math.min(Color.red(p), Color.green(p));
    }
    for (int y = 0; y < h; y++) {
      for (int x = 4, i = y * w + x; x < w - 4; x++, i++) {
        if (pixels[i] >= 185 && (pixels[i - 4] < 120 || pixels[i + 4] < 120)) scores[y]++;
      }
    }
    int best = 0, first = 0, last = 0;
    for (int y = 0; y < h; y++) {
      if (scores[y] < 16) continue;
      int start = y, end = y, sum = 0;
      while (y < h && y - end <= 4) {
        if (scores[y] >= 16) end = y;
        sum += scores[y++];
      }
      if (end - start >= 11 && end - start <= 100 && sum > best) {
        best = sum;
        first = Math.max(0, start - 3);
        last = Math.min(h, end + 4);
      }
    }
    if (best == 0) return "";

    // 黑字白底，留白避免字形贴边。
    int stride = w + 20, rows = last - first + 20;
    byte[] image = new byte[stride * rows];
    Arrays.fill(image, (byte) 255);
    for (int y = first; y < last; y++)
      for (int x = 0; x < w; x++)
        if (pixels[y * w + x] >= 185) image[(y - first + 10) * stride + x + 10] = 0;
    try {
      api.setImage(image, stride, rows, 1, stride);
      String text = api.getUTF8Text();
      if (text == null || api.meanConfidence() < 45) return "";
      return text.replaceAll("\\s+", "");
    } finally {
      api.clear();
    }
  }

  @Override
  public void close() {
    api.recycle();
  }
}
