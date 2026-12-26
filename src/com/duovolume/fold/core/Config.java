package com.duovolume.fold.core;

import android.content.SharedPreferences;

/**
 * 用户设置。由界面写入框架的远程配置，system_server 里只读。
 *
 * @param followGravity     按机身实际朝向判定，不管旋转锁定；否则跟着屏幕画面走
 * @param keepWhenScreenOff 息屏后沿用最后的方向；否则息屏就恢复出厂方向
 */
public record Config(boolean enabled, boolean followGravity, boolean keepWhenScreenOff,
                     ComboMode comboMode, SwapTable table) {
    public static final String GROUP = "config";
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_FOLLOW_GRAVITY = "follow_gravity";
    public static final String KEY_KEEP_WHEN_SCREEN_OFF = "keep_when_screen_off";
    public static final String KEY_COMBO_MODE = "combo_mode";
    public static final String KEY_TABLE = "table";

    public static final Config DEFAULT = new Config(true, false, false, ComboMode.PHYSICAL, SwapTable.DEFAULT);
    /** 还没读到用户设置时用它：关着，按出厂方向。 */
    public static final Config OFF = new Config(false, false, false, ComboMode.PHYSICAL, SwapTable.DEFAULT);

    public static Config read(SharedPreferences prefs) {
        return new Config(
                prefs.getBoolean(KEY_ENABLED, DEFAULT.enabled),
                prefs.getBoolean(KEY_FOLLOW_GRAVITY, DEFAULT.followGravity),
                prefs.getBoolean(KEY_KEEP_WHEN_SCREEN_OFF, DEFAULT.keepWhenScreenOff),
                ComboMode.parse(prefs.getString(KEY_COMBO_MODE, null)),
                SwapTable.parse(prefs.getString(KEY_TABLE, null)));
    }
}
