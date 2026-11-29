# DSH-Mizar Android

DSH-Mizar 的 Android 客户端：在手机上查看 DSH agent 的会话、读对话、发消息、回答审批与提问。
推送走 FCM（可选），通知经中继转给 Firebase；没有 FCM 配置时 App 照常可用，只是没有后台通知。

**宿主是 AGI Mizar 桌面端**（与 iOS 同一个宿主，协议 `AGI Mizar/docs/protocol-v1.md`）。
`plugin/` 里那份旧 `dsh-mizar` 插件镜像只用于本地开发宿主，不再代表生产宿主的能力。

- `mizarkit/` —— 纯 Kotlin/JVM 的协议核心：帧、状态通道、配对、连接状态机、会话投影、缓存接口、诊断。
  不带任何 Android 依赖，测试在 JVM 上秒级跑完。
- `app/` —— Compose 界面、账户登录与电脑发现、通知、Keystore 支撑的加密存储，以及首启教程 / 设置目录 /
  首页用量 / Agent 切换 / 公告与问卷。
- `localagent/` —— 实验性的本地 Agent：QuickJS 跑 iOS `LocalKernel` 的同一份 TS 内核（仅前台）。
- `plugin/` —— 旧的 `dsh-mizar` 主机插件镜像，仅供本地开发与回归。

构建环境、对真实宿主跑通链路、与 iOS 客户端的差异，见 [docs/android.md](docs/android.md)。

## 构建

需要 JDK 17 和 Android SDK（platform 36 + build-tools 36.0.0）。`app/google-services.json`
是可选的，且不提交（见 docs/android.md 的 FCM 一节）。

```sh
./gradlew :mizarkit:test            # 纯 JVM 协议测试
./gradlew :app:assembleDebug        # → app/build/outputs/apk/debug/app-debug.apk
```

对一台运行中的宿主跑一遍真实链路（宿主日志里有 `code` 和监听地址）：

```sh
./gradlew :mizarkit:hostCheck "-Pbase=http://<host>:19390" "-Pcode=<CODE>"
```

协议本身由主机插件实现，见 [DSH-Mizar](https://github.com/ShirazuNagisa/DSH-Mizar)；
中继见 [DSH-Mizar-Relay](https://github.com/ShirazuNagisa/DSH-Mizar-Relay)；iOS 客户端见
[DSH-Mizar-iOS](https://github.com/ShirazuNagisa/DSH-Mizar-iOS)。

## 许可

本项目以 **GNU General Public License v3.0**（GPLv3，SPDX：`GPL-3.0-only`）发布。
许可证全文见 [LICENSE](LICENSE)。

- `mizarkit/`、`app/` 随本仓库同许。
- `plugin/` 是主机插件 **dsh-mizar** 的镜像，**保持上游 MIT 许可**（见 `plugin/LICENSE`）；
  MIT 与 GPLv3 兼容，分发时两者各自有效。
- iOS 客户端另附一条 App Store 额外许可（GPLv3 第 7 条），因为 Apple 商店条款要求那一条；
  Android 直接分发 APK，不需要该例外。

本程序不提供任何担保，详见 GPLv3 第 15、16 条。
