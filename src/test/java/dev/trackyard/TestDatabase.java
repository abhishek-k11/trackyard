package dev.trackyard;

import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Starts a real, empty PostgreSQL. Testcontainers removes it when the tests end. */
final class TestDatabase {

    private TestDatabase() {
    }

    static PostgreSQLContainer start() {
        PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:19");
        postgres.start();
        return postgres;
    }

    static PGSimpleDataSource create() {
        PostgreSQLContainer postgres = start();
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(postgres.getJdbcUrl());
        dataSource.setUser(postgres.getUsername());
        dataSource.setPassword(postgres.getPassword());
        Flyway.configure().dataSource(dataSource).load().migrate();
        return dataSource;
    }
}
