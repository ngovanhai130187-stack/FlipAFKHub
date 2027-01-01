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
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import androidx.annotation.Keep
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
    private val display: Display,
    /** Điện thoại đang ngủ thì không hỏi hệ thống về cửa sổ. */
    private val isAwake: () -> Boolean = { true },
    /** Ứng dụng mạng xã hội, xem phim: hợp với khổ điện thoại. */
    private val isFeedApp: (String) -> Boolean = AppLook::isFeedApp,
    private val log: (String) -> Unit = {}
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
    private val startTransitionMethod: Method?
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
    /** Số ô đang chia (0 là không chia) và ứng dụng ở từng ô. Chỉ đụng tới khi giữ khóa của lớp này. */
    private var tileCount = 0
    private var tiles: List<Int> = emptyList()

    /** Mở app thành cửa sổ thay vì giữ chế độ toàn màn hình mà app nhớ từ điện thoại. */
    @Volatile var floatingWindows = true
    /** Ẩn thanh tác vụ khi có cửa sổ đang mở; rê chuột xuống đáy thì hiện lại. */
    @Volatile var autoHideTaskbar = false

    /** Khung trước lúc phóng to theo từng cửa sổ, và khung dùng gần nhất của từng ứng dụng. */
    private val beforeMaximize = HashMap<Int, PixelBox>()
    private val lastBounds = HashMap<String, PixelBox>()
    @Volatile private var appLook = AppLook.AUTO
    /** Cửa sổ người dùng tự chọn khổ điện thoại hoặc TV, kể cả khi ứng dụng không thuộc nhóm tự động. */
    private val chosenLook = HashSet<Int>()
    /** Mật độ đã đặt riêng theo cửa sổ, để trả lại khi nó rời desktop. */
    private val tuned = HashMap<Int, Int>()
    private val seenBoxes = HashMap<Int, PixelBox>()
    private val restartedAt = HashMap<String, Long>()
    /** Bản Android không cho đặt mật độ riêng thì thôi, chỉ còn đổi khổ cửa sổ. */
    private val setDensityMethod: Method? by lazy {
        runCatching { wctClass.getMethod("setDensityDpi", windowTokenClass, Int::class.javaPrimitiveType) }.getOrNull()
    }
    private val taskChanges = TaskChanges { onTasksChanged() }
    private val changeQueued = AtomicBoolean(false)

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
        startTransitionMethod = runCatching {
            organizerClass.getMethod("startNewTransition", Int::class.javaPrimitiveType, wctClass)
        }.getOrNull()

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

    /**
     * Gửi thay đổi cửa sổ qua một lần chuyển cảnh. Từ Android 13 vị trí hình của cửa sổ do One UI đặt trong lúc chuyển cảnh;
     * gửi thẳng thì hệ thống ghi nhận khung mới nhưng hình vẫn nằm chỗ cũ, nút của Pixdesk lệch khỏi cửa sổ.
     */
    private fun commit(wct: Any, type: Int = TRANSIT_CHANGE) {
        val start = startTransitionMethod
        if (start != null) {
            val sent = runCatching { start.invoke(organizer, type, wct) }
            if (sent.isSuccess) return
            Log.w(TAG, "Window transition refused, applying directly", sent.exceptionOrNull())
        }
        applyTransactionMethod.invoke(organizer, wct)
    }

    /** Chờ cửa sổ [taskId] nhận khung [box]; chuyển cảnh khác đang chạy thì thay đổi phải xếp hàng. */
    private fun awaitBox(taskId: Int, box: PixelBox, timeoutMs: Long = 700L): Boolean {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val now = appTaskInfos().firstOrNull { it.taskId == taskId } ?: return true
            if (getWindowingModeMethod.invoke(now) as Int == 5 && DesktopTiling.near(boxOf(now), box)) return true
            if (SystemClock.uptimeMillis() >= until) return false
            SystemClock.sleep(50L)
        }
    }

    private fun resizeByShell(taskId: Int, box: PixelBox): Boolean {
        val out = runCommand(arrayOf("/system/bin/am", "task", "resize", "$taskId", "${box.left}", "${box.top}", "${box.right}", "${box.bottom}"))
        return "rror" !in out && "xception" !in out
    }

    fun applyOptions(options: DesktopSessionOptions) {
        val floatingChanged = floatingWindows != options.floatingWindows
        val lookChanged = appLook != options.appLook
        val taskbarChanged = autoHideTaskbar != options.autoHideTaskbar
        // Hỏi trước khi đổi, vì cửa sổ nào đang phóng to là tính theo chỗ của thanh tác vụ lúc này.
        val maximized = if (!taskbarChanged || !arrivalsReady) emptySet() else runCatching {
            appTaskInfos().filter { visibleField.getBoolean(it) && isMaximized(boxOf(it)) }.map { it.taskId }.toSet()
        }.getOrDefault(emptySet())
        floatingWindows = options.floatingWindows
        autoHideTaskbar = options.autoHideTaskbar
        appLook = options.appLook
        if (closed || !arrivalsReady || !floatingChanged && !lookChanged && !taskbarChanged) return
        runCatching { worker.execute { reshapeOpenWindows(floatingChanged, lookChanged, maximized) } }
    }

    /** Cửa sổ đang mở cũng theo cài đặt vừa đổi, không chỉ cửa sổ mở sau đó. */
    @Synchronized
    private fun reshapeOpenWindows(floatingChanged: Boolean, lookChanged: Boolean, maximized: Set<Int>) {
        if (closed) return
        if (floatingChanged) keepFullscreen.clear()
        if (lookChanged) {
            chosenLook.clear()
            lastBounds.clear()
        }
        runCatching { appTaskInfos() }.getOrDefault(emptyList()).filter { visibleField.getBoolean(it) }.forEachIndexed { index, task ->
            val name = packageOf(task) ?: return@forEachIndexed
            val own = name in ignoredPackages
            val full = getWindowingModeMethod.invoke(task) as Int == 1
            val wanted = when {
                own || task.taskId in tiles -> null
                floatingChanged && !floatingWindows -> workArea()
                floatingChanged && full || lookChanged && floatingWindows ->
                    if (wantsLook(task)) AppLook.phoneBox(restArea(), index) else DesktopTiling.initial(restArea(), task.taskId)
                else -> null
            } ?: workArea().takeIf { task.taskId in maximized }
            if (wanted != null) runCatching { showAsWindow(task.taskId, wanted) }
                .onFailure { Log.w(TAG, "Cannot reshape task ${task.taskId}", it) }
        }
        pollWindows()
    }

    @Suppress("UNCHECKED_CAST")
    @Throws(Exception::class)
    fun desktopTasks(): List<ActivityManager.RunningTaskInfo> {
        return getTasksMethod.invoke(atmService, 64, false, false, displayId) as List<ActivityManager.RunningTaskInfo>
    }

    private fun tasksOf(className: String, display: Int, wholePackage: Boolean = false): List<ActivityManager.RunningTaskInfo> {
        @Suppress("UNCHECKED_CAST")
        val all = getTasksMethod.invoke(atmService, 64, false, false, display) as List<ActivityManager.RunningTaskInfo>
        return all.filter { task ->
            val top = task.baseActivity ?: task.topActivity
            (if (wholePackage) top?.packageName else top?.className) == className
        }
    }

    /** Đóng bản [className] (tên gói khi [wholePackage]) đang nằm ở màn khác, ví dụ trên điện thoại. */
    fun removeElsewhere(className: String, wholePackage: Boolean = false) {
        runCatching {
            tasksOf(className, Display.INVALID_DISPLAY, wholePackage)
                .filter { taskDisplayField.getInt(it) != displayId }
                .forEach { remove(it.taskId) }
        }.onFailure { Log.w(TAG, "Cannot clear $className on other displays", it) }
    }

    /** Chờ màn [className] của Pixdesk nằm yên trên desktop. Màn đã hiện rồi được người dùng đóng ngay cũng là mở được. */
    fun awaitOnDesktop(className: String, timeoutMs: Long, log: (String) -> Unit): Boolean =
        when (land(className, timeoutMs, log)) {
            Landing.ON_DESKTOP, Landing.PULLED_IN, Landing.CLOSED -> true
            Landing.ELSEWHERE, Landing.UNSEEN -> false
        }

    /** Theo dõi [className] (tên gói khi [wholePackage]) tới khi nằm yên trên desktop. Bị đặt nhầm lên màn khác thì kéo chính cửa sổ đó về, không phải mở lại. */
    fun land(className: String, timeoutMs: Long, log: (String) -> Unit, wholePackage: Boolean = false): Landing {
        val until = SystemClock.uptimeMillis() + timeoutMs
        val watch = LandingWatch()
        while (true) {
            val tasks = tasksOf(className, Display.INVALID_DISPLAY, wholePackage)
            val stray = tasks.firstOrNull { taskDisplayField.getInt(it) != displayId }
            val landed = if (watch.pulls > 0) Landing.PULLED_IN else Landing.ON_DESKTOP
            when (watch.onSeen(SystemClock.uptimeMillis(), tasks.any { taskDisplayField.getInt(it) == displayId }, stray != null)) {
                LandingWatch.Step.LANDED -> return landed
                LandingWatch.Step.GONE -> {
                    log("$className đã lên desktop rồi đóng lại.")
                    return Landing.CLOSED
                }
                LandingWatch.Step.PULL -> stray?.let {
                    log("$className nằm ở màn #${taskDisplayField.getInt(it)}, kéo về màn #$displayId.")
                    pullHere(it.taskId, watch.pulls, log)
                }
                LandingWatch.Step.WAIT -> Unit
            }
            if (SystemClock.uptimeMillis() >= until) {
                if (stray != null) return Landing.ELSEWHERE
                // Kéo về rồi mất hẳn khỏi mọi màn: ứng dụng tự đóng.
                if (tasks.isEmpty() && watch.pulls > 0) return Landing.CLOSED
                // Danh sách cửa sổ có lúc chập chờn: đã thấy trên desktop và không nằm ở màn nào khác thì coi là đã mở.
                return if (watch.seen) landed else Landing.UNSEEN
            }
            SystemClock.sleep(100L)
        }
    }

    /** Các cửa sổ mới dùng nhất ở mọi màn, ghi vào nhật ký khi một màn không lên được desktop. */
    fun recentTasks(): String = runCatching {
        @Suppress("UNCHECKED_CAST")
        (getTasksMethod.invoke(atmService, 8, false, false, Display.INVALID_DISPLAY) as List<ActivityManager.RunningTaskInfo>).joinToString("; ") {
            "#${taskDisplayField.getInt(it)} ${it.baseActivity?.flattenToShortString()} > ${it.topActivity?.flattenToShortString()}"
        }
    }.getOrElse { it.toString() }

    /** Lần đầu dời thẳng cửa sổ; các lần sau nhờ danh sách đa nhiệm mở nó trên desktop. */
    private fun pullHere(taskId: Int, attempt: Int, log: (String) -> Unit) {
        runCatching {
            if (attempt > 1) return@runCatching reopen(taskId, null)
            Class.forName("android.app.IActivityTaskManager")
                .getMethod("moveRootTaskToDisplay", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(atmService, taskId, displayId)
        }.onFailure {
            val cause = (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it
            log("Không kéo được cửa sổ về desktop: ${cause.javaClass.simpleName}: ${cause.message.orEmpty()}")
        }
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
        commit(wct)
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
            if (packageName in systemPackages) continue
            val mode = getWindowingModeMethod.invoke(task) as Int
            val work = restArea()
            val className = (task.baseActivity ?: task.topActivity)?.className
            val panel = className in sidePanels
            val phoneLike = packageName !in ignoredPackages && packageName !in keepFullscreen && AppLook.applies(appLook, isFeedApp(packageName))
            if (phoneLike && AppLook.restartsFromPhone(packageName) && restartIfFromPhone(packageName)) {
                // Bản mở lại có thể dùng đúng mã cũ, vẫn phải được đặt chỗ như cửa sổ mới.
                knownTasks.remove(task.taskId)
                continue
            }
            runCatching {
                if (className in filledScreens) {
                    if (floatingWindows) showAsWindow(task.taskId, workArea())
                } else if (phoneLike && floatingWindows) {
                    showAsWindow(task.taskId, lastBounds[packageName] ?: AppLook.phoneBox(work, present.size - 1))
                } else if (mode == 1) {
                    if (!floatingWindows || packageName in ignoredPackages || packageName in keepFullscreen) return@runCatching
                    showAsWindow(task.taskId, lastBounds[packageName] ?: DesktopTiling.initial(work, task.taskId))
                } else if (mode == 5 && !floatingWindows && !panel && packageName !in ignoredPackages) {
                    showAsWindow(task.taskId, workArea())
                } else if (mode == 5) {
                    // One UI có thể mở cửa sổ sát mép trên hoặc lệch ra ngoài, che mất nút và nội dung.
                    val now = boxOf(task)
                    val wanted = if (panel) DesktopTiling.side(work, dp(SIDE_PANEL_DP)) else DesktopTiling.fit(now, work)
                    if (!now.isEmpty && now != wanted) placeWindows(listOf(task to wanted), raise = false)
                }
            }.onFailure { Log.w(TAG, "Cannot place new task ${task.taskId}", it) }
        }
        knownTasks.retainAll(present)
        beforeMaximize.keys.retainAll(present)
        arrivalsReady = true
    }

    /** Các ứng dụng đang mở trên desktop, không tính màn hình chính và thành phần hệ thống. */
    fun appTasks(): List<DesktopTask> = appTaskInfos().map { task ->
        DesktopTask(
            taskId = task.taskId,
            packageName = packageOf(task)!!,
            visible = visibleField.getBoolean(task),
            focused = focusedField.getBoolean(task),
            fullscreen = getWindowingModeMethod.invoke(task) as Int == 1,
            bounds = runCatching { boundsOf(task) }.getOrNull()?.let { PixelBox(it.left, it.top, it.right, it.bottom) }
                ?: PixelBox(0, 0, 0, 0),
            activity = (task.baseActivity ?: task.topActivity)?.className.orEmpty()
        )
    }

    private fun boxOf(task: ActivityManager.RunningTaskInfo): PixelBox =
        boundsOf(task).let { PixelBox(it.left, it.top, it.right, it.bottom) }

    @Suppress("DEPRECATION")
    private fun metrics() = DisplayMetrics().also(display::getRealMetrics)

    private fun dp(value: Int): Int = (value * metrics().density).toInt()

    private fun workArea(): PixelBox = metrics().let {
        DesktopTiling.work(
            it.widthPixels, it.heightPixels, taskbarPx()
        )
    }

    /** Chỗ đặt cửa sổ mới: chừa thêm dải ở đầu, vì nút Cài đặt DeX và Lái xe nằm ở góc phải trên. */
    private fun restArea(): PixelBox = workArea().copy(top = dp(DesktopTiling.DOCK_DP))

    private fun taskbarPx() = if (autoHideTaskbar) 0 else dp(DesktopTiling.TASKBAR_DP)

    private fun isMaximized(box: PixelBox): Boolean =
        metrics().let { DesktopTiling.isMaximized(box, it.widthPixels, it.heightPixels, taskbarPx()) }

    /**
     * Hiện ứng dụng thành cửa sổ đúng khung [box] và nằm trên cùng. Đổi thẳng khung cửa sổ nên không phải mở lại ứng dụng;
     * chỉ khi One UI không nghe mới mở lại.
     */
    private fun showAsWindow(taskId: Int, box: PixelBox) {
        val wanted = DesktopTiling.fit(box, workArea())
        fun find() = appTaskInfos().firstOrNull { it.taskId == taskId }
        placeWindows(listOf((find() ?: return) to wanted), raise = true)
        if (awaitBox(taskId, wanted)) return
        if (getWindowingModeMethod.invoke(find() ?: return) as Int != 5) {
            reopen(taskId, 5)
            SystemClock.sleep(250L)
            placeWindows(listOf((find() ?: return) to wanted), raise = true)
            if (awaitBox(taskId, wanted)) return
        }
        resizeByShell(taskId, wanted)
    }

    /** Hệ thống báo có cửa sổ mới hay đổi chỗ: xử lý ngay, không chờ nhịp kiểm tra kế tiếp. */
    private fun onTasksChanged() {
        if (closed || !changeQueued.compareAndSet(false, true)) return
        runCatching {
            worker.schedule({
                changeQueued.set(false)
                pollWindows()
            }, CHANGE_DELAY_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun boundsOf(task: ActivityManager.RunningTaskInfo): Rect {
        val config = task.javaClass.getField("configuration").get(task)!!
        val winConfig = config.javaClass.getField("windowConfiguration").get(config)!!
        return winConfig.javaClass.getMethod("getBounds").invoke(winConfig) as Rect
    }

    /** Chia desktop thành [count] ô từ các ứng dụng đang mở, mới dùng nhất trước; dưới 2 là thôi chia. */
    @Synchronized
    fun arrange(count: Int): String {
        if (count < 2) {
            tileCount = 0
            tiles = emptyList()
            return ""
        }
        val open = appTaskInfos()
        tileCount = count.coerceAtMost(DesktopTiling.MAX_WINDOWS)
        // Cửa sổ đang ẩn cũng được đưa vào nếu còn ô trống.
        val order = open.filter { visibleField.getBoolean(it) } + open.filterNot { visibleField.getBoolean(it) }
        tiles = order.map { it.taskId }.take(tileCount)
        if (tiles.isEmpty()) return ""
        return layTiles()
    }

    /** Xếp [tiles] vào ô. Hỏi lại danh sách vì token đổi khi cửa sổ được mở lại. */
    private fun layTiles(): String {
        val byId = appTaskInfos().associateBy { it.taskId }
        val shown = tiles.filter { it in byId }
        if (shown.isEmpty()) return ""
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        fun px(dp: Int) = (dp * metrics.density).toInt()
        val cells = DesktopTiling.cells(
            metrics.widthPixels, metrics.heightPixels, tileCount,
            taskbar = taskbarPx(), gap = px(6)
        )
        // Ô đầu nằm trên cùng nên được đưa lên sau chót.
        val pairs = shown.zip(cells)
        placeWindows(pairs.asReversed().map { (id, cell) -> byId.getValue(id) to cell }, raise = true)
        pairs.forEach { (id, cell) -> awaitBox(id, cell, 400L) }
        // Ứng dụng vẫn toàn màn hình sau khi đổi khung thì mở lại dạng cửa sổ rồi đặt lần nữa.
        val stuck = appTaskInfos().filter { it.taskId in shown && getWindowingModeMethod.invoke(it) as Int == 1 }.map { it.taskId }
        if (stuck.isNotEmpty()) {
            stuck.forEach { id -> runCatching { reopen(id, 5) } }
            SystemClock.sleep(250L)
            val again = appTaskInfos().associateBy { it.taskId }
            placeWindows(pairs.mapNotNull { (id, cell) -> again[id]?.to(cell) }, raise = false)
            SystemClock.sleep(150L)
        }
        val after = appTaskInfos().associateBy { it.taskId }
        var refused = 0
        for ((id, cell) in pairs) {
            val now = after[id]?.let { runCatching { boundsOf(it) }.getOrNull() } ?: continue
            if (kotlin.math.abs(now.left - cell.left) <= 2 && kotlin.math.abs(now.top - cell.top) <= 2) continue
            if (!resizeByShell(id, cell)) refused++
        }
        return if (refused > 0) "$refused ứng dụng không cho đổi kích thước cửa sổ." else ""
    }

    private fun placeWindows(windows: List<Pair<ActivityManager.RunningTaskInfo, PixelBox>>, raise: Boolean) {
        val wct = wctClass.getConstructor().newInstance()
        val setMode = wctClass.getMethod("setWindowingMode", windowTokenClass, Int::class.javaPrimitiveType)
        val setBounds = wctClass.getMethod("setBounds", windowTokenClass, Rect::class.java)
        val reorder = wctClass.getMethod("reorder", windowTokenClass, Boolean::class.javaPrimitiveType)
        for ((task, box) in windows) {
            val token = tokenField.get(task)
            setMode.invoke(wct, token, 5)
            setBounds.invoke(wct, token, Rect(box.left, box.top, box.right, box.bottom))
            tuneDensity(wct, task, box)
            if (raise) reorder.invoke(wct, token, true)
        }
        commit(wct)
    }

    /** Người dùng kéo cửa sổ tới chỗ khác; đang toàn màn hình thì thành cửa sổ. */
    @Synchronized
    fun move(taskId: Int, box: PixelBox): String {
        if (box.isEmpty) return "Khung cửa sổ không hợp lệ."
        val task = appTaskInfos().firstOrNull { it.taskId == taskId } ?: return "Ứng dụng này đã đóng."
        if (getWindowingModeMethod.invoke(task) as Int != 5) {
            showAsWindow(taskId, box)
            return ""
        }
        placeWindows(listOf(task to box), raise = true)
        if (!awaitBox(taskId, box) && !resizeByShell(taskId, box)) return "Ứng dụng này không cho dời cửa sổ."
        return ""
    }

    /** Khi đang chia ô: ứng dụng mới mở vào ô, ứng dụng đóng thì các ô còn lại giữ nguyên. */
    private fun keepTiled() {
        if (tileCount < 2) return
        val visible = appTaskInfos().filter { visibleField.getBoolean(it) }
        // Đang phóng to một ứng dụng (hoặc màn lái xe đang mở) thì các cửa sổ khác chỉ tạm khuất.
        if (visible.isEmpty() || visible.any(::coversDesktop)) return
        val next = DesktopTiling.assign(tiles, visible.map { it.taskId }, tileCount)
        if (next.toSet() == tiles.toSet()) return
        val arrived = next.any { it !in tiles }
        tiles = next
        if (arrived) layTiles()
    }

    private fun coversDesktop(task: ActivityManager.RunningTaskInfo): Boolean =
        getWindowingModeMethod.invoke(task) as Int == 1 || (task.baseActivity ?: task.topActivity)?.className in filledScreens

    private fun packageOf(task: ActivityManager.RunningTaskInfo): String? =
        (task.baseActivity ?: task.topActivity)?.packageName

    private fun appTaskInfos(): List<ActivityManager.RunningTaskInfo> = desktopTasks().filter {
        val component = it.baseActivity ?: it.topActivity
        taskDisplayField.getInt(it) == displayId && component != null &&
            component.packageName !in systemPackages && component.className != PIXDESK_DESKTOP_CLASS
    }

    /** Trả về chuỗi rỗng khi làm được, ngược lại là lý do để hiện cho người dùng. */
    fun runTaskAction(taskId: Int, action: DesktopTaskAction): String {
        if (action == DesktopTaskAction.SHOW_DESKTOP) return showDesktop()
        val tasks = appTaskInfos()
        if (action == DesktopTaskAction.CLOSE_ALL) {
            val kept = tasks.count { !remove(it.taskId) }
            return if (kept > 0) "One UI không cho đóng $kept ứng dụng." else ""
        }
        val task = if (taskId == DesktopTask.TOP) {
            tasks.firstOrNull { focusedField.getBoolean(it) } ?: tasks.firstOrNull { visibleField.getBoolean(it) }
        } else {
            tasks.firstOrNull { it.taskId == taskId }
        } ?: return "Không có ứng dụng nào đang mở trên DeX."
        when (action) {
            DesktopTaskAction.FOCUS -> reopen(task.taskId, null)
            DesktopTaskAction.WINDOW -> synchronized(this) {
                if (tileCount >= 2 && task.taskId in tiles) return layTiles()
                showAsWindow(task.taskId, beforeMaximize.remove(task.taskId) ?: DesktopTiling.initial(restArea(), task.taskId))
            }
            // Vẫn là cửa sổ, chỉ to hết chỗ. Chế độ toàn màn hình của Android nằm dưới mọi cửa sổ khác và làm đen nền.
            DesktopTaskAction.MAXIMIZE -> synchronized(this) {
                val now = boxOf(task)
                if (getWindowingModeMethod.invoke(task) as Int == 5 && !now.isEmpty && !isMaximized(now)) beforeMaximize[task.taskId] = now
                showAsWindow(task.taskId, workArea())
            }
            DesktopTaskAction.PHONE_LOOK -> synchronized(this) {
                chosenLook.add(task.taskId)
                showAsWindow(task.taskId, AppLook.phoneBox(restArea(), 0))
            }
            DesktopTaskAction.TV_LOOK -> synchronized(this) {
                chosenLook.add(task.taskId)
                boxOf(task).takeIf { !it.isEmpty && !isMaximized(it) }?.let { beforeMaximize[task.taskId] = it }
                showAsWindow(task.taskId, workArea())
            }
            DesktopTaskAction.RESTART -> {
                val name = packageOf(task).orEmpty()
                if (name.isEmpty() || name in ignoredPackages) return "Màn này không cần mở lại."
                if (!restart(name)) return "One UI không cho mở lại ứng dụng này."
                synchronized(this) { knownTasks.remove(task.taskId) }
            }
            DesktopTaskAction.MINIMIZE -> return minimize(task)
            DesktopTaskAction.CLOSE -> if (!remove(task.taskId)) return "One UI không cho đóng ứng dụng này."
            DesktopTaskAction.SHOW_DESKTOP, DesktopTaskAction.CLOSE_ALL -> Unit
        }
        return ""
    }

    private fun remove(taskId: Int): Boolean = Class.forName("android.app.IActivityTaskManager")
        .getMethod("removeTask", Int::class.javaPrimitiveType)
        .invoke(atmService, taskId) as Boolean

    /** Phím Home đã gửi trước đó thường đủ; cửa sổ nào One UI còn để lại thì hạ xuống. */
    private fun showDesktop(): String {
        SystemClock.sleep(350L)
        val left = appTaskInfos().filter { visibleField.getBoolean(it) }
        if (left.isEmpty()) return ""
        val wct = wctClass.getConstructor().newInstance()
        val reorder = wctClass.getMethod("reorder", windowTokenClass, Boolean::class.javaPrimitiveType)
        left.forEach { reorder.invoke(wct, tokenField.get(it), false) }
        commit(wct, TRANSIT_TO_BACK)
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

    private fun configOf(task: ActivityManager.RunningTaskInfo) =
        task.javaClass.getField("configuration").get(task) as android.content.res.Configuration

    private fun wantsLook(task: ActivityManager.RunningTaskInfo): Boolean {
        if (task.taskId in chosenLook) return true
        val name = packageOf(task) ?: return false
        return name !in ignoredPackages && AppLook.applies(appLook, isFeedApp(name))
    }

    /** Đặt mật độ hợp với khung [box]. Trả về `true` khi có thay đổi cần gửi. */
    private fun tuneDensity(wct: Any, task: ActivityManager.RunningTaskInfo, box: PixelBox): Boolean {
        val method = setDensityMethod ?: return false
        val before = tuned[task.taskId]
        if (!wantsLook(task)) {
            if (before == null) return false
            method.invoke(wct, tokenField.get(task), 0)
            tuned.remove(task.taskId)
            return true
        }
        val wanted = AppLook.density(box, metrics().densityDpi, isMaximized(box))
        // Đã xin đúng mức này rồi mà One UI không nghe thì không xin mãi, vì mỗi lần là một lần ứng dụng vẽ lại.
        if (before == wanted || !AppLook.worthChanging(before ?: configOf(task).densityDpi, wanted)) return false
        method.invoke(wct, tokenField.get(task), wanted)
        tuned[task.taskId] = wanted
        return true
    }

    /** Cửa sổ vừa được kéo giãn hoặc phóng to: chỉnh lại mật độ khi khung đã đứng yên. */
    private fun retuneVisible(tasks: List<ActivityManager.RunningTaskInfo>) {
        val wct = wctClass.getConstructor().newInstance()
        var changed = false
        for (task in tasks) {
            if (!visibleField.getBoolean(task) || task.taskId !in tuned && !wantsLook(task)) continue
            val box = boxOf(task)
            if (!box.isEmpty && seenBoxes.put(task.taskId, box) == box) changed = tuneDensity(wct, task, box) || changed
        }
        if (changed) commit(wct)
        seenBoxes.keys.retainAll(tasks.map { it.taskId }.toSet())
    }

    /** Cửa sổ về lại điện thoại phải theo mật độ của điện thoại, nếu không chữ sẽ bé tí. */
    private fun releaseDensity(everything: Boolean) {
        if (tuned.isEmpty()) return
        val method = setDensityMethod ?: return
        @Suppress("UNCHECKED_CAST")
        val all = getTasksMethod.invoke(atmService, 64, false, false, Display.INVALID_DISPLAY) as List<ActivityManager.RunningTaskInfo>
        val leaving = all.filter { it.taskId in tuned && (everything || taskDisplayField.getInt(it) != displayId) }
        if (leaving.isNotEmpty()) {
            val wct = wctClass.getConstructor().newInstance()
            leaving.forEach { method.invoke(wct, tokenField.get(it), 0) }
            applyTransactionMethod.invoke(organizer, wct)
        }
        val alive = all.map { it.taskId }.toSet() - leaving.map { it.taskId }.toSet()
        tuned.keys.retainAll(alive)
        chosenLook.retainAll(alive)
    }

    /**
     * Ứng dụng đang chạy sẵn từ điện thoại giữ cỡ chữ của điện thoại, nên trên desktop chữ to nút bé lẫn lộn.
     * DeX của Samsung cũng khởi động lại ứng dụng trong trường hợp này.
     */
    private fun restartIfFromPhone(packageName: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        restartedAt[packageName]?.let { if (now - it < RESTART_GAP_MS) return false }
        val age = processAgeMs(packageName) ?: return false
        if (age < FRESH_PROCESS_MS) return false
        return restart(packageName)
    }

    private fun processAgeMs(packageName: String): Long? = runCatching {
        val pid = runCommand(arrayOf("/system/bin/pidof", packageName)).trim().substringBefore(' ').toInt()
        ProcessAge.fromStat(java.io.File("/proc/$pid/stat").readText(), SystemClock.elapsedRealtime())
    }.getOrNull()

    private fun restart(packageName: String): Boolean {
        val launcher = runCatching {
            DesktopDumps.resolvedComponent(
                runCommand(
                    arrayOf(
                        "/system/bin/cmd", "package", "resolve-activity", "--brief",
                        "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", packageName
                    )
                )
            )
        }.getOrDefault("")
        // Chưa biết mở lại bằng gì thì không đóng.
        if (!launcher.startsWith("$packageName/")) return false
        restartedAt[packageName] = SystemClock.elapsedRealtime()
        return runCatching {
            runCommand(arrayOf("/system/bin/am", "force-stop", packageName))
            runCommand(
                arrayOf(
                    "/system/bin/am", "start", "--display", displayId.toString(), "--windowingMode", "5", "-f", "0x10200000",
                    "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", launcher
                )
            )
            log("Đã mở lại $packageName để hợp với desktop.")
        }.onFailure { log("Không mở lại được $packageName: ${it.message}") }.isSuccess
    }

    /** Đưa cửa sổ xuống dưới màn hình chính, giống nút thu nhỏ của DeX. */
    private fun minimize(task: ActivityManager.RunningTaskInfo): String {
        val wct = wctClass.getConstructor().newInstance()
        wctClass.getMethod("reorder", windowTokenClass, Boolean::class.javaPrimitiveType)
            .invoke(wct, tokenField.get(task), false)
        commit(wct, TRANSIT_TO_BACK)
        SystemClock.sleep(450L)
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
        if (closed || !isAwake()) return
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
                if (winMode == 5 && visibleField.getBoolean(task) && task.taskId !in tiles) {
                    boxOf(task).takeIf { !it.isEmpty && !isMaximized(it) }?.let { lastBounds[(task.baseActivity ?: top).packageName] = it }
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
                    if (fullBounds == boundsOf(task)) {
                        immersive.add(top.packageName)
                    }
                }
            }

            val policyValue = immersive.takeIf { it.isNotEmpty() }?.joinToString(",", "immersive.navigation=")
            navigationSetting.apply(policyValue, true)
            keepTiled()
            retuneVisible(appTaskInfos())
            releaseDensity(everything = false)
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
        taskChanges.register(atmService)
        worker.scheduleWithFixedDelay({ pollWindows() }, 0L, POLL_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun close() {
        closed = true
        taskChanges.unregister(atmService)
        worker.shutdownNow()
        runCatching { releaseDensity(everything = true) }.onFailure { Log.w(TAG, "Cannot release density", it) }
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
        /** Cửa sổ mới đã có [TaskChanges] báo ngay, nhịp này chỉ để không bỏ sót. Mỗi nhịp là một lần hỏi hệ thống danh sách cửa sổ, nhanh hơn nữa chỉ làm nóng máy. */
        private const val POLL_MS = 1_500L
        private const val TRANSIT_TO_BACK = 4
        private const val TRANSIT_CHANGE = 6
        private const val CHANGE_DELAY_MS = 80L
        private const val SIDE_PANEL_DP = 440
        private const val FRESH_PROCESS_MS = 6_000L
        private const val RESTART_GAP_MS = 60_000L
        private const val PIXDESK_DESKTOP_CLASS = "com.flipafk.hub.dex.DexDesktopActivity"
        private val systemPackages = setOf("com.sec.android.app.launcher", "com.android.systemui", "android")
        /** Cài đặt DeX và điều khiển TV mở sát mép phải, ngay trên nút của chúng. */
        private val sidePanels = setOf(
            "com.flipafk.hub.dexb.DexSettingsActivity", "com.flipafk.hub.remote.RemoteControlActivity", "com.flipafk.hub.log.PixdeskLogActivity"
        )
        /** Phủ hết chỗ trên thanh tác vụ. Vẫn là cửa sổ, để ứng dụng mở từ đó hiện lên trên thay vì làm nó biến mất. */
        val filledScreens = setOf("com.flipafk.hub.driving.DexDrivingActivity")
        /** Các màn của Pixdesk chỉ có một bản, khi DeX chạy phải nằm trên desktop. */
        val pixdeskScreens = filledScreens + sidePanels + "com.flipafk.hub.dex.DexWallpaperActivity"
        /** Không tự thu về cửa sổ: hệ thống và các màn toàn màn hình của Pixdesk. */
        private val ignoredPackages = systemPackages + "com.flipafk.hub"
    }
}
