package com.abel.os4freeformx;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;

/**
 * 「忽略应用的横竖屏声明」—— 所有活动跟随**系统当前的方向策略**。
 *
 * <h2>来源</h2>
 * 从独立模块 {@code com.abel.forcerotate}（ForceRotate v1.4，同一作者）整段移植进来，
 * 由 OS4FreeFromX 的设置页「旋屏」区块统一管理，不再单独装一个模块。
 *
 * <h2>原理（与 ForceRotate 一致，原理见那边的 README）</h2>
 * 一个 Activity 最终朝哪边，取决于 WMS 里 {@code WindowContainer.mOverrideOrientation}：
 * <pre>
 *   -2  未设置，向上递归到父容器
 *   -1  SCREEN_ORIENTATION_UNSPECIFIED，交给系统（自动旋转 / 旋转锁）
 *   0/1/6/7/8…  应用声明的固定方向（manifest，或运行时 setRequestedOrientation）
 * </pre>
 * 这里在 **system_server** 里把整条方向链钉在 {@code -1}：
 * <ol>
 *   <li>{@code ActivityRecord} 构造器 —— 新建活动时改写 {@code info.screenOrientation}
 *       与 {@code mOverrideOrientation} / {@code mLastOrientation}；</li>
 *   <li>{@code WindowContainer.setOverrideOrientation(int)} —— 任何写入 override 的路径都改参数；</li>
 *   <li>{@code WindowContainer.getOverrideOrientation()} —— 读恒返回 {@code -1}（方向计算热路径）；</li>
 *   <li>{@code WindowContainer.setOrientation(int, WindowContainer)} —— ActivityRecord 的入口参数；</li>
 *   <li>{@code ActivityRecord.setRequestedOrientation(int)} 与 Binder 入口
 *       （本机是 {@code ActivityClientController.setRequestedOrientation(IBinder, int)}，
 *       其它 ROM 可能是 {@code ActivityTaskManagerService} 上的同名方法）—— 应用运行时请求。</li>
 * </ol>
 *
 * <h2>与 ForceRotate 的三处差异（都是为本模块服务的）</h2>
 * <ol>
 *   <li><b>热开关</b>：hook 常装、每次进钩子读一次 {@link #sEnable}；关闭时一律
 *       {@code chain.proceed()}，等于没有这个功能（不需要重启框架才能关掉）。</li>
 *   <li><b>可还原</b>：改写前把应用声明方向记在 {@link #sForced}；开关一关，
 *       下一次系统计算方向时把记录还原（见 {@link #restoreIfForced}），
 *       不会出现「开关关了，已经开着的应用还在跟着转」。</li>
 *   <li><b>小窗豁免</b>：{@code windowingMode == 5}（自由小窗）的活动不处理 ——
 *       小窗有自己的方向锁（见 FreeformExtra「锁定小窗方向」）与按屏记忆的几何，
 *       这两个功能是本模块的主业，不能被这条全局方向开关顺手破坏。</li>
 * </ol>
 *
 * <h2>默认排除</h2>
 * 桌面（{@code com.miui.home}）与系统界面（{@code com.android.systemui}）默认不参与：
 * 它们在横屏下各自有自己的布局策略，跟着转只会错位。名单见设置项
 * {@code ignore_orientation_exclude}（逗号分隔，支持 {@code com.foo.*} 前缀通配）。
 *
 * <p>⚠️ 全部通过反射操作 {@code com.android.server.wm.*}，编译期只依赖 android.jar；
 * 任何一个 hook 找不到方法都只跳过自己，不影响其它 hook，也不会碰 Context / prefs
 * （开关由 Kotlin 侧 {@code Cfg} 在刷新配置时推进来）。
 */
public final class ForceOrient {

    private static final String TAG = "[跟随系统旋转]";

    /** SCREEN_ORIENTATION_UNSPECIFIED：交给系统旋转策略。 */
    private static final int UNSPECIFIED = -1;

    /** android.app.WindowConfiguration.WINDOWING_MODE_FREEFORM：自由小窗。 */
    private static final int WINDOWING_MODE_FREEFORM = 5;

    /** 开关。由 Cfg 每次刷新配置时同步；关闭时所有 hook 直接放行。 */
    public static final AtomicBoolean sEnable = new AtomicBoolean(false);

    /** 排除的包名（逗号分隔，`com.foo.*` 前缀通配）。 */
    private static volatile String[] sExcluded = new String[0];

