# 歌词与人声分离

歌词页左侧轻点切换辅助歌词，长按分别选择译文和音译。右侧轻点启用伴奏，长按切换人声和伴奏，上滑增强分离效果，下滑到底恢复原声。切歌自动关闭。

默认算法使用立体声频谱的左右相干性估计中心声道。居中的乐器也会受影响。单声道和绕过播放器 PCM 链路的输出不支持分离。

可在设置 → 歌词导入有权使用的 mss-model.tflite。应用仅接受 SHA-256 为 5c26862181c29cc24d0f39c247910195eaf1fa685451b88748c497dba7b664e5 的模型，文件保存在本机，可从同一入口移除。APK 不包含该模型。模型推理依次探测 GPU、NNAPI 和 CPU，发生硬件错误时回退。

音频处理器、MSS 引擎、硬件后端保护、相关单测与原生 BeatNet 改编自 [Sonify 6a3e427](https://github.com/XiaoZhi0729/Sonify/tree/6a3e427)，按 GPL-3.0 发布。MeloX 改写了界面、状态管理、模型导入与 JNI 接口，并增加立体声中心分离。BeatNet 权重许可见 [NOTICE](../android/app/src/main/assets/BeatNet/NOTICE.txt)。
