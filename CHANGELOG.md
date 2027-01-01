# 更新记录

## 1.13.0（2027-01-01）

- 新增长按头像 @、双击拍一拍、发送文件、拍照直发、消息收藏与转发、表情包收藏和 GIF 播放。支持调整字号和聊天背景，修复设置页重叠。收藏、表情包和背景仅保存在本机，退出登录会清除。请直接覆盖更新，勿卸载或清除数据。

## 1.12.0（2027-01-01）

- 新增「我 → 界面外观」，可切换原版和 Mochi iOS，重启后保留选择。上移底部导航栏，更新列表、输入框、菜单和弹窗，减少切页和头像闪烁。请直接覆盖更新，避免卸载或清除数据导致本机加密密钥丢失。

## 1.11.0（2027-01-01）

- 接入 Mochi iOS 外观，支持跟随系统切换浅色和深色模式，更新导航栏、消息气泡、设置列表和输入栏控件。端到端加密仍为测试功能，暂不支持密钥备份与恢复，请直接覆盖更新，避免卸载或清除数据。

## 1.9.0（2027-01-01）

- 多选支持逐条转发、合并转发。引用显示在气泡下方，点击可定位原消息。
- 支持按住录音、上滑取消和语音播放。输入栏下方可搜索、收藏和选择表情。
- 增加聊天记录、会话和通讯录搜索。本机记录可按会话清理或全选清理。
- 根据房间权限编辑名称、头像和管理员。个人资料支持修改显示名字和裁剪头像。
- 修复创建房间后表单残留，登录页不再预填服务器。默认收起协议自动适配，优化检查更新页面。

## 1.8.0（2027-01-01）

- 打开应用时自动检查更新，有新版本时提示下载，首选来源不可用时自动尝试另一来源。
- 点击引用定位并高亮原消息。长按消息可转发或多选，支持向联系人、聊天室逐条转发。
- 优化长按菜单，图片支持双击、双指缩放、拖动和保存原图。

## 1.7.1（2027-01-01）

修复消息列表和底部导航的未读角标被拉伸成椭圆的问题。个位数、两位数、99+ 和纯红点均保持正圆，数字居中。

## 1.7.0（2027-01-01）

- 长按文字或图片选择「引用回复」，可以发送文字或图片。引用卡片显示原作者、文字或图片缩略图。
- 支持复制消息和图片，编辑自己发出的文字或图片说明，向服务器请求撤回。本机删除不会影响其他成员。
- 修复旧消息直接显示 Matrix 引用文本的问题。原消息被撤回或从本机删除后，引用会显示相应提示。

1.6.0 用户可在「我 → 检查更新」升级。更早版本请手动下载覆盖安装。沿用调试签名，versionCode 为 8。

## 1.6.0（2027-01-01）

- 在「我 → 检查更新」查看新版本，支持 GitHub 和雨云两个独立下载源。
- 应用内显示更新说明、下载大小与进度，可取消、重试和切换来源。
- 安装前校验文件大小、SHA-256、应用包名、版本和签名，由 Android 系统确认安装。

1.5.0 及更早版本需要先手动覆盖安装本版。安装包沿用调试签名，versionCode 为 7。

## 1.5.0（2027-01-01）

- 消息页右上角的加号可创建私密房间、邀请多人、按 ID 或别名加入聊天，也可浏览公开房间。底部导航调整为消息、通讯录和我。
- 长按聊天可标为已读或未读、置顶、隐藏或删除本机记录。隐藏的聊天可从加号菜单找回。
- 支持按房间分批回溯或加载全部可访问历史，离开后可继续。加密消息仍不支持解密。
- 重做设置页，支持更换头像、分别管理图片与头像缓存，改善离线查看和重连体验。
- 简化登录页，默认服务器简写为 martix，增加页面切换动画。

## 1.4.0（2026-12-31）

去掉常驻通知（不再使用前台服务），改为「进程内长轮询 + AlarmManager 每分钟心跳」；新增下拉刷新并加速同步。

### 新增 / 变更

