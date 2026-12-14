# NOTES：方向「例外应用」（v0.9.32，2026-12-12）

给「跟随系统旋转（忽略应用方向声明）」加一份**例外名单**，且每项可选三档策略：

| 名单写法 | 含义 | 用途 |
| --- | --- | --- |
| `com.foo.app` | 跟随应用自己的声明（**不干预**） | 应用自己声明了方向且可信（王者 `SGameActivity` = sensorLandscape） |
| `com.foo.app=1` | **锁竖屏**（PORTRAIT） | 信息流、浏览器、微信这类"横过来反而难用"的 |
| `com.foo.app=2` | **锁横屏**（SENSOR_LANDSCAPE） | 游戏启动壳（金铲铲 `.ApolloZGame` 之类） |
| 不在名单 | 跟随系统旋转策略 | 默认行为 |

## 为什么不是"排除 / 不排除"两态（2026-12-12 真机定论）

用户最初要求"例外应用 = 遵循应用默认规则"，实测发现两种现象：

1.《王者荣耀》`SGameActivity` 声明 `sensorLandscape`(0x6) → 例外生效后竖屏拿也横 ✓
2.《金铲铲》声明 `landscape`(0x0)，但竖屏拿打开还是竖 ✗
3.「51 吃瓜」`com.wycg.icg.MainActivity`、夸克 `com.ucpro.MainActivity` → **manifest 里根本没声明方向**，
   横屏拿打开就横 ✗

第 2 条是"已经开着的 record 没被还原"（见下），第 3 条是真需求差异：
**未声明方向的 Activity，「不干预」等于跟随传感器**，用户看到的仍然是"跟着系统转"。
所以要给名单加锁方向策略，而不是只做排除。

## 旧 record 不会被还原（第 2 条现象的根因）

改写只发生在 `ActivityRecord` 构造时；**task 复用不重建 record**。用户把金铲铲加进名单之前
它就开着，record 上的 `info.screenOrientation` 还是当初被钉成的 `-1`，于是"加了名单还是竖屏"。
证据（`dumpsys activity activities`）：

```
source=ActivityRecord{... com.tencent.jkchess/.ApolloZGame t33056} SCREEN_ORIENTATION_USER_LANDSCAPE
source=ActivityRecord{... com.tencent.jkchess/.ApolloZGame t33056} SCREEN_ORIENTATION_UNSPECIFIED  ← 被改写
source=ActivityRecord{... com.tencent.tmgp.sgame/.SGameActivity t33057} SCREEN_ORIENTATION_SENSOR_LANDSCAPE  ← 名单生效后才建，没被碰
```

`releaseIfNotForced()`（v0.9.31 起，原 `releaseExcluded`）在方向计算路径上补了对称还原：
策略变成"不干预"（名单外 / 跟随声明）时把改写过的字段还回原值。**但它属于 system 作用域，
要重新注入才生效** —— 装完包必须软重启（本机用 KSU 管理器「月虹」的过检测软重启，会连 lspd 一起重启）。

## 入口

设置页「旋屏 → 例外应用（选择不跟随系统的应用）」= 搜索 + 逐应用选策略（不加入 / 跟随声明 / 锁竖屏 / 锁横屏）。

## 1. 代码位置

| 文件 | 作用 |
| --- | --- |
| `ExcludePickActivity.kt` | 选择器：搜索（应用名 / 包名）、多选、已选置顶、只显示已选、含系统应用、重置 / 应用；只有点「应用」才提交 |
| `SettingsActivity.orientationExcludeRow()` | 入口行：显示「当前例外 N 个应用」，点开选择器；保存结果按**回读校验**提示成功/失败 |
| `ForceOrient.java` | 名单匹配（`Excl` 不可变快照：精确包名 `HashSet` + 前缀数组）、`releaseExcluded()` 即时还原 |
| `Cfg.ignoreOrientationExclude` | 名单原文（`ffx_ignore_orientation_exclude`），`Cfg.readRotationPrefs()` 每次刷新推给 `ForceOrient.setExclude` |

名单格式：逗号分隔的包名，允许 `com.foo.*` 前缀通配。默认
`com.miui.home,com.android.systemui`。选择器提交时**原样保留通配项**（用户手写的规则不会被一次「应用」抹掉）。

