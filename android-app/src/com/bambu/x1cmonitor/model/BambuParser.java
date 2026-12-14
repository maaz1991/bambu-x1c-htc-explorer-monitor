package com.bambu.x1cmonitor.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Parses both:
 * 1) NUC HTTP Bridge JSON (/api/status)
 * 2) Raw Bambu Lab X1C MQTT report delta JSON (device/<serial>/report) with deep merge.
 */
public final class BambuParser {

    private static final Map<Integer, String> STAGE_MAP = new HashMap<Integer, String>();
    static {
        STAGE_MAP.put(-1, "Idle");
        STAGE_MAP.put(0, "Printing");
        STAGE_MAP.put(1, "Auto Bed Leveling");
        STAGE_MAP.put(2, "Preheating Bed");
        STAGE_MAP.put(3, "Vibration Comp");
        STAGE_MAP.put(4, "Changing Filament");
        STAGE_MAP.put(5, "M400 Pause");
        STAGE_MAP.put(6, "Paused (Runout)");
        STAGE_MAP.put(7, "Heating Hotend");
        STAGE_MAP.put(8, "Calibrating Extrusion");
        STAGE_MAP.put(9, "Scanning Bed");
        STAGE_MAP.put(10, "1st Layer Inspect");
        STAGE_MAP.put(11, "ID Build Plate");
        STAGE_MAP.put(12, "Calibrating Lidar");
        STAGE_MAP.put(13, "Homing Toolhead");
        STAGE_MAP.put(14, "Cleaning Nozzle");
        STAGE_MAP.put(15, "Check Extruder Temp");
        STAGE_MAP.put(16, "Paused by User");
        STAGE_MAP.put(17, "Front Cover Off");
        STAGE_MAP.put(18, "Calibrating Lidar");
        STAGE_MAP.put(19, "Flow Calibration");
        STAGE_MAP.put(20, "Nozzle Temp Error");
        STAGE_MAP.put(21, "Bed Temp Error");
        STAGE_MAP.put(22, "Unloading Filament");
        STAGE_MAP.put(23, "Step Loss Pause");
        STAGE_MAP.put(24, "Loading Filament");
        STAGE_MAP.put(25, "Motor Noise Calib");
        STAGE_MAP.put(26, "AMS Lost Pause");
        STAGE_MAP.put(27, "Low Fan Speed");
        STAGE_MAP.put(28, "Chamber Ctrl Error");
        STAGE_MAP.put(29, "Cooling Chamber");
        STAGE_MAP.put(30, "User Gcode Pause");
        STAGE_MAP.put(31, "Motor Noise Test");
        STAGE_MAP.put(32, "Nozzle Covered");
        STAGE_MAP.put(33, "Cutter Error");
        STAGE_MAP.put(34, "1st Layer Error");
        STAGE_MAP.put(35, "Nozzle Clog");
        STAGE_MAP.put(54, "Preparing Print");
        STAGE_MAP.put(255, "Idle");
    }

    public static String speedName(int lvl) {
        switch (lvl) {
            case 1: return "Silent";
            case 3: return "Sport";
            case 4: return "Ludicrous";
            default: return "Standard";
        }
    }

    public static int safeInt(Object o, int def) {
        if (o == null || o == JSONObject.NULL) return def;
        if (o instanceof Number) return ((Number) o).intValue();
        try {
            String s = String.valueOf(o).trim();
            if (s.length() == 0) return def;
            return (int) Double.parseDouble(s);
        } catch (Exception e) {
            return def;
        }
    }

    public static float safeFloat(Object o, float def) {
        if (o == null || o == JSONObject.NULL) return def;
        if (o instanceof Number) return ((Number) o).floatValue();
        try {
            String s = String.valueOf(o).trim();
            if (s.length() == 0) return def;
            return Float.parseFloat(s);
        } catch (Exception e) {
            return def;
        }
    }

    public static int fanLevelToPct(Object o) {
        int raw = safeInt(o, 0);
        if (raw <= 0) return 0;
        if (raw <= 15) return (int) Math.round((raw / 15.0) * 100.0);
        return Math.min(100, raw);
    }

