package com.natp.server;

import com.natp.common.Logger;
import com.natp.config.TunnelConfig;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 隧道管理：根据配置启动 / 停止每个隧道的监听器（TCP/UDP）。
 * 监听器在多端口冲突或已绑定时抛错，由调用方决定如何处理。
 */
public final class TunnelManager {

    private final NatServer server;
    private final ConcurrentHashMap<String, TcpTunnelListener> tcpListeners = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, UdpTunnelListener> udpListeners = new ConcurrentHashMap<>();

    /** 全局 tunnelId -> 拥有该会话的 UDP 监听器，用于把客户端返回数据正确分派。 */
    private final ConcurrentHashMap<String, UdpTunnelListener> udpSessionOwners = new ConcurrentHashMap<>();

    public TunnelManager(NatServer server) {
        this.server = server;
    }

    public void startListener(TunnelConfig t) throws IOException {
        if (t.isTcp()) {
            TcpTunnelListener l = new TcpTunnelListener(t, server);
            l.start();
            tcpListeners.put(t.id, l);
        } else if (t.isUdp()) {
            UdpTunnelListener l = new UdpTunnelListener(t, server, this);
            l.start();
            udpListeners.put(t.id, l);
        } else {
            throw new IllegalArgumentException("Unknown protocol: " + t.protocol);
        }
    }

    public void stopListener(String id) {
        TcpTunnelListener tcp = tcpListeners.remove(id);
        if (tcp != null) tcp.stop();
        UdpTunnelListener udp = udpListeners.remove(id);
        if (udp != null) {
            udp.stop();
            udp.clearAllSessions(this);
        }
    }

    public void stopAll() {
        for (TcpTunnelListener l : tcpListeners.values()) l.stop();
        for (UdpTunnelListener l : udpListeners.values()) l.stop();
        tcpListeners.clear();
        udpListeners.clear();
        udpSessionOwners.clear();
    }

    public synchronized void applyAdd(TunnelConfig t) {
        try {
            startListener(t);
        } catch (IOException e) {
            Logger.error("Failed to start tunnel '" + t.name + "': " + e.getMessage());
            throw new RuntimeException("端口 " + t.remotePort + " 已被占用或无法绑定", e);
        }
    }

    public synchronized void applyDelete(String id) {
        stopListener(id);
    }

    public synchronized void applyUpdate(TunnelConfig t) {
        if (tcpListeners.containsKey(t.id) || udpListeners.containsKey(t.id)) {
            stopListener(t.id);
        }
        try {
            startListener(t);
        } catch (IOException e) {
            Logger.error("Failed to restart tunnel '" + t.name + "': " + e.getMessage());
            throw new RuntimeException("端口 " + t.remotePort + " 已被占用或无法绑定", e);
        }
    }

    /** 客户端断开时清理 UDP 隧道会话。 */
    public void onClientGone(String clientName) {
        for (UdpTunnelListener l : udpListeners.values()) l.onClientGone(clientName);
    }

    public void registerUdpSession(String sessionId, UdpTunnelListener l) {
        udpSessionOwners.put(sessionId, l);
    }

    public void unregisterUdpSession(String sessionId) {
        udpSessionOwners.remove(sessionId);
    }

    public UdpTunnelListener getUdpSessionOwner(String sessionId) {
        return udpSessionOwners.get(sessionId);
    }

    public UdpTunnelListener getUdpListener(String id) { return udpListeners.get(id); }
    public TcpTunnelListener getTcpListener(String id) { return tcpListeners.get(id); }
}