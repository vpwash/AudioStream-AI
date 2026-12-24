package com.audiostream.ai.media

import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

enum class SkipSeekAction {
    SEEK_FORWARD,
    SEEK_BACK,
    DEFAULT
}

object SteeringWheelSkipMapper {

    fun mapSeekCommand(@Player.Command seekCommand: Int): SkipSeekAction {
        return when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_FORWARD -> SkipSeekAction.SEEK_FORWARD

            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_BACK -> SkipSeekAction.SEEK_BACK

            else -> SkipSeekAction.DEFAULT
        }
    }

    fun mapMediaKeyCode(keyCode: Int): SkipSeekAction {
        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> SkipSeekAction.SEEK_FORWARD

            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND -> SkipSeekAction.SEEK_BACK

            else -> SkipSeekAction.DEFAULT
        }
    }

    val STEERING_WHEEL_SEEK_COMMANDS: IntArray = intArrayOf(
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SEEK_FORWARD,
        Player.COMMAND_SEEK_BACK
    )

    fun computeAugmentedCommandIds(
        baseCommandIds: Set<Int>,
        hasMedia: Boolean
    ): Set<Int> {
        if (!hasMedia) return baseCommandIds
        return baseCommandIds + STEERING_WHEEL_SEEK_COMMANDS.toSet()
    }

    fun augmentAvailableCommands(
        baseCommands: Player.Commands,
        hasMedia: Boolean
    ): Player.Commands {
        if (!hasMedia) return baseCommands
        return baseCommands.buildUpon()
            .addAll(*STEERING_WHEEL_SEEK_COMMANDS)
            .build()
    }
}

/**
 * Intercepts Media3 next/previous and forward/back track commands (from car steering wheels,
 * Android Auto, Bluetooth AVRCP, and media notifications) and converts them into relative
 * time seeks (+30s / -15s) for both podcasts and YouTube audio streams.
 */
@OptIn(UnstableApi::class)
class SeekSkipForwardingPlayer(
    private val wrappedPlayer: Player,
    private val seekBackMsProvider: () -> Long = { 15_000L },
    private val seekForwardMsProvider: () -> Long = { 30_000L },
    private val onManualSkip: () -> Unit
) : ForwardingSimpleBasePlayer(wrappedPlayer) {

    fun seekByIncrement(forward: Boolean) {
        onManualSkip()
        val currentPos = wrappedPlayer.currentPosition.coerceAtLeast(0L)
        if (forward) {
            val dur = wrappedPlayer.duration
            val raw = currentPos + seekForwardMsProvider().coerceAtLeast(1_000L)
            val target = if (dur > 0L) raw.coerceAtMost(dur) else raw
            wrappedPlayer.seekTo(target)
        } else {
            val target = (currentPos - seekBackMsProvider().coerceAtLeast(1_000L)).coerceAtLeast(0L)
            wrappedPlayer.seekTo(target)
        }
    }

    override fun getState(): State {
        val baseState = super.getState()
        val hasMedia = !baseState.timeline.isEmpty
        return baseState.buildUpon()
            .setAvailableCommands(
                SteeringWheelSkipMapper.augmentAvailableCommands(
                    baseCommands = baseState.availableCommands,
                    hasMedia = hasMedia
                )
            )
            .build()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        @Player.Command seekCommand: Int
    ): ListenableFuture<*> {
        return when (SteeringWheelSkipMapper.mapSeekCommand(seekCommand)) {
            SkipSeekAction.SEEK_FORWARD -> {
                seekByIncrement(forward = true)
                Futures.immediateVoidFuture()
            }

            SkipSeekAction.SEEK_BACK -> {
                seekByIncrement(forward = false)
                Futures.immediateVoidFuture()
            }

            SkipSeekAction.DEFAULT -> {
                super.handleSeek(mediaItemIndex, positionMs, seekCommand)
            }
        }
    }
}
