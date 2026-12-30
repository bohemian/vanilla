package vanilla.cache

import org.luaj.vm2.Globals
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.VarArgFunction
import org.luaj.vm2.lib.jse.JsePlatform
import spock.lang.Specification

/**
 * Unit tests for discounted_products.lua executed entirely in-process via LuaJ.
 *
 * A minimal mock of the 'redis' global intercepts SMEMBERS, GET, and ZRANGEBYSCORE
 * calls, letting each test exercise the script's logic against hand-crafted data
 * without spinning up a Valkey container.
 */
class DiscountedProductsLuaUnitSpec extends Specification {

    // In-memory fake cache state, reset before each test
    private Map<String, Set<String>> fakeSets    = [:]
    private Map<String, String>      fakeStrings = [:]
    // score (ended_at epoch) → JSON member; TreeMap keeps scores in ascending order
    private Map<String, TreeMap<Double, String>> fakeZsets = [:]

    def setup() {
        fakeSets    = [:]
        fakeStrings = [:]
        fakeZsets   = [:]
    }

    // -------------------------------------------------------------------------
    // Fake-cache population helpers
    // -------------------------------------------------------------------------

    private void addProduct(String code, int priceCents, String status = 'ACTIVE') {
        fakeSets.computeIfAbsent('product:codes') { new LinkedHashSet<>() }.add(code)
        // Use string concatenation (not GString) so the key is a plain Java String,
        // matching the Java String returned by LuaJ's checkjstring() during map lookup.
        fakeStrings['price:' + code] = String.valueOf(priceCents)
        fakeStrings['status:' + code] = status
    }

    /** Adds a closed price period whose ended_at is endedAtEpoch (seconds since epoch). */
    private void addHistoryPeriod(String code, int priceCents, long endedAtEpoch) {
        String json = '{"priceCents":' + priceCents + ',"startedAt":"2024-01-01T00:00:00","endedAt":"2024-01-02T00:00:00"}'
        fakeZsets.computeIfAbsent('price_history:' + code) { new TreeMap<>() }
                 .put((double) endedAtEpoch, json)
    }

    // -------------------------------------------------------------------------
    // LuaJ harness
    // -------------------------------------------------------------------------

    private Globals buildGlobals() {
        // Capture final references for use inside the anonymous VarArgFunction
        final sets    = fakeSets
        final strings = fakeStrings
        final zsets   = fakeZsets

        Globals globals = JsePlatform.standardGlobals()

        LuaTable redis = new LuaTable()
        redis.set('call', new VarArgFunction() {
            @Override
            Varargs invoke(Varargs args) {
                String cmd = args.checkjstring(1).toUpperCase()
                switch (cmd) {
                    case 'SMEMBERS': {
                        String key = args.checkjstring(2)
                        LuaTable t = new LuaTable()
                        int i = 1
                        (sets[key] ?: []).each { t.set(i++, LuaValue.valueOf(it as String)) }
                        return t
                    }
                    case 'GET': {
                        String key = args.checkjstring(2)
                        String val = strings[key]
                        return val != null ? LuaValue.valueOf(val) : LuaValue.NIL
                    }
                    case 'ZRANGEBYSCORE': {
                        String key = args.checkjstring(2)
                        double min = args.arg(3).todouble()
                        // Fourth arg is '+inf' (a Lua string) or a number
                        String maxStr = args.arg(4).tojstring()
                        double max = maxStr == '+inf' ? Double.POSITIVE_INFINITY : args.arg(4).todouble()
                        LuaTable t = new LuaTable()
                        int i = 1
                        (zsets[key] ?: new TreeMap<Double, String>()).each { score, member ->
                            if (score >= min && score <= max) t.set(i++, LuaValue.valueOf(member as String))
                        }
                        return t
                    }
                    default:
                        throw new RuntimeException("Unmocked redis command: $cmd")
                }
            }
        })
        globals.set('redis', redis)
        return globals
    }

