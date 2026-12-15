package com.example.barofall.domain.processor

import com.example.barofall.data.pattern.CsvPatternSequence
import com.example.barofall.domain.model.DetectorConfig
import com.example.barofall.domain.model.PostureState
import kotlin.math.exp
import kotlin.math.sqrt

data class PatternTemplate(
    val label: PostureState,
    val centroid: FloatArray
)

data class PatternMatchResult(
    val bestLabel: PostureState,
    val confidence: Float,
    val scores: Map<PostureState, Float>
)

/**
 * Pure-Kotlin numerical pattern matcher that builds Z-normalized feature templates
 * from labeled [CsvPatternSequence]s and scores incoming [WindowFeatures].
 */
class PatternMatcher(
    private val templates: List<PatternTemplate>,
    private val featureMeans: FloatArray,
    private val featureStds: FloatArray
) {

    fun match(features: WindowFeatures): PatternMatchResult {
        if (templates.isEmpty()) {
            return PatternMatchResult(PostureState.UNKNOWN, 0f, emptyMap())
        }

        val vec = normalize(features.toFeatureVector())
        val rawScores = mutableMapOf<PostureState, Float>()

        for (template in templates) {
            val dist = weightedEuclidean(vec, template.centroid)
            val similarity = exp(-dist / TEMPERATURE)
            val existing = rawScores[template.label]
            if (existing == null || similarity > existing) {
                rawScores[template.label] = similarity
            }
        }

        val sumScores = rawScores.values.sum().coerceAtLeast(1e-6f)
        val normalizedScores = rawScores.mapValues { (_, v) -> v / sumScores }
        val best = normalizedScores.maxByOrNull { it.value }

        return PatternMatchResult(
            bestLabel = best?.key ?: PostureState.UNKNOWN,
            confidence = best?.value ?: 0f,
            scores = normalizedScores
        )
    }

    private fun normalize(raw: FloatArray): FloatArray {
        val out = FloatArray(raw.size)
        for (i in raw.indices) {
            val std = featureStds.getOrElse(i) { 1f }.coerceAtLeast(1e-4f)
            val mean = featureMeans.getOrElse(i) { 0f }
            out[i] = (raw[i] - mean) / std
        }
        return out
    }

    private fun weightedEuclidean(a: FloatArray, b: FloatArray): Float {
        var sumSq = 0f
        for (i in a.indices) {
            val w = FEATURE_WEIGHTS.getOrElse(i) { 1f }
            val diff = a[i] - b.getOrElse(i) { 0f }
            sumSq += w * diff * diff
        }
        return sqrt(sumSq / a.size.coerceAtLeast(1))
    }

    companion object {
        private const val TEMPERATURE = 1.4f

        // Weights aligned with WindowFeatures.toFeatureVector():
        // [accMean, accStd, accMax, accMin, accSma, accZcr, gyroMean, gyroMax, angDisp, dHWin, dHEnd, minVz, maxVz]
        private val FEATURE_WEIGHTS = floatArrayOf(
            0.6f, 1.4f, 1.3f, 0.8f, 1.2f, 1.3f,
            0.8f, 1.3f, 1.2f, 1.5f, 1.3f, 1.1f, 0.9f
        )

        val EMPTY = PatternMatcher(emptyList(), FloatArray(0), FloatArray(0))

        fun fromSequences(
            sequences: List<CsvPatternSequence>,
            config: DetectorConfig = DetectorConfig()
        ): PatternMatcher {
            val labeledVectors = mutableListOf<Pair<PostureState, FloatArray>>()

            for (seq in sequences) {
                val label = seq.dominantLabel
                if (label == PostureState.UNKNOWN || seq.records.isEmpty()) continue
                val baseP0 = seq.basePressureHpa ?: continue

                val preprocessor = SignalPreprocessor(config)
                val windowBuffer = SlidingWindowBuffer(config)
                var emittedAny = false

                for (record in seq.records) {
                    val processed = preprocessor.process(record.frame, baseP0)
                    val window = windowBuffer.addAndMaybeEmit(processed)
                    if (window != null) {
                        val features = FeatureExtractor.extract(window)
                        labeledVectors.add(label to features.toFeatureVector())
                        emittedAny = true
                    }
                }

                if (!emittedAny) {
                    val fallbackWindow = windowBuffer.flushIfMinimum(minFrames = 20)
                    if (fallbackWindow != null) {
                        val features = FeatureExtractor.extract(fallbackWindow)
                        labeledVectors.add(label to features.toFeatureVector())
                    }
                }
            }

            if (labeledVectors.isEmpty()) return EMPTY

            val dim = labeledVectors.first().second.size
            val means = FloatArray(dim)
            val stds = FloatArray(dim)

            for ((_, vec) in labeledVectors) {
                for (i in 0 until dim) means[i] += vec[i]
            }
            for (i in 0 until dim) means[i] /= labeledVectors.size

            for ((_, vec) in labeledVectors) {
                for (i in 0 until dim) {
                    val d = vec[i] - means[i]
                    stds[i] += d * d
                }
            }
            for (i in 0 until dim) {
                stds[i] = sqrt(stds[i] / labeledVectors.size).coerceAtLeast(1e-4f)
            }

            // Compute per-label centroid in Z-normalized space
            val grouped = labeledVectors.groupBy({ it.first }, { (_, vec) ->
                FloatArray(dim) { i -> (vec[i] - means[i]) / stds[i] }
            })

            val templates = grouped.map { (label, vecs) ->
                val centroid = FloatArray(dim)
                for (v in vecs) {
                    for (i in 0 until dim) centroid[i] += v[i]
                }
                for (i in 0 until dim) centroid[i] /= vecs.size
                PatternTemplate(label = label, centroid = centroid)
            }

            return PatternMatcher(templates = templates, featureMeans = means, featureStds = stds)
        }
    }
}
