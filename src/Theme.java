package cn.family.cookbook;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.Window;
import android.widget.PopupMenu;

final class Theme {
  private static final String PREFS = "app_settings", KEY = "theme", DEPTH_KEY = "depth_level";
  static final String[] DEPTH_NAMES = {"清爽", "立体", "强立体"};
  static int depthLevel = 2;
  static final int PAGE_SP = 21, BODY_SP = 14, META_SP = 13, ACTION_SP = 16;

  final String id, name, desc;
  final int bg, bgBottom, surface, surfaceAlt, navBg, border, divider;
  final int ink, body, muted;
  final int accent, accentSoft, onAccent;
  final int warm, warmSoft, warmInk, danger;
  final int placeholderBg, placeholderIcon, progressTrack;
  final boolean dark, serifTitle, framedCard, floatingNav, pillTabs, heroCard, ringTimer;

  private Theme(
      String id, String name, String desc,
      int bg, int bgBottom, int surface, int surfaceAlt, int navBg, int border, int divider,
      int ink, int body, int muted,
      int accent, int accentSoft, int onAccent,
      int warm, int warmSoft, int warmInk, int danger,
      int placeholderBg, int placeholderIcon, int progressTrack,
      boolean dark, boolean serifTitle, boolean framedCard,
      boolean floatingNav, boolean pillTabs, boolean heroCard, boolean ringTimer) {
    this.id = id;
    this.name = name;
    this.desc = desc;
    this.bg = bg;
    this.bgBottom = bgBottom;
    this.surface = surface;
    this.surfaceAlt = surfaceAlt;
    this.navBg = navBg;
    this.border = border;
    this.divider = divider;
    this.ink = ink;
    this.body = body;
    this.muted = muted;
    this.accent = accent;
    this.accentSoft = accentSoft;
    this.onAccent = onAccent;
    this.warm = warm;
    this.warmSoft = warmSoft;
    this.warmInk = warmInk;
    this.danger = danger;
    this.placeholderBg = placeholderBg;
    this.placeholderIcon = placeholderIcon;
    this.progressTrack = progressTrack;
    this.dark = dark;
    this.serifTitle = serifTitle;
    this.framedCard = framedCard;
    this.floatingNav = floatingNav;
    this.pillTabs = pillTabs;
    this.heroCard = heroCard;
    this.ringTimer = ringTimer;
  }

  static final Theme WARM = new Theme(
      "warm", "暖厨手账", "温暖杂志 · 食欲暖陶红",
      0xffF2EAE0, 0xffEAE0D3, 0xffFFFFFF, 0xffF3ECE2, 0xffFFFDFB, 0xffE6DDD2, 0xffECE5DC,
      0xff302922, 0xff443A31, 0xff786C62,
      0xffC34930, 0xffFBE8E1, 0xffFFFFFF,
      0xffCC6D22, 0xffFCECD9, 0xff94480E, 0xffC63D27,
      0xffF2EAE0, 0xffBFA995, 0xffEAE2D7,
      false, true, true, true, true, true, true);

  static final Theme MIDNIGHT = new Theme(
      "midnight", "深夜食堂", "暗夜私厨 · 护眼琥珀金",
      0xff121419, 0xff0C0D11, 0xff1D2027, 0xff28231E, 0xff22252D, 0xff2D313B, 0xff2A2E37,
      0xffF4F0EA, 0xffDDD7CF, 0xff969BA5,
      0xffF09A3E, 0xff332718, 0xff1B140C,
      0xffFF8B4D, 0xff382419, 0xffFFB382, 0xffFF5C4D,
      0xff252932, 0xff7E8594, 0xff2A2E37,
      true, false, true, true, true, true, true);

  static final Theme CELADON = new Theme(
      "celadon", "青瓷小筑", "东方雅集 · 天青雾面",
      0xffE5F1EE, 0xffF7F9F8, 0xffFFFFFF, 0xffDDF0EB, 0xffFFFFFF, 0xffD7E6E2, 0xffE1ECE9,
      0xff182B28, 0xff2C413E, 0xff6E8581,
      0xff1D6F63, 0xffDCF0EC, 0xffFFFFFF,
      0xffE08B2C, 0xffFDF0DB, 0xff9A5610, 0xffC83D26,
      0xffDCEBE7, 0xff6D998F, 0xffD7E6E2,
      false, true, true, true, true, true, true);

