package com.zeshan.securesnap;

interface IHelperDaemon {
    // Starts a helper process of this kind; it reports to the app's provider with the same id.
    oneway void launch(String kind, String id) = 1;

    // Ends the helper. The process ends inside this call, so it always fails with a dead object.
    void stop() = 2;
}
