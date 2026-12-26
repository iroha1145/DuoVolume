package com.duovolume.fold.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** 纯逻辑测试，不依赖手机。直接运行 main，有一条不符就抛异常。 */
public final class CoreTest {
    private static final String INNER_ID = "local:4639175402683733248";
    private static final String OUTER_ID = "local:4639175068132267009";
    private static final String DEVICE = "lhasa";
    private static final String XM = "rescue-party-xm-observer";
    private static int checks;

    public static void main(String[] args) throws IOException {
        recognisesPanels();
        upperKeyIsAlwaysPlusAndLandscapeStaysFactory();
        tableRoundTripsAndToggles();
        decisionPrefersFactoryDirectionWhenUnsure();
        combosFollowSelectedMode();
        mergesWithExistingRemapping();
        stopsLoadingBeforeSystemRescue();
        loadsAtMostTwiceInTenMinutes();
        detectsRescueHistory();
        System.out.println("核心逻辑测试通过，共 " + checks + " 项");
    }

    private static void recognisesPanels() {
        check(Panel.INNER, Panel.of(INNER_ID, DEVICE));
        check(Panel.OUTER, Panel.of(OUTER_ID, DEVICE));
        // 换过屏幕总成：id 变了，低 8 位接口号不变
        check(Panel.INNER, Panel.of("local:" + 0x4061_1234_5678_9A00L, DEVICE));
        check(Panel.OUTER, Panel.of("local:" + 0x4061_1234_5678_9A01L, DEVICE));
        check(Panel.OUTER, Panel.of("local:" + Long.toUnsignedString(0xF061_1234_5678_9A01L), DEVICE));
        check(Panel.UNKNOWN, Panel.of("local:" + 0x4061_1234_5678_9A02L, DEVICE));
        check(Panel.UNKNOWN, Panel.of("local:" + 0x4061_1234_5678_9A01L, "other"));
        check(Panel.UNKNOWN, Panel.of("local:abc", DEVICE));
        check(Panel.UNKNOWN, Panel.of("virtual:1", DEVICE));
        check(Panel.UNKNOWN, Panel.of(null, DEVICE));
    }

    /**
     * 不照抄判定表，从几何关系重新推一遍：音量加出厂时在机身右侧偏上，减在右侧偏下。
     * 机身逆时针转 90 度后右边变成顶边，原来的上变成左；再转就到左侧，原来的上变成下。
     */
    private static void upperKeyIsAlwaysPlusAndLandscapeStaysFactory() {
        for (Panel panel : new Panel[]{Panel.INNER, Panel.OUTER}) {
            for (int rotation = 0; rotation < 4; rotation++) {
                // 屏幕坐标，x 向右，y 向上。从减键指向加键的方向，正着拿时是 (0, 1)。
                int x = 0;
                int y = 1;
                int turns = (rotation - (panel == Panel.INNER ? 3 : 0) + 4) % 4;
                for (int i = 0; i < turns; i++) {
                    int rotatedX = -y;
                    y = x;
                    x = rotatedX;
                }
                boolean factoryPlusIsLower = y < 0;
                check(factoryPlusIsLower, SwapTable.DEFAULT.shouldSwap(panel, rotation));
                check(turns, panel.quarterTurns(rotation));
                check(rotation, panel.rotationFor(turns));
            }
        }
    }

    private static void tableRoundTripsAndToggles() {
        check("01000010", SwapTable.DEFAULT.toString());
        check("10101010", SwapTable.parse("10101010").toString());
        for (String broken : new String[]{null, "", "1100011", "110001100", "1100011x"}) {
            check(SwapTable.DEFAULT, SwapTable.parse(broken));
        }
        SwapTable toggled = SwapTable.DEFAULT.toggled(Panel.OUTER, 3);
        check("01000011", toggled.toString());
        check(true, toggled.shouldSwap(Panel.OUTER, 3));
        check(SwapTable.DEFAULT.toString(), toggled.toggled(Panel.OUTER, 3).toString());
        check("11000010", SwapTable.DEFAULT.toggled(Panel.INNER, 0).toString());
    }

