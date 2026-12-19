# Android R8.5.1 手柄与摇杆

适用版本为 DATA 和 HD 的 b13，内置游戏 1.3.34。两包使用同一应用 ID。换包前请保留自己的存档备份。

## 怎么设置

在启动器左栏向上滑到「06 手柄与摇杆」。右边单独滚动，底栏提供「撤销更改」「恢复默认」「保存」。改完点保存，下次启动游戏生效。切回「02 显示与光影」即可开始游戏。

「测试按键和摇杆」显示 Android 收到的按键、扳机、双摇杆和方向帽。检查 RT 从松开到按到底是否完整变化，再单独按 RB。若 RT 只有按键事件，留意测试页的按键名。测试页显示系统上报的信号，游戏内还要检查举枪、切换模式和实际扣弹。

## 默认操作

| 位置 | 按键 | 动作 |
| --- | --- | --- |
| 游戏主菜单 | 十字键或左摇杆 | 移动选中框，A 确认，B 返回 |
| 局内 | 左摇杆 / 右摇杆 | 移动 / 视角 |
| 局内 | 按住 LT | 瞄准，松开收枪。可改成按一次切换 |
| 瞄准中 | RT | 按当前武器模式射击 |
| 瞄准中 | RB | 切换主副模式，切换动作结束后按 RT 开火 |
| 局内 | A / B / X / Y | 交互或挣脱 / 念力 / 装弹 / 静滞 |
| 局内 | LB / L3 / R3 | 近战或踩踏 / 快速转身 / 定位器 |
| 局内 | Start | 暂停或继续 |
| 局内 | 十字键 ↑ → ↓ ← | 等离子切割器、切割锯、线性枪、岩石取芯器 |
| 局内 | 十字键任一方向长按 0.45 秒 | 大脉冲，需要已取得该武器 |

十字键在局内不参与行走。Android 不提供光标模式。未适配的对话框可用屏幕操作。菜单跳过购买和删除等按钮。

旧版曾把 Start 分配给光标模式、把 Select / Back 分配给暂停。升级时只迁移完整的旧默认配置，改为 Start 暂停，并保留用户自定义按键。启动器不再显示或编辑光标模式槽位。

## 模式与旧设置

- 射击方式可切到 b12 的分键方案，默认按键为 RB 主射、RT 副射。游戏会先切到对应模式，再射击。
- 如果 b12 已把主射键改到其他按键，首次升级保留自定义键与原分键操作。想用 RT 统一开火，选切换模式方案后保存即可。
- 可以改绑十个动作。选择占用中的按键会交换，旧版已占用 L3 或 R3 的布局会给新增动作分配剩余按键。
- 视角灵敏度默认 100%，可选 5% 至 500%。左右摇杆死区分别默认 10% 和 14%，可在 0% 至 50% 内调节。支持单独反转视角 X 和 Y。

## 复测

1. 横屏分别打开 01 至 04，确认只显示对应页面。左栏能上滑到 06。右栏可滚动至最后一项，底部按钮可按。两种语言均检查。
2. 在 06 记录初值，改一项并撤销。再修改后保存，退出重开核对并还原。
3. 进入游戏主菜单，检查十字键、左杆、A、B 在档案、模式与难度页的选中框及动作。进可行走场景后松开左杆，单按十字键检查无位移。
4. 使用有弹药的小切，按住 LT 后短按和长按 RT，核扣弹与停止。单按 RB 只切换，确认枪口方向变化，再按 RT。切回分键方式复测。
5. 横移中射击，松开 LT，打开光标、断连或切到后台。检查没有残留移动、举枪或连射。记录型号、连接模式和触发顺序。

离线单测和打包检查只能验证输入转换、状态机、模拟菜单控件及内置映像的符号和入口。实体手柄从蓝牙到游戏的完整路径仍需逐机复测。

## 开发候选 · 走动时误举枪

R8.5.1 b13 的测试页显示原始轴值。部分手柄声明的扳机或备用轴范围为 −1 到 1，静止时上报 0。b13 把该值换算为约 50%，进入游戏后超过按下阈值。可能出现只走路就举枪，随后 RT 无法触发下一枪，松开 LT 也无法收枪。这个输入序列已在离线回放中复现，报告者的设备型号和轴值仍待确认。

候选的 06 页与游戏共用换算，分别识别 LT、RT 及其备用轴的静止位置。切后台或失焦会取消按键状态。若玩家对象暂时不可用，最多等待 3 秒，重新确认角色和武器后才结束原有射击。只用触屏举枪时，移动左摇杆不会接管瞄准。主动按 LT 可以接管，避免重复触发射击。

### 回归方法

