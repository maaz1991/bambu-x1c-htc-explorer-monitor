package com.bambu.x1cmonitor.net;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.SurfaceHolder;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Native high-FPS MJPEG stream player for Android 4.0.4 (API 15).
 * Reads multipart/x-mixed-replace directly from the NUC bridge (/api/camera.mjpeg),
 * decodes JPEG chunks into RGB_565 Bitmaps on a background thread, and blits
 * straight onto a SurfaceView Canvas at ~12-15 FPS (bypassing WebKit entirely).
 */
public final class NativeMjpegPlayer {

    private static final String TAG = "X1C-MJPEG";

    public interface Listener {
        void onStreamStatus(boolean live, String statusText, String overlayText);
        void onFpsMeasured(float fps);
    }

    private final SurfaceHolder holder;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile boolean running = false;
    private volatile boolean surfaceReady = false;
    private volatile String activeNucUrl = "";
    private volatile String activeSid = null;
    private volatile HttpURLConnection activeConn = null;
    private Thread streamThread = null;

    public NativeMjpegPlayer(SurfaceHolder holder, Listener listener) {
        this.holder = holder;
        this.listener = listener;
    }

    public void setSurfaceReady(boolean ready) {
        this.surfaceReady = ready;
    }

    public void start(String nucUrl) {
        if (running) return;
        this.activeNucUrl = nucUrl;
        this.running = true;
        this.activeSid = "native" + System.currentTimeMillis();
        final String mySid = this.activeSid;

        postStatus(false, "CONNECTING...", "Connecting to NUC MJPEG stream...");
        streamThread = new Thread(new Runnable() {
            public void run() {
                runStreamLoop(mySid);
            }
        }, "x1c-mjpeg");
        streamThread.start();
    }

    public void stop() {
        running = false;
        final String oldSid = activeSid;
        final String oldUrl = activeNucUrl;
        activeSid = null;

        HttpURLConnection conn = activeConn;
        activeConn = null;
        if (conn != null) {
            try {
                conn.disconnect();
            } catch (Exception ignored) {
            }
        }
        if (streamThread != null) {
            streamThread.interrupt();
            streamThread = null;
        }
        if (oldSid != null && oldUrl != null && oldUrl.length() > 0) {
            new Thread(new Runnable() {
                public void run() {
                    HttpURLConnection c = null;
                    try {
                        URL u = new URL(oldUrl + "/api/camera/stop?sid=" + oldSid);
                        c = (HttpURLConnection) u.openConnection();
                        c.setConnectTimeout(1000);
                        c.setReadTimeout(1000);
                        c.getResponseCode();
                    } catch (Exception ignored) {
                    } finally {
                        if (c != null) c.disconnect();
                    }
                }
            }, "x1c-mjpeg-stop").start();
        }
    }

    private void runStreamLoop(String sid) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        opts.inDither = false;
        opts.inPurgeable = true;
        opts.inInputShareable = true;

        Paint paint = new Paint();
        paint.setFilterBitmap(true);

