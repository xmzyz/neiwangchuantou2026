package com.natp.server;

import com.natp.common.Bytes;
import com.natp.common.IdGen;
import com.natp.common.Logger;
import com.natp.config.TunnelConfig;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Arrays;

/**
 * 单条 TCP 代理会话：处理一个外部 TCP 连接的生命周期。
 * 外部 -> 服务端 -> 客户端 -> 本地服务。
 */
final class TcpProxySession implements ProxySession, Runnable {

    private final TunnelConfig tunnel;
    private final ClientSession client;
    private final Socket externalSocket;
    private final String tunnelId;

    private volatile boolean closed;

    TcpProxySession(TunnelConfig tunnel, ClientSession client, Socket externalSocket) {
        this.tunnel = tunnel;
        this.client = client;
        this.externalSocket = externalSocket;
        this.tunnelId = IdGen.next();
    }

    void start() {
        client.registerProxy(tunnelId, this);
        client.requestOpen(tunnelId, "tcp", tunnel.localHost, tunnel.localPort);
        Thread t = new Thread(this, "tcp-proxy-" + tunnelId);
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void run() {
        try {
            InputStream in = externalSocket.getInputStream();
            byte[] buf = new byte[16 * 1024];
            while (!closed) {
                int n = in.read(buf);
                if (n < 0) break;
                if (n == 0) continue;
                client.sendData(tunnelId, Arrays.copyOf(buf, n));
            }
        } catch (IOException e) {
            if (!closed) Logger.warn("[tcp " + tunnelId + "] external read error: " + e.getMessage());
        } finally {
            closeFromExternal();
        }
    }

    @Override
    public void onDataFromClient(String base64) {
        if (closed) return;
        try {
            byte[] data = Bytes.decodeBase64(base64);
            OutputStream out = externalSocket.getOutputStream();
            out.write(data);
            out.flush();
        } catch (IOException e) {
            if (!closed) Logger.warn("[tcp " + tunnelId + "] external write error: " + e.getMessage());
            closeFromExternal();
        }
    }

    @Override
    public void onCloseFromClient() {
        closeFromExternal();
    }

    @Override
    public void onClientGone() {
        closeFromExternal();
    }

    private synchronized void closeFromExternal() {
        if (closed) return;
        closed = true;
        client.unregisterProxy(tunnelId);
        try { externalSocket.close(); } catch (IOException ignored) {}
        try { client.sendClose(tunnelId); } catch (Exception ignored) {}
        Logger.info("[tcp " + tunnelId + "] closed (tunnel=" + tunnel.name + ")");
    }
}