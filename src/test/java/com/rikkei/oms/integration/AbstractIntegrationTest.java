package com.rikkei.oms.integration;

import com.rikkei.oms.event.OrderCreatedEvent;
import com.rikkei.oms.service.aws.S3InvoiceService;
import com.rikkei.oms.service.aws.SqsOrderEventPublisher;
import com.rikkei.oms.worker.NotificationWorker;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Abstract base class for integration tests using the Singleton Container Pattern.
 *
 * <p><strong>Database wiring:</strong> the singleton {@link PostgreSQLContainer} is declared
 * with {@code @ServiceConnection}, so Spring Boot derives the DataSource (URL, username,
 * password) from the container's random port via ConnectionDetails. No datasource URL is
 * declared anywhere under profile "test"; schema ownership belongs to Flyway, Hibernate only
 * validates ({@code spring.jpa.hibernate.ddl-auto=validate} in application-test.yml).
 *
 * <p><strong>Container lifecycle:</strong> the container is started once in the static
 * initializer block when this class is first loaded and shared by every integration test
 * class plus the {@code @DataJpaTest} slice that references
 * {@code AbstractIntegrationTest.POSTGRES} with its own {@code @ServiceConnection} field.
 *
 * <p><strong>AWS isolation:</strong> S3/SQS collaborators ({@link S3InvoiceService},
 * {@link SqsOrderEventPublisher}, {@link NotificationWorker}) and the raw AWS clients
 * ({@link S3Client}, {@link SqsClient}) are replaced by Mockito mocks. Integration tests
 * therefore never call AWS or a LocalStack endpoint (localhost:4566) and never need
 * {@code aws.*} configuration properties.
 *
 * <p><strong>Web environment:</strong> RANDOM_PORT to allow concurrent test execution
 * and avoid port conflicts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    /**
     * Singleton PostgreSQL container shared across all integration tests.
     *
     * <p>Started explicitly in the static block so it is ready before any test runs,
     * and exposed to Spring through {@code @ServiceConnection} so every subclass context
     * resolves its DataSource from this container instead of configuration files.
     */
    @ServiceConnection
    public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    // ===== AWS collaborators: mocked so integration tests stay hermetic =====

    /** Replaces the invoice-upload bean so createOrder() never calls S3. */
    @MockitoBean
    protected S3InvoiceService s3InvoiceService;

    /** Replaces the event publisher so createOrder() never calls SQS. */
    @MockitoBean
    protected SqsOrderEventPublisher sqsOrderEventPublisher;

    /** Replaces the @Scheduled SQS poller so no background task runs during tests. */
    @MockitoBean
    protected NotificationWorker notificationWorker;

    /** Overrides the AwsConfig @Bean so no real S3 client (region/endpoint) is built. */
    @MockitoBean
    protected S3Client s3Client;

    /** Overrides the AwsConfig @Bean so no real SQS client (region/endpoint) is built. */
    @MockitoBean
    protected SqsClient sqsClient;

    /**
     * Default AWS-side stubbing shared by all integration tests.
     *
     * Runs before each subclass {@code @BeforeEach} data-cleanup. Spring-managed mocks are
     * not strict-stub checked, so this shared stub is harmless for tests that never reach
     * the S3 branch of createOrder().
     */
    @BeforeEach
    void stubInvoiceUpload() {
        when(s3InvoiceService.uploadInvoice(any(OrderCreatedEvent.class)))
                .thenReturn("invoices/test/order.json");
    }
}
