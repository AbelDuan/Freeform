package com.abel.os4freeformx

import android.content.Context
import android.graphics.Rect

/**
 * 比例菜单的**一次性目标投递**（跨进程）。
 *
 * 背景：三点菜单在 SystemUI 进程里，而"新小窗用什么矩形"是 system_server 调
 * `MiuiMultiWindowUtils.getFreeformRect` / `getCustomFreeformRect` 时决定的 ——
 * 两者必须有一个跨进程的传递通道。
 *
 * ★ 2026-12-11 之前这个通道就是"分应用记忆"（`Bounds.putPoint` 写、建窗钩子读），
 *   现在记忆功能已删除，改成这个**只管一次**的投递：
 *   · 只存一条（后写覆盖先写），带 30s TTL；
 *   · 必须同时匹配包名与屏幕键（内外屏各一份，避免内屏的目标被外屏用掉）；
 *   · 建窗钩子只读不消费（同一次打开 MIUI 可能问好几次），过期自动失效。
 *
 * 存 `Settings.System`（与 [Store] 同一套键），键名 `ffx_ratio_target`。
 */
object RatioHandoff {

    private const val KEY = "ratio_target"
    private const val TTL_MS = 30_000L

    data class Target(val rect: Rect, val landscape: Boolean)

    /** 登记"这个应用这块屏"下一次建窗要用的矩形。 */
    fun put(ctx: Context?, pkg: String, screen: String, rect: Rect, landscape: Boolean) {
        val cr = ctx?.contentResolver ?: return
        val v = "$pkg|$screen|${rect.left},${rect.top},${rect.right},${rect.bottom}|" +
                (if (landscape) "1" else "0") + "|" + System.currentTimeMillis()
        Store.putString(cr, KEY, v)
        Logx.always("比例目标已登记: $pkg@$screen -> $rect（方向=${if (landscape) "横" else "竖"}）")
    }

    /** 取未过期的目标（不消费）。包名/屏幕不匹配或已过期 ⇒ null。 */
    fun peek(ctx: Context?, pkg: String, screen: String): Target? {
        val cr = ctx?.contentResolver ?: return null
        val raw = Store.getString(cr, KEY, null) ?: return null
        val parts = raw.split('|')
        if (parts.size != 5) return null
        if (parts[0] != pkg || parts[1] != screen) return null
        val at = parts[4].toLongOrNull() ?: return null
        if (System.currentTimeMillis() - at > TTL_MS) {
            clear(ctx)
            Logx.always("比例目标已过期（${System.currentTimeMillis() - at}ms）⇒ 忽略")
            return null
        }
        val nums = parts[2].split(',').mapNotNull { it.toIntOrNull() }
        if (nums.size != 4) return null
        val rect = Rect(nums[0], nums[1], nums[2], nums[3])
        if (rect.width() < 100 || rect.height() < 100) return null
        return Target(rect, parts[3] == "1")
    }

    fun clear(ctx: Context?) {
        val cr = ctx?.contentResolver ?: return
        Store.remove(cr, KEY)
    }
}
