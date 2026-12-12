package com.abel.os4freeformx

import android.content.Context
import android.graphics.Rect

/**
 * 屏幕几何工具（**只算几何，不再存任何"记忆"**）。
 *
 * ★ 2026-12-11 用户要求删除「记忆尺寸 / 记忆位置 / 折叠屏内外屏分别记忆」三项功能，
 *   本文件随之砍到只剩"算屏幕键 / 等比缩放"这类纯函数：
 *
 *   · `screenKey` / `screenKeyFor` —— 屏幕形态标识（短边x长边），折叠屏内外屏各一个值。
 *     它现在**只用于**判断"当前在哪块屏"（比例目标投递、菜单定位），不再当记忆索引。
 *   · `clampKeepRatio` —— 把矩形等比缩进可视区的工具，比例菜单/落位判定仍要用。
 *
 *   历史上的 `get/put/putPoint/putOrientation/forget/all/load` 等存取接口已全部删除；
 *   跨进程传递"这次比例要用的目标矩形"改由 [RatioHandoff]（一次性、带 TTL）承担。
 */
object Bounds {

    /**
     * 屏幕形态标识：**短边x长边**（排序后，与旋转无关）。
     *
     * 之前直接用 `ctx.resources.displayMetrics`，结果 system_server 与 SystemUI 两个进程
     * 拿到的显示不一致（实测 system_server 报 1168x1712「外屏」，而机器处于展开态）。
     * 现在统一走 DisplayManager 的真实尺寸。
     */
    fun screenKey(ctx: Context?): String = screenKeyFor(ctx, -1)

    /**
     * 屏幕键。折叠屏内外屏是**两个 display**，所以必须按 display 取。
     * displayId < 0 时：优先用 context 自己的 display，再退回 display 0。
     */
    fun screenKeyFor(ctx: Context?, displayId: Int): String {
        val id = if (displayId >= 0) displayId else runCatching { ctx?.display?.displayId }.getOrNull() ?: 0
        val (w, h) = displaySize(ctx, id)
        if (w <= 0 || h <= 0) return "0x0"
        // 横竖屏完全一致：形态只按屏幕（display）区分，不区分方向。
        return "${minOf(w, h)}x${maxOf(w, h)}"
    }

    private fun displaySize(ctx: Context?, displayId: Int = 0): Pair<Int, Int> {
        if (ctx != null) {
            runCatching {
                val dmgr = ctx.getSystemService(Context.DISPLAY_SERVICE)
                val d = dmgr?.javaClass?.getMethod("getDisplay", Integer.TYPE)?.invoke(dmgr, displayId)
                if (d != null) {
                    val p = android.graphics.Point()
                    d.javaClass.getMethod("getRealSize", android.graphics.Point::class.java).invoke(d, p)
                    if (p.x > 0 && p.y > 0) return p.x to p.y
                }
            }
        }
        val dm = ctx?.resources?.displayMetrics
        return (dm?.widthPixels ?: 0) to (dm?.heightPixels ?: 0)
    }

    fun key(pkg: String, screen: String): String = "$pkg|$screen"

    /**
     * 等比缩放到可视区（**只缩放、不单独裁边** ⇒ 形状/比例不变）。
     *
     * 比例菜单的"目标矩形"仍要过一遍这里，避免目标比屏幕还大时半边在屏外。
     */
    fun clampKeepRatio(r: Rect, area: Rect): Rect {
        val w = r.width()
        val h = r.height()
        if (w <= 0 || h <= 0) return Rect(r)
        val areaW = maxOf(area.width(), 1)
        val areaH = maxOf(area.height(), 1)
        val scale = minOf(1f, minOf(areaW.toFloat() / w, areaH.toFloat() / h))
        val nw = maxOf((w * scale).toInt(), 1)
        val nh = maxOf((h * scale).toInt(), 1)
        val out = Rect(r.left, r.top, r.left + nw, r.top + nh)
        // 缩完再夹位置，保证完全落在可视区
        if (out.left < area.left) out.offsetTo(area.left, out.top)
        if (out.top < area.top) out.offsetTo(out.left, area.top)
        if (out.right > area.right) out.offsetTo(area.right - out.width(), out.top)
        if (out.bottom > area.bottom) out.offsetTo(out.left, area.bottom - out.height())
        return out
    }
}
