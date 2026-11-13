package app.carenet.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

/** Errors raised at the gateway itself, as JSON in the usual shape. A service that is down or slow is a 503/504, never a 500. */
@Component
@Order(-2)
public class EdgeErrors implements ErrorWebExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(EdgeErrors.class);

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) return Mono.error(ex);
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            if (root instanceof ConnectException || root instanceof TimeoutException) break;
            root = root.getCause();
        }
        if (ex instanceof ResponseStatusException rse) {
            HttpStatus status = HttpStatus.resolve(rse.getStatusCode().value());
            if (status == HttpStatus.NOT_FOUND) return Json.error(exchange, status, "not_found", "No such endpoint");
            if (status == HttpStatus.GATEWAY_TIMEOUT) return Json.error(exchange, status, "service_timeout", "A service took too long to answer. Try again.");
            if (status != null && status.is4xxClientError()) return Json.error(exchange, status, "bad_request", rse.getReason() == null ? status.getReasonPhrase() : rse.getReason());
        }
        if (root instanceof ConnectException || hasCause(ex, ConnectException.class) || hasCause(ex, java.net.UnknownHostException.class)) {
            log.warn("Service unreachable for {}: {}", exchange.getRequest().getPath(), ex.toString());
            return Json.error(exchange, HttpStatus.SERVICE_UNAVAILABLE, "service_unavailable", "This part of Carenet is restarting or unavailable. Try again shortly.");
        }
        if (hasCause(ex, TimeoutException.class)) return Json.error(exchange, HttpStatus.GATEWAY_TIMEOUT, "service_timeout", "A service took too long to answer. Try again.");
        log.error("Gateway error on {}", exchange.getRequest().getPath(), ex);
        return Json.error(exchange, HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "Something went wrong on our side");
    }

    private static boolean hasCause(Throwable t, Class<? extends Throwable> type) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) if (type.isInstance(c)) return true;
        return false;
    }
}
