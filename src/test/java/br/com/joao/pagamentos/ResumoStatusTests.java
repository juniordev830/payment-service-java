package br.com.joao.pagamentos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
    @Test
    void resumeTodasMoedasEmUmaConsultaSemMisturarValores() throws Exception {
        var approved = new Pagamento(new BigDecimal("20.00"), "BRL");
        approved.registrarDesfecho(StatusPagamento.APROVADO);
        repository.saveAllAndFlush(List.of(approved,
                new Pagamento(new BigDecimal("10.00"), "BRL"),
                new Pagamento(new BigDecimal("2.50"), "USD")));
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        mockMvc.perform(get("/api/pagamentos/resumo/moedas")
                .header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].moeda").value("BRL"))
                .andExpect(jsonPath("$[0].quantidade").value(2))
                .andExpect(jsonPath("$[0].valorTotalRegistrado").value(30.0))
                .andExpect(jsonPath("$[1].moeda").value("USD"))
                .andExpect(jsonPath("$[1].valorTotalRegistrado").value(2.5));
        assertEquals(1L, statistics.getQueryExecutionCount());
        mockMvc.perform(get("/api/pagamentos/resumo/moedas?status=APROVADO")
                .header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].valorTotalRegistrado").value(20.0));
        for (String query : List.of("?status=", "?status=INVALIDO", "?status=PENDENTE&status=PENDENTE", "?status[]=PENDENTE")) {
            mockMvc.perform(get("/api/pagamentos/resumo/moedas" + query)
                    .header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/pagamentos/resumo/moedas"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejeitaFiltrosNaoSuportadosAntesDeConsultarRegistros() throws Exception {
        repository.saveAndFlush(new Pagamento(new BigDecimal("10.00"), "BRL"));
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        String token = "Bearer ci-read-token-0123456789abcdef0123456789";
        for (String path : List.of(
                "/api/pagamentos?statuz=RECUSADO",
                "/api/pagamentos?Status=RECUSADO",
                "/api/pagamentos?status%5B0%5D=RECUSADO",
                "/api/pagamentos/resumo?status=RECUSADO",
                "/api/pagamentos/resumo?moeda=USD",
                "/api/pagamentos/resumo/moeda?moeda=BRL&statuz=RECUSADO",
                "/api/pagamentos/resumo/moedas?moeda=USD",
                "/api/pagamentos/resumo/moedas?status=PENDENTE&page=1")) {
            mockMvc.perform(get(path).header("Authorization", token))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().string(""));
        }
        assertEquals(0L, statistics.getQueryExecutionCount());
        mockMvc.perform(get("/api/pagamentos/resumo").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
    }
}
