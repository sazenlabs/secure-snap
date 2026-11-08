package com.zeshan.securetarget;

import android.graphics.Color;

/** Control window without FLAG_SECURE, to prove normal capture still works. */
public class ControlActivity extends TestScreen {

    @Override
    boolean secure() {
        return false;
    }

    @Override
    String title() {
        return "CONTROL TARGET";
    }

    @Override
    int background() {
        return Color.rgb(0x12, 0x3E, 0x6B);
    }
}
