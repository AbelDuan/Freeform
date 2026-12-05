package com.abel.os4freeformx

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.util.Collections
import java.util.WeakHashMap

/**
 * 媒体超级岛「下拉出小窗」。
 *
 * <h2>要解决的问题</h2>
 * 外卖 / 打车这类**服务岛**展开后，在卡片上往下拉，可以把对应的 App 直接拉成一个小窗
 * （系统里叫 mini window，`DynamicIslandEvent.EnterMiniWindow` 那条链路）。
 * 媒体岛（`MiuiIslandMediaViewHolder` + `PlayerIslandConstraintLayout`）**没有这个交互**——
 * 展开后只有封面/进度/播放键，往下拉什么都不会发生。
 *
 * <h2>为什么不在媒体卡里加按钮</h2>
 * 媒体卡是 SystemUI 自己的 ConstraintLayout，往里插 View 要重建约束（`MediaConstrain` 那一套），
 * 而且卡片每次重绑都会重建。这里改在**岛的窗口根 View**（`DynamicIslandWindowView`）的
 * `onTouchEvent` 上：只有当
 *   1. 当前岛上挂着的是媒体岛（`isMediaApp(data)`），
 *   2. 岛处于**展开态**（窗口高度 ≥ [EXPANDED_MIN_DP]），
 *   3. 手指是**纵向往下**拉了超过 [THRESHOLD_DP]，
 * 才接管这一次触摸。其余情况原样放行，不碰系统的展开/收起/左右切换手势。
 *
 * <h2>类在哪</h2>
 * `miui.systemui.dynamicisland.*` 不在 MiuiSystemUI.apk 里，而在
 * `/product/app/MIUISystemUIPlugin/MIUISystemUIPlugin.apk`，由 SystemUI 的插件 ClassLoader
 * 运行期加载 ⇒ 只能用「监听 ClassLoader.loadClass」的方式等它出现再挂。
 */
object MediaIslandPull {

    private const val CLS_WINDOW_VIEW =
        "miui.systemui.dynamicisland.window.DynamicIslandWindowView"

    /**
     * 岛的窗口根：桌面上触摸先到这里（`island_container`，id 0x7f0a0282）。
     * 媒体卡在桌面上是"显示层"，`DynamicIslandWindowView` 收不到滑动手势，
     * 但这一层会收到 —— 所以两个都挂。
     */
    private const val CLS_BG_VIEW =
        "miui.systemui.dynamicisland.DynamicIslandBackgroundView"

    private val WATCHED = arrayOf(CLS_WINDOW_VIEW, CLS_BG_VIEW)

    /** 下拉多少 dp 算「想拉出小窗」。 */
    private const val THRESHOLD_DP = 56f

    /** 窗口高度至少多少 dp 才算展开态（收起的小岛约 36~48dp）。 */
    private const val EXPANDED_MIN_DP = 90f

    /** 已装过 hook 的插件 ClassLoader（同一个 loader 只装一次）。 */
    private val doneLoaders: MutableSet<ClassLoader> =
        Collections.newSetFromMap(WeakHashMap<ClassLoader, Boolean>())

    private val states = WeakHashMap<View, TouchState>()

    private class TouchState {
        var y0 = 0f
        var x0 = 0f
        var pkg: String? = null
        var armed = false
    }

    fun install(m: MainHook, cl: ClassLoader): Int {
        // 1) 先看是不是已经加载好了（通常是 SystemUI 重启后插件先加载）
        WATCHED.forEach { cn ->
            runCatching {
                hookWindowView(m, Class.forName(cn, false, cl))
            }
        }

        // 2) 再挂 ClassLoader，等插件 ClassLoader 把类交出来
        var ok = false
        runCatching {
            val mm = ClassLoader::class.java.getMethod("loadClass", String::class.java)
            m.hook(mm)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("media-island-pull-watch")
                .intercept(XposedInterface.Hooker { chain ->
                    val name = chain.getArg(0) as? String
                    val loaded = chain.proceed()
                    if (loaded is Class<*> && name != null && WATCHED.contains(name)) {
                        runCatching { hookWindowView(m, loaded) }
                            .onFailure { Logx.e("媒体岛下拉: 挂窗口视图失败($name)", it) }
                    }
                    loaded
                })
            ok = true
        }.onFailure { Logx.e("媒体岛下拉: ClassLoader watcher 安装失败", it) }

        Logx.always("媒体岛下拉: watcher=${if (ok) "ok" else "fail"}，等待 $CLS_WINDOW_VIEW 加载")
        return if (ok) 1 else 0
    }