- **去掉常驻通知（无前台服务）**
  - 删除 `PushService` 与「后台消息服务」通知渠道（升级后自动清理旧渠道）；manifest 移除 `FOREGROUND_SERVICE*` 权限与 service 声明。通知栏不再有任何长亭常驻通知。
  - 新增 `push/SyncAlarm` + `push/SyncAlarmReceiver`：`AlarmManager` 约 60 秒一次后台心跳（`USE_EXACT_ALARM` / `SCHEDULE_EXACT_ALARM`，无权限退化为 `setAndAllowWhileIdle`）。进程活着时心跳是 no-op；进程被系统回收 / `kill -9` 后由心跳拉起进程恢复长轮询（实测 21–31 秒恢复并送达死亡期间的消息）。
  - 保留 `SyncWorker`（WorkManager 15 分钟兜底）、`BootReceiver`（开机 / 应用更新恢复）、`ChatRepository.applyPushMode` 模式切换与 UnifiedPush 可选增强。
  - **首次进入首页引导加入电池优化白名单**：弹「允许在后台接收消息」对话框（prefs `battery_asked`，登出清除）→ 系统白名单确认框；无前台服务后，白名单可避免系统冻结后台缓存进程。
  - 「我」页：`后台保活` 改为 `后台接收`，状态「实时接收中（无常驻通知）」/「已交由离线推送接管（无常驻通知）」/「连接中断，正在自动重连（每分钟唤醒）」/「已关闭」；说明文字与版本号更新；电池白名单跳转提取为公共 `openBatteryWhitelistSettings()`。
- **下拉刷新**
  - 消息列表（`ChatsTab`）、通讯录（`ContactsTab`）、发现（`DiscoverTab` 公开房间）使用 Material3 `PullToRefreshBox`。
  - 会话 / 通讯录：`ChatRepository.refreshNow()`（取消挂着的长轮询 → `timeout=0` 立即同步 → 等结果，默认 8 秒超时）；失败弹 Snackbar「刷新失败：无法连接服务器」；空列表内容区可滚动以便下拉。
  - 发现页：下拉重新调用 `loadDirectory()`（右上角刷新按钮保留）。
- **同步加速**
  - `MatrixApi.sync` 改为可取消的 OkHttp 异步请求（`suspendCancellableCoroutine` + `call.enqueue`，协程取消时 `call.cancel()`，保留 401 刷新重试）：立即同步不再被旧长轮询拖住。
  - `ChatRepository.requestSyncNow()` / `refreshNow()`；`MainActivity.onResume` 调用 `requestSyncNow()`，回到前台立刻拉一轮增量。
  - `startSync()` 不再重置 `syncState`（避免刷新时横幅闪动、破坏 `refreshNow` 时间比较）；登录 / 重同步 / 登出处显式重置。
  - 断线重连退避由 2s 起 / 30s 封顶改为 1s → 2s → 4s → 8s 封顶。
  - `tools/mock_homeserver.py`：长轮询从“睡 2 秒再返回”改为每 50ms 检查 `PENDING`（最多 20 秒），注入消息后约 50ms 下发。
- **文档 / 截图**
  - 本地文档01 新增 §14（无前台服务做法与代价、心跳、下拉刷新、同步加速、边界）；本地文档02 新增 §10 验证步骤与排查；本地文档03 新增 §2.7 实测记录并更新功能清单 / 限制 / 路线图。
- **交付包**：`dist/changting-1.4.0-debug.apk`（versionCode 5 / versionName 1.4.0，debug 签名，21,673,932 字节）。

### 实测摘要（Pixel 10 / Android 17 / mock 8008，未装 ntfy）

- 通知栏 0 条常驻通知、无任何前台服务；`dumpsys alarm` 有 60s 精确心跳（`exactAllowReason=policy_permission`）。
- 退后台注入消息 **0.26s** 弹出会话通知；`kill -9` 后 **21s** 进程被心跳拉起，**31s** 送达死亡期间注入的消息。
- 最近任务划掉卡片后进程保持在线（注入 0s 到达）；`adb reboot` 不打开 App，`BootReceiver` 自动恢复，注入消息 **0.24s** 到达。
- 下拉刷新：消息列表 `ok=true in 36ms`、通讯录 `21ms`、发现页重新请求公开房间；停服状态下拉提示「刷新失败：无法连接服务器」。
- 回前台立即同步：mock 收到 `GET /sync?timeout=0&since=…`。

