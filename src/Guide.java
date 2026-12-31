package cn.family.cookbook;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;

/** 首页演示只创建视图，示例不进入菜谱、今日菜单或清单。 */
final class Guide extends FrameLayout {
  private static final String KEY = "home_guide_step"; // 0 欢迎，1~6 步骤，-1 已结束
  private static final String[] TITLES = {
      "欢迎使用家常菜谱", "添加一道菜", "查找与收藏", "加入今日菜单", "照着清单买菜", "跟着步骤做菜", "设置与帮助"
  };
  private static final String[] HINTS = {
      "跟着一道番茄炒蛋，走完从收录到上桌的六步。演示不会改动你的菜谱和菜单。",
      "点右上角的＋，粘贴链接或文字，也可以自己记录做法。",
      "输入菜名或食材查找。点菜谱上的爱心收藏，点顶部爱心只看收藏。",
      "在菜谱里点「加入今日」，再从底部「今日」查看或调整今天要做的菜。",
      "点「买菜」查看今日菜单需要的食材。家里已有或买到的，勾上就好。",
      "备好食材后点「做菜」，按提示一步步完成今日菜单。",
      "点齿轮更换主题、备份菜谱。想再看一遍，打开「帮助与指引」。"
  };
  private static final String[] SAMPLES = {
      "", "示例菜谱　番茄炒蛋\n番茄 2 个、鸡蛋 3 个、盐少许", "示例搜索　番茄\n♥　番茄炒蛋",
      "示例今日菜单　共 1 道\n✓　番茄炒蛋", "示例清单\n☑　鸡蛋 3 个　　☐　番茄 2 个",
      "示例做法　番茄炒蛋\n① 炒蛋盛出　② 炒番茄出汁\n③ 倒回鸡蛋，加盐翻匀", ""
  };

  final View[] targets = new View[TITLES.length];
  private final Main a;
  private final boolean replay;
  private final Runnable exit;
  private final Path holes = new Path();
  private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final ScrollView bubble;
  private View favorite;
  private int step;

  static boolean pending(Main a) {
    return a.getPreferences(Context.MODE_PRIVATE).getInt(KEY, 0) >= 0;
  }

  Guide(Main a, boolean replay, Runnable exit) {
    super(a);
    this.a = a;
    this.replay = replay;
    this.exit = exit;
    step = replay ? 0 : a.getPreferences(Context.MODE_PRIVATE).getInt(KEY, 0);
    setClickable(true);
    setWillNotDraw(false);
    outline.setStyle(Paint.Style.STROKE);
    outline.setStrokeWidth(a.dp(2));
    outline.setColor(a.theme.accent);
    bubble = new ScrollView(a);
    a.theme.applyCard(bubble, a.dp(20), a.dp(1), a.dp(6));
    addView(bubble);
  }

  void open(View add, View search, View favorite, View settings) {
    targets[1] = add;
    targets[2] = search;
    this.favorite = favorite;
    targets[6] = settings;
    a.gap(a.page, 12);
    LinearLayout dish = a.card(a.page);
    a.label(dish, "示例菜谱", 13, a.theme.accent);
    a.label(dish, "番茄炒蛋", 19, a.theme.ink);
    a.label(dish, "番茄 · 鸡蛋 · 盐", 14, a.theme.muted);
    if (a.simple) targets[3] = a.action(dish, "今天吃", false, () -> {});
    LinearLayout home = (LinearLayout) a.page.getParent();
    home.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    home.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
    a.addContentView(this, new ViewGroup.LayoutParams(-1, -1));
    render();
  }

  void previous() {
    if (step == 0) {
      if (replay) exit.run();
      else a.finish();
      return;
    }
    step--;
    render();
  }

  private void complete() {
    a.getPreferences(Context.MODE_PRIVATE).edit().putInt(KEY, -1).apply();
    exit.run();
  }

