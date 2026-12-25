<div align="center">

# Teatime

**基于 QuickJS 插件引擎与自定义规则的 Android 极简轻量化音乐播放器**

*( Inspired by Kazumi · 放课后 Tea Time ♪ )*

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-2.3.0-7F52FF?logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20M3-4285F4)
![Player](https://img.shields.io/badge/Player-AndroidX%20Media3-00ACC1)
![Plugin](https://img.shields.io/badge/Engine-QuickJS%20Sandbox-F59E0B)
![Version](https://img.shields.io/badge/Version-0.3.0-E11D48)
![License](https://img.shields.io/badge/License-GPL--3.0-blue)

</div>

---

## 简介

**Teatime** 是一款面向个人学习的 Android 原生轻量化音乐播放器。严格遵循 [Kazumi](https://github.com/Predidit/Kazumi) 的 **“壳与源彻底分离（中立工具原则）”** 架构：
- **主程序零特定商业平台硬编码**：软件本身不托管音频、不内置任何特定商业音视频平台的抓取逻辑，仅内置本机音频扫描与完全开放的公共音频/电台源；
- **强大的外部插件扩展能力**：内置轻量级 **QuickJS 脚本沙箱**、**HTML CSS 选择器规则引擎** 与 **RSS 音频订阅引擎**，支持从外部公共仓库、URL 或本地脚本一键导入音源插件。

---

## 核心特性

### 播放与系统级体验
- **原生 Media3 播放内核**：基于 `ExoPlayer` + `MediaSessionService` + 自定义 `ForwardingPlayer`，完整支持后台常驻、**小米 HyperOS 灵动岛/超级岛**、系统锁屏媒体卡片、蓝牙/耳机线控切歌、拔耳机自动暂停与音频焦点管理。
- **离线缓存 + 边播边缓存**：
  - 支持将单曲缓存至 App 私有目录，播放时自动优先读取离线文件实现**断网零流量秒播**；
  - 内置 Media3 `SimpleCache`（LRU 自动淘汰，100MB~1GB 可调），以曲目稳定 `uid` 作为缓存键。
- **精细化听歌体验**：
  - 支持单曲**片头/片尾裁剪**（`ClippingConfiguration`）、倍速播放（0.75x~1.5x）与定时关闭；
  - 支持多分集 / 合集曲目的独立 **「上一P / 下一P」** 切换（不破坏主歌单队列）及「播完自动连播下一 P」开关；
  - 支持标准 LRC 滚动歌词（点击歌词跳转 + `±0.5s` 偏移微调）与免费公开歌词库 **LRCLIB** 自动匹配。

### 三合一插件引擎与类 Kazumi 公共仓库
- **内置中立音源**：本机 `MediaStore` 本地音乐扫描、**Audius 开放音乐 API**、**Radio Browser 全球开源音乐电台** 及内置测试示例源。
- **QuickJS 外部脚本插件 (`type: "js"`)**：
  - 每个插件运行在隔离沙箱与独立 CookieJar 中，支持单插件独立配置可选本地 Cookie / 请求头；
  - 宿主通过 `teatime` 全局对象提供 `httpGet` / `httpPost` / `md5` / `sha256` / `base64` / `parseHtml` / `setCookie` / `getCache` / `setCache` 等通用中立基础能力。
- **公共规则 / 插件仓库**：支持添加任意托管在 GitHub Raw 或静态服务器的 `index.json` 仓库地址，一键浏览、安装与更新 `js` / `html` / `rss` 插件；支持多源并发聚合搜索、单源错误透明提示与失败自动换源。

### 极简去冗余 UI
- **3-Tab 极简架构**：仅保留 `曲库`（默认启动页）、`搜索`、`音源与设置`，无开屏广告、无 Banner、无红点与社交信息流。
- **沉浸质感**：全局悬浮 `MiniPlayerBar`（左右滑动切歌）、全屏播放页 `Palette` 专辑封面动态取色渐变背景、浅色 / 深色 / 纯黑 OLED 主题、自建歌单全套管理与 JSON 备份导入导出。

---

## 技术栈

| 模块 | 选型 |
| :--- | :--- |
| 语言与并发 | Kotlin 2.3 + Coroutines / Flow |
| UI 与主题 | Jetpack Compose + Material 3 + 自研轻量矢量图标集 |
| 播放与缓存 | AndroidX Media3 (`exoplayer` / `dash` / `hls` / `datasource-okhttp` / `session`) |
| 脚本与规则引擎 | `quickjs-kt` (QuickJS 沙箱) + Jsoup (HTML/RSS 解析) + OkHttp 4 + `kotlinx.serialization` |
| 图片与取色 | Coil 3 + AndroidX Palette |
| 本地持久化 | Room (SQLite, 无损迁移) + DataStore Preferences |
| 构建与裁剪 | AGP 9.0 + Gradle 9.3 + KSP 2.3 + R8 全量混淆与资源裁剪 |

---

## QuickJS 插件开发与公共仓库规范

完整示例仓库与可运行插件见：[rules-repo-example/index.json](rules-repo-example/index.json) 与 [rules-repo-example/plugins/archive-org-music.js](rules-repo-example/plugins/archive-org-music.js)。

### 最小 JS 插件结构

```js
globalThis.teatimePlugin = {
  id: "my_public_source",
  name: "我的公开音频源",
  version: "1.0.0",
  author: "Community",
  description: "示例插件",
  supportsChapters: false, // 设为 true 时支持展开单曲关联的多章节/合集

  async searchTracks(query, page) {
    const resp = JSON.parse(await teatime.httpGet("https://example.com/api?q=" + encodeURIComponent(query)));
    const data = JSON.parse(resp.body);
    return data.items.map(item => ({
      trackId: item.id,
      title: item.title,
      artist: item.artist,
      album: item.album || "",
      coverUrl: item.cover || null,
      durationMs: item.durationMs || 0
    }));
  },

  async resolveStream(track) {
    return {
      url: "https://example.com/stream/" + track.trackId + ".mp3",
      headers: { "Referer": "https://example.com/" },
      mimeType: "audio/mpeg",
      bitrateKbps: 320
    };
  }
};
```

> 宿主对象 `teatime` 提供：`httpGet(url, headersJson?)`、`httpPost(url, body, headersJson?)`、`md5(str)`、`sha256(str)`、`base64Encode(str)`、`base64Decode(str)`、`parseHtml(html, baseUrl, cssSelector)`、`setCookie(domain, k, v)`、`clearCookies()`、`getCache(k)`、`setCache(k, v)`、`getUserHeaders()`。

---

## 本地构建

```bash
# 构建 Debug 包
./gradlew assembleDebug

# 构建 Release 精简包（开启 R8 裁剪）
./gradlew assembleRelease
```

> Release 签名：在项目根目录新建 `keystore.properties`（已被 `.gitignore` 忽略），填入 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`；未配置时自动回退调试签名。

---

## 免责声明（Disclaimer）

1. 本项目仅用于 **Android 原生开发、Media3 流媒体播放与 QuickJS 插件沙箱架构的个人技术学习与研究**，不提供任何音频托管、存储或分发服务。
2. 主程序不包含任何第三方商业平台的抓取或解析逻辑，亦不提供任何外部规则仓库地址。所有外部脚本插件与规则均由用户自行编写或导入，其内容版权及合规责任由对应插件作者与使用者自行承担。
3. 严禁将本项目用于任何商业用途或违反当地法律法规的场景。若你喜爱某位音乐人的作品，请通过正规渠道支持正版音乐。

---

## 开源协议

本项目基于 [GNU General Public License v3.0](LICENSE) 协议开源。
