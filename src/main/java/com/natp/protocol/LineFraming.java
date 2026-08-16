package com.natp.protocol;

import com.natp.common.Json;
import com.natp.common.Logger;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 基于行的协议编解码（每条消息以 \n 结束）。同一连接上 write/read 都需要同步。
 * 写操作：把调用者锁外层；读操作：从独立读循环中调用 handleMessage。
 */
public final class LineFraming {

    public interface Handler {
        void onMessage(Message msg);
        void onDisconnect(Throwable cause);
    }

    private final Socket socket;
    private final Handler handler;
    private final BufferedReader reader;
    private final BufferedWriter writer;
    private final String peer;

    public LineFraming(Socket socket, Handler handler) throws IOException {
        this.socket = socket;
        this.handler = handler;
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        this.reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        this.writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        this.peer = String.valueOf(socket.getRemoteSocketAddress());
    }

    public String peer() { return peer; }

    public void send(Message msg) {
        synchronized (writer) {
            try {
                writer.write(msg.encode());
                writer.write('\n');
                writer.flush();
            } catch (IOException e) {
                throw new RuntimeException("send failed", e);
            }
        }
    }

    /** 启动读循环（阻塞）。读到流结束或异常后回调 onDisconnect。 */
    public void readLoop() {
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) continue;
                try {
                    Message msg = Message.decode(line);
                    handler.onMessage(msg);
                } catch (Exception e) {
                    Logger.warn("[" + peer + "] bad message: " + line + " (" + e.getMessage() + ")");
                }
            }
            handler.onDisconnect(null);
        } catch (IOException e) {
            handler.onDisconnect(e);
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    public void close() {
        try { socket.close(); } catch (IOException ignored) {}
    }

    /** 工具：把任意对象转 JSON 字符串（用于日志）。 */
    public static String json(Object o) {
        try { return Json.stringify(o); } catch (Exception e) { return String.valueOf(o); }
    }
}