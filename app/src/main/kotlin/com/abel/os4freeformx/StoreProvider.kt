package com.abel.os4freeformx

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/** 模块 App 侧的 bounds 存储（被 system_server / systemui 进程通过 ContentResolver.call 访问）。 */
class StoreProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun prefs(): android.content.SharedPreferences? =
        context?.getSharedPreferences(Constants.PREFS_BOUNDS, Context.MODE_PRIVATE)

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val p = prefs() ?: return null
        return when (method) {
            "getAll" -> Bundle().apply {
                p.all.forEach { (k, v) -> if (v is String) putString(k, v) }
            }
            // 被 hook 的进程读配置（不依赖 LSPosed remote preferences 的快照）
            "getCfg" -> Bundle().apply {
                val c = context?.getSharedPreferences(Constants.PREFS_CFG, Context.MODE_PRIVATE)
                putBoolean(Constants.K_ENABLE_LOG, c?.getBoolean(Constants.K_ENABLE_LOG, Constants.DEF_ENABLE_LOG) ?: Constants.DEF_ENABLE_LOG)
                putBoolean(Constants.K_IMMERSIVE, c?.getBoolean(Constants.K_IMMERSIVE, Constants.DEF_IMMERSIVE) ?: Constants.DEF_IMMERSIVE)
                putBoolean(Constants.K_REMEMBER_BOUNDS, c?.getBoolean(Constants.K_REMEMBER_BOUNDS, Constants.DEF_REMEMBER_BOUNDS) ?: Constants.DEF_REMEMBER_BOUNDS)
                putBoolean(Constants.K_REMEMBER_FOLD, c?.getBoolean(Constants.K_REMEMBER_FOLD, Constants.DEF_REMEMBER_FOLD) ?: Constants.DEF_REMEMBER_FOLD)
                putBoolean(Constants.K_RATIO_MENU, c?.getBoolean(Constants.K_RATIO_MENU, Constants.DEF_RATIO_MENU) ?: Constants.DEF_RATIO_MENU)
                putBoolean(Constants.K_SPLIT_UNLOCK_DIR, c?.getBoolean(Constants.K_SPLIT_UNLOCK_DIR, Constants.DEF_SPLIT_UNLOCK_DIR) ?: Constants.DEF_SPLIT_UNLOCK_DIR)
                putBoolean(Constants.K_MULTI_SPLIT_FREE, c?.getBoolean(Constants.K_MULTI_SPLIT_FREE, Constants.DEF_MULTI_SPLIT_FREE) ?: Constants.DEF_MULTI_SPLIT_FREE)
                putBoolean(Constants.K_SPLIT_RATIO_KEEP, c?.getBoolean(Constants.K_SPLIT_RATIO_KEEP, Constants.DEF_SPLIT_RATIO_KEEP) ?: Constants.DEF_SPLIT_RATIO_KEEP)
                putBoolean(Constants.K_CAPTION_SPLIT_BOTH, c?.getBoolean(Constants.K_CAPTION_SPLIT_BOTH, Constants.DEF_CAPTION_SPLIT_BOTH) ?: Constants.DEF_CAPTION_SPLIT_BOTH)
                putBoolean(Constants.K_FOLD_SPLIT, c?.getBoolean(Constants.K_FOLD_SPLIT, Constants.DEF_FOLD_SPLIT) ?: Constants.DEF_FOLD_SPLIT)
                putString(Constants.K_FOLD_SPLIT_SIDE, c?.getString(Constants.K_FOLD_SPLIT_SIDE, Constants.DEF_FOLD_SPLIT_SIDE) ?: Constants.DEF_FOLD_SPLIT_SIDE)
                putFloat(Constants.K_FOLD_SPLIT_DEPTH, c?.getFloat(Constants.K_FOLD_SPLIT_DEPTH, Constants.DEF_FOLD_SPLIT_DEPTH.toFloat()) ?: Constants.DEF_FOLD_SPLIT_DEPTH.toFloat())
                putString(Constants.K_FOLD_SPLIT_MODE, c?.getString(Constants.K_FOLD_SPLIT_MODE, Constants.DEF_FOLD_SPLIT_MODE) ?: Constants.DEF_FOLD_SPLIT_MODE)
                putBoolean(Constants.K_GESTURE_HANDLE, c?.getBoolean(Constants.K_GESTURE_HANDLE, Constants.DEF_GESTURE_HANDLE) ?: Constants.DEF_GESTURE_HANDLE)
                putBoolean(Constants.K_GESTURE_HANDLE_FOLLOW, c?.getBoolean(Constants.K_GESTURE_HANDLE_FOLLOW, Constants.DEF_GESTURE_HANDLE_FOLLOW) ?: Constants.DEF_GESTURE_HANDLE_FOLLOW)
                putBoolean(Constants.K_GESTURE_HANDLE_TOUCH, c?.getBoolean(Constants.K_GESTURE_HANDLE_TOUCH, Constants.DEF_GESTURE_HANDLE_TOUCH) ?: Constants.DEF_GESTURE_HANDLE_TOUCH)
                putBoolean(Constants.K_GESTURE_HANDLE_IDLE, c?.getBoolean(Constants.K_GESTURE_HANDLE_IDLE, Constants.DEF_GESTURE_HANDLE_IDLE) ?: Constants.DEF_GESTURE_HANDLE_IDLE)
                putFloat(Constants.K_GESTURE_HANDLE_AREA, c?.getFloat(Constants.K_GESTURE_HANDLE_AREA, Constants.DEF_GESTURE_HANDLE_AREA) ?: Constants.DEF_GESTURE_HANDLE_AREA)
                putString(Constants.K_NBI_ASSIGN, c?.getString(Constants.K_NBI_ASSIGN, Constants.DEF_NBI_ASSIGN) ?: Constants.DEF_NBI_ASSIGN)
                // 旋屏三项（2026-11-20 自 OS4 Themer 移植）：必须一起透传，
                // 否则被 hook 的进程只能拿到 LSPosed remote prefs 的启动快照，
                // 用户在设置页改了开关要重启 SystemUI 才生效。
                putBoolean(Constants.K_ROTATION_HINT, c?.getBoolean(Constants.K_ROTATION_HINT, Constants.DEF_ROTATION_HINT) ?: Constants.DEF_ROTATION_HINT)
                putBoolean(Constants.K_FORCE_ROTATE, c?.getBoolean(Constants.K_FORCE_ROTATE, Constants.DEF_FORCE_ROTATE) ?: Constants.DEF_FORCE_ROTATE)
                putBoolean(Constants.K_INNER_FOLLOW_ROTATION, c?.getBoolean(Constants.K_INNER_FOLLOW_ROTATION, Constants.DEF_INNER_FOLLOW_ROTATION) ?: Constants.DEF_INNER_FOLLOW_ROTATION)
                // 忽略应用方向声明（跟随系统旋转，2026-12-06 移植自 com.abel.forcerotate）
                putBoolean(Constants.K_IGNORE_ORIENTATION, c?.getBoolean(Constants.K_IGNORE_ORIENTATION, Constants.DEF_IGNORE_ORIENTATION) ?: Constants.DEF_IGNORE_ORIENTATION)
                putString(Constants.K_IGNORE_ORIENTATION_EXCLUDE, c?.getString(Constants.K_IGNORE_ORIENTATION_EXCLUDE, Constants.DEF_IGNORE_ORIENTATION_EXCLUDE) ?: Constants.DEF_IGNORE_ORIENTATION_EXCLUDE)
            }
            "put" -> {
                val k = extras?.getString("k")
                val v = extras?.getString("v")
                if (k != null && v != null) p.edit().putString(k, v).apply()
                Bundle()
            }
            // ★ 读回一个 bounds 记忆（自测/诊断用；之前只有 put 没有 get ✗ ⇒ 无法验证写入 ✓）
            "get" -> {
                val k = extras?.getString("k") ?: arg
                Bundle().apply { putString("v", if (k == null) null else p.getString(k, null)) }
            }
            // ★ 自检：写入→读回→清理，一条命令验证"记忆链路"是否正常（我自己驱动测试用 ✓）
            "selfcheck" -> {
                val k = extras?.getString("k") ?: "selftest|key"
                val v = extras?.getString("v") ?: "300,500,1200,1400@1.0"
                p.edit().putString(k, v).apply()
                val back = p.getString(k, null)
                p.edit().remove(k).apply()
                Bundle().apply {
                    putString("wrote", v)
                    putString("readBack", back)
                    putBoolean("ok", back == v)
                    putString("file", context?.let { "${it.filesDir?.parentFile?.absolutePath}" })
                }
            }
            "remove" -> {
                arg?.let { p.edit().remove(it).apply() }
                Bundle()
            }
            // 配置键（PREFS_CFG）是 CE+DE 双写的，remove 只清 BOUNDS 清不掉它
            "clearCfgKey" -> {
                val k = extras?.getString("k") ?: arg
                if (k != null) {
                    context?.getSharedPreferences(Constants.PREFS_CFG, Context.MODE_PRIVATE)?.edit()?.remove(k)?.apply()
                    runCatching {
                        context?.createDeviceProtectedStorageContext()
                            ?.getSharedPreferences(Constants.PREFS_CFG, Context.MODE_PRIVATE)?.edit()?.remove(k)?.apply()
                    }
                }
                Bundle()
            }
            // 写入配置键（PREFS_CFG，CE+DE 双写）—— SystemUI 侧的测试广播用它把命令投递进来
            "putCfg" -> {
                val k = extras?.getString("k") ?: arg
                val v = extras?.getString("v")
                if (k != null && v != null) {
                    val c = context?.getSharedPreferences(Constants.PREFS_CFG, Context.MODE_PRIVATE)
                    c?.edit()?.putString(k, v)?.apply()
                    runCatching {
                        context?.createDeviceProtectedStorageContext()
                            ?.getSharedPreferences(Constants.PREFS_CFG, Context.MODE_PRIVATE)
                            ?.edit()?.putString(k, v)?.apply()
                    }
                }
                Bundle()
            }
            "clear" -> {
                p.edit().clear().apply()
                Bundle()
            }
            else -> null
        }
    }

    override fun query(u: Uri, proj: Array<out String>?, sel: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, sel: String?, args: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, sel: String?, args: Array<out String>?): Int = 0
}
