package com.natp.web;

import com.natp.common.Json;
import com.natp.common.Logger;
import com.natp.config.ConfigStore;
import com.natp.config.TunnelConfig;
import com.natp.server.ClientSession;
import com.natp.server.NatServer;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * 内嵌 Web 管理（基于 JDK 自带的 com.sun.net.httpserver.HttpServer，无外部依赖）。
 * 提供：
 *  - 静态页面（src/main/resources/web）
 *  - JSON API：登录登出 / 隧道 CRUD / 客户端列表
 */
public final class WebAdmin {

    private final int port;
    private final String username;
    private final String password;
    private final NatServer server;
    private final ConfigStore tunnels;
    private final SessionStore sessions = new SessionStore();

    private HttpServer http;

    public WebAdmin(int port, String username, String password, NatServer server, ConfigStore tunnels) {
        this.port = port;
        this.username = username;
        this.password = password;
        this.server = server;
        this.tunnels = tunnels;
    }

    public void start() {
        try {
            http = HttpServer.create(new InetSocketAddress(port), 0);
            http.setExecutor(Executors.newFixedThreadPool(4));
            http.createContext("/", new StaticHandler());
            http.createContext("/api/login", new LoginHandler());
            http.createContext("/api/logout", new AuthFilter(sessions, new LogoutHandler()));
            http.createContext("/api/clients", new AuthFilter(sessions, new ClientsHandler()));
            http.createContext("/api/tunnels", new AuthFilter(sessions, new TunnelsHandler()));
            http.createContext("/api/tunnels/", new AuthFilter(sessions, new TunnelByIdHandler()));
            http.createContext("/api/status", new AuthFilter(sessions, new StatusHandler()));
            http.start();
            Logger.info("Web admin listening on http://0.0.0.0:" + port);
            Logger.info("Login: " + username + " / " + password);
        } catch (IOException e) {
            Logger.error("Failed to start web admin", e);
            throw new RuntimeException(e);
        }
    }

    public void stop() {
        if (http != null) http.stop(0);
    }

    // ========== 辅助 ==========

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static void sendJson(HttpExchange ex, int code, Object body) throws IOException {
        byte[] data = Json.stringify(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, data.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(data); }
    }

