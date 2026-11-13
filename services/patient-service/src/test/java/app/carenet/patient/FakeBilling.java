package app.carenet.patient;

import app.carenet.contracts.billing.*;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** An in-memory billing-service on a real port. Flip {@link #down} to make every call fail with UNAVAILABLE. */
class FakeBilling extends BillingServiceGrpc.BillingServiceImplBase {
    volatile boolean down;
    final Map<String, BillingAccount> accounts = new ConcurrentHashMap<>();
    final Map<String, List<LedgerEntry>> entries = new ConcurrentHashMap<>();
    private final AtomicInteger numbers = new AtomicInteger(1000);
    final Server server;

    FakeBilling() {
        try {
            server = ServerBuilder.forPort(0).addService(this).build().start();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    int port() { return server.getPort(); }

    private boolean fail(StreamObserver<?> out) {
        if (down) out.onError(Status.UNAVAILABLE.withDescription("billing down").asRuntimeException());
        return down;
    }

    private AccountStatement statement(String pid) {
        BillingAccount a = accounts.get(pid);
        List<LedgerEntry> list = new ArrayList<>(entries.getOrDefault(pid, List.of()));
        java.util.Collections.reverse(list);
        long charged = list.stream().filter(e -> e.getKind().equals("CHARGE")).mapToLong(LedgerEntry::getAmountMinor).sum();
        long paid = list.stream().filter(e -> e.getKind().equals("PAYMENT")).mapToLong(LedgerEntry::getAmountMinor).sum();
        return AccountStatement.newBuilder().setAccount(a).addAllEntries(list).setTotalChargedMinor(charged).setTotalPaidMinor(paid).build();
    }

    @Override
    public void createBillingAccount(CreateAccountRequest r, StreamObserver<BillingAccount> out) {
        if (fail(out)) return;
        BillingAccount a = accounts.compute(r.getPatientId(), (k, old) -> (old == null
                ? BillingAccount.newBuilder().setAccountId("acc-" + k).setPatientId(k).setAccountNumber("CN-%06d".formatted(numbers.incrementAndGet()))
                .setStatus("ACTIVE").setCurrency("INR").setCreatedAt("2026-11-13T10:00:00Z")
                : old.toBuilder()).setBalanceMinor(old == null ? 0 : old.getBalanceMinor()).build());
        holders.put(r.getPatientId(), r.getName() + " <" + r.getEmail() + ">");
        out.onNext(a);
        out.onCompleted();
    }

    final Map<String, String> holders = new ConcurrentHashMap<>();

    @Override
    public void getBillingAccount(AccountRef r, StreamObserver<AccountStatement> out) {
        if (fail(out)) return;
        if (!accounts.containsKey(r.getPatientId())) {
            out.onError(Status.NOT_FOUND.withDescription("no account").asRuntimeException());
            return;
        }
        out.onNext(statement(r.getPatientId()));
        out.onCompleted();
    }

    private void move(String pid, String kind, String desc, long amount, String method, String ref, StreamObserver<AccountStatement> out) {
        BillingAccount a = accounts.get(pid);
        if (a == null) {
            out.onError(Status.NOT_FOUND.asRuntimeException());
            return;
        }
        if (!a.getStatus().equals("ACTIVE")) {
            out.onError(Status.FAILED_PRECONDITION.withDescription("Billing account " + a.getAccountNumber() + " is closed").asRuntimeException());
            return;
        }
        long bal = a.getBalanceMinor() + (kind.equals("CHARGE") ? amount : -amount);
        accounts.put(pid, a.toBuilder().setBalanceMinor(bal).build());
        entries.computeIfAbsent(pid, k -> new ArrayList<>()).add(LedgerEntry.newBuilder().setId("e" + System.nanoTime()).setKind(kind)
                .setDescription(desc).setAmountMinor(amount).setMethod(method).setReference(ref).setBalanceAfterMinor(bal).setCreatedAt("2026-11-13T10:05:00Z").build());
        out.onNext(statement(pid));
        out.onCompleted();
    }

    @Override
    public void addCharge(ChargeRequest r, StreamObserver<AccountStatement> out) {
        if (fail(out)) return;
        move(r.getPatientId(), "CHARGE", r.getDescription(), r.getAmountMinor(), "", "", out);
    }

    @Override
    public void recordPayment(PaymentRequest r, StreamObserver<AccountStatement> out) {
        if (fail(out)) return;
        move(r.getPatientId(), "PAYMENT", "Payment by " + r.getMethod().toLowerCase(), r.getAmountMinor(), r.getMethod(), r.getReference(), out);
    }

    @Override
    public void closeBillingAccount(AccountRef r, StreamObserver<BillingAccount> out) {
        if (fail(out)) return;
        BillingAccount a = accounts.computeIfPresent(r.getPatientId(), (k, old) -> old.toBuilder().setStatus("CLOSED").build());
        if (a == null) {
            out.onError(Status.NOT_FOUND.asRuntimeException());
            return;
        }
        out.onNext(a);
        out.onCompleted();
    }
}
