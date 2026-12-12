package com.abel.os4freeformx

import android.util.Log
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicInteger

/**
 * 轻量日志，两条通道分开限流（2026-11-03）。
 *
 * - `always`：里程碑日志。Xposed 面板 + logcat 双写，**两条通道各自有上限**。
 *   历史问题：logcat 侧曾无条件写，热路径日志会无限增长，把
 *   `/data/adb/lspd/log/verbose_*.log` 刷到几 MB（实测单模块占 78%）。
 * - `v`：详细日志，仅 logcat，受设置项「记录详细日志」（`Cfg.log`，默认关）控制。
 *   探针、逐事件（MotionEvent / 每次方法调用）之类的高频日志一律走这里。
 * - `once`：同一 key 全进程只记一条，适合"只想知道发生过一次"的场景。
 *
 * ## 开关怎么读到（2026-12-11 用户要求：不要观察者 / 不要常驻 / 不要轮询）
 *
 * 唯一真源是系统设置 `ffx_enable_log`，**在真正要写日志的那一刻现读**：
 * - [always]：先读一次再决定要不要写。里程碑日志是"有事发生"才有的，频度很低；
 *   同一 [READ_GAP_MS] 内的多次写共用一次读（这是去重，不是定时器 —— 没有线程、没有 handler、没有循环）。
 * - [v]：**只读内存里的结果，不做任何 IPC**。它跑在传感器线程 / 手势帧回调上，
 *   一次系统设置读取就是一次 binder，每秒几十次会把热路径拖垮（本项目历史上 SystemUI 被这样拖到 ANR 过）。
 *   所以 v 的开关由最近一次 [always] 或显式 [refreshNow] 读到的值决定。
 * - 需要"这一折开始就按最新设置记"的地方（[FoldSplitTrigger] 进入折叠判定时）显式调一次 [refreshNow]。
 *
 * 代价（明确写在这里，别当 bug）：开关改完不会"立刻"翻，而是**下一次有日志事件时**生效；
 * 手机完全静止时既没有事件也没有日志，所以看不出差别。
 */
object Logx {
    /** Xposed 面板上限（LSPosed 界面按行渲染，过大会卡）。 */
    private const val MAX_XPOSED_LINES = 4000

    /** logcat 上限：verbose 日志是 logcat 镜像，不限流会把 lspd 日志刷到几 MB。 */
    private const val MAX_LOGCAT_LINES = 8000

    /**
     * 同一次"要写日志"里的读设置去重窗口。
     *
     * <p>不是轮询也不是缓存失效机制：只有当有日志要写、且距上次读超过这么久，才会再读一次。
     */
    private const val READ_GAP_MS = 200L

    private val lines = AtomicInteger(0)
    @Volatile private var mod: XposedModule? = null

    /** 最近一次读到的开关值。 */
    @Volatile var verbose: Boolean = Constants.DEF_ENABLE_LOG
        private set

    @Volatile private var lastReadMs = 0L

    fun attach(m: XposedModule) {
        mod = m
    }

    /**
     * 现读一次「记录详细日志」。给"必须当次就按最新值记"的地方用（低频）。
     *
     * <p>读设置要 IPC，别放在逐帧/逐样本的路径上；高频路径只读 [verbose]。
     */
    fun refreshNow() {
        lastReadMs = android.os.SystemClock.uptimeMillis()
        val cr = runCatching { AppCtx.get()?.contentResolver }.getOrNull() ?: return
        // Store 内部已兜住 SecurityException（早期 Context 包名是 android 时会拒），失败就沿用旧值
        val v = runCatching { Store.getBool(cr, Constants.K_ENABLE_LOG, Constants.DEF_ENABLE_LOG) }
            .getOrDefault(verbose)
        verbose = v
    }

    /** 按需读：距上次读不足 [READ_GAP_MS] 就直接用内存里的值。 */
    private fun enabled(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastReadMs >= READ_GAP_MS) refreshNow()
        return verbose
    }

    fun always(msg: String) {
        // ★ 2026-11-24：日志开关关闭时**零开销**——不写 logcat、不写 Xposed 日志。
        // ★ 2026-12-11：开关不再靠监听/轮询同步，改为在这里现读（见类注释）。
        if (!enabled()) return
        val n = lines.incrementAndGet()
        when {
            n <= MAX_XPOSED_LINES -> runCatching { mod?.log(Log.INFO, Constants.TAG, msg) }
            n == MAX_XPOSED_LINES + 1 -> runCatching {
                mod?.log(Log.INFO, Constants.TAG, "…Xposed 日志达 $MAX_XPOSED_LINES 条上限，后续仅剩 logcat")
            }
        }
        when {
            n <= MAX_LOGCAT_LINES -> runCatching { Log.i(Constants.TAG, msg) }
            n == MAX_LOGCAT_LINES + 1 -> runCatching {
                Log.i(Constants.TAG, "…logcat 日志达 $MAX_LOGCAT_LINES 条上限，本进程后续静默（重启进程恢复）")
            }
        }
    }

    fun v(msg: String) {
        if (!verbose) return
        runCatching { Log.d(Constants.TAG, msg) }
    }

    private val onceKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** once 语义：同一 key 全进程只记一条，避免热路径刷日志。 */
    fun once(key: String, msg: String) {
        if (onceKeys.add(key)) always(msg)
    }

    fun e(msg: String, t: Throwable? = null) {
        if (!enabled()) return
        runCatching { Log.e(Constants.TAG, msg, t) }
        runCatching { mod?.log(Log.ERROR, Constants.TAG, if (t == null) msg else "$msg: $t") }
    }
}
