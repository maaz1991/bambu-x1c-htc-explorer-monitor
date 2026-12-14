package com.bambu.x1cmonitor.net;

import org.bouncycastle.tls.CertificateRequest;
import org.bouncycastle.tls.DefaultTlsClient;
import org.bouncycastle.tls.ProtocolVersion;
import org.bouncycastle.tls.TlsAuthentication;
import org.bouncycastle.tls.TlsClientProtocol;
import org.bouncycastle.tls.TlsCredentials;
import org.bouncycastle.tls.TlsServerCertificate;
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.SecureRandom;

/**
 * Pure-Java TLS 1.2 client socket wrapper using BouncyCastle TlsClientProtocol + BcTlsCrypto.
 * Enables direct TLS 1.2 connections from Android 4.0.4 (API 15, whose built-in OpenSSL 1.0.0e
 * only speaks TLS 1.0) to Bambu Lab X1C MQTTS port 8883.
 *
 * Note: During APK build, ProGuard shrinks and relocates org.bouncycastle.* into x1c.bc.*
 * to prevent BootClassLoader collisions with Android 4.0.4's system /system/framework/bouncycastle.jar.
 */
public final class Tls12SocketFactory {

    public static final class TlsConnection {
        private final Socket rawSocket;
        private final TlsClientProtocol protocol;

        TlsConnection(Socket rawSocket, TlsClientProtocol protocol) {
            this.rawSocket = rawSocket;
            this.protocol = protocol;
        }

        public InputStream getInputStream() {
            return protocol.getInputStream();
        }

        public OutputStream getOutputStream() {
            return protocol.getOutputStream();
        }

        public void setSoTimeout(int timeoutMs) {
            try {
                rawSocket.setSoTimeout(timeoutMs);
            } catch (Exception ignored) {
            }
        }

        public void close() {
            try {
                protocol.close();
            } catch (Exception ignored) {
            }
            try {
                rawSocket.close();
            } catch (Exception ignored) {
            }
        }
    }

    public static TlsConnection connect(String host, int port, int connectTimeoutMs, int readTimeoutMs)
            throws IOException {
        Socket sock = new Socket();
        try {
            sock.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            sock.setTcpNoDelay(true);
            sock.setSoTimeout(readTimeoutMs);

            BcTlsCrypto crypto = new BcTlsCrypto(new SecureRandom());
            DefaultTlsClient tlsClient = new DefaultTlsClient(crypto) {
                @Override
                protected ProtocolVersion[] getSupportedVersions() {
                    return ProtocolVersion.TLSv12.only();
                }

                @Override
                public TlsAuthentication getAuthentication() {
                    return new TlsAuthentication() {
                        public void notifyServerCertificate(TlsServerCertificate serverCertificate) {
                            // Accept Bambu Lab X1C's local self-signed LAN certificate
                        }

                        public TlsCredentials getClientCredentials(CertificateRequest certificateRequest) {
                            return null;
                        }
                    };
                }
            };

            TlsClientProtocol protocol = new TlsClientProtocol(sock.getInputStream(), sock.getOutputStream());
            protocol.connect(tlsClient);
            return new TlsConnection(sock, protocol);
        } catch (IOException e) {
            try {
                sock.close();
            } catch (Exception ignored) {
            }
            throw e;
        } catch (RuntimeException e) {
            try {
                sock.close();
            } catch (Exception ignored) {
            }
            throw new IOException("TLS 1.2 handshake error: " + e.getMessage(), e);
        }
    }
}
