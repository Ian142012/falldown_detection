package com.example.barofall.domain.processor

import com.example.barofall.data.pattern.CsvPatternParser
import com.example.barofall.data.pattern.CsvPatternSequence
import com.example.barofall.domain.model.DetectorConfig
import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.model.SensorFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.sin

class PostureClassifierTest {

    private fun loadCleanedAssetSequences(): List<CsvPatternSequence> {
        val candidates = listOf(
            File("src/main/assets/patterns"),
            File("app/src/main/assets/patterns")
        )
        val dir = candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate assets/patterns directory")

        return dir.listFiles { f -> f.isFile && f.name.endsWith(".csv") && !f.name.startsWith("sample_") }
            ?.sortedBy { it.name }
            ?.map { file ->
                file.bufferedReader().use { reader ->
                    CsvPatternParser.parse(file.name, reader.lineSequence())
                }
            }
            ?: emptyList()
    }

    private fun runSequence(
        classifier: PostureClassifier,
        seq: CsvPatternSequence
    ): List<ClassificationResult> {
        classifier.reset()
        val baseP0 = seq.basePressureHpa ?: 1013.25f
        val results = mutableListOf<ClassificationResult>()
        for (rec in seq.records) {
            classifier.processFrame(rec.frame, baseP0)?.let { results.add(it) }
        }
        return results
    }

    @Test
    fun `all cleaned fall_detected assets trigger FALL_DETECTED`() {
        val sequences = loadCleanedAssetSequences()
        assertTrue(sequences.isNotEmpty(), "Expected cleaned pattern CSVs in assets/patterns")

        val config = DetectorConfig()
        val matcher = PatternMatcher.fromSequences(sequences, config)
        val classifier = PostureClassifier(config, matcher)

        val fallSeqs = sequences.filter { it.dominantLabel == PostureState.FALL_DETECTED }
        assertTrue(fallSeqs.isNotEmpty(), "Expected at least 1 FALL_DETECTED sequence")

        for (seq in fallSeqs) {
            val results = runSequence(classifier, seq)
            assertTrue(results.isNotEmpty(), "No windows emitted for ${seq.name}")
            val detectedFall = results.any { it.posture == PostureState.FALL_DETECTED }
            assertTrue(detectedFall, "Expected FALL_DETECTED for ${seq.name}, got ${results.map { it.posture }}")
        }
    }

    @Test
    fun `non-fall cleaned assets never falsely trigger FALL_DETECTED`() {
        val sequences = loadCleanedAssetSequences()
        val config = DetectorConfig()
        val matcher = PatternMatcher.fromSequences(sequences, config)
        val classifier = PostureClassifier(config, matcher)

        val nonFallSeqs = sequences.filter { it.dominantLabel != PostureState.FALL_DETECTED }
        assertTrue(nonFallSeqs.isNotEmpty())

        for (seq in nonFallSeqs) {
            val results = runSequence(classifier, seq)
            val falseFall = results.any { it.posture == PostureState.FALL_DETECTED }
            assertFalse(
                falseFall,
                "False FALL_DETECTED on ${seq.name} (${seq.dominantLabel}): ${results.map { it.posture }}"
            )
        }
    }

    @Test
    fun `standing walking and running assets classify to expected posture`() {
        val sequences = loadCleanedAssetSequences()
        val config = DetectorConfig()
        val matcher = PatternMatcher.fromSequences(sequences, config)
        val classifier = PostureClassifier(config, matcher)

        val standing = sequences.filter { it.dominantLabel == PostureState.STANDING }
        for (seq in standing) {
            val results = runSequence(classifier, seq)
            assertTrue(results.any { it.posture == PostureState.STANDING }, "Failed STANDING on ${seq.name}")
        }

        val walking = sequences.filter { it.dominantLabel == PostureState.WALKING }
        for (seq in walking) {
            val results = runSequence(classifier, seq)
            assertTrue(results.any { it.posture == PostureState.WALKING }, "Failed WALKING on ${seq.name}")
        }

        val running = sequences.filter { it.dominantLabel == PostureState.RUNNING }
        for (seq in running) {
            val results = runSequence(classifier, seq)
            assertTrue(results.any { it.posture == PostureState.RUNNING }, "Failed RUNNING on ${seq.name}")
        }
    }

