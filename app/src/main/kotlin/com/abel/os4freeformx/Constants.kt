package com.abel.os4freeformx

/** 模块常量：包名、prefs 名、配置键、目标类名。 */
object Constants {
    const val VERSION = "0.9.39"
    const val PREFS_CFG = "os4freeformx_cfg"
    const val PREFS_BOUNDS = "os4freeformx_bounds"
    const val AUTHORITY = "com.abel.os4freeformx.store"
    const val ACTION_RELOAD = "com.abel.os4freeformx.action.RELOAD_PREFS"
    const val TAG = "OS4FreeFromX"

    const val PKG_SYSTEM = "system"
    const val PKG_SYSTEMUI = "com.android.systemui"

    // 注（2026-11-12）：已移除桌面（com.miui.home）作用域与 native hook。
    //   · libos4rusttouch.so 原本 inline hook 桌面 libapp_launcher.so 的
    //     GestureTouchableRegion::match_region_check，放宽手势条分屏/小窗热区；
    //   · 但放宽幅度由 persist.os4rusttouch.extra_dp / top_permille 控制，
    //     两者为空时逻辑直接 return 3 不做任何放宽 ⇒ hook 实际零效果；
    //   · 且该形态下桌面本就不该参与 SoSc 分屏交换，模块不再需要注入桌面进程。

    // ---- 配置键 ----
    const val K_ENABLE_LOG = "enable_log"
    /**
     * 隐藏小窗手势栏（原「沉浸式小窗底栏」并入小白条模块，2026-12-11）。
     * 只管**小窗自己那条底部手势栏**（视图与触摸逻辑保留，只是不绘制、不预留 insets）；
     * 顶部三点栏交回 MIUI 原生，不再受这个开关影响。
     */
    const val K_HIDE_MINI_HANDLE = "hide_mini_handle"
    // 注（2026-12-11）：记忆尺寸 / 记忆位置 / 折叠屏内外屏分别记忆三项功能已按用户要求删除，
    // 对应的配置键（remember_bounds / remember_fold）与存储链路一并去掉。
    // 小窗比例调节（三点菜单那排比例按钮 + 放大可调尺寸范围）。
    // 关掉后模块完全不碰 MIUI 的菜单与缩放上限 —— 避免"背景框大于应用可操作区、底部一片白"。
    const val K_RATIO_MENU = "ratio_menu"
    // 注：原「小窗无极调节」（K_FREE_RATIO / freeform_free_ratio）已于 v0.7.0 移除。
    //     实测四角拖动自由宽高比会与系统的比例吸附 / destination 几何互相覆盖，
    //     内容层与背景层难以始终自洽，稳定性不足以进正式版，故整体下线。
    // ── 分屏四项（移植自 HyperRefine）──
    /** 解除分屏方向限制：竖屏也能左右分屏、横屏也能上下分屏。实现见 SplitDirection.kt。 */
    const val K_SPLIT_UNLOCK_DIR = "split_unlock_direction"
    /** 多分屏（**3 个及以上**，不含 2 分屏）无级调节各应用宽度。实现见 MultiSplitRatio.kt。 */
    const val K_MULTI_SPLIT_FREE = "multi_split_free_ratio"
    /** 切换分屏方向（左右 ↔ 上下）时保持每个应用的占比。实现见 SplitRatioKeep.kt。 */
    const val K_SPLIT_RATIO_KEEP = "split_ratio_keep"
    /**
     * 记住分屏比例：一边应用退出（或进多任务）后再打开新应用重新组成分屏时，
     * 分割线回到用户上次拖到的位置，而不是回落到系统默认 1:1。实现见 Hooks.recordRatioFromSnap / restoreSplitRatio。
     */
    /** 把手（···）菜单同时显示左右与上下两对分屏按钮。实现见 CaptionSplitBoth.kt。 */
    const val K_CAPTION_SPLIT_BOTH = "caption_split_both"
    /**
     * 外屏分屏适配：三点菜单定位修正（显示尺寸换成真实屏、挖孔避让按真实摄像头）。
     * 实现见 [CaptionMenuOuter]。折叠屏专属，热开关。
     */
    const val K_OUTER_SPLIT = "outer_split"
    /**
     * 内屏三点菜单居中：把落在状态栏里的三点圆点**垂直对齐到状态栏图标/文字那一行**
     * （水平方向系统本来就居中，不动）。实现见 [CaptionMenuOuter]。
     */
    const val K_INNER_MENU_CENTER = "inner_menu_center"
    /** 轻折一下 → 分屏 +1（铰链角度判定触发）。实现见 FoldSplitTrigger.kt。 */
    const val K_FOLD_SPLIT = "fold_split"
    /** 轻折触发时当前应用留在哪一侧。取值为 [FOLD_SPLIT_LEFT] / [FOLD_SPLIT_RIGHT]。 */
    const val K_FOLD_SPLIT_SIDE = "fold_split_side"
    /** 轻折触发灵敏度（折下去多少度才判定为"开始折"）。现已改为 10~90° 滑动条，存的是角度数字（Float）。 */
    const val K_FOLD_SPLIT_DEPTH = "fold_split_depth"
    /**
     * 轻折触发后的行为。取值为 [FOLD_SPLIT_MODE_APPEND] / [FOLD_SPLIT_MODE_SWAP]。
     *
     * - [FOLD_SPLIT_MODE_APPEND]（原有逻辑）：每折一次加一格 —— 全屏 → 双分屏 → 三分屏 → …
     * - [FOLD_SPLIT_MODE_SWAP]（新增逻辑）：第一次折进左右双分屏，之后每次折都交换左右两格的位置。
     */
    const val K_FOLD_SPLIT_MODE = "fold_split_mode"
    // 注：原 K_RESIZE（"允许拖动调整尺寸"）是死开关：值存了、也读了，但全库没有任何代码用它，
    //     已移除（角柄缩放本来就是 MIUI 原生行为，模块不接管）。
    // 注（2026-11-12）：手势功能已于 2026-10-02 整体下线，本次连死代码一起删除
    //   （Gestures.kt、installGestures()、K_GESTURES / K_CORNER_FREEFORM 及其 Cfg 字段）。

