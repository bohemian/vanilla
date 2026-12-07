package vanilla.idempotency

import org.springframework.http.ResponseEntity
import spock.lang.Specification
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse
import vanilla.entity.Product

class DynamoDbIdempotencyStoreSpec extends Specification {

    def dynamoDb = Mock(DynamoDbClient)
    def store = new DynamoDbIdempotencyStore(dynamoDb, "vanilla-idempotency")

    def "get returns empty when item is not in DynamoDB"() {
        given:
        dynamoDb.getItem(_ as GetItemRequest) >> GetItemResponse.builder().build()

        expect:
        store.get("products:missing-key", Product).isEmpty()
    }

    def "get deserialises a stored item into a typed ResponseEntity"() {
        given:
        dynamoDb.getItem(_ as GetItemRequest) >> GetItemResponse.builder()
            .item([
                "idempotency_key": AttributeValue.fromS("products:key-abc"),
                "status_code"    : AttributeValue.fromN("201"),
                "body"           : AttributeValue.fromS('{"id":1,"code":"W1","name":"Widget","priceCents":500}'),
                "headers"        : AttributeValue.fromS('{"Location":"/v1/products/W1"}')
            ])
            .build()

        when:
        def result = store.get("products:key-abc", Product)

        then:
        result.isPresent()
        result.get().statusCode.value() == 201
        result.get().body.code == 'W1'
        result.get().body.priceCents == 500
        result.get().headers.getFirst("Location") == "/v1/products/W1"
    }

    def "put serialises the response and writes to DynamoDB with attribute_not_exists condition"() {
        given:
        def product = new Product(code: 'W1', name: 'Widget', priceCents: 500)
        def response = ResponseEntity.created(URI.create("/v1/products/W1")).body(product)
        PutItemRequest captured

        when:
        store.put("products:key-abc", response)

        then:
        1 * dynamoDb.putItem(_ as PutItemRequest) >> { PutItemRequest req ->
            captured = req
            PutItemResponse.builder().build()
        }
        captured.tableName() == "vanilla-idempotency"
        captured.conditionExpression() == "attribute_not_exists(idempotency_key)"
        captured.item().get("idempotency_key").s() == "products:key-abc"
        captured.item().get("status_code").n() == "201"
        captured.item().get("body").s().contains('"code":"W1"')
        captured.item().get("headers").s().contains("/v1/products/W1")
        captured.item().get("ttl") != null
    }

    def "put silently discards ConditionalCheckFailedException — first pod write wins"() {
        given:
        def response = ResponseEntity.ok(new Product(code: 'W1'))
        dynamoDb.putItem(_ as PutItemRequest) >> {
            throw ConditionalCheckFailedException.builder()
                .awsErrorDetails(AwsErrorDetails.builder()
                    .errorCode("ConditionalCheckFailedException")
                    .serviceName("DynamoDB")
                    .build())
                .statusCode(400)
                .build()
        }

        when:
        store.put("products:dup-key", response)

        then:
        noExceptionThrown()
    }
}
