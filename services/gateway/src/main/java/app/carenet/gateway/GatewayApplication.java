package app.carenet.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class GatewayApplication {

    /** Route calls resolve service names through the JVM (short TTL above) instead of Netty's longer-lived DNS cache. */
    @Bean
    HttpClientCustomizer jvmDnsResolver() {
        return client -> client.resolver(io.netty.resolver.DefaultAddressResolverGroup.INSTANCE);
    }
    public static void main(String[] args) {
        // Containers get new addresses when they are recreated; don't hold on to old DNS answers for long.
        java.security.Security.setProperty("networkaddress.cache.ttl", "5");
        java.security.Security.setProperty("networkaddress.cache.negative.ttl", "1");
        SpringApplication.run(GatewayApplication.class, args);
    }
}
