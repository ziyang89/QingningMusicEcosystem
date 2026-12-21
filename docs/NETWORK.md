# 网络连接与多地址选路（0.3.0 起）

> 面向：Android / TV / 平板客户端（P4）、Web 端、排障。
> 目标：同一台服务端同时有**局域网地址**（如 `http://192.168.5.6:58300`）和**公网地址**（如 `https://nas.zhutihome.cn:58300`）时，客户端能自动发现、自动选「更快更稳」的一条，并在网络切换（Wi-Fi ↔ 蜂窝、在家 ↔ 外出）时无感回退，不需要用户手动改地址。

---

## 0. 设计原则：全自动，不交给用户设置

- **设置页不展示任何网络设置或信息卡片**（0.3.2 起连 0.3.1 的只读卡片也已移除，对普通用户没有用处）：所有地址与选路都在后台自动完成，调试统一看 `GET /api/v1/network`。
- **局域网地址**：服务端每次启动自动枚举本机网卡得出，无需配置。
- **公网地址**：**外网客户端用 DDNS 域名连上并登录（或带着有效登录态访问）时自动学会**——正常用户在外网肯定第一时间输入自己绑定的 DDNS 地址（如 `https://nas.zhutihome.cn:58300`），服务端从该请求的 `Host` 头就知道域名+端口，从连接是否 TLS 就知道 http/https，记到 `data/net.json` 的 `observedUrl`，之后 `/api/v1/network` 与 UDP 应答里都会带上这个公网端点。
- 所以只需要用户在外网**成功连上一次**：这一次之后，这台服务端的「局域网地址 + 公网地址」都对所有客户端（Web / 安卓 / 车机 / TV）可见，客户端按第 2 节自动选路。只在内网用过、从没用域名从外网连过时，公网地址为空也无妨——用户本来就在内网。
- 手动配置（`--public-url` 启动参数、`PUT /api/v1/network/settings`）仍然保留为**高级覆盖**（反向代理改写 Host、永远不从外网回连、需要固定公布某地址等场景），界面上不展示。

## 1. 服务端提供的东西

| 能力 | 位置 | 说明 |
| --- | --- | --- |
| `serverId` | `data/server_id`（首次启动生成，32 位十六进制） | 服务端的稳定身份。重装应用只要保留数据目录就不变；客户端用它确认「LAN 地址」和「WAN 地址」背后是同一台服务端，也用于多服务端切换 |
| `GET /api/v1/ping` | 免登录，响应约 76 字节 | `{ ok, serverId, ts }`，`Cache-Control: no-store`。**只用来测往返时延 + 核对 serverId**，不查库不读盘 |
| `GET /api/v1/network` | 免登录，`no-store` | `{ serverId, name, version, protocol, tls, port, discoverPort, endpoints[], ping, features[], ts }`；`endpoints` 里 **LAN 在前、WAN 在后**，客户端连上任一地址即可拿到全部地址 |
| 公网地址自动学习 | `data/net.json` 的 `observedUrl` / `observedSeenAt` / `observedHistory` | 任何**已通过鉴权**的请求（登录成功 / 带有效 token，含带 token 的 `/api/v1/network`），取其 `Host` 头 + 连接协议（TLS→`https`，否则 `http`）：仅当主机是公网可见的（排除 localhost、私网/回环/CGNAT/链路本地 IP、无点主机名、`.local/.lan/.home/.internal` 等后缀），记为该服务端**最新的**公网端点。**换域名时新地址立即生效，旧地址退入 `observedHistory`（最新在前、去重、最多 5 条）不再作为端点公布**；`observedSeenAt` 记录最近一次确认可连通的时间（同一地址重复访问时写盘节流 5 分钟）。同一主机已学到 https 不会被明文访问降级为 http；已有域名端点时不被裸 IP 覆盖；未登录请求不参与（防公网扫描器伪造 Host） |
| `PUT /api/v1/network/settings` | 管理员 | 高级覆盖（界面不暴露）：显示名 `name`、手动公网地址 `publicUrl`（优先于自动学习值；空串=回落启动参数→学习值）、`discover` 开关；写入 `data/net.json` 立即生效 |
| `GET /api/v1/network/settings` | 登录 | 当前生效值 + 自定义值 + 默认值 + `learnedPublicUrl`（自动学到的公网地址） |
| UDP 局域网发现 | 默认 UDP `58309`（`--discover-port`，0=关） | 向该端口发 `QN_DISCOVER_V1`（可单播指定 IP，也可 `255.255.255.255` 广播），服务端单播回 JSON：`{ qn:1, type:"reply", serverId, name, version, port, endpoints, ts }`，≤1200 字节 |
| CORS | `/api/*` | `Access-Control-Allow-Origin: *`，允许 `Authorization, Content-Type, Range, If-None-Match`，暴露 `ETag/Content-Length/Content-Range/Accept-Ranges`，`OPTIONS` 预检直接 204（Web 端跨地址回退用） |

