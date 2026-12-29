package com.compat10.hello;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class SecondActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        final TextView text = new TextView(this);
        text.setTextSize(18);
        text.setText("Message from the first screen: " + getIntent().getStringExtra("message"));
        final Button back = new Button(this);
        back.setText("Send an answer back");
        back.setOnClickListener(v -> {
            setResult(RESULT_OK, new Intent().putExtra("answer", "hello back"));
            finish();
        });
        root.addView(text);
        root.addView(back);
        setContentView(root);
    }
}
