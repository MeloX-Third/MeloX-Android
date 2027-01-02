package com.lladlam.melox.playback

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Uri
import android.os.*
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.lladlam.melox.MainActivity
import com.lladlam.melox.MeloXAppVisibility
import com.lladlam.melox.core.diagnostics.AnalysisHistory
import com.lladlam.melox.core.diagnostics.AnalysisHeartbeat
import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

/** User-initiated work only. Never promotes or demotes the Media3 playback service. */
@OptIn(UnstableApi::class)
class PlaylistAnalysisService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { getSystemService(NotificationManager::class.java)!! }
    private val power by lazy { getSystemService(PowerManager::class.java)!! }
    private var worker: Job? = null
    private var lastUpdate = 0L
    private val hits = AtomicInteger()
    private val upgrades = AtomicInteger()
    private val full = AtomicInteger()
    private val busyMs = java.util.concurrent.atomic.AtomicLong()
    private val fetchMs=java.util.concurrent.atomic.AtomicLong()
    private val staged=AtomicInteger()
    private val remote=AtomicInteger()
    @Volatile private var metered=true
    private var startedAt=0L
    private val throttle=AnalysisThrottle()
    @Volatile private var limits = AnalysisBudget(1,1)
    @Volatile private var wake: PowerManager.WakeLock? = null
    @Volatile private var delayed=false
    @Volatile private var rateStart=0L
    @Volatile private var rateBase=0
    @Volatile private var stopping = false

    override fun onBind(intent: Intent?) = null

    // Android 15+ gives media processing its own time-limited foreground type.
    // Respect the OS quota: stop immediately and keep already committed tracks.
    override fun onTimeout(startId: Int, fgsType: Int) {
        AnalysisHistory.record("system-timeout type=$fgsType done=${MeloXAudioAnalysisRuntime.progress.value.completed}")
        stopping=true
        worker?.cancel()
        releaseWake()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            worker?.cancel() ?: stopSelf()
            return START_NOT_STICKY
        }
        if (worker != null) return START_NOT_STICKY
        val load = PlaylistAnalysisRequest.take()
        if (load == null) { stopSelf(); return START_NOT_STICKY }
        MeloXAudioAnalysisRuntime.start(0)
        delayed=false;rateStart=SystemClock.elapsedRealtime();rateBase=0
        fetchMs.set(0); staged.set(0); remote.set(0)
        hits.set(0); upgrades.set(0); full.set(0); busyMs.set(0); startedAt=SystemClock.elapsedRealtime()
        try {
            if (Build.VERSION.SDK_INT >= 26) notifications.createNotificationChannel(
                NotificationChannel(CHANNEL,"歌曲分析",NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null,null); enableVibration(false)
                })
            if (Build.VERSION.SDK_INT >= 35) startForeground(ID,notice(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            else if (Build.VERSION.SDK_INT >= 34) startForeground(ID,notice(),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID,notice())
            wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MeloX:PlaylistAnalysis").apply {
                setReferenceCounted(false); acquire(TIMEOUT)
            }
        } catch (e: Exception) {
            AnalysisHistory.record("start-failed reason=${e.javaClass.simpleName}")
            Log.e(TAG,"Cannot start analysis foreground service",e)
            PlaylistAnalysisRequest.finish(); stopSelf(); return START_NOT_STICKY
        }
        worker = scope.launch {
            var result = "歌曲分析完成"
            val started = SystemClock.elapsedRealtime()
            AnalysisHistory.record("start exempt=${power.isIgnoringBatteryOptimizations(packageName)} interactive=${power.isInteractive}")
            val visibility=launch {
                MeloXAppVisibility.foregroundStateFlow.collect { visible ->
                    val restricted=if (Build.VERSION.SDK_INT>=28) getSystemService(ActivityManager::class.java)?.isBackgroundRestricted else null
                    val type=if (Build.VERSION.SDK_INT>=29) foregroundServiceType else 0
                    AnalysisHistory.record("visible=$visible done=${MeloXAudioAnalysisRuntime.progress.value.completed} restricted=$restricted type=$type wake=${wake?.isHeld} elapsedMs=${SystemClock.elapsedRealtime()-started}")
                }
            }
            val heartbeat=launch(Dispatchers.Default) {
                var lastStats=started
                val ticks=AnalysisHeartbeat(started,SystemClock.uptimeMillis(),0)
                while (isActive) {
                    delay(3000L)
                    val now=SystemClock.elapsedRealtime()
                    val done=MeloXAudioAnalysisRuntime.progress.value.completed
                    val gap=ticks.tick(now,SystemClock.uptimeMillis(),done)
                    if (gap!=null) {
                        AnalysisHistory.record("gapMs=${gap.elapsed} sleepMs=${gap.sleep} awakeDelayMs=${gap.awakeDelay} advanced=${gap.progress} wake=${wake?.isHeld}")
                        if (gap.progress==0) {
                            delayed=true; rateBase=done; rateStart=now
                        }
                    }
                    if (gap!=null || now-lastStats>=15000L) {
                        lastStats=now
                        val stats=stats(now)
                        AnalysisHistory.record(stats)
                        Log.i(TAG,stats)
                    }
                    if (gap!=null || wake?.isHeld==false) update(true)
                }
            }
            val monitor = launch {
                while (isActive) {
                    val budget=measureBudget()
                    limits=throttle.adjust(budget,SystemClock.elapsedRealtime(),full.get()+upgrades.get())
                    delay(3000)
                }
            }
            try {
                withContext(Dispatchers.IO) {
                    val items = load().distinctBy { it.mediaId }
                    MeloXAudioAnalysisRuntime.start(items.size)
                    update(true)
                    runPlaylist(items)
                }
            } catch (cancel: CancellationException) {
                result = "歌曲分析已停止"
                throw cancel
            } catch (failure: Exception) {
                result = "歌曲分析失败"
                Log.e(TAG,"Batch failed",failure)
            } finally {
                monitor.cancel()
                heartbeat.cancel()
                visibility.cancel()
                AnalysisHistory.record("end $result ${stats(SystemClock.elapsedRealtime())}")
                releaseWake()
                if (!stopping) {
                    MeloXAudioAnalysisRuntime.stop()
                    PlaylistAnalysisRequest.finish()
                    MeloXPlaybackService.analysisBatchFinished()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    runCatching { notifications.notify(ID,notice(result)) }
                    Log.i(TAG,"Finished ${MeloXAudioAnalysisRuntime.progress.value} hits=${hits.get()} upgrades=${upgrades.get()} full=${full.get()} computeMs=${busyMs.get()} elapsedMs=${SystemClock.elapsedRealtime()-started}")
                    worker = null
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private class Source(val uri: Uri?, val lease: AnalysisFile? = null, val upgrade: Boolean=false) : Closeable {
        override fun close() { lease?.close() }
    }

    private suspend fun runPlaylist(items: List<MediaItem>) {
        val analyzer = MeloXAutoMixAudioAnalyzer(applicationContext)
        val inputs by lazy { applicationContext.createMediaInputs(manual = true) }
        fun MediaItem.key() = mediaId.toLongOrNull() ?: mediaId.hashCode().toLong()
        val seamless = MeloXAutoMixSettings.read(this).seamless
        val pending=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        analysisPipeline(items, budget = { limits }, cached = { item ->
            check(MeloXAudioAnalysisPreferences.persistentEnabled(this)) { "Analysis cache disabled" }
            if (seamless) {
                val mask=analyzer.spectrumMask(item.key())
                if (mask!=null && mask!=SpectrumUpgrade.COMPLETE) pending.add(item.mediaId)
                mask==SpectrumUpgrade.COMPLETE
            }
            else analyzer.hasPersistentFullAnalysis(item.key())
        }, fetch = { item ->
            val upgrade=pending.remove(item.mediaId)
            val local=inputs.local(item)
            when {
                local!=null -> Source(local,upgrade=upgrade)
                upgrade && !stageAnalysisFile(metered,cacheDir.usableSpace,analyzer.summary(item.key(),item.mediaId)?.end ?: 0L) ->
                    Source(null,upgrade=true)
                else -> {
                    // Resolve and download here, before taking a decoder permit. Release
                    // the network slot before sending the lease to the bounded channel.
                    val start=SystemClock.elapsedRealtime()
                    val lease=inputs.prefetcher.materialize(item)
                    fetchMs.addAndGet(SystemClock.elapsedRealtime()-start)
                    staged.incrementAndGet()
                    Source(Uri.fromFile(lease.file),lease,upgrade)
                }
            }
        }, decode = { item, source ->
            MeloXAudioAnalysisLoad.begin()
            val start=SystemClock.elapsedRealtime()
            try {
                if (source.uri==null) {
                    remote.incrementAndGet()
                    val base=analyzer.persistentFullAnalysis(item.key()) ?: error("Cache changed during upgrade")
                    inputs.prefetcher.upgrade(item,analyzer,item.key(),true,base.durationMs)
                } else analyzer.analyze(item.key(),source.uri,manual=true,requireSpectrum=seamless)
                busyMs.addAndGet(SystemClock.elapsedRealtime()-start)
                if (source.upgrade) upgrades.incrementAndGet() else full.incrementAndGet()
            } finally { MeloXAudioAnalysisLoad.end() }
        }, networkDuringDecode = { it.uri==null }) { _, error, cached ->
            if (cached) hits.incrementAndGet()
            if (error != null) Log.w(TAG,"Item failed: ${error.javaClass.simpleName}")
            MeloXAudioAnalysisRuntime.advance(error != null)
            update(false)
        }
    }

    private fun stats(now: Long): String {
        val progress=MeloXAudioAnalysisRuntime.progress.value
        return "Analysis stats limits=$limits done=${progress.completed}/${progress.total} failed=${progress.failed} hits=${hits.get()} " +
            "upgrades=${upgrades.get()} full=${full.get()} staged=${staged.get()} remote=${remote.get()} fetchMs=${fetchMs.get()} " +
            "visible=${MeloXAppVisibility.isForeground} busyMs=${busyMs.get()} elapsedMs=${now-startedAt} wake=${wake?.isHeld} screen=${power.isInteractive} idle=${power.isDeviceIdleMode} metered=$metered"
    }

    private fun measureBudget(): AnalysisBudget {
        val mem = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java)?.getMemoryInfo(mem)
        metered=getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        return analysisBudget(Runtime.getRuntime().availableProcessors(),
            getSystemService(BatteryManager::class.java)?.isCharging == true,power.isPowerSaveMode,
            if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else 0,
            mem.lowMemory || getSystemService(ActivityManager::class.java)?.isLowRamDevice == true,
            MeloXPlaybackService.analysisPlaybackActive(),
            metered,
            MeloXPlaybackService.analysisMixing(),MeloXPlaybackService.analysisBackoff())
    }

    @Synchronized private fun update(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (stopping || wake==null || !force && now-lastUpdate < 750) return
        lastUpdate = now
        wake?.acquire(TIMEOUT)
        runCatching { notifications.notify(ID,notice()) }
    }

    private fun notice(result: String? = null): Notification {
        val progress = MeloXAudioAnalysisRuntime.progress.value
        val open = PendingIntent.getActivity(this,ID,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val detail = if (progress.total == 0 && result == null) "正在读取歌曲列表…" else
            "已处理 ${progress.completed}/${progress.total} · 缓存 ${hits.get()} · 失败 ${progress.failed}"
        val count=full.get()+upgrades.get()
        val elapsed=(SystemClock.elapsedRealtime()-rateStart).coerceAtLeast(1L)
        val recent=progress.completed-rateBase
        val remaining=(progress.total-progress.completed).coerceAtLeast(0)
        val eta=if (count>=3 && recent>=3 && result==null && remaining>0) " · 预计剩余约 ${((elapsed*remaining/recent+59999)/60000).coerceAtLeast(1)} 分钟" else ""
        val stats="增量 ${upgrades.get()} · 整曲 ${full.get()} · 并发上限 网络 ${limits.downloads} / 计算 ${limits.decoders}"
        val average=if (count>0) "平均处理 ${(busyMs.get()+fetchMs.get())/count} ms$eta" else ""
        val warning=if (delayed && result==null) "\n检测到后台进度中断，请检查应用省电限制" else ""
        return NotificationCompat.Builder(this,CHANNEL)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$detail\n$stats\n$average$warning")).setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle(result ?: "正在提前分析歌曲").setContentText(detail).setContentIntent(open)
            .setOnlyAlertOnce(true).setSilent(true).setOngoing(result == null).setAutoCancel(result != null)
            .apply {
                if (result == null) {
                    setProgress(progress.total.coerceAtLeast(1),progress.completed,progress.total == 0)
                    if (delayed) {
                        val details=Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName"))
                        addAction(android.R.drawable.ic_menu_manage,"应用设置",PendingIntent.getActivity(this@PlaylistAnalysisService,ID+1,details,PendingIntent.FLAG_IMMUTABLE))
                    }
                    addAction(android.R.drawable.ic_delete,"停止",PendingIntent.getService(this@PlaylistAnalysisService,ID,
                        Intent(this@PlaylistAnalysisService,PlaylistAnalysisService::class.java).setAction(CANCEL),PendingIntent.FLAG_IMMUTABLE))
                }
            }.build()
    }

    @Synchronized private fun releaseWake() {
        wake?.let { runCatching { if (it.isHeld) it.release() } }
        wake = null
    }

    override fun onDestroy() {
        stopping = true
        scope.cancel()
        releaseWake()
        if (worker != null) {
            MeloXAudioAnalysisRuntime.stop()
            PlaylistAnalysisRequest.finish()
        }
        super.onDestroy()
    }

    private companion object {
        const val ID = 1004
        const val TAG = "PlaylistAnalysis"
        const val CHANNEL = "melox_analysis"
        const val CANCEL = "com.lladlam.melox.STOP_ANALYSIS"
        const val TIMEOUT = 15 * 60_000L
    }
}
