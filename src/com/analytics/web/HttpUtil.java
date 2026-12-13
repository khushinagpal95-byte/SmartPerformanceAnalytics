package com.analytics.web;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Small shared helpers for reading requests and sending answers. */
final class HttpUtil {
    private HttpUtil() {
    }

    static void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    static void sendJson(HttpExchange ex, int status, Object json) throws IOException {
        send(ex, status, "application/json; charset=utf-8", String.valueOf(json));
    }

    static void sendError(HttpExchange ex, int status, String text) throws IOException {
        sendJson(ex, status, Json.obj().str("error", text));
    }

    static void sendMessage(HttpExchange ex, String text) throws IOException {
        sendJson(ex, 200, Json.obj().str("message", text));
    }

    /** Sends text/CSV; with ?download=1 the browser saves it as a file. */
    static void sendFile(HttpExchange ex, String body, String type, String fileName, Map<String, String> p)
            throws IOException {
        if ("1".equals(p.get("download"))) {
            ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
        }
        send(ex, 200, type + "; charset=utf-8", body);
    }

    /** Value of one cookie from the Cookie header, or null. */
    static String cookie(HttpExchange ex, String name) {
        String header = ex.getRequestHeaders().getFirst("Cookie");
        if (header == null) {
            return null;
        }
        for (String part : header.split(";")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length == 2 && kv[0].equals(name)) {
                return kv[1];
            }
        }
        return null;
    }

    static Map<String, String> readParams(HttpExchange ex) throws IOException {
        Map<String, String> params = new HashMap<>();
        addParams(params, ex.getRequestURI().getRawQuery());
        if (ex.getRequestMethod().equals("POST")) {
            addParams(params, new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        }
        return params;
    }

    private static void addParams(Map<String, String> params, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        for (String pair : text.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            params.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
    }
}
