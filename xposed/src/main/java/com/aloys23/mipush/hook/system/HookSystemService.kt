package com.aloys23.mipush.hook.system

import android.app.NotificationManager
import android.os.Binder
import com.aloys23.xposed.AndroidAppHelper
import com.aloys23.xposed.XposedHelpers
import com.aloys23.mipush.common.IS_SYSTEM_HOOK_READY
import com.aloys23.mipush.hook.XLog
import com.aloys23.xposed.callMethod
import com.aloys23.xposed.callStaticMethod
import com.aloys23.xposed.get
import com.aloys23.xposed.hookMethod

class HookSystemService {
    companion object {
        private const val TAG = "HookSystemService"

        @Volatile
        private var systemHookReadyCached: Boolean = false

        @Volatile
        private var readyErrorLogged: Boolean = false

        val isSystemHookReady: Boolean
            get() {
                if (systemHookReadyCached) return true
                val ready = checkSystemHookReady()
                if (ready) {
                    systemHookReadyCached = true
                }
                return ready
            }

        private fun checkSystemHookReady(): Boolean {
            // Android 17 QPR2 移除了 NotificationManager#isSystemConditionProviderEnabled 包装方法，
            // 但底层 INotificationManager Binder 接口与服务端 Stub 仍保留该方法。
            // 优先直接通过 NotificationManager.getService() 调用 INotificationManager。
            val serviceResult = runCatching {
                val service = NotificationManager::class.java.callStaticMethod("getService")
                service?.callMethod("isSystemConditionProviderEnabled", IS_SYSTEM_HOOK_READY) as? Boolean
            }
            serviceResult.getOrNull()?.let { return it }

            // 兜底：兼容部分旧 ROM 或自定义 NotificationManager 实现
            val managerResult = runCatching {
                val nm = AndroidAppHelper.currentApplication().getSystemService(NotificationManager::class.java)
                nm.callMethod("isSystemConditionProviderEnabled", IS_SYSTEM_HOOK_READY) as? Boolean
            }
            managerResult.getOrNull()?.let { return it }

            if (!readyErrorLogged) {
                readyErrorLogged = true
                val err = serviceResult.exceptionOrNull() ?: managerResult.exceptionOrNull()
                XLog.e(TAG, "isSystemHookReady error", err)
            }
            return false
        }

    }

    fun hook(classLoader: ClassLoader) {
        val classNotificationManagerService = XposedHelpers.findClass("com.android.server.notification.NotificationManagerService", classLoader)

        classNotificationManagerService.hookMethod("onStart") {
            doAfter {
                XLog.d(TAG, "onStart invoked")
                val stubClass = thisObject!!.get<Any>("mService").javaClass
                hookPermission(stubClass)
                hookSystemReadyFlag(stubClass)
            }
        }

        //private boolean isPackageSuspendedForUser(String pkg, int uid)
        classNotificationManagerService.hookMethod("isPackageSuspendedForUser", String::class.java, Int::class.java) {
            doBefore {
                if (Binder.getCallingUid() == 1000) {
                    //suspend app can not show notification, fake its state
                    result = false
                }
            }
        }


        val classShortcutService = XposedHelpers.findClass("com.android.server.pm.ShortcutService", classLoader)
        ShortcutPermissionHooker.hook(classShortcutService)
    }

    private fun hookSystemReadyFlag(stubClass: Class<Any>) {
        stubClass.hookMethod("isSystemConditionProviderEnabled", String::class.java) {
            doBefore {
                if (args[0] == IS_SYSTEM_HOOK_READY) {
                    result = true
                }
            }
        }
    }

    private fun hookPermission(stubClass: Class<Any>) {
        NmsPermissionHooker.hook(stubClass)
    }
}