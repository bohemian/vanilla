package vanilla.validation

import jakarta.validation.Validation
import jakarta.validation.Validator
import spock.lang.Shared

trait ConstraintValidationTrait {

    @Shared
    Validator validator = Validation.buildDefaultValidatorFactory().validator

    /** Subclass wraps the input value in an annotated holder object. */
    abstract Object holder(String value)

    boolean isValid(String value) {
        validator.validate(holder(value)).isEmpty()
    }
}
