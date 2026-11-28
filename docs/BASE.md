# 底包说明

## 来源

- 仓库：https://github.com/GrapheneOS/Camera.git
- 分支：main
- 克隆到的提交：`040abf703521b76d73237bcc3ee8a0d5e171998a`
  （`040abf70 increment version to 95`，已验证与任务给的提交号一致）
- 本地目录：`~/workspace/projects/film-camera/base/`

## 协议：MIT（已核实）

`base/LICENSE` 全文是标准 MIT 文本，版权方 GrapheneOS（Copyright © 2021-2025）。
允许使用、复制、修改、合并、发布、分发、再授权、销售，条件只有一个：
所有副本或实质部分都要保留版权声明和本许可声明。

对本项目的意义：可以自由魔改，改完也不强制开源（与 GPL 底包不同）。
改动后仍需在 App 内/关于页保留 GrapheneOS 的版权声明。

## 底包本身（克隆时的状态，只读核实）

- 语言/框架：Kotlin + CameraX（`androidx.camera`），AppCompat + Material
- 包名：`app.grapheneos.camera`（namespace 同名）
- `compileSdk = 37`，`buildToolsVersion = "37.0.0"`，`ndkVersion = "30.0.16248370"`
- `minSdk = 29`，`targetSdk = 37`，`versionCode = 95`，`versionName = "95"`
- debug 构建带 `applicationIdSuffix = ".dev"`，应用名 "Camera d"
- 依赖：CameraX、ZXing（扫码）、appcompat/material/constraintlayout/core-ktx
- Java toolchain 17

## 已知构建注意点（待构建时验证）

- 本机 SDK 目前是 platform 35 + build-tools 35.0.0，底包要求 compileSdk 37 /
  build-tools 37.0.0，编底包原样可能需要先装 SDK 37 或下调目标版本。
- 构建方法见小米小组件工程的 `docs/BUILD.md`（java shim + TLS 1.2 + truststore，
  代理密码现解析现用，不写进文件）。

## 构建记录（2026-11-27）

- **SDK 37 的处理（最终）**：官方稳定仓库 `repository2-1.xml` 里没有
  `platforms;android-37`（最新稳定平台是 android-36）；先用 curl 装了
  SDK 36 并把 fork 下调到 36，但 `androidx.core:core-ktx:1.19.1` 要求
  compileSdk ≥ 37，36 编不过。最终用 sdkmanager 的 canary 频道
  （`--channel=3`）装了 `platforms;android-37.2`（`platform-37.2_r02.zip`）
  和 `build-tools;37.0.0`，fork 恢复上游数值
  compileSdk/targetSdk/buildTools = 37 / 37 / 37.0.0。sdkmanager 要走代理：
  `JAVA_TOOL_OPTIONS` 传代理账号密码 + `--proxy=http --proxy_host=… --proxy_port=3128`。
  （两个 zip 解压后里面都多一层目录，`platform-36/android-36/`、
  `build-tools/android-16/`，要把内层文件移到上一层才是正确布局；sdkmanager
  安装的没有这个问题。）
- **Gradle 9.9.2**：底包 AGP 9.5.3 需要 Gradle 9.x，已用 curl 下载
  `gradle-9.9.2-bin.zip`（sha256 与 wrapper 的 `distributionSha256Sum` 一致）
  解压到 `~/workspace/android-tools/gradle-9.9.2/`，直接用它编，不走 wrapper。
  （注意：不要把大文件解压到 `/tmp`，它是 512M 的 tmpfs，会满。）
- **出口 CA 轮换导致 PKIX 失败**：`~/workspace/.gradle/hatch-truststore.jks`
  里旧的 Hatch Egress CA（指纹 `9A:B5:…`）已过期失效，Java 报
  `PKIX path validation failed: signature check failed`，Gradle 表现为
  “插件找不到”。处理：从 `/run/hatch/egress-tls/ca-bundle.pem` 里找出当前
  的 Hatch Sandbox Egress CA（指纹 `78:83:0B:36:…`），用 JDK cacerts 重建
  truststore 并重新导入，Java 直连 probe 验证 200 后构建恢复。
  **以后 Gradle 再报“找不到插件/依赖”，先查 truststore 里的 CA 指纹
  是不是和当前 bundle 里的一致。**
- **Gradle 9 不再把命令行 `-D` 代理转发给守护进程**：`~/workspace/.gradle/init.d/egress-tls.gradle`
  已扩展，在 init 脚本里从 `https_proxy` 环境变量现解析现设代理
  （密码不写文件），构建命令里不再需要传一长串 `-Dhttp.proxy…`。

## 状态（2026-11-27）

- 克隆完成，协议已核实为 MIT，文档已写。
- **构建被拦下**：克隆结果触发了执行风险检查，在得到 lin 的明确放行之前，
  不能对底包代码执行构建、运行或 git 操作。放行后按下面顺序做：
  1. 先把底包原样编出来（`./gradlew assembleDebug`），验证环境；
  2. 再按 `docs/V1.md` 做 v1 改动。
