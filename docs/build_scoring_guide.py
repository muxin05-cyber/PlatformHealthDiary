# -*- coding: utf-8 -*-
"""Сборка документа «Подсчёт баллов и настройки вариантов» для HealthDiary Constructor."""

import re
from docx import Document
from docx.shared import Pt, Cm, RGBColor
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_ALIGN_VERTICAL, WD_TABLE_ALIGNMENT
from docx.oxml.ns import qn
from docx.oxml import OxmlElement

OUT = r"C:\Users\Паша\Documents\Programming HealthDiary\docs\Подсчёт_баллов_и_настройки_вариантов.docx"

INK = RGBColor(0x2E, 0x3A, 0x33)
ACCENT = RGBColor(0x4F, 0x6F, 0x5A)
MUTED = RGBColor(0x6B, 0x6B, 0x63)
BODY = RGBColor(0x27, 0x2C, 0x29)

HEADER_FILL = "E7E1D3"
ZEBRA_FILL = "FAF8F3"
BORDER = "D8D2C4"
NOTE_FILL = "F4F0E6"
WARN_FILL = "F8E8E0"
CODE_FILL = "F1F0EA"

TEXT_WIDTH = 16.6
TBL_N = [0]

doc = Document()

# ---------------------------------------------------------------- page setup
sec = doc.sections[0]
sec.page_width = Cm(21.0)
sec.page_height = Cm(29.7)
sec.left_margin = Cm(2.2)
sec.right_margin = Cm(2.2)
sec.top_margin = Cm(2.0)
sec.bottom_margin = Cm(1.9)
sec.header_distance = Cm(1.0)
sec.footer_distance = Cm(0.9)
sec.different_first_page_header_footer = True

# ---------------------------------------------------------------- base styles
normal = doc.styles["Normal"]
normal.font.name = "Calibri"
normal.font.size = Pt(10.5)
normal.font.color.rgb = BODY
normal.element.rPr.rFonts.set(qn("w:eastAsia"), "Calibri")
pf = normal.paragraph_format
pf.space_before = Pt(0)
pf.space_after = Pt(4)
pf.line_spacing = 1.12


def style_heading(name, size, color, before, after, bold=True, italic=False):
    st = doc.styles[name]
    st.font.name = "Calibri"
    st.font.size = Pt(size)
    st.font.bold = bold
    st.font.italic = italic
    st.font.color.rgb = color
    st.element.rPr.rFonts.set(qn("w:eastAsia"), "Calibri")
    st.paragraph_format.space_before = Pt(before)
    st.paragraph_format.space_after = Pt(after)
    st.paragraph_format.keep_with_next = True
    st.paragraph_format.line_spacing = 1.05


style_heading("Heading 1", 16.5, INK, 18, 7)
style_heading("Heading 2", 12.5, ACCENT, 12, 4)
style_heading("Heading 3", 11, RGBColor(0x3D, 0x4F, 0x44), 9, 3)

st = doc.styles["List Bullet"]
st.font.name = "Calibri"
st.font.size = Pt(10.5)
st.paragraph_format.space_after = Pt(2)
st.paragraph_format.line_spacing = 1.1

# ---------------------------------------------------------------- helpers
def rich(paragraph, text, size=None, color=None):
    """**bold**, `code`, обычный текст."""
    for part in re.split(r"(\*\*.+?\*\*|`[^`]+?`)", text):
        if not part:
            continue
        if part.startswith("**") and part.endswith("**"):
            run = paragraph.add_run(part[2:-2])
            run.bold = True
        elif part.startswith("`") and part.endswith("`"):
            run = paragraph.add_run(part[1:-1])
            run.font.name = "Consolas"
            run.font.size = Pt((size or 10.5) - 1.6)
        else:
            run = paragraph.add_run(part)
        if size:
            run.font.size = Pt(size)
        if color:
            run.font.color.rgb = color
    return paragraph


def h1(text):
    p = doc.add_paragraph(style="Heading 1")
    p.add_run(text)
    return p


def h2(text):
    p = doc.add_paragraph(style="Heading 2")
    p.add_run(text)
    return p


def h3(text):
    p = doc.add_paragraph(style="Heading 3")
    p.add_run(text)
    return p


def p(text, size=None, color=None, space_after=None, align=None, italic=False):
    par = doc.add_paragraph()
    rich(par, text, size=size, color=color)
    if italic:
        for run in par.runs:
            run.italic = True
    if space_after is not None:
        par.paragraph_format.space_after = Pt(space_after)
    if text.startswith("**") and text.endswith("**") and text.count("**") == 2:
        par.paragraph_format.space_before = Pt(8)
    if align:
        par.alignment = align
    return par


def lead(text):
    par = doc.add_paragraph()
    rich(par, text, size=11.5, color=RGBColor(0x3A, 0x40, 0x3C))
    par.paragraph_format.space_after = Pt(8)
    return par


def bullet(text, size=10.5):
    par = doc.add_paragraph(style="List Bullet")
    rich(par, text, size=size)
    return par


def step(number, text):
    par = doc.add_paragraph()
    par.paragraph_format.left_indent = Cm(0.85)
    par.paragraph_format.first_line_indent = Cm(-0.85)
    par.paragraph_format.space_after = Pt(3)
    run = par.add_run(f"{number}. ")
    run.bold = True
    run.font.color.rgb = ACCENT
    rich(par, text)
    return par


def shade(cell, fill):
    tcPr = cell._tc.get_or_add_tcPr()
    for old in tcPr.findall(qn("w:shd")):
        tcPr.remove(old)
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), fill)
    tcPr.append(shd)


def table_borders(table, color=BORDER, size=4, edges=("top", "left", "bottom", "right", "insideH", "insideV")):
    tblPr = table._tbl.tblPr
    for old in tblPr.findall(qn("w:tblBorders")):
        tblPr.remove(old)
    borders = OxmlElement("w:tblBorders")
    for edge in ("top", "left", "bottom", "right", "insideH", "insideV"):
        el = OxmlElement(f"w:{edge}")
        el.set(qn("w:val"), "single")
        el.set(qn("w:sz"), str(size))
        el.set(qn("w:space"), "0")
        el.set(qn("w:color"), color if edge in edges else "FFFFFF")
        borders.append(el)
    tblPr.append(borders)


def cell_margins(table, top=55, bottom=55, left=95, right=95):
    tblPr = table._tbl.tblPr
    for old in tblPr.findall(qn("w:tblCellMar")):
        tblPr.remove(old)
    mar = OxmlElement("w:tblCellMar")
    for edge, val in (("top", top), ("left", left), ("bottom", bottom), ("right", right)):
        el = OxmlElement(f"w:{edge}")
        el.set(qn("w:w"), str(val))
        el.set(qn("w:type"), "dxa")
        mar.append(el)
    tblPr.append(mar)


def no_split(row):
    trPr = row._tr.get_or_add_trPr()
    el = OxmlElement("w:cantSplit")
    trPr.append(el)


def repeat_header(row):
    trPr = row._tr.get_or_add_trPr()
    el = OxmlElement("w:tblHeader")
    el.set(qn("w:val"), "true")
    trPr.append(el)


def fixed_layout(table):
    tblPr = table._tbl.tblPr
    for old in tblPr.findall(qn("w:tblLayout")):
        tblPr.remove(old)
    layout = OxmlElement("w:tblLayout")
    layout.set(qn("w:type"), "fixed")
    tblPr.append(layout)


def cell_borders(cell, spec):
    """spec: {edge: (val, color, sz)}; отсутствующие рёбра — без границы."""
    tcPr = cell._tc.get_or_add_tcPr()
    for old in tcPr.findall(qn("w:tcBorders")):
        tcPr.remove(old)
    borders = OxmlElement("w:tcBorders")
    for edge in ("top", "left", "bottom", "right"):
        val, color, size = spec.get(edge, ("single", "FFFFFF", 4))
        el = OxmlElement(f"w:{edge}")
        el.set(qn("w:val"), val)
        el.set(qn("w:space"), "0")
        if color:
            el.set(qn("w:color"), color)
        if size:
            el.set(qn("w:sz"), str(size))
        borders.append(el)
    tcPr.append(borders)
    normalize_tcpr(cell)


TCPR_ORDER = [
    "cnfStyle", "tcW", "gridSpan", "hMerge", "vMerge", "tcBorders", "shd",
    "noWrap", "tcMar", "textDirection", "tcFitText", "vAlign", "hideMark", "headers",
]


def normalize_tcpr(cell):
    tcPr = cell._tc.get_or_add_tcPr()
    children = list(tcPr)

    def key(el):
        tag = el.tag.split("}")[-1]
        return TCPR_ORDER.index(tag) if tag in TCPR_ORDER else 99

    for child in children:
        tcPr.remove(child)
    for child in sorted(children, key=key):
        tcPr.append(child)


TBLPR_ORDER = [
    "tblStyle", "tblpPr", "tblOverlap", "bidiVisual", "tblStyleRowBandSize",
    "tblStyleColBandSize", "tblW", "jc", "tblCellSpacing", "tblInd", "tblBorders",
    "shd", "tblLayout", "tblCellMar", "tblLook", "tblCaption", "tblDescription",
]


def normalize_tblpr(table):
    """Приводит порядок дочерних элементов tblPr к схеме OOXML."""
    tblPr = table._tbl.tblPr
    children = list(tblPr)

    def key(el):
        tag = el.tag.split("}")[-1]
        return TBLPR_ORDER.index(tag) if tag in TBLPR_ORDER else 99

    for child in children:
        tblPr.remove(child)
    for child in sorted(children, key=key):
        tblPr.append(child)


def caption(text, keep=True):
    TBL_N[0] += 1
    cap = doc.add_paragraph()
    cap.paragraph_format.space_before = Pt(6)
    cap.paragraph_format.space_after = Pt(3)
    cap.paragraph_format.keep_with_next = keep
    run = cap.add_run(f"Таблица {TBL_N[0]}. {text}")
    run.italic = True
    run.font.size = Pt(8.6)
    run.font.color.rgb = MUTED
    return cap


def add_table(headers, rows, widths, cap=None, size=9, zebra=True, header_fill=HEADER_FILL, bold_first=True):
    if cap:
        caption(cap)
    table = doc.add_table(rows=1, cols=len(headers))
    table.autofit = False
    fixed_layout(table)
    table_borders(table)
    cell_margins(table)
    table.alignment = WD_TABLE_ALIGNMENT.CENTER
    for i, w in enumerate(widths):
        table.columns[i].width = Cm(w)

    hdr = table.rows[0]
    repeat_header(hdr)
    no_split(hdr)
    for i, head in enumerate(headers):
        cell = hdr.cells[i]
        cell.width = Cm(widths[i])
        shade(cell, header_fill)
        cell.vertical_alignment = WD_ALIGN_VERTICAL.CENTER
        par = cell.paragraphs[0]
        par.paragraph_format.space_after = Pt(0)
        par.paragraph_format.line_spacing = 1.05
        run = par.add_run(head)
        run.bold = True
        run.font.size = Pt(size)
        run.font.color.rgb = RGBColor(0x31, 0x3A, 0x33)

    for r_idx, row in enumerate(rows):
        tr = table.add_row()
        no_split(tr)
        for i, value in enumerate(row):
            cell = tr.cells[i]
            cell.width = Cm(widths[i])
            cell.vertical_alignment = WD_ALIGN_VERTICAL.TOP
            if zebra and r_idx % 2 == 1:
                shade(cell, ZEBRA_FILL)
            par = cell.paragraphs[0]
            par.paragraph_format.space_after = Pt(0)
            par.paragraph_format.line_spacing = 1.1
            rich(par, str(value), size=size)
            if bold_first and i == 0:
                for run in par.runs:
                    run.bold = True
    # spacer
    sp = doc.add_paragraph()
    sp.paragraph_format.space_after = Pt(2)
    sp.paragraph_format.space_before = Pt(0)
    for run in sp.runs:
        run.font.size = Pt(2)
    normalize_tblpr(table)
    return table


