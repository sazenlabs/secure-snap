package com.zeshan.securetarget;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** One known screen used to tell a real capture from a black or refused one. */
public abstract class TestScreen extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView clock;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            clock.setText(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()));
            handler.postDelayed(this, 1000);
        }
    };

    abstract boolean secure();

    abstract String title();

    abstract int background();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (secure()) {
            getWindow().setFlags(
                    WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE);
        }

        int pad = (int) (32 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(background());
        root.setPadding(pad, pad, pad, pad);

        TextView heading = new TextView(this);
        heading.setText(title());
        heading.setTextSize(30);
        heading.setTextColor(Color.WHITE);
        heading.setGravity(Gravity.CENTER);

        TextView detail = new TextView(this);
        detail.setText(secure() ? "FLAG_SECURE = ON" : "FLAG_SECURE = OFF");
        detail.setTextSize(20);
        detail.setTextColor(Color.WHITE);
        detail.setGravity(Gravity.CENTER);

        clock = new TextView(this);
        clock.setTextSize(22);
        clock.setTextColor(Color.WHITE);
        clock.setGravity(Gravity.CENTER);

        root.addView(heading);
        root.addView(detail, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(clock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }
}
