package com.tgdrive.core.download.ai

import com.tgdrive.core.db.entity.FaceClusterEntity
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

/**
 * Pure-Kotlin facial landmark geometry encoder, cosine-similarity cluster matcher,
 * and People & Pets summary builder backed by [FaceClusterEntity].
 */
object FaceClusterEngine {
    const val DEFAULT_SIMILARITY_THRESHOLD = 0.85f
    const val EMBEDDING_DIM = 16

    /**
     * Builds a normalized 16-d geometry vector from a bounding box `(left, top, right, bottom)`,
     * landmark points normalized inside that box, and optional face attributes.
     */
    fun buildLandmarkEmbedding(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        normalizedLandmarks: List<Pair<Float, Float>>,
        smilingProb: Float? = null,
        leftEyeOpenProb: Float? = null,
        rightEyeOpenProb: Float? = null,
        headEulerY: Float = 0f,
        headEulerZ: Float = 0f,
    ): FloatArray {
        val w = (right - left).coerceAtLeast(1f)
        val h = (bottom - top).coerceAtLeast(1f)
        val vec = FloatArray(EMBEDDING_DIM)
        vec[0] = (w / h).coerceIn(0.3f, 3.0f)
        for (idx in 0 until 5) {
            val pt = normalizedLandmarks.getOrNull(idx)
            if (pt != null) {
                vec[1 + idx * 2] = ((pt.first - left) / w).coerceIn(0f, 1f)
                vec[2 + idx * 2] = ((pt.second - top) / h).coerceIn(0f, 1f)
            } else {
                vec[1 + idx * 2] = 0.5f
                vec[2 + idx * 2] = 0.5f
            }
        }
        vec[11] = smilingProb ?: 0.5f
        vec[12] = leftEyeOpenProb ?: 0.5f
        vec[13] = rightEyeOpenProb ?: 0.5f
        vec[14] = ((headEulerY / 45f) * 0.5f + 0.5f).coerceIn(0f, 1f)
        vec[15] = ((headEulerZ / 45f) * 0.5f + 0.5f).coerceIn(0f, 1f)
        return l2Normalize(vec)
    }

    fun l2Normalize(raw: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in raw) sumSq += v * v
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return FloatArray(raw.size)
        return FloatArray(raw.size) { i -> raw[i] / norm }
    }

    fun encodeEmbedding(vec: FloatArray): String =
        vec.joinToString(",") { v -> String.format(Locale.US, "%.5f", v) }

    fun parseEmbedding(csv: String): FloatArray {
        if (csv.isBlank()) return FloatArray(0)
        val parts = csv.split(',')
        val out = FloatArray(parts.size)
        for (i in parts.indices) {
            out[i] = parts[i].trim().toFloatOrNull() ?: 0f
        }
        return out
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        if (denom <= 1e-8) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Finds the best existing cluster whose centroid (mean normalized embedding) has cosine
     * similarity >= [threshold], or creates a fresh cluster ID + label if none match.
     */
    fun assignCluster(
        embedding: FloatArray,
        existingFaces: List<FaceClusterEntity>,
        isPet: Boolean = false,
        threshold: Float = DEFAULT_SIMILARITY_THRESHOLD,
    ): Pair<String, String> {
        val normEmb = l2Normalize(embedding)
        val grouped = existingFaces
            .filter { it.isPet == isPet }
            .groupBy { it.clusterId }

        var bestClusterId: String? = null
        var bestClusterName = ""
        var bestScore = threshold

        for ((cid, rows) in grouped) {
            val centroid = computeCentroid(rows) ?: continue
            val sim = cosineSimilarity(normEmb, centroid)
            if (sim >= bestScore) {
                bestScore = sim
                bestClusterId = cid
                bestClusterName = rows.firstOrNull { it.clusterName.isNotBlank() }?.clusterName.orEmpty()
            }
        }

        if (bestClusterId != null) {
            return bestClusterId to bestClusterName
        }
        val prefix = if (isPet) "pet_" else "person_"
        val newId = "$prefix${UUID.randomUUID().toString().take(8)}"
        return newId to ""
    }

    private fun computeCentroid(rows: List<FaceClusterEntity>): FloatArray? {
        if (rows.isEmpty()) return null
        val parsed = rows.map { parseEmbedding(it.embeddingCsv) }.filter { it.size == EMBEDDING_DIM }
        if (parsed.isEmpty()) return null
        val acc = FloatArray(EMBEDDING_DIM)
        for (v in parsed) {
            for (i in acc.indices) acc[i] += v[i]
        }
        return l2Normalize(acc)
    }
}
