package cn.family.cookbook;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

final class Import {
  String title = "", text = "", source = "", id = "";
  final List<String> photos = new ArrayList<>();

  static String link(String s) {
    Matcher m = Pattern.compile("https?://[a-zA-Z0-9./_?&=%+~:#@!-]+").matcher(s);
    return m.find() ? m.group().replaceAll("[.!]+$", "") : "";
  }

  static boolean domain(String host, String... suffixes) {
    for (String s : suffixes) if (host.equals(s) || host.endsWith("." + s)) return true;
    return false;
  }

  static byte[] read(InputStream stream, int limit) throws IOException {
    try (InputStream in = stream;
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buf = new byte[16384];
      int n;
      while ((n = in.read(buf)) != -1) {
        if (Thread.currentThread().isInterrupted() || out.size() + n > limit)
          throw new IOException();
        out.write(buf, 0, n);
      }
      return out.toByteArray();
    }
  }

  byte[] get(String address, boolean photo) throws Exception {
    URL u = new URL(address.replaceFirst("^http:", "https:"));
    for (int i = 0; i < 7; i++) {
      String h = u.getHost().toLowerCase(Locale.ROOT);
      boolean ok =
          photo
              ? domain(
                  h,
                  "xhscdn.com",
                  "douyinpic.com",
                  "byteimg.com",
                  "douyinstatic.com",
                  "douyincdn.com",
                  "byteimg.com.cn")
              : domain(h, "xiaohongshu.com", "xhslink.com", "douyin.com", "iesdouyin.com");
      if (!ok
          || !u.getProtocol().equals("https")
          || u.getUserInfo() != null
          || u.getPort() != -1
          || !h.matches("[a-z0-9.-]+")) throw new IOException();
      HttpURLConnection c = (HttpURLConnection) u.openConnection();
      c.setConnectTimeout(9000);
      c.setReadTimeout(14000);
      c.setInstanceFollowRedirects(false);
      try {
        c.setRequestProperty("User-Agent", "FamilyRecipes/1.0 (Android)");
        int code = c.getResponseCode();

        if (code >= 300 && code < 400) {
          u = new URL(u, c.getHeaderField("Location"));
          continue;
        }
        if (code != 200) throw new IOException();
        if (!photo) {
          Matcher key =
              Pattern.compile("/(?:item|explore|note|slides|video)/([a-f0-9]{12,32})(?:/|$)")
                  .matcher(u.getPath());
          if (key.find()) id = (h.endsWith("douyin.com") ? "dy:" : "xhs:") + key.group(1);
        }
        return read(c.getInputStream(), photo ? 12582912 : 6291456);
      } finally {
        c.disconnect();
      }
    }
    throw new IOException();
  }

