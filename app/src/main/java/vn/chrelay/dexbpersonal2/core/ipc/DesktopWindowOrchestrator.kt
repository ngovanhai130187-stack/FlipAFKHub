package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.graphics.Point
import android.graphics.Rect
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.annotation.Keep
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Điều phối cửa sổ trên màn hình One UI Desktop (`UID 2000`):
 * - Chuẩn hóa màn hình đa nhiệm (`RecentsActivity`) sang fullscreen tránh vỡ bố cục.
 * - Quản lý `immersive.navigation` khi cửa sổ freeform phóng toàn màn hình.
 * - Ép bàn phím ảo hiển thị đúng trên màn hình Desktop (`DISPLAY_IME_POLICY_LOCAL = 0`)
 *   và khôi phục toàn bộ cài đặt nguyên tử khi kết thúc phiên.
 */
@Keep
@SuppressLint("PrivateApi")
class DesktopWindowOrchestrator(
    private val runCommand: (Array<String>) -> String,
    private val display: Display
) {
    private val displayId: Int = display.displayId
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val overviewComponent = ComponentName(
        "com.sec.android.app.launcher",
        "com.android.quickstep.RecentsActivity"
    )

    private val atmService: Any
    private val getTasksMethod: Method
    private val getWindowingModeMethod: Method
    private val focusedField: Field
    private val visibleField: Field
    private val tokenField: Field
    private val taskDisplayField: Field
    private val wctClass: Class<*>
    private val windowTokenClass: Class<*>
    private val organizer: Any
    private val applyTransactionMethod: Method
    private val wmApi: Class<*>
    private val wmService: Any

    private val navigationSetting: AtomicSessionSetting
    private val keyboardSetting: AtomicSessionSetting

    private var previousImePolicy: Int? = null
    private var wantsSoftKeyboard = false
    private var hasHardwareKeyboard = false
    private var closed = false
    private var reportedUpdateError = false
    private val knownTasks = HashSet<Int>()
    private val keepFullscreen: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var arrivalsReady = false

    /** Mở app thành cửa sổ thay vì giữ chế độ toàn màn hình mà app nhớ từ điện thoại. */
    @Volatile var floatingWindows = true
    /** Ẩn thanh tác vụ khi có cửa sổ đang mở; rê chuột xuống đáy thì hiện lại. */
    @Volatile var autoHideTaskbar = false

    init {
        val atmClass = Class.forName("android.app.ActivityTaskManager")
        atmService = atmClass.getMethod("getService").invoke(null)!!
        val iAtmClass = Class.forName("android.app.IActivityTaskManager")
        getTasksMethod = iAtmClass.getMethod(
            "getTasks",
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        val taskInfoClass = Class.forName("android.app.TaskInfo")
        getWindowingModeMethod = taskInfoClass.getMethod("getWindowingMode")
        focusedField = taskInfoClass.getField("isFocused")
        visibleField = taskInfoClass.getField("isVisible")
        tokenField = taskInfoClass.getField("token")
        taskDisplayField = taskInfoClass.getField("displayId")

        wctClass = Class.forName("android.window.WindowContainerTransaction")
        windowTokenClass = Class.forName("android.window.WindowContainerToken")
        organizer = iAtmClass.getMethod("getWindowOrganizerController").invoke(atmService)!!
        val organizerClass = Class.forName("android.window.IWindowOrganizerController")
        applyTransactionMethod = organizerClass.getMethod("applyTransaction", wctClass)

        wmApi = Class.forName("android.view.IWindowManager")
        val smClass = Class.forName("android.os.ServiceManager")
        val windowBinder = smClass.getMethod("getService", String::class.java).invoke(null, "window") as IBinder
        val wmStub = Class.forName("android.view.IWindowManager\$Stub")
        wmService = wmStub.getMethod("asInterface", IBinder::class.java).invoke(null, windowBinder)!!

        navigationSetting = AtomicSessionSetting(runCommand, "global", "policy_control")
        keyboardSetting = AtomicSessionSetting(runCommand, "secure", "show_ime_with_hard_keyboard")
        runCatching { navigationSetting.recover() }
        runCatching { keyboardSetting.recover() }
    }

    fun applyOptions(options: DesktopSessionOptions) {
        floatingWindows = options.floatingWindows
        autoHideTaskbar = options.autoHideTaskbar
    }

    @Suppress("UNCHECKED_CAST")
    @Throws(Exception::class)
    fun desktopTasks(): List<ActivityManager.RunningTaskInfo> {
        return getTasksMethod.invoke(atmService, 64, false, false, displayId) as List<ActivityManager.RunningTaskInfo>
    }

    fun currentTopComponent(): String {
        return runCatching {
            firstVisible()?.topActivity?.flattenToShortString().orEmpty()
        }.getOrDefault("")
    }

    /** Các Activity đang hiện trên màn hình này, trên cùng đứng trước. */
    fun visibleComponents(): List<String> = runCatching {
        desktopTasks()
            .filter { taskDisplayField.getInt(it) == displayId && visibleField.getBoolean(it) }
            .mapNotNull { it.topActivity?.flattenToShortString() }
    }.getOrDefault(emptyList())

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
    private fun expandOverviewTask(task: ActivityManager.RunningTaskInfo) {
        val wct = wctClass.getConstructor().newInstance()
        val taskToken = tokenField.get(task)
        wctClass
            .getMethod("setWindowingMode", windowTokenClass, Int::class.javaPrimitiveType)
            .invoke(wct, taskToken, 1)
        wctClass
            .getMethod("setBounds", windowTokenClass, Rect::class.java)
            .invoke(wct, taskToken, Rect())
        applyTransactionMethod.invoke(organizer, wct)
    }

    /**
     * App vừa sang desktop ở chế độ toàn màn hình (Android nhớ chế độ dùng gần nhất trên điện thoại) được mở lại
     * thành cửa sổ như DeX. Chỉ làm lúc app mới tới, để cửa sổ người dùng tự phóng to vẫn giữ nguyên.
     */
    private fun windowNewArrivals(tasks: List<ActivityManager.RunningTaskInfo>) {
        val present = HashSet<Int>()
        for (task in tasks) {
            if (taskDisplayField.getInt(task) != displayId) continue
            val packageName = (task.baseActivity ?: task.topActivity ?: continue).packageName
            present.add(task.taskId)
            if (!knownTasks.add(task.taskId) || !arrivalsReady) continue
            val fullscreen = getWindowingModeMethod.invoke(task) as Int == 1
            if (!floatingWindows || !fullscreen || packageName in ignoredPackages || packageName in keepFullscreen) continue
            runCatching { reopen(task.taskId, 5) }
                .onFailure { Log.w(TAG, "Cannot reopen task ${task.taskId} as window", it) }
        }
        knownTasks.retainAll(present)
        arrivalsReady = true
    }

    /** Các ứng dụng đang mở trên desktop, không tính màn hình chính và thành phần hệ thống. */
    fun appTasks(): List<DesktopTask> = appTaskInfos().map { task ->
        DesktopTask(
            taskId = task.taskId,
            packageName = packageOf(task)!!,
            visible = visibleField.getBoolean(task),
            focused = focusedField.getBoolean(task),
            fullscreen = getWindowingModeMethod.invoke(task) as Int == 1
        )
    }

    private fun packageOf(task: ActivityManager.RunningTaskInfo): String? =
        (task.baseActivity ?: task.topActivity)?.packageName

    private fun appTaskInfos(): List<ActivityManager.RunningTaskInfo> = desktopTasks().filter {
        val component = it.baseActivity ?: it.topActivity
        taskDisplayField.getInt(it) == displayId && component != null &&
            component.packageName !in systemPackages && component.className != PIXDESK_DESKTOP_CLASS
    }

    /** Trả về chuỗi rỗng khi làm được, ngược lại là lý do để hiện cho người dùng. */
    fun runTaskAction(taskId: Int, action: DesktopTaskAction): String {
        val tasks = appTaskInfos()
        val task = if (taskId == DesktopTask.TOP) {
            tasks.firstOrNull { focusedField.getBoolean(it) } ?: tasks.firstOrNull { visibleField.getBoolean(it) }
        } else {
            tasks.firstOrNull { it.taskId == taskId }
        } ?: return "Không có ứng dụng nào đang mở trên DeX."
        when (action) {
            DesktopTaskAction.FOCUS -> reopen(task.taskId, null)
            DesktopTaskAction.WINDOW -> reopen(task.taskId, 5)
            DesktopTaskAction.MAXIMIZE -> {
                expandOverviewTask(task)
                reopen(task.taskId, null)
            }
            DesktopTaskAction.MINIMIZE -> return minimize(task)
            DesktopTaskAction.CLOSE -> {
                val closed = Class.forName("android.app.IActivityTaskManager")
                    .getMethod("removeTask", Int::class.javaPrimitiveType)
                    .invoke(atmService, task.taskId) as Boolean
                if (!closed) return "One UI không cho đóng ứng dụng này."
            }
        }
        return ""
    }

    private fun reopen(taskId: Int, windowingMode: Int?) {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
        if (windowingMode != null) {
            ActivityOptions::class.java
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(options, windowingMode)
        }
        atmService.javaClass
            .getMethod("startActivityFromRecents", Int::class.javaPrimitiveType, Bundle::class.java)
            .invoke(atmService, taskId, options.toBundle())
    }

    /** Đưa cửa sổ xuống dưới màn hình chính, giống nút thu nhỏ của DeX. */
    private fun minimize(task: ActivityManager.RunningTaskInfo): String {
        val wct = wctClass.getConstructor().newInstance()
        wctClass.getMethod("reorder", windowTokenClass, Boolean::class.javaPrimitiveType)
            .invoke(wct, tokenField.get(task), false)
        applyTransactionMethod.invoke(organizer, wct)
        SystemClock.sleep(350L)
        val stillShown = appTaskInfos().any { it.taskId == task.taskId && visibleField.getBoolean(it) }
        return if (stillShown) "One UI giữ cửa sổ này hiện. Hãy bấm nút thu nhỏ trên thanh tiêu đề của nó." else ""
    }

    /** Người dùng chọn mở [packageName] toàn màn hình: không tự thu nó về cửa sổ. */
    fun keepFullscreen(packageName: String) {
        keepFullscreen.add(packageName)
    }

    @Suppress("DEPRECATION")
    @Synchronized
    private fun pollWindows() {
        if (closed) return
        try {
            val tasks = desktopTasks()
            val size = Point()
            display.getRealSize(size)
            val fullBounds = Rect(0, 0, size.x, size.y)
            val immersive = sortedSetOf<String>()
            windowNewArrivals(tasks)

            for (task in tasks) {
                if (taskDisplayField.getInt(task) != displayId) continue
                val top = task.topActivity ?: continue
                val winMode = getWindowingModeMethod.invoke(task) as Int
                if (overviewComponent == top) {
                    if (winMode != 1) expandOverviewTask(task)
                    continue
                }
                if (autoHideTaskbar && visibleField.getBoolean(task) && top.packageName !in systemPackages &&
                    top.className != PIXDESK_DESKTOP_CLASS
                ) {
                    immersive.add(top.packageName)
                    continue
                }
                if (focusedField.getBoolean(task) &&
                    visibleField.getBoolean(task) &&
                    winMode == 5
                ) {
                    val config = task.javaClass.getField("configuration").get(task)!!
                    val winConfig = config.javaClass.getField("windowConfiguration").get(config)!!
                    val bounds = winConfig.javaClass.getMethod("getBounds").invoke(winConfig) as Rect
                    if (fullBounds == bounds) {
                        immersive.add(top.packageName)
                    }
                }
            }

            val policyValue = immersive.takeIf { it.isNotEmpty() }?.joinToString(",", "immersive.navigation=")
            navigationSetting.apply(policyValue, true)
            reportedUpdateError = false
        } catch (e: Exception) {
            if (!reportedUpdateError) {
                Log.w(TAG, "Window poll warning on display $displayId", e)
                reportedUpdateError = true
            }
        }
    }

    @Throws(Exception::class)
    private fun applyKeyboardSetting() {
        val value = when {
            wantsSoftKeyboard -> "1"
            hasHardwareKeyboard -> "0"
            else -> null
        }
        keyboardSetting.apply(value, false)
    }

    @Synchronized
    fun onHardwareKeyboardChanged(present: Boolean) {
        if (closed) return
        runCatching {
            hasHardwareKeyboard = present
            applyKeyboardSetting()
        }
    }

    @Synchronized
    @Throws(Exception::class)
    fun setSoftKeyboard(enable: Boolean) {
        if (closed) return
        if (previousImePolicy == null) {
            val getPolicy = wmApi.getMethod("getDisplayImePolicy", Int::class.javaPrimitiveType)
            previousImePolicy = getPolicy.invoke(wmService, displayId) as Int
        }
        val setPolicy = wmApi.getMethod(
            "setDisplayImePolicy",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        setPolicy.invoke(wmService, displayId, 0) // DISPLAY_IME_POLICY_LOCAL
        wantsSoftKeyboard = enable
        applyKeyboardSetting()
    }

    fun start() {
        worker.scheduleWithFixedDelay({ pollWindows() }, 0L, POLL_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun close() {
        closed = true
        worker.shutdownNow()
        runCatching { navigationSetting.recover() }
        runCatching { keyboardSetting.recover() }
        val prev = previousImePolicy
        if (prev != null && display.isValid) {
            runCatching {
                val setPolicy = wmApi.getMethod(
                    "setDisplayImePolicy",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                setPolicy.invoke(wmService, displayId, prev)
            }
        }
    }

    companion object {
        private const val TAG = "Dexb2WindowOrch"
        /** Mỗi nhịp là một lần hỏi hệ thống danh sách cửa sổ, nhanh hơn nữa chỉ làm nóng máy. */
        private const val POLL_MS = 800L
        private const val PIXDESK_DESKTOP_CLASS = "com.flipafk.hub.dex.DexDesktopActivity"
        private val systemPackages = setOf("com.sec.android.app.launcher", "com.android.systemui", "android")
        /** Không tự thu về cửa sổ: hệ thống và các màn toàn màn hình của Pixdesk. */
        private val ignoredPackages = systemPackages + "com.flipafk.hub"
    }
}
