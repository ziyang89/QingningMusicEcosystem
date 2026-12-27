# qn-client · 青柠音乐生态版共享 Kotlin 客户端模块

> 面向：TV / 平板 / 车机 / 手机（Android）与桌面端共用的**纯 JVM Kotlin 库**（不依赖 Android SDK、不依赖 `org.json`）。
> 目标：把「与界面无关」的服务端交互逻辑收口到一处——青柠音乐服务端单后端（已移除飞牛 NAS 双后端）、多地址选路、会话与缓存、转码策略、统一错误分类。
> 上层 Compose 界面、Media3 播放器、ViewModel 只面向本模块，换端只换界面壳。

## 状态（2026-12-27，随 Android 2.0.5 使用）

| 模块 | 文件 | 状态 |
| --- | --- | --- |
| 统一模型 | `Models.kt` | ✅ `Track / Album / Artist / Endpoint / ServerInfo / SearchResult / TrackPage` |
| 后端接口 | `MusicBackend.kt` | ✅ 单后端抽象（只有 `QnBackend` 一个实现），上层与单测解耦 |
| 青柠服务端后端 | `QnBackend.kt` | ✅ `/api/v1` 全量对接：登录、曲库（含 `q` 拼音过滤）、搜索（`type/page/size/total`）、专辑、艺术家、歌词、收藏、历史、原始流 / 封面 / progressive 转码直链、`/api/v1/network`、`/api/v1/health` 探测、小爱流转 `cast*`、歌单 CRUD / 加歌 / 移出 / 重排（`playlists*`）、自助改密 `changePassword`、扫码登录撤销 `qrLoginRevoke` / 统一接管 `connectWithLoginToken`、单曲按需补全 `enrichTrack`（`POST /api/v1/tracks/{id}/enrich`，返回 `TrackEnrich`） |
| 多地址选路 | `QnRouter.kt`（`RouteSelector` + `QnRouter`）、`UdpDiscovery.kt` | ✅ 按 `docs/NETWORK.md` §2：并行 ping、serverId 校验、RTT + WAN 40ms 惩罚评分、LAN 优先、30%/5ms 迟滞、10s 冷却、60s 缓存、胜出者补测中位数、UDP 58309 发现、`/api/v1/network` 端点展开与换域名剔除、连续 2 次失败剔除 + 重选、30 天过期、按 serverId 持久化端点缓存 |
| HTTP / 鉴权 | `Http.kt` | ✅ 信任自签证书（仅用户输入的地址）；`raw` 不带任何凭证（探测 / 健康检查）；`api` 拦截器改写虚拟媒体域名 `qn-media.qingning.local` → 当前端点并附带 `Authorization: Bearer` |
| 错误映射 | `Errors.kt` | ✅ `QnException(kind, httpStatus, code, message)`；与 `docs/API.md` §0 错误码表一一对应（40100 Unauthorized、40900 Conflict、42900 RateLimited、50100 TranscodeDisabled、50300 Busy、50200 Upstream…） |
| 转码策略 | `TranscodePolicy.kt` | ✅ 直放格式集合；ALAC/APE/WavPack/DSD/Musepack → `flac → mp3 320 → mp3 128` 逐级降级；`transcodeUrl()` |
| 曲库快照 | `LibraryCache.kt`（`LibraryCacheCodec`） | ✅ 版本化 JSON 快照（`VERSION=1`）；键 = `qn:<serverId>`（端点切换不失效）；写临时文件再改名；版本 / 键 / 数量校验 |
| 会话存储 | `SessionStore.kt` | ✅ 接口 + `InMemorySessionStore`；**Android 端用 EncryptedSharedPreferences / DataStore 实现接口**（密码永不落盘） |
| 小爱音箱流转 | `Models.kt` / `QnBackend.kt` | ✅ `CastState / CastLive / CastPushResult / CastLast / CastStatusInfo / CastLock` 模型 + `castStatus / castLive / castPlay / castPause / castResume / castStop / castVolume`（`/api/v1/cast/*`；409 占用冲突映射为 `ErrorKind.Conflict` 并原样带回占用者文案；`castVolume` 0–100 钳制后提交并返回服务端确认值） |
| 扫码登录 | `QrConnect.kt`（`QrLoginCode`） / `QrDecoder.kt` | ✅ 服务端 0.3.12 扫码登录：二维码内容 `qingning://login?code=<32 位十六进制登录码>`（纯 ASCII，不含账号密码）；`QrLoginCode.encode / parse / normalize`（只认 `qingning://login`，拒绝旧的 `qingning://connect` 地址码与任意其他二维码）；`QrDecoder.decodeLuma` 用 ZXing core 3.5.3 解相机亮度帧（含反色）；`QnBackend.qrLoginCreate / qrLoginPoll / qrLoginScan / qrLoginApprove / qrLoginDeny / qrLoginRevoke` 与 `QrLoginCreate / QrLoginScan / QrLoginAction / QrLoginPoll`（含 `username`）模型；`QrLoginFlow.kt` 为 TV / 平板 / 车机共用轮询流程（本地到期兜底自动换新码、到期或取消时撤销旧码、网络抖动不丢码）；发起端接管会话：`QnBackend.loginWithToken(base, token)`（bind / 刷新 `/network` 端点 / 写 token / 选路 / 落盘，与密码登录收尾一致）+ `connectWithLoginToken(base, token)`（候选地址规范化 → 探测服务端 → 接管会话，各端 `Repository.connectWithToken` 统一调用） |
| 分页 / 流转停止 | `LibraryPaging.kt` / `CastStop.kt` | ✅ 五端统一分页拉取 `loadAllTrackPages`（失败显式抛错并回滚，不写不完整快照，无固定页数上限）；`stopCastWithTimeout` 流转停止带超时，明确区分 `Stopped / Failed / Timeout`（超时 5 秒） |
| 单元测试 | `src/test/...` | ✅ 74 项（`RouteSelectorTest` / `QnRouterTest` / `QnBackendTest` / `HttpTest` / `TranscodePolicyTest` / `LibraryCacheTest` / `QrLoginTest` / `QrLoginFlowTest` / `LibraryPagingTest` / `QnFavoritePagingTest` / `CastStopTest`；JVM + MockWebServer）：选路评分/迟滞/冷却/剔除、UDP 合并、换域名、换服务端检测、端点失效重选重试、登录顺序（换服务端不误清新 token）、错误码映射、拼音 `q` 透传、媒体域名改写、小爱流转（状态/实时/推送/冲突/控制）、快照版本与键校验、歌单 / 改密接口、扫码登录码解析（拒旧地址码 / 恶意内容）与真实 QR 亮度帧解码（含反色）、扫码登录六个接口（入参 / 出参 / 404 映射、approved 带 user.username、DELETE 撤销）、`loginWithToken` 接管会话（Bearer 生效、空参拒绝） |