    private static void decisionPrefersFactoryDirectionWhenUnsure() {
        Config on = Config.DEFAULT;
        Config off = new Config(false, false, false, ComboMode.PHYSICAL, SwapTable.DEFAULT);
        Config keep = new Config(true, false, true, ComboMode.PHYSICAL, SwapTable.DEFAULT);

        check(new Decision(true, Decision.Reason.TABLE), decide(on, true, true, true, Panel.OUTER, 2));
        check(new Decision(false, Decision.Reason.TABLE), decide(on, true, true, true, Panel.OUTER, 0));
        check(new Decision(false, Decision.Reason.DISABLED), decide(off, true, true, true, Panel.OUTER, 2));
        check(new Decision(false, Decision.Reason.HOOK_MISSING), decide(on, false, true, true, Panel.OUTER, 2));
        check(new Decision(false, Decision.Reason.NO_KEY_DEVICE), decide(on, true, false, true, Panel.OUTER, 2));
        check(new Decision(false, Decision.Reason.UNKNOWN_POSTURE), decide(on, true, true, true, Panel.UNKNOWN, 1));
        check(new Decision(false, Decision.Reason.UNKNOWN_POSTURE), decide(on, true, true, true, Panel.OUTER, -1));
        check(new Decision(false, Decision.Reason.SCREEN_OFF_PHYSICAL), decide(on, true, true, false, Panel.OUTER, 2));
        // currentSwap 传的是 true，息屏保持就应该还是 true，哪怕屏幕信息已经变了
        check(new Decision(true, Decision.Reason.SCREEN_OFF_KEPT), decide(keep, true, true, false, Panel.UNKNOWN, -1));
    }

    private static Decision decide(Config config, boolean hooks, boolean devices, boolean interactive,
                                   Panel panel, int rotation) {
        return Decision.decide(config, hooks, devices, interactive, panel, rotation, true);
    }

    private static void combosFollowSelectedMode() {
        int up = VolumeKeys.KEYCODE_UP;
        int down = VolumeKeys.KEYCODE_DOWN;
        // 互换时，实体上键的事件带的是音量减的键码，反过来也一样
        check(up, ComboMode.PHYSICAL.comboKeyCode(VolumeKeys.SCAN_UP, down));
        check(down, ComboMode.PHYSICAL.comboKeyCode(VolumeKeys.SCAN_DOWN, up));
        check(up, ComboMode.PHYSICAL.comboKeyCode(VolumeKeys.SCAN_UP, up));
        check(down, ComboMode.ANY_SCREENSHOT.comboKeyCode(VolumeKeys.SCAN_UP, up));
        check(down, ComboMode.ANY_SCREENSHOT.comboKeyCode(VolumeKeys.SCAN_DOWN, up));
        check(down, ComboMode.FOLLOW.comboKeyCode(VolumeKeys.SCAN_UP, down));
        for (ComboMode mode : ComboMode.values()) {
            check(26, mode.comboKeyCode(116, 26));
            check(mode, ComboMode.parse(mode.name()));
        }
        check(ComboMode.PHYSICAL, ComboMode.parse(null));
        check(ComboMode.PHYSICAL, ComboMode.parse("bogus"));
    }

    private static void mergesWithExistingRemapping() {
        check(Map.of(24, 25, 25, 24), VolumeKeys.withSwap(null));
        check(Map.of(24, 25, 25, 24), VolumeKeys.withSwap(Map.of()));
        Map<Integer, Integer> base = Map.of(3, 4, 24, 164);
        check(Map.of(3, 4, 24, 25, 25, 24), VolumeKeys.withSwap(base));
        check(Map.of(3, 4, 24, 164), base);
    }

    /** 用和系统相同的计数规则模拟：每次加载都崩，不管崩在系统记账之前还是之后，都必须很快停下来。 */
    private static void stopsLoadingBeforeSystemRescue() {
        long minute = 60_000;
        for (int bootsBefore : new int[]{0, 1, 2}) {
            for (long uptime : new long[]{minute, 9 * minute, 3000 * minute}) {
                for (int counted = 0; counted < 8; counted++) {
                    int count = bootsBefore;
                    long start = uptime < 10 * minute ? 0 : uptime - minute;
                    long now = uptime;
                    String loads = "";
                    int crashes = 0;
                    while (true) {
                        String next = BootGuard.recordLoad(loads, now);
                        if (next == null || BootGuard.tripped(count, start, now)) break;
                        loads = next;
                        // 三个二进制位分别表示前三次崩溃有没有等到系统记账
                        if ((counted >> Math.min(crashes, 2) & 1) == 1) {
                            if (now - start >= 10 * minute) {
                                count = 1;
                                start = now;
                            } else {
                                count++;
                            }
                        }
                        check(true, count < 5);
                        crashes++;
                        now += minute / 3;
                    }
                    check(true, crashes <= 2);
                    check(true, count + 1 < 5);
                }
            }
        }
        // 窗口早就过了，次数是上次留下的，不算
        check(false, BootGuard.tripped(4, 0, 10 * minute));
        check(true, BootGuard.tripped(2, 0, 10 * minute - 1));
        check(false, BootGuard.tripped(1, 0, minute));
    }

