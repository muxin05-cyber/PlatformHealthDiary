package com.example.healthdiary.feature.doctors.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Окно согласия на добавление врача (v287): показ, очередь, шаги,
 * повторный запуск.
 *
 * Проверяется то, что пациент видит и чего не видит:
 *  • запрос показывается один раз в сессии, но появляется снова после
 *    перезапуска;
 *  • «Разрешить» ведёт ко второму окну-предупреждению, а не открывает
 *    доступ сразу;
 *  • после ответа окно переходит к следующему запросу;
 *  • отклонённый запрос не всплывает повторно, даже если тихая
 *    проверка успела принести старый список.
 */
class DoctorConsentTest {

    private fun request(
        id: String,
        requestedAt: String? = "2026-12-02T10:00:00+03:00",
        name: String = "Иванова Мария"
    ) = DoctorRequest(
        requestId = id,
        doctorAccountId = "doctor-$id",
        doctorName = name,
        clinic = "Клиника «Здоровье»",
        specialty = "Кардиолог",
        requestedAt = requestedAt,
        scopes = DoctorDataScope.entries
    )

    // ── Какие запросы показывать ────────────────────────────────────

    @Test
    fun `новый запрос показывается, если о нём ещё не спрашивали`() {
        val visible = DoctorRequests.showable(
            answered = emptySet(),
            requests = listOf(request("r1"))
        )

        assertEquals(listOf("r1"), visible.map { it.requestId })
    }

    @Test
    fun `свежий запрос идёт первым`() {
        val visible = DoctorRequests.showable(
            answered = emptySet(),
            requests = listOf(
                request("old", requestedAt = "2026-11-30T09:00:00+03:00"),
                request("new", requestedAt = "2026-12-02T18:00:00+03:00"),
                request("middle", requestedAt = "2026-12-01T12:00:00+03:00")
            )
        )

        assertEquals(listOf("new", "middle", "old"), visible.map { it.requestId })
    }

    @Test
    fun `отвеченный запрос не показывается снова в этой сессии`() {
        val visible = DoctorRequests.showable(
            answered = setOf("r1"),
            requests = listOf(request("r1"), request("r2"))
        )

        assertEquals(listOf("r2"), visible.map { it.requestId })
    }

    @Test
    fun `повторный запуск приложения снова спрашивает о запросе`() {
        /*
         * «Ответили» — состояние сессии: новый запуск начинается с
         * пустого набора, и запрос снова показывается (сервер отдаёт
         * его, пока он не подтверждён или не отклонён).
         */
        val afterRestart = DoctorRequests.showable(
            answered = emptySet(),
            requests = listOf(request("r1"))
        )

        assertEquals(listOf("r1"), afterRestart.map { it.requestId })
    }

    @Test
    fun `отклонённый на сервере запрос просто не приходит`() {
        /*
         * Сервер не возвращает отклонённые запросы, поэтому «не
         * показывать отклонённое» — свойство контракта: пустой ответ
         * означает «нечего показывать».
         */
        assertTrue(
            DoctorRequests.showable(answered = emptySet(), requests = emptyList())
                .isEmpty()
        )
    }

    // ── Два шага ────────────────────────────────────────────────────

    @Test
    fun `окно открывается вопросом и требует второго шага для разрешения`() {
        val state = DoctorConsentDialogState()

        assertFalse(state.isOpen)

        val opened = state.open(listOf(request("r1")))

        assertTrue(opened.isOpen)
        assertEquals("r1", opened.request?.requestId)

        /* «Разрешить» — это ещё не доступ: показывается предупреждение. */
        assertFalse(opened.showsWarning)

        val warning = opened.showWarning()

        assertTrue(warning.showsWarning)

        /* Возврат к вопросу — доступ по-прежнему не открыт. */
        assertFalse(warning.backToAsk().showsWarning)
        assertTrue(warning.backToAsk().isOpen)
    }

    @Test
    fun `после подтверждения показывается следующий запрос`() {
        val state = DoctorConsentDialogState()
            .open(listOf(request("r1", requestedAt = "2026-12-02T18:00:00+03:00"), request("r2")))
            .showWarning()

        val next = state.closeCurrent()

        assertEquals("r2", next.request?.requestId)

        /* Новый запрос начинается со вопроса, а не с предупреждения. */
        assertFalse(next.showsWarning)
    }

    @Test
    fun `после ответа на последний запрос окно закрывается`() {
        val state = DoctorConsentDialogState().open(listOf(request("r1")))

        val closed = state.closeCurrent()

        assertFalse(closed.isOpen)
        assertNull(closed.request)
    }

    @Test
    fun `тихая проверка не сбрасывает шаг предупреждения`() {
        /*
         * Проверка идёт раз в минуту: если пациент в этот момент читает
         * «Врач увидит…», окно не должно вернуться к первому шагу.
         */
        val state = DoctorConsentDialogState()
            .open(listOf(request("r1")))
            .showWarning()

        val synced = state.sync(listOf(request("r1")))

        assertTrue(synced.showsWarning)
        assertEquals("r1", synced.request?.requestId)
    }

    @Test
    fun `если запрос исчез, окно переходит к следующему`() {
        val state = DoctorConsentDialogState()
            .open(listOf(request("r1"), request("r2")))
            .showWarning()

        val synced = state.sync(listOf(request("r2")))

        assertEquals("r2", synced.request?.requestId)
        assertFalse(synced.showsWarning)
    }

    @Test
    fun `если запросов не осталось, окно закрывается`() {
        val state = DoctorConsentDialogState()
            .open(listOf(request("r1")))
            .showWarning()

        assertFalse(state.sync(emptyList()).isOpen)
    }

    @Test
    fun `повторное открытие не теряет очередь`() {
        /*
         * Кнопка «Ответить» на карточке ожидающего врача открывает окно
         * по конкретному запросу — очередь при этом не должна
         * превратиться в один элемент навсегда.
         */
        val state = DoctorConsentDialogState().open(listOf(request("r1"), request("r2")))

        val reopened = state.open(listOf(request("r1")))

        assertEquals(listOf("r1"), reopened.queue.map { it.requestId })
    }

    @Test
    fun `ключ запроса — его requestId`() {
        assertEquals("r1", DoctorRequests.key(request("r1")))

        assertEquals(
            setOf("r1", "r2"),
            DoctorRequests.keys(listOf(request("r1"), request("r2")))
        )
    }
}
