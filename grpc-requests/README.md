# Calling billing-service with grpcurl

billing-service speaks gRPC on port 9001 inside the compose network only. It has
server reflection, so grpcurl needs no `.proto` file. Run grpcurl as a container on
the same network:

```bash
alias grpc='docker run --rm -i --network carenet_carenet fullstorydev/grpcurl -plaintext'
```

Amounts are in paise (`125050` = ₹1,250.50).

```bash
# What is on offer
grpc billing-service:9001 list
grpc billing-service:9001 describe carenet.billing.v1.BillingService

# Health
grpc -d '{"service":""}' billing-service:9001 grpc.health.v1.Health/Check

# Open an account (calling it twice for the same patient returns the same account)
grpc -d '{"patient_id":"7b1f0c4e-0000-4000-8000-000000000001","name":"Test Patient","email":"test@example.com"}' \
  billing-service:9001 carenet.billing.v1.BillingService/CreateBillingAccount

# Charge, with an idempotency key so a retry cannot double-bill
grpc -d '{"patient_id":"7b1f0c4e-0000-4000-8000-000000000001","description":"X-ray","amount_minor":125050,"idempotency_key":"xray-1"}' \
  billing-service:9001 carenet.billing.v1.BillingService/AddCharge

# Payment
grpc -d '{"patient_id":"7b1f0c4e-0000-4000-8000-000000000001","amount_minor":100000,"method":"UPI","reference":"UPI-1","idempotency_key":"pay-1"}' \
  billing-service:9001 carenet.billing.v1.BillingService/RecordPayment

# Statement
grpc -d '{"patient_id":"7b1f0c4e-0000-4000-8000-000000000001"}' \
  billing-service:9001 carenet.billing.v1.BillingService/GetBillingAccount

# Close (history is kept; further charges get FAILED_PRECONDITION)
grpc -d '{"patient_id":"7b1f0c4e-0000-4000-8000-000000000001"}' \
  billing-service:9001 carenet.billing.v1.BillingService/CloseBillingAccount
```
