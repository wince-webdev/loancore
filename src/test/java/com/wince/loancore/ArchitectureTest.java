package com.wince.loancore;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Entity;

/**
 * Règles d'architecture (L9) : elles vérifient que la structure DDD décrite
 * dans ADR-001 ne se dégrade pas au fil des phases.
 */
@AnalyzeClasses(packages = "com.wince.loancore",
        importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /**
     * Le domaine ne dépend ni de Spring, ni de l'infrastructure, ni des API :
     * il reste au centre (ADR-001). Liste noire plutôt que blanche : le
     * domaine du scoring parse volontairement la grille JSON (Jackson).
     */
    @ArchTest
    static final ArchRule domainStaysIndependent =
            noClasses().that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "org.springframework..",
                            "..infrastructure..",
                            "..api..")
                    .because("le domaine doit rester pur (ADR-001)");

    /** Toute entité JPA vit dans un paquet domain. */
    @ArchTest
    static final ArchRule entitiesLiveInDomain =
            classes().that().areAnnotatedWith(Entity.class)
                    .should().resideInAPackage("..domain..")
                    .because("les entités sont du domaine, pas de l'infrastructure");

    /** Pas de java.util.Date dans le domaine : Instant/LocalDate uniquement. */
    @ArchTest
    static final ArchRule noLegacyDateInDomain =
            noClasses().that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat().haveFullyQualifiedName("java.util.Date")
                    .because("java.time est la seule API de temps du projet");
}
