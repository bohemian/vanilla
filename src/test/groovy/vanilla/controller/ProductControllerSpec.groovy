package vanilla.controller

import groovy.json.JsonSlurper
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import org.springframework.boot.test.web.server.LocalServerPort
import spock.lang.Shared
import vanilla.AbstractIntegrationSpec

class ProductControllerSpec extends AbstractIntegrationSpec {

    @LocalServerPort
    int port

    @Shared
    HttpClient httpClient = HttpClient.newHttpClient()

    private HttpResponse<String> get(String path) {
        def request = HttpRequest.newBuilder(URI.create("http://localhost:${port}${path}")).GET().build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private HttpResponse<String> post(String path, String json, Map<String, String> headers = [:]) {
        def builder = HttpRequest.newBuilder(URI.create("http://localhost:${port}${path}"))
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .header("Content-Type", "application/json")
        headers.each { k, v -> builder.header(k, v) }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private HttpResponse<String> put(String path, String json) {
        def request = HttpRequest.newBuilder(URI.create("http://localhost:${port}${path}"))
            .PUT(HttpRequest.BodyPublishers.ofString(json))
            .header("Content-Type", "application/json")
            .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private HttpResponse<String> delete(String path) {
        def request = HttpRequest.newBuilder(URI.create("http://localhost:${port}${path}"))
            .DELETE()
            .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    def "GET /products/{code} returns 200 and product body for a known code"() {
        when:
        def response = get("/v1/products/W1")
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        body.code == 'W1'
        body.priceCents == 123
    }

    def "GET /products/{code} returns 404 for an unknown code"() {
        when:
        def response = get("/v1/products/UNKNOWN")

        then:
        response.statusCode() == 404
    }

    def "POST /products creates a product and returns 201 with Location header"() {
        when:
        def response = post("/v1/products", '{"code":"T1","name":"Test Widget","priceCents":500}')
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 201
        response.headers().firstValue("Location").get().endsWith("/v1/products/T1")
        body.code == 'T1'
        body.priceCents == 500

        cleanup:
        delete("/v1/products/T1")
    }

    def "POST /products returns 409 when code already exists"() {
        when:
        def response = post("/v1/products", '{"code":"W1","name":"Duplicate","priceCents":0}')

        then:
        response.statusCode() == 409
    }

    def "POST /products with Idempotency-Key returns cached 201 on replay"() {
        given:
        def key = UUID.randomUUID().toString()

        when: "first request creates the product"
        def first = post("/v1/products", '{"code":"TI1","name":"Idempotent Widget","priceCents":300}',
            ["Idempotency-Key": key])

        and: "second request with same key — without idempotency this would be 409 (duplicate code)"
        def second = post("/v1/products", '{"code":"TI1","name":"Idempotent Widget","priceCents":300}',
            ["Idempotency-Key": key])

        then:
        first.statusCode() == 201
        second.statusCode() == 201
        first.body() == second.body()

        cleanup:
        delete("/v1/products/TI1")
    }

    def "PUT /products/{code} updates a product and returns 200"() {
        when:
        def response = put("/v1/products/W2", '{"name":"Widget Two Updated","priceCents":999}')
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        body.name == 'Widget Two Updated'
        body.priceCents == 999

        cleanup:
        put("/v1/products/W2", '{"name":"Widget 2","priceCents":234}')
    }

    def "PUT /products/{code} returns 404 for an unknown code"() {
        when:
        def response = put("/v1/products/UNKNOWN", '{"name":"X","priceCents":0}')

        then:
        response.statusCode() == 404
    }

    def "DELETE /products/{code} deletes a product and returns 204"() {
        given:
        post("/v1/products", '{"code":"T2","name":"To Delete","priceCents":100}')

        when:
        def response = delete("/v1/products/T2")

        then:
        response.statusCode() == 204
    }

    def "DELETE /products/{code} returns 404 for an unknown code"() {
        when:
        def response = delete("/v1/products/UNKNOWN")

        then:
        response.statusCode() == 404
    }

    def "POST /products returns 400 when code is blank"() {
        when:
        def response = post("/v1/products", '{"code":"","name":"Widget","priceCents":100}')

        then:
        response.statusCode() == 400
    }

    def "POST /products returns 400 when name is blank"() {
        when:
        def response = post("/v1/products", '{"code":"T9","name":"","priceCents":100}')

        then:
        response.statusCode() == 400
    }

    def "POST /products returns 400 when priceCents is negative"() {
        when:
        def response = post("/v1/products", '{"code":"T9","name":"Widget","priceCents":-1}')

        then:
        response.statusCode() == 400
    }

    def "GET /products returns 400 when maxPriceCents is negative"() {
        when:
        def response = get("/v1/products?maxPriceCents=-1")

        then:
        response.statusCode() == 400
    }

    def "GET /products/{code}/price returns USD price without conversion"() {
        when:
        def response = get("/v1/products/W1/price?currency=USD")
        def body = new JsonSlurper().parseText(response.body())

        then:
        response.statusCode() == 200
        body.code == 'W1'
        body.priceCents == 123
        body.currency == 'USD'
        body.convertedAmount == 1.23d
        body.conversionAvailable == true
    }

    def "GET /products/{code}/price returns 404 for an unknown code"() {
        when:
        def response = get("/v1/products/UNKNOWN/price")

        then:
        response.statusCode() == 404
    }
}
