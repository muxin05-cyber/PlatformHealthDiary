/* HealthDiary v120 — scoring core. UI lives in scoring-ui.js. */
(function () {
  'use strict';

  const finite = value => value !== '' && value !== null && value !== undefined && Number.isFinite(Number(value));
  const num = (value, fallback = 0) => finite(value) ? Number(value) : fallback;
  const isAnswered = value => !(value === undefined || value === null || value === '' || (Array.isArray(value) && value.length === 0));
  const qid = question => String(question?.id ?? '');
  const clamp = (value, a, b) => Math.min(Math.max(value, Math.min(a, b)), Math.max(a, b));

  // Дополнительные функции вычислителя. Реализованы без eval: парсер строит AST,
  // а функция вызывается как обычный JS-колбэк над уже вычисленными аргументами.
  const FUNCTIONS = {
    min: { minArgs: 1, maxArgs: Infinity, apply: values => Math.min(...values) },
    max: { minArgs: 1, maxArgs: Infinity, apply: values => Math.max(...values) },
    abs: { minArgs: 1, maxArgs: 1, apply: ([value]) => Math.abs(value) },
    round: { minArgs: 1, maxArgs: 2, apply: ([value, digits]) => { const factor = 10 ** Math.min(6, Math.max(0, Math.trunc(num(digits, 0)))); return Math.round(value * factor) / factor; } },
    clamp: { minArgs: 3, maxArgs: 3, apply: ([value, low, high]) => clamp(value, low, high) }
  };
  const NAME_PATTERN = /^[A-Za-zА-Яа-яЁё_][A-Za-zА-Яа-яЁё0-9_]*$/;
  const isNameStart = character => /[A-Za-zА-Яа-яЁё_]/.test(character);
  const isNameChar = character => /[A-Za-zА-Яа-яЁё0-9_]/.test(character);

  function tokenizeFormula(formula) {
    const source = String(formula ?? '').trim();
    if (!source) return { ok: false, error: 'Формула не задана' };
    const tokens = [];
    let index = 0;
    while (index < source.length) {
      const rest = source.slice(index);
      const whitespace = rest.match(/^\s+/);
      if (whitespace) { index += whitespace[0].length; continue; }
      const question = rest.match(/^Q(\d+)/i);
      if (question) { tokens.push({ type: 'question', id: question[1] }); index += question[0].length; continue; }
      const numeric = rest.match(/^(?:\d+\.?\d*|\.\d+)(?:e[+-]?\d+)?/i);
      if (numeric) { tokens.push({ type: 'number', value: Number(numeric[0]) }); index += numeric[0].length; continue; }
      if (isNameStart(rest[0])) {
        let length = 1;
        while (length < rest.length && isNameChar(rest[length])) length++;
        const name = rest.slice(0, length);
        index += length;
        // Имя, за которым идёт «(», — вызов функции, иначе это переменная.
        if (/^\s*\(/.test(source.slice(index))) {
          tokens.push({ type: 'function', name });
        } else {
          tokens.push({ type: 'identifier', name });
        }
        continue;
      }
      const character = rest[0];
      if ('+-*/(),'.includes(character)) { tokens.push({ type: character }); index++; continue; }
      return { ok: false, error: `Недопустимый символ «${character}» в формуле` };
    }
    return { ok: true, tokens };
  }

  function parseFormula(formula, scores = {}, options = {}) {
    const tokenized = tokenizeFormula(formula);
    if (!tokenized.ok) return tokenized;
    const tokens = tokenized.tokens;
    const variables = options.variables && typeof options.variables === 'object' ? options.variables : null;
    const references = [...new Set(tokens.filter(token => token.type === 'question').map(token => token.id))];
    const identifiers = [...new Set(tokens.filter(token => token.type === 'identifier').map(token => token.name))];
    const functions = [...new Set(tokens.filter(token => token.type === 'function').map(token => token.name))];
    let cursor = 0;
    function parseExpression() {
      let node = parseTerm();
      while (tokens[cursor]?.type === '+' || tokens[cursor]?.type === '-') {
        const operator = tokens[cursor++].type;
        node = { type: 'binary', operator, left: node, right: parseTerm() };
      }
      return node;
    }
    function parseTerm() {
      let node = parseUnary();
      while (tokens[cursor]?.type === '*' || tokens[cursor]?.type === '/') {
        const operator = tokens[cursor++].type;
        node = { type: 'binary', operator, left: node, right: parseUnary() };
      }
      return node;
    }
    function parseUnary() {
      if (tokens[cursor]?.type === '+' || tokens[cursor]?.type === '-') {
        const operator = tokens[cursor++].type;
        return { type: 'unary', operator, value: parseUnary() };
      }
      return parseAtom();
    }
    function parseAtom() {
      const token = tokens[cursor++];
      if (!token) throw new Error('Неожиданный конец формулы');
      if (token.type === 'number' || token.type === 'question' || token.type === 'identifier') return token;
      if (token.type === 'function') {
        const spec = FUNCTIONS[token.name.toLowerCase()];
        if (!spec) throw new Error(`Неизвестная функция «${token.name}»`);
        if (tokens[cursor]?.type !== '(') throw new Error(`После функции «${token.name}» ожидалась скобка`);
        cursor++;
        const args = [];
        if (tokens[cursor]?.type !== ')') {
          args.push(parseExpression());
          while (tokens[cursor]?.type === ',') { cursor++; args.push(parseExpression()); }
        }
        if (tokens[cursor]?.type !== ')') throw new Error(`Не закрыта скобка вызова «${token.name}»`);
        cursor++;
        if (args.length < spec.minArgs || args.length > spec.maxArgs) throw new Error(`Функция «${token.name}» ожидает другое число аргументов`);
        return { type: 'call', name: token.name.toLowerCase(), args };
      }
      if (token.type === '(') {
        const node = parseExpression();
        if (tokens[cursor]?.type !== ')') throw new Error('Не закрыта скобка');
        cursor++;
        return node;
      }
      throw new Error('Ожидалось число, Q-ID, переменная или скобка');
    }
    let ast;
    try {
      ast = parseExpression();
      if (cursor !== tokens.length) throw new Error('Лишний оператор или скобка');
    } catch (error) {
      return { ok: false, error: error.message || 'Некорректная формула', references, identifiers, functions };
    }
    if (options.validateOnly) return { ok: true, references, identifiers, functions, ast };
    function evaluate(node) {
      if (node.type === 'number') return node.value;
      if (node.type === 'question') {
        if (!Object.prototype.hasOwnProperty.call(scores, node.id)) throw new Error(`Нет значения для Q${node.id}`);
        const value = Number(scores[node.id]);
        if (!Number.isFinite(value)) throw new Error(`Q${node.id} не содержит числовой балл`);
        return value;
      }
      if (node.type === 'identifier') {
        if (!variables || !Object.prototype.hasOwnProperty.call(variables, node.name)) throw new Error(`Неизвестная переменная «${node.name}»`);
        const value = Number(variables[node.name]);
        if (!Number.isFinite(value)) throw new Error(`Переменная «${node.name}» не содержит число`);
        return value;
      }
      if (node.type === 'call') {
        const spec = FUNCTIONS[node.name];
        const values = node.args.map(evaluate);
        const value = spec.apply(values);
        if (!Number.isFinite(value)) throw new Error(`Функция «${node.name}» вернула некорректное число`);
        return value;
      }
      if (node.type === 'unary') return node.operator === '-' ? -evaluate(node.value) : evaluate(node.value);
      const left = evaluate(node.left), right = evaluate(node.right);
      if (node.operator === '/' && right === 0) throw new Error('Деление на ноль');
      const value = node.operator === '+' ? left + right : node.operator === '-' ? left - right : node.operator === '*' ? left * right : left / right;
      if (!Number.isFinite(value)) throw new Error('Формула возвращает некорректное число');
      return value;
    }
    try { return { ok: true, value: evaluate(ast), references, identifiers, functions, ast }; }
    catch (error) { return { ok: false, error: error.message || 'Ошибка формулы', references, identifiers, functions, ast }; }
  }

  function getOptionScore(question, answer) {
    const options = Array.isArray(question.options) ? question.options : [];
    const weights = Array.isArray(question.optionWeights) ? question.optionWeights : [];
    const reverse = Array.isArray(question.optionReverse) ? question.optionReverse : [];
    const answers = Array.isArray(answer) ? answer : [answer];
    let value = 0, matched = 0, invalidWeight = false;
    for (const selected of answers) {
      let index = options.findIndex(option => String(option) === String(selected));
      if (question.type === 'yesno' && index < 0) {
        const normalized = String(selected).toLocaleLowerCase();
        index = normalized === 'да' || normalized === 'yes' ? 0 : normalized === 'нет' || normalized === 'no' ? 1 : -1;
      }
      if (index < 0) continue;
      if (weights[index] === undefined || weights[index] === null || weights[index] === '' || !Number.isFinite(Number(weights[index]))) { invalidWeight = true; continue; }
      let optionScore = Number(weights[index]);
      if (reverse[index]) {
        const validWeights = weights.map(Number).filter(Number.isFinite);
        if (validWeights.length) optionScore = Math.min(...validWeights) + Math.max(...validWeights) - optionScore;
      }
      value += optionScore;
      matched++;
    }
    const configuredWeights = weights.slice(0, question.type === 'yesno' ? 2 : options.length);
    const allZero = configuredWeights.length > 0 && configuredWeights.every(item => item !== '' && item !== null && item !== undefined && Number.isFinite(Number(item)) && Number(item) === 0);
    return { value, matched, selectedCount: answers.length, invalidWeight, allZero };
  }

  function scoreQuestion(question, answer) {
    const weight = num(question.scoreWeight, 1);
    if (!isAnswered(answer)) return { answered: false, raw: null, weighted: null, questionWeight: weight, reason: 'Пропуск' };
    if (question.scoringEnabled === false) return { answered: true, raw: null, weighted: null, questionWeight: weight, excluded: true, reason: 'Исключён из подсчёта' };
    let raw;
    if (['single', 'multiple', 'yesno'].includes(question.type)) {
      const result = getOptionScore(question, answer);
      if (result.invalidWeight) return { answered: true, raw: null, weighted: null, questionWeight: weight, reason: 'Для выбранного варианта не задан корректный вес балла' };
      if (result.allZero) return { answered: true, raw: null, weighted: null, questionWeight: weight, reason: 'Все веса вариантов равны нулю; настройте баллы перед расчётом' };
      if (!result.matched || result.matched !== result.selectedCount) return { answered: true, raw: null, weighted: null, questionWeight: weight, reason: 'Для одного или нескольких выбранных вариантов не найден балл' };
      raw = result.value;
    } else if (['scale', 'number', 'likert'].includes(question.type)) {
      raw = Number(answer);
      if (!Number.isFinite(raw)) return { answered: true, raw: null, weighted: null, questionWeight: weight, reason: 'Ответ не является числом' };
      // Для числового вопроса границы проверяются только если они реально заданы:
      // пустые строки из конструктора не должны превращаться в диапазон 0–10.
      const isNumber = question.type === 'number';
      const minRaw = question.type === 'scale' ? question.scaleMin : question.type === 'likert' ? question.likertMin : question.numberMin;
      const maxRaw = question.type === 'scale' ? question.scaleMax : question.type === 'likert' ? question.likertMax : question.numberMax;
      const minGiven = minRaw !== '' && minRaw !== null && minRaw !== undefined && Number.isFinite(Number(minRaw));
      const maxGiven = maxRaw !== '' && maxRaw !== null && maxRaw !== undefined && Number.isFinite(Number(maxRaw));
      let low;
      let high;
      if (!isNumber) {
        low = Math.min(minGiven ? Number(minRaw) : 0, maxGiven ? Number(maxRaw) : (question.type === 'likert' ? 5 : 10));
        high = Math.max(minGiven ? Number(minRaw) : 0, maxGiven ? Number(maxRaw) : (question.type === 'likert' ? 5 : 10));
      } else if (minGiven && maxGiven) {
        low = Math.min(Number(minRaw), Number(maxRaw));
        high = Math.max(Number(minRaw), Number(maxRaw));
      } else {
        low = minGiven ? Number(minRaw) : null;
        high = maxGiven ? Number(maxRaw) : null;
      }
      if ((low !== null && raw < low) || (high !== null && raw > high)) {
        return { answered: true, raw: null, weighted: null, questionWeight: weight, reason: `Ответ должен быть в диапазоне ${low === null ? '−∞' : low}–${high === null ? '∞' : high}` };
      }
      if (question.reverseScore) {
        if (!isNumber) {
          raw = low + high - raw;
        } else if (minGiven && maxGiven) {
          raw = low + high - raw;
        }
      }
    } else {
      return { answered: true, raw: null, weighted: null, questionWeight: weight, excluded: true, reason: 'Тип вопроса не поддерживает автоматический подсчёт' };
    }
    return { answered: true, raw, weighted: raw * weight, questionWeight: weight, reason: '' };
  }

  // Веса выбора: 'zero' — все варианты настроены, но дают 0 баллов (вопрос не участвует),
  // 'unknown' — веса заданы не полностью, пусть расчёт сообщит об ошибке точнее.
  function optionWeightsStatus(question) {
    if (!['single', 'multiple', 'yesno'].includes(question.type)) return 'ok';
    const expected = question.type === 'yesno' ? 2 : (Array.isArray(question.options) ? question.options.length : 0);
    if (!expected) return 'unknown';
    const weights = Array.isArray(question.optionWeights) ? question.optionWeights.slice(0, expected) : [];
    const allPresent = weights.length === expected && weights.every(item => item !== '' && item !== null && item !== undefined && Number.isFinite(Number(item)));
    if (!allPresent) return 'unknown';
    return weights.some(item => Number(item) !== 0) ? 'ok' : 'zero';
  }

  function normalize(value, config) {
    const settings = config || {};
    if (!settings.enabled) return { value, applied: false };
    const rawMin = Number(settings.rawMin), rawMax = Number(settings.rawMax);
    const targetMin = Number(settings.targetMin), targetMax = Number(settings.targetMax);
    if (![rawMin, rawMax, targetMin, targetMax].every(Number.isFinite) || rawMin === rawMax) {
      return { value: null, applied: false, error: 'Неверно задан диапазон нормировки' };
    }
    const transformed = targetMin + (value - rawMin) * (targetMax - targetMin) / (rawMax - rawMin);
    return { value: clamp(transformed, targetMin, targetMax), applied: true };
  }

  function findCutoff(value, cutoffs) {
    if (!Number.isFinite(Number(value))) return null;
    for (const cutoff of (cutoffs || [])) {
      const min = cutoff.min === '' || cutoff.min === null || cutoff.min === undefined ? -Infinity : Number(cutoff.min);
      const max = cutoff.max === '' || cutoff.max === null || cutoff.max === undefined ? Infinity : Number(cutoff.max);
      if (value >= min && value <= max) return cutoff;
    }
    return null;
  }

  function calculate(config = {}) {
    const questions = Array.isArray(config.questions) ? config.questions : [];
    const answers = config.answers || {};
    const scoring = config.scoring || {};
    const mode = scoring.formulaMode || 'sum';
    const policy = scoring.missingPolicy || 'ignore';
    // Выключенный подсчёт означает именно отсутствие результата, а не отсутствие проверок.
    if (scoring.enabled === false) {
      return {
        ok: true, disabled: true, error: '', questions: {}, total: null, normalized: null,
        subscales: [], cutoff: null, complete: false, answeredCount: 0, questionCount: 0,
        missingCount: 0, invalidCount: 0, missingPolicy: policy, normalizationApplied: false,
        noAnswers: true, interpretationSuppressed: false, resultReady: false
      };
    }
    const applicableIds = Array.isArray(config.applicableQuestionIds) ? new Set(config.applicableQuestionIds.map(String)) : new Set(questions.map(qid));
    const applicableQuestions = questions.filter(question => applicableIds.has(qid(question)) && question.scoringEnabled !== false && ['single','multiple','yesno','scale','number','likert'].includes(question.type) && optionWeightsStatus(question) !== 'zero');
    const details = {};
    let rawSum = 0, weightedSum = 0, answeredCount = 0, invalidCount = 0;
    const invalidDetails = [];
    applicableQuestions.forEach(question => {
      const id = qid(question), result = scoreQuestion(question, answers[id]);
      details[id] = { id, question: question.text || `Вопрос ${id}`, applicable: true, ...result };
      if (result.answered && result.raw !== null && Number.isFinite(result.raw)) {
        rawSum += result.raw;
        weightedSum += result.weighted;
        answeredCount++;
      } else if (result.answered && !result.excluded) { invalidCount++; invalidDetails.push(`Q${id}: ${result.reason || 'неверный ответ'}`); }
    });
    // Keep excluded/non-scoring questions in details for transparent preview, but do not count them as missing scoring items.
    questions.filter(question => !applicableIds.has(qid(question)) || question.scoringEnabled === false || !['single','multiple','yesno','scale','number','likert'].includes(question.type) || optionWeightsStatus(question) === 'zero').forEach(question => {
      const id = qid(question);
      if (!details[id]) {
        const reason = optionWeightsStatus(question) === 'zero' ? 'Все веса вариантов равны нулю — вопрос не участвует' : 'Не участвует в подсчёте';
        details[id] = { id, question: question.text || `Вопрос ${id}`, applicable: false, answered: isAnswered(answers[id]), raw: null, weighted: null, excluded: true, reason };
      }
    });
    if (!applicableQuestions.length) return { ok: false, error: 'В опросе нет вопросов с настроенным подсчётом баллов.', questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete: false, answeredCount: 0, questionCount: 0, missingCount: 0, missingPolicy: policy, resultReady: false };
    const missingCount = Math.max(0, applicableQuestions.length - answeredCount - invalidCount);
    const complete = missingCount === 0 && invalidCount === 0;
    let total;
    let calculatedVariables = {};
    if (mode === 'mean') {
      const denominator = policy === 'zero' ? applicableQuestions.length : answeredCount;
      total = denominator ? (policy === 'zero' ? rawSum : rawSum) / denominator : null;
    } else if (mode === 'weighted') {
      total = weightedSum + (policy === 'zero' ? 0 : 0);
    } else if (mode === 'weightedMean') {
      const numerator = weightedSum;
      const denominator = applicableQuestions.reduce((sum, question) => {
        if (policy !== 'zero' && !isAnswered(answers[qid(question)])) return sum;
        return sum + Math.abs(num(question.scoreWeight, 1));
      }, 0);
      total = denominator ? numerator / denominator : null;
    } else if (mode === 'custom') {
      const parsed = parseFormula(scoring.formula, {}, { validateOnly: true });
      if (!parsed.ok) return { ok: false, error: parsed.error, questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount };
      // With the ignore policy, do not silently turn an unanswered applicable Q-reference into zero. Zero is a distinct scoring policy. Questions skipped by branching are non-applicable and may contribute zero to a custom expression.
      if (policy === 'ignore') {
        const missingReferences = (parsed.references || []).filter(id => details[id]?.applicable && !details[id]?.answered);
        if (missingReferences.length) return { ok: false, error: `Нельзя рассчитать пользовательскую формулу: нет ответа на ${missingReferences.map(id => `Q${id}`).join(', ')}. Выберите политику «Считать как 0» либо обеспечьте ответы на эти вопросы.`, questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount, missingPolicy: policy, resultReady: false };
      }
      const scores = {};
      Object.keys(details).forEach(id => { scores[id] = details[id].weighted == null ? 0 : details[id].weighted; });
      // Промежуточные вычисления: переменные считаются по порядку объявления, поэтому
      // одна переменная может ссылаться на предыдущие. Ссылка вперёд или на себя — ошибка.
      const variableValues = {};
      for (const variable of (scoring.variables || [])) {
        const name = String(variable?.name ?? '').trim();
        if (!name) return { ok: false, error: 'В промежуточных вычислениях есть переменная без имени.', questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount };
        const expression = parseFormula(variable.formula, scores, { variables: variableValues });
        if (!expression.ok) return { ok: false, error: `Переменная «${name}»: ${expression.error}`, questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount };
        if (policy === 'ignore') {
          const missingInVariable = (expression.references || []).filter(id => details[id]?.applicable && !details[id]?.answered);
          if (missingInVariable.length) return { ok: false, error: `Переменная «${name}»: нет ответа на ${missingInVariable.map(id => `Q${id}`).join(', ')}. Выберите политику «Считать как 0» либо заполните эти вопросы.`, questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount };
        }
        variableValues[name] = expression.value;
      }
      const formula = parseFormula(scoring.formula, scores, { variables: variableValues });
      if (!formula.ok) return { ok: false, error: formula.error, questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount };
      total = formula.value;
      calculatedVariables = variableValues;
    } else {
      // Plain sum means sum of item scores; question coefficients only apply in weighted mode.
      total = rawSum;
    }
    if (policy === 'zero' && ['sum','weighted'].includes(mode)) {
      // Missing items contribute zero, so the numerator already has the correct value.
    }
    if (invalidCount > 0) return { ok: false, error: `Не удалось оценить ответы: ${invalidDetails.join('; ')}.`, questions: details, total: null, normalized: null, subscales: [], cutoff: null, complete: false, answeredCount, questionCount: applicableQuestions.length, missingCount, invalidCount, missingPolicy: policy };
    const interpretationSuppressed = policy === 'requireAll' && !complete;
    if (interpretationSuppressed) total = null;
    const subscales = [];
    for (const scale of (scoring.scales || [])) {
      const ids = (scale.questionIds || []).map(String);
      const members = ids.map(id => details[id]).filter(item => item && item.applicable);
      const valid = members.filter(item => item.answered && item.raw !== null && Number.isFinite(item.raw));
      const scaleMode = scale.formulaMode || scale.calculationMode || 'sum';
      let raw;
      if (scaleMode === 'mean') raw = valid.length ? valid.reduce((sum, item) => sum + item.raw, 0) / (policy === 'zero' ? Math.max(members.length, 1) : valid.length) : (policy === 'zero' && members.length ? 0 : null);
      else if (scaleMode === 'weighted') {
        const denominator = valid.reduce((sum, item) => sum + Math.abs(item.questionWeight), 0);
        raw = denominator ? valid.reduce((sum, item) => sum + item.weighted, 0) / denominator : (policy === 'zero' && members.length ? 0 : null);
      } else raw = valid.reduce((sum, item) => sum + item.raw, 0);
      const normalization = raw === null ? { value: null, applied: false } : normalize(raw, scale.normalization);
      if (normalization.error) return { ok: false, error: `Субшкала «${scale.name || 'Без названия'}»: ${normalization.error}`, questions: details, total: null, normalized: null, subscales, cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount };
      const scaleComplete = valid.length === members.length;
      subscales.push({ id: scale.id, name: scale.name || 'Субшкала', raw, score: raw === null ? null : raw * num(scale.weight, 1), normalized: normalization.value, answered: valid.length, total: members.length, complete: scaleComplete, cutoff: interpretationSuppressed || valid.length === 0 || (!scaleComplete && policy === 'requireAll') ? null : findCutoff(normalization.value, scale.cutoffs) });
    }
    const normalized = total === null ? { value: null, applied: false } : normalize(total, scoring.normalization);
    if (normalized.error) return { ok: false, error: normalized.error, questions: details, total, normalized: null, subscales, cutoff: null, complete, answeredCount, questionCount: applicableQuestions.length, missingCount };
    return {
      ok: true, error: '', questions: details, total, normalized: normalized.value, subscales, variables: calculatedVariables,
      cutoff: interpretationSuppressed || answeredCount === 0 ? null : findCutoff(normalized.value, scoring.cutoffs), complete,
      answeredCount, questionCount: applicableQuestions.length, missingCount, invalidCount,
      missingPolicy: policy, normalizationApplied: normalized.applied, noAnswers: answeredCount === 0,
      interpretationSuppressed, resultReady: total !== null && answeredCount > 0 && !(policy === 'requireAll' && !complete)
    };
  }

  // Контрольные примеры: ответы задаются как { "<id вопроса>": значение }, ожидаемый
  // итог сравнивается с total. Это проверка настройки, а не клиническая валидация.
  function runTestCases(config = {}) {
    const questions = Array.isArray(config.questions) ? config.questions : [];
    const scoring = config.scoring || {};
    const cases = Array.isArray(scoring.testCases) ? scoring.testCases : [];
    const results = cases.map((testCase, index) => {
      const name = String(testCase?.name ?? '').trim() || `Пример ${index + 1}`;
      const expected = Number(testCase?.expected);
      const hasExpected = testCase?.expected !== '' && testCase?.expected !== null && testCase?.expected !== undefined && Number.isFinite(expected);
      if (!hasExpected) return { name, ok: false, expected: null, actual: null, detail: 'Не задан ожидаемый результат' };
      const answers = testCase?.answers && typeof testCase.answers === 'object' && !Array.isArray(testCase.answers) ? testCase.answers : {};
      const result = calculate({ questions, answers, scoring });
      if (!result.ok) return { name, ok: false, expected, actual: result.total, detail: result.error || 'Расчёт не выполнен' };
      if (result.total === null || result.total === undefined) return { name, ok: false, expected, actual: null, detail: 'Итог не рассчитан: проверьте полноту ответов и политику пропусков' };
      const tolerance = finite(testCase.tolerance) ? Math.abs(Number(testCase.tolerance)) : 1e-6;
      const ok = Math.abs(Number(result.total) - expected) <= tolerance;
      return { name, ok, expected, actual: result.total, tolerance, detail: ok ? 'Совпадает' : `Получено ${Number(result.total).toFixed(4)}, ожидалось ${Number(expected).toFixed(4)}` };
    });
    return { ok: results.every(item => item.ok), passed: results.filter(item => item.ok).length, total: results.length, cases: results };
  }

  function validate(config = {}) {
    const questions = Array.isArray(config.questions) ? config.questions : [];
    const scoring = config.scoring || {};
    const issues = [];
    const add = (level, code, message) => issues.push({ level, code, message });
    if (scoring.enabled !== false && !questions.length) add('error', 'no-questions', 'В опросе нет вопросов для подсчёта.');
    if (scoring.enabled !== false && questions.length && !questions.some(question => question.scoringEnabled !== false && ['single','multiple','yesno','scale','number','likert'].includes(question.type) && optionWeightsStatus(question) !== 'zero')) add('error', 'no-scoreable-questions', 'Подсчёт включён, но нет ни одного вопроса с настроенным автоматическим оцениванием. Отключите подсчёт или добавьте оцениваемые вопросы.');
    if (scoring.formulaMode && !['sum','mean','weighted','weightedMean','custom'].includes(scoring.formulaMode)) add('error', 'unknown-formula-mode', `Неизвестный режим подсчёта: ${scoring.formulaMode}.`);
    const ids = new Set();
    questions.forEach(question => {
      const id = qid(question);
      if (!id) add('error', 'missing-id', 'У вопроса отсутствует ID.');
      if (ids.has(id)) add('error', 'duplicate-id', `ID вопроса ${id} повторяется.`);
      ids.add(id);
      if (question.scoreWeight !== undefined && !finite(question.scoreWeight)) add('error', 'bad-question-weight', `У вопроса Q${id} некорректный коэффициент.`);
      if (finite(question.scoreWeight) && Number(question.scoreWeight) < 0) add('error', 'negative-question-weight', `У вопроса Q${id} коэффициент не может быть отрицательным.`);
      if (question.scoringEnabled === true && !['single','multiple','yesno','scale','number','likert'].includes(question.type)) add('error', 'unsupported-scoring-type', `Тип вопроса Q${id} нельзя автоматически оценивать. Исключите его из подсчёта или задайте отдельный сценарий оценивания.`);
      if (['single','multiple','yesno'].includes(question.type) && question.scoringEnabled !== false) {
        const weights = Array.isArray(question.optionWeights) ? question.optionWeights : [];
        const expectedWeights = question.type === 'yesno' ? 2 : (Array.isArray(question.options) ? question.options.length : 0);
        if (weights.some(value => value !== '' && value !== undefined && !Number.isFinite(Number(value)))) add('error', 'bad-option-weight', `У вопроса Q${id} есть некорректный вес варианта.`);
        if (weights.some(value => value !== '' && value !== undefined && Number.isFinite(Number(value)) && Number(value) < 0)) add('error', 'negative-option-weight', `У вопроса Q${id} вес варианта не может быть отрицательным.`);
        if (expectedWeights && (weights.length < expectedWeights || weights.slice(0, expectedWeights).some(value => value === '' || value === undefined || value === null))) add('error', 'missing-option-weights', `У вопроса Q${id} не для всех вариантов заданы веса баллов.`);
        if (expectedWeights && weights.slice(0, expectedWeights).every(value => value !== '' && value !== undefined && value !== null && Number.isFinite(Number(value)) && Number(value) === 0)) add('warning', 'zero-option-weights', `У вопроса Q${id} все веса вариантов равны нулю: вопрос не участвует в подсчёте. Задайте баллы, если он должен влиять на результат.`);
      }
      if (question.type === 'scale' && finite(question.scaleMin) && finite(question.scaleMax) && Number(question.scaleMin) > Number(question.scaleMax)) add('error', 'bad-scale-range', `У вопроса Q${id} минимальное значение больше максимального.`);
      if (question.type === 'likert' && finite(question.likertMin) && finite(question.likertMax) && Number(question.likertMin) > Number(question.likertMax)) add('error', 'bad-likert-range', `У вопроса Q${id} минимум шкалы Лайкерта больше максимума.`);
      if (question.type === 'number' && finite(question.numberMin) && finite(question.numberMax) && Number(question.numberMin) > Number(question.numberMax)) add('error', 'bad-number-range', `У вопроса Q${id} минимальное число больше максимального.`);
      if (['single','multiple'].includes(question.type) && (!Array.isArray(question.options) || question.options.length < 2)) add('error', 'insufficient-options', `У вопроса Q${id} должно быть не менее двух вариантов ответа.`);
    });
    if (scoring.formulaMode === 'custom') {
      const parsed = parseFormula(scoring.formula, {}, { validateOnly: true });
      if (!parsed.ok) add('error', 'bad-formula', `Формула: ${parsed.error}.`);
      (parsed.references || []).forEach(id => { if (!ids.has(id)) add('error', 'unknown-question-in-formula', `Формула ссылается на отсутствующий вопрос Q${id}.`); });
      const declaredForFormula = new Set((scoring.variables || []).map(variable => String(variable?.name ?? '').trim()).filter(Boolean));
      (parsed.identifiers || []).forEach(name => { if (!declaredForFormula.has(name)) add('error', 'unknown-variable-in-formula', `Формула ссылается на неизвестную переменную «${name}». Опишите её в промежуточных вычислениях.`); });
    }
    const checkNormalization = (settings, label) => {
      if (settings?.enabled) {
        if (!finite(settings.rawMin) || !finite(settings.rawMax) || Number(settings.rawMin) === Number(settings.rawMax)) add('error', 'bad-normalization', `${label}: исходный диапазон задан некорректно.`);
        if (!finite(settings.targetMin) || !finite(settings.targetMax)) add('error', 'bad-normalization-target', `${label}: целевой диапазон задан некорректно.`);
      }
    };
    checkNormalization(scoring.normalization, 'Итоговая нормировка');
    (scoring.scales || []).forEach(scale => {
      if (!(scale.questionIds || []).length) add('warning', 'empty-subscale', `Субшкала «${scale.name || 'Без названия'}» не содержит вопросов.`);
      (scale.questionIds || []).forEach(id => { if (!ids.has(String(id))) add('error', 'unknown-subscale-question', `Субшкала «${scale.name || 'Без названия'}» ссылается на отсутствующий вопрос ${id}.`); });
      checkNormalization(scale.normalization, `Субшкала «${scale.name || 'Без названия'}»`);
    });
    (scoring.cutoffs || []).forEach((cutoff, index) => {
      if (cutoff.min !== '' && cutoff.min !== null && cutoff.min !== undefined && !finite(cutoff.min)) add('error', 'bad-cutoff-min', `Порог ${index + 1}: нижняя граница некорректна.`);
      if (cutoff.max !== '' && cutoff.max !== null && cutoff.max !== undefined && !finite(cutoff.max)) add('error', 'bad-cutoff-max', `Порог ${index + 1}: верхняя граница некорректна.`);
      if (finite(cutoff.min) && finite(cutoff.max) && Number(cutoff.min) > Number(cutoff.max)) add('error', 'cutoff-order', `Порог ${index + 1}: минимум больше максимума.`);
    });
    const ranges = (scoring.cutoffs || []).map((cutoff, index) => ({ index, min: cutoff.min === '' || cutoff.min == null ? -Infinity : Number(cutoff.min), max: cutoff.max === '' || cutoff.max == null ? Infinity : Number(cutoff.max) })).filter(range => range.min <= range.max).sort((a, b) => a.min - b.min);
    for (let left = 0; left < ranges.length; left++) {
      for (let right = left + 1; right < ranges.length; right++) {
        if (ranges[right].min > ranges[left].max) break;
        add('error', 'overlapping-cutoffs', `Диапазоны порогов ${ranges[left].index + 1} и ${ranges[right].index + 1} пересекаются. Разведите диапазоны, чтобы интерпретация была однозначной.`);
      }
    }
    // Промежуточные вычисления. Переменная видит только объявленные выше имена,
    // поэтому ссылка вперёд или на саму себя — ошибка, а не циклический расчёт.
    const declaredVariables = new Set();
    const variableList = Array.isArray(scoring.variables) ? scoring.variables : [];
    variableList.forEach((variable, index) => {
      const name = String(variable?.name ?? '').trim();
      const label = name || `переменная ${index + 1}`;
      if (!name) {
        add('error', 'variable-no-name', `Промежуточное вычисление ${index + 1}: не задано имя переменной.`);
      } else if (!NAME_PATTERN.test(name)) {
        add('error', 'variable-bad-name', `Переменная «${name}»: имя должно начинаться с буквы и содержать только буквы, цифры и «_».`);
      } else if (FUNCTIONS[name.toLowerCase()]) {
        add('error', 'variable-reserved', `Переменная «${name}» использует имя встроенной функции. Выберите другое имя.`);
      } else if (declaredVariables.has(name)) {
        add('error', 'variable-duplicate', `Переменная «${name}» объявлена повторно.`);
      }
      const parsed = parseFormula(variable?.formula, {}, { validateOnly: true });
      if (!parsed.ok) {
        add('error', 'variable-bad-formula', `Переменная «${label}»: ${parsed.error}.`);
      } else {
        (parsed.references || []).forEach(id => { if (!ids.has(id)) add('error', 'variable-unknown-question', `Переменная «${label}» ссылается на отсутствующий вопрос Q${id}.`); });
        (parsed.identifiers || []).forEach(reference => { if (!declaredVariables.has(reference)) add('error', 'variable-unknown-name', `Переменная «${label}» ссылается на неизвестную переменную «${reference}». Переменные считаются по порядку объявления.`); });
      }
      if (name) declaredVariables.add(name);
    });

    // Контрольные примеры: структура проверяется всегда, сверка итогов — только
    // когда в самой конфигурации ещё нет ошибок, иначе отчёт станет шумным.
    const testCases = Array.isArray(scoring.testCases) ? scoring.testCases : [];
    testCases.forEach((testCase, index) => {
      const name = String(testCase?.name ?? '').trim() || `Пример ${index + 1}`;
      const expectedGiven = testCase?.expected !== '' && testCase?.expected !== null && testCase?.expected !== undefined && finite(testCase.expected);
      if (!expectedGiven) add('error', 'example-no-expected', `Контрольный пример «${name}»: не задан ожидаемый результат.`);
      if (!testCase?.answers || typeof testCase.answers !== 'object' || Array.isArray(testCase.answers)) {
        add('error', 'example-no-answers', `Контрольный пример «${name}»: не заданы ответы.`);
      } else {
        Object.keys(testCase.answers).forEach(id => { if (!ids.has(String(id))) add('error', 'example-unknown-question', `Контрольный пример «${name}»: ответ для отсутствующего вопроса Q${id}.`); });
      }
      if (finite(testCase?.tolerance) && Number(testCase.tolerance) < 0) add('error', 'example-negative-tolerance', `Контрольный пример «${name}»: допуск не может быть отрицательным.`);
    });
    if (testCases.length && scoring.enabled !== false && !issues.some(issue => issue.level === 'error')) {
      runTestCases({ questions, scoring }).cases.forEach(item => {
        if (!item.ok) add('error', 'example-failed', `Контрольный пример «${item.name}» не совпал: ${item.detail}.`);
      });
    }

    // Профиль инструмента: тип задаёт дополнительные требования к модели.
    const instrument = config.instrument && typeof config.instrument === 'object' ? config.instrument : {};
    const instrumentType = String(instrument.type ?? '');
    if (instrumentType && !['questionnaire', 'calculator', 'diary', 'clinical'].includes(instrumentType)) {
      add('error', 'unknown-instrument-type', `Неизвестный тип инструмента: ${instrument.type}.`);
    }
    const numericTypes = ['number', 'scale', 'likert'];
    questions.forEach(question => {
      if (question.dataSource != null && question.dataSource !== '' && !['patient', 'clinician', 'lab'].includes(question.dataSource)) {
        add('error', 'unknown-data-source', `У вопроса Q${qid(question)} неизвестный источник данных: ${question.dataSource}.`);
      }
    });
    if (instrumentType === 'diary') {
      const diary = instrument.diary && typeof instrument.diary === 'object' ? instrument.diary : {};
      const fields = Array.isArray(diary.fields) ? diary.fields : [];
      if (!fields.length) add('warning', 'diary-no-fields', 'Дневник не содержит показателей: выберите числовые вопросы для повторного ввода.');
      const seenFields = new Set();
      fields.forEach((field, index) => {
        const questionId = String(field?.questionId ?? '');
        const question = questions.find(item => qid(item) === questionId);
        if (!question) {
          add('error', 'diary-unknown-question', `Показатель дневника ${index + 1} ссылается на отсутствующий вопрос ${questionId ? `Q${questionId}` : '—'}.`);
          return;
        }
        if (!numericTypes.includes(question.type)) add('error', 'diary-non-numeric', `Показатель дневника Q${questionId} должен быть числовым: подойдут типы «Число», «Шкала» или «Лайкерт».`);
        if (seenFields.has(questionId)) add('error', 'diary-duplicate-field', `Вопрос Q${questionId} добавлен в дневник повторно.`);
        seenFields.add(questionId);
        if (finite(field?.targetMin) && finite(field?.targetMax) && Number(field.targetMin) > Number(field.targetMax)) {
          add('error', 'diary-bad-target', `Показатель Q${questionId}: нижняя граница цели больше верхней.`);
        }
      });
      if (diary.frequency && !['daily', 'weekly', 'custom'].includes(diary.frequency)) add('error', 'diary-bad-frequency', `Неизвестная частота дневника: ${diary.frequency}.`);
      if (finite(diary.timesPerDay) && Number(diary.timesPerDay) < 1) add('error', 'diary-bad-times', 'Число измерений в день должно быть не меньше 1.');
      if (finite(diary.periodDays) && Number(diary.periodDays) < 1) add('error', 'diary-bad-period', 'Период наблюдения должен быть не меньше 1 дня.');
    }
    if (instrumentType === 'clinical') {
      const clinical = instrument.clinical && typeof instrument.clinical === 'object' ? instrument.clinical : {};
      if (!String(clinical.algorithmVersion ?? '').trim()) add('warning', 'clinical-no-version', 'Для врачебной интерпретации не указана версия алгоритма.');
      if (!String(clinical.algorithmSource ?? '').trim()) add('warning', 'clinical-no-source', 'Не указан источник версии алгоритма.');
      const clinicianQuestions = questions.filter(question => ['clinician', 'lab'].includes(question.dataSource));
      if (!clinicianQuestions.length) add('warning', 'clinical-no-clinician-fields', 'Нет полей с источником «врач» или «лаборатория»: все данные будут пациентскими.');
    }
    if (instrumentType === 'calculator') {
      if (scoring.formulaMode !== 'custom') add('info', 'calculator-without-formula', 'Для вычислителя выберите режим «Своя формула» и опишите расчёт.');
      if (!variableList.length) add('info', 'calculator-no-variables', 'Промежуточные вычисления не заданы. Для многошаговых формул добавьте переменные.');
      if (!testCases.length) add('warning', 'calculator-no-examples', 'Контрольные примеры не заданы: итог нельзя сверить с эталоном.');
    }

    const methodology = config.methodology || {};
    if (methodology.code && methodology.rightsStatus !== 'permitted' && methodology.rightsStatus !== 'public-domain') add('warning', 'rights-unchecked', 'Для выбранной методики права на использование не подтверждены.');
    if (methodology.code && !methodology.source) add('warning', 'missing-source', 'Для медицинской методики не указан источник или руководство.');
    if (methodology.expectedItems && questions.length !== Number(methodology.expectedItems)) add('warning', 'item-count', `В опросе ${questions.length} вопросов; в профиле методики указано ${methodology.expectedItems}. Проверьте версию и состав.`);
    if (!scoring.missingPolicy) add('info', 'missing-policy-default', 'Не задана политика пропусков; применяется режим по умолчанию.');
    else if (!['ignore','zero','requireAll'].includes(scoring.missingPolicy)) add('error', 'unknown-missing-policy', `Неизвестная политика пропусков: ${scoring.missingPolicy}. Выберите ignore, zero или requireAll.`);
    return { ok: !issues.some(issue => issue.level === 'error'), issues, summary: { errors: issues.filter(issue => issue.level === 'error').length, warnings: issues.filter(issue => issue.level === 'warning').length, info: issues.filter(issue => issue.level === 'info').length } };
  }

  function runTests() {
    const cases = [];
    const test = (name, fn) => { try { const result = fn(); cases.push({ name, pass: result === true, detail: result === true ? 'OK' : String(result) }); } catch (error) { cases.push({ name, pass: false, detail: error.message || String(error) }); } };
    const equal = (actual, expected) => Math.abs(Number(actual) - expected) < 1e-8;
    const q = (id, value, extra = {}) => ({ id, type: 'scale', scaleMin: 0, scaleMax: 10, ...extra });
    test('Простая сумма не применяет коэффициенты', () => { const result = calculate({ questions: [q(1, 2, { scoreWeight: 2 }), q(2, 4, { scoreWeight: 3 })], answers: { 1: 2, 2: 4 }, scoring: { formulaMode: 'sum' } }); return result.ok && equal(result.total, 6) || 'ожидалось 2 + 4 = 6'; });
    test('Взвешенная сумма применяет коэффициенты', () => { const result = calculate({ questions: [q(1, 2, { scoreWeight: 2 }), q(2, 4, { scoreWeight: 3 })], answers: { 1: 2, 2: 4 }, scoring: { formulaMode: 'weighted' } }); return result.ok && equal(result.total, 16) || 'ожидалось 2×2 + 4×3 = 16'; });
    test('Обратное кодирование числовой шкалы', () => { const result = calculate({ questions: [q(1, 2, { reverseScore: true })], answers: { 1: 2 }, scoring: { formulaMode: 'sum' } }); return result.ok && equal(result.total, 8) || 'ожидалось 8'; });
    test('Свободный текст не влияет на результат', () => { const result = calculate({ questions: [{ id: 1, type: 'text', text: 'Комментарий' }], answers: { 1: '123' }, scoring: { formulaMode: 'sum' } }); return !result.ok && result.total === null && result.questionCount === 0 && /нет вопросов/.test(result.error) || 'текст ошибочно включён в баллы'; });
    test('Среднее игнорирует пропущенные пункты', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 4 }, scoring: { formulaMode: 'mean', missingPolicy: 'ignore' } }); return result.ok && equal(result.total, 4) && !result.complete || 'ожидалось среднее 4 и неполный статус'; });
    test('Требование всех ответов не выдаёт готовый итог', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 4 }, scoring: { formulaMode: 'sum', missingPolicy: 'requireAll', cutoffs: [{ min: 0, max: 100, label: 'Level' }] } }); return result.ok && result.total === null && result.normalized === null && result.cutoff === null && result.interpretationSuppressed || 'неполный результат не заблокирован'; });
    test('Пустая анкета не получает интерпретацию нулевого балла', () => { const result = calculate({ questions: [q(1)], answers: {}, scoring: { formulaMode: 'sum', missingPolicy: 'ignore', cutoffs: [{ min: 0, max: 10, label: 'Level' }] } }); return result.ok && result.resultReady === false && result.cutoff === null || 'пустая анкета получила интерпретацию'; });
    test('Ветвление позволяет не учитывать непройденный вопрос', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 3 }, applicableQuestionIds: [1], scoring: { formulaMode: 'sum', missingPolicy: 'requireAll' } }); return result.ok && result.complete && equal(result.total, 3) || 'неприменимый вопрос посчитан пропуском'; });
    test('Числовой ответ за пределами шкалы отклоняется', () => { const result = calculate({ questions: [q(1)], answers: { 1: 12 }, scoring: { formulaMode: 'sum' } }); return !result.ok && /диапазоне/.test(result.error) || 'ответ вне диапазона принят'; });
    test('Формула проверяется без фиктивного деления на ноль', () => { const result = validate({ questions: [q(1), q(2)], scoring: { formulaMode: 'custom', formula: 'Q1 / (Q2 - Q2 + 1)' } }); return result.ok || JSON.stringify(result.issues); });
    test('Формула отклоняет неизвестный вопрос', () => { const result = validate({ questions: [q(1)], scoring: { formulaMode: 'custom', formula: 'Q1 + Q9' } }); return !result.ok && result.issues.some(issue => issue.code === 'unknown-question-in-formula') || 'ссылка на Q9 не обнаружена'; });
    test('Деление на ноль обнаруживается во время расчёта', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 2, 2: 2 }, scoring: { formulaMode: 'custom', formula: 'Q1 / (Q2 - Q2)' } }); return !result.ok && /ноль/.test(result.error) || 'деление на ноль не обнаружено'; });
    test('Неверная нормировка субшкалы останавливает расчёт', () => { const result = calculate({ questions: [q(1)], answers: { 1: 2 }, scoring: { formulaMode: 'sum', scales: [{ id: 's', name: 'Bad', questionIds: [1], normalization: { enabled: true, rawMin: 1, rawMax: 1, targetMin: 0, targetMax: 10 } }] } }); return !result.ok && /Субшкала/.test(result.error) || 'ошибка нормировки проигнорирована'; });
    test('Порог не назначается неполному результату requireAll', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 1 }, scoring: { formulaMode: 'sum', missingPolicy: 'requireAll', cutoffs: [{ min: 0, max: 10, label: 'Level' }] } }); return result.cutoff === null || 'порог назначен'; });
    test('Нулевые веса вариантов не блокируют публикацию', () => { const result = validate({ questions: [{ id: 1, type: 'single', options: ['A', 'B'], optionWeights: [0, 0] }, q(2)], scoring: { enabled: true, formulaMode: 'sum' } }); return result.ok && result.issues.some(issue => issue.code === 'zero-option-weights' && issue.level === 'warning') || 'нулевые веса снова блокируют публикацию'; });
    test('Опрос только с нулевыми весами не проходит проверку', () => { const result = validate({ questions: [{ id: 1, type: 'single', options: ['A', 'B'], optionWeights: [0, 0] }], scoring: { enabled: true, formulaMode: 'sum' } }); return !result.ok && result.issues.some(issue => issue.code === 'no-scoreable-questions') || 'опрос без настроенных весов прошёл проверку'; });
    test('Вопрос с нулевыми весами не участвует в подсчёте', () => { const result = calculate({ questions: [{ id: 1, type: 'single', options: ['A', 'B'], optionWeights: [0, 0] }, { id: 2, type: 'scale', scaleMin: 0, scaleMax: 10 }], answers: { 1: 'A', 2: 4 }, scoring: { formulaMode: 'sum', cutoffs: [{ min: 0, max: 10, label: 'Level' }] } }); return result.ok && equal(result.total, 4) && result.questionCount === 1 && result.complete && result.cutoff && result.cutoff.label === 'Level' || JSON.stringify({ total: result.total, count: result.questionCount }); });
    test('Нулевые веса не создают ложный готовый результат при расчёте', () => { const result = calculate({ questions: [{ id: 1, type: 'single', options: ['A', 'B'], optionWeights: [0, 0] }], answers: { 1: 'A' }, scoring: { formulaMode: 'sum', cutoffs: [{ min: 0, max: 0, label: 'Ложно' }] } }); return !result.ok && result.cutoff === null && result.total === null || 'нулевые веса дали готовый балл'; });
    test('Отрицательный вес варианта блокирует публикацию', () => { const result = validate({ questions: [{ id: 1, type: 'single', options: ['A', 'B'], optionWeights: [1, -1] }], scoring: { formulaMode: 'sum' } }); return !result.ok && result.issues.some(issue => issue.code === 'negative-option-weight') || 'отрицательный вес принят'; });
    test('Выключенный подсчёт не даёт результата', () => { const result = calculate({ questions: [q(1)], answers: { 1: 5 }, scoring: { enabled: false, formulaMode: 'sum' } }); return result.ok && result.disabled === true && result.total === null && result.normalized === null && result.resultReady === false || 'выключенный подсчёт всё ещё считает'; });
    test('Числовой вопрос без границ принимает любое число', () => { const result = calculate({ questions: [{ id: 1, type: 'number', numberMin: '', numberMax: '' }], answers: { 1: 12 }, scoring: { formulaMode: 'sum' } }); return result.ok && equal(result.total, 12) || result.error; });
    test('Числовой вопрос с заданной границей отклоняет ответ вне неё', () => { const result = calculate({ questions: [{ id: 1, type: 'number', numberMin: '', numberMax: 10 }], answers: { 1: 12 }, scoring: { formulaMode: 'sum' } }); return !result.ok && /диапазоне/.test(result.error) || 'ответ 12 вне максимума 10 принят'; });
    test('Опрос только со свободным текстом нельзя опубликовать с включённым подсчётом', () => { const result = validate({ questions: [{ id: 1, type: 'text' }], scoring: { enabled: true, formulaMode: 'sum' } }); return !result.ok && result.issues.some(issue => issue.code === 'no-scoreable-questions' && issue.level === 'error') || 'опрос без оцениваемых вопросов прошёл проверку'; });
    test('Отсутствующие веса вариантов блокируют публикацию', () => { const result = validate({ questions: [{ id: 1, type: 'single', options: ['A', 'B'], optionWeights: [1] }], scoring: { enabled: true, formulaMode: 'sum' } }); return !result.ok && result.issues.some(issue => issue.code === 'missing-option-weights' && issue.level === 'error') || 'отсутствующий вес не заблокирован'; });
    test('Вложенные пороги выявляются попарно', () => { const result = validate({ questions: [{ id: 1, type: 'scale', scaleMin: 0, scaleMax: 100 }], scoring: { formulaMode: 'sum', cutoffs: [{min:0,max:100},{min:10,max:20},{min:30,max:40}] } }); return result.issues.filter(issue => issue.code === 'overlapping-cutoffs').length === 2 || JSON.stringify(result.issues); });
    test('Отрицательный коэффициент вопроса блокируется', () => { const result = validate({ questions: [{ id: 1, type: 'scale', scaleMin: 0, scaleMax: 10, scoreWeight: -1 }], scoring: { formulaMode: 'weighted' } }); return !result.ok && result.issues.some(issue => issue.code === 'negative-question-weight') || 'отрицательный коэффициент принят'; });
    test('Неизвестная политика пропусков блокируется', () => { const result = validate({ questions: [{ id: 1, type: 'scale', scaleMin: 0, scaleMax: 10 }], scoring: { formulaMode: 'sum', missingPolicy: 'mystery' } }); return !result.ok && result.issues.some(issue => issue.code === 'unknown-missing-policy') || 'неизвестная политика принята'; });
    test('Субшкала рассчитывает сумму', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 2, 2: 3 }, scoring: { formulaMode: 'sum', scales: [{ id: 's', name: 'S', questionIds: [1, 2], weight: 2 }] } }); return result.ok && equal(result.subscales[0].score, 10) || 'ожидалось 10'; });
    test('Нормировка итогового результата', () => { const result = calculate({ questions: [q(1)], answers: { 1: 5 }, scoring: { formulaMode: 'sum', normalization: { enabled: true, rawMin: 0, rawMax: 10, targetMin: 0, targetMax: 100 } } }); return result.ok && equal(result.normalized, 50) || 'ожидалось 50'; });
    test('Текстовый вопрос явно включённый в scoring выдаёт ошибку валидации', () => { const result = validate({ questions: [{ id: 1, type: 'text', scoringEnabled: true }], scoring: { enabled: true } }); return !result.ok && result.issues.some(issue => issue.code === 'unsupported-scoring-type') || 'нет ошибки неподдерживаемого типа'; });
    test('Пользовательская формула не превращает пропущенный ответ в ноль при политике ignore', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 3 }, scoring: { formulaMode: 'custom', formula: 'Q1 + Q2', missingPolicy: 'ignore' } }); return !result.ok && result.total === null && /нет ответа на Q2/.test(result.error) || 'пропуск был молча превращён в ноль'; });
    test('Пользовательская формула сохраняет нулевую политику пропусков', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 3 }, scoring: { formulaMode: 'custom', formula: 'Q1 + Q2', missingPolicy: 'zero' } }); return result.ok && equal(result.total, 3) || 'политика нулевого балла не сработала'; });
    test('Ссылки формулы сохраняются при синтаксической проверке', () => { const result = parseFormula('Q1 / Q2', {}, { validateOnly: true }); return result.ok && result.references.includes('1') && result.references.includes('2') || 'ссылки не извлечены'; });
    test('Промежуточная переменная считается и используется в формуле', () => { const result = calculate({ questions: [q(1), q(2)], answers: { 1: 2, 2: 3 }, scoring: { formulaMode: 'custom', formula: 'total * 2', variables: [{ name: 'total', formula: 'Q1 + Q2' }] } }); return result.ok && equal(result.total, 10) && equal(result.variables.total, 5) || JSON.stringify({ total: result.total, variables: result.variables, error: result.error }); });
    test('Переменная видит только объявленные выше переменные', () => { const result = calculate({ questions: [q(1)], answers: { 1: 2 }, scoring: { formulaMode: 'custom', formula: 'a + 1', variables: [{ name: 'a', formula: 'b + 1' }, { name: 'b', formula: 'Q1' }] } }); return !result.ok && /неизвестную переменную|Неизвестная переменная/.test(result.error) || 'ссылка вперёд не обнаружена'; });
    test('Функции min, max, round, abs и clamp работают в формуле', () => { const result = calculate({ questions: [q(1)], answers: { 1: 7.26 }, scoring: { formulaMode: 'custom', formula: 'round(abs(-2) + max(Q1, 3) + min(2, 1), 1) + clamp(12, 0, 10)', variables: [] } }); return result.ok && equal(result.total, 20.3) || JSON.stringify({ total: result.total, error: result.error }); });
    test('Неизвестная функция отклоняется при проверке формулы', () => { const result = validate({ questions: [q(1)], scoring: { formulaMode: 'custom', formula: 'median(Q1)' } }); return !result.ok && result.issues.some(issue => /Неизвестная функция/.test(issue.message)) || 'неизвестная функция принята'; });
    test('Ссылка на неописанную переменную блокирует публикацию', () => { const result = validate({ questions: [q(1)], scoring: { formulaMode: 'custom', formula: 'Q1 + missing' } }); return !result.ok && result.issues.some(issue => issue.code === 'unknown-variable-in-formula') || 'неизвестная переменная в формуле не обнаружена'; });
    test('Контрольные примеры сверяют итог с эталоном', () => { const result = runTestCases({ questions: [q(1), q(2)], scoring: { formulaMode: 'sum', testCases: [{ name: 'A', answers: { 1: 2, 2: 3 }, expected: 5 }, { name: 'B', answers: { 1: 2, 2: 3 }, expected: 6 }] } }); return result.total === 2 && result.passed === 1 && !result.ok && /5/.test(result.cases[1].detail) || JSON.stringify(result); });
    test('Провал контрольного примера блокирует публикацию', () => { const result = validate({ questions: [q(1)], scoring: { formulaMode: 'sum', testCases: [{ name: 'X', answers: { 1: 2 }, expected: 3 }] } }); return !result.ok && result.issues.some(issue => issue.code === 'example-failed') || 'провал примера не заблокирован'; });
    test('Дневник требует числовые показатели', () => { const result = validate({ questions: [{ id: 1, type: 'single', options: ['A', 'B'], optionWeights: [1, 0] }], scoring: { enabled: true, formulaMode: 'sum' }, instrument: { type: 'diary', diary: { fields: [{ questionId: 1 }], frequency: 'daily', timesPerDay: 1, periodDays: 7 } } }); return !result.ok && result.issues.some(issue => issue.code === 'diary-non-numeric') || 'текстовый показатель дневника принят'; });
    test('Врачебная интерпретация без версии алгоритма даёт предупреждение', () => { const result = validate({ questions: [q(1)], scoring: { enabled: true, formulaMode: 'sum' }, instrument: { type: 'clinical', clinical: { algorithmVersion: '', algorithmSource: '' } } }); return result.ok && result.issues.some(issue => issue.code === 'clinical-no-version' && issue.level === 'warning') || JSON.stringify(result.issues); });
    return { passed: cases.filter(item => item.pass).length, total: cases.length, ok: cases.every(item => item.pass), cases };
  }

  const api = { version: '141.0.0', calculate, validate, parseFormula, runTestCases, runTests, scoreQuestion };
  window.HealthDiaryScoringEngine = api;
  window.calculateScoring104 = function (answers, options = {}) {
    let inferredApplicable = options.applicableQuestionIds;
    if (!inferredApplicable && typeof previewState !== 'undefined' && previewState?.finished) {
      inferredApplicable = [...(previewState.history || []), previewState.currentId].filter((id, index, all) => id != null && all.findIndex(value => String(value) === String(id)) === index);
    }
    const result = calculate({
      questions: window.questions || (typeof questions !== 'undefined' ? questions : []),
      answers: answers || {},
      scoring: window.surveyMeta?.scoring || (typeof surveyMeta !== 'undefined' ? surveyMeta.scoring : {}),
      methodology: window.surveyMeta?.methodology || (typeof surveyMeta !== 'undefined' ? surveyMeta.methodology : {}),
      applicableQuestionIds: inferredApplicable
    });
    if (!result.ok) result.error = result.error || 'Не удалось рассчитать результат';
    return result;
  };
})();
