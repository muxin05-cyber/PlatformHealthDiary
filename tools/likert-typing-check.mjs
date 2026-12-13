// Проверка ввода в настройках шкалы Лайкерта: панель не должна
// перерисовываться на каждый символ, иначе фокус теряется и значение
// невозможно изменить (регрессия v280 → исправлено v283).
//
// Запуск: node tools/likert-typing-check.mjs [baseUrl]
// Нужен статический сервер: node tools/serve-constructor.mjs

import http from 'node:http';
import { spawn } from 'node:child_process';
import { mkdtempSync, rmSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const baseUrl = (process.argv[2] || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const outDir = 'docs/audit-likert-typing';
const CHROME = process.env.CHROME_PATH || 'C:/Program Files/Google/Chrome/Application/chrome.exe';

const checks = [];
function check(name, ok, details) {
    checks.push({ name, ok: !!ok, details });
    console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${details === undefined ? '' : '  → ' + JSON.stringify(details)}`);
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function getJson(path) {
    return new Promise((resolve, reject) => {
        http.get({ host: '127.0.0.1', port: 9222, path }, (res) => {
            let data = '';
            res.on('data', (c) => (data += c));
            res.on('end', () => { try { resolve(JSON.parse(data)); } catch (e) { reject(e); } });
        }).on('error', reject);
    });
}

async function main() {
    const profile = mkdtempSync(join(tmpdir(), 'hd-likert-'));
    const chrome = spawn(CHROME, [
        '--headless=new', '--disable-gpu', '--remote-debugging-port=9222',
        '--no-first-run', '--no-default-browser-check', `--user-data-dir=${profile}`, 'about:blank'
    ], { stdio: 'ignore' });
    let ws;
    try {
        let list = null;
        for (let i = 0; i < 40 && !list; i += 1) {
            try { list = await getJson('/json/list'); } catch { await sleep(250); }
        }
        if (!list) throw new Error('Chrome не ответил на 9222');
        const target = list.find((t) => t.type === 'page');
        ws = new WebSocket(target.webSocketDebuggerUrl);
        let id = 0;
        const pending = new Map();
        const send = (method, params) => new Promise((resolve, reject) => {
            const msgId = ++id;
            pending.set(msgId, { resolve, reject });
            ws.send(JSON.stringify({ id: msgId, method, params: params || {} }));
        });
        await new Promise((r) => (ws.onopen = r));
        ws.onmessage = (ev) => {
            const msg = JSON.parse(ev.data);
            if (msg.id && pending.has(msg.id)) {
                const p = pending.get(msg.id);
                pending.delete(msg.id);
                if (msg.error) p.reject(new Error(JSON.stringify(msg.error)));
                else p.resolve(msg.result);
            }
        };
        await send('Page.enable');
        await send('Runtime.enable');

        const payload = {
            currentSurveyId: null,
            surveyMeta: { title: 'Лайкерт', category: 'Тест', type: 'Ежедневный', repeatMode: 'standard', nextQuestionId: 2 },
            questions: [{
                id: 1, sectionId: 1, type: 'likert', text: 'Как вы себя чувствуете?',
                likertMin: 1, likertMax: 5, options: ['1', '2', '3', '4', '5'],
                likertLowLabel: 'Совсем не согласен', likertHighLabel: 'Полностью согласен'
            }],
            sections: [{ id: 1, title: 'Раздел 1' }],
            rules: []
        };
        await send('Page.navigate', { url: `${baseUrl}/create.html?edit=1` });
        await sleep(700);
        await send('Runtime.evaluate', {
            expression: `localStorage.setItem('healthdiary_create_draft_v1', ${JSON.stringify(JSON.stringify(payload))}); sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role:'architect'}));`
        });
        await send('Page.navigate', { url: `${baseUrl}/create.html?edit=1` });
        await sleep(2500);
        await send('Runtime.evaluate', { expression: 'startBuilder()' });
        await sleep(3000);

        const result = await send('Runtime.evaluate', {
            expression: `(() => {
                const box = document.querySelector('.v103-likert-settings');
                if (!box) return { error: 'нет блока шкалы' };
                const inputs = [...box.querySelectorAll('.v103-inline-fields input[type=number]')];
                const max = inputs[1];
                const low = box.querySelectorAll('.v103-unit-field input')[0];
                const out = {};
                max.focus(); max.value = '7'; max.dispatchEvent(new Event('input', { bubbles: true }));
                out.maxFocus = document.activeElement === max;
                out.maxValue = max.value;
                out.modelMax = questions[0].likertMax;
                out.chips = box.querySelector('.v103-likert-chips')?.textContent || '';
                low.focus(); low.value = 'Свой текст'; low.dispatchEvent(new Event('input', { bubbles: true }));
                out.labelFocus = document.activeElement === low;
                out.labelModel = questions[0].likertLowLabel;
                max.focus(); max.value = ''; max.dispatchEvent(new Event('input', { bubbles: true }));
                out.emptyKept = questions[0].likertMax;
                max.value = '6'; max.dispatchEvent(new Event('input', { bubbles: true }));
                max.dispatchEvent(new Event('change', { bubbles: true }));
                out.afterChange = questions[0].likertMax;
                out.options = (questions[0].options || []).join(',');
                return out;
            })()`,
            returnByValue: true
        });
        const r = result.result.value || {};
        check('блок шкалы найден', !r.error, r.error);
        check('«До»: фокус остаётся при вводе', r.maxFocus === true, r.maxFocus);
        check('«До»: значение 7 принято и попало в модель', r.maxValue === '7' && r.modelMax === 7, { value: r.maxValue, model: r.modelMax });
        check('баллы в подсказке обновились до 1…7', r.chips === '1234567', r.chips);
        check('подпись: фокус остаётся и текст попадает в модель', r.labelFocus === true && r.labelModel === 'Свой текст', { focus: r.labelFocus, model: r.labelModel });
        check('пустое поле не сбрасывает модель', r.emptyKept === 7, r.emptyKept);
        check('после change диапазон применился (6 баллов)', r.afterChange === 6 && (r.options || '').split(',').length === 6, { max: r.afterChange, options: r.options });

        mkdirSync(outDir, { recursive: true });
        const failed = checks.filter((c) => !c.ok);
        writeFileSync(join(outDir, 'report.json'), JSON.stringify({ baseUrl, generatedAt: new Date().toISOString(), checks }, null, 1));
        console.log('─'.repeat(60));
        console.log(failed.length ? `ПРОВАЛОВ: ${failed.length} из ${checks.length}` : 'ВСЁ ЧИСТО');
        process.exitCode = failed.length ? 1 : 0;
    } finally {
        try { ws?.close(); } catch {}
        chrome.kill();
        await sleep(300);
        try { rmSync(profile, { recursive: true, force: true }); } catch {}
    }
}

main().catch((e) => { console.error('ERR', e.message); process.exit(1); });