## 1.5 ⚠️ 常量值：USER_LANDSCAPE = 11，14 是 LOCKED（2026-12-13 实测）

| 常量 | 真实值（`javap -constants` 查 android-36/android.jar） |
| --- | --- |
| `SCREEN_ORIENTATION_USER_LANDSCAPE` | **11** |
| `SCREEN_ORIENTATION_USER_PORTRAIT` | 12 |
| `SCREEN_ORIENTATION_FULL_USER` | 13 |
| `SCREEN_ORIENTATION_LOCKED` | **14** |

写成 14 时 `dumpsys` 会显示 `overrideOrientation=SCREEN_ORIENTATION_LOCKED`
（= 锁定当前方向），表现就是"竖着打开游戏锁成竖屏"。改成 11 后实测：

```
金铲铲 → overrideOrientation=SCREEN_ORIENTATION_USER_LANDSCAPE
         屏幕 mBounds=Rect(0,0-2364,1672) land mRotation=ROTATION_270   ✅ 横屏
51吃瓜 → overrideOrientation=SCREEN_ORIENTATION_USER_PORTRAIT
         屏幕 mBounds=Rect(0,0-1672,2364) port mRotation=ROTATION_180   ✅ 竖屏
```

查法（本机自带）：
```bash
unzip -o -q $ANDROID_JAR 'android/content/pm/ActivityInfo.class' -d /tmp/aic
javap -constants -p /tmp/aic/android/content/pm/ActivityInfo.class | grep SCREEN_ORIENTATION_
```

## 2. 两个真机结论（这次踩出来的）

### 2.1 普通应用写不进 `Settings.System` —— 整个 App 侧保存一直是假的

现象：点「应用」后界面显示"当前例外 4 个应用"，但
`settings get system ffx_ignore_orientation_exclude` 仍是 `null`。logcat：

```
W OS4FreeFromX: 写系统设置失败：ffx_ignore_orientation_exclude ← … /
  java.lang.IllegalArgumentException: You cannot keep your settings in the secure settings.
```

- 该异常来自 `/system/priv-app/SettingsProvider`（`WritableNamespaces` 那套字符串）。
- **不是长度问题**：33 字符的 `com.android.systemui,com.miui.home` 同样被拒；
  `putBoolean` 也一样（切换「跟随系统旋转」后 `ffx_ignore_orientation` 仍是 1）。
- 结论：Android 14+ 只允许**系统应用**写 `Settings.System` 私有键，普通应用通道整个不可用。
  历史上那些 `ffx_*` 值应该是更早的系统版本 / root 写进去的，所以一直没人发现"保存是假的"。

**修法**：`AppPrefs` 的所有写入改走 `Store.putViaSu()`（`su -c 'settings put system <键> <值>'`，
KernelSU 已授权本 App），并且**回读校验**（`Settings.System.getString` 等于要写的值才算成功），
失败会 Toast + `Log.w`。写入是 `su` 进程 fork，几十~几百 ms，所以统一丢到单线程池；
SeekBar 那种高频写用 `AppPrefs.pending` 去抖，同一个键只落最后一个值。

验证：
```bash
settings get system ffx_ignore_orientation            # 拨一下开关，值要跟着变
adb logcat -s OS4FreeFromX | grep 保存失败            # 没有输出 = 都写进去了
```

### 2.2 LSPosed 的 `modules.apk_path` 每次 `pm install -r` 都滞后

`pm install -r` 到新目录后，`/data/adb/lspd/config/modules_config.db` 里的路径仍是旧目录；
旧目录已被删 → lspd 打开模块失败会**静默跳过整个模块**。应急：把新 APK 复制回 db 里的旧路径
（`chmod 644` + `chown system:system` + `restorecon`）。下次 `pm install` 会覆盖这层临时文件。

## 3. 生效语义

| 场景 | 行为 |
| --- | --- |
| 勾上应用 → 「应用」 | 名单写盘；`ForceOrient.releaseExcluded()` 在下一次方向计算（切回该应用 / 转一下）把已改写过的 record 还原成它自己的声明 |
| 从名单里移除 | 下一次 `ActivityRecord` 构造时按名单重新判断（`isTarget` 命中）→ 重新钉 `-1` |
| 名单里有 `com.foo.*` | 前缀匹配；选择器不会显示、也不改动这些项 |
| 小窗（`windowingMode == 5`） | 永远豁免，与名单无关 |

