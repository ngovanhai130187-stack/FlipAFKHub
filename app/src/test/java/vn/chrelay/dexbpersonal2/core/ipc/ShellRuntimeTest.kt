package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Giống ApplicationSharedMemory của Android: ném lỗi khi gán lần hai. */
class FakeSharedMemory {
    companion object {
        @JvmField var sInstance: FakeSharedMemory? = null
        @JvmStatic fun create() = FakeSharedMemory()
        @JvmStatic fun setInstance(next: FakeSharedMemory) {
            check(sInstance == null)
            sInstance = next
        }
    }
}

class ShellRuntimeTest {
    @Test
    fun fillsMissingMemoryOnceAndIgnoresOldAndroid() {
        val name = FakeSharedMemory::class.java.name
        assertNull(ShellRuntime.prepare(name))
        val first = FakeSharedMemory.sInstance
        assertNotNull(first)
        assertNull(ShellRuntime.prepare(name))
        assertSame(first, FakeSharedMemory.sInstance)
        assertNull(ShellRuntime.prepare("khong.co.Lop"))
    }
}