### 已知限制

- 进程死亡期间的新消息不是秒达，最迟约 1 分钟由心跳拉起后提醒；要「被强杀也秒达」仍需接厂商推送 / FCM（需平台账号与服务端网关）。
- 必须加入电池优化白名单才能让后台缓存进程不被系统冻结（App 首次进入会引导；「我」页可随时加入）；未加入时消息可能延迟到下一次心跳。
- 系统设置「强行停止」后需重新打开一次；部分国产 ROM 需放行自启动 / 后台运行；无精确闹钟权限时低电耗模式下心跳可能被合并延后。
- 其余限制同 1.3.0（无 E2EE / 历史翻页 / 文件音视频播放、token 明文存 SharedPreferences、true 全局明文流量、真实 Synapse 未联调）。

## 1.3.0（2026-12-31）

改为「开箱即用的后台连接」：**用户只需安装长亭，无需再装 ntfy 等任何其他 App**，登录后即可在后台实时收消息；UnifiedPush 降级为可选增强。

### 新增

- **默认后台连接（无需其他 App）**
  - 登录即启动 `PushService` 前台服务（Android 14+ `remoteMessaging`，旧系统 `dataSync`）+ `/sync` 长轮询；退到后台 / 锁屏后实时收消息并弹通知；常驻通知为低优先级静默通知（Android 对前台服务的硬性要求）。
  - WorkManager 约 15 分钟定期兜底保持不变（后台被系统清理时补收）。
- **开机 / 更新后自动恢复**
  - 新增 `BootReceiver`（`BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`）→ `ChatRepository.onSystemBoot()`；无需打开 App 即恢复会话、前台服务、常驻通知与周期任务；manifest 新增 `RECEIVE_BOOT_COMPLETED`。
  - 实测：`adb reboot` 后未打开长亭，启动完成约 15 秒后自动恢复在线，随后注入的消息直接弹出通知。
- **电池优化白名单引导**
  - manifest 新增 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；「我」页新增「后台运行白名单」行，实时显示是否已加入（`PowerManager.isIgnoringBatteryOptimizations`），未加入时点击弹系统确认框；`MainActivity.onResume` 刷新状态。
- **划掉最近任务保持在线**
  - `PushService` `android:stopWithTask="false"` + `START_STICKY` + `onTaskRemoved` 续常驻通知；实测最近任务上划掉卡片后进程 / 服务 / 通知保持、继续收消息。
- **「我」页调整**
  - 新增「后台运行白名单」行；「离线推送」改名「离线推送增强」，未装分发器时显示「未启用（可选，不影响后台接收）」且不可点击（不再出现「未安装分发器 / 回退本机保活」的失败感文案）；「后台保活」= 前台服务运行中（实时接收）；底部说明改为开箱即用优先、UnifiedPush 可选。
- **文档 / 截图**
  - 本地文档01 新增 §13（与微信的差距、新增机制、模式决策、实测、边界）；本地文档02 新增 §9（默认后台连接 / 划掉任务 / 重启自启验证步骤）与排查；本地文档03 新增 §2.6 实测记录。
- **交付包**：`dist/changting-1.3.0-debug.apk`（versionCode 4 / versionName 1.3.0，debug 签名，21,531,206 字节）。

### 说明与已知限制