注意：`releaseExcluded()` 是 v0.9.31 新加的代码，而 `ForceOrient` 在 **system 作用域**——
要让"勾上后当场还原"这条路生效，需要 system_server 侧重新注入（框架级 / 过检测软重启）。
只装 APK 不重启时，旧注入里的名单匹配仍然有效：**重进一次那个应用**就会按新名单走。

## 4. 验收清单

1. 设置页「旋屏」出现「当前例外 N 个应用（桌面与系统界面默认在名单里）」+ 按钮。
2. 点开 → 搜索「王者」→ 只剩王者荣耀；点整行 = 勾上（行置顶、计数 +1）。
3. 点「应用」→ Toast「已保存例外名单（N 个）…」；`settings get system ffx_ignore_orientation_exclude` 与勾选一致。
4. 重进设置页 / 杀掉 App 进程再打开 → 勾选状态从磁盘恢复（`ExcludePickActivity` 以 `Cfg.ignoreOrientationExclude` 回填）。
5. 「重置」= 回到进入页面时的勾选（不提交）。

## 5. 小窗豁免误伤全屏：记录上的 windowingMode 会滞后（2026-12-14，v0.9.39 修）

**现象**（用户报）：夸克在例外名单里选「不加入」，系统转横时它仍竖着，并把整个屏幕拉回竖屏。

**复现与证据**（强制横屏 `settings put system user_rotation 1`，外屏 1168×1712）：

| 应用 | manifest 方向 | overrideOrientation | requestedOrientation | 结果 |
| --- | --- | --- | --- | --- |
| 微信 | portrait | UNSPECIFIED | UNSPECIFIED | 跟随横屏 ✅ |
| 酷安 | 未声明 | UNSPECIFIED | UNSPECIFIED | 跟随横屏 ✅ |
| 夸克 | 未声明 | **PORTRAIT** | UNSPECIFIED | 屏幕被拉回 ROTATION_0 ❌ |

夸克 `mOriginScreenOrientation=UNSPECIFIED`、`requestedOrientation=UNSPECIFIED`，只有
`overrideOrientation` 停在 PORTRAIT —— 说明 `forcedOrientationOf()` 整条把它跳过了，
不是改写失败。

**根因**：`isFreeform()` 先读 `ActivityRecord` 自己的 windowingMode，再退到 Task。
夸克曾经以小窗打开（record 上 `mLastNonFullscreenBounds` 有值），后来变全屏，
**record 的 windowingMode 仍残留 FREEFORM，而 Task 已是 fullscreen** ——
于是被当成小窗，命中「小窗豁免」，所有方向改写放行，MIUI 按自己的策略锁回竖屏。

旁证（`dumpsys` / `dexdump`）：`mOverrideOrientation` 是 `WindowContainer` 的 private int，
唯一写入点是 `WindowContainer.setOrientation(int, WindowContainer)`：先调
`setOverrideOrientation(v6)`，**随后又直接 `iput v6`**。所以「小窗豁免」一旦误判，
后面没有任何 hook 会再纠正它。

**修法**（`ForceOrient.java`）：
- `isFreeform()` 改为 **以 Task 的窗口模式为准**（`taskWindowingMode()`），
  拿不到 Task 才退回 record 自己的值；
- 被小窗豁免跳过时记一条 `跳过（小窗）：<包名> taskMode=… recordMode=…`（每包一次），
  以后同类问题看一行日志就能定位，不再"日志里什么都没有"。

**验证**（kSU 软重启后，v0.9.39 / 381）：
`overrideOrientation=SCREEN_ORIENTATION_UNSPECIFIED`、`CurrentConfiguration … land … ROTATION_90`
→ 夸克跟着横；`user_rotation` 还原成 0 后回到竖屏，override 仍是 UNSPECIFIED（正常跟随）。

**部署**：`pm install -r` 只换 APK；本机 `pm install` 不接受 `--no-incremental`（Unknown option），
直接 `pm install -r /data/local/tmp/xxx.apk`（system_server 读不了 /sdcard，先拷到 `/data/local/tmp`）。
system 侧新逻辑要一次软重启才注入。
