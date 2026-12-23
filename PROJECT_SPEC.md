# Teatime — Android 轻量化多源音乐播放器项目规划

> **定位**：一款面向个人学习的 Android 原生轻量化音乐播放器。借鉴 Kazumi 的“**壳与源分离**”架构思想，客户端本身不硬编码、不托管具体音频资源，而是通过统一的音源协议（API 适配器 / 网页解析规则 / WebView 音频嗅探），将公开的音视频流聚合为纯净、省流量的音乐听歌体验。

---

## 1. 开发目标

### 1.1 核心目标
1. **壳与源解耦（多源可扩展）**
   - 抽象统一的音源接口 `MusicSource`，支持接入多种形态的数据源（如 B 站公开 UP 主投稿/合集、播客 RSS、传统 HTML 音频页、个人 NAS/WebDAV 等），不依赖单一平台。
   - 支持从“内置适配器”逐步演进为“可导入的声明式规则（JSON/HTML 选择器）或轻量插件”。
2. **极致轻量化与低功耗**
   - 纯 Android 原生架构，开启 R8 代码与资源裁剪，目标 APK 体积控制在 **15MB 以内**。
   - 优先提取纯音频流（如 DASH 音频轨），不拉取冗余视频画面，大幅节省流量与息屏后台耗电。
3. **系统级音乐播放体验**
   - 完整的后台播放保活、系统通知栏媒体卡片、锁屏封面展示、蓝牙/耳机线控切歌、来电音频焦点自动暂停与恢复。
4. **解决“视频源听歌”的体验痛点**
   - **逻辑坐标持久化**：本地仅保存歌曲逻辑标识（`sourceId + trackId`）与元数据，播放时动态解析最新音频流，彻底避免直链过期失效。
   - **片头/片尾裁剪**：支持按单曲配置起止时间（`trimStartMs` / `trimEndMs`），跳过 MV 前奏静音或片尾演职员表。
   - **元数据与歌词补全**：支持标题清洗规则，并可扩展第三方公开歌词库（如 LRCLIB）实现滚动歌词。

### 1.2 项目边界（非目标）
- 本项目仅用于**个人学习与本地自用**，不提供服务端媒体存储或内容分发，不涉及破解付费加密或绕过平台访问控制。
- 第一阶段聚焦 **Android 单端**，不引入跨平台渲染引擎负担。

---

## 2. 技术栈选型

采用现代 Android 原生最小依赖组合，兼顾开发效率、可维护性与极致轻量：

| 模块 | 选型方案 | 选型理由 |
| :--- | :--- | :--- |
| **开发语言** | **Kotlin** (2.x) | 协程、密封类、扩展函数极适合编写异步解析与状态管理 |
| **最低系统版本** | `minSdk = 26` (Android 8.0) / `targetSdk = 35` | 覆盖绝大部分设备，免去老旧媒体接口兼容包袱 |
| **UI 框架** | **Jetpack Compose + Material 3** | 声明式 UI，构建歌单、迷你播放条、歌词动效效率高，无冗余 XML |
| **核心播放器** | **AndroidX Media3 (ExoPlayer)** | Google 官方标准，原生支持 **DASH (`.m4s`) / HLS (`.m3u8`) / MP3 / FLAC**、音频裁剪与自定义 Header |
| **后台与媒体会话** | **Media3 `MediaSessionService`** | 原生接管后台前台服务、通知栏卡片、锁屏封面与耳机/蓝牙按键 |
| **网络层** | **OkHttp 4** + `media3-datasource-okhttp` | 播放器与接口解析共享连接池，方便按音源动态注入 `Referer` / `User-Agent` |
| **数据解析** | **kotlinx.serialization** + **Jsoup** | 轻量无反射 JSON 解析 + 几百 KB 的 HTML/CSS 选择器解析 |
| **动态嗅探兜底** | **Android 系统原生 WebView** | 0 额外包体积增量，通过 `shouldInterceptRequest` 拦截动态页面音频流 |
| **图片与取色** | **Coil** + **AndroidX Palette** | 纯 Kotlin 轻量图片加载缓存；Palette 从封面提取主色用于播放页沉浸渐变背景 |
| **本地数据库** | **Room** (SQLite) + **DataStore** | 存储歌单、收藏、播放历史、单曲裁剪配置与规则元数据 |
| **并发与架构** | **Coroutines + Flow** + **MVVM / UDF** | 单向数据流，清晰管理播放状态、进度更新与多源并发搜索 |
| **可选进阶（后期）** | **QuickJS-Android**（~1MB） | 若后续需要支持用户热导入外部 `.js` 音源插件时再按需引入 |

---

## 3. UI/UX 风格与前端功能规划

