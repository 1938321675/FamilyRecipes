package cn.family.cookbook;

import android.os.Handler;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** 菜谱库异步全量加载、单条增量刷新与版本化元数据缓存。 */
final class RecipeStore {
  final File root;
  final List<Recipe> list = new ArrayList<>();
  final Map<String, Recipe> byId = new HashMap<>();
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final List<Runnable> waiters = new ArrayList<>();
  private final Map<String, Integer> estMins = new HashMap<>();
  private final Map<String, Set<String>> foodSet = new HashMap<>();
  private final Map<String, Long> estVer = new HashMap<>(), foodVer = new HashMap<>();
  volatile boolean loaded, dirty = true;
  private boolean loading;
  private int generation;

  RecipeStore(File root) { this.root = root; }
  boolean isReady() { return loaded && !dirty; }
  void shutdown() { io.shutdownNow(); }
  void markFullReload() { dirty = true; generation++; estMins.clear(); estVer.clear(); foodSet.clear(); foodVer.clear(); }

  private static List<Recipe> scanDisk(File dir) {
    List<Recipe> fresh = new ArrayList<>();
    File[] dirs = dir.listFiles();
    if (dirs != null) for (File f : dirs) if (f.isDirectory()) {
      Recipe r = new Recipe(f);
      try { r.load(); fresh.add(r); } catch (Exception ignored) {}
    }
    fresh.sort((a, b) -> Long.compare(b.data().getBaseFile().lastModified(), a.data().getBaseFile().lastModified()));
    return fresh;
  }

  private void applyFull(List<Recipe> fresh, List<Recipe> targetBook) {
    list.clear(); list.addAll(fresh);
    byId.clear(); for (Recipe r : list) byId.put(r.dir.getName(), r);
    targetBook.clear(); targetBook.addAll(list);
    loaded = true; dirty = false;
  }

  void loadAsync(Handler ui, List<Recipe> targetBook, Runnable onReady) {
    if (isReady()) { if (onReady != null) onReady.run(); return; }
    if (onReady != null) waiters.add(onReady);
    if (loading || io.isShutdown()) return;
    loading = true; final int gen = generation;
    try {
      io.execute(() -> {
        List<Recipe> fresh = scanDisk(root);
        ui.post(() -> {
          loading = false;
          if (gen != generation) { loadAsync(ui, targetBook, null); return; }
          applyFull(fresh, targetBook);
          List<Runnable> cbs = new ArrayList<>(waiters); waiters.clear();
          for (Runnable cb : cbs) cb.run();
        });
      });
    } catch (RejectedExecutionException ignored) { loading = false; }
  }

  void loadSyncIfNeeded(List<Recipe> targetBook) { if (!isReady()) applyFull(scanDisk(root), targetBook); }

  private void syncAndInvalidate(String id, List<Recipe> targetBook) {
    if (targetBook != null) { targetBook.clear(); targetBook.addAll(list); }
    String pre = id + "#";
    estMins.keySet().removeIf(k -> k.equals(id) || k.startsWith(pre));
    estVer.keySet().removeIf(k -> k.equals(id) || k.startsWith(pre));
    foodSet.keySet().removeIf(k -> k.equals(id) || k.startsWith(pre));
    foodVer.keySet().removeIf(k -> k.equals(id) || k.startsWith(pre));
  }

  void upsert(Recipe r, List<Recipe> targetBook) {
    if (r == null) return;
    String id = r.dir.getName();
    list.removeIf(old -> id.equals(old.dir.getName())); list.add(0, r); byId.put(id, r);
    syncAndInvalidate(id, targetBook);
  }

  void remove(String id, List<Recipe> targetBook) {
    if (id == null) return;
    list.removeIf(old -> id.equals(old.dir.getName())); byId.remove(id);
    syncAndInvalidate(id, targetBook);
  }

  int estMins(Recipe r, String[] dish) {
    String k = dish == null ? r.dir.getName() : dish[3];
    if (Long.valueOf(r.version).equals(estVer.get(k)) && estMins.containsKey(k)) return estMins.get(k);
    int mins = dish == null ? CookPlan.estimateDishMinutes(r.name(), r.text, r.photoText()) : CookPlan.estimateDishMinutes(dish[0], dish[1], "");
    estMins.put(k, mins); estVer.put(k, r.version);
    return mins;
  }

  Set<String> ingredients(Recipe r, String[] dish) {
    String k = dish == null ? r.dir.getName() : dish[3];
    if (Long.valueOf(r.version).equals(foodVer.get(k)) && foodSet.containsKey(k)) return foodSet.get(k);
    LinkedHashSet<String> out = new LinkedHashSet<>();
    List<String[]> manual = r.foods.get(dish == null ? "" : dish[4]);
    if (manual != null) for (String[] row : manual) {
      String n = Shopping.canonicalName(row[1] == null ? "" : row[1].trim());
      if (!n.isEmpty() && !Shopping.seasoning(n)) out.add(n);
    } else for (String[] it : Shopping.build(Collections.singletonList(dish == null ? (r.text + "\n" + r.photoText()) : dish[1]))) {
      String n = Shopping.canonicalName(it[0]);
      if (!n.isEmpty() && !Shopping.seasoning(n)) out.add(n);
    }
    Set<String> res = Collections.unmodifiableSet(out);
    foodSet.put(k, res); foodVer.put(k, r.version);
    return res;
  }
}
