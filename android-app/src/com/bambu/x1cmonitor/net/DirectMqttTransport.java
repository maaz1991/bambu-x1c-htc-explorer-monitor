package com.bambu.x1cmonitor.net;

import android.util.Log;

import com.bambu.x1cmonitor.AppConfig;
import com.bambu.x1cmonitor.model.BambuParser;
import com.bambu.x1cmonitor.model.PrinterState;

import org.json.JSONObject;

/**
 * Direct TLS 1.2 MQTT transport straight to Bambu Lab X1C (:8883) over home Wi-Fi.
 * Works completely independently with zero NUC involvement.
 */
public final class DirectMqttTransport {

    private static final String TAG = "X1C-DirectMQTT";

    public interface Callback {
        void onDirectState(PrinterState state);
        void onDirectStatusChanged(boolean connected, String error);
    }

    private final AppConfig config;
    private final Callback callback;
    private final Object stateLock = new Object();
    private final JSONObject rawPrintState = new JSONObject();

    private volatile boolean running = false;
    private volatile boolean connected = false;
    private volatile long lastUpdateMs = 0L;
    private volatile String lastError = null;
    private volatile MiniMqttClient client = null;
    private Thread workerThread = null;
    private int seqId = 200;

    public DirectMqttTransport(AppConfig config, Callback callback) {
        this.config = config;
        this.callback = callback;
    }

    public boolean isConnected() {
        return connected;
    }

    public void start() {
        if (running) return;
        running = true;
        workerThread = new Thread(new Runnable() {
            public void run() {
                runLoop();
            }
        }, "x1c-direct-mqtt");
        workerThread.start();
    }

    public void stop() {
        running = false;
        connected = false;
        MiniMqttClient c = client;
        client = null;
        if (c != null) {
            c.close();
        }
        if (workerThread != null) {
            workerThread.interrupt();
        }
    }

    private synchronized String nextSeq() {
        seqId++;
        return String.valueOf(seqId);
    }

