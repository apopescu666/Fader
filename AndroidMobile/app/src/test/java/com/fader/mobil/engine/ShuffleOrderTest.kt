package com.fader.mobil.engine

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Exercises the real shuffle order inside MixerEngine through reflection, so
 * the permutation invariants are checked without decoding any audio.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShuffleOrderTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val engine = MixerEngine(context)

    private val queueField = MixerEngine::class.java.getDeclaredField("queue").apply { isAccessible = true }
    private val shuffleField = MixerEngine::class.java.getDeclaredField("shuffle").apply { isAccessible = true }
    private val repeatField = MixerEngine::class.java.getDeclaredField("repeatMode").apply { isAccessible = true }
    private val indexField = MixerEngine::class.java.getDeclaredField("index").apply { isAccessible = true }
    private val orderField = MixerEngine::class.java.getDeclaredField("shuffleOrder").apply { isAccessible = true }

    private val rebuild = MixerEngine::class.java
        .getDeclaredMethod("rebuildShuffleOrder", Int::class.javaPrimitiveType)
        .apply { isAccessible = true }
    private val nextIndex = MixerEngine::class.java
        .getDeclaredMethod("nextIndexLocked")
        .apply { isAccessible = true }
    private val prevIndex = MixerEngine::class.java
        .getDeclaredMethod("previousIndexLocked")
        .apply { isAccessible = true }

    private fun seed(size: Int = 20) {
        val queue = ArrayList<AudioSource>()
        for (i in 1..size) {
            queue.add(AudioSource(url = "/local/x/$i.mp3", remote = false, title = "t$i"))
        }
        queueField.set(engine, queue)
        indexField.setInt(engine, 0)
        shuffleField.setBoolean(engine, true)
        repeatField.setInt(engine, 1)
        rebuild.invoke(engine, 0)
    }

    @Suppress("UNCHECKED_CAST")
    private fun order(): List<Int> = (orderField.get(engine) as List<Int>).toList()

    private fun next(): Int = nextIndex.invoke(engine) as Int
    private fun prev(): Int = prevIndex.invoke(engine) as Int

    @After
    fun tearDown() {
        runCatching { engine.release() }
    }

    @Test
    fun permutationStartsAtTheCurrentTrackAndContainsEveryIndexOnce() {
        seed(20)
        val order = order()
        assertEquals(20, order.size)
        assertEquals(0, order.first())
        assertEquals((0 until 20).toList(), order.sorted())
        assertEquals(order.size, order.toSet().size)
    }

    @Test
    fun walkingNextVisitsEveryTrackExactlyOnceThenWrapsWithRepeatAll() {
        seed(20)
        val order = order()
        var index = 0
        val visited = mutableListOf(0)
        repeat(19) {
            index = next()
            visited.add(index)
            indexField.setInt(engine, index)
        }
        assertEquals(order, visited)
        assertEquals(0, next()) // repeat all wraps to the first track of the cycle
    }

    @Test
    fun withoutRepeatTheEndOfTheShuffledQueueStops() {
        seed(20)
        repeatField.setInt(engine, 0)
        val last = order().last()
        indexField.setInt(engine, last)
        assertEquals(-1, next())
    }

    @Test
    fun previousFromTheFirstTrackWrapsOnlyWithRepeatAll() {
        seed(20)
        indexField.setInt(engine, order().first())
        assertEquals(order().last(), prev())
        repeatField.setInt(engine, 0)
        indexField.setInt(engine, order().first())
        assertEquals(order().first(), prev())
    }

    @Test
    fun shuffleOffFallsBackToSequentialOrder() {
        seed(20)
        shuffleField.setBoolean(engine, false)
        indexField.setInt(engine, 5)
        assertEquals(6, next())
        assertEquals(4, prev())
    }

    @Test
    fun rebuildingKeepsTheCurrentTrackFirstAndChangesTheRest() {
        seed(20)
        val first = order()
        indexField.setInt(engine, 7)
        rebuild.invoke(engine, 7)
        val second = order()
        assertEquals(7, second.first())
        assertTrue(second.containsAll((0 until 20).toList()))
        assertFalse(first == second)
    }
}
