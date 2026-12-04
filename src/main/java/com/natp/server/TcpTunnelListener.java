package com.natp.server;

import com.natp.common.Logger;
import com.natp.config.TunnelConfig;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** TCP 隧道监听器：一个隧道一个 ServerSocket，accept 后创建代理会话。 */
final class TcpTunnelListener implements Runnable {

    private final TunnelConfig tunnel;
    private final NatServer server;
    private ServerSocket serverSocket;
    private Thread thread;
    private volatile boolean running;

    TcpTunnelListener(TunnelConfig tunnel, NatServer server) {
        this.tunnel = tunnel;
        this.server = server;
    }

    void start() throws IOException {
        serverSocket = new ServerSocket();
        serverSocket.bind(new InetSocketAddress(tunnel.remotePort));
        running = true;
        thread = new Thread(this, "tcp-listener-" + tunnel.remotePort);
        thread.setDaemon(true);
        thread.start();
        Logger.info("TCP tunnel '" + tunnel.name + "' listening on :" + tunnel.remotePort
                + " -> " + tunnel.client + ":tcp:" + tunnel.localHost + ":" + tunnel.localPort);
    }

    void stop() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) {}
    }

    @Override
    public void run() {
        while (running) {
            try {
                Socket external = serverSocket.accept();
                ClientSession client = server.clients().get(tunnel.client);
                if (client == null) {
                    Logger.warn("[tcp:" + tunnel.remotePort + "] no client '" + tunnel.client
                            + "' online, closing external connection.");
                    try { external.close(); } catch (IOException ignored) {}
                    continue;
                }
                TcpProxySession proxy = new TcpProxySession(tunnel, client, external);
                proxy.start();
                Logger.info("[tcp:" + tunnel.remotePort + "] accepted external from "
                        + external.getRemoteSocketAddress() + " (tunnel=" + tunnel.name + ")");
            } catch (IOException e) {
                if (running) Logger.warn("[tcp:" + tunnel.remotePort + "] accept error: " + e.getMessage());
            }
        }
    }
}