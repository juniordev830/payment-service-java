package br.com.joao.pagamentos;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:owner_privacy_fixture")
class OwnerPrivacyHttpTests {
    private static final String A = "a".repeat(48);
    private static final String B = "b".repeat(48);
    private static final String BODY = "{\"valor\":13.25,\"moeda\":\"BRL\"}";
    private static final long MIN_PUBLIC_ID = 1L << 52;
    private static final long MAX_PUBLIC_ID = (1L << 53) - 1;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    @DynamicPropertySource
    static void owners(DynamicPropertyRegistry registry) throws Exception {
        String value = "client_a:" + OwnerIsolationTests.hash(A) + ",client_b:" + OwnerIsolationTests.hash(B);
        registry.add("PAYMENT_OWNER_TOKENS", () -> value);
    }

    private URI root() {
        return URI.create("http://127.0.0.1:" + port + "/api/pagamentos");
    }

    private HttpRequest request(String method, String path, String token, String body, String key) {
        var builder = HttpRequest.newBuilder(URI.create(root() + path)).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token);
        if (body != null) builder.header("Content-Type", "application/json");
        if (key != null) builder.header("Idempotency-Key", key);
        return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpResponse<String> send(String method, String path, String token, String body, String key) throws Exception {
        return client.send(request(method, path, token, body, key), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void ownerReceiptsNeverExposeSharedSequenceOrExposeAnotherOwner() throws Exception {
        var a1 = send("POST", "", A, BODY, "privacy_a1");
        var b1 = send("POST", "", B, BODY, "privacy_b1");
        var a2 = send("POST", "", A, BODY, "privacy_a2");
        assertEquals(201, a1.statusCode());
        assertEquals(201, b1.statusCode());
        assertEquals(201, a2.statusCode());
        List<Long> exposed = List.of(json.readTree(a1.body()).get("id").asLong(),
                json.readTree(b1.body()).get("id").asLong(), json.readTree(a2.body()).get("id").asLong());
        assertEquals(3, new HashSet<>(exposed).size());
        var internal = jdbc.queryForList("select id from pagamentos where titular in ('client_a','client_b')", Long.class);
        for (long id : exposed) {
            assertTrue(id >= MIN_PUBLIC_ID && id <= MAX_PUBLIC_ID, "Owner receipt must use an opaque JS-safe identifier");
            assertFalse(internal.contains(id));
        }
        for (long internalId : internal) {
            assertEquals(404, send("GET", "/" + internalId, A, null, null).statusCode());
            assertEquals(404, send("PUT", "/" + internalId + "/status", B,
                    "{\"status\":\"APROVADO\"}", null).statusCode());
        }
        long aId = exposed.get(0), bId = exposed.get(1);
        assertEquals(root().resolve(a1.headers().firstValue("Location").orElseThrow()), URI.create(root() + "/" + aId));
        assertEquals(json.readTree(a1.body()), json.readTree(send("GET", "/" + aId, A, null, null).body()));
        assertEquals(404, send("GET", "/" + aId, B, null, null).statusCode());
        assertEquals(404, send("GET", "/" + bId, A, null, null).statusCode());
        assertEquals(404, send("PUT", "/" + aId + "/status", B, "{\"status\":\"CANCELADO\"}", null).statusCode());
        var updated = send("PUT", "/" + aId + "/status", A, "{\"status\":\"APROVADO\"}", null);
        assertEquals(200, updated.statusCode());
        var replay = send("POST", "", A, BODY, "privacy_a1");
        assertEquals(200, replay.statusCode());
        assertEquals(json.readTree(updated.body()), json.readTree(replay.body()));
        assertEquals(a1.headers().firstValue("Location"), replay.headers().firstValue("Location"));
        var result = json.readTree(send("GET", "?moeda=BRL&status=APROVADO&page=0&size=1", A, null, null).body());
        assertEquals(1, result.size());
        assertEquals(aId, result.get(0).get("id").asLong());
        var summary = json.readTree(send("GET", "/resumo/moeda?moeda=BRL&status=APROVADO", B, null, null).body());
        assertEquals(0, summary.get("quantidade").asLong());
        assertFalse(updated.body().contains("client_a"));
        assertFalse(updated.body().contains("privacy_a1"));
    }

    @Test
    void concurrentRetriesInDistinctOwnersHaveStableDistinctReceipts() throws Exception {
        String body = "{\"valor\":19.75,\"moeda\":\"QQQ\"}";
        var responses = new ArrayList<CompletableFuture<HttpResponse<String>>>();
        for (int i = 0; i < 8; i++) {
            responses.add(client.sendAsync(request("POST", "", i % 2 == 0 ? A : B, body, "shared_fixture_key"),
                    HttpResponse.BodyHandlers.ofString()));
        }
        var ids = List.of(new HashSet<Long>(), new HashSet<Long>());
        int[] creations = new int[2];
        for (int i = 0; i < responses.size(); i++) {
            var response = responses.get(i).get(15, TimeUnit.SECONDS);
            assertTrue(response.statusCode() == 200 || response.statusCode() == 201);
            if (response.statusCode() == 201) creations[i % 2]++;
            ids.get(i % 2).add(json.readTree(response.body()).get("id").asLong());
        }
        assertArrayEquals(new int[]{1, 1}, creations);
        assertEquals(1, ids.get(0).size());
        assertEquals(1, ids.get(1).size());
        assertNotEquals(ids.get(0), ids.get(1));
        for (String token : List.of(A, B)) {
            assertEquals(1, json.readTree(send("GET", "/resumo/moeda?moeda=QQQ", token, null, null).body())
                    .get("quantidade").asLong());
            assertEquals(409, send("POST", "", token, BODY, "shared_fixture_key").statusCode());
        }
    }

    @Test
    void createsIndependentOpaqueReceiptsWithoutIdempotencyKey() throws Exception {
        String body = "{\"valor\":1,\"moeda\":\"WWW\"}";
        var responses = new ArrayList<CompletableFuture<HttpResponse<String>>>();
        for (int i = 0; i < 6; i++) {
            responses.add(client.sendAsync(request("POST", "", i % 2 == 0 ? A : B, body, null),
                    HttpResponse.BodyHandlers.ofString()));
        }
        var ids = new HashSet<Long>();
        for (int i = 0; i < responses.size(); i++) {
            var response = responses.get(i).get(15, TimeUnit.SECONDS);
            assertEquals(201, response.statusCode());
            long id = json.readTree(response.body()).get("id").asLong();
            assertTrue(id >= MIN_PUBLIC_ID && id <= MAX_PUBLIC_ID);
            assertTrue(ids.add(id));
            String other = i % 2 == 0 ? B : A;
            assertEquals(404, send("GET", "/" + id, other, null, null).statusCode());
        }
        for (String token : List.of(A, B)) {
            assertEquals(3, json.readTree(send("GET", "/resumo/moeda?moeda=WWW", token, null, null).body())
                    .get("quantidade").asLong());
        }
    }

}
