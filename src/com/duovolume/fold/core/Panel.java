package com.duovolume.fold.core;

/** display 0 当前落在哪块物理屏上。 */
public enum Panel {
    INNER(3),
    OUTER(0),
    UNKNOWN(0);

    private static final String INNER_ID = "local:4639175402683733248";
    private static final String OUTER_ID = "local:4639175068132267009";
    private static final String LOCAL_PREFIX = "local:";
    private static final String SUPPORTED_DEVICE = "lhasa";

    /** 机身正着拿（音量加在上）时系统报告的 rotation。内屏面板是转过来装的，所以是 3 而不是 0。 */
    public final int uprightRotation;

    Panel(int uprightRotation) {
        this.uprightRotation = uprightRotation;
    }

    /**
     * 先按本机实测的 uniqueId 精确匹配。物理屏 id 的低 8 位是接口号（内屏 0、外屏 1），
     * 换过屏幕总成后 id 可能变，这时只在同型号机器上按接口号认。
     */
    public static Panel of(String uniqueId, String device) {
        if (INNER_ID.equals(uniqueId)) return INNER;
        if (OUTER_ID.equals(uniqueId)) return OUTER;
        if (uniqueId == null || !uniqueId.startsWith(LOCAL_PREFIX) || !SUPPORTED_DEVICE.equals(device)) {
            return UNKNOWN;
        }
        try {
            long physicalId = Long.parseUnsignedLong(uniqueId.substring(LOCAL_PREFIX.length()));
            return switch ((int) (physicalId & 0xFF)) {
                case 0 -> INNER;
                case 1 -> OUTER;
                default -> UNKNOWN;
            };
        } catch (NumberFormatException e) {
            return UNKNOWN;
        }
    }

    /** 相对“正着拿”逆时针转了几个 90 度，0 到 3。 */
    public int quarterTurns(int rotation) {
        return (rotation - uprightRotation + 4) % 4;
    }

    /** {@link #quarterTurns} 的反函数。 */
    public int rotationFor(int quarterTurns) {
        return (uprightRotation + quarterTurns) % 4;
    }
}
