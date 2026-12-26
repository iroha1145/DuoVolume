package com.duovolume.fold.core;

/** 一次判定的结果。拿不准的情况一律不换，也就是恢复出厂方向。 */
public record Decision(boolean swap, Reason reason) {
    public enum Reason {
        /** 按判定表得出。 */
        TABLE,
        /** 系统里留有自救进度，模块没有加载功能。 */
        RESCUE_HISTORY,
        /** 总开关关着。 */
        DISABLED,
        /** 息屏，恢复物理方向。 */
        SCREEN_OFF_PHYSICAL,
        /** 息屏，沿用灭屏前的方向。 */
        SCREEN_OFF_KEPT,
        /** 没找到机身的两个音量键设备。 */
        NO_KEY_DEVICE,
        /** 认不出当前是哪块屏，或者 rotation 读不到。 */
        UNKNOWN_POSTURE,
        /** 必需的钩子没装上。 */
        HOOK_MISSING,
        /** 下发映射时出错。 */
        APPLY_FAILED
    }

    public static Decision decide(Config config, boolean hooksReady, boolean devicesFound,
                                  boolean interactive, Panel panel, int rotation, boolean currentSwap) {
        if (!config.enabled()) return new Decision(false, Reason.DISABLED);
        if (!hooksReady) return new Decision(false, Reason.HOOK_MISSING);
        if (!devicesFound) return new Decision(false, Reason.NO_KEY_DEVICE);
        if (!interactive) {
            return config.keepWhenScreenOff()
                    ? new Decision(currentSwap, Reason.SCREEN_OFF_KEPT)
                    : new Decision(false, Reason.SCREEN_OFF_PHYSICAL);
        }
        if (panel == Panel.UNKNOWN || rotation < 0 || rotation > 3) {
            return new Decision(false, Reason.UNKNOWN_POSTURE);
        }
        return new Decision(config.table().shouldSwap(panel, rotation), Reason.TABLE);
    }
}