    // ---- 小白条（手势导航条）----
    const val K_GESTURE_HANDLE = "gesture_handle"                // 总开关
    const val K_GESTURE_HANDLE_FOLLOW = "gesture_handle_follow"  // 小白条跟随手指滑动
    const val K_GESTURE_HANDLE_TOUCH = "gesture_handle_touch"    // 触摸小白条区域时显隐
    const val K_GESTURE_HANDLE_IDLE = "gesture_handle_idle"      // 空闲自动隐藏（沉浸）
    const val K_GESTURE_HANDLE_AREA = "gesture_handle_area"      // 底部命中带距离(dp，float)
    // ── 导航栏（NBI）：一份名单，每个应用只归属一个功能（避免两边都选）──
    const val K_NBI_ASSIGN = "nbi_assign"   // 逐行 "包名=模式"：1=隐藏导航栏 2=导航栏取色
    const val NBI_NONE = 0
    const val NBI_HIDE = 1
    const val NBI_SAMPLE = 2

    // ── 小窗增强（移植自 HyperCeiler，AGPL-3.0；出处见文件末尾）──
    /** 强制允许应用以小窗打开（不再受 MIUI 支持名单限制） */
    const val K_FORCE_FREEFORM = "force_freeform"
    /**
     * 通知栏下滑开小窗：解除 `AppMiniWindowManagerImpl#canNotificationSlide` 的应用限制，
     * 让任意应用的通知都能在通知栏下拉后滑出小窗入口（移植自 HyperFreeformX 1.3.0）。
     */
    const val K_NOTIFICATION_SLIDE = "notification_slide"
    /** 不限制小窗数量（多小窗） */
    const val K_MULTI_FREEFORM = "multi_freeform"
    /**
     * 媒体超级岛下拉开小窗：媒体岛展开后，在卡片上向下拖，直接把当前媒体应用
     * 拉成小窗（外卖/打车这类服务岛本来就有「下拉→小窗」的交互，媒体岛没有）。
     * 实现见 MediaIslandPull.kt。
     */
    const val K_MEDIA_ISLAND_PULL = "media_island_pull"
    /** 贴边小窗强制前台 */
    const val K_EDGE_FREEFORM_FRONT = "edge_freeform_front"

