package vanilla.cache

import org.springframework.beans.factory.annotation.Autowired
import vanilla.AbstractCacheIntegrationSpec
import vanilla.messaging.PriceChangeEvent
import vanilla.messaging.PriceChangeListener
import vanilla.messaging.MessagePublisher
import vanilla.service.ProductService

class ProductPriceCacheSpec extends AbstractCacheIntegrationSpec {

    @Autowired ProductService productService
    @Autowired ProductPriceCacheService priceCache
    @Autowired MessagePublisher messagePublisher
    @Autowired PriceChangeListener priceChangeListener

    def setup() {
        // Reset cache entries touched by these tests to avoid cross-test pollution.
        priceCache.evict('CACHE-W1')
        priceCache.evict('SQS-W1')
    }

    def "createProduct populates the price cache"() {
        when:
        productService.createProduct('CACHE-W1', 'Cache Widget', 1234)

        then:
        priceCache.getPrice('CACHE-W1') == Optional.of(1234)

        cleanup:
        productService.deleteProduct('CACHE-W1')
    }

    def "updateProduct writes the new price to the cache"() {
        given:
        productService.createProduct('CACHE-W1', 'Cache Widget', 100)

        when:
        productService.updateProduct('CACHE-W1', 'Cache Widget', 999)

        then:
        priceCache.getPrice('CACHE-W1') == Optional.of(999)

        cleanup:
        productService.deleteProduct('CACHE-W1')
    }

    def "deleteProduct evicts the price from the cache"() {
        given:
        productService.createProduct('CACHE-W1', 'Cache Widget', 100)

        when:
        productService.deleteProduct('CACHE-W1')

        then:
        priceCache.getPrice('CACHE-W1') == Optional.empty()
    }

    def "getProductPrice serves the cached price without hitting the database again"() {
        given:
        productService.createProduct('CACHE-W1', 'Cache Widget', 777)
        // createProduct already wrote to cache; manually override to simulate a stale entry.
        priceCache.setPrice('CACHE-W1', 42)

        when:
        // Should return the cached value (42), not the DB value (777).
        def price = productService.getProductPrice('CACHE-W1')

        then:
        price == Optional.of(42)

        cleanup:
        productService.deleteProduct('CACHE-W1')
    }

    def "getProductPrice populates the cache on a cache miss"() {
        given:
        productService.createProduct('CACHE-W1', 'Cache Widget', 555)
        priceCache.evict('CACHE-W1') // simulate cold cache

        when:
        def price = productService.getProductPrice('CACHE-W1')

        then:
        price == Optional.of(555)
        priceCache.getPrice('CACHE-W1') == Optional.of(555) // cache was populated

        cleanup:
        productService.deleteProduct('CACHE-W1')
    }

    // -------------------------------------------------------------------------
    // SQS → Spring event → cache round-trip tests
    // -------------------------------------------------------------------------

    def "updateProduct publishes a price change event to SQS; listener replays it into the cache"() {
        given:
        productService.createProduct('SQS-W1', 'SQS Widget', 100)
        priceCache.evict('SQS-W1') // simulate a second pod with cold cache

        when:
        productService.updateProduct('SQS-W1', 'SQS Widget', 300)
        // Clear local cache to show the update arrives via the SQS → event path, not direct write.
        priceCache.evict('SQS-W1')
        priceChangeListener.poll()

        then:
        priceCache.getPrice('SQS-W1') == Optional.of(300)

        cleanup:
        productService.deleteProduct('SQS-W1')
    }

    def "SqsPublisher + PriceChangeListener round-trip: message on queue updates the cache via @EventListener"() {
        given:
        priceCache.evict('SQS-W1')

        when:
        messagePublisher.publish(new PriceChangeEvent('SQS-W1', 888))
        priceChangeListener.poll()

        then:
        priceCache.getPrice('SQS-W1') == Optional.of(888)
    }
}
