package br.com.joao.pagamentos;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "pagamentos")
public class Pagamento {

    static final String DEMO = "@demo";

    @Column(nullable = false, length = 48, updatable = false)
    private String titular = DEMO;

    // The database sequence is internal: in owner mode it would reveal activity of other owners.
    @Column(unique = true, updatable = false)
    private Long idPublico;

    Pagamento(BigDecimal valor, String moeda, String chave, String titular, Long idPublico) {
        this(valor, moeda, chave);
        this.titular = java.util.Objects.requireNonNull(titular);
        if (DEMO.equals(titular) != (idPublico == null)) {
            throw new IllegalArgumentException("Invalid payment identifier scope");
        }
        this.idPublico = idPublico;
    }

    Long identificadorExposto() {
        // Never expose a raw internal id from unsupported legacy owner data.
        return DEMO.equals(titular) ? id : java.util.Objects.requireNonNull(idPublico,
                "Owner receipt requires an opaque identifier");
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal valor;

    @Column(nullable = false, length = 3)
    private String moeda;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StatusPagamento status = StatusPagamento.PENDENTE;

    @Column(nullable = false, updatable = false)
    private Instant criadoEm;

    protected Pagamento() {
        // Construtor exigido pelo JPA.
    }

    public Pagamento(BigDecimal valor, String moeda) {
        this.valor = valor;
        this.moeda = moeda;
        this.status = StatusPagamento.PENDENTE;
    }

    // Nullable for existing clients; only the digest is stored and never exposed by the API.
    @Column(unique = true, length = 64, updatable = false)
    private String chaveCriacao;

    Pagamento(BigDecimal valor, String moeda, String chaveCriacao) {
        this(valor, moeda);
        this.chaveCriacao = chaveCriacao;
    }

    @PrePersist
    void prepararPersistencia() {
        if (criadoEm == null) {
            // Match H2 TIMESTAMP's microsecond precision before returning the new entity.
            criadoEm = Instant.now().truncatedTo(ChronoUnit.MICROS);
        }
        if (status == null) {
            status = StatusPagamento.PENDENTE;
        }
    }

    public Long getId() { return id; }
    public BigDecimal getValor() { return valor; }
    public String getMoeda() { return moeda; }
    public StatusPagamento getStatus() { return status; }
    public Instant getCriadoEm() { return criadoEm; }

    boolean registrarDesfecho(StatusPagamento desfecho) {
        if (status == desfecho) return true;
        if (status != StatusPagamento.PENDENTE) return false;
        status = desfecho;
        return true;
    }
}
