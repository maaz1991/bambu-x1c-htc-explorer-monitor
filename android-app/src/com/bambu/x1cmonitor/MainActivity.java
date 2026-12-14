package com.bambu.x1cmonitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import com.bambu.x1cmonitor.model.PrinterState;
import com.bambu.x1cmonitor.net.NativeMjpegPlayer;
import com.bambu.x1cmonitor.net.TelemetryEngine;

public final class MainActivity extends Activity implements TelemetryEngine.Listener, NativeMjpegPlayer.Listener {

    private static final int TAB_STATUS = 0;
    private static final int TAB_CONTROLS = 1;
    private static final int TAB_MANUAL = 2;
    private static final int TAB_LIVE = 3;

    private final Handler handler = new Handler();

    private AppConfig config;
    private TelemetryEngine engine;
    private NativeMjpegPlayer mjpegPlayer;
    private PrinterState lastState = new PrinterState();

    private int activeTab = TAB_STATUS;
    private int jogStepMm = 10;
    private boolean camPaused = false;
    private boolean stopArmed = false;
    private boolean footerLocked = false;
    private int shiftIdx = 0;
    private static final int[][] SHIFT_OFFSETS = {{0, 0}, {1, 0}, {2, 1}, {1, 2}, {0, 1}};

    // Views
    private LinearLayout rootApp;
    private Button tabStatus, tabControls, tabManual, tabLive, btnSettings;
    private TextView alertBanner, footerText;
    private View panelStatus, panelControls, panelManual, panelLive;

    // Status tab views
    private View connDot, progFill;
    private FrameLayout progTrack;
    private TextView stateBadge, sourceBadge, layerVal, pctVal, etaVal, stageText, jobName;
    private TextView nozzleNow, nozzleTgt, bedNow, bedTgt, chmbNow, amsMeta;
    private LinearLayout amsRow;

    // Controls tab views
    private TextView ctrlStateBadge, ctrlSummary, ctrlSpdVal;
    private Button btnPauseResume, btnStop, btnLight;
    private Button btnSpd1, btnSpd2, btnSpd3, btnSpd4;
    private Button btnFanPart, btnFanAux, btnFanChamber;

    // Manual jog & preheat views
    private TextView manLockBadge, manBedVal, manNozVal;
    private Button btnStep1, btnStep10, btnStep50;
    private Button btnJogYp, btnJogYm, btnJogXm, btnJogXp, btnHome, btnJogZUp, btnJogZDn;
    private Button btnBedOff, btnBed55, btnBed70, btnBed100, btnBedMinus, btnBedPlus;
    private Button btnNozOff, btnNoz200, btnNoz220, btnNoz260, btnNozMinus, btnNozPlus;

    // Live tab views
    private View camDot;
    private TextView camStatusLbl, camFpsLbl, camOverlay;
    private SurfaceView camSurface;
    private TextView livePct, liveEta, liveTemps, liveChmb, liveLayer;
    private Button btnLiveLight, btnLivePause;

    private final Runnable disarmStopRunnable = new Runnable() {
        public void run() {
            disarmStop();
        }
    };

    private final Runnable unlockFooterRunnable = new Runnable() {
        public void run() {
            footerLocked = false;
            updateDefaultFooter(lastState);
        }
    };

