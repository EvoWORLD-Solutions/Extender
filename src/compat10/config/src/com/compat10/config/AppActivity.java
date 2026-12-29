package com.compat10.config;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.pm.ServiceInfo;
import android.widget.Button;
import java.io.File;
import android.widget.CompoundButton;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

// page of one Android 10 app: newer permissions (compat10.config keep them), and button to MediaTek manager for the others
public class AppActivity extends Activity {
    private static final int[] STATES = {Keeper.ALLOWED, Keeper.ASK, Keeper.DENIED};
    private String mPkg;
    private float mDp;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        mPkg = getIntent().getStringExtra("package");
        mDp = getResources().getDisplayMetrics().density;
        final PackageManager pm = getPackageManager();
        final PackageInfo info;
        try {
            info = pm.getPackageInfo(mPkg, PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES
                    | PackageManager.GET_DISABLED_COMPONENTS);
        } catch (Exception e) {
            finish();
            return;
        }
        setTitle(info.applicationInfo.loadLabel(pm));

        final LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(16), px(8), px(16), px(16));
        // H.264 on MediaTek decoder instead of VP9 on CPU. only app that KkVideo know
        if ("com.instagram.android".equals(mPkg)) toggle(page, "h264", R.string.config_video_h264, R.string.config_video_h264_summary);
        // other look. only app that has a skin (KkSkin)
        if ("com.zhiliaoapp.musically".equals(mPkg)) toggle(page, "skin", R.string.config_skin_musically, R.string.config_skin_musically_summary);
        if ("com.instagram.android".equals(mPkg)) toggle(page, "skin", R.string.config_skin_instagram, R.string.config_skin_instagram_summary);
        if ("com.kiwibrowser.browser".equals(mPkg)) toggle(page, "skin", R.string.config_skin_kiwi, R.string.config_skin_kiwi_summary);
        // only allow, not force. if app does not ask for see-through bar, nothing change (KkWindow)
        toggle(page, "statusbar", R.string.config_statusbar_clear, R.string.config_statusbar_clear_summary);
        page.addView(header(getString(R.string.config_section_permissions)));

        final Set<String> keys = new LinkedHashSet<String>();
        if (info.requestedPermissions != null) {
            for (String p : info.requestedPermissions) {
                final String key = Keeper.KEYS.get(p);
                if (key != null) keys.add(key);
            }
        }
        for (String key : keys) page.addView(row(key));

        final TextView note = new TextView(this);
        note.setText(R.string.config_perm_mtk_note);
        note.setPadding(0, px(16), 0, px(8));
        page.addView(note);
        final Button mtk = new Button(this);
        mtk.setText(R.string.config_open_mtk_manager);
        mtk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent("com.mediatek.security.EACH_PERMISSION_CONTROL").putExtra("pkgName", mPkg));
                } catch (RuntimeException e) {
                    startActivity(new Intent("com.mediatek.security.PERMISSION_CONTROL"));
                }
            }
        });
        page.addView(mtk);

        background(page);
        services(page, info);
        root(page);

        aot(page);

        final Button stop = new Button(this);
        stop.setText(R.string.config_force_stop);
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Keeper.stop(mPkg);
            }
        });
        final LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        gap.topMargin = px(24);
        page.addView(stop, gap);

        final ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        setContentView(scroll);
    }

    // "Optimize AOT": compile.sh on phone (root, beside zygote) look every 2 s for <package>.ask in files/aot, compile app
    // from what user really used (speed-profile), leave <package>.busy, then .done or .failed
    // <package>.state from compile.sh: bytes of speed-profile code. no file = never optimized
    private String current(File f) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            final long bytes = Long.parseLong(r.readLine().trim());
            return getString(R.string.config_aot_size, String.format(java.util.Locale.US, "%.1f", bytes / 1048576.0));
        } catch (Exception e) {
            return getString(R.string.config_aot_never);
        }
    }

    private void aot(LinearLayout page) {
        final File dir = new File(getFilesDir(), "aot");
        final Button button = new Button(this);
        button.setText(R.string.config_aot_button);
        final TextView state = new TextView(this);
        state.setPadding(px(8), px(4), px(8), 0);
        final Runnable show = new Runnable() {
            @Override public void run() {
                if (isFinishing()) return;
                final boolean busy = new File(dir, mPkg + ".ask").exists() || new File(dir, mPkg + ".busy").exists();
                if (busy) {
                    state.setText(R.string.config_aot_busy);
                } else {
                    final String now = current(new File(dir, mPkg + ".state"));
                    if (new File(dir, mPkg + ".done").exists()) state.setText(getString(R.string.config_aot_done) + "\n" + now);
                    else if (new File(dir, mPkg + ".failed").exists()) state.setText(getString(R.string.config_aot_failed) + "\n" + now);
                    else state.setText(now);
                }
                button.setEnabled(!busy);
                if (busy) state.postDelayed(this, 2000);
            }
        };
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dir.mkdirs();
                dir.setExecutable(true, false);
                for (String end : new String[] {".done", ".failed"}) new File(dir, mPkg + end).delete();
                try {
                    new java.io.FileOutputStream(new File(dir, mPkg + ".ask")).close();
                } catch (java.io.IOException e) {
                    state.setText(R.string.config_aot_failed);
                    return;
                }
                show.run();
            }
        });
        final LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        gap.topMargin = px(24);
        page.addView(button, gap);
        page.addView(state);
        show.run();
    }

    private void changed() {
        Toast.makeText(this, R.string.config_restart_note, Toast.LENGTH_LONG).show();
    }

    // switch with text line below. compat10.config keep it. not set = on
    private void toggle(LinearLayout page, final String key, int title, int text) {
        final Switch prefer = new Switch(this);
        prefer.setText(title);
        prefer.setTextAppearance(this, android.R.style.TextAppearance_Medium);
        prefer.setPadding(0, px(8), 0, 0);
        prefer.setChecked(Keeper.get(mPkg, key) != Keeper.DENIED);
        prefer.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (Keeper.set(mPkg, key, checked ? Keeper.ALLOWED : Keeper.DENIED)) {
                    changed();
                } else {  // old router: go back, do not come here again
                    b.setOnCheckedChangeListener(null);
                    b.setChecked(!checked);
                    b.setOnCheckedChangeListener(this);
                }
            }
        });
        page.addView(prefer);
        final TextView summary = new TextView(this);
        summary.setText(text);
        page.addView(summary);
    }

    private void background(LinearLayout page) {
        page.addView(header(getString(R.string.config_section_background)));
        final Switch allow = new Switch(this);
        allow.setText(R.string.config_background_allow);
        allow.setTextAppearance(this, android.R.style.TextAppearance_Medium);
        final TextView summary = new TextView(this);
        summary.setText(R.string.config_background_summary);
        final boolean on = Keeper.get(mPkg, "background") != Keeper.DENIED;
        allow.setChecked(on);
        summary.setVisibility(on ? View.GONE : View.VISIBLE);
        allow.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (!Keeper.set(mPkg, "background", checked ? Keeper.ALLOWED : Keeper.DENIED)) {
                    b.setChecked(!checked);
                    return;
                }
                summary.setVisibility(checked ? View.GONE : View.VISIBLE);
                changed();
            }
        });
        page.addView(allow);
        page.addView(summary);
    }

    private void services(LinearLayout page, PackageInfo info) {
        page.addView(header(getString(R.string.config_section_services)));
        if (info.services == null || info.services.length == 0) {
            final TextView none = new TextView(this);
            none.setText(R.string.config_services_empty);
            page.addView(none);
            return;
        }
        final Set<String> running = new HashSet<String>();
        final ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo r : am.getRunningServices(500)) {
            if (mPkg.equals(r.service.getPackageName())) running.add(r.service.getClassName());
        }
        final PackageManager pm = getPackageManager();
        for (final ServiceInfo s : info.services) {
            final Switch row = new Switch(this);
            final String cls = s.name;
            final int dot = cls.lastIndexOf('.');
            final boolean on = pm.getComponentEnabledSetting(new ComponentName(mPkg, cls))
                    != PackageManager.COMPONENT_ENABLED_STATE_DISABLED && s.enabled;
            row.setChecked(on);
            row.setText(serviceText(cls.substring(dot + 1), on, running.contains(cls)));
            row.setPadding(0, px(6), 0, px(6));
            final boolean isRunning = running.contains(cls);
            row.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                    if (!Keeper.setService(mPkg, cls, checked)) {
                        b.setChecked(!checked);
                        return;
                    }
                    row.setText(serviceText(cls.substring(dot + 1), checked, isRunning && checked));
                    changed();
                }
            });
            page.addView(row);
        }
    }

    private CharSequence serviceText(String name, boolean on, boolean running) {
        if (!on) return name + "\n" + getString(R.string.config_service_blocked);
        return running ? name + "\n" + getString(R.string.config_service_running) : name;
    }

    private void root(LinearLayout page) {
        page.addView(header(getString(R.string.config_section_root)));
        final RadioGroup group = new RadioGroup(this);
        final RadioButton su = new RadioButton(this), clean = new RadioButton(this);
        su.setText(R.string.config_root_su);
        clean.setText(R.string.config_root_clean);
        su.setId(1);
        clean.setId(2);
        group.addView(su);
        group.addView(clean);
        group.check(Keeper.get(mPkg, "root") == Keeper.ALLOWED ? 1 : 2);  // not set = clean, app see it so today
        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                if (Keeper.set(mPkg, "root", id == 1 ? Keeper.ALLOWED : Keeper.DENIED)) changed();
            }
        });
        page.addView(group);
        final TextView summary = new TextView(this);
        summary.setText(R.string.config_root_summary);
        page.addView(summary);
    }

    private int px(int dp) {
        return (int) (dp * mDp);
    }

    private TextView header(String text) {
        final TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(0xff33b5e5);
        t.setAllCaps(true);
        t.setPadding(0, px(8), 0, px(8));
        return t;
    }

    private String name(String prefix, String key) {
        final int id = getResources().getIdentifier(prefix + key, "string", getPackageName());
        return id != 0 ? getString(id) : key;
    }

    private String stateText(int state) {
        switch (state) {
            case Keeper.ALLOWED: return getString(R.string.config_perm_allowed);
            case Keeper.DENIED: return getString(R.string.config_perm_denied);
            default: return getString(R.string.config_perm_ask);
        }
    }

    private View row(final String key) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(10), 0, px(10));
        final TypedValue bg = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, bg, true);
        row.setBackgroundResource(bg.resourceId);
        final TextView title = new TextView(this);
        title.setText(name("perm_", key));
        title.setTextAppearance(this, android.R.style.TextAppearance_Medium);
        final TextView value = new TextView(this);
        value.setText(stateText(Keeper.get(mPkg, key)));
        row.addView(title);
        row.addView(value);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final int now = Keeper.get(mPkg, key);
                int checked = 1;
                for (int i = 0; i < STATES.length; i++) if (STATES[i] == now) checked = i;
                final CharSequence[] items = new CharSequence[STATES.length];
                for (int i = 0; i < STATES.length; i++) items[i] = stateText(STATES[i]);
                new AlertDialog.Builder(AppActivity.this).setTitle(name("perm_", key))
                        .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which) {
                                dialog.dismiss();
                                if (STATES[which] == now || !Keeper.set(mPkg, key, STATES[which])) return;
                                value.setText(stateText(STATES[which]));
                                Toast.makeText(AppActivity.this, R.string.config_restart_note, Toast.LENGTH_LONG).show();
                            }
                        }).show();
            }
        });
        return row;
    }
}
