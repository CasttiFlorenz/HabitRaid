package com.habitraid.app.data

import java.io.ByteArrayOutputStream
import java.io.InputStream

internal const val MAX_EVIDENCE_BYTES = 5 * 1024 * 1024

internal object EvidenceImageRules {
    fun read(stream: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (output.size() <= MAX_EVIDENCE_BYTES) {
            val count = stream.read(buffer, 0, minOf(buffer.size, MAX_EVIDENCE_BYTES + 1 - output.size()))
            if (count < 0) break
            if (count == 0) {
                val single = stream.read()
                if (single < 0) break
                output.write(single)
            } else output.write(buffer, 0, count)
        }
        if (output.size() !in 1..MAX_EVIDENCE_BYTES) throw EvidenceImageException("单张图片须在 5 MiB 以内")
        return output.toByteArray()
    }

    fun validate(contentType: String, decodedType: String?, width: Int, height: Int) {
        if (contentType !in setOf("image/jpeg", "image/png") || contentType != decodedType ||
            width !in 1..8192 || height !in 1..8192 || width.toLong() * height > 16_000_000)
            throw EvidenceImageException("图片格式无效或尺寸过大，请更换图片")
    }
}
