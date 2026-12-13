package org.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Точка входа backend'а HealthDiary.
 *
 * Здесь был закомментированный прогон {@code EmbeddingService} с проверкой
 * размерности вектора (384) для коллекции Qdrant. RAG-слой удалён: эмбеддинги
 * и Qdrant не использовались живым кодом, а ONNX-модель (~2,6 ГБ) и Qdrant
 * были жёсткой зависимостью старта. Советчик работает через chat.giga.
 */
@SpringBootApplication
public class Main {

    public static void main(String[] args) {
        SpringApplication.run(Main.class, args);
    }
}
