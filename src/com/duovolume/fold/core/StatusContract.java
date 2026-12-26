package com.duovolume.fold.core;

/** 设置界面查询 system_server 内部状态用的广播约定，只读，由签名级权限保护。 */
public final class StatusContract {
    public static final String ACTION_QUERY = "com.duovolume.fold.action.QUERY_STATUS";
    public static final String PERMISSION = "com.duovolume.fold.permission.QUERY_STATUS";

    public static final String VERSION = "version";
    public static final String SWAP = "swap";
    public static final String REASON = "reason";
    public static final String PANEL = "panel";
    /** 判定实际采用的方向，跟随画面时等于 {@link #UI_ROTATION}。 */
    public static final String ROTATION = "rotation";
    public static final String UI_ROTATION = "ui_rotation";
    public static final String UNIQUE_ID = "unique_id";
    public static final String DEVICE_UP = "device_up";
    public static final String DEVICE_DOWN = "device_down";
    public static final String KEEP_ALIVE_HITS = "keep_alive_hits";
    public static final String COMBO_HITS = "combo_hits";
    public static final String PROBLEMS = "problems";

    private StatusContract() {
    }
}
