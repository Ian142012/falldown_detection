package com.example.barofall.domain.processor

import com.example.barofall.domain.model.DetectorConfig
import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.model.SensorFrame
import kotlin.math.abs

data class ClassificationResult(
    val posture: PostureState,
    val confidence: Float,
    val features: WindowFeatures,
    val smoothedDeltaHM: Float,
    val pressureDriftOffsetHpa: Float = 0f
)

/**
 * Stateful hybrid posture & fall classifier combining:
 * 1. Signal preprocessing & sliding windowing
 * 2. Barometric + IMU physical guardrails (Δh drop, ground proximity, impact/flip, post-fall stillness)
 * 3. Template similarity via [PatternMatcher]
 * 4. Temporal state smoothing (with immediate high-priority trigger for [PostureState.FALL_DETECTED])
 */
class PostureClassifier(
    private val config: DetectorConfig = DetectorConfig(),
    private var patternMatcher: PatternMatcher = PatternMatcher.EMPTY
) {
    private val preprocessor = SignalPreprocessor(config)
    private val windowBuffer = SlidingWindowBuffer(config)

    private var stablePosture: PostureState = PostureState.UNKNOWN
    private var pendingPosture: PostureState? = null
    private var pendingCount: Int = 0
    private var fallRecoveryCount: Int = 0

    private var lastConfiguredBasePressureHpa: Float? = null
    private var pressureDriftOffsetHpa: Float = 0f
    private var consecutiveSteadyStandingWindows: Int = 0
    private var standingAnchorPressureHpa: Float? = null
    private var recentSteadyDeltaHM: Float? = null

    fun updatePatternMatcher(matcher: PatternMatcher) {
        patternMatcher = matcher
    }

    fun reset() {
        preprocessor.reset()
        windowBuffer.reset()
        stablePosture = PostureState.UNKNOWN
        pendingPosture = null
        pendingCount = 0
        fallRecoveryCount = 0
        lastConfiguredBasePressureHpa = null
        pressureDriftOffsetHpa = 0f
        consecutiveSteadyStandingWindows = 0
        standingAnchorPressureHpa = null
        recentSteadyDeltaHM = null
    }

    /**
     * Unlatches [PostureState.FALL_DETECTED] after post-cancel double-confirmation
     * (e.g., user confirmed "I'm fine" and stayed stationary on the ground/seat for 3s),
     * transitioning to [PostureState.LIE_TRANSITION] or [PostureState.SIT_TRANSITION].
     */
    fun resolveFallToRestPosture(deltaHM: Float? = null): PostureState {
        if (stablePosture != PostureState.FALL_DETECTED) return stablePosture
        val target = if (deltaHM != null && deltaHM > config.groundProximityMaxM) {
            PostureState.SIT_TRANSITION
        } else {
            PostureState.LIE_TRANSITION
        }
        stablePosture = target
        pendingPosture = null
        pendingCount = 0
        fallRecoveryCount = 0
        return target
    }

    /**
     * Feeds a single [SensorFrame] and returns a [ClassificationResult] whenever
     * a sliding window completes, or `null` while waiting for the next step.
     */
    fun processFrame(frame: SensorFrame, basePressureHpa: Float): ClassificationResult? {
        if (lastConfiguredBasePressureHpa != basePressureHpa) {
            lastConfiguredBasePressureHpa = basePressureHpa
            pressureDriftOffsetHpa = 0f
            consecutiveSteadyStandingWindows = 0
            standingAnchorPressureHpa = null
            recentSteadyDeltaHM = null
        }
        val effectiveBasePressure = basePressureHpa + pressureDriftOffsetHpa
        val processed = preprocessor.process(frame, effectiveBasePressure)
        val window = windowBuffer.addAndMaybeEmit(processed) ?: return null
        val features = FeatureExtractor.extract(window)
        updateDriftCompensation(features, window)
        return classifyWindow(features, processed.smoothedDeltaHM)
    }

    private fun updateDriftCompensation(features: WindowFeatures, window: List<ProcessedFrame>) {
        // Use variance-based stillness (accStd & gyroMax) rather than accSma against 9.81,
        // so real-device accelerometer gravity bias does not block drift compensation.
        val isSteadyStationary = features.accStd < 0.35f &&
            features.gyroMax < 0.8f &&
            abs(features.deltaHWindow) < 0.20f

        if (!isSteadyStationary) {
            consecutiveSteadyStandingWindows = 0
            standingAnchorPressureHpa = null
            return
        }

        consecutiveSteadyStandingWindows++
        val windowMeanPressure = window.map { it.frame.pressureHpa.toDouble() }.average().toFloat()
        val anchor = standingAnchorPressureHpa
        if (anchor == null) {
            standingAnchorPressureHpa = windowMeanPressure
        } else if (config.driftCompensationEnabled &&
            consecutiveSteadyStandingWindows >= config.standingDriftWarmupWindows
        ) {
            val driftStep = (windowMeanPressure - anchor) * config.driftEmaAlpha.coerceIn(0.001f, 0.05f)
            pressureDriftOffsetHpa += driftStep
            standingAnchorPressureHpa = anchor + driftStep
        }
    }

    fun classifyWindow(features: WindowFeatures, smoothedDeltaHM: Float = features.deltaHEnd): ClassificationResult {
        val matchResult = patternMatcher.match(features)
        val (rawPosture, confidence) = evaluateHybridDecision(features, matchResult)

        // Temporal smoothing & fall latch:
        // - FALL_DETECTED triggers immediately and latches while the user remains low/inactive on the ground.
        // - Non-fall states require 2 consecutive hits unless confidence >= 0.85 or starting from UNKNOWN.
        val outputPosture = if (rawPosture == PostureState.FALL_DETECTED) {
            stablePosture = PostureState.FALL_DETECTED
            pendingPosture = null
            pendingCount = 0
            fallRecoveryCount = 0
            PostureState.FALL_DETECTED
        } else if (stablePosture == PostureState.FALL_DETECTED) {
            val isStandingBackUp = features.deltaHEnd > config.groundProximityMaxM + 0.25f
            val isRisingAndMoving = features.deltaHEnd > config.groundProximityMaxM &&
                (features.accStd >= 1.5f || features.gyroMax >= 2.2f)
            if (isStandingBackUp || isRisingAndMoving) {
                fallRecoveryCount++
            } else {
                fallRecoveryCount = 0
            }
            if (fallRecoveryCount >= 3) {
                stablePosture = rawPosture
                pendingPosture = null
                pendingCount = 0
                fallRecoveryCount = 0
            }
            stablePosture
        } else if (stablePosture == PostureState.UNKNOWN || confidence >= 0.85f) {
            stablePosture = rawPosture
            pendingPosture = null
            pendingCount = 0
            rawPosture
        } else if (rawPosture == stablePosture) {
            pendingPosture = null
            pendingCount = 0
            stablePosture
        } else {
            if (pendingPosture == rawPosture) {
                pendingCount++
            } else {
                pendingPosture = rawPosture
                pendingCount = 1
            }
            if (pendingCount >= 2) {
                stablePosture = rawPosture
                pendingPosture = null
                pendingCount = 0
            }
            stablePosture
        }

        if (rawPosture == PostureState.STANDING || rawPosture == PostureState.WALKING) {
            recentSteadyDeltaHM = features.deltaHEnd
        }

        return ClassificationResult(
            posture = outputPosture,
            confidence = confidence,
            features = features,
            smoothedDeltaHM = smoothedDeltaHM,
            pressureDriftOffsetHpa = pressureDriftOffsetHpa
        )
    }

    private fun evaluateHybridDecision(
        f: WindowFeatures,
        match: PatternMatchResult
    ): Pair<PostureState, Float> {
        val hasImpact = f.accMax >= config.impactAccThresholdMs2
        val hasRotationalImpact = f.accMax >= 21.0f && f.gyroMax >= config.gyroFlipThresholdRadS
        val hasKinematics = hasImpact || hasRotationalImpact

        val hasBaroDrop = f.deltaHWindow <= -config.fallHeightDropThresholdM &&
            f.minVerticalVelocityMs <= -0.15f
        val isNearAbsoluteGround = f.deltaHEnd <= config.groundProximityMaxM
        val isNearRelativeGround = recentSteadyDeltaHM?.let { steadyDelta ->
            f.deltaHEnd <= (steadyDelta - config.fallHeightDropThresholdM * 0.85f) &&
                f.postPeakAccStd < 2.5f
        } ?: false
        val isNearGround = isNearAbsoluteGround || isNearRelativeGround
        val notContinuousRunning = f.postPeakAccStd < 8.5f

        // 1. Fall Detection (requires BOTH kinematic impact/flip AND barometric Δh drop near ground)
        if (hasKinematics && hasBaroDrop && isNearGround && notContinuousRunning) {
            val fallPatternScore = match.scores[PostureState.FALL_DETECTED] ?: 0.5f
            val conf = (0.78f + 0.20f * fallPatternScore).coerceIn(0.75f, 0.98f)
            return PostureState.FALL_DETECTED to conf
        }

        // 2. Standing (strictly stationary: very low variance, low angular velocity, minimal Δh change)
        if (f.accStd < 0.42f && f.gyroMax < 1.1f && abs(f.deltaHWindow) < 0.20f && f.accMean in 8.8f..10.8f) {
            return PostureState.STANDING to 0.90f
        }

        // 3. Running (very high rhythmic acceleration variance & peaks)
        if (f.accStd >= 5.5f && f.accMax >= 30.0f && f.accZeroCrossingRate >= 3.0f) {
            val runScore = match.scores[PostureState.RUNNING] ?: 0.6f
            return PostureState.RUNNING to (0.75f + 0.20f * runScore).coerceAtMost(0.95f)
        }

        // 4. Stairs Up / Down (rhythmic gait + sustained Δh slope, without fall kinematics)
        val slope = f.deltaHWindow / f.durationSec.coerceAtLeast(0.5f)
        if (f.accStd in 0.8f..6.5f && f.accZeroCrossingRate >= 1.5f) {
            if (slope >= config.stairsSlopeThresholdMs) {
                return PostureState.STAIRS_UP to 0.80f
            }
            if (slope <= -config.stairsSlopeThresholdMs && !hasKinematics) {
                return PostureState.STAIRS_DOWN to 0.80f
            }
        }

        // 5. Rhythmic Walking detection (even gentle walking has sustained zero-crossings & flat Δh)
        if (f.accStd in 0.65f..5.5f &&
            f.accZeroCrossingRate >= 2.2f &&
            abs(f.deltaHWindow) < 0.22f &&
            f.gyroMax < 6.0f
        ) {
            val walkScore = match.scores[PostureState.WALKING] ?: 0.5f
            return PostureState.WALKING to (0.68f + 0.22f * walkScore).coerceAtMost(0.92f)
        }

        // 6. PatternMatcher disambiguation for Sit / Lie / Walking (excluding FALL_DETECTED since
        //    fall guardrails above were not met, preventing false fall alarms on quick sitting).
        val isVerticalTransition = abs(f.deltaHWindow) >= 0.22f
        val nonFallScores = match.scores.filterKeys {
            it != PostureState.FALL_DETECTED &&
                it != PostureState.UNKNOWN &&
                it != PostureState.STANDING &&
                (!isVerticalTransition || it != PostureState.WALKING)
        }
        if (nonFallScores.isNotEmpty()) {
            val bestNonFall = nonFallScores.maxByOrNull { it.value }!!
            if (bestNonFall.value >= 0.22f) {
                return bestNonFall.key to bestNonFall.value.coerceIn(0.55f, 0.90f)
            }
        }

        // 7. Pure rule fallback when PatternMatcher has no templates
        return when {
            f.accStd >= 0.7f && f.accZeroCrossingRate >= 1.8f -> PostureState.WALKING to 0.65f
            f.gyroMax >= 2.5f -> PostureState.LIE_TRANSITION to 0.60f
            else -> PostureState.SIT_TRANSITION to 0.60f
        }
    }
}