    private static Class<?> sArCls;              // com.android.server.wm.ActivityRecord
    private static Class<?> sWcCls;              // com.android.server.wm.WindowContainer
    private static Field sInfoField;             // ActivityRecord.info
    private static Field sPkgField;              // ActivityRecord.packageName
    private static Field sScreenOrientationField;// ActivityInfo.screenOrientation
    private static Method sGetWindowingMode;     // WindowContainer#getWindowingMode()
    private static Method sGetTask;              // ActivityRecord#getTask()
    private static Method sGetParent;            // WindowContainer#getParent()

    /**
     * 每次新活动创建时顺手让 Kotlin 侧刷新一次配置（{@code Cfg.reloadThrottled}，内部已节流 + 异步）。
     * 为什么必须有：system_server 不像 SystemUI 那样处处调 Cfg，不主动刷就只能等下一次
     * 「配置热路径」才认识新开关；而这条功能的开关正是用户刚在设置页点完就要生效的。
     */
    private static volatile Runnable sCfgTick;

    private static volatile boolean sInstalled;
    private static volatile boolean sFieldWarned;
    private static volatile boolean sModeWarned;

    /**
     * 被改写过的 ActivityRecord → 改写前的声明方向。
     * 开关关掉后由 {@link #restoreIfForced} 在方向计算路径（已持锁）上还原。
     * WeakHashMap：窗口对象释放后条目自动消失，不会长期持有 ActivityRecord。
     */
    private static final Map<Object, Integer> sForced = new WeakHashMap<>();
    /** {@link #sForced} 的近似大小，用于关闭状态下的超低开销短路（WeakHashMap 不保证精确）。 */
    private static volatile int sForcedCount = 0;

    private ForceOrient() {
    }

    // ==================================================================
    //  配置（Kotlin 侧 Cfg 推入）
    // ==================================================================

    /** 开关。只在真的变化时打一条日志，避免每次配置刷新都刷屏。 */
    public static void setEnabled(boolean on) {
        boolean prev = sEnable.getAndSet(on);
        if (prev == on) {
            return;
        }
        LogUtil.logAlways(TAG + (on
                ? "已开启：应用方向声明全部忽略，交给系统旋转策略"
                : "已关闭：被改写过的窗口会在下一次方向计算时还原成应用自己的声明"));
    }

    /** 排除名单：逗号分隔，支持 `com.foo.*` 前缀通配。 */
    public static void setExclude(String raw) {
        if (raw == null) {
            sExcluded = new String[0];
            return;
        }
        String[] parts = raw.split(",");
        int n = 0;
        String[] out = new String[parts.length];
        for (String s : parts) {
            String t = s.trim();
            if (!t.isEmpty()) {
                out[n++] = t;
            }
        }
        String[] trimmed = new String[n];
        System.arraycopy(out, 0, trimmed, 0, n);
        sExcluded = trimmed;
    }

    // ==================================================================
    //  安装（system_server，开机注入一次）
    // ==================================================================

    public static void install(final io.github.libxposed.api.XposedModule module, ClassLoader cl,
                               Runnable cfgTick) {
        sCfgTick = cfgTick;
        if (sInstalled) {
            LogUtil.logAlways(TAG + "已安装过，跳过重复安装");
            return;
        }
        try {
            sArCls = Class.forName("com.android.server.wm.ActivityRecord", false, cl);
            sWcCls = Class.forName("com.android.server.wm.WindowContainer", false, cl);
            sInfoField = sArCls.getField("info");
            sPkgField = sArCls.getField("packageName");
            sScreenOrientationField = Class.forName(
                    "android.content.pm.ActivityInfo", false, cl).getField("screenOrientation");
        } catch (Throwable t) {
            LogUtil.logAlways(TAG + "找不到 WMS 方向字段，功能不启用：" + t);
            return;
        }
        // 小窗豁免用到的三个方法：拿不到就退化成「不豁免」，并留一条日志（不静默）。
        sGetWindowingMode = findMethod(sWcCls, "getWindowingMode");
        sGetTask = findMethod(sArCls, "getTask");
        sGetParent = findMethod(sWcCls, "getParent");
        if (sGetWindowingMode == null) {
            LogUtil.logAlways(TAG + "WindowContainer 没有 getWindowingMode：小窗豁免不可用");
        }

        int n = 0;
        n += installRecordCtorHooks(module);
        n += installSetOverrideHook(module);
        n += installGetOverrideHook(module);
        n += installSetOrientationHook(module);
        n += installRecordRequestHook(module);
        n += installBinderRequestHook(module, cl);

        sInstalled = true;
        LogUtil.logAlways(TAG + "已安装 " + n + " 个方向 hook（开关=" + sEnable.get() + "）");
    }