def add_callout(title, text, kind="note"):
    fill = NOTE_FILL if kind == "note" else WARN_FILL
    edge = "4F6F5A" if kind == "note" else "B5764A"
    table = doc.add_table(rows=1, cols=1)
    table.autofit = False
    fixed_layout(table)
    cell = table.cell(0, 0)
    cell.width = Cm(TEXT_WIDTH)
    shade(cell, fill)
    table_borders(table, color=fill, size=4)
    cell_borders(cell, {
        "top": ("single", fill, 4),
        "left": ("single", edge, 24),
        "bottom": ("single", fill, 4),
        "right": ("single", fill, 4),
    })
    cell_margins(table, top=90, bottom=90, left=170, right=140)
    no_split(table.rows[0])
    par = cell.paragraphs[0]
    par.paragraph_format.space_after = Pt(2)
    par.paragraph_format.line_spacing = 1.08
    run = par.add_run(title.upper())
    run.bold = True
    run.font.size = Pt(8.2)
    run.font.color.rgb = RGBColor(0x4F, 0x5F, 0x52) if kind == "note" else RGBColor(0x8A, 0x4A, 0x2E)
    body = cell.add_paragraph()
    body.paragraph_format.space_after = Pt(0)
    body.paragraph_format.line_spacing = 1.12
    rich(body, text, size=9.6)
    sp = doc.add_paragraph()
    sp.paragraph_format.space_after = Pt(2)
    sp.paragraph_format.space_before = Pt(0)
    sp.add_run("").font.size = Pt(2)
    normalize_tblpr(table)


def add_code(text, size=8.2):
    table = doc.add_table(rows=1, cols=1)
    table.autofit = False
    fixed_layout(table)
    cell = table.cell(0, 0)
    cell.width = Cm(TEXT_WIDTH)
    shade(cell, CODE_FILL)
    table_borders(table, color="E3DED0", size=4)
    cell_borders(cell, {
        "top": ("single", "E3DED0", 4),
        "left": ("single", "E3DED0", 4),
        "bottom": ("single", "E3DED0", 4),
        "right": ("single", "E3DED0", 4),
    })
    cell_margins(table, top=90, bottom=90, left=150, right=120)
    no_split(table.rows[0])
    lines = text.split("\n")
    par = cell.paragraphs[0]
    par.paragraph_format.space_after = Pt(0)
    par.paragraph_format.line_spacing = 1.05
    for i, line in enumerate(lines):
        run = par.add_run(line)
        run.font.name = "Consolas"
        run.font.size = Pt(size)
        if i < len(lines) - 1:
            run.add_break()
    sp = doc.add_paragraph()
    sp.paragraph_format.space_after = Pt(2)
    sp.add_run("").font.size = Pt(2)
    normalize_tblpr(table)


def add_page_field(paragraph):
    run = paragraph.add_run()
    fld_begin = OxmlElement("w:fldChar")
    fld_begin.set(qn("w:fldCharType"), "begin")
    instr = OxmlElement("w:instrText")
    instr.set(qn("xml:space"), "preserve")
    instr.text = "PAGE"
    fld_sep = OxmlElement("w:fldChar")
    fld_sep.set(qn("w:fldCharType"), "separate")
    fld_end = OxmlElement("w:fldChar")
    fld_end.set(qn("w:fldCharType"), "end")
    run._r.append(fld_begin)
    run._r.append(instr)
    run._r.append(fld_sep)
    run._r.append(fld_end)
    run.font.size = Pt(8.5)
    run.font.color.rgb = MUTED


# ---------------------------------------------------------------- header/footer
hdr_par = sec.header.paragraphs[0]
hdr_par.alignment = WD_ALIGN_PARAGRAPH.RIGHT
hr = hdr_par.add_run("HealthDiary · Конструктор опросов · Подсчёт баллов и настройки вариантов")
hr.font.size = Pt(7.6)
hr.font.color.rgb = RGBColor(0x8A, 0x8A, 0x80)

ftr_par = sec.footer.paragraphs[0]
ftr_par.alignment = WD_ALIGN_PARAGRAPH.CENTER
add_page_field(ftr_par)

# ================================================================ COVER
cover_sp = doc.add_paragraph()
cover_sp.paragraph_format.space_after = Pt(48)

eyebrow = doc.add_paragraph()
eyebrow.paragraph_format.space_after = Pt(6)
er = eyebrow.add_run("HEALTHDIARY · КОНСТРУКТОР ОПРОСОВ")
er.bold = True
er.font.size = Pt(9)
er.font.color.rgb = ACCENT
er.font.name = "Calibri"

title = doc.add_paragraph()
title.paragraph_format.space_after = Pt(6)
title.paragraph_format.line_spacing = 0.98
tr = title.add_run("Подсчёт баллов\nи настройки вариантов")
tr.bold = True
tr.font.size = Pt(34)
tr.font.color.rgb = INK

sub = doc.add_paragraph()
sub.paragraph_format.space_after = Pt(22)
sr = sub.add_run("Полное описание каждого поля и сквозной расчёт на примере")
sr.font.size = Pt(14)
sr.font.color.rgb = ACCENT

intro = doc.add_paragraph()
intro.paragraph_format.space_after = Pt(16)
rich(
    intro,
    "Документ объясняет, как ответы превращаются в итоговый балл, что делает каждое поле в диалогах "
    "«Подсчёт баллов» и «Настройки вариантов» и как проверить настройку на конкретной анкете. "
    "Отдельный раздел — что исправлено в этой версии и какие ограничения остались.",
    size=11.2,
)

meta = doc.add_table(rows=4, cols=2)
meta.autofit = False
fixed_layout(meta)
table_borders(meta, color="FFFFFF", size=4)
meta.columns[0].width = Cm(4.2)
meta.columns[1].width = Cm(12.4)
for i, w in enumerate((4.2, 12.4)):
    for row in meta.rows:
        row.cells[i].width = Cm(w)
for row in meta.rows:
    for cell in row.cells:
        cell_borders(cell, {})
    no_split(row)
cell_margins(meta, top=70, bottom=70, left=0, right=100)
normalize_tblpr(meta)
meta_rows = [
    ("Основано на", "код конструктора v134, движок подсчёта scoring-engine.js 120.0.0"),
    ("Проверено", "33 из 33 встроенных тестов движка; арифметика всех примеров пересчитана запуском движка"),
    ("Не проверялось", "поведение интерфейса в реальном браузере — описания интерфейса даны по коду"),
    ("Статус примера", "учебный; это не валидированная медицинская методика"),
]
for i, (k, v) in enumerate(meta_rows):
    c0, c1 = meta.rows[i].cells
    for c in (c0, c1):
        c.vertical_alignment = WD_ALIGN_VERTICAL.TOP
    p0 = c0.paragraphs[0]
    p0.paragraph_format.space_after = Pt(2)
    r0 = p0.add_run(k)
    r0.bold = True
    r0.font.size = Pt(8.6)
    r0.font.color.rgb = MUTED
    p1 = c1.paragraphs[0]
    p1.paragraph_format.space_after = Pt(2)
    r1 = p1.add_run(v)
    r1.font.size = Pt(8.6)
    r1.font.color.rgb = RGBColor(0x3A, 0x40, 0x3C)

doc.add_paragraph()
add_callout(
    "Как читать документ",
    "Каждое поле описано по одной схеме: **где находится → зачем нужно → что делает технически → пример → подводные камни**. "
    "Разделы 3 и 4 — справочник по полям, раздел 6 задаёт пример методики, раздел 7 считает его целиком, "
    "раздел 9 перечисляет исправления и оставшиеся ограничения.",
)

cover_gap = doc.add_paragraph()
cover_gap.paragraph_format.space_before = Pt(90)
cover_gap.paragraph_format.space_after = Pt(0)

rule = doc.add_paragraph()
rule.paragraph_format.space_after = Pt(6)
_pPr = rule._p.get_or_add_pPr()
_pBdr = OxmlElement("w:pBdr")
_bottom = OxmlElement("w:bottom")
_bottom.set(qn("w:val"), "single")
_bottom.set(qn("w:sz"), "6")
_bottom.set(qn("w:space"), "1")
_bottom.set(qn("w:color"), BORDER)
_pBdr.append(_bottom)
_pPr.append(_pBdr)

p(
    "Документ подготовлен по исходному коду конструктора и не заменяет руководство методики. "
    "Технически корректный расчёт не подтверждает клиническую валидность: правила кодирования, обратные пункты и пороги "
    "нужно сверять с официальной версией инструмента.",
    size=8.8,
    color=MUTED,
)

doc.add_page_break()

# ================================================================ TOC
h1("Содержание")
toc_rows = [
    ("1", "Главная цепочка: как из ответа получается балл"),
    ("2", "Карта интерфейса: где что находится"),
    ("3", "Диалог «Подсчёт баллов» — поле за полем"),
    ("4", "Диалог «Настройки вариантов» — поле за полем"),
    ("5", "Модель данных и профиль методики"),
    ("6", "Пример методики для расчёта"),
    ("7", "Сквозной расчёт: все числа примера"),
    ("8", "Сообщения об ошибках: что означает и что делать"),
    ("9", "Что исправлено и что осталось"),
    ("10", "Чек-лист: как настроить подсчёт за десять шагов"),
    ("A", "Приложение A. Полная конфигурация примера в JSON"),
    ("B", "Приложение B. Что и как проверялось"),
]
add_table(
    ["№", "Раздел"],
    [[n, t] for n, t in toc_rows],
    [1.3, 15.3],
    size=9.6,
)

p(
    "Пометки в тексте: «в данных» — ключ в объекте опроса (виден в JSON-экспорте), "
    "«в интерфейсе» — поле, доступное пользователю. Там, где интерфейс и данные расходятся, это указано прямо.",
    size=9.6,
    color=MUTED,
)

# ================================================================ 1
h1("1. Главная цепочка: как из ответа получается балл")

lead(
    "Балл не хранится в ответе. Он вычисляется при каждом показе результата из трёх независимых уровней настроек: "
    "вариант ответа, вопрос и опрос целиком. Почти любое «балл считается неправильно» сводится к тому, "
    "что настройку искали не на том уровне."
)

add_table(
    ["Шаг", "Что происходит", "Где задаётся"],
    [
        ["1. Ответ", "Пользователь выбирает вариант(ы), двигает шкалу или вводит число.", "Сам опрос"],
        [
            "2. Балл варианта",
            "Берётся `optionWeights[i]`. Если у варианта включён Reverse — считается как `min + max − вес`.",
            "Настройки вариантов → Вес / Reverse",
        ],
        [
            "3. Балл вопроса (raw)",
            "Для выбора — сумма баллов выбранных вариантов. Для шкалы, числа и Лайкерта — само значение ответа "
            "(при `reverseScore` — `min + max − ответ`). Ответ вне диапазона отклоняется.",
            "Тип и диапазон вопроса, веса вариантов",
        ],
        [
            "4. Балл с коэффициентом",
            "`weighted = raw × scoreWeight` (по умолчанию 1).",
            "«Коэффициент вопроса» в правой панели",
        ],
        [
            "5. Итог (total)",
            "Формула режима: сумма, взвешенная сумма, среднее или пользовательская формула.",
            "Подсчёт баллов → Формула расчёта",
        ],
        [
            "6. Нормированный итог",
            "Линейный пересчёт итога из исходного диапазона в целевой. Если нормировка выключена, значение не меняется.",
            "Подсчёт баллов → Нормировка",
        ],
        [
            "7. Интерпретация",
            "Первый порог, в диапазон которого попал нормированный итог; к нему прилагаются название и текст.",
            "Подсчёт баллов → Пороги",
        ],
    ],
    [2.9, 8.9, 4.8],
    cap="Семь шагов расчёта от ответа к интерпретации",
)

