package cn.family.cookbook;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** 离线回归验收：基于脱敏的 27 份真实菜谱校验 7 类核心能力。 */
public class RegressionCheck {
  static int passed = 0, failed = 0;

  static final class Rec {
    int idx;
    String title, alias, text, photoText;
    boolean video;
    List<String> images = new ArrayList<>();
    Map<String, String> readings = new LinkedHashMap<>();

    String name() { return alias.isEmpty() ? title : alias; }
  }
  static final String[] BANNED = {
      "黑膜", "血水", "血块", "水份", "水分", "热油", "凉水", "温水", "冷水", "沸水",
      "白筋膜", "白膜", "筋膜", "虾线", "虾须", "虾脚", "葱白", "小火", "大火", "中小火",
      "中火", "微沸", "六成热", "七成热", "八成热", "调味", "料汁", "汤汁", "酱汁", "蛋花",
      "油温", "锅边", "锅里", "砂锅", "分钟", "小时", "点赞", "收藏", "关注", "出锅",
      "备用", "抓匀", "拌匀", "面糊", "生肉", "撇去浮沫", "浮沫", "开水", "热水", "猪油渣"
  };
  static String unesc(String s) {
    StringBuilder sb = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < s.length()) {
        char n = s.charAt(++i);
        sb.append(n == 'n' ? '\n' : n == 't' ? '\t' : n == 'p' ? '|' : n);
      } else sb.append(c);
    }
    return sb.toString();
  }
  static void check(boolean ok, String label, String detail) {
    if (ok) passed++;
    else { failed++; System.out.println("FAIL: " + label + (detail == null || detail.isEmpty() ? "" : " | " + detail)); }
  }
  static void eq(String actual, String expected, String label) {
    check(Objects.equals(actual, expected), label, "expected=[" + expected + "] actual=[" + actual + "]");
  }
  static int group(String food) {
    if (Shopping.seasoning(food)) return 3;
    if (food.matches(".*(鱼|虾|蟹(?!味菇)|贝|蛤|蚝|鲍|海参|海带|紫菜|鱿|章鱼|海蜇|海鲜).*")) return 2;
    if (food.matches(".*(菜|瓜|茄|椒|小米辣|萝卜|土豆|番薯|红薯|豆角|豌豆|毛豆|荷兰豆|四季豆|豇豆|扁豆|芹|笋|菇|菌|木耳|银耳|葱|姜|蒜|藕|山药|玉米|西红柿|番茄|芋|豆芽|西兰花|香椿|秋葵|茭白|芥兰|芥蓝|韭黄|茼蒿|茴香|莴苣|西葫芦|马蹄|荸荠).*")) return 1;
    if (food.matches(".*(肉|鸡|鸭|鹅|鸽|牛(?!奶)|羊|猪|蛋(?!白粉)|排骨|里脊|五花|腊肠|火腿|培根|香肠|肥肠|大骨).*")) return 0;
    return 4;
  }
  static Map<String, String> toMap(List<String[]> items) {
    Map<String, String> m = new LinkedHashMap<>();
    for (String[] it : items) m.put(it[0], it[1]);
    return m;
  }
  static List<String> pagesOf(Rec r) {
    List<String> pages = new ArrayList<>();
    for (String img : r.images) {
      String v = r.readings.get(img);
      if (v != null && !v.trim().isEmpty()) pages.add(v);
    }
    return pages;
  }
  static List<String[]> dishesOf(Rec r) {
    List<String[]> ds = Import.dishes(r.title, r.text);
    if (ds.isEmpty() && !r.video && r.images.size() >= 3) ds = Import.photoDishes(r.title, r.text, r.images, r.readings);
    return ds;
  }
  static List<String[]> shopOf(Rec r) {
    List<String[]> ds = dishesOf(r);
    if (!ds.isEmpty()) {
      List<String> parts = new ArrayList<>();
      for (String[] d : ds) parts.add(d[1]);
      return Shopping.build(parts);
    }
    List<String[]> body = Shopping.build(Collections.singletonList(r.text));
    if (!body.isEmpty()) return body;
    List<String> pages = pagesOf(r);
    return pages.isEmpty() ? body : Shopping.build(Collections.singletonList(String.join("\n", pages)));
  }
  static boolean containsAll(String hay, String[] terms) {
    String lower = hay.toLowerCase(Locale.ROOT);
    for (String t : terms) if (!lower.contains(t)) return false;
    return true;
  }

  static List<Rec> load(Path path) throws Exception {
    List<Rec> list = new ArrayList<>();
    for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
      if (line.trim().isEmpty()) continue;
      String[] c = line.split("\t", -1);
      Rec r = new Rec();
      r.idx = Integer.parseInt(c[0]);
      r.title = unesc(c[1]);
      r.alias = unesc(c[2]);
      r.video = Boolean.parseBoolean(c[3]);
      int n = Integer.parseInt(c[4]);
      for (int i = 0; i < n; i++) r.images.add("img" + i);
      r.text = unesc(c[5]);
      if (c.length > 6 && !c[6].isEmpty()) {
        for (String part : c[6].split("\\|", -1)) {
          int sep = part.indexOf(':');
          if (sep > 0) r.readings.put("img" + part.substring(0, sep), unesc(part.substring(sep + 1)));
        }
      }
      r.photoText = String.join("\n", pagesOf(r));
      list.add(r);
    }
    return list;
  }

  static void assertHas(Map<String, String> m, String label, String... kvs) {
    for (int i = 0; i < kvs.length; i += 2) {
      eq(m.get(kvs[i]), kvs[i + 1], label + " 食材[" + kvs[i] + "]");
    }
  }

  static void checkShopping(Map<Integer, Rec> byId) {
    Set<String> banned = new HashSet<>(Arrays.asList(BANNED));
    for (Rec r : byId.values()) {
      for (String[] it : shopOf(r)) {
        check(!banned.contains(it[0]), "#" + r.idx + " 垃圾词零命中", it[0]);
      }
    }
    assertHas(toMap(shopOf(byId.get(1))), "#01", "土豆", "250克", "鲜虾仁", "150克", "鸡蛋", "1个", "玉米淀粉", "25克");
    assertHas(toMap(shopOf(byId.get(3))), "#03", "牛肉", "200克", "芥兰", "300克", "蒜", "3瓣", "沙茶酱", "1.5勺", "鱼露", "0.5勺");
    assertHas(toMap(shopOf(byId.get(6))), "#06(readings)", "瘦肉", "适量", "生抽", "3勺", "大葱", "适量");
    assertHas(toMap(shopOf(byId.get(7))), "#07", "罗非鱼", "1条", "姜", "15克", "蒜", "12克", "葱", "20克", "生抽", "20毫升", "老抽", "3毫升");
    assertHas(toMap(shopOf(byId.get(9))), "#09", "酸菜", "适量", "黑鱼片", "适量", "金针菇", "适量", "花椒", "20-30粒");
    assertHas(toMap(shopOf(byId.get(10))), "#10", "牛肉", "适量", "腐竹", "适量", "番茄", "适量", "小米辣", "适量");
    Map<String, String> m11 = toMap(shopOf(byId.get(11)));
    assertHas(m11, "#11(readings)", "娃娃菜", "200克", "蟹味菇", "100克", "排骨", "300克", "玉米", "1根");
    assertHas(toMap(shopOf(byId.get(12))), "#12", "鸡腿肉", "适量", "土豆", "2个", "青椒", "1个", "生抽", "2勺", "豆瓣酱", "1勺");
    assertHas(toMap(shopOf(byId.get(13))), "#13", "大虾", "适量", "小米椒", "适量", "番茄酱", "适量");
    assertHas(toMap(shopOf(byId.get(15))), "#15", "排骨", "适量", "玉米淀粉", "适量", "洋葱", "适量", "红椒", "适量");
    assertHas(toMap(shopOf(byId.get(18))), "#18", "菜心", "适量", "生抽", "2勺", "蚝油", "0.5勺", "白糖", "1.5勺");
    assertHas(toMap(shopOf(byId.get(19))), "#19", "苦瓜", "1根", "鸡蛋", "5个", "松茸调味料", "适量");
    assertHas(toMap(shopOf(byId.get(20))), "#20", "包菜", "适量", "陈醋", "1勺", "白糖", "0.5勺");
    assertHas(toMap(shopOf(byId.get(22))), "#22(readings)", "猪蹄", "适量", "八角", "适量", "冰糖", "适量");
    eq(toMap(shopOf(byId.get(24))).get("鱿鱼"), "2150克", "#24 鱿鱼汇总");
    assertHas(toMap(shopOf(byId.get(25))), "#25", "小龙虾", "2斤", "啤酒", "1罐", "豆瓣酱", "2勺");
    assertHas(toMap(shopOf(byId.get(26))), "#26", "鸽子", "适量", "党参", "适量", "黄芪", "适量", "枸杞", "适量", "盐", "1勺");

    Map<String, String> merged = toMap(Shopping.build(Arrays.asList(
        "食材：\n葱段2根\n姜片3片\n蒜末3瓣\n土豆块2个\n青椒块1个\n老豆腐200克\n嫩豆腐100克\n白糖1勺\n冰糖2颗\n鸡腿肉300克\n鸡翅中200克\n鲜虾仁100克\n大虾200克\n大葱段1根\n鱿鱼条200克",
        "食材：\n葱花适量\n小葱适量\n姜末适量\n蒜片2瓣\n土豆片1个\n青椒丝1个\n鱿鱼圈100克",
        "食材：\n鱿鱼丁50克",
        "食材：\n鱿鱼150克"
    )));
    assertHas(merged, "跨菜切配合并", "葱", "2根", "姜", "3片", "蒜", "5瓣", "土豆", "3个", "青椒", "2个", "鱿鱼", "500克");
    for (String k : new String[]{"老豆腐", "嫩豆腐", "白糖", "冰糖", "鸡腿肉", "鸡翅", "鲜虾仁", "大虾", "大葱"}) {
      check(merged.containsKey(k), "品种不误并[" + k + "]", merged.keySet().toString());
    }
    check(group("小米辣") == 1 && group("蟹味菇") == 1, "分类: 小米辣/蟹味菇→蔬菜", "");
    check(group("鸽子") == 0, "分类: 鸽子→肉蛋", "");
    check(group("松茸调味料") == 3, "分类: 松茸调味料→调料", "");
  }

  static void checkNamesAndTypes(Map<Integer, Rec> byId) {
    Object[][] names = {
        {6, "葱爆肉丝"}, {10, "腐竹牛肉煲"}, {18, "白灼菜心"}, {14, "蒜蓉粉丝虾"},
        {7, "红烧罗非鱼"}, {20, "手撕包菜"}, {25, "小龙虾"}, {9, "酸菜鱼"}
    };
    for (Object[] n : names) {
      Rec r = byId.get((Integer) n[0]);
      eq(Import.shortName(r.title, r.text), (String) n[1], "菜名 #" + r.idx);
    }
    Object[][] types = {{18, "凉菜"}, {9, "烧炖"}, {11, "汤"}, {24, "其他"}, {27, "其他"}};
    for (Object[] t : types) {
      Rec r = byId.get((Integer) t[0]);
      String disp = r.alias.isEmpty() ? Import.shortName(r.title, r.text) : r.alias;
      eq(Import.type(disp, r.text), (String) t[1], "分类 #" + r.idx);
    }
  }

  static Map<String, String> adjShop(Rec r) {
    Import.Detail d = Import.detail(r.title, r.text, pagesOf(r));
    d.adjust(new int[]{2, 4});
    return toMap(Shopping.build(Collections.singletonList(d.actions()), Collections.singletonMap(0, d.foods)));
  }

  static void checkDetails(Map<Integer, Rec> byId) {
    for (int id : new int[]{1, 5, 7, 8, 10, 12, 13, 14, 17, 18, 19, 22, 25, 26}) {
      Rec r = byId.get(id);
      Import.Detail d = Import.detail(r.title, r.text, pagesOf(r));
      check(!d.empty() && !d.foods.isEmpty() && !d.steps.isEmpty(), "详情非空 #" + id,
          "foods=" + d.foods.size() + " steps=" + d.steps.size());
    }
    check(Import.detail(byId.get(16).title, byId.get(16).text, pagesOf(byId.get(16))).empty(), "#16 详情为空", "");
    eq(adjShop(byId.get(7)).get("罗非鱼"), "2条", "#07 2→4 不翻4倍");
    Map<String, String> adj12 = adjShop(byId.get(12));
    eq(adj12.get("青椒"), "2个", "#12 青椒2→4");
    check(!adj12.containsKey("食盐") && adj12.containsKey("盐"), "#12 无食盐重复", adj12.keySet().toString());
    Map<String, String> adj17 = adjShop(byId.get(17));
    check(adj17.size() == 9, "#17 调人数保留9项", "size=" + adj17.size() + " " + adj17);
    for (String k : new String[]{"生抽", "老抽", "蚝油", "白糖", "淀粉"}) {
      check(adj17.containsKey(k), "#17 保留酱汁[" + k + "]", adj17.keySet().toString());
    }
    List<String[]> d24 = dishesOf(byId.get(24));
    check(d24.size() == 12, "#24 文本合集12道", "size=" + d24.size());
    String last24 = d24.get(11)[1];
    check(!last24.contains("小贴士") && !last24.contains("喜欢") && !last24.contains("收藏") && !last24.contains("关注"),
        "#24-12 不串末尾提示", last24);
    check(dishesOf(byId.get(27)).size() == 9, "#27 文本合集9道", "");
  }

  static void checkCookPlan(Map<Integer, Rec> byId) {
    for (Rec r : byId.values()) {
      for (CookPlan.Step st : CookPlan.parse(r.name(), r.text, r.photoText)) {
        check(!st.text.contains("最，放"), "#" + r.idx + " 无截字[最，放]", st.text);
      }
    }
    Rec r12 = byId.get(12);
    List<CookPlan.Step> s12 = CookPlan.parse(r12.name(), r12.text, r12.photoText);
    check(CookPlan.totalMinutes(s12) <= 45, "#12 ≤45min", "actual=" + CookPlan.totalMinutes(s12));
    for (CookPlan.Step st : s12) check(!st.text.contains("让两种食材"), "#12 无小技巧假炖煮", st.text);
    Rec r5 = byId.get(5), r15 = byId.get(15), r18 = byId.get(18), r17 = byId.get(17), r10 = byId.get(10);
    check(CookPlan.totalMinutes(CookPlan.parse(r5.name(), r5.text, r5.photoText)) <= 26, "#05 ≤26min", "");
    check(CookPlan.totalMinutes(CookPlan.parse(r15.name(), r15.text, r15.photoText)) <= 45, "#15 ≤45min", "");
    boolean has60 = false;
    for (CookPlan.Step st : CookPlan.parse(r18.name(), r18.text, r18.photoText)) {
      if (st.text.contains("1min") && st.seconds == 60) has60 = true;
    }
    check(has60, "#18 识别 1min→60s", "");
    List<CookPlan.Step> s17 = CookPlan.parse(r17.name(), r17.text, r17.photoText);
    String join17 = "";
    for (CookPlan.Step st : s17) join17 += st.text + "|";
    check(s17.size() == 6 && join17.contains("淀粉") && join17.contains("鸡蛋液"), "#17 6步含裹粉裹蛋液", join17);
    for (CookPlan.Step st : CookPlan.parse(r10.name(), r10.text, r10.photoText)) {
      check(!st.text.contains("生肉"), "#10 正文优先无生肉", st.text);
    }
  }

  static void checkVideoClean(Map<Integer, Rec> byId) {
    List<Integer> changed = new ArrayList<>();
    for (Rec r : byId.values()) {
      String norm = r.text.replace("\r\n", "\n").replace("\r", "\n");
      int[] stats = new int[2];
      String c = VideoFrames.cleanBody(norm, stats);
      check(c.equals(VideoFrames.cleanBody(norm)), "#" + r.idx + " cleanBody重载一致", "");
      if (!c.equals(norm)) changed.add(r.idx);
    }
    check(changed.equals(Arrays.asList(4, 10)), "cleanBody 仅 #04/#10 变动", changed.toString());
    String cap = VideoFrames.captions("胡板粉适量\n两久生抽\n一义食用油\n水者开后\n盖盖中火烂3分钟\n盖盖中火灿3分钟");
    check(cap.contains("胡椒粉") && cap.contains("生抽") && cap.contains("食用油") && cap.contains("煮开"), "字幕 OCR 纠偏", cap);
    String guard = "1. 加入生抽翻炒均匀\n2. 加入老抽翻炒均匀\n鸡肉先炖15分钟\n鸡肉先炖20分钟\n- 土豆2个\n- 鸡蛋3个";
    eq(VideoFrames.cleanBody(guard), guard, "cleanBody 保留数字与列表行");
  }

  static void checkMultiSearch(Map<Integer, Rec> byId) {
    String[][] cases = {
        {"土豆 鸡腿", "12"}, {"牛肉 腐竹", "10"}, {"豆腐 鸡蛋", "11", "27"}, {"蒜 虾", "13", "14"}, {"排骨 玉米", "11"}
    };
    for (String[] tc : cases) {
      String[] terms = tc[0].toLowerCase(Locale.ROOT).split("[\\s，,、+＋]+");
      Set<Integer> hits = new TreeSet<>();
      for (Rec r : byId.values()) {
        List<String[]> ds = dishesOf(r);
        String type = ds.isEmpty() ? Import.type(r.name(), r.text) : "";
        String meta = r.name() + " " + r.title + " " + type;
        boolean hit = containsAll(meta + " " + r.text + " " + r.photoText, terms);
        for (String[] d : ds) if (containsAll(d[0] + " " + d[1] + " " + Import.type(d[0], d[1]), terms)) hit = true;
        if (hit) hits.add(r.idx);
      }
      for (int i = 1; i < tc.length; i++) {
        check(hits.contains(Integer.parseInt(tc[i])), "反查[" + tc[0] + "] 命中 #" + tc[i], hits.toString());
      }
    }
  }

  public static void main(String[] args) throws Exception {
    List<Rec> recs = load(Paths.get(args[0]));
    check(recs.size() == 27, "样本数量=27", "actual=" + recs.size());
    Map<Integer, Rec> byId = new TreeMap<>();
    for (Rec r : recs) byId.put(r.idx, r);
    checkShopping(byId);
    checkNamesAndTypes(byId);
    checkDetails(byId);
    checkCookPlan(byId);
    checkVideoClean(byId);
    checkMultiSearch(byId);
    checkAutoMenuAndFormat(byId);
    checkParsePlainText(byId);
    checkTagsAndQuickDish(byId);
    checkBackupRemind();
    System.out.printf("REGRESSION RESULT: PASS=%d FAIL=%d%n", passed, failed);
    if (failed > 0) System.exit(1);
  }

  static void checkAutoMenuAndFormat(Map<Integer, Rec> byId) {
    check(CookPlan.autoMenu(null, 0, new Random(1)).isEmpty(), "autoMenu null候选", "");
    check(CookPlan.autoMenu(Collections.emptyList(), 1, new Random(1)).isEmpty(), "autoMenu 空库", "");
    List<String[]> small = Collections.singletonList(new String[] {"a", "小炒", "0", "10"});
    check(CookPlan.autoMenu(small, 1, new Random(1)).equals(Collections.singletonList("a")), "autoMenu 1道小库", "");
    List<String[]> two = Arrays.asList(new String[] {"a", "小炒", "0", "10"}, new String[] {"b", "汤", "0", "20"});
    check(CookPlan.autoMenu(two, 0, new Random(1)).size() == 2, "autoMenu 2道不超限", "");
    List<String[]> cands = Arrays.asList(
        new String[] {"s_old", "烧炖", "1", "40"}, new String[] {"s_new", "烧炖", "0", "45"},
        new String[] {"c_old", "小炒", "1", "10"}, new String[] {"c_new1", "小炒", "0", "12"},
        new String[] {"c_new2", "凉菜", "0", "8"}, new String[] {"c_slow", "小炒", "0", "35"},
        new String[] {"t_old", "汤", "1", "30"}, new String[] {"t_new", "汤", "0", "15"},
        new String[] {"m_fast", "主食", "0", "9"}
    );
    List<String> m0 = CookPlan.autoMenu(cands, 0, new Random(42));
    check(m0.size() == 3 && new HashSet<>(m0).size() == 3, "autoMenu 两菜一汤3道去重", m0.toString());
    check(m0.contains("s_new") && m0.contains("t_new") && !m0.contains("c_old"), "autoMenu 避开近期做过", m0.toString());
    List<String> m1 = CookPlan.autoMenu(cands, 1, new Random(42));
    check(m1.size() == 4 && new HashSet<>(m1).size() == 4, "autoMenu 三菜一汤4道去重", m1.toString());
    check(m1.contains("s_new") && m1.contains("t_new") && !m1.contains("c_old"), "autoMenu 三菜避开近期", m1.toString());
    List<String> m2 = CookPlan.autoMenu(cands, 2, new Random(42));
    check(m2.size() == 2 && new HashSet<>(m2).size() == 2 && !m2.contains("c_slow") && m2.contains("t_new"),
        "autoMenu 快手一人食偏好短耗时", m2.toString());
    Rec r12 = byId.get(12);
    Import.Detail d12 = Import.detail(r12.name(), r12.text, pagesOf(r12));
    String fmt = Import.formatRecipeText(r12.name(), d12, r12.text, "少放盐更香");
    check(fmt.startsWith("【" + r12.name() + "】") && fmt.contains("食材：") && fmt.contains("做法：")
        && fmt.contains("我的复盘：\n少放盐更香"), "formatRecipeText 结构化+复盘", fmt);
    String fmtFb = Import.formatRecipeText("简易煎蛋", new Import.Detail(), "锅热倒油\n\n打蛋煎熟", "下次加葱花");
    check(fmtFb.contains("【简易煎蛋】") && fmtFb.contains("锅热倒油\n打蛋煎熟")
        && fmtFb.contains("我的复盘：\n下次加葱花"), "formatRecipeText 空详情回退", fmtFb);
    String fmtNull = Import.formatRecipeText(null, null, null, null);
    eq(fmtNull, "【】", "formatRecipeText 全null安全");
  }

  static void checkParsePlainText(Map<Integer, Rec> byId) {
    Import.ParsedText empty = Import.parsePlainText("");
    check(empty.title.isEmpty() && "其他".equals(empty.category) && empty.foodCount == 0 && empty.stepCount == 0,
        "parsePlainText 空文本", empty.title + "/" + empty.category);
    Import.ParsedText nul = Import.parsePlainText("   \r\n  ");
    check(nul.title.isEmpty() && nul.text.isEmpty() && nul.foodCount == 0 && nul.stepCount == 0,
        "parsePlainText 纯空白", "");
    String wechat = "蒜蓉西兰花\n食材：\n西兰花 1颗\n蒜 4瓣\n生抽 1勺\n做法：\n1. 西兰花切小朵焯水1分钟捞出。\n2. 蒜末炒香倒入西兰花和生抽翻炒出锅。\n#家常菜[话题]# #减脂餐";
    Import.ParsedText pw = Import.parsePlainText(wechat);
    check("蒜蓉西兰花".equals(pw.title) && pw.foodCount >= 3 && pw.stepCount >= 2
        && !pw.text.contains("#家常菜") && !pw.text.contains("[话题]"),
        "parsePlainText 公众号结构化去标签", pw.title + " f=" + pw.foodCount + " s=" + pw.stepCount);
    Import.ParsedText stepsOnly = Import.parsePlainText("1. 热锅凉油下蛋液炒散。\n2. 倒入切块的西红柿翻炒2分钟加盐出锅。");
    check(stepsOnly.stepCount >= 2 && !stepsOnly.text.isEmpty(), "parsePlainText 纯步骤", "s=" + stepsOnly.stepCount);
    Rec r24 = byId.get(24), r27 = byId.get(27);
    Import.ParsedText p24 = Import.parsePlainText(r24.text), p27 = Import.parsePlainText(r27.text);
    check(!p24.text.isEmpty() && !p27.text.isEmpty(), "parsePlainText 合集文案非空", "");
    for (Rec r : byId.values()) {
      Import.ParsedText p = Import.parsePlainText(r.text);
      check(p != null && p.foodCount >= 0 && p.stepCount >= 0 && p.category != null && !p.category.isEmpty(),
          "parsePlainText 样本 #" + r.idx, "");
      if (!r.text.trim().isEmpty()) check(!p.text.isEmpty(), "parsePlainText 非空正文 #" + r.idx, "");
    }
  }

  static void checkTagsAndQuickDish(Map<Integer, Rec> byId) {
    check(Recipe.splitTags(null).isEmpty() && Recipe.splitTags("").isEmpty()
        && Recipe.splitTags(" ,，、;；#＃ ").isEmpty(), "splitTags 空与纯分隔符", "");
    List<String> tags = Recipe.splitTags("#快手，下饭, 减脂、快手;夜宵；#减脂 ＃周末");
    check(tags.equals(Arrays.asList("快手", "下饭", "减脂", "夜宵", "周末")), "splitTags 多分隔符去重保序", tags.toString());
    check(CookPlan.estimateDishMinutes("空菜", "", "") == 0, "estimateDishMinutes 无步骤=0", "");
    check(!CookPlan.isQuickDish(0) && !CookPlan.isQuickDish(-1) && CookPlan.isQuickDish(1)
        && CookPlan.isQuickDish(15) && !CookPlan.isQuickDish(16), "isQuickDish 边界", "");
    int qm = CookPlan.estimateDishMinutes("快手拌黄瓜", "1. 黄瓜拍碎切段。\n2. 加蒜末、生抽、香醋拌匀即可。", "");
    check(CookPlan.isQuickDish(qm), "快手菜预计1..15分", "actual=" + qm);
    Rec r12 = byId.get(12), r15 = byId.get(15);
    int m12 = CookPlan.estimateDishMinutes(r12.name(), r12.text, r12.photoText);
    int m15 = CookPlan.estimateDishMinutes(r15.name(), r15.text, r15.photoText);
    check(m12 > 15 && !CookPlan.isQuickDish(m12), "#12 长耗时非快手", "actual=" + m12);
    check(m15 > 15 && !CookPlan.isQuickDish(m15), "#15 长耗时非快手", "actual=" + m15);
  }

  static void checkBackupRemind() {
    long day = 86400000L, now = 100L * day;
    check(!Backup.shouldRemindBackup(0, 0, 0, 0, now), "提醒: 0道不提醒", "");
    check(!Backup.shouldRemindBackup(4, 0, 0, 0, now), "提醒: 4道不提醒", "");
    check(Backup.shouldRemindBackup(5, 0, 0, 0, now), "提醒: 5道从未备份提醒", "");
    check(!Backup.shouldRemindBackup(5, now - 13 * day, 5, 0, now), "提醒: 13天不提醒", "");
    check(Backup.shouldRemindBackup(5, now - 14 * day, 5, 0, now), "提醒: 14天整提醒", "");
    check(!Backup.shouldRemindBackup(9, now - day, 5, 0, now), "提醒: 新增4道不提醒", "");
    check(Backup.shouldRemindBackup(10, now - day, 5, 0, now), "提醒: 新增5道提醒", "");
    check(!Backup.shouldRemindBackup(10, 0, 0, now + 1000, now), "提醒: 从未备份静默期不提醒", "");
    check(!Backup.shouldRemindBackup(10, now - 20 * day, 5, now + 1, now), "提醒: 超期静默期不提醒", "");
    check(Backup.shouldRemindBackup(10, now - 20 * day, 5, now, now), "提醒: 静默期刚好到期提醒", "");
    check(Backup.shouldRemindBackup(10, now - 20 * day, 5, now - 1, now), "提醒: 静默期已过提醒", "");
    eq(Backup.backupStatusText(0, 0, now), "尚未备份过", "备份文案: 从未备份");
    eq(Backup.backupStatusText(now, 12, now), "上次备份：今天（共 12 道）", "备份文案: 今天");
    eq(Backup.backupStatusText(now - (day - 1000), 12, now), "上次备份：今天（共 12 道）", "备份文案: 不足24h今天");
    eq(Backup.backupStatusText(now + day, 12, now), "上次备份：今天（共 12 道）", "备份文案: 时钟回拨今天");
    eq(Backup.backupStatusText(now - day, 8, now), "上次备份：1 天前（共 8 道）", "备份文案: 1天前");
    eq(Backup.backupStatusText(now - 14 * day, 20, now), "上次备份：14 天前（共 20 道）", "备份文案: 14天前");
  }
}
