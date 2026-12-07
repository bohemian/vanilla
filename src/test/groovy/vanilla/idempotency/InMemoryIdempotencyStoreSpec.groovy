package vanilla.idempotency

import org.springframework.http.ResponseEntity
import spock.lang.Specification
import vanilla.entity.Product

class InMemoryIdempotencyStoreSpec extends Specification {

    def store = new InMemoryIdempotencyStore()

    def "get returns empty for an unseen key"() {
        expect:
        store.get("products:new-key", Product).isEmpty()
    }

    def "put then get returns the stored response"() {
        given:
        def product = new Product(code: 'W1', name: 'Widget', priceCents: 500)
        def response = ResponseEntity.created(URI.create("/v1/products/W1")).body(product)

        when:
        store.put("products:key-abc", response)

        then:
        def cached = store.get("products:key-abc", Product)
        cached.isPresent()
        cached.get().statusCode.value() == 201
        cached.get().body.code == 'W1'
        cached.get().headers.getFirst("Location") == "/v1/products/W1"
    }

    def "first put wins — subsequent puts for the same key are silently discarded"() {
        given:
        def first  = ResponseEntity.ok(new Product(code: 'W1', name: 'First', priceCents: 100))
        def second = ResponseEntity.ok(new Product(code: 'W1', name: 'Second', priceCents: 200))

        when:
        store.put("products:key-dup", first)
        store.put("products:key-dup", second)

        then:
        store.get("products:key-dup", Product).get().body.name == 'First'
    }

    def "keys from different namespaces do not collide"() {
        given:
        def productResponse = ResponseEntity.ok(new Product(code: 'W1'))
        store.put("products:shared-uuid", productResponse)

        expect:
        store.get("quote:shared-uuid", Product).isEmpty()
    }
}