add_callout(
    "Три уровня настроек — три источника ошибок",
    "Вес варианта влияет только если выбранный вариант вообще имеет вес. Коэффициент вопроса влияет не во всех режимах. "
    "Режим расчёта и нормировка влияют на всё сразу. Поэтому перед правкой полезно ответить на вопрос: "
    "«на каком уровне я меняю поведение?» — веса вариантов видны в разделе 4, коэффициент — в 3.9, "
    "режим и нормировка — в 3.2–3.4.",
)

h2("1.1 Какие вопросы участвуют в подсчёте")
p(
    "Автоматически оцениваются шесть типов: один вариант, несколько вариантов, да/нет, шкала, число и Лайкерт. "
    "Свободный текст (`text`) не даёт балла никогда — он остаётся в детализации как «Не участвует в подсчёте», "
    "но в сумму, среднее и формулу не входит."
)
p(
    "Вопрос, который пользователь не прошёл из-за ветвления, — **не пропуск**: он не входит в набор применимых вопросов "
    "и не портит политику «требовать все ответы». Пропуск — это применимый вопрос, на который не ответили. "
    "Технически набор применимых собирается из истории прохождения предпросмотра."
)
p(
    "Вопрос можно исключить из подсчёта двумя способами: переключателем «Учитывать в подсчёте» в «Расширенных функциях» "
    "(поле `scoringEnabled`) или обнулением всех весов вариантов — во втором случае вопрос тоже не участвует в подсчёте, "
    "но проверка выдаст предупреждение."
)

h2("1.2 Мини-словарь")
add_table(
    ["Термин", "Что означает"],
    [
        ["Балл варианта", "Число из `optionWeights` для конкретного варианта ответа. Может быть дробным и отрицательным."],
        ["raw (балл вопроса)", "Балл одного вопроса до умножения на коэффициент."],
        ["weighted", "Тот же балл, умноженный на коэффициент вопроса."],
        ["total (итог)", "Результат формулы расчёта по всем применимым вопросам."],
        ["normalized", "Итог после нормировки в целевой диапазон. Именно он сравнивается с порогами и показывается как «Итоговый балл»."],
        ["Порог (cutoff)", "Диапазон «от–до» с названием и текстом интерпретации."],
        ["Субшкала", "Именованная группа вопросов со своим баллом, коэффициентом и (необязательно) своими порогами."],
        ["Применимый вопрос", "Вопрос, который пользователь реально прошёл, поддерживается движком и не исключён из подсчёта."],
        ["Пропуск", "Применимый вопрос без ответа. Обрабатывается политикой пропусков."],
    ],
    [4.2, 12.4],
    cap="Термины, которые используются дальше",
)

# ================================================================ 2
h1("2. Карта интерфейса: где что находится")

lead(
    "Обе настройки живут в правой панели выбранного вопроса, внутри блока «Расширенные функции». "
    "Отдельной кнопки «Баллы» в шапке нет — она была убрана, и это первая причина, по которой настройки «не находятся»."
)

add_table(
    ["Элемент", "Где", "Что открывает"],
    [
        ["Расширенные функции", "Низ правой панели, под настройками вопроса", "Раскрывает три пункта ниже"],
        ["Коэффициент вопроса", "Внутри «Расширенных функций»", "Поле `scoreWeight` текущего вопроса"],
        ["Подсчёт баллов", "Там же", "Диалог настроек всего опроса: режим, нормировка, субшкалы, пороги"],
        ["Настройки вариантов", "Там же", "Диалог настроек вариантов ответа текущего вопроса"],
        ["Методика и протокол", "Правая панель, отдельная карточка", "Профиль методики, подсказки и субшкалы-заготовки"],
        ["Предпросмотр", "Верхняя панель", "Пройти опрос и увидеть рассчитанный результат"],
        ["Опубликовать", "Верхняя панель", "Проверка конфигурации, затем публикация"],
    ],
    [4.5, 5.1, 7.0],
    cap="Точки входа в настройки подсчёта",
)

h2("2.1 Что показывает результат в предпросмотре")
p(
    "После последнего вопроса открывается карточка «Опрос завершён». В ней есть статус, число (два знака после запятой), "
    "плашка порога с названием и текстом, список субшкал и раскрытый блок «Детализация расчёта»: сколько ответов учтено, "
    "какая политика пропусков применена, вклад каждого вопроса (сырой балл и балл с коэффициентом), а также субшкалы. "
    "Результат нигде не сохраняется — это только тест логики."
)
add_table(
    ["Надпись в карточке", "Когда появляется"],
    [
        ["Итоговый балл", "Расчёт удался и итог показан. Вместо числа — нормированное значение."],
        ["Ошибка расчёта", "Движок вернул ошибку: не заданы веса, ответ вне диапазона, формула сломана. Вместо числа «—»."],
        ["Нет рассчитанных ответов", "Ни одного применимого ответа с баллом (например, в опросе только текст)."],
        ["Недостаточно ответов", "Политика «Требовать все ответы», пройдено не всё — итог и порог скрыты."],
    ],
    [4.6, 12.0],
    cap="Четыре состояния итоговой карточки",
)

# ================================================================ 3
h1("3. Диалог «Подсчёт баллов» — поле за полем")

lead(
    "Диалог открывается кнопкой «Подсчёт баллов» и состоит из карточек: переключатель, формула, нормировка, субшкалы, "
    "пороги, проверка логики и блок «Проверка медицинской методики». Изменения применяются сразу, "
    "кнопка «Закрыть» закрывает окно, «Применить» сохраняет и закрывает. Шапка диалога показывает три счётчика: «Вопросов», «Субшкал», «Порогов»."
)

# ---- 3.1
h2("3.1 Переключатель «Считать баллы»")
add_table(
    ["Поле", "Зачем нужно", "Как работает"],
    [
        [
            "Считать баллы (тумблер)",
            "Показывает, предусмотрен ли в опросе итоговый балл. Рядом кнопка «? Что это такое» — справка о назначении подсчёта.",
            "Ключ `enabled` в `meta.scoring`. По умолчанию **включён**. При выключении диалог прячет формулу, субшкалы и пороги, "
            "но сохраняет их; расчёт не выполняется, в предпросмотре нет итоговой карточки, а публикация проходит без проверки настроек.",
        ],
    ],
    [3.8, 6.0, 6.8],
    size=9,
)
add_callout(
    "Что означает «выключено»",
    "Расчёт действительно не выполняется: в конце предпросмотра показывается обычная карточка завершения без балла и интерпретации. "
    "Публикация при выключенном подсчёте проходит без проверки конфигурации — если настройки важны, оставьте подсчёт включённым.",
)

# ---- 3.2
h2("3.2 Формула расчёта (режим подсчёта)")
p(
    "Пять карточек выбирают способ сборки итога из баллов вопросов. Переключение режима ничего не удаляет: "
    "веса, коэффициенты, субшкалы и пороги остаются, меняется только способ агрегации."
)
add_table(
    ["Карточка", "Ключ", "Что считается", "Коэффициенты вопросов", "Типичный случай"],
    [
        ["Суммирование", "`sum`", "`total = Σ raw`", "не учитываются", "Классическая сумма баллов: ответ уже равен баллу"],
        ["Взвешенное", "`weighted`", "`total = Σ (raw × коэффициент)`", "учитываются", "Разные веса пунктов"],
        ["Среднее", "`mean`", "`total = Σ raw / N`", "не учитываются", "Нужна средняя выраженность, а не сумма"],
        ["Взвешенное среднее", "`weightedMean`", "`total = Σ (raw × коэффициент) / Σ коэффициент`", "учитываются", "Разные веса пунктов, но итог в шкале одного пункта"],
        ["Пользовательская", "`custom`", "Своя формула по `Q1…Qn`", "учитываются внутри `Qn`", "Нестандартный расчёт, разности, отношения"],
    ],
    [2.9, 2.6, 4.2, 3.1, 3.8],
    cap="Пять режимов расчёта",
    size=8.6,
)
p(
    "**N в режиме «Среднее»**: при политике «Игнорировать» — число отвеченных вопросов, при «Считать как 0» — число всех применимых. "
    "Коэффициенты в этом режиме не применяются вовсе.",
)
p(
    "**«Взвешенное» — это сумма, а не среднее.** Сумма коэффициентов в знаменатель не идёт: вопрос с коэффициентом 2 просто даёт вдвое больший вклад. "
    "Из-за этого диапазон итога растёт вместе с коэффициентами, а нормировку приходится пересчитывать (см. 3.4)."
)
p(
    "**«Взвешенное среднее»** нормирует эту сумму на сумму коэффициентов, поэтому итог остаётся в шкале одного вопроса и не растёт от количества пунктов. "
    "При политике «Игнорировать» в знаменатель идут только коэффициенты отвеченных вопросов."
)

# ---- 3.3
h2("3.3 Поле «Формула» (своя формула)")
p(
    "Поле активно только при выбранной карточке «Пользовательская», в остальных режимах оно заблокировано, "
    "но введённый текст сохраняется."
)
add_table(
    ["Что допустимо", "Пример", "Комментарий"],
    [
        ["Ссылки на вопросы", "`Q1`, `Q2`, `Q10`", "Номер — это ID вопроса, а не его позиция в анкете. Регистр буквы не важен."],
        ["Числа", "`2`, `0.5`, `.5`, `1e3`", "Дробные и экспоненциальные записи допустимы."],
        ["Операторы", "`+  −  *  /`", "Приоритеты обычные, скобки работают, унарный минус разрешён."],
        ["Пробелы", "`Q1 + Q2`", "Игнорируются."],
        ["Функции", "нет", "`min`, `max`, `round`, `sqrt` не поддерживаются."],
    ],
    [3.6, 4.2, 8.8],
    cap="Синтаксис пользовательской формулы",
)
p(
    "**Что подставляется вместо Qn:** балл вопроса, уже умноженный на коэффициент вопроса (`weighted`). "
    "Это важное отличие от режимов «Суммирование» и «Среднее», где коэффициент игнорируется: "
    "одна и та же настройка коэффициента даёт разный результат в разных режимах."
)
p(
    "**Если вопрос не участвует** (текст, исключён, не пройден по ветвлению) — в формулу подставляется 0. "
    "**Если вопрос применим, но без ответа** — при политике «Игнорировать» расчёт останавливается с ошибкой; "
    "при «Считать как 0» подставляется 0."
)
add_table(
    ["Сообщение", "Причина"],
    [
        ["Формула не задана", "Поле пустое."],
        ["Недопустимый символ «…»", "Буква, запятая, знак процента, русская буква вместо `Q` и т. п."],
        ["Не закрыта скобка / Лишний оператор или скобка", "Нарушен баланс скобок или оператор стоит не на месте."],
        ["Неожиданный конец формулы", "Выражение обрывается оператором."],
        ["Нет значения для Qn", "Ссылка на вопрос, которого нет в расчёте."],
        ["Деление на ноль", "Знаменатель оказался нулём в момент расчёта."],
        ["Формула возвращает некорректное число", "Например, бесконечность или NaN."],
    ],
    [6.4, 10.2],
    cap="Ошибки пользовательской формулы",
)
add_code(
    "Q1 + Q2                     — сумма двух пунктов\n"
    "(Q1 + Q2) / 2               — среднее двух пунктов\n"
    "Q1 * 2 - Q3                 — разность с удвоением\n"
    "Q1 / (Q2 + 1)               — защита от деления на ноль"
)
p(
    "При публикации формула проверяется только синтаксически и на существование вопросов. "
    "Деление на ноль и отсутствие ответов обнаруживаются уже в момент расчёта, то есть в предпросмотре.",
    size=9.6,
    color=MUTED,
)

