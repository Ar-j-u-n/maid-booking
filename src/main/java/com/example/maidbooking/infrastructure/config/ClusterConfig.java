package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.infrastructure.cluster.PostgresAdvisoryLockManager;
import com.example.maidbooking.infrastructure.cluster.PostgresLiveRelay;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Running more than one server against one PostgreSQL database: locks that hold across servers (advisory locks)
 * and live updates that reach apps connected to any server (LISTEN/NOTIFY). With memory storage there is only ever
 * one server, and {@link ApplicationConfig} keeps both in the process.
 */
@Configuration
@ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
public class ClusterConfig {

    /**
     * The connections advisory locks are held on: a pool of its own, never the repositories' (a thread holding a lock
     * still needs a connection for its queries). Not a {@code DataSource} bean, so Spring's own pool is unaffected.
     */
    public static final class LockPool implements AutoCloseable {
        final HikariDataSource pool;

        LockPool(HikariDataSource pool) {
            this.pool = pool;
        }

        @Override
        public void close() {
            pool.close();
        }
    }

    @Bean(destroyMethod = "close")
    LockPool lockPool(DataSourceProperties database, @Value("${cluster.lock-connections:10}") int size,
                      @Value("${cluster.lock-wait-seconds:10}") int waitSeconds) {
        HikariDataSource pool = database.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        pool.setPoolName("advisory-locks");
        pool.setMaximumPoolSize(size);
        pool.setMinimumIdle(0);
        pool.setConnectionTimeout(waitSeconds * 1000L);
        return new LockPool(pool);
    }

    @Bean
    MaidLockManager maidLockManager(LockPool locks) {
        return new PostgresAdvisoryLockManager(locks.pool);
    }

    @Bean
    LiveUpdates.Relay liveRelay(JdbcTemplate jdbc, DataSourceProperties database) {
        return new PostgresLiveRelay(jdbc, () -> {
            try {
                return DriverManager.getConnection(database.determineUrl(), database.determineUsername(),
                        database.determinePassword());
            } catch (SQLException e) {
                throw new IllegalStateException("Can't open the live-updates connection", e);
            }
        });
    }
}
