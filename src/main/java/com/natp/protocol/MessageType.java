package com.natp.protocol;

/** 协议消息类型。 */
public final class MessageType {
    public static final String AUTH = "auth";          // client -> server, 含 n(ame)/p(assword)
    public static final String AUTH_OK = "auth_ok";    // server -> client
    public static final String AUTH_ERR = "auth_err";  // server -> client, 含 m
    public static final String OPEN = "open";          // server -> client, 含 id/proto/lp, 要求打开一条本地连接
    public static final String DATA = "data";          // 双向，含 id/d(base64)/(可选) sa
    public static final String CLOSE = "close";        // 双向，含 id/(可选) r(原因)
    public static final String PING = "ping";          // server -> client
    public static final String PONG = "pong";          // client -> server

    private MessageType() {}
}