    // ── 旋屏（2026-11-20 自 OS4 Themer 移植过来）──
    /**
     * 方向不一致时提示旋转：锁定方向后，手机被转到与当前画面不一致的方向时，
     * 弹出旋转按钮，点一下就把屏幕转到你手持的方向。实现见 RotationHint.java。
     */
    const val K_ROTATION_HINT = "rotation_hint_enable"
    /**
     * 点击旋钮 = 强制旋转：应用在清单里把 screenOrientation 写死时，
     * 打开 WMS 的 fixed-to-user-rotation 把它强行转过去。实现见 OrientationForcer.java。
     *
     * 同时决定「自动旋转开着、但应用不跟随」时要不要弹旋钮。
     */
    const val K_FORCE_ROTATE = "force_rotate"
    /**
     * 展开内屏时联动自动旋转：展开瞬间临时解除旋转锁定、跟随传感器 5 秒，
     * 到点把当时的方向重新锁定。实现见 InnerRotationHost.java（自 OS4 Themer 原样移植）。
     */
    const val K_INNER_FOLLOW_ROTATION = "inner_follow_rotation"
    /**
     * 忽略应用的横竖屏声明：manifest 里写死的 `screenOrientation` 与运行时的
     * `setRequestedOrientation` 全部不作数，所有活动交给系统旋转策略
     * （自动旋转开着就跟传感器，旋转锁定了就跟随锁定）。
     *
     * 移植自独立模块 `com.abel.forcerotate`（ForceRotate v1.4），实现见 ForceOrient.java。
     * 默认**开**（0.9.21 起，与其它旋屏项一致）：用户确认要把"所有应用跟随系统"作为默认行为。
     */
    const val K_IGNORE_ORIENTATION = "ignore_orientation"
    /**
     * 上面那条的**例外名单**：逗号分隔的包名，支持 `com.foo.*` 前缀通配。
     *
     * 名单里的应用保留自己声明的方向（游戏横屏、相机、只做竖屏的阅读器），
     * 其余应用继续跟随系统旋转。设置页「旋屏 → 例外应用」提供搜索 + 多选界面
     * （ExcludePickActivity），勾完立刻写回这里。
     *
     * 默认排掉桌面与系统界面（它们在横屏下有各自的布局策略，跟着转只会错位）。
     */
    const val K_IGNORE_ORIENTATION_EXCLUDE = "ignore_orientation_exclude"

    // 名单里每一项的**方向策略**（2026-12-13 定稿：只有两档，写成 `pkg=1` / `pkg=2`）。
    // 两档在各自族内都跟随系统旋转：竖屏正竖↔倒竖、横屏左横↔右横（实现用 USER_PORTRAIT/USER_LANDSCAPE）。
    /** 锁竖屏。 */
    const val ORIENT_PORTRAIT = 1
    /** 锁横屏。 */
    const val ORIENT_LANDSCAPE = 2
    // ── 魔法窗口（magic-windows）：宽屏把应用收成固定比例 + 两侧模糊 ──
    /** 总开关 */
    const val K_MAGIC_WINDOW = "magic_window"
    /** 逐行 "包名=比例"，比例取值同 [MagicWindow.RATIOS]（如 "16:9"） */
    const val K_MAGIC_RATIO_MAP = "magic_ratio_map"

    /** 多小窗上限：256 = HyperCeiler 用值，等价于"实际不限制" */
    const val FREEFORM_MAX_COUNT = 256

