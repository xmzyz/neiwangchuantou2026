package com.natp.server;

import com.natp.common.IdGen;
import com.natp.common.Logger;
import com.natp.config.TunnelConfig;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketAddress;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 一个 UDP 隧道监听器：每个 UDP 隧道一个 DatagramSocket，按 (remoteAddr) 维护会话。
 * 外部 UDP 报文 -> 服务端 -> 客户端 -> 本地 UDP 服务 -> 客户端 -> 服务端 -> 外部。
 */
final class UdpTunnelListener implements Runnable {

    private final TunnelConfig tunnel;
    private final NatServer server;
    private final TunnelManager manager;
    private DatagramSocket socket;
    private Thread thread;
    private volatile boolean running;

    private final Map<String, SocketAddress> sessions = new ConcurrentHashMap<>(); // tunnelId -> 外部地址
    private final Map<SocketAddress, Long> lastSeen = new ConcurrentHashMap<>();
    private final Map<String, SocketAddress> idToAddr = new ConcurrentHashMap<>();

    private static final long SESSION_IDLE_MS = 60_000;

    UdpTunnelListener(TunnelConfig tunnel, NatServer server, TunnelManager manager) {
        this.tunnel = tunnel;
        this.server = server;
        this.manager = manager;
    }

    void start() throws IOException {
        socket = new DatagramSocket(tunnel.remotePort);
        running = true;
        thread = new Thread(this, "udp-listener-" + tunnel.remotePort);
        thread.setDaemon(true);
        thread.start();
        Logger.info("UDP tunnel '" + tunnel.name + "' listening on :" + tunnel.remotePort
                + " -> " + tunnel.client + ":udp:" + tunnel.localHost + ":" + tunnel.localPort);
    }

    void stop() {
        running = false;
        if (socket != null) socket.close();
        if (thread != null) thread.interrupt();
    }

    @Override
    public void run() {
        byte[] buf = new byte[64 * 1024];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        long lastSweep = 0;
        while (running) {
            try {
                socket.receive(pkt);
                long now = System.currentTimeMillis();
                handlePacket(pkt, now);
                if (now - lastSweep > 10_000) {
                    sweepIdle(now);
                    lastSweep = now;
                }
            } catch (IOException e) {
                if (running) Logger.warn("[udp:" + tunnel.remotePort + "] receive error: " + e.getMessage());
                break;
            }
        }
    }

    private void handlePacket(DatagramPacket pkt, long now) {
        SocketAddress addr = pkt.getSocketAddress();
        lastSeen.put(addr, now);

        ClientSession client = server.clients().get(tunnel.client);
        if (client == null) {
            return;
        }

        String tunnelId = null;
        for (Map.Entry<String, SocketAddress> e : sessions.entrySet()) {
            if (e.getValue().equals(addr)) { tunnelId = e.getKey(); break; }
        }
        if (tunnelId == null) {
            tunnelId = IdGen.next();
            sessions.put(tunnelId, addr);
            idToAddr.put(tunnelId, addr);
            manager.registerUdpSession(tunnelId, this);
            // 每个外部地址一个会话，需要让客户端建立对应的本地 UDP 处理器
            client.requestOpen(tunnelId, "udp", tunnel.localHost, tunnel.localPort);
        }
        byte[] payload = java.util.Arrays.copyOf(pkt.getData(), pkt.getLength());
        String src = String.valueOf(addr);
        client.sendDataUdp(tunnelId, payload, src);
    }

    void onClientData(String tunnelId, byte[] data) {
        SocketAddress addr = idToAddr.get(tunnelId);
        if (addr == null) return;
        try {
            DatagramPacket pkt = new DatagramPacket(data, data.length, addr);
            socket.send(pkt);
        } catch (IOException e) {
            Logger.warn("[udp:" + tunnel.remotePort + "] send error: " + e.getMessage());
        }
    }

    void onClientClose(String tunnelId) {
        SocketAddress addr = idToAddr.remove(tunnelId);
        if (addr != null) {
            sessions.remove(tunnelId);
            manager.unregisterUdpSession(tunnelId);
        }
    }

    void onClientGone(String clientName) {
        if (!clientName.equals(tunnel.client)) return;
        clearAllSessions(manager);
    }

    void clearAllSessions(TunnelManager manager) {
        for (String sid : idToAddr.keySet()) manager.unregisterUdpSession(sid);
        sessions.clear();
        lastSeen.clear();
        idToAddr.clear();
    }

    private void sweepIdle(long now) {
        Iterator<Map.Entry<SocketAddress, Long>> it = lastSeen.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<SocketAddress, Long> e = it.next();
            if (now - e.getValue() > SESSION_IDLE_MS) {
                SocketAddress addr = e.getKey();
                Iterator<Map.Entry<String, SocketAddress>> sit = idToAddr.entrySet().iterator();
                while (sit.hasNext()) {
                    Map.Entry<String, SocketAddress> se = sit.next();
                    if (se.getValue().equals(addr)) {
                        sessions.remove(se.getKey());
                        manager.unregisterUdpSession(se.getKey());
                        sit.remove();
                    }
                }
                it.remove();
            }
        }
    }

    public TunnelConfig tunnel() { return tunnel; }
}