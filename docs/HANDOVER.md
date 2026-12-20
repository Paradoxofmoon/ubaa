# UBAA 开发交接文档（Paradoxofmoon/ubaa）

> 最后更新：2026-12-21 01:05（Asia/Shanghai）
> 维护约定（**分工**）：**AI 维护** = §1–§9（项目/环境/已实现功能/开发内容/代码地图/待办中的 AI 侧项/测试/踩坑/更新记录）：每次开发、修复、发布后更新顶部日期、相关小节与「更新记录」，与代码改动同一次 commit 提交。**用户自维护** = 文末「§10 用户自维护区」（真机走查结论、真实账号实测、扫码签到 Phase 0 等 AI 做不了或需本人操作的事）：**由用户手写，AI 不修改该节、不代写、不跟踪**。交接时先读本文，再看 `README.md` 与 `git log`。

---

## 1. 项目速览

| 项 | 内容 |
|---|---|
| 仓库 | `https://github.com/Paradoxofmoon/ubaa`（本地 `D:\deepseek\ubaa`，分支 `main`） |
| 来源 | [BUAASubnet/UBAA](https://github.com/BUAASubnet/UBAA) 的衍生维护分支（MIT）；上游基线为 `1f4b8f8`（1.8.0）。本分支之后不再跟随上游（上游后续演进为 Rust Core 重写，本仓库保持 KMP 架构） |
| 技术栈 | Kotlin Multiplatform + Compose Multiplatform；Kotlin 2.3.20 / AGP 9.1.0 / Gradle 9.4.1 wrapper / JDK 21 / Ktor 3.4.1；图标用 Material Rounded + Tabler 双风格（设置里可切） |
| 模块 | `shared`（业务/API/会话/存储）、`composeApp`（全部 UI 与 ViewModel）、`androidApp`（Android 壳 + 桌面小组件）、`iosApp`、`buildSrc` |
| 平台目标 | Android、iOS、JVM 桌面、JS、WasmJS（CI 全量编译验证；实际发布只有 Android + iOS） |
| 版本 | `1.10.0`（versionCode 32），tag `v1.10.0` 指向 `0782c17`；包名 `cn.edu.ubaa` |
| 当前 HEAD | `598307e`（2026-12-20 `refactor(pay-ui)`） |
| 连接模式 | `DIRECT`（直连校内系统，默认）与 `WEBVPN`（北航 WebVPN 网关）；旧的服务端中转模式已移除，**不经过任何第三方服务器** |
| 用户 | 北航在读学生（手机华为 ELS-AN00 / `UQG0220813003542`，`adb` 序列号同名） |

**协作偏好（用户明确）**：中文交流、直接执行、不喜欢被阻塞等待；出 APK 优先本地 `gradlew` 构建再装手机；批准策略 never（不要请求提权）；真机验证优先；发现产品问题希望主动修。

---

## 2. 本机环境与常用命令

### 2.1 路径

| 用途 | 路径 |
|---|---|
| 仓库 | `D:\deepseek\ubaa` |
| adb | `D:\platform-tools-latest-windows\platform-tools\adb.exe` |
| 产出 APK（仓库外备份） | `D:\deepseek\UBAA-Android-v1.10.0-<日期>-<标签>.apk` |
| 临时文件 / 日志 / 脚本 | `D:\deepseek\tmp\` |
| 扫码签到逆向资料 | `C:\Users\LX\Desktop\UBAA-扫码签到-交接包.md`、`C:\Users\LX\Desktop\ICLASS_逆向报告.md` |
| 历史抓包（cgyy 等，**勿提交**） | `D:\deepseek\ubaa-capture\` |
| 签名等本地配置 | `local.properties`（被 gitignore；含 `sdk.dir`、`SIGNING_KEY` 等；可选 `testuser`/`testpasswd` 供真实集成测试） |

### 2.2 构建 / 测试 / 格式化

```powershell
cd D:\deepseek\ubaa
.\gradlew.bat :shared:jvmTest :composeApp:jvmTest --offline --console=plain   # 全量单测（本机推荐 --offline）
.\gradlew.bat :androidApp:assembleRelease --offline --console=plain           # 发布 APK → androidApp\build\outputs\apk\release\androidApp-release.apk
.\gradlew.bat spotlessApply --offline --console=plain                        # 提交前格式化（CI 会再跑 Auto Format）
```

注意：

- 本机 `:composeApp:compileKotlinJs/WasmJs --offline` 缺 JS klibs 会失败，跨端编译交给 CI（push 后 `Test Compilation` 工作流）。
- Gradle 并行构建偶发 Kotlin 增量编译 daemon 错误（`lookups.tab already registered`），串行重跑即可。
- 文件编辑偶发 `ReplaceFileW EIO (Win32 32)`（被 Gradle daemon/杀软短暂占用），等 2 秒重试同一次编辑即可。
- Windows PowerShell 里 `$pid`/`$i:` 等是保留变量或驱动语法；写脚本注意。`adb shell 'grep "a b"'` 双引号会被吃掉，用 `ps -A -o PID,ARGS | grep logcat` 这种简单模式。

### 2.3 安装到手机（真机迭代）

```powershell
$adb='D:\platform-tools-latest-windows\platform-tools\adb.exe'
& $adb devices -l
& $adb shell 'df -h /data | tail -1'          # 存储常满！
& $adb shell 'pm trim-caches 12G'              # 装不上 "not enough space" 时先清缓存
& $adb install -r 'D:\deepseek\UBAA-Android-v1.10.0-xxxx.apk'
& $adb shell dumpsys package cn.edu.ubaa | Select-String 'lastUpdateTime=|versionName='
```

真机踩坑：

- **存储常满**：内部存储多次只剩 90–438 MB，安装报 `Requested internal only, but not enough space`；每次先 `pm trim-caches 12G` 再装，并提醒用户清相册/微信缓存。
- **USB 模式**：手机被切到「华为手机助手」模式时 `adb devices` 为空（电脑只看到 MTP + 虚拟光驱），需手机通知栏把 USB 连接方式改为「传输文件」并保持「USB 调试」开启、解锁授权。
- 截图：`adb shell screencap -p /sdcard/x.png` + `adb pull`（`adb exec-out ... > file` 在 PowerShell 会坏 PNG）。
- UI 自动化探查：`adb shell uiautomator dump /sdcard/ui.xml`（Compose 文本节点可见）。
- 应用内调试日志：`platformLog(tag, msg)` 仅在 `LogConfig.enabled`（debug 包或临时打开）时输出；诊断时可临时把 `androidApp/.../MainActivity.kt` 的 `LogConfig.enabled = isDebuggable` 改成 `true`、加 `platformLog` 后出诊断包，**排查完必须还原**。手机端 logcat 抓取：`adb shell 'nohup logcat -f /sdcard/ubaa_pay.log -r 2048 -n 2 -v time -s PAY:V CR:V CCPA<Y>:V ... &'`，`adb pull` 下来看。注意标签是 `CCPAY` 不是 `CCPA`。
- 小米/华为等系统「聊天软件」类广告/通知与调试无关，日志注意过滤 `ActivityTaskManager`。

### 2.4 Git 推送与 CI（本机特有，务必照做）

- `github.com` 在本机 DNS 被污染、前端 IP 漂移且间歇超时；`gh` CLI（`api.github.com`）通常可用。
- 推送流程：
  1. 启动代理（后台）：`node D:\deepseek\tmp\gh-connect-proxy2.mjs`（监听 `127.0.0.1:8899`，内部 `GITHUB_IP` 常量指向可用前端 IP；用 `node D:\deepseek\tmp\probe-gh-ips.mjs` 探测，找返回 `200` 的 IP，改常量重启）。
  2. `git -c http.proxy=http://127.0.0.1:8899 -c http.postBuffer=524288000 -c credential.helper= -c credential.https://github.com.helper='!gh auth git-credential' push origin main`
  3. 推完用 `gh run list -R Paradoxofmoon/ubaa -L 12 --json name,status,conclusion,headSha` 看 3 个 workflow 是否绿。
- 若 push 被拒（远端多了 `chore: auto-format Kotlin code` 提交）：`git fetch origin && git rebase origin/main` 后再 push。当前 Auto Format 工作流有时会在 push 后自动补格式提交（内容与本地 spotless 等价时通常不产生）。
- workflow：`test.yml`（Android assembleDebug / Desktop / Web JS / Web Wasm / iOS arm64 / Windows 编译 + `shared:jvmTest`）、`android-build.yml`、`format.yml`（Auto Format）、`release.yml`（打 tag 发布 APK）。
- 推送前务必：`spotlessApply` + 两个模块 `jvmTest`；`composeApp` 的全量 `commonTest` 有 344 个用例、`shared` 216 个（含 9 个被环境变量 gate 的真实集成测试）。

---

## 3. 功能清单与状态（截至 2026-12-20）

> 状态：✅ 已实现且真机验证 / 🟡 已实现待真机确认 / 🧪 仅单测 / ⏳ 未完成

| 领域 | 功能 | 状态 | 说明 |
|---|---|---|---|
| 首页 | 待办/课程/余额提醒横幅/快捷入口/小组件 | ✅ | 余额提醒阈值在校园卡页设置；首页待办可签到/打卡跳转 |
| 课表 | 课表查询、本地缓存（先展示后核对）、切学期/切周、课程详情 | ✅ | 竞态与缓存由 `ScheduleViewModel` 代际隔离 |
| 考试/成绩 | 考试安排（刷新保留用户所选非默认学期）、成绩查询 | ✅ | `Loadable<T>` + 学期选择 |
| 博雅 | 课程列表/详情/选课/我的课程/统计/考勤 | ✅ | 原生化，BYKC 考勤（签到/签退） |
| 希冀作业 | 作业列表/详情/附件 | ✅ | SPOC/Judge 解析器独立；5 个旧用例已修（时间炸弹+缓存重置） |
| 评教 | 自动评教 | ✅ | 失败不再伪装为空成功（`f720dce`） |
| 图书馆 | 楼馆列表/座位预约/我的预约 | ✅ | 迁移 `Loadable`，过期回调竞态已修 |
| 空教室 | 查询 | ✅ | 迁移 `Loadable` |
| 场馆预约 | 原生预约流程（日期/时段/同伴/验证码/订单） | ✅ | 走 `LocalCgyyApi` 直连；支付走 cc-pay（见 §4.1）；无收银台时退回「航财通·校园付」扫码弹窗（`SportPayDialog`） |
| 抢场 | 预选/智能抢场/失败降级/同伴/验证码点选/成功自动跳支付 | ✅ | 状态定义与纯逻辑独立、单测覆盖 |
| 校车 | 班次/余票/车票详情/验证码/下单/支付 | ✅ | 智慧校车；支付走 cc-pay |
| 校园卡 | 余额/流水/充值/余额提醒阈值 | ✅ | 充值走 cc-pay（见 §4.1、§4.2） |
| 校园网 | 流量查询 + 充值合并一页（zfw） | ✅ | 计费流量按表头解析；走 cc-pay 收银台 |
| 电费 | 电表树/查询/购电/未完成订单继续支付/删除订单 | ✅ | 走 cc-pay 收银台；`http(80)` 直连 |
| 阳光打卡 | 打卡列表/新增 | ✅ | |
| 研讨室 | 预约（原生 + 网页兜底）、我的预约、门锁密码、入场验票码 | ✅ | 网页路径保留 `CgyyWebViewReserveScreen` |
| 校园卡读取器（NFC） | 只读 M1/CPU 卡摘要 + 本地「刷卡签到」记录 | ✅ | 只读、不写卡、不模拟卡；不涉及支付 |
| 考勤查询（iClass） | 学期 → 课程 → 每次课签到明细 | 🟡 | 2026-12-18 新增，见 §4.3；学期/课程接口真实账号已通，明细接口待用户确认 |
| 课程签到（旧） | 今日课程列表 + 旧 `performSignin` | ⚠️ 挂起 | 学校已停用直接签到协议；旧入口页面仍保留但「签到」按钮不可用；扫码签到见 §4.4 |
| 扫码签到 | 解析二维码 → 提交签到 | ⏳ Phase 0 完成，Phase 1 未写 | 见 §4.4，合规红线：不伪造 `signId`、不代签 |
| 外观/设置 | 深浅色跟随系统、双图标风格、连接模式、清除缓存、检查更新/公告（需自建 `API_ENDPOINT`，默认关） | ✅ | |

---

## 4. 近期开发内容（按主题，含关键 commit）

### 4.1 支付体系（cc-pay 收银台）

**背景**：校园卡/校园网/电费/校车/场馆的支付都走 cc-pay 收银台：App 用隐藏 1dp `SchemeTriggerWebView` 加载 `cashier.cc-pay.cn/cashier?id=<tx>` 并注入 JS 自动点「微信/支付宝」，由收银台页 JS 触发 `weixin://wap/pay?...` / `alipays://...` scheme，Android 原生 `shouldOverrideUrlLoading` 拦截后 `launchScheme` 拉起支付 App。核心约束：

- `setSupportMultipleWindows(false)`（曾开启导致问题，`76ea1ab` 回退）；
- 唤起 scheme 用 `ACTION_VIEW|NEW_TASK`，不 `setPackage`、不带 `CLEAR_TOP`（`269a944`）；
- 1.2s 未失焦 → 带包名重试；2.4s → `onSchemeLaunchStalled`；自动重载同一收银台最多 2 次；
- 「再试一次」只能重放已捕获的 scheme（同一 prepay_id / 同一订单），不能重新加载收银台或重新下单；
- 支付会话：`ensureCcpaySession()`（CAS→pass→mall→cashier 探活 + 地址探测），cookie 存 `LocalCookieStore`；收银台地址必须 `extractCashierUrl()` 解析（`pass.cc-pay.cn/login?backUrl=<cashier>` → 真正的 cashier URL）。

**关键修复（2026-12-18 / 12-19）**

1. **`fix(pay): 收银台 WebView 注入 .cc-pay.cn 域 cookie`（`a21b403`）**——「校园支付需要重新登录 / 一直跳 pass 登录页」的根因：
   - 现象：Ktor 侧会话正常（`cashier.cc-pay.cn/api/address`、`pass` 余额全 200），但隐藏 WebView 加载收银台总被 302 到 `pass.cc-pay.cn/login`。
   - 真机日志：`stored` 里有两个 `connect.sid`——WebView 的 `CookieManager` 跨会话残留了旧的 `.cc-pay.cn` 域 `connect.sid`，与新注入的 host-only `connect.sid` 同名同发，服务端读到旧的即判未登录。
   - 修复：新增 `buildCcpayWebViewDomainCookies()`，注入时额外以 `name=value; Domain=.cc-pay.cn; Path=/` 写入，覆盖旧值；host-only 注入保留。`SchemeTriggerWebView` 传 `domainCookies`。
   - 真机验证（2026-12-19 14:07 日志 + 用户确认）：页面直接进 `cashier.cc-pay.cn/cashier`，`auto-clicked 1 for 微信` → `weixin://wap/pay?...` → 支付成功。
   - 诊断技巧：`buildCcpayCookieHeader`/`InAppWebView.applyCookies` 曾临时打印 cookie 名与 `getCookie(url)` 名字（不打印值），**已移除**；需要再查时可按 §2.3 临时加回。
2. **`fix(pay): 支付唤起状态机边界与 WebView 生命周期修复`（`8a9088c`）+ `17e8115`**：`PayLaunchState` + `rememberPayLaunch(cashierUrl, channel)` 管理 三态（正在拉起/已唤起/未成功）与「再试一次」；修复新订单 `attemptLaunched` 未随 `cashierUrl` 重置、渠道记忆丢失（支付宝单显示成微信）。
3. **`refactor(pay-ui): 统一六处支付入口`（`598307e`，2026-12-20）**——用户要求「校园卡/校园网风格统一，点击支付后弹出支付方式」：
   - 共享组件（`composeApp/.../ui/common/components/PayLaunchFeedback.kt`）：`PayChannelDialog`（统一「选择支付方式」弹窗：说明 + 等宽「微信支付」「支付宝支付」+「取消」）、`PayLoginRequiredDialog`（统一「校园支付需要重新登录」：打开微信小程序 / 稍后重试，`onDismiss` 清状态）、`PayNoticeBar`（统一底部悬浮提示条，`Surface` + `InlineNotice`）。
   - 六处入口统一为「点支付 → 下单/解析收银台 → 弹窗选微信/支付宝 → 拉起」：
     - 校园卡：删掉内联支付方式列表，按钮改「立即充值」；`beginRecharge(amount)` 去掉从未参与请求的 `payWayId`；`CardUiState` 新增 `payChannelPending`、`choosePayChannel`、`dismissPayChannel`。
     - 电费：「确认支付」与「未完成订单→继续支付」都先解析收银台再弹窗；删 `PayWaySelector`/`ElectricityPayWay`；`submitPay()/continuePendingPay()` 去参数；`ensurePaySession` 可注入（测试用）。
     - 校园网：改用共享弹窗/提示条/登录失效弹窗；新增 `ccpayReady` 门控（预热完成才渲染收银台 WebView）。
     - 校车：删私有 `PayChannelDialog` 副本；验证码弹窗按钮「去支付」→「提交订单」。
     - 场馆预约/抢场：删 `SportPayChannelDialog`，改用共享弹窗；补 `PayLoginRequiredDialog`。
   - 修掉「弹窗期间/取消后残留『正在拉起微信…』」：6 页统一以 `payReady`（收银台就绪 + 已选渠道 + cc-pay 就绪）为 `rememberPayLaunch` key；进入弹窗 `pay.reset()`；取消/关闭/登录失效弹窗关闭都成对 `pay.reset()` + 清 pending。
   - 测试：`CardViewModelTest` 5 例（新）、`ElectricityViewModelTest` +2、`CampusNetViewModelTest` +1。
   - 状态：**2026-12-20 22:43 已装到用户手机，待用户走查反馈**。已知审计遗留（P2，可后续做）：Card 取消后旧订单未关闭可能挡新单（未给「继续支付」入口）；`CardApi.getRechargePayWays` 已无 UI 调用（保留 API）；`SportPayDialog`（航财通扫码兜底）文案未统一；校园网充值区的「退出登录」位置偏下。
4. 其他支付修复：`1632f00` 校园卡收银台地址未解析停在登录页；`3a4efb7` 校园卡 `window.open` 无承载 + 拉起失败自动重拉；`5407ec0` 6 个支付页统一唤起反馈；`f7a5e0b`/`1250f10` 落登录页提示 + 微信小程序引导；电费网关 302/URL 解码等（`9038596`/`35e228d`/`34db619`/`3ada5a5`）。

### 4.2 校园卡 / 校园网

- 校园网查询与充值合并为一页（`93e2d85`），共用深澜（zfw）登录态；流量解析按表头防空列（`c796be8`）+ HTML 固件测试（`d6727dc`）。
- 校园卡充值流程见 §4.1；`LocalCardApi.beginRecharge` 内部：`ensureCcpaySession` → 按 code 找充值项 → 实名信息（学号/姓名，不落日志）→ `createTransaction` → `extractCashierUrl`。**订单创建与渠道无关**（旧 `payWayId` 本来就没进请求）。
- 校园网 `submitPay` 成功后后台 `ensureCcpaySession`（`withTimeout(15_000)`），`ccpayReady=true` 才渲染收银台。

### 4.3 考勤查询（iClass，2026-12-18 新增，`81440b8`）

- 入口：普通功能 →「考勤查询」（`AppScreen.ATTENDANCE`）；`AttendanceScreen` / `AttendanceViewModel` / `AttendanceFormat`。
- 交互：顶部学期下拉（默认 `yearStatus=="1"` 的当前学期）→ 课程卡片列表 → 点开某门课（同时只展开一门）加载该课每次课明细；明细按日期/时间倒序，状态：已签到（`signStatus=1`）、未签到（`signStatus=0` 且课程结束时间已过）、待签到（`signStatus=0` 且未结束；**未来课程不会误报未签到**）、未知（其他状态值）；汇总计数在明细顶部。
- 接口（iClass **8347 App 接口**，复用签到模块的 iClass 业务会话 `sessionId`）：
  - 学期：`GET https://iclass.buaa.edu.cn:8347/app/course/get_base_school_year.action?userId=<uid>&type=2`（header `sessionId`）→ `result[]`：`code/name/yearStatus(1=当前)/beginDate/endDate`
  - 课程：`GET .../app/choosecourse/get_myall_course.action?user_type=1&id=<uid>&xq_code=<termCode>`（header `sessionId`）→ `result[]`：`course_id/course_name/teacher_name`（`STATUS=2` 表示空数据；按 `courseId` 去重）
  - 明细：`GET .../app/my/get_my_course_sign_detail.action?id=<uid>&courseId=<courseId>&sessionId=<sid>`（header + query 都带 `sessionId`）→ `result[]`：`courseSchedId/teachTime/classBeginTime/classEndTime/signStatus`
  - 协议来源：桌面逆向报告 + 开源实现交叉核对（Yiki21/iclass_buaa_tui、fontlos/buaa-api）。字段解析做了 snake/camel/数字字符串容错；日期时间归一化 `yyyy-MM-dd` / `HH:mm`。
- 实现：`SigninApiBackend` 新增 `getAttendanceTerms()/getAttendanceCourses(termCode)/getAttendanceDetail(courseId)`；`LocalSigninApiBackend` 复用 `currentSession` 与失败语义（未登录→`unauthenticated`；HTTP/解析/业务失败→作废会话重登一次重试；`STATUS=2` 空成功；取消透传）；解析在 `AttendanceSupport.kt`。
- 真机状态：**2026-12-19 12:02 日志**显示 `get_base_school_year.action` 200（2 个学期，当前 2026 秋）与 `get_myall_course.action` 200（8 门课），即学期/课程接口已用真实账号打通；**明细接口 `get_my_course_sign_detail.action` 尚未在日志里确认**（用户当天未展开课程或没反馈）。若明细报错：优先检查 `sessionId` 是否必须走 query（当前两者都带）、`teachTime` 格式、`signStatus` 取值。
- 测试：`LocalAttendanceApiBackendTest` 6 例、`AttendanceViewModelTest` 7 例、`AttendanceFormatTest` 11 例。

### 4.4 扫码签到（iClass）——Phase 0 已做，Phase 1 未开始

- **协议现状（2026-12 实测）**：老师端二维码格式已变为 `http://iclass.buaa.edu.cn:8081/app/course/stu_scan_sign.action?courseSchedId=<id>&timestamp=<ms>`（**没有 `signId`**，8081 端口、无 `/eschool`）。旧文档的 `signId` 形态已过时。
  - 未认证探测：8081 该 URL → `{"STATUS":"1","ERRCODE":"100","ERRMSG":"!appMsg.qxktSign!"}`；8346 `/eschool/app/course/stu_scan_sign.action?courseSchedId=...&timestamp=...&id=1` → `{"STATUS":"1","ERRCODE":"100","ERRMSG":"用户不存在!"}`（说明 8346 路径接受 `courseSchedId+timestamp` 并校验 `id`）。
  - 8347 App 接口「今日课程」：`GET /app/course/get_stu_course_sched.action?id=<uid>&dateStr=<yyyyMMdd>`（header `sessionId`）→ 字段 `id`（= `courseSchedId`）、`courseId`、`courseName`、`teacherName`、`classBeginTime`、`classEndTime`、`signStatus`（0 未签/1 已签）。`LocalSigninApi.getTodayClasses()` 已按此实现且失败可见（`b9ec7c0`）。
- **现有代码**：
  - `shared/.../api/local/LocalSigninApi.kt`：`getTodayClasses()`（真实可用）、旧 `performSignin(courseId)`（旧协议，已失效；`SigninScreen` 的签到按钮目前仍调它，**不要把它当作可用的签到路径**）。
  - `shared/src/commonMain/.../api/feature/SigninApi.kt` + DTO `model/dto/Signin.kt`（含考勤 DTO）。
  - Phase 0 真实集成测试：`shared/src/jvmTest/kotlin/cn/edu/ubaa/api/LocalQrSigninRealIntegrationTest.kt`（gated：需 `local.properties` 里 `testuser`/`testpasswd`；环境变量 `UBAA_REAL_SIGNIN_TEST=true`、二维码文本/文件 `UBAA_REAL_QR_TEXT` 或 `UBAA_REAL_QR_FILE`；`buildSubmitUrl` 已支持 `signId` 或 `courseSchedId+timestamp`，拼 `https://iclass.buaa.edu.cn:8346/eschool/` 前缀 + `&id=<userId>`；单次 POST 不重试；日志会打码 `signId`/`timestamp`）。Phase 0 目前 **未跑过**：`local.properties` 没有凭据，且需要一张**未过期的真实教室二维码**。
- **Phase 1 待做**（按优先级）：
  1. `local.properties` 加 `testuser=`/`testpasswd=`，下次课上让用户拍/发一张老师现场二维码，跑 Phase 0 真实提交（只读探针 + 提交各一次；先确认 `get_my_course_sign_detail` 正常）。
  2. 若 `courseSchedId+timestamp` 直接 POST 也需签名/参数（参考：上游新协议提到 `taskid`/`nonce`/`signature`、`get_sign_secret.action`、`sessionId` 头；开源项目 `slvf/BUAA-iClassSignIn` 等直接用 `courseSchedId+timestamp` 的 8081 URL）→ 依据实测结果决定实现路径。
  3. UI：解析二维码文本/图片（`QrCode` 图标已有）→ 确认上课信息（课程名/时间，来自 `getTodayClasses` 的 `courseSchedId` 匹配）→ 单次提交、不重试、失败可见；入口可放主页待办「扫码签到」、`SigninScreen`、或 `ATTENDANCE` 页。
  4. 同步把旧 `performSignin` 从首页待办/`SigninScreen` 移除或替换为新流程。
- **「二维码识别能否代替微信环境」可行性评估（2026-12-21）**：
  - 二维码识别本身：**可行且已验证**——老师二维码就是一段纯 URL 文本；用 OpenCV 从用户拍的 12-18 教室照片解出 `…:8081/app/course/stu_scan_sign.action?courseSchedId=2547463&timestamp=…`。网页版扫码页也是浏览器 ZXing（`codeReader`），**不是企微原生扫码**；App 内用 CameraX+ZXing/ML Kit 或选图解码即可，与微信无关。
  - 「必须企业微信环境」的说法只针对官方 H5 的**部分入口/JS 方法**（`getwecom`、`getSignSecretDataWithCode`、`weixinConfig` 等在非企微环境是 `[native code]`/需 JS 桥），**不是签到提交接口本身**。证据：交接包 §5 第 8 条——在普通桌面浏览器（非企微）对 `#/ScanQRCodeView` 调 `gotoSignWithUrl`（用占位 `signId`）时请求确实发出并拿到响应（空体）→ 提交链路未被企微拦截，只是码是假的；网页提交就是「取二维码原文 → POST 同路径 + `id=<本人uid>`、空 body」。
  - 8346 实测：`POST /eschool/app/course/stu_scan_sign.action?courseSchedId=…&timestamp=…&id=1` → `{"STATUS":"1","ERRCODE":"100","ERRMSG":"用户不存在!"}` → 新格式被接受、`id` 被校验且返回结构化错误；换成本人 id + 有效码，业务上应走到校验码。
  - 旁证：上游 UBAA 新实现（Rust Core/CLI，非微信客户端）也能直接签到——新增 `get_sign_secret.action` + HMAC 签名（`taskid`/`nonce`/`signature`）+ `sessionId` 头；若学校升级到签名协议，可作 Plan B 参考（见 §4.4 待做 2）。
  - **结论**：二维码识别可行；「绕过 H5 + 原生识别 + 直接 POST」在证据上**不依赖微信/企微**、大概率可行，但**尚未用真码真账号跑通**（Phase 0 未跑，缺凭据 + 实时二维码）。在拿到 `STATUS=0` 前不能打包票。若 Phase 0 失败按响应分支：`用户未登录`/302 → 换 App 会话通道（8347 `sessionId` 头 / 8081）；空体/`ERRCODE` → 先换实时码（可能过期），再考虑 Plan B 签名；`!appMsg.qxktSign!` → 8081 需要 App token。仅影响「学生端扫码提交」；老师端生成二维码仍走老师自己的微信/企微。若将来服务端新增硬性企微校验，则只能退回 WebView + 企微 UA（目前无证据）。

### 4.5 NFC 校园卡读取器（只读）与本地签到

- `composeApp/.../ui/screens/nfc/`：`CampusCardReaderScreen`、`CampusCardModels`、Android `CampusCardReader.android.kt`（MifareUltralight? 实为 M1 扇区读 + CPU 卡号）、`MifareSummaryReader.kt`（纯函数解析 M1 摘要：排除扇区尾块/块 0、4K 卡用 `sectorToBlock`）、`hexByte` 纯 Kotlin 十六进制（避免 `String.format` 在 iOS/JS/Wasm 不可用）。
- 只读、不写卡、不模拟卡；「刷卡签到」只是本地记录（`2d5daeb`），不是学校考勤。
- 审查修复：`aa746b1`（尾块/4K 块号/互斥读/组合期状态）、`eba7301`（跨平台 hex）。

### 4.6 2026-12-18 大审查轮（团队 2 轮 + 复核）

改动集中在 `1632f00..c752730`（19 commits，118 files），要点：

- **导航/结构**：`MainAppScreen` 抽出 `MainRouteContent`（按业务域分组渲染）、`AppScreen` 枚举+标题+Tab 元数据一处维护、`ScreenDataHooks`（进入页面/刷新钩子）；导航测试 `AppScreenNavigationTest`。
- **状态容器**：`Loadable<T>`（`ui/common/state/Loadable.kt`：data/phase/error；刷新保留旧数据）迁移：成绩、图书馆、博雅、SPOC、希冀、评教、考试、签到、校车、空教室、阳光打卡、校园网等。
- **竞态/代际**：`ScheduleViewModel`、`Grade`、`LibBook`、`Judge/Spoc/Exam/Bykc/Ygdk/Classroom/Evaluation/Signin/Electricity`、考勤查询、`Exam` 刷新保留用户学期等；测试用 `delaySwallowingCancellation`（`StaleResponseTestSupport.kt`）模拟吞取消返回旧结果。
- **屏幕层**：41 个页面的错误态/重试/可访问性/格式化（`6c4c287`）；`BykcCourseDetailScreen` 重试回调；`ExamScreen` 行内通知；`BykcTextFormat`/`ExamTimelineFormat`/`ClassroomDateFormat`/`YgdkDisplayFormat` 等纯函数 + 测试。
- **共享/日志**：`LocalCookieStore` 会话存储加固；`LocalConnectionAuth` 校验容错；`DebugFileSink`/Ktor 日志受 `platformLogEnabled` 门禁；`RedactingHttpLogger` 脱敏（ZFW 学号/captcha、URL query、异常消息）；`DebugLogRedactionTest`、`LocalConnectionSessionValidationTest`、`DebugFileSinkTest`。
- **支付**：见 §4.1（`8a9088c`、`17e8115`）。
- **NFC**：见 §4.5。
- **评教**：`f720dce` 列表失败可见（不再伪装空成功）。

### 4.7 更早的功能/修复（187 行历史，按需查 `git log`）

- 课表本地缓存先展示后核对（`dc1acbb`）、自动重登 + 登录态同步（`c7855be`）、`uc` 会话激活跟随 302（`0782c17`）、课表在线加载本地化（1.8.0 上游）。
- 阳光打卡（`Ygdk`）、场馆/抢场（`Cgyy`/`SportGrab`）、图书馆（`LibBook`）、博雅（`Bykc`）、研讨室/门锁密码/入场验票码（`6dc376f`）。
- 校园网合并页、电费、校车、校园卡余额提醒（`44f64d9`）、桌面小组件（`b845c2a`）、图标双风格（`d1adc9b`）、功能宫格重设计（`7325ddc`）、检查更新/公告自建服务端开关、`API_ENDPOINT`。
- 同步修复：`fix(auth)` 自动重登瞬态重试（`9274bab`）、验证码墙（`2b26cd7`）、`fix(network)` 增量等（见 `git log`）。

---

## 5. 关键代码地图

| 主题 | 文件 |
|---|---|
| 应用壳 | `androidApp/src/main/java/cn/edu/ubaa/MainActivity.kt`（`LogConfig.enabled = isDebuggable`）；`androidApp/.../widget/`（桌面小组件） |
| 导航 | `composeApp/.../ui/navigation/{AppScreen,MainRouteContent,MainAppScreen,ScreenDataHooks}.kt` |
| 通用 UI | `ui/common/components/{UiKit,StateContainer,AppTopBar,BottomNavigation,Sidebar,PayLaunchState,PayLaunchFeedback,ReleaseNotesText,WebViewContainer}.kt`；`ui/common/state/Loadable.kt`；`ui/common/util/`（`formatMoney`、`rememberPayOpener`、`BackHandlerCompat` 等） |
| 支付（状态/反馈/弹窗/WebView） | `ui/common/components/{PayLaunchState,PayLaunchFeedback}.kt`；`ui/component/SchemeTriggerWebView.kt`；`InAppWebView*.kt`（Android/iOS/JVM/JS/Wasm actual） |
| 收银台会话/cookie | `shared/.../api/local/{CcpaySession,LocalCookieStore,LocalCardApi}.kt`；`CardApi.kt` |
| 支付页 | `ui/screens/{card/CardScreen+CardViewModel,electricity/ElectricityScreen+ElectricityViewModel,network/CampusNetScreen+ViewModel,bus/BusScreen+BusViewModel,sport/SportScreen+SportGrabScreen+SportGrabViewModel+SportPay}.kt` |
| 签到/考勤 | `shared/.../api/local/{LocalSigninApi,AttendanceSupport}.kt`；`api/feature/SigninApi.kt`；`model/dto/Signin.kt`；`ui/screens/signin/*`；`ui/screens/attendance/*`；`shared/src/jvmTest/.../LocalQrSigninRealIntegrationTest.kt` |
| NFC | `ui/screens/nfc/*`（`CampusCardReader.android.kt` 等 actual） |
| 课表/考试/成绩 | `ui/screens/schedule/*`、`exam/*`、`grade/*`；`shared/.../api/local/LocalScheduleApi.kt` 等 |
| 博雅/希冀/SPOC/评教 | `ui/screens/{bykc,judge,spoc,evaluation}/*`；`shared/.../api/local/Local{Bykc,Judge,Spoc,Evaluation}*.kt` |
| 场馆/抢场/校车 | `ui/screens/{sport,cgyy,bus}/*`；`shared/.../api/local/LocalCgyy*.kt`、`LocalBusApi.kt` |
| 图书馆/空教室/阳光打卡 | `ui/screens/{libbook,classroom,ygdk}/*` |
| 校园卡/校园网/电费 | 见「支付页」；`shared/.../api/local/{LocalCardApi,LocalZfwApi,LocalElectricityApi,LocalNetworkApi}.kt`；`ui/screens/network/*` |
| 存储 | `shared/.../api/storage/*`、`LocalAuthSessionStore`、`LocalCookieStore`、`BalanceAlertStore`、`MeterNumberStore`、`CredentialStore` 等 |
| 测试辅助 | `composeApp/src/commonTest/.../ui/StaleResponseTestSupport.kt`、`ui/navigation/AppScreenNavigationTest.kt`；`shared/src/commonTest/...` |

---

## 6. 待办 / 已知问题 / 风险

### P0（阻塞用户）
- 无（当前编译、测试、CI 均绿）。

### P1（需用户操作/验证的事项）
- 统一放在文末「§10 用户自维护区」：由用户手写与维护（真机走查、考勤明细实测、扫码签到 Phase 0 等 AI 做不了或需本人操作确认的部分）。**AI 侧不代写、不跟踪该节**；AI 只在与代码相关的上下文（如 §4.3、§4.4）记录「代码当前状态 / 已知的接口事实」，实测结论以 §10 为准。
- 装包相关：手机内部存储若报 `not enough space`，先 `adb shell pm trim-caches 12G` 再装（见 §2.3）。

### P2（审计遗留，可后续做）
- 校园卡取消支付后旧订单未关闭可能挡新单（cc-pay 旧单未关时开新单可能失败）；电费有「未完成订单→继续支付」兜底，校园卡没有续付入口。可选：卡片保留「继续支付」或提示。
- `CardApi.getRechargePayWays` / `LocalCardApi.fetchPayWays/knownMobilePayWays` 已无 UI 调用（保留 API；如果确认不再需要可清理）。
- `SportPayDialog`（航财通·校园付扫码兜底）文案/样式未与统一弹窗对齐（它是另一条支付通道，暂保留）。
- 校园网充值区底部「退出登录」位置偏低（易误触）；Card 错误条已统一为 `InlineNotice`。
- 扫码签到完成前，`SigninScreen`（课程签到）与首页待办的旧签到按钮仍可见但不可用。
- 上游文档提到的签到新协议（`taskid`/`nonce`/`signature`、`get_sign_secret.action`）未验证，Phase 0 实测后再决定。

### 合规边界（不要越过）
- 不伪造 `signId`/二维码、不代签、不写脚本模拟他人签到；只做本人现场扫码 + 只读查询。
- 不写卡、不模拟 NFC 卡；校园卡读取器只读 + 本地记录。
- 真实账号/密码只放 `local.properties`（gitignore），不写进日志、不提交。
- 收银台/支付 scheme 不进日志明文（`RedactingHttpLogger`、`platformLog` 只记长度/状态）。

---

## 7. 测试与质量门禁

- 命令：`.\gradlew.bat :shared:jvmTest :composeApp:jvmTest --offline --console=plain`
- 当前：`shared` 216 用例（0 失败，9 skipped：真实集成测试被环境变量 gate）；`composeApp` 344 用例（0 失败）。新增测试应保持「每个修复一个用例 / 竞态用代际测试」的风格。
- 关键测试文件：`PayLaunchStateTest`、`CardViewModelTest`、`ElectricityViewModelTest`、`CampusNetViewModelTest`、`AttendanceViewModelTest`、`AttendanceFormatTest`、`LocalAttendanceApiBackendTest`、`LocalSigninApiBackendTest`、`ScheduleViewModelRaceTest`、`StaleResponseTestSupport`、`AppScreenNavigationTest`、`DebugLogRedactionTest`、`MifareSummaryReaderTest`、`LocalQrSigninRealIntegrationTest`（gated）。
- CI：`.github/workflows/test.yml`（Android assembleDebug、Desktop compileKotlinJvm、Web JS、Web Wasm、iOS arm64、Windows、shared jvmTest）、`android-build.yml`（APK）、`format.yml`（Auto Format）、`release.yml`（tag 发布）。push 后必须看 CI 全绿。

---

## 8. 踩坑速查

| 现象 | 原因 / 解法 |
|---|---|
| 收银台一直跳 `pass.cc-pay.cn/login`、提示「重新登录」 | WebView CookieManager 残留旧 `.cc-pay.cn` 域 `connect.sid` 与新 host-only 同名并发 → 已用 `buildCcpayWebViewDomainCookies()` 覆盖（`a21b403`）；别再只注 host-only |
| 微信/支付宝没拉起 / 只打开 App 不进支付页 | 首次唤起可能失败：`PayLaunchState` 的「再试一次」重放同一 scheme；自动重载同一收银台最多 2 次；不要重新下单 |
| 收银台 URL 停在 `pass.cc-pay.cn/login?backUrl=...` | 必须 `extractCashierUrl()` 解码出 `cashier.cc-pay.cn/cashier?id=...`（`1632f00` 起各支付页都做） |
| 「正在拉起微信…」提示条关不掉 | `payReady` key + 弹窗取消/关闭成对 `pay.reset()` + 清 pending（`598307e`）；新增支付页务必照此 |
| 支付宝订单提示显示成微信 | 不要给 `PayNoticeBar`/`PayLaunchNoticeDialog` 显式传 `pendingChannel`（会被重置成 `"wx"`）；`pay.notice()` 无参走记住的渠道 |
| 签到/考勤接口「用户未登录」 | iClass App 接口需要 `sessionId` 请求头（8347 App 会话）；web 8346 需要 `sso_buaa_token`；考勤明细参考实现把 `sessionId` 放 query，当前两者都带 |
| 签到接口带 FormData body → `ERRCODE 110 用户未登录` | iClass 部分接口（`get_my_course_sign_detail`、`stu_scan_sign`）要求空 body |
| `String.format`/`"%02X".format` 在 iOS/JS/Wasm 编译失败 | `commonMain` 禁用平台专属格式化；手写纯 Kotlin（如 `hexByte`、`padStart`） |
| `adb install` 报 not enough space | `adb shell pm trim-caches 12G` 再装 |
| `adb devices` 为空但手机插着 | 手机 USB 模式成了「华为手机助手」；通知栏改「传输文件」+ 开 USB 调试 + 解锁授权 |
| 真机日志抓不到某 tag | logcat 过滤器 `-s TAG:V` 标签拼错（`CCPAY` 不是 `CCPA`）；app 端 `LogConfig.enabled` 需为 true（release 默认关） |
| git push SSL_ERROR_SYSCALL / 超时 | 换代理 IP（`probe-gh-ips.mjs` → 改 `gh-connect-proxy2.mjs` 的 `GITHUB_IP` 重启）；网络整体到 GitHub 不通时稍后重试 |
| push 被拒（远端有 auto-format 提交） | `git fetch origin && git rebase origin/main` 再 push |
| 编辑文件报 `ReplaceFileW EIO (Win32 32)` | Gradle daemon/杀软短暂占用；等 2 秒重试 |
| Gradle Kotlin daemon `lookups.tab already registered` | 并行构建增量编译冲突；串行重跑 |
| 手机存储 99% | 反复清理仍会满；及时提醒用户清相册/微信 |

---

## 9. 更新记录

| 日期 | 摘要 | 相关提交 |
|---|---|---|
| 2026-12-21 | 补「二维码识别能否代替微信/企微环境」可行性评估（§4.4）：识别已验证；直接 POST 不依赖企微有证据但需 Phase 0 真码验证 | 本次文档提交 |
| 2026-12-21 | 交接文档拆分维护范围：§1–§9 由 AI 维护；新增 §10「用户自维护区」由用户手写（AI 不修改该节） | 本次文档提交 |
| 2026-12-20 | 统一六处支付入口 UI（共享 `PayChannelDialog`/`PayLoginRequiredDialog`/`PayNoticeBar`、校园卡/电费改「点支付→弹窗选渠道」、修取消残留提示条、校车按钮文案）；真机 22:43 安装待走查；本文档创建 | `598307e`、本文档提交 |
| 2026-12-19 | 修复收银台残留旧 `connect.sid` 导致跳登录页（`buildCcpayWebViewDomainCookies`），真机验证支付成功；干净正式包 14:13 安装；CI 绿 | `a21b403`、`f44aa02` |
| 2026-12-18 | 新增考勤查询（`81440b8`）；Phase 0 适配实测二维码格式（`4942199`）；第二轮团队审查修复 + 全量格式化；推送并 CI 绿 | `81440b8`、`4942199`、`c752730` 等 |
| 2026-12-01 | 校园卡收银台地址未解析修复；支付唤起状态机/WebView 生命周期/诊断 | `1632f00` 及之前 |

> 下次更新时请在表头追加一行，并同步更新顶部「最后更新」与相关小节状态。

---

## 10. 用户自维护区（由用户手写，AI 不修改）

> **本节归用户维护**：AI 做不了、需要你本人操作或确认的事（真机走查结果、真实账号实测、扫码签到 Phase 0、手机端事项等）。**AI 不修改、不代写、不跟踪本节任何内容**；AI 只在 §1–§9 维护与代码相关的部分。实测结论以本节为准。
>
> 写法随意：按日期追加「做了什么 → 结果/结论 → 后续动作」即可。下面几行是 2026-12-20 划分维护范围时的初始占位（可随意改写或删除）。

| 日期 | 事项 | 结果 / 结论 | 后续动作 |
|---|---|---|---|
| （待填） | 支付 UI 统一（`598307e`，12-20 22:43 装包）真机走查 |  |  |
| （待填） | 考勤查询明细（点开一门课能否看到每次课明细） |  |  |
| （待填） | 扫码签到 Phase 0（`local.properties` 凭据 + 下一堂课真实二维码） |  |  |
| （待填） | 手机存储清理 |  |  |
