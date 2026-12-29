package com.android.internal.compat10;

import android.content.ComponentName;
import android.nfc.INfcAdapter;
import android.nfc.INfcAdapterExtras;
import android.nfc.INfcCardEmulation;
import android.nfc.INfcDta;
import android.nfc.INfcFCardEmulation;
import android.nfc.INfcTag;
import android.nfc.INfcUnlockHandler;
import android.nfc.Tag;
import android.nfc.cardemulation.AidGroup;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;

import java.util.WeakHashMap;

/**
 * NFC for Android 10 app on KitKat NfcService (MediaTek): adapter, tag (read/write, reader mode, foreground dispatch) and
 * card emulation questions. mostly only new call number (KkTables nfc, nfc_tag, nfc_ce)
 * Tag has binder of KitKat tag service. Tag.createFromParcel wrap it (tag()), Tag.writeToParcel give KitKat's own binder
 * back (raw()), so Tag passed to other Android 10 process is wrapped only once there (patch_zygote.py)
 * card emulation service of Android 10 app: KitKat bind it direct (Messenger, translated in patch_wire.py)
 * KitKat does not have: NFC-F emulation, DTA, unlock handler, "secure NFC", dynamic AID group, preferred service (Android 5)
 * @hide
 */
public final class KkNfc extends INfcAdapter.Default {
    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkNfc(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private static final WeakHashMap<IBinder, IBinder> sTags = new WeakHashMap<>();

    // KitKat tag service binder -> one that change Android 10 call number
    public static IBinder tag(IBinder kk) {
        if (kk == null || !KkServices.fromKitKat(kk)) return kk;
        synchronized (sTags) {
            IBinder t = sTags.get(kk);
            if (t == null) {
                t = KkServices.renumbered("nfc_tag", kk);
                sTags.put(kk, t);
            }
            return t;
        }
    }

    // binder to write in parcel. KitKat's own, never our wrapper
    public static IBinder raw(IBinder b) { return KkServices.unwrap(b); }

    private INfcAdapter kk() { return INfcAdapter.Stub.asInterface(KkServices.renumbered("nfc", mRemote)); }

    @Override public INfcTag getNfcTagInterface() throws RemoteException {
        final INfcTag t = kk().getNfcTagInterface();
        return t == null ? null : INfcTag.Stub.asInterface(tag(t.asBinder()));
    }

    @Override public INfcCardEmulation getNfcCardEmulationInterface() throws RemoteException {
        final INfcCardEmulation c = kk().getNfcCardEmulationInterface();
        if (c == null) return null;
        return INfcCardEmulation.Stub.asInterface(
                KkServices.mixedBinder(new CardEmulation(), INfcCardEmulation.class, "nfc_ce", c.asBinder()));
    }

    // secure element extras (MediaTek): not translated
    @Override public INfcAdapterExtras getNfcAdapterExtrasInterface(String pkg) { return null; }
    @Override public INfcFCardEmulation getNfcFCardEmulationInterface() { return null; }
    @Override public INfcDta getNfcDtaInterface(String pkg) { return null; }

    @Override public void pausePolling(int timeoutInMs) {}
    @Override public void resumePolling() {}
    @Override public void invokeBeam() {}
    @Override public boolean ignore(int nativeHandle, int debounceMs, android.nfc.ITagRemovedCallback callback) { return false; }
    @Override public void addNfcUnlockHandler(INfcUnlockHandler h, int[] techList) {}
    @Override public void removeNfcUnlockHandler(INfcUnlockHandler h) {}
    @Override public void verifyNfcPermission() {}  // KitKat check android.permission.NFC on every real call
    @Override public boolean isNfcSecureEnabled() { return false; }
    @Override public boolean deviceSupportsNfcSecure() { return false; }
    @Override public boolean setNfcSecure(boolean enable) { return false; }

    static final class CardEmulation extends INfcCardEmulation.Default {
        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }

        @Override public boolean registerAidGroupForService(int userHandle, ComponentName service, AidGroup aidGroup) { return false; }
        @Override public AidGroup getAidGroupForService(int userHandle, ComponentName service, String category) { return null; }
        @Override public boolean removeAidGroupForService(int userHandle, ComponentName service, String category) { return false; }
        @Override public boolean setOffHostForService(int userHandle, ComponentName service, String offHostSecureElement) { return false; }
        @Override public boolean unsetOffHostForService(int userHandle, ComponentName service) { return false; }
        @Override public boolean setPreferredService(ComponentName service) { return false; }
        @Override public boolean unsetPreferredService() { return false; }
        @Override public boolean supportsAidPrefixRegistration() { return false; }
    }
}
