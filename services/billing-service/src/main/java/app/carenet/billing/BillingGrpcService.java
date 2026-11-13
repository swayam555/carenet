package app.carenet.billing;

import app.carenet.contracts.billing.*;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/** The gRPC face of the ledger. Business failures become proper status codes, never UNKNOWN. */
@Component
public class BillingGrpcService extends BillingServiceGrpc.BillingServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(BillingGrpcService.class);
    private final Ledger ledger;

    public BillingGrpcService(Ledger ledger) {
        this.ledger = ledger;
    }

    private <T> void answer(StreamObserver<T> out, Supplier<T> work) {
        try {
            out.onNext(work.get());
            out.onCompleted();
        } catch (BillingException e) {
            out.onError(Status.fromCode(e.code()).withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            log.error("billing call failed", e);
            out.onError(Status.INTERNAL.withDescription("Billing failed unexpectedly").asRuntimeException());
        }
    }

    static BillingAccount toProto(Account a) {
        return BillingAccount.newBuilder()
                .setAccountId(a.getId().toString())
                .setPatientId(a.getPatientId().toString())
                .setAccountNumber("CN-%06d".formatted(a.getAccountNumber()))
                .setStatus(a.getStatus())
                .setCurrency(a.getCurrency())
                .setBalanceMinor(a.getBalanceMinor())
                .setCreatedAt(a.getCreatedAt().toInstant().toString())
                .build();
    }

    static AccountStatement toProto(Ledger.Statement s) {
        var b = AccountStatement.newBuilder().setAccount(toProto(s.account()))
                .setTotalChargedMinor(s.totalCharged()).setTotalPaidMinor(s.totalPaid());
        for (var e : s.entries()) {
            var eb = app.carenet.contracts.billing.LedgerEntry.newBuilder()
                    .setId(e.getId().toString()).setKind(e.getKind()).setDescription(e.getDescription())
                    .setAmountMinor(e.getAmountMinor()).setBalanceAfterMinor(e.getBalanceAfterMinor())
                    .setCreatedAt(e.getCreatedAt().toInstant().toString());
            if (e.getMethod() != null) eb.setMethod(e.getMethod());
            if (e.getReference() != null) eb.setReference(e.getReference());
            b.addEntries(eb);
        }
        return b.build();
    }

    @Override
    public void createBillingAccount(CreateAccountRequest r, StreamObserver<BillingAccount> out) {
        answer(out, () -> {
            Account a = ledger.open(r.getPatientId(), r.getName(), r.getEmail());
            log.info("billing account {} ready for patient {}", a.getAccountNumber(), a.getPatientId());
            return toProto(a);
        });
    }

    @Override
    public void getBillingAccount(AccountRef r, StreamObserver<AccountStatement> out) {
        answer(out, () -> toProto(ledger.statement(r.getPatientId())));
    }

    @Override
    public void addCharge(ChargeRequest r, StreamObserver<AccountStatement> out) {
        answer(out, () -> toProto(ledger.charge(r.getPatientId(), r.getDescription(), r.getAmountMinor(), r.getIdempotencyKey())));
    }

    @Override
    public void recordPayment(PaymentRequest r, StreamObserver<AccountStatement> out) {
        answer(out, () -> toProto(ledger.pay(r.getPatientId(), r.getAmountMinor(), r.getMethod(), r.getReference(), r.getIdempotencyKey())));
    }

    @Override
    public void closeBillingAccount(AccountRef r, StreamObserver<BillingAccount> out) {
        answer(out, () -> toProto(ledger.close(r.getPatientId())));
    }
}
