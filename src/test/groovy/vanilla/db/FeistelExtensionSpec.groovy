package vanilla.db

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import spock.lang.Unroll
import vanilla.AbstractIntegrationSpec

class FeistelExtensionSpec extends AbstractIntegrationSpec {

    @Autowired
    JdbcTemplate jdbcTemplate

    @Unroll
    def "feistel is involutory: feistel(feistel(#input)) == #input"() {
        expect:
        jdbcTemplate.queryForObject("SELECT feistel(feistel(?))", Long, input) == input

        where:
        input << [
            0L,
            1L,
            -1L,
            42L,
            -42L,
            123_456_789L,
            Long.MAX_VALUE,
            Long.MIN_VALUE,
        ]
    }

    def "feistel obfuscates: output differs from input"() {
        // Verifies the function is not an identity — it actually transforms values.
        // A fixed point (feistel(x) == x) would indicate a broken implementation.
        given:
        Long result = jdbcTemplate.queryForObject("SELECT feistel(?)", Long, 42L)

        expect:
        result != null && result != 42L
    }

    def "feistel_1 matches feistel when active version is 1"() {
        expect:
        jdbcTemplate.queryForObject("SELECT feistel(?) = feistel_1(?)", Boolean, 42L, 42L)
    }
}
