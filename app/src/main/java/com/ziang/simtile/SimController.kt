package com.ziang.simtile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * SIM 卡状态读取 + 启用/禁用。
 *
 * 关键点：
 * 1. 状态优先用公开 SubscriptionManager API 读取。
 * 2. 禁用 SIM 后 activeSubscriptionInfoList 不再包含该卡，且 getAllSubscriptionInfoList
 *    需要 READ_PRIVILEGED_PHONE_STATE（普通 App 拿不到）。因此用两个手段兜底 subId：
 *    a) 进程内 + SharedPreferences 缓存 subId（卡不变则 subId 稳定）
 *    b) Shizuku 提权调用 ISub.getAllSubInfoList 读取全部订阅（含禁用卡）
 * 3. 切换必须走 ShizukuBinderWrapper(原始binder).transact()，由 Shizuku root 进程执行；
 *    直接对原始 binder transact 用 App UID，会缺权限 SecurityException。
 *
 * AOSP ISub.aidl 事务码（已在本机 ColorOS 16 验证）：
 *   1  = getAllSubInfoList(String, String) -> ParceledListSlice<SubscriptionInfo>
 *   41 = isSubscriptionEnabled(int)
 *   42 = getEnabledSubscriptionId(int)
 *   46 = setUiccApplicationsEnabled(boolean, int)
 */
object SimController {

    private const val TAG = "SimController"
    private const val DESCRIPTOR = "com.android.internal.telephony.ISub"
    private const val PREFS_NAME = "simtile_cache"

    private const val TRANSACTION_GET_ALL_SUB_INFO_LIST = 1
    private const val TRANSACTION_IS_SUBSCRIPTION_ENABLED = 41
    private const val TRANSACTION_GET_ENABLED_SUBSCRIPTION_ID = 42
    private const val TRANSACTION_SET_UICC_APPS_ENABLED = 46

    private val subIdCache = mutableMapOf<Int, Int>()

    /** 切换后的期望状态（slot -> (enabled, 时间戳)）：系统订阅状态更新有延迟，
     *  用短时乐观状态让磁贴立即反映点击结果，避免"关了卡但磁贴不熄灭"。 */
    private val pendingEnabled = mutableMapOf<Int, Pair<Boolean, Long>>()

    fun markPendingEnabled(slot: Int, enabled: Boolean) {
        pendingEnabled[slot] = enabled to System.currentTimeMillis()
    }

    data class SlotState(
        val present: Boolean,
        val enabled: Boolean,
        val subId: Int,
        val carrier: String? = null,
        val number: String? = null
    )

    fun isAvailable(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        Log.w(TAG, "isAvailable: $t")
        false
    }

    fun hasPhonePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED

    private fun activeSubscriptions(context: Context): List<SubscriptionInfo>? = try {
        (context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager)
            ?.activeSubscriptionInfoList
    } catch (t: Throwable) {
        Log.w(TAG, "activeSubscriptions: $t")
        null
    }

    // ---------- subId 缓存（持久化，跨进程/重启） ----------
    private fun loadCachedSubId(context: Context, slot: Int): Int {
        subIdCache[slot]?.let { return it }
        return try {
            val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt("subid_$slot", -1)
            if (v > 0) { subIdCache[slot] = v; v } else -1
        } catch (t: Throwable) { -1 }
    }

