# Android R7 自动全画幅

2026-12-08。候选实现，仅本工作树（`codex/r7-android-display-20261208`，基线 `14fb32d1`）。默认开启，`TOUCHHLE_DS_FULLFRAME=0` 或启动器“全画幅：关闭”回退到原味 3:2。

## 目标与来源

用户要求：私有 R7 全画幅候选，**默认自动跟可用物理 drawable**，无应用加黑边、无拉伸、无裁切；基准 PC 原版 1.3.34；宽保持垂直视野增加左右、窄保持水平视野增加上下；覆盖边缘剔除、人物/准星比例、居中 logo、菜单命中、高清教程/章节/任务/字幕与安全区；AA 与纹理设置独立；渲染背景与安全区内操作控件分别处理；不可绘制传感器/系统区域不当程序黑边。

几何与投影策略的 PC 证据在 `D:/DeadSpaceR6/report/r7-display-20261208/`（Windows R6 候选 `55b09ca3`，`dev-docs/PC-ARBITRARY-ASPECT.md`）。本实现沿用同一策略模块的公式，不复制 PC 呈现代码。

## 为什么 Android 不需要保留 3:2 视口

原版 1.3.34 的相机 aspect 来自**显示横屏**的 `UIScreen.bounds` 尺寸，投影是 `m00 = cot(fov/2)/aspect`、`m11 = cot(fov/2)`（`m3g::Camera::UpdateCachedProjectionTransform`，0x004da868）。因此：

- 宽于 3:2：`m11`（显示垂直视野）不变，`m00` 随 aspect 变小，天然“保持垂直视野、扩左右”。**不需要改来宾代码**，只要让来宾真正看到更大的可用范围。
- 窄于 3:2：原版会裁掉左右。必须在 `m3g::Camera::SetPerspective`（0x004da734）把 fov 放大为 `2*atan(tan(fov/2) * 1.5/aspect)`，保持显示水平视野并增加上下。

`CameraController::ScreenToWorldSpace` 反解同一缓存矩阵，`Frustum::Frustum` 也由它构造，所以剔除、拾取与触控射线随投影自动一致，不需要第二套参数。

## 组成

1. `src/ds_display_frame.rs`（平台无关、无状态）：`display_aspect`、`fov_degrees_for_display`、`guest_points_for_drawable`、`fit_viewport`、`Insets`（`parse`/`clamped`/`safe_rect`）。只有有效视口的物理像素进入这些函数；不出现设备名或比例档位。
2. `src/ds_full_frame.rs`（宿主交接 + 窄画幅相机修复）：
   - `prepare()` 在 `Window::new` **之前**校验开关、`com.ea.deadspace.bv` + `1.3.34`、量到的 drawable，然后把 guest frame 写进 `options.host_screen_size`，使 `Window::screen_size()`/`viewport()` 与 `UIScreen.bounds` 用同一个值。
   - `prime()` 只在**窄画幅**时安装断点：导出符号 `__ZN3m3g6Camera14SetPerspectiveEffff` 必须等于 0x004da734 且 10 条原始指令逐字匹配、4 个 `CameraController` 调用点匹配；否则原样保留。宽画幅只打印“原投影已满足策略，未改来宾代码”。
   - 命中时只重放 `stm sb,{r1,r2,r3}`，保留 GPR/CPSR/FPSCR、源常量对象与返回状态。
