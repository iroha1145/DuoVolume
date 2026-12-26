package com.duovolume.fold.core;

/** 音量键和电源键组合时按哪个键算。只影响截屏和电源菜单，不影响调音量。 */
public enum ComboMode {
    /** 电源 + 实体下键截屏，电源 + 实体上键弹关机菜单，和出厂一样，不随方向变。 */
    PHYSICAL,
    /** 电源 + 任意音量键都截屏。关机菜单改用长按电源键，这是系统自带的。 */
    ANY_SCREENSHOT,
    /** 跟着加减方向走。 */
    FOLLOW;

    public static ComboMode parse(String name) {
        for (ComboMode mode : values()) {
            if (mode.name().equals(name)) return mode;
        }
        return PHYSICAL;
    }

    /**
     * 组合键管理器应该看到的键码。
     *
     * @param scanCode 内核扫描码，决定按的是哪个实体键
     * @param keyCode  映射之后的键码
     */
    public int comboKeyCode(int scanCode, int keyCode) {
        int physical = VolumeKeys.physicalKeyCode(scanCode);
        if (physical == 0) return keyCode;
        return switch (this) {
            case PHYSICAL -> physical;
            case ANY_SCREENSHOT -> VolumeKeys.KEYCODE_DOWN;
            case FOLLOW -> keyCode;
        };
    }
}
