package com.notapos.repository;

import org.junit.jupiter.api.BeforeEach;
import com.notapos.testsupport.TestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for all repository tests using Testcontainers.
 * 
 * WHAT: Provides a shared PostgreSQL Docker container for all repository tests
 * WHY: Tests run against real PostgreSQL database behavior, not mocks or H2
 * 
 * HOW IT WORKS:
 * 1. Starts a PostgreSQL container ONCE before any tests run (version 16 unless the
 *    tests are told otherwise: see TestDatabase, the one place that names it)
 * 2. Container is shared across ALL test classes (singleton pattern)
 * 3. Each test method gets a fresh transaction (rolled back after test)
 * 4. Container stops automatically when JVM exits
 * 
 * SINGLETON PATTERN:
 * The container is created as a static field WITHOUT @Container annotation.
 * This ensures only ONE container is created for the entire test suite,
 * preventing port conflicts and connection issues.
 * 
 * USAGE:
 * All repository test classes should extend this base class:
 * 
 * class MenuItemRepositoryTest extends BaseRepositoryTest {
 *     // Your tests here
 * }
 * 
 * @author CJ
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
public abstract class BaseRepositoryTest {

    /**
     * Shared PostgreSQL container for ALL tests - SINGLETON PATTERN.
     * 
     * PostgreSQL 16 by default, to match the owner's own database; CI also runs
     * every test on 18, the version on the home server (see TestDatabase).
     * Container is started once and reused across all test classes.
     * 
     * NOTE: Not using @Container annotation - we manage lifecycle manually
     * to ensure true singleton behavior across all test classes.
     */
    private static final PostgreSQLContainer postgres;

    // Static initializer block - runs once when class is loaded
    static {
        // Which PostgreSQL, and the user name and password, are TestDatabase's to say
        postgres = TestDatabase.newContainer("notta_pos_test");
        postgres.start();
    }

    /**
     * Configure Spring to use the Testcontainers PostgreSQL database.
     * 
     * This dynamically sets the datasource properties to point to the
     * shared Docker container.
     */
    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        // No ddl-auto override: the tables are created by the Flyway migrations, the same way
        // as in the real app, and Hibernate only validates them. Every test run therefore
        // also proves that the migrations and the entity classes agree.
    }

    /**
     * Hook for subclasses to set up test data.
     * 
     * Override this method in your test class to create test entities.
     * This is called before each test method.
     */
    @BeforeEach
    public void baseSetUp() {
        // Subclasses can override this to add their own setup
        // Each test gets a fresh transaction that rolls back automatically
    }
}