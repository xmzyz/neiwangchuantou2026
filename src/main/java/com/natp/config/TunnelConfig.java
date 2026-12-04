package com.natp.config;

/** 一条隧道映射：把 {client, protocol, remotePort} 暴露到 client 可达的 localHost:localPort。 */
public final class TunnelConfig {
    public String id;
    public String name;
    public String client;        // 目标客户端的 client.name
    public String protocol;      // "tcp" 或 "udp"
    public String localHost = "127.0.0.1"; // 客户端要访问的目标地址，可以是同局域网内其它机器
    public int localPort;        // 目标端口
    public int remotePort;       // 服务端对外暴露的端口
    public String description;

    public TunnelConfig() {}

    public TunnelConfig(String id, String name, String client, String protocol,
                        int localPort, int remotePort, String description) {
        this.id = id;
        this.name = name;
        this.client = client;
        this.protocol = protocol;
        this.localPort = localPort;
        this.remotePort = remotePort;
        this.description = description;
    }

    public boolean isTcp() { return "tcp".equalsIgnoreCase(protocol); }
    public boolean isUdp() { return "udp".equalsIgnoreCase(protocol); }
}