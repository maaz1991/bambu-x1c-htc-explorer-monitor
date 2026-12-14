package com.bambu.x1cmonitor.net;

import com.bambu.x1cmonitor.AppConfig;
import com.bambu.x1cmonitor.model.BambuParser;
import com.bambu.x1cmonitor.model.PrinterState;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * NUC Wi-Fi HTTP Bridge transport (GET /api/status, POST /api/command).
 */
public final class NucHttpTransport {

    public interface Callback {
        void onNucState(PrinterState state);
        void onNucError(String err);
    }

    private final AppConfig config;
    private final Callback callback;
    private volatile boolean running = false;
    private Thread pollerThread = null;

    public NucHttpTransport(AppConfig config, Callback callback) {
        this.config = config;
        this.callback = callback;
    }

    public boolean isRunning() {
        return running;
    }

    public void start() {
        if (running) return;
        running = true;
        pollerThread = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    pollOnce();
                    try {
                        Thread.sleep(2000L);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        }, "x1c-nuc-http");
        pollerThread.start();
    }

    public void stop() {
        running = false;
        if (pollerThread != null) {
            pollerThread.interrupt();
        }
    }

    public void pollOnce() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(config.nucUrl + "/api/status?_t=" + System.currentTimeMillis());
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(3000);
            conn.setRequestMethod("GET");
            conn.setUseCaches(false);
            int code = conn.getResponseCode();
            if (code == 200) {
                String body = readAllUtf8(conn.getInputStream());
                PrinterState st = BambuParser.fromNucStatus(new JSONObject(body));
                callback.onNucState(st);
            } else {
                callback.onNucError("NUC HTTP " + code);
            }
        } catch (Exception e) {
            callback.onNucError("NUC unreachable: " + (e.getMessage() != null ? e.getMessage() : "timeout"));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public void sendCommand(String cmd, Integer value) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(config.nucUrl + "/api/command");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(4000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");

            JSONObject body = new JSONObject();
            body.put("command", cmd);
            if (value != null) body.put("value", value.intValue());
            byte[] bytes = body.toString().getBytes("UTF-8");

            OutputStream os = conn.getOutputStream();
            os.write(bytes);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code != 200) {
                throw new Exception("NUC HTTP " + code);
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAllUtf8(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }
}
