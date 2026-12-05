package com.mos.testsupport;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.platform.commons.support.AnnotationSupport;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guardrail ensuring every JUnit 5 test class in {@code com.mos} carries exactly one
 * recognized classification tag ({@code unit}, {@code slice}, {@code integration}, or {@code load}).
 */
@UnitTest
class TestClassificationTest {

    private static final List<Class<? extends Annotation>> TEST_METHOD_ANNOTATIONS = List.of(
            Test.class,
            ParameterizedTest.class,
            RepeatedTest.class,
            TestFactory.class
    );

    @Test
    void allTestClassesShouldHaveSingleClassificationTag() throws IOException, URISyntaxException, ClassNotFoundException {
        Path testClassesRoot = Path.of(TestClassificationTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path mosPackageRoot = testClassesRoot.resolve("com").resolve("mos");
        assertTrue(Files.isDirectory(mosPackageRoot), "Expected compiled test classes under " + mosPackageRoot);

        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        List<String> missingTags = new ArrayList<>();
        List<String> multipleTags = new ArrayList<>();
        int classifiedTestClasses = 0;

        try (Stream<Path> paths = Files.walk(mosPackageRoot)) {
            List<Path> classFiles = paths
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".class"))
                    .filter(p -> !p.getFileName().toString().contains("$"))
                    .sorted()
                    .toList();

            for (Path classFile : classFiles) {
                String relative = testClassesRoot.relativize(classFile).toString();
                String className = relative
                        .substring(0, relative.length() - ".class".length())
                        .replace('/', '.')
                        .replace('\\', '.');

                Class<?> clazz = Class.forName(className, false, classLoader);
                if (!hasTestMethods(clazz)) {
                    continue;
                }

                classifiedTestClasses++;
                Set<String> matchedTags = AnnotationSupport.findRepeatableAnnotations(clazz, Tag.class).stream()
                        .map(Tag::value)
                        .filter(TestTags.ALL::contains)
                        .collect(Collectors.toSet());

                if (matchedTags.isEmpty()) {
                    missingTags.add(className);
                } else if (matchedTags.size() > 1) {
                    multipleTags.add(className + " -> " + matchedTags);
                }
            }
        }

        assertTrue(classifiedTestClasses >= 83,
                "Expected at least 83 classified test classes, found " + classifiedTestClasses);
        assertTrue(missingTags.isEmpty(),
                "Test classes missing @UnitTest/@SliceTest/@IntegrationTest/@LoadTest: " + missingTags);
        assertFalse(!multipleTags.isEmpty(),
                "Test classes with multiple conflicting classification tags: " + multipleTags);
    }

    private static boolean hasTestMethods(Class<?> clazz) {
        for (Method method : clazz.getDeclaredMethods()) {
            for (Class<? extends Annotation> annotation : TEST_METHOD_ANNOTATIONS) {
                if (method.isAnnotationPresent(annotation)) {
                    return true;
                }
            }
        }
        for (Class<?> inner : clazz.getDeclaredClasses()) {
            if (inner.isAnnotationPresent(Nested.class) && hasTestMethods(inner)) {
                return true;
            }
        }
        return false;
    }
}