    const val DEF_ENABLE_LOG = false
    /** 隐藏小窗手势栏：默认开（等价于原来「沉浸式小窗底栏」唯一真正在做的视觉隐藏）。 */
    const val DEF_HIDE_MINI_HANDLE = true
    const val DEF_RATIO_MENU = true
    // 分屏四项默认开（移植即生效；均为热开关，关掉立刻退回系统原行为，不用重启 SystemUI）
    const val DEF_SPLIT_UNLOCK_DIR = true
    const val DEF_MULTI_SPLIT_FREE = true
    const val DEF_SPLIT_RATIO_KEEP = true
    // 功能暂停：默认关闭。恢复时改回 true，并取消 Hooks.kt 里 installSplitRatio 那行的注释。
    const val DEF_CAPTION_SPLIT_BOTH = true
    /** 外屏分屏适配：默认开（折叠屏外屏与内屏行为对齐）。 */
    /** 外屏分屏适配：默认开（把系统三点菜单放到外屏全屏应用顶部）。 */
    const val DEF_OUTER_SPLIT = true
    /** 内屏三点菜单居中：默认开（只改位置，不动菜单内容与交互）。 */
    const val DEF_INNER_MENU_CENTER = true
    /** 摄像头分屏入口：默认开。 */
    const val FOLD_SPLIT_LEFT = "left"
    const val FOLD_SPLIT_RIGHT = "right"
    /** 每折一次加一格（原有逻辑）。 */
    const val FOLD_SPLIT_MODE_APPEND = "append"
    /** 第一次折进双分屏，之后每次折交换左右两格（新增逻辑）。 */
    const val FOLD_SPLIT_MODE_SWAP = "swap"
    // 轻折加分屏：自 v0.7.9 起**默认开**（= 用户当前配置；折叠屏轻折一下进分屏已成主力习惯，写入默认让新装即生效）。
    const val DEF_FOLD_SPLIT = true
    /**
     * 轻折后**当前应用留在右侧**，新开的一格在左边。
     *
     * 2026-11-23 按用户要求改为默认右侧（此前是左侧）。
     */
    const val DEF_FOLD_SPLIT_SIDE = FOLD_SPLIT_RIGHT
    /**
     * 默认**交换模式**：轻折一次进左右双分屏，之后每次轻折交换左右两格。
     *
     * 2026-11-23 按用户要求从「每折加一格」改为交换模式
     * （用户要的是"轻折一次左右分屏"，不是越折越多的多分屏）。
     */
    const val DEF_FOLD_SPLIT_MODE = FOLD_SPLIT_MODE_SWAP
    /**
     * 旧三档灵敏度（v0.7.7 及以前，现已改为 10~90° 滑动条）。仅用于把老配置迁移成数字角度。
     */
    const val FOLD_SPLIT_DEPTH_SENSITIVE = "sensitive"
    const val FOLD_SPLIT_DEPTH_NORMAL = "normal"
    const val FOLD_SPLIT_DEPTH_SLUGGISH = "sluggish"
    /** 轻折触发灵敏度默认值：折下去约 15° 才判定为"开始折"（比原"标准 20°"更易触发一点）。单位：度。 */
    /**
     * 轻折触发深度（度）。
     *
     * <p>⚠️ 2026-11-21 从 15 收紧到 **30**。
     * 实机误触发证据：用户「手机旋转或不小心碰到，过一会儿发现半边屏幕变分屏了」，
     * 日志：`完全展开 178.0°，历时 243ms，最低 163.0° ⇒ 触发` ——
     * 178-163 = 15°，**刚好压线通过**。
     *
     * 日常拿起手机、翻转、放到桌上，铰链角抖动 15° 非常容易；
     * 而真正想折叠时一般会折到 130° 以下。30° 既能区分开，又不需要刻意用力。
     */
    /**
     * 轻折触发深度（度）。
     *
     * <p>保持 **15°**：这是原本正常使用的手感。
     * 2026-11-21 曾试过收紧到 30° 防误触，但用户反馈「影响正常想分屏时折叠的使用」⇒ 已回退。
     *
     * <p>防误触**改由时间维度**承担（见 `FoldSplitTrigger.MIN_FOLD_DURATION_MS`）：
     * 深度决定"好不好折"，时间决定"是不是手滑"，两者分工不重叠。
     */
    const val DEF_FOLD_SPLIT_DEPTH = 10
    const val DEF_GESTURE_HANDLE = true
    const val DEF_GESTURE_HANDLE_FOLLOW = true
    const val DEF_GESTURE_HANDLE_TOUCH = true
    const val DEF_GESTURE_HANDLE_IDLE = true
    const val DEF_GESTURE_HANDLE_AREA = 24f
        // 导航栏归属默认名单（v0.7.9 起写入用户实机配置：京东/美团/淘宝等取色或隐藏导航栏）。
        // 格式逐行 "包名=模式"：1=隐藏导航栏 2=导航栏取色。
        const val DEF_NBI_ASSIGN = "com.jd.jxj=2\ncom.jingdong.app.mall=2\ncom.jzyd.coupon=1\ncom.mybank.android.phone=1\ncom.sankuai.meituan=2\ncom.taobao.taobao=1\ncom.xiaopeng.mycarinfo=2"
    // 魔法窗口：默认关闭（零行为变化，用户在设置里逐个应用打开）
    const val DEF_MAGIC_WINDOW = false
    const val DEF_MAGIC_RATIO_MAP = ""

