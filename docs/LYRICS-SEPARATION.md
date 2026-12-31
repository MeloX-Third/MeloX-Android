# 歌词与人声分离

歌词页左侧轻点切换辅助歌词，长按分别选择译文和音译。右侧轻点启用伴奏，长按切换人声和伴奏，上滑增强分离效果，下滑到底恢复原声。切歌自动关闭。

默认算法使用立体声频谱的左右相干性估计中心声道。居中的乐器也会受影响。单声道和绕过播放器 PCM 链路的输出不支持分离。

在设置 → 歌词中下载 [URKTV Fast V2](https://mdl.lladlam.top/models/urktv/v1/fast-64-fp16-refine.tflite)（约 11.6 MiB，[许可证](https://mdl.lladlam.top/models/urktv/v1/LICENSE.txt)）。应用会校验 SHA-256（`152abc2cc56d785fba7d52458c26911d45dde255933923476a70dac7d5467385`）。模型在本机 CPU 上运行，开启分离或跳转后需要短暂缓冲。

也可导入有权使用的旧版 mss-model.tflite（SHA-256 为 `5c26862181c29cc24d0f39c247910195eaf1fa685451b88748c497dba7b664e5`）。旧版依次探测 GPU、NNAPI 和 CPU。两种模型共用一个安装位置，可从同一入口移除。APK 不含模型。

音频处理器、MSS 引擎、硬件后端保护、相关单测与原生 BeatNet 改编自 [Sonify 6a3e427](https://github.com/XiaoZhi0729/Sonify/tree/6a3e427)，按 GPL-3.0 发布。MeloX 改写了界面、状态管理、模型导入与 JNI 接口，并增加立体声中心分离。BeatNet 权重许可见 [NOTICE](../android/app/src/main/assets/BeatNet/NOTICE.txt)。
