package com.android.internal.compat10;

import android.app.ActivityThread;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectionInfo;
import android.net.ConnectivityManager;
import android.net.ConnectivityThread;
import android.net.IConnectivityManager;
import android.net.INetworkPolicyManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.NetworkRequest;
import android.net.ProxyInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcelable;
import android.os.Process;
import android.os.RemoteException;
import android.util.ArrayMap;
import android.util.Log;

import java.util.ArrayList;
import java.util.Map;

/**
 * KitKat know network type (Wi-Fi, mobile...), Android 10 know Network object with capabilities. so each connected type
 * is one Network here. KitKat has no change callback, make it from its connectivity broadcast
 * all traffic use KitKat default route. bind socket to Network does nothing
 * @hide
 */
final class KkConnectivity extends IConnectivityManager.Default {
    private static final String NAME = "android.net.IConnectivityManager";
    private static final int FIRST_NET_ID = 100;

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;
    private final ArrayList<Client> mClients = new ArrayList<>();
    private Handler mHandler;
    private boolean mListening;
    private int mNextRequest = 1;

    KkConnectivity(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, NAME, code); }

    // one network, and everything callback report about it
    private static final class State {
        Network network;
        NetworkCapabilities capabilities;
        LinkProperties link;
    }

    // one registered callback
    private static final class Client {
        NetworkRequest request;
        boolean isDefault;
        Messenger messenger;
        final ArrayMap<Network, State> known = new ArrayMap<>();
    }

    // questions

    private static Network network(NetworkInfo info) {
        return info != null && info.isConnected() && transport(info.getType()) >= 0
                ? new Network(FIRST_NET_ID + info.getType()) : null;
    }

    private static int type(Network n) { return n != null ? n.netId - FIRST_NET_ID : ConnectivityManager.TYPE_NONE; }

    private static int transport(int type) {
        switch (type) {
            case ConnectivityManager.TYPE_WIFI:
            case ConnectivityManager.TYPE_WIFI_P2P:
                return NetworkCapabilities.TRANSPORT_WIFI;
            case ConnectivityManager.TYPE_BLUETOOTH:
                return NetworkCapabilities.TRANSPORT_BLUETOOTH;
            case ConnectivityManager.TYPE_ETHERNET:
                return NetworkCapabilities.TRANSPORT_ETHERNET;
            case ConnectivityManager.TYPE_MOBILE:
            case ConnectivityManager.TYPE_MOBILE_MMS:
            case ConnectivityManager.TYPE_MOBILE_SUPL:
            case ConnectivityManager.TYPE_MOBILE_DUN:
            case ConnectivityManager.TYPE_MOBILE_HIPRI:
            case ConnectivityManager.TYPE_MOBILE_FOTA:
            case ConnectivityManager.TYPE_MOBILE_IMS:
            case ConnectivityManager.TYPE_MOBILE_CBS:
                return NetworkCapabilities.TRANSPORT_CELLULAR;
            default:
                return -1;
        }
    }

    private NetworkInfo active() throws RemoteException {
        try (KkCall c = call(4)) { return c.sendOpt(NetworkInfo.CREATOR); }
    }

    private NetworkInfo info(int type) throws RemoteException {
        if (type < 0) return null;
        try (KkCall c = call(6)) { return c.i(type).sendOpt(NetworkInfo.CREATOR); }
    }

    private NetworkInfo[] all() throws RemoteException {
        try (KkCall c = call(7)) {
            final NetworkInfo[] a = c.send().reply.createTypedArray(NetworkInfo.CREATOR);
            final ArrayList<NetworkInfo> known = new ArrayList<>();
            if (a != null) {
                for (NetworkInfo i : a) {  // MTK has own types, like 34
                    if (i != null && ConnectivityManager.isNetworkTypeValid(i.getType())) known.add(i);
                }
            }
            return known.toArray(new NetworkInfo[0]);
        }
    }

    @Override public NetworkInfo[] getAllNetworkInfo() throws RemoteException { return all(); }

    private LinkProperties link(int type) throws RemoteException {
        if (type < 0) return null;
        try (KkCall c = call(11)) { return c.i(type).sendOpt(LinkProperties.CREATOR); }
    }

    private NetworkCapabilities capabilities(NetworkInfo info) throws RemoteException {
        if (network(info) == null) return null;
        final int type = info.getType();
        final int transport = transport(type);
        final NetworkCapabilities nc = new NetworkCapabilities().addTransportType(transport)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_FOREGROUND)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        switch (type) {
            case ConnectivityManager.TYPE_MOBILE_MMS:
                nc.addCapability(NetworkCapabilities.NET_CAPABILITY_MMS);
                break;
            case ConnectivityManager.TYPE_MOBILE_SUPL:
                nc.addCapability(NetworkCapabilities.NET_CAPABILITY_SUPL);
                break;
            case ConnectivityManager.TYPE_MOBILE_IMS:
                nc.addCapability(NetworkCapabilities.NET_CAPABILITY_IMS);
                break;
            case ConnectivityManager.TYPE_WIFI_P2P:
                nc.addCapability(NetworkCapabilities.NET_CAPABILITY_WIFI_P2P);
                break;
            default:
                nc.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        }
        if (!info.isRoaming()) nc.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING);
        boolean metered = transport == NetworkCapabilities.TRANSPORT_CELLULAR;
        final NetworkInfo active = active();
        if (active != null && active.getType() == type) {
            try (KkCall c = call(14)) { metered = c.sendBool(); }
        }
        if (!metered) nc.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        return nc;
    }

    @Override public NetworkInfo getActiveNetworkInfo() throws RemoteException {
        try {
            final NetworkInfo info = active();
            if (KkServices.trace()) Log.i(KkServices.TAG, "active network for " + Thread.currentThread().getName() + ": " + info);
            return info;
        } catch (RemoteException | RuntimeException e) {
            Log.w(KkServices.TAG, "active network question failed", e);
            throw e;
        }
    }

    @Override public Network getActiveNetwork() throws RemoteException { return network(active()); }

    @Override public Network getActiveNetworkForUid(int uid, boolean ignoreBlocked) throws RemoteException {
        return getActiveNetwork();
    }

    @Override public NetworkInfo getNetworkInfoForUid(Network n, int uid, boolean ignoreBlocked)
            throws RemoteException {
        return info(type(n));
    }

    @Override public Network getNetworkForType(int type) throws RemoteException { return network(info(type)); }

    @Override public Network[] getAllNetworks() throws RemoteException {
        final ArrayList<Network> out = new ArrayList<>();
        for (NetworkInfo i : all()) {
            final Network n = network(i);
            if (n != null) out.add(n);
        }
        return out.toArray(new Network[0]);
    }

    @Override public NetworkCapabilities[] getDefaultNetworkCapabilitiesForUser(int user) throws RemoteException {
        final NetworkCapabilities nc = capabilities(active());
        return nc != null ? new NetworkCapabilities[] {nc} : new NetworkCapabilities[0];
    }

    @Override public LinkProperties getLinkPropertiesForType(int type) throws RemoteException { return link(type); }

    @Override public LinkProperties getLinkProperties(Network n) throws RemoteException { return link(type(n)); }

    @Override public NetworkCapabilities getNetworkCapabilities(Network n) throws RemoteException {
        return capabilities(info(type(n)));
    }

    @Override public boolean requestRouteToHostAddress(int type, byte[] address) throws RemoteException {
        try (KkCall c = call(20)) {
            c.i(type);
            c.data.writeByteArray(address);
            return c.s(ActivityThread.currentPackageName()).sendBool();
        }
    }

    @Override public ProxyInfo getGlobalProxy() throws RemoteException {
        try (KkCall c = call(37)) { return c.sendOpt(ProxyInfo.CREATOR); }
    }

    @Override public ProxyInfo getProxyForNetwork(Network n) throws RemoteException {
        try (KkCall c = call(39)) { return c.sendOpt(ProxyInfo.CREATOR); }
    }

    @Override public NetworkRequest getDefaultRequest() {
        return new NetworkRequest(new NetworkCapabilities()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET), ConnectivityManager.TYPE_NONE, 0,
                NetworkRequest.Type.REQUEST);
    }

    @Override public int getConnectionOwnerUid(ConnectionInfo info) { return Process.INVALID_UID; }

    // callbacks

    @Override public NetworkRequest requestNetwork(NetworkCapabilities need, Messenger messenger, int timeoutMs,
            IBinder binder, int legacyType) {
        // no capabilities = follow default network
        final Client c = add(need != null ? need : getDefaultRequest().networkCapabilities, messenger, legacyType,
                need == null ? NetworkRequest.Type.TRACK_DEFAULT : NetworkRequest.Type.REQUEST);
        if (timeoutMs > 0) {
            mHandler.postDelayed(() -> {
                synchronized (mClients) {
                    if (!c.known.isEmpty() || !mClients.remove(c)) return;
                }
                tell(c, ConnectivityManager.CALLBACK_UNAVAIL, null);
            }, timeoutMs);
        }
        return c.request;
    }

    @Override public NetworkRequest listenForNetwork(NetworkCapabilities need, Messenger messenger, IBinder binder) {
        return add(need, messenger, ConnectivityManager.TYPE_NONE, NetworkRequest.Type.LISTEN).request;
    }

    @Override public void releaseNetworkRequest(NetworkRequest request) {
        synchronized (mClients) {
            mClients.removeIf(c -> c.request.requestId == request.requestId);
        }
    }

    private Client add(NetworkCapabilities need, Messenger messenger, int legacyType, NetworkRequest.Type type) {
        final Client c = new Client();
        c.messenger = messenger;
        c.isDefault = type == NetworkRequest.Type.TRACK_DEFAULT;
        synchronized (mClients) {
            c.request = new NetworkRequest(new NetworkCapabilities(need), legacyType, mNextRequest++, type);
            mClients.add(c);
            if (mHandler == null) mHandler = new Handler(ConnectivityThread.getInstanceLooper());
        }
        // ConnectivityManager hold its lock until request is stored, so too early message wait there
        mHandler.post(this::update);
        return c;
    }

    private void listen() {
        if (mListening) return;
        final Context app = ActivityThread.currentApplication();
        if (app == null) {  // still in start
            mHandler.postDelayed(this::update, 200);
            return;
        }
        mListening = true;
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { update(); }
        }, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION), null, mHandler);
    }

    // connectivity thread only. compare KitKat networks with what each callback was told
    private void update() {
        final ArrayMap<Network, State> now = new ArrayMap<>();
        final Network active;
        try {
            listen();
            active = getActiveNetwork();
            for (NetworkInfo i : all()) {
                final State s = new State();
                s.network = network(i);
                if (s.network == null) continue;
                s.capabilities = capabilities(i);
                s.link = link(i.getType());
                if (s.link == null) s.link = new LinkProperties();
                now.put(s.network, s);
            }
        } catch (RemoteException | RuntimeException e) {
            Log.w(KkServices.TAG, "cannot read the network state", e);
            return;
        }
        final ArrayList<Client> clients;
        synchronized (mClients) {
            clients = new ArrayList<>(mClients);
        }
        for (Client c : clients) update(c, now, active);
    }

    private void update(Client c, ArrayMap<Network, State> now, Network active) {
        final ArrayMap<Network, State> match = new ArrayMap<>();
        for (Map.Entry<Network, State> e : now.entrySet()) {
            if (c.isDefault ? e.getKey().equals(active)
                    : c.request.networkCapabilities.satisfiedByNetworkCapabilities(e.getValue().capabilities)) {
                match.put(e.getKey(), e.getValue());
            }
        }
        if (c.request.type == NetworkRequest.Type.REQUEST && match.size() > 1) {  // only best one
            final State best = match.containsKey(active) ? match.get(active) : match.valueAt(0);
            match.clear();
            match.put(best.network, best);
        }
        final ArrayMap<Network, State> before;
        synchronized (mClients) {
            before = new ArrayMap<>(c.known);
            c.known.clear();
            c.known.putAll(match);
        }
        for (Map.Entry<Network, State> e : match.entrySet()) {
            final State old = before.remove(e.getKey());
            final State s = e.getValue();
            if (old == null) {
                tell(c, ConnectivityManager.CALLBACK_AVAILABLE, s);
            } else {
                if (!s.capabilities.equals(old.capabilities)) tell(c, ConnectivityManager.CALLBACK_CAP_CHANGED, s);
                if (!s.link.equals(old.link)) tell(c, ConnectivityManager.CALLBACK_IP_CHANGED, s);
            }
        }
        // request moved to other network. do not tell that first one is lost
        if (c.request.type != NetworkRequest.Type.LISTEN && !match.isEmpty()) return;
        for (State s : before.values()) tell(c, ConnectivityManager.CALLBACK_LOST, s);
    }

    private static void put(Bundle b, Parcelable p) { b.putParcelable(p.getClass().getSimpleName(), p); }

    private static void tell(Client c, int what, State s) {
        final Bundle b = new Bundle();
        put(b, c.request);
        if (s != null) {
            put(b, s.network);
            put(b, new NetworkCapabilities(s.capabilities));
            put(b, new LinkProperties(s.link));
        }
        final Message m = Message.obtain(null, what);
        m.setData(b);
        try {
            c.messenger.send(m);
        } catch (RemoteException e) {
            Log.w(KkServices.TAG, "network callback is gone", e);
        }
    }

    // KitKat data saver work per app in KitKat itself. no limit for Android 10 code
    static final class Policy extends INetworkPolicyManager.Default {
        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }

        @Override public int getRestrictBackgroundByCaller() {
            return ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED;
        }
    }
}
