package cn.family.cookbook;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.json.*;

// 固定目标 GitHub 私有仓库请求与同步元数据工具；不持久化或记录令牌，不跟随重定向。
final class LearningCloud {
  static final String REPO = "1938321675/FamilyRecipes-Learning", BRANCH = "main";
  static final String MODEL_PATH = "models/latest.json";
  static final String API_ROOT = "https://api.github.com/repos/" + REPO;
  static final int MAX_ZIP = 12 * 1024 * 1024, MAX_JSON = 4 * 1024 * 1024;
  static final int MAX_JSON_TOTAL = 32 * 1024 * 1024;
  private static final int MAX_META = 4 * 1024 * 1024;
  private static final SecureRandom RNG = new SecureRandom();
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private LearningCloud() {}
  static final class AuthException extends IOException { AuthException(String m) { super(m); } }
  static final class Response {
    final int code; final String body, rateLimitRemaining;
    Response(int c, String b) { this(c, b, null); }
    Response(int c, String b, String r) { code = c; body = b; rateLimitRemaining = r; }
  }
  static final class SyncDelta { final int added, removed; SyncDelta(int a, int r) { added = a; removed = r; } int total() { return added + removed; } }
  static String sha256(String text) {
    try { return hex(MessageDigest.getInstance("SHA-256").digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8))); }
    catch (Exception e) { throw new IllegalStateException("SHA-256 不可用", e); }
  }
  static String newDeviceId() { byte[] b = new byte[16]; RNG.nextBytes(b); return hex(b); }
  static boolean validDeviceId(String id) { return id != null && id.matches("[0-9a-f]{32}"); }
  static String cleanToken(String raw) throws IOException {
    String token = raw == null ? "" : raw.trim();
    if (token.isEmpty()) throw new IOException("请输入 GitHub 细粒度令牌");
    for (int i = 0; i < token.length(); i++) { char c = token.charAt(i); if (c <= 0x20 || c >= 0x7f) throw new IOException("令牌包含无效字符"); }
    return token;
  }
  static SyncDelta diff(Collection<String> last, Collection<String> current) {
    Map<String, Integer> oldMap = count(last), curMap = count(current);
    int added = 0, removed = 0;
    for (Map.Entry<String, Integer> e : curMap.entrySet()) added += Math.max(0, e.getValue() - oldMap.getOrDefault(e.getKey(), 0));
    for (Map.Entry<String, Integer> e : oldMap.entrySet()) removed += Math.max(0, e.getValue() - curMap.getOrDefault(e.getKey(), 0));
    return new SyncDelta(added, removed);
  }
  private static Map<String, Integer> count(Collection<String> items) {
    Map<String, Integer> map = new HashMap<>();
    if (items != null) for (String s : items) if (s != null && !s.isEmpty()) map.put(s, map.getOrDefault(s, 0) + 1);
    return map;
  }

  static void verifyRepo(String repoJson) throws IOException {
    try {
      JSONObject o = new JSONObject(repoJson);
      boolean isPrivate = o.opt("private") instanceof Boolean && o.getBoolean("private");
      if (!REPO.equals(o.optString("full_name", "")) || !isPrivate)
        throw new IOException("目标仓库校验失败：不是预期的私有仓库");
    } catch (JSONException e) { throw new IOException("仓库元数据格式无效"); }
  }

  static String findDatasetSha(String listJson, String fileName) throws IOException {
    try {
      JSONArray arr = new JSONArray(listJson);
      for (int i = 0; i < arr.length(); i++) {
        JSONObject item = arr.optJSONObject(i);
        if (item == null || !fileName.equals(item.optString("name", ""))) continue;
        if (!"file".equals(item.optString("type", ""))) throw new IOException("云端同名路径不是文件");
        String sha = item.optString("sha", "").trim();
        if (!sha.matches("[0-9a-fA-F]{40}")) throw new IOException("云端文件校验信息无效");
        return sha;
      }
      return null;
    } catch (JSONException e) { throw new IOException("云端目录列表格式无效"); }
  }

  static String datasetPath(String deviceId) throws IOException {
    if (!validDeviceId(deviceId)) throw new IOException("本机上传标识无效");
    return "datasets/" + deviceId + ".zip";
  }

  static JSONObject buildPutBody(String deviceId, byte[] zip, String oldSha) throws IOException, JSONException {
    datasetPath(deviceId);
    if (zip == null || zip.length > MAX_ZIP) throw new IOException("训练包超过 12 MB 上限，请取消附带原图后重试");
    JSONObject body = new JSONObject().put("message", "Update dataset " + deviceId)
        .put("branch", BRANCH).put("content", Base64.getEncoder().encodeToString(zip));
    if (oldSha != null && !oldSha.isEmpty()) body.put("sha", oldSha);
    return body;
  }

  static String errorMessage(int code) { return errorMessage(code, "读写"); }
  static String errorMessage(int code, String perm) {
    return code == 401 ? "令牌无效或已过期，请重新输入"
        : code == 403 ? "权限不足（需该仓库 Contents " + perm + "权限）或触发限流"
        : code == 404 ? "未找到目标私有仓库或分支"
        : code == 409 || code == 422 ? "云端文件已变化或提交冲突，请重试"
        : "GitHub 请求失败（HTTP " + code + "）";
  }

  private static String briefError(String body) {
    if (body == null || body.isEmpty()) return "";
    try {
      String msg = new JSONObject(body).optString("message", "").replaceAll("[\\r\\n\\t]+", " ").trim();
      return msg.length() > 120 ? msg.substring(0, 120) + "…" : msg;
    } catch (JSONException e) { return ""; }
  }

  static boolean isRateLimited(Response res) {
    if (res == null || res.code != 403) return false;
    if ("0".equals(res.rateLimitRemaining == null ? "" : res.rateLimitRemaining.trim())) return true;
    String msg = briefError(res.body).toLowerCase(Locale.ROOT);
    return msg.contains("rate limit");
  }

  static String errorMessage(Response res) { return errorMessage(res, "读写"); }
  static String errorMessage(Response res, String perm) {
    if (res == null) return "GitHub 请求失败";
    if (res.code == 401) return errorMessage(401, perm);
    String brief = briefError(res.body);
    if (res.code == 403) {
      if (isRateLimited(res)) return "GitHub 触发请求限流，请稍后重试" + (brief.isEmpty() ? "" : "（" + brief + "）");
      return "权限不足（需该仓库 Contents " + perm + "权限）" + (brief.isEmpty() ? "" : "：" + brief);
    }
    return errorMessage(res.code, perm) + (brief.isEmpty() ? "" : "：" + brief);
  }

  static Response request(String method, String subPath, byte[] body, String token,
      int maxResp, Consumer<HttpURLConnection> connSink) throws IOException {
    return request(method, subPath, body, "application/vnd.github+json", token, maxResp, connSink);
  }

  static Response request(String method, String subPath, byte[] body, String accept, String token,
      int maxResp, Consumer<HttpURLConnection> connSink) throws IOException {
    if (!"GET".equals(method) && !"PUT".equals(method)) throw new IOException("不支持的请求方法");
    String clean = cleanToken(token);
    if (subPath == null || (!subPath.isEmpty() && (!subPath.startsWith("/") || subPath.contains("://")
        || subPath.contains("..") || subPath.contains("@") || subPath.contains("\\")
        || !subPath.matches("/[A-Za-z0-9._/?=&%-]+")))) throw new IOException("不支持的仓库请求路径");
    URL url = new URL(API_ROOT + subPath);
    if (!"https".equalsIgnoreCase(url.getProtocol()) || !"api.github.com".equalsIgnoreCase(url.getHost())
        || url.getPort() != -1 || url.getUserInfo() != null || !url.getPath().startsWith("/repos/" + REPO))
      throw new IOException("拒绝访问非固定目标地址");
    HttpURLConnection c = (HttpURLConnection) url.openConnection();
    if (connSink != null) connSink.accept(c);
    try {
      c.setRequestMethod(method); c.setInstanceFollowRedirects(false); c.setUseCaches(false);
      c.setConnectTimeout(10000); c.setReadTimeout(30000);
      c.setRequestProperty("Accept", accept);
      c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
      c.setRequestProperty("User-Agent", "FamilyRecipes/1.0 (Android)");
      c.setRequestProperty("Authorization", "Bearer " + clean);
      if (body != null) {
        c.setDoOutput(true); c.setFixedLengthStreamingMode(body.length);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream out = c.getOutputStream()) { out.write(body); }
      }
      int code = c.getResponseCode();
      if (code >= 300 && code < 400) throw new IOException("服务器返回重定向，已拒绝发送令牌");
      String rem = c.getHeaderField("X-RateLimit-Remaining");
      if (code < 200 || code >= 300) {
        String errBody = "";
        InputStream err = c.getErrorStream();
        if (err != null) {
          try { errBody = new String(Import.read(err, Math.min(maxResp, 4096)), StandardCharsets.UTF_8); }
          catch (IOException ignored) {}
        }
        return new Response(code, errBody, rem);
      }
      try { return new Response(code, new String(Import.read(c.getInputStream(), maxResp), StandardCharsets.UTF_8), rem); }
      catch (IOException e) { throw new IOException("响应超过大小上限或读取中断"); }
    } finally { if (connSink != null) connSink.accept(null); c.disconnect(); }
  }

  static String fetchLatestModel(String token, AtomicBoolean cancelled, Consumer<HttpURLConnection> connSink) throws IOException {
    checkCancel(cancelled);
    Response repo = request("GET", "", null, "application/vnd.github+json", token, MAX_META, connSink);
    if (repo.code == 401) throw new AuthException(errorMessage(repo, "只读"));
    if (repo.code != 200) throw new IOException(errorMessage(repo, "只读"));
    verifyRepo(repo.body);
    checkCancel(cancelled);
    Response raw = request("GET", "/contents/" + MODEL_PATH + "?ref=" + BRANCH, null,
        "application/vnd.github.raw", token, MAX_META, connSink);
    if (raw.code == 404) return null;
    if (raw.code == 401) throw new AuthException(errorMessage(raw, "只读"));
    if (raw.code != 200) throw new IOException(errorMessage(raw, "只读"));
    return raw.body;
  }

  static void uploadDataset(String deviceId, byte[] zip, String token,
      AtomicBoolean cancelled, Consumer<HttpURLConnection> connSink) throws IOException {
    String path = datasetPath(deviceId);
    checkCancel(cancelled);
    Response repo = request("GET", "", null, token, MAX_META, connSink);
    if (repo.code == 401) throw new AuthException(errorMessage(repo));
    if (repo.code != 200) throw new IOException(errorMessage(repo));
    verifyRepo(repo.body);
    for (int attempt = 0; attempt < 2; attempt++) {
      checkCancel(cancelled);
      Response list = request("GET", "/contents/datasets?ref=" + BRANCH, null, token, MAX_META, connSink);
      if (list.code == 401) throw new AuthException(errorMessage(list));
      if (list.code != 404 && list.code != 200) throw new IOException(errorMessage(list));
      String oldSha = list.code == 404 ? null : findDatasetSha(list.body, deviceId + ".zip");
      byte[] putBytes;
      try { putBytes = buildPutBody(deviceId, zip, oldSha).toString().getBytes(StandardCharsets.UTF_8); }
      catch (JSONException e) { throw new IOException("构造上传请求失败"); }
      checkCancel(cancelled);
      Response put = request("PUT", "/contents/" + path, putBytes, token, MAX_META, connSink);
      if (put.code == 200 || put.code == 201) return;
      if (put.code == 401) throw new AuthException(errorMessage(put));
      if (put.code == 409 && attempt == 0) continue;
      throw new IOException(errorMessage(put));
    }
  }

  private static void checkCancel(AtomicBoolean cancelled) throws IOException {
    if ((cancelled != null && cancelled.get()) || Thread.currentThread().isInterrupted())
      throw new IOException("已取消上传");
  }

  private static String hex(byte[] data) {
    char[] out = new char[data.length * 2];
    for (int i = 0; i < data.length; i++) { int v = data[i] & 0xff; out[i * 2] = HEX[v >>> 4]; out[i * 2 + 1] = HEX[v & 0x0f]; }
    return new String(out);
  }
}
