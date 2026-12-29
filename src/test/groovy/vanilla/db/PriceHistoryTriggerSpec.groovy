package vanilla.db

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import spock.lang.Shared
import vanilla.AbstractIntegrationSpec

/**
 * Verifies the price-history trigger behaviour:
 *   - a row is inserted for every price-changing INSERT/UPDATE
 *   - started_at = greatest ended_at + 1 second for each subsequent period
 *   - no row is inserted when only non-price fields change
 */
class PriceHistoryTriggerSpec extends AbstractIntegrationSpec {

    @Autowired
    JdbcTemplate db

    @Shared
    static int seq = 0

    private String uniqueCode() { "HIST-${++seq}-${System.currentTimeMillis()}" }

    def cleanup() {
        db.execute("DELETE FROM product_price_history WHERE product_id IN (SELECT id FROM product WHERE code LIKE 'HIST-%')")
        db.execute("DELETE FROM product WHERE code LIKE 'HIST-%'")
    }

    def "inserting a product creates one open history row"() {
        given:
        def code = uniqueCode()

        when:
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Test', 100)")

        then:
        def rows = db.queryForList("SELECT * FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')")
        rows.size() == 1
        rows[0].price_cents == 100
        rows[0].ended_at.toString().startsWith('2111')  // sentinel open-ended row
    }

    def "updating price closes the current row and opens a new one"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Test', 200)")

        when:
        db.execute("UPDATE product SET price_cents = 150 WHERE code = '${code}'")

        then:
        def rows = db.queryForList(
            "SELECT * FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}') ORDER BY started_at")
        rows.size() == 2
        rows[0].price_cents == 200
        !rows[0].ended_at.toString().startsWith('2111')   // closed
        rows[1].price_cents == 150
        rows[1].ended_at.toString().startsWith('2111')     // current open row
    }

    def "started_at of second period is ended_at of first period plus one second"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Test', 300)")

        when:
        db.execute("UPDATE product SET price_cents = 250 WHERE code = '${code}'")

        then:
        def rows = db.queryForList(
            "SELECT * FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}') ORDER BY started_at")
        def firstEnded  = rows[0].ended_at.toLocalDateTime()
        def secondStart = rows[1].started_at.toLocalDateTime()
        secondStart == firstEnded.plusSeconds(1)
    }

    def "updating only the name does not create a new history row"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Before', 400)")
        def countBefore = db.queryForObject(
            "SELECT COUNT(*) FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')",
            Integer)

        when:
        db.execute("UPDATE product SET name = 'After' WHERE code = '${code}'")

        then:
        def countAfter = db.queryForObject(
            "SELECT COUNT(*) FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')",
            Integer)
        countAfter == countBefore
    }

    def "updating to the same price does not create a new history row"() {
        given:
        def code = uniqueCode()
        db.execute("INSERT INTO product (code, name, price_cents) VALUES ('${code}', 'Test', 500)")
        def countBefore = db.queryForObject(
            "SELECT COUNT(*) FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')",
            Integer)

        when:
        db.execute("UPDATE product SET price_cents = 500 WHERE code = '${code}'")

        then:
        def countAfter = db.queryForObject(
            "SELECT COUNT(*) FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = '${code}')",
            Integer)
        countAfter == countBefore
    }
}
