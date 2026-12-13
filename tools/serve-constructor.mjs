// Простой статический сервер для конструктора HealthDiary.
// Нужен только для локального тестирования: отдаёт файлы из
// HealthDiary_Constructor на http://127.0.0.1:8765.
//
// Запуск:  node tools/serve-constructor.mjs
// Порт:    переменная окружения PORT (по умолчанию 8765)

import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(process.argv[2] ?? path.join(here, '..', 'HealthDiary_Constructor'));
const port = Number(process.env.PORT ?? 8765);

const MIME = {
    '.html': 'text/html; charset=utf-8',
    '.js': 'text/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.json': 'application/json; charset=utf-8',
    '.svg': 'image/svg+xml',
    '.png': 'image/png',
    '.jpg': 'image/jpeg',
    '.jpeg': 'image/jpeg',
    '.webp': 'image/webp',
    '.ico': 'image/x-icon',
    '.woff': 'font/woff',
    '.woff2': 'font/woff2',
    '.ttf': 'font/ttf',
    '.txt': 'text/plain; charset=utf-8',
};

const server = http.createServer((req, res) => {
    let pathname;
    try {
        pathname = decodeURIComponent(new URL(req.url, 'http://localhost').pathname);
    } catch {
        res.writeHead(400);
        res.end('bad request');
        return;
    }

    if (pathname === '/') pathname = '/index.html';

    const file = path.resolve(root, `.${pathname}`);

    // Защита от выхода за пределы каталога конструктора.
    if (file !== root && !file.startsWith(root + path.sep)) {
        res.writeHead(403);
        res.end('forbidden');
        return;
    }

    fs.readFile(file, (error, data) => {
        if (error) {
            res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
            res.end(`Не найдено: ${pathname}`);
            return;
        }
        const type = MIME[path.extname(file).toLowerCase()] ?? 'application/octet-stream';
        res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-store' });
        res.end(data);
    });
});

server.on('error', (error) => {
    if (error.code === 'EADDRINUSE') {
        console.error(`Порт ${port} уже занят. Возможно, конструктор уже запущен: http://127.0.0.1:${port}`);
        process.exit(1);
    }
    console.error(error);
    process.exit(1);
});

server.listen(port, '127.0.0.1', () => {
    console.log('');
    console.log('Конструктор запущен.');
    console.log(`Откройте в браузере: http://127.0.0.1:${port}`);
    console.log('Это окно должно оставаться открытым. Закрыли окно — конструктор остановился.');
    console.log('');
});
