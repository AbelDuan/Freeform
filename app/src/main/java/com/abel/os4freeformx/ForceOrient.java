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
 * <h2>例外名单（每应用两档策略）</h2>
 * 名单存在设置项 {@code ignore_orientation_exclude}，逗号分隔，支持 {@code com.foo.*} 前缀通配：
 * <pre>
 *   com.foo.app=1      锁竖屏（竖屏族内跟随旋转：正竖 ↔ 倒竖）
 *   com.foo.app=2      锁横屏（横屏族内跟随旋转：左横 ↔ 右横）
 * </pre>
 * 不在名单的应用一律跟随系统旋转策略。设置页「例外应用」选择器（搜索 + 每行两档，
 * 见 ExcludePickActivity）。
 *
 * <p>为什么不是"排除/不排除"两态、也不保留"跟随应用声明"：很多应用（游戏启动壳、信息流、
 * 浏览器）的启动 Activity 根本没有声明方向，「不干预」= 跟随传感器，用户看到的仍然是
 * "跟着系统转"。用户 2026-12-13 定稿：名单里只保留"锁横"与"锁竖"两档。
 *
 * <p>桌面（{@code com.miui.home}）与系统界面（{@code com.android.systemui}）硬编码豁免
 * （{@link #ALWAYS_FREE}），不占用户名单 —— 它们在横屏下各自有自己的布局策略，锁了只会错位。
 *
 * <p>名单是**活的**：应用刚被勾进名单时，{@link #releaseIfNotForced} 会在下一次方向计算
 * 把已经被改写过的声明还原（不用杀进程、也不用重启）。
 *
 * <p>⚠️ 全部通过反射操作 {@code com.android.server.wm.*}，编译期只依赖 android.jar；
 * 任何一个 hook 找不到方法都只跳过自己，不影响其它 hook，也不会碰 Context / prefs
 * （开关由 Kotlin 侧 {@code Cfg} 在刷新配置时推进来）。
 */
public final class ForceOrient {

    private static final String TAG = "[跟随系统旋转]";

    /** SCREEN_ORIENTATION_UNSPECIFIED：交给系统旋转策略。 */
    private static final int UNSPECIFIED = -1;

    /**
     * SCREEN_ORIENTATION_USER_PORTRAIT（ActivityInfo 里是 @hide，值固定 12）。
     *
     * <p>语义正是"锁在竖屏这一族、族内跟随系统旋转"：自动旋转开着时可以在
     * 正竖（0°）与倒竖（180°）之间翻，用户开了旋转锁就固定在他锁的那个竖屏方向。
     * 用 {@code PORTRAIT(1)} 会连倒竖都禁掉 —— 那不是用户要的。
     */
    private static final int USER_PORTRAIT = 12;

    /**
     * SCREEN_ORIENTATION_USER_LANDSCAPE = **11**（@hide）。
     *
     * <p>锁在横屏这一族，族内跟随系统旋转（左横 ↔ 右横）；用户开了旋转锁就固定在他锁的方向。
     *
     * <p>⚠️ 别再写 14：`ActivityInfo` 里 **14 是 `SCREEN_ORIENTATION_LOCKED`**（锁定当前方向），
     * 不是 USER_LANDSCAPE。2026-12-13 真机踩过：写成 14 之后 dumpsys 显示
     * `overrideOrientation=SCREEN_ORIENTATION_LOCKED`，竖着打开游戏就锁成竖屏。
     * 正确值来自 `android.jar` 的 `javap -constants`：
     * USER_LANDSCAPE=11、USER_PORTRAIT=12、FULL_USER=13、LOCKED=14。
     */
    private static final int USER_LANDSCAPE = 11;

    /** 名单项的策略：锁竖屏（族内双向跟随）。 */
    private static final int POLICY_PORTRAIT = 1;
    /** 名单项的策略：锁横屏（族内双向跟随）。 */
    private static final int POLICY_LANDSCAPE = 2;

    /**
     * 永远不参与强制/锁定的包（写死在代码里，不占用户名单）。
     *
     * <p>桌面与系统界面在横屏下各自有一套布局（桌面网格、状态栏/手势栏），
     * 被锁成某个朝向只会错位；它们本来就该跟着屏幕走。用户名单里只放"要锁的应用"。
     */
    private static final String[] ALWAYS_FREE = {"com.miui.home", "com.android.systemui"};

    /** android.app.WindowConfiguration.WINDOWING_MODE_FREEFORM：自由小窗。 */
    private static final int WINDOWING_MODE_FREEFORM = 5;

    /** android.app.WindowConfiguration.WINDOWING_MODE_UNDEFINED：容器没给出模式。 */
    private static final int WINDOWING_MODE_UNDEFINED = 0;

    /** 开关。由 Cfg 每次刷新配置时同步；关闭时所有 hook 直接放行。 */
    public static final AtomicBoolean sEnable = new AtomicBoolean(false);

    /**
     * 例外名单快照（2026-12-12 改为不可变快照 + HashSet）。
     *
     * <p>原来是 `String[]` 逐个 equals/前缀比较：名单只有桌面与系统界面两项时无所谓，
     * 但例外列表现在由用户在设置页**多选**（游戏、相机这些，几十个很常见），
     * 而 {@link #forcedOrientationOf} 处在方向计算的热路径上（每次布局/窗口变化都会走），
     * 逐条比较会随名单线性变慢。这里换成「精确包名 HashSet + 前缀数组」，
     * 并且整份快照是一次性原子替换 —— 热路径不会读到"清空到一半"的中间态。
     */
    private static final class Excl {
        final java.util.HashMap<String, Integer> exact;
        final String[] prefixes;
        final int[] prefixPolicies;

        Excl(java.util.HashMap<String, Integer> exact, String[] prefixes, int[] prefixPolicies) {
            this.exact = exact;
            this.prefixes = prefixes;
            this.prefixPolicies = prefixPolicies;
        }

        boolean isEmpty() {
            return exact.isEmpty() && prefixes.length == 0;
        }

        /**
         * @return 该包的策略（{@link #POLICY_PORTRAIT} / {@link #POLICY_LANDSCAPE}），
         *         {@code null} 表示**不在名单里**。
         */
        Integer policyOf(String pkg) {
            if (pkg == null) {
                return null;
            }
            Integer p = exact.get(pkg);
            if (p != null) {
                return p;
            }
            for (int i = 0; i < prefixes.length; i++) {
                if (pkg.startsWith(prefixes[i])) {
                    return prefixPolicies[i];
                }
            }
            return null;
        }

        int count(int policy) {
            int n = 0;
            for (Integer v : exact.values()) {
                if (v != null && v == policy) {
                    n++;
                }
            }
            for (int v : prefixPolicies) {
                if (v == policy) {
                    n++;
                }
            }
            return n;
        }
    }

    private static final Excl EXCL_EMPTY = new Excl(new java.util.HashMap<String, Integer>(), new String[0], new int[0]);

    private static volatile Excl sExcl = EXCL_EMPTY;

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
     * 被改写过的 ActivityRecord → 改写前的原始值快照
     * `[info.screenOrientation, mOverrideOrientation, mLastOrientation]`。
     *
     * <p>存三个值而不是只存声明方向：例外名单是用户在界面上随手改的，
     * 「刚勾上游戏 → 立刻要恢复」会经常发生，还原必须落回**改写前**的字段值
     * （`mOverrideOrientation` 原始值常是 -2「未设置」，不是 -1，两者语义不同）。
     *
     * <p>开关关掉、或应用被加进例外名单时，由 {@link #restoreIfForced}
     * 在方向计算路径（已持 WM 锁）上还原。
     * WeakHashMap：窗口对象释放后条目自动消失，不会长期持有 ActivityRecord。
     */
    private static final Map<Object, int[]> sForced = new WeakHashMap<>();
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

    /**
     * 例外名单：逗号分隔，支持 `com.foo.*` 前缀通配。
     *
     * <p>整份名单被编译成不可变快照后原子替换 —— hook 每次进来读一次快照，
     * 不会读到"清空到一半"的中间态，也不需要加锁。
     */
    public static void setExclude(String raw) {
        java.util.HashMap<String, Integer> exact = new java.util.HashMap<>();
        java.util.ArrayList<String> prefixes = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> prefixPolicies = new java.util.ArrayList<>();
        int ignored = 0;
        if (raw != null) {
            for (String item : raw.split(",")) {
                String t = item.trim();
                if (t.isEmpty()) {
                    continue;
                }
                // 只认两种写法：`pkg=1`（锁竖屏）/ `pkg=2`（锁横屏）。
                // 裸包名（旧版本里表示"跟随应用声明"）不再是一个策略 —— 用户 2026-12-13 明确要求
                // 名单里只有横/竖两档，所以裸包名按"无效项"跳过并计数，日志里报出来。
                int eq = t.lastIndexOf('=');
                Integer v = eq > 0 ? parsePolicy(t.substring(eq + 1).trim()) : null;
                if (v == null) {
                    ignored++;
                    continue;
                }
                t = t.substring(0, eq).trim();
                if (t.isEmpty()) {
                    continue;
                }
                int policy = v;
                if (t.endsWith("*")) {
                    String pre = t.substring(0, t.length() - 1);
                    if (!pre.isEmpty()) {
                        prefixes.add(pre);
                        prefixPolicies.add(policy);
                    }
                } else {
                    exact.put(t, policy);
                }
            }
        }
        Excl prev = sExcl;
        int[] pp = new int[prefixPolicies.size()];
        for (int i = 0; i < pp.length; i++) {
            pp[i] = prefixPolicies.get(i);
        }
        sExcl = new Excl(exact, prefixes.toArray(new String[0]), pp);
        if (!prev.exact.equals(sExcl.exact)
                || !java.util.Arrays.equals(prev.prefixes, sExcl.prefixes)
                || !java.util.Arrays.equals(prev.prefixPolicies, sExcl.prefixPolicies)) {
            LogUtil.logAlways(TAG + "例外名单更新：锁竖屏 " + sExcl.count(POLICY_PORTRAIT)
                    + " 个 / 锁横屏 " + sExcl.count(POLICY_LANDSCAPE) + " 个"
                    + (ignored > 0 ? "（忽略无效项 " + ignored + " 条）" : ""));
        }
    }

    /** 把名单里的策略写成数字后解析回来；认不出的写法一律当成「跟随应用声明」。 */
    private static Integer parsePolicy(String raw) {
        if (raw == null) {
            return null;
        }
        switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "1":
            case "portrait":
                return POLICY_PORTRAIT;
            case "2":
            case "landscape":
                return POLICY_LANDSCAPE;
            default:
                return null;
        }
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
            // 系统类字段同样要放开访问（hidden API 在本环境已被 LSPosed 绕过，这里只是反射层面的可访问性）
            for (Field f : new Field[]{sInfoField, sPkgField, sScreenOrientationField}) {
                f.setAccessible(true);
            }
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
                                Integer want = forcedOrientationOf(chain.getThisObject());
                                if (want != null) {
                                    applyForced(chain.getThisObject(), want);
                                }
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
                        if (sEnable.get()) {
                            Integer want = forcedOrientationOf(chain.getThisObject());
                            if (want != null) {
                                Object[] args = chain.getArgs().toArray();
                                args[0] = want;
                                return chain.proceed(args);
                            }
                            releaseIfNotForced(chain.getThisObject());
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
                            Integer want = forcedOrientationOf(self);
                            if (want != null) {
                                return want;          // 直接给值，不执行原方法（原方法只读字段）
                            }
                            // 策略是「不干预」（名单里跟随声明 / 小窗 / 名单外）：
                            // 把之前改写过的声明还回去，再交给系统算
                            releaseIfNotForced(self);
                            return chain.proceed();
                        }
                        if (sForcedCount > 0) {
                            // 总开关关掉：被改写过的**全部**还原（不限于名单）
                            restoreIfForced(self, "开关已关闭");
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
                        if (sEnable.get()) {
                            Integer want = forcedOrientationOf(chain.getThisObject());
                            if (want != null) {
                                Object[] args = chain.getArgs().toArray();
                                args[0] = want;
                                return chain.proceed(args);
                            }
                            releaseIfNotForced(chain.getThisObject());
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
                        if (sEnable.get()) {
                            Integer want = forcedOrientationOf(chain.getThisObject());
                            if (want != null) {
                                Object[] args = chain.getArgs().toArray();
                                args[0] = want;
                                return chain.proceed(args);
                            }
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

    /**
     * 这个活动应该被钉在哪个方向 —— **整个功能的唯一判定点**。
     *
     * @return 要写进 {@code mOverrideOrientation} / {@code info.screenOrientation} 的值；
     *         {@code null} 表示**不干预**（让应用/系统自己决定）
     *
     * <p>两档策略（名单见设置项 {@code ignore_orientation_exclude}）：
     * <ul>
     *   <li>不在名单 → {@link #UNSPECIFIED}：跟随系统旋转策略（自动旋转/旋转锁）；</li>
     *   <li>{@code pkg=1} 锁竖屏 → {@link #USER_PORTRAIT}：竖屏这一族内跟随旋转（正竖 ↔ 倒竖）；</li>
     *   <li>{@code pkg=2} 锁横屏 → {@link #USER_LANDSCAPE}：横屏这一族内跟随旋转（左横 ↔ 右横）；</li>
     *   <li>桌面 / 系统界面（{@link #ALWAYS_FREE}）→ 永远不碰。</li>
     * </ul>
     *
     * <p>为什么用 {@code USER_*} 而不是 {@code PORTRAIT(1)} / {@code SENSOR_LANDSCAPE(6)}：
     * 用户要的是"锁在横屏/竖屏这一族里，族内仍然跟着屏幕转，并且尊重系统的旋转锁"。
     * {@code USER_PORTRAIT/USER_LANDSCAPE} 正是这个语义 —— WMS 在用户没锁旋转时把它当
     * SENSOR 处理（族内双向跟随），锁了旋转就固定在他锁的那个方向。
     * {@code PORTRAIT(1)} 连倒竖都禁掉；{@code SENSOR_LANDSCAPE(6)} 又完全无视旋转锁。
     */
    private static Integer forcedOrientationOf(Object record) {
        if (record == null || sArCls == null || !sArCls.isInstance(record)) {
            return null;
        }
        if (isFreeform(record)) {
            // 小窗有自己的方向锁，永远不碰 —— 但**必须留痕**：这条判断曾经因为读错了层级
            // （record 的 windowingMode 残留 FREEFORM，而 Task 已是 fullscreen）把全屏应用
            // 也一起放过，表现就是"开了跟随系统旋转，某个应用死活不转"，日志里什么都没有。
            // 每个包只记一次，热路径不会刷屏。
            debugSkipOnce(packageOf(record), record);
            return null;
        }
        String pkg = packageOf(record);
        if (isAlwaysFree(pkg)) {
            return null;          // 桌面 / 系统界面：跟着屏幕走，锁了只会错位
        }
        Integer policy = sExcl.policyOf(pkg);
        if (policy == null) {
            return UNSPECIFIED;   // 不在名单 → 跟随系统旋转
        }
        return policy == POLICY_PORTRAIT ? USER_PORTRAIT : USER_LANDSCAPE;
    }

    /** 已被「小窗豁免」放过一次的包（诊断日志用，避免热路径刷屏）。 */
    private static final java.util.Set<String> sSkipLogged =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    /**
     * 被小窗豁免跳过时记一条：包名 + Task 模式 + record 自己的模式。
     *
     * <p>这条日志是排查"应用不跟随系统旋转"的第一手证据：如果某个全屏应用的
     * recordMode=5 而 taskMode=1，就是记录陈旧（本版已按 Task 判定，不会再跳过）。
     */
    private static void debugSkipOnce(String pkg, Object record) {
        String key = pkg == null ? "<null>" : pkg;
        if (!sSkipLogged.add(key)) {
            return;
        }
        LogUtil.logAlways(TAG + "跳过（小窗）：" + key
                + " taskMode=" + taskWindowingMode(record)
                + " recordMode=" + windowingMode(record));
    }

    /** 桌面与系统界面永远不参与（见 {@link #ALWAYS_FREE}）。 */
    private static boolean isAlwaysFree(String pkg) {
        if (pkg == null) {
            return false;
        }
        for (String p : ALWAYS_FREE) {
            if (p.equals(pkg)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 把方向钉到 [want]：先记下原始值（只记第一次），再写三个字段。
     *
     * <p>只记第一次很关键 —— 同一个 record 会被反复改写（每次方向计算都可能进 hook），
     * 若每次都重新记快照，记下的就变成"已经被改过的值"，以后还原不回去。
     */
    private static void applyForced(Object record, int want) {
        try {
            synchronized (sForced) {
                if (!sForced.containsKey(record)) {
                    Object info = sInfoField.get(record);
                    int declared = info != null ? sScreenOrientationField.getInt(info) : UNREADABLE;
                    sForced.put(record, new int[]{
                            declared,
                            readInt(record, "mOverrideOrientation"),
                            readInt(record, "mLastOrientation")});
                    sForcedCount = sForced.size();
                }
            }
            Object info = sInfoField.get(record);
            if (info != null) {
                sScreenOrientationField.setInt(info, want);
            }
            setInt(record, "mOverrideOrientation", want);
            setInt(record, "mLastOrientation", want);
        } catch (Throwable t) {
            if (!sFieldWarned) {
                sFieldWarned = true;
                LogUtil.logAlways(TAG + "改写 ActivityRecord 失败（只报一次）：" + t);
            }
        }
    }

    /**
     * 把被改写过的记录还原成**改写前**的样子。
     *
     * @param why 还原原因（总开关关闭 / 进入例外名单 / 进小窗），只用于日志
     */
    private static void restoreIfForced(Object record, String why) {
        int[] snap;
        synchronized (sForced) {
            snap = sForced.remove(record);
            if (snap == null) {
                return;
            }
            sForcedCount = sForced.size();
        }
        try {
            Object info = sInfoField.get(record);
            if (info != null) {
                sScreenOrientationField.setInt(info, snap[0]);
            }
            setInt(record, "mOverrideOrientation", snap[1]);
            setInt(record, "mLastOrientation", snap[2]);
            LogUtil.logAlways(TAG + "已还原 " + packageOf(record) + " 的方向声明 → " + snap[0]
                    + "（" + why + "）");
        } catch (Throwable t) {
            LogUtil.logAlways(TAG + "还原记录失败：" + packageOf(record) + " / " + t);
        }
    }

    private static int readInt(Object record, String field) {
        try {
            Field f = sWcCls.getDeclaredField(field);
            f.setAccessible(true);
            return f.getInt(record);
        } catch (Throwable t) {
            return UNREADABLE;
        }
    }

    /** 读不到字段时的哨兵：与任何真实枚举值都不冲突，还原时据此跳过写入。 */
    private static final int UNREADABLE = Integer.MIN_VALUE;

    private static void setInt(Object record, String field, int value) {
        if (value == UNREADABLE) {
            return;   // 改写前就没读到这个字段 → 还原时也不动它
        }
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

    /**
     * 当前策略是「不干预」时，把之前改写过的声明**当场**还回去。
     *
     * <p>为什么必须有这一步（2026-12-12 真机踩到）：改写只发生在
     * {@code ActivityRecord} 构造时，而 task 复用**不会**重建 record —— 用户把金铲铲
     * 加进名单之前它就开着，record 上的 {@code info.screenOrientation} 仍是当初被钉成的
     * {@code -1}，于是「加了名单却还是竖屏」，直到那个 Activity 被销毁重建。
     * 这里在方向计算路径（已持 WM 锁）补一条对称的还原：名单改了以后，切回那个应用就恢复。
     */
    private static void releaseIfNotForced(Object self) {
        if (sForcedCount == 0 || self == null || sArCls == null || !sArCls.isInstance(self)) {
            return;
        }
        // 只在这个活动**当前不该被钉**时才走到这里（小窗 / 桌面与系统界面）。
        // 从"锁横屏"改成"从名单删除"的情况不算：那时 want 是 UNSPECIFIED，会被直接改写。
        if (forcedOrientationOf(self) == null) {
            restoreIfForced(self, "不再参与强制（小窗或系统豁免）");
        }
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
     * <p><b>2026-12-14 修正（夸克实测）</b>：原来的顺序是"先看 record 自己、再看 Task"，
     * 结果倒过来了 —— 一个曾经以小窗打开、后来被拖成/被系统还原成全屏的 Activity，
     * 它 record 上的 {@code mWindowingMode} 仍会停在 {@code FREEFORM}，而 Task 早就是
     * {@code fullscreen}。于是 {@link #forcedOrientationOf} 把它当小窗整条放过，
     * 应用就被 MIUI 自己锁回竖屏：真机证据（夸克，显示已横屏时）
     * <pre>
     *   overrideOrientation=SCREEN_ORIENTATION_PORTRAIT
     *   requestedOrientation=SCREEN_ORIENTATION_UNSPECIFIED
     *   mOriginScreenOrientation=SCREEN_ORIENTATION_UNSPECIFIED
     *   mDisplayContent=Display{#0 ... ROTATION_0}   ← 整个屏幕被它拉回竖屏
     * </pre>
     * 同机酷安（同样的 manifest 不声明方向）能正常横过来，差别只在 Task 的窗口模式。
     *
     * <p>现在以 **Task 的窗口模式为准**（那才是用户看到的形态），只有在拿不到 Task 时
     * 才退回到 record 自己的值。
     */
    private static boolean isFreeform(Object record) {
        int taskMode = taskWindowingMode(record);
        if (taskMode != WINDOWING_MODE_UNDEFINED) {
            return taskMode == WINDOWING_MODE_FREEFORM;
        }
        return windowingMode(record) == WINDOWING_MODE_FREEFORM;
    }

    /**
     * 所在 Task 的窗口模式；拿不到返回 {@link #WINDOWING_MODE_UNDEFINED}(0)。
     *
     * <p>不用 {@link #windowingMode}：那是"先 record 再 task"的兜底链，
     * 这里要的是**只看 Task**，用来判断用户当前看到的形态。
     */
    private static int taskWindowingMode(Object record) {
        try {
            if (sGetTask != null && sGetWindowingMode != null) {
                Object task = sGetTask.invoke(record);
                if (task != null) {
                    Object mode = sGetWindowingMode.invoke(task);
                    if (mode instanceof Integer) {
                        return (Integer) mode;
                    }
                }
            }
        } catch (Throwable t) {
            if (!sModeWarned) {
                sModeWarned = true;
                LogUtil.logAlways(TAG + "读不到 Task 窗口模式（只报一次）：" + t);
            }
        }
        return WINDOWING_MODE_UNDEFINED;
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
                    // ⚠️ 必须 setAccessible：`ActivityRecord.getTask()` 这类方法在 AOSP 里是包内可见，
                    // 不放开就地 invoke 会抛 IllegalAccessException（2026-12-13 真机日志）——
                    // 表现为"读不到窗口模式 → 小窗豁免退化为不豁免"，而且只在日志里冒一次。
                    try {
                        m.setAccessible(true);
                        return m;
                    } catch (Throwable t) {
                        LogUtil.logAlways(TAG + "方法不可访问（反射被拒），按不存在处理：" + m + " / " + t);
                        return null;
                    }
                }
            }
        }
        return null;
    }
}