启动参数 / 环境变量：

| 参数 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `--public-url` | `QN_PUBLIC_URL` | 无 | 公网地址默认值，如 `https://nas.zhutihome.cn:58300` |
| `--server-name` | `QN_SERVER_NAME` | 主机名 | 显示名默认值 |
| `--discover-port` | `QN_DISCOVER_PORT` | `58309` | UDP 发现端口；0 关闭 |

> 端点 `id` 形如 `lan:192.168.5.6` / `lan:2409:...` / `wan:nas.zhutihome.cn:58300`，可在客户端持久化里当 key 用。
> 局域网端点一律是 `http://<ip>:<端口>`：同一端口同时认 HTTP/HTTPS，LAN 走明文省握手、也避开证书只签了域名不匹配内网 IP 的问题；**公网端点必须 https**（`tls` 字段表示服务端是否已配证书）。
> 枚举网卡时会跳过回环、链路本地（169.254 / fe80）、常见虚拟网卡（docker / veth / br- / virbr / vEthernet / tailscale / tun / wg 等），IPv4 私网段排在前面，IPv6 全局 / ULA 排后。

### 手动验证

```bash
curl -s http://192.168.5.6:58300/api/v1/ping
curl -s http://192.168.5.6:58300/api/v1/network
python - <<'EOF'
import socket
s=socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1); s.settimeout(1.5)
s.sendto(b"QN_DISCOVER_V1", ("255.255.255.255", 58309)); print(s.recvfrom(2048)[0].decode())
EOF
```

---

## 2. 客户端怎么判断「局域网还是外网」、走哪条路

**不靠猜网络类型**（Wi-Fi 不代表在内网：连公司/邻居 Wi-Fi 时 NAS 仍在外网；蜂窝下也可能通过 IPv6 直连）。判断标准只有一个：**哪个候选地址的 `/api/v1/ping` 真的通、serverId 对得上、往返最快**。

### 2.1 候选地址的来源（去重后逐个探测）

1. **用户手输**的地址（只需一次：外网首次输入 DDNS 地址，或局域网输入 IP；之后不用再输）。
2. **上次成功**的端点（`lastGood`，持久化）。
3. **UDP 局域网发现**：向 `255.255.255.255:58309`（以及本机网段广播地址）发 `QN_DISCOVER_V1`，收集 0.8 秒内所有应答；`serverId` 相同者加入候选。拿到 `discoverPort` 后下一次也可定向单播。
4. **端点展开**：对任一已知可用地址请求 `GET /api/v1/network`，把返回的 `endpoints` 全部加入候选（连过 WAN 就能学到 LAN 地址，反之亦然）。
5. `endpoints` 里的 `wan` 地址 = 手动覆盖 > 启动参数 > **自动学习**（外网 DDNS 登录时服务端从 Host 记下的那个）。

### 2.2 探测（并行，不串行）

对所有候选**并行**发 `GET {base}/api/v1/ping`：

| 项 | 建议值 |
| --- | --- |
| LAN 超时 | 700 ms（同网段正常 < 10 ms，等太久没意义） |
| WAN 超时 | 2500 ms（HTTPS 还要算 TLS 握手 + 移动网络首包） |
| 成功条件 | HTTP 200 且 `serverId` == 期望的 serverId（首次绑定时以用户输入/发现应答里的为准） |
| 时延 | 对胜出者补测 2 次，取**中位数**（规避首包 TLS 建连与偶发抖动）；后续可复用 HTTP keep-alive 的连接测纯 RTT |
| 缓存 | 探测结果缓存 60 s；网络切换 / 连续失败 / 回前台立即作废重探 |

