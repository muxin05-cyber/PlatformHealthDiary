package org.backend.service;

import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Нарезка разобранного документа на канонические чанки (§5.2).
 *
 * Правила взяты из спецификации RAG: размер 400–800 токенов, перекрытие
 * 10–15 %, разрезы по границам разделов, у каждого чанка сохраняется путь
 * раздела и страница. Чанк — единица цитирования, поэтому текст в нём не
 * пересказывается и не переписывается: только исходные символы.
 *
 * Размер считается по символам: токенизатора в проекте нет (ONNX не
 * возвращаем), поэтому 1 800 знаков ≈ 400–600 токенов русского текста —
 * оценка, а не точный подсчёт. {@code tokenCount} в чанке — та же оценка.
 */
@Component
public class KbTextChunker {

    /** Целевой размер чанка: примерно 400–600 токенов. */
    static final int TARGET_CHARS = 1800;

    /** Перекрытие с предыдущим чанком: около 14 % от целевого размера. */
    static final int OVERLAP_CHARS = 250;

    /** Ниже этого размера хвост присоединяется к предыдущему чанку. */
    private static final int MIN_TAIL_CHARS = 300;

    /**
     * Защита от документа-гиганта: 20 МБ PDF иначе дают десятки тысяч чанков.
     *
     * Почему 4000 достижимы. Один непрерывный сегмент упирается раньше в предел
     * знаков (3 000 000 в {@code KbExtractionService.MAX_TEXT_CHARS}): при шаге
     * {@link #TARGET_CHARS} минус {@link #OVERLAP_CHARS} = 1550 знаков это
     * ≈1935 чанков. Но каждый непустой сегмент режется отдельно и даёт минимум
     * один чанк, а сегментов столько же, сколько разделов: документ из тысяч
     * коротких разделов (частые заголовки в PDF/Markdown) упирается в этот
     * предел раньше, чем в лимит знаков. Две проверки не дублируют друг друга:
     * та — про объём текста, эта — про дробность нарезки.
     */
    static final int MAX_CHUNKS = 4000;

    /** Готовый чанк: путь раздела, страница, текст и оценка объёма. */
    public record Chunk(String headingPath, Integer page, String text, int tokenCount) {
    }

    /**
     * Режет сегменты на чанки, сохраняя провенанс.
     *
     * @throws ApiException 422, если документ даёт слишком много чанков
     */
    public List<Chunk> chunk(List<KbExtractionService.Segment> segments) {
        List<Chunk> chunks = new ArrayList<>();

        for (KbExtractionService.Segment segment : segments) {
            String text = segment.text().strip();
            if (text.isEmpty()) {
                continue;
            }

            if (text.length() <= TARGET_CHARS) {
                chunks.add(toChunk(text, segment));
            } else {
                chunks.addAll(splitLongSegment(text, segment));
            }

            if (chunks.size() > MAX_CHUNKS) {
                throw ApiErrors.unprocessableEntity(
                        "Документ слишком большой: больше " + MAX_CHUNKS
                                + " фрагментов. Разделите методику на части"
                );
            }
        }

        if (chunks.isEmpty()) {
            throw ApiErrors.unprocessableEntity("В документе не найден текст: нарезать на чанки нечего");
        }

        return chunks;
    }

    private List<Chunk> splitLongSegment(String text, KbExtractionService.Segment segment) {
        List<Chunk> result = new ArrayList<>();
        int start = 0;

        while (start < text.length()) {
            int end = Math.min(start + TARGET_CHARS, text.length());

            if (end < text.length()) {
                end = cutPoint(text, start, end);
            }

            String piece = text.substring(start, end).strip();
            if (!piece.isEmpty()) {
                // Хвост короче минимума дописываем к предыдущему чанку,
                // чтобы не заводить фрагмент из одной строки.
                if (end >= text.length() && piece.length() < MIN_TAIL_CHARS && !result.isEmpty()) {
                    Chunk last = result.remove(result.size() - 1);
                    String merged = last.text() + "\n" + piece;
                    result.add(toChunk(merged, segment));
                } else {
                    result.add(toChunk(piece, segment));
                }
            }

            if (end >= text.length()) {
                break;
            }

            start = Math.max(end - OVERLAP_CHARS, start + 1);
            // Перекрытие не должно начинаться посреди слова.
            start = skipToWordStart(text, start, end);
        }

        return result;
    }

    /**
     * Ищет место разреза: конец предложения в последней трети окна, иначе
     * границу слова. Разрез посреди предложения лучше, чем посреди слова.
     */
    private int cutPoint(String text, int start, int end) {
        int windowStart = start + (int) ((end - start) * 0.7);

        for (int i = end - 1; i >= windowStart; i--) {
            char ch = text.charAt(i);
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') {
                return i + 1;
            }
        }

        for (int i = end - 1; i > start; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }

        return end;
    }

    private int skipToWordStart(String text, int start, int end) {
        int position = start;

        while (position < end && !Character.isWhitespace(text.charAt(position))) {
            position++;
        }

        return position < end ? position + 1 : start;
    }

    private Chunk toChunk(String text, KbExtractionService.Segment segment) {
        return new Chunk(segment.headingPath(), segment.page(), text, estimateTokens(text));
    }

    /** Оценка объёма: ~3,2 знака русского текста на токен. */
    static int estimateTokens(String text) {
        return Math.max(1, (int) Math.round(text.length() / 3.2));
    }
}
