package com.duovolume.fold.hook;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.DisplayManagerGlobal;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.view.DisplayInfo;
import android.view.InputDevice;
import android.view.KeyEvent;

import com.duovolume.fold.Version;
import com.duovolume.fold.core.ComboMode;
import com.duovolume.fold.core.Config;
import com.duovolume.fold.core.Decision;
import com.duovolume.fold.core.Panel;
import com.duovolume.fold.core.StatusContract;
import com.duovolume.fold.core.VolumeKeys;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 根据当前屏幕和方向决定两个音量键要不要对调，并把结果下发到系统输入层。
 *
 * <p>所有监听、判定和下发都在自己的线程上做。钩子里只读 volatile 字段。
 * 这个线程上漏出去的异常会让整个系统重启，所以任务一律经过 {@link GuardedHandler}，
 * 不经过它的系统回调只负责转投任务。</p>
 */
final class VolumeController {
    /** 旋转和开合时系统会分几步更新显示信息，稳定后再核对一次。 */
    private static final long SETTLE_DELAY_MS = 300;
    private static final String CONFIG = "读取设置";
    private static final String APPLY = "下发映射";
    private static final int[] NONE = {};
    private static final int[] SWAP_FROM = {VolumeKeys.KEYCODE_UP, VolumeKeys.KEYCODE_DOWN};
    private static final int[] SWAP_TO = {VolumeKeys.KEYCODE_DOWN, VolumeKeys.KEYCODE_UP};

    /** 保证“记录目标状态”和“下发映射”不会与系统自己的重新下发交错。 */
    final Object applyLock = new Object();

    private final ModuleEntry module;
    /** 键是出问题的环节，恢复正常后按键清掉。 */
    private final Map<String, String> problems = new ConcurrentHashMap<>();
    private final AtomicInteger keepAliveHits = new AtomicInteger();
    private final AtomicInteger comboHits = new AtomicInteger();

    private volatile boolean keepAliveReady;
    private volatile boolean comboGuardReady;
    private volatile Config config = Config.OFF;
    private volatile int upDevice = -1;
    private volatile int downDevice = -1;
    private volatile boolean swap;
    /** 输入层里可能还留着我们的映射。只在持有 {@link #applyLock} 时修改。 */
    private volatile boolean applied;

    private Handler handler;
    private Context context;
    private Object nativeInput;
    private Method setKeyRemappingForDevice;
    private DisplayManager displayManager;
    private InputManager inputManager;
    private PowerManager powerManager;
    private SensorManager sensorManager;
    private Sensor orientationSensor;
    private boolean sensorActive;
    private SharedPreferences prefs;

    private Decision decision = new Decision(false, Decision.Reason.HOOK_MISSING);
    private Panel panel = Panel.UNKNOWN;
    private int uiRotation = -1;
    private int rotation = -1;
    private String uniqueId;
    /** 方向传感器最近一次有效读数，没有读数时是 -1。 */
    private int gravityRotation = -1;

    private final Runnable evaluate = this::evaluate;
    private final Runnable settle = this::evaluate;

    VolumeController(ModuleEntry module) {
        this.module = module;
    }

    // ---- 供钩子调用 ----

    void setKeepAliveReady(boolean ready) {
        keepAliveReady = ready;
    }

    void setComboGuardReady(boolean ready) {
        comboGuardReady = ready;
    }

    void addProblem(String key, String problem) {
        problems.put(key, problem);
    }

    boolean ownsDevice(int deviceId) {
        return deviceId >= 0 && (deviceId == upDevice || deviceId == downDevice);
    }

    /** 调用时必须持有 {@link #applyLock}。 */
    Map<Integer, Integer> mergeRemapping(Map<Integer, Integer> base) {
        if (!swap) return base;
        keepAliveHits.incrementAndGet();
        return VolumeKeys.withSwap(base);
    }

    /** 按组合键策略换过键码的事件拷贝；不是机身音量键或者不用换时原样返回。 */
    KeyEvent forCombo(KeyEvent event) {
        if (!ownsDevice(event.getDeviceId()) || !applied && !config.enabled()) return event;
        int keyCode = config.comboMode().comboKeyCode(event.getScanCode(), event.getKeyCode());
        if (keyCode == event.getKeyCode()) return event;
        comboHits.incrementAndGet();
        return new KeyEvent(event.getDownTime(), event.getEventTime(), event.getAction(), keyCode,
                event.getRepeatCount(), event.getMetaState(), event.getDeviceId(), event.getScanCode(),
                event.getFlags(), event.getSource());
    }

    // ---- 生命周期 ----

    /**
     * @param inputManagerService 系统的 InputManagerService 实例
     * @param installHooks        安装功能钩子，确认可以安全加载后才执行
     */
    void start(Object inputManagerService, Runnable installHooks) {
        HandlerThread thread = new HandlerThread(ModuleEntry.TAG);
        thread.start();
        handler = new GuardedHandler(thread.getLooper());
        handler.post(() -> init(inputManagerService, installHooks));
    }

