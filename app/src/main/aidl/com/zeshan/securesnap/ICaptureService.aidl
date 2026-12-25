package com.zeshan.securesnap;

interface ICaptureService {
    void destroy() = 16777114;

    // Captures the whole display including secure (FLAG_SECURE) layers and returns
    // a pipe that carries one PNG. Throws IllegalStateException with a reason on failure.
    ParcelFileDescriptor capture() = 2;

    // Starts logcat as shell user and returns a pipe streaming matching lines.
    ParcelFileDescriptor watchLogcat(String grepPattern) = 3;

    // Returns true if the currently focused window has FLAG_SECURE set.
    boolean isTopWindowSecure() = 4;

    // Kills the logcat process started by watchLogcat, which ends its pipe.
    void stopLogcat() = 5;

    // The same check as isTopWindowSecure, as "secure=<bool> ..." with the facts behind the answer.
    // A second line lists the visible windows, for the log.
    String inspectScreen() = 6;

    // How the last capture went: path used, time, size and how much of it is black.
    String lastCaptureInfo() = 7;

    // Phone facts for the report the user can share.
    String deviceDetails() = 8;

    // What the phone itself logged about screenshots since a time (epoch ms). Only known harmless
    // words are kept; everything else in a message is replaced by "_".
    String screenshotLog(long sinceMillis) = 9;

    // Ends the Shizuku service, and this helper with it. False when no Shizuku service was found.
    boolean stopShizuku() = 10;
}