- 在 06 的测试窗口只推左杆，观察 LT 和 RT 保持在零附近。单按 LT、RT，再同时按住并分别松开。检查数字按键型与模拟型扳机。
- 进入可操作场景，选有弹药的等离子切割器，默认按住 LT。前进和横移各试一次，按 RT 扣弹，松 RT 停火，松 LT 收枪。重复三次，检查弹药变化。切换瞄准模式时第二次按 LT 应收枪。
- 举枪开火中切后台，松开按键再返回。检查没有残留射击，重新按 LT、RT 可用。再测仅用触屏举枪，走动不应主动收枪。
- 离线测试用 JDK 11 或更高版本，把下列命令中的输出路径换成独立临时目录。测试桩只用于桌面 JVM。

```text
javac -d <out> tools/tests/gamepad-stubs/android/view/InputDevice.java tools/tests/gamepad-stubs/android/view/MotionEvent.java tools/tests/GamepadTriggersTest.java android/app/src/main/java/org/touchhle/android/GamepadTriggers.java
java -cp <out> org.touchhle.android.GamepadTriggersTest
```

### b14 私测 · 报告问题

1. 出现异常后退出游戏，回到启动器。先不要再点开始游戏，新一局会覆盖本局记录。尽量保持手柄连接。日常反馈无需打开详细调试日志。
2. 在「06 手柄与摇杆」或「04 详细设置 → 诊断」点「导出游戏日志 (.txt)」。选择「保存 TXT」，用系统文件选择器保存到下载目录。也可以取消。
3. 确认文件内容后，点「分享文件」或在文件管理器里发送这一个 TXT。请同时注明手柄型号、连接方式、按键顺序，尤其是走路前有没有按过 LT 和 RT。

**For testers**

After the issue, return to the launcher **before starting another game**. Keep your controller connected if possible. Open **06 Gamepad & sticks → Export game log (.txt) → Save TXT**. Choose Downloads, then use **Share file** or send the saved TXT from your file manager. Please include the controller model, connection type and what you pressed just before the problem. Did you use LT or RT before moving?

#### 诊断范围

- 游戏中记录 SDL 扳机跨阈值、按键映射、轮询补松开、失焦复位、举枪请求、原生瞄准和收枪处理。与已有的移动、射击派发和弹量记录一起核查。事件值为经过 SDL 处理的值，不能替代 Android 原始轴样本。t_ms 从本进程手柄计时器首次调用起算。
- 导出时单独标记当前安装版本、机型、Android 版本、已保存设置、当前连接的手柄 VID/PID 和扳机范围。切换资料位置、修改设置或重新连接后，以上信息可能与游戏发生问题时不同。
- 只读当前资料根的 touchHLE_log.txt。取开头 128 KiB 和末尾 2 MiB，较小日志只读一次。按标签筛选，手柄事件保留最近 512 条，常规运行事件保留最近 96 条，另留启动摘要及匹配的异常位置。系统日志、原始崩溃转储、存档和截图均不打包。若系统终止进程且应用没记下异常，文件可能没有崩溃原因。
- 离线复检时，先对照冷连接首次走路，再测按过扳机、全部松开后只推左杆。双报且备用轴静止值为 0 的测试输入中，SDL 会过滤首次无变化的中位值。b13 的复现发生在第二条路径，真实手柄仍需核实。

```text
javac -d <out> tools/tests/DiagnosticLogTest.java android/app/src/main/java/org/touchhle/android/DiagnosticLog.java
java -cp <out> org.touchhle.android.DiagnosticLogTest
```

### R8.5.3 XInput Ultra · b16

- Grabbing an object or switching weapons ends an active controller shot once. Check both holding RT and releasing it during the transition. The next shot requires a new press.
- 抓取物体或切换武器时，手柄触发的持续射击应停止。分别测试持续扣住 RT 和切换时松开 RT。回到武器后要重新按下才会开火。

With the default controls, press B to use kinesis on a visible target. While holding an object, hold LT and press RT once to throw. A held trigger must not send another throw or fire when the object leaves your hands. On the alternate fire layout, B remains available for the original held-object action.

默认布局下，面对可用目标按 B 抓取。持物时按住 LT，再按一次 RT 投掷。持续扣住 RT 不应在投出后自动开枪。另一种射击布局仍可按 B 触发原有的持物动作。

- Only synthetic camera gestures use cancellation on release, recenter and focus loss. Normal touchscreen, menu and fire taps keep their existing end events. Test short flicks, slow tracking and maximum gain while holding LT with RT untouched.
- An input log entry containing `kinesis dispatched=true` records a call to the original action handler. Check the result in the game separately. `next_state` is an immediate sample and may precede animation or a state change.
- If input appears frozen, check the touchscreen during the same interval. Export the TXT before the next Play and note the scene, controller model and whether sound or animation continued.

### Log retention

Starting with this build, launching the runtime rotates the previous
`touchHLE_log.txt` to `touchHLE_log.1.txt`. Older runs move up through
`touchHLE_log.19.txt`, so the current run plus the nineteen most recent runs
remain in the same game data folder. `touchHLE_log.20.txt` is discarded when a
new run is started. The launcher export still describes the current run only,
so export a TXT before launching again when reporting an issue.
