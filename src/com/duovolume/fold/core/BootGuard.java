package com.duovolume.fold.core;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * 系统框架在 10 分钟内启动到第 5 次就会开始自救，之后每崩一次升一级，最后一级是要求恢复出厂。
 * 所以不管重启是谁引起的，模块都远在那之前就停用，让系统正常开机。
 *
 * <p>系统自己的记录只读不写。</p>
 */
public final class BootGuard {
    /** 窗口内的启动次数，系统启动到一半才加一。在 Vector 管理器里软重启会把它清零。 */
    public static final String COUNT_PROPERTY = "crashrecovery.rescue_boot_count";
    /** 计数窗口的起点，和 SystemClock.uptimeMillis() 同一时间轴。 */
    public static final String START_PROPERTY = "crashrecovery.rescue_boot_start";
    /** 自救进度从什么时候开始算，和 SystemClock.uptimeMillis() 同一时间轴。 */
    public static final String MITIGATION_START_PROPERTY = "crashrecovery.boot_mitigation_start";
    /** 自救进度，完整重启也不清零。 */
    public static final String HISTORY_FILE = "/metadata/watchdog/mitigation_count.txt";
    /** 系统的监控名单，里面也存了一份自救进度。上面那份文件里没有的项目，系统用这里的。 */
    public static final String OBSERVERS_FILE = "/data/system/package-watchdog.xml";
    /** 模块最近两次加载的时间，由模块自己写。属性只在内存里，完整重启就消失。 */
    public static final String LOADS_PROPERTY = "sys.duovolume.loads";

    private static final long WINDOW_MS = 10 * 60 * 1000;
    private static final long HOUR_MS = 60 * 60 * 1000;
    private static final int LIMIT = 2;

    private BootGuard() {
    }

    /** @param recentBoots 本次启动之前，窗口内已经启动过的次数 */
    public static boolean tripped(int recentBoots, long windowStart, long now) {
        return recentBoots >= LIMIT && now - windowStart < WINDOW_MS;
    }

    /**
     * 系统启动到一半才记次数，在那之前崩溃不会算进去。所以模块自己也记一份，10 分钟内最多加载 2 次。
     *
     * @param loads 之前的记录，没有就是空字符串
     * @return 加上本次以后的记录，要在装任何钩子之前写回去。次数用完了就是 null
     */
    public static String recordLoad(String loads, long now) {
        if (loads.isEmpty()) return String.valueOf(now);
        String[] times = loads.split(",");
        if (times.length >= LIMIT && now - Long.parseLong(times[0]) < WINDOW_MS) return null;
        return times[times.length - 1] + "," + now;
    }

    /** 自救进度已经过期，系统下一次记启动次数时会先把它清零。窗口起点在未来时，系统会重新计时，不清零。 */
    public static boolean historyExpired(long windowStart, long mitigationStart, long now) {
        return now >= windowStart && now - mitigationStart > HOUR_MS;
    }

    /**
     * 留有自救进度时，系统框架再重启一次就会接着升级，不等第 5 次。
     *
     * @return 自救进度的说明，没有就是 null。读不懂或读不到的内容按有进度处理
     */
    public static String rescueHistory(File history, File observers) {
        Map<String, Integer> counts = new TreeMap<>();
        try {
            readObservers(observers, counts);
            readHistory(history, counts);
            counts.values().removeIf(count -> count <= 0);
            return counts.isEmpty() ? null : "系统的自救记录：" + counts;
        } catch (Exception e) {
            return "读不出系统的自救记录，按有记录处理：" + e;
        }
    }

    private static void readObservers(File file, Map<String, Integer> counts) throws Exception {
        try (InputStream in = Files.newInputStream(file.toPath())) {
            NodeList observers = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in)
                    .getElementsByTagName("observer");
            for (int i = 0; i < observers.getLength(); i++) {
                Element observer = (Element) observers.item(i);
                String count = observer.getAttribute("mitigation-count");
                // 没有监控对象的项目，系统读取时会整个丢掉
                if (count.isEmpty() || observer.getElementsByTagName("package").getLength() == 0) continue;
                counts.put(observer.getAttribute("name"), Integer.parseInt(count));
            }
        } catch (NoSuchFileException e) {
            // 确实没有这个文件，就是没有记录
        }
    }

    private static void readHistory(File file, Map<String, Integer> counts) throws Exception {
        try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(file.toPath()))) {
            for (Map.Entry<?, ?> entry : ((HashMap<?, ?>) in.readObject()).entrySet()) {
                counts.put((String) entry.getKey(), (Integer) entry.getValue());
            }
        } catch (NoSuchFileException e) {
            // 同上
        }
    }
}