3. `src/window.rs`：`viewport()` 改用 `ds_display_frame::fit_viewport`（与旧的内联公式逐分支等价，另加 1 像素取整吸附与不越界约束），并新增 `[DSviewport]` 一次性记录真实 drawable/guest frame/viewport/旋转/是否应用黑边。旋转或 SDL surface 重建后 drawable 形状变化会再记录一行，呈现几何每帧重新计算，**不存在缓存的永久黑边**。
4. `src/frameworks/uikit/ui_screen.rs`：`bounds`/`nativeBounds` 在 `prepare` 成功后返回同一 guest frame（肖像序，短边固定 320 逻辑点）。
5. `src/ds_startup_report.rs`：新增 `display` 段，记录 drawable、guest frame、viewport、旋转、insets、安全区、呈现路径与 fullframe 状态；drawable 变化时重写，所以文件描述最近一次真实呈现。
6. Java：
   - `DisplayFrameGeometry`（无 `android.*` 依赖，纯 Java）：与 Rust 相同的公式，供启动器读数与安全区使用，`tools/tests/DisplayFrameGeometryTest.java` 逐项钉住共享用例。
   - `MainActivity.configureDisplayFrame()` 在原生线程启动前读取横屏序的真实 drawable，写入 `TOUCHHLE_DS_FULLFRAME`、`TOUCHHLE_DS_FULLFRAME_DRAWABLE` 和 `TOUCHHLE_DS_SAFE_INSETS`。`DisplaySafeArea` 在 API 28 通过 `WindowInsets.getDisplayCutout()` 读取安全区，API 29 起才能用 `Display.getCutout()`。Android 9 首次沉浸时窗口可能尚未挂载，此时使用零边距，后续沉浸和旋转重新读取。API 28–29 逐边合并系统栏与缺口，API 30 起由 `WindowInsets.getInsets()` 合并。安全区只约束宿主绘制的章节、教程、任务、字幕、FPS 和翻转按钮。
   - `ChapterOverlayView`：新增 `fullframe`，全画幅时面板用整个安全区而不是居中 3:2；关闭时保持原有 3:2/拉伸构图。
   - `LauncherActivity`/`LaunchReview`：新增“全画幅：自动 / 关闭”循环按钮（默认自动，持久化 `fullframe`，与“拉伸铺满”互斥）；分辨率摘要按实际 drawable 报告内部渲染与游戏视区。

## 比例与像素预算

guest frame 固定**短边 320 逻辑点**，长边 `round(320 * aspect)`：菜单/HUD/教程文字的物理大小与原来一致，只是可用方向变长。内部分辨率仍是 `短边 × --scale-hack`，所以像素预算随可见世界宽度线性增加（例如 2400×1080、4×：guest 711×320 点 → 内部 2844×1280，旧路径 1920×1280）。这是“多显示世界”的固有代价，不是回退；降低“内部分辨率”仍由现有设置控制。

## 安全区边界

渲染背景覆盖**整个** drawable，包括传感器挖孔所在区域；只有宿主绘制的控件被限制在 `safe_rect` 内。原因：来宾自身的 HUD 由原版代码按 `UIScreen.bounds` 布局，宿主无法在不改来宾的情况下单独移动它；而把图像缩进安全区等于程序自己加黑边，正是用户明确禁止的做法。安全区数值只来自系统报告，不用设备名推断。

## 回归与证据

- `tools/tests/DsDisplayFrameTest.rs`：用 `rustc --test` 编译 **同一份** `src/ds_display_frame.rs`（该模块无 crate 依赖），12 项覆盖宽/窄 FOV 恒等式、连续性、guest frame 取整、`fit_viewport` 吸附/居中/不越界、insets 解析与安全区不塌缩。
- `tools/tests/DisplayFrameGeometryTest.java`：`javac` + `java` 运行生产类，142 项检查，与 Rust 用例同源。
- `tools/project-guard/guard.py`（离线）与 `python -m unittest discover -s tools/project-guard`。
- 未验证：完整 Rust 编译/单测、APK 构建与真机呈现。本工作树的 `vendor/dynarmic`、`vendor/SDL`、`vendor/stb`、`vendor/openal-soft`、`vendor/libxml2` 子模块未检出且无网络，NDK 仅 29.x（`build.gradle` 固定 25.2.9519653）。因此本轮不宣称设备通过。

## 回退

`TOUCHHLE_DS_FULLFRAME=0`、启动器“全画幅：关闭”、或 `TOUCHHLE_DS_VIEWPORT_STRETCH=1`（旧的拉伸模式）都回到改动前的 3:2 呈现；原始 IPA、存档与已交付包不被读写或改写。

## 构建（可离线复现）

工具链：JDK 19、`E:/CodexProjects/DeadSpaceLegacy/work/android-sdk-fsr3`（NDK `25.2.9519653`、`cmake/3.31.6`、`platforms/android-35`）、Gradle 8.11.1、`aarch64-linux-android` rust target。`android/local.properties` 需写明 `sdk.dir` / `ndk.dir`，cargo-ndk 插件会读它（缺失时 `buildCargoNdkRelease` 直接失败）。

