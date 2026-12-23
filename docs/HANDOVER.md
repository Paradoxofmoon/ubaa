# UBAA 开发交接文档（Paradoxofmoon/ubaa）

> 最后更新：2026-12-23 11:00（Asia/Shanghai）
> 维护约定：**全节由 AI 维护** = §1–§10。每次开发、修复、发布后更新顶部日期、相关小节与「更新记录」，与代码改动同一次 commit 提交。§10「用户自维护区」是 **AI 整理、用户确认** 的区（真机走查结论、真实账号实测、扫码签到 Phase 0 等 AI 做不了或需本人操作的事）：AI 负责把用户口述/日志里的结论落进文档，不代填未经用户确认的内容。交接时先读本文，再看 `README.md` 与 `git log`。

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
| 考勤查询（iClass） | 学期 → 课程 → 每次课签到明细 | ✅ | 2026-12-18 新增，见 §4.3；明细要「正式上课后」才有（明细区已加提示）。 |
| 课程签到（iClass） | 首页待办「签到」/ 课程签到页 → 一键签到 | ✅ | 2026-12-23 上线（v1.11.0）：走**层3**（企微 OAuth code → `get_sign_secret` → HMAC → `stu_scan_sign`），见 §4.4.1–4.4.6；需设置里「记住密码」。待办仍只在「课前 10 分钟 ~ 下课」显示。 |
| 扫码签到（原生直提，已否决） | 解析二维码 → 直接 POST 签到 | ⛔ 已否决 | 2026-12-21 实测必须企业微信 OAuth code；**但**企微链路的「一键签到」已实现并验证（见上一行 / §4.4.1） |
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

### 4.4 扫码签到（iClass）——⛔ 已否决：需要企业微信 OAuth code（2026-12-21 用户实测）

> ⚠️ **本节是当时的「否决」结论，已被 §4.4.1–4.4.5 推翻**：层3（企微 OAuth code → 签名 → 提交）**已实现并通过真机验证**（2026-12-21 14:41 显示「签到成功」）。读 §4.4 时请以 §4.4.6 的现状为准。

> **结论（2026-12-21，用户完成完整鉴权后实测）**：iClass 扫码签到**必须企业微信 OAuth code**（`getwecom` / `getSignSecretDataWithCode` 这条链路，服务端校验企微身份），普通 SSO 会话 + 原生二维码直接 POST **走不通**。→ **「App 内识别二维码 + 直接提交」方案否决，Phase 1 不再做**。
> 此前（2026-12-21 00:40 前后）本文档曾依据旧抓包/探测推断「不依赖企微、大概率可行」，该评估**作废**（错误原因见下方「更正」）。
> 保留价值：协议记录与只读接口仍有效；只读「考勤查询」（§4.3）不受影响。

- **协议现状（2026-12 实测）**：老师端二维码格式已变为 `http://iclass.buaa.edu.cn:8081/app/course/stu_scan_sign.action?courseSchedId=<id>&timestamp=<ms>`（**没有 `signId`**，8081 端口、无 `/eschool`）。旧文档（交接包/逆向报告）的 `signId` 形态已过时。
  - 未认证探测：8081 该 URL → `{"STATUS":"1","ERRCODE":"100","ERRMSG":"!appMsg.qxktSign!"}`；8346 `/eschool/app/course/stu_scan_sign.action?courseSchedId=...&timestamp=...&id=1` → `{"STATUS":"1","ERRCODE":"100","ERRMSG":"用户不存在!"}`（8346 路径接受 `courseSchedId+timestamp` 并校验 `id`）。
  - 8347 App 接口「今日课程」：`GET /app/course/get_stu_course_sched.action?id=<uid>&dateStr=<yyyyMMdd>`（header `sessionId`）→ 字段 `id`（= `courseSchedId`）、`courseId`、`courseName`、`teacherName`、`classBeginTime`、`classEndTime`、`signStatus`（0 未签/1 已签）。`LocalSigninApi.getTodayClasses()` 已按此实现且失败可见（`b9ec7c0`）——**只读、仍可用**。
