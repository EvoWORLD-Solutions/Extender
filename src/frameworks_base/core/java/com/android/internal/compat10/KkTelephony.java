package com.android.internal.compat10;

import android.app.ActivityThread;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.SystemProperties;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.ArrayMap;
import android.util.Log;

import com.android.internal.telephony.IOnSubscriptionsChangedListener;
import com.android.internal.telephony.IPhoneStateListener;
import com.android.internal.telephony.ISub;
import com.android.internal.telephony.ITelephony;
import com.android.internal.telephony.ITelephonyRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * phone and SIM info ("phone", "isub", "telephony.registry"). KitKat has no subscription, MediaTek version has two SIM slot
 * (0 and 1) with own calls in ITelephonyEx ("phoneEx"). here subscription id = slot + 1, app see
 * phone with two slots (persist.radio.multisim.config=dsds in compat10.prop). MediaTek property of second slot end with ".2"
 * (TelephonyManager.getTelephonyProperty, patch_zygote.py). serial number (IMEI, IMSI, SIM) stay unknown, same as normal
 * app on Android 10. call, send SMS and change setting are not here
 * @hide
 */
final class KkTelephony extends ITelephony.Default {
    static final int SLOTS = 2;
    private static final String EX = "com.mediatek.common.telephony.ITelephonyEx";

    private final Binder mBinder = new Binder();

    @Override public IBinder asBinder() { return mBinder; }

    // slots and subscriptions

    static String property(String name, int slot) { return SystemProperties.get(slot == 1 ? name + ".2" : name); }

    private static int ex(int code, int slot) throws RemoteException {
        if (slot < 0 || slot >= SLOTS) return 0;
        final IBinder remote = ServiceManager.getKitKatService("phoneEx");
        if (remote == null) return 0;
        try (KkCall c = new KkCall(remote, EX, code)) { return c.i(slot).sendInt(); }
    }

    static int simState(int slot) {
        if (slot < 0 || slot >= SLOTS) return TelephonyManager.SIM_STATE_UNKNOWN;
        switch (property("gsm.sim.state", slot)) {
            case "ABSENT": return TelephonyManager.SIM_STATE_ABSENT;
            case "PIN_REQUIRED": return TelephonyManager.SIM_STATE_PIN_REQUIRED;
            case "PUK_REQUIRED": return TelephonyManager.SIM_STATE_PUK_REQUIRED;
            case "PERSO_LOCKED":
            case "NETWORK_LOCKED": return TelephonyManager.SIM_STATE_NETWORK_LOCKED;
            case "READY": return TelephonyManager.SIM_STATE_READY;
            case "NOT_READY": return TelephonyManager.SIM_STATE_NOT_READY;
            case "PERM_DISABLED": return TelephonyManager.SIM_STATE_PERM_DISABLED;
            case "CARD_IO_ERROR": return TelephonyManager.SIM_STATE_CARD_IO_ERROR;
            default: return TelephonyManager.SIM_STATE_UNKNOWN;
        }
    }

    private static boolean active(int slot) { return simState(slot) == TelephonyManager.SIM_STATE_READY; }

    // first slot with working SIM, or -1
    static int defaultSlot() {
        for (int i = 0; i < SLOTS; i++) if (active(i)) return i;
        return -1;
    }

    // slot of subscription id. "default" id or none = SIM in use (slot 0 when no SIM)
    static int slot(int subId) {
        if (subId >= 1 && subId <= SLOTS) return subId - 1;
        return Math.max(defaultSlot(), 0);
    }

