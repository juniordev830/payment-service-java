package br.com.joao.pagamentos;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@AutoConfigureMockMvc
class OwnerIsolationTests {
    private static final String ROOT = "/api/pagamentos";
    private static final String A = "a".repeat(48);
    private static final String B = "b".repeat(48);
    private static final String BODY = "{\"valor\":12.34,\"moeda\":\"BRL\"}";
    @Autowired MockMvc mvc;

    static String hash(String token) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
    }

    @DynamicPropertySource
    static void accounts(DynamicPropertyRegistry registry) throws Exception {
        var value = "alice:" + hash(A) + ",bob:" + hash(B);
        registry.add("PAYMENT_OWNER_TOKENS", () -> value);
    }

    @Test void rejectsSharedSecrets() throws Exception {
        var digest = hash(A);
        assertThrows(IllegalArgumentException.class,
            () -> new PaymentAccessFilter("", "", "a:" + digest + ",b:" + digest));
        assertThrows(IllegalArgumentException.class,
            () -> new PaymentAccessFilter(A, B, "a:" + digest));
    }

    @Test void separatesRecordsAndSummaries() throws Exception {
        mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
        String path = mvc.perform(post(ROOT).header("Authorization", "Bearer " + A)
                .header("Idempotency-Key","same").contentType("application/json").content(BODY))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.titular").doesNotExist())
                .andReturn().getResponse().getHeader("Location");
        String detail = ROOT + path.substring(path.lastIndexOf('/'));
        mvc.perform(get(detail).header("Authorization","Bearer " + A)).andExpect(status().isOk());
        mvc.perform(get(detail).header("Authorization","Bearer " + B)).andExpect(status().isNotFound());
        mvc.perform(put(detail + "/status").header("Authorization","Bearer " + B)
                .contentType("application/json").content("{\"status\":\"APROVADO\"}"))
                .andExpect(status().isNotFound());
        for (var suffix : new String[]{"","?moeda=BRL","?status=PENDENTE","?moeda=BRL&status=PENDENTE"}) {
            mvc.perform(get(ROOT + suffix).header("Authorization","Bearer " + B))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        }
        mvc.perform(get(ROOT + "/resumo").header("Authorization","Bearer " + B))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get(ROOT + "/resumo/moeda?moeda=BRL").header("Authorization","Bearer " + B))
                .andExpect(status().isOk()).andExpect(jsonPath("$.quantidade").value(0));
        mvc.perform(get(ROOT + "/resumo/moedas").header("Authorization","Bearer " + A))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].moeda").value("BRL"))
                .andExpect(jsonPath("$[0].valorTotalRegistrado").value(12.34));
        mvc.perform(get(ROOT + "/resumo/moedas").header("Authorization","Bearer " + B))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(ROOT).header("Authorization","Bearer " + B)
                .header("Idempotency-Key","same").contentType("application/json").content(BODY))
                .andExpect(status().isCreated());
    }
}