# ---- 3.4
h2("3.4 Нормировка результата")
add_table(
    ["Поле", "Зачем нужно", "Как работает"],
    [
        ["Перевести итог в заданную шкалу (чекбокс)", "Включает пересчёт.", "Ключ `normalization.enabled`. По умолчанию выключен."],
        ["Исходный мин.", "Нижняя граница реального итога.", "`rawMin`. Значение итога, которое должно стать целевым минимумом."],
        ["Исходный макс.", "Верхняя граница реального итога.", "`rawMax`. Значение итога, которое должно стать целевым максимумом."],
        ["Новый мин.", "Начало шкалы, которую требует методика.", "`targetMin`."],
        ["Новый макс.", "Конец требуемой шкалы.", "`targetMax`."],
    ],
    [3.9, 5.4, 7.3],
    cap="Поля нормировки",
)
p("Формула пересчёта и ограничение по границам:")
add_code(
    "normalized = targetMin + (total - rawMin) * (targetMax - targetMin) / (rawMax - rawMin)\n"
    "normalized = min(max(normalized, targetMin), targetMax)   // обрезка по целевым границам"
)
p(
    "**Как выбрать исходный диапазон.** Это теоретические минимум и максимум итога **в выбранном режиме и с учётом коэффициентов**, "
    "а не «на глаз». Если поставить в исходный максимум число меньше реального, все результаты уедут в верхние пороги; "
    "если больше — в нижние. Для примера из раздела 6 границы такие:"
)
add_table(
    ["Режим", "Исходный мин.", "Исходный макс.", "Откуда максимум"],
    [
        ["Суммирование", "0", "40", "10 + 10 + 10 + 3 + 2 + 5 (по максимуму каждого вопроса)"],
        ["Взвешенное", "0", "48", "10×1 + 10×1,5 + 10×1 + 3×2 + 2×1 + 5×1"],
        ["Среднее", "0", "6,67", "40 / 6 вопросов"],
        ["Собственная формула", "0", "21", "10 + 10×0,5 + 3×2 для формулы `Q1 + Q2*0.5 + Q4`"],
    ],
    [3.6, 2.6, 2.6, 7.8],
    cap="Исходный диапазон зависит от режима и коэффициентов",
)
p("Пример пересчёта: итог 18 при исходном диапазоне 0–40 →")
add_code("0 + (18 - 0) * (100 - 0) / (40 - 0) = 45,00")
add_callout(
    "Подводные камни нормировки",
    "**Значение молча обрезается** по целевым границам: если итог выше `rawMax`, пользователь увидит ровно `targetMax`, "
    "и никакой ошибки не будет. **Равные границы** (`rawMin = rawMax`) дают ошибку «Неверно задан диапазон нормировки». "
    "**Обратный диапазон** (`rawMin > rawMax`) не запрещён и просто переворачивает шкалу. "
    "**Если нормировка выключена**, пороги сравниваются с сырым итогом — об этом забывают чаще всего (см. 9.2, пункт 4).",
    kind="warn",
)

# ---- 3.5
h2("3.5 Субшкалы")
p(
    "Субшкала — именованная группа вопросов со своим баллом. Она считается параллельно с общим итогом и на общий итог не влияет: "
    "вопрос может одновременно входить в общий расчёт и в одну или несколько субшкал."
)
add_table(
    ["Поле карточки", "Зачем нужно", "Как работает"],
    [
        ["＋ Добавить", "Создать новую субшкалу.", "Добавляет пустую группу с коэффициентом 1."],
        ["Название", "Подпись в результате.", "Ключ `name`. Отображается в карточке результата и в детализации."],
        ["Коэффициент", "Масштаб балла субшкалы.", "Ключ `weight`. `score = raw × weight`. На итоговый балл опроса не влияет."],
        ["Режим", "Как складывать пункты группы.", "`formulaMode`: «Сумма» (по умолчанию), «Среднее» или «Взвешенное среднее» (делит на сумму коэффициентов вопросов)."],
        ["Список вопросов", "Состав группы.", "Ключ `questionIds`. Галочки по всем вопросам опроса; можно включить вопрос в несколько субшкал."],
        ["Счётчик «N вопросов · Коэффициент X»", "Быстрая сводка.", "Пересчитывается при изменении состава."],
        ["Диапазон субшкалы (0–X или 1–5)", "Ориентир минимума и максимума.", "Считается по текущим весам, границам вопросов и коэффициентам. Если у числового вопроса нет максимума, вторая граница показывается как «?»."],
        ["Удалить субшкалу", "Убрать группу.", "Удаляет только группу; вопросы и их веса не меняются."],
    ],
    [4.3, 4.9, 7.4],
    cap="Поля карточки субшкалы",
    size=8.8,
)
p("Как считается субшкала по умолчанию:")
add_code(
    "raw  = Σ баллов вопросов субшкалы (без коэффициентов вопросов)\n"
    "score = raw × weight субшкалы\n"
    "порог = по normalized, если у субшкалы задана нормировка; иначе по raw"
)
p(
    "Полнота субшкалы отслеживается отдельно: «заполнено 2/3». При политике «Требовать все ответы» неполная субшкала не получает порог. "
    "Пустая субшкала — предупреждение при проверке, а не ошибка: она просто ничего не покажет."
)
add_callout(
    "Что остаётся только в данных",
    "Нормировка и собственные пороги субшкалы в интерфейсе не настраиваются — они задаются правкой данных, "
    "как и в прошлых версиях. Режим расчёта субшкалы теперь выбирается в её карточке.",
)

# ---- 3.6
h2("3.6 Пороги и интерпретации")
add_table(
    ["Поле", "Зачем нужно", "Как работает"],
    [
        ["От", "Нижняя граница диапазона.", "`min`. Пустое значение означает −∞."],
        ["До", "Верхняя граница диапазона.", "`max`. Пустое значение означает +∞."],
        ["Название", "Короткий уровень: «Низкий», «Умеренный».", "`label`. Показывается в плашке результата."],
        ["Интерпретация", "Текст для пользователя.", "`text`. Показывается под названием."],
        ["Удалить порог", "Убрать диапазон.", "Порядок остальных сохраняется."],
    ],
    [3.3, 5.5, 7.8],
    cap="Поля порога",
)
p(
    "Сравнение идёт с **нормированным** итогом (или с сырым, если нормировка выключена). Обе границы включаются, "
    "поэтому соседние диапазоны вида 0–33 и 33–66 формально пересекаются в точке 33 и проверка считает это ошибкой. "
    "Безопасная запись — 0–33 и 34–66 либо 0–32,99 и 33–65,99. Если ни один порог не подошёл, балл показывается без интерпретации. "
    "Если итог не рассчитан (нет ответов или режим «требовать все ответы»), порог не назначается вообще."
)
add_table(
    ["Итог", "Первый подходящий порог", "Что видит пользователь"],
    [
        ["18 (сырой, нормировка выключена)", "0–33 «Низкий уровень»", "«Низкий уровень» — хотя 18 из 40 — это середина шкалы"],
        ["45,00 (после нормировки 0–40 → 0–100)", "34–66 «Средний уровень»", "«Средний уровень» и текст интерпретации"],
        ["80,00", "67–100 «Высокий уровень»", "«Высокий уровень»"],
        ["Не рассчитан", "—", "Только надпись о недостатке ответов"],
    ],
    [5.2, 5.0, 6.4],
    cap="Как порог выбирается на практике",
    size=8.8,
)

# ---- 3.7
h2("3.7 Пропущенные ответы (политика пропусков)")
p(
    "Поле находится в блоке «Проверка медицинской методики» внизу диалога и называется «Пропущенные ответы». "
    "Оно определяет, можно ли считать неполный набор ответов и как относиться к пропуску."
)
add_table(
    ["Политика", "Сумма", "Среднее", "Своя формула", "Порог и интерпретация"],
    [
        ["Игнорировать (`ignore`)", "Пропуск не даёт вклада", "Делит на число отвеченных", "Пропуск в формуле = ошибка расчёта", "Назначается"],
        ["Считать как 0 (`zero`)", "То же, что и «игнорировать»", "Делит на число всех применимых", "Пропуск = 0", "Назначается"],
        ["Требовать все (`requireAll`)", "Считается, но итог скрывается", "Считается, но итог скрывается", "Считается, но итог скрывается", "Не назначается"],
    ],
    [3.7, 3.5, 3.5, 3.4, 2.5],
    cap="Три политики пропусков",
    size=8.6,
)
p(
    "По умолчанию в данных поле не задано, и движок применяет «Игнорировать». Проверка в этом случае выдаёт подсказку "
    "«Не задана политика пропусков». Для «Суммирования» и «Взвешенного» первые две политики дают одинаковый итог: "
    "пропущенный вопрос в сумму не входит ни так, ни так. Разница появляется в среднем, в собственной формуле и в субшкалах."
)
p(
    "**Не путать с ветвлением.** Вопрос, не заданный пользователю по ветвлению, — не пропуск: он вообще выпадает из набора применимых. "
    "Политика пропусков на него не действует, и «требовать все ответы» не мешает такому прохождению."
)

# ---- 3.8
h2("3.8 Проверки в диалоге")
add_table(
    ["Кнопка / блок", "Что делает"],
    [
        ["Проверить методику", "Запускает проверку конфигурации: вопросы, веса, режим, формула, нормировка, субшкалы, пороги, профиль методики. Показывает ошибки, предупреждения и подсказки."],
        ["Запустить тесты движка", "Прогоняет 33 встроенных теста расчёта. Полезно, чтобы убедиться, что загружен актуальный модуль подсчёта."],
        ["Проверка логики → Проверить", "Ищет циклы, недостижимые вопросы и тупики в переходах. К баллам отношения не имеет."],
        ["Публикация", "При ошибках публикация останавливается и открывается диалог баллов; результат проверки — в блоке «Проверка медицинской методики» внизу диалога."],
    ],
    [4.4, 12.2],
    cap="Проверки, доступные из диалога",
)
p(
    "Публикацию блокируют только ошибки. Предупреждения (права на методику не подтверждены, не указан источник, "
    "число вопросов не совпадает с профилем) публикацию не останавливают — их нужно прочитать глазами.",
    size=9.6,
    color=MUTED,
)

# ---- 3.9
h2("3.9 «Коэффициент вопроса» в правой панели")
add_table(
    ["Поле", "Зачем нужно", "Как работает"],
    [
        [
            "Коэффициент вопроса",
            "Задаёт относительную важность пункта. По умолчанию 1.",
            "`scoreWeight`. Шаг 0,1. Ноль допустим (вопрос обнуляется), отрицательное значение блокирует публикацию. "
            "Подпись в панели прямо говорит, что коэффициент влияет в «Взвешенном» режиме и в своей формуле.",
        ],
    ],
    [4.0, 6.0, 6.6],
)
add_table(
    ["Где коэффициент действительно влияет", "Влияет ли"],
    [
        ["Суммирование (`sum`)", "Нет"],
        ["Взвешенное (`weighted`)", "Да"],
        ["Среднее (`mean`)", "Нет"],
        ["Пользовательская формула (`custom`)", "Да — внутри каждого `Qn`"],
        ["Взвешенное среднее (`weightedMean`)", "Да, и в числителе, и в знаменателе"],
        ["Субшкала с режимом «взвешенное»", "Да"],
        ["Субшкала с режимом «сумма» (по умолчанию)", "Нет"],
    ],
    [9.6, 7.0],
    cap="Где коэффициент вопроса реально работает",
    size=9,
)

