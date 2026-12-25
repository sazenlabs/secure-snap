package com.zeshan.securesnap;

interface IRecorderService {
    void destroy() = 16777114;

    // Records the screen into the given read-write file. Returns quickly; throws IllegalStateException
    // with "code: reason" when it cannot start.
    void start(in ParcelFileDescriptor output, int fps, int maxSeconds) = 2;

    // Asks the recording to finish and returns at once.
    void stop() = 3;

    // "phase|elapsedMs|frames|fps|reason|lowestMemoryMb|detail"
    // phase is idle, recording, finishing, done or failed.
    String status() = 4;
}
