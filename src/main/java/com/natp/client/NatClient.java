package com.natp.client;

import com.natp.common.IdGen;
import com.natp.common.Logger;
import com.natp.config.AppConfig;
import com.natp.config.ClientSettings;
import com.natp.protocol.LineFraming;
import com.natp.protocol.Message;
import com.natp.protocol.MessageType;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 客户端主入口：连接服务端、认证、处理 open/data/close。
 */
public final class NatClient {

    private final AppConfig cfg;
    private final ClientSettings s;

    private volatile boolean running;
    private Socket socket;
    private LineFraming framing;
    private Thread readerThread;

    private final ConcurrentHashMap<String, ProxyHandler> proxies = new ConcurrentHashMap<>();

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "client-reconnect");
        t.setDaemon(true);
        return t;
    });

    public NatClient(AppConfig cfg) {
        this.cfg = cfg;
        this.s = cfg.client;
    }

    public void start() {
        running = true;
        connectLoop();
    }

    public void stop() {
        running = false;
        try { if (socket != null) socket.close(); } catch (IOException ignored) {}
        scheduler.shutdownNow();
        for (ProxyHandler p : proxies.values()) p.close();
        proxies.clear();
        Logger.info("Client stopped.");
    }

    private void connectLoop() {
        while (running) {
            try {
                connectOnce();
            } catch (Exception e) {
                Logger.warn("Connection error: " + e.getMessage());
            }
            if (!running) break;
            try { Thread.sleep(3000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
        }
    }

    private void connectOnce() throws IOException, InterruptedException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(s.serverHost, s.serverPort), 5000);
        socket.setTcpNoDelay(true);
        Logger.info("Connected to server " + s.serverHost + ":" + s.serverPort);

        final Socket sockRef = socket;
        framing = new LineFraming(socket, new LineFraming.Handler() {
            @Override public void onMessage(Message msg) { handleServerMessage(msg); }
            @Override public void onDisconnect(Throwable cause) {
                if (cause != null) Logger.warn("Disconnected: " + cause.getMessage());
                else Logger.info("Disconnected.");
                for (ProxyHandler p : proxies.values()) p.close();
                proxies.clear();
                try { sockRef.close(); } catch (IOException ignored) {}
            }
        });

        // 认证
        framing.send(Message.auth(s.name, s.serverPassword));

        // 启动心跳
        scheduler.scheduleAtFixedRate(() -> {
            if (running && framing != null) {
                try { framing.send(Message.ping()); } catch (Exception ignored) {}
            }
        }, 10, 10, TimeUnit.SECONDS);

        readerThread = new Thread(framing::readLoop, "client-read");
        readerThread.setDaemon(true);
        readerThread.start();
        readerThread.join(); // 阻塞直到断开
        scheduler.shutdownNow();
    }

    private void handleServerMessage(Message msg) {
        try {
            switch (msg.type) {
                case MessageType.AUTH_OK:
                    Logger.info("Authenticated as '" + s.name + "'");
                    break;
                case MessageType.AUTH_ERR:
                    Logger.error("Authentication failed: " + msg.fields.get("m"));
                    try { socket.close(); } catch (IOException ignored) {}
                    break;
                case MessageType.OPEN:
                    handleOpen(msg);
                    break;
                case MessageType.DATA:
                    handleData(msg);
                    break;
                case MessageType.CLOSE:
                    handleClose(msg);
                    break;
                case MessageType.PING:
                    framing.send(Message.pong());
                    break;
                default:
                    Logger.warn("Unhandled server msg: " + msg.type);
            }
        } catch (Exception e) {
            Logger.error("Error handling " + msg.type, e);
        }
    }

    private void handleOpen(Message msg) {
        String id = strField(msg, "id");
        String protocol = strField(msg, "p");
        Number lp = (Number) msg.fields.get("lp");
        if (id == null || protocol == null || lp == null) return;
        int localPort = lp.intValue();
        String localHost = strField(msg, "lh");
        if (localHost == null || localHost.isEmpty()) localHost = "127.0.0.1";
        try {
            ProxyHandler h;
            if ("tcp".equalsIgnoreCase(protocol)) {
                h = new TcpProxyHandler(id, localHost, localPort, this);
            } else if ("udp".equalsIgnoreCase(protocol)) {
                h = new UdpProxyHandler(id, localHost, localPort, this);
            } else {
                Logger.warn("Unknown protocol: " + protocol);
                return;
            }
            proxies.put(id, h);
            h.start();
            Logger.info("[open " + id + "] " + protocol + " -> " + localHost + ":" + localPort);
        } catch (Exception e) {
            Logger.error("Failed to open " + protocol + " proxy: " + e.getMessage());
            sendClose(id);
        }
    }

    private void handleData(Message msg) {
        String id = strField(msg, "id");
        String data = strField(msg, "d");
        if (id == null || data == null) return;
        String srcAddr = strField(msg, "sa");
        ProxyHandler p = proxies.get(id);
        if (p != null) p.onServerData(data, srcAddr);
    }

    private void handleClose(Message msg) {
        String id = strField(msg, "id");
        if (id == null) return;
        ProxyHandler p = proxies.remove(id);
        if (p != null) {
            p.close();
            Logger.info("[close " + id + "] from server");
        }
    }

    /** proxy 调用：把数据发回服务端。 */
    public void sendData(String id, byte[] data) {
        if (framing == null) return;
        try { framing.send(Message.data(id, data)); }
        catch (Exception e) { Logger.warn("send data failed: " + e.getMessage()); }
    }

    public void sendUdpData(String id, byte[] data, String srcAddr) {
        if (framing == null) return;
        try { framing.send(Message.dataUdp(id, data, srcAddr)); }
        catch (Exception e) { Logger.warn("send udp data failed: " + e.getMessage()); }
    }

    public void sendClose(String id) {
        if (framing == null) return;
        try { framing.send(Message.close(id)); }
        catch (Exception e) { /* ignore */ }
    }

    public void removeProxy(String id) { proxies.remove(id); }

    private static String strField(Message msg, String key) {
        Object v = msg.fields.get(key);
        return v == null ? null : String.valueOf(v);
    }
}