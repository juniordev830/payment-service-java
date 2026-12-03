package br.com.joao.pagamentos;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Authenticates every request except the exact public status endpoint. */
@Component
public final class PaymentAccessFilter extends OncePerRequestFilter {
    private static final Logger AUTHORIZATION_AUDIT = LoggerFactory.getLogger("payment.authorization.audit");
    private final byte[] readToken;
    private final byte[] adminToken;

    public PaymentAccessFilter(
            @Value("${PAYMENT_READ_TOKEN:}") String readToken,
            @Value("${PAYMENT_ADMIN_TOKEN:}") String adminToken) {
        this.readToken = readToken.getBytes(StandardCharsets.UTF_8);
        this.adminToken = adminToken.getBytes(StandardCharsets.UTF_8);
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
        if (readToken.length < 32 || adminToken.length < 32 ||
                MessageDigest.isEqual(readToken, adminToken)) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Payment tokens are not configured");
            return;
        }
        var headers = request.getHeaders("Authorization");
        String authorization = headers != null && headers.hasMoreElements() ? headers.nextElement() : null;
        if (headers != null && headers.hasMoreElements()) {
            authorization = null;
        }
        byte[] supplied = authorization != null && authorization.length() <= 8192
                && authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                ? authorization.substring(7).getBytes(StandardCharsets.UTF_8) : new byte[0];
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
        chain.doFilter(request, response);
    }
}
