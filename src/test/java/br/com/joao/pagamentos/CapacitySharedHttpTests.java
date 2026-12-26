package br.com.joao.pagamentos;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:capacity_shared_fixture",
    "payment.demo.max-records-per-owner=1",
    "PAYMENT_READ_TOKEN=ci-read-shared-capacity-fixture-0123456789",
    "PAYMENT_ADMIN_TOKEN=ci-admin-shared-capacity-fixture-123456789"
})
@AutoConfigureMockMvc
class CapacitySharedHttpTests {
    private static final String ROOT = "/api/pagamentos";
    private static final String ADMIN = "Bearer ci-admin-shared-capacity-fixture-123456789";
    private static final String READ = "Bearer ci-read-shared-capacity-fixture-0123456789";
    private static final String BODY = "{\"valor\":1.25,\"moeda\":\"ZZZ\"}";
    @Autowired MockMvc mvc;
    @Autowired PagamentoRepository repository;

    @Test
    void sharedDemoRejectsNewRecordsButRetainsLegacyReplay() throws Exception {
        mvc.perform(get(ROOT + "/resumo/capacidade").header("Authorization", READ))
                .andExpect(status().isOk()).andExpect(content().json("{\"limite\":1,\"registros\":0,\"restantes\":1}", org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(get(ROOT + "/resumo/capacidade")).andExpect(status().isUnauthorized());
        String path = mvc.perform(post(ROOT).header("Authorization", ADMIN)
                .header("Idempotency-Key", "fixture-first").contentType("application/json").content(BODY))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        mvc.perform(post(ROOT).header("Authorization", ADMIN).contentType("application/json").content(BODY))
                .andExpect(status().isInsufficientStorage());
        mvc.perform(post(ROOT).header("Authorization", ADMIN).header("Idempotency-Key", "fixture-first")
                .contentType("application/json").content(BODY)).andExpect(status().isOk())
                .andExpect(header().string("Location", path));
        mvc.perform(get(ROOT + "/resumo").header("Authorization", READ))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get(ROOT + "/resumo/capacidade").header("Authorization", READ))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"limite\":1,\"registros\":1,\"restantes\":0}", org.springframework.test.json.JsonCompareMode.STRICT));
    }

    @Test
    void capacityConfigurationRejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new PagamentoController(repository, 0));
        assertThrows(IllegalArgumentException.class, () -> new PagamentoController(repository, 10_001));
    }
}
