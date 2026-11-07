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
}
