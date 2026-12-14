package com.bambu.x1cmonitor.net;

import android.os.Handler;
import android.os.Looper;

import com.bambu.x1cmonitor.AppConfig;
import com.bambu.x1cmonitor.model.PrinterState;

/**
 * Hybrid Telemetry & Command Engine:
 * - AUTO (default): Direct X1C TLS 1.2 MQTT primary! If Direct MQTT is disconnected >6s,
 *   automatically activates NUC HTTP fallback until Direct MQTT reconnects.
 * - DIRECT: Direct X1C TLS 1.2 MQTT only.
 * - NUC: NUC Wi-Fi HTTP bridge only.
 */
public final class TelemetryEngine {

    public interface Listener {
        void onStateUpdated(PrinterState state);
        void onCommandResult(boolean ok, String message);
    }

    private final AppConfig config;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private DirectMqttTransport directTransport;
    private NucHttpTransport nucTransport;
    private volatile boolean started = false;
    private volatile boolean usingNucFallback = false;

    private final Runnable autoFallbackCheck = new Runnable() {
        public void run() {
            if (!started || !AppConfig.MODE_AUTO.equals(config.mode)) return;
            if (directTransport != null && !directTransport.isConnected()) {
                if (!usingNucFallback && nucTransport != null) {
                    usingNucFallback = true;
                    nucTransport.start();
                }
            }
        }
    };

    public TelemetryEngine(AppConfig config, Listener listener) {
        this.config = config.copy();
        this.listener = listener;
    }

    public void start() {
        if (started) return;
        started = true;
        usingNucFallback = false;

        directTransport = new DirectMqttTransport(config, new DirectMqttTransport.Callback() {
            public void onDirectState(final PrinterState state) {
                if (!started) return;
                if (state.connected || !usingNucFallback) {
                    postState(state);
                }
            }

            public void onDirectStatusChanged(boolean connected, String error) {
                if (!started) return;
                if (connected) {
                    mainHandler.removeCallbacks(autoFallbackCheck);
                    if (usingNucFallback && nucTransport != null) {
                        usingNucFallback = false;
                        nucTransport.stop();
                    }
                } else if (AppConfig.MODE_AUTO.equals(config.mode)) {
                    mainHandler.removeCallbacks(autoFallbackCheck);
                    mainHandler.postDelayed(autoFallbackCheck, 6000L);
                }
            }
        });

        nucTransport = new NucHttpTransport(config, new NucHttpTransport.Callback() {
            public void onNucState(PrinterState state) {
                if (!started) return;
                if (AppConfig.MODE_NUC.equals(config.mode) || usingNucFallback) {
                    postState(state);
                }
            }

            public void onNucError(String err) {
                if (!started) return;
                if (AppConfig.MODE_NUC.equals(config.mode)) {
                    PrinterState offline = new PrinterState();
                    offline.connected = false;
                    offline.source = "NUC";
                    offline.printerIp = config.x1cIp;
                    offline.errorDetail = err;
                    postState(offline);
                }
            }
        });

        if (AppConfig.MODE_NUC.equals(config.mode)) {
            nucTransport.start();
        } else if (AppConfig.MODE_DIRECT.equals(config.mode)) {
            directTransport.start();
        } else {
            // AUTO: Direct X1C primary, schedule NUC failover if Direct doesn't connect in 6s
            directTransport.start();
            mainHandler.postDelayed(autoFallbackCheck, 6000L);
        }
    }

    public void stop() {
        started = false;
        mainHandler.removeCallbacks(autoFallbackCheck);
        if (directTransport != null) directTransport.stop();
        if (nucTransport != null) nucTransport.stop();
    }

    public void sendCommand(final String cmd, final Integer value, final String label) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    boolean useDirect = !AppConfig.MODE_NUC.equals(config.mode)
                            && directTransport != null
                            && directTransport.isConnected();
                    if (useDirect) {
                        directTransport.sendCommand(cmd, value);
                    } else if (!AppConfig.MODE_DIRECT.equals(config.mode) && nucTransport != null) {
                        nucTransport.sendCommand(cmd, value);
                        // Trigger quick refresh from NUC
                        try {
                            Thread.sleep(350L);
                            nucTransport.pollOnce();
                        } catch (Exception ignored) {
                        }
                    } else {
                        throw new Exception("Direct X1C MQTT not connected");
                    }
                    postCommandResult(true, "OK: " + label);
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "Command failed";
                    postCommandResult(false, "Failed: " + msg);
                }
            }
        }, "x1c-cmd").start();
    }

    private void postState(final PrinterState state) {
        mainHandler.post(new Runnable() {
            public void run() {
                if (started) listener.onStateUpdated(state);
            }
        });
    }

    private void postCommandResult(final boolean ok, final String message) {
        mainHandler.post(new Runnable() {
            public void run() {
                listener.onCommandResult(ok, message);
            }
        });
    }
}
