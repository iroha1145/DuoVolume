package com.duovolume.fold.app;

import android.app.Application;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.duovolume.fold.core.Config;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/** 持有与框架的连接。框架在应用启动后主动把服务交过来，没有激活模块时永远不会来。 */
public final class App extends Application implements XposedServiceHelper.OnServiceListener {
    private static final String TAG = "DuoVolume";

    private final Handler main = new Handler(Looper.getMainLooper());
    private XposedService service;
    private SharedPreferences prefs;
    private Runnable onConnectionChanged;

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    /** 以下三个方法只在主线程调用。 */
    XposedService service() {
        return service;
    }

    SharedPreferences prefs() {
        return prefs;
    }

    void setOnConnectionChanged(Runnable listener) {
        onConnectionChanged = listener;
    }

    @Override
    public void onServiceBind(XposedService bound) {
        SharedPreferences remote;
        try {
            remote = bound.getRemotePreferences(Config.GROUP);
        } catch (RuntimeException e) {
            Log.e(TAG, "读取框架配置失败", e);
            return;
        }
        publish(bound, remote);
    }

    @Override
    public void onServiceDied(XposedService dead) {
        publish(null, null);
    }

    private void publish(XposedService newService, SharedPreferences newPrefs) {
        main.post(() -> {
            service = newService;
            prefs = newPrefs;
            if (onConnectionChanged != null) onConnectionChanged.run();
        });
    }
}