# ---- 3.10
h2("3.10 Поля данных, которых нет в интерфейсе")
add_table(
    ["Поле данных", "Что даёт", "Почему это важно"],
    [
        ["`scale.normalization`", "Нормировка субшкалы", "Настраивается только правкой данных."],
        ["`scale.cutoffs`", "Пороги субшкалы", "Настраиваются только правкой данных."],
        ["`normalization.method`", "Способ нормировки", "Поле хранится, но движок его не читает: пересчёт всегда линейный."],
    ],
    [4.6, 5.6, 6.4],
    cap="Что осталось только в данных",
    size=8.8,
)

# ================================================================ 4
doc.add_page_break()
h1("4. Диалог «Настройки вариантов» — поле за полем")

lead(
    "Диалог открывается из «Расширенных функций» и настраивает варианты ответа выбранного вопроса. "
    "Сверху пять вкладок: Вес, Reverse, Скрытие, Порядок, Условия. Вкладка раскрывает соответствующую карточку; "
    "изменения применяются по ходу правки, «Готово» их сохраняет, а «Отмена» возвращает варианты к состоянию на момент открытия."
)
add_callout(
    "«Отмена» действительно отменяет",
    "При открытии диалог запоминает список вариантов вместе с весами, Reverse, скрытием и условиями. "
    "«Отмена» восстанавливает это состояние (и перерисовывает карточку вопроса), «Готово» оставляет изменения.",
)

# ---- 4.1
h2("4.1 «Вес» — балл за вариант ответа")
add_table(
    ["Элемент", "Зачем нужно", "Как работает"],
    [
        ["Строка варианта", "Показывает текст варианта и его положение.", "Порядок строк = порядок вариантов в анкете."],
        ["Поле «Вес»", "Сколько баллов даёт выбор этого варианта.", "`optionWeights[i]`. Шаг 0,1; дробные значения допустимы; отрицательный вес блокирует публикацию."],
        ["Пилюля справа", "Быстрый просмотр веса с одним знаком.", "Пересчитывается при вводе."],
        ["＋ Добавить вариант", "Расширить список.", "Новый вариант получает вес 0."],
    ],
    [3.9, 5.6, 7.1],
    cap="Поля вкладки «Вес»",
)
p(
    "Для вопросов с несколькими вариантами балл вопроса равен **сумме весов всех выбранных вариантов**, поэтому максимум зависит от того, "
    "сколько вариантов можно отметить. Для «да/нет» используются первые два веса: «Да» — первый, «Нет» — второй."
)
add_callout(
    "Вес 0 по умолчанию",
    "У нового вопроса с вариантами все веса равны нулю. Такой вопрос **не участвует в подсчёте**: движок помечает его "
    "«Все веса вариантов равны нулю — вопрос не участвует», а проверка при публикации выдаёт предупреждение, но не блокирует её. "
    "Если вопрос должен влиять на балл, задайте веса (например, 0/1/2/3); если нет — можно оставить нули.",
)
add_table(
    ["Вариант", "Вес", "Балл вопроса"],
    [
        ["Никогда / Иногда / Часто / Постоянно", "0 / 1 / 2 / 3", "0…3 в зависимости от ответа"],
        ["Сон + Работа (множественный)", "1 + 1", "2"],
        ["Спорт + Общение (множественный)", "2 + 1", "3"],
        ["Да / Нет", "2 / 0", "2 или 0"],
    ],
    [7.4, 4.2, 5.0],
    cap="Примеры весов",
    size=9,
)

# ---- 4.2
h2("4.2 «Reverse coding» — обратный вариант")
p(
    "Переключатель на каждый вариант инвертирует его вклад при подсчёте. Формула инверсии: "
    "`min + max − вес`, где минимум и максимум берутся по всем заданным весам вопроса."
)
add_code(
    "веса вариантов: 0, 1, 2, 3          min = 0, max = 3\n"
    "вариант с весом 0  ->  0 + 3 - 0 = 3\n"
    "вариант с весом 3  ->  0 + 3 - 3 = 0\n"
    "вариант с весом 1  ->  0 + 3 - 1 = 2"
)
p(
    "Reverse удобен, когда проще пометить «полярный» вариант, чем переназначать все веса. "
    "Обратите внимание: это **не** то же самое, что обратный вопрос шкалы (`reverseScore`) — тот инвертирует числовой ответ "
    "и в интерфейсе недоступен. При множественном выборе каждый выбранный вариант инвертируется отдельно."
)

# ---- 4.3
h2("4.3 «Скрытие» — вариант по умолчанию скрыт")
p(
    "Переключатель скрывает вариант в предпросмотре. На балл скрытие не влияет: если ответ всё же есть, "
    "вес учитывается как обычно. Проверка при публикации скрытие не анализирует, поэтому можно спрятать все варианты "
    "и получить вопрос без вариантов."
)

# ---- 4.4
h2("4.4 «Порядок» — перестановка вариантов")
p(
    "Стрелки ↑ и ↓ меняют порядок. Перестановка переносит вместе с вариантом его вес, Reverse и Скрытие, "
    "а также правит привязку переходов по варианту (`optionIndex`)."
)
add_callout(
    "Правила переезжают вместе с вариантом",
    "При перестановке ↑/↓ правило «Условия» остаётся у своего варианта: диалог переносит вес, Reverse, скрытие и условие одновременно.",
)

# ---- 4.5
h2("4.5 «Условия» — показывать вариант по ответу на другой вопрос")
add_table(
    ["Поле", "Зачем нужно", "Как работает"],
    [
        ["Вопрос условия", "От какого вопроса зависит показ.", "Список всех остальных вопросов опроса. «Всегда показывать» снимает условие."],
        ["Оператор", "Как сравнивать ответ.", "По умолчанию «равно»; доступно семь операторов (таблица ниже)."],
        ["Значение", "С чем сравнивать.", "Сравнивается как строка, кроме числовых операторов. `5` и `5.0` — разные значения."],
    ],
    [3.8, 5.2, 7.6],
    cap="Поля условия отображения",
)
add_table(
    ["Оператор", "Смысл", "Особенность"],
    [
        ["равно (`eq`)", "Ответ совпадает со значением", "Для массива — есть ли такой выбранный вариант"],
        ["не равно (`neq`)", "Ни один выбранный вариант не совпадает", "Пустой ответ не подходит"],
        ["содержит (`contains`)", "Среди выбранных есть значение", "Только для множественного выбора и текста"],
        ["больше (`gt`)", "Число больше значения", "Берётся **первый** элемент ответа-массива"],
        ["не меньше (`gte`)", "Число не меньше значения", "То же ограничение"],
        ["меньше (`lt`)", "Число меньше значения", "То же ограничение"],
        ["не больше (`lte`)", "Число не больше значения", "То же ограничение"],
    ],
    [3.8, 6.0, 6.8],
    cap="Операторы условия отображения",
    size=9,
)
p(
    "Условия работают только для вопросов с вариантами и только в предпросмотре. Если вопрос-источник ещё не отвечен, "
    "все зависимые варианты скрыты; если из-за условий не осталось ни одного варианта, вопрос покажется пустым. "
    "Цепочки условий и взаимные ссылки не проверяются, а на баллы условия не влияют совсем."
)

# ---- 4.6
h2("4.6 Сводка: что на что влияет")
add_table(
    ["Настройка", "На балл", "На предпросмотр", "Проверяется при публикации"],
    [
        ["Вес варианта", "Да", "Нет", "Да (наличие, корректность, отрицательные); все нули — предупреждение"],
        ["Reverse варианта", "Да", "Нет", "Нет"],
        ["Скрытие", "Нет", "Да", "Нет"],
        ["Порядок", "Нет (но сдвигает привязки переходов)", "Да", "Нет"],
        ["Условия", "Нет", "Да", "Нет"],
    ],
    [4.8, 4.6, 3.6, 4.6],
    cap="Влияние настроек вариантов",
    size=9,
)

# ================================================================ 5
h1("5. Модель данных и профиль методики")

lead(
    "Настройки хранятся в трёх местах: `meta.scoring` (опрос), поля вопроса и массивы вариантов. "
    "Ниже — как это выглядит в JSON, чтобы можно было сверить интерфейс с данными и понять, какие поля вообще существуют."
)
add_code(
    "{\n"
    "  \"meta\": {\n"
    "    \"title\": \"Учебная шкала боли и ограничений\",\n"
    "    \"scoring\": {\n"
    "      \"enabled\": true,\n"
    "      \"formulaMode\": \"sum\",\n"
    "      \"formula\": \"\",\n"
    "      \"missingPolicy\": \"ignore\",\n"
    "      \"normalization\": {\n"
    "        \"enabled\": true, \"rawMin\": 0, \"rawMax\": 40,\n"
    "        \"targetMin\": 0, \"targetMax\": 100, \"method\": \"linear\"\n"
    "      },\n"
    "      \"scales\": [\n"
    "        { \"id\": \"sym\", \"name\": \"Симптомы\", \"questionIds\": [1, 2, 3], \"weight\": 1 },\n"
    "        { \"id\": \"lim\", \"name\": \"Ограничения\", \"questionIds\": [4, 5, 6], \"weight\": 1 }\n"
    "      ],\n"
    "      \"cutoffs\": [\n"
    "        { \"min\": 0,  \"max\": 33,  \"label\": \"Низкий уровень\",   \"text\": \"Выраженность низкая\" },\n"
    "        { \"min\": 34, \"max\": 66,  \"label\": \"Средний уровень\",  \"text\": \"Умеренная выраженность\" },\n"
    "        { \"min\": 67, \"max\": 100, \"label\": \"Высокий уровень\",  \"text\": \"Высокая выраженность\" }\n"
    "      ]\n"
    "    },\n"
    "    \"methodology\": { \"code\": \"\", \"name\": \"Учебная шкала\", \"version\": \"0.1\", \"source\": \"\",\n"
    "                     \"language\": \"ru\", \"purpose\": \"severity\", \"completionMode\": \"self\",\n"
    "                     \"rightsStatus\": \"unchecked\", \"notes\": \"\" }\n"
    "  },\n"
    "  \"questions\": [\n"
    "    { \"id\": 4, \"type\": \"single\", \"text\": \"Как часто боль мешала работе?\",\n"
    "      \"options\": [\"Никогда\", \"Иногда\", \"Часто\", \"Постоянно\"],\n"
    "      \"optionWeights\": [0, 1, 2, 3],\n"
    "      \"optionReverse\": [false, false, false, false],\n"
    "      \"optionHidden\": [false, false, false, false],\n"
    "      \"optionVisibility\": [null, null, null, null],\n"
    "      \"scoreWeight\": 2, \"scoringEnabled\": true, \"reverseScore\": false }\n"
    "  ]\n"
    "}"
)