    // 旋屏三项默认开（与 OS4 Themer 的线上默认一致；均为热开关，关掉立刻退回系统原行为）
    const val DEF_ROTATION_HINT = true
    const val DEF_FORCE_ROTATE = true
    const val DEF_INNER_FOLLOW_ROTATION = true
    /**
     * 跟随系统旋转：默认**开**（0.9.21 起）。
     * 这一条会全局改写所有应用的方向声明，所以设置页把它放在「旋屏」第一项、随时可关。
     */
    const val DEF_IGNORE_ORIENTATION = true
    /** 默认排除：桌面（Rust 版 launcher）+ 系统界面。 */
    const val DEF_IGNORE_ORIENTATION_EXCLUDE = "com.miui.home,com.android.systemui"

    /** 展开联动时跟随传感器的时长（毫秒）——与 OS4 Themer 的 INNER_FOLLOW_DURATION_MS 一致。 */
    const val INNER_FOLLOW_DURATION_MS = 5000L

    // 小窗增强默认值（用户 2026-10-15 要求移植，默认开）
    const val DEF_FORCE_FREEFORM = true
    const val DEF_MULTI_FREEFORM = true
    const val DEF_EDGE_FREEFORM_FRONT = true
    const val DEF_NOTIFICATION_SLIDE = true
    /** 媒体超级岛下拉开小窗（默认开）。 */
    const val DEF_MEDIA_ISLAND_PULL = true

    // ---- 目标类（HyperOS 4 / Android 17 实测确认）----
    /** wm shell 小窗装饰（systemui 进程，来自 /system_ext/framework/Miui-WindowManager-Shell.jar） */
    const val CLS_DECOR_INFO = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationInfo"
    const val CLS_DECOR_BASE = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationBase"
    const val CLS_DECOR_DOT = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationDot"
    const val CLS_DECOR_BOTTOM = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationBottom"
    const val CLS_DECOR_CONTROLLER = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationController"
    const val CLS_DECOR_DOT_VIEW = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationDotView"
    const val CLS_DECOR_BOTTOM_VIEW = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationBottomView"
    const val CLS_DECOR_VIEW_MODEL = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.MulWinSwitchDecorViewModel"
    const val CLS_DECOR_IMMERSIVE = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationImmersiveHelper"
    const val CLS_BOTTOM_VIEW_HOST = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationBottomViewHost"
    const val CLS_DOT_VIEW_HOST = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationDotViewHost"
    /** ★ v0.4.43：旋转时"算旋转后的 bounds 与 scale"的那个类（用户点破的正解入口） */
    const val CLS_FREEFORM_MODE_UTILS = "com.android.wm.shell.multitasking.miuifreeform.MiuiFreeformModeUtils"
    /**
     * SystemUI 通知行的小窗闸门（本机 MiuiSystemUI.apk classes2.dex 实测确认）。
     * `canNotificationSlide(String, PendingIntent): boolean` 的两个调用方都在
     * `ExpandableNotificationRowInjector#updateFreeformTipView / #updateMiniWindowBar`，
     * 即「通知栏里这条通知能不能滑出小窗入口」。
     */
    const val CLS_APP_MINI_WINDOW =
        "com.android.systemui.statusbar.notification.policy.AppMiniWindowManagerImpl"