### 2.3 选路评分（稳定优先，速度其次）

```
score(ep) = rttMs + kindPenalty(ep)
kindPenalty: lan = 0, wan = 40ms（同 RTT 时倾向 LAN：不走公网、不占上行、不依赖 DDNS/端口映射）
```

- **LAN 有可用且 serverId 一致 → 走 LAN**（RTT 最小者）。LAN 正常个位数毫秒，天然胜过 WAN；即使 LAN 偶发比 WAN 慢一点，也不轻易切走（见防抖）。
- **LAN 全部失败（不在家 / 换了网段 / IPv6 没拿到）→ 走最快 WAN**。
- 同 kind 多候选（多个网卡 / 多个 IPv6）取 RTT 最小；IPv4 LAN 与 IPv6 LAN 同时可用时同分优先 IPv4（多数车机/电视只稳 IPv4 局域网）。
- 正在播放音频流时**不主动切换**；切换只在「当前端点失效」或「网络变化后重探完成」时发生。已建立的连接不打断，新请求走新端点（ExoPlayer 换 base 后 Range 续播）。

### 2.4 防抖（黏性）

- 当前端点仍然健康（最近一次探测成功）时：只有新端点 **type 更优**（wan→lan）**或** 同 type 下 RTT 比当前低 ≥ 30% 且 ≥ 5 ms 才切。
- 刚切换完 10 秒内不切回（冷却期）。
- 端点失效判定：同一端点**连续 2 次**请求失败（连接超时 / 被重置 / 5xx 网络层错误 / ping 的 serverId 变了），下一次请求前立刻重探并切到次优。

### 2.5 触发重探的时机

- **Android**：`ConnectivityManager.registerNetworkCallback` 的 `onAvailable / onLost / onCapabilitiesChanged`（Wi-Fi ↔ 蜂窝、无网 → 有网）；App 回前台 `onStart`；每 60 s 一次轻量心跳（仅前台）；请求连续失败。
- **Web**：`online/offline`、`visibilitychange`、API 网络错误计数 ≥ 2；`navigator.connection.type` 有变化时也重探（不是决定性依据）。

### 2.6 鉴权与状态

- 登录拿到的 `token` 存本地（Android：DataStore/EncryptedSharedPreferences；Web：`localStorage`），所有请求带 `Authorization: Bearer <token>`。**不要依赖 Cookie**：Cookie 绑定主机名，从 LAN IP 切到 WAN 域名会掉登录。
- 本地按 `serverId` 保存：服务端列表（名称、端点、token、最后选的端点）。`serverId` 变了 = 换了服务端，需要重新登录，不能把旧 token 发过去。
- 流媒体 / 封面 / 歌词地址全部由「当前 base」拼绝对地址（`/api/v1/stream/{id}?token=…`），切换端点后新请求自然走新 base。
- 小爱流转无需客户端干预：音箱拉流地址由服务端按自己的局域网 IP 生成。

### 2.7 伪代码（Kotlin 侧可直接照搬）

```kotlin
suspend fun pickEndpoint(candidates: List<Endpoint>, expectServerId: String, current: Endpoint?): Endpoint {
    val results = candidates.map { ep -> async { probe(ep, expectServerId) } }.awaitAll()
    val alive = results.filterNotNull()                 // 成功且 serverId 一致，带 rttMs
    if (alive.isEmpty()) error("服务端不可达")
    fun score(e: Probe) = e.rttMs + if (e.ep.kind == "wan") 40.0 else 0.0
    val best = alive.minBy { score(it) }
    val cur = alive.firstOrNull { it.ep == current } ?: return best.ep
    val betterKind = cur.ep.kind == "wan" && best.ep.kind == "lan"
    val muchFaster = best.ep.kind == cur.ep.kind && best.rttMs <= cur.rttMs * 0.7 && cur.rttMs - best.rttMs >= 5.0
    if (current == null || betterKind || muchFaster) return best.ep else return cur.ep
}

suspend fun probe(ep: Endpoint, expectServerId: String): Probe? {
    val timeout = if (ep.kind == "lan") 700L else 2500L
    return try {
        val t0 = System.nanoTime()
        val r = http.get("${ep.url}/api/v1/ping", timeout = timeout)   // 连接复用已有客户端
        val rtt = (System.nanoTime() - t0) / 1e6
        if (r.code == 200 && r.serverId == expectServerId) Probe(ep, rtt) else null
    } catch (e: Exception) { null }
}
```

