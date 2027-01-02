# 长亭 Android · matrixliaot

给长亭做的原生 Android 聊天客户端：**底层直接使用 Matrix Client-Server 协议**，登录时自选任意 Matrix 服务器（内置 `.well-known` 发现 + 协议版本自动协商，兼容新老服务器），底部导航为消息、通讯录、我。消息页右上角的加号集中提供创建房间、加入聊天和公开房间入口。

- 应用名：长亭　包名：`ink.qingwu.changting`　版本：`1.18.0`
- 技术栈：Kotlin + Jetpack Compose（Material 3）+ OkHttp + kotlinx.serialization + 原生 SQLite + WorkManager + UnifiedPush Connector。端到端加密使用 Matrix Rust SDK 的 Android 加密组件。
- 工具链：AGP 9.5.3（内置 Kotlin）/ Gradle 9.6.0 / Kotlin 2.2.21 / Compose BOM 2026.02.00 / minSdk 26（Android 8+）/ targetSdk 37
- [常用手机 ARM64 小包](https://cn-nb1.rains3.com/qingwu/changting/changting-1.18.0-arm64-v8a.apk) · [通用包](https://cn-nb1.rains3.com/qingwu/changting/changting-1.18.0-debug.apk) · [GitHub 全部版本文件](https://github.com/hjphh11/matrixliaot/releases/tag/v1.18.0)

不确定处理器类型请使用通用包。1.15.0 及更早版本的应用内更新下载通用包。1.16.0 起更新器按设备首选 ABI 下载对应包。所有包均为优化构建，沿用历史调试签名。通用包为兼容旧更新器保留文件名中的 debug。

普通新会话默认不主动开启端到端加密。已加密房间继续按服务器状态加密收发，无法确认状态时停止发送。


### 密钥与身份

请直接覆盖安装。进入「我 → 安全与隐私 → 自动备份」，离线保存恢复密钥后开启。换机使用「从云端恢复」。备份只包含房间密钥，聊天记录还需从服务器加载。请勿向他人发送恢复密钥。

在 HTTPS 服务器上点「我的身份」可使用账号密码初始化跨设备签名。选择登录设备，或在通讯录点「验证」，通过当面扫码或逐项核对七个表情完成验证。对方未设置身份时，请对方先完成设置。


## 应用内更新

1.5.0 及更早版本需手动下载安装包。1.6.0 至 1.7.1 请先手动检查一次。1.8.0 起，打开应用时自动检查更新，发现新版才弹窗。也可打开「我 → 检查更新」，选择 GitHub 或雨云，查看新版说明后点击下载。可取消下载、切换来源重试。安装前会核对 SHA-256、大小、包名、版本与签名。首次安装需在系统设置中授权长亭安装应用，并在 Android 安装器中确认。

## 功能总览

| 模块 | 已实现内容 |
|---|---|
| **登录** | 默认填入 `martix`（对应 `matrix.qingwu.ink`），支持手填服务器（自建域名 / `http://` 内网地址 / `:8448`）；用户名可写 `@user:server`（自动以冒号后域名作服务器）；密码显隐；`/login` 流程预检；实时阶段提示「检测服务器 → 已适配 XXX · 规范 vX · 认证/旧版媒体 → 正在登录」；中文错误归一化 |
| **消息列表** | 头像/名称/最近消息预览/时间（今天 HH:mm / 昨天 / 周X / 日期）/未读红点（99+）/高亮小红点；群邀请行（拒绝 / 接受）；断线黄色提示条或「正在同步…」；标题显示「长亭(未读总数)」 |
| **长按消息** | 引用回复、复制文字或图片、删除本机消息。本人发送的文字和图片支持编辑文字或图片说明、向服务器请求撤回。引用显示原消息作者及文字或图片缩略图 |
| **聊天页** | 可在「我 → 界面外观」选择原版或 Mochi iOS（后者跟随系统浅色或深色模式，自己的消息靠右并显示个人头像）；群聊显示发言人昵称；5 分钟时间分隔；系统消息（进群/退群/改名/改公告）；撤回提示；表情回应聚合（👍 2 形式）；图片消息（圆角缩略图、点击全屏黑底查看、再点/返回关闭）；加密房间提示条；发送中菊花、失败红色「!」点击重试；「正在输入…」显示在标题副文案 |
| **输入栏** | 表情面板（64 个常用 emoji，点选插入）；加号面板 → 图片（系统相册选择器 → 上传 → `m.image`）；多行输入（最多 5 行，随内容增高）；有内容时右侧出现绿色「发送」；输入节流发送 typing；进入/停留房间自动发已读回执 |
| **通讯录** | 聚合所有已加入房间的成员（按 user_id 去重），展示昵称与 mxid；点一下发起私聊：`m.direct` 里已有私聊房间则直接进入，否则 `createRoom`（`is_direct` + `trusted_private_chat` + 邀请对方） |
| **长按聊天** | 标为已读或未读、置顶或取消置顶、不显示、删除。隐藏保留本机记录，删除需确认并清除该房间本机消息。两者均不退房，可通过加号中的「隐藏的聊天」重新打开，收到新消息也会重新显示 |
| **创建房间** | 点击消息页右上角加号，填写名称，多选联系人或输入完整 Matrix ID 并勾选。默认创建私密房间，支持不邀请成员 |
| **加号 → 加入聊天 / 公开房间** | 输入房间 ID / 别名直接加入（`#room:server`、`!id:server`）；服务器公开房间目录（`/publicRooms`）：加载、刷新、加载更多、加入 / 进入 |
| **我 → 设置** | 点击头像可选图、预览并上传到服务器。消息通知、存储与聊天记录、消息同步、服务器与协议分别进入子页；资料卡（昵称、长亭号、设备 ID）；服务器地址、服务端实现与版本、规范版本、API 前缀、媒体接口；「协议自动适配」能力清单（默认展开）；登录方式；同步状态与上次同步时间；重新同步（清同步游标重拉）；退出登录（二次确认并清空本地缓存） |
| **聊天信息** | 群名 / 公告 / 别名 / 房间 ID / 成员数；成员列表（`joined_members`）；加密提示；非私聊群聊可「退出群聊」（二次确认） |
| **本地数据** | SQLite 保存已同步的房间、消息、成员和元数据；头像与图片分别使用 32 MB 和 224 MB 的应用专属磁盘缓存，可在设置中分别清理；冷启动先用缓存秒开列表再后台增量同步；会话与服务器画像存 SharedPreferences |
| **消息通知（本机直出）** | Android 13+ 首次进首页申请一次通知权限；「我」页可开关「新消息通知」、查看系统通知权限与后台接收状态；退到后台后新消息按会话弹通知（群聊「昵称：内容」多行聚合、私聊只显示内容、会话首字彩色大图标、同一会话多条累加最多 6 行）；点击通知直达对应聊天（冷启动 / 后台 / 已在其他页面均可，对应会话通知自动收起）；正在看的会话不重复提醒，聊天页退到后台后恢复提醒；接受 / 拒绝邀请、加入 / 退出群聊同步清通知；群邀请提醒；**没有任何前台服务 / 常驻通知**；退出登录 / 关闭开关立即撤通知、停心跳与定时任务 |
| **开箱即用后台连接（默认，1.4.0：无常驻通知）** | **不需要安装任何其他 App，通知栏也不放常驻通知**：登录后长亭用进程内的 `/sync` 长轮询实时收消息（退到后台 / 锁屏仍在线）；进程被系统清理 / 强杀后，`AlarmManager` 约每分钟一次的后台心跳把进程拉起（最迟约 1 分钟恢复实时接收），WorkManager 约 15 分钟兜底；开机（`BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED`）与应用更新（`MY_PACKAGE_REPLACED`）后由 `BootReceiver` 自动恢复，**无需打开 App**；首次进首页引导加入电池优化白名单（`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，实时显示是否已加入；白名单可避免系统冻结后台进程）；「我」页展示「后台接收：实时接收中（无常驻通知）」 |
| **下拉刷新（1.4.0）** | 消息列表 / 通讯录 / 公开房间支持 Material3 下拉刷新：立即取消挂着的长轮询并向服务器拉一轮增量同步（实测约 20–40ms 完成），失败弹 Snackbar「刷新失败：无法连接服务器」；公开房间页同时保留列表右上角刷新按钮 |
| **同步加速（1.4.0）** | `MatrixApi.sync` 改为可取消的 OkHttp 异步调用：下拉刷新 / 回到前台 / 手动重同步会立刻 cancel 旧长轮询并以 `timeout=0` 拉取最新数据；回到前台（`onResume`）自动触发一次立即同步；断线重连退避由 2s→30s 改为 1s→8s；mock 长轮询改为 50ms 轮询注入队列（实测后台消息通知到达约 0.2–0.3 秒） |
| **离线推送增强（UnifiedPush，可选真·离线）** | 设备装有 UnifiedPush 分发器（如 ntfy）时自动启用：选中分发器 → 注册拿到推送端点（如 `https://ntfy.sh/upXXXX?up=1`）→ 校验端点所在服务器的 Matrix 推送网关（`GET .../_matrix/push/v1/notify` 应返回 `{"unifiedpush":{"gateway":"matrix"}}`）→ 调 `POST /_matrix/client/v3/pushers/set` 注册 pusher（`pushkey`=端点、`data.url`=网关、`app_id=ink.qingwu.changting`）→ 成功后停用本机心跳与定时任务（长亭自身不再持有任何后台任务）。此后即使应用进程已被系统回收 / 未运行，服务器把事件 POST 给网关、经推送服务器投递给分发器，再由分发器拉起应用进程并投递 Matrix 推送 JSON：带正文时立即弹会话通知，不带正文（`event_id_only`）时由随后的同步补发，两条路径按 `event_id` 去重；点击通知直达对应会话。「我」页展示连接状态 / 端点 / 最近推送时间，可点击重试；关闭开关、退出登录或卸载分发器时自动 `kind=null` 注销 pusher 并回退本机保活 |

## 「自动适配全部协议」摘要

登录时由 `MatrixDiscovery` 先探测服务器，产出 `ServerProfile`，`MatrixApi` 的所有请求都按画像拼接：

1. **发现**：`GET <输入>/.well-known/matrix/client` → `m.homeserver.base_url`（域名委派；失败忽略）
2. **版本**：`GET <base>/_matrix/client/versions`（失败再试 `:8448` 联邦端口）→ 得到 `versions[]` 与 `unstable_features`
3. **协商**：
   - 有 `v1.x` → `/_matrix/client/v3`；只有 `r0.x` → 回退 `/_matrix/client/r0`
   - 规范 ≥ v1.11 或 `org.matrix.msc3916.stable` → 认证媒体 `/_matrix/client/v1/media/*`；否则旧接口 `/_matrix/media/v3/*`
   - 登录前查 `GET /login` 的 `flows`，不支持 `m.login.password` 直接明确报错
4. **降级**：已读回执 `read_markers` → `receipt/m.read`；公开目录 `GET /publicRooms` → `POST`；上传 `_matrix/media/v3/upload` → `_matrix/client/v1/media/upload`；认证媒体失败 → 旧媒体；资料接口整体失败 → 分字段取
5. **续期**：规范 ≥ v1.3 时登录带 `refresh_token: true`；请求遇 401 `M_UNKNOWN_TOKEN` 且有 refresh token → 自动 `POST /refresh` 后重放请求
6. **兼容**：房间 ID 一律不透明处理（room v12 不含域名也正常）；事件解析覆盖 `m.room.message` 各 msgtype、`m.sticker`、`m.reaction`、`m.redaction`、`m.replace` 编辑、`m.room.encrypted`（占位提示）及房间状态事件
7. **重试**：同步失败指数退避（1s→30s 封顶），429 尊重 `retry_after_ms`；`M_UNKNOWN_TOKEN` 停止循环并提示重新登录

> 对长亭真实服务器（`matrix.qingwu.ink`）的探测结果：Synapse 1.167.1，声明规范 `r0.0.1`–`v1.17`，登录方式含 `m.login.password`，`well-known` 正常 → App 会走 `v3` + 认证媒体。

## 快速开始

### 前置环境

- JDK 17 及以上（本机用 JDK 21 验证）
- Android SDK：`platforms;android-37.0`、`build-tools;36.0.0`（本机 `D:\androidsdk`）
- 能访问 Google Maven 与 Maven Central（首次构建会拉依赖）

### 构建与安装

```bash
cd D:/zm/matrixliaot

# local.properties（已存在则跳过；按本机 SDK 路径修改）
#   sdk.dir=D\:\\androidsdk
# 或设置环境变量 ANDROID_HOME

./gradlew assembleDebug
# 调试包：app/build/outputs/apk/debug/app-debug.apk
# 发布包与测试包
./gradlew -PpublishApks -PtestRelease assembleRelease assembleReleaseAndroidTest

adb install -r dist/changting-1.16.0-debug.apk
```

### 登录

打开 App → 「服务器」填服务器地址（如 `matrix.qingwu.ink`、`https://matrix.org`、`http://192.168.1.10:8008`，或用户名直接写 `@user:server` 让服务器自动取域名）→ 填用户名与密码 → 登录。登录过程中按钮上会实时显示协议协商结果。

### 没有真实账号？用本地测试服务器

`tools/mock_homeserver.py` 是只依赖 Python 标准库的 Matrix 模拟服务器（`.well-known`、`versions`、密码登录、初始/增量 sync、发消息、媒体上传下载、已读、typing、公开目录、加入、邀请、建房、`pushers` 注册与向 Matrix 推送网关转发；长轮询每 50ms 检查注入队列，注入后约 50ms 下发）：

```bash
# 现代服务器（v1.1–v1.17 + 认证媒体）
python tools/mock_homeserver.py 8008 "http://127.0.0.1:8008"
# 旧版服务器（只有 r0.x + 旧媒体，验证自动降级）
python tools/mock_homeserver.py 8009 "http://127.0.0.1:8009" legacy

# 模拟器通过 adb reverse 连宿主（比 10.0.2.2 稳，不受 Windows 防火墙/代理影响）
adb reverse tcp:8008 tcp:8008
adb reverse tcp:8009 tcp:8009

# App 里登录：服务器 http://127.0.0.1:8008 或 http://127.0.0.1:8009，账号 haojiu / changting123

# 模拟「别人发来一条消息」（测未读 / 通知 / 已读 / 离线推送）：
curl -s -X POST http://127.0.0.1:8008/_mock/send \
  -d '{"room":"!lobby:10.0.2.2","sender":"@lin:10.0.2.2","body":"晚上好，群里有人吗？"}'
```

真·离线推送验证需要设备上装有 **ntfy** 等 UnifiedPush 分发器（模拟器 / 真机均可，不需要 Google 服务）。

## 目录结构

```
matrixliaot/
├─ app/
│  ├─ build.gradle.kts                      # AGP 9.5.3 + Compose + serialization
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ res/                               # 主题、自适应图标、字符串
│     └─ java/ink/qingwu/changting/
│        ├─ ChangtingApp.kt                 # Application：创建 ChatRepository 并 bootstrap
│        ├─ MainActivity.kt                 # 根路由：登录 / 首页 / 聊天 / 聊天信息
│        ├─ data/
│        │  ├─ Models.kt                    # ServerProfile / Session / RoomSummary / Message / Member / Contact / PublicRoom …
│        │  ├─ MatrixException.kt           # 错误码 → 中文文案
│        │  ├─ JsonExt.kt                   # 容错 JSON 读取扩展
│        │  ├─ MatrixDiscovery.kt           # 发现 + 版本协商
│        │  ├─ MatrixApi.kt                 # 薄 CS API 客户端（鉴权、刷新、降级、媒体）
│        │  ├─ ChatDb.kt                    # SQLite（rooms / messages / members / meta）
│        │  └─ ChatRepository.kt            # sync 循环、事件解析、发送/重试、邀请/加入、目录、图片缓存、通知分发
│        ├─ push/
│        │  ├─ PushNotifier.kt               # 通知渠道、会话通知 / 邀请、点击进房间（无前台服务常驻通知）
│        │  ├─ SyncAlarm.kt                  # 后台心跳：AlarmManager 约每分钟唤醒（无常驻通知）
│        │  ├─ SyncAlarmReceiver.kt          # 心跳接收器：拉起 sync 循环并短暂保持进程优先级
│        │  ├─ SyncWorker.kt                 # WorkManager 约 15 分钟定期兜底同步
│        │  ├─ UnifiedPushReceiver.kt        # UnifiedPush 接收端（分发器回调：新端点 / 推送消息 / 注销，可选增强）
│        │  ├─ BootReceiver.kt               # 开机 / 应用更新后自动恢复后台连接
│        │  └─ PushController.kt             # 开关通知时启停心跳与定期任务
│        ├─ ui/                             # Theme / Components / Login / Home / Chats / Contacts / Discover / Me / Chat / RoomInfo
│        └─ util/TimeFormat.kt              # 列表时间 / 聊天时间 / 相对时间 / 文件大小
├─ tools/mock_homeserver.py                 # 本地测试服务器（现代 / legacy + `/_mock/send` 注入 + pushers/推送网关转发 + 50ms 长轮询）
├─ dist/changting-1.16.0-debug.apk          # 可安装包
├─ gradle/ gradlew gradlew.bat              # Gradle Wrapper 9.6.0
├─ build.gradle.kts settings.gradle.kts gradle.properties .gitignore
└─ README.md CHANGELOG.md
```

## 已知限制（摘要）

- **1.10.0 测试版端到端加密**使用 Matrix Rust SDK 处理设备密钥和加密消息，支持加密附件。开启房间加密后无法撤销，旧消息不会自动加密。当前允许未验证设备，尚无手动设备验证、跨设备签名、密钥备份与恢复界面。换机或退出后可能无法解密历史消息。本机消息数据库仍保存解密后的内容，房间名称、头像、公告和置顶事件 ID 对服务器可见。
- **后台接收（1.4.0：没有常驻通知，也不是厂商推送）**：已去掉前台服务与常驻通知。后台在线靠**进程内长轮询 + AlarmManager 每分钟心跳**：进程活着时秒级收到（实测后台注入消息约 0.26 秒弹通知）；进程被系统回收 / 强杀 / 设备重启后，心跳在约 1 分钟内拉起进程恢复实时接收（实测杀进程后 21–31 秒恢复并送达；重启不打开 App 仅靠 `BootReceiver` 恢复，注入消息约 0.24 秒到达）。**必须知道的前提**：① Android 会冻结 / 回收缓存进程——加入「后台运行白名单」（App 首次进入会引导）后系统不会冻结后台进程，不加入时消息可能延迟到下一次心跳（最多约 1 分钟）或系统清理后更久；② 部分国产 ROM 还需用户放行自启动 / 后台运行；③ 系统设置「强行停止」后任何方案（含 FCM）都无法唤醒，重新打开一次即恢复；④ **未接厂商推送（小米 / 华为 / 荣耀 / OPPO / vivo）与 FCM**——它们才是「被强杀也秒达、系统代收」的微信级通道，需要各平台开发者账号、签名绑定与服务端网关对接，当前环境没有账号，未接。心跳使用 `USE_EXACT_ALARM`（Android 13+ 安装即授予）/ `SCHEDULE_EXACT_ALARM`（Android 12 及以下）；若系统不允许精确闹钟则退化为 `setAndAllowWhileIdle`，低电耗模式下可能被系统合并延后。
- **离线推送增强（UnifiedPush）为可选能力**：设备恰巧装了 ntfy 等分发器时自动启用（「服务器 → Matrix 推送网关 → 推送服务器 → 分发器 → 拉起长亭进程」，进程被回收也能秒收，由分发器持有一条静默常驻通知）；未装分发器不影响默认后台接收，也不会再显示「未安装分发器」之类的失败提示。
- **部署侧要求**：Matrix 服务器需允许/能访问支持 Matrix 网关的推送服务器（如 ntfy `https://ntfy.sh` 或自建 ntfy，`GET .../_matrix/push/v1/notify` 返回 `{"unifiedpush":{"gateway":"matrix"}}`）；建议服务端开启内容（`include_content`）以获得最快的推送直出通知，否则由随后的同步补发。分发器（ntfy App）自身会有一条低优先级常驻通知，且需允许其后台运行；未证实与长亭真实服务器的联调（本地 mock 已验证全链路）。
- 无静音分组、通知栏快捷回复 / 标记已读。
- **历史记录范围**：聊天页先显示最近 300 条本机事件，向上滚动可继续读取更早的本机记录。首轮同步请求 40 条。读完本机记录后可点「加载更早的消息」，也可在「聊天信息」点「加载全部」，通过 `/messages` 分页保存当前会话的可访问历史。离开页面会暂停，下次从已保存的进度继续。历史范围受服务器保留策略和权限限制。清理图片或头像缓存不会删除消息；退出登录会清除本机记录，退出群聊会移除该群的本机记录。
- **消息类型**：文字、表情、图片可发；视频/语音/文件/位置只展示卡片，不支持发送、下载与播放；支持引用回复，暂不支持线程折叠。
- **凭据存储**：token 存 SharedPreferences 明文；`usesCleartextTraffic=true`（为兼容自建 `http://` 服务器）。
- 无多账号、无消息搜索、无 release 签名配置。


## 参考的开源项目

仅借鉴思路与界面范式，**未拷贝代码、未引入其 SDK**：

- `element-hq/element-x-android`、`element-hq/element-android` / `matrix-org/matrix-android-sdk2`：原生 Android Matrix 客户端的工程形态与 Compose 页面组织（Element X 为 AGPL-3.0，仅作参考）
- `connect2x/trixnity`、`koma-im/koma`：纯 Kotlin 实现 Matrix 协议客户端/协议层的可行性参考
- `wavky/Compose-WeChatDemo`、`azrael8576/WeCompose`、`dsqrwym/WeChat_Interface`：Compose 仿微信四栏与聊天页布局、配色参考（微信绿 `#07C160`、自己气泡 `#95EC69`、聊天背景 `#EDEDED`）

## 许可

本项目为独立实现，未复制第三方源码；如需对外分发，请自行补充 LICENSE 文件。