    @Test
    fun `synthetic stairs up and down classify without triggering fall`() {
        val config = DetectorConfig()
        val classifier = PostureClassifier(config)
        val baseP0 = 1013.25f

        // Synthetic 3.0s stairs up: rhythmic gait + steady pressure drop (~0.04 hPa/s -> +0.33 m/s)
        val upFrames = (0 until 150).map { i ->
            val t = i * 20L
            val gait = 2.5f * sin(i * 0.25f)
            val pressure = baseP0 - (i / 150f) * 0.14f // ~ +1.15m climb
            SensorFrame(t, 0.2f, 9.81f + gait, 0.3f, 0.3f, 0.2f, 0.1f, pressure)
        }
        classifier.reset()
        val upResults = upFrames.mapNotNull { classifier.processFrame(it, baseP0) }
        assertTrue(upResults.any { it.posture == PostureState.STAIRS_UP })
        assertFalse(upResults.any { it.posture == PostureState.FALL_DETECTED })

        // Synthetic 3.0s stairs down: rhythmic gait + steady pressure rise (~ -1.15m descent)
        val downFrames = (0 until 150).map { i ->
            val t = i * 20L
            val gait = 2.5f * sin(i * 0.25f)
            val pressure = (baseP0 - 0.14f) + (i / 150f) * 0.14f
            SensorFrame(t, 0.2f, 9.81f + gait, 0.3f, 0.3f, 0.2f, 0.1f, pressure)
        }
        classifier.reset()
        val downResults = downFrames.mapNotNull { classifier.processFrame(it, baseP0) }
        assertEquals(PostureState.STAIRS_DOWN, downResults.last().posture)
        assertFalse(downResults.any { it.posture == PostureState.FALL_DETECTED })
    }

    @Test
    fun `fall state latches while user remains still on ground`() {
        val sequences = loadCleanedAssetSequences()
        val config = DetectorConfig()
        val classifier = PostureClassifier(config, PatternMatcher.fromSequences(sequences, config))

        val fallSeq = sequences.first { it.dominantLabel == PostureState.FALL_DETECTED }
        val baseP0 = fallSeq.basePressureHpa ?: 1013.25f
        val results = runSequence(classifier, fallSeq).toMutableList()
        assertTrue(results.any { it.posture == PostureState.FALL_DETECTED })

        // Append 3.0s of stationary ground frames after the fall
        val lastRecord = fallSeq.records.last()
        val lastT = lastRecord.frame.timestampMs
        for (i in 1..150) {
            val stillFrame = SensorFrame(
                timestampMs = lastT + i * 20L,
                ax = 0.05f,
                ay = 9.81f,
                az = 0.05f,
                gx = 0.01f,
                gy = 0.01f,
                gz = 0.01f,
                pressureHpa = baseP0
            )
            classifier.processFrame(stillFrame, baseP0)?.let { results.add(it) }
        }
        assertEquals(PostureState.FALL_DETECTED, results.last().posture)
    }

    @Test
    fun `gentle walking and gentle sit transition are not swallowed by standing`() {
        val sequences = loadCleanedAssetSequences()
        val config = DetectorConfig()
        val classifier = PostureClassifier(config, PatternMatcher.fromSequences(sequences, config))
        val baseP0 = 1013.25f

        // Gentle walking: accStd ~ 0.9, rhythmic ~2.5 Hz zero crossings, flat Δh
        val walkFrames = (0 until 200).map { i ->
            val t = i * 20L
            val gait = 1.25f * sin(i * 0.30f)
            SensorFrame(t, 0.1f, 9.81f + gait, 0.1f, 0.2f, 0.2f, 0.1f, baseP0)
        }
        classifier.reset()
        val walkResults = walkFrames.mapNotNull { classifier.processFrame(it, baseP0) }
        assertTrue(
            walkResults.any { it.posture == PostureState.WALKING },
            "Expected WALKING for gentle gait, got ${walkResults.map { it.posture }}"
        )

        // Gentle sit transition: small smooth Δh drop (~ -0.35m) with mild motion
        val sitFrames = (0 until 150).map { i ->
            val t = i * 20L
            val progress = (i / 150f).coerceIn(0f, 1f)
            val accY = 9.81f + if (i in 40..90) 1.5f * sin((i - 40) * 0.12f) else 0f
            val gyroX = if (i in 40..90) 1.4f else 0.05f
            val pressure = baseP0 - 0.08f + progress * 0.045f // ~ +0.67m -> +0.30m
            SensorFrame(t, 0.1f, accY, 0.2f, gyroX, 0.1f, 0.1f, pressure)
        }
        classifier.reset()
        val sitResults = sitFrames.mapNotNull { classifier.processFrame(it, baseP0) }
        assertTrue(
            sitResults.any { it.posture == PostureState.SIT_TRANSITION || it.posture == PostureState.LIE_TRANSITION },
            "Expected transition posture, got ${sitResults.map { it.posture }}"
        )
    }

