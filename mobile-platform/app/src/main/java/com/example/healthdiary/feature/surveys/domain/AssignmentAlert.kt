package com.example.healthdiary.feature.surveys.domain

/**
 * Что сделать, когда проверка назначений нашла новые (v258).
 *
 * Один и тот же ответ приходит из двух мест: фоновый воркер
 * (`MySurveysWorker`) и экран «Мои опросы» (наблюдение в реальном
 * времени). Раньше решение «показывать ли уведомление» было вписано
 * прямо в воркер, а экран новых назначений вообще не показывал
 * системных уведомлений — только окно внутри приложения. На практике
 * это давало ровно жалобу «уведомления не приходят, окно появляется
 * только после перезапуска»: назначение замечал открытый экран, молча
 * помечал его «виденным», и воркер уже не считал его новым.
 *
 * Класс чистый: показ уведомления и запись «виденного» приходят
 * лямбдами, поэтому правила проверяются обычным JUnit-тестом
 * (`AssignmentAlertTest`) без Android и без сети.
 *
 * @param notify показывает системные уведомления и возвращает те
 *        назначения, для которых уведомление **действительно** ушло
 *        системе (пустой список — нет разрешения `POST_NOTIFICATIONS`
 *        или канал выключен)
 * @param markSeen запоминает набор назначений как «виденный»
 */
class AssignmentAlert(
    private val notify: (List<MySurveyItem>) -> List<MySurveyItem>,
    private val markSeen: (List<MySurveyItem>) -> Unit
) {

    /**
     * Результат обработки одной эмиссии watcher-а.
     *
     * @property shown назначения, о которых пациент узнал из уведомления
     * @property failed назначения, уведомление о которых показать не
     *         удалось: они не помечаются «виденными» и будут показаны
     *         снова, как только появится разрешение
     */
    data class Outcome(
        val shown: List<MySurveyItem> = emptyList(),
        val failed: List<MySurveyItem> = emptyList()
    ) {
        val isNothingToShow: Boolean get() = shown.isEmpty() && failed.isEmpty()
    }

    /**
     * Обработать эмиссию: показать уведомления о новых назначениях и
     * отметить список «виденным».
     *
     * Порядок важен:
     *  1. если показывать нечего — просто фиксируем текущий набор:
     *     «виденное» не должно отставать от списка;
     *  2. показываем уведомления;
     *  3. «виденным» помечаем **только после реального показа**: отказ
     *     канала или отсутствие разрешения не должны съесть назначение
     *     навсегда.
     *
     * @param fresh назначения, которых не было в «виденном»
     * @param all весь список с сервера — он и запоминается
     */
    fun onEmission(
        fresh: List<MySurveyItem>,
        all: List<MySurveyItem>
    ): Outcome {

        val targets = fresh.filter(AssignmentWatch::shouldNotify)

        if (targets.isEmpty()) {

            markSeen(all)

            return Outcome()
        }

        val shown = notify(targets)

        if (shown.isNotEmpty()) {
            markSeen(all)
        }

        val shownKeys = shown.map(AssignmentWatch::key).toSet()

        return Outcome(
            shown = shown,
            failed = targets.filterNot { AssignmentWatch.key(it) in shownKeys }
        )
    }
}