    private static void sendText(HttpExchange ex, int code, String body) throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        ex.sendResponseHeaders(code, data.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(data); }
    }

    private static String cookie(HttpExchange ex, String name) {
        String cookie = ex.getRequestHeaders().getFirst("Cookie");
        if (cookie == null) return null;
        for (String part : cookie.split(";")) {
            String s = part.trim();
            int i = s.indexOf('=');
            if (i > 0 && s.substring(0, i).equals(name)) return s.substring(i + 1);
        }
        return null;
    }

    private static Map<String, Object> ok(Object data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("data", data);
        return m;
    }

    private static Map<String, Object> err(String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("error", msg);
        return m;
    }

    // ========== Handlers ==========

    /** 鉴权过滤器。 */
    private static final class AuthFilter implements HttpHandler {
        private final SessionStore sessions;
        private final HttpHandler inner;
        AuthFilter(SessionStore s, HttpHandler h) { this.sessions = s; this.inner = h; }
        @Override
        public void handle(HttpExchange ex) throws IOException {
            String sid = cookie(ex, "SID");
            if (!sessions.isValid(sid)) {
                sendJson(ex, 401, err("not authenticated"));
                return;
            }
            // 刷新过期时间
            inner.handle(ex);
        }
    }

    private final class LoginHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                sendJson(ex, 405, err("method not allowed"));
                return;
            }
            String body = new String(readAll(ex.getRequestBody()), StandardCharsets.UTF_8);
            try {
                Map<String, Object> obj = Json.parseObject(body);
                String u = String.valueOf(obj.getOrDefault("username", ""));
                String p = String.valueOf(obj.getOrDefault("password", ""));
                if (!u.equals(username) || !p.equals(password)) {
                    sendJson(ex, 401, err("bad credentials"));
                    return;
                }
                String sid = sessions.create();
                ex.getResponseHeaders().add("Set-Cookie",
                        "SID=" + sid + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" + (8 * 3600));
                sendJson(ex, 200, ok(Collections.singletonMap("username", username)));
            } catch (Exception e) {
                sendJson(ex, 400, err("bad request"));
            }
        }
    }

    private final class LogoutHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            String sid = cookie(ex, "SID");
            if (sid != null) sessions.invalidate(sid);
            ex.getResponseHeaders().add("Set-Cookie", "SID=; Path=/; Max-Age=0");
            sendJson(ex, 200, ok(Collections.singletonMap("logout", true)));
        }
    }

    private final class ClientsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
                sendJson(ex, 405, err("method not allowed"));
                return;
            }
            List<Map<String, Object>> list = new ArrayList<>();
            for (Map.Entry<String, ClientSession> e : server.clients().entrySet()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", e.getKey());
                m.put("address", e.getValue().peer());
                list.add(m);
            }
            sendJson(ex, 200, ok(list));
        }
    }

    private final class StatusHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("clients", server.clients().size());
            data.put("tunnels", tunnels.list().size());
            sendJson(ex, 200, ok(data));
        }
    }

    private final class TunnelsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            try {
                String method = ex.getRequestMethod();
                if ("GET".equalsIgnoreCase(method)) {
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (TunnelConfig t : tunnels.list()) list.add(toJson(t));
                    sendJson(ex, 200, ok(list));
                } else if ("POST".equalsIgnoreCase(method)) {
                    String body = new String(readAll(ex.getRequestBody()), StandardCharsets.UTF_8);
                    TunnelConfig t = parseTunnel(body);
                    validate(t, true);
                    t.id = com.natp.common.IdGen.next();
                    tunnels.add(t);
                    server.tunnelManager().applyAdd(t);
                    sendJson(ex, 200, ok(toJson(t)));
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
            } catch (IllegalArgumentException e) {
                sendJson(ex, 400, err(e.getMessage()));
            } catch (RuntimeException e) {
                Logger.error("Tunnels handler error", e);
                sendJson(ex, 500, err(e.getMessage()));
            }
        }
    }

    private final class TunnelByIdHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            String path = ex.getRequestURI().getPath(); // /api/tunnels/{id}
            String id = path.substring("/api/tunnels/".length());
            if (id.isEmpty() || id.contains("/")) {
                sendJson(ex, 404, err("not found"));
                return;
            }
            try {
                String method = ex.getRequestMethod();
                if ("PUT".equalsIgnoreCase(method)) {
                    String body = new String(readAll(ex.getRequestBody()), StandardCharsets.UTF_8);
                    TunnelConfig t = parseTunnel(body);
                    t.id = id;
                    validate(t, false);
                    TunnelConfig existing = tunnels.get(id);
                    if (existing == null) { sendJson(ex, 404, err("tunnel not found")); return; }
                    tunnels.update(t);
                    server.tunnelManager().applyUpdate(t);
                    sendJson(ex, 200, ok(toJson(t)));
                } else if ("DELETE".equalsIgnoreCase(method)) {
                    TunnelConfig existing = tunnels.get(id);
                    if (existing == null) { sendJson(ex, 404, err("tunnel not found")); return; }
                    tunnels.delete(id);
                    server.tunnelManager().applyDelete(id);
                    sendJson(ex, 200, ok(Collections.singletonMap("id", id)));
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
            } catch (IllegalArgumentException e) {
                sendJson(ex, 400, err(e.getMessage()));
            } catch (RuntimeException e) {
                Logger.error("Tunnel handler error", e);
                sendJson(ex, 500, err(e.getMessage()));
            }
        }
    }

    private static Map<String, Object> toJson(TunnelConfig t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id);
        m.put("name", t.name);
        m.put("client", t.client);
        m.put("protocol", t.protocol);
        m.put("localHost", t.localHost == null || t.localHost.isEmpty() ? "127.0.0.1" : t.localHost);
        m.put("localPort", t.localPort);
        m.put("remotePort", t.remotePort);
        m.put("description", t.description == null ? "" : t.description);
        return m;
    }

    private static TunnelConfig parseTunnel(String body) {
        Map<String, Object> obj = Json.parseObject(body);
        TunnelConfig t = new TunnelConfig();
        t.name = str(obj, "name");
        t.client = str(obj, "client");
        t.protocol = str(obj, "protocol");
        String host = str(obj, "localHost");
        t.localHost = host == null || host.trim().isEmpty() ? "127.0.0.1" : host.trim();
        t.localPort = ((Number) obj.getOrDefault("localPort", 0)).intValue();
        t.remotePort = ((Number) obj.getOrDefault("remotePort", 0)).intValue();
        t.description = str(obj, "description");
        return t;
    }

    private static void validate(TunnelConfig t, boolean isCreate) {
        if (t.name == null || t.name.isEmpty()) throw new IllegalArgumentException("name 不能为空");
        if (t.client == null || t.client.isEmpty()) throw new IllegalArgumentException("client 不能为空");
        if (t.protocol == null || (!t.protocol.equalsIgnoreCase("tcp") && !t.protocol.equalsIgnoreCase("udp")))
            throw new IllegalArgumentException("protocol 必须为 tcp 或 udp");
        if (t.localPort <= 0 || t.localPort > 65535)
            throw new IllegalArgumentException("localPort 必须在 1-65535");
        if (t.localHost == null || t.localHost.isEmpty()
                || !t.localHost.matches("[A-Za-z0-9.\\-_:]+"))
            throw new IllegalArgumentException("目标地址 格式无效（示例：127.0.0.1 或 192.168.1.20）");
        if (t.remotePort <= 0 || t.remotePort > 65535)
            throw new IllegalArgumentException("remotePort 必须在 1-65535");
    }

    private static String str(Map<String, Object> obj, String key) {
        Object v = obj.get(key);
        return v == null ? null : String.valueOf(v);
    }

    // ========== 静态资源 ==========

    private static final class StaticHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            String path = ex.getRequestURI().getPath();
            if ("/".equals(path)) path = "/index.html";
            if (path.contains("..")) { sendText(ex, 400, "bad path"); return; }
            String resource = "/web" + path;
            InputStream in = WebAdmin.class.getResourceAsStream(resource);
            if (in == null) { sendText(ex, 404, "not found: " + path); return; }
            byte[] data;
            try (InputStream is = in) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                data = bos.toByteArray();
            }
            ex.getResponseHeaders().set("Content-Type", contentType(path));
            ex.sendResponseHeaders(200, data.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(data); }
        }

        private String contentType(String path) {
            if (path.endsWith(".html")) return "text/html; charset=utf-8";
            if (path.endsWith(".css")) return "text/css; charset=utf-8";
            if (path.endsWith(".js")) return "application/javascript; charset=utf-8";
            if (path.endsWith(".svg")) return "image/svg+xml";
            return "application/octet-stream";
        }
    }
}