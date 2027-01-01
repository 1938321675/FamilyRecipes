package cn.family.cookbook;

import android.content.Context;
import android.graphics.*;
import com.googlecode.tesseract.android.TessBaseAPI;
import java.io.*;
import java.util.*;

final class LocalOcr implements AutoCloseable {
  private static final int MAX_PAGE_PIXELS = 2_200_000, MAX_PAGE_SIDE = 6000;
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

  private static Bitmap scaleForPage(Bitmap src) {
    int w = src.getWidth(), h = src.getHeight();
    long area = (long) w * h;
    int maxSide = Math.max(w, h);
    if (area <= MAX_PAGE_PIXELS && maxSide <= MAX_PAGE_SIDE) return src;
    double scale = Math.min(Math.sqrt((double) MAX_PAGE_PIXELS / area), (double) MAX_PAGE_SIDE / maxSide);
    return Bitmap.createScaledBitmap(src, Math.max(1, (int) Math.round(w * scale)),
        Math.max(1, (int) Math.round(h * scale)), true);
  }

  String readPage(Bitmap page) {
    if (page == null || page.getWidth() <= 0 || page.getHeight() <= 0) return "";
    Bitmap work = scaleForPage(page);
    try {
      return readPageScaled(work);
    } finally {
      if (work != page) work.recycle();
    }
  }