    /** A. 新建 ActivityRecord：把 info.screenOrientation 与 override 字段一起钉死。 */
    private static int installRecordCtorHooks(final io.github.libxposed.api.XposedModule module) {
        int n = 0;
        int idx = 0;
        for (Constructor<?> c : sArCls.getDeclaredConstructors()) {
            final int id = idx++;
            try {
                module.hook(c)
                        .setPriority(XposedInterface.PRIORITY_HIGHEST)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("fo-ctor-" + id)
                        .intercept(chain -> {
                            Object r = chain.proceed();
                            Runnable tick = sCfgTick;
                            if (tick != null) {
                                tick.run();          // 节流 + 异步，见 Cfg.refreshAsync
                            }
                            if (sEnable.get()) {
                                forceRecord(chain.getThisObject());
                            }
                            return r;
                        });
                n++;
            } catch (Throwable t) {
                LogUtil.logAlways(TAG + "挂 ActivityRecord 构造器失败（#" + id + "）：" + t);
            }
        }
        return n;
    }

    /** B. setOverrideOrientation(int)：任何写入 override 的路径都改参数。 */
    private static int installSetOverrideHook(final io.github.libxposed.api.XposedModule module) {
        Method m = findMethod(sWcCls, "setOverrideOrientation", "int");
        if (m == null) {
            LogUtil.logAlways(TAG + "没有 WindowContainer#setOverrideOrientation(int)，跳过");
            return 0;
        }
        try {
            module.hook(m)
                    .setPriority(XposedInterface.PRIORITY_HIGHEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("fo-set-ov")
                    .intercept(chain -> {
                        if (sEnable.get() && isTarget(chain.getThisObject())) {
                            Object[] args = chain.getArgs().toArray();
                            args[0] = UNSPECIFIED;
                            return chain.proceed(args);
                        }
                        return chain.proceed();
                    });
            return 1;
        } catch (Throwable t) {
            LogUtil.logAlways(TAG + "挂 setOverrideOrientation 失败：" + t);
            return 0;
        }
    }

    /**
     * C. getOverrideOrientation()：目标活动恒返回 -1。
     * 这是方向计算的热路径 —— 命中时直接给值、不执行原方法（原方法只读字段，无副作用）。
     * 开关关闭时顺带把改写过的记录还原（这里已经处在 WM 锁内，是最安全的还原时机）。
     */
    private static int installGetOverrideHook(final io.github.libxposed.api.XposedModule module) {
        Method m = findMethod(sWcCls, "getOverrideOrientation");
        if (m == null) {
            LogUtil.logAlways(TAG + "没有 WindowContainer#getOverrideOrientation()，跳过");
            return 0;
        }
        try {
            module.hook(m)
                    .setPriority(XposedInterface.PRIORITY_HIGHEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("fo-get-ov")
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        if (sEnable.get()) {
                            return isTarget(self) ? UNSPECIFIED : chain.proceed();
                        }
                        if (sForcedCount > 0) {
                            restoreIfForced(self);
                        }
                        return chain.proceed();
                    });
            return 1;
        } catch (Throwable t) {
            LogUtil.logAlways(TAG + "挂 getOverrideOrientation 失败：" + t);
            return 0;
        }
    }