- 与微信的差距：微信级「无静默常驻通知 + 被强杀也能秒收」依赖系统级推送通道（国内厂商推送 / 海外 FCM），需各平台开发者账号与服务端网关对接，本版本未接；已把无系统通道情况下的保活做到上限（前台服务 + 开机自启 + 电池白名单 + 划掉任务保持 + 定期兜底）。
- 常驻通知无法合法隐藏（Android 强制）；装了 ntfy 等分发器被 UnifiedPush 接管后长亭自身无常驻通知（由分发器持有）。
- 系统设置「强行停止」后任何推送方案都无法唤醒，重新打开一次即恢复；部分国产 ROM 仍需用户放行自启动 / 后台运行。
- 其余同 1.2.0（UnifiedPush 可选、真实 Synapse 未联调、E2EE / 历史翻页 / 文件音视频等未做）。

## 1.2.0（2026-12-31）

新增「真·离线推送」：接入 UnifiedPush（ntfy 等分发器），应用进程不存在时也能被服务器推送唤醒并弹通知；保留 1.1.0 本机保活作为兜底。

### 新增

- **离线推送（UnifiedPush）**
  - 依赖 `org.unifiedpush.android:connector 3.3.6`；`UnifiedPushReceiver`（不导出）作为分发器回调入口：`onNewEndpoint / onMessage / onRegistrationFailed / onUnregistered`。
  - 自动发现并选中设备上的分发器（如 ntfy）→ `register` 获取端点（`https://ntfy.sh/upXXXX?up=1`）→ 按 UnifiedPush 规范推导并校验 Matrix 推送网关（`GET .../_matrix/push/v1/notify` 返回 `{"unifiedpush":{"gateway":"matrix"}}`）→ `POST /_matrix/client/v3/pushers/set` 注册 pusher（`pushkey`=端点、`kind=http`、`data.url`=网关、`app_id=ink.qingwu.changting`）。
  - 连接成功后自动停用本机前台保活服务与 WorkManager 周期任务（长亭不再持有常驻通知，后台连接由分发器维持）。
  - 推送到达（进程可已被回收，由分发器拉起）：
    - 推送 JSON 带 `content`：立即直出通知（实测 `onMessage` 后约 11ms），不依赖同步是否完成；
    - 不带 `content`（`event_id_only`）或非消息事件：交给被拉起的 sync 循环补发真实内容（实测约 3 秒）；
    - 两条路径共用 `notifiedEventIds` 去重，只提醒一次；
    - 点通知冷启动 / 唤起直达对应会话并已读；群聊 / 私聊格式、首字大图标与 1.1.0 一致。
  - 回退与清理：未装分发器或注册失败 → 自动回退本机保活并显示原因；卸载分发器后重开应用 → 自动 `kind=null` 注销服务端残留 pusher 并回退；关闭「新消息通知」/ 退出登录 → `removePusher` + `UnifiedPush.unregister` + 停本机保活 + 清通知。
- **「我」页**
  - 新增「离线推送」状态行：已连接（+ 端点 + 最近推送时间）/ 正在连接 / 失败原因 / 未安装分发器（回退本机保活），点击可重试；「后台保活」行在连接后显示「已交由离线推送接管（无常驻）」。
- **测试工具与文档**
  - `tools/mock_homeserver.py`：新增 `POST/GET /_matrix/client/v3/pushers`；`_mock/send` 注入事件后按 Matrix Push Gateway 格式异步 POST 到 pusher 的网关（如 ntfy 网关）；`_mock/send` 新增 `push_content`（模拟 `event_id_only`）；环境变量 `MOCK_SYNC_DELAY` 模拟同步延迟以验证推送直出与去重。
  - 本地文档01 新增 §12（UnifiedPush 链路、实现、双路径去重、部署要求、实测与边界）；本地文档02 新增 §8 联调步骤与排查；本地文档03 新增 §2.5 实测记录。
- **交付包**：`dist/changting-1.2.0-debug.apk`（versionCode 3 / versionName 1.2.0，debug 签名，21,653,069 字节）。

### 修复 / 打磨

- 推送直出路径为每个提前返回分支补充 `push direct notify skipped: <原因>` 日志，便于排查「为何没从推送直接弹通知」。
- 分发器不可用时自动清理服务端残留 pusher（`kind=null`），避免服务端继续向失效端点推送。

### 已知限制

