package com.audiostream.ai.media

import android.view.KeyEvent
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteeringWheelSkipMapperTest {

    @Test
    fun `maps next and forward commands to SEEK_FORWARD`() {
        assertEquals(SkipSeekAction.SEEK_FORWARD, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_TO_NEXT))
        assertEquals(SkipSeekAction.SEEK_FORWARD, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertEquals(SkipSeekAction.SEEK_FORWARD, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_FORWARD))
    }

    @Test
    fun `maps previous and back commands to SEEK_BACK`() {
        assertEquals(SkipSeekAction.SEEK_BACK, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertEquals(SkipSeekAction.SEEK_BACK, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertEquals(SkipSeekAction.SEEK_BACK, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_BACK))
    }

    @Test
    fun `leaves direct seek commands as DEFAULT`() {
        assertEquals(SkipSeekAction.DEFAULT, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertEquals(SkipSeekAction.DEFAULT, SteeringWheelSkipMapper.mapSeekCommand(Player.COMMAND_SEEK_TO_MEDIA_ITEM))
    }

    @Test
    fun `maps steering wheel media key codes accurately`() {
        assertEquals(SkipSeekAction.SEEK_FORWARD, SteeringWheelSkipMapper.mapMediaKeyCode(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(SkipSeekAction.SEEK_FORWARD, SteeringWheelSkipMapper.mapMediaKeyCode(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
        assertEquals(SkipSeekAction.SEEK_BACK, SteeringWheelSkipMapper.mapMediaKeyCode(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        assertEquals(SkipSeekAction.SEEK_BACK, SteeringWheelSkipMapper.mapMediaKeyCode(KeyEvent.KEYCODE_MEDIA_REWIND))
        assertEquals(SkipSeekAction.DEFAULT, SteeringWheelSkipMapper.mapMediaKeyCode(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
    }

    @Test
    fun `computeAugmentedCommandIds enables all skip and seek commands when media is present`() {
        val augmented = SteeringWheelSkipMapper.computeAugmentedCommandIds(
            baseCommandIds = setOf(Player.COMMAND_PLAY_PAUSE),
            hasMedia = true
        )
        assertTrue(augmented.contains(Player.COMMAND_PLAY_PAUSE))
        assertTrue(augmented.contains(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(augmented.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertTrue(augmented.contains(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(augmented.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertTrue(augmented.contains(Player.COMMAND_SEEK_FORWARD))
        assertTrue(augmented.contains(Player.COMMAND_SEEK_BACK))
    }

    @Test
    fun `computeAugmentedCommandIds leaves commands unchanged when no media is present`() {
        val base = setOf(Player.COMMAND_PLAY_PAUSE)
        val augmented = SteeringWheelSkipMapper.computeAugmentedCommandIds(
            baseCommandIds = base,
            hasMedia = false
        )
        assertEquals(base, augmented)
        assertFalse(augmented.contains(Player.COMMAND_SEEK_TO_NEXT))
        assertFalse(augmented.contains(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertFalse(augmented.contains(Player.COMMAND_SEEK_FORWARD))
        assertFalse(augmented.contains(Player.COMMAND_SEEK_BACK))
    }
}
