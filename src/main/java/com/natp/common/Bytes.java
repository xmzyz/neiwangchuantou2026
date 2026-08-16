package com.natp.common;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** 编解码辅助。 */
public final class Bytes {
    private Bytes() {}

    public static String encodeBase64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    public static byte[] decodeBase64(String s) {
        return Base64.getDecoder().decode(s);
    }

    public static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public static String utf8(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }
}