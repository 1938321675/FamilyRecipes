package cn.family.cookbook;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.Window;
import android.widget.PopupMenu;

final class Theme {
  private static final String PREFS = "app_settings", KEY = "theme";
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
      0xffFAF7F2, 0xffF5F0E8, 0xffFFFFFF, 0xffF3ECE2, 0xffFFFDFB, 0xffE6DDD2, 0xffECE5DC,
      0xff302922, 0xff443A31, 0xff786C62,
      0xffC34930, 0xffFBE8E1, 0xffFFFFFF,
      0xffCC6D22, 0xffFCECD9, 0xff94480E, 0xffC63D27,
      0xffF2EAE0, 0xffBFA995, 0xffEAE2D7,
      false, true, true, true, true, true, true);

  static final Theme MIDNIGHT = new Theme(
      "midnight", "深夜食堂", "暗夜私厨 · 护眼琥珀金",
      0xff15171C, 0xff101115, 0xff1D2027, 0xff28231E, 0xff22252D, 0xff2D313B, 0xff2A2E37,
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
    return byId(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, WARM.id));
  }

  void save(Context c) {
    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id).apply();
  }

  static int withAlpha(int color, int alpha) {
    return (color & 0x00ffffff) | ((alpha & 0xff) << 24);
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
    if (framedCard) {
      // 亮色带弱影的卡片去掉多余硬描边；暗色与无影扁平行保留细边维持边界可读。
      v.setBackground(shape(surface, radiusPx, border, !dark && elevationPx > 0 ? 0 : strokePx));
      v.setElevation(elevationPx);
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
