package io.github.berusella.wesearch.convert

import io.github.berusella.wesearch.data.JsonStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import weworkshop.mpkg.DecodedImage
import weworkshop.mpkg.ImageDecoder
import weworkshop.mpkg.Quality
import weworkshop.mpkg.Size
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private fun le(b: ByteArray, p: Int): Int =
    (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8) or ((b[p + 2].toInt() and 0xff) shl 16) or ((b[p + 3].toInt() and 0xff) shl 24)

/**
 * The conversion manager on the JVM with a fake image format (8 bytes of size, then RGBA), so
 * no PNG decoder is needed: queueing one at a time, records in converted.json, replacing an
 * older file, failures, cancel, cleanup of .part leftovers, delete.
 */
class SceneConversionsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    /** "Image" bytes: width and height as little-endian ints, then RGBA. */
    private class FakeDecoder(val gate: CountDownLatch? = null) : ImageDecoder {
        override fun bounds(data: ByteArray, off: Int, len: Int) = Size(le(data, off), le(data, off + 4))
        override fun decode(data: ByteArray, off: Int, len: Int): DecodedImage {
            gate?.await(10, TimeUnit.SECONDS)
            val w = le(data, off)
            val h = le(data, off + 4)
            return object : DecodedImage {
                override val width = w
                override val height = h
                override fun readRow(y: Int, count: Int, dst: ByteArray, dstOff: Int) = System.arraycopy(data, off + 8 + y * w * 4, dst, dstOff, count * 4)
                override fun close() {}
            }
        }
    }

    private fun i32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
    private fun cstr(s: String) = s.toByteArray() + 0

    private fun image(w: Int, h: Int) = i32(w) + i32(h) + ByteArray(w * h * 4) { (it % 251).toByte() }

    private fun tex(img: ByteArray, w: Int, h: Int): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(cstr("TEXV0005")); o.write(cstr("TEXI0001"))
        for (v in intArrayOf(0, 2, w, h, w, h, 0)) o.write(i32(v))
        o.write(cstr("TEXB0004")); o.write(i32(1)); o.write(i32(13)); o.write(i32(0))
        o.write(i32(1)); o.write(i32(w)); o.write(i32(h)); o.write(i32(0)); o.write(i32(img.size)); o.write(i32(img.size)); o.write(img)
        return o.toByteArray()
    }

    private fun pkg(entries: List<Pair<String, ByteArray>>): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(i32(8)); o.write("PKGV0023".toByteArray()); o.write(i32(entries.size))
        var off = 0
        for ((n, d) in entries) {
            val nb = n.toByteArray(); o.write(i32(nb.size)); o.write(nb); o.write(i32(off)); o.write(i32(d.size)); off += d.size
        }
        for ((_, d) in entries) o.write(d)
        return o.toByteArray()
    }

    private val root by lazy { tmp.newFolder("WE-Workshop") }
    private val out by lazy { tmp.newFolder("WE-Mpkg") }
    private val cache by lazy { tmp.newFolder("cache") }

    private fun scene(id: Long, w: Int = 40, h: Int = 20): File {
        val dir = File(root, id.toString()).apply { mkdirs() }
        val scene = "{\n\t\"general\" : {\n\t\t\"x\" : 1\n\t}\n}"
        File(dir, "scene.pkg").writeBytes(pkg(listOf("scene.json" to scene.toByteArray(), "materials/a.tex" to tex(image(w, h), w, h), "sounds/s.mp3" to ByteArray(10))))
        File(dir, "project.json").writeText("{\"title\":\"T\",\"type\":\"scene\",\"preview\":\"preview.jpg\"}")
        File(dir, "preview.jpg").writeBytes(ByteArray(5) { 1 })
        return dir
    }

    private fun manager(dec: ImageDecoder = FakeDecoder(), log: MutableList<String> = mutableListOf()): SceneConversions {
        val env = object : ConvertEnv {
            override fun outDir() = out
            override fun itemDir(id: Long) = File(root, id.toString()).takeIf { it.isDirectory }
            override fun workDir() = File(cache, "mpkg-work")
            override val decoder = dec
            override fun screenLongEdge() = 2280
        }
        val store = JsonStore(File(tmp.root, "converted.json"), ConvertFile.serializer())
        return SceneConversions(scope, store, env, log = { synchronized(log) { log += it } }).also { it.load() }
    }

    private fun waitIdle(m: SceneConversions) {
        val end = System.currentTimeMillis() + 15_000
        while (m.state.value.busy && System.currentTimeMillis() < end) Thread.sleep(20)
        assertFalse("still busy", m.state.value.busy)
    }

    @Test
    fun convertsAndRemembers() {
        scene(11)
        val m = manager()
        assertEquals(ConvertStart.QUEUED, m.start(ConvertRequest(11, "Night: rain", Quality.HALF)))
        waitIdle(m)
        val f = File(out, "11 - Night rain.mpkg")
        assertTrue(f.isFile)
        val rec = m.state.value.records[11]!!
        assertEquals(f.name, rec.file)
        assertEquals(2, rec.divisor)
        assertEquals("half", rec.quality)
        assertEquals(weworkshop.mpkg.SceneConverter.REVISION, rec.revision)
        assertTrue(rec.notes.contains("Sound removed; Wallpaper Engine on Android is silent."))
        // converted.json survives a restart
        val again = manager()
        assertEquals(rec, again.state.value.records[11])
        // the download folder is untouched
        assertEquals(setOf("scene.pkg", "project.json", "preview.jpg"), File(root, "11").list()!!.toSet())
    }

    @Test
    fun aNewFileReplacesTheOldOneForThatItem() {
        scene(12)
        val m = manager()
        m.start(ConvertRequest(12, "Old title", Quality.ORIGINAL))
        waitIdle(m)
        assertTrue(File(out, "12 - Old title.mpkg").isFile)
        m.start(ConvertRequest(12, "New title", Quality.QUARTER))
        waitIdle(m)
        assertFalse(File(out, "12 - Old title.mpkg").exists())
        assertTrue(File(out, "12 - New title.mpkg").isFile)
        assertEquals(4, m.state.value.records[12]!!.divisor)
    }

    @Test
    fun failuresAreKeptWithAReason() {
        File(root, "13").mkdirs()
        val m = manager()
        m.start(ConvertRequest(13, "Broken", Quality.AUTO))
        waitIdle(m)
        val f = m.state.value.failures[13]!!
        assertTrue(f.reason, f.reason.contains("scene.pkg is missing"))
        assertTrue(out.list()!!.isEmpty())
        assertEquals(f, manager().state.value.failures[13])
    }

    @Test
    fun oneAtATimeAndCancelQueued() {
        scene(14)
        scene(15)
        scene(16)
        val gate = CountDownLatch(1)
        val m = manager(FakeDecoder(gate))
        m.start(ConvertRequest(14, "A", Quality.ORIGINAL))
        m.start(ConvertRequest(15, "B", Quality.ORIGINAL))
        assertEquals(ConvertStart.ALREADY, m.start(ConvertRequest(15, "B", Quality.HALF)))
        m.start(ConvertRequest(16, "C", Quality.ORIGINAL))
        val end = System.currentTimeMillis() + 5_000
        while (m.state.value.running == null && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(14L, m.state.value.running!!.request.id)
        assertEquals(listOf(15L, 16L), m.state.value.queued.map { it.id })
        m.cancel(15)
        gate.countDown()
        waitIdle(m)
        assertEquals(setOf("14 - A.mpkg", "16 - C.mpkg"), out.list()!!.toSet())
    }

    @Test
    fun cancelRunningLeavesNothing() {
        scene(17)
        val gate = CountDownLatch(1)
        val log = mutableListOf<String>()
        val m = manager(FakeDecoder(gate), log)
        m.start(ConvertRequest(17, "A", Quality.ORIGINAL))
        val end = System.currentTimeMillis() + 5_000
        while (m.state.value.running == null && System.currentTimeMillis() < end) Thread.sleep(10)
        m.cancel(17)
        gate.countDown()
        waitIdle(m)
        assertTrue(out.list()!!.isEmpty())
        assertNull(m.state.value.failures[17])
        assertTrue(log.toString(), log.any { it.contains("17 cancelled") })
        assertFalse(File(cache, "mpkg-work").exists())
    }

    @Test
    fun loadRemovesLeftovers() {
        File(out, ".9 - x.mpkg.part").writeText("half")
        File(out, "9 - x.mpkg").writeText("keep")
        File(cache, "mpkg-work").mkdirs()
        File(cache, "mpkg-work/000.bin").writeText("spool")
        manager()
        assertEquals(listOf("9 - x.mpkg"), out.list()!!.toList())
        assertFalse(File(cache, "mpkg-work").exists())
    }

    @Test
    fun deleteOutput() {
        scene(18)
        val m = manager()
        m.start(ConvertRequest(18, "A", Quality.ORIGINAL))
        waitIdle(m)
        File(out, "180 - other.mpkg").writeText("not ours")
        assertTrue(m.deleteOutput(18))
        assertEquals(listOf("180 - other.mpkg"), out.list()!!.toList())
        assertNull(m.state.value.records[18])
    }

    /** Review 1, C-M4 (app side): the quality sheet's plan never lets an Error out (it runs in a LaunchedEffect). */
    @Test
    fun planTurnsErrorsIntoAFailure() {
        scene(19)
        val oom = object : ImageDecoder by FakeDecoder() {
            override fun bounds(data: ByteArray, off: Int, len: Int): Size = throw OutOfMemoryError("Java heap space")
        }
        val r = manager(oom).plan(19)
        assertTrue(r.exceptionOrNull() is weworkshop.mpkg.ConvertException)
        assertTrue(r.exceptionOrNull()!!.message!!.isNotBlank())
        val deep = object : ImageDecoder by FakeDecoder() {
            override fun bounds(data: ByteArray, off: Int, len: Int): Size = throw StackOverflowError()
        }
        val r2 = manager(deep).plan(19)
        assertTrue(r2.exceptionOrNull() is weworkshop.mpkg.ConvertException)
        assertTrue(manager().plan(19).isSuccess)
    }

    /** Review 1, B-L2: start and cancel racing with the end of a run never leave a conversion "running". */
    @Test
    fun startAndCancelRacingTheEndOfARunNeverLeaveItRunning() {
        scene(20)
        scene(21)
        val m = manager()
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val other = Thread {
            while (!stop.get()) {
                m.cancel(21)
                m.start(ConvertRequest(21, "B", Quality.ORIGINAL))
            }
        }.apply { start() }
        try {
            repeat(15) {
                m.start(ConvertRequest(20, "A", Quality.ORIGINAL))
                val end = System.currentTimeMillis() + 5_000
                while (m.state.value.running?.request?.id == 20L && System.currentTimeMillis() < end) Thread.sleep(1)
            }
        } finally {
            stop.set(true)
            other.join(5_000)
        }
        m.cancel(21)
        waitIdle(m)
        assertNull(m.state.value.running)
    }
}
