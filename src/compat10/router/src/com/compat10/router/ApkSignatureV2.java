package com.compat10.router;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.DSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// APK Signature Scheme v2 for KitKat (v3 too, signer has same core). KitKat know only v1 (JAR). app for Android 7+
// has often only v2. same as AOSP ApkSignatureSchemeV2Verifier: check signature of every signer over its signed data
// with its public key, must be same key as in first certificate, and content digest must match (1 MB chunk of
// entries, central directory, end record). return first certificate of each signer, or throw
final class ApkSignatureV2 {
    private static final int V2 = 0x7109871a, V3 = 0xf05368c0;
    private static final long MAGIC_LO = 0x20676953204b5041L, MAGIC_HI = 0x3234206b636f6c42L;  // "APK Sig Block 42"
    private static final int CHUNK = 1024 * 1024;

    private ApkSignatureV2() {}

    // has APK v2 or v3 signing block? cheap, read only end of file
    static boolean has(File apk) {
        try {
            final RandomAccessFile f = new RandomAccessFile(apk, "r");
            try {
                return findBlock(f) != null;
            } finally {
                f.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    static X509Certificate[] verify(File apk) throws Exception {
        final RandomAccessFile f = new RandomAccessFile(apk, "r");
        try {
            final Block b = findBlock(f);
            if (b == null) throw new SecurityException("no v2/v3 signature");
            final List<X509Certificate> certs = new ArrayList<X509Certificate>();
            final ByteBuffer signers = lengthPrefixed(b.value);
            while (signers.hasRemaining()) certs.add(verifySigner(lengthPrefixed(signers), f, b));
            if (certs.isEmpty()) throw new SecurityException("no signers");
            return certs.toArray(new X509Certificate[certs.size()]);
        } finally {
            f.close();
        }
    }

    private static final class Block {
        int id;
        ByteBuffer value;
        long blockStart, cdStart, eocdStart;
        ByteBuffer eocd;
    }

    private static Block findBlock(RandomAccessFile f) throws IOException {
        final long size = f.length();
        // end of central directory: 22 bytes + comment up to 65535
        final int tail = (int) Math.min(size, 22 + 65535);
        final byte[] end = new byte[tail];
        f.seek(size - tail);
        f.readFully(end);
        int at = -1;
        for (int i = tail - 22; i >= 0; i--) {
            if (end[i] == 0x50 && end[i + 1] == 0x4b && end[i + 2] == 5 && end[i + 3] == 6
                    && ((end[i + 20] & 0xff) | (end[i + 21] & 0xff) << 8) == tail - 22 - i) {
                at = i;
                break;
            }
        }
        if (at < 0) return null;
        final ByteBuffer eocd = ByteBuffer.wrap(Arrays.copyOfRange(end, at, tail)).order(ByteOrder.LITTLE_ENDIAN);
        final long cdStart = eocd.getInt(16) & 0xffffffffL;
        if (cdStart < 32) return null;
        final ByteBuffer footer = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        f.seek(cdStart - 24);
        f.readFully(footer.array());
        if (footer.getLong(8) != MAGIC_LO || footer.getLong(16) != MAGIC_HI) return null;
        final long blockSize = footer.getLong(0);
        if (blockSize < 24 || blockSize > Integer.MAX_VALUE - 8 || cdStart - blockSize - 8 < 0) return null;
        final ByteBuffer block = ByteBuffer.allocate((int) (blockSize + 8)).order(ByteOrder.LITTLE_ENDIAN);
        f.seek(cdStart - blockSize - 8);
        f.readFully(block.array());
        if (block.getLong(0) != blockSize) return null;
        ByteBuffer v2 = null, v3 = null;
        int p = 8;
        final int last = block.capacity() - 24;
        while (p + 12 <= last) {
            final long len = block.getLong(p);
            if (len < 4 || len > last - p - 8) return null;
            final int id = block.getInt(p + 8);
            final ByteBuffer value = slice(block, p + 12, (int) len - 4);
            if (id == V2) v2 = value;
            else if (id == V3) v3 = value;
            p += 8 + (int) len;
        }
        if (v2 == null && v3 == null) return null;
        final Block b = new Block();
        b.id = v2 != null ? V2 : V3;
        b.value = v2 != null ? v2 : v3;
        b.blockStart = cdStart - blockSize - 8;
        b.cdStart = cdStart;
        b.eocdStart = size - (tail - at);
        b.eocd = eocd;
        return b;
    }

    private static X509Certificate verifySigner(ByteBuffer signer, RandomAccessFile f, Block b) throws Exception {
        final ByteBuffer signedData = lengthPrefixed(signer);
        if (b.id == V3) {  // minSdk, maxSdk of this signer
            signer.getInt();
            signer.getInt();
        }
        final ByteBuffer signatures = lengthPrefixed(signer);
        final byte[] publicKeyBytes = bytes(lengthPrefixed(signer));

        // strongest signature we can check
        int bestAlg = -1;
        byte[] bestSig = null;
        while (signatures.hasRemaining()) {
            final ByteBuffer s = lengthPrefixed(signatures);
            final int alg = s.getInt();
            final byte[] sig = bytes(lengthPrefixed(s));
            if (javaName(alg) != null && (bestAlg == -1 || strength(alg) > strength(bestAlg))) {
                bestAlg = alg;
                bestSig = sig;
            }
        }
        if (bestAlg == -1) throw new SecurityException("no supported signature algorithm");
        final String keyType = bestAlg >= 0x0301 ? "DSA" : bestAlg >= 0x0201 ? "EC" : "RSA";
        final PublicKey key = KeyFactory.getInstance(keyType).generatePublic(new X509EncodedKeySpec(publicKeyBytes));
        final byte[] signed = bytes(signedData.duplicate());
        final boolean good;
        if (bestAlg == 0x0301) {
            good = verifyDsa((DSAPublicKey) key, MessageDigest.getInstance("SHA-256").digest(signed), bestSig);
        } else {
            final Signature verifier = Signature.getInstance(javaName(bestAlg));
            verifier.initVerify(key);
            verifier.update(signed);
            good = verifier.verify(bestSig);
        }
        if (!good) throw new SecurityException("signature does not verify");

        // signed data: digests, certificates, attributes (v3: then minSdk, maxSdk)
        final ByteBuffer digests = lengthPrefixed(signedData);
        final ByteBuffer certificates = lengthPrefixed(signedData);
        byte[] expected = null;
        while (digests.hasRemaining()) {
            final ByteBuffer d = lengthPrefixed(digests);
            final int alg = d.getInt();
            final byte[] digest = bytes(lengthPrefixed(d));
            if (alg == bestAlg) expected = digest;
        }
        if (expected == null) throw new SecurityException("no digest for the signature algorithm");
        if (!certificates.hasRemaining()) throw new SecurityException("no certificate");
        final X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(bytes(lengthPrefixed(certificates))));
        if (!Arrays.equals(cert.getPublicKey().getEncoded(), publicKeyBytes)) {
            throw new SecurityException("public key does not match the certificate");
        }
        if (!Arrays.equals(contentDigest(f, b, digestName(bestAlg)), expected)) {
            throw new SecurityException("content digest does not match: file changed after signing");
        }
        return cert;
    }

    // DSA (FIPS 186-4, 4.7) over digest. KitKat provider has no SHA256withDSA, WhatsApp v2 signature need it
    private static boolean verifyDsa(DSAPublicKey key, byte[] digest, byte[] sig) {
        final BigInteger p = key.getParams().getP(), q = key.getParams().getQ(), g = key.getParams().getG();
        // DER: SEQUENCE { INTEGER r, INTEGER s }, only short length (q has max 256 bits)
        if (sig.length < 8 || sig[0] != 0x30 || sig[1] != sig.length - 2 || sig[2] != 2) return false;
        final int rLen = sig[3];
        if (rLen < 1 || 4 + rLen + 2 > sig.length || sig[4 + rLen] != 2) return false;
        final int sAt = 6 + rLen, sLen = sig[5 + rLen];
        if (sLen < 1 || sAt + sLen != sig.length) return false;
        final BigInteger r = new BigInteger(Arrays.copyOfRange(sig, 4, 4 + rLen));
        final BigInteger s = new BigInteger(Arrays.copyOfRange(sig, sAt, sAt + sLen));
        if (r.signum() <= 0 || r.compareTo(q) >= 0 || s.signum() <= 0 || s.compareTo(q) >= 0) return false;
        BigInteger z = new BigInteger(1, digest);
        if (digest.length * 8 > q.bitLength()) z = z.shiftRight(digest.length * 8 - q.bitLength());  // leftmost bits
        final BigInteger w = s.modInverse(q);
        final BigInteger u1 = z.multiply(w).mod(q), u2 = r.multiply(w).mod(q);
        return g.modPow(u1, p).multiply(key.getY().modPow(u2, p)).mod(p).mod(q).equals(r);
    }

    // test on phone, no reboot: CLASSPATH=router.apk app_process / com.compat10.router.ApkSignatureV2 <apk>...
    public static void main(String[] files) {
        for (String f : files) {
            try {
                final long start = System.currentTimeMillis();
                final X509Certificate c = verify(new File(f))[0];
                System.out.println("VERIFIED " + f + " " + (System.currentTimeMillis() - start) + " ms " + c.getPublicKey().getAlgorithm()
                        + " cert sha256 " + Splits.hex(MessageDigest.getInstance("SHA-256").digest(c.getEncoded())) + " " + c.getSubjectDN());
            } catch (Throwable t) {
                System.out.println("REFUSED " + f + " " + t);
            }
        }
    }

    private static byte[] contentDigest(RandomAccessFile f, Block b, String algorithm) throws Exception {
        final ByteBuffer eocd = ByteBuffer.allocate(b.eocd.capacity()).order(ByteOrder.LITTLE_ENDIAN);
        eocd.put(b.eocd.array());
        eocd.putInt(16, (int) b.blockStart);  // same as signer saw it: central directory right after entries
        final FileChannel ch = f.getChannel();
        final long[][] parts = {{0, b.blockStart}, {b.cdStart, b.eocdStart - b.cdStart}};
        long chunks = 0;
        for (long[] part : parts) chunks += (part[1] + CHUNK - 1) / CHUNK;
        chunks += (eocd.capacity() + CHUNK - 1) / CHUNK;
        final MessageDigest md = MessageDigest.getInstance(algorithm);
        final int len = md.getDigestLength();
        final byte[] all = new byte[5 + (int) chunks * len];
        all[0] = 0x5a;
        ByteBuffer.wrap(all, 1, 4).order(ByteOrder.LITTLE_ENDIAN).putInt((int) chunks);
        final byte[] prefix = new byte[5];
        prefix[0] = (byte) 0xa5;
        int out = 5;
        final ByteBuffer buf = ByteBuffer.allocateDirect(CHUNK);
        for (long[] part : parts) {
            for (long pos = part[0], left = part[1]; left > 0; ) {
                final int n = (int) Math.min(CHUNK, left);
                buf.clear();
                buf.limit(n);
                while (buf.hasRemaining()) {
                    if (ch.read(buf, pos + buf.position()) < 0) throw new IOException("short file");
                }
                buf.flip();
                ByteBuffer.wrap(prefix, 1, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(n);
                md.update(prefix);
                md.update(buf);
                md.digest(all, out, len);
                out += len;
                pos += n;
                left -= n;
            }
        }
        ByteBuffer.wrap(prefix, 1, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(eocd.capacity());
        md.update(prefix);
        md.update(eocd.array());
        md.digest(all, out, len);
        return MessageDigest.getInstance(algorithm).digest(all);
    }

    private static String javaName(int alg) {
        switch (alg) {
            case 0x0103: return "SHA256withRSA";
            case 0x0104: return "SHA512withRSA";
            case 0x0201: return "SHA256withECDSA";
            case 0x0202: return "SHA512withECDSA";
            case 0x0301: return "SHA256withDSA";
            default: return null;  // RSASSA-PSS (0x0101/0x0102) and verity digest: KitKat provider has none
        }
    }

    private static String digestName(int alg) {
        return alg == 0x0104 || alg == 0x0202 ? "SHA-512" : "SHA-256";
    }

    private static int strength(int alg) {
        return alg == 0x0104 || alg == 0x0202 ? 2 : 1;
    }

    private static ByteBuffer slice(ByteBuffer b, int start, int len) {
        final ByteBuffer d = b.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        d.position(start);
        d.limit(start + len);
        return d.slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer lengthPrefixed(ByteBuffer b) throws IOException {
        if (b.remaining() < 4) throw new IOException("truncated signature block");
        final int len = b.getInt();
        if (len < 0 || len > b.remaining()) throw new IOException("bad length in signature block");
        final ByteBuffer r = slice(b, b.position(), len);
        b.position(b.position() + len);
        return r;
    }

    private static byte[] bytes(ByteBuffer b) {
        final byte[] r = new byte[b.remaining()];
        b.get(r);
        return r;
    }
}
