package cn.family.cookbook;

import cn.family.cookbook.CookPlan.Step;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.animation.TranslateAnimation;
import android.text.style.ForegroundColorSpan;
import java.util.regex.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class Main extends Activity {
  static final int INK = 0xff233e32,
      GREEN = 0xff427155,
      CREAM = 0xfffaf8f1,
      PALE = 0xffe4efdf,
      WHITE = 0xffffffff,
      MUTED = 0xff66766a,
      ORANGE = 0xffa24421;
  final ArrayList<Recipe> book = new ArrayList<>();
  final ExecutorService worker = Executors.newSingleThreadExecutor();
  final android.util.LruCache<String, Bitmap> thumbs = new android.util.LruCache<>(30);
  File root;
  LinearLayout page;
  Runnable back;
  String query = "", homeType = "全部";
  boolean favorites, busy;
  Recipe draft, videoPreview;
  EditText name, body, tag;
  LinearLayout pics, pictureBar;
  final ArrayDeque<ArrayList<String>> imageHistory = new ArrayDeque<>();
  final Set<String> selectedImages = new HashSet<>();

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
    if (p.getOrientation() == LinearLayout.VERTICAL) gap(p, 10);
    return v;
  }

  void say(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  void screen(Runnable prev) {
    ScrollView scroll = new ScrollView(this);
    page = box(null, false);
    scroll.addView(page);
    pad(page, 17, 22);
    show(scroll, prev);
    page.setFocusableInTouchMode(true);
    page.requestFocus();
  }

  void show(View content, Runnable prev) {
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    back = prev;
    content.setBackgroundColor(CREAM);
    content.setOnApplyWindowInsetsListener(
        (v, i) -> {
          v.setPadding(
              i.getSystemWindowInsetLeft(),
              i.getSystemWindowInsetTop(),
              i.getSystemWindowInsetRight(),
              i.getSystemWindowInsetBottom());
          return i;
        });
    setContentView(content);
    content.requestApplyInsets();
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
    if (videoPreview != null) videoPreview.clean(true);
    super.onDestroy();
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().setStatusBarColor(CREAM);
    getWindow().setNavigationBarColor(WHITE);
    getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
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

  // 统一使用 24 单位画布绘制菜谱、今日、买菜、做菜和搜索图标。
  private View drawing(int type, int color) {
    return new View(this) {
      final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      protected void onDraw(Canvas c) {
        int size = Math.min(getWidth(), getHeight());
        c.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
        c.scale(size / 24f, size / 24f);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeWidth(1.65f);
        pen.setColor(color);
        Path path = new Path();
        switch (type) {
          case 0:
            path.moveTo(12, 6); path.quadTo(7, 3, 2, 5); path.lineTo(2, 19);
            path.quadTo(7, 17, 12, 20); path.quadTo(17, 17, 22, 19);
            path.lineTo(22, 5); path.quadTo(17, 3, 12, 6); path.close();
            c.drawLine(12, 6, 12, 20, pen);
            break;
          case 1:
            c.drawRoundRect(4, 4, 20, 21, 3, 3, pen);
            c.drawLine(8, 2, 8, 6, pen); c.drawLine(16, 2, 16, 6, pen);
            c.drawLine(4, 9, 20, 9, pen);
            path.moveTo(9, 15); path.lineTo(11, 17); path.lineTo(15, 13);
            break;
          case 2:
            path.moveTo(2, 9); path.lineTo(5, 20); path.lineTo(19, 20);
            path.lineTo(22, 9); path.close();
            c.drawLine(6, 9, 10, 3, pen); c.drawLine(18, 9, 14, 3, pen);
            c.drawLine(9, 13, 9, 16, pen); c.drawLine(15, 13, 15, 16, pen);
            break;
          case 3:
            c.drawRoundRect(4, 10, 20, 20, 3, 3, pen);
            c.drawLine(2, 13, 4, 13, pen); c.drawLine(20, 13, 22, 13, pen);
            c.drawLine(4, 7, 20, 7, pen); c.drawLine(10, 4, 14, 4, pen);
            break;
          case 4:
            c.drawCircle(10, 10, 7, pen); c.drawLine(15, 15, 21, 21, pen);
            break;
        }
        c.drawPath(path, pen);
      }
    };
  }

  LinearLayout kitchen(int active, String title, Runnable prev) {
    LinearLayout layout = box(null, false);
    page = box(null, false);
    LinearLayout.LayoutParams content = new LinearLayout.LayoutParams(-1, 0, 1);
    boolean shopping = active == 2 && !picked.isEmpty();
    boolean cooking = active == 3 && !picked.isEmpty();
    if (active == 0 || shopping || cooking) {
      layout.addView(page, content);
      page.setPadding(dp(16), dp(shopping || cooking ? 4 : 18), dp(16), 0);
    } else {
      ScrollView scroll = new ScrollView(this);
      layout.addView(scroll, content);
      scroll.addView(page);
      pad(page, 16, 18);
    }
    LinearLayout head = box(shopping ? box(page, false) : page, true);
    grow(label(head, title, shopping || cooking ? 22 : 28, INK));
    if (!shopping) gap(page, cooking ? 5 : 16);
    LinearLayout nav = box(layout, true);
    nav.setBackgroundColor(WHITE);
    pad(nav, 8, 6);
    String[] names = {"菜谱", "今日", "买菜", "做菜"};
    for (int i = 0; i < names.length; i++) {
      final int tab = i;
      boolean on = tab == active;
      LinearLayout link = box(nav, false);
      grow(link);
      link.setGravity(Gravity.CENTER);
      pad(link, 0, 5);
      link.setSelected(on);
      if (on) bg(link, PALE, 18);
      else link.setOnClickListener(v -> navigate(tab));
      link.addView(drawing(tab, on ? GREEN : MUTED), dp(24), dp(24));
      TextView text = label(link, names[tab], 13, on ? GREEN : MUTED);
      text.setGravity(Gravity.CENTER);
      if (on) text.setTypeface(Typeface.DEFAULT_BOLD);
    }
    if (shopping) layout.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
      int height = b - t - v.getPaddingTop() - v.getPaddingBottom();
      nav.setVisibility(height < dp(245) ? View.GONE : View.VISIBLE);
    });
    show(layout, prev);
    layout.setFocusableInTouchMode(true);
    layout.requestFocus();
    return head;
  }

  void typeBar(LinearLayout parent, String first, String selected, java.util.function.Consumer<String> change) {
    HorizontalScrollView scroll = new HorizontalScrollView(this);
    scroll.setHorizontalScrollBarEnabled(false);
    parent.addView(scroll, -1, -2);
    LinearLayout row = box(null, true);
    scroll.addView(row);
    List<String> types = new ArrayList<>(Recipe.TYPES);
    types.add(0, first);
    for (String type : types) {
      boolean active = type.equals(selected);
      TextView button = action(row, type, active, () -> {
        for (int i = 0; i < row.getChildCount(); i++) {
          TextView v = (TextView) row.getChildAt(i);
          boolean on = type.contentEquals(v.getText());
          v.setSelected(on);
          v.setTextColor(on ? GREEN : MUTED);
          bg(v, on ? PALE : WHITE, 20);
        }
        change.accept(type);
      });
      button.setSelected(active);
      button.setMinHeight(dp(38));
      button.setTextColor(active ? GREEN : MUTED);
      bg(button, active ? PALE : WHITE, 20);
      ((LinearLayout.LayoutParams) button.getLayoutParams()).rightMargin = dp(6);
      if (active) scroll.post(() -> scroll.scrollTo(button.getLeft() - scroll.getWidth() / 2, 0));
    }
    gap(parent, 8);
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
    loadPlan();
    if (picked.retainAll(choices().keySet())) savePlan();
    LinearLayout head = kitchen(0, "我的菜谱", null);
    TextView favorite = icon(head, favorites ? "♥" : "♡", favorites ? "查看全部" : "只看收藏");
    favorite.setOnClickListener(v -> { favorites = !favorites; home(); });
    TextView add = icon(head, "＋", "导入菜谱");
    bg(add, GREEN, 24);
    add.setTextColor(WHITE);
    add.setOnClickListener(v -> addPage());
    LinearLayout field = box(page, true);
    bg(field, WHITE, 20);
    pad(field, 14, 0);
    field.addView(drawing(4, MUTED), dp(20), dp(20));
    EditText search = input(field, "搜索菜名、食材或合集", query, false);
    grow(search);
    gap(page, 12);
    LinearLayout layout = (LinearLayout) page.getParent();
    LinearLayout summary = box(null, true);
    layout.addView(summary, 1, new LinearLayout.LayoutParams(-1, -2));
    pad(summary, 16, 7);
    TextView count = label(summary, "", 17, INK);
    grow(count);
    action(summary, "查看今日菜单  ›", true, this::planDay);
    summary.setOnClickListener(v -> planDay());
    count.setText("已选 " + picked.size() + " 道");
    ScrollView scroll = new ScrollView(this);
    LinearLayout results = box(null, false);
    results.setPadding(0, 0, 0, dp(18));
    scroll.addView(results);
    Runnable refresh = () -> {
      showList(results, count);
      scroll.scrollTo(0, 0);
    };
    typeBar(page, "全部", homeType, type -> {
      homeType = type;
      refresh.run();
    });
    page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    refresh.run();
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int i, int j, int k) {}

          public void onTextChanged(CharSequence s, int i, int j, int k) {}

          public void afterTextChanged(Editable s) {
            query = s.toString();
            refresh.run();
          }
        });
  }

  void showList(LinearLayout p, TextView count) {
    LinearLayout line = null;
    p.removeAllViews();
    String q = query.trim().toLowerCase(Locale.ROOT);
    for (Recipe r : book) {
      if (favorites && !r.star) continue;
      String display = r.name();
      List<String[]> ds = Import.dishes(r.title, r.text);
      String type = ds.isEmpty() ? r.type(display) : r.category;
      boolean all = homeType.equals("全部");
      String meta = display + " " + r.searchableTitle() + " " + r.tag + " " + type;
      boolean titleHit = meta.toLowerCase(Locale.ROOT).contains(q);
      List<String> hits = new ArrayList<>();
      Set<String> types = new LinkedHashSet<>();
      if (!type.isEmpty()) types.add(type);
      for (String[] d : ds) {
        String child = Import.type(d[0], d[1]);
        types.add(child);
        if (!all && !homeType.equals(child)) continue;
        if ((titleHit && !all) || (!q.isEmpty() && (d[0] + " " + d[1] + " " + child).toLowerCase(Locale.ROOT).contains(q)))
          hits.add(d[0]);
      }
      if (hits.isEmpty() && ((!all && !homeType.equals(type))
          || (!titleHit && !r.text.toLowerCase(Locale.ROOT).contains(q)
              && !r.photoText().toLowerCase(Locale.ROOT).contains(q)))) continue;
      if (line == null) {
        line = box(p, true);
        line.setGravity(Gravity.TOP);
        gap(p, 12);
      } else line.addView(new Space(this), dp(12), 1);
      LinearLayout tile = box(line, false);
      grow(tile);
      bg(tile, WHITE, 18);
      tile.setClipToOutline(true);
      cover(tile, r, 0, true);
      LinearLayout caption = box(tile, false);
      pad(caption, 10, 9);
      TextView title = label(caption, (r.star ? "★ " : "") + display, 16, INK);
      title.setTypeface(Typeface.DEFAULT_BOLD);
      title.setMaxLines(2);
      title.setEllipsize(TextUtils.TruncateAt.END);
      LinearLayout tools = box(caption, true);
      String sub = ds.isEmpty() ? type : "合集 · " + ds.size() + " 道";
      if (!r.tag.isEmpty() && !types.contains(r.tag)) sub += "  " + r.tag;
      TextView category = label(tools, sub, 13, MUTED);
      grow(category);
      category.setMaxLines(2);
      category.setEllipsize(TextUtils.TruncateAt.END);
      TextView pick = icon(tools, "", "");
      pick.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
      pick.setTextSize(21);
      String id = r.dir.getName();
      Runnable update = () -> {
        boolean on = picked.contains(id);
        if (!ds.isEmpty()) for (String k : picked) if (k.startsWith(id + "#")) on = true;
        bg(pick, on ? GREEN : PALE, 19);
        pick.setTextColor(on ? WHITE : GREEN);
        pick.setText(on ? "✓" : "＋");
        pick.setContentDescription(!ds.isEmpty() ? "选择合集中的菜" : on ? "从今日移除" : "加入今日");
        count.setText("已选 " + picked.size() + " 道");
      };
      update.run();
      pick.setOnClickListener(v -> {
        if (!ds.isEmpty()) { chooseDishes(r, update); return; }
        if (!picked.remove(id)) picked.add(id);
        savePlan();
        update.run();
      });
      if (!hits.isEmpty()) {
        TextView match = label(caption, TextUtils.join("、", hits), 13, GREEN);
        match.setMaxLines(2);
        match.setEllipsize(TextUtils.TruncateAt.END);
      }
      tile.setOnClickListener(v -> detail(r));
      if (line.getChildCount() == 3) line = null;
    }
    if (line != null) {
      line.addView(new Space(this), dp(12), 1);
      line.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
    }
    if (p.getChildCount() == 0) {
      gap(p, 38);
      label(p, book.isEmpty() ? "先收下第一道喜欢的菜" : "没有匹配的菜谱", 21, INK);
      gap(p, 10);
      label(
          p,
          book.isEmpty() ? "在小红书复制分享文案，点右上角「＋」导入。也可以从系统分享面板发送给家常菜谱。" : "换个关键词，或查看全部菜谱。",
          16,
          MUTED);
      if (!book.isEmpty()) action(p, "清除筛选", false, () -> {
        query = "";
        favorites = false;
        homeType = "全部";
        home();
      });
    }
  }

  private void chooseDishes(Recipe recipe, Runnable update) {
    List<String> keys = new ArrayList<>(), names = new ArrayList<>();
    for (Map.Entry<String, String[]> e : choices().entrySet()) {
      String[] item = e.getValue();
      if (!recipe.dir.getName().equals(item[2])) continue;
      keys.add(e.getKey());
      names.add(item.length > 3 ? item[3] : "整篇合集");
    }
    boolean[] selected = new boolean[keys.size()];
    for (int i = 0; i < keys.size(); i++) selected[i] = picked.contains(keys.get(i));
    new AlertDialog.Builder(this).setTitle(recipe.name())
        .setMultiChoiceItems(names.toArray(new String[0]), selected, (dialog, index, on) -> {
          String key = keys.get(index);
          if (on) picked.add(key); else picked.remove(key);
          savePlan();
          update.run();
        }).setPositiveButton("完成", null).show();
  }

  // 仅绘制到可见区域时才取缩略图，卡片本身不持有整库位图。
  void cover(LinearLayout parent, Recipe r, int index, boolean large) {
    FrameLayout frame = new FrameLayout(this);
    parent.addView(frame, large ? -1 : dp(64), dp(large ? 142 : 64));
    bg(frame, 0xffe8eddd, large ? 0 : 13);
    frame.setClipToOutline(true);
    int size = dp(large ? 50 : 28);
    frame.addView(drawing(3, 0xff859e7f), new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
    if (index < 0 || index >= r.images.size()) return;
    ImageView photo = new ImageView(this) {
      final Rect bounds = new Rect();
      boolean visible;
      final ViewTreeObserver.OnPreDrawListener update = () -> {
        boolean now = getLocalVisibleRect(bounds);
        if (visible != now) {
          visible = now;
          setImageBitmap(now ? thumbnail(r, index) : null);
        }
        return true;
      };
      protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(update);
      }
      protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(update);
        super.onDetachedFromWindow();
      }
    };
    photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
    frame.addView(photo, -1, -1);
  }

  void thumb(LinearLayout row, Recipe r, int i) {
    ImageView v = new ImageView(this);
    v.setScaleType(ImageView.ScaleType.CENTER_CROP);
    bg(v, PALE, 12);
    v.setClipToOutline(true);
    row.addView(v, dp(86), dp(86));
    v.setImageBitmap(thumbnail(r, i));
  }

  private Bitmap thumbnail(Recipe r, int i) {
    String key = r.images.get(i);
    Bitmap b = thumbs.get(key);
    if (b == null) {
      b = r.bitmap(i, 384);
      if (b != null) thumbs.put(key, b);
    }
    return b;
  }

  void addPage() {
    screen(this::home);
    bar("收录菜谱", this::home);
    label(page, "从分享链接导入", 24, INK);
    gap(page, 10);
    EditText v = input(page, "粘贴小红书或抖音分享文案、链接…", "", true);
    action(page, "识别链接并导入", true, () -> receive(v.getText().toString()));
    gap(page, 12);
    label(page, "图文自动保存，视频先在本机识别，预览后手动保存。仅支持公开内容。", 14, MUTED);
    gap(page, 12);
    action(page, "视频导入设置", false, this::videoSettings);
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
    screen(this::home);
    LinearLayout loading = page;
    gap(page, 55);
    label(page, "正在整理菜谱…", 25, INK);
    gap(page, 12);
    TextView state = label(page, "读取分享页面，请稍候", 16, MUTED);
    page.addView(new ProgressBar(this));
    TextView cancel = action(page, "取消", false, back);
    Import a = new Import();
    worker.execute(() -> {
      boolean loaded;
      try {
        a.load(link);
        loaded = true;
      } catch (Exception e) {
        loaded = false;
      }
      boolean ok = loaded;
      runOnUiThread(() -> {
        if (isDestroyed() || loading != page) return;
        Recipe r = newRecipe();
        r.url = link;
        r.id = a.id;
        r.videoSource = a.video;
        r.title = a.title.isEmpty() ? raw.substring(0, raw.indexOf(link)).trim() : a.title;
        r.text = a.text;
        for (Recipe old : book) {
          if (!link.equals(old.url) && (a.id.isEmpty() || !a.id.equals(old.id))) continue;
          if (ok && a.video) {
            new AlertDialog.Builder(this).setTitle("已收录同一来源")
                .setMessage("《" + old.name() + "》可能只保存了封面。重新导入视频会另存为新菜谱。")
                .setNegativeButton("查看原菜谱", (d, w) -> detail(old))
                .setPositiveButton("另存一份", (d, w) -> importVideo(a, r))
                .setOnCancelListener(d -> home()).show();
            return;
          }
          if (!a.video && needsReading(old)) {
            supplement(old);
            return;
          }
          if (!old.images.isEmpty() || localVideo(old).isFile()) {
            say("已经收录，已打开原菜谱");
            detail(old);
            return;
          }
        }
        if (!ok) {
          editor(r);
          say("无法读取页面，已保留链接，可补充正文或图片");
        } else if (a.video) importVideo(a, r);
        else {
          cancel.setVisibility(View.GONE);
          importPhotos(a, r, state);
        }
      });
    });
  }

  void importPhotos(Import a, Recipe r, TextView state) {
    busy = true;
    worker.execute(
        () -> {
          boolean saved = false;
          int lost = 0;
          try {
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
          String result = saved && !a.video && !r.images.isEmpty() ? readPhotos(r, state) : "";
          int missing = lost;
          boolean ok = saved;
          runOnUiThread(
              () -> {
                busy = false;
                if (isDestroyed()) return;
                if (ok) {
                  detail(r, result);
                  say((missing == 0 ? "已保存到本机" : "已保存，缺少 " + missing + " 张图，可在编辑中补充")
                      + (result.isEmpty() ? "" : "，" + result));
                } else {
                  editor(r);
                  say("未能自动保存，已保留链接，可补充正文或图片");
                }
              });
        });
  }

  boolean needsReading(Recipe r) {
    return (r.id.startsWith("xhs:") || r.id.startsWith("dy:")) && !r.videoSource && !localVideo(r).isFile()
        && !r.readings.keySet().containsAll(r.images);
  }

  String readPhotos(Recipe r, TextView state) {
    return readPhotos(r, state, null);
  }

  String readPhotos(Recipe r, TextView state, String redoImage) {
    Map<String, String> added = new HashMap<>();
    String reason = "未读到清晰的中文，请查看原图或在编辑中补充做法";
    try (LocalOcr ocr = new LocalOcr(this)) {
      for (int i = 0; i < r.images.size(); i++) {
        if (worker.isShutdown() || Thread.currentThread().isInterrupted()) return "";
        String image = r.images.get(i);
        if (redoImage == null ? r.readings.containsKey(image) : !image.equals(redoImage)) continue;
        String progress = "离线识别图片  " + (i + 1) + " / " + r.images.size();
        runOnUiThread(() -> state.setText(progress));
        Bitmap bitmap = null;
        try {
          bitmap = r.bitmap(i, 2048);
          if (bitmap == null) {
            reason = "本地图片无法打开，请在编辑中检查图片";
            continue;
          }
          String text = ocr.readPage(bitmap).trim();
          if (!text.isEmpty()) added.put(image, text);
        } catch (Exception e) {
          reason = "处理第 " + (i + 1) + " 张图片时出错，请检查原图后重试";
        } finally {
          if (bitmap != null) bitmap.recycle();
        }
      }
    } catch (LinkageError e) {
      return "手机未能加载离线识别组件，可先查看原图";
    } catch (OutOfMemoryError e) {
      return "可用内存不足，请关闭其他应用后重试";
    } catch (Exception e) {
      return "离线识别或中文字库加载失败，请检查存储空间后重试";
    }
    if (worker.isShutdown()) return "";
    if (added.isEmpty()) return reason;
    String old = redoImage == null ? null : r.readings.get(redoImage);
    r.readings.putAll(added);
    try {
      r.save();
      return "已识别 " + added.size() + " 张图，请对照原图核对";
    } catch (Exception e) {
      if (old != null) r.readings.put(redoImage, old);
      else r.readings.keySet().removeAll(added.keySet());
      return "识别结果保存失败，请检查存储空间后重试";
    }
  }

  void supplement(Recipe r) {
    supplement(r, null);
  }

  void supplement(Recipe r, String redoImage) {
    screen(() -> detail(r));
    busy = true;
    gap(page, 55);
    label(page, redoImage == null ? "补识别图片文字" : "重新识别图片文字", 25, INK);
    TextView state = label(page, "准备离线识别…", 16, MUTED);
    page.addView(new ProgressBar(this));
    worker.execute(() -> {
      String result = readPhotos(r, state, redoImage);
      runOnUiThread(() -> {
        busy = false;
        if (isDestroyed()) return;
        detail(r, result);
        say(redoImage == null ? "已保留原文和图片，" + result : result);
      });
    });
  }

  SharedPreferences videoPrefs() {
    return getSharedPreferences("video_import", MODE_PRIVATE);
  }

  void videoSettings() {
    SharedPreferences prefs = videoPrefs();
    String[] keys = {"wifi", "keep", "shots", "ocr"};
    String[] labels = {"仅在 Wi-Fi 下下载视频", "保留原视频（仅应用内播放）", "提取步骤截图", "离线识别画面字幕"};
    boolean[] checked = new boolean[keys.length];
    for (int i = 0; i < keys.length; i++) checked[i] = prefs.getBoolean(keys[i], i != 1);
    new AlertDialog.Builder(this).setTitle("视频导入设置")
        .setMultiChoiceItems(labels, checked, (d, i, value) -> checked[i] = value)
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          SharedPreferences.Editor edit = prefs.edit();
          for (int i = 0; i < keys.length; i++) edit.putBoolean(keys[i], checked[i]);
          edit.apply();
        }).show();
  }

  boolean onWifi() {
    android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
    android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
    return caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
  }

  File localVideo(Recipe r) {
    return new File(r.dir, "video.mp4");
  }

  void importVideo(Import a, Recipe r) {
    SharedPreferences prefs = videoPrefs();
    boolean wifi = prefs.getBoolean("wifi", true), keep = prefs.getBoolean("keep", false);
    boolean shots = prefs.getBoolean("shots", true), ocr = prefs.getBoolean("ocr", true);
    if (!shots && !ocr && !keep) {
      editor(r, "未开启截图、字幕或原视频保留，仅导入分享文案。可补充后保存。");
      return;
    }
    java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
    java.util.function.BooleanSupplier cancelled = () -> stop.get() || worker.isShutdown();
    screen(() -> {
      stop.set(true);
      home();
    });
    gap(page, 55);
    label(page, "导入视频菜谱", 25, INK);
    gap(page, 12);
    TextView state = label(page, "准备下载视频…", 16, MUTED);
    page.addView(new ProgressBar(this));
    action(page, "取消导入", false, back);
    java.util.function.Consumer<String> progress = s -> runOnUiThread(() -> {
      if (!cancelled.getAsBoolean()) state.setText(s);
    });
    worker.execute(() -> {
      File file = keep ? localVideo(r) : new File(getCacheDir(), r.dir.getName() + ".mp4");
      boolean downloaded = false;
      String result;
      try {
        if (wifi && !onWifi()) throw new CancellationException();
        if (keep) r.dir.mkdirs();
        a.downloadVideo(file, cancelled, s -> {
          if (wifi && !onWifi()) throw new CancellationException();
          progress.accept(s);
        });
        downloaded = true;
        if (cancelled.getAsBoolean()) throw new CancellationException();
        progress.accept("正在本机分析视频…");
        result = VideoFrames.extract(this, file, r, shots, ocr, cancelled, progress);
      } catch (Exception e) {
        result = downloaded ? "视频识别未完成" : wifi && e instanceof CancellationException
            ? "仅允许 Wi-Fi 下载，请连接后重新导入" : "视频下载失败";
      } finally {
        if (!keep || !downloaded) file.delete();
      }
      String summary = result;
      runOnUiThread(() -> {
        if (cancelled.getAsBoolean()) {
          r.clean(true);
          return;
        }
        videoPreview = r;
        editor(r, summary + "。请核对或补充正文和配图，点保存后收录。"
            + (localVideo(r).isFile() ? "原视频将保存在应用内。" : ""));
      });
    });
  }

  void playVideo(File file) {
    VideoView player = new VideoView(this);
    Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen);
    LinearLayout layout = box(null, false);
    action(layout, "‹ 返回菜谱", false, dialog::dismiss);
    FrameLayout stage = new FrameLayout(this);
    layout.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
    stage.addView(player, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
    dialog.setContentView(layout);
    dialog.setOnDismissListener(d -> player.stopPlayback());
    player.setMediaController(new MediaController(this));
    player.setOnErrorListener((mp, what, extra) -> {
      dialog.dismiss();
      say("无法播放本地视频");
      return true;
    });
    dialog.show();
    player.setVideoPath(file.getAbsolutePath());
    player.start();
  }

  void detail(Recipe r) {
    detail(r, "");
  }

  void detail(Recipe r, String result) {
    detail(r, r.name(), r.text, Import.dishes(r.title, r.text), 0, this::home, false, result);
  }

  private Runnable detailActions(LinearLayout head, Recipe r, boolean whole) {
    action(head, whole ? "编辑" : "编辑整篇", true, () -> editor(r));
    TextView heart = icon(head, "", "");
    TextView more = icon(head, "⋯", "更多");
    more.setOnClickListener(v -> menu(r, v));
    Runnable star = () -> {
      heart.setText(r.star ? "♥" : "♡");
      heart.setTextColor(r.star ? ORANGE : GREEN);
      heart.setContentDescription(r.star ? "取消收藏" : "收藏");
    };
    heart.setOnClickListener(v -> {
      r.star = !r.star;
      try {
        r.save();
        star.run();
      } catch (Exception e) {
        r.star = !r.star;
        say("保存失败");
      }
    });
    return star;
  }

  private int dishImage(Recipe r, int count, int number) {
    return r.images.size() == count + 1 ? number : 0;
  }

  void detail(Recipe r, String title, String text, List<String[]> dishes, int firstImage, Runnable prev,
      boolean readOnly, String result) {
    LinearLayout layout = box(null, false);
    LinearLayout head = box(layout, true);
    pad(head, 6, 2);
    TextView arrow = icon(head, "‹", "返回");
    arrow.setOnClickListener(v -> prev.run());
    TextView name = label(head, title, 19, INK);
    grow(name);
    name.setMaxLines(2);
    name.setEllipsize(TextUtils.TruncateAt.END);
    boolean whole = text.equals(r.text);
    Runnable star = readOnly ? () -> {} : detailActions(head, r, whole);
    // 返回时复用原视图，保留勾选、页签及各自滚动位置。
    Runnable restore = () -> {
      star.run();
      page = layout;
      show(layout, prev);
    };
    restore.run();
    LinearLayout content = box(layout, false);
    content.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
    pad(content, 14, 0);
    File video = localVideo(r);
    if (video.isFile()) {
      action(content, "播放本地原视频", false, () -> playVideo(video));
      gap(content, 6);
    }
    if (!r.tag.trim().isEmpty()) {
      TextView tag = label(content, r.tag, 14, MUTED);
      tag.setSingleLine();
      tag.setEllipsize(TextUtils.TruncateAt.END);
      gap(content, 6);
    }
    boolean photos = !r.images.isEmpty();
    String raw = compact(text);
    boolean hasReadings = whole && !r.photoText().isEmpty();
    int[] index = {firstImage};
    Runnable open = () -> view(r, index[0], restore);
    if (photos) gallery(content, r, index, open, raw.isEmpty() && !hasReadings);
    if (photos) gap(content, 8);
    if (whole && !readOnly && !hasReadings && needsReading(r)) {
      label(content, result.isEmpty() ? "暂无图片文字，可离线识别本机已保存的图片" : result, 14, MUTED);
      action(content, "识别图片文字", false, () -> supplement(r));
    }
    LinearLayout tabs = box(content, true);
    Swipe pages = new Swipe();
    int cookingPage = 0;
    if (!raw.isEmpty() || hasReadings) {
      content.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
      if (hasReadings) {
        LinearLayout list = section(tabs, pages, "图片文字");
        label(list, "本机识别，食材用量和时间请核对原图。", 14, MUTED);
        for (int i = 0; i < r.images.size(); i++) {
          int pos = i;
          String image = r.images.get(i), value = r.readings.get(image);
          if (value == null || value.isEmpty()) continue;
          gap(list, 8);
          LinearLayout block = card(list), row = box(block, true);
          grow(action(row, "图 " + (i + 1) + " · 看原图", false, () -> view(r, pos, restore)));
          TextView words = label(block, "", 17, BODY);
          words.setTextIsSelectable(true);
          words.setText(highlight(value));
          if (readOnly) continue;
          if (!r.videoSource && !video.isFile())
            action(block, "重新识别图 " + (pos + 1), false, () ->
                new AlertDialog.Builder(this).setTitle("重新识别图 " + (pos + 1) + "？")
                    .setMessage("识别成功后会替换这张图的现有文字，包括手动校对的内容。其他图片不变。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("重新识别", (d, w) -> supplement(r, image)).show());
          action(row, "校对", false, () -> {
            LinearLayout form = box(null, false);
            EditText edit = input(form, "图片文字", r.readings.get(image), true);
            edit.setMaxLines(10);
            new AlertDialog.Builder(this).setTitle("校对图 " + (pos + 1)).setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", (d, w) -> {
                  String updated = edit.getText().toString().trim();
                  String old = updated.isEmpty() ? r.readings.remove(image) : r.readings.put(image, updated);
                  try {
                    r.save();
                    words.setText(highlight(updated));
                  } catch (Exception e) {
                    r.readings.put(image, old);
                    say("保存失败");
                  }
                }).show();
          });
        }
      }
      boolean structured = !dishes.isEmpty();
      if (structured) {
        LinearLayout list = section(tabs, pages, "合集目录 · " + dishes.size() + " 道");
        int n = 1;
        for (String[] dish : dishes) {
          boolean hit = !query.trim().isEmpty() && dish[0].contains(query.trim());
          int image = dishImage(r, dishes.size(), n);
          TextView item = action(list, n++ + "    " + dish[0] + "   ›", hit,
              () -> detail(r, dish[0], dish[1], Collections.emptyList(), image, restore, readOnly, ""));
          if (!hit) bg(item, WHITE, 14);
          item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
          gap(list, 8);
        }
      } else if (!whole || Import.dishCount(r.title) < 2) {
        List<String[]> ingredients = Import.ingredients(text);
        List<String[]> steps = Import.cooking(text);
        if (!ingredients.isEmpty()) checklist(section(tabs, pages, "食材清单"), ingredients);
        cookingPage = pages.getChildCount();
        structured = !steps.isEmpty();
        if (structured) instructions(section(tabs, pages, "制作步骤"), steps);
      }
      if (!raw.isEmpty()) prose(card(section(tabs, pages, "原文")), raw);
      pages.swipe = delta -> select(tabs, pages, pages.getDisplayedChild() + delta);
      select(tabs, pages, hasReadings && structured ? 1 : 0);
    } else if (!photos) {
      label(card(content), readOnly ? "暂无做法或图片。" : "暂无做法，点上方「编辑」补充正文或图片。", 16, MUTED);
      return;
    }
    LinearLayout footer = box(layout, false);
    pad(footer, 14, 10);
    TextView start = action(footer, "开始做菜  ·  " + (photos ? "大图" : "文字") + "常亮", true, open);
    if (!photos) {
      int target = cookingPage;
      start.setOnClickListener(v -> {
        boolean on = !layout.getKeepScreenOn();
        layout.setKeepScreenOn(on);
        start.setText(on ? "结束做菜  ·  屏幕常亮中" : "开始做菜  ·  文字常亮");
        if (on) select(tabs, pages, target);
      });
    }
  }

  TextView icon(LinearLayout parent, String symbol, String description) {
    TextView button = label(parent, symbol, 26, GREEN);
    button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
    button.setGravity(Gravity.CENTER);
    button.setContentDescription(description);
    return button;
  }

  void menu(Recipe r, View anchor) {
    PopupMenu popup = new PopupMenu(this, anchor);
    popup.getMenu().add(0, 1, 0, "编辑菜谱");
    if (!r.url.isEmpty()) popup.getMenu().add(0, 2, 1, "查看来源链接");
    if (needsReading(r))
      popup.getMenu().add(0, 4, 2, "补识别图片文字");
    popup.getMenu().add(0, 3, 3, "删除菜谱");
    popup.setOnMenuItemClickListener(item -> {
      switch (item.getItemId()) {
        case 1:
          editor(r);
          break;
        case 2:
          new AlertDialog.Builder(this).setTitle("原始链接").setMessage(r.url)
              .setNeutralButton("复制链接", (d, w) -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("原始链接", r.url));
                say("已复制链接");
              })
              .setPositiveButton("打开原文", (d, w) -> {
                try {
                  Uri uri = Uri.parse(r.url).normalizeScheme();
                  if (("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                      && !TextUtils.isEmpty(uri.getHost())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    return;
                  }
                } catch (RuntimeException ignored) {}
                say("无法打开原文，可复制链接后在浏览器打开");
              })
              .setNegativeButton("关闭", null).show();
          break;
        case 4:
          supplement(r);
          break;
        case 3:
          new AlertDialog.Builder(this).setMessage("删除整篇《" + r.name() + "》及本地配图"
              + (localVideo(r).isFile() ? "和原视频" : "") + "？")
              .setNegativeButton("取消", null)
              .setPositiveButton("删除", (d, w) -> {
                r.clean(true);
                home();
              }).show();
      }
      return true;
    });
    popup.show();
  }

  // 只接管明显的横划，纵向滚动、勾选及长按选字交给页内控件。
  class Swipe extends ViewFlipper {
    final int slop = ViewConfiguration.get(Main.this).getScaledTouchSlop();
    float x, y;
    boolean vertical;
    java.util.function.IntConsumer swipe;

    Swipe() {
      super(Main.this);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
      if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
        x = e.getX();
        y = e.getY();
        vertical = false;
      } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && !vertical) {
        float dx = Math.abs(e.getX() - x), dy = Math.abs(e.getY() - y);
        if (dx > slop && dx > dy) return true;
        vertical = dy > slop;
      }
      return false;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
      if (e.getActionMasked() == MotionEvent.ACTION_UP && !vertical) {
        float dx = e.getX() - x;
        if (Math.abs(dx) > Math.max(dp(36), Math.abs(e.getY() - y)))
          swipe.accept(dx < 0 ? 1 : -1);
      }
      return true;
    }

    void slide(int child, int direction) {
      int distance = getWidth() * direction;
      TranslateAnimation in = new TranslateAnimation(distance, 0, 0, 0);
      TranslateAnimation out = new TranslateAnimation(0, -distance, 0, 0);
      in.setDuration(180);
      out.setDuration(180);
      setInAnimation(in);
      setOutAnimation(out);
      setDisplayedChild(child);
    }
  }

  void gallery(LinearLayout p, Recipe r, int[] index, Runnable open, boolean onlyImages) {
    FrameLayout frame = new FrameLayout(this);
    bg(frame, PALE, 18);
    frame.setClipToOutline(true);
    if (onlyImages) p.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
    else p.addView(frame, -1, Math.round(getResources().getDisplayMetrics().heightPixels * .22f));
    Swipe photos = new Swipe();
    frame.addView(photos, -1, -1);
    TextView count = new TextView(this);
    count.setTextSize(13);
    count.setTextColor(WHITE);
    bg(count, 0x99000000, 14);
    pad(count, 10, 4);
    FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
    corner.setMargins(0, 0, dp(10), dp(10));
    frame.addView(count, corner);
    // 只保留当前与切换中两张预览，不一次解码整篇配图。
    for (int i = 0; i < 2; i++) {
      ImageView img = new ImageView(this);
      img.setScaleType(onlyImages ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
      img.setContentDescription("查看大图");
      img.setOnClickListener(v -> open.run());
      photos.addView(img, -1, -1);
    }
    photos.swipe = delta -> {
      int next = index[0] + delta;
      if (next < 0 || next >= r.images.size()) return;
      index[0] = next;
      int child = next % 2;
      Bitmap b = r.bitmap(next, 1200);
      ((ImageView) photos.getChildAt(child)).setImageBitmap(b);
      count.setText((b == null ? "图片不可用  " : "") + (next + 1) + " / " + r.images.size());
      if (delta == 0) photos.setDisplayedChild(child);
      else photos.slide(child, delta);
    };
    photos.swipe.accept(0);
  }

  LinearLayout section(LinearLayout tabs, Swipe pages, String title) {
    int index = pages.getChildCount();
    TextView tab = label(tabs, title, 16, GREEN);
    grow(tab);
    tab.setGravity(Gravity.CENTER);
    tab.setMinHeight(dp(48));
    tab.setOnClickListener(v -> select(tabs, pages, index));
    ScrollView scroll = new ScrollView(this);
    pages.addView(scroll, -1, -1);
    LinearLayout list = box(null, false);
    scroll.addView(list);
    gap(list, 6);
    return list;
  }

  void select(LinearLayout tabs, Swipe pages, int index) {
    if (index < 0 || index >= pages.getChildCount()) return;
    if (index != pages.getDisplayedChild())
      pages.slide(index, Integer.compare(index, pages.getDisplayedChild()));
    for (int i = 0; i < tabs.getChildCount(); i++) {
      TextView tab = (TextView) tabs.getChildAt(i);
      tab.setSelected(i == index);
      tab.setTypeface(i == index ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      tab.setTextColor(i == index ? GREEN : MUTED);
      bg(tab, i == index ? PALE : Color.TRANSPARENT, 16);
    }
  }

  LinearLayout card(LinearLayout list) {
    LinearLayout card = box(list, false);
    bg(card, WHITE, 16);
    pad(card, 14, 12);
    gap(list, 10);
    return card;
  }

  static final int BODY = 0xff343935;

  void checklist(LinearLayout list, List<String[]> items) {
    String group = null;
    LinearLayout block = null;
    for (String[] item : items) {
      if (!item[0].equals(group)) {
        group = item[0];
        block = card(list);
        if (!group.isEmpty()) label(block, group, 19, GREEN);
      }
      LinearLayout row = box(block, true);
      row.setMinimumHeight(dp(48));
      CheckBox check = new CheckBox(this);
      check.setText(item[1]);
      check.setTextSize(17);
      check.setTextColor(BODY);
      check.setButtonTintList(android.content.res.ColorStateList.valueOf(GREEN));
      row.addView(check);
      grow(check);
      TextView amount = label(row, item[2], 16, ORANGE);
      amount.setMaxWidth(getResources().getDisplayMetrics().widthPixels / 3);
      row.setOnClickListener(v -> check.toggle());
      check.setOnCheckedChangeListener((v, done) -> {
        check.setPaintFlags(done ? check.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
            : check.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        row.setAlpha(done ? .55f : 1f);
      });
    }
  }

  void instructions(LinearLayout list, List<String[]> steps) {
    int i = 1;
    for (String[] step : steps) {
      LinearLayout row = box(card(list), true);
      row.setGravity(Gravity.TOP);
      TextView number = label(row, String.valueOf(i++), 16, WHITE);
      number.setGravity(Gravity.CENTER);
      number.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
      bg(number, GREEN, 15);
      row.addView(new Space(this), dp(12), 1);
      LinearLayout col = box(row, false);
      grow(col);
      if (!TextUtils.isEmpty(step[0])) {
        label(col, "", 19, GREEN).setText(highlight(step[0]));
        gap(col, 4);
      }
      if (!step[1].isEmpty()) prose(col, compact(step[1]));
    }
  }

  String compact(String text) {
    return text.trim().replaceAll("(?:\\r?\\n[ \\t　]*)+", "\n");
  }

  static final Pattern HIGHLIGHT = Pattern.compile(
      "中小火|中大火|[大中小微文旺猛]火|关火|适量|少许|"
          + "[0-9一二三四五六七八九十两半]+(?:[.～~至/-]\\d+)?[ \\t]*"
          + "(?:分钟|小时|秒钟?|分|毫升|千克|克|斤|[大小汤茶]?勺|碗|杯|个|片|瓣|根|滴|度|℃|ml|kg|g)",
      Pattern.CASE_INSENSITIVE);

  SpannableString highlight(String text) {
    SpannableString styled = new SpannableString(text);
    Matcher m = HIGHLIGHT.matcher(text);
    while (m.find())
      styled.setSpan(new ForegroundColorSpan(ORANGE), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return styled;
  }

  void prose(LinearLayout p, String text) {
    TextView body = label(p, "", 17, BODY);
    body.setTextIsSelectable(true);
    body.setText(highlight(text));
    body.setLineSpacing(dp(5), 1);
  }

  void view(Recipe r, int i, Runnable exit) {
    page = box(null, false);
    show(page, exit);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    LinearLayout header = box(page, true);
    pad(header, 10, 6);
    action(header, "‹ 返回", false, exit);
    label(header, "   " + (i + 1) + " / " + r.images.size() + "   屏幕常亮", 17, INK);
    LinearLayout controls = box(page, false);
    pad(controls, 10, 4);
    pair(
        controls,
        i == 0 ? "返回菜谱" : "上一张",
        () -> {
          if (i == 0) exit.run();
          else view(r, i - 1, exit);
        },
        i + 1 == r.images.size() ? "完成" : "下一张",
        () -> {
          if (i + 1 == r.images.size()) exit.run();
          else view(r, i + 1, exit);
        });
    Bitmap b = r.bitmap(i, 3200);
    if (b == null) {
      say("无法读取这张图片");
      return;
    }
    ZoomImage image = new ZoomImage(b,
        i > 0 ? () -> view(r, i - 1, exit) : null,
        i + 1 < r.images.size() ? () -> view(r, i + 1, exit) : null);
    page.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
    String swipeHint = r.images.size() > 1 ? "原图左右滑动切换，" : "";
    TextView hint = label(page, swipeHint + "双指缩放或移动，放大后可单指拖动，双击放大或还原", 13, MUTED);
    hint.setGravity(Gravity.CENTER);
    pad(hint, 4, 6);
  }

  class ZoomImage extends ImageView {
    final Matrix matrix = new Matrix();
    final GestureDetector taps;
    float fit, zoom = 1, offsetX, offsetY;
    float lastX, lastY, lastSpan;

    final Runnable previous, next;
    float downX, downY;
    boolean canSwipe;

    ZoomImage(Bitmap bitmap, Runnable previous, Runnable next) {
      super(Main.this);
      this.previous = previous;
      this.next = next;
      setScaleType(ScaleType.MATRIX);
      setImageBitmap(bitmap);
      taps = new GestureDetector(Main.this, new GestureDetector.SimpleOnGestureListener() {
        @Override public boolean onDown(MotionEvent e) { return true; }

        @Override public boolean onDoubleTap(MotionEvent e) {
          canSwipe = false;
          transform(zoom > 1 ? 1 : 2, e.getX(), e.getY(), e.getX(), e.getY());
          return true;
        }
      });
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
      super.onSizeChanged(w, h, oldW, oldH);
      fit = Math.min((float) w / getDrawable().getIntrinsicWidth(),
          (float) h / getDrawable().getIntrinsicHeight());
      transform(1, 0, 0, 0, 0);
    }

    float limit(float offset, float size, int viewport) {
      float space = viewport - size;
      return space >= 0 ? space / 2 : Math.max(space, Math.min(0, offset));
    }

    void transform(float target, float fromX, float fromY, float toX, float toY) {
      target = Math.max(1, Math.min(8, target));
      float ratio = target / zoom;
      zoom = target;
      float scale = fit * zoom;
      // 把上一帧指心下的图像点映射到新指心，等距移动时仍然平移。
      offsetX = limit(toX + (offsetX - fromX) * ratio,
          getDrawable().getIntrinsicWidth() * scale, getWidth());
      offsetY = limit(toY + (offsetY - fromY) * ratio,
          getDrawable().getIntrinsicHeight() * scale, getHeight());
      matrix.setScale(scale, scale);
      matrix.postTranslate(offsetX, offsetY);
      setImageMatrix(matrix);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
      int action = e.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN) {
        canSwipe = zoom == 1;
        downX = e.getX();
        downY = e.getY();
      } else if (e.getPointerCount() > 1) {
        canSwipe = false;
      }
      taps.onTouchEvent(e);
      if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
        lastSpan = 0;
        if (action == MotionEvent.ACTION_UP && canSwipe && zoom == 1) {
          float dx = e.getX() - downX, dy = e.getY() - downY;
          Runnable turn = dx < 0 ? next : previous;
          if (turn != null && Math.abs(dx) >= dp(48) && Math.abs(dx) > 1.5f * Math.abs(dy))
            turn.run();
        }
        canSwipe = false;
        return true;
      }
      // 增减触点只更新基准，抬起的手指仍在事件中，需要跳过。
      int skip = action == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1;
      int count = e.getPointerCount() - (skip >= 0 ? 1 : 0);
      if (count > 2) return true;
      int first = skip == 0 ? 1 : 0;
      float x = e.getX(first), y = e.getY(first), span = 0;
      if (count == 2) {
        int second = skip == 0 || skip == 1 ? 2 : 1;
        float dx = e.getX(second) - x, dy = e.getY(second) - y;
        x += dx / 2;
        y += dy / 2;
        span = (float) Math.hypot(dx, dy);
      }
      if (action == MotionEvent.ACTION_MOVE) {
        float target = lastSpan > 0 ? zoom * span / lastSpan : zoom;
        transform(target, lastX, lastY, x, y);
      }
      lastX = x;
      lastY = y;
      lastSpan = span;
      return true;
    }
  }

  void editor(Recipe r) {
    editor(r, "");
  }

  void editor(Recipe r, String summary) {
    draft = r;
    imageHistory.clear();
    Runnable quit =
        () ->
            new AlertDialog.Builder(this)
                .setMessage("放弃本次编辑？")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton(
                    "放弃",
                    (d, w) -> {
                      draft = null;
                      imageHistory.clear();
                      if (videoPreview == r) {
                        videoPreview = null;
                        r.clean(true);
                        home();
                        return;
                      }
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
    LinearLayout layout = box(null, false);
    LinearLayout head = box(layout, true);
    pad(head, 12, 6);
    action(head, "取消", false, quit);
    grow(label(head, "  编辑菜谱", 19, INK));
    ScrollView scroll = new ScrollView(this);
    layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    page = box(null, false);
    scroll.addView(page);
    pad(page, 17, 8);
    page.setFocusableInTouchMode(true);
    show(layout, quit);
    page.requestFocus();
    if (!summary.isEmpty()) {
      label(page, summary, 15, ORANGE);
      gap(page, 12);
    }
    label(page, "菜名", 15, GREEN);
    String initialName = r.name();
    name = input(page, "菜名或合集标题", initialName, false);
    if (!r.url.isEmpty() && !r.title.isEmpty()) label(page, "原题：" + r.title, 14, MUTED);
    label(page, "类型（合集内的菜按各自做法自动分类）", 15, GREEN);
    typeBar(page, "自动", r.category.isEmpty() ? "自动" : r.category,
        type -> r.category = type.equals("自动") ? "" : type);
    label(page, "自定义标签", 15, GREEN);
    tag = input(page, "例如：海鲜、快手菜", r.tag, false);
    label(page, "正文", 15, GREEN);
    body = input(page, "食材、做法或原文", r.text, true);
    body.setMaxLines(6);
    body.setVerticalScrollBarEnabled(true);
    body.setOnTouchListener((v, event) -> {
      if (event.getActionMasked() == MotionEvent.ACTION_DOWN
          && (v.canScrollVertically(-1) || v.canScrollVertically(1)))
        v.getParent().requestDisallowInterceptTouchEvent(true);
      return false;
    });
    if (!r.url.isEmpty()) {
      label(page, "已保留来源链接", 14, MUTED);
      gap(page, 8);
    }
    pics = box(page, false);
    pictureBar = box(layout, true);
    pad(pictureBar, 12, 6);
    action(head, "保存", true, () -> {
      if (!selectedImages.isEmpty()) {
        say("请先移除选中图片或取消勾选");
        return;
      }
      String t = name.getText().toString().trim();
      if (t.isEmpty()) {
        name.requestFocus();
        name.setError("请填写菜名");
        scroll.smoothScrollTo(0, 0);
        return;
      }
      if (r.url.isEmpty()) r.title = t;
      else if (!t.equals(initialName)) r.alias = t;
      r.text = body.getText().toString();
      r.tag = tag.getText().toString();
      try {
        r.save();
      } catch (Exception e) {
        say("保存失败，请检查存储空间后重试");
        return;
      }
      videoPreview = null;
      draft = null;
      imageHistory.clear();
      detail(r);
    });
    refresh();
  }

  void pictureActions() {
    pictureBar.removeAllViews();
    if (!selectedImages.isEmpty()) {
      pair(pictureBar, "取消勾选", this::refresh, "移除 " + selectedImages.size() + " 张", () -> {
        imageHistory.push(new ArrayList<>(draft.images));
        draft.images.removeAll(selectedImages);
        refresh();
      });
      return;
    }
    grow(action(pictureBar, "配图 · " + draft.images.size(), false, () -> {
      page.requestFocus();
      ((ScrollView) page.getParent()).smoothScrollTo(0, pics.getTop());
    }));
    if (!imageHistory.isEmpty()) {
      pictureBar.addView(new Space(this), dp(6), 1);
      grow(action(pictureBar, "撤销上步", false, () -> {
        draft.images = imageHistory.pop();
        refresh();
      }));
    }
    pictureBar.addView(new Space(this), dp(6), 1);
    grow(action(pictureBar, "添加图片", true, this::pick));
  }

  void refresh() {
    selectedImages.clear();
    pictureActions();
    pics.removeAllViews();
    Recipe r = draft;
    if (r.images.isEmpty()) {
      label(pics, "暂无配图，可直接保存或添加图片。", 15, MUTED);
      return;
    }
    label(pics, "首张为封面 · 点图勾选，移除后保存生效", 14, MUTED);
    for (int i = 0; i < r.images.size(); i++) {
      int n = i;
      String file = r.images.get(i);
      gap(pics, 9);
      LinearLayout row = box(pics, true);
      pad(row, 6, 6);
      bg(row, WHITE, 14);
      thumb(row, r, i);
      CheckBox check = new CheckBox(this);
      check.setText(i == 0 ? "封面" : String.valueOf(i + 1));
      check.setTextColor(INK);
      row.addView(check);
      grow(check);
      row.setOnClickListener(v -> check.toggle());
      check.setOnCheckedChangeListener((v, checked) -> {
        if (checked) selectedImages.add(file);
        else selectedImages.remove(file);
        bg(row, checked ? PALE : WHITE, 14);
        pictureActions();
      });
      action(row, "排序 / 裁图", false, () -> options(r, n));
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
              ArrayList<String> before = new ArrayList<>(r.images);
              String file = r.images.remove(n);
              if (which != 4)
                r.images.add(
                    which == 0
                        ? 0
                        : which == 1 ? Math.max(0, n - 1) : Math.min(n + 1, r.images.size()),
                    file);
              if (!before.equals(r.images)) imageHistory.push(before);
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
                ArrayList<String> before = new ArrayList<>(r.images);
                r.crop(n, b, b.getHeight() * bar.getProgress() / 100, COL[k], ROW[k]);
                imageHistory.push(before);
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
                if (r.images.size() > start) imageHistory.push(new ArrayList<>(r.images.subList(0, start)));
                refresh();
                if (r.images.size() - start != uris.size()) say("部分图片不可用或超过 12 MB");
              });
        });
  }

  // ===== 今日选菜与买菜清单：仅存 SharedPreferences，按自然日保存 =====
  private static final String PREF_BUY = "today_shopping";
  final java.util.LinkedHashSet<String> picked = new java.util.LinkedHashSet<>();
  final java.util.LinkedHashSet<String> checkedItems = new java.util.LinkedHashSet<>();

  private android.content.SharedPreferences buyPrefs() {
    return getSharedPreferences(PREF_BUY, MODE_PRIVATE);
  }

  private String todayKey() {
    return new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
  }

  private void loadPlan() {
    android.content.SharedPreferences sp = buyPrefs();
    picked.clear();
    checkedItems.clear();
    if (!todayKey().equals(sp.getString("date", ""))) {
      sp.edit().remove("manual").apply();
      savePlan();
      return;
    }
    String saved = sp.getString("keys", "");
    if (!saved.isEmpty()) for (String k : saved.split("\\n")) if (!k.isEmpty()) picked.add(k);
    String done = sp.getString("checked", "");
    if (!done.isEmpty()) for (String k : done.split("\\n")) if (!k.isEmpty()) checkedItems.add(k);
  }

  private void savePlan() {
    StringBuilder k = new StringBuilder(), c = new StringBuilder();
    for (String s : picked) { if (k.length() > 0) k.append('\n'); k.append(s); }
    for (String s : checkedItems) { if (c.length() > 0) c.append('\n'); c.append(s); }
    buyPrefs().edit().putString("date", todayKey()).putString("keys", k.toString())
        .putString("checked", c.toString()).apply();
  }

  private java.util.LinkedHashMap<String, String[]> choices() {
    java.util.LinkedHashMap<String, String[]> map = new java.util.LinkedHashMap<>();
    for (Recipe r : book) {
      String display = r.name();
      List<String[]> ds = Import.dishes(r.title, r.text);
      if (!ds.isEmpty()) {
        // 旧版所有子菜覆盖同一个 #1，已保存的 #1 实际选的是最后一道。
        for (int i = 0; i < ds.size(); i++) {
          String[] d = ds.get(i);
          int key = i == ds.size() - 1 ? 1 : i + 2;
          map.put(r.dir.getName() + "#" + key, new String[] {display + " · " + d[0], d[1], r.dir.getName(),
              d[0], String.valueOf(dishImage(r, ds.size(), i + 1))});
        }
        // 合集整体也提供快捷选择，方便整篇都要买时勾选。
        map.put(r.dir.getName() + "#all", new String[] {display + "（整篇合集）", r.text, r.dir.getName()});
      } else {
        map.put(r.dir.getName(), new String[] {display, r.text, r.dir.getName()});
      }
    }
    return map;
  }

  private Map<String, Recipe> recipesById() {
    Map<String, Recipe> recipes = new HashMap<>();
    for (Recipe r : book) recipes.put(r.dir.getName(), r);
    return recipes;
  }

  private void navigate(int tab) {
    if (tab == 0) { home(); return; }
    loadPlan();
    if (tab == 1) today(this::home);
    else if (tab == 2) shoppingPage();
    else startCooking(choices());
  }

  void planDay() {
    navigate(1);
  }

  private void emptyDay() {
    gap(page, 30);
    page.addView(drawing(1, GREEN), -1, dp(64));
    TextView tip = label(page, "今天还没选菜", 19, INK);
    tip.setGravity(Gravity.CENTER);
    gap(page, 18);
    action(page, "去选菜", true, this::home);
  }

  private void today(Runnable prev) {
    LinearLayout head = kitchen(1, "今日菜单", prev);
    if (picked.isEmpty()) { emptyDay(); return; }
    action(head, "清空", false, () -> new AlertDialog.Builder(this)
        .setTitle("清空今天的选择？").setMessage("将移除今日菜单里的全部菜品，菜谱会保留。")
        .setNegativeButton("取消", null).setPositiveButton("清空", (dialog, which) -> {
          picked.clear();
          savePlan();
          today(prev);
        }).show());
    Map<String, String[]> all = choices();
    Map<String, Recipe> recipes = recipesById();
    label(page, "已选 " + picked.size() + " 道", 15, MUTED);
    gap(page, 10);
    for (String key : picked) {
      String[] item = all.get(key);
      if (item == null) continue;
      Recipe r = recipes.get(item[2]);
      boolean child = item.length > 3;
      String title = child ? item[3] : item[0];
      int image = child ? Integer.parseInt(item[4]) : 0;
      LinearLayout row = box(page, true);
      bg(row, WHITE, 18);
      pad(row, 10, 10);
      cover(row, r, image, false);
      LinearLayout info = box(row, false);
      grow(info);
      pad(info, 10, 0);
      label(info, title, 17, INK).setTypeface(Typeface.DEFAULT_BOLD);
      gap(info, 4);
      label(info, child ? Import.type(title, item[1]) : key.endsWith("#all") ? "合集" : r.type(title), 13, MUTED);
      TextView remove = label(row, "移除", 14, MUTED);
      pad(remove, 8, 12);
      remove.setOnClickListener(v -> {
        picked.remove(key);
        savePlan();
        today(prev);
      });
      label(row, "›", 23, GREEN);
      row.setOnClickListener(v -> detail(r, title, item[1], child ? Collections.emptyList()
          : Import.dishes(r.title, r.text), image, () -> today(prev), true, ""));
      gap(page, 10);
    }
    action(page, "＋  继续选菜", false, this::home);
    gap(page, 18);
    pair(page, "买菜清单", () -> navigate(2), "做菜顺序", () -> navigate(3));
  }

  private void startCooking(Map<String, String[]> all) {
    if (picked.isEmpty()) {
      kitchen(3, "做菜顺序", this::planDay);
      emptyDay();
      return;
    }
    List<List<Step>> dishes = new ArrayList<>();
    Map<String, Recipe> recipes = recipesById();
    List<String> names = new ArrayList<>();
    List<Recipe> sources = new ArrayList<>();
    List<Integer> images = new ArrayList<>();
    // 按菜谱顺序只走一次子菜，整篇与单选命中同一行时只排一次。
    for (Map.Entry<String, String[]> e : all.entrySet()) {
      String[] item = e.getValue();
      if (e.getKey().equals(item[2] + "#all")) continue;
      if (!picked.contains(e.getKey()) && !picked.contains(item[2] + "#all")) continue;
      Recipe recipe = recipes.get(item[2]);
      boolean child = item.length > 3;
      String dish = child ? item[3] : item[0];
      // 子菜不能回退到整篇图片文字，否则可能把相邻菜的步骤拼进来。
      String photos = child ? "" : recipe.photoText();
      List<String[]> parts = child ? Collections.emptyList() : CookPlan.collection(dish, item[1]);
      if (parts.isEmpty() && !photos.isEmpty()) parts = CookPlan.collection(dish, photos);
      if (parts.isEmpty()) {
        names.add(dish);
        sources.add(recipe);
        int image = child ? Integer.parseInt(item[4]) : 0;
        images.add(recipe.images.isEmpty() ? -1 : image);
        dishes.add(new ArrayList<>(CookPlan.parse(dish, item[1], photos)));
      } else {
        for (int i = 0; i < parts.size(); i++) {
          String[] part = parts.get(i);
          names.add(part[0]);
          sources.add(recipe);
          images.add(recipe.images.isEmpty() ? -1 : dishImage(recipe, parts.size(), i + 1));
          dishes.add(new ArrayList<>(CookPlan.parse(part[0], part[1])));
        }
      }
    }
    org.json.JSONArray signature = new org.json.JSONArray(new TreeSet<>(picked));
    for (int i = 0; i < dishes.size(); i++) {
      signature.put(sources.get(i).dir.getName()).put(names.get(i)).put(dishes.get(i).size());
      for (Step step : dishes.get(i))
        signature.put(step.text).put(step.seconds).put(stepKind(step)).put(step.estimated);
    }
    String planKey = todayKey() + ":" + UUID.nameUUIDFromBytes(
        signature.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    new CookAssistant(this, dishes, names, sources, images, planKey).show();
  }

  private static final String[] STEP_KINDS = {"动手", "汤锅动手", "汤锅慢炖", "离锅等待"};

  private int stepKind(Step step) {
    if (step.waitOnly) return step.soupPot ? 2 : 3;
    return step.soupPot ? 1 : 0;
  }

  void editStep(List<Step> dish, String name, int index, Step old, Runnable redraw) {
    ScrollView scroll = new ScrollView(this);
    LinearLayout form = box(null, false);
    scroll.addView(form);
    pad(form, 20, 10);
    EditText text = input(form, "填写具体做法", old == null ? "" : old.text, true);
    label(form, "时长", 15, GREEN);
    LinearLayout time = box(form, true);
    EditText minutes = input(time, "0", old == null ? "" : String.valueOf(old.seconds / 60), false);
    grow(minutes);
    minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
    pad(label(time, "分", 15, GREEN), 6, 0);
    EditText seconds = input(time, "0", old == null ? "" : String.valueOf(old.seconds % 60), false);
    grow(seconds);
    seconds.setInputType(InputType.TYPE_CLASS_NUMBER);
    pad(label(time, "秒", 15, GREEN), 6, 0);
    gap(form, 10);
    label(form, "步骤类型", 15, GREEN);
    RadioGroup kinds = new RadioGroup(this);
    form.addView(kinds);
    for (String kind : STEP_KINDS) {
      RadioButton option = new RadioButton(this);
      option.setId(View.generateViewId());
      option.setText(kind);
      kinds.addView(option);
    }
    kinds.check(kinds.getChildAt(old == null ? 0 : stepKind(old)).getId());
    CheckBox before = new CheckBox(this);
    if (old == null && !dish.isEmpty()) {
      before.setText("插到第 " + (index + 1) + " 步之前（默认之后）");
      form.addView(before);
    }
    AlertDialog.Builder builder = new AlertDialog.Builder(this)
        .setTitle((old == null ? "添加步骤 · " : "修改步骤 · ") + name)
        .setView(scroll).setNegativeButton("取消", null).setPositiveButton("保存并重排", null);
    if (old != null) builder.setNeutralButton("删除步骤", (d, which) -> {
      dish.remove(index);
      redraw.run();
    });
    AlertDialog dialog = builder.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String content = text.getText().toString().trim();
      if (content.isEmpty()) { text.setError("请填写做法"); return; }
      int min, sec;
      try {
        min = minutes.length() == 0 ? 0 : Integer.parseInt(minutes.getText().toString());
        sec = seconds.length() == 0 ? 0 : Integer.parseInt(seconds.getText().toString());
      } catch (NumberFormatException ex) { minutes.setError("请输入有效时长"); return; }
      if (sec < 0 || sec > 59) { seconds.setError("请输入 0 至 59 秒"); return; }
      if (min < 0 || min > 10080 || (min == 0 && sec == 0) || (min == 10080 && sec > 0)) {
        minutes.setError("时长应为 1 秒至 7 天"); return;
      }
      int duration = min * 60 + sec;
      boolean estimated = old != null && old.estimated && duration == old.seconds;
      int kind = kinds.indexOfChild(kinds.findViewById(kinds.getCheckedRadioButtonId()));
      Step step = new Step(name, content, (duration + 59) / 60, kind >= 2, estimated);
      step.seconds = duration;
      step.soupPot = kind == 1 || kind == 2;
      if (old == null) dish.add(dish.isEmpty() || before.isChecked() ? index : index + 1, step);
      else dish.set(index, step);
      dialog.dismiss();
      redraw.run();
    });
  }

  private List<String> planTexts(java.util.LinkedHashMap<String, String[]> all) {
    List<String> texts = new ArrayList<>();
    for (String k : picked) if (all.containsKey(k)) texts.add(all.get(k)[1]);
    return texts;
  }

  private static final String[] GROUPS = {"肉蛋", "蔬菜", "水产", "调味", "其他"};

  private int group(String food) {
    if (food.matches(".*(酱|醋|油$|盐|糖|味精|鸡精|料酒|生抽|老抽|胡椒|花椒|八角|桂皮|香叶|淀粉|辣椒粉|孜然|调料).*")) return 3;
    if (food.matches(".*(鱼|虾|蟹|贝|蛤|蚝|鲍|海参|海带|紫菜|鱿|章鱼|海蜇|海鲜).*")) return 2;
    if (food.matches(".*(菜|瓜|茄|椒|萝卜|土豆|番薯|红薯|豆角|豌豆|毛豆|芹|笋|菇|菌|木耳|葱|姜|蒜|藕|山药|玉米|西红柿|芋|豆芽|西兰花|香椿|秋葵|茭白).*")) return 1;
    if (food.matches(".*(肉|鸡|鸭|鹅|牛(?!奶)|羊|猪|蛋(?!白粉)|排骨|里脊|五花|腊肠|火腿|培根|香肠|肥肠|大骨).*")) return 0;
    return 4;
  }

  private String itemKey(String[] item) {
    return "i:" + item[0] + "=" + item[1];
  }

  private void grocery(LinearLayout list, String[] item, boolean done, Runnable redraw) {
    LinearLayout row = box(list, true);
    grow(row);
    row.setMinimumHeight(dp(58));
    bg(row, WHITE, 14);
    pad(row, 9, 7);
    TextView mark = label(row, done ? "✓" : "", 14, WHITE);
    mark.setGravity(Gravity.CENTER);
    GradientDrawable circle = new GradientDrawable();
    circle.setShape(GradientDrawable.OVAL);
    circle.setColor(done ? GREEN : WHITE);
    circle.setStroke(dp(1), done ? GREEN : 0xff95ac97);
    mark.setBackground(circle);
    mark.setLayoutParams(new LinearLayout.LayoutParams(dp(21), dp(21)));
    row.addView(new Space(this), dp(8), 1);
    LinearLayout detail = box(row, false);
    grow(detail);
    TextView name = label(detail, item[0], 16, done ? MUTED : INK);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    if (done) name.setPaintFlags(name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
    if (!item[1].isEmpty()) label(detail, item[1], 14, done ? MUTED : GREEN);
    row.setOnClickListener(v -> {
      if (done) checkedItems.remove(itemKey(item)); else checkedItems.add(itemKey(item));
      savePlan();
      redraw.run();
    });
  }

  void shoppingPage() {
    LinearLayout head = kitchen(2, "买菜清单", this::planDay);
    if (picked.isEmpty()) { emptyDay(); return; }
    final java.util.LinkedHashMap<String, String[]> all = choices();
    final List<String[]> items = new ArrayList<>(Shopping.build(planTexts(all)));
    List<String> unknown = new ArrayList<>();
    for (String k : picked) {
      if (!all.containsKey(k)) continue;
      List<String[]> single = Shopping.build(Collections.singletonList(all.get(k)[1]));
      if (single.isEmpty()) unknown.add(all.get(k)[0]);
    }
    LinearLayout top = (LinearLayout) head.getParent();
    LinearLayout summary = box(top, false);
    LinearLayout status = box(summary, true);
    TextView count = label(status, "", 16, INK);
    grow(count);
    TextView menu = label(status, "查看今日菜单  ›", 14, GREEN);
    pad(menu, 2, 10);
    menu.setOnClickListener(v -> today(this::shoppingPage));
    FrameLayout track = new FrameLayout(this);
    bg(track, PALE, 6);
    summary.addView(track, -1, dp(4));
    View fill = new View(this);
    bg(fill, GREEN, 6);
    track.addView(fill, -1, -1);
    HorizontalScrollView filters = new HorizontalScrollView(this);
    filters.setHorizontalScrollBarEnabled(false);
    pad(filters, 0, 6);
    page.addView(filters, -1, -2);
    LinearLayout tabs = box(null, true);
    filters.addView(tabs);
    ScrollView scroll = new ScrollView(this);
    page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout body = box(null, false);
    scroll.addView(body);
    LinearLayout listBox = box(body, false);
    final Runnable[] redraw = new Runnable[1];
    int[] selected = {0};
    int doneTab = GROUPS.length + 1;
    for (int i = 0; i <= doneTab; i++) {
      int index = i;
      TextView tab = action(tabs, "", false, () -> {
        selected[0] = index;
        redraw[0].run();
        scroll.scrollTo(0, 0);
      });
      tab.setMinHeight(dp(40));
      pad(tab, 10, 5);
      ((LinearLayout.LayoutParams) tab.getLayoutParams()).rightMargin = dp(6);
    }
    boolean[] narrow = {getResources().getConfiguration().screenWidthDp < 320};
    // 横屏或键盘压缩高度时优先留出输入行和可滚动区域。
    page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
      int height = b - t;
      boolean wide = r - l >= dp(540);
      if (wide != (top.getOrientation() == LinearLayout.HORIZONTAL)) {
        top.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (wide) grow(head);
        else head.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        summary.setLayoutParams(new LinearLayout.LayoutParams(wide ? dp(250) : -1, -2));
        pad(summary, wide ? 8 : 0, 0);
      }
      top.setVisibility(height < dp(195) ? View.GONE : View.VISIBLE);
      summary.setVisibility(!wide && height < dp(265) ? View.GONE : View.VISIBLE);
      filters.setVisibility(height < dp(155) ? View.GONE : View.VISIBLE);
      if (narrow[0] != (r - l < dp(320))) {
        narrow[0] = r - l < dp(320);
        redraw[0].run();
      }
    });
    redraw[0] = () -> {
      listBox.removeAllViews();
      List<String[]> bought = new ArrayList<>();
      List<List<String[]>> groups = new ArrayList<>();
      for (String title : GROUPS) groups.add(new ArrayList<>());
      for (String[] item : items) {
        if (checkedItems.contains(itemKey(item))) bought.add(item);
        else groups.get(group(item[0])).add(item);
      }
      count.setText("已买 " + bought.size() + "/" + items.size());
      fill.setPivotX(0);
      fill.setScaleX(items.isEmpty() ? 0 : (float) bought.size() / items.size());
      List<String[]> remaining = new ArrayList<>();
      for (List<String[]> group : groups) remaining.addAll(group);
      groups.add(0, remaining);
      groups.add(bought);
      for (int i = 0; i <= doneTab; i++) {
        TextView tab = (TextView) tabs.getChildAt(i);
        String title = i == 0 ? "全部未买" : i == doneTab ? "已买" : GROUPS[i - 1];
        tab.setText(title + " " + groups.get(i).size());
        boolean on = selected[0] == i;
        tab.setSelected(on);
        tab.setTextColor(on ? WHITE : GREEN);
        bg(tab, on ? GREEN : PALE, 16);
      }
      boolean done = selected[0] == doneTab;
      List<String[]> visible = groups.get(selected[0]);
      if (visible.isEmpty()) {
        String tip = items.isEmpty() ? "暂未从文字中识别出食材，可在下方手动添加。"
            : done ? "还没有已买食材。" : remaining.isEmpty() ? "全部买齐了，可在「已买」中查看或撤销。"
            : "该分类暂无未买食材。";
        pad(label(listBox, tip, 15, MUTED), 4, 12);
      }
      for (int i = 0; i < visible.size();) {
        LinearLayout row = box(listBox, true);
        grocery(row, visible.get(i++), done, redraw[0]);
        if (!narrow[0]) {
          row.addView(new Space(this), dp(8), 1);
          if (i < visible.size()) grocery(row, visible.get(i++), done, redraw[0]);
          else row.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
        }
        gap(listBox, 7);
      }
    };

    LinearLayout manualRow = box(page, true);
    pad(manualRow, 0, 5);
    EditText addIn = new EditText(this);
    addIn.setSingleLine();
    addIn.setHint("补充食材，如 葱花1把");
    addIn.setTextSize(15);
    bg(addIn, WHITE, 12);
    pad(addIn, 12, 10);
    manualRow.addView(addIn, new LinearLayout.LayoutParams(0, -2, 1));
    manualRow.addView(new Space(this), dp(8), 1);
    action(manualRow, "添加", true, () -> {
      String value = addIn.getText().toString().trim();
      if (value.isEmpty()) { say("请输入要买的食材"); return; }
      String name = value, amount = "";
      Matcher m = Pattern.compile("^(.+?)\\s*([0-9半一二三四五六七八九十]+.*|适量|少许)$").matcher(value);
      if (m.matches()) { name = m.group(1).trim(); amount = m.group(2).trim(); }
      items.add(new String[] {name, amount});
      addIn.setText("");
      redraw[0].run();
      // 手动项也写入持久化，下次打开保留。
      android.content.SharedPreferences sp = buyPrefs();
      String oldManual = todayKey().equals(sp.getString("date", "")) ? sp.getString("manual", "") : "";
      sp.edit().putString("date", todayKey()).putString("manual", oldManual + (oldManual.isEmpty() ? "" : "\n") + name + "=" + amount).apply();
    });
    String savedManual = todayKey().equals(buyPrefs().getString("date", "")) ? buyPrefs().getString("manual", "") : "";
    if (!savedManual.isEmpty()) {
      for (String mLine : savedManual.split("\n")) {
        String[] parts = mLine.split("=", 2);
        if (parts.length == 2) items.add(new String[] {parts[0], parts[1]});
      }
    }
    redraw[0].run();

    if (!unknown.isEmpty()) {
      LinearLayout warn = card(body);
      label(warn, "以下菜谱未识别出食材，请核对图片或手动补充：", 14, ORANGE);
      for (String name : unknown) label(warn, "· " + name, 14, MUTED);
    }
    action(head, "复制未买", false, () -> {
      StringBuilder sb = new StringBuilder("今日买菜清单\n");
      int n = 0;
      for (String[] it : items) {
        if (checkedItems.contains(itemKey(it))) continue;
        sb.append("□ ").append(it[0]).append(it[1].isEmpty() ? "" : "  ").append(it[1]).append('\n');
        n++;
      }
      if (n == 0) { say(items.isEmpty() ? "暂无食材可复制" : "没有未买的清单项"); return; }
      if (!unknown.isEmpty()) {
        sb.append("\n注：以下菜谱需另核对图片食材：");
        for (String name : unknown) sb.append("\n- ").append(name);
      }
      android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
      cm.setPrimaryClip(android.content.ClipData.newPlainText("买菜清单", sb.toString()));
      say("已复制 " + n + " 项未买食材，可直接发到微信");
    });
  }
}
