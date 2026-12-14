package com.bambu.x1cmonitor;

import android.content.Context;
import android.content.SharedPreferences;

public final class AppConfig {
    public static final String MODE_AUTO = "AUTO";       // Default: Direct X1C primary, NUC HTTP fallback + NUC Live MJPEG
    public static final String MODE_DIRECT = "DIRECT";   // Direct X1C TLS 1.2 MQTT only
    public static final String MODE_NUC = "NUC";         // NUC Wi-Fi HTTP bridge only

    private static final String PREFS_NAME = "x1c_monitor_prefs";

    public String mode;
    public String nucUrl;
    public String x1cIp;
    public String x1cAccessCode;
    public String x1cSerial;
    public boolean keepScreenOn;

    public static AppConfig load(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        AppConfig cfg = new AppConfig();
        cfg.mode = p.getString("mode", MODE_AUTO);
        cfg.nucUrl = trimTrailingSlash(p.getString("nuc_url", "http://192.168.1.50:8080"));
        cfg.x1cIp = p.getString("x1c_ip", "192.168.1.100").trim();
        cfg.x1cAccessCode = p.getString("x1c_code", "").trim();
        cfg.x1cSerial = p.getString("x1c_serial", "").trim();
        cfg.keepScreenOn = p.getBoolean("keep_screen_on", true);
        return cfg;
    }

    public void save(Context ctx) {
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit();
        ed.putString("mode", mode);
        ed.putString("nuc_url", trimTrailingSlash(nucUrl));
        ed.putString("x1c_ip", x1cIp.trim());
        ed.putString("x1c_code", x1cAccessCode.trim());
        ed.putString("x1c_serial", x1cSerial.trim());
        ed.putBoolean("keep_screen_on", keepScreenOn);
        ed.commit();
    }

    public AppConfig copy() {
        AppConfig c = new AppConfig();
        c.mode = this.mode;
        c.nucUrl = this.nucUrl;
        c.x1cIp = this.x1cIp;
        c.x1cAccessCode = this.x1cAccessCode;
        c.x1cSerial = this.x1cSerial;
        c.keepScreenOn = this.keepScreenOn;
        return c;
    }

    public static String trimTrailingSlash(String s) {
        if (s == null) return "";
        String t = s.trim();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }
}
