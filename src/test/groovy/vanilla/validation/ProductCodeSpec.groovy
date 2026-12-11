package vanilla.validation

import groovy.transform.Canonical
import spock.lang.Specification

class ProductCodeSpec extends Specification implements ConstraintValidationTrait {

    @Canonical static class Holder { @ProductCode String value }

    Object holder(String value) { new Holder(value) }

    def "product code '#input' is valid=#valid"() {
        expect:
        isValid(input) == valid

        where:
        input       | valid
        'ABCD'      | true   // 4 chars — min boundary
        'ABCDEFGH'  | true   // 8 chars — max boundary
        'ABCDE'     | true   // mid-range
        'ABC'       | false  // 3 chars — below min
        'ABCDEFGHI' | false  // 9 chars — above max
        ''          | false  // empty
        null        | true   // null deferred to @NotNull / @NotBlank at call site
    }
}
