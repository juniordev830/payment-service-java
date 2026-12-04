package br.com.joao.pagamentos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.util.List;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
    "PAYMENT_READ_TOKEN=ci-read-token-0123456789abcdef0123456789",
    "PAYMENT_ADMIN_TOKEN=ci-admin-token-0123456789abcdef0123456789",
    "spring.jpa.properties.hibernate.generate_statistics=true"
})
@AutoConfigureMockMvc
@Transactional
class ResumoStatusTests {
    @Autowired PagamentoRepository repository;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired MockMvc mockMvc;

    @Test
    void produzTotalEContagensComUmaConsultaIncluindoEstadosZerados() throws Exception {
        var pendente = new Pagamento(new BigDecimal("10.00"), "BRL");
        var aprovado = new Pagamento(new BigDecimal("20.00"), "BRL");
        aprovado.registrarDesfecho(StatusPagamento.APROVADO);
        repository.saveAllAndFlush(List.of(pendente, aprovado));

        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        mockMvc.perform(get("/api/pagamentos/resumo")
                        .header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.porStatus.PENDENTE").value(1))
                .andExpect(jsonPath("$.porStatus.APROVADO").value(1))
                .andExpect(jsonPath("$.porStatus.RECUSADO").value(0))
                .andExpect(jsonPath("$.porStatus.CANCELADO").value(0));
        assertEquals(1L, statistics.getQueryExecutionCount());
    }
}