    /** 给 `DynamicIslandWindowView#onTouchEvent` 装钩子（每个 ClassLoader 一次）。 */
    private fun hookWindowView(m: MainHook, cls: Class<*>) {
        val loader = cls.classLoader ?: return
        synchronized(doneLoaders) {
            if (!doneLoaders.add(loader)) return
        }
        // ⚠️ 必须挂 dispatchTouchEvent 而不是 onTouchEvent：
        //   媒体卡（PlayerIslandConstraintLayout）是可点击的 ConstraintLayout，
        //   在它身上滑动时 DOWN 会被子视图消费，onTouchEvent 根本收不到后续 MOVE/UP。
        //   dispatchTouchEvent 是父层入口，无论子视图是否消费都会先经过这里。
        val mm = cls.declaredMethods.firstOrNull {
            it.name == "dispatchTouchEvent" && it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == MotionEvent::class.java
        } ?: run {
            Logx.always("媒体岛下拉: ${cls.name} 上没有 dispatchTouchEvent(MotionEvent)")
            return
        }
        val hooked = m.hookExecutable(mm, XposedInterface.Hooker { chain ->
            Cfg.reloadThrottled()
            if (!Cfg.mediaIslandPull) return@Hooker chain.proceed()
            val view = chain.getThisObject() as? View
            val ev = chain.getArg(0) as? MotionEvent
            if (view == null || ev == null) return@Hooker chain.proceed()
            // ★ 只旁听，绝不接管：先让系统把事件处理完（proceed 的返回值原样返回），
            //   我们再读一次同一份 MotionEvent 判断要不要开小窗。
            //   这样悬浮通知（heads-up）的下滑/侧滑/上滑完全走系统，不会再被吞事件卡住。
            val result = chain.proceed()
            runCatching { observe(view, ev) }
            result
        })
        Logx.always("媒体岛下拉: ${cls.simpleName}#dispatchTouchEvent 钩子=${if (hooked) "已挂" else "失败"}")
    }

    /** 旁听：只读事件、只在「展开的媒体卡 + 纵向下拉」时开小窗，返回值一律忽略。 */
    private fun observe(view: View, ev: MotionEvent) {
        val st = states.getOrPut(view) { TouchState() }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                st.armed = false
                st.y0 = ev.rawY
                st.x0 = ev.rawX
                val expanded = isExpanded(view)
                // 不再用 downInMedia 判定：它内部按「媒体卡子视图命中」算，传入窗口根 View 时恒为 false。
                // 展开态 + 岛上挂的是媒体应用，就足够；横向切岛已由 MOVE 时的 dx<dy*0.65 排除。
                st.pkg = if (expanded && hasMediaCard(view)) mediaPackage(view) else null
                Logx.always(
                    "媒体岛下拉: DOWN cls=${view.javaClass.simpleName} h=${view.height} w=${view.width} " +
                        "expanded=$expanded pkg=${st.pkg}"
                )
            }

            MotionEvent.ACTION_MOVE -> {
                val pkg = st.pkg ?: return
                val dy = ev.rawY - st.y0
                val dx = kotlin.math.abs(ev.rawX - st.x0)
                if (!st.armed && dy > dp(view, THRESHOLD_DP) && dx < dy * 0.65f) {
                    st.armed = true
                    Logx.once(
                        "media-pull-arm",
                        "媒体岛下拉: 已就绪 pkg=$pkg dy=${dy.toInt()}px"
                    )
                }
            }