    @Test
    fun `steady standing compensates slow atmospheric pressure drift`() {
        val config = DetectorConfig(
            driftCompensationEnabled = true,
            standingDriftWarmupWindows = 10,
            driftEmaAlpha = 0.05f
        )
        val classifier = PostureClassifier(config)
        val baseP0 = 1013.25f

        // Simulate 60s (3000 frames @ 50Hz) of steady standing at ~1.0m (-0.12 hPa)
        // while atmospheric pressure slowly drifts by -0.36 hPa (would be ~4.0m without compensation)
        var lastResult: ClassificationResult? = null
        for (i in 0 until 3000) {
            val t = i * 20L
            val progress = (i / 3000f)
            val pressure = (baseP0 - 0.12f) - progress * 0.36f
            val frame = SensorFrame(t, 0.02f, 9.81f, 0.02f, 0.01f, 0.01f, 0.01f, pressure)
            classifier.processFrame(frame, baseP0)?.let { lastResult = it }
        }
        val result = lastResult!!
        assertEquals(PostureState.STANDING, result.posture)
        assertTrue(
            result.pressureDriftOffsetHpa < -0.10f,
            "Expected negative drift offset compensating pressure drop, got ${result.pressureDriftOffsetHpa}"
        )
        assertTrue(
            result.smoothedDeltaHM < 2.5f,
            "Expected compensated Δh to stay well below 4.0m uncompensated drift, got ${result.smoothedDeltaHM}"
        )
    }

    @Test
    fun `fall triggers via relative ground drop even with uncompensated baseline drift`() {
        val config = DetectorConfig(driftCompensationEnabled = false)
        val classifier = PostureClassifier(config)
        val baseP0 = 1013.25f

        // 3s steady standing with +3.0m drifted reading (~4.0m => -0.48 hPa from P0)
        for (i in 0 until 150) {
            val frame = SensorFrame(i * 20L, 0.02f, 9.81f, 0.02f, 0.01f, 0.01f, 0.01f, baseP0 - 0.48f)
            classifier.processFrame(frame, baseP0)
        }

        // Fall: 1.0m drop (-0.48 hPa -> -0.36 hPa) with impact + flip + post-fall stillness
        val fallResults = mutableListOf<ClassificationResult>()
        for (i in 0 until 150) {
            val t = (150 + i) * 20L
            val pressure = when {
                i < 20 -> baseP0 - 0.48f
                i < 45 -> baseP0 - 0.48f + ((i - 20) / 25f) * 0.12f
                else -> baseP0 - 0.36f
            }
            val accY = when (i) {
                in 25..30 -> 3.5f // free-fall dip
                in 35..38 -> 28.0f // impact peak
                else -> 9.81f
            }
            val gyroX = if (i in 25..40) 5.8f else 0.02f
            val frame = SensorFrame(t, 0.1f, accY, 0.1f, gyroX, 0.1f, 0.1f, pressure)
            classifier.processFrame(frame, baseP0)?.let { fallResults.add(it) }
        }
        assertTrue(
            fallResults.any { it.posture == PostureState.FALL_DETECTED },
            "Expected FALL_DETECTED despite drifted baseline, got ${fallResults.map { it.posture }}"
        )
    }

    @Test
    fun `10-minute stationary device with accelerometer gravity bias stays near 0_9m`() {
        val classifier = PostureClassifier(DetectorConfig())
        val baseP0 = 1013.25f

        // 10 minutes @ 50Hz = 30,000 frames; device has +0.45 m/s^2 gravity bias (10.26 m/s^2)
        // resting at 0.90m (-0.107 hPa) while atmospheric pressure drifts -0.17 hPa (would reach ~2.3m).
        var lastResult: ClassificationResult? = null
        for (i in 0 until 30_000) {
            val t = i * 20L
            val progress = i / 30_000f
            val pressure = (baseP0 - 0.107f) - progress * 0.17f
            val frame = SensorFrame(t, 0.05f, 10.26f, 0.05f, 0.02f, 0.01f, 0.01f, pressure)
            classifier.processFrame(frame, baseP0)?.let { lastResult = it }
        }
        val result = lastResult!!
        assertEquals(PostureState.STANDING, result.posture)
        assertTrue(
            result.smoothedDeltaHM in 0.75f..1.10f,
            "Expected Δh to remain near 0.90m despite 10-min drift & acc bias, got ${result.smoothedDeltaHM}"
        )
    }
}
