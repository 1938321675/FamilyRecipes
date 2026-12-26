package cn.family.cookbook;

import java.util.*;
import java.util.regex.*;

/** 本地食材清单生成：合并明确用量，模糊用量并排保留。 */
final class Shopping {
  private static final String UNIT =
      "kg|千克|公斤|g|克|ml|毫升|l|升|斤|两|大汤勺|汤勺|汤匙|茶勺|茶匙|大勺|小勺|勺|个|只|颗|根|段|片|块|瓣|把|碗|杯|袋|包|瓶|滴|张|条|棵|枚|粒|朵";
  private static final Pattern QTY = Pattern.compile(
      "([0-9]+(?:\\.[0-9]+)?|半|一两|二两|三两|[一二三四五六七八九十]+)\\s*(" + UNIT + ")"
          + "|(适量|少许|少量|若干)",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern LEAD = Pattern.compile(
      "^(?:加入|放进|放入|倒入|淋入|淋|撒入|撒|调入|调|下入|下|加|倒|放|取|用|备|再|把|将|放入少许|后|和|与|及)+");
  private static final String ACT = "切炒煮煎蒸炸拌抓腌下倒放淋撒加翻炒洗焖炖烤盛出沥装至后入开摊热铺取";
  private static final Pattern NON = Pattern.compile(
      "^(?:水|开水|清水|温水|食用油|油|热油|热锅|锅中|锅里|盐|冰糖)?$|.*(?:适量$)|.*(?:出锅|即可|备用|断生|金黄|熟透|表面|两面|火候|颜色|焖煮|大火|小火|中火).*|^.*(?:方法|步骤)$");

  private Shopping() {}

  private static double number(String s) {
    if (s.equals("半")) return 0.5;
    if (s.equals("一两")) return 1;
    if (s.equals("二两")) return 2;
    if (s.equals("三两")) return 3;
    if (s.matches("[0-9.]+")) return Double.parseDouble(s);
    String digits = "一二三四五六七八九";
    if (s.equals("十")) return 10;
    if (s.startsWith("十")) return 10 + digits.indexOf(s.charAt(1)) + 1;
    if (s.endsWith("十")) return (digits.indexOf(s.charAt(0)) + 1) * 10;
    if (s.length() == 3 && s.charAt(1) == '十')
      return (digits.indexOf(s.charAt(0)) + 1) * 10 + digits.indexOf(s.charAt(2)) + 1;
    int i = digits.indexOf(s);
    return i >= 0 ? i + 1 : -1;
  }

  private static String unitKey(String raw) {
    String u = raw.toLowerCase(Locale.ROOT);
    if (u.equals("kg") || u.equals("千克") || u.equals("公斤")) return "克";
    if (u.equals("l") || u.equals("升")) return "毫升";
    if (u.equals("ml")) return "毫升";
    if (u.equals("g")) return "克";
    if (u.equals("两")) return "克";
    if (u.contains("汤勺") || u.equals("汤匙") || u.equals("大勺")) return "勺";
    if (u.equals("茶勺")) return "茶匙";
    return u;
  }

  private static double toBase(double v, String u) {
    return u.equals("克") && (v < 1000) ? v : v; // 换算在 extract 前已归一
  }

  private static String cleanName(String raw) {
    if (raw == null) return "";
    String s = raw.replaceAll("[（(][^）)]*[）)]", "").replaceAll("\\s+", "").trim();
    s = LEAD.matcher(s).replaceFirst("");
    // 去掉前面的修饰语或标点残留，取最后一个顿号/逗号后的成分名。
    int idx = Math.max(s.lastIndexOf('、'), Math.max(s.lastIndexOf('，'), s.lastIndexOf(',')));
    if (idx >= 0) s = s.substring(idx + 1);
    s = s.replaceAll("^(?:少许|适量|大约|约|剩下|剩余|剁碎|切碎|切丁|切丝|切块|切条|切片|洗净|沥干|去皮|去虾线)+", "");
    if (s.startsWith("的")) s = s.substring(1);
    if (s.isEmpty() || s.length() > 8) return "";
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (ACT.indexOf(c) >= 0 && i < s.length() - 2) {
        // 如“土豆丝”“姜丝”含切后字根，只在明显动词结构时舍弃。
        if (c == '切' || c == '炒' || c == '洗' || c == '倒' || c == '放' || c == '加' || c == '翻') return "";
      }
    }
    if (s.matches("^(?:少许|适量|半个|半个)$") || s.matches("^[0-9]+.*")) return "";
    if (s.equals("酱油") || s.length() >= 1) {
      // 排除常见非食材词。
      if (s.matches(".*(?:清水|开水|温水|油温|火候|颜色|浮沫|表面|底部|小饼|面糊状|无干粉状|浓稠|大火|小火|中火|做法|步骤|时间|熟度)$"))
        return "";
      if (s.matches("^(?:鸡|鱼|猪|牛)?肉(?:块|片|丝|丁|末)?") && s.length() > 5) return "";
    }
    return s;
  }

  private static String before(String prefix) {
    if (prefix == null) return "";
    String s = prefix;
    for (int i = s.length() - 1; i >= 0; i--) {
      char c = s.charAt(i);
      if ("、，,；;：:（(「『【 \t".indexOf(c) >= 0) { s = s.substring(i + 1); break; }
    }
    return cleanName(s);
  }

