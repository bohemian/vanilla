package vanilla.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Documented
@Constraint(validatedBy = {})
@Target({ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Pattern(regexp = "(?!.*[' -]{2})[A-Za-z][A-Za-z' -]{0,19}(?<=[A-Za-z])")
public @interface Name {

  String message() default "must be 1 to 20 letters, spaces, hyphens or apostrophes";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};
}
