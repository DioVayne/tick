package nl.detussenpartij.tick.core.design

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * [Tell] is made by whoever uses it first, and that can be a background thread: something of a new task still has to be
 * sent when the app opens ([nl.detussenpartij.tick.core.taskedit.AfterCreates]). When that falls together with the first
 * drawing, the screen must be able to read all of it; version 2.0.0-m6g stopped there now and then.
 */
class TellTest {
    /** Makes a [Tell] of its own, as the first use in a new process does. */
    private class Fresh(private val name: String, parent: ClassLoader) : ClassLoader(parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (name != this.name && !name.startsWith(this.name + "$")) return super.loadClass(name, resolve)
            findLoadedClass(name)?.let { return it }
            val bytes = parent.getResourceAsStream(name.replace('.', '/') + ".class")!!.use { it.readBytes() }
            return defineClass(name, bytes, 0, bytes.size)
        }
    }

    @Test fun `a screen that is being drawn can read a Tell that a background thread makes meanwhile`() {
        val name = Tell::class.java.name
        val drawing = Snapshot.takeMutableSnapshot()
        try {
            var tell: Class<*>? = null
            Thread { tell = Class.forName(name, true, Fresh(name, javaClass.classLoader!!)) }.apply { start(); join() }
            val fields = tell!!.declaredFields.filter { Modifier.isStatic(it.modifiers) }
            drawing.enter {
                for (field in fields) {
                    field.isAccessible = true
                    val value = field.get(null)
                    assertNull(field.name, runCatching { (value as? Collection<*>)?.size.toString() + value }.exceptionOrNull())
                }
            }
        } finally {
            drawing.dispose()
        }
    }
}
