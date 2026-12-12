package com.abel.os4freeformx

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/**
 * 「跟随系统旋转」的**例外名单**：搜索 + 逐应用选方向策略。
 *
 * 每行右侧四选一：
 * ```
 *   不加入          —— 该应用跟随系统旋转（默认行为）
 *   跟随应用声明    —— 不干预，保留它 manifest / 运行时声明的方向
 *   锁竖屏          —— 不管系统怎么转，它都竖着
 *   锁横屏          —— 不管系统怎么转，它都横着（允许左右翻）
 * ```
 *
 * 为什么不是"勾上 / 不勾上"两态：很多应用（游戏启动壳、信息流、浏览器）的启动 Activity
 * **没有声明方向**，"不干预"等于跟随传感器 —— 竖着拿就竖、横着拿就横。用户真正要的是
 * 把《金铲铲》锁横、把「51 吃瓜 / 夸克」锁竖，所以这里必须能选策略。
 *
 * 名单格式见 [Constants.K_IGNORE_ORIENTATION_EXCLUDE]：`pkg` / `pkg=1` / `pkg=2`，
 * 允许 `com.foo.*` 前缀通配（通配项在选择器里**只读保留**，不会被一次「应用」抹掉）。
 *
 * 提交语义：只有点底部「应用」才写回，返回键 = 放弃。
 */
class ExcludePickActivity : Activity() {

    private class AppEntry(val pkg: String, val name: String, val isSystem: Boolean)

    private var all: List<AppEntry> = emptyList()
    private var shown: List<AppEntry> = emptyList()

    /** 包名 → 策略（[POLICY_FOLLOW] / [POLICY_PORTRAIT] / [POLICY_LANDSCAPE]）。没有键 = 不加入。 */
    private val policy = HashMap<String, Int>()

    /** 进入页面时的快照，供「重置」用。 */
    private val original = HashMap<String, Int>()

    /** 名单里带通配的项（`com.foo.*`，可带策略）：只读保留。 */
    private var wildcards: List<String> = emptyList()

    private var onlyPicked = false
    private var hideSystem = true

    private lateinit var listView: ListView
    private lateinit var adapter: Adapter
    private lateinit var countView: TextView
    private lateinit var query: EditText

    private val labels = arrayOf("不加入", "锁竖屏", "锁横屏")

