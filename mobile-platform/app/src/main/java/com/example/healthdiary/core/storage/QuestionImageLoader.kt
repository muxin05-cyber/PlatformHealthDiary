package com.example.healthdiary.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.example.healthdiary.core.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Иллюстрации к вопросам опроса.
 *
 * Картинка скачивается один раз и хранится в приватной папке
 * приложения, поэтому при следующем открытии вопроса (и при
 * отсутствии интернета) показывается из кэша.
 *
 * Поддерживается два источника:
 *  • `http(s)://…` — с сервера;
 *  • `drawable:<имя>` — встроенный ресурс (демо-опросы).
 *
 * Размер декодированного изображения ограничен: картинка показывается
 * в карточке вопроса, полноразмерный снимок там не нужен.
 */
class QuestionImageLoader(
    private val context: Context
) {

    /*
     * HTTP-клиент создаётся лениво: загрузчик создаётся в контейнере
     * при старте приложения, и инициализация OkHttp на главном потоке
     * задерживала бы первый кадр.
     *
     * Это производный клиент от общего ([HttpClients.shared]): у него
     * свой таймаут соединения, но пул соединений и пул потоков — те же,
     * что у запросов к API. Раньше здесь создавался второй
     * самостоятельный `OkHttpClient` со своими потоками.
     */
    private val client: OkHttpClient by lazy {
        HttpClients.shared.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val memoryCache = LruCache<String, Bitmap>(MEMORY_CACHE_ENTRIES)

    /** Идентификаторы встроенных картинок: `getIdentifier` — вызов через рефлексию. */
    private val drawableIds = HashMap<String, Int>()

    /** Сколько картинок скачано с последней чистки диска. */
    private var downloadsSincePrune = 0

    fun imagesDirectory(): File =
        File(context.filesDir, IMAGES_DIRECTORY).apply { mkdirs() }

    /**
     * @return bitmap или null, если картинки нет и скачать не удалось
     */
    suspend fun load(url: String?): Bitmap? {

        if (url.isNullOrBlank()) return null

        synchronized(memoryCache) {
            memoryCache.get(url)?.let { return it }
        }

        val bitmap = withContext(Dispatchers.IO) {
            when {
                url.startsWith(DRAWABLE_PREFIX) ->
                    loadDrawable(url.removePrefix(DRAWABLE_PREFIX))

                url.startsWith("http", ignoreCase = true) ->
                    loadRemote(url)

                else -> null
            }
        }

        if (bitmap != null) {
            synchronized(memoryCache) { memoryCache.put(url, bitmap) }
        }

        return bitmap
    }

    /**
     * Фоновая предзагрузка: вызывается при обновлении кэша опросов,
     * чтобы картинки были на устройстве до того, как пропадёт сеть.
     */
    suspend fun prefetch(urls: Collection<String>) {

        urls.filter { it.startsWith("http", ignoreCase = true) }
            .distinct()
            .forEach { load(it) }
    }

    private fun loadDrawable(name: String): Bitmap? {

        val resourceId = synchronized(drawableIds) {
            drawableIds.getOrPut(name) {
                context.resources.getIdentifier(
                    name,
                    "drawable",
                    context.packageName
                )
            }
        }

        if (resourceId == 0) return null

        return runCatching {
            ContextCompat.getDrawable(context, resourceId)?.toBitmap()
        }.getOrNull()
    }

    private fun loadRemote(url: String): Bitmap? {

        val file = fileFor(url)

        if (file.exists() && file.length() > 0L) {
            decode(file)?.let { return it }
        }

        val bytes = runCatching {
            client.newCall(Request.Builder().url(url).build())
                .execute()
                .use { response ->
                    if (!response.isSuccessful) return null
                    response.body?.bytes()
                }
        }.getOrNull() ?: return null

        runCatching { file.writeBytes(bytes) }

        /*
         * Кэш картинок не должен расти бесконечно: подчищаем самые
         * старые файлы сверх лимита. Не на каждой загрузке: `listFiles`
         * с сортировкой — это чтение каталога целиком, а предзагрузка
         * идёт пачками по несколько иллюстраций, и лишние обходы
         * каталога ничего не находят.
         */
        if (++downloadsSincePrune >= PRUNE_INTERVAL) {
            downloadsSincePrune = 0
            runCatching { pruneOldImages() }
        }

        return decode(file)
    }

    /**
     * Ограничивает дисковый кэш иллюстраций: опросы приходят
     * месяцами, и без чистки папка росла бы всегда.
     */
    private fun pruneOldImages() {

        val files = imagesDirectory()
            .listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?: return

        if (files.size <= MAX_CACHED_IMAGES) return

        files.drop(MAX_CACHED_IMAGES).forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun decode(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)

        val sample = calculateSampleSize(bounds.outWidth, bounds.outHeight)

        val options = BitmapFactory.Options().apply { inSampleSize = sample }

        BitmapFactory.decodeFile(file.absolutePath, options)
    }.getOrNull()

    private fun calculateSampleSize(width: Int, height: Int): Int {

        if (width <= 0 || height <= 0) return 1

        var sample = 1

        while (width / sample > MAX_DIMENSION || height / sample > MAX_DIMENSION) {
            sample *= 2
        }

        return sample
    }

    private fun fileFor(url: String): File =
        File(imagesDirectory(), "${url.hashCode().toUInt()}.img")

    private companion object {
        const val IMAGES_DIRECTORY = "media/questions"

        /** Сколько иллюстраций держим на диске. */
        const val MAX_CACHED_IMAGES = 60

        /**
         * Через сколько загрузок проверять лимит диска. Запас
         * [MAX_CACHED_IMAGES] + [PRUNE_INTERVAL] файлов ничего не
         * меняет: размер кэша всё равно ограничен, а чтений каталога
         * становится меньше.
         */
        const val PRUNE_INTERVAL = 8

        const val DRAWABLE_PREFIX = "drawable:"
        const val MAX_DIMENSION = 1200
        const val MEMORY_CACHE_ENTRIES = 6
    }
}
