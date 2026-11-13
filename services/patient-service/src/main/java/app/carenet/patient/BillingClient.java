package app.carenet.patient;

import app.carenet.common.ApiException;
import app.carenet.contracts.billing.*;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** gRPC client for billing-service, with a deadline on every call and statuses turned into API errors. */
@Component
public class BillingClient {
    private final ManagedChannel channel;
    private final BillingServiceGrpc.BillingServiceBlockingStub stub;
    private final long deadlineMs;

    public BillingClient(@Value("${carenet.billing.address}") String host, @Value("${carenet.billing.port}") int port,
                         @Value("${carenet.billing.deadline-ms:3000}") long deadlineMs) {
        this.channel = ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
        this.stub = BillingServiceGrpc.newBlockingStub(channel);
        this.deadlineMs = deadlineMs;
    }

    /** Connect at startup so the first registration doesn't pay for DNS, TCP and HTTP/2 setup. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    void connectEarly() {
        channel.getState(true);
    }

    @PreDestroy
    void close() {
        channel.shutdownNow();
    }

    private <T> T call(Function<BillingServiceGrpc.BillingServiceBlockingStub, T> fn) {
        try {
            return fn.apply(stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS));
        } catch (StatusRuntimeException e) {
            String msg = e.getStatus().getDescription();
            org.slf4j.LoggerFactory.getLogger(BillingClient.class).debug("billing call failed: {}", e.getStatus());
            throw switch (e.getStatus().getCode()) {
                case INVALID_ARGUMENT -> new ApiException(HttpStatus.BAD_REQUEST, "billing_rejected", msg, null);
                case NOT_FOUND -> new ApiException(HttpStatus.NOT_FOUND, "billing_account_not_found", "This patient has no billing account yet", null);
                case FAILED_PRECONDITION -> new ApiException(HttpStatus.CONFLICT, "billing_account_closed", msg, null);
                default -> ApiException.unavailable("billing_unavailable", "Billing is not reachable right now (" + e.getStatus().getCode() + "). Try again shortly.");
            };
        }
    }

    public BillingAccount open(String patientId, String name, String email) {
        return call(s -> s.createBillingAccount(CreateAccountRequest.newBuilder().setPatientId(patientId).setName(name).setEmail(email).build()));
    }

    public BillingAccount close(String patientId) {
        return call(s -> s.closeBillingAccount(AccountRef.newBuilder().setPatientId(patientId).build()));
    }

    public AccountStatement statement(String patientId) {
        return call(s -> s.getBillingAccount(AccountRef.newBuilder().setPatientId(patientId).build()));
    }

    public AccountStatement charge(String patientId, String description, long minor, String key) {
        var b = ChargeRequest.newBuilder().setPatientId(patientId).setDescription(description).setAmountMinor(minor);
        if (key != null) b.setIdempotencyKey(key);
        return call(s -> s.addCharge(b.build()));
    }

    public AccountStatement pay(String patientId, long minor, String method, String reference, String key) {
        var b = PaymentRequest.newBuilder().setPatientId(patientId).setAmountMinor(minor).setMethod(method);
        if (reference != null) b.setReference(reference);
        if (key != null) b.setIdempotencyKey(key);
        return call(s -> s.recordPayment(b.build()));
    }
}
