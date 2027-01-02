# 歌词与人声分离

歌词页左侧轻点切换辅助歌词，长按分别选择译文和音译。右侧麦克风轻点开启或关闭分离，长按选择原声、纯伴奏或纯人声。上滑增强分离效果，拉满后只听目标分轨，下滑到底恢复原声。切歌自动关闭，保留分轨选择和强度。

默认算法使用立体声频谱的左右相干性估计中心声道。居中的乐器也会受影响。单声道和绕过播放器 PCM 链路的输出不支持分离。

在设置 → 歌词中下载 [URKTV Fast V2](https://mdl.lladlam.top/models/urktv/v2/fast-64-fp16-refine.tflite)（约 11.6 MiB，[许可证](https://mdl.lladlam.top/models/urktv/v2/LICENSE.txt)）。应用会校验 SHA-256（`afde472ba77d3bb992b770cc7ad8221d6adea856b5645261298ef58e6862c326`）。Android 8 及以上优先尝试本机 GPU 委托，部分算子仍可能由 CPU 执行。首次探测用两轮非零输入验证输出，第二轮推理达到或超过 743 ms 或探测异常时切换至 CPU XNNPACK。Fast V2 与旧 MSS 的探测记录相互独立。旧版 URKTV v1 权重仍可作为本地兼容模型使用；安装 OnAir v4 微调模型后会在设置中替换旧权重并重新探测加速后端。开启分离或跳转后需要短暂缓冲，首次编译期间仍播放原声。`VSEP_PERF` 中 `probe` 是探测，`firstWetMs` 是首次混入分离结果的时间，`block` 和 `rtf` 用于检查实际处理速度；持续实时运行要求全链路平均 `rtf` 小于 1。Fast V2 在独立工作线程预测人声，伴奏由同位置原声减去预测人声得到。播放端预读约 3 秒 PCM，不插入静音。预测尚未就绪时先输出同位置原声；持续跟不上时退出分离并提示。`VSEP_PERF` 分别记录正变换、推理、逆变换耗时，单块输出约 743 ms。

也可导入有权使用的旧版 mss-model.tflite（SHA-256 为 `5c26862181c29cc24d0f39c247910195eaf1fa685451b88748c497dba7b664e5`）。旧版依次探测 GPU、NNAPI 和 CPU。两种模型共用一个安装位置，可从同一入口移除。APK 不含模型。

音频处理器、MSS 引擎、硬件后端保护、相关单测与原生 BeatNet 改编自 [Sonify 6a3e427](https://github.com/XiaoZhi0729/Sonify/tree/6a3e427)，按 GPL-3.0 发布。MeloX 改写了界面、状态管理、模型导入与 JNI 接口，并增加立体声中心分离。BeatNet 权重许可见 [NOTICE](../android/app/src/main/assets/BeatNet/NOTICE.txt)。
