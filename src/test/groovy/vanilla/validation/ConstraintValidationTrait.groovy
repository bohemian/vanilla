package vanilla.validation

import jakarta.validation.Validation
import jakarta.validation.Validator
import spock.lang.Shared

import java.lang.annotation.Annotation
import java.lang.reflect.ParameterizedType

trait ConstraintValidationTrait<A extends Annotation> {

    @Shared
    Validator validator = Validation.buildDefaultValidatorFactory().validator

    boolean isValid(String value) {
        validator.validate(holderFor(value)).isEmpty()
    }

    private Object holderFor(String value) {
        Class<A> annType = resolveAnnotationType()
        if (annType == null) throw new IllegalStateException(
            "${this.class.simpleName} must implement ConstraintValidationTrait with a type parameter")
        HolderCache.get(annType).newInstance(value: value)
    }

    private Class<A> resolveAnnotationType() {
        this.class.genericInterfaces
            .find { it instanceof ParameterizedType && ((ParameterizedType) it).rawType == ConstraintValidationTrait }
            ?.actualTypeArguments?.first() as Class<A>
    }

    static final class HolderCache {
        private static final Map<Class, Class> cache = [:]

        static Class get(Class annType) {
            cache.computeIfAbsent(annType) { type ->
                new GroovyClassLoader().withCloseable { gcl ->
                    gcl.parseClass("""
                        import groovy.transform.Canonical
                        @Canonical class DynamicHolder { @${type.name} String value }
                    """)
                }
            }
        }
    }
}
