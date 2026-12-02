package com.ziang.simtile

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.util.Log
import rikka.shizuku.Shizuku

/**
 * 全局 Application：监听 Shizuku 授权结果和 binder 到达事件。
 * 授权生效采用"轮询等待"而非固定延迟——因为 Shizuku 授权状态同步有不可预测的延迟，
 * 固定延迟刷新可能太早，导致"授权后要进 Shizuku 开关一次才生效"。
 */
class SimTileApp : Application() {

    companion object {
        private const val TAG = "SimTileApp"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pollRunnable: Runnable? = null

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            Log.d(TAG, "Shizuku 授权成功，开始轮询等待生效")
            startRefreshPoll()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.d(TAG, "Shizuku binder 到达，开始轮询等待生效")
        startRefreshPoll()
    }

    override fun onCreate() {
        super.onCreate()
        try {
            Shizuku.addRequestPermissionResultListener(permissionListener)
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        } catch (t: Throwable) {
            Log.w(TAG, "注册 Shizuku 监听失败: $t")
        }
    }

    /**
     * 轮询直到 Shizuku 真正可用，然后刷新磁贴。
     * 每次状态变为可用都刷一次；即使暂时不可用也周期性尝试，覆盖授权状态同步延迟。
     */
    private fun startRefreshPoll(maxAttempts: Int = 24, intervalMs: Long = 250) {
        pollRunnable?.let { mainHandler.removeCallbacks(it) }
        var attempt = 0
        var lastAvailable = false
        val r = object : Runnable {
            override fun run() {
                attempt++
                val available = SimController.isAvailable()
                if (available && !lastAvailable) {
                    Log.d(TAG, "授权已生效（第 $attempt 次），刷新磁贴")
                    refreshAllTiles()
                }
                lastAvailable = available
                if (available || attempt >= maxAttempts) {
                    pollRunnable = null
                } else {
                    pollRunnable = this
                    mainHandler.postDelayed(this, intervalMs)
                }
            }
        }
        pollRunnable = r
        mainHandler.postDelayed(r, 150)
    }

    private fun refreshAllTiles() {
        for (cls in arrayOf(Sim1TileService::class.java, Sim2TileService::class.java)) {
            try {
                TileService.requestListeningState(this, ComponentName(this, cls))
            } catch (t: Throwable) {
                Log.w(TAG, "requestListeningState: $t")
            }
        }
    }
}
