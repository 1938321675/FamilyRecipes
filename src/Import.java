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

  static List<String> steps(String text) {
    List<String> out = new ArrayList<>();
    Matcher m =
        Pattern.compile(
                "(?m)^[ \\t]*(?:步骤[ \\t]*)?([①-⑳]|[0-9]{1,2}(?:[.．、:：)）]|\\uFE0F?\\u20E3))[ \\t]*([^\\r\\n]+)")
            .matcher(text);
    while (m.find()) {
      String n = m.group(1);
      int k =
          n.charAt(0) >= '①' ? n.charAt(0) - '①' + 1 : Integer.parseInt(n.replaceAll("[^0-9]", ""));
      if (k != out.size() + 1) return Collections.emptyList();
      out.add(m.group(2).trim());
    }
    return out.size() < 2 ? Collections.emptyList() : out;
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