    private final class GuardedHandler extends Handler {
        GuardedHandler(Looper looper) {
            super(looper);
        }

        @Override
        public void dispatchMessage(Message message) {
            try {
                super.dispatchMessage(message);
            } catch (Throwable t) {
                addProblem("内部错误", "内部错误：" + t);
                module.log(Log.ERROR, ModuleEntry.TAG, "内部错误", t);
            }
        }
    }

    private void init(Object inputManagerService, Runnable installHooks) {
        context = (Context) field(inputManagerService, "mContext");
        // 先注册状态查询，后面任何一步出错，界面都能看到原因。
        context.registerReceiver(statusReceiver, new IntentFilter(StatusContract.ACTION_QUERY),
                StatusContract.PERMISSION, handler, Context.RECEIVER_EXPORTED);

        String rescueHistory = module.rescueHistory();
        if (rescueHistory != null) {
            decision = new Decision(false, Decision.Reason.RESCUE_HISTORY);
            addProblem("自救记录", rescueHistory);
            module.log(Log.WARN, ModuleEntry.TAG, "为防止触发系统自救，这次不加载功能。" + rescueHistory);
            return;
        }

        nativeInput = field(inputManagerService, "mNative");
        setKeyRemappingForDevice = remappingMethod(nativeInput);
        installHooks.run();

        displayManager = context.getSystemService(DisplayManager.class);
        inputManager = context.getSystemService(InputManager.class);
        powerManager = context.getSystemService(PowerManager.class);
        sensorManager = context.getSystemService(SensorManager.class);
        orientationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_DEVICE_ORIENTATION);

