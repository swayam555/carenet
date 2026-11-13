package app.carenet.billing;

import io.grpc.Status;

/** A business rule failure, carried to the caller as a gRPC status. */
public class BillingException extends RuntimeException {
    private final Status.Code code;

    public BillingException(Status.Code code, String message) {
        super(message);
        this.code = code;
    }

    public Status.Code code() { return code; }

    static BillingException invalid(String m) { return new BillingException(Status.Code.INVALID_ARGUMENT, m); }
    static BillingException notFound(String m) { return new BillingException(Status.Code.NOT_FOUND, m); }
    static BillingException closed(String m) { return new BillingException(Status.Code.FAILED_PRECONDITION, m); }
}
