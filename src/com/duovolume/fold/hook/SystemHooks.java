package com.duovolume.fold.hook;

import android.util.Log;
import android.view.KeyEvent;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * 在系统输入服务上装的全部钩子。每个钩子单独安装，装不上只记下问题，由判定逻辑决定不互换。
 *
 * <p>系统里短方法可能被编译进调用者，那样钩子不会被走到，所以要把调用链上的方法一并反优化。</p>
 */
final class SystemHooks {
    private static final String PKG = "com.android.server.input.";
    private static final String MIUI_POLICY = "com.android.server.policy.BaseMiuiPhoneWindowManager";

    private final XposedModule module;
    private final ClassLoader loader;
    private final VolumeController controller;

    SystemHooks(XposedModule module, ClassLoader loader, VolumeController controller) {
        this.module = module;
        this.loader = loader;
        this.controller = controller;
    }

    /**
     * 系统启动初期只装这一个钩子，其余的等输入服务就绪再装。那时系统已经记下本次启动，
     * 万一后面出错让系统框架重启，次数一定算得进去，{@link com.duovolume.fold.core.BootGuard} 才拦得住。
     */
    void hookServiceStart() {
        attempt("服务启动", this::hookSystemRunning);
    }

    private void install() {
        controller.setKeepAliveReady(attempt("映射保持", this::hookDeviceRemapper));
        controller.setComboGuardReady(attempt("组合键保护", this::hookKeyCombinations));
    }

    private void hookSystemRunning() throws ReflectiveOperationException {
        Method systemRunning = method(PKG + "InputManagerService", "systemRunning");
        hook(systemRunning, "system_running", chain -> {
            Object result = chain.proceed();
            controller.start(chain.getThisObject(), this::install);
            return result;
        });
    }

    /**
     * 系统自己的按设备映射管理器会在设备配置变化后重新下发它那份（通常是空的）映射，
     * 而我们下发映射本身就会触发这个变化。不在这里合并，对调会在几毫秒内被清掉。
     */
    @SuppressWarnings("unchecked")
    private void hookDeviceRemapper() throws ReflectiveOperationException {
        Class<?> remapper = loader.loadClass(PKG + "InputDeviceRemapper");
        Method setKeyRemapping = method(remapper.getName(), "setKeyRemapping", int.class, Map.class);
        hook(setKeyRemapping, "set_key_remapping", chain -> {
            int deviceId = (int) chain.getArg(0);
            if (!controller.ownsDevice(deviceId)) return chain.proceed();
            synchronized (controller.applyLock) {
                Map<Integer, Integer> base = (Map<Integer, Integer>) chain.getArg(1);
                return chain.proceed(new Object[]{deviceId, controller.mergeRemapping(base)});
            }
        });
        for (Method method : remapper.getDeclaredMethods()) {
            boolean hasBody = (method.getModifiers() & (Modifier.ABSTRACT | Modifier.NATIVE)) == 0;
            if (hasBody && !method.equals(setKeyRemapping)) deoptimize(method);
        }
    }

    /** 组合键管理器只看映射后的键码。这里按用户选的策略替换，默认还原成实体键，截屏和电源菜单就不随方向互换。 */
    private void hookKeyCombinations() throws ReflectiveOperationException {
        String combos = PKG + "KeyCombinationManager";
        String gestures = PKG + "KeyGestureController";
        String service = PKG + "InputManagerService";

        XposedInterface.Hooker withComboKey = chain -> {
            KeyEvent event = (KeyEvent) chain.getArg(0);
            KeyEvent replaced = controller.forCombo(event);
            if (replaced == event) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            args[0] = replaced;
            return chain.proceed(args);
        };
        hook(method(combos, "interceptKey", KeyEvent.class, boolean.class), "combo_intercept", withComboKey);
        hook(method(combos, "isKeyConsumed", KeyEvent.class), "combo_consumed", withComboKey);
        hook(method(gestures, "interceptMultiKeyCombination", KeyEvent.class), "combo_timeout", withComboKey);

        Class<?> binder = android.os.IBinder.class;
        deoptimize(method(gestures, "interceptKeyBeforeQueueing", KeyEvent.class, int.class));
        deoptimize(method(gestures, "interceptKeyBeforeDispatching", binder, KeyEvent.class, int.class));
        deoptimize(method(gestures, "interceptKeyCombinationBeforeAccessibility", KeyEvent.class));
        deoptimize(method(service, "interceptKeyBeforeQueueing", KeyEvent.class, int.class));
        deoptimize(method(service, "interceptKeyBeforeDispatching", binder, KeyEvent.class, int.class));
        deoptimize(method(service + "$LocalService", "interceptKeyCombinationBeforeAccessibility", KeyEvent.class));
        deoptimize(method(MIUI_POLICY, "interceptKeyBeforeDispatching", binder, KeyEvent.class));
        deoptimize(method(MIUI_POLICY, "interceptKeyBeforeQueueingInternal", KeyEvent.class, int.class, boolean.class));
    }

    private void deoptimize(Method method) {
        if (module.deoptimize(method)) return;
        String name = method.getDeclaringClass().getSimpleName() + "." + method.getName();
        controller.addProblem(name, "反优化失败，相关按键可能不按设置工作：" + name);
    }

    private void hook(Method method, String id, XposedInterface.Hooker hooker) {
        module.hook(method)
                .setId(id)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker);
    }

    private Method method(String className, String name, Class<?>... parameters) throws ReflectiveOperationException {
        Method method = loader.loadClass(className).getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private boolean attempt(String what, Installer installer) {
        try {
            installer.run();
            return true;
        } catch (Throwable t) {
            controller.addProblem(what, what + "钩子没装上：" + t);
            module.log(Log.ERROR, ModuleEntry.TAG, what + "钩子没装上", t);
            return false;
        }
    }

    private interface Installer {
        void run() throws Throwable;
    }
}