h2("5.1 Профиль методики — что он меняет в подсчёте")
p(
    "Карточка «Методика и протокол» хранит сведения об инструменте и помогает настроить подсчёт, но сама ничего не считает. "
    "Поля: методика (код из каталога), название в проекте, версия, язык, способ заполнения, назначение, права на использование, "
    "источник и заметки. При выборе методики из каталога заполняются ориентиры: число пунктов, рекомендуемый метод и группы доменов."
)
add_table(
    ["Действие", "Что происходит с подсчётом"],
    [
        ["Выбор методики", "Может переключить режим расчёта на рекомендуемый (сумма или среднее). Для методик с доменами режим не меняется."],
        ["«Создать субшкалы профиля»", "Добавляет пустые субшкалы с названиями доменов и открывает диалог баллов. Вопросы к ним назначаются вручную."],
        ["Число пунктов из профиля", "Используется только для предупреждения «в опросе N вопросов, в профиле M»."],
        ["Права на использование", "Даёт предупреждение при публикации, если статус не «подтверждено» и не «общественное достояние»."],
    ],
    [6.0, 10.6],
    cap="Влияние профиля методики на расчёт",
)
p(
    "Профиль — это заготовка, а не готовая методика: тексты, ключи, обратное кодирование и пороги нужно настраивать вручную "
    "и сверять с руководством конкретной версии.",
    size=9.6,
    color=MUTED,
)

# ================================================================ 6
doc.add_page_break()
h1("6. Пример методики для расчёта")

lead(
    "Дальше считается учебная анкета «Боль и ограничения». Она специально небольшая, но содержит все элементы: "
    "три шкалы, обратный пункт, одиночный выбор, да/нет, множественный выбор, свободный текст, "
    "субшкалы, нормировку и три порога."
)
add_callout(
    "Это не медицинская методика",
    "Анкета придумана для демонстрации расчёта. Названия, веса и пороги не взяты из валидированного инструмента "
    "и не должны использоваться для оценки пациентов.",
    kind="warn",
)

h2("6.1 Состав анкеты")
add_table(
    ["№", "Вопрос", "Тип", "Ответ / варианты", "Вес вариантов", "Коэф.", "Особое"],
    [
        ["Q1", "Интенсивность боли за сутки", "шкала 0–10", "число 0…10", "—", "1,0", "—"],
        ["Q2", "Усталость", "шкала 0–10", "число 0…10", "—", "1,5", "—"],
        ["Q3", "Качество сна", "шкала 0–10", "число 0…10", "—", "1,0", "обратный пункт"],
        ["Q4", "Как часто боль мешала работе", "один вариант", "Никогда / Иногда / Часто / Постоянно", "0 / 1 / 2 / 3", "2,0", "—"],
        ["Q5", "Принимали обезболивающее сегодня", "да / нет", "Да / Нет", "2 / 0", "1,0", "—"],
        ["Q6", "Что ограничено из-за боли", "несколько", "Сон / Работа / Спорт / Общение", "1 / 1 / 2 / 1", "1,0", "—"],
        ["Q7", "Комментарий", "текст", "свободный ответ", "—", "—", "не участвует"],
    ],
    [1.1, 4.9, 2.4, 4.3, 2.2, 1.3, 2.2],
    cap="Вопросы учебной анкеты",
    size=8.4,
)
add_callout(
    "Про обратный пункт Q3",
    "Обратное кодирование шкалы включается для вопроса Q3 в правой панели: «Расширенные функции» → «Обратный пункт». "
    "Движок считает такой ответ как `минимум + максимум − ответ`; в поле вопроса это `reverseScore`.",
)

h2("6.2 Настройки опроса")
add_table(
    ["Настройка", "Значение", "Почему так"],
    [
        ["Режим расчёта", "Суммирование", "Проще всего проверить вручную; коэффициенты здесь не работают"],
        ["Коэффициенты", "1,0 / 1,5 / 1,0 / 2,0 / 1,0 / 1,0", "Понадобятся для режима «Взвешенное» в разделе 7"],
        ["Нормировка", "включена, 0–40 → 0–100", "Сумма лежит в 0–40, а пороги заданы в процентах"],
        ["Субшкалы", "«Симптомы» (Q1–Q3) и «Ограничения» (Q4–Q6), коэффициент 1", "Показать расчёт по группам"],
        ["Пороги", "0–33 «Низкий», 34–66 «Средний», 67–100 «Высокий»", "Целые границы без пересечений"],
        ["Пропуски", "Игнорировать", "Учебный сценарий; остальные политики разобраны в 7.8"],
    ],
    [3.6, 6.4, 6.6],
    cap="Конфигурация примера",
)

h2("6.3 Теоретические границы")
add_table(
    ["Режим", "Минимум", "Максимум", "Как получен максимум"],
    [
        ["Суммирование", "0", "40", "10 + 10 + 10 + 3 + 2 + (1+1+2+1)"],
        ["Взвешенное", "0", "48", "10×1 + 10×1,5 + 10×1 + 3×2 + 2×1 + 5×1"],
        ["Среднее", "0", "6,67", "40 / 6"],
        ["Взвешенное среднее", "0", "6,40", "48 / (1 + 1,5 + 1 + 2 + 1 + 1)"],
        ["Своя формула `Q1 + Q2*0.5 + Q4`", "0", "21", "10 + 10×0,5 + 3×2"],
    ],
    [6.2, 2.4, 2.4, 5.6],
    cap="Границы итога по режимам",
    size=9,
)

# ================================================================ 7
h1("7. Сквозной расчёт: все числа примера")

lead(
    "Ниже — одно тестовое прохождение, посчитанное движком. Все числа в таблицах совпадают с тем, "
    "что показывает предпросмотр: расчёт пересчитан запуском scoring-engine.js."
)

h2("7.1 Ответы тестового прохождения")
add_table(
    ["Вопрос", "Ответ", "Что это даёт"],
    [
        ["Q1", "6", "Шкала: балл равен ответу"],
        ["Q2", "4", "Шкала: балл равен ответу"],
        ["Q3", "8", "Обратный пункт: 0 + 10 − 8 = 2"],
        ["Q4", "«Часто»", "Вес варианта 2"],
        ["Q5", "«Да»", "Вес варианта 2"],
        ["Q6", "«Сон», «Работа»", "1 + 1 = 2"],
        ["Q7", "«…»", "Свободный текст: не участвует"],
    ],
    [2.4, 5.2, 9.0],
    cap="Ответы пользователя",
)

h2("7.2 Шаг 1. Баллы вопросов")
add_table(
    ["Вопрос", "raw", "Коэф.", "weighted", "Пояснение"],
    [
        ["Q1", "6", "1,0", "6,0", "6 × 1,0"],
        ["Q2", "4", "1,5", "6,0", "4 × 1,5"],
        ["Q3", "2", "1,0", "2,0", "обратный пункт: 10 − 8"],
        ["Q4", "2", "2,0", "4,0", "вес «Часто» = 2; 2 × 2,0"],
        ["Q5", "2", "1,0", "2,0", "вес «Да» = 2"],
        ["Q6", "2", "1,0", "2,0", "веса «Сон» и «Работа» = 1 + 1"],
        ["Q7", "—", "—", "—", "текст не участвует"],
    ],
    [2.0, 2.0, 2.0, 2.4, 8.2],
    cap="Баллы вопросов до формулы",
    size=9,
)

h2("7.3 Шаг 2. Итог по режимам")
add_table(
    ["Режим", "Вычисление", "Итог", "Комментарий"],
    [
        ["Суммирование", "6 + 4 + 2 + 2 + 2 + 2", "18,00", "Коэффициенты не применяются"],
        ["Взвешенное", "6 + 6 + 2 + 4 + 2 + 2", "22,00", "Каждый балл умножен на коэффициент"],
        ["Среднее", "18 / 6", "3,00", "Делится на число отвеченных вопросов"],
        ["Взвешенное среднее", "22 / 7,5", "2,93", "Делится на сумму коэффициентов (1+1,5+1+2+1+1)"],
        ["Своя формула `Q1 + Q2*0.5 + Q4`", "6 + 6×0,5 + 4", "13,00", "Внутри формулы `Qn` — уже с коэффициентом"],
    ],
    [6.0, 5.0, 2.6, 3.0],
    cap="Итог в разных режимах",
    size=8.8,
)
p(
    "Обратите внимание на собственную формулу: `Q2` подставился как 6, а не 4, потому что в формуле используются баллы "
    "с коэффициентом. Если нужен «сырой» балл, коэффициент вопроса надо выставить в 1.",
)

h2("7.4 Шаг 3. Нормировка")
p("Для режима «Суммирование» исходный диапазон 0–40, целевой 0–100:")
add_code(
    "normalized = 0 + (18 - 0) * (100 - 0) / (40 - 0) = 45,00"
)
add_table(
    ["Режим", "Итог", "Правильный исходный диапазон", "Итог в шкале 0–100", "Если оставить 0–40 по умолчанию"],
    [
        ["Суммирование", "18,00", "0–40", "45,00", "45,00"],
        ["Взвешенное", "22,00", "0–48", "45,83", "55,00 — завышено на 10 пунктов"],
        ["Среднее", "3,00", "0–6,67", "45,00", "7,50 — почти в десять раз ниже"],
        ["Собственная формула", "13,00", "0–21", "61,90", "32,50 — ниже вдвое"],
    ],
    [4.0, 2.2, 3.8, 3.2, 3.4],
    cap="Нормировка в зависимости от режима",
    size=8.4,
)
p(
    "Главный вывод: **исходный диапазон — часть настройки режима**, а не константа. При смене режима или коэффициентов "
    "его нужно пересчитывать, иначе проценты будут неверными при формально успешном расчёте."
)

h2("7.5 Шаг 4. Порог")
p(
    "Нормированный итог 45,00 сравнивается с порогами по порядку: 0–33 — не подходит, 34–66 — подходит. "
    "Пользователь увидит «Средний уровень» и текст «Умеренная выраженность»."
)
add_table(
    ["Итог", "Порог", "Интерпретация"],
    [
        ["45,00", "34–66 «Средний уровень»", "«Умеренная выраженность»"],
        ["18,00 (нормировка выключена)", "0–33 «Низкий уровень»", "Неверная интерпретация: 18 из 40 — это середина шкалы"],
    ],
    [5.2, 5.2, 6.2],
    cap="Подбор порога",
    size=9,
)

h2("7.6 Шаг 5. Субшкалы")
add_table(
    ["Субшкала", "Вопросы", "raw", "Коэф. субшкалы", "score", "Заполнено"],
    [
        ["Симптомы", "Q1, Q2, Q3", "6 + 4 + 2 = 12", "1", "12,00", "3 / 3"],
        ["Ограничения", "Q4, Q5, Q6", "2 + 2 + 2 = 6", "1", "6,00", "3 / 3"],
    ],
    [3.4, 4.0, 4.4, 2.6, 2.4, 2.2],
    cap="Субшкалы примера",
    size=9,
)
p(
    "Субшкалы считаются по сырым баллам вопросов (коэффициенты вопросов в них не работают) и не влияют на общий итог. "
    "Если бы у субшкалы был коэффициент 2, «Симптомы» показали бы 24,00, а общий итог остался бы 18,00. "
    "Нормировка и пороги субшкал в интерфейсе не настраиваются; через данные они дали бы 40,00 и 60,00 по шкале 0–100."
)

h2("7.7 Шаг 6. Что видит пользователь")
p(
    "В карточке результата: «Итоговый балл» 45.00, плашка «Средний уровень» с текстом, ниже — «Симптомы 12.00» и "
    "«Ограничения 6.00». В детализации — «Учтено ответов: 6 из 6 · Пропуски: игнорировать пропуски» и построчный вклад вопросов: "
    "у Q2 «Исходный балл: 4.00 · с коэффициентом: 6.00». Результат не сохраняется."
)