            MotionEvent.ACTION_UP -> {
                val pkg = st.pkg
                val armed = st.armed
                st.armed = false
                st.pkg = null
                if (armed && pkg != null) {
                    // 只用 ActivityOptions 的 freeform 启动，不派发 DynamicIslandEvent.EnterMiniWindow：
                    // 后者会让岛进「小窗态」但没载体建窗，导致岛消失且不恢复（已实测）。
                    openSmallWindow(view.context, pkg)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                st.armed = false
                st.pkg = null
            }
        }
    }

    /** 岛屿内容里是否挂着系统媒体卡（PlayerIslandConstraintLayout）。 */
    private fun hasMediaCard(root: View): Boolean {
        if (root.javaClass.name.contains("mediaisland.PlayerIslandConstraintLayout")) return true
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                if (hasMediaCard(root.getChildAt(i))) return true
            }
        }
        return false
    }

    /**
     * 复用系统自己的判定：`DynamicIslandWindowView#downInMedia(Context, x, y, View, isSeekBar)`
     * 回答「这个按下点是否落在媒体卡的子视图上」（它内部按 isMediaApp + 命中矩形算）。
     * 传 isSeekBar=false，所以按在进度条上的触摸不算。
     */
    private fun downInMedia(view: View, ev: MotionEvent): Boolean = runCatching {
        val mm = view.javaClass.declaredMethods.firstOrNull {
            it.name == "downInMedia" && it.parameterTypes.size == 5
        } ?: return@runCatching false
        mm.isAccessible = true
        val r = mm.invoke(
            view, view.context, ev.x, ev.y, view, false
        ) as? Boolean
        r ?: false
    }.getOrDefault(false)

    /**
     * 岛是否处于「展开态」。
     *
     * ⚠️ 不能用窗口高度判断：真机实测岛窗口高度恒为 148px（展开内容走独立图层），
     * 所以改用 `DynamicIslandContentView#getExpandedView()` —— 它在展开时才
     * inflate 出展开视图并设可见，收起后不可见。
     */
    private fun isExpanded(view: View): Boolean {
        val list = runCatching {
            field(view.javaClass, "contentViewList")?.get(view) as? List<*>
        }.getOrNull() ?: return false
        for (item in list) {
            val cv = item as? View ?: continue
            val expanded = runCatching {
                cv.javaClass.getMethod("getExpandedView").invoke(cv) as? View
            }.getOrNull()
            if (expanded != null && expanded.isShown) return true
        }
        return false
    }

    /**
     * 当前岛上挂的媒体应用包名。
     *
     * 岛的数据在 `DynamicIslandWindowView#dynamicIslandDataList` 里，每一项是
     * `DynamicIslandData`；类内自带 `isMediaApp(data)` 判定，包名在
     * `data.extras.getString("miui.pkg.name")`（与系统 `handleAppOrMiniWindowEvent` 同一处取法）。
     */
    private fun mediaPackage(view: View): String? {
        val list = runCatching {
            field(view.javaClass, "dynamicIslandDataList")?.get(view) as? List<*>
        }.getOrNull() ?: return null
        if (list.isEmpty()) return null

        val isMedia = runCatching {
            view.javaClass.declaredMethods.firstOrNull {
                it.name == "isMediaApp" && it.parameterTypes.size == 1
            }?.apply { isAccessible = true }
        }.getOrNull()

        // 注意：不能用 `isMediaApp(data)` 过滤 —— 真机实测媒体岛的数据里它是 false
        // （抖音的岛是「焦点通知」类型，只有 miui.focus.pics）。媒体身份改由
        // hasMediaCard(view) 在视图层判定（岛屿内容里有没有系统媒体卡）。
        for (d in list) {
            if (d == null) continue
            val extras = runCatching {
                d.javaClass.getMethod("getExtras").invoke(d) as? Bundle
            }.getOrNull() ?: continue
            val pkg = extras.getString("miui.pkg.name")
            if (!pkg.isNullOrEmpty()) return pkg
        }
        return null
    }

    /**
     * 走系统自己的 mini-window 链路：
     * `DynamicIslandWindowView#enterMiniWindow(DynamicIslandContentView)`
     * → `DynamicIslandEvent.EnterMiniWindow` → 插件协调器 → 宿主 `openFreeform`。
     *
     * contentView 从窗口的 `contentViewList` 里按触摸点命中的那个取（每个岛一个）。
     */
    private fun enterMiniWindowBySystem(view: View, ev: MotionEvent): Boolean {
        val list = runCatching {
            field(view.javaClass, "contentViewList")?.get(view) as? List<*>
        }.getOrNull() ?: return false
        if (list.isEmpty()) return false

        val cv = list.firstOrNull { item ->
            val v = item as? View ?: return@firstOrNull false
            if (v.width <= 0 || v.height <= 0) return@firstOrNull false
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            ev.rawX >= loc[0] && ev.rawX <= loc[0] + v.width &&
                ev.rawY >= loc[1] && ev.rawY <= loc[1] + v.height
        } ?: list.firstOrNull() ?: return false

        val mm = runCatching {
            view.javaClass.methods.firstOrNull {
                it.name == "enterMiniWindow" && it.parameterTypes.size == 1 &&
                    it.parameterTypes[0].isInstance(cv)
            }
        }.getOrNull() ?: return false

        return runCatching {
            mm.invoke(view, cv)
            Logx.always("媒体岛下拉: 已调用系统 enterMiniWindow（cv=${cv.javaClass.simpleName}）")
            true
        }.getOrElse {
            Logx.e("媒体岛下拉: enterMiniWindow 调用失败", it)
            false
        }
    }

    /**
     * 以 freeform（windowingMode=5）启动媒体应用。
     *
     * SystemUI 是 system uid，`startActivity + setLaunchWindowingMode(FREEFORM)` 这条
     * 路在本 ROM 上可用（与 `am start --windowingMode 5` 等价）。
     * 尺寸/位置交给系统的小窗记忆，这里不写死 bounds。
     */
    private fun openSmallWindow(ctx: Context, pkg: String) {
        val intent = runCatching { ctx.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
        if (intent == null) {
            Logx.always("媒体岛下拉: $pkg 没有启动入口，放弃")
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opts = ActivityOptions.makeBasic()
        // setLaunchWindowingMode 是 hidden API（SystemUI 属平台应用，不受隐藏 API 限制）
        runCatching {
            ActivityOptions::class.java
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(opts, 5)
        }.onFailure { Logx.always("媒体岛下拉: setLaunchWindowingMode 不可用（${it.javaClass.simpleName}）") }
        runCatching { ctx.startActivity(intent, opts.toBundle()) }
            .onSuccess { Logx.always("媒体岛下拉: 已请求以小窗打开 $pkg") }
            .onFailure { Logx.e("媒体岛下拉: 打开小窗失败 $pkg", it) }
    }

    // ---------------- 反射小工具 ----------------

    private fun field(cls: Class<*>, name: String): java.lang.reflect.Field? {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            runCatching {
                c!!.getDeclaredField(name).apply { isAccessible = true }
            }.getOrNull()?.let { return it }
            c = c!!.superclass
        }
        return null
    }

    private fun dp(v: View, value: Float): Float =
        value * v.resources.displayMetrics.density
}
