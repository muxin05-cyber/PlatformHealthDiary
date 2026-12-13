package com.example.healthdiary.data.remote

import com.example.healthdiary.core.telemetry.Breadcrumbs
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.HttpException
import retrofit2.Response

/**
 * HTTP-коды запросов попадают в журнал действий.
 *
 * Метка `http:<code>:<path>` — единственное место, где видно, почему
 * экран не загрузился, не разбирая каждый репозиторий. Проверяется и
 * успешный ответ (`http:200:…`), и отказ (`http:401:…`), причём путь
 * без идентификаторов.
 */
class RemoteResultBreadcrumbsTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `успешный запрос отмечается кодом 200 и путём`() = runBlocking {

        Breadcrumbs.install(temporaryFolder.root)
        Breadcrumbs.clear()

        val result = remoteResult(
            messageOf = { "ошибка" },
            path = "api/surveys/catalog"
        ) { 42 }

        assertTrue(result.isSuccess)
        assertTrue(
            Breadcrumbs.snapshot().any { it.name == "http:200:api/surveys/catalog" }
        )
    }

    @Test
    fun `отказ сервера отмечается кодом и путём без query`() = runBlocking {

        Breadcrumbs.install(temporaryFolder.root)
        Breadcrumbs.clear()

        val result = remoteResult<Unit>(
            messageOf = { "ошибка" },
            path = "api/surveys/search"
        ) {
            throw HttpException(
                Response.error<Unit>(
                    401,
                    "{\"error\":\"unauthorized\"}"
                        .toResponseBody("application/json".toMediaType())
                )
            )
        }

        assertTrue(result.isFailure)
        assertTrue(
            Breadcrumbs.snapshot().any { it.name == "http:401:api/surveys/search" }
        )
    }
}
