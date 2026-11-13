package app.carenet.gateway;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Plays auth-service and the backend services: records what reached it. Token "good" is valid, "admin" too. */
class Upstream {
    final HttpServer server;
    final AtomicInteger validations = new AtomicInteger();
    final CopyOnWriteArrayList<HttpExchange> seen = new CopyOnWriteArrayList<>();
    final Map<String, Map<String, String>> lastHeaders = new ConcurrentHashMap<>();
    volatile boolean authBroken;

    Upstream() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/auth/validate", ex -> {
            validations.incrementAndGet();
            String h = ex.getRequestHeaders().getFirst("Authorization");
            if (authBroken) reply(ex, 500, "{}");
            else if ("Bearer good-token-123".equals(h)) reply(ex, 200, "{\"userId\":\"u-1\",\"email\":\"staff@carenet.local\",\"name\":\"S\",\"role\":\"STAFF\"}");
            else reply(ex, 401, "{\"error\":\"unauthorized\"}");
        });
        server.createContext("/", ex -> {
            Map<String, String> h = new ConcurrentHashMap<>();
            ex.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(), String.join(",", v)));
            String uri = ex.getRequestURI().toString();
            lastHeaders.put(uri, h);
            reply(ex, 200, "{\"path\":\"" + uri + "\"}");
        });
        server.start();
    }

    String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    static void reply(HttpExchange ex, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }
}
