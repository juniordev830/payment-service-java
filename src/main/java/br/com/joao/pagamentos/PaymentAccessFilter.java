package br.com.joao.pagamentos;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Authenticates every request except the exact public status endpoint. */
@Component
public final class PaymentAccessFilter extends OncePerRequestFilter {
    private static final Logger AUTHORIZATION_AUDIT = LoggerFactory.getLogger("payment.authorization.audit");
    private static final int MAX_AUTHORIZATION_LENGTH = 8192;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]+=*");
    private static final Pattern BEARER = Pattern.compile("Bearer +([A-Za-z0-9._~+/-]+=*)",
            Pattern.CASE_INSENSITIVE);
    private final boolean configured;
    private final byte[] readToken;
    private final byte[] adminToken;

    static final String OWNER = "br.com.joao.pagamentos.PaymentAccessFilter.owner";
    private final java.util.Map<String, byte[]> owners = new java.util.HashMap<>();

    PaymentAccessFilter(String read, String admin) {
        this(read, admin, "");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PaymentAccessFilter(
            @Value("${PAYMENT_READ_TOKEN:}") String readToken,
            @Value("${PAYMENT_ADMIN_TOKEN:}") String adminToken,
            @Value("${PAYMENT_OWNER_TOKENS:}") String accounts) {
        if (!accounts.isEmpty()) {
            if (!readToken.isEmpty() || !adminToken.isEmpty()) {
                throw new IllegalArgumentException("Choose a single payment authentication mode");
            }
            for (String entry : accounts.split(",", -1)) {
                String[] pair = entry.split(":", 2);
                if (pair.length != 2 || !pair[0].matches("[a-z0-9_-]{1,48}") ||
                        !pair[1].matches("[0-9a-f]{64}") || owners.containsKey(pair[0])) {
                    throw new IllegalArgumentException("Invalid payment owner configuration");
                }
                byte[] digest = java.util.HexFormat.of().parseHex(pair[1]);
                if (owners.values().stream().anyMatch(value -> MessageDigest.isEqual(value, digest))) {
                    throw new IllegalArgumentException("A credential must identify exactly one owner");
                }
                owners.put(pair[0], digest);
            }
        }
        this.readToken = readToken.getBytes(StandardCharsets.UTF_8);
        this.adminToken = adminToken.getBytes(StandardCharsets.UTF_8);
        this.configured = validConfiguredToken(readToken) && validConfiguredToken(adminToken)
                && !MessageDigest.isEqual(this.readToken, this.adminToken);
    }

    private static boolean validConfiguredToken(String token) {
        return token.length() >= 32 && token.length() <= MAX_AUTHORIZATION_LENGTH - 7
                && TOKEN.matcher(token).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        // Default-deny avoids differences between raw URI and MVC route normalization
        // (context paths, encoded characters and matrix parameters).
        String publicStatus = request.getContextPath() + "/api/pagamentos/status";
        if (request.getRequestURI().equals(publicStatus) && request.getMethod().equals("GET")) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        if (!configured && owners.isEmpty()) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Payment tokens are not configured");
            return;
        }
        var headers = request.getHeaders("Authorization");
        String authorization = headers != null && headers.hasMoreElements() ? headers.nextElement() : null;
        if (headers != null && headers.hasMoreElements()) {
            authorization = null;
        }
        var credential = authorization != null && authorization.length() <= MAX_AUTHORIZATION_LENGTH
                ? BEARER.matcher(authorization) : null;
        byte[] supplied = credential != null && credential.matches()
                ? credential.group(1).getBytes(StandardCharsets.UTF_8) : new byte[0];
        if (!owners.isEmpty()) {
            String owner = null;
            if (supplied.length >= 32) {
                byte[] digest;
                try {
                    digest = MessageDigest.getInstance("SHA-256").digest(supplied);
                } catch (java.security.NoSuchAlgorithmException ex) {
                    throw new ServletException(ex);
                }
                for (var account : owners.entrySet()) {
                    if (MessageDigest.isEqual(account.getValue(), digest)) owner = account.getKey();
                }
            }
            if (owner == null) {
                response.setHeader("WWW-Authenticate", "Bearer");
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            request.setAttribute(OWNER, owner);
            boolean completed = false;
            try {
                chain.doFilter(request, response);
                completed = true;
            } finally {
                // A propagated exception can become HTTP 500 only after the filter returns.
                if (completed) {
                    AUTHORIZATION_AUDIT.info("event=payment_owner_access actor={} status={}", owner, response.getStatus());
                } else {
                    AUTHORIZATION_AUDIT.info("event=payment_owner_access actor={} outcome=handler_error", owner);
                }
            }
            return;
        }
        boolean admin = MessageDigest.isEqual(supplied, adminToken);
        boolean reader = MessageDigest.isEqual(supplied, readToken);
        if (!admin && !reader) {
            response.setHeader("WWW-Authenticate", "Bearer");
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        if (!request.getMethod().equals("GET") && !request.getMethod().equals("HEAD")) {
            // Fixed messages only: never incorporate values supplied by a request.
            if (!admin) {
                AUTHORIZATION_AUDIT.info("event=payment_access_decision outcome=denied credential=reader operation=non_read");
                response.sendError(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            AUTHORIZATION_AUDIT.info("event=payment_access_decision outcome=granted credential=admin operation=non_read");
        }
        request.setAttribute(OWNER, Pagamento.DEMO);
        chain.doFilter(request, response);
    }
}