    private static boolean holds(String permission) {
        final Context app = ActivityThread.currentApplication();
        return app != null && app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    // "phone"

    // MediaTek has own network types above Android's, all are kind of HSPA+
    private static int type(int kitkat) {
        return kitkat > TelephonyManager.NETWORK_TYPE_IWLAN ? TelephonyManager.NETWORK_TYPE_HSPAP : kitkat;
    }

    @Override public int getNetworkTypeForSubscriber(int subId, String pkg) throws RemoteException {
        return type(ex(62, slot(subId)));
    }

    @Override public int getDataNetworkTypeForSubscriber(int subId, String pkg) throws RemoteException {
        return type(ex(63, slot(subId)));
    }

    @Override public int getVoiceNetworkTypeForSubscriber(int subId, String pkg) throws RemoteException {
        return type(ex(64, slot(subId)));
    }

    @Override public int getActivePhoneType() throws RemoteException { return ex(66, slot(0)); }

    @Override public int getActivePhoneTypeForSlot(int slot) throws RemoteException {
        return ex(66, slot >= 0 && slot < SLOTS ? slot : 0);
    }

    @Override public boolean hasIccCard() throws RemoteException { return ex(10, slot(0)) != 0; }

    @Override public boolean hasIccCardUsingSlotIndex(int slot) throws RemoteException { return ex(10, slot) != 0; }

    @Override public int getCallState() throws RemoteException {
        return Math.max(ex(33, 0), ex(33, 1));  // 0 idle, 1 ringing, 2 in call, any SIM
    }

    @Override public int getCallStateForSlot(int slot) throws RemoteException { return ex(33, slot); }

    @Override public int getDataState() throws RemoteException { return ex(30, slot(0)); }

    @Override public int getDataActivity() throws RemoteException { return ex(31, slot(0)); }

    @Override public boolean isRadioOn(String pkg) throws RemoteException { return ex(57, slot(0)) != 0; }

    @Override public boolean isRadioOnForSubscriber(int subId, String pkg) throws RemoteException {
        return ex(57, slot(subId)) != 0;
    }

    @Override public int getRadioPowerState(int slot, String pkg) throws RemoteException {
        return ex(57, slot) != 0 ? TelephonyManager.RADIO_POWER_ON : TelephonyManager.RADIO_POWER_OFF;
    }

    @Override public boolean isDataConnectivityPossible(int subId) throws RemoteException { return ex(26, slot(subId)) != 0; }

    @Override public boolean isUserDataEnabled(int subId) throws RemoteException { return isDataEnabled(subId); }

    @Override public boolean isDataEnabled(int subId) throws RemoteException {
        final IBinder remote = ServiceManager.getKitKatService("connectivity");
        if (remote == null) return false;
        try (KkCall c = new KkCall(remote, "android.net.IConnectivityManager", 21)) { return c.sendBool(); }
    }

    @Override public boolean isConcurrentVoiceAndDataAllowed(int subId) throws RemoteException {
        final int type = getVoiceNetworkTypeForSubscriber(subId, null);
        return type != TelephonyManager.NETWORK_TYPE_UNKNOWN && type != TelephonyManager.NETWORK_TYPE_GPRS
                && type != TelephonyManager.NETWORK_TYPE_EDGE;
    }

    @Override public String getNetworkCountryIsoForPhone(int slot) { return property("gsm.operator.iso-country", slot); }

    @Override public boolean isModemEnabledForSlot(int slot, String pkg) { return slot >= 0 && slot < SLOTS; }

    @Override public int isMultiSimSupported(String pkg) { return TelephonyManager.MULTISIM_ALLOWED; }

    @Override public String getLine1NumberForDisplay(int subId, String pkg) throws RemoteException {
        // Android 10 give number to app that user allowed to read phone state, numbers or messages
        if (!holds(android.Manifest.permission.READ_PHONE_STATE) && !holds(android.Manifest.permission.READ_PHONE_NUMBERS)
                && !holds(android.Manifest.permission.READ_SMS)) {
            return null;
        }
        return line1(slot(subId));
    }

    private static String line1(int slot) throws RemoteException {
        final IBinder remote = ServiceManager.getKitKatService(slot == 1 ? "iphonesubinfo2" : "iphonesubinfo");
        if (remote == null) return null;
        try (KkCall c = new KkCall(remote, "com.android.internal.telephony.IPhoneSubInfo", 6)) { return c.sendString(); }
    }

    @Override public ServiceState getServiceStateForSubscriber(int subId, String pkg) throws RemoteException {
        return serviceState(slot(subId));
    }

    private static ServiceState serviceState(int slot) throws RemoteException {
        final ServiceState s = new ServiceState();
        if (ex(57, slot) == 0) {
            s.setStateOff();
            return s;
        }
        s.setStateOutOfService();
        final String numeric = property("gsm.operator.numeric", slot);
        if (numeric.isEmpty()) return s;
        s.setVoiceRegState(ServiceState.STATE_IN_SERVICE);
        s.setDataRegState(ServiceState.STATE_IN_SERVICE);
        final String name = property("gsm.operator.alpha", slot);
        s.setOperatorName(name, name, numeric);
        s.setRoaming("true".equals(property("gsm.operator.isroaming", slot)));
        return s;
    }

    // "isub"

    static final class Sub extends ISub.Default {
        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }

        private static SubscriptionInfo info(int slot) {
            if (!active(slot)) return null;
            final String numeric = property("gsm.sim.operator.numeric", slot);
            final String mcc = numeric.length() >= 5 ? numeric.substring(0, 3) : null;
            final String mnc = numeric.length() >= 5 ? numeric.substring(3) : null;
            String name = property("gsm.sim.operator.alpha", slot);
            if (name.isEmpty()) name = property("gsm.sim.operator.default-name", slot);
            String number = "";
            try {
                if (holds(android.Manifest.permission.READ_PHONE_STATE)) number = line1(slot);
            } catch (RemoteException | SecurityException e) {
                // stay unknown
            }
            final Bitmap icon = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            icon.eraseColor(Color.TRANSPARENT);
            return new SubscriptionInfo(slot + 1, "", slot, name, property("gsm.operator.alpha", slot),
                    SubscriptionManager.NAME_SOURCE_DEFAULT_SOURCE, Color.BLUE, number != null ? number : "",
                    SubscriptionManager.DATA_ROAMING_DISABLE, icon, mcc, mnc, property("gsm.sim.operator.iso-country", slot),
                    false, null, "");
        }

        // Android 10 show list only with READ_PHONE_STATE. without it empty
        private static List<SubscriptionInfo> list() {
            final ArrayList<SubscriptionInfo> out = new ArrayList<>();
            if (!holds(android.Manifest.permission.READ_PHONE_STATE)) return out;
            for (int i = 0; i < SLOTS; i++) {
                final SubscriptionInfo s = info(i);
                if (s != null) out.add(s);
            }
            return out;
        }

        @Override public List<SubscriptionInfo> getAllSubInfoList(String pkg) { return list(); }
        @Override public int getAllSubInfoCount(String pkg) { return list().size(); }
        @Override public List<SubscriptionInfo> getActiveSubscriptionInfoList(String pkg) { return list(); }
        @Override public List<SubscriptionInfo> getAvailableSubscriptionInfoList(String pkg) { return list(); }
        @Override public List<SubscriptionInfo> getAccessibleSubscriptionInfoList(String pkg) { return new ArrayList<>(); }
        @Override public List<SubscriptionInfo> getOpportunisticSubscriptions(String pkg) { return new ArrayList<>(); }
        @Override public int getActiveSubInfoCount(String pkg) { return list().size(); }
        @Override public int getActiveSubInfoCountMax() { return SLOTS; }

        @Override public SubscriptionInfo getActiveSubscriptionInfo(int subId, String pkg) {
            for (SubscriptionInfo s : list()) if (s.getSubscriptionId() == subId) return s;
            return null;
        }

        @Override public SubscriptionInfo getActiveSubscriptionInfoForSimSlotIndex(int slot, String pkg) {
            for (SubscriptionInfo s : list()) if (s.getSimSlotIndex() == slot) return s;
            return null;
        }

        @Override public int getSlotIndex(int subId) {
            if (subId == SubscriptionManager.DEFAULT_SUBSCRIPTION_ID) return defaultSlot();
            return subId >= 1 && subId <= SLOTS && active(subId - 1) ? subId - 1 : SubscriptionManager.INVALID_SIM_SLOT_INDEX;
        }

        @Override public int getPhoneId(int subId) { return getSlotIndex(subId); }

        @Override public int[] getSubId(int slot) { return active(slot) ? new int[] {slot + 1} : null; }

        @Override public int getDefaultSubId() {
            final int slot = defaultSlot();
            return slot >= 0 ? slot + 1 : SubscriptionManager.INVALID_SUBSCRIPTION_ID;
        }

        @Override public int getDefaultDataSubId() { return getDefaultSubId(); }
        @Override public int getDefaultVoiceSubId() { return getDefaultSubId(); }
        @Override public int getDefaultSmsSubId() { return getDefaultSubId(); }
        @Override public int getPreferredDataSubscriptionId() { return getDefaultSubId(); }

        @Override public int[] getActiveSubIdList(boolean visibleOnly) {
            int n = 0;
            for (int i = 0; i < SLOTS; i++) if (active(i)) n++;
            final int[] out = new int[n];
            for (int i = SLOTS - 1; i >= 0; i--) if (active(i)) out[--n] = i + 1;
            return out;
        }

        @Override public boolean isSubscriptionEnabled(int subId) { return isActiveSubId(subId, null); }

        @Override public int getEnabledSubscriptionId(int slot) {
            return active(slot) ? slot + 1 : SubscriptionManager.INVALID_SUBSCRIPTION_ID;
        }

        @Override public int getSimStateForSlotIndex(int slot) { return simState(slot); }

        @Override public boolean isActiveSubId(int subId, String pkg) {
            return subId >= 1 && subId <= SLOTS && active(subId - 1);
        }
    }