- **现有代码（清理状态见 §6 P2）**：
  - `shared/.../api/local/LocalSigninApi.kt`：`getTodayClasses()`（真实可用）、旧 `performSignin(courseId)`（旧协议，已失效；`SigninScreen` 的签到按钮与首页待办「签到」仍调它，**必失败，不要当作可用路径**）。
  - `shared/src/commonMain/.../api/feature/SigninApi.kt` + DTO `model/dto/Signin.kt`（含考勤 DTO）。
  - `shared/src/jvmTest/.../LocalQrSigninRealIntegrationTest.kt`：Phase 0 直提验证（gated）。**其假设（原生直提可行）已被 2026-12-21 实测否决**，保留作历史参考，不要当作待执行计划。
- **更正：为什么之前推断错了（供后来者避免重犯）**
  1. 「普通浏览器里 `gotoSignWithUrl` 能发出请求并拿到响应」只证明请求能到达服务端；当时用的是占位 `signId=000000`，失败本就在预期内，**不能证明服务端会接受真实鉴权**。
  2. 「8346 `id=1` 返回『用户不存在!』」只证明它校验 `id`；**不代表完整鉴权通过**。
  3. 上游新协议（`get_sign_secret.action` + HMAC `taskid`/`nonce`/`signature`）看似纯客户端可做，但「拿签名材料」环节**可能同样要企业微信 OAuth code**（`getwecom`/`getSignSecretDataWithCode` 即该链路），且那是另一版协议，不能外推。
  4. 决定性证据只有「**完整鉴权 + 实时真码提交**」的实测——用户做了，结论是不行。
- **产品侧现状与可行范围**：
  - 能做的：只读**考勤查询**（学期→课程→每次课明细，§4.3）；今日课程状态展示（`getTodayClasses`）。
  - 不能做的：在 UBAA 内完成签到提交（任何形式都绕不开企业微信 OAuth code；独立 App 无法合法取得企微内置浏览器 OAuth 回调里的 code，它绑定用户企微身份且短时效一次性）。
  - 可做（待产品决定，见 §6 P2）：把首页待办「签到」按钮与「课程签到」页改成「**去企业微信签到**」引导（打开企业微信 / 复制 iClass 链接），并清掉旧的可误认为能签到的入口与旧 `performSignin`。
