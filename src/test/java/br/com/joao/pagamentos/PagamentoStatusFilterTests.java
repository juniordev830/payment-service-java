package br.com.joao.pagamentos;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "PAYMENT_READ_TOKEN=ci-read-token-0123456789abcdef0123456789",
    "PAYMENT_ADMIN_TOKEN=ci-admin-token-0123456789abcdef0123456789"
})
@AutoConfigureMockMvc
@Transactional
class PagamentoStatusFilterTests {
    @Autowired PagamentoRepository repository;
    @Autowired MockMvc mockMvc;

    @Test
    void filtraPagamentosPendentesSemAlterarFormatoDaLista() throws Exception {
        repository.saveAndFlush(new Pagamento(new BigDecimal("10.00"), "BRL"));
        repository.saveAndFlush(new Pagamento(new BigDecimal("20.00"), "BRL"));

        mockMvc.perform(get("/api/pagamentos").header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789").param("status", "PENDENTE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("PENDENTE"));

        mockMvc.perform(get("/api/pagamentos").header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789").param("status", "RECUSADO"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void mantemPaginacaoAoFiltrarPorStatus() throws Exception {
        repository.saveAndFlush(new Pagamento(new BigDecimal("10.00"), "BRL"));
        repository.saveAndFlush(new Pagamento(new BigDecimal("20.00"), "BRL"));

        mockMvc.perform(get("/api/pagamentos").header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789")
                        .param("status", "PENDENTE")
                        .param("page", "1")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(get("/api/pagamentos").header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789")
                        .param("status", "PENDENTE")
                        .param("size", "51"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void resumePagamentosPorStatus() throws Exception {
        repository.saveAndFlush(new Pagamento(new BigDecimal("10.00"), "BRL"));
        repository.saveAndFlush(new Pagamento(new BigDecimal("20.00"), "BRL"));

        mockMvc.perform(get("/api/pagamentos/resumo").header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.porStatus.PENDENTE").value(2));
    }

    @Test
    void rejeitaStatusDesconhecido() throws Exception {
        mockMvc.perform(get("/api/pagamentos").header("Authorization", "Bearer ci-read-token-0123456789abcdef0123456789").param("status", "PAGO"))
                .andExpect(status().isBadRequest());
    }
    @Test
    void filtraMoedaAntesDePaginarECombinaComStatus() throws Exception {
        repository.saveAndFlush(new Pagamento(new BigDecimal("10.00"), "BRL"));
        repository.saveAndFlush(new Pagamento(new BigDecimal("20.00"), "BRL"));
        repository.saveAndFlush(new Pagamento(new BigDecimal("30.00"), "USD"));
        var token = "Bearer ci-read-token-0123456789abcdef0123456789";

        mockMvc.perform(get("/api/pagamentos").header("Authorization", token)
                        .param("moeda", "brl").param("status", "PENDENTE").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].moeda").value("BRL"))
                .andExpect(jsonPath("$[0].valor").value(20.0));
        mockMvc.perform(get("/api/pagamentos").header("Authorization", token).param("moeda", "USD"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/pagamentos").header("Authorization", token)
                        .param("moeda", "USD").param("status", "RECUSADO"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/pagamentos").header("Authorization", token).param("moeda", ""))
                .andExpect(status().isBadRequest());
    }
    @Test
    void rejeitaStatusVazioSemAmpliarConsulta() throws Exception {
        repository.saveAndFlush(new Pagamento(new BigDecimal("10.00"), "BRL"));
        var token = "Bearer ci-read-token-0123456789abcdef0123456789";
        var path = "/api/pagamentos";
        mockMvc.perform(get(path).header("Authorization", token).param("status", ""))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).header("Authorization", token).param("status", " PENDENTE "))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).header("Authorization", token).param("status[]", "PENDENTE"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void rejeitaPaginacaoExplicitamenteVazia() throws Exception {
        var token = "Bearer ci-read-token-0123456789abcdef0123456789";
        for (String nome : new String[]{"page", "size"}) {
            mockMvc.perform(get("/api/pagamentos").header("Authorization", token).param(nome, ""))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void rejeitaFiltrosRepetidosInclusiveValoresIguais() throws Exception {
        var token = "Bearer ci-read-token-0123456789abcdef0123456789";
        for (String[] filtro : new String[][]{
                {"status", "PENDENTE", "RECUSADO"}, {"status", "PENDENTE", "PENDENTE"},
                {"page", "0", "1"}, {"size", "1", "2"}, {"moeda", "BRL", "USD"}}) {
            mockMvc.perform(get("/api/pagamentos").header("Authorization", token).param(filtro[0], filtro[1], filtro[2]))
                    .andExpect(status().isBadRequest());
        }
    }
}
