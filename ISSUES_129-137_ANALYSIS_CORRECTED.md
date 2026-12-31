# MeloX-Android Issues #129 ~ #137 修正分析与实施计划

> 本文档为原分析文档的修正版，特别修正了 Issue #137 的根因分析，并调整了优先级与实施顺序。

---

## 一、Issue 全景与修正优先级矩阵

| Issue | 标题 | 类型 | 影响模块 | 复杂度 | 修正优先级 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **#137** | 快速切歌导致播放器不同步或无响应 | 核心严重缺陷 (Bug) | `MeloXPlaybackService.kt` / ExoPlayer 状态管理 | 中等 | **P0 (最高)** |
| **#132** | 能不能给播放页面的音量条加个开关呢 | 功能补遗 | `MeloXNowPlayingCoreControls.kt` | 极低 | **P0 (最易)** |
| **#130** | 播放顺序设置固化（循环/随机记忆） | 功能缺失 (UX) | `MeloXPlaybackModePreferences.kt` | 低 | **P1 (高)** |
| **#131** | 0.7.5歌单页面右上角"更多"按钮排版问题 | 界面适配缺陷 (Bug) | `SonifyOnlinePlaylistDetailPage.kt` / HyperOS 4 | 低 | **P1 (高)** |
| **#135** | 设置界面减少不常用选项（二级菜单收纳） | 架构简化 (UX) | `SettingsScreen.kt` | 低 | **P1 (高)** |
| **#136** | 支持更改主题色和更改底栏云盘图标 | 视觉定制 (Feature) | `MeloXTheme.kt` / `MeloXSymbol.kt` | 低 | **P1 (高)** |
| **#133** | 歌单播放中高亮字体 + 跳转到当前歌曲按钮 | 交互体验 (UX) | `SonifyMusicList.kt` / 全局状态传递 | 中等 | **P2 (中)** |
| **#129** | NekoMusic 音乐源接入 | 扩展音源 (Feature) | 插件 SDK / 新音源模块 | 高 | **P2 (中)** |
| **#134** | 飞牛NAS (Subsonic) 接入 | 扩展音源 (Feature) | 通用 Subsonic Provider | 高 | **P2 (中)** |

---

## 二、Issue #137 根因分析修正

### 原分析（有误）
> 切歌时会触发跨音源兜底解析，前一个解析任务没有及时取消，较早发起的请求返回较晚，覆盖了最新歌曲的准备状态。

### 修正后的根因

**代码事实验证：**
- `MeloXPlaybackService.kt:852-855` 中切歌直接调用 `player.seekToNextMediaItem()`
  ```kotlin
  ACTION_NEXT -> player?.seekToNextMediaItem()
  ```
  这是 **ExoPlayer 的同步方法**，不经过协程、不走 `prefetchJob` 取消逻辑
  
- `ProviderPlaybackResolver.kt:168-177` 有 `inFlight` ConcurrentHashMap 机制防止重复解析
  - 但 20s 超时在高频切歌时累积 → `CompletableFuture.get(20s)` 堆积阻塞
  
- 用户日志（`MeloX-logs-1795366169887.txt`）显示：
  - 频繁 `MediaCodec` 创建销毁（`MediaCodec: CreateByType`）
  - 音频缓冲区竞态（`CCodecBufferChannel` 多次 `discarded unknown buffer`）
  - 这是 **症状**，非根因

**真实根因：**
1. **ExoPlayer 状态机混乱**：`seekToNext/Previous` 高频调用时，ExoPlayer 内部的 `STATE_BUFFERING` → `STATE_READY` 转换发生竞态
2. **音源解析并发冲突**：当前曲目还在解析，立即跳下一曲，`inFlight` 机制的 20s 超时导致前一解析仍占用线程
3. **缓冲区管理失序**：`ResolvingDataSource` 在未等待前一次 resolve 完成时发起新 resolve，导致 MediaCodec 分配失败

### 修正的实施路径

**方案 A：防抖（推荐，低风险）**
1. 在 `MeloXPlaybackService.kt` 中维护 `lastSkipRealtimeMs: Long = 0L`
2. 在 `onStartCommand(ACTION_NEXT/PREVIOUS)` 中添加防抖逻辑：
   ```kotlin
   ACTION_NEXT -> {
       val now = SystemClock.elapsedRealtime()
       if (now - lastSkipRealtimeMs >= 100L) {  // 100ms 防抖
           lastSkipRealtimeMs = now
           player?.seekToNextMediaItem()
       }
   }
   ```