    /**
     * Executes the Lua script and returns the flat result list
     * [code, currentPriceCents, peakPriceCents, discountPercent, ...].
     * Pass windowStart = 0 or omit it to exercise the -inf default.
     * Pass statuses = [] or omit it to default to ACTIVE only.
     */
    private List<String> execute(int minDiscount, long windowStart = -1L, List<String> statuses = []) {
        Globals globals = buildGlobals()

        LuaTable argv = new LuaTable()
        argv.set(1, LuaValue.valueOf(String.valueOf(minDiscount)))
        if (windowStart >= 0) argv.set(2, LuaValue.valueOf(String.valueOf(windowStart)))
        argv.set(3, LuaValue.valueOf(statuses.isEmpty() ? '' : statuses.join(',')))
        globals.set('ARGV', argv)

        URL url = getClass().getResource('/lua/discounted_products.lua')
        if (url == null) throw new FileNotFoundException('Resource not found: /lua/discounted_products.lua')
        LuaValue result = globals.load(new File(url.toURI()).text, 'discounted_products.lua').call()

        List<String> flat = []
        if (result instanceof LuaTable) {
            LuaTable t = result as LuaTable
            for (int i = 1; i <= t.length(); i++) flat << t.get(i).tojstring()
        }
        return flat
    }

    /** Parses the flat [code, currentPrice, peakPrice, discountPct, ...] list into maps. */
    private List<Map> parseResults(List<String> flat) {
        if (flat.size() % 4 != 0) throw new IllegalStateException("Flat list size must be divisible by 4, got ${flat.size()}")
        (0..<flat.size()).step(4).collect { int i ->
            [code: flat[i], currentPrice: flat[i + 1].toInteger(),
             peakPrice: flat[i + 2].toInteger(), discountPct: flat[i + 3].toInteger()]
        }
    }

    // -------------------------------------------------------------------------
    // Tests
    // -------------------------------------------------------------------------

    def "returns empty list when product:codes set is empty"() {
        when:
        def result = execute(10, 0L)

        then:
        result.isEmpty()
    }

    def "excludes product whose price key is absent from the cache"() {
        given: "code is in product:codes but price:<code> was never written"
        fakeSets['product:codes'] = ['NOCACHE'] as Set

        when:
        def result = execute(10, 0L)

        then:
        result.isEmpty()
    }

    def "excludes product with no history periods inside the window"() {
        given:
        long windowStart = 1_000_000_000L
        addProduct('FLAT', 1000)
        // No history periods added — peakPrice stays 0, 0 > 1000 is false → excluded

        when:
        def result = execute(10, windowStart)

        then:
        result.isEmpty()
    }

    def "includes product whose discount exactly equals the threshold"() {
        given:
        long windowStart = 1_000_000_000L
        addProduct('EXACT', 800)                            // current: 800
        addHistoryPeriod('EXACT', 1000, windowStart + 100)  // peak: 1000 → 20 % off

        when:
        def results = parseResults(execute(20, windowStart))

        then:
        results.size() == 1
        results[0].code == 'EXACT'
        results[0].currentPrice == 800
        results[0].peakPrice == 1000
        results[0].discountPct == 20
    }

    def "excludes product whose discount falls one percent below the threshold"() {
        given: "peak 1000, current 820 → floor((180/1000)*100 + 0.5) = 18 < 20"
        long windowStart = 1_000_000_000L
        addProduct('ALMOSTSALE', 820)
        addHistoryPeriod('ALMOSTSALE', 1000, windowStart + 100)

        when:
        def results = parseResults(execute(20, windowStart))

        then:
        results.isEmpty()
    }

    def "history period with score equal to windowStart is included (closed boundary)"() {
        given:
        long windowStart = 1_000_000_000L
        addProduct('BOUNDARY', 800)
        addHistoryPeriod('BOUNDARY', 1000, windowStart)  // score == windowStart

        when:
        def results = parseResults(execute(10, windowStart))

        then:
        results.size() == 1
        results[0].code == 'BOUNDARY'
    }

    def "history period with score one second before windowStart is excluded"() {
        given:
        long windowStart = 1_000_000_000L
        addProduct('OLDDEAL', 800)
        addHistoryPeriod('OLDDEAL', 1000, windowStart - 1)  // score < windowStart

        when:
        def results = parseResults(execute(10, windowStart))

        then:
        results.isEmpty()
    }