  private void render() {
    if (!replay) a.getPreferences(Context.MODE_PRIVATE).edit().putInt(KEY, step).apply();
    if (a.todayBadge != null) {
      a.todayBadge.setText("1");
      a.todayBadge.setVisibility(step >= 3 ? VISIBLE : GONE);
    }
    Theme t = a.theme;
    bubble.removeAllViews();
    LinearLayout body = a.box(null, false);
    bubble.addView(body, -1, -2);
    a.pad(body, 16, 14);
    LinearLayout heading = a.box(body, true);
    String stepTitle = a.simple && step == 2 ? "查找菜谱" : TITLES[step];
    TextView title = a.label(heading, stepTitle, 19, t.ink);
    title.setTypeface(t.titleTypeface());
    a.grow(title);
    if (step > 0) a.label(heading, step + " / 6", 14, t.accent);
    a.gap(body, 6);
    String hint = HINTS[step];
    if (a.simple) {
      if (step == 1) hint = "点「导入」，粘贴链接或文字、选择图片，也可以手动记录。";
      if (step == 2) hint = "输入菜名或食材，点图片或菜名查看食材和做法。";
      if (step == 3) hint = "点「今天吃」选菜，再点「查看调整」检查已选的菜。";
      if (step == 6) hint = "点「设置」切换简洁或完整模式、备份菜谱、查看帮助。";
    }
    a.label(body, hint, 15, t.body);
    if (!SAMPLES[step].isEmpty()) {
      a.gap(body, 10);
      TextView sample = a.label(body, a.simple && step == 2 ? "示例搜索　番茄\n番茄炒蛋" : SAMPLES[step], 14, t.ink);
      sample.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
      a.bg(sample, t.accentSoft, 12);
      a.pad(sample, 12, 8);
    }
    a.gap(body, 12);
    LinearLayout row = a.box(body, true);
    button(row, "跳过", false, this::complete);
    if (step > 0) button(row, "上一步", false, this::previous);
    button(row, step == 0 ? "开始体验" : step == 6 ? "完成" : "下一步", true, () -> {
      if (step == 6) complete();
      else { step++; render(); }
    });
    bubble.scrollTo(0, 0);
    if (android.os.Build.VERSION.SDK_INT >= 28) bubble.setAccessibilityPaneTitle(stepTitle);
    requestLayout();
    invalidate();
  }

  private void button(LinearLayout row, String text, boolean primary, Runnable click) {
    if (row.getChildCount() > 0) row.addView(new Space(a), a.dp(6), 1);
    TextView button = a.action(row, text, primary, click);
    a.pad(button, 3, 6);
    a.grow(button);
  }

  private void spotlight(View target, Rect bounds) {
    Rect r = new Rect();
    if (!target.getGlobalVisibleRect(r)) return;
    int[] pos = new int[2];
    getLocationInWindow(pos);
    r.offset(-pos[0], -pos[1]);
    r.inset(-a.dp(3), -a.dp(3));
    holes.addRoundRect(new RectF(r), a.dp(12), a.dp(12), Path.Direction.CW);
    bounds.union(r);
  }

  // 首页先布局；横竖屏切换、系统栏或字号变化时重新测量高亮区域和气泡。
  @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
    View home = (View) a.page.getParent();
    int gap = a.dp(10);
    int left = home.getPaddingLeft() + gap, right = getWidth() - home.getPaddingRight() - gap;
    int top = home.getPaddingTop() + gap, bottom = getHeight() - home.getPaddingBottom() - gap;
    holes.rewind();
    Rect bounds = new Rect();
    if (step > 0) spotlight(targets[step], bounds);
    if (step == 2 && favorite != null) spotlight(favorite, bounds);
    if (!bounds.isEmpty()) {
      if (bounds.top - top > bottom - bounds.bottom) bottom = bounds.top - gap;
      else top = bounds.bottom + gap;
    }
    int width = Math.max(0, Math.min(a.dp(400), right - left));
    int height = Math.max(0, bottom - top);
    bubble.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
        MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST));
    int x = bounds.isEmpty() ? (left + right) / 2 : bounds.centerX();
    x = Math.max(left, Math.min(right - width, x - width / 2));
    int h = bubble.getMeasuredHeight();
    int y = bounds.isEmpty() ? top + (height - h) / 2 : top > bounds.bottom ? top : bottom - h;
    bubble.layout(x, y, x + width, y + h);
  }

  @Override protected void onDraw(Canvas canvas) {
    canvas.save();
    canvas.clipOutPath(holes);
    canvas.drawColor(0xb0000000);
    canvas.restore();
    canvas.drawPath(holes, outline);
  }
}
