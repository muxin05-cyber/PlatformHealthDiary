# -*- coding: utf-8 -*-
"""v200 smoke fixtures: реальные файлы для проверки /api/kb/documents.

Создаёт четыре документа, каждый — свой путь разбора на сервере:
  sleep-diary.md          — Markdown в UTF-8, заголовки # → разделы
  fatigue-methodology.txt — обычный текст, без разметки
  sleep-hygiene.docx      — Word с Heading 1/2 и таблицей
  who-sleep-scale.pdf     — PDF с текстовым слоем (латиница: Type1 Helvetica)
  scan-no-text.pdf        — PDF без текстового слоя (имитация скана) для проверки отказа
Плюс битые файлы для проверки отказов: notes.rtf, broken.pdf.
"""
import os
import zlib

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fixtures")
os.makedirs(OUT, exist_ok=True)


def path(name):
    return os.path.join(OUT, name)


# ---------------------------------------------------------------- Markdown
markdown = """# Методика оценки сна и дневная усталость

Документ описывает, как интерпретировать дневник сна и жалобы на усталость.
Используется как источник фрагментов для опросов о сне.

## 1. Дневник сна

Пациент заполняет дневник семь дней подряд. Отмечаются время отхода ко сну,
время подъёма, число ночных пробуждений и субъективное качество сна по шкале
от одного до десяти. Суммарное время сна вычисляется как разница между
подъёмом и отходом ко сну за вычетом времени бодрствования ночью.

Дневник сна не заменяет полисомнографию и не позволяет поставить диагноз.
Он показывает динамику и помогает заметить связь между сном и самочувствием.

## 2. Усталость после нагрузки

Усталость после привычной нагрузки, которая проходит после отдыха, считается
нормальной. Настораживает усталость, которая нарастает от недели к неделе,
не проходит после отдыха или сопровождается снижением повседневной активности.

### 2.1. Когда разговор с врачом необходим

Если усталость держится дольше месяца, сочетается с одышкой при небольшой
нагрузке, ночными пробуждениями или снижением веса без причины, стоит
обсудить это с врачом. Опросник в приложении не ставит диагноз.

## 3. Гигиена сна

Регулярное время подъёма, отказ от кофеина после обеда и отсутствие экрана
за час до сна связаны с лучшим качеством сна. Эти рекомендации относятся
к поведению, а не к лечению: при стойких нарушениях нужна консультация.
"""

with open(path("sleep-diary.md"), "w", encoding="utf-8", newline="\r\n") as handle:
    handle.write(markdown)


# -------------------------------------------------------------- обычный текст
plain = """Шкала усталости: пояснение для пациента

Эта шкала помогает описать, насколько усталость мешает обычным делам.
Ответы не являются диагнозом и не заменяют приём врача.

Вопросы шкалы

1. Насколько трудно вам было встать утром за последние две недели.
2. Насколько часто вы чувствовали упадок сил днём.
3. Насколько усталость мешала работе или учёбе.

Как считать результат

Ответы складываются, максимум составляет двадцать семь баллов. Порог
обсуждения с врачом начинается с восемнадцати баллов, если усталость
длится больше месяца.

Ограничения шкалы

Шкала измеряет переживание усталости, а не её причину. Низкий результат
не исключает заболевание, высокий результат не подтверждает его.
"""

with open(path("fatigue-methodology.txt"), "w", encoding="utf-8", newline="\r\n") as handle:
    handle.write(plain)


# ---------------------------------------------------------------------- DOCX
from docx import Document

document = Document()
document.add_heading("Методика дневника сна", level=1)
document.add_paragraph(
    "Документ описывает структуру дневника сна и правила заполнения на неделю."
)

document.add_heading("Поля дневника", level=2)
document.add_paragraph(
    "Каждый день фиксируется время отхода ко сну, время подъёма, число "
    "ночных пробуждений и качество сна по десятибалльной шкале."
)