    /** 不管系统记不记账、手机开机多久，任意 10 分钟里最多加载 2 次。 */
    private static void loadsAtMostTwiceInTenMinutes() {
        long minute = 60_000;
        check("5", BootGuard.recordLoad("", 5));
        check("5,6", BootGuard.recordLoad("5", 6));
        check(null, BootGuard.recordLoad("5,6", 5 + 10 * minute - 1));
        check("6," + (5 + 10 * minute), BootGuard.recordLoad("5,6", 5 + 10 * minute));

        long now = 200 * 60 * minute;
        String loads = "";
        long[] last = {-10 * minute, -10 * minute};
        int count = 0;
        // 系统框架每 7 秒重启一次，连续一整天
        for (int i = 0; i < 24 * 60 * 60 / 7; i++, now += 7_000) {
            String next = BootGuard.recordLoad(loads, now);
            if (next == null) continue;
            if (now - last[0] < 10 * minute) throw new AssertionError("10 分钟内加载了 3 次");
            last[0] = last[1];
            last[1] = now;
            loads = next;
            count++;
        }
        check(true, count > 0 && count <= 2 * 24 * 6 + 2);
    }

    /** 两份文件的格式和覆盖规则都和系统 PackageWatchdog 一样：先读监控名单，再用自救进度文件覆盖。 */
    private static void detectsRescueHistory() throws IOException {
        File history = File.createTempFile("mitigation_count", ".txt");
        File observers = File.createTempFile("package-watchdog", ".xml");
        try {
            check(true, BootGuard.rescueHistory(history, observers) != null);
            observers.delete();
            check(true, BootGuard.rescueHistory(history, observers) != null);
            write(history, new HashMap<>(Map.of(XM, 0, "rollback-observer", 0)));
            check(null, BootGuard.rescueHistory(history, observers));
            write(history, new HashMap<>(Map.of(XM, 5, "rollback-observer", 0)));
            check("系统的自救记录：{" + XM + "=5}", BootGuard.rescueHistory(history, observers));
            write(history, new HashMap<>(Map.of(XM, "x")));
            check(true, BootGuard.rescueHistory(history, observers) != null);
            write(history, new HashMap<>(Collections.singletonMap(XM, null)));
            check(true, BootGuard.rescueHistory(history, observers) != null);
            // 系统只认 HashMap，别的类型读取失败，等于没覆盖
            write(history, new TreeMap<>(Map.of(XM, 0)));
            check(true, BootGuard.rescueHistory(history, observers) != null);

            // 名单里有旧数字、进度文件里已经清零：系统以进度文件为准
            writeObservers(observers, 5, true);
            write(history, new HashMap<>(Map.of(XM, 0)));
            check(null, BootGuard.rescueHistory(history, observers));
            // 进度文件是空表、缺这一项或者不存在：系统沿用名单里的数字
            write(history, new HashMap<>());
            check(true, BootGuard.rescueHistory(history, observers) != null);
            write(history, new HashMap<>(Map.of("rollback-observer", 0)));
            check(true, BootGuard.rescueHistory(history, observers) != null);
            history.delete();
            check(true, BootGuard.rescueHistory(history, observers) != null);
            // 没有监控对象的项目系统会丢掉
            writeObservers(observers, 5, false);
            check(null, BootGuard.rescueHistory(history, observers));
            writeObservers(observers, 0, true);
            check(null, BootGuard.rescueHistory(history, observers));
            Files.writeString(observers.toPath(), "<package-watchdog version=\"3\"><observer");
            check(true, BootGuard.rescueHistory(history, observers) != null);

            // 路径存在但打不开，不能当成没有记录
            observers.delete();
            history.mkdir();
            check(true, BootGuard.rescueHistory(history, observers) != null);
            history.delete();
            check(null, BootGuard.rescueHistory(history, observers));
        } finally {
            history.delete();
            observers.delete();
        }
        long hour = 60 * 60_000;
        check(false, BootGuard.historyExpired(0, 0, hour));
        check(true, BootGuard.historyExpired(0, 0, hour + 1));
        check(false, BootGuard.historyExpired(0, 5 * hour, 5 * hour + 1));
        // 窗口起点在未来，系统会把进度的起点改成现在，不清零
        check(true, BootGuard.historyExpired(hour + 1, 0, hour + 1));
        check(false, BootGuard.historyExpired(hour + 2, 0, hour + 1));
    }

    private static void writeObservers(File file, int count, boolean withPackage) throws IOException {
        Files.writeString(file.toPath(), "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
                + "<package-watchdog version=\"3\"><observer name=\"" + XM + "\" mitigation-count=\"" + count + "\">"
                + (withPackage ? "<package name=\"com.android.systemui\" duration=\"1\" health-check-duration=\"1\""
                        + " passed-health-check=\"false\" mitigation-calls=\"\" />" : "")
                + "</observer></package-watchdog>");
    }

    private static void write(File file, Object content) throws IOException {
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(file))) {
            out.writeObject(content);
        }
    }

    private static void check(Object expected, Object actual) {
        checks++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("期望 " + expected + "，实际 " + actual);
        }
    }

    private CoreTest() {
    }
}