        displayManager.registerDisplayListener(displayListener, handler);
        inputManager.registerInputDeviceListener(deviceListener, handler);
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_SCREEN_OFF);
        context.registerReceiver(screenReceiver, screen, null, handler, Context.RECEIVER_EXPORTED);

        findVolumeKeys();
        module.log(Log.INFO, ModuleEntry.TAG, "已启动 " + Version.NAME
                + "，音量键设备 上=" + upDevice + " 下=" + downDevice);
        evaluate();
    }

    // ---- 判定与下发，全部在自己的线程上 ----

    private void schedule() {
        handler.removeCallbacks(evaluate);
        handler.removeCallbacks(settle);
        handler.post(evaluate);
        handler.postDelayed(settle, SETTLE_DELAY_MS);
    }

    private void evaluate() {
        if (prefs == null) loadConfig();
        DisplayInfo info = DisplayManagerGlobal.getInstance().getDisplayInfo(Display.DEFAULT_DISPLAY);
        uniqueId = info == null ? null : info.uniqueId;
        uiRotation = info == null ? -1 : info.rotation;
        Panel current = Panel.of(uniqueId, Build.DEVICE);
        // 内外屏的零度方向不同，开合后旧读数作废，重新注册会立刻拿到一个新读数。
        if (current != panel) updateSensor(false);
        panel = current;
        boolean interactive = powerManager.isInteractive();
        updateSensor(config.enabled() && config.followGravity() && interactive);
        rotation = sensorActive && gravityRotation >= 0 ? gravityRotation : uiRotation;

        boolean hooksReady = keepAliveReady && (comboGuardReady || config.comboMode() == ComboMode.FOLLOW);
        Decision next = Decision.decide(config, hooksReady, upDevice >= 0 && downDevice >= 0,
                interactive, panel, rotation, swap);
        boolean changed = next.swap() != swap;
        try {
            // 方向没变也重新下发，native 层发现没有变化会直接返回，顺带纠正意外的偏差。
            apply(next.swap());
            problems.remove(APPLY);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Throwable cause = e instanceof InvocationTargetException ? e.getCause() : e;
            addProblem(APPLY, "下发映射失败：" + cause);
            module.log(Log.ERROR, ModuleEntry.TAG, "下发映射失败", cause);
            next = new Decision(false, Decision.Reason.APPLY_FAILED);
        }
        decision = next;
        if (changed) {
            module.log(Log.INFO, ModuleEntry.TAG,
                    (next.swap() ? "互换" : "恢复") + "：" + panel + " rotation=" + rotation + " " + next.reason());
        }
    }

    /** 只在亮屏且选了按重力判定时才开传感器，它只在朝向变化时上报。 */
    private void updateSensor(boolean wanted) {
        if (wanted == sensorActive || orientationSensor == null) return;
        if (wanted) {
            sensorActive = sensorManager.registerListener(
                    gravityListener, orientationSensor, SensorManager.SENSOR_DELAY_NORMAL, handler);
        } else {
            sensorManager.unregisterListener(gravityListener);
            sensorActive = false;
            gravityRotation = -1;
        }
    }

    private void apply(boolean target) throws ReflectiveOperationException {
        synchronized (applyLock) {
            swap = target;
            // 从没对调过就不碰，免得清掉系统里原本给这两个键设的映射。
            if (!target && !applied) return;
            applied = true;
            try {
                setSwap(upDevice, target);
                setSwap(downDevice, target);
                applied = target;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // 只换成一个键，两个键就会变成同一个方向，所以都退回出厂方向。没退成功的下次判定再退。
                swap = false;
                applied = !(restored(upDevice) & restored(downDevice));
                throw e;
            }
        }
    }

    private boolean restored(int deviceId) {
        try {
            setSwap(deviceId, false);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            module.log(Log.ERROR, ModuleEntry.TAG, "恢复出厂方向失败，设备 " + deviceId, e);
            return false;
        }
    }

    private void setSwap(int deviceId, boolean target) throws ReflectiveOperationException {
        if (deviceId < 0) return;
        setKeyRemappingForDevice.invoke(nativeInput, deviceId, target ? SWAP_FROM : NONE, target ? SWAP_TO : NONE);
    }

    /** 只认机身的两个实体键。蓝牙耳机、手柄和系统虚拟出来的按键设备都不碰。 */
    private void findVolumeKeys() {
        int up = -1;
        int down = -1;
        for (int id : inputManager.getInputDeviceIds()) {
            InputDevice device = inputManager.getInputDevice(id);
            if (device == null || device.isExternal() || device.isVirtual()) continue;
            if (VolumeKeys.DEVICE_UP.equals(device.getName())) up = id;
            if (VolumeKeys.DEVICE_DOWN.equals(device.getName())) down = id;
        }
        upDevice = up;
        downDevice = down;
    }

    private void loadConfig() {
        try {
            if (prefs == null) {
                SharedPreferences remote = module.getRemotePreferences(Config.GROUP);
                remote.registerOnSharedPreferenceChangeListener(prefsListener);
                prefs = remote;
            }
            config = Config.read(prefs);
            problems.remove(CONFIG);
        } catch (Throwable t) {
            prefs = null;
            config = Config.OFF;
            addProblem(CONFIG, "读取设置失败，暂时按出厂方向：" + t);
            module.log(Log.WARN, ModuleEntry.TAG, "读取设置失败", t);
        }
    }

    private static Object field(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("系统服务结构变了：" + name, e);
        }
    }

    private static Method remappingMethod(Object nativeInput) {
        try {
            Method method = nativeInput.getClass()
                    .getMethod("setKeyRemappingForDevice", int.class, int[].class, int[].class);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("系统服务结构变了：setKeyRemappingForDevice", e);
        }
    }

    // ---- 回调 ----

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
        }

        @Override
        public void onDisplayRemoved(int displayId) {
        }

        @Override
        public void onDisplayChanged(int displayId) {
            if (displayId == Display.DEFAULT_DISPLAY) schedule();
        }
    };

    /**
     * 系统的自动旋转直接把这个传感器的 0 到 3 当作屏幕 rotation 用，没有再做换算，
     * 所以读数可以和画面方向共用同一张判定表。平放等情况会报其他值，忽略即可，方向保持不变。
     */
    private final SensorEventListener gravityListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            int reported = (int) event.values[0];
            // 传感器事件由消息队列直接回调，不经过 GuardedHandler，转一次手才受它保护。
            handler.post(() -> {
                if (!sensorActive || reported < 0 || reported > 3 || reported == gravityRotation) return;
                gravityRotation = reported;
                schedule();
            });
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    private final InputManager.InputDeviceListener deviceListener = new InputManager.InputDeviceListener() {
        @Override
        public void onInputDeviceAdded(int deviceId) {
            rescan();
        }

        @Override
        public void onInputDeviceRemoved(int deviceId) {
            rescan();
        }

        private void rescan() {
            handler.post(() -> {
                findVolumeKeys();
                schedule();
            });
        }

        /** 我们自己下发映射也会触发这个回调，在这里重新下发有可能形成循环，所以什么都不做。 */
        @Override
        public void onInputDeviceChanged(int deviceId) {
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            schedule();
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener = (changed, key) ->
            handler.post(() -> {
                loadConfig();
                schedule();
            });

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isOrderedBroadcast()) return;
            Bundle status = new Bundle();
            status.putInt(StatusContract.VERSION, Version.CODE);
            status.putBoolean(StatusContract.SWAP, swap);
            status.putString(StatusContract.REASON, decision.reason().name());
            status.putString(StatusContract.PANEL, panel.name());
            status.putInt(StatusContract.ROTATION, rotation);
            status.putInt(StatusContract.UI_ROTATION, uiRotation);
            status.putString(StatusContract.UNIQUE_ID, uniqueId);
            status.putInt(StatusContract.DEVICE_UP, upDevice);
            status.putInt(StatusContract.DEVICE_DOWN, downDevice);
            status.putInt(StatusContract.KEEP_ALIVE_HITS, keepAliveHits.get());
            status.putInt(StatusContract.COMBO_HITS, comboHits.get());
            status.putString(StatusContract.PROBLEMS, String.join("\n", problems.values()));
            setResultCode(Activity.RESULT_OK);
            setResultExtras(status);
        }
    };
}
