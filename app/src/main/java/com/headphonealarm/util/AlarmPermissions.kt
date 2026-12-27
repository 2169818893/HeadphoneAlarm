package com.headphonealarm.util

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * 集中管理系统权限与特殊授权的跳转，避免散落在各处造成不一致。
 */
object AlarmPermissions {

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.getSystemService(AlarmManager::class.java) ?: return false
        return manager.canScheduleExactAlarms()
    }

    fun exactAlarmSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(
            Uri.fromParts("package", context.packageName, null)
        )
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Android 14 起全屏闹钟界面需要单独授权 */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val manager = context.getSystemService(NotificationManager::class.java) ?: return true
        return manager.canUseFullScreenIntent()
    }

    fun fullScreenIntentSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).setData(
            Uri.fromParts("package", context.packageName, null)
        )
    }

    fun openSettingsSafely(context: Context, intent: Intent?) {
        if (intent == null) return
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
    }

    /**
     * 是否已豁免电池优化。
     *
     * 国内定制 ROM（MIUI / EMUI / ColorOS 等）在电池优化开启时会限制后台唤醒，
     * 闹钟可能被延迟甚至完全不响，所以必须引导用户关闭。
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val manager = context.getSystemService(PowerManager::class.java) ?: return true
        return manager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun batteryOptimizationIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.fromParts("package", context.packageName, null))

    fun batteryOptimizationListIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    data class StartupGuide(val title: String, val steps: List<String>)

    /** 厂商自启动开关没有统一的 Android 查询接口，按设备给出设置关键词。 */
    fun startupGuide(): StartupGuide? {
        val device = (Build.BRAND + " " + Build.MANUFACTURER).lowercase()
        fun matches(vararg brands: String) = brands.any { it in device }

        return when {
            matches("vivo", "iqoo") -> StartupGuide("vivo / iQOO", listOf(
                "在设置中搜索「自启动」，允许耳机闹钟自启动。",
                "在「后台耗电管理」中允许后台高耗电。",
                "在权限管理中允许后台弹出界面，并开启锁屏通知。"
            ))
            matches("oppo", "oneplus", "realme", "oplus") -> StartupGuide("OPPO / 一加 / realme", listOf(
                "在「自启动管理」中允许耳机闹钟自启动。",
                "在「耗电管理」中允许后台活动。",
                "允许锁屏通知和后台弹出界面。"
            ))
            matches("huawei", "honor") -> StartupGuide("华为 / 荣耀", listOf(
                "在「应用启动管理」中找到耳机闹钟，关闭自动管理。",
                "在手动管理中允许自启动、关联启动和后台活动。",
                "在通知管理中开启锁屏通知。"
            ))
            matches("xiaomi", "redmi", "poco", "blackshark", "black shark") -> StartupGuide("小米 / HyperOS", listOf(
                "在应用信息中允许自启动。",
                "将省电策略设为「无限制」。",
                "在其他权限中允许后台弹出界面和锁屏显示。"
            ))
            else -> null
        }
    }

    /** 打开本应用的系统详情页。 */
    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))

    /** 需要在运行时申请的通知权限 */
    fun runtimePermissions(): Array<String> =
        notificationPermission()?.let { arrayOf(it) } ?: emptyArray()

    /** 通知权限名，仅 Android 13+ 需要运行时申请，低版本返回 null */
    @Suppress("InlinedApi") // 常量在编译期内联，仅在 SDK 33+ 分支内使用
    fun notificationPermission(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            null
        }
}
