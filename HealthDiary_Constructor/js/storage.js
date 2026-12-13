/* HealthDiary v120 — isolated local persistence layer. Not suitable for patient data. */
(function () {
  'use strict';
  const DEFAULT_KEY = 'healthdiary_surveys_v3';
  let corruptStorageDetected = false;

  function loadSurveys(key = DEFAULT_KEY) {
    try {
      const raw = localStorage.getItem(key);
      const parsed = JSON.parse(raw || '[]');
      if (!Array.isArray(parsed)) throw new Error('Ожидался массив опросов');
      return parsed.map(survey => ({
        ...survey,
        meta: survey?.meta && typeof survey.meta === 'object' ? survey.meta : {},
        questions: Array.isArray(survey?.questions) ? survey.questions : [],
        sections: Array.isArray(survey?.sections) ? survey.sections : [],
        rules: Array.isArray(survey?.rules) ? survey.rules : []
      }));
    } catch (error) {
      corruptStorageDetected = true;
      console.error('[HealthDiary Storage] Не удалось прочитать опросы; запись заблокирована, чтобы не перезаписать повреждённые данные пустым массивом', error);
      return [];
    }
  }

  function saveSurveys(surveys, key = DEFAULT_KEY) {
    if (corruptStorageDetected) return { ok: false, error: 'corrupt-data' };
    try {
      localStorage.setItem(key, JSON.stringify(Array.isArray(surveys) ? surveys : []));
      return { ok: true };
    } catch (error) {
      console.error('[HealthDiary Storage] Не удалось сохранить опросы', error);
      return { ok: false, error: error?.name || 'storage-error' };
    }
  }

  function saveJson(key, value) {
    try { localStorage.setItem(key, JSON.stringify(value)); return { ok: true }; }
    catch (error) { console.error(`[HealthDiary Storage] Не удалось сохранить ${key}`, error); return { ok: false, error: error?.name || 'storage-error' }; }
  }

  function readJson(key, fallback = null) {
    try { const raw = localStorage.getItem(key); return raw ? JSON.parse(raw) : fallback; }
    catch (error) { console.warn(`[HealthDiary Storage] Не удалось прочитать ${key}`, error); return fallback; }
  }

  window.HDStorageV120 = { version: '121.0.0', loadSurveys, saveSurveys, saveJson, readJson, hasCorruptStorage: () => corruptStorageDetected };
})();
