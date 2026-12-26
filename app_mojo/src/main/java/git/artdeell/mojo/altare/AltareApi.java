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

    private JSONObject request(String path, JSONObject body) throws Exception {
        HttpsURLConnection http = (HttpsURLConnection) new URL(BASE + path).openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(10000);
            http.setReadTimeout(15000);
            http.setRequestProperty("Authorization", "Bearer " + token);
            http.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                http.setRequestMethod("POST");
                http.setRequestProperty("Content-Type", "application/json");
                http.setDoOutput(true);
                http.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = http.getOutputStream()) { out.write(payload); }
            }
            int code = http.getResponseCode();
            if (code < 200 || code >= 300) throw new Failure(code);
            try (InputStream in = http.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] block = new byte[8192];
                for (int n; (n = in.read(block)) != -1;) {
                    if (data.size() + n > 2 * 1024 * 1024) throw new Failure(413);
                    data.write(block, 0, n);
                }
                JSONObject result = new JSONObject(data.toString("UTF-8"));
                if (code == 202) result.put("queued", true);
                return result;
            }
        } finally { http.disconnect(); }
    }

    static final class Failure extends IOException {
        final int code;
        Failure(int code) { this.code = code; }
    }
}
