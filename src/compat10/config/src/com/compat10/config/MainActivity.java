package com.compat10.config;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

// list of Android 10 apps. tap = page of that app
public class MainActivity extends Activity {
    private ListView mList;
    private TextView mEmpty;
    private RadioGroup mTheme;
    private Switch mLocation;

    // ConfigService keep setting for all Android 10 apps under this name
    private static final String ALL = "android";
    private static final int LIGHT = 1, DARK = 2;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        mList = new ListView(this);
        mEmpty = new TextView(this);
        mEmpty.setText(R.string.config_list_empty);
        mEmpty.setGravity(Gravity.CENTER);
        mEmpty.setTextAppearance(this, android.R.style.TextAppearance_Medium);
        final android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(mList);
        root.addView(mEmpty);
        mList.setEmptyView(mEmpty);
        final LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(theme());
        page.addView(root, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
    }

    // dark or light for all Android 10 apps (KkDark read it at app start). not set = light
    private View theme() {
        final int pad = (int) (16 * getResources().getDisplayMetrics().density);
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        final TextView title = new TextView(this);
        title.setText(R.string.config_theme_title);
        title.setTextAppearance(this, android.R.style.TextAppearance_Medium);
        box.addView(title);
        mTheme = new RadioGroup(this);
        mTheme.setOrientation(RadioGroup.HORIZONTAL);
        for (int text : new int[] {R.string.config_theme_light, R.string.config_theme_dark}) {
            final RadioButton b = new RadioButton(this);
            b.setText(text);
            b.setId(text == R.string.config_theme_dark ? DARK : LIGHT);
            b.setPadding(b.getPaddingLeft(), 0, pad * 2, 0);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Keeper.set(ALL, "dark", v.getId() == DARK ? Keeper.ALLOWED : Keeper.DENIED)) {
                        Toast.makeText(MainActivity.this, R.string.config_restart_note, Toast.LENGTH_SHORT).show();
                    } else {
                        showTheme();
                    }
                }
            });
            mTheme.addView(b);
        }
        box.addView(mTheme);
        location(box);
        final View line = new View(this);
        line.setBackgroundColor(0x40808080);
        box.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return box;
    }

    // our own location service for whole phone, KitKat apps too (router: NetworkLocation). not set = Google one
    private void location(LinearLayout box) {
        final int pad = (int) (8 * getResources().getDisplayMetrics().density);
        mLocation = new Switch(this);
        mLocation.setText(R.string.config_location_title);
        mLocation.setTextAppearance(this, android.R.style.TextAppearance_Medium);
        mLocation.setPadding(0, pad, 0, 0);
        box.addView(mLocation);
        final TextView summary = new TextView(this);
        summary.setText(R.string.config_location_summary);
        summary.setPadding(0, 0, 0, pad);
        box.addView(summary);
    }

    private void showLocation() {
        mLocation.setOnCheckedChangeListener(null);
        mLocation.setChecked(Keeper.get(ALL, "location") == Keeper.ALLOWED);
        mLocation.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (!Keeper.set(ALL, "location", checked ? Keeper.ALLOWED : Keeper.DENIED)) showLocation();
            }
        });
    }

    private void showTheme() {
        mTheme.check(Keeper.get(ALL, "dark") == Keeper.ALLOWED ? DARK : LIGHT);
    }

    @Override protected void onResume() {
        super.onResume();
        showTheme();
        showLocation();
        final PackageManager pm = getPackageManager();
        final List<ApplicationInfo> apps = new ArrayList<ApplicationInfo>();
        final List<String> names = Keeper.apps();
        if (names != null) {
            for (String name : names) {
                try {
                    apps.add(pm.getApplicationInfo(name, 0));
                } catch (PackageManager.NameNotFoundException ignored) {
                }
            }
        }
        Collections.sort(apps, new Comparator<ApplicationInfo>() {
            @Override public int compare(ApplicationInfo a, ApplicationInfo b) {
                return a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString());
            }
        });
        final float dp = getResources().getDisplayMetrics().density;
        mList.setAdapter(new ArrayAdapter<ApplicationInfo>(this, android.R.layout.simple_list_item_1, apps) {
            @Override public View getView(int position, View convert, ViewGroup parent) {
                final TextView row = (TextView) super.getView(position, convert, parent);
                final ApplicationInfo app = getItem(position);
                row.setText(app.loadLabel(pm));
                final android.graphics.drawable.Drawable icon = app.loadIcon(pm);
                icon.setBounds(0, 0, (int) (40 * dp), (int) (40 * dp));
                row.setCompoundDrawables(icon, null, null, null);
                row.setCompoundDrawablePadding((int) (16 * dp));
                return row;
            }
        });
        mList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> list, View view, int position, long id) {
                startActivity(new Intent(MainActivity.this, AppActivity.class)
                        .putExtra("package", apps.get(position).packageName));
            }
        });
    }
}
