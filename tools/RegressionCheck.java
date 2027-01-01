package cn.family.cookbook;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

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
    assertHas(toMap(shopOf(byId.get(25))), "#25", "小龙虾", "1000克", "啤酒", "1罐", "豆瓣酱", "2勺");
    assertHas(toMap(shopOf(byId.get(26))), "#26", "鸽子", "适量", "党参", "适量", "黄芪", "适量", "枸杞", "适量", "盐", "1勺");

    Map<String, String> merged = toMap(Shopping.build(Arrays.asList(
        "食材：\n葱段2根\n姜片3片\n蒜末3瓣\n土豆块2个\n青椒块1个\n老豆腐200克\n嫩豆腐100克\n白糖1勺\n冰糖2颗\n鸡腿肉300克\n鸡翅中200克\n鲜虾仁100克\n大虾200克\n大葱段1根\n鱿鱼条200克",
        "食材：\n葱花适量\n小葱适量\n姜末适量\n蒜片2瓣\n土豆片1个\n青椒丝1个\n鱿鱼圈100克",
        "食材：\n鱿鱼丁50克",
        "食材：\n鱿鱼150克"
    )));
    assertHas(merged, "跨菜切配合并", "葱", "2根", "姜", "3片", "蒜", "5瓣", "土豆", "3个", "青椒", "2个", "鱿鱼", "500克");
    Map<String, String> jinMerged = toMap(Shopping.build(Arrays.asList(
        "食材：\n五花肉1斤\n排骨1斤\n牛肉半斤\n鸡肉一斤半\n虾仁0.5kg",
        "食材：\n五花肉300克\n排骨5两\n牛肉250克\n鸡肉250克\n虾仁2两"
    )));
    assertHas(jinMerged, "质量单位斤换算合并", "五花肉", "800克", "排骨", "750克", "牛肉", "500克", "鸡肉", "1000克", "虾仁", "600克");
    check(Shopping.amountIncreased("300克", "500克") && Shopping.amountIncreased("1斤", "800克")
        && Shopping.amountIncreased("适量", "2根") && Shopping.amountIncreased("2个", "2个、200克")
        && Shopping.amountIncreased("10粒", "10粒、20-30粒"), "买菜需补买判断: 增量触发", "");
    check(!Shopping.amountIncreased("500克", "300克") && !Shopping.amountIncreased("1斤", "500克")
        && !Shopping.amountIncreased("2根", "适量") && !Shopping.amountIncreased("2个", "2个")
        && !Shopping.amountIncreased("", "200克"), "买菜需补买判断: 减量与等量不触发", "");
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
    String diffNum = "小火炖15分钟\n小火炖20分钟\n加盐3克翻炒均匀\n加盐5克翻炒均匀";
    eq(VideoFrames.captions(diffNum), diffNum, "collect 不同数字字幕不误合并");
    String sameNum = VideoFrames.captions("盖盖中火烂3分钟\n盖盖中火灿3分钟\n小火炖15分钟左右\n小火炖15分钟左有");
    String[] sameLines = sameNum.isEmpty() ? new String[0] : sameNum.split("\n");
    check(sameLines.length == 2 && sameNum.contains("3分钟") && sameNum.contains("15分钟"), "collect 同数字近似字幕正常去重", sameNum);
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
    if (args.length == 2 && "--validate-pkg".equals(args[0])) {
      FoodModel.validatePackage(new JSONObject(new String(Files.readAllBytes(Paths.get(args[1])), StandardCharsets.UTF_8)));
      System.out.println("PKG VALIDATE OK");
      return;
    }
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
    checkTips(recs);
    checkCookingOcrFix();
    checkFoodModelAndLearning(args.length > 1 ? Paths.get(args[1]) : null);
    checkCloudAndAuth();
    checkImportResilience();
    checkBuiltinSections();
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

  static void checkTips(List<Rec> all) throws Exception {
    for (Rec r : all) {
      check(!Import.looksLikeTip(r.title, r.text), "菜谱不误判技巧 #" + r.idx, r.title);
      check(!Import.looksLikeTip(r.title, r.text, pagesOf(r)), "菜谱含图不误判技巧 #" + r.idx, r.title);
    }

    String rawTitle = "做菜好吃的秘密，都在放调料的时机里 #做饭技巧[话题]# 存下链接，去【小红书】阅读全文~";
    String body = "做饭靠天赋还是技巧？\n#厨房干货[话题]# #做菜技巧#\n觉得有用记得点赞收藏关注我哦";
    List<String> imgs = new ArrayList<>();
    Map<String, String> readings = new LinkedHashMap<>();
    String[] pages = {
        "做菜好吃的秘密，都在放调料的时机里\n小 红 书",
        "1. 蚝油一要熟了放\n小红书",
        "2. 生抽——翻炒入味时沿着锅边淋",
        "3. 老抽—上色时早点放，翻炒均匀",
        "4. 料酒–下锅后沿锅边淋入去腥",
        "5. 醋: 出锅前沿着锅边淋更香\n小红书号：123456",
        "6. 盐一大部分菜品七八成熟时放",
        "8. 鸡精：关火前放入提鲜",
        "12. 葱：爆锅用葱白，出锅前撒葱花",
        "14. 姜一热油爆锅时放\n15. 蒜末：出锅前放激香\n① 油—热锅凉油不容易粘锅"
    };
    for (int i = 0; i < pages.length; i++) {
      String img = "photo-" + i + ".pic";
      imgs.add(img);
      readings.put(img, pages[i]);
    }
    List<String> photoList = new ArrayList<>(readings.values());
    check(Import.looksLikeTip(rawTitle, body), "技巧标题+正文识别为技巧", rawTitle);
    check(Import.looksLikeTip("放调料", "看看这些技巧", photoList), "简短正文+多条编号图识别为技巧", "");
    check(!Import.looksLikeTip("家常小炒", "食材：\n土豆 2个\n青椒 1个"), "含食材表不误判技巧", "");
    check(!Import.looksLikeTip("8道家常菜", "1. 土豆丝\n2. 番茄炒蛋"), "多菜合集不误判技巧", "");

    String tipTitle = Import.tipTitle(rawTitle, body);
    eq(tipTitle, "做菜好吃的秘密，都在放调料的时机里", "tipTitle 完整清理保留");
    eq(Import.tipType(tipTitle, String.join("\n", photoList)), "调味", "tipType 自动归类调味");

    List<String[]> ptsNoTitle = Import.tipPoints(body, imgs, readings);
    check(ptsNoTitle.size() == 12, "3参 tipPoints 兼容保留封面行", "size=" + ptsNoTitle.size());
    List<String[]> pts = Import.tipPoints(rawTitle, body, imgs, readings);
    // 传入 title 后过滤图0复述标题，保留图1..8各1条及图9的3条，共11条；无水印/导语/互动句。
    check(pts.size() == 11, "4参 tipPoints 过滤复述标题且漏号保留", "size=" + pts.size());
    for (String[] p : pts) {
      check(!p[1].contains("小红书") && !p[1].contains("点赞") && !p[1].contains("？"),
          "tipPoints 过滤水印与互动句", Arrays.toString(p));
      check(!(p[0].isEmpty() && p[1].equals(tipTitle)), "tipPoints 不保留纯复述标题", Arrays.toString(p));
    }
    eq(pts.get(0)[0], "蚝油", "OCR错识一拆分[蚝油] subject");
    eq(pts.get(0)[1], "要熟了放", "OCR错识一拆分[蚝油] detail");
    eq(pts.get(0)[2], "1", "OCR错识一拆分[蚝油] imageIdx");
    eq(pts.get(5)[0], "盐", "OCR错识一拆分[盐] subject");
    eq(pts.get(5)[1], "大部分菜品七八成熟时放", "OCR错识一拆分[盐] detail");
    eq(pts.get(5)[2], "6", "OCR错识一拆分[盐] imageIdx");
    eq(pts.get(6)[0], "鸡精", "断号保留[鸡精] subject");
    eq(pts.get(6)[2], "7", "断号保留[鸡精] imageIdx");
    eq(pts.get(8)[0], "姜", "OCR错识一拆分[姜] subject");
    eq(pts.get(8)[1], "热油爆锅时放", "OCR错识一拆分[姜] detail");
    eq(pts.get(8)[2], "9", "OCR错识一拆分[姜] imageIdx");
    eq(pts.get(10)[0], "油", "圆圈编号[① 油] subject");
    eq(pts.get(10)[2], "9", "圆圈编号[① 油] imageIdx");

    // 防止误切量词/正常含"一"语句
    List<String[]> safe = Import.tipPoints(
        "1. 放一勺盐调味\n2. 煮一会儿再捞出\n3. 统一放进保鲜袋", Collections.emptyList(), Collections.emptyMap());
    check(safe.size() == 3 && safe.get(0)[0].isEmpty() && safe.get(1)[0].isEmpty() && safe.get(2)[0].isEmpty(),
        "tipPoints 不误切含一正常语句", safe.size() + " / " + safe.get(0)[0]);

    // 5 大分类归类
    eq(Import.tipType("放调料时机大全", "盐和生抽什么时候放"), "调味", "分类: 调味");
    eq(Import.tipType("一周备菜与肉类去腥", "提前切好菜和腌肉"), "备菜", "分类: 备菜");
    eq(Import.tipType("铁锅开锅养锅与火候控制", "热锅凉油不粘锅"), "火候", "分类: 火候");
    eq(Import.tipType("绿叶菜保鲜方法", "冰箱冷藏能放一周不发黑"), "保鲜", "分类: 保鲜");
    eq(Import.tipType("厨房动线整理", "台面顺手更好做"), "其他", "分类: 其他");

    // Recipe 技巧对象行为（避免调用 Android stub AtomicFile/JSONObject）
    Recipe tipRec = new Recipe(new java.io.File("tip-demo"));
    tipRec.kind = "tip";
    tipRec.title = rawTitle;
    tipRec.text = body;
    tipRec.images.addAll(imgs);
    tipRec.readings.putAll(readings);
    check(tipRec.isTip(), "Recipe.isTip() == true", "");
    eq(tipRec.name(), "做菜好吃的秘密，都在放调料的时机里", "Recipe.name() 技巧完整标题");
    eq(tipRec.type(tipRec.name()), "调味", "Recipe.type() 技巧自动分类");
    check(tipRec.children().isEmpty(), "Recipe.children() 技巧不拆合集", "");
    check(tipRec.searchableTitle().contains("放调料的时机里"), "Recipe.searchableTitle() 技巧标题", tipRec.searchableTitle());
    tipRec.category = "保鲜";
    eq(tipRec.type(tipRec.name()), "保鲜", "Recipe.type() 技巧手动分类优先");
    tipRec.category = "";
    tipRec.manualTipPoints = new ArrayList<>();
    check(tipRec.tipPoints().isEmpty(), "Recipe.manualTipPoints 空列表表示已清空", "");
    tipRec.manualTipPoints = Collections.singletonList(new String[] {"盐", "出锅前放", "0"});
    List<String[]> manualCopy = tipRec.tipPoints();
    manualCopy.get(0)[0] = "改写";
    eq(tipRec.tipPoints().get(0)[0], "盐", "Recipe.tipPoints() 返回副本");
    tipRec.manualTipPoints = null;
    check(tipRec.tipPoints().size() == 11, "Recipe.manualTipPoints=null 回退自动提取并去重标题", "");

    // formatTipText
    String fmt = Import.formatTipText(tipTitle, "调味", Collections.singletonList(new String[] {"蚝油", "要熟了放", "1"}), "", "少放一点");
    check(fmt.startsWith("【做菜好吃的秘密，都在放调料的时机里】（调味）") && fmt.contains("1. 蚝油：要熟了放")
        && fmt.contains("我的备注：\n少放一点"), "formatTipText 格式正确", fmt);
    eq(Import.formatTipText(null, null, null, null, null), "【】", "formatTipText 全null安全");

    // matchTips 精准召回与去噪
    Recipe normalRec = new Recipe(new java.io.File("dish-1"));
    normalRec.title = "红烧肉";
    normalRec.text = "食材：五花肉";
    Recipe extraTip = new Recipe(new java.io.File("tip-extra"));
    extraTip.kind = "tip";
    extraTip.title = "备菜小技巧";
    extraTip.manualTipPoints = Arrays.asList(
        new String[] {"块", "不应该命中单字白名单外", "-1"},
        new String[] {"", "肉类提前焯水可以更好去腥", "-1"}
    );
    List<Recipe> book = Arrays.asList(tipRec, normalRec, extraTip);
    List<String[]> m1 = Import.matchTips(book, "热锅凉油爆香姜片和葱花，淋生抽和料酒去腥", 10);
    Set<String> m1Subj = new HashSet<>();
    for (String[] row : m1) m1Subj.add(row[2]);
    check(m1Subj.contains("油") && m1Subj.contains("姜") && m1Subj.contains("葱")
        && m1Subj.contains("生抽") && m1Subj.contains("料酒"), "matchTips 别称与精准召回", m1Subj.toString());
    List<String[]> mOil = Import.matchTips(book, "加入蚝油和酱油翻炒块状土豆", 10);
    for (String[] row : mOil) {
      check(!"油".equals(row[2]), "matchTips 蚝油/酱油不误命中油", Arrays.toString(row));
      check(!"块".equals(row[2]), "matchTips 单字白名单外不误命中", Arrays.toString(row));
    }
    List<String[]> mAct = Import.matchTips(book, "排骨冷水下锅焯水撇去浮沫", 2);
    check(mAct.size() == 1 && mAct.get(0)[3].contains("焯水"), "matchTips 无subject动作词匹配", Arrays.toString(mAct.isEmpty() ? new String[0] : mAct.get(0)));
    check(Import.matchTips(book, "油姜葱生抽料酒盐醋", 3).size() == 3, "matchTips limit 生效", "");

    // 纯 Java 校验 Backup 命名边界（桌面 stub 不直接运行 org.json / AtomicFile）
    check(Backup.safeName("tip-demo") && Backup.safeRecipeFile("recipe.json"), "Backup 接受技巧目录与recipe.json", "");
    Path tmpDir = Files.createTempDirectory("fr-tip-json-");
    try {
      String sampleJson = "{\"title\":\"技巧\",\"kind\":\"tip\",\"manualTipPoints\":[[\"蚝油\",\"要熟了放\",\"1\"]]}";
      Path jsonFile = tmpDir.resolve("recipe.json");
      Files.write(jsonFile, sampleJson.getBytes(StandardCharsets.UTF_8));
      String readBack = new String(Files.readAllBytes(jsonFile), StandardCharsets.UTF_8);
      check(readBack.contains("\"kind\":\"tip\"") && readBack.contains("\"manualTipPoints\":[]") == false
          && readBack.contains("\"蚝油\",\"要熟了放\",\"1\""), "技巧 JSON 字段 UTF-8 往返", readBack);
    } finally {
      Files.deleteIfExists(tmpDir.resolve("recipe.json"));
      Files.deleteIfExists(tmpDir);
    }

    // 真机手绘漫画技巧 OCR 常见破折号变体、编号误识、同行切分、碎片与句末乱码续行过滤
    List<String> ocrImgs = Arrays.asList("ocr-0.pic", "ocr-1.pic", "ocr-2.pic", "ocr-3.pic");
    Map<String, String> ocrReads = new LinkedHashMap<>();
    ocrReads.put("ocr-0.pic",
        "1. 味精：关火前放入。\n多一 .一年人一 SSD 上一 是巍站|有\n人曙一 SS人\n名、\n---///");
    ocrReads.put("ocr-1.pic",
        "9. 姜：热油时放入。|0.八角-一炖肉时放\n"
            + "l1.桂皮—一卤煮时放\n"
            + "I2.香叶一—去腥增香\n"
            + "13.花椒一-爆香后捞出\n"
            + "14.陈皮--炖牛羊肉解腻");
    ocrReads.put("ocr-2.pic",
        "1. 盐：大部分菜品\n七八成熟时放。\n"
            + "再加100ml清水炖煮即可！① 油：热锅凉油");
    ocrReads.put("ocr-3.pic", "放入。\n名、\n洪\n妃\n灾\n炒\n出锅前放盐更健康\n2. 鸡精");
    List<String[]> ocrPts = Import.tipPoints("", "", ocrImgs, ocrReads);
    check(ocrPts.size() == 11, "手绘OCR容错提取条数", "size=" + ocrPts.size());
    eq(ocrPts.get(0)[0], "味精", "句末乱码续行不污染主题[味精]");
    eq(ocrPts.get(0)[1], "关火前放入。", "句末乱码续行不拼入上一条");
    eq(ocrPts.get(1)[0], "姜", "句末紧跟编号拆分第一条[姜]");
    eq(ocrPts.get(1)[1], "热油时放入。", "句末紧跟编号拆分第一条 detail");
    eq(ocrPts.get(2)[0], "八角", "|0.+(-一)容错拆分 subject");
    eq(ocrPts.get(2)[1], "炖肉时放", "|0.+(-一)容错拆分 detail");
    eq(ocrPts.get(3)[0], "桂皮", "l1.+(—一)容错拆分 subject");
    eq(ocrPts.get(3)[1], "卤煮时放", "l1.+(—一)容错拆分 detail");
    eq(ocrPts.get(4)[0], "香叶", "I2.+(一—)容错拆分 subject");
    eq(ocrPts.get(4)[1], "去腥增香", "I2.+(一—)容错拆分 detail");
    eq(ocrPts.get(5)[0], "花椒", "一-破折号变体拆分 subject");
    eq(ocrPts.get(5)[1], "爆香后捞出", "一-破折号变体拆分 detail");
    eq(ocrPts.get(6)[0], "陈皮", "--破折号变体拆分 subject");
    eq(ocrPts.get(6)[1], "炖牛羊肉解腻", "--破折号变体拆分 detail");
    eq(ocrPts.get(7)[0], "盐", "跨行续行与带单位正常续行保留 subject");
    eq(ocrPts.get(7)[1], "大部分菜品七八成熟时放。再加100ml清水炖煮即可！", "带单位续行正常拼接且!后切分");
    eq(ocrPts.get(8)[0], "油", "!后圆圈编号拆分[油] subject");
    eq(ocrPts.get(8)[1], "热锅凉油", "!后圆圈编号拆分[油] detail");
    eq(ocrPts.get(9)[0], "", "汉字>=4无编号提示保留且短碎片已过滤");
    eq(ocrPts.get(9)[1], "出锅前放盐更健康", "汉字>=4无编号提示内容");
    eq(ocrPts.get(10)[1], "鸡精", "有编号短条目[2. 鸡精]保留");

    // 真实焯水视频案例：自动判型、完整标题、主题优先分类（备菜）、分组/勾选结构解析
    String blanchTitle = "没人教，但一定要会的事——焯水！";
    String blanchBody = "焯水看着简单，水开不开、下锅多久，却影响着口感和安全。今天一次说清——\n\n"
        + "总原则：鱼虾等多数海鲜、蔬菜热水下锅；排骨、羊肉、猪大肠等肉类冷水下锅。\n\n"
        + "\u200b🥬 蔬菜类：热水下锅\n\n"
        + "✅ 菠菜、苋菜等叶菜\n"
        + "草酸含量较高，沸水焯约1分钟，可以去除部分可溶性草酸，也能减轻涩味。\n\n"
        + "✅ 西蓝花、菜花\n"
        + "结构紧密、不容易洗净，沸水焯1—2分钟。干木耳泡发后要充分洗净、焯熟再烹调；鲜木耳不建议生吃或凉拌。\n\n"
        + "✅ 豆角、四季豆\n"
        + "含皂甙等成分，没做熟可能引起中毒。去头尾和豆筋，沸水煮10分钟以上；焯水后仍要充分炒熟或炖透，不要吃半生不熟的。\n\n"
        + "✅ 鲜黄花菜\n"
        + "建议去花蕊，沸水焯3—5分钟，后续充分做熟，不要生吃或直接凉拌。\n\n"
        + "✅ 香椿\n"
        + "亚硝酸盐含量比一般蔬菜高。有实验显示，沸水焯烫1分钟可去除90%以上亚硝酸盐。别再生吃蘸酱，炒鸡蛋也建议先焯水。\n\n"
        + "✅ 荸荠、莲藕、菱角\n"
        + "可能携带寄生虫囊蚴，优先做熟吃；即使要凉拌，也应先沸水焯1—2分钟，不要直接生吃。\n\n"
        + "🥩 肉类：冷水下锅\n\n"
        + "排骨、羊肉、猪大肠冷水下锅，水重新沸腾后再煮1—2分钟，便于血沫析出。加料酒、香叶、八角可以去腥增香。\n"
        + "注意：焯水不是把肉做熟，后续仍需彻底煮熟。\n\n"
        + "💡 3个加分细节\n"
        + "水量要够、淹没食材｜蔬菜可滴几滴食用油帮助保持色泽｜焯完菜的水不要重复利用\n\n"
        + "你焯水踩过哪些坑？评论区聊聊👇\n\n"
        + "#焯水 #厨房技巧 #生活小妙招 #00后 #烹饪 #科普 #RED精选作者评选";
    check(Import.looksLikeTip(blanchTitle, blanchBody), "焯水视频自动识别为技巧", blanchTitle);
    check(Import.looksLikeTip("没人教但一定要会的事", blanchBody), "无关键词标题靠标签+结构识别为技巧", "");
    eq(Import.tipTitle(blanchTitle, blanchBody), blanchTitle, "焯水 tipTitle 保留完整标题");
    eq(Import.tipType(blanchTitle, blanchBody), "备菜", "焯水 tipType 归类备菜");
    eq(Import.tipType("", blanchBody), "备菜", "焯水无标题仍靠结构主题归类备菜");
    eq(Import.tipType("食材成分说明", "含亚硝酸盐、硝酸盐、草酸盐与无机盐"), "其他", "化学盐名词不误命中调味");
    eq(Import.tipType("刀工教学基础", "切丝切片切丁"), "备菜", "分类回归: 刀工教学");
    eq(Import.tipType("火候控制要点", "大火爆炒转小火慢炖"), "火候", "分类回归: 火候控制");

    List<String[]> bPts = Import.tipPoints(blanchTitle, blanchBody, Collections.emptyList(), Collections.emptyMap());
    check(bPts.size() == 9, "焯水案例提取9条结构化要点", "size=" + bPts.size());
    eq(bPts.get(0)[0], "总原则", "焯水首条为总原则");
    String[] expectedVeggies = {"菠菜、苋菜等叶菜", "西蓝花、菜花", "豆角、四季豆", "鲜黄花菜", "香椿", "荸荠、莲藕、菱角"};
    for (int i = 0; i < expectedVeggies.length; i++) {
      eq(bPts.get(i + 1)[0], expectedVeggies[i], "焯水蔬菜要点 #" + (i + 1));
      check(bPts.get(i + 1)[1].startsWith("【蔬菜类 · 热水下锅】"), "蔬菜要点携带分组语境", bPts.get(i + 1)[1]);
    }
    eq(bPts.get(7)[0], "肉类 · 冷水下锅", "肉类分组直接合并正文");
    check(bPts.get(7)[1].contains("血沫") && bPts.get(7)[1].contains("注意：焯水不是把肉做熟"), "肉类要点保留说明与安全提醒", bPts.get(7)[1]);
    eq(bPts.get(8)[0], "3个加分细节", "加分细节分组保留");
    check(bPts.get(8)[1].contains("水量要够、淹没食材") && bPts.get(8)[1].contains("不要重复利用")
        && !bPts.get(8)[1].contains("｜"), "加分细节分隔符整理易读", bPts.get(8)[1]);
    for (String[] p : bPts) {
      check(!p[1].contains("今天一次说清") && !p[1].contains("评论区") && !p[1].contains("#焯水")
          && p[0].indexOf('\u200b') < 0 && p[1].indexOf('\u200b') < 0, "焯水要点无导语/互动/话题/零宽字符", Arrays.toString(p));
    }

    // 视频合并与旧数据整行括号兼容
    String fullMerged = VideoFrames.mergeTip(blanchBody, "蔬菜热水下锅\n多余冗余字幕行");
    check(fullMerged.equals(blanchBody) && !fullMerged.contains("多余冗余字幕行") && !fullMerged.contains("（总原则"),
        "mergeTip 正文完整时正文优先不加括号不追加冗余字幕", "");
    String shortMerged = VideoFrames.mergeTip("焯水技巧\n#焯水 #厨房技巧", "焯水技巧\n蔬菜热水下锅\n肉类冷水下锅\n点赞关注");
    check(shortMerged.contains("蔬菜热水下锅") && shortMerged.contains("肉类冷水下锅") && !shortMerged.contains("点赞关注")
        && shortMerged.indexOf("焯水技巧") == shortMerged.lastIndexOf("焯水技巧"),
        "mergeTip 正文过短时补充非重复有效字幕", shortMerged);
    eq(VideoFrames.mergeTip("", "蔬菜热水下锅\n肉类冷水下锅"), "蔬菜热水下锅\n肉类冷水下锅", "mergeTip 正文为空直接使用字幕");

    String oldWrapped = "（🥬 蔬菜类：热水下锅）\n（✅ 香椿）\n（沸水焯烫1分钟可去除90%以上亚硝酸盐。）\n（#焯水 #厨房技巧）\n（评论区聊聊👇）";
    List<String[]> unwrappedPts = Import.tipPoints("焯水", oldWrapped, Collections.emptyList(), Collections.emptyMap());
    check(unwrappedPts.size() == 1 && "香椿".equals(unwrappedPts.get(0)[0])
        && unwrappedPts.get(0)[1].startsWith("【蔬菜类 · 热水下锅】沸水焯烫1分钟"),
        "旧数据整行括号正文切技巧可正常剥离解析", unwrappedPts.isEmpty() ? "empty" : Arrays.toString(unwrappedPts.get(0)));

    String recipeMerged = VideoFrames.merge("今天分享好办法", "排骨冷水下锅");
    check(recipeMerged.startsWith("（今天分享好办法）"), "VideoFrames.merge 菜谱模式保持加括号行为", recipeMerged);
    String backToTip = VideoFrames.mergeTip("今天分享好办法", "排骨冷水下锅");
    check(!backToTip.contains("（今天分享好办法）") && backToTip.contains("排骨冷水下锅"),
        "从 rawText+videoCaptions 切技巧恢复干净正文", backToTip);
    String oldEdgeWrapped = "（前半句）（后半句）\n（关注我学习更多）";
    List<String[]> edgePts = Import.tipPoints("技巧", oldEdgeWrapped, Collections.emptyList(), Collections.emptyMap());
    check(edgePts.size() == 1 && "（前半句）（后半句）".equals(edgePts.get(0)[1]),
        "多组括号不误剥离且噪声括号已过滤", edgePts.isEmpty() ? "empty" : Arrays.toString(edgePts.get(0)));

    // Recipe 视频标题兜底
    Recipe vidRec = new Recipe(new java.io.File("vid-demo"));
    vidRec.url = "https://xhslink.com/demo";
    vidRec.videoSource = true;
    vidRec.title = "不知道怎么形容的二十四个字超长无菜名视频标题说明哦";
    vidRec.text = "";
    eq(vidRec.name(), "视频菜谱", "长视频无shortName兜底视频菜谱");
    vidRec.title = "不知道今天怎么选";
    vidRec.text = "";
    eq(vidRec.name(), "不知道今天怎么选", "短视频无shortName兜底原标题");
    vidRec.rawText = "";
    vidRec.videoCaptions = "";
    check(vidRec.rawText.isEmpty() && vidRec.videoCaptions.isEmpty(), "Recipe 默认 rawText/videoCaptions 为空", "");

    // 含焯水/去腥贴士的完整菜谱不误判为技巧
    check(!Import.looksLikeTip("红烧排骨（焯水去腥不柴）",
        "排骨500克、生姜3片、冰糖20克\n1. 排骨冷水下锅焯水撇浮沫去腥\n2. 炒糖色下排骨翻炒均匀\n3. 加生抽老抽加热水炖40分钟收汁出锅"),
        "红烧排骨含焯水去腥不误判为技巧", "");
    check(!Import.looksLikeTip("青椒鸡丁",
        "鸡腿肉300克 青椒2个 蒜3瓣\n1. 鸡丁焯水去腥后加料酒腌制\n2. 热油爆香蒜末翻炒鸡丁\n3. 下青椒翻炒均匀出锅\n#厨房技巧"),
        "青椒鸡丁含技巧标签仍不误判为技巧", "");
    // 分组标题后直接跟数字编号列表时，不生成末尾孤立分组条目
    List<String[]> grpNumPts = Import.tipPoints("焯水技巧",
        "💡 3个加分细节\n1. 水量要够淹没食材\n2. 蔬菜可滴几滴油\n3. 焯完菜的水别复用",
        Collections.emptyList(), Collections.emptyMap());
    check(grpNumPts.size() == 3 && "水量要够淹没食材".equals(grpNumPts.get(0)[1]),
        "分组标题后接数字列表不产生孤立分组条目", "size=" + grpNumPts.size());
  }

  interface ThrowingRun { void run() throws Exception; }
  static void expectThrows(Class<? extends Throwable> type, ThrowingRun fn, String label) {
    try { fn.run(); check(false, label, "expected " + type.getSimpleName()); }
    catch (Throwable t) { check(type.isInstance(t), label, t.getClass().getSimpleName() + ": " + t.getMessage()); }
  }
  static String[] frow(String qty, String name) { return new String[] {qty, name, ""}; }
  static Learning confirm(String... foods) {
    Import.Detail d = new Import.Detail();
    for (String f : foods) d.foods.add(frow("", f));
    return Learning.confirmation("菜", d).input("", "正文", Collections.emptyList());
  }

  static void checkCookingOcrFix() {
    eq(LocalOcr.fixCookingText("生抽、是油、白糖"), "生抽、蚝油、白糖", "fixCookingText 蚝油(是油)");
    eq(LocalOcr.fixCookingText("一勺用油"), "一勺蚝油", "fixCookingText 蚝油(一勺用油)");
    eq(LocalOcr.fixCookingText("两勺昨油 "), "两勺蚝油 ", "fixCookingText 蚝油(两勺昨油)");
    eq(LocalOcr.fixCookingText("息水捞出，炉水后过凉"), "焯水捞出，焯水后过凉", "fixCookingText 焯水");
    eq(LocalOcr.fixCookingText("撇去浮流，洗净浮沪"), "撇去浮沫，洗净浮沫", "fixCookingText 浮沫");
    eq(LocalOcr.fixCookingText("小火类煮20分钟，中火类章1小时"), "小火炖煮20分钟，中火炖煮1小时", "fixCookingText 炖煮");
    eq(LocalOcr.fixCookingText("大火收汗至软轩入味"), "大火收汁至软糯入味", "fixCookingText 收汁与软糯");
    eq(LocalOcr.fixCookingText("胡概粉和胡板粉"), "胡椒粉和胡椒粉", "fixCookingText 胡椒粉");
    eq(LocalOcr.fixCookingText("一勺食用油、生抽、香油、麻油"), "一勺食用油、生抽、香油、麻油", "fixCookingText 不误伤食用油/香油");
    eq(LocalOcr.fixCookingText("休息水杯、大火出汗、白胡椒粉"), "休息水杯、大火出汗、白胡椒粉", "fixCookingText 不误伤正常词");
  }

  static void checkFoodModelAndLearning(Path parityOut) throws Exception {
    Recipe r1 = new Recipe(new File("p-s1")); r1.id = "src1";
    r1.lessons.add(confirm("青菜", "白菜", "菠菜", "鸡肉", "猪肉", "牛肉"));
    r1.lessons.add(new Learning(true, "菜1", false,
        Arrays.asList(frow("", "血水"), frow("", "小火"), frow("", "鸡肉"), frow("", "胡概粉"), frow("", "嫩肉"), frow("", "一勺油")),
        Arrays.asList(frow("", "鸡肉"), frow("", "生姜"), frow("", "胡椒粉"), frow("", "里脊"), frow("", "两勺油")),
        new int[] {-1, -1, 0, 2, 3, 4}).input("", "正文", Collections.emptyList()));
    r1.lessons.add(new Learning(true, "菜1", false,
        Arrays.asList(frow("", "浮沫"), frow("", "排骨")), Collections.emptyList(), new int[] {-1, -1})
        .input("", "正文", Collections.emptyList()));
    r1.lessons.add(new Learning(true, "菜1", true,
        Arrays.asList(frow("", "手动删"), frow("", "鸡肉")), Collections.singletonList(frow("", "鸡肉")), new int[] {-1, 0})
        .input("", "正文", Collections.emptyList()));

    Recipe r2 = new Recipe(new File("p-s2")); r2.id = "src2";
    r2.lessons.add(confirm("芹菜", "生菜", "土豆", "豆腐", "鸭肉", "羊肉"));
    r2.lessons.add(new Learning(true, "菜2", false,
        Arrays.asList(frow("", "中小火"), frow("", "小火焖"), frow("", "土豆"), frow("", "胡概粉"), frow("", "嫩肉")),
        Arrays.asList(frow("", "土豆"), frow("", "胡椒粉"), frow("", "梅花肉")),
        new int[] {-1, -1, 0, 1, 2}).input("", "正文", Collections.emptyList()));
    r2.lessons.add(new Learning(false, "菜2", false,
        Arrays.asList(new String[] {"调味", "倒入生抽翻炒"}, new String[] {"调味", "大火炒两分钟"}),
        Arrays.asList(new String[] {"调味", "淋入生抽翻炒"}, new String[] {"调味", "中火炒三分钟"}),
        new int[] {0, 1}).input("", "正文", Collections.emptyList()));

    Recipe r3 = new Recipe(new File("p-s3")); r3.id = "src3";
    r3.lessons.add(confirm("黄瓜", "冬瓜", "南瓜"));
    r3.lessons.add(new Learning(true, "菜3", false,
        Arrays.asList(frow("", "小火炖"), frow("", "黄瓜")), Collections.singletonList(frow("", "黄瓜")),
        new int[] {-1, 0}).input("", "正文", Collections.emptyList()));

    Recipe tip1 = new Recipe(new File("p-t1")); tip1.id = "tip1"; tip1.kind = "tip";
    tip1.lessons.add(Learning.read(new JSONObject(
        "{\"type\":\"tip_correction\",\"dish\":\"\",\"title\":\"技巧\",\"manual\":false,\"legacy\":true,"
        + "\"before\":[[\"油\",\"热锅凉油\",\"0\"]],\"after\":[[\"油\",\"滑锅润油\",\"0\"]],\"positions\":[0]}")));

    List<Recipe> book = Arrays.asList(r1, r2, r3);
    JSONObject model = FoodModel.train(book);
    check(!model.has("error"), "FoodModel.train 成功", model.optString("error"));
    check(model.getInt("positive") == 15 && model.getInt("negative") == 5 && model.getInt("groups") == 3,
        "FoodModel 放宽负例采集与整表清空/手动表过滤", model.toString());
    JSONObject w = model.getJSONObject("weights");
    String bgXiaoHuo = "b" + (int) '小' + "_" + (int) '火';
    String bgQinCai = "b" + (int) '芹' + "_" + (int) '菜';
    check(w.optInt(bgXiaoHuo, 0) > 0, "FoodModel 2-gram 特征入表且负例权重>0", bgXiaoHuo + "=" + w.optInt(bgXiaoHuo));
    check(!w.has("c" + (int) '芹') && !w.has(bgQinCai), "FoodModel 频次<2 字符与2-gram剪枝", "");
    check(w.optInt("c" + (int) '菜', 0) < 0 && w.optInt("c" + (int) '火', 0) > 0, "FoodModel 不平衡样本无权重倒挂", "");
    double sGood = FoodModel.score(model, "青菜"), sBad = FoodModel.score(model, "小火");
    check(sGood < 0.5 && sBad > 0.5 && sBad > sGood, "FoodModel 打分区分正负例", "good=" + sGood + " bad=" + sBad);

    String hex64 = Learning.sourceId(r1);
    JSONArray goodRules = new JSONArray().put(new JSONObject().put("kind", "food").put("heading", "")
        .put("from", "胡概粉").put("toHeading", "").put("to", "胡椒粉").put("sources", new JSONArray().put(hex64)));
    List<Learning.Rule> parsed = FoodModel.parseRules(goodRules);
    check(parsed.size() == 1 && parsed.get(0).food && !parsed.get(0).tip && "胡椒粉".equals(parsed.get(0).to),
        "FoodModel.parseRules 合法 food 规则", "");
    expectThrows(IllegalArgumentException.class, () -> FoodModel.parseRules(new JSONArray().put(
        new JSONObject().put("kind", "food").put("heading", "调味").put("from", "蒜未").put("toHeading", "").put("to", "蒜末"))),
        "parseRules 拒绝非空 heading 的 food 规则");
    expectThrows(IllegalArgumentException.class, () -> FoodModel.parseRules(new JSONArray().put(
        new JSONObject().put("kind", "food").put("heading", "").put("from", "一勺油").put("toHeading", "").put("to", "油"))),
        "parseRules 拒绝含参数的 food 规则");
    expectThrows(IllegalArgumentException.class, () -> FoodModel.parseRules(new JSONArray().put(
        new JSONObject().put("kind", "food").put("heading", "").put("from", "蒜未").put("toHeading", "").put("to", "蒜末")
            .put("sources", new JSONArray().put("bad-hex")))), "parseRules 拒绝非法 sources");

    JSONObject validPkg = new JSONObject().put("format", FoodModel.PKG_FORMAT).put("version", 1700000000L)
        .put("food", model).put("rules", goodRules);
    JSONObject savedPkg = FoodModel.validatePackage(validPkg);
    check(savedPkg.has("model") && savedPkg.getJSONArray("rules").length() == 1, "validatePackage 接受合法模型包", "");
    expectThrows(IllegalArgumentException.class, () -> FoodModel.validatePackage(
        new JSONObject().put("format", "wrong").put("version", 1).put("rules", goodRules)), "validatePackage 拒绝错误 format");
    expectThrows(IllegalArgumentException.class, () -> FoodModel.validatePackage(
        new JSONObject().put("format", FoodModel.PKG_FORMAT).put("version", 1).put("rules", new JSONArray())), "validatePackage 拒绝空包");
    JSONObject badModel = new JSONObject(model.toString());
    badModel.getJSONObject("weights").put("x999", 100);
    expectThrows(IllegalArgumentException.class, () -> FoodModel.validatePackage(
        new JSONObject().put("format", FoodModel.PKG_FORMAT).put("version", 1).put("food", badModel).put("rules", new JSONArray())),
        "validatePackage 拒绝非法特征键");

    Recipe target = new Recipe(new File("p-target")); target.id = "other-src";
    Import.Detail det = new Import.Detail();
    det.foods = Arrays.asList(frow("1勺", "胡概粉"), frow("200g", "鸡肉"));
    List<Learning.Hint> hints = Learning.suggest(Collections.emptyList(), target, "", det, parsed);
    check(hints.size() == 1 && hints.get(0).food && "胡椒粉".equals(hints.get(0).to) && hints.get(0).indices.contains(0),
        "Learning.suggest 结合云端 food 规则生成改名建议", "");
    Recipe selfSrc = new Recipe(new File("p-self")); selfSrc.id = "src1"; selfSrc.lessons.add(r1.lessons.get(0));
    check(Learning.suggest(Collections.emptyList(), selfSrc, "", det, parsed).isEmpty(),
        "Learning.suggest 云端规则排除唯一自源", "");

    if (parityOut != null) {
      JSONArray dishesArr = new JSONArray();
      int gid = 0;
      for (Recipe r : book) {
        JSONArray sArr = new JSONArray();
        for (Learning l : r.lessons) sArr.put(l.json());
        dishesArr.put(new JSONObject().put("group", ++gid).put("sourceId", Learning.sourceId(r)).put("samples", sArr));
      }
      JSONArray tipsArr = new JSONArray().put(new JSONObject().put("group", 1)
          .put("sourceId", Learning.sourceId(tip1)).put("samples", new JSONArray().put(tip1.lessons.get(0).json())));
      Import.Detail probeDet = new Import.Detail();
      probeDet.foods = Arrays.asList(frow("1勺", "胡概粉"), frow("1勺", "嫩肉"), frow("1勺", "一勺油"));
      probeDet.steps = Arrays.asList(new String[] {"调味", "倒入生抽翻炒"}, new String[] {"调味", "大火炒两分钟"});
      List<Learning.Hint> jHints = Learning.suggest(book, target, "", probeDet);
      List<Learning.Hint> jTipHints = Learning.suggestTips(Collections.singletonList(tip1), target,
          Collections.singletonList(new String[] {"油", "热锅凉油", "0"}));
      JSONArray javaRules = new JSONArray();
      for (Learning.Hint h : jHints) if (!h.to.isEmpty())
        javaRules.put(new JSONObject().put("kind", h.food ? "food" : "step").put("heading", h.heading)
            .put("from", h.from).put("toHeading", h.food ? "" : h.heading).put("to", h.to));
      for (Learning.Hint h : jTipHints)
        javaRules.put(new JSONObject().put("kind", "tip").put("heading", h.heading)
            .put("from", h.from).put("toHeading", h.toHeading).put("to", h.to));
      JSONObject scores = new JSONObject();
      for (String word : new String[] {"青菜", "小火", "中小火", "土豆", "血水", "未知词"}) scores.put(word, FoodModel.score(model, word));
      JSONObject dump = new JSONObject().put("dishes", dishesArr).put("tips", tipsArr)
          .put("javaModel", model).put("javaRules", javaRules).put("javaScores", scores);
      Files.write(parityOut, dump.toString().getBytes(StandardCharsets.UTF_8));
    }
  }

  static void checkCloudAndAuth() throws Exception {
    eq(GitHubAuth.cleanClientId("Iv1.0123456789abcdef"), "Iv1.0123456789abcdef", "cleanClientId 接受 Iv1");
    eq(GitHubAuth.cleanClientId("  Iv23liAbCdEf01234567  "), "Iv23liAbCdEf01234567", "cleanClientId 接受 Iv2 并 trim");
    for (String bad : new String[] {null, "", "123456", "ghp_1234567890abcdef", "Iv1.1234", "Iv23_bad!"})
      expectThrows(IOException.class, () -> GitHubAuth.cleanClientId(bad), "cleanClientId 拒绝非法值[" + bad + "]");

    LearningCloud.Response rlHeader = new LearningCloud.Response(403, "{\"message\":\"Forbidden\"}", "0");
    LearningCloud.Response rlBody = new LearningCloud.Response(403, "{\"message\":\"API rate limit exceeded\"}", "12");
    LearningCloud.Response noPerm = new LearningCloud.Response(403, "{\"message\":\"Resource not accessible\"}", "4999");
    check(LearningCloud.isRateLimited(rlHeader) && LearningCloud.errorMessage(rlHeader, "读写").contains("限流"),
        "LearningCloud 403 剩余0判限流", LearningCloud.errorMessage(rlHeader, "读写"));
    check(LearningCloud.isRateLimited(rlBody) && LearningCloud.errorMessage(rlBody, "只读").contains("限流"),
        "LearningCloud 403 文案判限流", LearningCloud.errorMessage(rlBody, "只读"));
    String permMsg = LearningCloud.errorMessage(noPerm, "只读");
    check(!LearningCloud.isRateLimited(noPerm) && permMsg.contains("权限不足") && permMsg.contains("只读") && !permMsg.contains("限流"),
        "LearningCloud 403 非限流判权限不足", permMsg);

    String devId = "0123456789abcdef0123456789abcdef";
    eq(LearningCloud.datasetPath(devId), "datasets/" + devId + ".zip", "datasetPath 合法 32 位 hex");
    expectThrows(IOException.class, () -> LearningCloud.datasetPath("../evil"), "datasetPath 拒绝目录穿越");
    expectThrows(IOException.class, () -> LearningCloud.datasetPath("ABCDEF0123456789abcdef0123456789"), "datasetPath 拒绝大写");
    expectThrows(IOException.class, () -> LearningCloud.request("DELETE", "/contents/a", null, "tok", 1024, null), "request 拒绝非法方法");
    for (String p : new String[] {"../other", "://evil.com", "/contents/@x", "contents/no-slash", "/contents/a\\b"})
      expectThrows(IOException.class, () -> LearningCloud.request("GET", p, null, "tok", 1024, null), "request 拒绝非法路径[" + p + "]");
  }

  static void expectIoMessage(ThrowingRun fn, String mustContain, String label) {
    try {
      fn.run();
      check(false, label, "expected IOException containing [" + mustContain + "]");
    } catch (IOException e) {
      String msg = e.getMessage();
      check(msg != null && msg.contains(mustContain), label, "actual=[" + msg + "]");
    } catch (Throwable t) {
      check(false, label, "unexpected " + t.getClass().getSimpleName() + ": " + t.getMessage());
    }
  }

  static void checkImportResilience() throws Exception {
    // 1. 先贴士后做法
    String tipFirst = "小贴士：鸡胸肉提前用清水浸泡去腥更嫩\n食材：鸡胸肉 200g、青椒 1个\n做法：\n1. 鸡胸肉切丁加生抽腌制10分钟\n2. 热锅下油翻炒鸡丁和青椒至熟出锅";
    Import.Detail dTipFirst = Import.detail("青椒鸡丁", tipFirst, Collections.emptyList());
    check(dTipFirst.foods.size() == 2 && dTipFirst.steps.size() == 2 && dTipFirst.tips.contains("浸泡去腥"),
        "先贴士后做法保留食材步骤与贴士", "foods=" + dTipFirst.foods.size() + " steps=" + dTipFirst.steps.size() + " tips=" + dTipFirst.tips);

    // 2. 多段步骤标题 + 分段重编号
    String multiSec = "食材：排骨 500g、蒜末 20g\n一、腌制步骤\n1. 排骨洗净加盐和料酒抓匀腌20分钟\n2. 裹上一层薄淀粉备用\n二、炒制做法\n1. 热锅下油煎排骨至两面金黄\n2. 下蒜末大火翻炒均匀出锅";
    Import.Detail dMultiSec = Import.detail("蒜香排骨", multiSec, Collections.emptyList());
    check(dMultiSec.foods.size() == 2 && dMultiSec.steps.size() == 4,
        "多段步骤标题与分段重编号全保留", "foods=" + dMultiSec.foods.size() + " steps=" + dMultiSec.steps.size());

    // 3. 步骤跳号兼容 + 普通数字正文防误判
    String jumpText = "食材：土豆 2个、青椒 1个\n做法：\n1. 土豆去皮切丝泡水洗去淀粉\n2. 热锅倒油爆香蒜末下土豆丝翻炒\n4. 加青椒丝和少许盐翻炒均匀出锅";
    Import.Detail dJump = Import.detail("青椒土豆丝", jumpText, Collections.emptyList());
    check(dJump.steps.size() == 3, "步骤跳号(1,2,4)正常保留3步", "steps=" + dJump.steps.size());
    check(Import.cooking("1. 今天天气不错\n2. 下午去公园散步\n4. 晚上看了一部电影").isEmpty(),
        "无动作词跳号数字正文不误判为步骤", "");
    check(Import.cooking("1. 我喜欢吃苹果\n3. 偶尔放一点蜂蜜\n5. 周末一起出去玩").isEmpty(),
        "动作词稀疏的跳号正文不误判为步骤", "");

    // 4. 步骤之间穿插料汁
    String midSauce = "食材：鸡腿肉 300g\n做法：\n1. 鸡腿肉切块冷水焯水沥干\n料汁：生抽 2勺、老抽 1勺、蚝油 1勺、白糖 半勺\n2. 热锅倒油炒香鸡块\n3. 倒入料汁焖煮10分钟收汁出锅";
    Import.Detail dSauce = Import.detail("焖鸡腿", midSauce, Collections.emptyList());
    Set<String> sauceFoods = new HashSet<>();
    for (String[] f : dSauce.foods) sauceFoods.add(f[1]);
    check(dSauce.steps.size() == 3 && sauceFoods.contains("鸡腿肉") && sauceFoods.contains("生抽") && sauceFoods.contains("蚝油"),
        "步骤穿插料汁保留料汁食材与全部步骤", "foods=" + sauceFoods + " steps=" + dSauce.steps.size());

    // 5. 非合集表述不误判多菜
    check(Import.dishCount("白灼虾的2种吃法") == 0 && Import.dishCount("最爱的两款家常菜之一") == 0
        && Import.dishCount("红烧排骨两种做法对比") == 0 && Import.dishCount("家常豆腐两种吃法都香") == 0,
        "非合集单菜表述 dishCount 为 0", "");
    check(Import.dishCount("鱿鱼的12种吃法，鲜香又下饭") == 12 && Import.dishCount("6款秋冬暖胃汤") == 6
        && Import.dishCount("8道家常菜") == 8, "真实合集 dishCount 保持准确", "");
    Import.Detail dTwoWays = Import.detail("土豆的2种吃法，外酥里嫩",
        "这道菜有2种吃法，拌面也很香\n食材：土豆 2个、葱花 适量\n做法：\n1. 土豆切块蒸熟压泥\n2. 下锅小火煎至金黄撒葱花出锅",
        Collections.emptyList());
    check(!dTwoWays.empty() && dTwoWays.foods.size() == 2 && dTwoWays.steps.size() == 2,
        "含2种吃法文案仍正常走单菜结构化解析", "foods=" + dTwoWays.foods.size() + " steps=" + dTwoWays.steps.size());

    // 6. 多图容错：photoDishes 额外结尾图与跨图续页 + organizePhotos 首行不一致保留前图
    List<String> extraImgs = Arrays.asList("c", "p1", "p2", "p3", "tail");
    Map<String, String> extraRead = new LinkedHashMap<>();
    extraRead.put("c", "3道下饭菜");
    extraRead.put("p1", "番茄炒蛋\n食材：番茄2个、鸡蛋3个\n1. 炒鸡蛋盛出\n2. 炒番茄合炒出锅");
    extraRead.put("p2", "青椒肉丝\n食材：瘦肉200g、青椒2个\n1. 肉丝腌制翻炒出锅");
    extraRead.put("p3", "蒜蓉西兰花\n食材：西兰花1颗、蒜3瓣\n1. 焯水后下蒜末翻炒出锅");
    extraRead.put("tail", "点赞收藏关注我，每天分享家常美食");
    List<String[]> extraDishes = Import.photoDishes("3道下饭菜", "", extraImgs, extraRead);
    check(extraDishes.size() == 3 && "番茄炒蛋".equals(extraDishes.get(0)[0]) && "蒜蓉西兰花".equals(extraDishes.get(2)[0]),
        "photoDishes 容忍额外结尾图不返回空", "size=" + extraDishes.size());

    List<String> spanImgs = Arrays.asList("c", "p1a", "p1b", "p2");
    Map<String, String> spanRead = new LinkedHashMap<>();
    spanRead.put("c", "2道快手菜");
    spanRead.put("p1a", "番茄炒蛋\n食材：番茄2个、鸡蛋3个\n1. 鸡蛋打散热锅炒熟盛出");
    spanRead.put("p1b", "2. 番茄炒出汁倒回鸡蛋翻炒出锅");
    spanRead.put("p2", "手撕包菜\n食材：包菜半颗\n1. 大火快炒包菜淋陈醋出锅");
    List<String[]> spanDishes = Import.photoDishes("2道快手菜", "", spanImgs, spanRead);
    check(spanDishes.size() == 2 && spanDishes.get(0)[1].contains("倒回鸡蛋") && "手撕包菜".equals(spanDishes.get(1)[0]),
        "photoDishes 容忍单菜跨图续页并合并正文", "size=" + spanDishes.size());

    Import.Detail dKeepPrev = Import.detail("葱爆肉丝", "", Arrays.asList(
        "葱爆肉丝\n食材：瘦肉 200g、大葱 1根\n做法：\n1. 肉丝加生抽抓匀腌制\n2. 热锅爆香大葱炒熟肉丝出锅",
        "红烧茄子\n食材：茄子 2根\n做法：\n1. 茄子切块煎软"));
    check(!dKeepPrev.empty() && dKeepPrev.foods.size() == 2 && dKeepPrev.steps.size() == 2,
        "organizePhotos 后续图菜名不一致时不丢弃前图", "foods=" + dKeepPrev.foods.size() + " steps=" + dKeepPrev.steps.size());

    // 7. 大小写十六进制 ID 识别
    eq(Import.parseId("www.xiaohongshu.com", "/explore/65AbCdEf1234567890aBcDeF"),
        "xhs:65AbCdEf1234567890aBcDeF", "parseId 支持大小写十六进制小红书 ID");
    eq(Import.parseId("www.iesdouyin.com", "/share/video/7345678901234567890/"),
        "dy:7345678901234567890", "parseId 识别抖音分享视频 ID");

    // 8. 小红书 noteId 隔离防串数据 + 回退全局
    Import xhsIso = new Import();
    xhsIso.id = "xhs:65AbCdEf1234567890aBcDeF";
    xhsIso.parsePage("<html><title>小红书</title><script>window.__INITIAL_STATE__={"
        + "\"feed\":[{\"note\":{\"noteId\":\"aaaaaaaaaaaaaaaaaaaaaaaa\",\"title\":\"干扰推荐菜\",\"desc\":\"干扰正文\","
        + "\"imageList\":[{\"urlDefault\":\"https://sns-webpic.xhscdn.com/wrong.jpg\"}]}}],"
        + "\"note\":{\"noteDetailMap\":{\"65abcdef1234567890abcdef\":{\"note\":{\"noteId\":\"65abcdef1234567890abcdef\","
        + "\"title\":\"番茄炒蛋\",\"desc\":\"家常番茄炒蛋[话题]\",\"imageList\":[{\"urlDefault\":\"https://sns-webpic.xhscdn.com/right.jpg\"}]}}}}}</script></html>");
    check("番茄炒蛋".equals(xhsIso.title) && "家常番茄炒蛋".equals(xhsIso.text)
        && xhsIso.photos.equals(Collections.singletonList("https://sns-webpic.xhscdn.com/right.jpg")),
        "小红书图文按 noteId 隔离防串前缀推荐数据", xhsIso.title + "|" + xhsIso.photos);

    // 9. 小红书视频 backupUrls 与 h265 回退 + 下载失败清理半截文件
    Import xhsVid = new Import();
    xhsVid.id = "xhs:65abcdef1234567890abcdef";
    xhsVid.parsePage("{\"note\":{\"noteId\":\"65abcdef1234567890abcdef\",\"type\":\"video\",\"title\":\"清蒸鲈鱼\",\"desc\":\"清蒸鲈鱼教程\","
        + "\"video\":{\"media\":{\"stream\":{"
        + "\"h264\":[{\"format\":\"mp4\",\"masterUrl\":\"\",\"backupUrls\":[\"http://v.xhscdn.com/b1.mp4\"]}],"
        + "\"h265\":[{\"format\":\"mp4\",\"masterUrl\":\"http://v.xhscdn.com/h265.mp4\",\"backupUrls\":[\"https://v.xhscdn.com/h265b.mp4\"]}]}}}}}");
    check(xhsVid.video && xhsVid.videoCandidates().equals(Arrays.asList(
        "https://v.xhscdn.com/b1.mp4", "https://v.xhscdn.com/h265.mp4", "https://v.xhscdn.com/h265b.mp4")),
        "小红书视频收集 backupUrls 与 h265 备用流", xhsVid.videoCandidates().toString());
    Import badVid = new Import();
    badVid.id = "xhs:65abcdef1234567890abcdef";
    badVid.parsePage("{\"note\":{\"noteId\":\"65abcdef1234567890abcdef\",\"type\":\"video\",\"title\":\"清蒸鲈鱼\","
        + "\"video\":{\"media\":{\"stream\":{\"h264\":[{\"format\":\"mp4\",\"masterUrl\":\"https://evil.example.com/a.mp4\"}]}}}}}");
    File tmpVid = Files.createTempFile("fr-vid-fail-", ".mp4").toFile();
    Files.write(tmpVid.toPath(), new byte[] {1, 2, 3, 4});
    expectIoMessage(() -> badVid.downloadVideo(tmpVid, () -> false, s -> {}), "白名单", "downloadVideo 拒绝非白名单视频域名");
    check(!tmpVid.exists(), "downloadVideo 失败时清理半截临时文件", tmpVid.getAbsolutePath());

    // 10. 抖音 aweme 边界隔离 + 抖音视频可读中文提示
    Import dyVid = new Import();
    dyVid.id = "dy:7345678901234567890";
    expectIoMessage(() -> dyVid.parsePage("{\"aweme_detail\":{\"aweme_id\":\"7345678901234567890\",\"desc\":\"红烧肉教学\",\"images\":null,"
        + "\"video\":{\"play_addr\":{\"url_list\":[\"https://v.douyinvod.com/a.mp4\"]}}},"
        + "\"recommend\":[{\"aweme_id\":\"9999999999999999999\",\"images\":[{\"url_list\":[\"https://p3.douyinpic.com/rec.jpg\"]}]}]}"),
        "暂不支持直接导入抖音视频链接", "抖音视频不串抓推荐图且抛出可读中文提示");
    Import dyPic = new Import();
    dyPic.id = "dy:7345678901234567890";
    dyPic.parsePage("{\"recommend\":[{\"aweme_id\":\"1111111111111111111\",\"desc\":\"干扰菜\",\"images\":[{\"url_list\":[\"https://p3.douyinpic.com/wrong.jpg\"]}]}],"
        + "\"aweme_detail\":{\"aweme_id\":\"7345678901234567890\",\"desc\":\"蒜蓉西兰花 #家常菜\",\"images\":[{\"url_list\":[\"https://p3.douyinpic.com/right.jpg\"]}]}}");
    check("蒜蓉西兰花".equals(dyPic.title) && dyPic.photos.equals(Collections.singletonList("https://p3.douyinpic.com/right.jpg")),
        "抖音图文按 aweme 边界精准提取不串抓", dyPic.title + "|" + dyPic.photos);

    // 11. 细分网络与拦截报错
    expectIoMessage(() -> Import.connect(new java.net.URL("https://evil.example.com/x"), false), "白名单", "connect 非白名单域名可读报错");
    expectIoMessage(() -> Import.connect(new java.net.URL("http://www.xiaohongshu.com/explore/1234567890ab"), true), "HTTPS", "connect 非 HTTPS 可读报错");
    check(Import.httpError(403).getMessage().contains("限流") && Import.httpError(429).getMessage().contains("限流"),
        "httpError 403/429 返回限流提示", Import.httpError(429).getMessage());
    Import blocked = new Import();
    blocked.id = "xhs:65abcdef1234567890abcdef";
    expectIoMessage(() -> blocked.parsePage("<html><title>安全限制 - 小红书</title><body>访问过于频繁，请完成安全验证</body></html>"),
        "安全限制", "安全限制拦截页抛出可读中文提示");
    Import loginWall = new Import();
    loginWall.id = "xhs:65abcdef1234567890abcdef";
    expectIoMessage(() -> loginWall.parsePage("<html><title>登录 - 小红书</title><body>请先登录后查看完整内容</body></html>"),
        "登录", "登录墙页面抛出可读中文提示");
  }

  static void checkBuiltinSections() throws Exception {
    JSONArray arr = new JSONArray()
        .put(new JSONObject().put("section", "备菜"))
        .put("洗菜切丁")
        .put("")
        .put(new JSONObject().put("section", "  "))
        .put(123)
        .put(new JSONObject().put("section", "炒制"))
        .put("大火翻炒2分钟");
    List<String[]> actions = new ArrayList<>();
    StringBuilder text = new StringBuilder("\n\n做法：");
    BuiltinRecipes.parseBuiltinSteps(arr, actions, text);
    check(actions.size() == 4
            && "备菜".equals(actions.get(0)[0]) && actions.get(0)[1].isEmpty()
            && actions.get(1)[0].isEmpty() && "洗菜切丁".equals(actions.get(1)[1])
            && "炒制".equals(actions.get(2)[0]) && actions.get(2)[1].isEmpty()
            && actions.get(3)[0].isEmpty() && "大火翻炒2分钟".equals(actions.get(3)[1]),
        "BuiltinRecipes.parseBuiltinSteps 混合阶段与步骤解析", "size=" + actions.size());
    eq(text.toString(), "\n\n做法：\n\n【备菜】\n1. 洗菜切丁\n\n【炒制】\n2. 大火翻炒2分钟",
        "BuiltinRecipes.parseBuiltinSteps 原文阶段格式与连续编号");

    Import.Detail detail = new Import.Detail();
    detail.manualSteps = true;
    detail.steps.addAll(actions);
    List<CookPlan.Step> cooked = CookPlan.parse("测试菜", "", "", detail);
    check(cooked.size() == 2 && "洗菜切丁".equals(cooked.get(0).text) && "大火翻炒2分钟".equals(cooked.get(1).text),
        "CookPlan.parse manualSteps 跳过纯阶段行", "size=" + cooked.size());

    Import.Detail onlyStage = new Import.Detail();
    onlyStage.manualSteps = true;
    onlyStage.foods.add(new String[] {"", "青菜", "200克"});
    onlyStage.steps.add(new String[] {"备菜", ""});
    onlyStage.steps.add(new String[] {"炒制", ""});
    List<CookPlan.Step> fallback = CookPlan.parse("测试菜", "", "", onlyStage);
    check(fallback.size() == 1 && fallback.get(0).text.contains("请参照原菜谱补充做法"),
        "CookPlan.parse 全阶段行安全兜底不崩溃", fallback.isEmpty() ? "empty" : fallback.get(0).text);
  }
}
