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
    Page<Pagamento> findByTitular(String titular, Pageable pageable);
    Optional<Pagamento> findByIdAndTitular(Long id, String titular);
    Page<Pagamento> findByStatusAndTitular(StatusPagamento status, String titular, Pageable pageable);
    Page<Pagamento> findByMoedaAndTitular(String moeda, String titular, Pageable pageable);
    Page<Pagamento> findByMoedaAndStatusAndTitular(String moeda, StatusPagamento status, String titular, Pageable pageable);

    Optional<Pagamento> findByChaveCriacaoAndTitular(String chaveCriacao, String titular);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Pagamento p where p.id = :id and p.titular = :titular")
    Optional<Pagamento> buscarParaAtualizar(@Param("titular") String titular, @Param("id") Long id);

    interface ContagemStatus {
        StatusPagamento getStatus();
        long getQuantidade();
    }

    @Query("select p.status as status, count(p) as quantidade from Pagamento p where p.titular = :titular group by p.status")
    List<ContagemStatus> contarAgrupadoPorStatus(@Param("titular") String titular);

    /** One aggregate query, so count and sum refer to the same database snapshot. */
    @Query("select count(p), sum(p.valor) from Pagamento p where p.titular = :titular and p.moeda = :moeda")
    List<Object[]> summarizeRegisteredByCurrency(@Param("titular") String titular, @Param("moeda") String moeda);

    @Query("select count(p), sum(p.valor) from Pagamento p where p.titular = :titular and p.moeda = :moeda and p.status = :status")
    List<Object[]> summarizeRegisteredByCurrencyAndStatus(@Param("titular") String titular,
            @Param("moeda") String moeda, @Param("status") StatusPagamento status);
}