### 3.1 设计哲学：国民级听歌心智 × 极致减法
参考 **QQ 音乐 / 网易云音乐** 的经典交互肌肉记忆，做到**上手零学习成本、核心听歌功能齐全**，同时彻底清除商业化膨胀元素：

- **坚决做减法（去冗余 / 去广告）**
  - 无开屏广告、无首页轮播 Banner、无弹窗推送、无红点徽章。
  - 剔除所有非听歌模块：无直播、无社交动态/广场、无评论区瀑布流、无商城/K歌/会员引导。
  - 底部导航栏极度克制，仅保留 **3 个一级入口**：`曲库`、`搜索`、`音源与设置`（默认冷启动直达 `曲库`，打开即听歌）。
- **视觉与手感标准**
  - **Material 3 + 封面动态取色**：整体走高留白、低噪点、圆角卡片风格，支持浅色 / 深色 / 纯黑 OLED 模式；全屏播放页通过 `Palette` 提取专辑封面主色，生成低饱和度高斯渐变背景，兼顾网易云/QQ 音乐的沉浸质感与清爽观感。
  - **单手友好**：高频操作全部下沉到屏幕下半区，次级菜单一律采用 `ModalBottomSheet`（底部弹窗），减少页面来回跳转。
  - **全局常驻迷你播放条（`MiniPlayerBar`）**：除全屏播放页外的所有页面底部悬浮，支持点击/上滑展开全屏、左右滑动快速切歌、一键唤起播放队列。

### 3.2 核心页面与完整功能矩阵

| 页面 | 核心定位 | 必备功能清单 |
| :--- | :--- | :--- |
| **1. 曲库（默认首页）** | 个人音乐中心，零干扰直达常听内容 | • 顶部紧凑搜索入口 + 快捷入口（`我喜欢`、`最近播放`、`已缓存`、`订阅的创作者/合集`）<br>• 自建歌单列表（新建、重命名、封面自定义、删除）<br>• 歌单 JSON 导入/导出备份（防数据丢失） |
| **2. 聚合搜索页** | 跨平台找歌与发现入口 | • 顶部搜索框 + 本地搜索历史标签<br>• 音源筛选 Chip 栏（`全部` / 指定单个源），并发拉取结果<br>• 支持按 `单曲` / `合集与歌单` / `创作者(UP主)` 切换结果<br>• 单曲右侧「⋮」菜单：下一首播放、收藏/加入歌单、换源查找 |
| **3. 歌单 / 创作者详情页** | 集中浏览与批量管理 | • 紧凑头图（封面 + 标题 + 音源徽标 + **播放全部**按钮）<br>• 歌单内即时关键词过滤搜索<br>• 批量多选模式（批量加入其他歌单、批量移除）与长按拖拽排序<br>• 自动将多分 P 视频/合集平铺映射为标准曲目列表 |
| **4. 全屏播放页** | 沉浸式听歌核心战场 | • **封面/歌词双视图**：点击封面或左右滑动切换大封面与逐行高亮滚动歌词（支持点击歌词行跳转进度、歌词时间轴微调 `±0.5s`）<br>• **高频操作栏**：红心收藏、离线缓存、**一键换源**（切换同歌名其他可用源）、当前播放队列抽屉（拖拽插队/清空）<br>• **实用扩展菜单（BottomSheet）**：定时关闭（15/30/60分钟或播完当前曲）、倍速播放（0.5x~2.0x）、**单曲片头/片尾裁剪设置**、查看当前音轨码率/格式、手动重新匹配歌词<br>• **播放控制区**：顺序/随机/单曲循环、上一首、播放/暂停、下一首、可拖动进度条（带起止裁剪标记） |
| **5. 音源与设置页** | 极客配置集中收纳，日常零打扰 | • **音源管理**：各音源开关、搜索与自动换源优先级排序、导入/导出规则文件、连通性自检<br>• **播放与存储**：默认音质偏好、缓存上限设置与一键清理、拔耳机/蓝牙断开自动暂停、自定义歌词源<br>• **外观设置**：浅色/深色/OLED 纯黑、播放页封面取色开关、极简封面/轻黑胶动效切换 |

---

## 4. 系统架构设计

系统采用四层解耦设计，保证 UI 与具体音源零耦合：

