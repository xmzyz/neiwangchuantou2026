package com.natp.web;

import com.natp.common.Logger;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 简单的服务端 Session（cookie id -> 过期时间戳）。 */
public final class SessionStore {

    private static final long TTL_MS = 8 * 60 * 60 * 1000L; // 8 小时
    private static final SecureRandom RNG = new SecureRandom();

    private final Map<String, Long> sessions = new ConcurrentHashMap<>();

    public String create() {
        byte[] bytes = new byte[24];
        RNG.nextBytes(bytes);
        String sid = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(sid, System.currentTimeMillis() + TTL_MS);
        return sid;
    }

    public boolean isValid(String sid) {
        if (sid == null) return false;
        Long exp = sessions.get(sid);
        if (exp == null) return false;
        if (exp < System.currentTimeMillis()) {
            sessions.remove(sid);
            return false;
        }
        return true;
    }

    public void invalidate(String sid) {
        if (sid != null) sessions.remove(sid);
    }

    public void sweep() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Long>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() < now) it.remove();
        }
    }
}