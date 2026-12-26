package com.duovolume.fold.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** 机身两个音量键的编号和对调规则。 */
public final class VolumeKeys {
    /** 内核上报的扫描码，只由按的是哪个实体键决定，不受映射影响。 */
    public static final int SCAN_DOWN = 114;
    public static final int SCAN_UP = 115;
    public static final int KEYCODE_UP = 24;
    public static final int KEYCODE_DOWN = 25;

    public static final String DEVICE_UP = "volumeup";
    public static final String DEVICE_DOWN = "volumedown";

    private VolumeKeys() {
    }

    /** 扫描码对应的出厂键码；不是音量键时返回 0。 */
    public static int physicalKeyCode(int scanCode) {
        return switch (scanCode) {
            case SCAN_UP -> KEYCODE_UP;
            case SCAN_DOWN -> KEYCODE_DOWN;
            default -> 0;
        };
    }

    /** 在系统原有的按设备映射上叠加音量键对调。 */
    public static Map<Integer, Integer> withSwap(Map<Integer, Integer> base) {
        Map<Integer, Integer> merged = base == null ? new LinkedHashMap<>() : new LinkedHashMap<>(base);
        merged.put(KEYCODE_UP, KEYCODE_DOWN);
        merged.put(KEYCODE_DOWN, KEYCODE_UP);
        return merged;
    }
}
