package com.duovolume.fold.hook;

import android.os.SystemClock;
import android.os.SystemProperties;
import android.util.Log;

import com.duovolume.fold.core.BootGuard;

import java.io.File;

import io.github.libxposed.api.XposedModule;

/** 模块入口，只在 system_server 里运行。没有实现热更新，框架会拒绝免重启更新，升级一律靠软重启。 */
public final class ModuleEntry extends XposedModule {
    static final String TAG = "DuoVolume";

    private final File history = new File(BootGuard.HISTORY_FILE);
    private final File observers = new File(BootGuard.OBSERVERS_FILE);

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        long now = SystemClock.uptimeMillis();
        String loads = BootGuard.recordLoad(SystemProperties.get(BootGuard.LOADS_PROPERTY), now);
        String risk = loads == null ? "模块 10 分钟内已经加载过 2 次" : risk(now);
        if (risk != null) {
            log(Log.WARN, TAG, "为防止触发系统自救，这次不加载。" + risk);
            return;
        }
        // 写不进去会抛异常，由框架接住，这次同样不加载。
        SystemProperties.set(BootGuard.LOADS_PROPERTY, loads);
        VolumeController controller = new VolumeController(this);
        new SystemHooks(this, param.getClassLoader(), controller).hookServiceStart();
    }

    /** 从系统自己的记录里找不能加载的原因，可以加载时是 null。 */
    private String risk(long now) {
        int recentBoots = SystemProperties.getInt(BootGuard.COUNT_PROPERTY, 0);
        long windowStart = SystemProperties.getLong(BootGuard.START_PROPERTY, 0);
        long mitigationStart = SystemProperties.getLong(BootGuard.MITIGATION_START_PROPERTY, 0);
        if (BootGuard.tripped(recentBoots, windowStart, now)) {
            return "系统框架 10 分钟内已经启动过 " + recentBoots + " 次";
        }
        // 过期的进度等系统记完这次启动就清零了，功能钩子安装前会再查一次。
        return BootGuard.historyExpired(windowStart, mitigationStart, now) ? null : rescueHistory();
    }

    String rescueHistory() {
        return BootGuard.rescueHistory(history, observers);
    }
}
