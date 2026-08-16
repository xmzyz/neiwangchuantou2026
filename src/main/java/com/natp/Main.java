package com.natp;

import com.natp.client.NatClient;
import com.natp.common.Logger;
import com.natp.config.AppConfig;
import com.natp.config.ConfigLoader;
import com.natp.server.NatServer;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * 入口：根据 config.properties 中的 mode 决定启动服务端或客户端。
 */
public final class Main {

    private static final String DEFAULT_CONFIG = "config.properties";

    public static void main(String[] args) throws Exception {
        String configPath = args.length > 0 ? args[0] : DEFAULT_CONFIG;

        Logger.info("Loading config: " + new File(configPath).getAbsolutePath());

        if (!new File(configPath).exists()) {
            System.err.println("错误：未找到配置文件 " + configPath);
            System.err.println("请确保在当前目录下有 config.properties 文件，或者使用参数指定路径：");
            System.err.println("  java -jar target/nat-tunnel.jar /path/to/config.properties");
            System.exit(1);
        }

        AppConfig cfg;
        try (InputStream in = new FileInputStream(configPath)) {
            cfg = ConfigLoader.load(in);
        }

        if ("server".equalsIgnoreCase(cfg.mode)) {
            NatServer server = new NatServer(cfg);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                Logger.info("Shutting down server...");
                server.stop();
            }, "shutdown"));
            server.start();
        } else if ("client".equalsIgnoreCase(cfg.mode)) {
            NatClient client = new NatClient(cfg);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                Logger.info("Shutting down client...");
                client.stop();
            }, "shutdown"));
            client.start();
        } else {
            throw new IllegalArgumentException("Unknown mode: " + cfg.mode + " (expected 'server' or 'client')");
        }
    }
}