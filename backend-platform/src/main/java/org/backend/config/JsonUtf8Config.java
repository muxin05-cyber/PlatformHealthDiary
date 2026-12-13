package org.backend.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Явная кодировка UTF-8 в {@code Content-Type} JSON-ответов.
 *
 * <p>Тело ответа и раньше писалось в UTF-8 (Jackson по умолчанию), но заголовок
 * был просто {@code application/json} — без {@code charset}. Браузер и
 * {@code fetch().text()} по спецификации считают JSON UTF-8, поэтому интерфейс
 * не страдал. Клиенты, которые при отсутствии charset берут ISO-8859-1
 * (например, {@code Invoke-RestMethod} в Windows PowerShell 5.1), декодировали
 * кириллицу как «Ð…» и создавали впечатление испорченных данных — при том что
 * в базе и в UI имя было верным.
 *
 * <p>Проставляем charset на всех Jackson-конвертерах: это меняет только
 * параметр заголовка, форма JSON и коды ответов остаются прежними.
 */
@Configuration
public class JsonUtf8Config implements WebMvcConfigurer {

    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        for (HttpMessageConverter<?> converter : converters) {
            if (converter instanceof MappingJackson2HttpMessageConverter json) {
                json.setDefaultCharset(StandardCharsets.UTF_8);
            }
        }
    }
}
