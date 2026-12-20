# 青柠音乐 · 飞牛 fnOS 应用包（.fpk）

把 `xiaocheng-music` 打包成飞牛 fnOS 原生应用：桌面有图标、应用中心可启停、数据落在应用共享目录、只通过「可访问文件」授权读取音乐目录。

> 对外显示名与图标均为**青柠音乐**（`display_name` / 桌面入口 `title` / `ICON*.PNG` / Web 端品牌与 logo / favicon）；包内 `appname` 仍是内部代号 `xiaochengmusic`（安装目录、`/var/apps/xiaochengmusic/` 日志路径都以它为准）。

## 包信息

| 项 | 值 |
| --- | --- |
| appname | `xiaochengmusic` |
| 版本 | `0.1.0`（与 `fnos/xiaochengmusic/manifest` 同步） |
| 平台 | `x86`（x86_64；内置 `x86_64-unknown-linux-musl` 静态二进制，不依赖系统 glibc） |
| 服务端口 | `58300`（`checkport=true`，启动前检查占用） |
| 运行身份 | `run-as: package`，专用用户/组 `xiaochengmusic` |
| 桌面入口 | `app/ui/config`：`type: iframe` + 固定端口 `58300` + `url: "/"`（参照 Gopeed fnOS 包写法）；`allUsers: true`（应用自带登录） |
| 数据目录 | `config/resource` 声明 data-share `xiaochengmusic`（`TRIM_DATA_SHARE_PATHS`），存 `xiaocheng.db` 与封面缓存；不可用时退回 `${TRIM_PKGVAR}/data` |
| 音乐目录 | 应用中心「青柠音乐 → 应用设置 → 可访问文件」授权；`cmd/main` 把 `TRIM_DATA_ACCESSIBLE_PATHS`（冒号分隔）转成逗号传给 `XC_MUSIC_DIRS` |
| 默认账号 | `admin` / `xiaocheng1234`（首次启动创建，仅当库里没有用户时；日志 `/var/apps/xiaochengmusic/var/info.log` 会打印一次；可用环境变量 `XC_ADMIN_USER` / `XC_ADMIN_PASSWORD` 覆盖——注意只在首次初始化生效） |
| 启动行为 | 拉起时带 `XC_SCAN_ON_START=true`（增量扫描）；ffmpeg 自动探测（`command -v ffmpeg`，找不到也不影响无损直放） |

## 目录

```
fnos/xiaochengmusic/
├─ manifest                 应用清单（INI）
├─ ICON.PNG / ICON_256.PNG  应用中心图标（64 / 256，由 scripts/make-fnos-icons.mjs 生成）
├─ app/
│  ├─ bin/xiaocheng-music   Linux 静态二进制（构建时由 scripts/build-fnos.sh 拷入，不入库）
│  └─ ui/{config, images/}  桌面入口与图标
├─ cmd/                     main（start/stop/status）+ install_*/upgrade_*/uninstall_*/config_*
├─ config/privilege         运行身份
├─ config/resource          data-share 声明
└─ wizard/                  空（暂无安装向导）
```

## 构建

在 Windows Git Bash 下（依赖 `orange-music/.toolchain/zig-x86_64-windows-0.14.1`、`orange-music/.toolchain/fnpack.exe`、rustup 1.89.0 工具链已带 `x86_64-unknown-linux-musl` 标准库）：

```bash
bash orange-music/scripts/build-fnos.sh              # 交叉编译 + 图标 + 打包
bash orange-music/scripts/build-fnos.sh --skip-build # 跳过编译，只重新打包
# 产物：orange-music/dist/xiaochengmusic_<version>_x86.fpk
```

说明：

- zig 交叉编译在沙箱里会报 `unable to build libubsan: AccessDenied`，需在非沙箱终端执行（或直接跑上面的脚本）；
- `fnpack build --nosign` 生成的是**未签名本地测试包**，只能手动安装，不能上架；
- Windows 上 fnpack 打出的 `cmd/*` 与 `app.tgz` 内文件权限是 `666`；`cmd/main` 启动时会自行 `chmod +x` 服务端二进制。若应用中心执行 `cmd/main` 报权限错误，SSH 登录设备后执行一次：
  `chmod +x /var/apps/xiaochengmusic/target/bin/xiaocheng-music /var/apps/xiaochengmusic/cmd/*`（路径以实际安装位置为准）。

## 部署到飞牛（手动安装）

1. 把 `xiaochengmusic_0.1.0_x86.fpk` 放到 NAS 能访问的位置（已同步到共享目录 `软件/小橙音乐/`）。
2. 打开「应用中心」→ 手动安装，选这个 fpk。
   - 手动安装入口默认关闭；如界面没有入口，SSH 登录 NAS 执行一次：`appcenter-cli manual-install enable`
   - 或者命令行直接装：`appcenter-cli install-fpk /vol1/.../xiaochengmusic_0.1.0_x86.fpk`
3. 安装完成后进入「应用中心 → 青柠音乐 → 应用设置 → 可访问文件」，把你存放音乐的文件夹加进去（例如飞牛音乐原来扫描的目录）。
4. 启动应用（或在应用设置里保存后重启），打开桌面「青柠音乐」图标（或直接访问 `http://<NAS IP>:58300`）。
5. 用 `admin / xiaocheng1234` 登录；进「设置 → 曲库」确认音乐目录已列出，点「扫描曲库」。
6. 排查：启动日志在 `/var/apps/xiaochengmusic/var/info.log`（含实际 data 目录、music 目录、ffmpeg 路径、首次创建的管理员账号）；也可 `appcenter-cli list` / `appcenter-cli status xiaochengmusic`。

## 已知限制（测试版）

- 暂无安装向导（wizard），账号/端口走固定默认值；
- 小爱音箱流转仅为占位入口（设置页 + 右栏按钮均提示「即将上线」）；
- 只有 x86 包；ARM 版需要另行交叉编译并改 `platform = arm`；
- 转码依赖设备上的 ffmpeg，未安装时设置页「关于」会显示「未启用」且自动转码回退会失败，仅影响直放不支持的格式。