    /** MIUI 小窗装饰的触摸监听（探针：确认装饰层是否收得到触摸） */
    const val CLS_DECOR_TOUCH = "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationTouchListener"
    /** MIUI 自带的小窗角标/缩放描边视觉（角柄已交回原生，不再 hook） */
    const val CLS_CORNER_TIP = "com.android.wm.shell.multitasking.common.corner.MultiTaskingCornerTipAndStrokeController"
    /** 三点菜单：容器（纯代码 LinearLayout）与它的高度来源 */
    const val CLS_CAPTION_CONTAINER =
        "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.handlemenu.MiuiCaptionContainerView"
    const val CLS_EXTEND_MODE_INFO =
        "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.handlemenu.MiuiExtendModeInfo"
    const val CLS_RES_MANAGER = "com.android.wm.shell.multitasking.miuimultiwinswitch.MulWinSwitchResourceManager"
    /** 缩放动画目标：`setAnimParam(bounds, scaleX, scaleY, anchorY)`，也是 MIUI 自己提交 bounds 的收尾路径 */
    const val CLS_ANIM_TARGET = "com.android.wm.shell.multitasking.common.animation.MultiTaskingAnimTarget"
    const val CLS_MULTITASKING_CTL = "com.android.wm.shell.dagger.MultiTaskingControllerImpl"
    const val CLS_SHELL_TASK_ORG = "com.android.wm.shell.ShellTaskOrganizer"
    /** 角柄缩放：MIUI 的上下限公式从这里取参数 */
    const val CLS_FF_TASK_INFO = "com.android.wm.shell.multitasking.common.taskmanager.MiuiFreeformModeTaskInfo"
    /** 装饰的阴影/底色层（用户说的“背景”就是它） */
    const val CLS_DECOR_SHADOW =
        "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationShadow"
    /** 迷你/贴边态的点击恢复（getRestoredBounds 给出恢复目标） */
    const val CLS_MINI_HANDLER =
        "com.android.wm.shell.multitasking.miuifreeform.MiuiFreeformModeMiniStateHandler"
    const val CLS_FF_RESIZE_HANDLER = "com.android.wm.shell.multitasking.miuifreeform.MiuiFreeformModeResizeHandler"
    /** 双应用分屏的把手吸附算法（HyperOS 4 的 AOSP 分屏路径） */
    const val CLS_DIVIDER_SNAP = "com.android.wm.shell.common.split.DividerSnapAlgorithm"
    /** 折叠屏的分隔条视图（拖动入口 onTouch） */
    const val CLS_SOSC_DIVIDER_VIEW = "com.android.wm.shell.sosc.common.split.DividerView"
    /** 折叠屏走的那套（SoSc）分屏布局 */
    const val CLS_SOSC_SPLIT_LAYOUT = "com.android.wm.shell.sosc.common.split.SplitLayout"
    /** 折叠屏走的那套（SoSc）分屏吸附算法 */
    const val CLS_SOSC_DIVIDER_SNAP = "com.android.wm.shell.sosc.common.split.DividerSnapAlgorithm"
    // ── 分屏四项（移植自 HyperRefine，类名均与本机 _recon/out_jadx 逐条核对）──
    /** 分屏能力总闸：`allowLeftRightSplitInPortrait(Context)` / `isLeftRightSplit()` */
    const val CLS_SPLIT_UTILS_IMPL = "com.android.wm.shell.common.split.SplitUtilsImpl"
    /** `SplitUtilsImpl` 的单例入口（`getInstance()`） */
    const val CLS_SPLIT_UTILS_STUB = "com.android.wm.shell.common.split.SplitUtilsStub"
    /** `allowLeftRightSplitInPortrait(Resources)`（静态） */
    const val CLS_SPLIT_SCREEN_UTILS = "com.android.wm.shell.common.split.SplitScreenUtils"
    /** SoSc 分屏总服务：`supportTopBottomSplitFeature/Device()`、`switchSplitDirection()` 等 */
    const val CLS_SOSC_UTILS_IMPL = "com.android.wm.shell.sosc.SoScUtilsImpl"
    /** SoSc 分屏协调器：`switchSplitDirection(String)`、`updateDividerFixedState(boolean)` */
    const val CLS_SOSC_STAGE_COORD = "com.android.wm.shell.sosc.SoScStageCoordinator"
    /** 把手菜单未进分屏时的方向来源（`isLeftRightSplit()` 静态） */
    const val CLS_MULWIN_SPLIT_UTILS =
        "com.android.wm.shell.multitasking.miuimultiwinswitch.MulWinSwitchSplitUtils"
    /** 多分屏（3 个及以上）吸附算法：`calculateSnapTarget/snap/isValidWidth` */
    const val CLS_MULTI_SPLIT_SNAP = "com.android.wm.shell.multiplesplit.MultipleSplitSnapAlgorithm"
    /** 多分屏吸附目标（非静态内部类，构造需外部实例） */
    const val CLS_MULTI_SPLIT_SNAP_TARGET =
        "com.android.wm.shell.multiplesplit.MultipleSplitSnapAlgorithm\$SnapTarget"
    /** 多分屏布局：`getSnapPosition(int)`、`mCurrentDividerPosition`（size+1 = 当前分屏数量） */
    const val CLS_MULTI_SPLIT_LAYOUT = "com.android.wm.shell.multiplesplit.MultipleSplitLayout"
    /** 把手菜单圆点的缩放/枢轴动画：`updateDotPositionInfo(5 参)` */
    const val CLS_DECOR_ANIM =
        "com.android.wm.shell.multitasking.miuimultiwinswitch.miuiwindowdecor.decoration.MiuiDecorationAnim"
    /** 显示尺寸（补宽后的菜单按屏幕边界避让） */
    const val CLS_MULTITASKING_DISPLAY_INFO = "com.android.wm.shell.multitasking.common.MultiTaskingDisplayInfo"
    // ── 魔法窗口（magic-windows）—— 来自 /system_ext/framework/miui-embedding-window.jar ──
    /** 嵌入窗口总服务：isEmbeddingEnabledForPackage(String) 是"该包是否走 magic-windows"的总闸（纯函数） */
    const val CLS_EMBED_SVC = "com.android.server.wm.MiuiEmbeddingWindowService"
    /** 规则表：isEmbeddingEnabledForPackage 的真实实现类 */
    const val CLS_EMBED_RULE = "com.android.server.wm.MiuiSystemEmbeddedRule"
    /** 固定宽高比服务（决定 16:9 等比例，cmd MiuiSizeCompat 的实现） */
    const val CLS_SIZE_COMPAT = "com.android.server.wm.MiuiSizeCompatInternal"

    /** 分屏布局：setDivideRatio(id) 按吸附目标的 snapPosition 定位 */
    const val CLS_SPLIT_LAYOUT = "com.android.wm.shell.common.split.SplitLayout"

    /**
     * 分屏「16:9 磁吸档」的小边像素（用户 2026-10-18 实测定稿，2026-10-24 要求恢复）。
     *
     * 物理含义：小窗的短边 = 940px 时，恰好是「16:9 视频旋转后的竖条」——
     *   左窗 940 ÷ 屏高 1672 = 0.5622，而 9 ÷ 16 = 0.5625（只差分割线取整）。
     *   左窗放横屏视频：左右满铺、上下无黑边。
     *
     * 吸在固定像素而不是固定百分比，是为了内屏/外屏、横屏/竖屏都得到同样大小的"小边"；
     * 磁吸半径 5% 跨度（用户指定，2% 实测太窄划不过去）。
     */
    const val SPLIT_SMALL_SIDE_PX = 940
    /** 小窗位置/尺寸计算（boot classpath: /system_ext/framework/miui-framework.jar） */
    const val CLS_MULTIWINDOW_UTILS = "android.util.MiuiMultiWindowUtils"
}
