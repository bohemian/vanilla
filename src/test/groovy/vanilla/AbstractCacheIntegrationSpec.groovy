package vanilla

import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.localstack.LocalStackContainer
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest
import spock.lang.Shared

import static org.testcontainers.containers.localstack.LocalStackContainer.Service.SQS

/**
 * Base integration spec for tests that exercise the Valkey price cache and SQS price-change
 * event pipeline. Extends AbstractIntegrationSpec so the shared Postgres container is reused.
 *
 * Container lifecycle:
 *  - vanilla-valkey-test  : Valkey (Redis-compatible) for price caching
 *  - vanilla-localstack-test : LocalStack for SQS
 *
 * The static initialiser starts both containers and creates the SQS queue before the Spring
 * context is built, so @DynamicPropertySource can supply the resolved values.
 *
 * SQS polling is set to 10 minutes in this profile so the scheduler does not fire
 * during tests. Tests that need to consume messages must call priceChangeListener.poll() directly.
 */
abstract class AbstractCacheIntegrationSpec extends AbstractIntegrationSpec {

    @Shared
    static GenericContainer valkey

    @Shared
    static LocalStackContainer localstack

    @Shared
    static String sqsQueueUrl

    static {
        valkey = new GenericContainer(DockerImageName.parse("valkey/valkey:8"))
                .withExposedPorts(6379)
                .withReuse(true)
                .withCreateContainerCmdModifier({ cmd -> cmd.withName("vanilla-valkey-test") })

        localstack = new LocalStackContainer(DockerImageName.parse("localstack/localstack:3"))
                .withServices(SQS)
                .withReuse(true)
                .withCreateContainerCmdModifier({ cmd -> cmd.withName("vanilla-localstack-test") })

        valkey.start()
        localstack.start()

        // Create the SQS queue now so the URL is available to @DynamicPropertySource.
        SqsClient bootstrap = SqsClient.builder()
                .endpointOverride(localstack.getEndpointOverride(SQS))
                .region(Region.of(localstack.region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(localstack.accessKey, localstack.secretKey)))
                .build()

        sqsQueueUrl = bootstrap
                .createQueue(CreateQueueRequest.builder().queueName("price-changes").build())
                .queueUrl()

        bootstrap.close()
    }

    @DynamicPropertySource
    static void cacheAndMessagingProperties(DynamicPropertyRegistry registry) {
        registry.add("app.cache.valkey.host", valkey::getHost)
        registry.add("app.cache.valkey.port", () -> valkey.getMappedPort(6379))
        registry.add("app.messaging.sqs.queue-url", () -> sqsQueueUrl)
        registry.add("app.messaging.sqs.endpoint-override",
                () -> localstack.getEndpointOverride(SQS).toString())
        // Prevent the scheduler from firing during tests; tests call poll() directly.
        registry.add("app.messaging.sqs.poll-delay-ms", () -> "600000")
    }
}
