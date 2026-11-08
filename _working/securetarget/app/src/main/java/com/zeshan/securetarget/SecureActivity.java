package com.zeshan.securetarget;

import android.graphics.Color;

/** The protected window a normal screenshot must never reveal. */
public class SecureActivity extends TestScreen {

    @Override
    boolean secure() {
        return true;
    }

    @Override
    String title() {
        return "SECURE TARGET";
    }

    @Override
    int background() {
        return Color.rgb(0x12, 0x6B, 0x2F);
    }
}
