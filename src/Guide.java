package cn.family.cookbook;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;

/** 首页演示只创建视图，示例不进入菜谱、今日菜单或清单。 */
final class Guide extends FrameLayout {
  private static final String KEY = "home_guide_step"; // 0 欢迎，1~7 步骤，-1 已结束
  private static final String[] TITLES = {
      "欢迎使用家常菜谱", "收录菜谱", "查找、筛选与收藏", "分餐选菜",
      "核对已选菜单", "照着清单买菜", "跟着步骤做菜", "设置与帮助"
  };
  private static final String[] HINTS = {
      "已内置常见家常菜谱，也可以自己收录。跟着番茄炒蛋走完 7 步，演示不会改动你的菜谱和菜单。",
      "点右上角「＋」收录菜谱或做饭技巧；左上角可切换「菜谱 / 技巧」。",
      "输入菜名或食材查找，点右侧「筛选」可调整排序、来源、冰箱食材与标签，下方横滑切换分类。点卡片爱心收藏，点顶栏爱心只看收藏。",
      "先点搜索栏左侧「午餐 ⇄」切换午餐或晚餐，再点示例卡片右下角圆形「+」加入当前餐次（加入后变为「✓」）。",
      "点底部「今日」查看已选菜单，可切换「全天 / 午餐 / 晚餐」、调整份数、移至或复制到另一餐，也能点「帮我配一桌」。",
      "点底部「买菜」查看食材清单，支持「一起买 / 午餐 / 晚餐」、分类勾选、常备调料折叠和已买区撤销；底部可「添加食材」，右上角可「分享未买」或「导入口令」。",
      "点底部「做菜」或菜谱里的「开始做菜」，午餐与晚餐的进度和计时相互独立，按步骤推进并支持一键计时；可在设置开启「做菜时音量键翻步」。",
      "平时点首页右上角齿轮进入设置；可切换简洁或完整模式，在「主题与立体感」调整外观，设置视频与剪贴板导入，以及打开「备份与恢复」「学习中心」和「帮助与指引」。"
  };
  private static final String[] SAMPLES = {
      "",
      "示例菜谱　番茄炒蛋\n番茄 2 个、鸡蛋 3 个、盐少许",
      "示例筛选　番茄　·　来源：全部\n♥　番茄炒蛋",
      "示例餐次　番茄炒蛋\n✓　已加入当前餐次",
      "", "", "", ""
  };

