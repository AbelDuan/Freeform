package com.abel.os4freeformx

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import java.util.concurrent.Executors

/**
 * 模块 App 侧的配置读写。
 *
 * 存储位置是 **Settings.System**（见 [Store]），键统一 `ffx_` 前缀。
 *
 * ## 写入为什么走 root（2026-12-12 修正）
 *
 * 普通应用**写不进** `Settings.System` 的私有键：Android 14+ 的 `SettingsProvider`
 * 直接抛 `IllegalArgumentException: You cannot keep your settings in the secure settings.`，
 * 本机（HyperOS 4 / Android 17）实测 bool / int / string、长值短值全被拒。
 * 也就是说在此之前，设置页每个开关"点了就生效"只是改了进程内内存 —— **落盘一直失败**，
 * 只是绝大多数默认值恰好等于用户选择，所以没人发现。
 *
 * 现在统一走 [Store.putViaSu]（KernelSU 已授权本 App 的 root），并且**写完回读校验**：
 * 读回来跟要写的一样才算成功，调用方（设置页）据 [onResult] 明确提示用户，
 * 不再出现"界面显示已保存、实际没写进去"。
 *
 * ## 线程模型
 *
 * `su` 是一次进程 fork，几十到几百毫秒，不能放在点击回调和 SeekBar 拖动里同步做，
 * 所以统一丢到单线程池。滑块那种高频写用 [pending] 去抖：同一个键只落最后那个值。
 */
object AppPrefs {

    private const val TAG = "OS4FreeFromX"

    private val pool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "os4ffx-save").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    /** 键 → 待写入的最新值（滑块去抖用；null 表示删除）。 */
    private val pending = HashMap<String, String?>()

    // ---------------------------------------------------------------- 写

    fun putString(ctx: Context, key: String, value: String, onResult: ((Boolean) -> Unit)? = null) =
        write(ctx, key, value, onResult)

    fun putBoolean(ctx: Context, key: String, value: Boolean, onResult: ((Boolean) -> Unit)? = null) =
        write(ctx, key, if (value) "1" else "0", onResult)

    fun putInt(ctx: Context, key: String, value: Int, onResult: ((Boolean) -> Unit)? = null) =
        write(ctx, key, value.toString(), onResult)

    fun putFloat(ctx: Context, key: String, value: Float, onResult: ((Boolean) -> Unit)? = null) =
        write(ctx, key, value.toString(), onResult)

    /** 删除一个键（= 回到默认值）。 */
    fun remove(ctx: Context, key: String, onResult: ((Boolean) -> Unit)? = null) =
        write(ctx, key, null, onResult)

    /**
     * 写入的唯一入口：排队 → root 写 → 回读校验 → 主线程回调。
     *
     * 回读用的是**同一个 ContentResolver**（读不受限），所以这里的 true/false
     * 表示"系统设置库里现在确实是这个值"，而不是"命令退出码为 0"。
     */
    private fun write(ctx: Context, key: String, value: String?, onResult: ((Boolean) -> Unit)?) {
        val app = ctx.applicationContext ?: ctx
        synchronized(pending) { pending[key] = value }
        pool.execute {
            // 去抖：排队期间同一个键又被改过，就以最新的为准，旧值不写
            val latest = synchronized(pending) {
                if (pending[key] != value) return@execute
                value
            }
            val ok = runCatching { Store.putViaSu(key, latest) }.getOrDefault(false)
            val readBack = ok && runCatching {
                Store.getString(app.contentResolver, key, null) == latest
            }.getOrDefault(false)
            val done = ok && readBack
            if (!done) {
                Log.w(TAG, "保存失败：" + Store.name(key) + " ← " + latest + "（命令=" + ok
                        + " 回读=" + readBack + "）")
            }
            if (onResult != null) main.post { onResult(done) }
        }
    }

    // ---------------------------------------------------------------- 读

    fun getString(ctx: Context, key: String): String? = runCatching {
        Store.getString(ctx.contentResolver, key, null)
    }.getOrNull()

    fun getBoolean(ctx: Context, key: String, def: Boolean): Boolean =
        runCatching { Store.getBool(ctx.contentResolver, key, def) }.getOrDefault(def)

    fun getInt(ctx: Context, key: String, def: Int): Int =
        runCatching { Settings.System.getInt(ctx.contentResolver, Store.name(key), def) }.getOrDefault(def)

    fun getFloat(ctx: Context, key: String, def: Float): Float =
        runCatching { Store.getFloat(ctx.contentResolver, key, def) }.getOrDefault(def)

    /**
     * 把旧版 SharedPreferences（CE + DE）里的配置一次性导入 Settings.System。
     * 幂等：用 [Store.KEY_MIGRATED] 标记，导入过就直接返回。
     *
     * 同步执行（只在设置页打开时跑一次，几十毫秒级），写入同样走 root 通道。
     *
     * 返回是否真的做了迁移（hook 侧据此决定要不要再走 Provider 兜底迁移）。
     */
    fun migrateIfNeeded(ctx: Context): Boolean {
        if (Store.has(ctx.contentResolver, Store.KEY_MIGRATED)) return false
        val merged = LinkedHashMap<String, Any?>()
        runCatching {
            ctx.createDeviceProtectedStorageContext()
                .getSharedPreferences(Constants.PREFS_CFG, Context.MODE_PRIVATE)
        }.getOrNull()?.all?.let { merged.putAll(it) }
        runCatching {
            ctx.getSharedPreferences(Constants.PREFS_CFG, Context.MODE_PRIVATE)
        }.getOrNull()?.all?.let { merged.putAll(it) }
        merged.forEach { (k, v) ->
            when (v) {
                is Boolean -> Store.putViaSu(k, if (v) "1" else "0")
                is String -> Store.putViaSu(k, v)
                is Int -> Store.putViaSu(k, v.toString())
                is Float -> Store.putViaSu(k, v.toString())
            }
        }
        Store.putViaSu(Store.KEY_MIGRATED, "1")
        return true
    }

    /**
     * App 是否已经拿到「修改系统设置」权限。
     *
     * 注意：这个权限**不再**是配置能否保存的前提（保存走 root），
     * 保留它是给旧版本迁移检查与提示用。
     */
    fun canWrite(ctx: Context): Boolean = runCatching { Settings.System.canWrite(ctx) }.getOrDefault(false)
}
