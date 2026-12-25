package com.flipafk.hub.dexb

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentName
import android.graphics.Point
import android.graphics.Rect
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.Display
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Quản lý cửa sổ One UI Desktop (tổng quan Recents, chế độ toàn màn hình immersive.navigation
 * cho cửa sổ freeform tối đa, và chính sách bàn phím ảo IME trên màn hình ngoài) —
 * sao chép nguyên bản DesktopWindows.java trong DexB Cá Nhân 1.6.
 */
@SuppressLint("PrivateApi")
class DexbDesktopWindows(
    private val shell: DexbDesktopService,
    private val display: Display
) {
    private val displayId: Int = display.displayId
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val overview = ComponentName(
        "com.sec.android.app.launcher",
        "com.android.quickstep.RecentsActivity"
    )

    private val manager: Any
    private val tasksMethod: Method
    private val modeMethod: Method
    private val focusedField: Field
    private val visibleField: Field
    private val tokenField: Field
    private val taskDisplayField: Field
    private val transactionClass: Class<*>
    private val windowTokenClass: Class<*>
    private val organizer: Any
    private val applyMethod: Method
    private val wmApi: Class<*>
    private val wm: Any

    private val navigation: DexbSessionSetting
    private val keyboard: DexbSessionSetting

    private var previousIme: Int? = null
    private var wantsKeyboard = false
    private var hasKeyboard = false
    private var closed = false
    private var reported = false

    init {
        val atmClass = Class.forName("android.app.ActivityTaskManager")
        manager = atmClass.getMethod("getService").invoke(null)!!
        val iAtmClass = Class.forName("android.app.IActivityTaskManager")
        tasksMethod = iAtmClass.getMethod(
            "getTasks",
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        val taskInfoClass = Class.forName("android.app.TaskInfo")
        modeMethod = taskInfoClass.getMethod("getWindowingMode")
        focusedField = taskInfoClass.getField("isFocused")
        visibleField = taskInfoClass.getField("isVisible")
        tokenField = taskInfoClass.getField("token")
        taskDisplayField = taskInfoClass.getField("displayId")

        transactionClass = Class.forName("android.window.WindowContainerTransaction")
        windowTokenClass = Class.forName("android.window.WindowContainerToken")
        organizer = iAtmClass.getMethod("getWindowOrganizerController").invoke(manager)!!
        val organizerClass = Class.forName("android.window.IWindowOrganizerController")
        applyMethod = organizerClass.getMethod("applyTransaction", transactionClass)

        wmApi = Class.forName("android.view.IWindowManager")
        val smClass = Class.forName("android.os.ServiceManager")
        val windowBinder = smClass.getMethod("getService", String::class.java).invoke(null, "window") as IBinder
        val wmStub = Class.forName("android.view.IWindowManager\$Stub")
        wm = wmStub.getMethod("asInterface", IBinder::class.java).invoke(null, windowBinder)!!

        navigation = DexbSessionSetting(shell, "global", "policy_control")
        keyboard = DexbSessionSetting(shell, "secure", "show_ime_with_hard_keyboard")
        navigation.recover()
        keyboard.recover()
    }

    @Suppress("UNCHECKED_CAST")
    @Throws(Exception::class)
    private fun desktopTasks(): List<ActivityManager.RunningTaskInfo> {
        return tasksMethod.invoke(manager, 64, false, false, displayId) as List<ActivityManager.RunningTaskInfo>
    }

    @Throws(Exception::class)
    private fun firstVisible(): ActivityManager.RunningTaskInfo? {
        for (task in desktopTasks()) {
            if (taskDisplayField.getInt(task) != displayId) continue
            if (!visibleField.getBoolean(task)) continue
            if (task.topActivity == null) continue
            return task
        }
        return null
    }

    @Throws(Exception::class)
    private fun fillOverview(task: ActivityManager.RunningTaskInfo) {
        val wct = transactionClass.getConstructor().newInstance()
        val taskToken = tokenField.get(task)
        transactionClass
            .getMethod("setWindowingMode", windowTokenClass, Int::class.javaPrimitiveType)
            .invoke(wct, taskToken, 1) // WINDOWING_MODE_FULLSCREEN = 1
        transactionClass
            .getMethod("setBounds", windowTokenClass, Rect::class.java)
            .invoke(wct, taskToken, Rect())
        applyMethod.invoke(organizer, wct)
        Log.i(TAG, "Expanded One UI overview on display $displayId")
    }

    @Throws(Exception::class)
    private fun prepareOverview() {
        val waitLauncherDeadline = SystemClock.elapsedRealtime() + 3_000L
        var visible = firstVisible()
        while (visible == null && SystemClock.elapsedRealtime() < waitLauncherDeadline) {
            Thread.sleep(80L)
            visible = firstVisible()
        }
        if (visible == null) return
        if (visible.topActivity?.className != "com.honeyspace.dexservice.SecondaryLauncher") return

        val dispArg = displayId.toString()
        shell.run(arrayOf("/system/bin/input", "-d", dispArg, "keyevent", "KEYCODE_APP_SWITCH"))

        val overviewDeadline = SystemClock.elapsedRealtime() + 2_500L
        var expandedAt = 0L
        while (SystemClock.elapsedRealtime() < overviewDeadline) {
            val top = firstVisible()
            if (top != null && overview == top.topActivity) {
                val winMode = modeMethod.invoke(top) as Int
                if (winMode != 1) {
                    fillOverview(top)
                }
                if (expandedAt == 0L) {
                    expandedAt = SystemClock.elapsedRealtime()
                } else if (SystemClock.elapsedRealtime() - expandedAt >= 500L) {
                    break
                }
            } else if (top != null && top.topActivity?.packageName != "com.sec.android.app.launcher") {
                return
            }
            Thread.sleep(70L)
        }

        val currentTop = firstVisible()
        if (currentTop == null || overview != currentTop.topActivity) return

        shell.run(arrayOf("/system/bin/input", "-d", dispArg, "keyevent", "KEYCODE_HOME"))
        val homeDeadline = SystemClock.elapsedRealtime() + 1_500L
        while (SystemClock.elapsedRealtime() < homeDeadline) {
            val top = firstVisible()
            if (top != null && overview != top.topActivity) {
                break
            }
            Thread.sleep(70L)
        }
        Log.i(TAG, "Prepared native overview on display $dispArg")
    }

    @Suppress("DEPRECATION")
    @Synchronized
    private fun update() {
        if (closed) return
        try {
            val tasks = desktopTasks()
            val size = Point()
            display.getRealSize(size)
            val fullBounds = Rect(0, 0, size.x, size.y)
            var immersivePkg: String? = null

            for (task in tasks) {
                if (taskDisplayField.getInt(task) != displayId) continue
                val top = task.topActivity ?: continue
                val winMode = modeMethod.invoke(task) as Int
                if (overview == top) {
                    if (winMode != 1) {
                        fillOverview(task)
                    }
                    continue
                }
                if (focusedField.getBoolean(task) &&
                    visibleField.getBoolean(task) &&
                    winMode == 5 // WINDOWING_MODE_FREEFORM
                ) {
                    val config = task.javaClass.getField("configuration").get(task)!!
                    val winConfig = config.javaClass.getField("windowConfiguration").get(config)!!
                    val bounds = winConfig.javaClass.getMethod("getBounds").invoke(winConfig) as Rect
                    if (fullBounds == bounds) {
                        immersivePkg = top.packageName
                    }
                }
            }

            val policyValue = immersivePkg?.let { "immersive.navigation=$it" }
            navigation.apply(policyValue, true)
            reported = false
        } catch (e: Exception) {
            if (!reported) {
                Log.w(TAG, "Updating external desktop", e)
                reported = true
            }
        }
    }

    @Throws(Exception::class)
    private fun applyKeyboard() {
        val value = when {
            wantsKeyboard -> "1"
            hasKeyboard -> "0"
            else -> null
        }
        keyboard.apply(value, false)
    }

    @Synchronized
    fun hardwareKeyboard(present: Boolean) {
        if (closed) return
        try {
            hasKeyboard = present
            applyKeyboard()
        } catch (e: Exception) {
            Log.w(TAG, "Updating keyboard", e)
        }
    }

    @Synchronized
    @Throws(Exception::class)
    fun keyboard(enable: Boolean) {
        if (closed) return
        if (previousIme == null) {
            val getPolicy = wmApi.getMethod("getDisplayImePolicy", Int::class.javaPrimitiveType)
            previousIme = getPolicy.invoke(wm, displayId) as Int
        }
        val setPolicy = wmApi.getMethod(
            "setDisplayImePolicy",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        // DISPLAY_IME_POLICY_LOCAL = 0 -> hiện bàn phím ngay trên màn hình Desktop ngoài
        setPolicy.invoke(wm, displayId, 0)
        wantsKeyboard = enable
        applyKeyboard()
    }

    fun start() {
        try {
            prepareOverview()
        } catch (e: Exception) {
            Log.w(TAG, "Desktop overview initialization", e)
        }
        worker.scheduleWithFixedDelay({ update() }, 0L, 350L, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun close() {
        closed = true
        worker.shutdownNow()
        for (setting in arrayOf(navigation, keyboard)) {
            try {
                setting.recover()
            } catch (e: Exception) {
                Log.w(TAG, "Restoring setting", e)
            }
        }
        val prev = previousIme
        if (prev != null && display.isValid) {
            try {
                val setPolicy = wmApi.getMethod(
                    "setDisplayImePolicy",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                setPolicy.invoke(wm, displayId, prev)
            } catch (e: Exception) {
                Log.w(TAG, "Restoring display keyboard", e)
            }
        }
    }

    companion object {
        private const val TAG = "PixdeskDexbWindows"
    }
}
