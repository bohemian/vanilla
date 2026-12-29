package vanilla.cache

import java.time.LocalDateTime
import org.springframework.beans.factory.annotation.Autowired
import vanilla.AbstractCacheIntegrationSpec
import vanilla.service.ProductService

/**
 * Integration tests for the discounted_products.lua Valkey script.
 *
 * Relies on V007 seed data already in the database:
 *   SALE1  — 20 % off (peak 1000, now 800), peak 3 months ago (in window)
 *   SALE2  — 67 % off (peak 1500, now 500), peak 5 months ago (in window)
 *   OLDDEAL — 75 % off, peak 7 months ago (outside window, must NOT appear)
 *   NEWPROD — no price change (must NOT appear)
 *
 * Prices are populated into the cache via productService.getProductPrice() before
 * each test to ensure price:<code> keys are present for the Lua script.
 */
class DiscountedProductsLuaSpec extends AbstractCacheIntegrationSpec {

    @Autowired DiscountedProductsLuaScript luaScript
    @Autowired ProductService productService

    def setup() {
        // Warm the price cache for seed products that the Lua script needs.
        // getProductPrice() is a cache-aside read: miss → DB → cache.
        ['SALE1', 'SALE2', 'OLDDEAL', 'NEWPROD'].each { code ->
            productService.getProductPrice(code)
        }
    }

    def "returns SALE1 and SALE2 as discounted products"() {
        when:
        def results = luaScript.findDiscounted(10, LocalDateTime.now())

        then:
        results.find { it.code == 'SALE1' } != null
        results.find { it.code == 'SALE2' } != null
    }

    def "SALE1 has correct discount percent and prices"() {
        when:
        def results = luaScript.findDiscounted(10, LocalDateTime.now())
        def sale1 = results.find { it.code == 'SALE1' }

        then:
        sale1 != null
        sale1.currentPriceCents == 800
        sale1.peakPriceCents == 1000
        sale1.discountPercent == 20
    }

    def "SALE2 has correct discount percent and prices"() {
        when:
        def results = luaScript.findDiscounted(10, LocalDateTime.now())
        def sale2 = results.find { it.code == 'SALE2' }

        then:
        sale2 != null
        sale2.currentPriceCents == 500
        sale2.peakPriceCents == 1500
        sale2.discountPercent == 67
    }

    def "OLDDEAL is excluded because its peak was more than 6 months ago"() {
        when:
        def results = luaScript.findDiscounted(10, LocalDateTime.now())

        then:
        results.find { it.code == 'OLDDEAL' } == null
    }

    def "NEWPROD is excluded because it has no historical price change"() {
        when:
        def results = luaScript.findDiscounted(10, LocalDateTime.now())

        then:
        results.find { it.code == 'NEWPROD' } == null
    }

    def "results are ordered by discountPercent descending"() {
        when:
        def results = luaScript.findDiscounted(10, LocalDateTime.now())
        def filtered = results.findAll { it.code in ['SALE1', 'SALE2'] }

        then:
        filtered.size() == 2
        filtered[0].code == 'SALE2'  // 67% discount — should come first
        filtered[1].code == 'SALE1'  // 20% discount — should come second
    }

    def "respects minDiscountPercent: 50% threshold excludes SALE1 (20%) but keeps SALE2 (67%)"() {
        when:
        def results = luaScript.findDiscounted(50, LocalDateTime.now())

        then:
        results.find { it.code == 'SALE2' } != null
        results.find { it.code == 'SALE1' } == null
    }

    def "results include product names fetched from the database"() {
        when:
        def results = luaScript.findDiscounted(10, LocalDateTime.now())
        def sale1 = results.find { it.code == 'SALE1' }

        then:
        sale1 != null
        sale1.name == 'Sale Item One (20% off)'
    }
}