    private final Runnable pixelShiftRunnable = new Runnable() {
        public void run() {
            shiftIdx = (shiftIdx + 1) % SHIFT_OFFSETS.length;
            int dx = SHIFT_OFFSETS[shiftIdx][0];
            int dy = SHIFT_OFFSETS[shiftIdx][1];
            rootApp.setPadding(
                    UiStyle.dp(4) + dx,
                    UiStyle.dp(4) + dy,
                    UiStyle.dp(4) - dx,
                    UiStyle.dp(3)
            );
            handler.postDelayed(this, 300000L); // Every 5 minutes
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiStyle.init(this);
        config = AppConfig.load(this);
        applyKeepScreenOn();

        setContentView(R.layout.activity_main);
        bindViews();
        styleStaticContainers();
        wireListeners();
        switchTab(TAB_STATUS);

        handler.postDelayed(pixelShiftRunnable, 300000L);

        // First-launch setup prompt if Direct/Auto X1C credentials have not been configured yet
        if (!AppConfig.MODE_NUC.equals(config.mode)
                && (config.x1cAccessCode == null || config.x1cAccessCode.length() == 0)) {
            handler.postDelayed(new Runnable() {
                public void run() {
                    if (!isFinishing()) {
                        showSettingsDialog();
                    }
                }
            }, 350L);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyKeepScreenOn();
        restartEngine();
        if (activeTab == TAB_LIVE && !camPaused) {
            mjpegPlayer.start(config.nucUrl);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mjpegPlayer != null) {
            mjpegPlayer.stop();
        }
        if (engine != null) {
            engine.stop();
            engine = null;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
    }

    private void applyKeepScreenOn() {
        if (config.keepScreenOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void restartEngine() {
        if (engine != null) {
            engine.stop();
        }
        engine = new TelemetryEngine(config, this);
        engine.start();
    }

    private void bindViews() {
        rootApp = (LinearLayout) findViewById(R.id.root_app);
        tabStatus = (Button) findViewById(R.id.tab_status);
        tabControls = (Button) findViewById(R.id.tab_controls);
        tabManual = (Button) findViewById(R.id.tab_manual);
        tabLive = (Button) findViewById(R.id.tab_live);
        btnSettings = (Button) findViewById(R.id.btn_settings);
        alertBanner = (TextView) findViewById(R.id.alert_banner);
        footerText = (TextView) findViewById(R.id.footer_text);

        panelStatus = findViewById(R.id.panel_status);
        panelControls = findViewById(R.id.panel_controls);
        panelManual = findViewById(R.id.panel_manual);
        panelLive = findViewById(R.id.panel_live);

        connDot = findViewById(R.id.conn_dot);
        stateBadge = (TextView) findViewById(R.id.state_badge);
        sourceBadge = (TextView) findViewById(R.id.source_badge);
        layerVal = (TextView) findViewById(R.id.layer_val);
        pctVal = (TextView) findViewById(R.id.pct_val);
        etaVal = (TextView) findViewById(R.id.eta_val);
        stageText = (TextView) findViewById(R.id.stage_text);
        progTrack = (FrameLayout) findViewById(R.id.prog_track);
        progFill = findViewById(R.id.prog_fill);
        jobName = (TextView) findViewById(R.id.job_name);
        nozzleNow = (TextView) findViewById(R.id.nozzle_now);
        nozzleTgt = (TextView) findViewById(R.id.nozzle_tgt);
        bedNow = (TextView) findViewById(R.id.bed_now);
        bedTgt = (TextView) findViewById(R.id.bed_tgt);
        chmbNow = (TextView) findViewById(R.id.chmb_now);
        amsMeta = (TextView) findViewById(R.id.ams_meta);
        amsRow = (LinearLayout) findViewById(R.id.ams_row);

        ctrlStateBadge = (TextView) findViewById(R.id.ctrl_state_badge);
        ctrlSummary = (TextView) findViewById(R.id.ctrl_summary);
        ctrlSpdVal = (TextView) findViewById(R.id.ctrl_spd_val);
        btnPauseResume = (Button) findViewById(R.id.btn_pause_resume);
        btnStop = (Button) findViewById(R.id.btn_stop);
        btnSpd1 = (Button) findViewById(R.id.btn_spd_1);
        btnSpd2 = (Button) findViewById(R.id.btn_spd_2);
        btnSpd3 = (Button) findViewById(R.id.btn_spd_3);
        btnSpd4 = (Button) findViewById(R.id.btn_spd_4);
        btnLight = (Button) findViewById(R.id.btn_light);
        btnFanPart = (Button) findViewById(R.id.btn_fan_part);
        btnFanAux = (Button) findViewById(R.id.btn_fan_aux);
        btnFanChamber = (Button) findViewById(R.id.btn_fan_chamber);

        manLockBadge = (TextView) findViewById(R.id.man_lock_badge);
        manBedVal = (TextView) findViewById(R.id.man_bed_val);
        manNozVal = (TextView) findViewById(R.id.man_noz_val);
        btnStep1 = (Button) findViewById(R.id.btn_step_1);
        btnStep10 = (Button) findViewById(R.id.btn_step_10);
        btnStep50 = (Button) findViewById(R.id.btn_step_50);
        btnJogYp = (Button) findViewById(R.id.btn_jog_yp);
        btnJogYm = (Button) findViewById(R.id.btn_jog_ym);
        btnJogXm = (Button) findViewById(R.id.btn_jog_xm);
        btnJogXp = (Button) findViewById(R.id.btn_jog_xp);
        btnHome = (Button) findViewById(R.id.btn_home);
        btnJogZUp = (Button) findViewById(R.id.btn_jog_z_up);
        btnJogZDn = (Button) findViewById(R.id.btn_jog_z_dn);
        btnBedOff = (Button) findViewById(R.id.btn_bed_off);
        btnBed55 = (Button) findViewById(R.id.btn_bed_55);
        btnBed70 = (Button) findViewById(R.id.btn_bed_70);
        btnBed100 = (Button) findViewById(R.id.btn_bed_100);
        btnBedMinus = (Button) findViewById(R.id.btn_bed_minus);
        btnBedPlus = (Button) findViewById(R.id.btn_bed_plus);
        btnNozOff = (Button) findViewById(R.id.btn_noz_off);
        btnNoz200 = (Button) findViewById(R.id.btn_noz_200);
        btnNoz220 = (Button) findViewById(R.id.btn_noz_220);
        btnNoz260 = (Button) findViewById(R.id.btn_noz_260);
        btnNozMinus = (Button) findViewById(R.id.btn_noz_minus);
        btnNozPlus = (Button) findViewById(R.id.btn_noz_plus);

        camDot = findViewById(R.id.cam_dot);
        camStatusLbl = (TextView) findViewById(R.id.cam_status_lbl);
        camFpsLbl = (TextView) findViewById(R.id.cam_fps_lbl);
        camOverlay = (TextView) findViewById(R.id.cam_overlay);
        camSurface = (SurfaceView) findViewById(R.id.cam_surface);
        livePct = (TextView) findViewById(R.id.live_pct);
        liveEta = (TextView) findViewById(R.id.live_eta);
        liveTemps = (TextView) findViewById(R.id.live_temps);
        liveChmb = (TextView) findViewById(R.id.live_chmb);
        liveLayer = (TextView) findViewById(R.id.live_layer);
        btnLiveLight = (Button) findViewById(R.id.btn_live_light);
        btnLivePause = (Button) findViewById(R.id.btn_live_pause);

        mjpegPlayer = new NativeMjpegPlayer(camSurface.getHolder(), this);
        camSurface.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder holder) {
                mjpegPlayer.setSurfaceReady(true);
            }

            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                mjpegPlayer.setSurfaceReady(true);
            }

            public void surfaceDestroyed(SurfaceHolder holder) {
                mjpegPlayer.setSurfaceReady(false);
            }
        });
    }

    private void styleStaticContainers() {
        findViewById(R.id.tab_bar).setBackgroundDrawable(UiStyle.box(0xFF0D0D0D, 0xFF262626, 1, 5));
        btnSettings.setBackgroundDrawable(UiStyle.tabBg(false));
        alertBanner.setBackgroundDrawable(UiStyle.box(0xFFB71C1C, 0xFFFF5252, 1, 4));
        connDot.setBackgroundDrawable(UiStyle.dot(0xFFFF1744));
        camDot.setBackgroundDrawable(UiStyle.dot(0xFF616161));
        sourceBadge.setBackgroundDrawable(UiStyle.box(0xFF0D2329, 0xFF26A69A, 1, 3));

        findViewById(R.id.card_hero).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.card_nozzle).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.card_bed).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.card_chamber).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.card_ams).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.ctrl_ctx_card).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.card_man_bed).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.card_man_noz).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));
        findViewById(R.id.cam_frame).setBackgroundDrawable(UiStyle.box(0xFF080808, 0xFF333333, 1, 5));
        findViewById(R.id.live_stats_card).setBackgroundDrawable(UiStyle.box(0xFF101010, 0xFF2B2B2B, 1, 5));

        progTrack.setBackgroundDrawable(UiStyle.box(0xFF222222, 0, 0, 5));
        progFill.setBackgroundDrawable(UiStyle.box(0xFF00E676, 0, 0, 5));

        btnStop.setBackgroundDrawable(UiStyle.box(0xFF260909, 0xFFD32F2F, 2, 5));
        btnLivePause.setBackgroundDrawable(UiStyle.box(0xFF102A1A, 0xFF00E676, 2, 5));
        styleManualControls(false);
        updateStepButtons();
        updateStateBadge(stateBadge, "CONNECTING", false);
        updateStateBadge(ctrlStateBadge, "IDLE", false);
    }

    private void wireListeners() {
        tabStatus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { switchTab(TAB_STATUS); }
        });
        tabControls.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { switchTab(TAB_CONTROLS); }
        });
        tabManual.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { switchTab(TAB_MANUAL); }
        });
        tabLive.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { switchTab(TAB_LIVE); }
        });
        btnSettings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSettingsDialog(); }
        });

        btnPauseResume.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("PAUSE".equals(lastState.gcodeState)) {
                    dispatchCommand("resume", null, "RESUME");
                } else {
                    dispatchCommand("pause", null, "PAUSE");
                }
            }
        });

        btnStop.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!stopArmed) {
                    stopArmed = true;
                    btnStop.setBackgroundDrawable(UiStyle.box(0xFFC62828, 0xFFFFEB3B, 2, 5));
                    btnStop.setTextColor(0xFFFFFFFF);
                    btnStop.setText("CONFIRM?\nTAP TO STOP");
                    flashFooter("Tap STOP again within 4s to cancel", 0xFFFF5252);
                    handler.removeCallbacks(disarmStopRunnable);
                    handler.postDelayed(disarmStopRunnable, 4000L);
                    return;
                }
                disarmStop();
                dispatchCommand("stop", null, "STOP PRINT");
            }
        });

        View.OnClickListener speedClick = new View.OnClickListener() {
            public void onClick(View v) {
                int lvl = 2;
                if (v == btnSpd1) lvl = 1;
                else if (v == btnSpd2) lvl = 2;
                else if (v == btnSpd3) lvl = 3;
                else if (v == btnSpd4) lvl = 4;
                dispatchCommand("speed", lvl, "SPEED " + speedLabel(lvl));
            }
        };
        btnSpd1.setOnClickListener(speedClick);
        btnSpd2.setOnClickListener(speedClick);
        btnSpd3.setOnClickListener(speedClick);
        btnSpd4.setOnClickListener(speedClick);

        View.OnClickListener lightClick = new View.OnClickListener() {
            public void onClick(View v) {
                if (lastState.chamberLightOn) {
                    dispatchCommand("light_off", null, "LIGHT OFF");
                } else {
                    dispatchCommand("light_on", null, "LIGHT ON");
                }
            }
        };
        btnLight.setOnClickListener(lightClick);
        btnLiveLight.setOnClickListener(lightClick);

        btnFanPart.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cycleFan("part", lastState.partFanPct); }
        });
        btnFanAux.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cycleFan("aux", lastState.auxFanPct); }
        });
        btnFanChamber.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cycleFan("chamber", lastState.chamberFanPct); }
        });

        btnLivePause.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleLiveFeed(); }
        });

        // Manual step selector
        btnStep1.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { jogStepMm = 1; updateStepButtons(); }
        });
        btnStep10.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { jogStepMm = 10; updateStepButtons(); }
        });
        btnStep50.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { jogStepMm = 50; updateStepButtons(); }
        });

        // Manual XY/Z jog + Home
        btnJogYp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeJog("jog_y", jogStepMm, "Y +" + jogStepMm + "mm"); }
        });
        btnJogYm.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeJog("jog_y", -jogStepMm, "Y -" + jogStepMm + "mm"); }
        });
        btnJogXm.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeJog("jog_x", -jogStepMm, "X -" + jogStepMm + "mm"); }
        });
        btnJogXp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeJog("jog_x", jogStepMm, "X +" + jogStepMm + "mm"); }
        });
        btnHome.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeJog("home", null, "HOME ALL (G28)"); }
        });
        btnJogZUp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeJog("jog_z", -jogStepMm, "BED UP Z-" + jogStepMm + "mm"); }
        });
        btnJogZDn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeJog("jog_z", jogStepMm, "BED DN Z+" + jogStepMm + "mm"); }
        });

        // Bed Preheat
        btnBedOff.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("bed_temp", 0, "BED OFF"); }
        });
        btnBed55.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("bed_temp", 55, "BED 55°C"); }
        });
        btnBed70.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("bed_temp", 70, "BED 70°C"); }
        });
        btnBed100.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("bed_temp", 100, "BED 100°C"); }
        });
        btnBedMinus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int next = Math.max(0, Math.round(lastState.bedTargetTemper) - 5);
                sendSafeTemp("bed_temp", next, "BED " + next + "°C");
            }
        });
        btnBedPlus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int next = Math.min(110, Math.round(lastState.bedTargetTemper) + 5);
                sendSafeTemp("bed_temp", next, "BED " + next + "°C");
            }
        });

        // Nozzle Preheat
        btnNozOff.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("nozzle_temp", 0, "NOZZLE OFF"); }
        });
        btnNoz200.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("nozzle_temp", 200, "NOZZLE 200°C"); }
        });
        btnNoz220.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("nozzle_temp", 220, "NOZZLE 220°C"); }
        });
        btnNoz260.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendSafeTemp("nozzle_temp", 260, "NOZZLE 260°C"); }
        });
        btnNozMinus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int next = Math.max(0, Math.round(lastState.nozzleTargetTemper) - 10);
                sendSafeTemp("nozzle_temp", next, "NOZZLE " + next + "°C");
            }
        });
        btnNozPlus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int next = Math.min(300, Math.round(lastState.nozzleTargetTemper) + 10);
                sendSafeTemp("nozzle_temp", next, "NOZZLE " + next + "°C");
            }
        });
    }

    private boolean isActivelyPrinting() {
        return "RUNNING".equals(lastState.gcodeState) || "PREPARE".equals(lastState.gcodeState);
    }

    private void sendSafeJog(String cmd, Integer dist, String label) {
        if (isActivelyPrinting()) {
            flashFooter("Blocked: cannot jog/home while printing", 0xFFFFB300);
            return;
        }
        dispatchCommand(cmd, dist, label);
    }

    private void sendSafeTemp(final String cmd, final int tempC, final String label) {
        if (isActivelyPrinting()) {
            new AlertDialog.Builder(this)
                    .setTitle("Print Active")
                    .setMessage("Change target to " + label + " while printing?")
                    .setPositiveButton("Set " + tempC + "°C", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface dialog, int which) {
                            dispatchCommand(cmd, tempC, label);
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        dispatchCommand(cmd, tempC, label);
    }

    private void updateStepButtons() {
        styleStepBtn(btnStep1, jogStepMm == 1);
        styleStepBtn(btnStep10, jogStepMm == 10);
        styleStepBtn(btnStep50, jogStepMm == 50);
    }

    private void styleStepBtn(Button b, boolean active) {
        if (active) {
            b.setBackgroundDrawable(UiStyle.box(0xFF0D2E42, 0xFF29B6F6, 2, 4));
            b.setTextColor(0xFFFFFFFF);
        } else {
            b.setBackgroundDrawable(UiStyle.box(0xFF141A1F, 0xFF37474F, 1, 4));
            b.setTextColor(0xFFB0BEC5);
        }
    }

    private void styleManualControls(boolean locked) {
        if (locked) {
            manLockBadge.setBackgroundDrawable(UiStyle.box(0xFF3E2700, 0xFFFFB300, 1, 4));
            manLockBadge.setTextColor(0xFFFFE082);
            manLockBadge.setText("JOG LOCKED (PRINTING)");
        } else {
            manLockBadge.setBackgroundDrawable(UiStyle.box(0xFF0D3317, 0xFF00E676, 1, 4));
            manLockBadge.setTextColor(0xFFB9F6CA);
            manLockBadge.setText("JOG READY");
        }

        int xyFill = locked ? 0xFF111111 : 0xFF18222B;
        int xyStroke = locked ? 0xFF2E2E2E : 0xFF455A64;
        int xyText = locked ? 0xFF616161 : 0xFFFFFFFF;
        Button[] xyBtns = {btnJogYp, btnJogYm, btnJogXm, btnJogXp};
        for (int i = 0; i < xyBtns.length; i++) {
            xyBtns[i].setBackgroundDrawable(UiStyle.box(xyFill, xyStroke, 2, 5));
            xyBtns[i].setTextColor(xyText);
        }

        btnHome.setBackgroundDrawable(UiStyle.box(
                locked ? 0xFF111111 : 0xFF0F2B1A,
                locked ? 0xFF2E2E2E : 0xFF00E676, 2, 5));
        btnHome.setTextColor(locked ? 0xFF616161 : 0xFFB9F6CA);

        int zFill = locked ? 0xFF111111 : 0xFF0D2233;
        int zStroke = locked ? 0xFF2E2E2E : 0xFF29B6F6;
        int zText = locked ? 0xFF616161 : 0xFFE1F5FE;
        btnJogZUp.setBackgroundDrawable(UiStyle.box(zFill, zStroke, 2, 5));
        btnJogZUp.setTextColor(zText);
        btnJogZDn.setBackgroundDrawable(UiStyle.box(zFill, zStroke, 2, 5));
        btnJogZDn.setTextColor(zText);

        // Preheat buttons
        btnBedOff.setBackgroundDrawable(UiStyle.box(0xFF240C0C, 0xFFB71C1C, 1, 4));
        btnBed55.setBackgroundDrawable(UiStyle.box(0xFF241A08, 0xFF8C6A00, 1, 4));
        btnBed70.setBackgroundDrawable(UiStyle.box(0xFF241A08, 0xFFAA7C00, 1, 4));
        btnBed100.setBackgroundDrawable(UiStyle.box(0xFF2E1E06, 0xFFFFB300, 1, 4));
        btnBedMinus.setBackgroundDrawable(UiStyle.box(0xFF1C1C1C, 0xFF555555, 1, 4));
        btnBedPlus.setBackgroundDrawable(UiStyle.box(0xFF1C1C1C, 0xFF555555, 1, 4));

        btnNozOff.setBackgroundDrawable(UiStyle.box(0xFF240C0C, 0xFFB71C1C, 1, 4));
        btnNoz200.setBackgroundDrawable(UiStyle.box(0xFF26120B, 0xFFBF360C, 1, 4));
        btnNoz220.setBackgroundDrawable(UiStyle.box(0xFF2B140C, 0xFFD84315, 1, 4));
        btnNoz260.setBackgroundDrawable(UiStyle.box(0xFF33150B, 0xFFFF7043, 1, 4));
        btnNozMinus.setBackgroundDrawable(UiStyle.box(0xFF1C1C1C, 0xFF555555, 1, 4));
        btnNozPlus.setBackgroundDrawable(UiStyle.box(0xFF1C1C1C, 0xFF555555, 1, 4));
    }

    private void switchTab(int tab) {
        activeTab = tab;
        panelStatus.setVisibility(tab == TAB_STATUS ? View.VISIBLE : View.GONE);
        panelControls.setVisibility(tab == TAB_CONTROLS ? View.VISIBLE : View.GONE);
        panelManual.setVisibility(tab == TAB_MANUAL ? View.VISIBLE : View.GONE);
        panelLive.setVisibility(tab == TAB_LIVE ? View.VISIBLE : View.GONE);

        tabStatus.setBackgroundDrawable(UiStyle.tabBg(tab == TAB_STATUS));
        tabControls.setBackgroundDrawable(UiStyle.tabBg(tab == TAB_CONTROLS));
        tabManual.setBackgroundDrawable(UiStyle.tabBg(tab == TAB_MANUAL));
        tabLive.setBackgroundDrawable(UiStyle.tabBg(tab == TAB_LIVE));
        tabStatus.setTextColor(tab == TAB_STATUS ? 0xFFFFFFFF : 0xFF9E9E9E);
        tabControls.setTextColor(tab == TAB_CONTROLS ? 0xFFFFFFFF : 0xFF9E9E9E);
        tabManual.setTextColor(tab == TAB_MANUAL ? 0xFFFFFFFF : 0xFF9E9E9E);
        tabLive.setTextColor(tab == TAB_LIVE ? 0xFFFFFFFF : 0xFF9E9E9E);

        if (tab == TAB_LIVE) {
            if (!camPaused) {
                mjpegPlayer.start(config.nucUrl);
            }
        } else {
            mjpegPlayer.stop();
        }
    }

    private void toggleLiveFeed() {
        camPaused = !camPaused;
        if (camPaused) {
            mjpegPlayer.stop();
            camDot.setBackgroundDrawable(UiStyle.dot(0xFFFFB300));
            camStatusLbl.setText("FEED PAUSED");
            btnLivePause.setBackgroundDrawable(UiStyle.box(0xFF261B0A, 0xFFFFB300, 2, 5));
            btnLivePause.setTextColor(0xFFFFE082);
            btnLivePause.setText("RESUME FEED\nTAP FOR LIVE");
        } else {
            btnLivePause.setBackgroundDrawable(UiStyle.box(0xFF102A1A, 0xFF00E676, 2, 5));
            btnLivePause.setTextColor(0xFFB9F6CA);
            btnLivePause.setText("PAUSE FEED\nNATIVE MJPEG");
            mjpegPlayer.start(config.nucUrl);
        }
    }

    private void cycleFan(String which, int curPct) {
        int next = curPct < 25 ? 50 : (curPct < 80 ? 100 : 0);
        dispatchCommand("fan_" + which, next, which.toUpperCase() + " FAN " + next + "%");
    }

    private void disarmStop() {
        stopArmed = false;
        handler.removeCallbacks(disarmStopRunnable);
        btnStop.setBackgroundDrawable(UiStyle.box(0xFF260909, 0xFFD32F2F, 2, 5));
        btnStop.setTextColor(0xFFFF8A80);
        btnStop.setText("STOP\n2-TAP CANCEL");
    }

    private void dispatchCommand(String cmd, Integer val, String label) {
        flashFooter("Sending: " + label + "...", 0xFFCFD8DC);
        if (engine != null) {
            engine.sendCommand(cmd, val, label);
        }
    }

    // ==================== TELEMETRY CALLBACKS ====================
    public void onStateUpdated(PrinterState st) {
        lastState = st;

        // Shared alert banner
        if (!st.connected) {
            alertBanner.setVisibility(View.VISIBLE);
            String target = "DIRECT".equals(st.source) ? st.printerIp : config.nucUrl;
            alertBanner.setText("OFFLINE (" + st.source + " " + target + ")");
        } else if (st.printError != 0) {
            alertBanner.setVisibility(View.VISIBLE);
            alertBanner.setText("PRINT ERROR " + st.printErrorHex + " (" + st.printError + ")");
        } else if (st.hmsCount > 0) {
            alertBanner.setVisibility(View.VISIBLE);
            alertBanner.setText("HMS ALERT: " + st.hmsCount + " ACTIVE WARNING(S)");
        } else {
            alertBanner.setVisibility(View.GONE);
        }

        // Connection dot + state + source badges
        connDot.setBackgroundDrawable(UiStyle.dot(st.connected ? 0xFF00E676 : 0xFFFF1744));
        String badgeLabel = st.connected ? ("PAUSE".equals(st.gcodeState) ? "PAUSED" : st.gcodeState) : "OFFLINE";
        updateStateBadge(stateBadge, badgeLabel, st.connected);
        updateStateBadge(ctrlStateBadge, badgeLabel, st.connected);

        sourceBadge.setText(st.source);
        if ("DIRECT".equals(st.source)) {
            sourceBadge.setBackgroundDrawable(UiStyle.box(0xFF0D2329, 0xFF26A69A, 1, 3));
            sourceBadge.setTextColor(0xFF80CBC4);
        } else {
            sourceBadge.setBackgroundDrawable(UiStyle.box(0xFF1A1F33, 0xFF42A5F5, 1, 3));
            sourceBadge.setTextColor(0xFF90CAF9);
        }

        // Progress & layers
        int pct = Math.max(0, Math.min(100, st.mcPercent));
        String eta = formatEta(st.mcRemainingTime);
        layerVal.setText(st.layerNum + "/" + st.totalLayerNum);
        pctVal.setText(String.valueOf(pct));
        etaVal.setText(eta);
        stageText.setText(st.stgName != null ? st.stgName : st.gcodeState);
        jobName.setText(st.subtaskName.length() > 0 ? st.subtaskName : "Bambu Lab X1C");

        int barColor = "PAUSE".equals(st.gcodeState) ? 0xFFFFB300
                : ("FAILED".equals(st.gcodeState) ? 0xFFFF5252 : 0xFF00E676);
        progFill.setBackgroundDrawable(UiStyle.box(barColor, 0, 0, 5));
        final int fPct = pct;
        progTrack.post(new Runnable() {
            public void run() {
                int w = progTrack.getWidth();
                if (w > 0) {
                    ViewGroup.LayoutParams lp = progFill.getLayoutParams();
                    lp.width = Math.round((w * fPct) / 100.0f);
                    progFill.setLayoutParams(lp);
                }
            }
        });

        // Temps
        int noz = Math.round(st.nozzleTemper);
        int nozT = Math.round(st.nozzleTargetTemper);
        int bed = Math.round(st.bedTemper);
        int bedT = Math.round(st.bedTargetTemper);
        String chmbStr = st.chamberTemper != null ? (Math.round(st.chamberTemper) + "°C") : "--°C";

        nozzleNow.setText(noz + "°");
        nozzleNow.setTextColor(noz >= 50 ? 0xFFFF7043 : 0xFFFFFFFF);
        nozzleTgt.setText("/ " + nozT + "°C");

        bedNow.setText(bed + "°");
        bedNow.setTextColor(bed >= 45 ? 0xFFFFB300 : 0xFFFFFFFF);
        bedTgt.setText("/ " + bedT + "°C");

        chmbNow.setText(chmbStr);

        // AMS / AMS HT Bar
        renderAms(st);

        // Controls tab
        ctrlSummary.setText(pct + "% | " + eta + " | " + noz + "°/" + bed + "°");
        if ("PAUSE".equals(st.gcodeState)) {
            btnPauseResume.setBackgroundDrawable(UiStyle.box(0xFF0D3317, 0xFF00E676, 2, 5));
            btnPauseResume.setTextColor(0xFFB9F6CA);
            btnPauseResume.setText("RESUME\nCONTINUE");
        } else if ("RUNNING".equals(st.gcodeState) || "PREPARE".equals(st.gcodeState)) {
            btnPauseResume.setBackgroundDrawable(UiStyle.box(0xFF2E2100, 0xFFFFB300, 2, 5));
            btnPauseResume.setTextColor(0xFFFFE082);
            btnPauseResume.setText("PAUSE\nHOLD PRINT");
        } else {
            btnPauseResume.setBackgroundDrawable(UiStyle.box(0xFF1F1800, 0xFF8C6A00, 2, 5));
            btnPauseResume.setTextColor(0xFFBDBDBD);
            btnPauseResume.setText("PAUSE\n" + st.gcodeState);
        }

        ctrlSpdVal.setText(speedLabel(st.spdLvl));
        styleSpeedBtn(btnSpd1, st.spdLvl == 1);
        styleSpeedBtn(btnSpd2, st.spdLvl == 2);
        styleSpeedBtn(btnSpd3, st.spdLvl == 3);
        styleSpeedBtn(btnSpd4, st.spdLvl == 4);

        if (st.chamberLightOn) {
            btnLight.setBackgroundDrawable(UiStyle.box(0xFF302808, 0xFFFFD54F, 2, 5));
            btnLight.setTextColor(0xFFFFF59D);
            btnLight.setText("CHAMBER LIGHT: ON  (TAP OFF)");
            btnLiveLight.setBackgroundDrawable(UiStyle.box(0xFF302808, 0xFFFFD54F, 2, 5));
            btnLiveLight.setTextColor(0xFFFFF59D);
            btnLiveLight.setText("LIGHT: ON\nTAP TO TURN OFF");
        } else {
            btnLight.setBackgroundDrawable(UiStyle.box(0xFF161616, 0xFF424242, 2, 5));
            btnLight.setTextColor(0xFFBDBDBD);
            btnLight.setText("CHAMBER LIGHT: OFF  (TAP ON)");
            btnLiveLight.setBackgroundDrawable(UiStyle.box(0xFF161616, 0xFF424242, 2, 5));
            btnLiveLight.setTextColor(0xFFBDBDBD);
            btnLiveLight.setText("LIGHT: OFF\nTAP TO TURN ON");
        }

        styleFanBtn(btnFanPart, "PART", st.partFanPct);
        styleFanBtn(btnFanAux, "AUX", st.auxFanPct);
        styleFanBtn(btnFanChamber, "CHMB", st.chamberFanPct);

        // Manual tab telemetry + jog safety lock
        manBedVal.setText(bed + "° / " + bedT + "°C");
        manNozVal.setText(noz + "° / " + nozT + "°C");
        styleManualControls(isActivelyPrinting());

        // Live tab telemetry strip
        livePct.setText(pct + "%");
        liveEta.setText(eta);
        liveTemps.setText(noz + "°/" + bed + "°");
        liveChmb.setText(chmbStr);
        liveLayer.setText("L " + st.layerNum + "/" + st.totalLayerNum);

        updateDefaultFooter(st);
    }

    public void onCommandResult(boolean ok, String message) {
        flashFooter(message, ok ? 0xFF00E676 : 0xFFFF5252);
    }

    // ==================== MJPEG CALLBACKS ====================
    public void onStreamStatus(boolean live, String statusText, String overlayText) {
        camDot.setBackgroundDrawable(UiStyle.dot(live ? 0xFF00E676 : 0xFFFF1744));
        camStatusLbl.setText(statusText);
        if (overlayText != null) {
            camOverlay.setText(overlayText);
            camOverlay.setVisibility(View.VISIBLE);
        } else {
            camOverlay.setVisibility(View.GONE);
        }
    }

    public void onFpsMeasured(float fps) {
        if (activeTab == TAB_LIVE && !camPaused) {
            camFpsLbl.setText(String.format("%.1f FPS", fps));
        }
    }

    // ==================== UI HELPERS ====================
    private void renderAms(PrinterState st) {
        if (st.units.size() > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < st.units.size(); i++) {
                PrinterState.AmsUnit u = st.units.get(i);
                if (i > 0) sb.append(" | ");
                sb.append(u.isHt ? "HT " : "AMS ");
                sb.append(Math.round(u.temp)).append("° ").append(u.humidity).append("%");
            }
            amsMeta.setText(sb.toString());
        } else {
            amsMeta.setText(st.trays.size() > 0 ? (st.trays.size() + " slots") : "No AMS");
        }

        amsRow.removeAllViews();
        if (st.trays.size() == 0) {
            TextView tv = new TextView(this);
            tv.setText("Waiting for AMS telemetry...");
            tv.setTextColor(0xFF757575);
            tv.setTextSize(12);
            tv.setGravity(Gravity.CENTER);
            amsRow.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }

        for (int i = 0; i < st.trays.size(); i++) {
            PrinterState.AmsTray t = st.trays.get(i);
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.VERTICAL);
            pill.setGravity(Gravity.CENTER_HORIZONTAL);
            pill.setPadding(UiStyle.dp(2), UiStyle.dp(3), UiStyle.dp(2), UiStyle.dp(3));

            int fill = t.active ? 0xFF0F2B1A : 0xFF1A1A1A;
            int stroke = t.active ? 0xFF00E676 : (t.isHt ? 0xFF546E7A : 0xFF383838);
            pill.setBackgroundDrawable(UiStyle.box(fill, stroke, t.active ? 2 : 1, 4));

            TextView lbl = new TextView(this);
            lbl.setText(t.label + (t.active ? "*" : ""));
            lbl.setTextColor(t.active ? 0xFF00E676 : 0xFFE0E0E0);
            lbl.setTextSize(13);
            lbl.setTypeface(null, Typeface.BOLD);
            lbl.setGravity(Gravity.CENTER);
            pill.addView(lbl);

            View swatch = new View(this);
            int swColor = 0xFF333333;
            try {
                swColor = Color.parseColor(t.colorHex);
            } catch (Exception ignored) {
            }
            swatch.setBackgroundDrawable(UiStyle.box(swColor, 0xFF757575, 1, 2));
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiStyle.dp(15));
            swLp.setMargins(UiStyle.dp(3), UiStyle.dp(4), UiStyle.dp(3), UiStyle.dp(4));
            pill.addView(swatch, swLp);

            TextView typeTv = new TextView(this);
            String tp = t.type != null ? t.type : "--";
            if (tp.length() > 6) tp = tp.substring(0, 6);
            typeTv.setText(tp);
            typeTv.setTextColor(0xFFFFFFFF);
            typeTv.setTextSize(11);
            typeTv.setTypeface(null, Typeface.BOLD);
            typeTv.setSingleLine(true);
            typeTv.setGravity(Gravity.CENTER);
            pill.addView(typeTv);

            TextView remTv = new TextView(this);
            remTv.setText(t.remain >= 0 ? (t.remain + "%") : (t.loaded ? "OK" : "--"));
            remTv.setTextColor(0xFFB0BEC5);
            remTv.setTextSize(11);
            remTv.setGravity(Gravity.CENTER);
            pill.addView(remTv);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
            if (i < st.trays.size() - 1) lp.rightMargin = UiStyle.dp(4);
            amsRow.addView(pill, lp);
        }
    }

    private void updateStateBadge(TextView tv, String label, boolean connected) {
        tv.setText(label);
        if (!connected) {
            tv.setBackgroundDrawable(UiStyle.box(0xFF4A0000, 0xFFFF1744, 1, 4));
            tv.setTextColor(0xFFFF8A80);
        } else if ("RUNNING".equals(label) || "PREPARE".equals(label)) {
            tv.setBackgroundDrawable(UiStyle.box(0xFF1B5E20, 0xFF00E676, 1, 4));
            tv.setTextColor(0xFFE8F5E9);
        } else if ("PAUSED".equals(label)) {
            tv.setBackgroundDrawable(UiStyle.box(0xFFE65100, 0xFFFFB300, 1, 4));
            tv.setTextColor(0xFFFFF8E1);
        } else if ("FINISH".equals(label)) {
            tv.setBackgroundDrawable(UiStyle.box(0xFF0D47A1, 0xFF40C4FF, 1, 4));
            tv.setTextColor(0xFFE1F5FE);
        } else if ("FAILED".equals(label)) {
            tv.setBackgroundDrawable(UiStyle.box(0xFFB71C1C, 0xFFFF5252, 1, 4));
            tv.setTextColor(0xFFFFEBEE);
        } else {
            tv.setBackgroundDrawable(UiStyle.box(0xFF212121, 0xFF616161, 1, 4));
            tv.setTextColor(0xFFBDBDBD);
        }
    }

    private void styleSpeedBtn(Button b, boolean active) {
        if (active) {
            b.setBackgroundDrawable(UiStyle.box(0xFF0D2E42, 0xFF29B6F6, 2, 5));
            b.setTextColor(0xFFFFFFFF);
        } else {
            b.setBackgroundDrawable(UiStyle.box(0xFF141A1F, 0xFF37474F, 2, 5));
            b.setTextColor(0xFFB0BEC5);
        }
    }

    private void styleFanBtn(Button b, String label, int pct) {
        b.setText(label + "\n" + pct + "%");
        if (pct > 0) {
            b.setBackgroundDrawable(UiStyle.box(0xFF0E2930, 0xFF26C6DA, 2, 5));
            b.setTextColor(0xFFE0F7FA);
        } else {
            b.setBackgroundDrawable(UiStyle.box(0xFF12181C, 0xFF37474F, 2, 5));
            b.setTextColor(0xFFB0BEC5);
        }
    }

    private void flashFooter(String msg, int color) {
        footerLocked = true;
        footerText.setText(msg);
        footerText.setTextColor(color);
        handler.removeCallbacks(unlockFooterRunnable);
        handler.postDelayed(unlockFooterRunnable, 3500L);
    }

    private void updateDefaultFooter(PrinterState st) {
        if (footerLocked) return;
        if (!st.connected) {
            footerText.setTextColor(0xFFFF5252);
            footerText.setText(st.source + " offline: " + (st.errorDetail != null ? st.errorDetail : st.printerIp));
            return;
        }
        long ageSec = st.lastUpdateMs > 0 ? Math.max(0L, (System.currentTimeMillis() - st.lastUpdateMs) / 1000L) : 0L;
        String wifi = st.wifiSignal.length() > 0 ? (" | " + st.wifiSignal) : "";
        footerText.setTextColor(0xFF888888);
        footerText.setText(st.source + " " + st.printerIp + wifi + " | " + ageSec + "s ago");
    }

    private static String formatEta(int mins) {
        if (mins <= 0) return "0h 00m";
        int h = mins / 60;
        int m = mins % 60;
        return h + "h " + (m < 10 ? ("0" + m) : String.valueOf(m)) + "m";
    }

    private static String speedLabel(int lvl) {
        switch (lvl) {
            case 1: return "SILENT 50%";
            case 3: return "SPORT 124%";
            case 4: return "LUDICROUS 166%";
            default: return "STANDARD 100%";
        }
    }

    // ==================== SETTINGS DIALOG ====================
    private void showSettingsDialog() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(UiStyle.dp(12), UiStyle.dp(8), UiStyle.dp(12), UiStyle.dp(8));
        scroll.addView(form);

        TextView modeHdr = new TextView(this);
        modeHdr.setText("Connection Mode");
        modeHdr.setTypeface(null, Typeface.BOLD);
        form.addView(modeHdr);

        final RadioGroup rg = new RadioGroup(this);
        final RadioButton rbAuto = new RadioButton(this);
        rbAuto.setText("Auto (Direct X1C default + NUC fallback)");
        final RadioButton rbDirect = new RadioButton(this);
        rbDirect.setText("Direct X1C Only (TLS 1.2 MQTT)");
        final RadioButton rbNuc = new RadioButton(this);
        rbNuc.setText("NUC Wi-Fi Bridge Only");
        rg.addView(rbAuto);
        rg.addView(rbDirect);
        rg.addView(rbNuc);
        if (AppConfig.MODE_DIRECT.equals(config.mode)) rbDirect.setChecked(true);
        else if (AppConfig.MODE_NUC.equals(config.mode)) rbNuc.setChecked(true);
        else rbAuto.setChecked(true);
        form.addView(rg);

        final EditText etX1cIp = addField(form, "X1C Printer IP", config.x1cIp, InputType.TYPE_CLASS_TEXT);
        final EditText etCode = addField(form, "X1C Access Code", config.x1cAccessCode, InputType.TYPE_CLASS_TEXT);
        final EditText etSerial = addField(form, "X1C Serial", config.x1cSerial, InputType.TYPE_CLASS_TEXT);
        final EditText etNucUrl = addField(form, "NUC Bridge URL (Live View + Fallback)", config.nucUrl, InputType.TYPE_TEXT_VARIATION_URI);

        final CheckBox cbAwake = new CheckBox(this);
        cbAwake.setText("Keep Screen On while active");
        cbAwake.setChecked(config.keepScreenOn);
        form.addView(cbAwake);

        new AlertDialog.Builder(this)
                .setTitle("X1C App Settings")
                .setView(scroll)
                .setPositiveButton("Save & Apply", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (rbDirect.isChecked()) config.mode = AppConfig.MODE_DIRECT;
                        else if (rbNuc.isChecked()) config.mode = AppConfig.MODE_NUC;
                        else config.mode = AppConfig.MODE_AUTO;

                        config.x1cIp = etX1cIp.getText().toString().trim();
                        config.x1cAccessCode = etCode.getText().toString().trim();
                        config.x1cSerial = etSerial.getText().toString().trim();
                        config.nucUrl = AppConfig.trimTrailingSlash(etNucUrl.getText().toString());
                        config.keepScreenOn = cbAwake.isChecked();
                        config.save(MainActivity.this);

                        applyKeepScreenOn();
                        restartEngine();
                        if (activeTab == TAB_LIVE && !camPaused) {
                            mjpegPlayer.stop();
                            mjpegPlayer.start(config.nucUrl);
                        }
                        flashFooter("Settings saved (" + config.mode + ")", 0xFF00E676);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText addField(LinearLayout parent, String label, String value, int inputType) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setPadding(0, UiStyle.dp(6), 0, 0);
        parent.addView(tv);
        EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setText(value);
        parent.addView(et);
        return et;
    }
}