  static String value(String html, String key) throws Exception {
    Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"").matcher(html);
    if (!m.find()) return "";
    return new JSONTokener(html.substring(m.end() - 1)).nextValue().toString();
  }

  void load(String url) throws Exception {
    source = url;
    String s = new String(get(url, false), "UTF-8");
    if (id.startsWith("dy:")) {
      Matcher a =
          Pattern.compile("\"(?:aweme_id|awemeId)\"\\s*:\\s*\"?" + id.substring(3)).matcher(s);
      if (!a.find()) throw new IOException();
      s = s.substring(a.start());
      text = value(s, "desc");
      title = text.split("[#\\n]", 2)[0].trim();
    } else {
      if (!id.startsWith("xhs:")) throw new IOException();
      Matcher t = Pattern.compile("<title[^>]*>([^<]+)</title>").matcher(s);
      if (t.find()) title = t.group(1).replaceFirst("\\s*-\\s*(小红书|rednote)$", "").trim();
      if (title.isEmpty() || title.equals("小红书") || title.equalsIgnoreCase("rednote"))
        title = value(s, "title");
      text = value(s, "desc").replace("[话题]", "");
    }
    boolean dy = id.startsWith("dy:");
    Matcher list =
        Pattern.compile(dy ? "\"images\"\\s*:\\s*\\[" : "\"imageList\"\\s*:\\s*\\[").matcher(s);
    if (!list.find()) throw new IOException();
    JSONArray arr = (JSONArray) new JSONTokener(s.substring(list.end() - 1)).nextValue();
    for (int i = 0; i < arr.length() && i < 40; i++) {
      JSONObject item = arr.getJSONObject(i);
      JSONArray choices = item.optJSONArray("url_list");
      if (choices == null) choices = item.optJSONArray("urlList");
      photos.add(
          dy
              ? (choices == null ? "" : choices.optString(0))
              : item.optString("urlDefault", item.optString("url")));
    }
    if (photos.isEmpty() || title.contains("登录")) throw new IOException();
    if (title.isEmpty()) title = "图文菜谱";
  }

  private static final String HEADING = "^(?:[一二三四五六七八九十0-9]+[、.．]\\s*)?【?";
  private static final Pattern FOOD = Pattern.compile(HEADING
      + "(食材准备|准备食材|所需食材|食材|用料|材料|主料|配料|辅料|调料|调味料|腌料)】?\\s*(?:[：:]\\s*(.*))?$");
  private static final Pattern METHOD = Pattern.compile(HEADING
      + "(?:制作步骤|烹饪步骤|做法步骤|详细步骤|步骤|做法|制作方法|制作过程)】?\\s*[：:]?$");
  private static final Pattern END = Pattern.compile(HEADING
      + "(?:小贴士|小技巧|注意事项|温馨提示|提示|小窍门|总结|Tips)】?(?:[：:].*)?$|^#.*", Pattern.CASE_INSENSITIVE);
  private static final Pattern AMOUNT = Pattern.compile(
      "^(.+?)\\s*[：:]?\\s*((?:适量|少许|少量|若干|[0-9一二三四五六七八九十两半./~-]+\\s*"
          + "(?:kg|ml|g|l|千克|公斤|毫升|[克斤两个只颗根段片块瓣朵把碗杯袋包瓶滴张条棵枚粒升]|[大小汤茶]?勺))"
          + "(?:\\s*[（(].*[）)])?)$", Pattern.CASE_INSENSITIVE);

  static List<String[]> ingredients(String text) {
    List<String[]> out = new ArrayList<>();
    String group = null;
    if (text == null) return out;
    for (String raw : text.split("[\\r\\n]+")) {
      String line = raw.trim();
      if (line.isEmpty()) continue;
      if (METHOD.matcher(line).matches() || END.matcher(line).matches()) break;
      Matcher food = FOOD.matcher(line);
      if (food.matches()) {
        group = food.group(1);
        if (group.contains("食材") || group.equals("用料") || group.equals("材料")) group = "";
        line = food.group(2);
        if (line == null) continue;
      }
      if (group == null) continue;
      if (STEP.matcher(line).matches()) break;
      line = line.replaceFirst("^[*•·-]\\s*", "");
      for (String item : line.split("[，,、；;]")) {
        item = item.trim();
        if (item.isEmpty() || item.length() > 32 || item.matches(".*[。！？].*")) continue;
        Matcher amount = AMOUNT.matcher(item);
        if (amount.matches()) out.add(new String[] {group, amount.group(1).trim(), amount.group(2)});
        else if (item.length() <= 12) out.add(new String[] {group, item, ""});
      }
    }
    return out;
  }

  private static final Pattern STEP = Pattern.compile(
      "^(?:步骤\\s*)?(?:第([一二三四五六七八九十0-9]+)步|([①-⑳])|"
          + "([0-9]{1,2})(?:[.．](?![0-9])|[、:：)）]|\\uFE0F?\\u20E3|(?=\\s*[|｜])))"
          + "\\s*([|｜:：]?)\\s*(.*)$");

  private static int stepNumber(Matcher m) {
    if (m.group(2) != null) return m.group(2).charAt(0) - '①' + 1;
    if (m.group(3) != null) return Integer.parseInt(m.group(3));
    String n = m.group(1);
    if (n.matches("[0-9]{1,2}")) return Integer.parseInt(n);
    String digits = "一二三四五六七八九十";
    if (n.length() == 1) return digits.indexOf(n) + 1;
    if (n.matches("十[一二三四五六七八九]")) return 11 + digits.indexOf(n.charAt(1));
    return n.equals("二十") ? 20 : -1;
  }

  static List<String[]> cooking(String text) {
    List<String[]> out = new ArrayList<>();
    if (text == null) return out;
    String[] lines = text.split("[\\r\\n]+");
    int start = 0;
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].trim();
      if (METHOD.matcher(line).matches()) {
        if (start != 0) return Collections.emptyList();
        start = i + 1;
      }
    }
    // 没有做法章节时，普通编号也可能是菜名目录。
    if (start == 0 && Pattern.compile("合集|[0-9二三四五六七八九十]+(?:道|款|种)").matcher(text).find())
      return out;
    String title = "";
    StringBuilder body = new StringBuilder();
    int expected = 1;
    boolean explicit = start > 0;
    for (int i = start; i < lines.length; i++) {
      String line = lines[i].trim();
      if (line.isEmpty()) continue;
      if (END.matcher(line).matches()) break;
      if (FOOD.matcher(line).matches()) {
        if (expected > 1) return Collections.emptyList();
        continue;
      }
      Matcher m = STEP.matcher(line);
      if (m.matches()) {
        if (expected > 1) addStep(out, title, body);
        if (stepNumber(m) != expected++) return Collections.emptyList();
        boolean heading = "|".equals(m.group(4)) || "｜".equals(m.group(4));
        explicit |= heading || m.group(1) != null || line.startsWith("步骤");
        title = heading ? m.group(5) : "";
        body.setLength(0);
        if (!heading) body.append(m.group(5));
      } else if (expected > 1) {
        if (body.length() > 0) body.append('\n');
        body.append(line);
      }
    }
    if (expected > 1) addStep(out, title, body);
    if (out.size() != expected - 1) return Collections.emptyList();
    if (!explicit) {
      if (out.size() < 2) return Collections.emptyList();
      boolean action = false;
      for (String[] step : out) {
        if (step[1].matches("(?s)^[^\\s，。；：:]{2,16}[：: ].+")) return Collections.emptyList();
        action |= step[1].matches("(?s).*(洗|切|放|加|倒|搅|焯|腌|装盘|出锅|翻炒|备用|分钟|烧开|煮熟|备料).*");
      }
      if (!action) return Collections.emptyList();
    }
    return out;
  }

  private static void addStep(List<String[]> out, String title, StringBuilder body) {
    if (body.length() > 0) out.add(new String[] {title, body.toString()});
    else if (!title.isEmpty()) out.add(new String[] {"", title});
  }

  // 编号连续、标题和菜名都有合集特征时才按菜拆，避免把一道菜的步骤误判为多道菜。
  static List<String[]> dishes(String title, String text) {
    List<String[]> out = new ArrayList<>();
    Matcher count = Pattern.compile("(\\d{1,2})\\s*(?:种|道|款)").matcher(title);
    if (!count.find()) return out;
    Matcher m =
        Pattern.compile(
                "(?m)^[ \\t]*([①-⑳]|\\d{1,2}[、.．)])[ \\t]*([^\\s，。；：:]{2,16})[ \\t：:]+([^\\r\\n]{6,})")
            .matcher(text);
    while (m.find()) {
      String n = m.group(1);
      int k =
          n.charAt(0) >= '①'
              ? n.charAt(0) - '①' + 1
              : Integer.parseInt(n.substring(0, n.length() - 1));
      if (k != out.size() + 1) return Collections.emptyList();
      out.add(new String[] {m.group(2), m.group(3)});
    }
    return out.size() > 1 && out.size() == Integer.parseInt(count.group(1))
        ? out
        : Collections.emptyList();
  }
}
