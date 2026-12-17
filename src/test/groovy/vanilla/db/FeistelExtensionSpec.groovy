package vanilla.db

import groovy.transform.CompileStatic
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

    // -------------------------------------------------------------------------
    // Golden-value tests: verify the extension output exactly matches the
    // reference implementation of feistel_encrypt_v1 from feistel.cpp.
    // These catch regressions in the .so binary (e.g. changed round keys,
    // altered round function) even when the involution property still holds.
    // -------------------------------------------------------------------------

    @Unroll
    def "feistel_1 matches reference implementation for input #input"() {
        expect:
        jdbcTemplate.queryForObject("SELECT feistel_1(?)", Long, input) == feistel1Reference(input)

        where:
        input << [
            0L,
            1L,
            -1L,
            42L,
            -42L,
            123_456_789L,
            0xDEAD_BEEF_1234_5678L,
            0x0102_0304_0506_0708L,
            Long.MAX_VALUE,
            Long.MIN_VALUE,
        ]
    }

    /**
     * Pure-Java/Groovy port of feistel_encrypt_v1 from feistel.cpp.
     *
     * Mirrors the C++ exactly: 8-round Feistel with palindromic Wang-hash
     * round keys and a final L/R swap for the involution property.
     * Uses @CompileStatic so int arithmetic truncates at 32 bits, matching
     * the C++ uint32_t semantics.
     */
    @CompileStatic
    private static long feistel1Reference(long value) {
        int[] keys = [
            (int) 0x9e3779b9L,  // 2^32 / phi  (golden ratio)
            (int) 0x6c62272eL,  // FNV prime fragment
            (int) 0x85ebca6bL,  // MurmurHash3 mix constant
            (int) 0xc2b2ae35L,  // MurmurHash3 mix constant
            (int) 0xc2b2ae35L,  // mirror
            (int) 0x85ebca6bL,  // mirror
            (int) 0x6c62272eL,  // mirror
            (int) 0x9e3779b9L,  // mirror
        ] as int[]

        int L = (int) (value >>> 32)
        int R = (int) value

        for (int i = 0; i < 8; i++) {
            // Wang hash round function: x ^= key; x ^= x>>16; x *= c; x ^= x>>16
            int x = R ^ keys[i]
            x ^= (x >>> 16)
            x = (int) ((long) x * 0x45d9f3bL)   // 32-bit truncating multiply
            x ^= (x >>> 16)
            int newR = L ^ x
            L = R
            R = newR
        }

        // Final swap: upper 32 bits ← R, lower 32 bits ← L (both unsigned)
        return (Integer.toUnsignedLong(R) << 32) | Integer.toUnsignedLong(L)
    }
}
