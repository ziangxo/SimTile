package com.ziang.simtile

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var statusBadge: TextView
    private lateinit var sim1Text: TextView
    private lateinit var sim2Text: TextView
    private lateinit var sim1Badge: TextView
    private lateinit var sim2Badge: TextView
    private lateinit var authButton: Button
    private lateinit var addTileButton: Button
    private lateinit var settingsButton: Button
    private val scope = CoroutineScope(Dispatchers.Main)

    private val permissionRequestCode = 1001
    private val shizukuRequestCode = 42

    private val mainHandler = Handler(Looper.getMainLooper())
    private var authPollRunnable: Runnable? = null
    private var lastAuthAvailable = false

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == shizukuRequestCode) {
            Log.d(TAG, "Shizuku 授权回调: requestCode=$requestCode grantResult=$grantResult")
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                // 回调时机可能早于 Shizuku 服务状态同步，用轮询兜底等待真正生效
                startAuthPoll()
            } else {
                statusText.text = "Shizuku 授权被拒绝"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.app_name)
        Shizuku.addRequestPermissionResultListener(shizukuListener)
        setContentView(buildUi())
        requestPhonePermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        val available = SimController.isAvailable()
        Log.d(TAG, "onResume isAvailable=$available")
        refreshStatus()
        lastAuthAvailable = available
        // 从 Shizuku 授权页返回时授权状态可能晚同步，轮询兜底捕获生效瞬间
        if (!available) startAuthPoll()
    }

    override fun onDestroy() {
        stopAuthPoll()
        Shizuku.removeRequestPermissionResultListener(shizukuListener)
        super.onDestroy()
    }

    /**
     * 授权后主动轮询 isAvailable()，捕获 Shizuku 授权状态同步的延迟。
     * 一旦从未授权变为已授权，立即刷新 UI 并通知所有磁贴刷新，实现"实时生效"。
     */
    private fun startAuthPoll(maxAttempts: Int = 24, intervalMs: Long = 250) {
        stopAuthPoll()
        var attempt = 0
        Log.d(TAG, "startAuthPoll 开始")
        val r = object : Runnable {
            override fun run() {
                attempt++
                val available = SimController.isAvailable()
                if (available != lastAuthAvailable) {
                    Log.d(TAG, "授权状态变化: $lastAuthAvailable -> $available (第 $attempt 次)")
                    lastAuthAvailable = available
                    if (available) onAuthGained() else refreshStatus()
                }
                if (available || attempt >= maxAttempts) {
                    Log.d(TAG, "轮询结束: available=$available attempt=$attempt")
                    authPollRunnable = null
                } else {
                    authPollRunnable = this
                    mainHandler.postDelayed(this, intervalMs)
                }
            }
        }
        authPollRunnable = r
        mainHandler.postDelayed(r, 150)
    }

    private fun stopAuthPoll() {
        authPollRunnable?.let { mainHandler.removeCallbacks(it) }
        authPollRunnable = null
    }

    /** 授权真正生效时：刷新 UI + 主动通知磁贴刷新 */
    private fun onAuthGained() {
        Log.d(TAG, "onAuthGained: 授权已实时生效")
        refreshStatus()
        Toast.makeText(this, "Shizuku 已授权", Toast.LENGTH_SHORT).show()
        for (cls in arrayOf(Sim1TileService::class.java, Sim2TileService::class.java)) {
            try {
                TileService.requestListeningState(this, ComponentName(this, cls))
            } catch (t: Throwable) {
                Log.w(TAG, "requestListeningState: $t")
            }
        }
    }

    private fun buildUi(): View {
        val root = ScrollView(this).apply { fitsSystemWindows = true }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = Ui.dp(this@MainActivity, 16)
            setPadding(pad, pad, pad, pad)
        }

        // 页头
        container.addView(TextView(this).apply {
            text = "双卡开关磁贴"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        container.addView(Ui.hint(this, "在控制中心一键启用 / 禁用双 SIM 卡", 13f))

        // 状态卡片
        val statusCard = Ui.card(this)
        statusCard.addView(Ui.statusRow(this, "Shizuku 状态").also {
            statusBadge = it.second
            Ui.setBadge(this, statusBadge, "检测中", Ui.BadgeKind.WARN)
        }.first)
        statusText = TextView(this).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, Ui.dp(this@MainActivity, 6), 0, 0)
        }
        statusCard.addView(statusText)
        authButton = Button(this).apply {
            text = "授权 Shizuku"
            Ui.styleButton(this@MainActivity, this, primary = true)
            setOnClickListener { requestShizuku() }
        }
        statusCard.addView(authButton)
        container.addView(statusCard)

        // 卡槽状态卡片
        container.addView(Ui.sectionTitle(this, "当前卡槽状态"))
        val simCard = Ui.card(this)
        simCard.addView(Ui.statusRow(this, "SIM 1").also { sim1Badge = it.second }.first)
        sim1Text = TextView(this).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        }
        simCard.addView(sim1Text)
        simCard.addView(Ui.divider(this))
        simCard.addView(Ui.statusRow(this, "SIM 2").also { sim2Badge = it.second }.first)
        sim2Text = TextView(this).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        }
        simCard.addView(sim2Text)
        container.addView(simCard)

        // 权限设置入口
        settingsButton = Button(this).apply {
            text = "权限设置"
            Ui.styleButton(this@MainActivity, this, primary = false)
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        container.addView(settingsButton)

        // 使用说明卡片
        container.addView(Ui.sectionTitle(this, "使用方法"))
        val guideCard = Ui.card(this)
        guideCard.addView(Ui.hint(this, getString(R.string.guide_text), 12f))
        container.addView(guideCard)

        addTileButton = Button(this).apply {
            text = "查看添加磁贴方法"
            Ui.styleButton(this@MainActivity, this, primary = false)
            setOnClickListener { addTiles() }
        }
        container.addView(addTileButton)

        container.addView(Ui.hint(this, getString(R.string.troubleshoot_text), 11f).apply {
            setPadding(0, Ui.dp(this@MainActivity, 14), 0, 0)
        })

        root.addView(container)
        return root
    }

    private fun requestPhonePermissionIfNeeded() {
        if (!SimController.hasPhonePermission(this)) {
            val perms = mutableListOf(Manifest.permission.READ_PHONE_STATE)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), permissionRequestCode)
        }
    }

    private fun requestShizuku() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(this, "Shizuku 未运行，请先启动 Shizuku 服务", Toast.LENGTH_LONG).show()
            statusText.text = "Shizuku 未运行，请先启动 Shizuku 服务"
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            onAuthGained()
            return
        }
        Shizuku.requestPermission(shizukuRequestCode)
        // 发起授权后立即开始轮询，实时捕获用户在授权页点"始终允许"后的生效瞬间
        startAuthPoll()
    }

    private fun addTiles() {
        Toast.makeText(
            this,
            "下拉状态栏打开控制中心 → 点编辑/铅笔图标 → 在「更多磁贴」里找到 SIM 1 / SIM 2 并添加",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun refreshStatus() {
        val available = SimController.isAvailable()
        val phoneOk = SimController.hasPhonePermission(this)
        statusText.text = when {
            !phoneOk -> "未授予电话权限 — 请在「权限设置」中开启，否则无法读取卡槽"
            available -> "已授权，可控制 SIM 卡"
            else -> "未授权 — 可点下方按钮授权；卡状态仍可读取"
        }
        Ui.setBadge(this, statusBadge,
            if (!phoneOk) "缺权限" else if (available) "已连接" else "未授权",
            if (!phoneOk) Ui.BadgeKind.WARN else if (available) Ui.BadgeKind.ON else Ui.BadgeKind.OFF)
        authButton.text = if (available) "Shizuku 已连接" else "授权 Shizuku"

        scope.launch {
            val (slot1, slot2) = withContext(Dispatchers.IO) {
                Pair(
                    SimController.getSlotState(this@MainActivity, 0),
                    SimController.getSlotState(this@MainActivity, 1)
                )
            }
            sim1Text.text = formatSlotDetail(slot1)
            sim2Text.text = formatSlotDetail(slot2)
            val s1Kind = if (!slot1.present && slot1.subId <= 0) Ui.BadgeKind.OFF
                else if (slot1.enabled) Ui.BadgeKind.ON else Ui.BadgeKind.OFF
            val s2Kind = if (!slot2.present && slot2.subId <= 0) Ui.BadgeKind.OFF
                else if (slot2.enabled) Ui.BadgeKind.ON else Ui.BadgeKind.OFF
            val s1Label = if (!slot1.present && slot1.subId <= 0) "未插卡" else if (slot1.enabled) "已启用" else "已禁用"
            val s2Label = if (!slot2.present && slot2.subId <= 0) "未插卡" else if (slot2.enabled) "已启用" else "已禁用"
            Ui.setBadge(this@MainActivity, sim1Badge, s1Label, s1Kind)
            Ui.setBadge(this@MainActivity, sim2Badge, s2Label, s2Kind)
        }
    }

    private fun formatSlotDetail(s: SimController.SlotState): String {
        if (!s.present && s.subId <= 0) return "该卡槽未检测到 SIM 卡"
        val carrier = s.carrier?.takeIf { it.isNotBlank() } ?: "未知运营商"
        val number = if (!s.number.isNullOrBlank()) " · ${s.number}" else ""
        return "$carrier$number · subId=${s.subId}"
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    companion object {
        private const val TAG = "SimTileAuth"
    }
}
