package vanilla.controller

import groovy.json.JsonSlurper
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import spock.lang.Shared
import vanilla.AbstractIntegrationSpec

/**
 * Integration tests for GET /v1/products/discounted.
 *
 * Uses raw JDBC to seed price_history rows at known timestamps so the
 * 6-month window can be controlled precisely without real-time waits.
 */
class DiscountedProductsSpec extends AbstractIntegrationSpec {

    @LocalServerPort
    int port

    @Shared
    HttpClient httpClient = HttpClient.newHttpClient()

    @Autowired
    JdbcTemplate db

    @Shared
    static int seq = 0

    private String uniqueCode() { "DISC-${++seq}" }

    private HttpResponse<String> get(String path) {
        def req = HttpRequest.newBuilder(URI.create("http://localhost:${port}${path}")).GET().build()
        httpClient.send(req, HttpResponse.BodyHandlers.ofString())
    }

    private HttpResponse<String> delete(String path) {
        def req = HttpRequest.newBuilder(URI.create("http://localhost:${port}${path}")).DELETE().build()
        httpClient.send(req, HttpResponse.BodyHandlers.ofString())
    }

    def cleanup() {
        db.execute("DELETE FROM product_price_history WHERE product_id IN (SELECT id FROM product WHERE code LIKE 'DISC-%')")
        db.execute("DELETE FROM product WHERE code LIKE 'DISC-%'")
    }

    /**
     * Seeds a closed price history row directly, bypassing the trigger,
     * so we can control started_at / ended_at precisely in tests.
     */
    private void seedHistory(String code, int priceCents, LocalDateTime startedAt, LocalDateTime endedAt) {
        db.execute("""
            INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
            SELECT id, ${priceCents}, '${startedAt}', '${endedAt}' FROM product WHERE code = '${code}'
        """)
    }

    def "returns a discounted product when price dropped since a historical peak"() {
        given: "a product with current price of 80 that was 100 three months ago"
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'On Sale', 80)")
        // suppress the trigger-inserted open row; replace with our controlled history
        db.execute("DELETE FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')")

        def before = LocalDateTime.now()
        seedHistory(code, 100, before.minusMonths(3).minusDays(1), before.minusMonths(3))
        // current open row
        db.execute("""
            INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
            SELECT id, 80, '${before.minusMonths(3).plusSeconds(1)}', TIMESTAMP '2111-11-11 11:11:11'
            FROM product WHERE code = '${code}'
        """)

        when:
        def response = get("/v1/products/discounted?minDiscountPercent=10&before=${before.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)}")
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        def match = body.find { it.code == code }
        match != null
        match.currentPriceCents == 80
        match.peakPriceCents == 100
        match.discountPercent == 20
    }

    def "excludes a product whose price drop is below the minimum discount threshold"() {
        given: "a product with 5% discount — below the 10% default threshold"
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Barely Changed', 95)")
        db.execute("DELETE FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')")

        def before = LocalDateTime.now()
        seedHistory(code, 100, before.minusMonths(2).minusDays(1), before.minusMonths(2))
        db.execute("""
            INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
            SELECT id, 95, '${before.minusMonths(2).plusSeconds(1)}', TIMESTAMP '2111-11-11 11:11:11'
            FROM product WHERE code = '${code}'
        """)

        when:
        def response = get("/v1/products/discounted?minDiscountPercent=10&before=${before.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)}")
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        body.find { it.code == code } == null
    }

    def "excludes products whose only higher price was more than 6 months ago"() {
        given: "a product that was expensive 7 months ago — outside the window"
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Old Deal', 50)")
        db.execute("DELETE FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')")

        def before = LocalDateTime.now()
        seedHistory(code, 200, before.minusMonths(8), before.minusMonths(7))
        db.execute("""
            INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
            SELECT id, 50, '${before.minusMonths(7).plusSeconds(1)}', TIMESTAMP '2111-11-11 11:11:11'
            FROM product WHERE code = '${code}'
        """)

        when:
        def response = get("/v1/products/discounted?minDiscountPercent=10&before=${before.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)}")
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        body.find { it.code == code } == null
    }

    def "results are ordered by discount percent descending"() {
        given: "two products with different discount levels"
        def codeA = uniqueCode()
        def codeB = uniqueCode()
        def before = LocalDateTime.now()

        [codeA, codeB].each { c ->
            db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${c}', 'Item', 50)")
            db.execute("DELETE FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${c}')")
        }

        // codeA: 50% discount (was 100, now 50)
        seedHistory(codeA, 100, before.minusMonths(2).minusDays(1), before.minusMonths(2))
        db.execute("""INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
            SELECT id, 50, '${before.minusMonths(2).plusSeconds(1)}', TIMESTAMP '2111-11-11 11:11:11' FROM product WHERE code = '${codeA}'""")

        // codeB: 20% discount (was 62, now 50)
        seedHistory(codeB, 62, before.minusMonths(2).minusDays(1), before.minusMonths(2))
        db.execute("""INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
            SELECT id, 50, '${before.minusMonths(2).plusSeconds(1)}', TIMESTAMP '2111-11-11 11:11:11' FROM product WHERE code = '${codeB}'""")

        when:
        def response = get("/v1/products/discounted?minDiscountPercent=10&before=${before.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)}")
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        def codes = body.findAll { it.code in [codeA, codeB] }*.code
        codes.indexOf(codeA) < codes.indexOf(codeB)
    }

    def "defaults minDiscountPercent to 10 when not supplied"() {
        given: "a product with exactly 10% discount"
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Exact Threshold', 90)")
        db.execute("DELETE FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')")

        def before = LocalDateTime.now()
        seedHistory(code, 100, before.minusMonths(1).minusDays(1), before.minusMonths(1))
        db.execute("""
            INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
            SELECT id, 90, '${before.minusMonths(1).plusSeconds(1)}', TIMESTAMP '2111-11-11 11:11:11'
            FROM product WHERE code = '${code}'
        """)

        when: "no minDiscountPercent param — should default to 10"
        def response = get("/v1/products/discounted?before=${before.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)}")
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        body.find { it.code == code } != null
    }
}
