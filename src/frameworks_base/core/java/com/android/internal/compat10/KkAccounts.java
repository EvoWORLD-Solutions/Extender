package com.android.internal.compat10;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.accounts.IAccountManager;
import android.accounts.IAccountManagerResponse;
import android.content.IntentSender;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.RemoteException;
import android.os.UserHandle;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/**
 * Android 10 IAccountManager on KitKat one. same accounts for both (Google account of KitKat Google service)
 * KitKat authenticator make the token. reply to IAccountManagerResponse has same number and format on both sides,
 * so app's own response object goes to KitKat as it is
 * KitKat has no "visibility" (Android 8). app that can read accounts see all of them, so answer that
 * can not do on KitKat: rename, session, copy to other user, account change listener (app still get
 * LOGIN_ACCOUNTS_CHANGED broadcast from KitKat)
 * @hide
 */
final class KkAccounts extends IAccountManager.Default {
    private static final String DESCRIPTOR = "android.accounts.IAccountManager";
    private static final int ERROR_UNSUPPORTED = AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION;

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkAccounts(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    private static IBinder b(IAccountManagerResponse r) { return r != null ? r.asBinder() : null; }

    private static Account[] accounts(KkCall c) throws RemoteException {
        final Account[] a = c.send().reply.createTypedArray(Account.CREATOR);
        return a != null ? a : new Account[0];
    }

    // reading
    @Override public String getPassword(Account account) throws RemoteException {
        try (KkCall c = call(1)) { return c.opt(account).sendString(); }
    }

    @Override public String getUserData(Account account, String key) throws RemoteException {
        try (KkCall c = call(2)) { return c.opt(account).s(key).sendString(); }
    }

    @Override public AuthenticatorDescription[] getAuthenticatorTypes(int userId) throws RemoteException {
        try (KkCall c = call(3)) { return c.send().reply.createTypedArray(AuthenticatorDescription.CREATOR); }
    }

    @Override public Account[] getAccounts(String type, String opPackageName) throws RemoteException {
        try (KkCall c = call(4)) { return accounts(c.s(type)); }
    }

    @Override public Account[] getAccountsForPackage(String pkg, int uid, String opPackageName) throws RemoteException {
        try (KkCall c = call(5)) {
            return accounts(c.s(pkg).i(uid));
        } catch (SecurityException e) {
            return getAccounts(null, opPackageName);  // KitKat allow this only for system (INTERACT_ACROSS_USERS)
        }
    }

    @Override public Account[] getAccountsByTypeForPackage(String type, String pkg, String opPackageName) throws RemoteException {
        // KitKat allow per-package question only for system (INTERACT_ACROSS_USERS). Android 10 allow authenticator to ask it for
        // other app (microG account provider ask for YouTube). KitKat hide no account per package, so plain list is the answer
        try (KkCall c = call(6)) {
            return accounts(c.s(type).s(pkg));
        } catch (SecurityException e) {
            return getAccounts(type, opPackageName);
        }
    }

    @Override public Account[] getAccountsAsUser(String type, int userId, String opPackageName) throws RemoteException {
        try (KkCall c = call(7)) { return accounts(c.s(type).i(userId)); }
    }

    @Override public void hasFeatures(IAccountManagerResponse response, Account account, String[] features, String op)
            throws RemoteException {
        try (KkCall c = call(8)) {
            c.binder(b(response)).opt(account);
            c.data.writeStringArray(features);
            c.send();
        }
    }

    @Override public void getAccountsByFeatures(IAccountManagerResponse response, String type, String[] features, String op)
            throws RemoteException {
        try (KkCall c = call(9)) {
            c.binder(b(response)).s(type);
            c.data.writeStringArray(features);
            c.send();
        }
    }

    // Android 8. made from getAccountsByFeatures: one account = answer, none = empty answer, several = first one
    @Override public void getAccountByTypeAndFeatures(final IAccountManagerResponse response, String type, String[] features,
            String op) throws RemoteException {
        getAccountsByFeatures(new IAccountManagerResponse.Stub() {
            @Override public void onResult(Bundle value) throws RemoteException {
                final Parcelable[] found = value != null ? value.getParcelableArray(AccountManager.KEY_ACCOUNTS) : null;
                final Bundle answer = new Bundle();
                if (found != null && found.length > 0 && found[0] instanceof Account) {
                    answer.putString(AccountManager.KEY_ACCOUNT_NAME, ((Account) found[0]).name);
                    answer.putString(AccountManager.KEY_ACCOUNT_TYPE, ((Account) found[0]).type);
                }
                response.onResult(answer);
            }

            @Override public void onError(int code, String message) throws RemoteException {
                response.onError(code, message);
            }
        }, type, features, op);
    }

    // change. KitKat check permission of caller itself
    @Override public boolean addAccountExplicitly(Account account, String password, Bundle extras) throws RemoteException {
        try (KkCall c = call(10)) { return c.opt(account).s(password).opt(extras).sendBool(); }
    }

    @Override public boolean addAccountExplicitlyWithVisibility(Account account, String password, Bundle extras, Map visibility)
            throws RemoteException {
        return addAccountExplicitly(account, password, extras);
    }

    @Override public void removeAccount(IAccountManagerResponse response, Account account, boolean expectActivityLaunch)
            throws RemoteException {
        try (KkCall c = call(11)) { c.binder(b(response)).opt(account).send(); }
    }

    @Override public void removeAccountAsUser(IAccountManagerResponse response, Account account, boolean expectActivityLaunch,
            int userId) throws RemoteException {
        removeAccount(response, account, expectActivityLaunch);
    }

    @Override public void invalidateAuthToken(String type, String token) throws RemoteException {
        try (KkCall c = call(12)) { c.s(type).s(token).send(); }
    }

    @Override public String peekAuthToken(Account account, String tokenType) throws RemoteException {
        try (KkCall c = call(13)) { return c.opt(account).s(tokenType).sendString(); }
    }

    @Override public void setAuthToken(Account account, String tokenType, String token) throws RemoteException {
        try (KkCall c = call(14)) { c.opt(account).s(tokenType).s(token).send(); }
    }

    @Override public void setPassword(Account account, String password) throws RemoteException {
        try (KkCall c = call(15)) { c.opt(account).s(password).send(); }
    }

    @Override public void clearPassword(Account account) throws RemoteException {
        try (KkCall c = call(16)) { c.opt(account).send(); }
    }

    @Override public void setUserData(Account account, String key, String value) throws RemoteException {
        try (KkCall c = call(17)) { c.opt(account).s(key).s(value).send(); }
    }

    @Override public void updateAppPermission(Account account, String tokenType, int uid, boolean value) throws RemoteException {
        try (KkCall c = call(18)) { c.opt(account).s(tokenType).i(uid).b(value).send(); }
    }

    // by authenticator (KitKat Google service for Google account). answer goes direct to app
    @Override public void getAuthToken(IAccountManagerResponse response, Account account, String tokenType, boolean notifyOnAuthFailure,
            boolean expectActivityLaunch, Bundle options) throws RemoteException {
        try (KkCall c = call(19)) {
            c.binder(b(response)).opt(account).s(tokenType).b(notifyOnAuthFailure).b(expectActivityLaunch).opt(options).send();
        }
    }

    @Override public void addAccount(IAccountManagerResponse response, String type, String tokenType, String[] features,
            boolean expectActivityLaunch, Bundle options) throws RemoteException {
        try (KkCall c = call(20)) {
            c.binder(b(response)).s(type).s(tokenType);
            c.data.writeStringArray(features);
            c.b(expectActivityLaunch).opt(options).send();
        }
    }

    @Override public void addAccountAsUser(IAccountManagerResponse response, String type, String tokenType, String[] features,
            boolean expectActivityLaunch, Bundle options, int userId) throws RemoteException {
        addAccount(response, type, tokenType, features, expectActivityLaunch, options);
    }

    @Override public void updateCredentials(IAccountManagerResponse response, Account account, String tokenType,
            boolean expectActivityLaunch, Bundle options) throws RemoteException {
        try (KkCall c = call(21)) { c.binder(b(response)).opt(account).s(tokenType).b(expectActivityLaunch).opt(options).send(); }
    }

    @Override public void editProperties(IAccountManagerResponse response, String type, boolean expectActivityLaunch)
            throws RemoteException {
        try (KkCall c = call(22)) { c.binder(b(response)).s(type).b(expectActivityLaunch).send(); }
    }

    @Override public void confirmCredentialsAsUser(IAccountManagerResponse response, Account account, Bundle options,
            boolean expectActivityLaunch, int userId) throws RemoteException {
        try (KkCall c = call(23)) { c.binder(b(response)).opt(account).opt(options).b(expectActivityLaunch).i(userId).send(); }
    }

    @Override public void getAuthTokenLabel(IAccountManagerResponse response, String type, String tokenType) throws RemoteException {
        try (KkCall c = call(24)) { c.binder(b(response)).s(type).s(tokenType).send(); }
    }

    @Override public Account[] getSharedAccountsAsUser(int userId) throws RemoteException {
        try (KkCall c = call(26)) { return accounts(c.i(userId)); }
    }

    @Override public boolean removeSharedAccountAsUser(Account account, int userId) throws RemoteException {
        try (KkCall c = call(27)) { return c.opt(account).i(userId).sendBool(); }
    }

    // newer than KitKat
    private boolean known(Account account) {
        if (account == null) return false;
        try {
            for (Account a : getAccounts(account.type, null)) if (a.equals(account)) return true;
        } catch (RemoteException | SecurityException e) {
            Log.w(KkServices.TAG, "accounts: " + e);
        }
        return false;
    }

    @Override public Map getAccountsAndVisibilityForPackage(String pkg, String type) throws RemoteException {
        final Map<Account, Integer> m = new HashMap<>();
        for (Account a : getAccounts(type, null)) m.put(a, AccountManager.VISIBILITY_VISIBLE);
        return m;
    }

    @Override public Map getPackagesAndVisibilityForAccount(Account account) { return new HashMap<String, Integer>(); }

    @Override public int getAccountVisibility(Account account, String pkg) {
        return known(account) ? AccountManager.VISIBILITY_VISIBLE : AccountManager.VISIBILITY_UNDEFINED;
    }

    @Override public boolean setAccountVisibility(Account account, String pkg, int visibility) { return false; }

    @Override public boolean hasAccountAccess(Account account, String pkg, UserHandle user) { return known(account); }

    @Override public boolean someUserHasAccount(Account account) { return known(account); }

    @Override public boolean accountAuthenticated(Account account) { return false; }

    @Override public boolean removeAccountExplicitly(Account account) { return false; }

    @Override public String getPreviousName(Account account) { return null; }

    @Override public IntentSender createRequestAccountAccessIntentSenderAsUser(Account account, String pkg, UserHandle user) {
        return null;
    }

    @Override public void isCredentialsUpdateSuggested(IAccountManagerResponse response, Account account, String statusToken)
            throws RemoteException {
        final Bundle answer = new Bundle();
        answer.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false);
        response.onResult(answer);
    }

    @Override public void renameAccount(IAccountManagerResponse response, Account account, String newName) throws RemoteException {
        response.onError(ERROR_UNSUPPORTED, "not on this phone");
    }

    @Override public void startAddAccountSession(IAccountManagerResponse response, String type, String tokenType, String[] features,
            boolean expectActivityLaunch, Bundle options) throws RemoteException {
        response.onError(ERROR_UNSUPPORTED, "not on this phone");
    }

    @Override public void startUpdateCredentialsSession(IAccountManagerResponse response, Account account, String tokenType,
            boolean expectActivityLaunch, Bundle options) throws RemoteException {
        response.onError(ERROR_UNSUPPORTED, "not on this phone");
    }

    @Override public void finishSessionAsUser(IAccountManagerResponse response, Bundle session, boolean expectActivityLaunch,
            Bundle appInfo, int userId) throws RemoteException {
        response.onError(ERROR_UNSUPPORTED, "not on this phone");
    }

    @Override public void copyAccountToUser(IAccountManagerResponse response, Account account, int from, int to)
            throws RemoteException {
        response.onError(ERROR_UNSUPPORTED, "not on this phone");
    }
}
