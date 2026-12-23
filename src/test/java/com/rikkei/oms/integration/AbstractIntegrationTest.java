package com.rikkei.oms.integration;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Abstract base class for integration tests using Singleton Container Pattern.
 * 
 * This class provides a shared PostgreSQL container for all integration tests,
 * using the Singleton Container Pattern with @ServiceConnection annotation.
 * The container starts once and is reused across all test classes and test methods.
 * 
 * <p><strong>Container Lifecycle:</strong>
 * - Container starts in the static initializer block when this class is first loaded
 * - Container is shared across all subclasses and test methods
 * - Container stops when the JVM shuts down (via shutdown hook)
 * 
 * <p><strong>WebEnvironment:</strong>
 * Uses RANDOM_PORT to allow concurrent test execution and avoid port conflicts.
 * Each test class gets an independent Spring Boot application context with a random port.
 * 
 * @see CreateOrderIntegrationTest
 * @see Testcontainers for container lifecycle management
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
public abstract class AbstractIntegrationTest {

    /**
     * Singleton PostgreSQL container shared across all integration tests.
     * 
     * <p><strong>Singleton Pattern:</strong>
     * The static final keyword ensures this container is instantiated only once
     * for all test classes. The container is started in the static initializer block
     * and reused for all test methods and subclasses.
     * 
     * <p><strong>Container Configuration:</strong>
     * - Image: postgres:16-alpine (lightweight PostgreSQL image)
     * - Database name: Generated automatically by Testcontainers
     * - Port: Assigned dynamically by Testcontainers
     * 
     * <p><strong>Lifecycle Management:</strong>
     * The container is started explicitly in the static block to ensure it's ready
     * before any tests run. Testcontainers framework handles cleanup and stopping
     * the container when the JVM shuts down.
     */
    public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /**
     * Static initializer block to start the PostgreSQL container once.
     * 
     * This block executes when the class is first loaded by the class loader.
     * Since this is a static block in an abstract base class, it executes before
     * any test methods run, ensuring the container is ready for all tests.
     * 
     * <p><strong>Singleton Container Pattern:</strong>
     * - Container starts once and is reused for all tests
     * - Significantly reduces test execution time (no container startup overhead per test)
     * - Shares data across tests if not cleaned up between tests
     * - Each test must explicitly clean up data in @BeforeEach to ensure isolation
     */
    static {
        POSTGRES.start();
    }

    /**
     * Dynamically configures Spring properties to use the PostgreSQL container.
     * 
     * This method is called by Spring Boot during test context initialization.
     * It registers the container's connection details as dynamic properties
     * that override application.yml configuration.
     * 
     * <p><strong>Properties Set:</strong>
     * - spring.datasource.url: JDBC URL from container (jdbc:postgresql://host:port/db)
     * - spring.datasource.username: Container username (default "test")
     * - spring.datasource.password: Container password (default "test")
     * - spring.datasource.driver-class-name: PostgreSQL JDBC driver
     * - spring.jpa.hibernate.ddl-auto: "create-drop" (create schema on startup, drop on shutdown)
     * 
     * <p><strong>DynamicPropertySource Annotation:</strong>
     * This static method is called at test context initialization time.
     * Properties registered here have higher precedence than application.yml.
     * 
     * @param registry Spring's DynamicPropertyRegistry for registering dynamic properties
     */
    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }
}
