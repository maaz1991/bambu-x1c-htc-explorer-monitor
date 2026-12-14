package com.bambu.x1cmonitor.net;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;

/**
 * Lightweight, zero-dependency MQTT 3.1.1 client over TLS 1.2 (QoS 0).
 * Built specifically for Android 4.0.4 Dalvik & Bambu Lab X1C LAN MQTT.
 */
public final class MiniMqttClient {

    public interface MessageListener {
        void onMessage(String topic, String payloadUtf8);
    }

    private final Tls12SocketFactory.TlsConnection conn;
    private final InputStream in;
    private final OutputStream out;
    private final Object writeLock = new Object();
    private volatile boolean closed = false;
    private int nextPacketId = 1;

    private MiniMqttClient(Tls12SocketFactory.TlsConnection conn) {
        this.conn = conn;
        this.in = new BufferedInputStream(conn.getInputStream(), 16384);
        this.out = conn.getOutputStream();
    }

    public static MiniMqttClient connect(
            String host,
            int port,
            String clientId,
            String username,
            String password,
            int keepAliveSec
    ) throws IOException {
        Tls12SocketFactory.TlsConnection conn = Tls12SocketFactory.connect(host, port, 6000, 10000);
        MiniMqttClient client = new MiniMqttClient(conn);
        try {
            client.sendConnect(clientId, username, password, keepAliveSec);
            client.awaitConnAck();
            // Short read timeout so caller's loop can send periodic PINGREQ cleanly
            conn.setSoTimeout(5000);
            return client;
        } catch (IOException e) {
            client.close();
            throw e;
        }
    }

    private void sendConnect(String clientId, String username, String password, int keepAliveSec) throws IOException {
        ByteArrayOutputStream varAndPayload = new ByteArrayOutputStream();
        writeUtf8(varAndPayload, "MQTT");
        varAndPayload.write(4); // Protocol level 4 = MQTT 3.1.1
        int flags = 0x02; // Clean session
        if (username != null) flags |= 0x80;
        if (password != null) flags |= 0x40;
        varAndPayload.write(flags);
        varAndPayload.write((keepAliveSec >> 8) & 0xFF);
        varAndPayload.write(keepAliveSec & 0xFF);
        writeUtf8(varAndPayload, clientId);
        if (username != null) writeUtf8(varAndPayload, username);
        if (password != null) writeUtf8(varAndPayload, password);
        writePacket(0x10, varAndPayload.toByteArray());
    }

    private void awaitConnAck() throws IOException {
        int header = in.read();
        if (header == -1) throw new EOFException("EOF awaiting CONNACK");
        int remLen = readRemainingLength(in);
        byte[] body = readExact(in, remLen);
        if ((header & 0xF0) != 0x20 || body.length < 2) {
            throw new IOException("Unexpected MQTT packet instead of CONNACK: 0x" + Integer.toHexString(header));
        }
        int rc = body[1] & 0xFF;
        if (rc != 0) {
            throw new IOException("MQTT CONNACK rejected (rc=" + rc + ")");
        }
    }

    public void subscribe(String topic) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int pid = nextPacketId++;
        if (nextPacketId > 65000) nextPacketId = 1;
        body.write((pid >> 8) & 0xFF);
        body.write(pid & 0xFF);
        writeUtf8(body, topic);
        body.write(0); // QoS 0
        writePacket(0x82, body.toByteArray());
    }

    public void publish(String topic, String payloadUtf8) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeUtf8(body, topic);
        byte[] data = payloadUtf8.getBytes("UTF-8");
        body.write(data);
        writePacket(0x30, body.toByteArray()); // PUBLISH QoS 0
    }

    public void ping() throws IOException {
        writePacket(0xC0, new byte[0]);
    }

    /**
     * Reads one packet if available (returns false on socket read timeout so keepalive can run).
     * Throws IOException on disconnect / EOF.
     */
    public boolean readOnce(MessageListener listener) throws IOException {
        int first;
        try {
            first = in.read();
        } catch (SocketTimeoutException timeout) {
            return false;
        }
        if (first == -1) {
            throw new EOFException("MQTT broker closed connection");
        }
        int packetType = (first >> 4) & 0x0F;
        int qos = (first >> 1) & 0x03;
        int remLen = readRemainingLength(in);
        byte[] body = remLen > 0 ? readExact(in, remLen) : new byte[0];

        if (packetType == 3) { // PUBLISH
            if (body.length < 2) return true;
            int topicLen = ((body[0] & 0xFF) << 8) | (body[1] & 0xFF);
            int pos = 2;
            if (pos + topicLen > body.length) return true;
            String topic = new String(body, pos, topicLen, "UTF-8");
            pos += topicLen;
            if (qos > 0) {
                pos += 2; // Skip packet identifier if QoS 1/2
            }
            if (pos <= body.length && listener != null) {
                String payload = new String(body, pos, body.length - pos, "UTF-8");
                listener.onMessage(topic, payload);
            }
        }
        // SUBACK(9), PINGRESP(13), etc. are safely ignored
        return true;
    }

    public boolean isClosed() {
        return closed;
    }

    public void close() {
        if (closed) return;
        closed = true;
        try {
            writePacket(0xE0, new byte[0]); // DISCONNECT
        } catch (Exception ignored) {
        }
        conn.close();
    }

    private void writePacket(int fixedHeader, byte[] body) throws IOException {
        synchronized (writeLock) {
            if (closed) throw new IOException("MQTT client closed");
            out.write(fixedHeader);
            int x = body.length;
            do {
                int encoded = x % 128;
                x /= 128;
                if (x > 0) encoded |= 128;
                out.write(encoded);
            } while (x > 0);
            if (body.length > 0) {
                out.write(body);
            }
            out.flush();
        }
    }

    private static void writeUtf8(ByteArrayOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes("UTF-8");
        out.write((b.length >> 8) & 0xFF);
        out.write(b.length & 0xFF);
        out.write(b);
    }

    private static int readRemainingLength(InputStream in) throws IOException {
        int multiplier = 1;
        int value = 0;
        for (int i = 0; i < 4; i++) {
            int encoded = in.read();
            if (encoded == -1) throw new EOFException("EOF reading MQTT remaining length");
            value += (encoded & 127) * multiplier;
            if ((encoded & 128) == 0) return value;
            multiplier *= 128;
        }
        throw new IOException("Malformed MQTT remaining length");
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int offset = 0;
        while (offset < len) {
            int n = in.read(buf, offset, len - offset);
            if (n == -1) throw new EOFException("EOF reading MQTT packet body");
            offset += n;
        }
        return buf;
    }
}
