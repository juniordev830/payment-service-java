package br.com.joao.pagamentos;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:capacity_fixture",
    "payment.demo.max-records-per-owner=3"
})
class CapacityHttpTests {
    private static final String A = "a".repeat(48);
    private static final String B = "b".repeat(48);
    private static final String BODY = "{\"valor\":1.25,\"moeda\":\"ZZZ\"}";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json = JsonMapper.builder().build();

    @LocalServerPort int port;

    @DynamicPropertySource
    static void accounts(DynamicPropertyRegistry registry) throws Exception {
        var accounts = "fixture_a:" + OwnerIsolationTests.hash(A) + ",fixture_b:" + OwnerIsolationTests.hash(B);
        registry.add("PAYMENT_OWNER_TOKENS", () -> accounts);
    }

    private HttpRequest request(String method, String path, String token, String body, String key) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/pagamentos" + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token);
        if (body != null) builder.header("Content-Type", "application/json");
        if (key != null) builder.header("Idempotency-Key", key);
        return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpResponse<String> send(String method, String path, String token, String body, String key) throws Exception {
        return client.send(request(method, path, token, body, key), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void boundedAdmissionPreservesReplayAndOtherOwner() throws Exception {
        assertCapacity(A, 0, 3);
        assertCapacity(B, 0, 3);
        assertEquals(401, send("GET", "/resumo/capacidade", "invalid", null, null).statusCode());
        assertEquals(400, send("GET", "/resumo/capacidade?status=PENDENTE", A, null, null).statusCode());
        var initial = send("POST", "", A, BODY, "fixture-initial");
        assertEquals(201, initial.statusCode());
        String detail = "/" + json.readTree(initial.body()).get("id").asLong();
        assertCapacity(A, 1, 2);
        assertCapacity(B, 0, 3);
        var concurrent = new ArrayList<CompletableFuture<HttpResponse<String>>>();
        for (int i = 0; i < 8; i++) {
            concurrent.add(client.sendAsync(request("POST", "", A, BODY, null), HttpResponse.BodyHandlers.ofString()));
        }
        int accepted = 0, rejected = 0;
        for (var pending : concurrent) {
            var result = pending.get(15, TimeUnit.SECONDS);
            if (result.statusCode() == 201) accepted++;
            else if (result.statusCode() == 507) rejected++;
            else fail("Unexpected status " + result.statusCode());
        }
        assertEquals(2, accepted);
        assertEquals(6, rejected);
        assertCapacity(A, 3, 0);
        assertCapacity(B, 0, 3);
        assertEquals(507, send("POST", "", A, BODY, "fixture-overflow").statusCode());
        var replay = send("POST", "", A, BODY, "fixture-initial");
        assertEquals(200, replay.statusCode());
        assertEquals(initial.headers().firstValue("Location"), replay.headers().firstValue("Location"));
        assertEquals(409, send("POST", "", A, "{\"valor\":2,\"moeda\":\"ZZZ\"}", "fixture-initial").statusCode());
        assertEquals(200, send("PUT", detail + "/status", A, "{\"status\":\"CANCELADO\"}", null).statusCode());
        assertEquals(507, send("POST", "", A, BODY, null).statusCode());
        assertEquals(201, send("POST", "", B, BODY, "fixture-initial").statusCode());
        assertEquals(3, json.readTree(send("GET", "/resumo", A, null, null).body()).get("total").asLong());
        assertEquals(1, json.readTree(send("GET", "/resumo", B, null, null).body()).get("total").asLong());
        assertEquals(404, send("GET", detail, B, null, null).statusCode());
        assertCapacity(A, 3, 0);
        assertCapacity(B, 1, 2);
    }

    private void assertCapacity(String token, int used, int remaining) throws Exception {
        var response = send("GET", "/resumo/capacidade", token, null, null);
        assertEquals(200, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(json.readTree("{\"limite\":3,\"registros\":" + used
                + ",\"restantes\":" + remaining + "}"), json.readTree(response.body()));
    }
}
