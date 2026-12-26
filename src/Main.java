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
  String query = "", homeType = "全部";
  boolean favorites, busy;
  Recipe draft;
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
    gap(p, 10);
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

  void typeBar(LinearLayout parent, String first, String selected, java.util.function.Consumer<String> change) {
    HorizontalScrollView scroll = new HorizontalScrollView(this);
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
          v.setTextColor(on ? WHITE : GREEN);
          bg(v, on ? GREEN : PALE, 15);
        }
        change.accept(type);
      });
      button.setSelected(active);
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
    screen(null);
    LinearLayout head = box(page, true);
    grow(label(head, "家常菜谱", 30, INK));
    action(head, "＋  导入", true, this::addPage);
    label(page, "我的厨房   /   " + book.size() + " 篇", 14, MUTED);
    gap(page, 12);
    action(page, "🛒  今天吃什么 · 买菜清单与做菜顺序", false, this::planDay);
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
    gap(page, 10);
    LinearLayout results = box(null, false);
    typeBar(page, "全部", homeType, type -> {
      homeType = type;
      showList(results);
    });
    page.addView(results, -1, -2);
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
          || (!titleHit && !r.text.toLowerCase(Locale.ROOT).contains(q)))) continue;
      LinearLayout row = box(p, true);
      bg(row, WHITE, 18);
      pad(row, 10, 10);
      if (!r.images.isEmpty()) thumb(row, r, 0);
      LinearLayout col = box(row, false);
      grow(col);
      pad(col, 10, 5);
      TextView t = label(col, (r.star ? "★ " : "") + display, 19, INK);
      t.setMaxLines(2);
      t.setEllipsize(TextUtils.TruncateAt.END);
      gap(col, 5);
      String sub = ds.isEmpty() ? r.images.size() + " 张图片" : "合集 · " + ds.size() + " 道";
      sub += "  /  " + (all ? TextUtils.join("、", types) : homeType);
      if (!r.tag.isEmpty() && !types.contains(r.tag)) sub += "  " + r.tag;
      label(col, sub, 13, MUTED);
      if (!hits.isEmpty()) label(col, TextUtils.join("、", hits), 14, GREEN);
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
      if (!book.isEmpty()) action(p, "清除筛选", false, () -> {
        query = "";
        favorites = false;
        homeType = "全部";
        home();
      });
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
    detail(r, r.name(), r.text, Import.dishes(r.title, r.text), 0, this::home, false);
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

  void detail(Recipe r, String title, String text, List<String[]> dishes, int firstImage, Runnable prev, boolean readOnly) {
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
    if (!r.tag.trim().isEmpty()) {
      TextView tag = label(content, r.tag, 14, MUTED);
      tag.setSingleLine();
      tag.setEllipsize(TextUtils.TruncateAt.END);
      gap(content, 6);
    }
    boolean photos = !r.images.isEmpty();
    String raw = compact(text);
    int[] index = {firstImage};
    Runnable open = () -> view(r, index[0], restore);
    if (photos) gallery(content, r, index, open, raw.isEmpty());
    LinearLayout tabs = box(content, true);
    Swipe pages = new Swipe();
    int cookingPage = 0;
    if (!raw.isEmpty()) {
      content.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
      if (!dishes.isEmpty()) {
        LinearLayout list = section(tabs, pages, "合集目录 · " + dishes.size() + " 道");
        int n = 1;
        for (String[] dish : dishes) {
          boolean hit = !query.trim().isEmpty() && dish[0].contains(query.trim());
          int image = dishImage(r, dishes.size(), n);
          TextView item = action(list, n++ + "    " + dish[0] + "   ›", hit,
              () -> detail(r, dish[0], dish[1], Collections.emptyList(), image, restore, readOnly));
          if (!hit) bg(item, WHITE, 14);
          item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
          gap(list, 8);
        }
      } else if (!whole || Import.dishCount(r.title) < 2) {
        List<String[]> ingredients = Import.ingredients(text);
        List<String[]> steps = Import.cooking(text);
        if (!ingredients.isEmpty()) checklist(section(tabs, pages, "食材清单"), ingredients);
        cookingPage = pages.getChildCount();
        if (!steps.isEmpty()) instructions(section(tabs, pages, "制作步骤"), steps);
      }
      prose(card(section(tabs, pages, "原文")), raw);
      pages.swipe = delta -> select(tabs, pages, pages.getDisplayedChild() + delta);
      select(tabs, pages, 0);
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
    popup.getMenu().add(0, 3, 2, "删除菜谱");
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
        case 3:
          new AlertDialog.Builder(this).setMessage("删除整篇《" + r.name() + "》及本地配图？")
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
      tab.setPaintFlags(i == index ? tab.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG
          : tab.getPaintFlags() & ~Paint.UNDERLINE_TEXT_FLAG);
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

  private Runnable restorePage(View root) {
    LinearLayout saved = page;
    Runnable prev = back;
    return () -> {
      page = saved;
      show(root, prev);
    };
  }

  private void pickedMenu(View origin, Map<String, String[]> all, Map<String, Recipe> recipes) {
    if (picked.isEmpty()) { say("请先勾选今天要做的菜"); return; }
    Runnable prev = restorePage(origin);
    screen(prev);
    bar("今日已选菜谱", prev);
    Runnable restore = restorePage((View) page.getParent());
    for (String key : picked) {
      String[] item = all.get(key);
      if (item == null) continue;
      Recipe r = recipes.get(item[2]);
      TextView row = action(page, item[0] + "   ›", false, () -> {
        if (item.length > 3)
          detail(r, item[3], item[1], Collections.emptyList(), Integer.parseInt(item[4]), restore, true);
        else
          detail(r, r.name(), r.text, Import.dishes(r.title, r.text), 0, restore, true);
      });
      row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
      gap(page, 8);
    }
  }

  void planDay() {
    loadPlan();
    final java.util.LinkedHashMap<String, String[]> all = choices();
    Map<String, Recipe> recipes = recipesById();
    LinearLayout rootView = box(null, false);
    page = box(rootView, false);
    page.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
    pad(page, 17, 8);
    bar("今天吃什么", this::home);
    LinearLayout bodyBox = box(page, false);
    bodyBox.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout tools = box(bodyBox, false);
    gap(bodyBox, 8);
    TextView count = action(bodyBox, "", true, () -> pickedMenu(rootView, all, recipes));
    gap(bodyBox, 8);
    EditText filter = input(bodyBox, "搜索菜名（搜索不影响已勾选）", "", false);
    LinearLayout typeRow = box(bodyBox, false);
    final String[] selectedType = {"全部"};
    ScrollView listScroll = new ScrollView(this);
    bodyBox.addView(listScroll, -1, 0);
    ((LinearLayout.LayoutParams) listScroll.getLayoutParams()).weight = 1;
    LinearLayout pickArea = box(null, false);
    listScroll.addView(pickArea);
    LinearLayout footer = box(page, false);
    pad(footer, 0, 8);
    pair(footer, "生成买菜清单", () -> {
      if (picked.isEmpty()) { say("请先勾选今天要做的菜"); return; }
      shoppingPage();
    }, "做菜顺序", () -> startCooking(all));
    show(rootView, this::home);
    rootView.setFocusableInTouchMode(true);
    rootView.requestFocus();
    Runnable refreshCount = () -> count.setText("今日已选菜谱 · " + picked.size() + " 道菜   ›");
    final String[] q = {""};
    Runnable render = () -> {
      pickArea.removeAllViews();
      String needle = q[0].trim().toLowerCase(Locale.ROOT);
      String lastGroup = null;
      for (Map.Entry<String, String[]> e : all.entrySet()) {
        String[] item = e.getValue();
        Recipe recipe = recipes.get(item[2]);
        String title = item[0], original = recipe.searchableTitle();
        if (!(title + " " + original).toLowerCase(Locale.ROOT).contains(needle)) continue;
        boolean child = item.length > 3;
        if (!selectedType[0].equals("全部")) {
          if (e.getKey().endsWith("#all")) continue;
          String type = child ? Import.type(item[3], item[1]) : recipe.type(title);
          if (!selectedType[0].equals(type)) continue;
        }
        String group = child ? title.substring(0, title.length() - item[3].length() - 3) : "";
        if (child && !needle.isEmpty()) {
          // 搜索时直接平铺子菜，不重复显示分节标题。
        } else if (child && !group.equals(lastGroup)) {
          lastGroup = group;
          gap(pickArea, 6);
          TextView head = label(pickArea, group, 15, MUTED);
          head.setTypeface(Typeface.DEFAULT_BOLD);
          gap(pickArea, 4);
        }
        final String key = e.getKey();
        LinearLayout row = box(pickArea, true);
        pad(row, 12, 6);
        bg(row, WHITE, 12);
        CheckBox cb = new CheckBox(this);
        cb.setText(child ? item[3] : title);
        if (title.startsWith("待补菜名 · ") && !original.isEmpty())
          cb.append("\n" + original.substring(0, Math.min(18, original.length())));
        cb.setTextColor(INK);
        cb.setTextSize(16);
        cb.setButtonTintList(android.content.res.ColorStateList.valueOf(GREEN));
        cb.setChecked(picked.contains(key));
        row.addView(cb);
        grow(cb);
        cb.setOnCheckedChangeListener((button, checked) -> {
          if (checked) picked.add(key); else picked.remove(key);
          savePlan();
          refreshCount.run();
        });
        row.setOnClickListener(v -> cb.toggle());
        gap(pickArea, 8);
      }
      if (pickArea.getChildCount() == 0) {
        label(pickArea, book.isEmpty() ? "还没有菜谱，先导入几道吧" : "没有匹配的菜", 16, MUTED);
        if (!book.isEmpty()) action(pickArea, "清除筛选", false, this::planDay);
      }
    };
    typeBar(typeRow, "全部", selectedType[0], type -> {
      selectedType[0] = type;
      listScroll.scrollTo(0, 0);
      render.run();
    });
    filter.addTextChangedListener(new TextWatcher() {
      public void beforeTextChanged(CharSequence s, int i, int j, int k) {}
      public void onTextChanged(CharSequence s, int i, int j, int k) { q[0] = s.toString(); render.run(); }
      public void afterTextChanged(Editable s) {}
    });
    pair(tools, "清空已选", () -> {
      if (picked.isEmpty()) { say("还没有选菜"); return; }
      new AlertDialog.Builder(this).setTitle("清空今天的选择？")
          .setMessage("将取消全部 " + picked.size() + " 道菜的勾选，包括搜索隐藏的菜。菜谱会保留。")
          .setNegativeButton("取消", null)
          .setPositiveButton("清空已选", (dialog, which) -> {
            picked.clear();
            savePlan();
            render.run();
            refreshCount.run();
          }).show();
    }, "新增菜谱", this::addPage);
    picked.retainAll(all.keySet());
    savePlan();
    render.run();
    refreshCount.run();
  }

  private void startCooking(Map<String, String[]> all) {
    if (picked.isEmpty()) { say("请先勾选今天要做的菜"); return; }
    List<List<Step>> dishes = new ArrayList<>();
    List<String> names = new ArrayList<>();
    // 按菜谱顺序只走一次子菜，整篇与单选命中同一行时只排一次。
    for (Map.Entry<String, String[]> e : all.entrySet()) {
      String[] item = e.getValue();
      if (e.getKey().equals(item[2] + "#all")) continue;
      if (!picked.contains(e.getKey()) && !picked.contains(item[2] + "#all")) continue;
      String dish = item.length > 3 ? item[3] : item[0];
      names.add(dish);
      dishes.add(new ArrayList<>(CookPlan.parse(dish, item[1])));
    }
    cookingPage(dishes, names);
  }

  private static final String[] STEP_KINDS = {"动手", "汤锅动手", "汤锅慢炖", "离锅等待"};

  private int stepKind(Step step) {
    if (step.waitOnly) return step.soupPot ? 2 : 3;
    return step.soupPot ? 1 : 0;
  }

  private void cookingPage(List<List<Step>> dishes, List<String> names) {
    List<Step> timeline = CookPlan.schedule(dishes);
    int total = 0, serial = 0;
    Map<Step, List<Step>> owners = new IdentityHashMap<>();
    for (List<Step> dish : dishes) for (Step step : dish) {
      owners.put(step, dish);
      total = Math.max(total, step.start + step.minutes);
      serial += step.minutes;
    }
    screen(this::planDay);
    bar("做菜顺序", this::planDay);
    label(page, "一人双锅（汤锅＋炒锅） · 预计 " + total + " 分钟", 21, GREEN);
    label(page, "逐道做需 " + serial + " 分钟，穿插安排节约 " + (serial - total) + " 分钟", 15, INK);
    gap(page, 10);
    label(page, "从 0 分钟算起。动手步骤一次做一项。离锅等待不占锅；汤锅慢炖时可穿插炒菜，需留意火候和水量。", 14, MUTED);
    label(page, "时间仅供参考，请核对步骤、火候和熟度。调整仅本次有效，返回选菜后不保留，不改原谱。", 14, ORANGE);
    Runnable redraw = () -> cookingPage(dishes, names);
    for (int i = 0; i < dishes.size(); i++) {
      List<Step> dish = dishes.get(i);
      if (!dish.isEmpty()) continue;
      String name = names.get(i);
      gap(page, 12);
      action(page, "＋ 为「" + name + "」添加步骤", false, () -> editStep(dish, name, 0, null, redraw));
    }
    for (Step step : timeline) {
      List<Step> dish = owners.get(step);
      int index = dish.indexOf(step);
      gap(page, 12);
      LinearLayout card = box(page, false);
      bg(card, WHITE, 16);
      pad(card, 14, 12);
      LinearLayout head = box(card, true);
      grow(label(head, step.start + "–" + (step.start + step.minutes) + " 分钟", 19, GREEN));
      TextView kind = label(head, STEP_KINDS[stepKind(step)], 14, step.waitOnly ? GREEN : WHITE);
      bg(kind, step.waitOnly ? PALE : GREEN, 10);
      pad(kind, 10, 5);
      gap(card, 6);
      label(card, step.dish + "  ·  第 " + (index + 1) + " 步", 16, INK).setTypeface(Typeface.DEFAULT_BOLD);
      label(card, step.text, 17, INK);
      label(card, step.minutes + " 分钟" + (step.estimated ? "（估算）" : ""), 14, step.estimated ? ORANGE : MUTED);
      gap(card, 8);
      pair(card, "＋ 添加步骤", () -> editStep(dish, step.dish, index, null, redraw),
          "修改步骤", () -> editStep(dish, step.dish, index, step, redraw));
    }
  }

  private void editStep(List<Step> dish, String name, int index, Step old, Runnable redraw) {
    ScrollView scroll = new ScrollView(this);
    LinearLayout form = box(null, false);
    scroll.addView(form);
    pad(form, 20, 10);
    EditText text = input(form, "填写具体做法", old == null ? "" : old.text, true);
    label(form, "时长（分钟）", 15, GREEN);
    EditText minutes = input(form, "正整数", old == null ? "" : String.valueOf(old.minutes), false);
    minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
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
      int duration;
      try { duration = Integer.parseInt(minutes.getText().toString()); }
      catch (NumberFormatException ex) { duration = 0; }
      if (duration < 1 || duration > 10080) { minutes.setError("请输入 1 至 10080 分钟"); return; }
      boolean estimated = old != null && old.estimated && duration == old.minutes;
      int kind = kinds.indexOfChild(kinds.findViewById(kinds.getCheckedRadioButtonId()));
      Step step = new Step(name, content, duration, kind >= 2, estimated);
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

  void shoppingPage() {
    final java.util.LinkedHashMap<String, String[]> all = choices();
    final List<String[]> items = new ArrayList<>(Shopping.build(planTexts(all)));
    List<String> unknown = new ArrayList<>();
    for (String k : picked) {
      if (!all.containsKey(k)) continue;
      List<String[]> single = Shopping.build(Collections.singletonList(all.get(k)[1]));
      if (single.isEmpty()) unknown.add(all.get(k)[0]);
    }
    LinearLayout outer = box(null, false);
    pad(outer, 17, 22);
    page = outer;
    bar("今日买菜清单", this::planDay);
    action(outer, "今日已选菜谱   ›", true, () -> pickedMenu(outer, all, recipesById()));
    gap(outer, 8);
    ScrollView sc = new ScrollView(this);
    outer.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout foot = box(outer, false);
    pad(foot, 0, 8);
    page = box(null, false);
    sc.addView(page);
    show(outer, this::planDay);
    label(page, "已选 " + picked.size() + " 道菜  ·  " + items.size() + " 项食材", 15, GREEN);
    label(page, "买齐一项点一下，下面只保留还没买的。", 13, MUTED);
    gap(page, 12);
    LinearLayout listBox = box(page, false);
    final Runnable[] redraw = new Runnable[1];
    redraw[0] = () -> {
      listBox.removeAllViews();
      for (String[] item : items) {
        final String key = "i:" + item[0] + "=" + item[1];
        boolean done = checkedItems.contains(key);
        LinearLayout row = box(listBox, true);
        bg(row, done ? 0xffedf1ed : WHITE, 12);
        pad(row, 12, 6);
        TextView t = label(row, (done ? "✓  " : "○  ") + item[0], 17, done ? MUTED : INK);
        grow(t);
        if (done) t.setPaintFlags(t.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        label(row, item[1], 16, done ? MUTED : ORANGE);
        row.setOnClickListener(v -> {
          if (checkedItems.contains(key)) checkedItems.remove(key); else checkedItems.add(key);
          savePlan();
          redraw[0].run();
        });
        gap(listBox, 8);
      }
      if (items.isEmpty()) label(listBox, "暂未从文字中识别出食材，可在下方手动添加。", 15, MUTED);
    };
    redraw[0].run();
    gap(page, 10);
    LinearLayout manualRow = box(page, true);
    EditText addIn = new EditText(this);
    addIn.setHint("手动补充食材，如 葱花1把");
    addIn.setTextSize(15);
    bg(addIn, WHITE, 12);
    pad(addIn, 12, 10);
    manualRow.addView(addIn, new LinearLayout.LayoutParams(0, -2, 1));
    action(manualRow, " 添加", true, () -> {});
    // 手动补充用独立存储键，保存后立即刷新。
    final android.widget.TextView addBtn = (android.widget.TextView) manualRow.getChildAt(1);
    addBtn.setOnClickListener(v -> {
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
      redraw[0].run();
    }
    gap(page, 16);
    if (!unknown.isEmpty()) {
      LinearLayout warn = card(foot);
      label(warn, "以下菜谱未识别出食材，请核对图片或手动补充：", 14, ORANGE);
      for (String name : unknown) label(warn, "· " + name, 14, MUTED);
    }
    pair(foot, "复制未买清单", () -> {
      StringBuilder sb = new StringBuilder("🛒 今日买菜清单\n");
      int n = 0;
      for (String[] it : items) {
        if (checkedItems.contains("i:" + it[0] + "=" + it[1])) continue;
        sb.append("□ ").append(it[0]).append(it[1].isEmpty() ? "" : "  ").append(it[1]).append('\n');
        n++;
      }
      if (n == 0) { say("食材都已买齐啦"); return; }
      if (!unknown.isEmpty()) {
        sb.append("\n注：以下菜谱需另核对图片食材：");
        for (String name : unknown) sb.append("\n- ").append(name);
      }
      android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
      cm.setPrimaryClip(android.content.ClipData.newPlainText("买菜清单", sb.toString()));
      say("已复制 " + n + " 项未买食材，可直接发到微信");
    }, "重新选菜", this::planDay);
  }
}