    public static String normalizeHexColor(String raw) {
        if (raw == null) return "#333333";
        String s = raw.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() >= 6) {
            String h = s.substring(0, 6).toUpperCase();
            try {
                Integer.parseInt(h, 16);
                return "#" + h;
            } catch (Exception ignored) {
            }
        }
        return "#333333";
    }

    /** Deep-merge incoming Bambu MQTT "print" delta JSON into persistent rawState. */
    public static void mergeRawPrintDelta(JSONObject target, JSONObject patch) {
        Iterator<?> it = patch.keys();
        while (it.hasNext()) {
            String key = String.valueOf(it.next());
            Object val = patch.opt(key);
            if (val == null) continue;
            try {
                if ("lights_report".equals(key) && val instanceof JSONArray) {
                    mergeLights(target, (JSONArray) val);
                } else if ("ams".equals(key) && val instanceof JSONObject) {
                    mergeAms(target, (JSONObject) val);
                } else if (val instanceof JSONObject && target.opt(key) instanceof JSONObject) {
                    mergeRawPrintDelta(target.getJSONObject(key), (JSONObject) val);
                } else {
                    target.put(key, val);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static void mergeLights(JSONObject target, JSONArray incoming) throws Exception {
        JSONArray existing = target.optJSONArray("lights_report");
        if (existing == null) {
            target.put("lights_report", incoming);
            return;
        }
        Map<String, JSONObject> byNode = new HashMap<String, JSONObject>();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null && obj.has("node")) byNode.put(obj.optString("node"), obj);
        }
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject obj = incoming.optJSONObject(i);
            if (obj != null && obj.has("node")) byNode.put(obj.optString("node"), obj);
        }
        JSONArray merged = new JSONArray();
        for (JSONObject v : byNode.values()) merged.put(v);
        target.put("lights_report", merged);
    }

    private static void mergeAms(JSONObject target, JSONObject patchAms) throws Exception {
        JSONObject exAms = target.optJSONObject("ams");
        if (exAms == null) {
            target.put("ams", patchAms);
            return;
        }
        Iterator<?> it = patchAms.keys();
        while (it.hasNext()) {
            String k = String.valueOf(it.next());
            Object v = patchAms.opt(k);
            if ("ams".equals(k) && v instanceof JSONArray) {
                JSONArray exUnits = exAms.optJSONArray("ams");
                if (exUnits == null) {
                    exAms.put("ams", v);
                    continue;
                }
                Map<String, JSONObject> unitsById = new HashMap<String, JSONObject>();
                for (int i = 0; i < exUnits.length(); i++) {
                    JSONObject u = exUnits.optJSONObject(i);
                    if (u != null && u.has("id")) unitsById.put(u.optString("id"), u);
                }
                JSONArray newUnits = (JSONArray) v;
                for (int i = 0; i < newUnits.length(); i++) {
                    JSONObject u = newUnits.optJSONObject(i);
                    if (u == null || !u.has("id")) continue;
                    String uid = u.optString("id");
                    JSONObject oldU = unitsById.get(uid);
                    if (oldU == null) {
                        unitsById.put(uid, u);
                    } else {
                        Iterator<?> uit = u.keys();
                        while (uit.hasNext()) {
                            String uk = String.valueOf(uit.next());
                            Object uv = u.opt(uk);
                            if ("tray".equals(uk) && uv instanceof JSONArray) {
                                mergeTrays(oldU, (JSONArray) uv);
                            } else {
                                oldU.put(uk, uv);
                            }
                        }
                    }
                }
                JSONArray outUnits = new JSONArray();
                for (JSONObject u : unitsById.values()) outUnits.put(u);
                exAms.put("ams", outUnits);
            } else {
                exAms.put(k, v);
            }
        }
    }

    private static void mergeTrays(JSONObject unitObj, JSONArray incoming) throws Exception {
        JSONArray oldTrays = unitObj.optJSONArray("tray");
        if (oldTrays == null) {
            unitObj.put("tray", incoming);
            return;
        }
        Map<String, JSONObject> byId = new HashMap<String, JSONObject>();
        for (int i = 0; i < oldTrays.length(); i++) {
            JSONObject t = oldTrays.optJSONObject(i);
            if (t != null && t.has("id")) byId.put(t.optString("id"), t);
        }
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject t = incoming.optJSONObject(i);
            if (t == null || !t.has("id")) continue;
            String tid = t.optString("id");
            JSONObject oldT = byId.get(tid);
            if (oldT == null) {
                byId.put(tid, t);
            } else {
                Iterator<?> tit = t.keys();
                while (tit.hasNext()) {
                    String tk = String.valueOf(tit.next());
                    oldT.put(tk, t.opt(tk));
                }
            }
        }
        JSONArray out = new JSONArray();
        for (JSONObject t : byId.values()) out.put(t);
        unitObj.put("tray", out);
    }

    /** Convert merged raw Bambu MQTT print JSON -> PrinterState. */
    public static PrinterState fromRawPrint(JSONObject p, boolean connected, long lastTsMs, String ip, String err) {
        PrinterState st = new PrinterState();
        st.connected = connected;
        st.hasTelemetry = lastTsMs > 0;
        st.lastUpdateMs = lastTsMs;
        st.source = "DIRECT";
        st.printerIp = ip;
        st.errorDetail = err;

        String gState = p.optString("gcode_state", "UNKNOWN").toUpperCase();
        st.gcodeState = gState;
        st.stgCur = safeInt(p.opt("stg_cur"), -1);
        st.stgName = resolveStageName(st.stgCur, gState);

        String sub = p.optString("subtask_name", "").trim();
        if (sub.length() == 0) {
            String gf = p.optString("gcode_file", "");
            int idx = gf.lastIndexOf('/');
            sub = idx >= 0 ? gf.substring(idx + 1) : gf;
        }
        st.subtaskName = sub;
        st.mcPercent = safeInt(p.opt("mc_percent"), 0);
        st.mcRemainingTime = safeInt(p.opt("mc_remaining_time"), 0);
        st.layerNum = safeInt(p.opt("layer_num"), 0);
        st.totalLayerNum = safeInt(p.opt("total_layer_num"), 0);

        st.nozzleTemper = safeFloat(p.opt("nozzle_temper"), 0f);
        st.nozzleTargetTemper = safeFloat(p.opt("nozzle_target_temper"), 0f);
        st.bedTemper = safeFloat(p.opt("bed_temper"), 0f);
        st.bedTargetTemper = safeFloat(p.opt("bed_target_temper"), 0f);
        st.chamberTemper = extractChamberTemp(p);

        st.chamberLightOn = parseChamberLight(p);
        st.partFanPct = fanLevelToPct(p.opt("cooling_fan_speed"));
        st.auxFanPct = fanLevelToPct(p.opt("big_fan1_speed"));
        st.chamberFanPct = fanLevelToPct(p.opt("big_fan2_speed"));

        int spd = safeInt(p.opt("spd_lvl"), 2);
        if (spd < 1 || spd > 4) spd = 2;
        st.spdLvl = spd;
        st.spdName = speedName(spd);

        st.printError = safeInt(p.opt("print_error"), 0);
        st.printErrorHex = String.format("0x%08X", st.printError);
        JSONArray hms = p.optJSONArray("hms");
        st.hmsCount = hms != null ? hms.length() : 0;
        st.wifiSignal = p.optString("wifi_signal", "");

        parseRawAms(p, st);
        return st;
    }

    /** Convert NUC HTTP Bridge /api/status JSON -> PrinterState. */
    public static PrinterState fromNucStatus(JSONObject j) {
        PrinterState st = new PrinterState();
        st.connected = j.optBoolean("connected", false);
        st.hasTelemetry = j.optBoolean("has_telemetry", false);
        double stale = j.optDouble("stale_seconds", -1.0);
        st.lastUpdateMs = stale >= 0 ? (System.currentTimeMillis() - (long) (stale * 1000.0)) : 0L;
        st.source = "NUC";
        st.printerIp = j.optString("printer_ip", "192.168.1.100");
        st.errorDetail = j.isNull("mqtt_error") ? null : j.optString("mqtt_error", null);

        st.gcodeState = j.optString("gcode_state", "UNKNOWN").toUpperCase();
        st.subtaskName = j.optString("subtask_name", "");
        st.mcPercent = j.optInt("mc_percent", 0);
        st.mcRemainingTime = j.optInt("mc_remaining_time", 0);
        st.layerNum = j.optInt("layer_num", 0);
        st.totalLayerNum = j.optInt("total_layer_num", 0);
        st.stgCur = j.optInt("stg_cur", -1);
        st.stgName = j.optString("stg_name", resolveStageName(st.stgCur, st.gcodeState));

        st.nozzleTemper = (float) j.optDouble("nozzle_temper", 0.0);
        st.nozzleTargetTemper = (float) j.optDouble("nozzle_target_temper", 0.0);
        st.bedTemper = (float) j.optDouble("bed_temper", 0.0);
        st.bedTargetTemper = (float) j.optDouble("bed_target_temper", 0.0);
        if (!j.isNull("chamber_temper")) {
            st.chamberTemper = (float) j.optDouble("chamber_temper", 0.0);
        }

        st.chamberLightOn = "on".equalsIgnoreCase(j.optString("chamber_light", "off"));
        st.partFanPct = j.optInt("part_fan_pct", 0);
        st.auxFanPct = j.optInt("aux_fan_pct", 0);
        st.chamberFanPct = j.optInt("chamber_fan_pct", 0);
        st.spdLvl = j.optInt("spd_lvl", 2);
        st.spdName = j.optString("spd_name", speedName(st.spdLvl));

        st.printError = j.optInt("print_error", 0);
        st.printErrorHex = j.optString("print_error_hex", String.format("0x%08X", st.printError));
        st.hmsCount = j.optInt("hms_count", 0);
        st.wifiSignal = j.optString("wifi_signal", "");

        JSONObject ams = j.optJSONObject("ams");
        if (ams != null) {
            JSONArray units = ams.optJSONArray("units");
            if (units != null) {
                for (int i = 0; i < units.length(); i++) {
                    JSONObject u = units.optJSONObject(i);
                    if (u == null) continue;
                    PrinterState.AmsUnit au = new PrinterState.AmsUnit();
                    au.id = u.optInt("id", 0);
                    au.isHt = u.optBoolean("is_ht", au.id >= 128);
                    au.temp = (float) u.optDouble("temp", 0.0);
                    au.humidity = u.optInt("humidity", 0);
                    st.units.add(au);
                }
            }
            JSONArray trays = ams.optJSONArray("trays");
            if (trays != null) {
                for (int i = 0; i < trays.length(); i++) {
                    JSONObject t = trays.optJSONObject(i);
                    if (t == null) continue;
                    PrinterState.AmsTray at = new PrinterState.AmsTray();
                    at.unitId = t.optInt("unit_id", 0);
                    at.isHt = t.optBoolean("is_ht", at.unitId >= 128);
                    at.slotIndex = t.optInt("slot_index", 0);
                    at.label = t.optString("label", "A1");
                    at.type = t.optString("type", "--");
                    at.colorHex = normalizeHexColor(t.optString("color", "#333333"));
                    at.remain = t.optInt("remain", -1);
                    at.loaded = t.optBoolean("loaded", false);
                    at.active = t.optBoolean("active", false);
                    st.trays.add(at);
                }
            }
        }
        return st;
    }

    private static String resolveStageName(int stgCur, String gState) {
        if (stgCur == -1 || stgCur == 255) {
            if ("FINISH".equals(gState)) return "Print Complete";
            if ("FAILED".equals(gState)) return "Print Failed";
            if ("PAUSE".equals(gState)) return "Paused";
            if ("RUNNING".equals(gState)) return "Printing";
            return "Idle";
        }
        String mapped = STAGE_MAP.get(stgCur);
        return mapped != null ? mapped : ("Stage " + stgCur);
    }

    private static Float extractChamberTemp(JSONObject p) {
        if (p.has("chamber_temper") && !p.isNull("chamber_temper")) {
            return safeFloat(p.opt("chamber_temper"), 0f);
        }
        Object raw = null;
        JSONObject dev = p.optJSONObject("device");
        if (dev != null) {
            JSONObject ctc = dev.optJSONObject("ctc");
            if (ctc != null) {
                JSONObject info = ctc.optJSONObject("info");
                if (info != null && !info.isNull("temp")) raw = info.opt("temp");
            }
        }
        if (raw == null) {
            JSONObject info = p.optJSONObject("info");
            if (info != null && !info.isNull("temp")) raw = info.opt("temp");
        }
        if (raw instanceof Number) {
            int iv = ((Number) raw).intValue();
            if (iv > 1000) {
                int actual = iv & 0xFFFF;
                if (actual >= 0x8000) actual -= 0x10000;
                return (float) actual;
            }
            return ((Number) raw).floatValue();
        }
        return null;
    }

    private static boolean parseChamberLight(JSONObject p) {
        JSONArray lights = p.optJSONArray("lights_report");
        if (lights == null) return false;
        for (int i = 0; i < lights.length(); i++) {
            JSONObject entry = lights.optJSONObject(i);
            if (entry != null && "chamber_light".equals(entry.optString("node"))) {
                return "on".equalsIgnoreCase(entry.optString("mode", "off"));
            }
        }
        return false;
    }

    private static void parseRawAms(JSONObject p, PrinterState st) {
        JSONObject amsRoot = p.optJSONObject("ams");
        if (amsRoot == null) return;
        JSONArray units = amsRoot.optJSONArray("ams");
        if (units == null) return;

        int trayNow = safeInt(amsRoot.opt("tray_now"), 255);
        int snowVal = 65535;
        JSONObject dev = p.optJSONObject("device");
        if (dev != null) {
            JSONObject ext = dev.optJSONObject("extruder");
            if (ext != null) {
                JSONArray infoArr = ext.optJSONArray("info");
                if (infoArr != null && infoArr.length() > 0) {
                    JSONObject e0 = infoArr.optJSONObject(0);
                    if (e0 != null) snowVal = safeInt(e0.opt("snow"), 65535);
                }
            }
        }

        int htCount = 0;
        for (int i = 0; i < units.length(); i++) {
            JSONObject u = units.optJSONObject(i);
            if (u != null && safeInt(u.opt("id"), 0) >= 128) htCount++;
        }

        for (int i = 0; i < units.length(); i++) {
            JSONObject u = units.optJSONObject(i);
            if (u == null) continue;
            int uid = safeInt(u.opt("id"), 0);
            boolean isHt = uid >= 128;

            PrinterState.AmsUnit au = new PrinterState.AmsUnit();
            au.id = uid;
            au.isHt = isHt;
            au.temp = safeFloat(u.opt("temp"), 0f);
            au.humidity = safeInt(u.has("humidity_raw") ? u.opt("humidity_raw") : u.opt("humidity"), 0);
            st.units.add(au);

            JSONArray trays = u.optJSONArray("tray");
            if (trays == null) continue;
            for (int j = 0; j < trays.length(); j++) {
                JSONObject t = trays.optJSONObject(j);
                if (t == null) continue;
                int tid = safeInt(t.opt("id"), 0);
                PrinterState.AmsTray at = new PrinterState.AmsTray();
                at.unitId = uid;
                at.isHt = isHt;
                at.slotIndex = tid;
                if (isHt) {
                    int htIdx = uid - 128 + 1;
                    at.label = htCount <= 1 ? "HT" : ("HT" + htIdx);
                    at.active = (trayNow == uid)
                            || (trayNow == (16 + (uid - 128)))
                            || (snowVal != 65535 && snowVal == ((uid << 8) | tid));
                } else {
                    char letter = (char) ('A' + (uid % 26));
                    at.label = "" + letter + (tid + 1);
                    int globalId = uid * 4 + tid;
                    at.active = (trayNow == globalId)
                            || (snowVal != 65535 && snowVal == ((uid << 8) | tid));
                }

                String tType = t.optString("tray_type", "").trim();
                at.loaded = tType.length() > 0;
                at.type = at.loaded ? tType : "Empty";
                String rawCol = t.optString("tray_color", "");
                if (rawCol.length() == 0) {
                    JSONArray cols = t.optJSONArray("cols");
                    if (cols != null && cols.length() > 0) rawCol = cols.optString(0, "");
                }
                at.colorHex = at.loaded ? normalizeHexColor(rawCol) : "#222222";
                at.remain = safeInt(t.opt("remain"), -1);
                st.trays.add(at);
            }
        }

        Collections.sort(st.units, new Comparator<PrinterState.AmsUnit>() {
            public int compare(PrinterState.AmsUnit a, PrinterState.AmsUnit b) {
                return a.id - b.id;
            }
        });
        Collections.sort(st.trays, new Comparator<PrinterState.AmsTray>() {
            public int compare(PrinterState.AmsTray a, PrinterState.AmsTray b) {
                if (a.unitId != b.unitId) return a.unitId - b.unitId;
                return a.slotIndex - b.slotIndex;
            }
        });
    }
}