  private String readPageScaled(Bitmap page) {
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
      String steps = yellowSteps(page, gray, yellow, w, h);
      if (!steps.isEmpty()) return steps;
      steps = whiteSteps(page, gray, yellow, dark, w, h);
      yellow = null;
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
    if (w < 300 || top < w / 4 || h - top < w / 20) return cardOrBlock(page, gray, w, h, auto);
    int left = gutter(gray, w, top, w / 3), right = gutter(gray, w, top, 2 * w / 3);
    if (left < 0 || right < 0) return cardOrBlock(page, gray, w, h, auto);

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
  private String yellowSteps(Bitmap page, byte[] gray, byte[] ink, int w, int h) {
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
    int start = -1, last = 0, bands = 0;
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
        String a = yellowColumn(page, ink, w, h, start, last, 0, w / 2, count[0], min);
        String b = yellowColumn(page, ink, w, h, start, last, w / 2, w, count[1], min);
        if (!a.isEmpty() || !b.isEmpty()) {
          bands++;
          if (!a.isEmpty()) result.append(a).append('\n');
          if (!b.isEmpty()) result.append(b).append('\n');
        }
      }
      start = -1;
    }
    // 至少两排或一栏出现续行分隔符，避免单排并排标签覆盖常规整页结果。
    return (bands < 2 && result.indexOf(" ") < 0) ? "" : result.toString().trim();
  }

  private String yellowColumn(Bitmap page, byte[] ink, int w, int h, int start, int last, int from, int to, int[] count, int min) {
    StringBuilder step = new StringBuilder();
    int[] dx4 = {-1, 1, 0, 0}, dy4 = {0, 0, -1, 1};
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
      // 补回投影阈值可能截掉的笔画边缘，并做好边界钳位。
      first = Math.max(0, first - 1);
      end = Math.min(h - 1, end + 1);
      height = end - first + 1;
      left = Math.max(from, left - 1);
      right = Math.min(to, right + 1);
      int width = right - left;
      int[] rgb = new int[width * height];
      page.getPixels(rgb, 0, width, left, first, width, height);

      // 框内有界 BFS 填实粗体黄字内部，避免描边搜索半径不足造成空心双线。
      byte[] box = new byte[width * height];
      int[] queue = new int[width * height];
      int head = 0, tail = 0;
      for (int row = 0; row < height; row++) {
        int base = (first + row) * w + left;
        for (int x = 0; x < width; x++) {
          if (ink[base + x] != 0) {
            int idx = row * width + x;
            box[idx] = 1;
            queue[tail++] = idx;
          }
        }
      }
      int maxSteps = Math.max(4, height / 5);
      for (int s = 0; s < maxSteps && head < tail; s++) {
        for (int levelEnd = tail; head < levelEnd; ) {
          int cur = queue[head++], cx = cur % width, cy = cur / width;
          for (int d = 0; d < 4; d++) {
            int nx = cx + dx4[d], ny = cy + dy4[d];
            if (nx < 0 || nx >= width || ny < 0 || ny >= height) continue;
            int ni = ny * width + nx;
            if (box[ni] != 0) continue;
            int p = rgb[ni], r = Color.red(p), g = Color.green(p);
            if (r >= 175 && g >= 150 && g - Color.blue(p) > 60 && r - g < 50) {
              box[ni] = 1;
              queue[tail++] = ni;
            }
          }
        }
      }

      double shear = estimateShear(box, width, height);
      int extra = (int) Math.ceil(Math.abs(shear) * height * 0.5) + 4;
      int srcW = width + 2 * extra;
      float[] src = new float[srcW * height];
      Arrays.fill(src, 255f);
      for (int row = 0; row < height; row++) {
        for (int x = 0; x < width; x++) {
          int idx = row * width + x;
          if (box[idx] == 0) continue;
          int p = rgb[idx];
          int lum = Math.min(Color.red(p), Color.green(p));
          float t = Math.max(0f, Math.min(1f, (lum - 155f) / 75f));
          src[row * srcW + x + extra] = 255f * (1f - t);
        }
      }

      double scale = Math.max(0.8, Math.min(1.8, 44.0 / height));
      int pad = 20;
      int outW = Math.max(1, (int) Math.round(width * scale));
      int outH = Math.max(1, (int) Math.round(height * scale));
      int stride = outW + pad * 2;
      byte[] image = new byte[stride * (outH + pad * 2)];
      Arrays.fill(image, (byte) 255);
      for (int dy = 0; dy < outH; dy++) {
        double fy = (dy + 0.5) / scale - 0.5;
        int y0 = (int) Math.floor(fy);
        if (y0 < 0 || y0 > height - 2) continue;
        double wy = fy - y0, shiftX = (height * 0.5 - fy) * shear + extra;
        for (int dx = 0; dx < outW; dx++) {
          double fx = (dx + 0.5) / scale - 0.5 + shiftX;
          int x0 = (int) Math.floor(fx);
          if (x0 < 0 || x0 > srcW - 2) continue;
          double wx = fx - x0;
          int i0 = y0 * srcW + x0;
          double topV = src[i0] * (1.0 - wx) + src[i0 + 1] * wx;
          double botV = src[i0 + srcW] * (1.0 - wx) + src[i0 + srcW + 1] * wx;
          int v = (int) Math.round(topV * (1.0 - wy) + botV * wy);
          image[(dy + pad) * stride + dx + pad] = (byte) Math.max(0, Math.min(255, v));
        }
      }
      String line = block(image, stride, outH + pad * 2, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE)
          .replaceAll("\\s+", "");
      if (step.length() == 0) line = line.replaceFirst("^工[.、]", "1.");
      if (!line.isEmpty()) {
        if (step.length() > 0) step.append(' ');
        step.append(line);
      }
    }
    return fixCookingText(step.toString());
  }

  // 白字黑描边拼图：双侧黑描边定位 + 黑边包裹连通域去噪，按排左后右合为一行一步并保留跨栏末行。
  private String whiteSteps(Bitmap page, byte[] gray, byte[] ink, int[] dark, int w, int h) {
    if (h < 300) return "";
    long nonLight = 0;
    for (int y = 0; y < h; y++) nonLight += dark[y];
    if (nonLight < (long) w * h * 15 / 100) return "";
    boolean photo = nonLight >= (long) w * h * 45 / 100;
    Arrays.fill(ink, (byte) 0);
    // 同一次扫描保留拼图原半径的笔画，另统计大字字幕的宽笔画。
    int small = Math.max(4, w / 180), rLim = Math.max(5, w / 85), min = Math.max(12, w / 54), mid = w / 2;
    int[] captions = new int[h];
    int gapHalf = Math.max(8, w / 60), minBand = Math.max(10, w / 90), rowGap = Math.max(24, w / 20);
    int[] row = new int[w], countL = new int[h], countR = new int[h], countM = new int[h];
    for (int y = 0; y < h; y++) {
      if (!photo) {
        int black = 0;
        for (int x = mid; x < w; x++) if ((gray[y * w + x] & 255) < 85) black++;
        if (black < w / 40) continue;
      }
      page.getPixels(row, 0, w, 0, y, w, 1);
      for (int x = photo ? 0 : mid, base = y * w; x < w; x++) {
        int p = row[x], r = Color.red(p), g = Color.green(p), b = Color.blue(p);
        int lo = Math.min(r, Math.min(g, b)), hi = Math.max(r, Math.max(g, b));
        if (lo < 190 || hi - lo > 40) continue;
        boolean hl = false, hr = false, hu = false, hd = false;
        int limL = Math.min(rLim, x), limR = Math.min(rLim, w - 1 - x), limU = Math.min(rLim, y), limD = Math.min(rLim, h - 1 - y);
        for (int d = 1; d <= rLim; d++) {
          if (!hl && d <= limL && (gray[base + x - d] & 255) < 85) hl = true;
          if (!hr && d <= limR && (gray[base + x + d] & 255) < 85) hr = true;
          if (!hu && d <= limU && (gray[base + x - w * d] & 255) < 85) hu = true;
          if (!hd && d <= limD && (gray[base + x + w * d] & 255) < 85) hd = true;
          if ((hl && hr) || (hu && hd)) {
            captions[y]++;
            ink[base + x] = (byte) (d <= small ? 1 : 2);
            if (d <= small) {
              if (x < mid) countL[y]++; else countR[y]++;
              if (x >= mid - gapHalf && x < mid + gapHalf) countM[y]++;
            }
            break;
          }
        }
      }
    }
    StringBuilder result = new StringBuilder();
    int start = -1, last = 0, pairBands = 0, steps = 0;
    for (int y = 0; y <= h; y++) {
      if (y < h && Math.max(countL[y], countR[y]) >= min) { if (start < 0) start = y; last = y; }
      if (start < 0 || (y < h && y - last <= rowGap)) continue;
      int leftRows = 0, rightRows = 0, midInk = 0;
      for (int yy = start; yy <= last; yy++) {
        if (countL[yy] >= min) leftRows++;
        if (countR[yy] >= min) rightRows++;
        midInk += countM[yy];
      }
      if (Math.min(leftRows, rightRows) >= minBand) {
        if (midInk < (last - start + 1) * w / 300) {
          String a = whiteCell(page, ink, w, h, start, last, 0, mid, countL, min, false, false);
          String b = whiteCell(page, ink, w, h, start, last, mid, w, countR, min, false, false);
          if (!a.isEmpty() || !b.isEmpty()) {
            pairBands++;
            if (!a.isEmpty()) { steps++; result.append(a).append('\n'); }
            if (!b.isEmpty()) { steps++; result.append(b).append('\n'); }
          }
        } else {
          int[] both = new int[last - start + 1];
          for (int yy = start; yy <= last; yy++) both[yy - start] = countL[yy] + countR[yy];
          String full = whiteCell(page, ink, w, h, start, last, 0, w, both, min, true, false);
          if (!full.isEmpty()) { steps++; result.append(full).append('\n'); }
        }
      }
      start = -1;
    }
    if (pairBands >= 1 && steps >= (pairBands >= 2 ? 2 : 3)) return result.toString().trim();
    return whiteCell(page, ink, w, h, 0, h - 1, photo ? 0 : mid, w, captions, Math.max(12, w / 45), true, true);
  }

  private String whiteCell(Bitmap page, byte[] ink, int w, int h, int start, int last,
      int from, int to, int[] counts, int min, boolean cross, boolean caption) {
    List<int[]> lines = new ArrayList<>();
    int base = cross ? start : 0;
    for (int y = start; y <= last; y++) {
      if (counts[y - base] < min) continue;
      int first = y, end = y;
      while (y < last && counts[y + 1 - base] >= min) end = ++y;
      int lh = end - first + 1;
      if (caption && (lh < Math.max(18, w / 28) || (from == 0 && first > h / 3 && end < h * 2 / 3))) continue;
      if (lh >= Math.max(14, w / 72) && lh <= w / (caption ? 9 : 12)) lines.add(new int[] {first, end});
    }
    if (caption && (lines.size() > 10 || (from > 0 && lines.size() < 2))) return "";
    int previous = -1, recognized = 0;
    StringBuilder step = new StringBuilder();
    for (int i = 0; i < lines.size(); i++) {
      int[] ln = lines.get(i);
      int first = ln[0], end = ln[1], lh = end - first + 1, gap = Math.max(lh, 24);
      int left = from, right = from, begin = from, prev = -w;
      for (int x = from; x < to; x++) {
        int n = 0;
        for (int yy = first; yy <= end; yy++) {
          byte stroke = ink[yy * w + x];
          if (stroke == 1 || (caption && stroke == 2)) n++;
        }
        if (n < 3) continue;
        if (x - prev > gap) begin = x;
        prev = x;
        if (x + 1 - begin > right - left) { left = begin; right = x + 1; }
      }
      if (caption && from == 0 && recognized == 0 && right - left < w / 2) continue;
      if (right - left < (cross ? w * 20 / 100 : 2 * lh)) continue;
      int minY = i == 0 ? 0 : (lines.get(i - 1)[1] + first + 1) / 2;
      int maxY = i + 1 == lines.size() ? h - 1 : (end + lines.get(i + 1)[0]) / 2;
      int y0 = Math.max(minY, first - Math.max(3, lh / 7)), y1 = Math.min(maxY, end + Math.max(3, lh / 7));
      int margin = caption ? Math.max(6, lh / 4) : 6;
      int x0 = Math.max(from, left - margin), x1 = Math.min(to, right + margin);
      int bw = x1 - x0, bh = y1 - y0 + 1;
      if (bw < 2 || bh < 2 || (long) bw * bh > 200_000) continue;
      int[] rgb = new int[bw * bh];
      page.getPixels(rgb, 0, bw, x0, y0, bw, bh);
      byte[] keep = whiteKeep(rgb, bw, bh, lh);
      // 反白标题的字间空洞、食材高光也可能形成投影，要求去噪后仍有足够的笔画。
      if (caption) {
        int strokes = 0;
        for (byte v : keep) strokes += v;
        int area = (right - left) * lh;
        if (strokes < area / 10 || strokes > area / 2) continue;
      }
      double shear = caption ? 0 : estimateShear(keep, bw, bh, 1.02);
      int extra = (int) Math.ceil(Math.abs(shear) * bh * 0.5) + 4, srcW = bw + 2 * extra;
      float[] src = new float[srcW * bh];
      Arrays.fill(src, 255f);
      for (int y = 0; y < bh; y++) {
        for (int x = 0; x < bw; x++) {
          int idx = y * bw + x, l = luma(rgb[idx]);
          if (keep[idx] != 0) src[y * srcW + x + extra] = 255f * (1f - Math.max(0f, Math.min(1f, (l - 130f) / 70f)));
          else if (l >= 125 && ((x > 0 && keep[idx - 1] != 0) || (x + 1 < bw && keep[idx + 1] != 0)
              || (y > 0 && keep[idx - bw] != 0) || (y + 1 < bh && keep[idx + bw] != 0)))
            src[y * srcW + x + extra] = 255f * (1f - Math.max(0f, Math.min(1f, (l - 130f) / 80f)) * 0.85f);
        }
      }
      double scale = Math.max(1.0, Math.min(2.2, 36.0 / bh));
      if (caption) {
        // 按笔画实际高度归一化：右栏小字、照片特大字和常规字幕。
        double target = from > 0 ? 38 : lh > w / 11 ? 32 : 44;
        scale = Math.min(2.2, target / lh);
      }
      int pad = 20, outW = Math.max(1, (int) Math.round(bw * scale)), outH = Math.max(1, (int) Math.round(bh * scale));
      int stride = outW + pad * 2, th = outH + pad * 2;
      byte[] img = new byte[stride * th];
      Arrays.fill(img, (byte) 255);
      for (int dy = 0; dy < outH; dy++) {
        double fy = Math.max(0.0, Math.min(bh - 1.0001, (dy + 0.5) / scale - 0.5));
        int yBase = Math.min(bh - 2, (int) fy);
        double wy = fy - yBase, shiftX = (bh * 0.5 - fy) * shear + extra;
        for (int dx = 0; dx < outW; dx++) {
          double fx = (dx + 0.5) / scale - 0.5 + shiftX;
          int ix = (int) Math.floor(fx);
          if (ix < 0 || ix > srcW - 2) continue;
          double wx = fx - ix;
          int i0 = yBase * srcW + ix;
          double v = (src[i0] * (1.0 - wx) + src[i0 + 1] * wx) * (1.0 - wy)
              + (src[i0 + srcW] * (1.0 - wx) + src[i0 + srcW + 1] * wx) * wy;
          img[(dy + pad) * stride + dx + pad] = (byte) Math.max(0, Math.min(255, Math.round(v)));
        }
      }
      String line = block(img, stride, th, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, 45);
      if (line.isEmpty()) line = block(img, stride, th, TessBaseAPI.PageSegMode.PSM_RAW_LINE, 45);
      if (hanCount(line) < 2) continue;
      line = line.replaceFirst("^“(?=用)", "").replaceAll("(?<=[一-龥])[.\\\\](?=[一-龥])", "、");
      if (caption) {
        if (previous >= 0 && (first - previous > lh || line.matches("^\\d+[、.．].*"))) step.append('\n');
        previous = end;
        recognized++;
        line = line.replaceAll("\\s+", "");
      } else if (step.length() > 0 && "，、。；：".indexOf(step.charAt(step.length() - 1)) < 0) step.append('，');
      step.append(line);
    }
    String text = step.toString();
    if (caption && (hanCount(text) < 5 || (from > 0 && recognized < 2))) return "";
    return text;
  }

  private static byte[] whiteKeep(int[] rgb, int bw, int bh, int lh) {
    int n = bw * bh, cid = 0;
    byte[] bright = new byte[n], keep = new byte[n];
    for (int i = 0; i < n; i++) {
      int p = rgb[i], r = Color.red(p), g = Color.green(p), b = Color.blue(p);
      int lo = Math.min(r, Math.min(g, b)), hi = Math.max(r, Math.max(g, b));
      if (lo >= 190 && hi - lo <= 32) bright[i] = 1;
    }
    int[] comp = new int[n], q = new int[n], dx4 = {-1, 1, 0, 0}, dy4 = {0, 0, -1, 1};
    for (int sy = 0; sy < bh; sy++) for (int sx = 0; sx < bw; sx++) {
      int st = sy * bw + sx;
      if (bright[st] == 0 || comp[st] != 0) continue;
      int head = 0, tail = 0, bx0 = sx, bx1 = sx, by0 = sy, by1 = sy, peak = 0;
      boolean touchEdge = false;
      comp[st] = ++cid; q[tail++] = st;
      while (head < tail) {
        int cur = q[head++], cx = cur % bw, cy = cur / bw, p = rgb[cur];
        int lo = Math.min(Color.red(p), Math.min(Color.green(p), Color.blue(p)));
        if (lo > peak) peak = lo;
        if (cx < bx0) bx0 = cx; else if (cx > bx1) bx1 = cx;
        if (cy < by0) by0 = cy; else if (cy > by1) by1 = cy;
        if (cx == 0 || cx == bw - 1 || cy == 0 || cy == bh - 1) touchEdge = true;
        for (int d = 0; d < 4; d++) {
          int nx = cx + dx4[d], ny = cy + dy4[d];
          if (nx < 0 || nx >= bw || ny < 0 || ny >= bh) continue;
          int ni = ny * bw + nx;
          if (bright[ni] != 0 && comp[ni] == 0) { comp[ni] = cid; q[tail++] = ni; }
        }
      }
      if (tail < 4 || peak < 225) continue;
      int border = 0, darkBorder = 0;
      for (int k = 0; k < tail; k++) {
        int cur = q[k], cx = cur % bw, cy = cur / bw;
        for (int d = 0; d < 4; d++) {
          int nx = cx + dx4[d], ny = cy + dy4[d];
          if (nx < 0 || nx >= bw || ny < 0 || ny >= bh || bright[ny * bw + nx] != 0) continue;
          border++;
          if (luma(rgb[ny * bw + nx]) < 95) darkBorder++;
          else {
            int nx2 = nx + dx4[d], ny2 = ny + dy4[d];
            if (nx2 >= 0 && nx2 < bw && ny2 >= 0 && ny2 < bh && luma(rgb[ny2 * bw + nx2]) < 90) darkBorder++;
          }
        }
      }
      if (border == 0 || darkBorder * 100 < border * 72) continue;
      if (touchEdge && (bx1 - bx0 + 1 > lh * 3 / 2 || by1 - by0 + 1 > bh * 85 / 100)) continue;
      for (int k = 0; k < tail; k++) keep[q[k]] = 1;
    }
    return keep;
  }
  private static double estimateShear(byte[] box, int bw, int bh) {
    return estimateShear(box, bw, bh, 1.06);
  }

  private static double estimateShear(byte[] box, int bw, int bh, double minRatio) {
    int pad = (int) Math.ceil(bh * 0.25) + 2;
    int[] proj = new int[bw + pad * 2];
    double score0 = shearScore(box, bw, bh, 0.0, proj, pad);
    double bestS = 0.0, bestScore = score0;
    for (int step = -6; step <= 16; step++) {
      if (step == 0) continue;
      double s = step * 0.025;
      double score = shearScore(box, bw, bh, s, proj, pad);
      if (score > bestScore) {
        bestScore = score;
        bestS = s;
      }
    }
    return Math.abs(bestS) >= 0.075 && bestScore >= score0 * minRatio ? bestS : 0.0;
  }

  private static double shearScore(byte[] box, int bw, int bh, double s, int[] proj, int pad) {
    Arrays.fill(proj, 0);
    double mid = bh * 0.5;
    for (int y = 0; y < bh; y++) {
      int shift = (int) Math.round((mid - y) * s) - pad;
      int row = y * bw;
      for (int x = 0; x < bw; x++) {
        if (box[row + x] != 0) proj[x - shift]++;
      }
    }
    double score = 0;
    int empty = 0;
    for (int v : proj) {
      if (v == 0) empty++;
      else score += (double) v * v;
    }
    return score + empty * bh * 1.5;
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

  private static int hanCount(String s) {
    int n = 0;
    if (s != null) for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c >= '\u4e00' && c <= '\u9fa5') n++;
    }
    return n;
  }

  private String cardOrBlock(Bitmap page, byte[] gray, int w, int h, int auto) {
    if (w >= 300 && h >= 300 && looksLikeIllustratedCard(gray, w, h)) {
      String bands = cardBands(page, w, h);
      int bh = hanCount(bands);
      if (bh >= 8) return bands;
      String text = block(gray, w, h, auto);
      return (bh >= 4 && bh >= hanCount(text)) ? bands : text;
    }
    String text = block(gray, w, h, auto);
    if (w >= 300 && h >= 300 && hanCount(text) < 8) {
      String bands = cardBands(page, w, h);
      if (hanCount(bands) > hanCount(text)) return bands;
    }
    return text;
  }

  // 浅底比例较高且同时存在亮底文字行与大片插画/深色区时，判定为图文漫画卡片。
  private static boolean looksLikeIllustratedCard(byte[] gray, int w, int h) {
    int lightRows = 0, darkRows = 0, rows = 0;
    long lightTotal = 0, sampleTotal = 0;
    for (int y = 0; y < h; y += 4) {
      int rowBase = y * w, rowLight = 0, rowCols = 0;
      for (int x = 0; x < w; x += 4) {
        rowCols++;
        if ((gray[rowBase + x] & 255) >= 200) rowLight++;
      }
      rows++;
      lightTotal += rowLight;
      sampleTotal += rowCols;
      if (rowLight * 100 >= rowCols * 65) lightRows++;
      else if (rowLight * 100 <= rowCols * 50) darkRows++;
    }
    return rows > 0 && lightTotal * 100 >= sampleTotal * 35
        && lightRows * 100 >= rows * 12 && darkRows * 100 >= rows * 12;
  }

  // 连通域紧凑浅底文字行提取：去除大块插画与外框/细长装饰线，聚行分段后逐段白底抗锯齿识别。
  private String cardBands(Bitmap page, int w, int h) {
    Bitmap work = scaleForPage(page);
    try {
      return cardBandsScaled(work, work.getWidth(), work.getHeight());
    } finally {
      if (work != page) work.recycle();
    }
  }

  private String cardBandsScaled(Bitmap page, int w, int h) {
    int n = w * h;
    // bit 0 表示浅色背景，bit 1 表示前景字形，合并为一个数组降低长图峰值内存。
    byte[] flags = new byte[n], inkGray = new byte[n];
    int[] row = new int[w];
    int mxB = Math.max(4, w / 50), myB = Math.max(4, h / 60);
    for (int y = 0; y < h; y++) {
      page.getPixels(row, 0, w, 0, y, w, 1);
      int base = y * w;
      boolean inY = y >= myB && y < h - myB;
      for (int x = 0; x < w; x++) {
        int p = row[x];
        int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
        int minRgb = Math.min(r, Math.min(g, b)), maxRgb = Math.max(r, Math.max(g, b));
        int sat = maxRgb - minRgb;
        int luma = (299 * r + 587 * g + 114 * b + 500) / 1000;
        int idx = base + x;
        byte f = 0;
        if (luma >= 205 && sat <= 42) f |= 1;
        if (inY && x >= mxB && x < w - mxB && (luma < 115
            || (r >= 120 && r - g >= 50 && r - b >= 50 && luma < 170)
            || (minRgb < 95 && sat >= 55 && luma < 160))) f |= 2;
        flags[idx] = f;
        int v = (sat > 45 && minRgb < 130) ? Math.min(luma, minRgb * 3 / 4) : luma;
        v = v >= 205 ? 255 : (v <= 85 ? 0 : (v - 85) * 255 / 120);
        inkGray[idx] = (byte) v;
      }
    }
    int[] compId = new int[n], queue = new int[n];
    int nextId = 1, minMainH = Math.max(14, h / 55);
    List<int[]> mainComps = new ArrayList<>(), smallComps = new ArrayList<>();
    for (int y = myB; y < h - myB; y++) {
      for (int x = mxB; x < w - mxB; x++) {
        int start = y * w + x;
        if ((flags[start] & 2) == 0 || compId[start] != 0) continue;
        int id = nextId++, head = 0, tail = 0;
        int x0 = x, x1 = x, y0 = y, y1 = y;
        compId[start] = id;
        queue[tail++] = start;
        while (head < tail) {
          int cur = queue[head++], cx = cur % w, cy = cur / w;
          if (cx < x0) x0 = cx; else if (cx > x1) x1 = cx;
          if (cy < y0) y0 = cy; else if (cy > y1) y1 = cy;
          if (cx > 0 && (flags[cur - 1] & 2) != 0 && compId[cur - 1] == 0) { compId[cur - 1] = id; queue[tail++] = cur - 1; }
          if (cx + 1 < w && (flags[cur + 1] & 2) != 0 && compId[cur + 1] == 0) { compId[cur + 1] = id; queue[tail++] = cur + 1; }
          if (cy > 0 && (flags[cur - w] & 2) != 0 && compId[cur - w] == 0) { compId[cur - w] = id; queue[tail++] = cur - w; }
          if (cy + 1 < h && (flags[cur + w] & 2) != 0 && compId[cur + w] == 0) { compId[cur + w] = id; queue[tail++] = cur + w; }
        }
        int cw = x1 - x0 + 1, ch = y1 - y0 + 1;
        if (cw > w * 16 / 100 || ch > h * 95 / 1000 || (cw > w * 14 / 100 && ch < h * 12 / 1000)) {
          for (int k = 0; k < tail; k++) compId[queue[k]] = -1;
          continue;
        }
        if (tail < 10) continue;
        int[] c = {id, x0, y0, x1, y1, tail};
        if (ch >= minMainH) mainComps.add(c);
        else smallComps.add(c);
      }
    }
    mainComps.sort((a, b) -> Integer.compare(a[2] + a[4], b[2] + b[4]));
    List<int[]> lineBounds = new ArrayList<>();
    List<List<int[]>> lines = new ArrayList<>();
    for (int[] c : mainComps) {
      int cy = (c[2] + c[4]) / 2, hit = -1;
      for (int i = 0; i < lineBounds.size(); i++) {
        int[] lb = lineBounds.get(i);
        if (cy >= lb[0] - 6 && cy <= lb[1] + 6 && Math.max(lb[1], c[4]) - Math.min(lb[0], c[2]) <= h * 10 / 100) {
          hit = i;
          break;
        }
      }
      if (hit < 0) {
        lineBounds.add(new int[] {c[2], c[4]});
        List<int[]> list = new ArrayList<>();
        list.add(c);
        lines.add(list);
      } else {
        int[] lb = lineBounds.get(hit);
        lb[0] = Math.min(lb[0], c[2]);
        lb[1] = Math.max(lb[1], c[4]);
        lines.get(hit).add(c);
      }
    }
    for (int[] c : smallComps) {
      int cy = (c[2] + c[4]) / 2, best = -1, bestDist = Integer.MAX_VALUE;
      for (int i = 0; i < lineBounds.size(); i++) {
        int[] lb = lineBounds.get(i);
        if (cy >= lb[0] - 8 && cy <= lb[1] + 8) {
          int d = Math.abs(cy * 2 - lb[0] - lb[1]);
          if (d < bestDist) { bestDist = d; best = i; }
        }
      }
      if (best >= 0) lines.get(best).add(c);
    }
    List<List<int[]>> segs = new ArrayList<>();
    List<int[]> segBoxes = new ArrayList<>();
    int minSegW = w * 14 / 100, minSegH = Math.max(18, h / 55);
    for (int i = 0; i < lines.size(); i++) {
      List<int[]> items = lines.get(i);
      items.sort((a, b) -> Integer.compare(a[1], b[1]));
      int lh = lineBounds.get(i)[1] - lineBounds.get(i)[0] + 1;
      int maxGap = Math.max(lh * 14 / 10, w * 8 / 100);
      int from = 0, segX1 = items.get(0)[3];
      for (int j = 1; j <= items.size(); j++) {
        if (j < items.size() && items.get(j)[1] - segX1 <= maxGap) {
          segX1 = Math.max(segX1, items.get(j)[3]);
          continue;
        }
        List<int[]> seg = items.subList(from, j);
        from = j;
        if (j < items.size()) segX1 = items.get(j)[3];
        if (seg.size() < 3) continue;
        int sx0 = w, sy0 = h, sx1 = 0, sy1 = 0, covCols = 0, covEnd = -1;
        long sumArea = 0;
        for (int[] c : seg) {
          if (c[1] < sx0) sx0 = c[1];
          if (c[2] < sy0) sy0 = c[2];
          if (c[3] > sx1) sx1 = c[3];
          if (c[4] > sy1) sy1 = c[4];
          sumArea += c[5];
          if (c[1] > covEnd) { covCols += c[3] - c[1] + 1; covEnd = c[3]; }
          else if (c[3] > covEnd) { covCols += c[3] - covEnd; covEnd = c[3]; }
        }
        int sw = sx1 - sx0 + 1, sh = sy1 - sy0 + 1;
        if (sw < minSegW || sh < minSegH || covCols * 100 / sw < 50) continue;
        long inkRatio = sumArea * 100L / ((long) sw * sh);
        if (inkRatio < 8 || inkRatio > 60) continue;
        int nonMask = 0, bgCnt = 0;
        for (int sy = sy0; sy <= sy1; sy++) {
          int sr = sy * w;
          for (int sx = sx0; sx <= sx1; sx++) {
            int idx = sr + sx;
            if ((flags[idx] & 2) == 0) { nonMask++; if ((flags[idx] & 1) != 0) bgCnt++; }
          }
        }
        if (nonMask == 0 || bgCnt * 100L / nonMask < 70) continue;
        segs.add(new ArrayList<>(seg));
        segBoxes.add(new int[] {sx0, sy0, sx1, sy1});
      }
    }
    Integer[] order = new Integer[segs.size()];
    for (int i = 0; i < order.length; i++) order[i] = i;
    Arrays.sort(order, (a, b) -> {
      int[] ba = segBoxes.get(a), bb = segBoxes.get(b);
      return ba[1] != bb[1] ? Integer.compare(ba[1], bb[1]) : Integer.compare(ba[0], bb[0]);
    });
    boolean[] inSeg = new boolean[nextId];
    StringBuilder out = new StringBuilder();
    int limit = Math.min(order.length, 48), border = 16;
    for (int oi = 0; oi < limit; oi++) {
      List<int[]> seg = segs.get(order[oi]);
      int[] box = segBoxes.get(order[oi]);
      int sx0 = box[0], sy0 = box[1], sx1 = box[2], sy1 = box[3];
      int sh = sy1 - sy0 + 1, pad = Math.max(6, Math.min(18, sh / 4));
      int cx0 = Math.max(0, sx0 - pad), cy0 = Math.max(0, sy0 - pad);
      int cx1 = Math.min(w - 1, sx1 + pad), cy1 = Math.min(h - 1, sy1 + pad);
      int bw = cx1 - cx0 + 1 + border * 2, bh = cy1 - cy0 + 1 + border * 2;
      byte[] band = new byte[bw * bh];
      Arrays.fill(band, (byte) 255);
      for (int[] c : seg) inSeg[c[0]] = true;
      int wy0 = Math.max(cy0, sy0 - 2), wy1 = Math.min(cy1, sy1 + 2);
      int wx0 = Math.max(cx0, sx0 - 2), wx1 = Math.min(cx1, sx1 + 2);
      for (int y = wy0; y <= wy1; y++) {
        int dstRow = (y - cy0 + border) * bw + border, srcRow = y * w;
        for (int x = wx0; x <= wx1; x++) {
          int idx = srcRow + x, cid = compId[idx];
          if (cid < 0) continue;
          boolean keep = cid > 0 && inSeg[cid];
          if (!keep) {
            int ny0 = Math.max(0, y - 2), ny1 = Math.min(h - 1, y + 2);
            int nx0 = Math.max(0, x - 2), nx1 = Math.min(w - 1, x + 2);
            for (int ny = ny0; ny <= ny1 && !keep; ny++) {
              int nr = ny * w;
              for (int nx = nx0; nx <= nx1; nx++) {
                int nc = compId[nr + nx];
                if (nc > 0 && inSeg[nc]) { keep = true; break; }
              }
            }
          }
          if (keep) band[dstRow + (x - cx0)] = inkGray[idx];
        }
      }
      for (int[] c : seg) inSeg[c[0]] = false;
      String part = block(band, bw, bh, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, 45);
      if (!part.isEmpty()) {
        if (out.length() > 0) out.append('\n');
        out.append(part);
      }
    }
    return out.toString().trim();
  }

  private String block(byte[] gray, int w, int h, int mode) {
    return block(gray, w, h, mode, 40);
  }

  private String block(byte[] gray, int w, int h, int mode, int minConf) {
    try {
      api.setPageSegMode(mode);
      api.setImage(gray, w, h, 1, w);
      String text = api.getUTF8Text();
      if (text == null || api.meanConfidence() < minConf) return "";
      StringBuilder out = new StringBuilder();
      for (String line : text.split("[\\r\\n]+")) {
        line = fixCookingText(line.replaceFirst(".收录到《.*$", "").trim()
            .replaceAll("(?<=[一-龥0-9])\\s+(?=[一-龥0-9])", "")
            .replaceAll("(?<=\\d)一(?=\\d)", "～"));
        if (pageLine(line)) out.append(line).append('\n');
      }
      return out.toString().trim();
    } finally {
      api.clear();
    }
  }

  // 统一烹饪缺字纠偏表：修复 tessdata_fast 缺字（如“蚝”“焯”）及常见形近误识。
  static String fixCookingText(String s) {
    if (s == null || s.isEmpty()) return s == null ? "" : s;
    return s.replace("胡概粉", "胡椒粉").replace("胡板粉", "胡椒粉")
        .replace("料汗", "料汁").replace("脐制", "腌制").replace("撒汗", "撒上")
        .replace("盖羡", "盖盖").replace("两久生抽", "两勺生抽")
        .replace("一义食用油", "一勺食用油").replace("者开", "煮开")
        .replace("沥于", "沥干").replace("掉拌", "抓拌").replace("藤至", "煎至")
        .replace("诺右", "左右").replace("前好的肉", "煎好的肉")
        .replace("忒末", "蒜末").replace("干阅概", "干辣椒")
        .replace("防止丫锅", "防止粘锅").replace("汤汁浓币", "汤汁浓稠")
        .replace("软轩入味", "软糯入味")
        .replaceAll("把[蒋藉]未", "把蒜末")
        .replaceAll("锅留[旋度]油", "锅留底油")
        .replaceAll("梅花[倘内]", "梅花肉")
        .replaceAll("党([味着])", "尝$1")
        .replaceAll("灿(?=\\d+分钟)", "焖")
        .replaceAll("(生抽|老抽|酱油|料酒)([、，,\\s]+)[兹旦几是上昨赋星昕些]油(?=$|[、，,\\s])", "$1$2蚝油")
        .replaceAll("([一二两半少几\\d]勺|[、， ])[是星昨]油(?=$|[、， ])", "$1蚝油")
        .replaceAll("([一二两半少几\\d]勺)用油(?=$|[、， ])", "$1蚝油")
        .replaceAll("([一二两半])匀(?=食用油|生抽|老抽|蚝油|料酒|淀粉|清水|白糖|酱油|香醋|陈醋|米醋|醋|盐)", "$1勺")
        .replaceAll("([大中小]火)类[章煮](?=\\d+(?:分钟|小时))", "$1炖煮")
        .replaceAll("[息炉]水(?=后|捞出)", "焯水")
        .replaceAll("(洗净|撇去|去除)浮[流沪]", "$1浮沫")
        .replaceAll("类至(?=[^，。]{1,8}软烂)", "炖至")
        .replaceAll("([大中小]火)收汗", "$1收汁")
        .replaceAll("^[区管]姜水(?=\\s)", "葱姜水")
        .replaceAll("([葱姜蒜椒])炒[得碍]$", "$1炒香")
        .replaceAll("([盖后火])[炯烟烂焙][者老煮](?=\\d+(分钟|小时))", "$1焖煮")
        .replaceAll("([抓匀拌])膝制", "$1腌制")
        .replaceAll("膝制(?=\\d)", "腌制")
        .replaceAll("(\\d+)[份纷耸]钟", "$1分钟")
        .replaceAll("纸中(?=擦干)", "纸巾")
        .replaceAll("([两双]面都?)[前航秃族]至", "$1煎至")
        .replaceAll("([大中小]火)[前历](?=$|[，,。！!\\s])", "$1煎");
  }

  private static boolean pageLine(String line) {
    String compact = line.replaceAll("[\\s·•.,，。:：]+", "");
    if (compact.equals("小红书") || compact.startsWith("小红书号")
        || line.matches("^已收录到.*合集$")) return false;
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

  private static final class Band {
    final int left, top, right, bottom, color;
    final String text;
    Band(int left, int top, int right, int bottom, int color, String text) {
      this.left = left; this.top = top; this.right = right; this.bottom = bottom;
      this.color = color; this.text = text;
    }
  }

  String read(Bitmap frame) throws Exception {
    if (frame == null) return "";
    int fw = frame.getWidth(), fh = frame.getHeight();
    if (fw <= 0 || fh <= 0) return "";
    api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE);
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

    // 用深色描边定位字幕，不把高光或整块黄色食物当作字形；黄白双通道同时检测避免互斥丢行。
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
    List<Band> bands = new ArrayList<>();
    lines(pixels, mask, w, h, 1, bands, 16);
    lines(pixels, mask, w, h, 2, bands, 16);
    // 常规描边黄/白字均无命中时，兜底探测浅底黑字(3)与深色半透明条白字(4)。
    if (bands.isEmpty()) {
      fillFallbackMask(pixels, mask, w, h);
      lines(pixels, mask, w, h, 3, bands, 4);
      lines(pixels, mask, w, h, 4, bands, 4);
    }
    return mergeBands(bands);
  }

  private static boolean dark(int p) {
    return Color.red(p) < 115 && Color.green(p) < 115 && Color.blue(p) < 115;
  }

  private static int luma(int p) {
    return (299 * Color.red(p) + 587 * Color.green(p) + 114 * Color.blue(p) + 500) / 1000;
  }

  private static int sat(int p) {
    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
    return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
  }

  private static void fillFallbackMask(int[] pixels, byte[] mask, int w, int h) {
    Arrays.fill(mask, (byte) 0);
    int y0 = Math.max(5, h * 8 / 100), y1 = Math.min(h - 5, h * 94 / 100);
    for (int y = y0; y < y1; y++) {
      for (int i = y * w + 5, end = (y + 1) * w - 5; i < end; i++) {
        int p = pixels[i], lum = luma(p);
        if (lum < 105) {
          if (lightBg(pixels[i - 3]) || lightBg(pixels[i + 3])
              || lightBg(pixels[i - w * 3]) || lightBg(pixels[i + w * 3])) mask[i] = 3;
        } else if (lum >= 185 && sat(p) <= 55) {
          if (dimBg(pixels[i - 4], lum) || dimBg(pixels[i + 4], lum)
              || dimBg(pixels[i - w * 4], lum) || dimBg(pixels[i + w * 4], lum)) mask[i] = 4;
        }
      }
    }
  }

  private static boolean lightBg(int p) { return luma(p) >= 195 && sat(p) <= 45; }
  private static boolean dimBg(int p, int fgLum) { int l = luma(p); return l <= 140 && fgLum - l >= 65; }

  private static boolean bandBgOk(int[] pixels, int w, int h, int x0, int y0, int x1, int y1, int color) {
    int cx0 = Math.max(0, x0), cy0 = Math.max(0, y0), cx1 = Math.min(w - 1, x1), cy1 = Math.min(h - 1, y1);
    int total = 0, hit = 0;
    for (int y = cy0; y <= cy1; y += 2) {
      int row = y * w;
      for (int x = cx0; x <= cx1; x += 2) {
        total++;
        int p = pixels[row + x], l = luma(p);
        if (color == 3 ? (l >= 185 && sat(p) <= 50) : (l <= 145)) hit++;
      }
    }
    return total > 0 && hit * 100 >= total * (color == 3 ? 40 : 35);
  }

  private static String mergeBands(List<Band> bands) {
    if (bands.isEmpty()) return "";
    // 先按通道(黄字优先)再按纵向位置排序，确保严格弱序且重叠时优先保留黄字。
    bands.sort((a, b) -> a.color != b.color ? Integer.compare(a.color, b.color)
        : a.top != b.top ? Integer.compare(a.top, b.top) : Integer.compare(a.left, b.left));
    List<Band> kept = new ArrayList<>();
    for (Band b : bands) {
      String bn = b.text.replaceAll("[\\s，,。！!；;：:、]", "");
      int hit = -1;
      for (int i = 0; i < kept.size(); i++) {
        Band k = kept.get(i);
        int ovY = Math.min(k.bottom, b.bottom) - Math.max(k.top, b.top);
        int ovX = Math.min(k.right, b.right) - Math.max(k.left, b.left);
        int minH = Math.max(1, Math.min(k.bottom - k.top, b.bottom - b.top));
        int minW = Math.max(1, Math.min(k.right - k.left, b.right - b.left));
        boolean overlap = ovY * 2 >= minH && ovX * 3 >= minW;
        if (overlap || (!bn.isEmpty() && bn.equals(k.text.replaceAll("[\\s，,。！!；;：:、]", "")))) {
          hit = i;
          break;
        }
      }
      if (hit < 0) kept.add(b);
      else {
        Band old = kept.get(hit);
        if ((b.color == 1 && old.color != 1) || (b.color == old.color && b.text.length() > old.text.length()))
          kept.set(hit, b);
      }
    }
    kept.sort((a, b) -> a.top != b.top ? Integer.compare(a.top, b.top) : Integer.compare(a.left, b.left));
    StringBuilder out = new StringBuilder();
    for (Band b : kept) {
      if (out.length() > 0) out.append('\n');
      out.append(b.text);
    }
    return out.toString();
  }

  private void lines(int[] pixels, byte[] mask, int w, int h, int color, List<Band> out, int maxTry) {
    int[] scores = new int[h];
    for (int i = 0; i < mask.length; i++) if (mask[i] == color) scores[i / w]++;
    int strictEnd = -1, tried = 0;
    for (int y = 0; y < h && tried < maxTry; y++) {
      if (scores[y] < 14) continue;
      int first = y, last = y;
      while (y < h && y - last <= 3) {
        if (scores[y] >= 14) last = y;
        y++;
      }
      int height = last - first + 1;
      if (height < 12 || height > 104) continue;

      // 按列找连续字组，放宽居中限制以支持左/右对齐字幕，保留最小宽度过滤极窄噪点。
      int left = 0, right = 0, start = 0, end = -w;
      int r0 = Math.max(0, first - 3), r1 = Math.min(h - 1, last + 3), maxGap = Math.max(25, height);
      for (int x = 0; x < w; x++) {
        int count = 0;
        for (int row = r0; row <= r1; row++)
          if (mask[row * w + x] == color) count++;
        if (count < 2) continue;
        if (x - end > maxGap) start = x;
        end = x;
        if (end + 1 - start > right - left) {
          left = start;
          right = end + 1;
        }
      }
      int minW = Math.max((int) Math.ceil(height * 1.6), w * 6 / 100);
      if (right - left < minW) continue;
      if (color >= 3 && !bandBgOk(pixels, w, h, left - 2, first - 4, right + 2, last + 4, color)) continue;
      boolean strict = first <= strictEnd;
      tried++;
      String line = recognize(pixels, w, h, left - 2, first - 4, right - left + 4, height + 8,
          color, strict ? 140 : 85);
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
      if (!line.isEmpty()) out.add(new Band(left, first, right, last + 1, color, fixCookingText(line)));
    }
  }

  private String recognize(int[] pixels, int w, int h, int left, int top, int width, int height,
      int mode, int contrast) {
    if (w <= 0 || h <= 0 || (long) w * h > pixels.length) return "";
    int x0 = Math.max(0, left), y0 = Math.max(0, top);
    int x1 = Math.min(w, left + width), y1 = Math.min(h, top + height);
    width = x1 - x0;
    height = y1 - y0;
    if (width < 2 || height < 2) return "";
    left = x0;
    top = y0;
    boolean yellow = mode == 1;
    // 黄色食材与兜底字幕带使用更高的置信度门槛，过滤纹理误报。
    int best = yellow ? 60 : (mode >= 3 ? 55 : 45);
    String line = "";
    // 先分离鲜亮的黄字；置信度低时降低阈值，补回较暗的细笔画。
    for (int pass = 0; pass < (yellow ? 2 : 1) && best < 80; pass++) {
      int threshold = pass == 0 ? 205 : 160;
      byte[] binary = new byte[width * height];
      for (int y = 0; y < height; y++) {
        int srcRow = (top + y) * w + left;
        for (int x = 0; x < width; x++) {
          int p = pixels[srcRow + x];
          int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
          boolean ink;
          if (yellow) ink = r >= threshold && g >= threshold && g - b > contrast && r - g < 50;
          else if (mode == 2) ink = r > 185 && g > 185 && b > 185;
          else if (mode == 3) ink = luma(p) < 115;
          else ink = luma(p) >= 180 && sat(p) <= 60;
          if (!ink) binary[y * width + x] = 1;
        }
      }
      double scale = pass == 0 ? 0.8 : 0.65;
      int cols = (int) (width * scale), rows = (int) (height * scale);
      if (cols < 1 || rows < 1) continue;
      int stride = cols + 20;
      byte[] image = new byte[stride * (rows + 20)];
      Arrays.fill(image, (byte) 255);
      // 双线性缩小二值字形以平滑锯齿，周围留白，并对采样索引显式钳位防止极端尺寸越界。
      for (int y = 0; y < rows; y++) {
        double sy = Math.max(0.0, Math.min(height - 1.0001, (y + 0.5) * height / rows - 0.5));
        int iy = Math.min(height - 2, (int) sy);
        double dy = Math.max(0.0, Math.min(1.0, sy - iy));
        for (int x = 0; x < cols; x++) {
          double sx = Math.max(0.0, Math.min(width - 1.0001, (x + 0.5) * width / cols - 0.5));
          int ix = Math.min(width - 2, (int) sx);
          double dx = Math.max(0.0, Math.min(1.0, sx - ix));
          int i = iy * width + ix;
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
