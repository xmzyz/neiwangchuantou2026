package com.natp.server;

/** 一个代理会话：对应服务端接收到的一次外部连接 (TCP 或 UDP 会话)。 */
public interface ProxySession {
    void onDataFromClient(String base64);
    void onCloseFromClient();
    void onClientGone();
}