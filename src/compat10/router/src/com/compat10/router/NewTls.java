package com.compat10.router;

import android.util.Log;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

// KitKat can do TLS 1.1 and 1.2 but offer only TLS 1.0. many servers refuse it now (Discord), then KitKat download
// manager wait and retry forever. turn on newer versions for this process, and add names of AES-GCM
// cipher: KitKat OpenSSL has it, Java side does not know. Wikipedia and GitHub take nothing older
public final class NewTls extends SSLSocketFactory {
    private static final String[][] GCM = {
        {"TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "ECDHE-ECDSA-AES128-GCM-SHA256"},
        {"TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "ECDHE-RSA-AES128-GCM-SHA256"},
        {"TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384", "ECDHE-ECDSA-AES256-GCM-SHA384"},
        {"TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384", "ECDHE-RSA-AES256-GCM-SHA384"},
    };
    private SSLSocketFactory mBase;
    private static boolean sGcm;

    // for download manager process and our location service. nothing is loaded before first connection
    public static void install() {
        HttpsURLConnection.setDefaultSSLSocketFactory(new NewTls());
    }

    private synchronized SSLSocketFactory base() {
        if (mBase == null) {
            sGcm = nameGcm();
            mBase = (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
        return mBase;
    }

    @SuppressWarnings("unchecked")
    private static boolean nameGcm() {
        try {
            final Class<?> c = Class.forName("com.android.org.conscrypt.NativeCrypto");
            final Field toOpenSsl = c.getDeclaredField("STANDARD_TO_OPENSSL_CIPHER_SUITES");
            final Field toStandard = c.getDeclaredField("OPENSSL_TO_STANDARD_CIPHER_SUITES");
            toOpenSsl.setAccessible(true);
            toStandard.setAccessible(true);
            for (String[] names : GCM) {
                ((Map<String, String>) toOpenSsl.get(null)).put(names[0], names[1]);
                ((Map<String, String>) toStandard.get(null)).put(names[1], names[0]);
            }
            return true;
        } catch (Exception e) {
            Log.w("compat10router", "no GCM ciphers", e);
            return false;
        }
    }

    private static Socket on(Socket socket) {
        if (socket instanceof SSLSocket) {
            final SSLSocket s = (SSLSocket) socket;
            final List<String> all = new ArrayList<String>(Arrays.asList(s.getEnabledProtocols()));
            for (String p : s.getSupportedProtocols()) {
                if ((p.equals("TLSv1.1") || p.equals("TLSv1.2")) && !all.contains(p)) all.add(p);
            }
            s.setEnabledProtocols(all.toArray(new String[all.size()]));
            if (sGcm) {
                final List<String> ciphers = new ArrayList<String>();
                for (String[] names : GCM) ciphers.add(names[0]);
                for (String c : s.getEnabledCipherSuites()) if (!ciphers.contains(c)) ciphers.add(c);
                s.setEnabledCipherSuites(ciphers.toArray(new String[ciphers.size()]));
            }
        }
        return socket;
    }

    @Override public String[] getDefaultCipherSuites() { return base().getDefaultCipherSuites(); }

    @Override public String[] getSupportedCipherSuites() { return base().getSupportedCipherSuites(); }

    @Override public Socket createSocket() throws IOException { return on(base().createSocket()); }

    @Override public Socket createSocket(Socket s, String host, int port, boolean close) throws IOException {
        return on(base().createSocket(s, host, port, close));
    }

    @Override public Socket createSocket(String host, int port) throws IOException {
        return on(base().createSocket(host, port));
    }

    @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException {
        return on(base().createSocket(host, port, local, localPort));
    }

    @Override public Socket createSocket(InetAddress host, int port) throws IOException {
        return on(base().createSocket(host, port));
    }

    @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort)
            throws IOException {
        return on(base().createSocket(host, port, local, localPort));
    }

    // test without install: app_process /system/bin com.compat10.router.NewTls <https address>...
    public static void main(String[] urls) {
        for (int round = 0; round < 2; round++) {
            if (round == 1) install();
            for (String url : urls) {
                String result;
                try {
                    final HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    result = c.getResponseCode() + " " + c.getContentLength() + " bytes, " + c.getCipherSuite();
                    c.disconnect();
                } catch (Exception e) {
                    result = "FAILED " + e;
                }
                System.out.println((round == 0 ? "stock  " : "fixed  ") + url + "  " + result);
            }
        }
        System.exit(0);
    }
}
