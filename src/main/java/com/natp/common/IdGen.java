package com.natp.common;

import java.util.concurrent.atomic.AtomicLong;

/** 简单的会话/隧道 ID 生成器。 */
public final class IdGen {
    private static final AtomicLong CTR = new AtomicLong(System.nanoTime() & 0xffffff);

    public static String next() {
        return Long.toHexString(CTR.incrementAndGet());
    }

    private IdGen() {}
}