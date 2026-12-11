package vanilla.validation

import groovy.transform.Canonical
import spock.lang.Specification

class NameSpec extends Specification implements ConstraintValidationTrait {

    @Canonical static class Holder { @Name String value }

    Object holder(String value) { new Holder(value) }

    def "name '#input' is valid=#valid"() {
        expect:
        isValid(input) == valid

        where:
        input                 | valid
        'Jo'                  | true   // 2 chars — min boundary
        'Jane'                | true   // simple name
        'Mary Jane'           | true   // space allowed
        "O'Brien"             | true   // apostrophe allowed
        'hello'               | true   // lowercase allowed
        'Jean-Paul'           | true   // hyphen allowed
        'J'                   | false  // 1 char — below min
        'A' * 21              | false  // 21 chars — above max
        'Mary  Jane'          | false  // double space
        "O''Brien"            | false  // double apostrophe
        '-Jean'               | false  // leading hyphen (name boundary)
        'Jean-'               | false  // trailing hyphen (name boundary)
        "'Brien"              | false  // leading apostrophe (name boundary)
        "O'Brien'"            | false  // trailing apostrophe (name boundary)
        'Mary -Jane'          | false  // leading hyphen on word (space+hyphen)
        'Mary- Jane'          | false  // trailing hyphen on word (hyphen+space)
        "Mary 'Jane"          | false  // leading apostrophe on word (space+apostrophe)
        "Mary' Jane"          | false  // trailing apostrophe on word (apostrophe+space)
        null                  | true   // null deferred to @NotNull / @NotBlank at call site
    }
}
