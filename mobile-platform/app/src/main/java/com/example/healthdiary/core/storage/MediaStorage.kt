package com.example.healthdiary.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.LruCache
import com.example.healthdiary.core.security.CryptoManager
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Файловое хранилище изображений профиля.
 *
 * Фото копируется в приватную папку приложения, а не остаётся
 * SAF-ссылкой: выданное однажды разрешение на чтение может
 * исчезнуть (перезапуск, чистка, переустановка), и аватар
 * превращался в пустую иконку.
 *
 * При сохранении изображение уменьшается до 1024 px по длинной
 * стороне и поворачивается по EXIF: 12-мегапиксельный снимок
 * не должен занимать мегабайты в базе и не должен открываться
 * на весь экран.
 */
class MediaStorage(
    private val context: Context,
    private val crypto: CryptoManager
) {

    /**
     * Кэш декодированных аватаров. Файл на диске зашифрован, и его
     * расшифровка + декодирование JPEG на каждом возврате на вкладку
     * заметно подтормаживает переходы. Храним несколько последних
     * битмапов в памяти; размер считаем по количеству записей.
     */
    private val avatarCache = LruCache<String, Bitmap>(AVATAR_CACHE_ENTRIES)

    fun avatarsDirectory(): File =
        File(context.filesDir, AVATAR_DIRECTORY).apply { mkdirs() }

    /**
     * @return абсолютный путь к сохранённому файлу или null,
     *         если изображение прочитать не удалось.
     */
    fun saveAvatar(accountId: String, source: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }

        runCatching {
            context.contentResolver
                .openInputStream(source)
                ?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateSampleSize(
                bounds.outWidth,
                bounds.outHeight,
                MAX_DIMENSION
            )
        }

        val decoded = runCatching {
            context.contentResolver
                .openInputStream(source)
                ?.use { BitmapFactory.decodeStream(it, null, decodeOptions) }
        }.getOrNull() ?: return null

        val rotated = applyExifRotation(decoded, readRotation(source))
        val scaled = scaleDown(rotated, MAX_DIMENSION)

        val target = File(avatarsDirectory(), "$accountId.jpg")

        val saved = runCatching {
            val compressed = ByteArrayOutputStream()

            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, compressed)

            // Фото — часть медицинского профиля, поэтому на диск
            // попадает только шифротекст (AES-GCM, ключ аккаунта).
            target.writeBytes(crypto.encryptBytesFor(accountId, compressed.toByteArray()))
            true
        }.getOrDefault(false)

        if (!saved) {
            return null
        }

        if (scaled !== rotated) scaled.recycle()
        if (rotated !== decoded) rotated.recycle()
        decoded.recycle()

        // Новый файл — старый битмап в кэше больше не актуален.
        synchronized(avatarCache) { avatarCache.remove(target.absolutePath) }

        return target.absolutePath
    }

    /**
     * Чтение аватара для Compose. Вызывать только с IO-диспетчера.
     *
     * Результат кэшируется в памяти: расшифровка и декодирование —
     * дорогие операции, и повторять их при каждом возврате на
     * вкладку не нужно.
     */
    fun loadAvatar(path: String?): Bitmap? {

        if (path.isNullOrBlank()) return null

        synchronized(avatarCache) {
            avatarCache.get(path)?.let { return it }
        }

        val file = File(path)

        if (!file.exists()) return null

        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null

        val accountId = file.name.substringBeforeLast('.')

        val decodedBytes = crypto.decryptBytesFor(accountId, bytes)
            ?: crypto.decryptBytes(bytes)

        val bitmap = if (decodedBytes != null) {
            runCatching {
                BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
            }.getOrNull()
        } else {
            // Старый формат: обычный JPEG. Читаем и перешифровываем.
            val legacy = runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()

            if (legacy != null) {
                runCatching { file.writeBytes(crypto.encryptBytesFor(accountId, bytes)) }
            }

            legacy
        }

        if (bitmap != null) {
            synchronized(avatarCache) { avatarCache.put(path, bitmap) }
        }

        return bitmap
    }

    fun deleteAvatar(path: String?) {
        if (path.isNullOrBlank()) return

        synchronized(avatarCache) { avatarCache.remove(path) }

        runCatching {
            val file = File(path)
            if (file.exists()) file.delete()
        }
    }

    private fun calculateSampleSize(
        width: Int,
        height: Int,
        maxDimension: Int
    ): Int {
        var sampleSize = 1
        var currentWidth = width
        var currentHeight = height

        while (
            currentWidth / 2 >= maxDimension &&
            currentHeight / 2 >= maxDimension
        ) {
            currentWidth /= 2
            currentHeight /= 2
            sampleSize *= 2
        }

        return sampleSize
    }

    private fun scaleDown(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longestSide = maxOf(bitmap.width, bitmap.height)

        if (longestSide <= maxDimension) return bitmap

        val ratio = maxDimension.toFloat() / longestSide

        val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)

        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private fun readRotation(source: Uri): Float {
        val orientation = runCatching {
            context.contentResolver.openInputStream(source)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    }

    private fun applyExifRotation(bitmap: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return bitmap

        val matrix = Matrix().apply { postRotate(degrees) }

        return Bitmap.createBitmap(
            bitmap,
            0,
            0,
            bitmap.width,
            bitmap.height,
            matrix,
            true
        )
    }

    private companion object {
        const val AVATAR_DIRECTORY = "media/avatars"
        const val MAX_DIMENSION = 1024
        const val JPEG_QUALITY = 85

        /** Сколько декодированных аватаров держать в памяти. */
        const val AVATAR_CACHE_ENTRIES = 4
    }
}