**两个构建前置条件**（否则 APK 能装不能跑）：

1. `android/app/src/main/assets/touchHLE_dylibs` 与 `touchHLE_fonts` 在 git 里是**占位文件**（内容是相对路径）。必须先用 `tools/materialize-android-assets.ps1` 或等价步骤换成真实目录，否则首个 IPA 加载就会在 `touchHLE_dylibs/libsqlite3.dylib` 上 panic（本轮实测：`Panic at src/fs.rs:444`）。
2. Windows 上 clang 需要可写的 `TMP`/`TEMP`；沙箱默认临时目录会让 `ring` 的 C 编译报 `unable to make temporary file: Permission denied`。

`vendor/boost` 是指向 `work/android-r53-vm-20261202/vendor/boost` 的 junction，不并入 vendor 提交。

## 实机验收（2026-12-08/09，serial dc6ffe9）

设备：Xiaomi 2405CRPFDC（`dizi`），Android 14/API 34，Adreno 610，物理 1200x1920、density 280、无挖孔上报、圆角半径 38、90 Hz。隔离包 `org.touchhle.android.somjs.r7trial`（交付候选，无原游戏）与 `...r7full`（仅验证，内含原版 1.3.34 IPA）。

实测日志（`touchHLE_log.txt`）与 startup report：

```
[DSfullframe] auto: drawable=1920x1200 px guest=320x512 points (portrait) display_aspect=1.6000 guest_aspect=1.6000 base=1.500 safe=1920x1200+0+0 mode=wide (original projection already keeps the vertical field of view)
[DSviewport] drawable=1920x1200 guest_frame=1536x960 viewport=1920x1200+0+0 rotation=LandscapeLeft fullframe=true application_bars=no
[DSpresent] branch frame=5400 gpu_copy=false fsr3_ahb=None renderbuffer=1 size=960x1536
report: width=960 height=1536 (EAGL renderbuffer) display.viewport=1920x1200+0+0
```

结论：来宾画布 **1536x960（=320x512 点 × scale 3，aspect 1.6）**，与 SDL drawable 同比例，present 只做 1.25× 等比放大，**左右上下一律无黑边**；`application_bars=no`。宽画幅按设计**未安装任何来宾断点**（`original projection kept (no guest code patched)`）。

回退 A/B（prefs `fullframe=false`）：

```
[DSviewport] drawable=1920x1200 guest_frame=1440x960 viewport=1800x1200+60+0 rotation=LandscapeLeft fullframe=false application_bars=yes
[DSpresent] ... size=960x1440
report: width=960 height=1440 display.viewport=1800x1200+60+0 fullframe=false
```

即回到原始 3:2 画布 1440x960、左右各 60px 黑边。**来宾画布确实随设置变化**（960x1536 ↔ 960x1440），不是“只改宿主几何”。

运行中改变显示形状（`wm size 1920x1440`，4:3）：

```
[DSviewport] drawable=1920x1440 guest_frame=1536x960 viewport=1920x1200+0+120 rotation=LandscapeLeft application_bars=yes
```

宿主几何**即时重算**为等比适配（上下各 120px），无拉伸/裁切；`wm size reset` 后立刻恢复 `viewport=1920x1200+0+0 application_bars=no`，**没有永久黑边**。但来宾画布仍是 1536x960——原版不会在窗口尺寸变化时重跑布局，`Window::rotate_device` 也只设置 SDL 方向提示，不回调 UIKit 旋转。因此**运行中画幅变化只能等比适配（有边），不能跟随重排**；两端横屏方向比例相同，正常翻身仍是全画幅。这是明确待修边界（需来宾重排，属于后续工作），不是纯缩放错误。

画面证据：难度选择页与走廊实玩（教程提示“按住角色并滑动…”、绿色触控箭头、RIG 生命条）在 1920x1200 上满幅显示，人物与圆形 HUD 无变形；三帧边缘检测 `persistent_strip_px` 全 0（`no_persistent_black_strip`）。安全区在该机 insets 全 0，控件未被缩放/偏移；安全区机制另由 12+142 项单测覆盖。

未做：物理翻转确认（应用要求用户点确认按钮）、挖孔/折叠真机安全区、FPS 长期表现。

