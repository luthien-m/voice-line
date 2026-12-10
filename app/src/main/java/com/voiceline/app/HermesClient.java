package com.voiceline.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

final class HermesClient {
    static URI endpoint(String raw) {
        URI uri = URI.create(raw.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() > 65535 || uri.getPort() == 0) {
            throw new IllegalArgumentException("Enter a trusted HTTPS API server URL");
        }
        String base = uri.toASCIIString().replaceFirst("/+$", "");
        String path = uri.getRawPath().replaceFirst("/+$", "");
        if (path.endsWith("/v1/responses")) return URI.create(base);
        return URI.create(base + (path.endsWith("/v1") ? "/responses" : "/v1/responses"));
    }

    static JSONObject request(String text, String previous) throws JSONException {
        JSONObject body = new JSONObject().put("input", text).put("stream", false).put("store", true);
        if (previous != null) body.put("previous_response_id", previous);
        return body;
    }

    static final class Reply {
        final String id, text;
        Reply(String id, String text) { this.id = id; this.text = text; }
    }

    static Reply reply(String body) throws JSONException, IOException {
        JSONObject response = new JSONObject(body);
        if (!"completed".equals(response.optString("status"))) throw new IOException("Hermes did not complete this turn.");
        String id = response.getString("id");
        StringBuilder text = new StringBuilder();
        JSONArray output = response.getJSONArray("output");
        for (int i = 0; i < output.length(); i++) {
            JSONObject item = output.getJSONObject(i);
            if (!"message".equals(item.optString("type")) || !"assistant".equals(item.optString("role"))) continue;
            JSONArray parts = item.getJSONArray("content");
            for (int j = 0; j < parts.length(); j++) {
                JSONObject part = parts.getJSONObject(j);
                if ("output_text".equals(part.optString("type"))) {
                    if (text.length() > 0) text.append('\n');
                    text.append(part.getString("text"));
                }
            }
        }
        if (id.trim().isEmpty()) throw new IOException("Hermes returned no response ID.");
        return new Reply(id, text.toString().trim().isEmpty() ? "Hermes returned no spoken text." : text.toString());
    }

    static Reply send(URI endpoint, String password, String text, String previous) throws IOException, JSONException {
        if (password.isEmpty() || password.chars().anyMatch(c -> c <= 32 || c > 126)) {
            throw new IOException("Enter the Hermes API key as the password.");
        }
        HttpsURLConnection connection = (HttpsURLConnection) endpoint.toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(240_000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + password);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            byte[] payload = request(text, previous).toString().getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(payload.length);
            try (var out = connection.getOutputStream()) { out.write(payload); }
            int status = connection.getResponseCode();
            if (status == 401 || status == 403) throw new IOException("Hermes rejected the password.");
            if (status == 404) throw new IOException(previous == null ? "Hermes API not found at this URL." : "Hermes could not find this conversation. Start a new chat.");
            if (status < 200 || status >= 300) throw new IOException("Hermes returned HTTP " + status + ".");
            try (InputStream in = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Hermes turn cancelled.");
                    if (bytes.size() + n > 2_000_000) throw new IOException("Hermes reply exceeds the size limit.");
                    bytes.write(buffer, 0, n);
                }
                return reply(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally { connection.disconnect(); }
    }
}
