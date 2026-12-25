package com.zeshan.securesnap;

interface IHelperDaemon {
    // Starts a helper process of this kind; it reports to the app's provider with the same id.
    oneway void launch(String kind, String id) = 1;
}
