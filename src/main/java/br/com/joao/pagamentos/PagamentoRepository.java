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
    long countByTitular(String titular);
    Page<Pagamento> findByTitular(String titular, Pageable pageable);
    // Shared demo preserves its original IDs. Owner mode only accepts opaque receipts.
    String CONSULTA_IDENTIFICADOR = "select p from Pagamento p where p.titular = :titular and "
            + "((p.titular = '@demo' and p.id = :id) or (p.titular <> '@demo' and p.idPublico = :id))";

    @Query(CONSULTA_IDENTIFICADOR)
    Optional<Pagamento> buscarPorIdentificador(@Param("titular") String titular, @Param("id") Long id);
    boolean existsByIdPublico(Long idPublico);
    Page<Pagamento> findByStatusAndTitular(StatusPagamento status, String titular, Pageable pageable);
    Page<Pagamento> findByMoedaAndTitular(String moeda, String titular, Pageable pageable);
    Page<Pagamento> findByMoedaAndStatusAndTitular(String moeda, StatusPagamento status, String titular, Pageable pageable);

    Optional<Pagamento> findByChaveCriacaoAndTitular(String chaveCriacao, String titular);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(CONSULTA_IDENTIFICADOR)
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
    interface TotalMoeda {
        String getMoeda();
        long getQuantidade();
        java.math.BigDecimal getValorTotalRegistrado();
    }

    @Query("select p.moeda as moeda, count(p) as quantidade, sum(p.valor) as valorTotalRegistrado "
            + "from Pagamento p where p.titular = :titular group by p.moeda order by p.moeda")
    List<TotalMoeda> summarizeAllCurrencies(@Param("titular") String titular);

    @Query("select p.moeda as moeda, count(p) as quantidade, sum(p.valor) as valorTotalRegistrado "
            + "from Pagamento p where p.titular = :titular and p.status = :status group by p.moeda order by p.moeda")
    List<TotalMoeda> summarizeAllCurrenciesAndStatus(@Param("titular") String titular,
            @Param("status") StatusPagamento status);
}
