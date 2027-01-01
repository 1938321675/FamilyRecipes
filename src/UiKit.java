package cn.family.cookbook;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

// 通用无状态 UI 构造、图标绘制与 Android 15 系统栏/返回手势适配辅助。
final class UiKit {
  static int dp(Context c, int n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
  static void pad(View v, int x, int y) { int dx = dp(v.getContext(), x), dy = dp(v.getContext(), y); v.setPadding(dx, dy, dx, dy); }
  static void grow(View v) { v.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1)); }
  static void gap(LinearLayout p, int n) { p.addView(new Space(p.getContext()), -1, dp(p.getContext(), n)); }
  static void noClip(ViewGroup v) { v.setClipChildren(false); v.setClipToPadding(false); }
  static void pulse(View v) { v.setScaleX(.8f); v.setScaleY(.8f); v.animate().scaleX(1).scaleY(1).setDuration(160).start(); }
  private static void pressFeedback(View v, float scale) {
    v.setOnTouchListener((t, e) -> {
      int a = e.getActionMasked();
      if (a == MotionEvent.ACTION_DOWN) t.animate().scaleX(scale).scaleY(scale).setDuration(80).start();
      else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) t.animate().scaleX(1).scaleY(1).setDuration(120).start();
      return false;
    });
  }
  static void bg(View v, int color, int r) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(v.getContext(), r)); v.setBackground(g); }

  static LinearLayout box(Context c, LinearLayout p, boolean horizontal) {
    LinearLayout l = new LinearLayout(c);
    l.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
    if (horizontal) l.setGravity(Gravity.CENTER_VERTICAL);
    if (p != null) p.addView(l, -1, -2);
    return l;
  }

  static View line(LinearLayout p, int color) {
    View v = new View(p.getContext()); v.setBackgroundColor(color);
    p.addView(v, -1, dp(p.getContext(), 1));
    return v;
  }

  static TextView label(LinearLayout p, String s, int size, int color) {
    Context c = p.getContext(); TextView v = new TextView(c);
    v.setText(s); v.setTextColor(color); v.setTextSize(size); v.setLineSpacing(dp(c, 3), 1);
    if (size >= 19) v.setTypeface(Typeface.DEFAULT_BOLD);
    p.addView(v);
    return v;
  }

  static TextView pill(LinearLayout p, String s, int size, int color, int bgColor, int r, int px, int py) {
    TextView v = label(p, s, size, color);
    v.setSingleLine(); v.setGravity(Gravity.CENTER); pad(v, px, py); bg(v, bgColor, r);
    return v;
  }

  static final Object CANOPY_TAG = "edge_top_canopy";

  static TextView action(Theme theme, LinearLayout p, String s, boolean primary, Runnable r) {
    Context c = p.getContext();
    TextView v = label(p, s, 15, primary ? theme.onAccent : theme.accent);
    v.setGravity(Gravity.CENTER); v.setMinHeight(dp(c, 46)); pad(v, 12, 8);
    v.setTypeface(Typeface.DEFAULT_BOLD);
    if (primary) {
      v.setBackground(theme.tactileRipple(theme.accent, dp(c, 15)));
      theme.applyAccentShadow(v, dp(c, 2));
    } else {
      v.setBackground(theme.ripple(theme.accentSoft, dp(c, 15), theme.framedCard ? Theme.withAlpha(theme.accent, 0x26) : 0, theme.framedCard ? dp(c, 1) : 0));
    }
    pressFeedback(v, 0.97f);
    v.setOnClickListener(x -> r.run());
    return v;
  }

  static void pair(Theme theme, LinearLayout p, String a, Runnable f, String b, Runnable g) {
    Context c = p.getContext(); LinearLayout l = box(c, p, true);
    grow(action(theme, l, a, false, f)); l.addView(new Space(c), dp(c, 10), 1); grow(action(theme, l, b, true, g));
  }

  static EditText input(Theme theme, LinearLayout p, String hint, String value, boolean multi) {
    Context c = p.getContext(); EditText v = new EditText(c);
    v.setHint(hint); v.setText(value); v.setTextSize(16); v.setTextColor(theme.ink); v.setHintTextColor(theme.muted);
    if (!multi) v.setSingleLine();
    else { v.setMinLines(3); v.setGravity(Gravity.TOP); v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE); }
    pad(v, 14, 13);
    StateListDrawable bg = new StateListDrawable();
    bg.addState(new int[] {android.R.attr.state_focused}, theme.shape(theme.surface, dp(c, 14), theme.accent, dp(c, 1)));
    bg.addState(new int[0], theme.shape(theme.surface, dp(c, 14), theme.framedCard ? theme.border : 0, theme.framedCard ? dp(c, 1) : 0));
    v.setBackground(bg);
    p.addView(v, -1, -2); if (p.getOrientation() == LinearLayout.VERTICAL) gap(p, 10);
    return v;
  }

  static TextView icon(Theme theme, LinearLayout parent, String symbol, String description) {
    Context c = parent.getContext(); TextView b = label(parent, symbol, 26, theme.accent);
    b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
    b.setGravity(Gravity.CENTER); b.setContentDescription(description);
    return b;
  }

  static LinearLayout card(Theme theme, LinearLayout list) {
    Context c = list.getContext(); LinearLayout card = box(c, list, false);
    theme.applyCard(card, dp(c, 18), dp(c, 1), dp(c, 2)); pad(card, 14, 12); gap(list, 10);
    return card;
  }

  static View sectionHeading(Theme theme, LinearLayout list, String title) {
    if (!theme.framedCard) return label(list, title, 19, theme.accent);
    Context c = list.getContext(); LinearLayout row = box(c, list, true); pad(row, 2, 4);
    View bar = new View(c); bg(bar, theme.accent, 2);
    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(c, 4), dp(c, 16));
    blp.rightMargin = dp(c, 8); row.addView(bar, blp);
    TextView tv = label(row, title, 20, theme.ink);
    tv.setTypeface(Typeface.DEFAULT_BOLD);
    tv.setSingleLine();
    tv.setEllipsize(TextUtils.TruncateAt.END);
    return row;
  }

  static void chipStyle(Theme theme, TextView v, boolean on) {
    Context c = v.getContext();
    v.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT); v.setTextColor(on ? theme.accent : theme.muted);
    v.setBackground(theme.ripple(on ? theme.accentSoft : (theme.dark ? theme.surface : theme.surfaceAlt), dp(c, 14), theme.dark ? (on ? theme.accent : theme.border) : 0, theme.dark ? dp(c, 1) : 0));
  }

  static void tabStyle(Theme theme, TextView v, boolean on) {
    Context c = v.getContext(); v.setSelected(on); v.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    if (theme.pillTabs) {
      v.setTextColor(on ? theme.onAccent : theme.muted); v.setCompoundDrawables(null, null, null, null);
      if (on) {
        v.setBackground(theme.tactileRipple(theme.accent, dp(c, 18)));
        theme.applyAccentShadow(v, dp(c, 2));
      } else {
        v.setBackground(theme.ripple(theme.dark ? theme.surface : theme.surfaceAlt, dp(c, 18), theme.dark ? theme.border : 0, theme.dark ? dp(c, 1) : 0));
        v.setElevation(0);
      }
      return;
    }
    v.setBackground(null); v.setTextColor(on ? theme.accent : theme.ink);
    GradientDrawable bar = new GradientDrawable(); bar.setColor(on ? theme.accent : Color.TRANSPARENT); bar.setCornerRadius(dp(c, 2));
    bar.setBounds(0, 0, (int) v.getPaint().measureText(v.getText().toString()), dp(c, 3));
    v.setCompoundDrawablePadding(dp(c, 5)); v.setCompoundDrawables(null, null, null, bar);
  }

  static void typeBar(Theme theme, LinearLayout parent, List<String> base, String first, String selected, java.util.function.Consumer<String> change) {
    Context c = parent.getContext(); HorizontalScrollView scroll = new HorizontalScrollView(c);
    scroll.setHorizontalScrollBarEnabled(false); parent.addView(scroll, -1, -2);
    LinearLayout row = box(c, null, true); if (theme.pillTabs) pad(row, 0, 6); scroll.addView(row);
    List<String> types = new ArrayList<>(base); types.add(0, first);
    for (String type : types) {
      TextView b = label(row, type, theme.pillTabs ? 14 : 16, theme.ink); b.setGravity(Gravity.CENTER);
      if (theme.pillTabs) { pad(b, 13, 6); LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(c, 6); b.setLayoutParams(lp); }
      else { b.setMinWidth(dp(c, (c.getResources().getConfiguration().screenWidthDp - 22) / 6)); pad(b, 8, 10); }
      if (c instanceof Main && ((Main) c).simple) { b.setTextSize(14); b.setMinHeight(dp(c, 38)); }
      b.setOnClickListener(x -> { for (int i = 0; i < row.getChildCount(); i++) tabStyle(theme, (TextView) row.getChildAt(i), row.getChildAt(i) == x); change.accept(type); });
      tabStyle(theme, b, type.equals(selected));
      if (b.isSelected()) scroll.post(() -> scroll.scrollTo(b.getLeft() - scroll.getWidth() / 2, 0));
    }
  }

  static View glyph(Theme theme, LinearLayout row, int type, int color, int size, String desc) {
    Context c = row.getContext(); View v = drawing(c, theme, type, color); v.setContentDescription(desc);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, size), dp(c, size)); lp.leftMargin = dp(c, 12);
    row.addView(v, lp); return v;
  }

  static void settingsRow(Theme theme, LinearLayout group, String title, String desc, Runnable click) {
    settingsRow(theme, group, title, desc, null, click);
  }

  static void settingsRow(Theme theme, LinearLayout group, String title, String desc, Integer dotColor, Runnable click) {
    Context c = group.getContext(); LinearLayout row = box(c, group, true); pad(row, 4, 12);
    row.setBackground(theme.ripple(Color.TRANSPARENT, dp(c, 14), 0, 0));
    pressFeedback(row, 0.985f);
    LinearLayout text = box(c, row, false); grow(text);
    label(text, title, 16, theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
    label(text, desc, 13, theme.muted);
    if (dotColor != null) {
      View dot = new View(c);
      GradientDrawable circle = new GradientDrawable();
      circle.setShape(GradientDrawable.OVAL);
      circle.setColor(dotColor);
      circle.setStroke(dp(c, 1), theme.border);
      dot.setBackground(circle);
      LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(c, 14), dp(c, 14));
      dlp.leftMargin = dp(c, 8);
      dlp.rightMargin = dp(c, 2);
      row.addView(dot, dlp);
    }
    label(row, "  ›", 20, theme.muted);
    row.setOnClickListener(v -> click.run());
  }

  static LinearLayout themeCard(Theme cur, LinearLayout row, Theme t, Runnable onSelect) {
    Context c = row.getContext(); boolean on = cur == t;
    LinearLayout card = box(c, row, false); grow(card); pad(card, 10, 10);
    int cardStroke = on ? dp(c, 2) : (cur.dark ? dp(c, 1) : 0);
    card.setBackground(cur.ripple(cur.surface, dp(c, 16), on ? cur.accent : cur.border, cardStroke));
    cur.applyShadow(card, dp(c, on ? 3 : (cur.dark ? 1 : 2)));
    LinearLayout preview = box(c, card, false); preview.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(c, 74))); pad(preview, 8, 8);
    GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {t.bg, t.bgBottom});
    bg.setCornerRadius(dp(c, 9)); bg.setStroke(dp(c, 1), t.border); preview.setBackground(bg);
    LinearLayout top = box(c, preview, true);
    View titleBar = new View(c); titleBar.setBackground(t.shape(t.ink, dp(c, 4), 0, 0)); top.addView(titleBar, new LinearLayout.LayoutParams(0, dp(c, 7), 1));
    top.addView(new Space(c), dp(c, 14), 1);
    View dot = new View(c); dot.setBackground(t.shape(t.accent, dp(c, 4), 0, 0)); top.addView(dot, dp(c, 8), dp(c, 8)); gap(preview, 7);
    LinearLayout cols = box(c, preview, true);
    for (int i = 0; i < 2; i++) {
      if (i > 0) cols.addView(new Space(c), dp(c, 5), 1);
      View thumb = new View(c); thumb.setBackground(t.shape(i == 0 ? t.surfaceAlt : t.placeholderBg, dp(c, 5), t.border, t.dark ? dp(c, 1) : 0));
      cols.addView(thumb, new LinearLayout.LayoutParams(0, dp(c, 26), 1));
    }
    gap(preview, 7); LinearLayout btns = box(c, preview, true);
    View mainBtn = new View(c); mainBtn.setBackground(t.shape(t.accent, dp(c, 5), 0, 0)); btns.addView(mainBtn, dp(c, 44), dp(c, 9));
    btns.addView(new Space(c), dp(c, 5), 1);
    View softBtn = new View(c); softBtn.setBackground(t.shape(t.accentSoft, dp(c, 5), t.border, t.dark ? dp(c, 1) : 0)); btns.addView(softBtn, dp(c, 28), dp(c, 9));
    gap(card, 8); LinearLayout titleRow = box(c, card, true);
    TextView name = label(titleRow, t.name, 15, cur.ink); name.setTypeface(Typeface.DEFAULT_BOLD); grow(name);
    if (on) pill(titleRow, "当前", 11, cur.onAccent, cur.accent, 8, 6, 2).setTypeface(Typeface.DEFAULT_BOLD);
    TextView sub = label(card, t.desc, 12, cur.muted); sub.setSingleLine(); sub.setEllipsize(TextUtils.TruncateAt.END);
    pressFeedback(card, 0.98f);
    card.setOnClickListener(v -> onSelect.run());
    return card;
  }

  static void afterLayout(ScrollView scroll, Runnable action) {
    scroll.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
      @Override public void onGlobalLayout() {
        if (!scroll.isAttachedToWindow()) { scroll.getViewTreeObserver().removeOnGlobalLayoutListener(this); return; }
        if (!scroll.isShown()) return;
        scroll.getViewTreeObserver().removeOnGlobalLayoutListener(this); action.run();
      }
    });
  }

  // 统一使用 24 单位画布绘制菜谱、今日、买菜、做菜和搜索等矢量图标。
  static View drawing(Context c, Theme theme, int type, int color) {
    return new View(c) {
      final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      protected void onDraw(Canvas canvas) {
        int size = Math.min(getWidth(), getHeight());
        canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f); canvas.scale(size / 24f, size / 24f);
        pen.setStyle(Paint.Style.STROKE); pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND); pen.setStrokeWidth(1.85f); pen.setColor(color);
        ViewParent par = getParent();
        // Main 先设 link.setSelected 再 addView(icon)，且“今日”图标外包了一层 slot，因此向上查 2 层。
        boolean sel = color == theme.accent && (isSelected()
            || (par instanceof View && ((View) par).isSelected())
            || (par instanceof FrameLayout && par.getParent() instanceof View && ((View) par.getParent()).isSelected()));
        Path path = new Path();
        switch (type) {
          case 0:
            path.moveTo(12, 6.2f); path.quadTo(7, 3.2f, 3, 5.2f); path.quadTo(2, 5.7f, 2, 7);
            path.lineTo(2, 17.5f); path.quadTo(2, 18.8f, 3.3f, 18.5f); path.quadTo(7.5f, 17.2f, 12, 19.8f);
            path.quadTo(16.5f, 17.2f, 20.7f, 18.5f); path.quadTo(22, 18.8f, 22, 17.5f);
            path.lineTo(22, 7); path.quadTo(22, 5.7f, 21, 5.2f); path.quadTo(17, 3.2f, 12, 6.2f); path.close();
            if (sel) { pen.setStyle(Paint.Style.FILL); pen.setColor(Theme.withAlpha(color, 0x30)); canvas.drawPath(path, pen); pen.setStyle(Paint.Style.STROKE); pen.setColor(color); pen.setStrokeWidth(2.0f); }
            canvas.drawLine(12, 6.2f, 12, 19.8f, pen); break;
          case 1:
            if (sel) { pen.setStyle(Paint.Style.FILL); pen.setColor(Theme.withAlpha(color, 0x22)); canvas.drawRoundRect(3.5f, 5, 20.5f, 20.5f, 4, 4, pen); pen.setColor(color); canvas.drawRoundRect(3.5f, 5, 20.5f, 9.8f, 3.5f, 3.5f, pen); canvas.drawRect(3.5f, 7.5f, 20.5f, 9.8f, pen); canvas.drawCircle(12, 15, 2.0f, pen); pen.setStyle(Paint.Style.STROKE); pen.setStrokeWidth(2.0f); }
            canvas.drawRoundRect(3.5f, 5, 20.5f, 20.5f, 4, 4, pen); canvas.drawLine(8, 3, 8, 6.5f, pen); canvas.drawLine(16, 3, 16, 6.5f, pen); canvas.drawLine(3.5f, 9.8f, 20.5f, 9.8f, pen); break;
          case 2:
            path.moveTo(3, 9.5f); path.lineTo(5.2f, 18.2f); path.quadTo(5.7f, 20, 7.6f, 20); path.lineTo(16.4f, 20); path.quadTo(18.3f, 20, 18.8f, 18.2f); path.lineTo(21, 9.5f); path.close();
            if (sel) { pen.setStyle(Paint.Style.FILL); pen.setColor(Theme.withAlpha(color, 0x30)); canvas.drawPath(path, pen); pen.setStyle(Paint.Style.STROKE); pen.setColor(color); pen.setStrokeWidth(2.0f); }
            canvas.drawLine(7, 9.5f, 10, 4, pen); canvas.drawLine(17, 9.5f, 14, 4, pen); canvas.drawLine(9.5f, 13, 9.8f, 16.5f, pen); canvas.drawLine(14.5f, 13, 14.2f, 16.5f, pen); break;
          case 3:
            if (sel) { pen.setStyle(Paint.Style.FILL); pen.setColor(Theme.withAlpha(color, 0x30)); canvas.drawRoundRect(4, 10.5f, 20, 20.5f, 5, 5, pen); pen.setStyle(Paint.Style.STROKE); pen.setColor(color); pen.setStrokeWidth(2.0f); }
            canvas.drawRoundRect(4, 10.5f, 20, 20.5f, 5, 5, pen); canvas.drawLine(1.8f, 10.5f, 22.2f, 10.5f, pen); path.moveTo(4, 10.5f); path.cubicTo(5, 4, 19, 4, 20, 10.5f); canvas.drawCircle(12, 4.2f, 1.3f, pen); break;
          case 4: canvas.drawCircle(10.5f, 10.5f, 6.5f, pen); canvas.drawLine(15.5f, 15.5f, 20.5f, 20.5f, pen); break;
          case 5: case 6:
            if (type == 6) pen.setStyle(Paint.Style.FILL_AND_STROKE);
            if (color == Color.WHITE) pen.setShadowLayer(3, 0, 1, 0xaa000000);
            path.moveTo(12, 21); path.cubicTo(8, 17, 2, 13, 2, 8); path.cubicTo(2, 2, 9, 1, 12, 6); path.cubicTo(15, 1, 22, 2, 22, 8); path.cubicTo(22, 13, 16, 17, 12, 21); break;
          case 7: case 8: case 9:
            if (type == 7) canvas.drawCircle(12, 12, 10, pen);
            else { pen.setStyle(Paint.Style.FILL); canvas.drawCircle(12, 12, 11, pen); pen.setStyle(Paint.Style.STROKE); pen.setColor(theme.onAccent); pen.setStrokeWidth(2); }
            if (type == 8) { path.moveTo(7, 12); path.lineTo(10, 15); path.lineTo(17, 9); }
            else { canvas.drawLine(7, 12, 17, 12, pen); canvas.drawLine(12, 7, 12, 17, pen); } break;
          case 10: canvas.drawCircle(12, 12, 9.5f, pen); path.moveTo(12, 6.5f); path.lineTo(12, 12); path.lineTo(15.8f, 12); break;
          case 11: canvas.drawRoundRect(2.5f, 7, 17, 21.5f, 3.5f, 3.5f, pen); path.moveTo(8, 4.5f); path.quadTo(8, 2.5f, 11, 2.5f); path.lineTo(18.5f, 2.5f); path.quadTo(21.5f, 2.5f, 21.5f, 5.5f); path.lineTo(21.5f, 15); path.quadTo(21.5f, 17.5f, 19.5f, 17.5f); break;
          case 12:
            canvas.drawCircle(12, 12, 3.2f, pen);
            for (int k = 0; k < 6; k++) {
              double ac = k * Math.PI / 3 - Math.PI / 2, ap = ac - Math.PI / 6, an = ac + Math.PI / 6;
              if (k == 0) path.moveTo((float) (12 + 8.6 * Math.cos(ap)), (float) (12 + 8.6 * Math.sin(ap)));
              path.quadTo((float) (12 + 11.4 * Math.cos(ac)), (float) (12 + 11.4 * Math.sin(ac)), (float) (12 + 8.6 * Math.cos(an)), (float) (12 + 8.6 * Math.sin(an)));
            }
            path.close(); break;
          case 13: path.moveTo(4, 20); path.lineTo(8.5f, 19); path.lineTo(19, 8.5f); path.lineTo(15.5f, 5); path.lineTo(5, 15.5f); path.close(); canvas.drawLine(13.5f, 7, 17, 10.5f, pen); canvas.drawLine(4, 21.5f, 20, 21.5f, pen); break;
          case 14:
            canvas.drawArc(4.5f, 4.5f, 19.5f, 19.5f, -150f, 125f, false, pen);
            path.moveTo(19.2f, 5.3f); path.lineTo(18.8f, 8.8f); path.lineTo(15.4f, 8.4f);
            canvas.drawArc(4.5f, 4.5f, 19.5f, 19.5f, 30f, 125f, false, pen);
            path.moveTo(4.8f, 18.7f); path.lineTo(5.2f, 15.2f); path.lineTo(8.6f, 15.6f);
            break;
        }
        canvas.drawPath(path, pen);
      }
    };
  }

  // 系统栏 Edge-to-Edge 配色与亮暗图标适配（API 30+ 走 WindowInsetsController）。
  static void applyWindow(Window w, Theme theme) { if (Build.VERSION.SDK_INT >= 30) Api30.applyWindow(w, theme); else theme.applyWindow(w); }

  // 主根容器安全区 Insets 适配：同步 padding 到内容页，保留全屏主题底色。
  static void applyInsets(ViewGroup host) {
    host.setOnApplyWindowInsetsListener((v, insets) -> {
      int[] pad = Build.VERSION.SDK_INT >= 30 ? Api30.safeInsets(insets)
          : new int[] {insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
              insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom()};
      host.setTag(pad); applyCachedInsets(host);
      return Build.VERSION.SDK_INT >= 30 ? Api30.consumed() : insets;
    });
  }

  static void applyCachedInsets(ViewGroup host) {
    if (!(host.getTag() instanceof int[])) return;
    int[] p = (int[]) host.getTag();
    for (int i = 0; i < host.getChildCount(); i++) {
      View child = host.getChildAt(i);
      View canopy = child.findViewWithTag(CANOPY_TAG);
      if (canopy != null) {
        child.setPadding(p[0], 0, p[2], p[3]);
        canopy.setPadding(canopy.getPaddingLeft(), p[1] + dp(canopy.getContext(), 4),
            canopy.getPaddingRight(), canopy.getPaddingBottom());
      } else {
        child.setPadding(p[0], p[1], p[2], p[3]);
      }
    }
  }

  // API 33+ 预测性返回手势注册与注销（独立内部类隔离新类引用，避免低版本 VerifyError）。
  static Object registerBack(Activity a, Runnable onBack) { return Build.VERSION.SDK_INT >= 33 ? Api33.register(a, onBack) : null; }
  static void unregisterBack(Activity a, Object callback) { if (Build.VERSION.SDK_INT >= 33 && callback != null) Api33.unregister(a, callback); }

  private static final class Api30 {
    @SuppressWarnings("deprecation")
    static void applyWindow(Window w, Theme theme) {
      w.setDecorFitsSystemWindows(false);
      if (Build.VERSION.SDK_INT < 35) { w.setStatusBarColor(Color.TRANSPARENT); w.setNavigationBarColor(Color.TRANSPARENT); }
      w.setNavigationBarContrastEnforced(false);
      WindowInsetsController c = w.getInsetsController();
      if (c != null) {
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        c.setSystemBarsAppearance(theme.dark ? 0 : mask, mask);
      }
    }
    static int[] safeInsets(WindowInsets insets) {
      Insets s = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
      return new int[] {s.left, s.top, s.right, s.bottom};
    }
    static WindowInsets consumed() { return WindowInsets.CONSUMED; }
  }

  private static final class Api33 {
    static Object register(Activity a, Runnable onBack) {
      android.window.OnBackInvokedCallback cb = onBack::run;
      a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
      return cb;
    }
    static void unregister(Activity a, Object cb) {
      a.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) cb);
    }
  }
}