请求层包装：`apiFetch(path)` 用当前端点 base 发请求；网络层失败（不是业务 4xx/5xx）时触发 `repick()` 后重试一次（仅幂等 GET；POST 仅在明确未发出/连接被拒时重试）。
401 且 serverId 未变 → 清 token 重新登录；`serverId` 变了 → 提示「这是另一台服务器」。

---

### 2.8 自动学习的完整闭环（推荐流程）

1. 用户在外网首次打开 `https://nas.zhutihome.cn:58300/`（自己绑定的 DDNS 地址）→ 登录 → 这次带有效凭证的请求让服务端把 `https://nas.zhutihome.cn:58300` 记成公网端点。
2. 之后该服务端的所有客户端（包括只在内网用 `http://192.168.5.6:58300` 连过一次、从 `/api/v1/network` 读到公网端点的客户端）都同时知道 LAN 与 WAN 两个端点，按 2.2–2.4 自动选路。
3. 新装客户端：在家 → UDP 发现或手输一次 `192.168.5.6`（之后自动）；在外 → 手输一次 DDNS 域名（之后自动）。**永远只需要一次连接信息**。
4. 换了 DDNS 域名 / 临时用公网 IP 访问过：以最近一次已登录访问的公网主机为准（域名不会被裸 IP 覆盖，https 不会被 http 降级）。

> 边界：服务端只有在**被外网用域名成功连上并鉴权**之后才知道自己的公网地址。若端口映射/防火墙有问题导致外网从来没连上过，`/api/v1/network` 只有局域网端点，需先排查外网可达性；这种情况无法靠服务端「猜」出自己的 DDNS 域名。

### 2.9 域名更换 / 旧域名到期（保持「最近可正常连接的网址」最新）

**服务端（已实现）**

- 用户换了 DDNS 域名（旧域名到期、换服务商、换二级域名）：第一次用新域名成功访问并登录（或带着有效 token 访问）时，`Host` 是新域名 → `observedUrl` **立即替换为新域名**，旧域名退入 `observedHistory`（最多 5 条，只留档不再公布）；`/api/v1/network`、UDP 发现应答里的 `wan` 端点随之变成新域名，所有客户端下次拉取/连接即切到新地址。
- 两个域名同时可用（过渡期）时以**最近一次成功连通的地址**为准；每次已鉴权访问都会刷新 `observedSeenAt`，「最近可正常连接」始终是最新事实。
- 历史与时间只在登录后的 `GET /api/v1/network/settings` 里返回（`learnedHistory` / `learnedSeenAt`），公开接口只给当前最新的端点，不广播过期域名。

**客户端约定（P4 Android 照此实现）**

1. 每个 `serverId` 持久化端点缓存：`[{ url, kind, lastOkAt, failCount }]`。每次 `/api/v1/ping` 成功（serverId 一致）刷新 `lastOkAt`、清零 `failCount`；失败累加，连续 2 次失败或超过 30 天未成功即从缓存剔除（「保持最新」）。
2. 每次连接成功后拉 `GET /api/v1/network`，**以服务端返回的端点列表为准**刷新 WAN 端点：服务端已换成新域名时，旧域名端点自然被替换；本地缓存的旧域名不会因为「曾经能用」而长期保留。
3. 旧域名过期（DNS 解析失败 / 连接超时 / 证书错误）→ 该候选探测失败，按 2.4 自动切到其他候选（LAN 或缓存里仍有效的地址）；用户重新输入新域名后一次登录成功即恢复，并把新域名并入缓存。
4. **安全**：探测 `/api/v1/ping` 返回的 `serverId` 不匹配时，**绝不能**把 Bearer token 发给该地址，并立即从缓存删除该端点——旧域名到期后被他人抢注时，客户端不会把登录凭证送给抢注者（HTTPS 证书报错也会拦住；LAN 的 http 端点同样靠 serverId 校验）。
5. 端点缓存只是加速与兜底：任何一次 `/api/v1/network` 成功返回后都以服务端为准，本地不保留不在服务端列表里的 WAN 地址。

