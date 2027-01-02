package cn.family.cookbook;

import cn.family.cookbook.CookPlan.Step;
import android.app.*;
import android.content.*;
import android.content.ClipboardManager;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.view.animation.TranslateAnimation;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import java.util.regex.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public class Main extends Activity {
  Theme theme;
  Updater updater;
  final ArrayList<Recipe> book = new ArrayList<>();
  final ExecutorService worker = Executors.newSingleThreadExecutor();
  final ExecutorService photoPool = Executors.newFixedThreadPool(2);
  final Handler uiHandler = new Handler(Looper.getMainLooper());
  final android.util.LruCache<String, Bitmap> thumbs = createThumbCache();
  static volatile boolean inForeground;
  RecipeStore store;
  CookAssistant activeCook;
  private boolean enteringCook, skipNextAnim;
  private Runnable homeReloadUi, homeMealRefresh;
  private int viewerToken, navTab = -1, showTab = -1;

  void markBookDirty() { if (store != null) store.markFullReload(); }
  void onRecipeChanged(Recipe r) { if (r != null) { if (Looper.myLooper() != Looper.getMainLooper()) runOnUiThread(() -> onRecipeChanged(r)); else if (store != null) store.upsert(r, book); } }
  void onRecipeRemoved(String id) { if (id != null) { if (Looper.myLooper() != Looper.getMainLooper()) runOnUiThread(() -> onRecipeRemoved(id)); else if (store != null) store.remove(id, book); } }
  LinearLayout enterCook(CookAssistant ca, java.util.function.Supplier<LinearLayout> build) {
    if (activeCook != null && activeCook != ca) activeCook.release();
    activeCook = ca; enteringCook = true;
    try { return build.get(); } finally { enteringCook = false; }
  }

  private static android.util.LruCache<String, Bitmap> createThumbCache() {
    int sizeKb = Math.max(4 * 1024, Math.min(24 * 1024, (int) (Runtime.getRuntime().maxMemory() / 1024 / 8)));
    return new android.util.LruCache<String, Bitmap>(sizeKb) {
      @Override protected int sizeOf(String key, Bitmap value) {
        return Math.max(1, value.getAllocationByteCount() / 1024);
      }
    };
  }
  File root;
  LinearLayout page;
  Runnable back;
  String query = "", homeType = "全部", homeTag = "", homeTipType = "全部", homeSource = "全部来源";
  int homeSort, heroIndex, importMode, homeScrollPos, homeScrollTop, homeFridgeMode;
  boolean favorites, busy, homeTips, homeFridge;
  volatile boolean simple;
  TextView todayBadge;
  Recipe draft, importPreview, exporting;
  LinearLayout backupListBox;
  Runnable refreshBackupUi;
  static final Uri DOWNLOADS_URI = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload");
  static final String BACKUP_PREFS = "backup_history", BACKUP_DIR = "家常菜谱",
      CLOUD_PREFS = "learning_cloud",
      KEY_LAST_BACKUP_AT = "last_full_backup_at", KEY_LAST_BACKUP_COUNT = "last_full_backup_count",
      KEY_BACKUP_SNOOZE = "backup_remind_snooze_until";
  private String cloudToken;
  private volatile String authToken, authAccount;
  private volatile GitHubAuth.DeviceCode pendingAuth;
  private volatile java.util.concurrent.atomic.AtomicBoolean authCancel;
  private volatile java.net.HttpURLConnection authConn;
  private AlertDialog authDialog;
  private boolean inLearningCenter;
  private java.util.concurrent.atomic.AtomicBoolean cloudCancel;
  EditText name, body, tag;
  LinearLayout pics, pictureBar;
  Runnable openEditorPhotos, syncEditorPhotos;
  private FrameLayout rootHost;
  private Object backCallback;
  private volatile File pendingBackupCache;
  private static final String DRAFT_PREFS = "editor_draft", KEY_DRAFT = "snapshot";
  private Runnable saveDraftSnapshot;
  private boolean draftChecked;
  final ArrayDeque<ArrayList<String>> imageHistory = new ArrayDeque<>();
  final Set<String> selectedImages = new HashSet<>();

  int dp(int n) { return UiKit.dp(this, n); }
  void pad(View v, int x, int y) { UiKit.pad(v, x, y); }
  void bg(View v, int color, int r) { UiKit.bg(v, color, r); }
  LinearLayout box(LinearLayout p, boolean horizontal) { return UiKit.box(this, p, horizontal); }
  void gap(LinearLayout p, int n) { UiKit.gap(p, n); }
  void grow(View v) { UiKit.grow(v); }
  TextView label(LinearLayout p, String s, int size, int color) { return UiKit.label(p, s, size, color); }
  TextView action(LinearLayout p, String s, boolean primary, Runnable r) { return UiKit.action(theme, p, s, primary, r); }
  void pair(LinearLayout p, String a, Runnable f, String b, Runnable g) { UiKit.pair(theme, p, a, f, b, g); }
  EditText input(LinearLayout p, String hint, String value, boolean multi) { return UiKit.input(theme, p, hint, value, multi); }

  void say(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  void screen(Runnable prev) {
    navTab = -1;
    ScrollView scroll = new ScrollView(this);
    page = box(null, false);
    scroll.addView(page);
    pad(page, 17, 22);
    show(scroll, prev);
    page.setFocusableInTouchMode(true);
    page.requestFocus();
  }

  void show(View content, Runnable prev) {
    clipboardPage = false;
    inLearningCenter = false;
    homeReloadUi = null;
    if (!enteringCook && activeCook != null) { activeCook.release(); activeCook = null; }
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    backupListBox = null;
    refreshBackupUi = null;
    openEditorPhotos = null;
    syncEditorPhotos = null;
    saveDraftSnapshot = null;
    back = prev;
    if (rootHost == null) {
      rootHost = new FrameLayout(this);
      UiKit.applyInsets(rootHost);
      setContentView(rootHost);
    }
    ViewGroup decorContent = findViewById(android.R.id.content);
    if (decorContent != null) {
      for (int i = decorContent.getChildCount() - 1; i >= 0; i--) {
        View child = decorContent.getChildAt(i);
        if (child != rootHost) decorContent.removeViewAt(i);
      }
    }
    boolean hadChild = rootHost.getChildCount() > 0;
    int prevTab = showTab;
    showTab = navTab;
    theme.applyBackground(rootHost);
    content.setBackground(null);
    if (content.getParent() instanceof ViewGroup) ((ViewGroup) content.getParent()).removeView(content);
    rootHost.removeAllViews();
    rootHost.addView(content, new FrameLayout.LayoutParams(-1, -1));
    if (!skipNextAnim && hadChild && (prevTab != showTab || showTab == -1)) {
      float dx = prevTab >= 0 && showTab >= 0 ? dp(showTab > prevTab ? 14 : -14) : dp(showTab == -1 ? 12 : -10);
      content.setAlpha(0.48f);
      content.setTranslationX(dx);
      content.animate().alpha(1f).translationX(0f).setDuration(170)
          .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }
    skipNextAnim = false;
    UiKit.applyCachedInsets(rootHost);
    rootHost.requestApplyInsets();
  }

  void bar(String s, Runnable r) {
    LinearLayout l = box(page, true);
    action(l, "‹ 返回", false, r);
    label(l, "   " + s, 19, theme.ink).setTypeface(theme.titleTypeface());
    gap(page, 18);
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent e) {
    if (activeCook != null && activeCook.handleVolumeKey(e)) return true;
    return super.dispatchKeyEvent(e);
  }

  private void handleBack() {
    if (busy) {
      say("正在处理，请稍候");
      return;
    }
    if (back != null) back.run();
    else finish();
  }

  @Override
  public void onBackPressed() {
    handleBack();
  }

  private boolean clipboardPending, clipboardPage, guidePending;
  private AlertDialog clipboardDialog;

  boolean canPromptUpdate() {
    return clipboardPage && !clipboardPending && !busy && hasWindowFocus()
        && (clipboardDialog == null || !clipboardDialog.isShowing());
  }

  @Override protected void onRestart() {
    super.onRestart();
    clipboardPending = true;
  }

  @Override protected void onResume() {
    super.onResume();
    inForeground = true;
    checkClipboard();
    updater.resume();
    CookAssistant.onActivityResume();
  }

  @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handleTimerIntent(intent); }

  @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
    super.onRequestPermissionsResult(req, perms, grants);
    if (req == CookTimerReceiver.REQ_NOTIFY && grants.length > 0 && grants[0] != android.content.pm.PackageManager.PERMISSION_GRANTED
        && Build.VERSION.SDK_INT >= 33 && !shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS"))
      CookAssistant.onNotifyPermissionDenied();
  }

  @Override protected void onPause() {
    if (draft != null && saveDraftSnapshot != null) saveDraftSnapshot.run();
    clipboardPending = false;
    inForeground = false;
    updater.pause();
    super.onPause();
  }

  @Override protected void onSaveInstanceState(Bundle outState) {
    super.onSaveInstanceState(outState);
    if (draft != null && saveDraftSnapshot != null) saveDraftSnapshot.run();
  }

  @Override public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    if (focused) {
      checkClipboard();
      updater.promptPending();
    }
  }

  private void checkClipboard() {
    if (!clipboardPending || !inForeground || !hasWindowFocus()) return;
    clipboardPending = false;
    boolean showGuide = guidePending;
    guidePending = false;
    if (!clipboardPage || busy || isFinishing() || isDestroyed()) return;
    readClipboard();
    // 导入已切页，或已收录提示正在显示时，留到下次普通启动。
    if (showGuide && canPromptUpdate()) startGuide(false);
  }

  private void readClipboard() {
    SharedPreferences prefs = getPreferences(MODE_PRIVATE);
    if (!prefs.getBoolean("auto_clipboard", false)) return;
    String link, shareToken = "";
    try {
      ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
      ClipData clip = cm.getPrimaryClip();
      if (clip == null || clip.getItemCount() == 0) return;
      CharSequence text = clip.getItemAt(0).getText();
      if (text == null) return;
      String raw = text.toString();
      shareToken = extractShareToken(raw);
      link = shareToken.isEmpty() ? Import.clipboardLink(raw) : "";
    } catch (RuntimeException ignored) {
      return;
    }
    if (!shareToken.isEmpty()) {
      String key = UUID.nameUUIDFromBytes(shareToken.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
      if (key.equals(prefs.getString("last_clipboard_key", ""))) return;
      prefs.edit().putString("last_clipboard_key", key).apply();
      promptImportShare(shareToken);
      return;
    }
    if (link.isEmpty()) return;
    // 开始解析前只记最后一个链接的指纹，取消后切回也不再弹出。
    String key = UUID.nameUUIDFromBytes(link.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    if (key.equals(prefs.getString("last_clipboard_key", ""))) return;
    prefs.edit().putString("last_clipboard_key", key).apply();
    for (Recipe old : book) if ((!simple || !old.isTip()) && link.equals(old.url)) {
      collectedLink(old);
      return;
    }
    receive(link, simple ? 1 : 0, true);
  }

  private void collectedLink(Recipe old) {
    clipboardDialog = theme.dialog(this).setTitle("已收录同一来源").setMessage(old.name())
        .setOnDismissListener(d -> clipboardDialog = null)
        .setNegativeButton("关闭", null)
        .setPositiveButton(old.isTip() ? "查看技巧" : "查看菜谱", (d, w) -> detail(old)).show();
  }

  @Override
  public void onDestroy() {
    UiKit.unregisterBack(this, backCallback);
    backCallback = null;
    clearBackupCache(pendingBackupCache);
    cloudToken = null; authToken = null;
    if (cloudCancel != null) cloudCancel.set(true);
    cancelDeviceAuth(false);
    if (updater != null) updater.cancel();
    if (activeCook != null) { activeCook.release(); activeCook = null; }
    LocalTts.releaseEngine();
    if (store != null) store.shutdown();
    worker.shutdownNow();
    photoPool.shutdownNow();
    if (importPreview != null && (isFinishing() || importPreview != draft || !hasEditorDraft()))
      importPreview.clean(true);
    super.onDestroy();
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    theme = Theme.load(this);
    rootHost = new FrameLayout(this);
    UiKit.applyInsets(rootHost);
    setContentView(rootHost);
    UiKit.applyWindow(getWindow(), theme);
    backCallback = UiKit.registerBack(this, this::handleBack);
    root = new File(getFilesDir(), "book");
    SharedPreferences prefs = getPreferences(MODE_PRIVATE);
    if (!prefs.contains("simple_mode")) {
      // 旧版首次启动就创建 book 目录，即使尚未收录菜谱也能识别。
      boolean fresh = !root.exists() && prefs.getAll().isEmpty();
      if (fresh) try {
        android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
        fresh = info.firstInstallTime == info.lastUpdateTime;
      } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
      prefs.edit().putBoolean("simple_mode", fresh).apply();
    }
    simple = prefs.getBoolean("simple_mode", false);
    root.mkdirs();
    store = new RecipeStore(root, getAssets());
    updater = new Updater(this);
    updater.cleanCache(null);
    worker.execute(() -> {
      try { Backup.cleanStaleCache(getCacheDir()); } catch (Exception ignored) {}
      try { CookAssistant.pruneExpiredPrefs(this); } catch (Exception ignored) {}
      try { loadFoodModel(); } catch (Exception ignored) {}
      try { loadOfficialModel(); } catch (Exception ignored) {}
      GitHubAuth.AuthResult a = GitHubAuth.loadEncrypted(this);
      if (a != null) { authToken = a.token; authAccount = a.login; }
    });
    home();
    Intent i = getIntent();
    if (i == null) return;
    String action = i.getAction(), type = i.getType();
    if (CookTimerReceiver.ACTION_OPEN_TIMER.equals(action)) { draftChecked = true; if (state == null) handleTimerIntent(i); return; }
    if (Intent.ACTION_MAIN.equals(action)) {
      guidePending = Guide.pending(this);
      clipboardPending = state == null || guidePending;
      return;
    }
    if (state != null) return;
    draftChecked = true;
    if (Intent.ACTION_SEND.equals(action)) {
      if ("text/plain".equals(type)) {
        CharSequence v = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (v != null) receive(v.toString());
      } else if (type != null && type.startsWith("image/")) {
        openEditor(newRecipe(), "", null, false);
        attach(i);
      } else if (isBackupMime(type)) {
        Uri u = sendUri(i);
        if (u != null) runScan(u);
      }
    } else if (Intent.ACTION_SEND_MULTIPLE.equals(action) && type != null && type.startsWith("image/")) {
      openEditor(newRecipe(), "", null, false);
      attach(i);
    } else if (Intent.ACTION_VIEW.equals(action)) {
      Uri u = i.getData();
      if (u != null && "content".equals(u.getScheme())) runScan(u);
    }
  }

  private boolean isBackupMime(String type) {
    return type == null || "application/zip".equals(type)
        || "application/x-zip-compressed".equals(type) || "application/octet-stream".equals(type);
  }

  private Uri sendUri(Intent i) {
    Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
    if (u == null && i.getClipData() != null && i.getClipData().getItemCount() > 0)
      u = i.getClipData().getItemAt(0).getUri();
    if (u == null) u = i.getData();
    return u != null && "content".equals(u.getScheme()) ? u : null;
  }

  Recipe newRecipe() {
    return new Recipe(new File(root, UUID.randomUUID().toString()));
  }

  private View drawing(int type, int color) { return UiKit.drawing(this, theme, type, color); }

  private void updateTodayBadge() {
    if (todayBadge == null) return;
    int n = totalPickedCount();
    todayBadge.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
    todayBadge.setText(n > 99 ? "99+" : String.valueOf(n));
  }

  private String greeting() {
    if (!theme.heroCard) return "今晚吃点什么";
    int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
    return h >= 5 && h <= 10 ? "早安" : h >= 11 && h <= 13 ? "午间"
        : h >= 14 && h <= 16 ? "下午好" : h >= 17 && h <= 21 ? "今晚吃什么"
        : "夜深了";
  }

  private void noClip(ViewGroup v) { UiKit.noClip(v); }

  LinearLayout kitchen(int active, String title, Runnable prev) {
    return kitchen(active, title, prev, null);
  }

  private LinearLayout kitchen(int active, String title, Runnable prev, Guide guide) {
    todayBadge = null;
    LinearLayout layout = box(null, false);
    noClip(layout);
    page = box(null, false);
    LinearLayout.LayoutParams content = new LinearLayout.LayoutParams(-1, 0, 1);
    boolean cooking = active == 3 && (anyPicked() || (simple && enteringCook));
    boolean compactTab = !cooking;
    int side = cooking ? 16 : compactTab ? 11 : active == 1 ? 14 : 11;
    LinearLayout head;
    boolean hasCanopy = active == 0 || ((active == 1 || active == 2) && !simple);
    if (hasCanopy) {
      LinearLayout canopy = box(layout, false);
      canopy.setTag(UiKit.CANOPY_TAG);
      canopy.setBackground(theme.canopyDrawable(dp(22)));
      theme.applyShadow(canopy, dp(4));
      canopy.setPadding(dp(side), dp(4), dp(side), dp(6));
      noClip(canopy);
      head = box(canopy, true);
      layout.addView(page, content);
      page.setPadding(dp(side), dp(2), dp(side), 0);
    } else {
      layout.addView(page, content);
      page.setPadding(dp(side), dp(cooking || compactTab ? 4 : 8), dp(side), 0);
      head = box(page, true);
    }
    if (!cooking) {
      pad(head, 4, 0);
      if (!(active == 0 && !simple)) {
        boolean compactHome = active == 0;
        int maxSp = compactTab ? Theme.PAGE_SP : 28;
        TextView heading = label(head, title, maxSp, theme.ink);
        heading.setTypeface(compactTab ? mediumTitle() : theme.titleTypeface());
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        if (!compactHome) heading.setAutoSizeTextTypeUniformWithConfiguration(15, maxSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        heading.setMinHeight(dp(44));
        heading.setPadding(compactTab ? dp(6) : 0, 0, dp(6), 0);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        if (compactHome) {
          heading.setPadding(dp(2), 0, dp(4), 0);
          heading.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        } else {
          grow(heading);
        }
      }
      if (!hasCanopy) gap(page, compactTab ? 2 : 6);
      if (!theme.floatingNav) UiKit.line(layout, theme.divider);
      LinearLayout nav = box(null, true);
      if (theme.floatingNav) {
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(-1, -2);
        navLp.setMargins(dp(12), dp(4), dp(12), dp(8));
        layout.addView(nav, navLp);
        nav.setBackground(theme.tactileCardDrawable(dp(22), dp(1), dp(4)));
        theme.applyShadow(nav, dp(5));
        pad(nav, 6, 3);
      } else {
        layout.addView(nav, -1, -2);
        nav.setBackgroundColor(theme.navBg);
        applySoftShadow(nav, 2);
        pad(nav, 4, 2);
      }
      String[] names = {"菜谱", "今日", "买菜", "做菜"};
      for (int i = 0; i < names.length; i++) {
        if (simple && i == 1) continue;
        final int tab = i;
        boolean on = tab == active;
        LinearLayout link = box(nav, false);
        if (guide != null) {
          link.setTag(tab);
          if (tab > 0) guide.targets[tab + 3] = link;
        }
        grow(link);
        link.setGravity(Gravity.CENTER);
        link.setMinimumHeight(dp(48));
        pad(link, 0, 4);
        link.setBackground(theme.ripple(Color.TRANSPARENT, dp(16), 0, 0));
        link.setSelected(on);
        if (!on) link.setOnClickListener(v -> navigate(tab));
        View icon = drawing(tab, on ? theme.accent : theme.muted);
        if (theme.floatingNav && tab == 1) {
          FrameLayout slot = new FrameLayout(this);
          slot.addView(icon, new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER));
          todayBadge = new TextView(this);
          todayBadge.setTextSize(10); todayBadge.setTextColor(Color.WHITE);
          todayBadge.setTypeface(Typeface.DEFAULT_BOLD); todayBadge.setGravity(Gravity.CENTER);
          todayBadge.setMinWidth(dp(16)); todayBadge.setPadding(dp(4), 0, dp(4), 0);
          bg(todayBadge, theme.warm, 8);
          slot.addView(todayBadge, new FrameLayout.LayoutParams(-2, dp(16), Gravity.TOP | Gravity.END));
          link.addView(slot, dp(44), dp(24));
          updateTodayBadge();
        } else link.addView(icon, dp(23), dp(23));
        TextView text = label(link, names[tab], 12, on ? theme.accent : theme.muted);
        text.setGravity(Gravity.CENTER);
        if (on) text.setTypeface(Typeface.DEFAULT_BOLD);
        View dot = new View(this);
        bg(dot, on ? theme.accent : Color.TRANSPARENT, 2);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(12), dp(2));
        dlp.topMargin = dp(2);
        link.addView(dot, dlp);
      }
    }
    skipNextAnim = guide != null;
    navTab = active;
    show(layout, prev);
    layout.setFocusableInTouchMode(true);
    layout.requestFocus();
    return head;
  }

  private void tabStyle(TextView v, boolean on) { UiKit.tabStyle(theme, v, on); }

  void typeBar(LinearLayout parent, String first, String selected, java.util.function.Consumer<String> change) {
    UiKit.typeBar(theme, parent, Recipe.TYPES, first, selected, change);
  }

  void typeBar(LinearLayout parent, List<String> base, String first, String selected, java.util.function.Consumer<String> change) {
    UiKit.typeBar(theme, parent, base, first, selected, change);
  }

  private View glyph(LinearLayout row, int type, int color, int size, String desc) {
    return UiKit.glyph(theme, row, type, color, size, desc);
  }

  private int finishedPhoto(Recipe r) {
    for (int i = 0; i < r.images.size(); i++) {
      String text = r.readings.get(r.images.get(i));
      if (text != null && text.length() < 40 && text.contains("成品")) return i;
    }
    return 0;
  }

  // 仅选展示封面，不改变子菜的原图、正文或收藏键。
  private int childCover(Recipe r, String name, String index, List<String[]> dishes) {
    int original = Integer.parseInt(index);
    if (original >= 0 && original < r.images.size()) return original;
    if (r.images.isEmpty()) return -1;
    String title = name.replaceAll("[\\s　]+", "");
    if (title.length() >= 2 && !r.readings.isEmpty()) {
      // 优先检查内页；同一页列出多道菜时，不能当作某一道菜的独立图。
      for (int i = 1; i <= r.images.size(); i++) {
        int image = i % r.images.size();
        String text = r.readings.get(r.images.get(image));
        if (text == null) continue;
        String page = text.replaceAll("[\\s　]+", "");
        if (!page.contains(title)) continue;
        if (dishes == null) dishes = r.children();
        boolean multiple = false;
        for (String[] dish : dishes) {
          String other = dish[0].replaceAll("[\\s　]+", "");
          if (other.isEmpty() || title.equals(other)) continue;
          String rest = title.contains(other) ? page.replace(title, " ") : page;
          if (rest.contains(other)) {
            multiple = true;
            break;
          }
        }
        if (!multiple) return image;
      }
    }
    return finishedPhoto(r);
  }

  private FrameLayout photo(LinearLayout row, Recipe r, int index, int width, int height, int radius) {
    cover(row, r, index, width == -1);
    FrameLayout frame = (FrameLayout) row.getChildAt(row.getChildCount() - 1);
    frame.setLayoutParams(new LinearLayout.LayoutParams(width == -1 ? -1 : dp(width), dp(height)));
    bg(frame, theme.accentSoft, radius);
    return frame;
  }

  private Typeface mediumTitle() {
    Typeface base = theme.serifTitle ? Typeface.SERIF : Typeface.SANS_SERIF;
    return Build.VERSION.SDK_INT >= 28 ? Typeface.create(base, 600, false)
        : Typeface.create(theme.serifTitle ? "serif" : "sans-serif-medium", Typeface.NORMAL);
  }

  private int softFill() { return Theme.withAlpha(theme.dark ? Color.WHITE : theme.ink, theme.dark ? 0x10 : 0x09); }

  private void applySoftShadow(View v, int elevDp) {
    theme.applyShadow(v, dp(elevDp));
  }

  private void applySoftCard(View v, int radiusDp, int elevDp) {
    v.setBackground(theme.tactileCardDrawable(dp(radiusDp), theme.framedCard ? dp(1) : 0, dp(elevDp)));
    theme.applyShadow(v, dp(elevDp));
  }

  private void popFeedback(View v, boolean added) {
    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    v.animate().cancel();
    v.setScaleX(added ? 0.86f : 0.90f); v.setScaleY(added ? 0.86f : 0.90f);
    v.animate().scaleX(added ? 1.09f : 1f).scaleY(added ? 1.09f : 1f).setDuration(110)
        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(90).start()).start();
  }

  private FrameLayout homeIcon(LinearLayout head, int type, int color, int iconDp, String desc, boolean badge, Runnable click) {
    int w = getResources().getConfiguration().screenWidthDp < 360 ? 40 : 44;
    FrameLayout box = new FrameLayout(this);
    noClip(box);
    FrameLayout disc = new FrameLayout(this);
    if (type == 9) {
      disc.setBackground(theme.tactileRipple(theme.accent, dp(18)));
      theme.applyAccentShadow(disc, dp(2));
      TextView plus = new TextView(this);
      plus.setText("+"); plus.setTextSize(22); plus.setTextColor(theme.onAccent);
      plus.setGravity(Gravity.CENTER); plus.setIncludeFontPadding(false); plus.setTypeface(mediumTitle());
      disc.addView(plus, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
    } else {
      int fill = (type == 6) ? theme.warmSoft : (theme.dark ? Theme.mix(theme.surface, Color.WHITE, 0.04f) : theme.surface);
      disc.setBackground(theme.ripple(fill, dp(17), Theme.withAlpha(theme.border, theme.dark ? 0xA0 : 0x60), dp(1)));
      theme.applyShadow(disc, dp(1));
      disc.addView(drawing(type, color), new FrameLayout.LayoutParams(dp(iconDp - 2), dp(iconDp - 2), Gravity.CENTER));
    }
    box.addView(disc, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
    if (badge) {
      View dot = new View(this); bg(dot, theme.warm, 4);
      dot.setElevation(dp(6));
      FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP | Gravity.END);
      dlp.setMargins(0, dp(6), dp(w < 44 ? 4 : 6), 0);
      box.addView(dot, dlp);
    }
    box.setContentDescription(desc);
    box.setOnClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); click.run(); });
    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(w), dp(44));
    blp.leftMargin = dp(2);
    head.addView(box, blp);
    return box;
  }

  private void homeTypeStyle(TextView v, boolean on) {
    v.setSelected(on); v.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    v.setTextColor(on ? theme.onAccent : theme.body);
    if (on) {
      v.setBackground(theme.tactileRipple(theme.accent, dp(16)));
      theme.applyAccentShadow(v, dp(2));
    } else {
      v.setBackground(theme.ripple(Color.TRANSPARENT, dp(16), 0, 0));
      v.setElevation(0);
    }
  }

  private void homeTypeBar(LinearLayout parent, List<String> base, String first, String selected, java.util.function.Consumer<String> change) {
    HorizontalScrollView scroll = new HorizontalScrollView(this);
    scroll.setHorizontalScrollBarEnabled(false);
    scroll.setHorizontalFadingEdgeEnabled(true); scroll.setFadingEdgeLength(dp(18));
    scroll.setClipToPadding(false);
    parent.addView(scroll, -1, -2);
    LinearLayout row = box(null, true);
    noClip(row);
    row.setPadding(dp(2), dp(2), dp(2), dp(4));
    scroll.addView(row);
    boolean tight = getResources().getConfiguration().screenWidthDp < 395;
    int px = tight ? 6 : 8, gap = tight ? 2 : 4;
    List<String> types = new ArrayList<>(base); types.add(0, first);
    for (int idx = 0; idx < types.size(); idx++) {
      String type = types.get(idx);
      TextView b = label(row, type, 13, theme.body);
      b.setGravity(Gravity.CENTER); b.setSingleLine();
      b.setLineSpacing(0, 1); b.setIncludeFontPadding(false);
      pad(b, px, 4); b.setMinHeight(dp(30));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
      if (idx < types.size() - 1) lp.rightMargin = dp(gap);
      b.setLayoutParams(lp);
      b.setOnClickListener(x -> { for (int i = 0; i < row.getChildCount(); i++) homeTypeStyle((TextView) row.getChildAt(i), row.getChildAt(i) == x); change.accept(type); });
      homeTypeStyle(b, type.equals(selected));
      if (b.isSelected()) scroll.post(() -> scroll.scrollTo(b.getLeft() - scroll.getWidth() / 2, 0));
    }
  }

  private void homeFilterStyle(TextView v, boolean on) {
    v.setSelected(on); v.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    v.setTextColor(on ? theme.accent : theme.body);
    v.setBackground(theme.ripple(on ? Theme.withAlpha(theme.accent, theme.dark ? 0x2c : 0x18) : softFill(),
        dp(12), on ? Theme.withAlpha(theme.accent, theme.dark ? 0x66 : 0x40) : 0, on ? dp(1) : 0));
  }

  private void selectedBar(TextView count, boolean animate) {
    int meal = activePickMeal();
    Collection<String> keys = simple ? selectedKeys(meal) : mealPicked[meal];
    int n = keys.size();
    LinearLayout row = (LinearLayout) count.getParent();
    LinearLayout photos = (LinearLayout) row.getChildAt(0);
    boolean show = !keys.isEmpty();
    Object prev = row.getTag();
    if (show || !animate || !Boolean.TRUE.equals(prev)) {
      count.setText(mealName(meal) + "已选 " + n + " 道"); photos.removeAllViews();
      Map<String, Recipe> recipes = recipesById(); Map<String, String[]> options = null;
      for (String key : keys) {
        Recipe r = recipes.get(key.split("#", 2)[0]); if (r == null) continue;
        int image = finishedPhoto(r);
        if (key.contains("#") && !key.endsWith("#all")) {
          if (options == null) options = choices();
          String[] item = options.get(key);
          if (item != null) image = childCover(r, item[3], item[4], null);
        }
        int thumb = 26, rad = thumb / 2;
        FrameLayout frame = photo(photos, r, image, thumb, thumb, rad);
        if (theme.framedCard) frame.setForeground(theme.shape(Color.TRANSPARENT, dp(rad), theme.surface, dp(2)));
        frame.setElevation(dp(4 - photos.getChildCount()));
        if (photos.getChildCount() > 1) ((LinearLayout.LayoutParams) frame.getLayoutParams()).leftMargin = -dp(8);
        if (photos.getChildCount() == 3) break;
      }
      row.getChildAt(1).setVisibility(show ? View.VISIBLE : View.GONE);
    }
    row.setTag(show); row.animate().cancel();
    if (!animate || prev == null) {
      row.setAlpha(1f); row.setTranslationY(0f); row.setVisibility(show ? View.VISIBLE : View.GONE);
    } else if (!prev.equals(show)) {
      if (show) {
        row.setVisibility(View.VISIBLE); row.setAlpha(0f); row.setTranslationY(dp(18));
        row.animate().alpha(1f).translationY(0f).setDuration(220)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
      } else {
        row.animate().alpha(0f).translationY(dp(14)).setDuration(170)
            .withEndAction(() -> { if (Boolean.FALSE.equals(row.getTag())) row.setVisibility(View.GONE); }).start();
      }
    } else if (show) { row.setAlpha(1f); row.setTranslationY(0f); row.setVisibility(View.VISIBLE); pulse(count); }
    updateTodayBadge();
  }

  private void syncPlanWithBook() {
    loadPlan();
    Map<String, String[]> options = choices();
    boolean changed = false;
    for (int meal = 0; meal < 2; meal++) {
      LinkedHashSet<String> set = mealPicked[meal];
      Set<String> saved = new LinkedHashSet<>(set);
      // 旧逐图合集曾按单菜保存，升级后仍代表整篇。
      for (String key : saved) {
        if (options.containsKey(key + "#all")) {
          set.remove(key);
          selectDish(set, key + "#all", true);
        } else if (key.endsWith("#all")) selectDish(set, key, true);
      }
      set.retainAll(options.keySet());
      if (mealServings[meal].keySet().retainAll(set)) changed = true;
      if (!saved.equals(set)) changed = true;
    }
    if (changed) savePlan();
  }

  void home() {
    draft = null;
    if (store.isReady()) {
      syncPlanWithBook();
      renderHome(null);
      maybePromptDraftOnHome();
      return;
    }
    loadPlan();
    renderHome(null);
    store.loadAsync(uiHandler, book, () -> {
      syncPlanWithBook();
      if (homeReloadUi != null && !isFinishing() && !isDestroyed()) homeReloadUi.run();
      maybePromptDraftOnHome();
    });
  }

  private void helpPage() {
    HelpCenter.open(this, this::settingsPage, () -> startGuide(true), () -> navigate(1),
        this::learningCenter, this::backupPage);
  }

  private void startGuide(boolean replay) {
    Guide guide = new Guide(this, replay, replay ? this::helpPage : this::home);
    renderHome(guide);
  }

  private void syncGuideNav(LinearLayout nav, int activeTab) {
    for (int i = 0; i < nav.getChildCount(); i++) {
      LinearLayout link = (LinearLayout) nav.getChildAt(i);
      int tab = (Integer) link.getTag();
      boolean on = tab == activeTab;
      link.setSelected(on);
      int c = on ? theme.accent : theme.muted;
      View first = link.getChildAt(0);
      if (first instanceof FrameLayout) {
        FrameLayout slot = (FrameLayout) first;
        slot.removeViewAt(0);
        slot.addView(drawing(tab, c), 0, new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER));
      } else {
        link.removeViewAt(0);
        link.addView(drawing(tab, c), 0, new LinearLayout.LayoutParams(dp(23), dp(23)));
      }
      TextView text = (TextView) link.getChildAt(1);
      text.setTextColor(c);
      text.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      bg(link.getChildAt(2), on ? theme.accent : Color.TRANSPARENT, 2);
    }
  }

  private void renderGuidePreview(LinearLayout body, int step) {
    int side = step == 7 ? 17 : step == 6 ? 14 : step == 4 && !simple ? 14 : 11;
    body.setPadding(dp(side), dp(step == 7 ? 14 : 6), dp(side), dp(12));
    if (step == 4) {
      LinearLayout head = box(body, true); pad(head, 4, 0);
      TextView h = label(head, "今日菜单", Theme.PAGE_SP, theme.ink);
      h.setTypeface(mediumTitle()); h.setMinHeight(dp(40)); h.setGravity(Gravity.CENTER_VERTICAL); grow(h);
      if (simple) { TextView bk = action(head, "返回", false, () -> {}); bk.setTextSize(Theme.META_SP); bk.setMinHeight(dp(34)); pad(bk, 10, 4); }
      else { glyph(head, 1, theme.accent, 17, "日期"); label(head, "  " + new java.text.SimpleDateFormat("M月d日 E", Locale.CHINA).format(new Date()), Theme.META_SP, theme.ink); }
      LinearLayout sw = box(body, false); sw.setPadding(0, dp(4), 0, dp(8));
      renderMealSwitch(sw, new String[] {"全天", "午餐", "晚餐"}, simple ? 2 : 1, simple ? new int[] {1, 0, 1} : new int[] {1, 1, 0}, false, idx -> {});
      if (!simple) {
        FrameLayout banner = new FrameLayout(this);
        banner.setBackground(theme.shape(theme.surfaceAlt, dp(12), theme.framedCard ? theme.border : 0, theme.framedCard ? dp(1) : 0));
        banner.setClipToOutline(true); body.addView(banner, -1, -2);
        ImageView art = new ImageView(this); art.setImageResource(FoodArt.banner(this)); art.setScaleType(ImageView.ScaleType.FIT_END);
        banner.addView(art, new FrameLayout.LayoutParams(dp(72), dp(60), Gravity.END | Gravity.CENTER_VERTICAL));
        LinearLayout info = box(null, false); info.setPadding(dp(12), dp(8), dp(76), dp(8)); banner.addView(info, -1, -2);
        SpannableString sp = new SpannableString("今天吃这 1 道 · 约 8 分钟"); sp.setSpan(new ForegroundColorSpan(theme.warm), 5, 6, 0);
        TextView bt = label(info, "", 16, theme.accent); bt.setTypeface(mediumTitle()); bt.setText(sp); gap(info, 3);
        LinearLayout st = box(info, true); glyph(st, 2, theme.accent, 15, "食材"); label(st, "  3 种食材", Theme.META_SP, theme.accent); gap(body, 10);
      }
      LinearLayout row = box(body, true); applySoftCard(row, 12, 2); pad(row, 8, 8);
      if (!simple) {
        FrameLayout thumb = new FrameLayout(this); bg(thumb, theme.placeholderBg, 8);
        thumb.addView(drawing(3, theme.placeholderIcon), new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        row.addView(thumb, dp(64), dp(46)); row.addView(new Space(this), dp(10), 1);
      }
      LinearLayout info = box(row, false); grow(info);
      label(info, "番茄炒蛋", Theme.ACTION_SP, theme.ink).setTypeface(Typeface.DEFAULT_BOLD); gap(info, 3);
      LinearLayout meta = box(info, true);
      if (!simple) {
        TextView tag = label(meta, "家常菜", 11, theme.warmInk); pad(tag, 6, 1); bg(tag, theme.warmSoft, 8);
        label(meta, " · 8 分钟", 12, theme.muted); meta.addView(new Space(this), dp(6), 1);
      }
      TextView serv = label(meta, "− 2人份 +", 12, theme.accent); serv.setTypeface(Typeface.DEFAULT_BOLD); pad(serv, 8, 2);
      serv.setBackground(theme.shape(theme.accentSoft, dp(8), Theme.withAlpha(theme.accent, 0x44), dp(1)));
      if (simple) { TextView more = action(row, "更多", false, () -> {}); more.setTextSize(Theme.META_SP); more.setMinHeight(dp(34)); pad(more, 10, 4); }
      else { TextView more = icon(row, "⋯", "更多操作"); more.setTextColor(theme.muted); more.setLayoutParams(new LinearLayout.LayoutParams(dp(32), dp(38))); }
      gap(body, 10);
      if (simple) pair(body, "买菜清单", () -> {}, "开始做菜", () -> {});
      else {
        LinearLayout ops = box(body, true);
        TextView addMore = action(ops, "＋  继续选菜", false, () -> {}); addMore.setBackground(null); addMore.setTextSize(Theme.META_SP); grow(addMore);
        TextView pickDesk = action(ops, "帮我配一桌", false, () -> {}); pickDesk.setTextSize(Theme.META_SP); pickDesk.setMinHeight(dp(34)); pad(pickDesk, 10, 4);
      }
      return;
    }
    if (step == 5) {
      LinearLayout head = box(body, true); pad(head, 4, 0);
      TextView h = label(head, "买菜清单", Theme.PAGE_SP, theme.ink);
      h.setTypeface(mediumTitle()); h.setMinHeight(dp(40)); h.setGravity(Gravity.CENTER_VERTICAL); grow(h);
      TextView imp = label(head, simple ? "接收清单" : "导入口令", Theme.META_SP, theme.accent);
      imp.setTypeface(Typeface.DEFAULT_BOLD); imp.setSingleLine();
      imp.setBackground(theme.ripple(theme.accentSoft, dp(14), 0, 0)); pad(imp, 9, 4);
      head.addView(new Space(this), dp(6), 1); head.addView(drawing(11, theme.accent), dp(15), dp(15));
      label(head, " 分享未买", 12, theme.accent).setSingleLine();
      LinearLayout sw = box(body, false); sw.setPadding(0, dp(4), 0, dp(6));
      renderMealSwitch(sw, new String[] {"一起买", "午餐", "晚餐"}, 0, new int[] {3, 0, 3}, false, idx -> {});
      LinearLayout sum = box(body, false); pad(sum, 4, 2);
      label(sum, "一起买 · 已买 1 / 3", 14, theme.ink).setTypeface(mediumTitle()); gap(sum, 5);
      FrameLayout track = new FrameLayout(this); bg(track, theme.progressTrack, 6); sum.addView(track, -1, dp(4));
      View fill = new View(this);
      if (theme.framedCard) { GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {theme.accent, theme.warm}); gd.setCornerRadius(dp(6)); fill.setBackground(gd); }
      else bg(fill, theme.accent, 6);
      fill.setPivotX(0); fill.setScaleX(1f / 3f); track.addView(fill, -1, -1); gap(body, 6);
      LinearLayout tabs = box(body, true); String[] tNames = {"未买 2", "肉蛋", "蔬菜", "已买 1"};
      for (int i = 0; i < tNames.length; i++) {
        TextView tv = label(tabs, tNames[i], Theme.META_SP, theme.ink); tv.setGravity(Gravity.CENTER); tv.setMinHeight(dp(32));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1); if (theme.pillTabs && i < tNames.length - 1) tlp.rightMargin = dp(5);
        tv.setLayoutParams(tlp); pad(tv, theme.pillTabs ? 8 : 6, 4); tabStyle(tv, i == 0);
      }
      gap(body, 8); LinearLayout grid = box(body, true); String[][] items = {{"番茄", "2 个"}, {"大葱", "1 根"}};
      for (int i = 0; i < items.length; i++) {
        if (i > 0) grid.addView(new Space(this), dp(6), 1);
        LinearLayout item = box(grid, true); grow(item); item.setMinimumHeight(dp(54));
        theme.applyCard(item, dp(10), dp(1), theme.framedCard ? dp(1) : 0); item.setPadding(dp(6), dp(4), dp(9), dp(4));
        int iconId = FoodArt.icon(this, items[i][0]);
        if (iconId != 0) { ImageView iv = new ImageView(this); iv.setImageResource(iconId); iv.setScaleType(ImageView.ScaleType.FIT_CENTER); item.addView(iv, dp(36), dp(36)); }
        else {
          TextView init = label(item, items[i][0].substring(0, 1), 17, theme.accent); init.setGravity(Gravity.CENTER); init.setTypeface(Typeface.DEFAULT_BOLD);
          if (theme.framedCard) { int[] cc = theme.categoryColors(1); init.setTextColor(cc[1]); bg(init, cc[0], 18); } else bg(init, theme.accentSoft, 18);
          item.addView(init, dp(36), dp(36));
        }
        LinearLayout txt = box(item, false); grow(txt); pad(txt, 6, 0);
        label(txt, items[i][0], Theme.BODY_SP, theme.ink).setTypeface(Typeface.DEFAULT_BOLD); label(txt, items[i][1], 12, theme.muted);
        View circle = new View(this); bg(circle, theme.surface, 9); ((GradientDrawable) circle.getBackground()).setStroke(dp(1), theme.muted); item.addView(circle, dp(18), dp(18));
      }
      gap(body, 8); LinearLayout fold = box(body, true); theme.applyCard(fold, dp(10), dp(1), theme.framedCard ? dp(1) : 0); pad(fold, 10, 6);
      TextView tg = label(fold, "常备调料（2 项）  展开 ▾", 13, theme.ink); tg.setTypeface(Typeface.DEFAULT_BOLD); grow(tg);
      TextView mk = action(fold, "调料已有", false, () -> {}); mk.setTextSize(12); mk.setMinHeight(dp(32)); pad(mk, 10, 4);
      return;
    }
    if (step == 6) {
      LinearLayout head = box(body, true);
      TextView h = label(head, "番茄炒蛋", 18, theme.ink); h.setTypeface(mediumTitle()); grow(h);
      label(head, "第 2 / 3 步", 12, theme.muted);
      gap(body, 6);
      LinearLayout segs = box(body, true);
      for (int i = 0; i < 3; i++) {
        View seg = new View(this);
        bg(seg, i == 0 ? Theme.withAlpha(theme.accent, 0x66) : i == 1 ? theme.accent : theme.progressTrack, 2);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(4), 1);
        if (i > 0) slp.leftMargin = dp(4);
        segs.addView(seg, slp);
      }
      gap(body, 14);
      LinearLayout stepCard = box(body, false); applySoftCard(stepCard, 16, 3); pad(stepCard, 14, 14);
      label(stepCard, "炒番茄出汁", 18, theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
      gap(stepCard, 8);
      TextView desc = label(stepCard, "热锅放油，下番茄块中火翻炒出汁，加少许盐提味", 15, theme.body);
      desc.setLineSpacing(dp(4), 1.15f);
      gap(stepCard, 12);
      LinearLayout timer = box(stepCard, true); timer.setGravity(Gravity.CENTER); timer.setMinimumHeight(dp(44));
      timer.setBackground(theme.ripple(theme.accentSoft, dp(12), 0, 0));
      timer.addView(drawing(10, theme.accent), dp(17), dp(17));
      label(timer, "  开始计时 · 2 分钟", 15, theme.accent).setTypeface(Typeface.DEFAULT_BOLD);
      gap(stepCard, 10);
      LinearLayout foodBar = box(stepCard, true); foodBar.setBackground(theme.shape(theme.surfaceAlt, dp(12), 0, 0)); pad(foodBar, 12, 10);
      TextView fl = label(foodBar, "全菜用料（调味料酌量）", Theme.META_SP, theme.warmInk); fl.setTypeface(Typeface.DEFAULT_BOLD); grow(fl);
      label(foodBar, "展开 ▸", Theme.META_SP, theme.warmInk);
      gap(body, 14);
      TextView nextBtn = action(body, "完成，下一步  →", true, () -> {});
      nextBtn.setBackground(theme.ripple(theme.accent, dp(14), 0, 0));
      nextBtn.setTextColor(theme.onAccent); nextBtn.setTextSize(15); nextBtn.setMinHeight(dp(46));
      return;
    }
    LinearLayout head = box(body, true);
    TextView backLbl = label(head, "‹  设置", 19, theme.ink); backLbl.setTypeface(theme.titleTypeface()); grow(backLbl);
    label(head, "首页右上角齿轮进入", 12, theme.muted);
    gap(body, 14);
    java.util.function.Function<String, LinearLayout> group = title -> {
      TextView gt = label(body, title, 13, theme.muted); gt.setTypeface(Typeface.DEFAULT_BOLD); pad(gt, 4, 0);
      gap(body, 5); LinearLayout c = card(body); pad(c, 12, 4); return c;
    };
    LinearLayout modes = group.apply("使用模式"); noClip(modes); pad(modes, 12, 10);
    LinearLayout modeWrap = box(modes, false); noClip(modeWrap);
    renderMealSwitch(modeWrap, new String[] {"简洁模式", "完整模式"}, simple ? 0 : 1, null, simple, idx -> {});
    if (!simple) {
      LinearLayout look = group.apply("界面外观");
      settingsRow(look, "主题与立体感", theme.name + " · " + Theme.DEPTH_NAMES[Theme.depthLevel], theme.accent, () -> {});
    }
    LinearLayout data = group.apply(simple ? "数据备份" : "数据与学习");
    settingsRow(data, "备份与恢复", "本机备份与导入导出", () -> {});
    if (!simple) { settingsDivider(data); settingsRow(data, "学习中心", "纠错样本与撤销学习", () -> {}); }
    LinearLayout about = group.apply("帮助与关于");
    settingsRow(about, "帮助与指引", "重播新手指引、查看使用帮助", () -> {});
  }

  private void renderHome(Guide guide) {
    if (simple) homeTips = false;
    boolean tips = guide == null && homeTips;
    LinearLayout head = kitchen(0, simple ? "菜谱" : greeting(), guide == null ? null : guide::previous, guide);
    if (guide == null) {
      clipboardPage = true;
      updater.promptPending();
    }
    if (!simple) {
      LinearLayout tabs = box(head, true); grow(tabs);
      String[] segNames = {"菜谱", "技巧"};
      for (int i = 0; i < 2; i++) {
        boolean isTipsTab = i == 1, on = tips == isTipsTab;
        LinearLayout item = box(tabs, false);
        item.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        item.setMinimumWidth(dp(44)); item.setMinimumHeight(dp(40));
        item.setBackground(theme.ripple(Color.TRANSPARENT, dp(10), 0, 0)); pad(item, 6, 4);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
        if (i == 0) ilp.rightMargin = dp(12);
        item.setLayoutParams(ilp);
        TextView t = label(item, segNames[i], on ? 21 : 15, on ? theme.ink : theme.muted);
        t.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        t.setTypeface(on ? mediumTitle() : Typeface.DEFAULT); t.setSingleLine();
        View line = new View(this); bg(line, on ? theme.accent : Color.TRANSPARENT, 2);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(dp(20), dp(3)); ulp.topMargin = dp(3);
        item.addView(line, ulp);
        item.setOnClickListener(v -> {
          if (homeTips == isTipsTab) return;
          v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
          homeTips = isTipsTab; homeTag = ""; homeScrollPos = homeScrollTop = 0; home();
        });
      }
    }
    LinearLayout mealWrap = null;
    if (simple) {
      if (!homeTips) {
        mealWrap = box(null, false);
        noClip(mealWrap);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
        mlp.leftMargin = dp(4);
        mlp.gravity = Gravity.CENTER_VERTICAL;
        head.addView(mealWrap, mlp);
      }
      head.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
    }
    // 复用 homeIcon 预埋右上角提示点（child[1]），按筛选/搜索状态切换显隐
    FrameLayout searchIcon = !simple && guide == null ? homeIcon(head, 4, theme.ink, 19, "搜索", true, () -> {}) : null;
    View searchDot = searchIcon != null && searchIcon.getChildCount() > 1 ? searchIcon.getChildAt(1) : null;
    if (searchIcon != null) searchIcon.setVisibility(View.GONE);
    boolean favOn = guide == null && favorites;
    View favorite = homeIcon(head, favOn ? 6 : 5, favOn ? theme.warm : theme.ink, 21, favOn ? "查看全部" : "只看收藏", false, () -> { favorites = !favorites; homeScrollPos = homeScrollTop = 0; home(); });
    View add = homeIcon(head, 9, theme.accent, 22, tips ? "导入做饭技巧" : "导入菜谱", false, this::addPage);
    homeIcon(head, 12, theme.ink, 21, "设置", needBackupRemind(), this::settingsPage);
    LinearLayout canopy = (LinearLayout) head.getParent();
    gap(canopy, 4);
    LinearLayout field = box(null, true);
    field.setBackground(theme.tactileCardDrawable(dp(20), dp(1), dp(2)));
    theme.applyShadow(field, dp(2));
    field.setPadding(dp(2), 0, dp(4), 0);
    if (simple) canopy.addView(field, -1, -2);
    TextView mealPill = null;
    if (!simple && !tips) {
      mealPill = label(field, "", 12, theme.accent);
      mealPill.setSingleLine(); mealPill.setGravity(Gravity.CENTER);
      mealPill.setLineSpacing(0, 1); mealPill.setIncludeFontPadding(false);
      mealPill.setTypeface(Typeface.DEFAULT_BOLD);
      mealPill.setMinHeight(dp(30)); pad(mealPill, 8, 0);
      mealPill.setBackground(theme.ripple(Theme.withAlpha(theme.accent, theme.dark ? 0x26 : 0x14), dp(14), 0, 0));
      LinearLayout.LayoutParams mplp = new LinearLayout.LayoutParams(-2, -2);
      mplp.leftMargin = dp(4);
      mealPill.setLayoutParams(mplp);
      View mealSep = new View(this);
      mealSep.setBackgroundColor(theme.divider);
      LinearLayout.LayoutParams mslp = new LinearLayout.LayoutParams(dp(1), dp(18));
      mslp.setMargins(dp(4), 0, dp(2), 0);
      field.addView(mealSep, mslp);
    }
    glyph(field, 4, theme.muted, 18, "搜索");
    EditText search = input(field, simple ? "搜索菜名或食材" : tips ? "搜索技巧标题、调料或关键词…" : "搜菜名或食材",
        guide == null ? query : "", false);
    pad(search, 6, 4);
    search.setTextSize(14);
    search.setBackground(null);
    search.setMinHeight(dp(40));
    grow(search);
    TextView filterBtn = null;
    if (!simple) {
      View sep = new View(this);
      sep.setBackgroundColor(theme.divider);
      LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(1), dp(18));
      slp.setMargins(dp(4), 0, dp(4), 0);
      field.addView(sep, slp);
      filterBtn = label(field, "筛选", 13, theme.body);
      filterBtn.setTag(sep);
      filterBtn.setSingleLine(); filterBtn.setGravity(Gravity.CENTER);
      filterBtn.setLineSpacing(0, 1); filterBtn.setIncludeFontPadding(false);
      filterBtn.setMinHeight(dp(30)); pad(filterBtn, 10, 0);
      filterBtn.setBackground(theme.ripple(Color.TRANSPARENT, dp(14), 0, 0));
    }
    TextView clear = null, sourceBtn = null;
    if (simple) {
      clear = label(field, "清除", 12, theme.muted);
      clear.setSingleLine(); clear.setGravity(Gravity.CENTER);
      clear.setBackground(theme.ripple(Color.TRANSPARENT, dp(10), 0, 0));
      pad(clear, 6, 4);
      clear.setOnClickListener(v -> {
        favorites = false;
        homeType = "全部"; homeSource = "全部来源";
        query = "";
        homeScrollPos = homeScrollTop = 0;
        home();
      });
      View srcSep = new View(this);
      srcSep.setBackgroundColor(theme.divider);
      LinearLayout.LayoutParams sslp = new LinearLayout.LayoutParams(dp(1), dp(18));
      sslp.setMargins(dp(2), 0, dp(4), 0);
      field.addView(srcSep, sslp);
      sourceBtn = label(field, "", 12, theme.body);
      sourceBtn.setSingleLine(); sourceBtn.setGravity(Gravity.CENTER);
      sourceBtn.setLineSpacing(0, 1); sourceBtn.setIncludeFontPadding(false);
      sourceBtn.setMinHeight(dp(30)); pad(sourceBtn, 8, 0);
    }
    final TextView clearBtn = clear, srcBtn = sourceBtn;
    Runnable syncClear = () -> {
      if (clearBtn != null) clearBtn.setVisibility(favorites || !homeSource.equals("全部来源") || !homeType.equals("全部") || !query.isEmpty() ? View.VISIBLE : View.GONE);
    };
    Runnable syncSource = () -> {
      if (srcBtn == null) return;
      boolean on = !homeSource.equals("全部来源");
      srcBtn.setText(on ? homeSource + " ▾" : "来源 ▾");
      srcBtn.setSelected(on);
      srcBtn.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      srcBtn.setTextColor(on ? theme.onAccent : theme.body);
      srcBtn.setBackground(on ? theme.tactileRipple(theme.accent, dp(14)) : theme.ripple(Color.TRANSPARENT, dp(14), 0, 0));
    };
    if (guide != null) {
      if (clearBtn != null) clearBtn.setVisibility(View.GONE);
      if (srcBtn != null) {
        srcBtn.setText("来源 ▾");
        srcBtn.setSelected(false);
        srcBtn.setTypeface(Typeface.DEFAULT);
        srcBtn.setTextColor(theme.body);
        srcBtn.setBackground(theme.ripple(Color.TRANSPARENT, dp(14), 0, 0));
      }
    } else {
      syncClear.run();
      syncSource.run();
    }
    if (guide != null) {
      homeTypeBar(simple ? page : canopy, Recipe.TYPES, "全部", "全部", t -> {});
      if (!simple) {
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.setMargins(0, dp(6), 0, dp(10));
        page.addView(field, flp);
      } else gap(page, 6);
      LinearLayout row = box(page, true);
      noClip(row); row.setGravity(Gravity.TOP);
      int imgH = Math.min(190, (getResources().getConfiguration().screenWidthDp - 30) * 13 / 40);
      LinearLayout tile = box(row, false); grow(tile);
      applySoftCard(tile, 15, 4); tile.setClipToOutline(true);
      row.addView(new Space(this), dp(8), 1);
      row.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
      FrameLayout frame = new FrameLayout(this);
      tile.addView(frame, -1, dp(imgH));
      bg(frame, theme.placeholderBg, 0); frame.setClipToOutline(true);
      frame.addView(drawing(3, theme.placeholderIcon), new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER));
      View scrim = new View(this);
      scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
          new int[] {0x00000000, theme.dark ? 0x9E000000 : 0x7A1E140D}));
      frame.addView(scrim, new FrameLayout.LayoutParams(-1, dp(Math.max(40, imgH * 2 / 5)), Gravity.BOTTOM));
      FrameLayout heart = new FrameLayout(this);
      if (simple || theme.framedCard) { View d = new View(this); bg(d, 0x55000000, 14); heart.addView(d, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)); }
      heart.addView(drawing(5, Color.WHITE), new FrameLayout.LayoutParams(dp(theme.framedCard ? 18 : 20), dp(theme.framedCard ? 18 : 20), Gravity.CENTER));
      frame.addView(heart, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END));
      LinearLayout caption = box(tile, true); caption.setPadding(dp(8), dp(6), dp(2), dp(6));
      LinearLayout info = box(caption, false); grow(info);
      TextView dTitle = label(info, "番茄炒蛋", 15, theme.ink); dTitle.setTypeface(Typeface.DEFAULT_BOLD);
      label(info, "番茄 · 鸡蛋 · 盐", theme.framedCard ? 11 : 12, theme.muted);
      FrameLayout pick = new FrameLayout(this); noClip(pick); caption.addView(pick, dp(42), dp(44));
      TextView knob = new TextView(this);
      knob.setGravity(Gravity.CENTER); knob.setIncludeFontPadding(false); knob.setTypeface(mediumTitle());
      pick.addView(knob, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
      LinearLayout layout = (LinearLayout) page.getParent();
      LinearLayout nav = (LinearLayout) layout.getChildAt(layout.getChildCount() - 1);
      View navLine = layout.getChildCount() > 1 && !theme.floatingNav ? layout.getChildAt(layout.getChildCount() - 2) : null;
      ScrollView previewHost = new ScrollView(this);
      previewHost.setVerticalScrollBarEnabled(false);
      previewHost.setFillViewport(true);
      previewHost.setVisibility(View.GONE);
      LinearLayout previewBody = box(null, false);
      previewHost.addView(previewBody);
      layout.addView(previewHost, layout.indexOfChild(page) + 1, new LinearLayout.LayoutParams(-1, 0, 1));
      LinearLayout summaryBar = null;
      if (simple) {
        summaryBar = box(null, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(10), dp(2), dp(10), dp(4));
        layout.addView(summaryBar, layout.indexOfChild(previewHost) + 1, lp);
        pad(summaryBar, 9, 5);
        summaryBar.setBackground(theme.tactileCardDrawable(dp(16), dp(1), dp(4)));
        theme.applyShadow(summaryBar, dp(4));
        TextView sc = label(summaryBar, "晚餐 1 道", 13, theme.ink);
        sc.setTypeface(Typeface.DEFAULT_BOLD); grow(sc);
        TextView visit = action(summaryBar, "查看调整", true, () -> {});
        visit.setMinHeight(dp(32)); visit.setTextSize(13); visit.setTypeface(Typeface.DEFAULT_BOLD);
        pad(visit, 11, 4); visit.setBackground(theme.tactileRipple(theme.accent, dp(12)));
        theme.applyAccentShadow(visit, dp(2));
      }
      final LinearLayout dm = mealWrap, sb = summaryBar;
      final TextView mp = mealPill;
      final int[] lastStep = {-1}, lastOn = {-1};
      guide.open(add, field, favorite, simple ? mealWrap : mealPill, knob, summaryBar, previewHost, s -> {
        if (lastStep[0] == s) return;
        lastStep[0] = s;
        boolean preview = s >= 4, on = s >= 3;
        canopy.setVisibility(preview ? View.GONE : View.VISIBLE);
        page.setVisibility(preview ? View.GONE : View.VISIBLE);
        previewHost.setVisibility(preview ? View.VISIBLE : View.GONE);
        nav.setVisibility(s == 7 ? View.GONE : View.VISIBLE);
        if (navLine != null) navLine.setVisibility(s == 7 ? View.GONE : View.VISIBLE);
        if (sb != null) sb.setVisibility(s == 3 || s == 4 ? View.VISIBLE : View.GONE);
        if (s < 7) syncGuideNav(nav, s <= 3 ? 0 : s == 4 ? (simple ? 0 : 1) : s - 3);
        if (preview) {
          previewBody.removeAllViews();
          previewHost.scrollTo(0, 0);
          renderGuidePreview(previewBody, s);
        }
        int onFlag = on ? 1 : 0;
        if (lastOn[0] == onFlag) return;
        lastOn[0] = onFlag;
        knob.setText(on ? "✓" : "+"); knob.setTextSize(on ? 16 : 19);
        knob.setTextColor(on ? theme.onAccent : theme.accent);
        knob.setBackground(on ? theme.tactileRipple(theme.accent, dp(15))
            : theme.ripple(theme.dark ? Theme.mix(theme.surface, Color.WHITE, 0.06f) : theme.surface, dp(15),
                Theme.withAlpha(theme.accent, theme.dark ? 0x55 : 0x35), dp(1)));
        if (on) theme.applyAccentShadow(knob, dp(2)); else theme.applyShadow(knob, dp(1));
        if (simple && dm != null) renderMealSwitch(dm, new String[] {"午餐", "晚餐"}, MEAL_DINNER, on ? new int[] {0, 1} : null, false, true, chosen -> {});
        if (mp != null) mp.setText(on ? "午餐 1 ⇄" : "午餐 ⇄");
      });
      return;
    }
    LinearLayout layout = (LinearLayout) page.getParent();
    TextView count;
    if (!homeTips) {
      LinearLayout summary = box(null, true);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      lp.setMargins(dp(10), dp(2), dp(10), dp(4));
      layout.addView(summary, layout.indexOfChild(page) + 1, lp);
      pad(summary, 9, 5);
      summary.setBackground(theme.tactileCardDrawable(dp(16), dp(1), dp(4)));
      theme.applyShadow(summary, dp(4));
      box(summary, true).setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
      View divider = new View(this);
      divider.setBackgroundColor(theme.divider);
      LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(dp(1), dp(15));
      rule.setMargins(dp(7), 0, dp(7), 0);
      summary.addView(divider, rule);
      count = label(summary, "", 13, theme.ink);
      count.setTypeface(Typeface.DEFAULT_BOLD);
      grow(count);
      TextView visit = action(summary, simple ? "查看调整" : "查看今日菜单  ›", true, () -> {
        if (simple && !store.isReady()) { say("正在加载菜谱，请稍候"); return; }
        loadPlan(); today(this::home, activePickMeal());
      });
      visit.setMinHeight(dp(32));
      visit.setTextSize(13);
      visit.setTypeface(Typeface.DEFAULT_BOLD);
      pad(visit, 11, 4);
      visit.setBackground(theme.tactileRipple(theme.accent, dp(12)));
      theme.applyAccentShadow(visit, dp(2));
      summary.setOnClickListener(v -> {
        if (simple && !store.isReady()) { say("正在加载菜谱，请稍候"); return; }
        loadPlan(); today(this::home, activePickMeal());
      });
      selectedBar(count, false);
    } else {
      count = null;
      homeMealRefresh = null;
      updateTodayBadge();
    }
    FrameLayout listHost = new FrameLayout(this), heroWrap = new FrameLayout(this);
    ListView listView = new ListView(this);
    listView.setDivider(null); listView.setDividerHeight(0); listView.setSelector(android.R.color.transparent);
    listView.setVerticalScrollBarEnabled(false); listView.setClipToPadding(false);
    noClip(heroWrap); listView.setPadding(dp(4), dp(4), dp(4), dp(18));
    if (!simple) {
      // 标准模式将搜索框独立作为 Header 0，滚出视野即立刻触发顶栏搜索快捷入口
      listView.setItemsCanFocus(true);
      LinearLayout fieldWrap = box(null, false);
      noClip(fieldWrap);
      LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
      flp.setMargins(dp(2), dp(2), dp(2), dp(6));
      fieldWrap.addView(field, flp);
      listView.addHeaderView(fieldWrap, null, false);
    }
    listView.addHeaderView(heroWrap, null, false);
    LinearLayout emptyBox = box(null, false);
    ScrollView emptyScroll = null;
    if (simple) {
      emptyScroll = new ScrollView(this); emptyScroll.addView(emptyBox);
      listHost.addView(listView, -1, -1); listHost.addView(emptyScroll, -1, -1);
    } else {
      // 空态/加载中挂在 Footer，确保 ListView 始终可见、搜索框不会消失
      listView.addFooterView(emptyBox, null, false);
      listHost.addView(listView, -1, -1);
    }
    HomeAdapter adapter = new HomeAdapter(count, heroWrap, listView, emptyScroll, emptyBox);
    listView.setAdapter(adapter);
    final int restorePos = homeScrollPos, restoreTop = homeScrollTop;
    final boolean[] scrollReady = {false};
    final boolean[] searchShown = {false};
    Runnable syncSearchIcon = () -> {
      if (searchIcon == null) return;
      if (searchDot != null) searchDot.setVisibility(activeHomeFilterCount() > 0 || !query.trim().isEmpty() ? View.VISIBLE : View.GONE);
      int vis = searchShown[0] ? View.VISIBLE : View.GONE;
      if (searchIcon.getVisibility() != vis) searchIcon.setVisibility(vis);
    };
    Runnable rebuildOnly = adapter::rebuild;
    Runnable refresh = () -> {
      if (!simple && search.hasFocus()) search.clearFocus();
      homeScrollPos = homeScrollTop = 0;
      adapter.rebuild();
      listView.setSelection(0);
      syncSearchIcon.run();
    };
    if (searchIcon != null) {
      searchIcon.setOnClickListener(v -> {
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        homeScrollPos = homeScrollTop = 0;
        listView.setSelection(0);
        search.post(() -> {
          search.requestFocus();
          android.view.inputmethod.InputMethodManager imm =
              (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
          if (imm != null) imm.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
      });
      syncSearchIcon.run();
    }
    listView.setOnScrollListener(new AbsListView.OnScrollListener() {
      @Override public void onScrollStateChanged(AbsListView view, int scrollState) {
        if (scrollState != SCROLL_STATE_IDLE) scrollReady[0] = true;
      }
      @Override public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
        if (scrollReady[0] && totalItemCount > 0) {
          View first = view.getChildAt(0);
          homeScrollPos = firstVisibleItem;
          homeScrollTop = first == null ? 0 : first.getTop() - view.getPaddingTop();
        }
        if (searchIcon != null) {
          boolean show = firstVisibleItem > 0;
          if (searchShown[0] != show) { searchShown[0] = show; syncSearchIcon.run(); }
        }
      }
    });
    if (!homeTips) {
      final LinearLayout mealHost = mealWrap;
      final TextView mealBtn = mealPill;
      Runnable syncMealBar = () -> {
        int cur = activePickMeal();
        int[] cnts = {mealPicked[MEAL_LUNCH].size(), mealPicked[MEAL_DINNER].size()};
        if (simple && mealHost != null) {
          renderMealSwitch(mealHost, new String[] {"午餐", "晚餐"}, cur, cnts, false, true, chosen -> {
            if (chosen == activePickMeal()) return;
            pickMeal = chosen;
            if (homeMealRefresh != null) homeMealRefresh.run();
            if (count != null) selectedBar(count, false);
            adapter.notifyDataSetChanged();
          });
        } else if (mealBtn != null) {
          int n = mealPicked[cur].size();
          mealBtn.setText(mealName(cur) + (n > 0 ? " " + n : "") + " ⇄");
          mealBtn.setContentDescription("当前" + mealName(cur) + "，点击切换为" + mealName(otherMeal(cur)));
        }
      };
      if (mealBtn != null) mealBtn.setOnClickListener(v -> {
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        pickMeal = otherMeal(activePickMeal());
        if (homeMealRefresh != null) homeMealRefresh.run();
        if (count != null) selectedBar(count, false);
        adapter.notifyDataSetChanged();
      });
      homeMealRefresh = syncMealBar;
      syncMealBar.run();
    }
    if (srcBtn != null) {
      String[] sources = {"全部来源", "我的", "内置"};
      srcBtn.setOnClickListener(v -> theme.dialog(this).setTitle("菜谱来源")
          .setItems(sources, (d, which) -> {
            String picked = sources[which];
            if (picked.equals(homeSource)) return;
            homeSource = picked;
            syncSource.run();
            syncClear.run();
            refresh.run();
          }).show());
    }
    LinearLayout typeParent = simple ? page : canopy;
    if (homeTips) {
      homeTypeBar(typeParent, Recipe.TIP_TYPES, "全部", homeTipType, type -> {
        homeTipType = type;
        refresh.run();
      });
    } else {
      homeTypeBar(typeParent, Recipe.TYPES, "全部", homeType, type -> {
        homeType = type;
        syncClear.run();
        refresh.run();
      });
    }
    Runnable syncFilters;
    if (!simple) {
      HorizontalScrollView activeWrap = new HorizontalScrollView(this);
      activeWrap.setHorizontalScrollBarEnabled(false);
      canopy.addView(activeWrap, -1, -2);
      LinearLayout activeRow = box(null, true);
      activeRow.setPadding(dp(2), dp(1), dp(2), dp(2));
      activeWrap.addView(activeRow);
      TextView fb = filterBtn;
      syncFilters = () -> { syncHomeFilterUi(fb, activeWrap, activeRow, refresh); syncSearchIcon.run(); };
      fb.setOnClickListener(v -> showFilterSheet(refresh, syncFilters));
      syncFilters.run();
    } else {
      syncFilters = null;
    }
    homeReloadUi = () -> { if (homeMealRefresh != null) homeMealRefresh.run(); if (count != null) selectedBar(count, false); if (syncFilters != null) syncFilters.run(); syncSource.run(); syncSearchIcon.run(); rebuildOnly.run(); };
    page.addView(listHost, new LinearLayout.LayoutParams(-1, 0, 1));
    adapter.rebuild();
    int itemCount = listView.getCount();
    if ((restorePos > 0 || restoreTop != 0) && itemCount > 0) {
      int clamped = Math.min(restorePos, itemCount - 1);
      listView.setSelectionFromTop(clamped, restoreTop);
      if (searchIcon != null) { searchShown[0] = clamped > 0; syncSearchIcon.run(); }
    } else {
      listView.setSelection(0);
      if (searchIcon != null) syncSearchIcon.run();
    }
    listView.post(() -> scrollReady[0] = true);
    // 标准模式搜索框位于 ListView Header 内，输入时不可调用 setSelection(0) 以免丢焦点收起键盘
    Runnable searchRefresh = simple ? () -> { homeScrollPos = homeScrollTop = 0; adapter.rebuild(); listView.setSelection(0); }
        : () -> { homeScrollPos = homeScrollTop = 0; rebuildOnly.run(); };
    final Runnable[] pendingSearch = new Runnable[1];
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int i, int j, int k) {}

          public void onTextChanged(CharSequence s, int i, int j, int k) {}

          public void afterTextChanged(Editable s) {
            query = s.toString();
            syncClear.run();
            syncSearchIcon.run();
            if (pendingSearch[0] != null) search.removeCallbacks(pendingSearch[0]);
            if (query.isEmpty()) { pendingSearch[0] = null; searchRefresh.run(); return; }
            pendingSearch[0] = () -> { pendingSearch[0] = null; searchRefresh.run(); };
            search.postDelayed(pendingSearch[0], 150);
          }
        });
  }

  private void chipStyle(TextView v, boolean on) { UiKit.chipStyle(theme, v, on); }

  private List<String> allTags() {
    LinkedHashSet<String> tags = new LinkedHashSet<>();
    for (Recipe r : book) if (r.isTip() == homeTips) tags.addAll(Recipe.splitTags(r.tag));
    return new ArrayList<>(tags);
  }

  private int estMins(Recipe r, String[] dish) {
    return store.estMins(r, dish);
  }

  private int activeHomeFilterCount() {
    return (homeTag.isEmpty() ? 0 : 1) + (homeTips ? 0 : (homeSort != 0 ? 1 : 0) + (homeFridge ? 1 : 0) + (homeSource.equals("全部来源") ? 0 : 1));
  }

  private void syncHomeFilterUi(TextView filterBtn, HorizontalScrollView bar, LinearLayout row, Runnable refresh) {
    List<String> tags = allTags();
    if (!homeTag.isEmpty() && !tags.contains(homeTag)) homeTag = "";
    boolean hideBtn = homeTips && tags.isEmpty();
    filterBtn.setVisibility(hideBtn ? View.GONE : View.VISIBLE);
    if (filterBtn.getTag() instanceof View) ((View) filterBtn.getTag()).setVisibility(hideBtn ? View.GONE : View.VISIBLE);
    int n = activeHomeFilterCount();
    filterBtn.setText(n == 0 ? "筛选" : "筛选·" + n);
    filterBtn.setSelected(n > 0);
    filterBtn.setTypeface(n > 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    filterBtn.setTextColor(n > 0 ? theme.onAccent : theme.body);
    filterBtn.setBackground(n > 0 ? theme.tactileRipple(theme.accent, dp(14)) : theme.ripple(Color.TRANSPARENT, dp(14), 0, 0));
    row.removeAllViews();
    if (n == 0) { bar.setVisibility(View.GONE); return; }
    bar.setVisibility(View.VISIBLE);
    java.util.function.BiConsumer<String, Runnable> addChip = (text, clearOne) -> {
      TextView b = label(row, text + " ✕", 12, theme.accent);
      b.setSingleLine(); b.setGravity(Gravity.CENTER);
      pad(b, 8, 3); b.setMinHeight(dp(26));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(5); b.setLayoutParams(lp);
      homeFilterStyle(b, true);
      b.setOnClickListener(v -> { clearOne.run(); syncHomeFilterUi(filterBtn, bar, row, refresh); refresh.run(); });
    };
    if (!homeTips && !homeSource.equals("全部来源")) addChip.accept(homeSource, () -> homeSource = "全部来源");
    if (!homeTips && homeSort == 1) addChip.accept("最常做", () -> homeSort = 0);
    if (!homeTips && homeSort == 2) addChip.accept("15分快手", () -> homeSort = 0);
    if (!homeTips && homeFridge) addChip.accept(homeFridgeMode == Fridge.MODE_ALL ? "看冰箱做菜" : "冰箱·" + Fridge.modeLabel(homeFridgeMode), () -> { homeFridge = false; homeFridgeMode = Fridge.MODE_ALL; });
    if (!homeTag.isEmpty()) addChip.accept("#" + homeTag, () -> homeTag = "");
    TextView clearAll = label(row, "清除", 12, theme.muted);
    clearAll.setSingleLine(); clearAll.setGravity(Gravity.CENTER);
    pad(clearAll, 8, 3); clearAll.setMinHeight(dp(26));
    clearAll.setBackground(theme.ripple(Color.TRANSPARENT, dp(10), 0, 0));
    clearAll.setOnClickListener(v -> {
      homeTag = "";
      if (!homeTips) { homeSource = "全部来源"; homeSort = 0; homeFridge = false; homeFridgeMode = Fridge.MODE_ALL; }
      syncHomeFilterUi(filterBtn, bar, row, refresh);
      refresh.run();
    });
  }

  private void fillFlowChips(LinearLayout host, List<String> tags, String[] selected, Runnable onPick) {
    host.removeAllViews();
    int maxW = Math.max(200, getResources().getConfiguration().screenWidthDp - 40);
    LinearLayout row = null; int used = 0;
    for (String t : tags) {
      int est = 26 + t.length() * 13;
      if (row == null || used + est > maxW) {
        row = box(host, true); row.setPadding(0, 0, 0, dp(6)); used = 0;
      }
      TextView b = label(row, "#" + t, 13, theme.body);
      b.setSingleLine(); pad(b, 10, 5); b.setMinHeight(dp(32)); b.setGravity(Gravity.CENTER);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(6); b.setLayoutParams(lp);
      homeFilterStyle(b, t.equals(selected[0]));
      b.setOnClickListener(v -> { selected[0] = t.equals(selected[0]) ? "" : t; onPick.run(); });
      used += est + 6;
    }
  }

  private int countFilteredHome(int sort, boolean fridgeOn, int fridgeMode, String tag, String source) {
    String q = query.trim().toLowerCase(Locale.ROOT);
    int total = 0;
    if (homeTips) {
      String[] terms = searchTerms(q);
      for (Recipe r : book) {
        if (!r.isTip() || (favorites && !r.star)) continue;
        if (!tag.isEmpty() && !Recipe.splitTags(r.tag).contains(tag)) continue;
        if (!homeTipType.equals("全部") && !homeTipType.equals(r.type(r.name()))) continue;
        if (terms.length > 0) {
          StringBuilder hay = new StringBuilder(r.name()).append(' ').append(r.searchableTitle()).append(' ')
              .append(r.type(r.name())).append(' ').append(r.tag).append(' ').append(r.text).append(' ').append(r.photoText());
          for (String[] pt : r.tipPoints()) hay.append(' ').append(pt[0]).append(' ').append(pt[1]);
          if (!containsAll(hay.toString(), terms)) continue;
        }
        total++;
      }
      return total;
    }
    Set<String> fridge = fridgeOn ? Fridge.load(this) : Collections.emptySet();
    boolean useFridge = fridgeOn && !fridge.isEmpty();
    for (Recipe r : book) {
      if (r.isTip() || (!tag.isEmpty() && !Recipe.splitTags(r.tag).contains(tag))) continue;
      List<String[]> matched = matches(r, r.children(), q, homeType, favorites, source, useFridge);
      if (sort == 2) matched.removeIf(d -> !CookPlan.isQuickDish(estMins(r, d)));
      if (!useFridge) total += matched.size();
      else for (String[] d : matched) if (Fridge.evaluate(fridge, store.ingredients(r, d)).accepts(fridgeMode)) total++;
    }
    return total;
  }

  private void showFilterSheet(Runnable refresh, Runnable syncFilters) {
    List<String> tags = allTags();
    int[] tmpSort = {homeSort};
    boolean[] tmpFridge = {homeFridge};
    int[] tmpFridgeMode = {homeFridgeMode};
    String[] tmpTag = {homeTag}, tmpSource = {homeSource};
    Dialog sheet = new Dialog(this);
    sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
    LinearLayout form = box(null, false);
    GradientDrawable sheetBg = new GradientDrawable();
    sheetBg.setColor(theme.bg);
    float rad = dp(18);
    sheetBg.setCornerRadii(new float[] {rad, rad, rad, rad, 0, 0, 0, 0});
    if (theme.dark) sheetBg.setStroke(dp(1), theme.border);
    form.setBackground(sheetBg);
    form.setPadding(dp(16), dp(10), dp(16), dp(18));
    View grab = new View(this); bg(grab, theme.divider, 2);
    LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(36), dp(4));
    glp.gravity = Gravity.CENTER_HORIZONTAL; glp.bottomMargin = dp(10); form.addView(grab, glp);
    LinearLayout titleRow = box(form, true);
    TextView title = label(titleRow, homeTips ? "筛选技巧" : "排序与筛选", 18, theme.ink);
    title.setTypeface(mediumTitle()); grow(title);
    TextView close = label(titleRow, "✕", 16, theme.muted);
    close.setGravity(Gravity.CENTER); close.setMinimumWidth(dp(34)); close.setMinimumHeight(dp(34));
    close.setBackground(theme.ripple(Color.TRANSPARENT, dp(17), 0, 0));
    close.setOnClickListener(v -> sheet.dismiss());
    ScrollView scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout body = box(null, false); scroll.addView(body);
    form.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
    gap(form, 12);
    LinearLayout footer = box(form, true);
    Runnable[] redraw = new Runnable[1];
    TextView resetBtn = action(footer, "重置", false, () -> {
      tmpSort[0] = 0; tmpFridge[0] = false; tmpFridgeMode[0] = Fridge.MODE_ALL; tmpTag[0] = ""; tmpSource[0] = "全部来源";
      redraw[0].run();
    });
    resetBtn.setMinHeight(dp(42)); pad(resetBtn, 16, 6);
    footer.addView(new Space(this), dp(10), 1);
    TextView okBtn = action(footer, "确定", true, () -> {
      if (!homeTips) { homeSort = tmpSort[0]; homeFridge = tmpFridge[0]; homeFridgeMode = tmpFridge[0] ? tmpFridgeMode[0] : Fridge.MODE_ALL; homeSource = tmpSource[0]; }
      homeTag = tmpTag[0];
      sheet.dismiss();
      syncFilters.run();
      refresh.run();
    });
    okBtn.setMinHeight(dp(42)); grow(okBtn);
    redraw[0] = () -> {
      body.removeAllViews();
      if (!homeTips) {
        gap(body, 10);
        label(body, "排序方式", 13, theme.muted).setTypeface(Typeface.DEFAULT_BOLD);
        gap(body, 6);
        LinearLayout sortRow = box(body, true);
        String[] modes = {"最新", "最常做", "15分快手"};
        for (int i = 0; i < modes.length; i++) {
          final int mode = i;
          TextView b = label(sortRow, modes[i], 13, theme.body);
          b.setSingleLine(); pad(b, 12, 6); b.setMinHeight(dp(34)); b.setGravity(Gravity.CENTER);
          LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(8); b.setLayoutParams(lp);
          homeFilterStyle(b, tmpSort[0] == mode);
          b.setOnClickListener(v -> { tmpSort[0] = mode; redraw[0].run(); });
        }
        gap(body, 14);
        label(body, "菜谱来源", 13, theme.muted).setTypeface(Typeface.DEFAULT_BOLD);
        gap(body, 6);
        LinearLayout srcRow = box(body, true);
        for (String src : new String[] {"全部来源", "我的", "内置"}) {
          TextView b = label(srcRow, src, 13, theme.body);
          b.setSingleLine(); pad(b, 12, 6); b.setMinHeight(dp(34)); b.setGravity(Gravity.CENTER);
          LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(8); b.setLayoutParams(lp);
          homeFilterStyle(b, src.equals(tmpSource[0]));
          b.setOnClickListener(v -> { tmpSource[0] = src; redraw[0].run(); });
        }
        gap(body, 14);
        label(body, "按冰箱做菜", 13, theme.muted).setTypeface(Typeface.DEFAULT_BOLD);
        gap(body, 6);
        Set<String> fridge = Fridge.load(this);
        LinearLayout fCard = box(body, true);
        applySoftCard(fCard, 12, 1); pad(fCard, 11, 9);
        LinearLayout fInfo = box(fCard, false); grow(fInfo);
        label(fInfo, "看冰箱做菜", 14, theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
        label(fInfo, fridge.isEmpty() ? "添加常备食材后自动匹配" : "已存 " + fridge.size() + " 种食材", 12, theme.muted);
        TextView fToggle = label(fCard, tmpFridge[0] ? "已开启" : "开启", 12, theme.body);
        fToggle.setSingleLine(); pad(fToggle, 10, 5); fToggle.setMinHeight(dp(30)); fToggle.setGravity(Gravity.CENTER);
        homeFilterStyle(fToggle, tmpFridge[0]);
        fToggle.setOnClickListener(v -> {
          if (!tmpFridge[0] && Fridge.load(this).isEmpty()) {
            Fridge.showDialog(this, theme, () -> {
              if (!Fridge.load(this).isEmpty()) tmpFridge[0] = true;
              redraw[0].run();
              if (homeFridge) { syncFilters.run(); refresh.run(); }
            });
            return;
          }
          tmpFridge[0] = !tmpFridge[0];
          redraw[0].run();
        });
        fCard.addView(new Space(this), dp(6), 1);
        TextView fMgr = label(fCard, fridge.isEmpty() ? "管理食材" : "冰箱(" + fridge.size() + ")", 12, theme.warmInk);
        fMgr.setSingleLine(); pad(fMgr, 9, 5); fMgr.setMinHeight(dp(30)); fMgr.setGravity(Gravity.CENTER);
        fMgr.setBackground(theme.ripple(Theme.withAlpha(theme.warm, theme.dark ? 0x26 : 0x16), dp(10), 0, 0));
        fMgr.setOnClickListener(v -> Fridge.showDialog(this, theme, () -> {
          if (Fridge.load(this).isEmpty()) { tmpFridge[0] = false; tmpFridgeMode[0] = Fridge.MODE_ALL; }
          redraw[0].run();
          if (homeFridge) { syncFilters.run(); refresh.run(); }
        }));
        if (tmpFridge[0] && !fridge.isEmpty()) {
          gap(body, 8);
          LinearLayout fmRow = box(body, true);
          for (int mode : new int[] {Fridge.MODE_ALL, Fridge.MODE_READY, Fridge.MODE_ONE}) {
            TextView b = label(fmRow, Fridge.modeLabel(mode), 13, theme.body);
            b.setSingleLine(); pad(b, 12, 6); b.setMinHeight(dp(34)); b.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(8); b.setLayoutParams(lp);
            homeFilterStyle(b, tmpFridgeMode[0] == mode);
            b.setOnClickListener(v -> { tmpFridgeMode[0] = mode; redraw[0].run(); });
          }
        }
      }
      if (!tags.isEmpty()) {
        gap(body, 14);
        label(body, "自定义标签", 13, theme.muted).setTypeface(Typeface.DEFAULT_BOLD);
        gap(body, 6);
        LinearLayout tagHost = box(body, false);
        fillFlowChips(tagHost, tags, tmpTag, redraw[0]);
      }
      int hit = countFilteredHome(tmpSort[0], tmpFridge[0], tmpFridgeMode[0], tmpTag[0], tmpSource[0]);
      okBtn.setText(homeTips ? "查看 " + hit + " 条技巧" : "查看 " + hit + " 道菜谱");
    };
    redraw[0].run();
    sheet.setContentView(form);
    Window window = sheet.getWindow();
    window.setBackgroundDrawableResource(android.R.color.transparent);
    window.setGravity(Gravity.BOTTOM);
    window.setLayout(-1, -2);
    sheet.show();
  }

  private List<Recipe> heroCandidates() {
    List<Recipe> dishesOnly = new ArrayList<>(), withPhoto = new ArrayList<>();
    for (Recipe r : book) {
      if (r.isTip()) continue;
      dishesOnly.add(r);
      if (!r.images.isEmpty() || BuiltinRecipes.coverAsset(r) != null) withPhoto.add(r);
    }
    List<Recipe> pool = withPhoto.size() >= 2 ? withPhoto : dishesOnly;
    if (pool.size() <= 2) return pool;
    List<Recipe> filtered = new ArrayList<>(pool);
    for (int i = 0; i < Math.min(2, dishesOnly.size()); i++) filtered.remove(dishesOnly.get(i));
    return filtered.isEmpty() ? pool : filtered;
  }

  private void renderHero(
      FrameLayout slot, TextView count, List<Recipe> candidates,
      Runnable onPickChange, Runnable[] heroRefresh) {
    slot.removeAllViews();
    Recipe r = candidates.get(heroIndex % candidates.size());
    LinearLayout hero = box(null, true);
    hero.setBackground(theme.heroCardDrawable(dp(12)));
    theme.applyShadow(hero, dp(2));
    hero.setMinimumHeight(dp(42));
    pad(hero, 8, 6);
    FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(-1, -2);
    hlp.bottomMargin = dp(6);
    slot.addView(hero, hlp);
    if (!r.images.isEmpty() || BuiltinRecipes.coverAsset(r) != null) {
      FrameLayout thumb = photo(hero, r, finishedPhoto(r), 40, 30, 7);
      if (theme.framedCard) thumb.setForeground(theme.shape(Color.TRANSPARENT, dp(7), theme.border, dp(1)));
      hero.addView(new Space(this), dp(6), 1);
    }
    TextView badge = label(hero, "✦ 灵感", 11, theme.accent);
    badge.setTypeface(Typeface.DEFAULT_BOLD); badge.setSingleLine();
    badge.setGravity(Gravity.CENTER);
    badge.setLineSpacing(0, 1); badge.setIncludeFontPadding(false);
    badge.setBackground(theme.shape(Theme.withAlpha(theme.surface, theme.dark ? 0x30 : 0xB8), dp(8), 0, 0));
    pad(badge, 6, 4);
    hero.addView(new Space(this), dp(6), 1);
    TextView nameView = label(hero, r.name(), 13, theme.ink);
    nameView.setTypeface(Typeface.DEFAULT_BOLD);
    nameView.setSingleLine(); nameView.setEllipsize(TextUtils.TruncateAt.END);
    nameView.setGravity(Gravity.CENTER_VERTICAL);
    nameView.setLineSpacing(0, 1); nameView.setIncludeFontPadding(false);
    grow(nameView);
    hero.addView(new Space(this), dp(6), 1);
    FrameLayout swap = new FrameLayout(this);
    swap.setTag("hero_swap");
    swap.setBackground(theme.ripple(theme.dark ? Theme.withAlpha(Color.WHITE, 0x16) : theme.surface, dp(15), Theme.withAlpha(theme.border, theme.dark ? 0x80 : 0x60), dp(1)));
    theme.applyShadow(swap, dp(1));
    swap.setContentDescription("换一换");
    swap.addView(drawing(14, theme.warmInk), new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
    hero.addView(swap, new LinearLayout.LayoutParams(dp(30), dp(30)));
    swap.setOnClickListener(v -> {
      v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
      heroIndex = (heroIndex + 1) % candidates.size();
      renderHero(slot, count, candidates, onPickChange, heroRefresh);
      if (slot.getChildCount() > 0) {
        View card = slot.getChildAt(0);
        card.setAlpha(0.55f); card.animate().alpha(1f).setDuration(160).start();
        View btn = card.findViewWithTag("hero_swap");
        if (btn != null) { btn.setRotation(-180f); btn.animate().rotation(0f).setDuration(240).start(); }
      }
    });
    hero.addView(new Space(this), dp(6), 1);
    TextView planBtn = label(hero, "✦ 配一桌", 12, theme.warmInk);
    planBtn.setSingleLine(); planBtn.setGravity(Gravity.CENTER);
    planBtn.setLineSpacing(0, 1); planBtn.setIncludeFontPadding(false);
    planBtn.setTypeface(Typeface.DEFAULT_BOLD);
    planBtn.setMinHeight(dp(30));
    planBtn.setBackground(theme.tactileRipple(theme.warmSoft, dp(15)));
    pad(planBtn, 9, 0);
    theme.applyShadow(planBtn, dp(1));
    planBtn.setOnClickListener(v -> autoMenuDialog(this::home));
    hero.setOnClickListener(v -> detail(r));
  }

  private static final class HomeCard {
    final Recipe r; final String[] dish; final boolean tip, collection, fridgeHit;
    final String display, pillText, sub, pickId; final int coverIdx, hitCount, missingCount;
    HomeCard(Recipe r, String[] dish, boolean tip, boolean collection, String display,
        String pillText, String sub, int coverIdx, String pickId, int hitCount) {
      this(r, dish, tip, collection, display, pillText, sub, coverIdx, pickId, hitCount, 0);
    }
    HomeCard(Recipe r, String[] dish, boolean tip, boolean collection, String display,
        String pillText, String sub, int coverIdx, String pickId, int hitCount, int missingCount) {
      this.r = r; this.dish = dish; this.tip = tip; this.collection = collection; this.display = display;
      this.pillText = pillText; this.sub = sub; this.coverIdx = coverIdx; this.pickId = pickId;
      this.hitCount = hitCount; this.missingCount = missingCount; this.fridgeHit = hitCount > 0;
    }
  }

  private final class CardHolder {
    final LinearLayout tile; final FrameLayout heart, pick;
    final ImageView img; final View scrim; final TextView pill, title, meta;
    CardHolder(LinearLayout parent, int imgHeight) {
      tile = box(parent, false); grow(tile);
      applySoftCard(tile, 15, 4); tile.setClipToOutline(true);
      FrameLayout frame = new FrameLayout(Main.this);
      tile.addView(frame, -1, dp(imgHeight));
      bg(frame, theme.placeholderBg, 0); frame.setClipToOutline(true);
      int psz = dp(50);
      frame.addView(drawing(3, theme.placeholderIcon), new FrameLayout.LayoutParams(psz, psz, Gravity.CENTER));
      img = new ImageView(Main.this); img.setScaleType(ImageView.ScaleType.CENTER_CROP);
      frame.addView(img, -1, -1);
      scrim = new View(Main.this);
      scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
          new int[] {0x00000000, theme.dark ? 0x9E000000 : 0x7A1E140D}));
      frame.addView(scrim, new FrameLayout.LayoutParams(-1, dp(Math.max(40, imgHeight * 2 / 5)), Gravity.BOTTOM));
      pill = new TextView(Main.this);
      if (theme.framedCard) {
        pill.setTextSize(10); pill.setTextColor(Color.WHITE); pill.setMaxLines(1); pill.setEllipsize(TextUtils.TruncateAt.END);
        bg(pill, 0x55000000, 10); pad(pill, 7, 2);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        plp.setMargins(dp(7), 0, dp(7), dp(7)); frame.addView(pill, plp);
      } else pill.setVisibility(View.GONE);
      heart = new FrameLayout(Main.this); frame.addView(heart, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END));
      LinearLayout caption = box(tile, true);
      caption.setPadding(dp(8), dp(6), dp(2), dp(6));
      LinearLayout tools = box(caption, false); grow(tools);
      title = label(tools, "", 15, theme.ink); title.setTypeface(Typeface.DEFAULT_BOLD); title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
      meta = label(tools, "", theme.framedCard ? 11 : 12, theme.muted); meta.setMaxLines(1); meta.setEllipsize(TextUtils.TruncateAt.END);
      pick = new FrameLayout(Main.this); caption.addView(pick, dp(42), dp(44));
    }
  }

  private final class HomeAdapter extends BaseAdapter {
    final TextView count; final FrameLayout heroWrap; final ListView lv;
    final ScrollView emptyScroll; final LinearLayout emptyBox;
    final List<HomeCard[]> rows = new ArrayList<>();
    final Runnable[] heroRefresh = new Runnable[1];
    final int imgHeight = Math.min(190, (getResources().getConfiguration().screenWidthDp - 30) * 13 / 40);

    HomeAdapter(TextView count, FrameLayout heroWrap, ListView lv, ScrollView emptyScroll, LinearLayout emptyBox) {
      this.count = count; this.heroWrap = heroWrap; this.lv = lv; this.emptyScroll = emptyScroll; this.emptyBox = emptyBox;
    }

    @Override public int getCount() { return rows.size(); }
    @Override public HomeCard[] getItem(int pos) { return rows.get(pos); }
    @Override public long getItemId(int pos) { return pos; }

    @Override public View getView(int pos, View cv, ViewGroup parent) {
      CardHolder[] h;
      if (cv == null) {
        LinearLayout wrap = box(null, false); wrap.setPadding(dp(2), dp(2), dp(2), dp(11));
        LinearLayout line = box(wrap, true); line.setGravity(Gravity.TOP);
        noClip(wrap); noClip(line);
        CardHolder left = new CardHolder(line, imgHeight);
        line.addView(new Space(Main.this), dp(8), 1);
        h = new CardHolder[] {left, new CardHolder(line, imgHeight)};
        wrap.setTag(h); cv = wrap;
      } else h = (CardHolder[]) cv.getTag();
      HomeCard[] pair = rows.get(pos);
      bindCard(h[0], pair[0]); bindCard(h[1], pair[1]);
      return cv;
    }

    private void renderHeart(FrameLayout heart, boolean starred) {
      heart.removeAllViews();
      if (simple || theme.framedCard) { View d = new View(Main.this); bg(d, 0x55000000, 14); heart.addView(d, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)); }
      heart.addView(drawing(starred ? 6 : 5, starred ? theme.warm : Color.WHITE),
          new FrameLayout.LayoutParams(dp(theme.framedCard ? 18 : 20), dp(theme.framedCard ? 18 : 20), Gravity.CENTER));
      heart.setContentDescription(starred ? "取消收藏" : "收藏");
    }

    private void bindCard(CardHolder h, HomeCard c) {
      if (c == null) { h.tile.setVisibility(View.INVISIBLE); h.img.setTag(null); h.img.setImageBitmap(null); h.tile.setOnClickListener(null); return; }
      h.tile.setVisibility(View.VISIBLE);
      boolean hasPhoto = (c.coverIdx >= 0 && c.coverIdx < c.r.images.size())
          || BuiltinRecipes.coverAsset(c.r) != null;
      h.scrim.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
      if (hasPhoto) bindThumb(h.img, c.r, c.coverIdx);
      else { h.img.setTag(null); h.img.setImageBitmap(null); }
      if (theme.framedCard) { h.pill.setVisibility(View.VISIBLE); h.pill.setText(c.pillText); }
      renderHeart(h.heart, c.tip ? c.r.star : c.r.starred(c.dish));
      h.heart.setOnClickListener(v -> toggleStar(c.r, c.tip ? null : c.dish, () -> {
        boolean starred = c.tip ? c.r.star : c.r.starred(c.dish);
        if (favorites) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); rebuild(); }
        else { renderHeart(h.heart, starred); popFeedback(v, starred); }
      }));
      h.title.setText(c.display);
      h.meta.setVisibility(c.r.isBuiltin() || !simple && !c.sub.isEmpty() ? View.VISIBLE : View.GONE);
      if (c.r.isBuiltin() || !c.sub.isEmpty()) {
        h.meta.setMaxLines(c.fridgeHit ? 2 : 1);
        h.meta.setText(c.r.isBuiltin() ? "内置 · " + (c.sub.isEmpty() || simple ? "HowToCook" : c.sub) : c.sub);
        h.meta.setTextColor(c.fridgeHit ? (c.missingCount == 0 ? theme.accent : theme.warmInk) : theme.muted);
      }
      if (c.tip) { h.pick.setVisibility(View.GONE); h.tile.setOnClickListener(v -> detail(c.r)); return; }
      h.pick.setVisibility(View.VISIBLE);
      int meal = activePickMeal();
      boolean on = isDishPicked(meal, c.pickId, c.collection, c.r.dir.getName());
      h.pick.removeAllViews();
      noClip(h.pick);
      TextView knob = new TextView(Main.this);
      knob.setGravity(Gravity.CENTER); knob.setIncludeFontPadding(false); knob.setTypeface(mediumTitle());
      if (on) {
        knob.setText("✓"); knob.setTextSize(16); knob.setTextColor(theme.onAccent);
        knob.setBackground(theme.tactileRipple(theme.accent, dp(15)));
        theme.applyAccentShadow(knob, dp(2));
      } else {
        knob.setText("+"); knob.setTextSize(19); knob.setTextColor(theme.accent);
        knob.setBackground(theme.ripple(theme.dark ? Theme.mix(theme.surface, Color.WHITE, 0.06f) : theme.surface, dp(15),
            Theme.withAlpha(theme.accent, theme.dark ? 0x55 : 0x35), dp(1)));
        theme.applyShadow(knob, dp(1));
      }
      h.pick.addView(knob, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
      h.pick.setBackground(theme.ripple(Color.TRANSPARENT, dp(22), 0, 0));
      String mn = mealName(meal);
      h.pick.setContentDescription(c.collection ? "选择合集加入" + mn : on ? "从" + mn + "移除" : "加入" + mn);
      Runnable changed = () -> {
        notifyDataSetChanged();
        if (homeMealRefresh != null) homeMealRefresh.run();
        if (heroRefresh[0] != null) heroRefresh[0].run();
        if (count != null) selectedBar(count, true);
      };
      h.pick.setOnClickListener(v -> {
        int target = activePickMeal();
        if (c.collection && reviewOldPlan()) return;
        if (c.collection) { chooseDishes(c.r, target, changed); return; }
        boolean add = !mealPicked[target].contains(c.pickId);
        toggleMealDish(target, c.pickId);
        changed.run(); popFeedback(h.pick, add);
      });
      h.tile.setOnClickListener(v -> { if (c.dish == null) detail(c.r); else detail(c.r, c.dish, Main.this::home, false, ""); });
    }

    void rebuild() {
      rows.clear(); heroWrap.removeAllViews(); heroRefresh[0] = null; emptyBox.removeAllViews();
      if (!store.isReady() && book.isEmpty()) {
        if (emptyScroll != null) { lv.setVisibility(View.GONE); emptyScroll.setVisibility(View.VISIBLE); }
        else { lv.setVisibility(View.VISIBLE); emptyBox.setPadding(dp(12), 0, dp(12), dp(24)); }
        gap(emptyBox, 48);
        label(emptyBox, "正在加载菜谱…", 16, theme.muted).setGravity(Gravity.CENTER);
        notifyDataSetChanged(); return;
      }
      String q = query.trim().toLowerCase(Locale.ROOT);
      List<HomeCard> cards = new ArrayList<>(); int total = 0;
      if (homeTips) {
        String[] terms = searchTerms(q);
        for (Recipe r : book) {
          if (!r.isTip()) continue; total++;
          if (favorites && !r.star) continue;
          if (!homeTag.isEmpty() && !Recipe.splitTags(r.tag).contains(homeTag)) continue;
          String display = r.name(), type = r.type(display);
          if (!homeTipType.equals("全部") && !homeTipType.equals(type)) continue;
          List<String[]> pts = r.tipPoints();
          if (terms.length > 0) {
            StringBuilder hay = new StringBuilder(display).append(' ').append(r.searchableTitle()).append(' ').append(type)
                .append(' ').append(r.tag).append(' ').append(r.text).append(' ').append(r.photoText());
            for (String[] pt : pts) hay.append(' ').append(pt[0]).append(' ').append(pt[1]);
            if (!containsAll(hay.toString(), terms)) continue;
          }
          String sub = pts.isEmpty() ? (!r.tag.isEmpty() ? r.tag : type) : pts.size() + " 条要点";
          if (!pts.isEmpty() && !r.tag.isEmpty() && !type.equals(r.tag)) sub += " · " + r.tag;
          cards.add(new HomeCard(r, null, true, false, display, type, sub, r.images.isEmpty() ? -1 : 0, "", 0));
        }
      } else {
        for (Recipe r : book) if (!r.isTip()) total++;
        Set<String> fridge = homeFridge ? Fridge.load(Main.this) : Collections.emptySet();
        boolean useFridge = homeFridge && !fridge.isEmpty();
        if (!simple && theme.heroCard && q.isEmpty() && !favorites && !useFridge && homeType.equals("全部") && homeSource.equals("全部来源") && homeSort == 0 && homeTag.isEmpty() && total >= 2)
          renderHero(heroWrap, count, heroCandidates(), this::notifyDataSetChanged, heroRefresh);
        List<Recipe> ordered = book;
        if (homeSort == 1) { ordered = new ArrayList<>(book); ordered.sort((a, b) -> Integer.compare(b.totalCookCount(), a.totalCookCount())); }
        for (Recipe r : ordered) {
          if (r.isTip() || (!homeTag.isEmpty() && !Recipe.splitTags(r.tag).contains(homeTag))) continue;
          List<String[]> ds = r.children(), matched = matches(r, ds, q, homeType, favorites, homeSource, useFridge);
          if (homeSort == 2) matched.removeIf(d -> !CookPlan.isQuickDish(estMins(r, d)));
          for (String[] dish : matched) {
            Fridge.Match fm = useFridge ? Fridge.evaluate(fridge, store.ingredients(r, dish)) : null;
            if (fm != null && !fm.accepts(homeFridgeMode)) continue;
            boolean collection = dish == null && !ds.isEmpty();
            String display = dish == null ? r.name() : dish[0], type = dish == null ? r.type(display) : Import.type(display, dish[1]);
            String sub = fm != null ? fm.summary() : theme.framedCard
                ? (dish != null ? r.name() : (!r.tag.isEmpty() && !type.equals(r.tag) ? r.tag : ""))
                : ((collection ? "合集 · " + ds.size() + " 道" : type) + (dish != null ? " · " + r.name() : !r.tag.isEmpty() && !type.equals(r.tag) ? "  " + r.tag : ""));
            if (fm == null && homeSort == 1) { int cc = dish == null ? r.totalCookCount() : r.cookCount(dish[4]); if (cc > 0) sub = "已做 " + cc + " 次" + (sub.isEmpty() ? "" : " · " + sub); }
            else if (fm == null && homeSort == 2) { int m = estMins(r, dish); if (m > 0) sub = "约 " + m + " 分钟" + (sub.isEmpty() ? "" : " · " + sub); }
            int cov = dish == null ? finishedPhoto(r) : childCover(r, display, dish[2], ds);
            cards.add(new HomeCard(r, dish, false, collection, display, collection ? "合集 · " + ds.size() + " 道" : type, sub, cov, dish == null ? r.dir.getName() : dish[3], fm == null ? 0 : fm.hits.size(), fm == null ? 0 : fm.missing.size()));
          }
        }
        if (useFridge) cards.sort((a, b) -> { int cmp = Integer.compare(a.missingCount, b.missingCount); return cmp != 0 ? cmp : Integer.compare(b.hitCount, a.hitCount); });
      }
      for (int i = 0; i < cards.size(); i += 2) rows.add(new HomeCard[] {cards.get(i), i + 1 < cards.size() ? cards.get(i + 1) : null});
      if (emptyScroll != null) {
        lv.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
        emptyScroll.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
      } else {
        lv.setVisibility(View.VISIBLE);
        emptyBox.setPadding(rows.isEmpty() ? dp(12) : 0, 0, rows.isEmpty() ? dp(12) : 0, rows.isEmpty() ? dp(24) : 0);
      }
      if (rows.isEmpty()) {
        gap(emptyBox, 38);
        boolean fridgeEmpty = !homeTips && homeFridge && total > 0;
        label(emptyBox, homeTips ? (total == 0 ? "先收下第一条做饭技巧" : "没有匹配的做饭技巧")
            : total == 0 ? "先收下第一道喜欢的菜" : fridgeEmpty ? (homeFridgeMode == Fridge.MODE_ALL ? "冰箱食材暂未匹配到菜谱" : "暂无" + Fridge.modeLabel(homeFridgeMode) + "的菜谱") : "没有匹配的菜谱", 21, theme.ink);
        gap(emptyBox, 10);
        label(emptyBox, simple ? (total == 0 ? "点右上角「＋」添加链接、图片或手写菜谱。" : favorites && q.isEmpty() ? "点菜谱图片右上角的爱心，就能在这里找到它。" : "试试其他分类或关键词。") : homeTips ? (total == 0 ? "点右上角「＋」粘贴小红书技巧链接或文字，做菜时会自动关联提醒。" : "换个关键词，或查看全部技巧。")
            : total == 0 ? "在小红书复制分享文案，点右上角「＋」导入。也可以从系统分享面板发送给家常菜谱。"
            : fridgeEmpty ? (homeFridgeMode == Fridge.MODE_ALL ? "可补充冰箱食材，或关闭「看冰箱做菜」查看全部。" : "可补充冰箱食材，或在筛选中切回「全部命中」。") : "换个关键词，或查看全部菜谱。", 16, theme.muted);
        if (simple && total == 0) action(emptyBox, "导入菜谱", true, Main.this::addPage);
        if (fridgeEmpty) { gap(emptyBox, 6); action(emptyBox, "管理冰箱食材", true, () -> Fridge.showDialog(Main.this, theme, Main.this::home)); }
        if (!simple && total > 0) action(emptyBox, "清除筛选", false, () -> {
          query = ""; favorites = false; homeTag = ""; homeFridge = false; homeFridgeMode = Fridge.MODE_ALL;
          homeScrollPos = homeScrollTop = 0;
          if (homeTips) homeTipType = "全部"; else { homeType = "全部"; homeSource = "全部来源"; homeSort = 0; }
          home();
        });
      }
      notifyDataSetChanged();
    }
  }

  static boolean containsAll(String hay, String[] terms) {
    String lower = hay.toLowerCase(Locale.ROOT);
    for (String t : terms) if (!lower.contains(t)) return false;
    return true;
  }

  static String[] searchTerms(String q) {
    String norm = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
    return norm.isEmpty() ? new String[0] : norm.split("[\\s，,、+＋]+");
  }

  // null 表示整篇。普通浏览只列整篇，搜索、分类和收藏可直接打开命中的子菜。
  private List<String[]> matches(Recipe r, List<String[]> ds, String q, String filter, boolean favorites, String source) {
    return matches(r, ds, q, filter, favorites, source, false);
  }

  private List<String[]> matches(Recipe r, List<String[]> ds, String q, String filter, boolean favorites, String source, boolean singleOnly) {
    List<String[]> rows = new ArrayList<>();
    if (!source.equals("全部来源") && r.isBuiltin() != source.equals("内置")) return rows;
    boolean all = filter.equals("全部");
    String type = ds.isEmpty() ? r.type(r.name()) : r.category;
    String meta = r.name() + " " + r.searchableTitle() + " " + r.tag + " " + type;
    String norm = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
    if (simple && !norm.isEmpty() && ds.isEmpty()) meta += editedIngredients(r, "");
    String[] terms = searchTerms(norm);
    boolean multi = terms.length > 1;
    boolean titleHit = multi ? containsAll(meta, terms) : meta.toLowerCase(Locale.ROOT).contains(norm);
    if (singleOnly || favorites || !norm.isEmpty() || !all) for (String[] d : ds) {
      if (favorites && !r.starred(d)) continue;
      String child = Import.type(d[0], d[1]);
      if (!all && !filter.equals(child)) continue;
      String childText = d[0] + " " + d[1] + " " + child;
      if (simple && !norm.isEmpty()) childText += editedIngredients(r, d[4]);
      boolean childHit = multi ? containsAll(childText, terms) : childText.toLowerCase(Locale.ROOT).contains(norm);
      if (childHit || (titleHit && (singleOnly || favorites || !all))) rows.add(d);
    }
    if (singleOnly && !ds.isEmpty()) return rows;
    boolean bodyHit = !titleHit && rows.isEmpty() && (multi
        ? containsAll(meta + " " + r.text + " " + r.photoText(), terms)
        : r.text.toLowerCase(Locale.ROOT).contains(norm) || r.photoText().toLowerCase(Locale.ROOT).contains(norm));
    if ((!favorites || r.star) && (all || filter.equals(type)) && (titleHit || bodyHit))
      rows.add(null);
    return rows;
  }

  private String editedIngredients(Recipe r, String key) {
    StringBuilder names = new StringBuilder();
    List<String[]> rows = r.foods.get(key);
    if (rows != null) for (String[] row : rows) names.append(' ').append(row[1]);
    return names.toString();
  }

  private static void selectDish(Set<String> keys, String key, boolean on) {
    if (!on) { keys.remove(key); return; }
    if (key.contains("#")) {
      String prefix = key.split("#", 2)[0] + "#";
      if (key.endsWith("#all")) keys.removeIf(k -> k.startsWith(prefix) && !k.equals(key));
      else keys.remove(prefix + "all");
    }
    keys.add(key);
  }

  private void chooseDishes(Recipe recipe, int meal, Runnable update) {
    LinkedHashSet<String> set = mealPicked[meal];
    List<String> keys = new ArrayList<>(), names = new ArrayList<>();
    for (Map.Entry<String, String[]> e : choices().entrySet()) {
      String[] item = e.getValue();
      if (!recipe.dir.getName().equals(item[2])) continue;
      if (simple && e.getKey().endsWith("#all")) continue;
      keys.add(e.getKey());
      names.add(item.length > 3 ? item[3] : "整篇合集");
    }
    boolean[] selected = new boolean[keys.size()];
    boolean whole = simple && set.contains(recipe.dir.getName() + "#all");
    for (int i = 0; i < keys.size(); i++) selected[i] = whole || set.contains(keys.get(i));
    theme.dialog(this).setTitle(recipe.name() + " · " + mealName(meal))
        .setMultiChoiceItems(names.toArray(new String[0]), selected, (dialog, index, on) -> {
          String key = keys.get(index);
          if (simple) toggleMealDish(meal, key);
          else { selectDish(set, key, on); if (!on) mealServings[meal].remove(key); savePlan(); }
          for (int i = 0; i < keys.size(); i++)
            ((AlertDialog) dialog).getListView().setItemChecked(i, set.contains(keys.get(i)));
          update.run();
        }).setPositiveButton("完成", null).show();
  }

  void cover(LinearLayout parent, Recipe r, int index, boolean large) {
    FrameLayout frame = new FrameLayout(this);
    parent.addView(frame, large ? -1 : dp(64), dp(large ? 142 : 64));
    bg(frame, theme.placeholderBg, large ? 0 : 13);
    frame.setClipToOutline(true);
    int size = dp(large ? 50 : 28);
    frame.addView(drawing(3, theme.placeholderIcon), new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
    if ((index < 0 || index >= r.images.size()) && BuiltinRecipes.coverAsset(r) == null) return;
    ImageView photo = new ImageView(this) {
      protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        bindThumb(this, r, index);
      }
      protected void onDetachedFromWindow() {
        setTag(null);
        setImageBitmap(null);
        super.onDetachedFromWindow();
      }
    };
    photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
    frame.addView(photo, -1, -1);
  }

  void thumb(LinearLayout row, Recipe r, int i) {
    ImageView v = new ImageView(this);
    v.setScaleType(ImageView.ScaleType.CENTER_CROP);
    bg(v, theme.accentSoft, 12);
    v.setClipToOutline(true);
    row.addView(v, dp(86), dp(86));
    v.post(() -> { if (v.isAttachedToWindow()) bindThumb(v, r, i); });
  }

  private String coverAsset(Recipe r, int i) {
    return i >= 0 && i < r.images.size() ? null : BuiltinRecipes.coverAsset(r);
  }

  private void bindThumb(ImageView v, Recipe r, int i) {
    boolean user = i >= 0 && i < r.images.size();
    String asset = user ? null : BuiltinRecipes.coverAsset(r);
    if (!user && asset == null) { v.setTag(null); v.setImageBitmap(null); return; }
    String key = user ? r.dir.getName() + "/" + r.images.get(i) : "asset:" + asset;
    v.setTag(key);
    Bitmap hit = thumbs.get(key);
    if (hit != null) { v.setImageBitmap(hit); return; }
    v.setImageBitmap(null);
    if (photoPool.isShutdown()) return;
    android.content.res.AssetManager assets = user ? null : getAssets();
    try {
      photoPool.execute(() -> {
        Bitmap b = user ? r.bitmap(i, 384) : BuiltinRecipes.decodeCover(assets, asset, 384);
        if (b != null) thumbs.put(key, b);
        runOnUiThread(() -> {
          if (b != null && !isFinishing() && !isDestroyed()
              && v.isAttachedToWindow() && key.equals(v.getTag()))
            v.setImageBitmap(b);
        });
      });
    } catch (RejectedExecutionException ignored) {}
  }

  private Recipe newImportItem(int mode) {
    Recipe r = newRecipe();
    if (mode == 2) r.kind = "tip";
    return r;
  }

  void addPage() {
    importMode = homeTips ? 2 : 0;
    screen(this::home);
    if (simple) {
      bar("导入菜谱", this::home);
      EditText text = input(page, "粘贴分享链接或菜谱文字", "", true);
      gap(page, 8);
      action(page, "导入链接或文字", true, () -> {
        String raw = text.getText().toString();
        if (raw.trim().isEmpty()) text.setError("请先粘贴分享链接或菜谱文字"); else receive(raw, 1);
      });
      label(page, "公开图文会保存到本机，视频先预览。", 14, theme.muted);
      gap(page, 18);
      action(page, "从图片导入", false, () -> { openEditor(newRecipe(), "", null, false); pick(); });
      gap(page, 12);
      action(page, "手动新建", false, () -> editor(newRecipe()));
      return;
    }
    bar("收录菜谱或技巧", this::home);
    LinearLayout modeRow = box(page, true);
    modeRow.setBackground(theme.shape(theme.surfaceAlt, dp(12), theme.border, dp(1)));
    pad(modeRow, 3, 3);
    String[] modeLabels = {"自动识别", "菜谱", "做饭技巧"};
    TextView[] modeBtns = new TextView[3];
    Runnable[] syncText = new Runnable[1];
    Runnable refreshMode = () -> {
      for (int i = 0; i < 3; i++) {
        boolean on = importMode == i;
        TextView b = modeBtns[i];
        b.setTextColor(on ? theme.onAccent : theme.muted);
        b.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        if (on) bg(b, theme.accent, 9);
        else b.setBackground(null);
      }
      if (syncText[0] != null) syncText[0].run();
    };
    for (int i = 0; i < 3; i++) {
      final int mode = i;
      TextView b = label(modeRow, modeLabels[i], 14, theme.muted);
      b.setGravity(Gravity.CENTER);
      b.setMinHeight(dp(34));
      pad(b, 6, 4);
      grow(b);
      b.setOnClickListener(x -> { importMode = mode; refreshMode.run(); });
      modeBtns[i] = b;
    }
    gap(page, 12);
    label(page, "从分享链接导入", 24, theme.ink);
    gap(page, 10);
    EditText v = input(page, "粘贴小红书或抖音分享文案、链接…", "", true);
    action(page, "识别链接并导入", true, () -> receive(v.getText().toString(), importMode));
    gap(page, 8);
    TextView clipBtn = action(page, "从剪贴板导入文字", false, () -> importClipboard(importMode));
    syncText[0] = () -> clipBtn.setText(importMode == 2 ? "从剪贴板导入文字技巧" : importMode == 1 ? "从剪贴板导入文字菜谱" : "从剪贴板导入文字菜谱或技巧");
    refreshMode.run();
    gap(page, 12);
    label(page, "图文自动保存，视频先在本机识别，预览后手动保存。仅支持公开内容。", 14, theme.muted);
    gap(page, 12);
    action(page, "视频导入设置", false, this::videoSettings);
    gap(page, 28);
    pair(
        page,
        "手动新建",
        () -> editor(newImportItem(importMode)),
        "从相册选择",
        () -> {
          openEditor(newImportItem(importMode), "", null, false);
          pick();
        });
  }

  private void importClipboard(int mode) {
    String raw = "";
    try {
      android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
      ClipData clip = cm == null ? null : cm.getPrimaryClip();
      if (clip != null && clip.getItemCount() > 0) {
        CharSequence cs = clip.getItemAt(0).coerceToText(this);
        if (cs != null) raw = cs.toString();
      }
    } catch (Exception ignored) {}
    if (raw.trim().isEmpty()) { say("剪贴板为空，请先复制内容或链接"); return; }
    receive(raw, mode);
  }

  private void previewPlainText(String raw, int mode) {
    String firstLine = "";
    for (String line : raw.split("[\\r\\n]+")) {
      String t = line.trim();
      if (!t.isEmpty()) { firstLine = t; break; }
    }
    boolean asTip = mode == 2 || (mode == 0 && Import.looksLikeTip(firstLine, raw));
    if (asTip) {
      String tipName = Import.tipTitle(firstLine, raw);
      String title = tipName.isEmpty() ? "未命名技巧" : tipName;
      String cat = Import.tipType(title, raw);
      String saveCat = "其他".equals(cat) ? "" : cat;
      List<String[]> pts = Import.tipPoints(title, raw, Collections.emptyList(), Collections.emptyMap());
      String snippet = raw.trim().length() > 140 ? raw.trim().substring(0, 140) + "…" : raw.trim();
      String msg = "标题：" + title + "\n分类：" + cat + "\n识别到：" + pts.size() + " 条要点"
          + (snippet.isEmpty() ? "" : "\n\n" + snippet);
      theme.dialog(this).setTitle("识别到做饭技巧").setMessage(msg).setNegativeButton("取消", null)
          .setNeutralButton("编辑微调", (d, w) -> {
            Recipe r = newImportItem(2); r.title = title; r.category = saveCat; r.text = raw.trim(); editor(r);
          })
          .setPositiveButton("直接保存", (d, w) -> {
            Recipe r = newImportItem(2); r.title = title; r.category = saveCat; r.text = raw.trim();
            try { r.save(); } catch (Exception e) { say("保存失败，请检查存储空间后重试"); return; }
            onRecipeChanged(r); detail(r); say("已保存做饭技巧");
          }).show();
      return;
    }
    Import.ParsedText p = Import.parsePlainText(raw);
    String title = p.title.isEmpty() ? "未命名菜谱" : p.title;
    String cat = "其他".equals(p.category) ? "" : p.category;
    String snippet = p.text.length() > 140 ? p.text.substring(0, 140) + "…" : p.text;
    String msg = "菜名：" + title + "\n分类：" + p.category + "\n识别到：" + p.foodCount + " 项食材 · " + p.stepCount + " 个步骤"
        + (snippet.isEmpty() ? "" : "\n\n" + snippet);
    theme.dialog(this).setTitle("识别到文字菜谱").setMessage(msg).setNegativeButton("取消", null)
        .setNeutralButton("编辑微调", (d, w) -> {
          Recipe r = newRecipe(); r.title = p.title; r.category = cat; r.text = p.text; editor(r);
        })
        .setPositiveButton("直接保存", (d, w) -> {
          Recipe r = newRecipe(); r.title = title; r.category = cat; r.text = p.text;
          try { r.save(); } catch (Exception e) { say("保存失败，请检查存储空间后重试"); return; }
          onRecipeChanged(r); detail(r); say("已保存文字菜谱");
        }).show();
  }

  void receive(String raw) {
    receive(raw, simple ? 1 : 0);
  }

  void receive(String raw, int mode) {
    receive(raw, mode, false);
  }

  private void receive(String raw, int mode, boolean preview) {
    if (simple && raw != null && raw.contains(SHARE_PRE)) { promptImportShare(extractShareToken(raw)); return; }
    String link = Import.link(raw);
    if (link.isEmpty()) {
      if (raw == null || raw.trim().isEmpty()) { editor(newImportItem(mode)); return; }
      previewPlainText(raw, mode);
      return;
    }
    screen(this::home);
    LinearLayout loading = page;
    gap(page, 55);
    label(page, mode == 2 ? "正在整理做饭技巧…" : "正在整理内容…", 25, theme.ink);
    gap(page, 12);
    TextView state = label(page, "读取分享页面，请稍候", 16, theme.muted);
    page.addView(new ProgressBar(this));
    TextView cancel = action(page, "取消", false, back);
    Import a = new Import();
    worker.execute(() -> {
      boolean loaded;
      String errMsg = "";
      try {
        a.load(link);
        loaded = true;
      } catch (Exception e) {
        loaded = false;
        errMsg = readableChineseError(e);
      }
      boolean ok = loaded;
      String failHint = errMsg;
      runOnUiThread(() -> {
        if (isDestroyed() || loading != page) return;
        Recipe r = newImportItem(mode);
        r.url = link;
        r.id = a.id;
        r.videoSource = a.video;
        r.title = a.title.isEmpty() ? raw.substring(0, raw.indexOf(link)).trim() : a.title;
        r.text = a.text;
        if (mode == 0 && Import.looksLikeTip(r.title, r.text)) r.kind = "tip";
        for (Recipe old : book) {
          if (simple && old.isTip()) continue;
          if (!link.equals(old.url) && (a.id.isEmpty() || !a.id.equals(old.id))) continue;
          if (preview) {
            home();
            collectedLink(old);
            return;
          }
          if (ok && a.video) {
            theme.dialog(this).setTitle("已收录同一来源")
                .setMessage("《" + old.name() + "》可能只保存了封面。重新导入视频会另存为新菜谱。")
                .setNegativeButton("查看原菜谱", (d, w) -> detail(old))
                .setPositiveButton("另存一份", (d, w) -> importVideo(a, r, mode == 0))
                .setOnCancelListener(d -> home()).show();
            return;
          }
          if (!a.video && !old.videoSource && !localVideo(old).isFile() && needsReading(old)) {
            supplement(old);
            return;
          }
          if (!old.images.isEmpty() || localVideo(old).isFile()) {
            say("已经收录，已打开原" + (old.isTip() ? "技巧" : "菜谱"));
            detail(old);
            return;
          }
        }
        if (!ok) {
          editor(r);
          say(failHint.isEmpty() ? "无法读取页面，已保留链接，可补充正文或图片" : failHint);
        } else if (a.video) importVideo(a, r, mode == 0);
        else {
          cancel.setVisibility(View.GONE);
          importPhotos(a, r, state, mode == 0, preview);
        }
      });
    });
  }

  private static String readableChineseError(Throwable e) {
    if (e == null) return "";
    String msg = e.getMessage();
    if (msg == null) return "";
    msg = msg.trim();
    if (msg.isEmpty() || msg.length() > 120) return "";
    for (int i = 0; i < msg.length(); i++) {
      char c = msg.charAt(i);
      if (c >= '\u4e00' && c <= '\u9fff') return msg;
    }
    return "";
  }

  void importPhotos(Import a, Recipe r, TextView state) {
    importPhotos(a, r, state, false, false);
  }

  private void importPhotos(Import a, Recipe r, TextView state, boolean autoDetect, boolean preview) {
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
            if (!preview && (!r.images.isEmpty() || !r.text.isEmpty())) {
              r.save();
              onRecipeChanged(r);
              saved = true;
            }
          } catch (Exception ignored) {
          }
          String result = (preview || saved) && !a.video && !r.images.isEmpty()
              ? readPhotos(r, state, null, preview) : "";
          if ((preview || saved) && autoDetect && !r.isTip() && !r.readings.isEmpty()
              && Import.looksLikeTip(r.title, r.text, new ArrayList<>(r.readings.values()))) {
            r.kind = "tip";
            if (!preview) {
              try { r.save(); onRecipeChanged(r); }
              catch (Exception ignored) { r.kind = ""; }
            }
          }
          boolean autoTip = autoDetect && r.isTip();
          int missing = lost;
          boolean ok = saved;
          runOnUiThread(
              () -> {
                busy = false;
                if (preview) {
                  if (isDestroyed()) { r.clean(true); return; }
                  importPreview = r;
                  editor(r, "剪贴板导入预览，请核对后点保存收录。"
                      + (missing == 0 ? "" : "缺少 " + missing + " 张图片。") + result);
                  return;
                }
                if (isDestroyed()) return;
                if (ok) {
                  detail(r, result);
                  say((missing == 0 ? "已保存到本机" : "已保存，缺少 " + missing + " 张图，可在编辑中补充")
                      + (result.isEmpty() ? "" : "，" + result)
                      + (autoTip ? "，已按做饭技巧收录，可在右上角菜单切换" : ""));
                } else {
                  editor(r);
                  say("未能自动保存，已保留链接，可补充正文或图片");
                }
              });
        });
  }

  boolean needsReading(Recipe r) {
    return (!r.readings.isEmpty() || r.id.startsWith("xhs:") || r.id.startsWith("dy:")
        || r.videoSource || localVideo(r).isFile())
        && !r.readings.keySet().containsAll(r.images);
  }

  String readPhotos(Recipe r, TextView state) {
    return readPhotos(r, state, null);
  }

  String readPhotos(Recipe r, TextView state, String redoImage) {
    return readPhotos(r, state, redoImage, false);
  }

  private String readPhotos(Recipe r, TextView state, String redoImage, boolean preview) {
    Map<String, String> added = new HashMap<>();
    String reason = r.readings.isEmpty() ? "未读到清晰的中文，请查看原图或在编辑中补充做法"
        : "本次未读到清晰的中文，已保留已有文字";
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
          boolean video = image.startsWith("frame-") || r.videoSource || localVideo(r).isFile();
          String text = image.startsWith("photo-") ? ocr.readPage(bitmap).trim() : ocr.readPhoto(bitmap, video);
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
    if (worker.isShutdown() || Thread.currentThread().isInterrupted()) return "";
    if (added.isEmpty()) return reason;
    String old = redoImage == null ? null : r.readings.get(redoImage);
    r.readings.putAll(added);
    try {
      if (!preview) {
        r.save();
        onRecipeChanged(r);
      }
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
    label(page, redoImage == null ? "补识别图片文字" : "重新识别图片文字", 25, theme.ink);
    TextView state = label(page, "准备离线识别…", 16, theme.muted);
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
    theme.dialog(this).setTitle("视频导入设置")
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
    importVideo(a, r, false);
  }

  void importVideo(Import a, Recipe r, boolean autoDetect) {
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
    label(page, r.isTip() ? "导入视频技巧" : "导入视频菜谱", 25, theme.ink);
    gap(page, 12);
    TextView state = label(page, "准备下载视频…", 16, theme.muted);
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
        result = VideoFrames.extract(this, file, r, shots, ocr, cancelled, progress, autoDetect);
      } catch (Exception e) {
        String detailErr = downloaded ? "" : readableChineseError(e);
        if (detailErr.endsWith("。")) detailErr = detailErr.substring(0, detailErr.length() - 1);
        result = downloaded ? "视频识别未完成" : wifi && e instanceof CancellationException
            ? "仅允许 Wi-Fi 下载，请连接后重新导入"
            : !detailErr.isEmpty() ? detailErr : "视频下载失败";
      } finally {
        if (!keep || !downloaded) file.delete();
      }
      String summary = result;
      runOnUiThread(() -> {
        if (cancelled.getAsBoolean()) {
          r.clean(true);
          return;
        }
        importPreview = r;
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
    detail(r, null, this::home, false, result);
  }

  private Runnable detailActions(LinearLayout head, Recipe r, String[] dish, boolean readOnly) {
    if (!readOnly) {
      FrameLayout edit = new FrameLayout(this);
      edit.setContentDescription("编辑");
      edit.setBackground(theme.ripple(Color.TRANSPARENT, dp(24), 0, 0));
      edit.addView(drawing(13, theme.accent), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
      edit.setOnClickListener(v -> editor(r, "", dish));
      head.addView(edit, new LinearLayout.LayoutParams(dp(44), dp(44)));
    }
    if (simple) {
      if (!readOnly) icon(head, "⋯", "更多").setOnClickListener(v -> menu(r, dish, false, v));
      return () -> {};
    }
    TextView heart = readOnly ? null : icon(head, "", "");
    icon(head, "⋯", "更多").setOnClickListener(v -> menu(r, dish, readOnly, v));
    if (readOnly) return () -> {};
    Runnable star = () -> {
      heart.setText(r.starred(dish) ? "♥" : "♡");
      heart.setTextColor(r.starred(dish) ? theme.warm : theme.accent);
      heart.setContentDescription(r.starred(dish) ? "取消收藏" : "收藏");
    };
    heart.setOnClickListener(v -> toggleStar(r, dish, star));
    return star;
  }

  private void toggleStar(Recipe r, String[] dish, Runnable changed) {
    try { r.toggleStar(dish); onRecipeChanged(r); }
    catch (Exception e) { say("保存失败"); return; }
    changed.run();
  }

  private void pulse(View v) { UiKit.pulse(v); }

  private int dishImage(Recipe r, int count, int number) {
    return r.images.size() == count + 1 ? number : 0;
  }

  private void servingDialog(Recipe r, String key, String hint, Runnable refresh) {
    servingDialog(r, key, hint, r.servings.get(key), "仅换算明确用量，调味料请酌量添加。原文和图片保持不变。", pair -> {
      try { r.setServings(key, pair); onRecipeChanged(r); }
      catch (Exception e) { say("保存失败，请检查存储空间后重试"); return; }
      refresh.run();
    });
  }

  private void servingDialog(Recipe r, String key, String hint, int[] old, String tip,
      java.util.function.Consumer<int[]> onSave) {
    LinearLayout form = box(null, false);
    pad(form, 20, 10);
    label(form, "原人数", 15, theme.accent);
    EditText base = input(form, "未标明，请确认原人数", old == null ? hint : String.valueOf(old[0]), false);
    label(form, "目标人数", 15, theme.accent);
    EditText target = input(form, "这次几人吃？", old == null ? "" : String.valueOf(old[1]), false);
    base.setInputType(InputType.TYPE_CLASS_NUMBER);
    target.setInputType(InputType.TYPE_CLASS_NUMBER);
    label(form, tip, 14, theme.muted);
    AlertDialog dialog = theme.dialog(this).setTitle("按人数换算").setView(form)
        .setPositiveButton("确定", null).setNegativeButton("取消", null)
        .setNeutralButton(old == null ? null : "重置", null).show();
    View.OnClickListener save = v -> {
      int[] pair = null;
      if (v == dialog.getButton(AlertDialog.BUTTON_POSITIVE)) {
        pair = new int[2];
        for (int i = 0; i < 2; i++) {
          EditText field = i == 0 ? base : target;
          String value = field.getText().toString().trim();
          if (!value.matches("[1-9][0-9]?")) {
            field.setError("请填写 1 至 99 的整数");
            field.requestFocus();
            return;
          }
          pair[i] = Integer.parseInt(value);
        }
      }
      dialog.dismiss();
      onSave.accept(pair);
    };
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(save);
    if (old != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(save);
  }

  void noteDialog(Recipe r, String key, String name, Runnable after) {
    noteDialog(r, key, name, false, after);
  }

  void noteDialog(Recipe r, String key, String name, boolean isTip, Runnable after) {
    String old = r.note(key);
    LinearLayout form = box(null, false); pad(form, 20, 10);
    EditText edit = input(form, isTip ? "记一句使用心得或补充细节…" : "火候、咸淡、下次想怎么调…", old, true); edit.setMinLines(3);
    java.util.function.Consumer<String> save = val -> {
      try { r.setNote(key, val); onRecipeChanged(r); } catch (Exception e) { say("保存失败"); return; }
      if (!val.trim().isEmpty()) say(isTip ? "已保存心得笔记" : "已保存复盘笔记");
      if (after != null) after.run();
    };
    AlertDialog.Builder b = theme.dialog(this).setTitle((isTip ? "心得笔记 · " : "复盘笔记 · ") + name).setView(form)
        .setNegativeButton("取消", null).setPositiveButton("保存", (d, w) -> save.accept(edit.getText().toString()));
    if (!old.isEmpty()) b.setNeutralButton("清空", (d, w) -> save.accept(""));
    b.show();
  }

  private void copyTipText(Recipe r) {
    String title = r.name();
    ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(
        ClipData.newPlainText("技巧文字", Import.formatTipText(title, r.type(title), r.tipPoints(), r.text, r.note(""))));
    say("已复制文字技巧");
  }

  private void switchKind(Recipe r, boolean toTip) {
    String oldKind = r.kind, oldCategory = r.category, oldText = r.text;
    r.kind = toTip ? "tip" : "";
    List<String> valid = toTip ? Recipe.TIP_TYPES : Recipe.TYPES;
    if (!r.category.isEmpty() && !valid.contains(r.category)) r.category = "";
    if (!r.rawText.isEmpty()) {
      r.text = toTip ? VideoFrames.mergeTip(r.rawText, r.videoCaptions)
          : VideoFrames.merge(r.rawText, r.videoCaptions);
    }
    try { r.save(); }
    catch (Exception e) {
      r.kind = oldKind;
      r.category = oldCategory;
      r.text = oldText;
      say("切换失败，请检查存储空间后重试");
      return;
    }
    if (toTip) {
      String id = r.dir.getName();
      CookAssistant.cancelTimers(this, id);
      if (removeRecipeFromMeals(id)) savePlan();
    }
    onRecipeChanged(r);
    say(toTip ? "已转为做饭技巧" : "已转为菜谱");
    detail(r, null, this::home, false, "");
  }

  void showTipPopup(String[] match, Runnable restore) {
    Recipe tip = recipesById().get(match[0]);
    String subj = match[2] == null ? "" : match[2].trim();
    String det = match[3] == null ? "" : match[3].trim();
    int imgIdx = -1;
    try { imgIdx = Integer.parseInt(match[4]); } catch (NumberFormatException ignored) {}
    boolean hasImg = tip != null && imgIdx >= 0 && imgIdx < tip.images.size();
    String title = subj.isEmpty() ? "相关做饭技巧" : subj;
    String msg = (det.isEmpty() ? "" : det + "\n\n") + "来自：" + match[1];
    AlertDialog.Builder b = theme.dialog(this).setTitle(title).setMessage(msg)
        .setNegativeButton("关闭", null);
    if (tip != null) {
      int finalIdx = imgIdx;
      b.setPositiveButton("查看整篇技巧", (d, w) -> detail(tip, null, restore, false, ""));
      if (hasImg) b.setNeutralButton("查看原图", (d, w) -> view(tip, finalIdx, restore));
    }
    b.show();
  }

  private void copyRecipeText(Recipe r, String[] child) {
    boolean whole = child == null;
    String title = whole ? r.name() : child[0], text = whole ? r.text : child[1], key = whole ? "" : child[4];
    Import.Detail d = r.detail(key, whole ? r.title : title, text, r.pages(key, whole ? -1 : Integer.parseInt(child[2])));
    if (r.servings.get(key) != null && !d.empty()) d.adjust(r.servings.get(key));
    ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(
        ClipData.newPlainText("菜谱文字", Import.formatRecipeText(title, d, text, r.note(key))));
    say("已复制文字菜谱，可直接发到微信");
  }

  private void startSingleCooking(Recipe r, String[] child, String title, String text, String servingKey, Runnable back) { startSingleCooking(r, child, title, text, servingKey, back, -1, null); }

  private void startSingleCooking(Recipe r, String[] child, String title, String text, String servingKey, Runnable back,
      int focusDish, String focusText) {
    boolean whole = child == null;
    int img = whole ? finishedPhoto(r) : Integer.parseInt(child[2]);
    String[] item = whole ? new String[] {title, text, r.dir.getName()} : new String[] {title, text, r.dir.getName(), title, child[2], child[4]};
    Import.Detail detail = r.adjusted(item);
    if (detail == null) detail = r.detail(servingKey, whole ? r.title : title, text, r.pages(servingKey, whole ? -1 : img));
    List<Step> steps = CookPlan.parse(title, text, whole ? r.photoText() : "", detail);
    CookAssistant ca = new CookAssistant(this, Collections.singletonList(steps), Collections.singletonList(title),
        Collections.singletonList(whole ? r : r.singleImage(img)),
        Collections.singletonList(img < 0 || r.images.isEmpty() ? -1 : whole ? img : 0),
        "single:" + (whole ? r.dir.getName() : child[3]), Collections.singletonList(r), Collections.singletonList(servingKey), back);
    if (focusDish >= 0 || focusText != null) ca.focusStep(focusDish, focusText);
    ca.show();
  }

  private void handleTimerIntent(Intent i) {
    if (i == null || !CookTimerReceiver.ACTION_OPEN_TIMER.equals(i.getAction())) return;
    String planKey = i.getStringExtra(CookTimerReceiver.EXTRA_PLAN_KEY), stepText = i.getStringExtra(CookTimerReceiver.EXTRA_STEP_TEXT);
    int dishIdx = i.getIntExtra(CookTimerReceiver.EXTRA_DISH_INDEX, -1);
    i.setAction(null);
    if (!store.isReady()) store.loadSyncIfNeeded(book);
    if (planKey != null && planKey.startsWith("single:")) {
      String target = planKey.substring(7);
      int hash = target.indexOf('#');
      Recipe r = recipesById().get(hash >= 0 ? target.substring(0, hash) : target);
      if (r == null) { say("该菜谱已删除"); return; }
      if (hash >= 0) for (String[] c : r.children()) if (target.equals(c[3])) {
        startSingleCooking(r, c, c[0], c[1], c[4], () -> detail(r, c, this::home, false, ""), dishIdx, stepText); return;
      }
      startSingleCooking(r, null, r.name(), r.text, "", () -> detail(r), dishIdx, stepText);
      return;
    }
    loadPlan();
    int meal = planKey != null && planKey.startsWith("lunch:") ? MEAL_LUNCH : MEAL_DINNER;
    if (mealPicked[meal].isEmpty()) {
      say(mealName(meal) + "菜单已清空");
      today(this::home, meal);
      return;
    }
    startCooking(choices(), meal, dishIdx, stepText);
  }

  private void autoMenuDialog(Runnable prev) { autoMenuDialog(activePickMeal(), prev); }

  private void autoMenuDialog(int meal, Runnable prev) {
    LinkedHashMap<String, String[]> snapChoices = new LinkedHashMap<>(choices());
    Map<String, Recipe> snapRecipes = new HashMap<>(recipesById());
    MenuPlanner.show(this, theme, worker, mealName(meal), snapChoices, snapRecipes, Fridge.load(this), (chosen, targetPeople) -> {
      mealPicked[meal].clear();
      mealServings[meal].clear();
      for (MenuPlanner.Cand c : chosen) {
        mealPicked[meal].add(c.key);
        if (targetPeople > 0 && c.hasDetail && c.baseServ > 0
            && !(targetPeople == c.baseServ && c.recipe.servings.get(c.servingKey) == null))
          mealServings[meal].put(c.key, new int[] {c.baseServ, targetPeople});
      }
      pickMeal = meal;
      savePlan();
      CookAssistant.cancelMealTimers(this, meal == MEAL_LUNCH);
      say("已为" + mealName(meal) + "搭配 " + chosen.size() + " 道菜" + (targetPeople > 0 ? "（" + targetPeople + "人）" : "") + "，可点右侧微调");
      today(prev, meal);
    });
  }

  void detail(Recipe r, String[] child, Runnable prev, boolean readOnly, String result) {
    detail(r, child, prev, readOnly, result, -1, null, -1);
  }

  private void detail(Recipe r, String[] child, Runnable prev, boolean readOnly, String result, int mealCtx) {
    detail(r, child, prev, readOnly, result, -1, null, mealCtx);
  }

  private void todayAction(LinearLayout row, Recipe r, String[] child, int mealCtx) {
    String id = r.dir.getName(), key = child == null ? id : child[3];
    boolean collection = child == null && !r.children().isEmpty();
    TextView button = label(row, "", 17, theme.accent);
    button.setGravity(Gravity.CENTER);
    button.setMinHeight(dp(50));
    grow(button);
    Runnable refresh = () -> {
      int meal = mealCtx == MEAL_LUNCH || mealCtx == MEAL_DINNER ? mealCtx : activePickMeal();
      boolean on = included(meal, key, id);
      String mn = mealName(meal);
      button.setText(collection ? mn + " · 选菜" : on ? "✓ " + mn + "已选" : mn + "吃");
      button.setBackground(theme.ripple(theme.accentSoft, dp(14), 0, 0));
    };
    button.setOnClickListener(v -> {
      int meal = mealCtx == MEAL_LUNCH || mealCtx == MEAL_DINNER ? mealCtx : activePickMeal();
      if (collection) { if (!reviewOldPlan()) chooseDishes(r, meal, refresh); }
      else { toggleMealDish(meal, key); refresh.run(); }
    });
    refresh.run();
  }

  private void detail(Recipe r, String[] child, Runnable prev, boolean readOnly, String result, int initTab, int[] savedScrolls, int mealCtx) {
    boolean whole = child == null;
    if (whole && r.isTip()) { tipDetail(r, prev, readOnly, result); return; }
    String title = whole ? r.name() : child[0], text = whole ? r.text : child[1];
    List<String[]> dishes = whole ? r.children() : Collections.emptyList();
    Recipe pictures = whole ? r : r.singleImage(Integer.parseInt(child[2]));
    int coverIndex = whole ? finishedPhoto(r) : 0;
    boolean photos = !pictures.images.isEmpty();
    String builtinCover = whole && !photos ? BuiltinRecipes.coverAsset(r) : null;
    boolean hasCover = photos || builtinCover != null;
    String raw = compact(text);
    String servingKey = whole ? "" : child[4];
    List<String> readings = r.pages(servingKey, whole ? -1 : Integer.parseInt(child[2]));
    boolean hasReadings = whole && !readings.isEmpty();
    boolean photoCollection = !dishes.isEmpty() && dishes.get(0)[4].startsWith("photo:");
    boolean manual = dishes.isEmpty() && (r.foods.containsKey(servingKey) || r.steps.containsKey(servingKey));
    boolean singleDish = dishes.isEmpty();

    LinearLayout layout = box(null, false);
    LinearLayout head = box(layout, true);
    pad(head, 6, 2);
    icon(head, "‹", "返回").setOnClickListener(v -> prev.run());
    TextView name = label(head, title, 19, theme.ink);
    grow(name);
    name.setMaxLines(2);
    name.setEllipsize(TextUtils.TruncateAt.END);
    Runnable star = detailActions(head, r, child, readOnly);
    // 返回时复用原视图，保留勾选、页签及各自滚动位置。
    Runnable restore = () -> {
      star.run();
      page = layout;
      show(layout, prev);
    };
    restore.run();
    Runnable open = () -> view(pictures, coverIndex, restore);
    if (whole && !readOnly && !result.isEmpty()) say(result);

    // 简介区内容：缩略图（无图不占位）+ 下厨记录/加入今日/笔记 + 视频/标签。
    LinearLayout intro = box(null, false);
    pad(intro, 14, 0);
    if (r.isBuiltin()) {
      TextView source = label(intro, "内置 · HowToCook　查看许可", 13, theme.accent);
      pad(source, 0, 6);
      source.setOnClickListener(v -> builtinNotice());
    }
    File video = localVideo(r);
    if (video.isFile()) {
      action(intro, "播放本地原视频", false, () -> playVideo(video));
      gap(intro, 6);
    }
    Swipe pages = new Swipe();
    // 浮层高度在布局后才确定，隐藏页等到显示时再按实际顶部留白测量。
    pages.setMeasureAllChildren(false);
    LinearLayout tabs = box(null, true);
    tabs.setBackgroundColor(theme.bg);
    Runnable rebuild = () -> {
      int curTab = pages.getChildCount() > 0 ? pages.getDisplayedChild() : initTab;
      int[] ys = new int[pages.getChildCount()];
      for (int i = 0; i < ys.length; i++) {
        ys[i] = savedScrolls != null && i < savedScrolls.length && savedScrolls[i] > 0
            ? savedScrolls[i] : pages.getChildAt(i).getScrollY();
      }
      detail(r, child, prev, readOnly, "", curTab, ys, mealCtx);
    };

    boolean hasToday = !readOnly && (!whole || dishes.isEmpty());
    LinearLayout summaryRow = box(intro, true);
    summaryRow.setGravity(Gravity.CENTER_VERTICAL);
    if (hasCover) {
      FrameLayout thumb = photo(summaryRow, pictures, coverIndex, builtinCover != null ? 88 : 76, builtinCover != null ? 66 : 76, 12);
      if (theme.framedCard) thumb.setForeground(theme.shape(Color.TRANSPARENT, dp(12), theme.border, dp(1)));
      thumb.setContentDescription(builtinCover != null ? "查看AI成品示意图，点击全屏缩放" : "查看原图，点击全屏缩放");
      thumb.setOnClickListener(v -> open.run());
      if (builtinCover != null || pictures.images.size() > 1) {
        TextView badge = new TextView(this);
        badge.setText(builtinCover != null ? "示意图" : (coverIndex + 1) + "/" + pictures.images.size());
        badge.setTextSize(10);
        badge.setTextColor(Color.WHITE);
        bg(badge, 0x99000000, 8);
        pad(badge, 5, 2);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        blp.setMargins(0, 0, dp(4), dp(4));
        thumb.addView(badge, blp);
      }
      summaryRow.addView(new Space(this), dp(12), 1);
    }
    LinearLayout metaCol = box(summaryRow, false);
    grow(metaCol);
    if (simple && singleDish) { if (!hasCover) summaryRow.setVisibility(View.GONE); } else if (singleDish) {
      int cooked = r.cookCount(servingKey);
      String memo = r.note(servingKey);
      LinearLayout topMeta = box(metaCol, true);
      String cookText = cooked > 0
          ? "已做 " + cooked + " 次 · " + new java.text.SimpleDateFormat("M月d日", Locale.CHINA).format(new Date(r.lastCooked(servingKey)))
          : "暂未下厨";
      TextView cookLabel = label(topMeta, cookText, 12, theme.muted);
      cookLabel.setSingleLine();
      cookLabel.setEllipsize(TextUtils.TruncateAt.END);
      grow(cookLabel);
      if (hasToday) {
        String todayKey = whole ? r.dir.getName() : child[3];
        TextView pick = label(topMeta, "", 12, theme.accent);
        pick.setSingleLine();
        pick.setTypeface(Typeface.DEFAULT_BOLD);
        pad(pick, 10, 4);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.leftMargin = dp(8);
        pick.setLayoutParams(plp);
        Runnable syncPick = () -> {
          int meal = mealCtx == MEAL_LUNCH || mealCtx == MEAL_DINNER ? mealCtx : activePickMeal();
          boolean on = mealPicked[meal].contains(todayKey);
          pick.setText(on ? mealName(meal) + "已选 ✓" : "+ 加入" + mealName(meal));
          pick.setTextColor(on ? theme.onAccent : theme.accent);
          pick.setBackground(theme.ripple(on ? theme.accent : theme.accentSoft, dp(12), 0, 0));
        };
        syncPick.run();
        pick.setOnClickListener(v -> {
          int meal = mealCtx == MEAL_LUNCH || mealCtx == MEAL_DINNER ? mealCtx : activePickMeal();
          boolean add = !mealPicked[meal].contains(todayKey);
          toggleMealDish(meal, todayKey);
          syncPick.run();
          pulse(pick);
          if (add && mealPicked[otherMeal(meal)].contains(todayKey)) say("已加入" + mealName(meal) + "（" + mealName(otherMeal(meal)) + "也有）");
        });
      }
      Runnable editNote = () -> noteDialog(r, servingKey, title, rebuild);
      if (!memo.isEmpty()) {
        gap(metaCol, 4);
        LinearLayout noteCard = box(metaCol, false);
        noteCard.setBackground(theme.shape(theme.warmSoft, dp(10), theme.border, dp(1)));
        pad(noteCard, 9, 5);
        TextView noteTv = label(noteCard, memo, 12, theme.ink);
        noteTv.setMaxLines(2);
        noteTv.setEllipsize(TextUtils.TruncateAt.END);
        if (!readOnly) noteCard.setOnClickListener(v -> editNote.run());
      } else if (!readOnly) {
        gap(metaCol, 2);
        TextView addNote = label(metaCol, "+ 记一句笔记", 12, theme.accent);
        pad(addNote, 0, 3);
        addNote.setOnClickListener(v -> editNote.run());
      }
    } else {
      label(metaCol, "合集 · 共 " + dishes.size() + " 道", 14, theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
    }
    if (builtinCover != null) {
      if (metaCol.getChildCount() > 0) gap(metaCol, 2);
      TextView aiHint = label(metaCol, "AI成品示意图 · 点击放大", 12, theme.muted);
      pad(aiHint, 0, 2);
      aiHint.setOnClickListener(v -> open.run());
    }
    if (!simple && !r.tag.trim().isEmpty()) {
      gap(metaCol, 2);
      TextView tag = label(metaCol, r.tag, 12, theme.muted);
      tag.setSingleLine();
      tag.setEllipsize(TextUtils.TruncateAt.END);
    }
    gap(intro, 6);

    boolean hasContent = manual || !raw.isEmpty() || hasReadings || !dishes.isEmpty();
    if (!hasContent) {
      ScrollView emptyScroll = new ScrollView(this);
      LinearLayout emptyPage = box(null, false);
      pad(emptyPage, 14, 4);
      emptyScroll.addView(emptyPage);
      emptyPage.addView(intro, -1, -2);
      gap(emptyPage, 8);
      LinearLayout emptyCard = card(emptyPage);
      String msg = photos ? "仅保存了图片，点上方缩略图可全屏缩放查看。"
          : readOnly ? "暂无做法或图片。" : "暂无做法，点上方编辑图标补充正文或图片。";
      label(emptyCard, msg, 15, theme.muted);
      if (!readOnly) {
        gap(emptyCard, 8);
        action(emptyCard, "编辑补充", false, () -> editor(r, "", child));
      }
      layout.addView(emptyScroll, new LinearLayout.LayoutParams(-1, 0, 1));
      if (photos || simple) {
        LinearLayout footer = box(layout, true);
        pad(footer, 14, 10);
        if (simple && !readOnly) todayAction(footer, r, child, mealCtx);
        if (!photos) return;
        TextView cook = action(footer, "开始做菜", true,
            () -> startSingleCooking(r, child, title, text, servingKey, () -> detail(r, child, prev, readOnly, "", mealCtx)));
        grow(cook);
        if (simple) return;
        footer.addView(new Space(this), dp(8), 1);
        action(footer, "大图常亮", false, open);
      }
      return;
    }

    // 底层为独立分页 ScrollView，顶层悬浮可随滚动收起的简介区与吸顶 Tab 栏。
    FrameLayout body = new FrameLayout(this);
    layout.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
    // 首次测量前限定分页宽度，避免隐藏页按整屏宽度排版后被右侧裁切。
    FrameLayout.LayoutParams pageBounds = new FrameLayout.LayoutParams(-1, -1);
    pageBounds.setMargins(dp(14), 0, dp(14), 0);
    body.addView(pages, pageBounds);

    LinearLayout headerOverlay = box(null, false);
    headerOverlay.setBackgroundColor(theme.bg);
    headerOverlay.setClickable(true);
    headerOverlay.addView(intro, -1, -2);
    pad(tabs, 14, 2);
    headerOverlay.addView(tabs, -1, -2);
    View divider = new View(this);
    divider.setBackgroundColor(theme.divider);
    headerOverlay.addView(divider, -1, dp(1));
    body.addView(headerOverlay, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

    int[] heights = new int[2];
    Runnable syncHeader = () -> {
      View cur = pages.getCurrentView();
      int sy = cur == null ? 0 : cur.getScrollY();
      headerOverlay.setTranslationY(-Math.min(heights[0], sy));
    };
    java.util.function.IntConsumer switchTab = idx -> {
      select(tabs, pages, idx);
      syncHeader.run();
    };
    java.util.function.Function<String, LinearLayout> addTab = tabTitle -> {
      int idx = pages.getChildCount();
      LinearLayout list = section(tabs, pages, tabTitle);
      tabs.getChildAt(idx).setOnClickListener(v -> switchTab.accept(idx));
      ScrollView sv = (ScrollView) pages.getChildAt(idx);
      // 未显示页没有可滚动高度；等该页带着浮层留白完成布局，再恢复一次。
      if (savedScrolls != null && idx < savedScrolls.length && savedScrolls[idx] > 0) {
        sv.addOnLayoutChangeListener((v, l, t, rt, b, ol, ot, or, ob) -> {
          if (heights[1] == 0 || savedScrolls[idx] == 0) return;
          sv.scrollTo(0, savedScrolls[idx]);
          savedScrolls[idx] = 0;
          if (pages.getCurrentView() == sv) syncHeader.run();
        });
      }
      sv.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
        if (pages.getCurrentView() == sv) syncHeader.run();
      });
      return list;
    };

    int defaultTab = 0;
    boolean hasSteps;
    if (singleDish) {
      Import.Detail recipe = r.detail(servingKey, whole ? r.title : title, text, readings);
      Learning positive = null;
      boolean confirmed = false;
      List<Learning.Hint> hints = Collections.emptyList();
      List<String[]> origFoods = null, origSteps = null;
      if (!simple && !readOnly && !recipe.empty()) {
        positive = Learning.confirmation(title, recipe);
        confirmed = positive != null && positive.input(servingKey, text, readings).duplicate(r.lessons);
        hints = confirmed ? Collections.emptyList() : Learning.suggest(book, r, servingKey, recipe, activeRules);
        if (!hints.isEmpty()) {
          // 下方人数换算会原地改写数组，建议只处理原始用量。
          origFoods = recipe.foods;
          origSteps = recipe.steps;
          recipe.foods = Learning.apply(origFoods, Collections.emptyMap());
          recipe.steps = Learning.apply(origSteps, Collections.emptyMap());
        }
      }
      int[] counts = r.servings.get(servingKey);
      String hint = recipe.original(title, text + "\n" + TextUtils.join("\n", readings));
      if (counts != null && !recipe.empty()) recipe.adjust(counts);

      // 分页 0：食材
      LinearLayout foodList = addTab.apply("食材");
      if (!readOnly && !hints.isEmpty()) {
        List<Learning.Hint> h = hints;
        List<String[]> f0 = origFoods, s0 = origSteps;
        action(foodList, "有 " + h.size() + " 条纠错建议 · 查看", true,
            () -> reviewHints(r, servingKey, h, f0, s0, rebuild));
        gap(foodList, 8);
      }
      if (!simple && !readOnly && !confirmed && !recipe.manualFoods && !recipe.foods.isEmpty()) foodWarnings(foodList, recipe.foods);
      if (recipe.fromImage || (!whole && child[4].startsWith("photo:"))) {
        label(foodList, "图片识别内容，请对照原图核实用量和时间。", 12, theme.muted);
        gap(foodList, 4);
      }
      LinearLayout foodHead = box(foodList, true);
      View heading = sectionHeading(foodHead,
          counts == null && !recipe.portion.isEmpty() && !recipe.portion.startsWith(hint + "人") ? "食材 · " + recipe.portion : "食材");
      grow(heading);
      if (!simple && !readOnly && !recipe.empty()) {
        servingStepper(foodHead, r, servingKey, hint, counts, rebuild,
            () -> servingDialog(r, servingKey, hint, rebuild));
      }
      if (counts != null) {
        gap(foodList, 2);
        label(foodList, "原 " + counts[0] + " 人 → 按 " + counts[1] + " 人备菜 · 调味料保留原量，请酌量添加。", 12, theme.muted);
      }
      gap(foodList, 6);
      if (!recipe.foods.isEmpty()) checklist(foodList, recipe.foods);
      else label(card(foodList), readOnly ? "暂未整理出食材清单。" : "暂未整理出食材清单，可到「原文」核对或点编辑图标补充。", 15, theme.muted);
      gap(foodList, 12);

      // 分页 1：做法（技巧默认折叠放在底部）
      LinearLayout stepList = addTab.apply("做法");
      if (!recipe.steps.isEmpty()) instructions(stepList, recipe.steps);
      else label(card(stepList), readOnly ? "暂未整理出做法步骤。" : "暂未整理出做法步骤，可到「原文」核对或点编辑图标补充。", 15, theme.muted);
      if ((!simple || r.isBuiltin()) && !recipe.tips.isEmpty()) {
        String tipsText = recipe.tips;
        collapsible(stepList, "烹饪小技巧", box -> prose(box, tipsText));
      }
      StringBuilder matchQuery = new StringBuilder(title).append(' ');
      for (String[] f : recipe.foods) matchQuery.append(f[1]).append(' ');
      matchQuery.append(recipe.actions()).append(' ').append(text);
      List<String[]> relatedTips = simple ? Collections.emptyList() : Import.matchTips(book, matchQuery.toString(), 4);
      if (!relatedTips.isEmpty()) {
        collapsible(stepList, "相关做饭技巧（" + relatedTips.size() + "）", relCard -> {
          for (int ri = 0; ri < relatedTips.size(); ri++) {
            String[] match = relatedTips.get(ri);
            LinearLayout row = box(relCard, true);
            pad(row, 0, 6);
            String subj = match[2] == null ? "" : match[2].trim();
            String det = match[3] == null ? "" : match[3].trim();
            String line = subj.isEmpty() ? det : subj + " · " + det;
            TextView tv = label(row, line, 14, theme.body);
            grow(tv);
            if (!subj.isEmpty()) {
              SpannableString sp = new SpannableString(line);
              sp.setSpan(new ForegroundColorSpan(theme.warmInk), 0, subj.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
              sp.setSpan(new StyleSpan(Typeface.BOLD), 0, subj.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
              tv.setText(sp);
            }
            label(row, "  ›", 16, theme.muted);
            row.setOnClickListener(v -> showTipPopup(match, restore));
            if (ri + 1 < relatedTips.size()) {
              View sep = new View(this);
              sep.setBackgroundColor(theme.divider);
              relCard.addView(sep, -1, dp(1));
            }
          }
        });
      }
      gap(stepList, 12);

      // 分页 2：原文（合并原文、图片识别文字，并将学习移至底部）
      LinearLayout originList = addTab.apply("原文");
      if (!raw.isEmpty()) prose(card(originList), raw);
      if (hasReadings) {
        if (!raw.isEmpty()) sectionHeading(originList, "图片文字");
        renderReadings(originList, r, restore, readOnly, rebuild);
      }
      if (raw.isEmpty() && !hasReadings) {
        label(card(originList), photos ? "暂无文字原文，可点顶部缩略图查看原图。" : "暂无原文内容。", 15, theme.muted);
      }
      if (!readOnly && positive != null) {
        gap(originList, 8);
        Learning pos = positive;
        if (confirmed) label(originList, "已确认识别正确 · 可在学习中心撤销", 13, theme.accent);
        else action(originList, "识别正确，加入学习", false, () -> confirmLearning(r, pos, rebuild));
      }
      gap(originList, 12);

      hasSteps = !recipe.steps.isEmpty();
      if (recipe.foods.isEmpty()) defaultTab = hasSteps ? 1 : 2;
    } else {
      hasSteps = false;
      LinearLayout list = addTab.apply("合集目录");
      int n = 1;
      for (String[] dish : dishes) {
        Runnable showDish = () -> detail(r, dish, restore, readOnly, "");
        boolean hit = !query.trim().isEmpty() && dish[0].contains(query.trim());
        LinearLayout row = box(list, true);
        FrameLayout preview = photo(row, r, childCover(r, dish[0], dish[2], dishes), 44, 44, 10);
        preview.setOnClickListener(v -> showDish.run());
        row.addView(new Space(this), dp(8), 1);
        TextView item;
        if (photoCollection) {
          int image = Integer.parseInt(dish[2]);
          item = action(row, dish[0] + " · 图 " + (image + 1), hit, () -> view(r, image, restore));
          action(row, "详情 ›", false, showDish);
        } else item = action(row, n++ + "    " + dish[0] + "   ›", hit, showDish);
        grow(item);
        if (!hit) item.setBackground(theme.ripple(theme.surface, dp(14),
            theme.framedCard ? theme.border : 0, theme.framedCard ? dp(1) : 0));
        item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        gap(list, 8);
      }
      gap(list, 12);
      if (!raw.isEmpty()) { LinearLayout ol = addTab.apply("原文"); prose(card(ol), raw); gap(ol, 12); }
      if (hasReadings) {
        LinearLayout rl = addTab.apply("图片文字");
        renderReadings(rl, r, restore, readOnly, rebuild);
        gap(rl, 12);
      }
    }

    headerOverlay.addOnLayoutChangeListener((v, l, t, rt, b, ol, ot, or, ob) -> {
      int ih = intro.getHeight(), hh = headerOverlay.getHeight();
      if (ih == heights[0] && hh == heights[1]) return;
      heights[0] = ih;
      heights[1] = hh;
      for (int i = 0; i < pages.getChildCount(); i++) {
        ScrollView sv = (ScrollView) pages.getChildAt(i);
        View childList = sv.getChildAt(0);
        childList.setPadding(0, hh + dp(6), 0, dp(12));
      }
      syncHeader.run();
    });

    pages.swipe = delta -> switchTab.accept(pages.getDisplayedChild() + delta);
    int startTab = initTab >= 0 && initTab < pages.getChildCount() ? initTab : defaultTab;
    select(tabs, pages, startTab);

    LinearLayout footer = box(layout, simple || singleDish);
    pad(footer, 14, 10);
    if (simple && !readOnly) {
      todayAction(footer, r, child, mealCtx);
      footer.addView(new Space(this), dp(8), 1);
      if (singleDish) grow(action(footer, "开始做菜", true,
          () -> startSingleCooking(r, child, title, text, servingKey, rebuild)));
      else grow(action(footer, "查看已选", false, this::planDay));
      return;
    }
    TextView start;
    if (singleDish) {
      TextView cook = action(footer, "开始做菜", true,
          () -> startSingleCooking(r, child, title, text, servingKey, () -> detail(r, child, prev, readOnly, "", mealCtx)));
      grow(cook);
      footer.addView(new Space(this), dp(8), 1);
      start = action(footer, photos ? "大图常亮" : "文字常亮", false, open);
    } else start = action(footer, "开始做菜  ·  " + (photos ? "大图" : "文字") + "常亮", true, open);
    if (!photos) {
      start.setOnClickListener(v -> {
        boolean on = !layout.getKeepScreenOn();
        layout.setKeepScreenOn(on);
        start.setText(singleDish ? (on ? "常亮中" : "文字常亮") : (on ? "结束做菜  ·  屏幕常亮中" : "开始做菜  ·  文字常亮"));
        if (on) {
          if (!singleDish) switchTab.accept(0);
          else if (hasSteps) switchTab.accept(1);
        }
      });
    }
  }

  private void servingStepper(LinearLayout row, Recipe r, String key, String hint, int[] counts,
      Runnable refresh, Runnable openDialog) {
    int base = counts != null ? counts[0] : (hint.matches("[1-9][0-9]?") ? Integer.parseInt(hint) : 0);
    int current = counts != null ? counts[1] : base;
    if (base <= 0) {
      TextView btn = label(row, "按人数换算", 12, theme.accent);
      btn.setTypeface(Typeface.DEFAULT_BOLD);
      bg(btn, theme.accentSoft, 12);
      pad(btn, 10, 5);
      btn.setOnClickListener(v -> openDialog.run());
      return;
    }
    LinearLayout stepper = box(null, true);
    row.addView(stepper, new LinearLayout.LayoutParams(-2, -2));
    stepper.setBackground(theme.shape(counts != null ? theme.accentSoft : theme.surface, dp(14),
        counts != null ? 0 : theme.border, counts != null ? 0 : dp(1)));
    java.util.function.IntConsumer apply = target -> {
      if (target < 1 || target > 99 || target == current) return;
      int[] next = target == base && String.valueOf(base).equals(hint) ? null : new int[] {base, target};
      try { r.setServings(key, next); onRecipeChanged(r); }
      catch (Exception e) { say("保存失败，请检查存储空间后重试"); return; }
      refresh.run();
    };
    TextView minus = label(stepper, "−", 16, current > 1 ? theme.accent : theme.muted);
    minus.setGravity(Gravity.CENTER); minus.setLineSpacing(0, 1); minus.setIncludeFontPadding(false);
    minus.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
    minus.setContentDescription("减少人数");
    minus.setOnClickListener(v -> apply.accept(current - 1));
    TextView value = label(stepper, current + "人", 12, counts != null ? theme.accent : theme.ink);
    value.setTypeface(Typeface.DEFAULT_BOLD); value.setLineSpacing(0, 1); value.setIncludeFontPadding(false);
    pad(value, 5, 4);
    value.setContentDescription("调整原人数或重置");
    value.setOnClickListener(v -> openDialog.run());
    TextView plus = label(stepper, "+", 16, current < 99 ? theme.accent : theme.muted);
    plus.setGravity(Gravity.CENTER); plus.setLineSpacing(0, 1); plus.setIncludeFontPadding(false);
    plus.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
    plus.setContentDescription("增加人数");
    plus.setOnClickListener(v -> apply.accept(current + 1));
  }

  private void collapsible(LinearLayout list, String title, java.util.function.Consumer<LinearLayout> fill) {
    LinearLayout box = box(list, false);
    android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
        new android.graphics.drawable.Drawable[] {
            theme.shape(theme.surfaceAlt, dp(14), theme.border, dp(1)),
            theme.shape(theme.warm, dp(2), 0, 0)});
    ld.setLayerWidth(1, dp(4));
    ld.setLayerGravity(1, Gravity.START | Gravity.FILL_VERTICAL);
    ld.setLayerInset(1, dp(10), dp(12), 0, dp(12));
    box.setBackground(ld);
    box.setPadding(dp(20), dp(10), dp(12), dp(10));
    LinearLayout head = box(box, true);
    TextView tv = label(head, title, 15, theme.warmInk);
    tv.setTypeface(Typeface.DEFAULT_BOLD);
    grow(tv);
    TextView toggle = label(head, "展开 ▾", 12, theme.muted);
    LinearLayout body = box(box, false);
    body.setVisibility(View.GONE);
    gap(body, 6);
    fill.accept(body);
    head.setOnClickListener(v -> {
      boolean open = body.getVisibility() != View.VISIBLE;
      body.setVisibility(open ? View.VISIBLE : View.GONE);
      toggle.setText(open ? "收起 ▴" : "展开 ▾");
    });
    gap(list, 10);
  }

  private void readingSection(LinearLayout tabs, Swipe pages, Recipe r, Runnable prev, Runnable restore, boolean readOnly) {
    renderReadings(section(tabs, pages, "图片文字"), r, restore, readOnly, () -> detail(r, null, prev, false, ""));
  }

  private void renderReadings(LinearLayout list, Recipe r, Runnable restore, boolean readOnly, Runnable afterSave) {
    label(list, "本机识别，食材用量和时间请核对原图。", 14, theme.muted);
    for (int i = 0; i < r.images.size(); i++) {
      int pos = i;
      String image = r.images.get(i), value = r.readings.get(image);
      if (value == null || value.isEmpty()) continue;
      gap(list, 8);
      LinearLayout block = card(list), row = box(block, true);
      imageTool(row, "原图 " + (i + 1), () -> view(r, pos, restore));
      TextView words = label(block, "", 17, theme.body);
      words.setTextIsSelectable(true);
      words.setText(highlight(value));
      if (simple || readOnly) continue;
      imageTool(row, "重新识别", () ->
          theme.dialog(this).setTitle("重新识别图 " + (pos + 1) + "？")
              .setMessage("识别成功后会替换这张图的现有文字，包括手动校对的内容。其他图片不变。")
              .setNegativeButton("取消", null)
              .setPositiveButton("重新识别", (d, w) -> supplement(r, image)).show());
      imageTool(row, "校对", () -> {
        LinearLayout form = box(null, false);
        EditText edit = input(form, "图片文字", r.readings.get(image), true);
        edit.setMaxLines(10);
        theme.dialog(this).setTitle("校对图 " + (pos + 1)).setView(form)
            .setNegativeButton("取消", null).setPositiveButton("保存", (d, w) -> {
              String updated = edit.getText().toString().trim();
              String old = updated.isEmpty() ? r.readings.remove(image) : r.readings.put(image, updated);
              try {
                r.save();
                onRecipeChanged(r);
              } catch (Exception e) {
                r.readings.put(image, old);
                say("保存失败");
                return;
              }
              afterSave.run();
            }).show();
      });
    }
  }

  private void tipDetail(Recipe r, Runnable prev, boolean readOnly, String result) {
    String title = r.name();
    String category = r.type(title);
    LinearLayout layout = box(null, false);
    LinearLayout head = box(layout, true);
    pad(head, 6, 2);
    icon(head, "‹", "返回").setOnClickListener(v -> prev.run());
    TextView name = label(head, title, 19, theme.ink);
    grow(name);
    name.setMaxLines(2);
    name.setEllipsize(TextUtils.TruncateAt.END);
    Runnable star = detailActions(head, r, null, readOnly);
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
      TextView tag = label(content, r.tag, 14, theme.muted);
      tag.setSingleLine();
      tag.setEllipsize(TextUtils.TruncateAt.END);
      gap(content, 6);
    }
    String memo = r.note("");
    Runnable editNote = () -> noteDialog(r, "", title, true, () -> detail(r, null, prev, false, ""));
    if (!memo.isEmpty()) {
      LinearLayout noteCard = box(content, false);
      noteCard.setBackground(theme.shape(theme.warmSoft, dp(12), theme.border, dp(1)));
      pad(noteCard, 12, 8);
      label(noteCard, "我的心得笔记" + (readOnly ? "" : "（点击修改）"), 12, theme.warmInk).setTypeface(Typeface.DEFAULT_BOLD);
      label(noteCard, memo, 14, theme.ink);
      if (!readOnly) noteCard.setOnClickListener(v -> editNote.run());
      gap(content, 6);
    } else if (!readOnly) {
      TextView addNote = label(content, "+ 记一句心得笔记", 13, theme.accent);
      pad(addNote, 0, 4);
      addNote.setOnClickListener(v -> editNote.run());
      gap(content, 4);
    }
    boolean photos = !r.images.isEmpty();
    String raw = compact(r.text);
    List<String> readings = r.pages("", -1);
    boolean hasReadings = !readings.isEmpty();
    List<String[]> pts = r.tipPoints();
    int[] index = {0};
    Runnable open = () -> view(r, index[0], restore);
    if (photos) {
      gallery(content, r, index, open, pts.isEmpty() && raw.isEmpty() && !hasReadings);
      gap(content, 8);
    }
    if (!readOnly && !result.isEmpty()) say(result);
    LinearLayout tabs = box(content, true);
    Swipe pages = new Swipe();
    content.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout list = section(tabs, pages, "要点");
    LinearLayout metaRow = box(list, true);
    TextView catPill = label(metaRow, category, 12, theme.accent);
    catPill.setTypeface(Typeface.DEFAULT_BOLD);
    bg(catPill, theme.accentSoft, 10);
    pad(catPill, 8, 3);
    label(metaRow, pts.isEmpty() ? "  暂无提取要点" : "  共 " + pts.size() + " 条要点", 13, theme.muted);
    gap(list, 8);
    if (!readOnly && r.manualTipPoints == null && !pts.isEmpty()) {
      List<Learning.Hint> hints = Learning.suggestTips(book, r, pts, activeRules);
      if (!hints.isEmpty()) {
        action(list, "有 " + hints.size() + " 条纠错建议 · 查看", true, () -> reviewTipHints(r, hints, pts,
            () -> detail(r, null, prev, false, "")));
        gap(list, 8);
      }
    }
    if (pts.isEmpty()) {
      label(card(list), readOnly ? "暂无提取到的技巧要点。" : "暂未提取到要点，可查看原图或点右上角「编辑」补充。", 15, theme.muted);
    } else {
      for (int i = 0; i < pts.size(); i++) {
        String[] pt = pts.get(i);
        String subj = pt[0] == null ? "" : pt[0].trim();
        String det = pt[1] == null ? "" : pt[1].trim();
        int imgIdx = -1;
        try { imgIdx = Integer.parseInt(pt[2]); } catch (NumberFormatException ignored) {}
        LinearLayout rowCard = card(list);
        LinearLayout row = box(rowCard, true);
        row.setGravity(Gravity.TOP);
        TextView num = label(row, (i + 1) + ".", 15, theme.accent);
        num.setTypeface(Typeface.DEFAULT_BOLD);
        num.setMinWidth(dp(24));
        LinearLayout bodyCol = box(row, false);
        grow(bodyCol);
        if (!subj.isEmpty()) {
          TextView sView = label(bodyCol, subj, 16, theme.warmInk);
          sView.setTypeface(Typeface.DEFAULT_BOLD);
        }
        if (!det.isEmpty()) {
          TextView dView = label(bodyCol, det, 15, theme.body);
          dView.setTextIsSelectable(true);
        }
        if (imgIdx >= 0 && imgIdx < r.images.size()) {
          int targetIdx = imgIdx;
          TextView link = label(row, "图 " + (imgIdx + 1) + " ›", 12, theme.accent);
          bg(link, theme.accentSoft, 10);
          pad(link, 8, 4);
          LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
          lp.leftMargin = dp(8);
          link.setLayoutParams(lp);
          link.setOnClickListener(v -> view(r, targetIdx, restore));
        }
      }
    }
    if (!raw.isEmpty()) prose(card(section(tabs, pages, "原文")), raw);
    if (hasReadings) readingSection(tabs, pages, r, prev, restore, readOnly);
    pages.swipe = delta -> select(tabs, pages, pages.getDisplayedChild() + delta);
    select(tabs, pages, 0);
    LinearLayout footer = box(layout, false);
    pad(footer, 14, 10);
    TextView keep = action(footer, photos ? "大图常亮" : "文字常亮", true, open);
    if (!photos) {
      keep.setOnClickListener(v -> {
        boolean on = !layout.getKeepScreenOn();
        layout.setKeepScreenOn(on);
        keep.setText(on ? "屏幕常亮中" : "文字常亮");
      });
    }
  }

  private void imageTool(LinearLayout row, String title, Runnable click) {
    TextView tool = label(row, title, 14, theme.accent);
    grow(tool);
    tool.setGravity(Gravity.CENTER);
    tool.setMinHeight(dp(42));
    tool.setOnClickListener(v -> click.run());
  }

  TextView icon(LinearLayout parent, String symbol, String description) { return UiKit.icon(theme, parent, symbol, description); }

  void menu(Recipe r, View anchor) {
    menu(r, null, false, anchor);
  }

  void menu(Recipe r, String[] child, boolean readOnly, View anchor) {
    boolean tip = child == null && r.isTip();
    PopupMenu popup = theme.popup(this, anchor);
    if (r.isBuiltin()) popup.getMenu().add(0, 2, 3, "查看来源链接");
    if (!readOnly) popup.getMenu().add(0, 1, 0, tip ? "编辑技巧" : "编辑菜谱");
    if (!simple) popup.getMenu().add(0, 6, 1, tip ? "复制文字技巧" : "复制文字菜谱");
    if (!readOnly) {
      if (!simple) {
        if (child == null) popup.getMenu().add(0, 7, 2, tip ? "转为菜谱" : "转为做饭技巧");
        if (!r.url.isEmpty() && !r.isBuiltin()) popup.getMenu().add(0, 2, 3, "查看来源链接");
        if (needsReading(r)) popup.getMenu().add(0, 4, 4, "补识别图片文字");
        popup.getMenu().add(0, 5, 5, tip ? "导出这条技巧" : "导出这道菜谱");
      }
      popup.getMenu().add(0, 3, 6, simple && child != null ? "删除整篇合集" : tip ? "删除技巧" : "删除菜谱");
    }
    popup.setOnMenuItemClickListener(item -> {
      switch (item.getItemId()) {
        case 6:
          if (tip) copyTipText(r);
          else copyRecipeText(r, child);
          break;
        case 7:
          switchKind(r, !tip);
          break;
        case 1:
          editor(r, "", child);
          break;
        case 2:
          theme.dialog(this).setTitle("原始链接").setMessage(r.url)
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
        case 5:
          startExport(r);
          break;
        case 3:
          theme.dialog(this).setMessage("删除整篇《" + r.name() + "》及本地配图"
              + (localVideo(r).isFile() ? "和原视频" : "") + "？")
              .setNegativeButton("取消", null)
              .setPositiveButton("删除", (d, w) -> {
                String rid = r.dir.getName();
                if (r.isBuiltin()) try {
                  new File(root, (Backup.safeName(r.id) ? r.id : rid) + ".hidden").createNewFile();
                } catch (IOException e) { say("删除失败，请检查存储空间"); return; }
                r.clean(true);
                CookAssistant.cancelTimers(this, rid);
                if (removeRecipeFromMeals(rid)) savePlan();
                onRecipeRemoved(rid);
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
    if (theme.framedCard) {
      bg(frame, theme.placeholderBg, 16);
      frame.setForeground(theme.shape(Color.TRANSPARENT, dp(16), theme.border, dp(1)));
    } else {
      bg(frame, theme.placeholderBg, 18);
    }
    frame.setClipToOutline(true);
    if (onlyImages) p.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
    else p.addView(frame, -1, Math.round(getResources().getDisplayMetrics().heightPixels * .22f));
    Swipe photos = new Swipe();
    frame.addView(photos, -1, -1);
    TextView count = new TextView(this);
    count.setTextSize(13);
    count.setTextColor(Color.WHITE);
    bg(count, theme.framedCard ? 0x88000000 : 0x99000000, theme.framedCard ? 12 : 14);
    pad(count, 10, 4);
    FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
    corner.setMargins(0, 0, dp(10), dp(10));
    frame.addView(count, corner);
    final Bitmap[] slotBmps = new Bitmap[2];
    for (int i = 0; i < 2; i++) {
      ImageView img = new ImageView(this);
      img.setScaleType(onlyImages ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
      img.setContentDescription("查看大图"); img.setOnClickListener(v -> open.run());
      photos.addView(img, -1, -1);
    }
    photos.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      public void onViewAttachedToWindow(View v) {}
      public void onViewDetachedFromWindow(View v) {
        for (int k = 0; k < 2; k++) {
          ImageView iv = (ImageView) photos.getChildAt(k); iv.setTag(null); iv.setImageDrawable(null);
          if (slotBmps[k] != null && !slotBmps[k].isRecycled()) slotBmps[k].recycle(); slotBmps[k] = null;
        }
      }
    });
    photos.swipe = delta -> {
      int next = index[0] + delta;
      if (next < 0 || next >= r.images.size()) return;
      index[0] = next; int child = next % 2;
      ImageView target = (ImageView) photos.getChildAt(child);
      String tag = r.dir.getName() + "#" + next; target.setTag(tag);
      count.setText((next + 1) + " / " + r.images.size());
      if (delta == 0) photos.setDisplayedChild(child); else photos.slide(child, delta);
      if (photoPool.isShutdown()) return;
      try {
        photoPool.execute(() -> {
          Bitmap b = r.bitmap(next, 1200);
          runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || !photos.isAttachedToWindow() || !tag.equals(target.getTag())) {
              if (b != null && !b.isRecycled()) b.recycle(); return;
            }
            Bitmap old = slotBmps[child]; slotBmps[child] = b; target.setImageBitmap(b);
            if (old != null && old != b && !old.isRecycled()) old.recycle();
            if (index[0] == next) count.setText((b == null ? "图片不可用  " : "") + (next + 1) + " / " + r.images.size());
          });
        });
      } catch (RejectedExecutionException ignored) {}
    };
    photos.swipe.accept(0);
  }

  LinearLayout section(LinearLayout tabs, Swipe pages, String title) {
    int index = pages.getChildCount();
    TextView tab = label(tabs, title, 16, theme.accent);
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
      tab.setTextColor(i == index ? theme.accent : theme.muted);
      bg(tab, i == index ? theme.accentSoft : Color.TRANSPARENT, 16);
    }
  }

  private View sectionHeading(LinearLayout list, String title) { return UiKit.sectionHeading(theme, list, title); }

  LinearLayout card(LinearLayout list) { return UiKit.card(theme, list); }

  void checklist(LinearLayout list, List<String[]> items) {
    String group = null;
    LinearLayout block = null;
    for (String[] item : items) {
      if (!item[0].equals(group)) {
        group = item[0];
        block = card(list);
        if (!group.isEmpty()) label(block, group, 19, theme.accent);
      }
      LinearLayout row = box(block, true);
      row.setMinimumHeight(dp(48));
      CheckBox check = new CheckBox(this);
      check.setText(item[1]);
      check.setTextSize(17);
      check.setTextColor(theme.body);
      check.setButtonTintList(android.content.res.ColorStateList.valueOf(theme.accent));
      row.addView(check);
      grow(check);
      TextView amount = label(row, item[2], 16, theme.warm);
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
    boolean first = true;
    for (String[] step : steps) {
      if (!TextUtils.isEmpty(step[0]) && TextUtils.isEmpty(step[1])) {
        if (!first) gap(list, 6);
        sectionHeading(list, step[0]);
        gap(list, 6);
        first = false;
        continue;
      }
      first = false;
      LinearLayout row = box(card(list), true);
      row.setGravity(Gravity.TOP);
      TextView number = label(row, String.valueOf(i++), 16, theme.onAccent);
      number.setGravity(Gravity.CENTER);
      number.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
      bg(number, theme.accent, 15);
      row.addView(new Space(this), dp(12), 1);
      LinearLayout col = box(row, false);
      grow(col);
      if (!TextUtils.isEmpty(step[0])) {
        label(col, "", 19, theme.accent).setText(highlight(step[0]));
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
      styled.setSpan(new ForegroundColorSpan(theme.warm), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return styled;
  }

  void prose(LinearLayout p, String text) {
    TextView body = label(p, "", 17, theme.body);
    body.setTextIsSelectable(true);
    body.setText(highlight(text));
    body.setLineSpacing(dp(5), 1);
  }

  void view(Recipe r, int i, Runnable exit) {
    String asset = coverAsset(r, i);
    boolean aiCover = asset != null;
    if (!aiCover && (i < 0 || i >= r.images.size())) return;
    int total = aiCover ? 1 : r.images.size(), pos = aiCover ? 0 : i;
    page = box(null, false);
    show(page, exit);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    LinearLayout header = box(page, true);
    pad(header, 10, 6);
    action(header, "‹ 返回", false, exit);
    label(header, aiCover ? "   AI成品示意图   屏幕常亮" : "   " + (pos + 1) + " / " + total + "   屏幕常亮", 17, theme.ink);
    LinearLayout controls = box(page, false);
    pad(controls, 10, 4);
    if (aiCover) {
      action(controls, "返回菜谱", false, exit);
    } else {
      pair(
          controls,
          pos == 0 ? "返回菜谱" : "上一张",
          () -> {
            if (pos == 0) exit.run();
            else view(r, pos - 1, exit);
          },
          pos + 1 == total ? "完成" : "下一张",
          () -> {
            if (pos + 1 == total) exit.run();
            else view(r, pos + 1, exit);
          });
    }
    int token = ++viewerToken;
    FrameLayout host = new FrameLayout(this);
    ZoomImage image = new ZoomImage(null, !aiCover && pos > 0 ? () -> view(r, pos - 1, exit) : null, !aiCover && pos + 1 < total ? () -> view(r, pos + 1, exit) : null);
    host.addView(image, -1, -1);
    TextView loading = new TextView(this);
    loading.setText(aiCover ? "正在加载示意图…" : "正在加载原图…");
    loading.setTextSize(15);
    loading.setTextColor(theme.muted);
    host.addView(loading, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    page.addView(host, new LinearLayout.LayoutParams(-1, 0, 1));
    android.content.res.AssetManager assets = aiCover ? getAssets() : null;
    if (!photoPool.isShutdown()) try {
      photoPool.execute(() -> {
        Bitmap b = aiCover ? BuiltinRecipes.decodeCover(assets, asset, 2400) : r.bitmap(pos, 2400);
        runOnUiThread(() -> {
          if (token != viewerToken || isFinishing() || isDestroyed() || !image.isAttachedToWindow()) {
            if (b != null && !b.isRecycled()) b.recycle(); return;
          }
          loading.setVisibility(View.GONE);
          if (b == null) say("无法读取这张图片"); else image.setLoadedBitmap(b);
        });
      });
    } catch (RejectedExecutionException ignored) {}
    String swipeHint = total > 1 ? "原图左右滑动切换，" : "";
    TextView hint = label(page, swipeHint + "双指缩放或移动，放大后可单指拖动，双击放大或还原", 13, theme.muted);
    hint.setGravity(Gravity.CENTER);
    pad(hint, 4, 6);
  }

  class ZoomImage extends ImageView {
    final Matrix matrix = new Matrix();
    final GestureDetector taps;
    float fit, zoom = 1, offsetX, offsetY;
    float lastX, lastY, lastSpan;
    Bitmap ownedBitmap;

    final Runnable previous, next;
    float downX, downY;
    boolean canSwipe;

    ZoomImage(Bitmap bitmap, Runnable previous, Runnable next) {
      super(Main.this);
      this.previous = previous;
      this.next = next;
      setScaleType(ScaleType.MATRIX);
      if (bitmap != null) setImageBitmap(bitmap);
      taps = new GestureDetector(Main.this, new GestureDetector.SimpleOnGestureListener() {
        @Override public boolean onDown(MotionEvent e) { return true; }
        @Override public boolean onDoubleTap(MotionEvent e) {
          if (getDrawable() == null) return true;
          canSwipe = false;
          transform(zoom > 1 ? 1 : 2, e.getX(), e.getY(), e.getX(), e.getY());
          return true;
        }
      });
    }

    void setLoadedBitmap(Bitmap b) {
      Bitmap old = ownedBitmap; ownedBitmap = b; setImageBitmap(b);
      if (old != null && old != b && !old.isRecycled()) old.recycle();
      if (getWidth() > 0 && getHeight() > 0 && getDrawable() != null) {
        fit = Math.min((float) getWidth() / getDrawable().getIntrinsicWidth(), (float) getHeight() / getDrawable().getIntrinsicHeight());
        transform(1, 0, 0, 0, 0);
      }
    }

    @Override protected void onDetachedFromWindow() {
      if (ownedBitmap != null) { setImageDrawable(null); if (!ownedBitmap.isRecycled()) ownedBitmap.recycle(); ownedBitmap = null; }
      super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
      super.onSizeChanged(w, h, oldW, oldH);
      if (getDrawable() == null || getDrawable().getIntrinsicWidth() <= 0) return;
      fit = Math.min((float) w / getDrawable().getIntrinsicWidth(),
          (float) h / getDrawable().getIntrinsicHeight());
      transform(1, 0, 0, 0, 0);
    }

    float limit(float offset, float size, int viewport) {
      float space = viewport - size;
      return space >= 0 ? space / 2 : Math.max(space, Math.min(0, offset));
    }

    void transform(float target, float fromX, float fromY, float toX, float toY) {
      if (getDrawable() == null) return;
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

  // 计时随做法文字保存，避免另存时长与做菜助手读到的内容不一致。
  private static final Pattern STEP_TIME_TEXT = Pattern.compile(
      "(?:[0-9.半一二两三四五六七八九十]+\\s*(?:[-~～至到—]\\s*[0-9.半一二两三四五六七八九十]+\\s*)?"
      + "个?\\s*(?:半?小时半?|分钟半?|秒钟?|min(?![a-z])|sec(?![a-z])|分(?!量|成|开|之|熟)))+", Pattern.CASE_INSENSITIVE);

  private int explicitSeconds(String line) {
    Import.Detail detail = new Import.Detail();
    detail.manualSteps = true;
    detail.steps.add(new String[]{"", line});
    for (Step step : CookPlan.parse("", "", "", detail)) if (!step.estimated) return step.seconds;
    return 0;
  }

  private void setStepTime(EditText title, EditText instruction) {
    String a = title.getText().toString(), b = instruction.getText().toString();
    String line = a + " " + b;
    Matcher match = STEP_TIME_TEXT.matcher(line);
    int start = line.length(), end = start, duration = explicitSeconds(line);
    if (match.find()) {
      start = match.start(); end = match.end();
      if (match.find() || (start < a.length() && end > a.length())) {
        say("这一步有多段时间，请在文字中分别修改，或拆成多个步骤。");
        return;
      }
    } else if (duration > 0) {
      say("请直接修改步骤中的时间文字。");
      return;
    }
    boolean inTitle = start < a.length();
    EditText target = inTitle ? title : instruction;
    int offset = inTitle ? 0 : a.length() + 1;
    int from = start - offset, to = end - offset;
    LinearLayout form = box(null, false);
    pad(form, 18, 10);
    label(form, from == to ? "时长将添加到做法末尾。" : "替换步骤中的「" + line.substring(start, end) + "」", 15, theme.body);
    LinearLayout time = box(form, true);
    EditText minutes = input(time, "0", duration == 0 ? "" : String.valueOf(duration / 60), false);
    minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
    grow(minutes);
    pad(label(time, "分", 16, theme.accent), 6, 0);
    EditText seconds = input(time, "0", duration == 0 ? "" : String.valueOf(duration % 60), false);
    seconds.setInputType(InputType.TYPE_CLASS_NUMBER);
    grow(seconds);
    pad(label(time, "秒", 16, theme.accent), 6, 0);
    AlertDialog dialog = theme.dialog(this).setTitle("设置计时").setView(form)
        .setNegativeButton("取消", null).setPositiveButton("确定", null).show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      int min, sec;
      try {
        min = minutes.length() == 0 ? 0 : Integer.parseInt(minutes.getText().toString());
        sec = seconds.length() == 0 ? 0 : Integer.parseInt(seconds.getText().toString());
      } catch (NumberFormatException e) { minutes.setError("请输入有效时长"); return; }
      if (sec < 0 || sec > 59) { seconds.setError("请输入 0 至 59 秒"); return; }
      if (min < 0 || min > 10080 || min * 60 + sec < 1 || min * 60 + sec > 604800) {
        minutes.setError("时长应为 1 秒至 7 天"); return;
      }
      String value = (min > 0 ? min + "分钟" : "") + (sec > 0 ? sec + "秒" : "");
      if (from == to && !b.isEmpty()) value = " " + value;
      String revised = line.substring(0, from + offset) + value + line.substring(to + offset);
      if (explicitSeconds(revised) != min * 60 + sec) {
        minutes.setError("请先核对做法中的时长和等待说明"); return;
      }
      target.getText().replace(from, to, value);
      dialog.dismiss();
    });
  }

  private void editRow(boolean food, List<String[]> rows, int index,
      java.util.function.Consumer<Boolean> changed, Learning.Draft sample) {
    boolean add = index == rows.size();
    String[] old = add ? new String[] {"", "", ""} : rows.get(index);
    LinearLayout form = box(null, false);
    pad(form, 16, 8);
    EditText first = input(form, food ? "食材名称" : "小标题（可选）", food ? old[1] : old[0], false);
    EditText second = input(form, food ? "用量，如 2个、300克" : "做法", food ? old[2] : old[1], !food);
    second.setMaxLines(6);
    View content = form;
    if (simple && !food) {
      gap(form, 8);
      action(form, "设置计时", false, () -> setStepTime(first, second));
      ScrollView scroll = new ScrollView(this);
      scroll.addView(form);
      content = scroll;
    }
    AlertDialog dialog = theme.dialog(this).setTitle((add ? "添加" : "修改") + (food ? "食材" : "步骤"))
        .setView(content).setNegativeButton("取消", null).setPositiveButton("确定", null).show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String a = first.getText().toString().trim(), b = second.getText().toString().trim();
      if (a.isEmpty() && (food || b.isEmpty())) {
        (food ? first : second).setError(food ? "请填写食材名称" : "请填写做法");
        return;
      }
      String[] row = food ? new String[] {old[0], a, b} : new String[] {a, b};
      if (add) rows.add(row); else if (Arrays.equals(old, row)) { dialog.dismiss(); return; }
      else {
        sample.origin.put(row, sample.origin.remove(old));
        rows.set(index, row);
      }
      changed.accept(add);
      dialog.dismiss();
    });
  }

  private static void afterLayout(ScrollView scroll, Runnable action) { UiKit.afterLayout(scroll, action); }

  private static int mapTipImage(String rawIndex, List<String> baseImages, List<String> currentImages) {
    int idx = -1;
    try { idx = rawIndex == null || rawIndex.isEmpty() ? -1 : Integer.parseInt(rawIndex); }
    catch (NumberFormatException ignored) {}
    if (idx < 0 || idx >= baseImages.size()) return -1;
    return currentImages.indexOf(baseImages.get(idx));
  }

  private void correctionRows(LinearLayout controls, LinearLayout list, ScrollView listScroll,
      String key, boolean food, Map<String, List<String[]>> edits, String[] child,
      Learning.Draft sample, Runnable onEdit) {
    controls.removeAllViews();
    list.removeAllViews();
    String title = food ? "食材" : "步骤";
    boolean manual = edits.containsKey(key);
    if (!manual || sample.before == null) {
      sample.body = child == null ? body.getText().toString() : child[1];
      sample.pages = draft.pages(key, child == null ? -1 : Integer.parseInt(child[2]));
    }
    String sourceTitle = child != null ? child[0] : draft.url.isEmpty() ? name.getText().toString() : draft.title;
    Import.Detail d = manual ? null : Recipe.applyOfficial(Import.detail(sourceTitle, sample.body, sample.pages));
    List<String[]> rows = new ArrayList<>(manual ? edits.get(key) : food ? d.foods : d.steps);
    if (!manual || sample.before == null) sample.start(rows, manual);
    Runnable redraw = () -> correctionRows(controls, list, listScroll, key, food, edits, child, sample, onEdit);
    Runnable changed = () -> {
      int y = listScroll.getScrollY();
      edits.put(key, rows);
      redraw.run();
      afterLayout(listScroll, () -> listScroll.scrollTo(0, y));
    };
    java.util.function.Consumer<Boolean> edited = isAdd -> {
      int y = listScroll.getScrollY();
      edits.put(key, rows);
      redraw.run();
      if (isAdd) afterLayout(listScroll, () -> listScroll.scrollTo(0, Math.max(0, list.getHeight() - listScroll.getHeight())));
      else afterLayout(listScroll, () -> listScroll.scrollTo(0, y));
      if (onEdit != null) onEdit.run();
    };
    if (child != null) label(controls, "仅修改：" + child[0], 14, theme.accent);
    LinearLayout head = box(controls, true);
    head.setGravity(Gravity.CENTER_VERTICAL);
    grow(label(head, simple ? title : title + (manual ? " · 手动" : " · 自动"), 16, theme.accent));
    if (!simple) imageTool(head, "清空", () -> { if (rows.isEmpty()) return; rows.clear(); edited.accept(false); });
    Runnable reset = () -> {
      int y = listScroll.getScrollY();
      edits.remove(key);
      redraw.run();
      afterLayout(listScroll, () -> listScroll.scrollTo(0, y));
    };
    if (!simple) imageTool(head, manual ? "恢复自动" : "重新识别", reset);
    else if (manual) imageTool(head, "恢复自动", () -> theme.dialog(this)
        .setMessage("用原文重新生成" + title + "？当前的修改将被替换。")
        .setNegativeButton("取消", null).setPositiveButton("恢复", (d1, w) -> reset.run()).show());
    TextView addBtn = action(controls, "＋ 添加" + title, false,
        () -> editRow(food, rows, rows.size(), edited, sample));
    addBtn.setMinHeight(dp(simple ? 48 : 40));
    pad(addBtn, 12, 6);
    gap(controls, 4);
    label(controls, simple ? (food ? "点文字修改食材和原用量，箭头调序" : "点文字修改做法和计时，箭头调序") : "点文字修改，箭头调序；用量按原人数填写", 12, theme.muted);
    if (rows.isEmpty()) {
      gap(list, 8);
      label(list, "暂无" + title + "，可点击上方添加。", 14, theme.muted);
    }
    int stepNum = 0;
    for (int i = 0; i < rows.size(); i++) {
      int n = i;
      String[] row = rows.get(i);
      LinearLayout line = box(list, true);
      line.setGravity(Gravity.CENTER_VERTICAL);
      boolean stage = !food && !TextUtils.isEmpty(row[0]) && TextUtils.isEmpty(row[1]);
      String labelText = food ? (i + 1) + ". " + row[1] + "  " + row[2]
          : stage ? "【阶段】" + row[0]
          : ++stepNum + ". " + (row[0] + " " + row[1]).trim();
      TextView item = label(line, labelText, simple ? 17 : 15, stage ? theme.accent : theme.ink);
      if (stage) item.setTypeface(Typeface.DEFAULT_BOLD);
      grow(item);
      pad(item, 4, 10);
      item.setOnClickListener(v -> editRow(food, rows, n, edited, sample));
      TextView up = icon(line, "↑", "上移");
      TextView down = icon(line, "↓", "下移");
      if (n == 0) up.setVisibility(View.INVISIBLE);
      if (n + 1 == rows.size()) down.setVisibility(View.INVISIBLE);
      up.setOnClickListener(v -> { Collections.swap(rows, n, n - 1); changed.run(); });
      down.setOnClickListener(v -> { Collections.swap(rows, n, n + 1); changed.run(); });
      icon(line, "×", "删除").setOnClickListener(v -> {
        Runnable remove = () -> { rows.remove(n); edited.accept(false); };
        if (simple) theme.dialog(this).setMessage("删除这条" + title + "？")
            .setNegativeButton("取消", null).setPositiveButton("删除", (d1, w) -> remove.run()).show();
        else remove.run();
      });
    }
    gap(list, 12);
  }

  void editor(Recipe r, String summary) {
    editor(r, summary, null);
  }

  private void previewTipImage(int imgIdx) {
    if (draft == null || imgIdx < 0 || imgIdx >= draft.images.size()) { say("关联图片已不存在"); return; }
    Bitmap b = draft.bitmap(imgIdx, 2600);
    if (b == null) { say("图" + (imgIdx + 1) + " 关联图片已缺失或无法读取"); return; }
    LinearLayout box = box(null, false);
    pad(box, 6, 4);
    ZoomImage image = new ZoomImage(b, null, null);
    int h = Math.max(dp(260), Math.round(getResources().getDisplayMetrics().heightPixels * 0.62f));
    box.addView(image, new LinearLayout.LayoutParams(-1, h));
    TextView hint = label(box, "双指缩放或移动，放大后可单指拖动，双击放大或还原", 12, theme.muted);
    hint.setGravity(Gravity.CENTER);
    pad(hint, 4, 6);
    AlertDialog viewer = theme.dialog(this).setTitle("图" + (imgIdx + 1)).setView(box)
        .setPositiveButton("关闭", null).create();
    viewer.setOnDismissListener(d -> { image.setImageDrawable(null); if (!b.isRecycled()) b.recycle(); });
    viewer.show();
  }

  private void editTipPoint(List<String[]> rows, int index, int imgIdx,
      java.util.function.Consumer<Boolean> changed, Learning.Draft sample) {
    boolean add = index == rows.size();
    String[] old = add ? new String[] {"", "", "-1"} : rows.get(index);
    ScrollView scroll = new ScrollView(this);
    LinearLayout form = box(null, false);
    pad(form, 16, 8);
    scroll.addView(form);
    final Bitmap[] previewBmp = {null};
    final ImageView[] previewView = {null};
    if (!add && imgIdx >= 0 && imgIdx < draft.images.size()) {
      Bitmap b = draft.bitmap(imgIdx, 900);
      if (b != null) {
        previewBmp[0] = b;
        LinearLayout picCard = box(form, false);
        bg(picCard, theme.accentSoft, 10);
        pad(picCard, 6, 6);
        ImageView img = new ImageView(this);
        previewView[0] = img;
        img.setAdjustViewBounds(true);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setMaxHeight(dp(180));
        img.setImageBitmap(b);
        img.setContentDescription("图" + (imgIdx + 1) + "，点击放大查看");
        picCard.addView(img, -1, -2);
        TextView tip = label(picCard, "图" + (imgIdx + 1) + " · 点击放大查看", 12, theme.accent);
        tip.setGravity(Gravity.CENTER);
        pad(tip, 2, 4);
        picCard.setOnClickListener(v -> previewTipImage(imgIdx));
        gap(form, 8);
      } else {
        label(form, "图" + (imgIdx + 1) + " 关联图片已缺失或无法读取，仍可继续编辑。", 13, theme.warm);
        gap(form, 6);
      }
    }
    EditText first = input(form, "主题词（可选），如 蚝油、火候", old[0], false);
    EditText second = input(form, "要点说明", old[1], true);
    second.setMaxLines(6);
    AlertDialog dialog = theme.dialog(this).setTitle(add ? "添加要点" : "修改要点")
        .setView(scroll).setNegativeButton("取消", null).setPositiveButton("确定", null).create();
    dialog.setOnDismissListener(d -> {
      if (previewView[0] != null) previewView[0].setImageDrawable(null);
      if (previewBmp[0] != null && !previewBmp[0].isRecycled()) previewBmp[0].recycle();
    });
    if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    dialog.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String a = first.getText().toString().trim(), b = second.getText().toString().trim();
      if (a.isEmpty() && b.isEmpty()) {
        second.setError("请填写要点说明");
        return;
      }
      String[] row = new String[] {a, b, old.length >= 3 && !old[2].isEmpty() ? old[2] : "-1"};
      if (add) rows.add(row);
      else if (Arrays.equals(old, row)) { dialog.dismiss(); return; }
      else {
        sample.origin.put(row, sample.origin.remove(old));
        rows.set(index, row);
      }
      changed.accept(add);
      dialog.dismiss();
    });
  }

  private void tipPointRows(LinearLayout controls, LinearLayout list, ScrollView listScroll,
      List<String[]>[] manualRef, List<String> baseImages, Learning.Draft sample, Runnable onEdit) {
    controls.removeAllViews();
    list.removeAllViews();
    boolean manual = manualRef[0] != null;
    if (!manual || sample.before == null) {
      sample.body = body.getText().toString();
      sample.pages = draft.tipPages();
      sample.pageNames = new ArrayList<>(draft.images);
    }
    String curTitle = draft.url.isEmpty() ? name.getText().toString() : draft.title;
    List<String[]> rows = new ArrayList<>(manual ? manualRef[0] : Import.tipPoints(curTitle, sample.body, draft.images, draft.readings));
    if (!manual || sample.before == null) sample.start(rows, manual);
    Runnable redraw = () -> tipPointRows(controls, list, listScroll, manualRef, baseImages, sample, onEdit);
    Runnable changed = () -> {
      int y = listScroll.getScrollY();
      if (!manual) { baseImages.clear(); baseImages.addAll(draft.images); }
      manualRef[0] = rows;
      redraw.run();
      afterLayout(listScroll, () -> listScroll.scrollTo(0, y));
    };
    java.util.function.Consumer<Boolean> edited = isAdd -> {
      int y = listScroll.getScrollY();
      if (!manual) { baseImages.clear(); baseImages.addAll(draft.images); }
      manualRef[0] = rows;
      redraw.run();
      if (isAdd) afterLayout(listScroll, () -> listScroll.scrollTo(0, Math.max(0, list.getHeight() - listScroll.getHeight())));
      else afterLayout(listScroll, () -> listScroll.scrollTo(0, y));
      if (onEdit != null) onEdit.run();
    };
    LinearLayout head = box(controls, true);
    head.setGravity(Gravity.CENTER_VERTICAL);
    grow(label(head, "技巧要点" + (manual ? " · 手动" : " · 自动"), 16, theme.accent));
    imageTool(head, "清空", () -> { if (rows.isEmpty()) return; rows.clear(); edited.accept(false); });
    imageTool(head, manual ? "恢复自动" : "重新提取", () -> {
      int y = listScroll.getScrollY();
      manualRef[0] = null;
      redraw.run();
      afterLayout(listScroll, () -> listScroll.scrollTo(0, y));
    });
    TextView addBtn = action(controls, "＋ 添加要点", false,
        () -> editTipPoint(rows, rows.size(), -1, edited, sample));
    addBtn.setMinHeight(dp(40));
    pad(addBtn, 12, 6);
    Map<Integer, Integer> firstByImg = new TreeMap<>();
    View[] rowViews = new View[rows.size()];
    for (int i = 0; i < rows.size(); i++) {
      int n = i;
      String[] row = rows.get(i);
      LinearLayout line = box(list, true);
      line.setGravity(Gravity.CENTER_VERTICAL);
      rowViews[i] = line;
      String text = (row[0].isEmpty() ? "" : row[0] + "：") + row[1];
      int imgIdx = mapTipImage(row.length > 2 ? row[2] : "-1", manual ? baseImages : draft.images, draft.images);
      if (imgIdx >= 0 && imgIdx < draft.images.size() && !firstByImg.containsKey(imgIdx))
        firstByImg.put(imgIdx, i);
      TextView item = label(line, (i + 1) + ". " + text, 15, theme.ink);
      grow(item);
      pad(item, 4, 10);
      item.setOnClickListener(v -> editTipPoint(rows, n, imgIdx, edited, sample));
      if (imgIdx >= 0 && imgIdx < draft.images.size()) {
        TextView imgChip = label(line, "图" + (imgIdx + 1), 12, theme.accent);
        imgChip.setSingleLine();
        imgChip.setGravity(Gravity.CENTER);
        imgChip.setMinWidth(dp(34));
        imgChip.setMinHeight(dp(32));
        pad(imgChip, 7, 4);
        imgChip.setBackground(theme.ripple(theme.accentSoft, dp(10), 0, 0));
        imgChip.setContentDescription("查看图" + (imgIdx + 1) + "原图");
        imgChip.setOnClickListener(v -> previewTipImage(imgIdx));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(2);
        imgChip.setLayoutParams(lp);
      }
      TextView up = icon(line, "↑", "上移");
      TextView down = icon(line, "↓", "下移");
      if (n == 0) up.setVisibility(View.INVISIBLE);
      if (n + 1 == rows.size()) down.setVisibility(View.INVISIBLE);
      up.setOnClickListener(v -> { Collections.swap(rows, n, n - 1); changed.run(); });
      down.setOnClickListener(v -> { Collections.swap(rows, n, n + 1); changed.run(); });
      icon(line, "×", "删除").setOnClickListener(v -> { rows.remove(n); edited.accept(false); });
    }
    if (rows.isEmpty()) {
      gap(list, 8);
      label(list, "暂无要点，可点击上方添加。", 14, theme.muted);
    }
    if (!firstByImg.isEmpty()) {
      gap(controls, 6);
      HorizontalScrollView jumpScroll = new HorizontalScrollView(this);
      jumpScroll.setHorizontalScrollBarEnabled(false);
      LinearLayout jumpRow = box(null, true);
      jumpScroll.addView(jumpRow);
      TextView jumpTip = label(jumpRow, "按图定位：", 12, theme.muted);
      jumpTip.setSingleLine();
      for (Map.Entry<Integer, Integer> entry : firstByImg.entrySet()) {
        int targetIdx = entry.getValue();
        TextView chip = label(jumpRow, "图" + (entry.getKey() + 1), 13, theme.accent);
        chip.setSingleLine();
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(32));
        pad(chip, 10, 4);
        chip.setBackground(theme.ripple(theme.accentSoft, dp(12), 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> listScroll.post(() -> listScroll.smoothScrollTo(0, rowViews[targetIdx].getTop())));
      }
      controls.addView(jumpScroll, -1, -2);
    }
    gap(controls, 4);
    label(controls, "点文字修改，箭头调序；可随时恢复自动提取", 12, theme.muted);
    gap(list, 12);
  }

  private SharedPreferences draftPrefs() { return getSharedPreferences(DRAFT_PREFS, MODE_PRIVATE); }
  private boolean hasEditorDraft() { return !draftPrefs().getString(KEY_DRAFT, "").isEmpty(); }
  private void clearEditorDraft() { draftPrefs().edit().remove(KEY_DRAFT).apply(); }

  private JSONObject loadEditorDraft() {
    String raw = draftPrefs().getString(KEY_DRAFT, "");
    if (raw.isEmpty()) return null;
    try { return new JSONObject(raw); } catch (Exception e) { clearEditorDraft(); return null; }
  }

  private void discardEditorDraft() {
    JSONObject d = loadEditorDraft();
    clearEditorDraft();
    if (d != null && d.optBoolean("isNew", false)) {
      String id = d.optString("recipeId", "");
      if (Backup.safeName(id)) {
        File dir = new File(root, id);
        if (dir.isDirectory() && !new File(dir, "recipe.json").exists()) Backup.deleteTree(dir);
      }
    }
  }

  private static JSONArray rowsToJson(List<String[]> rows) {
    JSONArray arr = new JSONArray();
    if (rows != null) for (String[] r : rows) {
      JSONArray item = new JSONArray();
      for (String s : r) item.put(s == null ? "" : s);
      arr.put(item);
    }
    return arr;
  }

  private static List<String[]> jsonToRows(JSONArray arr, int cols) {
    List<String[]> list = new ArrayList<>();
    for (int i = 0; arr != null && i < arr.length(); i++) {
      JSONArray item = arr.optJSONArray(i);
      if (item == null) continue;
      String[] row = new String[cols];
      for (int c = 0; c < cols; c++) row[c] = item.optString(c, "");
      list.add(row);
    }
    return list;
  }

  private boolean matchesEditorDraft(Recipe r, String summary) {
    JSONObject d = loadEditorDraft();
    if (d == null) return false;
    boolean targetNew = !r.virtual && !r.data().getBaseFile().exists(), draftNew = d.optBoolean("isNew", false);
    if (!draftNew && !targetNew) return r.dir.getName().equals(d.optString("recipeId", ""));
    return draftNew && targetNew && r.title.isEmpty() && r.text.isEmpty() && r.url.isEmpty() && r.images.isEmpty() && summary.isEmpty();
  }

  private void maybePromptDraftOnHome() {
    if (draftChecked || !clipboardPage || busy || guidePending || isFinishing() || isDestroyed() || !hasEditorDraft()) return;
    draftChecked = true;
    promptRestoreDraft(null);
  }

  private void promptRestoreDraft(Runnable onDiscard) {
    JSONObject d = loadEditorDraft();
    if (d == null) { if (onDiscard != null) onDiscard.run(); return; }
    String title = d.optString("title", "").trim();
    boolean isNew = d.optBoolean("isNew", false), isTip = "tip".equals(d.optString("kind", ""));
    String label = title.isEmpty() ? (isTip ? "未命名技巧" : "未命名菜谱") : "《" + title + "》";
    theme.dialog(this).setTitle("恢复未保存草稿")
        .setMessage("检测到上次未保存的" + (isNew ? "新建" : "编辑") + "草稿：" + label + "，是否恢复继续编辑？")
        .setCancelable(false)
        .setNegativeButton("放弃", (dg, w) -> { discardEditorDraft(); if (onDiscard != null) onDiscard.run(); })
        .setPositiveButton("恢复上次草稿", (dg, w) -> restoreEditorDraft(d)).show();
  }

  private void restoreEditorDraft(JSONObject d) {
    String id = d.optString("recipeId", "");
    Recipe target = null;
    if (!d.optBoolean("isNew", false) && Backup.safeName(id)) {
      for (Recipe r : book) if (id.equals(r.dir.getName())) { target = r; break; }
      if (target == null) {
        Recipe disk = new Recipe(new File(root, id));
        if (disk.data().getBaseFile().exists()) try { disk.load(); target = disk; } catch (Exception ignored) {}
      }
    }
    if (target == null) target = new Recipe(new File(root, Backup.safeName(id) ? id : UUID.randomUUID().toString()));
    if (target.virtual) target = target.virtualCopy(target.dir);
    String childKey = d.optString("childKey", "");
    // 简洁模式的子菜草稿只恢复该菜的编辑行，不覆盖合集的共用字段。
    if (!simple || childKey.isEmpty()) {
      target.kind = d.optString("kind", target.kind);
      if (target.url.isEmpty()) target.url = d.optString("url", "");
      String title = d.optString("title", "");
      if (target.url.isEmpty()) target.title = title; else target.alias = title.equals(target.title) ? "" : title;
      target.category = d.optString("category", "");
      target.tag = d.optString("tag", "");
      target.text = d.optString("text", "");
      JSONArray imgs = d.optJSONArray("images");
      if (imgs != null) {
        target.images.clear();
        for (int i = 0; i < imgs.length(); i++) {
          String img = imgs.optString(i, "");
          if (Backup.safeRecipeFile(img) && new File(target.dir, img).isFile()) target.images.add(img);
        }
      }
    }
    String[] matchedChild = null;
    if (!childKey.isEmpty()) for (String[] dish : target.children()) if (childKey.equals(dish[4])) { matchedChild = dish; break; }
    if (simple && !childKey.isEmpty() && matchedChild == null) {
      say("找不到对应的子菜，请从合集重新打开。");
      return;
    }
    if (d.has("foods")) target.foods.put(childKey, jsonToRows(d.optJSONArray("foods"), 3));
    if (d.has("steps")) target.steps.put(childKey, jsonToRows(d.optJSONArray("steps"), 2));
    if (d.has("tipPoints")) target.manualTipPoints = jsonToRows(d.optJSONArray("tipPoints"), 3);
    if (!target.virtual && !target.data().getBaseFile().exists()) importPreview = target;
    showEditor(target, "已恢复上次未保存的草稿，可继续编辑或保存。", matchedChild, true);
  }

  void editor(Recipe r, String summary, String[] child) {
    openEditor(r, summary, child, true);
  }

  private void openEditor(Recipe r, String summary, String[] child, boolean checkDraft) {
    if (checkDraft && matchesEditorDraft(r, summary)) {
      promptRestoreDraft(() -> openEditor(r, summary, child, false));
      return;
    }
    showEditor(r.virtual ? r.virtualCopy(r.dir) : r, summary, child, false);
  }

  private void showEditor(Recipe r, String summary, String[] child, boolean restored) {
    draft = r;
    boolean tip = child == null && r.isTip();
    boolean canEditRows = child != null || r.children().isEmpty();
    boolean canLearn = !simple && (tip || canEditRows);
    boolean singleChild = simple && child != null;
    String[] category = {r.category};
    boolean protectCollection = simple && (singleChild || !canEditRows);
    imageHistory.clear();
    Runnable quit =
        () ->
            theme.dialog(this)
                .setMessage("放弃本次编辑？")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton(
                    "放弃",
                    (d, w) -> {
                      draft = null;
                      saveDraftSnapshot = null;
                      clearEditorDraft();
                      imageHistory.clear();
                      openEditorPhotos = null;
                      syncEditorPhotos = null;
                      if (r.virtual) {
                        r.clean(true);
                        home();
                        return;
                      }
                      if (importPreview == r) {
                        importPreview = null;
                        r.clean(true);
                        onRecipeRemoved(r.dir.getName());
                        home();
                        return;
                      }
                      try {
                        r.load();
                        r.clean(false);
                        if (singleChild) detail(r, child, () -> detail(r), false, ""); else detail(r);
                      } catch (Exception e) {
                        if (!r.data().getBaseFile().exists()) { r.clean(true); onRecipeRemoved(r.dir.getName()); }
                        home();
                      }
                    })
                .show();
    LinearLayout layout = box(null, false);
    layout.setFocusableInTouchMode(true);
    LinearLayout head = box(layout, true);
    pad(head, 10, 6);
    TextView cancelBtn = action(head, "取消", false, quit);
    cancelBtn.setSingleLine();
    pad(cancelBtn, 10, 8);
    head.addView(new Space(this), dp(6), 1);
    TextView headTitle = label(head, tip ? "编辑技巧" : "编辑菜谱", 19, theme.ink);
    headTitle.setSingleLine();
    headTitle.setEllipsize(TextUtils.TruncateAt.END);
    grow(headTitle);
    boolean[] learnOn = {false}, learnHinted = {false};
    TextView learnBtn;
    if (canLearn) {
      head.addView(new Space(this), dp(6), 1);
      learnBtn = label(head, "学习", 14, theme.body);
      learnBtn.setSingleLine();
      learnBtn.setGravity(Gravity.CENTER);
      learnBtn.setMinHeight(dp(46));
      pad(learnBtn, 10, 8);
      learnBtn.setTypeface(Typeface.DEFAULT_BOLD);
    } else learnBtn = null;
    Runnable refreshLearn = () -> {
      if (learnBtn == null) return;
      boolean on = learnOn[0];
      learnBtn.setText(on ? "✓ 学习" : "学习");
      learnBtn.setTextColor(on ? Color.WHITE : theme.body);
      learnBtn.setSelected(on);
      learnBtn.setContentDescription(on ? "学习已开启，点击关闭" : "学习已关闭，点击开启");
      int green = theme.dark ? 0xff2E7D52 : 0xff286047;
      learnBtn.setBackground(on
          ? theme.ripple(green, dp(15), 0, 0)
          : theme.ripple(theme.surface, dp(15), theme.border, dp(1)));
    };
    java.util.function.Consumer<Boolean> setLearn = on -> {
      learnOn[0] = on;
      refreshLearn.run();
    };
    if (learnBtn != null) {
      refreshLearn.run();
      learnBtn.setOnClickListener(v -> {
        setLearn.accept(!learnOn[0]);
        if (learnOn[0]) say("仅用于识别纠错，个人调整请关闭；会保留原文和图片文字");
      });
    }
    Runnable onManualEdit = () -> {
      if (canLearn && !learnOn[0] && !learnHinted[0]) {
        learnHinted[0] = true;
        Toast.makeText(this, "可点顶部「学习」记录本次纠错", Toast.LENGTH_SHORT).show();
      }
    };
    LinearLayout tabBar = box(layout, true);
    pad(tabBar, 12, 4);
    UiKit.line(layout, theme.divider);
    FrameLayout contentHost = new FrameLayout(this);
    layout.addView(contentHost, new LinearLayout.LayoutParams(-1, 0, 1));
    ScrollView basicScroll = new ScrollView(this);
    page = box(null, false);
    basicScroll.addView(page);
    pad(page, 17, 10);
    page.setFocusableInTouchMode(true);
    contentHost.addView(basicScroll, -1, -1);
    String[] tabNames = tip ? new String[] {"基本信息", "要点", "配图"}
        : !canEditRows ? new String[] {"基本信息", "配图"}
        : new String[] {"基本信息", "食材", simple ? "做法" : "步骤", "配图"};
    int photoIdx = tabNames.length - 1;
    View[] panels = new View[tabNames.length];
    panels[0] = basicScroll;
    LinearLayout tipControls = null, tipList = null;
    ScrollView tipScroll = null;
    LinearLayout foodControls = null, foodList = null, stepControls = null, stepList = null;
    ScrollView foodScroll = null, stepScroll = null;
    if (tip) {
      LinearLayout tipPanel = box(null, false);
      tipControls = box(tipPanel, false);
      pad(tipControls, 17, 8);
      UiKit.line(tipPanel, theme.divider);
      tipScroll = new ScrollView(this);
      tipList = box(null, false);
      tipScroll.addView(tipList);
      pad(tipList, 17, 4);
      tipPanel.addView(tipScroll, new LinearLayout.LayoutParams(-1, 0, 1));
      contentHost.addView(tipPanel, -1, -1);
      panels[1] = tipPanel;
    } else if (canEditRows) {
      LinearLayout foodPanel = box(null, false);
      foodControls = box(foodPanel, false);
      pad(foodControls, 17, 8);
      UiKit.line(foodPanel, theme.divider);
      foodScroll = new ScrollView(this);
      foodList = box(null, false);
      foodScroll.addView(foodList);
      pad(foodList, 17, 4);
      foodPanel.addView(foodScroll, new LinearLayout.LayoutParams(-1, 0, 1));
      contentHost.addView(foodPanel, -1, -1);
      panels[1] = foodPanel;
      LinearLayout stepPanel = box(null, false);
      stepControls = box(stepPanel, false);
      pad(stepControls, 17, 8);
      UiKit.line(stepPanel, theme.divider);
      stepScroll = new ScrollView(this);
      stepList = box(null, false);
      stepScroll.addView(stepList);
      pad(stepList, 17, 4);
      stepPanel.addView(stepScroll, new LinearLayout.LayoutParams(-1, 0, 1));
      contentHost.addView(stepPanel, -1, -1);
      panels[2] = stepPanel;
    }
    ScrollView photoScroll = new ScrollView(this);
    LinearLayout photoPage = box(null, false);
    photoScroll.addView(photoPage);
    pad(photoPage, 17, 10);
    contentHost.addView(photoScroll, -1, -1);
    panels[photoIdx] = photoScroll;
    pics = box(photoPage, false);
    pictureBar = box(layout, true);
    pad(pictureBar, 12, 6);
    TextView[] tabs = new TextView[tabNames.length];
    int[] curTab = {0};
    java.util.function.IntConsumer selectTab = index -> {
      if (index < 0 || index >= panels.length) return;
      if (index != 0 && curTab[0] == 0) layout.requestFocus();
      curTab[0] = index;
      for (int i = 0; i < panels.length; i++) {
        boolean on = i == index;
        panels[i].setVisibility(on ? View.VISIBLE : View.GONE);
        tabs[i].setSelected(on);
        tabs[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabs[i].setTextColor(on ? theme.accent : theme.muted);
        bg(tabs[i], on ? theme.accentSoft : Color.TRANSPARENT, 14);
      }
      pictureBar.setVisibility(!protectCollection && (index == photoIdx || !selectedImages.isEmpty()) ? View.VISIBLE : View.GONE);
    };
    for (int i = 0; i < tabNames.length; i++) {
      int idx = i;
      TextView tab = label(tabBar, tabNames[i], 14, theme.muted);
      tab.setSingleLine();
      tab.setEllipsize(TextUtils.TruncateAt.END);
      tab.setGravity(Gravity.CENTER);
      tab.setMinHeight(dp(simple ? 48 : 40));
      pad(tab, 4, 6);
      grow(tab);
      tab.setOnClickListener(v -> selectTab.accept(idx));
      tabs[i] = tab;
    }
    show(layout, quit);
    page.requestFocus();
    if (!summary.isEmpty()) {
      label(page, summary, 15, theme.warm);
      gap(page, 12);
    }
    if (singleChild) {
      label(page, child[0], 20, theme.ink);
      label(page, "分类：" + Import.type(child[0], child[1]) + " · 仅修改这道菜的食材和做法。", 15, theme.muted);
    } else if (protectCollection) label(page, "可修改合集标题和分类。要编辑食材或做法，请先打开其中一道菜。", 14, theme.warm);
    else if (child != null) label(page, "菜名、标签、正文和配图会修改整篇合集。", 14, theme.warm);
    if (!singleChild) label(page, tip ? "技巧标题" : (child == null ? "菜名" : "合集标题"), 15, theme.accent);
    String initialName = r.name(), initialAlias = r.alias;
    name = input(page, tip ? "输入技巧标题" : "菜名或合集标题", initialName, false);
    if (singleChild) name.setVisibility(View.GONE);
    else if (simple) {
      label(page, "分类", 15, theme.accent);
      typeBar(page, "自动", category[0].isEmpty() ? "自动" : category[0],
          type -> category[0] = type.equals("自动") ? "" : type);
    }
    if (!simple) {
      if (!r.url.isEmpty() && !r.title.isEmpty()) label(page, "原题：" + r.title, 14, theme.muted);
      label(page, tip ? "分类" : "类型（合集内的菜按各自做法自动分类）", 15, theme.accent);
      typeBar(page, tip ? Recipe.TIP_TYPES : Recipe.TYPES, "自动", r.category.isEmpty() ? "自动" : r.category,
          type -> r.category = type.equals("自动") ? "" : type);
      label(page, "自定义标签", 15, theme.accent);
      tag = input(page, tip ? "例如：调料时机、新手必看" : "例如：海鲜、快手菜", r.tag, false);
    }
    else tag = null;
    LinearLayout bodyHead = box(page, true);
    bodyHead.setGravity(Gravity.CENTER_VERTICAL);
    grow(label(bodyHead, "正文", 15, theme.accent));
    if (!simple) {
      TextView tidy = action(bodyHead, "整理正文", false, () -> {
        String normalized = body.getText().toString().replace("\r\n", "\n").replace("\r", "\n");
        int[] stats = new int[2];
        String cleaned = VideoFrames.cleanBody(normalized, stats);
        if (cleaned.equals(normalized)) {
          say("正文已经很整洁，无需整理");
          return;
        }
        String summaryText = stats[0] > 0 && stats[1] > 0
            ? "将修正 " + stats[0] + " 处错字或杂符、合并 " + stats[1] + " 处重复行，应用后可在保存前继续编辑："
            : stats[1] > 0 ? "将合并 " + stats[1] + " 处重复行，应用后可在保存前继续编辑："
            : "将修正 " + stats[0] + " 处错字或杂符，应用后可在保存前继续编辑：";
        ScrollView previewScroll = new ScrollView(this);
        LinearLayout previewBox = box(null, false);
        pad(previewBox, 18, 12);
        label(previewBox, summaryText, 13, theme.muted);
        gap(previewBox, 8);
        label(previewBox, cleaned, 14, theme.ink);
        previewScroll.addView(previewBox);
        theme.dialog(this)
            .setTitle("整理正文")
            .setView(previewScroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("应用整理", (d, w) -> {
              body.setText(cleaned);
              say("已整理正文，保存后生效");
            })
            .show();
      });
      tidy.setMinHeight(dp(34));
      tidy.setTextSize(13);
      pad(tidy, 10, 4);
    }
    gap(page, 6);
    body = input(page, "食材、做法或原文", r.text, true);
    body.setMaxLines(6);
    if (protectCollection) {
      bodyHead.setVisibility(View.GONE);
      body.setVisibility(View.GONE);
      if (!singleChild) tabBar.setVisibility(View.GONE);
    } else if (simple && (!r.foods.isEmpty() || !r.steps.isEmpty())) {
      label(page, "已有单独保存的食材或步骤，会优先使用。请在「食材」或「做法」中调整。", 14, theme.muted);
    }
    body.setVerticalScrollBarEnabled(true);
    body.setOnTouchListener((v, event) -> {
      if (event.getActionMasked() == MotionEvent.ACTION_DOWN
          && (v.canScrollVertically(-1) || v.canScrollVertically(1)))
        v.getParent().requestDisallowInterceptTouchEvent(true);
      return false;
    });
    if (!r.url.isEmpty()) {
      label(page, "已保留来源链接", 14, theme.muted);
      gap(page, 8);
    }
    @SuppressWarnings("unchecked")
    List<String[]>[] tipPointsRef = new List[] {null};
    if (r.manualTipPoints != null) {
      List<String[]> copy = new ArrayList<>(r.manualTipPoints.size());
      for (String[] row : r.manualTipPoints) copy.add(row.clone());
      tipPointsRef[0] = copy;
    }
    String key = child == null ? "" : child[4];
    Map<String, List<String[]>> foods = new HashMap<>(r.foods), steps = new HashMap<>(r.steps);
    Learning.Draft foodSample = new Learning.Draft(), stepSample = new Learning.Draft(), tipSample = new Learning.Draft();
    List<String> tipBaseImages = new ArrayList<>(r.images);
    if (tip) {
      tipPointRows(tipControls, tipList, tipScroll, tipPointsRef, tipBaseImages, tipSample, onManualEdit);
    } else if (!canEditRows) {
      if (!simple) label(page, "要调整食材和步骤，请进入合集内对应菜品的详情，点「编辑」。", 14, theme.muted);
    } else if (simple) {
      // 打开对应页时读取最新正文和配图；手动编辑的列表始终优先。
      LinearLayout fc = foodControls, fl = foodList, sc = stepControls, sl = stepList;
      ScrollView fs = foodScroll, ss = stepScroll;
      tabs[1].setOnClickListener(v -> {
        correctionRows(fc, fl, fs, key, true, foods, child, foodSample, null);
        selectTab.accept(1);
      });
      tabs[2].setOnClickListener(v -> {
        correctionRows(sc, sl, ss, key, false, steps, child, stepSample, null);
        selectTab.accept(2);
      });
    } else {
      correctionRows(foodControls, foodList, foodScroll, key, true, foods, child, foodSample, onManualEdit);
      correctionRows(stepControls, stepList, stepScroll, key, false, steps, child, stepSample, onManualEdit);
    }
    final LinearLayout fTipControls = tipControls, fTipList = tipList;
    final ScrollView fTipScroll = tipScroll;
    List<String> lastTipImages = new ArrayList<>(r.images);
    openEditorPhotos = () -> {
      selectTab.accept(photoIdx);
      photoScroll.post(() -> photoScroll.smoothScrollTo(0, 0));
    };
    syncEditorPhotos = () -> {
      tabs[photoIdx].setText(draft.images.isEmpty() ? "配图" : "配图 " + draft.images.size());
      pictureBar.setVisibility(curTab[0] == photoIdx || !selectedImages.isEmpty() ? View.VISIBLE : View.GONE);
      if (tip && !lastTipImages.equals(draft.images)) {
        int y = fTipScroll.getScrollY();
        lastTipImages.clear();
        lastTipImages.addAll(draft.images);
        tipPointRows(fTipControls, fTipList, fTipScroll, tipPointsRef, tipBaseImages, tipSample, onManualEdit);
        afterLayout(fTipScroll, () -> fTipScroll.scrollTo(0, y));
      }
    };
    head.addView(new Space(this), dp(6), 1);
    TextView saveBtn = action(head, "保存", true, () -> {
      if (!selectedImages.isEmpty()) {
        selectTab.accept(photoIdx);
        say("请先移除选中图片或取消勾选");
        return;
      }
      String t = name.getText().toString().trim();
      if (!singleChild && t.isEmpty()) {
        selectTab.accept(0);
        name.requestFocus();
        name.setError(tip ? "请填写技巧标题" : "请填写菜名");
        basicScroll.post(() -> basicScroll.smoothScrollTo(0, 0));
        return;
      }
      String nextText = body.getText().toString();
      boolean changedText = !protectCollection && !r.text.equals(nextText);
      boolean changedSource = changedText || (!protectCollection && !tipBaseImages.equals(r.images));
      String oldText = r.text, oldRawText = r.rawText, oldVideoCaptions = r.videoCaptions;
      if (simple && !singleChild) r.category = category[0];
      if (!singleChild) {
        if (r.url.isEmpty()) r.title = t;
        else r.alias = t.equals(initialName) ? initialAlias : t;
      }
      if (!protectCollection) {
        r.text = nextText;
        if (changedText) {
          r.rawText = "";
          r.videoCaptions = "";
        }
      }
      if (!simple) r.tag = tag.getText().toString();
      if (tip) {
        List<Learning> samples = new ArrayList<>(r.lessons);
        if (learnOn[0]) tipSample.appendTip(samples, t, tipPointsRef[0]);
        int added = samples.size() - r.lessons.size();
        List<String[]> savePoints = null;
        if (tipPointsRef[0] != null) {
          savePoints = new ArrayList<>(tipPointsRef[0].size());
          for (String[] row : tipPointsRef[0]) {
            String[] copy = row.clone();
            if (copy.length >= 3) copy[2] = String.valueOf(mapTipImage(copy[2], tipBaseImages, r.images));
            savePoints.add(copy);
          }
        }
        try {
          r.saveTipEdits(savePoints, samples, r.decisions);
          onRecipeChanged(r);
        } catch (Recipe.TooLarge e) {
          r.text = oldText; r.rawText = oldRawText; r.videoCaptions = oldVideoCaptions;
          if (added == 0) say(e.getMessage());
          else theme.dialog(this).setTitle("加入学习后超过 4 MB")
              .setMessage("本次尚未保存。可关闭顶部「学习」后再次保存，已有学习历史不变。")
              .setNegativeButton("继续编辑", null).setPositiveButton("关闭学习", (d, w) -> setLearn.accept(false)).show();
          return;
        } catch (Exception e) {
          r.text = oldText; r.rawText = oldRawText; r.videoCaptions = oldVideoCaptions;
          say("保存失败，请检查存储空间后重试");
          return;
        }
        if (added > 0) say("已加入学习中心");
        importPreview = null;
        draft = null;
        saveDraftSnapshot = null;
        clearEditorDraft();
        imageHistory.clear();
        detail(r);
        return;
      }
      List<String[]> dishes = r.children();
      String[] selected = null;
      int matches = 0;
      for (String[] dish : dishes) if (key.equals(dish[4])) { selected = dish; matches++; }
      boolean changedRows = foods.get(key) != r.foods.get(key) || steps.get(key) != r.steps.get(key);
      if ((singleChild || foods.containsKey(key) && foods.get(key) != r.foods.get(key)
          || steps.containsKey(key) && steps.get(key) != r.steps.get(key))
          && (child == null ? !dishes.isEmpty() : matches != 1)) {
        say("无法唯一对应这道菜，请恢复自动并先保存合集，再进入对应菜品编辑");
        return;
      }
      List<Learning> samples = new ArrayList<>(r.lessons);
      if (learnOn[0]) {
        String title = child == null ? r.name() : child[0];
        foodSample.append(samples, key, true, title, foods.get(key));
        stepSample.append(samples, key, false, title, steps.get(key));
      }
      int added = samples.size() - r.lessons.size();
      try {
        r.saveEdits(foods, steps, samples, r.decisions);
        // 单菜按菜谱或子菜 ID 恢复旧步骤，编辑后只让对应进度失效。今日多菜另按内容签名。
        if (simple && (changedSource || changedRows || restored && canEditRows))
          CookAssistant.cancelTimers(this, child == null ? r.dir.getName() : child[3]);
        onRecipeChanged(r);
      } catch (Recipe.TooLarge e) {
        r.text = oldText; r.rawText = oldRawText; r.videoCaptions = oldVideoCaptions;
        if (added == 0) say(e.getMessage());
        else theme.dialog(this).setTitle("加入学习后超过 4 MB")
            .setMessage("本次尚未保存。可关闭顶部「学习」后再次保存，已有学习历史不变。")
            .setNegativeButton("继续编辑", null).setPositiveButton("关闭学习", (d, w) -> setLearn.accept(false)).show();
        return;
      } catch (Exception e) {
        r.text = oldText; r.rawText = oldRawText; r.videoCaptions = oldVideoCaptions;
        say("保存失败，请检查存储空间后重试");
        return;
      }
      if (added > 0) say("已加入学习中心");
      importPreview = null;
      draft = null;
      saveDraftSnapshot = null;
      clearEditorDraft();
      imageHistory.clear();
      if (selected == null) detail(r);
      else detail(r, selected, () -> detail(r), false, "");
    });
    saveBtn.setSingleLine();
    pad(saveBtn, 10, 8);
    boolean isNewDraft = !r.virtual && !r.data().getBaseFile().exists();
    java.util.function.Supplier<String> buildDraftJson = () -> {
      try {
        JSONObject o = new JSONObject()
            .put("recipeId", r.dir.getName())
            .put("isNew", isNewDraft)
            .put("kind", r.kind)
            .put("url", r.url)
            .put("title", name.getText().toString())
            .put("category", simple ? category[0] : r.category)
            .put("tag", simple ? r.tag : tag.getText().toString())
            .put("text", body.getText().toString())
            .put("images", new JSONArray(r.images))
            .put("childKey", key);
        if (tip && tipPointsRef[0] != null) o.put("tipPoints", rowsToJson(tipPointsRef[0]));
        if (!tip && foods.containsKey(key)) o.put("foods", rowsToJson(foods.get(key)));
        if (!tip && steps.containsKey(key)) o.put("steps", rowsToJson(steps.get(key)));
        return o.toString();
      } catch (Exception e) { return ""; }
    };
    String initialDraftJson = buildDraftJson.get();
    saveDraftSnapshot = () -> {
      if (draft != r) return;
      String cur = buildDraftJson.get();
      if (cur.isEmpty()) return;
      boolean hasContent = !name.getText().toString().trim().isEmpty()
          || !body.getText().toString().trim().isEmpty()
          || !(simple ? r.tag : tag.getText().toString()).trim().isEmpty()
          || !(simple ? category[0] : r.category).isEmpty() || !r.images.isEmpty() || !r.url.isEmpty()
          || (tip ? tipPointsRef[0] != null : (foods.containsKey(key) || steps.containsKey(key)));
      if (isNewDraft && !hasContent) return;
      if (isNewDraft || !cur.equals(initialDraftJson))
        draftPrefs().edit().putString(KEY_DRAFT, cur).apply();
    };
    selectTab.accept(0);
    if (singleChild) {
      selectedImages.clear();
      int image = Integer.parseInt(child[2]);
      if (image >= 0 && image < r.images.size()) {
        thumb(pics, r, image);
        pics.setOnClickListener(v -> previewTipImage(image));
      } else label(pics, "这道菜没有单独配图。", 15, theme.muted);
    } else refresh();
  }

  void pictureActions() {
    pictureBar.removeAllViews();
    if (!selectedImages.isEmpty()) {
      pair(pictureBar, "取消勾选", this::refresh, "移除 " + selectedImages.size() + " 张", () -> {
        imageHistory.push(new ArrayList<>(draft.images));
        draft.images.removeAll(selectedImages);
        refresh();
      });
    } else {
      TextView countBtn = action(pictureBar, "配图 · " + draft.images.size(), false, () -> {
        if (openEditorPhotos != null) openEditorPhotos.run();
      });
      countBtn.setSingleLine();
      pad(countBtn, 8, 8);
      grow(countBtn);
      if (!imageHistory.isEmpty()) {
        pictureBar.addView(new Space(this), dp(6), 1);
        TextView undoBtn = action(pictureBar, "撤销上步", false, () -> {
          draft.images = imageHistory.pop();
          refresh();
        });
        undoBtn.setSingleLine();
        pad(undoBtn, 8, 8);
        grow(undoBtn);
      }
      pictureBar.addView(new Space(this), dp(6), 1);
      TextView addBtn = action(pictureBar, "添加图片", true, this::pick);
      addBtn.setSingleLine();
      pad(addBtn, 8, 8);
      grow(addBtn);
    }
    if (syncEditorPhotos != null) syncEditorPhotos.run();
  }

  void refresh() {
    selectedImages.clear();
    pictureActions();
    pics.removeAllViews();
    Recipe r = draft;
    if (r.images.isEmpty()) {
      label(pics, "暂无配图，可直接保存或添加图片。", 15, theme.muted);
      return;
    }
    label(pics, "首张为封面 · 点图看大图，勾选可移除（保存后生效）", 14, theme.muted);
    for (int i = 0; i < r.images.size(); i++) {
      int n = i;
      String file = r.images.get(i);
      gap(pics, 9);
      LinearLayout row = box(pics, true);
      pad(row, 6, 6);
      theme.applyCard(row, dp(14), dp(1), 0);
      thumb(row, r, i);
      View pic = row.getChildAt(row.getChildCount() - 1);
      pic.setContentDescription("查看图" + (n + 1) + "原图");
      pic.setOnClickListener(v -> previewTipImage(n));
      CheckBox check = new CheckBox(this);
      check.setText(i == 0 ? "封面" : String.valueOf(i + 1));
      check.setTextColor(theme.ink);
      check.setButtonTintList(android.content.res.ColorStateList.valueOf(theme.accent));
      row.addView(check);
      grow(check);
      row.setOnClickListener(v -> check.toggle());
      check.setOnCheckedChangeListener((v, checked) -> {
        if (checked) selectedImages.add(file);
        else selectedImages.remove(file);
        if (checked) bg(row, theme.accentSoft, 14);
        else theme.applyCard(row, dp(14), dp(1), 0);
        pictureActions();
      });
      if (!simple) action(row, "排序 / 裁图", false, () -> options(r, n));
    }
  }

  void options(Recipe r, int n) {
    theme.dialog(this)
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
    TextView info = label(content, "跳过顶部 0%", 14, theme.muted);
    SeekBar bar = new SeekBar(this);
    bar.setMax(60);
    content.addView(bar, -1, -2);
    Context dialogCtx = theme.wrap(this);
    Spinner choices = new Spinner(dialogCtx);
    choices.setAdapter(
        new ArrayAdapter<>(
            dialogCtx,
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
    theme.dialog(this)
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
    else if (req == 43 || req == 44) {
      Recipe one = req == 44 ? exporting : null;
      exporting = null;
      if (result == RESULT_OK && data != null && data.getData() != null) {
        Uri uri = data.getData();
        try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (Exception ignored) {}
        runExport(uri, one);
      }
    } else if (req == 45 && result == RESULT_OK && data != null && data.getData() != null) {
      runScan(data.getData());
    } else if (req == 46 || req == 47) {
      if (result == RESULT_OK && data != null && data.getData() != null) runTraining(data.getData(), req == 47);
      else say("已取消导出训练数据");
    } else if (req == 48 && result == RESULT_OK && data != null && data.getData() != null) {
      previewFoodModel(data.getData());
    } else if (req == 49 && result == RESULT_OK && data != null && data.getData() != null) {
      evaluateOfficialModel(data.getData());
    } else if (req == 50) {
      if (result == RESULT_OK && data != null && data.getData() != null) runExportOfficial(data.getData());
      else say("已取消导出正式模型包");
    } else if (req == Updater.REQ_UNKNOWN_SOURCES && updater != null) {
      updater.onUnknownSourcesResult();
    }
  }

  private void applyTheme(Theme next) {
    if (theme == next) return;
    theme = next;
    theme.save(this);
    UiKit.applyWindow(getWindow(), theme);
    skipNextAnim = true;
    appearancePage();
  }

  private LinearLayout themeCard(LinearLayout row, Theme t) {
    return UiKit.themeCard(theme, row, t, () -> applyTheme(t));
  }

  private void settingsRow(LinearLayout group, String title, String desc, Runnable click) {
    UiKit.settingsRow(theme, group, title, desc, click);
  }

  private void settingsRow(LinearLayout group, String title, String desc, Integer dotColor, Runnable click) {
    UiKit.settingsRow(theme, group, title, desc, dotColor, click);
  }

  private String versionName() {
    try {
      return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
    } catch (Exception e) {
      return "";
    }
  }

  private boolean needBackupRemind() {
    SharedPreferences sp = getSharedPreferences(BACKUP_PREFS, MODE_PRIVATE);
    return Backup.shouldRemindBackup(exportDirs(null).size(), sp.getLong(KEY_LAST_BACKUP_AT, 0L),
        sp.getInt(KEY_LAST_BACKUP_COUNT, 0), sp.getLong(KEY_BACKUP_SNOOZE, 0L), System.currentTimeMillis());
  }

  private void recordFullBackup(int count) {
    getSharedPreferences(BACKUP_PREFS, MODE_PRIVATE).edit()
        .putLong(KEY_LAST_BACKUP_AT, System.currentTimeMillis())
        .putInt(KEY_LAST_BACKUP_COUNT, count)
        .remove(KEY_BACKUP_SNOOZE).apply();
  }

  private String backupStatus() {
    SharedPreferences sp = getSharedPreferences(BACKUP_PREFS, MODE_PRIVATE);
    return Backup.backupStatusText(sp.getLong(KEY_LAST_BACKUP_AT, 0L),
        sp.getInt(KEY_LAST_BACKUP_COUNT, 0), System.currentTimeMillis());
  }

  private void addBackupRemindCard(Runnable refresh) {
    if (!needBackupRemind()) return;
    LinearLayout boxCard = box(page, false);
    boxCard.setBackground(theme.shape(theme.warmSoft, dp(12), theme.warm, dp(1)));
    pad(boxCard, 12, 10);
    ((LinearLayout.LayoutParams) boxCard.getLayoutParams()).bottomMargin = dp(10);
    label(boxCard, "备份提醒：" + backupStatus(), 14, theme.warmInk).setTypeface(Typeface.DEFAULT_BOLD);
    label(boxCard, "建议定期导出备份，避免换机或误删丢失菜谱与图片。", 12, theme.muted);
    gap(boxCard, 8);
    LinearLayout btns = box(boxCard, true);
    TextView go = action(btns, "立即备份", true, () -> startExport(null));
    pad(go, 12, 6); go.setMinHeight(dp(34)); go.setTextSize(13);
    btns.addView(new Space(this), dp(8), 1);
    TextView snooze = action(btns, "7 天后再提醒", false, () -> {
      getSharedPreferences(BACKUP_PREFS, MODE_PRIVATE).edit()
          .putLong(KEY_BACKUP_SNOOZE, System.currentTimeMillis() + Backup.SNOOZE_MS).apply();
      refresh.run();
    });
    pad(snooze, 12, 6); snooze.setMinHeight(dp(34)); snooze.setTextSize(13);
  }

  private void reviewHints(Recipe r, String key, List<Learning.Hint> hints,
      List<String[]> foods, List<String[]> steps, Runnable refresh) {
    boolean[] accepted = new boolean[hints.size()];
    String[] labels = new String[hints.size()];
    for (int i = 0; i < labels.length; i++) {
      Learning.Hint h = hints.get(i);
      labels[i] = h.label() + (h.indices.size() > 1 ? "（" + h.indices.size() + " 处）" : "")
          + "\n来自《" + h.title + "》" + (h.sources.size() > 1 ? "等 " + h.sources.size() + " 个来源" : "");
    }
    theme.dialog(this).setTitle("勾选采纳，未选将忽略")
        .setMultiChoiceItems(labels, accepted, (d, i, checked) -> accepted[i] = checked)
        .setNegativeButton("取消", null).setPositiveButton("确认保存", (d, w) -> {
          Map<Integer, String> foodChanges = new HashMap<>(), stepChanges = new HashMap<>();
          Map<String, Boolean> decisions = new HashMap<>(r.decisions);
          for (int i = 0; i < hints.size(); i++) {
            Learning.Hint hint = hints.get(i);
            decisions.put(hint.id(key), accepted[i]);
            if (accepted[i]) for (int index : hint.indices)
              (hint.food ? foodChanges : stepChanges).put(index, hint.to);
          }
          Map<String, List<String[]>> newFoods = new HashMap<>(r.foods), newSteps = new HashMap<>(r.steps);
          if (!foodChanges.isEmpty()) newFoods.put(key, Learning.apply(foods, foodChanges));
          if (!stepChanges.isEmpty()) newSteps.put(key, Learning.apply(steps, stepChanges));
          try { r.saveEdits(newFoods, newSteps, r.lessons, decisions); }
          catch (Recipe.TooLarge e) { say(e.getMessage()); return; }
          catch (Exception e) { say("保存失败，请检查存储空间后重试"); return; }
          onRecipeChanged(r);
          refresh.run();
        }).show();
  }

  private void reviewTipHints(Recipe r, List<Learning.Hint> hints, List<String[]> pts, Runnable refresh) {
    boolean[] accepted = new boolean[hints.size()];
    String[] labels = new String[hints.size()];
    for (int i = 0; i < labels.length; i++) {
      Learning.Hint h = hints.get(i);
      labels[i] = h.label() + (h.indices.size() > 1 ? "（" + h.indices.size() + " 处）" : "")
          + "\n来自《" + h.title + "》" + (h.sources.size() > 1 ? "等 " + h.sources.size() + " 个来源" : "");
    }
    theme.dialog(this).setTitle("勾选采纳，未选将忽略")
        .setMultiChoiceItems(labels, accepted, (d, i, checked) -> accepted[i] = checked)
        .setNegativeButton("取消", null).setPositiveButton("确认保存", (d, w) -> {
          Map<Integer, String[]> changes = new HashMap<>();
          Map<String, Boolean> decisions = new HashMap<>(r.decisions);
          for (int i = 0; i < hints.size(); i++) {
            Learning.Hint hint = hints.get(i);
            decisions.put(hint.id(""), accepted[i]);
            if (accepted[i]) for (int index : hint.indices)
              changes.put(index, new String[] {hint.toHeading, hint.to});
          }
          List<String[]> newTips = changes.isEmpty() ? r.manualTipPoints : Learning.applyTips(pts, changes);
          try { r.saveTipEdits(newTips, r.lessons, decisions); }
          catch (Recipe.TooLarge e) { say(e.getMessage()); return; }
          catch (Exception e) { say("保存失败，请检查存储空间后重试"); return; }
          onRecipeChanged(r);
          refresh.run();
        }).show();
  }

  private void confirmLearning(Recipe r, Learning positive, Runnable refresh) {
    String warning = "本菜之前的纠错将保留，但不再提供建议。\n\n";
    theme.dialog(this).setTitle("确认原人数识别结果？").setMessage(warning + positive.description())
        .setNegativeButton("取消", null).setPositiveButton("加入学习", (d, w) -> {
          List<Learning> samples = new ArrayList<>(r.lessons);
          samples.add(positive);
          try { r.saveEdits(r.foods, r.steps, samples, r.decisions); }
          catch (Recipe.TooLarge e) { say(e.getMessage()); return; }
          catch (Exception e) { say("保存失败，请检查存储空间后重试"); return; }
          onRecipeChanged(r);
          refresh.run();
        }).show();
  }

  // 只在 worker 上读写。模型和启用状态一起保存，独立于菜谱及训练数据导出。
  private JSONObject savedFoodModel;
  private volatile List<Learning.Rule> activeRules = Collections.emptyList();
  private File foodModelFile() { return new File(getFilesDir(), "food-model.json"); }
  private File foodModelBackupFile() { return new File(getFilesDir(), "food-model.prev.json"); }

  private void syncActiveRules(JSONObject saved) {
    if (saved == null || !saved.optBoolean("enabled") || !saved.has("rules")) { activeRules = Collections.emptyList(); return; }
    try { activeRules = FoodModel.parseRules(saved.getJSONArray("rules")); }
    catch (Exception e) { activeRules = Collections.emptyList(); }
  }

  private void atomicWriteJson(File file, JSONObject data) throws IOException {
    File temp = new File(getFilesDir(), file.getName() + ".tmp");
    try {
      Files.write(temp.toPath(), data.toString().getBytes("UTF-8"));
      Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally { temp.delete(); }
  }

  private JSONObject readModelFile(File file) throws Exception {
    if (!file.exists()) return null;
    JSONObject saved = new JSONObject(new String(Files.readAllBytes(file.toPath()), "UTF-8"));
    if (saved.has("rules") || FoodModel.PKG_FORMAT.equals(saved.opt("format"))) {
      JSONObject normalized = new JSONObject().put("format", FoodModel.PKG_FORMAT)
          .put("version", saved.get("version")).put("rules", saved.getJSONArray("rules"));
      if (saved.has("model") && !saved.isNull("model")) normalized.put("food", saved.getJSONObject("model"));
      FoodModel.validatePackage(normalized);
    } else FoodModel.validate(saved.getJSONObject("model"));
    return saved;
  }

  private JSONObject loadFoodModel() throws Exception {
    if (savedFoodModel == null && foodModelFile().exists()) {
      savedFoodModel = readModelFile(foodModelFile());
      syncActiveRules(savedFoodModel);
    }
    return savedFoodModel;
  }

  private void saveFoodModel(JSONObject entry, boolean enabled) { saveFoodModel(entry, enabled, false); }

  private void saveFoodModel(JSONObject entry, boolean enabled, boolean backupPrev) {
    runBusy("正在更新模型…", "更新失败，原模型未变", true, p -> {
      File file = foodModelFile(), prevFile = foodModelBackupFile();
      if (entry == null) {
        Files.deleteIfExists(file.toPath()); Files.deleteIfExists(prevFile.toPath());
        savedFoodModel = null; activeRules = Collections.emptyList();
      } else {
        if (backupPrev) {
          JSONObject current = null;
          try { current = readModelFile(file); } catch (Exception ignored) {}
          if (current != null) atomicWriteJson(prevFile, current);
        }
        JSONObject saved = new JSONObject(entry.toString()).put("enabled", enabled);
        atomicWriteJson(file, saved);
        savedFoodModel = saved;
        syncActiveRules(saved);
      }
      return this::learningCenter;
    });
  }

  private void rollbackFoodModel() {
    runBusy("正在回退上一版…", "回退失败，原模型未变", true, p -> {
      JSONObject prev = readModelFile(foodModelBackupFile());
      if (prev == null) throw new IOException("没有可回退的上一版模型");
      JSONObject current = null;
      try { current = readModelFile(foodModelFile()); } catch (Exception ignored) {}
      boolean keepEnabled = current != null ? current.optBoolean("enabled", true) : true;
      JSONObject restored = new JSONObject(prev.toString()).put("enabled", keepEnabled);
      if (current != null) atomicWriteJson(foodModelBackupFile(), current);
      else Files.deleteIfExists(foodModelBackupFile().toPath());
      atomicWriteJson(foodModelFile(), restored);
      savedFoodModel = restored; syncActiveRules(restored);
      return this::learningCenter;
    });
  }

  private String foodModelStats(JSONObject model) {
    String stats = "正样本（确认食材）" + model.optInt("positive") + " · 负样本（误提）" + model.optInt("negative")
        + "\n有效来源 " + model.optInt("groups") + " 个 · 按来源分组验证：";
    JSONObject v = model.optJSONObject("validation");
    if (v == null) return stats + "暂无验证结果，效果未知";
    int tp = v.optInt("tp"), fp = v.optInt("fp"), fn = v.optInt("fn");
    return stats + "\n命中误提 " + tp + " · 误报 " + fp + " · 漏报 " + fn + " · 正确保留 " + v.optInt("tn")
        + "\n提示准确率 " + rate(tp, tp + fp) + " · 误提召回率 " + rate(tp, tp + fn);
  }

  private String modelEntrySummary(JSONObject entry) {
    JSONObject model = entry.optJSONObject("model");
    StringBuilder s = new StringBuilder();
    if (entry.has("rules")) {
      long ver = entry.optLong("version", 0L);
      JSONArray arr = entry.optJSONArray("rules");
      int steps = 0, tips = 0;
      if (arr != null) for (int i = 0; i < arr.length(); i++) {
        JSONObject r = arr.optJSONObject(i);
        if (r != null && "tip".equals(r.optString("kind"))) tips++; else if (r != null) steps++;
      }
      if (ver > 0) s.append("版本 ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ver))).append('\n');
      s.append("纠错规则 ").append(steps + tips).append(" 条（步骤 ").append(steps).append(" · 技巧 ").append(tips).append("）\n");
    }
    s.append(model == null ? "不含食材误提模型" : foodModelStats(model));
    return s.toString();
  }

  private String rate(int hits, int total) {
    return total == 0 ? "无数据" : String.format(Locale.CHINA, "%.1f%%", 100.0 * hits / total);
  }

  private JSONObject parseModelBytes(byte[] bytes, boolean requirePkg) throws Exception {
    JSONObject raw;
    try {
      JSONTokener json = new JSONTokener(new String(bytes, "UTF-8"));
      raw = new JSONObject(json);
      if (json.nextClean() != 0) throw new IOException();
    } catch (Exception | StackOverflowError e) {
      throw new IOException("模型 JSON 损坏或格式无效");
    }
    if (FoodModel.PKG_FORMAT.equals(raw.opt("format"))) return FoodModel.validatePackage(raw);
    if (requirePkg) throw new IOException("云端模型包格式不是 recipe-model-v1");
    if (bytes.length > FoodModel.MAX_FOOD) throw new IOException("旧版食材模型超过 2 MB 上限");
    FoodModel.validate(raw);
    return new JSONObject().put("model", raw);
  }

  private JSONObject importFoodModel(Uri uri) throws Exception {
    if (!"content".equals(uri.getScheme())) throw new IOException("请用文件选择器选择本机 JSON 文件");
    byte[] bytes;
    try { bytes = Import.read(getContentResolver().openInputStream(uri), FoodModel.MAX_PKG); }
    catch (Exception e) { throw new IOException("无法读取模型，请选择不超过 4 MB 的有效 JSON 文件"); }
    return parseModelBytes(bytes, false);
  }

  private void showModelPreview(String title, JSONObject entry, JSONObject current, String btnText) {
    boolean dropFood = current != null && current.optJSONObject("model") != null && entry.optJSONObject("model") == null;
    String note = dropFood
        ? "\n\n注意：新包不含食材模型，替换后将移除当前旧食材模型（可回退上一版）。规则仅作详情建议，需手动采纳。"
        : "\n\n保存后将启用并整包替换当前模型（自动备份上一有效版本供回退）。规则仅作详情建议，需手动采纳。";
    theme.dialog(this).setTitle(title).setMessage(modelEntrySummary(entry) + note)
        .setNegativeButton("取消", null).setPositiveButton(btnText, (d, w) -> saveFoodModel(entry, true, true)).show();
  }

  private void previewFoodModel(Uri uri) {
    String task = uri == null ? "本机训练" : "导入模型";
    runBusy(uri == null ? "正在本机训练食材模型…" : "正在校验模型包…", task + "失败，原模型未变", true, p -> {
      JSONObject entry;
      if (uri == null) {
        JSONObject model = FoodModel.train(book);
        if (model.has("error")) throw new IOException(foodModelStats(model) + "\n" + model.getString("error"));
        FoodModel.validate(model);
        entry = new JSONObject().put("model", model);
      } else entry = importFoodModel(uri);
      JSONObject current = null;
      try { current = loadFoodModel(); } catch (Exception ignored) {}
      JSONObject cur = current;
      return () -> showModelPreview(task + (entry.has("rules") ? " · 统一模型包" : " · 食材模型"), entry, cur, "保存并启用");
    });
  }

  private void openModelUpdate() {
    if (busy) { say("正在处理，请稍候"); return; }
    if (authToken != null) { startModelUpdate(authToken, true); return; }
    LinearLayout panel = box(null, false); pad(panel, 20, 10);
    EditText tokenInput = new EditText(this);
    tokenInput.setSingleLine(true); tokenInput.setTextColor(theme.ink); tokenInput.setHintTextColor(theme.muted);
    tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    tokenInput.setHint(cloudToken == null ? "输入仓库只读令牌" : "留空沿用当前内存令牌");
    panel.addView(tokenInput, -1, -2);
    label(panel, "推荐先在「云端同步」点「GitHub 授权」免粘贴令牌。\n检查目标：" + LearningCloud.REPO + "（" + LearningCloud.BRANCH + "/" + LearningCloud.MODEL_PATH
        + "，核实私有）。手动令牌仅存进程内存不落盘不记录。", 13, theme.muted);
    AlertDialog d = theme.dialog(this).setTitle("检查模型更新").setView(panel)
        .setNegativeButton("取消", null).setPositiveButton("检查更新", null).show();
    d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      String raw = tokenInput.getText().toString();
      final String token;
      try { token = raw.trim().isEmpty() && cloudToken != null ? cloudToken : LearningCloud.cleanToken(raw); }
      catch (Exception e) { say(e.getMessage()); return; }
      cloudToken = token; tokenInput.setText(""); d.dismiss();
      startModelUpdate(token, false);
    });
  }

  private void startModelUpdate(String token, boolean usingAuth) {
    busy = true;
    java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
    java.util.concurrent.atomic.AtomicReference<java.net.HttpURLConnection> connRef = new java.util.concurrent.atomic.AtomicReference<>();
    cloudCancel = cancelled;
    AlertDialog p = theme.dialog(this).setMessage("正在核实私有仓库并检查模型更新…").setCancelable(false)
        .setNegativeButton("取消", (dg, w) -> {
          cancelled.set(true);
          java.net.HttpURLConnection c = connRef.get();
          if (c != null) new Thread(() -> { try { c.disconnect(); } catch (Throwable ignored) {} }, "cloud-abort").start();
        }).show();
    worker.execute(() -> {
      JSONObject entry = null, current = null; String statusMsg = null, err = null; boolean expired = false;
      try {
        String raw = LearningCloud.fetchLatestModel(token, cancelled, connRef::set);
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new IOException("已取消检查");
        if (raw == null) statusMsg = "云端尚未发布模型。";
        else {
          try { entry = parseModelBytes(raw.getBytes("UTF-8"), true); }
          catch (Exception e) { throw new IOException("云端模型包损坏或无效：" + e.getMessage()); }
          try { current = loadFoodModel(); } catch (Exception ignored) {}
          long remoteVer = entry.getLong("version"), localVer = current != null ? current.optLong("version", 0L) : 0L;
          if (current != null && remoteVer <= localVer) {
            statusMsg = "当前已是最新版本。\n\n" + modelEntrySummary(entry); entry = null;
          }
        }
      } catch (Exception e) {
        if (usingAuth && e instanceof LearningCloud.AuthException && !cancelled.get()) { clearLocalAuth(); expired = true; }
        String msg = e.getMessage();
        err = cancelled.get() ? "已取消检查" : expired ? "GitHub 授权已失效，已清除本机绑定，请重新授权"
            : (msg == null || msg.trim().isEmpty() ? "检查更新失败" : msg);
      }
      final JSONObject next = entry, cur = current; final String info = statusMsg, fail = err;
      runOnUiThread(() -> {
        if (cloudCancel == cancelled) cloudCancel = null;
        busy = false;
        if (isDestroyed()) return;
        try { p.dismiss(); } catch (Exception ignored) {}
        if (inLearningCenter) learningCenter();
        if (cancelled.get()) { say("已取消检查，当前模型未变"); return; }
        if (fail != null) { theme.dialog(this).setTitle("检查更新失败").setMessage(fail + "\n当前模型未变。").setPositiveButton("知道了", null).show(); return; }
        if (next == null) { theme.dialog(this).setTitle("检查模型更新").setMessage(info).setPositiveButton("知道了", null).show(); return; }
        showModelPreview("发现云端新模型", next, cur, "确认更新");
      });
    });
  }

  private TextView headerLink(LinearLayout row, String text, Runnable onClick) {
    TextView v = label(row, text, 14, theme.accent);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(dp(36));
    pad(v, 8, 4);
    v.setBackground(theme.ripple(Color.TRANSPARENT, dp(12), 0, 0));
    if (onClick != null) v.setOnClickListener(x -> onClick.run());
    return v;
  }

  private String modelBrief(JSONObject entry) {
    JSONObject model = entry.optJSONObject("model");
    if (entry.has("rules")) {
      JSONArray arr = entry.optJSONArray("rules");
      int steps = 0, tips = 0;
      if (arr != null) for (int i = 0; i < arr.length(); i++) {
        JSONObject r = arr.optJSONObject(i);
        if (r != null && "tip".equals(r.optString("kind"))) tips++; else if (r != null) steps++;
      }
      String rules = "纠错规则 " + (steps + tips) + " 条（步骤 " + steps + " · 技巧 " + tips + "）";
      return model == null ? rules + " · 无食材模型" : "含食材模型 · " + rules;
    }
    return model == null ? "无可用模型内容"
        : "食材模型 · 正样本 " + model.optInt("positive") + " · 负样本 " + model.optInt("negative")
            + " · 来源 " + model.optInt("groups");
  }

  private void foodModelCard() {
    LinearLayout panel = card(page);
    LinearLayout head = box(panel, true);
    TextView title = label(head, "训练版模型与纠错规则", 16, theme.ink);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    grow(title);
    Switch toggle = new Switch(theme.wrap(this));
    toggle.setVisibility(View.GONE);
    toggle.setContentDescription("启停模型与纠错规则");
    int[][] states = {new int[]{android.R.attr.state_checked}, new int[]{}};
    toggle.setThumbTintList(new android.content.res.ColorStateList(states,
        new int[]{theme.accent, theme.dark ? 0xffC2C6CE : 0xffFAF9F7}));
    toggle.setTrackTintList(new android.content.res.ColorStateList(states,
        new int[]{Theme.withAlpha(theme.accent, 0x66), theme.progressTrack}));
    head.addView(toggle);
    head.addView(new Space(this), dp(4), 1);
    final JSONObject[] holder = new JSONObject[2];
    headerLink(head, "管理 ▾", null).setOnClickListener(anchor -> {
      JSONObject curSaved = holder[0], curBackup = holder[1];
      PopupMenu popup = theme.popup(this, anchor);
      if (curSaved != null) popup.getMenu().add(0, 1, 0, "查看模型详情");
      popup.getMenu().add(0, 2, 1, "在本机训练");
      popup.getMenu().add(0, 3, 2, "导入模型 JSON");
      if (curBackup != null) popup.getMenu().add(0, 4, 3, "回退上一版");
      if (curSaved != null) popup.getMenu().add(0, 5, 4, "移除模型");
      popup.setOnMenuItemClickListener(item -> {
        switch (item.getItemId()) {
          case 1:
            theme.dialog(this).setTitle("模型详情").setMessage(modelEntrySummary(curSaved))
                .setPositiveButton("知道了", null).show();
            break;
          case 2:
            previewFoodModel(null);
            break;
          case 3:
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true).setType("*/*");
            try { startActivityForResult(pick, 48); }
            catch (Exception e) { say("没有可用的文件选择器"); }
            break;
          case 4:
            theme.dialog(this).setTitle("回退上一版")
                .setMessage("回退到上一版并保留当前启停状态？\n\n" + modelEntrySummary(curBackup))
                .setNegativeButton("取消", null).setPositiveButton("确认回退", (d, w) -> rollbackFoodModel()).show();
            break;
          case 5:
            theme.dialog(this).setMessage("移除已保存的模型、规则及上一版备份？菜谱和学习样本将保留。")
                .setNegativeButton("取消", null).setPositiveButton("移除", (d, w) -> saveFoodModel(null, false, false)).show();
            break;
        }
        return true;
      });
      popup.show();
    });
    gap(panel, 4);
    TextView status = label(panel, "正在读取模型…", 13, theme.muted);
    TextView meta = label(panel, "", 12, theme.muted);
    meta.setVisibility(View.GONE);
    gap(panel, 10);
    action(panel, "检查模型更新", true, this::openModelUpdate);
    worker.execute(() -> {
      try {
        JSONObject saved = loadFoodModel();
        JSONObject prev = null;
        try { prev = readModelFile(foodModelBackupFile()); } catch (Exception ignored) {}
        boolean enabled = saved != null && saved.optBoolean("enabled");
        final JSONObject backup = prev;
        runOnUiThread(() -> {
          if (isDestroyed() || !panel.isAttachedToWindow()) return;
          holder[0] = saved;
          holder[1] = backup;
          if (saved == null) {
            status.setText("尚未保存模型");
            status.setTextSize(13);
            status.setTextColor(theme.muted);
            meta.setVisibility(View.GONE);
            toggle.setOnCheckedChangeListener(null);
            toggle.setVisibility(View.GONE);
            return;
          }
          status.setText((enabled ? "" : "已停用 · ") + modelBrief(saved));
          status.setTextSize(14);
          status.setTextColor(enabled ? theme.ink : theme.muted);
          long ver = saved.optLong("version", 0L);
          meta.setText(ver > 0
              ? "版本 " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ver)) + " · 离线生效"
              : "离线生效");
          meta.setVisibility(View.VISIBLE);
          toggle.setOnCheckedChangeListener(null);
          toggle.setChecked(enabled);
          toggle.setVisibility(View.VISIBLE);
          toggle.setOnCheckedChangeListener((b, checked) -> saveFoodModel(saved, checked, false));
        });
      } catch (Exception e) {
        runOnUiThread(() -> {
          if (isDestroyed() || !panel.isAttachedToWindow()) return;
          status.setText("模型无法读取，请重新训练或导入");
          status.setTextSize(13);
          status.setTextColor(theme.muted);
          meta.setVisibility(View.GONE);
        });
      }
    });
  }

  private static final String OFFICIAL_PREFS = "official_model", KEY_OFFICIAL_ROLLBACK = "rollback_from_version";
  private volatile OfficialModel currentOfficial;
  private boolean officialLoaded;
  private File officialModelFile() { return new File(getFilesDir(), "official-model.json"); }
  private File officialModelPrevFile() { return new File(getFilesDir(), "official-model.prev.json"); }
  private SharedPreferences officialPrefs() { return getSharedPreferences(OFFICIAL_PREFS, MODE_PRIVATE); }
  private void syncOfficialTarget() { Recipe.officialModel = simple ? currentOfficial : null; }

  private String formatModelTime(long ver) {
    return ver > 0 ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ver)) : "未知";
  }

  private JSONObject parseStrictJson(byte[] bytes) throws Exception {
    try {
      JSONTokener json = new JSONTokener(new String(bytes, "UTF-8"));
      JSONObject raw = new JSONObject(json);
      if (json.nextClean() != 0) throw new IOException();
      return raw;
    } catch (Exception | StackOverflowError e) {
      throw new IOException("JSON 损坏或格式无效");
    }
  }

  private OfficialModel readAssetOfficial(String name) {
    try (InputStream in = getAssets().open(name)) {
      return OfficialModel.parse(parseStrictJson(Import.read(in, FoodModel.MAX_PKG)));
    } catch (Exception ignored) { return null; }
  }

  private OfficialModel readLocalOfficial(File file) {
    if (!file.isFile()) return null;
    try (InputStream in = new FileInputStream(file)) {
      return OfficialModel.parse(parseStrictJson(Import.read(in, FoodModel.MAX_PKG)));
    } catch (Exception ignored) { return null; }
  }

  private OfficialModel loadOfficialModel() {
    if (!officialLoaded) {
      OfficialModel assetCur = readAssetOfficial("official-model.json");
      OfficialModel localCur = readLocalOfficial(officialModelFile());
      long assetVer = assetCur != null ? assetCur.version : 0L;
      long rollbackFrom = officialPrefs().getLong(KEY_OFFICIAL_ROLLBACK, 0L);
      boolean suppressed = rollbackFrom > 0 && assetVer <= rollbackFrom;
      if (suppressed) currentOfficial = localCur;
      else if (localCur != null && (assetCur == null || localCur.version > assetCur.version)) currentOfficial = localCur;
      else currentOfficial = assetCur;
      if (!suppressed && rollbackFrom > 0) officialPrefs().edit().remove(KEY_OFFICIAL_ROLLBACK).commit();
      officialLoaded = true;
      syncOfficialTarget();
    }
    return currentOfficial;
  }

  private OfficialModel findPreviousOfficial(OfficialModel cur) {
    if (cur == null) return null;
    OfficialModel[] candidates = {
        readLocalOfficial(officialModelFile()),
        readLocalOfficial(officialModelPrevFile()),
        readAssetOfficial("official-model.json"),
        readAssetOfficial("official-previous.json")
    };
    OfficialModel best = null;
    for (OfficialModel c : candidates)
      if (c != null && c.version < cur.version && (best == null || c.version > best.version)) best = c;
    return best;
  }

  private String officialSourceLabel(OfficialModel cur, OfficialModel assetCur) {
    long rollbackFrom = officialPrefs().getLong(KEY_OFFICIAL_ROLLBACK, 0L);
    if (rollbackFrom > 0 && assetCur != null && cur.version < assetCur.version) return "已回退至本机正式版";
    if (assetCur != null && cur.version == assetCur.version) return "内置正式版";
    return "本机正式版";
  }

  private void showValidationHelp() {
    theme.dialog(this).setTitle("独立验证集 JSON 格式")
        .setMessage(OfficialModel.validationHelp())
        .setPositiveButton("知道了", null).show();
  }

  private void openValidationPicker() {
    if (busy) { say("正在处理，请稍候"); return; }
    theme.dialog(this).setTitle("选择独立验证集 JSON")
        .setMessage("选择外部独立标注的验证集 JSON（不与训练数据混用），将同集比较当前正式版与训练版；确认后可发布为本机正式版。")
        .setNeutralButton("格式示例", (d, w) -> showValidationHelp())
        .setNegativeButton("取消", null)
        .setPositiveButton("选择文件", (d, w) -> {
          Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
              .putExtra(Intent.EXTRA_LOCAL_ONLY, true).setType("*/*");
          try { startActivityForResult(pick, 49); }
          catch (Exception e) { say("没有可用的文件选择器"); }
        }).show();
  }

  private long nextOfficialVersion(OfficialModel cur) {
    OfficialModel assetCur = readAssetOfficial("official-model.json");
    long baseVer = Math.max(cur != null ? cur.version : 0L, assetCur != null ? assetCur.version : 0L);
    return Math.max(System.currentTimeMillis(), baseVer + 1);
  }

  private void evaluateOfficialModel(Uri uri) {
    runBusy("正在评测独立验证集…", "验证评测失败，正式版未变", true, p -> {
      if (!"content".equals(uri.getScheme())) throw new IOException("请用文件选择器选择本机 JSON 文件");
      byte[] bytes;
      try (InputStream in = getContentResolver().openInputStream(uri)) {
        bytes = Import.read(in, FoodModel.MAX_PKG);
      } catch (Exception e) { throw new IOException("无法读取验证集，请选择不超过 4 MB 的有效 JSON 文件"); }
      JSONObject validation = parseStrictJson(bytes);
      OfficialModel cur = loadOfficialModel();
      JSONObject trained = null;
      try { trained = loadFoodModel(); } catch (Exception ignored) {}
      if (cur == null && trained == null) throw new IOException("当前没有训练版或正式版模型，请先训练或导入模型");
      String curReport = cur == null ? "当前暂无正式版" : cur.report(validation);
      if (trained == null) {
        String info = curReport + "\n\n" + cur.summary() + "\n\n当前没有训练版模型，仅完成当前正式版测试。";
        return () -> theme.dialog(this).setTitle("当前正式版评测结果").setMessage(info)
            .setPositiveButton("知道了", null).show();
      }
      OfficialModel candidate = OfficialModel.evaluate(trained, validation, nextOfficialVersion(cur));
      boolean canPublish = candidate.usable();
      String msg = "【当前正式版】\n" + curReport
          + "\n\n【候选训练版】\n" + candidate.report(validation)
          + "\n\n" + candidate.summary()
          + (canPublish
              ? "\n\n确认发布后仅更新本机正式版（简洁模式离线自动生效），不影响训练版与完整模式。需导出并用电脑打包后才会分发。"
              : "\n\n未通过任何发布门槛，当前仅可查看评测报告，不可发布为本机正式版。");
      return () -> {
        AlertDialog.Builder d = theme.dialog(this).setTitle("验证集测试与同集比较").setMessage(msg);
        if (canPublish) d.setNegativeButton("取消", null)
            .setPositiveButton("发布为本机正式版", (dlg, w) -> publishOfficialModel(candidate));
        else d.setPositiveButton("知道了", null);
        d.show();
      };
    });
  }

  private void promoteCurrentModel() {
    if (busy) { say("正在处理，请稍候"); return; }
    runBusy("正在读取当前训练版…", "发布正式版失败，原正式版未变", true, p -> {
      JSONObject saved;
      try { saved = loadFoodModel(); }
      catch (Exception e) { throw new IOException("当前训练版无法读取，请重新训练或导入"); }
      if (saved == null) throw new IOException("暂无本机训练版模型，请先训练或导入模型");
      if (!saved.optBoolean("enabled")) throw new IOException("当前训练版模型已关闭，请先开启后再发布");
      OfficialModel cur = loadOfficialModel();
      OfficialModel candidate = OfficialModel.promote(saved, nextOfficialVersion(cur));
      if (candidate == null || !candidate.usable())
        throw new IOException("当前训练版没有可发布的正式策略（食材模型或无冲突替换规则为空）");
      String msg = "确认后，本机简洁模式将使用当前训练版自动纠错，保留手动修改。\n\n此模型未经独立验证。家人将在模型随软件发布后收到更新。";
      return () -> theme.dialog(this).setTitle("将当前模型发布为正式版").setMessage(msg)
          .setNegativeButton("取消", null)
          .setPositiveButton("确认发布", (dlg, w) -> publishOfficialModel(candidate)).show();
    });
  }

  private void publishOfficialModel(OfficialModel candidate) {
    runBusy("正在发布本机正式版…", "发布失败，原正式版未变", true, p -> {
      if (candidate == null || !candidate.usable()) throw new IOException("候选模型未通过发布门槛，不可发布");
      OfficialModel cur = loadOfficialModel();
      if (cur != null) atomicWriteJson(officialModelPrevFile(), cur.json);
      atomicWriteJson(officialModelFile(), candidate.json);
      officialPrefs().edit().remove(KEY_OFFICIAL_ROLLBACK).commit();
      currentOfficial = candidate;
      officialLoaded = true;
      syncOfficialTarget();
      return () -> { say("已发布为本机正式版"); learningCenter(); };
    });
  }

  private void rollbackOfficialModel() {
    runBusy("正在回退上一正式版…", "回退失败，原正式版未变", true, p -> {
      OfficialModel cur = loadOfficialModel();
      OfficialModel assetCur = readAssetOfficial("official-model.json");
      OfficialModel prev = findPreviousOfficial(cur);
      if (prev == null) throw new IOException("没有可回退的上一正式版");
      long assetVer = assetCur != null ? assetCur.version : 0L;
      long prevFrom = cur != null ? cur.version : 0L;
      if (cur != null) atomicWriteJson(officialModelPrevFile(), cur.json);
      else Files.deleteIfExists(officialModelPrevFile().toPath());
      atomicWriteJson(officialModelFile(), prev.json);
      if (prev.version < assetVer)
        officialPrefs().edit().putLong(KEY_OFFICIAL_ROLLBACK, Math.max(prevFrom, assetVer)).commit();
      else if (prevFrom > 0 && prev.version < prevFrom)
        officialPrefs().edit().putLong(KEY_OFFICIAL_ROLLBACK, prevFrom).commit();
      else
        officialPrefs().edit().remove(KEY_OFFICIAL_ROLLBACK).commit();
      currentOfficial = prev;
      officialLoaded = true;
      syncOfficialTarget();
      return () -> { say("已回退到上一正式版"); learningCenter(); };
    });
  }

  private void exportOfficialModel() {
    if (busy) { say("正在处理，请稍候"); return; }
    theme.dialog(this).setTitle("导出正式模型包")
        .setMessage("导出前请确认：\n1. 已审核规则与模型内容，不含个人菜谱、链接或隐私。\n2. 已核对模型规则与效果（可选独立验证集评测）。\n3. 导出文件不会直接分发，需放入项目 models/official-model.json 并用电脑重新打包 APK 才会随升级分发。")
        .setNegativeButton("取消", null)
        .setPositiveButton("选择保存位置", (d, w) -> {
          Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
              .setType("application/json").putExtra(Intent.EXTRA_TITLE, "official-model.json")
              .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DOWNLOADS_URI);
          try { startActivityForResult(i, 50); }
          catch (Exception e) { say("没有可用的文件保存器"); }
        }).show();
  }

  private void runExportOfficial(Uri uri) {
    runBusy("正在导出正式模型包…", "正式模型包导出失败", true, p -> {
      OfficialModel cur = loadOfficialModel();
      if (cur == null) throw new IOException("当前没有可导出的正式版模型");
      byte[] bytes = cur.json.toString().getBytes("UTF-8");
      try (OutputStream out = getContentResolver().openOutputStream(uri)) {
        if (out == null) throw new IOException("无法写入所选文件");
        out.write(bytes);
      }
      long ver = cur.version;
      return () -> theme.dialog(this).setTitle("正式模型包已导出")
          .setMessage("版本 " + formatModelTime(ver) + "\n\n请先审核规则与隐私；放入项目 models/official-model.json 并用电脑打包 APK 后，新正式版才会分发。")
          .setPositiveButton("知道了", null).show();
    });
  }

  private void officialModelCard() {
    LinearLayout panel = card(page);
    LinearLayout head = box(panel, true);
    TextView title = label(head, "正式版模型（简洁模式生效）", 16, theme.ink);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    grow(title);
    final OfficialModel[] holder = new OfficialModel[2];
    final String[] srcLabel = {""};
    headerLink(head, "管理 ▾", null).setOnClickListener(anchor -> {
      OfficialModel cur = holder[0], prev = holder[1];
      PopupMenu popup = theme.popup(this, anchor);
      if (cur != null) popup.getMenu().add(0, 1, 0, "查看正式版详情");
      popup.getMenu().add(0, 2, 1, "选择验证集测试并发布（可选）");
      if (cur != null) popup.getMenu().add(0, 3, 2, "导出正式包（供打包）");
      if (cur != null && prev != null) popup.getMenu().add(0, 4, 3, "回退上一正式版");
      popup.getMenu().add(0, 5, 4, "验证集格式示例");
      popup.setOnMenuItemClickListener(item -> {
        switch (item.getItemId()) {
          case 1:
            theme.dialog(this).setTitle("正式版详情")
                .setMessage(srcLabel[0] + " · " + formatModelTime(cur.version) + "\n\n" + cur.summary())
                .setPositiveButton("知道了", null).show();
            break;
          case 2: openValidationPicker(); break;
          case 3: exportOfficialModel(); break;
          case 4:
            theme.dialog(this).setTitle("回退上一正式版")
                .setMessage("回退到版本 " + formatModelTime(prev.version) + "？当前版本将在同一 APK 版本重启后保持回退状态；若随新版 APK 带来更新的正式版将自动升级。\n\n" + prev.summary())
                .setNegativeButton("取消", null).setPositiveButton("确认回退", (d, w) -> rollbackOfficialModel()).show();
            break;
          case 5: showValidationHelp(); break;
        }
        return true;
      });
      popup.show();
    });
    gap(panel, 4);
    TextView status = label(panel, "正在读取正式版…", 13, theme.muted);
    TextView meta = label(panel, "", 12, theme.muted);
    meta.setVisibility(View.GONE);
    gap(panel, 10);
    action(panel, "将当前模型发布为正式版", true, this::promoteCurrentModel);
    worker.execute(() -> {
      OfficialModel cur = loadOfficialModel();
      OfficialModel assetCur = readAssetOfficial("official-model.json");
      OfficialModel prev = findPreviousOfficial(cur);
      String src = cur == null ? "" : officialSourceLabel(cur, assetCur);
      runOnUiThread(() -> {
        if (isDestroyed() || !panel.isAttachedToWindow()) return;
        holder[0] = cur;
        holder[1] = prev;
        srcLabel[0] = src;
        if (cur == null) {
          status.setText("暂无正式版（简洁模式按默认规则离线运行）");
          status.setTextSize(13);
          status.setTextColor(theme.muted);
          meta.setVisibility(View.GONE);
          return;
        }
        status.setText(src + " · 版本 " + formatModelTime(cur.version));
        status.setTextSize(14);
        status.setTextColor(theme.ink);
        meta.setText(prev == null ? "仅简洁模式离线自动应用，独立于训练版" : "可回退上一正式版：" + formatModelTime(prev.version) + " · 仅简洁模式离线生效");
        meta.setVisibility(View.VISIBLE);
      });
    });
  }

  private void foodWarnings(LinearLayout list, List<String[]> foods) {
    List<String> names = new ArrayList<>();
    for (String[] row : foods) names.add(row[1]);
    TextView warning = label(list, "", 14, theme.warm);
    warning.setVisibility(View.GONE);
    worker.execute(() -> {
      JSONObject saved;
      try { saved = loadFoodModel(); } catch (Exception e) { return; }
      if (saved == null || !saved.optBoolean("enabled") || saved.optJSONObject("model") == null) return;
      Set<String> risks = new LinkedHashSet<>();
      for (String name : names) if (FoodModel.score(saved.optJSONObject("model"), name) >= 0.8) risks.add(name);
      if (!risks.isEmpty()) runOnUiThread(() -> {
        warning.setText("疑似误提，请核对：" + TextUtils.join("、", risks));
        warning.setVisibility(View.VISIBLE);
      });
    });
  }

  private void learningCenter() {
    screen(this::settingsPage);
    inLearningCenter = true;
    LinearLayout top = box(page, true);
    action(top, "‹ 返回", false, this::settingsPage);
    TextView pageTitle = label(top, "   学习中心", 19, theme.ink);
    pageTitle.setTypeface(theme.titleTypeface());
    grow(pageTitle);
    headerLink(top, "说明", () -> theme.dialog(this).setTitle("学习中心说明")
        .setMessage("详情可确认识别正确，编辑菜谱或技巧时可开启顶部「学习」提交纠错（技巧仅调序不记录）。每篇按新到旧排列。相同来源只计一票，有冲突的改写不建议套用；技巧纠错不会混入菜谱建议或食材模型。\n\n模型与纠错规则均离线使用：食材模型仅提示疑似误提；步骤/技巧规则仅作建议，需手动采纳。")
        .setPositiveButton("知道了", null).show());
    gap(page, 18);
    int samples = 0, tipSamples = 0, used = 0, ignored = 0;
    Set<String> sources = new HashSet<>();
    for (Recipe r : book) {
      for (Learning s : r.lessons) if (s.tip) tipSamples++;
      samples += r.lessons.size();
      if (!r.lessons.isEmpty()) sources.add(Learning.source(r));
      for (boolean accepted : r.decisions.values()) if (accepted) used++; else ignored++;
    }
    label(page, samples + " 份样本" + (tipSamples == 0 ? "" : "（菜谱 " + (samples - tipSamples) + " · 技巧 " + tipSamples + "）")
        + " · " + sources.size() + " 个来源", 19, theme.ink);
    gap(page, 2);
    label(page, "建议已采纳 " + used + " 条 · 已忽略 " + ignored + " 条", 15, theme.accent);
    addCloudSyncCard(samples);
    foodModelCard();
    officialModelCard();
    gap(page, 6);
    TextView recHead = label(page, "学习记录（" + samples + "）", 15, theme.ink);
    recHead.setTypeface(Typeface.DEFAULT_BOLD);
    gap(page, 4);
    if (samples == 0) {
      label(page, "暂无学习样本，可在菜谱详情确认识别或编辑时开启「学习」", 13, theme.muted);
    }
    for (Recipe r : book) for (int i = r.lessons.size() - 1; i >= 0; i--) {
      Learning sample = r.lessons.get(i);
      boolean positive = sample.confirmed != null;
      String title = sample.title + " · " + (sample.body == null ? "旧样本" : "篇内第 " + (i + 1) + " 条")
          + (positive ? " · 识别正确" : sample.tip ? " · 技巧纠错" : sample.food ? " · 食材纠错" : " · 步骤纠错");
      settingsRow(page, title, (positive ? "正样本" : sample.summary()) + " · 查看或撤销", () -> theme.dialog(this).setTitle(title)
          .setMessage(sample.description())
          .setNegativeButton("关闭", null).setNeutralButton("撤销学习", (d, w) -> theme.dialog(this)
              .setMessage("移除这份样本？保留" + (sample.tip ? "技巧" : "菜谱") + "修改和已采纳的结果。")
              .setNegativeButton("取消", null).setPositiveButton("移除", (dialog, which) -> {
                List<Learning> remaining = new ArrayList<>(r.lessons);
                remaining.remove(sample);
                try {
                  if (sample.tip) r.saveTipEdits(r.manualTipPoints, remaining, r.decisions);
                  else r.saveEdits(r.foods, r.steps, remaining, r.decisions);
                } catch (Exception e) { say("撤销失败，请检查存储空间后重试"); return; }
                onRecipeChanged(r);
                learningCenter();
              }).show()).show());
    }
  }

  private void clipboardSetting(LinearLayout group) {
    SharedPreferences prefs = getPreferences(MODE_PRIVATE);
    LinearLayout row = box(group, true);
    pad(row, 4, 12);
    LinearLayout text = box(row, false);
    grow(text);
    label(text, "自动识别剪贴板菜谱", 16, theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
    label(text, "打开或切回首页和设置时，识别小红书、抖音分享链接", 13, theme.muted);
    Switch toggle = new Switch(theme.wrap(this));
    toggle.setContentDescription("自动识别剪贴板菜谱");
    toggle.setChecked(prefs.getBoolean("auto_clipboard", false));
    row.addView(toggle);
    row.setOnClickListener(v -> toggle.toggle());
    toggle.setOnCheckedChangeListener((button, enabled) -> {
      if (enabled == prefs.getBoolean("auto_clipboard", false)) return;
      if (enabled && !prefs.contains("auto_clipboard")) {
        button.setChecked(false);
        theme.dialog(this).setTitle("开启自动识别剪贴板菜谱？")
            .setMessage("仅在打开或切回应用的首页和设置时读取剪贴板文字。发现小红书或抖音分享链接后，会自动联网解析，预览确认后才保存。不会在后台监听，也不会记录剪贴板原文。")
            .setNegativeButton("取消", null).setPositiveButton("开启", (d, w) -> {
              prefs.edit().putBoolean("auto_clipboard", true).apply();
              button.setChecked(true);
            }).show();
      } else prefs.edit().putBoolean("auto_clipboard", enabled).apply();
    });
  }

  private void volumeNavSetting(LinearLayout group) {
    SharedPreferences cp = getSharedPreferences(CookAssistant.PREFS, MODE_PRIVATE);
    LinearLayout row = box(group, true); pad(row, 4, 12);
    LinearLayout text = box(row, false); grow(text);
    label(text, "做菜时音量键翻步", 16, theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
    label(text, "免湿手操作：音量下切下一步、音量上切上一步", 13, theme.muted);
    Switch toggle = new Switch(theme.wrap(this));
    toggle.setContentDescription("做菜时音量键翻步");
    toggle.setChecked(cp.getBoolean(CookAssistant.KEY_VOL_NAV, true));
    row.addView(toggle);
    row.setOnClickListener(v -> toggle.toggle());
    toggle.setOnCheckedChangeListener((b, on) -> cp.edit().putBoolean(CookAssistant.KEY_VOL_NAV, on).apply());
  }

  private void settingsGroupTitle(String title, String tip) {
    LinearLayout head = box(page, true);
    pad(head, 4, 0);
    TextView h = label(head, title, 13, theme.muted);
    h.setTypeface(Typeface.DEFAULT_BOLD);
    if (tip != null) {
      grow(h);
      label(head, tip, 12, theme.muted);
    }
    gap(page, 6);
  }

  private LinearLayout settingsCard() {
    LinearLayout group = card(page);
    pad(group, 12, 4);
    return group;
  }

  private void settingsDivider(LinearLayout group) {
    if (group.getChildCount() == 0) return;
    View rule = new View(this);
    rule.setBackgroundColor(theme.divider);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
    lp.leftMargin = lp.rightMargin = dp(4);
    group.addView(rule, lp);
  }

  private void appearancePage() {
    screen(this::settingsPage);
    bar("外观与显示", this::settingsPage);
    settingsGroupTitle("外观主题", "点击即时生效");
    for (int i = 0; i < Theme.ALL.length; i += 2) {
      LinearLayout row = box(page, true);
      noClip(row);
      themeCard(row, Theme.ALL[i]);
      row.addView(new Space(this), dp(10), 1);
      if (i + 1 < Theme.ALL.length) themeCard(row, Theme.ALL[i + 1]);
      else row.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
      gap(page, 10);
    }
    gap(page, 6);
    settingsGroupTitle("界面立体感", null);
    LinearLayout depthCard = card(page);
    noClip(depthCard);
    LinearLayout depthWrap = box(depthCard, false);
    noClip(depthWrap);
    renderMealSwitch(depthWrap, Theme.DEPTH_NAMES, Theme.depthLevel, null, false, chosen -> {
      if (chosen == Theme.depthLevel) return;
      Theme.saveDepth(this, chosen);
      skipNextAnim = true;
      appearancePage();
    });
    gap(depthCard, 8);
    label(depthCard, "调整卡片与按钮的阴影层次，点击即时生效", 13, theme.muted);
  }

  private void settingsPage() {
    screen(this::home);
    clipboardPage = true;
    updater.promptPending();
    refreshBackupUi = this::settingsPage;
    bar("设置", this::home);
    addBackupRemindCard(this::settingsPage);
    settingsGroupTitle("使用模式", null);
    LinearLayout modes = card(page);
    noClip(modes);
    LinearLayout modeWrap = box(modes, false);
    noClip(modeWrap);
    renderMealSwitch(modeWrap, new String[]{"简洁模式", "完整模式"}, simple ? 0 : 1, null, simple, chosen -> {
      boolean basic = chosen == 0;
      if (simple == basic) return;
      simple = basic;
      syncOfficialTarget();
      getPreferences(MODE_PRIVATE).edit().putBoolean("simple_mode", simple).apply();
      homeTips = favorites = homeFridge = false; homeFridgeMode = Fridge.MODE_ALL;
      homeTag = query = "";
      homeType = homeTipType = "全部"; homeSource = "全部来源";
      homeSort = 0; homeScrollPos = homeScrollTop = 0;
      skipNextAnim = true;
      settingsPage();
    });
    gap(modes, 8);
    label(modes, simple ? "只显示日常选菜、买菜和做菜功能。切换模式不会删除数据。"
        : "显示全部功能，包括技巧、冰箱和学习中心。", 13, theme.muted);
    if (!simple) {
      gap(page, 6);
      settingsGroupTitle("界面外观", null);
      LinearLayout lookGroup = settingsCard();
      settingsRow(lookGroup, "主题与立体感", theme.name + " · " + Theme.DEPTH_NAMES[Theme.depthLevel],
          theme.accent, this::appearancePage);
    }
    gap(page, 6);
    settingsGroupTitle("导入与做菜", null);
    LinearLayout cookGroup = settingsCard();
    clipboardSetting(cookGroup);
    if (!simple) {
      settingsDivider(cookGroup);
      volumeNavSetting(cookGroup);
      settingsDivider(cookGroup);
      settingsRow(cookGroup, "做菜语音包", LocalTts.statusSummary(this),
          () -> LocalTts.showSettingsDialog(this, () -> { skipNextAnim = true; settingsPage(); }));
      settingsDivider(cookGroup);
      settingsRow(cookGroup, "视频导入设置", "Wi-Fi 下载、原视频保留与字幕识别", this::videoSettings);
    }
    gap(page, 6);
    settingsGroupTitle(simple ? "数据备份" : "数据与学习", null);
    LinearLayout dataGroup = settingsCard();
    settingsRow(dataGroup, "备份与恢复", backupStatus(), this::backupPage);
    if (!simple) {
      settingsDivider(dataGroup);
      settingsRow(dataGroup, "学习中心", "查看纠错样本、建议使用情况与撤销学习", this::learningCenter);
    }
    gap(page, 6);
    settingsGroupTitle("帮助与关于", null);
    LinearLayout aboutGroup = settingsCard();
    settingsRow(aboutGroup, "帮助与指引", "重播新手指引、查看使用帮助", this::helpPage);
    settingsDivider(aboutGroup);
    String ver = versionName();
    settingsRow(aboutGroup, "检查更新", (ver.isEmpty() ? "" : "当前版本 v" + ver + " · ") + "联网检查新版", updater::checkManual);
    settingsDivider(aboutGroup);
    settingsRow(aboutGroup, "内置菜谱来源与许可", "HowToCook", this::builtinNotice);
    gap(page, 20);
    TextView foot = label(page, "家常菜谱", 13, theme.muted);
    foot.setGravity(Gravity.CENTER);
  }

  private void builtinNotice() {
    try {
      theme.dialog(this).setTitle("内置菜谱来源与许可").setMessage(BuiltinRecipes.read(getAssets(), "NOTICE.txt"))
          .setPositiveButton("关闭", null).show();
    } catch (IOException e) { say("无法读取内置菜谱许可"); }
  }

  private void backupPage() {
    screen(this::settingsPage);
    refreshBackupUi = this::backupPage;
    bar("备份与恢复", this::settingsPage);
    addBackupRemindCard(this::backupPage);
    int photos = 0, recipeCount = 0, tipCount = 0;
    for (Recipe r : book) {
      if (r.virtual) continue;
      photos += r.images.size();
      if (r.isTip()) tipCount++; else recipeCount++;
    }
    LinearLayout summary = card(page);
    label(summary, "本机菜谱库", 19, theme.ink);
    gap(summary, 6);
    String statText = simple ? "共 " + (recipeCount + tipCount) + " 条记录，" + photos + " 张图片" : tipCount > 0
        ? "已收录 " + recipeCount + " 道菜谱 · " + tipCount + " 条技巧，共 " + photos + " 张图片"
        : "已收录 " + recipeCount + " 道菜谱，共 " + photos + " 张图片";
    label(summary, statText, 16, theme.accent);
    label(summary, "未修改的内置菜谱随应用提供，不计入备份；删除记录仅保留在本机。", 13, theme.muted);
    gap(summary, 8);
    label(summary, simple ? "备份包含所有模式下的菜谱、图片、视频和个人记录，请妥善保管。" : "备份包含图片、原文、识别与校对文字、收藏状态、人数换算、学习样本、建议处理记录及保留的本地视频；恢复时支持整包备份或家人分享的单道菜谱。", 14, theme.muted);
    gap(page, 6);
    action(page, "导出全部菜谱", true, () -> startExport(null));
    gap(page, 10);
    action(page, "另存到其他位置", false, () -> startSaveAs(null));
    gap(page, 18);
    label(page, "本机备份文件", 17, theme.ink);
    gap(page, 8);
    backupListBox = box(page, false);
    refreshBackupList();
    gap(page, 14);
    action(page, "从其他位置选择备份文件", false, this::pickBackup);
    gap(page, 8);
    label(page, "也可以在系统「文件管理」或微信中找到 .zip 备份文件，选择「用其他应用打开」或「分享 → 家常菜谱」直接恢复。", 13, theme.muted);
  }

  private String backupFileName(Recipe one) {
    return one == null
        ? "家常菜谱备份-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(new Date()) + ".zip"
        : Backup.safeFileName(one.name()) + (one.isTip() ? "-技巧.zip" : "-菜谱.zip");
  }

  private void startExport(Recipe one) {
    if (busy) { say("正在处理，请稍候"); return; }
    if (one == null && exportDirs(null).isEmpty()) { say("还没有可导出的菜谱"); return; }
    if (one != null && one.virtual) {
      one = one.virtualCopy(new File(new File(getCacheDir(), "catalog"), one.dir.getName()));
      try { one.save(); } catch (Exception e) { say("生成导出副本失败"); return; }
    }
    if (Build.VERSION.SDK_INT >= 29) exportToDownloads(one);
    else startSaveAs(one);
  }

  private void exportToDownloads(Recipe one) {
    if (Build.VERSION.SDK_INT < 29) { startSaveAs(one); return; }
    ArrayList<File> dirs = exportDirs(one);
    String fileName = backupFileName(one);
    runBusy("正在导出菜谱…", "导出失败：", false, p -> {
      ContentResolver cr = getContentResolver();
      ContentValues v = new ContentValues();
      v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
      v.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
      v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + BACKUP_DIR);
      v.put(MediaStore.Downloads.IS_PENDING, 1);
      Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
      if (uri == null) throw new IOException("无法在下载目录创建备份文件");
      try {
        int count;
        try (OutputStream out = cr.openOutputStream(uri)) {
          if (out == null) throw new IOException("无法写入备份文件");
          count = Backup.export(dirs, out, (d, t) -> runOnUiThread(() -> {
            if (!isDestroyed()) p.setMessage("正在导出菜谱  " + d + " / " + t);
          }));
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.Downloads.IS_PENDING, 0);
        cr.update(uri, done, null, null);
        if (one == null) recordFullBackup(count);
        String actualName = queryMeta(uri, fileName)[0];
        return () -> {
          if (refreshBackupUi != null) refreshBackupUi.run();
          else if (backupListBox != null) refreshBackupList();
          showExportDone(uri, actualName, count, "下载/" + BACKUP_DIR + "/" + actualName);
        };
      } catch (Exception e) {
        try { cr.delete(uri, null, null); } catch (Exception ignored) {}
        throw e;
      }
    });
  }

  private void startSaveAs(Recipe one) {
    if (busy) { say("正在处理，请稍候"); return; }
    if (one == null && exportDirs(null).isEmpty()) { say("还没有可导出的菜谱"); return; }
    exporting = one;
    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("application/zip")
        .putExtra(Intent.EXTRA_TITLE, backupFileName(one))
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DOWNLOADS_URI);
    try {
      startActivityForResult(i, one == null ? 43 : 44);
    } catch (Exception e) {
      exporting = null;
      say("没有可用的文件保存器");
    }
  }

  private String cloudDeviceId() {
    SharedPreferences sp = getSharedPreferences(CLOUD_PREFS, MODE_PRIVATE);
    String id = sp.getString("device_id", "");
    if (!LearningCloud.validDeviceId(id)) { id = LearningCloud.newDeviceId(); sp.edit().putString("device_id", id).apply(); }
    return id;
  }

  private List<String> cloudLastHashes() {
    String raw = getSharedPreferences(CLOUD_PREFS, MODE_PRIVATE).getString("last_sync_hashes", "");
    return raw.isEmpty() ? Collections.emptyList() : Arrays.asList(raw.split("\n"));
  }

  private void saveCloudSynced(List<String> hashes) {
    getSharedPreferences(CLOUD_PREFS, MODE_PRIVATE).edit().putLong("last_sync_at", System.currentTimeMillis())
        .putString("last_sync_hashes", TextUtils.join("\n", hashes)).commit();
  }

  private void clearLocalAuth() { authToken = null; authAccount = null; GitHubAuth.clearBinding(this); }
  private void cancelDeviceAuth(boolean refresh) {
    java.util.concurrent.atomic.AtomicBoolean c = authCancel; if (c != null) c.set(true);
    java.net.HttpURLConnection conn = authConn;
    if (conn != null) new Thread(() -> { try { conn.disconnect(); } catch (Throwable ignored) {} }, "gh-abort").start();
    pendingAuth = null; authCancel = null; authConn = null;
    AlertDialog d = authDialog; authDialog = null; if (d != null) try { d.dismiss(); } catch (Exception ignored) {}
    if (refresh && inLearningCenter && !isDestroyed()) learningCenter();
  }
  private void openUrl(String url) { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { say("没有可用的浏览器"); } }
  private void copyText(String label, String text) { ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText(label, text)); say("已复制" + label); }

  private void openClientIdDialog(boolean startAfter) {
    String cur = GitHubAuth.loadClientId(this);
    LinearLayout panel = box(null, false); pad(panel, 20, 10);
    EditText input = input(panel, "公开 Client ID（非数字 App ID）", cur, false);
    input.setSingleLine(true);
    label(panel, "请在 GitHub App 设置页复制公开 Client ID（通常以 Iv 开头，不要填写数字 App ID）。保存后可随时更改。", 13, theme.muted);
    AlertDialog d = theme.dialog(this).setTitle("配置 GitHub Client ID").setView(panel)
        .setNegativeButton("取消", null).setPositiveButton(startAfter ? "保存并授权" : "保存", null).show();
    d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      try {
        String clean = GitHubAuth.cleanClientId(input.getText().toString());
        GitHubAuth.saveClientId(this, clean);
        d.dismiss();
        learningCenter();
        if (startAfter) startDeviceAuth(clean);
      } catch (Exception e) { say(e.getMessage()); }
    });
  }

  private void showAuthCodeDialog(GitHubAuth.DeviceCode code, String note) {
    if (isDestroyed()) return;
    if (authDialog != null) try { authDialog.dismiss(); } catch (Exception ignored) {}
    LinearLayout panel = box(null, false); pad(panel, 20, 10);
    TextView codeView = label(panel, code.userCode, 28, theme.accent);
    codeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
    codeView.setGravity(Gravity.CENTER);
    codeView.setTextIsSelectable(true);
    label(panel, note, 14, theme.muted).setGravity(Gravity.CENTER);
    gap(panel, 6);
    action(panel, "复制短码并打开 GitHub", true, () -> {
      copyText("授权短码", code.userCode);
      openUrl(GitHubAuth.VERIFY_URL);
    });
    authDialog = theme.dialog(this).setTitle("GitHub 设备授权").setView(panel)
        .setCancelable(false).setNeutralButton("稍后查看", (dg, w) -> authDialog = null)
        .setNegativeButton("取消授权", (dg, w) -> cancelDeviceAuth(true)).show();
  }

  private void showAuthWaitingDialog() {
    if (isDestroyed() || !inLearningCenter) return;
    if (authDialog != null) try { authDialog.dismiss(); } catch (Exception ignored) {}
    authDialog = theme.dialog(this).setTitle("GitHub 设备授权").setMessage("正在获取授权短码，请稍候…")
        .setCancelable(false).setNeutralButton("稍后查看", (dg, w) -> authDialog = null)
        .setNegativeButton("取消授权", (dg, w) -> cancelDeviceAuth(true)).show();
  }

  private void startDeviceAuth(String clientId) {
    if (authCancel != null) {
      GitHubAuth.DeviceCode cur = pendingAuth;
      if (cur != null) showAuthCodeDialog(cur, "在浏览器输入上方短码并同意授权，返回后自动完成绑定");
      else showAuthWaitingDialog();
      return;
    }
    if (clientId == null || clientId.isEmpty()) { openClientIdDialog(true); return; }
    java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
    authCancel = cancelled;
    pendingAuth = null;
    showAuthWaitingDialog();
    if (inLearningCenter) learningCenter();
    new Thread(() -> {
      String fail = null, okUser = null;
      boolean isCurrent = false;
      try {
        GitHubAuth.DeviceCode code = GitHubAuth.requestDeviceCode(clientId, c -> { if (authCancel == cancelled) authConn = c; });
        if (cancelled.get() || authCancel != cancelled) return;
        pendingAuth = code;
        runOnUiThread(() -> {
          if (cancelled.get() || authCancel != cancelled || isDestroyed()) return;
          if (inLearningCenter) {
            copyText("授权短码", code.userCode);
            showAuthCodeDialog(code, "已复制短码，点击下方打开网页同意授权，切回本应用将自动完成绑定");
            learningCenter();
          } else {
            say("已获取 GitHub 授权码，请回学习中心查看");
          }
        });
        int interval = code.intervalSec;
        while (true) {
          long deadline = System.currentTimeMillis() + interval * 1000L;
          while (System.currentTimeMillis() < deadline) {
            if (cancelled.get() || authCancel != cancelled) return;
            if (System.currentTimeMillis() >= code.expiresAtMs) throw new IOException("授权码已过期，请重新发起授权");
            try { Thread.sleep(250); } catch (InterruptedException e) { return; }
          }
          if (cancelled.get() || authCancel != cancelled) return;
          GitHubAuth.PollOutcome poll = GitHubAuth.pollTokenOnce(clientId, code.deviceCode, interval, c -> { if (authCancel == cancelled) authConn = c; });
          if (cancelled.get() || authCancel != cancelled) return;
          if (poll.pending) { interval = poll.intervalSec; continue; }
          if (poll.token == null) throw new IOException(poll.error == null ? "授权未完成" : poll.error);
          String login = GitHubAuth.verifyBinding(poll.token, c -> { if (authCancel == cancelled) authConn = c; });
          if (cancelled.get() || authCancel != cancelled) return;
          GitHubAuth.saveEncrypted(this, clientId, login, poll.token);
          if (cancelled.get() || authCancel != cancelled) return;
          authToken = poll.token; authAccount = login; okUser = login;
          break;
        }
      } catch (Exception e) {
        String msg = e.getMessage();
        fail = msg == null || msg.trim().isEmpty() ? "授权未完成，请稍后重试" : msg;
      } finally {
        if (authCancel == cancelled) { isCurrent = true; pendingAuth = null; authCancel = null; authConn = null; }
      }
      final boolean owner = isCurrent;
      final String user = okUser, err = fail;
      runOnUiThread(() -> {
        if (!owner) return;
        AlertDialog d = authDialog; authDialog = null;
        if (d != null) try { d.dismiss(); } catch (Exception ignored) {}
        if (isDestroyed() || cancelled.get()) return;
        if (inLearningCenter) {
          learningCenter();
          if (err != null) theme.dialog(this).setTitle("授权未完成").setMessage(err + "\n原账号绑定未改变。").setPositiveButton("知道了", null).show();
          else theme.dialog(this).setTitle("GitHub 授权成功").setMessage("已安全绑定 @" + user + "\n后续上传和模型更新将自动使用该授权。").setPositiveButton("知道了", null).show();
        } else {
          say(err != null ? "GitHub 授权未完成：" + err : "GitHub 已绑定 @" + user);
        }
      });
    }, "gh-device-auth").start();
  }

  private void confirmUnbindAuth() {
    theme.dialog(this).setTitle("解除本机绑定")
        .setMessage("解除后仅清除本机加密授权，不影响原云端数据。\n如需彻底撤销该 App 访问权限，请前往 GitHub 网页 Authorized GitHub Apps 移除授权。")
        .setNeutralButton("打开撤销页", (d, w) -> openUrl(GitHubAuth.APPS_URL))
        .setNegativeButton("取消", null)
        .setPositiveButton("解除绑定", (d, w) -> { clearLocalAuth(); say("已解除本机绑定"); learningCenter(); }).show();
  }

  private void openManualTokenDialog() {
    LinearLayout panel = box(null, false); pad(panel, 20, 10);
    EditText input = new EditText(this);
    input.setSingleLine(true); input.setTextColor(theme.ink); input.setHintTextColor(theme.muted);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    input.setHint(cloudToken == null ? "输入仅内存使用的细粒度令牌" : "留空保留当前备用令牌");
    panel.addView(input, -1, -2);
    label(panel, "备用令牌仅保存在当前进程内存，不写入 Keystore 或偏好，退出应用即清除。", 13, theme.muted);
    AlertDialog d = theme.dialog(this).setTitle("手动令牌（备用）").setView(panel)
        .setNegativeButton("取消", null).setPositiveButton("保存至内存", null).show();
    d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      try {
        String raw = input.getText().toString();
        cloudToken = raw.trim().isEmpty() && cloudToken != null ? cloudToken : LearningCloud.cleanToken(raw);
        input.setText(""); d.dismiss(); say("已设置本次运行备用令牌"); learningCenter();
      } catch (Exception e) { say(e.getMessage()); }
    });
  }

  private void addCloudSyncCard(int sampleCount) {
    gap(page, 12);
    LinearLayout boxCard = card(page);
    LinearLayout head = box(boxCard, true);
    TextView title = label(head, "云端同步", 16, theme.ink);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    grow(title);
    String cid = GitHubAuth.loadClientId(this);
    headerLink(head, "管理 ▾", null).setOnClickListener(anchor -> {
      PopupMenu popup = theme.popup(this, anchor);
      if (authAccount == null && pendingAuth == null && authCancel == null) {
        popup.getMenu().add(0, 1, 0, "上传到云端（手动令牌）");
      } else if (authAccount != null) {
        popup.getMenu().add(0, 2, 1, "换绑账号");
        popup.getMenu().add(0, 3, 2, "解除绑定");
      }
      popup.getMenu().add(0, 4, 3, "配置 Client ID");
      popup.getMenu().add(0, 5, 4, "手动令牌（备用）");
      if (cloudToken != null) popup.getMenu().add(0, 6, 5, "清除备用令牌");
      popup.getMenu().add(0, 7, 6, "导出训练数据（ZIP）");
      popup.setOnMenuItemClickListener(item -> {
        switch (item.getItemId()) {
          case 1: openCloudUpload(sampleCount); break;
          case 2: startDeviceAuth(cid); break;
          case 3: confirmUnbindAuth(); break;
          case 4: openClientIdDialog(false); break;
          case 5: openManualTokenDialog(); break;
          case 6: cloudToken = null; say("已清除备用令牌"); learningCenter(); break;
          case 7: pickTraining(); break;
        }
        return true;
      });
      popup.show();
    });
    int pendingCount = 0;
    String pendingText;
    try {
      LearningCloud.SyncDelta d = LearningCloud.diff(cloudLastHashes(), TrainingExport.sampleHashes(book));
      pendingCount = d.total();
      pendingText = "待同步 " + pendingCount + " 份" + (d.removed > 0 ? "（新增 " + d.added + " · 撤销 " + d.removed + "）" : "");
    } catch (Exception e) { pendingText = "待同步数量暂不可用"; }
    long lastAt = getSharedPreferences(CLOUD_PREFS, MODE_PRIVATE).getLong("last_sync_at", 0L);
    String timeText = lastAt <= 0 ? "尚未同步" : new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(lastAt));
    gap(boxCard, 4);
    label(boxCard, pendingText + " · 最后同步：" + timeText, 14, pendingCount > 0 ? theme.accent : theme.muted);
    String acct = (authAccount != null ? "@" + authAccount : "未绑定 GitHub 账号") + " · 私有仓库";
    if (cloudToken != null) acct += " · 已设备用令牌";
    label(boxCard, acct, 12, theme.muted);
    gap(boxCard, 10);
    LinearLayout mainRow = box(boxCard, true);
    GitHubAuth.DeviceCode activeCode = pendingAuth;
    if (activeCode != null) {
      grow(action(mainRow, "查看授权码 " + activeCode.userCode, true, () -> {
        GitHubAuth.DeviceCode cur = pendingAuth;
        if (cur == null) { if (inLearningCenter) learningCenter(); return; }
        showAuthCodeDialog(cur, "在浏览器输入上方短码并同意授权，返回后自动完成绑定");
      }));
      mainRow.addView(new Space(this), dp(8), 1);
      action(mainRow, "取消", false, () -> cancelDeviceAuth(true));
    } else if (authCancel != null) {
      grow(action(mainRow, "正在获取授权码…", true, this::showAuthWaitingDialog));
      mainRow.addView(new Space(this), dp(8), 1);
      action(mainRow, "取消授权", false, () -> cancelDeviceAuth(true));
    } else if (authAccount == null) {
      grow(action(mainRow, "使用 GitHub 授权", true, () -> startDeviceAuth(cid)));
    } else {
      grow(action(mainRow, "上传到云端", true, () -> openCloudUpload(sampleCount)));
    }
  }

  private void openCloudUpload(int sampleCount) {
    if (busy) { say("正在处理，请稍候"); return; }
    boolean useAuth = authToken != null;
    ScrollView scroll = new ScrollView(this);
    LinearLayout panel = box(null, false); pad(panel, 20, 10);
    scroll.addView(panel);
    EditText tokenInput = useAuth ? null : new EditText(this);
    if (tokenInput != null) {
      tokenInput.setSingleLine(true); tokenInput.setTextColor(theme.ink); tokenInput.setHintTextColor(theme.muted);
      tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
      tokenInput.setHint(cloudToken == null ? "输入仓库专用细粒度令牌" : "留空沿用当前内存令牌");
      panel.addView(tokenInput, -1, -2);
    }
    CheckBox images = new CheckBox(this);
    images.setText("附带相关本地原图（默认不附带，可能含隐私）"); images.setTextColor(theme.ink);
    panel.addView(images, -1, -2);
    label(panel, (sampleCount == 0 ? "当前为 0 份学习样本，本次将发送空快照以同步撤销记录。\n" : "")
        + (useAuth ? "授权：将使用已绑定账号 @" + authAccount + " 上传。\n" : "提示：推荐先点「使用 GitHub 授权」免粘贴；手动令牌仅存进程内存。\n")
        + "目标：" + LearningCloud.REPO + "（" + LearningCloud.BRANCH + " 分支，上传前核实私有）。\n"
        + "私有仓库会保留提交历史（含旧版快照与原图），上传空快照不会删除历史。\n"
        + "限额：单包 ≤12 MB，单 JSON ≤4 MB，总 JSON ≤32 MB；来源仅传 SHA-256 哈希。", 13, theme.muted);
    AlertDialog d = theme.dialog(this).setTitle(sampleCount == 0 ? "上传空快照" : "上传到私有仓库")
        .setView(scroll).setNegativeButton("取消", null).setPositiveButton("确认上传", null).show();
    d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      final String token;
      if (useAuth) token = authToken;
      else {
        String raw = tokenInput.getText().toString();
        try { token = raw.trim().isEmpty() && cloudToken != null ? cloudToken : LearningCloud.cleanToken(raw); }
        catch (Exception e) { say(e.getMessage()); return; }
      }
      final TrainingExport.Snapshot snap;
      try { snap = TrainingExport.snapshot(book); } catch (Exception e) { say("准备训练快照失败"); return; }
      if (!useAuth) { cloudToken = token; tokenInput.setText(""); }
      d.dismiss();
      startCloudUpload(snap, cloudDeviceId(), images.isChecked(), token, useAuth);
    });
  }

  private void startCloudUpload(TrainingExport.Snapshot snap, String deviceId, boolean includeImages, String token, boolean usingAuth) {
    busy = true;
    java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
    java.util.concurrent.atomic.AtomicReference<java.net.HttpURLConnection> connRef = new java.util.concurrent.atomic.AtomicReference<>();
    cloudCancel = cancelled;
    AlertDialog p = theme.dialog(this).setMessage("正在核实私有仓库并上传…").setCancelable(false)
        .setNegativeButton("取消", (dg, w) -> {
          cancelled.set(true);
          java.net.HttpURLConnection c = connRef.get();
          if (c != null) new Thread(() -> { try { c.disconnect(); } catch (Throwable ignored) {} }, "cloud-abort").start();
        }).show();
    worker.execute(() -> {
      String summary = null, err = null; boolean expired = false;
      try {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        summary = TrainingExport.writeCloud(snap, buf, includeImages);
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new IOException("已取消上传");
        LearningCloud.uploadDataset(deviceId, buf.toByteArray(), token, cancelled, connRef::set);
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new IOException("已取消上传");
        saveCloudSynced(snap.hashes);
      } catch (Exception e) {
        if (usingAuth && e instanceof LearningCloud.AuthException && !cancelled.get()) { clearLocalAuth(); expired = true; }
        String msg = e.getMessage();
        err = cancelled.get() ? "已取消上传" : expired ? "GitHub 授权已失效，已清除本机绑定，请重新授权"
            : (msg == null || msg.trim().isEmpty() ? "上传失败" : msg);
      }
      final String okMsg = summary, failMsg = err;
      runOnUiThread(() -> {
        if (cloudCancel == cancelled) cloudCancel = null;
        busy = false;
        if (isDestroyed()) return;
        try { p.dismiss(); } catch (Exception ignored) {}
        if (inLearningCenter) learningCenter();
        if (cancelled.get()) { say("已取消上传，同步状态未更新"); return; }
        if (failMsg != null) { theme.dialog(this).setTitle("云端上传失败").setMessage(failMsg + "\n同步状态未更新。").setPositiveButton("知道了", null).show(); return; }
        theme.dialog(this).setTitle("已上传到私有仓库").setMessage(okMsg + "\n目标：" + LearningCloud.REPO).setPositiveButton("知道了", null).show();
      });
    });
  }

  private void pickTraining() {
    if (busy) { say("正在处理，请稍候"); return; }
    if (book.stream().allMatch(r -> r.lessons.isEmpty())) { say("还没有可导出的学习样本"); return; }
    CheckBox images = new CheckBox(this);
    images.setText("附带相关本地原图（可能含位置等隐私）");
    images.setTextColor(theme.ink);
    theme.dialog(this).setTitle("导出训练数据").setView(images)
        .setMessage("导出全部学习历史、识别时的正文和图片文字（旧样本无快照），以及当前正文和图片文字。技巧纠错单独保存在 tips/ 目录，不混入菜谱食材训练。原图仅限当前配图。文字和原图可能包含个人信息，请谨慎分享。训练包不能用于恢复菜谱。")
        .setNegativeButton("取消", null).setPositiveButton("选择保存位置", (d, w) -> {
          Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
              .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "菜谱训练数据.zip")
              .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DOWNLOADS_URI);
          try { startActivityForResult(i, images.isChecked() ? 47 : 46); }
          catch (Exception e) { say("没有可用的文件保存器"); }
        }).show();
  }

  private void runTraining(Uri uri, boolean images) {
    runBusy("正在导出训练数据…", "训练数据导出失败", true, p -> {
      String summary;
      try (OutputStream out = getContentResolver().openOutputStream(uri)) {
        if (out == null) throw new IOException("无法写入所选文件");
        summary = TrainingExport.write(book, out, images);
      }
      return () -> theme.dialog(this).setTitle("训练数据已导出").setMessage(summary).setPositiveButton("知道了", null).show();
    });
  }

  private void pickBackup() {
    if (busy) { say("正在处理，请稍候"); return; }
    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("*/*")
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DOWNLOADS_URI);
    try {
      startActivityForResult(i, 45);
    } catch (Exception e) {
      say("没有可用的文件选择器");
    }
  }

  private ArrayList<File> exportDirs(Recipe one) {
    ArrayList<File> dirs = new ArrayList<>();
    if (one != null) dirs.add(one.dir); else for (Recipe r : book) if (!r.virtual) dirs.add(r.dir);
    return dirs;
  }

  private void runExport(Uri uri, Recipe one) {
    ArrayList<File> dirs = exportDirs(one);
    String fallbackName = backupFileName(one);
    runBusy("正在导出菜谱…", "导出失败：", false, p -> {
      int count;
      try (OutputStream out = getContentResolver().openOutputStream(uri)) {
        if (out == null) throw new IOException("无法写入所选文件");
        count = Backup.export(dirs, out, (d, t) -> runOnUiThread(() -> {
          if (!isDestroyed()) p.setMessage("正在导出菜谱  " + d + " / " + t);
        }));
      }
      if (one == null) recordFullBackup(count);
      String[] meta = queryMeta(uri, fallbackName);
      String name = meta[0];
      recordBackupHistory(uri, name, Long.parseLong(meta[1]), System.currentTimeMillis());
      return () -> {
        if (refreshBackupUi != null) refreshBackupUi.run();
        else if (backupListBox != null) refreshBackupList();
        showExportDone(uri, name, count, name);
      };
    });
  }

  private void showExportDone(Uri uri, String fileName, int count, String location) {
    theme.dialog(this)
        .setTitle("导出成功")
        .setMessage("已导出 " + count + " 道菜谱\n保存位置：" + location)
        .setPositiveButton("分享给家人", (d, w) -> shareBackup(uri, fileName))
        .setNegativeButton("知道了", null)
        .show();
  }

  private void shareBackup(Uri uri, String fileName) {
    Intent i = new Intent(Intent.ACTION_SEND)
        .setType("application/zip")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    if (fileName != null && !fileName.isEmpty()) {
      i.putExtra(Intent.EXTRA_SUBJECT, fileName);
      i.putExtra(Intent.EXTRA_TITLE, fileName);
      i.setClipData(ClipData.newRawUri(fileName, uri));
    }
    try {
      startActivity(Intent.createChooser(i, "分享菜谱备份"));
    } catch (Exception e) {
      say("无法发起分享，可在「下载/" + BACKUP_DIR + "」中找到文件手动发送");
    }
  }

  private static final class BackupItem {
    final Uri uri;
    final String name;
    final long size, time;
    BackupItem(Uri uri, String name, long size, long time) {
      this.uri = uri; this.name = name; this.size = size; this.time = time;
    }
  }

  private void refreshBackupList() {
    LinearLayout target = backupListBox;
    if (target == null) return;
    target.removeAllViews();
    label(target, "正在查找本机备份…", 14, theme.muted);
    worker.execute(() -> {
      List<BackupItem> items = loadLocalBackups();
      runOnUiThread(() -> {
        if (isDestroyed() || backupListBox != target) return;
        target.removeAllViews();
        if (items.isEmpty()) {
          label(target, "暂未找到本机备份文件，点击上方「导出全部菜谱」即可生成。", 14, theme.muted);
          return;
        }
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        for (BackupItem it : items) {
          LinearLayout c = card(target);
          label(c, it.name, 15, theme.ink);
          gap(c, 4);
          String info = formatSize(it.size) + (it.time > 0 ? "  ·  " + fmt.format(new Date(it.time)) : "");
          label(c, info, 13, theme.muted);
          gap(c, 8);
          pair(c, "分享", () -> shareBackup(it.uri, it.name), "恢复", () -> runScan(it.uri));
        }
      });
    });
  }

  private static boolean isTrainingZip(String name) {
    if (name == null) return false;
    String low = name.trim().toLowerCase(Locale.ROOT);
    return low.startsWith("recipe-training-") || low.startsWith("training-") || low.startsWith("菜谱训练数据");
  }

  private List<BackupItem> loadLocalBackups() {
    LinkedHashMap<String, BackupItem> map = new LinkedHashMap<>();
    if (Build.VERSION.SDK_INT >= 29) {
      String[] proj = {MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME,
          MediaStore.Downloads.SIZE, MediaStore.Downloads.DATE_MODIFIED};
      String sel = MediaStore.Downloads.IS_PENDING + "=0 AND " + MediaStore.Downloads.DISPLAY_NAME + " LIKE '%.zip'";
      try (Cursor c = getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
          proj, sel, null, MediaStore.Downloads.DATE_MODIFIED + " DESC")) {
        if (c != null) while (c.moveToNext()) {
          Uri u = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0));
          String n = c.getString(1);
          long size = c.getLong(2), mod = c.getLong(3) * 1000L;
          if (n != null && !n.isEmpty() && !isTrainingZip(n)) map.put(u.toString(), new BackupItem(u, n, size, mod));
        }
      } catch (Exception ignored) {}
    }
    try {
      String raw = getSharedPreferences(BACKUP_PREFS, MODE_PRIVATE).getString("items", "[]");
      org.json.JSONArray arr = new org.json.JSONArray(raw);
      for (int i = 0; i < arr.length(); i++) {
        org.json.JSONObject o = arr.optJSONObject(i);
        if (o == null) continue;
        String us = o.optString("uri", "");
        if (us.isEmpty() || map.containsKey(us)) continue;
        Uri u = Uri.parse(us);
        long size = o.optLong("size", 0), time = o.optLong("time", 0);
        try (AssetFileDescriptor afd = getContentResolver().openAssetFileDescriptor(u, "r")) {
          if (afd == null) continue;
          if (size <= 0 && afd.getLength() > 0) size = afd.getLength();
        } catch (Exception e) { continue; }
        String n = queryMeta(u, o.optString("name", "菜谱备份.zip"))[0];
        if (isTrainingZip(n)) continue;
        map.put(us, new BackupItem(u, n, size, time));
      }
    } catch (Exception ignored) {}
    ArrayList<BackupItem> list = new ArrayList<>(map.values());
    Collections.sort(list, (a, b) -> Long.compare(b.time, a.time));
    return list.size() > 10 ? new ArrayList<>(list.subList(0, 10)) : list;
  }

  private void recordBackupHistory(Uri uri, String name, long size, long time) {
    try {
      SharedPreferences sp = getSharedPreferences(BACKUP_PREFS, MODE_PRIVATE);
      org.json.JSONArray old = new org.json.JSONArray(sp.getString("items", "[]"));
      org.json.JSONArray next = new org.json.JSONArray();
      next.put(new org.json.JSONObject().put("uri", uri.toString()).put("name", name).put("size", size).put("time", time));
      for (int i = 0; i < old.length() && next.length() < 10; i++) {
        org.json.JSONObject o = old.optJSONObject(i);
        if (o != null && !uri.toString().equals(o.optString("uri"))) next.put(o);
      }
      sp.edit().putString("items", next.toString()).apply();
    } catch (Exception ignored) {}
  }

  private String[] queryMeta(Uri uri, String fallbackName) {
    String name = fallbackName;
    long size = 0;
    try (Cursor c = getContentResolver().query(uri,
        new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        if (!c.isNull(0) && !c.getString(0).trim().isEmpty()) name = c.getString(0);
        if (!c.isNull(1)) size = c.getLong(1);
      }
    } catch (Exception ignored) {}
    if (size <= 0) {
      try (AssetFileDescriptor afd = getContentResolver().openAssetFileDescriptor(uri, "r")) {
        if (afd != null && afd.getLength() > 0) size = afd.getLength();
      } catch (Exception ignored) {}
    }
    return new String[] {name, String.valueOf(size)};
  }

  private String formatSize(long bytes) {
    if (bytes <= 0) return "大小未知";
    if (bytes < 1024) return bytes + " B";
    if (bytes < 1024 * 1024) return Math.round(bytes / 1024f) + " KB";
    return String.format(Locale.CHINA, "%.1f MB", bytes / 1048576.0);
  }

  private void clearBackupCache(File target) {
    if (target == null) return;
    if (pendingBackupCache == target) pendingBackupCache = null;
    Backup.deleteQuietly(target);
  }

  private void runScan(Uri uri) {
    clearBackupCache(pendingBackupCache);
    runBusy("正在校验备份文件…", "无法恢复", true, p -> {
      File cached = Backup.copyToCache(getContentResolver(), uri, getCacheDir());
      pendingBackupCache = cached;
      try {
        Backup.Scan scan = Backup.scan(cached, root);
        return () -> confirmRestore(cached, scan);
      } catch (Exception e) {
        clearBackupCache(cached);
        throw e;
      }
    });
  }

  private void confirmRestore(File cached, Backup.Scan scan) {
    int total = scan.entries.size();
    String msg = "共发现 " + total + " 道菜谱（新增 " + scan.newCount + " 道，本机已有 " + scan.dupCount + " 道）";
    boolean[] started = {false};
    AlertDialog.Builder b = theme.dialog(this).setTitle("确认恢复").setMessage(msg).setNegativeButton("取消", null)
        .setOnDismissListener(d -> { if (!started[0]) clearBackupCache(cached); });
    if (scan.dupCount == 0) b.setPositiveButton("导入全部（" + scan.newCount + " 道）", (d, w) -> { started[0] = true; runRestore(cached, scan, false); });
    else if (scan.newCount > 0) {
      b.setPositiveButton("仅导入新增（" + scan.newCount + " 道）", (d, w) -> { started[0] = true; runRestore(cached, scan, false); });
      b.setNeutralButton("全部导入并覆盖重复（" + total + " 道）", (d, w) -> { started[0] = true; runRestore(cached, scan, true); });
    } else b.setPositiveButton("覆盖本机已有（" + scan.dupCount + " 道）", (d, w) -> { started[0] = true; runRestore(cached, scan, true); });
    b.show();
  }

  private void runRestore(File cached, Backup.Scan scan, boolean overwrite) {
    runBusy("正在恢复菜谱…", "恢复失败", true, p -> {
      try {
        Backup.Result res = Backup.restore(cached, root, scan, overwrite, (d, t) -> runOnUiThread(() -> {
          if (!isDestroyed()) p.setMessage("正在恢复菜谱  " + d + " / " + t);
        }));
        return () -> {
          thumbs.evictAll();
          markBookDirty();
          home();
          say("恢复完成：新增 " + res.added + " 道，覆盖 " + res.overwritten + " 道，跳过 " + res.skipped + " 道");
        };
      } finally {
        clearBackupCache(cached);
      }
    });
  }

  @FunctionalInterface private interface BusyTask { Runnable run(AlertDialog p) throws Exception; }

  private void runBusy(String tip, String errTitle, boolean dialog, BusyTask task) {
    busy = true;
    AlertDialog p = theme.dialog(this).setMessage(tip).setCancelable(false).show();
    worker.execute(() -> {
      Runnable next;
      try { next = task.run(p); }
      catch (Exception e) {
        String msg = e.getMessage();
        String err = msg == null || msg.trim().isEmpty() ? "操作失败" : msg;
        next = dialog ? () -> theme.dialog(this).setTitle(errTitle).setMessage(err).setPositiveButton("知道了", null).show()
            : () -> say(errTitle + err);
      }
      Runnable done = next;
      runOnUiThread(() -> {
        busy = false;
        if (isDestroyed()) return;
        p.dismiss();
        done.run();
      });
    });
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
    TextView progress = new TextView(this); progress.setText("正在保存图片…"); pad(progress, 20, 18); progress.setTextColor(theme.ink);
    AlertDialog p = theme.dialog(this).setView(progress).setCancelable(false).show();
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
          String result = simple && start == 0 && r.images.size() > 0 && !r.data().getBaseFile().exists()
              ? readPhotos(r, progress, null, true) : "";
          runOnUiThread(
              () -> {
                if (isDestroyed()) return;
                p.dismiss();
                if (r.images.size() > start) imageHistory.push(new ArrayList<>(r.images.subList(0, start)));
                refresh();
                if (!result.isEmpty()) say(result);
                if (r.images.size() - start != uris.size()) say("部分图片不可用或超过 12 MB");
              });
        });
  }

  // ===== 今日选菜与买菜清单：按自然日与餐次（午餐/晚餐）独立存储，全天为汇总视图 =====
  private static final String PREF_BUY = "today_shopping";
  static final int MEAL_LUNCH = 0, MEAL_DINNER = 1, MEAL_ALL = 2;
  int pickMeal = -1, menuScope = MEAL_ALL, buyScope = MEAL_ALL;
  @SuppressWarnings("unchecked")
  final LinkedHashSet<String>[] mealPicked = new LinkedHashSet[] {new LinkedHashSet<>(), new LinkedHashSet<>()};
  @SuppressWarnings("unchecked")
  final LinkedHashSet<String>[] mealChecked = new LinkedHashSet[] {new LinkedHashSet<>(), new LinkedHashSet<>()};
  @SuppressWarnings("unchecked")
  final Map<String, String>[] mealCheckedAmounts = new Map[] {new LinkedHashMap<>(), new LinkedHashMap<>()};
  @SuppressWarnings("unchecked")
  final Map<String, int[]>[] mealServings = new Map[] {new LinkedHashMap<>(), new LinkedHashMap<>()};
  private String stalePlanDate = "";

  private android.content.SharedPreferences buyPrefs() {
    return getSharedPreferences(PREF_BUY, MODE_PRIVATE);
  }

  private int defaultMeal() {
    return Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 14 ? MEAL_LUNCH : MEAL_DINNER;
  }

  private int activePickMeal() {
    if (pickMeal != MEAL_LUNCH && pickMeal != MEAL_DINNER) pickMeal = defaultMeal();
    return pickMeal;
  }

  private static int otherMeal(int meal) { return meal == MEAL_LUNCH ? MEAL_DINNER : MEAL_LUNCH; }
  private static String mealName(int meal) { return meal == MEAL_LUNCH ? "午餐" : meal == MEAL_DINNER ? "晚餐" : "全天"; }
  private static String buyScopeName(int scope) { return scope == MEAL_LUNCH ? "午餐" : scope == MEAL_DINNER ? "晚餐" : "一起买"; }
  private static String manualPrefKey(int meal) { return meal == MEAL_LUNCH ? "manual_0" : "manual_1"; }
  private static String removedPrefKey(int meal) { return meal == MEAL_LUNCH ? "removed_0" : "removed_1"; }

  private int totalPickedCount() { return mealPicked[MEAL_LUNCH].size() + mealPicked[MEAL_DINNER].size(); }
  private boolean anyPicked() { return !mealPicked[MEAL_LUNCH].isEmpty() || !mealPicked[MEAL_DINNER].isEmpty(); }

  private String rawManual(int meal) {
    SharedPreferences sp = buyPrefs();
    String cur = sp.getString(manualPrefKey(meal), null);
    if (cur != null) return cur;
    return meal == MEAL_DINNER && sp.getInt("plan_v", 0) < 2 ? sp.getString("manual", "") : "";
  }

  private Set<String> rawRemoved(int meal) {
    SharedPreferences sp = buyPrefs();
    if (sp.contains(removedPrefKey(meal))) return sp.getStringSet(removedPrefKey(meal), Collections.emptySet());
    return meal == MEAL_DINNER && sp.getInt("plan_v", 0) < 2
        ? sp.getStringSet("removed", Collections.emptySet()) : Collections.emptySet();
  }

  private boolean hasManualItems(int meal) { return !rawManual(meal).trim().isEmpty(); }
  private boolean hasManualItems() { return hasManualItems(MEAL_LUNCH) || hasManualItems(MEAL_DINNER); }

  private boolean isDishPicked(int meal, String pickId, boolean collection, String recipeId) {
    Set<String> set = mealPicked[meal];
    boolean on = set.contains(pickId);
    if (collection) for (String k : set) if (k.startsWith(pickId + "#")) on = true;
    if (simple) on |= set.contains(recipeId + "#all");
    return on;
  }

  private boolean removeRecipeFromMeals(String recipeId) {
    boolean changed = false;
    for (int meal = 0; meal < 2; meal++) {
      boolean hit = mealPicked[meal].removeIf(k -> k.equals(recipeId) || k.startsWith(recipeId + "#"));
      hit |= mealServings[meal].keySet().removeIf(k -> k.equals(recipeId) || k.startsWith(recipeId + "#"));
      changed |= hit;
    }
    return changed;
  }

  private void renderMealSwitch(LinearLayout host, String[] labels, int active, int[] counts,
      boolean forSimple, java.util.function.IntConsumer onSelect) {
    renderMealSwitch(host, labels, active, counts, forSimple, false, onSelect);
  }

  private void renderMealSwitch(LinearLayout host, String[] labels, int active, int[] counts,
      boolean forSimple, boolean compact, java.util.function.IntConsumer onSelect) {
    host.removeAllViews();
    noClip(host);
    LinearLayout bar = box(null, true);
    noClip(bar);
    int barR = compact ? 16 : (forSimple ? 14 : 12);
    int tabR = compact ? 13 : (forSimple ? 11 : 9);
    bar.setBackground(theme.recessedDrawable(dp(barR)));
    pad(bar, 3, 3);
    host.addView(bar, new LinearLayout.LayoutParams(compact ? -2 : -1, -2));
    for (int i = 0; i < labels.length; i++) {
      final int idx = i;
      boolean on = i == active;
      String text = labels[i] + (counts != null && i < counts.length && counts[i] > 0 ? " " + counts[i] : "");
      TextView tab = label(bar, text, compact ? 12 : Theme.META_SP, on ? theme.accent : theme.body);
      tab.setGravity(Gravity.CENTER);
      tab.setSingleLine();
      tab.setLineSpacing(0, 1); tab.setIncludeFontPadding(false);
      tab.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      tab.setMinHeight(dp(compact ? 30 : (forSimple ? 42 : 34)));
      if (compact) {
        boolean narrow = getResources().getConfiguration().screenWidthDp < 400;
        tab.setMinWidth(dp(narrow ? 46 : 64));
        pad(tab, narrow ? 7 : 12, 0);
      }
      if (on) {
        android.graphics.drawable.Drawable face = theme.tactileCardDrawable(dp(tabR), theme.dark ? dp(1) : 0, dp(2));
        int press = theme.dark ? 0x26ffffff : Theme.withAlpha(theme.ink, 0x12);
        tab.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(press), face, theme.shape(Color.WHITE, dp(tabR), 0, 0)));
        applySoftShadow(tab, 2);
      } else {
        tab.setBackground(theme.ripple(Color.TRANSPARENT, dp(tabR), 0, 0));
        tab.setElevation(0);
      }
      LinearLayout.LayoutParams lp = compact
          ? new LinearLayout.LayoutParams(-2, -2) : new LinearLayout.LayoutParams(0, -2, 1f);
      if (i > 0) lp.leftMargin = dp(3);
      tab.setLayoutParams(lp);
      tab.setOnClickListener(v -> onSelect.accept(idx));
    }
  }

  private String todayKey() {
    return new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
  }

  private void loadCheckedInto(int meal, String done, String amtsJson, String manualStr) {
    LinkedHashSet<String> checked = mealChecked[meal];
    Map<String, String> amounts = mealCheckedAmounts[meal];
    checked.clear();
    amounts.clear();
    if (amtsJson != null && !amtsJson.isEmpty()) {
      try {
        JSONObject obj = new JSONObject(amtsJson);
        for (Iterator<String> it = obj.keys(); it.hasNext();) {
          String key = it.next();
          amounts.put(key, obj.optString(key, ""));
        }
      } catch (Exception ignored) {}
    }
    Set<String> manualPairs = new HashSet<>();
    for (String line : manualStr.split("\n")) if (line.contains("=")) manualPairs.add(line);
    if (done == null || done.isEmpty()) return;
    for (String raw : done.split("\n")) {
      if (raw.isEmpty()) continue;
      if (raw.startsWith("i:")) {
        int eq = raw.indexOf('=');
        if (eq > 2) {
          String pair = raw.substring(2);
          if (manualPairs.contains(pair)) {
            checked.add("m:" + pair);
          } else {
            String ck = "i:" + Shopping.canonicalName(raw.substring(2, eq));
            checked.add(ck);
            String oldAmt = raw.substring(eq + 1);
            if (!amounts.containsKey(ck) && !oldAmt.isEmpty()) amounts.put(ck, oldAmt);
          }
        } else {
          checked.add("i:" + Shopping.canonicalName(raw.substring(2)));
        }
      } else {
        checked.add(raw);
      }
    }
  }

  private void loadPlan() {
    SharedPreferences sp = buyPrefs();
    for (int i = 0; i < 2; i++) {
      mealPicked[i].clear();
      mealChecked[i].clear();
      mealCheckedAmounts[i].clear();
      mealServings[i].clear();
    }
    stalePlanDate = "";
    String savedDate = sp.getString("date", "");
    boolean v2 = sp.getInt("plan_v", 0) >= 2;
    if (!v2) {
      // 旧版单集合数据全部归入晚餐，保留已买状态与原做菜进度。
      String oldKeys = sp.getString("keys", "");
      if (!oldKeys.isEmpty()) for (String k : oldKeys.split("\n")) if (!k.isEmpty()) mealPicked[MEAL_DINNER].add(k);
      String oldManual = sp.getString("manual", "");
      loadCheckedInto(MEAL_DINNER, sp.getString("checked", ""), sp.getString("checked_amounts", ""), oldManual);
      if (!todayKey().equals(savedDate)) {
        if (mealPicked[MEAL_DINNER].isEmpty() && oldManual.trim().isEmpty()) {
          sp.edit().remove("manual").remove("removed").remove("checked_amounts").apply();
          savePlan();
          return;
        }
        stalePlanDate = savedDate.isEmpty() ? "之前" : savedDate;
      }
      return;
    }
    for (int i = 0; i < 2; i++) {
      String saved = sp.getString("keys_" + i, "");
      if (!saved.isEmpty()) for (String k : saved.split("\n")) if (!k.isEmpty()) mealPicked[i].add(k);
      loadCheckedInto(i, sp.getString("checked_" + i, ""), sp.getString("checked_amounts_" + i, ""), rawManual(i));
      String sj = sp.getString("servings_" + i, "");
      if (!sj.isEmpty()) {
        try {
          JSONObject obj = new JSONObject(sj);
          for (Iterator<String> it = obj.keys(); it.hasNext();) {
            String key = it.next();
            JSONArray pair = obj.optJSONArray(key);
            if (pair != null && pair.length() == 2 && pair.optInt(0) > 0 && pair.optInt(1) > 0)
              mealServings[i].put(key, new int[] {pair.optInt(0), pair.optInt(1)});
          }
        } catch (Exception ignored) {}
      }
    }
    if (!todayKey().equals(savedDate)) {
      if (!anyPicked() && !hasManualItems()) {
        sp.edit().remove("manual_0").remove("manual_1").remove("removed_0").remove("removed_1")
            .remove("checked_amounts_0").remove("checked_amounts_1").remove("servings_0").remove("servings_1")
            .remove("manual").remove("removed").remove("checked_amounts").apply();
        savePlan();
        return;
      }
      stalePlanDate = savedDate.isEmpty() ? "之前" : savedDate;
    }
  }

  private void savePlan() {
    SharedPreferences sp = buyPrefs();
    boolean wasV2 = sp.getInt("plan_v", 0) >= 2;
    String prevDate = sp.getString("date", "");
    boolean dateChanged = !todayKey().equals(prevDate);
    SharedPreferences.Editor edit = sp.edit();
    boolean[] mealChanged = new boolean[2], servingsChanged = new boolean[2];
    if (!wasV2) {
      // 首次写入 v2 时将旧版晚餐手动项与已移除项一并无损迁移。
      if (!sp.contains("manual_1") && sp.contains("manual")) edit.putString("manual_1", sp.getString("manual", ""));
      if (!sp.contains("removed_1") && sp.contains("removed"))
        edit.putStringSet("removed_1", new HashSet<>(sp.getStringSet("removed", Collections.emptySet())));
    }
    for (int i = 0; i < 2; i++) {
      StringBuilder k = new StringBuilder(), c = new StringBuilder();
      for (String s : mealPicked[i]) { if (k.length() > 0) k.append('\n'); k.append(s); }
      JSONObject amts = new JSONObject();
      for (String s : mealChecked[i]) {
        if (c.length() > 0) c.append('\n');
        c.append(s);
        String a = mealCheckedAmounts[i].get(s);
        if (a != null) try { amts.put(s, a); } catch (Exception ignored) {}
      }
      JSONObject servs = new JSONObject();
      for (Map.Entry<String, int[]> e : mealServings[i].entrySet()) {
        int[] p = e.getValue();
        if (p != null && p.length == 2 && p[0] > 0 && p[1] > 0)
          try { servs.put(e.getKey(), new JSONArray().put(p[0]).put(p[1])); } catch (Exception ignored) {}
      }
      String prevKeys = wasV2 ? sp.getString("keys_" + i, "") : (i == MEAL_DINNER ? sp.getString("keys", "") : "");
      String prevServs = wasV2 ? sp.getString("servings_" + i, "") : "";
      String curServs = servs.length() == 0 ? "" : servs.toString();
      Set<String> prevSet = new HashSet<>();
      if (!prevKeys.isEmpty()) for (String old : prevKeys.split("\n")) if (!old.isEmpty()) prevSet.add(old);
      if (!prevSet.equals(mealPicked[i])) mealChanged[i] = true;
      if (!prevServs.equals(curServs)) servingsChanged[i] = true;
      if (!k.toString().equals(prevKeys)) edit.remove(removedPrefKey(i));
      edit.putString("keys_" + i, k.toString()).putString("checked_" + i, c.toString())
          .putString("checked_amounts_" + i, amts.length() == 0 ? "" : amts.toString())
          .putString("servings_" + i, curServs);
    }
    edit.putInt("plan_v", 2).putString("date", todayKey()).apply();
    stalePlanDate = "";
    // 仅在菜品集合或人数覆写变化且非空时记录历史，避免每次购物勾选重写历史。
    Map<String, String[]> snapChoices = null;
    Map<String, Recipe> snapRecipes = null;
    for (int i = 0; i < 2; i++) {
      if ((dateChanged || mealChanged[i] || servingsChanged[i]) && !mealPicked[i].isEmpty()) {
        if (snapChoices == null) { snapChoices = choices(); snapRecipes = recipesById(); }
        MenuLibrary.recordPlan(this, todayKey(), i, mealPicked[i], mealServings[i], snapChoices, snapRecipes);
      }
    }
    // 仅清理选菜集合发生变化的餐次进度与计时器，改晚餐绝不重置午餐。
    if (dateChanged) CookAssistant.cancelTimers(this, null);
    else {
      if (mealChanged[MEAL_LUNCH]) CookAssistant.cancelMealTimers(this, true);
      if (mealChanged[MEAL_DINNER]) CookAssistant.cancelMealTimers(this, false);
    }
  }

  private void clearMealPlan(int meal, Runnable refresh) {
    SharedPreferences sp = buyPrefs();
    boolean wasV2 = sp.getInt("plan_v", 0) >= 2;
    mealPicked[meal].clear();
    mealChecked[meal].clear();
    mealCheckedAmounts[meal].clear();
    mealServings[meal].clear();
    SharedPreferences.Editor ed = sp.edit().putString(manualPrefKey(meal), "")
        .remove(removedPrefKey(meal)).remove("checked_amounts_" + meal).remove("servings_" + meal)
        .putString("keys_" + meal, "").putString("checked_" + meal, "");
    if (!wasV2 && meal == MEAL_DINNER) {
      ed.remove("manual").remove("removed").remove("checked_amounts")
          .putString("keys", "").putString("checked", "");
    }
    ed.apply();
    CookAssistant.cancelMealTimers(this, meal == MEAL_LUNCH);
    savePlan();
    refresh.run();
  }

  private void clearPlan(Runnable refresh) {
    for (int i = 0; i < 2; i++) {
      mealPicked[i].clear();
      mealChecked[i].clear();
      mealCheckedAmounts[i].clear();
      mealServings[i].clear();
    }
    stalePlanDate = "";
    buyPrefs().edit().remove("manual").remove("removed").remove("checked_amounts").remove("shared_title")
        .remove("manual_0").remove("manual_1").remove("removed_0").remove("removed_1")
        .remove("checked_amounts_0").remove("checked_amounts_1").remove("servings_0").remove("servings_1")
        .putInt("plan_v", 2).putString("date", todayKey())
        .putString("keys", "").putString("checked", "")
        .putString("keys_0", "").putString("checked_0", "")
        .putString("keys_1", "").putString("checked_1", "").apply();
    CookAssistant.cancelTimers(this, null);
    refresh.run();
  }

  private void confirmClearMenu(int scope, Runnable refresh) {
    boolean all = scope == MEAL_ALL;
    String title = all ? "清空今日菜单？" : "清空" + mealName(scope) + "菜单？";
    String msg = all ? "将移除午晚餐已选菜品和手动补充的食材，菜谱会保留。"
        : "将移除" + mealName(scope) + "已选菜品和手动补充的食材，另一餐的菜单、进度和菜谱会保留。";
    theme.dialog(this).setTitle(title).setMessage(msg)
        .setNegativeButton("取消", null)
        .setPositiveButton("清空", (d, w) -> { if (all) clearPlan(refresh); else clearMealPlan(scope, refresh); })
        .show();
  }

  // 与 UiKit.drawing 同一 24 单位圆头描边风格，仅本页使用不扩展公共图标表。
  private View trashIcon(int color) {
    return new View(this) {
      final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      final Path path = new Path();
      protected void onDraw(Canvas canvas) {
        int s = Math.min(getWidth(), getHeight());
        canvas.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f); canvas.scale(s / 24f, s / 24f);
        pen.setStyle(Paint.Style.STROKE); pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND); pen.setStrokeWidth(1.85f); pen.setColor(color);
        path.reset();
        path.moveTo(9.2f, 7f); path.lineTo(9.2f, 4.8f); path.quadTo(9.2f, 4f, 10.2f, 4f);
        path.lineTo(13.8f, 4f); path.quadTo(14.8f, 4f, 14.8f, 4.8f); path.lineTo(14.8f, 7f);
        path.moveTo(6.5f, 7f); path.lineTo(7.3f, 19f); path.quadTo(7.5f, 20.5f, 9f, 20.5f);
        path.lineTo(15f, 20.5f); path.quadTo(16.5f, 20.5f, 16.7f, 19f); path.lineTo(17.5f, 7f);
        canvas.drawLine(4.5f, 7f, 19.5f, 7f, pen);
        canvas.drawLine(10.3f, 11f, 10.5f, 16.8f, pen);
        canvas.drawLine(13.7f, 11f, 13.5f, 16.8f, pen);
        canvas.drawPath(path, pen);
      }
    };
  }

  // 旧菜单在用户明确选择沿用或清空前，不能因勾选新菜或复用菜单自动改成今天。
  private boolean reviewOldPlan() { return reviewOldPlan(false, this::home); }

  private boolean reviewOldPlan(boolean force, Runnable after) {
    if ((!force && !simple) || todayKey().equals(buyPrefs().getString("date", ""))) return false;
    loadPlan();
    if (stalePlanDate.isEmpty()) return false;
    theme.dialog(this).setTitle("还有 " + stalePlanDate + " 的菜单清单")
        .setMessage("沿用后可继续调整；清空会移除已选菜和手动补充的食材。")
        .setNegativeButton("取消", null).setNeutralButton("清空重选", (d, w) -> clearPlan(after))
        .setPositiveButton("沿用到今天", (d, w) -> { savePlan(); after.run(); }).show();
    return true;
  }

  private List<String> selectedKeys(int meal) {
    List<String> keys = new ArrayList<>();
    for (String key : mealPicked[meal]) {
      if (!key.endsWith("#all")) keys.add(key);
      else {
        Recipe r = recipesById().get(key.split("#", 2)[0]);
        if (r != null) for (String[] dish : r.children()) keys.add(dish[3]);
      }
    }
    return keys;
  }

  private void toggleMealDish(int meal, String key) {
    if (reviewOldPlan()) return;
    LinkedHashSet<String> set = mealPicked[meal];
    String id = key.split("#", 2)[0];
    if (simple && set.remove(id + "#all")) {
      Recipe r = recipesById().get(id);
      if (r != null) for (String[] dish : r.children()) set.add(dish[3]);
    }
    boolean add = !set.contains(key);
    selectDish(set, key, add);
    if (!add) mealServings[meal].remove(key);
    savePlan();
  }

  private View stalePlanBanner(LinearLayout parent, Runnable refresh) {
    if (stalePlanDate.isEmpty()) return null;
    LinearLayout bar = box(parent, false);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(6);
    bar.setLayoutParams(lp);
    bar.setBackground(theme.shape(theme.warmSoft, dp(10), theme.warm, dp(1)));
    pad(bar, 12, 8);
    label(bar, "这是 " + stalePlanDate + " 的菜单清单", 14, theme.warmInk).setTypeface(Typeface.DEFAULT_BOLD);
    gap(bar, 6);
    LinearLayout acts = box(bar, true);
    TextView keep = action(acts, "沿用到今天", true, () -> {
      savePlan();
      say("已沿用到今天");
      refresh.run();
    });
    keep.setTextSize(Theme.META_SP); keep.setMinHeight(dp(simple ? 48 : 34)); pad(keep, 12, 4);
    acts.addView(new Space(this), dp(8), 1);
    TextView reset = action(acts, "清空重选", false, () -> {
      if (!simple) { clearPlan(refresh); return; }
      theme.dialog(this).setMessage("清空已选菜和补充的食材？菜谱会保留。")
          .setNegativeButton("取消", null).setPositiveButton("清空", (d, w) -> clearPlan(refresh)).show();
    });
    reset.setTextSize(Theme.META_SP); reset.setMinHeight(dp(simple ? 48 : 34)); pad(reset, 12, 4);
    return bar;
  }

  private LinkedHashMap<String, String[]> choices() {
    LinkedHashMap<String, String[]> map = new LinkedHashMap<>();
    for (Recipe r : book) {
      if (r.isTip()) continue;
      String display = r.name();
      List<String[]> ds = r.children();
      if (!ds.isEmpty()) {
        for (String[] d : ds)
          map.put(d[3], new String[] {display + " · " + d[0], d[1], r.dir.getName(), d[0], d[2], d[4]});
        map.put(r.dir.getName() + "#all", new String[] {display + "（整篇合集）", r.text, r.dir.getName()});
      } else {
        map.put(r.dir.getName(), new String[] {display, r.text, r.dir.getName()});
      }
    }
    return map;
  }

  private Map<String, Recipe> recipesById() {
    if (store != null && !store.byId.isEmpty()) return store.byId;
    Map<String, Recipe> recipes = new HashMap<>();
    for (Recipe r : book) recipes.put(r.dir.getName(), r);
    return recipes;
  }

  private void navigate(int tab) {
    if (tab == 0) { home(); return; }
    if (simple && !store.isReady()) { say("正在加载菜谱，请稍候"); return; }
    loadPlan();
    if (tab == 3 && reviewOldPlan()) return;
    if (tab == 1) today(this::home, MEAL_ALL);
    else if (tab == 2) shoppingPage(buyScope);
    else startCookEntry(choices());
  }

  private void startCookEntry(Map<String, String[]> all) {
    boolean hasLunch = !mealPicked[MEAL_LUNCH].isEmpty(), hasDinner = !mealPicked[MEAL_DINNER].isEmpty();
    if (!hasLunch && !hasDinner) {
      kitchen(3, simple ? "做菜" : "做菜顺序", simple ? this::home : this::planDay);
      emptyDay();
      return;
    }
    if (hasLunch && !hasDinner) { startCooking(all, MEAL_LUNCH, -1, null); return; }
    if (!hasLunch) { startCooking(all, MEAL_DINNER, -1, null); return; }
    String[] opts = {
        "做午餐（" + mealPicked[MEAL_LUNCH].size() + " 道）",
        "做晚餐（" + mealPicked[MEAL_DINNER].size() + " 道）"
    };
    theme.dialog(this).setTitle("选择要做哪一餐").setItems(opts, (d, which) ->
        startCooking(all, which == 0 ? MEAL_LUNCH : MEAL_DINNER, -1, null))
        .setNegativeButton("取消", null).show();
  }

  void planDay() {
    navigate(1);
  }

  LinkedHashMap<String, String[]> menuChoices() { return choices(); }
  Map<String, Recipe> menuRecipes() { return recipesById(); }

  private void openMenuLibrary(Runnable prev, int defaultMeal) {
    MenuLibrary.open(this, () -> today(prev, menuScope), defaultMeal, (items, target) -> applyReusedMenu(items, target, prev));
  }

  private void quickReuseMenu(Runnable prev) {
    MenuLibrary.promptQuickReuse(this, theme, activePickMeal(), choices(), recipesById(),
        Fridge.load(this), (items, target) -> applyReusedMenu(items, target, prev));
  }

  private boolean alreadyCovered(int meal, MenuLibrary.DishRef ref) {
    if (ref.key.endsWith("#all")) {
      String pre = ref.recipeId + "#";
      for (String k : mealPicked[meal]) if (k.equals(ref.key) || k.startsWith(pre)) return true;
      return false;
    }
    return included(meal, ref.key, ref.recipeId);
  }

  private void commitReuse(List<MenuLibrary.DishRef> items, int target, boolean replace, Runnable prev) {
    Set<String> prevKeys = new HashSet<>(mealPicked[target]);
    String prevServ = buyPrefs().getString("servings_" + target, "");
    if (replace) {
      mealPicked[target].clear();
      mealServings[target].clear();
      mealChecked[target].removeIf(k -> !k.startsWith("m:"));
      mealCheckedAmounts[target].keySet().removeIf(k -> !k.startsWith("m:"));
      buyPrefs().edit().remove(removedPrefKey(target)).apply();
      CookAssistant.cancelMealTimers(this, target == MEAL_LUNCH);
    }
    for (MenuLibrary.DishRef ref : items) {
      if (!replace && alreadyCovered(target, ref)) continue;
      selectDish(mealPicked[target], ref.key, true);
      if (ref.hasServ()) mealServings[target].put(ref.key, new int[] {ref.baseServ, ref.targetServ});
    }
    pickMeal = target;
    savePlan();
    if (prevKeys.equals(mealPicked[target]) && prevServ.equals(buyPrefs().getString("servings_" + target, "")))
      MenuLibrary.recordPlan(this, todayKey(), target, mealPicked[target], mealServings[target], choices(), recipesById());
    say((replace ? "已替换" : "已追加到") + mealName(target));
    today(prev, target);
  }

  private void applyReusedMenu(List<MenuLibrary.DishRef> items, int target, Runnable prev) {
    if (items == null || items.isEmpty()) { say("没有可应用的有效菜品"); return; }
    if (reviewOldPlan(true, () -> today(prev, menuScope))) return;
    if (mealPicked[target].isEmpty()) { commitReuse(items, target, false, prev); return; }
    theme.dialog(this).setTitle(mealName(target) + "已有 " + mealPicked[target].size() + " 道菜")
        .setMessage("追加会去重并保留已有菜的份数；替换会清空" + mealName(target) + "原有菜品与菜品购菜状态（保留手动补买和另一餐）。")
        .setNegativeButton("取消", null)
        .setNeutralButton("追加", (d, w) -> commitReuse(items, target, false, prev))
        .setPositiveButton("替换", (d, w) -> theme.dialog(this).setTitle("确认替换" + mealName(target) + "？")
            .setMessage("旧菜品勾选与做菜进度将被清理，手动补买和" + mealName(otherMeal(target)) + "保持不变。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认替换", (d2, w2) -> commitReuse(items, target, true, prev)).show())
        .show();
  }

  private void saveCurrentAsSet(int scope) {
    LinkedHashMap<String, String[]> all = choices();
    Map<String, Recipe> recipes = recipesById();
    if (scope == MEAL_LUNCH || scope == MEAL_DINNER) {
      MenuLibrary.promptSaveSet(this, theme, todayKey() + " " + mealName(scope),
          MenuLibrary.snapshot(mealPicked[scope], mealServings[scope], all, recipes), null);
      return;
    }
    List<String> opts = new ArrayList<>(); List<Runnable> acts = new ArrayList<>();
    for (int m = 0; m < 2; m++) if (!mealPicked[m].isEmpty()) {
      final int meal = m;
      opts.add(mealName(meal) + "（" + mealPicked[meal].size() + " 道）");
      acts.add(() -> MenuLibrary.promptSaveSet(this, theme, todayKey() + " " + mealName(meal),
          MenuLibrary.snapshot(mealPicked[meal], mealServings[meal], all, recipes), null));
    }
    if (!mealPicked[0].isEmpty() && !mealPicked[1].isEmpty()) {
      opts.add("全天合计");
      acts.add(() -> {
        List<MenuLibrary.DishRef> merged = new ArrayList<>(MenuLibrary.snapshot(mealPicked[0], mealServings[0], all, recipes));
        Set<String> seen = new HashSet<>(mealPicked[0]);
        for (MenuLibrary.DishRef d : MenuLibrary.snapshot(mealPicked[1], mealServings[1], all, recipes))
          if (seen.add(d.key)) merged.add(d);
        MenuLibrary.promptSaveSet(this, theme, todayKey() + " 全天套餐", merged, null);
      });
    }
    if (acts.size() == 1) { acts.get(0).run(); return; }
    theme.dialog(this).setTitle("收藏哪一餐为套餐？").setItems(opts.toArray(new String[0]), (d, i) -> acts.get(i).run())
        .setNegativeButton("取消", null).show();
  }

  private void emptyDay() {
    emptyMealView(MEAL_ALL, false);
  }

  private void emptyMealView(int meal, boolean hasOther) {
    gap(page, 30);
    page.addView(drawing(1, theme.accent), -1, dp(64));
    String msg = meal == MEAL_ALL ? "今天还没选菜" : mealName(meal) + "还没选菜";
    TextView tip = label(page, msg, 17, theme.ink);
    tip.setTypeface(mediumTitle());
    tip.setGravity(Gravity.CENTER);
    gap(page, 18);
    Runnable goPick = () -> { if (meal == MEAL_LUNCH || meal == MEAL_DINNER) pickMeal = meal; home(); };
    if (simple) {
      LinearLayout btns = box(page, true);
      grow(action(btns, "去选菜", true, goPick));
      btns.addView(new Space(this), dp(10), 1);
      grow(action(btns, "再来一桌", false, () -> quickReuseMenu(this::home)));
      return;
    }
    LinearLayout btns = box(page, true);
    TextView pickBtn = action(btns, "去选菜", false, goPick);
    grow(pickBtn);
    btns.addView(new Space(this), dp(10), 1);
    int autoTarget = meal == MEAL_LUNCH || meal == MEAL_DINNER ? meal : activePickMeal();
    TextView autoBtn = action(btns, hasOther ? "给" + mealName(autoTarget) + "配菜" : "帮我配一桌", true,
        () -> autoMenuDialog(autoTarget, this::home));
    grow(autoBtn);
  }

  private boolean included(int meal, String key, String recipe) {
    Set<String> set = mealPicked[meal];
    return !key.endsWith("#all") && (set.contains(key) || set.contains(recipe + "#all"));
  }

  // 优先使用本餐独立人数覆写，未单独设置时回退到菜谱全局默认人数（不修改 r.servings）。
  private Import.Detail adjustedForMeal(Recipe recipe, String[] item, String pickKey, int meal) {
    int[] override = mealServings[meal].get(pickKey);
    if (override == null && !pickKey.contains("#") && item.length > 3)
      override = mealServings[meal].get(item[2] + "#all");
    if (override == null) return recipe.adjusted(item);
    boolean child = item.length > 3;
    String key = child ? item[5] : "";
    Import.Detail detail = recipe.detail(key, child ? item[3] : recipe.title, item[1],
        recipe.pages(key, child ? Integer.parseInt(item[4]) : -1));
    if (detail.empty()) return null;
    detail.adjust(override);
    return detail;
  }

  private int[] effectiveServings(Recipe recipe, String[] item, String pickKey, int meal) {
    int[] override = mealServings[meal].get(pickKey);
    if (override == null && !pickKey.contains("#") && item.length > 3)
      override = mealServings[meal].get(item[2] + "#all");
    if (override != null) return override;
    String key = item.length > 3 ? item[5] : "";
    return recipe.servings.get(key);
  }

  private void prepareDishes(Map<String, String[]> all, int meal, Map<String, Recipe> recipes,
      List<List<Step>> dishes, List<String> names, List<Recipe> sources, List<Integer> images,
      List<Recipe> owners, List<String> itemKeys) {
    prepareDishes(all, meal, recipes, dishes, names, sources, images, owners, itemKeys, null);
  }

  private void prepareDishes(Map<String, String[]> all, int meal, Map<String, Recipe> recipes,
      List<List<Step>> dishes, List<String> names, List<Recipe> sources, List<Integer> images,
      List<Recipe> owners, List<String> itemKeys, List<int[]> servingsOut) {
    for (Map.Entry<String, String[]> e : all.entrySet()) {
      String pickKey = e.getKey();
      String[] item = e.getValue();
      if (!included(meal, pickKey, item[2])) continue;
      Recipe recipe = recipes.get(item[2]);
      boolean child = item.length > 3;
      String dish = child ? item[3] : item[0];
      String photos = child ? "" : recipe.photoText();
      List<String[]> parts = child ? Collections.emptyList() : recipe.children();
      if (parts.isEmpty() && !child && !recipe.foods.containsKey("") && !recipe.steps.containsKey("")) {
        parts = CookPlan.collection(dish, item[1]);
        if (parts.isEmpty() && !photos.isEmpty()) parts = CookPlan.collection(dish, photos);
      }
      if (parts.isEmpty()) {
        names.add(dish);
        int image = child ? Integer.parseInt(item[4]) : finishedPhoto(recipe);
        sources.add(child ? recipe.singleImage(image) : recipe);
        if (owners != null) owners.add(recipe);
        if (itemKeys != null) itemKeys.add(child ? item[5] : "");
        if (servingsOut != null) servingsOut.add(effectiveServings(recipe, item, pickKey, meal));
        images.add(image < 0 || recipe.images.isEmpty() ? -1 : child ? 0 : image);
        Import.Detail detail = adjustedForMeal(recipe, item, pickKey, meal);
        if (detail == null) {
          String key = child ? item[5] : "";
          detail = recipe.detail(key, child ? dish : recipe.title, item[1],
              recipe.pages(key, child ? Integer.parseInt(item[4]) : -1));
        }
        dishes.add(CookPlan.parse(dish, item[1], photos, detail));
      } else {
        for (int i = 0; i < parts.size(); i++) {
          String[] part = parts.get(i);
          names.add(part[0]);
          boolean single = part.length > 2;
          int image = single ? Integer.parseInt(part[2]) : dishImage(recipe, parts.size(), i + 1);
          sources.add(single ? recipe.singleImage(image) : recipe);
          if (owners != null) owners.add(recipe);
          if (itemKeys != null) itemKeys.add(part.length > 4 ? part[4] : "");
          if (servingsOut != null) servingsOut.add(null);
          images.add(image < 0 || recipe.images.isEmpty() ? -1 : single ? 0 : image);
          dishes.add(new ArrayList<>(CookPlan.parse(part[0], part[1])));
        }
      }
    }
  }

  private int elapsed(List<List<Step>> dishes) {
    return CookPlan.totalMinutes(CookPlan.schedule(dishes));
  }

  private void replaceDish(int meal, String key, Map<String, String[]> all, Runnable prev) {
    LinkedHashSet<String> set = mealPicked[meal];
    List<String> keys = new ArrayList<>(), titles = new ArrayList<>();
    for (Map.Entry<String, String[]> entry : all.entrySet()) {
      String id = entry.getKey();
      if (set.contains(id) || id.endsWith("#all")) continue;
      String whole = entry.getValue()[2] + "#all";
      if (set.contains(whole) && !whole.equals(key)) continue;
      keys.add(id);
      titles.add(entry.getValue()[0]);
    }
    if (keys.isEmpty()) { say("没有其他可换的菜，先去菜谱里多收录几道吧"); return; }
    theme.dialog(this).setTitle("换一道菜 · " + mealName(meal)).setItems(titles.toArray(new String[0]), (d, i) -> {
      theme.dialog(this).setTitle("确认替换？").setMessage("换成「" + titles.get(i) + "」吗？")
          .setNegativeButton("取消", null).setPositiveButton("替换", (dialog, which) -> {
            set.remove(key);
            mealServings[meal].remove(key);
            set.add(keys.get(i));
            savePlan();
            today(prev, menuScope);
          }).show();
    }).setNegativeButton("取消", null).show();
  }

  private void moveOrCopyDish(int fromMeal, String key, boolean copy, Runnable prev) {
    int toMeal = otherMeal(fromMeal);
    String recipeId = key.split("#", 2)[0];
    if (mealPicked[toMeal].contains(key) || mealPicked[toMeal].contains(recipeId + "#all")) {
      say(mealName(toMeal) + "已有这道菜");
      return;
    }
    int[] override = mealServings[fromMeal].get(key);
    selectDish(mealPicked[toMeal], key, true);
    if (override != null) mealServings[toMeal].put(key, override.clone());
    if (!copy) {
      mealPicked[fromMeal].remove(key);
      mealServings[fromMeal].remove(key);
    }
    savePlan();
    say((copy ? "已复制到" : "已移至") + mealName(toMeal));
    today(prev, menuScope);
  }

  private void today(Runnable prev) { today(prev, menuScope); }

  private void today(Runnable prev, int scope) {
    menuScope = scope;
    LinearLayout head = kitchen(1, "今日菜单", prev);
    boolean hasCurrentDishes = anyPicked() && (scope == MEAL_ALL || !mealPicked[scope].isEmpty());
    if (simple) {
      action(head, "再来一桌", false, () -> quickReuseMenu(prev)).setTextSize(Theme.META_SP);
      head.addView(new Space(this), dp(6), 1);
      action(head, "返回", false, prev).setTextSize(Theme.META_SP);
    } else {
      glyph(head, 1, theme.accent, 16, "日期");
      label(head, " " + new java.text.SimpleDateFormat("M月d日", Locale.CHINA).format(new Date()), Theme.META_SP, theme.muted).setSingleLine();
      head.addView(new Space(this), dp(6), 1);
      TextView libBtn = action(head, "菜单库", false, () -> openMenuLibrary(prev, scope == MEAL_ALL ? activePickMeal() : scope));
      libBtn.setSingleLine(); libBtn.setTextSize(Theme.META_SP); libBtn.setMinHeight(dp(34)); pad(libBtn, 10, 4);
      if (hasCurrentDishes) {
        FrameLayout moreWrap = new FrameLayout(this);
        noClip(moreWrap);
        FrameLayout disc = new FrameLayout(this);
        int fill = theme.dark ? Theme.mix(theme.surface, Color.WHITE, 0.04f) : theme.surface;
        disc.setBackground(theme.ripple(fill, dp(17), Theme.withAlpha(theme.border, theme.dark ? 0xA0 : 0x60), dp(1)));
        theme.applyShadow(disc, dp(1));
        TextView dots = new TextView(this);
        dots.setText("⋯"); dots.setTextSize(17); dots.setTextColor(theme.ink);
        dots.setGravity(Gravity.CENTER); dots.setIncludeFontPadding(false);
        disc.addView(dots, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        moreWrap.addView(disc, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        moreWrap.setContentDescription("更多菜单操作");
        moreWrap.setOnClickListener(v -> {
          v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
          PopupMenu popup = theme.popup(this, moreWrap);
          popup.getMenu().add(0, 1, 0, "分享给家人买菜");
          popup.getMenu().add(0, 2, 1, "重新配一桌");
          popup.getMenu().add(0, 3, 2, "存为常用套餐");
          String clearText = scope == MEAL_ALL ? "清空今日菜单" : "清空" + mealName(scope) + "菜单";
          popup.getMenu().add(0, 4, 3, clearText);
          popup.setOnMenuItemClickListener(mi -> {
            int id = mi.getItemId();
            if (id == 1) shareMenuForScope(scope, choices(), recipesById());
            else if (id == 2) {
              if (scope == MEAL_LUNCH || scope == MEAL_DINNER) { autoMenuDialog(scope, prev); return true; }
              theme.dialog(this).setTitle("为哪一餐重新配菜？")
                  .setItems(new String[] {"午餐", "晚餐"}, (d, which) -> autoMenuDialog(which == 0 ? MEAL_LUNCH : MEAL_DINNER, prev))
                  .setNegativeButton("取消", null).show();
            } else if (id == 3) saveCurrentAsSet(scope);
            else if (id == 4) confirmClearMenu(scope, () -> today(prev, scope));
            return true;
          });
          popup.show();
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(38), dp(44));
        mlp.leftMargin = dp(4);
        head.addView(moreWrap, mlp);
      }
    }
    View stale = stalePlanBanner(page, () -> today(prev, scope));
    if (stale != null && !simple) ((LinearLayout.LayoutParams) stale.getLayoutParams()).topMargin = dp(4);
    if (simple && !stalePlanDate.isEmpty()) return;
    if (!anyPicked()) { emptyDay(); return; }
    LinearLayout switchWrap = box(simple ? page : (LinearLayout) head.getParent(), false);
    switchWrap.setPadding(0, dp(2), 0, dp(simple ? 6 : 2));
    int[] mealCounts = {mealPicked[MEAL_LUNCH].size(), mealPicked[MEAL_DINNER].size()};
    renderMealSwitch(switchWrap, new String[] {"全天", "午餐", "晚餐"},
        scope == MEAL_ALL ? 0 : scope == MEAL_LUNCH ? 1 : 2,
        new int[] {mealCounts[0] + mealCounts[1], mealCounts[0], mealCounts[1]}, false, idx -> {
          int next = idx == 0 ? MEAL_ALL : idx == 1 ? MEAL_LUNCH : MEAL_DINNER;
          today(prev, next);
        });
    if (scope != MEAL_ALL && mealPicked[scope].isEmpty()) { emptyMealView(scope, true); return; }
    LinkedHashMap<String, String[]> all = choices();
    Map<String, Recipe> recipes = recipesById();
    int[] mealsToShow = scope == MEAL_ALL ? new int[] {MEAL_LUNCH, MEAL_DINNER} : new int[] {scope};
    ScrollView scroll = new ScrollView(this);
    page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout list = box(null, false);
    if (!simple) {
      noClip(list);
      list.setPadding(dp(2), dp(8), dp(2), dp(12));
    }
    scroll.addView(list);
    if (!simple) {
      int totalDishCount = 0;
      List<String> subParts = new ArrayList<>();
      for (int m : mealsToShow) {
        if (mealPicked[m].isEmpty()) continue;
        List<List<Step>> md = new ArrayList<>();
        prepareDishes(all, m, recipes, md, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), null, null);
        totalDishCount += md.size();
        if (scope == MEAL_ALL) subParts.add(mealName(m) + " " + md.size() + " 道 · 约 " + elapsed(md) + " 分钟");
        else subParts.add("预计 " + elapsed(md) + " 分钟");
      }
      FrameLayout banner = new FrameLayout(this);
      banner.setBackground(theme.heroCardDrawable(dp(14)));
      theme.applyShadow(banner, dp(2));
      banner.setClipToOutline(true);
      list.addView(banner, -1, -2);
      ImageView art = new ImageView(this);
      art.setImageResource(FoodArt.banner(this));
      art.setScaleType(ImageView.ScaleType.FIT_END);
      int width = getResources().getConfiguration().screenWidthDp;
      int deco = Math.max(0, Math.min(82, width - 270));
      banner.addView(art, new FrameLayout.LayoutParams(dp(deco), dp(deco * 5 / 6), Gravity.END | Gravity.CENTER_VERTICAL));
      LinearLayout content = box(null, false);
      content.setPadding(dp(14), dp(10), dp(deco + 4), dp(10));
      banner.addView(content, -1, -2);
      String titlePrefix = scope == MEAL_ALL ? "今天吃这 " : mealName(scope) + "吃这 ";
      SpannableString title = new SpannableString(titlePrefix + totalDishCount + " 道");
      title.setSpan(new ForegroundColorSpan(theme.warm), titlePrefix.length(), title.length() - 2, 0);
      TextView bannerTitle = label(content, "", 18, theme.accent);
      bannerTitle.setTypeface(mediumTitle());
      bannerTitle.setText(title);
      label(content, TextUtils.join("  |  ", subParts), Theme.META_SP, theme.ink);
      gap(content, 4);
      LinearLayout stats = box(content, true);
      glyph(stats, 2, theme.accent, 16, "食材");
      label(stats, "  " + buildBuyItems(scope, all, recipes).size() + " 种食材", Theme.META_SP, theme.accent);
      gap(list, 10);
    }
    int width = getResources().getConfiguration().screenWidthDp;
    for (int meal : mealsToShow) {
      if (simple) {
        if (scope == MEAL_ALL) {
          LinearLayout gHead = box(list, true);
          pad(gHead, 2, 6);
          if (mealPicked[meal].isEmpty()) {
            grow(label(gHead, mealName(meal) + " · 还没选菜", Theme.BODY_SP, theme.muted));
            TextView pickOne = action(gHead, "去选菜", false, () -> { pickMeal = meal; home(); });
            pickOne.setTextSize(13); pickOne.setMinHeight(dp(42)); pad(pickOne, 10, 4);
            gap(list, 6);
            continue;
          }
          List<List<Step>> md = new ArrayList<>();
          prepareDishes(all, meal, recipes, md, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), null, null);
          String gTitle = mealName(meal) + " · " + md.size() + " 道";
          TextView gt = label(gHead, gTitle, 15, theme.ink);
          gt.setTypeface(Typeface.DEFAULT_BOLD);
          grow(gt);
          TextView cookMeal = action(gHead, "开始做饭 →", true, () -> startCooking(all, meal, -1, null));
          cookMeal.setTextSize(Theme.META_SP); cookMeal.setMinHeight(dp(40)); pad(cookMeal, 10, 4);
        }
        renderMealDishRows(list, meal, all, recipes, width, prev);
        if (scope == MEAL_ALL) gap(list, 8);
        continue;
      }
      LinearLayout card = box(list, false);
      applySoftCard(card, 16, 3);
      if (scope == MEAL_ALL && mealPicked[meal].isEmpty()) {
        LinearLayout gHead = box(card, true);
        pad(gHead, 14, 11);
        View dot = new View(this);
        bg(dot, Theme.withAlpha(meal == MEAL_LUNCH ? theme.warm : theme.accent, 0x66), 3);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dlp.rightMargin = dp(8);
        gHead.addView(dot, dlp);
        grow(label(gHead, mealName(meal) + " · 还没选菜", Theme.BODY_SP, theme.muted));
        TextView pickOne = action(gHead, "去选菜", false, () -> { pickMeal = meal; home(); });
        pickOne.setTextSize(13); pickOne.setMinHeight(dp(32)); pad(pickOne, 12, 4);
        gap(list, 10);
        continue;
      }
      card.setPadding(dp(12), dp(scope == MEAL_ALL ? 0 : 4), dp(12), dp(4));
      if (scope == MEAL_ALL) {
        List<List<Step>> md = new ArrayList<>();
        prepareDishes(all, meal, recipes, md, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), null, null);
        LinearLayout gHead = box(card, true);
        pad(gHead, 2, 10);
        View dot = new View(this);
        bg(dot, meal == MEAL_LUNCH ? theme.warm : theme.accent, 3);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dlp.rightMargin = dp(8);
        gHead.addView(dot, dlp);
        TextView mTitle = label(gHead, mealName(meal), 15, theme.ink);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        TextView sub = label(gHead, "  " + md.size() + " 道 · 约 " + elapsed(md) + " 分钟", 12, theme.muted);
        sub.setSingleLine(); sub.setEllipsize(TextUtils.TruncateAt.END);
        grow(sub);
        TextView cookMeal = label(gHead, "做这餐 ›", 12, theme.accent);
        cookMeal.setTypeface(Typeface.DEFAULT_BOLD);
        cookMeal.setGravity(Gravity.CENTER);
        cookMeal.setSingleLine();
        cookMeal.setMinHeight(dp(30));
        pad(cookMeal, 11, 4);
        cookMeal.setBackground(theme.ripple(theme.accentSoft, dp(15), 0, 0));
        cookMeal.setOnClickListener(v -> startCooking(all, meal, -1, null));
        View headLine = new View(this);
        headLine.setBackgroundColor(theme.divider);
        card.addView(headLine, -1, dp(1));
      }
      renderMealDishRows(card, meal, all, recipes, width, prev);
      gap(list, 10);
    }
    if (simple) {
      action(list, "继续选菜", false, () -> {
        if (scope == MEAL_LUNCH || scope == MEAL_DINNER) pickMeal = scope;
        home();
      });
      pair(page, "买菜清单", () -> shoppingPage(scope), "开始做菜",
          () -> { if (scope == MEAL_ALL) startCookEntry(all); else startCooking(all, scope, -1, null); });
      return;
    }
    TextView more = label(list, "＋  继续选菜", Theme.BODY_SP, theme.accent);
    more.setTypeface(Typeface.DEFAULT_BOLD);
    more.setGravity(Gravity.CENTER);
    more.setMinHeight(dp(44));
    pad(more, 14, 10);
    more.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    GradientDrawable dashBg = new GradientDrawable();
    dashBg.setColor(Theme.withAlpha(theme.surface, theme.dark ? 0xB0 : 0xD8));
    dashBg.setCornerRadius(dp(14));
    dashBg.setStroke(dp(1), Theme.withAlpha(theme.accent, theme.dark ? 0x66 : 0x48), dp(5), dp(4));
    more.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(Theme.withAlpha(theme.accent, 0x18)),
        dashBg, theme.shape(Color.WHITE, dp(14), 0, 0)));
    more.setOnClickListener(v -> {
      if (scope == MEAL_LUNCH || scope == MEAL_DINNER) pickMeal = scope;
      home();
    });
    gap(list, 6);
    LinearLayout buttons = box(page, true);
    noClip(buttons);
    buttons.setPadding(dp(3), dp(8), dp(3), dp(4));
    LinearLayout buy = box(buttons, true);
    grow(buy);
    int buyPress = theme.dark ? 0x26ffffff : Theme.withAlpha(theme.ink, 0x12);
    buy.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(buyPress),
        theme.tactileCardDrawable(dp(15), theme.framedCard ? dp(1) : 0, dp(3)),
        theme.shape(Color.WHITE, dp(15), 0, 0)));
    theme.applyShadow(buy, dp(3));
    buy.setGravity(Gravity.CENTER);
    buy.setMinimumHeight(dp(48));
    pad(buy, 12, 8);
    buy.addView(drawing(2, theme.accent), dp(20), dp(20));
    label(buy, "  买菜清单", Theme.ACTION_SP, theme.accent).setTypeface(Typeface.DEFAULT_BOLD);
    buy.setOnClickListener(v -> shoppingPage(scope));
    buttons.addView(new Space(this), dp(10), 1);
    TextView cook = action(buttons, "开始做饭  →", true,
        () -> { if (scope == MEAL_ALL) startCookEntry(all); else startCooking(all, scope, -1, null); });
    grow(cook);
    cook.setMinHeight(dp(48));
    theme.applyAccentShadow(cook, dp(3));
    cook.setTypeface(Typeface.DEFAULT_BOLD);
    cook.setTextSize(Theme.ACTION_SP);
  }

  private void renderMealDishRows(LinearLayout list, int meal, LinkedHashMap<String, String[]> all,
      Map<String, Recipe> recipes, int width, Runnable prev) {
    int other = otherMeal(meal);
    boolean hasRow = false;
    for (String key : new ArrayList<>(mealPicked[meal])) {
      String[] item = all.get(key);
      if (item == null) continue;
      Recipe r = recipes.get(item[2]);
      boolean child = item.length > 3;
      String dish = child ? item[3] : item[0];
      Runnable detail = () -> {
        if (!child) detail(r, null, () -> today(prev, menuScope), false, "", meal);
        else for (String[] d : r.children()) if (key.equals(d[3])) detail(r, d, () -> today(prev, menuScope), false, "", meal);
      };
      int[] effective = null;
      String servText = null;
      Runnable openServ = null;
      if (!key.endsWith("#all")) {
        String servingKey = child ? item[5] : "";
        int[] mealOverride = mealServings[meal].get(key);
        effective = mealOverride != null ? mealOverride : r.servings.get(servingKey);
        List<String> dishPages = r.pages(servingKey, child ? Integer.parseInt(item[4]) : -1);
        Import.Detail dishDetail = r.detail(servingKey, child ? dish : r.title, item[1], dishPages);
        if (!dishDetail.empty()) {
          String hint = dishDetail.original(dish, item[1] + "\n" + TextUtils.join("\n", dishPages));
          servText = effective != null ? effective[1] + "人" : (hint.matches("[1-9][0-9]?") ? hint + "人" : "调人数");
          int[] dialogOld = mealOverride != null ? mealOverride : r.servings.get(servingKey);
          String tip = "仅影响今日" + mealName(meal) + "，不改菜谱默认人数。";
          openServ = () -> servingDialog(r, servingKey, hint, dialogOld, tip, pair -> {
            if (pair == null) mealServings[meal].remove(key);
            else mealServings[meal].put(key, pair);
            savePlan();
            today(prev, menuScope);
          });
        }
      }
      final Runnable openServFinal = openServ;
      final String servTextFinal = servText;
      Runnable showMore = () -> {
        List<String> opts = new ArrayList<>();
        opts.add("查看详情");
        if (simple && openServFinal != null) opts.add("调整" + mealName(meal) + "人数（" + servTextFinal + "）");
        opts.add("移至" + mealName(other));
        opts.add("复制到" + mealName(other));
        if (!simple) opts.add("换一道菜");
        opts.add("从" + mealName(meal) + "移除");
        if (!simple) { opts.add("清空" + mealName(meal)); opts.add("清空今日菜单"); }
        theme.dialog(this).setTitle(dish + "（" + mealName(meal) + "）").setItems(opts.toArray(new String[0]), (dialog, index) -> {
          String act = opts.get(index);
          if ("查看详情".equals(act)) detail.run();
          else if (act.startsWith("调整") && openServFinal != null) openServFinal.run();
          else if (act.startsWith("移至")) moveOrCopyDish(meal, key, false, prev);
          else if (act.startsWith("复制到")) moveOrCopyDish(meal, key, true, prev);
          else if ("换一道菜".equals(act)) replaceDish(meal, key, all, prev);
          else if (act.startsWith("从")) {
            mealPicked[meal].remove(key);
            mealServings[meal].remove(key);
            savePlan();
            today(prev, menuScope);
          } else if (act.equals("清空" + mealName(meal))) {
            confirmClearMenu(meal, () -> today(prev, menuScope));
          } else {
            confirmClearMenu(MEAL_ALL, () -> today(prev, menuScope));
          }
        }).show();
      };
      if (simple) {
        LinearLayout row = box(list, true);
        pad(row, 0, 5);
        grow(action(row, dish, false, detail));
        row.addView(new Space(this), dp(6), 1);
        action(row, "更多", false, showMore).setTextSize(Theme.META_SP);
        continue;
      }
      if (hasRow) {
        View line = new View(this);
        line.setBackgroundColor(theme.divider);
        list.addView(line, -1, dp(1));
      }
      hasRow = true;
      int image = child ? childCover(r, dish, item[4], null) : finishedPhoto(r);
      LinearLayout row = box(list, true);
      pad(row, 0, 8);
      int w = Math.min(width * 28 / 100, 116);
      photo(row, r, image, w, w * 58 / 100, 10);
      LinearLayout info = box(row, false);
      grow(info);
      info.setPadding(dp(10), 0, 0, 0);
      TextView name = label(info, dish, Theme.ACTION_SP, theme.ink);
      name.setTypeface(Typeface.DEFAULT_BOLD);
      name.setMaxLines(2);
      name.setEllipsize(TextUtils.TruncateAt.END);
      gap(info, 3);
      LinearLayout meta = box(info, true);
      String type = child ? Import.type(dish, item[1]) : key.endsWith("#all") ? "合集" : r.type(dish);
      TextView tag = label(meta, type, 12, theme.warmInk);
      pad(tag, 6, 1);
      bg(tag, theme.warmSoft, 8);
      int est = CookPlan.estimateDishMinutes(dish, item[1], child ? "" : r.photoText());
      if (est > 0) label(meta, "  ·  " + est + " 分钟", 12, theme.muted);
      if (openServFinal != null) {
        meta.addView(new Space(this), dp(6), 1);
        TextView servBtn = label(meta, servTextFinal, 12, effective != null ? theme.accent : theme.muted);
        if (effective != null) servBtn.setTypeface(Typeface.DEFAULT_BOLD);
        pad(servBtn, 8, 2);
        servBtn.setBackground(theme.ripple(effective != null ? theme.accentSoft : theme.surfaceAlt, dp(10), 0, 0));
        servBtn.setContentDescription("调整" + mealName(meal) + "人数");
        servBtn.setOnClickListener(v -> openServFinal.run());
      }
      row.setOnClickListener(v -> detail.run());
      TextView more = icon(row, "⋯", "更多操作");
      more.setTextColor(theme.muted);
      more.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(44)));
      more.setOnClickListener(v -> showMore.run());
    }
  }

  private void startCooking(Map<String, String[]> all, int meal, int focusDish, String focusText) {
    if (mealPicked[meal].isEmpty()) {
      kitchen(3, simple ? "做菜" : "做菜顺序", simple ? this::home : this::planDay);
      emptyMealView(meal, !mealPicked[otherMeal(meal)].isEmpty());
      return;
    }
    List<List<Step>> dishes = new ArrayList<>();
    Map<String, Recipe> recipes = recipesById();
    List<String> names = new ArrayList<>();
    List<Recipe> sources = new ArrayList<>(), owners = new ArrayList<>();
    List<String> itemKeys = new ArrayList<>();
    List<Integer> images = new ArrayList<>();
    List<int[]> dishServings = new ArrayList<>();
    prepareDishes(all, meal, recipes, dishes, names, sources, images, owners, itemKeys, dishServings);
    if (simple && dishes.isEmpty()) { say("请重新选菜"); home(); return; }
    JSONArray signature = new JSONArray(new TreeSet<>(mealPicked[meal]));
    for (int i = 0; i < dishes.size(); i++) {
      signature.put(sources.get(i).dir.getName()).put(names.get(i)).put(dishes.get(i).size());
      for (Step step : dishes.get(i))
        signature.put(step.text).put(step.seconds).put(stepKind(step)).put(step.estimated);
    }
    // 晚餐保持与旧版完全相同的 planKey 格式，确保升级后原进度和闹钟无缝恢复。
    String baseKey = todayKey() + ":" + UUID.nameUUIDFromBytes(
        signature.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    String planKey = meal == MEAL_LUNCH ? "lunch:" + baseKey : baseKey;
    int other = otherMeal(meal);
    String keepNote = !mealPicked[other].isEmpty() ? mealName(other) + "菜单与采购清单已保留" : "";
    Runnable exitTo = simple ? this::home : () -> today(this::home, meal);
    final String cookDate = todayKey();
    final List<MenuLibrary.DishRef> cookSnap = MenuLibrary.snapshot(mealPicked[meal], mealServings[meal], all, recipes);
    CookAssistant ca = new CookAssistant(this, dishes, names, sources, images, planKey, owners, itemKeys, exitTo)
        .setMealInfo(mealName(meal), keepNote, simple ? "返回菜谱" : "返回今日菜单", dishServings)
        .setMealLibrary(() -> MenuLibrary.markCompleted(this, cookDate, meal, cookSnap),
            simple ? null : () -> MenuLibrary.promptSaveSet(this, theme, cookDate + " " + mealName(meal), cookSnap, null));
    if (focusDish >= 0 || focusText != null) ca.focusStep(focusDish, focusText);
    ca.show();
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
    label(form, "时长", 15, theme.accent);
    LinearLayout time = box(form, true);
    EditText minutes = input(time, "0", old == null ? "" : String.valueOf(old.seconds / 60), false);
    grow(minutes);
    minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
    pad(label(time, "分", 15, theme.accent), 6, 0);
    EditText seconds = input(time, "0", old == null ? "" : String.valueOf(old.seconds % 60), false);
    grow(seconds);
    seconds.setInputType(InputType.TYPE_CLASS_NUMBER);
    pad(label(time, "秒", 15, theme.accent), 6, 0);
    gap(form, 10);
    label(form, "步骤类型", 15, theme.accent);
    RadioGroup kinds = new RadioGroup(this);
    form.addView(kinds);
    for (String kind : STEP_KINDS) {
      RadioButton option = new RadioButton(this);
      option.setId(View.generateViewId());
      option.setText(kind);
      option.setTextColor(theme.body);
      option.setButtonTintList(android.content.res.ColorStateList.valueOf(theme.accent));
      kinds.addView(option);
    }
    kinds.check(kinds.getChildAt(old == null ? 0 : stepKind(old)).getId());
    CheckBox before = new CheckBox(this);
    if (old == null && !dish.isEmpty()) {
      before.setText("插到第 " + (index + 1) + " 步之前（默认之后）");
      before.setTextColor(theme.body);
      before.setButtonTintList(android.content.res.ColorStateList.valueOf(theme.accent));
      form.addView(before);
    }
    AlertDialog.Builder builder = theme.dialog(this)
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

  private static final String[] GROUPS = {"肉蛋", "蔬菜", "水产", "调料", "其他"};

  private int group(String food) {
    if (Shopping.seasoning(food)) return 3;
    if (food.matches(".*(鱼|虾|蟹(?!味菇)|贝|蛤|蚝|鲍|海参|海带|紫菜|鱿|章鱼|海蜇|海鲜).*")) return 2;
    if (food.matches(".*(菜|瓜|茄|椒|小米辣|萝卜|土豆|番薯|红薯|豆角|豌豆|毛豆|荷兰豆|四季豆|豇豆|扁豆|芹|笋|菇|菌|木耳|银耳|葱|姜|蒜|藕|山药|玉米|西红柿|番茄|芋|豆芽|西兰花|香椿|秋葵|茭白|芥兰|芥蓝|韭黄|茼蒿|茴香|莴苣|西葫芦|马蹄|荸荠).*")) return 1;
    if (food.matches(".*(肉|鸡|鸭|鹅|鸽|牛(?!奶)|羊|猪|蛋(?!白粉)|排骨|里脊|五花|腊肠|火腿|培根|香肠|肥肠|大骨).*")) return 0;
    return 4;
  }

  private List<String> shoppingTexts(Recipe recipe, String[] item) {
    if (item.length <= 3) {
      List<String[]> ds = recipe.children();
      if (!ds.isEmpty()) {
        List<String> parts = new ArrayList<>();
        for (String[] d : ds) parts.add(d[1]);
        return parts;
      }
    }
    String text = item[1];
    if (!Shopping.build(Collections.singletonList(text)).isEmpty()) return Collections.singletonList(text);
    if (item.length > 3) {
      int image = Integer.parseInt(item[4]);
      if (image >= 0) {
        List<String> pages = recipe.pages(item[5], image);
        if (!pages.isEmpty()) return Collections.singletonList(TextUtils.join("\n", pages));
      }
      return Collections.singletonList(text);
    }
    List<String> pages = recipe.pages("", -1);
    return Collections.singletonList(pages.isEmpty() ? text : TextUtils.join("\n", pages));
  }

  private String itemKey(String[] item) {
    return item.length == 3 ? "m:" + item[0] + "=" + item[1] : "i:" + Shopping.canonicalName(item[0]);
  }

  private boolean isRemoved(Set<String> removed, String[] it) {
    String k = itemKey(it);
    if (removed.contains(k)) return true;
    if (it.length == 2) {
      String p1 = "i:" + it[0] + "=", p2 = k + "=";
      for (String r : removed) if (r.startsWith(p1) || r.startsWith(p2)) return true;
    }
    return false;
  }

  private static final class BuyItem {
    final String key, name;
    String source;
    final boolean manual;
    final boolean[] inMeal = new boolean[2], mealDone = new boolean[2];
    final String[] mealAmt = new String[] {"", ""}, mealTopUp = new String[2];
    @SuppressWarnings("unchecked")
    final List<String>[] mealKeys = new List[] {new ArrayList<>(), new ArrayList<>()};
    @SuppressWarnings("unchecked")
    final List<String>[] mealAmts = new List[] {new ArrayList<>(), new ArrayList<>()};
    String totalAmt = "", showAmt = "", note = "";
    boolean bought;
    BuyItem(String key, String name, boolean manual, String source) {
      this.key = key; this.name = name; this.manual = manual; this.source = source == null ? "" : source;
    }
  }

  private List<String[]> mealShoppingRows(LinkedHashMap<String, String[]> all, Map<String, Recipe> recipes, int meal) {
    List<String> texts = new ArrayList<>();
    Map<Integer, List<String[]>> adjusted = new HashMap<>();
    for (Map.Entry<String, String[]> e : all.entrySet()) {
      String pickKey = e.getKey();
      String[] item = e.getValue();
      if (!included(meal, pickKey, item[2])) continue;
      Recipe recipe = recipes.get(item[2]);
      Import.Detail detail = adjustedForMeal(recipe, item, pickKey, meal);
      if (detail != null) {
        adjusted.put(texts.size(), detail.foods);
        texts.add(detail.shoppingText());
      } else {
        texts.addAll(shoppingTexts(recipe, item));
      }
    }
    List<String[]> items = Shopping.build(texts, adjusted);
    Set<String> removed = rawRemoved(meal);
    items.removeIf(it -> isRemoved(removed, it));
    for (String line : rawManual(meal).split("\n")) {
      String[] pair = line.split("=", 2);
      if (pair.length == 2) {
        String[] valSrc = pair[1].split("\t", 2);
        items.add(new String[] {pair[0], valSrc[0], valSrc.length > 1 && !valSrc[1].isEmpty() ? valSrc[1] : "手动添加"});
      }
    }
    return items;
  }

  private List<BuyItem> buildBuyItems(int scope, LinkedHashMap<String, String[]> all, Map<String, Recipe> recipes) {
    Map<String, BuyItem> map = new LinkedHashMap<>();
    int[] meals = scope == MEAL_ALL ? new int[] {MEAL_LUNCH, MEAL_DINNER} : new int[] {scope};
    for (int meal : meals) {
      for (String[] row : mealShoppingRows(all, recipes, meal)) {
        String rawKey = itemKey(row);
        boolean manual = row.length == 3;
        // 手动食材按规范化同名聚合，同时保留每餐原始行键用于精确勾选、撤销和移除。
        String groupKey = manual ? "mg:" + Shopping.canonicalName(row[0].trim()) : rawKey;
        BuyItem bi = map.get(groupKey);
        if (bi == null) {
          bi = new BuyItem(groupKey, row[0], manual, manual ? row[2] : "");
          map.put(groupKey, bi);
        } else if (manual && (bi.source.isEmpty() || "手动添加".equals(bi.source)) && !row[2].isEmpty() && !"手动添加".equals(row[2])) {
          bi.source = row[2];
        }
        bi.inMeal[meal] = true;
        bi.mealKeys[meal].add(rawKey);
        bi.mealAmts[meal].add(row[1]);
        bi.mealAmt[meal] = manual ? Shopping.mergeAmounts(bi.mealAmt[meal], row[1]) : row[1];
      }
    }
    List<BuyItem> out = new ArrayList<>();
    for (BuyItem bi : map.values()) {
      boolean hasBoth = bi.inMeal[MEAL_LUNCH] && bi.inMeal[MEAL_DINNER];
      if (hasBoth) bi.totalAmt = Shopping.mergeAmounts(bi.mealAmt[MEAL_LUNCH], bi.mealAmt[MEAL_DINNER]);
      else bi.totalAmt = bi.inMeal[MEAL_LUNCH] ? bi.mealAmt[MEAL_LUNCH] : bi.mealAmt[MEAL_DINNER];
      boolean allDone = true;
      String remain = "";
      List<String> notes = new ArrayList<>();
      for (int meal : meals) {
        if (!bi.inMeal[meal]) continue;
        if (!bi.manual) {
          String rawKey = bi.mealKeys[meal].get(0);
          boolean checked = mealChecked[meal].contains(rawKey);
          String topFrom = null;
          if (checked) {
            String prev = mealCheckedAmounts[meal].get(rawKey);
            if (prev != null && Shopping.diffAmount(prev, bi.mealAmt[meal]) != null) topFrom = prev;
          }
          bi.mealTopUp[meal] = topFrom;
          bi.mealDone[meal] = checked && topFrom == null;
          if (bi.mealDone[meal]) {
            if (hasBoth) notes.add((meal == MEAL_LUNCH ? "午" : "晚") + "已备" + (bi.mealAmt[meal].isEmpty() ? "" : " " + bi.mealAmt[meal]));
          } else {
            allDone = false;
            if (topFrom != null) {
              String diff = Shopping.diffAmount(topFrom, bi.mealAmt[meal]);
              remain = Shopping.mergeAmounts(remain, diff != null ? diff : bi.mealAmt[meal]);
              notes.add((hasBoth ? mealName(meal) : "") + "需补买（原已买 " + topFrom + "）");
            } else {
              remain = Shopping.mergeAmounts(remain, bi.mealAmt[meal]);
            }
          }
        } else {
          String mDoneAmt = "", mNeedAmt = "";
          boolean mAllDone = true;
          for (int idx = 0; idx < bi.mealKeys[meal].size(); idx++) {
            String rk = bi.mealKeys[meal].get(idx), ra = bi.mealAmts[meal].get(idx);
            if (mealChecked[meal].contains(rk)) mDoneAmt = Shopping.mergeAmounts(mDoneAmt, ra);
            else { mAllDone = false; mNeedAmt = Shopping.mergeAmounts(mNeedAmt, ra); }
          }
          bi.mealDone[meal] = mAllDone;
          if (mAllDone) {
            if (hasBoth) notes.add((meal == MEAL_LUNCH ? "午" : "晚") + "已备" + (bi.mealAmt[meal].isEmpty() ? "" : " " + bi.mealAmt[meal]));
          } else {
            allDone = false;
            remain = Shopping.mergeAmounts(remain, mNeedAmt);
            if (!mDoneAmt.isEmpty()) notes.add((hasBoth ? (meal == MEAL_LUNCH ? "午" : "晚") : "") + "已备 " + mDoneAmt);
          }
        }
      }
      bi.bought = allDone;
      bi.showAmt = allDone ? bi.totalAmt : (remain.isEmpty() ? bi.totalAmt : remain);
      if (!allDone && !notes.isEmpty()) {
        String prefix = hasBoth && !bi.totalAmt.isEmpty() && !bi.totalAmt.equals(bi.showAmt) ? "共 " + bi.totalAmt + " · " : "";
        bi.note = prefix + TextUtils.join(" · ", notes);
      } else if (!allDone && bi.manual && !bi.source.isEmpty() && !"手动添加".equals(bi.source)) {
        bi.note = bi.source;
      } else if (!allDone && scope == MEAL_ALL && !hasBoth) {
        bi.note = bi.inMeal[MEAL_LUNCH] ? "仅午餐" : "仅晚餐";
      } else if (allDone && bi.manual && !bi.source.isEmpty() && !"手动添加".equals(bi.source)) {
        bi.note = bi.source;
      }
      out.add(bi);
    }
    return out;
  }

  private void setBuyItemChecked(int scope, BuyItem item, boolean markBought) {
    int[] meals = scope == MEAL_ALL ? new int[] {MEAL_LUNCH, MEAL_DINNER} : new int[] {scope};
    for (int meal : meals) {
      if (!item.inMeal[meal]) continue;
      for (String rk : item.mealKeys[meal]) {
        if (markBought) {
          mealChecked[meal].add(rk);
          if (!item.manual) mealCheckedAmounts[meal].put(rk, item.mealAmt[meal]);
        } else {
          mealChecked[meal].remove(rk);
          mealCheckedAmounts[meal].remove(rk);
        }
      }
    }
  }

  private List<String[]> loadManualRows(int meal) {
    List<String[]> out = new ArrayList<>();
    for (String line : rawManual(meal).split("\n")) {
      String[] pair = line.split("=", 2);
      if (pair.length != 2) continue;
      String[] valSrc = pair[1].split("\t", 2);
      out.add(new String[] {pair[0], valSrc[0], valSrc.length > 1 && !valSrc[1].isEmpty() ? valSrc[1] : "手动添加"});
    }
    return out;
  }

  private void saveManualRows(int meal, List<String[]> items) {
    List<String> rows = new ArrayList<>();
    for (String[] item : items) if (item.length == 3) {
      String src = item[2] == null ? "" : item[2].replace('\t', ' ').replace('\n', ' ').trim();
      rows.add(item[0] + "=" + item[1] + (src.isEmpty() || "手动添加".equals(src) ? "" : "\t" + src));
    }
    buyPrefs().edit().putString(manualPrefKey(meal), TextUtils.join("\n", rows)).apply();
  }

  private Map<String, List<String>> collectShoppingSources(
      int scope, LinkedHashMap<String, String[]> all, Map<String, Recipe> recipes, List<String> unknown) {
    Map<String, List<String>> sources = new HashMap<>();
    int[] meals = scope == MEAL_ALL ? new int[] {MEAL_LUNCH, MEAL_DINNER} : new int[] {scope};
    for (int meal : meals) {
      for (String k : simple ? selectedKeys(meal) : mealPicked[meal]) {
        if (!all.containsKey(k)) continue;
        String[] item = all.get(k);
        Recipe recipe = recipes.get(item[2]);
        Import.Detail detail = adjustedForMeal(recipe, item, k, meal);
        List<String[]> single = detail != null
            ? Shopping.build(Collections.singletonList(detail.shoppingText()), Collections.singletonMap(0, detail.foods))
            : Shopping.build(shoppingTexts(recipe, item));
        if (single.isEmpty() && unknown != null && !unknown.contains(item[0])) unknown.add(item[0]);
        for (String[] it : single) {
          String prefix = scope == MEAL_ALL ? "【" + mealName(meal) + "】" : "";
          String entry = prefix + item[0] + (it[1].isEmpty() ? "" : "（" + it[1] + "）");
          sources.computeIfAbsent(it[0], x -> new ArrayList<>()).add(entry);
        }
      }
    }
    return sources;
  }

  private void addFood(int scope, Runnable changed) {
    Dialog sheet = new Dialog(this);
    sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
    LinearLayout form = box(null, false);
    bg(form, theme.bg, 18);
    pad(form, 18, 20);
    label(form, scope == MEAL_ALL ? "添加食材" : "添加食材 · " + mealName(scope), 21, theme.ink);
    int[] targetMeal = {scope == MEAL_ALL ? activePickMeal() : scope};
    if (scope == MEAL_ALL) {
      gap(form, 8);
      LinearLayout pickWrap = box(form, false);
      Runnable[] sync = new Runnable[1];
      sync[0] = () -> renderMealSwitch(pickWrap, new String[] {"午餐", "晚餐"}, targetMeal[0], null, false, m -> {
        targetMeal[0] = m; sync[0].run();
      });
      sync[0].run();
    }
    gap(form, 12);
    EditText field = input(form, "食材和用量，如 葱花1把", "", false);
    pair(form, "取消", sheet::dismiss, "添加", () -> {
      String value = field.getText().toString().trim();
      if (value.isEmpty() || value.contains("=") || value.contains("\n")) { field.setError("请输入食材和用量，不含等号或换行"); return; }
      Matcher m = Pattern.compile("^(.+?)\\s*([0-9半一二三四五六七八九十]+.*|适量|少许)$").matcher(value);
      String[] food = m.matches() ? new String[] {m.group(1).trim(), m.group(2).trim(), "手动添加"}
          : new String[] {value, "", "手动添加"};
      String fk = itemKey(food);
      int meal = targetMeal[0];
      for (String[] row : mealShoppingRows(choices(), recipesById(), meal))
        if (fk.equals(itemKey(row))) { field.setError(mealName(meal) + "清单中已有这项食材"); return; }
      List<String[]> manualRows = loadManualRows(meal);
      manualRows.add(food);
      saveManualRows(meal, manualRows);
      mealChecked[meal].remove(fk);
      mealCheckedAmounts[meal].remove(fk);
      savePlan();
      changed.run();
      sheet.dismiss();
    });
    sheet.setContentView(form);
    Window window = sheet.getWindow();
    window.setBackgroundDrawableResource(android.R.color.transparent);
    window.setGravity(Gravity.BOTTOM);
    window.setLayout(-1, -2);
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    field.requestFocus();
    sheet.show();
  }

  private LinearLayout grocery(LinearLayout list, BuyItem bi, boolean done, boolean hasFridge, Runnable redraw) {
    LinearLayout row = box(list, true);
    grow(row);
    row.setMinimumHeight(dp(56));
    theme.applyCard(row, dp(10), dp(1), theme.framedCard ? dp(1) : 0);
    row.setPadding(dp(4), dp(3), dp(9), dp(3));
    int id = FoodArt.icon(this, bi.name);
    int size = Math.min(74, getResources().getConfiguration().screenWidthDp / 6);
    if (id != 0) {
      ImageView picture = new ImageView(this);
      picture.setImageResource(id);
      picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
      row.addView(picture, dp(size), dp(48));
    } else {
      String ch = bi.name.isEmpty() ? "食" : bi.name.substring(0, 1);
      TextView initial = label(row, ch, theme.framedCard ? 19 : 21, theme.accent);
      initial.setGravity(Gravity.CENTER);
      if (theme.framedCard) {
        int[] colors = theme.categoryColors(group(bi.name));
        initial.setTextColor(colors[1]);
        initial.setTypeface(Typeface.DEFAULT_BOLD);
        bg(initial, colors[0], 20);
      } else {
        bg(initial, theme.accentSoft, 20);
      }
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
      lp.leftMargin = lp.rightMargin = dp((size - 40) / 2);
      initial.setLayoutParams(lp);
    }
    LinearLayout detail = box(row, false);
    grow(detail);
    pad(detail, 5, 0);
    TextView name = label(detail, bi.name, Theme.BODY_SP, done ? theme.muted : theme.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    if (done) name.setPaintFlags(name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
    if (!bi.showAmt.isEmpty()) label(detail, bi.showAmt, Theme.META_SP, theme.muted);
    if (!bi.note.isEmpty()) {
      boolean warn = bi.note.contains("需补买");
      TextView noteTv = label(detail, bi.note, 11, warn ? theme.warm : theme.muted);
      if (warn) noteTv.setTypeface(Typeface.DEFAULT_BOLD);
      noteTv.setMaxLines(2); noteTv.setEllipsize(TextUtils.TruncateAt.END);
    }
    if (!done && hasFridge)
      label(detail, "家里已有", 12, theme.accent).setTypeface(Typeface.DEFAULT_BOLD);
    View mark = done ? drawing(8, theme.accent) : new View(this);
    if (!done) {
      bg(mark, theme.surface, 10);
      ((GradientDrawable) mark.getBackground()).setStroke(dp(1), theme.muted);
    }
    row.addView(mark, dp(18), dp(18));
    row.setOnClickListener(v -> {
      if (reviewOldPlan()) return;
      v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
      setBuyItemChecked(buyScope, bi, !done);
      savePlan();
      redraw.run();
    });
    return row;
  }

  private static final class ChipFlow extends ViewGroup {
    private final int hGap, vGap;
    ChipFlow(Context c, int hGapPx, int vGapPx) { super(c); hGap = hGapPx; vGap = vGapPx; }
    @Override protected void onMeasure(int ws, int hs) {
      int maxW = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(ws);
      int avail = Math.max(0, maxW - getPaddingLeft() - getPaddingRight());
      int x = 0, y = 0, rowH = 0, maxX = 0;
      for (int i = 0; i < getChildCount(); i++) {
        View child = getChildAt(i);
        if (child.getVisibility() == GONE) continue;
        child.measure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int cw = child.getMeasuredWidth(), ch = child.getMeasuredHeight();
        if (x > 0 && x + cw > avail) { y += rowH + vGap; x = 0; rowH = 0; }
        x += cw + hGap;
        if (x - hGap > maxX) maxX = x - hGap;
        if (ch > rowH) rowH = ch;
      }
      int w = maxW == Integer.MAX_VALUE ? maxX + getPaddingLeft() + getPaddingRight() : maxW;
      int h = (rowH > 0 || y > 0 ? y + rowH : 0) + getPaddingTop() + getPaddingBottom();
      setMeasuredDimension(resolveSize(w, ws), resolveSize(h, hs));
    }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
      int pl = getPaddingLeft(), avail = Math.max(0, r - l - pl - getPaddingRight());
      int x = pl, y = getPaddingTop(), rowH = 0;
      for (int i = 0; i < getChildCount(); i++) {
        View child = getChildAt(i);
        if (child.getVisibility() == GONE) continue;
        int cw = child.getMeasuredWidth(), ch = child.getMeasuredHeight();
        if (x > pl && x - pl + cw > avail) { y += rowH + vGap; x = pl; rowH = 0; }
        child.layout(x, y, x + cw, y + ch);
        x += cw + hGap;
        if (ch > rowH) rowH = ch;
      }
    }
  }

  private LinearLayout buyCardHead(LinearLayout card, int dotColor, String title, String sub, TextView rightBtn) {
    LinearLayout gHead = box(card, true);
    pad(gHead, 2, 10);
    View dot = new View(this);
    bg(dot, dotColor, 3);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
    dlp.rightMargin = dp(8);
    gHead.addView(dot, dlp);
    TextView mTitle = label(gHead, title, 15, theme.ink);
    mTitle.setTypeface(Typeface.DEFAULT_BOLD);
    TextView subTv = label(gHead, "  " + sub, 12, theme.muted);
    subTv.setSingleLine(); subTv.setEllipsize(TextUtils.TruncateAt.END);
    grow(subTv);
    if (rightBtn != null) gHead.addView(rightBtn);
    View headLine = new View(this);
    headLine.setBackgroundColor(theme.divider);
    card.addView(headLine, -1, dp(1));
    return gHead;
  }

  private LinearLayout groceryRow(BuyItem bi, boolean done, boolean hasFridge, Runnable onToggle) {
    boolean warn = !done && bi.note.contains("需补买");
    boolean onlyMeal = "仅午餐".equals(bi.note) || "仅晚餐".equals(bi.note);
    LinearLayout cell = box(null, false);
    cell.setGravity(Gravity.CENTER_VERTICAL);
    cell.setMinimumHeight(dp(52));
    pad(cell, 7, 7);
    int fill = warn ? theme.warmSoft
        : done ? Theme.withAlpha(theme.surfaceAlt, theme.dark ? 0x66 : 0x70)
        : (theme.dark ? Theme.mix(theme.surface, Color.WHITE, 0.045f)
            : Theme.mix(theme.surface, theme.surfaceAlt, 0.50f));
    int stroke = warn ? Theme.withAlpha(theme.warm, theme.dark ? 0x90 : 0x55)
        : Theme.withAlpha(theme.border, done ? 0x45 : (theme.dark ? 0x90 : 0x65));
    cell.setBackground(theme.ripple(fill, dp(12), stroke, dp(1)));
    LinearLayout top = box(cell, true);
    FrameLayout slot = new FrameLayout(this);
    int id = FoodArt.icon(this, bi.name);
    if (id != 0) {
      ImageView picture = new ImageView(this);
      picture.setImageResource(id);
      picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
      slot.addView(picture, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
    } else {
      String ch = bi.name.isEmpty() ? "食" : bi.name.substring(0, 1);
      int[] colors = theme.categoryColors(group(bi.name));
      TextView initial = new TextView(this);
      initial.setText(ch); initial.setTextSize(13); initial.setTextColor(colors[1]);
      initial.setTypeface(Typeface.DEFAULT_BOLD); initial.setGravity(Gravity.CENTER);
      bg(initial, colors[0], 13);
      slot.addView(initial, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
    }
    if (done) slot.setAlpha(0.55f);
    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(28), dp(28));
    slp.rightMargin = dp(6);
    top.addView(slot, slp);
    TextView name = label(top, bi.name, 13, done ? theme.muted : theme.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    name.setLineSpacing(dp(1), 1);
    name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
    grow(name);
    if (done) name.setPaintFlags(name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
    View mark = done ? drawing(8, theme.accent) : new View(this);
    if (!done) {
      bg(mark, theme.surface, 9);
      ((GradientDrawable) mark.getBackground()).setStroke(dp(1), warn ? theme.warm : theme.muted);
    }
    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(18), dp(18));
    mlp.leftMargin = dp(4);
    top.addView(mark, mlp);
    SpannableStringBuilder meta = new SpannableStringBuilder();
    if (!bi.showAmt.isEmpty()) meta.append(bi.showAmt);
    if (onlyMeal) {
      if (meta.length() > 0) meta.append(" · ");
      meta.append(bi.note);
    }
    if (!done && hasFridge) {
      String tag = meta.length() > 0 ? "已有" : "家里已有";
      if (meta.length() > 0) meta.append(" · ");
      int start = meta.length();
      meta.append(tag);
      meta.setSpan(new ForegroundColorSpan(theme.accent), start, meta.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      meta.setSpan(new StyleSpan(Typeface.BOLD), start, meta.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    if (meta.length() > 0) {
      TextView metaTv = label(cell, "", 11, theme.muted);
      metaTv.setText(meta);
      metaTv.setLineSpacing(dp(1), 1);
      metaTv.setPadding(0, dp(4), 0, 0);
      metaTv.setMaxLines(2); metaTv.setEllipsize(TextUtils.TruncateAt.END);
    }
    if (!bi.note.isEmpty() && !onlyMeal) {
      TextView noteTv = label(cell, bi.note, 11, warn ? theme.warm : theme.muted);
      if (warn) noteTv.setTypeface(Typeface.DEFAULT_BOLD);
      noteTv.setLineSpacing(dp(1), 1);
      noteTv.setPadding(0, dp(meta.length() > 0 ? 1 : 4), 0, 0);
      noteTv.setMaxLines(2); noteTv.setEllipsize(TextUtils.TruncateAt.END);
    }
    cell.setOnClickListener(v -> {
      if (reviewOldPlan()) return;
      v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
      onToggle.run();
    });
    return cell;
  }

  private LinearLayout seasChip(ChipFlow flow, BuyItem bi, boolean hasFridge, Runnable onToggle) {
    boolean warn = bi.note.contains("需补买");
    LinearLayout chip = new LinearLayout(this);
    chip.setOrientation(LinearLayout.HORIZONTAL);
    chip.setGravity(Gravity.CENTER_VERTICAL);
    chip.setMinimumHeight(dp(34));
    chip.setPadding(dp(9), dp(6), dp(10), dp(6));
    chip.setBackground(theme.ripple(warn ? theme.warmSoft : theme.surfaceAlt, dp(16),
        Theme.withAlpha(warn ? theme.warm : theme.border, theme.dark ? 0xB0 : 0x80), dp(1)));
    View dot = new View(this);
    bg(dot, theme.surface, 7);
    ((GradientDrawable) dot.getBackground()).setStroke(dp(1), warn ? theme.warm : theme.muted);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(14), dp(14));
    dlp.rightMargin = dp(6);
    chip.addView(dot, dlp);
    TextView name = label(chip, bi.name, Theme.META_SP, warn ? theme.warm : theme.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD); name.setSingleLine();
    name.setEllipsize(TextUtils.TruncateAt.END);
    if (!bi.showAmt.isEmpty()) label(chip, " " + bi.showAmt, 11, theme.muted).setSingleLine();
    if (warn) {
      TextView wTv = label(chip, " 需补买", 11, theme.warm);
      wTv.setTypeface(Typeface.DEFAULT_BOLD); wTv.setSingleLine();
    } else if (hasFridge) {
      TextView fTv = label(chip, " 已有", 11, theme.accent);
      fTv.setTypeface(Typeface.DEFAULT_BOLD); fTv.setSingleLine();
    }
    chip.setOnClickListener(v -> {
      if (reviewOldPlan()) return;
      v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
      onToggle.run();
    });
    flow.addView(chip);
    return chip;
  }

  void shoppingPage() { shoppingPage(buyScope); }

  void shoppingPage(int scope) {
    buyScope = scope;
    LinearLayout head = kitchen(2, "买菜清单", simple ? this::home : this::planDay);
    final Set<String> fridge = simple ? Collections.emptySet() : Fridge.load(this);
    final List<BuyItem>[] itemsRef = new List[] {new ArrayList<>()};
    final List<String>[] unknownRef = new List[] {new ArrayList<>()};
    Runnable copyUnbought = () -> {
      int[] order = {0, 1, 2, 4, 3};
      List<List<BuyItem>> grouped = new ArrayList<>();
      for (int i = 0; i < GROUPS.length; i++) grouped.add(new ArrayList<>());
      int n = 0;
      for (BuyItem bi : itemsRef[0]) { if (!bi.bought) { grouped.get(group(bi.name)).add(bi); n++; } }
      if (n == 0) { say(itemsRef[0].isEmpty() ? "暂无食材可复制" : "没有未买的清单项"); return; }
      StringBuilder sb = new StringBuilder("今日买菜清单（").append(mealName(scope)).append("）");
      for (int g : order) {
        List<BuyItem> list = grouped.get(g);
        if (list.isEmpty()) continue;
        sb.append("\n\n【").append(GROUPS[g]).append("】");
        for (BuyItem bi : list) {
          sb.append("\n□ ").append(bi.name).append(bi.showAmt.isEmpty() ? "" : "  ").append(bi.showAmt);
          if (!bi.note.isEmpty() && !bi.note.equals(bi.source)) sb.append("（").append(bi.note).append("）");
        }
      }
      if (!unknownRef[0].isEmpty()) {
        sb.append("\n\n注：以下菜谱需另核对图片食材：");
        for (String name : unknownRef[0]) sb.append("\n- ").append(name);
      }
      ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
          .setPrimaryClip(ClipData.newPlainText("买菜清单", sb.toString()));
      say("已复制 " + n + " 项" + mealName(scope) + "未买食材，可直接发到微信");
    };
    if (simple) {
      TextView impBtn = label(head, "接收清单", Theme.META_SP, theme.accent);
      impBtn.setTypeface(Typeface.DEFAULT_BOLD); impBtn.setSingleLine();
      impBtn.setBackground(theme.ripple(theme.accentSoft, dp(14), 0, 0));
      pad(impBtn, 10, 5); impBtn.setMinHeight(dp(36)); impBtn.setGravity(Gravity.CENTER);
      impBtn.setOnClickListener(v -> openImportShareDialog());
    } else {
      TextView fridgeBtn = label(head, fridge.isEmpty() ? "冰箱" : "冰箱(" + fridge.size() + ")", Theme.META_SP, theme.warmInk);
      fridgeBtn.setSingleLine(); fridgeBtn.setGravity(Gravity.CENTER); fridgeBtn.setMinHeight(dp(34));
      fridgeBtn.setBackground(theme.ripple(theme.warmSoft, dp(17), Theme.withAlpha(theme.border, theme.dark ? 0xA0 : 0x80), dp(1)));
      pad(fridgeBtn, 10, 4);
      fridgeBtn.setOnClickListener(v -> Fridge.showDialog(this, theme, () -> shoppingPage(scope)));
      FrameLayout addWrap = new FrameLayout(this); noClip(addWrap);
      FrameLayout addDisc = new FrameLayout(this);
      addDisc.setBackground(theme.tactileRipple(theme.accent, dp(17))); theme.applyAccentShadow(addDisc, dp(2));
      TextView plusTv = new TextView(this);
      plusTv.setText("+"); plusTv.setTextSize(21); plusTv.setTextColor(theme.onAccent);
      plusTv.setGravity(Gravity.CENTER); plusTv.setIncludeFontPadding(false); plusTv.setTypeface(mediumTitle());
      addDisc.addView(plusTv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
      addWrap.addView(addDisc, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
      addWrap.setContentDescription("添加食材");
      addWrap.setOnClickListener(v -> {
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        addFood(scope, () -> shoppingPage(scope));
      });
      LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(38), dp(44)); alp.leftMargin = dp(6);
      head.addView(addWrap, alp);
      FrameLayout moreWrap = new FrameLayout(this); noClip(moreWrap);
      FrameLayout disc = new FrameLayout(this);
      int mFill = theme.dark ? Theme.mix(theme.surface, Color.WHITE, 0.04f) : theme.surface;
      disc.setBackground(theme.ripple(mFill, dp(17), Theme.withAlpha(theme.border, theme.dark ? 0xA0 : 0x60), dp(1)));
      theme.applyShadow(disc, dp(1));
      TextView dots = new TextView(this);
      dots.setText("⋯"); dots.setTextSize(17); dots.setTextColor(theme.ink);
      dots.setGravity(Gravity.CENTER); dots.setIncludeFontPadding(false);
      disc.addView(dots, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
      moreWrap.addView(disc, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
      moreWrap.setContentDescription("更多买菜操作");
      moreWrap.setOnClickListener(v -> {
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        PopupMenu popup = theme.popup(this, moreWrap);
        popup.getMenu().add(0, 1, 0, "复制未买清单");
        popup.getMenu().add(0, 2, 1, "导入家人口令");
        popup.getMenu().add(0, 3, 2, "查看今日菜单");
        popup.setOnMenuItemClickListener(mi -> {
          int id = mi.getItemId();
          if (id == 1) copyUnbought.run();
          else if (id == 2) openImportShareDialog();
          else if (id == 3) today(() -> shoppingPage(scope), scope);
          return true;
        });
        popup.show();
      });
      LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(38), dp(44)); mlp.leftMargin = dp(4);
      head.addView(moreWrap, mlp);
    }
    if (!simple && !anyPicked() && !hasManualItems()) { emptyDay(); return; }
    View staleBanner = stalePlanBanner(page, () -> shoppingPage(scope));
    if (staleBanner != null && !simple) ((LinearLayout.LayoutParams) staleBanner.getLayoutParams()).topMargin = dp(4);
    if (simple && staleBanner != null) return;
    if (simple && !anyPicked() && !hasManualItems()) {
      gap(page, 30);
      page.addView(drawing(2, theme.accent), -1, dp(64));
      TextView tip = label(page, "今天还没选菜", 17, theme.ink);
      tip.setTypeface(mediumTitle());
      tip.setGravity(Gravity.CENTER);
      gap(page, 6);
      TextView sub = label(page, "选菜自动生成清单，或直接添加要买的食材", Theme.META_SP, theme.muted);
      sub.setGravity(Gravity.CENTER);
      gap(page, 18);
      LinearLayout btns = box(page, true);
      TextView addBtn = action(btns, "添加食材", false, () -> {
        if (reviewOldPlan()) return;
        addFood(scope, () -> shoppingPage(scope));
      });
      grow(addBtn);
      btns.addView(new Space(this), dp(10), 1);
      TextView pickBtn = action(btns, "去选菜", true, () -> {
        if (scope == MEAL_LUNCH || scope == MEAL_DINNER) pickMeal = scope;
        home();
      });
      grow(pickBtn);
      return;
    }
    if (simple) {
      head.addView(new Space(this), dp(8), 1);
      LinearLayout share = box(head, true);
      share.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
      share.setGravity(Gravity.CENTER_VERTICAL);
      share.setMinimumHeight(dp(36));
      share.addView(drawing(11, theme.accent), dp(16), dp(16));
      label(share, "  分享未买", Theme.META_SP, theme.accent);
      pad(share, 4, 6);
      share.setOnClickListener(v -> shareMenuForScope(scope, choices(), recipesById()));
    }
    LinearLayout topHost = simple ? page : (LinearLayout) head.getParent();
    LinearLayout scopeWrap = box(topHost, false);
    scopeWrap.setPadding(0, dp(2), 0, dp(simple ? 4 : 2));
    final LinkedHashMap<String, String[]> all = choices();
    final Map<String, Recipe> recipes = recipesById();
    final int[] selected = {0};
    final Map<String, List<String>>[] sourcesRef = new Map[] {new HashMap<>()};
    final Runnable[] refreshData = new Runnable[1];
    Runnable syncScopeBar = () -> renderMealSwitch(scopeWrap, new String[] {"一起买", "午餐", "晚餐"},
        scope == MEAL_ALL ? 0 : scope == MEAL_LUNCH ? 1 : 2,
        new int[] {buildBuyItems(MEAL_ALL, all, recipes).size(),
            buildBuyItems(MEAL_LUNCH, all, recipes).size(), buildBuyItems(MEAL_DINNER, all, recipes).size()},
        false, idx -> {
          int next = idx == 0 ? MEAL_ALL : idx == 1 ? MEAL_LUNCH : MEAL_DINNER;
          if (next != buyScope) shoppingPage(next);
        });
    syncScopeBar.run();
    LinearLayout summary = box(topHost, false);
    pad(summary, 4, simple ? 0 : 2);
    LinearLayout status = box(summary, true);
    TextView count = label(status, "", simple ? 15 : 13, simple ? theme.ink : theme.muted);
    count.setTypeface(mediumTitle());
    if (simple) grow(count);
    String sharedTitle = buyPrefs().getString("shared_title", "");
    int trackRadius = 6;
    FrameLayout track = new FrameLayout(this);
    bg(track, theme.progressTrack, trackRadius);
    if (!simple) {
      status.addView(new Space(this), dp(10), 1);
      status.addView(track, new LinearLayout.LayoutParams(0, dp(5), 1));
    }
    if (!sharedTitle.isEmpty() && hasManualItems()) {
      TextView st = label(summary, "家人分享：" + sharedTitle, 12, theme.accent);
      st.setMaxLines(1); st.setEllipsize(TextUtils.TruncateAt.END); pad(st, 0, 2);
    }
    if (simple) summary.addView(track, -1, dp(4));
    View fill = new View(this);
    if (theme.framedCard) {
      GradientDrawable grad = new GradientDrawable(
          GradientDrawable.Orientation.LEFT_RIGHT, new int[] {theme.accent, theme.warm});
      grad.setCornerRadius(dp(trackRadius));
      fill.setBackground(grad);
    } else bg(fill, theme.accent, trackRadius);
    track.addView(fill, -1, -1);
    fill.setScaleX(0);
    HorizontalScrollView filters = new HorizontalScrollView(this);
    filters.setHorizontalScrollBarEnabled(false);
    pad(filters, 0, simple ? 3 : 2);
    filters.setFillViewport(true);
    if (simple) page.addView(filters, -1, -2);
    else { FrameLayout filterClip = new FrameLayout(this); filterClip.addView(filters, -1, -2); topHost.addView(filterClip, -1, -2); }
    LinearLayout tabs = box(null, true);
    filters.addView(tabs);
    FrameLayout panel = new FrameLayout(this);
    page.addView(panel, new LinearLayout.LayoutParams(-1, 0, 1));
    ScrollView scroll = new ScrollView(this);
    panel.addView(scroll, -1, -1);
    LinearLayout body = box(null, false);
    if (!simple) noClip(body);
    scroll.addView(body);
    LinearLayout listBox = box(body, false);
    if (!simple) { noClip(listBox); listBox.setPadding(dp(2), dp(8), dp(2), dp(12)); }
    final Runnable[] redraw = new Runnable[1];
    final TextView[] longTip = new TextView[1];
    int doneTab = GROUPS.length + 1;
    for (int i = 0; i <= doneTab; i++) {
      int index = i;
      TextView tab = label(tabs, "", Theme.META_SP, theme.ink);
      tab.setGravity(Gravity.CENTER); tab.setMinHeight(dp(34));
      LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2, 1);
      if (theme.pillTabs) tlp.rightMargin = dp(5);
      tab.setLayoutParams(tlp);
      tab.setOnClickListener(v -> { selected[0] = index; redraw[0].run(); scroll.scrollTo(0, 0); });
      pad(tab, theme.pillTabs ? 10 : 8, theme.pillTabs ? 5 : 8);
    }
    boolean[] narrow = {getResources().getConfiguration().screenWidthDp < 340};
    page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
      if (simple) summary.setVisibility(b - t < dp(265) ? View.GONE : View.VISIBLE);
      if (narrow[0] != (r - l < dp(340))) { narrow[0] = r - l < dp(340); redraw[0].run(); }
    });
    boolean[] seasExpanded = {buyPrefs().getBoolean("seasoning_expanded", false)};
    java.util.function.BiConsumer<View, BuyItem> bindLongClick = (target, bi) -> {
      if (simple && !bi.manual) return;
      target.setOnLongClickListener(v -> {
        if (reviewOldPlan()) return true;
        List<String> fromList = sourcesRef[0].getOrDefault(bi.name, Collections.emptyList());
        String msg = bi.manual ? "来源：" + bi.source
            : "分菜用量：\n" + (fromList.isEmpty() ? "未知" : TextUtils.join("\n", fromList));
        if (!simple) {
          StringBuilder extra = new StringBuilder();
          if (!bi.note.isEmpty() && (!bi.manual || !bi.note.equals(bi.source))) extra.append(bi.note).append('\n');
          if (!bi.bought && Fridge.contains(fridge, bi.name)) extra.append("提示：冰箱已有\n");
          if (extra.length() > 0) msg = extra.append('\n').append(msg).toString();
        }
        theme.dialog(this).setTitle(bi.name + (bi.totalAmt.isEmpty() ? "" : "  " + bi.totalAmt)).setMessage(msg)
            .setNegativeButton("取消", null).setPositiveButton("从清单移除", (d, which) -> {
              int[] meals = scope == MEAL_ALL ? new int[] {MEAL_LUNCH, MEAL_DINNER} : new int[] {scope};
              for (int meal : meals) {
                if (!bi.inMeal[meal]) continue;
                if (bi.manual) {
                  List<String[]> mRows = loadManualRows(meal);
                  mRows.removeIf(r -> bi.mealKeys[meal].contains(itemKey(r)));
                  saveManualRows(meal, mRows);
                } else {
                  Set<String> removed = new HashSet<>(rawRemoved(meal));
                  removed.addAll(bi.mealKeys[meal]);
                  buyPrefs().edit().putStringSet(removedPrefKey(meal), removed).apply();
                }
                for (String rk : bi.mealKeys[meal]) { mealChecked[meal].remove(rk); mealCheckedAmounts[meal].remove(rk); }
              }
              savePlan(); refreshData[0].run();
            }).show();
        return true;
      });
    };
    java.util.function.BiConsumer<List<BuyItem>, Boolean> renderGrid = (visible, done) -> {
      for (int i = 0; i < visible.size();) {
        LinearLayout row = box(listBox, true);
        for (int col = 0; col < (narrow[0] ? 1 : 2); col++) {
          if (col > 0) row.addView(new Space(this), dp(6), 1);
          if (i == visible.size()) { row.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1)); break; }
          BuyItem bi = visible.get(i++);
          bindLongClick.accept(grocery(row, bi, done, !done && Fridge.contains(fridge, bi.name), refreshData[0]), bi);
        }
        gap(listBox, 6);
      }
    };
    java.util.function.BiConsumer<LinearLayout, List<BuyItem>> renderCatGrid = (catCard, list) -> {
      boolean doneState = selected[0] == doneTab;
      int cols = narrow[0] ? 1 : 2;
      for (int i = 0; i < list.size();) {
        LinearLayout row = box(catCard, true);
        row.setBaselineAligned(false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(i == 0 ? 8 : 6);
        row.setLayoutParams(rlp);
        for (int col = 0; col < cols; col++) {
          if (col > 0) row.addView(new Space(this), dp(6), 1);
          if (i == list.size()) { row.addView(new Space(this), new LinearLayout.LayoutParams(0, 0, 1)); break; }
          BuyItem bi = list.get(i++);
          LinearLayout cell = groceryRow(bi, doneState, !doneState && Fridge.contains(fridge, bi.name), () -> {
            setBuyItemChecked(scope, bi, !doneState); savePlan(); refreshData[0].run();
          });
          row.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
          bindLongClick.accept(cell, bi);
        }
      }
    };
    java.util.function.BiConsumer<List<BuyItem>, Boolean> renderSeasCard = (seasItems, collapsible) -> {
      LinearLayout sc = box(listBox, false);
      applySoftCard(sc, 16, 3);
      sc.setPadding(dp(12), 0, dp(12), dp(10));
      TextView markBtn = new TextView(this);
      markBtn.setText("全部已有"); markBtn.setTextSize(12); markBtn.setTextColor(theme.accent);
      markBtn.setTypeface(Typeface.DEFAULT_BOLD); markBtn.setSingleLine(); markBtn.setGravity(Gravity.CENTER);
      markBtn.setMinHeight(dp(30)); pad(markBtn, 11, 4);
      markBtn.setBackground(theme.ripple(theme.accentSoft, dp(15), Theme.withAlpha(theme.accent, 0x38), dp(1)));
      markBtn.setOnClickListener(v -> {
        if (reviewOldPlan()) return;
        for (BuyItem bi : seasItems) setBuyItemChecked(scope, bi, true);
        savePlan(); say("已将 " + seasItems.size() + " 项调料标为已有，可在「已买」撤销"); refreshData[0].run();
      });
      String sTitle = collapsible ? "常备调料（" + seasItems.size() + " 项）" : "调料";
      String sSub = collapsible ? (seasExpanded[0] ? "收起 ▴" : "展开 ▾") : seasItems.size() + " 项";
      LinearLayout sHead = buyCardHead(sc, theme.categoryColors(3)[1], sTitle, sSub, markBtn);
      if (collapsible) sHead.setOnClickListener(v -> {
        seasExpanded[0] = !seasExpanded[0];
        buyPrefs().edit().putBoolean("seasoning_expanded", seasExpanded[0]).apply();
        redraw[0].run();
      });
      if (collapsible && !seasExpanded[0]) {
        int pn = Math.min(4, seasItems.size());
        StringBuilder pv = new StringBuilder();
        for (int i = 0; i < pn; i++) { if (i > 0) pv.append(" · "); pv.append(seasItems.get(i).name); }
        if (seasItems.size() > pn) pv.append(" 等 ").append(seasItems.size()).append(" 项");
        TextView pvTv = label(sc, pv.toString(), 12, theme.muted);
        pvTv.setSingleLine(); pvTv.setEllipsize(TextUtils.TruncateAt.END);
        pvTv.setPadding(dp(2), dp(10), dp(2), dp(0));
      } else {
        ChipFlow flow = new ChipFlow(this, dp(6), dp(6));
        flow.setPadding(0, dp(10), 0, 0);
        sc.addView(flow, -1, -2);
        for (BuyItem bi : seasItems) {
          bindLongClick.accept(seasChip(flow, bi, Fridge.contains(fridge, bi.name), () -> {
            setBuyItemChecked(scope, bi, true); savePlan(); refreshData[0].run();
          }), bi);
        }
      }
    };
    refreshData[0] = () -> {
      itemsRef[0] = buildBuyItems(scope, all, recipes);
      unknownRef[0] = new ArrayList<>();
      sourcesRef[0] = collectShoppingSources(scope, all, recipes, unknownRef[0]);
      syncScopeBar.run();
      redraw[0].run();
    };
    redraw[0] = () -> {
      if (staleBanner != null && stalePlanDate.isEmpty()) staleBanner.setVisibility(View.GONE);
      listBox.removeAllViews();
      List<BuyItem> items = itemsRef[0];
      List<BuyItem> bought = new ArrayList<>();
      List<List<BuyItem>> groups = new ArrayList<>();
      for (int i = 0; i < GROUPS.length; i++) groups.add(new ArrayList<>());
      for (BuyItem bi : items) { if (bi.bought) bought.add(bi); else groups.get(group(bi.name)).add(bi); }
      count.setText((simple ? buyScopeName(scope) + " · " : "") + "已买 " + bought.size() + " / " + items.size());
      fill.setPivotX(0);
      fill.animate().scaleX(items.isEmpty() ? 0 : (float) bought.size() / items.size()).setDuration(180).start();
      List<BuyItem> remaining = new ArrayList<>();
      for (List<BuyItem> g : groups) remaining.addAll(g);
      groups.add(0, remaining); groups.add(bought);
      for (int i = 0; i <= doneTab; i++) {
        TextView tab = (TextView) tabs.getChildAt(i);
        tab.setText(i == 0 ? "未买 " + remaining.size() : i == doneTab ? "已买 " + bought.size() : GROUPS[i - 1]);
        tab.setVisibility((i == 3 || i == 5) && groups.get(i).isEmpty() && selected[0] != i ? View.GONE : View.VISIBLE);
        tabStyle(tab, selected[0] == i);
      }
      boolean done = selected[0] == doneTab;
      List<BuyItem> visible = groups.get(selected[0]);
      if (longTip[0] != null) longTip[0].setVisibility(visible.isEmpty() ? View.GONE : View.VISIBLE);
      if (visible.isEmpty()) {
        if (items.isEmpty()) {
          String emptyMsg = scope == MEAL_ALL
              ? (anyPicked() ? "暂未从文字中识别出食材，可在下方手动添加。" : "还没有清单，可以选菜或直接添加食材。")
              : (mealPicked[scope].isEmpty() ? mealName(scope) + "还没选菜，也没有待买食材。" : mealName(scope) + "暂未识别出食材，可手动添加。");
          pad(label(listBox, emptyMsg, Theme.BODY_SP, theme.muted), 4, 12);
          if ((scope == MEAL_ALL && !anyPicked()) || (scope != MEAL_ALL && mealPicked[scope].isEmpty())) {
            action(listBox, "去选菜", false, () -> { if (scope == MEAL_LUNCH || scope == MEAL_DINNER) pickMeal = scope; home(); });
          }
        } else if (selected[0] == 0 && remaining.isEmpty()) {
          LinearLayout doneBox = box(listBox, false);
          doneBox.setGravity(Gravity.CENTER_HORIZONTAL);
          doneBox.setPadding(dp(20), dp(simple ? 28 : 42), dp(20), dp(24));
          LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(56), dp(56)); blp.bottomMargin = dp(12);
          doneBox.addView(drawing(2, theme.accent), blp);
          TextView doneTitle = label(doneBox, (scope == MEAL_ALL ? "今天" : mealName(scope)) + "的食材买齐啦", 17, theme.ink);
          doneTitle.setTypeface(mediumTitle()); doneTitle.setGravity(Gravity.CENTER); gap(doneBox, 6);
          label(doneBox, "共 " + bought.size() + " 项，可在「已买」查看或撤销", Theme.META_SP, theme.muted).setGravity(Gravity.CENTER);
          gap(doneBox, 18);
          TextView cookBtn = action(doneBox, "去做饭", true,
              () -> { if (scope == MEAL_ALL) startCookEntry(all); else startCooking(all, scope, -1, null); });
          cookBtn.setTextSize(15); cookBtn.setMinimumWidth(dp(148));
        } else {
          pad(label(listBox, done ? "还没有已买食材。" : remaining.isEmpty() ? "全部买齐了，可在「已买」中查看或撤销。"
              : "该分类暂无未买食材。", Theme.BODY_SP, theme.muted), 4, 12);
        }
      } else if (selected[0] == 0) {
        List<BuyItem> mainItems = new ArrayList<>(), seasItems = new ArrayList<>(), fridgeItems = new ArrayList<>();
        for (BuyItem bi : visible) {
          if (Fridge.contains(fridge, bi.name)) fridgeItems.add(bi);
          if (group(bi.name) == 3) seasItems.add(bi); else mainItems.add(bi);
        }
        if (!fridgeItems.isEmpty()) {
          LinearLayout fBar = box(listBox, true);
          if (simple) { theme.applyCard(fBar, dp(10), dp(1), theme.framedCard ? dp(1) : 0); pad(fBar, 10, 6); }
          else { applySoftCard(fBar, 16, 3); pad(fBar, 14, 8); }
          TextView fl = label(fBar, "冰箱已有（" + fridgeItems.size() + " 项）", 14, theme.accent);
          fl.setTypeface(Typeface.DEFAULT_BOLD); grow(fl);
          TextView markF = action(fBar, "一键已备", false, () -> {
            for (BuyItem f : fridgeItems) setBuyItemChecked(scope, f, true);
            savePlan(); say("已将 " + fridgeItems.size() + " 项冰箱已有食材标为已备，可在「已买」撤销"); refreshData[0].run();
          });
          markF.setTextSize(13); markF.setMinHeight(dp(34)); pad(markF, 12, 4);
          gap(listBox, simple ? 6 : 10);
        }
        if (simple) {
          renderGrid.accept(mainItems, false);
          if (!seasItems.isEmpty()) {
            if (!mainItems.isEmpty()) gap(listBox, 4);
            LinearLayout fold = box(listBox, true);
            theme.applyCard(fold, dp(10), dp(1), theme.framedCard ? dp(1) : 0); pad(fold, 10, 6);
            TextView toggle = label(fold, "常备调料（" + seasItems.size() + " 项）  " + (seasExpanded[0] ? "收起 ▴" : "展开 ▾"), 14, theme.ink);
            toggle.setTypeface(Typeface.DEFAULT_BOLD); toggle.setMinimumHeight(dp(40)); toggle.setGravity(Gravity.CENTER_VERTICAL);
            grow(toggle);
            toggle.setOnClickListener(v -> {
              seasExpanded[0] = !seasExpanded[0];
              buyPrefs().edit().putBoolean("seasoning_expanded", seasExpanded[0]).apply(); redraw[0].run();
            });
            TextView markAll = action(fold, "调料已有", false, () -> {
              if (reviewOldPlan()) return;
              for (BuyItem bi : seasItems) setBuyItemChecked(scope, bi, true);
              savePlan(); say("已将 " + seasItems.size() + " 项调料标为已有，可在「已买」撤销"); refreshData[0].run();
            });
            markAll.setTextSize(13); markAll.setMinHeight(dp(36)); pad(markAll, 12, 6);
            gap(listBox, 6);
            if (seasExpanded[0]) renderGrid.accept(seasItems, false);
          }
        } else {
          for (int g : new int[] {0, 1, 2, 4}) {
            List<BuyItem> list = groups.get(g + 1);
            if (list.isEmpty()) continue;
            LinearLayout catCard = box(listBox, false);
            applySoftCard(catCard, 16, 3); catCard.setPadding(dp(10), 0, dp(10), dp(10));
            buyCardHead(catCard, theme.categoryColors(g)[1], GROUPS[g], list.size() + " 项", null);
            renderCatGrid.accept(catCard, list);
            gap(listBox, 10);
          }
          if (!seasItems.isEmpty()) renderSeasCard.accept(seasItems, true);
        }
      } else if (simple) {
        renderGrid.accept(visible, done);
      } else if (selected[0] == 4) {
        renderSeasCard.accept(visible, false);
      } else {
        int g = done ? -1 : selected[0] - 1;
        LinearLayout catCard = box(listBox, false);
        applySoftCard(catCard, 16, 3); catCard.setPadding(dp(10), 0, dp(10), dp(10));
        buyCardHead(catCard, done ? theme.accent : theme.categoryColors(g)[1],
            done ? "已买" : GROUPS[g], visible.size() + " 项", null);
        renderCatGrid.accept(catCard, visible);
      }
    };
    itemsRef[0] = buildBuyItems(scope, all, recipes);
    unknownRef[0] = new ArrayList<>();
    sourcesRef[0] = collectShoppingSources(scope, all, recipes, unknownRef[0]);
    if (simple) {
      LinearLayout add = box(null, true);
      add.setGravity(Gravity.CENTER); add.setMinimumHeight(dp(44)); pad(add, 14, 4);
      add.setBackground(theme.ripple(theme.accentSoft, dp(50), Theme.withAlpha(theme.accent, 0x44), dp(1)));
      applySoftShadow(add, 1);
      label(add, "+", 16, theme.accent).setTypeface(Typeface.DEFAULT_BOLD);
      add.addView(new Space(this), dp(5), 1);
      TextView addLabel = label(add, "添加食材", Theme.BODY_SP, theme.accent);
      addLabel.setTypeface(Typeface.DEFAULT_BOLD); addLabel.setSingleLine();
      FrameLayout.LayoutParams addLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
      addLp.setMarginEnd(dp(16) - page.getPaddingEnd());
      addLp.bottomMargin = dp(theme.floatingNav ? 12 : 16);
      panel.addView(add, addLp);
      add.setOnClickListener(v -> {
        if (reviewOldPlan()) return;
        addFood(scope, () -> { selected[0] = 0; filters.scrollTo(0, 0); refreshData[0].run(); });
      });
      add.addOnLayoutChangeListener((v, l, t, right, b, ol, ot, or, ob) ->
          body.setPadding(0, 0, 0, b - t + addLp.bottomMargin + dp(8)));
      redraw[0].run();
      if (!unknownRef[0].isEmpty()) label(body, "请对照原图补充食材：" + TextUtils.join("、", unknownRef[0]), Theme.BODY_SP, theme.warm);
      return;
    }
    body.setPadding(0, 0, 0, dp(theme.floatingNav ? 12 : 16));
    if (!unknownRef[0].isEmpty()) {
      LinearLayout warn = card(body);
      label(warn, "以下菜谱未识别出食材，请核对图片或手动补充：", Theme.BODY_SP, theme.warm);
      for (String name : unknownRef[0]) label(warn, "· " + name, Theme.BODY_SP, theme.muted);
    }
    longTip[0] = label(body, "长按食材查看来源或移除", 12, theme.muted);
    pad(longTip[0], 4, 8);
    redraw[0].run();
  }

  // ===== 今日菜单轻量口令分享 =====
  private static final String SHARE_PRE = "#FR1:";

  private static String extractShareToken(String raw) {
    if (raw == null) return "";
    int s = raw.indexOf(SHARE_PRE); if (s < 0) return "";
    int e = raw.indexOf('#', s + SHARE_PRE.length());
    return (e > s ? raw.substring(s + SHARE_PRE.length(), e) : raw.substring(s + SHARE_PRE.length())).trim();
  }

  private void shareMenuForScope(int scope, LinkedHashMap<String, String[]> all, Map<String, Recipe> recipes) {
    List<String> dishNames = new ArrayList<>();
    int[] meals = scope == MEAL_ALL ? new int[] {MEAL_LUNCH, MEAL_DINNER} : new int[] {scope};
    for (int meal : meals) {
      for (String key : selectedKeys(meal)) {
        String[] item = all.get(key);
        if (item == null) continue;
        String nm = item.length > 3 ? item[3] : item[0];
        if (scope == MEAL_ALL) nm = (meal == MEAL_LUNCH ? "午·" : "晚·") + nm;
        dishNames.add(nm);
      }
    }
    List<BuyItem> pending = new ArrayList<>();
    for (BuyItem bi : buildBuyItems(scope, all, recipes)) if (!bi.bought) pending.add(bi);
    if ((simple || dishNames.isEmpty()) && pending.isEmpty()) { say(simple ? "暂无待买食材" : "当前没有可分享的菜单或待买食材"); return; }
    Map<String, List<String>> sources = collectShoppingSources(scope, all, recipes, null);
    try {
      JSONArray arr = new JSONArray();
      for (BuyItem bi : pending) {
        String src = bi.manual ? bi.source : TextUtils.join("、", sources.getOrDefault(bi.name, Collections.emptyList()));
        arr.put(new JSONArray().put(bi.name).put(bi.showAmt).put(src).put(group(bi.name)));
      }
      byte[] raw = new JSONObject().put("d", new JSONArray(dishNames)).put("i", arr).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
      java.util.zip.Deflater def = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      try { def.setInput(raw); def.finish(); byte[] buf = new byte[512]; while (!def.finished()) out.write(buf, 0, def.deflate(buf)); }
      finally { def.end(); }
      String payload = android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
      String scopeTag = mealName(scope);
      String msg = "【家常菜谱·" + scopeTag + "买菜】" + (dishNames.isEmpty() ? "买菜清单" : TextUtils.join("、", dishNames))
          + "（共 " + pending.size() + " 项待买）\n复制整段打开「家常菜谱」买菜页导入：" + SHARE_PRE + payload + "#";
      ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText(scopeTag + "买菜口令", msg));
      theme.dialog(this).setTitle("已复制" + scopeTag + "买菜口令")
          .setMessage("包含 " + dishNames.size() + " 道菜、" + pending.size() + " 项待买食材（含分类与分菜来源），可直接粘贴到微信发给家人。")
          .setNegativeButton("知道了", null).setPositiveButton("直接转发", (d, w) -> startActivity(Intent.createChooser(
              new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg), "分享给家人买菜"))).show();
    } catch (Exception e) { say("生成口令失败"); }
  }

  private static JSONObject decodeShareToken(String token) {
    try {
      byte[] compressed = android.util.Base64.decode(token, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP);
      java.util.zip.Inflater inf = new java.util.zip.Inflater(); ByteArrayOutputStream out = new ByteArrayOutputStream();
      try { inf.setInput(compressed); byte[] buf = new byte[512]; int n; while (!inf.finished() && out.size() <= 65536 && (n = inf.inflate(buf)) > 0) out.write(buf, 0, n); }
      finally { inf.end(); }
      return new JSONObject(new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
    } catch (Exception e) { return null; }
  }

  private void openImportShareDialog() {
    try {
      ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
      ClipData clip = cm == null ? null : cm.getPrimaryClip();
      if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
        String token = extractShareToken(clip.getItemAt(0).getText().toString());
        if (!token.isEmpty()) { promptImportShare(token); return; }
      }
    } catch (RuntimeException ignored) {}
    LinearLayout form = box(null, false); pad(form, 18, 10);
    EditText edit = input(form, "粘贴家人发来的【家常菜谱·今日买菜】口令…", "", true); edit.setMinLines(3);
    theme.dialog(this).setTitle("导入家人买菜口令").setView(form).setNegativeButton("取消", null)
        .setPositiveButton("识别导入", (d, w) -> {
          String token = extractShareToken(edit.getText().toString());
          if (token.isEmpty()) say("未识别到有效的买菜口令"); else promptImportShare(token);
        }).show();
  }

  private void promptImportShare(String token) {
    JSONObject data = decodeShareToken(token);
    if (data == null) { say("买菜口令已损坏或格式不支持"); return; }
    JSONArray dArr = data.optJSONArray("d"), iArr = data.optJSONArray("i");
    List<String> dishes = new ArrayList<>();
    if (dArr != null) for (int i = 0; i < dArr.length(); i++) { String s = dArr.optString(i).trim(); if (!s.isEmpty()) dishes.add(s); }
    List<String[]> incoming = new ArrayList<>();
    if (iArr != null) for (int i = 0; i < iArr.length(); i++) {
      JSONArray row = iArr.optJSONArray(i); if (row == null || row.length() < 2) continue;
      String name = row.optString(0).replace('=', ' ').replace('\n', ' ').trim();
      String amt = row.optString(1).replace('\t', ' ').replace('\n', ' ').trim();
      String src = row.optString(2).replace('\t', ' ').replace('\n', ' ').trim();
      if (!name.isEmpty()) incoming.add(new String[]{name, amt, src.isEmpty() ? "家人分享" : "来自：" + src});
    }
    if (incoming.isEmpty()) { say("口令中没有待买食材"); return; }
    String summary = (dishes.isEmpty() ? "" : "菜品：" + TextUtils.join("、", dishes) + "\n") + "共 " + incoming.size() + " 项待买食材（保留分类与分菜来源）。";
    int targetMeal = buyScope == MEAL_LUNCH ? MEAL_LUNCH : MEAL_DINNER;
    summary += "\n将导入到「" + mealName(targetMeal) + "」清单。";
    boolean hasExisting = anyPicked() || hasManualItems();
    if (simple && !stalePlanDate.isEmpty()) summary += "\n合并时会将 " + stalePlanDate + " 的菜单清单沿用到今天。";
    AlertDialog.Builder b = theme.dialog(this).setTitle("识别到家人买菜清单").setMessage(summary).setNegativeButton("取消", null)
        .setPositiveButton(hasExisting ? "合并导入" : "导入清单", (d, w) -> applyImportedShare(targetMeal, dishes, incoming, false));
    if (hasExisting) b.setNeutralButton("覆盖" + (buyScope == MEAL_ALL ? "今日" : mealName(targetMeal)), (d, w) -> applyImportedShare(targetMeal, dishes, incoming, true));
    b.show();
  }

  private void applyImportedShare(int targetMeal, List<String> dishes, List<String[]> incoming, boolean replace) {
    loadPlan();
    if (replace) {
      if (buyScope == MEAL_ALL) {
        clearPlan(() -> {});
      } else {
        clearMealPlan(targetMeal, () -> {});
      }
    }
    List<String[]> cur = loadManualRows(targetMeal);
    Set<String> seen = new HashSet<>();
    for (String[] it : mealShoppingRows(choices(), recipesById(), targetMeal)) seen.add(itemKey(it));
    int added = 0;
    for (String[] it : incoming) {
      String k = itemKey(it);
      if (seen.add(k)) { cur.add(it); added++; }
      mealChecked[targetMeal].remove(k);
      mealCheckedAmounts[targetMeal].remove(k);
    }
    saveManualRows(targetMeal, cur);
    if (!dishes.isEmpty()) buyPrefs().edit().putString("shared_title", TextUtils.join("、", dishes)).apply();
    savePlan(); say("已导入 " + added + " 项待买食材到" + mealName(targetMeal)); shoppingPage(buyScope);
  }
}
