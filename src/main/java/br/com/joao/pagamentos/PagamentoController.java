package br.com.joao.pagamentos;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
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

    // 52 random bits, entirely in JavaScript's exact integer range, distinct from normal demo sequences.
    private static final long MIN_PUBLIC_ID = 1L << 52;
    private static final long MAX_PUBLIC_ID_EXCLUSIVE = 1L << 53;
    private final SecureRandom random = new SecureRandom();
    private final PagamentoRepository repository;
    private final Object creationLock = new Object();
    private final int maxRecordsPerOwner;

    public PagamentoController(PagamentoRepository repository,
            @Value("${payment.demo.max-records-per-owner:10000}") int maxRecordsPerOwner) {
        if (maxRecordsPerOwner < 1 || maxRecordsPerOwner > 10_000) {
            throw new IllegalArgumentException("Demo record capacity must be between 1 and 10000");
        }
        this.repository = repository;
        this.maxRecordsPerOwner = maxRecordsPerOwner;
    }

    // Both filtered and unfiltered results are bounded by the same pagination.
    @GetMapping
    public ResponseEntity<List<PagamentoResponse>> listar(@RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(name = "status", required = false) String filtroStatus,
            @RequestParam(required = false) String moeda, HttpServletRequest httpRequest) {
        if (!filtrosValidos(httpRequest, "page", "size", "status", "moeda") || page < 0 || page > 100_000 || size < 1 || size > 50
                || (moeda != null && !moeda.matches("(?i)[a-z]{3}"))) {
            return ResponseEntity.badRequest().build();
        }
        StatusPagamento status;
        try {
            status = filtroStatus == null ? null : StatusPagamento.valueOf(filtroStatus);
        } catch (IllegalArgumentException error) {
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
        return ResponseEntity.ok(resultados.stream().map(PagamentoResponse::de).toList());
    }

    @GetMapping("/{id}")
    public ResponseEntity<PagamentoResponse> buscarPorId(@RequestAttribute(PaymentAccessFilter.OWNER) String titular, @PathVariable Long id) {
        return repository.buscarPorIdentificador(titular, id)
                .map(PagamentoResponse::de)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<PagamentoResponse> criar(@RequestAttribute(PaymentAccessFilter.OWNER) String titular, @Valid @RequestBody CriarPagamentoRequest request,
            HttpServletRequest httpRequest) {
        var headers = httpRequest.getHeaders("Idempotency-Key");
        String moeda = request.moeda().toUpperCase(Locale.ROOT);
        if (headers == null || !headers.hasMoreElements()) {
            synchronized (creationLock) {
                return criarSeHouverCapacidade(request.valor(), moeda, null, titular);
            }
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
                return ResponseEntity.ok().location(location(existing)).body(PagamentoResponse.de(existing));
            }
            return criarSeHouverCapacidade(request.valor(), moeda, digest, titular);
        }
    }

    // All admissions share creationLock; retries are resolved before this check.
    // Count terminal records too: a full catalog never evicts records or their replay keys.
    private ResponseEntity<PagamentoResponse> criarSeHouverCapacidade(
            BigDecimal valor, String moeda, String digest, String titular) {
        if (repository.countByTitular(titular) >= maxRecordsPerOwner) {
            return ResponseEntity.status(HttpStatus.INSUFFICIENT_STORAGE).build();
        }
        return created(gravar(valor, moeda, digest, titular));
    }

    // Called with creationLock held; the DB unique constraint is an additional integrity guard.
    private Pagamento gravar(BigDecimal valor, String moeda, String digest, String titular) {
        Long idPublico = null;
        if (!Pagamento.DEMO.equals(titular)) {
            do {
                idPublico = random.nextLong(MIN_PUBLIC_ID, MAX_PUBLIC_ID_EXCLUSIVE);
            } while (repository.existsByIdPublico(idPublico));
        }
        return repository.save(new Pagamento(valor, moeda, digest, titular, idPublico));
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
        return URI.create("pagamentos/" + pagamento.identificadorExposto());
    }

    private static ResponseEntity<PagamentoResponse> created(Pagamento pagamento) {
        return ResponseEntity.created(location(pagamento)).body(PagamentoResponse.de(pagamento));
    }

    public record StatusRequest(@NotNull StatusPagamento status) {}

    @Transactional
    @PutMapping("/{id}/status")
    public ResponseEntity<PagamentoResponse> registrarStatus(@RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            @PathVariable Long id, @Valid @RequestBody StatusRequest request) {
        if (request.status() == StatusPagamento.PENDENTE) {
            return ResponseEntity.badRequest().build();
        }
        Pagamento pagamento = repository.buscarParaAtualizar(titular, id).orElse(null);
        if (pagamento == null) return ResponseEntity.notFound().build();
        if (!pagamento.registrarDesfecho(request.status())) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        return ResponseEntity.ok(PagamentoResponse.de(pagamento));
    }

    @GetMapping("/resumo")
    public ResponseEntity<Map<String, Object>> resumo(@RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            HttpServletRequest request) {
        if (!filtrosValidos(request)) return ResponseEntity.badRequest().build();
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

    /** Read-only admission information for the currently authenticated catalog. */
    public record CapacidadeResponse(int limite, long registros, long restantes) {}

    @GetMapping("/resumo/capacidade")
    public ResponseEntity<CapacidadeResponse> capacidade(
            @RequestAttribute(PaymentAccessFilter.OWNER) String titular, HttpServletRequest request) {
        // No filters: a partial count could incorrectly suggest free slots.
        if (!filtrosValidos(request)) return ResponseEntity.badRequest().build();
        long registros = repository.countByTitular(titular);
        return ResponseEntity.ok(new CapacidadeResponse(maxRecordsPerOwner, registros,
                Math.max(0L, maxRecordsPerOwner - registros)));
    }

    /**
     * Read-only sum of registered payments in a single currency.
     * Without a status it includes all registered states, not settled revenue.
     */
    @GetMapping("/resumo/moeda")
    public ResponseEntity<ResumoMoedaResponse> resumoPorMoeda(@RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            @RequestParam(required = false) String moeda,
            @RequestParam(name = "status", required = false) String filtroStatus, HttpServletRequest httpRequest) {
        if (!filtrosValidos(httpRequest, "moeda", "status") || moeda == null || !moeda.matches("(?i)[a-z]{3}")) {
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

    /** Aggregate the local demo records by currency, never combining unlike currencies. */
    @GetMapping("/resumo/moedas")
    public ResponseEntity<List<ResumoMoedaResponse>> resumoTodasMoedas(
            @RequestAttribute(PaymentAccessFilter.OWNER) String titular,
            @RequestParam(name = "status", required = false) String filtroStatus, HttpServletRequest httpRequest) {
        if (!filtrosValidos(httpRequest, "status")) {
            return ResponseEntity.badRequest().build();
        }
        StatusPagamento selecionado;
        try {
            selecionado = filtroStatus == null ? null : StatusPagamento.valueOf(filtroStatus);
        } catch (IllegalArgumentException error) {
            return ResponseEntity.badRequest().build();
        }
        var grupos = selecionado == null ? repository.summarizeAllCurrencies(titular)
                : repository.summarizeAllCurrenciesAndStatus(titular, selecionado);
        return ResponseEntity.ok(grupos.stream().map(g -> new ResumoMoedaResponse(
                g.getMoeda(), g.getQuantidade(), g.getValorTotalRegistrado())).toList());
    }

    // Do not silently ignore mistyped or unsupported filters: they can broaden a query.
    // Defaults apply only when a scalar filter is absent, not when supplied empty.
    // Check servlet values before any query; MVC may coerce arrays to the first item.
    private static boolean filtrosValidos(HttpServletRequest request, String... nomes) {
        List<String> permitidos = List.of(nomes);
        for (var parametro : request.getParameterMap().entrySet()) {
            String[] valores = parametro.getValue();
            if (!permitidos.contains(parametro.getKey()) || valores.length != 1 || valores[0].isBlank()) {
                return false;
            }
            // Spring accepts hexadecimal notation, signs and some whitespace in
            // numeric conversion. Require decimal digits in the original parameter.
            if (("page".equals(parametro.getKey()) || "size".equals(parametro.getKey()))
                    && !valores[0].matches("[0-9]+")) {
                return false;
            }
        }
        return true;
    }

    @GetMapping("/status")
    public ResponseEntity<String> status() {
        return ResponseEntity.ok("Microsserviço de pagamentos disponível");
    }
}
