package app.carenet.patient;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** Where outbox events go. Kafka in the real system; tests swap in a recorder. */
public interface EventSink {
    void send(String key, byte[] payload) throws Exception;

    @Component
    class Kafka implements EventSink {
        private final KafkaTemplate<String, byte[]> kafka;
        private final String topic;

        public Kafka(KafkaTemplate<String, byte[]> kafka, @org.springframework.beans.factory.annotation.Value("${carenet.topic}") String topic) {
            this.kafka = kafka;
            this.topic = topic;
        }

        @Override
        public void send(String key, byte[] payload) throws Exception {
            kafka.send(topic, key, payload).get(15, TimeUnit.SECONDS);
        }
    }
}
