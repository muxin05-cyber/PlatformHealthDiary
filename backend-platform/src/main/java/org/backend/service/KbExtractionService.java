package org.backend.service;

import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Извлечение текста и структуры из загруженного документа.
 *
 * Разбор идёт в память и без OCR: приложение принимает PDF только с текстовым
 * слоем, DOCX (Word 2007+, OOXML) и простой текст в UTF-8. Сканы, фотографии
 * страниц, старый формат .doc и кодировки Windows-1251 отклоняются с понятным
 * сообщением — это ограничение названо в перечне ограничений
 * ({@code GET /api/kb/formats}) и здесь же проверяется.
 *
 * Результат — не «просто текст», а сегменты с путём раздела и страницей: без
 * них чанк нельзя процитировать ({@code [chunk …#3.2, с. 7]}), а ответ
 * Советчика нельзя проверить по документу. Заголовки определяются по стилям
 * Word, по разметке Markdown и по нумерации вида «3.2 Название» в PDF.
 */
@Service
public class KbExtractionService {

    /** Один кусок текста подряд идущего раздела (страница известна только у PDF). */
    public record Segment(String headingPath, Integer page, String text) {
    }

    /** Разобранный документ: сегменты, число страниц и короткая сводка разбора. */
    public record Extracted(List<Segment> segments, int pageCount, String note) {
    }

    /** Ограничение на объём текста: 20 МБ PDF иначе надолго занимают память. */
    private static final int MAX_TEXT_CHARS = 3_000_000;

    /**
     * Верхний предел страниц PDF (аудит P1-3). Методика на 300+ страниц — это
     * не документ к опросу; без предела PDFBox вытаскивал бы текст всех
     * страниц в память. Проверяется до извлечения текста.
     */
    private static final int MAX_PDF_PAGES = 300;

    /**
     * Защита от zip-бомбы в DOCX (аудит P1-3): пределы POI глобальные
     * (статические), поэтому ставятся один раз при загрузке класса.
     *
     * <ul>
     *   <li>{@link #MAX_ZIP_ENTRY_BYTES} — максимальный размер одной записи
     *       архива после распаковки (50 МБ);</li>
     *   <li>{@link #MAX_ZIP_TEXT_BYTES} — общий предел текста XMLBeans
     *       (200 МБ);</li>
     *   <li>{@link #MIN_INFLATE_RATIO} — минимальное отношение «распакованное /
     *       сжатое» (1/100): обычный DOCX сжимается в разы, бомба — в тысячи.</li>
     * </ul>
     */
    private static final long MAX_ZIP_ENTRY_BYTES = 50L * 1024 * 1024;
    private static final long MAX_ZIP_TEXT_BYTES = 200L * 1024 * 1024;
    private static final double MIN_INFLATE_RATIO = 0.01;

    static {
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxEntrySize(MAX_ZIP_ENTRY_BYTES);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxTextSize(MAX_ZIP_TEXT_BYTES);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(MIN_INFLATE_RATIO);
    }

    /**
     * Минимум знаков на страницу, чтобы считать, что у PDF есть текстовый слой.
     * Скан даёт либо пустые страницы, либо мусор из нескольких символов.
     */
    private static final int MIN_CHARS_PER_PAGE = 80;

    /** «3.2 Название» — нумерованный заголовок; группа 1 — номер, 2 — текст. */
    private static final Pattern NUMBERED_HEADING =
            Pattern.compile("^(\\d{1,2}(?:\\.\\d{1,2}){0,3})\\.?[)\\s]\\s*(.{1,120})$");

    /** Заголовок PDF без нумерации: короткая строка капсом. */
    private static final Pattern CAPS_HEADING = Pattern.compile("^[А-ЯЁA-Z0-9 ,.()\\-—:]{4,70}$");

    /**
     * Разбирает содержимое файла.
     *
     * @param extractor  значение {@code helper.kb_file_formats.extractor}:
     *                   {@code pdf}, {@code docx} или {@code text}
     * @param bytes      содержимое файла
     * @param fileName   исходное имя — только для сообщений об ошибке
     * @return сегменты с путями разделов и сводка разбора
     */
    public Extracted extract(String extractor, byte[] bytes, String fileName) {
        if ("pdf".equals(extractor)) {
            return extractPdf(bytes, fileName);
        }
        if ("docx".equals(extractor)) {
            return extractDocx(bytes, fileName);
        }
        if ("text".equals(extractor)) {
            return extractPlainText(bytes, fileName);
        }

        // extractor приходит из БД, а не от клиента, поэтому «неизвестный»
        // здесь означает ошибку конфигурации, а не пользовательский ввод.
        throw ApiErrors.internal("Неизвестный способ разбора документа: " + extractor);
    }

    // ------------------------------------------------------------------ PDF

    private Extracted extractPdf(byte[] bytes, String fileName) {
        try (PDDocument document = PDDocument.load(bytes)) {
            int pageCount = document.getNumberOfPages();

            // Аудит P1-3: PDFBox читает текст страница за страницей, поэтому
            // предел страниц проверяется до первой страницы, а не после того,
            // как тысяча страниц уже оказалась в памяти.
            requirePageLimit(pageCount, fileName);

            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);

            HeadingTracker headings = new HeadingTracker();
            List<Segment> segments = new ArrayList<>();
            int characters = 0;

            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document);

                characters += countMeaningful(pageText);

                // Предел объёма проверяется по ходу разбора, а не после: иначе
                // PDF в 20 МБ с мусорным текстовым слоем успел бы накопить в
                // памяти все страницы, прежде чем сервер сказал «слишком много».
                requireNotTooLarge(characters, fileName);

                collectLines(pageText.lines(), page, headings, segments);
            }

            requireTextLayer(characters, pageCount, fileName);
            requireNotEmpty(segments, fileName);

            String note = "PDF: " + pageCount + " " + pagesWord(pageCount)
                    + ", текстовый слой найден (" + characters + " знаков)";

            return new Extracted(segments, pageCount, note);
        } catch (InvalidPasswordException e) {
            throw ApiErrors.unprocessableEntity("PDF защищён паролем: снять защиту и загрузить снова");
        } catch (IOException e) {
            throw ApiErrors.unprocessableEntity("Не удалось прочитать PDF: файл повреждён или это не PDF");
        } catch (RuntimeException e) {
            // PDFBox на битых файлах бросает не только IOException, но и свои
            // RuntimeException (COSVisitorException и подобные). Раньше они
            // доходили до общего обработчика и превращались в 500 «Внутренняя
            // ошибка сервера», хотя виноват файл. Собственные отказы разбора
            // («нет текстового слоя», «слишком большой») уже содержат верную
            // причину — не подменяем их, как и в DOCX-ветке.
            if (e instanceof ApiException own) {
                throw own;
            }

            throw ApiErrors.unprocessableEntity("Не удалось прочитать PDF: файл повреждён или это не PDF");
        }
    }

    /**
     * Проверка «PDF без текстового слоя». OCR на сервере нет, поэтому скан
     * нужно отклонить сразу и объяснить причину, а не сохранять пустой документ.
     */
    private void requireTextLayer(int characters, int pageCount, String fileName) {
        int pages = Math.max(1, pageCount);

        if (characters < MIN_CHARS_PER_PAGE * pages) {
            throw ApiErrors.unprocessableEntity(
                    "В PDF нет текстового слоя: это скан или фотографии страниц («"
                            + fileName + "», " + pageCount + " " + pagesWord(pageCount)
                            + ", " + characters + " знаков). OCR не поддерживается — "
                            + "загрузите PDF с текстом, DOCX или TXT/MD"
            );
        }
    }

    private void requireNotTooLarge(int characters, String fileName) {
        if (characters > MAX_TEXT_CHARS) {
            throw ApiErrors.unprocessableEntity(
                    "Документ слишком большой для разбора («" + fileName + "»: "
                            + characters + " знаков, предел " + MAX_TEXT_CHARS + "). "
                            + "Разделите методику на части"
            );
        }
    }

    /** Предел страниц PDF: 422 с понятным текстом, а не долгий разбор (аудит P1-3). */
    private void requirePageLimit(int pageCount, String fileName) {
        if (pageCount > MAX_PDF_PAGES) {
            throw ApiErrors.unprocessableEntity(
                    "PDF слишком большой для разбора («" + fileName + "»: " + pageCount + " "
                            + pagesWord(pageCount) + ", предел " + MAX_PDF_PAGES + "). "
                            + "Разделите методику на части"
            );
        }
    }

    private void requireNotEmpty(List<Segment> segments, String fileName) {
        for (Segment segment : segments) {
            if (!segment.text().isBlank()) {
                return;
            }
        }

        throw ApiErrors.unprocessableEntity("В документе не найден текст («" + fileName + "»): нечего нарезать на чанки");
    }

    // ----------------------------------------------------------------- DOCX

    private Extracted extractDocx(byte[] bytes, String fileName) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            HeadingTracker headings = new HeadingTracker();
            List<Segment> segments = new ArrayList<>();
            StringBuilder current = new StringBuilder();

            /*
             * Объём считается по ходу разбора (аудит P1-3): раньше предел
             * проверялся после того, как весь текст уже был в памяти, и
             * распакованный DOCX успевал её занять. Заодно это ловит
             * документ, который после распаковки во много раз больше
             * сжатого (zip-бомба), — второй рубеж после ZipSecureFile.
             */
            int characters = 0;

            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = normalize(paragraph.getText());
                    if (text.isEmpty()) {
                        continue;
                    }

                    characters += countMeaningful(text);
                    requireNotTooLarge(characters, fileName);

                    int level = headingLevel(paragraph);
                    if (level > 0) {
                        flush(current, headings, null, segments);
                        headings.accept(level, text);
                        continue;
                    }

                    appendLine(current, text);
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String cellText = normalize(cell.getText());
                            if (!cellText.isEmpty()) {
                                cells.add(cellText.replace('\n', ' '));
                            }
                        }
                        if (!cells.isEmpty()) {
                            String line = String.join(" | ", cells);
                            characters += countMeaningful(line);
                            requireNotTooLarge(characters, fileName);
                            appendLine(current, line);
                        }
                    }
                }
            }

            flush(current, headings, null, segments);

            requireNotEmpty(segments, fileName);

            String note = "DOCX: " + characters + " знаков, разделов: " + headings.count();

            return new Extracted(segments, 0, note);
        } catch (IOException | RuntimeException e) {
            // Старый .doc (бинарный OLE2) и повреждённые файлы приходят сюда:
            // POI на них бросает разные исключения, смысл ответа один. Но
            // собственные отказы разбора («нет текста», «слишком большой»)
            // уже содержат верную причину — не подменяем их.
            if (e instanceof ApiException own) {
                throw own;
            }

            // Zip-бомба: POI отказывается читать архив с аномальным
            // отношением распакованного к сжатому. Это не «битый файл»,
            // а превышение объёма — и текст должен говорить именно об этом.
            if (mentionsZipBomb(e)) {
                throw ApiErrors.unprocessableEntity(
                        "Документ слишком большой для разбора («" + fileName + "»): "
                                + "распакованное содержимое превышает предел"
                );
            }

            throw ApiErrors.unprocessableEntity(
                    "Не удалось прочитать DOCX: файл повреждён или сохранён в старом формате .doc. "
                            + "Нужен Word 2007 и новее"
            );
        }
    }

    /**
     * Признак отказа POI по объёму, а не по формату: сообщения ZipSecureFile
     * начинаются с «Zip bomb detected!» / «The file would exceed...».
     */
    private static boolean mentionsZipBomb(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message == null) {
                continue;
            }

            String lower = message.toLowerCase(java.util.Locale.ROOT);

            if (lower.contains("zip bomb")
                    || lower.contains("would exceed")
                    || lower.contains("too large")) {
                return true;
            }
        }

        return false;
    }

    /**
     * Уровень заголовка по стилю Word: {@code Heading1…Heading6},
     * {@code Title}, либо числовой стиль {@code 1…6}.
     *
     * @return 1–6 для заголовка, 0 для обычного абзаца
     */
    private int headingLevel(XWPFParagraph paragraph) {
        String style = paragraph.getStyle();
        if (style == null || style.isBlank()) {
            return 0;
        }

        String normalized = style.replace(" ", "").toLowerCase(java.util.Locale.ROOT);

        if (normalized.equals("title")) {
            return 1;
        }
        if (normalized.startsWith("heading")) {
            String digits = normalized.substring("heading".length());
            return parseIntLevel(digits);
        }
        if (normalized.length() == 1 && Character.isDigit(normalized.charAt(0))) {
            return parseIntLevel(normalized);
        }

        return 0;
    }

    private int parseIntLevel(String digits) {
        if (digits.isEmpty() || digits.length() > 1) {
            return 0;
        }
        int level = digits.charAt(0) - '0';
        return level >= 1 && level <= 6 ? level : 0;
    }

    // ------------------------------------------------------------- TXT / MD

    private Extracted extractPlainText(byte[] bytes, String fileName) {
        String text = decodeUtf8(bytes, fileName);

        // BOM в начале файла — не текст документа.
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }

        HeadingTracker headings = new HeadingTracker();
        List<Segment> segments = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String line : text.lines().toList()) {
            String trimmed = line.strip();
            int level = markdownHeadingLevel(trimmed);

            if (level > 0) {
                flush(current, headings, null, segments);
                headings.accept(level, stripMarkdownHeading(trimmed));
                continue;
            }

            // В TXT структуры нет: строка «1. Проверить давление» одинаково
            // похожа и на заголовок, и на пункт списка, поэтому разметкой
            // считаем только Markdown, а не нумерацию.
            appendLine(current, line);
        }

        flush(current, headings, null, segments);

        int characters = countMeaningful(text);
        requireNotTooLarge(characters, fileName);
        requireNotEmpty(segments, fileName);

        String note = "Текст UTF-8: " + characters + " знаков, разделов: " + headings.count();

        return new Extracted(segments, 0, note);
    }

    /** Строгий декодер: Windows-1251 и другие кодировки — явная ошибка. */
    private String decodeUtf8(byte[] bytes, String fileName) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);

        try {
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw ApiErrors.unprocessableEntity(
                    "Файл «" + fileName + "» не в кодировке UTF-8. Сохраните текст в UTF-8 "
                            + "(Windows-1251 и другие кодировки не поддерживаются)"
            );
        }
    }

    /** {@code # Заголовок} → 1, {@code ###### } → 6, иначе 0. */
    private int markdownHeadingLevel(String line) {
        int hashes = 0;
        while (hashes < line.length() && line.charAt(hashes) == '#') {
            hashes++;
        }

        if (hashes == 0 || hashes > 6) {
            return 0;
        }
        if (hashes == line.length() || line.charAt(hashes) != ' ') {
            return 0;
        }
        return hashes;
    }

    private String stripMarkdownHeading(String line) {
        int start = 0;
        while (start < line.length() && line.charAt(start) == '#') {
            start++;
        }

        String title = line.substring(start).strip();
        while (title.endsWith("#")) {
            title = title.substring(0, title.length() - 1).strip();
        }
        return title;
    }

    // ------------------------------------------------------- общий конвейер

    /** Разбирает страницы PDF: строки, заголовки, абзацы. */
    private void collectLines(
            java.util.stream.Stream<String> lines,
            int page,
            HeadingTracker headings,
            List<Segment> segments
    ) {
        StringBuilder current = new StringBuilder();

        for (String line : lines.toList()) {
            String trimmed = line.strip();

            if (trimmed.isEmpty()) {
                appendLine(current, "");
                continue;
            }

            int numbered = numberedHeadingLevel(trimmed);
            if (numbered > 0) {
                flush(current, headings, page, segments);
                headings.accept(Math.min(6, numbered), trimmed);
                continue;
            }

            if (isCapsHeading(trimmed)) {
                flush(current, headings, page, segments);
                headings.accept(1, trimmed);
                continue;
            }

            appendLine(current, line);
        }

        flush(current, headings, page, segments);
    }

    private int numberedHeadingLevel(String line) {
        if (line.length() > 120) {
            return 0;
        }

        Matcher matcher = NUMBERED_HEADING.matcher(line);
        if (!matcher.matches()) {
            return 0;
        }

        // Пункт списка в методике заканчивается на «;» или «,» — заголовок нет.
        String title = matcher.group(2).strip();
        if (title.endsWith(";") || title.endsWith(",") || title.endsWith("·")) {
            return 0;
        }

        int dots = (int) matcher.group(1).chars().filter(ch -> ch == '.').count();
        return Math.min(6, dots + 1);
    }

    private boolean isCapsHeading(String line) {
        if (line.length() < 4 || line.length() > 70 || line.endsWith(".")) {
            return false;
        }
        if (!CAPS_HEADING.matcher(line).matches()) {
            return false;
        }
        return line.chars().anyMatch(Character::isLetter);
    }

    private void appendLine(StringBuilder buffer, String line) {
        if (!buffer.isEmpty()) {
            buffer.append('\n');
        }
        buffer.append(line);
    }

    private void flush(
            StringBuilder buffer,
            HeadingTracker headings,
            Integer page,
            List<Segment> segments
    ) {
        String text = buffer.toString().strip();
        buffer.setLength(0);

        if (!text.isEmpty()) {
            segments.add(new Segment(headings.path(), page, text));
        }
    }

    private String normalize(String text) {
        return text == null ? "" : text.replace('\u00A0', ' ').strip();
    }

    /** Знаки без пробелов: по ним проверяется текстовый слой и объём. */
    private int countMeaningful(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                count++;
            }
        }
        return count;
    }

    private String pagesWord(int pages) {
        int mod10 = pages % 10;
        int mod100 = pages % 100;

        if (mod10 == 1 && mod100 != 11) {
            return "страница";
        }
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) {
            return "страницы";
        }
        return "страниц";
    }

    /** Стек заголовков: путь раздела собирается из активных уровней. */
    private static final class HeadingTracker {

        private final String[] stack = new String[6];
        private int count;

        void accept(int level, String title) {
            int index = Math.min(Math.max(level, 1), 6) - 1;

            stack[index] = title;
            for (int i = index + 1; i < stack.length; i++) {
                stack[i] = null;
            }

            count = 0;
            for (String part : stack) {
                if (part != null) {
                    count++;
                }
            }
        }

        String path() {
            List<String> parts = new ArrayList<>();
            for (String part : stack) {
                if (part != null) {
                    parts.add(part);
                }
            }
            return parts.isEmpty() ? null : String.join(" → ", parts);
        }

        int count() {
            return count;
        }
    }
}
