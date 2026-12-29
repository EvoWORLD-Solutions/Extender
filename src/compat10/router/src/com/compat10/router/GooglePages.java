package com.compat10.router;

import android.net.Uri;
import android.os.Handler;
import android.os.Message;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

import java.io.InputStreamReader;
import java.io.Reader;

// Google sign-in page need newer browser than KitKat WebView. it show, but nothing react. Google's page without JavaScript
// work, and give login in same cookie (oauth_token). sign-in window look for it after every page
// but JavaScript must stay on. without it Google send login to page "rejected"
// do not use other class of module here, see GoogleLogin
public final class GooglePages implements Handler.Callback {
    private static final String TAG = "compat10router", HOST = "https://accounts.google.com/";
    // KitKat window (also for changed password, with Email), then the two of GMS for new account
    private static final String[] BROKEN = {HOST + "o/android/auth?", HOST + "embedded/setup/v2/android?", HOST + "embedded/setup/android?"};
    private static final String THEN = "https%3A%2F%2Faccounts.google.com%2Fo%2Foauth2%2Fprogrammatic_auth%3Fclient_id%3D"
            + "1070009224336-sdh77n7uot3oc99ais00jmuft6sk2fg9.apps.googleusercontent.com%26scope%3Dhttps%3A%2F%2Fwww.google.com"
            + "%2Faccounts%2FOAuthLogin%26access_type%3Doffline%26set_oauth_token_cookie%3Dtrue";
    private static final String SIMPLE = HOST + "ServiceLogin?nojavascript=1&passive=1209600&continue=" + THEN + "&followup=" + THEN;
    private static final int LOOK_MS = 250, LOOKS = 60;

    // Message.obj: {WebView, address, object of window or null}. true = address was replaced
    @Override public boolean handleMessage(Message m) {
        final Object[] ask = (Object[]) m.obj;
        final String url = (String) ask[1];
        boolean broken = false;
        for (String b : BROKEN) broken |= url.startsWith(b);
        if (!broken) return false;
        final String email = Uri.parse(url).getQueryParameter("Email");
        ask[1] = email == null ? SIMPLE : SIMPLE + "&Email=" + Uri.encode(email);
        Log.i(TAG, "Google sign-in: page without JavaScript");
        if (ask[0].getClass().getName().startsWith("com.google.android.gsf.login.")) help((WebView) ask[0]);
        if (ask[2] != null) show((WebView) ask[0], ask[2], LOOKS);
        return true;
    }

    // GMS hide the page until page say ready, but simple page never say it. so we say it when page is loaded, or after
    // 15 s in any case, else slow connection end in GMS time-out. KitKat window need no call
    private static void show(final WebView view, final Object window, final int looks) {
        view.postDelayed(new Runnable() {
            @Override public void run() {
                if (looks > 0 && (looks == LOOKS || view.getProgress() < 100)) {
                    show(view, window, looks - 1);
                    return;
                }
                try {
                    window.getClass().getMethod("showView").invoke(window);
                } catch (NoSuchMethodException e) {
                    // this window show its page at once
                } catch (Exception e) {
                    Log.w(TAG, "Google sign-in: page not shown", e);
                }
            }
        }, LOOK_MS);
    }

    // for KitKat window: add what its WebView does not have to every page, write page error to log
    static void help(WebView view) {
        final StringBuilder text = new StringBuilder();
        try {
            final Reader in = new InputStreamReader(GooglePages.class.getClassLoader().getResourceAsStream("assets/web44.js"), "UTF-8");
            try {
                final char[] part = new char[4096];
                for (int n; (n = in.read(part)) > 0; ) text.append(part, 0, n);
            } finally {
                in.close();
            }
        } catch (Exception e) {
            Log.w(TAG, "Google sign-in: page help not found", e);
        }
        view.setWebChromeClient(new Client(text.toString()));
    }

    // KitKat WebView can not run script before page's own. so while page load, ask every 50 ms if our part is there
    // it come after first scripts, but before the ones Google load later. those are the ones that need it
    private static final class Client extends WebChromeClient implements ValueCallback<String> {
        private static final int LOOK_MS = 50;
        private final String mHelp;
        private WebView mView;
        private boolean mLooking;

        Client(String help) {
            mHelp = help;
        }

        @Override public void onProgressChanged(WebView view, int progress) {
            mView = view;
            if (mLooking) return;
            mLooking = true;
            look();
        }

        private void look() {
            mView.evaluateJavascript("window.kkUrl?1:0", this);
            if (mView.getProgress() >= 100) {
                mLooking = false;
                return;
            }
            mView.postDelayed(new Runnable() {
                @Override public void run() {
                    look();
                }
            }, LOOK_MS);
        }

        @Override public void onReceiveValue(String has) {
            if (!"1".equals(has)) mView.evaluateJavascript(mHelp, null);
        }

        // KitKat client throw this message away. never log address parameter or anything with @
        @Override public boolean onConsoleMessage(ConsoleMessage m) {
            if (m.messageLevel() != ConsoleMessage.MessageLevel.ERROR) return true;
            final String from = String.valueOf(m.sourceId()).replaceAll("[?#].*", ""), text = String.valueOf(m.message()).replaceAll("[?#]\\S*", "?..");
            Log.w(TAG, "Google sign-in: script error, line " + m.lineNumber() + " of " + from + ": "
                    + (text.indexOf('@') >= 0 ? "(hidden)" : text.substring(0, Math.min(1500, text.length()))));
            return true;
        }
    }
}
