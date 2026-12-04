package com.natp.server;

import com.natp.common.Logger;
import com.natp.protocol.LineFraming;
import com.natp.protocol.Message;
import com.natp.protocol.MessageType;

import java.io.IOException;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端侧：表示一个已通过认证的客户端连接。
 * 持有该客户端上活跃的（按 tunnelId）代理会话。
 */
public final class ClientSession implements Runnable, LineFraming.Handler {

    private final Socket socket;
    private final NatServer server;
    private LineFraming framing;

    private volatile String clientName;
    private volatile boolean authenticated;

    private final Map<String, ProxySession> proxies = new ConcurrentHashMap<>();

    public ClientSession(Socket socket, NatServer server) {
        this.socket = socket;
        this.server = server;
    }

    public String peer() {
        return socket.getRemoteSocketAddress() == null ? "?" : socket.getRemoteSocketAddress().toString();
    }

    public String clientName() { return clientName; }

    @Override
    public void run() {
        try {
            framing = new LineFraming(socket, this);
        } catch (IOException e) {
            Logger.error("[" + peer() + "] handshake failed", e);
            close();
            return;
        }
        framing.readLoop();
    }

    @Override
    public void onMessage(Message msg) {
        try {
            switch (msg.type) {
                case MessageType.AUTH: handleAuth(msg); break;
                case MessageType.DATA: handleData(msg); break;
                case MessageType.CLOSE: handleClose(msg); break;
                case MessageType.PONG: break;
                default:
                    Logger.warn("[" + peer() + "] unhandled message type: " + msg.type);
            }
        } catch (Exception e) {
            Logger.error("[" + peer() + "] error handling " + msg.type, e);
        }
    }

    @Override
    public void onDisconnect(Throwable cause) {
        if (cause != null) {
            Logger.warn("[" + peer() + "] disconnected: " + cause.getMessage());
        } else {
            Logger.info("[" + peer() + "] disconnected.");
        }
        for (ProxySession p : proxies.values()) {
            p.onClientGone();
        }
        proxies.clear();
        if (clientName != null) {
            server.tunnelManager().onClientGone(clientName);
            server.unregisterClient(clientName);
        }
        close();
    }

    private void handleAuth(Message msg) {
        if (authenticated) return;
        String name = stringField(msg, "n");
        String password = stringField(msg, "p");
        if (name == null || password == null) {
            send(Message.authErr("missing fields"));
            close();
            return;
        }
        if (!password.equals(server.config().server.clientConnectPassword)) {
            Logger.warn("[" + peer() + "] auth failed for '" + name + "' (bad password)");
            send(Message.authErr("bad password"));
            close();
            return;
        }
        this.clientName = name;
        this.authenticated = true;
        server.registerClient(name, this);
        send(Message.authOk());
    }

    private void handleData(Message msg) {
        if (!authenticated) { close(); return; }
        String id = stringField(msg, "id");
        String data = stringField(msg, "d");
        if (id == null || data == null) return;
        // UDP 回包带 sa 字段，TCP 回包不带；按此区分。
        if (msg.fields.containsKey("sa")) {
            UdpTunnelListener owner = server.tunnelManager().getUdpSessionOwner(id);
            if (owner != null) {
                try {
                    owner.onClientData(id, com.natp.common.Bytes.decodeBase64(data));
                } catch (Exception e) {
                    Logger.warn("[" + peer() + "] bad udp payload: " + e.getMessage());
                }
            }
            return;
        }
        ProxySession p = proxies.get(id);
        if (p != null) p.onDataFromClient(data);
    }

    private void handleClose(Message msg) {
        String id = stringField(msg, "id");
        if (id == null) return;
        // UDP 会话也要清理
        UdpTunnelListener owner = server.tunnelManager().getUdpSessionOwner(id);
        if (owner != null) {
            owner.onClientClose(id);
            return;
        }
        ProxySession p = proxies.remove(id);
        if (p != null) p.onCloseFromClient();
    }

    public void requestOpen(String tunnelId, String protocol, String localHost, int localPort) {
        send(Message.open(tunnelId, protocol, localHost, localPort));
    }

    public void sendData(String tunnelId, byte[] payload) {
        send(Message.data(tunnelId, payload));
    }

    public void sendDataUdp(String tunnelId, byte[] payload, String srcAddr) {
        send(Message.dataUdp(tunnelId, payload, srcAddr));
    }

    public void sendClose(String tunnelId) {
        send(Message.close(tunnelId, "server-closed"));
    }

    public void send(Message msg) {
        if (framing == null) return;
        try {
            framing.send(msg);
        } catch (Exception e) {
            Logger.warn("[" + peer() + "] send failed: " + e.getMessage());
            close();
        }
    }

    public synchronized void registerProxy(String tunnelId, ProxySession p) {
        proxies.put(tunnelId, p);
    }

    public void unregisterProxy(String tunnelId) {
        proxies.remove(tunnelId);
    }

    public void close() {
        if (framing != null) framing.close();
        try { socket.close(); } catch (IOException ignored) {}
    }

    private static String stringField(Message msg, String key) {
        Object v = msg.fields.get(key);
        return v == null ? null : String.valueOf(v);
    }
}