  static final Theme CLASSIC = new Theme(
      "classic", "清雅食光", "经典原版 · 鼠尾草深绿",
      0xffF8F7F4, 0xffF8F7F4, 0xffFFFFFF, 0xffDCE5D3, 0xffFFFFFF, 0xffE7E6E3, 0xffE4E3DF,
      0xff202723, 0xff343935, 0xff858B85,
      0xff286047, 0xffE4EFDF, 0xffFFFFFF,
      0xffE87520, 0xffFFEAD2, 0xffA24B15, 0xffC83D26,
      0xffE8EDDD, 0xff859E7F, 0xffE5E6DF,
      false, false, false, false, false, false, false);

  static final Theme[] ALL = {WARM, MIDNIGHT, CELADON, CLASSIC};

  static Theme byId(String id) {
    for (Theme t : ALL) if (t.id.equals(id)) return t;
    return WARM;
  }

  static Theme load(Context c) {
    depthLevel = loadDepth(c);
    return byId(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, WARM.id));
  }
  static int clampDepth(int level) { return level < 0 ? 0 : Math.min(2, level); }
  static int loadDepth(Context c) { return clampDepth(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(DEPTH_KEY, 2)); }
  static void saveDepth(Context c, int level) {
    depthLevel = clampDepth(level);
    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(DEPTH_KEY, depthLevel).apply();
  }
  void save(Context c) { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id).apply(); }
  static int withAlpha(int color, int alpha) { return (color & 0x00ffffff) | ((alpha & 0xff) << 24); }
  static int mix(int a, int b, float t) {
    return (Math.round(((a >>> 24) & 255) + (((b >>> 24) & 255) - ((a >>> 24) & 255)) * t) << 24)
        | (Math.round(((a >>> 16) & 255) + (((b >>> 16) & 255) - ((a >>> 16) & 255)) * t) << 16)
        | (Math.round(((a >>> 8) & 255) + (((b >>> 8) & 255) - ((a >>> 8) & 255)) * t) << 8)
        | Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
  }
  private int shadowBase() { return dark ? 0xff000000 : "warm".equals(id) ? 0xff6E4528 : "celadon".equals(id) ? 0xff1D524A : 0xff2C4034; }
  private float elevFactor() { return depthLevel == 0 ? 0.45f : depthLevel == 1 ? 1.0f : 1.45f; }
  void applyShadow(View v, float elevPx) {
    float scaled = elevPx <= 0 ? 0 : elevPx * elevFactor();
    v.setElevation(scaled);
    if (Build.VERSION.SDK_INT >= 28 && scaled > 0) {
      int base = shadowBase();
      v.setOutlineAmbientShadowColor(withAlpha(base, dark ? (depthLevel == 0 ? 0x30 : depthLevel == 1 ? 0x58 : 0x82) : (depthLevel == 0 ? 0x10 : depthLevel == 1 ? 0x26 : 0x3E)));
      v.setOutlineSpotShadowColor(withAlpha(base, dark ? (depthLevel == 0 ? 0x44 : depthLevel == 1 ? 0x78 : 0xB0) : (depthLevel == 0 ? 0x18 : depthLevel == 1 ? 0x38 : 0x58)));
    }
  }
  void applyAccentShadow(View v, float elevPx) {
    float scaled = elevPx <= 0 ? 0 : elevPx * elevFactor();
    v.setElevation(scaled);
    if (Build.VERSION.SDK_INT >= 28 && scaled > 0) {
      int glow = mix(accent, dark ? Color.BLACK : shadowBase(), 0.25f);
      v.setOutlineAmbientShadowColor(withAlpha(glow, depthLevel == 0 ? 0x12 : depthLevel == 1 ? 0x28 : 0x40));
      v.setOutlineSpotShadowColor(withAlpha(glow, depthLevel == 0 ? 0x24 : depthLevel == 1 ? 0x4C : 0x76));
    }
  }
  private GradientDrawable gradShape(int[] colors, float[] radii, int strokeColor, int strokePx) {
    GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors);
    g.setCornerRadii(radii);
    if (strokePx > 0) g.setStroke(strokePx, strokeColor);
    return g;
  }
  private static float[] allR(float r) { return new float[] {r, r, r, r, r, r, r, r}; }
  // L1 暖釉顶盖：顶部直边无缝贴合状态栏，底部圆角浮出并带底托描边。
  Drawable canopyDrawable(float br) {
    float[] radii = {0, 0, 0, 0, br, br, br, br};
    int[] cols = dark ? new int[] {0xff1E222A, 0xff161920} : "warm".equals(id) ? new int[] {0xffFFFBF5, 0xffF7EEE2}
        : "celadon".equals(id) ? new int[] {0xffF5FBF9, 0xffE6F2EE} : new int[] {0xffFFFFFF, 0xffF4F4EF};
    if (depthLevel == 0) return gradShape(cols, radii, withAlpha(border, dark ? 0x90 : 0x60), 1);
    int lip = dark ? mix(bg, Color.BLACK, 0.5f) : mix(border, shadowBase(), 0.14f);
    LayerDrawable ld = new LayerDrawable(new Drawable[] {
        gradShape(new int[] {lip, lip}, radii, 0, 0),
        gradShape(cols, radii, withAlpha(dark ? Color.WHITE : border, dark ? 0x1A : 0x66), 1)});
    ld.setLayerInset(1, 0, 0, 0, depthLevel == 2 ? 3 : 2);
    ld.setPadding(0, 0, 0, 0);
    return ld;
  }
  // L0 内凹槽：底色略深，顶部暗边底部亮边模拟内陷滑槽。
  Drawable recessedDrawable(float r) {
    int slot = dark ? 0xff0B0D11 : mix(bgBottom, shadowBase(), 0.085f);
    if (depthLevel == 0) return shape(slot, r, withAlpha(border, 0x80), 1);
    int top = dark ? withAlpha(Color.BLACK, 0x80) : withAlpha(shadowBase(), depthLevel == 2 ? 0x26 : 0x18);
    int bot = dark ? withAlpha(Color.WHITE, 0x16) : withAlpha(Color.WHITE, depthLevel == 2 ? 0xC8 : 0x90);
    LayerDrawable ld = new LayerDrawable(new Drawable[] {gradShape(new int[] {top, bot}, allR(r), 0, 0), shape(slot, Math.max(0, r - 1), 0, 0)});
    ld.setLayerInset(1, 1, depthLevel == 2 ? 3 : 2, 1, 1);
    ld.setPadding(0, 0, 0, 0);
    return ld;
  }
  // L2 抬升纸卡：微厚不透明底托边（保证硬件 Outline alpha=1.0）+ 垂直微渐变面 + 顶部高光边。
  Drawable tactileCardDrawable(float r, int strokePx, float elevPx) {
    if (depthLevel == 0) return shape(surface, r, border, !dark && elevPx > 0 ? 0 : strokePx);
    float[] rs = allR(r);
    int lip = dark ? mix(bgBottom, Color.BLACK, 0.5f) : mix(border, shadowBase(), depthLevel == 2 ? 0.20f : 0.10f);
    int rim = dark ? withAlpha(Color.WHITE, depthLevel == 2 ? 0x24 : 0x14) : withAlpha(Color.WHITE, depthLevel == 2 ? 0xEE : 0xB8);
    int[] face = dark ? new int[] {mix(surface, Color.WHITE, depthLevel == 2 ? 0.045f : 0.025f), surface}
        : new int[] {surface, mix(surface, bg, depthLevel == 2 ? 0.24f : 0.12f)};
    int bot = depthLevel == 2 ? 3 : 2;
    LayerDrawable ld = new LayerDrawable(new Drawable[] {
        gradShape(new int[] {lip, lip}, rs, 0, 0),
        gradShape(new int[] {rim, withAlpha(border, dark ? 0x50 : 0x30)}, rs, 0, 0),
        gradShape(face, rs, 0, 0)});
    ld.setLayerInset(1, 0, 0, 0, bot);
    ld.setLayerInset(2, strokePx > 0 ? 1 : 0, Math.max(1, strokePx), strokePx > 0 ? 1 : 0, bot + 1);
    ld.setPadding(0, 0, 0, 0);
    return ld;
  }
  // L3 立体主按钮：不透明高光底层（保证彩色光晕投影生效）+ 上亮下沉渐变面 + 点击水波纹。
  Drawable tactileRipple(int fill, float r) {
    int press = dark ? 0x34ffffff : withAlpha(Color.WHITE, 0x30);
    Drawable content;
    if (depthLevel == 0) content = shape(fill, r, 0, 0);
    else {
      float[] rs = allR(r);
      int hi = mix(fill, Color.WHITE, depthLevel == 2 ? 0.34f : 0.22f);
      int[] cols = {mix(fill, Color.WHITE, depthLevel == 2 ? 0.18f : 0.11f), mix(fill, dark ? Color.BLACK : shadowBase(), depthLevel == 2 ? 0.12f : 0.07f)};
      LayerDrawable ld = new LayerDrawable(new Drawable[] {
          gradShape(new int[] {hi, cols[1]}, rs, 0, 0),
          gradShape(cols, rs, 0, 0)});
      ld.setLayerInset(1, 0, depthLevel == 2 ? 2 : 1, 0, 0);
      ld.setPadding(0, 0, 0, 0);
      content = ld;
    }
    return new RippleDrawable(ColorStateList.valueOf(press), content, shape(Color.WHITE, r, 0, 0));
  }
  Drawable heroCardDrawable(float r) {
    int[] cols = dark ? new int[] {0xff2D231A, 0xff241C15} : "warm".equals(id) ? new int[] {0xffFFF2E2, 0xffFDE5C9}
        : "celadon".equals(id) ? new int[] {0xffEAF6F2, 0xffDAEEE8} : new int[] {0xffF2F6EE, 0xffE7EEE1};
    int stroke = withAlpha(warm, dark ? 0x55 : 0x38);
    float[] rs = allR(r);
    if (depthLevel == 0) return gradShape(cols, rs, stroke, 1);
    int lip = dark ? mix(cols[1], Color.BLACK, 0.45f) : mix(cols[1], warm, depthLevel == 2 ? 0.18f : 0.10f);
    LayerDrawable ld = new LayerDrawable(new Drawable[] {gradShape(new int[] {lip, lip}, rs, 0, 0), gradShape(cols, rs, stroke, 1)});
    ld.setLayerInset(1, 0, 0, 0, depthLevel == 2 ? 2 : 1);
    ld.setPadding(0, 0, 0, 0);
    return ld;
  }

  int translucentBg() {
    return withAlpha(bg, 0xed);
  }

  int dialogTheme() {
    return dark
        ? android.R.style.Theme_Material_Dialog_Alert
        : android.R.style.Theme_Material_Light_Dialog_Alert;
  }

  AlertDialog.Builder dialog(Context c) {
    return new AlertDialog.Builder(c, dialogTheme());
  }

  Context wrap(Context c) {
    return new ContextThemeWrapper(
        c, dark ? android.R.style.Theme_Material : android.R.style.Theme_Material_Light);
  }

  PopupMenu popup(Context c, View anchor) {
    return new PopupMenu(wrap(c), anchor);
  }

  void applyWindow(Window w) {
    w.setStatusBarColor(bg);
    w.setNavigationBarColor(floatingNav ? bgBottom : navBg);
    View decor = w.getDecorView();
    int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    int flags = decor.getSystemUiVisibility();
    decor.setSystemUiVisibility(dark ? (flags & ~light) : (flags | light));
  }

  Drawable backgroundDrawable() {
    if (bg != bgBottom) {
      return new GradientDrawable(
          GradientDrawable.Orientation.TOP_BOTTOM, new int[] {bg, bgBottom});
    }
    return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {bg, bg});
  }

  void applyBackground(View v) {
    if (bg != bgBottom) v.setBackground(backgroundDrawable());
    else v.setBackgroundColor(bg);
  }

  GradientDrawable shape(int color, float radiusPx, int strokeColor, int strokePx) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(radiusPx);
    if (strokePx > 0) g.setStroke(strokePx, strokeColor);
    return g;
  }

  Drawable ripple(int fillColor, float radiusPx, int strokeColor, int strokePx) {
    int press = dark ? 0x30ffffff : withAlpha(ink, 0x16);
    Drawable content = shape(fillColor, radiusPx, strokeColor, strokePx);
    Drawable mask = shape(Color.WHITE, radiusPx, 0, 0);
    return new RippleDrawable(ColorStateList.valueOf(press), content, mask);
  }

  void applyCard(View v, float radiusPx, int strokePx, float elevationPx) {
    if (framedCard || depthLevel > 0) {
      v.setBackground(tactileCardDrawable(radiusPx, strokePx, elevationPx));
      applyShadow(v, elevationPx);
    } else {
      v.setBackground(shape(surface, radiusPx, 0, 0));
      v.setElevation(0);
    }
  }

  Typeface titleTypeface() {
    return serifTitle ? Typeface.create(Typeface.SERIF, Typeface.BOLD) : Typeface.DEFAULT_BOLD;
  }

  // 0 肉蛋 / 1 蔬菜 / 2 水产 / 3 调料 / 4 其他；返回 {底色, 前景色}
  int[] categoryColors(int group) {
    int[][] light = {{0xffFCE6E2, 0xffB53D2A}, {0xffE3F1E5, 0xff2A6B3F},
        {0xffE0EEF7, 0xff1F5E87}, {0xffFBF0DA, 0xff9A5B10}, {0xffEEECE8, 0xff5A5550}};
    int[][] night = {{0xff3A2220, 0xffF2A194}, {0xff1E3326, 0xff8FD1A6},
        {0xff1D2E3B, 0xff89C4EB}, {0xff382D1C, 0xffF0BE73}, {0xff2B2E36, 0xffB8BCC6}};
    return (dark ? night : light)[(group >= 0 && group < 5) ? group : 4];
  }
}