```mermaid
flowchart TD
    subgraph UI["1. UI 交互层 (Jetpack Compose)"]
        A1["聚合搜索 / 创作者订阅"]
        A2["本地歌单 / 收藏管理"]
        A3["全屏播放器 / 迷你播放条 / 歌词"]
    end

    subgraph Domain["2. 业务编排层 (UseCases & Coordinator)"]
        B1["多源并发搜索与结果聚合"]
        B2["播放队列管理 & 失败自动换源"]
        B3["标题清洗 & 外挂歌词匹配"]
    end

    subgraph Source["3. 音源引擎层 (Source / Rule Engine)"]
        C0["统一 MusicSource 接口"]
        C1["API / JSON 适配器"]
        C2["HTML / XPath 规则解析器"]
        C3["隐藏 WebView 音频嗅探器"]
    end

    subgraph Core["4. 播放内核与存储层"]
        D1["Media3 ExoPlayer + MediaSessionService"]
        D2["OkHttpDataSource (动态 Referer/UA)"]
        D3["Room 本地数据库 (歌单/历史/规则)"]
    end

    UI --> Domain
    Domain --> Source
    Domain --> Core
    C0 --> C1
    C0 --> C2
    C0 --> C3
    Source --> D2
    D2 --> D1
```

---

## 5. 推荐工程目录结构

```text
app/src/main/java/com/teatime/music/
├── data/
│   ├── local/
│   │   ├── AppDatabase.kt          # Room 数据库定义
│   │   ├── entity/                 # TrackEntity, PlaylistEntity, RuleEntity
│   │   └── dao/                    # TrackDao, PlaylistDao
│   ├── network/
│   │   └── HttpClientProvider.kt   # 共享 OkHttpClient 配置
│   └── repository/
│       └── LibraryRepository.kt    # 歌单、收藏与历史仓库
├── domain/
│   ├── model/
│   │   ├── Track.kt                # 统一歌曲模型
│   │   ├── Playlist.kt             # 统一歌单/合集模型
│   │   └── AudioStream.kt          # 解析后的可播放流信息
│   └── usecase/
│       ├── SearchTracksUseCase.kt  # 多源并发搜索
│       └── ResolvePlayableUseCase.kt
├── source/
│   ├── MusicSource.kt              # 核心音源抽象接口
│   ├── SourceRegistry.kt           # 音源注册表与优先级管理
│   ├── engine/
│   │   ├── HtmlRuleParser.kt       # 类似 Kazumi 的声明式规则解析器
│   │   └── WebViewAudioSniffer.kt  # 无头 WebView 音频流嗅探（兜底）
│   └── impl/
│       ├── BiliPublicSource.kt     # 示例源 1：B站公开音视频流适配器
│       └── RssPodcastSource.kt     # 示例源 2：公开播客/RSS 音频适配器
├── player/
│   ├── PlaybackService.kt          # 继承 MediaSessionService，负责后台常驻
│   ├── PlayerController.kt         # 封装 MediaController 供 UI 订阅状态
│   └── DynamicHeaderDataSource.kt  # 根据每首歌的 AudioStream 动态注入请求头
└── ui/
    ├── theme/                      # Material 3 主题、OLED纯黑与封面动态取色
    ├── navigation/                 # 3-Tab 极简底部导航与路由
    ├── screens/
    │   ├── library/                # 曲库默认首页（我喜欢/歌单/最近播放/订阅）
    │   ├── playlist/               # 歌单 / 专辑 / 创作者详情页
    │   ├── search/                 # 聚合搜索页（单曲/合集/创作者）
    │   ├── player/                 # 全屏沉浸播放页（封面/滚动歌词/裁剪/队列）
    │   └── sources/                # 音源规则管理与精简设置页
    └── components/
        ├── MiniPlayerBar.kt        # 全局悬浮迷你播放条（支持左右滑切歌）
        ├── TrackActionSheet.kt     # 通用单曲底部操作弹窗
        └── QueueBottomSheet.kt     # 当前播放队列抽屉
```

---

## 6. 核心接口与代码骨架

### 6.1 统一数据模型

```kotlin
data class Track(
    val sourceId: String,                 // 音源唯一标识，如 "bili_public"、"rule_demo"
    val trackId: String,                  // 该音源内唯一 ID（如 "BVxxxx#cid123"）
    val title: String,
    val artist: String,
    val album: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,           // 跳过片头（毫秒）
    val trimEndMs: Long = 0L,             // 跳过片尾（0 表示播到末尾）
    val extras: Map<String, String> = emptyMap()
)

data class AudioStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(), // 如 Referer / User-Agent
    val mimeType: String? = null,                  // 如 audio/mp4, application/x-mpegURL
    val expiresAtMs: Long? = null                  // 过期时间戳，超时需重新解析
)
```

### 6.2 统一音源接口

```kotlin
interface MusicSource {
    val id: String
    val displayName: String

    /** 关键词搜索 */
    suspend fun search(query: String, page: Int = 1): List<Track>

    /** 获取歌单 / 合集 / 创作者投稿列表 */
    suspend fun getPlaylistTracks(playlistId: String): List<Track>

    /** 播放前按需解析真实音频流与防盗链 Header */
    suspend fun resolveStream(track: Track): AudioStream

    /** 可选：获取 LRC 格式歌词 */
    suspend fun getLyric(track: Track): String? = null
}
```

