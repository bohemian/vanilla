package vanilla.cache

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import spock.lang.Shared
import vanilla.AbstractCacheIntegrationSpec

/**
 * Integration tests for PriceHistoryCacheService.
 *
 * Uses JdbcTemplate directly (not ProductService) to avoid publishing SQS messages,
 * which would pollute the queue and break SQS-dependent tests in other specs.
 *
 * Cache methods are exercised directly: reload(), evictHistory(), getRawHistory(),
 * and getProductCodes().
 */
class PriceHistoryCacheSpec extends AbstractCacheIntegrationSpec {

    @Autowired PriceHistoryCacheService priceHistoryCache
    @Autowired JdbcTemplate db

    @Shared
    static int seq = 0

    private String uniqueCode() { "PHC-${++seq}" }

    def cleanup() {
        db.execute("DELETE FROM product_price_history WHERE product_id IN (SELECT id FROM product WHERE code LIKE 'PHC-%')")
        db.execute("DELETE FROM product WHERE code LIKE 'PHC-%'")
        (1..seq).each { n -> priceHistoryCache.evictHistory("PHC-${n}") }
    }

    // ── reload on a new product ────────────────────────────────────────────────

    def "reload registers a new product code in product:codes"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'PHC Widget', 1000)")

        when:
        priceHistoryCache.reload(code)

        then:
        priceHistoryCache.getProductCodes().contains(code)
    }

    def "reload on a product with no prior price change leaves ZSet empty"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'PHC Widget', 1000)")

        when:
        priceHistoryCache.reload(code)

        then:
        priceHistoryCache.getRawHistory(code).isEmpty()
    }

    // ── reload after a price change ───────────────────────────────────────────

    def "reload after a price update loads the closed period into the ZSet"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'PHC Widget', 1000)")
        // Trigger closes the first open row and opens a new one at 800.
        db.execute("UPDATE product SET price_cents = 800 WHERE code = '${code}'")

        when:
        priceHistoryCache.reload(code)

        then:
        def history = priceHistoryCache.getRawHistory(code)
        history.size() == 1
        history.first().contains('"priceCents":1000')
    }

    def "each additional price update adds another closed period to the ZSet"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'PHC Widget', 1000)")
        db.execute("UPDATE product SET price_cents = 800 WHERE code = '${code}'")
        db.execute("UPDATE product SET price_cents = 600 WHERE code = '${code}'")

        when:
        priceHistoryCache.reload(code)

        then:
        priceHistoryCache.getRawHistory(code).size() == 2
    }

    // ── evictHistory ──────────────────────────────────────────────────────────

    def "evictHistory removes all periods from the ZSet"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'PHC Widget', 1000)")
        db.execute("UPDATE product SET price_cents = 800 WHERE code = '${code}'")
        priceHistoryCache.reload(code)

        when:
        priceHistoryCache.evictHistory(code)

        then:
        priceHistoryCache.getRawHistory(code).isEmpty()
    }

    def "evictHistory removes the product code from product:codes"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'PHC Widget', 1000)")
        priceHistoryCache.reload(code)

        when:
        priceHistoryCache.evictHistory(code)

        then:
        !priceHistoryCache.getProductCodes().contains(code)
    }

    // ── loadAll warm-up (checked against V007 seed data) ─────────────────────

    def "loadAll populates product:codes with the V007 seed products"() {
        expect:
        priceHistoryCache.getProductCodes().containsAll(['SALE1', 'SALE2', 'OLDDEAL', 'NEWPROD'])
    }

    def "loadAll puts SALE1 closed periods into its ZSet"() {
        expect:
        !priceHistoryCache.getRawHistory('SALE1').isEmpty()
    }

    def "loadAll puts SALE2 closed periods into its ZSet"() {
        expect:
        !priceHistoryCache.getRawHistory('SALE2').isEmpty()
    }

    def "loadAll puts OLDDEAL closed periods into its ZSet (outside discount window, still cached)"() {
        expect:
        !priceHistoryCache.getRawHistory('OLDDEAL').isEmpty()
    }

    def "NEWPROD has no closed periods in the ZSet after loadAll"() {
        expect:
        priceHistoryCache.getRawHistory('NEWPROD').isEmpty()
    }
}