- **历史档案（旧协议，仅供考古）**：交接包 `C:\Users\LX\Desktop\UBAA-扫码签到-交接包.md`、`ICLASS_逆向报告.md`（11 月 `signId` 时代抓包）；`D:\deepseek\ubaa-capture\`（cgyy 抓包，勿提交）。

### 4.4.1 层3 实现（2026-12-21 01:5x，签名协议 + 企微原生链路）

> 用户决定「做 3，忽略交接文档」后实现，CI 全绿（`Test Compilation` + `Build UBAA Android APK` + `Auto Format`，HEAD `fe12739` / auto-format `0f9cc96`）。

- **新增**（shared/commonMain `api/local/`）：
  - `IclassScanSignProtocol`：签名协议常量与算法（`sign(signSecret, taskid, nonce)` = hex HMAC-SHA256，消息 `"JYDSIGN"+taskid+nonce+"stu_scan_sign"`；`randomNonce()`；`extractOAuthCode(url)`；企微 OAuth `WECOM_OAUTH_URL`）。
  - `IclassWecomProtocol` / `IclassWecomClient`：企微原生协议（`qywx.buaa.edu.cn`）——RSA PKCS#1 v1.5 登录（命令 5006）→ `get_st`(3004) → `get_hkey`(10) → `check_login_status`(2251) → **`check_oauth2`(131)** → callback URL 里的 `code`。
  - `IclassWecomHttp`：Ktor 桥（`defaultWecomPost()` / `createWecomClient()`）；`IclassScanSignin`：层3 入口（`fetchWecomOAuthCode` → `performSignin`）。
  - `PlatformIclassCrypto`（`PlatformSha256Hmac` + `PlatformAesCbcPkcs7`）与 `PlatformZlib`：expect/actual；**android/jvm 有实现，iOS/JS/Wasm 是 error 占位**（所以层3 只支持 Android/JVM）。
- **改** `LocalSigninApi.performSignin`：改走签名协议（`get_sign_secret` → `sign` → `stu_scan_sign`，带 `taskid/nonce/signature`）；新增 `performSigninWithCode(courseId, wecomOAuthCode)`。
  - `performSignin(courseId)`（无 code）现在**不发请求**，直接返回「需要企业微信授权：请在智慧北航 App 或企业微信内打开 iClass 完成签到」。
  - 服务端返回 `STATUS/result.stuSignStatus=1` 才算成功（同旧逻辑）。
  - 注意：`get_sign_secret.action` 走 8346（直连）/ 8347（WebVPN）；`get_timestamp` 走 8081（直连）/ 8347（WebVPN）——见 `localIclassAppUrl` / `localSigninCheckinUrl`。
- **测**：`IclassScanSignProtocolTest`（HMAC 参考向量 / nonce / OAuth code / wire / frame / AES 封包）；**改写** `LocalSigninApiBackendTest` 里 5 个旧协议用例为新签名协议 mock，并新增 1 个「无 code 报企业微信授权」用例。
- **CI 排错记录**：`bce961f` 首推报 4 处编译错 → `b564327`（checksum 类型、lambda smart cast）→ `072e472`（`Any` 类型 LUB）→ `7b63d1c`（catch 显式 null）→ `fe12739`（iOS `kCCAlgorithmHMAC` 不存在 → 改占位）。**Kotlin 对 `try { T? } catch { }` 的 LUB 是 `Any`**，catch 必须显式写 `null` 才有正确类型。
- **未做**：把 `SigninApi.performSignin` 的 UI 调用接上 `performSigninWithCode`（`SigninViewModel` / 首页待办仍走旧的 `performSignin(courseId)`，点击只会得到「需要企业微信授权」提示）；`IclassScanSignin.performSignin` 需要明文账号密码（`LocalSigninApiBackend` 的现有会话不存密码），接线时需要产品决定从哪拿凭据（`CredentialStore`?）。

#### 4.4.2 错误分类与安装包（2026-12-21 03:1x）

- **错误分阶段**：新增 `IclassWecomException(stage: CONFIG/LOGIN/SESSION/OAUTH)`（`api/local/IclassWecomException.kt`），
  `IclassWecomClient` 全部 `error()` 改抛该异常；`IclassScanSignin.classify()` 把未知异常兜底 CONFIG；
  `SigninApi.performSigninWithWecom` 失败时返回 `userMessage()`（不再泄漏技术细节）。阶段提示：
  CONFIG＝「无法连接企业微信授权服务（请检查网络…）」/ LOGIN＝「企业微信登录失败：账号或密码不正确」/
  SESSION＝「企业微信会话建立失败，请重试」/ OAUTH＝「企业微信授权被拒绝：请确认已在智慧北航 / 企业微信中登录过 iClass」。
- **UI 接线**：`SigninViewModel.performSignin` 读 `CredentialStore`（账号+密码），无凭据提示「记住密码」；有则走 `performSigninWithWecom`。
- **测试**：`IclassWecomErrorTest`（阶段提示互异 / classify 兜底）。
- **CI**：`1402a61` 全绿（Test Compilation / Build Android APK / Auto Format）。
- **APK**：`/var/minis/mounts/minis/UBAA-Android-v1.10.0-20261221-企微签到.apk`（29.0 MB，sha256 `447ec1ee…`，来自 run 50667680652 的 `ubaa-release` artifact，HEAD `1402a61`）。

#### 4.4.3 首次真机实测 + GET 修复（2026-12-21 13:5x-14:1x）

- 用户真机点「签到」→ 提示「无法连接企业微信授权服务」（= CONFIG 阶段）。
- **根因（实测坐实）**：`qywx.buaa.edu.cn/wework_admin/client_corp_conf` **只接受 GET**：
  - GET → 200 `application/json`（15327 B，含 `corp_id`）
  - POST（含 `Content-Type: application/x-protobuf`）→ 200 **`text/html`**（15838 B，错误页）
  - 我此前 `loadConfig()` 用 POST → 拿到 HTML → `parseToJsonElement` 抛 → 被 CONFIG catch → 误报「连不上」。
  - 修复（`db9dc09`）：`IclassWecomClient` 增加 `get` 通道（`defaultWecomGet()`），`loadConfig` 改用 GET。
  - 其它原生协议请求（`/cgi-bin/unkey`、`/cgi-bin/`）仍用 POST + `application/x-protobuf`（保持 UBAA 原样）。
- 排障增强（`2680ae1`）：`IclassWecomException.shortDiagnostic()` = `STAGE: detail`；
  `SigninApi.performSigninWithWecom` 失败消息 = `userMessage()（shortDiagnostic()）`。
- CI `db9dc09` 全绿；**修复版 APK**：`/var/minis/mounts/minis/UBAA-Android-v1.10.0-20261221-企微签到-fix.apk`（29,027,894 B，sha256 `c36b87a1…`）。
- 网络事实：`qywx.buaa.edu.cn` → **10.212.28.18（校内地址）**。用户在校园网内，沙盒也可直连。
- 值 27 MB 的教训：写 HTTP 客户端前先 curl 一下方法（GET/POST）与 content-type，不要凭「协议协议」想当然。

#### 4.4.4 临时签到测试入口（2026-12-21 14:3x，验证完删）

- 背景：签到待办仍受「课前 10 分钟窗口」限制（`buildSigninTodoItems`），过了上课时间就看不到入口 → 无法验证层3。
- **临时加**：设置页底部「签到测试（临时）」section（`ui/screens/menu/SigninDebugSection.kt`）。
  - 「加载/刷新今日课程」→ 调 `SigninViewModel.loadTodayClasses()` → 列出今日**全部**课程（含已签/已过时间）
  - 每门课「测试签到」→ 直接 `SigninViewModel.performSignin(courseId)`（层3 链路）—— **不受窗口限制**
  - 结果直接显示：成功 / 「签到失败: …」/「签到异常: …（STAGE: detail）」
  - 接线：`SettingsScreen(signinViewModel = deps.signinViewModel)`（新增可选参数）← `MainRouteContent`
- **删除方法（验证完后）**：删 `SigninDebugSection.kt`；`SettingsScreen` 去掉可选参数 + 那一段 `signinViewModel?.let { SigninDebugSection(...) }`；`MainRouteContent` 去掉 `signinViewModel = deps.signinViewModel`。
- CI `b0d7241` 全绿；APK：`/var/minis/mounts/minis/UBAA-Android-v1.10.0-20261221-企微签到-测试按钮.apk`（29,027,894 B，sha256 `19fca151…`）。

#### 4.4.5 层3 真机验证通过（2026-12-21 14:41）

- 用户真机：设置页 → 签到测试（临时）→ 「测试签到」→ **显示「签到成功」**。⇒ 企微原生链路 + 签名协议全链 OK
  （qywx 配置 GET → RSA 登录 → get_st / get_hkey → check_oauth2 → get_sign_secret → HMAC → stu_scan_sign）。
- **测试入口改为默认隐藏**（代码保留）：`SettingsScreen` 里 `if (SHOW_SIGNIN_DEBUG)`（`private val SHOW_SIGNIN_DEBUG = false`），
  `SigninDebugSection.kt` 保留。重新验证时把该常量改 `true` 重新构建。
- 下一步（等下次上课正式验证后）：上正式版 —— ① `SHOW_SIGNIN_DEBUG` 保持 false；
  ② 把「课程签到」页 / 首页待办的入口接到层3（已接：`SigninViewModel.performSignin` 走 `performSigninWithWecom`）；
  ③ 考虑「签到窗口」是否放宽（目前待办仍只显示于课前 10 分钟 ~ 下课）。
- 待办：`loadedOnce` 失败不重置的小坑（§4.4.4 提到前的讨论）—— 用户说先不动。

#### 4.4.6 扫码签到现状总结（2026-12-23，v1.11.0 发布）

**能用的**：首页待办「签到」（课前 10 分钟 ~ 下课出现）→ `SigninViewModel.performSignin` → `SigninApi.performSigninWithWecom`
→ `IclassScanSignin.fetchWecomOAuthCode`（qywx 原生：GET 配置 → RSA 登录 5006 → get_st 3004 → get_hkey 10 → check_login_status 2251 → check_oauth2 131）
→ `LocalSigninApiBackend.performSigninWithCode`（`get_sign_secret` → HMAC-SHA256 `"JYDSIGN"+taskid+nonce+"stu_scan_sign"` → `stu_scan_sign`）。

**前置**：需在设置里「记住密码」（`CredentialStore`）；Android/JVM only（iOS/JS/Wasm 缺原语）；直连可达 `qywx.buaa.edu.cn`（校内 10.212.28.18）。

**错误**：`IclassWecomException(stage=CONFIG/LOGIN/SESSION/OAUTH)`，`userMessage()` 给用户 + `shortDiagnostic()`（`STAGE: detail`）排障。
**关键坑**：`qywx .../client_corp_conf` 只能 GET（POST 返回 HTML）；`catch { }` 的 LUB 是 `Any`（要显式 null）。
**测试入口**：`SHOW_SIGNIN_DEBUG=false`（`SigninDebugSection.kt` 保留）。
**已知**：考勤明细要上课后才有（已加提示）；`loadedOnce` 失败不重置（未修）；考勤查询页无刷新入口。

### 4.5 NFC 校园卡读取器 —— 已移除（2026-12-23）

- 受限于手机厂商 / ROM 的 NFC 权限策略，大多数手机无法正常使用该功能 → 用户决定**整块删除**。
- 已删：`ui/screens/nfc/CampusCardReaderScreen.kt`、`nfc/` 整包（`CampusCardModels`、`CampusCardReader.*`、`MifareSummaryReader`、`UnsupportedCampusCardReader`）、
  `commonTest/.../nfc/MifareSummaryReaderTest.kt`、`shared/.../storage/CampusCardCheckInStore.kt`、
  `AppScreen.CAMPUS_CARD_READER` 枚举 + 路由 + 高级功能宫格入口、`MainActivity.onNewIntent`（`NfcForegroundBridge`）、
  AndroidManifest 的 `NFC` 权限 / `nfc` feature 声明、`AppScreenNavigationTest` 的对应断言。
- 历史（旧实现细节，仅供考古）：M1 扇区读 + CPU 卡号、`MifareSummaryReader` 纯函数解析、`hexByte` 纯 Kotlin 十六进制。

### 4.6 2026-12-18 大审查轮（团队 2 轮 + 复核）

改动集中在 `1632f00..c752730`（19 commits，118 files），要点：

- **导航/结构**：`MainAppScreen` 抽出 `MainRouteContent`（按业务域分组渲染）、`AppScreen` 枚举+标题+Tab 元数据一处维护、`ScreenDataHooks`（进入页面/刷新钩子）；导航测试 `AppScreenNavigationTest`。
- **状态容器**：`Loadable<T>`（`ui/common/state/Loadable.kt`：data/phase/error；刷新保留旧数据）迁移：成绩、图书馆、博雅、SPOC、希冀、评教、考试、签到、校车、空教室、阳光打卡、校园网等。
- **竞态/代际**：`ScheduleViewModel`、`Grade`、`LibBook`、`Judge/Spoc/Exam/Bykc/Ygdk/Classroom/Evaluation/Signin/Electricity`、考勤查询、`Exam` 刷新保留用户学期等；测试用 `delaySwallowingCancellation`（`StaleResponseTestSupport.kt`）模拟吞取消返回旧结果。
- **屏幕层**：41 个页面的错误态/重试/可访问性/格式化（`6c4c287`）；`BykcCourseDetailScreen` 重试回调；`ExamScreen` 行内通知；`BykcTextFormat`/`ExamTimelineFormat`/`ClassroomDateFormat`/`YgdkDisplayFormat` 等纯函数 + 测试。
- **共享/日志**：`LocalCookieStore` 会话存储加固；`LocalConnectionAuth` 校验容错；`DebugFileSink`/Ktor 日志受 `platformLogEnabled` 门禁；`RedactingHttpLogger` 脱敏（ZFW 学号/captcha、URL query、异常消息）；`DebugLogRedactionTest`、`LocalConnectionSessionValidationTest`、`DebugFileSinkTest`。
- **支付**：见 §4.1（`8a9088c`、`17e8115`）。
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
- 统一放在文末「§10 用户自维护区」：由 AI 根据用户实测/口述**记录并更新**（真机走查、考勤明细实测、扫码签到 Phase 0 等需本人操作确认的部分），用户确认后生效；不是「AI 不碰」。代码相关事实同时写在 §4.3、§4.4，实测结论以 §10 为准。
- 装包相关：手机内部存储若报 `not enough space`，先 `adb shell pm trim-caches 12G` 再装（见 §2.3）。

### P2（审计遗留，可后续做）
- 校园卡取消支付后旧订单未关闭可能挡新单（cc-pay 旧单未关时开新单可能失败）；电费有「未完成订单→继续支付」兜底，校园卡没有续付入口。可选：卡片保留「继续支付」或提示。
- `CardApi.getRechargePayWays` / `LocalCardApi.fetchPayWays/knownMobilePayWays` 已无 UI 调用（保留 API；如果确认不再需要可清理）。
- `SportPayDialog`（航财通·校园付扫码兜底）文案/样式未与统一弹窗对齐（它是另一条支付通道，暂保留）。
- 校园网充值区底部「退出登录」位置偏低（易误触）；Card 错误条已统一为 `InlineNotice`。
- **签到入口清理（待做，2026-12-21 用户实测确认原生化不可行后）**：`SigninScreen`（课程签到，实际无菜单入口）与首页待办「签到」按钮仍调旧 `performSignin`，点击必失败；`getTodayClasses` 的今日课程展示仍可用。建议二选一：① 把首页待办该按钮 / 签到页改成「去企业微信签到」引导（打开企业微信 package `com.tencent.wework`，或复制 iClass 链接让用户企微里打开/扫码）；② 直接移除待办签到按钮与旧 `performSignin`（共享 API + local 后端 + Phase 0 直提测试 `LocalQrSigninRealIntegrationTest` 一并清理）。**待用户决定后再动手**。
- 旧「今日课程」待办仍需 `SigninApi.getTodayClasses()`（只读、可用）；`SigninApi.performSignin` 已无可用场景，保留仅为兼容旧入口，清理时一起删。

### 合规边界（不要越过）
- 不伪造 `signId`/二维码、不代签、不写脚本模拟他人签到；只做本人现场扫码 + 只读查询。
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
| 2026-12-23 | **移除 NFC 校园卡读取器**（手机厂商 NFC 权限受限、多数手机不可用）：删 `ui/screens/nfc/`、`nfc/` 全包+5 平台 actual+测试、`CampusCardCheckInStore`、`AppScreen.CAMPUS_CARD_READER` 及其路由/菜单入口、MainActivity 的 NfcForegroundBridge、manifest 的 NFC 权限与 feature | `1e99957` |
| 2026-12-23 | **v1.11.0 发布**：层3 扫码签到（企微签名链）真机验证通过并上线（首页待办「签到」→ `performSigninWithWecom`）；错误分 4 阶段 + `STAGE: detail`；考勤查询明细区加「上课后才显示」提示；修 `client_corp_conf` 必须 GET；测试入口默认隐藏（`SHOW_SIGNIN_DEBUG=false`）；版本 1.10.0→1.11.0 / code 33 | 本次 |
| 2026-12-21 | **扫码签到结论更新**：用户完成完整鉴权后实测 → 必须企业微信 OAuth code，原生「识别二维码+直提」不可行；§3/§4.4/§6 已更正（此前可行性评估作废，并写明误判原因）；签到入口清理方案列 P2 待用户决定 | 本次文档提交 |
| 2026-12-21 | 补「二维码识别能否代替微信/企微环境」可行性评估（§4.4）：识别已验证；直接 POST 不依赖企微有证据但需 Phase 0 真码验证（**已被下一条实测推翻**） | 本次文档提交 |
| 2026-12-21 | 交接文档拆分维护范围：§1–§9 由 AI 维护；新增 §10「用户自维护区」由用户手写（AI 不修改该节）→ 同日 01:2x 改为 **§1–§10 均由 AI 维护**（§10 改为「AI 整理、用户确认」），并补入 12-21 扫码签到三次实测记录、企微配置公钥、待确认项 | 本次文档提交 |
| 2026-12-20 | 统一六处支付入口 UI（共享 `PayChannelDialog`/`PayLoginRequiredDialog`/`PayNoticeBar`、校园卡/电费改「点支付→弹窗选渠道」、修取消残留提示条、校车按钮文案）；真机 22:43 安装待走查；本文档创建 | `598307e`、本文档提交 |
| 2026-12-19 | 修复收银台残留旧 `connect.sid` 导致跳登录页（`buildCcpayWebViewDomainCookies`），真机验证支付成功；干净正式包 14:13 安装；CI 绿 | `a21b403`、`f44aa02` |
| 2026-12-18 | 新增考勤查询（`81440b8`）；Phase 0 适配实测二维码格式（`4942199`）；第二轮团队审查修复 + 全量格式化；推送并 CI 绿 | `81440b8`、`4942199`、`c752730` 等 |
| 2026-12-01 | 校园卡收银台地址未解析修复；支付唤起状态机/WebView 生命周期/诊断 | `1632f00` 及之前 |

> 下次更新时请在表头追加一行，并同步更新顶部「最后更新」与相关小节状态。

---

## 10. 用户自维护区（AI 整理，用户确认）

> **本节由 AI 整理、用户确认**（2026-12-21 起由「AI 不修改」改为「AI 维护」）。记录真实账号实测、真机走查、需本人操作才能完成的事项。实测结论以本节为准；代码侧事实见 §4.3 / §4.4。

### 10.1 时间线（2026-12-21 凌晨，扫码签到三次实测）

| 时间 | 做了什么 | 结果 / 结论 | 后续 |
|---|---|---|---|
| 00:21 | 用 8346 浏览器会话 + `sessionId` 头，POST `/eschool/app/course/stu_scan_sign.action?courseSchedId=2547463&timestamp=1797591086583&id=184403` | `{"STATUS":"1","ERRCODE":"101","ERRMSG":"签到失败！"}`；不带 `id` 时 `ERRCODE 100 !appMsg.qxktSign!`；`id=1` → `ERRCODE 100 用户不存在!`（**id 先校验**） | 当时误判为「重复签到 / 已签过」 |
| 00:40 | 解码用户拍的真实二维码（cv2.QRCodeDetector，12-18 18:51 的软物质科学导论） | 真实格式 `http://iclass.buaa.edu.cn:8081/app/course/stu_scan_sign.action?courseSchedId=2547463&timestamp=1797591086583` —— **没有 `signId`**；`signId` 那套是自己造的 | 推翻旧结论，写进 §4.4 |
| 00:5x | 查 UBAA（BUAASubnet，Rust）源码 `features/signin/scan.rs` | 现行协议是 **企微 OAuth code → `get_sign_secret.action` → `signSecret` + `taskid` → `nonce`(8位) + `HMAC-SHA256("JYDSIGN"+taskid+nonce+"stu_scan_sign")`** 签名后 POST；OAuth 入口 `open.weixin.qq.com/connect/oauth2/authorize?appid=ww11558f83e7dcb7cb&…&agentid=1000191` | 记录在 §4.4 |
| 00:5x | 8346 实测 `POST /app/course/get_sign_secret.action`：无 code → `ERRCODE 100 企业微信code不能为空`；带乱填 code（abc/12345678/0）→ `ERRCODE 101 企业微信授权失败，请重新打开` | 接口存在，**code 被服务端向企微真校验**，伪造无效 | — |
| 00:5x | 8346 `stu_scan_sign` 带/不带 `sessionId` 头都 101；带 `taskid&nonce&signature`（空值）仍 101 | `sessionId` 不是门，缺的是**签名材料** | — |
| 00:5x | 8181 `POST /app/course/stu_auto_sign.action`（带 `Sessionid`，字段齐全） | 恒 **302 → `/jsp/error.jsp`**；换 `courseSchedId`（真/假）无差异；换微信 UA（`wxwork/4.1.30` `MicroMessenger/7.0.1`）仍 302 | 该写接口已对该会话关闭 |
| 01:0x | 企微配置接口可达性 | `GET https://qywx.buaa.edu.cn/wework_admin/client_corp_conf?...` → **200**（15KB），`corp_id=1970324978471846`，`login_type.certificateinfo.content` 里 base64 解得 **294 字节 RSA 证书（`corprsa`）** | 见 10.3 |