    // "telephony.registry"

    // events. KitKat listener has same first numbers, but its ServiceState has other format, so make it here
    static final class Registry extends ITelephonyRegistry.Default {
        private static final String NAME = "com.android.internal.telephony.ITelephonyRegistry";
        // what we pass on. signal strength, cell location and cell list are not translated
        private static final int EVENTS = PhoneStateListener.LISTEN_SERVICE_STATE | PhoneStateListener.LISTEN_CALL_STATE
                | PhoneStateListener.LISTEN_DATA_CONNECTION_STATE | PhoneStateListener.LISTEN_DATA_ACTIVITY;

        private final Binder mBinder = new Binder();
        private final ArrayMap<IBinder, Listener> mListeners = new ArrayMap<>();

        @Override public IBinder asBinder() { return mBinder; }

        @Override public void listen(String pkg, IPhoneStateListener callback, int events, boolean now) throws RemoteException {
            listenForSubscriber(SubscriptionManager.DEFAULT_SUBSCRIPTION_ID, pkg, callback, events, now);
        }

        @Override public void listenForSubscriber(int subId, String pkg, IPhoneStateListener callback, int events, boolean now)
                throws RemoteException {
            final Listener l;
            synchronized (mListeners) {
                Listener known = mListeners.get(callback.asBinder());
                if (known == null) {
                    if (events == PhoneStateListener.LISTEN_NONE) return;
                    known = new Listener(callback, slot(subId));
                    mListeners.put(callback.asBinder(), known);
                }
                if (events == PhoneStateListener.LISTEN_NONE) mListeners.remove(callback.asBinder());
                l = known;
            }
            if ((events & ~EVENTS) != 0 && KkServices.trace()) {
                KkServices.missing("phone events 0x" + Integer.toHexString(events & ~EVENTS));
            }
            final int wanted = events & EVENTS;
            if (wanted == 0 && events != PhoneStateListener.LISTEN_NONE) return;
            final IBinder remote = ServiceManager.getKitKatService(l.slot == 1 ? "telephony.registry2" : "telephony.registry");
            if (remote == null) return;
            try (KkCall c = new KkCall(remote, NAME, 1)) {
                c.s(pkg).binder(l).i(wanted).b(now).send();
            } catch (SecurityException e) {
                Log.w(KkServices.TAG, "phone events refused: " + e.getMessage());  // KitKat want READ_PHONE_STATE, Android 10 want less
            }
        }