**现状**：1.0.0 已发布，当前随 Android 五端 2.0.5 使用（歌词长行换行、歌词 / 封面统一由服务端提供）；原 M3「Rust `qn-core` 重构」已于 2026-12-25 取消，五端继续以本模块作为 Kotlin 逻辑共享层（`qn-qr-ui` 共享扫码 UI），后续按需补充（跨语言一致性测试向量列入 M7 backlog）。

### Android 接入参考（tv-app 1.8.1 / pad-app 1.0.5 已落地）

1. `settings.gradle.kts`：`includeBuild("…/orange-music/clients/android/qn-client") { dependencySubstitution { substitute(module("com.qingning.eco:qn-client")).using(project(":")) } }`；`app/build.gradle.kts`：`implementation("com.qingning.eco:qn-client:0.1.0")`。
2. `SessionStore` / `EndpointStore` 的 SharedPreferences 实现（参考 tv-app `data/PrefsStores.kt`）：会话表按 serverId 存 host/user/token/serverId/serverName/endpoints/currentUrl（密码不落盘），端点缓存表按 `ep:<serverId>` 存 `List<CachedEndpoint>`；旧版会话表一次性迁移。
3. `QnRouter(store = PrefsEndpointStore(ctx), onPersist = { 写回会话 }, onServerChanged = { qn.clearToken() })` → `QnBackend(router)`；连接时先 `QnBackend.probeHealth(QnBackend.candidateBase(input))` 确认是青柠服务端，再 `qn.configure(base, null)` + `qn.login(...)`。
4. 媒体通道（ExoPlayer OkHttpDataSource / Coil / 下载缓存）共用一个拦截器客户端：`MEDIA_HOST` 改写为 `qn.host`，并加 `Authorization: Bearer <qn.token>`。
5. 曲库快照用 `LibraryCacheCodec`（键 `LibraryCacheCodec.keyOf(serverId, host)` → `qn:<serverId>`），保存 / 清理时顺手删旧文件。
6. `ConnectivityManager.NetworkCallback.onAvailable` 与 `Activity.onStart` 调 `qn.onNetworkChanged()`（后台协程，不阻塞）。

## 设计要点

1. **选路不靠猜网络类型**：判断标准只有一个——哪个候选地址的 `/api/v1/ping` 真的通、`serverId` 对得上、往返最快。`RouteSelector` 是纯函数（时钟 / 探测结果注入），`QnRouter` 负责并发探测、缓存与回调。
2. **serverId 安全边界**：serverId 不一致的端点不会被选为当前端点，`QnBackend` 的请求只会发往 `router.baseUrl`（即校验过的端点）；`/api/v1/network` 返回不同 serverId 时触发 `onServerChanged`（上层必须丢弃旧 token）。
3. **媒体地址与端点解耦**：`Track.streamUri / coverUri`、`QnBackend.streamUrl / coverUrl / transcodePlayUrl` 一律是虚拟域名 `http://qn-media.qingning.local/...`，由 `QnHttp.api` 拦截器改写到当前端点——选路切换后无需重建 Track / 重建播放列表。
4. **只读 GET 重试**：`GET` 网络层失败（IO 异常 / 5xx 无信封）→ `router.onRequestFailure` → `repickOnFailure()` 选出新端点 → 重试一次；`POST/PUT/DELETE` 不自动重试（避免重复收藏 / 重复记录历史）。
5. **无 Android 依赖**：JSON 用 `kotlinx.serialization`，HTTP 用 OkHttp，协程用 `kotlinx-coroutines-core`；同一份字节码可供 Android 与桌面 JVM 使用（Windows 端最终采用 Rust + Tauri 2，未复用本模块）。

