package app.carenet.billing;

import app.carenet.contracts.billing.*;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthGrpc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "carenet.grpc.port=0")
class BillingGrpcTest {
    @Autowired
    GrpcServer server;
    ManagedChannel channel;
    BillingServiceGrpc.BillingServiceBlockingStub billing;

    @BeforeEach
    void connect() {
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.port()).usePlaintext().build();
        billing = BillingServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void disconnect() { channel.shutdownNow(); }

    String newPatient() {
        String id = UUID.randomUUID().toString();
        billing.createBillingAccount(CreateAccountRequest.newBuilder().setPatientId(id).setName("Asha Verma").setEmail("Asha@Example.com").build());
        return id;
    }

    static Status.Code codeOf(Runnable r) {
        try {
            r.run();
            return Status.Code.OK;
        } catch (StatusRuntimeException e) {
            return e.getStatus().getCode();
        }
    }

    @Test
    void createIsIdempotentAndNumbersAccounts() {
        String id = UUID.randomUUID().toString();
        var req = CreateAccountRequest.newBuilder().setPatientId(id).setName("Ravi Kumar").setEmail("ravi@example.com").build();
        BillingAccount first = billing.createBillingAccount(req);
        BillingAccount again = billing.createBillingAccount(req);
        assertEquals(first.getAccountId(), again.getAccountId());
        assertTrue(first.getAccountNumber().matches("CN-\\d{6}"), first.getAccountNumber());
        assertEquals("ACTIVE", first.getStatus());
        assertEquals("INR", first.getCurrency());
        assertEquals(0, first.getBalanceMinor());
        String other = newPatient();
        assertNotEquals(first.getAccountNumber(), billing.getBillingAccount(AccountRef.newBuilder().setPatientId(other).build()).getAccount().getAccountNumber());
    }

    @Test
    void chargesAndPaymentsMoveTheBalanceThroughTheLedger() {
        String id = newPatient();
        billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription("Consultation").setAmountMinor(80000).build());
        billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription("Blood test").setAmountMinor(45050).build());
        AccountStatement s = billing.recordPayment(PaymentRequest.newBuilder().setPatientId(id).setAmountMinor(100000).setMethod("upi").setReference("UPI-123").build());
        assertEquals(25050, s.getAccount().getBalanceMinor());
        assertEquals(125050, s.getTotalChargedMinor());
        assertEquals(100000, s.getTotalPaidMinor());
        assertEquals(3, s.getEntriesCount());
        var newest = s.getEntries(0);
        assertEquals("PAYMENT", newest.getKind());
        assertEquals("UPI", newest.getMethod());
        assertEquals("UPI-123", newest.getReference());
        assertEquals(25050, newest.getBalanceAfterMinor());
        // overpaying leaves a credit (negative balance)
        s = billing.recordPayment(PaymentRequest.newBuilder().setPatientId(id).setAmountMinor(30000).setMethod("CASH").build());
        assertEquals(-4950, s.getAccount().getBalanceMinor());
    }

    @Test
    void idempotencyKeysPreventDoubleCharging() {
        String id = newPatient();
        var charge = ChargeRequest.newBuilder().setPatientId(id).setDescription("X-ray").setAmountMinor(120000).setIdempotencyKey("visit-9-xray").build();
        billing.addCharge(charge);
        AccountStatement s = billing.addCharge(charge);
        assertEquals(120000, s.getAccount().getBalanceMinor());
        assertEquals(1, s.getEntriesCount());
    }

    @Test
    void validationAndStatusCodes() {
        String id = newPatient();
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription("x").setAmountMinor(0).build())));
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription(" ").setAmountMinor(10).build())));
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription("big").setAmountMinor(Ledger.MAX_AMOUNT_MINOR + 1).build())));
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> billing.recordPayment(PaymentRequest.newBuilder().setPatientId(id).setAmountMinor(10).setMethod("BITCOIN").build())));
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> billing.getBillingAccount(AccountRef.newBuilder().setPatientId("not-a-uuid").build())));
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> billing.createBillingAccount(CreateAccountRequest.newBuilder().setPatientId(UUID.randomUUID().toString()).build())));
        assertEquals(Status.Code.NOT_FOUND, codeOf(() -> billing.getBillingAccount(AccountRef.newBuilder().setPatientId(UUID.randomUUID().toString()).build())));
    }

    @Test
    void closedAccountsKeepHistoryButRefuseNewEntries() {
        String id = newPatient();
        billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription("Consultation").setAmountMinor(50000).build());
        var ref = AccountRef.newBuilder().setPatientId(id).build();
        assertEquals("CLOSED", billing.closeBillingAccount(ref).getStatus());
        assertEquals("CLOSED", billing.closeBillingAccount(ref).getStatus());
        assertEquals(Status.Code.FAILED_PRECONDITION, codeOf(() -> billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription("more").setAmountMinor(1).build())));
        AccountStatement s = billing.getBillingAccount(ref);
        assertEquals(50000, s.getAccount().getBalanceMinor());
        assertEquals(1, s.getEntriesCount());
    }

    @Test
    void concurrentChargesAreAllCounted() throws Exception {
        String id = newPatient();
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 40; i++)
                fs.add(pool.submit(() -> billing.addCharge(ChargeRequest.newBuilder().setPatientId(id).setDescription("Dose").setAmountMinor(100).build())));
            for (var f : fs) f.get();
        }
        AccountStatement s = billing.getBillingAccount(AccountRef.newBuilder().setPatientId(id).build());
        assertEquals(4000, s.getAccount().getBalanceMinor());
        assertEquals(40, s.getEntriesCount());
        assertEquals(4000, s.getEntries(0).getBalanceAfterMinor());
    }

    @Test
    void standardHealthServiceAnswers() {
        var h = HealthGrpc.newBlockingStub(channel).check(HealthCheckRequest.getDefaultInstance());
        assertEquals(HealthCheckResponse.ServingStatus.SERVING, h.getStatus());
    }
}
