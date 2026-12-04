package com.natp.client;

import com.natp.common.Bytes;
import com.natp.common.Logger;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * UDP 代理处理器：一个隧道一个本地 UDP socket。
 * 服务端 -> 客户端：服务端发送 data(sa=srcAddr)；客户端把数据转发到 localHost:localPort。
 * 本地服务响应 -> 客户端 -> 服务端：取最近一次收到的 sa 作为响应回填（UDP 无连接，做尽力映射）。
 */
final class UdpProxyHandler implements ProxyHandler, Runnable {

    private final String tunnelId;
    private final String localHost;
    private final int localPort;
    private final NatClient client;
    private DatagramSocket socket;
    private Thread thread;
    private volatile boolean closed;

    /** 外部 src -> 最近一次出现时间。 */
    private final ConcurrentMap<String, Long> srcLastSeen = new ConcurrentHashMap<>();

    UdpProxyHandler(String tunnelId, String localHost, int localPort, NatClient client) {
        this.tunnelId = tunnelId;
        this.localHost = localHost;
        this.localPort = localPort;
        this.client = client;
    }

    @Override
    public void start() throws IOException {
        socket = new DatagramSocket();
        thread = new Thread(this, "udp-local-" + tunnelId);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void run() {
        byte[] buf = new byte[64 * 1024];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        while (!closed) {
            try {
                socket.receive(pkt);
                String lastSrc = mostRecentSrc();
                if (lastSrc == null) continue;
                client.sendUdpData(tunnelId,
                        java.util.Arrays.copyOf(pkt.getData(), pkt.getLength()),
                        lastSrc);
            } catch (IOException e) {
                if (!closed) Logger.warn("[udp " + tunnelId + "] local recv error: " + e.getMessage());
                break;
            }
        }
        close();
        client.sendClose(tunnelId);
    }

    @Override
    public void onServerData(String base64, String srcAddr) {
        if (closed) return;
        try {
            if (srcAddr != null) srcLastSeen.put(srcAddr, System.currentTimeMillis());
            byte[] data = Bytes.decodeBase64(base64);
            DatagramPacket pkt = new DatagramPacket(data, data.length,
                    InetAddress.getByName(localHost), localPort);
            socket.send(pkt);
        } catch (IOException e) {
            if (!closed) Logger.warn("[udp " + tunnelId + "] local send error: " + e.getMessage());
            close();
        }
    }

    private String mostRecentSrc() {
        long now = System.currentTimeMillis();
        String best = null;
        long bestT = 0;
        for (Map.Entry<String, Long> e : srcLastSeen.entrySet()) {
            if (now - e.getValue() < 60_000 && e.getValue() > bestT) {
                bestT = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        client.removeProxy(tunnelId);
        if (socket != null) socket.close();
    }
}