3. 在 MediaController 回调中（如通知栏快进）同样添加防抖
4. 在 UI 层（播放页按钮）添加可选的 UI 防抖反馈

**方案 B：超时优化（进阶）**
- 将 `ProviderPlaybackResolver.PROVIDER_RESOLVE_TIMEOUT_MS` 从 20s 降低到 10s
- 添加早期 timeout 中止机制（快速切歌时检测新指令，立即放弃旧解析）
- **风险**：可能导致网络慢时超时率上升

**推荐先实施方案 A**（本计划采用方案 A）

---

## 三、Issue #132 修正

### 状态更新
- **0.7.5 (commit c82ac33) 已部分修复**：
  - `MeloXIOSNowPlayingV2.kt:441` ✅ 已添加 `if (MeloXSettingsRuntime.showVolumeSlider)`
  - `MeloXPlayerUi.kt:1571` ✅ 已添加 `if (MeloXSettingsRuntime.showVolumeSlider)`
  
- **遗漏修复**：
  - `MeloXNowPlayingCoreControls.kt:234` ❌ 仍然只检查 `!carHeadUnit`

### 实施路径（3个地方）
1. **Line 234**：添加 `&& MeloXSettingsRuntime.showVolumeSlider`
2. **controlsHeight 计算**（Line 201-206）：音量条隐藏时扣减 `volumeGap + 42.dp`
3. **验证**：所有三个播放器变体都已覆盖

---

## 四、推荐实施顺序（修正版）

```
Phase 1: 核心稳定性修复 (P0) — 预计 3-4 小时
├─ Issue #137: 快速切歌防抖 (2-3h)
│  └─ 添加 lastSkipRealtimeMs，在 onStartCommand 中防抖
│  └─ 在 MediaController 回调中同样防抖
│  └─ 真机验证高频切歌场景
└─ Issue #132: 音量条开关补遗 (1h)
   └─ 修复 MeloXNowPlayingCoreControls.kt:234
   └─ 调整 controlsHeight 计算
   └─ 编译 & 运行测试

Phase 2: UX 优化 (P1) — 预计 1.5-2 天
├─ Issue #135: 设置菜单收纳 (30min)
├─ Issue #136: 云盘图标替换 (30min)
├─ Issue #131: 歌单顶栏排版修复 (1-2h，需真机 HyperOS 4 测试)
└─ Issue #130: 播放顺序固化 (2-3h)

Phase 3: 交互增强 (P2) — 预计 1 周+
├─ Issue #133: 当前播放高亮 & 定位按钮 (3-4h)
└─ Issue #129/134: 新音源接入 (需求调研 + 数周开发)
```

---

## 五、开发环境与构建验证

**环保要求**：
- JDK 17
- Android SDK 37
- Gradle 9.5.0
- 目标分支：`contributor`（非 `main`）

**编译命令**：
```bash
cd android
./gradlew :app:assembleDebug --no-daemon --max-workers=2 --stacktrace
```

**真机测试建议**：
- Issue #137：使用快速滑动播放列表或通知栏快进按钮，观察是否卡顿
- Issue #131：在小米 17 (澎湃OS 4) 或其他 HyperOS 4 设备上测试歌单详情页顶栏
- Issue #132：播放页音量条显示/隐藏切换

---

## 六、附录：代码位置速查

| Issue | 主要文件 | 行号 |
|---|---|---|
| #137 | `MeloXPlaybackService.kt` | 850-865 (`onStartCommand`) |
| #132 | `MeloXNowPlayingCoreControls.kt` | 234 (缺漏) |
| #130 | `MeloXPlaybackModePreferences.kt` | 23-42 (KEY 定义) |
| #131 | `SonifyOnlinePlaylistDetailPage.kt` | 326 (`rightBarIcon`) |
| #135 | `SettingsScreen.kt` | 258-259 (`FloatingLyrics`/`SystemPlayback`) |
| #136 | `MeloXSymbol.kt` | 175 (`Storage`) |
| #133 | `SonifyMusicList.kt` | 40-103 (需新增对比逻辑) |