### 6.3 Media3 播放构建要点（支持动态 Header 与片头片尾裁剪）

使用 Media3 时，可将 `AudioStream` 直接转化为带请求头和裁剪区间的 `MediaSource`：

```kotlin
// 伪代码示意：按每首歌独立的 headers 与裁剪区间构建 MediaSource
fun buildMediaSource(
    okHttpClient: OkHttpClient,
    track: Track,
    stream: AudioStream
): MediaSource {
    val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        .setDefaultRequestProperties(stream.headers)

    val mediaItemBuilder = MediaItem.Builder()
        .setUri(stream.url)
        .setMediaId("${track.sourceId}:${track.trackId}")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setArtworkUri(track.coverUrl?.let { Uri.parse(it) })
                .build()
        )

    // 支持跳过 MV 片头/片尾
    if (track.trimStartMs > 0L || track.trimEndMs > 0L) {
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(track.trimStartMs)
            .apply {
                if (track.trimEndMs > track.trimStartMs) {
                    setEndPositionMs(track.trimEndMs)
                }
            }
            .build()
        mediaItemBuilder.setClippingConfiguration(clipping)
    }

    return DefaultMediaSourceFactory(dataSourceFactory)
        .createMediaSource(mediaItemBuilder.build())
}
```

---

## 7. 分阶段开发路线图（Roadmap）

### Phase 1：核心播放闭环（MVP）
- [ ] 初始化 Android Gradle (Kotlin DSL + Compose + Media3 + OkHttp) 工程。
- [ ] 定义 `Track`、`AudioStream`、`MusicSource` 核心接口。
- [ ] 实现第 1 个音源适配器（如解析公开音频流并透传 `Referer`）。
- [ ] 在极简界面内跑通：搜索/输入 ID → 动态解析音频流 → ExoPlayer 成功出声、暂停、拖动进度。

### Phase 2：极简主框架、后台播放与本地歌单
- [ ] 实现 `PlaybackService`（继承 `MediaSessionService`），打通息屏后台播放、通知栏卡片、锁屏封面和耳机线控。
- [ ] 引入 Room 数据库，实现本地自建歌单、我喜欢、最近播放、播放队列持久化与 JSON 备份。
- [ ] 搭建 **3-Tab 极简主框架**（`曲库` / `搜索` / `音源与设置`）、歌单详情页、全局悬浮 `MiniPlayerBar`（支持滑动切歌）与基础全屏播放页。

### Phase 3：类 Kazumi 规则化与多源聚合
- [ ] 引入 `SourceRegistry`，支持多音源启用/禁用、优先级排序与聚合搜索（按单曲/合集/创作者分类）。
- [ ] 实现至少第 2 种不同类型的音源（如基于 Jsoup 的 JSON 声明式 HTML 规则解析器，或系统 WebView 音频嗅探兜底）。
- [ ] 实现播放页“一键换源”与播放失败自动兜底换源策略。

### Phase 4：沉浸式听歌体验打磨
- [ ] 完善全屏播放页：**Palette 封面动态取色渐变背景**、封面/逐行滚动歌词双视图（点击歌词跳转、时间轴微调）。
- [ ] 补齐实用听歌工具：单曲“跳过片头/片尾”裁剪编辑（接入 Media3 `ClippingConfiguration`）、定时关闭、倍速播放、批量歌单管理。
- [ ] 接入外部 LRC 歌词匹配与 Media3 `SimpleCache` 边播边缓存（支持容量上限与清理）。
- [ ] 开启 R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) 验收最终 APK 体积（目标 <15MB）与息屏功耗。

---

## 8. 关键工程注意事项

1. **音频直链绝不落盘**：只存 `sourceId + trackId`（如 `bvid + cid`），每次真正切歌/起播时再调用 `resolveStream()`，并可在内存中做短时缓存（例如 10~30 分钟）。
2. **防盗链 Header 隔离**：不同音源需要的 `Referer`、`User-Agent` 各不相同，切勿将单个站点的 Header 写死在全局 `OkHttpClient` 中，应在构建单曲 `DataSource` 时按需注入。
3. **WebView 嗅探内存控制**：若使用隐藏 WebView 兜底嗅探，捕获到音频 URL 后必须立即 `stopLoading()` 并销毁/回收实例，同时设置超时（如 10 秒），防止常驻内存导致耗电飙升。
4. **音频焦点与嘈杂断连**：在 ExoPlayer 初始化时开启 `handleAudioBecomingNoisy = true`（拔掉耳机/蓝牙断开自动暂停）以及自动音频焦点管理，避免外放社死。