**最终判定（用户 2026-12-21 完整鉴权后实测确认）**：iClass 扫码签到**必须企业微信 OAuth code**；普通 SSO / 原生直提走不通 → **ScanSignin Phase 1 不做**（§4.4 已记）。

### 10.2 本次真机/实测数据（可复用的数字）

- 账号：`userId = 184403`，学号 `24231511`，姓名 严荣涛。
- 登录态：`sso_buaa_token`（JWT，约 367 字符）+ 页面 bundle 的 **`sessionId: N0M2QjlCM0EyMDBENzBCRkZCNzFDMEM5RjYwNzg4RDg=`**（axios 自动加；**手工请求要自己加**，否则 `/eschool` 类接口 `ERRCODE 110 用户未登录`）。
- 学期：`2026202701`（2026 年秋季，当前）。
- 二维码（12-18 18:51 软物质科学导论）：`courseSchedId=2547463`，`timestamp=1797591086583`；该课考勤共 13 条，`signStatus` 全为 `1`（含 12-18 19:00–20:35 那条）。
- 今日课程（12-21）：`get_stu_course_sched.action?id=184403&dateStr=20261221` → 1 条，高分子化学与物理，`id=2586821`（= 当日 `courseSchedId`），14:00–15:35，`signStatus=0`（未签）。

