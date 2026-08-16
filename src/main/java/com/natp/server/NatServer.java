package com.natp.server;

import com.natp.common.Logger;
import com.natp.config.AppConfig;
import com.natp.config.ConfigStore;
import com.natp.config.TunnelConfig;
import com.natp.protocol.Message;
import com.natp.web.WebAdmin;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端：接收客户端连接，托管所有隧道与 Web 管理。
 */
public final class NatServer {

    private final AppConfig cfg;
    private final ConfigStore tunnels;
    private final Map<String, ClientSession> clients = new ConcurrentHashMap<>(); // name -> session
    private final TunnelManager tunnelManager;

    private ServerSocket clientAcceptor;
    private WebAdmin web;
    private Thread acceptThread;
    private volatile boolean running;

    public NatServer(AppConfig cfg) {
        this.cfg = cfg;
        this.tunnels = new ConfigStore(cfg.server.tunnelsFile);
        this.tunnelManager = new TunnelManager(this);
    }

    public void start() throws IOException {
        running = true;
        tunnels.load();

        for (TunnelConfig t : tunnels.list()) {
            try {
                tunnelManager.startListener(t);
            } catch (Exception e) {
                Logger.error("Failed to start listener for tunnel " + t.id + " (" + t.name + ")", e);
            }
        }

        clientAcceptor = new ServerSocket();
        clientAcceptor.bind(new InetSocketAddress(cfg.server.clientConnectPort));
        Logger.info("Server listening for client connections on :" + cfg.server.clientConnectPort);

        acceptThread = new Thread(this::acceptLoop, "client-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();

        web = new WebAdmin(cfg.server.webPort, cfg.server.webUsername, cfg.server.webPassword,
                this, tunnels);
        web.start();
    }

    public void stop() {
        running = false;
        try { if (clientAcceptor != null) clientAcceptor.close(); } catch (IOException ignored) {}
        for (ClientSession s : clients.values()) {
            s.close();
        }
        tunnelManager.stopAll();
        if (web != null) web.stop();
        Logger.info("Server stopped.");
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = clientAcceptor.accept();
                ClientSession session = new ClientSession(s, this);
                Thread t = new Thread(session, "client-session");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) Logger.error("Accept failed", e);
            }
        }
    }

    public ConfigStore tunnels() { return tunnels; }
    public TunnelManager tunnelManager() { return tunnelManager; }
    public AppConfig config() { return cfg; }
    public Map<String, ClientSession> clients() { return clients; }

    public void registerClient(String name, ClientSession session) {
        ClientSession prev = clients.put(name, session);
        if (prev != null && prev != session) {
            Logger.warn("Client '" + name + "' reconnected, closing previous session.");
            prev.close();
        }
        Logger.info("Client '" + name + "' online from " + session.peer());
    }

    public void unregisterClient(String name) {
        ClientSession s = clients.remove(name);
        if (s != null) {
            Logger.info("Client '" + name + "' offline.");
        }
    }

    public void sendToClient(String name, Message msg) {
        ClientSession s = clients.get(name);
        if (s != null) s.send(msg);
    }

    public void broadcast(Message msg) {
        for (ClientSession s : clients.values()) s.send(msg);
    }
}