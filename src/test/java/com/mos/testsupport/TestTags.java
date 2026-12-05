package com.mos.testsupport;

import java.util.Set;

/**
 * Standardized JUnit 5 test classification tag constants.
 */
public final class TestTags {

    public static final String UNIT = "unit";
    public static final String SLICE = "slice";
    public static final String INTEGRATION = "integration";
    public static final String LOAD = "load";

    public static final Set<String> ALL = Set.of(UNIT, SLICE, INTEGRATION, LOAD);

    private TestTags() {
    }
}
