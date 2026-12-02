package com.ziang.simtile

import android.content.ComponentName
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

abstract class BaseSimTileService : TileService() {

    companion object {
        private const val TAG = "SimTile"
    }

    /** 卡槽索引：0 = SIM1，1 = SIM2 */
    abstract val slotIndex: Int
    abstract val tileLabel: String

    private val scope = CoroutineScope(Dispatchers.Main)

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        Log.d(TAG, "$tileLabel onClick")

        // 用公开 API 拿到当前真实状态（不依赖 Shizuku、不依赖隐藏事务码）
        val state = SimController.getSlotState(this, slotIndex)
        Log.d(TAG, "$tileLabel state: present=${state.present} enabled=${state.enabled} subId=${state.subId}")
        if (state.subId <= 0) {
            toast("卡槽 ${slotIndex + 1} 未检测到 SIM 卡")
            refreshTile()
            return
        }

        val targetEnabled = !state.enabled
        toast("正在${if (targetEnabled) "启用" else "禁用"} $tileLabel …")

        // 立即设置乐观状态并刷新磁贴，让用户马上看到点击反馈
        SimController.markPendingEnabled(slotIndex, targetEnabled)
        refreshTile()

        // 不再用 isAvailable() 前置拦截：TileService 中 Shizuku.checkSelfPermission()
        // 时机不可靠，容易误判为未授权。真正的提权由 ShizukuBinderWrapper 完成，
        // 成功/失败以 transact 结果为准。
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                SimController.setSimEnabled(state.subId, targetEnabled)
            }
            Log.d(TAG, "$tileLabel 切换结果: ${result.isSuccess} err=${result.exceptionOrNull()?.message}")
            if (!result.isSuccess) {
                // 失败则撤销乐观状态
                SimController.markPendingEnabled(slotIndex, state.enabled)
            }
            toast(
                if (result.isSuccess) {
                    "$tileLabel 已${if (targetEnabled) "启用" else "禁用"}"
                } else {
                    "切换失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                }
            )
            requestListeningState()
            refreshTile()
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val state = SimController.getSlotState(this, slotIndex)
        val enabled = state.enabled

        tile.state = when {
            enabled -> Tile.STATE_ACTIVE
            state.present -> Tile.STATE_INACTIVE
            else -> Tile.STATE_UNAVAILABLE
        }
        tile.label = tileLabel
        tile.contentDescription = "$tileLabel，${if (enabled) "已启用" else "已禁用"}"
        // 亮/暗两态使用同一个图标资源：图案完全一致，状态区分交给磁贴
        // STATE_ACTIVE/INACTIVE 自动着色（绿底亮 / 灰底暗），避免旧图标位图缓存问题
        tile.icon = Icon.createWithResource(this, R.drawable.ic_sim_on)
        tile.updateTile()
    }

    /** 通知系统重新调用本 TileService 的 onStartListening */
    private fun requestListeningState() {
        try {
            TileService.requestListeningState(this, ComponentName(this, javaClass))
        } catch (t: Throwable) {
            // 部分定制系统不支持，忽略；本地 refreshTile 仍会执行
        }
    }

    private fun toast(msg: String) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            // ColorOS 未开「后台弹出界面」时 Toast 可能受限，忽略
        }
    }
}
