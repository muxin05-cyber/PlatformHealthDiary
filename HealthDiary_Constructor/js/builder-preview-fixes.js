/* HealthDiary v122 — fixes for complex medical-survey authoring and preview. */
(function () {
  'use strict';

  function currentQuestion() {
    if (typeof questions === 'undefined' || typeof previewState === 'undefined') return null;
    return questions.find(q => String(q.id) === String(previewState.currentId)) || null;
  }

  // All questions are optional in this version. Keep the Next button consistent
  // after every legacy preview renderer, including custom-answer and special types.
  const previousRender = window.renderLivePreview;
  if (typeof previousRender === 'function') {
    window.renderLivePreview = function () {
      const result = previousRender.apply(this, arguments);
      try {
        const q = currentQuestion();
        const next = document.querySelector('#previewContent .live-next');
        if (q && next && !previewState.finished) next.disabled = false;
      } catch (error) {
        console.warn('HealthDiary v122 preview state update failed', error);
      }
      return result;
    };
  }

  // The old previewNext rejected unanswered choice/text questions even though
  // required-question support was removed. Route through the same current resolver,
  // recording an empty answer as a genuine omission rather than a scored value.
  window.previewNext = function () {
    const q = currentQuestion();
    if (!q || typeof previewState === 'undefined') return;

    const answer = previewState.answers ? previewState.answers[q.id] : undefined;
    const emptyArray = Array.isArray(answer) && answer.length === 0;
    const emptyScalar = answer === undefined || answer === null || String(answer).trim() === '';
    if (emptyArray || emptyScalar) {
      if (!previewState.answers) previewState.answers = {};
      delete previewState.answers[q.id];
    }

    const resolver = window.getNextPreviewQuestion || (typeof getNextPreviewQuestion === 'function' ? getNextPreviewQuestion : null);
    let next = null;
    if (resolver) {
      try { next = resolver(q, emptyArray || emptyScalar ? undefined : answer); }
      catch (error) { console.error('Не удалось определить следующий вопрос предпросмотра', error); }
    }

    if (!Array.isArray(previewState.history)) previewState.history = [];
    previewState.history.push(q.id);
    if (next) {
      previewState.currentId = next.id;
      previewState.finished = false;
    } else {
      previewState.finished = true;
    }
    if (typeof window.renderLivePreview === 'function') window.renderLivePreview();
  };

  // Keep the fix available for any legacy code that still calls the lexical name.
  try { previewNext = window.previewNext; } catch (_) { console.warn('[hd] подавленное исключение', _); }
})();
