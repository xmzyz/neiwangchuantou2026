package com.natp.config;

import com.natp.common.Logger;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 隧道配置的持久化。文本格式：
 *   # 注释
 *   id|name|client|protocol|localPort|remotePort|description|localHost
 * 用读锁支持并发读，写锁保证一致性，修改后立刻原子写回文件。
 */
public final class ConfigStore {

    private final File file;
    private final Map<String, TunnelConfig> tunnels = new LinkedHashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    public ConfigStore(String path) {
        this.file = new File(path);
    }

    public List<TunnelConfig> list() {
        lock.readLock().lock();
        try {
            return new ArrayList<>(tunnels.values());
        } finally {
            lock.readLock().unlock();
        }
    }

    public TunnelConfig get(String id) {
        lock.readLock().lock();
        try {
            return tunnels.get(id);
        } finally {
            lock.readLock().unlock();
        }
    }

    public synchronized void load() throws java.io.IOException {
        lock.writeLock().lock();
        try {
            tunnels.clear();
            if (!file.exists()) {
                Logger.info("Tunnel config file not found, starting empty: " + file.getAbsolutePath());
                return;
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                int n = 0;
                while ((line = r.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] parts = line.split("\\|", -1);
                    if (parts.length < 7) {
                        Logger.warn("Bad tunnel line, skip: " + line);
                        continue;
                    }
                    try {
                        TunnelConfig t = new TunnelConfig(
                                parts[0], parts[1], parts[2], parts[3],
                                Integer.parseInt(parts[4]),
                                Integer.parseInt(parts[5]),
                                parts[6]);
                        // 兼容旧文件：没有第 8 列时默认本机
                        if (parts.length > 7 && !parts[7].trim().isEmpty()) t.localHost = parts[7].trim();
                        tunnels.put(t.id, t);
                        n++;
                    } catch (NumberFormatException e) {
                        Logger.warn("Bad tunnel line (number), skip: " + line);
                    }
                }
                Logger.info("Loaded " + n + " tunnel(s) from " + file.getAbsolutePath());
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    public synchronized TunnelConfig add(TunnelConfig t) {
        lock.writeLock().lock();
        try {
            tunnels.put(t.id, t);
            persist();
            return t;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public synchronized TunnelConfig update(TunnelConfig t) {
        lock.writeLock().lock();
        try {
            if (!tunnels.containsKey(t.id)) {
                throw new IllegalArgumentException("Tunnel not found: " + t.id);
            }
            tunnels.put(t.id, t);
            persist();
            return t;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public synchronized boolean delete(String id) {
        lock.writeLock().lock();
        try {
            TunnelConfig removed = tunnels.remove(id);
            if (removed != null) persist();
            return removed != null;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** 查找相同 (protocol, remotePort) 的隧道，用于启动监听前查重。 */
    public TunnelConfig findByRemote(String protocol, int remotePort) {
        lock.readLock().lock();
        try {
            for (TunnelConfig t : tunnels.values()) {
                if (t.protocol.equalsIgnoreCase(protocol) && t.remotePort == remotePort) {
                    return t;
                }
            }
            return null;
        } finally {
            lock.readLock().unlock();
        }
    }

    /** 查找该客户端的所有隧道。 */
    public List<TunnelConfig> listByClient(String clientName) {
        lock.readLock().lock();
        try {
            List<TunnelConfig> list = new ArrayList<>();
            for (TunnelConfig t : tunnels.values()) {
                if (t.client.equalsIgnoreCase(clientName)) list.add(t);
            }
            return list;
        } finally {
            lock.readLock().unlock();
        }
    }

    /** 把当前所有隧道原子写回磁盘（先写临时文件再 rename）。 */
    private void persist() {
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
            w.write("# id|name|client|protocol|localPort|remotePort|description|localHost");
            w.newLine();
            for (TunnelConfig t : tunnels.values()) {
                w.write(escape(t.id)); w.write('|');
                w.write(escape(t.name)); w.write('|');
                w.write(escape(t.client)); w.write('|');
                w.write(escape(t.protocol)); w.write('|');
                w.write(String.valueOf(t.localPort)); w.write('|');
                w.write(String.valueOf(t.remotePort)); w.write('|');
                w.write(escape(t.description)); w.write('|');
                w.write(escape(t.localHost));
                w.newLine();
            }
        } catch (IOException e) {
            Logger.error("Failed to write tunnel config tmp file", e);
            return;
        }
        if (!tmp.renameTo(file)) {
            // Windows 上 rename 可能因为目标文件被占用失败，尝试覆盖
            try {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ex) {
                Logger.error("Failed to replace tunnel config file", ex);
            }
        }
    }

    private static String escape(String s) {
        if (s == null) return "";
        // 我们的格式用 | 分隔，但内部字段名/描述里也不应有 |。直接拒绝写入以避免解析错误。
        if (s.indexOf('|') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Field contains reserved char (|, \\n, \\r): " + s);
        }
        return s;
    }

    public Map<String, Object> debugSnapshot() {
        Map<String, Object> m = new HashMap<>();
        m.put("count", tunnels.size());
        m.put("file", file.getAbsolutePath());
        m.put("items", Collections.unmodifiableList(list()));
        return m;
    }
}