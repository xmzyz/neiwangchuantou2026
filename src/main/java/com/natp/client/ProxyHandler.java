package com.natp.client;

/** 代理处理器公共接口（TCP / UDP 实现不同）。 */
interface ProxyHandler {
    void start() throws Exception;
    /** 服务端送来的载荷 + 可选的源地址（UDP 会带）。 */
    void onServerData(String base64, String srcAddr);
    void close();
}