## 3. 场景推演

| 场景 | 探测结果 | 选择 |
| --- | --- | --- |
| 手机在家 Wi-Fi，NAS 局域网正常 | LAN 3 ms ✓，WAN 通过 DDNS 也能通（可能 30 ms+） | LAN |
| 手机在外用蜂窝 | LAN 700 ms 超时，WAN ✓（IPv6 直连 / 端口映射；该公网地址来自此前外网登录时服务端自动学习） | WAN |
| 从家出门，Wi-Fi 断开切蜂窝 | 网络回调 → 重探：LAN 失败，WAN ✓ | 切 WAN（当前端点失效，立即切，不受冷却期限制） |
| 回家连上 Wi-Fi | 网络回调 → 重探：LAN ✓ 且为 wan→lan 升级 | 切回 LAN |
| NAS 的 IPv6 在局域网不可达（部分路由器不发前缀） | IPv4 LAN ✓，IPv6 LAN ✗ | IPv4 LAN |
| 连到别人家 Wi-Fi，对方也有青柠音乐 | 发现应答的 serverId 不同 / 未配置 → 不作为候选 | 自己的 WAN |
| 公网端口映射挂了，人在外面 | LAN 超时，WAN 超时 | 报「无法连接」，提示检查地址/DNS；保留上次配置不丢 |
| 旧域名到期，换新 DDNS 域名 | 新域名首次登录成功 → 服务端立刻换到新域名并留档旧域名；客户端以 `/api/v1/network` 为准剔除旧域名 | 新域名；若旧域名被抢注，ping 的 serverId 不匹配 → 拒绝且不发 token |

## 4. 安全与限制

- `/api/v1/ping`、`/api/v1/network` 免登录：只暴露 serverId、显示名、版本与端点地址，不含曲库/账号信息；UDP 发现同理。不想暴露局域网地址可在设置里关闭「局域网自动发现」并清空公网地址；公网只需映射 58300 一个端口（HTTP/HTTPS 同端口）。
- CORS `*` + Bearer：不依赖 Cookie，跨源页面拿不到用户 Cookie；Cookie `SameSite=Lax` 本来就阻止跨站 POST 携带。
- LAN 端点走 HTTP 明文：局域网内可被嗅探（与绝大多数 NAS/投屏协议一致）；公网一律 HTTPS。
- UDP 广播在部分企业 Wi-Fi / 开启了 AP 隔离的网络不通：不影响，回退到「WAN 地址 → `/api/v1/network` 拿 LAN 地址」或上次成功端点。
- 多台同网段青柠音乐服务端：发现应答按 `serverId` 区分，客户端只保留用户选中的那台。

## 5. 尚未实现 / 后续

- Android 客户端选路模块（P4 按第 2 节实现，可直接移植 2.7 的伪代码）。
- mDNS（`_qingning._tcp.local`）：目前用 UDP 广播替代，Android 上广播监听比 NsdManager 更可控；需要时可再加一层。
- Web 端运行时跨地址回退：服务端 CORS 已就绪、token 已在 localStorage，但页面自身从哪个地址加载就固定在那个源；页面加载后若该地址失联，可按第 2 节用 `fetch(其他端点 + /api/v1/ping)` 探测并切换（尚未在前端接线）。
- `/api/v1/network` 对未登录请求也返回局域网 IP 与已学到的公网域名：如需收紧可改为仅对私网来源或已登录请求返回端点明细。
- 设置页不提供网络卡片（0.3.2 起移除）；`PUT /api/v1/network/settings` 只作为高级覆盖保留。
- 自动学习对外只公布「最近一次已登录/已鉴权访问成功的公网地址」一个值；历史（最多 5 条）只在需要登录的 `/api/v1/network/settings` 里可见，方便排查换域名过程。