    private fun saveCachedSubId(context: Context, slot: Int, subId: Int) {
        if (subId <= 0) return
        subIdCache[slot] = subId
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt("subid_$slot", subId).apply()
        } catch (t: Throwable) { Log.w(TAG, "saveCachedSubId: $t") }
    }

    /**
     * 提权读取全部订阅（含禁用卡）。
     * getAllSubInfoList 返回 ParceledListSlice<SubscriptionInfo>，需读取 creator 后再取 List。
     */
    private fun privilegedAllSubscriptions(): List<SubscriptionInfo>? {
        val binder = wrappedIsubBinder() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            // ISub.getAllSubInfoList 的第一个参数是调用方包名，必须跟 applicationId 一致。
            // 包名从 com.example.simtile 改成 com.ziang.simtile 时这里漏改会导致提权读订阅失败。
            data.writeString("com.ziang.simtile")
            data.writeString(null)
            binder.transact(TRANSACTION_GET_ALL_SUB_INFO_LIST, data, reply, 0)
            reply.readException()
            // ParceledListSlice.CREATOR 从 Parcel 读出 ParceledListSlice，再 getList()
            val cls = Class.forName("android.content.pm.ParceledListSlice")
            val creator = cls.getField("CREATOR").get(null)
            val plistMethod = creator.javaClass.getMethod("createFromParcel", Parcel::class.java)
            val slice = plistMethod.invoke(creator, reply)
            @Suppress("UNCHECKED_CAST")
            val list = cls.getMethod("getList").invoke(slice) as? List<*>
            list?.filterIsInstance<SubscriptionInfo>()
        } catch (t: Throwable) {
            Log.w(TAG, "privilegedAllSubscriptions failed: $t")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** 解析 subId：公开 active → 提权 all → SharedPreferences 缓存 → ISub 兜底 */
    private fun resolveSubId(context: Context, slot: Int): Pair<Int, SubscriptionInfo?> {
        val activeInfo = activeSubscriptions(context)?.firstOrNull {
            it.simSlotIndex == slot && it.subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }
        if (activeInfo != null) {
            saveCachedSubId(context, slot, activeInfo.subscriptionId)
            return Pair(activeInfo.subscriptionId, activeInfo)
        }

        // 持久化缓存（卡首次启用时写入，禁用后仍可恢复）
        val cached = loadCachedSubId(context, slot)
        if (cached > 0) return Pair(cached, null)

        val fromIsub = transactInt(TRANSACTION_GET_ENABLED_SUBSCRIPTION_ID, slot) ?: -1
        if (fromIsub > 0) saveCachedSubId(context, slot, fromIsub)
        return Pair(fromIsub, null)
    }

    /** 读取卡槽状态。enabled 用提权 isSubscriptionEnabled 复核 */
    fun getSlotState(context: Context, slot: Int): SlotState {
        val (subId, info) = try {
            resolveSubId(context, slot)
        } catch (t: Throwable) {
            Log.e(TAG, "resolveSubId($slot) 异常: $t")
            Pair(loadCachedSubId(context, slot), null)
        }

        var enabled = if (subId > 0) {
            val active = activeSubscriptions(context)
            if (active?.any { it.subscriptionId == subId } == true) true
            else transactBool(TRANSACTION_IS_SUBSCRIPTION_ENABLED, subId)
        } else false

        // 切换后 2.5 秒内用期望状态覆盖（系统订阅状态更新有延迟）
        val pending = pendingEnabled[slot]
        if (pending != null && System.currentTimeMillis() - pending.second < 2500) {
            enabled = pending.first
        }

        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val simState = try {
            tm?.getSimState(slot) ?: TelephonyManager.SIM_STATE_UNKNOWN
        } catch (t: Throwable) {
            TelephonyManager.SIM_STATE_UNKNOWN
        }
        val present = subId > 0 || info != null ||
                simState != TelephonyManager.SIM_STATE_ABSENT

        return SlotState(
            present = present,
            enabled = enabled,
            subId = subId,
            carrier = info?.carrierName?.toString(),
            number = try { info?.number } catch (t: Throwable) { null }
        )
    }

    fun getSubIdForSlot(slotIndex: Int, context: Context? = null): Int {
        if (context != null) return resolveSubId(context, slotIndex).first
        subIdCache[slotIndex]?.let { return it }
        return transactInt(TRANSACTION_GET_ENABLED_SUBSCRIPTION_ID, slotIndex) ?: -1
    }

    fun isSubscriptionEnabled(subId: Int, context: Context? = null): Boolean {
        if (context != null && subId > 0 &&
            activeSubscriptions(context)?.any { it.subscriptionId == subId } == true
        ) return true
        return transactBool(TRANSACTION_IS_SUBSCRIPTION_ENABLED, subId)
    }

    fun canDisablePhysical(): Boolean = transactBool(45)

    private fun wrappedIsubBinder(): IBinder? = try {
        val raw = SystemServiceHelper.getSystemService("isub")
        if (raw == null) {
            Log.e(TAG, "wrappedIsubBinder: 原始 isub binder 为 null")
            null
        } else ShizukuBinderWrapper(raw)
    } catch (t: Throwable) {
        Log.e(TAG, "wrappedIsubBinder: $t")
        null
    }

    private fun transactInt(code: Int, arg: Int): Int? {
        val binder = wrappedIsubBinder() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(arg)
            binder.transact(code, data, reply, 0)
            reply.readException()
            reply.readInt()
        } catch (t: Throwable) {
            Log.e(TAG, "transactInt($code) failed: $t")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun transactBool(code: Int, arg: Int = 0): Boolean =
        transactInt(code, arg)?.let { it != 0 } ?: false

    /** 启用/禁用某张卡。AOSP: setUiccApplicationsEnabled(boolean enabled, int subscriptionId) */
    fun setSimEnabled(subId: Int, enabled: Boolean): Result<Unit> = try {
        val binder = wrappedIsubBinder()
            ?: return Result.failure(IllegalStateException("无法获取 ISub 服务，请确认 Shizuku 已授权"))
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(if (enabled) 1 else 0)
            data.writeInt(subId)
            Log.d(TAG, "setSimEnabled: subId=$subId enabled=$enabled code=$TRANSACTION_SET_UICC_APPS_ENABLED")
            binder.transact(TRANSACTION_SET_UICC_APPS_ENABLED, data, reply, 0)
            reply.readException()
            Log.d(TAG, "setSimEnabled: 成功")
            Result.success(Unit)
        } finally {
            data.recycle()
            reply.recycle()
        }
    } catch (t: Throwable) {
        Log.e(TAG, "setSimEnabled failed", t)
        Result.failure(t)
    }
}
