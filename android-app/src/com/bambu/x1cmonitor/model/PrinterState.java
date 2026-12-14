package com.bambu.x1cmonitor.model;

import java.util.ArrayList;
import java.util.List;

public final class PrinterState {
    public boolean connected = false;
    public boolean hasTelemetry = false;
    public long lastUpdateMs = 0L;
    public String source = "DIRECT"; // "DIRECT" or "NUC"
    public String errorDetail = null;
    public String printerIp = "192.168.1.100";

    public String gcodeState = "UNKNOWN";
    public String subtaskName = "";
    public int mcPercent = 0;
    public int mcRemainingTime = 0;
    public int layerNum = 0;
    public int totalLayerNum = 0;
    public int stgCur = -1;
    public String stgName = "Connecting...";

    public float nozzleTemper = 0f;
    public float nozzleTargetTemper = 0f;
    public float bedTemper = 0f;
    public float bedTargetTemper = 0f;
    public Float chamberTemper = null;

    public boolean chamberLightOn = false;
    public int partFanPct = 0;
    public int auxFanPct = 0;
    public int chamberFanPct = 0;
    public int spdLvl = 2;
    public String spdName = "Standard";

    public int printError = 0;
    public String printErrorHex = "0x00000000";
    public int hmsCount = 0;
    public String wifiSignal = "";

    public final List<AmsTray> trays = new ArrayList<AmsTray>();
    public final List<AmsUnit> units = new ArrayList<AmsUnit>();

    public static final class AmsTray {
        public int unitId;
        public boolean isHt;
        public int slotIndex;
        public String label;
        public String type;
        public String colorHex;
        public int remain;
        public boolean loaded;
        public boolean active;
    }

    public static final class AmsUnit {
        public int id;
        public boolean isHt;
        public float temp;
        public int humidity;
    }
}
