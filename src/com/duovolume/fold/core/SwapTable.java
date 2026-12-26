package com.duovolume.fold.core;

/**
 * 8 格判定表，存成 8 个字符：前 4 个是内屏 rotation 0 到 3，后 4 个是外屏 rotation 0 到 3，1 表示互换。
 */
public final class SwapTable {
    /**
     * 只有倒过来拿时互换，让上面的键还是加。横着拿的两个方向都保持出厂的加减，这是机主在真机上试出来的：
     * 按键在顶边时要左加右减，不是右加左减。
     */
    public static final SwapTable DEFAULT = new SwapTable("01000010");

    private final String cells;

    private SwapTable(String cells) {
        this.cells = cells;
    }

    public static SwapTable parse(String text) {
        return text != null && text.matches("[01]{8}") ? new SwapTable(text) : DEFAULT;
    }

    public boolean shouldSwap(Panel panel, int rotation) {
        return cells.charAt(index(panel, rotation)) == '1';
    }

    public SwapTable toggled(Panel panel, int rotation) {
        char[] next = cells.toCharArray();
        int i = index(panel, rotation);
        next[i] = next[i] == '1' ? '0' : '1';
        return new SwapTable(new String(next));
    }

    private static int index(Panel panel, int rotation) {
        if (panel == Panel.UNKNOWN || rotation < 0 || rotation > 3) {
            throw new IllegalArgumentException(panel + "/" + rotation);
        }
        return (panel == Panel.INNER ? 0 : 4) + rotation;
    }

    @Override
    public String toString() {
        return cells;
    }
}
