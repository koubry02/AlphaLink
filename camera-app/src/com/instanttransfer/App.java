package com.instanttransfer;

import android.app.Application;

/** Installs the crash guard before any screen or receiver runs. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Guard.install(getFilesDir(), true);
    }
}
