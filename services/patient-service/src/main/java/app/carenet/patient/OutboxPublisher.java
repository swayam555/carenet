package app.carenet.patient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Moves outbox events to Kafka in the order they were written. Kicked right after each change and swept on a timer,
 * so events written while Kafka is down are delivered once it is back. Delivery is at-least-once; consumers drop
 * repeats by event id.
 */
@Component
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxRepository outbox;
    private final EventSink sink;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicBoolean again = new AtomicBoolean();
    private final ExecutorService kicker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("outbox-kick").factory());

    public OutboxPublisher(OutboxRepository outbox, EventSink sink, TransactionTemplate tx, Clock clock) {
        this.outbox = outbox;
        this.sink = sink;
        this.tx = tx;
        this.clock = clock;
    }

    /** Publish soon, without making the caller wait for Kafka. */
    public void kick() {
        kicker.submit(this::flush);
    }

    @Scheduled(fixedDelayString = "${carenet.outbox.sweep-ms:5000}", initialDelay = 2000)
    public void sweep() {
        flush();
    }

    /** @return how many events were published. */
    public int flush() {
        if (!lock.tryLock()) {
            again.set(true);
            return 0;
        }
        int sent = 0;
        try {
            do {
                again.set(false);
                for (OutboxEvent e : outbox.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc()) {
                    try {
                        sink.send(e.getKey(), e.getPayload());
                        tx.executeWithoutResult(s -> outbox.findById(e.getId()).ifPresent(x -> x.published(OffsetDateTime.now(clock))));
                        sent++;
                    } catch (Exception ex) {
                        String why = ex.getClass().getSimpleName() + ": " + ex.getMessage();
                        tx.executeWithoutResult(s -> outbox.findById(e.getId()).ifPresent(x -> x.failed(why)));
                        log.warn("Kafka publish failed, will retry: {}", why);
                        return sent; // keep order: stop at the first failure
                    }
                }
            } while (again.get());
        } finally {
            lock.unlock();
        }
        return sent;
    }
}
