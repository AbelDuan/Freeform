package com.abel.os4freeformx

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * 小窗参数 / 功能设置（纯代码构建 UI，不依赖 XML 布局与 AndroidX）。
 * 全部读写都在本 App 进程内完成，不调用系统隐藏 API，故 HyperOS 4 上不会像上游那样 NoSuchMethodError 闪退。
 */
class SettingsActivity : Activity() {

    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Cfg.attachLocal(this)
        buildUi()
        restoreNavAssignIfEmpty()
        ensureWriteSettings()
    }

    /**
     * 0.9.6 起配置存进 Settings.System（hook 侧读系统设置，不再经 Provider 叫醒本 App）。
     * 写系统设置需要用户在系统里单独授权 —— 首次打开设置页时引导一次。
     */
    private fun ensureWriteSettings() {
        if (AppPrefs.canWrite(this)) return
        runCatching {
            android.app.AlertDialog.Builder(this)
                .setTitle("需要「修改系统设置」权限")
                .setMessage("0.9.6 起模块配置保存在系统设置里，这样设置界面关闭后被系统回收，也不会因为读配置把模块 App 反复拉起。\n\n请在接下来打开的页面里允许 OS4FreeFromX 修改系统设置。")
                .setPositiveButton("去授权") { _, _ ->
                    runCatching {
                        startActivity(
                            android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS)
                                .setData(android.net.Uri.parse("package:$packageName"))
                        )
                    }
                }
                .setNegativeButton("稍后", null)
                .show()
        }
    }

    /**
     * 导航栏配置回填（2026-10-23）：模块 App 数据被清（卸载重装 / 清数据）后，
     * 系统名单里往往还留着用户之前配置的规则。prefs 为空时从名单反读并写回，
     * 避免设置页显示「隐藏 0 · 取色 0」、也避免旧规则在界面上无法取消。
     *
     * 读系统文件需要 root（su 可能耗时几百毫秒），因此走后台线程，完成后重建界面。
     */
    private fun restoreNavAssignIfEmpty() {
        if (Cfg.assignRaw.isNotBlank()) return
        Thread {
            val restored = runCatching { Nbi.readAssignFromSystem() }.getOrDefault("")
            if (restored.isBlank()) return@Thread
            AppPrefs.putString(this, Constants.K_NBI_ASSIGN, restored)
            Cfg.setAssign(restored)
            Cfg.reloadThrottled(0)
            runOnUiThread {
                runCatching { buildUi() }
                Toast.makeText(
                    this,
                    "已从系统名单恢复导航栏配置（${restored.lines().count { it.isNotBlank() }} 个应用）",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.apply { isDaemon = true; name = "os4ffx-nbi-restore" }.start()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** 状态栏高度（px）；拿不到给 28dp 兜底，避免顶部标题被状态栏图标压住。 */
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        return if (h > 0) h else dp(28)
    }

    private fun buildUi() {
        // 防御：某些 ROM 会按 Activity 的 label 生成一层"decor 标题"（清单里已去掉 label），
        // 万一仍存在就直接隐藏，避免与自绘顶栏重叠成"双层顶栏"。
        runCatching { actionBar?.hide() }
        runCatching { title = "" }
        val headerBg = Color.parseColor("#D6DEEE")
        val divider = Color.parseColor("#AEBBD4")
        val accent = Color.parseColor("#3B6EF5")
        val topInset = statusBarHeight()

        // 外层：状态栏那一条也刷成头部色，避免"状态栏纯白 / 头部蓝灰"出现第二道边界
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(headerBg)
        }
        // 状态栏占位（同头部色）
        outer.addView(View(this).apply { setBackgroundColor(headerBg) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, topInset))
        // 顶部主题色细条：作为界面边界锚点，状态栏图标与标题同色也能一眼分清
        outer.addView(View(this).apply { setBackgroundColor(accent) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(headerBg)
            setPadding(dp(20), dp(10), dp(20), 0)   // 底部不留白：否则头部色会在标题与内容之间露出一条色带
        }
        // 标题行：左标题 + 右上角小按钮（重启 SystemUI）。界面本身要自绘，不能用 ActionBar 按钮。
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "OS4FreeFromX  v${Constants.VERSION}"
            textSize = 22f
            setTextColor(Color.parseColor("#111114"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(TextView(this).apply {
            text = "重启 SystemUI"
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = android.view.Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(accent)
                cornerRadius = dp(14).toFloat()
            }
            setOnClickListener {
                Toast.makeText(this@SettingsActivity, "正在重启 SystemUI…", Toast.LENGTH_SHORT).show()
                Thread {
                    val r = runCatching {
                        val p2 = ProcessBuilder("su", "-c", "killall com.android.systemui")
                            .redirectErrorStream(true).start()
                        p2.inputStream.bufferedReader().readText()
                        p2.waitFor()
                    }
                    runOnUiThread {
                        Toast.makeText(
                            this@SettingsActivity,
                            if (r.isSuccess) "已重启 SystemUI（需要 root 授权）"
                            else "重启失败：${r.exceptionOrNull()}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }.apply { isDaemon = true }.start()
            }
        })
        header.addView(titleRow)
        header.addView(TextView(this).apply {
            text = "HyperOS 4 小窗增强 · LSPosed"
            textSize = 12f
            setTextColor(Color.parseColor("#3E4A5E"))
            setPadding(0, dp(4), 0, 0)
        })
        outer.addView(header)
        // （原来这里有一条 1px 分隔色条；用户反馈"顶栏跟内容之间还有一条颜色条"，已去掉。）

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(24))
            setBackgroundColor(Color.WHITE)
        }

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)

        section("沉浸式小窗底栏（三点 + 手势条一起隐藏，功能保留）")
        // 三点栏与手势条成对隐藏（UI 不画，点击/上滑功能保留）
        switchRow("隐藏三点与手势条（保留功能）", Constants.K_IMMERSIVE, Cfg.immersive) { Cfg.immersive = it }

        section("小窗尺寸")
        switchRow("分应用记忆窗口尺寸", Constants.K_REMEMBER_BOUNDS, Cfg.rememberBounds) { Cfg.rememberBounds = it }
        switchRow("折叠屏状态分别记忆", Constants.K_REMEMBER_FOLD, Cfg.rememberFold) { Cfg.rememberFold = it }
        switchRow("小窗比例调节（三点菜单那排比例按钮 + 放大可调范围）", Constants.K_RATIO_MENU, Cfg.ratioMenu) { Cfg.ratioMenu = it }

        section("分屏")
        switchRow("解除分屏方向限制（竖屏也能左右、横屏也能上下）", Constants.K_SPLIT_UNLOCK_DIR, Cfg.splitUnlockDir) { Cfg.splitUnlockDir = it }
        switchRow("切换方向保持比例（左右 ↔ 上下时每个应用占比不变）", Constants.K_SPLIT_RATIO_KEEP, Cfg.splitRatioKeep) { Cfg.splitRatioKeep = it }
        switchRow("把手菜单同时显示双向分屏（··· 里同时给左右与上下两对按钮）", Constants.K_CAPTION_SPLIT_BOTH, Cfg.captionSplitBoth) { Cfg.captionSplitBoth = it }
        switchRow("外屏分屏适配（三点菜单按真实屏定位 + 外屏 1:9 档位 + 甩动退全屏）", Constants.K_OUTER_SPLIT, Cfg.outerSplit) { Cfg.outerSplit = it }
        switchRow("内屏三点菜单居中（内屏的 ··· 放到状态栏正中，与图标/文字同一行）", Constants.K_INNER_MENU_CENTER, Cfg.innerMenuCenter) { Cfg.innerMenuCenter = it }
        switchRow("多分屏无级调节宽度（3 个及以上分屏，拖分割线可任意宽度）", Constants.K_MULTI_SPLIT_FREE, Cfg.multiSplitFree) { Cfg.multiSplitFree = it }
        // 轻折加分屏（折叠屏专属）：默认关 —— 它会在用户毫无预期的时刻改动屏幕，得用户主动开
        switchRow(
            "轻折一下加分屏（展开内屏时轻轻折一下再松开，当前应用进分屏）",
            Constants.K_FOLD_SPLIT, Cfg.foldSplit,
        ) { Cfg.foldSplit = it }
        radioRow(
            "轻折触发方式", Constants.K_FOLD_SPLIT_MODE, Cfg.foldSplitMode,
            arrayOf(
                Constants.FOLD_SPLIT_MODE_APPEND to "每折一次加一格（全屏 → 双分屏 → 三分屏…）",
                Constants.FOLD_SPLIT_MODE_SWAP to "折一次进左右双分屏，再折交换左右（始终两格）",
            ),
        ) { Cfg.foldSplitMode = it }
        radioRow(
            "轻折展开方向（当前应用留在哪一侧）", Constants.K_FOLD_SPLIT_SIDE, Cfg.foldSplitSide,
            arrayOf(
                Constants.FOLD_SPLIT_LEFT to "留在左侧（新一格开在右边）",
                Constants.FOLD_SPLIT_RIGHT to "留在右侧（新一格开在左边）",
            ),
        ) { Cfg.foldSplitSide = it }
        sliderRow(
            "轻折触发灵敏度（折下去多少度才触发分屏）", Constants.K_FOLD_SPLIT_DEPTH,
            Cfg.foldSplitDepth, 10, 90, "°"
        ) { Cfg.foldSplitDepth = it }

        section("旋屏")
        // 忽略应用方向声明（2026-12-06 从独立模块 com.abel.forcerotate 移植进「旋屏」区块）。
        // 与下面两项的区别：那两项只在"转不动"时介入；这条是全局改写所有应用的方向声明。
        // 默认开（0.9.21 起）；小窗（windowingMode=5）里的活动不参与，桌面与系统界面默认排除。
        switchRow(
            "跟随系统旋转（忽略应用的横竖屏声明：开自动旋转就跟传感器，锁定方向就跟随锁定）",
            Constants.K_IGNORE_ORIENTATION, Cfg.ignoreOrientation
        ) { Cfg.ignoreOrientation = it }
        switchRow("方向不一致时提示旋转", Constants.K_ROTATION_HINT, Cfg.rotationHint) {
            Cfg.rotationHint = it
            RotationHint.onPrefsChanged()
        }
        switchRow("点击旋钮强制旋转", Constants.K_FORCE_ROTATE, Cfg.forceRotate) { Cfg.forceRotate = it }
        switchRow(
            "展开时联动自动旋转（跟随 5 秒后锁定）",
            Constants.K_INNER_FOLLOW_ROTATION, Cfg.innerFollowRotation
        ) { Cfg.innerFollowRotation = it }

        section("通知栏")
        switchRow(
            "通知栏下滑开小窗（所有应用）",
            Constants.K_NOTIFICATION_SLIDE,
            Cfg.notificationSlide
        ) { Cfg.notificationSlide = it }

        section("超级岛")
        switchRow(
            "媒体岛下拉出小窗（展开后往下拉 → 当前媒体应用变小窗）",
            Constants.K_MEDIA_ISLAND_PULL,
            Cfg.mediaIslandPull
        ) { Cfg.mediaIslandPull = it }

        section("手势")
        // 角滑已下线（2026-10-02）：该手势需要吞 MIUI 输入流才能屏蔽系统手势，
        // 而这条链路会 ANR → SystemUI 被杀，故整体移除。设置项一并移除。

        section("小白条（手势导航条）")
        switchRow("启用小白条（淡入淡出 / 跟随手势）", Constants.K_GESTURE_HANDLE, Cfg.gestureHandle) { Cfg.gestureHandle = it }
        switchRow("小白条跟随手指滑动", Constants.K_GESTURE_HANDLE_FOLLOW, Cfg.gestureHandleFollow) { Cfg.gestureHandleFollow = it }
        switchRow("触摸小白条区域时显隐", Constants.K_GESTURE_HANDLE_TOUCH, Cfg.gestureHandleTouch) { Cfg.gestureHandleTouch = it }
        switchRow("空闲时自动隐藏（沉浸）", Constants.K_GESTURE_HANDLE_IDLE, Cfg.gestureHandleIdle) { Cfg.gestureHandleIdle = it }
        sliderRow("底部命中带距离（触发宽度，dp）", Constants.K_GESTURE_HANDLE_AREA, Cfg.gestureHandleArea, 0, 48) { Cfg.gestureHandleArea = it }
        // ── 导航栏（NBI）：两个功能，各带自己的应用名单 ──
        // 实现见 Nbi.kt / NbiApply.kt：写进 HyperOS 自带的沉浸导航名单
        // （/data/system/cloudFeature_navigation_bar_immersive_rules_list.json），
        // 再 `cmd miui_navigation_bar_immersive update` 让 system_server 重读 —— 全程免重启。
        // 两条规则只差一个字段：隐藏 = mode:1 + color:0（全透明）；取色 = mode:1（走采样）。
        // ── 导航栏（NBI）：一份名单，每个应用只归属一个功能 ──
        // 隐藏 = mode:2（整个底栏消失、内容铺到最底，与小鹏原版一致）；
        // 取色 = mode:1（不带 color ⇒ 采样界面主色）。
        // 落地：写系统名单 → `cmd miui_navigation_bar_immersive update` → 重启目标应用（免重启系统）。
        // ── 导航栏（NBI）──
        // 「导航栏调整」= 应用列表里给每个应用三选一（不启用 / 隐藏 / 取色），已启用置顶，
        // 改完点「应用」一次性提交：写系统名单 → `cmd miui_navigation_bar_immersive update`
        // → 模块代劳重启目标应用（NBI 要求 restart the application）。
        section("导航栏")
        navRow()

        section("其他")
        switchRow("记录详细日志", Constants.K_ENABLE_LOG, Cfg.log) { Cfg.log = it; Logx.verbose = it }

        section("已记忆的应用尺寸")
        val info = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#55555A"))
            setPadding(0, dp(6), 0, dp(6))
        }
        body.addView(info)
        refreshInfo(info)
        body.addView(Button(this).apply {
            text = "清空记忆"
            setOnClickListener {
                contentResolver.call(android.net.Uri.parse("content://${Constants.AUTHORITY}"), "clear", null, null)
                Toast.makeText(this@SettingsActivity, "已清空", Toast.LENGTH_SHORT).show()
                refreshInfo(info)
            }
        })

        root.addView(Button(this).apply {
            text = "保存并生效"
            setOnClickListener {
                Toast.makeText(this@SettingsActivity, "已保存（1~2 秒内生效）", Toast.LENGTH_SHORT).show()
            }
        })

        outer.addView(ScrollView(this).apply { addView(root) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(outer)
    }

    /**
     * 把标题拆成「主标题 + 括号备注」：括号内的说明文字不再跟主标题挤在一行，
     * 而是作为灰色小字单独成行（见各 row 的 note 渲染）。无括号则返回原样、note=null。
     */
    private fun parseTitle(title: String): Pair<String, String?> {
        val m = Regex("""^(.*?)\s*[（(]([^（）()]*)[）)]\s*$""").find(title.trim())
        return if (m != null) m.groupValues[1].trim() to m.groupValues[2].trim()
        else title.trim() to null
    }

    private fun section(title: String) {
        val (main, note) = parseTitle(title)
        body.addView(TextView(this).apply {
            text = main
            textSize = 14f
            setTextColor(Color.parseColor("#3B6EF5"))
            setPadding(0, dp(16), 0, dp(2))
        })
        if (note != null) body.addView(TextView(this).apply {
            text = note
            textSize = 11f
            setTextColor(Color.parseColor("#999999"))
            setPadding(0, dp(2), 0, dp(4))
        })
    }

    /** 「导航栏调整」入口：显示当前统计，点进去打开应用列表。 */
    private fun navRow() {
        val label = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#55555A"))
            setPadding(0, dp(4), 0, dp(2))
        }
        fun refresh() {
            label.text = "当前：隐藏 ${Cfg.assignCount(Constants.NBI_HIDE)} 个应用 · " +
                    "取色 ${Cfg.assignCount(Constants.NBI_SAMPLE)} 个应用"
        }
        refresh()
        body.addView(label)

        body.addView(Button(this).apply {
            text = "导航栏调整（选择应用）"
            setOnClickListener {
                AppPickerActivity.open(this@SettingsActivity, Cfg.assignRaw) { map ->
                    val v = map.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value}" }
                    AppPrefs.putString(this@SettingsActivity, Constants.K_NBI_ASSIGN, v)
                    Cfg.setAssign(v)
                    Cfg.reloadThrottled(0)
                    refresh()
                    NbiApply.applyAsync(this@SettingsActivity) { r ->
                        runOnUiThread {
                            Toast.makeText(
                                this@SettingsActivity,
                                if (r.ok) "已应用并重启目标应用；立即生效"
                                else "写入失败：${r.msg.take(160)}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        })
    }

    private fun switchRow(title: String, key: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val (main, note) = parseTitle(title)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(Switch(this).apply {
            text = main
            textSize = 14f
            isChecked = checked
            setOnCheckedChangeListener { _, v ->
                AppPrefs.putBoolean(this@SettingsActivity, key, v)
                onChange(v)
            }
        })
        if (note != null) row.addView(TextView(this).apply {
            text = note
            textSize = 11f
            setTextColor(Color.parseColor("#999999"))
            setPadding(0, dp(1), 0, dp(2))
        })
        body.addView(row)
    }

    /**
     * 互斥选项组（比开关多一个"不选"没有意义的语义 —— 例如"展开方向"必然是左或右）。
     * @param options 取值 → 显示名，按给定顺序单选。
     */
    private fun radioRow(
        title: String,
        key: String,
        value: String,
        options: Array<Pair<String, String>>,
        onChange: (String) -> Unit,
    ) {
        val (main, note) = parseTitle(title)
        body.addView(TextView(this).apply {
            text = main
            textSize = 13f
            setTextColor(Color.parseColor("#111114"))
            setPadding(dp(4), dp(8), 0, dp(2))
        })
        if (note != null) body.addView(TextView(this).apply {
            text = note
            textSize = 11f
            setTextColor(Color.parseColor("#999999"))
            setPadding(dp(4), 0, 0, dp(2))
        })
        body.addView(RadioGroup(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), 0, 0, dp(2))
            options.forEachIndexed { idx, (v, label) ->
                addView(RadioButton(this@SettingsActivity).apply {
                    // 关键：每个 RadioButton 必须有唯一 id，否则 RadioGroup 无法区分、
                    // 切换时旧选项的实心点不会被清除（本机实测复现的 bug）。
                    id = View.generateViewId()
                    text = label
                    textSize = 14f
                    isChecked = value == v
                    setPadding(0, dp(2), 0, dp(2))
                    setOnClickListener {
                        AppPrefs.putString(this@SettingsActivity, key, v)
                        onChange(v)
                    }
                })
            }
        })
    }

    private fun sliderRow(title: String, key: String, value: Float, min: Int, max: Int, unit: String = "dp", onChange: (Float) -> Unit) {
        val (mainTitle, note) = parseTitle(title)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val label = TextView(this).apply {
            text = "$mainTitle：${value.toInt()}$unit"
            textSize = 13f
            setTextColor(Color.parseColor("#111114"))
        }
        val seek = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            this.max = max - min
            progress = (value.toInt() - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, prog: Int, fromUser: Boolean) {
                    val v = (prog + min).toFloat()
                    label.text = "$mainTitle：${v.toInt()}$unit"
                    if (fromUser) {
                        AppPrefs.putFloat(this@SettingsActivity, key, v)
                        onChange(v)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        row.addView(label)
        row.addView(seek)
        if (note != null) row.addView(TextView(this).apply {
            text = note
            textSize = 11f
            setTextColor(Color.parseColor("#999999"))
            setPadding(0, dp(1), 0, dp(2))
        })
        body.addView(row)
    }
    private fun refreshInfo(tv: TextView) {
        // App 进程内存里没有 bounds，必须先经 Provider 拉一次，否则列表永远是空的
        Bounds.loadNow(this)
        val dm = resources.displayMetrics
        val all = Bounds.all()
        val sb = StringBuilder()
        sb.append(Bounds.screenStateLabel(this))
        sb.append("    dpi=${dm.densityDpi}\n")
        sb.append("记忆 key = 包名|屏幕宽x高，共 ${all.size} 条\n")
        if (all.isEmpty()) sb.append("（暂无记录）")
        else all.entries.take(30).forEach { (k, r) -> sb.append("$k → ${r.width()}x${r.height()} @${r.left},${r.top}\n") }
        tv.text = sb.toString()
    }
}
