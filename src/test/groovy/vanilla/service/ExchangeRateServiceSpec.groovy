package vanilla.service

import com.sun.net.httpserver.HttpServer
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import spock.lang.Specification
import vanilla.entity.Product

class ExchangeRateServiceSpec extends Specification {

    private static Product product(String code, int priceCents) {
        def p = new Product()
        p.code = code
        p.priceCents = priceCents
        return p
    }

    def "converts product price to EUR using live rates from local test server"() {
        given:
        def server = HttpServer.create(new InetSocketAddress(0), 0)
        server.createContext("/latest") { exchange ->
            byte[] body = '{"base":"USD","date":"2024-01-01","rates":{"EUR":0.92,"GBP":0.79}}'.bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.write(body)
            exchange.responseBody.close()
        }
        server.start()
        def service = new ExchangeRateService("http://localhost:${server.address.port}")

        when:
        def result = service.convertPrice(product('W1', 1000), 'EUR')

        then:
        result.conversionAvailable()
        result.currency() == 'EUR'
        result.convertedAmount() == 9.20d

        cleanup:
        server.stop(0)
    }

    def "skips HTTP call when currency is USD — proves no network dependency for USD path"() {
        given: "URL that would fail — proves we never call it for USD"
        def service = new ExchangeRateService("http://unreachable.invalid:9999")

        when:
        def result = service.convertPrice(product('W1', 2000), 'USD')

        then:
        result.conversionAvailable()
        result.currency() == 'USD'
        result.convertedAmount() == 20.0d
    }

    def "circuit breaker opens after repeated failures and returns USD fallback"() {
        given: "service targeting a port with nothing listening (connection refused)"
        def service = new ExchangeRateService("http://localhost:1")

        when: "exhaust the minimum call window (5 calls, all failures → 100 % failure rate)"
        5.times { service.convertPrice(product('W1', 1000), 'EUR') }

        then: "circuit is now OPEN"
        service.circuitState() == CircuitBreaker.State.OPEN

        when: "next call is blocked by the open circuit — fast fallback, no I/O"
        def result = service.convertPrice(product('W1', 1000), 'EUR')

        then:
        !result.conversionAvailable()
        result.currency() == 'USD'
        result.convertedAmount() == 10.0d
    }

    def "falls back to USD for an unrecognised currency code"() {
        given:
        def server = HttpServer.create(new InetSocketAddress(0), 0)
        server.createContext("/latest") { exchange ->
            byte[] body = '{"base":"USD","date":"2024-01-01","rates":{"EUR":0.92}}'.bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.write(body)
            exchange.responseBody.close()
        }
        server.start()
        def service = new ExchangeRateService("http://localhost:${server.address.port}")

        when:
        def result = service.convertPrice(product('W1', 1000), 'XYZ')

        then:
        !result.conversionAvailable()
        result.currency() == 'USD'

        cleanup:
        server.stop(0)
    }
}
