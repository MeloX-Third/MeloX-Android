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
    @Volatile private var limits = AnalysisBudget(1,1)
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var stopping = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            worker?.cancel() ?: stopSelf()
            return START_NOT_STICKY
        }
        if (worker != null) return START_NOT_STICKY
        val load = PlaylistAnalysisRequest.take()
        if (load == null) { stopSelf(); return START_NOT_STICKY }
        MeloXAudioAnalysisRuntime.start(0)
        hits.set(0)
        try {
            if (Build.VERSION.SDK_INT >= 26) notifications.createNotificationChannel(
                NotificationChannel(CHANNEL,"歌曲分析",NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null,null); enableVibration(false)
                })
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID,notice(),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID,notice())
            wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MeloX:PlaylistAnalysis").apply {
                setReferenceCounted(false); acquire(TIMEOUT)
            }
        } catch (e: Exception) {
            Log.e(TAG,"Cannot start analysis foreground service",e)
            PlaylistAnalysisRequest.finish(); stopSelf(); return START_NOT_STICKY
        }
        worker = scope.launch {
            var result = "歌曲分析完成"
            val started = SystemClock.elapsedRealtime()
            val monitor = launch {
                while (isActive) {
                    limits = measureBudget()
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
                releaseWake()
                if (!stopping) {
                    MeloXAudioAnalysisRuntime.stop()
                    PlaylistAnalysisRequest.finish()
                    MeloXPlaybackService.analysisBatchFinished()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    runCatching { notifications.notify(ID,notice(result)) }
                    Log.i(TAG,"Finished ${MeloXAudioAnalysisRuntime.progress.value} hits=${hits.get()} elapsedMs=${SystemClock.elapsedRealtime()-started}")
                    worker = null
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private class Source(val uri: Uri, val lease: AnalysisFile? = null) : Closeable {
        override fun close() { lease?.close() }
    }

    private suspend fun runPlaylist(items: List<MediaItem>) {
        val analyzer = MeloXAutoMixAudioAnalyzer(applicationContext)
        val inputs by lazy { applicationContext.createMediaInputs(manual = true) }
        fun MediaItem.key() = mediaId.toLongOrNull() ?: mediaId.hashCode().toLong()
        val seamless = MeloXAutoMixSettings.read(this).seamless
        analysisPipeline(items, budget = { limits }, cached = { item ->
            check(MeloXAudioAnalysisPreferences.persistentEnabled(this)) { "Analysis cache disabled" }
            if (seamless) analyzer.segments(item.key())?.hasSpectrum == true
            else analyzer.hasPersistentFullAnalysis(item.key())
        }, fetch = { item ->
            inputs.local(item)?.let { Source(it) } ?: inputs.prefetcher.materialize(item).let { lease ->
                Source(Uri.fromFile(lease.file),lease)
            }
        }, decode = { item, source ->
            MeloXAudioAnalysisLoad.begin()
            try { analyzer.analyze(item.key(),source.uri,manual = true,requireSpectrum = seamless) }
            finally { MeloXAudioAnalysisLoad.end() }
        }) { _, error, cached ->
            if (cached) hits.incrementAndGet()
            if (error != null) Log.w(TAG,"Item failed: ${error.javaClass.simpleName}")
            MeloXAudioAnalysisRuntime.advance(error != null)
            update(false)
        }
    }

    private fun measureBudget(): AnalysisBudget {
        val mem = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java)?.getMemoryInfo(mem)
        return analysisBudget(Runtime.getRuntime().availableProcessors(),
            getSystemService(BatteryManager::class.java)?.isCharging == true,power.isPowerSaveMode,
            if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else 0,
            mem.lowMemory || getSystemService(ActivityManager::class.java)?.isLowRamDevice == true,
            MeloXPlaybackService.analysisPlaybackActive(),
            getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false)
    }

    @Synchronized private fun update(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (stopping || !force && now-lastUpdate < 750) return
        lastUpdate = now
        wake?.acquire(TIMEOUT)
        runCatching { notifications.notify(ID,notice()) }
    }

    private fun notice(result: String? = null): Notification {
        val progress = MeloXAudioAnalysisRuntime.progress.value
        val open = PendingIntent.getActivity(this,ID,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val detail = if (progress.total == 0 && result == null) "正在读取歌曲列表…" else
            "已处理 ${progress.completed}/${progress.total} · 缓存 ${hits.get()} · 失败 ${progress.failed}"
        return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle(result ?: "正在提前分析歌曲").setContentText(detail).setContentIntent(open)
            .setOnlyAlertOnce(true).setSilent(true).setOngoing(result == null).setAutoCancel(result != null)
            .apply {
                if (result == null) {
                    setProgress(progress.total.coerceAtLeast(1),progress.completed,progress.total == 0)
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
