<div align="center">

# Teatime

**基于自定义规则与多音源协议的 Android 极简轻量化音乐播放器**

*( Inspired by Kazumi · 放课后 Tea Time ♪ )*

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-2.3.0-7F52FF?logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20M3-4285F4)
![Player](https://img.shields.io/badge/Player-AndroidX%20Media3-00ACC1)
![Version](https://img.shields.io/badge/Version-0.2.0-E11D48)
![License](https://img.shields.io/badge/License-GPL--3.0-blue)

</div>

---

## 简介

**Teatime** 是一款面向个人学习的 Android 原生音乐播放器。借鉴 [Kazumi](https://github.com/Predidit/Kazumi) 的 **“壳与源分离”** 架构理念，致力于打造一款**无开屏广告、无社交冗余、体积极致轻盈**（Release 安装包约 **3.3 MB**，单 DEX）的纯净听歌工具。

程序本身不托管任何音频文件，所有音乐均通过统一抽象的 `MusicSource` 接口、可导入的声明式 JSON / RSS 规则或本机音频扫描实时解析播放。

---

## 核心特性

### 播放与听感
- **原生 Media3 播放内核**：基于 `ExoPlayer` + `MediaSessionService`，完整支持后台常驻、通知栏媒体卡片、锁屏封面、蓝牙/耳机线控、拔耳机自动暂停与系统音频焦点。
- **离线下载 + 边播边缓存**：
  - 支持单曲离线下载至私有目录，播放时自动优先读取离线文件实现**断网零流量秒播**。
  - 内置 Media3 `SimpleCache`（LRU 自动淘汰，可调 100MB~1GB 上限），并以曲目稳定 `uid` 作为缓存键，重复播放免重复消耗流量。
- **视频源听歌专属优化**：支持单曲**片头/片尾时间裁剪**（`ClippingConfiguration` 跳过 MV 前奏静音或结尾字幕）、倍速播放（0.75x~1.5x）与定时关闭。
- **滚动歌词**：内置 LRC 解析器，支持点击任意歌词行跳转进度与 `±0.5s` 时间轴微调；音源无内置歌词时可自动通过免费公开歌词库 **LRCLIB** 匹配。

### 多音源与类 Kazumi 规则仓库
- **内置多类型音源**：
  - **本地音乐**：基于 Android `MediaStore` 按需授权扫描本机 MP3 / FLAC / M4A / WAV。
  - **公开开放音乐源**：内置 **Audius 开放音乐 API**、**Radio Browser 全球开源音乐电台** 及公开测试源。
  - **公开音视频纯音频适配器**：支持解析 DASH 纯音频轨（不拉取视频画面）、支持多分 P / 视频合集自动检测与展开、支持粘贴 BV 号与短链解析。
- **公共规则仓库 & 多种导入方式**：
  - 支持添加任意托管在 GitHub Raw 或静态服务器上的 `index.json` 公共规则仓库 URL，一键浏览、安装与更新规则。
  - 支持直接从 URL 导入 JSON 规则或标准播客 RSS Feed，以及手动粘贴 JSON（支持 `html` CSS 选择器与 `rss` 音频订阅两种模式）。
  - 支持多源并发聚合搜索、单源错误透明提示与重试、失败自动换源与播放页手动切换音源。

### 极简 UI（去冗余 · 去广告）
- **3-Tab 克制导航**：仅保留 `曲库`（默认启动页）、`搜索`、`音源与设置`，零 Banner、零红点、零社交瀑布流。
- **国民级听歌交互**：全局悬浮 `MiniPlayerBar`（支持左右滑动切歌、点击展开全屏）、沉浸式全屏播放页（`Palette` 专辑封面动态取色渐变背景、封面/歌词双视图）、歌单完整管理（新建/重命名/删歌/歌单内多源选歌）及 **JSON 歌单备份导出/导入**。
- **主题支持**：跟随系统 / 浅色 / 深色 / 纯黑 OLED。

---

## 技术栈

| 模块 | 选型 |
| :--- | :--- |
| 语言与并发 | Kotlin 2.3 + Coroutines / Flow |
| UI 与主题 | Jetpack Compose + Material 3 + 自研轻量矢量图标集（移除 `material-icons-extended`） |
| 播放与缓存 | AndroidX Media3 (`exoplayer` / `dash` / `hls` / `datasource-okhttp` / `session`) |
| 网络与解析 | OkHttp 4 + `kotlinx.serialization` + Jsoup |
| 图片与取色 | Coil 3 + AndroidX Palette |
| 本地持久化 | Room (SQLite, 支持无损 Schema 迁移) + DataStore Preferences |
| 构建与瘦身 | AGP 9.0 + Gradle 9.3 + KSP 2.3 + R8 代码与资源裁剪 |

详细架构设计与开发路线请参阅 [PROJECT_SPEC.md](PROJECT_SPEC.md)。

---

## 公共规则仓库格式

与 Kazumi 类似，你可以将自己的规则托管在任意 GitHub 仓库并通过 Raw URL 导入到 App 的 **「音源 → 公共规则仓库」** 中。

仓库索引与单条规则示例见项目内：[rules-repo-example/index.json](rules-repo-example/index.json)。

```json
{
  "name": "我的音乐规则仓库",
  "description": "个人维护的音频规则合集",
  "rules": [
    {
      "id": "demo_rss_radio",
      "name": "示例 RSS 音乐电台",
      "version": "1.0.0",
      "author": "Community",
      "type": "rss",
      "rule": {
        "id": "demo_rss_radio",
        "name": "示例 RSS 音乐电台",
        "type": "rss",
        "baseUrl": "https://example.com/feed.xml",
        "searchUrlTemplate": "https://example.com/feed.xml"
      }
    }
  ]
}
```

---

## 本地构建

### 环境要求
- JDK 17+（推荐 JDK 17 或 Android Studio 内置 JBR）
- Android SDK Platform 36（`minSdk = 26`, `targetSdk = 36`）

### 编译命令

```bash
# 构建 Debug 包
./gradlew assembleDebug

# 构建 Release 精简包（开启 R8 裁剪，约 3.3 MB）
./gradlew assembleRelease
```

> **Release 签名配置**：在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略，请勿提交到版本库）：
> ```properties
> storeFile=your-release.jks
> storePassword=your_store_password
> keyAlias=your_alias
> keyPassword=your_key_password
> ```
> 如未配置 `keystore.properties`，`assembleRelease` 会自动回退使用本地调试签名以便快速测试安装。

---

## 免责声明（Disclaimer）

1. 本项目仅用于 **Android 原生开发、Media3 流媒体播放与多源解耦架构的个人技术学习与研究**，不提供任何音频存储、托管或分发服务。
2. 项目中涉及的所有第三方公开接口、RSS 源与用户自行导入的规则，其内容版权均归原权利人及对应平台所有。本软件仅在客户端本地解析公开流进行个人播放，不鼓励、不支持任何绕过付费墙或侵犯版权的行为。
3. 严禁将本项目用于任何商业用途或违反当地法律法规的场景。如因不当使用引发任何版权或平台纠纷，由使用者自行承担全部责任。
4. 若你喜爱某位音乐人的作品，请通过正规渠道支持正版音乐。

---

## 开源协议

本项目基于 [GNU General Public License v3.0](LICENSE) 协议开源。