table = document.add_table(rows=3, cols=2)
table.style = "Table Grid"
table.cell(0, 0).text = "Поле"
table.cell(0, 1).text = "Пояснение"
table.cell(1, 0).text = "Латентность сна"
table.cell(1, 1).text = "Время от момента в постели до засыпания, минуты"
table.cell(2, 0).text = "Пробуждения"
table.cell(2, 1).text = "Число ночных пробуждений длиннее пяти минут"

document.add_heading("Интерпретация", level=2)
document.add_paragraph(
    "Регулярные пробуждения и короткий сон в сочетании с дневной усталостью "
    "стоит обсудить с врачом. Дневник показывает динамику, но не ставит диагноз."
)

document.save(path("sleep-hygiene.docx"))


# ----------------------------------------------------------------------- PDF
def build_pdf(file_name, lines, produce_text=True):
    """Минимальный PDF с одним потоком текста (base-14 Helvetica, латиница)."""
    content_parts = ["BT", "/F1 12 Tf", "14 TL", "56 780 Td"]
    if produce_text:
        for line in lines:
            escaped = line.replace("\\", r"\\").replace("(", r"\(").replace(")", r"\)")
            content_parts.append("({0}) Tj T*".format(escaped))
    else:
        content_parts = []  # пустая страница: имитация скана без текстового слоя
    content_parts.append("ET")
    stream = ("\n".join(content_parts) + "\n").encode("latin-1")
    if not produce_text:
        stream = b"q Q\n"

    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] "
        b"/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        b"<< /Length " + str(len(stream)).encode("ascii") + b" >>\nstream\n" + stream + b"endstream",
        b"<< /Title (Pittsburgh Sleep Quality Index - summary) /Producer (HealthDiary test fixture) >>",
    ]

    payload = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for index, body in enumerate(objects, start=1):
        offsets.append(len(payload))
        payload += str(index).encode("ascii") + b" 0 obj\n" + body + b"\nendobj\n"

    xref_at = len(payload)
    payload += b"xref\n0 " + str(len(objects) + 1).encode("ascii") + b"\n"
    payload += b"0000000000 65535 f \n"
    for offset in offsets:
        payload += ("%010d 00000 n \n" % offset).encode("ascii")
    payload += (
        b"trailer\n<< /Size " + str(len(objects) + 1).encode("ascii")
        + b" /Root 1 0 R /Info 6 0 R >>\nstartxref\n"
        + str(xref_at).encode("ascii") + b"\n%%EOF\n"
    )

    with open(path(file_name), "wb") as handle:
        handle.write(bytes(payload))


build_pdf(
    "who-sleep-scale.pdf",
    [
        "Pittsburgh Sleep Quality Index - English text layer for extraction test.",
        "Component 1: subjective sleep quality is rated from very good to very bad.",
        "Component 2: sleep latency is the time needed to fall asleep, in minutes.",
        "Component 3: sleep duration counts hours of actual sleep per night.",
        "Component 4: habitual sleep efficiency is sleep time divided by time in bed.",
        "Component 5: sleep disturbances include night awakenings and early waking.",
        "Component 6: use of sleeping medication during the last month.",
        "Component 7: daytime dysfunction, tiredness while driving or working.",
        "The global score ranges from 0 to 21; a score above 5 suggests poor sleep quality.",
        "The index describes sleep quality and does not establish a diagnosis.",
    ],
)

build_pdf("scan-no-text.pdf", [], produce_text=False)


# ------------------------------------------------------ заведомо негодные файлы
with open(path("notes.rtf"), "w", encoding="ascii", newline="\r\n") as handle:
    handle.write("{\\rtf1\\ansi Plain RTF is not supported by the uploader.}\n")

with open(path("broken.pdf"), "wb") as handle:
    handle.write(b"%PDF-1.4\nthis file is intentionally malformed\n")


for name in sorted(os.listdir(OUT)):
    full = os.path.join(OUT, name)
    print("{0:26s} {1:8d} bytes".format(name, os.path.getsize(full)))
