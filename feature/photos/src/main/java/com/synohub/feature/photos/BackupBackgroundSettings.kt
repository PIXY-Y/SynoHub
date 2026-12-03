package com.synohub.feature.photos

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi

private const val CHANNEL = "synohub_photo_backup"
private fun Context.notifyAllowed(): Boolean = (Build.VERSION.SDK_INT < 33 ||
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED) &&
    getSystemService(NotificationManager::class.java).areNotificationsEnabled()

private fun Context.batteryExempt() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
internal fun backupNotification(context:Context, uploaded:Int):Notification {
    val manager=context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(CHANNEL, bi("照片备份","Photo backup"),NotificationManager.IMPORTANCE_LOW))
    return Notification.Builder(context,CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle(bi("正在后台备份照片","Backing up photos in the background"))
        .setContentText(bi("本次已上传 $uploaded 项","Uploaded this run: $uploaded"))
        .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
}
internal fun showBackupNotification(context:Context, id:Int, uploaded:Int) {
    if(context.notifyAllowed()) context.getSystemService(NotificationManager::class.java).notify(id,backupNotification(context,uploaded))
}
internal fun dismissBackupNotification(context:Context,id:Int) = context.getSystemService(NotificationManager::class.java).cancel(id)

@Composable internal fun BackupBackgroundSettings(){
    val context=LocalContext.current
    val prompted=remember { context.getSharedPreferences("photo_backup_permissions",Context.MODE_PRIVATE) }
    var notifications by remember { mutableStateOf(context.notifyAllowed()) }
    var unrestricted by remember { mutableStateOf(context.batteryExempt()) }
    var awaitingNotice by rememberSaveable { mutableStateOf(false) }
    val settings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
        notifications=context.notifyAllowed();unrestricted=context.batteryExempt()
    }
    val appPage=Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package",context.packageName,null))
    fun openBatteryRequest(){
        try { settings.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,appPage.data)) }
        catch(_:ActivityNotFoundException){ settings.launch(appPage) }
    }
    fun requestBatteryOnce(){
        if(!context.batteryExempt() && !prompted.getBoolean("battery",false)){
            prompted.edit().putBoolean("battery",true).apply();openBatteryRequest()
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
        awaitingNotice=false;notifications=context.notifyAllowed();requestBatteryOnce()
    }
    LaunchedEffect(Unit) {
        if(awaitingNotice) return@LaunchedEffect
        if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED &&
            !prompted.getBoolean("notification",false)){
            prompted.edit().putBoolean("notification",true).apply();awaitingNotice=true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else requestBatteryOnce()
    }
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(bi("后台备份","Background backup"),style=MaterialTheme.typography.titleSmall)
        Text(bi("锁屏或离开 App 后仍会按网络和充电规则备份。没有新照片时不常驻空转，Android 通常每 15 分钟或更晚检查一次。","Backups can run after you leave the app or lock the screen, subject to your network and charging rules. Android checks about every 15 minutes or later; no idle service is kept running."),style=MaterialTheme.typography.bodySmall)
        Text(listOf(if(unrestricted)bi("后台电池限制：已放行","Battery optimization: exempt") else bi("后台电池限制：系统默认","Battery optimization: system default"),
            if(notifications)bi("进度通知：已允许","Notifications: on") else bi("进度通知：未允许","Notifications: off")).joinToString(" · "),style=MaterialTheme.typography.bodySmall)
        Row {
            if(!notifications) TextButton(onClick={
                settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
            }){Text(bi("允许进度通知","Enable progress notifications"))}
            if(!unrestricted) TextButton(onClick={openBatteryRequest()}){Text(bi("允许后台运行","Allow background operation"))}
        }
        if(!notifications) Text(bi("通知只用于显示进度，拒绝后备份仍会运行。","Notifications show progress only; backups also work without them."),style=MaterialTheme.typography.bodySmall)
    }
}
