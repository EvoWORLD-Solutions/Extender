package com.compat10.hello;

import android.app.Activity;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.cardemulation.CardEmulation;
import android.util.Log;

import java.util.Arrays;

// am start -n com.compat10.hello/.MainActivity -e nfc 1: NFC through translator, then reader mode: hold card or tag to the back (log, no id)
final class NfcTest {
    private static final String T = "compat10hello";

    static void start(final Activity a) {
        final NfcAdapter n = NfcAdapter.getDefaultAdapter(a);
        if (n == null) { Log.i(T, "nfc: no adapter"); return; }
        try {
            Log.i(T, "nfc: enabled " + n.isEnabled());
            final CardEmulation ce = CardEmulation.getInstance(n);
            Log.i(T, "nfc: card emulation, payment default is ours " + ce.isDefaultServiceForCategory(
                    new android.content.ComponentName(a, MainActivity.class), CardEmulation.CATEGORY_PAYMENT));
        } catch (Throwable t) {
            Log.i(T, "nfc: failed " + t);
        }
        n.enableReaderMode(a, new NfcAdapter.ReaderCallback() {
            @Override public void onTagDiscovered(Tag tag) {
                Log.i(T, "nfc: tag, techs " + Arrays.toString(tag.getTechList()).replace("android.nfc.tech.", ""));
                try {
                    final android.nfc.tech.IsoDep iso = android.nfc.tech.IsoDep.get(tag);
                    if (iso != null) {
                        iso.connect();
                        // SELECT of payment directory (PPSE), every bank card answer. log only status word
                        final byte[] r = iso.transceive(new byte[] {0x00, (byte) 0xA4, 0x04, 0x00, 0x0E, '2', 'P', 'A', 'Y', '.', 'S', 'Y', 'S', '.',
                                'D', 'D', 'F', '0', '1', 0x00});
                        Log.i(T, "nfc: IsoDep answer " + r.length + " bytes, status " + String.format("%02X%02X", r[r.length - 2], r[r.length - 1]));
                        iso.close();
                    }
                    final android.nfc.tech.Ndef ndef = android.nfc.tech.Ndef.get(tag);
                    if (ndef != null) Log.i(T, "nfc: NDEF tag, writable " + ndef.isWritable() + ", max " + ndef.getMaxSize());
                } catch (Throwable t) {
                    Log.i(T, "nfc: tag call failed " + t);
                }
            }
        }, NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B | NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V, null);
        Log.i(T, "nfc: reader mode on, hold a card to the phone");
    }
}
