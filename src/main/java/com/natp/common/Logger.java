package com.natp.common;

import java.text.SimpleDateFormat;
import java.util.Date;

public final class Logger {
    private static final SimpleDateFormat FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");

    public static synchronized void info(String msg) {
        System.out.println(FMT.format(new Date()) + " [INFO] " + msg);
    }

    public static synchronized void warn(String msg) {
        System.out.println(FMT.format(new Date()) + " [WARN] " + msg);
    }

    public static synchronized void error(String msg, Throwable t) {
        System.err.println(FMT.format(new Date()) + " [ERROR] " + msg);
        if (t != null) t.printStackTrace(System.err);
    }

    public static synchronized void error(String msg) {
        System.err.println(FMT.format(new Date()) + " [ERROR] " + msg);
    }

    private Logger() {}
}