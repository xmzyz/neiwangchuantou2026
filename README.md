# NAT Tunnel — 轻量级内网穿透工具

单 jar 同时支持 **服务端** 和 **客户端**，通过配置文件切换运行模式，无需数据库。
支持 **TCP / UDP** 双向流量代理，所有隧道规则均在 Web 管理页面配置。

## 功能

- **单一可执行 jar**：服务端 / 客户端共用一份 jar，通过 `mode=server|client` 切换。
- **零外部依赖**：使用 JDK 内置的 `HttpServer`（Web 管理）和阻塞 BIO 实现，无第三方库。
- **无数据库**：所有配置（仅服务端隧道规则）持久化到 `tunnels.properties` 文件。
- **TCP / UDP**：均支持。
- **Web 管理**：账号密码登录，隧道可视化增删改查。
- **客户端自动重连**：连接断开后每 3 秒重试。

## 编译

需要 JDK 8+ 与 Maven：

```
mvn clean package
```

产物：`target/nat-tunnel.jar`（已用 shade 打包，可直接 `java -jar` 运行）。

## 配置文件

复制示例文件，按需修改：

```
cp src/main/resources/config.example.properties        config.properties   # 服务端
cp src/main/resources/config.client.example.properties config.properties   # 客户端
```

### 服务端 `config.properties`

```
mode=server
client.connect.port=7000
client.connect.password=please_change_this_password
web.port=8080
web.username=admin
web.password=admin
tunnels.file=tunnels.properties
```

| 键 | 含义 |
| --- | --- |
| `mode=server` | 固定值 `server` |
| `client.connect.port` | 客户端连接的端口（外网开放） |
| `client.connect.password` | 客户端连接密码 |
| `web.port` | Web 管理页面端口 |
| `web.username` / `web.password` | Web 登录账号 |
| `tunnels.file` | 隧道持久化文件路径（相对工作目录） |

### 客户端 `config.properties`

```
mode=client
client.name=my-pc
server.host=nat.example.com
server.port=7000
server.password=please_change_this_password
```

| 键 | 含义 |
| --- | --- |
| `mode=client` | 固定值 `client` |
| `client.name` | 本机标识，同一服务端下唯一 |
| `server.host` | 服务端公网地址 |
| `server.port` | 服务端的 `client.connect.port` |
| `server.password` | 与服务端 `client.connect.password` 一致 |

## 运行

支持**不带参数启动**，程序会自动搜索同目录下的 `config.properties` 文件：

```bash
# 服务端（推荐）
java -jar target/nat-tunnel.jar

# 客户端（推荐）
java -jar target/nat-tunnel.jar
```

如果想指定配置文件，可以带参数：
```bash
java -jar target/nat-tunnel.jar /path/to/config.properties
```

> **启动推荐**：直接 `java -jar target/nat-tunnel.jar` 即可，无需指定配置文件路径。

启动日志会显示监听端口；浏览器访问 `http://<服务器公网IP>:8080` 即可登录管理页面。

## Web 管理

- 顶部展示在线客户端数、隧道数。
- **客户端列表**：展示当前连接上来的客户端（name / address）。
- **隧道列表**：
  - 每条记录包括名称、目标客户端、协议、目标地址、目标端口、对外端口、说明。
  - **目标地址**默认为 `127.0.0.1`（客户端本机）；填局域网 IP（如 `192.168.1.20`）即可映射客户端所在内网的其它机器。
  - 支持新增、编辑、删除，立即生效。
  - 删除 / 修改前如端口被占用，操作会失败并提示。

## 协议简述

服务端与客户端之间的控制信道是一条 TCP 长连接，每条消息一行 JSON：

| 类型 | 方向 | 关键字段 | 含义 |
| --- | --- | --- | --- |
| `auth` | C → S | `n`, `p` | 客户端上报名字 / 密码 |
| `auth_ok` / `auth_err` | S → C | `m` | 认证结果 |
| `open` | S → C | `id`, `p`(tcp/udp), `lh`, `lp` | 要求打开一条到 `lh:lp` 的连接；`lh` 为局域网地址，省略时等同 `127.0.0.1` |
| `data` | 双向 | `id`, `d`(base64), 可选 `sa` | 转发数据；UDP 带 `sa` 表示外部源地址 |
| `close` | 双向 | `id`, 可选 `r` | 关闭 |
| `ping` / `pong` | 双向 | — | 心跳（10s） |

## 限制与注意

- UDP 代理为尽力映射：同一隧道同一时刻仅保证一个外部会话的响应回填正确；
  多端点并发请求 / 多包对话建议直接用 TCP 隧道。
- Web 管理默认无 HTTPS，建议仅在内网或加上反向代理（HTTPS）后再暴露到公网。
- 客户端断网期间，已建立的 TCP 代理会自动关闭；UDP 会话会按 60s 空闲回收。
- `tunnels.properties` 为单文件持久化，删掉即清空所有隧道。