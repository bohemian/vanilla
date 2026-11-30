package vanilla.ops

import jakarta.validation.ConstraintViolation
import jakarta.validation.ConstraintViolationException
import jakarta.validation.Path
import org.springframework.core.MethodParameter
import org.springframework.http.HttpStatus
import org.springframework.validation.MapBindingResult
import org.springframework.web.bind.MethodArgumentNotValidException
import spock.lang.Specification

class GlobalExceptionHandlerSpec extends Specification {

    GlobalExceptionHandler handler = new GlobalExceptionHandler()

    def "handleIllegalArgumentException returns 400 with message"() {
        when:
        def result = handler.handleIllegalArgumentException(new IllegalArgumentException("bad input"), null)

        then:
        result.status == HttpStatus.BAD_REQUEST.value()
        result.detail == "bad input"
    }

    def "handleIllegalStateException returns 409 with message"() {
        when:
        def result = handler.handleIllegalStateException(new IllegalStateException("conflict"), null)

        then:
        result.status == HttpStatus.CONFLICT.value()
        result.detail == "conflict"
    }

    def "handleGenericException returns 500 with exception class name"() {
        when:
        def result = handler.handleGenericException(new RuntimeException("boom"), null)

        then:
        result.status == HttpStatus.INTERNAL_SERVER_ERROR.value()
        result.properties["exception"] == "RuntimeException"
    }

    def "problem detail includes timestamp property"() {
        when:
        def result = handler.handleIllegalArgumentException(new IllegalArgumentException("x"), null)

        then:
        result.properties["timestamp"] != null
    }

    def "handleMethodArgumentNotValid returns 400 with per-field errors"() {
        given:
        def bindingResult = new MapBindingResult([:], "productRequest")
        bindingResult.rejectValue("code", "NotBlank", "must not be blank")
        def param = new MethodParameter(String.class.getMethod("valueOf", Object.class), 0)
        def ex = new MethodArgumentNotValidException(param, bindingResult)

        when:
        def result = handler.handleMethodArgumentNotValid(ex)

        then:
        result.status == HttpStatus.BAD_REQUEST.value()
        result.detail == "Validation failed"
        result.properties["errors"] == [code: "must not be blank"]
    }

    def "handleConstraintViolation returns 400 with per-parameter errors"() {
        given:
        def path = Mock(Path) {
            toString() >> "getProductCodes.maxPriceCents"
        }
        def violation = Mock(ConstraintViolation) {
            getPropertyPath() >> path
            getMessage() >> "must be greater than or equal to 0"
        }
        def ex = new ConstraintViolationException([violation] as Set)

        when:
        def result = handler.handleConstraintViolation(ex)

        then:
        result.status == HttpStatus.BAD_REQUEST.value()
        result.detail == "Validation failed"
        result.properties["errors"] == [maxPriceCents: "must be greater than or equal to 0"]
    }
}
