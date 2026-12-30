package com.headphonealarm.audio

import com.headphonealarm.data.AlarmItem
import com.headphonealarm.data.NoHeadphoneAction
import kotlin.math.pow

/** 试听只走耳机，音量和时长沿用当前闹钟。 */
internal fun AlarmItem.forPreview(): AlarmItem = copy(
    enabled = true,
    vibrate = false,
    headphoneOnly = true,
    noHeadphoneAction = NoHeadphoneAction.WAIT
)

/** 从确认输出、开始出声时计时。百分比在 dB 刻度上匀速增长。 */
internal class VolumeRamp(alarm: AlarmItem) {
    val target = alarm.maxVolumePercent.coerceIn(1, 100)
    private val start = alarm.rampStartPercent.coerceIn(1, target)
    val durationMs = if (start == target) 0L else alarm.volumeRampSeconds.coerceIn(0, 120) * 1000L

    fun at(elapsedMs: Long): Step {
        val progress = if (durationMs == 0L) 1f else elapsedMs.coerceIn(0L, durationMs).toFloat() / durationMs
        return Step(progress, start + (target - start) * progress)
    }

    data class Step(val progress: Float, val percent: Float) {
        // 只逐渐补偿目标档已有的衰减。第一帧仍按起始增益播放，避免低档位时瞬间满增益。
        fun gain(endCorrectionDb: Float = 0f): Float {
            val db = (percent / 100f - 1f) * RANGE_DB + progress * endCorrectionDb
            return 10f.pow(db.coerceAtMost(0f) / 20f)
        }
    }

    fun endCorrectionDb(maxDb: Float, endDb: Float): Float {
        val attenuation = maxDb - endDb
        if (!attenuation.isFinite()) return 0f
        return attenuation.coerceIn(0f, (1f - target / 100f) * RANGE_DB)
    }

    private companion object {
        const val RANGE_DB = 40f
    }
}

/** 系统音量只在当前渐强需要更高档位时补升。手动调节、换路由或限幅后停止补升。 */
internal class MediaVolumeRamp(
    private val maxLevel: Int,
    initialLevel: Int,
    private val endCorrectionDb: Float = 0f,
    private val increase: (expected: Int, target: Int) -> Boolean
) {
    private var expectedLevel = initialLevel
    private var active = true

    fun advance(step: VolumeRamp.Step): Float {
        if (!active || maxLevel <= 0) return step.gain()
        raiseTo(levelFor(step.percent, maxLevel))
        return if (active) step.gain(endCorrectionDb) else step.gain()
    }

    fun boostToMax() = raiseTo(maxLevel)

    private fun raiseTo(level: Int) {
        if (level <= expectedLevel) return
        active = increase(expectedLevel, level)
        expectedLevel = level
    }

    companion object {
        // 向下取整，静音起步时至少申请一档。
        fun levelFor(percent: Float, maxLevel: Int): Int =
            (percent * maxLevel / 100f).toInt().coerceAtLeast(1)
    }
}