- 仍需设备安装并允许 UnifiedPush 分发器后台运行（如 ntfy，分发器自身有一条静默常驻通知；首次安装需打开一次并授予通知权限）。
- 未接 FCM / APNs（本方案不需要 Google 服务与 `google-services.json`）。
- 真实长亭 Synapse（`matrix.qingwu.ink`）未联调 `pushers/set` 与 ntfy 网关——需服务端能访问外网网关或自建 ntfy，建议开启 `push.include_content: true`；当前全链路验证基于 mock（已实现 Push Gateway API）。
- 系统设置「强行停止」后任何推送（含 FCM）都无法唤醒应用，重新打开一次长亭即恢复。
- 未装分发器时回退 1.1.0 本机保活（强行停止 / 设备重启后不秒达）；无通知栏快捷回复 / 分组静音。

## 1.1.0（2026-12-31）

新增「消息通知与后台保活」（本机直出方案，不依赖 Google 服务与推送网关）。

### 新增

- **消息通知**
  - 通知渠道：「新消息」（高优先级，响铃/振动）与「后台消息服务」（低优先级静默常驻）。
  - 会话通知：增量同步里别人发来的消息（文字 / 图片 / 贴纸 / 加密占位等）按会话弹一条通知；群聊显示「昵称：内容」并多行聚合（`InboxStyle`，最多 6 行），私聊只显示内容；用会话名首字生成彩色大图标；同一会话多条累加，`event_id` 去重防重放。
  - 不打扰规则：首轮历史消息、自己发的消息、正在看的会话、编辑（`m.replace`）与表情回应（`m.reaction`）、系统提示不提醒；聊天页退到后台（`ON_STOP`）后该会话恢复正常提醒并保留未读。
  - 群邀请提醒：新出现的邀请发通知，点击回消息列表接受 / 拒绝。
  - 点击通知直达对应会话：`singleTop` + `onNewIntent` / 冷启动 `EXTRA_ROOM_ID` → 根路由直跳 `chat:<roomId>`；进入后收起该会话通知并标记已读。接受 / 拒绝邀请、加入 / 退出房间、收到 `leave` 时同步清理对应通知。
  - Android 16 多会话通知由系统自动聚合（不再自建 group summary，避免取消 summary 时连带清掉其他会话通知）。
- **后台保活与兜底**
  - `PushService` 前台服务：Android 14+ 使用 `remoteMessaging`（聊天消息类型，无 `dataSync` 6 小时限制），Android 8–13 使用 `dataSync`；低优先级静默常驻通知；`START_STICKY`，进程被杀后系统重启服务、恢复会话与同步（已实测）；`onTimeout` 兜底；后台启动受限时吞异常不崩溃。
  - `SyncWorker`（WorkManager 2.10.0）：约 15 分钟周期、`CONNECTIVITY` 约束、唯一任务 `changting-periodic-sync`；进程被拉起后等待一轮新同步落地（`awaitFreshSync`）再结束。
  - 退出登录 / 关闭「新消息通知」开关：停服务、撤全部通知、取消周期任务。
- **权限与设置**
  - Android 13+ 首次进入首页自动申请一次 `POST_NOTIFICATIONS`；拒绝后不反复弹窗。
  - 「我」页新增：新消息通知开关、系统通知权限状态行（未开启可点击跳系统设置）、后台保活状态（前台服务运行中 / 系统定期同步 / 已关闭）与方案说明。
- **测试工具**
  - `tools/mock_homeserver.py` 新增 `POST /_mock/send`（模拟他人向指定房间发言，随下一轮 sync 下发并带未读），用于走查通知 / 未读 / 已读。
  - 本地文档01 新增 §11（通知链路、生命周期、边界与限制）；本地文档02 补充通知验收清单与排查；本地文档03 补充 1.1.0 实测记录（14 步）与截图。
- **交付包**：`dist/changting-1.1.0-debug.apk`（versionCode 2 / versionName 1.1.0，debug 签名，约 19.7 MB）。

### 修复

