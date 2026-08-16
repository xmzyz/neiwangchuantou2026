package com.natp.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** 加载 config.properties，把所有键收集为 Properties。 */
public final class ConfigLoader {

    private ConfigLoader() {}

    public static AppConfig load(InputStream in) throws IOException {
        Properties p = new Properties();
        p.load(in);
        AppConfig cfg = new AppConfig();

        cfg.mode = get(p, "mode", "");
        if ("server".equalsIgnoreCase(cfg.mode)) {
            cfg.server = new ServerSettings();
            cfg.server.clientConnectPort = parseInt(p, "client.connect.port", 7000);
            cfg.server.clientConnectPassword = get(p, "client.connect.password", "");
            cfg.server.webPort = parseInt(p, "web.port", 8080);
            cfg.server.webUsername = get(p, "web.username", "admin");
            cfg.server.webPassword = get(p, "web.password", "admin");
            cfg.server.tunnelsFile = get(p, "tunnels.file", "tunnels.properties");
        } else if ("client".equalsIgnoreCase(cfg.mode)) {
            cfg.client = new ClientSettings();
            cfg.client.name = get(p, "client.name", "");
            cfg.client.serverHost = get(p, "server.host", "127.0.0.1");
            cfg.client.serverPort = parseInt(p, "server.port", 7000);
            cfg.client.serverPassword = get(p, "server.password", "");
        }
        return cfg;
    }

    private static String get(Properties p, String k, String def) {
        String v = p.getProperty(k);
        return v == null || v.isEmpty() ? def : v.trim();
    }

    private static int parseInt(Properties p, String k, int def) {
        String v = p.getProperty(k);
        if (v == null || v.isEmpty()) return def;
        try { return Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid integer for " + k + ": " + v); }
    }
}