  final View[] targets = new View[TITLES.length];
  private final Main a;
  private final boolean replay;
  private final Runnable exit;
  private final Path holes = new Path(), previewClip = new Path();
  private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG), fade = new Paint();
  private final ScrollView bubble;
  private View favorite, mealSwitch, previewHost;
  private java.util.function.IntConsumer onStep;
  private int step, fadeStart, fadeEnd;
  private boolean previewing;

  static boolean pending(Main a) {
    return a.getPreferences(Context.MODE_PRIVATE).getInt(KEY, 0) >= 0;
  }

  private static int clampStep(int s) {
    return Math.max(0, Math.min(TITLES.length - 1, s));
  }

  Guide(Main a, boolean replay, Runnable exit) {
    super(a);
    this.a = a;
    this.replay = replay;
    this.exit = exit;
    step = replay ? 0 : clampStep(a.getPreferences(Context.MODE_PRIVATE).getInt(KEY, 0));
    setClickable(true);
    setWillNotDraw(false);
    outline.setStyle(Paint.Style.STROKE);
    outline.setStrokeWidth(a.dp(2));
    outline.setColor(a.theme.accent);
    bubble = new ScrollView(a);
    a.theme.applyCard(bubble, a.dp(20), a.dp(1), a.dp(6));
    addView(bubble);
  }

  void open(View add, View search, View favorite, View mealSwitch, View pickKnob,
      View summaryBar, View previewHost, java.util.function.IntConsumer onStep) {
    targets[1] = add;
    targets[2] = search;
    this.favorite = favorite;
    this.mealSwitch = mealSwitch;
    targets[3] = pickKnob;
    if (a.simple) targets[4] = summaryBar;
    targets[7] = null;
    this.previewHost = previewHost;
    this.onStep = onStep;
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
    if (onStep != null) onStep.accept(step);
    Theme t = a.theme;
    bubble.removeAllViews();
    LinearLayout body = a.box(null, false);
    bubble.addView(body, -1, -2);
    a.pad(body, 16, 14);
    LinearLayout heading = a.box(body, true);
    String stepTitle = TITLES[step];
    TextView title = a.label(heading, stepTitle, 19, t.ink);
    title.setTypeface(t.titleTypeface());
    a.grow(title);
    int last = TITLES.length - 1;
    if (step > 0) a.label(heading, step + " / " + last, 14, t.accent);
    a.gap(body, 6);
    String hint = HINTS[step];
    if (a.simple) {
      if (step == 1) hint = "点右上角「＋」，粘贴链接或文字、从图片导入或手动新建；内置菜谱打开即可直接做。";
      if (step == 2) hint = "输入菜名或食材，点右侧「来源 ▾」筛选我的或内置菜谱，下方横滑切换分类。点卡片右上角爱心收藏，点顶栏爱心只看收藏。";
      if (step == 3) hint = "先在顶栏切换「午餐 / 晚餐」，再点示例卡片右下角圆形「+」加入当前餐次（加入后变为「✓」）。";
      if (step == 4) hint = "选菜后底栏上方会出现已选条，点「查看调整」核对午餐或晚餐的菜品与份数。";
      if (step == 5) hint = "点底部「买菜」，可切换「一起买 / 午餐 / 晚餐」、分类勾选、常备调料折叠和已买区撤销；底部可「添加食材」，右上角可「分享未买」或「接收清单」。";
      if (step == 6) hint = "点底部「做菜」或菜谱里的「开始做菜」，午餐与晚餐的进度和计时相互独立，按步骤推进并支持一键计时。";
      if (step == 7) hint = "平时点首页右上角齿轮进入设置；可切换简洁或完整模式、打开「备份与恢复」或「帮助与指引」。";
    }
    a.label(body, hint, 15, t.body);
    if (!SAMPLES[step].isEmpty()) {
      a.gap(body, 10);
      TextView sample = a.label(body, SAMPLES[step], 14, t.ink);
      sample.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
      a.bg(sample, t.accentSoft, 12);
      a.pad(sample, 12, 8);
    }
    a.gap(body, 12);
    LinearLayout row = a.box(body, true);
    button(row, "跳过", false, this::complete);
    if (step > 0) button(row, "上一步", false, this::previous);
    button(row, step == 0 ? "开始体验" : step == last ? "完成" : "下一步", true, () -> {
      if (step == last) complete();
      else { step++; render(); }
    });
    bubble.scrollTo(0, 0);
    if (android.os.Build.VERSION.SDK_INT >= 28) bubble.setAccessibilityPaneTitle(stepTitle);
    requestLayout();
    invalidate();
    post(() -> {
      if (isAttachedToWindow()) { requestLayout(); invalidate(); }
    });
  }

  private void button(LinearLayout row, String text, boolean primary, Runnable click) {
    if (row.getChildCount() > 0) row.addView(new Space(a), a.dp(6), 1);
    TextView button = a.action(row, text, primary, click);
    a.pad(button, 3, 6);
    a.grow(button);
  }

  private void spotlight(View target, Rect bounds) {
    if (target == null) return;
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
    previewClip.rewind();
    previewing = step >= 4 && previewHost != null && previewHost.getVisibility() == VISIBLE;
    Rect bounds = new Rect();
    if (step > 0 && step < 7) spotlight(targets[step], bounds);
    if (step == 2 && favorite != null) spotlight(favorite, bounds);
    if (step == 3 && mealSwitch != null) spotlight(mealSwitch, bounds);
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
    int y = step == 7 ? bottom - h : bounds.isEmpty() ? top + (height - h) / 2 : top > bounds.bottom ? top : bottom - h;
    bubble.layout(x, y, x + width, y + h);
    if (previewing) {
      fadeStart = Math.max(0, y - a.dp(step == 7 ? 28 : 24));
      fadeEnd = step == 7 ? getHeight() : Math.max(fadeStart + 1, y - a.dp(4));
      if (step < 7) previewClip.addRect(0, 0, getWidth(), fadeEnd, Path.Direction.CW);
      int[] colors = step == 7
          ? (a.theme.dark ? new int[] {0x00000000, 0x70000000, 0x92000000} : new int[] {0x00000000, 0x48000000, 0x6a000000})
          : new int[] {0x00000000, 0x88000000};
      fade.setShader(new LinearGradient(0, fadeStart, 0, fadeEnd, colors, null, Shader.TileMode.CLAMP));
    }
  }

  @Override protected void onDraw(Canvas canvas) {
    if (previewing) {
      if (step < 7) {
        canvas.save();
        canvas.clipOutPath(holes);
        canvas.clipOutPath(previewClip);
        canvas.drawColor(0x88000000);
        canvas.restore();
      }
      canvas.drawRect(0, fadeStart, getWidth(), fadeEnd, fade);
      if (step < 7) canvas.drawPath(holes, outline);
      return;
    }
    canvas.save();
    canvas.clipOutPath(holes);
    canvas.drawColor(0xb0000000);
    canvas.restore();
    canvas.drawPath(holes, outline);
  }
}
