package com.example.barofall.domain.processor

import com.example.barofall.domain.model.DetectorConfig

/**
 * Collects [ProcessedFrame]s into overlapping sliding windows configured by [DetectorConfig].
 */
class SlidingWindowBuffer(private val config: DetectorConfig = DetectorConfig()) {

    private val buffer = ArrayDeque<ProcessedFrame>()
    private var framesSinceLastEmit = 0

    fun reset() {
        buffer.clear()
        framesSinceLastEmit = 0
    }

    /**
     * Appends a [ProcessedFrame] and returns a window snapshot when both the window size
     * and step stride criteria are met, or `null` otherwise.
     */
    fun addAndMaybeEmit(frame: ProcessedFrame): List<ProcessedFrame>? {
        val windowSize = config.windowFrameCount.coerceAtLeast(10)
        val stepSize = config.stepFrameCount.coerceAtLeast(1)

        buffer.addLast(frame)
        while (buffer.size > windowSize) {
            buffer.removeFirst()
        }
        framesSinceLastEmit++

        if (buffer.size < windowSize) {
            return null
        }
        if (framesSinceLastEmit < stepSize) {
            return null
        }

        framesSinceLastEmit = 0
        return buffer.toList()
    }

    /**
     * Returns the current buffered frames (useful for short sequences that never reached
     * a full [DetectorConfig.windowFrameCount] at end-of-stream).
     */
    fun flushIfMinimum(minFrames: Int = 50): List<ProcessedFrame>? {
        return if (buffer.size >= minFrames) buffer.toList() else null
    }
}
