package com.natp.protocol;

import com.natp.common.Bytes;
import com.natp.common.Json;

import java.util.LinkedHashMap;
import java.util.Map;

/** 协议消息：基于 JSON 单行消息（以 \n 分隔）。 */
public final class Message {

    public final String type;
    public final Map<String, Object> fields;

    public Message(String type, Map<String, Object> fields) {
        this.type = type;
        this.fields = fields;
    }

    public static Message auth(String name, String password) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.AUTH);
        m.put("n", name);
        m.put("p", password);
        return new Message(MessageType.AUTH, m);
    }

    public static Message authOk() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.AUTH_OK);
        return new Message(MessageType.AUTH_OK, m);
    }

    public static Message authErr(String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.AUTH_ERR);
        m.put("m", reason);
        return new Message(MessageType.AUTH_ERR, m);
    }

    public static Message open(String id, String protocol, String localHost, int localPort) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.OPEN);
        m.put("id", id);
        m.put("p", protocol);
        m.put("lp", localPort);
        if (localHost != null && !localHost.isEmpty()) m.put("lh", localHost);
        return new Message(MessageType.OPEN, m);
    }

    public static Message data(String id, byte[] payload) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.DATA);
        m.put("id", id);
        m.put("d", Bytes.encodeBase64(payload));
        return new Message(MessageType.DATA, m);
    }

    public static Message dataUdp(String id, byte[] payload, String srcAddr) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.DATA);
        m.put("id", id);
        m.put("d", Bytes.encodeBase64(payload));
        m.put("sa", srcAddr);
        return new Message(MessageType.DATA, m);
    }

    public static Message close(String id) {
        return close(id, null);
    }

    public static Message close(String id, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.CLOSE);
        m.put("id", id);
        if (reason != null) m.put("r", reason);
        return new Message(MessageType.CLOSE, m);
    }

    public static Message ping() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.PING);
        return new Message(MessageType.PING, m);
    }

    public static Message pong() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", MessageType.PONG);
        return new Message(MessageType.PONG, m);
    }

    public String encode() {
        return Json.stringify(fields);
    }

    public static Message decode(String json) {
        Map<String, Object> obj = Json.parseObject(json);
        Object t = obj.get("t");
        if (!(t instanceof String)) {
            throw new IllegalArgumentException("Message missing type: " + json);
        }
        return new Message((String) t, obj);
    }
}