    private void runLoop() {
        final String reportTopic = "device/" + config.x1cSerial + "/report";
        final String requestTopic = "device/" + config.x1cSerial + "/request";
        String suffix = config.x1cSerial.length() > 6
                ? config.x1cSerial.substring(config.x1cSerial.length() - 6)
                : config.x1cSerial;
        final String clientId = "x1c-app-" + suffix + "-" + (System.currentTimeMillis() % 10000);

        while (running) {
            MiniMqttClient c = null;
            try {
                Log.i(TAG, "Connecting Direct TLS 1.2 MQTT to " + config.x1cIp + ":8883");
                c = MiniMqttClient.connect(
                        config.x1cIp,
                        8883,
                        clientId,
                        "bblp",
                        config.x1cAccessCode,
                        60
                );
                client = c;
                connected = true;
                lastError = null;
                callback.onDirectStatusChanged(true, null);

                c.subscribe(reportTopic);
                sendPushAll(c, requestTopic);

                long lastPingMs = System.currentTimeMillis();
                long lastPushAllMs = lastPingMs;

                MiniMqttClient.MessageListener listener = new MiniMqttClient.MessageListener() {
                    public void onMessage(String topic, String payloadUtf8) {
                        handlePayload(payloadUtf8);
                    }
                };

                while (running && !c.isClosed()) {
                    c.readOnce(listener);
                    long now = System.currentTimeMillis();
                    if (now - lastPingMs >= 25000L) {
                        c.ping();
                        lastPingMs = now;
                    }
                    if (now - lastPushAllMs >= 300000L) {
                        sendPushAll(c, requestTopic);
                        lastPushAllMs = now;
                    }
                }
            } catch (Exception e) {
                if (running) {
                    lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    Log.w(TAG, "Direct MQTT error: " + lastError);
                }
            } finally {
                connected = false;
                if (c != null) c.close();
                client = null;
                if (running) {
                    callback.onDirectStatusChanged(false, lastError);
                    emitSnapshot();
                    try {
                        Thread.sleep(3000L);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        }
    }

    private void sendPushAll(MiniMqttClient c, String requestTopic) throws Exception {
        String payload = "{\"pushing\":{\"sequence_id\":\"" + nextSeq()
                + "\",\"command\":\"pushall\",\"version\":1,\"push_target\":1}}";
        c.publish(requestTopic, payload);
    }

    private void handlePayload(String payloadUtf8) {
        try {
            JSONObject root = new JSONObject(payloadUtf8);
            JSONObject printSec = root.optJSONObject("print");
            if (printSec == null) return;
            synchronized (stateLock) {
                BambuParser.mergeRawPrintDelta(rawPrintState, printSec);
                lastUpdateMs = System.currentTimeMillis();
                lastError = null;
            }
            emitSnapshot();
        } catch (Exception e) {
            Log.w(TAG, "JSON parse warning: " + e.getMessage());
        }
    }

    private void emitSnapshot() {
        PrinterState snap;
        synchronized (stateLock) {
            snap = BambuParser.fromRawPrint(rawPrintState, connected, lastUpdateMs, config.x1cIp, lastError);
        }
        callback.onDirectState(snap);
    }

    public void sendCommand(String cmd, Integer value) throws Exception {
        MiniMqttClient c = client;
        if (!connected || c == null || c.isClosed()) {
            throw new Exception("Direct MQTT not connected");
        }
        String seq = nextSeq();
        String payload;
        if ("pause".equals(cmd)) {
            payload = "{\"print\":{\"sequence_id\":\"" + seq + "\",\"command\":\"pause\",\"param\":\"\"}}";
        } else if ("resume".equals(cmd)) {
            payload = "{\"print\":{\"sequence_id\":\"" + seq + "\",\"command\":\"resume\",\"param\":\"\"}}";
        } else if ("stop".equals(cmd)) {
            payload = "{\"print\":{\"sequence_id\":\"" + seq + "\",\"command\":\"stop\",\"param\":\"\"}}";
        } else if ("light_on".equals(cmd)) {
            payload = "{\"system\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"ledctrl\",\"led_node\":\"chamber_light\",\"led_mode\":\"on\","
                    + "\"led_on_time\":500,\"led_off_time\":500,\"loop_times\":0,\"interval_time\":0}}";
        } else if ("light_off".equals(cmd)) {
            payload = "{\"system\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"ledctrl\",\"led_node\":\"chamber_light\",\"led_mode\":\"off\","
                    + "\"led_on_time\":500,\"led_off_time\":500,\"loop_times\":0,\"interval_time\":0}}";
        } else if ("speed".equals(cmd) && value != null) {
            payload = "{\"print\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"print_speed\",\"param\":\"" + value + "\"}}";
        } else if (("fan_part".equals(cmd) || "fan_aux".equals(cmd) || "fan_chamber".equals(cmd)) && value != null) {
            int pIdx = "fan_part".equals(cmd) ? 1 : ("fan_aux".equals(cmd) ? 2 : 3);
            int pwm = (int) Math.round((value / 100.0) * 255.0);
            payload = "{\"print\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"gcode_line\",\"param\":\"M106 P" + pIdx + " S" + pwm + "\\n\"}}";
        } else if ("home".equals(cmd)) {
            if (isActivelyPrinting()) {
                throw new Exception("Homing blocked while printing");
            }
            payload = "{\"print\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"gcode_line\",\"param\":\"G28\\n\"}}";
        } else if (("jog_x".equals(cmd) || "jog_y".equals(cmd) || "jog_z".equals(cmd)) && value != null) {
            if (isActivelyPrinting()) {
                throw new Exception("Jogging blocked while printing");
            }
            int dist = value.intValue();
            if (dist < -100 || dist > 100 || dist == 0) {
                throw new Exception("Invalid jog distance");
            }
            String axis = cmd.substring(4).toUpperCase();
            int feed = "Z".equals(axis) ? 600 : 3000;
            payload = "{\"print\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"gcode_line\",\"param\":\"G91\\nG1 " + axis + dist
                    + " F" + feed + "\\nG90\\n\"}}";
        } else if ("bed_temp".equals(cmd) && value != null) {
            int t = Math.max(0, Math.min(110, value.intValue()));
            payload = "{\"print\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"gcode_line\",\"param\":\"M140 S" + t + "\\n\"}}";
        } else if ("nozzle_temp".equals(cmd) && value != null) {
            int t = Math.max(0, Math.min(300, value.intValue()));
            payload = "{\"print\":{\"sequence_id\":\"" + seq
                    + "\",\"command\":\"gcode_line\",\"param\":\"M104 S" + t + "\\n\"}}";
        } else {
            throw new Exception("Unknown command: " + cmd);
        }
        c.publish("device/" + config.x1cSerial + "/request", payload);
        Log.i(TAG, "Direct MQTT sent " + cmd + " val=" + value);
    }

    private boolean isActivelyPrinting() {
        synchronized (stateLock) {
            String gs = rawPrintState.optString("gcode_state", "").toUpperCase();
            return "RUNNING".equals(gs) || "PREPARE".equals(gs);
        }
    }
}
