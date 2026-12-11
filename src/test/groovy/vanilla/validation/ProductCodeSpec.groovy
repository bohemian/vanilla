package vanilla.validation

import spock.lang.Specification

class ProductCodeSpec extends Specification implements ConstraintValidationTrait<ProductCode> {

    def "#description: '#input' is valid=#valid"() {
        expect:
        isValid(input) == valid

        where:
        input       | valid | description
        'ABCD'      | true  | '4 chars — min boundary'
        'ABCDEFGH'  | true  | '8 chars — max boundary'
        'ABCDE'     | true  | 'mid-range'
        'ABC'       | false | '3 chars — below min'
        'ABCDEFGHI' | false | '9 chars — above max'
        ''          | false | 'empty'
        null        | true  | 'null deferred to @NotNull / @NotBlank at call site'
    }
}
