package org.libreframe.app.studio.ui.preview

import android.view.SurfaceView
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

class SurfaceBindingTest {
    /** A [Player] that records the surface calls and listener registrations the binding makes. */
    private class FakePlayer {
        val calls = mutableListOf<String>()
        val listeners = mutableListOf<Player.Listener>()
        var surfaceCommandAvailable = true
        var setFailure: RuntimeException? = null
        var clearFailure: RuntimeException? = null

        val player: Player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
            InvocationHandler { proxy, method, args ->
                when (method.name) {
                    "addListener" -> {
                        listeners += args!![0] as Player.Listener
                        null
                    }
                    "removeListener" -> {
                        listeners -= args!![0] as Player.Listener
                        null
                    }
                    "isCommandAvailable" -> surfaceCommandAvailable
                    "setVideoSurfaceView" -> {
                        setFailure?.let { throw it }
                        calls += "set"
                        null
                    }
                    "clearVideoSurfaceView" -> {
                        calls += "clear"
                        clearFailure?.let { throw it }
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args!![0]
                    "toString" -> "FakePlayer"
                    else -> defaultValue(method.returnType)
                }
            },
        ) as Player

        fun commandsChanged() {
            listeners.toList().forEach { it.onAvailableCommandsChanged(Player.Commands.EMPTY) }
        }
    }

    private companion object {
        fun defaultValue(type: Class<*>): Any? = when (type) {
            Boolean::class.javaPrimitiveType -> false
            Int::class.javaPrimitiveType -> 0
            Long::class.javaPrimitiveType -> 0L
            Float::class.javaPrimitiveType -> 0f
            Double::class.javaPrimitiveType -> 0.0
            else -> null
        }
    }

    private fun surfaceView(): SurfaceView = SurfaceView(null)

    @Test
    fun bind_attachesOnce_evenWhenBoundAgainWithTheSamePair() {
        val fake = FakePlayer()
        val view = surfaceView()
        val binding = SurfaceBinding()

        binding.bind(view, fake.player)
        binding.bind(view, fake.player)

        assertEquals(listOf("set"), fake.calls)
        assertTrue(binding.isAttached)
        assertEquals(1, fake.listeners.size)
    }

    @Test
    fun bind_waitsForTheSurfaceCommand_thenAttachesWhenItAppears() {
        val fake = FakePlayer().apply { surfaceCommandAvailable = false }
        val binding = SurfaceBinding()

        binding.bind(surfaceView(), fake.player)
        assertTrue(fake.calls.isEmpty())
        assertFalse(binding.isAttached)
        assertEquals(1, fake.listeners.size)

        fake.surfaceCommandAvailable = true
        fake.commandsChanged()
        assertEquals(listOf("set"), fake.calls)
        assertTrue(binding.isAttached)

        // Later command changes never attach twice.
        fake.commandsChanged()
        assertEquals(listOf("set"), fake.calls)
    }

    @Test
    fun bind_toAnotherPlayer_detachesTheOldOneFirst() {
        val first = FakePlayer()
        val second = FakePlayer()
        val view = surfaceView()
        val binding = SurfaceBinding()

        binding.bind(view, first.player)
        binding.bind(view, second.player)

        assertEquals(listOf("set", "clear"), first.calls)
        assertTrue(first.listeners.isEmpty())
        assertEquals(listOf("set"), second.calls)
        assertEquals(1, second.listeners.size)
    }

    @Test
    fun bind_toNoPlayer_detachesAndStaysQuiet() {
        val fake = FakePlayer()
        val view = surfaceView()
        val binding = SurfaceBinding()

        binding.bind(view, fake.player)
        binding.bind(view, null)

        assertEquals(listOf("set", "clear"), fake.calls)
        assertFalse(binding.isAttached)
    }

    @Test
    fun release_clearsOnce_andRemovesTheListener() {
        val fake = FakePlayer()
        val binding = SurfaceBinding()
        binding.bind(surfaceView(), fake.player)

        binding.release()
        binding.release()

        assertEquals(listOf("set", "clear"), fake.calls)
        assertTrue(fake.listeners.isEmpty())
        assertFalse(binding.isAttached)
    }

    @Test
    fun release_neverClearsASurfaceItDidNotAttach() {
        val fake = FakePlayer().apply { surfaceCommandAvailable = false }
        val binding = SurfaceBinding()
        binding.bind(surfaceView(), fake.player)

        binding.release()

        assertTrue(fake.calls.isEmpty())
        assertTrue(fake.listeners.isEmpty())
    }

    @Test
    fun release_swallowsAPlayerThatMovedOnOrWasReleased() {
        for (failure in listOf(IllegalArgumentException("not the output"), IllegalStateException("released"))) {
            val fake = FakePlayer().apply { clearFailure = failure }
            val binding = SurfaceBinding()
            binding.bind(surfaceView(), fake.player)

            binding.release()

            assertEquals(listOf("set", "clear"), fake.calls)
            assertTrue(fake.listeners.isEmpty())
            assertFalse(binding.isAttached)
        }
    }

    @Test
    fun attach_toleratesAReleasedPlayer_andRetriesWhenCommandsChange() {
        val fake = FakePlayer().apply { setFailure = IllegalStateException("released") }
        val binding = SurfaceBinding()

        binding.bind(surfaceView(), fake.player)
        assertFalse(binding.isAttached)
        assertTrue(fake.calls.isEmpty())

        fake.setFailure = null
        fake.commandsChanged()
        assertTrue(binding.isAttached)
        assertEquals(listOf("set"), fake.calls)
    }
}
