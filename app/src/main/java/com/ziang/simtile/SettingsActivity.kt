package com.ziang.simtile

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku

/**
 * 权限设置页：集中引导本 App 需要的四项权限。
 */
class SettingsActivity : Activity() {

    private lateinit var phonePermBadge: TextView
    private lateinit var writePermBadge: TextView
    private lateinit var popupPermBadge: TextView
    private lateinit var shizukuPermBadge: TextView

    private val phonePermCode = 2001
    private val shizukuReqCode = 2002

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == shizukuReqCode) refreshStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "权限设置"
        Shizuku.addRequestPermissionResultListener(shizukuListener)
        setContentView(buildUi())
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuListener)
        super.onDestroy()
    }

    private fun buildUi(): View {
        val root = ScrollView(this).apply { fitsSystemWindows = true }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = Ui.dp(this@SettingsActivity, 16)
            setPadding(pad, pad, pad, pad)
        }

        box.addView(TextView(this).apply {
            text = "权限设置"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        box.addView(Ui.hint(this, "下列权限用于读取卡槽状态与控制 SIM 卡开关，按需开启", 13f).apply {
            setPadding(0, Ui.dp(this@SettingsActivity, 4), 0, Ui.dp(this@SettingsActivity, 8))
        })

        // 1. 电话权限
        val card1 = Ui.card(this)
        card1.addView(Ui.statusRow(this, "① 电话权限").also { phonePermBadge = it.second }.first)
        card1.addView(Ui.hint(this, "读取 SIM 卡状态、运营商和手机号。必须开启，否则无法读取卡槽。"))
        card1.addView(Button(this).apply {
            text = "授予电话权限"
            Ui.styleButton(this@SettingsActivity, this, primary = true)
            setOnClickListener {
                ActivityCompat.requestPermissions(
                    this@SettingsActivity,
                    arrayOf(Manifest.permission.READ_PHONE_STATE),
                    phonePermCode
                )
            }
        })
        box.addView(card1)

        // 2. 修改系统设置
        val card2 = Ui.card(this)
        card2.addView(Ui.statusRow(this, "② 修改系统设置").also { writePermBadge = it.second }.first)
        card2.addView(Ui.hint(this, "ColorOS 上切换 SIM 卡可能依赖该权限。点击后跳转到系统开关页，打开本 App 的开关即可。"))
        card2.addView(Button(this).apply {
            text = "前往开启「修改系统设置」"
            Ui.styleButton(this@SettingsActivity, this, primary = false)
            setOnClickListener {
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (t: Throwable) {
                    Toast.makeText(this@SettingsActivity, "该机型不支持直接跳转，请到设置中搜索「修改系统设置」", Toast.LENGTH_LONG).show()
                }
            }
        })
        box.addView(card2)

        // 3. 后台弹出界面（ColorOS 特有）
        val card3 = Ui.card(this)
        card3.addView(Ui.statusRow(this, "③ 后台弹出界面").also { popupPermBadge = it.second }.first)
        card3.addView(Ui.hint(this, "ColorOS 专属权限。不开启会导致磁贴点击后无法响应。\n路径：设置 → 应用管理 → 本 App → 权限管理 → 后台弹出界面 → 允许。"))
        card3.addView(Button(this).apply {
            text = "前往应用详情页"
            Ui.styleButton(this@SettingsActivity, this, primary = false)
            setOnClickListener {
                try {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (t: Throwable) {
                    Toast.makeText(this@SettingsActivity, "请到 设置 → 应用管理 中找到本 App", Toast.LENGTH_LONG).show()
                }
            }
        })
        box.addView(card3)

        // 4. Shizuku
        val card4 = Ui.card(this)
        card4.addView(Ui.statusRow(this, "④ Shizuku").also { shizukuPermBadge = it.second }.first)
        card4.addView(Ui.hint(this, "通过 Shizuku 提权执行 SIM 卡切换（免 Root）。需先启动 Shizuku 服务再授权。"))
        card4.addView(Button(this).apply {
            text = "授权 Shizuku"
            Ui.styleButton(this@SettingsActivity, this, primary = true)
            setOnClickListener { requestShizuku() }
        })
        box.addView(card4)

        root.addView(box)
        return root
    }

    private fun requestShizuku() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(this, "Shizuku 未运行，请先启动 Shizuku 服务", Toast.LENGTH_LONG).show()
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Shizuku 已授权", Toast.LENGTH_SHORT).show()
            refreshStatus()
            return
        }
        Shizuku.requestPermission(shizukuReqCode)
    }

    private fun refreshStatus() {
        val phoneOk = SimController.hasPhonePermission(this)
        Ui.setBadge(this, phonePermBadge, if (phoneOk) "已授予" else "未授予",
            if (phoneOk) Ui.BadgeKind.ON else Ui.BadgeKind.OFF)

        val writeOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Settings.System.canWrite(this) else true
        Ui.setBadge(this, writePermBadge, if (writeOk) "已开启" else "未开启",
            if (writeOk) Ui.BadgeKind.ON else Ui.BadgeKind.OFF)

        Ui.setBadge(this, popupPermBadge, "需手动确认", Ui.BadgeKind.WARN)

        val shizukuOk = SimController.isAvailable()
        Ui.setBadge(this, shizukuPermBadge, if (shizukuOk) "已授权并运行" else "未授权",
            if (shizukuOk) Ui.BadgeKind.ON else Ui.BadgeKind.OFF)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == phonePermCode) refreshStatus()
    }
}
