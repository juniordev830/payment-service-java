package br.com.joao.pagamentos;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PagamentoRepository extends JpaRepository<Pagamento, Long> {
    Page<Pagamento> findByStatus(StatusPagamento status, Pageable pageable);
    Page<Pagamento> findByMoeda(String moeda, Pageable pageable);
    Page<Pagamento> findByMoedaAndStatus(String moeda, StatusPagamento status, Pageable pageable);

    Optional<Pagamento> findByChaveCriacao(String chaveCriacao);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Pagamento p where p.id = :id")
    Optional<Pagamento> buscarParaAtualizar(@Param("id") Long id);

    interface ContagemStatus {
        StatusPagamento getStatus();
        long getQuantidade();
    }

    @Query("select p.status as status, count(p) as quantidade from Pagamento p group by p.status")
    List<ContagemStatus> contarAgrupadoPorStatus();

    /** One aggregate query, so count and sum refer to the same database snapshot. */
    @Query("select count(p), sum(p.valor) from Pagamento p where p.moeda = :moeda")
    List<Object[]> summarizeRegisteredByCurrency(@Param("moeda") String moeda);

    @Query("select count(p), sum(p.valor) from Pagamento p where p.moeda = :moeda and p.status = :status")
    List<Object[]> summarizeRegisteredByCurrencyAndStatus(
            @Param("moeda") String moeda, @Param("status") StatusPagamento status);
}
