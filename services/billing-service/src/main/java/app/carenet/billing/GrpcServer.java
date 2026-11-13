package app.carenet.billing;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.protobuf.services.HealthStatusManager;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Runs the gRPC server alongside Spring: billing, the standard health service and reflection (for grpcurl). */
@Component
public class GrpcServer implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(GrpcServer.class);
    private final BillingGrpcService billing;
    private final int port;
    private final HealthStatusManager health = new HealthStatusManager();
    private Server server;

    public GrpcServer(BillingGrpcService billing, @Value("${carenet.grpc.port:9001}") int port) {
        this.billing = billing;
        this.port = port;
    }

    @Override
    public void start() {
        try {
            server = ServerBuilder.forPort(port)
                    .executor(Executors.newVirtualThreadPerTaskExecutor())
                    .addService(billing)
                    .addService(health.getHealthService())
                    .addService(ProtoReflectionServiceV1.newInstance())
                    .build()
                    .start();
            health.setStatus("", HealthCheckResponse.ServingStatus.SERVING);
            log.info("billing gRPC listening on {}", server.getPort());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not start gRPC on port " + port, e);
        }
    }

    @Override
    public void stop() {
        if (server == null) return;
        health.enterTerminalState();
        server.shutdown();
        try {
            if (!server.awaitTermination(10, TimeUnit.SECONDS)) server.shutdownNow();
        } catch (InterruptedException e) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return server != null && !server.isShutdown();
    }

    public int port() { return server.getPort(); }
}
