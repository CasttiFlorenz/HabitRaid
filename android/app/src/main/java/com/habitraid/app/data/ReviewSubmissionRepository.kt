package com.habitraid.app.data

import java.util.UUID

class EvidenceImageException(message: String) : java.io.IOException(message)

data class EvidenceImage(val bytes: ByteArray, val contentType: String)
data class UploadedEvidence(val imageId: String, val expiresAt: String)
data class ReviewSubmissionInput(val requestId: UUID, val squadId: String,
    val reviewerMembershipIds: List<String>, val imageIds: List<String>, val note: String?)
data class ReviewSubmissionReceipt(val id: String, val status: String, val pointsAwarded: Int)

interface EvidenceImageSource {
    suspend fun read(uri: String): EvidenceImage
}

object UnavailableEvidenceImages : EvidenceImageSource {
    override suspend fun read(uri: String): EvidenceImage = throw java.io.IOException("请重新选择图片")
}

interface ReviewSubmissionRepository {
    suspend fun uploadEvidence(token: String, image: EvidenceImage): UploadedEvidence
    suspend fun submitReview(token: String, habitId: String, input: ReviewSubmissionInput): ReviewSubmissionReceipt
}