        @Override public void addOnSubscriptionsChangedListener(String pkg, IOnSubscriptionsChangedListener callback)
                throws RemoteException {
            callback.onSubscriptionsChanged();  // Android 10 tell every new listener once. later SIM change is not reported
        }
    }

    // KitKat registry call this back (its IPhoneStateListener)
    private static final class Listener extends Binder {
        private final IPhoneStateListener mCallback;
        final int slot;

        Listener(IPhoneStateListener callback, int slot) {
            mCallback = callback;
            this.slot = slot;
        }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
            data.enforceInterface("com.android.internal.telephony.IPhoneStateListener");
            // questions below go to KitKat as this app, not as process that called
            final long token = Binder.clearCallingIdentity();
            try {
                switch (code) {
                    case 1:
                        mCallback.onServiceStateChanged(serviceState(slot));
                        break;
                    case 6: {
                        final int state = data.readInt();
                        final String number = data.readString();
                        mCallback.onCallStateChanged(state, holds(android.Manifest.permission.READ_CALL_LOG) ? number : "");
                        break;
                    }
                    case 7: {
                        final int state = data.readInt();
                        mCallback.onDataConnectionStateChanged(state, type(data.readInt()));
                        break;
                    }
                    case 8:
                        mCallback.onDataActivity(data.readInt());
                        break;
                }
            } finally {
                Binder.restoreCallingIdentity(token);
            }
            return true;
        }
    }
}