    /** D. setOrientation(int, WindowContainer)：ActivityRecord 的入口参数。 */
    private static int installSetOrientationHook(final io.github.libxposed.api.XposedModule module) {
        Method m = findMethod(sWcCls, "setOrientation", "int", "WindowContainer");
        if (m == null) {
            LogUtil.logAlways(TAG + "没有 WindowContainer#setOrientation(int, WindowContainer)，跳过");
            return 0;
        }
        try {
            module.hook(m)
                    .setPriority(XposedInterface.PRIORITY_HIGHEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("fo-set-or")
                    .intercept(chain -> {
                        if (sEnable.get() && isTarget(chain.getThisObject())) {
                            Object[] args = chain.getArgs().toArray();
                            args[0] = UNSPECIFIED;
                            return chain.proceed(args);
                        }
                        return chain.proceed();
                    });
            return 1;
        } catch (Throwable t) {
            LogUtil.logAlways(TAG + "挂 setOrientation 失败：" + t);
            return 0;
        }
    }

    /** E. ActivityRecord.setRequestedOrientation(int)：应用运行时请求（含系统内部转调）。 */
    private static int installRecordRequestHook(final io.github.libxposed.api.XposedModule module) {
        Method m = findMethod(sArCls, "setRequestedOrientation", "int");
        if (m == null) {
            LogUtil.logAlways(TAG + "没有 ActivityRecord#setRequestedOrientation(int)，跳过");
            return 0;
        }
        try {
            module.hook(m)
                    .setPriority(XposedInterface.PRIORITY_HIGHEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("fo-ar-req")
                    .intercept(chain -> {
                        if (sEnable.get() && isTarget(chain.getThisObject())) {
                            Object[] args = chain.getArgs().toArray();
                            args[0] = UNSPECIFIED;
                            return chain.proceed(args);
                        }
                        return chain.proceed();
                    });
            return 1;
        } catch (Throwable t) {
            LogUtil.logAlways(TAG + "挂 ActivityRecord#setRequestedOrientation 失败：" + t);
            return 0;
        }
    }

    /**
     * F. Binder 入口：{@code Activity.setRequestedOrientation} 最终落到 WMS 的那一层。
     *
     * <p>本机（OS4.0.15 / Android 17）反编译 services.jar 实测：
     * {@code ActivityTaskManagerService} 上**没有** {@code setRequestedOrientation(IBinder, int)}，
     * 真正的入口是 {@code ActivityClientController.setRequestedOrientation(IBinder, int)}。
     * 所以这里按「先 ActivityClientController，再（其它 ROM 的）ATMS」逐个试，
     * 找到哪个挂哪个、都找不到就只跳过这一条（E 那条 record 级 hook 仍然在）。
     *
     * <p>这条只能改参数、判断不了是哪个包（token → ActivityRecord 的解析在方法内部），
     * 所以排除名单对「应用主动调 {@code Activity.setRequestedOrientation}」这一条路径不生效。
     * 桌面/系统界面都不会主动请求方向，实际影响可忽略。
     */
    private static int installBinderRequestHook(final io.github.libxposed.api.XposedModule module,
                                                ClassLoader cl) {
        int n = 0;
        String[][] candidates = {
                {"com.android.server.wm.ActivityClientController", "fo-acc-req"},
                {"com.android.server.wm.ActivityTaskManagerService", "fo-atm-req"},
        };
        for (String[] cand : candidates) {
            try {
                Class<?> c = Class.forName(cand[0], false, cl);
                Method m = findMethod(c, "setRequestedOrientation", "IBinder", "int");
                if (m == null) {
                    LogUtil.logAlways(TAG + cand[0].substring(cand[0].lastIndexOf('.') + 1)
                            + "#setRequestedOrientation(IBinder, int) 不存在，跳过");
                    continue;
                }
                module.hook(m)
                        .setPriority(XposedInterface.PRIORITY_HIGHEST)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId(cand[1])
                        .intercept(chain -> {
                            if (sEnable.get()) {
                                Object[] args = chain.getArgs().toArray();
                                args[1] = UNSPECIFIED;
                                return chain.proceed(args);
                            }
                            return chain.proceed();
                        });
                n++;
            } catch (Throwable t) {
                LogUtil.logAlways(TAG + "挂 " + cand[0] + "#setRequestedOrientation 失败：" + t);
            }
        }
        return n;
    }

    // ==================================================================
    //  具体处理
    // ==================================================================

    /** 只处理本进程的 ActivityRecord，并且不在排除名单、不在小窗里。 */
    private static boolean isTarget(Object self) {
        if (self == null || sArCls == null || !sArCls.isInstance(self)) {
            return false;
        }
        return !isExcluded(self) && !isFreeform(self);
    }

    /** 改写一个 ActivityRecord：先记下声明方向，再钉成 -1。 */
    private static void forceRecord(Object record) {
        if (!isTarget(record)) {
            return;
        }
        try {
            Object info = sInfoField.get(record);
            if (info != null) {
                int declared = sScreenOrientationField.getInt(info);
                if (declared != UNSPECIFIED) {
                    synchronized (sForced) {
                        sForced.put(record, declared);
                        sForcedCount = sForced.size();
                    }
                }
                sScreenOrientationField.setInt(info, UNSPECIFIED);
            }
            setInt(record, "mOverrideOrientation", UNSPECIFIED);
            setInt(record, "mLastOrientation", UNSPECIFIED);
        } catch (Throwable t) {
            if (!sFieldWarned) {
                sFieldWarned = true;
                LogUtil.logAlways(TAG + "改写 ActivityRecord 失败（只报一次）：" + t);
            }
        }
    }

    /** 开关关闭后，把被改写过的记录还原成应用自己的声明。 */
    private static void restoreIfForced(Object record) {
        Integer declared;
        synchronized (sForced) {
            declared = sForced.remove(record);
            if (declared == null) {
                return;
            }
            sForcedCount = sForced.size();
        }
        try {
            Object info = sInfoField.get(record);
            if (info != null) {
                sScreenOrientationField.setInt(info, declared);
            }
            setInt(record, "mOverrideOrientation", declared);
            setInt(record, "mLastOrientation", declared);
            LogUtil.logAlways(TAG + "已还原 " + packageOf(record) + " → " + declared);
        } catch (Throwable t) {
            LogUtil.logAlways(TAG + "还原记录失败：" + packageOf(record) + " / " + t);
        }
    }

    private static void setInt(Object record, String field, int value) {
        try {
            Field f = sWcCls.getDeclaredField(field);
            f.setAccessible(true);
            f.setInt(record, value);
        } catch (Throwable t) {
            if (!sFieldWarned) {
                sFieldWarned = true;
                LogUtil.logAlways(TAG + "写不了 " + field + "（" + record.getClass().getName() + "）：" + t);
            }
        }
    }

    private static boolean isExcluded(Object record) {
        String[] ex = sExcluded;
        if (ex.length == 0) {
            return false;
        }
        String pkg = packageOf(record);
        if (pkg == null) {
            return false;
        }
        for (String e : ex) {
            if (e.endsWith("*")) {
                if (pkg.startsWith(e.substring(0, e.length() - 1))) {
                    return true;
                }
            } else if (e.equals(pkg)) {
                return true;
            }
        }
        return false;
    }

    private static String packageOf(Object record) {
        try {
            Object v = sPkgField.get(record);
            return v instanceof String ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 是否处在自由小窗里（windowingMode == 5）。
     *
     * <p>ActivityRecord 自己的 windowingMode 常常是 0（未定义，真正模式在 Task 上），
     * 所以先看自己、再看所在的 Task。README 里踩过的坑：想当然只读一层的值，
     * 会让豁免从第一次就失效。
     */
    private static boolean isFreeform(Object record) {
        return windowingMode(record) == WINDOWING_MODE_FREEFORM;
    }

    private static int windowingMode(Object record) {
        try {
            if (sGetWindowingMode != null) {
                Object own = sGetWindowingMode.invoke(record);
                if (own instanceof Integer && (Integer) own != 0) {
                    return (Integer) own;
                }
            }
            if (sGetTask != null && sGetWindowingMode != null) {
                Object task = sGetTask.invoke(record);
                if (task != null) {
                    Object mode = sGetWindowingMode.invoke(task);
                    if (mode instanceof Integer && (Integer) mode != 0) {
                        return (Integer) mode;
                    }
                }
            }
            // 再退一层：沿父容器往上找（ActivityRecord → Task → TaskFragment …）。
            // 不同 ROM 的 ActivityRecord 可能没有 getTask()，窗口模式只在 Task 上。
            Object parent = record;
            for (int i = 0; i < 4 && parent != null; i++) {
                Object p = sGetParent != null ? sGetParent.invoke(parent) : null;
                if (p == null) {
                    break;
                }
                Object mode = sGetWindowingMode != null ? sGetWindowingMode.invoke(p) : null;
                if (mode instanceof Integer && (Integer) mode != 0) {
                    return (Integer) mode;
                }
                parent = p;
            }
        } catch (Throwable t) {
            if (!sModeWarned) {
                sModeWarned = true;
                LogUtil.logAlways(TAG + "读不到窗口模式，小窗豁免退化为不豁免：" + t);
            }
        }
        return 0;
    }

    // ==================================================================
    //  反射工具
    // ==================================================================

    /**
     * 按名字 + 参数简单名找方法，**沿继承链向上找**。
     *
     * <p>为什么不能只查一层：{@code getWindowingMode()} 声明在
     * {@code ConfigurationContainer} 上（{@code WindowContainer} 的父类），
     * 只查 {@code WindowContainer.getDeclaredMethods()} 永远找不到 ——
     * 那样小窗豁免会从第一版起就是死的（而且不报错）。
     */
    private static Method findMethod(Class<?> c, String name, String... paramSimpleNames) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (!m.getName().equals(name)) {
                    continue;
                }
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length != paramSimpleNames.length) {
                    continue;
                }
                boolean ok = true;
                for (int i = 0; i < ps.length; i++) {
                    String simple = ps[i].isPrimitive() ? ps[i].getName() : ps[i].getSimpleName();
                    if (!simple.equals(paramSimpleNames[i])) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    return m;
                }
            }
        }
        return null;
    }
}