        while (running) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(activeNucUrl + "/api/camera.mjpeg?sid=" + sid);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(3500);
                conn.setReadTimeout(8000);
                conn.setUseCaches(false);
                activeConn = conn;

                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new Exception("HTTP " + code);
                }

                BufferedInputStream bis = new BufferedInputStream(conn.getInputStream(), 32768);
                ByteArrayOutputStream frameBuf = new ByteArrayOutputStream(16384);

                long fpsStartMs = System.currentTimeMillis();
                int fpsFrames = 0;
                boolean gotFirst = false;

                while (running) {
                    byte[] jpeg = readNextJpeg(bis, frameBuf);
                    if (jpeg == null) break;

                    Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
                    if (bmp == null) continue;

                    if (surfaceReady) {
                        drawBitmap(bmp, paint);
                    }
                    bmp.recycle();

                    if (!gotFirst) {
                        gotFirst = true;
                        postStatus(true, "LIVE MJPEG", null);
                    }

                    fpsFrames++;
                    long now = System.currentTimeMillis();
                    long dt = now - fpsStartMs;
                    if (dt >= 1200L) {
                        final float fps = (fpsFrames * 1000.0f) / dt;
                        postFps(fps);
                        fpsFrames = 0;
                        fpsStartMs = now;
                    }
                }
            } catch (Exception e) {
                if (running) {
                    Log.w(TAG, "MJPEG stream error: " + e.getMessage());
                    postStatus(
                            false,
                            "NUC OFFLINE",
                            "Live view requires NUC bridge (" + activeNucUrl + ")\nStatus & Controls still work Direct to X1C"
                    );
                    try {
                        Thread.sleep(2500L);
                    } catch (InterruptedException ignored) {
                    }
                }
            } finally {
                if (conn != null) {
                    try {
                        conn.disconnect();
                    } catch (Exception ignored) {
                    }
                }
                if (activeConn == conn) activeConn = null;
            }
        }
    }

    /**
     * Reads next complete JPEG (0xFF 0xD8 .. 0xFF 0xD9) from multipart MJPEG stream.
     * Supports Content-Length header shortcut for fast zero-scan reads, with SOI/EOI fallback.
     */
    private byte[] readNextJpeg(InputStream in, ByteArrayOutputStream buf) throws Exception {
        int contentLen = -1;
        // Scan headers until blank line or JPEG SOI
        StringBuilder line = new StringBuilder();
        while (running) {
            int b = in.read();
            if (b == -1) return null;
            if (b == 0xFF) {
                int b2 = in.read();
                if (b2 == -1) return null;
                if (b2 == 0xD8) {
                    // Already hit JPEG start directly
                    buf.reset();
                    buf.write(0xFF);
                    buf.write(0xD8);
                    return readUntilEoi(in, buf);
                }
            }
            if (b == '\n') {
                String s = line.toString().trim();
                line.setLength(0);
                if (s.length() == 0 && contentLen > 0) {
                    byte[] data = new byte[contentLen];
                    int off = 0;
                    while (off < contentLen) {
                        int n = in.read(data, off, contentLen - off);
                        if (n == -1) return null;
                        off += n;
                    }
                    return data;
                }
                if (s.toLowerCase().startsWith("content-length:")) {
                    try {
                        contentLen = Integer.parseInt(s.substring(15).trim());
                    } catch (Exception ignored) {
                    }
                }
            } else if (b != '\r' && line.length() < 256) {
                line.append((char) b);
            }
        }
        return null;
    }

    private byte[] readUntilEoi(InputStream in, ByteArrayOutputStream buf) throws Exception {
        int prev = 0;
        while (running) {
            int b = in.read();
            if (b == -1) return null;
            buf.write(b);
            if (prev == 0xFF && b == 0xD9) {
                return buf.toByteArray();
            }
            prev = b;
            if (buf.size() > 262144) return null;
        }
        return null;
    }

    private void drawBitmap(Bitmap bmp, Paint paint) {
        Canvas canvas = null;
        try {
            canvas = holder.lockCanvas();
            if (canvas == null) return;
            int cw = canvas.getWidth();
            int ch = canvas.getHeight();
            canvas.drawColor(Color.BLACK);

            int bw = bmp.getWidth();
            int bh = bmp.getHeight();
            if (bw > 0 && bh > 0 && cw > 0 && ch > 0) {
                // Fit maintaining 16:9 aspect ratio cleanly
                float scale = Math.min((float) cw / bw, (float) ch / bh);
                int dw = Math.round(bw * scale);
                int dh = Math.round(bh * scale);
                int left = (cw - dw) / 2;
                int top = (ch - dh) / 2;
                Rect dst = new Rect(left, top, left + dw, top + dh);
                canvas.drawBitmap(bmp, null, dst, paint);
            }
        } catch (Exception ignored) {
        } finally {
            if (canvas != null) {
                try {
                    holder.unlockCanvasAndPost(canvas);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void postStatus(final boolean live, final String statusText, final String overlayText) {
        mainHandler.post(new Runnable() {
            public void run() {
                listener.onStreamStatus(live, statusText, overlayText);
            }
        });
    }

    private void postFps(final float fps) {
        mainHandler.post(new Runnable() {
            public void run() {
                listener.onFpsMeasured(fps);
            }
        });
    }
}
