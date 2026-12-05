package com.mos.architecture;

import com.mos.testsupport.UnitTest;
import com.mos.video.service.VideoService;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Architectural dependency boundaries for Mos production code.
 */
@UnitTest
class MosArchitectureTest {

    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.mos");

    @Test
    void interactionDomainShouldNotDependOnVideoService() {
        ruleForbiddingVideoServiceAccess("com.mos.interaction..").check(PRODUCTION_CLASSES);
        noClasses().that().resideInAPackage("com.mos.interaction..")
                .should().dependOnClassesThat().resideInAPackage("com.mos.video.service.impl..")
                .because("Interaction domain must decouple from video service internals via VideoLookup")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void followServiceImplShouldNotDependOnUserService() {
        noClasses().that().haveSimpleName("FollowServiceImpl")
                .should().dependOnClassesThat().haveFullyQualifiedName("com.mos.user.service.UserService")
                .because("FollowServiceImpl should not depend on UserService")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("FollowServiceImpl")
                .should().dependOnClassesThat().haveFullyQualifiedName("com.mos.user.service.impl.UserServiceImpl")
                .because("FollowServiceImpl should not depend on UserServiceImpl")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void controllersShouldNotDependOnMappers() {
        noClasses().that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().resideInAnyPackage("..mapper..", "..repository..")
                .because("Controllers must delegate persistence access through services")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void danmakuGatewayInternalsShouldBeEncapsulated() {
        noClasses().that().resideOutsideOfPackage("com.mos.danmaku..")
                .should().dependOnClassesThat().resideInAPackage("com.mos.danmaku.gateway..")
                .because("External domains must communicate with danmaku via DanmakuPublisher or BulletWindows")
                .check(PRODUCTION_CLASSES);

        noClasses().that().resideOutsideOfPackage("com.mos.danmaku.gateway..")
                .should().dependOnClassesThat().haveFullyQualifiedName("com.mos.danmaku.gateway.NettyServer")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage("com.mos.danmaku.gateway..")
                .should().dependOnClassesThat().haveFullyQualifiedName("com.mos.danmaku.gateway.DanmakuHandler")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage("com.mos.danmaku.gateway..")
                .should().dependOnClassesThat().haveFullyQualifiedName("com.mos.danmaku.gateway.DanmakuRoomManager")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage("com.mos.danmaku.gateway..")
                .should().dependOnClassesThat().haveFullyQualifiedName("com.mos.danmaku.gateway.RoomBroadcaster")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void serviceImplementationsShouldResideInServiceImplPackage() {
        classes().that().haveSimpleNameEndingWith("ServiceImpl")
                .should().resideInAPackage("..service.impl..")
                .because("Project convention places all service implementations under service/impl/")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void repositoriesShouldNotDependOnServicesOrControllers() {
        noClasses().that().resideInAPackage("..repository..")
                .should().dependOnClassesThat().resideInAnyPackage("..service..", "..controller..")
                .because("Mappers/repositories represent the persistence layer and must not depend upward")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void interactionViolationRuleCatchesVideoServiceDependency() {
        JavaClasses fixtureClasses = new ClassFileImporter()
                .importClasses(ForbiddenVideoServiceCallerFixture.class, VideoService.class);
        ArchRule rule = ruleForbiddingVideoServiceAccess("com.mos.architecture..");
        assertThrows(AssertionError.class, () -> rule.check(fixtureClasses));
    }

    private static ArchRule ruleForbiddingVideoServiceAccess(String sourcePackage) {
        return noClasses().that().resideInAPackage(sourcePackage)
                .should().dependOnClassesThat().haveFullyQualifiedName(VideoService.class.getName())
                .because("Interaction domain must rely on VideoLookup instead of VideoService");
    }

    @SuppressWarnings("unused")
    private static final class ForbiddenVideoServiceCallerFixture {
        private VideoService videoService;
    }
}
