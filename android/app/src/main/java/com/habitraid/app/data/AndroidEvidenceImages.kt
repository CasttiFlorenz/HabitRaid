package com.habitraid.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

class AndroidEvidenceImages(context: Context) : EvidenceImageSource {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun read(uri: String): EvidenceImage = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        if (parsed.scheme != "content") throw EvidenceImageException("请使用系统选图器选择图片")
        val type = resolver.getType(parsed)?.lowercase()
        if (type !in setOf("image/jpeg", "image/png")) throw EvidenceImageException("仅支持 JPEG 或 PNG 图片")
        val bytes = resolver.openInputStream(parsed)?.use { EvidenceImageRules.read(it) }
            ?: throw EvidenceImageException("图片无法读取，请重新选择")
        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
        EvidenceImageRules.validate(type!!, info.outMimeType, info.outWidth, info.outHeight)
        EvidenceImage(bytes, type)
    }

    suspend fun thumbnail(uri: String): Bitmap = withContext(Dispatchers.IO) {
        val image = read(uri)
        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, info)
        var sample = 1
        while (info.outWidth / sample > 512 || info.outHeight / sample > 512) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, options)
            ?: throw EvidenceImageException("预览不可用")
    }
}
