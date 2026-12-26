package cn.family.cookbook;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class Main extends Activity {
  static final int INK = 0xff193d34,
      GREEN = 0xff18624f,
      CREAM = 0xfff8f6ef,
      PALE = 0xffe3eee6,
      WHITE = 0xffffffff,
      MUTED = 0xff566b60,
      ORANGE = 0xffa24421;
  final ArrayList<Recipe> book = new ArrayList<>();
  final ExecutorService worker = Executors.newSingleThreadExecutor();
  final android.util.LruCache<String, Bitmap> thumbs = new android.util.LruCache<>(30);
  File root;
  LinearLayout page;
  Runnable back;
  String query = "";
  boolean favorites, busy;
  Recipe draft;
  EditText name, body, tag;
  LinearLayout pics;

  int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  void bg(View v, int color, int r) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(dp(r));
    v.setBackground(g);
  }

  LinearLayout box(LinearLayout p, boolean horizontal) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(horizontal ? 0 : 1);
    if (horizontal) l.setGravity(Gravity.CENTER_VERTICAL);
    if (p != null) p.addView(l, -1, -2);
    return l;
  }

  void gap(LinearLayout p, int n) {
    p.addView(new Space(this), -1, dp(n));
  }

  void grow(View v) {
    v.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
  }

  TextView label(LinearLayout p, String s, int size, int color) {
    TextView v = new TextView(this);
    v.setText(s);
    v.setTextColor(color);
    v.setTextSize(size);
    v.setLineSpacing(dp(3), 1);
    if (size >= 19) v.setTypeface(Typeface.DEFAULT_BOLD);
    p.addView(v);
    return v;
  }

  TextView action(LinearLayout p, String s, boolean primary, Runnable r) {
    TextView v = label(p, s, 15, primary ? WHITE : GREEN);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(dp(46));
    pad(v, 12, 8);
    bg(v, primary ? GREEN : PALE, 15);
    v.setOnClickListener(x -> r.run());
    return v;
  }

  void pair(LinearLayout p, String a, Runnable f, String b, Runnable g) {
    LinearLayout l = box(p, true);
    grow(action(l, a, false, f));
    l.addView(new Space(this), dp(10), 1);
    grow(action(l, b, true, g));
  }

  EditText input(LinearLayout p, String hint, String value, boolean multi) {
    EditText v = new EditText(this);
    v.setHint(hint);
    v.setText(value);
    v.setTextSize(16);
    v.setTextColor(INK);
    v.setHintTextColor(MUTED);
    if (!multi) v.setSingleLine();
    else {
      v.setMinLines(3);
      v.setGravity(Gravity.TOP);
      v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    }
    pad(v, 14, 13);
    bg(v, WHITE, 14);
    p.addView(v, -1, -2);
    gap(p, 10);
    return v;
  }

  void say(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  void screen(Runnable prev) {
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    back = prev;
    ScrollView scroll = new ScrollView(this);
    scroll.setBackgroundColor(CREAM);
    page = box(null, false);
    scroll.addView(page);
    pad(page, 17, 22);
    scroll.setOnApplyWindowInsetsListener(
        (v, i) -> {
          v.setPadding(
              i.getSystemWindowInsetLeft(),
              i.getSystemWindowInsetTop(),
              i.getSystemWindowInsetRight(),
              i.getSystemWindowInsetBottom());
          return i;
        });
    setContentView(scroll);
    scroll.requestApplyInsets();
    page.setFocusableInTouchMode(true);
    page.requestFocus();
  }

  void bar(String s, Runnable r) {
    LinearLayout l = box(page, true);
    action(l, "‹ 返回", false, r);
    label(l, "   " + s, 19, INK);
    gap(page, 18);
  }

  @Override
  public void onBackPressed() {
    if (busy) {
      say("正在处理，请稍候");
      return;
    }
    if (back != null) back.run();
    else finish();
  }

  @Override
  public void onDestroy() {
    worker.shutdownNow();
    super.onDestroy();
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    root = new File(getFilesDir(), "book");
    root.mkdirs();
    home();
    Intent i = getIntent();
    if (state != null || i.getType() == null) return;
    if (Intent.ACTION_SEND.equals(i.getAction()) && i.getType().equals("text/plain")) {
      CharSequence v = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
      if (v != null) receive(v.toString());
    } else if (i.getType().startsWith("image/")
        && (Intent.ACTION_SEND.equals(i.getAction())
            || Intent.ACTION_SEND_MULTIPLE.equals(i.getAction()))) {
      editor(newRecipe());
      attach(i);
    }
  }

  Recipe newRecipe() {
    return new Recipe(new File(root, UUID.randomUUID().toString()));
  }

  void home() {
    draft = null;
    book.clear();
    File[] dirs = root.listFiles();
    if (dirs != null)
      for (File f : dirs) {
        Recipe r = new Recipe(f);
        try {
          r.load();
          book.add(r);
        } catch (Exception ignored) {
        }
      }
    book.sort(
        (a, b) ->
            Long.compare(
                b.data().getBaseFile().lastModified(), a.data().getBaseFile().lastModified()));
    screen(null);
    LinearLayout head = box(page, true);
    grow(label(head, "家常菜谱", 30, INK));
    action(head, "＋  导入", true, this::addPage);
    label(page, "我的厨房   /   " + book.size() + " 篇", 14, MUTED);
    gap(page, 18);
    EditText search = input(page, "搜索菜名、食材、分类或合集里的菜", query, false);
    pair(
        page,
        favorites ? "全部菜谱" : "全部菜谱  ✓",
        () -> {
          favorites = false;
          home();
        },
        favorites ? "我的收藏  ✓" : "我的收藏",
        () -> {
          favorites = true;
          home();
        });
    gap(page, 15);
    LinearLayout results = box(page, false);
    showList(results);
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int i, int j, int k) {}

          public void onTextChanged(CharSequence s, int i, int j, int k) {}

          public void afterTextChanged(Editable s) {
            query = s.toString();
            showList(results);
          }
        });
  }

  void showList(LinearLayout p) {
    p.removeAllViews();
    String q = query.trim().toLowerCase(Locale.ROOT);
    for (Recipe r : book) {
      if (favorites && !r.star
          || !(r.title + " " + r.text + " " + r.tag).toLowerCase(Locale.ROOT).contains(q)) continue;
      LinearLayout row = box(p, true);
      bg(row, WHITE, 18);
      pad(row, 10, 10);
      if (!r.images.isEmpty()) thumb(row, r, 0);
      LinearLayout col = box(row, false);
      grow(col);
      pad(col, 10, 5);
      TextView t = label(col, (r.star ? "★ " : "") + r.title, 19, INK);
      t.setMaxLines(2);
      t.setEllipsize(TextUtils.TruncateAt.END);
      gap(col, 5);
      List<String[]> ds = Import.dishes(r.title, r.text);
      String sub = ds.isEmpty() ? r.images.size() + " 张图片" : "合集 · " + ds.size() + " 道";
      for (String[] d : ds)
        if (!q.isEmpty() && d[0].contains(q)) {
          sub += "  /  " + d[0];
          break;
        }
      label(col, sub + "  " + r.tag, 13, MUTED);
      row.setOnClickListener(v -> detail(r));
      gap(p, 12);
    }
    if (p.getChildCount() == 0) {
      gap(p, 38);
      label(p, book.isEmpty() ? "先收下第一道喜欢的菜" : "没有匹配的菜谱", 21, INK);
      gap(p, 10);
      label(
          p,
          book.isEmpty() ? "在小红书复制分享文案，点右上角「导入」。也可以从系统分享面板发送给家常菜谱。" : "换个关键词，或查看全部菜谱。",
          16,
          MUTED);
    }
  }

  void thumb(LinearLayout row, Recipe r, int i) {
    ImageView v = new ImageView(this);
    v.setScaleType(ImageView.ScaleType.CENTER_CROP);
    bg(v, PALE, 12);
    v.setClipToOutline(true);
    row.addView(v, dp(86), dp(86));
    String key = r.images.get(i);
    Bitmap b = thumbs.get(key);
    if (b == null) {
      b = r.bitmap(i, 384);
      if (b != null) thumbs.put(key, b);
    }
    v.setImageBitmap(b);
  }

  void addPage() {
    screen(this::home);
    bar("收录菜谱", this::home);
    label(page, "从分享链接导入", 24, INK);
    gap(page, 10);
    EditText v = input(page, "粘贴小红书分享文案或链接…", "", true);
    action(page, "自动提取并保存", true, () -> receive(v.getText().toString()));
    gap(page, 12);
    label(page, "小红书图文 · 抖音图文试验支持\n只读取公开页面，图片保存在本机。", 14, MUTED);
    gap(page, 28);
    pair(
        page,
        "手动新建",
        () -> editor(newRecipe()),
        "从相册选择",
        () -> {
          editor(newRecipe());
          pick();
        });
  }

  void receive(String raw) {
    String link = Import.link(raw);
    if (link.isEmpty()) {
      Recipe r = newRecipe();
      r.text = raw;
      editor(r);
      return;
    }
    for (Recipe old : book)
      if (link.equals(old.url) && !old.images.isEmpty()) {
        say("已经收录，已打开原菜谱");
        detail(old);
        return;
      }
    screen(null);
    busy = true;
    gap(page, 55);
    label(page, "正在整理菜谱…", 25, INK);
    gap(page, 12);
    TextView state = label(page, "读取分享页面，请稍候", 16, MUTED);
    page.addView(new ProgressBar(this));
    Recipe r = newRecipe();
    r.url = link;
    worker.execute(
        () -> {
          Import a = new Import();
          boolean saved = false;
          int lost = 0;
          try {
            a.load(link);
            for (Recipe old : book)
              if (a.id.equals(old.id) && !old.images.isEmpty()) {
                runOnUiThread(
                    () -> {
                      busy = false;
                      say("这篇已经收录");
                      detail(old);
                    });
                return;
              }
            r.id = a.id;
            r.title = a.title;
            r.text = a.text;
            for (int i = 0; i < a.photos.size(); i++) {
              if (Thread.currentThread().isInterrupted()) return;
              String s = "保存图片  " + (i + 1) + " / " + a.photos.size();
              runOnUiThread(() -> state.setText(s));
              try {
                r.add(a.get(a.photos.get(i), true));
              } catch (Exception e) {
                lost++;
              }
            }
            if (!r.images.isEmpty() || !r.text.isEmpty()) {
              r.save();
              saved = true;
            }
          } catch (Exception ignored) {
          }
          boolean ok = saved;
          int missing = lost;
          runOnUiThread(
              () -> {
                busy = false;
                if (isDestroyed()) return;
                if (ok) {
                  detail(r);
                  say(missing == 0 ? "已保存到本机" : "已保存，缺少 " + missing + " 张图，可在编辑中补充");
                } else {
                  if (r.title.isEmpty()) r.title = raw.substring(0, raw.indexOf(link)).trim();
                  editor(r);
                  say("未能自动保存，已保留链接，可补充正文或图片");
                }
              });
        });
  }

  void detail(Recipe r) {
    screen(this::home);
    Runnable again = () -> detail(r);
    bar("菜谱详情", this::home);
    label(page, r.title, 26, INK);
    gap(page, 8);
    label(page, r.tag + "   " + r.images.size() + " 张图片", 14, MUTED);
    gap(page, 14);
    pair(
        page,
        r.star ? "★ 已收藏" : "☆ 收藏",
        () -> {
          r.star = !r.star;
          try {
            r.save();
            again.run();
          } catch (Exception e) {
            r.star = !r.star;
            say("保存失败");
          }
        },
        "编辑",
        () -> editor(r));
    gap(page, 12);
    List<String[]> ds = Import.dishes(r.title, r.text);
    if (!r.images.isEmpty()) {
      action(page, "开始做菜  ·  大图常亮", true, () -> view(r, 0));
      gap(page, 12);
    }
    if (!ds.isEmpty()) {
      label(page, "合集目录  /  " + ds.size() + " 道", 20, INK);
      gap(page, 8);
      for (int i = 0; i < ds.size(); i++) {
        String[] d = ds.get(i);
        int n = i;
        boolean hit = !query.trim().isEmpty() && d[0].contains(query.trim());
        action(
            page,
            (i + 1) + "   " + d[0],
            hit,
            () -> {
              screen(again);
              bar("合集", again);
              label(page, d[0], 25, INK);
              gap(page, 15);
              label(page, d[1], 19, INK).setTextIsSelectable(true);
              gap(page, 18);
              if (!r.images.isEmpty())
                action(
                    page,
                    "查看图片做法",
                    true,
                    () -> view(r, r.images.size() == ds.size() + 1 ? n + 1 : 0));
            });
        gap(page, 6);
      }
    }
    if (ds.isEmpty() && !r.title.matches(".*[0-9]+\\s*[道种款].*")) {
      List<String> steps = Import.steps(r.text);
      if (!steps.isEmpty()) {
        label(page, "分步做法", 20, INK);
        int order = 1;
        for (String s : steps) {
          gap(page, 10);
          TextView line = label(page, (order++) + "   " + s, 17, INK);
          pad(line, 14, 12);
          bg(line, WHITE, 16);
          line.setTextIsSelectable(true);
        }
      }
    }
    if (!r.text.isEmpty()) {
      gap(page, 15);
      label(page, "原文做法", 20, INK);
      gap(page, 10);
      TextView v = label(page, r.text, 17, INK);
      v.setTextIsSelectable(true);
      v.setLineSpacing(dp(6), 1);
    }
    gap(page, 14);
    for (int i = 0; i < r.images.size(); i++) {
      int k = i;
      LinearLayout l = box(page, true);
      thumb(l, r, i);
      label(l, "    第 " + (i + 1) + " 张   ·   点击放大", 16, GREEN);
      l.setOnClickListener(v -> view(r, k));
      gap(page, 8);
    }
    if (!r.url.isEmpty())
      action(
          page,
          "查看来源链接",
          false,
          () ->
              new AlertDialog.Builder(this)
                  .setTitle("原始链接")
                  .setMessage(r.url)
                  .setPositiveButton("关闭", null)
                  .show());
    gap(page, 18);
    TextView del =
        action(
            page,
            "删除菜谱",
            false,
            () ->
                new AlertDialog.Builder(this)
                    .setMessage("删除这篇菜谱及本地配图？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton(
                        "删除",
                        (d, w) -> {
                          r.clean(true);
                          home();
                        })
                    .show());
    del.setTextColor(ORANGE);
  }

  void view(Recipe r, int i) {
    Runnable exit = () -> detail(r);
    screen(exit);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    bar((i + 1) + " / " + r.images.size() + "   屏幕常亮", exit);
    pair(
        page,
        i == 0 ? "返回菜谱" : "上一张",
        () -> {
          if (i == 0) exit.run();
          else view(r, i - 1);
        },
        i + 1 == r.images.size() ? "完成" : "下一张",
        () -> {
          if (i + 1 == r.images.size()) exit.run();
          else view(r, i + 1);
        });
    gap(page, 12);
    Bitmap b = r.bitmap(i, 3200);
    if (b == null) {
      say("无法读取这张图片");
      return;
    }
    HorizontalScrollView pan = new HorizontalScrollView(this);
    page.addView(pan, -1, -2);
    ImageView img = new ImageView(this);
    img.setImageBitmap(b);
    img.setAdjustViewBounds(true);
    pan.addView(img);
    pan.post(() -> zoom(img, b, pan.getWidth()));
    ScrollView vertical = (ScrollView) page.getParent();
    GestureDetector taps = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
      @Override public boolean onDown(MotionEvent e) { return true; }

      @Override public boolean onDoubleTap(MotionEvent e) {
        int width = pan.getWidth();
        if (width <= 0 || img.getWidth() <= 0) return false;
        int target = img.getWidth() > width ? width : width * 2;
        float scale = (float) target / img.getWidth();
        // 让手指下的图片位置在缩放前后保持不动，边缘由滚动容器限位。
        int x = pan.getScrollX() + Math.round(e.getX() * (scale - 1));
        int y = vertical.getScrollY() + Math.round(e.getY() * (scale - 1));
        img.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
          @Override public void onLayoutChange(View v, int l, int t, int r, int bottom,
              int oldL, int oldT, int oldR, int oldBottom) {
            v.removeOnLayoutChangeListener(this);
            v.post(() -> {
              pan.scrollTo(x, 0);
              vertical.scrollTo(0, y);
            });
          }
        });
        zoom(img, b, target);
        return true;
      }
    });
    img.setOnTouchListener((v, event) -> {
      taps.onTouchEvent(event);
      return true;
    });
    label(page, "双击放大或还原，拖动查看细节", 13, MUTED);
  }

  void zoom(ImageView v, Bitmap b, int w) {
    v.setLayoutParams(
        new FrameLayout.LayoutParams(
            w, Math.max(1, (int) (w * (double) b.getHeight() / b.getWidth()))));
  }

  void editor(Recipe r) {
    draft = r;
    Runnable quit =
        () ->
            new AlertDialog.Builder(this)
                .setMessage("放弃本次编辑？")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton(
                    "放弃",
                    (d, w) -> {
                      try {
                        r.load();
                        r.clean(false);
                        detail(r);
                      } catch (Exception e) {
                        if (!r.data().getBaseFile().exists()) r.clean(true);
                        home();
                      }
                    })
                .show();
    screen(quit);
    bar("编辑菜谱", quit);
    name = input(page, "菜名或合集标题", r.title, false);
    tag = input(page, "分类，例如：海鲜、快手菜", r.tag, false);
    body = input(page, "食材、做法或原文", r.text, true);
    if (!r.url.isEmpty()) {
      label(page, "已保留来源链接", 14, MUTED);
      gap(page, 8);
    }
    pair(
        page,
        "添加图片",
        this::pick,
        "保存菜谱",
        () -> {
          String t = name.getText().toString().trim();
          if (t.isEmpty()) {
            name.setError("请填写菜名");
            return;
          }
          r.title = t;
          r.text = body.getText().toString();
          r.tag = tag.getText().toString();
          try {
            r.save();
            draft = null;
            detail(r);
          } catch (Exception e) {
            say("保存失败，请检查存储空间");
          }
        });
    gap(page, 16);
    label(page, "图片顺序  ·  首张为封面", 16, MUTED);
    pics = box(page, false);
    refresh();
  }

  void refresh() {
    pics.removeAllViews();
    Recipe r = draft;
    for (int i = 0; i < r.images.size(); i++) {
      int n = i;
      gap(pics, 9);
      LinearLayout row = box(pics, true);
      thumb(row, r, i);
      label(row, "  " + (i + 1) + "  ", 14, INK);
      grow(action(row, "排序 / 裁图", false, () -> options(r, n)));
    }
  }

  void options(Recipe r, int n) {
    new AlertDialog.Builder(this)
        .setItems(
            new String[] {"设为封面", "向前移", "向后移", "裁剪宫格", "移除图片"},
            (d, which) -> {
              if (which == 3) {
                crop(r, n);
                return;
              }
              String file = r.images.remove(n);
              if (which != 4)
                r.images.add(
                    which == 0
                        ? 0
                        : which == 1 ? Math.max(0, n - 1) : Math.min(n + 1, r.images.size()),
                    file);
              refresh();
            })
        .show();
  }

  void crop(Recipe r, int n) {
    Bitmap b = r.bitmap(n, 2600);
    if (b == null) {
      say("图片不可用");
      return;
    }
    LinearLayout content = box(null, false);
    pad(content, 12, 4);
    ImageView preview = new ImageView(this);
    preview.setImageBitmap(b);
    preview.setAdjustViewBounds(true);
    content.addView(preview, -1, dp(210));
    TextView info = label(content, "跳过顶部 0%", 14, MUTED);
    SeekBar bar = new SeekBar(this);
    bar.setMax(60);
    content.addView(bar, -1, -2);
    Spinner choices = new Spinner(this);
    choices.setAdapter(
        new ArrayAdapter<>(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            new String[] {"四宫格 · 2列2行", "六宫格 · 2列3行", "上下两张", "左右两张", "九宫格 · 3列3行", "仅裁掉顶部"}));
    content.addView(choices, -1, -2);
    Runnable draw =
        () -> {
          int k = choices.getSelectedItemPosition();
          if (k < 0) return;
          int w = preview.getWidth(), h = preview.getHeight();
          if (w < 1 || h < 1) return;
          float scale = Math.min((float) w / b.getWidth(), (float) h / b.getHeight());
          float dx = (w - scale * b.getWidth()) / 2, dy = (h - scale * b.getHeight()) / 2;
          float y0 = dy + (h - 2 * dy) * bar.getProgress() / 100f;
          preview.getOverlay().clear();
          int cols = COL[k], rows = ROW[k];
          for (int i = 0; i < rows; i++)
            for (int j = 0; j < cols; j++) {
              GradientDrawable line = new GradientDrawable();
              line.setStroke(dp(1), 0xff00ff99);
              line.setBounds(
                  (int) (dx + j * (w - 2 * dx) / cols),
                  (int) (y0 + i * (h - dy - y0) / rows),
                  (int) (dx + (j + 1) * (w - 2 * dx) / cols),
                  (int) (y0 + (i + 1) * (h - dy - y0) / rows));
              preview.getOverlay().add(line);
            }
        };
    choices.setOnItemSelectedListener(
        new AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(AdapterView<?> a) {}

          public void onItemSelected(AdapterView<?> a, View v, int p, long id) {
            draw.run();
          }
        });
    bar.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onProgressChanged(SeekBar v, int i, boolean f) {
            info.setText("跳过顶部 " + i + "%");
            draw.run();
          }

          public void onStartTrackingTouch(SeekBar v) {}

          public void onStopTrackingTouch(SeekBar v) {}
        });
    new AlertDialog.Builder(this)
        .setTitle("按绿框拆分此图")
        .setView(content)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "拆分",
            (d, w) -> {
              int k = choices.getSelectedItemPosition();
              try {
                r.crop(n, b, b.getHeight() * bar.getProgress() / 100, COL[k], ROW[k]);
                refresh();
              } catch (Exception e) {
                say("裁剪失败，保留原图");
              }
            })
        .show();
    preview.post(draw);
  }

  static final int[] COL = {2, 2, 1, 2, 3, 1}, ROW = {2, 3, 2, 1, 3, 1};

  void pick() {
    Intent i =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    try {
      startActivityForResult(i, 42);
    } catch (Exception e) {
      say("没有可用的图片选择器");
    }
  }

  @Override
  protected void onActivityResult(int req, int result, Intent data) {
    super.onActivityResult(req, result, data);
    if (req == 42 && result == RESULT_OK && data != null && draft != null) attach(data);
  }

  void attach(Intent data) {
    ArrayList<Uri> uris = new ArrayList<>();
    ClipData clip = data.getClipData();
    if (clip != null) {
      for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
    } else if (data.getData() != null) uris.add(data.getData());
    else if (Intent.ACTION_SEND_MULTIPLE.equals(data.getAction())) {
      ArrayList<Uri> a = data.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
      if (a != null) uris.addAll(a);
    } else uris.add(data.getParcelableExtra(Intent.EXTRA_STREAM));
    Recipe r = draft;
    AlertDialog p = new AlertDialog.Builder(this).setMessage("正在保存图片…").setCancelable(false).show();
    worker.execute(
        () -> {
          int start = r.images.size();
          for (Uri u : uris) {
            try {
              if (u != null && "content".equals(u.getScheme()))
                r.add(Import.read(getContentResolver().openInputStream(u), 12582912));
            } catch (Exception ignored) {
            }
          }
          runOnUiThread(
              () -> {
                if (isDestroyed()) return;
                p.dismiss();
                refresh();
                if (r.images.size() - start != uris.size()) say("部分图片不可用或超过 12 MB");
              });
        });
  }
}
