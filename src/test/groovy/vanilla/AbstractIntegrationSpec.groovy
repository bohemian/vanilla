package vanilla

import org.flywaydb.core.Flyway
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.test.context.ActiveProfiles
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.images.builder.ImageFromDockerfile
import org.testcontainers.utility.DockerImageName
import spock.lang.Shared
import spock.lang.Specification

import java.nio.file.Path

@SpringBootTest(classes = Application, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
abstract class AbstractIntegrationSpec extends Specification {

    @Shared
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse(
                    new ImageFromDockerfile("vanilla/postgres-feistel", false)
                            .withFileFromPath("Dockerfile", Path.of("src/main/db/extensions/feistel/Dockerfile"))
                            .withFileFromPath("feistel.cpp", Path.of("src/main/db/extensions/feistel/feistel.cpp"))
                            .withFileFromPath("Makefile", Path.of("src/main/db/extensions/feistel/Makefile"))
                            .get())
                    .asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("testdb")
            .withUsername("testuser")
            .withPassword("testpass")
            .withReuse(true)  // reuse within a run; Makefile tears down after each run
            .withCreateContainerCmdModifier({ cmd ->
                cmd.withName("vanilla-postgres-test")
                cmd.hostConfig.withMemory(256 * 1024 * 1024L)  // cap Postgres at 256 MB
            })

    def setupSpec() {
        if (!postgres.running) {
            postgres.start()
            Flyway.configure()
                    .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate()
        }
    }
}
