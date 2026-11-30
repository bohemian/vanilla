package vanilla

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ConditionEvents
import com.tngtech.archunit.lang.SimpleConditionEvent
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import spock.lang.Shared
import spock.lang.Specification

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices

class ArchitectureSpec extends Specification {

    @Shared
    JavaClasses appClasses = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("vanilla")

    def "controllers must not directly access repositories"() {
        expect:
        noClasses()
                .that().resideInAPackage("vanilla.controller..")
                .should().dependOnClassesThat().resideInAPackage("vanilla.repository..")
                .check(appClasses)
    }

    def "services must not depend on controllers"() {
        expect:
        noClasses()
                .that().resideInAPackage("vanilla.service..")
                .should().dependOnClassesThat().resideInAPackage("vanilla.controller..")
                .check(appClasses)
    }

    def "entities must not depend on services or controllers"() {
        expect:
        noClasses()
                .that().resideInAPackage("vanilla.entity..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("vanilla.service..", "vanilla.controller..")
                .check(appClasses)
    }

    def "DTOs must not depend on services or controllers"() {
        expect:
        noClasses()
                .that().resideInAPackage("vanilla.dto..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("vanilla.service..", "vanilla.controller..", "vanilla.repository..")
                .check(appClasses)
    }

    def "@RequestBody parameters in @RestController methods must be annotated with @Valid"() {
        given:
        // Capture class literals outside the anonymous class — Groovy does not resolve
        // imports inside anonymous inner class bodies the same way Java does.
        Class requestBodyClass = RequestBody
        Class validClass = Valid
        def condition = new ArchCondition<JavaMethod>("have @Valid on every @RequestBody parameter") {
            @Override
            void check(JavaMethod method, ConditionEvents events) {
                method.parameters.each { param ->
                    if (param.isAnnotatedWith(requestBodyClass) && !param.isAnnotatedWith(validClass)) {
                        events.add(SimpleConditionEvent.violated(method,
                            "${method.fullName}: parameter ${param.index} (${param.rawType != null ? param.rawType.name : 'unknown'}) has @RequestBody but is missing @Valid"))
                    }
                }
            }
        }

        expect:
        methods()
                .that().areDeclaredInClassesThat().areAnnotatedWith(RestController)
                .should(condition)
                .check(appClasses)
    }

    def "no cyclic dependencies between packages"() {
        expect:
        slices()
                .matching("vanilla.(*)..")
                .should().beFreeOfCycles()
                .check(appClasses)
    }
}