  private static String after(String suffix) {
    if (suffix == null || suffix.isEmpty()) return "";
    int end = 0;
    while (end < suffix.length() && end < 8) {
      char c = suffix.charAt(end);
      if (ACT.indexOf(c) >= 0 || "，,、。；;：:（）()的".indexOf(c) >= 0) break;
      end++;
    }
    return end == 0 ? "" : cleanName(suffix.substring(0, end));
  }

  private static void add(Map<String, LinkedHashMap<String, Double>> nums,
      Map<String, LinkedHashSet<String>> loose, String name, String token, String unit, String vague) {
    if (name.isEmpty() || NON.matcher(name).matches()) return;
    nums.putIfAbsent(name, new LinkedHashMap<>());
    loose.putIfAbsent(name, new LinkedHashSet<>());
    if (vague != null) {
      loose.get(name).add(vague.startsWith("少") || vague.equals("少量") ? "适量" : vague);
      return;
    }
    double v = number(token);
    if (v < 0) return;
    double base = v;
    if (unit.equals("千克") || unit.equals("公斤") || unit.equals("kg")) base = v * 1000;
    else if (unit.equals("升") || unit.equals("l")) base = v * 1000;
    else if (unit.equals("两")) base = v * 50;
    String k = unitKey(unit);
    nums.get(name).put(k, nums.get(name).getOrDefault(k, 0.0) + base);
  }

  private static void parseClause(String clause, boolean inFood, Map<String, LinkedHashMap<String, Double>> nums,
      Map<String, LinkedHashSet<String>> loose) {
    String raw = clause.trim();
    boolean bullet = raw.matches("^[-*•·].*");
    String line = raw.replaceAll("^(?:[-*•·]\\s*|[0-9①-⑳]{1,3}[.、)）｜|]?\\s*)", "").trim();
    if (line.isEmpty()) return;
    line = line.replaceAll("^[①-⑳]\\s*[^\\s]{2,12}\\s+(?=[^\\s])", "");
    if (inFood || bullet) {
      for (String piece : line.split("[，,；;、和与]+")) {
        Matcher m = QTY.matcher(piece.trim());
        if (m.find()) {
          String nm = before(piece.substring(0, m.start()));
          if (nm.isEmpty()) nm = after(piece.substring(m.end()));
          add(nums, loose, nm, m.group(1), m.group(2), m.group(3));
        } else if (piece.trim().matches("[一-龥]{1,8}(?:（可选）|\\(可选\\))?")) {
          add(nums, loose, cleanName(piece.trim()), null, null, "适量");
        }
      }
      return;
    }
    Matcher m = QTY.matcher(line);
    int last = 0;
    while (m.find()) {
      String afterPart = line.substring(m.end());
      String name = nameFor(line, last, m.start(), afterPart);
      add(nums, loose, name, m.group(1), m.group(2), m.group(3));
      last = m.end();
    }
  }

  private static String nameFor(String line, int last, int start, String afterPart) {
    String pre = line.substring(last, start).trim();
    boolean separated = pre.isEmpty() || "、，,；;：:（(和与 \t".indexOf(pre.charAt(pre.length() - 1)) >= 0
        || pre.matches(".*(?:加|放|入|倒|下|撒|淋|用|取)$");
    if (!separated) {
      String left = before(pre);
      if (!left.isEmpty()) return left;
    }
    String right = after(afterPart);
    if (!right.isEmpty()) return right;
    return separated ? "" : before(pre);
  }

  static List<String[]> build(List<String> texts) {
    Map<String, LinkedHashMap<String, Double>> nums = new LinkedHashMap<>();
    Map<String, LinkedHashSet<String>> loose = new LinkedHashMap<>();
    if (texts == null) return new ArrayList<>();
    for (String text : texts) {
      if (text == null || text.trim().isEmpty()) continue;
      boolean inFood = false;
      for (String raw : text.split("[\\r\\n]+")) {
        String t = raw.trim();
        if (t.isEmpty()) continue;
        boolean heading = t.matches("^(?:[一二三四五六七八九十0-9]+[、.．]\\s*)?(食材准备|准备食材|所需食材|食材|用料|材料|主料|配料|辅料|调料|调味料|腌料)\\s*(?:[：:](.*))?$");
        if (heading) {
          inFood = true;
          String inline = t.replaceFirst(".*[：:]", "");
          if (t.contains("：") || t.contains(":")) parseClause(inline, true, nums, loose);
          continue;
        }
        if (t.matches("^(?:[一二三四五六七八九十0-9]+[、.．]\\s*)?(制作步骤|烹饪步骤|做法步骤|详细步骤|步骤|做法|制作方法|制作过程|小贴士|注意事项|温馨提示).*$")) {
          inFood = false;
          continue;
        }
        parseClause(t, inFood, nums, loose);
      }
    }
    List<String[]> out = new ArrayList<>();
    for (Map.Entry<String, LinkedHashMap<String, Double>> e : nums.entrySet()) {
      List<String> parts = new ArrayList<>();
      for (Map.Entry<String, Double> en : e.getValue().entrySet()) {
        if (en.getValue() <= 0) continue;
        String val = new java.math.BigDecimal(en.getValue()).stripTrailingZeros().toPlainString();
        parts.add(val + en.getKey());
      }
      for (String s : loose.get(e.getKey())) {
        if (!s.isEmpty() && !parts.contains(s)) parts.add(s);
      }
      if (!parts.isEmpty()) out.add(new String[] {e.getKey(), join(parts)});
    }
    return out;
  }

  private static String join(List<String> list) {
    StringBuilder sb = new StringBuilder();
    for (String s : list) {
      if (sb.length() > 0) sb.append('、');
      sb.append(s);
    }
    return sb.toString();
  }
}
