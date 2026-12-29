package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.Application;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.util.Log;
import android.util.SparseBooleanArray;

import com.android.internal.R;

import org.xmlpull.v1.XmlPullParser;

import java.util.Arrays;
import java.util.List;

// window animation check
// KitKat WindowManager load app animation by itself. if new tag is inside, it fail in middle of frame. so change it here first
final class KkAnimations {
    private static final List<String> TAGS = Arrays.asList("set", "alpha", "scale", "rotate", "translate",
            "linearInterpolator", "accelerateInterpolator", "decelerateInterpolator", "accelerateDecelerateInterpolator",
            "cycleInterpolator", "anticipateInterpolator", "overshootInterpolator", "anticipateOvershootInterpolator",
            "bounceInterpolator");
    private static final SparseBooleanArray sKnown = new SparseBooleanArray();

    // 0 = KitKat can not play this
    static int animation(int id) {
        return id == 0 || usable(resources(), id, 0) ? id : 0;
    }

    // same check for style. when bad, use KitKat default activity animation
    static int style(int id) {
        final Resources r = resources();
        if (r == null) return 0;
        synchronized (sKnown) {
            final int index = sKnown.indexOfKey(id);
            if (index >= 0) return sKnown.valueAt(index) ? id : 0x01030001;
        }
        boolean ok = true;
        try {
            final Resources.Theme theme = r.newTheme();
            final TypedArray a = theme.obtainStyledAttributes(id, R.styleable.WindowAnimation);
            for (int i = 0; i < a.length() && ok; i++) {
                final int anim = a.getResourceId(i, 0);
                if (anim != 0) ok = usable(r, anim, 0);
            }
            a.recycle();
        } catch (RuntimeException e) {
            ok = false;
        }
        synchronized (sKnown) {
            sKnown.put(id, ok);
        }
        return ok ? id : 0x01030001;
    }

    private static Resources resources() {
        final Application app = ActivityThread.currentApplication();
        return app != null ? app.getResources() : null;
    }

    private static boolean onKitKat(int id) {
        final int entry = id & 0xffff;
        switch ((id >> 16) & 0xff) {
            case 0x0a: return entry <= 0x0d;  // anim
            case 0x0c: return entry <= 0x0a;  // interpolator
            case 0x0e: return entry <= 0x02;  // integer, 3 default duration
            default: return false;
        }
    }

    // check number too. TikTok remove attribute name
    private static boolean interpolator(XmlResourceParser p, int i) {
        return p.getAttributeNameResource(i) == android.R.attr.interpolator || "interpolator".equals(p.getAttributeName(i));
    }

    private static boolean usable(Resources r, int id, int depth) {
        if ((id >>> 24) == 1) return onKitKat(id);
        if (r == null || depth > 4) return false;
        try (XmlResourceParser p = r.getXml(id)) {
            for (int e = p.getEventType(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (e != XmlPullParser.START_TAG) continue;
                if (!TAGS.contains(p.getName())) return false;
                for (int i = 0; i < p.getAttributeCount(); i++) {
                    final String text = p.getAttributeValue(i);
                    if (text != null && text.startsWith("?")) return false;  // theme value, KitKat can not read
                    final int ref = p.getAttributeResourceValue(i, 0);
                    if (ref == 0) continue;
                    if ((ref >>> 24) == 1 ? !onKitKat(ref)
                            : interpolator(p, i) && !usable(r, ref, depth + 1)) return false;
                }
            }
            return true;
        } catch (Exception e) {
            Log.w("compat10", "animation " + Integer.toHexString(id) + " not checked: " + e);
            return false;
        }
    }
}
