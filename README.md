# WearFile（氢文件）

专为 Wear OS 智能手表打造的轻量级文件管理器，使用 Kotlin 与 Jetpack Compose 构建，支持 Android 8.0+（Wear OS），适配圆屏与方屏设备及表冠旋转交互。

## 主要功能

- **本地文件管理**：目录浏览、快速搜索、多选复制 / 移动 / 删除 / 重命名、排序与分类视图，支持 ZIP / TAR / 7Z / RAR 等常见压缩包浏览与解压。
- **多媒体与阅读**：内置图片查看器、音乐播放器（支持 LRC / TTML 歌词与封面）、视频播放器（基于 ijkplayer）、文本查看器以及 EPUB / 漫画阅读器。
- **无线文件传输**：
  - **互传联盟（MTA）**：支持手机与手表间 Wi-Fi 直连高速互传。
  - **LocalSend**：局域网跨平台点对点文件互传。
  - **局域网网页传输**：手表开启本地 HTTP 服务，手机或电脑浏览器扫码即可上传与下载。
  - **SFTP / SSH 远程文件**：连接远程主机进行目录浏览、上传与下载。
- **网盘与直链下载**：
  - 支持百度网盘、夸克网盘扫码登录、目录浏览与文件下载。
  - 支持分享口令与直链识别下载，并支持自定义解析 API。

## 本地构建

环境要求：JDK 17、Android SDK 36、Gradle 8.9。

```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

### 构建说明

- 默认仅打包 `armeabi-v7a`；如需构建其他 ABI，可通过 `-Pwearfile.abis=arm64-v8a` 指定（`ijkplayer` 原生库默认仅提供 `armeabi-v7a`）。
- Release 签名会优先读取项目根目录下的 `keystore.properties`（或环境变量 `WEARFILE_KEYSTORE_PATH`、`WEARFILE_KEYSTORE_PASSWORD`、`WEARFILE_KEY_ALIAS`、`WEARFILE_KEY_PASSWORD`）；未配置时自动回退为 debug 签名。
- `server/baidu/` 提供可选的百度网盘 OAuth Device Code 中继服务参考实现，可使用以下命令运行单元测试：

```sh
python3 -m unittest discover -s server/baidu -p 'test_*.py' -v
```

## 开源许可与致谢

本项目集成的部分组件采用 GPL-3.0 协议，发布与二次分发请遵守 **GPL-3.0** 许可条款。

- [Orbit](https://github.com/PianoEthan/Orbit) / ijkplayer：视频播放模块（GPL-3.0 / LGPL-2.1+，详见 `ijkplayer-java/LICENSE-Orbit-GPL-3.0`）
- [miwearhaptics](https://github.com/Star-ZER0/miwearhaptics)：手表触感反馈模块（LGPL-3.0，详见 `miwearhaptics/LICENSE`）
- 其他开源依赖：Jetpack Compose for Wear OS、OkHttp、sshj、Apache Commons Compress、XZ for Java、zip4j、junrar、jsoup、ZXing 等。