h2("7.8 Шаг 7. Пропуски: как меняется результат")
p("Возьмём то же прохождение, но без ответа на Q4 и посмотрим на три политики.")
add_table(
    ["Политика", "Сумма", "Норм. 0–40 → 0–100", "Порог", "Среднее", "Что видит пользователь"],
    [
        ["Игнорировать", "16,00", "40,00", "Средний", "3,20", "Балл и интерпретацию"],
        ["Считать как 0", "16,00", "40,00", "Средний", "2,67", "Балл и интерпретацию"],
        ["Требовать все", "—", "—", "—", "—", "«Недостаточно ответов», итог скрыт"],
    ],
    [3.4, 2.2, 3.6, 2.0, 2.4, 4.8],
    cap="Один и тот же пропуск при разных политиках",
    size=8.6,
)
p(
    "Для суммы разницы между «игнорировать» и «считать как 0» нет: пропущенный вопрос не добавляет ничего ни там, ни там. "
    "Разница видна в среднем (3,20 против 2,67) и в собственной формуле. Если пропустить ещё и Q5, сумма станет 13,00, "
    "а нормированный итог — 32,50, то есть «Низкий уровень»."
)

h2("7.9 Пример настроек вариантов")
p("Для Q4 (частота ограничений) веса заданы как 0 / 1 / 2 / 3. Посмотрим, что меняют остальные настройки вариантов.")
add_table(
    ["Настройка", "Как задано", "Результат для ответа «Никогда»", "Комментарий"],
    [
        ["Только веса", "0 / 1 / 2 / 3", "0", "Ответ не даёт баллов"],
        ["Reverse на «Никогда»", "0 / 1 / 2 / 3, Reverse у первого", "3", "0 + 3 − 0 = 3"],
        ["Reverse на «Постоянно»", "0 / 1 / 2 / 3, Reverse у последнего", "0", "0 + 3 − 3 = 0"],
        ["Скрытие «Никогда»", "скрыт", "вариант недоступен", "На балл не влияет, только на показ"],
        ["Условие «если Q5 = Да»", "показывать при Q5 = «Да»", "зависит от Q5", "При Q5 = «Нет» вариант скрыт"],
    ],
    [4.2, 5.4, 4.4, 2.8],
    cap="Влияние настроек вариантов на ответ",
    size=8.6,
)
p(
    "Для множественного Q6 балл равен сумме весов выбранных вариантов: «Сон» + «Работа» = 2, «Спорт» + «Общение» = 3, "
    "все четыре = 5. Именно поэтому в исходном максимуме суммы стоит 40, а не 39: учитывается максимально возможный набор."
)

h2("7.10 Итоговая сверка")
add_table(
    ["Показатель", "Значение", "Где проверить в интерфейсе"],
    [
        ["Баллы вопросов", "6 / 4 / 2 / 2 / 2 / 2", "Детализация расчёта → вклад вопросов"],
        ["Итог (сумма)", "18,00", "Виден в детализации как сумма без коэффициентов"],
        ["Нормированный итог", "45,00", "«Итоговый балл» в карточке"],
        ["Порог", "«Средний уровень»", "Плашка под итогом"],
        ["Субшкалы", "12,00 и 6,00", "Список субшкал в карточке"],
        ["Учтено ответов", "6 из 6", "Строка «Учтено ответов» в детализации"],
    ],
    [4.6, 5.4, 6.6],
    cap="Что с чем сверять",
)

# ================================================================ 8
h1("8. Сообщения об ошибках: что означает и что делать")

lead(
    "Проверка конфигурации и расчёт говорят разными сообщениями. Первая таблица — ошибки и предупреждения проверки "
    "(они видны в блоке «Проверка медицинской методики» и блокируют публикацию, если это ошибка). "
    "Вторая — сообщения, которые появляются в карточке результата."
)

h2("8.1 Проверка конфигурации")
add_table(
    ["Уровень", "Сообщение (кратко)", "Что означает и что делать"],
    [
        ["Ошибка", "В опросе нет вопросов для подсчёта", "Анкета пуста. Добавьте вопросы или выключите подсчёт."],
        ["Ошибка", "Нет ни одного вопроса с настроенным оцениванием", "Все вопросы текстовые или с нулевыми весами. Добавьте шкалу или выбор, задайте веса либо выключите подсчёт."],
        ["Ошибка", "Неизвестный режим подсчёта", "В данных оказался режим вне списка. Переключите карточку режима."],
        ["Ошибка", "У вопроса отсутствует ID / ID повторяется", "Повреждённые данные. Обычно помогает пересохранение опроса."],
        ["Ошибка", "Некорректный коэффициент / отрицательный коэффициент", "Коэффициент не число или меньше нуля. Поставьте 0 или больше."],
        ["Ошибка", "Тип вопроса нельзя автоматически оценивать", "Текстовый вопрос помечен как участвующий. Такой флаг ставится только правкой данных — в интерфейсе его нет."],
        ["Ошибка", "Некорректный вес варианта", "В весе текст вместо числа. Исправьте в «Настройках вариантов»."],
        ["Ошибка", "Вес варианта не может быть отрицательным", "Уберите минус: отрицательные веса запрещены, как и отрицательный коэффициент вопроса."],
        ["Ошибка", "Не для всех вариантов заданы веса", "Заполните веса у всех вариантов, включая нейтральный (0)."],
        ["Предупреждение", "Все веса вариантов равны нулю", "Вопрос исключён из подсчёта. Задайте баллы, если он должен влиять на результат."],
        ["Ошибка", "Минимум больше максимума", "Проверьте диапазон шкалы, Лайкерта или числового вопроса."],
        ["Ошибка", "Должно быть не менее двух вариантов", "У выбора остался один вариант. Добавьте второй."],
        ["Ошибка", "Формула: … / ссылка на отсутствующий вопрос", "Синтаксис или номер `Qn`. Исправьте формулу."],
        ["Ошибка", "Исходный/целевой диапазон задан некорректно", "Пустые, нечисловые или равные границы нормировки."],
        ["Предупреждение", "Субшкала не содержит вопросов", "Либо добавьте вопросы, либо удалите субшкалу."],
        ["Ошибка", "Субшкала ссылается на отсутствующий вопрос", "Вопрос удалили, ссылка осталась. Пересоберите состав."],
        ["Ошибка", "Порог: границы некорректны / минимум больше максимума", "Исправьте числа в пороге."],
        ["Ошибка", "Диапазоны порогов пересекаются", "Соседние диапазоны делят границу. Сделайте 33 и 34 вместо 33 и 33."],
        ["Предупреждение", "Права на использование не подтверждены", "Укажите статус прав в профиле методики."],
        ["Предупреждение", "Не указан источник", "Добавьте ссылку на руководство в профиле методики."],
        ["Предупреждение", "Число вопросов не совпадает с профилем", "Проверьте версию методики и состав пунктов."],
        ["Подсказка", "Не задана политика пропусков", "Выберите политику в блоке «Пропущенные ответы» осознанно."],
    ],
    [2.6, 5.6, 8.4],
    cap="Ошибки и предупреждения проверки",
    size=8.4,
)

h2("8.2 Сообщения в карточке результата")
add_table(
    ["Сообщение", "Причина", "Что делать"],
    [
        ["В опросе нет вопросов с настроенным подсчётом баллов", "Все вопросы текстовые, исключены или имеют нулевые веса", "Добавьте оцениваемый вопрос, задайте веса или выключите подсчёт"],
        ["Для выбранного варианта не задан корректный вес", "У выбранного варианта пустой или текстовый вес", "Заполните вес этого варианта"],
        ["Для одного или нескольких выбранных вариантов не найден балл", "Ответ не совпадает ни с одним вариантом", "Проверьте историю прохождения и веса"],
        ["Ответ должен быть в диапазоне X–Y", "Ответ вне границ вопроса, которые заданы в его настройках", "Проверьте «Минимум/Максимум» или диапазон шкалы"],
        ["Деление на ноль", "Знаменатель формулы равен нулю", "Добавьте `+1` или используйте «требовать все ответы»"],
        ["Нельзя рассчитать пользовательскую формулу: нет ответа на Qn", "Политика «игнорировать» и пропуск в формуле", "Выберите «считать как 0» или обеспечьте ответы"],
        ["Неверно задан диапазон нормировки", "`rawMin = rawMax`", "Разведите границы; для константы нормировка не нужна"],
        ["Субшкала «…»: неверный диапазон нормировки", "Ошибка в нормировке субшкалы (данные)", "Исправьте `scale.normalization`"],
    ],
    [6.2, 5.2, 5.2],
    cap="Сообщения расчёта",
    size=8.4,
)

# ================================================================ 9
h1("9. Что исправлено и что осталось")

lead(
    "При подготовке этого документа нашлись места, где интерфейс и расчёт расходились. В текущей версии они исправлены. "
    "Ниже — список изменений и то, что сознательно осталось как есть: часть ограничений требует решения на уровне модели "
    "данных или большого редизайна, а не точечной правки."
)

h2("9.1 Что исправлено")
add_table(
    ["Было", "Стало"],
    [
        [
            "Тумблер «Считать баллы» не отключал расчёт: в предпросмотре появлялся балл",
            "Выключенный подсчёт действительно не считает: предпросмотр завершается обычной карточкой без балла и интерпретации",
        ],
        [
            "Веса вариантов по умолчанию 0 блокировали публикацию любого опроса с выбором",
            "Вопрос со всеми нулевыми весами не участвует в подсчёте; проверка даёт предупреждение, публикация проходит, если в опросе есть хотя бы один настроенный вопрос",
        ],
        [
            "Числовой вопрос с пустыми «Минимум/Максимум» молча ограничивался 0–10",
            "Границы числового вопроса проверяются только если они действительно заданы",
        ],
        [
            "Отрицательный вес варианта принимался без проверки",
            "Отрицательный вес варианта — ошибка проверки, как и отрицательный коэффициент вопроса",
        ],
        [
            "Подпись коэффициента говорила только про «Взвешенное»",
            "Подпись уточнена: коэффициент влияет в «Взвешенном» режиме и в своей формуле",
        ],
        [
            "Режим «взвешенное среднее» был только в данных",
            "Добавлена пятая карточка режима «Взвешенное среднее»",
        ],
        [
            "Обратный пункт шкалы (`reverseScore`) нельзя было включить",
            "В «Расширенных функциях» появился переключатель «Обратный пункт» для шкалы и Лайкерта",
        ],
        [
            "Вопрос нельзя было исключить из подсчёта",
            "В «Расширенных функциях» появился переключатель «Учитывать в подсчёте»",
        ],
        [
            "Режим субшкалы задавался только в данных",
            "В карточке субшкалы появился выбор режима: сумма, среднее, взвешенное среднее",
        ],
        [
            "Перестановка вариантов не переносила правила «Условия»",
            "Правило видимости переезжает вместе со своим вариантом",
        ],
        [
            "Диапазон субшкалы считался от 0 и по одному варианту множественного выбора",
            "Диапазон учитывает минимум и максимум вопросов, сумму положительных весов, а без максимума показывает «?»",
        ],
        [
            "Поле «Метод» нормировки ничего не меняло",
            "Поле убрано из интерфейса; пересчёт всегда линейный",
        ],
        [
            "«Отмена» в настройках вариантов не отменяла изменения",
            "«Отмена» возвращает варианты, веса, Reverse, скрытие и условия к состоянию на момент открытия",
        ],
        [
            "Счётчики «Субшкал» и «Порогов» в шапке диалога не обновлялись",
            "Счётчики обновляются сразу после добавления и удаления",
        ],
        [
            "Политика пропусков в детализации показывалась кодом «Метод: ignore»",
            "Показывается по-русски: «Пропуски: игнорировать пропуски»",
        ],
        [
            "Выбор методики с доменами (OAB-q, N-QoL, EQ-5D, SF-36) не переключал режим",
            "Для методик с доменами выставляется суммирование",
        ],
    ],
    [7.9, 8.7],
    cap="Исправления текущей версии",
    size=8.6,
)

h2("9.2 Что осталось осознанно")

