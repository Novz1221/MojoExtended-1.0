package git.artdeell.mojo.altare;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;

/** Team token API. Only call from the panel's serial worker. */
final class AltareApi {
    private static final String BASE = "https://console.altare.gg/api";
    private final String token;
    private final Set<String> scopes = new HashSet<>();
    private String servers;
    String team;

    AltareApi(String token) { this.token = token; }

    JSONArray connect() throws Exception {
        JSONObject self = request("/api-tokens/self", null);
        JSONObject tenant = self.getJSONObject("team");
        team = tenant.getString("name");
        servers = "/tenants/" + Uri.encode(tenant.getString("id")) + "/servers";
        JSONArray permissions = self.getJSONArray("scopes");
        scopes.clear();
        for (int i = 0; i < permissions.length(); i++) scopes.add(permissions.getString(i));
        return request(servers, null).getJSONArray("items");
    }

    boolean can(String scope) { return scopes.contains("servers:" + scope); }

    JSONObject get(String server, String path) throws Exception {
        return request(servers + "/" + Uri.encode(server) + path, null);
    }

    JSONObject post(String server, String path, JSONObject body) throws Exception {
        return request(servers + "/" + Uri.encode(server) + path, body);
    }

    /** Multipart upload to the short-lived URL returned by /files/uploads/url. */
    void upload(String targetUrl, String filename, android.net.Uri source, android.content.ContentResolver resolver) throws Exception {
        String boundary = "mojo" + System.nanoTime();
        URL url = new URL(targetUrl);
        java.net.HttpURLConnection http = (java.net.HttpURLConnection) url.openConnection();
        try {
            http.setInstanceFollowRedirects(true);
            http.setUseCaches(false);
            http.setConnectTimeout(15000);
            http.setReadTimeout(60000);
            http.setRequestMethod("POST");
            http.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            http.setDoOutput(true);
            http.setChunkedStreamingMode(65536);
            try (OutputStream out = http.getOutputStream();
                 InputStream in = resolver.openInputStream(source)) {
                if (in == null) throw new IOException("Cannot read selected file");
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\""
                        + filename.replace("\"", "") + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                byte[] block = new byte[65536];
                for (int n; (n = in.read(block)) != -1;) out.write(block, 0, n);
                out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int code = http.getResponseCode();
            if (code < 200 || code >= 300) throw new Failure(code);
        } finally { http.disconnect(); }
    }

    // Altare's documented on-demand command: February 31 never triggers automatically.
    boolean sendCommand(String server, String command) throws Exception {
        JSONObject schedule = post(server, "/schedules", new JSONObject()
                .put("name", "Mojo Console " + System.currentTimeMillis())
                .put("minute", "0").put("hour", "0").put("day_of_month", "31")
                .put("month", "2").put("day_of_week", "*").put("is_active", true));
        if (schedule.optJSONObject("schedule") != null) schedule = schedule.getJSONObject("schedule");
        long key = schedule.getLong("id");
        String path = "/schedules/" + key;
        boolean submitted = false;
        try {
            post(server, path + "/tasks", new JSONObject().put("action", "command")
                    .put("payload", command).put("time_offset", 0));
            post(server, path + "/run", new JSONObject());
            submitted = true;
        } finally {
            if (!submitted) removeSchedule(server, path);
        }
        // Never delete a task while Altare still has it queued. Never replay a POST.
        try {
            for (int attempt = 0; attempt < 3; attempt++) {
                Thread.sleep(1000L << attempt);
                JSONArray schedules = get(server, "/schedules").getJSONArray("items");
                for (int i = 0; i < schedules.length(); i++) {
                    JSONObject s = schedules.getJSONObject(i);
                    if (s.optLong("id") != key) continue;
                    if (!s.isNull("lastRunAt") && !s.optBoolean("isProcessing", true)) {
                        return removeSchedule(server, path);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) { /* The run was accepted even if cleanup failed. */ }
        return false;
    }

    private boolean removeSchedule(String server, String path) {
        try {
            request(servers + "/" + Uri.encode(server) + path, null, "DELETE");
            return true;
        } catch (Exception ignored) { return false; }
    }

    private JSONObject request(String path, JSONObject body) throws Exception {
        return request(path, body, body == null ? "GET" : "POST");
    }

    private JSONObject request(String path, JSONObject body, String method) throws Exception {
        HttpsURLConnection http = (HttpsURLConnection) new URL(BASE + path).openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(10000);
            http.setReadTimeout(15000);
            http.setRequestProperty("Authorization", "Bearer " + token);
            http.setRequestProperty("Accept", "application/json");
            http.setRequestMethod(method);
            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                http.setRequestProperty("Content-Type", "application/json");
                http.setDoOutput(true);
                http.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = http.getOutputStream()) { out.write(payload); }
            }
            int code = http.getResponseCode();
            if (code < 200 || code >= 300) throw new Failure(code);
            String response = code == 204 ? "" : read(http).trim();
            JSONObject result = response.isEmpty() ? new JSONObject() : new JSONObject(response);
            if (code == 202) result.put("queued", true);
            return result;
        } finally { http.disconnect(); }
    }

    // Public catalog requests never carry the team token.
    static String catalog(String path) throws Exception {
        HttpsURLConnection http = (HttpsURLConnection) new URL("https://api.modrinth.com/v2/" + path).openConnection();
        try {
            http.setConnectTimeout(10000);
            http.setReadTimeout(15000);
            http.setInstanceFollowRedirects(false);
            http.setRequestProperty("User-Agent", "Novz1221/MojoExtended/1.0.1 (github.com/Novz1221/MojoExtended-1.0)");
            if (http.getResponseCode() != 200) throw new IOException();
            return read(http);
        } finally { http.disconnect(); }
    }

    private static String read(HttpsURLConnection http) throws IOException {
        try (InputStream in = http.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] block = new byte[8192];
                for (int n; (n = in.read(block)) != -1;) {
                    if (data.size() + n > 2 * 1024 * 1024) throw new Failure(413);
                    data.write(block, 0, n);
                }
                return data.toString("UTF-8");
        }
    }

    static final class Failure extends IOException {
        final int code;
        Failure(int code) { this.code = code; }
    }
}
