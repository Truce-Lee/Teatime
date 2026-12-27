<div align="center">

# Teatime

**基于 QuickJS 插件引擎与自定义规则的 Android 极简轻量化音乐播放器**

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-2.3.0-7F52FF?logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20M3-4285F4)
![Player](https://img.shields.io/badge/Player-AndroidX%20Media3-00ACC1)
![Plugin](https://img.shields.io/badge/Engine-QuickJS%20Sandbox-F59E0B)
![Version](https://img.shields.io/badge/Version-0.4.0-E11D48)
![License](https://img.shields.io/badge/License-GPL--3.0-blue)

</div>

---

## 简介

**Teatime** 是一款面向个人学习的 Android 原生轻量化音乐播放器。播放器与音源相互独立，用户可按需添加音源：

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
  - 支持歌词自动匹配、手动选版与本地 LRC / TXT 导入，按曲目保存绑定和时间偏移。

### 插件引擎与公共仓库
- **内置中立音源**：本机 `MediaStore` 本地音乐扫描、**Audius 开放音乐 API**、**Radio Browser 全球开源音乐电台** 及内置测试示例源。
- **QuickJS 外部脚本插件 (`type: "js"`)**：
  - 每次调用使用独立的 QuickJS 上下文，每个插件维护自己的 CookieJar；用户 Cookie 仅授权给一个明确指定的 HTTPS 主机；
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

## 歌词匹配

点击全屏播放器的封面或歌词图标 → **歌词匹配**。即使已有歌词，也可以编辑或互换歌名和歌手，按来源、时长、类型与匹配分选版，确认后会在本机保存副本。也可以导入有权使用的 LRC / TXT（最大 512 KiB，UTF-8、带 BOM 的 UTF-16 或 GB18030；解码为 UTF-8 后同样受大小限制）。导入成功会替换本曲现有绑定，不依赖原文件持续授权。

- 自动顺序：手动绑定 → 自动缓存 → 音源自带 → LRCLIB 与已启用的歌词插件。直播不自动查词。关闭「音源与设置 → 在线歌词匹配」后仍可使用绑定、缓存和离线示例。在线时第三方歌词插件可收到歌名、歌手、专辑及原始/裁剪时长，不会获得本地文件路径。
- 匹配分按歌名、歌手、时长、专辑和版本计算，分数不是概率。90 分以上自动采用；75–89 分需领先至少 10 分。版本冲突、时长明显不符或只有歌名且无可靠时长时，留给用户选择。
- 同步歌词支持多时间标签、同一时间双语合并和 `[offset:...]`。点击行跳转，`±0.5s` 调整，点中间的秒数归零；正偏移表示提前显示。裁剪后可在匹配面板切换「从裁剪起点计时」。纯文本不自动滚动。
- Room v3 按 `sourceId:trackId` 保存。自动缓存有效期 30 天，最多 250 条；清除全部自动缓存不删除手动绑定或偏移。解除绑定会移除该曲的本地歌词副本，原文件不受影响。歌词及偏移不进入歌单 JSON 备份。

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

### 可选歌词能力

已有音源仍可实现 `getLyric(track)` 返回 LRC 或纯文本。独立歌词插件可使用以下 `.js` 结构；若同时提供音频则将 `audio` 设为 `true`。纯歌词插件不会参与歌曲搜索或换源。直接嵌入 `SourceRule` JSON 时，对应字段为 `supportsAudio` 和 `supportsLyrics`。

```js
module.exports = {
  id: "local_lyric_fixture", name: "歌词接口演示",
  capabilities: { audio: false, lyrics: true },
  async searchLyrics({ title, artist, album, durationMs, clipDurationMs }) {
    if (title !== "接口测试") return [];
    return [{ id: "fixture-1", title, artist, album, durationMs }];
  },
  async resolveLyrics(candidate) {
    return candidate.id === "fixture-1" ? "[00:01.00]测试行" : null;
  }
};
```

候选需要字符串 `id`、`title`，可选 `artist`、`album`、`durationMs`（毫秒）、`instrumental`、`syncedLyrics` 或 `plainLyrics`。有正文或标记纯音乐时不再调用 `resolveLyrics`；否则该方法返回文本或 `null`。每次执行使用新 VM，不要依赖上一次调用的 JS 全局变量。

## 插件授权与迁移说明

- **升级前请确认可以重新登录音源。** 旧版 Cookie 没有绑定域名，首次运行新版会清除旧授权。对可信插件，在「音源 → 钥匙」填写准确主机名（例如 `api.example.org`）和 Cookie。仅匹配 HTTPS 默认端口，不包含其他端口、子域名和 CDN。插件更新或移除会撤销授权。
- `getUserHeaders()` 为兼容旧脚本保留，固定返回 `"{}"`；不要依赖脚本读取用户 Cookie。脚本仍能读取授权请求的响应内容，也能主动发起网络请求。不要导入不可信的插件或仓库。JS 执行上下文不是独立进程，协程超时不保证强制中断同步脚本。
- 每次 JS 调用的 VM 内存限制为 32 MiB，检查插件元信息时为 16 MiB。每次调用最多发起 24 次宿主 HTTP 请求，单次响应最多 4 MiB。插件可以通过曲目 `extras.isLive = "true"` 标记直播。
- 下载只使用所选原音源，不会静默换歌。直播和 HLS/DASH 暂不支持离线下载。单文件上限 512 MiB，传输最长 15 分钟；在下载中再次点击下载按钮可取消。
- 收藏和歌单仍兼容 v1 备份；忽略设备文件路径和下载状态，仅迁移允许的扩展字段。部分依赖自定义 `extras` 的插件可能需要重新搜索曲目。备份仍可能包含音源标识、网页及订阅 URL，不要公开包含私人订阅信息的备份。

## 本地构建

```bash
# 编译 Debug 和 Android 测试 APK，执行 JVM 测试与完整 Lint
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest

# 仅在专用测试模拟器上执行（会安装并清理测试包）
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest

# 构建 Release 精简包（开启 R8 裁剪）
./gradlew assembleRelease
```

> Release 签名：在项目根目录新建 `keystore.properties`（已被 `.gitignore` 忽略），填入 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`；未配置时会拒绝打包 Release，不会使用调试证书。

---

## 自动化验证

Windows PowerShell 使用 `./gradlew.bat`。运行设备测试前，先用 `adb devices` 确认专用模拟器的序列号，并用 `$env:ANDROID_SERIAL = "emulator-5554"` 选择实际测试目标。不要在存有重要数据的设备上运行安装或清理任务。

- `app/src/test`：队列、章节、搜索取消与超时、自动换源、下载文件、备份、Cookie、HTML/RSS、仓库协议、歌词匹配评分、模拟 HTTP、LRC 解析与时间轴。测试使用本地夹具，不访问真实音乐服务。
- `app/src/androidTest`：在 Android 上运行 Room 数据迁移、事务回滚、合并导入、歌词绑定/缓存/切歌取消、QuickJS 歌词插件及异步调用和 Media3 本地静音播放切换测试。
- 报告：`app/build/reports/tests/testDebugUnitTest/index.html`、`app/build/reports/lint-results-debug.html`。Room 结构快照在 `app/schemas/`，数据库结构变更需提交对应快照和迁移测试。
- `.github/workflows/checks.yml` 在 PR 和主分支推送时运行；发布工作流复用同一组检查。正式发布还需配置 `KEYSTORE_BASE64`、`TEATIME_STORE_PASS`、`TEATIME_KEY_ALIAS`、`TEATIME_KEY_PASS`。

## 免责声明（Disclaimer）

1. 本项目仅用于 **Android 原生开发、Media3 流媒体播放与 QuickJS 插件沙箱架构的个人技术学习与研究**，不提供任何音频托管、存储或分发服务。
2. 主程序不包含任何第三方商业平台的抓取或解析逻辑，亦不提供任何外部规则仓库地址。所有外部脚本插件与规则均由用户自行编写或导入，其内容版权及合规责任由对应插件作者与使用者自行承担。
3. 严禁将本项目用于任何商业用途或违反当地法律法规的场景。若你喜爱某位音乐人的作品，请通过正规渠道支持正版音乐。

---

## 开源协议

本项目基于 [GNU General Public License v3.0](LICENSE) 协议开源。