    private inner class Adapter : BaseAdapter() {
        override fun getCount(): Int = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int): Long = shown[position].pkg.hashCode().toLong()
        override fun hasStableIds(): Boolean = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@ExcludePickActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val pad = dp(12)
                setPadding(pad, dp(8), pad, dp(8))
                setBackgroundColor(Color.WHITE)
            }
            val e = shown[position]
            val p = policy[e.pkg]

            val spinner = row.getChildAt(0) as? Spinner ?: Spinner(this@ExcludePickActivity).apply {
                adapter = ArrayAdapter(
                    this@ExcludePickActivity,
                    android.R.layout.simple_spinner_item,
                    labels
                ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                // 装得下"跟随应用声明"
                layoutParams = LinearLayout.LayoutParams(dp(138), ViewGroup.LayoutParams.WRAP_CONTENT)
                row.addView(this)
            }
            // ⚠️ ListView 复用行：先摘监听器再 setSelection，否则滚动时会把上一行的选择写进来
            spinner.onItemSelectedListener = null
            spinner.setSelection(
                when (p) {
                    Constants.ORIENT_PORTRAIT -> 1
                    Constants.ORIENT_LANDSCAPE -> 2
                    else -> 0
                }
            )
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    when (pos) {
                        1 -> policy[e.pkg] = Constants.ORIENT_PORTRAIT
                        2 -> policy[e.pkg] = Constants.ORIENT_LANDSCAPE
                        else -> policy.remove(e.pkg)
                    }
                    // 只更新统计，不重排 —— 刚改成"不加入"就沉底的话没法继续操作
                    updateCount()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            val text = row.getChildAt(1) as? TextView ?: TextView(this@ExcludePickActivity).apply {
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(dp(10), 0, 0, 0)
                row.addView(this)
            }
            text.setTextColor(
                if (p != null) Color.parseColor("#2A3346") else Color.parseColor("#55555A")
            )
            text.text = "${e.name}\n${e.pkg}"

            row.setOnClickListener(null)
            row.isClickable = false     // 行本身不点，避免与下拉抢事件
            return row
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val topInset = statusBarHeight()

        val raw = intent.getStringExtra(EXTRA_CURRENT).orEmpty()
        raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { item ->
            var pkg = item
            var p: Int? = null
            val eq = pkg.lastIndexOf('=')
            if (eq > 0) {
                when (pkg.substring(eq + 1).trim()) {
                    "1" -> p = Constants.ORIENT_PORTRAIT
                    "2" -> p = Constants.ORIENT_LANDSCAPE
                }
                pkg = pkg.substring(0, eq).trim()
            }
            if (pkg.isEmpty()) return@forEach
            if (pkg.endsWith("*")) {
                // 通配项只读保留（策略按原样带回去）；裸包名通配视作无效，不再保留
                if (p != null) wildcards = wildcards + item
            } else if (p != null) {
                policy[pkg] = p
            }
        }
        original.clear(); original.putAll(policy)

        val headerBg = Color.parseColor("#D6DEEE")
        val divider = Color.parseColor("#AEBBD4")
        val accent = Color.parseColor("#3B6EF5")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(0, topInset, 0, 0)
        }
        root.addView(View(this).apply { setBackgroundColor(accent) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(headerBg)
        }
        header.addView(TextView(this).apply {
            text = "例外应用（锁横屏 / 锁竖屏）"
            textSize = 18f
            setTextColor(Color.parseColor("#111114"))
            setBackgroundColor(headerBg)
            setPadding(dp(16), dp(12), dp(16), dp(2))
        })
        header.addView(TextView(this).apply {
            text = "左侧选：锁竖屏 / 锁横屏。「不加入」的应用跟随系统旋转；锁定后族内仍跟着屏幕翻转（竖屏正倒、横屏左右）"
            textSize = 12f
            setTextColor(Color.parseColor("#4A5568"))
            setBackgroundColor(headerBg)
            setPadding(dp(16), 0, dp(16), dp(6))
        })

        query = EditText(this).apply {
            hint = "搜索应用名或包名"
            textSize = 14f
            setSingleLine()
            setTextColor(Color.parseColor("#111114"))
            setHintTextColor(Color.parseColor("#9A9AA0"))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isFocusableInTouchMode = true
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { applyFilter(s?.toString().orEmpty()) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(headerBg)
            setPadding(dp(12), dp(2), dp(12), dp(6))
        }.apply {
            addView(query, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })

        fun toolBtn(label: String, onClick: (Button) -> Unit) = Button(this).apply {
            text = label
            textSize = 12f
            setTextColor(Color.parseColor("#2A3346"))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setOnClickListener { onClick(this) }
        }
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(4), dp(3), dp(4), dp(3))
        }
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(headerBg)
            setPadding(dp(10), dp(2), dp(10), dp(6))
        }
        tools.addView(toolBtn("只看已设置") { b ->
            onlyPicked = !onlyPicked
            b.text = if (onlyPicked) "显示全部" else "只看已设置"
            applyFilter(query.text?.toString().orEmpty())
        }, lp)
        tools.addView(toolBtn("含系统应用") { b ->
            hideSystem = !hideSystem
            b.text = if (hideSystem) "含系统应用" else "仅用户应用"
            applyFilter(query.text?.toString().orEmpty())
        }, lp)
        header.addView(tools)
        root.addView(header)

        root.addView(View(this).apply { setBackgroundColor(divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        countView = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#6B7280"))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        root.addView(countView)

        listView = ListView(this).apply {
            dividerHeight = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        adapter = Adapter()
        listView.adapter = adapter
        root.addView(listView)

        root.addView(View(this).apply { setBackgroundColor(divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }
        bar.addView(Button(this).apply {
            text = "重置"
            textSize = 13f
            setOnClickListener {
                policy.clear(); policy.putAll(original)
                applyFilter(query.text?.toString().orEmpty())
                Toast.makeText(this@ExcludePickActivity, "已还原为进入前的设置（未提交）", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
        bar.addView(Button(this).apply {
            text = "应用"
            textSize = 13f
            setOnClickListener {
                val items = ArrayList<String>(policy.size + wildcards.size)
                items.addAll(wildcards)               // 通配项原样保留
                // 字典序输出，「跟随声明」写成裸包名（人读起来最清楚）
                policy.entries.sortedBy { it.key }.forEach { (pkg, p) ->
                    items.add(if (p == Constants.ORIENT_PORTRAIT) "$pkg=1" else "$pkg=2")
                }
                onResult?.invoke(items.joinToString(","))
                onResult = null
                finish()
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
        root.addView(bar)

        setContentView(root)
        loadApps()
        applyFilter("")
    }

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val list = runCatching {
                pm.getInstalledApplications(0)
                    .asSequence()
                    .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
                    .map {
                        val label = runCatching { pm.getApplicationLabel(it).toString() }
                            .getOrDefault(it.packageName)
                        val sys = (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 ||
                                (it.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                        AppEntry(it.packageName, label, sys)
                    }
                    .sortedWith(compareBy({ it.name.lowercase() }, { it.pkg }))
                    .toList()
            }.getOrDefault(emptyList())
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                all = list
                applyFilter(query.text?.toString().orEmpty())
            }
        }.apply { isDaemon = true; name = "os4ffx-exclude-picker" }.start()
    }

    /** 过滤 + 排序：**已设置的一律置顶**，组内按名称；搜索时前缀命中优先。 */
    private fun applyFilter(q: String) {
        val key = q.trim().lowercase()
        var seq = all.asSequence()
        if (hideSystem) seq = seq.filter { !it.isSystem }
        if (onlyPicked) seq = seq.filter { policy.containsKey(it.pkg) }
        if (key.isNotEmpty()) {
            seq = seq.filter { it.name.lowercase().contains(key) || it.pkg.lowercase().contains(key) }
        }
        shown = seq.sortedWith(
            compareBy(
                { !policy.containsKey(it.pkg) },
                { key.isNotEmpty() && !it.name.lowercase().startsWith(key) && !it.pkg.lowercase().startsWith(key) },
                { it.name.lowercase() }, { it.pkg }
            )
        ).toList()
        adapter.notifyDataSetChanged()
        updateCount()
    }

    private fun updateCount() {
        val portrait = policy.count { it.value == Constants.ORIENT_PORTRAIT }
        val landscape = policy.count { it.value == Constants.ORIENT_LANDSCAPE }
        val hidden = policy.keys.count { p -> shown.none { it.pkg == p } }
        val hideNote = if (hidden > 0) " · 另有 $hidden 个未显示" else ""
        val wcNote = if (wildcards.isEmpty()) "" else " · 通配 ${wildcards.size} 条"
        val sysNote = if (hideSystem) "（已隐藏系统应用）" else "（含系统应用）"
        countView.text = "锁竖屏 $portrait · 锁横屏 $landscape$hideNote$wcNote" +
                " · 显示 ${shown.size}/${all.size} 个$sysNote"
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        return if (h > 0) h else dp(28)
    }

    companion object {
        private const val EXTRA_CURRENT = "exclude"

        private var onResult: ((String) -> Unit)? = null

        /**
         * @param current 当前名单原文（逗号分隔；`pkg` / `pkg=1` / `pkg=2`，可含 `com.foo.*`）
         * @param cb      提交回调，参数是**可直接写回**的新名单
         */
        fun open(ctx: Context, current: String, cb: (String) -> Unit) {
            onResult = cb
            ctx.startActivity(Intent(ctx, ExcludePickActivity::class.java).apply {
                putExtra(EXTRA_CURRENT, current)
            })
        }
    }
}
