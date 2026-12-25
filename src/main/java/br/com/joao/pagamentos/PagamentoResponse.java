package br.com.joao.pagamentos;

import java.math.BigDecimal;
import java.time.Instant;

/** Explicit wire representation; never serialize owner mode database ids or private ownership/digest fields. */
public record PagamentoResponse(Long id, BigDecimal valor, String moeda, StatusPagamento status, Instant criadoEm) {
    static PagamentoResponse de(Pagamento pagamento) {
        return new PagamentoResponse(pagamento.identificadorExposto(), pagamento.getValor(), pagamento.getMoeda(),
                pagamento.getStatus(), pagamento.getCriadoEm());
    }
}
