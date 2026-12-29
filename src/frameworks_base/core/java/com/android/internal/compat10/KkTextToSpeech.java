package com.android.internal.compat10;

import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.speech.tts.ITextToSpeechCallback;
import android.speech.tts.ITextToSpeechService;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;

// speech engine that run on KitKat: other call order, no voices (we make one for each language)
public final class KkTextToSpeech extends ITextToSpeechService.Stub {
    private static final String CALLBACK = "android.speech.tts.ITextToSpeechCallback";
    private final IBinder mKk;
    private List<Voice> mVoices;

    private KkTextToSpeech(IBinder kk) {
        mKk = kk;
    }

    // called when app connect to speech engine, it can run on either side
    public static ITextToSpeechService of(IBinder service) {
        return service == null || KkBinders.isAndroid10(service) ? ITextToSpeechService.Stub.asInterface(service)
                : new KkTextToSpeech(service);
    }

    private KkCall call(int code) {
        return new KkCall(mKk, "android.speech.tts.ITextToSpeechService", code);
    }

    private static Bundle params(Bundle params, String utteranceId) {
        final Bundle b = params != null ? new Bundle(params) : new Bundle();
        if (utteranceId != null) b.putString("utteranceId", utteranceId);
        return b;
    }

    private static String text(CharSequence text) {
        return text != null ? text.toString() : null;
    }

    @Override public int speak(IBinder caller, CharSequence text, int queueMode, Bundle params, String id)
            throws RemoteException {
        try (KkCall c = call(1)) { return c.binder(caller).s(text(text)).i(queueMode).opt(params(params, id)).sendInt(); }
    }

    @Override public int synthesizeToFileDescriptor(IBinder caller, CharSequence text, ParcelFileDescriptor file,
            Bundle params, String id) throws RemoteException {
        try (KkCall c = call(2)) { return c.binder(caller).s(text(text)).opt(file).opt(params(params, id)).sendInt(); }
    }

    @Override public int playAudio(IBinder caller, Uri uri, int queueMode, Bundle params, String id)
            throws RemoteException {
        try (KkCall c = call(3)) { return c.binder(caller).opt(uri).i(queueMode).opt(params(params, id)).sendInt(); }
    }

    @Override public int playSilence(IBinder caller, long duration, int queueMode, String id) throws RemoteException {
        try (KkCall c = call(4)) {
            c.binder(caller).data.writeLong(duration);
            return c.i(queueMode).opt(params(null, id)).sendInt();
        }
    }

    @Override public boolean isSpeaking() throws RemoteException {
        try (KkCall c = call(5)) { return c.sendBool(); }
    }

    @Override public int stop(IBinder caller) throws RemoteException {
        try (KkCall c = call(6)) { return c.binder(caller).sendInt(); }
    }

    @Override public String[] getLanguage() throws RemoteException {
        try (KkCall c = call(7)) { return c.send().reply.createStringArray(); }
    }

    @Override public String[] getClientDefaultLanguage() throws RemoteException {
        try (KkCall c = call(8)) { return c.send().reply.createStringArray(); }
    }

    @Override public int isLanguageAvailable(String lang, String country, String variant) throws RemoteException {
        try (KkCall c = call(9)) { return c.s(lang).s(country).s(variant).sendInt(); }
    }

    @Override public String[] getFeaturesForLanguage(String lang, String country, String variant)
            throws RemoteException {
        try (KkCall c = call(10)) { return c.s(lang).s(country).s(variant).send().reply.createStringArray(); }
    }

    @Override public int loadLanguage(IBinder caller, String lang, String country, String variant)
            throws RemoteException {
        try (KkCall c = call(11)) { return c.binder(caller).s(lang).s(country).s(variant).sendInt(); }
    }

    @Override public void setCallback(IBinder caller, ITextToSpeechCallback cb) throws RemoteException {
        try (KkCall c = call(12)) { c.binder(caller).binder(cb != null ? new Callback(cb) : null).send(); }
    }

    @Override public synchronized List<Voice> getVoices() throws RemoteException {
        if (mVoices == null) {
            final List<Voice> voices = new ArrayList<>();
            final HashSet<String> seen = new HashSet<>();
            for (Locale l : Locale.getAvailableLocales()) {
                if (l.getCountry().isEmpty() || !l.getVariant().isEmpty() || !l.getScript().isEmpty()) continue;
                final Locale locale = new Locale(l.getLanguage(), l.getCountry());
                if (!seen.add(locale.toString())) continue;
                try {
                    if (isLanguageAvailable(locale.getISO3Language(), locale.getISO3Country(), "")
                            < TextToSpeech.LANG_COUNTRY_AVAILABLE) continue;
                } catch (MissingResourceException e) {
                    continue;
                }
                voices.add(voice(locale));
            }
            mVoices = voices;
        }
        return mVoices;
    }

    private static Voice voice(Locale locale) {
        return new Voice(locale.toLanguageTag(), locale, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false,
                new HashSet<String>());
    }

    @Override public int loadVoice(IBinder caller, String name) throws RemoteException {
        final Locale l = Locale.forLanguageTag(name);
        try {
            return loadLanguage(caller, l.getISO3Language(), l.getISO3Country(), "") >= 0
                    ? TextToSpeech.SUCCESS : TextToSpeech.ERROR;
        } catch (MissingResourceException e) {
            return TextToSpeech.ERROR;
        }
    }

    @Override public String getDefaultVoiceNameFor(String lang, String country, String variant) throws RemoteException {
        if (isLanguageAvailable(lang, country, variant) < TextToSpeech.LANG_AVAILABLE) return null;
        String any = null;
        for (Voice v : getVoices()) {
            final Locale l = v.getLocale();
            if (!l.getISO3Language().equals(lang)) continue;
            if (l.getISO3Country().equals(country)) return v.getName();
            if (any == null) any = v.getName();
        }
        return any;
    }

    // KitKat engine call this back
    private static final class Callback extends Binder {
        private final ITextToSpeechCallback mCallback;

        Callback(ITextToSpeechCallback callback) {
            mCallback = callback;
            attachInterface(null, CALLBACK);
        }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code < 1 || code > 3) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(CALLBACK);
            final String id = data.readString();
            if (code == 1) mCallback.onStart(id);
            else if (code == 2) mCallback.onSuccess(id);
            else mCallback.onError(id, TextToSpeech.ERROR);
            return true;
        }
    }
}