## 目录

```
clients/android/qn-client/
├─ build.gradle.kts / settings.gradle.kts / gradle.properties / gradlew(.bat)
└─ src/
   ├─ main/kotlin/com/qingning/eco/client/
   │  ├─ Models.kt  Json.kt  Errors.kt  Http.kt
   │  ├─ MusicBackend.kt  QnBackend.kt
   │  ├─ QnRouter.kt  UdpDiscovery.kt
   │  ├─ LibraryPaging.kt  CastStop.kt
   │  ├─ QrConnect.kt  QrDecoder.kt  QrLoginFlow.kt
   │  └─ TranscodePolicy.kt  LibraryCache.kt  SessionStore.kt
   └─ test/kotlin/com/qingning/eco/client/
      ├─ RouteSelectorTest.kt  QnRouterTest.kt  QnBackendTest.kt
      ├─ HttpTest.kt  TranscodePolicyTest.kt  LibraryCacheTest.kt
      ├─ QrLoginTest.kt  QrLoginFlowTest.kt
      └─ LibraryPagingTest.kt  QnFavoritePagingTest.kt  CastStopTest.kt
```

## 构建与测试

需要 JDK 17（Windows 本地：`JAVA_HOME=.../.toolchain/jdk-17.0.21.1+2`）：

```bash
cd clients/android/qn-client
./gradlew test          # 74 项 JVM 单测（MockWebServer，不需要 Android SDK / 模拟器）
./gradlew build         # 编译 + 打包 jar
```

依赖：OkHttp 4.12.0、kotlinx-coroutines-core 1.9.0、kotlinx-serialization-json 1.7.3、zxing core 3.5.3（`implementation`，仅 `QrDecoder` 内部使用）；测试：JUnit 4、MockWebServer、coroutines-test。

## 在 Android 工程里接入

方式 A（推荐，源码级共享，改 qn-client 立即生效）：

```kotlin
// settings.gradle.kts
includeBuild("../../orange-music/clients/android/qn-client") {   // 路径按实际仓库位置
    dependencySubstitution {
        substitute(module("com.qingning.eco:qn-client")).using(project(":"))
    }
}
// app/build.gradle.kts
implementation("com.qingning.eco:qn-client:0.1.0")
```

方式 B：`./gradlew publishToMavenLocal` 后在各端 `mavenLocal()` 引用（需在 build.gradle.kts 加 `maven-publish` 插件）。

### 最小用法

```kotlin
val store = MyAndroidSessionStore(context)                       // SessionStore 的 Android 实现
val endpointStore = MyEndpointStore(context)                     // EndpointStore 的 Android 实现
val router = QnRouter(store = endpointStore, onPersist = { save() }, onServerChanged = { dropToken() })
val qn = QnBackend(router)

// 1) 连接（只支持青柠音乐服务端）
val base = QnBackend.candidateBase(input)                        // 缺协议补 http、缺端口补 58300
require(QnBackend.probeHealth(base)) { "未找到青柠音乐服务端" }
qn.configure(base, null)
val token = qn.login(user, password, store.deviceId())           // 登录后自动拉 /api/v1/network + 选路

// 2) 使用（只面向 MusicBackend）
val tracks = qn.tracks(1, 500)
val hit = qn.search("zjl", type = "tracks", page = 1, size = 20) // 拼音 / 首字母
val lrc = qn.lyric(trackId)
val stream = qn.streamUrl(trackId)                               // 虚拟域名，交给 ExoPlayer / OkHttp（同一个 api client）

// 3) 网络变化（ConnectivityManager 回调 / 回前台）
lifecycleScope.launch { qn.onNetworkChanged() }

// 4) 转码降级
if (TranscodePolicy.needsTranscode(track.codec)) {
    var tier = TranscodePolicy.nextTier(null)
    while (tier != null) {
        val url = qn.prepareTranscode(track.id, tier.codec, tier.bitrate)
        if (tryPlay(url)) break
        tier = TranscodePolicy.nextTier(tier)
    }
}
```

> 播放器 / 封面加载请使用 `QnHttp.api(auth, raw)` 同一套拦截器（或在 ExoPlayer 的 OkHttpDataSource 里注入同样的 header 与媒体域名改写），否则虚拟域名无法解析。
