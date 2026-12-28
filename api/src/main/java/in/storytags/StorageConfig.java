package in.storytags;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.InstantSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
class StorageConfig {
    // Use the same database clock that sets draft_until and guards publication.
    @Bean
    InstantSource expiryTime(JdbcTemplate db) {
        return () -> db.queryForObject("select clock_timestamp()", Timestamp.class).toInstant();
    }

    @Bean
    @ConditionalOnProperty(name = "storytags.storage", havingValue = "local")
    BlobStore localStorage(@Value("${storytags.directory}") Path root) throws IOException {
        return new LocalBlobStore(root);
    }

    @Bean
    @ConditionalOnProperty(name = "storytags.storage", havingValue = "memory")
    BlobStore inMemoryStorage() {
        return new MemoryBlobStore();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "storytags.sweep", havingValue = "true", matchIfMissing = true)
    @EnableScheduling
    static class Scheduling {}
}