- 聊天页按 Home 退到后台后，该会话仍被当作「正在看」，新消息不弹通知且被静默标记已读 → 通过生命周期监听在 `ON_STOP` 关闭当前房间、`ON_START` 重新打开。
- 首次授予通知权限后，前台服务常驻通知因无权限时已被丢弃而不显示 → 重复下发 start 触发 `onStartCommand` 重新 `startForeground`，授权回调立即刷新。
- 通知标题栏重复显示「长亭 · 长亭 · 房间名」→ 去掉 `InboxStyle.summaryText`。

### 已知限制

- **非真·离线推送**：未接 FCM / UnifiedPush 推送网关（`pushers/set` + sygnal/ntfy）；进程被系统回收时可由系统重启前台服务续收（已实测），但在系统设置里「强行停止」或设备重启后不会秒级提醒，需重新打开 App 或等下一次定期同步（约 15 分钟内）；部分国产 ROM 需放行自启动 / 后台运行。
- 通知栏快捷回复、单会话静音、通知栏「标记已读」未实现。
- 其余限制同 1.0.0（E2EE、历史翻页、文件/音视频发送、凭据明文存储等）。

## 1.0.0（2026-12-31）

首个版本，原生 Android（Kotlin + Jetpack Compose）长亭客户端，底层直连 Matrix Client-Server API。

### 新增

- **登录**：自选任意 Matrix 服务器（预设长亭 / matrix.org / 任意域名或 URL）；支持 `@user:server` 形式用户名；密码显隐；实时显示发现与协商进度；中文错误提示；会话持久化与冷启动自动续登。
- **协议自动适配**（`MatrixDiscovery` + `ServerProfile` + `MatrixApi`）：
  - `.well-known/matrix/client` 发现与域名委派；`/_matrix/client/versions` 探测（`:8448` 兜底）
  - 自动选择 `/_matrix/client/v3` 或回退 `/_matrix/client/r0`
  - 规范 ≥ v1.11（或 `org.matrix.msc3916.stable`）走认证媒体 `/_matrix/client/v1/media/*`，否则 `_matrix/media/v3/*`
  - 登录前 `/login` 流程预检；`refresh_token` 自动续期并重放请求
  - 已读回执、公开目录、媒体上传/下载、个人资料均有旧版回退
  - 不透明房间 ID（兼容 room v12）；统一错误归一化与同步退避重试
- **仿微信界面**：消息 / 通讯录 / 发现 / 我四栏；会话列表（未读角标、邀请接受/拒绝、断线提示条、时间格式）；聊天页（绿/白气泡、群昵称、时间分隔、系统消息、撤回提示、表情回应聚合、图片消息与全屏预览、正在输入、加密房间提示）；表情面板（64 个）与加号面板；通讯录成员聚合与一键私聊（`m.direct` 复用 / `createRoom`）；发现页公开房间目录与按 ID 加入；「我」页协议画像、能力清单、同步状态、重新同步、退出登录；聊天信息页（公告、成员列表、退出群聊）。
- **发送与本地回声**：文字/图片乐观发送、`txnId` 幂等、失败红色「!」点击重试、`m.replace` 接收端更新、`m.image` 上传与缩略图、已读回执、typing 节流。
- **本地存储**：SQLite（rooms / messages / members / meta）缓存 + 图片内存 LRU 缓存（24MB）。
- **测试工具**：`tools/mock_homeserver.py`（现代 / legacy 两种模式，纯标准库）；四份本地文档；本地保存的 9 张模拟器实拍。
- **交付包**：`dist/changting-1.0.0-debug.apk`（debug 签名，可直接安装）。

### 已知限制

- 不支持端到端加密解密（加密消息显示占位）。
- 无离线推送；无 `/messages` 历史翻页；视频/语音/文件只展示不发送；无搜索、多账号、深色模式。
- Token 存 SharedPreferences 明文；为兼容自建 http 服务器全局允许明文流量。
- 未配置 release 签名；无自动化测试。
- 未使用真实长亭账号验证登录（真实服务器 `matrix.qingwu.ink` 仅完成端点探测：Synapse 1.167.1、规范 v1.1–v1.17、支持密码登录）。
