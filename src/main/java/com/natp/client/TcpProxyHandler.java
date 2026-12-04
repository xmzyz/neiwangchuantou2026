package com.natp.client;

import com.natp.common.Bytes;
import com.natp.common.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * TCP 代理处理器：连接到目标 localHost:localPort，双向桥接数据。
 */
final class TcpProxyHandler implements ProxyHandler, Runnable {

    private final String tunnelId;
    private final String localHost;
    private final int localPort;
    private final NatClient client;
    private Socket local;
    private Thread thread;
    private volatile boolean closed;

    TcpProxyHandler(String tunnelId, String localHost, int localPort, NatClient client) {
        this.tunnelId = tunnelId;
        this.localHost = localHost;
        this.localPort = localPort;
        this.client = client;
    }

    @Override
    public void start() throws IOException {
        local = new Socket();
        local.connect(new InetSocketAddress(localHost, localPort), 5000);
        local.setTcpNoDelay(true);
        thread = new Thread(this, "tcp-local-" + tunnelId);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void run() {
        try {
            InputStream in = local.getInputStream();
            byte[] buf = new byte[16 * 1024];
            while (!closed) {
                int n = in.read(buf);
                if (n < 0) break;
                if (n == 0) continue;
                client.sendData(tunnelId, java.util.Arrays.copyOf(buf, n));
            }
        } catch (IOException e) {
            if (!closed) Logger.warn("[tcp " + tunnelId + "] local read error: " + e.getMessage());
        } finally {
            close();
            client.sendClose(tunnelId);
        }
    }

    @Override
    public void onServerData(String base64, String srcAddr) {
        if (closed) return;
        try {
            byte[] data = Bytes.decodeBase64(base64);
            OutputStream out = local.getOutputStream();
            out.write(data);
            out.flush();
        } catch (IOException e) {
            if (!closed) Logger.warn("[tcp " + tunnelId + "] local write error: " + e.getMessage());
            close();
            client.sendClose(tunnelId);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        client.removeProxy(tunnelId);
        try { if (local != null) local.close(); } catch (IOException ignored) {}
    }
}