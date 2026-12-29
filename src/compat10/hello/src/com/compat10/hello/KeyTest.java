package com.compat10.hello;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

// use AndroidKeyStore like messenger app: key never leave it, sign, encrypt, attestation. result in log "keys:"
final class KeyTest {
    private static final String PROVIDER = "AndroidKeyStore";
    private static int sFailed;

    private interface Check {
        Object run() throws Throwable;
    }

    private static void check(String name, Check c) {
        final long start = System.nanoTime();
        try {
            final Object r = c.run();
            Log.i(App.TAG, "keys: OK " + name + ": " + r + " (" + (System.nanoTime() - start) / 1000000 + " ms)");
        } catch (Throwable t) {
            sFailed++;
            Log.e(App.TAG, "keys: FAILED " + name, t);
        }
    }

    private static void must(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static void start(final Context context) {
        new Thread(() -> {
            try {
                run(context);
            } catch (Throwable t) {
                sFailed++;
                Log.e(App.TAG, "keys: FAILED", t);
            }
            Log.i(App.TAG, "keys: END, failed: " + sFailed);
        }, "keys").start();
    }

    private static KeyPair pair(String alg, KeyGenParameterSpec spec) throws Exception {
        final KeyPairGenerator g = KeyPairGenerator.getInstance(alg, PROVIDER);
        g.initialize(spec);
        return g.generateKeyPair();
    }

    private static void run(Context context) throws Exception {
        final KeyStore ks = KeyStore.getInstance(PROVIDER);
        ks.load(null);
        final byte[] text = "Hello from KitKat".getBytes("UTF-8");

        check("key kept from an earlier run", () -> {
            if (!ks.containsAlias("kept")) {
                final KeyGenerator g = KeyGenerator.getInstance("AES", PROVIDER);
                g.init(new KeyGenParameterSpec.Builder("kept", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
                final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, g.generateKey());
                context.getSharedPreferences("keys", 0).edit().putString("iv", hex(c.getIV())).putString("data", hex(c.doFinal(text)))
                        .commit();
                return "made now, start again to check";
            }
            final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, ks.getKey("kept", null),
                    new GCMParameterSpec(128, bytes(context.getSharedPreferences("keys", 0).getString("iv", ""))));
            must(Arrays.equals(text, c.doFinal(bytes(context.getSharedPreferences("keys", 0).getString("data", "")))), "other text");
            return "decrypted";
        });

        check("AES-GCM 256", () -> {
            final KeyGenerator g = KeyGenerator.getInstance("AES", PROVIDER);
            g.init(new KeyGenParameterSpec.Builder("aes", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
            final SecretKey key = g.generateKey();
            must(key.getEncoded() == null, "the key left the keystore");
            final byte[] big = new byte[300000];
            new java.util.Random(1).nextBytes(big);
            final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key);
            final byte[] iv = c.getIV(), secret = c.doFinal(big);
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            must(Arrays.equals(big, c.doFinal(secret)), "other data");
            secret[5] ^= 1;
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            try {
                c.doFinal(secret);
            } catch (javax.crypto.AEADBadTagException expected) {
                return "300 KB there and back, changed data refused";
            }
            throw new AssertionError("changed data accepted");
        });

        check("AES-CBC", () -> {
            final KeyGenerator g = KeyGenerator.getInstance("AES", PROVIDER);
            g.init(new KeyGenParameterSpec.Builder("cbc", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("CBC").setEncryptionPaddings("PKCS7Padding").build());
            final SecretKey key = g.generateKey();
            final Cipher c = Cipher.getInstance("AES/CBC/PKCS7Padding");
            c.init(Cipher.ENCRYPT_MODE, key);
            final byte[] iv = c.getIV(), secret = c.doFinal(text);
            c.init(Cipher.DECRYPT_MODE, key, new javax.crypto.spec.IvParameterSpec(iv));
            must(Arrays.equals(text, c.doFinal(secret)), "other text");
            return "there and back";
        });

        check("HMAC", () -> {
            final KeyGenerator g = KeyGenerator.getInstance("HmacSHA256", PROVIDER);
            g.init(new KeyGenParameterSpec.Builder("mac", KeyProperties.PURPOSE_SIGN).build());
            final Mac m = Mac.getInstance("HmacSHA256");
            m.init(g.generateKey());
            final byte[] a = m.doFinal(text);
            must(a.length == 32 && Arrays.equals(a, m.doFinal(text)), "different result");
            return a.length + " bytes";
        });

        check("EC sign", () -> {
            final KeyPair p = pair("EC", new KeyGenParameterSpec.Builder("ec", KeyProperties.PURPOSE_SIGN)
                    .setDigests("SHA-256").build());
            must(p.getPrivate().getEncoded() == null, "the key left the keystore");
            return sign("SHA256withECDSA", p, text);
        });

        check("RSA sign", () -> sign("SHA256withRSA", pair("RSA", new KeyGenParameterSpec.Builder("rsa", KeyProperties.PURPOSE_SIGN)
                .setDigests("SHA-256").setSignaturePaddings("PKCS1").build()), text));

        check("RSA decrypt", () -> {
            final KeyPair p = pair("RSA", new KeyGenParameterSpec.Builder("rsaenc", KeyProperties.PURPOSE_DECRYPT)
                    .setDigests("SHA-256", "SHA-1").setEncryptionPaddings("PKCS1Padding").build());
            final Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.ENCRYPT_MODE, p.getPublic());
            final byte[] secret = c.doFinal(text);
            c.init(Cipher.DECRYPT_MODE, p.getPrivate());
            must(Arrays.equals(text, c.doFinal(secret)), "other text");
            return "there and back";
        });

        check("wrong use refused", () -> {
            try {
                final Cipher c = Cipher.getInstance("AES/CBC/PKCS7Padding");
                c.init(Cipher.ENCRYPT_MODE, ks.getKey("aes", null));
            } catch (java.security.InvalidKeyException expected) {
                return expected.getCause() != null ? expected.getCause().getMessage() : expected.getMessage();
            }
            throw new AssertionError("a GCM key worked with CBC");
        });

        check("where keys live", () -> {
            final PrivateKey key = (PrivateKey) ks.getKey("ec", null);
            final KeyInfo info = KeyFactory.getInstance(key.getAlgorithm(), PROVIDER).getKeySpec(key, KeyInfo.class);
            return "secure hardware " + info.isInsideSecureHardware() + ", size " + info.getKeySize();
        });

        check("attestation", () -> {
            final KeyPair p = pair("EC", new KeyGenParameterSpec.Builder("att", KeyProperties.PURPOSE_SIGN)
                    .setDigests("SHA-256").setAttestationChallenge("compat10 challenge".getBytes("UTF-8")).build());
            final Certificate[] chain = ks.getCertificateChain("att");
            must(chain.length > 1, "chain of " + chain.length);
            for (int i = 0; i + 1 < chain.length; i++) chain[i].verify(chain[i + 1].getPublicKey());
            must(Arrays.equals(p.getPublic().getEncoded(), chain[0].getPublicKey().getEncoded()), "certificate of another key");
            final byte[] ext = ((X509Certificate) chain[0]).getExtensionValue("1.3.6.1.4.1.11129.2.1.17");
            must(ext != null, "no attestation record");
            final String s = new String(ext, "ISO-8859-1");
            must(s.contains("compat10 challenge"), "no challenge");
            return chain.length + " certificates, names our app: " + s.contains("com.compat10.hello") + ", root "
                    + ((X509Certificate) chain[chain.length - 1]).getSubjectDN();
        });

        check("list and delete", () -> {
            final int n = Collections.list(ks.aliases()).size();
            for (String a : new String[] {"aes", "cbc", "mac", "rsa", "rsaenc", "ec", "att"}) ks.deleteEntry(a);
            final String left = Collections.list(ks.aliases()).toString();
            must("[kept]".equals(left), "left: " + left);
            return n + " keys, then " + left;
        });
    }

    private static String sign(String alg, KeyPair p, byte[] text) throws Exception {
        final Signature s = Signature.getInstance(alg);
        s.initSign(p.getPrivate());
        s.update(text);
        final byte[] sig = s.sign();
        s.initVerify(p.getPublic());
        s.update(text);
        must(s.verify(sig), "own signature refused");
        s.initVerify(p.getPublic());
        s.update((byte) 1);
        must(!s.verify(sig), "wrong text accepted");
        return sig.length + " bytes, verified";
    }

    private static String hex(byte[] b) {
        final StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    private static byte[] bytes(String s) {
        final byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
}