### 10.3 企微侧可拿到的公开材料（供后续参考）

- 配置：`GET https://qywx.buaa.edu.cn/wework_admin/client_corp_conf?version=2&platform=windows&app_version=3.5.0.4370&agency=beihang&is_pad=0` → 200，无需登录，校外可访问。
- 字段：`corp_id = 1970324978471846`；`login_type.certificateinfo.content` 是 `k=v&k=v` 串，取 `corprsa` 做 **base64 → 294 字节 DER**（RSA 公钥），与 UBAA `client.rs` 的 `certificate_der()` 一致。**说明 qywx 登录的 RSA 公钥是公开可取，不需要逆向。**
- 企微原生私链（UBAA `auth/ibuaa/*`）：`/cgi-bin/unkey` 命令 5006 `ad_domain_login_task`（RSA 登录）→ 3004 `get_st` → 10 `get_hkey` → 131 **`check_oauth2`**（换含 `code` 的回调）。
- 现状：**不做企微原生协议的模拟**（用户 12-21 决定）；需要的话另开任务，但注意它不是「几行 HMAC」，是约 600–700 行加密帧代码。

### 10.4 本次对测试/构建的影响

- 未改代码、未跑测试（本轮只更新文档）。
- `LocalQrSigninRealIntegrationTest`（Phase 0，gated）的假设已被否决，保留为历史参考；`performSignin` 为死路径（§6 P2 待清理，未动）。

### 10.5 待用户确认/未做

- [ ] §6 P2「签到入口清理」选 ①（改成「去企业微信签到」引导）还是 ②（直接移除按钮 + 旧 `performSignin` + Phase 0 测试）——**用户尚未答复**。
- [ ] 考勤查询明细（`get_my_course_sign_detail.action`）真机点开一门课是否出数据——**HANDOVER §4.3 标注待确认，本轮未在真机验证**（服务端 curl 实测可用，返回 13 条）。
- [ ] 支付 UI 统一（`598307e`，12-20 22:43 装包）真机走查结果——**未填入**。
- [ ] 手机存储清理——**未填入**。
