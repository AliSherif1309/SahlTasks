package com.aly.typography;

import com.sahl.tasks.CloudSyncManager;

public final class ArabicApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        ArabicFonts.install(this);
        CloudSyncManager.install(this);
    }
}