    def "results are ordered by discount percent descending"() {
        given:
        long windowStart = 1_000_000_000L
        addProduct('LOW',  900)  // 10 % off
        addHistoryPeriod('LOW',  1000, windowStart + 1)
        addProduct('HIGH', 500)  // 50 % off
        addHistoryPeriod('HIGH', 1000, windowStart + 1)

        when:
        def results = parseResults(execute(10, windowStart))

        then:
        results.size() == 2
        results[0].code == 'HIGH'
        results[1].code == 'LOW'
    }

    def "uses the highest price across multiple history periods as the peak"() {
        given:
        long windowStart = 1_000_000_000L
        addProduct('MULTI', 400)
        addHistoryPeriod('MULTI', 500,  windowStart + 100)  // not the peak
        addHistoryPeriod('MULTI', 1000, windowStart + 200)  // peak
        addHistoryPeriod('MULTI', 600,  windowStart + 300)  // not the peak

        when:
        def results = parseResults(execute(10, windowStart))

        then:
        results.size() == 1
        results[0].peakPrice == 1000
        results[0].discountPct == 60
    }

    def "omitting windowStart defaults to -inf and includes all history"() {
        given: "history period in the distant past — only included when window is -inf"
        addProduct('ANCIENT', 500)
        addHistoryPeriod('ANCIENT', 1000, 1L)  // epoch second 1 — far outside any real window

        when:
        def results = parseResults(execute(10))  // no windowStart → -inf

        then:
        results.size() == 1
        results[0].code == 'ANCIENT'
    }

    def "windowStart of 0 defaults to -inf and includes all history"() {
        given:
        addProduct('ZEROED', 500)
        addHistoryPeriod('ZEROED', 1000, 1L)

        when:
        def results = parseResults(execute(10, 0L))  // 0 → -inf

        then:
        results.size() == 1
        results[0].code == 'ZEROED'
    }

    def "default filter (no statuses arg) excludes DELETED products"() {
        given:
        long ws = 1_000_000_000L
        addProduct('GONE', 500, 'DELETED')
        addHistoryPeriod('GONE', 1000, ws + 1)

        when:
        def results = parseResults(execute(10, ws))  // statuses defaults to [] → ACTIVE only

        then:
        results.isEmpty()
    }

    def "absent status key defaults to ACTIVE and is included"() {
        given: "product registered but no status:<code> key written"
        long ws = 1_000_000_000L
        fakeSets.computeIfAbsent('product:codes') { new LinkedHashSet<>() }.add('NOSTATUS')
        fakeStrings['price:NOSTATUS'] = '500'
        // deliberately omit fakeStrings['status:NOSTATUS']
        addHistoryPeriod('NOSTATUS', 1000, ws + 1)

        when:
        def results = parseResults(execute(10, ws))

        then:
        results.size() == 1
        results[0].code == 'NOSTATUS'
    }

    def "explicit DELETED filter returns only DELETED products"() {
        given:
        long ws = 1_000_000_000L
        addProduct('LIVE',  500, 'ACTIVE')
        addHistoryPeriod('LIVE',  1000, ws + 1)
        addProduct('GONE',  500, 'DELETED')
        addHistoryPeriod('GONE',  1000, ws + 1)

        when:
        def results = parseResults(execute(10, ws, ['DELETED']))

        then:
        results.size() == 1
        results[0].code == 'GONE'
    }

    def "multi-status filter includes all matching statuses"() {
        given:
        long ws = 1_000_000_000L
        addProduct('LIVE',    500, 'ACTIVE')
        addHistoryPeriod('LIVE',    1000, ws + 1)
        addProduct('GONE',    500, 'DELETED')
        addHistoryPeriod('GONE',    1000, ws + 1)
        addProduct('PENDING', 500, 'PENDING')
        addHistoryPeriod('PENDING', 1000, ws + 1)

        when:
        def results = parseResults(execute(10, ws, ['ACTIVE', 'PENDING']))

        then:
        results.size() == 2
        results*.code.toSet() == ['LIVE', 'PENDING'] as Set
    }
}
