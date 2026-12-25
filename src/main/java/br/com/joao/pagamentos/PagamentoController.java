package br.com.joao.pagamentos;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/pagamentos")
public class PagamentoController {

    private final PagamentoRepository repository;
    private final Object creationLock = new Object();

    public PagamentoController(PagamentoRepository repository) {
        this.repository = repository;
    }

    // Both filtered and unfiltered results are bounded by the same pagination.
    @GetMapping
    public ResponseEntity<List<Pagamento>> listar(@RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) StatusPagamento status,
            @RequestParam(required = false) String moeda) {
        if (page < 0 || page > 100_000 || size < 1 || size > 50
                || (moeda != null && !moeda.matches("(?i)[a-z]{3}"))) {
            return ResponseEntity.badRequest().build();
        }
        PageRequest paging = PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("criadoEm"), Sort.Order.desc("id")));
        List<Pagamento> resultados;
        if (moeda == null) {
            resultados = (status == null ? repository.findByTitular(titular, paging)
                    : repository.findByStatusAndTitular(status, titular, paging)).getContent();
        } else {
            String codigo = moeda.toUpperCase(Locale.ROOT);
            resultados = (status == null ? repository.findByMoedaAndTitular(codigo, titular, paging)
                    : repository.findByMoedaAndStatusAndTitular(codigo, status, titular, paging)).getContent();
        }
        return ResponseEntity.ok(resultados);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Pagamento> buscarPorId(@RequestAttribute(PaymentAccessFilter.OWNER) String titular, @PathVariable Long id) {
        return repository.findByIdAndTitular(id, titular)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<Pagamento> criar(@RequestAttribute(PaymentAccessFilter.OWNER) String titular, @Valid @RequestBody CriarPagamentoRequest request,
            HttpServletRequest httpRequest) {
        var headers = httpRequest.getHeaders("Idempotency-Key");
        String moeda = request.moeda().toUpperCase(Locale.ROOT);
        if (headers == null || !headers.hasMoreElements()) {
            return created(repository.save(new Pagamento(request.valor(), moeda, null, titular)));
        }
        String key = headers.nextElement();
        if (headers.hasMoreElements() || !key.matches("[A-Za-z0-9._~-]{1,128}")) {
            return ResponseEntity.badRequest().build();
        }
        String digest = hashKey(Pagamento.DEMO.equals(titular) ? key : titular + ":" + key);
        // The local demo supports one process. Hold the lock until save's transaction commits;
        // the unique digest additionally prevents duplicate rows if storage is shared.
        synchronized (creationLock) {
            Pagamento existing = repository.findByChaveCriacaoAndTitular(digest, titular).orElse(null);
            if (existing != null) {
                if (existing.getValor().compareTo(request.valor()) != 0 || !existing.getMoeda().equals(moeda)) {
                    return ResponseEntity.status(HttpStatus.CONFLICT).build();
                }
                return ResponseEntity.ok().location(location(existing)).body(existing);
            }
            return created(repository.save(new Pagamento(request.valor(), moeda, digest, titular)));
        }
    }

    private static String hashKey(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static URI location(Pagamento pagamento) {
        // Resolving this against the POST URI preserves the client-facing context path.
        return URI.create("pagamentos/" + pagamento.getId());
    }

    private static ResponseEntity<Pagamento> created(Pagamento pagamento) {
        return ResponseEntity.created(location(pagamento)).body(pagamento);
    }

    public record StatusRequest(@NotNull StatusPagamento status) {}

    @Transactional
    @PutMapping("/{id}/status")
    public ResponseEntity<Pagamento> registrarStatus(@RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            @PathVariable Long id, @Valid @RequestBody StatusRequest request) {
        if (request.status() == StatusPagamento.PENDENTE) {
            return ResponseEntity.badRequest().build();
        }
        Pagamento pagamento = repository.buscarParaAtualizar(titular, id).orElse(null);
        if (pagamento == null) return ResponseEntity.notFound().build();
        if (!pagamento.registrarDesfecho(request.status())) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        return ResponseEntity.ok(pagamento);
    }

    @GetMapping("/resumo")
    public ResponseEntity<Map<String, Object>> resumo(@RequestAttribute(PaymentAccessFilter.OWNER) String titular) {
        Map<String, Long> porStatus = new LinkedHashMap<>();
        for (StatusPagamento status : StatusPagamento.values()) {
            porStatus.put(status.name(), 0L);
        }
        long total = 0;
        for (PagamentoRepository.ContagemStatus contagem : repository.contarAgrupadoPorStatus(titular)) {
            long quantidade = contagem.getQuantidade();
            porStatus.put(contagem.getStatus().name(), quantidade);
            total += quantidade;
        }
        Map<String, Object> resposta = new LinkedHashMap<>();
        resposta.put("total", total);
        resposta.put("porStatus", porStatus);
        return ResponseEntity.ok(resposta);
    }

    /**
     * Read-only sum of registered payments in a single currency.
     * Without a status it includes all registered states, not settled revenue.
     */
    @GetMapping("/resumo/moeda")
    public ResponseEntity<ResumoMoedaResponse> resumoPorMoeda(@RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            @RequestParam(required = false) String moeda,
            @RequestParam(name = "status", required = false) String filtroStatus) {
        if (moeda == null || !moeda.matches("(?i)[a-z]{3}")) {
            return ResponseEntity.badRequest().build();
        }
        String codigo = moeda.toUpperCase(Locale.ROOT);
        StatusPagamento selecionado;
        try {
            selecionado = filtroStatus == null ? null : StatusPagamento.valueOf(filtroStatus);
        } catch (IllegalArgumentException error) {
            return ResponseEntity.badRequest().build();
        }
        Object[] totals = (selecionado == null
                ? repository.summarizeRegisteredByCurrency(titular, codigo)
                : repository.summarizeRegisteredByCurrencyAndStatus(titular, codigo, selecionado)).get(0);
        long quantidade = ((Number) totals[0]).longValue();
        BigDecimal valor = totals[1] == null ? BigDecimal.ZERO : (BigDecimal) totals[1];
        return ResponseEntity.ok(new ResumoMoedaResponse(codigo, quantidade, valor));
    }

    @GetMapping("/status")
    public ResponseEntity<String> status() {
        return ResponseEntity.ok("Microsserviço de pagamentos disponível");
    }
}
