package com.notapos.testsupport;

import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The one place that says which PostgreSQL the tests run on.
 *
 * WHAT: Every test that needs a real database starts one in a Docker container
 *       (Testcontainers). This class names the image that container is made
 *       from, and nothing else in the tests does.
 * WHY:  The owner's laptop runs PostgreSQL 16 and the home server runs 18. The
 *       image name used to be written out in three test classes, all saying
 *       16, so nothing ever ran the migrations on the version the server has.
 *       With one place, and a setting, CI runs the whole suite once on each.
 *
 * THE SETTING: the version number, 16 when nothing is set.
 *
 *     mvn test                                        PostgreSQL 16
 *     mvn test -Dnotta.test.postgres-version=18       PostgreSQL 18
 *     NOTTA_TEST_POSTGRES_VERSION=18 mvn test         the same, as CI gives it
 *
 * The first form is a "system property" (a -D on the command line, which Maven
 * hands on to the tests); the second is an environment variable. The property
 * wins if both are set. The image is always the small "alpine" build of that
 * version, e.g. postgres:18-alpine.
 *
 * A NEW TEST THAT NEEDS A DATABASE asks newContainer() for one. It does not
 * write "new PostgreSQLContainer(...)" itself: TestDatabaseTest fails if any
 * other file does, because a container named somewhere else would quietly
 * stay on one version while CI believed it had tested two.
 *
 * @author CJ
 */
public final class TestDatabase {

    /** The setting's name on the mvn command line: -Dnotta.test.postgres-version=18 */
    public static final String VERSION_SETTING = "notta.test.postgres-version";

    /** The same setting as an environment variable (how CI gives it) */
    public static final String VERSION_ENVIRONMENT_VARIABLE = "NOTTA_TEST_POSTGRES_VERSION";

    /** What the tests run on when nothing is set: the version on the owner's laptop */
    public static final String DEFAULT_VERSION = "16";

    private TestDatabase() {
        // Only static methods: nobody makes one of these
    }

    /**
     * The PostgreSQL version the tests were asked to run on: "16", "18", or a
     * full one such as "18.7".
     */
    public static String version() {
        return versionFrom(System.getProperty(VERSION_SETTING), System.getenv(VERSION_ENVIRONMENT_VARIABLE));
    }

    /**
     * The rule behind version(), with the two places it reads handed in so a
     * test can try every case without changing the real settings.
     *
     * @param property    the -D setting, or null when it was not given
     * @param environment the environment variable, or null when it is not set
     */
    static String versionFrom(String property, String environment) {
        String chosen = hasText(property) ? property : hasText(environment) ? environment : DEFAULT_VERSION;
        chosen = chosen.trim();

        // A version is digits and dots. Anything else is a mistake worth stopping for with
        // words: "postgres:18" here would otherwise ask Docker for "postgres:postgres:18-alpine"
        // and fail with an error about images, a long way from the cause.
        if (!chosen.matches("\\d+(\\.\\d+)*")) {
            throw new IllegalArgumentException("The PostgreSQL version for the tests (" + VERSION_SETTING + " or "
                    + VERSION_ENVIRONMENT_VARIABLE + ") must be a version number such as 16 or 18.7, but was \"" + chosen + "\"");
        }
        return chosen;
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    /** The Docker image the test databases are made from, e.g. "postgres:16-alpine" */
    public static String image() {
        return "postgres:" + version() + "-alpine";
    }

    /**
     * A PostgreSQL container on the chosen version, not yet started. Its user
     * name and password are both "test": it lives for one test run and holds
     * nothing but what the tests put in it.
     *
     * @param databaseName the database created inside it
     */
    public static PostgreSQLContainer newContainer(String databaseName) {
        return new PostgreSQLContainer(image())
                .withDatabaseName(databaseName)
                .withUsername("test")
                .withPassword("test");
    }
}
