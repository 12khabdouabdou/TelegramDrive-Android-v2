package com.tgdrive.core.download.ai

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.FaceClusterEntity
import org.junit.jupiter.api.Test

class FaceClusterEngineTest {

    @Test
    fun `buildLandmarkEmbedding normalizes to unit length and round-trips CSV`() {
        val emb = FaceClusterEngine.buildLandmarkEmbedding(
            left = 100f,
            top = 120f,
            right = 300f,
            bottom = 360f,
            normalizedLandmarks = listOf(
                150f to 190f,
                250f to 190f,
                200f to 240f,
                170f to 300f,
                230f to 300f,
            ),
            smilingProb = 0.9f,
            leftEyeOpenProb = 0.95f,
            rightEyeOpenProb = 0.95f,
        )
        assertThat(emb.size).isEqualTo(FaceClusterEngine.EMBEDDING_DIM)
        val csv = FaceClusterEngine.encodeEmbedding(emb)
        val parsed = FaceClusterEngine.parseEmbedding(csv)
        assertThat(FaceClusterEngine.cosineSimilarity(emb, parsed)).isWithin(1e-4f).of(1.0f)
    }

    @Test
    fun `assignCluster merges matching person embeddings above threshold and isolates pets`() {
        val embAlex1 = FaceClusterEngine.buildLandmarkEmbedding(
            left = 50f,
            top = 50f,
            right = 150f,
            bottom = 180f,
            normalizedLandmarks = listOf(75f to 90f, 125f to 90f, 100f to 120f, 82f to 150f, 118f to 150f),
            smilingProb = 0.85f,
        )
        val embAlex2 = FaceClusterEngine.buildLandmarkEmbedding(
            left = 120f,
            top = 80f,
            right = 220f,
            bottom = 210f,
            normalizedLandmarks = listOf(145f to 120f, 195f to 120f, 170f to 150f, 152f to 180f, 188f to 180f),
            smilingProb = 0.82f,
        )
        val existing = listOf(
            FaceClusterEntity(
                clusterId = "person_alex",
                clusterName = "Alex",
                chatId = 10L,
                messageId = 1L,
                embeddingCsv = FaceClusterEngine.encodeEmbedding(embAlex1),
                isPet = false,
            ),
        )

        val (assignedId, assignedName) = FaceClusterEngine.assignCluster(embAlex2, existing, isPet = false)
        assertThat(assignedId).isEqualTo("person_alex")
        assertThat(assignedName).isEqualTo("Alex")

        val (petClusterId, _) = FaceClusterEngine.assignCluster(embAlex2, existing, isPet = true)
        assertThat(petClusterId).startsWith("pet_")
    }
}
