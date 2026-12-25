package br.com.joao.pagamentos;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaymentAccessFilterTests {
    private static final String READ = "ci-read-token-0123456789abcdef0123456789";
    private static final String ADMIN = "ci-admin-token-0123456789abcdef0123456789";

    private int request(PaymentAccessFilter filter, String method, String path, String token) throws Exception {
        var req = new MockHttpServletRequest(method, path);
        if (token != null) req.addHeader("Authorization", "Bearer " + token);
        var res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }

    @Test
    void rejectsMissingOrInvalidTokensAndReaderWrites() throws Exception {
        var filter = new PaymentAccessFilter(READ, ADMIN);
        assertEquals(401, request(filter, "GET", "/api/pagamentos", null));
        assertEquals(401, request(filter, "POST", "/api/pagamentos", "invalid"));
        assertEquals(403, request(filter, "POST", "/api/pagamentos", READ));
        assertEquals(200, request(filter, "GET", "/api/pagamentos", READ));
        assertEquals(200, request(filter, "POST", "/api/pagamentos", ADMIN));
        assertEquals(200, request(filter, "GET", "/api/pagamentos/status", null));
    }

    @Test
    void failsClosedWithoutDistinctConfiguredSecrets() throws Exception {
        assertEquals(503, request(new PaymentAccessFilter("", ""), "GET", "/api/pagamentos", READ));
        assertEquals(503, request(new PaymentAccessFilter(READ, READ), "GET", "/api/pagamentos", READ));
    }
    @Test
    void rejectsDuplicateAuthorizationAndAcceptsCaseInsensitiveScheme() throws Exception {
        var filter = new PaymentAccessFilter(READ, ADMIN);
        var duplicate = new MockHttpServletRequest("GET", "/api/pagamentos");
        duplicate.addHeader("Authorization", "Bearer " + READ);
        duplicate.addHeader("Authorization", "Bearer " + ADMIN);
        var rejected = new MockHttpServletResponse();
        filter.doFilter(duplicate, rejected, new MockFilterChain());
        assertEquals(401, rejected.getStatus());
        assertEquals("no-store", rejected.getHeader("Cache-Control"));

        var valid = new MockHttpServletRequest("GET", "/api/pagamentos");
        valid.addHeader("Authorization", "bEaReR " + READ);
        var accepted = new MockHttpServletResponse();
        filter.doFilter(valid, accepted, new MockFilterChain());
        assertEquals(200, accepted.getStatus());
        assertEquals("no-store", accepted.getHeader("Cache-Control"));
        assertEquals("nosniff", accepted.getHeader("X-Content-Type-Options"));
    }

    @Test
    void rejectsMalformedConfiguredTokensAndAcceptsValidBearerSpacing() throws Exception {
        for (String invalid : List.of(" ".repeat(32), READ + ",another", READ + " extra",
                READ + "\t", READ + "é", "x".repeat(8190))) {
            assertEquals(503, request(new PaymentAccessFilter(invalid, ADMIN),
                    "GET", "/api/pagamentos", invalid));
        }
        var filter = new PaymentAccessFilter(READ, ADMIN);
        var req = new MockHttpServletRequest("GET", "/api/pagamentos");
        req.addHeader("Authorization", "Bearer   " + READ);
        var response = new MockHttpServletResponse();
        filter.doFilter(req, response, new MockFilterChain());
        assertEquals(200, response.getStatus());
        for (String invalid : List.of(READ + ", Bearer " + ADMIN, READ + " ", READ + "\t")) {
            assertEquals(401, request(filter, "GET", "/api/pagamentos", invalid));
        }
    }

    @Test
    void rejectsOversizedCredential() throws Exception {
        var filter = new PaymentAccessFilter(READ, ADMIN);
        assertEquals(401, request(filter, "GET", "/api/pagamentos", "x".repeat(8193)));
    }

    @Test
    void auditsAuthenticatedNonReadDecisionsWithoutRequestData() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger("payment.authorization.audit");
        var previousLevel = logger.getLevel();
        var captured = new ListAppender<ILoggingEvent>();
        captured.start();
        logger.addAppender(captured);
        logger.setLevel(Level.INFO);
        try {
            var filter = new PaymentAccessFilter(READ, ADMIN);
            String path = "/api/pagamentos/synthetic-record/status";
            assertEquals(200, request(filter, "PUT", path, ADMIN));
            assertEquals(403, request(filter, "PUT", path, READ));
            assertEquals(401, request(filter, "PUT", path, "invalid"));
            assertEquals(200, request(filter, "GET", path, ADMIN));
            assertEquals(200, request(filter, "HEAD", path, READ));
            assertEquals(200, request(filter, "GET", "/api/pagamentos/status", null));

            assertEquals(List.of(
                "event=payment_access_decision outcome=granted credential=admin operation=non_read",
                "event=payment_access_decision outcome=denied credential=reader operation=non_read"
            ), captured.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(previousLevel);
            captured.stop();
        }
    }

    @Test
    void ownerAuditDoesNotRecordSensitiveRequestFieldsOrInventSuccessfulStatus() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger("payment.authorization.audit");
        var previousLevel = logger.getLevel();
        var captured = new ListAppender<ILoggingEvent>();
        captured.start();
        logger.addAppender(captured);
        logger.setLevel(Level.INFO);
        try {
            String digest = OwnerIsolationTests.hash(ADMIN);
            var filter = new PaymentAccessFilter("", "", "fixture_owner:" + digest);
            var req = new MockHttpServletRequest("POST", "/api/pagamentos/private-fixture-route");
            req.addHeader("Authorization", "Bearer " + ADMIN);
            req.addHeader("Idempotency-Key", "private-fixture-key");
            req.setContent("private-fixture-body".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThrows(ServletException.class, () -> filter.doFilter(req, new MockHttpServletResponse(),
                    (request, response) -> { throw new ServletException("private-fixture-failure"); }));
            assertEquals(200, request(filter, "GET", "/api/pagamentos", ADMIN));
            assertEquals(401, request(filter, "GET", "/api/pagamentos", READ));
            assertEquals(List.of(
                    "event=payment_owner_access actor=fixture_owner outcome=handler_error",
                    "event=payment_owner_access actor=fixture_owner status=200"
            ), captured.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(previousLevel);
            captured.stop();
        }
    }

}
