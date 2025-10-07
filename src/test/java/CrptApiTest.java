import org.example.CrptApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.mockito.Mockito;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Mock тесты для CrptApi
 */
class CrptApiTest {

    @Test
    @DisplayName("Успешное создание документа")
    void testCreateIntroductionDocument_Success() throws Exception {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);
        HttpResponse<String> mockHttpResponse = Mockito.mock(HttpResponse.class);

        String expectedDocumentId = "9abd3d41-76bc-4542-a88e-b1f7be8130b5";
        String jsonResponse = String.format("{\"value\": \"%s\"}", expectedDocumentId);

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(jsonResponse);
        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenReturn(mockHttpResponse);

        CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 100, "test-token", mockHttpClient);
        CrptApi.Document document = new CrptApi.Document("Test document", "1234567890");
        String signature = "dGVzdC1zaWduYXR1cmU=";

        String actualDocumentId = crptApi.createIntroductionDocument(
                document, signature, CrptApi.ProductGroup.CLOTHES);

        assertEquals(expectedDocumentId, actualDocumentId);

        verify(mockHttpClient, times(1)).send(any(HttpRequest.class), any());
    }


    @Test
    @DisplayName("Ошибка сети при создании документа")
    void testCreateIntroductionDocument_NetworkError() throws Exception {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);

        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenThrow(new java.net.ConnectException("Connection refused"));

        CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 100, "test-token", mockHttpClient);
        CrptApi.Document document = new CrptApi.Document("Test document", "1234567890");
        String signature = "dGVzdC1zaWduYXR1cmU=";

        CrptApi.ApiException exception = assertThrows(CrptApi.ApiException.class, () -> {
            crptApi.createIntroductionDocument(document, signature, CrptApi.ProductGroup.MILK);
        });

        assertTrue(exception.getMessage().contains("IO error") ||
                exception.getMessage().contains("Unexpected error"));
    }

    @Test
    @DisplayName("Прерывание потока во время выполнения запроса")
    void testCreateIntroductionDocument_InterruptedException() throws Exception {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);

        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenThrow(new InterruptedException("Thread interrupted"));

        CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 100, "test-token", mockHttpClient);
        CrptApi.Document document = new CrptApi.Document("Test document", "1234567890");
        String signature = "dGVzdC1zaWduYXR1cmU=";

        boolean wasInterrupted = Thread.currentThread().isInterrupted();

        CrptApi.ApiException exception = assertThrows(CrptApi.ApiException.class, () -> {
            crptApi.createIntroductionDocument(document, signature, CrptApi.ProductGroup.PHARMA);
        });

        assertTrue(exception.getMessage().contains("interrupted"));

        if (wasInterrupted) {
            Thread.currentThread().interrupt();
        } else {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("Проверка работы rate limiting - счетчик запросов")
    void testRateLimiting_RequestCounter() throws Exception {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);
        HttpResponse<String> mockHttpResponse = Mockito.mock(HttpResponse.class);

        AtomicInteger requestCount = new AtomicInteger(0);

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"value\": \"test-id\"}");
        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenAnswer(invocation -> {
                    requestCount.incrementAndGet();
                    Thread.sleep(10); // Небольшая задержка для имитации реального запроса
                    return mockHttpResponse;
                });

        CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 2, "test-token", mockHttpClient);

        CrptApi.Document document = new CrptApi.Document("Test", "1234567890");
        String signature = "dGVzdA==";

        crptApi.createIntroductionDocument(document, signature, CrptApi.ProductGroup.CLOTHES);
        crptApi.createIntroductionDocument(document, signature, CrptApi.ProductGroup.CLOTHES);

        assertEquals(2, requestCount.get(), "Should execute exactly 2 requests");
    }

    @Test
    @DisplayName("Проверка ProductGroup enum")
    void testProductGroupEnum() {
        assertEquals("clothes", CrptApi.ProductGroup.CLOTHES.getCode());
        assertEquals("shoes", CrptApi.ProductGroup.SHOES.getCode());
        assertEquals("milk", CrptApi.ProductGroup.MILK.getCode());

        assertEquals("Обувные товары", CrptApi.ProductGroup.SHOES.getDescription());
        assertEquals("Лекарственные препараты для медицинского применения",
                CrptApi.ProductGroup.PHARMA.getDescription());

        assertEquals(10, CrptApi.ProductGroup.values().length);
    }

    @Test
    @DisplayName("Проверка Document класса")
    void testDocumentClass() {
        String expectedDescription = "Test Description";
        String expectedInn = "1234567890";

        CrptApi.Document document = new CrptApi.Document(expectedDescription, expectedInn);

        assertEquals(expectedDescription, document.getDescription());
        assertEquals(expectedInn, document.getParticipantInn());

        String newDescription = "New Description";
        String newInn = "0987654321";

        document.setDescription(newDescription);
        document.setParticipantInn(newInn);

        assertEquals(newDescription, document.getDescription());
        assertEquals(newInn, document.getParticipantInn());
    }

    @Test
    @DisplayName("Проверка DocumentRequest сериализации")
    void testDocumentRequestSerialization() {
        CrptApi.Document document = new CrptApi.Document("Test Doc", "1234567890");
        String signature = "dGVzdC1zaWduYXR1cmU=";

        CrptApi.DocumentRequest request = new CrptApi.DocumentRequest(
                document,
                CrptApi.DocumentFormat.MANUAL,
                CrptApi.DocumentType.LP_INTRODUCE_GOODS,
                signature,
                CrptApi.ProductGroup.CLOTHES
        );

        assertNotNull(request.getProductDocument());
        assertEquals("MANUAL", request.getDocumentFormat());
        assertEquals("LP_INTRODUCE_GOODS", request.getType());
        assertEquals(signature, request.getSignature());
        assertEquals("clothes", request.getProductGroup());

        String productDocument = request.getProductDocument();
        assertTrue(productDocument.length() > 0);
        assertDoesNotThrow(() -> java.util.Base64.getDecoder().decode(productDocument));
    }

    @Test
    @DisplayName("Проверка конструктора с невалидными параметрами")
    void testConstructorWithInvalidParameters() {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);

        assertThrows(IllegalArgumentException.class, () -> {
            new CrptApi(TimeUnit.SECONDS, 0, "token", mockHttpClient);
        });

        assertThrows(IllegalArgumentException.class, () -> {
            new CrptApi(TimeUnit.SECONDS, -1, "token", mockHttpClient);
        });

        assertDoesNotThrow(() -> {
            new CrptApi(TimeUnit.SECONDS, 1, "token", mockHttpClient);
            new CrptApi(TimeUnit.MINUTES, 100, "token", mockHttpClient);
        });
    }

    @Test
    @DisplayName("Проверка установки auth token")
    void testSetAuthToken() {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);

        CrptApi api = new CrptApi(TimeUnit.SECONDS, 10, "initial-token", mockHttpClient);

        assertDoesNotThrow(() -> {
            api.setAuthToken("new-test-token");
            api.setAuthToken("another-token");
        });
    }

    @Test
    @DisplayName("Проверка с null HttpResponse")
    void testCreateIntroductionDocument_NullResponse() throws Exception {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);

        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenReturn(null); // Возвращаем null

        CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 100, "test-token", mockHttpClient);
        CrptApi.Document document = new CrptApi.Document("Test document", "1234567890");
        String signature = "dGVzdC1zaWduYXR1cmU=";

        assertThrows(CrptApi.ApiException.class, () -> {
            crptApi.createIntroductionDocument(document, signature, CrptApi.ProductGroup.ELECTRONICS);
        });
    }

    @Test
    @DisplayName("Проверка всех товарных групп")
    void testAllProductGroups() {
        for (CrptApi.ProductGroup group : CrptApi.ProductGroup.values()) {
            assertNotNull(group.getCode());
            assertFalse(group.getCode().isEmpty());
            assertNotNull(group.getDescription());
            assertFalse(group.getDescription().isEmpty());

            assertTrue(group.getCode().matches("^[a-z]+$"),
                    "Product group code should contain only lowercase letters: " + group.getCode());
        }
    }

    @Test
    @DisplayName("Проверка JSON ошибки в ответе")
    void testCreateIntroductionDocument_InvalidJsonError() throws Exception {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);
        HttpResponse<String> mockHttpResponse = Mockito.mock(HttpResponse.class);

        when(mockHttpResponse.statusCode()).thenReturn(400);
        when(mockHttpResponse.body()).thenReturn("invalid json response");
        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenReturn(mockHttpResponse);

        CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 100, "test-token", mockHttpClient);
        CrptApi.Document document = new CrptApi.Document("Test document", "1234567890");
        String signature = "invalid-signature";

        assertThrows(CrptApi.ApiException.class, () -> {
            crptApi.createIntroductionDocument(document, signature, CrptApi.ProductGroup.SHOES);
        });
    }

    @Test
    @DisplayName("Проверка разных товарных групп в URL")
    void testDifferentProductGroupsInUrl() throws Exception {
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);
        HttpResponse<String> mockHttpResponse = Mockito.mock(HttpResponse.class);

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"value\": \"test-id\"}");
        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenReturn(mockHttpResponse);

        CrptApi.Document document = new CrptApi.Document("Test", "1234567890");
        String signature = "dGVzdA==";

        CrptApi.ProductGroup[] groups = {
                CrptApi.ProductGroup.CLOTHES,
                CrptApi.ProductGroup.SHOES,
                CrptApi.ProductGroup.MILK,
                CrptApi.ProductGroup.PHARMA
        };

        for (CrptApi.ProductGroup group : groups) {
            CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 100, "test-token", mockHttpClient);

            assertDoesNotThrow(() -> {
                crptApi.createIntroductionDocument(document, signature, group);
            }, "Should successfully create document for product group: " + group);
        }
    }

    @Test
    @DisplayName("Проверка разных форматов документов")
    void testDifferentDocumentFormats() {
        assertNotNull(CrptApi.DocumentFormat.MANUAL);
        assertNotNull(CrptApi.DocumentFormat.CSV);
        assertNotNull(CrptApi.DocumentFormat.XML);

        assertEquals(3, CrptApi.DocumentFormat.values().length);
    }

    @Test
    @DisplayName("Проверка разных типов документов")
    void testDifferentDocumentTypes() {
        assertNotNull(CrptApi.DocumentType.LP_INTRODUCE_GOODS);
        assertNotNull(CrptApi.DocumentType.LP_SHIP_GOODS);
        assertNotNull(CrptApi.DocumentType.LP_ACCEPT_GOODS);
        assertNotNull(CrptApi.DocumentType.LK_REMARK);

        assertTrue(CrptApi.DocumentType.values().length >= 4);
    }

    @Test
    @DisplayName("Проверка многопоточного доступа")
    void testMultiThreadedAccess() throws Exception {
        // Arrange
        HttpClient mockHttpClient = Mockito.mock(HttpClient.class);
        HttpResponse<String> mockHttpResponse = Mockito.mock(HttpResponse.class);

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"value\": \"test-id\"}");
        when(mockHttpClient.send(any(HttpRequest.class), eq(HttpResponse.BodyHandlers.ofString())))
                .thenReturn(mockHttpResponse);

        CrptApi crptApi = new CrptApi(TimeUnit.SECONDS, 100, "test-token", mockHttpClient);
        CrptApi.Document document = new CrptApi.Document("Test", "1234567890");
        String signature = "dGVzdA==";

        Thread[] threads = new Thread[5];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                assertDoesNotThrow(() -> {
                    crptApi.createIntroductionDocument(document, signature, CrptApi.ProductGroup.CLOTHES);
                });
            });
        }

        for (Thread thread : threads) {
            thread.start();
        }

        for (Thread thread : threads) {
            thread.join(5000); // Таймаут 5 секунд
        }

        verify(mockHttpClient, times(5)).send(any(HttpRequest.class), any());
    }
}