package br.com.joao.pagamentos;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "PAYMENT_READ_TOKEN=ci-read-creation-test-fixture-0123456789",
    "PAYMENT_ADMIN_TOKEN=ci-admin-creation-test-fixture-123456789",
    "spring.datasource.url=jdbc:h2:mem:criacao_http_fixture"
})
class PagamentoCriacaoHttpTests {
    private static final String ADMIN = "Bearer ci-admin-creation-test-fixture-123456789";
    private static final String READ = "Bearer ci-read-creation-test-fixture-0123456789";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json = JsonMapper.builder().build();

    @LocalServerPort int port;

    private HttpResponse<String> send(String method, URI uri, String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                .header("Authorization", token);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void criacaoConsultaESimulacaoConcordamSobreOInstantePersistido() throws Exception {
        URI root = URI.create("http://127.0.0.1:" + port + "/api/pagamentos");
        var created = send("POST", root, ADMIN, "{\"valor\":12.34,\"moeda\":\"BRL\"}");
        assertEquals(201, created.statusCode());
        URI detail = root.resolve(created.headers().firstValue("Location").orElseThrow());
        var initial = json.readTree(created.body());
        var timestamp = initial.get("criadoEm").asString();

        var loaded = send("GET", detail, READ, null);
        assertEquals(200, loaded.statusCode());
        assertEquals(initial, json.readTree(loaded.body()));
        assertEquals(0, Instant.parse(timestamp).getNano() % 1000);

        var updated = send("PUT", URI.create(detail + "/status"), ADMIN, "{\"status\":\"APROVADO\"}");
        assertEquals(200, updated.statusCode());
        assertEquals(timestamp, json.readTree(updated.body()).get("criadoEm").asString());
        assertEquals("APROVADO", json.readTree(updated.body()).get("status").asString());
    }

    @Test
    void resumoPorMoedaSeparaStatusSemAlterarOResumoGeral() throws Exception {
        URI root = URI.create("http://127.0.0.1:" + port + "/api/pagamentos");
        var approved = send("POST", root, ADMIN, "{\"valor\":10.25,\"moeda\":\"ZZZ\"}");
        assertEquals(201, approved.statusCode());
        URI detail = root.resolve(approved.headers().firstValue("Location").orElseThrow());
        assertEquals(200, send("PUT", URI.create(detail + "/status"), ADMIN,
                "{\"status\":\"APROVADO\"}").statusCode());
        assertEquals(201, send("POST", root, ADMIN, "{\"valor\":2.50,\"moeda\":\"ZZZ\"}").statusCode());
        var other = send("POST", root, ADMIN, "{\"valor\":99,\"moeda\":\"YYY\"}");
        assertEquals(201, other.statusCode());
        URI otherDetail = root.resolve(other.headers().firstValue("Location").orElseThrow());
        assertEquals(200, send("PUT", URI.create(otherDetail + "/status"), ADMIN,
                "{\"status\":\"APROVADO\"}").statusCode());

        String summary = root + "/resumo/moeda?moeda=zzz";
        var unfiltered = send("GET", URI.create(summary), READ, null);
        assertEquals(200, unfiltered.statusCode());
        assertEquals(json.readTree("{\"moeda\":\"ZZZ\",\"quantidade\":2,\"valorTotalRegistrado\":12.75}"),
                json.readTree(unfiltered.body()));

        var filtered = send("GET", URI.create(summary + "&status=APROVADO"), READ, null);
        assertEquals(200, filtered.statusCode());
        assertEquals(json.readTree("{\"moeda\":\"ZZZ\",\"quantidade\":1,\"valorTotalRegistrado\":10.25}"),
                json.readTree(filtered.body()));

        var empty = send("GET", URI.create(summary + "&status=CANCELADO"), READ, null);
        assertEquals(200, empty.statusCode());
        assertEquals(json.readTree("{\"moeda\":\"ZZZ\",\"quantidade\":0,\"valorTotalRegistrado\":0}"),
                json.readTree(empty.body()));
        for (String invalid : new String[]{"", "aprovado", "IMPREVISTO"}) {
            assertEquals(400, send("GET", URI.create(summary + "&status=" + invalid), READ, null).statusCode());
        }
    }
    @Test
    void camposJsonDuplicadosNaoCriamNemAlteramRegistros() throws Exception {
        URI root = URI.create("http://127.0.0.1:" + port + "/api/pagamentos");
        URI summary = URI.create(root + "/resumo/moeda?moeda=XXX");
        var before = json.readTree(send("GET", summary, READ, null).body());
        for (String body : new String[]{
                "{\"valor\":10.25,\"valor\":20.25,\"moeda\":\"XXX\"}",
                "{\"valor\":10.25,\"moeda\":\"XXX\",\"moeda\":\"XXX\"}"
        }) {
            var rejected = send("POST", root, ADMIN, body);
            assertEquals(400, rejected.statusCode());
            assertEquals("JSON inválido ou incompleto", json.readTree(rejected.body()).get("errors").get("body").asString());
        }
        assertEquals(before, json.readTree(send("GET", summary, READ, null).body()));
        var created = send("POST", root, ADMIN, "{\"valor\":10.25,\"moeda\":\"XXX\"}");
        assertEquals(201, created.statusCode());
        URI detail = root.resolve(created.headers().firstValue("Location").orElseThrow());
        var duplicated = send("PUT", URI.create(detail + "/status"), ADMIN,
                "{\"status\":\"APROVADO\",\"status\":\"RECUSADO\"}");
        assertEquals(400, duplicated.statusCode());
        assertEquals("PENDENTE", json.readTree(send("GET", detail, READ, null).body()).get("status").asString());
        var updated = send("PUT", URI.create(detail + "/status"), ADMIN, "{\"status\":\"APROVADO\"}");
        assertEquals(200, updated.statusCode());
    }

}
