package org.example;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;


public class CrptApi {

    private HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Semaphore rateLimiter;
    private final long timeWindowMillis;
    private final int requestLimit;

    private static final String PRODUCTION_BASE_URL = "https://ismp.crpt.ru/api/v3";
    private static final String DEMO_BASE_URL = "https://markirovka.demo.crpt.tech/";

    private String authToken;

    /**
     * Конструктор API клиента
     *
     * @param timeUnit     единица времени для ограничения запросов
     * @param requestLimit максимальное количество запросов в указанный промежуток времени
     */
    public CrptApi(TimeUnit timeUnit, int requestLimit) {
        if (requestLimit <= 0) {
            throw new IllegalArgumentException("Request limit must be positive");
        }

        this.requestLimit = requestLimit;
        this.timeWindowMillis = timeUnit.toMillis(1);
        this.rateLimiter = new Semaphore(requestLimit, true);

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .version(HttpClient.Version.HTTP_2)
                .build();

        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.objectMapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);

        startRateLimitResetThread();
    }

    /**
     * Конструктор с токеном аутентификации
     */
    public CrptApi(TimeUnit timeUnit, int requestLimit, String authToken) {
        this(timeUnit, requestLimit);
        this.authToken = authToken;
    }

    /**
     * Конструктор с http клиентом для тестирования
     */
    public CrptApi(TimeUnit timeUnit, int requestLimit, String authToken, HttpClient httpClient) {
        this(timeUnit, requestLimit, authToken);
        this.httpClient = httpClient;
    }

    /**
     * Метод для создания документа о вводе в оборот товара, произведенного в РФ
     *
     * @param document     объект документа
     * @param signature    подпись документа в формате base64
     * @param productGroup товарная группа
     * @return идентификатор созданного документа
     */
    public String createIntroductionDocument(Document document, String signature, ProductGroup productGroup) {
        try {
            rateLimiter.acquire();

            DocumentRequest request = new DocumentRequest(
                    document,
                    DocumentFormat.MANUAL,
                    DocumentType.LP_INTRODUCE_GOODS,
                    signature,
                    productGroup
            );

            String requestBody = objectMapper.writeValueAsString(request);

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(PRODUCTION_BASE_URL + "/lk/documents/create?pg=" + productGroup.getCode()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + authToken)
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                DocumentResponse docResponse = objectMapper.readValue(response.body(), DocumentResponse.class);
                return docResponse.getValue();
            } else {
                ErrorResponse errorResponse = objectMapper.readValue(response.body(), ErrorResponse.class);
                throw new ApiException("Failed to create document: " + errorResponse.getErrorMessage(),
                        response.statusCode(), errorResponse);
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException("Request was interrupted", e);
        } catch (JsonProcessingException e) {
            throw new ApiException("Error serializing document", e);
        } catch (IOException e) {
            throw new ApiException("IO error during API call", e);
        } catch (Exception e) {
            throw new ApiException("Unexpected error", e);
        }
    }

    /**
     * Установка токена аутентификации
     */
    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    /**
     * Поток для периодического сброса семафора (восстановления доступных запросов)
     */
    private void startRateLimitResetThread() {
        Thread resetThread = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(timeWindowMillis);
                    int availablePermits = rateLimiter.availablePermits();
                    if (availablePermits < requestLimit) {
                        rateLimiter.release(requestLimit - availablePermits);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        });
        resetThread.setDaemon(true);
        resetThread.start();
    }


    /**
     * Запрос на создание документа
     */
    public static class DocumentRequest {
        private final Document productDocument;
        private final DocumentFormat documentFormat;
        private final DocumentType type;
        private final String signature;
        private final ProductGroup productGroup;

        public DocumentRequest(Document productDocument, DocumentFormat documentFormat,
                               DocumentType type, String signature, ProductGroup productGroup) {
            this.productDocument = productDocument;
            this.documentFormat = documentFormat;
            this.type = type;
            this.signature = signature;
            this.productGroup = productGroup;
        }

        public String getProductDocument() {
            try {
                String json = new ObjectMapper().writeValueAsString(productDocument);
                return Base64.getEncoder().encodeToString(json.getBytes());
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Error serializing document", e);
            }
        }

        public String getDocumentFormat() {
            return documentFormat.name();
        }

        public String getType() {
            return type.name();
        }

        public String getSignature() {
            return signature;
        }

        public String getProductGroup() {
            return productGroup.getCode();
        }
    }

    /**
     * Базовый класс документа
     */
    public static class Document {
        private String description;
        private String participantInn;

        public Document(String description, String participantInn) {
            this.description = description;
            this.participantInn = participantInn;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public String getParticipantInn() {
            return participantInn;
        }

        public void setParticipantInn(String participantInn) {
            this.participantInn = participantInn;
        }
    }

    /**
     * Ответ от API при создании документа
     */
    public static class DocumentResponse {
        private String value;
        private String code;
        private String errorMessage;
        private String description;

        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getErrorMessage() {
            return errorMessage;
        }

        public void setErrorMessage(String errorMessage) {
            this.errorMessage = errorMessage;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }
    }

    /**
     * Ответ с ошибкой
     */
    public static class ErrorResponse {
        private String errorMessage;
        private String code;
        private String description;

        public String getErrorMessage() {
            return errorMessage;
        }

        public void setErrorMessage(String errorMessage) {
            this.errorMessage = errorMessage;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }
    }

    /**
     * Исключение API
     */
    public static class ApiException extends RuntimeException {
        private final int statusCode;
        private final ErrorResponse errorResponse;

        public ApiException(String message) {
            super(message);
            this.statusCode = -1;
            this.errorResponse = null;
        }

        public ApiException(String message, Throwable cause) {
            super(message, cause);
            this.statusCode = -1;
            this.errorResponse = null;
        }

        public ApiException(String message, int statusCode, ErrorResponse errorResponse) {
            super(message + " (Status: " + statusCode + ")");
            this.statusCode = statusCode;
            this.errorResponse = errorResponse;
        }

        public int getStatusCode() {
            return statusCode;
        }

        public ErrorResponse getErrorResponse() {
            return errorResponse;
        }
    }

    /**
     * Форматы документов
     */
    public enum DocumentFormat {
        MANUAL,
        CSV,
        XML
    }

    /**
     * Типы документов
     */
    public enum DocumentType {
        LP_INTRODUCE_GOODS,           // Ввод в оборот. Производство РФ
        LP_SHIP_GOODS,                // Отгрузка
        LP_ACCEPT_GOODS,              // Приемка
        LP_GOODS_IMPORT,              // Ввод в оборот. Импорт
        LK_REMARK,                    // Перемаркировка
        AGGREGATION_DOCUMENT,         // Агрегация
        DISAGGREGATION_DOCUMENT,      // Дезагрегация
        OST_DESCRIPTION               // Описание остатков
    }

    /**
     * Товарные группы
     */
    public enum ProductGroup {
        CLOTHES("clothes", "Предметы одежды, белье постельное, столовое, туалетное и кухонное"),
        SHOES("shoes", "Обувные товары"),
        TOBACCO("tobacco", "Табачная продукция"),
        PERFUMERY("perfumery", "Духи и туалетная вода"),
        TIRES("tires", "Шины и покрышки пневматические резиновые новые"),
        ELECTRONICS("electronics", "Фотокамеры (кроме кинокамер), фотовспышки и лампы-вспышки"),
        PHARMA("pharma", "Лекарственные препараты для медицинского применения"),
        MILK("milk", "Молочная продукция"),
        BICYCLE("bicycle", "Велосипеды и велосипедные рамы"),
        WHEELCHAIRS("wheelchairs", "Кресла-коляски");

        private final String code;
        private final String description;

        ProductGroup(String code, String description) {
            this.code = code;
            this.description = description;
        }

        public String getCode() {
            return code;
        }

        public String getDescription() {
            return description;
        }
    }
}