p("**1. Коэффициенты не влияют на «Суммирование» и «Среднее»**", space_after=2)
p(
    "Это разделение режимов, а не ошибка: «Суммирование» складывает сами баллы, «Взвешенное» — баллы с коэффициентами. "
    "Если коэффициент должен работать, выбирайте «Взвешенное», «Взвешенное среднее» или свою формулу. "
    "Подпись в панели теперь предупреждает об этом заранее.",
    color=MUTED,
)

p("**2. Нормировка и пороги субшкал — только в данных**", space_after=2)
p(
    "Добавить их в карточку субшкалы означало бы расширить диалог ещё на два блока; сейчас это делается правкой JSON. "
    "Режим субшкалы уже вынесен в интерфейс.",
    color=MUTED,
)

p("**3. Границы порогов включающие**", space_after=2)
p(
    "Значение попадает в диапазон, если `min ≤ x ≤ max`. Соседние диапазоны 0–33 и 33–66 пересекаются в точке 33, "
    "и проверка считает это ошибкой. Пишите 0–33 и 34–66: это единственный однозначный способ задать соседние уровни.",
    color=MUTED,
)

p("**4. Пороги в процентах при выключенной нормировке**", space_after=2)
p(
    "Если нормировка выключена, пороги сравниваются с сырым итогом. Итог 18 из 40 при порогах 0–33 / 34–66 / 67–100 "
    "попадёт в «Низкий», хотя это середина шкалы. Проверка такую комбинацию не выявляет: движок не знает, в какой шкале "
    "задуманы пороги. Включайте нормировку или задавайте пороги в сырой шкале.",
    color=MUTED,
)

p("**5. Нормировка обрезает значения по границам**", space_after=2)
p(
    "Результат за пределами исходного диапазона не даёт ошибки, а прижимается к целевой границе. "
    "Следите, чтобы исходный максимум соответствовал выбранному режиму.",
    color=MUTED,
)

p("**6. Исторические реализации диалогов остались в коде**", space_after=2)
p(
    "Старые версии диалогов подсчёта и настроек вариантов по-прежнему лежат в файлах, хотя не вызываются. "
    "Их не удаляли: в проекте нет сборки, и удаление легко ломает совместимость со старыми сохранёнными опросами.",
    color=MUTED,
)

h2("9.3 Как проверить, что исправления работают")
add_table(
    ["Проверка", "Ожидаемый результат"],
    [
        ["Выключить «Считать баллы» и пройти предпросмотр", "В конце — карточка завершения без балла и порога"],
        ["Оставить у вопроса все веса нулями и опубликовать", "Публикация проходит, в проверке — предупреждение, вопрос не влияет на итог"],
        ["Создать числовой вопрос и ответить 12", "Ответ принимается, если границы не заданы; при максимуме 10 — отклоняется"],
        ["Включить «Обратный пункт» у шкалы 0–10 и ответить 8", "В балл идёт 2"],
        ["Переставить варианты с настроенным условием", "Условие остаётся у своего варианта"],
        ["Нажать «Отмена» после правки весов", "Веса возвращаются к значениям на момент открытия"],
        ["Выбрать «Взвешенное среднее»", "Итог = сумма с коэффициентами / сумма коэффициентов"],
    ],
    [7.6, 9.0],
    cap="Быстрая проверка исправлений",
    size=8.8,
)

# ================================================================ 10
h1("10. Чек-лист: как настроить подсчёт за десять шагов")

step(1, "Решите, нужен ли итоговый балл. Если нет — выключите «Считать баллы»: расчёт и итоговая карточка исчезнут, но публикация перестанет проверяться.")
step(2, "Задайте веса вариантов у каждого вопроса с выбором. Ноль — законный вес; вопрос, у которого все веса нулевые, просто не участвует в подсчёте.")
step(3, "Проверьте границы числовых вопросов: пустые «Минимум» и «Максимум» означают «без ограничений», а не 0–10.")
step(4, "Выберите режим расчёта. Если нужны коэффициенты — «Взвешенное», «Взвешенное среднее» или «Пользовательская», иначе они не сработают.")
step(5, "Посчитайте теоретический минимум и максимум итога именно для выбранного режима.")
step(6, "Включите нормировку и впишите эти границы; целевой диапазон возьмите из методики.")
step(7, "Задайте пороги в шкале нормированного итога и не давайте соседним диапазонам общую границу (0–33 и 34–66, а не 0–33 и 33–66).")
step(8, "Добавьте субшкалы, назначьте вопросы и проверьте коэффициенты групп.")
step(9, "Выберите политику пропусков осознанно: «игнорировать» по умолчанию — не всегда то, что нужно.")
step(10, "Нажмите «Проверить методику», пройдите предпросмотр целиком и сверьте итог с ручным расчётом. Только после этого публикуйте.")

add_callout(
    "Проверка на одном числе",
    "Самый быстрый способ поймать ошибку настройки — пройти предпросмотр с ответами, дающими круглый итог "
    "(например, все средние), и вручную пересчитать: балл вопроса, коэффициент, формулу, процент, порог. "
    "Если ручной результат расходится с карточкой, ищите ошибку в исходном диапазоне и режиме.",
)

# ================================================================ A
doc.add_page_break()
h1("Приложение A. Полная конфигурация примера в JSON")

p("Фрагмент объекта опроса из раздела 6: настройки подсчёта, вопросы и профиль методики.")
add_code(
    "{\n"
    "  \"meta\": {\n"
    "    \"scoring\": {\n"
    "      \"enabled\": true,\n"
    "      \"formulaMode\": \"sum\",\n"
    "      \"formula\": \"\",\n"
    "      \"missingPolicy\": \"ignore\",\n"
    "      \"normalization\": {\n"
    "        \"enabled\": true,\n"
    "        \"rawMin\": 0, \"rawMax\": 40,\n"
    "        \"targetMin\": 0, \"targetMax\": 100,\n"
    "        \"method\": \"linear\"\n"
    "      },\n"
    "      \"scales\": [\n"
    "        { \"id\": \"sym\", \"name\": \"Симптомы\",\n"
    "          \"questionIds\": [1, 2, 3], \"weight\": 1 },\n"
    "        { \"id\": \"lim\", \"name\": \"Ограничения\",\n"
    "          \"questionIds\": [4, 5, 6], \"weight\": 1 }\n"
    "      ],\n"
    "      \"cutoffs\": [\n"
    "        { \"min\": 0,  \"max\": 33,  \"label\": \"Низкий уровень\",\n"
    "          \"text\": \"Выраженность низкая\" },\n"
    "        { \"min\": 34, \"max\": 66,  \"label\": \"Средний уровень\",\n"
    "          \"text\": \"Умеренная выраженность\" },\n"
    "        { \"min\": 67, \"max\": 100, \"label\": \"Высокий уровень\",\n"
    "          \"text\": \"Высокая выраженность\" }\n"
    "      ]\n"
    "    }\n"
    "  },\n"
    "  \"questions\": [\n"
    "    { \"id\": 1, \"type\": \"scale\", \"scaleMin\": 0, \"scaleMax\": 10,\n"
    "      \"text\": \"Интенсивность боли за сутки\", \"scoreWeight\": 1 },\n"
    "    { \"id\": 2, \"type\": \"scale\", \"scaleMin\": 0, \"scaleMax\": 10,\n"
    "      \"text\": \"Усталость\", \"scoreWeight\": 1.5 },\n"
    "    { \"id\": 3, \"type\": \"scale\", \"scaleMin\": 0, \"scaleMax\": 10,\n"
    "      \"text\": \"Качество сна\", \"scoreWeight\": 1, \"reverseScore\": true },\n"
    "    { \"id\": 4, \"type\": \"single\",\n"
    "      \"text\": \"Как часто боль мешала работе?\",\n"
    "      \"options\": [\"Никогда\", \"Иногда\", \"Часто\", \"Постоянно\"],\n"
    "      \"optionWeights\": [0, 1, 2, 3],\n"
    "      \"optionReverse\": [false, false, false, false],\n"
    "      \"optionHidden\": [false, false, false, false],\n"
    "      \"optionVisibility\": [null, null, null, null],\n"
    "      \"scoreWeight\": 2 },\n"
    "    { \"id\": 5, \"type\": \"yesno\",\n"
    "      \"text\": \"Принимали обезболивающее сегодня?\",\n"
    "      \"options\": [\"Да\", \"Нет\"],\n"
    "      \"optionWeights\": [2, 0],\n"
    "      \"scoreWeight\": 1 },\n"
    "    { \"id\": 6, \"type\": \"multiple\",\n"
    "      \"text\": \"Что ограничено из-за боли?\",\n"
    "      \"options\": [\"Сон\", \"Работа\", \"Спорт\", \"Общение\"],\n"
    "      \"optionWeights\": [1, 1, 2, 1],\n"
    "      \"scoreWeight\": 1 },\n"
    "    { \"id\": 7, \"type\": \"text\", \"text\": \"Комментарий\" }\n"
    "  ]\n"
    "}"
)

p(
    "Обратный пункт Q3 задан полем `reverseScore`. В интерфейсе он включается переключателем «Обратный пункт» "
    "в «Расширенных функциях»; в данных это то же самое поле.",
    size=9.6,
    color=MUTED,
)

# ================================================================ B
h1("Приложение B. Что и как проверялось")

add_table(
    ["Проверка", "Результат"],
    [
        ["Встроенные тесты движка (`runTests`)", "33 из 33 пройдены"],
        ["Пересчёт примера из раздела 7", "Все значения совпали с расчётом движка: 18,00 / 22,00 / 3,00 / 2,93 / 13,00; нормировка 45,00"],
        ["Политики пропусков на примере", "Подтверждены значения 16,00; 3,20; 2,67; скрытие итога при «требовать все»"],
        ["Границы порогов", "Подтверждено пересечение соседних диапазонов и выбор первого подходящего"],
        ["Числовой вопрос", "Ответ 12 принимается без границ и отклоняется при максимуме 10"],
        ["Нулевые веса", "Вопрос исключается, итог считается по остальным, публикация не блокируется"],
        ["Отрицательный вес варианта", "Проверка выдаёт ошибку, публикация блокируется"],
        ["Выключенный подсчёт", "Расчёт не выполняется, итог отсутствует"],
        ["Интерфейс в браузере", "Не проверялся; описания интерфейса даны по исходному коду"],
    ],
    [6.4, 10.2],
    cap="Проверки и ограничения",
    size=9,
)

p(
    "Исправления проверены статически (синтаксис всех модулей, порядок подключения, ссылки) и прогоном движка. "
    "Кнопки и переключатели в реальном браузере не прокликивались — это стоит сделать при первом открытии конструктора. "
    "Перед публикацией методики сверьте расчёт с официальным руководством выбранной версии: технически корректный расчёт "
    "не подтверждает клиническую валидность.",
    size=9.6,
    color=MUTED,
)

# Неиспользуемые стили шаблона ссылаются на Courier — заменяем, чтобы не было подстановки шрифтов.
for rfonts in doc.styles.element.iter(qn("w:rFonts")):
    for attr in ("w:ascii", "w:hAnsi", "w:cs", "w:eastAsia"):
        if rfonts.get(qn(attr)) == "Courier":
            rfonts.set(qn(attr), "Consolas")

doc.core_properties.title = "Подсчёт баллов и настройки вариантов — полное описание полей и пример расчёта"
doc.core_properties.author = "HealthDiary Constructor"
doc.core_properties.subject = "Инструкция по настройке подсчёта баллов в конструкторе опросов"
doc.core_properties.keywords = "скоринг, подсчёт баллов, настройки вариантов, HealthDiary"

doc.save(OUT)
print("saved:", OUT)
