package dev.zipagent.android;

import android.content.Context;
import android.app.Application;

public class ZipAgentApp extends Application {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        CrashReporter.install(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        CrashReporter.retryPending(this);
    }
}
